// =============================================================================
// HYDRA-UMC CONTROL - The switches of the watch app, set from the phone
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.hydraumc.control.contracts.WatchAppSettings
import kotlinx.coroutines.launch

/**
 * Off until switched on. The watch changes only when Send is pressed, and a change of presence or of the confirmation of
 * spoken orders is asked for again first.
 */
@Composable
fun WatchSettingsSection(viewModel: RobotViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { WatchSettingsPrefs(context) }
    var shown by remember { mutableStateOf(prefs.panelEnabled) }
    var chosen by remember { mutableStateOf(prefs.chosen) }
    var sent by remember { mutableStateOf(prefs.chosen) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    var asking by remember { mutableStateOf(false) }

    fun send() {
        val values = chosen
        result = null
        scope.launch {
            val delivered = sendWatchAppSettings(context.applicationContext, values)
            if (delivered) {
                prefs.chosen = values
                sent = values
            }
            result = delivered
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = shown, onCheckedChange = { shown = it; prefs.panelEnabled = it })
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.watch_settings_title), color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
        Text(stringResource(R.string.watch_settings_hint), color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        if (shown) {
            WatchSettingRow(chosen.alerts, stringResource(R.string.watch_setting_alerts)) { chosen = chosen.copy(alerts = it) }
            WatchSettingRow(chosen.presence, stringResource(R.string.watch_setting_presence)) { chosen = chosen.copy(presence = it) }
            WatchSettingRow(chosen.confirm, stringResource(R.string.watch_setting_confirm)) { chosen = chosen.copy(confirm = it) }
            WatchSettingRow(chosen.tile, stringResource(R.string.watch_setting_tile)) { chosen = chosen.copy(tile = it) }
            Button(onClick = { if (needsConfirmation(sent, chosen)) asking = true else send() }) { Text(stringResource(R.string.watch_settings_send)) }
            result?.let {
                Text(
                    stringResource(if (it) R.string.watch_settings_sent else R.string.watch_settings_no_watch),
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
    if (asking) {
        StopAlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.watch_settings_confirm_title)) },
            text = { Text(stringResource(R.string.watch_settings_confirm_message)) },
            confirmButton = { Button(onClick = { asking = false; send() }) { Text(stringResource(R.string.watch_settings_send)) } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel_button)) } },
        )
    }
}

/** Whether what is about to be sent changes presence or the confirmation of orders. */
internal fun needsConfirmation(before: WatchAppSettings, after: WatchAppSettings): Boolean =
    before.presence != after.presence || before.confirm != after.confirm || before.alerts && !after.alerts

@Composable
private fun WatchSettingRow(checked: Boolean, label: String, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, color = Color.White, style = MaterialTheme.typography.bodyMedium)
    }
}
