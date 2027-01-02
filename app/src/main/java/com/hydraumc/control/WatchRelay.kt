// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - WatchRelay.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import com.hydraumc.control.contracts.RobotCommandContract
import com.hydraumc.control.contracts.WatchAssistantReply
import com.hydraumc.control.contracts.WatchPresenceStatus
import com.hydraumc.control.contracts.WatchServerSecurityStatus
import com.hydraumc.control.contracts.WatchSystemStatus
import com.hydraumc.control.contracts.WatchVoiceTurn
import com.hydraumc.control.model.HydraState
import com.hydraumc.control.network.HydraApiClient
import com.hydraumc.control.network.HydraApiException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Sends one message to a node of the Wearable Data Layer. The service gives the real one; a test gives a recorder. */
fun interface MessageSender {
    fun send(nodeId: String, path: String, payload: ByteArray)
}

/** What the relay asks of the server, with the session already in place. */
interface WatchRelayBackend {
    suspend fun voiceTurn(turn: WatchVoiceTurn): WatchAssistantReply
    suspend fun systemStatus(): WatchSystemStatus
    suspend fun serverSecurity(): WatchServerSecurityStatus?
    /** True when the server counted the heartbeat; false when it set it aside as old. */
    suspend fun presence(body: JSONObject): Boolean
    suspend fun voiceConfirm(confirm: WatchVoiceConfirm): WatchAssistantReply

    /** The four safety limits the watch shows, or null when the server cannot be read. */
    suspend fun safetyLimits(): WatchSafetyLimitsStatus? = null

    /** Applies a change of the watch when it does not lower a protection; the answer says what became of it, or is null when the server cannot be reached. */
    suspend fun changeSafetyLimits(change: WatchSafetyLimitsChange): WatchSafetyLimitsStatus? = null
}

/** The switches the operator sets in the app. */
interface WatchRelayFlags {
    suspend fun presenceRelay(): Boolean
    suspend fun voiceConfirmRelay(): Boolean
}

/** The texts the relay writes itself, in the language of the phone. */
data class WatchRelayTexts(
    val connectionUnavailable: String,
    val offlineHeadline: String,
    val offlineDetail: String,
    val confirmRelayOff: String,
)

/** How long a single relayed request may run before it is treated as failed. */
const val WATCH_RELAY_REQUEST_TIMEOUT_MS = 15_000L

/**
 * What the phone does with each message of the watch: the seven routes (spoken turn, system status, server security, the safety limits and their change, presence,
 * spoken confirmation). It owns no Android type: the answers go out through [sender], the server is reached through [backend].
 */
