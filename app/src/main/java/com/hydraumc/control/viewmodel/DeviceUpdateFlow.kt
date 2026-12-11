// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - The update offered by the server of the cell: what the screen shows
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.viewmodel

import com.hydraumc.control.network.HydraApiException
import com.hydraumc.control.update.ApkVerdict
import com.hydraumc.control.update.DeviceAppOffer
import com.hydraumc.control.update.DeviceDownload
import com.hydraumc.control.update.DeviceUpdateGate
import hydra.umc.client.HydraAppUpdatePackage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Why the update of the server of the cell could not be done. */
enum class DeviceUpdateFailure { NOT_OFFERED, NETWORK, DAMAGED, OTHER_SIGNER, NOT_NEWER, INSTALLER }

sealed interface DeviceUpdateState {
    data object Idle : DeviceUpdateState
    data object Checking : DeviceUpdateState
    data object UpToDate : DeviceUpdateState
    data class Available(val offer: DeviceAppOffer) : DeviceUpdateState
    data class Downloading(val offer: DeviceAppOffer, val percent: Int) : DeviceUpdateState
    data class PermissionRequired(val offer: DeviceAppOffer, val apk: File) : DeviceUpdateState
    data class Installing(val offer: DeviceAppOffer) : DeviceUpdateState
    data class Failed(val reason: DeviceUpdateFailure) : DeviceUpdateState
}

/** The server of the cell, as the flow uses it. The app gives the real one; a test gives its own. */
interface DeviceUpdateSource {
    /** Names the server, so that "later" counts for that server only. */
    val serverId: String

    /** The apps the server holds. */
    suspend fun apps(): List<HydraAppUpdatePackage>

    /** Downloads and verifies one of them. */
    suspend fun download(offer: DeviceAppOffer, onProgress: (Int) -> Unit): DeviceDownload
}

/** The installer of Android, as the flow uses it. */
interface DeviceUpdateInstaller {
    val installedVersionCode: Long
    fun canInstall(): Boolean
    fun openPermissionSettings()
    fun install(apk: File)
}

/**
 * Looks at the server of the cell when the app connects to it and says when it holds a newer version. Nothing is downloaded or installed until the person
 * asks ([downloadAndInstall]), and Android asks once more. [offerToWatch] passes on the watch app the server holds; the watch decides whether it is newer
 * than its own and asks the person there.
 */
class DeviceUpdateFlow(
    private val scope: CoroutineScope,
    private val installer: DeviceUpdateInstaller,
    private val offerToWatch: suspend (DeviceAppOffer) -> Unit = {},
) {
    private val mutableState = MutableStateFlow<DeviceUpdateState>(DeviceUpdateState.Idle)
    val state: StateFlow<DeviceUpdateState> = mutableState.asStateFlow()

    private var source: DeviceUpdateSource? = null

    /** "Later": the version of a server that is not offered again by itself while the app runs. */
    private var dismissed: Pair<String, Long>? = null

    private val mutablePrompt = MutableStateFlow<DeviceAppOffer?>(null)

    /** The update to ask the person about, or null; the dialog shows only while there is one. */
    val prompt: StateFlow<DeviceAppOffer?> = mutablePrompt.asStateFlow()

    /** [asked] is true when the person pressed the button; the check made on connecting stays silent when there is nothing to say. */
    fun check(from: DeviceUpdateSource, asked: Boolean = false) {
        val now = mutableState.value
        if (now is DeviceUpdateState.Checking || now is DeviceUpdateState.Downloading || now is DeviceUpdateState.Installing) return
        source = from
        mutablePrompt.value = null
        mutableState.value = DeviceUpdateState.Checking
        scope.launch {
            val apps = try {
                from.apps()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 404: the server does not hand out apps (switched off, or older)
                val reason = if ((e as? HydraApiException)?.httpCode == 404) DeviceUpdateFailure.NOT_OFFERED else DeviceUpdateFailure.NETWORK
                mutableState.value = if (asked) DeviceUpdateState.Failed(reason) else DeviceUpdateState.Idle
                return@launch
            }
            val offer = DeviceUpdateGate.offer(apps, DeviceUpdateGate.PHONE)?.takeIf { it.versionCode > installer.installedVersionCode }
            if (offer == null) {
                mutableState.value = DeviceUpdateState.UpToDate
            } else {
                mutableState.value = DeviceUpdateState.Available(offer)
                if (asked || dismissed != (from.serverId to offer.versionCode)) mutablePrompt.value = offer
            }
            DeviceUpdateGate.offer(apps, DeviceUpdateGate.WATCH)?.let {
                try {
                    offerToWatch(it)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // no watch, or it did not answer: the next connection tells it again
                }
            }
        }
    }

    /** Puts the dialog away; the settings still show the update. */
    fun later() {
        val offer = mutablePrompt.value ?: return
        dismissed = source?.let { it.serverId to offer.versionCode }
        mutablePrompt.value = null
    }

    /** Only after the person chose it. */
    fun downloadAndInstall(offer: DeviceAppOffer) {
        val from = source ?: return
        if (mutableState.value is DeviceUpdateState.Downloading) return
        mutablePrompt.value = null
        mutableState.value = DeviceUpdateState.Downloading(offer, 0)
        scope.launch {
            val result = try {
                from.download(offer) { mutableState.value = DeviceUpdateState.Downloading(offer, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.value = DeviceUpdateState.Failed(DeviceUpdateFailure.NETWORK)
                return@launch
            }
            when (result) {
                is DeviceDownload.Refused -> mutableState.value = DeviceUpdateState.Failed(
                    when (result.verdict) {
                        ApkVerdict.OTHER_SIGNER, ApkVerdict.OTHER_PACKAGE -> DeviceUpdateFailure.OTHER_SIGNER
                        ApkVerdict.NOT_NEWER -> DeviceUpdateFailure.NOT_NEWER
                        else -> DeviceUpdateFailure.DAMAGED
                    },
                )
                is DeviceDownload.Ready -> if (installer.canInstall()) {
                    start(offer, result.apk)
                } else {
                    mutableState.value = DeviceUpdateState.PermissionRequired(offer, result.apk)
                }
            }
        }
    }

    private fun start(offer: DeviceAppOffer, apk: File) {
        mutableState.value = DeviceUpdateState.Installing(offer)
        try {
            installer.install(apk)
        } catch (_: Exception) {
            mutableState.value = DeviceUpdateState.Failed(DeviceUpdateFailure.INSTALLER)
        }
    }

    fun openPermissionSettings() = installer.openPermissionSettings()

    /** On every return to the app: a finished installation replaces the app, so still being here means it was not done; and the permission may now be given. */
    fun resumed() {
        when (val now = mutableState.value) {
            is DeviceUpdateState.Installing -> mutableState.value = DeviceUpdateState.Available(now.offer)
            is DeviceUpdateState.PermissionRequired -> if (installer.canInstall()) {
                if (now.apk.isFile) start(now.offer, now.apk) else mutableState.value = DeviceUpdateState.Available(now.offer)
            }
            else -> Unit
        }
    }
}
