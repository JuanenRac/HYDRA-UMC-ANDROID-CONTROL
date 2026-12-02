// =============================================================================
// HYDRA-UMC CONTROL - Advanced Manual Robot Control Console
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import android.widget.Toast
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*

import kotlinx.coroutines.delay
import android.os.Vibrator
import android.os.VibrationEffect
import android.content.Context
import android.annotation.SuppressLint

import com.hydraumc.control.viewmodel.RobotViewModel
import com.hydraumc.control.viewmodel.RobotState
import com.hydraumc.control.R
import com.hydraumc.control.network.ListenOnly
import com.hydraumc.control.network.RobotCommandContract
import com.hydraumc.control.network.WsStatus
import com.hydraumc.control.ui.theme.metallicIndustrial
import com.hydraumc.control.ui.theme.StatusLed
import com.hydraumc.control.ui.theme.HydraButton
import com.hydraumc.control.ui.theme.IndustrialDanger
import com.hydraumc.control.ui.theme.MetallicCyan

/**
 * Advanced Digital Readout (DRO) Component
 */
@Composable
fun DigitalReadout(label: String, value: Double, unit: String = "", color: Color = MetallicCyan, decimals: Int = 2) {
    Column(
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
            .padding(8.dp)
            .width(80.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Color.Gray, fontWeight = FontWeight.Bold)
        Text(
            text = java.util.Locale.US.let { String.format(it, "%." + decimals + "f", value) },
            style = MaterialTheme.typography.titleMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            color = color,
            fontWeight = FontWeight.Black,
            maxLines = 1
        )
        if (unit.isNotEmpty()) {
            Text(unit, style = MaterialTheme.typography.labelSmall, color = Color.DarkGray)
        }
    }
}

/**
 * Endstop Indicator Component
 */
