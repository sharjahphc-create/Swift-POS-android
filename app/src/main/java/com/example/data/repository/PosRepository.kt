package com.example.data.repository

import com.example.data.local.AuditLogEntity
import com.example.data.local.BatchEntity
import com.example.data.local.CashMovementEntity
import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ExpenseEntity
import com.example.data.local.HeldOrderEntity
import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.ProductEntity
import com.example.data.local.PurchaseEntity
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SupplierEntity
import com.example.data.local.SupplierPaymentEntity
import com.example.data.local.SwiftPosDao
import com.example.data.local.SwiftPosDatabase
import com.example.data.local.SyncQueueEntity
import com.example.data.model.AuditActionType
import com.example.data.model.BatchAllocation
import com.example.data.model.CashMovementType
import com.example.data.model.CreditStatus
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import com.example.data.model.ShiftStatus
import com.example.data.model.StaffRole
import com.example.data.model.ZReportSummary
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.DriveSyncOutcome
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.util.BatchManager
import com.example.util.ExpenseEngine
import com.example.util.PinSecurity
import com.example.util.PurchaseEngine
import com.example.util.PurchaseLineItem
import com.example.util.SmsHelper
import com.example.util.StockLedger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Collections
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min

data class ExpiredWriteOffResult(
    val batchesRemoved: Int,
    val productsAffected: Int,
    val totalUnitsWrittenOff: Double,
    val totalCostWrittenOff: Double
)

