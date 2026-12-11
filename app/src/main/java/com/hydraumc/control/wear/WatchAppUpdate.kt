// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - The update of the watch app, which the phone fetches from the server of the cell
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.hydraumc.control.network.HydraApiClient
import com.hydraumc.control.network.RobotCommandContract
import com.hydraumc.control.update.DeviceAppOffer
import com.hydraumc.control.update.DeviceDownload
import com.hydraumc.control.update.DeviceUpdateGate
import com.hydraumc.control.update.downloadDeviceApk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The watch has no session with the server. The phone tells it which version the server holds ([OFFER]); when the person presses the button on the watch it
 * asks for it ([REQUEST]), and the phone downloads it, verifies it and writes it into a channel of the Data Layer ([APK]). The watch checks it again before it
 * installs. These messages are in docs/watch_relay_contract.json, the file both repositories keep.
 */
object WatchAppUpdatePaths {
    const val OFFER = "/hydra-umc/app-update/offer/v1"
    const val REQUEST = "/hydra-umc/app-update/request/v1"
    const val APK = "/hydra-umc/app-update/apk/v1"
    const val FAILED = "/hydra-umc/app-update/failed/v1"
}

/** Why the phone could not send the app: it could not get it from the server, the file did not pass the checks, or the transfer to the watch broke. */
enum class WatchAppUpdateFailure(val wire: String) { SERVER("server"), VERIFY("verify"), TRANSFER("transfer") }

object WatchAppUpdateCodec {
    const val PROTOCOL_VERSION = 1
    private const val MAX_REQUEST_BYTES = 512

    fun offer(offer: DeviceAppOffer): JSONObject = JSONObject()
        .put("type", "app_update_offer")
        .put("protocolVersion", PROTOCOL_VERSION)
        .put("versionName", offer.versionName)
        .put("versionCode", offer.versionCode)
        .put("size", offer.size)
        .put("sha256", offer.sha256)

    /** The versionCode the watch asks for, or null when the message is not a request. */
    fun requestedVersion(data: ByteArray): Long? = runCatching {
        require(data.size <= MAX_REQUEST_BYTES)
        val json = JSONObject(data.decodeToString())
        require(json.getString("type") == "app_update_request" && json.getInt("protocolVersion") == PROTOCOL_VERSION)
        json.getLong("versionCode").takeIf { it > 0 }
    }.getOrNull()

    fun failed(reason: WatchAppUpdateFailure): JSONObject = JSONObject()
        .put("type", "app_update_failed")
        .put("protocolVersion", PROTOCOL_VERSION)
        .put("reason", reason.wire)
}

/** Tells every connected watch which version the server holds. A message is not stored: the next connection to the server tells it again. */
suspend fun offerAppToWatch(context: Context, offer: DeviceAppOffer): Unit = withContext(Dispatchers.IO) {
    val timeout = RobotCommandContract.WATCH_ALERTS_SEND_TIMEOUT_MS
    val payload = WatchAppUpdateCodec.offer(offer).toString().encodeToByteArray()
    for (node in Tasks.await(Wearable.getNodeClient(context).connectedNodes, timeout, TimeUnit.MILLISECONDS)) {
        Tasks.await(Wearable.getMessageClient(context).sendMessage(node.id, WatchAppUpdatePaths.OFFER, payload), timeout, TimeUnit.MILLISECONDS)
    }
}

/** Fetches the watch app the watch asked for and writes it to the watch. One at a time. */
class WatchAppSender(private val context: Context, private val client: suspend () -> HydraApiClient) {
    suspend fun deliver(nodeId: String, versionCode: Long): Unit = withContext(Dispatchers.IO) {
        if (!sending.compareAndSet(false, true)) return@withContext
        try {
            val failure = try {
                send(nodeId, versionCode)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "the app could not be fetched (${e.javaClass.simpleName})")
                WatchAppUpdateFailure.SERVER
            }
            if (failure != null) {
                val payload = WatchAppUpdateCodec.failed(failure).toString().encodeToByteArray()
                runCatching { Tasks.await(Wearable.getMessageClient(context).sendMessage(nodeId, WatchAppUpdatePaths.FAILED, payload), SEND_SECONDS, TimeUnit.SECONDS) }
            }
        } finally {
            sending.set(false)
        }
    }

    private suspend fun send(nodeId: String, versionCode: Long): WatchAppUpdateFailure? {
        val api = client()
        val offer = DeviceUpdateGate.offer(api.getAppUpdates(), DeviceUpdateGate.WATCH)?.takeIf { it.versionCode == versionCode }
            ?: return WatchAppUpdateFailure.SERVER
        val apk = (downloadDeviceApk(context, api, offer) as? DeviceDownload.Ready)?.apk ?: return WatchAppUpdateFailure.VERIFY
        return try {
            val channels = Wearable.getChannelClient(context)
            val channel = Tasks.await(channels.openChannel(nodeId, WatchAppUpdatePaths.APK), SEND_SECONDS, TimeUnit.SECONDS)
            // closing the stream tells the watch the file is complete; the watch closes the channel when it has read it
            Tasks.await(channels.getOutputStream(channel), SEND_SECONDS, TimeUnit.SECONDS).use { output -> apk.inputStream().use { it.copyTo(output) } }
            null
        } catch (e: Exception) {
            Log.w(TAG, "the transfer to the watch failed (${e.javaClass.simpleName})")
            WatchAppUpdateFailure.TRANSFER
        } finally {
            apk.delete()
        }
    }

    private companion object {
        const val TAG = "WatchAppSender"
        const val SEND_SECONDS = 30L
        val sending = AtomicBoolean(false)
    }
}
