// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/network/ServerSecurityOptionsTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The reading of the access options of the server, the body of a change and the changes that ask first. */
@RunWith(RobolectricTestRunner::class)
class ServerSecurityOptionsTest {

    private val full = """{"port":18000,"aiAccess":{"value":"open","source":"default"},
        "health":{"open":{"value":false,"source":"default"}},
        "safety":{"publishGlobalStop":{"value":false,"source":"config"}},
        "connections":{"recordAddress":{"value":false,"source":"default"}},
        "camera":{"open":{"value":false,"source":"default"},"credentialsViaEnv":{"value":true,"source":"default"}},
        "websocket":{"allowQueryToken":{"value":false,"source":"default"}},
        "logging":{"redactSecrets":{"value":true,"source":"default"}},
        "voice":{"includeHeardText":{"value":false,"source":"default"},"requireSignature":{"value":false,"source":"env"}},
        "install":{"newInstallTls":{"value":true,"source":"default"}}}"""

    private fun options() = ServerSecurity.parse(full)!!

    @Test
    fun `all seven options are read with where they come from`() {
        val o = options()
        assertEquals(ServerOption(false, OptionSource.DEFAULT), o.healthOpen)
        assertEquals(ServerOption(false, OptionSource.CONFIG), o.publishGlobalStop)
        assertEquals(ServerOption(true, OptionSource.DEFAULT), o.logRedaction)
        assertTrue(o.voiceSignature!!.locked)
        assertFalse(o.cameraOpen!!.locked)
        assertFalse(o.isEmpty)
    }

    @Test
    fun `a server that predates the options answers without them`() {
        val o = ServerSecurity.parse("""{"port":18000,"aiAccess":{"value":"open","source":"default"}}""")!!
        assertTrue(o.isEmpty)
        val v = o.toValues()
        assertFalse(v.healthOpen)
        assertTrue(v.logRedaction)
        assertNull(ServerSecurity.patch(o, v.copy(healthOpen = true)))
    }

    @Test
    fun `an option with a wrong type or an unknown source is left out and the rest still reads`() {
        val o = ServerSecurity.parse("""{"health":{"open":{"value":"yes","source":"default"}},
            "camera":{"open":{"value":true,"source":"cloud"}},"logging":{"redactSecrets":{"value":false,"source":"config"}}}""")!!
        assertNull(o.healthOpen)
        assertNull(o.cameraOpen)
        assertEquals(ServerOption(false, OptionSource.CONFIG), o.logRedaction)
    }

    @Test
    fun `text that is not an object is not read`() {
        assertNull(ServerSecurity.parse("not json"))
        assertNull(ServerSecurity.parse(""))
    }

    @Test
    fun `the body holds only what changed`() {
        val o = options()
        assertNull(ServerSecurity.patch(o, o.toValues()))
        val body = ServerSecurity.patch(o, o.toValues().copy(healthOpen = true, recordAddress = true))!!
        assertEquals(setOf("health", "connections"), body.keys().asSequence().toSet())
        assertEquals(true, body.getJSONObject("health").getBoolean("open"))
        assertEquals(true, body.getJSONObject("connections").getBoolean("recordAddress"))
    }

    @Test
    fun `each option goes under the group the server reads it from`() {
        val o = options()
        val body = ServerSecurity.patch(o, ServerSecurityValues(
            healthOpen = true, publishGlobalStop = true, recordAddress = true, cameraOpen = true,
            wsQueryToken = true, logRedaction = false, voiceSignature = true))!!
        assertTrue(body.getJSONObject("safety").getBoolean("publishGlobalStop"))
        assertTrue(body.getJSONObject("camera").getBoolean("open"))
        assertTrue(body.getJSONObject("websocket").getBoolean("allowQueryToken"))
        assertFalse(body.getJSONObject("logging").getBoolean("redactSecrets"))
        // the signature is fixed by the environment of the server: it is never sent
        assertFalse(body.has("voice"))
    }

    @Test
    fun `a value fixed by the environment is neither sent nor asked about`() {
        val o = options()
        val next = o.toValues().copy(voiceSignature = false)
        assertNull(ServerSecurity.patch(o, next))
        val fixedOn = ServerSecurity.parse(
            """{"voice":{"requireSignature":{"value":true,"source":"env"}}}""")!!
        assertTrue(ServerSecurity.lowerings(fixedOn, fixedOn.toValues().copy(voiceSignature = false)).isEmpty())
        assertNull(ServerSecurity.patch(fixedOn, fixedOn.toValues().copy(voiceSignature = false)))
    }