class PosRepository(
    private val dao: SwiftPosDao,
    private val driveSync: GoogleDriveSyncRepository? = null
) {
    val staff: Flow<List<StaffEntity>> = dao.observeStaff()
    val products: Flow<List<ProductEntity>> = dao.observeProducts()
    val batches: Flow<List<BatchEntity>> = dao.observeAllBatches()
    val stockLogs: Flow<List<StockLogEntity>> = dao.observeStockLogs()
    val sales: Flow<List<SaleEntity>> = dao.observeSales()
    val heldOrders: Flow<List<HeldOrderEntity>> = dao.observeHeldOrders()
    val settings: Flow<StoreSettingsEntity> = dao.observeSettings().map { it ?: StoreSettingsEntity() }
    val syncQueue: Flow<List<SyncQueueEntity>> = dao.observeSyncQueue()
    val creditPayments: Flow<List<CreditPaymentEntity>> = dao.observeCreditPayments()
    val creditCustomers: Flow<List<CreditCustomerEntity>> = dao.observeCreditCustomers()
    val shifts: Flow<List<ShiftEntity>> = dao.observeShifts()
    val auditLogs: Flow<List<AuditLogEntity>> = dao.observeAuditLogs()
    val loyaltyMembers: Flow<List<LoyaltyMemberEntity>> = dao.observeLoyaltyMembers()
    val expenses: Flow<List<ExpenseEntity>> = dao.observeExpenses()
    val suppliers: Flow<List<SupplierEntity>> = dao.observeSuppliers()
    val purchases: Flow<List<PurchaseEntity>> = dao.observePurchases()
    val supplierPayments: Flow<List<SupplierPaymentEntity>> = dao.observeSupplierPayments()
    val cashMovements: Flow<List<CashMovementEntity>> = dao.observeCashMovements()

    private val rememberedDeletedExpenseIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    @Volatile
    private var lastSettingsUpdatedAtMs: Long = 0L

    suspend fun initializeDefaults() {
        SwiftPosDatabase.seedDefaultsIfEmpty(dao)
    }

    // --- STAFF & PIN MANAGEMENT (REGISTER EVENTS) ---

    suspend fun authenticateStaff(staffId: String, pin: String): StaffEntity? {
        val cleanPin = pin.trim()
        if (!PinSecurity.isValidPinFormat(cleanPin)) return null
        val staff = dao.getStaffById(staffId) ?: return null
        return if (PinSecurity.verifyPin(cleanPin, staff.pinHash)) staff else null
    }

    /**
     * Verifies an ADMIN staff PIN for manager approval.
     * Non-admin (CASHIER) accounts are strictly rejected.
     */
    suspend fun authenticateAdminForApproval(pin: String, preferredAdminId: String? = null): StaffEntity? {
        val cleanPin = pin.trim()
        if (!PinSecurity.isValidPinFormat(cleanPin)) return null
        if (!preferredAdminId.isNullOrBlank()) {
            val selected = dao.getStaffById(preferredAdminId) ?: return null
            if (selected.staffRole != StaffRole.ADMIN) return null
            return if (PinSecurity.verifyPin(cleanPin, selected.pinHash)) selected else null
        }
        val admins = dao.getAllStaffOnce().filter { it.staffRole == StaffRole.ADMIN }
        return admins.firstOrNull { PinSecurity.verifyPin(cleanPin, it.pinHash) }
    }

    suspend fun addStaff(name: String, role: String, pin: String): Result<StaffEntity> {
        val cleanName = name.trim()
        val cleanPin = pin.trim()
        if (cleanName.isBlank()) return Result.failure(IllegalArgumentException("Name is required"))
        if (!PinSecurity.isValidPinFormat(cleanPin)) {
            return Result.failure(IllegalArgumentException("PIN must be 4-6 digits"))
        }
        if (PinSecurity.isDefaultPin(cleanPin)) {
            return Result.failure(IllegalArgumentException("Default PINs (1234, 0000) are not allowed"))
        }
        val existingNameOwner = dao.findStaffByName(cleanName)
        if (existingNameOwner != null) {
            return Result.failure(IllegalArgumentException("A staff member named \"$cleanName\" already exists"))
        }
        val entity = StaffEntity(
            id = "staff_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            name = cleanName,
            role = role,
            pinHash = PinSecurity.hashPin(cleanPin),
            createdAtMs = System.currentTimeMillis(),
            mustChangePin = false
        )
        dao.upsertStaff(entity)
        enqueueChange("staff", entity.id, "UPSERT")
        return Result.success(entity)
    }

    suspend fun updateStaffPin(staffId: String, newPin: String, confirmPin: String): Result<StaffEntity> {
        val cleanPin = newPin.trim()
        if (cleanPin != confirmPin.trim()) {
            return Result.failure(IllegalArgumentException("PIN and confirmation do not match"))
        }
        if (!PinSecurity.isValidPinFormat(cleanPin)) {
            return Result.failure(IllegalArgumentException("PIN must be 4-6 digits"))
        }
        if (PinSecurity.isDefaultPin(cleanPin)) {
            return Result.failure(IllegalArgumentException("Default PINs (1234, 0000) are not allowed"))
        }
        val target = dao.getStaffById(staffId)
            ?: return Result.failure(IllegalArgumentException("Staff member not found"))
        val updated = target.copy(
            pinHash = PinSecurity.hashPin(cleanPin),
            createdAtMs = System.currentTimeMillis(),
            mustChangePin = false
        )
        dao.upsertStaff(updated)
        enqueueChange("staff", target.id, "UPSERT")
        return Result.success(updated)
    }

    suspend fun deleteStaff(staffId: String): Result<Unit> {
        val all = dao.getAllStaffOnce()
        val target = all.firstOrNull { it.id == staffId }
            ?: return Result.failure(IllegalArgumentException("Staff member not found"))
        if (target.role == "ADMIN" && all.count { it.role == "ADMIN" } <= 1) {
            return Result.failure(IllegalArgumentException("Cannot delete the last remaining Admin"))
        }
        dao.deleteStaffById(staffId)
        enqueueChange("staff", staffId, "DELETE")
        return Result.success(Unit)
    }

    // --- PRODUCTS & INVENTORY (REGISTER EVENTS) ---

    suspend fun findProductByCode(code: String): ProductEntity? =
        dao.findProductByBarcodeOrSku(code.trim())

    suspend fun getProductByIdOnce(productId: String): ProductEntity? =
        dao.getProductById(productId)

    fun observeBatchesForProduct(productId: String): Flow<List<BatchEntity>> =
        dao.observeBatchesForProduct(productId)

    suspend fun getBatchesForProductOnce(productId: String): List<BatchEntity> =
        dao.getBatchesForProductOnce(productId)

    suspend fun getAllBatchesOnce(): List<BatchEntity> =
        dao.getAllBatchesOnce()

    suspend fun syncProductStockFromBatches(
        productId: String,
        forceZeroWhenEmpty: Boolean = false
    ): Double {
        val product = dao.getProductById(productId) ?: return 0.0
        val prodBatches = dao.getBatchesForProductOnce(productId)
        return if (prodBatches.isNotEmpty() || forceZeroWhenEmpty) {
            val total = BatchManager.totalStock(prodBatches)
            val earliestExp = BatchManager.earliestActiveExpiryMs(prodBatches)
            dao.updateProductStockAndExpiry(productId, total, earliestExp)
            total
        } else {
            val deltaSum = dao.sumStockDeltasForProduct(productId)
            val computed = StockLedger.computeStock(product.openingStock, deltaSum)
            dao.updateProductStockOnly(productId, computed)
            computed
        }
    }

    suspend fun recomputeProductStock(productId: String): Double {
        return syncProductStockFromBatches(productId)
    }

    suspend fun recomputeAllProductStocks() {
        val products = dao.getAllProductsOnce()
        val allBatches = dao.getAllBatchesOnce().groupBy { it.productId }
        val logs = dao.getAllStockLogsOnce()
        val deltasByProduct = logs.groupBy { it.productId }
            .mapValues { (_, list) -> list.sumOf { it.delta } }
        products.forEach { prod ->
            val prodBatches = allBatches[prod.id].orEmpty()
            if (prodBatches.isNotEmpty()) {
                val total = BatchManager.totalStock(prodBatches)
                val earliestExp = BatchManager.earliestActiveExpiryMs(prodBatches)
                if (abs(prod.stock - total) > 0.00005 || prod.expiryDateEpochMs != earliestExp) {
                    dao.updateProductStockAndExpiry(prod.id, total, earliestExp)
                }
            } else {
                val computed = StockLedger.computeStock(prod.openingStock, deltasByProduct[prod.id] ?: 0.0)
                if (abs(prod.stock - computed) > 0.00005) {
                    dao.updateProductStockOnly(prod.id, computed)
                }
            }
        }
    }

    /**
     * Adds [addQty] to an existing batch matching [expiryDateEpochMs] (same calendar day or both null),
     * or creates a new batch if no matching expiry date exists for [productId].
     */
    private suspend fun addToMatchingOrNewBatch(
        productId: String,
        addQty: Double,
        expiryDateEpochMs: Long?,
        costPerUnit: Double,
        nowMs: Long
    ): BatchEntity {
        val safeQty = BatchManager.roundQty(addQty.coerceAtLeast(0.0))
        val existingBatches = dao.getBatchesForProductOnce(productId)
        val matching = existingBatches
            .filter { BatchManager.isSameExpiryDate(it.expiryDateEpochMs, expiryDateEpochMs) }
            .sortedByDescending { it.quantity > BatchManager.EPSILON }
            .firstOrNull()

        val saved = if (matching != null) {
            matching.copy(
                quantity = BatchManager.roundQty(matching.quantity + safeQty),
                costPerUnit = if (costPerUnit > 0.0) costPerUnit else matching.costPerUnit,
                updatedAtMs = nowMs
            )
        } else {
            BatchEntity(
                id = "batch_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                productId = productId,
                quantity = safeQty,
                expiryDateEpochMs = expiryDateEpochMs,
                costPerUnit = costPerUnit.coerceAtLeast(0.0),
                receivedAtMs = nowMs,
                updatedAtMs = nowMs
            )
        }
        dao.upsertBatch(saved)
        enqueueChange("batches", saved.id, "UPSERT")
        return saved
    }

    /**
     * Deducts [qty] from [productId]'s batches in FEFO order (honoring [preferredAllocations] first
     * when valid, then spilling into earliest-expiring remaining batches).
     * Returns the exact per-batch allocations actually deducted.
     */
    private suspend fun deductFromBatchesFefo(
        productId: String,
        qty: Double,
        preferredAllocations: List<BatchAllocation>,
        nowMs: Long
    ): List<BatchAllocation> {
        val safeQty = BatchManager.roundQty(qty.coerceAtLeast(0.0))
        if (safeQty <= BatchManager.EPSILON) return emptyList()

        val existingBatches = dao.getBatchesForProductOnce(productId)
        if (existingBatches.isEmpty()) return emptyList()

        val batchMap = existingBatches.associateBy { it.id }.toMutableMap()
        val usedByBatchId = linkedMapOf<String, BatchAllocation>()
        var remaining = safeQty

        fun takeFromBatch(batchId: String, desired: Double) {
            if (remaining <= BatchManager.EPSILON || desired <= BatchManager.EPSILON) return
            val current = batchMap[batchId] ?: return
            if (current.quantity <= BatchManager.EPSILON) return
            val take = BatchManager.roundQty(min(min(remaining, desired), current.quantity))
            if (take <= BatchManager.EPSILON) return

            val updatedBatch = current.copy(
                quantity = BatchManager.roundQty((current.quantity - take).coerceAtLeast(0.0)),
                updatedAtMs = nowMs
            )
            batchMap[batchId] = updatedBatch
            val prev = usedByBatchId[batchId]
            usedByBatchId[batchId] = if (prev == null) {
                BatchAllocation(
                    batchId = batchId,
                    quantity = take,
                    expiryDateEpochMs = current.expiryDateEpochMs,
                    costPerUnit = current.costPerUnit
                )
            } else {
                prev.copy(quantity = BatchManager.roundQty(prev.quantity + take))
            }
            remaining = BatchManager.roundQty((remaining - take).coerceAtLeast(0.0))
        }

        // 1. Honor pre-allocated FEFO batch slices from cart when still available
        for (alloc in preferredAllocations) {
            if (remaining <= BatchManager.EPSILON) break
            takeFromBatch(alloc.batchId, alloc.quantity)
        }

        // 2. Spill any remaining quantity in strict FEFO order
        if (remaining > BatchManager.EPSILON) {
            val ordered = BatchManager.activeBatchesFefo(batchMap.values.toList())
            for (batch in ordered) {
                if (remaining <= BatchManager.EPSILON) break
                takeFromBatch(batch.id, remaining)
            }
        }

        // Persist modified batches
        usedByBatchId.keys.forEach { bId ->
            batchMap[bId]?.let { modified ->
                dao.upsertBatch(modified)
                enqueueChange("batches", modified.id, "UPSERT")
            }
        }
        return usedByBatchId.values.toList()
    }

    suspend fun compactOldStockLogs(nowMs: Long = System.currentTimeMillis()) {
        val allLogs = dao.getAllStockLogsOnce()
        if (allLogs.isEmpty()) return
        val cutoffMs = nowMs - StockLedger.RETENTION_MS
        val hasOldRegularLogs = allLogs.any { !StockLedger.isArchivedLog(it) && it.timestampMs < cutoffMs }
        if (!hasOldRegularLogs) return

        val productsById = dao.getAllProductsOnce().associateBy { it.id }
        val compacted = StockLedger.compactLocalLogs(
            logs = allLogs,
            productsById = productsById,
            nowMs = nowMs
        )
        compacted.archiveWatermarks.forEach { (productId, pair) ->
            val (archiveId, watermarkMs) = pair
            dao.deleteCompactedStockLogs(productId, archiveId, watermarkMs)
        }
        compacted.logs.filter { StockLedger.isArchivedLog(it) }.forEach { archived ->
            dao.upsertArchivedStockLog(archived)
        }
        recomputeAllProductStocks()
    }

    suspend fun saveProduct(
        product: ProductEntity,
        staffName: String = "Admin",
        approverName: String? = null
    ) {
        val now = System.currentTimeMillis()
        val existing = dao.getProductById(product.id)
        if (existing == null) {
            val cleanOpening = product.openingStock.coerceAtLeast(0.0)
            val created = product.copy(
                openingStock = cleanOpening,
                stock = cleanOpening,
                updatedAtMs = now
            )
            dao.upsertProduct(created)
            if (cleanOpening > BatchManager.EPSILON) {
                val initialBatch = BatchEntity(
                    id = "batch_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    productId = created.id,
                    quantity = BatchManager.roundQty(cleanOpening),
                    expiryDateEpochMs = created.expiryDateEpochMs,
                    costPerUnit = created.cost.coerceAtLeast(0.0),
                    receivedAtMs = now,
                    updatedAtMs = now
                )
                dao.upsertBatch(initialBatch)
                enqueueChange("batches", initialBatch.id, "UPSERT")
            }
            syncProductStockFromBatches(created.id)
            enqueueChange("products", created.id, "UPSERT")
            return
        }

        val metadataChanged = existing.name != product.name ||
            existing.sku != product.sku ||
            existing.barcode != product.barcode ||
            existing.category != product.category ||
            abs(existing.price - product.price) > 0.0001 ||
            abs(existing.cost - product.cost) > 0.0001 ||
            abs(existing.minStock - product.minStock) > 0.0001 ||
            existing.unit != product.unit ||
            existing.expiryDateEpochMs != product.expiryDateEpochMs ||
            existing.photoBase64 != product.photoBase64

        val desiredStock = product.stock.coerceAtLeast(0.0)
        val stockDelta = StockLedger.roundStock(desiredStock - existing.stock)
        if (abs(stockDelta) > 0.0001) {
            if (stockDelta > 0.0) {
                addToMatchingOrNewBatch(
                    productId = existing.id,
                    addQty = stockDelta,
                    expiryDateEpochMs = product.expiryDateEpochMs,
                    costPerUnit = product.cost,
                    nowMs = now
                )
            } else {
                deductFromBatchesFefo(
                    productId = existing.id,
                    qty = abs(stockDelta),
                    preferredAllocations = emptyList(),
                    nowMs = now
                )
            }
            val projectedStock = StockLedger.computeStock(
                existing.openingStock,
                dao.sumStockDeltasForProduct(existing.id) + stockDelta
            )
            val log = StockLogEntity(
                id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                productId = existing.id,
                productName = product.name,
                delta = stockDelta,
                newStock = projectedStock,
                reason = "Inventory Edit",
                staffName = staffName,
                timestampMs = now
            )
            dao.insertStockLog(log)
            enqueueChange("stock_logs", log.id, "UPSERT")
        } else if (existing.expiryDateEpochMs != product.expiryDateEpochMs) {
            // If product has a single active batch and user edited its expiry date in ProductEditorDialog, keep them in sync
            val activeBatches = BatchManager.activeBatchesFefo(dao.getBatchesForProductOnce(existing.id))
            if (activeBatches.size == 1) {
                val updatedBatch = activeBatches.first().copy(
                    expiryDateEpochMs = product.expiryDateEpochMs,
                    costPerUnit = product.cost.coerceAtLeast(0.0),
                    updatedAtMs = now
                )
                dao.upsertBatch(updatedBatch)
                enqueueChange("batches", updatedBatch.id, "UPSERT")
            }
        }

        val currentBatches = dao.getBatchesForProductOnce(existing.id)
        val recomputedStock = if (currentBatches.isNotEmpty()) {
            BatchManager.totalStock(currentBatches)
        } else {
            StockLedger.computeStock(
                existing.openingStock,
                dao.sumStockDeltasForProduct(existing.id)
            )
        }
        val resolvedExpiry = if (currentBatches.isNotEmpty()) {
            BatchManager.earliestActiveExpiryMs(currentBatches)
        } else {
            product.expiryDateEpochMs
        }
        val updated = product.copy(
            openingStock = existing.openingStock,
            stock = recomputedStock,
            expiryDateEpochMs = resolvedExpiry,
            updatedAtMs = if (metadataChanged) now else existing.updatedAtMs
        )
        dao.upsertProduct(updated)
        enqueueChange("products", updated.id, "UPSERT")

        val priceChanged = abs(existing.price - updated.price) > 0.005
        val costChanged = abs(existing.cost - updated.cost) > 0.005
        if (priceChanged || costChanged) {
            val changes = buildList {
                if (priceChanged) {
                    add(
                        "Price ${String.format(Locale.US, "%.2f", existing.price)} -> ${
                            String.format(Locale.US, "%.2f", updated.price)
                        }"
                    )
                }
                if (costChanged) {
                    add(
                        "Cost ${String.format(Locale.US, "%.2f", existing.cost)} -> ${
                            String.format(Locale.US, "%.2f", updated.cost)
                        }"
                    )
                }
            }.joinToString(" | ")
            logAuditEvent(
                actionType = AuditActionType.PRICE_EDIT,
                entityId = updated.id,
                summary = "Price Edit: ${updated.name}",
                details = changes,
                amountDelta = PosCalculations.round2(updated.price - existing.price),
                cashierName = staffName,
                approverName = approverName
            )
        }
    }

    suspend fun deleteProduct(
        productId: String,
        staffName: String = "Admin",
        approverName: String? = null
    ) {
        val existing = dao.getProductById(productId)
        val existingBatches = dao.getBatchesForProductOnce(productId)
        existingBatches.forEach { b ->
            enqueueChange("batches", b.id, "DELETE")
        }
        dao.deleteBatchesForProduct(productId)
        dao.deleteProductById(productId)
        enqueueChange("products", productId, "DELETE")
        if (existing != null) {
            logAuditEvent(
                actionType = AuditActionType.PRODUCT_DELETE,
                entityId = existing.id,
                summary = "Product Deleted: ${existing.name}",
                details = "SKU ${existing.sku.ifBlank { "-" }} • Price ${String.format(Locale.US, "%.2f", existing.price)} • Stock ${String.format(Locale.US, "%.2f", existing.stock)}",
                amountDelta = null,
                cashierName = staffName,
                approverName = approverName
            )
        }
    }

    suspend fun addStockToBatch(
        productId: String,
        quantity: Double,
        expiryDateEpochMs: Long?,
        costPerUnit: Double? = null,
        reason: String = "Stock Delivery",
        staffName: String = "Admin"
    ): Result<ProductEntity> {
        if (quantity <= BatchManager.EPSILON) {
            return Result.failure(IllegalArgumentException("Quantity must be greater than zero"))
        }
        return adjustStock(
            productId = productId,
            delta = quantity,
            reason = reason,
            staffName = staffName,
            expiryDateEpochMs = expiryDateEpochMs,
            costPerUnit = costPerUnit
        )
    }

    suspend fun adjustStock(
        productId: String,
        delta: Double,
        reason: String,
        staffName: String,
        expiryDateEpochMs: Long? = null,
        costPerUnit: Double? = null
    ): Result<ProductEntity> {
        val existing = dao.getProductById(productId)
            ?: return Result.failure(IllegalArgumentException("Product not found"))
        val cleanReason = reason.ifBlank { "Manual Adjustment" }
        val now = System.currentTimeMillis()
        if (delta > BatchManager.EPSILON) {
            addToMatchingOrNewBatch(
                productId = existing.id,
                addQty = delta,
                expiryDateEpochMs = expiryDateEpochMs,
                costPerUnit = costPerUnit ?: existing.cost,
                nowMs = now
            )
        } else if (delta < -BatchManager.EPSILON) {
            deductFromBatchesFefo(
                productId = existing.id,
                qty = abs(delta),
                preferredAllocations = emptyList(),
                nowMs = now
            )
        }
        val projectedStock = StockLedger.computeStock(
            existing.openingStock,
            dao.sumStockDeltasForProduct(existing.id) + delta
        )
        val log = StockLogEntity(
            id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            productId = existing.id,
            productName = existing.name,
            delta = delta,
            newStock = projectedStock,
            reason = cleanReason,
            staffName = staffName,
            timestampMs = now
        )
        dao.insertStockLog(log)
        val newStock = syncProductStockFromBatches(existing.id)
        val refreshed = dao.getProductById(existing.id) ?: existing.copy(stock = newStock)
        enqueueChange("products", refreshed.id, "UPSERT")
        enqueueChange("stock_logs", log.id, "UPSERT")
        val deltaPrefix = if (delta >= 0) "+" else ""
        logAuditEvent(
            actionType = AuditActionType.STOCK_ADJUST,
            entityId = refreshed.id,
            summary = "Stock Adjust: ${refreshed.name} ($deltaPrefix${String.format(Locale.US, "%.2f", delta)} ${refreshed.unit})",
            details = "$cleanReason • Stock ${String.format(Locale.US, "%.2f", existing.stock)} -> ${String.format(Locale.US, "%.2f", newStock)}",
            amountDelta = delta,
            cashierName = staffName
        )
        return Result.success(refreshed)
    }

    /**
     * Removes all expired batches (optionally scoped to a single [productId]),
     * recomputes product stocks, and logs every removal in both StockLogEntity and AuditLogEntity.
     */
    suspend fun writeOffExpiredStock(
        staffName: String,
        productId: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Result<ExpiredWriteOffResult> {
        val candidateBatches = if (productId != null) {
            dao.getBatchesForProductOnce(productId)
        } else {
            dao.getAllBatchesOnce()
        }
        val expiredBatches = candidateBatches.filter { b ->
            b.expiryDateEpochMs != null &&
                b.expiryDateEpochMs < nowMs &&
                b.quantity > BatchManager.EPSILON
        }
        if (expiredBatches.isEmpty()) {
            return Result.success(ExpiredWriteOffResult(0, 0, 0.0, 0.0))
        }

        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val byProduct = expiredBatches.groupBy { it.productId }
        var totalUnits = 0.0
        var totalCost = 0.0
        var productsAffected = 0

        for ((prodId, prodExpired) in byProduct) {
            val prod = dao.getProductById(prodId) ?: continue
            val removedQty = BatchManager.roundQty(prodExpired.sumOf { it.quantity })
            if (removedQty <= BatchManager.EPSILON) continue
            val removedCost = PosCalculations.round2(prodExpired.sumOf { it.quantity * it.costPerUnit })

            prodExpired.forEach { b ->
                dao.deleteBatchById(b.id)
                enqueueChange("batches", b.id, "DELETE")
            }

            val newStock = syncProductStockFromBatches(prod.id, forceZeroWhenEmpty = true)
            val expDatesText = prodExpired
                .mapNotNull { it.expiryDateEpochMs?.let { ms -> dateFmt.format(Date(ms)) } }
                .distinct()
                .joinToString(", ")

            val log = StockLogEntity(
                id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                productId = prod.id,
                productName = prod.name,
                delta = -removedQty,
                newStock = newStock,
                reason = "Expired stock write-off",
                staffName = staffName,
                timestampMs = nowMs
            )
            dao.insertStockLog(log)
            enqueueChange("stock_logs", log.id, "UPSERT")
            enqueueChange("products", prod.id, "UPSERT")

            logAuditEvent(
                actionType = AuditActionType.EXPIRED_WRITE_OFF,
                entityId = prod.id,
                summary = "Expired Write-Off: ${prod.name} (-${SmsHelper.formatQuantity(removedQty)} ${prod.unit})",
                details = "Removed ${prodExpired.size} expired batch(es) ($expDatesText) • Stock ${SmsHelper.formatQuantity(prod.stock)} -> ${SmsHelper.formatQuantity(newStock)}",
                amountDelta = -removedCost,
                cashierName = staffName
            )

            totalUnits = BatchManager.roundQty(totalUnits + removedQty)
            totalCost = PosCalculations.round2(totalCost + removedCost)
            productsAffected++
        }

        return Result.success(
            ExpiredWriteOffResult(
                batchesRemoved = expiredBatches.size,
                productsAffected = productsAffected,
                totalUnitsWrittenOff = totalUnits,
                totalCostWrittenOff = totalCost
            )
        )
    }

    suspend fun importProducts(products: List<ProductEntity>, staffName: String = "Admin") {
        products.forEach { p ->
            saveProduct(p, staffName = staffName)
        }
    }

    // --- SALES, CREDIT & REFUNDS (PURCHASE EVENTS) ---

    suspend fun saveSaleAndDeductStock(sale: SaleEntity) {
        if (sale.creditAmount > 0.005) {
            val custKey = PosCalculations.normalizeCustomerKey(sale.customerName, sale.customerPhone)
            if (custKey != "unknown") {
                val existingProfile = dao.getCreditCustomerByKey(custKey)
                val resolvedName = sale.customerName?.trim()?.takeIf { it.isNotBlank() }
                    ?: existingProfile?.name
                    ?: "Unnamed Customer"
                val resolvedPhone = sale.customerPhone?.trim()?.takeIf { it.isNotBlank() }
                    ?: existingProfile?.phone.orEmpty()
                val profile = CreditCustomerEntity(
                    customerKey = custKey,
                    name = resolvedName,
                    phone = resolvedPhone,
                    creditLimit = existingProfile?.creditLimit,
                    blockWhenExceeded = existingProfile?.blockWhenExceeded ?: false,
                    updatedAtMs = System.currentTimeMillis()
                )
                dao.upsertCreditCustomer(profile)
                enqueueChange("credit_customers", profile.customerKey, "UPSERT")
            }
        }
        val updatedLineItems = sale.parsedItems.map { item ->
            val prod = dao.getProductById(item.productId)
            if (prod != null) {
                val usedAllocations = deductFromBatchesFefo(
                    productId = prod.id,
                    qty = item.quantity,
                    preferredAllocations = item.batchAllocations,
                    nowMs = sale.timestampMs
                )
                val delta = -item.quantity
                val projectedStock = StockLedger.computeStock(
                    prod.openingStock,
                    dao.sumStockDeltasForProduct(prod.id) + delta
                )
                val log = StockLogEntity(
                    id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    productId = prod.id,
                    productName = prod.name,
                    delta = delta,
                    newStock = projectedStock,
                    reason = "Sale ${sale.receiptNumber}",
                    staffName = sale.cashierName,
                    timestampMs = sale.timestampMs
                )
                dao.insertStockLog(log)
                syncProductStockFromBatches(prod.id)
                enqueueChange("products", prod.id, "UPSERT")
                enqueueChange("stock_logs", log.id, "UPSERT")
                if (usedAllocations.isNotEmpty()) {
                    item.copy(batchAllocations = usedAllocations)
                } else {
                    item
                }
            } else {
                item
            }
        }
        val persistedSale = sale.copy(
            itemsJson = SaleLineItem.listToJsonString(updatedLineItems)
        )
        dao.upsertSale(persistedSale)
        enqueueChange("sales", persistedSale.id, "UPSERT")
    }

    suspend fun getAllLoyaltyMembersOnce(): List<LoyaltyMemberEntity> =
        dao.getAllLoyaltyMembersOnce()

    suspend fun getLoyaltyMemberByPhoneKey(phoneKey: String): LoyaltyMemberEntity? =
        dao.getLoyaltyMemberByPhoneKey(phoneKey)

    suspend fun upsertLoyaltyMember(member: LoyaltyMemberEntity) {
        dao.upsertLoyaltyMember(member)
        enqueueChange("loyalty_members", member.phoneKey, "UPSERT")
    }

    suspend fun recordCreditPayment(
        saleId: String,
        amount: Double,
        paidViaCard: Boolean,
        cashierName: String = "Staff",
        notes: String? = null
    ): Result<Pair<SaleEntity, CreditPaymentEntity>> {
        val sale = dao.getSaleById(saleId)
            ?: return Result.failure(IllegalArgumentException("Sale not found"))
        if (sale.creditStatus != CreditStatus.UNPAID.name) {
            return Result.failure(IllegalArgumentException("Credit is already settled"))
        }
        val remaining = sale.remainingCreditBalance
        if (remaining <= 0.005) {
            return Result.failure(IllegalArgumentException("No remaining credit balance"))
        }
        if (amount <= 0.005) {
            return Result.failure(IllegalArgumentException("Payment amount must be greater than zero"))
        }

        val applied = PosCalculations.round2(amount.coerceAtMost(remaining))
        val newPaidTotal = PosCalculations.round2(sale.creditPaidAmount + applied)
        val newRemaining = PosCalculations.round2((sale.creditAmount - sale.refundedAmount - newPaidTotal).coerceAtLeast(0.0))
        val isNowPaid = newRemaining <= 0.01

        val updatedSale = sale.copy(
            creditPaidAmount = newPaidTotal,
            creditStatus = if (isNowPaid) CreditStatus.PAID.name else CreditStatus.UNPAID.name,
            cashPaid = if (paidViaCard) sale.cashPaid else PosCalculations.round2(sale.cashPaid + applied),
            cardPaid = if (paidViaCard) PosCalculations.round2(sale.cardPaid + applied) else sale.cardPaid
        )
        val payment = CreditPaymentEntity(
            id = "cpay_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            saleId = sale.id,
            customerKey = PosCalculations.normalizeCustomerKey(sale.customerName, sale.customerPhone),
            customerName = sale.customerName.orEmpty(),
            customerPhone = sale.customerPhone.orEmpty(),
            amount = applied,
            paymentMethod = if (paidViaCard) "CARD" else "CASH",
            cashierName = cashierName.ifBlank { "Staff" },
            notes = notes?.trim()?.takeIf { it.isNotBlank() },
            timestampMs = System.currentTimeMillis()
        )
        dao.upsertCreditPayment(payment)
        dao.upsertSale(updatedSale)
        enqueueChange("credit_payments", payment.id, "UPSERT")
        enqueueChange("sales", updatedSale.id, "UPSERT")
        return Result.success(updatedSale to payment)
    }

    suspend fun recordCustomerPayment(
        customerKey: String,
        amount: Double,
        paidViaCard: Boolean,
        cashierName: String = "Staff",
        notes: String? = null
    ): Result<Double> {
        if (amount <= 0.005) {
            return Result.failure(IllegalArgumentException("Payment amount must be greater than zero"))
        }
        val unpaidSales = dao.getAllSalesOnce()
            .filter {
                it.creditStatus == CreditStatus.UNPAID.name &&
                    it.remainingCreditBalance > 0.005 &&
                    PosCalculations.normalizeCustomerKey(it.customerName, it.customerPhone) == customerKey
            }
            .sortedWith(
                compareBy<SaleEntity> { it.creditDueDateEpochMs ?: Long.MAX_VALUE }
                    .thenBy { it.timestampMs }
            )
        if (unpaidSales.isEmpty()) {
            return Result.failure(IllegalArgumentException("Customer has no unpaid credit balance"))
        }
        var remainingToApply = PosCalculations.round2(amount)
        var totalApplied = 0.0
        for (sale in unpaidSales) {
            if (remainingToApply <= 0.005) break
            val portion = remainingToApply.coerceAtMost(sale.remainingCreditBalance)
            val res = recordCreditPayment(
                saleId = sale.id,
                amount = portion,
                paidViaCard = paidViaCard,
                cashierName = cashierName,
                notes = notes
            )
            if (res.isSuccess) {
                val applied = res.getOrThrow().second.amount
                totalApplied = PosCalculations.round2(totalApplied + applied)
                remainingToApply = PosCalculations.round2((remainingToApply - applied).coerceAtLeast(0.0))
            }
        }
        return if (totalApplied > 0.0) {
            Result.success(totalApplied)
        } else {
            Result.failure(IllegalArgumentException("Unable to apply payment"))
        }
    }

    suspend fun saveCreditCustomerProfile(
        customerKey: String,
        name: String,
        phone: String,
        creditLimit: Double?,
        blockWhenExceeded: Boolean
    ): CreditCustomerEntity {
        val cleanLimit = creditLimit?.takeIf { it > 0.0 }?.let { PosCalculations.round2(it) }
        val profile = CreditCustomerEntity(
            customerKey = customerKey,
            name = name.trim().ifBlank { "Unnamed Customer" },
            phone = phone.trim(),
            creditLimit = cleanLimit,
            blockWhenExceeded = blockWhenExceeded && cleanLimit != null,
            updatedAtMs = System.currentTimeMillis()
        )
        dao.upsertCreditCustomer(profile)
        enqueueChange("credit_customers", profile.customerKey, "UPSERT")
        return profile
    }

    suspend fun markCreditPaid(
        saleId: String,
        paidViaCard: Boolean,
        cashierName: String = "Staff"
    ): Result<SaleEntity> {
        val sale = dao.getSaleById(saleId)
            ?: return Result.failure(IllegalArgumentException("Sale not found"))
        if (sale.creditStatus != CreditStatus.UNPAID.name) {
            return Result.failure(IllegalArgumentException("Credit is already settled"))
        }
        val remaining = sale.remainingCreditBalance
        if (remaining <= 0.005) {
            val settled = sale.copy(creditStatus = CreditStatus.PAID.name)
            dao.upsertSale(settled)
            enqueueChange("sales", settled.id, "UPSERT")
            return Result.success(settled)
        }
        return recordCreditPayment(
            saleId = saleId,
            amount = remaining,
            paidViaCard = paidViaCard,
            cashierName = cashierName,
            notes = "Full settlement"
        ).map { it.first }
    }

    suspend fun processRefund(
        saleId: String,
        refundQuantities: Map<String, Double>,
        refundAmount: Double,
        staffName: String,
        approverName: String? = null
    ): Result<SaleEntity> {
        val sale = dao.getSaleById(saleId)
            ?: return Result.failure(IllegalArgumentException("Sale not found"))
        if (sale.status == "REFUNDED") {
            return Result.failure(IllegalArgumentException("Sale is already fully refunded"))
        }
        val now = System.currentTimeMillis()
        val parsedItems = sale.parsedItems
        val resolvedQtys = PosCalculations.resolveRefundQtyPerLine(parsedItems, refundQuantities)

        val updatedItems = parsedItems.mapIndexed { index, item ->
            val req = resolvedQtys[index]
            if (req > BatchManager.EPSILON) {
                val prod = dao.getProductById(item.productId)
                if (prod != null) {
                    val restorations = BatchManager.computeRefundBatchRestorations(item, req)
                    var restoredQty = 0.0
                    for (alloc in restorations) {
                        val existingBatch = dao.getBatchById(alloc.batchId)
                        val restoredBatch = if (existingBatch != null) {
                            existingBatch.copy(
                                quantity = BatchManager.roundQty(existingBatch.quantity + alloc.quantity),
                                updatedAtMs = now
                            )
                        } else {
                            BatchEntity(
                                id = alloc.batchId,
                                productId = prod.id,
                                quantity = BatchManager.roundQty(alloc.quantity),
                                expiryDateEpochMs = alloc.expiryDateEpochMs,
                                costPerUnit = alloc.costPerUnit ?: prod.cost,
                                receivedAtMs = now,
                                updatedAtMs = now
                            )
                        }
                        dao.upsertBatch(restoredBatch)
                        enqueueChange("batches", restoredBatch.id, "UPSERT")
                        restoredQty = BatchManager.roundQty(restoredQty + alloc.quantity)
                    }

                    val unallocatedRemainder = BatchManager.roundQty((req - restoredQty).coerceAtLeast(0.0))
                    if (unallocatedRemainder > BatchManager.EPSILON &&
                        (restorations.isNotEmpty() || dao.getBatchesForProductOnce(prod.id).isNotEmpty())
                    ) {
                        addToMatchingOrNewBatch(
                            productId = prod.id,
                            addQty = unallocatedRemainder,
                            expiryDateEpochMs = prod.expiryDateEpochMs,
                            costPerUnit = prod.cost,
                            nowMs = now
                        )
                    }

                    val projectedStock = StockLedger.computeStock(
                        prod.openingStock,
                        dao.sumStockDeltasForProduct(prod.id) + req
                    )
                    val log = StockLogEntity(
                        id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                        productId = prod.id,
                        productName = prod.name,
                        delta = req,
                        newStock = projectedStock,
                        reason = "Refund ${sale.receiptNumber}",
                        staffName = staffName,
                        timestampMs = now
                    )
                    dao.insertStockLog(log)
                    syncProductStockFromBatches(prod.id)
                    enqueueChange("products", prod.id, "UPSERT")
                    enqueueChange("stock_logs", log.id, "UPSERT")
                }
            }
            item.copy(refundedQty = BatchManager.roundQty(item.refundedQty + req))
        }
        val isFullyRefunded = updatedItems.all { it.remainingRefundableQty <= 0.0001 }
        val newRefundedTotal = (sale.refundedAmount + refundAmount).coerceAtMost(sale.total)
        val remainingAfterRefund = (sale.creditAmount - newRefundedTotal - sale.creditPaidAmount).coerceAtLeast(0.0)
        val newCreditStatus = if ((isFullyRefunded || remainingAfterRefund <= 0.01) && sale.creditStatus == "UNPAID") "PAID" else sale.creditStatus
        val updatedSale = sale.copy(
            itemsJson = SaleLineItem.listToJsonString(updatedItems),
            refundedAmount = newRefundedTotal,
            status = if (isFullyRefunded) "REFUNDED" else "PARTIAL_REFUND",
            creditStatus = newCreditStatus
        )
        dao.upsertSale(updatedSale)
        enqueueChange("sales", updatedSale.id, "UPSERT")
        val refundedItemsSummary = updatedItems.mapIndexedNotNull { idx, item ->
            val req = resolvedQtys[idx]
            if (req > 0.0001) "${item.name} x${String.format(Locale.US, "%.2f", req)}" else null
        }.joinToString(", ")
        logAuditEvent(
            actionType = AuditActionType.REFUND,
            entityId = updatedSale.id,
            summary = "Refund ${updatedSale.receiptNumber}",
            details = refundedItemsSummary.ifBlank { updatedSale.status },
            amountDelta = -PosCalculations.round2(refundAmount),
            cashierName = staffName,
            approverName = approverName
        )
        return Result.success(updatedSale)
    }

    // --- SHIFTS, CASH DRAWER & AUDIT LOG ---

    suspend fun logAuditEvent(
        actionType: AuditActionType,
        entityId: String,
        summary: String,
        details: String,
        amountDelta: Double? = null,
        cashierName: String,
        approverName: String? = null
    ): AuditLogEntity {
        val cleanApprover = approverName?.trim()?.takeIf { it.isNotBlank() }?.take(80)
        val entry = AuditLogEntity(
            id = "aud_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            actionType = actionType.name,
            entityId = entityId.take(128),
            summary = summary.trim().take(160),
            details = details.trim().take(300),
            amountDelta = amountDelta?.let { PosCalculations.round2(it) },
            cashierName = cashierName.ifBlank { "Staff" }.take(80),
            approverName = cleanApprover,
            timestampMs = System.currentTimeMillis()
        )
        dao.upsertAuditLog(entry)
        enqueueChange("audit_logs", entry.id, "UPSERT")
        return entry
    }

    suspend fun openShift(
        openingCash: Double,
        staffName: String,
        notes: String? = null
    ): Result<ShiftEntity> {
        if (openingCash < 0.0 || openingCash.isNaN()) {
            return Result.failure(IllegalArgumentException("Starting cash cannot be negative"))
        }
        val existingOpen = dao.getOpenShiftOnce()
        if (existingOpen != null) {
            return Result.failure(IllegalArgumentException("A shift is already open (opened by ${existingOpen.openedBy})"))
        }
        val now = System.currentTimeMillis()
        val shift = ShiftEntity(
            id = "shift_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            openedBy = staffName.ifBlank { "Staff" },
            openedAtMs = now,
            openingCash = PosCalculations.round2(openingCash),
            status = ShiftStatus.OPEN.name,
            notes = notes?.trim()?.takeIf { it.isNotBlank() }
        )
        dao.upsertShift(shift)
        enqueueChange("shifts", shift.id, "UPSERT")
        logAuditEvent(
            actionType = AuditActionType.SHIFT_OPEN,
            entityId = shift.id,
            summary = "Shift Opened",
            details = "Starting cash: ${String.format(Locale.US, "%.2f", shift.openingCash)}${shift.notes?.let { " • $it" }.orEmpty()}",
            amountDelta = shift.openingCash,
            cashierName = shift.openedBy
        )
        return Result.success(shift)
    }

    suspend fun closeShift(
        shiftId: String,
        countedCash: Double,
        staffName: String,
        notes: String? = null
    ): Result<Pair<ShiftEntity, ZReportSummary>> {
        if (countedCash < 0.0 || countedCash.isNaN()) {
            return Result.failure(IllegalArgumentException("Counted cash cannot be negative"))
        }
        val existing = dao.getShiftById(shiftId)
            ?: return Result.failure(IllegalArgumentException("Shift not found"))
        if (existing.status == ShiftStatus.CLOSED.name) {
            return Result.failure(IllegalArgumentException("Shift is already closed"))
        }
        val now = System.currentTimeMillis()
        val allSales = dao.getAllSalesOnce()
        val allCreditPayments = dao.getAllCreditPaymentsOnce()
        val allAudits = dao.getAllAuditLogsOnce()
        val allCashMovements = dao.getAllCashMovementsOnce()

        val liveSummary = PosCalculations.calculateZReportSummary(
            shift = existing,
            sales = allSales,
            creditPayments = allCreditPayments,
            auditLogs = allAudits,
            cashMovements = allCashMovements,
            nowMs = now
        )
        val roundedCounted = PosCalculations.round2(countedCash)
        val variance = PosCalculations.round2(roundedCounted - liveSummary.expectedCash)
        val mergedNotes = listOfNotNull(
            existing.notes?.takeIf { it.isNotBlank() },
            notes?.trim()?.takeIf { it.isNotBlank() }
        ).joinToString(" | ").takeIf { it.isNotBlank() }

        val closedShift = existing.copy(
            closedBy = staffName.ifBlank { "Staff" },
            closedAtMs = now,
            expectedCash = liveSummary.expectedCash,
            countedCash = roundedCounted,
            variance = variance,
            status = ShiftStatus.CLOSED.name,
            notes = mergedNotes
        )
        dao.upsertShift(closedShift)
        enqueueChange("shifts", closedShift.id, "UPSERT")

        val finalSummary = PosCalculations.calculateZReportSummary(
            shift = closedShift,
            sales = allSales,
            creditPayments = allCreditPayments,
            auditLogs = allAudits,
            cashMovements = allCashMovements,
            nowMs = now
        )
        val varSign = if (variance >= 0.0) "+" else ""
        logAuditEvent(
            actionType = AuditActionType.SHIFT_CLOSE,
            entityId = closedShift.id,
            summary = "Shift Closed (Variance $varSign${String.format(Locale.US, "%.2f", variance)})",
            details = "Expected ${String.format(Locale.US, "%.2f", finalSummary.expectedCash)} • Counted ${String.format(Locale.US, "%.2f", roundedCounted)} • Sales ${finalSummary.salesCount}",
            amountDelta = variance,
            cashierName = closedShift.closedBy ?: staffName
        )
        return Result.success(closedShift to finalSummary)
    }

    suspend fun getOpenShiftOnce(): ShiftEntity? = dao.getOpenShiftOnce()

    suspend fun getSettingsOnce(): StoreSettingsEntity? = dao.getSettingsOnce()

    suspend fun getAllCashMovementsOnce(): List<CashMovementEntity> = dao.getAllCashMovementsOnce()

    suspend fun getCashMovementsForShiftOnce(shiftId: String): List<CashMovementEntity> =
        dao.getCashMovementsForShiftOnce(shiftId)

    suspend fun recordCashMovement(
        shiftId: String,
        type: CashMovementType,
        amount: Double,
        reason: String,
        staffName: String,
        approverName: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Result<CashMovementEntity> {
        val shift = dao.getShiftById(shiftId)
            ?: return Result.failure(IllegalArgumentException("Shift not found"))
        if (shift.status != ShiftStatus.OPEN.name) {
            return Result.failure(IllegalArgumentException("Cannot record cash movement on a closed shift"))
        }
        val roundedAmount = PosCalculations.round2(amount)
        if (roundedAmount <= 0.0 || amount.isNaN() || amount.isInfinite()) {
            return Result.failure(IllegalArgumentException("Cash movement amount must be greater than 0"))
        }
        val cleanReason = reason.trim().take(300)
        if (cleanReason.isBlank()) {
            return Result.failure(IllegalArgumentException("Reason is required"))
        }
        val cleanStaff = staffName.trim().ifBlank { "Staff" }.take(80)
        val cleanApprover = approverName?.trim()?.takeIf { it.isNotBlank() }?.take(80)

        val movement = CashMovementEntity(
            id = "cmov_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            shiftId = shift.id,
            type = type.name,
            amount = roundedAmount,
            reason = cleanReason,
            staffName = cleanStaff,
            timestampMs = nowMs,
            approverName = cleanApprover
        )
        dao.upsertCashMovement(movement)
        enqueueChange("cash_movements", movement.id, "UPSERT")

        val isCashIn = type == CashMovementType.CASH_IN
        val actionType = if (isCashIn) AuditActionType.CASH_IN else AuditActionType.CASH_OUT
        val label = if (isCashIn) "Cash In" else "Cash Out"
        val signedDelta = if (isCashIn) roundedAmount else -roundedAmount
        val approvalNote = cleanApprover?.let { " • Approved by $it" }.orEmpty()
        logAuditEvent(
            actionType = actionType,
            entityId = shift.id,
            summary = "$label: ${String.format(Locale.US, "%.2f", roundedAmount)}",
            details = "Reason: $cleanReason • Shift ${shift.id.takeLast(8)}$approvalNote",
            amountDelta = signedDelta,
            cashierName = cleanStaff,
            approverName = cleanApprover
        )
        return Result.success(movement)
    }

    // --- HELD ORDERS ---

    suspend fun saveHeldOrder(order: HeldOrderEntity) {
        dao.upsertHeldOrder(order)
        enqueueChange("held_orders", order.id, "UPSERT")
    }

    suspend fun deleteHeldOrder(orderId: String) {
        dao.deleteHeldOrderById(orderId)
        enqueueChange("held_orders", orderId, "DELETE")
    }

    // --- SETTINGS ---

    suspend fun saveSettings(settings: StoreSettingsEntity) {
        lastSettingsUpdatedAtMs = System.currentTimeMillis()
        dao.upsertSettings(settings)
        enqueueChange("store_settings", "default", "UPSERT")
    }

    // --- EXPENSES & RECURRING MONTHLY EXPENSES ---

    suspend fun getAllExpensesOnce(): List<ExpenseEntity> = dao.getAllExpensesOnce()

    suspend fun saveExpense(
        expense: ExpenseEntity,
        nowMs: Long = System.currentTimeMillis()
    ): Result<ExpenseEntity> {
        val cleanCategory = expense.category.trim().take(60)
        if (cleanCategory.isBlank()) {
            return Result.failure(IllegalArgumentException("Expense category is required"))
        }
        val roundedAmount = PosCalculations.round2(expense.amount)
        if (roundedAmount <= 0.0) {
            return Result.failure(IllegalArgumentException("Expense amount must be greater than 0"))
        }
        val cleanPaidBy = expense.paidBy.trim().ifBlank { "Cash" }.take(60)
        val cleanNote = expense.note.trim().take(300)
        val id = expense.id.ifBlank {
            "exp_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        }
        val saved = expense.copy(
            id = id,
            category = cleanCategory,
            amount = roundedAmount,
            note = cleanNote,
            paidBy = cleanPaidBy,
            updatedAtMs = nowMs
        )
        rememberedDeletedExpenseIds.remove(saved.id)
        dao.upsertExpense(saved)
        enqueueChange("expenses", saved.id, "UPSERT")
        if (saved.isRecurringMonthly && saved.recurringParentId == null) {
            ensureRecurringMonthlyExpenses(nowMs)
        }
        return Result.success(saved)
    }

    suspend fun deleteExpense(expenseId: String) {
        rememberedDeletedExpenseIds.add(expenseId)
        dao.deleteExpenseById(expenseId)
        enqueueChange("expenses", expenseId, "DELETE")
    }

    suspend fun ensureRecurringMonthlyExpenses(
        nowMs: Long = System.currentTimeMillis()
    ): List<ExpenseEntity> {
        val existing = dao.getAllExpensesOnce()
        val queuedDeletes = dao.getSyncQueueOnce()
            .filter { it.collectionName == "expenses" && it.action == "DELETE" }
            .map { it.documentId }
        val deletedIds = rememberedDeletedExpenseIds.toSet() + queuedDeletes
        val generated = ExpenseEngine.generateMissingRecurringExpenses(
            existingExpenses = existing,
            deletedExpenseIds = deletedIds,
            nowMs = nowMs
        )
        if (generated.isNotEmpty()) {
            dao.upsertExpenses(generated)
            generated.forEach { occ ->
                enqueueChange("expenses", occ.id, "UPSERT")
            }
        }
        return generated
    }

    // --- SUPPLIERS, PURCHASES & PAYABLES (ADMIN ONLY) ---

    suspend fun getAllSuppliersOnce(): List<SupplierEntity> = dao.getAllSuppliersOnce()
    suspend fun getAllPurchasesOnce(): List<PurchaseEntity> = dao.getAllPurchasesOnce()
    suspend fun getAllSupplierPaymentsOnce(): List<SupplierPaymentEntity> = dao.getAllSupplierPaymentsOnce()

    suspend fun saveSupplier(
        supplier: SupplierEntity,
        nowMs: Long = System.currentTimeMillis()
    ): Result<SupplierEntity> {
        val cleanName = supplier.name.trim().take(120)
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Supplier name is required"))
        }
        val id = supplier.id.ifBlank {
            "sup_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        }
        val existing = dao.getSupplierById(id)
        val saved = supplier.copy(
            id = id,
            name = cleanName,
            phone = supplier.phone.trim().take(40),
            email = supplier.email.trim().take(120),
            address = supplier.address.trim().take(250),
            notes = supplier.notes.trim().take(300),
            createdAtMs = existing?.createdAtMs ?: nowMs,
            updatedAtMs = nowMs
        )
        dao.upsertSupplier(saved)
        enqueueChange("suppliers", saved.id, "UPSERT")
        return Result.success(saved)
    }

    /**
     * Records a stock purchase from a supplier:
     * 1. Saves an append-only [PurchaseEntity] record.
     * 2. For every line item, adds stock to the matching or new batch, appends a signed positive
     *    [StockLogEntity] entry, recomputes product stock, and updates [ProductEntity.cost]
     *    using the weighted-average cost formula.
     */
    suspend fun recordPurchase(
        supplierId: String,
        invoiceNumber: String,
        items: List<PurchaseLineItem>,
        paidAmount: Double,
        dateEpochMs: Long,
        receivedBy: String,
        notes: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): Result<PurchaseEntity> {
        val supplier = dao.getSupplierById(supplierId)
            ?: return Result.failure(IllegalArgumentException("Supplier not found"))
        val validItems = items.filter { it.productId.isNotBlank() && it.quantity > BatchManager.EPSILON }
        if (validItems.isEmpty()) {
            return Result.failure(IllegalArgumentException("Add at least one product with quantity > 0"))
        }
        if (validItems.any { it.unitCost < 0.0 }) {
            return Result.failure(IllegalArgumentException("Unit cost cannot be negative"))
        }
        if (paidAmount < 0.0) {
            return Result.failure(IllegalArgumentException("Paid amount cannot be negative"))
        }

        // Verify all referenced products exist before mutating stock
        for (line in validItems) {
            if (dao.getProductById(line.productId) == null) {
                return Result.failure(IllegalArgumentException("Product not found: ${line.productName}"))
            }
        }

        val cleanInvoice = invoiceNumber.trim().ifBlank {
            "PO-${SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(dateEpochMs))}-${UUID.randomUUID().toString().take(4).uppercase(Locale.US)}"
        }.take(80)
        val totalAmount = PurchaseEngine.calculatePurchaseTotal(validItems)
        val safePaid = PosCalculations.round2(paidAmount.coerceIn(0.0, totalAmount))
        val cleanReceiver = receivedBy.trim().ifBlank { "Admin" }.take(80)
        val purchaseId = "pur_${UUID.randomUUID().toString().replace("-", "").take(12)}"

        val purchase = PurchaseEntity(
            id = purchaseId,
            supplierId = supplier.id,
            supplierName = supplier.name,
            invoiceNumber = cleanInvoice,
            itemsJson = PurchaseLineItem.listToJsonString(validItems),
            totalAmount = totalAmount,
            paidAmount = safePaid,
            dateEpochMs = dateEpochMs,
            receivedBy = cleanReceiver,
            notes = notes.trim().take(300),
            createdAtMs = nowMs
        )
        dao.upsertPurchase(purchase)
        enqueueChange("purchases", purchase.id, "UPSERT")

        // Receive stock line-by-line: update batch, append StockLogEntity, and update weighted-average cost
        for (line in validItems) {
            val currentProduct = dao.getProductById(line.productId) ?: continue
            val currentStock = currentProduct.stock.coerceAtLeast(0.0)
            val newWeightedCost = PurchaseEngine.calculateWeightedAverageCost(
                currentStock = currentStock,
                currentCost = currentProduct.cost,
                addedQty = line.quantity,
                newUnitCost = line.unitCost
            )

            addToMatchingOrNewBatch(
                productId = currentProduct.id,
                addQty = line.quantity,
                expiryDateEpochMs = line.expiryDateEpochMs,
                costPerUnit = line.unitCost,
                nowMs = nowMs
            )

            val projectedStock = StockLedger.computeStock(
                currentProduct.openingStock,
                dao.sumStockDeltasForProduct(currentProduct.id) + line.quantity
            )
            val log = StockLogEntity(
                id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                productId = currentProduct.id,
                productName = currentProduct.name,
                delta = line.quantity,
                newStock = projectedStock,
                reason = "Purchase #$cleanInvoice (${supplier.name})",
                staffName = cleanReceiver,
                timestampMs = nowMs
            )
            dao.insertStockLog(log)
            enqueueChange("stock_logs", log.id, "UPSERT")

            val syncedStock = syncProductStockFromBatches(currentProduct.id)
            val refreshed = dao.getProductById(currentProduct.id) ?: currentProduct.copy(stock = syncedStock)
            val updatedProduct = refreshed.copy(
                cost = newWeightedCost,
                updatedAtMs = nowMs
            )
            dao.upsertProduct(updatedProduct)
            enqueueChange("products", updatedProduct.id, "UPSERT")
        }

        return Result.success(purchase)
    }

    suspend fun recordSupplierPayment(
        supplierId: String,
        amount: Double,
        paymentMethod: String,
        paidBy: String,
        purchaseId: String? = null,
        notes: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): Result<SupplierPaymentEntity> {
        val supplier = dao.getSupplierById(supplierId)
            ?: return Result.failure(IllegalArgumentException("Supplier not found"))
        if (amount <= 0.005) {
            return Result.failure(IllegalArgumentException("Payment amount must be greater than 0"))
        }
        val summary = PurchaseEngine.buildSupplierPayableSummaries(
            suppliers = listOf(supplier),
            purchases = dao.getAllPurchasesOnce(),
            payments = dao.getAllSupplierPaymentsOnce()
        ).firstOrNull { it.supplier.id == supplierId }

        val balanceOwed = summary?.balanceOwed ?: 0.0
        if (balanceOwed <= 0.005) {
            return Result.failure(IllegalArgumentException("No outstanding balance owed to ${supplier.name}"))
        }
        val appliedAmount = PosCalculations.round2(amount.coerceAtMost(balanceOwed))
        val cleanMethod = paymentMethod.trim().ifBlank { "CASH" }.take(40)
        val payment = SupplierPaymentEntity(
            id = "spay_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            supplierId = supplier.id,
            supplierName = supplier.name,
            purchaseId = purchaseId?.takeIf { it.isNotBlank() },
            amount = appliedAmount,
            paymentMethod = cleanMethod,
            paidBy = paidBy.trim().ifBlank { "Admin" }.take(80),
            notes = notes.trim().take(300),
            timestampMs = nowMs
        )
        dao.upsertSupplierPayment(payment)
        enqueueChange("supplier_payments", payment.id, "UPSERT")
        return Result.success(payment)
    }

    // --- GOOGLE DRIVE SNAPSHOT SYNC ---

    suspend fun buildLocalDriveSnapshot(nowMs: Long = System.currentTimeMillis()): DriveSnapshot {
        compactOldStockLogs(nowMs)
        val queue = dao.getSyncQueueOnce()
        val deletedProducts = queue
            .filter { it.collectionName == "products" && it.action == "DELETE" }
            .associate { it.documentId to it.createdAtMs }
        val deletedStaff = queue
            .filter { it.collectionName == "staff" && it.action == "DELETE" }
            .associate { it.documentId to it.createdAtMs }
        val deletedHeldOrders = queue
            .filter { it.collectionName == "held_orders" && it.action == "DELETE" }
            .associate { it.documentId to it.createdAtMs }
        val deletedBatches = queue
            .filter { it.collectionName == "batches" && it.action == "DELETE" }
            .associate { it.documentId to it.createdAtMs }
        val deletedExpenses = queue
            .filter { it.collectionName == "expenses" && it.action == "DELETE" }
            .associate { it.documentId to it.createdAtMs }
        return DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = nowMs,
            settingsUpdatedAtMs = lastSettingsUpdatedAtMs,
            storeSettings = dao.getSettingsOnce(),
            staff = dao.getAllStaffOnce(),
            products = dao.getAllProductsOnce(),
            sales = dao.getAllSalesOnce(),
            stockLogs = dao.getAllStockLogsOnce(),
            heldOrders = dao.getAllHeldOrdersOnce(),
            deletedProductIds = deletedProducts,
            deletedStaffIds = deletedStaff,
            deletedHeldOrderIds = deletedHeldOrders,
            creditPayments = dao.getAllCreditPaymentsOnce(),
            creditCustomers = dao.getAllCreditCustomersOnce(),
            shifts = dao.getAllShiftsOnce(),
            auditLogs = dao.getAllAuditLogsOnce(),
            loyaltyMembers = dao.getAllLoyaltyMembersOnce(),
            batches = dao.getAllBatchesOnce(),
            deletedBatchIds = deletedBatches,
            expenses = dao.getAllExpensesOnce(),
            deletedExpenseIds = deletedExpenses,
            suppliers = dao.getAllSuppliersOnce(),
            purchases = dao.getAllPurchasesOnce(),
            supplierPayments = dao.getAllSupplierPaymentsOnce(),
            cashMovements = dao.getAllCashMovementsOnce()
        )
    }

    suspend fun applyMergedDriveSnapshot(
        merged: DriveSnapshot,
        nowMs: Long = System.currentTimeMillis()
    ) {
        // Apply products + remove tombstoned products
        if (merged.products.isNotEmpty()) {
            dao.upsertProducts(merged.products)
        }
        val activeProductIds = merged.products.map { it.id }.toSet()
        merged.deletedProductIds.keys.forEach { delId ->
            if (delId !in activeProductIds) {
                dao.deleteBatchesForProduct(delId)
                dao.deleteProductById(delId)
            }
        }

        // Apply batches + remove tombstoned batches
        if (merged.batches.isNotEmpty()) {
            dao.upsertBatches(merged.batches)
        }
        val activeBatchIds = merged.batches.map { it.id }.toSet()
        merged.deletedBatchIds.keys.forEach { delBatchId ->
            if (delBatchId !in activeBatchIds) {
                dao.deleteBatchById(delBatchId)
            }
        }

        // Apply sales, stock logs, held orders, Utang 2.0, shifts & audit logs
        if (merged.sales.isNotEmpty()) {
            dao.upsertSales(merged.sales)
        }
        if (merged.creditPayments.isNotEmpty()) {
            dao.upsertCreditPayments(merged.creditPayments)
        }
        if (merged.creditCustomers.isNotEmpty()) {
            dao.upsertCreditCustomers(merged.creditCustomers)
        }
        if (merged.shifts.isNotEmpty()) {
            dao.upsertShifts(merged.shifts)
        }
        if (merged.auditLogs.isNotEmpty()) {
            dao.upsertAuditLogs(merged.auditLogs)
        }
        if (merged.loyaltyMembers.isNotEmpty()) {
            dao.upsertLoyaltyMembers(merged.loyaltyMembers)
        }
        if (merged.stockLogs.isNotEmpty()) {
            val (archivedLogs, regularLogs) = merged.stockLogs.partition { StockLedger.isArchivedLog(it) }
            archivedLogs.forEach { arch ->
                dao.deleteCompactedStockLogs(arch.productId, arch.id, arch.timestampMs)
                dao.upsertArchivedStockLog(arch)
            }
            if (regularLogs.isNotEmpty()) {
                dao.insertStockLogs(regularLogs)
            }
        }
        compactOldStockLogs(nowMs)
        recomputeAllProductStocks()
        if (merged.heldOrders.isNotEmpty()) {
            dao.upsertHeldOrders(merged.heldOrders)
        }
        val activeHeldIds = merged.heldOrders.map { it.id }.toSet()
        merged.deletedHeldOrderIds.keys.forEach { delId ->
            if (delId !in activeHeldIds) {
                dao.deleteHeldOrderById(delId)
            }
        }

        // Apply expenses + remove tombstoned expenses
        if (merged.expenses.isNotEmpty()) {
            dao.upsertExpenses(merged.expenses)
        }
        val activeExpenseIds = merged.expenses.map { it.id }.toSet()
        merged.deletedExpenseIds.keys.forEach { delExpenseId ->
            if (delExpenseId !in activeExpenseIds) {
                rememberedDeletedExpenseIds.add(delExpenseId)
                dao.deleteExpenseById(delExpenseId)
            }
        }

        // Apply append-only suppliers, purchases, and supplier payments
        if (merged.suppliers.isNotEmpty()) {
            dao.upsertSuppliers(merged.suppliers)
        }
        if (merged.purchases.isNotEmpty()) {
            dao.upsertPurchases(merged.purchases)
        }
        if (merged.supplierPayments.isNotEmpty()) {
            dao.upsertSupplierPayments(merged.supplierPayments)
        }
        if (merged.cashMovements.isNotEmpty()) {
            dao.upsertCashMovements(merged.cashMovements)
        }

        // Apply staff (preserving at least one Admin)
        if (merged.staff.any { it.role == "ADMIN" }) {
            val activeStaffIds = merged.staff.map { it.id }.toSet()
            merged.deletedStaffIds.keys.forEach { delId ->
                if (delId !in activeStaffIds) {
                    dao.deleteStaffById(delId)
                }
            }
            dao.upsertStaffList(merged.staff)
        }

        // Apply store settings while preserving local Bluetooth printer binding
        merged.storeSettings?.let { remoteSettings ->
            val local = dao.getSettingsOnce()
            dao.upsertSettings(
                remoteSettings.copy(
                    bluetoothPrinterAddress = local?.bluetoothPrinterAddress,
                    bluetoothPrinterName = local?.bluetoothPrinterName
                )
            )
            if (merged.settingsUpdatedAtMs > lastSettingsUpdatedAtMs) {
                lastSettingsUpdatedAtMs = merged.settingsUpdatedAtMs
            }
        }
    }

    /**
     * Full bi-directional Google Drive sync: pulls remote file, merges safely, uploads merged file,
     * applies merged records locally, and removes flushed sync_queue entries.
     */
    suspend fun syncWithGoogleDrive(): Result<DriveSyncOutcome> {
        val drive = driveSync
            ?: return Result.failure(IllegalStateException("Google Drive sync is unavailable"))
        val snapshotKeysBeforeSync = dao.getSyncQueueOnce().map { it.queueKey }
        val localSnapshot = buildLocalDriveSnapshot()
        val result = drive.syncSnapshot(localSnapshot)
        result.onSuccess { outcome ->
            applyMergedDriveSnapshot(outcome.mergedSnapshot)
            snapshotKeysBeforeSync.forEach { key ->
                dao.removeSyncItem(key)
            }
        }
        return result
    }

    /**
     * Pulls remote changes from Google Drive without overwriting if no local writes are pending.
     */
    suspend fun pullLatestFromGoogleDrive(): Result<DriveSyncOutcome?> {
        val drive = driveSync ?: return Result.success(null)
        val localSnapshot = buildLocalDriveSnapshot()
        val result = drive.pullAndMerge(localSnapshot)
        result.onSuccess { outcome ->
            if (outcome != null) {
                applyMergedDriveSnapshot(outcome.mergedSnapshot)
            }
        }
        return result
    }

    suspend fun getPendingSyncCount(): Int = dao.getSyncQueueOnce().size

    private suspend fun enqueueChange(collection: String, docId: String, action: String) {
        dao.enqueueSync(
            SyncQueueEntity(
                queueKey = "$collection:$docId",
                collectionName = collection,
                documentId = docId,
                action = action,
                createdAtMs = System.currentTimeMillis()
            )
        )
    }
}
