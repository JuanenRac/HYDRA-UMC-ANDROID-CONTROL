// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/network/SafetyLimitsAdminTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The reading of the safety limits of the server, the body of a change, the changes that ask first and the reinforced confirmation. */
@RunWith(RobolectricTestRunner::class)
class SafetyLimitsAdminTest {

    private val answer = """{"limits":{
        "jog":{"armRequired":true,"armTtlMs":30000,"default":{"maxAmount":100,"maxAbsolute":1000},"models":{"Parol6 (6-DOF)":{"maxAmount":50}}},
        "temperature":{"default":{"bedMaxC":110},"models":{"parol6":{"bedMaxC":90}}},
        "claims":{"requireControllerId":true},
        "audit":{"motionIntervalSeconds":10},
        "motion":{"enabled":false,"maxPreset":"slow","defaultPreset":"slow","allowedTypes":["joint","jog","bogus"],
          "presets":{"slow":{"tcp_speed_limit_mm_s":50},"medium":{"tcp_speed_limit_mm_s":150},"fast":{"tcp_speed_limit_mm_s":999}}}},
      "defaults":{"jog":{"armRequired":false,"armTtlMs":60000,"default":{"maxAmount":100,"maxAbsolute":1000}}},
      "hardLimits":{"jogMaxAmount":1000,"jogMaxAbsolute":10000,"armTtlMs":{"min":1000,"max":600000},"bedMaxC":300,"auditMotionIntervalSeconds":{"min":0,"max":3600}}}"""

    private fun state() = SafetyLimitsAdmin.parse(answer)!!

    private fun form() = SafetyLimitsAdmin.formOf(state().limits)

    @Test
    fun `the answer is read and a value it does not understand keeps the conservative one`() {
        val limits = state().limits
        assertTrue(limits.armRequired)
        assertEquals(30_000L, limits.armTtlMs)
        assertEquals(50.0, limits.jogModels.getValue("parol6").maxAmount!!, 0.0)
        assertEquals(90.0, limits.bedModels.getValue("parol6"), 0.0)
        assertTrue(limits.requireControllerId)
        assertFalse(limits.motion.enabled)
        assertEquals(listOf("joint", "jog"), limits.motion.allowedTypes)
        // the fast ceiling is above the hard 250: it is not used
        assertEquals(250.0, limits.motion.tcpSpeedMmS.getValue("fast"), 0.0)
        assertEquals(10000.0, state().hard.jogMaxAbsolute, 0.0)
    }

    @Test
    fun `a text that is not an object or a server without the motion section gives the defaults`() {
        assertNull(SafetyLimitsAdmin.parse("not json"))
        val old = SafetyLimitsAdmin.parse("""{"limits":{"jog":{"armRequired":false}}}""")!!
        assertFalse(old.limits.motion.enabled)
        assertEquals(SafetyLimitsAdmin.FALLBACK_HARD, old.hard)
    }

    @Test
    fun `a form that is not touched sends nothing`() {
        val result = SafetyLimitsAdmin.patchFor(state(), form())
        assertTrue(result.ok)
        assertEquals(0, result.patch!!.length())
    }

    @Test
    fun `only what changed is sent and the motion section travels under its own key`() {
        val f = form().copy(auditMotionSeconds = "30")
        val patch = SafetyLimitsAdmin.patchFor(state(), f).patch!!
        assertEquals(setOf("audit"), patch.keys().asSequence().toSet())
        assertEquals(30, patch.getJSONObject("audit").getInt("motionIntervalSeconds"))
        val m = form().copy(motion = form().motion.copy(enabled = true))
        val motionPatch = SafetyLimitsAdmin.patchFor(state(), m).patch!!
        assertEquals(setOf("motion"), motionPatch.keys().asSequence().toSet())
        assertTrue(motionPatch.getJSONObject("motion").getBoolean("enabled"))
    }

