// =============================================================================
// HYDRA-UMC CONTROL - Configuration screen for managing connectivity settings
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import android.Manifest
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import com.hydraumc.control.model.BleDevice
import com.hydraumc.control.model.ServerInfo
import com.hydraumc.control.update.AppUpdateState
import com.hydraumc.control.update.AppUpdateViewModel
import com.hydraumc.control.update.DeviceUpdateFailure
import com.hydraumc.control.update.DeviceUpdateState

/**
 * Screen that handles Wi-Fi and Bluetooth connectivity settings.
 * 
 * @param viewModel The shared RobotViewModel.
 * @param onEnableBluetooth Callback to request Bluetooth activation.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalPermissionsApi::class)
@Composable
fun SettingsScreen(
    viewModel: RobotViewModel,
    updateViewModel: AppUpdateViewModel,
    onEnableBluetooth: () -> Unit = {},
    openTab: Int = SettingsTab.CONNECTION,
) {
    val updateState by updateViewModel.state.collectAsState()
    // Tapping "Download and install" on the update dialog (MainScreen.kt)
    // starts the download and navigates here, so the operator sees the
    // progress, the install-permission prompt or a failure without having
    // to open Settings > Updates by hand. This screen opens directly on the
    // Updates tab whenever an update is actively in flight, and defaults to
    // Wi-Fi otherwise.
    // Evaluated once, at this screen's own first composition - not a race
    // with downloadAndInstall's own coroutine: the state at the moment the
    // button was tapped was Available (that's the only way the dialog
    // could have been showing), and Available is itself one of the
    // "actively in flight" states below, so whichever of Available/
    // Downloading the coroutine has reached by the time this screen first
    // composes, the outcome is the same tab.
    val initialTabIndex = when (updateState) {
        is AppUpdateState.Available, is AppUpdateState.Downloading,
        is AppUpdateState.InstallPermissionRequired, AppUpdateState.Installing -> SettingsTab.UPDATES
        else -> openTab
    }
    /** Index of the currently selected settings tab. */
    var selectedTabIndex by remember { mutableIntStateOf(initialTabIndex) }
    /** List of tab items for Wi-Fi, Bluetooth, notifications and application updates. */
    val tabs = listOf(
        TabItem(stringResource(R.string.tab_wifi), Icons.Default.Wifi),
        TabItem(stringResource(R.string.tab_bluetooth), Icons.Default.Bluetooth),
        TabItem(stringResource(R.string.tab_notifications), Icons.Default.Notifications),
        TabItem(stringResource(R.string.tab_updates), Icons.Default.Update),
        TabItem(stringResource(R.string.tab_security), Icons.Default.Lock),
    )

    Column(modifier = Modifier.fillMaxSize()) {
        // Icon and words: the row scrolls sideways when the words of a language do not fit.
        ScrollableTabRow(selectedTabIndex = selectedTabIndex, edgePadding = 8.dp, containerColor = MaterialTheme.colorScheme.background) {
            tabs.forEachIndexed { index, tab ->
                Tab(
                    selected = selectedTabIndex == index,
                    onClick = { selectedTabIndex = index },
                    icon = { Icon(tab.icon, contentDescription = null) },
                    text = { Text(tab.title, maxLines = 1) },
                )
            }
        }

        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            when (selectedTabIndex) {
                0 -> WifiSettings(viewModel)
                1 -> BluetoothSettings(viewModel, onEnableBluetooth)
                2 -> NotificationSettings(viewModel)
                // two sources of updates, one above the other: the tab scrolls when they do not fit
                3 -> Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    UpdateSettings(updateState, updateViewModel)
                    Spacer(modifier = Modifier.height(24.dp))
                    DeviceUpdateSettings(updateViewModel) { updateViewModel.checkDevice(viewModel.apiClient, asked = true) }
                }
                4 -> SecuritySettings(viewModel)
            }
        }
    }
}

/** The tabs of Settings, in their order. */
object SettingsTab {
    const val CONNECTION = 0
    const val NOTICES = 2
    const val UPDATES = 3
    const val SECURITY = 4
}

