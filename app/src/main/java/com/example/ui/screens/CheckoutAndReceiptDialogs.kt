package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Loyalty
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.ZoomOutMap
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CartItem
import com.example.data.model.CartTotals
import com.example.data.model.CreditLimitCheckResult
import com.example.data.model.CustomerLedgerAccount
import com.example.data.model.LoyaltyEngine
import com.example.data.model.LoyaltyMode
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.model.QrWalletConfig
import com.example.data.model.RecentCreditCustomer
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.CreditPurple
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.EscPosPrinter
import com.example.util.ExportHelper
import com.example.util.QrImageCodec
import com.example.util.SmsHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheckoutDialog(
    cartItems: List<CartItem>,
    cartTotals: CartTotals,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    recentCreditCustomers: List<RecentCreditCustomer>,
    ledgerAccounts: List<CustomerLedgerAccount> = emptyList(),
    loyaltyMembers: List<LoyaltyMemberEntity> = emptyList(),
    onDismiss: () -> Unit,
    onConfirmCheckout: (
        paymentMethod: PaymentMethod,
        cashPaid: Double,
        cardPaid: Double,
        creditAmount: Double,
        customerName: String?,
        customerPhone: String?,
        notes: String?,
        sendAutoSms: Boolean,
        creditDueDateEpochMs: Long?,
        qrWalletName: String?,
        loyaltyPhone: String?,
        redeemLoyaltyReward: Boolean,
        redeemRewardCount: Int
    ) -> Unit
) {
    val context = LocalContext.current
    val currency = settings.currencyCode
    var paymentMethod by remember { mutableStateOf(PaymentMethod.CASH) }
    var cashInput by remember { mutableStateOf(String.format(Locale.US, "%.2f", cartTotals.grandTotal)) }
    var cardInput by remember { mutableStateOf("0.00") }
    var creditInput by remember { mutableStateOf("0.00") }
    var customerName by remember { mutableStateOf("") }
    var customerPhone by remember { mutableStateOf("") }
    var loyaltyPhone by remember { mutableStateOf("") }
    var redeemLoyaltyReward by remember { mutableStateOf(false) }
    var redeemRewardCount by remember { mutableStateOf(1) }
    var dueDateInput by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var autoSendSms by remember { mutableStateOf(true) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val effectiveLoyaltyPhone = loyaltyPhone.trim().ifBlank { customerPhone.trim() }
    val matchedLoyaltyMember = remember(effectiveLoyaltyPhone, loyaltyMembers) {
        LoyaltyEngine.findMemberByPhone(loyaltyMembers, effectiveLoyaltyPhone)
    }
    val loyaltyPreview = remember(
        cartTotals.grandTotal,
        settings,
        effectiveLoyaltyPhone,
        matchedLoyaltyMember,
        redeemLoyaltyReward,
        redeemRewardCount
    ) {
        LoyaltyEngine.evaluateCheckout(
            orderTotalBeforeLoyalty = cartTotals.grandTotal,
            settings = settings,
            rawPhone = effectiveLoyaltyPhone,
            existingMember = matchedLoyaltyMember,
            redeemRequested = redeemLoyaltyReward,
            redeemRewardCount = redeemRewardCount
        )
    }
    val effectiveTotal = loyaltyPreview?.payableTotal ?: cartTotals.grandTotal
    val paidInFullByLoyalty = loyaltyPreview?.paidInFullByLoyalty == true

    LaunchedEffect(effectiveTotal, paymentMethod) {
        if (paymentMethod == PaymentMethod.CASH) {
            cashInput = String.format(Locale.US, "%.2f", effectiveTotal)
        } else if (paymentMethod == PaymentMethod.SPLIT && effectiveTotal <= 0.005) {
            cashInput = "0.00"
            cardInput = "0.00"
            creditInput = "0.00"
        }
    }
    LaunchedEffect(loyaltyPreview?.canRedeem, loyaltyPreview?.maxRedeemableRewards) {
        val maxR = loyaltyPreview?.maxRedeemableRewards ?: 0
        if (loyaltyPreview?.canRedeem != true && redeemLoyaltyReward) {
            redeemLoyaltyReward = false
            redeemRewardCount = 1
        } else if (maxR >= 1 && redeemRewardCount > maxR) {
            redeemRewardCount = maxR
        }
    }

    val qrWallets = remember(settings.qrWalletsJson) {
        QrWalletConfig.parseListJson(settings.qrWalletsJson)
    }
    var selectedQrWalletId by remember(qrWallets) { mutableStateOf(qrWallets.firstOrNull()?.id) }
    var customQrWalletLabel by remember { mutableStateOf("GCash") }
    var showFullScreenQr by remember { mutableStateOf(false) }
    val activeQrWallet = remember(qrWallets, selectedQrWalletId) {
        qrWallets.firstOrNull { it.id == selectedQrWalletId } ?: qrWallets.firstOrNull()
    }
    val effectiveQrWalletName = activeQrWallet?.name
        ?: customQrWalletLabel.trim().ifBlank { "QR E-Wallet" }

    val dueDateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val parsedDueDateMs = remember(dueDateInput) {
        val raw = dueDateInput.trim()
        if (raw.isBlank()) null
        else try {
            dueDateFmt.parse(raw)?.time
        } catch (_: Exception) {
            null
        }
    }

    val parsedCash = cashInput.toDoubleOrNull() ?: 0.0
    val parsedCard = cardInput.toDoubleOrNull() ?: 0.0
    val parsedCredit = creditInput.toDoubleOrNull() ?: 0.0
    val cashChange = (parsedCash - effectiveTotal).coerceAtLeast(0.0)
    val splitRemaining = (effectiveTotal - parsedCash - parsedCard - parsedCredit)
    val effectiveCreditAmount = when (paymentMethod) {
        PaymentMethod.CREDIT -> effectiveTotal
        PaymentMethod.SPLIT -> parsedCredit.coerceAtLeast(0.0)
        else -> 0.0
    }
    val requiresCreditCustomer = paymentMethod == PaymentMethod.CREDIT ||
        (paymentMethod == PaymentMethod.SPLIT && parsedCredit > 0.005)

    val matchedLedgerAccount = remember(customerName, customerPhone, ledgerAccounts) {
        val key = PosCalculations.normalizeCustomerKey(customerName, customerPhone)
        if (key == "unknown") null else ledgerAccounts.firstOrNull { it.customerKey == key }
    }
    val creditLimitCheck = remember(matchedLedgerAccount, effectiveCreditAmount, requiresCreditCustomer) {
        if (!requiresCreditCustomer || matchedLedgerAccount == null) {
            CreditLimitCheckResult.Ok
        } else {
            PosCalculations.evaluateCreditLimit(
                currentUnpaidBalance = matchedLedgerAccount.currentBalance,
                newCreditAmount = effectiveCreditAmount,
                creditLimit = matchedLedgerAccount.creditLimit,
                blockWhenExceeded = matchedLedgerAccount.blockWhenExceeded
            )
        }
    }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Proceed with checkout either way (direct SMS if granted, smsto composer fallback if denied)
        val submitCash = if (paymentMethod == PaymentMethod.SPLIT) parsedCash else 0.0
        val submitCard = if (paymentMethod == PaymentMethod.SPLIT) parsedCard else 0.0
        val submitCredit = if (paymentMethod == PaymentMethod.CREDIT) effectiveTotal else parsedCredit
        onConfirmCheckout(
            paymentMethod,
            submitCash,
            submitCard,
            submitCredit,
            customerName.trim(),
            customerPhone.trim(),
            notes.trim().ifBlank { null },
            autoSendSms,
            parsedDueDateMs,
            null,
            effectiveLoyaltyPhone.ifBlank { null },
            redeemLoyaltyReward,
            redeemRewardCount
        )
    }

    val previewReceiptNo = remember { "INV-${SimpleDateFormat("yyMMdd-HHmm", Locale.US).format(Date())}" }
    val smsPreviewText = remember(cartItems, effectiveCreditAmount, settings, dueDateInput) {
        val base = SmsHelper.buildCreditNoticePreview(settings, previewReceiptNo, cartItems, effectiveCreditAmount)
        if (parsedDueDateMs != null) "$base Due: ${dueDateInput.trim()}." else base
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.checkout, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = SupportedLocales.formatMoney(effectiveTotal, currency),
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = SuccessGreen
                        )
                        if ((loyaltyPreview?.rewardDiscountApplied ?: 0.0) > 0.005) {
                            Text(
                                text = "${strings.loyaltyRewardApplied}: -${SupportedLocales.formatMoney(loyaltyPreview!!.rewardDiscountApplied, currency)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                // Customer Loyalty Lookup & 1-Tap Reward Redemption (when enabled)
                if (settings.loyaltyEnabled) {
                    val loyaltyMode = LoyaltyEngine.parseMode(settings.loyaltyMode)
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = if (loyaltyMode == LoyaltyMode.STAMPS) Icons.Default.CardGiftcard else Icons.Default.Loyalty,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = strings.customerLoyalty,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            OutlinedTextField(
                                value = loyaltyPhone,
                                onValueChange = { loyaltyPhone = it.take(32) },
                                label = { Text(strings.loyaltyPhoneHint) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("checkout_loyalty_phone_input")
                            )

                            if (loyaltyMembers.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(loyaltyMembers.take(8), key = { it.phoneKey }) { m ->
                                        val isSelected = matchedLoyaltyMember?.phoneKey == m.phoneKey
                                        FilterChip(
                                            selected = isSelected,
                                            onClick = {
                                                loyaltyPhone = m.displayPhone
                                                validationError = null
                                            },
                                            label = {
                                                val balLabel = LoyaltyEngine.formatUnits(m.pointsBalance, loyaltyMode, strings)
                                                Text(
                                                    text = "${m.customerName.ifBlank { m.displayPhone }} ($balLabel)",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 1
                                                )
                                            }
                                        )
                                    }
                                }
                            }

                            loyaltyPreview?.let { lp ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${strings.loyaltyBalanceLabel}: ${LoyaltyEngine.formatUnits(lp.existingBalance, lp.mode, strings)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "+${LoyaltyEngine.formatUnits(lp.earnedUnits, lp.mode, strings)} ${strings.loyaltyEarnedLabel}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = if (lp.earnedUnits > 0.005) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${strings.loyaltyNewBalanceLabel}: ${LoyaltyEngine.formatUnits(lp.newBalance, lp.mode, strings)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (lp.mode == LoyaltyMode.STAMPS && lp.earnedUnits <= 0.005 && !lp.paidInFullByLoyalty) {
                                        Text(
                                            text = "Min ${SupportedLocales.formatMoney(settings.loyaltySpendPerUnit, currency)} for 1 stamp",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = WarningAmber
                                        )
                                    }
                                }

                                if (lp.mode == LoyaltyMode.STAMPS) {
                                    val totalSlots = lp.threshold.toInt().coerceIn(1, 12)
                                    val filledSlots = lp.existingBalance.toInt().coerceIn(0, totalSlots)
                                    Text(
                                        text = "●".repeat(filledSlots) + "○".repeat((totalSlots - filledSlots).coerceAtLeast(0)) +
                                            "  ($filledSlots/$totalSlots)",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                // Always-visible "Pay with Loyalty Award" option
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (redeemLoyaltyReward && lp.canRedeem) {
                                        SuccessGreen.copy(alpha = 0.14f)
                                    } else {
                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(
                                            1.dp,
                                            if (redeemLoyaltyReward && lp.canRedeem) {
                                                SuccessGreen.copy(alpha = 0.6f)
                                            } else {
                                                MaterialTheme.colorScheme.outlineVariant
                                            },
                                            RoundedCornerShape(12.dp)
                                        )
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = strings.loyaltyPayWithAward,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (lp.canRedeem) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                val discStr = SupportedLocales.formatMoney(lp.rewardDiscountConfig, currency)
                                                val subText = if (lp.canRedeem) {
                                                    if (redeemLoyaltyReward) {
                                                        val appliedStr = SupportedLocales.formatMoney(lp.rewardDiscountApplied, currency)
                                                        "${strings.loyaltyRewardApplied}: -$appliedStr (-${LoyaltyEngine.formatUnits(lp.redeemedUnits, lp.mode, strings)})"
                                                    } else {
                                                        "${lp.availableRewardsCount}x ready • -$discStr per ${LoyaltyEngine.formatUnits(lp.threshold, lp.mode, strings)}"
                                                    }
                                                } else {
                                                    "Need ${LoyaltyEngine.formatUnits(lp.remainingToNextReward, lp.mode, strings)} more to unlock -$discStr"
                                                }
                                                Text(
                                                    text = subText,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    color = if (redeemLoyaltyReward && lp.canRedeem) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Switch(
                                                checked = redeemLoyaltyReward && lp.canRedeem,
                                                enabled = lp.canRedeem,
                                                onCheckedChange = { enabled ->
                                                    redeemLoyaltyReward = enabled
                                                    if (enabled && redeemRewardCount < 1) {
                                                        redeemRewardCount = 1
                                                    }
                                                },
                                                modifier = Modifier.testTag("checkout_loyalty_redeem_button")
                                            )
                                        }

                                        if (redeemLoyaltyReward && lp.canRedeem && lp.maxRedeemableRewards > 1) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                (1..lp.maxRedeemableRewards.coerceAtMost(4)).forEach { cnt ->
                                                    val amt = PosCalculations.round2(minOf(cnt * lp.rewardDiscountConfig, cartTotals.grandTotal))
                                                    FilterChip(
                                                        selected = lp.redeemedRewardsCount == cnt,
                                                        onClick = { redeemRewardCount = cnt },
                                                        label = {
                                                            Text(
                                                                text = "${cnt}x (-${SupportedLocales.formatMoney(amt, currency)})",
                                                                style = MaterialTheme.typography.labelSmall
                                                            )
                                                        }
                                                    )
                                                }
                                                if (lp.maxRedeemableRewards > 4) {
                                                    val maxAmt = PosCalculations.round2(minOf(lp.maxRedeemableRewards * lp.rewardDiscountConfig, cartTotals.grandTotal))
                                                    FilterChip(
                                                        selected = lp.redeemedRewardsCount == lp.maxRedeemableRewards,
                                                        onClick = { redeemRewardCount = lp.maxRedeemableRewards },
                                                        label = {
                                                            Text(
                                                                text = "Max ${lp.maxRedeemableRewards}x (-${SupportedLocales.formatMoney(maxAmt, currency)})",
                                                                style = MaterialTheme.typography.labelSmall
                                                            )
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        if (lp.paidInFullByLoyalty) {
                                            Text(
                                                text = "✓ ${strings.loyaltyPaidInFull}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = SuccessGreen,
                                                modifier = Modifier.testTag("checkout_loyalty_paid_full_banner")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Payment Method Selector
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    PaymentMethod.entries.forEach { method ->
                        val (label, icon) = when (method) {
                            PaymentMethod.CASH -> strings.cash to Icons.Default.Payments
                            PaymentMethod.CARD -> strings.card to Icons.Default.CreditCard
                            PaymentMethod.QR_EWALLET -> strings.qrEwallet to Icons.Default.QrCode2
                            PaymentMethod.SPLIT -> strings.split to Icons.Default.AccountBalanceWallet
                            PaymentMethod.CREDIT -> strings.creditUtang to Icons.Default.Sms
                        }
                        FilterChip(
                            selected = paymentMethod == method,
                            onClick = {
                                paymentMethod = method
                                validationError = null
                                if (method == PaymentMethod.SPLIT) {
                                    val half = effectiveTotal / 2.0
                                    cashInput = String.format(Locale.US, "%.2f", half)
                                    cardInput = String.format(Locale.US, "%.2f", effectiveTotal - half)
                                    creditInput = "0.00"
                                }
                            },
                            leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("payment_method_${method.name.lowercase()}")
                        )
                    }
                }

                when (paymentMethod) {
                    PaymentMethod.CASH -> {
                        OutlinedTextField(
                            value = cashInput,
                            onValueChange = { cashInput = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("Cash Tendered ($currency)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "Exact" to effectiveTotal,
                                "+10" to (effectiveTotal + 10),
                                "+50" to (effectiveTotal + 50),
                                "+100" to (effectiveTotal + 100)
                            ).forEach { (lbl, amt) ->
                                OutlinedButton(
                                    onClick = { cashInput = String.format(Locale.US, "%.2f", amt) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)
                                ) {
                                    Text(lbl, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SuccessGreen.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Change Due", fontWeight = FontWeight.SemiBold)
                                Text(
                                    SupportedLocales.formatMoney(cashChange, currency),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen
                                )
                            }
                        }
                    }

                    PaymentMethod.CARD -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Full amount ${SupportedLocales.formatMoney(effectiveTotal, currency)} will be recorded as Card payment.",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    PaymentMethod.QR_EWALLET -> {
                        val qrAccent = Color(0xFF0D9488)
                        if (qrWallets.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                qrWallets.forEach { w ->
                                    FilterChip(
                                        selected = activeQrWallet?.id == w.id,
                                        onClick = { selectedQrWalletId = w.id },
                                        leadingIcon = { Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        label = { Text(w.name) },
                                        modifier = Modifier.testTag("checkout_qr_wallet_${w.id}")
                                    )
                                }
                            }

                            val previewBmp = remember(activeQrWallet?.imageBase64) {
                                activeQrWallet?.imageBase64?.let { QrImageCodec.decodeBase64ToBitmap(it)?.asImageBitmap() }
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = qrAccent.copy(alpha = 0.10f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, qrAccent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = activeQrWallet?.name ?: strings.qrEwallet,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = qrAccent
                                    )
                                    if (previewBmp != null) {
                                        Box(
                                            modifier = Modifier
                                                .size(170.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(Color.White)
                                                .border(1.dp, Color(0xFFCBD5E1), RoundedCornerShape(14.dp))
                                                .clickable { showFullScreenQr = true }
                                                .testTag("checkout_qr_thumbnail"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Image(
                                                bitmap = previewBmp,
                                                contentDescription = "${activeQrWallet?.name} QR code",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(8.dp)
                                            )
                                        }
                                    }
                                    activeQrWallet?.accountNote?.takeIf { it.isNotBlank() }?.let { noteText ->
                                        Text(
                                            text = noteText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Button(
                                        onClick = { showFullScreenQr = true },
                                        colors = ButtonDefaults.buttonColors(containerColor = qrAccent, contentColor = Color.White),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("checkout_show_fullscreen_qr_button")
                                    ) {
                                        Icon(Icons.Default.ZoomOutMap, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings.showFullScreenQr, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = WarningAmber.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, WarningAmber.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            ) {
                                Text(
                                    text = strings.noQrWalletsConfigured,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                            OutlinedTextField(
                                value = customQrWalletLabel,
                                onValueChange = { customQrWalletLabel = it.take(40) },
                                label = { Text(strings.walletNameHint) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("checkout_custom_qr_wallet_input")
                            )
                        }
                    }

                    PaymentMethod.SPLIT -> {
                        // Quick Split Presets including Credit (Utang)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val half = cartTotals.grandTotal / 2.0
                            val otherHalf = (cartTotals.grandTotal - half).coerceAtLeast(0.0)
                            FilterChip(
                                selected = parsedCash > 0.0 && parsedCredit > 0.0 && parsedCard <= 0.005,
                                onClick = {
                                    cashInput = String.format(Locale.US, "%.2f", half)
                                    cardInput = "0.00"
                                    creditInput = String.format(Locale.US, "%.2f", otherHalf)
                                    validationError = null
                                },
                                label = { Text("${strings.cash} + ${strings.creditUtang}") },
                                modifier = Modifier.testTag("split_preset_cash_credit")
                            )
                            FilterChip(
                                selected = parsedCard > 0.0 && parsedCredit > 0.0 && parsedCash <= 0.005,
                                onClick = {
                                    cashInput = "0.00"
                                    cardInput = String.format(Locale.US, "%.2f", half)
                                    creditInput = String.format(Locale.US, "%.2f", otherHalf)
                                    validationError = null
                                },
                                label = { Text("${strings.card} + ${strings.creditUtang}") },
                                modifier = Modifier.testTag("split_preset_card_credit")
                            )
                            FilterChip(
                                selected = parsedCash > 0.0 && parsedCard > 0.0 && parsedCredit <= 0.005,
                                onClick = {
                                    cashInput = String.format(Locale.US, "%.2f", half)
                                    cardInput = String.format(Locale.US, "%.2f", otherHalf)
                                    creditInput = "0.00"
                                    validationError = null
                                },
                                label = { Text("${strings.cash} + ${strings.card}") },
                                modifier = Modifier.testTag("split_preset_cash_card")
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = cashInput,
                                onValueChange = { v ->
                                    cashInput = v.filter { c -> c.isDigit() || c == '.' }
                                    validationError = null
                                },
                                label = { Text(strings.cash) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("split_cash_input")
                            )
                            OutlinedTextField(
                                value = cardInput,
                                onValueChange = { v ->
                                    cardInput = v.filter { c -> c.isDigit() || c == '.' }
                                    validationError = null
                                },
                                label = { Text(strings.card) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("split_card_input")
                            )
                        }

                        OutlinedTextField(
                            value = creditInput,
                            onValueChange = { v ->
                                creditInput = v.filter { c -> c.isDigit() || c == '.' }
                                validationError = null
                            },
                            label = { Text("${strings.creditUtang} ($currency)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            trailingIcon = {
                                if (splitRemaining > 0.01) {
                                    TextButton(
                                        onClick = {
                                            val updatedCredit = (parsedCredit + splitRemaining).coerceAtLeast(0.0)
                                            creditInput = String.format(Locale.US, "%.2f", updatedCredit)
                                            validationError = null
                                        },
                                        modifier = Modifier.testTag("split_fill_credit_button")
                                    ) {
                                        Text("Balance", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("split_credit_input")
                        )

                        if (kotlin.math.abs(splitRemaining) > 0.02) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (splitRemaining > 0) {
                                        "Remaining balance: ${SupportedLocales.formatMoney(splitRemaining, currency)}"
                                    } else {
                                        "Overpaid by: ${SupportedLocales.formatMoney(-splitRemaining, currency)}"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = DangerRed
                                )
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SuccessGreen.copy(alpha = 0.12f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Split balanced (${SupportedLocales.formatMoney(effectiveTotal, currency)})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SuccessGreen,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    PaymentMethod.CREDIT -> Unit
                }

                if (requiresCreditCustomer) {
                    // Quick-pick recent credit customers
                    if (recentCreditCustomers.isNotEmpty()) {
                        Text("Recent Credit Customers", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(recentCreditCustomers) { cust ->
                                FilterChip(
                                    selected = customerPhone == cust.phone && customerName == cust.name,
                                    onClick = {
                                        customerName = cust.name
                                        customerPhone = cust.phone
                                        validationError = null
                                    },
                                    label = { Text("${cust.name} (${cust.phone})", maxLines = 1) }
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = customerName,
                        onValueChange = {
                            customerName = it
                            validationError = null
                        },
                        label = { Text("${strings.customerName} *") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("credit_customer_name_input")
                    )

                    OutlinedTextField(
                        value = customerPhone,
                        onValueChange = {
                            customerPhone = it
                            validationError = null
                        },
                        label = { Text("${strings.mobileNumber} *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("credit_customer_phone_input")
                    )

                    // Optional Due Date + Quick Chips
                    OutlinedTextField(
                        value = dueDateInput,
                        onValueChange = {
                            dueDateInput = it
                            validationError = null
                        },
                        label = { Text("${strings.dueDateOptional} (YYYY-MM-DD)") },
                        placeholder = { Text("e.g. 2026-12-15") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("credit_due_date_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("+7d" to 7L, "+15d" to 15L, "+30d" to 30L).forEach { (lbl, days) ->
                            OutlinedButton(
                                onClick = {
                                    dueDateInput = dueDateFmt.format(Date(System.currentTimeMillis() + days * PosCalculations.MILLIS_PER_DAY))
                                    validationError = null
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                        }
                        if (dueDateInput.isNotBlank()) {
                            TextButton(
                                onClick = { dueDateInput = "" },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)
                            ) { Text(strings.clear, style = MaterialTheme.typography.labelSmall) }
                        }
                    }

                    // Existing Credit Balance & Credit Limit Warning / Block Banner
                    matchedLedgerAccount?.let { acct ->
                        if (acct.currentBalance > 0.005 || acct.creditLimit != null) {
                            val limitPart = acct.creditLimit?.let {
                                " / Limit ${SupportedLocales.formatMoney(it, currency)}"
                            }.orEmpty()
                            Text(
                                text = "Current Utang: ${SupportedLocales.formatMoney(acct.currentBalance, currency)}$limitPart",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = JetBrainsMonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    when (val check = creditLimitCheck) {
                        is CreditLimitCheckResult.Warning -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = WarningAmber.copy(alpha = 0.16f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, WarningAmber.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                                    .testTag("credit_limit_warning_banner")
                            ) {
                                Text(
                                    text = "Credit limit warning: new balance ${SupportedLocales.formatMoney(check.projectedBalance, currency)} exceeds limit ${SupportedLocales.formatMoney(check.creditLimit, currency)} by ${SupportedLocales.formatMoney(check.exceededBy, currency)}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WarningAmber,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                        is CreditLimitCheckResult.Blocked -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = DangerRed.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, DangerRed.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                                    .testTag("credit_limit_blocked_banner")
                            ) {
                                Text(
                                    text = "BLOCKED: Credit limit ${SupportedLocales.formatMoney(check.creditLimit, currency)} exceeded by ${SupportedLocales.formatMoney(check.exceededBy, currency)}. Collect a payment or reduce credit amount.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = DangerRed,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                        CreditLimitCheckResult.Ok -> Unit
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Send Automatic SMS Notice", style = MaterialTheme.typography.titleSmall)
                        Switch(checked = autoSendSms, onCheckedChange = { autoSendSms = it })
                    }

                    // SMS Notice Preview Box
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = CreditPurple.copy(alpha = 0.08f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, CreditPurple.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = strings.smsPreview,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = CreditPurple
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = smsPreviewText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Receipt Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = DangerRed,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(0.4f)
                            .height(48.dp)
                    ) { Text("Cancel") }

                    Button(
                        enabled = creditLimitCheck !is CreditLimitCheckResult.Blocked,
                        onClick = {
                            if (requiresCreditCustomer && dueDateInput.isNotBlank() && parsedDueDateMs == null) {
                                validationError = "Due date must use YYYY-MM-DD format"
                                return@Button
                            }
                            if (creditLimitCheck is CreditLimitCheckResult.Blocked) {
                                validationError = "Customer credit limit exceeded"
                                return@Button
                            }
                            val finalLoyaltyPhone = effectiveLoyaltyPhone.ifBlank { null }
                            if (paidInFullByLoyalty) {
                                onConfirmCheckout(
                                    PaymentMethod.CASH,
                                    0.0,
                                    0.0,
                                    0.0,
                                    customerName.trim().ifBlank { null },
                                    customerPhone.trim().ifBlank { null },
                                    notes.ifBlank { null },
                                    false,
                                    null,
                                    null,
                                    finalLoyaltyPhone,
                                    true,
                                    redeemRewardCount
                                )
                                return@Button
                            }
                            when (paymentMethod) {
                                PaymentMethod.CASH -> {
                                    if (parsedCash < effectiveTotal - 0.01) {
                                        validationError = "Cash tendered is less than total"
                                        return@Button
                                    }
                                    onConfirmCheckout(paymentMethod, parsedCash, 0.0, 0.0, null, null, notes.ifBlank { null }, false, null, null, finalLoyaltyPhone, redeemLoyaltyReward, redeemRewardCount)
                                }
                                PaymentMethod.CARD -> {
                                    onConfirmCheckout(paymentMethod, 0.0, effectiveTotal, 0.0, null, null, notes.ifBlank { null }, false, null, null, finalLoyaltyPhone, redeemLoyaltyReward, redeemRewardCount)
                                }
                                PaymentMethod.QR_EWALLET -> {
                                    onConfirmCheckout(paymentMethod, 0.0, 0.0, 0.0, null, null, notes.ifBlank { null }, false, null, effectiveQrWalletName, finalLoyaltyPhone, redeemLoyaltyReward, redeemRewardCount)
                                }
                                PaymentMethod.SPLIT -> {
                                    if (parsedCash < 0.0 || parsedCard < 0.0 || parsedCredit < 0.0) {
                                        validationError = "Split amounts cannot be negative"
                                        return@Button
                                    }
                                    if (kotlin.math.abs(parsedCash + parsedCard + parsedCredit - effectiveTotal) > 0.05) {
                                        validationError = "Cash + Card + Credit must equal ${SupportedLocales.formatMoney(effectiveTotal, currency)}"
                                        return@Button
                                    }
                                    if (parsedCredit > 0.005) {
                                        if (customerName.isBlank() || customerPhone.isBlank()) {
                                            validationError = "Customer Name and Mobile Number are required when Credit (Utang) is included"
                                            return@Button
                                        }
                                        if (autoSendSms && !SmsHelper.hasSendSmsPermission(context)) {
                                            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                                        } else {
                                            onConfirmCheckout(
                                                paymentMethod,
                                                parsedCash,
                                                parsedCard,
                                                parsedCredit,
                                                customerName.trim(),
                                                customerPhone.trim(),
                                                notes.ifBlank { null },
                                                autoSendSms,
                                                parsedDueDateMs,
                                                null,
                                                finalLoyaltyPhone,
                                                redeemLoyaltyReward,
                                                redeemRewardCount
                                            )
                                        }
                                    } else {
                                        onConfirmCheckout(paymentMethod, parsedCash, parsedCard, 0.0, null, null, notes.ifBlank { null }, false, null, null, finalLoyaltyPhone, redeemLoyaltyReward, redeemRewardCount)
                                    }
                                }
                                PaymentMethod.CREDIT -> {
                                    if (customerName.isBlank() || customerPhone.isBlank()) {
                                        validationError = "Customer Name and Mobile Number are required for Credit"
                                        return@Button
                                    }
                                    if (autoSendSms && !SmsHelper.hasSendSmsPermission(context)) {
                                        smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                                    } else {
                                        onConfirmCheckout(
                                            paymentMethod,
                                            0.0,
                                            0.0,
                                            effectiveTotal,
                                            customerName.trim(),
                                            customerPhone.trim(),
                                            notes.ifBlank { null },
                                            autoSendSms,
                                            parsedDueDateMs,
                                            null,
                                            finalLoyaltyPhone,
                                            redeemLoyaltyReward,
                                            redeemRewardCount
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(0.6f)
                            .height(48.dp)
                            .testTag("confirm_complete_sale_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SuccessGreen,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (paymentMethod == PaymentMethod.QR_EWALLET) strings.markAsPaid else strings.completeSale,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }

    if (showFullScreenQr && activeQrWallet != null) {
        FullScreenQrPaymentDialog(
            storeName = settings.storeName,
            wallet = activeQrWallet,
            amountFormatted = SupportedLocales.formatMoney(effectiveTotal, currency),
            strings = strings,
            onDismiss = { showFullScreenQr = false },
            onMarkAsPaid = {
                showFullScreenQr = false
                onConfirmCheckout(
                    PaymentMethod.QR_EWALLET,
                    0.0,
                    0.0,
                    0.0,
                    null,
                    null,
                    notes.ifBlank { null },
                    false,
                    null,
                    activeQrWallet.name,
                    effectiveLoyaltyPhone.ifBlank { null },
                    redeemLoyaltyReward,
                    redeemRewardCount
                )
            }
        )
    }
}

@Composable
private fun FullScreenQrPaymentDialog(
    storeName: String,
    wallet: QrWalletConfig,
    amountFormatted: String,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onMarkAsPaid: () -> Unit
) {
    val qrBitmap = remember(wallet.imageBase64) {
        QrImageCodec.decodeBase64ToBitmap(wallet.imageBase64)?.asImageBitmap()
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxSize()
                .testTag("qr_fullscreen_dialog")
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 480.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = storeName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color(0xFF0D9488).copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = wallet.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0D9488),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = strings.scanToPay,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = amountFormatted,
                        style = MaterialTheme.typography.displaySmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = SuccessGreen,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("qr_fullscreen_amount")
                    )
                }

                // Pure white scan-safe QR container so cameras scan reliably in Dark & Light Mode
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .padding(vertical = 16.dp)
                        .size(300.dp)
                        .border(2.dp, Color(0xFFE2E8F0), RoundedCornerShape(24.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(18.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (qrBitmap != null) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "${wallet.name} payment QR code",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                Icons.Default.QrCode2,
                                contentDescription = null,
                                tint = Color(0xFF0F172A),
                                modifier = Modifier.size(120.dp)
                            )
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (wallet.accountNote.isNotBlank()) {
                        Text(
                            text = wallet.accountNote,
                            style = MaterialTheme.typography.titleSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }

                    Button(
                        onClick = onMarkAsPaid,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SuccessGreen,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .testTag("qr_fullscreen_mark_paid_button")
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "${strings.markAsPaid} • $amountFormatted",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Back to Checkout")
                    }
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaxInvoiceReceiptDialog(
    sale: SaleEntity,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currency = settings.currencyCode
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 700.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.taxInvoice,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                // Thermal-paper receipt card
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFFFFDF8),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFFD6D3C9), RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = settings.storeName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0B1F3A),
                            textAlign = TextAlign.Center
                        )
                        if (settings.storeAddress.isNotBlank()) {
                            Text(settings.storeAddress, style = MaterialTheme.typography.bodySmall, color = Color(0xFF475569), textAlign = TextAlign.Center)
                        }
                        if (settings.storePhone.isNotBlank()) {
                            Text("Tel: ${settings.storePhone}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF475569))
                        }
                        if (settings.trnNumber.isNotBlank()) {
                            Text("TRN: ${settings.trnNumber}", style = MaterialTheme.typography.bodySmall, fontFamily = JetBrainsMonoFontFamily, color = Color(0xFF334155))
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFCBD5E1))

                        ReceiptPair("Receipt #", sale.receiptNumber)
                        ReceiptPair("Date", fmt.format(Date(sale.timestampMs)))
                        ReceiptPair("Cashier", sale.cashierName)
                        val paymentDisplay = if (sale.paymentMethod == PaymentMethod.QR_EWALLET.name) {
                            "${strings.qrEwallet} (${sale.qrWalletName ?: "QR"})"
                        } else {
                            sale.paymentMethod
                        }
                        ReceiptPair("Payment", paymentDisplay)
                        if (!sale.customerName.isNullOrBlank()) {
                            ReceiptPair("Customer", "${sale.customerName} (${sale.customerPhone.orEmpty()})")
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFCBD5E1))

                        sale.parsedItems.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF0F172A)
                                    )
                                    Text(
                                        text = "${SmsHelper.formatQuantity(item.quantity)} ${item.unit} x ${SupportedLocales.formatMoney(item.unitPrice, currency)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = Color(0xFF64748B)
                                    )
                                }
                                Text(
                                    text = SupportedLocales.formatMoney(item.lineNet, currency),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A)
                                )
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFCBD5E1))

                        ReceiptPair("Subtotal", SupportedLocales.formatMoney(sale.subtotal, currency))
                        val totalDisc = sale.itemDiscountsTotal + sale.orderDiscountAmount
                        if (totalDisc > 0.0) {
                            ReceiptPair("Discount", "-${SupportedLocales.formatMoney(totalDisc, currency)}")
                        }
                        if (sale.loyaltyDiscountAmount > 0.005) {
                            ReceiptPair(strings.loyaltyRewardApplied, "-${SupportedLocales.formatMoney(sale.loyaltyDiscountAmount, currency)}")
                        }
                        ReceiptPair("VAT (${sale.vatRate}%)", SupportedLocales.formatMoney(sale.vatAmount, currency))
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("TOTAL", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFF0B1F3A))
                            Text(
                                SupportedLocales.formatMoney(sale.total, currency),
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF059669)
                            )
                        }
                        if (sale.paymentMethod == PaymentMethod.SPLIT.name) {
                            if (sale.cashPaid > 0.0) {
                                ReceiptPair("Cash Paid", SupportedLocales.formatMoney(sale.cashPaid, currency))
                            }
                            if (sale.cardPaid > 0.0) {
                                ReceiptPair("Card Paid", SupportedLocales.formatMoney(sale.cardPaid, currency))
                            }
                        }
                        if (sale.qrPaid > 0.0) {
                            ReceiptPair("${strings.qrEwallet} (${sale.qrWalletName ?: "QR"})", SupportedLocales.formatMoney(sale.qrPaid, currency))
                        }
                        if (sale.creditAmount > 0.0) {
                            ReceiptPair("Credit (${sale.creditStatus})", SupportedLocales.formatMoney(sale.creditAmount, currency))
                            if (sale.creditPaidAmount > 0.005) {
                                ReceiptPair(strings.balanceDue, SupportedLocales.formatMoney(sale.remainingCreditBalance, currency))
                            }
                            sale.creditDueDateEpochMs?.let { due ->
                                val dFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                                ReceiptPair("Due Date", dFmt.format(Date(due)))
                            }
                        }
                        if (sale.refundedAmount > 0.0) {
                            ReceiptPair("Refunded", "-${SupportedLocales.formatMoney(sale.refundedAmount, currency)}")
                        }
                        if (!sale.loyaltyPhone.isNullOrBlank()) {
                            val loyaltyMode = LoyaltyEngine.parseMode(settings.loyaltyMode)
                            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFCBD5E1))
                            ReceiptPair(strings.customerLoyalty, sale.loyaltyPhone)
                            if (sale.loyaltyRedeemed > 0.005) {
                                ReceiptPair("Redeemed", "-${LoyaltyEngine.formatUnits(sale.loyaltyRedeemed, loyaltyMode, strings)}")
                            }
                            if (sale.loyaltyEarned > 0.005) {
                                ReceiptPair(strings.loyaltyEarnedLabel, "+${LoyaltyEngine.formatUnits(sale.loyaltyEarned, loyaltyMode, strings)}")
                            }
                            sale.loyaltyBalanceAfter?.let { bal ->
                                ReceiptPair(strings.loyaltyBalanceLabel, LoyaltyEngine.formatUnits(bal, loyaltyMode, strings))
                            }
                        }
                    }
                }

                // Thermal Print, System Print, PDF, Share Image actions
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = {
                            val addr = settings.bluetoothPrinterAddress
                            if (addr.isNullOrBlank()) {
                                onStatusMessage("Select a paired Bluetooth printer in Settings first")
                            } else {
                                scope.launch {
                                    val bytes = EscPosPrinter.buildEscPosReceiptBytes(sale, settings)
                                    val res = EscPosPrinter.printOverBluetooth(context, addr, bytes)
                                    res.onSuccess {
                                        onStatusMessage("Sent to thermal printer (${settings.paperWidthMm}mm)")
                                    }.onFailure { err ->
                                        onStatusMessage("BT Print failed: ${err.localizedMessage}")
                                    }
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("${strings.thermalPrint} (${settings.paperWidthMm}mm)")
                    }

                    OutlinedButton(
                        onClick = {
                            ExportHelper.printReceiptWithSystemPrintManager(context, sale, settings)
                        }
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.systemPrint)
                    }

                    OutlinedButton(
                        onClick = {
                            val pdfFile = ExportHelper.writeReceiptPdfFile(context, sale, settings)
                            ExportHelper.shareFile(context, pdfFile, "application/pdf", "Invoice ${sale.receiptNumber}")
                        }
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("PDF")
                    }

                    OutlinedButton(
                        onClick = {
                            val pngFile = ExportHelper.writeReceiptPngFile(context, sale, settings)
                            ExportHelper.shareFile(context, pngFile, "image/png", "Receipt ${sale.receiptNumber}")
                        }
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.shareImage)
                    }
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Done") }
            }
        }
    }
}

@Composable
private fun ReceiptPair(left: String, right: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(left, style = MaterialTheme.typography.labelSmall, color = Color(0xFF475569))
        Text(
            right,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = JetBrainsMonoFontFamily,
            color = Color(0xFF0F172A),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@androidx.annotation.OptIn(ExperimentalGetImage::class)
@Composable
fun CameraBarcodeScannerDialog(
    products: List<ProductEntity>,
    unmatchedBarcode: String?,
    createProductLabel: String = "Create New Product",
    captureOnly: Boolean = false,
    onDismiss: () -> Unit,
    onCodeSubmitted: (String) -> Unit,
    onLinkBarcodeToProduct: (String, String) -> Unit,
    onCreateNewProduct: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var torchOn by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var manualCode by remember { mutableStateOf(unmatchedBarcode.orEmpty()) }
    var detectedStatus by remember { mutableStateOf<String?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var linkSearch by remember { mutableStateOf("") }

    LaunchedEffect(unmatchedBarcode) {
        if (!unmatchedBarcode.isNullOrBlank()) {
            manualCode = unmatchedBarcode
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPerm = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) permLauncher.launch(Manifest.permission.CAMERA)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Barcode Scanner", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    if (hasCameraPerm && cameraRef?.cameraInfo?.hasFlashUnit() == true) {
                        IconButton(onClick = {
                            torchOn = !torchOn
                            cameraRef?.cameraControl?.enableTorch(torchOn)
                        }) {
                            Icon(
                                if (torchOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                                contentDescription = "Toggle flashlight"
                            )
                        }
                    }
                }

                // Live CameraX Preview + On-Device ML Kit Barcode Analyzer
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF0A0F1A)),
                    contentAlignment = Alignment.Center
                ) {
                    if (hasCameraPerm) {
                        val previewView = remember {
                            PreviewView(context).apply {
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                            }
                        }
                        DisposableEffect(lifecycleOwner, hasCameraPerm, captureOnly) {
                            val providerFuture = ProcessCameraProvider.getInstance(context)
                            val mainExecutor = ContextCompat.getMainExecutor(context)
                            val mainHandler = Handler(Looper.getMainLooper())
                            val analysisExecutor = Executors.newSingleThreadExecutor()
                            val barcodeScanner = BarcodeScanning.getClient()
                            val captureDelivered = AtomicBoolean(false)
                            val lastScanTimeMs = AtomicLong(0L)
                            var lastScanValue = ""

                            providerFuture.addListener({
                                try {
                                    val cameraProvider = providerFuture.get()
                                    val preview = Preview.Builder().build().also {
                                        it.surfaceProvider = previewView.surfaceProvider
                                    }
                                    val imageAnalysis = ImageAnalysis.Builder()
                                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                        .build()
                                    imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                                        val mediaImage = imageProxy.image
                                        if (mediaImage == null || (captureOnly && captureDelivered.get())) {
                                            imageProxy.close()
                                            return@setAnalyzer
                                        }
                                        val inputImage = InputImage.fromMediaImage(
                                            mediaImage,
                                            imageProxy.imageInfo.rotationDegrees
                                        )
                                        barcodeScanner.process(inputImage)
                                            .addOnSuccessListener { barcodes ->
                                                val raw = barcodes
                                                    .firstOrNull { !it.rawValue.isNullOrBlank() }
                                                    ?.rawValue
                                                    ?.trim()
                                                if (!raw.isNullOrBlank()) {
                                                    val now = System.currentTimeMillis()
                                                    val isDuplicate = raw == lastScanValue && (now - lastScanTimeMs.get()) < 1800L
                                                    if (!isDuplicate) {
                                                        if (captureOnly && !captureDelivered.compareAndSet(false, true)) {
                                                            return@addOnSuccessListener
                                                        }
                                                        lastScanValue = raw
                                                        lastScanTimeMs.set(now)
                                                        mainHandler.post {
                                                            manualCode = raw
                                                            detectedStatus = "Scanned: $raw"
                                                            onCodeSubmitted(raw)
                                                        }
                                                    }
                                                }
                                            }
                                            .addOnCompleteListener {
                                                imageProxy.close()
                                            }
                                    }

                                    val selector = when {
                                        cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ->
                                            CameraSelector.DEFAULT_BACK_CAMERA
                                        cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
                                            CameraSelector.DEFAULT_FRONT_CAMERA
                                        else -> CameraSelector.DEFAULT_BACK_CAMERA
                                    }
                                    cameraProvider.unbindAll()
                                    cameraRef = cameraProvider.bindToLifecycle(
                                        lifecycleOwner,
                                        selector,
                                        preview,
                                        imageAnalysis
                                    )
                                    cameraError = null
                                } catch (e: Exception) {
                                    cameraError = e.localizedMessage ?: "Camera unavailable — type barcode below"
                                }
                            }, mainExecutor)

                            onDispose {
                                try {
                                    if (providerFuture.isDone) {
                                        providerFuture.get().unbindAll()
                                    }
                                } catch (_: Exception) {
                                }
                                try {
                                    barcodeScanner.close()
                                } catch (_: Exception) {
                                }
                                analysisExecutor.shutdown()
                            }
                        }
                        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                        // Viewfinder targeting frame
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.78f)
                                .height(104.dp)
                                .border(2.dp, SuccessGreen, RoundedCornerShape(12.dp))
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.72f)
                                .height(2.dp)
                                .background(DangerRed.copy(alpha = 0.85f))
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color.Black.copy(alpha = 0.65f),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 8.dp)
                        ) {
                            Text(
                                text = cameraError ?: detectedStatus ?: "Point camera at barcode",
                                color = if (detectedStatus != null) SuccessGreen else Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                            Text("Camera permission needed for live barcode scanner", color = Color.White, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                                Text("Allow Camera")
                            }
                        }
                    }
                }

                // Manual / USB / Bluetooth Barcode Entry
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualCode,
                        onValueChange = { manualCode = it },
                        label = { Text("Enter or scan barcode / SKU") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (manualCode.isNotBlank()) onCodeSubmitted(manualCode.trim())
                        }),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("manual_barcode_input")
                    )
                    Button(
                        onClick = { if (manualCode.isNotBlank()) onCodeSubmitted(manualCode.trim()) },
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("manual_barcode_submit_button")
                    ) { Text(if (captureOnly) "Use" else "Find") }
                }

                // Fallback Product Linking when barcode is not matched
                if (!captureOnly && !unmatchedBarcode.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = WarningAmber.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Barcode \"$unmatchedBarcode\" not found:",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = WarningAmber
                            )
                            if (onCreateNewProduct != null) {
                                Button(
                                    onClick = {
                                        onCreateNewProduct(unmatchedBarcode)
                                        onDismiss()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = SuccessGreen,
                                        contentColor = Color.White
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("scanner_create_new_product_button")
                                ) {
                                    Text(createProductLabel, fontWeight = FontWeight.Bold)
                                }
                            }
                            OutlinedTextField(
                                value = linkSearch,
                                onValueChange = { linkSearch = it },
                                placeholder = { Text("Filter product to link...") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            val linkCandidates = products.filter {
                                linkSearch.isBlank() || it.name.contains(linkSearch, ignoreCase = true)
                            }.take(6)
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 140.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(linkCandidates, key = { it.id }) { prod ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .clickable {
                                                onLinkBarcodeToProduct(prod.id, unmatchedBarcode)
                                                onDismiss()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(prod.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Icon(Icons.Default.Link, contentDescription = "Link", tint = SuccessGreen, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) { Text("Close") }
            }
        }
    }
}
