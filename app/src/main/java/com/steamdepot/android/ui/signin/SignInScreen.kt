package com.steamdepot.android.ui.signin

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.steam.AuthState
import com.steamdepot.android.ui.components.SegmentedTabs
import com.steamdepot.android.ui.theme.LocalMaritimePalette
import com.steamdepot.android.ui.theme.SteamDepotTheme
import com.steamdepot.android.util.QrCodeGenerator

@Composable
fun SignInScreen(
    authState: AuthState,
    onStartQrLogin: () -> Unit,
    onLoginWithCredentials: (String, String) -> Unit,
    onSubmitGuardCode: (String) -> Unit,
    onCheckApprovalNow: () -> Unit,
    onUseGuardCode: () -> Unit,
    onCancelAuth: () -> Unit,
    onContinueOffline: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var guardCode by rememberSaveable { mutableStateOf("") }

    Scaffold(
        containerColor = palette.bg,
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth().background(palette.bg)) {
                HorizontalDivider(color = palette.border)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = palette.success,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Direct Steam3 connection. Refresh tokens are encrypted locally via Android Keystore.",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp, lineHeight = 17.sp),
                        color = palette.muted,
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        tint = palette.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = "STEAM3 DIRECT CLIENT",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.secondary,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Steam Depot",
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Pull owned PC game depots and Steam Cloud saves directly to Android storage for native ports and launchers.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.muted,
                )
            }

            SegmentedTabs(
                options = listOf("QR Code", "Password & Guard"),
                selectedIndex = selectedTab,
                onSelect = { index ->
                    selectedTab = index
                    if (authState is AuthState.WaitingForQrScan && index != 0) {
                        onCancelAuth()
                    }
                },
            )

            if (authState is AuthState.Error) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(palette.dangerSoft)
                            .border(1.dp, palette.danger.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                            .padding(12.dp),
                ) {
                    Text(
                        text = authState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.danger,
                    )
                }
            }

            when (authState) {
                is AuthState.WaitingForDeviceConfirmation -> {
                    DeviceConfirmationPanel(
                        canUseCode = authState.canUseCode,
                        statusHint = authState.statusHint,
                        onCheckNow = onCheckApprovalNow,
                        onUseCode = onUseGuardCode,
                        onCancel = onCancelAuth,
                    )
                }

                is AuthState.WaitingForGuardCode -> {
                    GuardCodePanel(
                        isEmailCode = authState.isEmailCode,
                        previousIncorrect = authState.previousCodeWasIncorrect,
                        code = guardCode,
                        onCodeChange = { guardCode = it },
                        onSubmit = {
                            onSubmitGuardCode(guardCode)
                            guardCode = ""
                        },
                        onCancel = onCancelAuth,
                    )
                }

                else -> {
                    if (selectedTab == 0) {
                        QrSignInPanel(
                            authState = authState,
                            onStartQrLogin = onStartQrLogin,
                            onCancel = onCancelAuth,
                        )
                    } else {
                        CredentialsSignInPanel(
                            username = username,
                            password = password,
                            isBusy = authState is AuthState.Connecting || authState is AuthState.Authenticating,
                            statusLabel =
                                when (authState) {
                                    is AuthState.Connecting -> "Connecting to Steam..."
                                    is AuthState.Authenticating -> "Completing Steam sign-in..."
                                    else -> null
                                },
                            onUsernameChange = { username = it },
                            onPasswordChange = { password = it },
                            onSubmit = { onLoginWithCredentials(username, password) },
                            onCancel = onCancelAuth,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(onClick = onContinueOffline) {
                    Text(
                        text = "Inspect Local Storage & Snapshots Offline",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.secondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun QrSignInPanel(
    authState: AuthState,
    onStartQrLogin: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    val qrBitmap =
        remember(authState) {
            if (authState is AuthState.WaitingForQrScan) {
                runCatching { QrCodeGenerator.generate(authState.challengeUrl) }.getOrNull()
            } else {
                null
            }
        }

    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(palette.surface)
                .border(1.dp, palette.border, RoundedCornerShape(16.dp))
                .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(204.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White)
                    .border(1.dp, palette.border, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            when {
                qrBitmap != null -> {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "Steam Sign-In QR Code",
                        modifier = Modifier.size(180.dp),
                    )
                }

                authState is AuthState.Connecting || authState is AuthState.Authenticating -> {
                    CircularProgressIndicator(color = palette.primary)
                }

                else -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = null,
                            tint = palette.primary,
                            modifier = Modifier.size(64.dp),
                        )
                        Text(
                            text = "Tap below to request\na Steam QR session",
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.muted,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text =
                    when (authState) {
                        is AuthState.WaitingForQrScan -> "Scan with the Steam Mobile app"
                        is AuthState.Connecting -> "Connecting to Steam CM servers..."
                        is AuthState.Authenticating -> "Completing Steam sign-in..."
                        else -> "Sign in without typing your password"
                    },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
            )
            Text(
                text =
                    when (authState) {
                        is AuthState.WaitingForQrScan -> "POLLING STEAM CM · ACTIVE"
                        is AuthState.Connecting -> "HANDSHAKE · TCP / WSS"
                        else -> "STEAM GUARD QR AUTH"
                    },
                style = MaterialTheme.typography.labelMedium,
                color = palette.secondary,
            )
        }
    }

    Button(
        onClick = onStartQrLogin,
        modifier = Modifier.fillMaxWidth().height(50.dp),
        shape = RoundedCornerShape(12.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = palette.primary,
                contentColor = palette.onPrimary,
            ),
    ) {
        Text(
            text = if (authState is AuthState.WaitingForQrScan) "Generate Fresh QR Code" else "Generate Steam QR Code",
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
        )
    }

    if (authState is AuthState.WaitingForQrScan ||
        authState is AuthState.Connecting ||
        authState is AuthState.Authenticating
    ) {
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(text = "Cancel")
        }
    }
}

@Composable
private fun CredentialsSignInPanel(
    username: String,
    password: String,
    isBusy: Boolean,
    statusLabel: String?,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text("Steam Account Name") },
            singleLine = true,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
        )
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text("Password") },
            singleLine = true,
            enabled = !isBusy,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Button(
            onClick = onSubmit,
            enabled = !isBusy && username.isNotBlank() && password.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(12.dp),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = palette.primary,
                    contentColor = palette.onPrimary,
                ),
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = palette.onPrimary,
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.size(10.dp))
                Text(
                    text = statusLabel ?: "Signing in...",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp).padding(end = 4.dp),
                )
                Text(
                    text = "Sign In to Steam",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                )
            }
        }
        if (isBusy) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("Cancel")
            }
        }
    }
}