/** 
 * Data class representing a tab item in the Settings screen.
 * @property title The display title of the tab.
 * @property icon The icon associated with the tab.
 */
data class TabItem(val title: String, val icon: ImageVector)

/**
 * Settings page for the in-app notifications toggle - see
 * NotificationPrefs.kt's own header comment for why this exists alongside
 * Android's own per-app system notification permission.
 * @param viewModel The shared RobotViewModel.
 */
@Composable
private fun NotificationSettings(viewModel: RobotViewModel) {
    val notificationsEnabled = viewModel.notificationsEnabled.value

    Column {
        Text(stringResource(R.string.notifications_settings_title), style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.notifications_enable_toggle), style = MaterialTheme.typography.titleMedium)
            Switch(
                checked = notificationsEnabled,
                onCheckedChange = { viewModel.setNotificationsEnabled(it) },
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            stringResource(R.string.notifications_enable_description),
            style = MaterialTheme.typography.bodySmall,
            color = Color.Gray,
        )
        Spacer(modifier = Modifier.height(16.dp))
        ServerPushSettings(viewModel)
    }
}

/** The push messages of the server: they reach the phone with the app closed, and they only inform. */
@Composable
private fun ServerPushSettings(viewModel: RobotViewModel) {
    val push = viewModel.push

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.push_switch_label), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Switch(checked = push.enabled.value, onCheckedChange = { push.set(it) }, enabled = push.available)
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            stringResource(if (push.available) R.string.push_switch_hint else R.string.push_unavailable),
            style = MaterialTheme.typography.bodySmall,
            color = Color.Gray,
        )
        val outcome = when (push.result.value) {
            PushResult.REGISTERED -> R.string.push_registered
            PushResult.SERVER_OFF -> R.string.push_server_off
            PushResult.LISTEN_ONLY -> R.string.push_listen_only
            PushResult.FAILED -> R.string.push_failed
            null -> null
        }
        if (outcome != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(stringResource(outcome), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        }
    }
}

/** The updates that come from the server of the cell, with no GitHub. */
@Composable
private fun DeviceUpdateSettings(updateViewModel: AppUpdateViewModel, onCheck: () -> Unit) {
    val state by updateViewModel.device.state.collectAsState()
    Column {
        Text(stringResource(R.string.device_update_title), style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(8.dp))
        Text(stringResource(R.string.device_update_intro), style = MaterialTheme.typography.bodyMedium)
        Spacer(modifier = Modifier.height(8.dp))
        when (val now = state) {
            DeviceUpdateState.Idle, DeviceUpdateState.UpToDate, is DeviceUpdateState.Failed -> {
                if (now is DeviceUpdateState.UpToDate) Text(stringResource(R.string.device_update_up_to_date), color = MaterialTheme.colorScheme.primary)
                if (now is DeviceUpdateState.Failed) Text(stringResource(deviceUpdateFailureText(now.reason)), color = MaterialTheme.colorScheme.error)
                Spacer(modifier = Modifier.height(8.dp))
                HydraButton(text = stringResource(R.string.device_update_check), onClick = onCheck, modifier = Modifier.fillMaxWidth())
            }
            DeviceUpdateState.Checking -> CircularProgressIndicator()
            is DeviceUpdateState.Available -> {
                Text(stringResource(R.string.update_version_new, now.offer.versionName), color = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.height(8.dp))
                HydraButton(text = stringResource(R.string.update_download_install), onClick = { updateViewModel.device.downloadAndInstall(now.offer) }, modifier = Modifier.fillMaxWidth())
            }
            is DeviceUpdateState.Downloading -> {
                Text(stringResource(R.string.update_downloading, now.percent))
                LinearProgressIndicator(progress = { now.percent / 100f }, modifier = Modifier.fillMaxWidth())
            }
            is DeviceUpdateState.PermissionRequired -> {
                Text(stringResource(R.string.update_install_permission))
                Spacer(modifier = Modifier.height(8.dp))
                HydraButton(text = stringResource(R.string.update_allow_install), onClick = updateViewModel.device::openPermissionSettings, modifier = Modifier.fillMaxWidth())
            }
            is DeviceUpdateState.Installing -> Text(stringResource(R.string.update_installing))
        }
    }
}

