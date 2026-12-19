// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/network/MotionPresetsTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The motion request of version 2.0: what each command becomes, and that it is only sent with the option on and the capability announced. */
@RunWith(RobolectricTestRunner::class)
class MotionPresetsTest {
    private lateinit var server: MockWebServer
    private val joints get() = JSONObject().put("j1", 1).put("j2", 2).put("j3", 3).put("j4", 4).put("j5", 5).put("j6", 6)

    private fun payload(command: String, params: JSONObject) = JSONObject().put("command", command).put("params", params)

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun stop() {
        MotionPresets.enabled = false
        MotionPresets.preset = "slow"
        server.shutdown()
    }

    @Test
    fun translatesOnlyWhatItCanSayExactly() {
        val jog = MotionPresets.requestFor(payload("jog", JSONObject().put("axis", "x").put("amount", 5).put("target", "robot")), "medium")!!
        assertEquals("jog", jog.getString("motion_type"))
        assertEquals("medium", jog.getString("preset"))
        assertEquals("joint", MotionPresets.requestFor(payload("jog", JSONObject().put("axis", "x").put("amount", 0).put("joints", joints)), "slow")!!.getString("motion_type"))
        assertEquals("home", MotionPresets.requestFor(payload("reset", JSONObject().put("target", "robot")), "slow")!!.getString("motion_type"))
        assertNull(MotionPresets.requestFor(payload("jog", JSONObject().put("axis", "x").put("amount", 5).put("joints", joints)), "slow"))
        assertNull(MotionPresets.requestFor(payload("jog", JSONObject().put("axis", "tx").put("amount", 5)), "slow"))
        assertNull(MotionPresets.requestFor(payload("reset", JSONObject().put("target", "xytable")), "slow"))
        assertNull(MotionPresets.requestFor(JSONObject().put("command", "stop"), "slow"))
        assertEquals("slow", MotionPresets.cleanPreset("warp"))
    }

    @Test
    fun usesTheMotionRouteOnlyWhenOnAndAnnounced() = runBlocking {
        val client = HydraApiClient("127.0.0.1", server.port)
        val jog = { payload("jog", JSONObject().put("axis", "x").put("amount", 1).put("target", "robot")) }
        MotionPresets.enabled = true
        server.enqueue(MockResponse().setBody("""{"success":true}"""))
        client.postRobotCommand(1, jog())
        assertEquals("/api/robot/1/command", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"motion_v2":true}"""))
        assertTrue(client.refreshMotionCapability())
        server.takeRequest()
        server.enqueue(MockResponse().setBody("""{"success":true}"""))
        client.postRobotCommand(1, jog())
        val sent = server.takeRequest()
        assertEquals("/api/robot/1/motion", sent.path)
        assertFalse(JSONObject(sent.body.readUtf8()).has("controllerId"))

        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"off","code":"motion-v2-disabled"}"""))
        runCatching { client.postRobotCommand(1, jog()) }
        assertFalse(client.motionAnnounced)
    }
}
