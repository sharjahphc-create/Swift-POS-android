package com.example.data.model

import androidx.compose.runtime.Immutable
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max

enum class RestockUrgency(val priority: Int) {
    OUT_OF_STOCK(0),
    CRITICAL(1),
    SOON(2),
    HEALTHY(3)
}

@Immutable
data class SmartRestockItem(
    val product: ProductEntity,
    val totalSoldInWindow: Double,
    val effectiveDaysUsed: Int,
    val avgDailySales: Double,
    val estimatedDaysUntilStockout: Double?,
    val urgency: RestockUrgency,
    val suggestedOrderQty: Double,
    val estimatedOrderCost: Double?
)

@Immutable
data class SmartRestockReport(
    val lookbackDays: Int,
    val targetCoverDays: Int,
    val effectiveDaysUsed: Int,
    val items: List<SmartRestockItem>,
    val outOfStockCount: Int,
    val criticalCount: Int,
    val soonCount: Int,
    val healthyCount: Int
) {
    val urgentItems: List<SmartRestockItem>
        get() = items.filter { it.urgency != RestockUrgency.HEALTHY }

    val urgentCount: Int
        get() = outOfStockCount + criticalCount + soonCount
}

@Immutable
data class RestockShareLine(
    val productName: String,
    val unit: String,
    val currentStock: Double,
    val orderQty: Double,
    val urgency: RestockUrgency,
    val estimatedDaysUntilStockout: Double?,
    val unitCost: Double = 0.0
)

/**
 * 100% on-device, zero-cost Smart Restock calculation engine.
 * Computes daily sales velocity, estimated days until stockout, urgency grouping,
 * suggested supplier reorder quantities, and plain-text WhatsApp/SMS share lists.
 */
object SmartRestockEngine {

    const val DEFAULT_LOOKBACK_DAYS = 30
    const val DEFAULT_TARGET_COVER_DAYS = 14
    const val CRITICAL_DAYS_THRESHOLD = 3.0
    const val SOON_DAYS_THRESHOLD = 7.0

    fun computeRestockReport(
        products: List<ProductEntity>,
        sales: List<SaleEntity>,
        lookbackDays: Int = DEFAULT_LOOKBACK_DAYS,
        targetCoverDays: Int = DEFAULT_TARGET_COVER_DAYS,
        nowMs: Long = System.currentTimeMillis()
    ): SmartRestockReport {
        val safeLookback = lookbackDays.coerceIn(1, 365)
        val safeCover = targetCoverDays.coerceIn(1, 180)
        val windowStartMs = nowMs - safeLookback.toLong() * PosCalculations.MILLIS_PER_DAY

        // Adapt denominator for newly started stores so recent daily velocity isn't diluted
        val earliestSaleMs = sales.minOfOrNull { it.timestampMs }
        val effectiveDays = if (earliestSaleMs == null) {
            safeLookback
        } else {
            val elapsedDays = (((nowMs - earliestSaleMs).coerceAtLeast(0L)) / PosCalculations.MILLIS_PER_DAY).toInt() + 1
            elapsedDays.coerceIn(1, safeLookback)
        }

        val soldByProductId = mutableMapOf<String, Double>()
        val soldByProductName = mutableMapOf<String, Double>()

        for (sale in sales) {
            if (sale.timestampMs < windowStartMs || sale.timestampMs > nowMs) continue
            for (line in sale.parsedItems) {
                val netSold = line.remainingRefundableQty
                if (netSold <= 0.0) continue
                if (line.productId.isNotBlank()) {
                    soldByProductId[line.productId] = (soldByProductId[line.productId] ?: 0.0) + netSold
                }
                val normName = line.name.trim().lowercase(Locale.US)
                if (normName.isNotBlank()) {
                    soldByProductName[normName] = (soldByProductName[normName] ?: 0.0) + netSold
                }
            }
        }

        val items = products.map { product ->
            val totalSold = PosCalculations.round2(
                soldByProductId[product.id]
                    ?: soldByProductName[product.name.trim().lowercase(Locale.US)]
                    ?: 0.0
            )
            val avgDaily = if (totalSold > 0.0) {
                PosCalculations.round2(totalSold / effectiveDays.toDouble())
            } else {
                0.0
            }

            val daysUntilStockout: Double? = when {
                product.stock <= 0.0 -> 0.0
                avgDaily > 0.0 -> PosCalculations.round2(product.stock / avgDaily)
                else -> null
            }

            val urgency = classifyUrgency(
                stock = product.stock,
                minStock = product.minStock,
                estimatedDaysUntilStockout = daysUntilStockout
            )

            val suggestedQty = computeSuggestedOrderQty(
                stock = product.stock,
                minStock = product.minStock,
                avgDailySales = avgDaily,
                targetCoverDays = safeCover,
                urgency = urgency
            )

            val estCost = if (product.cost > 0.0 && suggestedQty > 0.0) {
                PosCalculations.round2(product.cost * suggestedQty)
            } else {
                null
            }

            SmartRestockItem(
                product = product,
                totalSoldInWindow = totalSold,
                effectiveDaysUsed = effectiveDays,
                avgDailySales = avgDaily,
                estimatedDaysUntilStockout = daysUntilStockout,
                urgency = urgency,
                suggestedOrderQty = suggestedQty,
                estimatedOrderCost = estCost
            )
        }.sortedWith(
            compareBy<SmartRestockItem> { it.urgency.priority }
                .thenBy { it.estimatedDaysUntilStockout ?: Double.MAX_VALUE }
                .thenByDescending { it.avgDailySales }
                .thenBy { it.product.name.lowercase(Locale.US) }
        )

        return SmartRestockReport(
            lookbackDays = safeLookback,
            targetCoverDays = safeCover,
            effectiveDaysUsed = effectiveDays,
            items = items,
            outOfStockCount = items.count { it.urgency == RestockUrgency.OUT_OF_STOCK },
            criticalCount = items.count { it.urgency == RestockUrgency.CRITICAL },
            soonCount = items.count { it.urgency == RestockUrgency.SOON },
            healthyCount = items.count { it.urgency == RestockUrgency.HEALTHY }
        )
    }

