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

    @Query("SELECT * FROM staff WHERE id = :staffId LIMIT 1")
    suspend fun getStaffById(staffId: String): StaffEntity?

    @Query("SELECT * FROM staff WHERE name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findStaffByName(name: String): StaffEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStaff(staff: StaffEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStaffList(staff: List<StaffEntity>)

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

    @Query("UPDATE products SET stock = :newStock WHERE id = :productId")
    suspend fun updateProductStockOnly(productId: String, newStock: Double)

    @Query("UPDATE products SET stock = :newStock, expiryDateEpochMs = :expiryDateEpochMs WHERE id = :productId")
    suspend fun updateProductStockAndExpiry(productId: String, newStock: Double, expiryDateEpochMs: Long?)

    @Query("DELETE FROM products WHERE id = :id")
    suspend fun deleteProductById(id: String)

    // --- PRODUCT BATCHES (FEFO EXPIRY TRACKING) ---
    @Query("SELECT * FROM batches ORDER BY CASE WHEN expiryDateEpochMs IS NULL THEN 1 ELSE 0 END ASC, expiryDateEpochMs ASC, receivedAtMs ASC, id ASC")
    fun observeAllBatches(): Flow<List<BatchEntity>>

    @Query("SELECT * FROM batches WHERE productId = :productId ORDER BY CASE WHEN expiryDateEpochMs IS NULL THEN 1 ELSE 0 END ASC, expiryDateEpochMs ASC, receivedAtMs ASC, id ASC")
    fun observeBatchesForProduct(productId: String): Flow<List<BatchEntity>>

    @Query("SELECT * FROM batches")
    suspend fun getAllBatchesOnce(): List<BatchEntity>

    @Query("SELECT * FROM batches WHERE productId = :productId ORDER BY CASE WHEN expiryDateEpochMs IS NULL THEN 1 ELSE 0 END ASC, expiryDateEpochMs ASC, receivedAtMs ASC, id ASC")
    suspend fun getBatchesForProductOnce(productId: String): List<BatchEntity>

    @Query("SELECT * FROM batches WHERE id = :id LIMIT 1")
    suspend fun getBatchById(id: String): BatchEntity?

    @Query("SELECT COALESCE(SUM(quantity), 0.0) FROM batches WHERE productId = :productId")
    suspend fun sumBatchQuantitiesForProduct(productId: String): Double

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBatch(batch: BatchEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBatches(batches: List<BatchEntity>)

    @Query("DELETE FROM batches WHERE id = :id")
    suspend fun deleteBatchById(id: String)

    @Query("DELETE FROM batches WHERE productId = :productId")
    suspend fun deleteBatchesForProduct(productId: String)

    // --- STOCK LOGS (APPEND-ONLY LEDGER) ---
    @Query("SELECT * FROM stock_logs ORDER BY timestampMs DESC")
    fun observeStockLogs(): Flow<List<StockLogEntity>>

    @Query("SELECT * FROM stock_logs ORDER BY timestampMs DESC")
    suspend fun getAllStockLogsOnce(): List<StockLogEntity>

    @Query("SELECT * FROM stock_logs WHERE id = :id LIMIT 1")
    suspend fun getStockLogById(id: String): StockLogEntity?

    @Query("SELECT COALESCE(SUM(delta), 0.0) FROM stock_logs WHERE productId = :productId")
    suspend fun sumStockDeltasForProduct(productId: String): Double

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertStockLog(log: StockLogEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertStockLogs(logs: List<StockLogEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertArchivedStockLog(log: StockLogEntity)

    @Query("DELETE FROM stock_logs WHERE productId = :productId AND id != :archiveId AND timestampMs <= :watermarkMs")
    suspend fun deleteCompactedStockLogs(productId: String, archiveId: String, watermarkMs: Long)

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

    @Query("SELECT * FROM held_orders ORDER BY createdAtMs DESC")
    suspend fun getAllHeldOrdersOnce(): List<HeldOrderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHeldOrder(order: HeldOrderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHeldOrders(orders: List<HeldOrderEntity>)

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

    @Query("SELECT * FROM sync_queue WHERE queueKey = :queueKey LIMIT 1")
    suspend fun getSyncQueueItem(queueKey: String): SyncQueueEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun enqueueSync(item: SyncQueueEntity)

    @Query("DELETE FROM sync_queue WHERE queueKey = :queueKey")
    suspend fun removeSyncItem(queueKey: String)

    @Query("DELETE FROM sync_queue")
    suspend fun clearSyncQueue()

    // --- CREDIT PAYMENTS (UTANG 2.0) ---
    @Query("SELECT * FROM credit_payments ORDER BY timestampMs DESC")
    fun observeCreditPayments(): Flow<List<CreditPaymentEntity>>

    @Query("SELECT * FROM credit_payments ORDER BY timestampMs DESC")
    suspend fun getAllCreditPaymentsOnce(): List<CreditPaymentEntity>

    @Query("SELECT * FROM credit_payments WHERE saleId = :saleId ORDER BY timestampMs ASC")
    suspend fun getCreditPaymentsForSaleOnce(saleId: String): List<CreditPaymentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCreditPayment(payment: CreditPaymentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCreditPayments(payments: List<CreditPaymentEntity>)

    // --- CREDIT CUSTOMERS & LIMITS (UTANG 2.0) ---
    @Query("SELECT * FROM credit_customers ORDER BY name ASC")
    fun observeCreditCustomers(): Flow<List<CreditCustomerEntity>>

    @Query("SELECT * FROM credit_customers")
    suspend fun getAllCreditCustomersOnce(): List<CreditCustomerEntity>

    @Query("SELECT * FROM credit_customers WHERE customerKey = :customerKey LIMIT 1")
    suspend fun getCreditCustomerByKey(customerKey: String): CreditCustomerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCreditCustomer(customer: CreditCustomerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCreditCustomers(customers: List<CreditCustomerEntity>)

    // --- SHIFTS & CASH DRAWER ---
    @Query("SELECT * FROM shifts ORDER BY openedAtMs DESC")
    fun observeShifts(): Flow<List<ShiftEntity>>

    @Query("SELECT * FROM shifts ORDER BY openedAtMs DESC")
    suspend fun getAllShiftsOnce(): List<ShiftEntity>

    @Query("SELECT * FROM shifts WHERE status = 'OPEN' ORDER BY openedAtMs DESC LIMIT 1")
    suspend fun getOpenShiftOnce(): ShiftEntity?

    @Query("SELECT * FROM shifts WHERE id = :id LIMIT 1")
    suspend fun getShiftById(id: String): ShiftEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertShift(shift: ShiftEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertShifts(shifts: List<ShiftEntity>)

    // --- AUDIT LOGS (ADMIN ONLY) ---
    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC LIMIT 500")
    fun observeAuditLogs(): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs ORDER BY timestampMs DESC LIMIT 500")
    suspend fun getAllAuditLogsOnce(): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAuditLog(log: AuditLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAuditLogs(logs: List<AuditLogEntity>)

    // --- CUSTOMER LOYALTY ---
    @Query("SELECT * FROM loyalty_members ORDER BY updatedAtMs DESC")
    fun observeLoyaltyMembers(): Flow<List<LoyaltyMemberEntity>>

    @Query("SELECT * FROM loyalty_members ORDER BY updatedAtMs DESC")
    suspend fun getAllLoyaltyMembersOnce(): List<LoyaltyMemberEntity>

    @Query("SELECT * FROM loyalty_members WHERE phoneKey = :phoneKey LIMIT 1")
    suspend fun getLoyaltyMemberByPhoneKey(phoneKey: String): LoyaltyMemberEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLoyaltyMember(member: LoyaltyMemberEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLoyaltyMembers(members: List<LoyaltyMemberEntity>)

    // --- EXPENSES (ADMIN ONLY) ---
    @Query("SELECT * FROM expenses ORDER BY dateEpochMs DESC, updatedAtMs DESC")
    fun observeExpenses(): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses ORDER BY dateEpochMs DESC, updatedAtMs DESC")
    suspend fun getAllExpensesOnce(): List<ExpenseEntity>

    @Query("SELECT * FROM expenses WHERE id = :id LIMIT 1")
    suspend fun getExpenseById(id: String): ExpenseEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExpense(expense: ExpenseEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExpenses(expenses: List<ExpenseEntity>)

    @Query("DELETE FROM expenses WHERE id = :id")
    suspend fun deleteExpenseById(id: String)

    // --- SUPPLIERS & PURCHASES (ADMIN ONLY) ---
    @Query("SELECT * FROM suppliers ORDER BY name ASC")
    fun observeSuppliers(): Flow<List<SupplierEntity>>

    @Query("SELECT * FROM suppliers ORDER BY name ASC")
    suspend fun getAllSuppliersOnce(): List<SupplierEntity>

    @Query("SELECT * FROM suppliers WHERE id = :id LIMIT 1")
    suspend fun getSupplierById(id: String): SupplierEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSupplier(supplier: SupplierEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSuppliers(suppliers: List<SupplierEntity>)

    @Query("SELECT * FROM purchases ORDER BY dateEpochMs DESC, createdAtMs DESC")
    fun observePurchases(): Flow<List<PurchaseEntity>>

    @Query("SELECT * FROM purchases ORDER BY dateEpochMs DESC, createdAtMs DESC")
    suspend fun getAllPurchasesOnce(): List<PurchaseEntity>

    @Query("SELECT * FROM purchases WHERE id = :id LIMIT 1")
    suspend fun getPurchaseById(id: String): PurchaseEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPurchase(purchase: PurchaseEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPurchases(purchases: List<PurchaseEntity>)

    @Query("SELECT * FROM supplier_payments ORDER BY timestampMs DESC")
    fun observeSupplierPayments(): Flow<List<SupplierPaymentEntity>>

    @Query("SELECT * FROM supplier_payments ORDER BY timestampMs DESC")
    suspend fun getAllSupplierPaymentsOnce(): List<SupplierPaymentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSupplierPayment(payment: SupplierPaymentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSupplierPayments(payments: List<SupplierPaymentEntity>)

    // --- SHIFT CASH MOVEMENTS (CASH IN / CASH OUT) ---

    @Query("SELECT * FROM cash_movements ORDER BY timestampMs DESC")
    fun observeCashMovements(): Flow<List<CashMovementEntity>>

    @Query("SELECT * FROM cash_movements WHERE shiftId = :shiftId ORDER BY timestampMs ASC")
    fun observeCashMovementsForShift(shiftId: String): Flow<List<CashMovementEntity>>

    @Query("SELECT * FROM cash_movements ORDER BY timestampMs DESC")
    suspend fun getAllCashMovementsOnce(): List<CashMovementEntity>

    @Query("SELECT * FROM cash_movements WHERE shiftId = :shiftId ORDER BY timestampMs ASC")
    suspend fun getCashMovementsForShiftOnce(shiftId: String): List<CashMovementEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCashMovement(movement: CashMovementEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCashMovements(movements: List<CashMovementEntity>)
}
