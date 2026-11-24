package com.example.data.model

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToLong

enum class StaffRole { ADMIN, CASHIER }

enum class DiscountType { NONE, PERCENT, FIXED }

enum class PaymentMethod { CASH, CARD, SPLIT, CREDIT }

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
data class CartItem(
    val productId: String,
    val name: String,
    val sku: String,
    val unit: String,
    val unitPrice: Double,
    val quantity: Double = 1.0,
    val discountType: DiscountType = DiscountType.NONE,
    val discountValue: Double = 0.0,
    val expiryDateEpochMs: Long? = null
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
    val refundedQty: Double = 0.0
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
    }

    fun toFirestoreMap(): Map<String, Any> = mapOf(
        "productId" to productId,
        "name" to name,
        "unit" to unit,
        "quantity" to quantity,
        "unitPrice" to unitPrice,
        "discountAmount" to discountAmount,
        "refundedQty" to refundedQty
    )

    companion object {
        fun fromJson(obj: JSONObject): SaleLineItem = SaleLineItem(
            productId = obj.optString("productId", ""),
            name = obj.optString("name", ""),
            unit = obj.optString("unit", "PCs"),
            quantity = obj.optDouble("quantity", 1.0),
            unitPrice = obj.optDouble("unitPrice", 0.0),
            discountAmount = obj.optDouble("discountAmount", 0.0),
            refundedQty = obj.optDouble("refundedQty", 0.0)
        )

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
    val isExpired: Boolean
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
    val latestTimestampMs: Long
)

@Immutable
data class RecentCreditCustomer(
    val name: String,
    val phone: String
)

@Immutable
data class SyncStatusUi(
    val state: SyncConnectionState = SyncConnectionState.LOCAL_ONLY,
    val pendingCount: Int = 0,
    val ownerEmail: String? = null,
    val lastSyncedAtMs: Long? = null,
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

    fun calculateRefundAmount(
        saleItems: List<SaleLineItem>,
        refundQuantities: Map<String, Double>,
        vatRate: Double
    ): Double {
        var netRefund = 0.0
        for (item in saleItems) {
            val reqQty = (refundQuantities[item.productId] ?: 0.0)
                .coerceIn(0.0, item.remainingRefundableQty)
            if (reqQty > 0.0 && item.quantity > 0.0) {
                val effectiveUnitNet = item.lineNet / item.quantity
                netRefund += effectiveUnitNet * reqQty
            }
        }
        val withVat = netRefund * (1.0 + (vatRate.coerceIn(0.0, 100.0) / 100.0))
        return round2(withVat)
    }
}
