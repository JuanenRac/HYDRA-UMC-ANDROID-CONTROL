// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - Whether a token has expired
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import android.util.Base64
import org.json.JSONObject

/** Reads the `exp` of a token, without checking its signature: only to know that it is worth renewing before sending it. */
object SessionExpiry {
    /** True when the token says it is over, or ends within [marginSeconds]; false for a token that says nothing. */
    fun expired(token: String, nowSeconds: Long = System.currentTimeMillis() / 1000, marginSeconds: Long = 60): Boolean {
        val parts = token.split('.')
        if (parts.size < 2) return false
        return try {
            val payload = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8)
            val end = JSONObject(payload).optLong("exp", 0L)
            end > 0 && end <= nowSeconds + marginSeconds
        } catch (_: Exception) {
            false
        }
    }
}
