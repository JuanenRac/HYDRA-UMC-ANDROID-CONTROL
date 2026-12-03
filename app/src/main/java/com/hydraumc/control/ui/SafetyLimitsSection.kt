// =============================================================================
// HYDRA-UMC CONTROL - safety limits of the server (administrators only)
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
// The limits every client is held to: the jog, its arming, the hottest bed, the controller id of a reservation, the audit of a stream of
// jogs, the limits by model and the motion request of version 2.0 (off as shipped). Reading and editing. Only what changed is sent. A change
// that lowers a protection is confirmed twice: the person types a word and then unlocks the phone, and the phone keeps a line about it
// (the server records it in its audit record too). The server checks everything again.
package com.hydraumc.control.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.hydraumc.control.R
import com.hydraumc.control.network.MOTION_PRESETS
import com.hydraumc.control.network.MOTION_TCP_HARD_MM_S
import com.hydraumc.control.network.MOTION_TYPES
import com.hydraumc.control.network.SafetyConfirmation
import com.hydraumc.control.network.SafetyForm
import com.hydraumc.control.network.SafetyLimitsAdmin
import com.hydraumc.control.network.SafetyLimitsFailure
import com.hydraumc.control.network.SafetyLowering
import com.hydraumc.control.network.SafetyModelRow
import com.hydraumc.control.network.SafetyProblem
import com.hydraumc.control.ui.theme.HydraButton
import com.hydraumc.control.util.BiometricHelper
import com.hydraumc.control.viewmodel.RobotViewModel

@StringRes
internal fun safetyFailureRes(failure: SafetyLimitsFailure): Int = when (failure) {
    SafetyLimitsFailure.UNAVAILABLE -> R.string.safety_limits_failure_unavailable
    SafetyLimitsFailure.SESSION -> R.string.safety_limits_failure_session
    SafetyLimitsFailure.FORBIDDEN -> R.string.safety_limits_failure_forbidden
    SafetyLimitsFailure.NETWORK -> R.string.safety_limits_failure_network
    SafetyLimitsFailure.REFUSED -> R.string.safety_limits_failure_refused
    SafetyLimitsFailure.OTHER -> R.string.safety_limits_failure_other
}

@StringRes
internal fun safetyLoweringRes(lowering: SafetyLowering): Int = when (lowering) {
    SafetyLowering.JOG_ARM_OFF -> R.string.safety_limits_lowering_arm_off
    SafetyLowering.CONTROLLER_ID_OFF -> R.string.safety_limits_lowering_controller_off
    SafetyLowering.ARM_TTL_RAISED -> R.string.safety_limits_lowering_arm_ttl
    SafetyLowering.AUDIT_LESS_OFTEN -> R.string.safety_limits_lowering_audit
    SafetyLowering.JOG_LIMIT_RAISED -> R.string.safety_limits_lowering_jog
    SafetyLowering.BED_LIMIT_RAISED -> R.string.safety_limits_lowering_bed
    SafetyLowering.MOTION_ON -> R.string.safety_limits_lowering_motion_on
    SafetyLowering.MOTION_PRESET_RAISED -> R.string.safety_limits_lowering_motion_preset
    SafetyLowering.MOTION_TYPE_ADDED -> R.string.safety_limits_lowering_motion_type
    SafetyLowering.MOTION_TCP_RAISED -> R.string.safety_limits_lowering_motion_tcp
}

@StringRes
internal fun safetyProblemRes(problem: SafetyProblem): Int = when (problem) {
    SafetyProblem.NUMBER -> R.string.safety_limits_problem_number
    SafetyProblem.RANGE -> R.string.safety_limits_problem_range
    SafetyProblem.RANGE_FROM_ZERO -> R.string.safety_limits_problem_range_from_zero
    SafetyProblem.MODEL -> R.string.safety_limits_problem_model
    SafetyProblem.DUPLICATE -> R.string.safety_limits_problem_duplicate
    SafetyProblem.MOTION_ORDER -> R.string.safety_limits_problem_motion_order
    SafetyProblem.MOTION_DEFAULT_ABOVE_MAX -> R.string.safety_limits_problem_motion_default
}

@StringRes
private fun presetRes(name: String): Int = when (name) {
    "medium" -> R.string.safety_limits_preset_medium
    "fast" -> R.string.safety_limits_preset_fast
    else -> R.string.safety_limits_preset_slow
}

@StringRes
private fun typeRes(name: String): Int = when (name) {
    "jog" -> R.string.safety_limits_type_jog
    "home" -> R.string.safety_limits_type_home
    "stop_ramp" -> R.string.safety_limits_type_stop_ramp
    else -> R.string.safety_limits_type_joint
}

