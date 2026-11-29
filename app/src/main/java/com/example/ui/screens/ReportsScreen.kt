package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ExpenseEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CreditCustomerSummary
import com.example.data.model.CreditStatus
import com.example.data.model.ExpiryAlertItem
import com.example.data.model.PosCalculations
import com.example.data.model.ReportPeriod
import com.example.data.model.StaffRole
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.CreditPurple
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.ExpenseEngine
import com.example.util.ExportHelper
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportsScreen(
    staffRole: StaffRole,
    sales: List<SaleEntity>,
    products: List<ProductEntity>,
    expiryAlerts: List<ExpiryAlertItem>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    computeCreditCustomers: (List<SaleEntity>, Boolean) -> List<CreditCustomerSummary>,
    expenses: List<ExpenseEntity> = emptyList(),
    onOpenCustomerLedger: (String?) -> Unit = {},
    onOpenShiftDrawer: () -> Unit = {},
    onOpenAuditLog: () -> Unit = {},
    onOpenAskStore: () -> Unit = {},
    onOpenRestockList: () -> Unit = {},
    onOpenExpenses: () -> Unit = {},
    onOpenReceiveStock: () -> Unit = {}
) {
    if (staffRole != StaffRole.ADMIN) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = WarningAmber,
                        modifier = Modifier.size(44.dp)
                    )
                    Text("Admin Only", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = strings.adminOnlyFeature,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        return
    }

    val context = LocalContext.current
    val currency = settings.currencyCode
    var period by remember { mutableStateOf(ReportPeriod.DAYS_7) }
    var unpaidCreditsOnly by remember { mutableStateOf(true) }

    val periodStartMs = remember(period) {
        val cal = Calendar.getInstance()
        when (period) {
            ReportPeriod.TODAY -> {
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            ReportPeriod.DAYS_7 -> System.currentTimeMillis() - 7L * PosCalculations.MILLIS_PER_DAY
            ReportPeriod.DAYS_30 -> System.currentTimeMillis() - 30L * PosCalculations.MILLIS_PER_DAY
            ReportPeriod.ALL_TIME -> 0L
        }
    }

    val periodSales = remember(sales, periodStartMs) {
        sales.filter { it.timestampMs >= periodStartMs }
    }
    val periodExpenses = remember(expenses, periodStartMs) {
        expenses.filter { it.dateEpochMs >= periodStartMs }
    }

    val grossSales = remember(periodSales) { periodSales.sumOf { it.total } }
    val refundedTotal = remember(periodSales) { periodSales.sumOf { it.refundedAmount } }
    val netRevenue = (grossSales - refundedTotal).coerceAtLeast(0.0)
    val profitSummary = remember(periodSales) {
        PosCalculations.calculatePeriodProfitSummary(periodSales)
    }
    val netProfitSummary = remember(periodSales, periodExpenses) {
        ExpenseEngine.calculateNetProfit(periodSales, periodExpenses)
    }
    val profitTrend = remember(periodSales) {
        PosCalculations.calculateProfitTrend(periodSales, bucketLimit = 7)
    }
    val mostProfitableProducts = remember(periodSales) {
        PosCalculations.calculateMostProfitableProducts(periodSales, limit = 5)
    }
    val unpaidCreditTotal = remember(sales) {
        sales.filter { it.creditStatus == CreditStatus.UNPAID.name }
            .sumOf { it.remainingCreditBalance }
    }

    val paymentTotals = remember(periodSales) {
        mapOf(
            "CASH" to periodSales.filter { it.paymentMethod == "CASH" }.sumOf { it.total },
            "CARD" to periodSales.filter { it.paymentMethod == "CARD" }.sumOf { it.total },
            "QR_EWALLET" to periodSales.filter { it.paymentMethod == "QR_EWALLET" }.sumOf { it.total },
            "SPLIT" to periodSales.filter { it.paymentMethod == "SPLIT" }.sumOf { it.total },
            "CREDIT" to periodSales.filter { it.paymentMethod == "CREDIT" }.sumOf { it.total }
        )
    }
    val qrWalletBreakdown = remember(periodSales) {
        periodSales
            .filter { it.paymentMethod == "QR_EWALLET" }
            .groupBy { it.qrWalletName?.takeIf { n -> n.isNotBlank() } ?: "QR E-Wallet" }
            .map { (wallet, list) -> Triple(wallet, list.size, list.sumOf { it.total }) }
            .sortedByDescending { it.third }
    }

    val trendBuckets = remember(periodSales, period) {
        val sortFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val displayFmt = SimpleDateFormat("MM/dd", Locale.US)
        periodSales
            .groupBy { sortFmt.format(Date(it.timestampMs)) }
            .entries
            .sortedBy { it.key }
            .takeLast(7)
            .map { (_, list) ->
                val lbl = displayFmt.format(Date(list.first().timestampMs))
                lbl to list.sumOf { (it.total - it.refundedAmount).coerceAtLeast(0.0) }
            }
    }

    val topProducts = remember(periodSales) {
        periodSales.flatMap { it.parsedItems }
            .groupBy { it.name to it.unit }
            .map { (key, list) ->
                Triple(key.first, key.second, list.sumOf { it.quantity } to list.sumOf { it.lineNet })
            }
            .sortedByDescending { it.third.second }
            .take(5)
    }

    val lowStockProducts = remember(products) {
        products.filter { it.stock <= it.minStock }.sortedBy { it.stock }
    }

    val creditCustomers = remember(sales, unpaidCreditsOnly) {
        computeCreditCustomers(sales, unpaidCreditsOnly)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTabletWide = maxWidth >= 840.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
        // Period Filter + Sales Exports
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        ReportPeriod.TODAY to strings.today,
                        ReportPeriod.DAYS_7 to strings.days7,
                        ReportPeriod.DAYS_30 to strings.days30,
                        ReportPeriod.ALL_TIME to strings.allTime
                    ).forEach { (p, lbl) ->
                        FilterChip(
                            selected = period == p,
                            onClick = { period = p },
                            label = { Text(lbl) }
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val (headers, rows) = ExportHelper.salesTableData(periodSales)
                            val file = ExportHelper.writeCsvFile(context, "swiftpos_sales.csv", headers, rows)
                            ExportHelper.shareFile(context, file, "text/csv", "Sales CSV")
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sales CSV", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = {
                            val (headers, rows) = ExportHelper.salesTableData(periodSales)
                            val file = ExportHelper.writeXlsxFile(context, "swiftpos_sales.xlsx", "Sales", headers, rows)
                            ExportHelper.shareFile(
                                context,
                                file,
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "Sales Excel"
                            )
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Sales Excel (.xlsx)", style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(
                        onClick = onOpenShiftDrawer,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("reports_open_shift_button")
                    ) {
                        Icon(Icons.Default.PointOfSale, contentDescription = null, modifier = Modifier.size(15.dp), tint = SuccessGreen)
                        Spacer(Modifier.width(4.dp))
                        Text(strings.zReport, style = MaterialTheme.typography.labelSmall, color = SuccessGreen)
                    }
                    OutlinedButton(
                        onClick = onOpenAuditLog,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("reports_open_audit_log_button")
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(15.dp), tint = CreditPurple)
                        Spacer(Modifier.width(4.dp))
                        Text(strings.auditLog, style = MaterialTheme.typography.labelSmall, color = CreditPurple)
                    }
                    OutlinedButton(
                        onClick = onOpenAskStore,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("reports_open_ask_store_button")
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp), tint = InfoBlue)
                        Spacer(Modifier.width(4.dp))
                        Text(strings.askYourStore, style = MaterialTheme.typography.labelSmall, color = InfoBlue)
                    }
                    OutlinedButton(
                        onClick = onOpenRestockList,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("reports_open_restock_list_button")
                    ) {
                        Icon(Icons.Default.LocalShipping, contentDescription = null, modifier = Modifier.size(15.dp), tint = WarningAmber)
                        Spacer(Modifier.width(4.dp))
                        Text(strings.restockList, style = MaterialTheme.typography.labelSmall, color = WarningAmber)
                    }
                    OutlinedButton(
                        onClick = onOpenExpenses,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("reports_open_expenses_button")
                    ) {
                        Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(15.dp), tint = DangerRed)
                        Spacer(Modifier.width(4.dp))
                        Text(strings.expensesTitle, style = MaterialTheme.typography.labelSmall, color = DangerRed)
                    }
                    OutlinedButton(
                        onClick = onOpenReceiveStock,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("reports_open_receive_stock_button")
                    ) {
                        Icon(Icons.Default.LocalShipping, contentDescription = null, modifier = Modifier.size(15.dp), tint = SuccessGreen)
                        Spacer(Modifier.width(4.dp))
                        Text(strings.suppliersPayablesTitle, style = MaterialTheme.typography.labelSmall, color = SuccessGreen)
                    }
                }
            }
        }

        // Responsive KPI Metric Grid (2 columns on phone, 4 columns on wide tablet)
        item {
            val profitColor = if (profitSummary.grossProfit >= 0.0) SuccessGreen else DangerRed
            val netProfitColor = if (netProfitSummary.netProfit >= 0.0) SuccessGreen else DangerRed
            val marginFormatted = String.format(Locale.US, "%.1f%%", profitSummary.marginPercent)
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (isTabletWide) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReportKpiCard(
                            title = strings.grossSales,
                            value = SupportedLocales.formatMoney(grossSales, currency),
                            accent = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        ReportKpiCard(
                            title = strings.netRevenue,
                            value = SupportedLocales.formatMoney(netRevenue, currency),
                            accent = SuccessGreen,
                            modifier = Modifier.weight(1f)
                        )
                        ReportKpiCard(
                            title = strings.grossProfit,
                            value = SupportedLocales.formatMoney(profitSummary.grossProfit, currency),
                            accent = profitColor,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("report_kpi_gross_profit")
                        )
                        ReportKpiCard(
                            title = strings.totalExpenses,
                            value = SupportedLocales.formatMoney(netProfitSummary.totalExpenses, currency),
                            accent = DangerRed,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("report_kpi_total_expenses")
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReportKpiCard(
                            title = strings.netProfit,
                            value = SupportedLocales.formatMoney(netProfitSummary.netProfit, currency),
                            accent = netProfitColor,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("report_kpi_net_profit")
                        )
                        ReportKpiCard(
                            title = strings.profitMargin,
                            value = marginFormatted,
                            accent = CreditPurple,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("report_kpi_profit_margin")
                        )
                        ReportKpiCard(
                            title = strings.ordersCount,
                            value = periodSales.size.toString(),
                            accent = InfoBlue,
                            modifier = Modifier.weight(1f)
                        )
                        ReportKpiCard(
                            title = strings.unpaidCreditsTotal,
                            value = SupportedLocales.formatMoney(unpaidCreditTotal, currency),
                            accent = WarningAmber,
                            modifier = Modifier.weight(1f)
                        )
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReportKpiCard(
                            title = strings.grossSales,
                            value = SupportedLocales.formatMoney(grossSales, currency),
                            accent = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        ReportKpiCard(
                            title = strings.netRevenue,
                            value = SupportedLocales.formatMoney(netRevenue, currency),
                            accent = SuccessGreen,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReportKpiCard(
                            title = strings.grossProfit,
                            value = SupportedLocales.formatMoney(profitSummary.grossProfit, currency),
                            accent = profitColor,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("report_kpi_gross_profit")
                        )
                        ReportKpiCard(
                            title = strings.totalExpenses,
                            value = SupportedLocales.formatMoney(netProfitSummary.totalExpenses, currency),
                            accent = DangerRed,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("report_kpi_total_expenses")
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReportKpiCard(
                            title = strings.netProfit,
                            value = SupportedLocales.formatMoney(netProfitSummary.netProfit, currency),
                            accent = netProfitColor,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("report_kpi_net_profit")
                        )
                        ReportKpiCard(
                            title = strings.profitMargin,
                            value = marginFormatted,
                            accent = CreditPurple,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("report_kpi_profit_margin")
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ReportKpiCard(
                            title = strings.ordersCount,
                            value = periodSales.size.toString(),
                            accent = InfoBlue,
                            modifier = Modifier.weight(1f)
                        )
                        ReportKpiCard(
                            title = strings.unpaidCreditsTotal,
                            value = SupportedLocales.formatMoney(unpaidCreditTotal, currency),
                            accent = WarningAmber,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Net Profit & Expense Category Breakdown Card
        item {
            val netProfitColor = if (netProfitSummary.netProfit >= 0.0) SuccessGreen else DangerRed
            val breakdownPalette = listOf(
                DangerRed,
                WarningAmber,
                CreditPurple,
                InfoBlue,
                Color(0xFF0D9488),
                SuccessGreen
            )
            ReportCard(title = strings.expenseBreakdownTitle) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.salesProfit,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = SupportedLocales.formatMoney(netProfitSummary.salesGrossProfit, currency),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen
                                )
                            }
                            Text(
                                text = "−",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = strings.totalExpenses,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = SupportedLocales.formatMoney(netProfitSummary.totalExpenses, currency),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = DangerRed
                                )
                            }
                            Text(
                                text = "=",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.End
                            ) {
                                Text(
                                    text = strings.netProfit,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = SupportedLocales.formatMoney(netProfitSummary.netProfit, currency),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = netProfitColor
                                )
                            }
                        }
                    }

                    if (netProfitSummary.expenseBreakdown.isEmpty()) {
                        Text(
                            text = strings.noExpensesMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            netProfitSummary.expenseBreakdown.forEachIndexed { idx, row ->
                                val barColor = breakdownPalette[idx % breakdownPalette.size]
                                val fraction = (row.sharePercent / 100.0).toFloat().coerceIn(0.02f, 1f)
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(barColor)
                                            )
                                            Text(
                                                text = "${row.category} (${row.count})",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Text(
                                            text = "${SupportedLocales.formatMoney(row.totalAmount, currency)} (${String.format(Locale.US, "%.0f%%", row.sharePercent)})",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(fraction)
                                                .height(7.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(barColor)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            onClick = onOpenExpenses,
                            modifier = Modifier.testTag("reports_manage_expenses_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Payments,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = DangerRed
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(strings.manageExpensesButton)
                        }
                    }
                }
            }
        }

        // Revenue Trend & Profit Trend Charts (side-by-side on tablet, stacked on phone)
        item {
            if (isTabletWide) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.weight(1f)) {
                        RevenueTrendCard(title = strings.revenueTrend, trendBuckets = trendBuckets)
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        ProfitTrendCard(
                            title = strings.profitTrend,
                            emptyText = strings.noProfitData,
                            profitTrend = profitTrend
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RevenueTrendCard(title = strings.revenueTrend, trendBuckets = trendBuckets)
                    ProfitTrendCard(
                        title = strings.profitTrend,
                        emptyText = strings.noProfitData,
                        profitTrend = profitTrend
                    )
                }
            }
        }

        // Payment Methods Breakdown Chart
        item {
            ReportCard(title = "Payment Methods Breakdown") {
                val qrTeal = Color(0xFF0D9488)
                val totalPm = paymentTotals.values.sum()
                val slices = listOf(
                    Triple(strings.cash, paymentTotals["CASH"] ?: 0.0, SuccessGreen),
                    Triple(strings.card, paymentTotals["CARD"] ?: 0.0, InfoBlue),
                    Triple(strings.qrEwallet, paymentTotals["QR_EWALLET"] ?: 0.0, qrTeal),
                    Triple(strings.split, paymentTotals["SPLIT"] ?: 0.0, WarningAmber),
                    Triple(strings.creditUtang, paymentTotals["CREDIT"] ?: 0.0, CreditPurple)
                )
                if (totalPm <= 0.0) {
                    Text(
                        "No payments recorded in this period.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Canvas(modifier = Modifier.size(110.dp)) {
                            var startAngle = -90f
                            val strokeW = 24f
                            slices.forEach { (_, amount, color) ->
                                val sweep = ((amount / totalPm) * 360.0).toFloat()
                                if (sweep > 0f) {
                                    drawArc(
                                        color = color,
                                        startAngle = startAngle,
                                        sweepAngle = sweep,
                                        useCenter = false,
                                        style = Stroke(width = strokeW, cap = StrokeCap.Butt)
                                    )
                                    startAngle += sweep
                                }
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            slices.forEach { (lbl, amount, color) ->
                                val pct = if (totalPm > 0) (amount / totalPm * 100).toInt() else 0
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
                                        Text("$lbl ($pct%)", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Text(
                                        SupportedLocales.formatMoney(amount, currency),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    if (qrWalletBreakdown.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        Text(
                            text = strings.qrSales,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = qrTeal
                        )
                        qrWalletBreakdown.forEach { (walletName, count, amt) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "$walletName ($count)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = SupportedLocales.formatMoney(amt, currency),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = qrTeal
                                )
                            }
                        }
                    }
                }
            }
        }

        // Most Profitable Products (Admin Only)
        item {
            ReportCard(
                title = strings.mostProfitableProducts,
                modifier = Modifier.testTag("report_most_profitable_products_card")
            ) {
                if (mostProfitableProducts.isEmpty()) {
                    Text(
                        strings.noProfitData,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        mostProfitableProducts.forEach { item ->
                            val profitColor = if (item.grossProfit >= 0.0) SuccessGreen else DangerRed
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${SmsHelper.formatQuantity(item.netQuantitySold)} ${item.unit} • ${strings.marginLabel}: ${String.format(Locale.US, "%.1f%%", item.marginPercent)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        text = SupportedLocales.formatMoney(item.grossProfit, currency),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = profitColor
                                    )
                                    Text(
                                        text = "${strings.costLabel}: ${SupportedLocales.formatMoney(item.totalCost, currency)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top Products
        item {
            ReportCard(title = "Top Selling Products") {
                if (topProducts.isEmpty()) {
                    Text("No product sales yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        topProducts.forEach { (name, unit, pair) ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${SmsHelper.formatQuantity(pair.first)} $unit sold",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    SupportedLocales.formatMoney(pair.second, currency),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen
                                )
                            }
                        }
                    }
                }
            }
        }

        // Low-Stock & Expiry Alerts Summary
        item {
            ReportCard(title = "Inventory Alerts (Low Stock: ${lowStockProducts.size} • Expiry <30d: ${expiryAlerts.size})") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (lowStockProducts.isEmpty() && expiryAlerts.isEmpty()) {
                        Text("All stock levels and expiry dates look healthy.", style = MaterialTheme.typography.bodySmall, color = SuccessGreen)
                    } else {
                        lowStockProducts.take(4).forEach { p ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(p.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text(
                                    "Low: ${SmsHelper.formatQuantity(p.stock)} ${p.unit}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = DangerRed
                                )
                            }
                        }
                        if (lowStockProducts.isNotEmpty() && expiryAlerts.isNotEmpty()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        }
                        expiryAlerts.take(6).forEach { e ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "${e.productName} (${SmsHelper.formatQuantity(e.stock)} ${e.unit})",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    if (e.isExpired) "EXPIRED" else "Exp in ${e.daysRemaining}d",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (e.isExpired) DangerRed else WarningAmber
                                )
                            }
                        }
                    }
                }
            }
        }

        // Credit (Utang) Customers Summary Section + CSV / Excel / PDF Exports
        item {
            ReportCard(title = strings.creditCustomersSummary) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = unpaidCreditsOnly,
                            onClick = { unpaidCreditsOnly = true },
                            label = { Text("Unpaid Only") }
                        )
                        FilterChip(
                            selected = !unpaidCreditsOnly,
                            onClick = { unpaidCreditsOnly = false },
                            label = { Text("All Credit Customers") }
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onOpenCustomerLedger(null) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(15.dp), tint = CreditPurple)
                            Spacer(Modifier.width(4.dp))
                            Text(strings.utangLedger, style = MaterialTheme.typography.labelSmall, color = CreditPurple)
                        }
                        OutlinedButton(
                            onClick = {
                                val (h, r) = ExportHelper.creditSummaryTableData(creditCustomers, currency)
                                val f = ExportHelper.writeCsvFile(context, "swiftpos_credit_customers.csv", h, r)
                                ExportHelper.shareFile(context, f, "text/csv", "Credit Customers CSV")
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("CSV", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = {
                                val (h, r) = ExportHelper.creditSummaryTableData(creditCustomers, currency)
                                val f = ExportHelper.writeXlsxFile(context, "swiftpos_credit_customers.xlsx", "CreditCustomers", h, r)
                                ExportHelper.shareFile(
                                    context,
                                    f,
                                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                    "Credit Customers Excel"
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Excel (.xlsx)", style = MaterialTheme.typography.labelSmall)
                        }
                        OutlinedButton(
                            onClick = {
                                val (h, r) = ExportHelper.creditSummaryTableData(creditCustomers, currency)
                                val f = ExportHelper.writeTablePdfFile(
                                    context = context,
                                    fileName = "swiftpos_credit_customers.pdf",
                                    title = "${settings.storeName} — Credit (Utang) Customers",
                                    subtitle = if (unpaidCreditsOnly) "Filter: Unpaid Only" else "Filter: All Credit Customers",
                                    headers = h,
                                    rows = r
                                )
                                ExportHelper.shareFile(context, f, "application/pdf", "Credit Customers PDF")
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("PDF", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    if (creditCustomers.isEmpty()) {
                        Text(
                            "No credit (Utang) customers match this filter.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        creditCustomers.forEach { customer ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenCustomerLedger(customer.customerKey) }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(customer.customerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                if (customer.isOverdue) {
                                                    Surface(shape = RoundedCornerShape(4.dp), color = DangerRed.copy(alpha = 0.16f)) {
                                                        Text(
                                                            text = strings.overdue,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = DangerRed,
                                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Text(customer.customerPhone, style = MaterialTheme.typography.bodySmall, fontFamily = JetBrainsMonoFontFamily, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                text = SupportedLocales.formatMoney(customer.unpaidAmount, currency),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = if (customer.unpaidAmount > 0.0) DangerRed else SuccessGreen
                                            )
                                            Text(
                                                text = if (customer.unpaidAmount > 0.0) "${customer.unpaidOrdersCount} unpaid" else "Settled",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (customer.unpaidAmount > 0.0) DangerRed else SuccessGreen
                                            )
                                        }
                                    }
                                    val limitSuffix = customer.creditLimit?.let {
                                        " • Limit: ${SupportedLocales.formatMoney(it, currency)}"
                                    }.orEmpty()
                                    Text(
                                        text = "Total Credit: ${SupportedLocales.formatMoney(customer.totalCreditAmount, currency)} • Paid: ${SupportedLocales.formatMoney(customer.paidAmount, currency)} • ${customer.ordersCount} orders$limitSuffix",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
}

@Composable
private fun RevenueTrendCard(
    title: String,
    trendBuckets: List<Pair<String, Double>>
) {
    ReportCard(title = title) {
        if (trendBuckets.isEmpty()) {
            Text(
                "Complete sales to visualize revenue trend.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val maxVal = trendBuckets.maxOf { it.second }.coerceAtLeast(1.0)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    val barCount = trendBuckets.size
                    val slotWidth = size.width / barCount
                    val barWidth = (slotWidth * 0.56f).coerceAtMost(48f)
                    val gridColor = Color(0xFF94A3B8).copy(alpha = 0.25f)
                    for (i in 0..3) {
                        val y = size.height * (i / 3f)
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }
                    trendBuckets.forEachIndexed { idx, (_, value) ->
                        val ratio = (value / maxVal).toFloat().coerceIn(0.04f, 1f)
                        val barH = size.height * ratio
                        val x = idx * slotWidth + (slotWidth - barWidth) / 2f
                        drawRoundRect(
                            color = InfoBlue,
                            topLeft = Offset(x, size.height - barH),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(10f, 10f)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    trendBuckets.forEach { (dateLabel, value) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(dateLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                String.format(Locale.US, "%.0f", value),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfitTrendCard(
    title: String,
    emptyText: String,
    profitTrend: List<com.example.data.model.ProfitTrendBucket>
) {
    ReportCard(
        title = title,
        modifier = Modifier.testTag("report_profit_trend_card")
    ) {
        if (profitTrend.isEmpty()) {
            Text(
                emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val maxAbs = profitTrend.maxOf { kotlin.math.abs(it.grossProfit) }.coerceAtLeast(1.0)
            val hasNegative = profitTrend.any { it.grossProfit < 0.0 }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                ) {
                    val barCount = profitTrend.size
                    val slotWidth = size.width / barCount
                    val barWidth = (slotWidth * 0.56f).coerceAtMost(48f)
                    val gridColor = Color(0xFF94A3B8).copy(alpha = 0.25f)
                    val baselineY = if (hasNegative) size.height * 0.65f else size.height
                    for (i in 0..3) {
                        val y = size.height * (i / 3f)
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }
                    if (hasNegative) {
                        drawLine(
                            color = Color(0xFF64748B).copy(alpha = 0.55f),
                            start = Offset(0f, baselineY),
                            end = Offset(size.width, baselineY),
                            strokeWidth = 2f
                        )
                    }
                    profitTrend.forEachIndexed { idx, bucket ->
                        val ratio = (kotlin.math.abs(bucket.grossProfit) / maxAbs).toFloat().coerceIn(0.05f, 1f)
                        val maxHeight = if (hasNegative) {
                            if (bucket.grossProfit >= 0.0) baselineY else (size.height - baselineY)
                        } else {
                            size.height
                        }
                        val barH = (maxHeight * ratio).coerceAtLeast(6f)
                        val x = idx * slotWidth + (slotWidth - barWidth) / 2f
                        val topY = if (bucket.grossProfit >= 0.0) baselineY - barH else baselineY
                        drawRoundRect(
                            color = if (bucket.grossProfit >= 0.0) SuccessGreen else DangerRed,
                            topLeft = Offset(x, topY),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(10f, 10f)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    profitTrend.forEach { bucket ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                bucket.dateLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                String.format(Locale.US, "%.0f", bucket.grossProfit),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = if (bucket.grossProfit >= 0.0) SuccessGreen else DangerRed
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportKpiCard(
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ReportCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

