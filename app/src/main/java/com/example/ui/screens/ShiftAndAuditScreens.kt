package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.local.AuditLogEntity
import com.example.data.local.CashMovementEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.AuditActionType
import com.example.data.model.CashMovementType
import com.example.data.model.PosCalculations
import com.example.data.model.ShiftStatus
import com.example.data.model.StaffRole
import com.example.data.model.ZReportSummary
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.CreditPurple
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.EscPosPrinter
import com.example.util.ExportHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ShiftStatusPill(
    activeShift: ShiftEntity?,
    strings: AppStrings,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isOpen = activeShift != null
    val dotColor = if (isOpen) SuccessGreen else WarningAmber
    val bgColor = if (isOpen) SuccessGreen.copy(alpha = 0.14f) else WarningAmber.copy(alpha = 0.16f)
    val label = if (isOpen) strings.shiftOpen else strings.openShift

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = bgColor,
        modifier = modifier
            .heightIn(min = 36.dp)
            .testTag("header_shift_button")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = dotColor,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShiftDrawerScreen(
    staffRole: StaffRole,
    shifts: List<ShiftEntity>,
    activeShift: ShiftEntity?,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    buildZReport: (ShiftEntity) -> ZReportSummary,
    onBack: () -> Unit,
    onOpenShift: (openingCash: Double, notes: String?) -> Unit,
    onCloseShift: (countedCash: Double, notes: String?, onClosed: (ZReportSummary) -> Unit) -> Unit,
    onViewZReport: (ZReportSummary) -> Unit,
    onOpenAuditLog: () -> Unit,
    cashMovements: List<CashMovementEntity> = emptyList(),
    onRecordCashMovement: (CashMovementType, Double, String) -> Unit = { _, _, _ -> }
) {
    BackHandler { onBack() }

    val currency = settings.currencyCode
    val dtFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }

    var openingCashInput by remember { mutableStateOf("") }
    var openingNotes by remember { mutableStateOf("") }
    var countedCashInput by remember(activeShift?.id) { mutableStateOf("") }
    var closingNotes by remember(activeShift?.id) { mutableStateOf("") }
    var cashMovementDialogType by remember(activeShift?.id) { mutableStateOf<CashMovementType?>(null) }

    val liveSummary = remember(activeShift, shifts, cashMovements) {
        activeShift?.let { buildZReport(it) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Screen Header
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("shift_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column {
                        Text(
                            text = strings.shiftAndDrawer,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (activeShift != null) "${strings.shiftOpen} • ${activeShift.openedBy}" else strings.shiftClosed,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (activeShift != null) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (staffRole == StaffRole.ADMIN) {
                    OutlinedButton(
                        onClick = onOpenAuditLog,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("shift_open_audit_log_button")
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.auditLog, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val isTabletWide = maxWidth >= 840.dp

            val drawerControlCard: @Composable () -> Unit = {
                if (activeShift == null || liveSummary == null) {
                    // OPEN SHIFT CARD
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = SuccessGreen.copy(alpha = 0.14f),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.PointOfSale, contentDescription = null, tint = SuccessGreen)
                                    }
                                }
                                Column {
                                    Text(
                                        text = strings.openShift,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Count your starting cash float before ringing up sales.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = openingCashInput,
                                onValueChange = { openingCashInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
                                label = { Text("${strings.startingCash} ($currency)") },
                                placeholder = { Text("0.00") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("opening_cash_input")
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(0.0, 500.0, 1000.0, 2000.0).forEach { preset ->
                                    FilterChip(
                                        selected = openingCashInput.toDoubleOrNull() == preset,
                                        onClick = { openingCashInput = preset.toInt().toString() },
                                        label = {
                                            Text(
                                                SupportedLocales.formatMoney(preset, currency),
                                                fontFamily = JetBrainsMonoFontFamily,
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = openingNotes,
                                onValueChange = { openingNotes = it },
                                label = { Text("Notes (Optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Button(
                                onClick = {
                                    val amt = openingCashInput.toDoubleOrNull() ?: 0.0
                                    onOpenShift(amt, openingNotes.takeIf { it.isNotBlank() })
                                    openingCashInput = ""
                                    openingNotes = ""
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = Color.White),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("open_shift_confirm_button")
                            ) {
                                Text(
                                    text = strings.openShift,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                } else {
                    // ACTIVE SHIFT + CLOSE DRAWER CARD
                    val parsedCounted = countedCashInput.toDoubleOrNull()
                    val previewVariance = parsedCounted?.let { PosCalculations.round2(it - liveSummary.expectedCash) }

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${strings.shiftOpen} — ${activeShift.openedBy}",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Started ${dtFmt.format(Date(activeShift.openedAtMs))} • ${liveSummary.salesCount} sales",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onViewZReport(liveSummary) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier.testTag("preview_live_zreport_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(strings.zReport, style = MaterialTheme.typography.labelSmall)
                                }
                            }

                            // Expected Cash Hero Card
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = strings.expectedCash,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = SupportedLocales.formatMoney(liveSummary.expectedCash, currency),
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Text(
                                        text = "Start ${SupportedLocales.formatMoney(liveSummary.openingCash, currency)} + Cash ${SupportedLocales.formatMoney(liveSummary.cashSalesCollected, currency)} + Utang ${SupportedLocales.formatMoney(liveSummary.utangCashCollected, currency)} + In ${SupportedLocales.formatMoney(liveSummary.cashInTotal, currency)} - Out ${SupportedLocales.formatMoney(liveSummary.cashOutTotal, currency)} - Refunds ${SupportedLocales.formatMoney(liveSummary.cashRefunds, currency)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            // Cash In / Cash Out Actions
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Button(
                                    onClick = { cashMovementDialogType = CashMovementType.CASH_IN },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SuccessGreen,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("shift_cash_in_button")
                                ) {
                                    Icon(
                                        Icons.Default.ArrowDownward,
                                        contentDescription = strings.cashInLabel,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = strings.cashInLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Button(
                                    onClick = { cashMovementDialogType = CashMovementType.CASH_OUT },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = DangerRed,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("shift_cash_out_button")
                                ) {
                                    Icon(
                                        Icons.Default.ArrowUpward,
                                        contentDescription = strings.cashOutLabel,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = strings.cashOutLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            // Payment Summary Row
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                MiniMetricChip(
                                    label = strings.netRevenue,
                                    value = SupportedLocales.formatMoney(liveSummary.netSales, currency),
                                    accent = SuccessGreen,
                                    modifier = Modifier.weight(1f)
                                )
                                MiniMetricChip(
                                    label = strings.card,
                                    value = SupportedLocales.formatMoney(liveSummary.cardSalesCollected + liveSummary.utangCardCollected, currency),
                                    accent = InfoBlue,
                                    modifier = Modifier.weight(1f)
                                )
                                MiniMetricChip(
                                    label = strings.creditUtang,
                                    value = SupportedLocales.formatMoney(liveSummary.creditSalesIssued, currency),
                                    accent = CreditPurple,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (liveSummary.qrSalesCollected > 0.005) {
                                MiniMetricChip(
                                    label = strings.qrSales,
                                    value = SupportedLocales.formatMoney(liveSummary.qrSalesCollected, currency),
                                    accent = Color(0xFF0D9488),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            // Active Shift Cash Movements List
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${strings.cashMovementsTitle} (${liveSummary.cashMovements.size})",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = "+${SupportedLocales.formatMoney(liveSummary.cashInTotal, currency)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = SuccessGreen
                                            )
                                            Text(
                                                text = "-${SupportedLocales.formatMoney(liveSummary.cashOutTotal, currency)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = DangerRed
                                            )
                                        }
                                    }
                                    if (liveSummary.cashMovements.isEmpty()) {
                                        Text(
                                            text = strings.noCashMovementsMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    } else {
                                        liveSummary.cashMovements.sortedByDescending { it.timestampMs }.forEach { mv ->
                                            CashMovementRowItem(
                                                movement = mv,
                                                currency = currency,
                                                strings = strings,
                                                timeFmt = timeFmt
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider()

                            // Close Shift Cash Count Input
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = strings.closeShift,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                TextButton(
                                    onClick = {
                                        countedCashInput = String.format(Locale.US, "%.2f", liveSummary.expectedCash)
                                    },
                                    modifier = Modifier.testTag("match_expected_cash_button")
                                ) {
                                    Text("Match Expected", style = MaterialTheme.typography.labelSmall)
                                }
                            }

                            OutlinedTextField(
                                value = countedCashInput,
                                onValueChange = { countedCashInput = it.filter { ch -> ch.isDigit() || ch == '.' } },
                                label = { Text("${strings.countedCash} ($currency)") },
                                placeholder = { Text(String.format(Locale.US, "%.2f", liveSummary.expectedCash)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("counted_cash_input")
                            )

                            if (previewVariance != null) {
                                val varColor = when {
                                    previewVariance > 0.005 -> InfoBlue
                                    previewVariance < -0.005 -> DangerRed
                                    else -> SuccessGreen
                                }
                                val varLabel = when {
                                    previewVariance > 0.005 -> "OVER (+${SupportedLocales.formatMoney(previewVariance, currency)})"
                                    previewVariance < -0.005 -> "SHORT (${SupportedLocales.formatMoney(previewVariance, currency)})"
                                    else -> "EXACT (${SupportedLocales.formatMoney(0.0, currency)})"
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = varColor.copy(alpha = 0.14f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(1.dp, varColor.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(strings.cashVariance, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = varColor)
                                        Text(
                                            text = varLabel,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = varColor
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = closingNotes,
                                onValueChange = { closingNotes = it },
                                label = { Text("Closing Notes (Optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Button(
                                onClick = {
                                    val counted = countedCashInput.toDoubleOrNull() ?: return@Button
                                    onCloseShift(counted, closingNotes.takeIf { it.isNotBlank() }) { closedSummary ->
                                        countedCashInput = ""
                                        closingNotes = ""
                                        onViewZReport(closedSummary)
                                    }
                                },
                                enabled = parsedCounted != null && parsedCounted >= 0.0,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("close_shift_confirm_button")
                            ) {
                                Text(
                                    text = "${strings.closeShift} • ${strings.zReport}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            if (isTabletWide) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.48f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                    ) {
                        drawerControlCard()
                    }
                    ShiftHistoryListPane(
                        shifts = shifts,
                        currency = currency,
                        strings = strings,
                        dtFmt = dtFmt,
                        onSelectShift = { onViewZReport(buildZReport(it)) },
                        modifier = Modifier
                            .weight(0.52f)
                            .fillMaxHeight()
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    item { drawerControlCard() }
                    item {
                        Text(
                            text = "${strings.shiftHistory} (${shifts.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    if (shifts.isEmpty()) {
                        item {
                            Text(
                                text = "No shifts recorded yet. Tap Open Shift above to start tracking your cash drawer.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(shifts, key = { it.id }) { sh ->
                            ShiftHistoryRowCard(
                                shift = sh,
                                currency = currency,
                                strings = strings,
                                dtFmt = dtFmt,
                                onClick = { onViewZReport(buildZReport(sh)) }
                            )
                        }
                    }
                }
            }
        }
    }

    cashMovementDialogType?.let { mvType ->
        CashMovementDialog(
            type = mvType,
            staffRole = staffRole,
            settings = settings,
            strings = strings,
            onDismiss = { cashMovementDialogType = null },
            onConfirm = { amount, reason ->
                cashMovementDialogType = null
                onRecordCashMovement(mvType, amount, reason)
            }
        )
    }
}

@Composable
private fun CashMovementRowItem(
    movement: CashMovementEntity,
    currency: String,
    strings: AppStrings,
    timeFmt: SimpleDateFormat
) {
    val isIn = movement.type == CashMovementType.CASH_IN.name
    val accent = if (isIn) SuccessGreen else DangerRed
    val sign = if (isIn) "+" else "-"
    val typeLabel = if (isIn) strings.cashInLabel else strings.cashOutLabel

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = accent.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = typeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = movement.reason,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            val meta = buildString {
                append(movement.staffName)
                if (!movement.approverName.isNullOrBlank()) {
                    append(" • ")
                    append(strings.approvedByLabel)
                    append(": ")
                    append(movement.approverName)
                }
                append(" • ")
                append(timeFmt.format(Date(movement.timestampMs)))
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "$sign${SupportedLocales.formatMoney(movement.amount, currency)}",
            style = MaterialTheme.typography.labelLarge,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            color = accent
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CashMovementDialog(
    type: CashMovementType,
    staffRole: StaffRole,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onConfirm: (amount: Double, reason: String) -> Unit
) {
    val isCashIn = type == CashMovementType.CASH_IN
    val accent = if (isCashIn) SuccessGreen else DangerRed
    val currency = settings.currencyCode

    var amountText by remember { mutableStateOf("") }
    var reasonText by remember { mutableStateOf("") }

    val parsedAmount = amountText.toDoubleOrNull()
    val needsAdminApproval = !isCashIn &&
        staffRole != StaffRole.ADMIN &&
        settings.requireApprovalCashOut &&
        (parsedAmount ?: 0.0) > settings.approvalCashOutLimit.coerceAtLeast(0.0) + 0.0001

    val quickReasons = remember(isCashIn) {
        if (isCashIn) {
            listOf("Change float", "Owner deposit", "Petty cash return")
        } else {
            listOf("Safe drop", "Petty cash", "Supplier COD", "Delivery fee")
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isCashIn) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                    contentDescription = null,
                    tint = accent
                )
                Text(
                    text = if (isCashIn) strings.cashInLabel else strings.cashOutLabel,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("${strings.cashMovementAmountLabel} ($currency)") },
                    placeholder = { Text("0.00") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cash_movement_amount_input")
                )

                OutlinedTextField(
                    value = reasonText,
                    onValueChange = { reasonText = it },
                    label = { Text(strings.cashMovementReasonLabel) },
                    placeholder = { Text(strings.cashMovementReasonHint) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cash_movement_reason_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    quickReasons.forEach { preset ->
                        FilterChip(
                            selected = reasonText.equals(preset, ignoreCase = true),
                            onClick = { reasonText = preset },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                if (needsAdminApproval) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = WarningAmber.copy(alpha = 0.16f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, WarningAmber.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                tint = WarningAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "${strings.cashOutLimitNotice} ${SupportedLocales.formatMoney(settings.approvalCashOutLimit, currency)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = WarningAmber
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = parsedAmount ?: return@Button
                    val rsn = reasonText.trim()
                    if (amt > 0.0 && rsn.isNotBlank()) {
                        onConfirm(amt, rsn)
                    }
                },
                enabled = (parsedAmount ?: 0.0) > 0.0 && reasonText.trim().isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("cash_movement_confirm_button")
            ) {
                Text(if (isCashIn) strings.recordCashInButton else strings.recordCashOutButton)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ShiftHistoryListPane(
    shifts: List<ShiftEntity>,
    currency: String,
    strings: AppStrings,
    dtFmt: SimpleDateFormat,
    onSelectShift: (ShiftEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 10.dp)
            ) {
                Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "${strings.shiftHistory} (${shifts.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            if (shifts.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "No shifts recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(shifts, key = { it.id }) { sh ->
                        ShiftHistoryRowCard(
                            shift = sh,
                            currency = currency,
                            strings = strings,
                            dtFmt = dtFmt,
                            onClick = { onSelectShift(sh) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShiftHistoryRowCard(
    shift: ShiftEntity,
    currency: String,
    strings: AppStrings,
    dtFmt: SimpleDateFormat,
    onClick: () -> Unit
) {
    val isOpen = shift.status == ShiftStatus.OPEN.name
    val statusColor = if (isOpen) SuccessGreen else MaterialTheme.colorScheme.primary
    val variance = shift.variance
    val varColor = when {
        variance == null -> MaterialTheme.colorScheme.onSurfaceVariant
        variance > 0.005 -> InfoBlue
        variance < -0.005 -> DangerRed
        else -> SuccessGreen
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("shift_card_${shift.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${shift.openedBy} • ${dtFmt.format(Date(shift.openedAtMs))}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val closedInfo = shift.closedAtMs?.let { "Closed ${dtFmt.format(Date(it))} by ${shift.closedBy ?: shift.openedBy}" }
                        ?: "Active shift — tap for live Z-Report"
                    Text(
                        text = closedInfo,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = if (isOpen) strings.shiftOpen else strings.shiftClosed,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Start: ${SupportedLocales.formatMoney(shift.openingCash, currency)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (variance != null) {
                    val sign = if (variance > 0.005) "+" else ""
                    Text(
                        text = "${strings.cashVariance}: $sign${SupportedLocales.formatMoney(variance, currency)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = varColor
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniMetricChip(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = accent.copy(alpha = 0.10f),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZReportDialog(
    summary: ZReportSummary,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currency = settings.currencyCode
    val dtFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
    fun money(v: Double) = SupportedLocales.formatMoney(v, currency)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .padding(vertical = 16.dp)
                .testTag("zreport_dialog")
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = strings.zReport,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${settings.storeName} • ${summary.status.name}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    ZReportLine("Shift ID", summary.shiftId.takeLast(12))
                    ZReportLine("Opened By", "${summary.openedBy} (${dtFmt.format(Date(summary.openedAtMs))})")
                    summary.closedBy?.let { cb ->
                        val cTime = summary.closedAtMs?.let { dtFmt.format(Date(it)) }.orEmpty()
                        ZReportLine("Closed By", "$cb ($cTime)")
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ZReportLine("Orders / Voids / Refunds", "${summary.salesCount} / ${summary.voidsCount} / ${summary.refundsCount}")
                    ZReportLine(strings.grossSales, money(summary.grossSales))
                    ZReportLine(strings.discount, "-${money(summary.discountsTotal)}")
                    ZReportLine(strings.refund, "-${money(summary.refundsTotal)}")
                    ZReportLine(strings.vat, money(summary.vatTotal))
                    ZReportLine(strings.netRevenue, money(summary.netSales), bold = true, valueColor = SuccessGreen)
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ZReportLine("Cash Sales", money(summary.cashSalesCollected))
                    ZReportLine("Card Sales", money(summary.cardSalesCollected))
                    ZReportLine(strings.qrSales, money(summary.qrSalesCollected), valueColor = Color(0xFF0D9488))
                    ZReportLine("Credit Issued", money(summary.creditSalesIssued))
                    if (summary.utangCashCollected > 0.005) {
                        ZReportLine("Utang Cash Collected", money(summary.utangCashCollected))
                    }
                    if (summary.utangCardCollected > 0.005) {
                        ZReportLine("Utang Card Collected", money(summary.utangCardCollected))
                    }
                    if (summary.cashRefunds > 0.005) {
                        ZReportLine("Cash Refunds", "-${money(summary.cashRefunds)}", valueColor = DangerRed)
                    }
                    if (summary.cashInTotal > 0.005 || summary.cashMovements.isNotEmpty()) {
                        ZReportLine(strings.cashInLabel, "+${money(summary.cashInTotal)}", valueColor = SuccessGreen)
                    }
                    if (summary.cashOutTotal > 0.005 || summary.cashMovements.isNotEmpty()) {
                        ZReportLine(strings.cashOutLabel, "-${money(summary.cashOutTotal)}", valueColor = DangerRed)
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ZReportLine(strings.startingCash, money(summary.openingCash))
                    ZReportLine(strings.expectedCash, money(summary.expectedCash), bold = true)
                    summary.countedCash?.let { ZReportLine(strings.countedCash, money(it), bold = true) }
                    summary.variance?.let { v ->
                        val color = when {
                            v > 0.005 -> InfoBlue
                            v < -0.005 -> DangerRed
                            else -> SuccessGreen
                        }
                        val tag = when {
                            v > 0.005 -> "OVER +"
                            v < -0.005 -> "SHORT "
                            else -> "EXACT "
                        }
                        ZReportLine(strings.cashVariance, "$tag${money(v)}", bold = true, valueColor = color)
                    }
                    if (summary.cashMovements.isNotEmpty()) {
                        val mvTimeFmt = remember { SimpleDateFormat("HH:mm", Locale.US) }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = "${strings.cashMovementsTitle} (${summary.cashMovements.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        summary.cashMovements.sortedBy { it.timestampMs }.forEach { mv ->
                            val isIn = mv.type == CashMovementType.CASH_IN.name
                            val sign = if (isIn) "+" else "-"
                            val badge = if (isIn) strings.cashInLabel else strings.cashOutLabel
                            val approverNote = mv.approverName?.takeIf { it.isNotBlank() }?.let { " [${strings.approvedByLabel}: $it]" }.orEmpty()
                            ZReportLine(
                                label = "${mvTimeFmt.format(Date(mv.timestampMs))} $badge: ${mv.reason} (${mv.staffName})$approverNote",
                                value = "$sign${money(mv.amount)}",
                                valueColor = if (isIn) SuccessGreen else DangerRed
                            )
                        }
                    }
                    if (!summary.notes.isNullOrBlank()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = "Notes: ${summary.notes}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = {
                            val addr = settings.bluetoothPrinterAddress
                            if (addr.isNullOrBlank()) {
                                onStatusMessage("Pair a Bluetooth thermal printer in Settings first")
                            } else {
                                scope.launch {
                                    val bytes = EscPosPrinter.buildEscPosZReportBytes(summary, settings)
                                    val res = EscPosPrinter.printOverBluetooth(context, addr, bytes)
                                    onStatusMessage(
                                        if (res.isSuccess) "Z-Report printed (${settings.paperWidthMm}mm thermal)"
                                        else "Thermal print failed: ${res.exceptionOrNull()?.message}"
                                    )
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("zreport_bt_print_button")
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("${strings.thermalPrint} (${settings.paperWidthMm}mm)", style = MaterialTheme.typography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = {
                            ExportHelper.printZReportWithSystemPrintManager(context, summary, settings)
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("zreport_system_print_button")
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(strings.systemPrint, style = MaterialTheme.typography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = {
                            val file = ExportHelper.writeZReportPdfFile(context, summary, settings)
                            ExportHelper.shareFile(context, file, "application/pdf", "${strings.zReport} PDF")
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("zreport_pdf_button")
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(strings.exportZReportPdf, style = MaterialTheme.typography.labelMedium)
                    }

                    OutlinedButton(
                        onClick = {
                            val (h, r) = ExportHelper.zReportTableData(summary, currency)
                            val file = ExportHelper.writeCsvFile(context, "zreport_${summary.shiftId}.csv", h, r)
                            ExportHelper.shareFile(context, file, "text/csv", "${strings.zReport} CSV")
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("zreport_csv_button")
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("CSV", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun ZReportLine(
    label: String,
    value: String,
    bold: Boolean = false,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            color = valueColor
        )
    }
}

@Composable
fun AuditLogScreen(
    staffRole: StaffRole,
    auditLogs: List<AuditLogEntity>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onBack: () -> Unit
) {
    BackHandler { onBack() }

    if (staffRole != StaffRole.ADMIN) {
        Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 2.dp) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = WarningAmber, modifier = Modifier.size(44.dp))
                    Text("Admin Only", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(strings.adminOnlyFeature, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = onBack) { Text("Go Back") }
                }
            }
        }
        return
    }

    val context = LocalContext.current
    val dtFmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US) }
    var selectedFilter by remember { mutableStateOf("ALL") }
    var searchQuery by remember { mutableStateOf("") }

    val filterOptions = listOf(
        "ALL" to strings.allCategories,
        "APPROVALS" to strings.auditFilterApprovals,
        AuditActionType.VOID.name to "Voids",
        AuditActionType.REFUND.name to "Refunds",
        AuditActionType.DISCOUNT.name to "Discounts",
        AuditActionType.PRICE_EDIT.name to "Price Edits",
        AuditActionType.PRODUCT_DELETE.name to "Deletes",
        AuditActionType.STOCK_ADJUST.name to "Stock Adjust",
        AuditActionType.EXPIRED_WRITE_OFF.name to "Write-Offs",
        "CASH_MOVEMENTS" to strings.auditFilterCashMovements,
        "SHIFTS" to "Shifts"
    )

    val filteredLogs = remember(auditLogs, selectedFilter, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.US)
        auditLogs.filter { log ->
            val matchesFilter = when (selectedFilter) {
                "ALL" -> true
                "APPROVALS" -> log.actionType == AuditActionType.APPROVAL_GRANTED.name ||
                    log.actionType == AuditActionType.APPROVAL_DENIED.name
                "CASH_MOVEMENTS" -> log.actionType == AuditActionType.CASH_IN.name ||
                    log.actionType == AuditActionType.CASH_OUT.name
                "SHIFTS" -> log.actionType == AuditActionType.SHIFT_OPEN.name ||
                    log.actionType == AuditActionType.SHIFT_CLOSE.name ||
                    log.actionType == AuditActionType.CASH_IN.name ||
                    log.actionType == AuditActionType.CASH_OUT.name
                else -> log.actionType == selectedFilter
            }
            val matchesQuery = q.isBlank() ||
                log.cashierName.lowercase(Locale.US).contains(q) ||
                (log.approverName?.lowercase(Locale.US)?.contains(q) == true) ||
                log.summary.lowercase(Locale.US).contains(q) ||
                log.details.lowercase(Locale.US).contains(q)
            matchesFilter && matchesQuery
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("audit_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column {
                        Text(
                            text = strings.auditLog,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${filteredLogs.size} events (Admin only)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedButton(
                    onClick = {
                        val (h, r) = ExportHelper.auditLogTableData(filteredLogs, settings.currencyCode)
                        val file = ExportHelper.writeCsvFile(context, "swiftpos_audit_log.csv", h, r)
                        ExportHelper.shareFile(context, file, "text/csv", "${strings.auditLog} CSV")
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("audit_export_csv_button")
                ) {
                    Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("CSV", style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search cashier, product, or receipt...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                filterOptions.forEach { (key, lbl) ->
                    FilterChip(
                        selected = selectedFilter == key,
                        onClick = { selectedFilter = key },
                        label = { Text(lbl, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("audit_filter_${key.lowercase(Locale.US)}")
                    )
                }
            }
        }

        if (filteredLogs.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No audit events recorded for this filter.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(filteredLogs, key = { it.id }) { log ->
                    val badgeColor = when (log.actionType) {
                        AuditActionType.VOID.name -> DangerRed
                        AuditActionType.REFUND.name -> DangerRed
                        AuditActionType.EXPIRED_WRITE_OFF.name -> DangerRed
                        AuditActionType.PRODUCT_DELETE.name -> DangerRed
                        AuditActionType.APPROVAL_DENIED.name -> DangerRed
                        AuditActionType.APPROVAL_GRANTED.name -> SuccessGreen
                        AuditActionType.CASH_IN.name -> SuccessGreen
                        AuditActionType.CASH_OUT.name -> WarningAmber
                        AuditActionType.DISCOUNT.name -> WarningAmber
                        AuditActionType.PRICE_EDIT.name -> CreditPurple
                        AuditActionType.STOCK_ADJUST.name -> InfoBlue
                        else -> SuccessGreen
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = badgeColor.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = log.actionType.replace('_', ' '),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = badgeColor,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = dtFmt.format(Date(log.timestampMs)),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = log.summary,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            if (log.details.isNotBlank()) {
                                Text(
                                    text = log.details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "${strings.requestedByLabel}: ${log.cashierName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (!log.approverName.isNullOrBlank()) {
                                        Text(
                                            text = "${strings.approvedByLabel}: ${log.approverName}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = SuccessGreen
                                        )
                                    }
                                }
                                log.amountDelta?.let { delta ->
                                    val sign = if (delta > 0.005) "+" else ""
                                    Text(
                                        text = "$sign${String.format(Locale.US, "%.2f", delta)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = if (delta < 0.0) DangerRed else SuccessGreen
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
