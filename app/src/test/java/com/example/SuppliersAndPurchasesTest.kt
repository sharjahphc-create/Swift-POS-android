package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ProductEntity
import com.example.data.local.PurchaseEntity
import com.example.data.local.StaffEntity
import com.example.data.local.SupplierEntity
import com.example.data.local.SupplierPaymentEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.StaffRole
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.i18n.Translations
import com.example.util.LoginLockoutManager
import com.example.util.PinSecurity
import com.example.util.PurchaseEngine
import com.example.util.PurchaseLineItem
import com.example.util.SupplierLedgerEntryType
import com.example.viewmodel.LoginAttemptResult
import com.example.viewmodel.SwiftPosViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SuppliersAndPurchasesTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repo: PosRepository
    private val baseClockMs = 1_772_000_000_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        val directExecutor = Executor { runnable -> runnable.run() }
        db = Room.inMemoryDatabaseBuilder(context, SwiftPosDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(directExecutor)
            .setTransactionExecutor(directExecutor)
            .build()
        repo = PosRepository(db.dao())
        context.getSharedPreferences(LoginLockoutManager.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // 1. Weighted Average Cost Calculations
    // -------------------------------------------------------------------------

    @Test
    fun weightedAverageCost_computesCorrectlyAcrossEmptyExistingAndSequentialStock() {
        // When current stock is 0, new cost replaces old cost
        assertEquals(
            14.50,
            PurchaseEngine.calculateWeightedAverageCost(
                currentStock = 0.0,
                currentCost = 10.0,
                addedQty = 20.0,
                newUnitCost = 14.50
            ),
            0.0001
        )

        // 10 units @ 10.00 + 10 units @ 16.00 => 20 units @ 13.00
        assertEquals(
            13.00,
            PurchaseEngine.calculateWeightedAverageCost(
                currentStock = 10.0,
                currentCost = 10.0,
                addedQty = 10.0,
                newUnitCost = 16.0
            ),
            0.0001
        )

        // 20 units @ 13.00 + 5 units @ 18.00 => (260 + 90) / 25 = 14.00
        assertEquals(
            14.00,
            PurchaseEngine.calculateWeightedAverageCost(
                currentStock = 20.0,
                currentCost = 13.0,
                addedQty = 5.0,
                newUnitCost = 18.0
            ),
            0.0001
        )

        // Zero added quantity leaves current cost untouched
        assertEquals(
            9.75,
            PurchaseEngine.calculateWeightedAverageCost(
                currentStock = 12.0,
                currentCost = 9.75,
                addedQty = 0.0,
                newUnitCost = 50.0
            ),
            0.0001
        )
    }

    // -------------------------------------------------------------------------
    // 2. Receiving Stock Adds StockLogEntity, Batches & Weighted Avg Cost
    // -------------------------------------------------------------------------

    @Test
    fun recordPurchase_addsStockViaStockLog_updatesBatchesAndWeightedAverageCost() = runTest {
        val supplier = repo.saveSupplier(
            SupplierEntity(
                id = "sup_fresh",
                name = "Fresh Farms Distributors",
                phone = "555-0199",
                createdAtMs = baseClockMs,
                updatedAtMs = baseClockMs
            )
        ).getOrThrow()

        // Seed product with 10 units at cost 10.00
        val milk = ProductEntity(
            id = "prod_milk",
            name = "Whole Milk 1L",
            sku = "MLK-001",
            barcode = "8801234567890",
            category = "Dairy",
            price = 22.0,
            cost = 10.0,
            stock = 10.0,
            openingStock = 10.0,
            minStock = 5.0,
            unit = "PCs",
            updatedAtMs = baseClockMs
        )
        repo.saveProduct(milk)

        val expiry1 = baseClockMs + 30L * 86_400_000L
        val purchase1 = repo.recordPurchase(
            supplierId = supplier.id,
            invoiceNumber = "INV-2026-01",
            items = listOf(
                PurchaseLineItem(
                    productId = milk.id,
                    productName = milk.name,
                    unit = milk.unit,
                    quantity = 10.0,
                    unitCost = 16.0,
                    expiryDateEpochMs = expiry1
                )
            ),
            paidAmount = 60.0,
            dateEpochMs = baseClockMs + 1_000L,
            receivedBy = "Admin Alex",
            notes = "Morning delivery"
        ).getOrThrow()

        assertEquals(160.0, purchase1.totalAmount, 0.0001)
        assertEquals(60.0, purchase1.paidAmount, 0.0001)
        assertEquals(100.0, purchase1.initialUnpaidAmount, 0.0001)
        assertEquals(1, purchase1.parsedItems.size)
        assertEquals(expiry1, purchase1.parsedItems[0].expiryDateEpochMs)

        // Product stock is now 20.0 and weighted average cost = ((10*10) + (10*16)) / 20 = 13.00
        val updatedAfterP1 = db.dao().getProductById(milk.id)!!
        assertEquals(20.0, updatedAfterP1.stock, 0.0001)
        assertEquals(13.0, updatedAfterP1.cost, 0.0001)

        // StockLogEntity recorded a signed +10.0 delta
        val logsAfterP1 = db.dao().getAllStockLogsOnce().filter { it.productId == milk.id }
        assertTrue(logsAfterP1.any { kotlin.math.abs(it.delta - 10.0) < 0.0001 && it.reason.contains("INV-2026-01") })

        // BatchEntity created with expiry1 and quantity 10.0
        val batchesAfterP1 = db.dao().getBatchesForProductOnce(milk.id)
        assertTrue(batchesAfterP1.any { it.expiryDateEpochMs == expiry1 && kotlin.math.abs(it.quantity - 10.0) < 0.0001 })

        // Second purchase: 5 units @ 18.00 => stock 25.0, weighted avg cost = ((20*13)+(5*18))/25 = 14.00
        repo.recordPurchase(
            supplierId = supplier.id,
            invoiceNumber = "INV-2026-02",
            items = listOf(
                PurchaseLineItem(
                    productId = milk.id,
                    productName = milk.name,
                    unit = milk.unit,
                    quantity = 5.0,
                    unitCost = 18.0,
                    expiryDateEpochMs = expiry1 // merges into same expiry batch!
                )
            ),
            paidAmount = 90.0,
            dateEpochMs = baseClockMs + 5_000L,
            receivedBy = "Admin Alex"
        ).getOrThrow()

        val updatedAfterP2 = db.dao().getProductById(milk.id)!!
        assertEquals(25.0, updatedAfterP2.stock, 0.0001)
        assertEquals(14.0, updatedAfterP2.cost, 0.0001)

        val mergedBatch = db.dao().getBatchesForProductOnce(milk.id).first { it.expiryDateEpochMs == expiry1 }
        assertEquals(15.0, mergedBatch.quantity, 0.0001)
    }

    // -------------------------------------------------------------------------
    // 3. Supplier Payables Ledger & "Pay Supplier" Action
    // -------------------------------------------------------------------------

    @Test
    fun supplierPayables_tracksBalanceOwed_clampsOverpayment_andBuildsChronologicalLedger() = runTest {
        val supplier = repo.saveSupplier(
            SupplierEntity(
                id = "sup_roast",
                name = "Highland Coffee Roasters",
                phone = "555-0888",
                createdAtMs = baseClockMs,
                updatedAtMs = baseClockMs
            )
        ).getOrThrow()

        val beans = ProductEntity(
            id = "prod_beans",
            name = "Espresso Beans 1kg",
            sku = "COF-1KG",
            barcode = "770011223344",
            category = "Coffee",
            price = 80.0,
            cost = 40.0,
            stock = 0.0,
            openingStock = 0.0,
            minStock = 2.0,
            unit = "KG",
            updatedAtMs = baseClockMs
        )
        repo.saveProduct(beans)

        // Purchase 1: Total 200, Paid 50 -> Owed 150
        repo.recordPurchase(
            supplierId = supplier.id,
            invoiceNumber = "HC-101",
            items = listOf(PurchaseLineItem(beans.id, beans.name, "KG", 5.0, 40.0)),
            paidAmount = 50.0,
            dateEpochMs = baseClockMs + 1_000L,
            receivedBy = "Admin"
        ).getOrThrow()

        // Purchase 2: Total 100, Paid 0 -> Owed 250
        repo.recordPurchase(
            supplierId = supplier.id,
            invoiceNumber = "HC-102",
            items = listOf(PurchaseLineItem(beans.id, beans.name, "KG", 2.0, 50.0)),
            paidAmount = 0.0,
            dateEpochMs = baseClockMs + 2_000L,
            receivedBy = "Admin"
        ).getOrThrow()

        val summaryBeforePay = PurchaseEngine.buildSupplierPayableSummaries(
            suppliers = repo.getAllSuppliersOnce(),
            purchases = repo.getAllPurchasesOnce(),
            payments = repo.getAllSupplierPaymentsOnce()
        ).first { it.supplier.id == supplier.id }

        assertEquals(300.0, summaryBeforePay.totalPurchased, 0.0001)
        assertEquals(50.0, summaryBeforePay.totalPaid, 0.0001)
        assertEquals(250.0, summaryBeforePay.balanceOwed, 0.0001)
        assertEquals(2, summaryBeforePay.unpaidPurchasesCount)

        // Partial payment of 100 via BANK_TRANSFER -> Remaining 150
        val pay1 = repo.recordSupplierPayment(
            supplierId = supplier.id,
            amount = 100.0,
            paymentMethod = "BANK_TRANSFER",
            paidBy = "Admin",
            notes = "Wire #9901",
            nowMs = baseClockMs + 3_000L
        ).getOrThrow()
        assertEquals(100.0, pay1.amount, 0.0001)

        // Overpayment attempt of 500 is clamped to remaining 150
        val pay2 = repo.recordSupplierPayment(
            supplierId = supplier.id,
            amount = 500.0,
            paymentMethod = "CASH",
            paidBy = "Admin",
            notes = "Final settlement",
            nowMs = baseClockMs + 4_000L
        ).getOrThrow()
        assertEquals(150.0, pay2.amount, 0.0001)

        val summaryAfterPay = PurchaseEngine.buildSupplierPayableSummaries(
            suppliers = repo.getAllSuppliersOnce(),
            purchases = repo.getAllPurchasesOnce(),
            payments = repo.getAllSupplierPaymentsOnce()
        ).first { it.supplier.id == supplier.id }

        assertEquals(300.0, summaryAfterPay.totalPurchased, 0.0001)
        assertEquals(300.0, summaryAfterPay.totalPaid, 0.0001)
        assertEquals(0.0, summaryAfterPay.balanceOwed, 0.0001)
        assertEquals(0, summaryAfterPay.unpaidPurchasesCount)

        // Ledger entries are returned newest-first with accurate running balances
        val ledger = PurchaseEngine.buildSupplierLedgerEntries(
            supplierId = supplier.id,
            purchases = repo.getAllPurchasesOnce(),
            payments = repo.getAllSupplierPaymentsOnce()
        )
        assertEquals(4, ledger.size)
        assertEquals(SupplierLedgerEntryType.PAYMENT, ledger[0].type)
        assertEquals(0.0, ledger[0].runningBalance, 0.0001)
        assertEquals(150.0, ledger[1].runningBalance, 0.0001)
        assertEquals(250.0, ledger[2].runningBalance, 0.0001)
        assertEquals(150.0, ledger[3].runningBalance, 0.0001)
    }

    // -------------------------------------------------------------------------
    // 4. Room Migration 14 -> 15
    // -------------------------------------------------------------------------

    @Test
    fun migration14To15_createsSuppliersPurchasesAndSupplierPaymentsTables() {
        val dbName = "test_mig_14_15.db"
        context.deleteDatabase(dbName)
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS store_settings (id INTEGER NOT NULL PRIMARY KEY)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqlDb = helper.writableDatabase
        SwiftPosDatabase.MIGRATION_14_15.migrate(sqlDb)

        sqlDb.execSQL(
            """
            INSERT INTO suppliers (id, name, phone, email, address, notes, createdAtMs, updatedAtMs)
            VALUES ('sup_m1', 'Metro Wholesale', '555-1234', 'sales@metro.test', 'Dock 4', '', 1772000000000, 1772000000000)
            """.trimIndent()
        )
        sqlDb.execSQL(
            """
            INSERT INTO purchases (id, supplierId, supplierName, invoiceNumber, itemsJson, totalAmount, paidAmount, dateEpochMs, receivedBy, notes, createdAtMs)
            VALUES ('pur_m1', 'sup_m1', 'Metro Wholesale', 'INV-77', '[]', 420.0, 120.0, 1772000001000, 'Admin', '', 1772000001000)
            """.trimIndent()
        )
        sqlDb.execSQL(
            """
            INSERT INTO supplier_payments (id, supplierId, supplierName, purchaseId, amount, paymentMethod, timestampMs, paidBy, notes)
            VALUES ('spay_m1', 'sup_m1', 'Metro Wholesale', 'pur_m1', 100.0, 'CASH', 1772000002000, 'Admin', 'Installment 1')
            """.trimIndent()
        )

        sqlDb.query("SELECT id, name FROM suppliers WHERE id = 'sup_m1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Metro Wholesale", c.getString(1))
        }
        sqlDb.query("SELECT invoiceNumber, totalAmount, paidAmount FROM purchases WHERE id = 'pur_m1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("INV-77", c.getString(0))
            assertEquals(420.0, c.getDouble(1), 0.0001)
            assertEquals(120.0, c.getDouble(2), 0.0001)
        }
        sqlDb.query("SELECT amount, paymentMethod FROM supplier_payments WHERE id = 'spay_m1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(100.0, c.getDouble(0), 0.0001)
            assertEquals("CASH", c.getString(1))
        }

        sqlDb.close()
        context.deleteDatabase(dbName)
    }

    // -------------------------------------------------------------------------
    // 5. Google Drive Sync v13: Append-Only Merge by ID & v12 Backward Compatibility
    // -------------------------------------------------------------------------

    @Test
    fun driveSync_mergesSuppliersPurchasesAndPaymentsById_andStaysCompatibleWithV12() = runTest {
        val t0 = baseClockMs
        assertTrue(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION >= 13)

        val phoneASnap = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = t0 + 10_000L,
            suppliers = listOf(
                SupplierEntity("sup_1", "Alpha Supply", "555-0001", createdAtMs = t0, updatedAtMs = t0 + 1_000L),
                SupplierEntity("sup_a_only", "Local Bakery", "555-0002", createdAtMs = t0, updatedAtMs = t0 + 1_000L)
            ),
            purchases = listOf(
                PurchaseEntity(
                    id = "pur_a1",
                    supplierId = "sup_1",
                    supplierName = "Alpha Supply",
                    invoiceNumber = "INV-A1",
                    itemsJson = PurchaseLineItem.listToJsonString(listOf(PurchaseLineItem("p1", "Flour", "KG", 10.0, 5.0))),
                    totalAmount = 50.0,
                    paidAmount = 10.0,
                    dateEpochMs = t0 + 2_000L,
                    receivedBy = "Admin A",
                    createdAtMs = t0 + 2_000L
                )
            ),
            supplierPayments = listOf(
                SupplierPaymentEntity(
                    id = "spay_a1",
                    supplierId = "sup_1",
                    supplierName = "Alpha Supply",
                    amount = 20.0,
                    paymentMethod = "CASH",
                    timestampMs = t0 + 3_000L,
                    paidBy = "Admin A"
                )
            )
        )

        val phoneBSnap = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = t0 + 10_000L,
            suppliers = listOf(
                SupplierEntity("sup_1", "Alpha Supply LLC", "555-9999", createdAtMs = t0, updatedAtMs = t0 + 8_000L),
                SupplierEntity("sup_b_only", "Pacific Dairy", "555-0003", createdAtMs = t0, updatedAtMs = t0 + 4_000L)
            ),
            purchases = listOf(
                PurchaseEntity(
                    id = "pur_b1",
                    supplierId = "sup_1",
                    supplierName = "Alpha Supply LLC",
                    invoiceNumber = "INV-B1",
                    itemsJson = PurchaseLineItem.listToJsonString(listOf(PurchaseLineItem("p2", "Sugar", "KG", 10.0, 8.0))),
                    totalAmount = 80.0,
                    paidAmount = 0.0,
                    dateEpochMs = t0 + 4_000L,
                    receivedBy = "Admin B",
                    createdAtMs = t0 + 4_000L
                )
            ),
            supplierPayments = listOf(
                SupplierPaymentEntity(
                    id = "spay_b1",
                    supplierId = "sup_1",
                    supplierName = "Alpha Supply LLC",
                    amount = 30.0,
                    paymentMethod = "BANK_TRANSFER",
                    timestampMs = t0 + 5_000L,
                    paidBy = "Admin B"
                )
            )
        )

        val serializedB = GoogleDriveSyncRepository.serializeSnapshot(phoneBSnap)
        assertTrue(serializedB.contains("\"schemaVersion\":${GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION}"))
        assertTrue(serializedB.contains("\"suppliers\""))
        assertTrue(serializedB.contains("\"purchases\""))
        assertTrue(serializedB.contains("\"supplierPayments\""))

        val parsedB = GoogleDriveSyncRepository.parseSnapshot(serializedB)
        assertNotNull(parsedB)
        assertEquals(2, parsedB!!.suppliers.size)
        assertEquals(1, parsedB.purchases.size)
        assertEquals(1, parsedB.supplierPayments.size)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(phoneASnap, parsedB, nowMs = t0 + 12_000L)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, merged.schemaVersion)

        // All 3 suppliers present; sup_1 took newer edit from Phone B
        assertEquals(3, merged.suppliers.size)
        val mergedAlpha = merged.suppliers.first { it.id == "sup_1" }
        assertEquals("Alpha Supply LLC", mergedAlpha.name)
        assertEquals("555-9999", mergedAlpha.phone)

        // Both append-only purchases & both append-only supplier payments preserved
        assertEquals(2, merged.purchases.size)
        assertTrue(merged.purchases.any { it.id == "pur_a1" })
        assertTrue(merged.purchases.any { it.id == "pur_b1" })
        assertEquals(2, merged.supplierPayments.size)
        assertTrue(merged.supplierPayments.any { it.id == "spay_a1" })
        assertTrue(merged.supplierPayments.any { it.id == "spay_b1" })

        // Applying merged snapshot persists all rows to Room
        repo.applyMergedDriveSnapshot(merged, nowMs = t0 + 12_000L)
        assertEquals(3, repo.getAllSuppliersOnce().size)
        assertEquals(2, repo.getAllPurchasesOnce().size)
        assertEquals(2, repo.getAllSupplierPaymentsOnce().size)

        // Combined balance owed to Alpha Supply: (50 - 10) + (80 - 0) - (20 + 30) = 70.0
        val alphaPayable = PurchaseEngine.buildSupplierPayableSummaries(
            suppliers = repo.getAllSuppliersOnce(),
            purchases = repo.getAllPurchasesOnce(),
            payments = repo.getAllSupplierPaymentsOnce()
        ).first { it.supplier.id == "sup_1" }
        assertEquals(130.0, alphaPayable.totalPurchased, 0.0001)
        assertEquals(60.0, alphaPayable.totalPaid, 0.0001)
        assertEquals(70.0, alphaPayable.balanceOwed, 0.0001)

        // Backward compatibility: legacy v12 snapshot JSON without suppliers/purchases/supplierPayments parses cleanly
        val legacyV12Json = """
            {
              "schemaVersion": 12,
              "updatedAtMs": $t0,
              "products": [],
              "batches": [],
              "sales": [],
              "staff": [],
              "expenses": [],
              "deletedExpenseIds": {}
            }
        """.trimIndent()
        val parsedV12 = GoogleDriveSyncRepository.parseSnapshot(legacyV12Json)
        assertNotNull(parsedV12)
        assertEquals(12, parsedV12!!.schemaVersion)
        assertTrue(parsedV12.suppliers.isEmpty())
        assertTrue(parsedV12.purchases.isEmpty())
        assertTrue(parsedV12.supplierPayments.isEmpty())

        val mergedWithLegacy = GoogleDriveSyncRepository.mergeSnapshots(phoneASnap, parsedV12, nowMs = t0 + 15_000L)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, mergedWithLegacy.schemaVersion)
        assertEquals(2, mergedWithLegacy.suppliers.size)
        assertEquals(1, mergedWithLegacy.purchases.size)
        assertEquals(1, mergedWithLegacy.supplierPayments.size)
    }

    // -------------------------------------------------------------------------
    // 6. Admin-Only ViewModel Enforcement
    // -------------------------------------------------------------------------

    @Test
    fun viewModel_enforcesAdminOnlyForSuppliersPurchasesAndPayments() = runTest {
        val admin = StaffEntity(
            id = "staff_admin",
            name = "Admin Alex",
            role = StaffRole.ADMIN.name,
            pinHash = PinSecurity.hashPin("4829"),
            createdAtMs = baseClockMs,
            mustChangePin = false
        )
        val cashier = StaffEntity(
            id = "staff_cashier",
            name = "Cashier Sam",
            role = StaffRole.CASHIER.name,
            pinHash = PinSecurity.hashPin("7391"),
            createdAtMs = baseClockMs,
            mustChangePin = false
        )
        db.dao().upsertStaff(admin)
        db.dao().upsertStaff(cashier)

        val prod = ProductEntity(
            id = "prod_tea",
            name = "Green Tea Box",
            sku = "TEA-01",
            barcode = "555111222",
            category = "Beverages",
            price = 25.0,
            cost = 10.0,
            stock = 10.0,
            openingStock = 10.0,
            minStock = 2.0,
            unit = "BOX",
            updatedAtMs = baseClockMs
        )
        repo.saveProduct(prod)

        val vm = SwiftPosViewModel(
            repository = repo,
            driveSync = null,
            appContext = context,
            lockoutManager = LoginLockoutManager(context, clockMs = { baseClockMs })
        )
        advanceUntilIdle()

        // Log in as Cashier
        var cashierLogin: LoginAttemptResult? = null
        vm.loginWithStaffPin(cashier.id, "7391") { cashierLogin = it }
        advanceUntilIdle()
        assertTrue(cashierLogin is LoginAttemptResult.Success)

        var cashierSupResult: Result<SupplierEntity>? = null
        vm.saveSupplier(SupplierEntity("sup_blocked", "Blocked Supplier")) { cashierSupResult = it }
        advanceUntilIdle()
        assertNotNull(cashierSupResult)
        assertTrue(cashierSupResult!!.isFailure)
        assertTrue(cashierSupResult!!.exceptionOrNull() is IllegalAccessException)

        var cashierPurchaseResult: Result<PurchaseEntity>? = null
        vm.recordPurchase(
            supplierId = "sup_blocked",
            invoiceNumber = "INV-NO",
            items = listOf(PurchaseLineItem(prod.id, prod.name, "BOX", 2.0, 12.0)),
            paidAmount = 0.0,
            dateEpochMs = baseClockMs
        ) { cashierPurchaseResult = it }
        advanceUntilIdle()
        assertTrue(cashierPurchaseResult!!.isFailure)
        assertTrue(cashierPurchaseResult!!.exceptionOrNull() is IllegalAccessException)

        var cashierPayResult: Result<SupplierPaymentEntity>? = null
        vm.recordSupplierPayment("sup_blocked", 10.0, "CASH") { cashierPayResult = it }
        advanceUntilIdle()
        assertTrue(cashierPayResult!!.isFailure)
        assertTrue(cashierPayResult!!.exceptionOrNull() is IllegalAccessException)

        // Switch to Admin
        vm.lockRegister()
        var adminLogin: LoginAttemptResult? = null
        vm.loginWithStaffPin(admin.id, "4829") { adminLogin = it }
        advanceUntilIdle()
        assertTrue(adminLogin is LoginAttemptResult.Success)

        var adminSupResult: Result<SupplierEntity>? = null
        vm.saveSupplier(SupplierEntity("sup_ok", "Verified Wholesale")) { adminSupResult = it }
        advanceUntilIdle()
        assertTrue(adminSupResult!!.isSuccess)

        var adminPurchaseResult: Result<PurchaseEntity>? = null
        vm.recordPurchase(
            supplierId = "sup_ok",
            invoiceNumber = "INV-OK-1",
            items = listOf(PurchaseLineItem(prod.id, prod.name, "BOX", 10.0, 20.0)),
            paidAmount = 50.0,
            dateEpochMs = baseClockMs + 1_000L
        ) { adminPurchaseResult = it }
        advanceUntilIdle()
        assertTrue(adminPurchaseResult!!.isSuccess)
        // Product stock 10 + 10 = 20, weighted avg cost = ((10*10) + (10*20))/20 = 15.0
        val updatedProd = db.dao().getProductById(prod.id)!!
        assertEquals(20.0, updatedProd.stock, 0.0001)
        assertEquals(15.0, updatedProd.cost, 0.0001)

        var adminPayResult: Result<SupplierPaymentEntity>? = null
        vm.recordSupplierPayment("sup_ok", 150.0, "BANK_TRANSFER") { adminPayResult = it }
        advanceUntilIdle()
        assertTrue(adminPayResult!!.isSuccess)
        assertEquals(150.0, adminPayResult!!.getOrThrow().amount, 0.0001)
    }

    // -------------------------------------------------------------------------
    // 7. Localized Strings Across All 5 Languages
    // -------------------------------------------------------------------------

    @Test
    fun appStrings_containsLocalizedSupplierAndPurchaseLabelsForAllLanguages() {
        val en = Translations.forCode("en")
        listOf("en", "ar", "tl", "hi", "ur").forEach { code ->
            val s = Translations.forCode(code)
            assertTrue("receiveStockTitle blank for $code", s.receiveStockTitle.isNotBlank())
            assertTrue("suppliersPayablesTitle blank for $code", s.suppliersPayablesTitle.isNotBlank())
            assertTrue("addSupplier blank for $code", s.addSupplier.isNotBlank())
            assertTrue("paySupplierButton blank for $code", s.paySupplierButton.isNotBlank())
            assertTrue("balanceOwedLabel blank for $code", s.balanceOwedLabel.isNotBlank())
            assertTrue("totalOwedToSuppliers blank for $code", s.totalOwedToSuppliers.isNotBlank())
            assertTrue("weightedAvgCostLabel blank for $code", s.weightedAvgCostLabel.isNotBlank())
            assertTrue("savePurchaseButton blank for $code", s.savePurchaseButton.isNotBlank())
            assertTrue("supplierLedgerTitle blank for $code", s.supplierLedgerTitle.isNotBlank())
            assertTrue("settledBadge blank for $code", s.settledBadge.isNotBlank())
            if (code != "en") {
                assertFalse("Expected localized receiveStockTitle for $code", s.receiveStockTitle == en.receiveStockTitle)
                assertFalse("Expected localized paySupplierButton for $code", s.paySupplierButton == en.paySupplierButton)
            }
        }
    }
}
