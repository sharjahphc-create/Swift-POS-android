package com.example.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CreditStatus
import com.example.data.model.PosCalculations
import com.example.data.model.SaleStatus
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.CreditPurple
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HistoryFilter { ALL, UNPAID_CREDIT, OVERDUE, PAID_CREDIT, QR_EWALLET, CASH_CARD, REFUNDED }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(
    sales: List<SaleEntity>,
    creditPayments: List<CreditPaymentEntity> = emptyList(),
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onOpenReceipt: (SaleEntity) -> Unit,
    onResendCreditSms: (SaleEntity) -> Unit,
    onMarkCreditPaid: (SaleEntity, Boolean) -> Unit,
    onRecordPartialCreditPayment: (SaleEntity, Double, Boolean, String?) -> Unit = { s, _, viaCard, _ -> onMarkCreditPaid(s, viaCard) },
    onOpenCustomerLedger: (String?) -> Unit = {},
    onProcessRefund: (SaleEntity, Map<String, Double>) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(HistoryFilter.ALL) }
    var paymentDialogSaleId by remember { mutableStateOf<String?>(null) }
    var refundingSale by remember { mutableStateOf<SaleEntity?>(null) }

    val activePaymentSale = remember(sales, paymentDialogSaleId) {
        paymentDialogSaleId?.let { id -> sales.firstOrNull { it.id == id } }
    }
    val paymentsBySaleId = remember(creditPayments) { creditPayments.groupBy { it.saleId } }

    val filtered = remember(sales, searchQuery, filter) {
        val q = searchQuery.trim().lowercase(Locale.US)
        val now = System.currentTimeMillis()
        sales.filter { s ->
            val qMatch = q.isEmpty() ||
                s.receiptNumber.lowercase(Locale.US).contains(q) ||
                s.customerName.orEmpty().lowercase(Locale.US).contains(q) ||
                s.customerPhone.orEmpty().lowercase(Locale.US).contains(q) ||
                s.cashierName.lowercase(Locale.US).contains(q) ||
                s.qrWalletName.orEmpty().lowercase(Locale.US).contains(q)
            val fMatch = when (filter) {
                HistoryFilter.ALL -> true
                HistoryFilter.UNPAID_CREDIT -> s.creditStatus == CreditStatus.UNPAID.name
                HistoryFilter.OVERDUE -> s.isCreditOverdue(now)
                HistoryFilter.PAID_CREDIT -> s.creditStatus == CreditStatus.PAID.name
                HistoryFilter.QR_EWALLET -> s.paymentMethod == "QR_EWALLET" || s.qrPaid > 0.0
                HistoryFilter.CASH_CARD -> s.cashPaid > 0.0 || s.cardPaid > 0.0
                HistoryFilter.REFUNDED -> s.status != SaleStatus.COMPLETED.name
            }
            qMatch && fMatch
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search receipt #, customer, mobile, cashier...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { onOpenCustomerLedger(null) },
                colors = ButtonDefaults.buttonColors(containerColor = CreditPurple, contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                modifier = Modifier
                    .heightIn(min = 52.dp)
                    .testTag("open_customer_ledger_button")
            ) {
                Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(strings.utangLedger, maxLines = 1, style = MaterialTheme.typography.labelLarge)
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FilterChip(
                selected = filter == HistoryFilter.ALL,
                onClick = { filter = HistoryFilter.ALL },
                label = { Text("${strings.allCategories} (${sales.size})") }
            )
            FilterChip(
                selected = filter == HistoryFilter.UNPAID_CREDIT,
                onClick = { filter = HistoryFilter.UNPAID_CREDIT },
                label = {
                    val count = sales.count { it.creditStatus == CreditStatus.UNPAID.name }
                    Text("${strings.unpaidCredit} ($count)")
                },
                modifier = Modifier.testTag("history_unpaid_credit_filter")
            )
            FilterChip(
                selected = filter == HistoryFilter.OVERDUE,
                onClick = { filter = HistoryFilter.OVERDUE },
                leadingIcon = {
                    val overdueCount = sales.count { it.isCreditOverdue() }
                    if (overdueCount > 0) {
                        Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(15.dp), tint = DangerRed)
                    }
                },
                label = {
                    val count = sales.count { it.isCreditOverdue() }
                    Text("${strings.overdue} ($count)")
                },
                modifier = Modifier.testTag("history_overdue_filter")
            )
            FilterChip(
                selected = filter == HistoryFilter.PAID_CREDIT,
                onClick = { filter = HistoryFilter.PAID_CREDIT },
                label = { Text(strings.paidCredit) }
            )
            FilterChip(
                selected = filter == HistoryFilter.QR_EWALLET,
                onClick = { filter = HistoryFilter.QR_EWALLET },
                label = { Text(strings.qrEwallet) },
                modifier = Modifier.testTag("history_qr_ewallet_filter")
            )
            FilterChip(
                selected = filter == HistoryFilter.CASH_CARD,
                onClick = { filter = HistoryFilter.CASH_CARD },
                label = { Text("Cash / Card") }
            )
            FilterChip(
                selected = filter == HistoryFilter.REFUNDED,
                onClick = { filter = HistoryFilter.REFUNDED },
                label = { Text("Refunded") }
            )
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                    Spacer(Modifier.height(6.dp))
                    Text("No transactions found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                items(filtered, key = { it.id }) { sale ->
                    HistorySaleCard(
                        sale = sale,
                        paymentCount = paymentsBySaleId[sale.id]?.size ?: 0,
                        currencyCode = settings.currencyCode,
                        strings = strings,
                        onOpenReceipt = { onOpenReceipt(sale) },
                        onResendSms = { onResendCreditSms(sale) },
                        onOpenPaymentOrHistory = { paymentDialogSaleId = sale.id },
                        onOpenCustomerLedger = {
                            val key = PosCalculations.normalizeCustomerKey(sale.customerName, sale.customerPhone)
                            onOpenCustomerLedger(if (key == "unknown") null else key)
                        },
                        onRefund = { refundingSale = sale }
                    )
                }
            }
        }
    }

    // Partial / Full Credit Payment & Payment History Dialog
    activePaymentSale?.let { sale ->
        PartialPaymentAndHistoryDialog(
            sale = sale,
            salePayments = paymentsBySaleId[sale.id].orEmpty(),
            currencyCode = settings.currencyCode,
            strings = strings,
            onDismiss = { paymentDialogSaleId = null },
            onRecordPayment = { amount, paidViaCard, note ->
                onRecordPartialCreditPayment(sale, amount, paidViaCard, note)
            }
        )
    }

    // Full / Partial Refund Dialog
    refundingSale?.let { sale ->
        RefundDialog(
            sale = sale,
            currencyCode = settings.currencyCode,
            onDismiss = { refundingSale = null },
            onConfirmRefund = { qtyMap ->
                onProcessRefund(sale, qtyMap)
                refundingSale = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistorySaleCard(
    sale: SaleEntity,
    paymentCount: Int,
    currencyCode: String,
    strings: AppStrings,
    onOpenReceipt: () -> Unit,
    onResendSms: () -> Unit,
    onOpenPaymentOrHistory: () -> Unit,
    onOpenCustomerLedger: () -> Unit,
    onRefund: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val itemsSummary = remember(sale.itemsJson) {
        sale.parsedItems.joinToString(", ") { "${it.name} (${SmsHelper.formatQuantity(it.quantity)} ${it.unit})" }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sale.receiptNumber,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${fmt.format(Date(sale.timestampMs))} • ${sale.cashierName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = SupportedLocales.formatMoney(sale.total, currencyCode),
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (sale.refundedAmount > 0.0) {
                        Text(
                            text = "Refunded: -${SupportedLocales.formatMoney(sale.refundedAmount, currencyCode)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = DangerRed
                        )
                    }
                }
            }

            // Status Badges
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val pmColor = when (sale.paymentMethod) {
                    "CREDIT" -> CreditPurple
                    "QR_EWALLET" -> Color(0xFF0D9488)
                    else -> MaterialTheme.colorScheme.secondary
                }
                val pmLabel = if (sale.paymentMethod == "QR_EWALLET") {
                    "${strings.qrEwallet}${sale.qrWalletName?.let { " • $it" }.orEmpty()}"
                } else {
                    sale.paymentMethod
                }
                Surface(shape = RoundedCornerShape(6.dp), color = pmColor.copy(alpha = 0.14f)) {
                    Text(
                        text = pmLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = pmColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                if (sale.creditStatus == CreditStatus.UNPAID.name) {
                    Surface(shape = RoundedCornerShape(6.dp), color = DangerRed.copy(alpha = 0.15f)) {
                        Text(
                            text = strings.unpaidCredit,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = DangerRed,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                } else if (sale.creditStatus == CreditStatus.PAID.name) {
                    Surface(shape = RoundedCornerShape(6.dp), color = SuccessGreen.copy(alpha = 0.15f)) {
                        Text(
                            text = strings.paidCredit,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = SuccessGreen,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                if (sale.isCreditOverdue()) {
                    Surface(shape = RoundedCornerShape(6.dp), color = DangerRed) {
                        Text(
                            text = strings.overdue,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                sale.creditDueDateEpochMs?.let { due ->
                    if (sale.creditAmount > 0.0) {
                        val overdue = sale.isCreditOverdue()
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = (if (overdue) DangerRed else WarningAmber).copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "Due ${dateFmt.format(Date(due))}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (overdue) DangerRed else WarningAmber,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
                if (sale.status != SaleStatus.COMPLETED.name) {
                    Surface(shape = RoundedCornerShape(6.dp), color = WarningAmber.copy(alpha = 0.16f)) {
                        Text(
                            text = sale.status.replace("_", " "),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = WarningAmber,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (sale.paymentMethod == "SPLIT") {
                val breakdown = buildList {
                    if (sale.cashPaid > 0.0) add("${strings.cash}: ${SupportedLocales.formatMoney(sale.cashPaid, currencyCode)}")
                    if (sale.cardPaid > 0.0) add("${strings.card}: ${SupportedLocales.formatMoney(sale.cardPaid, currencyCode)}")
                    if (sale.creditAmount > 0.0) add("${strings.creditUtang}: ${SupportedLocales.formatMoney(sale.creditAmount, currencyCode)}")
                }.joinToString(" • ")
                if (breakdown.isNotBlank()) {
                    Text(
                        text = breakdown,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (sale.creditAmount > 0.0 && sale.creditPaidAmount > 0.005) {
                Text(
                    text = "Paid: ${SupportedLocales.formatMoney(sale.creditPaidAmount, currencyCode)} • ${strings.balanceDue}: ${SupportedLocales.formatMoney(sale.remainingCreditBalance, currencyCode)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    color = if (sale.remainingCreditBalance > 0.005) DangerRed else SuccessGreen
                )
            }

            if (!sale.customerName.isNullOrBlank()) {
                Text(
                    text = "Customer: ${sale.customerName} (${sale.customerPhone.orEmpty()})",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = CreditPurple,
                    modifier = Modifier.clickable { onOpenCustomerLedger() }
                )
            }

            Text(
                text = itemsSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            HorizontalDivider()

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenReceipt,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Receipt", style = MaterialTheme.typography.labelSmall)
                }

                if (sale.creditAmount > 0.0 && !sale.customerPhone.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = onResendSms,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(15.dp), tint = CreditPurple)
                        Spacer(Modifier.width(4.dp))
                        Text(strings.resendSms, style = MaterialTheme.typography.labelSmall)
                    }
                }

                if (sale.creditStatus == CreditStatus.UNPAID.name && sale.status != SaleStatus.REFUNDED.name) {
                    Button(
                        onClick = onOpenPaymentOrHistory,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = Color.White),
                        modifier = Modifier.testTag("history_record_payment_${sale.id}")
                    ) {
                        Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (paymentCount > 0) "${strings.recordPayment} ($paymentCount)" else strings.recordPayment,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                } else if (sale.creditAmount > 0.0 && paymentCount > 0) {
                    OutlinedButton(
                        onClick = onOpenPaymentOrHistory,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(15.dp), tint = CreditPurple)
                        Spacer(Modifier.width(4.dp))
                        Text("${strings.paymentHistory} ($paymentCount)", style = MaterialTheme.typography.labelSmall)
                    }
                }

                if (sale.status != SaleStatus.REFUNDED.name) {
                    OutlinedButton(
                        onClick = onRefund,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.Replay, contentDescription = null, modifier = Modifier.size(15.dp), tint = DangerRed)
                        Spacer(Modifier.width(4.dp))
                        Text(strings.refund, style = MaterialTheme.typography.labelSmall, color = DangerRed)
                    }
                }
            }
        }
    }
}

@Composable
private fun RefundDialog(
    sale: SaleEntity,
    currencyCode: String,
    onDismiss: () -> Unit,
    onConfirmRefund: (Map<String, Double>) -> Unit
) {
    val items = remember(sale.itemsJson) { sale.parsedItems }
    val refundMap = remember {
        mutableStateMapOf<String, Double>().apply {
            items.forEachIndexed { index, item ->
                put(PosCalculations.refundLineKey(item.productId, index), 0.0)
            }
        }
    }
    val refundTotal = PosCalculations.calculateRefundAmount(items, refundMap.toMap(), sale.vatRate)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Refund ${sale.receiptNumber}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Select quantities to refund (stock will be automatically restored to original batches):",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = {
                        items.forEachIndexed { index, item ->
                            refundMap[PosCalculations.refundLineKey(item.productId, index)] = item.remainingRefundableQty
                        }
                    }
                ) { Text("Select All (Full Refund)") }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(
                        items = items,
                        key = { index, item -> PosCalculations.refundLineKey(item.productId, index) }
                    ) { index, item ->
                        val lineKey = PosCalculations.refundLineKey(item.productId, index)
                        val maxQty = item.remainingRefundableQty
                        val currentQty = refundMap[lineKey] ?: 0.0
                        val hasDuplicateProduct = items.count { it.productId == item.productId } > 1
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val priceSuffix = if (hasDuplicateProduct) {
                                        val effectiveUnit = if (item.quantity > 0.0) item.lineNet / item.quantity else item.unitPrice
                                        " • ${SupportedLocales.formatMoney(effectiveUnit, currencyCode)}/${item.unit}"
                                    } else {
                                        ""
                                    }
                                    Text(
                                        "Max refundable: ${SmsHelper.formatQuantity(maxQty)} ${item.unit}$priceSuffix",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { refundMap[lineKey] = (currentQty - 1.0).coerceAtLeast(0.0) },
                                        enabled = currentQty > 0.0
                                    ) { Icon(Icons.Default.Remove, contentDescription = "Less") }
                                    Text(
                                        SmsHelper.formatQuantity(currentQty),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold
                                    )
                                    IconButton(
                                        onClick = { refundMap[lineKey] = (currentQty + 1.0).coerceAtMost(maxQty) },
                                        enabled = currentQty < maxQty
                                    ) { Icon(Icons.Default.Add, contentDescription = "More") }
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Refund Total (incl. VAT)", fontWeight = FontWeight.Bold)
                    Text(
                        SupportedLocales.formatMoney(refundTotal, currencyCode),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = DangerRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmRefund(refundMap.toMap()) },
                enabled = refundTotal > 0.0,
                colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White)
            ) { Text("Process Refund") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
