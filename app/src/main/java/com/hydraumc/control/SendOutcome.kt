// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Whether a command that failed may have reached the server
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import com.hydraumc.control.network.HydraApiException
import com.hydraumc.control.network.PlainRemoteBlockedException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/** Tells a command that was refused or never left from one that was sent and got no answer. */
object SendOutcome {
    /** True when the request may have been applied: the connection broke or timed out with no answer of the server. */
    fun mayHaveArrived(error: Throwable): Boolean {
        if (error is HydraApiException && error.httpCode != null) return false
        val causes = generateSequence(error) { it.cause }.take(8).toList()
        if (causes.any { it is ConnectException || it is UnknownHostException || it is NoRouteToHostException || it is PlainRemoteBlockedException }) return false
        // Only a failure of the network itself: a request the app refused to build never left it.
        return causes.any { it is IOException && it !is HydraApiException }
    }
}
