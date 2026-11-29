package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LockClock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.local.StaffEntity
import com.example.i18n.AppStrings
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.WarningAmber
import com.example.util.LoginLockoutState
import com.example.util.ManagerApprovalAttemptResult
import com.example.util.PendingManagerApproval
import kotlinx.coroutines.delay

@Composable
fun ManagerApprovalDialog(
    pending: PendingManagerApproval,
    adminStaffList: List<StaffEntity>,
    lockoutState: LoginLockoutState,
    strings: AppStrings,
    onRefreshLockout: () -> Unit,
    onSubmitPin: (pin: String, preferredAdminId: String?, onResult: (ManagerApprovalAttemptResult) -> Unit) -> Unit,
    onCancel: () -> Unit
) {
    var enteredPin by remember(pending) { mutableStateOf("") }
    var selectedAdminId by remember(pending) { mutableStateOf<String?>(null) }
    var errorMessage by remember(pending) { mutableStateOf<String?>(null) }
    var isSubmitting by remember(pending) { mutableStateOf(false) }

    // Clear selected admin if removed via background sync
    LaunchedEffect(adminStaffList, selectedAdminId) {
        if (selectedAdminId != null && adminStaffList.none { it.id == selectedAdminId }) {
            selectedAdminId = null
        }
    }

    // Keep shared login/approval lockout countdown ticking live reliably
    LaunchedEffect(lockoutState.isLocked, lockoutState.lockoutUntilMs) {
        while (lockoutState.isLocked) {
            delay(500L)
            onRefreshLockout()
        }
    }

    val isLocked = lockoutState.isLocked

    fun submitCurrentPin() {
        if (isLocked || isSubmitting || enteredPin.length < 4) return
        val candidate = enteredPin
        isSubmitting = true
        onSubmitPin(candidate, selectedAdminId) { result ->
            isSubmitting = false
            when (result) {
                is ManagerApprovalAttemptResult.Approved -> {
                    enteredPin = ""
                    errorMessage = null
                }
                is ManagerApprovalAttemptResult.Denied -> {
                    enteredPin = ""
                    val remaining = result.lockoutState.attemptsRemainingBeforeLockout
                    errorMessage = if (remaining > 0) {
                        "${strings.invalidAdminPinError} (${strings.attemptsRemainingPrefix} $remaining)"
                    } else {
                        strings.invalidAdminPinError
                    }
                }
                is ManagerApprovalAttemptResult.LockedOut -> {
                    enteredPin = ""
                    errorMessage = "${strings.loginLockedPrefix} ${result.remainingSeconds}s"
                }
            }
        }
    }

    val headerAndSummarySection: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = WarningAmber.copy(alpha = 0.16f)
                ) {
                    Icon(
                        imageVector = Icons.Default.AdminPanelSettings,
                        contentDescription = null,
                        tint = WarningAmber,
                        modifier = Modifier
                            .padding(10.dp)
                            .size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.managerApprovalPromptTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = strings.managerApprovalPromptSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Action summary box
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = pending.summary,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (pending.details.isNotBlank()) {
                        Text(
                            text = pending.details,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "${strings.requestedByLabel}: ${pending.requesterName}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            // Optional specific admin selector when multiple admins exist
            if (adminStaffList.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = selectedAdminId == null,
                        onClick = { selectedAdminId = null },
                        label = { Text("Any Admin", style = MaterialTheme.typography.labelSmall) }
                    )
                    adminStaffList.forEach { admin ->
                        FilterChip(
                            selected = selectedAdminId == admin.id,
                            onClick = { selectedAdminId = admin.id },
                            label = { Text(admin.name, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }

            // Lockout banner (shared with Login screen)
            if (isLocked) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DangerRed.copy(alpha = 0.14f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manager_approval_lockout_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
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
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = DangerRed
                        )
                    }
                }
            }
        }
    }

    val pinIndicatorSection: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = strings.enterAdminPinLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 2.dp)
            ) {
                val slotCount = maxOf(4, enteredPin.length.coerceAtMost(6))
                repeat(slotCount) { idx ->
                    val filled = idx < enteredPin.length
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
                                color = if (errorMessage != null && !isLocked) DangerRed
                                else if (filled) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                shape = CircleShape
                            )
                    )
                }
            }

            if (errorMessage != null && !isLocked) {
                Text(
                    text = errorMessage!!,
                    style = MaterialTheme.typography.labelMedium,
                    color = DangerRed,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("manager_approval_error_text")
                )
            }
        }
    }

    val keypadAndActionsSection: @Composable (Dp) -> Unit = { keyHeight ->
        val inputEnabled = !isLocked && !isSubmitting
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Numeric keypad (0-9 + Clear + Backspace) with >= 48dp targets
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("C", "0", "DEL")
            )
            rows.forEach { rowKeys ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    rowKeys.forEach { key ->
                        when (key) {
                            "C" -> OutlinedButton(
                                onClick = {
                                    enteredPin = ""
                                    errorMessage = null
                                },
                                enabled = inputEnabled && enteredPin.isNotEmpty(),
                                contentPadding = PaddingValues(0.dp),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(keyHeight)
                                    .testTag("manager_approval_key_clear")
                            ) {
                                Text(
                                    text = "C",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            "DEL" -> OutlinedButton(
                                onClick = {
                                    if (enteredPin.isNotEmpty()) {
                                        enteredPin = enteredPin.dropLast(1)
                                    }
                                    errorMessage = null
                                },
                                enabled = inputEnabled && enteredPin.isNotEmpty(),
                                contentPadding = PaddingValues(0.dp),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(keyHeight)
                                    .testTag("manager_approval_key_backspace")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Backspace,
                                    contentDescription = "Backspace",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            else -> OutlinedButton(
                                onClick = {
                                    if (enteredPin.length < 6) {
                                        enteredPin += key
                                        errorMessage = null
                                    }
                                },
                                enabled = inputEnabled && enteredPin.length < 6,
                                contentPadding = PaddingValues(0.dp),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(keyHeight)
                                    .testTag("manager_approval_key_$key")
                            ) {
                                Text(
                                    text = key,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            // Action buttons
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onCancel,
                    enabled = !isSubmitting,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("manager_approval_cancel_button")
                ) {
                    Text("Cancel")
                }
                Button(
                    onClick = { submitCurrentPin() },
                    enabled = inputEnabled && enteredPin.length >= 4,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .weight(1.3f)
                        .height(48.dp)
                        .testTag("manager_approval_approve_button")
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(strings.approveButton, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isSubmitting) onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { if (!isSubmitting) onCancel() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            val isWideLandscape = maxWidth >= 600.dp
            val keyHeight = if (maxHeight < 640.dp) 48.dp else 50.dp

            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .widthIn(max = if (isWideLandscape) 720.dp else 420.dp)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .testTag("manager_approval_dialog")
            ) {
                if (isWideLandscape) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(0.47f),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            headerAndSummarySection()
                            pinIndicatorSection()
                        }
                        Box(modifier = Modifier.weight(0.53f)) {
                            keypadAndActionsSection(keyHeight)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        headerAndSummarySection()
                        pinIndicatorSection()
                        keypadAndActionsSection(keyHeight)
                    }
                }
            }
        }
    }
}
