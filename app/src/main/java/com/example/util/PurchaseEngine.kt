package com.example.util

import androidx.compose.runtime.Immutable
import com.example.data.local.PurchaseEntity
import com.example.data.local.SupplierEntity
import com.example.data.local.SupplierPaymentEntity
import com.example.data.model.PosCalculations
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class PurchaseLineItem(
    val productId: String,
    val productName: String,
    val unit: String = "PCs",
    val quantity: Double,
    val unitCost: Double,
    val expiryDateEpochMs: Long? = null
) {
    val lineTotal: Double
        get() = PosCalculations.round2(quantity.coerceAtLeast(0.0) * unitCost.coerceAtLeast(0.0))

    fun toJson(): JSONObject = JSONObject().apply {
        put("productId", productId)
        put("productName", productName)
        put("unit", unit)
        put("quantity", quantity)
        put("unitCost", unitCost)
        expiryDateEpochMs?.let { put("expiryDateEpochMs", it) }
    }

    companion object {
        fun fromJson(obj: JSONObject): PurchaseLineItem {
            val expMs = if (obj.has("expiryDateEpochMs") && !obj.isNull("expiryDateEpochMs")) {
                obj.optLong("expiryDateEpochMs")
            } else {
                null
            }
            return PurchaseLineItem(
                productId = obj.optString("productId", "").trim(),
                productName = obj.optString("productName", "").trim(),
                unit = obj.optString("unit", "PCs").ifBlank { "PCs" },
                quantity = obj.optDouble("quantity", 0.0).takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0,
                unitCost = obj.optDouble("unitCost", 0.0).takeIf { !it.isNaN() && !it.isInfinite() }?.coerceAtLeast(0.0) ?: 0.0,
                expiryDateEpochMs = expMs
            )
        }

        fun listToJsonString(items: List<PurchaseLineItem>): String {
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJsonString(json: String): List<PurchaseLineItem> {
            if (json.isBlank()) return emptyList()
            return try {
                val arr = JSONArray(json)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val parsed = fromJson(obj)
                        if (parsed.productId.isNotBlank() && parsed.quantity > 0.0) {
                            add(parsed)
                        }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}

enum class SupplierLedgerEntryType { PURCHASE, PAYMENT }

@Immutable
data class SupplierLedgerEntry(
    val id: String,
    val type: SupplierLedgerEntryType,
    val timestampMs: Long,
    val title: String,
    val subtitle: String,
    val amountDelta: Double, // positive increases balance owed (unpaid purchase portion), negative decreases balance owed (payment)
    val grossAmount: Double,
    val runningBalance: Double,
    val purchaseId: String? = null
)

@Immutable
data class SupplierPayableSummary(
    val supplier: SupplierEntity,
    val totalPurchased: Double,
    val totalPaidAtPurchase: Double,
    val totalLaterPayments: Double,
    val totalPaid: Double,
    val balanceOwed: Double,
    val purchasesCount: Int,
    val unpaidPurchasesCount: Int,
    val latestActivityMs: Long
)

/**
 * Pure domain calculations for supplier purchases, weighted-average unit cost updates,
 * and supplier payable ledger summaries.
 */
object PurchaseEngine {

    val PAYMENT_METHODS: List<String> = listOf("CASH", "CARD", "BANK_TRANSFER")

    /**
     * Computes new weighted-average unit cost when receiving [addedQty] units at [newUnitCost]
     * on top of [currentStock] units currently valued at [currentCost].
     *
     * Formula: ((currentStock * currentCost) + (addedQty * newUnitCost)) / (currentStock + addedQty)
     */
    fun calculateWeightedAverageCost(
        currentStock: Double,
        currentCost: Double,
        addedQty: Double,
        newUnitCost: Double
    ): Double {
        val safeQty = addedQty.coerceAtLeast(0.0)
        val safeNewCost = newUnitCost.coerceAtLeast(0.0)
        val safeOldCost = currentCost.coerceAtLeast(0.0)
        if (safeQty <= 0.0001) return PosCalculations.round2(safeOldCost)
        val safeOldStock = currentStock.coerceAtLeast(0.0)
        if (safeOldStock <= 0.0001) return PosCalculations.round2(safeNewCost)
        val totalUnits = safeOldStock + safeQty
        val weighted = ((safeOldStock * safeOldCost) + (safeQty * safeNewCost)) / totalUnits
        return PosCalculations.round2(weighted)
    }

    fun calculatePurchaseTotal(items: List<PurchaseLineItem>): Double =
        PosCalculations.round2(items.sumOf { it.lineTotal })

    /**
     * Builds payable summaries across all known suppliers (and any supplier IDs referenced by purchases).
     * Sorted with highest balance owed first, then latest activity.
     */
    fun buildSupplierPayableSummaries(
        suppliers: List<SupplierEntity>,
        purchases: List<PurchaseEntity>,
        payments: List<SupplierPaymentEntity>
    ): List<SupplierPayableSummary> {
        val supplierById = linkedMapOf<String, SupplierEntity>()
        suppliers.forEach { supplierById[it.id] = it }
        purchases.forEach { p ->
            if (p.supplierId !in supplierById) {
                supplierById[p.supplierId] = SupplierEntity(
                    id = p.supplierId,
                    name = p.supplierName.ifBlank { "Supplier" },
                    createdAtMs = p.createdAtMs,
                    updatedAtMs = p.createdAtMs
                )
            }
        }
        payments.forEach { pay ->
            if (pay.supplierId !in supplierById) {
                supplierById[pay.supplierId] = SupplierEntity(
                    id = pay.supplierId,
                    name = pay.supplierName.ifBlank { "Supplier" },
                    createdAtMs = pay.timestampMs,
                    updatedAtMs = pay.timestampMs
                )
            }
        }

        val purchasesBySupplier = purchases.groupBy { it.supplierId }
        val paymentsBySupplier = payments.groupBy { it.supplierId }

        return supplierById.values.map { sup ->
            val supPurchases = purchasesBySupplier[sup.id].orEmpty()
            val supPayments = paymentsBySupplier[sup.id].orEmpty()

            val totalPurchased = PosCalculations.round2(supPurchases.sumOf { it.totalAmount.coerceAtLeast(0.0) })
            val totalPaidAtPurchase = PosCalculations.round2(
                supPurchases.sumOf { it.paidAmount.coerceIn(0.0, it.totalAmount.coerceAtLeast(0.0)) }
            )
            val totalLaterPayments = PosCalculations.round2(supPayments.sumOf { it.amount.coerceAtLeast(0.0) })
            val totalPaid = PosCalculations.round2((totalPaidAtPurchase + totalLaterPayments).coerceAtMost(totalPurchased))
            val balanceOwed = PosCalculations.round2((totalPurchased - totalPaidAtPurchase - totalLaterPayments).coerceAtLeast(0.0))

            // Count invoices that had an initial unpaid portion (capped at 0 if supplier account is settled)
            val unpaidInvoices = if (balanceOwed <= 0.005) {
                0
            } else {
                supPurchases.count { (it.totalAmount - it.paidAmount) > 0.005 }
            }

            val latestMs = maxOf(
                sup.updatedAtMs,
                supPurchases.maxOfOrNull { it.dateEpochMs } ?: 0L,
                supPayments.maxOfOrNull { it.timestampMs } ?: 0L
            )

            SupplierPayableSummary(
                supplier = sup,
                totalPurchased = totalPurchased,
                totalPaidAtPurchase = totalPaidAtPurchase,
                totalLaterPayments = totalLaterPayments,
                totalPaid = totalPaid,
                balanceOwed = balanceOwed,
                purchasesCount = supPurchases.size,
                unpaidPurchasesCount = unpaidInvoices,
                latestActivityMs = latestMs
            )
        }.sortedWith(
            compareByDescending<SupplierPayableSummary> { it.balanceOwed }
                .thenByDescending { it.latestActivityMs }
                .thenBy { it.supplier.name.lowercase() }
        )
    }

    /**
     * Builds a chronological supplier payable ledger statement (purchases + payments)
     * with running balance owed, returned newest first for UI display.
     */
    fun buildSupplierLedgerEntries(
        supplierId: String,
        purchases: List<PurchaseEntity>,
        payments: List<SupplierPaymentEntity>
    ): List<SupplierLedgerEntry> {
        data class RawEvent(
            val id: String,
            val type: SupplierLedgerEntryType,
            val timestampMs: Long,
            val title: String,
            val subtitle: String,
            val amountDelta: Double,
            val grossAmount: Double,
            val purchaseId: String?
        )

        val events = mutableListOf<RawEvent>()
        purchases.filter { it.supplierId == supplierId }.forEach { p ->
            val unpaidPortion = PosCalculations.round2((p.totalAmount - p.paidAmount).coerceAtLeast(0.0))
            val itemCount = p.parsedItems.size
            val invoiceLabel = p.invoiceNumber.ifBlank { p.id.takeLast(6) }
            events += RawEvent(
                id = "evt_pur_${p.id}",
                type = SupplierLedgerEntryType.PURCHASE,
                timestampMs = p.dateEpochMs,
                title = "Invoice #$invoiceLabel",
                subtitle = "$itemCount item(s) • Paid at receipt: ${String.format(java.util.Locale.US, "%.2f", p.paidAmount)}",
                amountDelta = unpaidPortion,
                grossAmount = p.totalAmount,
                purchaseId = p.id
            )
        }
        payments.filter { it.supplierId == supplierId }.forEach { pay ->
            val notePart = if (pay.notes.isNotBlank()) " • ${pay.notes}" else ""
            events += RawEvent(
                id = "evt_pay_${pay.id}",
                type = SupplierLedgerEntryType.PAYMENT,
                timestampMs = pay.timestampMs,
                title = "Supplier Payment (${pay.paymentMethod})",
                subtitle = "By ${pay.paidBy}$notePart",
                amountDelta = -PosCalculations.round2(pay.amount.coerceAtLeast(0.0)),
                grossAmount = pay.amount,
                purchaseId = pay.purchaseId
            )
        }

        val chronological = events.sortedWith(compareBy<RawEvent> { it.timestampMs }.thenBy { it.type.ordinal })
        var running = 0.0
        val computed = chronological.map { ev ->
            running = PosCalculations.round2((running + ev.amountDelta).coerceAtLeast(0.0))
            SupplierLedgerEntry(
                id = ev.id,
                type = ev.type,
                timestampMs = ev.timestampMs,
                title = ev.title,
                subtitle = ev.subtitle,
                amountDelta = ev.amountDelta,
                grossAmount = ev.grossAmount,
                runningBalance = running,
                purchaseId = ev.purchaseId
            )
        }
        return computed.reversed()
    }
}
