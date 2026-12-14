package com.steamdepot.android.ui.signin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.steamdepot.android.steam.AuthState
import com.steamdepot.android.ui.components.ExpressiveSegmentedPills
import com.steamdepot.android.ui.components.ExpressiveSurfaceCard
import com.steamdepot.android.ui.components.SegmentedTabItem
import com.steamdepot.android.ui.components.ShimmerBox
import com.steamdepot.android.ui.theme.DepotTheme
import com.steamdepot.android.ui.theme.SteamDepotTheme
import com.steamdepot.android.util.Formatters
import com.steamdepot.android.util.QrCodeGenerator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val STEAM_MOBILE_PACKAGE = "com.valvesoftware.android.steam.community"

@Composable
fun SignInScreen(
    authState: AuthState,
    onPrewarmConnection: () -> Unit,
    onStartQrLogin: () -> Unit,
    onLoginWithCredentials: (String, String) -> Unit,
    onSubmitGuardCode: (String) -> Unit,
    onCheckApprovalNow: () -> Unit,
    onUseGuardCode: () -> Unit,
    onCancelAuth: () -> Unit,
    onContinueOffline: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var guardCode by rememberSaveable { mutableStateOf("") }
    var autoQrStarted by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onPrewarmConnection()
    }

    // Automatically request a QR session when landing on the QR tab so no extra tap is needed
    LaunchedEffect(selectedTab, authState) {
        if (selectedTab == 0 && authState is AuthState.Idle && !autoQrStarted) {
            autoQrStarted = true
            onStartQrLogin()
        }
    }

    val openSteamAppWithUrl: (String?) -> Unit = { challengeUrl ->
        val launched = launchSteamMobileApp(context, challengeUrl)
        if (!launched) {
            if (!challengeUrl.isNullOrBlank()) {
                copyToClipboard(context, "Steam Sign-In Link", challengeUrl)
            }
            scope.launch {
                snackbarHostState.showSnackbar(
                    if (!challengeUrl.isNullOrBlank()) {
                        "Steam Mobile app not found. Sign-in link copied instead."
                    } else {
                        "Steam Mobile app is not installed on this device."
                    },
                )
            }
        }
    }

    Scaffold(
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceContainer)
                        .navigationBarsPadding(),
            ) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.7f))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(semantic.successSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = semantic.success,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = "Direct Steam3 connection. Refresh tokens stay encrypted locally via Android Keystore.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(innerPadding)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Brand header matching Paper Artboard 01
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            tint = colors.onPrimary,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .background(colors.primaryContainer)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = "STEAM3 DIRECT",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onPrimaryContainer,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Sign in to Steam",
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Pull PC game depots & sync Steam Cloud saves directly to Android storage.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            ExpressiveSegmentedPills(
                items =
                    listOf(
                        SegmentedTabItem("QR Code", Icons.Rounded.QrCode2),
                        SegmentedTabItem("Password & Guard", Icons.Rounded.Lock),
                    ),
                selectedIndex = selectedTab,
                onSelect = { index ->
                    selectedTab = index
                    if (index == 1 && authState is AuthState.WaitingForQrScan) {
                        onCancelAuth()
                    } else if (index == 0 && authState is AuthState.Idle) {
                        autoQrStarted = true
                        onStartQrLogin()
                    }
                },
            )

            if (authState is AuthState.Error) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(semantic.dangerSoft)
                            .border(1.dp, semantic.danger.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = semantic.danger,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = authState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = semantic.danger,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            AnimatedContent(
                targetState =
                    when (authState) {
                        is AuthState.WaitingForDeviceConfirmation -> "confirm"
                        is AuthState.WaitingForGuardCode -> "code"
                        else -> if (selectedTab == 0) "qr" else "creds"
                    },
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "authPanel",
            ) { panel ->
                when (panel) {
                    "confirm" -> {
                        val confirmState = authState as? AuthState.WaitingForDeviceConfirmation
                        if (confirmState != null) {
                            DeviceConfirmationPanel(
                                canUseCode = confirmState.canUseCode,
                                statusHint = confirmState.statusHint,
                                onOpenSteamApp = { openSteamAppWithUrl(null) },
                                onCheckNow = onCheckApprovalNow,
                                onUseCode = onUseGuardCode,
                                onCancel = {
                                    autoQrStarted = true
                                    onCancelAuth()
                                },
                            )
                        }
                    }

                    "code" -> {
                        val codeState = authState as? AuthState.WaitingForGuardCode
                        if (codeState != null) {
                            GuardCodePanel(
                                isEmailCode = codeState.isEmailCode,
                                previousIncorrect = codeState.previousCodeWasIncorrect,
                                code = guardCode,
                                onCodeChange = { guardCode = it },
                                onSubmit = { submitted ->
                                    onSubmitGuardCode(submitted)
                                    guardCode = ""
                                },
                                onCancel = {
                                    autoQrStarted = true
                                    onCancelAuth()
                                },
                            )
                        }
                    }

                    "qr" -> {
                        QrSignInPanel(
                            authState = authState,
                            onStartQrLogin = {
                                autoQrStarted = true
                                onStartQrLogin()
                            },
                            onOpenInSteamApp = { url -> openSteamAppWithUrl(url) },
                            onCopyLink = { url ->
                                copyToClipboard(context, "Steam Sign-In Link", url)
                                scope.launch {
                                    snackbarHostState.showSnackbar("QR sign-in link copied to clipboard")
                                }
                            },
                            onCancel = {
                                autoQrStarted = true
                                onCancelAuth()
                            },
                        )
                    }

                    else -> {
                        CredentialsSignInPanel(
                            username = username,
                            password = password,
                            isBusy = authState is AuthState.Connecting || authState is AuthState.Authenticating,
                            statusLabel =
                                when (authState) {
                                    is AuthState.Connecting -> "Connecting to Steam..."
                                    is AuthState.Authenticating -> "Verifying credentials..."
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
                        text = "Browse Local Storage & Snapshots Offline",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.primary,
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
    onOpenInSteamApp: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val qrState = authState as? AuthState.WaitingForQrScan
    val qrBitmap =
        remember(qrState?.challengeUrl) {
            qrState?.challengeUrl?.let { url ->
                runCatching { QrCodeGenerator.generate(url) }.getOrNull()
            }
        }

    var remainingSeconds by remember(qrState?.expiresAtMs) {
        mutableIntStateOf(
            qrState?.let { ((it.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0) } ?: 0,
        )
    }

    LaunchedEffect(qrState?.expiresAtMs) {
        if (qrState == null) return@LaunchedEffect
        while (true) {
            val left = ((qrState.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
            remainingSeconds = left
            if (left <= 0) break
            delay(1_000L)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ExpressiveSurfaceCard(
            shape = RoundedCornerShape(24.dp),
            borderColor = colors.outlineVariant.copy(alpha = 0.75f),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (authState) {
                                            is AuthState.WaitingForQrScan -> semantic.success
                                            is AuthState.Connecting, is AuthState.Authenticating -> colors.primary
                                            else -> colors.onSurfaceVariant
                                        },
                                    ),
                        )
                        Text(
                            text =
                                when (authState) {
                                    is AuthState.WaitingForQrScan -> "Steam CM Ready · Polling"
                                    is AuthState.Connecting -> "Connecting to Steam CM..."
                                    is AuthState.Authenticating -> "Completing sign-in..."
                                    else -> "QR Session Paused"
                                },
                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
                            color = colors.onSurface,
                        )
                    }
                    if (qrState != null) {
                        Box(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(colors.surfaceContainer)
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = Formatters.formatCountdown(remainingSeconds),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (remainingSeconds <= 20) semantic.warning else colors.primary,
                            )
                        }
                    }
                }

                Box(
                    modifier =
                        Modifier
                            .size(192.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color.White)
                            .border(1.5.dp, colors.surfaceContainerHigh, RoundedCornerShape(20.dp))
                            .padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        qrBitmap != null -> {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription = "Steam Sign-In QR Code",
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        authState is AuthState.Connecting || authState is AuthState.Authenticating -> {
                            ShimmerBox(
                                modifier = Modifier.fillMaxSize(),
                                shape = RoundedCornerShape(12.dp),
                            )
                        }

                        else -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCode2,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(56.dp),
                                )
                                Text(
                                    text = "Tap Refresh QR to start",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF4B5D73),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }

                Text(
                    text = "Scan with another device, or tap below to approve directly in Steam Mobile on this phone.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
        }

        if (qrState != null) {
            Button(
                onClick = { onOpenInSteamApp(qrState.challengeUrl) },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = CircleShape,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Open in Steam Mobile App",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = onStartQrLogin,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = CircleShape,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh QR")
                }
                FilledTonalButton(
                    onClick = { onCopyLink(qrState.challengeUrl) },
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = CircleShape,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Copy Link")
                }
            }
        } else {
            Button(
                onClick = onStartQrLogin,
                enabled = authState !is AuthState.Connecting && authState !is AuthState.Authenticating,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = CircleShape,
            ) {
                if (authState is AuthState.Connecting || authState is AuthState.Authenticating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = colors.onPrimary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("Requesting Steam QR...")
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Generate Steam QR Code")
                }
            }

            if (authState is AuthState.Connecting || authState is AuthState.Authenticating) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = CircleShape,
                ) {
                    Text("Cancel")
                }
            }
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
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    val canSubmit = !isBusy && username.isNotBlank() && password.isNotBlank()

    ExpressiveSurfaceCard(
        shape = RoundedCornerShape(24.dp),
        borderColor = colors.outlineVariant.copy(alpha = 0.7f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedTextField(
                value = username,
                onValueChange = onUsernameChange,
                label = { Text("Steam Account Name") },
                singleLine = true,
                enabled = !isBusy,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next,
                        autoCorrectEnabled = false,
                    ),
                keyboardActions =
                    KeyboardActions(
                        onNext = { focusManager.moveFocus(FocusDirection.Down) },
                    ),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentType = ContentType.Username },
                shape = RoundedCornerShape(14.dp),
            )
            OutlinedTextField(
                value = password,
                onValueChange = onPasswordChange,
                label = { Text("Password") },
                singleLine = true,
                enabled = !isBusy,
                visualTransformation =
                    if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector =
                                if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (passwordVisible) "Hide password" else "Show password",
                        )
                    }
                },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = false,
                    ),
                keyboardActions =
                    KeyboardActions(
                        onDone = {
                            focusManager.clearFocus()
                            if (canSubmit) onSubmit()
                        },
                    ),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentType = ContentType.Password },
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(modifier = Modifier.height(2.dp))
            Button(
                onClick = {
                    focusManager.clearFocus()
                    onSubmit()
                },
                enabled = canSubmit,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = CircleShape,
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = colors.onPrimary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = statusLabel ?: "Signing in...",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Sign In to Steam",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                    )
                }
            }
            if (isBusy) {
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                    shape = CircleShape,
                ) {
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
private fun DeviceConfirmationPanel(
    canUseCode: Boolean,
    statusHint: String,
    onOpenSteamApp: () -> Unit,
    onCheckNow: () -> Unit,
    onUseCode: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    ExpressiveSurfaceCard(
        shape = RoundedCornerShape(24.dp),
        borderColor = colors.outlineVariant.copy(alpha = 0.7f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 3-step sign-in progress indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AuthStepBadge(label = "Signed In", completed = true, active = false)
                HorizontalDivider(modifier = Modifier.weight(1f), color = semantic.success)
                AuthStepBadge(label = "Approve", completed = false, active = true)
                HorizontalDivider(modifier = Modifier.weight(1f), color = colors.outlineVariant)
                AuthStepBadge(label = "Done", completed = false, active = false)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = colors.primary,
                    strokeWidth = 2.4.dp,
                )
                Text(
                    text = "Approve in Steam Mobile",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
            }

            Text(
                text = statusHint,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )

            Button(
                onClick = onOpenSteamApp,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = CircleShape,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Open Steam Mobile App")
            }

            FilledTonalButton(
                onClick = onCheckNow,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = CircleShape,
            ) {
                Text("I Approved It — Check Now")
            }

            if (canUseCode) {
                OutlinedButton(
                    onClick = onUseCode,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = CircleShape,
                ) {
                    Text("Enter 5-Character Guard Code Instead")
                }
            }

            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
                Text("Cancel")
            }
        }
    }
}

