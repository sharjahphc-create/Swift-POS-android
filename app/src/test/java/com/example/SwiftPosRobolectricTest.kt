package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AuditLogEntity
import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.HeldOrderEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.SaleLineItem
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.util.EscPosPrinter
import com.example.util.ExportHelper
import com.example.util.PinSecurity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SwiftPosRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repository: PosRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SwiftPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PosRepository(db.dao(), driveSync = null)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun defaultsSeedAdmin1234AndCashier0000_withoutForbiddenDisplayName() = runTest {
        repository.initializeDefaults()
        val admin = repository.authenticateStaff("staff_admin", "1234")
        val cashier = repository.authenticateStaff("staff_cashier", "0000")
        assertNotNull(admin)
        assertNotNull(cashier)
        assertEquals("Admin", admin?.name)
        assertEquals("ADMIN", admin?.role)
        assertTrue(PinSecurity.isHashedPin(admin!!.pinHash))
        assertTrue(admin.mustChangePin)
        assertEquals("Cashier", cashier?.name)
        assertEquals("CASHIER", cashier?.role)
        assertTrue(PinSecurity.isHashedPin(cashier!!.pinHash))
        assertTrue(cashier.mustChangePin)
    }

    @Test
    fun updateStaffPin_enforcesConfirmationAndDefaultPinCheck() = runTest {
        repository.initializeDefaults()
        val defaultResult = repository.updateStaffPin("staff_admin", "0000", "0000")
        assertTrue(defaultResult.isFailure)

        val mismatchResult = repository.updateStaffPin("staff_admin", "5678", "5679")
        assertTrue(mismatchResult.isFailure)

        val okResult = repository.updateStaffPin("staff_admin", "5678", "5678")
        assertTrue(okResult.isSuccess)
        val updated = repository.authenticateStaff("staff_admin", "5678")
        assertEquals("Admin", updated?.name)
        assertEquals(false, updated?.mustChangePin)
        assertNull(repository.authenticateStaff("staff_admin", "1234"))
    }

    @Test
    fun creditSale_markPaid_andPartialRefund_restoresInventoryStock() = runTest {
        repository.initializeDefaults()
        val product = ProductEntity(
            id = "prod_test_1",
            name = "Cooking Oil",
            sku = "OIL-1",
            barcode = "1234567890",
            category = "Grocery",
            price = 20.0,
            cost = 14.0,
            stock = 10.0,
            minStock = 2.0,
            unit = "Liter"
        )
        repository.saveProduct(product)

        val sale = SaleEntity(
            id = "sale_credit_1",
            receiptNumber = "INV-CR-01",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("prod_test_1", "Cooking Oil", "Liter", 3.0, 20.0, 0.0))
            ),
            subtotal = 60.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 60.0,
            paymentMethod = "CREDIT",
            cashPaid = 0.0,
            cardPaid = 0.0,
            creditAmount = 60.0,
            creditStatus = "UNPAID",
            customerName = "Maria Santos",
            customerPhone = "+639171234567",
            cashierName = "Admin",
            status = "COMPLETED"
        )
        repository.saveSaleAndDeductStock(sale)

        val afterSaleProd = db.dao().getProductById("prod_test_1")
        assertEquals(7.0, afterSaleProd!!.stock, 0.001)

        val paidRes = repository.markCreditPaid("sale_credit_1", paidViaCard = false)
        assertTrue(paidRes.isSuccess)
        assertEquals("PAID", db.dao().getSaleById("sale_credit_1")!!.creditStatus)

        val refundRes = repository.processRefund(
            saleId = "sale_credit_1",
            refundQuantities = mapOf("prod_test_1" to 1.0),
            refundAmount = 20.0,
            staffName = "Admin"
        )
        assertTrue(refundRes.isSuccess)
        assertEquals(8.0, db.dao().getProductById("prod_test_1")!!.stock, 0.001)
        assertEquals("PARTIAL_REFUND", db.dao().getSaleById("sale_credit_1")!!.status)
        assertTrue(repository.stockLogs.first().any { it.reason.contains("Refund INV-CR-01") })
    }

    @Test
    fun registerAndPurchaseEvents_enqueueDriveSyncAndBuildCompleteSnapshot() = runTest {
        repository.initializeDefaults()

        // 1. Register staff
        val addedStaff = repository.addStaff("Elena", "CASHIER", "2468")
        assertTrue(addedStaff.isSuccess)

        // 2. Register product
        val prod = ProductEntity(
            id = "prod_drive_1",
            name = "Green Tea",
            sku = "TEA-1",
            barcode = "6291999111",
            category = "Beverages",
            price = 8.0,
            cost = 4.0,
            stock = 15.0,
            minStock = 3.0,
            unit = "Pack"
        )
        repository.saveProduct(prod)

        // 3. Complete purchase
        val sale = SaleEntity(
            id = "sale_drive_1",
            receiptNumber = "INV-DRV-01",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("prod_drive_1", "Green Tea", "Pack", 2.0, 8.0, 0.0))
            ),
            subtotal = 16.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 5.0,
            vatAmount = 0.80,
            total = 16.80,
            paymentMethod = "CASH",
            cashPaid = 16.80,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = "Elena",
            status = "COMPLETED"
        )
        repository.saveSaleAndDeductStock(sale)

        // 4. Hold an order
        repository.saveHeldOrder(
            HeldOrderEntity(
                id = "hold_drive_1",
                label = "Table 3",
                itemsJson = "[]",
                orderDiscountType = "NONE",
                orderDiscountValue = 0.0
            )
        )

        val queue = db.dao().getSyncQueueOnce()
        assertTrue(queue.any { it.collectionName == "staff" && it.documentId == addedStaff.getOrThrow().id })
        assertTrue(queue.any { it.collectionName == "products" && it.documentId == "prod_drive_1" })
        assertTrue(queue.any { it.collectionName == "sales" && it.documentId == "sale_drive_1" })
        assertTrue(queue.any { it.collectionName == "held_orders" && it.documentId == "hold_drive_1" })

        val snapshot = repository.buildLocalDriveSnapshot()
        assertTrue(snapshot.staff.any { it.name == "Elena" })
        assertTrue(snapshot.products.any { it.id == "prod_drive_1" && it.stock == 13.0 })
        assertTrue(snapshot.sales.any { it.id == "sale_drive_1" })
        assertTrue(snapshot.heldOrders.any { it.id == "hold_drive_1" })
    }

    @Test
    fun googleDriveSnapshot_roundTripSerializationAndConflictSafeMerge() {
        val now = 1_750_000_000_000L
        val local = DriveSnapshot(
            updatedAtMs = now,
            settingsUpdatedAtMs = now - 10_000L,
            storeSettings = StoreSettingsEntity(
                storeName = "Local Name",
                currencyCode = "AED",
                bluetoothPrinterName = "Thermal-58",
                bluetoothPrinterAddress = "AA:BB:CC:DD:EE:FF"
            ),
            staff = listOf(
                StaffEntity(
                    id = "staff_admin",
                    name = "Admin",
                    role = "ADMIN",
                    pinHash = PinSecurity.hashPin("1234"),
                    mustChangePin = true,
                    createdAtMs = now - 5_000L
                )
            ),
            products = listOf(
                ProductEntity("p1", "Milk", "M1", "111", "Dairy", 6.0, 4.0, 8.0, 2.0, "Bottle", updatedAtMs = now),
                ProductEntity("p_deleted", "Old Item", "O1", "222", "Snacks", 3.0, 1.0, 5.0, 1.0, "Pack", updatedAtMs = now - 50_000L)
            ),
            sales = listOf(
                SaleEntity(
                    id = "s1",
                    receiptNumber = "INV-1",
                    itemsJson = SaleLineItem.listToJsonString(listOf(SaleLineItem("p1", "Milk", "Bottle", 1.0, 6.0, 0.0))),
                    subtotal = 6.0,
                    itemDiscountsTotal = 0.0,
                    orderDiscountType = "NONE",
                    orderDiscountValue = 0.0,
                    orderDiscountAmount = 0.0,
                    vatRate = 0.0,
                    vatAmount = 0.0,
                    total = 6.0,
                    paymentMethod = "CREDIT",
                    cashPaid = 6.0,
                    cardPaid = 0.0,
                    creditAmount = 6.0,
                    creditStatus = "PAID",
                    cashierName = "Admin",
                    status = "COMPLETED",
                    timestampMs = now - 1_000L
                )
            )
        )

        val remote = DriveSnapshot(
            updatedAtMs = now + 5_000L,
            settingsUpdatedAtMs = now + 5_000L,
            storeSettings = StoreSettingsEntity(
                storeName = "Owner Updated Mart",
                currencyCode = "PHP",
                bluetoothPrinterName = null,
                bluetoothPrinterAddress = null
            ),
            staff = listOf(
                StaffEntity(
                    id = "staff_admin",
                    name = "Admin",
                    role = "ADMIN",
                    pinHash = PinSecurity.hashPin("1234"),
                    mustChangePin = true,
                    createdAtMs = now - 5_000L
                ),
                StaffEntity(
                    id = "staff_2",
                    name = "Remote Cashier",
                    role = "CASHIER",
                    pinHash = PinSecurity.hashPin("5555"),
                    mustChangePin = false,
                    createdAtMs = now
                )
            ),
            products = listOf(
                ProductEntity("p1", "Milk Old", "M1", "111", "Dairy", 5.5, 4.0, 10.0, 2.0, "Bottle", updatedAtMs = now - 20_000L)
            ),
            sales = listOf(
                SaleEntity(
                    id = "s1",
                    receiptNumber = "INV-1",
                    itemsJson = SaleLineItem.listToJsonString(listOf(SaleLineItem("p1", "Milk", "Bottle", 1.0, 6.0, 0.0))),
                    subtotal = 6.0,
                    itemDiscountsTotal = 0.0,
                    orderDiscountType = "NONE",
                    orderDiscountValue = 0.0,
                    orderDiscountAmount = 0.0,
                    vatRate = 0.0,
                    vatAmount = 0.0,
                    total = 6.0,
                    paymentMethod = "CREDIT",
                    cashPaid = 0.0,
                    cardPaid = 0.0,
                    creditAmount = 6.0,
                    creditStatus = "UNPAID",
                    cashierName = "Admin",
                    status = "COMPLETED",
                    timestampMs = now - 1_000L
                )
            ),
            deletedProductIds = mapOf("p_deleted" to now)
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(remote)
        val parsedRemote = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsedRemote)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(local, parsedRemote!!, nowMs = now + 10_000L)

        // Newer local product wins over stale remote product
        assertEquals(6.0, merged.products.first { it.id == "p1" }.price, 0.001)
        // Remote deletion tombstone removes old product
        assertNull(merged.products.firstOrNull { it.id == "p_deleted" })
        // Local PAID credit status wins over stale remote UNPAID status
        assertEquals("PAID", merged.sales.first { it.id == "s1" }.creditStatus)
        // Remote staff registered on another device merges cleanly
        assertTrue(merged.staff.any { it.name == "Remote Cashier" })
        // Newer remote store settings apply while preserving local Bluetooth printer hardware MAC
        assertEquals("Owner Updated Mart", merged.storeSettings?.storeName)
        assertEquals("PHP", merged.storeSettings?.currencyCode)
        assertEquals("AA:BB:CC:DD:EE:FF", merged.storeSettings?.bluetoothPrinterAddress)
    }

    @Test
    fun exportHelper_generatesValidOpenXmlXlsxWorkbook() {
        val file = ExportHelper.writeXlsxFile(
            context = context,
            fileName = "test_inventory.xlsx",
            sheetName = "Inventory",
            headers = listOf("Name", "Unit", "Price"),
            rows = listOf(listOf("Mineral Water", "Bottle", "1.50"))
        )
        assertTrue(file.exists() && file.length() > 100)
        ZipFile(file).use { zip ->
            assertNotNull(zip.getEntry("[Content_Types].xml"))
            assertNotNull(zip.getEntry("xl/workbook.xml"))
            assertNotNull(zip.getEntry("xl/worksheets/sheet1.xml"))
        }
    }

    @Test
    fun escPosBuilder_includesStoreNameUnitsAndTotalsFor58mmAnd80mm() {
        val sale = SaleEntity(
            id = "sale_test",
            receiptNumber = "INV-1001",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("p1", "Mineral Water", "Bottle", 2.0, 1.5, 0.0))
            ),
            subtotal = 3.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 5.0,
            vatAmount = 0.15,
            total = 3.15,
            paymentMethod = "CASH",
            cashPaid = 5.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = "Admin",
            status = "COMPLETED"
        )
        val bytes58 = EscPosPrinter.buildEscPosReceiptBytes(
            sale,
            StoreSettingsEntity(paperWidthMm = 58, storeName = "SwiftPOS Mart")
        )
        val text58 = String(bytes58, Charsets.UTF_8)
        assertTrue(text58.contains("SwiftPOS Mart"))
        assertTrue(text58.contains("INV-1001"))
        assertTrue(text58.contains("Bottle"))

        val bytes80 = EscPosPrinter.buildEscPosReceiptBytes(
            sale,
            StoreSettingsEntity(paperWidthMm = 80, storeName = "SwiftPOS Mart")
        )
        assertTrue(bytes80.size > bytes58.size)
    }

    @Test
    fun migration1To2_preservesExistingSalesAndAddsTotalCostColumn() {
        val dbName = "migration_1_to_2_test.db"
        context.deleteDatabase(dbName)
        val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        sqlite.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sales (
                id TEXT NOT NULL PRIMARY KEY,
                receiptNumber TEXT NOT NULL,
                itemsJson TEXT NOT NULL,
                subtotal REAL NOT NULL,
                itemDiscountsTotal REAL NOT NULL,
                orderDiscountType TEXT NOT NULL,
                orderDiscountValue REAL NOT NULL,
                orderDiscountAmount REAL NOT NULL,
                vatRate REAL NOT NULL,
                vatAmount REAL NOT NULL,
                total REAL NOT NULL,
                paymentMethod TEXT NOT NULL,
                cashPaid REAL NOT NULL,
                cardPaid REAL NOT NULL,
                creditAmount REAL NOT NULL,
                creditStatus TEXT NOT NULL,
                customerName TEXT,
                customerPhone TEXT,
                cashierName TEXT NOT NULL,
                status TEXT NOT NULL,
                refundedAmount REAL NOT NULL,
                timestampMs INTEGER NOT NULL,
                notes TEXT
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO sales VALUES (
                'legacy_sale_1', 'INV-OLD-1', '[]', 50.0, 0.0, 'NONE', 0.0, 0.0,
                5.0, 2.5, 52.5, 'CASH', 52.5, 0.0, 0.0, 'NONE', NULL, NULL,
                'Admin', 'COMPLETED', 0.0, 1700000000000, 'Legacy sale'
            )
            """.trimIndent()
        )
        // Execute MIGRATION_1_2 SQL directly via FrameworkSQLiteDatabase wrapper
        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(2) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            ).writableDatabase

        SwiftPosDatabase.MIGRATION_1_2.migrate(supportDb)

        supportDb.query("SELECT id, receiptNumber, total, totalCost FROM sales WHERE id = 'legacy_sale_1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("INV-OLD-1", c.getString(1))
            assertEquals(52.5, c.getDouble(2), 0.001)
            assertEquals(0.0, c.getDouble(3), 0.001)
        }
        supportDb.close()
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun googleDriveSnapshot_v1BackwardCompatAndV2CostSnapshotRoundTrip() {
        // Legacy v1 JSON without totalCost or line unitCost must parse with zero data loss
        val legacyV1Json = """
            {
              "schemaVersion": 1,
              "updatedAtMs": 1750000000000,
              "sales": [
                {
                  "id": "s_legacy",
                  "receiptNumber": "INV-V1",
                  "itemsJson": "[{\"productId\":\"p1\",\"name\":\"Milk\",\"unit\":\"Bottle\",\"quantity\":2,\"unitPrice\":7.5,\"discountAmount\":0,\"refundedQty\":0}]",
                  "subtotal": 15.0,
                  "itemDiscountsTotal": 0.0,
                  "orderDiscountType": "NONE",
                  "orderDiscountValue": 0.0,
                  "orderDiscountAmount": 0.0,
                  "vatRate": 0.0,
                  "vatAmount": 0.0,
                  "total": 15.0,
                  "paymentMethod": "CASH",
                  "cashPaid": 15.0,
                  "cardPaid": 0.0,
                  "creditAmount": 0.0,
                  "creditStatus": "NONE",
                  "cashierName": "Admin",
                  "status": "COMPLETED",
                  "refundedAmount": 0.0,
                  "timestampMs": 1750000000000
                }
              ]
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyV1Json)
        assertNotNull(parsedLegacy)
        assertEquals(1, parsedLegacy!!.sales.size)
        assertEquals(0.0, parsedLegacy.sales[0].totalCost, 0.001)
        assertNull(parsedLegacy.sales[0].parsedItems[0].unitCost)

        // New v2 snapshot preserves both line unitCost and sale totalCost
        val v2Sale = SaleEntity(
            id = "s_v2",
            receiptNumber = "INV-V2",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("p1", "Milk", "Bottle", 3.0, 8.0, 0.0, unitCost = 5.25))
            ),
            subtotal = 24.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 24.0,
            paymentMethod = "CASH",
            cashPaid = 24.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = "Admin",
            status = "COMPLETED",
            totalCost = 15.75
        )
        val v2Json = GoogleDriveSyncRepository.serializeSnapshot(DriveSnapshot(schemaVersion = 2, sales = listOf(v2Sale)))
        val parsedV2 = GoogleDriveSyncRepository.parseSnapshot(v2Json)
        assertNotNull(parsedV2)
        assertEquals(2, parsedV2!!.schemaVersion)
        assertEquals(15.75, parsedV2.sales[0].totalCost, 0.001)
        assertEquals(5.25, parsedV2.sales[0].parsedItems[0].unitCost!!, 0.001)
        assertEquals(0.0, parsedV2.sales[0].creditPaidAmount, 0.001)
        assertNull(parsedV2.sales[0].creditDueDateEpochMs)
        assertTrue(parsedV2.creditPayments.isEmpty())
        assertTrue(parsedV2.creditCustomers.isEmpty())
    }

    @Test
    fun migration2To3_preservesExistingSalesAndCreatesUtangTables() {
        val dbName = "migration_2_to_3_test.db"
        context.deleteDatabase(dbName)
        val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        sqlite.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sales (
                id TEXT NOT NULL PRIMARY KEY,
                receiptNumber TEXT NOT NULL,
                itemsJson TEXT NOT NULL,
                subtotal REAL NOT NULL,
                itemDiscountsTotal REAL NOT NULL,
                orderDiscountType TEXT NOT NULL,
                orderDiscountValue REAL NOT NULL,
                orderDiscountAmount REAL NOT NULL,
                vatRate REAL NOT NULL,
                vatAmount REAL NOT NULL,
                total REAL NOT NULL,
                paymentMethod TEXT NOT NULL,
                cashPaid REAL NOT NULL,
                cardPaid REAL NOT NULL,
                creditAmount REAL NOT NULL,
                creditStatus TEXT NOT NULL,
                customerName TEXT,
                customerPhone TEXT,
                cashierName TEXT NOT NULL,
                status TEXT NOT NULL,
                refundedAmount REAL NOT NULL,
                timestampMs INTEGER NOT NULL,
                notes TEXT,
                totalCost REAL NOT NULL DEFAULT 0.0
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            INSERT INTO sales VALUES (
                'v2_credit_sale', 'INV-V2-CR', '[]', 120.0, 0.0, 'NONE', 0.0, 0.0,
                0.0, 0.0, 120.0, 'CREDIT', 0.0, 0.0, 120.0, 'UNPAID', 'Rosa', '+639171111111',
                'Admin', 'COMPLETED', 0.0, 1750000000000, NULL, 80.0
            )
            """.trimIndent()
        )
        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(3) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            ).writableDatabase

        SwiftPosDatabase.MIGRATION_2_3.migrate(supportDb)

        supportDb.query("SELECT id, creditAmount, creditPaidAmount, creditDueDateEpochMs FROM sales WHERE id = 'v2_credit_sale'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(120.0, c.getDouble(1), 0.001)
            assertEquals(0.0, c.getDouble(2), 0.001)
            assertTrue(c.isNull(3))
        }
        // Verify new Utang 2.0 tables exist and accept inserts
        supportDb.execSQL(
            "INSERT INTO credit_customers VALUES ('ph:639171111111', 'Rosa', '+639171111111', 500.0, 1, 1750000005000)"
        )
        supportDb.execSQL(
            "INSERT INTO credit_payments VALUES ('cp1', 'v2_credit_sale', 'ph:639171111111', 'Rosa', '+639171111111', 40.0, 'CASH', 'Admin', 'Part 1', 1750000006000)"
        )
        supportDb.query("SELECT creditLimit, blockWhenExceeded FROM credit_customers WHERE customerKey = 'ph:639171111111'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(500.0, c.getDouble(0), 0.001)
            assertEquals(1, c.getInt(1))
        }
        supportDb.query("SELECT amount FROM credit_payments WHERE id = 'cp1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(40.0, c.getDouble(0), 0.001)
        }
        supportDb.close()
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun googleDriveSnapshot_v3UtangRoundTripAndConflictSafeMerge() {
        val now = 1_760_000_000_000L
        val due = now + 7 * 86_400_000L
        val localSale = SaleEntity(
            id = "s_utang",
            receiptNumber = "INV-U1",
            itemsJson = "[]",
            subtotal = 200.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 200.0,
            paymentMethod = "CREDIT",
            cashPaid = 80.0,
            cardPaid = 0.0,
            creditAmount = 200.0,
            creditStatus = "UNPAID",
            customerName = "Lito",
            customerPhone = "09171234567",
            cashierName = "Admin",
            status = "COMPLETED",
            creditDueDateEpochMs = null,
            creditPaidAmount = 80.0
        )
        val remoteSale = localSale.copy(
            cashPaid = 30.0,
            creditPaidAmount = 30.0,
            creditDueDateEpochMs = due
        )
        val local = DriveSnapshot(
            sales = listOf(localSale),
            creditPayments = listOf(
                CreditPaymentEntity("cp1", "s_utang", "ph:09171234567", "Lito", "09171234567", 30.0, "CASH", "Admin", null, now - 2000L),
                CreditPaymentEntity("cp2", "s_utang", "ph:09171234567", "Lito", "09171234567", 50.0, "CASH", "Admin", "2nd", now - 1000L)
            ),
            creditCustomers = listOf(
                CreditCustomerEntity("ph:09171234567", "Lito", "09171234567", 400.0, false, now - 5000L)
            )
        )
        val remote = DriveSnapshot(
            schemaVersion = 3,
            sales = listOf(remoteSale),
            creditPayments = listOf(
                CreditPaymentEntity("cp1", "s_utang", "ph:09171234567", "Lito", "09171234567", 30.0, "CASH", "Admin", null, now - 2000L)
            ),
            creditCustomers = listOf(
                CreditCustomerEntity("ph:09171234567", "Lito", "09171234567", 600.0, true, now)
            )
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(remote)
        val parsedRemote = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsedRemote)
        assertEquals(3, parsedRemote!!.schemaVersion)
        assertEquals(due, parsedRemote.sales[0].creditDueDateEpochMs)
        assertEquals(600.0, parsedRemote.creditCustomers[0].creditLimit!!, 0.001)
        assertTrue(parsedRemote.creditCustomers[0].blockWhenExceeded)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(local, parsedRemote, nowMs = now + 5000L)
        assertTrue(merged.schemaVersion >= 5)
        // Higher creditPaidAmount (80) wins AND preserves remote non-null dueDate
        assertEquals(80.0, merged.sales[0].creditPaidAmount, 0.001)
        assertEquals(due, merged.sales[0].creditDueDateEpochMs)
        // Payments union preserves both cp1 & cp2
        assertEquals(2, merged.creditPayments.size)
        // Newer remote customer limit wins
        assertEquals(600.0, merged.creditCustomers[0].creditLimit!!, 0.001)
        assertTrue(merged.creditCustomers[0].blockWhenExceeded)
    }

    @Test
    fun migration3To4_preservesExistingDataAndCreatesShiftAndAuditTables() {
        val dbName = "migration_3_to_4_test.db"
        context.deleteDatabase(dbName)
        val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        sqlite.execSQL(
            """
            CREATE TABLE IF NOT EXISTS products (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                sku TEXT NOT NULL,
                barcode TEXT NOT NULL,
                category TEXT NOT NULL,
                price REAL NOT NULL,
                cost REAL NOT NULL,
                stock REAL NOT NULL,
                minStock REAL NOT NULL,
                unit TEXT NOT NULL,
                expiryDateEpochMs INTEGER,
                updatedAtMs INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO products VALUES ('p_keep', 'Noodles', 'NDL-1', '999', 'Grocery', 15.0, 10.0, 25.0, 5.0, 'Pack', NULL, 1760000000000)"
        )
        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(4) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            ).writableDatabase

        SwiftPosDatabase.MIGRATION_3_4.migrate(supportDb)

        // Existing product data preserved
        supportDb.query("SELECT name, price FROM products WHERE id = 'p_keep'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Noodles", c.getString(0))
            assertEquals(15.0, c.getDouble(1), 0.001)
        }
        // New shifts and audit_logs tables exist and accept inserts
        supportDb.execSQL(
            "INSERT INTO shifts VALUES ('sh_1', 'Admin', 'Admin', 1760000000000, 1760003600000, 500.0, 700.0, 700.0, 0.0, 'CLOSED', 'OK')"
        )
        supportDb.execSQL(
            "INSERT INTO audit_logs VALUES ('aud_1', 'VOID', 'cart_1', 'Cart Voided', '1 item', -15.0, 'Cashier', 1760001000000)"
        )
        supportDb.query("SELECT status, variance FROM shifts WHERE id = 'sh_1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("CLOSED", c.getString(0))
            assertEquals(0.0, c.getDouble(1), 0.001)
        }
        supportDb.query("SELECT actionType, cashierName FROM audit_logs WHERE id = 'aud_1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("VOID", c.getString(0))
            assertEquals("Cashier", c.getString(1))
        }
        supportDb.close()
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun googleDriveSnapshot_v4ShiftsAndAuditRoundTripAndMerge() {
        val now = 1_765_000_000_000L
        val openLocal = ShiftEntity(
            id = "sh_sync_1",
            openedBy = "Cashier",
            openedAtMs = now - 5000L,
            openingCash = 300.0,
            status = "OPEN"
        )
        val closedRemote = openLocal.copy(
            closedBy = "Admin",
            closedAtMs = now,
            expectedCash = 450.0,
            countedCash = 455.0,
            variance = 5.0,
            status = "CLOSED"
        )
        val local = DriveSnapshot(
            schemaVersion = 4,
            shifts = listOf(openLocal),
            auditLogs = listOf(
                AuditLogEntity("aud_local", "VOID", "c1", "Cart Voided", "Milk", -6.0, "Cashier", now - 2000L)
            )
        )
        val remote = DriveSnapshot(
            schemaVersion = 4,
            shifts = listOf(closedRemote),
            auditLogs = listOf(
                AuditLogEntity("aud_remote", "PRICE_EDIT", "p1", "Price Edit", "5.00 -> 6.00", 1.0, "Admin", now - 1000L)
            )
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(remote)
        val parsedRemote = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsedRemote)
        assertEquals(4, parsedRemote!!.schemaVersion)
        assertEquals("CLOSED", parsedRemote.shifts[0].status)
        assertEquals(5.0, parsedRemote.shifts[0].variance!!, 0.001)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(local, parsedRemote, nowMs = now + 1000L)
        // CLOSED remote shift must beat stale local OPEN state
        assertEquals("CLOSED", merged.shifts.first { it.id == "sh_sync_1" }.status)
        assertEquals(455.0, merged.shifts.first { it.id == "sh_sync_1" }.countedCash!!, 0.001)
        // Both local and remote audit logs are preserved in newest-first order
        assertEquals(2, merged.auditLogs.size)
        assertEquals("aud_remote", merged.auditLogs[0].id)
        assertEquals("aud_local", merged.auditLogs[1].id)
    }

    @Test
    fun roomMigration4to5_addsExpiryMarkdownSettingsWithoutLosingExistingStoreSettings() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_4_5_test_${System.currentTimeMillis()}.db"
        context.deleteDatabase(dbName)

        val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        sqlite.execSQL(
            """
            CREATE TABLE store_settings (
                id TEXT NOT NULL PRIMARY KEY,
                storeName TEXT NOT NULL,
                storeAddress TEXT NOT NULL,
                storePhone TEXT NOT NULL,
                trnNumber TEXT NOT NULL,
                currencyCode TEXT NOT NULL,
                vatPercent REAL NOT NULL,
                languageCode TEXT NOT NULL,
                darkThemeMode TEXT NOT NULL,
                paperWidthMm INTEGER NOT NULL,
                bluetoothPrinterAddress TEXT,
                bluetoothPrinterName TEXT,
                smsTemplate TEXT NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO store_settings VALUES ('default', 'Nena Sari-Sari', 'Manila', '09171234567', 'TRN-1', 'PHP', 12.0, 'tl', 'LIGHT', 58, NULL, NULL, 'Hi {store}')"
        )
        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(5) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            ).writableDatabase

        SwiftPosDatabase.MIGRATION_4_5.migrate(supportDb)

        supportDb.query(
            "SELECT storeName, currencyCode, expiryMarkdownEnabled, expiryAutoCartDiscount, expiryMarkdownRulesJson FROM store_settings WHERE id = 'default'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Nena Sari-Sari", c.getString(0))
            assertEquals("PHP", c.getString(1))
            assertEquals(1, c.getInt(2))
            assertEquals(1, c.getInt(3))
            assertTrue(c.getString(4).contains("\"days\":14"))
        }
        supportDb.close()
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun googleDriveSnapshot_v5ExpiryMarkdownSyncAndV4BackwardCompatibility() {
        val customRulesJson = com.example.data.model.ExpiryMarkdownRule.toJsonString(
            listOf(
                com.example.data.model.ExpiryMarkdownRule(20, 15.0),
                com.example.data.model.ExpiryMarkdownRule(5, 50.0)
            )
        )
        val snapshot = DriveSnapshot(
            schemaVersion = 5,
            settingsUpdatedAtMs = 1_766_000_000_000L,
            storeSettings = StoreSettingsEntity(
                storeName = "Cafe Swift",
                expiryMarkdownEnabled = true,
                expiryMarkdownRulesJson = customRulesJson,
                expiryAutoCartDiscount = false
            )
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(snapshot)
        val parsed = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsed)
        assertEquals(5, parsed!!.schemaVersion)
        assertEquals(true, parsed.storeSettings!!.expiryMarkdownEnabled)
        assertEquals(false, parsed.storeSettings!!.expiryAutoCartDiscount)
        val parsedRules = com.example.data.model.ExpiryMarkdownRule.parseRulesJson(parsed.storeSettings!!.expiryMarkdownRulesJson)
        assertEquals(2, parsedRules.size)
        assertEquals(50.0, parsedRules[1].discountPercent, 0.01)

        // Legacy v4 JSON without expiry markdown fields loads with safe defaults
        val legacyV4 = """{"schemaVersion":4,"updatedAtMs":1760000000000,"storeSettings":{"storeName":"Old Shop","currencyCode":"USD"}}"""
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyV4)
        assertNotNull(parsedLegacy)
        assertEquals("Old Shop", parsedLegacy!!.storeSettings!!.storeName)
        assertEquals(true, parsedLegacy.storeSettings!!.expiryMarkdownEnabled)
        assertEquals(true, parsedLegacy.storeSettings!!.expiryAutoCartDiscount)
    }

    @Test
    fun roomMigration5to6_preservesExistingDataAndAddsQrColumns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_5_6_test_${System.currentTimeMillis()}.db"
        context.deleteDatabase(dbName)

        val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        sqlite.execSQL(
            """
            CREATE TABLE store_settings (
                id TEXT NOT NULL PRIMARY KEY,
                storeName TEXT NOT NULL,
                storeAddress TEXT NOT NULL,
                storePhone TEXT NOT NULL,
                trnNumber TEXT NOT NULL,
                currencyCode TEXT NOT NULL,
                vatPercent REAL NOT NULL,
                languageCode TEXT NOT NULL,
                darkThemeMode TEXT NOT NULL,
                paperWidthMm INTEGER NOT NULL,
                bluetoothPrinterAddress TEXT,
                bluetoothPrinterName TEXT,
                smsTemplate TEXT NOT NULL,
                expiryMarkdownEnabled INTEGER NOT NULL,
                expiryMarkdownRulesJson TEXT NOT NULL,
                expiryAutoCartDiscount INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            CREATE TABLE sales (
                id TEXT NOT NULL PRIMARY KEY,
                receiptNumber TEXT NOT NULL,
                itemsJson TEXT NOT NULL,
                subtotal REAL NOT NULL,
                itemDiscountsTotal REAL NOT NULL,
                orderDiscountType TEXT NOT NULL,
                orderDiscountValue REAL NOT NULL,
                orderDiscountAmount REAL NOT NULL,
                vatRate REAL NOT NULL,
                vatAmount REAL NOT NULL,
                total REAL NOT NULL,
                paymentMethod TEXT NOT NULL,
                cashPaid REAL NOT NULL,
                cardPaid REAL NOT NULL,
                creditAmount REAL NOT NULL,
                creditStatus TEXT NOT NULL,
                customerName TEXT,
                customerPhone TEXT,
                cashierName TEXT NOT NULL,
                status TEXT NOT NULL,
                refundedAmount REAL NOT NULL,
                timestampMs INTEGER NOT NULL,
                notes TEXT,
                totalCost REAL NOT NULL,
                creditDueDateEpochMs INTEGER,
                creditPaidAmount REAL NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO store_settings VALUES ('default', 'Tindahan Ko', 'Cebu', '09180000000', 'TRN-9', 'PHP', 0.0, 'tl', 'SYSTEM', 58, NULL, NULL, 'Hi', 1, '[]', 1)"
        )
        sqlite.execSQL(
            "INSERT INTO sales VALUES ('s_old', 'INV-OLD', '[]', 50.0, 0.0, 'NONE', 0.0, 0.0, 0.0, 0.0, 50.0, 'CASH', 50.0, 0.0, 0.0, 'NONE', NULL, NULL, 'Admin', 'COMPLETED', 0.0, 1765000000000, NULL, 30.0, NULL, 0.0)"
        )

        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(6) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            ).writableDatabase

        SwiftPosDatabase.MIGRATION_5_6.migrate(supportDb)

        supportDb.query("SELECT storeName, qrWalletsJson FROM store_settings WHERE id = 'default'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Tindahan Ko", c.getString(0))
            assertEquals("[]", c.getString(1))
        }
        supportDb.query("SELECT receiptNumber, qrPaid, qrWalletName FROM sales WHERE id = 's_old'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("INV-OLD", c.getString(0))
            assertEquals(0.0, c.getDouble(1), 0.001)
            assertTrue(c.isNull(2))
        }
        supportDb.close()
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun googleDriveSnapshot_v6QrWalletsAndQrSaleSyncAndV5BackwardCompatibility() {
        val walletsJson = com.example.data.model.QrWalletConfig.toJsonString(
            listOf(
                com.example.data.model.QrWalletConfig(
                    id = "qr_gcash",
                    name = "GCash",
                    accountNote = "0917-555-0100",
                    imageBase64 = "TEST_QR_BASE64",
                    updatedAtMs = 1_767_000_000_000L
                )
            )
        )
        val qrSale = SaleEntity(
            id = "sale_qr_1",
            receiptNumber = "INV-QR-1",
            itemsJson = "[]",
            subtotal = 180.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 180.0,
            paymentMethod = "QR_EWALLET",
            cashPaid = 0.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            customerName = null,
            customerPhone = null,
            cashierName = "Cashier",
            status = "COMPLETED",
            refundedAmount = 0.0,
            timestampMs = 1_767_000_005_000L,
            notes = null,
            qrPaid = 180.0,
            qrWalletName = "GCash"
        )
        val snapshot = DriveSnapshot(
            schemaVersion = 6,
            settingsUpdatedAtMs = 1_767_000_000_000L,
            storeSettings = StoreSettingsEntity(storeName = "QR Mart", qrWalletsJson = walletsJson),
            sales = listOf(qrSale)
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(snapshot)
        val parsed = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsed)
        assertEquals(6, parsed!!.schemaVersion)
        val parsedWallets = com.example.data.model.QrWalletConfig.parseListJson(parsed.storeSettings!!.qrWalletsJson)
        assertEquals(1, parsedWallets.size)
        assertEquals("GCash", parsedWallets[0].name)
        assertEquals(180.0, parsed.sales[0].qrPaid, 0.001)
        assertEquals("GCash", parsed.sales[0].qrWalletName)

        // Legacy v5 JSON without QR columns parses cleanly
        val legacyV5 = """
            {
              "schemaVersion": 5,
              "updatedAtMs": 1766000000000,
              "storeSettings": {"storeName": "V5 Shop", "currencyCode": "INR"},
              "sales": [{"id": "s_v5", "receiptNumber": "INV-V5", "itemsJson": "[]", "total": 99.0, "paymentMethod": "CASH", "cashPaid": 99.0}]
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyV5)
        assertNotNull(parsedLegacy)
        assertEquals("[]", parsedLegacy!!.storeSettings!!.qrWalletsJson)
        assertEquals(0.0, parsedLegacy.sales[0].qrPaid, 0.001)
        assertEquals(null, parsedLegacy.sales[0].qrWalletName)
    }

    @Test
    fun roomMigration6to7_preservesExistingProductsAndAddsPhotoColumn() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_6_7_test.db"
        context.deleteDatabase(dbName)
        val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        sqlite.execSQL(
            """
            CREATE TABLE products (
                id TEXT NOT NULL PRIMARY KEY,
                name TEXT NOT NULL,
                sku TEXT NOT NULL,
                barcode TEXT NOT NULL,
                category TEXT NOT NULL,
                price REAL NOT NULL,
                cost REAL NOT NULL,
                stock REAL NOT NULL,
                minStock REAL NOT NULL,
                unit TEXT NOT NULL,
                expiryDateEpochMs INTEGER,
                updatedAtMs INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO products VALUES ('prod_old', 'Instant Coffee', 'SKU-1', '4800123456789', 'Beverages', 15.0, 10.0, 50.0, 10.0, 'Sachet', NULL, 1766000000000)"
        )

        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(7) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            ).writableDatabase

        SwiftPosDatabase.MIGRATION_6_7.migrate(supportDb)

        supportDb.query("SELECT name, price, photoBase64 FROM products WHERE id = 'prod_old'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Instant Coffee", c.getString(0))
            assertEquals(15.0, c.getDouble(1), 0.001)
            assertTrue(c.isNull(2))
        }

        supportDb.execSQL("UPDATE products SET photoBase64 = 'COMPRESSED_JPEG_B64' WHERE id = 'prod_old'")
        supportDb.query("SELECT photoBase64 FROM products WHERE id = 'prod_old'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("COMPRESSED_JPEG_B64", c.getString(0))
        }

        supportDb.close()
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun googleDriveSnapshot_v7ProductPhotoSyncAndV6BackwardCompatibility() {
        val productWithPhoto = ProductEntity(
            id = "p_photo_1",
            name = "Mango Juice 330 ml",
            sku = "SKU-MJ",
            barcode = "4800999888777",
            category = "Beverages",
            price = 35.0,
            cost = 24.0,
            stock = 20.0,
            minStock = 5.0,
            unit = "Bottle",
            photoBase64 = "TEST_PRODUCT_PHOTO_BASE64",
            updatedAtMs = 1_768_000_000_000L
        )
        val snapshot = DriveSnapshot(
            schemaVersion = 7,
            settingsUpdatedAtMs = 1_768_000_000_000L,
            storeSettings = StoreSettingsEntity(storeName = "Photo Mart"),
            products = listOf(productWithPhoto)
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(snapshot)
        val parsed = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsed)
        assertEquals(7, parsed!!.schemaVersion)
        assertEquals(1, parsed.products.size)
        assertEquals("TEST_PRODUCT_PHOTO_BASE64", parsed.products[0].photoBase64)

        // Legacy v6 JSON without photoBase64 parses cleanly with photoBase64 == null
        val legacyV6 = """
            {
              "schemaVersion": 6,
              "updatedAtMs": 1767000000000,
              "storeSettings": {"storeName": "V6 Store", "currencyCode": "PHP"},
              "products": [
                {
                  "id": "p_v6",
                  "name": "Bottled Water",
                  "sku": "W1",
                  "barcode": "4800111222333",
                  "category": "Beverages",
                  "price": 20.0,
                  "cost": 12.0,
                  "stock": 40.0,
                  "minStock": 10.0,
                  "unit": "Bottle",
                  "updatedAtMs": 1767000000000
                }
              ]
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyV6)
        assertNotNull(parsedLegacy)
        assertEquals(1, parsedLegacy!!.products.size)
        assertEquals("Bottled Water", parsedLegacy.products[0].name)
        assertEquals(null, parsedLegacy.products[0].photoBase64)
    }

    @Test
    fun roomMigration7to8_preservesExistingSettingsAndAddsDailyDigestColumns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_7_8_test.db"
        context.deleteDatabase(dbName)
        val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        sqlite.execSQL(
            """
            CREATE TABLE store_settings (
                id TEXT NOT NULL PRIMARY KEY,
                storeName TEXT NOT NULL,
                storeAddress TEXT NOT NULL,
                storePhone TEXT NOT NULL,
                trnNumber TEXT NOT NULL,
                currencyCode TEXT NOT NULL,
                vatPercent REAL NOT NULL,
                languageCode TEXT NOT NULL,
                darkThemeMode TEXT NOT NULL,
                paperWidthMm INTEGER NOT NULL,
                bluetoothPrinterAddress TEXT,
                bluetoothPrinterName TEXT,
                smsTemplate TEXT NOT NULL,
                expiryMarkdownEnabled INTEGER NOT NULL,
                expiryMarkdownRulesJson TEXT NOT NULL,
                expiryAutoCartDiscount INTEGER NOT NULL,
                qrWalletsJson TEXT NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO store_settings VALUES ('default', 'Nena Grocery', 'Manila', '09171234567', 'TRN-8', 'PHP', 0.0, 'tl', 'SYSTEM', 58, NULL, NULL, 'Hi', 1, '[]', 1, '[]')"
        )

        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(8) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            ).writableDatabase

        SwiftPosDatabase.MIGRATION_7_8.migrate(supportDb)

        supportDb.query("SELECT storeName, dailyDigestEnabled, dailyDigestHour, dailyDigestMinute FROM store_settings WHERE id = 'default'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Nena Grocery", c.getString(0))
            assertEquals(0, c.getInt(1))
            assertEquals(20, c.getInt(2))
            assertEquals(0, c.getInt(3))
        }

        supportDb.execSQL("UPDATE store_settings SET dailyDigestEnabled = 1, dailyDigestHour = 21, dailyDigestMinute = 30 WHERE id = 'default'")
        supportDb.query("SELECT dailyDigestEnabled, dailyDigestHour, dailyDigestMinute FROM store_settings WHERE id = 'default'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
            assertEquals(21, c.getInt(1))
            assertEquals(30, c.getInt(2))
        }

        supportDb.close()
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun googleDriveSnapshot_v8DailyDigestSyncAndV7BackwardCompatibility() {
        val snapshot = DriveSnapshot(
            schemaVersion = 8,
            settingsUpdatedAtMs = 1_769_000_000_000L,
            storeSettings = StoreSettingsEntity(
                storeName = "Digest Mart",
                dailyDigestEnabled = true,
                dailyDigestHour = 21,
                dailyDigestMinute = 45
            )
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(snapshot)
        val parsed = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsed)
        assertEquals(8, parsed!!.schemaVersion)
        assertEquals(true, parsed.storeSettings!!.dailyDigestEnabled)
        assertEquals(21, parsed.storeSettings!!.dailyDigestHour)
        assertEquals(45, parsed.storeSettings!!.dailyDigestMinute)

        // Legacy v7 JSON without dailyDigest fields parses cleanly with defaults
        val legacyV7 = """
            {
              "schemaVersion": 7,
              "updatedAtMs": 1768000000000,
              "storeSettings": {"storeName": "V7 Store", "currencyCode": "AED"}
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyV7)
        assertNotNull(parsedLegacy)
        assertEquals(false, parsedLegacy!!.storeSettings!!.dailyDigestEnabled)
        assertEquals(20, parsedLegacy.storeSettings!!.dailyDigestHour)
        assertEquals(0, parsedLegacy.storeSettings!!.dailyDigestMinute)
    }

    @Test
    fun roomMigration8to9_preservesDataAndCreatesLoyaltyTableAndColumns() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_8_9_test.db"
        context.deleteDatabase(dbName)
        val sqlite = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        sqlite.execSQL(
            """
            CREATE TABLE store_settings (
                id TEXT NOT NULL PRIMARY KEY,
                storeName TEXT NOT NULL,
                storeAddress TEXT NOT NULL,
                storePhone TEXT NOT NULL,
                trnNumber TEXT NOT NULL,
                currencyCode TEXT NOT NULL,
                vatPercent REAL NOT NULL,
                languageCode TEXT NOT NULL,
                darkThemeMode TEXT NOT NULL,
                paperWidthMm INTEGER NOT NULL,
                bluetoothPrinterAddress TEXT,
                bluetoothPrinterName TEXT,
                smsTemplate TEXT NOT NULL,
                expiryMarkdownEnabled INTEGER NOT NULL,
                expiryMarkdownRulesJson TEXT NOT NULL,
                expiryAutoCartDiscount INTEGER NOT NULL,
                qrWalletsJson TEXT NOT NULL,
                dailyDigestEnabled INTEGER NOT NULL,
                dailyDigestHour INTEGER NOT NULL,
                dailyDigestMinute INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO store_settings VALUES ('default', 'Loyal Shop', 'Dubai', '0509998888', 'TRN-9', 'AED', 5.0, 'en', 'SYSTEM', 80, NULL, NULL, 'Hi', 1, '[]', 1, '[]', 1, 20, 30)"
        )
        sqlite.execSQL(
            """
            CREATE TABLE sales (
                id TEXT NOT NULL PRIMARY KEY,
                receiptNumber TEXT NOT NULL,
                itemsJson TEXT NOT NULL,
                subtotal REAL NOT NULL,
                itemDiscountsTotal REAL NOT NULL,
                orderDiscountType TEXT NOT NULL,
                orderDiscountValue REAL NOT NULL,
                orderDiscountAmount REAL NOT NULL,
                vatRate REAL NOT NULL,
                vatAmount REAL NOT NULL,
                total REAL NOT NULL,
                paymentMethod TEXT NOT NULL,
                cashPaid REAL NOT NULL,
                cardPaid REAL NOT NULL,
                creditAmount REAL NOT NULL,
                creditStatus TEXT NOT NULL,
                customerName TEXT,
                customerPhone TEXT,
                cashierName TEXT NOT NULL,
                status TEXT NOT NULL,
                refundedAmount REAL NOT NULL,
                timestampMs INTEGER NOT NULL,
                notes TEXT,
                creditPaidAmount REAL NOT NULL,
                creditDueDateEpochMs INTEGER,
                shiftId TEXT,
                qrPaid REAL NOT NULL,
                qrWalletName TEXT
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            "INSERT INTO sales VALUES ('s_old_8', 'INV-8', '[]', 100.0, 0.0, 'NONE', 0.0, 0.0, 5.0, 5.0, 105.0, 'CASH', 105.0, 0.0, 0.0, 'NONE', NULL, NULL, 'Admin', 'COMPLETED', 0.0, 1769000000000, NULL, 0.0, NULL, NULL, 0.0, NULL)"
        )

        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory()
            .create(
                androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbName)
                    .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(9) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {}
                        override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                    })
                    .build()
            ).writableDatabase

        SwiftPosDatabase.MIGRATION_8_9.migrate(supportDb)

        supportDb.query(
            "SELECT storeName, loyaltyEnabled, loyaltyMode, loyaltySpendPerUnit, loyaltyRewardThreshold, loyaltyRewardDiscount FROM store_settings WHERE id = 'default'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Loyal Shop", c.getString(0))
            assertEquals(0, c.getInt(1))
            assertEquals("POINTS", c.getString(2))
            assertEquals(10.0, c.getDouble(3), 0.001)
            assertEquals(10.0, c.getDouble(4), 0.001)
            assertEquals(5.0, c.getDouble(5), 0.001)
        }

        supportDb.query(
            "SELECT receiptNumber, loyaltyPhone, loyaltyEarned, loyaltyRedeemed, loyaltyDiscountAmount, loyaltyBalanceAfter FROM sales WHERE id = 's_old_8'"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("INV-8", c.getString(0))
            assertTrue(c.isNull(1))
            assertEquals(0.0, c.getDouble(2), 0.001)
            assertEquals(0.0, c.getDouble(3), 0.001)
            assertEquals(0.0, c.getDouble(4), 0.001)
            assertTrue(c.isNull(5))
        }

        supportDb.execSQL(
            "INSERT INTO loyalty_members VALUES ('971501234567', '+971 50 123 4567', 'Omar', 7.0, 17.0, 10.0, 4, 1770000000000)"
        )
        supportDb.query("SELECT customerName, pointsBalance, visitsCount FROM loyalty_members WHERE phoneKey = '971501234567'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Omar", c.getString(0))
            assertEquals(7.0, c.getDouble(1), 0.001)
            assertEquals(4, c.getInt(2))
        }

        supportDb.close()
        sqlite.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun googleDriveSnapshot_v9LoyaltySyncAndV8BackwardCompatibility() {
        val memberLocal = com.example.data.local.LoyaltyMemberEntity(
            phoneKey = "639171234567",
            displayPhone = "0917-123-4567",
            customerName = "Liza",
            pointsBalance = 6.0,
            lifetimeEarned = 6.0,
            lifetimeRedeemed = 0.0,
            visitsCount = 3,
            updatedAtMs = 1_770_000_000_000L
        )
        val memberRemoteNewer = memberLocal.copy(
            pointsBalance = 9.0,
            lifetimeEarned = 9.0,
            visitsCount = 4,
            updatedAtMs = 1_770_000_500_000L
        )
        val loyaltySale = SaleEntity(
            id = "sale_v9_1",
            receiptNumber = "INV-V9-1",
            itemsJson = "[]",
            subtotal = 150.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 120.0,
            paymentMethod = "CASH",
            cashPaid = 120.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            customerName = "Liza",
            customerPhone = "0917-123-4567",
            cashierName = "Cashier",
            status = "COMPLETED",
            refundedAmount = 0.0,
            timestampMs = 1_770_000_500_000L,
            notes = null,
            loyaltyPhone = "0917-123-4567",
            loyaltyEarned = 3.0,
            loyaltyRedeemed = 10.0,
            loyaltyDiscountAmount = 30.0,
            loyaltyBalanceAfter = 9.0
        )

        val localSnapshot = DriveSnapshot(
            schemaVersion = 9,
            settingsUpdatedAtMs = 1_770_000_000_000L,
            storeSettings = StoreSettingsEntity(
                storeName = "Loyalty Mart",
                loyaltyEnabled = true,
                loyaltyMode = "STAMPS",
                loyaltySpendPerUnit = 100.0,
                loyaltyRewardThreshold = 5.0,
                loyaltyRewardDiscount = 30.0
            ),
            sales = listOf(loyaltySale),
            loyaltyMembers = listOf(memberLocal)
        )
        val remoteSnapshot = DriveSnapshot(
            schemaVersion = 9,
            settingsUpdatedAtMs = 1_769_000_000_000L,
            storeSettings = StoreSettingsEntity(storeName = "Older"),
            loyaltyMembers = listOf(memberRemoteNewer)
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(localSnapshot)
        val parsed = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsed)
        assertEquals(9, parsed!!.schemaVersion)
        assertEquals(true, parsed.storeSettings!!.loyaltyEnabled)
        assertEquals("STAMPS", parsed.storeSettings!!.loyaltyMode)
        assertEquals(100.0, parsed.storeSettings!!.loyaltySpendPerUnit, 0.001)
        assertEquals(5.0, parsed.storeSettings!!.loyaltyRewardThreshold, 0.001)
        assertEquals(30.0, parsed.storeSettings!!.loyaltyRewardDiscount, 0.001)
        assertEquals(1, parsed.loyaltyMembers.size)
        assertEquals("639171234567", parsed.loyaltyMembers[0].phoneKey)
        assertEquals(30.0, parsed.sales[0].loyaltyDiscountAmount, 0.001)
        assertEquals(9.0, parsed.sales[0].loyaltyBalanceAfter!!, 0.001)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(localSnapshot, remoteSnapshot)
        assertEquals(1, merged.loyaltyMembers.size)
        assertEquals(9.0, merged.loyaltyMembers[0].pointsBalance, 0.001)
        assertEquals(4, merged.loyaltyMembers[0].visitsCount)

        // Legacy v8 JSON without loyalty fields parses cleanly with defaults
        val legacyV8 = """
            {
              "schemaVersion": 8,
              "updatedAtMs": 1769000000000,
              "storeSettings": {"storeName": "V8 Store", "currencyCode": "PHP", "dailyDigestEnabled": true},
              "sales": [{"id": "s_v8", "receiptNumber": "INV-V8", "itemsJson": "[]", "total": 50.0, "paymentMethod": "CASH", "cashPaid": 50.0}]
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyV8)
        assertNotNull(parsedLegacy)
        assertEquals(false, parsedLegacy!!.storeSettings!!.loyaltyEnabled)
        assertEquals("POINTS", parsedLegacy.storeSettings!!.loyaltyMode)
        assertEquals(0, parsedLegacy.loyaltyMembers.size)
        assertEquals(null, parsedLegacy.sales[0].loyaltyPhone)
        assertEquals(0.0, parsedLegacy.sales[0].loyaltyDiscountAmount, 0.001)
    }
}