    @Test
    fun `loosening a switch asks and tightening it or announcing a stop does not`() {
        val o = options()
        val v = o.toValues()
        assertEquals(listOf(ProtectionLowering.HEALTH_OPEN), ServerSecurity.lowerings(o, v.copy(healthOpen = true)))
        assertEquals(listOf(ProtectionLowering.RECORD_ADDRESS), ServerSecurity.lowerings(o, v.copy(recordAddress = true)))
        assertEquals(listOf(ProtectionLowering.CAMERA_OPEN), ServerSecurity.lowerings(o, v.copy(cameraOpen = true)))
        assertEquals(listOf(ProtectionLowering.WS_QUERY_TOKEN), ServerSecurity.lowerings(o, v.copy(wsQueryToken = true)))
        assertEquals(listOf(ProtectionLowering.LOG_REDACTION_OFF), ServerSecurity.lowerings(o, v.copy(logRedaction = false)))
        assertTrue(ServerSecurity.lowerings(o, v.copy(publishGlobalStop = true)).isEmpty())

        val open = ServerSecurity.parse(
            """{"health":{"open":{"value":true,"source":"config"}},"camera":{"open":{"value":true,"source":"config"}}}""")!!
        assertTrue(ServerSecurity.lowerings(open, open.toValues().copy(healthOpen = false, cameraOpen = false)).isEmpty())
        assertNotNull(ServerSecurity.patch(open, open.toValues().copy(healthOpen = false)))
    }

    @Test
    fun `several loosenings are listed in a fixed order`() {
        val o = options()
        val all = o.toValues().copy(healthOpen = true, recordAddress = true, cameraOpen = true, wsQueryToken = true, logRedaction = false)
        assertEquals(
            listOf(ProtectionLowering.HEALTH_OPEN, ProtectionLowering.RECORD_ADDRESS, ProtectionLowering.CAMERA_OPEN,
                ProtectionLowering.WS_QUERY_TOKEN, ProtectionLowering.LOG_REDACTION_OFF),
            ServerSecurity.lowerings(o, all))
    }

    @Test
    fun `the camera password and the TLS of a new installation are read and kept apart from the camera pictures`() {
        val o = options()
        assertEquals(ServerOption(true, OptionSource.DEFAULT), o.cameraCredentialsViaEnv)
        assertEquals(ServerOption(true, OptionSource.DEFAULT), o.newInstallTls)
        assertEquals(ServerOption(false, OptionSource.DEFAULT), o.cameraOpen)
        val old = ServerSecurity.parse("""{"camera":{"open":{"value":true,"source":"config"}}}""")!!
        assertNull(old.cameraCredentialsViaEnv)
        assertNull(old.newInstallTls)
        assertTrue(old.toValues().cameraCredentialsViaEnv)
        assertTrue(old.toValues().newInstallTls)
        assertNull(ServerSecurity.patch(old, old.toValues().copy(cameraCredentialsViaEnv = false, newInstallTls = false)))
    }

    @Test
    fun `the two options go under the groups the server reads them from, and only when they changed`() {
        val o = options()
        assertNull(ServerSecurity.patch(o, o.toValues()))
        val body = ServerSecurity.patch(o, o.toValues().copy(cameraCredentialsViaEnv = false, newInstallTls = false))!!
        assertFalse(body.getJSONObject("camera").getBoolean("credentialsViaEnv"))
        assertFalse(body.getJSONObject("camera").has("open"))
        assertFalse(body.getJSONObject("install").getBoolean("newInstallTls"))
        assertEquals(setOf("camera", "install"), body.keys().asSequence().toSet())
    }

    @Test
    fun `taking either away asks, putting it back or a value fixed by the environment does not`() {
        val o = options()
        assertEquals(listOf(ProtectionLowering.CAMERA_CREDENTIALS_IN_ARGUMENTS), ServerSecurity.lowerings(o, o.toValues().copy(cameraCredentialsViaEnv = false)))
        assertEquals(listOf(ProtectionLowering.NEW_INSTALL_TLS_OFF), ServerSecurity.lowerings(o, o.toValues().copy(newInstallTls = false)))
        val loose = ServerSecurity.parse("""{"camera":{"credentialsViaEnv":{"value":false,"source":"config"}},"install":{"newInstallTls":{"value":false,"source":"config"}}}""")!!
        assertTrue(ServerSecurity.lowerings(loose, loose.toValues().copy(cameraCredentialsViaEnv = true, newInstallTls = true)).isEmpty())
        val fixed = ServerSecurity.parse("""{"camera":{"credentialsViaEnv":{"value":false,"source":"env"}},"install":{"newInstallTls":{"value":false,"source":"env"}}}""")!!
        assertTrue(fixed.cameraCredentialsViaEnv!!.locked)
        assertTrue(ServerSecurity.lowerings(fixed, fixed.toValues().copy(cameraCredentialsViaEnv = true)).isEmpty())
        assertNull(ServerSecurity.patch(fixed, fixed.toValues().copy(cameraCredentialsViaEnv = true, newInstallTls = true)))
    }