@Composable
private fun AuthStepBadge(
    label: String,
    completed: Boolean,
    active: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            completed -> semantic.success
                            active -> colors.primary
                            else -> colors.surfaceContainerHigh
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            if (completed) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp),
                )
            } else {
                Box(
                    modifier =
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (active) colors.onPrimary else colors.onSurfaceVariant),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (completed || active) colors.onSurface else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun GuardCodePanel(
    isEmailCode: Boolean,
    previousIncorrect: Boolean,
    code: String,
    onCodeChange: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = DepotTheme.colors
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    val normalized = code.filter { it.isLetterOrDigit() }.uppercase().take(5)

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    ExpressiveSurfaceCard(
        shape = RoundedCornerShape(24.dp),
        borderColor = colors.outlineVariant.copy(alpha = 0.7f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = if (isEmailCode) "Email Steam Guard Code" else "Steam Guard 2FA Code",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                Row(
                    modifier =
                        Modifier
                            .clip(CircleShape)
                            .background(colors.primaryContainer)
                            .clickable {
                                val pasted = readClipboardGuardCode(context)
                                if (pasted != null) {
                                    onCodeChange(pasted)
                                    if (pasted.length == 5) {
                                        onSubmit(pasted)
                                    }
                                }
                            }.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = "Paste Guard Code",
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "Paste",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
                        color = colors.onPrimaryContainer,
                    )
                }
            }

            if (previousIncorrect) {
                Text(
                    text = "That code was rejected by Steam. Enter the latest 5-character code.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.danger,
                )
            } else {
                Text(
                    text =
                        if (isEmailCode) {
                            "Check your email inbox for the 5-character Steam Guard code."
                        } else {
                            "Enter the 5-character code from your Steam Guard authenticator."
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            // 5-slot OTP input box backed by a single BasicTextField for seamless typing & paste
            BasicTextField(
                value = normalized,
                onValueChange = { raw ->
                    val cleaned = raw.filter { it.isLetterOrDigit() }.uppercase().take(5)
                    onCodeChange(cleaned)
                    if (cleaned.length == 5 && normalized.length < 5) {
                        onSubmit(cleaned)
                    }
                },
                singleLine = true,
                cursorBrush = SolidColor(Color.Transparent),
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                keyboardActions =
                    KeyboardActions(
                        onDone = { if (normalized.length == 5) onSubmit(normalized) },
                    ),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                decorationBox = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (index in 0 until 5) {
                            val ch = normalized.getOrNull(index)
                            val isFocusedSlot = index == normalized.length.coerceAtMost(4)
                            Box(
                                modifier =
                                    Modifier
                                        .weight(1f)
                                        .height(56.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(colors.surfaceContainer)
                                        .border(
                                            width = if (isFocusedSlot) 2.dp else 1.dp,
                                            color = if (isFocusedSlot) colors.primary else colors.outlineVariant,
                                            shape = RoundedCornerShape(14.dp),
                                        ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = ch?.toString() ?: "",
                                    style =
                                        MaterialTheme.typography.headlineMedium.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                    color = colors.onSurface,
                                )
                            }
                        }
                    }
                },
            )

            Button(
                onClick = { onSubmit(normalized) },
                enabled = normalized.length == 5,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = CircleShape,
            ) {
                Text("Verify Code")
            }
            TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End)) {
                Text("Cancel")
            }
        }
    }
}

