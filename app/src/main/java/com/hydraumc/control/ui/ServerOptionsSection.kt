// =============================================================================
// HYDRA-UMC CONTROL - access options of the server (administrators only)
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
// Ten switches of the server with where each value comes from. A value fixed by the environment of the server is locked, a
// change that lowers the protection is asked about first, and a server that predates an option simply does not show it.
package com.hydraumc.control.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.hydraumc.control.R
import com.hydraumc.control.network.OptionSource
import com.hydraumc.control.network.ProtectionLowering
import com.hydraumc.control.network.ServerOption
import com.hydraumc.control.network.ServerOptionsFailure
import com.hydraumc.control.network.ServerSecurity
import com.hydraumc.control.network.ServerSecurityValues
import com.hydraumc.control.network.SignInNeeds
import com.hydraumc.control.network.SignInProof
import com.hydraumc.control.network.SignInRefusal
import com.hydraumc.control.ui.theme.HydraButton
import com.hydraumc.control.viewmodel.RobotViewModel

@StringRes
internal fun failureRes(failure: ServerOptionsFailure): Int = when (failure) {
    ServerOptionsFailure.UNAVAILABLE -> R.string.server_options_failure_unavailable
    ServerOptionsFailure.SESSION -> R.string.server_options_failure_session
    ServerOptionsFailure.FORBIDDEN -> R.string.server_options_failure_forbidden
    ServerOptionsFailure.NETWORK -> R.string.server_options_failure_network
    ServerOptionsFailure.OTHER -> R.string.server_options_failure_other
}

@StringRes
internal fun loweringRes(lowering: ProtectionLowering): Int = when (lowering) {
    ProtectionLowering.HEALTH_OPEN -> R.string.server_options_health_confirm
    ProtectionLowering.RECORD_ADDRESS -> R.string.server_options_address_confirm
    ProtectionLowering.CAMERA_OPEN -> R.string.server_options_confirm_camera
    ProtectionLowering.WS_QUERY_TOKEN -> R.string.server_options_confirm_ws
    ProtectionLowering.LOG_REDACTION_OFF -> R.string.server_options_confirm_log
    ProtectionLowering.VOICE_SIGNATURE_OFF -> R.string.server_options_confirm_voice
    ProtectionLowering.CAMERA_CREDENTIALS_IN_ARGUMENTS -> R.string.server_options_confirm_camera_credentials
    ProtectionLowering.NEW_INSTALL_TLS_OFF -> R.string.server_options_confirm_install_tls
    ProtectionLowering.MANIFEST_FLASH_ON -> R.string.server_options_confirm_manifest_flash
}

@StringRes
internal fun signInRefusalRes(refusal: SignInRefusal): Int = when (refusal) {
    SignInRefusal.MISSING -> R.string.server_options_signin_hint
    SignInRefusal.NO_SECOND_FACTOR -> R.string.server_options_signin_no_second_factor
    SignInRefusal.WRONG -> R.string.server_options_signin_wrong
    SignInRefusal.LOCKED -> R.string.server_options_signin_locked
    SignInRefusal.FAILED -> R.string.server_options_signin_failed
}

@StringRes
private fun sourceRes(source: OptionSource): Int = when (source) {
    OptionSource.ENV -> R.string.server_options_source_env
    OptionSource.CONFIG -> R.string.server_options_source_config
    OptionSource.DEFAULT -> R.string.server_options_source_default
}

@Composable
private fun OptionRow(option: ServerOption?, checked: Boolean, @StringRes label: Int, @StringRes help: Int?, onChange: (Boolean) -> Unit) {
    if (option == null) return
    Spacer(modifier = Modifier.height(12.dp))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = checked, onCheckedChange = onChange, enabled = !option.locked)
        Column {
            Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            if (help != null) Text(stringResource(help), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            Text(stringResource(sourceRes(option.source)), style = MaterialTheme.typography.labelSmall, color = Color.Gray)
        }
    }
}

