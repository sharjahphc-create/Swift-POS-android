package com.example.util

import com.example.data.local.BatchEntity
import com.example.data.local.ProductEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.BatchAllocation
import com.example.data.model.CartItem
import com.example.data.model.DiscountType
import com.example.data.model.ExpiryMarkdownEngine
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong

data class ExpiryDateWarning(
    val isPast: Boolean = false,
    val isEarlierThanExisting: Boolean = false,
    val existingLaterExpiryMs: Long? = null
) {
    val hasWarning: Boolean get() = isPast || isEarlierThanExisting
}

/**
 * Pure domain logic for product batch management:
 * - Same-expiry-date matching (calendar day or both null)
 * - FEFO (First Expired, First Out) ordering and deduction allocation
 * - Per-batch expiry markdown evaluation with automatic cart line splitting
 * - Exact batch restoration on partial/full sale refunds
 * - Offline multi-device batch reconciliation with the stock ledger
 */
object BatchManager {

    const val EPSILON = 0.0001

    fun roundQty(qty: Double): Double = (qty * 1000.0).roundToLong() / 1000.0

    fun expiryDayKey(epochMs: Long?): String? {
        if (epochMs == null) return null
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date(epochMs))
    }

    fun isSameExpiryDate(a: Long?, b: Long?): Boolean {
        if (a == null && b == null) return true
        if (a == null || b == null) return false
        return expiryDayKey(a) == expiryDayKey(b)
    }

    /**
     * Converts a Month / Year shortcut (1-based month: 1 = Jan .. 12 = Dec) to the last calendar
     * day of that month at 12:00:00 UTC so the formatted yyyy-MM-dd date is identical across
     * common timezones and handles leap years accurately (e.g. Feb 2028 -> 2028-02-29).
     */
    fun lastDayOfMonthEpochMs(year: Int, month1Based: Int): Long {
        val safeMonth = month1Based.coerceIn(1, 12)
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, safeMonth - 1)
            set(Calendar.DAY_OF_MONTH, 1)
            val lastDay = getActualMaximum(Calendar.DAY_OF_MONTH)
            set(Calendar.DAY_OF_MONTH, lastDay)
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    /**
     * Evaluates whether a proposed expiry date is already in the past or earlier than an existing
     * active batch of the same product. Used to prompt confirmation (warning, not a hard block).
     */
    fun evaluateExpiryWarning(
        newExpiryMs: Long?,
        existingBatches: List<BatchEntity>,
        nowMs: Long = System.currentTimeMillis(),
        excludeBatchId: String? = null
    ): ExpiryDateWarning {
        if (newExpiryMs == null) return ExpiryDateWarning()
        val newKey = expiryDayKey(newExpiryMs) ?: return ExpiryDateWarning()
        val todayKey = expiryDayKey(nowMs) ?: ""
        val isPast = newKey < todayKey

        val activeWithDates = existingBatches.filter { batch ->
            batch.id != excludeBatchId &&
                batch.quantity > EPSILON &&
                batch.expiryDateEpochMs != null
        }
        val laterBatch = activeWithDates
            .filter { batch ->
                val existingKey = expiryDayKey(batch.expiryDateEpochMs)
                existingKey != null && newKey < existingKey
            }
            .maxByOrNull { it.expiryDateEpochMs ?: Long.MIN_VALUE }

        return ExpiryDateWarning(
            isPast = isPast,
            isEarlierThanExisting = laterBatch != null,
            existingLaterExpiryMs = laterBatch?.expiryDateEpochMs
        )
    }

    /**
     * FEFO order: earliest non-null expiryDateEpochMs first, null expiry batches last,
     * tie-breaking by receivedAtMs then id for deterministic behavior.
     */
    fun sortFefo(batches: List<BatchEntity>): List<BatchEntity> {
        return batches.sortedWith(
            compareBy<BatchEntity>(
                { it.expiryDateEpochMs == null },
                { it.expiryDateEpochMs ?: Long.MAX_VALUE },
                { it.receivedAtMs },
                { it.id }
            )
        )
    }

    fun activeBatchesFefo(batches: List<BatchEntity>): List<BatchEntity> {
        return sortFefo(batches.filter { it.quantity > EPSILON })
    }

    fun earliestActiveExpiryMs(batches: List<BatchEntity>): Long? {
        return activeBatchesFefo(batches)
            .firstOrNull { it.expiryDateEpochMs != null }
            ?.expiryDateEpochMs
    }

    fun totalStock(batches: List<BatchEntity>): Double {
        return roundQty(batches.sumOf { it.quantity.coerceAtLeast(0.0) })
    }

    /**
     * Authoritative available stock for a product: sum of its batch quantities when batches exist,
     * falling back to product.stock (clamped >= 0) when no batch rows are present.
     */
    fun availableStock(product: ProductEntity, productBatches: List<BatchEntity>): Double {
        return if (productBatches.isNotEmpty()) {
            totalStock(productBatches)
        } else {
            roundQty(product.stock.coerceAtLeast(0.0))
        }
    }

    /**
     * Allocates [requestedQty] across [batches] in FEFO order, spilling from earliest-expiring
     * batch into subsequent batches as needed.
     */
    fun allocateFefo(
        batches: List<BatchEntity>,
        requestedQty: Double
    ): List<BatchAllocation> {
        if (requestedQty <= EPSILON) return emptyList()
        val ordered = activeBatchesFefo(batches)
        val allocations = mutableListOf<BatchAllocation>()
        var remaining = requestedQty

        for (batch in ordered) {
            if (remaining <= EPSILON) break
            val take = roundQty(min(remaining, batch.quantity))
            if (take > EPSILON) {
                allocations += BatchAllocation(
                    batchId = batch.id,
                    quantity = take,
                    expiryDateEpochMs = batch.expiryDateEpochMs,
                    costPerUnit = batch.costPerUnit
                )
                remaining = roundQty((remaining - take).coerceAtLeast(0.0))
            }
        }
        return allocations
    }

    /**
     * Builds one or more [CartItem] lines for [product] with [totalQty] units by allocating FEFO
     * across [productBatches] and evaluating [ExpiryMarkdownEngine] per batch.
     *
     * If the requested quantity spans batches with different effective markdown percentages,
     * the product is split into distinct price lines (one line per markdown tier).
     */
    fun buildCartLinesForProduct(
        product: ProductEntity,
        productBatches: List<BatchEntity>,
        totalQty: Double,
        settings: StoreSettingsEntity,
        nowMs: Long = System.currentTimeMillis(),
        forceExpiryDiscountPercent: Double? = null
    ): List<CartItem> {
        val safeTotal = roundQty(totalQty.coerceAtLeast(0.0))
        if (safeTotal <= EPSILON) return emptyList()

        val active = activeBatchesFefo(productBatches)
        if (active.isEmpty()) {
            val pct = when {
                forceExpiryDiscountPercent != null -> forceExpiryDiscountPercent.coerceIn(0.0, 95.0)
                settings.expiryMarkdownEnabled && settings.expiryAutoCartDiscount -> {
                    ExpiryMarkdownEngine.suggestMarkdown(product, settings, nowMs)?.suggestedDiscountPercent ?: 0.0
                }
                else -> 0.0
            }
            val discountType = if (pct > 0.0) DiscountType.PERCENT else DiscountType.NONE
            return listOf(
                CartItem(
                    productId = product.id,
                    name = product.name,
                    sku = product.sku,
                    unit = product.unit,
                    unitPrice = product.price,
                    quantity = safeTotal,
                    discountType = discountType,
                    discountValue = pct,
                    expiryDateEpochMs = product.expiryDateEpochMs,
                    unitCost = product.cost.takeIf { it > 0.0 },
                    lineKey = buildLineKey(product.id, discountType, pct, null)
                )
            )
        }

        data class Slice(
            val allocation: BatchAllocation?,
            val qty: Double,
            val expiryMs: Long?,
            val costPerUnit: Double,
            val discountPercent: Double
        )

        val slices = mutableListOf<Slice>()
        var remaining = safeTotal

        for (batch in active) {
            if (remaining <= EPSILON) break
            val take = roundQty(min(remaining, batch.quantity))
            if (take <= EPSILON) continue

            val pct = when {
                forceExpiryDiscountPercent != null -> forceExpiryDiscountPercent.coerceIn(0.0, 95.0)
                settings.expiryMarkdownEnabled && settings.expiryAutoCartDiscount -> {
                    ExpiryMarkdownEngine.suggestMarkdownForBatch(product, batch, settings, nowMs)
                        ?.suggestedDiscountPercent ?: 0.0
                }
                else -> 0.0
            }
            slices += Slice(
                allocation = BatchAllocation(
                    batchId = batch.id,
                    quantity = take,
                    expiryDateEpochMs = batch.expiryDateEpochMs,
                    costPerUnit = batch.costPerUnit
                ),
                qty = take,
                expiryMs = batch.expiryDateEpochMs,
                costPerUnit = batch.costPerUnit,
                discountPercent = PosCalculations.round2(pct)
            )
            remaining = roundQty((remaining - take).coerceAtLeast(0.0))
        }

        // If cashier sells more than currently tracked in batches, add overflow at base price (0% markdown)
        if (remaining > EPSILON) {
            slices += Slice(
                allocation = null,
                qty = remaining,
                expiryMs = null,
                costPerUnit = product.cost,
                discountPercent = 0.0
            )
        }

        // Group slices by effective markdown percent while preserving FEFO order of first appearance
        val grouped = LinkedHashMap<Double, MutableList<Slice>>()
        for (slice in slices) {
            grouped.getOrPut(slice.discountPercent) { mutableListOf() }.add(slice)
        }

        return grouped.entries.map { (pct, groupSlices) ->
            val groupQty = roundQty(groupSlices.sumOf { it.qty })
            val allocs = groupSlices.mapNotNull { it.allocation }
            val weightedCost = if (groupQty > EPSILON) {
                PosCalculations.round2(groupSlices.sumOf { it.costPerUnit * it.qty } / groupQty)
            } else {
                product.cost
            }
            val discountType = if (pct > 0.0) DiscountType.PERCENT else DiscountType.NONE
            val firstBatchId = allocs.firstOrNull()?.batchId
            val firstExpiry = groupSlices.firstOrNull { it.expiryMs != null }?.expiryMs
            CartItem(
                productId = product.id,
                name = product.name,
                sku = product.sku,
                unit = product.unit,
                unitPrice = product.price,
                quantity = groupQty,
                discountType = discountType,
                discountValue = pct,
                expiryDateEpochMs = firstExpiry,
                unitCost = weightedCost.takeIf { it > 0.0 } ?: product.cost.takeIf { it > 0.0 },
                lineKey = buildLineKey(product.id, discountType, pct, firstExpiry),
                batchId = firstBatchId,
                batchAllocations = allocs
            )
        }
    }

    fun buildLineKey(
        productId: String,
        discountType: DiscountType,
        discountValue: Double,
        expiryMs: Long?
    ): String {
        val discPart = if (discountType == DiscountType.NONE || discountValue <= 0.0) {
            "base"
        } else {
            "${discountType.name}_${PosCalculations.round2(discountValue)}"
        }
        val expPart = expiryDayKey(expiryMs) ?: "none"
        return "$productId|$discPart|$expPart"
    }

    /**
     * Determines which exact batch allocations should be restored when refunding [refundQty]
     * from [item], taking into account [item.refundedQty] already refunded earlier.
     */
    fun computeRefundBatchRestorations(
        item: SaleLineItem,
        refundQty: Double
    ): List<BatchAllocation> {
        val safeRefund = roundQty(refundQty.coerceIn(0.0, item.remainingRefundableQty))
        if (safeRefund <= EPSILON || item.batchAllocations.isEmpty()) return emptyList()

        // Skip quantities already refunded in previous partial refunds
        var skipAlreadyRefunded = roundQty(item.refundedQty.coerceAtLeast(0.0))
        var remainingToRestore = safeRefund
        val restorations = mutableListOf<BatchAllocation>()

        for (alloc in item.batchAllocations) {
            if (remainingToRestore <= EPSILON) break
            var availableInAlloc = roundQty(alloc.quantity.coerceAtLeast(0.0))
            if (skipAlreadyRefunded > EPSILON) {
                val skipped = min(skipAlreadyRefunded, availableInAlloc)
                skipAlreadyRefunded = roundQty(skipAlreadyRefunded - skipped)
                availableInAlloc = roundQty(availableInAlloc - skipped)
            }
            if (availableInAlloc <= EPSILON) continue

            val restore = roundQty(min(remainingToRestore, availableInAlloc))
            if (restore > EPSILON) {
                restorations += alloc.copy(quantity = restore)
                remainingToRestore = roundQty(remainingToRestore - restore)
            }
        }
        return restorations
    }

    /**
     * Reconciles a product's merged [batches] so their total quantity equals [targetStock].
     * Used during multi-device Drive sync when two offline devices concurrently mutated
     * the same batch and the append-only stock ledger computes the true combined stock.
     */
    fun reconcileBatchesToTargetStock(
        productId: String,
        batches: List<BatchEntity>,
        targetStock: Double,
        defaultCost: Double,
        nowMs: Long
    ): List<BatchEntity> {
        val safeTarget = roundQty(targetStock.coerceAtLeast(0.0))
        val currentSum = totalStock(batches)
        val diff = roundQty(safeTarget - currentSum)
        if (abs(diff) <= EPSILON) return batches

        val mutable = batches.toMutableList()
        if (diff < 0.0) {
            // Deduct excess FEFO across active batches
            var toDeduct = abs(diff)
            val fefoIds = activeBatchesFefo(mutable).map { it.id }
            for (batchId in fefoIds) {
                if (toDeduct <= EPSILON) break
                val idx = mutable.indexOfFirst { it.id == batchId }
                if (idx < 0) continue
                val b = mutable[idx]
                val take = roundQty(min(toDeduct, b.quantity))
                mutable[idx] = b.copy(
                    quantity = roundQty((b.quantity - take).coerceAtLeast(0.0)),
                    updatedAtMs = maxOf(b.updatedAtMs, nowMs)
                )
                toDeduct = roundQty((toDeduct - take).coerceAtLeast(0.0))
            }
        } else {
            // Add surplus to the most recently updated batch, or create a single null-expiry batch
            val targetIdx = mutable.indices.maxByOrNull { mutable[it].updatedAtMs }
            if (targetIdx != null) {
                val b = mutable[targetIdx]
                mutable[targetIdx] = b.copy(
                    quantity = roundQty(b.quantity + diff),
                    updatedAtMs = maxOf(b.updatedAtMs, nowMs)
                )
            } else {
                mutable += BatchEntity(
                    id = "batch_sync_${productId}_${UUID.randomUUID().toString().take(8)}",
                    productId = productId,
                    quantity = diff,
                    expiryDateEpochMs = null,
                    costPerUnit = defaultCost,
                    receivedAtMs = nowMs,
                    updatedAtMs = nowMs
                )
            }
        }
        return mutable
    }
}
