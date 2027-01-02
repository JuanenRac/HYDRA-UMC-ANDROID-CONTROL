// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - The certificate the 3D view may accept
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import android.net.http.SslCertificate
import android.os.Build
import com.hydraumc.control.network.TlsFingerprint
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/** The WebView does not use the TLS choices of the app by itself: the pinned fingerprint is checked here. */
object ViewerCertificate {
    /** The certificate the WebView was shown, or null when the system does not give it. */
    fun of(certificate: SslCertificate): X509Certificate? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            certificate.x509Certificate
        } else {
            SslCertificate.saveState(certificate)?.getByteArray("x509-certificate")?.let {
                CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(it)) as? X509Certificate
            }
        }
    } catch (_: Exception) {
        null
    }

    /** True only with a pinned fingerprint that is exactly the one of [certificate]. */
    fun matches(certificate: X509Certificate?, pinned: String): Boolean {
        val wanted = TlsFingerprint.normalize(pinned) ?: return false
        return certificate != null && TlsFingerprint.of(certificate) == wanted
    }
}
