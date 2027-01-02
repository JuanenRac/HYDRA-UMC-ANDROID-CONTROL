// =============================================================================
// HYDRA-UMC CONTROL - User profile dialog for managing account details
// Copyright (C) 2026 JuanenRac (Electro Hobby 3D) <electrohobby3d@gmail.com>
// GPL-3.0-or-later - see LICENSE
// =============================================================================
package com.hydraumc.control

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Dialog that allows the user to view and edit their profile information.
 * @param viewModel The shared RobotViewModel.
 * @param onDismiss Callback to close the dialog.
 */
@Composable
fun UserProfileDialog(viewModel: RobotViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var username by remember { mutableStateOf(viewModel.loginUsername.value) }
    var password by remember { mutableStateOf(viewModel.loginPassword.value) }
    var passwordVisible by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf(viewModel.loginEmail.value) }
    var biometricEnabled by remember { mutableStateOf(viewModel.isBiometricEnabled.value) }
    var strongBiometric by remember { mutableStateOf(viewModel.isStrongBiometric.value) }

    val hasBiometricHardware = BiometricHelper.isBiometricAvailable(context)
    val hasStrongBiometric = BiometricHelper.isStrongBiometricAvailable(context)

    StopAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {}, // Custom button inside text
        title = {
            Text(stringResource(R.string.user_profile_title), fontWeight = FontWeight.ExtraBold)
        },
        text = {
            Box(modifier = Modifier.metallicIndustrial()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.username_label)) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(stringResource(R.string.password_label)) },
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = stringResource(if (passwordVisible) R.string.hide_password else R.string.show_password),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text(stringResource(R.string.email_label)) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )

                    if (hasBiometricHardware) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.biometric_setting_label),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = biometricEnabled,
                                onCheckedChange = { biometricEnabled = it }
                            )
                        }
                        if (biometricEnabled && hasStrongBiometric) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.biometric_strong_label),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = strongBiometric,
                                    onCheckedChange = { strongBiometric = it }
                                )
                            }
                            Text(
                                text = stringResource(R.string.biometric_strong_warning),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                    
                    // The three buttons only show an icon: a screen reader needs their names.
                    val closeName = stringResource(R.string.close_button)
                    val signOutName = stringResource(R.string.common_sign_out)
                    val saveName = stringResource(R.string.common_save)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HydraButton(
                            text = "",
                            icon = Icons.Default.Close,
                            onClick = onDismiss,
                            backgroundColor = Color.Gray,
                            modifier = Modifier.size(56.dp).semantics { contentDescription = closeName },
                        )
                        HydraButton(
                            text = "",
                            icon = Icons.AutoMirrored.Filled.Logout,
                            onClick = {
                                viewModel.logout()
                                onDismiss()
                            },
                            backgroundColor = Color(0xFFD32F2F),
                            modifier = Modifier.size(56.dp).semantics { contentDescription = signOutName },
                        )
                        HydraButton(
                            text = "",
                            icon = Icons.Default.Check,
                            onClick = {
                                viewModel.saveUserProfile(username, password, email, biometricEnabled, biometricEnabled && strongBiometric && hasStrongBiometric)
                                onDismiss()
                            },
                            modifier = Modifier.size(56.dp).semantics { contentDescription = saveName },
                        )
                    }
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        textContentColor = MaterialTheme.colorScheme.onSurface
    )
}
