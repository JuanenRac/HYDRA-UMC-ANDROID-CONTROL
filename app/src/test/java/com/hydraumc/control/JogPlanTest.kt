// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/test/java/com/hydraumc/control/JogPlanTest.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import com.hydraumc.control.model.parol6JointsToCartesian
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A jog starts where the joints put the tool, not at the position the server happens to hold. */
class JogPlanTest {
    private val home = doubleArrayOf(0.0, -25.0, 20.0, 0.0, 0.0, 0.0)

    private fun send(joints: DoubleArray, axis: String, amount: Double): JogPlan.Send =
        JogPlanner.parol6(joints, mapOf(axis to amount)) { 0.0 } as JogPlan.Send

    @Test
    fun theFirstStepAfterHomeIsSmallEvenWithAStoredPositionOfZero() {
        for (axis in listOf("x", "y", "z")) {
            val plan = JogPlanner.parol6(home, mapOf(axis to 10.0)) { 0.0 }
            assertTrue(axis, plan is JogPlan.Send)
            val joints = (plan as JogPlan.Send).joints
            for (i in home.indices) assertTrue("$axis j${i + 1}", abs(joints[i] - home[i]) <= JogPlanner.MAX_JOG_JOINT_DELTA_DEG)
        }
    }

    @Test
    fun aStepAfterTurningTheBaseKeepsTheBaseWhereItIs() {
        val turned = home.copyOf().also { it[0] = 90.0 }
        val plan = send(turned, "x", 1.0)
        assertTrue(abs(plan.joints[0] - 90.0) < 2.0)
    }

    @Test
    fun thePositionSentIsTheOneTheNewJointsGive() {
        val plan = send(home, "z", 5.0)
        val reached = parol6JointsToCartesian(plan.joints)
        for ((axis, value) in plan.axes) assertEquals(value, reached[JogPlanner.AXES.indexOf(axis)], 2.5)
    }

    @Test
    fun turningTheBaseOfAGenericArmMovesItsStoredPosition() {
        val bent = doubleArrayOf(90.0, -45.0, 45.0, 0.0, 90.0, 0.0)
        val before = JogPlanner.genericPose(bent.copyOf().also { it[0] = 0.0 })
        val changed = JogPlanner.genericPosition(bent) { before[JogPlanner.AXES.indexOf(it)] }.toMap()
        assertEquals(setOf("x", "y"), changed.keys)
        assertEquals(0.0, changed.getValue("x"), 0.001)
        assertEquals(before[0], changed.getValue("y"), 0.001)
    }

    @Test
    fun aStepOfAnArmFoldedBackMovesTheToolOnlyThatFar() {
        val folded = doubleArrayOf(0.0, -50.0, 0.0, 0.0, 0.0, 0.0)
        val from = parol6JointsToCartesian(folded)
        assertTrue("the tool is behind the axis", from[0] < -30.0)
        for (axis in listOf("x", "z")) for (step in listOf(5.0, -5.0)) {
            val plan = JogPlanner.parol6(folded, mapOf(axis to step)) { from[JogPlanner.AXES.indexOf(it)] }
            if (plan !is JogPlan.Send) continue // refused is as good: nothing moves
            val to = parol6JointsToCartesian(plan.joints)
            val travel = hypot(hypot(to[0] - from[0], to[1] - from[1]), to[2] - from[2])
            assertTrue("$axis $step moved $travel mm", abs(travel - 5.0) <= 2.0)
        }
        assertTrue(JogPlanner.parol6(folded, mapOf("x" to 5.0)) { 0.0 } is JogPlan.Send)
    }

    @Test
    fun onlyAGenericArmIsLeftToTheServer() {
        assertTrue(JogPlanner.needsOwnKinematics("UR5e (6-DOF)"))
        assertTrue(JogPlanner.needsOwnKinematics("parol6 (6-dof)"))
        assertFalse(JogPlanner.needsOwnKinematics("Generic (6-DOF)"))
        assertFalse(JogPlanner.needsOwnKinematics(""))
    }
}