@Composable
private fun DeviceConfirmationPanel(
    canUseCode: Boolean,
    statusHint: String,
    onCheckNow: () -> Unit,
    onUseCode: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surface)
                .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                color = palette.secondary,
                strokeWidth = 2.2.dp,
            )
            Text(
                text = "Approve in Steam Mobile App",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Text(
            text = statusHint,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.muted,
        )
        Button(
            onClick = onCheckNow,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.onPrimary),
        ) {
            Text("I Approved It — Check Now")
        }
        if (canUseCode) {
            OutlinedButton(
                onClick = onUseCode,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("Enter Steam Guard Code Instead")
            }
        }
        TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
            Text("Cancel")
        }
    }
}

@Composable
private fun GuardCodePanel(
    isEmailCode: Boolean,
    previousIncorrect: Boolean,
    code: String,
    onCodeChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalMaritimePalette.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.surface)
                .border(1.dp, palette.border, RoundedCornerShape(14.dp))
                .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = if (isEmailCode) "Enter Email Steam Guard Code" else "Enter Steam Guard 2FA Code",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (previousIncorrect) {
            Text(
                text = "That code was rejected by Steam. Please enter the latest code.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.danger,
            )
        }
        OutlinedTextField(
            value = code,
            onValueChange = { onCodeChange(it.uppercase().take(8)) },
            label = { Text("5-character code") },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
        )
        Button(
            onClick = onSubmit,
            enabled = code.trim().length >= 5,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(containerColor = palette.primary, contentColor = palette.onPrimary),
        ) {
            Text("Verify Code")
        }
        TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
            Text("Cancel")
        }
    }
}

@Preview(showBackground = true)
@Composable
fun SignInScreenPreview() {
    SteamDepotTheme(darkTheme = false) {
        SignInScreen(
            authState = AuthState.Idle,
            onStartQrLogin = {},
            onLoginWithCredentials = { _, _ -> },
            onSubmitGuardCode = {},
            onCheckApprovalNow = {},
            onUseGuardCode = {},
            onCancelAuth = {},
            onContinueOffline = {},
        )
    }
}