@Composable
fun EndstopIndicator(label: String, active: Boolean) {
    val glowColor by animateColorAsState(if (active) Color.Red else Color(0xFF1A1A1A))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.3f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(glowColor)
        )
        Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) Color.Red else Color.Gray, fontWeight = FontWeight.Black, fontSize = 9.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlScreen(viewModel: RobotViewModel, onOpenThreeD: (() -> Unit)? = null) {
    val context = LocalContext.current
    val vibrator = remember { context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator }

    // viewModel.lastError was never read anywhere outside LoginScreen.kt/
    // SettingsScreen.kt - a failed jog, valve/pump toggle, or even E-STOP
    // (RobotViewModel.kt's own sendAtomicCommand()) set it, but an operator
    // sitting on THIS screen (where commands actually get sent) had no way
    // to ever see that. Same Toast pattern already used a few lines down
    // for the E-STOP/STOP hold confirmation, not a new UI mechanism.
    LaunchedEffect(viewModel.lastError.value) {
        viewModel.lastError.value?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
    
    @SuppressLint("MissingPermission")
    fun vibrate(pattern: LongArray? = null, duration: Long = 50) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                if (pattern != null) vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
                else vibrator?.vibrate(VibrationEffect.createOneShot(duration, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                if (pattern != null) vibrator?.vibrate(pattern, -1)
                else vibrator?.vibrate(duration)
            }
        } catch (_: Exception) {}
    }

    val robots = viewModel.robots.value
    val selectedId = viewModel.selectedRobotId.value
    val connectionState = viewModel.connectionState.value
    val selectedRobot = robots.find { it.id == selectedId }

    // Reservations and the safety limits of the selected robot model are read from the server
    // when this screen opens, when the robot changes and every 15 s while it stays open.
    LaunchedEffect(selectedId, connectionState) {
        // The server pushes the reservations when they change: after the first read, the poll rests while a push is recent.
        var first = true
        while (true) {
            viewModel.refreshAccess(fromPoll = !first)
            first = false
            delay(15_000)
        }
    }
    // A clock for the countdown of the jog arming, which ends by itself.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            nowMs = System.currentTimeMillis()
        }
    }

    var expandedRobot by remember { mutableStateOf(false) }
    // Real, server-synced jog step (was a local `var stepSize by
    // remember {...}` defaulting to 10.0 here, independently of
    // ThreeDScreen.kt's own local default of 1.0 - the two never agreed,
    // let alone matched STUDIO's) - see RobotViewModel.setJogStep's own
    // header comment. `?? 1.0` matches every other reader of this same
    // field (STUDIO's RobotDetail.tsx, ThreeDScreen.kt).
    val stepSize = selectedRobot?.jogStep ?: 1.0
    var activeTarget by remember { mutableStateOf("robot") }
    
    var speedState by remember(selectedRobot?.speed) { mutableFloatStateOf(selectedRobot?.speed?.toFloat() ?: 100f) }
    var accelState by remember(selectedRobot?.acceleration) { mutableFloatStateOf(selectedRobot?.acceleration?.toFloat() ?: 500f) }

    // Listen only dims the controls it disables (the DSI does the same); STOP and the playback console stay as they are.
    val controlAlpha = ListenOnly.controlAlpha(viewModel.listenOnly.value)
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .padding(bottom = 110.dp) // Space for playback bar
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (viewModel.listenOnly.value) {
                Text(
                    stringResource(R.string.control_listen_only_banner),
                    color = Color(0xFFFFC107),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().background(Color(0x33FFC107), RoundedCornerShape(8.dp)).padding(8.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            // Top Status Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(stringResource(R.string.robot_control_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
                    Row {
                        Text(
                            text = stringResource(R.string.status_label).uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.LightGray,
                            fontWeight = FontWeight.Bold
                        )
                        val isConnected = connectionState == WsStatus.CONNECTED
                        Text(
                            text = connectionState.label().uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isConnected) Color(0xFF10B981) else Color(0xFFF43F5E),
                            fontWeight = FontWeight.Black
                        )
                    }
                }
                StatusLed(
                    isOn = connectionState == WsStatus.CONNECTED,
                    activeColor = MetallicCyan,
                    size = 20.dp
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            onOpenThreeD?.let { open ->
                androidx.compose.material3.FilledTonalButton(onClick = open, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.open_3d_view))
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // Robot Selector Card
            Box(modifier = Modifier.fillMaxWidth().metallicIndustrial(backgroundColor = Color(0xFF111827))) {
                ExposedDropdownMenuBox(
                    expanded = expandedRobot,
                    onExpandedChange = { expandedRobot = !expandedRobot },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = selectedRobot?.name ?: stringResource(R.string.select_active_node),
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.networked_robot)) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expandedRobot) },
                        modifier = Modifier.menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                        colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                        textStyle = LocalTextStyle.current.copy(fontWeight = FontWeight.Black, color = Color.White)
                    )
                    StopExposedDropdownMenu(expanded = expandedRobot, onDismissRequest = { expandedRobot = false }) {
                        robots.forEach { robot ->
                            DropdownMenuItem(
                                text = { Text("${robot.name} (A${robot.id} - ${robot.model})") },
                                onClick = { viewModel.selectedRobotId.value = robot.id; expandedRobot = false }
                            )
                        }
                    }
                }
            }

            if (selectedRobot != null) {
                Spacer(modifier = Modifier.height(12.dp))

                AccessPanel(viewModel, selectedRobot.id, nowMs)

                Spacer(modifier = Modifier.height(12.dp))

                // TELEMETRY DRO SECTION
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.05f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.real_time_telemetry), style = MaterialTheme.typography.labelSmall, color = Color.Gray, fontWeight = FontWeight.Black)
                            if (selectedRobot.isPlaying) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(Color.Green))
                                    Text("${stringResource(R.string.playing_status).uppercase()} - STEP ${selectedRobot.activeStep}", style = MaterialTheme.typography.labelSmall, color = Color.Green, fontWeight = FontWeight.Black)
                                }
                            }
                        }
                        
                        Spacer(modifier = Modifier.height(8.dp))
                        
                        // Cartesian DRO
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            DigitalReadout("X", selectedRobot.posX, "mm")
                            DigitalReadout("Y", selectedRobot.posY, "mm")
                            DigitalReadout("Z", selectedRobot.posZ, "mm")
                            DigitalReadout("SPD", selectedRobot.speed, "%", Color.Yellow, decimals = 0)
                        }
                        
                        Spacer(modifier = Modifier.height(8.dp))
                        
                        // Joint DRO 1
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            DigitalReadout("J1", selectedRobot.j1, "°", Color(0xFF0EA5E9))
                            DigitalReadout("J2", selectedRobot.j2, "°", Color(0xFF0EA5E9))
                            DigitalReadout("J3", selectedRobot.j3, "°", Color(0xFF0EA5E9))
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Joint DRO 2
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            DigitalReadout("J4", selectedRobot.j4, "°", Color(0xFF0EA5E9))
                            DigitalReadout("J5", selectedRobot.j5, "°", Color(0xFF0EA5E9))
                            DigitalReadout("J6", selectedRobot.j6, "°", Color(0xFF0EA5E9))
                        }
                        
                        Spacer(modifier = Modifier.height(8.dp))
                        
                        // Endstop Matrix
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("x1", "x2", "y1", "y2", "z0").forEach { endstop ->
                                EndstopIndicator(endstop.uppercase(), selectedRobot.endstops[endstop] ?: false)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // (The "Disable node"/"Enable node" button is gone: the server has no
                // such command, so it answered 400 and the robot was never disabled.)

                // JOYSTICK - same Joystick3D component (and same onJog(dx,dy,dz)
                // contract) HYDRA-UMC-STUDIO already uses for robot A1's own
                // floating 3D overlay (see Joystick3D.kt's own header comment) -
                // full 8-direction D-pad (diagonals fire both X and Y in one
                // press-and-hold, same as STUDIO), not a 6-button
                // cardinal-only cross.
                Box(modifier = Modifier.fillMaxWidth().alpha(controlAlpha).metallicIndustrial()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(8.dp)) {
                        Text(stringResource(R.string.virtual_joystick).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = Color.Gray)

                        if (selectedRobot.hasXYTable) {
                            Row(modifier = Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = activeTarget == "robot", onClick = { activeTarget = "robot" }, label = { Text(stringResource(R.string.arm_label)) })
                                FilterChip(selected = activeTarget == "xytable", onClick = { activeTarget = "xytable" }, label = { Text(stringResource(R.string.xy_table).uppercase()) })
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1.0, 10.0, 50.0).forEach { size ->
                                FilterChip(selected = stepSize == size, onClick = { viewModel.setJogStep(size) }, label = { Text("${size.toInt()}mm") })
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Z column only makes sense for the arm target - the XY
                        // table has no Z axis of its own. Joystick3D still shows the
                        // Z column even for the XY-table target (matches
                        // STUDIO's own fixed layout) rather than the geometry
                        // jumping around when toggling Robot/XY Table - it's
                        // just disabled via zEnabled instead.
                        // While a trajectory runs (playing and not paused) the server's
                        // playback and a jog would both write the same setpoint.
                        // When the administrator requires it, the jog also waits for the explicit arming (AccessPanel).
                        val jogAllowed = selectedRobot.online && !(selectedRobot.isPlaying && !selectedRobot.isPaused) &&
                            !viewModel.jogNeedsArming(selectedRobot.id, nowMs)
                        Joystick3D(
                            enabled = jogAllowed,
                            zEnabled = jogAllowed && activeTarget == "robot",
                            onJog = { dx, dy, dz ->
                                vibrate()
                                // jogXYZ resolves the combined delta against this
                                // robot's own real kinematics once (Parol6 today -
                                // see its own doc comment) instead of 3 independent
                                // per-axis jog() calls, matching STUDIO's own
                                // floating joystick overlay for the same robot.
                                viewModel.jogXYZ(activeTarget, dx, dy, dz, stepSize)
                            },
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        // Dedicated base-rotation (J1) buttons, requested
                        // directly alongside the XYZ jog D-pad above -
                        // mirrors STUDIO's own new base-rotation buttons.
                        // Only meaningful for the arm target - the XY table
                        // has no J1 concept, same gate zEnabled above uses.
                        BaseRotationButtons(
                            enabled = jogAllowed && activeTarget == "robot",
                            onRotate = { direction ->
                                vibrate()
                                viewModel.jogJ1(direction, stepSize)
                            },
                        )
                    }
                }

                // HOME/RESET: drawn only when the person switched it on in the Access panel; two confirmations.
                Spacer(modifier = Modifier.height(8.dp))
                Box(modifier = Modifier.alpha(controlAlpha)) { HomeResetControl(viewModel, selectedRobot, nowMs) }

                // The link to the server and the continuous jog held by a dead-man (both off or hidden until switched on in the Access panel).
                Spacer(modifier = Modifier.height(8.dp))
                LinkHealthChip(viewModel)
                DeadManJogControl(viewModel, selectedRobot, activeTarget)

                // The Work (trajectory file) loaded in the robot, and the list to pick another from.
                Spacer(modifier = Modifier.height(8.dp))
                WorkSelector(viewModel, selectedRobot)

                // I/O SECTION
                Spacer(modifier = Modifier.height(16.dp))
                Text(stringResource(R.string.industrial_io_hub), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = Color.Gray)
                Spacer(modifier = Modifier.height(8.dp))
                
                Row(modifier = Modifier.fillMaxWidth().alpha(controlAlpha), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HydraButton(
                        text = stringResource(R.string.valve_n, 1),
                        icon = Icons.Default.WaterDrop,
                        onClick = { vibrate(); viewModel.toggleValve(0) },
                        modifier = Modifier.weight(1f),
                        backgroundColor = if (selectedRobot.valves.getOrElse(0){false}) Color(0xFF00ACC1) else Color(0xFF1E293B)
                    )
                    HydraButton(
                        text = stringResource(R.string.valve_n, 2),
                        icon = Icons.Default.WaterDrop,
                        onClick = { vibrate(); viewModel.toggleValve(1) },
                        modifier = Modifier.weight(1f),
                        backgroundColor = if (selectedRobot.valves.getOrElse(1){false}) Color(0xFF00ACC1) else Color(0xFF1E293B)
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth().alpha(controlAlpha), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HydraButton(
                        text = stringResource(R.string.vacuum_n, 1),
                        icon = Icons.Default.PowerSettingsNew,
                        onClick = { vibrate(); viewModel.togglePump(0) },
                        modifier = Modifier.weight(1f),
                        backgroundColor = if (selectedRobot.pumps.getOrElse(0){false}) Color(0xFFFB8C00) else Color(0xFF1E293B)
                    )
                    HydraButton(
                        text = stringResource(R.string.vacuum_n, 2),
                        icon = Icons.Default.PowerSettingsNew,
                        onClick = { vibrate(); viewModel.togglePump(1) },
                        modifier = Modifier.weight(1f),
                        backgroundColor = if (selectedRobot.pumps.getOrElse(1){false}) Color(0xFFFB8C00) else Color(0xFF1E293B)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = Color.White.copy(alpha = 0.1f))
                Spacer(modifier = Modifier.height(16.dp))

                // SETTINGS SLIDERS
                Text(stringResource(R.string.tab_settings).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Black, color = Color.Gray)
                Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp).alpha(controlAlpha)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.feedrate_override), style = MaterialTheme.typography.bodySmall, color = Color.White)
                        Text("${speedState.toInt()}%", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = MetallicCyan)
                    }
                    Slider(
                        value = speedState,
                        onValueChange = { speedState = it },
                        onValueChangeFinished = { viewModel.setSpeed(speedState.toDouble(), accelState.toDouble()) },
                        valueRange = RobotCommandContract.SPEED_MIN.toFloat()..RobotCommandContract.SPEED_MAX.toFloat(),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.acceleration_ramp), style = MaterialTheme.typography.bodySmall, color = Color.White)
                        Text("${accelState.toInt()}%", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = Color.Yellow)
                    }
                    Slider(
                        value = accelState,
                        onValueChange = { accelState = it },
                        onValueChangeFinished = { viewModel.setSpeed(speedState.toDouble(), accelState.toDouble()) },
                        valueRange = RobotCommandContract.SPEED_MIN.toFloat()..RobotCommandContract.SPEED_MAX.toFloat(), // the range the server applies (it ignores values outside 10..500)
                    )

                    Spacer(modifier = Modifier.height(24.dp))

                    // OPERATION PROGRESS BAR
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.operation_progress), style = MaterialTheme.typography.labelSmall, color = Color.Gray, fontWeight = FontWeight.Black)
                            val progress = if (selectedRobot.recordedPointsCount > 0) (selectedRobot.activeStep.coerceAtLeast(0).toFloat() / (selectedRobot.recordedPointsCount - 1).coerceAtLeast(1).toFloat()) else 0f
                            Text(String.format(java.util.Locale.US, "%.1f%%", progress * 100), style = MaterialTheme.typography.labelSmall, color = Color.Green, fontWeight = FontWeight.Black)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        val progress = if (selectedRobot.recordedPointsCount > 0) (selectedRobot.activeStep.coerceAtLeast(0).toFloat() / (selectedRobot.recordedPointsCount - 1).coerceAtLeast(1).toFloat()) else 0f
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                            color = Color(0xFF10B981),
                            trackColor = Color.DarkGray
                        )
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(48.dp), tint = Color.DarkGray)
                        Text(stringResource(R.string.no_node_selected), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Black, color = Color.DarkGray)
                        Text(stringResource(R.string.select_node_desc), style = MaterialTheme.typography.bodyMedium, color = Color.Gray)
                    }
                }
            }
        }

        // FLOATING PLAYBACK CONSOLE - shared with ThreeDScreen.kt's 3D
        // viewport (portrait and fullscreen-landscape), see PlaybackConsole.kt
        // for why this is a single, real implementation rather than a
        // second copy of the E-STOP long-press protection.
        if (selectedRobot != null) {
            Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)) {
                PlaybackConsole(viewModel = viewModel, selectedRobot = selectedRobot)
            }
        }
    }
}
