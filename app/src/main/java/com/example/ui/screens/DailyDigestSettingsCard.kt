package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.BatchEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.DailyDigestScheduler
import com.example.util.DailyOwnerDigestCalculator
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class PendingNotificationAction {
    NONE,
    ENABLE_SCHEDULE,
    SEND_TEST
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DailyDigestSettingsCard(
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean,
    sales: List<SaleEntity>,
    creditPayments: List<CreditPaymentEntity>,
    products: List<ProductEntity>,
    batches: List<BatchEntity> = emptyList(),
    onUpdateSettings: (StoreSettingsEntity) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var pendingAction by remember { mutableStateOf(PendingNotificationAction.NONE) }

    val todaySummary = remember(sales, creditPayments, products, batches) {
        DailyOwnerDigestCalculator.computeForDay(
            sales = sales,
            creditPayments = creditPayments,
            products = products,
            batches = batches
        )
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingAction
        pendingAction = PendingNotificationAction.NONE
        if (!granted) {
            onShowMessage(strings.digestPermissionRequired)
            return@rememberLauncherForActivityResult
        }
        when (action) {
            PendingNotificationAction.ENABLE_SCHEDULE -> {
                val updated = settings.copy(dailyDigestEnabled = true)
                onUpdateSettings(updated)
                DailyDigestScheduler.syncSchedule(context, updated)
            }
            PendingNotificationAction.SEND_TEST -> {
                val posted = DailyDigestScheduler.postDigestNotificationNow(
                    context = context,
                    summary = todaySummary,
                    settings = settings,
                    strings = strings
                )
                onShowMessage(if (posted) strings.digestSentSuccess else strings.digestPermissionRequired)
            }
            PendingNotificationAction.NONE -> Unit
        }
    }

    fun adjustMinutes(deltaMinutes: Int) {
        val currentTotal = (settings.dailyDigestHour.coerceIn(0, 23) * 60) + settings.dailyDigestMinute.coerceIn(0, 59)
        val wrapped = ((currentTotal + deltaMinutes) % 1440 + 1440) % 1440
        val newHour = wrapped / 60
        val newMinute = wrapped % 60
        val updated = settings.copy(dailyDigestHour = newHour, dailyDigestMinute = newMinute)
        onUpdateSettings(updated)
        DailyDigestScheduler.syncSchedule(context, updated)
    }

    val formattedTime = DailyOwnerDigestCalculator.formatTimeLabel(
        settings.dailyDigestHour,
        settings.dailyDigestMinute
    )

    SettingsSectionCard(
        title = strings.dailyOwnerDigest,
        icon = Icons.Default.NotificationsActive
    ) {
        if (!isAdmin) {
            Text(
                text = if (settings.dailyDigestEnabled) {
                    "${strings.enableDailyDigest}: $formattedTime"
                } else {
                    "${strings.enableDailyDigest}: Off"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@SettingsSectionCard
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.enableDailyDigest,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${strings.digestSalesLabel} • ${strings.digestProfitLabel} • ${strings.digestUtangCollectedLabel} • ${strings.digestLowStockLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.dailyDigestEnabled,
                onCheckedChange = { wantEnabled ->
                    if (!wantEnabled) {
                        val updated = settings.copy(dailyDigestEnabled = false)
                        onUpdateSettings(updated)
                        DailyDigestScheduler.syncSchedule(context, updated)
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !DailyDigestScheduler.hasNotificationPermission(context)
                    ) {
                        pendingAction = PendingNotificationAction.ENABLE_SCHEDULE
                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        val updated = settings.copy(dailyDigestEnabled = true)
                        onUpdateSettings(updated)
                        DailyDigestScheduler.syncSchedule(context, updated)
                    }
                },
                modifier = Modifier.testTag("daily_digest_toggle")
            )
        }

        // Easy time picker: quick presets + large +/- 15 min buttons
        Text(
            text = strings.digestTimeLabel,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { adjustMinutes(-15) },
                modifier = Modifier
                    .height(48.dp)
                    .testTag("daily_digest_time_minus"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.Remove, contentDescription = "15 minutes earlier", modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("15m")
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            OutlinedButton(
                onClick = { adjustMinutes(15) },
                modifier = Modifier
                    .height(48.dp)
                    .testTag("daily_digest_time_plus"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "15 minutes later", modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("15m")
            }
        }

        val presetHours = listOf(18, 20, 21, 22)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            presetHours.forEach { presetHour ->
                val isSelected = settings.dailyDigestHour == presetHour && settings.dailyDigestMinute == 0
                FilterChip(
                    selected = isSelected,
                    onClick = {
                        val updated = settings.copy(dailyDigestHour = presetHour, dailyDigestMinute = 0)
                        onUpdateSettings(updated)
                        DailyDigestScheduler.syncSchedule(context, updated)
                    },
                    label = {
                        Text(
                            text = DailyOwnerDigestCalculator.formatTimeLabel(presetHour, 0),
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                )
            }
        }

        HorizontalDivider()

        // Live Today's Snapshot card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "${strings.digestPreviewTitle} • ${todaySummary.dateLabel}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                DigestMetricRow(
                    label = "${strings.digestSalesLabel} (${todaySummary.salesCount})",
                    value = SupportedLocales.formatMoney(todaySummary.netSales, settings.currencyCode),
                    valueColor = MaterialTheme.colorScheme.onSurface
                )
                DigestMetricRow(
                    label = strings.digestProfitLabel,
                    value = SupportedLocales.formatMoney(todaySummary.grossProfit, settings.currencyCode),
                    valueColor = if (todaySummary.grossProfit >= 0.0) SuccessGreen else DangerRed
                )
                DigestMetricRow(
                    label = strings.digestUtangCollectedLabel,
                    value = SupportedLocales.formatMoney(todaySummary.utangCollected, settings.currencyCode),
                    valueColor = MaterialTheme.colorScheme.primary
                )
                DigestMetricRow(
                    label = strings.digestLowStockLabel,
                    value = if (todaySummary.outOfStockCount > 0) {
                        "${todaySummary.lowStockCount} (${todaySummary.outOfStockCount} out)"
                    } else {
                        "${todaySummary.lowStockCount}"
                    },
                    valueColor = if (todaySummary.lowStockCount > 0) WarningAmber else SuccessGreen
                )
                if (todaySummary.expiringBatches.isNotEmpty()) {
                    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    Text(
                        text = "${strings.digestExpiryBatchesLabel} (${todaySummary.expiringBatches.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (todaySummary.expiringBatches.any { it.isExpired }) DangerRed else WarningAmber
                    )
                    todaySummary.expiringBatches.take(4).forEach { b ->
                        val statusStr = if (b.isExpired) "EXPIRED" else dateFmt.format(Date(b.expiryDateEpochMs))
                        DigestMetricRow(
                            label = "${b.productName} ($statusStr)",
                            value = "${SmsHelper.formatQuantity(b.quantity)} ${b.unit}",
                            valueColor = if (b.isExpired) DangerRed else WarningAmber
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !DailyDigestScheduler.hasNotificationPermission(context)
                ) {
                    pendingAction = PendingNotificationAction.SEND_TEST
                    notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    val posted = DailyDigestScheduler.postDigestNotificationNow(
                        context = context,
                        summary = todaySummary,
                        settings = settings,
                        strings = strings
                    )
                    onShowMessage(if (posted) strings.digestSentSuccess else strings.digestPermissionRequired)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("daily_digest_send_test_button"),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White
            )
        ) {
            Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(strings.sendTestDigest, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun DigestMetricRow(
    label: String,
    value: String,
    valueColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = JetBrainsMonoFontFamily,
            fontWeight = FontWeight.Bold,
            color = valueColor
        )
    }
}
