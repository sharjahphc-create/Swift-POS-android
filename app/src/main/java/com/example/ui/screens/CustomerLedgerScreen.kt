package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PictureAsPdf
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CreditStatus
import com.example.data.model.CustomerLedgerAccount
import com.example.data.model.CustomerLedgerEntry
import com.example.data.model.LedgerEntryType
import com.example.data.model.PosCalculations
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.CreditPurple
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.ExportHelper
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class LedgerFilter { ALL, UNPAID, OVERDUE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomerLedgerScreen(
    accounts: List<CustomerLedgerAccount>,
    sales: List<SaleEntity>,
    payments: List<CreditPaymentEntity>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    initialCustomerKey: String?,
    onBack: () -> Unit,
    onRecordCustomerPayment: (customerKey: String, amount: Double, paidViaCard: Boolean, notes: String?) -> Unit,
    onSaveCreditLimit: (customerKey: String, name: String, phone: String, limit: Double?, blockWhenExceeded: Boolean) -> Unit,
    onSendSmsReminder: (phone: String, message: String) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(LedgerFilter.ALL) }
    var selectedKey by remember(initialCustomerKey) { mutableStateOf(initialCustomerKey) }
    var paymentTarget by remember { mutableStateOf<CustomerLedgerAccount?>(null) }
    var limitTarget by remember { mutableStateOf<CustomerLedgerAccount?>(null) }

    val filteredAccounts = remember(accounts, searchQuery, filter) {
        val q = searchQuery.trim().lowercase(Locale.US)
        accounts.filter { acct ->
            val qMatch = q.isEmpty() ||
                acct.customerName.lowercase(Locale.US).contains(q) ||
                acct.customerPhone.lowercase(Locale.US).contains(q)
            val fMatch = when (filter) {
                LedgerFilter.ALL -> true
                LedgerFilter.UNPAID -> acct.currentBalance > 0.005
                LedgerFilter.OVERDUE -> acct.isOverdue
            }
            qMatch && fMatch
        }
    }

    val selectedAccount = remember(accounts, selectedKey) {
        selectedKey?.let { key -> accounts.firstOrNull { it.customerKey == key } }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideTablet = maxWidth >= 840.dp

        LaunchedEffect(isWideTablet, filteredAccounts) {
            if (isWideTablet && selectedKey == null && filteredAccounts.isNotEmpty()) {
                selectedKey = filteredAccounts.first().customerKey
            }
        }

        BackHandler {
            if (!isWideTablet && selectedAccount != null) {
                selectedKey = null
            } else {
                onBack()
            }
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Sub-screen Header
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (!isWideTablet && selectedAccount != null) {
                                selectedKey = null
                            } else {
                                onBack()
                            }
                        },
                        modifier = Modifier.testTag("ledger_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (!isWideTablet && selectedAccount != null) {
                                selectedAccount.customerName
                            } else {
                                strings.utangLedger
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val totalOwed = remember(accounts) { accounts.sumOf { it.currentBalance } }
                        val overdueCount = remember(accounts) { accounts.count { it.isOverdue } }
                        Text(
                            text = "${strings.balanceDue}: ${SupportedLocales.formatMoney(totalOwed, settings.currencyCode)} • ${strings.overdue}: $overdueCount",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (overdueCount > 0) DangerRed else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            HorizontalDivider()

            if (isWideTablet) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.weight(0.42f).fillMaxHeight()) {
                        CustomerLedgerListPane(
                            accounts = filteredAccounts,
                            allAccounts = accounts,
                            selectedKey = selectedAccount?.customerKey,
                            searchQuery = searchQuery,
                            onSearchChange = { searchQuery = it },
                            filter = filter,
                            onFilterChange = { filter = it },
                            settings = settings,
                            strings = strings,
                            onSelectAccount = { selectedKey = it.customerKey },
                            onSendQuickReminder = { acct ->
                                val msg = SmsHelper.buildOverdueCustomerReminder(
                                    settings = settings,
                                    customerName = acct.customerName,
                                    unpaidBalance = acct.currentBalance,
                                    overdueAmount = acct.overdueAmount,
                                    earliestDueDateMs = acct.earliestOverdueDueDateMs
                                )
                                onSendSmsReminder(acct.customerPhone, msg)
                            }
                        )
                    }
                    VerticalDivider()
                    Box(modifier = Modifier.weight(0.58f).fillMaxHeight()) {
                        if (selectedAccount != null) {
                            CustomerLedgerDetailPane(
                                account = selectedAccount,
                                sales = sales,
                                payments = payments,
                                settings = settings,
                                strings = strings,
                                onOpenPaymentDialog = { paymentTarget = selectedAccount },
                                onOpenLimitDialog = { limitTarget = selectedAccount },
                                onSendSmsReminder = {
                                    val msg = SmsHelper.buildOverdueCustomerReminder(
                                        settings = settings,
                                        customerName = selectedAccount.customerName,
                                        unpaidBalance = selectedAccount.currentBalance,
                                        overdueAmount = selectedAccount.overdueAmount,
                                        earliestDueDateMs = selectedAccount.earliestOverdueDueDateMs
                                    )
                                    onSendSmsReminder(selectedAccount.customerPhone, msg)
                                }
                            )
                        } else {
                            EmptyLedgerDetailPlaceholder(strings)
                        }
                    }
                }
            } else {
                if (selectedAccount != null) {
                    CustomerLedgerDetailPane(
                        account = selectedAccount,
                        sales = sales,
                        payments = payments,
                        settings = settings,
                        strings = strings,
                        onOpenPaymentDialog = { paymentTarget = selectedAccount },
                        onOpenLimitDialog = { limitTarget = selectedAccount },
                        onSendSmsReminder = {
                            val msg = SmsHelper.buildOverdueCustomerReminder(
                                settings = settings,
                                customerName = selectedAccount.customerName,
                                unpaidBalance = selectedAccount.currentBalance,
                                overdueAmount = selectedAccount.overdueAmount,
                                earliestDueDateMs = selectedAccount.earliestOverdueDueDateMs
                            )
                            onSendSmsReminder(selectedAccount.customerPhone, msg)
                        }
                    )
                } else {
                    CustomerLedgerListPane(
                        accounts = filteredAccounts,
                        allAccounts = accounts,
                        selectedKey = null,
                        searchQuery = searchQuery,
                        onSearchChange = { searchQuery = it },
                        filter = filter,
                        onFilterChange = { filter = it },
                        settings = settings,
                        strings = strings,
                        onSelectAccount = { selectedKey = it.customerKey },
                        onSendQuickReminder = { acct ->
                            val msg = SmsHelper.buildOverdueCustomerReminder(
                                settings = settings,
                                customerName = acct.customerName,
                                unpaidBalance = acct.currentBalance,
                                overdueAmount = acct.overdueAmount,
                                earliestDueDateMs = acct.earliestOverdueDueDateMs
                            )
                            onSendSmsReminder(acct.customerPhone, msg)
                        }
                    )
                }
            }
        }
    }

    paymentTarget?.let { acct ->
        RecordCustomerPaymentDialog(
            account = acct,
            currencyCode = settings.currencyCode,
            strings = strings,
            onDismiss = { paymentTarget = null },
            onConfirm = { amount, paidViaCard, note ->
                onRecordCustomerPayment(acct.customerKey, amount, paidViaCard, note)
                paymentTarget = null
            }
        )
    }

    limitTarget?.let { acct ->
        EditCreditLimitDialog(
            account = acct,
            currencyCode = settings.currencyCode,
            strings = strings,
            onDismiss = { limitTarget = null },
            onConfirm = { limit, block ->
                onSaveCreditLimit(acct.customerKey, acct.customerName, acct.customerPhone, limit, block)
                limitTarget = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomerLedgerListPane(
    accounts: List<CustomerLedgerAccount>,
    allAccounts: List<CustomerLedgerAccount>,
    selectedKey: String?,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    filter: LedgerFilter,
    onFilterChange: (LedgerFilter) -> Unit,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onSelectAccount: (CustomerLedgerAccount) -> Unit,
    onSendQuickReminder: (CustomerLedgerAccount) -> Unit
) {
    val overdueCount = remember(allAccounts) { allAccounts.count { it.isOverdue } }
    val unpaidCount = remember(allAccounts) { allAccounts.count { it.currentBalance > 0.005 } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            placeholder = { Text("Search customer name or mobile...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("ledger_search_input")
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = filter == LedgerFilter.ALL,
                onClick = { onFilterChange(LedgerFilter.ALL) },
                label = { Text("${strings.allCategories} (${allAccounts.size})") }
            )
            FilterChip(
                selected = filter == LedgerFilter.UNPAID,
                onClick = { onFilterChange(LedgerFilter.UNPAID) },
                label = { Text("${strings.unpaidCredit} ($unpaidCount)") }
            )
            FilterChip(
                selected = filter == LedgerFilter.OVERDUE,
                onClick = { onFilterChange(LedgerFilter.OVERDUE) },
                leadingIcon = if (overdueCount > 0) {
                    { Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(16.dp), tint = DangerRed) }
                } else null,
                label = { Text("${strings.overdue} ($overdueCount)") },
                modifier = Modifier.testTag("ledger_overdue_filter")
            )
        }

        if (accounts.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = Icons.Default.AccountBalanceWallet,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    )
                    Text("No credit customers found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                items(accounts, key = { it.customerKey }) { acct ->
                    val isSelected = acct.customerKey == selectedKey
                    val borderColor = when {
                        isSelected -> MaterialTheme.colorScheme.primary
                        acct.isOverdue -> DangerRed.copy(alpha = 0.55f)
                        else -> MaterialTheme.colorScheme.outlineVariant
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
                        tonalElevation = if (isSelected) 2.dp else 1.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(if (isSelected) 2.dp else 1.dp, borderColor, RoundedCornerShape(16.dp))
                            .clickable { onSelectAccount(acct) }
                            .testTag("ledger_customer_card_${acct.customerKey}")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = acct.customerName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (acct.customerPhone.isNotBlank()) {
                                        Text(
                                            text = acct.customerPhone,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = SupportedLocales.formatMoney(acct.currentBalance, settings.currencyCode),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = if (acct.currentBalance > 0.005) DangerRed else SuccessGreen
                                    )
                                    Text(
                                        text = if (acct.currentBalance > 0.005) "${acct.unpaidSalesCount} unpaid" else "Settled",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (acct.currentBalance > 0.005) DangerRed else SuccessGreen
                                    )
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (acct.isOverdue) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = DangerRed.copy(alpha = 0.15f)) {
                                        Text(
                                            text = "${strings.overdue}: ${SupportedLocales.formatMoney(acct.overdueAmount, settings.currencyCode)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = DangerRed,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                acct.creditLimit?.let { limit ->
                                    val ratio = (acct.currentBalance / limit).toFloat().coerceIn(0f, 1.5f)
                                    val limitColor = when {
                                        ratio > 1f -> DangerRed
                                        ratio >= 0.8f -> WarningAmber
                                        else -> CreditPurple
                                    }
                                    Surface(shape = RoundedCornerShape(6.dp), color = limitColor.copy(alpha = 0.14f)) {
                                        Text(
                                            text = "Limit: ${SupportedLocales.formatMoney(limit, settings.currencyCode)}" +
                                                if (acct.blockWhenExceeded) " (Block)" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = limitColor,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }

                            if (acct.isOverdue && acct.customerPhone.isNotBlank()) {
                                OutlinedButton(
                                    onClick = { onSendQuickReminder(acct) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp)
                                        .testTag("ledger_quick_sms_${acct.customerKey}")
                                ) {
                                    Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(16.dp), tint = DangerRed)
                                    Spacer(Modifier.width(6.dp))
                                    Text(strings.sendOverdueReminder, style = MaterialTheme.typography.labelMedium, color = DangerRed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomerLedgerDetailPane(
    account: CustomerLedgerAccount,
    sales: List<SaleEntity>,
    payments: List<CreditPaymentEntity>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onOpenPaymentDialog: () -> Unit,
    onOpenLimitDialog: () -> Unit,
    onSendSmsReminder: () -> Unit
) {
    val context = LocalContext.current
    val currency = settings.currencyCode
    val entries = remember(account.customerKey, sales, payments) {
        PosCalculations.buildCustomerLedgerEntries(account.customerKey, sales, payments)
    }
    val dateTimeFmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        // Customer Summary Card
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = account.customerName,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            if (account.customerPhone.isNotBlank()) {
                                Text(
                                    text = account.customerPhone,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = strings.balanceDue,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = SupportedLocales.formatMoney(account.currentBalance, currency),
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = if (account.currentBalance > 0.005) DangerRed else SuccessGreen
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Total Credit: ${SupportedLocales.formatMoney(account.totalCreditAmount, currency)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Paid: ${SupportedLocales.formatMoney(account.totalPaidAmount, currency)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = SuccessGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    // Credit Limit Progress Bar
                    account.creditLimit?.let { limit ->
                        val progress = (account.currentBalance / limit).toFloat().coerceIn(0f, 1f)
                        val exceeded = account.currentBalance > limit + 0.005
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${strings.creditLimitLabel}: ${SupportedLocales.formatMoney(limit, currency)}" +
                                        if (account.blockWhenExceeded) " • Block" else " • Warn",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (exceeded) DangerRed else CreditPurple
                                )
                                Text(
                                    text = "${((account.currentBalance / limit) * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = if (exceeded) DangerRed else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            LinearProgressIndicator(
                                progress = { progress },
                                color = if (exceeded) DangerRed else if (progress >= 0.8f) WarningAmber else CreditPurple,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(6.dp))
                            )
                        }
                    }

                    if (account.isOverdue) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = DangerRed.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = DangerRed, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "${strings.overdue}: ${SupportedLocales.formatMoney(account.overdueAmount, currency)}" +
                                        (account.earliestOverdueDueDateMs?.let { " (since ${dateFmt.format(Date(it))})" }.orEmpty()),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = DangerRed
                                )
                            }
                        }
                    }

                    HorizontalDivider()

                    // Primary Actions (large touch targets for shop owners)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = onOpenPaymentDialog,
                            enabled = account.currentBalance > 0.005,
                            colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = Color.White),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ledger_record_payment_button")
                        ) {
                            Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.recordPayment, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = onOpenLimitDialog,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ledger_edit_limit_button")
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(strings.creditLimitLabel)
                        }

                        if (account.customerPhone.isNotBlank() && account.currentBalance > 0.005) {
                            OutlinedButton(
                                onClick = onSendSmsReminder,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("ledger_send_sms_button")
                            ) {
                                Icon(
                                    Icons.Default.Sms,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (account.isOverdue) DangerRed else CreditPurple
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = strings.sendOverdueReminder,
                                    color = if (account.isOverdue) DangerRed else CreditPurple
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val (headers, rows) = ExportHelper.customerLedgerTableData(entries, currency)
                                val safeName = account.customerName.replace(Regex("[^a-zA-Z0-9]+"), "_").take(24)
                                val file = ExportHelper.writeCsvFile(context, "ledger_${safeName}.csv", headers, rows)
                                ExportHelper.shareFile(context, file, "text/csv", "${account.customerName} Ledger CSV")
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ledger_export_csv_button")
                        ) {
                            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(strings.exportLedgerCsv)
                        }

                        OutlinedButton(
                            onClick = {
                                val (headers, rows) = ExportHelper.customerLedgerTableData(entries, currency)
                                val safeName = account.customerName.replace(Regex("[^a-zA-Z0-9]+"), "_").take(24)
                                val file = ExportHelper.writeTablePdfFile(
                                    context = context,
                                    fileName = "ledger_${safeName}.pdf",
                                    title = "${settings.storeName} — ${account.customerName}",
                                    subtitle = "Phone: ${account.customerPhone.ifBlank { "N/A" }} • Balance Due: ${SupportedLocales.formatMoney(account.currentBalance, currency)}",
                                    headers = headers,
                                    rows = rows
                                )
                                ExportHelper.shareFile(context, file, "application/pdf", "${account.customerName} Ledger PDF")
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("ledger_export_pdf_button")
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(strings.exportLedgerPdf)
                        }
                    }
                }
            }
        }

        // Chronological Ledger Entries Header
        item {
            Text(
                text = "${strings.utangLedger} (${entries.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        if (entries.isEmpty()) {
            item {
                Text(
                    text = "No credit or payment activity recorded yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(entries.reversed(), key = { it.id }) { entry ->
                LedgerEntryRowCard(
                    entry = entry,
                    currencyCode = currency,
                    strings = strings,
                    dateTimeFmt = dateTimeFmt,
                    dateFmt = dateFmt
                )
            }
        }
    }
}

@Composable
private fun LedgerEntryRowCard(
    entry: CustomerLedgerEntry,
    currencyCode: String,
    strings: AppStrings,
    dateTimeFmt: SimpleDateFormat,
    dateFmt: SimpleDateFormat
) {
    val accentColor = when (entry.type) {
        LedgerEntryType.CREDIT_SALE -> if (entry.isOverdue) DangerRed else CreditPurple
        LedgerEntryType.PAYMENT -> SuccessGreen
        LedgerEntryType.REFUND -> InfoBlue
    }
    val typeLabel = when (entry.type) {
        LedgerEntryType.CREDIT_SALE -> if (entry.isOverdue) strings.overdue else strings.creditUtang
        LedgerEntryType.PAYMENT -> "PAYMENT"
        LedgerEntryType.REFUND -> strings.refund
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(shape = RoundedCornerShape(6.dp), color = accentColor.copy(alpha = 0.14f)) {
                        Text(
                            text = typeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = entry.reference,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = entry.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val dueInfo = entry.dueDateEpochMs?.let { " • Due ${dateFmt.format(Date(it))}" }.orEmpty()
                Text(
                    text = "${dateTimeFmt.format(Date(entry.timestampMs))}$dueInfo",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.isOverdue) DangerRed else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                val amountText = if (entry.debitAmount > 0.005) {
                    "+${SupportedLocales.formatMoney(entry.debitAmount, currencyCode)}"
                } else {
                    "-${SupportedLocales.formatMoney(entry.creditAmount, currencyCode)}"
                }
                Text(
                    text = amountText,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
                Text(
                    text = "${strings.runningBalance}: ${SupportedLocales.formatMoney(entry.runningBalance, currencyCode)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun EmptyLedgerDetailPlaceholder(strings: AppStrings) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                imageVector = Icons.Default.AccountBalanceWallet,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
            )
            Text(
                text = strings.utangLedger,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Select a customer to view their credit history and record payments.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RecordCustomerPaymentDialog(
    account: CustomerLedgerAccount,
    currencyCode: String,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onConfirm: (amount: Double, paidViaCard: Boolean, notes: String?) -> Unit
) {
    var amountInput by remember { mutableStateOf(String.format(Locale.US, "%.2f", account.currentBalance)) }
    var paidViaCard by remember { mutableStateOf(false) }
    var noteInput by remember { mutableStateOf("") }
    val parsedAmount = amountInput.toDoubleOrNull() ?: 0.0
    val isValid = parsedAmount > 0.005 && parsedAmount <= account.currentBalance + 0.01

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.recordPayment) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${account.customerName} • ${strings.balanceDue}: ${SupportedLocales.formatMoney(account.currentBalance, currencyCode)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                OutlinedTextField(
                    value = amountInput,
                    onValueChange = { amountInput = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Payment Amount ($currencyCode)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("customer_payment_amount_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        "25%" to PosCalculations.round2(account.currentBalance * 0.25),
                        "50%" to PosCalculations.round2(account.currentBalance * 0.5),
                        "Full" to account.currentBalance
                    ).forEach { (lbl, amt) ->
                        OutlinedButton(
                            onClick = { amountInput = String.format(Locale.US, "%.2f", amt) },
                            contentPadding = PaddingValues(4.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !paidViaCard, onClick = { paidViaCard = false }, label = { Text(strings.cash) })
                    FilterChip(selected = paidViaCard, onClick = { paidViaCard = true }, label = { Text(strings.card) })
                }
                OutlinedTextField(
                    value = noteInput,
                    onValueChange = { noteInput = it },
                    label = { Text("Note (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!isValid) {
                    Text(
                        text = "Enter an amount up to ${SupportedLocales.formatMoney(account.currentBalance, currencyCode)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = DangerRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(parsedAmount, paidViaCard, noteInput.trim().ifBlank { null }) },
                enabled = isValid,
                colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = Color.White),
                modifier = Modifier.testTag("confirm_customer_payment_button")
            ) { Text(strings.recordPayment) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun EditCreditLimitDialog(
    account: CustomerLedgerAccount,
    currencyCode: String,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onConfirm: (limit: Double?, blockWhenExceeded: Boolean) -> Unit
) {
    var limitInput by remember {
        mutableStateOf(account.creditLimit?.let { String.format(Locale.US, "%.2f", it) }.orEmpty())
    }
    var blockWhenExceeded by remember { mutableStateOf(account.blockWhenExceeded) }
    val parsedLimit = limitInput.trim().toDoubleOrNull()?.takeIf { it > 0.0 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${strings.creditLimitLabel} — ${account.customerName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = limitInput,
                    onValueChange = { limitInput = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("${strings.creditLimitLabel} ($currencyCode, blank = unlimited)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("credit_limit_amount_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(strings.blockWhenExceededLabel, style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = if (blockWhenExceeded) "Blocks checkout if limit is exceeded" else "Shows warning only at checkout",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = blockWhenExceeded,
                        onCheckedChange = { blockWhenExceeded = it },
                        enabled = parsedLimit != null,
                        modifier = Modifier.testTag("credit_limit_block_switch")
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(parsedLimit, blockWhenExceeded && parsedLimit != null) },
                modifier = Modifier.testTag("save_credit_limit_button")
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun PartialPaymentAndHistoryDialog(
    sale: SaleEntity,
    salePayments: List<CreditPaymentEntity>,
    currencyCode: String,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onRecordPayment: (amount: Double, paidViaCard: Boolean, notes: String?) -> Unit
) {
    val remaining = sale.remainingCreditBalance
    var amountInput by remember(sale.id, remaining) {
        mutableStateOf(String.format(Locale.US, "%.2f", remaining))
    }
    var paidViaCard by remember { mutableStateOf(false) }
    var noteInput by remember { mutableStateOf("") }
    val parsedAmount = amountInput.toDoubleOrNull() ?: 0.0
    val canPay = sale.creditStatus == CreditStatus.UNPAID.name && remaining > 0.005
    val isValid = parsedAmount > 0.005 && parsedAmount <= remaining + 0.01
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
    val dateFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 660.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (canPay) strings.recordPayment else strings.paymentHistory,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${sale.receiptNumber} • ${sale.customerName ?: "Customer"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(Icons.Default.History, contentDescription = null, tint = CreditPurple)
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Original Credit", style = MaterialTheme.typography.bodySmall)
                            Text(
                                SupportedLocales.formatMoney(sale.creditAmount, currencyCode),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Paid So Far", style = MaterialTheme.typography.bodySmall)
                            Text(
                                SupportedLocales.formatMoney(sale.creditPaidAmount, currencyCode),
                                fontFamily = JetBrainsMonoFontFamily,
                                color = SuccessGreen,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(strings.balanceDue, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                SupportedLocales.formatMoney(remaining, currencyCode),
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = if (remaining > 0.005) DangerRed else SuccessGreen
                            )
                        }
                        sale.creditDueDateEpochMs?.let { due ->
                            val overdue = sale.isCreditOverdue()
                            Text(
                                text = "Due: ${dateFmt.format(Date(due))}" + if (overdue) " (${strings.overdue})" else "",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (overdue) DangerRed else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (canPay) {
                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { amountInput = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Payment Amount ($currencyCode)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("partial_payment_amount_input")
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(
                            "25%" to PosCalculations.round2(remaining * 0.25),
                            "50%" to PosCalculations.round2(remaining * 0.5),
                            "Full" to remaining
                        ).forEach { (lbl, amt) ->
                            OutlinedButton(
                                onClick = { amountInput = String.format(Locale.US, "%.2f", amt) },
                                contentPadding = PaddingValues(4.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text(lbl, style = MaterialTheme.typography.labelSmall) }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !paidViaCard, onClick = { paidViaCard = false }, label = { Text(strings.cash) })
                        FilterChip(selected = paidViaCard, onClick = { paidViaCard = true }, label = { Text(strings.card) })
                    }

                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        label = { Text("Note (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = { onRecordPayment(parsedAmount, paidViaCard, noteInput.trim().ifBlank { null }) },
                        enabled = isValid,
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("confirm_partial_payment_button")
                    ) {
                        Text(strings.recordPayment, fontWeight = FontWeight.Bold)
                    }
                }

                HorizontalDivider()

                Text(
                    text = "${strings.paymentHistory} (${salePayments.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )

                if (salePayments.isEmpty()) {
                    Text(
                        text = "No installment payments recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        salePayments.forEach { p ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SuccessGreen.copy(alpha = 0.08f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${p.paymentMethod} • ${p.cashierName}" +
                                                (p.notes?.let { " • $it" }.orEmpty()),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = fmt.format(Date(p.timestampMs)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = SupportedLocales.formatMoney(p.amount, currencyCode),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = SuccessGreen
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) { Text("Close") }
            }
        }
    }
}
