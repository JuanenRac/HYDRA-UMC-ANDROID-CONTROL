// =============================================================================
// HYDRA-UMC CONTROL - the safety limits of the server an administrator can read and change
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
// The limits every client is held to (GET /api/safety-limits, changed by an administrator with PUT /api/admin/safety-limits): the size
// of a jog, the arming of the jog, the hottest bed, the controller id of a reservation, how often a stream of jogs is audited and the
// motion request of version 2.0 with its presets (off as shipped). This file reads the answer tolerantly (a server that predates a
// section keeps the conservative defaults), turns the form of the screen into a request that carries only what changed, and says which
// changes lower the protection so the screen can ask first. The server checks everything again. Evidence: simulator for the motion
// section; nothing here has moved a real robot.
package com.hydraumc.control.network

import org.json.JSONArray
import org.json.JSONObject

/** The three presets of the motion request, from the slowest to the fastest. */
val MOTION_PRESETS: List<String> = listOf("slow", "medium", "fast")

/** The motion types the server can take. */
val MOTION_TYPES: List<String> = listOf("joint", "jog", "home", "stop_ramp")

/** The ceiling of the speed of the tool that no file and no request can pass (mm/s). */
const val MOTION_TCP_HARD_MM_S: Double = 250.0

data class JogBounds(val maxAmount: Double?, val maxAbsolute: Double?)

/** The motion request of version 2.0 as the server reports it. */
data class MotionSettings(
    val enabled: Boolean,
    val maxPreset: String,
    val defaultPreset: String,
    val allowedTypes: List<String>,
    val tcpSpeedMmS: Map<String, Double>,
)

/** The `limits` (or `defaults`) object of the answer. */
data class SafetyLimitsConfig(
    val armRequired: Boolean,
    val armTtlMs: Long,
    val jogDefault: JogBounds,
    val jogModels: Map<String, JogBounds>,
    val bedDefaultC: Double,
    val bedModels: Map<String, Double>,
    val requireControllerId: Boolean,
    val auditMotionSeconds: Int,
    val motion: MotionSettings,
)

/** The ceilings no limit can pass. */
data class SafetyHardLimits(
    val jogMaxAmount: Double,
    val jogMaxAbsolute: Double,
    val armTtlMinMs: Long,
    val armTtlMaxMs: Long,
    val bedMaxC: Double,
    val auditMin: Int,
    val auditMax: Int,
)

data class SafetyLimitsState(val limits: SafetyLimitsConfig, val defaults: SafetyLimitsConfig, val hard: SafetyHardLimits)

/** One row of the per-model table, as typed. An empty value falls back to the default. */
data class SafetyModelRow(val model: String, val maxAmount: String, val maxAbsolute: String, val bedMaxC: String)

/** The motion section as typed. */
data class MotionForm(
    val enabled: Boolean,
    val maxPreset: String,
    val defaultPreset: String,
    val allowedTypes: Set<String>,
    val tcp: Map<String, String>,
)

/** The whole screen as typed (text, so a half-typed number is not lost). */
data class SafetyForm(
    val armRequired: Boolean,
    val armTtlSeconds: String,
    val requireControllerId: Boolean,
    val auditMotionSeconds: String,
    val defaultMaxAmount: String,
    val defaultMaxAbsolute: String,
    val defaultBedMaxC: String,
    val rows: List<SafetyModelRow>,
    val motion: MotionForm,
)

/** Why the form cannot be sent. The screen has a sentence for each. */
enum class SafetyProblem { NUMBER, RANGE, RANGE_FROM_ZERO, MODEL, DUPLICATE, MOTION_ORDER, MOTION_DEFAULT_ABOVE_MAX }

data class SafetyPatchResult(val patch: JSONObject?, val problem: SafetyProblem?, val field: String?) {
    val ok: Boolean get() = patch != null
}

/** The changes that lower the protection; the screen has a sentence for each. */
enum class SafetyLowering {
    JOG_ARM_OFF,
    CONTROLLER_ID_OFF,
    ARM_TTL_RAISED,
    AUDIT_LESS_OFTEN,
    JOG_LIMIT_RAISED,
    BED_LIMIT_RAISED,
    MOTION_ON,
    MOTION_PRESET_RAISED,
    MOTION_TYPE_ADDED,
    MOTION_TCP_RAISED,
}

