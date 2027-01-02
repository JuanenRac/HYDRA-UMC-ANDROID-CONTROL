// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Wear OS voice relay service
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
// Receives bounded recognised text/status requests from the paired Watch via
// Google Play services Data Layer. The package/signature boundary protects
// this channel; the Server JWT remains encrypted only on the phone.
//
// The service only wires Android to WatchRelayHandler (the five routes) and
// owns the scope: onDestroy() cancels every request still in flight, and each
// request has its own timeout (see BoundedRequestScope.kt).
package com.hydraumc.control

import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.hydraumc.control.contracts.RobotCommandContract
import com.hydraumc.control.network.AuthPrefs
import com.hydraumc.control.network.ConnectionPrefs
import com.hydraumc.control.network.HydraApiClient
import com.hydraumc.control.network.TlsPrefs
import com.hydraumc.control.network.TlsSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

object WatchRelayPaths {
    const val VOICE_TURN = "/hydra-umc/voice-turn/v1"
    const val STATUS_REQUEST = "/hydra-umc/system-status/v1"
    const val ASSISTANT_REPLY = "/hydra-umc/assistant-reply/v1"
    const val SYSTEM_STATUS = "/hydra-umc/system-status-reply/v1"
    /** Watch -> phone: asks for the read-only security status of the server. */
    const val SERVER_SECURITY_REQUEST = "/hydra-umc/server-security-request/v1"
    /** Phone -> watch: the answer. */
    const val SERVER_SECURITY = "/hydra-umc/server-security/v1"
    /** Phone -> watch: the live progress of a flash cycle of a board. */
    const val CANOTA_PROGRESS = "/hydra-umc/canota-progress/v1"
    /** Phone -> watch: a newer release exists (read only; the watch downloads and installs nothing). */
    const val RELEASE_NOTICE = "/hydra-umc/release-notice/v1"
    /** Phone -> watch: whether the server is stopped only because it restarted while stopped (read only). */
    const val STOP_RESTORED = "/hydra-umc/stop-restored/v1"
    /** Phone -> watch: what became of a presence heartbeat. */
    const val PRESENCE_STATUS = "/hydra-umc/presence-status/v1"
    /** Watch -> phone: asks for the four safety limits the watch shows (the answer comes on [SAFETY_LIMITS]). */
    const val SAFETY_LIMITS_REQUEST = "/hydra-umc/safety-limits-request/v1"
    /** Phone -> watch: the switches of the watch app, sent when the person presses the button. */
    const val WATCH_SETTINGS = "/hydra-umc/watch-settings/v1"
    /** Watch -> phone: one of the four limits set to a value; the phone applies it only when it does not lower a protection. */
    const val SAFETY_LIMITS_CHANGE = "/hydra-umc/safety-limits-change/v1"
    /** Phone -> watch: the four limits, with what became of a change when there was one. */
    const val SAFETY_LIMITS = "/hydra-umc/safety-limits/v1"
}

private const val TAG = "WatchVoiceRelay"

class WatchVoiceRelayService : WearableListenerService() {
    private companion object {
        val appTransfers = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requests = BoundedRequestScope(scope)

    private val handler: WatchRelayHandler by lazy {
        WatchRelayHandler(
            requests = requests,
            backend = ClientRelayBackend(onSafetyLimitsChanged = { field -> com.hydraumc.control.NoticeLog(applicationContext).add(com.hydraumc.control.NoticeKind.SAFETY_LIMITS_CHANGED, applicationContext.getString(R.string.notice_from_watch, field)) }, stopRestored = { api ->
                // With the app closed there is no live connection: the server is asked once, only while the watch alerts are on.
                StopStateHolder.restored ?: if (ConnectionPrefs(applicationContext).loadFlag(ConnectionPrefs.Flags.WATCH_ALERTS, RobotCommandContract.WATCH_ALERTS_ENABLED_BY_DEFAULT)) StopStateProbe.restored(api) else null
            }) { authenticatedClient() },
            sender = MessageSender { nodeId, path, payload ->
                Wearable.getMessageClient(this)
                    .sendMessage(nodeId, path, payload)
                    .addOnFailureListener { e -> Log.w(TAG, "sendMessage($path) to $nodeId failed", e) }
            },
            flags = object : WatchRelayFlags {
                override suspend fun presenceRelay() =
                    ConnectionPrefs(applicationContext).loadFlag(ConnectionPrefs.Flags.PRESENCE_RELAY, RobotCommandContract.PRESENCE_RELAY_ENABLED_BY_DEFAULT)

                override suspend fun voiceConfirmRelay() =
                    ConnectionPrefs(applicationContext).loadFlag(ConnectionPrefs.Flags.VOICE_CONFIRM_RELAY, RobotCommandContract.VOICE_CONFIRM_ENABLED_BY_DEFAULT)
            },
            texts = WatchRelayTexts(
                connectionUnavailable = getString(R.string.watch_relay_connection_unavailable),
                offlineHeadline = getString(R.string.watch_status_offline_headline),
                offlineDetail = getString(R.string.watch_status_offline_detail),
                confirmRelayOff = getString(R.string.watch_confirm_relay_off),
            ),
            onLog = { Log.w(TAG, it) },
        )
    }

    override fun onDestroy() {
        requests.cancelAll()
        scope.cancel()
        super.onDestroy()
    }

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WatchAppUpdatePaths.REQUEST) {
            // the person pressed "update" on the watch: the download and the transfer outlive this callback and, if need be, this service
            val version = WatchAppUpdateCodec.requestedVersion(event.data) ?: return
            val node = event.sourceNodeId
            appTransfers.launch { WatchAppSender(applicationContext) { authenticatedClient() }.deliver(node, version) }
            return
        }
        handler.onMessage(event.path, event.sourceNodeId, event.data)
    }

    private suspend fun authenticatedClient(): HydraApiClient {
        val connection = ConnectionPrefs(applicationContext).load()
            ?: throw IllegalStateException("paired phone has no Server connection")
        val port = connection.second.toIntOrNull()?.takeIf { it in 1..65535 }
            ?: throw IllegalStateException("paired phone has an invalid Server port")
        val store = sharedServicesOrNull()?.authStore ?: AuthPrefs(applicationContext)
        val bound = store.sessionServer()
        if (bound.isNotEmpty() && bound != com.hydraumc.control.network.SessionBinding.id(connection.first, port)) {
            throw IllegalStateException("paired phone's session belongs to another Server")
        }
        val token = store.loadAuth().token
            .takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("paired phone has no Server session")
        // The phone app may not be running: read the TLS choices of the user from storage.
        TlsSettingsStore.current = TlsPrefs(applicationContext).load()
        // "Listen only" is a switch of the view model: with the app closed it is read from storage here, so the relay never writes what the person made read-only (it is only ever turned on from here).
        val listenPrefs = ConnectionPrefs(applicationContext)
        if (com.hydraumc.control.network.ListenOnly.effective(listenPrefs.loadListenOnly(), listenPrefs.loadListenOnlyServers(), com.hydraumc.control.network.ListenOnly.serverKey(connection.first, port))) com.hydraumc.control.network.ListenOnly.enabled = true
        val client = HydraApiClient(connection.first, port).also { it.authToken = token }
        // With the app closed nobody else renews an expired session.
        if (com.hydraumc.control.network.SessionExpiry.expired(token)) {
            client.refreshToken = store.loadAuth().refreshToken.ifEmpty { null }
            com.hydraumc.control.network.SessionRenewer(store, onToken = {}, log = { Log.w(TAG, it) }).renew(client)
        }
        return client
    }
}