private fun launchSteamMobileApp(
    context: Context,
    challengeUrl: String?,
): Boolean {
    if (!challengeUrl.isNullOrBlank()) {
        val targeted =
            Intent(Intent.ACTION_VIEW, Uri.parse(challengeUrl)).apply {
                setPackage(STEAM_MOBILE_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        if (runCatching { context.startActivity(targeted) }.isSuccess) {
            return true
        }
        val generic =
            Intent(Intent.ACTION_VIEW, Uri.parse(challengeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        if (runCatching { context.startActivity(generic) }.isSuccess) {
            return true
        }
    }
    val launchIntent = context.packageManager.getLaunchIntentForPackage(STEAM_MOBILE_PACKAGE) ?: return false
    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(launchIntent) }.isSuccess
}

private fun copyToClipboard(
    context: Context,
    label: String,
    text: String,
) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun readClipboardGuardCode(context: Context): String? {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
    val raw =
        cm.primaryClip
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString() ?: return null
    val cleaned = raw.trim().filter { it.isLetterOrDigit() }.uppercase()
    return cleaned.take(5).takeIf { it.isNotEmpty() }
}

@Preview(showBackground = true)
@Composable
fun SignInScreenPreview() {
    SteamDepotTheme(darkTheme = false) {
        SignInScreen(
            authState = AuthState.WaitingForQrScan("https://s.team/q/1/123456"),
            onPrewarmConnection = {},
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