private fun deviceUpdateFailureText(reason: DeviceUpdateFailure): Int = when (reason) {
    DeviceUpdateFailure.NOT_OFFERED -> R.string.device_update_not_offered
    DeviceUpdateFailure.NETWORK -> R.string.device_update_network
    DeviceUpdateFailure.DAMAGED -> R.string.device_update_damaged
    DeviceUpdateFailure.OTHER_SIGNER -> R.string.device_update_other_signer
    DeviceUpdateFailure.NOT_NEWER -> R.string.device_update_not_newer
    DeviceUpdateFailure.INSTALLER -> R.string.device_update_installer
}

/** Settings page for the signed, operator-approved GitHub Release update path. */
@Composable
private fun UpdateSettings(state: AppUpdateState, updateViewModel: AppUpdateViewModel) {
    Column {
        Text(stringResource(R.string.app_updates), style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            stringResource(R.string.update_current_version, com.hydraumc.control.BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(modifier = Modifier.height(16.dp))
        when (state) {
            AppUpdateState.Idle, AppUpdateState.UpToDate -> {
                if (state is AppUpdateState.UpToDate) {
                    Text(stringResource(R.string.update_up_to_date), color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(8.dp))
                }
                HydraButton(
                    text = stringResource(R.string.update_check),
                    onClick = updateViewModel::checkForUpdate,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AppUpdateState.Checking -> {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(8.dp))
                Text(stringResource(R.string.update_checking))
            }
            is AppUpdateState.Available -> UpdateAvailableContent(
                update = state.update,
                onDownload = { updateViewModel.downloadAndInstall(state.update) },
            )
            is AppUpdateState.Downloading -> {
                Text(stringResource(R.string.update_downloading, state.progress ?: 0))
                state.progress?.let { LinearProgressIndicator(progress = { it / 100f }, modifier = Modifier.fillMaxWidth()) }
            }
            is AppUpdateState.InstallPermissionRequired -> {
                Text(stringResource(R.string.update_install_permission))
                Spacer(modifier = Modifier.height(8.dp))
                HydraButton(
                    text = stringResource(R.string.update_allow_install),
                    onClick = updateViewModel::openInstallPermissionSettings,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AppUpdateState.Installing -> Text(stringResource(R.string.update_installing))
            is AppUpdateState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                Spacer(modifier = Modifier.height(8.dp))
                HydraButton(
                    text = stringResource(R.string.update_check),
                    onClick = updateViewModel::checkForUpdate,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

// The update AlertDialog sizes its `text` slot tightly around its
// title/buttons, so long release notes would be squeezed or clipped
// instead of scrolled. The dialog therefore shows installed vs new
// version as two clearly labeled lines (not one blended sentence) and
// keeps the notes themselves in a dedicated, properly scrollable
// ReleaseNotesDialog opened via its own button, sized to fit real
// release-notes-length text.
@Composable
fun UpdateAvailableContent(
    update: com.hydraumc.common.AvailableUpdate,
    onDownload: () -> Unit,
) {
    var showReleaseNotes by remember { mutableStateOf(false) }

    if (showReleaseNotes) {
        ReleaseNotesDialog(update = update, onDismiss = { showReleaseNotes = false })
    }

    Column {
        Text(
            stringResource(R.string.update_version_installed, com.hydraumc.control.BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.update_version_new, update.version.toString()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (update.notes.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(onClick = { showReleaseNotes = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.update_view_changes))
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
        HydraButton(
            text = stringResource(R.string.update_download_install),
            onClick = onDownload,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * A properly scrollable, full-size dialog for a release's notes - see
 * UpdateAvailableContent's own comment for why this exists as its own
 * dialog instead of being crammed into the update AlertDialog itself.
 * @param update The release whose notes to show.
 * @param onDismiss Callback to close this dialog.
 */
@Composable
private fun ReleaseNotesDialog(update: com.hydraumc.common.AvailableUpdate, onDismiss: () -> Unit) {
    StopDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            tonalElevation = 4.dp,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.8f),
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
                Text(update.releaseName.ifBlank { update.version.toString() }, style = MaterialTheme.typography.titleLarge)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(R.string.update_version_new, update.version.toString()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Box(modifier = Modifier.weight(1f)) {
                    Text(
                        update.notes,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                HydraButton(
                    text = stringResource(R.string.update_close),
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** 
 * Composable for managing Wi-Fi/Network connection settings.
 * @param viewModel The shared RobotViewModel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WifiSettings(viewModel: RobotViewModel) {
    /** Local state for the target IP address input. */
    var ipAddress by remember { mutableStateOf(viewModel.ipAddress.value) }
    /** Local state for the target port input. */
    var port by remember { mutableStateOf(viewModel.port.value) }
    /** List of discovered HYDRA-UMC servers on the LAN. */
    val discoveredServers = viewModel.discoveredServers.value
    /** Flag indicating if a network scan is in progress. */
    val isScanning = viewModel.isScanning.value
    /** Last reported connection error message. */
    val lastError = viewModel.lastError.value

    // Follows a server picked from the list below or from the header.
    LaunchedEffect(viewModel.ipAddress.value, viewModel.port.value) {
        ipAddress = viewModel.ipAddress.value
        port = viewModel.port.value
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        SavedServersSection(viewModel)
        Text(stringResource(R.string.connection_settings), style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = ipAddress,
            onValueChange = { ipAddress = it },
            label = { Text(stringResource(R.string.ip_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = port,
            onValueChange = { port = it },
            label = { Text(stringResource(R.string.port_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(16.dp))
        HydraButton(
            text = stringResource(R.string.save_and_connect),
            onClick = {
                viewModel.ipAddress.value = ipAddress
                viewModel.port.value = port
                viewModel.connect()
            },
            modifier = Modifier.fillMaxWidth(),
        )

        if (lastError != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(lastError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        Spacer(modifier = Modifier.height(24.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.search_local), style = MaterialTheme.typography.titleMedium)
            if (isScanning) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                HydraButton(
                    text = stringResource(R.string.scan_button),
                    onClick = { viewModel.scanNetwork() }
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        if (discoveredServers.isEmpty() && !isScanning) {
            Text(stringResource(R.string.no_results_yet), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                discoveredServers.forEach { server ->
                    ServerCard(server) {
                        ipAddress = server.host
                        port = server.port.toString()
                        viewModel.connectToDiscovered(server)
                    }
                }
            }
        }
    }
}

/** 
 * UI component representing a discovered server in a list.
 * @param server The ServerInfo data.
 * @param onConnect Callback for when the user wants to connect to this server.
 */
@Composable
private fun ServerCard(server: ServerInfo, onConnect: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .metallicIndustrial()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(server.displayName, style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.server_info, server.host, server.port, server.controllerCount, server.robotCount),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            HydraButton(
                text = stringResource(R.string.connect_button),
                onClick = onConnect
            )
        }
    }
}

/** 
 * Composable for managing Bluetooth settings and scanning.
 * @param viewModel The shared RobotViewModel.
 * @param onEnableBluetooth Callback to trigger system Bluetooth dialog.
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun BluetoothSettings(viewModel: RobotViewModel, onEnableBluetooth: () -> Unit) {
    /** Rationale: Determine required Bluetooth permissions based on Android version. */
    val bluetoothPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    /** State to manage multiple runtime permissions. */
    val permissionState = rememberMultiplePermissionsState(permissions = bluetoothPermissions)
    val discoveredDevices = viewModel.discoveredBtDevices.value
    val isBtScanning = viewModel.isBtScanning.value
    val isBtEnabled = viewModel.isBtEnabled.value
    val lastBtError = viewModel.lastBtError.value

    // One-shot refresh on entering this screen, for the case Bluetooth was
    // toggled while the app process wasn't alive to see the system
    // broadcast at all. While the app IS alive, isBtEnabled/lastBtError
    // already stay live via RobotViewModel's own BroadcastReceiver for
    // ACTION_STATE_CHANGED (registered once in its init{}, not scoped to
    // this screen) - this call is just a safety net, not the primary path.
    LaunchedEffect(Unit) {
        viewModel.refreshBtStatus()
    }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.tab_bluetooth), style = MaterialTheme.typography.titleLarge)
            // The app cannot turn the radio off: it can only end its own session, or ask to turn Bluetooth on.
            if (!isBtEnabled) {
                Button(onClick = onEnableBluetooth) { Text(stringResource(R.string.bluetooth_turn_on)) }
            } else {
                OutlinedButton(onClick = { viewModel.disconnectBle() }, enabled = viewModel.bluetoothSession.value) {
                    Text(stringResource(R.string.bluetooth_disconnect))
                }
            }
        }
        
        Spacer(modifier = Modifier.height(16.dp))

        if (isBtEnabled) {
            if (!permissionState.allPermissionsGranted) {
                BluetoothPermissionSection(permissionState)
            } else {
                BluetoothScanSection(viewModel, isBtScanning, discoveredDevices)
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .metallicIndustrial(backgroundColor = MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.bt_physically_disabled), color = Color.White)
                    Spacer(modifier = Modifier.height(12.dp))
                    HydraButton(
                        text = stringResource(R.string.bt_enable_system_button),
                        onClick = onEnableBluetooth
                    )
                }
            }
        }

        if (lastBtError != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(lastBtError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** 
 * UI section to prompt the user for necessary Bluetooth permissions.
 * @param permissionState The permission state object.
 */
@OptIn(ExperimentalPermissionsApi::class)
@Composable
private fun BluetoothPermissionSection(permissionState: com.google.accompanist.permissions.MultiplePermissionsState) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .metallicIndustrial(backgroundColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column {
            Text(stringResource(R.string.bt_enable_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.bt_permission_required), style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(8.dp))
            HydraButton(
                text = stringResource(R.string.bt_grant_permission),
                onClick = { permissionState.launchMultiplePermissionRequest() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 
 * UI section for performing and displaying results of a Bluetooth scan.
 * @param viewModel The shared RobotViewModel.
 * @param isScanning Flag indicating if scanning is active.
 * @param devices List of discovered devices.
 */
@Composable
private fun BluetoothScanSection(
    viewModel: RobotViewModel,
    isScanning: Boolean,
    devices: List<BleDevice>
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.auto_discovery), style = MaterialTheme.typography.titleMedium)
            if (isScanning) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
        
        Spacer(modifier = Modifier.height(8.dp))
        
        if (!isScanning) {
            HydraButton(
                text = stringResource(R.string.bt_scan_button),
                onClick = { viewModel.scanBluetooth() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        
        Spacer(modifier = Modifier.height(8.dp))
        
        Text(
            stringResource(R.string.bt_enable_description),
            style = MaterialTheme.typography.bodySmall
        )

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.bt_show_all_devices), style = MaterialTheme.typography.titleSmall)
            Switch(
                checked = viewModel.bleShowAllDevices.value,
                onCheckedChange = { viewModel.bleShowAllDevices.value = it },
            )
        }
        Text(stringResource(R.string.bt_show_all_hint), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        
        Spacer(modifier = Modifier.height(16.dp))

        if (devices.isEmpty() && !isScanning) {
            Text(stringResource(R.string.bt_no_devices), style = MaterialTheme.typography.bodySmall, color = Color.Gray)
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(devices) { device ->
                    DeviceCard(device) {
                        viewModel.connectBle(device)
                    }
                }
            }
        }
    }
}

/** 
 * UI component representing a discovered BLE device in a list.
 * @param device The BleDevice data.
 * @param onConnect Callback for when the user wants to connect via BLE.
 */
@Composable
private fun DeviceCard(device: BleDevice, onConnect: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .metallicIndustrial()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(device.name ?: stringResource(R.string.bt_unnamed_device), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.bt_device_info, device.address, "${device.rssi} dBm"),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            HydraButton(
                text = stringResource(R.string.connect_button),
                onClick = onConnect
            )
        }
    }
}
