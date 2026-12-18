// =============================================================================
// HYDRA-UMC CONTROL - the recent sign-in asked before the firmware flash switch
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
// Turning on the flash with a signed update manifest asks the person to sign in again with the password and a one-time code, as
// the web app does: a new POST /api/login whose answer is thrown away, so the session in use is never touched. What is asked
// follows the switches of the server (maintenance.requireReauth / requireTotp, both on when the server does not say). With a code
// asked and the second factor off in the account, nothing is sent. The control of the server is not replaced: it still asks for
// its own confirmation.
package com.hydraumc.control.network

import org.json.JSONObject

/** What the server wants as a proof before a change of this weight. */
data class SignInNeeds(val password: Boolean = true, val code: Boolean = true) {
    val any: Boolean get() = password || code

    companion object {
        /** From the answer of GET /api/admin/server-config; a switch the server does not report counts as on. */
        fun from(root: JSONObject): SignInNeeds {
            val maintenance = root.optJSONObject("maintenance")
            fun on(name: String): Boolean = maintenance?.optJSONObject(name)?.opt("value") as? Boolean ?: true
            val code = on("requireTotp")
            return SignInNeeds(password = code || on("requireReauth"), code = code)
        }
    }
}

/** What the person typed. */
data class SignInProof(val username: String, val password: String, val code: String) {
    fun complete(needs: SignInNeeds): Boolean = (!needs.password || password.isNotEmpty()) && (!needs.code || code.trim().length >= 6)

    override fun toString(): String = "SignInProof(username=$username)"
}

/** Why the proof was not accepted. */
enum class SignInRefusal { MISSING, NO_SECOND_FACTOR, WRONG, LOCKED, FAILED }

object RecentSignIn {
    /**
     * Signs in again; null when the server accepted it (or asks for nothing). [secondFactorOn] reads whether the account has the second
     * factor on; [login] is a sign-in that does not keep the token. Any doubt is a refusal.
     */
    suspend fun prove(
        needs: SignInNeeds,
        proof: SignInProof?,
        secondFactorOn: suspend () -> Boolean,
        login: suspend (String, String, String?) -> Unit,
    ): SignInRefusal? {
        if (!needs.any) return null
        if (proof == null || proof.username.isBlank() || !proof.complete(needs)) return SignInRefusal.MISSING
        return try {
            if (needs.code && !secondFactorOn()) return SignInRefusal.NO_SECOND_FACTOR
            login(proof.username, proof.password, if (needs.code) proof.code.trim() else null)
            null
        } catch (e: HydraApiException) {
            when (e.httpCode) {
                401 -> SignInRefusal.WRONG
                429 -> SignInRefusal.LOCKED
                else -> SignInRefusal.FAILED
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            SignInRefusal.FAILED
        }
    }
}
