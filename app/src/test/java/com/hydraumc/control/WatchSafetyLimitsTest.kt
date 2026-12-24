// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/WatchSafetyLimitsTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.hydraumc.control

import com.hydraumc.control.contracts.WatchAssistantReply
import com.hydraumc.control.contracts.WatchServerSecurityStatus
import com.hydraumc.control.contracts.WatchSystemStatus
import com.hydraumc.control.contracts.WatchVoiceTurn
import com.hydraumc.control.network.SafetyLimitsAdmin
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The four safety limits on the wrist: what the phone applies, what it sends back to the app, and the two new routes of the relay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchSafetyLimitsTest {
    private val answer = """{"limits":{
        "jog":{"armRequired":true,"armTtlMs":30000,"default":{"maxAmount":100,"maxAbsolute":1000}},
        "claims":{"requireControllerId":true},
        "audit":{"motionIntervalSeconds":10},
        "motion":{"enabled":false,"maxPreset":"medium","defaultPreset":"medium"}},
      "defaults":{}}"""

    private fun state() = SafetyLimitsAdmin.parse(answer)!!

    private fun change(field: String, value: String) = WatchSafetyLimitsChange("watch-safety-1", field, value)

    @Test
    fun `a change that tightens a limit is applied and carries only that limit`() {
        val decision = WatchSafetyLimits.decide(state(), change(WatchSafetyFields.MOTION_MAX_PRESET, "slow"))
        val patch = (decision as WatchSafetyDecision.Apply).patch
        assertEquals(setOf("motion"), patch.keys().asSequence().toSet())
        assertEquals("slow", patch.getJSONObject("motion").getString("maxPreset"))
        // the default preset comes down with the highest one, so the request stays valid
        assertEquals("slow", patch.getJSONObject("motion").getString("defaultPreset"))
    }

    @Test
    fun `a change that lowers a protection is left to the phone`() {
        assertEquals(WatchSafetyDecision.NeedsPhone, WatchSafetyLimits.decide(state(), change(WatchSafetyFields.ARM_REQUIRED, "false")))
        assertEquals(WatchSafetyDecision.NeedsPhone, WatchSafetyLimits.decide(state(), change(WatchSafetyFields.REQUIRE_CONTROLLER, "false")))
        assertEquals(WatchSafetyDecision.NeedsPhone, WatchSafetyLimits.decide(state(), change(WatchSafetyFields.MOTION_ENABLED, "true")))
        assertEquals(WatchSafetyDecision.NeedsPhone, WatchSafetyLimits.decide(state(), change(WatchSafetyFields.MOTION_MAX_PRESET, "fast")))
    }

    @Test
    fun `a change that already holds sends nothing to the server`() {
        val decision = WatchSafetyLimits.decide(state(), change(WatchSafetyFields.ARM_REQUIRED, "true"))
        assertEquals(0, (decision as WatchSafetyDecision.Apply).patch.length())
    }

    @Test
    fun `the status carries the four limits and writes back as it was read`() {
        val status = WatchSafetyLimitsStatus.of(state(), "needs_phone")
        assertTrue(status.armRequired)
        assertTrue(status.requireControllerId)
        assertFalse(status.motionEnabled)
        assertEquals("medium", status.motionMaxPreset)
        assertEquals(status, WatchSafetyLimitsStatus.fromJson(status.toJson()))
        assertEquals("safety_limits_status", status.toJson().getString("type"))
    }

    @Test
    fun `the contract vectors of the safety limits are accepted or refused as the file says`() {
        val contract = JSONObject(File("../docs/watch_relay_contract.json").readText())
        fun parse(vector: JSONObject) {
            when (vector.getString("type")) {
                "safety_limits_status" -> WatchSafetyLimitsStatus.fromJson(vector)
                "safety_limits_change" -> WatchSafetyLimitsChange.fromJson(vector)
                else -> return
            }
        }
        val valid = contract.getJSONArray("valid")
        var accepted = 0
        for (i in 0 until valid.length()) {
            val vector = valid.getJSONObject(i)
            if (!vector.getString("type").startsWith("safety_limits")) continue
            parse(vector)
            accepted++
        }
        assertEquals(4, accepted)
        val invalid = contract.getJSONArray("invalid")
        var refused = 0
        for (i in 0 until invalid.length()) {
            val vector = invalid.getJSONObject(i)
            if (!vector.getString("type").startsWith("safety_limits")) continue
            try {
                parse(vector)
                fail("accepted an invalid message (${vector.getString("why")})")
            } catch (_: Exception) {
                refused++
            }
        }
        assertTrue(refused >= 9)
    }

    // ----- the two routes of the relay ------------------------------------------------------------------------------

    private class Sent(val nodeId: String, val path: String, val json: JSONObject)

    private class Backend : WatchRelayBackend {
        var read: suspend () -> WatchSafetyLimitsStatus? = { null }
        var changed: suspend (WatchSafetyLimitsChange) -> WatchSafetyLimitsStatus? = { null }
        override suspend fun voiceTurn(turn: WatchVoiceTurn): WatchAssistantReply = error("not used")
        override suspend fun systemStatus(): WatchSystemStatus = error("not used")
        override suspend fun serverSecurity(): WatchServerSecurityStatus? = error("not used")
        override suspend fun presence(body: JSONObject) = Unit
        override suspend fun voiceConfirm(confirm: WatchVoiceConfirm): WatchAssistantReply = error("not used")
        override suspend fun safetyLimits() = read.invoke()
        override suspend fun changeSafetyLimits(change: WatchSafetyLimitsChange) = changed.invoke(change)
    }

    private class Flags : WatchRelayFlags {
        override suspend fun presenceRelay() = true
        override suspend fun voiceConfirmRelay() = true
    }

    private fun TestScope.rig(): Triple<MutableList<Sent>, Backend, WatchRelayHandler> {
        val sent = mutableListOf<Sent>()
        val backend = Backend()
        val handler = WatchRelayHandler(
            requests = BoundedRequestScope(CoroutineScope(StandardTestDispatcher(testScheduler))),
            backend = backend,
            sender = MessageSender { node, path, payload -> sent += Sent(node, path, JSONObject(payload.decodeToString())) },
            flags = Flags(),
            texts = WatchRelayTexts("no connection", "offline", "server unreachable", "confirmation is off"),
            requestTimeoutMs = 1_000L,
        )
        return Triple(sent, backend, handler)
    }

    @Test
    fun `the request for the limits is answered on its own path and an unreachable server gives the offline card`() = runTest {
        val (sent, backend, handler) = rig()
        backend.read = { WatchSafetyLimitsStatus.of(state()) }
        handler.onMessage(WatchRelayPaths.SAFETY_LIMITS_REQUEST, "node-1", "{}".encodeToByteArray())
        advanceUntilIdle()
        assertEquals(WatchRelayPaths.SAFETY_LIMITS, sent.single().path)
        assertEquals("medium", sent.single().json.getString("motionMaxPreset"))
        sent.clear()
        backend.read = { null }
        handler.onMessage(WatchRelayPaths.SAFETY_LIMITS_REQUEST, "node-1", "{}".encodeToByteArray())
        advanceUntilIdle()
        assertEquals(WatchRelayPaths.SYSTEM_STATUS, sent.single().path)
    }

    @Test
    fun `a change of the watch goes to the backend and the answer says what became of it`() = runTest {
        val (sent, backend, handler) = rig()
        val seen = mutableListOf<WatchSafetyLimitsChange>()
        backend.changed = { c ->
            seen += c
            WatchSafetyLimitsStatus.of(state(), "needs_phone")
        }
        handler.onMessage(WatchRelayPaths.SAFETY_LIMITS_CHANGE, "node-1", change(WatchSafetyFields.ARM_REQUIRED, "false").toJson().toString().encodeToByteArray())
        advanceUntilIdle()
        assertEquals(listOf("armRequired"), seen.map { it.field })
        assertEquals(WatchRelayPaths.SAFETY_LIMITS, sent.single().path)
        assertEquals("needs_phone", sent.single().json.getString("outcome"))
    }

    @Test
    fun `a change that is not well formed is dropped without touching the server`() = runTest {
        val (sent, backend, handler) = rig()
        var called = false
        backend.changed = {
            called = true
            null
        }
        val bad = change(WatchSafetyFields.ARM_REQUIRED, "true").toJson().put("field", "jogMaxAmount")
        handler.onMessage(WatchRelayPaths.SAFETY_LIMITS_CHANGE, "node-1", bad.toString().encodeToByteArray())
        handler.onMessage(WatchRelayPaths.SAFETY_LIMITS_CHANGE, "node-1", "not json".encodeToByteArray())
        advanceUntilIdle()
        assertFalse(called)
        assertTrue(sent.isEmpty())
    }
}
