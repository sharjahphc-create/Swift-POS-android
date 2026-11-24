package com.example.data.repository

import com.example.data.local.HeldOrderEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDao
import com.example.data.local.SwiftPosDatabase
import com.example.data.local.SyncQueueEntity
import com.example.data.remote.CloudSyncRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID

class PosRepository(
    private val dao: SwiftPosDao,
    private val cloudSync: CloudSyncRepository? = null
) {
    val staff: Flow<List<StaffEntity>> = dao.observeStaff()
    val products: Flow<List<ProductEntity>> = dao.observeProducts()
    val stockLogs: Flow<List<StockLogEntity>> = dao.observeStockLogs()
    val sales: Flow<List<SaleEntity>> = dao.observeSales()
    val heldOrders: Flow<List<HeldOrderEntity>> = dao.observeHeldOrders()
    val settings: Flow<StoreSettingsEntity> = dao.observeSettings().map { it ?: StoreSettingsEntity() }
    val syncQueue: Flow<List<SyncQueueEntity>> = dao.observeSyncQueue()

    suspend fun initializeDefaults() {
        SwiftPosDatabase.seedDefaultsIfEmpty(dao)
    }

    // --- STAFF & PIN MANAGEMENT ---

    suspend fun authenticatePin(pin: String): StaffEntity? = dao.findStaffByPin(pin)

    suspend fun addStaff(name: String, role: String, pin: String): Result<StaffEntity> {
        val cleanName = name.trim()
        val cleanPin = pin.trim()
        if (cleanName.isBlank()) return Result.failure(IllegalArgumentException("Name is required"))
        if (cleanPin.length < 4 || cleanPin.length > 6 || !cleanPin.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("PIN must be 4-6 digits"))
        }
        val existingPinOwner = dao.findStaffByPin(cleanPin)
        if (existingPinOwner != null) {
            return Result.failure(IllegalArgumentException("PIN is already assigned to ${existingPinOwner.name}"))
        }
        val entity = StaffEntity(
            id = "staff_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            name = cleanName,
            role = role,
            pin = cleanPin
        )
        dao.upsertStaff(entity)
        return Result.success(entity)
    }

    suspend fun updateStaffPin(staffId: String, newPin: String, confirmPin: String): Result<Unit> {
        val cleanPin = newPin.trim()
        if (cleanPin != confirmPin.trim()) {
            return Result.failure(IllegalArgumentException("PIN and confirmation do not match"))
        }
        if (cleanPin.length < 4 || cleanPin.length > 6 || !cleanPin.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("PIN must be 4-6 digits"))
        }
        val duplicate = dao.findStaffByPin(cleanPin)
        if (duplicate != null && duplicate.id != staffId) {
            return Result.failure(IllegalArgumentException("PIN already used by ${duplicate.name}"))
        }
        val all = dao.getAllStaffOnce()
        val target = all.firstOrNull { it.id == staffId }
            ?: return Result.failure(IllegalArgumentException("Staff member not found"))
        dao.upsertStaff(target.copy(pin = cleanPin))
        return Result.success(Unit)
    }

    suspend fun deleteStaff(staffId: String): Result<Unit> {
        val all = dao.getAllStaffOnce()
        val target = all.firstOrNull { it.id == staffId }
            ?: return Result.failure(IllegalArgumentException("Staff member not found"))
        if (target.role == "ADMIN" && all.count { it.role == "ADMIN" } <= 1) {
            return Result.failure(IllegalArgumentException("Cannot delete the last remaining Admin"))
        }
        dao.deleteStaffById(staffId)
        return Result.success(Unit)
    }

    // --- PRODUCTS & INVENTORY ---

    suspend fun findProductByCode(code: String): ProductEntity? =
        dao.findProductByBarcodeOrSku(code.trim())

    suspend fun saveProduct(product: ProductEntity, isCloudConnected: Boolean) {
        val updated = product.copy(updatedAtMs = System.currentTimeMillis())
        dao.upsertProduct(updated)
        queueOrPush("products", updated.id, "UPSERT", isCloudConnected)
    }

    suspend fun deleteProduct(productId: String, isCloudConnected: Boolean) {
        dao.deleteProductById(productId)
        queueOrPush("products", productId, "DELETE", isCloudConnected)
    }

    suspend fun adjustStock(
        productId: String,
        delta: Double,
        reason: String,
        staffName: String,
        isCloudConnected: Boolean
    ): Result<ProductEntity> {
        val existing = dao.getProductById(productId)
            ?: return Result.failure(IllegalArgumentException("Product not found"))
        val newStock = (existing.stock + delta).coerceAtLeast(0.0)
        val updated = existing.copy(stock = newStock, updatedAtMs = System.currentTimeMillis())
        dao.upsertProduct(updated)
        val log = StockLogEntity(
            id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            productId = updated.id,
            productName = updated.name,
            delta = delta,
            newStock = newStock,
            reason = reason.ifBlank { "Manual Adjustment" },
            staffName = staffName,
            timestampMs = System.currentTimeMillis()
        )
        dao.upsertStockLog(log)
        queueOrPush("products", updated.id, "UPSERT", isCloudConnected)
        queueOrPush("stock_logs", log.id, "UPSERT", isCloudConnected)
        return Result.success(updated)
    }

    suspend fun importProducts(products: List<ProductEntity>, isCloudConnected: Boolean) {
        dao.upsertProducts(products)
        products.forEach { p ->
            queueOrPush("products", p.id, "UPSERT", isCloudConnected)
        }
    }

    // --- SALES, CREDIT & REFUNDS ---

    suspend fun saveSaleAndDeductStock(sale: SaleEntity, isCloudConnected: Boolean) {
        dao.upsertSale(sale)
        queueOrPush("sales", sale.id, "UPSERT", isCloudConnected)
        sale.parsedItems.forEach { item ->
            val prod = dao.getProductById(item.productId)
            if (prod != null) {
                val newStock = (prod.stock - item.quantity).coerceAtLeast(0.0)
                val updatedProd = prod.copy(stock = newStock, updatedAtMs = System.currentTimeMillis())
                dao.upsertProduct(updatedProd)
                val log = StockLogEntity(
                    id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    productId = prod.id,
                    productName = prod.name,
                    delta = -item.quantity,
                    newStock = newStock,
                    reason = "Sale ${sale.receiptNumber}",
                    staffName = sale.cashierName,
                    timestampMs = sale.timestampMs
                )
                dao.upsertStockLog(log)
                queueOrPush("products", updatedProd.id, "UPSERT", isCloudConnected)
                queueOrPush("stock_logs", log.id, "UPSERT", isCloudConnected)
            }
        }
    }

    suspend fun markCreditPaid(saleId: String, paidViaCard: Boolean, isCloudConnected: Boolean): Result<SaleEntity> {
        val sale = dao.getSaleById(saleId)
            ?: return Result.failure(IllegalArgumentException("Sale not found"))
        if (sale.creditStatus != "UNPAID") {
            return Result.failure(IllegalArgumentException("Credit is already settled"))
        }
        val updated = sale.copy(
            creditStatus = "PAID",
            cashPaid = if (paidViaCard) sale.cashPaid else sale.cashPaid + sale.creditAmount,
            cardPaid = if (paidViaCard) sale.cardPaid + sale.creditAmount else sale.cardPaid
        )
        dao.upsertSale(updated)
        queueOrPush("sales", updated.id, "UPSERT", isCloudConnected)
        return Result.success(updated)
    }

    suspend fun processRefund(
        saleId: String,
        refundQuantities: Map<String, Double>,
        refundAmount: Double,
        staffName: String,
        isCloudConnected: Boolean
    ): Result<SaleEntity> {
        val sale = dao.getSaleById(saleId)
            ?: return Result.failure(IllegalArgumentException("Sale not found"))
        if (sale.status == "REFUNDED") {
            return Result.failure(IllegalArgumentException("Sale is already fully refunded"))
        }
        val updatedItems = sale.parsedItems.map { item ->
            val req = (refundQuantities[item.productId] ?: 0.0)
                .coerceIn(0.0, item.remainingRefundableQty)
            if (req > 0.0) {
                // Restore stock
                val prod = dao.getProductById(item.productId)
                if (prod != null) {
                    val restored = prod.stock + req
                    val updatedProd = prod.copy(stock = restored, updatedAtMs = System.currentTimeMillis())
                    dao.upsertProduct(updatedProd)
                    val log = StockLogEntity(
                        id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                        productId = prod.id,
                        productName = prod.name,
                        delta = req,
                        newStock = restored,
                        reason = "Refund ${sale.receiptNumber}",
                        staffName = staffName,
                        timestampMs = System.currentTimeMillis()
                    )
                    dao.upsertStockLog(log)
                    queueOrPush("products", updatedProd.id, "UPSERT", isCloudConnected)
                    queueOrPush("stock_logs", log.id, "UPSERT", isCloudConnected)
                }
            }
            item.copy(refundedQty = item.refundedQty + req)
        }
        val isFullyRefunded = updatedItems.all { it.remainingRefundableQty <= 0.0001 }
        val newRefundedTotal = (sale.refundedAmount + refundAmount).coerceAtMost(sale.total)
        val newCreditStatus = if (isFullyRefunded && sale.creditStatus == "UNPAID") "PAID" else sale.creditStatus
        val updatedSale = sale.copy(
            itemsJson = com.example.data.model.SaleLineItem.listToJsonString(updatedItems),
            refundedAmount = newRefundedTotal,
            status = if (isFullyRefunded) "REFUNDED" else "PARTIAL_REFUND",
            creditStatus = newCreditStatus
        )
        dao.upsertSale(updatedSale)
        queueOrPush("sales", updatedSale.id, "UPSERT", isCloudConnected)
        return Result.success(updatedSale)
    }

    // --- HELD ORDERS ---

    suspend fun saveHeldOrder(order: HeldOrderEntity) = dao.upsertHeldOrder(order)
    suspend fun deleteHeldOrder(orderId: String) = dao.deleteHeldOrderById(orderId)

    // --- SETTINGS ---

    suspend fun saveSettings(settings: StoreSettingsEntity, isCloudConnected: Boolean) {
        dao.upsertSettings(settings)
        queueOrPush("store_settings", "default", "UPSERT", isCloudConnected)
    }

    // --- CLOUD SYNC MERGE & QUEUE FLUSH ---

    suspend fun mergeRemoteProducts(remoteProducts: List<ProductEntity>) {
        if (remoteProducts.isNotEmpty()) {
            dao.upsertProducts(remoteProducts)
        }
    }

    suspend fun mergeRemoteSales(remoteSales: List<SaleEntity>) {
        if (remoteSales.isNotEmpty()) {
            dao.upsertSales(remoteSales)
        }
    }

    suspend fun mergeRemoteStockLogs(remoteLogs: List<StockLogEntity>) {
        if (remoteLogs.isNotEmpty()) {
            dao.upsertStockLogs(remoteLogs)
        }
    }

    suspend fun mergeRemoteSettings(remote: StoreSettingsEntity) {
        val local = dao.getSettingsOnce()
        // Keep local Bluetooth printer hardware MAC binding while syncing store profile/currency/tax/theme
        dao.upsertSettings(
            remote.copy(
                bluetoothPrinterAddress = local?.bluetoothPrinterAddress,
                bluetoothPrinterName = local?.bluetoothPrinterName
            )
        )
    }

    suspend fun enqueueFullLocalSnapshot() {
        dao.enqueueSync(SyncQueueEntity("store_settings:default", "store_settings", "default", "UPSERT"))
        dao.getAllProductsOnce().forEach {
            dao.enqueueSync(SyncQueueEntity("products:${it.id}", "products", it.id, "UPSERT"))
        }
        dao.getAllSalesOnce().forEach {
            dao.enqueueSync(SyncQueueEntity("sales:${it.id}", "sales", it.id, "UPSERT"))
        }
    }

    suspend fun flushSyncQueue(): Result<Int> {
        val sync = cloudSync ?: return Result.success(0)
        val pending = dao.getSyncQueueOnce()
        var synced = 0
        var lastError: Throwable? = null
        for (item in pending) {
            val result = pushSingleItem(sync, item)
            if (result.isSuccess) {
                dao.removeSyncItem(item.queueKey)
                synced++
            } else {
                lastError = result.exceptionOrNull()
            }
        }
        return if (lastError != null && synced == 0 && pending.isNotEmpty()) {
            Result.failure(lastError)
        } else {
            Result.success(synced)
        }
    }

    private suspend fun queueOrPush(
        collection: String,
        docId: String,
        action: String,
        isCloudConnected: Boolean
    ) {
        val queueItem = SyncQueueEntity(
            queueKey = "$collection:$docId",
            collectionName = collection,
            documentId = docId,
            action = action
        )
        dao.enqueueSync(queueItem)
        val sync = cloudSync
        if (isCloudConnected && sync != null) {
            val result = pushSingleItem(sync, queueItem)
            if (result.isSuccess) {
                dao.removeSyncItem(queueItem.queueKey)
            }
        }
    }

    private suspend fun pushSingleItem(sync: CloudSyncRepository, item: SyncQueueEntity): Result<Unit> {
        return when (item.collectionName) {
            "store_settings" -> {
                val s = dao.getSettingsOnce() ?: return Result.success(Unit)
                sync.upsertStoreSettings(s)
            }
            "products" -> {
                if (item.action == "DELETE") {
                    sync.deleteProduct(item.documentId)
                } else {
                    val p = dao.getProductById(item.documentId) ?: return Result.success(Unit)
                    sync.upsertProduct(p)
                }
            }
            "sales" -> {
                val sale = dao.getSaleById(item.documentId) ?: return Result.success(Unit)
                sync.upsertSale(sale)
            }
            "stock_logs" -> {
                val log = dao.getStockLogById(item.documentId) ?: return Result.success(Unit)
                sync.createStockLog(log)
            }
            else -> Result.success(Unit)
        }
    }
}
