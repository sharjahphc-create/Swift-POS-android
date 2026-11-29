package com.example.data.model

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToLong

enum class StaffRole { ADMIN, CASHIER }

enum class DiscountType { NONE, PERCENT, FIXED }

enum class PaymentMethod { CASH, CARD, QR_EWALLET, SPLIT, CREDIT }

enum class CreditStatus { NONE, UNPAID, PAID }

enum class SaleStatus { COMPLETED, PARTIAL_REFUND, REFUNDED }

enum class ReportPeriod { TODAY, DAYS_7, DAYS_30, ALL_TIME }

enum class SyncConnectionState { LOCAL_ONLY, SYNCING, CLOUD_LIVE, OFFLINE_QUEUED, ERROR }

object ProductUnits {
    val standardUnits = listOf(
        "PCs", "Kg", "Gram", "Liter", "Bottle", "Pack", "Sachet", "Tray", "Other"
    )

    fun resolveDisplayUnit(selectedUnit: String, customUnit: String): String {
        return if (selectedUnit == "Other" && customUnit.isNotBlank()) {
            customUnit.trim().take(30)
        } else if (selectedUnit == "Other") {
            "Unit"
        } else {
            selectedUnit.ifBlank { "PCs" }
        }
    }
}

@Immutable
data class BatchAllocation(
    val batchId: String,
    val quantity: Double,
    val expiryDateEpochMs: Long? = null,
    val costPerUnit: Double? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("batchId", batchId)
        put("quantity", quantity)
        expiryDateEpochMs?.let { put("expiryDateEpochMs", it) }
        costPerUnit?.let { put("costPerUnit", it) }
    }

    companion object {
        fun fromJson(obj: JSONObject): BatchAllocation {
            return BatchAllocation(
                batchId = obj.optString("batchId", ""),
                quantity = obj.optDouble("quantity", 0.0),
                expiryDateEpochMs = if (obj.has("expiryDateEpochMs") && !obj.isNull("expiryDateEpochMs")) {
                    obj.optLong("expiryDateEpochMs")
                } else {
                    null
                },
                costPerUnit = if (obj.has("costPerUnit") && !obj.isNull("costPerUnit")) {
                    obj.optDouble("costPerUnit", 0.0).takeIf { !it.isNaN() }
                } else {
                    null
                }
            )
        }
    }
}

@Immutable
data class CartItem(
    val productId: String,
    val name: String,
    val sku: String,
    val unit: String,
    val unitPrice: Double,
    val quantity: Double = 1.0,
    val discountType: DiscountType = DiscountType.NONE,
    val discountValue: Double = 0.0,
    val expiryDateEpochMs: Long? = null,
    val unitCost: Double? = null,
    val lineKey: String = productId,
    val batchId: String? = null,
    val batchAllocations: List<BatchAllocation> = emptyList(),
    val manualDiscountOverride: Boolean = false
) {
    val lineGross: Double get() = PosCalculations.round2(unitPrice * quantity)

    val lineDiscountAmount: Double
        get() = when (discountType) {
            DiscountType.NONE -> 0.0
            DiscountType.PERCENT -> PosCalculations.round2(lineGross * (discountValue.coerceIn(0.0, 100.0) / 100.0))
            DiscountType.FIXED -> PosCalculations.round2(discountValue.coerceIn(0.0, lineGross))
        }

    val lineNet: Double get() = PosCalculations.round2(max(0.0, lineGross - lineDiscountAmount))
}

