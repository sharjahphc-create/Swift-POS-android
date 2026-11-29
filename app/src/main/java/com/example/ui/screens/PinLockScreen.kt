package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.LockClock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.StaffEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.StaffRole
import com.example.data.model.SyncStatusUi
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NavyPrimary
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.LoginLockoutState
import com.example.util.PinSecurity
import com.example.viewmodel.LoginAttemptResult
import kotlinx.coroutines.delay

@Composable
fun PinLockScreen(
    settings: StoreSettingsEntity,
    strings: AppStrings,
    syncStatus: SyncStatusUi,
    isDriveConnecting: Boolean,
    staffList: List<StaffEntity>,
    lockoutState: LoginLockoutState,
    pendingPinChangeStaff: StaffEntity?,
    onLoginStaffPin: (String, String, (LoginAttemptResult) -> Unit) -> Unit,
    onRefreshLockout: () -> Unit,
    onCompleteForcedPinChange: (String, String, String, (Result<Unit>) -> Unit) -> Unit,
    onCancelForcedPinChange: () -> Unit,
    onChangeLanguage: (String) -> Unit,
    onToggleTheme: () -> Unit,
    onConnectGoogleDrive: () -> Unit
) {
    var selectedStaffId by remember { mutableStateOf<String?>(null) }
    var pinInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var langMenuExpanded by remember { mutableStateOf(false) }

    val selectedStaff = remember(staffList, selectedStaffId) {
        staffList.firstOrNull { it.id == selectedStaffId }
    }

    // Clear selection if staff member was removed via sync
    LaunchedEffect(staffList, selectedStaffId) {
        if (selectedStaffId != null && staffList.none { it.id == selectedStaffId }) {
            selectedStaffId = null
            pinInput = ""
        }
    }

    // Tick lockout timer every second while locked
    LaunchedEffect(lockoutState.isLocked, lockoutState.lockoutUntilMs) {
        while (lockoutState.isLocked) {
            delay(500L)
            onRefreshLockout()
        }
    }

    fun submitPin(pin: String) {
        val staff = selectedStaff ?: return
        if (lockoutState.isLocked) return
        onLoginStaffPin(staff.id, pin) { result ->
            when (result) {
                is LoginAttemptResult.Success -> {
                    errorMsg = null
                    pinInput = ""
                }
                is LoginAttemptResult.MustChangeDefaultPin -> {
                    errorMsg = null
                    pinInput = ""
                }
                is LoginAttemptResult.InvalidPin -> {
                    errorMsg = strings.invalidPin
                    pinInput = ""
                }
                is LoginAttemptResult.LockedOut -> {
                    errorMsg = "${strings.loginLockedPrefix} ${result.remainingSeconds}s"
                    pinInput = ""
                }
            }
        }
    }

    fun appendDigit(digit: String) {
        if (lockoutState.isLocked) return
        if (pinInput.length < 6) {
            errorMsg = null
            pinInput += digit
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        NavyPrimary,
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            val isWideLandscape = maxWidth >= 680.dp
            val isCompactHeight = maxHeight < 680.dp
            val keyHeight = if (isCompactHeight) 48.dp else 56.dp
            val keypadRowSpacing = if (isCompactHeight) 8.dp else 10.dp

            val topUtilityBar: @Composable (Modifier) -> Unit = { barModifier ->
                Row(
                    modifier = barModifier,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SyncStatusPill(
                        syncStatus = syncStatus,
                        strings = strings,
                        onClick = {
                            if (syncStatus.ownerEmail == null && !isDriveConnecting) {
                                onConnectGoogleDrive()
                            }
                        }
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .clickable { langMenuExpanded = true }
                                    .testTag("lock_language_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Language,
                                        contentDescription = "Language",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = settings.languageCode.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = langMenuExpanded,
                                onDismissRequest = { langMenuExpanded = false }
                            ) {
                                SupportedLocales.languages.forEach { lang ->
                                    DropdownMenuItem(
                                        text = { Text("${lang.nativeName} (${lang.englishName})") },
                                        onClick = {
                                            langMenuExpanded = false
                                            onChangeLanguage(lang.code)
                                        }
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = onToggleTheme,
                            modifier = Modifier.testTag("lock_theme_toggle")
                        ) {
                            Icon(
                                imageVector = if (settings.darkThemeMode == "DARK") Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = "Toggle theme",
                                tint = Color.White
                            )
                        }
                    }
                }
            }

            val driveSyncCard: @Composable (Modifier) -> Unit = { cardModifier ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = cardModifier
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.signInGoogleOwner,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = syncStatus.ownerEmail ?: "Free Google Drive backup & auto-sync on every register or purchase",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        if (syncStatus.ownerEmail != null) {
                            Icon(
                                imageVector = Icons.Default.CloudDone,
                                contentDescription = "Google Drive Linked",
                                tint = SuccessGreen,
                                modifier = Modifier.size(24.dp)
                            )
                        } else {
                            OutlinedButton(
                                onClick = onConnectGoogleDrive,
                                enabled = !isDriveConnecting,
                                modifier = Modifier.testTag("lock_google_signin_button")
                            ) {
                                if (isDriveConnecting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text("Connect Drive", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            val loginCard: @Composable (Modifier) -> Unit = { cardModifier ->
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    modifier = cardModifier
                ) {
                    val cardContentModifier = if (isWideLandscape) {
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    } else {
                        Modifier.fillMaxWidth()
                    }
                    Column(
                        modifier = cardContentModifier.padding(
                            horizontal = if (isCompactHeight) 16.dp else 20.dp,
                            vertical = if (isCompactHeight) 14.dp else 20.dp
                        ),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (lockoutState.isLocked) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = DangerRed.copy(alpha = 0.12f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, DangerRed.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                    .testTag("login_lockout_banner")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.LockClock,
                                        contentDescription = null,
                                        tint = DangerRed,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "${strings.loginLockedPrefix} ${lockoutState.remainingSeconds}s",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = DangerRed,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }

                        if (selectedStaff == null) {
                            // STEP 1: Pick Staff Member First
                            Text(
                                text = strings.selectStaffTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(10.dp))

                            if (staffList.isEmpty()) {
                                CircularProgressIndicator(modifier = Modifier.size(28.dp))
                            } else {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    staffList.forEach { staff ->
                                        val isAdmin = staff.staffRole == StaffRole.ADMIN
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .border(
                                                    1.dp,
                                                    MaterialTheme.colorScheme.outlineVariant,
                                                    RoundedCornerShape(14.dp)
                                                )
                                                .clickable(enabled = !lockoutState.isLocked) {
                                                    selectedStaffId = staff.id
                                                    pinInput = ""
                                                    errorMsg = null
                                                }
                                                .alpha(if (lockoutState.isLocked) 0.5f else 1f)
                                                .testTag("login_staff_${staff.id}")
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isAdmin) Icons.Default.AdminPanelSettings else Icons.Default.Person,
                                                        contentDescription = null,
                                                        tint = if (isAdmin) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.size(22.dp)
                                                    )
                                                    Text(
                                                        text = staff.name,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = if (isAdmin) {
                                                        MaterialTheme.colorScheme.primaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.secondaryContainer
                                                    }
                                                ) {
                                                    Text(
                                                        text = staff.role,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (isAdmin) {
                                                            MaterialTheme.colorScheme.onPrimaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.onSecondaryContainer
                                                        },
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // STEP 2: Enter PIN for Selected Staff
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = if (selectedStaff.staffRole == StaffRole.ADMIN) {
                                                Icons.Default.AdminPanelSettings
                                            } else {
                                                Icons.Default.Person
                                            },
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column {
                                            Text(
                                                text = selectedStaff.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = selectedStaff.role,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            selectedStaffId = null
                                            pinInput = ""
                                            errorMsg = null
                                        },
                                        modifier = Modifier.testTag("login_change_staff_button")
                                    ) {
                                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(strings.changeStaffButton, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }

                            Spacer(Modifier.height(if (isCompactHeight) 8.dp else 12.dp))

                            Text(
                                text = strings.pinSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Spacer(Modifier.height(if (isCompactHeight) 8.dp else 12.dp))

                            // PIN Dots
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.testTag("pin_dots_row")
                            ) {
                                val dotCount = maxOf(4, pinInput.length)
                                for (i in 0 until dotCount) {
                                    val filled = i < pinInput.length
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (filled) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.surfaceVariant
                                            )
                                            .border(
                                                width = 1.5.dp,
                                                color = if (errorMsg != null) DangerRed
                                                else if (filled) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.outline,
                                                shape = CircleShape
                                            )
                                    )
                                }
                            }

                            if (errorMsg != null) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = errorMsg!!,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = DangerRed,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("pin_error_text")
                                )
                            }
                            if (!lockoutState.isLocked && lockoutState.failedAttempts > 0) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "${strings.attemptsRemainingPrefix}: ${lockoutState.attemptsRemainingBeforeLockout}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = WarningAmber,
                                    modifier = Modifier.testTag("pin_attempts_remaining_text")
                                )
                            }

                            Spacer(Modifier.height(if (isCompactHeight) 10.dp else 14.dp))

                            // Numeric Keypad
                            val keypadEnabled = !lockoutState.isLocked
                            val rows = listOf(
                                listOf("1", "2", "3"),
                                listOf("4", "5", "6"),
                                listOf("7", "8", "9")
                            )
                            rows.forEach { rowDigits ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                                ) {
                                    rowDigits.forEach { d ->
                                        PinDigitKey(
                                            label = d,
                                            enabled = keypadEnabled,
                                            keyHeight = keyHeight,
                                            onClick = { appendDigit(d) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("pin_key_$d")
                                        )
                                    }
                                }
                                Spacer(Modifier.height(keypadRowSpacing))
                            }

                            // Bottom Keypad Row: Clear, 0, Backspace
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(keyHeight)
                                        .alpha(if (keypadEnabled) 1f else 0.45f)
                                        .clickable(enabled = keypadEnabled) {
                                            pinInput = ""
                                            errorMsg = null
                                        }
                                        .testTag("pin_key_clear")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = strings.clear,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                PinDigitKey(
                                    label = "0",
                                    enabled = keypadEnabled,
                                    keyHeight = keyHeight,
                                    onClick = { appendDigit("0") },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("pin_key_0")
                                )

                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(keyHeight)
                                        .alpha(if (keypadEnabled) 1f else 0.45f)
                                        .clickable(enabled = keypadEnabled) {
                                            if (pinInput.isNotEmpty()) pinInput = pinInput.dropLast(1)
                                        }
                                        .testTag("pin_key_backspace")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Backspace,
                                            contentDescription = "Backspace",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(if (isCompactHeight) 10.dp else 14.dp))

                            Button(
                                onClick = { submitPin(pinInput) },
                                enabled = keypadEnabled && pinInput.length >= 4,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(if (isCompactHeight) 48.dp else 50.dp)
                                    .testTag("pin_unlock_button"),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SuccessGreen,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(strings.unlockRegister, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            if (isWideLandscape) {
                // Wide / Tablet Landscape: two-pane layout so keypad & Unlock Register button fit cleanly above the fold
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    topUtilityBar(
                        Modifier
                            .widthIn(max = 960.dp)
                            .fillMaxWidth()
                    )

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .widthIn(max = 960.dp)
                            .fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Left Pane: Store Branding + Google Drive Sync
                        Column(
                            modifier = Modifier
                                .weight(0.44f)
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = NavyPrimary.copy(alpha = 0.94f),
                                shadowElevation = 6.dp,
                                modifier = Modifier
                                    .widthIn(max = 380.dp)
                                    .fillMaxWidth()
                                    .border(1.dp, SuccessGreen.copy(alpha = 0.35f), RoundedCornerShape(24.dp))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp, vertical = 20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = NavyPrimary,
                                        shadowElevation = 6.dp,
                                        modifier = Modifier
                                            .size(68.dp)
                                            .border(2.dp, SuccessGreen.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                                    ) {
                                        Image(
                                            painter = painterResource(id = R.drawable.swiftpos_app_icon_1795504030811),
                                            contentDescription = "SwiftPOS Logo",
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }

                                    Spacer(Modifier.height(12.dp))

                                    Text(
                                        text = settings.storeName,
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = strings.pinTitle,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White.copy(alpha = 0.82f),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }

                            Spacer(Modifier.height(14.dp))

                            driveSyncCard(
                                Modifier
                                    .widthIn(max = 380.dp)
                                    .fillMaxWidth()
                            )
                        }

                        // Right Pane: Staff Selector / PIN Keypad + Unlock Register
                        Box(
                            modifier = Modifier
                                .weight(0.56f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            loginCard(
                                Modifier
                                    .widthIn(max = 440.dp)
                                    .fillMaxWidth()
                            )
                        }
                    }
                }
            } else {
                // Portrait / Compact Screen: single column with proper widthIn ordering & compact spacing
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    topUtilityBar(
                        Modifier
                            .widthIn(max = 520.dp)
                            .fillMaxWidth()
                    )

                    Spacer(Modifier.height(if (isCompactHeight) 6.dp else 14.dp))

                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = NavyPrimary,
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .size(if (isCompactHeight) 56.dp else 72.dp)
                            .border(2.dp, SuccessGreen.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.swiftpos_app_icon_1795504030811),
                            contentDescription = "SwiftPOS Logo",
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Spacer(Modifier.height(if (isCompactHeight) 6.dp else 10.dp))

                    Text(
                        text = settings.storeName,
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = strings.pinTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f)
                    )

                    Spacer(Modifier.height(if (isCompactHeight) 10.dp else 18.dp))

                    loginCard(
                        Modifier
                            .widthIn(max = 400.dp)
                            .fillMaxWidth()
                    )

                    Spacer(Modifier.height(14.dp))

                    driveSyncCard(
                        Modifier
                            .widthIn(max = 400.dp)
                            .fillMaxWidth()
                    )
                }
            }
        }
    }

    // Forced Default PIN Replacement Dialog
    if (pendingPinChangeStaff != null) {
        ForceChangeDefaultPinDialog(
            staff = pendingPinChangeStaff,
            strings = strings,
            onDismiss = onCancelForcedPinChange,
            onSubmit = { newPin, confirmPin, onError ->
                onCompleteForcedPinChange(pendingPinChangeStaff.id, newPin, confirmPin) { res ->
                    res.onFailure { err ->
                        onError(err.message ?: strings.defaultPinNotAllowed)
                    }
                }
            }
        )
    }
}

@Composable
private fun ForceChangeDefaultPinDialog(
    staff: StaffEntity,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onSubmit: (newPin: String, confirmPin: String, onError: (String) -> Unit) -> Unit
) {
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var dialogError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "${strings.forcePinChangeTitle}: ${staff.name}",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = strings.forcePinChangeMessage,
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = {
                        newPin = it.filter(Char::isDigit).take(6)
                        dialogError = null
                    },
                    label = { Text(strings.newPinLabel) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("force_new_pin_input")
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = {
                        confirmPin = it.filter(Char::isDigit).take(6)
                        dialogError = null
                    },
                    label = { Text(strings.confirmNewPinLabel) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("force_confirm_pin_input")
                )
                if (dialogError != null) {
                    Text(
                        text = dialogError!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = DangerRed,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("force_pin_error_text")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        !PinSecurity.isValidPinFormat(newPin) -> {
                            dialogError = "PIN must be 4–6 digits"
                        }
                        PinSecurity.isDefaultPin(newPin) -> {
                            dialogError = strings.defaultPinNotAllowed
                        }
                        newPin != confirmPin -> {
                            dialogError = "PIN and confirmation do not match"
                        }
                        else -> {
                            onSubmit(newPin, confirmPin) { err -> dialogError = err }
                        }
                    }
                },
                modifier = Modifier.testTag("force_save_pin_button")
            ) {
                Text(strings.saveNewPinButton, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.clear)
            }
        }
    )
}

@Composable
private fun PinDigitKey(
    label: String,
    enabled: Boolean = true,
    keyHeight: Dp = 56.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = modifier
            .height(keyHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
