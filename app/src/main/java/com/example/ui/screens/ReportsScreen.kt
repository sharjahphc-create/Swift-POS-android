package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PictureAsPdf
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
    computeCreditCustomers: (List<SaleEntity>, Boolean) -> List<CreditCustomerSummary>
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

    val grossSales = remember(periodSales) { periodSales.sumOf { it.total } }
    val refundedTotal = remember(periodSales) { periodSales.sumOf { it.refundedAmount } }
    val netRevenue = (grossSales - refundedTotal).coerceAtLeast(0.0)
    val unpaidCreditTotal = remember(sales) {
        sales.filter { it.creditStatus == CreditStatus.UNPAID.name }
            .sumOf { (it.creditAmount - it.refundedAmount).coerceAtLeast(0.0) }
    }

    val paymentTotals = remember(periodSales) {
        mapOf(
            "CASH" to periodSales.filter { it.paymentMethod == "CASH" }.sumOf { it.total },
            "CARD" to periodSales.filter { it.paymentMethod == "CARD" }.sumOf { it.total },
            "SPLIT" to periodSales.filter { it.paymentMethod == "SPLIT" }.sumOf { it.total },
            "CREDIT" to periodSales.filter { it.paymentMethod == "CREDIT" }.sumOf { it.total }
        )
    }

    val trendBuckets = remember(periodSales, period) {
        val fmt = SimpleDateFormat("MM/dd", Locale.US)
        val grouped = periodSales.groupBy { fmt.format(Date(it.timestampMs)) }
            .mapValues { (_, list) -> list.sumOf { (it.total - it.refundedAmount).coerceAtLeast(0.0) } }
        grouped.entries.sortedBy { it.key }.takeLast(7)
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
                }
            }
        }

        // 2x2 Responsive KPI Metric Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                        title = strings.ordersCount,
                        value = periodSales.size.toString(),
                        accent = InfoBlue,
                        modifier = Modifier.weight(1f)
                    )
                    ReportKpiCard(
                        title = strings.unpaidCreditsTotal,
                        value = SupportedLocales.formatMoney(unpaidCreditTotal, currency),
                        accent = DangerRed,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Revenue Trend Bar Chart
        item {
            ReportCard(title = "Revenue Trend") {
                if (trendBuckets.isEmpty()) {
                    Text(
                        "Complete sales to visualize revenue trend.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val maxVal = trendBuckets.maxOf { it.value }.coerceAtLeast(1.0)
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
                            trendBuckets.forEachIndexed { idx, entry ->
                                val ratio = (entry.value / maxVal).toFloat().coerceIn(0.04f, 1f)
                                val barH = size.height * ratio
                                val x = idx * slotWidth + (slotWidth - barWidth) / 2f
                                drawRoundRect(
                                    color = SuccessGreen,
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

        // Payment Methods Breakdown Chart
        item {
            ReportCard(title = "Payment Methods Breakdown") {
                val totalPm = paymentTotals.values.sum()
                val slices = listOf(
                    Triple("Cash", paymentTotals["CASH"] ?: 0.0, SuccessGreen),
                    Triple("Card", paymentTotals["CARD"] ?: 0.0, InfoBlue),
                    Triple("Split", paymentTotals["SPLIT"] ?: 0.0, WarningAmber),
                    Triple("Credit", paymentTotals["CREDIT"] ?: 0.0, CreditPurple)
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
                        expiryAlerts.take(4).forEach { e ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(e.productName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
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
                                modifier = Modifier.fillMaxWidth()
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
                                            Text(customer.customerName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                    Text(
                                        text = "Total Credit: ${SupportedLocales.formatMoney(customer.totalCreditAmount, currency)} • Paid: ${SupportedLocales.formatMoney(customer.paidAmount, currency)} • ${customer.ordersCount} orders",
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
    content: @Composable () -> Unit
) {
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}