    @Test
    fun `numbers are checked against the ceilings the server reported`() {
        val hard = state().hard
        assertEquals(SafetyProblem.NUMBER, SafetyLimitsAdmin.buildPatch(form().copy(defaultMaxAmount = "abc"), hard).problem)
        assertEquals(SafetyProblem.RANGE, SafetyLimitsAdmin.buildPatch(form().copy(defaultMaxAmount = "1001"), hard).problem)
        assertEquals(SafetyProblem.RANGE, SafetyLimitsAdmin.buildPatch(form().copy(defaultBedMaxC = "0"), hard).problem)
        assertEquals(SafetyProblem.RANGE, SafetyLimitsAdmin.buildPatch(form().copy(armTtlSeconds = "0.5"), hard).problem)
        assertEquals(SafetyProblem.RANGE_FROM_ZERO, SafetyLimitsAdmin.buildPatch(form().copy(auditMotionSeconds = "3601"), hard).problem)
        assertEquals(SafetyProblem.NUMBER, SafetyLimitsAdmin.buildPatch(form().copy(auditMotionSeconds = "1.5"), hard).problem)
        assertEquals("defaultMaxAmount", SafetyLimitsAdmin.buildPatch(form().copy(defaultMaxAmount = ""), hard).field)
    }

    @Test
    fun `the per model rows must have a name, be unique and stay inside the ceilings`() {
        val hard = state().hard
        val rows = form().rows
        assertEquals(SafetyProblem.MODEL, SafetyLimitsAdmin.buildPatch(form().copy(rows = rows + SafetyModelRow(" ", "1", "", "")), hard).problem)
        assertEquals(SafetyProblem.DUPLICATE, SafetyLimitsAdmin.buildPatch(form().copy(rows = rows + SafetyModelRow("Parol6 (x)", "1", "", "")), hard).problem)
        assertEquals(SafetyProblem.RANGE, SafetyLimitsAdmin.buildPatch(form().copy(rows = listOf(SafetyModelRow("faze4", "5000", "", ""))), hard).problem)
        val removed = SafetyLimitsAdmin.buildPatch(form().copy(rows = listOf(SafetyModelRow("parol6", "", "", ""))), hard).patch!!
        assertEquals(0, removed.getJSONObject("jog").getJSONObject("models").length())
        assertEquals(0, removed.getJSONObject("temperature").getJSONObject("models").length())
    }

    @Test
    fun `the motion ceilings are above 0, at most 250 and never lower for a faster preset`() {
        val m = form().motion
        fun with(slow: String = "50", medium: String = "150", fast: String = "250", max: String = "slow", default: String = "slow") =
            SafetyLimitsAdmin.buildMotionPatch(m.copy(tcp = mapOf("slow" to slow, "medium" to medium, "fast" to fast), maxPreset = max, defaultPreset = default))
        assertTrue(with().ok)
        assertEquals(SafetyProblem.RANGE, with(fast = "251").problem)
        assertEquals(SafetyProblem.RANGE, with(slow = "0").problem)
        assertEquals(SafetyProblem.NUMBER, with(medium = "").problem)
        assertEquals(SafetyProblem.MOTION_ORDER, with(slow = "200", medium = "100").problem)
        assertEquals(SafetyProblem.MOTION_DEFAULT_ABOVE_MAX, with(max = "slow", default = "fast").problem)
        val body = with(max = "medium", default = "slow").patch!!
        assertEquals("medium", body.getString("maxPreset"))
        assertEquals(50.0, body.getJSONObject("presets").getJSONObject("slow").getDouble("tcp_speed_limit_mm_s"), 0.0)
        assertFalse(body.getBoolean("enabled"))
    }

    @Test
    fun `what lowers a protection is listed and what tightens one is not`() {
        val before = form()
        assertTrue(SafetyLimitsAdmin.lowerings(before, before).isEmpty())
        assertEquals(listOf(SafetyLowering.JOG_ARM_OFF), SafetyLimitsAdmin.lowerings(before, before.copy(armRequired = false)))
        assertEquals(listOf(SafetyLowering.CONTROLLER_ID_OFF), SafetyLimitsAdmin.lowerings(before, before.copy(requireControllerId = false)))
        assertEquals(listOf(SafetyLowering.ARM_TTL_RAISED), SafetyLimitsAdmin.lowerings(before, before.copy(armTtlSeconds = "40")))
        assertEquals(listOf(SafetyLowering.AUDIT_LESS_OFTEN), SafetyLimitsAdmin.lowerings(before, before.copy(auditMotionSeconds = "20")))
        assertEquals(listOf(SafetyLowering.JOG_LIMIT_RAISED), SafetyLimitsAdmin.lowerings(before, before.copy(defaultMaxAmount = "200")))
        assertEquals(listOf(SafetyLowering.BED_LIMIT_RAISED), SafetyLimitsAdmin.lowerings(before, before.copy(defaultBedMaxC = "120")))
        // removing a limit of a model falls back to the default, which may be higher
        assertEquals(listOf(SafetyLowering.JOG_LIMIT_RAISED, SafetyLowering.BED_LIMIT_RAISED), SafetyLimitsAdmin.lowerings(before, before.copy(rows = emptyList())))
        // tightening asks nothing
        val tighter = before.copy(armTtlSeconds = "10", auditMotionSeconds = "5", defaultMaxAmount = "50", defaultBedMaxC = "100", armRequired = true)
        assertTrue(SafetyLimitsAdmin.lowerings(before, tighter).isEmpty())
    }

