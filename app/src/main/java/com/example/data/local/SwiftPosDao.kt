package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SwiftPosDao {
    // --- STAFF ---
    @Query("SELECT * FROM staff ORDER BY role ASC, name ASC")
    fun observeStaff(): Flow<List<StaffEntity>>

    @Query("SELECT * FROM staff")
    suspend fun getAllStaffOnce(): List<StaffEntity>

    @Query("SELECT * FROM staff WHERE pin = :pin LIMIT 1")
    suspend fun findStaffByPin(pin: String): StaffEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStaff(staff: StaffEntity)

    @Query("DELETE FROM staff WHERE id = :staffId")
    suspend fun deleteStaffById(staffId: String)

    // --- PRODUCTS ---
    @Query("SELECT * FROM products ORDER BY name ASC")
    fun observeProducts(): Flow<List<ProductEntity>>

    @Query("SELECT * FROM products")
    suspend fun getAllProductsOnce(): List<ProductEntity>

    @Query("SELECT * FROM products WHERE id = :id LIMIT 1")
    suspend fun getProductById(id: String): ProductEntity?

    @Query("SELECT * FROM products WHERE barcode = :code OR sku = :code LIMIT 1")
    suspend fun findProductByBarcodeOrSku(code: String): ProductEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProduct(product: ProductEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProducts(products: List<ProductEntity>)

    @Query("DELETE FROM products WHERE id = :id")
    suspend fun deleteProductById(id: String)

    // --- STOCK LOGS ---
    @Query("SELECT * FROM stock_logs ORDER BY timestampMs DESC LIMIT 300")
    fun observeStockLogs(): Flow<List<StockLogEntity>>

    @Query("SELECT * FROM stock_logs WHERE id = :id LIMIT 1")
    suspend fun getStockLogById(id: String): StockLogEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStockLog(log: StockLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStockLogs(logs: List<StockLogEntity>)

    // --- SALES ---
    @Query("SELECT * FROM sales ORDER BY timestampMs DESC")
    fun observeSales(): Flow<List<SaleEntity>>

    @Query("SELECT * FROM sales")
    suspend fun getAllSalesOnce(): List<SaleEntity>

    @Query("SELECT * FROM sales WHERE id = :id LIMIT 1")
    suspend fun getSaleById(id: String): SaleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSale(sale: SaleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSales(sales: List<SaleEntity>)

    // --- HELD ORDERS ---
    @Query("SELECT * FROM held_orders ORDER BY createdAtMs DESC")
    fun observeHeldOrders(): Flow<List<HeldOrderEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHeldOrder(order: HeldOrderEntity)

    @Query("DELETE FROM held_orders WHERE id = :id")
    suspend fun deleteHeldOrderById(id: String)

    // --- STORE SETTINGS ---
    @Query("SELECT * FROM store_settings WHERE id = 'default' LIMIT 1")
    fun observeSettings(): Flow<StoreSettingsEntity?>

    @Query("SELECT * FROM store_settings WHERE id = 'default' LIMIT 1")
    suspend fun getSettingsOnce(): StoreSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: StoreSettingsEntity)

    // --- SYNC QUEUE ---
    @Query("SELECT * FROM sync_queue ORDER BY createdAtMs ASC")
    fun observeSyncQueue(): Flow<List<SyncQueueEntity>>

    @Query("SELECT * FROM sync_queue ORDER BY createdAtMs ASC")
    suspend fun getSyncQueueOnce(): List<SyncQueueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueueSync(item: SyncQueueEntity)

    @Query("DELETE FROM sync_queue WHERE queueKey = :queueKey")
    suspend fun removeSyncItem(queueKey: String)

    @Query("DELETE FROM sync_queue")
    suspend fun clearSyncQueue()
}
