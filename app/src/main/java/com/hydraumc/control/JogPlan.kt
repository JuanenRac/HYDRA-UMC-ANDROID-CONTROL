// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - app/src/main/java/com/hydraumc/control/JogPlan.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import com.hydraumc.control.model.parol6CartesianToJointsOrNull
import com.hydraumc.control.model.parol6JointsToCartesian
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** What a jog of the arm has to send, worked out from the joints it has now. */
sealed interface JogPlan {
    /** The joints to send and, for each axis whose stored value changes, the absolute value it ends at. */
    class Send(val joints: DoubleArray, val axes: List<Pair<String, Double>>) : JogPlan
    object OutOfReach : JogPlan
    /** One step would swing a joint further than [MAX_JOG_JOINT_DELTA_DEG]. */
    object Swing : JogPlan
}

object JogPlanner {
    /** The largest swing of one joint a single step may ask for (the limit of HYDRA-UMC-STUDIO). */
    const val MAX_JOG_JOINT_DELTA_DEG = 20.0
    const val PAROL6 = "Parol6 (6-DOF)"
    val AXES = listOf("x", "y", "z", "a", "b", "c")

    /** The models that need kinematics of their own: the server cannot solve a jog for them. */
    private val MODELS_WITH_OWN_KINEMATICS = setOf(
        PAROL6, "Faze4 (6-DOF)", "AR3 (6-DOF)", "AR4 (6-DOF)", "UR3e (6-DOF)", "UR5e (6-DOF)", "UR10e (6-DOF)",
        "UR16e (6-DOF)", "UR20 (6-DOF)", "xArm6 (6-DOF)", "Lite 6 (6-DOF)", "e.DO (6-DOF)", "Gen3 Lite (6-DOF)",
        "M-710iC (6-DOF)", "SO-ARM100 (5-DOF)", "Gen2 (6-DOF)", "PiPER (6-DOF)", "Z1 (6-DOF)", "ViperX 300 (6-DOF)",
        "WidowX 250 (6-DOF)", "Koch v1.1 (5-DOF)", "UR3 (6-DOF)", "UR5 (6-DOF)", "UR10 (6-DOF)",
    )

    fun needsOwnKinematics(model: String): Boolean = MODELS_WITH_OWN_KINEMATICS.any { it.equals(model.trim(), ignoreCase = true) }

    /**
     * A Parol6 step of [delta] (axis to millimetres or degrees) from [joints]; [stored] is the position the server has.
     * The start is where the joints put the tool, never [stored].
     */
    fun parol6(joints: DoubleArray, delta: Map<String, Double>, stored: (String) -> Double): JogPlan {
        val from = parol6JointsToCartesian(joints)
        val to = DoubleArray(6) { from[it] + (delta[AXES[it]] ?: 0.0) }
        val next = parol6CartesianToJointsOrNull(to[0], to[1], to[2], to[3], to[4], to[5], near = joints) ?: return JogPlan.OutOfReach
        if (next.indices.any { abs(next[it] - joints[it]) > MAX_JOG_JOINT_DELTA_DEG }) return JogPlan.Swing
        return JogPlan.Send(next, stale(to, delta.keys, stored))
    }

    /** After the base turned: the axes of [stored] that no longer say where the tool of a Parol6 is. */
    fun parol6Position(joints: DoubleArray, stored: (String) -> Double): List<Pair<String, Double>> =
        stale(parol6JointsToCartesian(joints), emptySet(), stored)

    /** After the base turned: the same as [parol6Position] for a generic arm (the two links the server solves). */
    fun genericPosition(joints: DoubleArray, stored: (String) -> Double): List<Pair<String, Double>> =
        stale(genericPose(joints), emptySet(), stored)

    /** Where the generic two-link arm puts the tool (x, y, z, a, b, c), the formula of the server. */
    fun genericPose(joints: DoubleArray): DoubleArray {
        val shoulder = Math.toRadians(-joints[1])
        val elbow = Math.toRadians(joints[2])
        val reach = 160.0 * sin(shoulder) + 200.0 * sin(shoulder + elbow)
        return doubleArrayOf(
            reach * cos(Math.toRadians(joints[0])),
            reach * sin(Math.toRadians(joints[0])),
            160.0 * cos(shoulder) + 200.0 * cos(shoulder + elbow) + 195.0,
            joints[3],
            joints[4] + joints[1] - joints[2] + 180.0,
            joints[5],
        )
    }

    private fun stale(to: DoubleArray, moved: Set<String>, stored: (String) -> Double): List<Pair<String, Double>> =
        AXES.indices.filter { AXES[it] in moved || abs(to[it] - stored(AXES[it])) > 0.5 }.map { AXES[it] to to[it] }
}
