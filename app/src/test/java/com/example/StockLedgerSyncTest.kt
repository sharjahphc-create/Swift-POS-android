package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.SaleLineItem
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.util.StockLedger
import kotlinx.coroutines.test.runTest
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StockLedgerSyncTest {

    private lateinit var context: Context
    private lateinit var dbA: SwiftPosDatabase
    private lateinit var dbB: SwiftPosDatabase
    private lateinit var repoA: PosRepository
    private lateinit var repoB: PosRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        dbA = Room.inMemoryDatabaseBuilder(context, SwiftPosDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        dbB = Room.inMemoryDatabaseBuilder(context, SwiftPosDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repoA = PosRepository(dbA.dao(), driveSync = null)
        repoB = PosRepository(dbB.dao(), driveSync = null)
    }

    @After
    fun tearDown() {
        dbA.close()
        dbB.close()
    }

    private fun makeSale(
        id: String,
        receipt: String,
        productId: String,
        productName: String,
        qty: Double,
        price: Double,
        cashier: String,
        timestampMs: Long
    ): SaleEntity {
        val total = qty * price
        return SaleEntity(
            id = id,
            receiptNumber = receipt,
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem(productId, productName, "Bottle", qty, price, 0.0))
            ),
            subtotal = total,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = total,
            paymentMethod = "CASH",
            cashPaid = total,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = cashier,
            status = "COMPLETED",
            timestampMs = timestampMs
        )
    }

    @Test
    fun twoDevicesSellingSameItemOffline_mergeToExactCorrectStock() = runTest {
        val baseTime = 1_760_000_000_000L
        val initialProduct = ProductEntity(
            id = "prod_milk",
            name = "Fresh Milk 1L",
            sku = "DRY-01",
            barcode = "6291001000028",
            category = "Dairy",
            price = 7.50,
            cost = 5.00,
            stock = 50.0,
            minStock = 5.0,
            unit = "Bottle",
            updatedAtMs = baseTime,
            openingStock = 50.0
        )

        // Both phones start in sync with openingStock = 50, stock = 50
        repoA.saveProduct(initialProduct)
        val initialSnap = repoA.buildLocalDriveSnapshot(nowMs = baseTime)
        repoB.applyMergedDriveSnapshot(initialSnap, nowMs = baseTime)

        assertEquals(50.0, dbA.dao().getProductById("prod_milk")!!.stock, 0.0001)
        assertEquals(50.0, dbB.dao().getProductById("prod_milk")!!.stock, 0.0001)

        // Both phones go OFFLINE and sell the same item
        // Phone A sells 3 bottles, then 2 bottles (total -5 -> local stock 45)
        repoA.saveSaleAndDeductStock(
            makeSale("sale_a1", "INV-A1", "prod_milk", "Fresh Milk 1L", 3.0, 7.50, "Cashier A", baseTime + 1_000L)
        )
        repoA.saveSaleAndDeductStock(
            makeSale("sale_a2", "INV-A2", "prod_milk", "Fresh Milk 1L", 2.0, 7.50, "Cashier A", baseTime + 3_000L)
        )

        // Phone B sells 4 bottles, then 6 bottles (total -10 -> local stock 40)
        repoB.saveSaleAndDeductStock(
            makeSale("sale_b1", "INV-B1", "prod_milk", "Fresh Milk 1L", 4.0, 7.50, "Cashier B", baseTime + 2_000L)
        )
        repoB.saveSaleAndDeductStock(
            makeSale("sale_b2", "INV-B2", "prod_milk", "Fresh Milk 1L", 6.0, 7.50, "Cashier B", baseTime + 4_000L)
        )

        assertEquals(45.0, dbA.dao().getProductById("prod_milk")!!.stock, 0.0001)
        assertEquals(40.0, dbB.dao().getProductById("prod_milk")!!.stock, 0.0001)

        // Sync via Drive snapshot JSON round-trip: Phone A merges Phone B's snapshot
        val snapA = repoA.buildLocalDriveSnapshot(nowMs = baseTime + 5_000L)
        val snapBJson = GoogleDriveSyncRepository.serializeSnapshot(
            repoB.buildLocalDriveSnapshot(nowMs = baseTime + 5_000L)
        )
        val parsedSnapB = GoogleDriveSyncRepository.parseSnapshot(snapBJson)
        assertNotNull(parsedSnapB)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(snapA, parsedSnapB!!, nowMs = baseTime + 6_000L)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, merged.schemaVersion)
        assertEquals(35.0, merged.products.first { it.id == "prod_milk" }.stock, 0.0001)
        assertEquals(50.0, merged.products.first { it.id == "prod_milk" }.openingStock, 0.0001)
        assertEquals(4, merged.stockLogs.count { it.productId == "prod_milk" })

        // Apply merged snapshot to BOTH phones and verify both recompute to 50 - 5 - 10 = 35
        repoA.applyMergedDriveSnapshot(merged, nowMs = baseTime + 6_000L)
        repoB.applyMergedDriveSnapshot(merged, nowMs = baseTime + 6_000L)

        assertEquals(35.0, dbA.dao().getProductById("prod_milk")!!.stock, 0.0001)
        assertEquals(35.0, dbB.dao().getProductById("prod_milk")!!.stock, 0.0001)
    }

    @Test
    fun priceAndNameEditsMergeSeparatelyFromStock_regardlessOfTimestampOrder() = runTest {
        val t0 = 1_760_000_000_000L
        val prod = ProductEntity(
            id = "prod_coffee",
            name = "Instant Coffee",
            sku = "COF-1",
            barcode = "111222333",
            category = "Beverages",
            price = 2.00,
            cost = 1.00,
            stock = 30.0,
            minStock = 5.0,
            unit = "Sachet",
            updatedAtMs = t0,
            openingStock = 30.0
        )

        // Seed both devices identically
        dbA.dao().upsertProduct(prod)
        dbB.dao().upsertProduct(prod)

        // Scenario 1: Phone A edits name & price at t1; Phone B sells 7 units LATER at t2 > t1
        val editedA = dbA.dao().getProductById("prod_coffee")!!.copy(
            name = "Premium Coffee 3-in-1",
            price = 3.25
        )
        repoA.saveProduct(editedA, staffName = "Admin")
        val updatedTsAfterEdit = dbA.dao().getProductById("prod_coffee")!!.updatedAtMs
        assertTrue(updatedTsAfterEdit >= t0)

        // Phone B sells 7 units AFTER Phone A's edit; sale must NOT bump product.updatedAtMs
        repoB.saveSaleAndDeductStock(
            makeSale("sale_cof_b", "INV-C1", "prod_coffee", "Instant Coffee", 7.0, 2.00, "Cashier B", updatedTsAfterEdit + 60_000L)
        )
        assertEquals(
            "Stock-only sale must not overwrite metadata updatedAtMs",
            t0,
            dbB.dao().getProductById("prod_coffee")!!.updatedAtMs
        )

        val merged1 = GoogleDriveSyncRepository.mergeSnapshots(
            local = repoA.buildLocalDriveSnapshot(nowMs = updatedTsAfterEdit + 70_000L),
            remote = repoB.buildLocalDriveSnapshot(nowMs = updatedTsAfterEdit + 70_000L),
            nowMs = updatedTsAfterEdit + 70_000L
        )
        val mergedProd1 = merged1.products.first { it.id == "prod_coffee" }
        assertEquals("Premium Coffee 3-in-1", mergedProd1.name)
        assertEquals(3.25, mergedProd1.price, 0.0001)
        assertEquals(23.0, mergedProd1.stock, 0.0001)

        // Scenario 2: Reverse — Phone B already sold 7 (t1), Phone A edits price later (t2 > t1)
        // Phone A's newer metadata edit must NOT erase Phone B's offline sale!
        val snapB = repoB.buildLocalDriveSnapshot(nowMs = updatedTsAfterEdit + 80_000L)
        val snapA = repoA.buildLocalDriveSnapshot(nowMs = updatedTsAfterEdit + 80_000L)
        val merged2 = GoogleDriveSyncRepository.mergeSnapshots(
            local = snapB,
            remote = snapA,
            nowMs = updatedTsAfterEdit + 80_000L
        )
        val mergedProd2 = merged2.products.first { it.id == "prod_coffee" }
        assertEquals("Premium Coffee 3-in-1", mergedProd2.name)
        assertEquals(3.25, mergedProd2.price, 0.0001)
        assertEquals(23.0, mergedProd2.stock, 0.0001)
    }

    @Test
    fun allStockMutationsAppendSignedDeltasAndRecomputeFromOpeningStock() = runTest {
        val product = ProductEntity(
            id = "prod_rice",
            name = "Jasmine Rice",
            sku = "RIC-1",
            barcode = "444555666",
            category = "Grocery",
            price = 25.0,
            cost = 18.0,
            stock = 20.0,
            minStock = 4.0,
            unit = "Bag"
        )
        repoA.saveProduct(product)
        assertEquals(20.0, dbA.dao().getProductById("prod_rice")!!.openingStock, 0.0001)
        assertEquals(20.0, dbA.dao().getProductById("prod_rice")!!.stock, 0.0001)

        // 1. Sale (-5) -> 15
        val sale = makeSale("sale_r1", "INV-R1", "prod_rice", "Jasmine Rice", 5.0, 25.0, "Cashier", 1_760_000_001_000L)
        repoA.saveSaleAndDeductStock(sale)
        assertEquals(15.0, dbA.dao().getProductById("prod_rice")!!.stock, 0.0001)

        // 2. Partial refund (+2) -> 17
        repoA.processRefund("sale_r1", mapOf("prod_rice" to 2.0), 50.0, "Admin")
        assertEquals(17.0, dbA.dao().getProductById("prod_rice")!!.stock, 0.0001)

        // 3. Manual restock adjustment (+10) -> 27
        repoA.adjustStock("prod_rice", 10.0, "Supplier delivery", "Admin")
        assertEquals(27.0, dbA.dao().getProductById("prod_rice")!!.stock, 0.0001)

        // 4. Direct edit dialog stock correction (27 -> 24, delta -3) -> 24
        val current = dbA.dao().getProductById("prod_rice")!!
        repoA.saveProduct(current.copy(stock = 24.0), staffName = "Admin")

        val finalProd = dbA.dao().getProductById("prod_rice")!!
        val allLogs = dbA.dao().getAllStockLogsOnce().filter { it.productId == "prod_rice" }
        assertEquals(4, allLogs.size)
        assertEquals(20.0, finalProd.openingStock, 0.0001)
        assertEquals(24.0, finalProd.stock, 0.0001)
        assertEquals(24.0, finalProd.openingStock + allLogs.sumOf { it.delta }, 0.0001)

        // Append-only guarantee: re-inserting an existing log ID with altered delta is ignored
        val existingLog = allLogs.first()
        dbA.dao().insertStockLog(existingLog.copy(delta = -999.0))
        assertEquals(existingLog.delta, dbA.dao().getStockLogById(existingLog.id)!!.delta, 0.0001)
    }

    @Test
    fun no500LogLimit_and90DayLogsCollapseIntoOneArchivedBalancePerProduct() = runTest {
        val nowMs = 1_760_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L

        // 1. Verify > 500 recent stock logs (650 logs) are NEVER truncated by DAO, JSON serialization, or merge
        val pMany = ProductEntity(
            id = "prod_many",
            name = "Bottled Water",
            sku = "WAT-1",
            barcode = "10001",
            category = "Beverages",
            price = 1.5,
            cost = 0.75,
            stock = 1000.0,
            minStock = 20.0,
            unit = "Bottle",
            updatedAtMs = nowMs - 30 * dayMs,
            openingStock = 1000.0
        )
        dbA.dao().upsertProduct(pMany)
        val recent650Logs = (1..650).map { i ->
            StockLogEntity(
                id = "log_recent_$i",
                productId = "prod_many",
                productName = "Bottled Water",
                delta = -1.0,
                newStock = 1000.0 - i,
                reason = "Sale #$i",
                staffName = "Cashier",
                timestampMs = nowMs - (i % 30 + 1) * dayMs
            )
        }
        dbA.dao().insertStockLogs(recent650Logs)
        repoA.recomputeProductStock("prod_many")
        assertEquals(650, dbA.dao().getAllStockLogsOnce().size)
        assertEquals(350.0, dbA.dao().getProductById("prod_many")!!.stock, 0.0001)

        val serialized = GoogleDriveSyncRepository.serializeSnapshot(repoA.buildLocalDriveSnapshot(nowMs = nowMs))
        val parsed = GoogleDriveSyncRepository.parseSnapshot(serialized)!!
        assertEquals(650, parsed.stockLogs.size)
        val mergedMany = GoogleDriveSyncRepository.mergeSnapshots(parsed, DriveSnapshot(schemaVersion = 10), nowMs = nowMs)
        assertEquals(650, mergedMany.stockLogs.size)
        assertEquals(350.0, mergedMany.products.first { it.id == "prod_many" }.stock, 0.0001)

        // 2. Verify logs strictly older than 90 days collapse into ONE archived balance per product
        val p1 = ProductEntity(
            id = "prod_old_1",
            name = "Sugar 1kg",
            sku = "SUG-1",
            barcode = "20001",
            category = "Grocery",
            price = 4.0,
            cost = 2.5,
            stock = 100.0,
            minStock = 10.0,
            unit = "Pack",
            updatedAtMs = nowMs - 150 * dayMs,
            openingStock = 100.0
        )
        val p2 = ProductEntity(
            id = "prod_old_2",
            name = "Flour 1kg",
            sku = "FLR-1",
            barcode = "20002",
            category = "Grocery",
            price = 5.0,
            cost = 3.0,
            stock = 50.0,
            minStock = 5.0,
            unit = "Pack",
            updatedAtMs = nowMs - 150 * dayMs,
            openingStock = 50.0
        )

        val oldAndRecentLogs = listOf(
            // prod_old_1: 3 logs older than 90d (sum = -13.0) + 1 recent log (-4.0) -> total -17.0 -> stock 83.0
            StockLogEntity("log_o1", "prod_old_1", "Sugar 1kg", -10.0, 90.0, "Old sale 1", "A", nowMs - 120 * dayMs),
            StockLogEntity("log_o2", "prod_old_1", "Sugar 1kg", +5.0, 95.0, "Old restock", "A", nowMs - 105 * dayMs),
            StockLogEntity("log_o3", "prod_old_1", "Sugar 1kg", -8.0, 87.0, "Old sale 2", "A", nowMs - 95 * dayMs),
            StockLogEntity("log_r1", "prod_old_1", "Sugar 1kg", -4.0, 83.0, "Recent sale", "A", nowMs - 10 * dayMs),
            // prod_old_2: 2 logs older than 90d (sum = -6.0) + 1 recent log (-2.0) -> total -8.0 -> stock 42.0
            StockLogEntity("log_p2_o1", "prod_old_2", "Flour 1kg", -4.0, 46.0, "Old sale", "A", nowMs - 110 * dayMs),
            StockLogEntity("log_p2_o2", "prod_old_2", "Flour 1kg", -2.0, 44.0, "Old sale", "A", nowMs - 92 * dayMs),
            StockLogEntity("log_p2_r1", "prod_old_2", "Flour 1kg", -2.0, 42.0, "Recent sale", "A", nowMs - 5 * dayMs)
        )

        val phoneASnap = DriveSnapshot(
            schemaVersion = 10,
            products = listOf(p1, p2),
            stockLogs = oldAndRecentLogs
        )
        // Compact via merge on Phone A
        val compactedA = GoogleDriveSyncRepository.mergeSnapshots(phoneASnap, DriveSnapshot(schemaVersion = 10), nowMs = nowMs)

        val p1Logs = compactedA.stockLogs.filter { it.productId == "prod_old_1" }
        val p2Logs = compactedA.stockLogs.filter { it.productId == "prod_old_2" }
        assertEquals("Expected 1 archived log + 1 recent log for prod_old_1", 2, p1Logs.size)
        assertEquals("Expected 1 archived log + 1 recent log for prod_old_2", 2, p2Logs.size)

        val p1Archive = p1Logs.first { StockLedger.isArchivedLog(it) }
        assertEquals(StockLedger.archivedLogId("prod_old_1"), p1Archive.id)
        assertEquals(-13.0, p1Archive.delta, 0.0001)
        assertEquals(83.0, compactedA.products.first { it.id == "prod_old_1" }.stock, 0.0001)

        val p2Archive = p2Logs.first { StockLedger.isArchivedLog(it) }
        assertEquals(-6.0, p2Archive.delta, 0.0001)
        assertEquals(42.0, compactedA.products.first { it.id == "prod_old_2" }.stock, 0.0001)

        // Phone B still had the uncollapsed old logs PLUS a new recent offline sale (-3.0 on prod_old_1)
        val phoneBSnap = DriveSnapshot(
            schemaVersion = 10,
            products = listOf(p1, p2),
            stockLogs = oldAndRecentLogs + StockLogEntity(
                "log_b_new", "prod_old_1", "Sugar 1kg", -3.0, 80.0, "Phone B sale", "B", nowMs - 1 * dayMs
            )
        )

        // Merging compacted Phone A with uncompacted Phone B MUST NOT double-count the old logs!
        val mergedAfterArchive = GoogleDriveSyncRepository.mergeSnapshots(compactedA, phoneBSnap, nowMs = nowMs)
        assertEquals(80.0, mergedAfterArchive.products.first { it.id == "prod_old_1" }.stock, 0.0001)
        assertEquals(42.0, mergedAfterArchive.products.first { it.id == "prod_old_2" }.stock, 0.0001)
        assertEquals(1, mergedAfterArchive.stockLogs.count { it.productId == "prod_old_1" && StockLedger.isArchivedLog(it) })

        // Applying merged snapshot to Phone B (which still has old rows in Room) cleans up old rows & matches 80.0
        dbB.dao().upsertProducts(listOf(p1, p2))
        dbB.dao().insertStockLogs(phoneBSnap.stockLogs)
        repoB.applyMergedDriveSnapshot(mergedAfterArchive, nowMs = nowMs)
        assertEquals(80.0, dbB.dao().getProductById("prod_old_1")!!.stock, 0.0001)
        assertEquals(3, dbB.dao().getAllStockLogsOnce().count { it.productId == "prod_old_1" })
    }

    @Test
    fun roomMigration10to11_backfillsOpeningStockFromStockMinusLogDeltas() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(10) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `products` (
                                `id` TEXT NOT NULL,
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
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `stock_logs` (
                                `id` TEXT NOT NULL,
                                `productId` TEXT NOT NULL,
                                `productName` TEXT NOT NULL,
                                `delta` REAL NOT NULL,
                                `newStock` REAL NOT NULL,
                                `reason` TEXT NOT NULL,
                                `staffName` TEXT NOT NULL,
                                `timestampMs` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        // Product p1: current stock = 40, historical logs sum = -8 -> openingStock must become 48
                        db.execSQL("INSERT INTO `products` VALUES ('p1', 'Milk', 'M1', '111', 'Dairy', 6.0, 4.0, 40.0, 5.0, 'Bottle', NULL, 1000, NULL)")
                        db.execSQL("INSERT INTO `stock_logs` VALUES ('l1', 'p1', 'Milk', -5.0, 43.0, 'Sale 1', 'A', 1100)")
                        db.execSQL("INSERT INTO `stock_logs` VALUES ('l2', 'p1', 'Milk', -3.0, 40.0, 'Sale 2', 'A', 1200)")
                        // Product p2: current stock = 12, no logs -> openingStock must become 12
                        db.execSQL("INSERT INTO `products` VALUES ('p2', 'Bread', 'B1', '222', 'Bakery', 5.0, 3.0, 12.0, 2.0, 'Pack', NULL, 1000, NULL)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        val supportDb = helper.writableDatabase
        try {
            SwiftPosDatabase.MIGRATION_10_11.migrate(supportDb)

            supportDb.query("SELECT id, stock, openingStock FROM products ORDER BY id ASC").use { c ->
                assertTrue(c.moveToNext())
                assertEquals("p1", c.getString(0))
                assertEquals(40.0, c.getDouble(1), 0.0001)
                assertEquals(48.0, c.getDouble(2), 0.0001)

                assertTrue(c.moveToNext())
                assertEquals("p2", c.getString(0))
                assertEquals(12.0, c.getDouble(1), 0.0001)
                assertEquals(12.0, c.getDouble(2), 0.0001)
            }

            // Confirm stock_logs.productId index was created
            var hasIndex = false
            supportDb.query("PRAGMA index_list(`stock_logs`)").use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == "index_stock_logs_productId") {
                        hasIndex = true
                    }
                }
            }
            assertTrue("Expected index_stock_logs_productId to exist after migration", hasIndex)
        } finally {
            supportDb.close()
            helper.close()
        }
    }

    @Test
    fun schemaVersion10_remainsCompatibleWithVersion9Snapshots() {
        val now = 1_760_000_000_000L

        // Legacy v9 JSON snapshot: no openingStock field on products
        val v9Json = """
            {
              "schemaVersion": 9,
              "updatedAtMs": $now,
              "products": [
                {
                  "id": "p_tea",
                  "name": "Green Tea",
                  "sku": "TEA-1",
                  "barcode": "999001",
                  "category": "Beverages",
                  "price": 8.0,
                  "cost": 4.0,
                  "stock": 17.0,
                  "minStock": 3.0,
                  "unit": "Pack",
                  "updatedAtMs": ${now - 10_000L}
                },
                {
                  "id": "p_only_v9",
                  "name": "Honey Jar",
                  "sku": "HNY-1",
                  "barcode": "999002",
                  "category": "Grocery",
                  "price": 15.0,
                  "cost": 9.0,
                  "stock": 9.0,
                  "minStock": 2.0,
                  "unit": "Jar",
                  "updatedAtMs": ${now - 10_000L}
                }
              ],
              "stockLogs": [
                {
                  "id": "log_v9_sale",
                  "productId": "p_tea",
                  "productName": "Green Tea",
                  "delta": -3.0,
                  "newStock": 17.0,
                  "reason": "Sale INV-V9",
                  "staffName": "Cashier V9",
                  "timestampMs": ${now - 5_000L}
                }
              ],
              "sales": [],
              "staff": []
            }
        """.trimIndent()

        val parsedV9 = GoogleDriveSyncRepository.parseSnapshot(v9Json)
        assertNotNull(parsedV9)
        assertEquals(9, parsedV9!!.schemaVersion)

        // Derived openingStock for p_tea = 17.0 - (-3.0) = 20.0; for p_only_v9 = 9.0 - 0.0 = 9.0
        val v9Tea = parsedV9.products.first { it.id == "p_tea" }
        assertEquals(20.0, v9Tea.openingStock, 0.0001)
        assertEquals(9.0, parsedV9.products.first { it.id == "p_only_v9" }.openingStock, 0.0001)

        // Local v10 device started with openingStock = 20.0 and sold 4 offline
        val localV10 = DriveSnapshot(
            schemaVersion = 10,
            updatedAtMs = now,
            products = listOf(
                ProductEntity(
                    id = "p_tea",
                    name = "Green Tea",
                    sku = "TEA-1",
                    barcode = "999001",
                    category = "Beverages",
                    price = 8.0,
                    cost = 4.0,
                    stock = 16.0,
                    minStock = 3.0,
                    unit = "Pack",
                    updatedAtMs = now - 10_000L,
                    openingStock = 20.0
                )
            ),
            stockLogs = listOf(
                StockLogEntity(
                    id = "log_v10_sale",
                    productId = "p_tea",
                    productName = "Green Tea",
                    delta = -4.0,
                    newStock = 16.0,
                    reason = "Sale INV-V10",
                    staffName = "Cashier V10",
                    timestampMs = now - 2_000L
                )
            )
        )

        val merged = GoogleDriveSyncRepository.mergeSnapshots(localV10, parsedV9, nowMs = now)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, merged.schemaVersion)
        // 20.0 - 3.0 (v9 device) - 4.0 (v10 device) = 13.0!
        assertEquals(13.0, merged.products.first { it.id == "p_tea" }.stock, 0.0001)
        assertEquals(20.0, merged.products.first { it.id == "p_tea" }.openingStock, 0.0001)
        // Product only present in v9 snapshot retains exact stock 9.0
        assertEquals(9.0, merged.products.first { it.id == "p_only_v9" }.stock, 0.0001)

        // Serialized snapshot emits CURRENT_SCHEMA_VERSION and openingStock
        val serializedJson = GoogleDriveSyncRepository.serializeSnapshot(merged)
        assertTrue(serializedJson.contains("\"schemaVersion\":${GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION}"))
        assertTrue(serializedJson.contains("\"openingStock\":20"))
        assertFalse(serializedJson.isBlank())
    }
}
