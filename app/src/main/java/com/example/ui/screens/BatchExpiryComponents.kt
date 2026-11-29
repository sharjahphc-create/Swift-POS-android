package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.AppStrings
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.WarningAmber
import com.example.util.BatchManager
import com.example.util.ExpiryDateWarning
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Shared expiry date selector supporting:
 * 1) Full Material 3 DatePickerDialog
 * 2) "Month / Year" shortcut that resolves to the last calendar day of the chosen month
 * Reused across Add Stock dialog, Edit Batch dialog, and Receive Stock line items.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExpiryDateSelectorRow(
    expiryDateEpochMs: Long?,
    isRequired: Boolean,
    strings: AppStrings,
    onExpiryChange: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "expiry_selector"
) {
    var showDatePicker by remember { mutableStateOf(false) }
    var showMonthYearPicker by remember { mutableStateOf(false) }

    val formattedDate = remember(expiryDateEpochMs) {
        BatchManager.expiryDayKey(expiryDateEpochMs)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = { showDatePicker = true },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("${testTagPrefix}_date_picker_button")
            ) {
                Icon(
                    imageVector = Icons.Default.CalendarMonth,
                    contentDescription = strings.batchExpiryDateLabel,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = formattedDate?.let { "${strings.batchExpiryDateLabel}: $it" }
                        ?: if (isRequired) "${strings.batchExpiryDateLabel} *" else strings.noExpiryLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isRequired && formattedDate == null) DangerRed else MaterialTheme.colorScheme.onSurface
                )
            }

            OutlinedButton(
                onClick = { showMonthYearPicker = true },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("${testTagPrefix}_month_year_button")
            ) {
                Icon(
                    imageVector = Icons.Default.DateRange,
                    contentDescription = strings.monthYearShortcutLabel,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = strings.monthYearShortcutLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!isRequired && expiryDateEpochMs != null) {
                IconButton(
                    onClick = { onExpiryChange(null) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("${testTagPrefix}_clear_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = strings.clear
                    )
                }
            }
        }

        if (isRequired && expiryDateEpochMs == null) {
            Text(
                text = strings.expiryDateRequiredError,
                style = MaterialTheme.typography.labelSmall,
                color = DangerRed
            )
        }
    }

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = expiryDateEpochMs ?: System.currentTimeMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { utcMidnight ->
                            // Normalize to 12:00 UTC so calendar date is identical across timezones
                            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                                timeInMillis = utcMidnight
                                set(Calendar.HOUR_OF_DAY, 12)
                                set(Calendar.MINUTE, 0)
                                set(Calendar.SECOND, 0)
                                set(Calendar.MILLISECOND, 0)
                            }
                            onExpiryChange(cal.timeInMillis)
                        }
                        showDatePicker = false
                    },
                    modifier = Modifier.testTag("${testTagPrefix}_date_picker_confirm")
                ) {
                    Text("Set")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showMonthYearPicker) {
        MonthYearPickerDialog(
            initialEpochMs = expiryDateEpochMs,
            strings = strings,
            onDismiss = { showMonthYearPicker = false },
            onSelectEpochMs = { resolvedMs ->
                onExpiryChange(resolvedMs)
                showMonthYearPicker = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonthYearPickerDialog(
    initialEpochMs: Long?,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onSelectEpochMs: (Long) -> Unit
) {
    val initCal = remember(initialEpochMs) {
        Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = initialEpochMs ?: System.currentTimeMillis()
        }
    }
    var selectedYear by remember { mutableIntStateOf(initCal.get(Calendar.YEAR)) }
    var selectedMonth by remember { mutableIntStateOf(initCal.get(Calendar.MONTH) + 1) }

    val shortMonths = remember {
        DateFormatSymbols(Locale.US).shortMonths.take(12).mapIndexed { idx, label ->
            label.ifBlank { (idx + 1).toString() }
        }
    }
    val previewEpochMs = remember(selectedYear, selectedMonth) {
        BatchManager.lastDayOfMonthEpochMs(selectedYear, selectedMonth)
    }
    val previewDateStr = remember(previewEpochMs) {
        BatchManager.expiryDayKey(previewEpochMs) ?: ""
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = strings.monthYearPickerTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Year selector
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { selectedYear = (selectedYear - 1).coerceAtLeast(2000) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("month_year_prev_year_button")
                        ) {
                            Icon(Icons.Default.Remove, contentDescription = "Previous Year")
                        }
                        Text(
                            text = selectedYear.toString(),
                            style = MaterialTheme.typography.titleLarge,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(
                            onClick = { selectedYear = (selectedYear + 1).coerceAtMost(2100) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("month_year_next_year_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Next Year")
                        }
                    }
                }

                // Month chips grid
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    shortMonths.forEachIndexed { index, label ->
                        val monthNum = index + 1
                        FilterChip(
                            selected = selectedMonth == monthNum,
                            onClick = { selectedMonth = monthNum },
                            label = {
                                Text(
                                    text = label,
                                    fontWeight = if (selectedMonth == monthNum) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("month_year_chip_$monthNum")
                        )
                    }
                }

                // Resolved last-day preview
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "${strings.batchExpiryDateLabel}: $previewDateStr",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = strings.monthYearUsesLastDayHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSelectEpochMs(previewEpochMs) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("month_year_confirm_button")
            ) {
                Text("Set $previewDateStr")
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

/**
 * Warning card displayed when a newly chosen expiry date is already in the past or earlier than
 * an existing active batch of the same product. Requires explicit user confirmation (not a block).
 */
@Composable
fun ExpiryWarningConfirmationCard(
    warning: ExpiryDateWarning,
    confirmed: Boolean,
    onConfirmedChange: (Boolean) -> Unit,
    strings: AppStrings,
    modifier: Modifier = Modifier,
    testTagPrefix: String = "expiry_warning"
) {
    if (!warning.hasWarning) return

    val accent = if (warning.isPast) DangerRed else WarningAmber
    val existingDateStr = warning.existingLaterExpiryMs?.let { BatchManager.expiryDayKey(it) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testTagPrefix}_card")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (warning.isPast) {
                        Text(
                            text = strings.expiryWarningPastTitle,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = DangerRed
                        )
                    }
                    if (warning.isEarlierThanExisting) {
                        val suffix = existingDateStr?.let { " ($it)" } ?: ""
                        Text(
                            text = "${strings.expiryWarningEarlierTitle}$suffix",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (warning.isPast) MaterialTheme.colorScheme.onSurface else WarningAmber
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { onConfirmedChange(!confirmed) }
                    .testTag("${testTagPrefix}_confirm_checkbox")
            ) {
                Checkbox(
                    checked = confirmed,
                    onCheckedChange = onConfirmedChange
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = strings.expiryWarningConfirmCheckbox,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}
