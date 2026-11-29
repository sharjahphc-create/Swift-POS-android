package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ExpiryAlertItem
import com.example.data.model.SyncConnectionState
import com.example.data.model.SyncStatusUi
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SyncStatusPill(
    syncStatus: SyncStatusUi,
    strings: AppStrings,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (bgColor, fgColor, icon, label) = when (syncStatus.state) {
        SyncConnectionState.CLOUD_LIVE -> Quad(
            SuccessGreen.copy(alpha = 0.16f),
            SuccessGreen,
            Icons.Default.CloudDone,
            if (syncStatus.pendingCount > 0) "${strings.syncLive} (${syncStatus.pendingCount})" else strings.syncLive
        )
        SyncConnectionState.SYNCING -> Quad(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            Icons.Default.CloudSync,
            strings.syncSyncing
        )
        SyncConnectionState.OFFLINE_QUEUED -> Quad(
            WarningAmber.copy(alpha = 0.18f),
            WarningAmber,
            Icons.Default.CloudOff,
            "${strings.syncOfflineQueued} (${syncStatus.pendingCount})"
        )
        SyncConnectionState.ERROR -> Quad(
            DangerRed.copy(alpha = 0.16f),
            DangerRed,
            Icons.Default.ErrorOutline,
            "Sync Alert"
        )
        SyncConnectionState.LOCAL_ONLY -> Quad(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            Icons.Default.Smartphone,
            strings.syncLocalOnly
        )
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .border(1.dp, fgColor.copy(alpha = 0.35f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .testTag("sync_status_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(fgColor)
        )
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = fgColor,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = fgColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
fun ExpiryWarningBanner(
    alerts: List<ExpiryAlertItem>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (alerts.isEmpty()) return
    val expiredCount = alerts.count { it.isExpired }
    val soonCount = alerts.size - expiredCount
    val bannerColor = if (expiredCount > 0) DangerRed else WarningAmber

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("expiry_warning_banner"),
        color = bannerColor.copy(alpha = 0.14f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, bannerColor.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "Expiry Warning",
                tint = bannerColor,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                val summary = buildString {
                    if (expiredCount > 0) append("$expiredCount expired")
                    if (expiredCount > 0 && soonCount > 0) append(" • ")
                    if (soonCount > 0) append("$soonCount expiring <30d")
                }
                Text(
                    text = "Expiry Alert: $summary",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = bannerColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "View",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = bannerColor
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpiryAlertsDialog(
    alerts: List<ExpiryAlertItem>,
    currencyCode: String = "AED",
    strings: AppStrings = Translations.forCode("en"),
    isAdmin: Boolean = false,
    onApplyPriceMarkdown: ((productId: String, discountPercent: Double) -> Unit)? = null,
    onAddToCartWithDiscount: ((productId: String, discountPercent: Double) -> Unit)? = null,
    onWriteOffExpired: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val hasExpired = alerts.any { it.isExpired }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.NotificationsActive,
                contentDescription = "Expiry Notifications",
                tint = WarningAmber
            )
        },
        title = {
            Text(
                text = "Expiry Alerts (${alerts.size})",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            if (alerts.isEmpty()) {
                Text(
                    text = "All inventory products have safe expiry dates (>30 days remaining).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = alerts,
                        key = { it.batchId ?: "${it.productId}_${it.expiryDateEpochMs}" }
                    ) { item ->
                        val badgeColor = if (item.isExpired) DangerRed else WarningAmber
                        val statusText = if (item.isExpired) {
                            "EXPIRED (${-item.daysRemaining}d ago)"
                        } else if (item.daysRemaining == 0) {
                            "Expires TODAY"
                        } else {
                            "In ${item.daysRemaining}d"
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = badgeColor.copy(alpha = 0.08f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, badgeColor.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.productName,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = badgeColor
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Exp: ${fmt.format(Date(item.expiryDateEpochMs))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "Stock: ${SmsHelper.formatQuantity(item.stock)} ${item.unit}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                val sugPct = item.suggestedDiscountPercent
                                val sugPrice = item.suggestedMarkdownPrice
                                if (!item.isExpired && sugPct != null && sugPrice != null && item.currentPrice > 0.0) {
                                    val pctStr = SmsHelper.formatQuantity(sugPct)
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = SuccessGreen.copy(alpha = 0.14f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.LocalOffer,
                                                contentDescription = null,
                                                tint = SuccessGreen,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "${strings.suggestedMarkdown}: -$pctStr% (${SupportedLocales.formatMoney(item.currentPrice, currencyCode)} -> ${SupportedLocales.formatMoney(sugPrice, currencyCode)})",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = SuccessGreen
                                            )
                                        }
                                    }
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (isAdmin && onApplyPriceMarkdown != null) {
                                            Button(
                                                onClick = { onApplyPriceMarkdown(item.productId, sugPct) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.testTag("expiry_apply_price_${item.productId}")
                                            ) {
                                                Icon(Icons.Default.LocalOffer, contentDescription = null, modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("${strings.applyMarkdownPrice} (-$pctStr%)", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                        if (onAddToCartWithDiscount != null) {
                                            OutlinedButton(
                                                onClick = { onAddToCartWithDiscount(item.productId, sugPct) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                modifier = Modifier.testTag("expiry_add_cart_${item.productId}")
                                            ) {
                                                Icon(Icons.Default.AddShoppingCart, contentDescription = null, modifier = Modifier.size(14.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("${strings.addToCartWithDiscount} (-$pctStr%)", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
        dismissButton = if (hasExpired && onWriteOffExpired != null) {
            {
                TextButton(
                    onClick = onWriteOffExpired,
                    modifier = Modifier.testTag("expiry_dialog_write_off_button")
                ) {
                    Text(strings.writeOffExpiredStock, color = DangerRed, fontWeight = FontWeight.Bold)
                }
            }
        } else {
            null
        }
    )
}
