package com.example.util

import com.example.data.local.ProductEntity
import com.example.data.local.StockLogEntity
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Append-only inventory stock ledger utilities.
 *
 * Current stock for every product is derived from:
 *   openingStock + sum(all StockLogEntity.delta for that product)
 *
 * Logs strictly older than 90 days are collapsed into one deterministic archived
 * balance entry per product (`id = "arch_<productId>"`, `timestampMs` = latest
 * collapsed log timestamp) so history stays compact without losing stock deltas.
 */
object StockLedger {
    const val RETENTION_DAYS: Long = 90L
    const val RETENTION_MS: Long = RETENTION_DAYS * 24L * 60L * 60L * 1000L
    const val ARCHIVE_ID_PREFIX: String = "arch_"
    const val ARCHIVED_BALANCE_REASON: String = "Archived balance (90d+)"
    const val SYSTEM_STAFF_NAME: String = "System"

    fun archivedLogId(productId: String): String = "$ARCHIVE_ID_PREFIX$productId"

    fun isArchivedLog(log: StockLogEntity): Boolean = log.id.startsWith(ARCHIVE_ID_PREFIX)

    fun roundStock(value: Double): Double {
        if (value.isNaN() || value.isInfinite()) return 0.0
        val rounded = (value * 10_000.0).roundToLong() / 10_000.0
        return if (abs(rounded) < 1e-9) 0.0 else rounded
    }

    fun computeStock(openingStock: Double, deltaSum: Double): Double =
        roundStock((openingStock + deltaSum).coerceAtLeast(0.0))

    fun computeStockForProduct(product: ProductEntity, logs: List<StockLogEntity>): Double {
        val deltaSum = logs.asSequence()
            .filter { it.productId == product.id }
            .sumOf { it.delta }
        return computeStock(product.openingStock, deltaSum)
    }

    data class CompactedLedger(
        val logs: List<StockLogEntity>,
        /**
         * Map of productId -> (archiveId, watermarkTimestampMs) for every product that has
         * an archived balance entry. Any non-archive log with timestampMs <= watermarkTimestampMs
         * is already folded into that archive and must be removed locally to avoid double counting.
         */
        val archiveWatermarks: Map<String, Pair<String, Long>>
    )

    /**
     * Merges append-only stock logs from two snapshots without any 500-log cap,
     * prevents double counting when one side already compacted old logs, and collapses
     * all logs strictly older than [retentionMs] (90 days) into one archived balance per product.
     */
    fun mergeAndCompactLogs(
        localLogs: List<StockLogEntity>,
        remoteLogs: List<StockLogEntity>,
        productsById: Map<String, ProductEntity>,
        nowMs: Long = System.currentTimeMillis(),
        retentionMs: Long = RETENTION_MS
    ): CompactedLedger {
        // 1. Select the winning existing archived balance per product (latest watermark wins)
        val existingArchiveByProduct = linkedMapOf<String, StockLogEntity>()
        (remoteLogs + localLogs).forEach { log ->
            if (!isArchivedLog(log)) return@forEach
            val prev = existingArchiveByProduct[log.productId]
            val replace = when {
                prev == null -> true
                log.timestampMs > prev.timestampMs -> true
                log.timestampMs == prev.timestampMs -> abs(log.delta) >= abs(prev.delta)
                else -> false
            }
            if (replace) {
                existingArchiveByProduct[log.productId] = log
            }
        }

        // 2. Append-only union of all non-archived logs by unique ID (no 500-log cap)
        val regularById = linkedMapOf<String, StockLogEntity>()
        (remoteLogs + localLogs).forEach { log ->
            if (!isArchivedLog(log)) {
                regularById.putIfAbsent(log.id, log)
            }
        }

        // 3. Drop regular logs already folded into a product's archive watermark
        val unarchivedRegularByProduct = linkedMapOf<String, MutableList<StockLogEntity>>()
        regularById.values.forEach { log ->
            val archive = existingArchiveByProduct[log.productId]
            if (archive != null && log.timestampMs <= archive.timestampMs) {
                return@forEach
            }
            unarchivedRegularByProduct.getOrPut(log.productId) { mutableListOf() }.add(log)
        }

        // 4. Collapse logs strictly older than 90 days into one archived balance per product
        val cutoffMs = nowMs - retentionMs
        val allProductIds = (existingArchiveByProduct.keys + unarchivedRegularByProduct.keys).toSet()
        val finalLogs = mutableListOf<StockLogEntity>()
        val watermarks = linkedMapOf<String, Pair<String, Long>>()

        allProductIds.forEach { productId ->
            val priorArchive = existingArchiveByProduct[productId]
            val regularLogs = unarchivedRegularByProduct[productId].orEmpty()
            val (oldLogs, recentLogs) = regularLogs.partition { it.timestampMs < cutoffMs }

            if (priorArchive != null || oldLogs.isNotEmpty()) {
                val combinedDelta = roundStock((priorArchive?.delta ?: 0.0) + oldLogs.sumOf { it.delta })
                val watermarkTs = maxOf(
                    priorArchive?.timestampMs ?: 0L,
                    oldLogs.maxOfOrNull { it.timestampMs } ?: 0L
                )
                val product = productsById[productId]
                val resolvedName = product?.name
                    ?: oldLogs.maxByOrNull { it.timestampMs }?.productName
                    ?: priorArchive?.productName
                    ?: "Product"
                val archiveId = archivedLogId(productId)
                val archivedEntry = StockLogEntity(
                    id = archiveId,
                    productId = productId,
                    productName = resolvedName,
                    delta = combinedDelta,
                    newStock = computeStock(product?.openingStock ?: 0.0, combinedDelta),
                    reason = ARCHIVED_BALANCE_REASON,
                    staffName = SYSTEM_STAFF_NAME,
                    timestampMs = watermarkTs
                )
                finalLogs.add(archivedEntry)
                watermarks[productId] = archiveId to watermarkTs
            }

            finalLogs.addAll(recentLogs)
        }

        val sorted = finalLogs.sortedWith(
            compareByDescending<StockLogEntity> { it.timestampMs }.thenBy { it.id }
        )
        return CompactedLedger(logs = sorted, archiveWatermarks = watermarks)
    }

    fun compactLocalLogs(
        logs: List<StockLogEntity>,
        productsById: Map<String, ProductEntity>,
        nowMs: Long = System.currentTimeMillis(),
        retentionMs: Long = RETENTION_MS
    ): CompactedLedger = mergeAndCompactLogs(
        localLogs = logs,
        remoteLogs = emptyList(),
        productsById = productsById,
        nowMs = nowMs,
        retentionMs = retentionMs
    )
}