/** The section of the security screen for an administrator: reads the options on opening and saves only what changed. */
@Composable
fun ServerOptionsSection(viewModel: RobotViewModel) {
    val options = viewModel.serverOptions.value
    val failure = viewModel.serverOptionsFailure.value
    val busy = viewModel.serverOptionsBusy.value
    var values by remember(options) { mutableStateOf(options?.toValues()) }
    var asking by remember { mutableStateOf<List<ProtectionLowering>?>(null) }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.refreshServerOptions() }

    Spacer(modifier = Modifier.height(24.dp))
    Text(stringResource(R.string.server_options_title), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.server_options_intro), style = MaterialTheme.typography.bodySmall, color = Color.Gray)

    if (failure != null) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(stringResource(failureRes(failure)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    OutlinedButton(onClick = { viewModel.refreshServerOptions() }, enabled = !busy) { Text(stringResource(R.string.connections_refresh)) }

    val current = options
    val shown = values
    if (current != null && shown != null) {
        if (current.isEmpty) {
            Text(stringResource(R.string.server_options_none), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            return
        }
        OptionRow(current.healthOpen, shown.healthOpen, R.string.server_options_health_label, R.string.server_options_health_help) { values = shown.copy(healthOpen = it) }
        OptionRow(current.publishGlobalStop, shown.publishGlobalStop, R.string.server_options_stop_label, R.string.server_options_stop_help) { values = shown.copy(publishGlobalStop = it) }
        OptionRow(current.recordAddress, shown.recordAddress, R.string.server_options_address_label, R.string.server_options_address_help) { values = shown.copy(recordAddress = it) }
        OptionRow(current.cameraOpen, shown.cameraOpen, R.string.server_options_camera_label, R.string.server_options_exposure_help) { values = shown.copy(cameraOpen = it) }
        OptionRow(current.wsQueryToken, shown.wsQueryToken, R.string.server_options_ws_label, null) { values = shown.copy(wsQueryToken = it) }
        OptionRow(current.logRedaction, shown.logRedaction, R.string.server_options_log_label, null) { values = shown.copy(logRedaction = it) }
        OptionRow(current.voiceSignature, shown.voiceSignature, R.string.server_options_voice_label, null) { values = shown.copy(voiceSignature = it) }
        OptionRow(current.cameraCredentialsViaEnv, shown.cameraCredentialsViaEnv, R.string.server_options_camera_credentials_label, R.string.server_options_install_help) { values = shown.copy(cameraCredentialsViaEnv = it) }
        OptionRow(current.newInstallTls, shown.newInstallTls, R.string.server_options_install_tls_label, null) { values = shown.copy(newInstallTls = it) }
        OptionRow(current.manifestFlash, shown.manifestFlash, R.string.server_options_manifest_flash_label, R.string.server_options_manifest_flash_help) { values = shown.copy(manifestFlash = it) }

        Spacer(modifier = Modifier.height(16.dp))
        HydraButton(
            text = stringResource(R.string.server_options_save),
            onClick = {
                val lowering = ServerSecurity.lowerings(current, shown)
                if (lowering.isEmpty()) viewModel.saveServerOptions(shown) else asking = lowering
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && ServerSecurity.patch(current, shown) != null,
        )
        viewModel.serverOptionsSignInRefusal.value?.let {
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(signInRefusalRes(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        if (viewModel.serverOptionsSaved.value && failure == null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(stringResource(R.string.server_options_saved), style = MaterialTheme.typography.bodySmall)
        }
    }

    asking?.let { list ->
        val needs = current?.let { SignInNeeds() }
        val asksSignIn = ProtectionLowering.MANIFEST_FLASH_ON in list && needs != null && needs.any
        val proof = SignInProof(viewModel.loginUsername.value, password, code)
        fun close() {
            asking = null
            password = ""
            code = ""
            passwordVisible = false
        }
        StopAlertDialog(
            onDismissRequest = { close() },
            title = { Text(stringResource(R.string.server_options_confirm_title)) },
            text = {
                Column {
                    list.forEach { Text("- " + stringResource(loweringRes(it))) }
                    if (asksSignIn && needs != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(stringResource(R.string.server_options_signin_hint), style = MaterialTheme.typography.bodySmall)
                        if (needs.password) {
                            OutlinedTextField(
                                value = password, onValueChange = { password = it }, label = { Text(stringResource(R.string.password_label)) }, singleLine = true,
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                            contentDescription = stringResource(if (passwordVisible) R.string.hide_password else R.string.show_password),
                                        )
                                    }
                                },
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (needs.code) {
                            OutlinedTextField(
                                value = code, onValueChange = { code = it }, label = { Text(stringResource(R.string.totp_code_label)) }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !asksSignIn || (needs != null && proof.complete(needs)),
                    onClick = {
                        val sent = if (asksSignIn) proof else null
                        close()
                        values?.let { viewModel.saveServerOptions(it, sent) }
                    },
                ) { Text(stringResource(R.string.server_options_confirm_yes)) }
            },
            dismissButton = { TextButton(onClick = { close() }) { Text(stringResource(R.string.cancel_button)) } },
        )
    }
}
