// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/network/RecentSignInTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The recent sign-in asked before the flash with a signed update manifest is turned on. */
@RunWith(RobolectricTestRunner::class)
class RecentSignInTest {
    private val strict = SignInNeeds()
    private val good = SignInProof("admin", "secret", " 123456 ")
    private val logins = mutableListOf<Triple<String, String, String?>>()

    private fun prove(needs: SignInNeeds, proof: SignInProof?, factor: Boolean = true, fail: Exception? = null): SignInRefusal? = runBlocking {
        RecentSignIn.prove(needs, proof, { factor }, { u, p, c ->
            fail?.let { throw it }
            logins += Triple(u, p, c)
        })
    }

    @Test
    fun `the needs follow the switches of the server and a missing switch counts as on`() {
        assertEquals(strict, SignInNeeds.from(JSONObject("{}")))
        assertEquals(SignInNeeds(password = true, code = false), SignInNeeds.from(JSONObject("""{"maintenance":{"requireTotp":{"value":false}}}""")))
        assertEquals(SignInNeeds(password = true, code = true), SignInNeeds.from(JSONObject("""{"maintenance":{"requireReauth":{"value":false}}}""")))
        assertEquals(SignInNeeds(false, false), SignInNeeds.from(JSONObject("""{"maintenance":{"requireReauth":{"value":false},"requireTotp":{"value":false}}}""")))
    }

    @Test
    fun `a good proof signs in with the password and the code`() {
        assertNull(prove(strict, good))
        assertEquals(listOf(Triple("admin", "secret", "123456" as String?)), logins)
    }

    @Test
    fun `without a complete proof nothing is sent`() {
        for (proof in listOf(null, SignInProof("admin", "", "123456"), SignInProof("admin", "secret", "12"), SignInProof("", "secret", "123456"))) {
            assertEquals(SignInRefusal.MISSING, prove(strict, proof))
        }
        assertTrue(logins.isEmpty())
    }

    @Test
    fun `an account without the second factor is refused when a code is asked`() {
        assertEquals(SignInRefusal.NO_SECOND_FACTOR, prove(strict, good, factor = false))
        assertTrue(logins.isEmpty())
    }

    @Test
    fun `a refused, locked or unreadable sign-in is a refusal`() {
        assertEquals(SignInRefusal.WRONG, prove(strict, good, fail = HydraApiException("no", httpCode = 401)))
        assertEquals(SignInRefusal.LOCKED, prove(strict, good, fail = HydraApiException("no", httpCode = 429)))
        assertEquals(SignInRefusal.FAILED, prove(strict, good, fail = HydraApiException("no")))
        assertEquals(SignInRefusal.FAILED, prove(strict, good, fail = IllegalStateException("x")))
    }

    @Test
    fun `only turning the flash on needs the proof`() {
        assertTrue(ServerSecurity.turnsManifestFlashOn(JSONObject("""{"updateManifest":{"flashEnabled":true,"confirm":true}}""")))
        assertFalse(ServerSecurity.turnsManifestFlashOn(JSONObject("""{"updateManifest":{"flashEnabled":false}}""")))
        assertFalse(ServerSecurity.turnsManifestFlashOn(JSONObject("""{"health":{"open":true}}""")))
    }
}
