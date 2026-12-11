// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Downloads an app from the server of the cell and checks it before anything uses it
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.update

import android.content.Context
import com.hydraumc.control.network.HydraApiClient
import java.io.File

/** The downloaded file, or why there is none. */
sealed interface DeviceDownload {
    data class Ready(val apk: File) : DeviceDownload
    data class Refused(val verdict: ApkVerdict) : DeviceDownload
}

/**
 * Downloads [offer] into the cache folder of the updates and verifies it ([DeviceUpdateGate.verify]). A file that does not pass is deleted. A failure of the
 * network is the [com.hydraumc.control.network.HydraApiException] of the client.
 */
suspend fun downloadDeviceApk(context: Context, client: HydraApiClient, offer: DeviceAppOffer, onProgress: (Int) -> Unit = {}): DeviceDownload {
    val folder = File(context.cacheDir, "updates").apply { mkdirs() }
    val apk = File(folder, "HYDRA-UMC-device-${offer.app}.apk")
    apk.delete()
    var kept = false
    try {
        val digest = client.downloadAppApk(offer.app, apk, offer.size) { done -> onProgress(((done * 100) / offer.size).toInt().coerceIn(0, 100)) }
        val inspector = AndroidApkInspector(context)
        val installed = inspector.installed()
        // the watch app has its own numbering: the watch compares the version itself
        val installedCode = if (offer.app == DeviceUpdateGate.PHONE) installed.versionCode else null
        val verdict = DeviceUpdateGate.verify(offer, digest, inspector.facts(apk), installed.signerSha256, installedCode)
        kept = verdict == ApkVerdict.OK
        return if (kept) DeviceDownload.Ready(apk) else DeviceDownload.Refused(verdict)
    } finally {
        if (!kept) apk.delete()
    }
}
