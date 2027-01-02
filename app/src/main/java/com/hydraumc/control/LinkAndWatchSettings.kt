// =============================================================================
// HYDRA-UMC CONTROL - Switches of the continuous jog, the link, the watch and the pairing
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hydraumc.control.network.TlsFingerprint
import kotlinx.coroutines.launch

/** A switch with its label and a line of explanation. */
@Composable
private fun SwitchRow(checked: Boolean, onChange: (Boolean) -> Unit, label: String, hint: String, enabled: Boolean = true) {
    Spacer(modifier = Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Spacer(modifier = Modifier.width(8.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
    Text(hint, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
}

/**
 * The switches of this app that move a robot, measure the link or talk to the watch. The jog by dead-man, the relays of the watch
 * and the pairing are off until the person turns them on; the indicator and the block on a bad link are on.
 */
@Composable
fun LinkAndWatchSettings(viewModel: RobotViewModel) {
    val controller = viewModel.deadMan
    Column(modifier = Modifier.fillMaxWidth()) {
        // Offered only when the server declares it; a switch left on before stays here so it can be turned off.
        val jogOffered = viewModel.continuousJogDeclared.value || controller.enabled.value
        SwitchRow(controller.enabled.value, viewModel::setDeadManEnabled, stringResource(R.string.dead_man_switch_label),
            stringResource(if (viewModel.continuousJogDeclared.value) R.string.dead_man_switch_hint else R.string.dead_man_not_offered), enabled = jogOffered)
        SwitchRow(viewModel.autoRetryConnect.value, viewModel::setAutoRetryConnect, stringResource(R.string.auto_retry_switch_label), stringResource(R.string.auto_retry_switch_hint))
        SwitchRow(viewModel.releaseStopEnabled.value, viewModel::setReleaseStopEnabled, stringResource(R.string.release_stop_switch_label), stringResource(R.string.release_stop_switch_hint))
        SwitchRow(controller.blockOnBadLink.value, viewModel::setLinkBlockOnBadLink, stringResource(R.string.link_block_switch_label), stringResource(R.string.link_block_switch_hint))
        SwitchRow(controller.indicator.value, viewModel::setLinkIndicator, stringResource(R.string.link_indicator_switch_label), stringResource(R.string.link_indicator_switch_hint))
        SwitchRow(viewModel.filterObscuredTouches.value, viewModel::setFilterObscuredTouches, stringResource(R.string.obscured_touch_switch_label), stringResource(R.string.obscured_touch_switch_hint))
        SwitchRow(viewModel.watchAlertsEnabled.value, viewModel::setWatchAlertsEnabled, stringResource(R.string.watch_alerts_switch_label), stringResource(R.string.watch_alerts_switch_hint))
        SwitchRow(viewModel.watchReleaseNoticeEnabled.value, viewModel::setWatchReleaseNoticeEnabled, stringResource(R.string.watch_release_notice_switch_label), stringResource(R.string.watch_release_notice_switch_hint))
        SwitchRow(viewModel.presenceRelayEnabled.value, viewModel::setPresenceRelayEnabled, stringResource(R.string.presence_relay_switch_label), stringResource(R.string.presence_relay_switch_hint))
        SwitchRow(viewModel.voiceConfirmRelayEnabled.value, viewModel::setVoiceConfirmRelayEnabled, stringResource(R.string.voice_confirm_switch_label), stringResource(R.string.voice_confirm_switch_hint))
        WatchSettingsSection(viewModel)
        PairingSection(viewModel)
    }
}

/**
 * Pairing by QR code or link: the switch, a button that reads the QR code with the camera and a box to paste the link the
 * admin page of the server shows. The phone camera can also open the link straight into this app. Whatever the way in, the
 * text is checked the same, and nothing is kept before the person confirms what the link says.
 */
@Composable
fun PairingSection(viewModel: RobotViewModel) {
    var text by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val reader = LocalQrReader.current
    val unavailable = stringResource(R.string.pairing_scan_unavailable)
    val notALink = stringResource(R.string.pairing_problem_not_link)
    Column(modifier = Modifier.fillMaxWidth()) {
        SwitchRow(viewModel.pairingEnabled.value, viewModel::setPairingEnabled, stringResource(R.string.pairing_switch_label), stringResource(R.string.pairing_switch_hint))
        if (viewModel.pairingEnabled.value) {
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    reader.read(
                        context,
                        onText = { read -> scope.launch { if (!viewModel.receivePairing(read)) viewModel.lastError.value = notALink } },
                        onUnavailable = { viewModel.lastError.value = unavailable },
                    )
                },
            ) { Text(stringResource(R.string.pairing_scan_button)) }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.pairing_paste_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { scope.launch { if (viewModel.receivePairing(text)) text = "" } },
                enabled = text.isNotBlank(),
            ) { Text(stringResource(R.string.pairing_paste_button)) }
        }
    }
}

/** What the link says, shown before anything is kept: the name, the address and, when there is one, the fingerprint that will be pinned. */
@Composable
fun PairingDialog(viewModel: RobotViewModel) {
    val offer = viewModel.pairingOffer.value ?: return
    // This dialog also opens over the sign-in screen, where there is nothing to stop yet.
    CompositionLocalProvider(LocalStopViewModel provides viewModel.takeIf { it.isLoggedIn.value }) {
    StopAlertDialog(
        onDismissRequest = { viewModel.dismissPairing() },
        title = { Text(stringResource(R.string.pairing_dialog_title)) },
        text = {
            Column {
                Text(stringResource(R.string.pairing_dialog_message, offer.name, offer.host, offer.port))
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.pairing_dialog_fingerprint, TlsFingerprint.display(offer.fingerprint)), style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(4.dp))
                Text(stringResource(R.string.pairing_dialog_pin_replace), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = { viewModel.confirmPairing() }) { Text(stringResource(R.string.pairing_dialog_confirm)) } },
        dismissButton = { TextButton(onClick = { viewModel.dismissPairing() }) { Text(stringResource(R.string.cancel_button)) } },
    )
    }
}
