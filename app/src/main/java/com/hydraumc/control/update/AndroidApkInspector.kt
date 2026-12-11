// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Reads the package, version and signing certificate of an APK and of this app
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

class AndroidApkInspector(private val context: Context) {
    /** What the file says it is, or null when Android cannot read it as an app. */
    @Suppress("DEPRECATION")
    fun facts(apk: File): ApkFacts? = context.packageManager.getPackageArchiveInfo(apk.absolutePath, signers())?.let(::factsOf)

    /** This installed app. */
    @Suppress("DEPRECATION")
    fun installed(): ApkFacts = factsOf(context.packageManager.getPackageInfo(context.packageName, signers()))

    @Suppress("DEPRECATION")
    private fun signers(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun factsOf(info: PackageInfo): ApkFacts {
        val certificates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo?.apkContentsSigners else info.signatures
        return ApkFacts(
            packageName = info.packageName,
            versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong(),
            signerSha256 = certificates.orEmpty().map { certificate ->
                MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray()).joinToString("") { "%02x".format(it) }
            }.toSet(),
        )
    }
}