class WatchRelayHandler(
    private val requests: BoundedRequestScope,
    private val backend: WatchRelayBackend,
    private val sender: MessageSender,
    private val flags: WatchRelayFlags,
    private val texts: WatchRelayTexts,
    private val presenceTracker: WatchPresenceTracker = WatchPresenceTracker(),
    private val requestTimeoutMs: Long = WATCH_RELAY_REQUEST_TIMEOUT_MS,
    private val onLog: (String) -> Unit = {},
) {
    @Volatile
    var presenceUnsupported = false
        private set

    /** Routes one message; an unknown path or a body that does not parse is dropped. */
    fun onMessage(path: String, sourceNodeId: String, data: ByteArray) {
        when (path) {
            WatchRelayPaths.VOICE_TURN -> voiceTurn(sourceNodeId, data)
            WatchRelayPaths.STATUS_REQUEST -> systemStatus(sourceNodeId)
            WatchRelayPaths.SERVER_SECURITY_REQUEST -> serverSecurity(sourceNodeId)
            WatchRelayPaths.SAFETY_LIMITS_REQUEST -> safetyLimits(sourceNodeId)
            WatchRelayPaths.SAFETY_LIMITS_CHANGE -> safetyLimitsChange(sourceNodeId, data)
            WatchBridgePaths.PRESENCE -> presence(sourceNodeId, data)
            WatchBridgePaths.VOICE_CONFIRM -> voiceConfirm(sourceNodeId, data)
            else -> Unit
        }
    }

    /** A request replaced or cancelled must stop quietly: it sends no reply that would race the one of its successor. */
    private fun Throwable.rethrowIfCancelled() {
        if (this is kotlinx.coroutines.CancellationException) throw this
    }

    private fun reply(nodeId: String, path: String, json: JSONObject) = sender.send(nodeId, path, json.toString().encodeToByteArray())

    private fun unavailableReply(requestId: String) = WatchAssistantReply(
        requestId = requestId,
        text = texts.connectionUnavailable,
        level = "ATTENTION",
        speak = true,
        requiresConfirmation = false,
        errorCode = "connection_unavailable",
    )

    private fun offlineStatus() = WatchSystemStatus(
        headline = texts.offlineHeadline,
        detail = texts.offlineDetail,
        level = "OFFLINE",
        speak = false,
        errorCode = "offline",
    )

    private fun voiceTurn(nodeId: String, data: ByteArray) {
        val turn = runCatching { WatchVoiceTurn.fromJson(JSONObject(data.decodeToString())) }.getOrNull() ?: return
        // Keyed by the id of the turn: a repeated delivery replaces the attempt still running instead of racing it.
        requests.launch(turn.requestId) {
            val answer = runCatching {
                withTimeoutOrNull(requestTimeoutMs) { backend.voiceTurn(turn) } ?: error("voice turn request timed out")
            }.getOrElse { it.rethrowIfCancelled(); unavailableReply(turn.requestId) }
            reply(nodeId, WatchRelayPaths.ASSISTANT_REPLY, answer.toJson())
        }
    }

    private fun systemStatus(nodeId: String) {
        // Keyed by the node: a burst of taps from one watch keeps one request in flight.
        requests.launch("status:$nodeId") {
            val status = runCatching {
                withTimeoutOrNull(requestTimeoutMs) { backend.systemStatus() } ?: error("system status request timed out")
            }.getOrElse { it.rethrowIfCancelled(); offlineStatus() }
            reply(nodeId, WatchRelayPaths.SYSTEM_STATUS, status.toJson())
        }
    }

    private fun serverSecurity(nodeId: String) {
        requests.launch("security:$nodeId") {
            val status = runCatching { withTimeoutOrNull(requestTimeoutMs) { backend.serverSecurity() } }.getOrElse { it.rethrowIfCancelled(); null }
            if (status != null) {
                reply(nodeId, WatchRelayPaths.SERVER_SECURITY, status.toJson())
            } else {
                reply(nodeId, WatchRelayPaths.SYSTEM_STATUS, offlineStatus().toJson())
            }
        }
    }

    private fun safetyLimits(nodeId: String) {
        requests.launch("safety:$nodeId") {
            val status = runCatching { withTimeoutOrNull(requestTimeoutMs) { backend.safetyLimits() } }.getOrElse { it.rethrowIfCancelled(); null }
            if (status != null) reply(nodeId, WatchRelayPaths.SAFETY_LIMITS, status.toJson()) else reply(nodeId, WatchRelayPaths.SYSTEM_STATUS, offlineStatus().toJson())
        }
    }

    private fun safetyLimitsChange(nodeId: String, data: ByteArray) {
        val change = runCatching { WatchSafetyLimitsChange.fromJson(JSONObject(data.decodeToString())) }.getOrNull() ?: return
        // Keyed by the id of the change: a repeated delivery replaces the attempt still running instead of racing it.
        requests.launch(change.requestId) {
            val status = runCatching { withTimeoutOrNull(requestTimeoutMs) { backend.changeSafetyLimits(change) } }.getOrElse { it.rethrowIfCancelled(); null }
            if (status != null) reply(nodeId, WatchRelayPaths.SAFETY_LIMITS, status.toJson()) else reply(nodeId, WatchRelayPaths.SYSTEM_STATUS, offlineStatus().toJson())
        }
    }

    private fun presenceStatus(nodeId: String, beat: WatchPresenceHeartbeat, result: String) =
        reply(nodeId, WatchRelayPaths.PRESENCE_STATUS, WatchPresenceStatus(beat.sequence, result).toJson())

    private fun presence(nodeId: String, data: ByteArray) {
        val beat = runCatching { WatchPresenceHeartbeat.fromJson(JSONObject(data.decodeToString())) }.getOrNull() ?: return
        requests.launch("presence") {
            // The watch is told what became of the beat: it must not read "sent to the phone" as "the plant knows".
            if (!flags.presenceRelay()) {
                presenceStatus(nodeId, beat, WatchPresenceStatus.REFUSED)
                return@launch
            }
            val missed = presenceTracker.onHeartbeat(beat)
            if (presenceUnsupported) {
                presenceStatus(nodeId, beat, WatchPresenceStatus.REFUSED)
                return@launch
            }
            try {
                val counted = withTimeoutOrNull(RobotCommandContract.PRESENCE_RELAY_TIMEOUT_MS) { backend.presence(beat.toServerJson(missed)) }
                if (counted == true) presenceStatus(nodeId, beat, WatchPresenceStatus.CONFIRMED)
            } catch (e: HydraApiException) {
                if (e.isNotFound) presenceUnsupported = true
                onLog("presence relay refused: HTTP ${e.httpCode}")
                // A refusal of the server; a timeout, a rate limit or a server error may pass and is left unconfirmed.
                val code = e.httpCode
                if (code != null && code in 400..499 && code != 408 && code != 429) presenceStatus(nodeId, beat, WatchPresenceStatus.REFUSED)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                onLog("presence relay failed")
            }
        }
    }

    private fun voiceConfirm(nodeId: String, data: ByteArray) {
        val confirm = runCatching { WatchVoiceConfirm.fromJson(JSONObject(data.decodeToString())) }.getOrNull() ?: return
        requests.launch(confirm.requestId) {
            val answer = if (!flags.voiceConfirmRelay()) {
                WatchAssistantReply(confirm.requestId, texts.confirmRelayOff, "ATTENTION", speak = false, requiresConfirmation = false)
            } else {
                runCatching {
                    withTimeoutOrNull(RobotCommandContract.VOICE_CONFIRM_TIMEOUT_MS) { backend.voiceConfirm(confirm) }
                        ?: error("voice confirmation timed out")
                }.getOrElse { e ->
                    e.rethrowIfCancelled()
                    onLog("voice confirmation relay failed (${e.javaClass.simpleName})")
                    unavailableReply(confirm.requestId)
                }
            }
            reply(nodeId, WatchRelayPaths.ASSISTANT_REPLY, answer.toJson())
        }
    }
}