@Immutable
data class SaleLineItem(
    val productId: String,
    val name: String,
    val unit: String,
    val quantity: Double,
    val unitPrice: Double,
    val discountAmount: Double,
    val refundedQty: Double = 0.0,
    val unitCost: Double? = null,
    val batchAllocations: List<BatchAllocation> = emptyList()
) {
    val lineNet: Double get() = PosCalculations.round2(max(0.0, (unitPrice * quantity) - discountAmount))
    val remainingRefundableQty: Double get() = max(0.0, quantity - refundedQty)

    fun toJson(): JSONObject = JSONObject().apply {
        put("productId", productId)
        put("name", name)
        put("unit", unit)
        put("quantity", quantity)
        put("unitPrice", unitPrice)
        put("discountAmount", discountAmount)
        put("refundedQty", refundedQty)
        unitCost?.let { put("unitCost", it.coerceAtLeast(0.0)) }
        if (batchAllocations.isNotEmpty()) {
            put("batchAllocations", JSONArray().apply {
                batchAllocations.forEach { put(it.toJson()) }
            })
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): SaleLineItem {
            val parsedCost = if (obj.has("unitCost") && !obj.isNull("unitCost")) {
                obj.optDouble("unitCost", 0.0).takeIf { !it.isNaN() }?.coerceAtLeast(0.0)
            } else {
                null
            }
            val parsedAllocs = mutableListOf<BatchAllocation>()
            val allocArr = obj.optJSONArray("batchAllocations")
            if (allocArr != null) {
                for (i in 0 until allocArr.length()) {
                    val ao = allocArr.optJSONObject(i) ?: continue
                    val alloc = BatchAllocation.fromJson(ao)
                    if (alloc.batchId.isNotBlank() && alloc.quantity > 0.0) {
                        parsedAllocs += alloc
                    }
                }
            }
            return SaleLineItem(
                productId = obj.optString("productId", ""),
                name = obj.optString("name", ""),
                unit = obj.optString("unit", "PCs"),
                quantity = obj.optDouble("quantity", 1.0),
                unitPrice = obj.optDouble("unitPrice", 0.0),
                discountAmount = obj.optDouble("discountAmount", 0.0),
                refundedQty = obj.optDouble("refundedQty", 0.0),
                unitCost = parsedCost,
                batchAllocations = parsedAllocs
            )
        }

        fun listToJsonString(items: List<SaleLineItem>): String {
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJsonString(json: String): List<SaleLineItem> {
            if (json.isBlank()) return emptyList()
            return try {
                val arr = JSONArray(json)
                (0 until arr.length()).map { i -> fromJson(arr.getJSONObject(i)) }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}

@Immutable
data class SaleProfitBreakdown(
    val netRevenueExclVat: Double,
    val netCost: Double,
    val grossProfit: Double,
    val marginPercent: Double
)

@Immutable
data class ProfitSummary(
    val netRevenueExclVat: Double,
    val totalCost: Double,
    val grossProfit: Double,
    val marginPercent: Double,
    val linesWithCostCount: Int,
    val totalLinesCount: Int
)

@Immutable
data class ProductProfitSummary(
    val productId: String,
    val name: String,
    val unit: String,
    val netQuantitySold: Double,
    val netRevenue: Double,
    val totalCost: Double,
    val grossProfit: Double,
    val marginPercent: Double
)

@Immutable
data class ProfitTrendBucket(
    val dateLabel: String,
    val sortKey: String,
    val netRevenue: Double,
    val grossProfit: Double
)

@Immutable
data class CartTotals(
    val grossSubtotal: Double,
    val itemDiscountsTotal: Double,
    val afterItemDiscounts: Double,
    val orderDiscountAmount: Double,
    val taxableAmount: Double,
    val vatRate: Double,
    val vatAmount: Double,
    val grandTotal: Double,
    val totalItemCount: Int
)

@Immutable
data class ExpiryAlertItem(
    val productId: String,
    val productName: String,
    val unit: String,
    val stock: Double,
    val expiryDateEpochMs: Long,
    val daysRemaining: Int,
    val isExpired: Boolean,
    val currentPrice: Double = 0.0,
    val suggestedDiscountPercent: Double? = null,
    val suggestedMarkdownPrice: Double? = null,
    val batchId: String? = null
)

@Immutable
data class CreditCustomerSummary(
    val customerName: String,
    val customerPhone: String,
    val totalCreditAmount: Double,
    val unpaidAmount: Double,
    val paidAmount: Double,
    val ordersCount: Int,
    val unpaidOrdersCount: Int,
    val latestTimestampMs: Long,
    val customerKey: String = PosCalculations.normalizeCustomerKey(customerName, customerPhone),
    val creditLimit: Double? = null,
    val blockWhenExceeded: Boolean = false,
    val isOverdue: Boolean = false,
    val overdueAmount: Double = 0.0
)

enum class LedgerEntryType { CREDIT_SALE, PAYMENT, REFUND }

@Immutable
data class CustomerLedgerEntry(
    val id: String,
    val timestampMs: Long,
    val type: LedgerEntryType,
    val reference: String,
    val description: String,
    val debitAmount: Double,
    val creditAmount: Double,
    val runningBalance: Double,
    val dueDateEpochMs: Long? = null,
    val isOverdue: Boolean = false
)

@Immutable
data class CustomerLedgerAccount(
    val customerKey: String,
    val customerName: String,
    val customerPhone: String,
    val totalCreditAmount: Double,
    val totalPaidAmount: Double,
    val totalRefundedAmount: Double,
    val currentBalance: Double,
    val creditLimit: Double?,
    val blockWhenExceeded: Boolean,
    val isOverdue: Boolean,
    val overdueAmount: Double,
    val earliestOverdueDueDateMs: Long?,
    val unpaidSalesCount: Int,
    val totalSalesCount: Int,
    val latestActivityMs: Long
)

sealed interface CreditLimitCheckResult {
    data object Ok : CreditLimitCheckResult
    data class Warning(val projectedBalance: Double, val creditLimit: Double, val exceededBy: Double) : CreditLimitCheckResult
    data class Blocked(val projectedBalance: Double, val creditLimit: Double, val exceededBy: Double) : CreditLimitCheckResult
}

@Immutable
data class RecentCreditCustomer(
    val name: String,
    val phone: String
)

enum class ShiftStatus { OPEN, CLOSED }

enum class CashMovementType { CASH_IN, CASH_OUT }

enum class AuditActionType {
    VOID,
    REFUND,
    DISCOUNT,
    PRICE_EDIT,
    STOCK_ADJUST,
    PRODUCT_DELETE,
    EXPIRED_WRITE_OFF,
    APPROVAL_GRANTED,
    APPROVAL_DENIED,
    SHIFT_OPEN,
    SHIFT_CLOSE,
    CASH_IN,
    CASH_OUT
}

@Immutable
data class ZReportSummary(
    val shiftId: String,
    val openedBy: String,
    val closedBy: String?,
    val openedAtMs: Long,
    val closedAtMs: Long?,
    val status: ShiftStatus,
    val salesCount: Int,
    val voidsCount: Int,
    val refundsCount: Int,
    val grossSales: Double,
    val discountsTotal: Double,
    val refundsTotal: Double,
    val vatTotal: Double,
    val netSales: Double,
    val cashSalesCollected: Double,
    val cardSalesCollected: Double,
    val qrSalesCollected: Double = 0.0,
    val creditSalesIssued: Double,
    val utangCashCollected: Double,
    val utangCardCollected: Double,
    val cashRefunds: Double,
    val cashInTotal: Double = 0.0,
    val cashOutTotal: Double = 0.0,
    val cashMovements: List<com.example.data.local.CashMovementEntity> = emptyList(),
    val openingCash: Double,
    val expectedCash: Double,
    val countedCash: Double?,
    val variance: Double?,
    val notes: String?
)

@Immutable
data class SyncStatusUi(
    val state: SyncConnectionState = SyncConnectionState.LOCAL_ONLY,
    val pendingCount: Int = 0,
    val ownerEmail: String? = null,
    val lastSyncedAtMs: Long? = null,
    val lastSyncEvent: String? = null,
    val errorMessage: String? = null
)

object PosCalculations {
    const val MILLIS_PER_DAY = 86_400_000L

    fun round2(value: Double): Double = (value * 100.0).roundToLong() / 100.0

    fun calculateCartTotals(
        items: List<CartItem>,
        orderDiscountType: DiscountType,
        orderDiscountValue: Double,
        vatPercent: Double
    ): CartTotals {
        val gross = round2(items.sumOf { it.lineGross })
        val itemDiscounts = round2(items.sumOf { it.lineDiscountAmount })
        val afterItems = round2(max(0.0, gross - itemDiscounts))
        val orderDiscount = when (orderDiscountType) {
            DiscountType.NONE -> 0.0
            DiscountType.PERCENT -> round2(afterItems * (orderDiscountValue.coerceIn(0.0, 100.0) / 100.0))
            DiscountType.FIXED -> round2(orderDiscountValue.coerceIn(0.0, afterItems))
        }
        val taxable = round2(max(0.0, afterItems - orderDiscount))
        val safeVat = vatPercent.coerceIn(0.0, 100.0)
        val vatAmount = round2(taxable * (safeVat / 100.0))
        val grandTotal = round2(taxable + vatAmount)
        val count = items.sumOf { if (it.quantity < 1.0) 1 else it.quantity.toInt() }
        return CartTotals(
            grossSubtotal = gross,
            itemDiscountsTotal = itemDiscounts,
            afterItemDiscounts = afterItems,
            orderDiscountAmount = orderDiscount,
            taxableAmount = taxable,
            vatRate = safeVat,
            vatAmount = vatAmount,
            grandTotal = grandTotal,
            totalItemCount = count
        )
    }

    fun daysUntilExpiry(expiryDateEpochMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        val diff = expiryDateEpochMs - nowMs
        return if (diff < 0) {
            ((diff - MILLIS_PER_DAY + 1) / MILLIS_PER_DAY).toInt()
        } else {
            (diff / MILLIS_PER_DAY).toInt()
        }
    }

    fun isExpired(expiryDateEpochMs: Long?, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (expiryDateEpochMs == null) return false
        return expiryDateEpochMs < nowMs
    }

    fun isExpiringWithin30Days(expiryDateEpochMs: Long?, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (expiryDateEpochMs == null) return false
        val days = daysUntilExpiry(expiryDateEpochMs, nowMs)
        return days <= 30
    }

    fun refundLineKey(productId: String, index: Int): String = "$productId#$index"

    fun resolveRefundQtyPerLine(
        saleItems: List<SaleLineItem>,
        refundQuantities: Map<String, Double>
    ): List<Double> {
        val remainingByProductId = refundQuantities.toMutableMap()
        return saleItems.mapIndexed { index, item ->
            val indexedKey = refundLineKey(item.productId, index)
            if (refundQuantities.containsKey(indexedKey)) {
                (refundQuantities[indexedKey] ?: 0.0).coerceIn(0.0, item.remainingRefundableQty)
            } else {
                val pool = remainingByProductId[item.productId] ?: 0.0
                val take = pool.coerceIn(0.0, item.remainingRefundableQty)
                if (take > 0.0) {
                    remainingByProductId[item.productId] = (pool - take).coerceAtLeast(0.0)
                }
                take
            }
        }
    }

    fun calculateRefundAmount(
        saleItems: List<SaleLineItem>,
        refundQuantities: Map<String, Double>,
        vatRate: Double
    ): Double {
        var netRefund = 0.0
        val resolvedQtys = resolveRefundQtyPerLine(saleItems, refundQuantities)
        saleItems.forEachIndexed { index, item ->
            val reqQty = resolvedQtys[index]
            if (reqQty > 0.0 && item.quantity > 0.0) {
                val effectiveUnitNet = item.lineNet / item.quantity
                netRefund += effectiveUnitNet * reqQty
            }
        }
        val withVat = netRefund * (1.0 + (vatRate.coerceIn(0.0, 100.0) / 100.0))
        return round2(withVat)
    }

    fun calculateUnitMarginPercent(price: Double, cost: Double): Double {
        if (price <= 0.0) return 0.0
        return round2(((price - cost) / price) * 100.0)
    }

    /**
     * Computes net revenue (excluding VAT), net COGS using line-level cost snapshots,
     * gross profit, and gross margin % for a single sale, accurately accounting for
     * line discounts, proportional order discounts, and partial/full refunds.
     */
    fun calculateSaleProfit(
        items: List<SaleLineItem>,
        orderDiscountAmount: Double,
        saleTotalCostFallback: Double = 0.0
    ): SaleProfitBreakdown {
        val totalAfterLineDiscounts = items.sumOf { it.lineNet }
        val safeOrderDisc = orderDiscountAmount.coerceIn(0.0, totalAfterLineDiscounts)
        val hasAnyLineCost = items.any { it.unitCost != null }
        val totalOriginalQty = items.sumOf { it.quantity }.coerceAtLeast(0.0)

        var netRevenue = 0.0
        var netCost = 0.0

        for (item in items) {
            if (item.quantity <= 0.0) continue
            val netQty = item.remainingRefundableQty
            if (netQty <= 0.0) continue

            val qtyRatio = (netQty / item.quantity).coerceIn(0.0, 1.0)
            val lineNetAfterRefund = item.lineNet * qtyRatio
            val orderDiscShare = if (totalAfterLineDiscounts > 0.0) {
                safeOrderDisc * (item.lineNet / totalAfterLineDiscounts) * qtyRatio
            } else {
                0.0
            }
            netRevenue += max(0.0, lineNetAfterRefund - orderDiscShare)

            val unitCost = item.unitCost
            if (unitCost != null) {
                netCost += unitCost.coerceAtLeast(0.0) * netQty
            } else if (!hasAnyLineCost && saleTotalCostFallback > 0.0 && totalOriginalQty > 0.0) {
                netCost += (saleTotalCostFallback * (item.quantity / totalOriginalQty)) * qtyRatio
            }
        }

        val roundedRev = round2(netRevenue)
        val roundedCost = round2(netCost)
        val grossProfit = round2(roundedRev - roundedCost)
        val marginPct = if (roundedRev > 0.0) round2((grossProfit / roundedRev) * 100.0) else 0.0
        return SaleProfitBreakdown(
            netRevenueExclVat = roundedRev,
            netCost = roundedCost,
            grossProfit = grossProfit,
            marginPercent = marginPct
        )
    }

    fun calculatePeriodProfitSummary(sales: List<com.example.data.local.SaleEntity>): ProfitSummary {
        var totalRev = 0.0
        var totalCost = 0.0
        var linesWithCost = 0
        var totalLines = 0

        for (sale in sales) {
            val items = sale.parsedItems
            totalLines += items.size
            linesWithCost += items.count { (it.unitCost ?: 0.0) > 0.0 }
            val breakdown = calculateSaleProfit(items, sale.orderDiscountAmount, sale.totalCost)
            totalRev += breakdown.netRevenueExclVat
            totalCost += breakdown.netCost
        }

        val roundedRev = round2(totalRev)
        val roundedCost = round2(totalCost)
        val grossProfit = round2(roundedRev - roundedCost)
        val marginPct = if (roundedRev > 0.0) round2((grossProfit / roundedRev) * 100.0) else 0.0
        return ProfitSummary(
            netRevenueExclVat = roundedRev,
            totalCost = roundedCost,
            grossProfit = grossProfit,
            marginPercent = marginPct,
            linesWithCostCount = linesWithCost,
            totalLinesCount = totalLines
        )
    }

    fun calculateMostProfitableProducts(
        sales: List<com.example.data.local.SaleEntity>,
        limit: Int = 5
    ): List<ProductProfitSummary> {
        data class Acc(
            val productId: String,
            val name: String,
            val unit: String,
            var qty: Double = 0.0,
            var revenue: Double = 0.0,
            var cost: Double = 0.0
        )

        val map = linkedMapOf<String, Acc>()
        for (sale in sales) {
            val items = sale.parsedItems
            val totalAfterLineDiscounts = items.sumOf { it.lineNet }
            val safeOrderDisc = sale.orderDiscountAmount.coerceIn(0.0, totalAfterLineDiscounts)

            for (item in items) {
                if (item.quantity <= 0.0) continue
                val netQty = item.remainingRefundableQty
                if (netQty <= 0.0) continue

                val qtyRatio = (netQty / item.quantity).coerceIn(0.0, 1.0)
                val lineNetAfterRefund = item.lineNet * qtyRatio
                val orderDiscShare = if (totalAfterLineDiscounts > 0.0) {
                    safeOrderDisc * (item.lineNet / totalAfterLineDiscounts) * qtyRatio
                } else {
                    0.0
                }
                val lineRev = max(0.0, lineNetAfterRefund - orderDiscShare)
                val lineCost = (item.unitCost ?: 0.0).coerceAtLeast(0.0) * netQty

                val key = item.productId.ifBlank { "${item.name}|${item.unit}" }
                val acc = map.getOrPut(key) {
                    Acc(
                        productId = item.productId,
                        name = item.name,
                        unit = item.unit
                    )
                }
                acc.qty += netQty
                acc.revenue += lineRev
                acc.cost += lineCost
            }
        }

        return map.values
            .map { acc ->
                val rev = round2(acc.revenue)
                val cost = round2(acc.cost)
                val profit = round2(rev - cost)
                val margin = if (rev > 0.0) round2((profit / rev) * 100.0) else 0.0
                ProductProfitSummary(
                    productId = acc.productId,
                    name = acc.name,
                    unit = acc.unit,
                    netQuantitySold = round2(acc.qty),
                    netRevenue = rev,
                    totalCost = cost,
                    grossProfit = profit,
                    marginPercent = margin
                )
            }
            .sortedByDescending { it.grossProfit }
            .take(limit)
    }

    fun calculateProfitTrend(
        sales: List<com.example.data.local.SaleEntity>,
        bucketLimit: Int = 7
    ): List<ProfitTrendBucket> {
        if (sales.isEmpty()) return emptyList()
        val sortFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val displayFmt = java.text.SimpleDateFormat("MM/dd", java.util.Locale.US)

        return sales
            .groupBy { sortFmt.format(java.util.Date(it.timestampMs)) }
            .entries
            .sortedBy { it.key }
            .takeLast(bucketLimit)
            .map { (sortKey, daySales) ->
                val summary = calculatePeriodProfitSummary(daySales)
                val label = displayFmt.format(java.util.Date(daySales.first().timestampMs))
                ProfitTrendBucket(
                    dateLabel = label,
                    sortKey = sortKey,
                    netRevenue = summary.netRevenueExclVat,
                    grossProfit = summary.grossProfit
                )
            }
    }

    // --- UTANG 2.0 LEDGER, PARTIAL PAYMENTS, OVERDUE & CREDIT LIMIT LOGIC ---

    fun normalizeCustomerKey(name: String?, phone: String?): String {
        val cleanPhone = phone.orEmpty().filter { it.isDigit() || it == '+' }.trim()
        val digitsOnly = cleanPhone.filter { it.isDigit() }
        if (digitsOnly.length >= 6) {
            return "ph:$digitsOnly"
        }
        val cleanName = name.orEmpty().trim().lowercase(java.util.Locale.US).replace(Regex("\\s+"), " ")
        return if (cleanName.isNotBlank()) "nm:$cleanName" else "unknown"
    }

    fun evaluateCreditLimit(
        currentUnpaidBalance: Double,
        newCreditAmount: Double,
        creditLimit: Double?,
        blockWhenExceeded: Boolean
    ): CreditLimitCheckResult {
        val limit = creditLimit ?: return CreditLimitCheckResult.Ok
        if (limit <= 0.0 || newCreditAmount <= 0.0) return CreditLimitCheckResult.Ok
        val projected = round2(currentUnpaidBalance.coerceAtLeast(0.0) + newCreditAmount)
        val exceeded = round2(projected - limit)
        if (exceeded <= 0.005) return CreditLimitCheckResult.Ok
        return if (blockWhenExceeded) {
            CreditLimitCheckResult.Blocked(projectedBalance = projected, creditLimit = limit, exceededBy = exceeded)
        } else {
            CreditLimitCheckResult.Warning(projectedBalance = projected, creditLimit = limit, exceededBy = exceeded)
        }
    }

    fun buildCustomerLedgerAccounts(
        sales: List<com.example.data.local.SaleEntity>,
        payments: List<com.example.data.local.CreditPaymentEntity>,
        profiles: List<com.example.data.local.CreditCustomerEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): List<CustomerLedgerAccount> {
        val profileMap = profiles.associateBy { it.customerKey }
        val creditSales = sales.filter { it.creditAmount > 0.0 }
        val salesByKey = creditSales.groupBy { normalizeCustomerKey(it.customerName, it.customerPhone) }
        val paymentsByKey = payments.groupBy {
            it.customerKey.ifBlank { normalizeCustomerKey(it.customerName, it.customerPhone) }
        }
        val allKeys = (salesByKey.keys + paymentsByKey.keys + profileMap.keys)
            .filter { it != "unknown" }
            .distinct()

        return allKeys.mapNotNull { key ->
            val custSales = salesByKey[key].orEmpty()
            val custPayments = paymentsByKey[key].orEmpty()
            val profile = profileMap[key]
            if (custSales.isEmpty() && profile == null) return@mapNotNull null

            val latestSale = custSales.maxByOrNull { it.timestampMs }
            val displayName = profile?.name?.takeIf { it.isNotBlank() }
                ?: latestSale?.customerName?.takeIf { it.isNotBlank() }
                ?: custPayments.firstOrNull()?.customerName?.takeIf { it.isNotBlank() }
                ?: "Unnamed Customer"
            val displayPhone = profile?.phone?.takeIf { it.isNotBlank() }
                ?: latestSale?.customerPhone?.takeIf { it.isNotBlank() }
                ?: custPayments.firstOrNull()?.customerPhone.orEmpty()

            val totalCredit = round2(custSales.sumOf { it.creditAmount })
            val totalRefunded = round2(custSales.sumOf { it.refundedAmount.coerceAtMost(it.creditAmount) })
            val currentBalance = round2(custSales.sumOf { it.remainingCreditBalance })
            val totalPaid = round2((totalCredit - totalRefunded - currentBalance).coerceAtLeast(0.0))

            val overdueSales = custSales.filter { it.isCreditOverdue(nowMs) }
            val overdueAmount = round2(overdueSales.sumOf { it.remainingCreditBalance })
            val earliestOverdue = overdueSales.mapNotNull { it.creditDueDateEpochMs }.minOrNull()
            val unpaidCount = custSales.count { it.creditStatus == CreditStatus.UNPAID.name && it.remainingCreditBalance > 0.005 }
            val latestTs = maxOf(
                custSales.maxOfOrNull { it.timestampMs } ?: 0L,
                custPayments.maxOfOrNull { it.timestampMs } ?: 0L,
                profile?.updatedAtMs ?: 0L
            )

            CustomerLedgerAccount(
                customerKey = key,
                customerName = displayName,
                customerPhone = displayPhone,
                totalCreditAmount = totalCredit,
                totalPaidAmount = totalPaid,
                totalRefundedAmount = totalRefunded,
                currentBalance = currentBalance,
                creditLimit = profile?.creditLimit,
                blockWhenExceeded = profile?.blockWhenExceeded ?: false,
                isOverdue = overdueAmount > 0.005,
                overdueAmount = overdueAmount,
                earliestOverdueDueDateMs = earliestOverdue,
                unpaidSalesCount = unpaidCount,
                totalSalesCount = custSales.size,
                latestActivityMs = latestTs
            )
        }.sortedWith(
            compareByDescending<CustomerLedgerAccount> { it.isOverdue }
                .thenByDescending { it.currentBalance }
                .thenByDescending { it.latestActivityMs }
        )
    }

    fun buildCustomerLedgerEntries(
        customerKey: String,
        sales: List<com.example.data.local.SaleEntity>,
        payments: List<com.example.data.local.CreditPaymentEntity>,
        nowMs: Long = System.currentTimeMillis()
    ): List<CustomerLedgerEntry> {
        data class RawEntry(
            val id: String,
            val timestampMs: Long,
            val orderPriority: Int,
            val type: LedgerEntryType,
            val reference: String,
            val description: String,
            val debit: Double,
            val credit: Double,
            val dueDateEpochMs: Long? = null,
            val isOverdue: Boolean = false
        )

        val custSales = sales.filter {
            it.creditAmount > 0.0 && normalizeCustomerKey(it.customerName, it.customerPhone) == customerKey
        }
        val saleMap = custSales.associateBy { it.id }
        val custPayments = payments.filter {
            it.saleId in saleMap ||
                it.customerKey == customerKey ||
                normalizeCustomerKey(it.customerName, it.customerPhone) == customerKey
        }
        val paymentsBySaleId = custPayments.groupBy { it.saleId }

        val raw = mutableListOf<RawEntry>()
        for (sale in custSales) {
            raw.add(
                RawEntry(
                    id = "sale_${sale.id}",
                    timestampMs = sale.timestampMs,
                    orderPriority = 0,
                    type = LedgerEntryType.CREDIT_SALE,
                    reference = sale.receiptNumber,
                    description = if (sale.paymentMethod == PaymentMethod.SPLIT.name) "Split Sale (Credit Portion)" else "Credit Purchase",
                    debit = round2(sale.creditAmount),
                    credit = 0.0,
                    dueDateEpochMs = sale.creditDueDateEpochMs,
                    isOverdue = sale.isCreditOverdue(nowMs)
                )
            )
            if (sale.refundedAmount > 0.005) {
                val creditRefund = round2(sale.refundedAmount.coerceAtMost(sale.creditAmount))
                raw.add(
                    RawEntry(
                        id = "refund_${sale.id}",
                        timestampMs = sale.timestampMs + 1L,
                        orderPriority = 1,
                        type = LedgerEntryType.REFUND,
                        reference = sale.receiptNumber,
                        description = "Refund Adjustment",
                        debit = 0.0,
                        credit = creditRefund
                    )
                )
            }
            // Legacy paid credits settled before Utang 2.0 payment logs existed
            val loggedPaidForSale = paymentsBySaleId[sale.id].orEmpty().sumOf { it.amount }
            val netOwedBeforePayments = (sale.creditAmount - sale.refundedAmount).coerceAtLeast(0.0)
            val inferredLegacyPaid = if (sale.creditStatus == CreditStatus.PAID.name) {
                (netOwedBeforePayments - loggedPaidForSale).coerceAtLeast(0.0)
            } else {
                (sale.creditPaidAmount - loggedPaidForSale).coerceAtLeast(0.0)
            }
            if (inferredLegacyPaid > 0.01) {
                raw.add(
                    RawEntry(
                        id = "legacy_pay_${sale.id}",
                        timestampMs = sale.timestampMs + 2L,
                        orderPriority = 2,
                        type = LedgerEntryType.PAYMENT,
                        reference = sale.receiptNumber,
                        description = "Credit Settled",
                        debit = 0.0,
                        credit = round2(inferredLegacyPaid)
                    )
                )
            }
        }

        for (p in custPayments) {
            val receiptRef = saleMap[p.saleId]?.receiptNumber ?: p.saleId
            val notePart = p.notes?.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
            raw.add(
                RawEntry(
                    id = "pay_${p.id}",
                    timestampMs = p.timestampMs,
                    orderPriority = 2,
                    type = LedgerEntryType.PAYMENT,
                    reference = receiptRef,
                    description = "Payment (${p.paymentMethod}) by ${p.cashierName}$notePart",
                    debit = 0.0,
                    credit = round2(p.amount)
                )
            )
        }

        val sorted = raw.sortedWith(compareBy<RawEntry> { it.timestampMs }.thenBy { it.orderPriority })
        var running = 0.0
        return sorted.map { entry ->
            running = round2((running + entry.debit - entry.credit).coerceAtLeast(0.0))
            CustomerLedgerEntry(
                id = entry.id,
                timestampMs = entry.timestampMs,
                type = entry.type,
                reference = entry.reference,
                description = entry.description,
                debitAmount = entry.debit,
                creditAmount = entry.credit,
                runningBalance = running,
                dueDateEpochMs = entry.dueDateEpochMs,
                isOverdue = entry.isOverdue
            )
        }
    }

    // --- SHIFT, CASH DRAWER & Z-REPORT LOGIC ---

    fun calculateZReportSummary(
        shift: com.example.data.local.ShiftEntity,
        sales: List<com.example.data.local.SaleEntity>,
        creditPayments: List<com.example.data.local.CreditPaymentEntity>,
        auditLogs: List<com.example.data.local.AuditLogEntity>,
        cashMovements: List<com.example.data.local.CashMovementEntity> = emptyList(),
        nowMs: Long = System.currentTimeMillis()
    ): ZReportSummary {
        val startMs = shift.openedAtMs
        val endMs = shift.closedAtMs ?: nowMs

        val shiftSales = sales.filter { it.timestampMs in startMs..endMs }
        val shiftPayments = creditPayments.filter { it.timestampMs in startMs..endMs }
        val shiftAudits = auditLogs.filter { it.timestampMs in startMs..endMs }
        val shiftMovements = cashMovements
            .filter { it.shiftId == shift.id }
            .sortedBy { it.timestampMs }

        // Group all credit payments by saleId so we can separate initial checkout cash/card from later Utang collections
        val allCashCreditPaysBySale = creditPayments
            .filter { it.paymentMethod == "CASH" }
            .groupBy { it.saleId }
            .mapValues { (_, list) -> list.sumOf { it.amount } }
        val allCardCreditPaysBySale = creditPayments
            .filter { it.paymentMethod == "CARD" }
            .groupBy { it.saleId }
            .mapValues { (_, list) -> list.sumOf { it.amount } }

        val grossSales = round2(shiftSales.sumOf { it.total })
        val discountsTotal = round2(shiftSales.sumOf { it.itemDiscountsTotal + it.orderDiscountAmount })
        val refundsTotal = round2(shiftSales.sumOf { it.refundedAmount })
        val vatTotal = round2(shiftSales.sumOf { it.vatAmount })
        val netSales = round2((grossSales - refundsTotal).coerceAtLeast(0.0))

        var cashSalesCollected = 0.0
        var cardSalesCollected = 0.0
        var qrSalesCollected = 0.0
        var creditSalesIssued = 0.0
        var cashRefunds = 0.0

        for (sale in shiftSales) {
            val saleInitialCash = (sale.cashPaid - (allCashCreditPaysBySale[sale.id] ?: 0.0)).coerceAtLeast(0.0)
            val saleInitialCard = (sale.cardPaid - (allCardCreditPaysBySale[sale.id] ?: 0.0)).coerceAtLeast(0.0)
            val saleQr = if (sale.qrPaid > 0.005) {
                sale.qrPaid
            } else if (sale.paymentMethod == PaymentMethod.QR_EWALLET.name) {
                sale.total
            } else {
                0.0
            }
            cashSalesCollected += saleInitialCash
            cardSalesCollected += saleInitialCard
            qrSalesCollected += saleQr
            creditSalesIssued += sale.creditAmount
            if (sale.refundedAmount > 0.005 && saleInitialCash > 0.005) {
                cashRefunds += sale.refundedAmount.coerceAtMost(saleInitialCash)
            }
        }

        val utangCashCollected = round2(shiftPayments.filter { it.paymentMethod == "CASH" }.sumOf { it.amount })
        val utangCardCollected = round2(shiftPayments.filter { it.paymentMethod == "CARD" }.sumOf { it.amount })

        val roundedCashSales = round2(cashSalesCollected)
        val roundedCardSales = round2(cardSalesCollected)
        val roundedQrSales = round2(qrSalesCollected)
        val roundedCreditIssued = round2(creditSalesIssued)
        val roundedCashRefunds = round2(cashRefunds)

        val cashInTotal = round2(
            shiftMovements
                .filter { it.type == CashMovementType.CASH_IN.name }
                .sumOf { it.amount.coerceAtLeast(0.0) }
        )
        val cashOutTotal = round2(
            shiftMovements
                .filter { it.type == CashMovementType.CASH_OUT.name }
                .sumOf { it.amount.coerceAtLeast(0.0) }
        )

        val computedExpected = round2(
            (shift.openingCash + roundedCashSales + utangCashCollected + cashInTotal - cashOutTotal - roundedCashRefunds)
                .coerceAtLeast(0.0)
        )
        val finalExpected = if (shift.status == ShiftStatus.CLOSED.name && shift.expectedCash != null) {
            round2(shift.expectedCash)
        } else {
            computedExpected
        }
        val counted = shift.countedCash?.let { round2(it) }
        val variance = when {
            shift.variance != null -> round2(shift.variance)
            counted != null -> round2(counted - finalExpected)
            else -> null
        }

        val voidsCount = shiftAudits.count { it.actionType == AuditActionType.VOID.name }
        val refundsCount = shiftSales.count { it.refundedAmount > 0.005 }

        return ZReportSummary(
            shiftId = shift.id,
            openedBy = shift.openedBy,
            closedBy = shift.closedBy,
            openedAtMs = shift.openedAtMs,
            closedAtMs = shift.closedAtMs,
            status = if (shift.status == ShiftStatus.CLOSED.name) ShiftStatus.CLOSED else ShiftStatus.OPEN,
            salesCount = shiftSales.size,
            voidsCount = voidsCount,
            refundsCount = refundsCount,
            grossSales = grossSales,
            discountsTotal = discountsTotal,
            refundsTotal = refundsTotal,
            vatTotal = vatTotal,
            netSales = netSales,
            cashSalesCollected = roundedCashSales,
            cardSalesCollected = roundedCardSales,
            qrSalesCollected = roundedQrSales,
            creditSalesIssued = roundedCreditIssued,
            utangCashCollected = utangCashCollected,
            utangCardCollected = utangCardCollected,
            cashRefunds = roundedCashRefunds,
            cashInTotal = cashInTotal,
            cashOutTotal = cashOutTotal,
            cashMovements = shiftMovements,
            openingCash = round2(shift.openingCash),
            expectedCash = finalExpected,
            countedCash = counted,
            variance = variance,
            notes = shift.notes
        )
    }
}