    @Test
    fun `a model row that raises what the model gets is a lowering and one that tightens it is not`() {
        val before = form()
        val raising = before.copy(rows = before.rows + SafetyModelRow("other", "1000", "", ""))
        assertEquals(listOf(SafetyLowering.JOG_LIMIT_RAISED), SafetyLimitsAdmin.lowerings(before, raising))
        val hotter = before.copy(rows = before.rows + SafetyModelRow("other", "", "", "200"))
        assertEquals(listOf(SafetyLowering.BED_LIMIT_RAISED), SafetyLimitsAdmin.lowerings(before, hotter))
        val tighter = before.copy(rows = before.rows + SafetyModelRow("other", "10", "100", "50"))
        assertTrue(SafetyLimitsAdmin.lowerings(before, tighter).isEmpty())
    }

    @Test
    fun `the motion section lowers a protection when it is turned on, raised or widened`() {
        val before = form()
        val m = before.motion
        assertEquals(listOf(SafetyLowering.MOTION_ON), SafetyLimitsAdmin.lowerings(before, before.copy(motion = m.copy(enabled = true))))
        assertEquals(listOf(SafetyLowering.MOTION_PRESET_RAISED), SafetyLimitsAdmin.lowerings(before, before.copy(motion = m.copy(maxPreset = "fast"))))
        assertEquals(listOf(SafetyLowering.MOTION_TYPE_ADDED), SafetyLimitsAdmin.lowerings(before, before.copy(motion = m.copy(allowedTypes = m.allowedTypes + "home"))))
        assertEquals(listOf(SafetyLowering.MOTION_TCP_RAISED), SafetyLimitsAdmin.lowerings(before, before.copy(motion = m.copy(tcp = m.tcp + ("slow" to "60")))))
        // turning it off, a lower preset, one type fewer or a lower ceiling ask nothing
        val on = before.copy(motion = m.copy(enabled = true, maxPreset = "fast"))
        assertTrue(SafetyLimitsAdmin.lowerings(on, before).isEmpty())
    }

    @Test
    fun `the sections named on the phone never carry a value`() {
        val patch = JSONObject().put("motion", JSONObject().put("enabled", true)).put("audit", JSONObject().put("motionIntervalSeconds", 5))
        assertEquals("audit, motion", SafetyLimitsAdmin.sectionsOf(patch))
    }

    @Test
    fun `a model name is the same with or without its parenthesis and case`() {
        assertEquals("parol6", SafetyLimitsAdmin.modelKey("Parol6 (6-DOF)"))
        assertEquals("", SafetyLimitsAdmin.modelKey(null))
        assertNotNull(state().limits.jogModels["parol6"])
    }

    @Test
    fun `the reinforced confirmation asks only for a change that lowers a protection`() {
        assertFalse(SafetyConfirmation.needed(emptyList()))
        assertTrue(SafetyConfirmation.needed(listOf(SafetyLowering.MOTION_ON)))
        assertEquals(emptyList<String>(), SafetyConfirmation.steps(emptyList(), true))
        assertEquals(listOf("word", "device_lock"), SafetyConfirmation.steps(listOf(SafetyLowering.MOTION_ON), true))
        assertEquals(listOf("word"), SafetyConfirmation.steps(listOf(SafetyLowering.MOTION_ON), false))
        assertTrue(SafetyConfirmation.wordMatches("  confirm ", "CONFIRM"))
        assertFalse(SafetyConfirmation.wordMatches("confirma", "CONFIRM"))
        assertFalse(SafetyConfirmation.wordMatches("", ""))
    }
}
