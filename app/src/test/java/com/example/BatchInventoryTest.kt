package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BatchEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.AuditActionType
import com.example.data.model.BatchAllocation
import com.example.data.model.DiscountType
import com.example.data.model.ExpiryMarkdownEngine
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.i18n.Translations
import com.example.util.BatchManager
import com.example.util.DailyOwnerDigestCalculator
import kotlinx.coroutines.test.runTest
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
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BatchInventoryTest {

    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repo: PosRepository

    private val dayMs = 86_400_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SwiftPosDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = PosRepository(db.dao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun dateAtLocalNoon(daysFromNow: Int): Long {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, daysFromNow)
        cal.set(Calendar.HOUR_OF_DAY, 12)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun testProduct(
        id: String,
        name: String,
        price: Double = 10.0,
        cost: Double = 5.0,
        stock: Double = 0.0,
        unit: String = "PCs",
        expiryDateEpochMs: Long? = null,
        updatedAtMs: Long = System.currentTimeMillis(),
        openingStock: Double = stock
    ): ProductEntity = ProductEntity(
        id = id,
        name = name,
        sku = "SKU-$id",
        barcode = "BC-$id",
        category = "General",
        price = price,
        cost = cost,
        stock = stock,
        minStock = 2.0,
        unit = unit,
        expiryDateEpochMs = expiryDateEpochMs,
        updatedAtMs = updatedAtMs,
        openingStock = openingStock
    )

    // -------------------------------------------------------------------------
    // 1. Stock Addition & Batch Merging Rules
    // -------------------------------------------------------------------------

    @Test
    fun addingStock_mergesSameExpiryDate_createsNewBatchForDifferentDate_andKeepsSingleNullBatch() = runTest {
        val expA = dateAtLocalNoon(15)
        val expASameDayLater = expA + 3_600_000L // +1 hour same calendar day
        val expB = dateAtLocalNoon(45)

        val yogurt = testProduct(
            id = "p_yogurt",
            name = "Greek Yogurt",
            price = 10.0,
            cost = 6.0,
            stock = 5.0,
            expiryDateEpochMs = expA,
            openingStock = 5.0
        )
        repo.saveProduct(yogurt)

        // Initial batch created with expA
        var batches = repo.getBatchesForProductOnce("p_yogurt")
        assertEquals(1, batches.size)
        assertEquals(5.0, batches[0].quantity, 0.0001)
        assertEquals(5.0, db.dao().getProductById("p_yogurt")!!.stock, 0.0001)

        // Add +4 units with the SAME calendar day expiry -> merges into existing batch
        repo.adjustStock("p_yogurt", 4.0, "Restock", "Owner", expiryDateEpochMs = expASameDayLater)
        batches = repo.getBatchesForProductOnce("p_yogurt")
        assertEquals(1, batches.size)
        assertEquals(9.0, batches[0].quantity, 0.0001)
        assertEquals(9.0, db.dao().getProductById("p_yogurt")!!.stock, 0.0001)

        // Add +6 units with a DIFFERENT expiry date -> creates a second batch
        repo.adjustStock("p_yogurt", 6.0, "Supplier Purchase", "Owner", expiryDateEpochMs = expB)
        batches = BatchManager.activeBatchesFefo(repo.getBatchesForProductOnce("p_yogurt"))
        assertEquals(2, batches.size)
        assertEquals(9.0, batches[0].quantity, 0.0001)
        assertEquals(6.0, batches[1].quantity, 0.0001)
        assertEquals(15.0, db.dao().getProductById("p_yogurt")!!.stock, 0.0001)

        // Product without expiry uses a single null-expiry batch
        val soap = testProduct(
            id = "p_soap",
            name = "Bar Soap",
            price = 5.0,
            cost = 2.0,
            stock = 10.0,
            expiryDateEpochMs = null,
            openingStock = 10.0
        )
        repo.saveProduct(soap)
        repo.adjustStock("p_soap", 8.0, "Restock", "Owner", expiryDateEpochMs = null)
        val soapBatches = repo.getBatchesForProductOnce("p_soap")
        assertEquals(1, soapBatches.size)
        assertNull(soapBatches[0].expiryDateEpochMs)
        assertEquals(18.0, soapBatches[0].quantity, 0.0001)
        assertEquals(18.0, db.dao().getProductById("p_soap")!!.stock, 0.0001)
    }

    // -------------------------------------------------------------------------
    // 2. FEFO Deduction Across Multiple Batches & Batch Allocations on Sale
    // -------------------------------------------------------------------------

    @Test
    fun saleDeductsFefoAcrossBatches_andSavesUsedBatchesInSaleLineItems() = runTest {
        val now = System.currentTimeMillis()
        val expSoon = now + 5 * dayMs
        val expMid = now + 20 * dayMs
        val expLater = now + 60 * dayMs

        val product = testProduct(
            id = "p_milk",
            name = "Fresh Milk 1L",
            price = 10.0,
            cost = 6.0,
            stock = 12.0,
            expiryDateEpochMs = expSoon,
            openingStock = 12.0
        )
        db.dao().upsertProduct(product)
        // Insert intentionally out of order to verify FEFO sorting (null last)
        db.dao().upsertBatches(
            listOf(
                BatchEntity("b_null", "p_milk", 3.0, null, 6.0, now - 4000, now),
                BatchEntity("b_later", "p_milk", 4.0, expLater, 6.5, now - 3000, now),
                BatchEntity("b_soon", "p_milk", 2.0, expSoon, 5.5, now - 2000, now),
                BatchEntity("b_mid", "p_milk", 3.0, expMid, 6.0, now - 1000, now)
            )
        )

        // Sell 6 units -> should take 2 from b_soon, 3 from b_mid, 1 from b_later (0 from b_null)
        val lineItem = SaleLineItem(
            productId = "p_milk",
            name = "Fresh Milk 1L",
            unit = "PCs",
            quantity = 6.0,
            unitPrice = 10.0,
            discountAmount = 0.0,
            unitCost = 6.0
        )
        val sale = SaleEntity(
            id = "sale_fefo_1",
            receiptNumber = "INV-FEFO-1",
            timestampMs = now,
            cashierName = "Cashier",
            itemsJson = SaleLineItem.listToJsonString(listOf(lineItem)),
            subtotal = 60.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = DiscountType.NONE.name,
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 5.0,
            vatAmount = 3.0,
            total = 63.0,
            paymentMethod = PaymentMethod.CASH.name,
            cashPaid = 63.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            status = "COMPLETED"
        )

        repo.saveSaleAndDeductStock(sale)

        // Verify remaining batch quantities: b_soon=0, b_mid=0, b_later=3, b_null=3
        val bSoon = db.dao().getBatchById("b_soon")!!
        val bMid = db.dao().getBatchById("b_mid")!!
        val bLater = db.dao().getBatchById("b_later")!!
        val bNull = db.dao().getBatchById("b_null")!!
        assertEquals(0.0, bSoon.quantity, 0.0001)
        assertEquals(0.0, bMid.quantity, 0.0001)
        assertEquals(3.0, bLater.quantity, 0.0001)
        assertEquals(3.0, bNull.quantity, 0.0001)

        // Product stock == sum of batches (6.0), earliest active expiry == expLater
        val updatedProduct = db.dao().getProductById("p_milk")!!
        assertEquals(6.0, updatedProduct.stock, 0.0001)
        assertEquals(expLater, updatedProduct.expiryDateEpochMs)

        // Verify persisted SaleEntity saved exact batch allocations inside itemsJson
        val persistedSale = db.dao().getSaleById("sale_fefo_1")!!
        val parsedLines = persistedSale.parsedItems
        assertEquals(1, parsedLines.size)
        val allocs = parsedLines[0].batchAllocations
        assertEquals(3, allocs.size)
        assertEquals("b_soon", allocs[0].batchId)
        assertEquals(2.0, allocs[0].quantity, 0.0001)
        assertEquals("b_mid", allocs[1].batchId)
        assertEquals(3.0, allocs[1].quantity, 0.0001)
        assertEquals("b_later", allocs[2].batchId)
        assertEquals(1.0, allocs[2].quantity, 0.0001)
    }

    // -------------------------------------------------------------------------
    // 3. Refund Restores Quantity to Exact Original Batches
    // -------------------------------------------------------------------------

    @Test
    fun partialAndFullRefund_restoresQuantitiesToExactOriginalBatches() = runTest {
        val now = System.currentTimeMillis()
        val exp1 = now + 4 * dayMs
        val exp2 = now + 30 * dayMs

        db.dao().upsertProduct(
            testProduct(
                id = "p_juice",
                name = "Orange Juice",
                price = 12.0,
                cost = 7.0,
                stock = 10.0,
                expiryDateEpochMs = exp1,
                openingStock = 10.0
            )
        )
        db.dao().upsertBatches(
            listOf(
                BatchEntity("b_j1", "p_juice", 3.0, exp1, 7.0, now - 2000, now),
                BatchEntity("b_j2", "p_juice", 7.0, exp2, 7.0, now - 1000, now)
            )
        )

        // Sell 5 units -> 3 from b_j1 (emptied), 2 from b_j2 (leaves 5)
        val lineItem = SaleLineItem(
            productId = "p_juice",
            name = "Orange Juice",
            unit = "PCs",
            quantity = 5.0,
            unitPrice = 12.0,
            discountAmount = 0.0,
            unitCost = 7.0
        )
        val sale = SaleEntity(
            id = "sale_ref_1",
            receiptNumber = "INV-REF-1",
            timestampMs = now,
            cashierName = "Cashier",
            itemsJson = SaleLineItem.listToJsonString(listOf(lineItem)),
            subtotal = 60.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = DiscountType.NONE.name,
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 5.0,
            vatAmount = 3.0,
            total = 63.0,
            paymentMethod = PaymentMethod.CASH.name,
            cashPaid = 63.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            status = "COMPLETED"
        )
        repo.saveSaleAndDeductStock(sale)
        assertEquals(0.0, db.dao().getBatchById("b_j1")!!.quantity, 0.0001)
        assertEquals(5.0, db.dao().getBatchById("b_j2")!!.quantity, 0.0001)

        // Partial refund of 2 units -> restores 2 to b_j1
        val persisted1 = db.dao().getSaleById("sale_ref_1")!!
        val refundMap1 = mapOf(PosCalculations.refundLineKey("p_juice", 0) to 2.0)
        val refundAmt1 = PosCalculations.calculateRefundAmount(persisted1.parsedItems, refundMap1, persisted1.vatRate)
        assertTrue(repo.processRefund(persisted1.id, refundMap1, refundAmt1, "Manager").isSuccess)
        assertEquals(2.0, db.dao().getBatchById("b_j1")!!.quantity, 0.0001)
        assertEquals(5.0, db.dao().getBatchById("b_j2")!!.quantity, 0.0001)
        assertEquals(7.0, db.dao().getProductById("p_juice")!!.stock, 0.0001)

        // Refund remaining 3 units -> restores remaining 1 to b_j1 and 2 to b_j2
        val persisted2 = db.dao().getSaleById("sale_ref_1")!!
        val refundMap2 = mapOf(PosCalculations.refundLineKey("p_juice", 0) to 3.0)
        val refundAmt2 = PosCalculations.calculateRefundAmount(persisted2.parsedItems, refundMap2, persisted2.vatRate)
        assertTrue(repo.processRefund(persisted2.id, refundMap2, refundAmt2, "Manager").isSuccess)
        assertEquals(3.0, db.dao().getBatchById("b_j1")!!.quantity, 0.0001)
        assertEquals(7.0, db.dao().getBatchById("b_j2")!!.quantity, 0.0001)
        assertEquals(10.0, db.dao().getProductById("p_juice")!!.stock, 0.0001)
        assertEquals(exp1, db.dao().getProductById("p_juice")!!.expiryDateEpochMs)
    }

    // -------------------------------------------------------------------------
    // 4. Expiry Markdown Per Batch & Cart Line Splitting
    // -------------------------------------------------------------------------

    @Test
    fun expiryMarkdownPerBatch_splitsCartLineWhenBatchesHaveDifferentMarkdowns() {
        val now = System.currentTimeMillis()
        val settings = StoreSettingsEntity(
            expiryMarkdownEnabled = true,
            expiryMarkdownRulesJson = """[{"days":3,"percent":50},{"days":7,"percent":25},{"days":14,"percent":10}]"""
        )
        val product = testProduct(
            id = "p_bread",
            name = "Sourdough Bread",
            price = 20.0,
            cost = 8.0,
            stock = 10.0,
            expiryDateEpochMs = now + 2 * dayMs,
            openingStock = 10.0
        )
        val batches = listOf(
            // 2 units expiring in 2 days -> 50% off (10.0 each)
            BatchEntity("b_urgent", "p_bread", 2.0, now + 2 * dayMs, 8.0, now - 3000, now),
            // 3 units expiring in 6 days -> 25% off (15.0 each)
            BatchEntity("b_soon", "p_bread", 3.0, now + 6 * dayMs, 8.0, now - 2000, now),
            // 5 units expiring in 40 days -> 0% off (20.0 each)
            BatchEntity("b_fresh", "p_bread", 5.0, now + 40 * dayMs, 8.0, now - 1000, now)
        )

        // Verify single-batch markdown evaluation
        val mUrgent = ExpiryMarkdownEngine.suggestMarkdownForBatch(product, batches[0], settings, now)
        val mSoon = ExpiryMarkdownEngine.suggestMarkdownForBatch(product, batches[1], settings, now)
        val mFresh = ExpiryMarkdownEngine.suggestMarkdownForBatch(product, batches[2], settings, now)
        assertEquals(50.0, mUrgent!!.suggestedDiscountPercent, 0.0001)
        assertEquals("b_urgent", mUrgent.batchId)
        assertEquals(25.0, mSoon!!.suggestedDiscountPercent, 0.0001)
        assertNull(mFresh)

        // Buying 6 units spans all 3 batches -> MUST split into 3 distinct price lines!
        val lines = BatchManager.buildCartLinesForProduct(
            product = product,
            productBatches = batches,
            totalQty = 6.0,
            settings = settings,
            nowMs = now
        )
        assertEquals(3, lines.size)

        // Line 1: 2 units at 50% off -> net = 20.0
        assertEquals(2.0, lines[0].quantity, 0.0001)
        assertEquals(DiscountType.PERCENT, lines[0].discountType)
        assertEquals(50.0, lines[0].discountValue, 0.0001)
        assertEquals(20.0, lines[0].lineNet, 0.0001)
        assertEquals("b_urgent", lines[0].batchAllocations.single().batchId)

        // Line 2: 3 units at 25% off -> net = 45.0
        assertEquals(3.0, lines[1].quantity, 0.0001)
        assertEquals(DiscountType.PERCENT, lines[1].discountType)
        assertEquals(25.0, lines[1].discountValue, 0.0001)
        assertEquals(45.0, lines[1].lineNet, 0.0001)
        assertEquals("b_soon", lines[1].batchAllocations.single().batchId)

        // Line 3: 1 unit at 0% off -> net = 20.0
        assertEquals(1.0, lines[2].quantity, 0.0001)
        assertEquals(DiscountType.NONE, lines[2].discountType)
        assertEquals(0.0, lines[2].discountValue, 0.0001)
        assertEquals(20.0, lines[2].lineNet, 0.0001)
        assertEquals("b_fresh", lines[2].batchAllocations.single().batchId)

        // Distinct lineKeys so Compose LazyColumn never crashes
        assertEquals(3, lines.map { it.lineKey }.toSet().size)

        // Verify two batches with the SAME markdown stay grouped on ONE cart line
        val sameTierBatches = listOf(
            BatchEntity("b_f1", "p_bread", 2.0, now + 40 * dayMs, 8.0, now - 2000, now),
            BatchEntity("b_f2", "p_bread", 4.0, now + 60 * dayMs, 8.0, now - 1000, now)
        )
        val mergedLines = BatchManager.buildCartLinesForProduct(
            product = product,
            productBatches = sameTierBatches,
            totalQty = 5.0,
            settings = settings,
            nowMs = now
        )
        assertEquals(1, mergedLines.size)
        assertEquals(5.0, mergedLines[0].quantity, 0.0001)
        assertEquals(2, mergedLines[0].batchAllocations.size)
    }

    @Test
    fun splitLineSaleAndRefund_restoresEachSplitLinesExactBatch() = runTest {
        val now = System.currentTimeMillis()
        val expUrgent = now + 2 * dayMs
        val expFresh = now + 60 * dayMs
        val settings = StoreSettingsEntity(
            expiryMarkdownEnabled = true,
            expiryMarkdownRulesJson = """[{"days":3,"percent":50}]"""
        )
        val product = testProduct(
            id = "p_cake",
            name = "Cheesecake",
            price = 20.0,
            cost = 10.0,
            stock = 5.0,
            expiryDateEpochMs = expUrgent,
            openingStock = 5.0
        )
        db.dao().upsertProduct(product)
        val batches = listOf(
            BatchEntity("b_cake_exp", "p_cake", 2.0, expUrgent, 10.0, now - 2000, now),
            BatchEntity("b_cake_fresh", "p_cake", 3.0, expFresh, 10.0, now - 1000, now)
        )
        db.dao().upsertBatches(batches)

        val cartLines = BatchManager.buildCartLinesForProduct(product, batches, 4.0, settings, now)
        assertEquals(2, cartLines.size)

        val saleLines = cartLines.map { ci ->
            SaleLineItem(
                productId = ci.productId,
                name = ci.name,
                unit = ci.unit,
                quantity = ci.quantity,
                unitPrice = ci.unitPrice,
                discountAmount = ci.lineDiscountAmount,
                unitCost = ci.unitCost,
                batchAllocations = ci.batchAllocations
            )
        }
        val sale = SaleEntity(
            id = "sale_split_1",
            receiptNumber = "INV-SPLIT-1",
            timestampMs = now,
            cashierName = "Cashier",
            itemsJson = SaleLineItem.listToJsonString(saleLines),
            subtotal = 80.0,
            itemDiscountsTotal = 20.0,
            orderDiscountType = DiscountType.NONE.name,
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 5.0,
            vatAmount = 3.0,
            total = 63.0,
            paymentMethod = PaymentMethod.CASH.name,
            cashPaid = 63.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            status = "COMPLETED"
        )
        repo.saveSaleAndDeductStock(sale)

        assertEquals(0.0, db.dao().getBatchById("b_cake_exp")!!.quantity, 0.0001)
        assertEquals(1.0, db.dao().getBatchById("b_cake_fresh")!!.quantity, 0.0001)
        assertEquals(1.0, db.dao().getProductById("p_cake")!!.stock, 0.0001)

        // Refund only line index 1 (the fresh batch line, 2 units)
        val persisted = db.dao().getSaleById("sale_split_1")!!
        val refundMap = mapOf(PosCalculations.refundLineKey("p_cake", 1) to 2.0)
        val refundAmt = PosCalculations.calculateRefundAmount(persisted.parsedItems, refundMap, persisted.vatRate)
        assertTrue(repo.processRefund(persisted.id, refundMap, refundAmt, "Admin").isSuccess)
        assertEquals(0.0, db.dao().getBatchById("b_cake_exp")!!.quantity, 0.0001)
        assertEquals(3.0, db.dao().getBatchById("b_cake_fresh")!!.quantity, 0.0001)
        assertEquals(3.0, db.dao().getProductById("p_cake")!!.stock, 0.0001)
    }

    // -------------------------------------------------------------------------
    // 5. Write Off Expired Stock (Removes Expired Batches + StockLog + AuditLog)
    // -------------------------------------------------------------------------

    @Test
    fun writeOffExpiredStock_removesOnlyExpiredBatches_andLogsStockAndAudit() = runTest {
        val now = System.currentTimeMillis()
        val expPast = now - 3 * dayMs
        val expFuture = now + 25 * dayMs

        db.dao().upsertProduct(
            testProduct(
                id = "p_butter",
                name = "Salted Butter",
                price = 15.0,
                cost = 9.0,
                stock = 11.0,
                expiryDateEpochMs = expPast,
                openingStock = 11.0
            )
        )
        db.dao().upsertBatches(
            listOf(
                BatchEntity("b_exp1", "p_butter", 4.0, expPast, 9.0, now - 10_000, now),
                BatchEntity("b_good", "p_butter", 7.0, expFuture, 9.0, now - 5_000, now)
            )
        )

        val result = repo.writeOffExpiredStock(staffName = "Owner Ali", nowMs = now).getOrThrow()
        assertEquals(1, result.batchesRemoved)
        assertEquals(1, result.productsAffected)
        assertEquals(4.0, result.totalUnitsWrittenOff, 0.0001)

        // Expired batch removed; fresh batch untouched; product stock updated to 7.0
        assertNull(db.dao().getBatchById("b_exp1"))
        assertEquals(7.0, db.dao().getBatchById("b_good")!!.quantity, 0.0001)
        val prod = db.dao().getProductById("p_butter")!!
        assertEquals(7.0, prod.stock, 0.0001)
        assertEquals(expFuture, prod.expiryDateEpochMs)

        // StockLogEntity logged with negative delta -4.0
        val stockLogs = db.dao().getAllStockLogsOnce()
        val writeOffLog = stockLogs.firstOrNull { it.productId == "p_butter" }
        assertNotNull(writeOffLog)
        assertEquals(-4.0, writeOffLog!!.delta, 0.0001)
        assertEquals(7.0, writeOffLog.newStock, 0.0001)
        assertTrue(writeOffLog.reason.contains("Expired stock write-off", ignoreCase = true))

        // AuditLogEntity logged with EXPIRED_WRITE_OFF action
        val auditLogs = db.dao().getAllAuditLogsOnce()
        val writeOffAudit = auditLogs.firstOrNull { it.actionType == AuditActionType.EXPIRED_WRITE_OFF.name }
        assertNotNull(writeOffAudit)
        assertEquals("Owner Ali", writeOffAudit!!.cashierName)
        assertTrue(writeOffAudit.summary.contains("Salted Butter"))
    }

    // -------------------------------------------------------------------------
    // 6. Daily Digest Lists Units Per Batch
    // -------------------------------------------------------------------------

    @Test
    fun dailyDigest_listsExpiringAndExpiredUnitsPerBatch() {
        val now = System.currentTimeMillis()
        val prod = testProduct(
            id = "p_cheese",
            name = "Cheddar Cheese",
            unit = "Packs",
            price = 18.0,
            cost = 10.0,
            stock = 15.0,
            expiryDateEpochMs = now - 2 * dayMs,
            openingStock = 15.0
        )
        val batches = listOf(
            BatchEntity("b_ch_exp", "p_cheese", 3.0, now - 2 * dayMs, 10.0, now - 5000, now),
            BatchEntity("b_ch_soon", "p_cheese", 5.0, now + 8 * dayMs, 10.0, now - 4000, now),
            BatchEntity("b_ch_safe", "p_cheese", 7.0, now + 90 * dayMs, 10.0, now - 3000, now)
        )

        val summary = DailyOwnerDigestCalculator.computeForDay(
            sales = emptyList(),
            creditPayments = emptyList(),
            products = listOf(prod),
            nowMs = now,
            batches = batches
        )

        // Only the expired and <30d batches appear (not the 90-day safe batch)
        assertEquals(2, summary.expiringBatches.size)
        assertEquals("b_ch_exp", summary.expiringBatches[0].batchId)
        assertEquals(3.0, summary.expiringBatches[0].quantity, 0.0001)
        assertTrue(summary.expiringBatches[0].isExpired)
        assertEquals("b_ch_soon", summary.expiringBatches[1].batchId)
        assertEquals(5.0, summary.expiringBatches[1].quantity, 0.0001)
        assertFalse(summary.expiringBatches[1].isExpired)

        val body = DailyOwnerDigestCalculator.buildExpandedBodyText(
            summary = summary,
            settings = StoreSettingsEntity(currencyCode = "AED"),
            strings = Translations.forCode("en")
        )
        assertTrue(body.contains("Cheddar Cheese"))
        assertTrue(body.contains("3 Packs"))
        assertTrue(body.contains("5 Packs"))
    }

    // -------------------------------------------------------------------------
    // 7. Room Migration 11 -> 12
    // -------------------------------------------------------------------------

    @Test
    fun migration11To12_createsBatchesTable_andMigratesProductsWithStock() {
        val dbName = "test_mig_11_12.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(11) {
                    override fun onCreate(sqlDb: SupportSQLiteDatabase) {
                        sqlDb.execSQL(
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
                                updatedAtMs INTEGER NOT NULL,
                                photoBase64 TEXT,
                                openingStock REAL NOT NULL DEFAULT 0.0
                            )
                            """.trimIndent()
                        )
                        sqlDb.execSQL(
                            """
                            INSERT INTO products VALUES
                            ('p1', 'Milk', 'SKU1', 'BC1', 'Dairy', 10.0, 6.0, 14.0, 5.0, 'PCs', 1780000000000, 1750000000000, NULL, 14.0),
                            ('p2', 'Empty Item', 'SKU2', 'BC2', 'General', 5.0, 2.0, 0.0, 5.0, 'PCs', NULL, 1750000000000, NULL, 0.0),
                            ('p3', 'Soap', 'SKU3', 'BC3', 'Care', 8.0, 4.0, 6.0, 2.0, 'PCs', NULL, 1750000000000, NULL, 6.0)
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val writable = helper.writableDatabase
        SwiftPosDatabase.MIGRATION_11_12.migrate(writable)

        writable.query("SELECT id, productId, quantity, expiryDateEpochMs, costPerUnit FROM batches ORDER BY productId ASC").use { c ->
            assertEquals(2, c.count) // p1 and p3 migrated; p2 (stock 0) skipped
            assertTrue(c.moveToFirst())
            assertEquals("batch_mig_p1", c.getString(0))
            assertEquals("p1", c.getString(1))
            assertEquals(14.0, c.getDouble(2), 0.0001)
            assertEquals(1780000000000L, c.getLong(3))
            assertEquals(6.0, c.getDouble(4), 0.0001)

            assertTrue(c.moveToNext())
            assertEquals("batch_mig_p3", c.getString(0))
            assertEquals("p3", c.getString(1))
            assertEquals(6.0, c.getDouble(2), 0.0001)
            assertTrue(c.isNull(3))
            assertEquals(4.0, c.getDouble(4), 0.0001)
        }
        writable.close()
        context.deleteDatabase(dbName)
    }

    // -------------------------------------------------------------------------
    // 8. Google Drive Sync v11 Batch Merging & Legacy Snapshot Compatibility
    // -------------------------------------------------------------------------

    @Test
    fun googleDriveSync_mergesBatchesById_andSynthesizesBatchesFromLegacySnapshots() {
        val now = 1_770_000_000_000L
        val expA = now + 10 * dayMs
        val expB = now + 40 * dayMs

        val localSnap = DriveSnapshot(
            schemaVersion = 11,
            updatedAtMs = now,
            products = listOf(
                testProduct("p1", "Milk", price = 10.0, cost = 6.0, stock = 10.0, expiryDateEpochMs = expA, updatedAtMs = now, openingStock = 10.0)
            ),
            batches = listOf(
                BatchEntity("b1", "p1", 10.0, expA, 6.0, now - 2000, now)
            )
        )
        val remoteSnap = DriveSnapshot(
            schemaVersion = 11,
            updatedAtMs = now + 1000,
            products = listOf(
                testProduct("p1", "Milk", price = 10.0, cost = 6.0, stock = 16.0, expiryDateEpochMs = expA, updatedAtMs = now + 1000, openingStock = 16.0)
            ),
            batches = listOf(
                BatchEntity("b1", "p1", 8.0, expA, 6.0, now - 2000, now + 1000),
                BatchEntity("b2", "p1", 8.0, expB, 6.2, now - 1000, now + 1000)
            )
        )

        val serializedRemote = GoogleDriveSyncRepository.serializeSnapshot(remoteSnap)
        assertTrue(serializedRemote.contains("\"schemaVersion\":11"))
        assertTrue(serializedRemote.contains("\"batches\""))

        val parsedRemote = GoogleDriveSyncRepository.parseSnapshot(serializedRemote)
        assertNotNull(parsedRemote)
        assertEquals(2, parsedRemote!!.batches.size)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(localSnap, parsedRemote, nowMs = now + 2000)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, merged.schemaVersion)
        assertEquals(2, merged.batches.size)
        val mergedB1 = merged.batches.first { it.id == "b1" }
        val mergedB2 = merged.batches.first { it.id == "b2" }
        assertEquals(8.0, mergedB1.quantity, 0.0001)
        assertEquals(8.0, mergedB2.quantity, 0.0001)
        assertEquals(16.0, merged.products.first { it.id == "p1" }.stock, 0.0001)

        // Legacy v10 snapshot without a "batches" array synthesizes a batch from product stock & expiry
        val legacyV10Json = """
            {
              "schemaVersion": 10,
              "exportedAtMs": $now,
              "products": [
                {
                  "id": "p_legacy",
                  "name": "Legacy Tea",
                  "sku": "LT1",
                  "barcode": "111",
                  "category": "Tea",
                  "price": 12.0,
                  "cost": 5.0,
                  "stock": 9.0,
                  "minStock": 2.0,
                  "unit": "Boxes",
                  "expiryDateEpochMs": $expA,
                  "updatedAtMs": $now,
                  "openingStock": 9.0
                }
              ],
              "stockLogs": []
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyV10Json)
        assertNotNull(parsedLegacy)
        assertEquals(1, parsedLegacy!!.batches.size)
        val synth = parsedLegacy.batches.single()
        assertEquals("batch_legacy_p_legacy", synth.id)
        assertEquals("p_legacy", synth.productId)
        assertEquals(9.0, synth.quantity, 0.0001)
        assertEquals(expA, synth.expiryDateEpochMs)
    }

    // -------------------------------------------------------------------------
    // 9. AppStrings Translations Across All 5 Supported Languages
    // -------------------------------------------------------------------------

    @Test
    fun allLanguagesHaveLocalizedBatchAndWriteOffStrings() {
        val codes = listOf("en", "ar", "tl", "hi", "ur")
        codes.forEach { code ->
            val s = Translations.forCode(code)
            assertTrue("batchesLabel blank for $code", s.batchesLabel.isNotBlank())
            assertTrue("noExpiryLabel blank for $code", s.noExpiryLabel.isNotBlank())
            assertTrue("batchExpiryDateLabel blank for $code", s.batchExpiryDateLabel.isNotBlank())
            assertTrue("writeOffExpiredStock blank for $code", s.writeOffExpiredStock.isNotBlank())
            assertTrue("writeOffConfirmTitle blank for $code", s.writeOffConfirmTitle.isNotBlank())
            assertTrue("writeOffConfirmMessage blank for $code", s.writeOffConfirmMessage.isNotBlank())
            assertTrue("writeOffSuccessPrefix blank for $code", s.writeOffSuccessPrefix.isNotBlank())
            assertTrue("noExpiredStockMessage blank for $code", s.noExpiredStockMessage.isNotBlank())
            assertTrue("digestExpiryBatchesLabel blank for $code", s.digestExpiryBatchesLabel.isNotBlank())
            assertTrue("expiryBatchesSplitNotice blank for $code", s.expiryBatchesSplitNotice.isNotBlank())
        }
    }
}