@Composable
private fun NumberField(value: String, @StringRes label: Int, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun SwitchRow(checked: Boolean, @StringRes label: Int, @StringRes help: Int?, onChange: (Boolean) -> Unit) {
    Spacer(modifier = Modifier.height(12.dp))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = checked, onCheckedChange = onChange)
        Column {
            Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            if (help != null) Text(stringResource(help), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
    }
}

@Composable
private fun PresetPicker(selected: String, @StringRes label: Int, onSelect: (String) -> Unit) {
    Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        MOTION_PRESETS.forEach { name ->
            RadioButton(selected = selected == name, onClick = { onSelect(name) })
            Text(stringResource(presetRes(name)), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The section of the security screen for an administrator: reads the limits on opening and sends only what changed. */
@Composable
fun SafetyLimitsSection(viewModel: RobotViewModel) {
    val state = viewModel.safetyLimits.value
    val failure = viewModel.safetyLimitsFailure.value
    val busy = viewModel.safetyLimitsBusy.value
    var form by remember(state) { mutableStateOf(state?.let { SafetyLimitsAdmin.formOf(it.limits) }) }
    var problem by remember { mutableStateOf<Pair<SafetyProblem, String>?>(null) }
    var nothingChanged by remember { mutableStateOf(false) }
    var newModel by remember { mutableStateOf("") }
    var asking by remember { mutableStateOf<List<SafetyLowering>?>(null) }
    var typed by remember { mutableStateOf("") }
    var lockFailure by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val confirmWord = stringResource(R.string.safety_limits_confirm_word)

    LaunchedEffect(Unit) { viewModel.refreshSafetyLimits() }

    Spacer(modifier = Modifier.height(24.dp))
    Text(stringResource(R.string.safety_limits_title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.safety_limits_intro), style = MaterialTheme.typography.bodySmall, color = Color.Gray)

    if (failure != null) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(stringResource(safetyFailureRes(failure)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    OutlinedButton(onClick = { viewModel.refreshSafetyLimits() }, enabled = !busy) { Text(stringResource(R.string.connections_refresh)) }

    val current = state
    val shown = form
    if (current != null && shown != null) {
        fun edit(next: SafetyForm) {
            form = next
            problem = null
            nothingChanged = false
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(stringResource(R.string.safety_limits_section_jog), style = MaterialTheme.typography.titleMedium)
        SwitchRow(shown.armRequired, R.string.safety_limits_arm_required, R.string.safety_limits_arm_required_help) { edit(shown.copy(armRequired = it)) }
        NumberField(shown.armTtlSeconds, R.string.safety_limits_arm_ttl) { edit(shown.copy(armTtlSeconds = it)) }
        NumberField(shown.defaultMaxAmount, R.string.safety_limits_default_amount) { edit(shown.copy(defaultMaxAmount = it)) }
        NumberField(shown.defaultMaxAbsolute, R.string.safety_limits_default_absolute) { edit(shown.copy(defaultMaxAbsolute = it)) }
        NumberField(shown.defaultBedMaxC, R.string.safety_limits_default_bed) { edit(shown.copy(defaultBedMaxC = it)) }
        SwitchRow(shown.requireControllerId, R.string.safety_limits_require_controller, R.string.safety_limits_require_controller_help) { edit(shown.copy(requireControllerId = it)) }
        NumberField(shown.auditMotionSeconds, R.string.safety_limits_audit_interval) { edit(shown.copy(auditMotionSeconds = it)) }
        Text(stringResource(R.string.safety_limits_audit_interval_help), style = MaterialTheme.typography.bodySmall, color = Color.Gray)

        Spacer(modifier = Modifier.height(16.dp))
        Text(stringResource(R.string.safety_limits_section_models), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.safety_limits_models_help), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        shown.rows.forEachIndexed { index, row ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(row.model, style = MaterialTheme.typography.titleSmall)
            fun editRow(next: SafetyModelRow) = edit(shown.copy(rows = shown.rows.mapIndexed { i, r -> if (i == index) next else r }))
            NumberField(row.maxAmount, R.string.safety_limits_row_amount) { editRow(row.copy(maxAmount = it)) }
            NumberField(row.maxAbsolute, R.string.safety_limits_row_absolute) { editRow(row.copy(maxAbsolute = it)) }
            NumberField(row.bedMaxC, R.string.safety_limits_row_bed) { editRow(row.copy(bedMaxC = it)) }
        }
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = newModel,
            onValueChange = { newModel = it },
            label = { Text(stringResource(R.string.safety_limits_new_model)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(
            onClick = {
                val key = SafetyLimitsAdmin.modelKey(newModel)
                if (key.isNotEmpty() && shown.rows.none { SafetyLimitsAdmin.modelKey(it.model) == key }) {
                    edit(shown.copy(rows = shown.rows + SafetyModelRow(key, "", "", "")))
                    newModel = ""
                }
            },
            enabled = SafetyLimitsAdmin.modelKey(newModel).isNotEmpty(),
        ) { Text(stringResource(R.string.safety_limits_add_model)) }

        Spacer(modifier = Modifier.height(16.dp))
        val motion = shown.motion
        Text(stringResource(R.string.safety_limits_motion_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.safety_limits_motion_help, MOTION_TCP_HARD_MM_S.toInt()), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        SwitchRow(motion.enabled, R.string.safety_limits_motion_enabled, R.string.safety_limits_motion_enabled_help) { edit(shown.copy(motion = motion.copy(enabled = it))) }
        PresetPicker(motion.maxPreset, R.string.safety_limits_motion_max_preset) { edit(shown.copy(motion = motion.copy(maxPreset = it))) }
        PresetPicker(motion.defaultPreset, R.string.safety_limits_motion_default_preset) { edit(shown.copy(motion = motion.copy(defaultPreset = it))) }
        Text(stringResource(R.string.safety_limits_motion_types), style = MaterialTheme.typography.titleSmall)
        MOTION_TYPES.forEach { type ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = type in motion.allowedTypes,
                    onCheckedChange = { on -> edit(shown.copy(motion = motion.copy(allowedTypes = if (on) motion.allowedTypes + type else motion.allowedTypes - type))) },
                )
                Text(stringResource(typeRes(type)), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text(stringResource(R.string.safety_limits_motion_types_help), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        MOTION_PRESETS.forEach { name ->
            OutlinedTextField(
                value = motion.tcp[name].orEmpty(),
                onValueChange = { edit(shown.copy(motion = motion.copy(tcp = motion.tcp + (name to it)))) },
                label = { Text(stringResource(R.string.safety_limits_motion_tcp, stringResource(presetRes(name)))) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text(stringResource(R.string.safety_limits_motion_evidence), style = MaterialTheme.typography.bodySmall, color = Color.Gray)

        problem?.let { (kind, field) ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(safetyProblemRes(kind), field), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (nothingChanged) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.safety_limits_nothing_changed), style = MaterialTheme.typography.bodySmall)
        }

        Spacer(modifier = Modifier.height(16.dp))
        HydraButton(
            text = stringResource(R.string.safety_limits_save),
            onClick = {
                val built = SafetyLimitsAdmin.patchFor(current, shown)
                val patch = built.patch
                if (patch == null) {
                    problem = (built.problem ?: SafetyProblem.NUMBER) to built.field.orEmpty()
                } else if (patch.length() == 0) {
                    nothingChanged = true
                } else {
                    val lowering = SafetyLimitsAdmin.lowerings(SafetyLimitsAdmin.formOf(current.limits), shown)
                    if (SafetyConfirmation.needed(lowering)) {
                        typed = ""
                        lockFailure = null
                        asking = lowering
                    } else {
                        viewModel.saveSafetyLimits(patch)
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
        )
        OutlinedButton(
            onClick = { edit(SafetyLimitsAdmin.formOf(current.defaults)) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
        ) { Text(stringResource(R.string.safety_limits_restore_defaults)) }
        if (viewModel.safetyLimitsSaved.value && failure == null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.safety_limits_saved), style = MaterialTheme.typography.bodySmall)
        }
    }

    asking?.let { list ->
        val lockAvailable = BiometricHelper.isDeviceLockAvailable(context)
        val send: () -> Unit = {
            val built = state?.let { s -> form?.let { f -> SafetyLimitsAdmin.patchFor(s, f) } }
            built?.patch?.let { viewModel.saveSafetyLimits(it) }
            asking = null
        }
        StopAlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(stringResource(R.string.safety_limits_confirm_title)) },
            text = {
                Column {
                    Text(stringResource(R.string.safety_limits_confirm_intro), style = MaterialTheme.typography.bodySmall)
                    list.forEach { Text("- " + stringResource(safetyLoweringRes(it))) }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = typed,
                        onValueChange = { typed = it },
                        label = { Text(stringResource(R.string.safety_limits_confirm_type, confirmWord)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (lockAvailable) Text(stringResource(R.string.safety_limits_confirm_lock_next), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                    lockFailure?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = SafetyConfirmation.wordMatches(typed, confirmWord),
                    onClick = {
                        val steps = SafetyConfirmation.steps(list, lockAvailable && activity != null)
                        if ("device_lock" in steps && activity != null) {
                            BiometricHelper.confirmWithDeviceLock(
                                activity,
                                title = activity.getString(R.string.safety_limits_lock_title),
                                subtitle = activity.getString(R.string.safety_limits_lock_subtitle),
                                onSuccess = send,
                                onError = { lockFailure = it },
                            )
                        } else {
                            send()
                        }
                    },
                ) { Text(stringResource(R.string.safety_limits_confirm_yes)) }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.cancel_button)) } },
        )
    }
}