/** Why the limits could not be read or saved, for the sentence the screen shows. */
enum class SafetyLimitsFailure { UNAVAILABLE, SESSION, FORBIDDEN, NETWORK, REFUSED, OTHER }

object SafetyLimitsAdmin {
    val FALLBACK_HARD = SafetyHardLimits(1000.0, 10000.0, 1000L, 600_000L, 300.0, 0, 3600)

    val FALLBACK_MOTION = MotionSettings(
        enabled = false,
        maxPreset = "slow",
        defaultPreset = "slow",
        allowedTypes = MOTION_TYPES,
        tcpSpeedMmS = mapOf("slow" to 50.0, "medium" to 150.0, "fast" to 250.0),
    )

    val FALLBACK = SafetyLimitsConfig(
        armRequired = false,
        armTtlMs = 60_000L,
        jogDefault = JogBounds(100.0, 1000.0),
        jogModels = emptyMap(),
        bedDefaultC = 110.0,
        bedModels = emptyMap(),
        requireControllerId = false,
        auditMotionSeconds = 10,
        motion = FALLBACK_MOTION,
    )

    /** "Parol6 (6-DOF)" and "parol6" name the same model. */
    fun modelKey(model: String?): String = (model ?: "").substringBefore('(').trim().lowercase()

    private fun positive(v: Any?): Double? = (v as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0.0 }

    private fun whole(v: Any?, min: Int, max: Int): Int? {
        val n = v as? Number ?: return null
        val d = n.toDouble()
        return if (d.isFinite() && d == Math.rint(d) && d >= min && d <= max) d.toInt() else null
    }

    private fun jogBounds(o: JSONObject?): JogBounds? = o?.let { JogBounds(positive(it.opt("maxAmount")), positive(it.opt("maxAbsolute"))) }

    private fun readMotion(raw: JSONObject?, fallback: MotionSettings): MotionSettings {
        raw ?: return fallback
        val presets = raw.optJSONObject("presets")
        val tcp = fallback.tcpSpeedMmS.toMutableMap()
        for (name in MOTION_PRESETS) {
            val value = positive(presets?.optJSONObject(name)?.opt("tcp_speed_limit_mm_s"))
            if (value != null && value <= MOTION_TCP_HARD_MM_S) tcp[name] = value
        }
        fun preset(v: Any?, keep: String): String = if (v is String && v in MOTION_PRESETS) v else keep
        val typesArray: JSONArray? = raw.optJSONArray("allowedTypes")
        val types = if (typesArray == null) {
            fallback.allowedTypes
        } else {
            (0 until typesArray.length()).mapNotNull { typesArray.opt(it) as? String }.filter { it in MOTION_TYPES }.distinct()
        }
        return MotionSettings(
            enabled = raw.opt("enabled") == true,
            maxPreset = preset(raw.opt("maxPreset"), fallback.maxPreset),
            defaultPreset = preset(raw.opt("defaultPreset"), fallback.defaultPreset),
            allowedTypes = types,
            tcpSpeedMmS = tcp,
        )
    }

