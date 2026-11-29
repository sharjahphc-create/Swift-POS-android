package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BatchEntity
import com.example.data.local.CashMovementEntity
import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ExpenseEntity
import com.example.data.local.ProductEntity
import com.example.data.local.PurchaseEntity
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SupplierEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.AuditActionType
import com.example.data.model.CartItem
import com.example.data.model.CashMovementType
import com.example.data.model.CreditStatus
import com.example.data.model.DiscountType
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import com.example.data.model.SaleStatus
import com.example.data.model.ShiftStatus
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.i18n.Translations
import com.example.util.BatchManager
import com.example.util.ManagerApprovalAction
import com.example.util.ManagerApprovalAttemptResult
import com.example.util.ManagerApprovalPolicy
import com.example.util.PinSecurity
import com.example.util.PurchaseLineItem
import com.example.viewmodel.PosUiEvent
import com.example.viewmodel.SwiftPosViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RefundSyncRaceAndBatchAddTest {

    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repo: PosRepository
    private val testDispatcher = UnconfinedTestDispatcher()
    private val baseClockMs = 1_780_000_000_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("swiftpos_last_added_qty", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("swiftpos_login_lockout", Context.MODE_PRIVATE).edit().clear().commit()
        val directExecutor = Executor { runnable -> runnable.run() }
        db = Room.inMemoryDatabaseBuilder(context, SwiftPosDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(directExecutor)
            .setTransactionExecutor(directExecutor)
            .build()
        repo = PosRepository(db.dao(), driveSync = null)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun seedStaffAndSettings(
        settings: StoreSettingsEntity = StoreSettingsEntity()
    ): Pair<StaffEntity, StaffEntity> {
        val admin = StaffEntity(
            id = "staff_admin",
            name = "Admin Alex",
            role = "ADMIN",
            pinHash = PinSecurity.hashPin("7890"),
            mustChangePin = false
        )
        val cashier = StaffEntity(
            id = "staff_cashier",
            name = "Cashier Sam",
            role = "CASHIER",
            pinHash = PinSecurity.hashPin("4321"),
            mustChangePin = false
        )
        db.dao().upsertStaff(admin)
        db.dao().upsertStaff(cashier)
        db.dao().upsertSettings(settings)
        return admin to cashier
    }

    // =========================================================================
    // PART A: REFUND & SYNC RACE FIX TESTS
    // =========================================================================

    private suspend fun createCompletedSale(
        id: String,
        receiptNumber: String,
        product: ProductEntity,
        quantity: Double,
        cashierName: String,
        timestampMs: Long = baseClockMs + 50L
    ): SaleEntity {
        val total = PosCalculations.round2(product.price * quantity)
        val line = SaleLineItem(
            productId = product.id,
            name = product.name,
            unit = product.unit,
            quantity = quantity,
            unitPrice = product.price,
            discountAmount = 0.0,
            unitCost = product.cost
        )
        val sale = SaleEntity(
            id = id,
            receiptNumber = receiptNumber,
            itemsJson = SaleLineItem.listToJsonString(listOf(line)),
            subtotal = total,
            itemDiscountsTotal = 0.0,
            orderDiscountType = DiscountType.NONE.name,
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = total,
            paymentMethod = PaymentMethod.CASH.name,
            cashPaid = total,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = CreditStatus.NONE.name,
            cashierName = cashierName,
            status = SaleStatus.COMPLETED.name,
            refundedAmount = 0.0,
            timestampMs = timestampMs,
            totalCost = PosCalculations.round2(product.cost * quantity)
        )
        repo.saveSaleAndDeductStock(sale)
        return db.dao().getSaleById(id)!!
    }

    @Test
    fun refundedSaleSavedLocallyWhileSyncInProgress_remainsRefundedAfterMergeApplied() = runTest {
        seedStaffAndSettings()
        val prod = ProductEntity(
            id = "prod_milk",
            name = "Fresh Milk 1L",
            sku = "MLK-1",
            barcode = "1234567890123",
            category = "Dairy",
            price = 10.0,
            cost = 6.0,
            stock = 10.0,
            openingStock = 10.0,
            minStock = 2.0,
            unit = "Bottle",
            expiryDateEpochMs = baseClockMs + 10L * PosCalculations.MILLIS_PER_DAY,
            isPerishable = true,
            updatedAtMs = baseClockMs
        )
        repo.saveProduct(prod)

        // 1. Complete a cash sale for 2 units -> stock becomes 8, sale status = COMPLETED
        val completedSale = createCompletedSale(
            id = "sale_refund_race_1",
            receiptNumber = "INV-RACE-001",
            product = prod,
            quantity = 2.0,
            cashierName = "Cashier Sam"
        )
        assertEquals(SaleStatus.COMPLETED.name, completedSale.status)
        assertEquals(8.0, db.dao().getProductById(prod.id)!!.stock, 0.0001)

        // 2. Capture a Drive snapshot BEFORE the refund (simulating an in-flight sync)
        val staleInFlightSnapshot = repo.buildLocalDriveSnapshot()
        assertEquals(
            SaleStatus.COMPLETED.name,
            staleInFlightSnapshot.sales.first { it.id == completedSale.id }.status
        )

        // Ensure timestamps move forward slightly for updatedAtMs comparison
        val batchBeforeRefund = db.dao().getBatchesForProductOnce(prod.id).first()
        db.dao().upsertBatch(batchBeforeRefund.copy(updatedAtMs = baseClockMs + 100L))
        db.dao().upsertProduct(db.dao().getProductById(prod.id)!!.copy(updatedAtMs = baseClockMs + 100L))
        val staleSnapWithOlderTs = staleInFlightSnapshot.copy(
            products = staleInFlightSnapshot.products.map { it.copy(updatedAtMs = baseClockMs + 100L) },
            batches = staleInFlightSnapshot.batches.map { it.copy(updatedAtMs = baseClockMs + 100L) }
        )

        // 3. While the stale sync is in flight, process a full refund locally!
        val refundRes = repo.processRefund(
            saleId = completedSale.id,
            refundQuantities = mapOf(prod.id to 2.0),
            refundAmount = completedSale.total,
            staffName = "Cashier Sam",
            approverName = "Admin Alex"
        ).getOrThrow()
        assertEquals(SaleStatus.REFUNDED.name, refundRes.status)
        assertEquals(10.0, db.dao().getProductById(prod.id)!!.stock, 0.0001)

        // Clear sync_queue to prove applyMergedDriveSnapshot re-enqueues the preserved refunded sale
        db.dao().clearSyncQueue()

        // 4. Stale in-flight sync finishes and calls applyMergedDriveSnapshot with the older COMPLETED copy
        val keptLocalChanges = repo.applyMergedDriveSnapshot(staleSnapWithOlderTs, nowMs = baseClockMs + 10_000L)

        // 5. Verify: sale is STILL REFUNDED, stock is STILL restored to 10.0, and sales:<id> was re-enqueued!
        assertTrue("applyMergedDriveSnapshot must report kept local changes", keptLocalChanges)
        val persistedSale = db.dao().getSaleById(completedSale.id)!!
        assertEquals(SaleStatus.REFUNDED.name, persistedSale.status)
        assertEquals(completedSale.total, persistedSale.refundedAmount, 0.0001)
        assertEquals(10.0, db.dao().getProductById(prod.id)!!.stock, 0.0001)

        val queuedKeys = db.dao().getSyncQueueOnce().map { it.queueKey }.toSet()
        assertTrue("Refunded sale must be re-enqueued in sync_queue", "sales:${completedSale.id}" in queuedKeys)
    }

    @Test
    fun applyMergedDriveSnapshot_preservesNewerOrMissingLocalRowsAcrossCollections() = runTest {
        seedStaffAndSettings()
        val olderTs = baseClockMs + 1_000L
        val newerTs = baseClockMs + 5_000L

        // Local rows saved while sync was in flight
        val localProd = ProductEntity(
            id = "p_local_newer", name = "Newer Name", sku = "S1", barcode = "B1",
            category = "General", price = 15.0, cost = 8.0, stock = 5.0, openingStock = 5.0,
            minStock = 1.0, unit = "PCs", updatedAtMs = newerTs
        )
        val localBatch = BatchEntity(
            id = "b_local_newer", productId = localProd.id, quantity = 5.0,
            expiryDateEpochMs = null, costPerUnit = 8.0, receivedAtMs = olderTs, updatedAtMs = newerTs
        )
        val localCreditPay = CreditPaymentEntity(
            id = "cp_local", saleId = "sale_1", customerKey = "cust_1",
            customerName = "Ali", customerPhone = "050123", amount = 50.0,
            paymentMethod = "CASH", cashierName = "Sam", timestampMs = newerTs
        )
        val localCreditCust = CreditCustomerEntity(
            customerKey = "cust_1", name = "Ali Updated", phone = "050123",
            creditLimit = 500.0, blockWhenExceeded = true, updatedAtMs = newerTs
        )
        val localShift = ShiftEntity(
            id = "shift_1", openedBy = "Sam", openedAtMs = olderTs, openingCash = 100.0,
            status = ShiftStatus.CLOSED.name, closedBy = "Sam", closedAtMs = newerTs, countedCash = 150.0
        )
        val localCashMove = CashMovementEntity(
            id = "cm_local", shiftId = "shift_1", type = CashMovementType.CASH_IN.name,
            amount = 50.0, reason = "Float", staffName = "Sam", timestampMs = newerTs
        )
        val localExpense = ExpenseEntity(
            id = "exp_1", category = "Rent", amount = 1200.0, note = "Updated note",
            dateEpochMs = olderTs, paidBy = "Admin", updatedAtMs = newerTs
        )
        val localSupplier = SupplierEntity(
            id = "sup_1", name = "Fresh Foods Updated", phone = "050999", updatedAtMs = newerTs
        )
        val localPurchase = PurchaseEntity(
            id = "pur_local", supplierId = "sup_1", supplierName = "Fresh Foods Updated",
            invoiceNumber = "INV-99", itemsJson = "[]", totalAmount = 200.0,
            paidAmount = 100.0, dateEpochMs = newerTs, receivedBy = "Admin", createdAtMs = newerTs
        )

        db.dao().upsertProduct(localProd)
        db.dao().upsertBatch(localBatch)
        db.dao().upsertCreditPayment(localCreditPay)
        db.dao().upsertCreditCustomer(localCreditCust)
        db.dao().upsertShift(localShift)
        db.dao().upsertCashMovement(localCashMove)
        db.dao().upsertExpense(localExpense)
        db.dao().upsertSupplier(localSupplier)
        db.dao().upsertPurchase(localPurchase)
        db.dao().clearSyncQueue()

        // Stale merged snapshot with older copies or missing rows
        val staleMerged = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = olderTs,
            products = listOf(localProd.copy(name = "Older Name", price = 12.0, updatedAtMs = olderTs)),
            batches = listOf(localBatch.copy(quantity = 2.0, updatedAtMs = olderTs)),
            creditPayments = emptyList(),
            creditCustomers = listOf(localCreditCust.copy(name = "Ali Older", creditLimit = 100.0, updatedAtMs = olderTs)),
            shifts = listOf(localShift.copy(status = ShiftStatus.OPEN.name, closedBy = null, closedAtMs = null, countedCash = null)),
            cashMovements = emptyList(),
            expenses = listOf(localExpense.copy(amount = 900.0, note = "Old note", updatedAtMs = olderTs)),
            suppliers = listOf(localSupplier.copy(name = "Fresh Foods Older", updatedAtMs = olderTs)),
            purchases = emptyList()
        )

        val kept = repo.applyMergedDriveSnapshot(staleMerged, nowMs = newerTs + 1_000L)
        assertTrue(kept)

        assertEquals("Newer Name", db.dao().getProductById(localProd.id)!!.name)
        assertEquals(5.0, db.dao().getBatchById(localBatch.id)!!.quantity, 0.0001)
        assertEquals(1, db.dao().getAllCreditPaymentsOnce().size)
        assertEquals("Ali Updated", db.dao().getCreditCustomerByKey("cust_1")!!.name)
        assertEquals(ShiftStatus.CLOSED.name, db.dao().getAllShiftsOnce().first().status)
        assertEquals(1, db.dao().getAllCashMovementsOnce().size)
        assertEquals(1200.0, db.dao().getExpenseById("exp_1")!!.amount, 0.0001)
        assertEquals("Fresh Foods Updated", db.dao().getSupplierById("sup_1")!!.name)
        assertEquals(1, db.dao().getAllPurchasesOnce().size)

        val queued = db.dao().getSyncQueueOnce().map { it.queueKey }.toSet()
        assertTrue("products:${localProd.id}" in queued)
        assertTrue("batches:${localBatch.id}" in queued)
        assertTrue("credit_payments:${localCreditPay.id}" in queued)
        assertTrue("credit_customers:cust_1" in queued)
        assertTrue("shifts:shift_1" in queued)
        assertTrue("cash_movements:${localCashMove.id}" in queued)
        assertTrue("expenses:exp_1" in queued)
        assertTrue("suppliers:sup_1" in queued)
        assertTrue("purchases:${localPurchase.id}" in queued)
    }

    @Test
    fun submitManagerApprovalPin_refundExecutesCleanly_andNullBlockEmitsLostActionWarning() = runTest(testDispatcher) {
        val (admin, cashier) = seedStaffAndSettings(
            StoreSettingsEntity(requireApprovalRefund = true)
        )
        val prod = ProductEntity(
            id = "p_ref", name = "Juice", sku = "J1", barcode = "999",
            category = "Drinks", price = 5.0, cost = 2.0, stock = 10.0, openingStock = 10.0,
            minStock = 2.0, unit = "PCs", isPerishable = false
        )
        repo.saveProduct(prod)
        val sale = createCompletedSale(
            id = "sale_vm_ref_1",
            receiptNumber = "INV-VM-001",
            product = prod,
            quantity = 1.0,
            cashierName = cashier.name
        )

        val vm = SwiftPosViewModel(repo, driveSync = null, appContext = context)
        advanceUntilIdle()
        var loggedIn = false
        vm.loginWithStaffPin(cashier.id, "4321") { loggedIn = true }
        advanceUntilIdle()
        assertTrue(loggedIn)

        // Trigger refund -> requires manager approval
        vm.processRefund(sale, mapOf(prod.id to 1.0))
        advanceUntilIdle()
        assertNotNull(vm.pendingManagerApproval.value)
        assertEquals(ManagerApprovalAction.REFUND, vm.pendingManagerApproval.value!!.action)

        // Submit Admin PIN -> refund completes & persists REFUNDED
        var attemptResult: ManagerApprovalAttemptResult? = null
        vm.submitManagerApprovalPin("7890", preferredAdminId = admin.id) { attemptResult = it }
        advanceUntilIdle()

        assertTrue(attemptResult is ManagerApprovalAttemptResult.Approved)
        assertEquals(SaleStatus.REFUNDED.name, db.dao().getSaleById(sale.id)!!.status)
        assertEquals(10.0, db.dao().getProductById(prod.id)!!.stock, 0.0001)

        // Now verify defensive warning if pendingApprovalActionBlock was somehow null when approval succeeds
        val sale2 = createCompletedSale(
            id = "sale_vm_ref_2",
            receiptNumber = "INV-VM-002",
            product = db.dao().getProductById(prod.id)!!,
            quantity = 1.0,
            cashierName = cashier.name
        )
        vm.processRefund(sale2, mapOf(prod.id to 1.0))
        advanceUntilIdle()
        assertNotNull(vm.pendingManagerApproval.value)

        // Simulate lost action block before submitManagerApprovalPin
        val blockField = SwiftPosViewModel::class.java.getDeclaredField("pendingApprovalActionBlock")
        blockField.isAccessible = true
        blockField.set(vm, null)

        val warningDeferred = async {
            vm.events.first { it is PosUiEvent.ShowMessage && it.isWarning } as PosUiEvent.ShowMessage
        }
        vm.submitManagerApprovalPin("7890", preferredAdminId = admin.id) {}
        advanceUntilIdle()

        val warningEvent = warningDeferred.await()
        assertEquals("Approval succeeded but the action was lost, please retry", warningEvent.message)
    }

    // =========================================================================
    // PART B: IMPROVED ADD STOCK FOR BATCHES TESTS
    // =========================================================================

    @Test
    fun addStockBatch_mergesSameExpiry_createsNewForDifferentDate_andHandlesPerishableVsNonPerishable() = runTest {
        seedStaffAndSettings()
        val exp1 = BatchManager.lastDayOfMonthEpochMs(2026, 12)
        val exp2 = BatchManager.lastDayOfMonthEpochMs(2027, 1)

        val perishableMilk = ProductEntity(
            id = "p_perish_milk",
            name = "Organic Milk",
            sku = "MLK-ORG",
            barcode = "555000111",
            category = "Dairy",
            price = 8.0,
            cost = 5.0,
            stock = 0.0,
            openingStock = 0.0,
            minStock = 3.0,
            unit = "Bottle",
            expiryDateEpochMs = null,
            isPerishable = true
        )
        val nonPerishableSoap = ProductEntity(
            id = "p_nonperish_soap",
            name = "Dish Soap",
            sku = "CLN-01",
            barcode = "555000222",
            category = "Household",
            price = 6.0,
            cost = 3.0,
            stock = 0.0,
            openingStock = 0.0,
            minStock = 2.0,
            unit = "Bottle",
            expiryDateEpochMs = null,
            isPerishable = false
        )
        repo.saveProduct(perishableMilk)
        repo.saveProduct(nonPerishableSoap)

        // 1. Perishable without expiry date MUST fail
        val missingExpRes = repo.addStockToBatch(
            productId = perishableMilk.id,
            quantity = 10.0,
            expiryDateEpochMs = null,
            staffName = "Admin Alex"
        )
        assertTrue("Perishable product must require expiry date", missingExpRes.isFailure)

        // 2. Perishable with exp1 creates a batch and writes StockLogEntity with reason "Add stock" & staffName
        val add1 = repo.addStockToBatch(
            productId = perishableMilk.id,
            quantity = 10.0,
            expiryDateEpochMs = exp1,
            costPerUnit = 4.80,
            staffName = "Admin Alex"
        ).getOrThrow()
        assertEquals(10.0, add1.stock, 0.0001)
        assertEquals(1, db.dao().getBatchesForProductOnce(perishableMilk.id).size)

        val logsAfter1 = db.dao().getAllStockLogsOnce().filter { it.productId == perishableMilk.id }
        assertEquals(1, logsAfter1.size)
        assertEquals("Add stock", logsAfter1[0].reason)
        assertEquals("Admin Alex", logsAfter1[0].staffName)
        assertEquals(10.0, logsAfter1[0].delta, 0.0001)

        // 3. Adding again with the SAME expiry date merges into the existing batch
        repo.addStockToBatch(
            productId = perishableMilk.id,
            quantity = 5.0,
            expiryDateEpochMs = exp1,
            staffName = "Cashier Sam"
        ).getOrThrow()
        val batchesAfterSameDate = db.dao().getBatchesForProductOnce(perishableMilk.id)
        assertEquals(1, batchesAfterSameDate.size)
        assertEquals(15.0, batchesAfterSameDate[0].quantity, 0.0001)

        // 4. Adding with a DIFFERENT expiry date creates a second batch
        repo.addStockToBatch(
            productId = perishableMilk.id,
            quantity = 8.0,
            expiryDateEpochMs = exp2,
            costPerUnit = 5.20,
            staffName = "Admin Alex"
        ).getOrThrow()
        val batchesAfterSecondDate = db.dao().getBatchesForProductOnce(perishableMilk.id)
        assertEquals(2, batchesAfterSecondDate.size)
        assertEquals(23.0, db.dao().getProductById(perishableMilk.id)!!.stock, 0.0001)

        // 5. Non-perishable product uses a single batch with null expiry across multiple additions
        repo.addStockToBatch(nonPerishableSoap.id, 12.0, expiryDateEpochMs = null, staffName = "Admin Alex").getOrThrow()
        repo.addStockToBatch(nonPerishableSoap.id, 8.0, expiryDateEpochMs = exp1, staffName = "Admin Alex").getOrThrow()
        val soapBatches = db.dao().getBatchesForProductOnce(nonPerishableSoap.id)
        assertEquals(1, soapBatches.size)
        assertNull(soapBatches[0].expiryDateEpochMs)
        assertEquals(20.0, soapBatches[0].quantity, 0.0001)

        // 6. ReceiveStock (recordPurchase) also enforces expiry date for perishable products
        val sup = repo.saveSupplier(SupplierEntity(id = "sup_d", name = "Dairy Co")).getOrThrow()
        val failPur = repo.recordPurchase(
            supplierId = sup.id,
            invoiceNumber = "PO-FAIL",
            items = listOf(
                PurchaseLineItem(
                    productId = perishableMilk.id,
                    productName = perishableMilk.name,
                    unit = perishableMilk.unit,
                    quantity = 5.0,
                    unitCost = 4.5,
                    expiryDateEpochMs = null
                )
            ),
            paidAmount = 0.0,
            dateEpochMs = baseClockMs,
            receivedBy = "Admin Alex"
        )
        assertTrue("Purchase of perishable item without expiry must fail", failPur.isFailure)
    }

    @Test
    fun monthYearShortcut_resolvesToExactLastDayOfMonth_includingLeapYears() {
        assertEquals("2026-01-31", BatchManager.expiryDayKey(BatchManager.lastDayOfMonthEpochMs(2026, 1)))
        assertEquals("2026-02-28", BatchManager.expiryDayKey(BatchManager.lastDayOfMonthEpochMs(2026, 2)))
        assertEquals("2028-02-29", BatchManager.expiryDayKey(BatchManager.lastDayOfMonthEpochMs(2028, 2)))
        assertEquals("2026-04-30", BatchManager.expiryDayKey(BatchManager.lastDayOfMonthEpochMs(2026, 4)))
        assertEquals("2026-12-31", BatchManager.expiryDayKey(BatchManager.lastDayOfMonthEpochMs(2026, 12)))
    }

    @Test
    fun evaluateExpiryWarning_detectsPastDatesAndEarlierThanExistingBatches() {
        val now = BatchManager.lastDayOfMonthEpochMs(2026, 6) // 2026-06-30
        val pastDate = BatchManager.lastDayOfMonthEpochMs(2026, 5) // 2026-05-31
        val existingExpiry = BatchManager.lastDayOfMonthEpochMs(2026, 9) // 2026-09-30
        val earlierFuture = BatchManager.lastDayOfMonthEpochMs(2026, 8) // 2026-08-31
        val laterFuture = BatchManager.lastDayOfMonthEpochMs(2026, 11) // 2026-11-30

        val existingBatches = listOf(
            BatchEntity(id = "b1", productId = "p1", quantity = 5.0, expiryDateEpochMs = existingExpiry)
        )

        val pastWarn = BatchManager.evaluateExpiryWarning(pastDate, existingBatches, nowMs = now)
        assertTrue(pastWarn.isPast)
        assertTrue(pastWarn.isEarlierThanExisting)
        assertTrue(pastWarn.hasWarning)

        val earlierWarn = BatchManager.evaluateExpiryWarning(earlierFuture, existingBatches, nowMs = now)
        assertFalse(earlierWarn.isPast)
        assertTrue(earlierWarn.isEarlierThanExisting)
        assertTrue(earlierWarn.hasWarning)
        assertEquals(existingExpiry, earlierWarn.existingLaterExpiryMs)

        val sameDateWarn = BatchManager.evaluateExpiryWarning(existingExpiry, existingBatches, nowMs = now)
        assertFalse(sameDateWarn.hasWarning)

        val laterWarn = BatchManager.evaluateExpiryWarning(laterFuture, existingBatches, nowMs = now)
        assertFalse(laterWarn.hasWarning)
    }

    @Test
    fun editBatch_writesStockLog_mergesMatchingDate_andRequiresApprovalWhenEnabled() = runTest(testDispatcher) {
        val (admin, cashier) = seedStaffAndSettings(
            StoreSettingsEntity(requireApprovalStockAdjust = true)
        )
        val exp1 = BatchManager.lastDayOfMonthEpochMs(2026, 10)
        val exp2 = BatchManager.lastDayOfMonthEpochMs(2026, 11)
        val prod = ProductEntity(
            id = "p_yogurt", name = "Greek Yogurt", sku = "YOG-1", barcode = "777001",
            category = "Dairy", price = 4.5, cost = 2.5, stock = 0.0, openingStock = 0.0,
            minStock = 2.0, unit = "Cup", isPerishable = true
        )
        repo.saveProduct(prod)
        repo.addStockToBatch(prod.id, 6.0, exp1, staffName = admin.name).getOrThrow()
        repo.addStockToBatch(prod.id, 4.0, exp2, staffName = admin.name).getOrThrow()
        val batch1 = db.dao().getBatchesForProductOnce(prod.id).first { BatchManager.isSameExpiryDate(it.expiryDateEpochMs, exp1) }

        val vm = SwiftPosViewModel(repo, driveSync = null, appContext = context)
        advanceUntilIdle()
        vm.loginWithStaffPin(cashier.id, "4321") {}
        advanceUntilIdle()

        // Policy check: STOCK_ADJUST requires approval for cashier, bypassed for admin
        assertTrue(
            ManagerApprovalPolicy.requiresApproval(
                ManagerApprovalAction.STOCK_ADJUST,
                cashier.staffRole,
                StoreSettingsEntity(requireApprovalStockAdjust = true)
            )
        )
        assertFalse(
            ManagerApprovalPolicy.requiresApproval(
                ManagerApprovalAction.STOCK_ADJUST,
                admin.staffRole,
                StoreSettingsEntity(requireApprovalStockAdjust = true)
            )
        )

        // Cashier edits batch1 quantity 6 -> 9 and moves expiry to exp2 (merges with batch2!)
        vm.editBatch(batch1.id, newQuantity = 9.0, newExpiryDateEpochMs = exp2, reason = "Recount & fix label")
        advanceUntilIdle()

        // Must be gated behind manager approval dialog
        val pending = vm.pendingManagerApproval.value
        assertNotNull(pending)
        assertEquals(ManagerApprovalAction.STOCK_ADJUST, pending!!.action)
        // Batch has NOT changed yet
        assertEquals(10.0, db.dao().getProductById(prod.id)!!.stock, 0.0001)

        // Admin approves
        vm.submitManagerApprovalPin("7890", preferredAdminId = admin.id) {}
        advanceUntilIdle()

        // Merged into single batch at exp2 with quantity 4 + 9 = 13!
        val updatedBatches = db.dao().getBatchesForProductOnce(prod.id)
        assertEquals(1, updatedBatches.size)
        assertEquals(13.0, updatedBatches[0].quantity, 0.0001)
        assertEquals(13.0, db.dao().getProductById(prod.id)!!.stock, 0.0001)

        // StockLogEntity recorded delta +3.0 with reason and staffName
        val editLog = db.dao().getAllStockLogsOnce()
            .firstOrNull { it.productId == prod.id && it.reason == "Recount & fix label" }
        assertNotNull(editLog)
        assertEquals(3.0, editLog!!.delta, 0.0001)
        assertEquals(cashier.name, editLog.staffName)

        // AuditLogEntity recorded STOCK_ADJUST with approverName
        val audit = db.dao().getAllAuditLogsOnce()
            .firstOrNull { it.actionType == AuditActionType.STOCK_ADJUST.name && it.entityId == prod.id }
        assertNotNull(audit)
        assertEquals(admin.name, audit!!.approverName)
    }

    @Test
    fun lastAddedQuantity_isRememberedPerProductAcrossViewModelInstances() = runTest(testDispatcher) {
        val (admin, _) = seedStaffAndSettings()
        val prod = ProductEntity(
            id = "p_water", name = "Mineral Water", sku = "WTR-1", barcode = "111222",
            category = "Drinks", price = 1.5, cost = 0.75, stock = 0.0, openingStock = 0.0,
            minStock = 5.0, unit = "Bottle", isPerishable = false
        )
        repo.saveProduct(prod)

        val vm1 = SwiftPosViewModel(repo, driveSync = null, appContext = context)
        advanceUntilIdle()
        vm1.loginWithStaffPin(admin.id, "7890") {}
        advanceUntilIdle()

        assertNull(vm1.getLastAddedQuantity(prod.id))
        vm1.addStockBatch(prod.id, quantity = 24.0, expiryDateEpochMs = null)
        advanceUntilIdle()
        assertEquals(24.0, vm1.getLastAddedQuantity(prod.id)!!, 0.0001)

        // New ViewModel instance using same appContext remembers 24.0 from SharedPreferences
        val vm2 = SwiftPosViewModel(repo, driveSync = null, appContext = context)
        advanceUntilIdle()
        assertEquals(24.0, vm2.getLastAddedQuantity(prod.id)!!, 0.0001)
    }

    @Test
    fun migration16To17_addsColumnsAndMarksExistingDatedProductsPerishable() {
        val dbName = "test_migration_16_17.db"
        context.deleteDatabase(dbName)

        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(16) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `products` (
                            `id` TEXT NOT NULL PRIMARY KEY,
                            `name` TEXT NOT NULL,
                            `sku` TEXT NOT NULL,
                            `barcode` TEXT NOT NULL,
                            `category` TEXT NOT NULL,
                            `price` REAL NOT NULL,
                            `cost` REAL NOT NULL,
                            `stock` REAL NOT NULL,
                            `minStock` REAL NOT NULL,
                            `unit` TEXT NOT NULL,
                            `expiryDateEpochMs` INTEGER,
                            `updatedAtMs` INTEGER NOT NULL,
                            `photoBase64` TEXT,
                            `openingStock` REAL NOT NULL DEFAULT 0.0
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `batches` (
                            `id` TEXT NOT NULL PRIMARY KEY,
                            `productId` TEXT NOT NULL,
                            `quantity` REAL NOT NULL,
                            `expiryDateEpochMs` INTEGER,
                            `costPerUnit` REAL NOT NULL DEFAULT 0.0,
                            `receivedAtMs` INTEGER NOT NULL,
                            `updatedAtMs` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `store_settings` (
                            `id` TEXT NOT NULL PRIMARY KEY,
                            `storeName` TEXT NOT NULL
                        )
                        """.trimIndent()
                    )
                    val exp = baseClockMs + 30L * PosCalculations.MILLIS_PER_DAY
                    db.execSQL("INSERT INTO products VALUES ('p_dated', 'Milk', 'M1', '', 'Dairy', 5.0, 3.0, 10.0, 2.0, 'PCs', $exp, $baseClockMs, NULL, 10.0)")
                    db.execSQL("INSERT INTO products VALUES ('p_batch_dated', 'Cheese', 'C1', '', 'Dairy', 9.0, 5.0, 4.0, 1.0, 'PCs', NULL, $baseClockMs, NULL, 4.0)")
                    db.execSQL("INSERT INTO batches VALUES ('b_cheese', 'p_batch_dated', 4.0, $exp, 5.0, $baseClockMs, $baseClockMs)")
                    db.execSQL("INSERT INTO products VALUES ('p_undated', 'Brush', 'B1', '', 'Home', 3.0, 1.0, 15.0, 2.0, 'PCs', NULL, $baseClockMs, NULL, 15.0)")
                    db.execSQL("INSERT INTO store_settings VALUES ('default', 'Test Shop')")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val sqliteDb = helper.writableDatabase
        try {
            SwiftPosDatabase.MIGRATION_16_17.migrate(sqliteDb)

            val perishableById = mutableMapOf<String, Int>()
            sqliteDb.query("SELECT id, isPerishable FROM products").use { c ->
                while (c.moveToNext()) {
                    perishableById[c.getString(0)] = c.getInt(1)
                }
            }
            assertEquals(1, perishableById["p_dated"])
            assertEquals(1, perishableById["p_batch_dated"])
            assertEquals(0, perishableById["p_undated"])

            sqliteDb.query("SELECT requireApprovalStockAdjust FROM store_settings WHERE id = 'default'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(0, c.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun driveSyncV15_roundTripsPerishableAndStockApproval_andRemainsCompatibleWithV14() {
        assertEquals(15, GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION)
        val exp = BatchManager.lastDayOfMonthEpochMs(2026, 12)
        val snap = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = baseClockMs,
            settingsUpdatedAtMs = baseClockMs,
            storeSettings = StoreSettingsEntity(requireApprovalStockAdjust = true),
            products = listOf(
                ProductEntity(
                    id = "p1", name = "Milk", sku = "M1", barcode = "", category = "Dairy",
                    price = 5.0, cost = 3.0, stock = 10.0, minStock = 2.0, unit = "PCs",
                    expiryDateEpochMs = exp, isPerishable = true, updatedAtMs = baseClockMs
                ),
                ProductEntity(
                    id = "p2", name = "Soap", sku = "S1", barcode = "", category = "Home",
                    price = 4.0, cost = 2.0, stock = 10.0, minStock = 2.0, unit = "PCs",
                    expiryDateEpochMs = null, isPerishable = false, updatedAtMs = baseClockMs
                )
            )
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(snap)
        assertTrue(json.contains("\"schemaVersion\":15"))
        assertTrue(json.contains("\"isPerishable\":true"))
        assertTrue(json.contains("\"requireApprovalStockAdjust\":true"))

        val parsed = GoogleDriveSyncRepository.parseSnapshot(json)!!
        assertEquals(15, parsed.schemaVersion)
        assertTrue(parsed.storeSettings!!.requireApprovalStockAdjust)
        assertTrue(parsed.products.first { it.id == "p1" }.isPerishable)
        assertFalse(parsed.products.first { it.id == "p2" }.isPerishable)

        // Legacy v14 JSON without isPerishable or requireApprovalStockAdjust
        val legacyV14 = """
            {
              "schemaVersion": 14,
              "updatedAtMs": $baseClockMs,
              "storeSettings": {
                "storeName": "V14 Shop",
                "currencyCode": "USD"
              },
              "products": [
                {
                  "id": "p_old_dated",
                  "name": "Old Milk",
                  "price": 5.0,
                  "cost": 2.0,
                  "stock": 6.0,
                  "expiryDateEpochMs": $exp,
                  "updatedAtMs": $baseClockMs
                },
                {
                  "id": "p_old_undated",
                  "name": "Old Towel",
                  "price": 10.0,
                  "cost": 5.0,
                  "stock": 4.0,
                  "updatedAtMs": $baseClockMs
                }
              ],
              "batches": []
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyV14)!!
        assertEquals(14, parsedLegacy.schemaVersion)
        assertFalse(parsedLegacy.storeSettings!!.requireApprovalStockAdjust)
        assertTrue(parsedLegacy.products.first { it.id == "p_old_dated" }.isPerishable)
        assertFalse(parsedLegacy.products.first { it.id == "p_old_undated" }.isPerishable)
    }

    @Test
    fun appStrings_allFiveLanguagesHaveLocalizedBatchAddStrings() {
        val en = Translations.forCode("en")
        for (code in listOf("en", "ar", "tl", "hi", "ur")) {
            val s = Translations.forCode(code)
            assertTrue("perishableLabel blank for $code", s.perishableLabel.isNotBlank())
            assertTrue("addStockTitle blank for $code", s.addStockTitle.isNotBlank())
            assertTrue("monthYearShortcutLabel blank for $code", s.monthYearShortcutLabel.isNotBlank())
            assertTrue("expiryWarningPastTitle blank for $code", s.expiryWarningPastTitle.isNotBlank())
            assertTrue("expiryWarningEarlierTitle blank for $code", s.expiryWarningEarlierTitle.isNotBlank())
            assertTrue("editBatchTitle blank for $code", s.editBatchTitle.isNotBlank())
            assertTrue("requireApprovalStockAdjust blank for $code", s.requireApprovalStockAdjust.isNotBlank())
            assertTrue("approvalActionLostWarning blank for $code", s.approvalActionLostWarning.isNotBlank())
            if (code != "en") {
                assertFalse("perishableLabel not localized for $code", s.perishableLabel == en.perishableLabel)
                assertFalse("monthYearShortcutLabel not localized for $code", s.monthYearShortcutLabel == en.monthYearShortcutLabel)
                assertFalse("requireApprovalStockAdjust not localized for $code", s.requireApprovalStockAdjust == en.requireApprovalStockAdjust)
            }
        }
    }
}
