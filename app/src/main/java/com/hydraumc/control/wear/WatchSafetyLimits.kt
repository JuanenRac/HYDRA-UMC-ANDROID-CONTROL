// =============================================================================
// HYDRA-UMC-ANDROID-CONTROL - wear/WatchSafetyLimits.kt
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
// The safety limits on the wrist: the watch shows four of them and can change them, but only in the safe direction. The phone reads the limits
// from the server, applies a change of the watch only when it does not lower a protection and otherwise answers "needs_phone": the person then
// makes the change in the app with its reinforced confirmation (a typed word and the unlock of the phone). Same rules as the watch applies when it
// receives the answer (docs/watch_relay_contract.json, "safety_limits_status" and "safety_limits_change").
package com.hydraumc.control.wear

import com.hydraumc.control.network.MOTION_PRESETS
import com.hydraumc.control.network.SafetyConfirmation
import com.hydraumc.control.network.SafetyForm
import com.hydraumc.control.network.SafetyLimitsAdmin
import com.hydraumc.control.network.SafetyLimitsState
import org.json.JSONObject

/** The four limits the watch can read and change. */
object WatchSafetyFields {
    const val ARM_REQUIRED = "armRequired"
    const val REQUIRE_CONTROLLER = "requireControllerId"
    const val MOTION_ENABLED = "motionEnabled"
    const val MOTION_MAX_PRESET = "motionMaxPreset"
    val ALL: List<String> = listOf(ARM_REQUIRED, REQUIRE_CONTROLLER, MOTION_ENABLED, MOTION_MAX_PRESET)
}