    private fun readConfig(raw: JSONObject?, fallback: SafetyLimitsConfig): SafetyLimitsConfig {
        raw ?: return fallback
        val jog = raw.optJSONObject("jog")
        val temperature = raw.optJSONObject("temperature")
        val claims = raw.optJSONObject("claims")
        val audit = raw.optJSONObject("audit")
        val jogModels = mutableMapOf<String, JogBounds>()
        jog?.optJSONObject("models")?.let { models ->
            for (key in models.keys()) {
                val k = modelKey(key)
                val bounds = jogBounds(models.optJSONObject(key))
                if (k.isNotEmpty() && bounds != null) jogModels[k] = bounds
            }
        }
        val bedModels = mutableMapOf<String, Double>()
        temperature?.optJSONObject("models")?.let { models ->
            for (key in models.keys()) {
                val k = modelKey(key)
                val bed = positive(models.optJSONObject(key)?.opt("bedMaxC"))
                if (k.isNotEmpty() && bed != null) bedModels[k] = bed
            }
        }
        val defaultJog = jogBounds(jog?.optJSONObject("default"))
        return SafetyLimitsConfig(
            armRequired = (jog?.opt("armRequired") as? Boolean) ?: fallback.armRequired,
            armTtlMs = positive(jog?.opt("armTtlMs"))?.toLong() ?: fallback.armTtlMs,
            jogDefault = JogBounds(defaultJog?.maxAmount ?: fallback.jogDefault.maxAmount, defaultJog?.maxAbsolute ?: fallback.jogDefault.maxAbsolute),
            jogModels = jogModels,
            bedDefaultC = positive(temperature?.optJSONObject("default")?.opt("bedMaxC")) ?: fallback.bedDefaultC,
            bedModels = bedModels,
            requireControllerId = (claims?.opt("requireControllerId") as? Boolean) ?: fallback.requireControllerId,
            auditMotionSeconds = whole(audit?.opt("motionIntervalSeconds"), 0, 3600) ?: fallback.auditMotionSeconds,
            motion = readMotion(raw.optJSONObject("motion"), fallback.motion),
        )
    }

    /** Reads the answer of GET /api/safety-limits (or of the PUT, which carries the same fields); null when the text is not a JSON object. */
    fun parse(body: String): SafetyLimitsState? {
        val root = try {
            JSONObject(body)
        } catch (_: Exception) {
            return null
        }
        val hard = root.optJSONObject("hardLimits")
        val arm = hard?.optJSONObject("armTtlMs")
        val audit = hard?.optJSONObject("auditMotionIntervalSeconds")
        return SafetyLimitsState(
            limits = readConfig(root.optJSONObject("limits"), FALLBACK),
            defaults = readConfig(root.optJSONObject("defaults"), FALLBACK),
            hard = SafetyHardLimits(
                jogMaxAmount = positive(hard?.opt("jogMaxAmount")) ?: FALLBACK_HARD.jogMaxAmount,
                jogMaxAbsolute = positive(hard?.opt("jogMaxAbsolute")) ?: FALLBACK_HARD.jogMaxAbsolute,
                armTtlMinMs = positive(arm?.opt("min"))?.toLong() ?: FALLBACK_HARD.armTtlMinMs,
                armTtlMaxMs = positive(arm?.opt("max"))?.toLong() ?: FALLBACK_HARD.armTtlMaxMs,
                bedMaxC = positive(hard?.opt("bedMaxC")) ?: FALLBACK_HARD.bedMaxC,
                auditMin = whole(audit?.opt("min"), 0, 3600) ?: FALLBACK_HARD.auditMin,
                auditMax = whole(audit?.opt("max"), 0, 3600) ?: FALLBACK_HARD.auditMax,
            ),
        )
    }

    // ----- the form ---------------------------------------------------------------------------------------------------

    /** A number as the person would type it: 100 and not 100.0. */
    fun show(v: Double?): String = when {
        v == null -> ""
        v == Math.rint(v) && Math.abs(v) < 1e15 -> v.toLong().toString()
        else -> v.toString()
    }

    fun motionFormOf(m: MotionSettings): MotionForm = MotionForm(
        enabled = m.enabled,
        maxPreset = m.maxPreset,
        defaultPreset = m.defaultPreset,
        allowedTypes = m.allowedTypes.toSet(),
        tcp = MOTION_PRESETS.associateWith { show(m.tcpSpeedMmS[it]) },
    )

    fun formOf(limits: SafetyLimitsConfig): SafetyForm {
        val keys = (limits.jogModels.keys + limits.bedModels.keys).toSortedSet()
        return SafetyForm(
            armRequired = limits.armRequired,
            armTtlSeconds = (Math.round(limits.armTtlMs / 1000.0)).toString(),
            requireControllerId = limits.requireControllerId,
            auditMotionSeconds = limits.auditMotionSeconds.toString(),
            defaultMaxAmount = show(limits.jogDefault.maxAmount),
            defaultMaxAbsolute = show(limits.jogDefault.maxAbsolute),
            defaultBedMaxC = show(limits.bedDefaultC),
            rows = keys.map { SafetyModelRow(it, show(limits.jogModels[it]?.maxAmount), show(limits.jogModels[it]?.maxAbsolute), show(limits.bedModels[it])) },
            motion = motionFormOf(limits.motion),
        )
    }