    private val withManifest = """{"updateManifest":{"flashEnabled":{"value":false,"source":"default"},"trustedKeysFile":{"configured":false}}}"""

    @Test
    fun `the flash with a signed update manifest is read, off by default, and a server without it does not show it`() {
        val o = ServerSecurity.parse(withManifest)!!
        assertEquals(ServerOption(false, OptionSource.DEFAULT), o.manifestFlash)
        assertFalse(o.isEmpty)
        assertFalse(o.toValues().manifestFlash)
        val old = options()
        assertNull(old.manifestFlash)
        assertFalse(old.toValues().manifestFlash)
        assertNull(ServerSecurity.patch(old, old.toValues().copy(manifestFlash = true)))
        assertTrue(ServerSecurity.lowerings(old, old.toValues().copy(manifestFlash = true)).isEmpty())
        val wrongType = ServerSecurity.parse("""{"updateManifest":{"flashEnabled":{"value":"yes","source":"default"}}}""")!!
        assertNull(wrongType.manifestFlash)
    }

    @Test
    fun `turning the flash with a manifest on sends the confirmation and asks first, turning it off sends none and does not ask`() {
        val o = ServerSecurity.parse(withManifest)!!
        val on = ServerSecurity.patch(o, o.toValues().copy(manifestFlash = true))!!
        assertEquals(setOf("updateManifest"), on.keys().asSequence().toSet())
        assertTrue(on.getJSONObject("updateManifest").getBoolean("flashEnabled"))
        assertTrue(on.getJSONObject("updateManifest").getBoolean("confirm"))
        assertEquals(listOf(ProtectionLowering.MANIFEST_FLASH_ON), ServerSecurity.lowerings(o, o.toValues().copy(manifestFlash = true)))

        val enabled = ServerSecurity.parse("""{"updateManifest":{"flashEnabled":{"value":true,"source":"config"}}}""")!!
        val off = ServerSecurity.patch(enabled, enabled.toValues().copy(manifestFlash = false))!!
        assertFalse(off.getJSONObject("updateManifest").getBoolean("flashEnabled"))
        assertFalse(off.getJSONObject("updateManifest").has("confirm"))
        assertTrue(ServerSecurity.lowerings(enabled, enabled.toValues().copy(manifestFlash = false)).isEmpty())
    }

    @Test
    fun `the flash with a manifest changes nothing when untouched or fixed by the environment of the server`() {
        val o = ServerSecurity.parse(withManifest)!!
        assertNull(ServerSecurity.patch(o, o.toValues()))
        val fixed = ServerSecurity.parse("""{"updateManifest":{"flashEnabled":{"value":true,"source":"env"}}}""")!!
        assertTrue(fixed.manifestFlash!!.locked)
        assertNull(ServerSecurity.patch(fixed, fixed.toValues().copy(manifestFlash = false)))
        assertTrue(ServerSecurity.lowerings(fixed, fixed.toValues().copy(manifestFlash = false)).isEmpty())
        // another change in the same save never carries the confirmation of this switch
        val other = ServerSecurity.parse("""{"health":{"open":{"value":false,"source":"default"}},"updateManifest":{"flashEnabled":{"value":false,"source":"default"}}}""")!!
        val body = ServerSecurity.patch(other, other.toValues().copy(healthOpen = true))!!
        assertFalse(body.has("updateManifest"))
    }

    @Test
    fun `the client header carries the type and the version, and a strange version is left out`() {
        assertEquals("android/0.7.5", HydraApiClient.clientHeaderValue("0.7.5"))
        assertEquals("android/0.8.0.5", HydraApiClient.clientHeaderValue("0.8.0.5"))
        for (bad in listOf(null, "", "a b", "0.7.5/x", "0.7.5\r\nx: 1", "9".repeat(25), "ü")) {
            assertEquals("android", HydraApiClient.clientHeaderValue(bad))
        }
        assertEquals("android/" + "9".repeat(24), HydraApiClient.clientHeaderValue("9".repeat(24)))
    }
}
