package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Loyalty
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.LoyaltyEngine
import com.example.data.model.LoyaltyMode
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.util.SmsHelper

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LoyaltySettingsCard(
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean,
    loyaltyMembers: List<LoyaltyMemberEntity>,
    onUpdateSettings: (StoreSettingsEntity) -> Unit,
    onShowMessage: (String) -> Unit,
    onAdjustLoyaltyBalance: (String, Double) -> Unit = { _, _ -> }
) {
    val mode = LoyaltyEngine.parseMode(settings.loyaltyMode)
    var spendText by remember(settings.loyaltySpendPerUnit) {
        mutableStateOf(SmsHelper.formatQuantity(settings.loyaltySpendPerUnit))
    }
    var thresholdText by remember(settings.loyaltyRewardThreshold) {
        mutableStateOf(SmsHelper.formatQuantity(settings.loyaltyRewardThreshold))
    }
    var rewardText by remember(settings.loyaltyRewardDiscount) {
        mutableStateOf(SmsHelper.formatQuantity(settings.loyaltyRewardDiscount))
    }

    SettingsSectionCard(
        title = strings.customerLoyalty,
        icon = Icons.Default.Loyalty
    ) {
        val ruleSummary = buildString {
            val unitLabel = if (mode == LoyaltyMode.STAMPS) strings.loyaltyStampsUnit else strings.loyaltyPointsUnit
            val spendFormatted = SupportedLocales.formatMoney(settings.loyaltySpendPerUnit, settings.currencyCode)
            val rewardFormatted = SupportedLocales.formatMoney(settings.loyaltyRewardDiscount, settings.currencyCode)
            append("1 $unitLabel / $spendFormatted • ")
            append("${SmsHelper.formatQuantity(settings.loyaltyRewardThreshold)} $unitLabel = -$rewardFormatted")
        }

        if (!isAdmin) {
            Text(
                text = if (settings.loyaltyEnabled) {
                    "${strings.customerLoyalty}: $ruleSummary (${loyaltyMembers.size})"
                } else {
                    "${strings.customerLoyalty}: Off"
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
                    text = strings.enableLoyalty,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = ruleSummary,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.loyaltyEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings(settings.copy(loyaltyEnabled = enabled))
                },
                modifier = Modifier.testTag("loyalty_enabled_toggle")
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = mode == LoyaltyMode.POINTS,
                onClick = { onUpdateSettings(settings.copy(loyaltyMode = LoyaltyMode.POINTS.name)) },
                leadingIcon = { Icon(Icons.Default.Stars, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text(strings.loyaltyPointsMode) },
                modifier = Modifier.testTag("loyalty_mode_points")
            )
            FilterChip(
                selected = mode == LoyaltyMode.STAMPS,
                onClick = { onUpdateSettings(settings.copy(loyaltyMode = LoyaltyMode.STAMPS.name)) },
                leadingIcon = { Icon(Icons.Default.CardGiftcard, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text(strings.loyaltyStampCardMode) },
                modifier = Modifier.testTag("loyalty_mode_stamps")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = spendText,
                onValueChange = { spendText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                label = { Text("${strings.loyaltySpendPerUnitLabel} (${settings.currencyCode})") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("loyalty_spend_input")
            )
            OutlinedTextField(
                value = thresholdText,
                onValueChange = { thresholdText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                label = { Text(strings.loyaltyThresholdLabel) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("loyalty_threshold_input")
            )
        }

        OutlinedTextField(
            value = rewardText,
            onValueChange = { rewardText = it.filter { ch -> ch.isDigit() || ch == '.' } },
            label = { Text("${strings.loyaltyRewardDiscountLabel} (${settings.currencyCode})") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("loyalty_reward_discount_input")
        )

        if (loyaltyMembers.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${loyaltyMembers.size} enrolled customers • ${
                            SmsHelper.formatQuantity(loyaltyMembers.sumOf { it.pointsBalance })
                        } ${if (mode == LoyaltyMode.STAMPS) strings.loyaltyStampsUnit else strings.loyaltyPointsUnit} active",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    )
                    loyaltyMembers.take(6).forEach { member ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = member.customerName.ifBlank { member.displayPhone },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${member.displayPhone} • ${LoyaltyEngine.formatUnits(member.pointsBalance, mode, strings)} (${member.visitsCount} visits)",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                OutlinedButton(
                                    onClick = { onAdjustLoyaltyBalance(member.phoneKey, -1.0) },
                                    enabled = member.pointsBalance > 0.0,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(34.dp)
                                ) { Text("-1", style = MaterialTheme.typography.labelSmall) }
                                OutlinedButton(
                                    onClick = { onAdjustLoyaltyBalance(member.phoneKey, 1.0) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier.height(34.dp)
                                ) { Text("+1", style = MaterialTheme.typography.labelSmall) }
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = {
                val spend = (spendText.toDoubleOrNull() ?: settings.loyaltySpendPerUnit).coerceAtLeast(0.01)
                val threshold = (thresholdText.toDoubleOrNull() ?: settings.loyaltyRewardThreshold).coerceAtLeast(1.0)
                val reward = (rewardText.toDoubleOrNull() ?: settings.loyaltyRewardDiscount).coerceAtLeast(0.0)
                onUpdateSettings(
                    settings.copy(
                        loyaltySpendPerUnit = spend,
                        loyaltyRewardThreshold = threshold,
                        loyaltyRewardDiscount = reward
                    )
                )
                onShowMessage("${strings.customerLoyalty} saved")
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("loyalty_save_settings_button"),
            shape = RoundedCornerShape(10.dp)
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(strings.saveRules, fontWeight = FontWeight.Bold)
        }
    }
}