    private sealed interface Parsed {
        data class Value(val value: Double) : Parsed
        data class Bad(val problem: SafetyProblem) : Parsed
    }

    private fun parseField(raw: String, max: Double): Parsed {
        val text = raw.trim()
        val value = text.toDoubleOrNull()
        if (text.isEmpty() || value == null || !value.isFinite()) return Parsed.Bad(SafetyProblem.NUMBER)
        if (value <= 0.0 || value > max) return Parsed.Bad(SafetyProblem.RANGE)
        return Parsed.Value(value)
    }

    private fun fail(problem: SafetyProblem, field: String) = SafetyPatchResult(null, problem, field)

    private fun rank(preset: String): Int = MOTION_PRESETS.indexOf(preset)

    /** The `motion` part of the request: a ceiling is a number above 0 and at most 250, and a faster preset never has a lower ceiling than a slower one. */
    fun buildMotionPatch(form: MotionForm): SafetyPatchResult {
        val tcp = mutableMapOf<String, Double>()
        for (name in MOTION_PRESETS) {
            when (val r = parseField(form.tcp[name].orEmpty(), MOTION_TCP_HARD_MM_S)) {
                is Parsed.Bad -> return fail(r.problem, "motion.$name")
                is Parsed.Value -> tcp[name] = r.value
            }
        }
        if (tcp.getValue("slow") > tcp.getValue("medium") || tcp.getValue("medium") > tcp.getValue("fast")) return fail(SafetyProblem.MOTION_ORDER, "motion.tcp")
        if (rank(form.defaultPreset) > rank(form.maxPreset)) return fail(SafetyProblem.MOTION_DEFAULT_ABOVE_MAX, "motion.defaultPreset")
        val presets = JSONObject()
        for (name in MOTION_PRESETS) presets.put(name, JSONObject().put("tcp_speed_limit_mm_s", tcp.getValue(name)))
        val patch = JSONObject()
            .put("enabled", form.enabled)
            .put("maxPreset", form.maxPreset)
            .put("defaultPreset", form.defaultPreset)
            .put("allowedTypes", JSONArray(MOTION_TYPES.filter { it in form.allowedTypes }))
            .put("presets", presets)
        return SafetyPatchResult(patch, null, null)
    }