/** What the phone answers: the four limits as the server holds them, and what became of a change the watch asked for. */
data class WatchSafetyLimitsStatus(
    val armRequired: Boolean,
    val requireControllerId: Boolean,
    val motionEnabled: Boolean,
    val motionMaxPreset: String,
    val auditSeconds: Int,
    /** null for a plain reading; "applied", "needs_phone" or "refused" after a change. */
    val outcome: String? = null,
    val protocolVersion: Int = PROTOCOL_VERSION,
) {
    init {
        require(protocolVersion == PROTOCOL_VERSION) { "unsupported safety limits protocol version" }
        require(motionMaxPreset in MOTION_PRESETS) { "a preset of the motion request" }
        require(auditSeconds in 0..3600) { "audit seconds must be from 0 to 3600" }
        require(outcome == null || outcome in OUTCOMES) { "an outcome of a change" }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("type", "safety_limits_status")
        .put("protocolVersion", protocolVersion)
        .put("armRequired", armRequired)
        .put("requireControllerId", requireControllerId)
        .put("motionEnabled", motionEnabled)
        .put("motionMaxPreset", motionMaxPreset)
        .put("auditSeconds", auditSeconds)
        .apply { outcome?.let { put("outcome", it) } }

    companion object {
        const val PROTOCOL_VERSION = 1
        val OUTCOMES: Set<String> = setOf("applied", "needs_phone", "refused")

        fun fromJson(json: JSONObject): WatchSafetyLimitsStatus {
            require(json.getString("type") == "safety_limits_status") { "unexpected safety limits type" }
            return WatchSafetyLimitsStatus(
                armRequired = json.get("armRequired") as? Boolean ?: throw IllegalArgumentException("armRequired must be true or false"),
                requireControllerId = json.get("requireControllerId") as? Boolean ?: throw IllegalArgumentException("requireControllerId must be true or false"),
                motionEnabled = json.get("motionEnabled") as? Boolean ?: throw IllegalArgumentException("motionEnabled must be true or false"),
                motionMaxPreset = json.getString("motionMaxPreset"),
                auditSeconds = json.getInt("auditSeconds"),
                outcome = if (json.has("outcome")) json.getString("outcome") else null,
                protocolVersion = json.getInt("protocolVersion"),
            )
        }

        /** The four limits of what the server reports, with the [outcome] of a change when there was one. */
        fun of(state: SafetyLimitsState, outcome: String? = null): WatchSafetyLimitsStatus = WatchSafetyLimitsStatus(
            armRequired = state.limits.armRequired,
            requireControllerId = state.limits.requireControllerId,
            motionEnabled = state.limits.motion.enabled,
            motionMaxPreset = state.limits.motion.maxPreset,
            auditSeconds = state.limits.auditMotionSeconds.coerceIn(0, 3600),
            outcome = outcome,
        )
    }
}

/** What the watch asks for: one of the four limits set to a value. */
data class WatchSafetyLimitsChange(
    val requestId: String,
    val field: String,
    val value: String,
    val protocolVersion: Int = WatchSafetyLimitsStatus.PROTOCOL_VERSION,
) {
    init {
        require(protocolVersion == WatchSafetyLimitsStatus.PROTOCOL_VERSION) { "unsupported safety limits protocol version" }
        require(REQUEST_ID.matches(requestId)) { "requestId must contain 1-64 letters, digits, _ or -" }
        require(field in WatchSafetyFields.ALL) { "a limit the watch can change" }
        require(if (field == WatchSafetyFields.MOTION_MAX_PRESET) value in MOTION_PRESETS else value == "true" || value == "false") { "a value for the limit" }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("type", "safety_limits_change")
        .put("protocolVersion", protocolVersion)
        .put("requestId", requestId)
        .put("field", field)
        .put("value", value)

    companion object {
        private val REQUEST_ID = Regex("^[A-Za-z0-9_-]{1,64}$")

        fun fromJson(json: JSONObject): WatchSafetyLimitsChange {
            require(json.getString("type") == "safety_limits_change") { "unexpected safety limits change type" }
            return WatchSafetyLimitsChange(
                requestId = json.getString("requestId"),
                field = json.getString("field"),
                value = json.getString("value"),
                protocolVersion = json.getInt("protocolVersion"),
            )
        }
    }
}

/** What the phone does with a change of the watch. */
sealed interface WatchSafetyDecision {
    /** The change does not lower a protection: send [patch] to the server. An empty patch means the server already has it. */
    data class Apply(val patch: JSONObject) : WatchSafetyDecision

    /** The change lowers a protection: only the app, with its reinforced confirmation, can make it. */
    object NeedsPhone : WatchSafetyDecision

    /** The change does not make a request the server would accept. */
    object Refused : WatchSafetyDecision
}

object WatchSafetyLimits {
    private fun rank(preset: String): Int = MOTION_PRESETS.indexOf(preset)

    /** The form with the change put in; a lower highest preset also brings the default preset down so the request stays valid. */
    fun formWith(form: SafetyForm, change: WatchSafetyLimitsChange): SafetyForm = when (change.field) {
        WatchSafetyFields.ARM_REQUIRED -> form.copy(armRequired = change.value == "true")
        WatchSafetyFields.REQUIRE_CONTROLLER -> form.copy(requireControllerId = change.value == "true")
        WatchSafetyFields.MOTION_ENABLED -> form.copy(motion = form.motion.copy(enabled = change.value == "true"))
        else -> {
            val max = change.value
            val standard = if (rank(form.motion.defaultPreset) > rank(max)) max else form.motion.defaultPreset
            form.copy(motion = form.motion.copy(maxPreset = max, defaultPreset = standard))
        }
    }

    fun decide(state: SafetyLimitsState, change: WatchSafetyLimitsChange): WatchSafetyDecision {
        val before = SafetyLimitsAdmin.formOf(state.limits)
        val after = formWith(before, change)
        if (SafetyConfirmation.needed(SafetyLimitsAdmin.lowerings(before, after))) return WatchSafetyDecision.NeedsPhone
        val built = SafetyLimitsAdmin.patchFor(state, after)
        val patch = built.patch ?: return WatchSafetyDecision.Refused
        return WatchSafetyDecision.Apply(patch)
    }
}