/** The backend that talks to the real server; [client] gives a client with the stored session, or throws when there is none. */
class ClientRelayBackend(
    /** Called with the name of the limit after the server accepted a change of the watch, for the line the phone keeps. */
    private val onSafetyLimitsChanged: (String) -> Unit = {},
    /** Whether the server is stopped only because it restarted, as the live connection of the app last said; null when it does not know. */
    private val stopRestored: suspend (HydraApiClient) -> Boolean? = { null },
    private val client: suspend () -> HydraApiClient,
) : WatchRelayBackend {
    override suspend fun voiceTurn(turn: WatchVoiceTurn) = client().postWatchVoiceTurn(turn)

    override suspend fun systemStatus(): WatchSystemStatus {
        val api = client()
        val reply = api.getWatchSystemStatus().copy(stopRestored = stopRestored(api))
        // The complication shows the robots running and the alarm; a failure of the settings only leaves them out.
        val plant = runCatching { HydraState(api.getSettings()) }.getOrNull() ?: return reply
        return reply.copy(robotsRunning = WatchPlantSummary.robotsRunning(plant), alarmActive = WatchPlantSummary.alarmActive(plant))
    }

    override suspend fun serverSecurity(): WatchServerSecurityStatus? {
        val api = client()
        return WatchServerSecurity.fromAnswers(api.getServerConfigBody(), api.getConnectionClientsBody())
    }

    override suspend fun safetyLimits(): WatchSafetyLimitsStatus? {
        val state = com.hydraumc.control.network.SafetyLimitsAdmin.parse(client().getSafetyLimitsBody()) ?: return null
        return WatchSafetyLimitsStatus.of(state)
    }

    override suspend fun changeSafetyLimits(change: WatchSafetyLimitsChange): WatchSafetyLimitsStatus? {
        val api = client()
        val state = com.hydraumc.control.network.SafetyLimitsAdmin.parse(api.getSafetyLimitsBody()) ?: return null
        return when (val decision = WatchSafetyLimits.decide(state, change)) {
            is WatchSafetyDecision.NeedsPhone -> WatchSafetyLimitsStatus.of(state, "needs_phone")
            is WatchSafetyDecision.Refused -> WatchSafetyLimitsStatus.of(state, "refused")
            is WatchSafetyDecision.Apply -> {
                if (decision.patch.length() == 0) return WatchSafetyLimitsStatus.of(state, "applied")
                try {
                    val now = com.hydraumc.control.network.SafetyLimitsAdmin.parse(api.putSafetyLimitsBody(decision.patch.toString())) ?: state
                    onSafetyLimitsChanged(change.field)
                    WatchSafetyLimitsStatus.of(now, "applied")
                } catch (e: HydraApiException) {
                    // an account that is not an administrator, or a value the server did not take: nothing changed
                    if (e.isSessionProblem) throw e
                    WatchSafetyLimitsStatus.of(state, "refused")
                }
            }
        }
    }

    override suspend fun presence(body: JSONObject): Boolean = !client().postPresence(body).optBoolean("stale", false)

    override suspend fun voiceConfirm(confirm: WatchVoiceConfirm) = client().postVoiceConfirm(confirm)
}