    /** Turns the form into the body of PUT /api/admin/safety-limits, checking every number against the ceilings the server reported. */
    fun buildPatch(form: SafetyForm, hard: SafetyHardLimits): SafetyPatchResult {
        val ttlText = form.armTtlSeconds.trim()
        val ttl = ttlText.toDoubleOrNull()
        if (ttlText.isEmpty() || ttl == null || !ttl.isFinite()) return fail(SafetyProblem.NUMBER, "armTtl")
        val ttlMs = Math.round(ttl * 1000.0)
        if (ttlMs < hard.armTtlMinMs || ttlMs > hard.armTtlMaxMs) return fail(SafetyProblem.RANGE, "armTtl")
        val auditText = form.auditMotionSeconds.trim()
        val audit = auditText.toDoubleOrNull()
        if (auditText.isEmpty() || audit == null || !audit.isFinite() || audit != Math.rint(audit)) return fail(SafetyProblem.NUMBER, "auditMotionSeconds")
        if (audit < hard.auditMin || audit > hard.auditMax) return fail(SafetyProblem.RANGE_FROM_ZERO, "auditMotionSeconds")
        val dAmount = (parseField(form.defaultMaxAmount, hard.jogMaxAmount) as? Parsed.Value)?.value
            ?: return fail((parseField(form.defaultMaxAmount, hard.jogMaxAmount) as Parsed.Bad).problem, "defaultMaxAmount")
        val dAbsolute = (parseField(form.defaultMaxAbsolute, hard.jogMaxAbsolute) as? Parsed.Value)?.value
            ?: return fail((parseField(form.defaultMaxAbsolute, hard.jogMaxAbsolute) as Parsed.Bad).problem, "defaultMaxAbsolute")
        val dBed = (parseField(form.defaultBedMaxC, hard.bedMaxC) as? Parsed.Value)?.value
            ?: return fail((parseField(form.defaultBedMaxC, hard.bedMaxC) as Parsed.Bad).problem, "defaultBedMaxC")

        val jogModels = JSONObject()
        val tempModels = JSONObject()
        val seen = mutableSetOf<String>()
        for (row in form.rows) {
            val key = modelKey(row.model)
            if (key.isEmpty()) return fail(SafetyProblem.MODEL, "model")
            if (!seen.add(key)) return fail(SafetyProblem.DUPLICATE, key)
            if (row.maxAmount.isNotBlank() || row.maxAbsolute.isNotBlank()) {
                val entry = JSONObject()
                if (row.maxAmount.isNotBlank()) {
                    when (val r = parseField(row.maxAmount, hard.jogMaxAmount)) {
                        is Parsed.Bad -> return fail(r.problem, "$key.maxAmount")
                        is Parsed.Value -> entry.put("maxAmount", r.value)
                    }
                }
                if (row.maxAbsolute.isNotBlank()) {
                    when (val r = parseField(row.maxAbsolute, hard.jogMaxAbsolute)) {
                        is Parsed.Bad -> return fail(r.problem, "$key.maxAbsolute")
                        is Parsed.Value -> entry.put("maxAbsolute", r.value)
                    }
                }
                jogModels.put(key, entry)
            }
            if (row.bedMaxC.isNotBlank()) {
                when (val r = parseField(row.bedMaxC, hard.bedMaxC)) {
                    is Parsed.Bad -> return fail(r.problem, "$key.bedMaxC")
                    is Parsed.Value -> tempModels.put(key, JSONObject().put("bedMaxC", r.value))
                }
            }
        }
        val motion = buildMotionPatch(form.motion)
        if (!motion.ok) return motion
        val patch = JSONObject()
            .put(
                "jog",
                JSONObject()
                    .put("armRequired", form.armRequired)
                    .put("armTtlMs", ttlMs)
                    .put("default", JSONObject().put("maxAmount", dAmount).put("maxAbsolute", dAbsolute))
                    .put("models", jogModels),
            )
            .put("temperature", JSONObject().put("default", JSONObject().put("bedMaxC", dBed)).put("models", tempModels))
            .put("claims", JSONObject().put("requireControllerId", form.requireControllerId))
            .put("audit", JSONObject().put("motionIntervalSeconds", audit.toInt()))
            .put("motion", motion.patch)
        return SafetyPatchResult(patch, null, null)
    }

    private fun same(a: Any?, b: Any?): Boolean = a.toString() == b.toString()

    /**
     * Only what differs from [base] (the patch of the values the server reported): a save that changed the audit interval does not resend the jog
     * arming or the limits by model the person did not touch. The `models` maps go whole when anything in them changed. Empty when nothing changed.
     */
    fun changedOnly(base: JSONObject, next: JSONObject): JSONObject {
        val out = JSONObject()
        for (key in next.keys()) {
            val value = next.get(key)
            val before = base.opt(key)
            if (value is JSONObject && before is JSONObject && key != "models") {
                val inner = changedOnly(before, value)
                if (inner.length() > 0) out.put(key, inner)
            } else if (!same(before, value)) {
                out.put(key, value)
            }
        }
        return out
    }

    /** The request for a save: the whole form against what the server reported. Null when nothing changed. */
    fun patchFor(current: SafetyLimitsState, form: SafetyForm): SafetyPatchResult {
        val built = buildPatch(form, current.hard)
        if (!built.ok) return built
        val read = buildPatch(formOf(current.limits), current.hard)
        val changed = if (read.ok) changedOnly(read.patch!!, built.patch!!) else built.patch!!
        return SafetyPatchResult(changed, null, null)
    }

