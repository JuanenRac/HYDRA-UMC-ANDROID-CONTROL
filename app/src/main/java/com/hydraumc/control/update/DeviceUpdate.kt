// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Updates handed out by the HYDRA-UMC device: what is accepted
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.update

import hydra.umc.client.HydraAppUpdatePackage

/** One app the server of the cell offers, once its description passed [DeviceUpdateGate.offer]. */
data class DeviceAppOffer(val app: String, val versionName: String, val versionCode: Long, val size: Long, val sha256: String)

/** What a downloaded APK says of itself, as the package manager of Android reads it. */
data class ApkFacts(val packageName: String, val versionCode: Long, val signerSha256: Set<String>)

/** Why a downloaded APK is not installed. */
enum class ApkVerdict { OK, DIGEST_MISMATCH, NOT_AN_APK, OTHER_PACKAGE, OTHER_SIGNER, NOT_NEWER, NOT_THE_OFFERED_VERSION }

/**
 * The rules of the update that comes from the server of the cell instead of GitHub. Nothing is trusted because the server says it: the bytes must match the
 * SHA-256 it published, and the APK must be this same app, signed with the same certificate as the installed one, and newer. Android checks the signature
 * itself again when it installs. No Android class, so the rules are tested on the JVM.
 */
object DeviceUpdateGate {
    const val PHONE = "phone"
    const val WATCH = "watch"
    const val PACKAGE = "com.hydraumc.control"

    /** No app of the family is near this size; a bigger one is not downloaded. */
    const val MAX_BYTES = 200L * 1024 * 1024

    private val SHA256 = Regex("^[0-9a-f]{64}$")
    private val VERSION = Regex("^[0-9A-Za-z._+-]{1,40}$")

    /** The offer for [app] in the list of the server, or null when there is none that is well formed. */
    fun offer(apps: List<HydraAppUpdatePackage>, app: String): DeviceAppOffer? = apps.firstNotNullOfOrNull {
        if (it.app == app && it.packageName == PACKAGE && it.versionCode > 0 && it.size in 1..MAX_BYTES && SHA256.matches(it.sha256) && VERSION.matches(it.versionName)) {
            DeviceAppOffer(it.app, it.versionName, it.versionCode, it.size, it.sha256)
        } else {
            null
        }
    }

    /**
     * Whether the downloaded file may be handed to the installer. [installedCode] is the version it has to be newer than (null for the watch app, which the
     * watch compares itself) and [installedSigners] the certificates of the installed app, which the phone and the watch apps share.
     */
    fun verify(offer: DeviceAppOffer, actualSha256: String, facts: ApkFacts?, installedSigners: Set<String>, installedCode: Long?): ApkVerdict = when {
        !offer.sha256.equals(actualSha256, ignoreCase = true) -> ApkVerdict.DIGEST_MISMATCH
        facts == null -> ApkVerdict.NOT_AN_APK
        facts.packageName != PACKAGE -> ApkVerdict.OTHER_PACKAGE
        installedSigners.isEmpty() || facts.signerSha256 != installedSigners -> ApkVerdict.OTHER_SIGNER
        facts.versionCode != offer.versionCode -> ApkVerdict.NOT_THE_OFFERED_VERSION
        installedCode != null && facts.versionCode <= installedCode -> ApkVerdict.NOT_NEWER
        else -> ApkVerdict.OK
    }
}