    fun classifyUrgency(
        stock: Double,
        minStock: Double,
        estimatedDaysUntilStockout: Double?
    ): RestockUrgency {
        if (stock <= 0.0) return RestockUrgency.OUT_OF_STOCK
        if ((estimatedDaysUntilStockout != null && estimatedDaysUntilStockout <= CRITICAL_DAYS_THRESHOLD) ||
            (minStock > 0.0 && stock <= minStock * 0.5)
        ) {
            return RestockUrgency.CRITICAL
        }
        if ((estimatedDaysUntilStockout != null && estimatedDaysUntilStockout <= SOON_DAYS_THRESHOLD) ||
            stock <= minStock
        ) {
            return RestockUrgency.SOON
        }
        return RestockUrgency.HEALTHY
    }

    fun computeSuggestedOrderQty(
        stock: Double,
        minStock: Double,
        avgDailySales: Double,
        targetCoverDays: Int,
        urgency: RestockUrgency
    ): Double {
        val safeStock = stock.coerceAtLeast(0.0)
        val velocityTarget = avgDailySales * targetCoverDays.toDouble()
        val safetyTarget = minStock * 2.0
        val desiredStock = max(velocityTarget, safetyTarget)
        val rawDeficit = (desiredStock - safeStock).coerceAtLeast(0.0)

        return when {
            rawDeficit > 0.0 -> ceil(rawDeficit).coerceAtLeast(1.0)
            urgency == RestockUrgency.OUT_OF_STOCK -> max(ceil(safetyTarget), 10.0)
            urgency != RestockUrgency.HEALTHY -> max(ceil(minStock), 5.0)
            else -> 0.0
        }
    }

    fun buildShareableRestockText(
        storeName: String,
        currencyCode: String,
        lines: List<RestockShareLine>,
        strings: AppStrings,
        includeEstimatedCost: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val activeLines = lines.filter { it.orderQty > 0.0 }
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val dateStr = dateFmt.format(Date(nowMs))

        val sb = StringBuilder()
        sb.appendLine("${storeName.ifBlank { "SwiftPOS" }} - ${strings.restockList} ($dateStr)")
        sb.appendLine("--------------------------------")

        if (activeLines.isEmpty()) {
            sb.appendLine(strings.noRestockNeeded)
            return sb.toString().trim()
        }

        val sections = listOf(
            RestockUrgency.OUT_OF_STOCK to strings.urgencyOutOfStock,
            RestockUrgency.CRITICAL to strings.urgencyCritical,
            RestockUrgency.SOON to strings.urgencySoon,
            RestockUrgency.HEALTHY to strings.urgencyHealthy
        )

        var totalEstimatedCost = 0.0
        var hasAnyCost = false

        for ((urgency, title) in sections) {
            val group = activeLines.filter { it.urgency == urgency }
            if (group.isEmpty()) continue
            sb.appendLine()
            sb.appendLine("[${title.uppercase(Locale.US)}]")
            for (line in group) {
                val qtyStr = SmsHelper.formatQuantity(line.orderQty)
                val stockStr = SmsHelper.formatQuantity(line.currentStock)
                val daysTag = when {
                    line.currentStock <= 0.0 -> ""
                    line.estimatedDaysUntilStockout != null -> {
                        val d = String.format(Locale.US, "%.1f", line.estimatedDaysUntilStockout)
                        ", ~${d}d"
                    }
                    else -> ""
                }
                val costSuffix = if (includeEstimatedCost && line.unitCost > 0.0) {
                    val lineCost = PosCalculations.round2(line.unitCost * line.orderQty)
                    totalEstimatedCost += lineCost
                    hasAnyCost = true
                    " (${SupportedLocales.formatMoney(lineCost, currencyCode)})"
                } else {
                    ""
                }
                sb.appendLine("- ${line.productName}: $qtyStr ${line.unit} [Stock: $stockStr$daysTag]$costSuffix")
            }
        }

        sb.appendLine()
        sb.appendLine("--------------------------------")
        sb.appendLine("${strings.total}: ${activeLines.size} items")
        if (includeEstimatedCost && hasAnyCost) {
            sb.appendLine("${strings.costLabel}: ~${SupportedLocales.formatMoney(PosCalculations.round2(totalEstimatedCost), currencyCode)}")
        }
        return sb.toString().trim()
    }
}