    private fun raised(before: String, after: String): Boolean {
        val b = before.trim()
        val a = after.trim()
        if (b.isEmpty() || b == a) return false
        if (a.isEmpty()) return true
        val nb = b.toDoubleOrNull()
        val na = a.toDoubleOrNull()
        return nb != null && na != null && na > nb
    }

    /** The changes of [after] against [before] that lower the protection, in a fixed order (empty when none does). */
    fun lowerings(before: SafetyForm, after: SafetyForm): List<SafetyLowering> = buildList {
        if (before.armRequired && !after.armRequired) add(SafetyLowering.JOG_ARM_OFF)
        if (before.requireControllerId && !after.requireControllerId) add(SafetyLowering.CONTROLLER_ID_OFF)
        if (raised(before.armTtlSeconds, after.armTtlSeconds)) add(SafetyLowering.ARM_TTL_RAISED)
        if (raised(before.auditMotionSeconds, after.auditMotionSeconds)) add(SafetyLowering.AUDIT_LESS_OFTEN)
        var jogRaised = raised(before.defaultMaxAmount, after.defaultMaxAmount) || raised(before.defaultMaxAbsolute, after.defaultMaxAbsolute)
        var bedRaised = raised(before.defaultBedMaxC, after.defaultBedMaxC)
        // What counts is the limit each model really gets: its own value, or the general one when it has none.
        fun effective(own: String?, general: String) = own?.takeIf { it.isNotBlank() } ?: general
        for (key in (before.rows + after.rows).map { modelKey(it.model) }.toSet()) {
            val was = before.rows.firstOrNull { modelKey(it.model) == key }
            val now = after.rows.firstOrNull { modelKey(it.model) == key }
            if (raised(effective(was?.maxAmount, before.defaultMaxAmount), effective(now?.maxAmount, after.defaultMaxAmount))) jogRaised = true
            if (raised(effective(was?.maxAbsolute, before.defaultMaxAbsolute), effective(now?.maxAbsolute, after.defaultMaxAbsolute))) jogRaised = true
            if (raised(effective(was?.bedMaxC, before.defaultBedMaxC), effective(now?.bedMaxC, after.defaultBedMaxC))) bedRaised = true
        }
        if (jogRaised) add(SafetyLowering.JOG_LIMIT_RAISED)
        if (bedRaised) add(SafetyLowering.BED_LIMIT_RAISED)
        val m0 = before.motion
        val m1 = after.motion
        if (!m0.enabled && m1.enabled) add(SafetyLowering.MOTION_ON)
        if (rank(m1.maxPreset) > rank(m0.maxPreset)) add(SafetyLowering.MOTION_PRESET_RAISED)
        if (m1.allowedTypes.any { it !in m0.allowedTypes }) add(SafetyLowering.MOTION_TYPE_ADDED)
        if (MOTION_PRESETS.any { (m1.tcp[it]?.trim()?.toDoubleOrNull() ?: 0.0) > (m0.tcp[it]?.trim()?.toDoubleOrNull() ?: 0.0) }) add(SafetyLowering.MOTION_TCP_RAISED)
    }

    /** The names of the sections a request touches, for the line the phone keeps about the change (never the values). */
    fun sectionsOf(patch: JSONObject): String = patch.keys().asSequence().sorted().joinToString(", ")
}

/**
 * The reinforced confirmation of a change that lowers the protection: the person types a word that is not on the button they pressed
 * (so a stray tap cannot confirm it) and, when the phone has a lock or a biometric, unlocks the phone once more. A save that does not lower
 * anything asks nothing.
 */
object SafetyConfirmation {
    /** Whether the typed word is the one asked for (case and surrounding spaces do not matter). */
    fun wordMatches(typed: String, word: String): Boolean = word.isNotBlank() && typed.trim().equals(word.trim(), ignoreCase = true)

    fun needed(lowerings: List<SafetyLowering>): Boolean = lowerings.isNotEmpty()

    /** The steps still to take: the typed word first, then the unlock of the phone when it can be asked. */
    fun steps(lowerings: List<SafetyLowering>, deviceLockAvailable: Boolean): List<String> = when {
        lowerings.isEmpty() -> emptyList()
        deviceLockAvailable -> listOf("word", "device_lock")
        else -> listOf("word")
    }
}
