// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - network/MotionPresets.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.network

import com.hydraumc.control.contracts.RobotCommandContract
import org.json.JSONObject

/**
 * The client side of the motion request of version 2.0 (POST /api/robot/{id}/motion). Off by default: a move goes out in this form only when the person turned
 * it on AND the server announces it (GET /api/motion/capability, motion_v2). Anything else is the version 1 command of always. Only the moves the request
 * carries exactly are translated (the joints, a plain jog, a jog of amount zero that only carries the joints and the reset of the arm); a jog that moves an
 * axis and carries joints solved by this phone and the moves of the XY table keep using version 1, and STOP never goes through here. The server clips the
 * request to the presets of the machine; nothing is clipped here. The same rules as HYDRA-UMC STUDIO.
 */
object MotionPresets {
    val PRESETS: List<String> = listOf("slow", "medium", "fast")
    private val JOINTS: List<String> = listOf("j1", "j2", "j3", "j4", "j5", "j6")
    private val AXES: Set<String> = setOf("x", "y", "z", "a", "b", "c")

    /** The option as the network layer reads it; set by the view model, off until the person turns it on. */
    @Volatile
    var enabled: Boolean = false

    /** The preset the requests name. */
    @Volatile
    var preset: String = "slow"

    fun cleanPreset(value: String?): String = value?.takeIf { it in PRESETS } ?: "slow"

    private fun only(json: JSONObject, allowed: Set<String>): Boolean = json.keys().asSequence().all { it in allowed }

    private fun finite(value: Any?): Boolean = value is Number && value.toDouble().let { !it.isNaN() && !it.isInfinite() }

    private fun jointMove(joints: JSONObject?): Pair<String, JSONObject>? {
        if (joints == null || !only(joints, JOINTS.toSet()) || !JOINTS.all { finite(joints.opt(it)) }) return null
        val copy = JSONObject()
        for (name in JOINTS) copy.put(name, joints.get(name))
        return "joint" to JSONObject().put("joints", copy)
    }

    private fun translate(command: String, params: JSONObject): Pair<String, JSONObject>? {
        if (command == "joints") return if (only(params, setOf("joints"))) jointMove(params.optJSONObject("joints")) else null
        if (command == RobotCommandContract.JOG) {
            if (!only(params, setOf("axis", "amount", "absolute", "target", "joints"))) return null
            if (params.has("target") && params.opt("target") != "robot") return null
            val amount = params.opt("amount")
            val absolute = params.opt("absolute") == true
            if (params.has("joints")) {
                // A jog of amount zero with all the joints only moves the joints: the server does the same with a joint move.
                return if (amount is Number && amount.toDouble() == 0.0 && !absolute) jointMove(params.optJSONObject("joints")) else null
            }
            val axis = params.opt("axis")
            if (axis !is String || axis !in AXES || !finite(amount)) return null
            val target = JSONObject().put("axis", axis).put("amount", amount)
            if (absolute) target.put("absolute", true)
            return "jog" to target
        }
        // The joints a reset carries are only the picture of this phone: the server takes the home pose of the model itself.
        if (command == RobotCommandContract.RESET && only(params, setOf("target", "joints")) && params.opt("target") == "robot") return "home" to JSONObject()
        return null
    }

    /** The version 2.0 request that says exactly what a version 1 [payload] (`{"command", "params"}`) says; null when it cannot say it. */
    fun requestFor(payload: JSONObject, preset: String): JSONObject? {
        val (type, target) = translate(payload.optString("command"), payload.optJSONObject("params") ?: JSONObject()) ?: return null
        return JSONObject().put("schema_version", "2.0").put("motion_type", type).put("target", target).put("preset", cleanPreset(preset))
    }
}
