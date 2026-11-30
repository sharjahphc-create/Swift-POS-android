package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BatchEntity
import com.example.data.local.ProductEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.DiscountType
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.i18n.Translations
import com.example.util.BatchManager
import com.example.util.PinSecurity
import com.example.viewmodel.PosUiEvent
import com.example.viewmodel.SwiftPosViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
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
class OutOfStockControlTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repo: PosRepository
    private val baseClockMs = 1_785_000_000_000L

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
        repo = PosRepository(db.dao(), driveSync = null)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun seedAdminAndSettings(allowSellOutOfStock: Boolean = false): StaffEntity {
        val admin = StaffEntity(
            id = "staff_admin",
            name = "Admin Alex",
            role = "ADMIN",
            pinHash = PinSecurity.hashPin("7890"),
            mustChangePin = false
        )
        db.dao().upsertStaff(admin)
        db.dao().upsertSettings(StoreSettingsEntity(allowSellOutOfStock = allowSellOutOfStock))
        return admin
    }

    private fun createViewModel(): SwiftPosViewModel =
        SwiftPosViewModel(repository = repo, driveSync = null, appContext = context)

    // -------------------------------------------------------------------------
    // 1. Blocking at Zero Stock (Register Tap & Barcode Scan)
    // -------------------------------------------------------------------------

    @Test
    fun zeroStockProduct_isBlockedInAddAndBarcodeScan_withOutOfStockWarning() = runTest(testDispatcher) {
        val admin = seedAdminAndSettings(allowSellOutOfStock = false)
        val zeroProd = ProductEntity(
            id = "prod_zero",
            name = "Almond Milk",
            sku = "ALM-0",
            barcode = "555000111",
            category = "Dairy",
            price = 12.0,
            cost = 7.0,
            stock = 0.0,
            openingStock = 0.0,
            minStock = 2.0,
            unit = "Bottle"
        )
        repo.saveProduct(zeroProd)

        val vm = createViewModel()
        advanceUntilIdle()
        vm.loginWithStaffPin(admin.id, "7890") {}
        advanceUntilIdle()

        val events = mutableListOf<PosUiEvent>()
        val collectJob = launch(testDispatcher) { vm.events.toList(events) }

        val added = vm.addProductToCart(zeroProd)
        assertFalse(added)
        assertTrue(vm.cartItems.value.isEmpty())
        val warn1 = events.filterIsInstance<PosUiEvent.ShowMessage>().last()
        assertTrue(warn1.isWarning)
        assertEquals("Almond Milk is out of stock", warn1.message)

        events.clear()
        var notFoundCalled = false
        vm.handleBarcodeScanned("555000111") { notFoundCalled = true }
        advanceUntilIdle()

        assertFalse(notFoundCalled)
        assertTrue(vm.cartItems.value.isEmpty())
        val scanMessages = events.filterIsInstance<PosUiEvent.ShowMessage>()
        assertTrue("Barcode scan must NOT emit Added message when blocked", scanMessages.none { it.message.startsWith("Added ") })
        assertTrue(scanMessages.any { it.isWarning && it.message == "Almond Milk is out of stock" })

        collectJob.cancel()
    }

    // -------------------------------------------------------------------------
    // 2. Blocking Above Stock (Multi-Batch Sum, Manual Override, Decimal Weight)
    // -------------------------------------------------------------------------

    @Test
    fun addingAndUpdatingAboveBatchStock_capsAndWarns_includingManualOverrideAndDecimals() = runTest(testDispatcher) {
        val admin = seedAdminAndSettings(allowSellOutOfStock = false)

        // Product with 2 batches summing to 3.0 units (different expiries -> split lines when markdown applies)
        val expSoon = baseClockMs + 3L * PosCalculations.MILLIS_PER_DAY
        val expFresh = baseClockMs + 90L * PosCalculations.MILLIS_PER_DAY
        val milk = ProductEntity(
            id = "prod_milk",
            name = "Fresh Milk",
            sku = "MLK-1",
            barcode = "111222333",
            category = "Dairy",
            price = 10.0,
            cost = 6.0,
            stock = 0.0,
            openingStock = 0.0,
            minStock = 1.0,
            unit = "Bottle",
            isPerishable = true
        )
        repo.saveProduct(milk)
        repo.addStockToBatch(milk.id, 1.0, expSoon, staffName = admin.name).getOrThrow()
        repo.addStockToBatch(milk.id, 2.0, expFresh, staffName = admin.name).getOrThrow()

        // Weighted decimal product with 2.5 kg stock
        val apples = ProductEntity(
            id = "prod_apples",
            name = "Red Apples",
            sku = "APL-KG",
            barcode = "444555666",
            category = "Produce",
            price = 8.0,
            cost = 4.0,
            stock = 2.5,
            openingStock = 2.5,
            minStock = 1.0,
            unit = "kg",
            isPerishable = false
        )
        repo.saveProduct(apples)

        val vm = createViewModel()
        advanceUntilIdle()
        vm.loginWithStaffPin(admin.id, "7890") {}
        advanceUntilIdle()

        val events = mutableListOf<PosUiEvent>()
        val collectJob = launch(testDispatcher) { vm.events.toList(events) }

        // Add 3 units of milk (1 + 2 = 3 available across 2 batches) -> all 3 succeed
        assertTrue(vm.addProductToCart(milk))
        assertTrue(vm.addProductToCart(milk))
        assertTrue(vm.addProductToCart(milk))
        assertEquals(3.0, vm.cartItems.value.filter { it.productId == milk.id }.sumOf { it.quantity }, 0.0001)

        // 4th unit via tap is blocked with "Only 3 left in stock"
        events.clear()
        assertFalse(vm.addProductToCart(milk))
        assertEquals(3.0, vm.cartItems.value.filter { it.productId == milk.id }.sumOf { it.quantity }, 0.0001)
        val capWarn = events.filterIsInstance<PosUiEvent.ShowMessage>().last()
        assertTrue(capWarn.isWarning)
        assertEquals("Only 3 left in stock", capWarn.message)

        // 4th unit via barcode scan is also blocked without "Added ..."
        events.clear()
        vm.handleBarcodeScanned("111222333") {}
        advanceUntilIdle()
        val scanMsgs = events.filterIsInstance<PosUiEvent.ShowMessage>()
        assertTrue(scanMsgs.none { it.message.startsWith("Added ") })
        assertTrue(scanMsgs.any { it.isWarning && it.message == "Only 3 left in stock" })

        // Standard updateCartItemQuantity trying to jump to 10 caps total across all lines to 3.0
        val firstMilkLine = vm.cartItems.value.first { it.productId == milk.id }
        events.clear()
        vm.updateCartItemQuantity(firstMilkLine.lineKey, 10.0)
        assertEquals(3.0, vm.cartItems.value.filter { it.productId == milk.id }.sumOf { it.quantity }, 0.0001)
        assertTrue(events.filterIsInstance<PosUiEvent.ShowMessage>().any { it.message == "Only 3 left in stock" })

        // Manual discount override branch also caps total across ALL lines of milk to 3.0
        val targetManualLine = vm.cartItems.value.first { it.productId == milk.id }
        vm.updateCartItemDiscount(targetManualLine.lineKey, DiscountType.FIXED, 1.0)
        advanceUntilIdle()
        val manualLineAfter = vm.cartItems.value.first { it.lineKey == targetManualLine.lineKey }
        assertTrue(manualLineAfter.manualDiscountOverride)

        events.clear()
        vm.updateCartItemQuantity(manualLineAfter.lineKey, manualLineAfter.quantity + 5.0)
        assertEquals(3.0, vm.cartItems.value.filter { it.productId == milk.id }.sumOf { it.quantity }, 0.0001)
        assertTrue(events.filterIsInstance<PosUiEvent.ShowMessage>().any { it.isWarning && it.message == "Only 3 left in stock" })

        // Weighted decimal product: allow 1.25 kg and 2.5 kg, cap 3.25 kg -> 2.5 kg
        assertTrue(vm.addProductToCart(apples))
        val appleLine = vm.cartItems.value.first { it.productId == apples.id }
        vm.updateCartItemQuantity(appleLine.lineKey, 1.25)
        assertEquals(1.25, vm.cartItems.value.first { it.productId == apples.id }.quantity, 0.0001)

        events.clear()
        vm.updateCartItemQuantity(vm.cartItems.value.first { it.productId == apples.id }.lineKey, 3.25)
        assertEquals(2.5, vm.cartItems.value.first { it.productId == apples.id }.quantity, 0.0001)
        assertTrue(events.filterIsInstance<PosUiEvent.ShowMessage>().any { it.isWarning && it.message == "Only 2.5 left in stock" })

        collectJob.cancel()
    }

    // -------------------------------------------------------------------------
    // 3. Allowing the Sale When Setting is ON
    // -------------------------------------------------------------------------

    @Test
    fun allowSellOutOfStockOn_permitsZeroStockAddScanUpdateAndCheckout() = runTest(testDispatcher) {
        val admin = seedAdminAndSettings(allowSellOutOfStock = true)
        val zeroProd = ProductEntity(
            id = "prod_zero_ok",
            name = "Specialty Coffee",
            sku = "COF-0",
            barcode = "999888777",
            category = "Drinks",
            price = 25.0,
            cost = 10.0,
            stock = 0.0,
            openingStock = 0.0,
            minStock = 2.0,
            unit = "Bag"
        )
        repo.saveProduct(zeroProd)

        val vm = createViewModel()
        advanceUntilIdle()
        vm.loginWithStaffPin(admin.id, "7890") {}
        advanceUntilIdle()

        val events = mutableListOf<PosUiEvent>()
        val collectJob = launch(testDispatcher) { vm.events.toList(events) }

        vm.handleBarcodeScanned("999888777") {}
        advanceUntilIdle()
        assertEquals(1.0, vm.cartItems.value.first { it.productId == zeroProd.id }.quantity, 0.0001)
        assertTrue(events.filterIsInstance<PosUiEvent.ShowMessage>().any { it.message == "Added Specialty Coffee (Bag)" })

        // Increase quantity well above 0 stock
        val lineKey = vm.cartItems.value.first { it.productId == zeroProd.id }.lineKey
        vm.updateCartItemQuantity(lineKey, 4.0)
        assertEquals(4.0, vm.cartItems.value.first { it.productId == zeroProd.id }.quantity, 0.0001)

        // Complete checkout succeeds and persists sale
        vm.completeCheckout(
            paymentMethod = PaymentMethod.CASH,
            cashTendered = 105.0,
            cardPaid = 0.0,
            customerName = null,
            customerPhone = null,
            notes = null,
            sendAutoSms = false
        )
        advanceUntilIdle()

        assertEquals(1, db.dao().getAllSalesOnce().size)
        assertTrue(vm.cartItems.value.isEmpty())
        assertTrue(events.any { it is PosUiEvent.OpenReceipt })

        collectJob.cancel()
    }

    // -------------------------------------------------------------------------
    // 4. Final Checkout Re-Check Against Live DB
    // -------------------------------------------------------------------------

    @Test
    fun checkoutRecheck_blocksSaleAndListsAffectedProductsWhenDbStockDropped() = runTest(testDispatcher) {
        val admin = seedAdminAndSettings(allowSellOutOfStock = false)
        val prodA = ProductEntity(
            id = "prod_a", name = "Orange Juice", sku = "OJ-1", barcode = "1001",
            category = "Drinks", price = 6.0, cost = 3.0, stock = 2.0, openingStock = 2.0,
            minStock = 1.0, unit = "Bottle"
        )
        val prodB = ProductEntity(
            id = "prod_b", name = "Croissant", sku = "CR-1", barcode = "1002",
            category = "Bakery", price = 5.0, cost = 2.0, stock = 3.0, openingStock = 3.0,
            minStock = 1.0, unit = "PCs"
        )
        repo.saveProduct(prodA)
        repo.saveProduct(prodB)

        val vm = createViewModel()
        advanceUntilIdle()
        vm.loginWithStaffPin(admin.id, "7890") {}
        advanceUntilIdle()

        // Cashier adds 2 Orange Juices and 3 Croissants while in stock
        assertTrue(vm.addProductToCart(prodA))
        assertTrue(vm.addProductToCart(prodA))
        assertTrue(vm.addProductToCart(prodB))
        assertTrue(vm.addProductToCart(prodB))
        assertTrue(vm.addProductToCart(prodB))

        // Simulate concurrent sale from another phone reducing live DB batches before checkout!
        val batchA = db.dao().getBatchesForProductOnce(prodA.id).first()
        val batchB = db.dao().getBatchesForProductOnce(prodB.id).first()
        db.dao().upsertBatch(batchA.copy(quantity = 1.0))
        db.dao().upsertBatch(batchB.copy(quantity = 0.0))
        db.dao().upsertProduct(db.dao().getProductById(prodA.id)!!.copy(stock = 1.0))
        db.dao().upsertProduct(db.dao().getProductById(prodB.id)!!.copy(stock = 0.0))

        val events = mutableListOf<PosUiEvent>()
        val collectJob = launch(testDispatcher) { vm.events.toList(events) }

        vm.completeCheckout(
            paymentMethod = PaymentMethod.CASH,
            cashTendered = 50.0,
            cardPaid = 0.0,
            customerName = null,
            customerPhone = null,
            notes = null,
            sendAutoSms = false
        )
        advanceUntilIdle()

        // Sale MUST be blocked, cart stays intact, no receipt emitted, warning lists BOTH affected products
        assertEquals(0, db.dao().getAllSalesOnce().size)
        assertEquals(2, vm.cartItems.value.size)
        assertFalse(events.any { it is PosUiEvent.OpenReceipt })
        val warn = events.filterIsInstance<PosUiEvent.ShowMessage>().lastOrNull { it.isWarning }
        assertNotNull(warn)
        assertTrue("Warning must mention Orange Juice: ${warn!!.message}", warn.message.contains("Orange Juice"))
        assertTrue("Warning must mention Croissant: ${warn.message}", warn.message.contains("Croissant"))

        collectJob.cancel()
    }

    // -------------------------------------------------------------------------
    // 5. Resuming a Held Order Re-Checks Stock & Adjusts Lines
    // -------------------------------------------------------------------------

    @Test
    fun resumeHeldOrder_removesOutOfStockAndReducesShortfallLines_withSummaryMessage() = runTest(testDispatcher) {
        val admin = seedAdminAndSettings(allowSellOutOfStock = false)
        val prodGone = ProductEntity(
            id = "p_gone", name = "Sourdough Bread", sku = "BRD-1", barcode = "2001",
            category = "Bakery", price = 15.0, cost = 7.0, stock = 2.0, openingStock = 2.0,
            minStock = 1.0, unit = "Loaf"
        )
        val prodPartial = ProductEntity(
            id = "p_partial", name = "Olive Oil", sku = "OIL-1", barcode = "2002",
            category = "Pantry", price = 30.0, cost = 18.0, stock = 5.0, openingStock = 5.0,
            minStock = 1.0, unit = "Bottle"
        )
        val prodOk = ProductEntity(
            id = "p_ok", name = "Sea Salt", sku = "SLT-1", barcode = "2003",
            category = "Pantry", price = 4.0, cost = 1.0, stock = 10.0, openingStock = 10.0,
            minStock = 1.0, unit = "Pack"
        )
        repo.saveProduct(prodGone)
        repo.saveProduct(prodPartial)
        repo.saveProduct(prodOk)

        val vm = createViewModel()
        advanceUntilIdle()
        vm.loginWithStaffPin(admin.id, "7890") {}
        advanceUntilIdle()

        // Build cart: 2 Bread, 5 Olive Oil, 1 Sea Salt -> hold order
        vm.addProductToCart(prodGone)
        vm.addProductToCart(prodGone)
        repeat(5) { vm.addProductToCart(prodPartial) }
        vm.addProductToCart(prodOk)
        vm.holdCurrentOrder("Table 4")
        advanceUntilIdle()

        assertTrue(vm.cartItems.value.isEmpty())
        val held = db.dao().getAllHeldOrdersOnce().first()

        // While order is held, Bread sells out (0 left) and Olive Oil drops to 2 left
        db.dao().upsertBatch(db.dao().getBatchesForProductOnce(prodGone.id).first().copy(quantity = 0.0))
        db.dao().upsertProduct(db.dao().getProductById(prodGone.id)!!.copy(stock = 0.0))
        db.dao().upsertBatch(db.dao().getBatchesForProductOnce(prodPartial.id).first().copy(quantity = 2.0))
        db.dao().upsertProduct(db.dao().getProductById(prodPartial.id)!!.copy(stock = 2.0))

        val events = mutableListOf<PosUiEvent>()
        val collectJob = launch(testDispatcher) { vm.events.toList(events) }

        vm.resumeHeldOrder(held)
        advanceUntilIdle()

        // Bread removed, Olive Oil reduced 5 -> 2, Sea Salt untouched at 1
        assertFalse(vm.cartItems.value.any { it.productId == prodGone.id })
        assertEquals(2.0, vm.cartItems.value.filter { it.productId == prodPartial.id }.sumOf { it.quantity }, 0.0001)
        assertEquals(1.0, vm.cartItems.value.filter { it.productId == prodOk.id }.sumOf { it.quantity }, 0.0001)

        val warn = events.filterIsInstance<PosUiEvent.ShowMessage>().lastOrNull { it.isWarning }
        assertNotNull(warn)
        assertTrue("Expected Sourdough Bread in adjustment message: ${warn!!.message}", warn.message.contains("Sourdough Bread"))
        assertTrue("Expected Olive Oil in adjustment message: ${warn.message}", warn.message.contains("Olive Oil"))
        assertTrue("Expected 5 -> 2 in adjustment message: ${warn.message}", warn.message.contains("5 -> 2"))

        collectJob.cancel()
    }

    // -------------------------------------------------------------------------
    // 6. Room Migration 17 -> 18, Drive Sync Compatibility, and All 5 Languages
    // -------------------------------------------------------------------------

    @Test
    fun migration17To18_addsAllowSellOutOfStockDefaultFalse() {
        val dbName = "test_migration_17_18.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(17) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `store_settings` (
                                `id` TEXT NOT NULL PRIMARY KEY,
                                `storeName` TEXT NOT NULL,
                                `requireApprovalStockAdjust` INTEGER NOT NULL DEFAULT 0
                            )
                            """.trimIndent()
                        )
                        db.execSQL("INSERT INTO `store_settings` (`id`, `storeName`, `requireApprovalStockAdjust`) VALUES ('default', 'Corner Mart', 0)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqlDb = helper.writableDatabase
        SwiftPosDatabase.MIGRATION_17_18.migrate(sqlDb)

        sqlDb.query("SELECT `allowSellOutOfStock` FROM `store_settings` WHERE `id` = 'default'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        sqlDb.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun driveSync_serializesParsesMergesAllowSellOutOfStock_andDefaultsMissingToOff() {
        val local = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = baseClockMs + 1_000L,
            settingsUpdatedAtMs = baseClockMs + 1_000L,
            storeSettings = StoreSettingsEntity(allowSellOutOfStock = false)
        )
        val remoteNewer = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = baseClockMs + 5_000L,
            settingsUpdatedAtMs = baseClockMs + 5_000L,
            storeSettings = StoreSettingsEntity(allowSellOutOfStock = true)
        )

        val serialized = GoogleDriveSyncRepository.serializeSnapshot(remoteNewer)
        assertTrue(serialized.contains("\"allowSellOutOfStock\":true"))
        val parsed = GoogleDriveSyncRepository.parseSnapshot(serialized)!!
        assertTrue(parsed.storeSettings!!.allowSellOutOfStock)

        val mergedRemoteWins = GoogleDriveSyncRepository.mergeSnapshots(local, parsed, nowMs = baseClockMs + 6_000L)
        assertTrue(mergedRemoteWins.storeSettings!!.allowSellOutOfStock)

        val localEvenNewer = local.copy(
            settingsUpdatedAtMs = baseClockMs + 9_000L,
            storeSettings = StoreSettingsEntity(allowSellOutOfStock = false)
        )
        val mergedLocalWins = GoogleDriveSyncRepository.mergeSnapshots(localEvenNewer, parsed, nowMs = baseClockMs + 10_000L)
        assertFalse(mergedLocalWins.storeSettings!!.allowSellOutOfStock)

        // Old snapshot without allowSellOutOfStock treats missing value as OFF (false)
        val legacyJson = """
            {
              "schemaVersion": 14,
              "updatedAtMs": $baseClockMs,
              "settingsUpdatedAtMs": $baseClockMs,
              "storeSettings": {
                "storeName": "Legacy Shop",
                "currencyCode": "AED"
              }
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyJson)!!
        assertFalse(parsedLegacy.storeSettings!!.allowSellOutOfStock)
    }

    @Test
    fun appStrings_allFiveLanguagesHaveLocalizedStockControlStrings() {
        listOf("en", "ar", "tl", "hi", "ur").forEach { code ->
            val s = Translations.forCode(code)
            assertTrue("$code stockControlSectionTitle", s.stockControlSectionTitle.isNotBlank())
            assertTrue("$code allowSellOutOfStockTitle", s.allowSellOutOfStockTitle.isNotBlank())
            assertTrue("$code allowSellOutOfStockHelper", s.allowSellOutOfStockHelper.isNotBlank())
            assertTrue("$code outOfStockLabel", s.outOfStockLabel.isNotBlank())
            assertTrue("$code formatOutOfStock", s.formatOutOfStock("Milk").contains("Milk"))
            assertTrue("$code formatOnlyLeftInStock", s.formatOnlyLeftInStock("2").contains("2"))
            assertTrue("$code checkoutInsufficientStockPrefix", s.checkoutInsufficientStockPrefix.isNotBlank())
            assertTrue("$code heldOrderStockAdjustedPrefix", s.heldOrderStockAdjustedPrefix.isNotBlank())
            assertTrue("$code removedOutOfStockLabel", s.removedOutOfStockLabel.isNotBlank())
            assertTrue("$code editQuantityDialogTitle", s.editQuantityDialogTitle.isNotBlank())
        }
    }
}
