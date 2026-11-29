package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AuditLogEntity
import com.example.data.local.HeldOrderEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.AuditActionType
import com.example.data.model.DiscountType
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import com.example.data.model.StaffRole
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.i18n.Translations
import com.example.util.LoginLockoutManager
import com.example.util.ManagerApprovalAction
import com.example.util.ManagerApprovalAttemptResult
import com.example.util.ManagerApprovalPolicy
import com.example.util.PinSecurity
import com.example.viewmodel.LoginAttemptResult
import com.example.viewmodel.SwiftPosViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
@Config(sdk = [36])
class ManagerApprovalTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repo: PosRepository
    private var fakeClockMs = 1_770_000_000_000L
    private lateinit var lockoutManager: LoginLockoutManager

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
        lockoutManager = LoginLockoutManager(context, clockMs = { fakeClockMs })
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private suspend fun seedAdminAndCashier(): Pair<StaffEntity, StaffEntity> {
        val admin = StaffEntity(
            id = "staff_admin_1",
            name = "Manager Sara",
            role = StaffRole.ADMIN.name,
            pinHash = PinSecurity.hashPin("4829"),
            createdAtMs = fakeClockMs,
            mustChangePin = false
        )
        val cashier = StaffEntity(
            id = "staff_cashier_1",
            name = "Cashier Omar",
            role = StaffRole.CASHIER.name,
            pinHash = PinSecurity.hashPin("7391"),
            createdAtMs = fakeClockMs,
            mustChangePin = false
        )
        db.dao().upsertStaff(admin)
        db.dao().upsertStaff(cashier)
        return admin to cashier
    }

    private fun createViewModel(): SwiftPosViewModel =
        SwiftPosViewModel(
            repository = repo,
            driveSync = null,
            appContext = context,
            lockoutManager = lockoutManager
        )

    private fun enableAllApprovalSettings(thresholdPercent: Double = 10.0): StoreSettingsEntity =
        StoreSettingsEntity(
            requireApprovalRefund = true,
            requireApprovalVoid = true,
            requireApprovalDiscount = true,
            approvalDiscountThresholdPercent = thresholdPercent,
            requireApprovalPriceOverride = true,
            requireApprovalProductDelete = true
        )

    // -------------------------------------------------------------------------
    // 1. Policy Rules & Discount Threshold Calculation
    // -------------------------------------------------------------------------

    @Test
    fun policy_enforcesCashierRules_bypassesAdmin_andRespectsDiscountThreshold() {
        val settings = enableAllApprovalSettings(thresholdPercent = 10.0)

        // Admin always bypasses every action
        ManagerApprovalAction.entries.forEach { action ->
            assertFalse(
                "Admin should bypass $action",
                ManagerApprovalPolicy.requiresApproval(action, StaffRole.ADMIN, settings, discountPercent = 50.0)
            )
        }

        // Cashier requires approval on enabled actions
        assertTrue(ManagerApprovalPolicy.requiresApproval(ManagerApprovalAction.REFUND, StaffRole.CASHIER, settings))
        assertTrue(ManagerApprovalPolicy.requiresApproval(ManagerApprovalAction.VOID, StaffRole.CASHIER, settings))
        assertTrue(ManagerApprovalPolicy.requiresApproval(ManagerApprovalAction.PRICE_OVERRIDE, StaffRole.CASHIER, settings))
        assertTrue(ManagerApprovalPolicy.requiresApproval(ManagerApprovalAction.PRODUCT_DELETE, StaffRole.CASHIER, settings))

        // Discount boundary: 10.0% does NOT exceed 10.0%; 10.1% DOES exceed 10.0%
        assertFalse(ManagerApprovalPolicy.requiresApproval(ManagerApprovalAction.DISCOUNT, StaffRole.CASHIER, settings, 10.0))
        assertTrue(ManagerApprovalPolicy.requiresApproval(ManagerApprovalAction.DISCOUNT, StaffRole.CASHIER, settings, 10.1))

        // Fixed discount conversion to effective %
        assertEquals(10.0, ManagerApprovalPolicy.effectiveDiscountPercent(DiscountType.FIXED, 10.0, 100.0), 0.0001)
        assertEquals(25.0, ManagerApprovalPolicy.effectiveDiscountPercent(DiscountType.FIXED, 50.0, 200.0), 0.0001)
        assertEquals(15.0, ManagerApprovalPolicy.effectiveDiscountPercent(DiscountType.PERCENT, 15.0, 200.0), 0.0001)

        // Disabled switches do not require approval
        val disabled = StoreSettingsEntity()
        ManagerApprovalAction.entries.forEach { action ->
            assertFalse(ManagerApprovalPolicy.requiresApproval(action, StaffRole.CASHIER, disabled, discountPercent = 90.0))
        }
    }

    // -------------------------------------------------------------------------
    // 2. End-to-End Cashier Gating for All 5 Actions + Requester/Approver Audit
    // -------------------------------------------------------------------------

    @Test
    fun cashierActions_requireAdminPin_andLogRequesterAndApprover() = runTest(testDispatcher) {
        val (admin, cashier) = seedAdminAndCashier()
        db.dao().upsertSettings(enableAllApprovalSettings(thresholdPercent = 10.0))

        val product = ProductEntity(
            id = "p_coffee",
            name = "Arabica Coffee",
            sku = "COF-1",
            barcode = "123456",
            category = "Drinks",
            price = 100.0,
            cost = 60.0,
            stock = 10.0,
            minStock = 2.0,
            unit = "PCs",
            openingStock = 10.0
        )
        repo.saveProduct(product, admin.name)

        val vm = createViewModel()
        advanceUntilIdle()

        // Login as cashier
        var loginRes: LoginAttemptResult? = null
        vm.loginWithStaffPin(cashier.id, "7391") { loginRes = it }
        advanceUntilIdle()
        assertEquals(LoginAttemptResult.Success, loginRes)

        // (A) DISCOUNT <= 10% -> no prompt
        vm.addProductToCart(product)
        advanceUntilIdle()
        vm.setOrderDiscount(DiscountType.PERCENT, 10.0)
        assertNull(vm.pendingManagerApproval.value)
        assertEquals(10.0, vm.orderDiscountValue.value, 0.0001)

        // (B) DISCOUNT > 10% (20%) -> prompts for ADMIN PIN
        vm.setOrderDiscount(DiscountType.PERCENT, 20.0)
        assertNotNull(vm.pendingManagerApproval.value)
        assertEquals(ManagerApprovalAction.DISCOUNT, vm.pendingManagerApproval.value!!.action)
        assertEquals("Cashier Omar", vm.pendingManagerApproval.value!!.requesterName)
        assertEquals(10.0, vm.orderDiscountValue.value, 0.0001) // NOT applied yet

        // Cashier PIN must NOT approve
        var attemptRes: ManagerApprovalAttemptResult? = null
        vm.submitManagerApprovalPin("7391") { attemptRes = it }
        advanceUntilIdle()
        assertTrue(attemptRes is ManagerApprovalAttemptResult.Denied)
        assertEquals(10.0, vm.orderDiscountValue.value, 0.0001)

        // Valid ADMIN PIN approves and applies discount
        vm.submitManagerApprovalPin("4829") { attemptRes = it }
        advanceUntilIdle()
        assertTrue(attemptRes is ManagerApprovalAttemptResult.Approved)
        assertNull(vm.pendingManagerApproval.value)
        assertEquals(20.0, vm.orderDiscountValue.value, 0.0001)

        // (C) VOID (clearCart) -> prompts and blocks until admin approves
        vm.clearCart(recordVoidAudit = true)
        assertNotNull(vm.pendingManagerApproval.value)
        assertEquals(ManagerApprovalAction.VOID, vm.pendingManagerApproval.value!!.action)
        assertEquals(1, vm.cartItems.value.size) // Cart NOT cleared yet

        vm.submitManagerApprovalPin("4829") { attemptRes = it }
        advanceUntilIdle()
        assertTrue(attemptRes is ManagerApprovalAttemptResult.Approved)
        assertTrue(vm.cartItems.value.isEmpty())

        // (D) HELD ORDER VOID -> prompts and approves
        val held = HeldOrderEntity(
            id = "hold_1",
            label = "Table 3",
            itemsJson = "[]",
            orderDiscountType = DiscountType.NONE.name,
            orderDiscountValue = 0.0
        )
        db.dao().upsertHeldOrder(held)
        advanceUntilIdle()
        vm.deleteHeldOrder("hold_1")
        assertEquals(ManagerApprovalAction.VOID, vm.pendingManagerApproval.value?.action)
        vm.submitManagerApprovalPin("4829") { attemptRes = it }
        advanceUntilIdle()
        assertTrue(attemptRes is ManagerApprovalAttemptResult.Approved)

        // (E) REFUND -> prompts and restores stock only after admin approves
        val lineItem = SaleLineItem(
            productId = product.id,
            name = product.name,
            unit = "PCs",
            quantity = 2.0,
            unitPrice = 100.0,
            discountAmount = 0.0,
            unitCost = 60.0
        )
        val sale = SaleEntity(
            id = "sale_mgr_1",
            receiptNumber = "INV-MGR-1",
            itemsJson = SaleLineItem.listToJsonString(listOf(lineItem)),
            subtotal = 200.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = DiscountType.NONE.name,
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 5.0,
            vatAmount = 10.0,
            total = 210.0,
            paymentMethod = PaymentMethod.CASH.name,
            cashPaid = 210.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = cashier.name,
            status = "COMPLETED"
        )
        repo.saveSaleAndDeductStock(sale)
        val persistedSale = db.dao().getSaleById(sale.id)!!
        val refundMap = mapOf(PosCalculations.refundLineKey(product.id, 0) to 1.0)
        vm.processRefund(persistedSale, refundMap)
        assertEquals(ManagerApprovalAction.REFUND, vm.pendingManagerApproval.value?.action)
        assertEquals("COMPLETED", db.dao().getSaleById(sale.id)!!.status) // NOT refunded yet

        vm.submitManagerApprovalPin("4829") { attemptRes = it }
        advanceUntilIdle()
        assertTrue(attemptRes is ManagerApprovalAttemptResult.Approved)
        assertEquals("PARTIAL_REFUND", db.dao().getSaleById(sale.id)!!.status)

        // (F) PRICE OVERRIDE -> changing name only does NOT prompt; changing price DOES prompt
        val renamedOnly = db.dao().getProductById(product.id)!!.copy(name = "Arabica Coffee Premium")
        vm.saveProduct(renamedOnly)
        advanceUntilIdle()
        assertNull(vm.pendingManagerApproval.value)
        assertEquals("Arabica Coffee Premium", db.dao().getProductById(product.id)!!.name)

        val priceEdited = db.dao().getProductById(product.id)!!.copy(price = 85.0)
        vm.saveProduct(priceEdited)
        advanceUntilIdle()
        assertEquals(ManagerApprovalAction.PRICE_OVERRIDE, vm.pendingManagerApproval.value?.action)
        assertEquals(100.0, db.dao().getProductById(product.id)!!.price, 0.0001) // NOT saved yet

        vm.submitManagerApprovalPin("4829") { attemptRes = it }
        advanceUntilIdle()
        assertTrue(attemptRes is ManagerApprovalAttemptResult.Approved)
        assertEquals(85.0, db.dao().getProductById(product.id)!!.price, 0.0001)

        // (G) PRODUCT DELETE -> prompts and deletes only after admin approves
        val currentProd = db.dao().getProductById(product.id)!!
        vm.deleteProduct(currentProd)
        assertEquals(ManagerApprovalAction.PRODUCT_DELETE, vm.pendingManagerApproval.value?.action)
        assertNotNull(db.dao().getProductById(product.id))

        vm.submitManagerApprovalPin("4829") { attemptRes = it }
        advanceUntilIdle()
        assertTrue(attemptRes is ManagerApprovalAttemptResult.Approved)
        assertNull(db.dao().getProductById(product.id))

        // Verify AuditLogEntity entries have requester, approver, and denied attempt
        val logs = db.dao().getAllAuditLogsOnce()
        val deniedLogs = logs.filter { it.actionType == AuditActionType.APPROVAL_DENIED.name }
        val grantedLogs = logs.filter { it.actionType == AuditActionType.APPROVAL_GRANTED.name }
        assertEquals(1, deniedLogs.size)
        assertEquals("Cashier Omar", deniedLogs.single().cashierName)
        assertNull(deniedLogs.single().approverName)

        assertEquals(6, grantedLogs.size)
        assertTrue(grantedLogs.all { it.cashierName == "Cashier Omar" && it.approverName == "Manager Sara" })

        // Underlying action audit logs also carry approverName
        assertTrue(logs.any { it.actionType == AuditActionType.VOID.name && it.approverName == "Manager Sara" })
        assertTrue(logs.any { it.actionType == AuditActionType.REFUND.name && it.approverName == "Manager Sara" })
        assertTrue(logs.any { it.actionType == AuditActionType.PRICE_EDIT.name && it.approverName == "Manager Sara" })
        assertTrue(logs.any { it.actionType == AuditActionType.PRODUCT_DELETE.name && it.approverName == "Manager Sara" })
    }

    // -------------------------------------------------------------------------
    // 3. Admin Bypasses Approval Dialog Entirely
    // -------------------------------------------------------------------------

    @Test
    fun adminUser_skipsManagerApprovalDialogForAllActions() = runTest(testDispatcher) {
        val (admin, _) = seedAdminAndCashier()
        db.dao().upsertSettings(enableAllApprovalSettings(thresholdPercent = 10.0))

        val product = ProductEntity(
            id = "p_admin_test",
            name = "Tea Box",
            sku = "TEA-1",
            barcode = "777888",
            category = "Drinks",
            price = 50.0,
            cost = 25.0,
            stock = 10.0,
            minStock = 2.0,
            unit = "PCs",
            openingStock = 10.0
        )
        repo.saveProduct(product, admin.name)

        val vm = createViewModel()
        advanceUntilIdle()

        var loginRes: LoginAttemptResult? = null
        vm.loginWithStaffPin(admin.id, "4829") { loginRes = it }
        advanceUntilIdle()
        assertEquals(LoginAttemptResult.Success, loginRes)

        // Discount 40% -> immediate
        vm.addProductToCart(product)
        advanceUntilIdle()
        vm.setOrderDiscount(DiscountType.PERCENT, 40.0)
        assertNull(vm.pendingManagerApproval.value)
        assertEquals(40.0, vm.orderDiscountValue.value, 0.0001)

        // Void -> immediate
        vm.clearCart(recordVoidAudit = true)
        advanceUntilIdle()
        assertNull(vm.pendingManagerApproval.value)
        assertTrue(vm.cartItems.value.isEmpty())

        // Price override -> immediate
        vm.saveProduct(db.dao().getProductById(product.id)!!.copy(price = 42.0))
        advanceUntilIdle()
        assertNull(vm.pendingManagerApproval.value)
        assertEquals(42.0, db.dao().getProductById(product.id)!!.price, 0.0001)

        // Product delete -> immediate
        vm.deleteProduct(db.dao().getProductById(product.id)!!)
        advanceUntilIdle()
        assertNull(vm.pendingManagerApproval.value)
        assertNull(db.dao().getProductById(product.id))

        // No APPROVAL_GRANTED / APPROVAL_DENIED prompts triggered for Admin
        val logs = db.dao().getAllAuditLogsOnce()
        assertTrue(logs.none { it.actionType == AuditActionType.APPROVAL_GRANTED.name || it.actionType == AuditActionType.APPROVAL_DENIED.name })
    }

    // -------------------------------------------------------------------------
    // 4. Shared Lockout Between Login and Manager Approval
    // -------------------------------------------------------------------------

    @Test
    fun failedApprovalAttempts_shareLockoutWithLogin_andDoubleOnRepeatLockout() = runTest(testDispatcher) {
        val (admin, cashier) = seedAdminAndCashier()
        db.dao().upsertSettings(enableAllApprovalSettings())
        val prod = ProductEntity(
            id = "p_lock",
            name = "Juice",
            sku = "JUC-1",
            barcode = "999000",
            category = "Drinks",
            price = 20.0,
            cost = 10.0,
            stock = 5.0,
            minStock = 2.0,
            unit = "PCs",
            openingStock = 5.0
        )
        repo.saveProduct(prod, admin.name)

        val vm = createViewModel()
        advanceUntilIdle()

        // 2 wrong attempts on login screen first
        repeat(2) {
            var res: LoginAttemptResult? = null
            vm.loginWithStaffPin(cashier.id, "9999") { res = it }
            advanceUntilIdle()
            assertTrue(res is LoginAttemptResult.InvalidPin)
        }
        assertEquals(2, vm.loginLockoutState.value.failedAttempts)

        // Log in as cashier (Wait: successful login resets counter — so instead log in first, then fail approval, then lock register and fail login!)
        var okLogin: LoginAttemptResult? = null
        vm.loginWithStaffPin(cashier.id, "7391") { okLogin = it }
        advanceUntilIdle()
        assertEquals(LoginAttemptResult.Success, okLogin)
        assertEquals(0, vm.loginLockoutState.value.failedAttempts)

        // Trigger product delete approval prompt
        vm.deleteProduct(prod)
        assertNotNull(vm.pendingManagerApproval.value)

        // 4 wrong PIN attempts during manager approval (including cashier's own PIN)
        val badPins = listOf("1111", "7391", "2222", "3333")
        badPins.forEach { badPin ->
            var r: ManagerApprovalAttemptResult? = null
            vm.submitManagerApprovalPin(badPin) { r = it }
            advanceUntilIdle()
            assertTrue("Expected Denied for $badPin", r is ManagerApprovalAttemptResult.Denied)
        }
        assertEquals(4, vm.loginLockoutState.value.failedAttempts)

        // 5th wrong attempt triggers 30s lockout
        var fifthRes: ManagerApprovalAttemptResult? = null
        vm.submitManagerApprovalPin("5555") { fifthRes = it }
        advanceUntilIdle()
        assertTrue(fifthRes is ManagerApprovalAttemptResult.LockedOut)
        assertEquals(30L, (fifthRes as ManagerApprovalAttemptResult.LockedOut).remainingSeconds)

        // While locked, even the VALID admin PIN is blocked and logged
        var whileLockedRes: ManagerApprovalAttemptResult? = null
        vm.submitManagerApprovalPin("4829") { whileLockedRes = it }
        advanceUntilIdle()
        assertTrue(whileLockedRes is ManagerApprovalAttemptResult.LockedOut)
        assertNotNull(db.dao().getProductById(prod.id)) // Still not deleted

        // Lock register and verify LOGIN is also locked by the exact same shared lockout!
        vm.lockRegister()
        var loginWhileLocked: LoginAttemptResult? = null
        vm.loginWithStaffPin(admin.id, "4829") { loginWhileLocked = it }
        advanceUntilIdle()
        assertTrue(loginWhileLocked is LoginAttemptResult.LockedOut)

        // Advance clock past 30s -> next wrong attempt doubles lockout to 60s
        fakeClockMs += 31_000L
        var sixthLoginFail: LoginAttemptResult? = null
        vm.loginWithStaffPin(admin.id, "9999") { sixthLoginFail = it }
        advanceUntilIdle()
        assertTrue(sixthLoginFail is LoginAttemptResult.LockedOut)
        assertEquals(60L, (sixthLoginFail as LoginAttemptResult.LockedOut).remainingSeconds)

        // Verify all 6 denied approval attempts (5 bad PINs + 1 locked attempt) were logged
        val deniedAudits = db.dao().getAllAuditLogsOnce().filter { it.actionType == AuditActionType.APPROVAL_DENIED.name }
        assertEquals(6, deniedAudits.size)
    }

    // -------------------------------------------------------------------------
    // 5. Room Migration 12 -> 13
    // -------------------------------------------------------------------------

    @Test
    fun migration12To13_addsManagerApprovalSettingsAndAuditApproverColumns() {
        val dbName = "test_mig_12_13.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(12) {
                    override fun onCreate(sqlDb: SupportSQLiteDatabase) {
                        sqlDb.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS store_settings (
                                id INTEGER NOT NULL PRIMARY KEY,
                                storeName TEXT NOT NULL
                            )
                            """.trimIndent()
                        )
                        sqlDb.execSQL("INSERT INTO store_settings (id, storeName) VALUES (1, 'Corner Mart')")
                        sqlDb.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS audit_logs (
                                id TEXT NOT NULL PRIMARY KEY,
                                actionType TEXT NOT NULL,
                                entityId TEXT NOT NULL,
                                summary TEXT NOT NULL,
                                details TEXT NOT NULL,
                                amountDelta REAL,
                                cashierName TEXT NOT NULL,
                                timestampMs INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        sqlDb.execSQL(
                            """
                            INSERT INTO audit_logs VALUES
                            ('aud_old', 'VOID', 'c1', 'Old void', 'Legacy', -10.0, 'Ana', 1760000000000)
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val writable = helper.writableDatabase
        SwiftPosDatabase.MIGRATION_12_13.migrate(writable)

        writable.query(
            """
            SELECT requireApprovalRefund, requireApprovalVoid, requireApprovalDiscount,
                   approvalDiscountThresholdPercent, requireApprovalPriceOverride, requireApprovalProductDelete
            FROM store_settings WHERE id = 1
            """.trimIndent()
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
            assertEquals(0, c.getInt(1))
            assertEquals(0, c.getInt(2))
            assertEquals(10.0, c.getDouble(3), 0.0001)
            assertEquals(0, c.getInt(4))
            assertEquals(0, c.getInt(5))
        }

        writable.query("SELECT id, approverName FROM audit_logs WHERE id = 'aud_old'").use { c ->
            assertTrue(c.moveToFirst())
            assertTrue(c.isNull(1))
        }
        writable.close()
        context.deleteDatabase(dbName)
    }

    // -------------------------------------------------------------------------
    // 6. Google Drive Sync Round-Trip & Legacy Compatibility
    // -------------------------------------------------------------------------

    @Test
    fun googleDriveSync_roundTripsManagerApprovalSettingsAndApproverName() {
        val now = 1_770_000_000_000L
        val settings = StoreSettingsEntity(
            storeName = "Approval Mart",
            requireApprovalRefund = true,
            requireApprovalVoid = true,
            requireApprovalDiscount = true,
            approvalDiscountThresholdPercent = 15.5,
            requireApprovalPriceOverride = true,
            requireApprovalProductDelete = true
        )
        val audit = AuditLogEntity(
            id = "aud_sync_1",
            actionType = AuditActionType.APPROVAL_GRANTED.name,
            entityId = "sale_1",
            summary = "Approved: Refund INV-1",
            details = "REFUND • Milk x1",
            amountDelta = -10.0,
            cashierName = "Cashier Omar",
            approverName = "Manager Sara",
            timestampMs = now
        )
        val snap = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = now,
            storeSettings = settings,
            auditLogs = listOf(audit)
        )

        val json = GoogleDriveSyncRepository.serializeSnapshot(snap)
        val parsed = GoogleDriveSyncRepository.parseSnapshot(json)
        assertNotNull(parsed)
        val parsedSettings = parsed!!.storeSettings!!
        assertTrue(parsedSettings.requireApprovalRefund)
        assertTrue(parsedSettings.requireApprovalVoid)
        assertTrue(parsedSettings.requireApprovalDiscount)
        assertEquals(15.5, parsedSettings.approvalDiscountThresholdPercent, 0.0001)
        assertTrue(parsedSettings.requireApprovalPriceOverride)
        assertTrue(parsedSettings.requireApprovalProductDelete)

        val parsedAudit = parsed.auditLogs.single()
        assertEquals("Cashier Omar", parsedAudit.cashierName)
        assertEquals("Manager Sara", parsedAudit.approverName)

        // Legacy snapshot omitting new fields defaults cleanly (threshold = 10.0, switches = false, approverName = null)
        val legacyJson = """
            {
              "schemaVersion": 11,
              "updatedAtMs": $now,
              "storeSettings": { "storeName": "Legacy Shop" },
              "auditLogs": [
                {
                  "id": "aud_leg_1",
                  "actionType": "VOID",
                  "entityId": "c1",
                  "summary": "Void",
                  "details": "Item",
                  "cashierName": "Ana",
                  "timestampMs": $now
                }
              ]
            }
        """.trimIndent()
        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyJson)!!
        assertFalse(parsedLegacy.storeSettings!!.requireApprovalRefund)
        assertEquals(10.0, parsedLegacy.storeSettings!!.approvalDiscountThresholdPercent, 0.0001)
        assertNull(parsedLegacy.auditLogs.single().approverName)
    }

    // -------------------------------------------------------------------------
    // 7. Localized AppStrings Coverage Across All 5 Languages
    // -------------------------------------------------------------------------

    @Test
    fun allLanguagesHaveLocalizedManagerApprovalStrings() {
        listOf("en", "ar", "tl", "hi", "ur").forEach { code ->
            val s = Translations.forCode(code)
            assertTrue("managerApprovalTitle blank for $code", s.managerApprovalTitle.isNotBlank())
            assertTrue("managerApprovalSubtitle blank for $code", s.managerApprovalSubtitle.isNotBlank())
            assertTrue("requireApprovalRefund blank for $code", s.requireApprovalRefund.isNotBlank())
            assertTrue("requireApprovalVoid blank for $code", s.requireApprovalVoid.isNotBlank())
            assertTrue("requireApprovalDiscount blank for $code", s.requireApprovalDiscount.isNotBlank())
            assertTrue("approvalDiscountThresholdLabel blank for $code", s.approvalDiscountThresholdLabel.isNotBlank())
            assertTrue("requireApprovalPriceOverride blank for $code", s.requireApprovalPriceOverride.isNotBlank())
            assertTrue("requireApprovalProductDelete blank for $code", s.requireApprovalProductDelete.isNotBlank())
            assertTrue("managerApprovalPromptTitle blank for $code", s.managerApprovalPromptTitle.isNotBlank())
            assertTrue("managerApprovalPromptSubtitle blank for $code", s.managerApprovalPromptSubtitle.isNotBlank())
            assertTrue("enterAdminPinLabel blank for $code", s.enterAdminPinLabel.isNotBlank())
            assertTrue("approveButton blank for $code", s.approveButton.isNotBlank())
            assertTrue("invalidAdminPinError blank for $code", s.invalidAdminPinError.isNotBlank())
            assertTrue("approvedByLabel blank for $code", s.approvedByLabel.isNotBlank())
            assertTrue("requestedByLabel blank for $code", s.requestedByLabel.isNotBlank())
            assertTrue("auditFilterApprovals blank for $code", s.auditFilterApprovals.isNotBlank())
        }
    }
}
