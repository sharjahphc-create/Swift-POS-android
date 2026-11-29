package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CashMovementEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.AuditActionType
import com.example.data.model.CashMovementType
import com.example.data.model.CreditStatus
import com.example.data.model.DiscountType
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.model.SaleStatus
import com.example.data.model.ShiftStatus
import com.example.data.model.StaffRole
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.i18n.Translations
import com.example.util.EscPosPrinter
import com.example.util.ExportHelper
import com.example.util.LoginLockoutManager
import com.example.util.ManagerApprovalAction
import com.example.util.ManagerApprovalAttemptResult
import com.example.util.PinSecurity
import com.example.viewmodel.LoginAttemptResult
import com.example.viewmodel.SwiftPosViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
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
import org.junit.Assert.assertNull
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
class CashMovementsTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repo: PosRepository
    private val baseClockMs = 1_773_000_000_000L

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
    // 1. Expected Cash Formula & Close Shift Persistence
    // -------------------------------------------------------------------------

    @Test
    fun expectedCash_includesOpeningCashSalesCreditPaymentsCashInMinusCashOutAndRefunds() = runTest {
        val openedAt = baseClockMs
        val shift = repo.openShift(
            openingCash = 500.0,
            staffName = "Cashier Mia",
            notes = "Morning shift"
        ).getOrThrow()
        // Pin shift openedAtMs to baseClockMs for deterministic window matching
        val pinnedShift = shift.copy(openedAtMs = openedAt)
        db.dao().upsertShift(pinnedShift)

        // Cash sale: 300.0
        db.dao().upsertSale(
            SaleEntity(
                id = "sale_cash_1",
                receiptNumber = "INV-1001",
                itemsJson = "[]",
                subtotal = 300.0,
                itemDiscountsTotal = 0.0,
                orderDiscountType = DiscountType.NONE.name,
                orderDiscountValue = 0.0,
                orderDiscountAmount = 0.0,
                vatRate = 0.0,
                vatAmount = 0.0,
                total = 300.0,
                paymentMethod = PaymentMethod.CASH.name,
                cashPaid = 300.0,
                cardPaid = 0.0,
                creditAmount = 0.0,
                creditStatus = CreditStatus.NONE.name,
                cashierName = "Cashier Mia",
                status = SaleStatus.COMPLETED.name,
                timestampMs = openedAt + 5_000L
            )
        )

        // Refunded cash sale: 40.0 (cashPaid=40, refundedAmount=40 -> net 0 cash sale? Wait: calculateZReportSummary counts cashPaid + subtracts refundedAmount; check both!)
        // Wait: in calculateZReportSummary, cashSalesCollected sums sale.cashPaid, cashRefunds sums cash refundedAmount.
        // To test pure cash refund of 40.0 on a 40.0 cash sale: cashSalesCollected = 300 + 40 = 340, cashRefunds = 40 -> net cash sales = 300!
        // Let's also test with a 100.0 cash sale that has a 40.0 partial refund: cashSalesCollected = 300 + 100 = 400, cashRefunds = 40 -> net = 360.
        db.dao().upsertSale(
            SaleEntity(
                id = "sale_refund_1",
                receiptNumber = "INV-1002",
                itemsJson = "[]",
                subtotal = 100.0,
                itemDiscountsTotal = 0.0,
                orderDiscountType = DiscountType.NONE.name,
                orderDiscountValue = 0.0,
                orderDiscountAmount = 0.0,
                vatRate = 0.0,
                vatAmount = 0.0,
                total = 100.0,
                paymentMethod = PaymentMethod.CASH.name,
                cashPaid = 100.0,
                cardPaid = 0.0,
                creditAmount = 0.0,
                creditStatus = CreditStatus.NONE.name,
                cashierName = "Cashier Mia",
                status = SaleStatus.PARTIAL_REFUND.name,
                refundedAmount = 40.0,
                timestampMs = openedAt + 10_000L
            )
        )

        // Cash credit payment collected: 75.0 (plus card credit payment 50.0 which must NOT affect cash)
        db.dao().upsertCreditPayment(
            CreditPaymentEntity(
                id = "cpay_cash",
                saleId = "sale_old_credit",
                customerKey = "555-0011",
                customerName = "Ali",
                customerPhone = "555-0011",
                amount = 75.0,
                paymentMethod = PaymentMethod.CASH.name,
                cashierName = "Cashier Mia",
                timestampMs = openedAt + 15_000L
            )
        )
        db.dao().upsertCreditPayment(
            CreditPaymentEntity(
                id = "cpay_card",
                saleId = "sale_old_credit_2",
                customerKey = "555-0022",
                customerName = "Sara",
                customerPhone = "555-0022",
                amount = 50.0,
                paymentMethod = PaymentMethod.CARD.name,
                cashierName = "Cashier Mia",
                timestampMs = openedAt + 16_000L
            )
        )

        // Cash In: +150.0, Cash Out: -80.0
        val cashIn = repo.recordCashMovement(
            shiftId = pinnedShift.id,
            type = CashMovementType.CASH_IN,
            amount = 150.0,
            reason = "Change float",
            staffName = "Cashier Mia"
        ).getOrThrow()

        val cashOut = repo.recordCashMovement(
            shiftId = pinnedShift.id,
            type = CashMovementType.CASH_OUT,
            amount = 80.0,
            reason = "Supplier COD",
            staffName = "Cashier Mia",
            approverName = "Admin Alex"
        ).getOrThrow()

        assertEquals(CashMovementType.CASH_IN.name, cashIn.type)
        assertEquals(CashMovementType.CASH_OUT.name, cashOut.type)
        assertEquals("Admin Alex", cashOut.approverName)

        // Expected cash = 500 (opening) + 400 (cash sales) + 75 (cash credit payments) + 150 (cash in) - 80 (cash out) - 40 (cash refunds) = 1005.0
        val liveSummary = PosCalculations.calculateZReportSummary(
            shift = pinnedShift,
            sales = db.dao().getAllSalesOnce(),
            creditPayments = db.dao().getAllCreditPaymentsOnce(),
            auditLogs = db.dao().getAllAuditLogsOnce(),
            cashMovements = repo.getAllCashMovementsOnce(),
            nowMs = System.currentTimeMillis() + 60_000L
        )
        assertEquals(400.0, liveSummary.cashSalesCollected, 0.0001)
        assertEquals(75.0, liveSummary.utangCashCollected, 0.0001)
        assertEquals(40.0, liveSummary.cashRefunds, 0.0001)
        assertEquals(150.0, liveSummary.cashInTotal, 0.0001)
        assertEquals(80.0, liveSummary.cashOutTotal, 0.0001)
        assertEquals(2, liveSummary.cashMovements.size)
        assertEquals(1005.0, liveSummary.expectedCash, 0.0001)

        // Closing shift persists the same expected cash and calculates variance accurately
        val (closedShift, closedSummary) = repo.closeShift(
            shiftId = pinnedShift.id,
            countedCash = 1000.0,
            staffName = "Cashier Mia",
            notes = "Short 5"
        ).getOrThrow()

        assertEquals(1005.0, closedSummary.expectedCash, 0.0001)
        assertEquals(1000.0, closedSummary.countedCash!!, 0.0001)
        assertEquals(-5.0, closedSummary.variance!!, 0.0001)
        assertEquals(150.0, closedSummary.cashInTotal, 0.0001)
        assertEquals(80.0, closedSummary.cashOutTotal, 0.0001)
        assertEquals(2, closedSummary.cashMovements.size)

        assertEquals(ShiftStatus.CLOSED.name, closedShift.status)
        assertEquals(1005.0, closedShift.expectedCash!!, 0.0001)
        assertEquals(-5.0, closedShift.variance!!, 0.0001)
    }

    // -------------------------------------------------------------------------
    // 2. Audit Logging for Every Cash Movement
    // -------------------------------------------------------------------------

    @Test
    fun recordCashMovement_logsEveryCashInAndCashOutInAuditLog() = runTest {
        val shift = repo.openShift(openingCash = 200.0, staffName = "Cashier Mia", notes = null).getOrThrow()

        repo.recordCashMovement(
            shiftId = shift.id,
            type = CashMovementType.CASH_IN,
            amount = 65.50,
            reason = "Owner float top-up",
            staffName = "Cashier Mia"
        ).getOrThrow()

        repo.recordCashMovement(
            shiftId = shift.id,
            type = CashMovementType.CASH_OUT,
            amount = 120.0,
            reason = "Safe drop",
            staffName = "Cashier Mia",
            approverName = "Admin Alex"
        ).getOrThrow()

        val logs = db.dao().getAllAuditLogsOnce()
        val cashInLog = logs.firstOrNull { it.actionType == AuditActionType.CASH_IN.name }
        val cashOutLog = logs.firstOrNull { it.actionType == AuditActionType.CASH_OUT.name }

        assertNotNull(cashInLog)
        assertEquals("Cashier Mia", cashInLog!!.cashierName)
        assertNull(cashInLog.approverName)
        assertEquals(65.50, cashInLog.amountDelta!!, 0.0001)
        assertTrue(cashInLog.summary.contains("Cash In"))
        assertTrue(cashInLog.details.contains("Owner float top-up"))

        assertNotNull(cashOutLog)
        assertEquals("Cashier Mia", cashOutLog!!.cashierName)
        assertEquals("Admin Alex", cashOutLog.approverName)
        assertEquals(-120.0, cashOutLog.amountDelta!!, 0.0001)
        assertTrue(cashOutLog.summary.contains("Cash Out"))
        assertTrue(cashOutLog.details.contains("Safe drop"))
        assertTrue(cashOutLog.details.contains("Admin Alex"))
    }

    // -------------------------------------------------------------------------
    // 3. Cash Out Admin PIN Approval Workflow (ViewModel + Lockout + Audit)
    // -------------------------------------------------------------------------

    @Test
    fun viewModel_cashOutAboveLimitRequiresAdminPin_belowLimitAndAdminBypass() = runTest {
        val admin = StaffEntity(
            id = "staff_admin",
            name = "Admin Alex",
            pinHash = PinSecurity.hashPin("7890"),
            role = StaffRole.ADMIN.name,
            createdAtMs = baseClockMs
        )
        val cashier = StaffEntity(
            id = "staff_cashier",
            name = "Cashier Mia",
            pinHash = PinSecurity.hashPin("4567"),
            role = StaffRole.CASHIER.name,
            createdAtMs = baseClockMs
        )
        db.dao().upsertStaff(admin)
        db.dao().upsertStaff(cashier)
        db.dao().upsertSettings(
            StoreSettingsEntity(
                requireApprovalCashOut = true,
                approvalCashOutLimit = 100.0
            )
        )

        val vm = SwiftPosViewModel(
            repository = repo,
            driveSync = null,
            appContext = context
        )
        backgroundScope.launch(testDispatcher) { vm.settings.collect() }
        backgroundScope.launch(testDispatcher) { vm.activeOpenShift.collect() }
        advanceUntilIdle()

        // Log in as Cashier Mia
        var loginRes: LoginAttemptResult? = null
        vm.loginWithStaffPin(cashier.id, "4567") { loginRes = it }
        advanceUntilIdle()
        assertTrue(loginRes is LoginAttemptResult.Success)

        // Open a shift
        vm.openShift(openingCash = 300.0, notes = null)
        advanceUntilIdle()
        assertNotNull(vm.activeOpenShift.value)

        // 1) Cash In of 500.0 -> NO admin PIN needed
        vm.recordCashMovement(CashMovementType.CASH_IN, 500.0, "Bank change")
        advanceUntilIdle()
        assertNull(vm.pendingManagerApproval.value)
        assertEquals(1, repo.getAllCashMovementsOnce().size)

        // 2) Cashier Cash Out of 100.0 (at limit, NOT above) -> NO admin PIN needed
        vm.recordCashMovement(CashMovementType.CASH_OUT, 100.0, "Petty cash")
        advanceUntilIdle()
        assertNull(vm.pendingManagerApproval.value)
        assertEquals(2, repo.getAllCashMovementsOnce().size)

        // 3) Cashier Cash Out of 150.0 (above 100.0 limit) -> MUST prompt for Admin PIN
        vm.recordCashMovement(CashMovementType.CASH_OUT, 150.0, "Safe drop")
        advanceUntilIdle()
        val pending = vm.pendingManagerApproval.value
        assertNotNull(pending)
        assertEquals(ManagerApprovalAction.CASH_OUT, pending!!.action)
        assertEquals("Cashier Mia", pending.requesterName)
        // Not recorded yet while waiting for approval
        assertEquals(2, repo.getAllCashMovementsOnce().size)

        // Wrong PIN (cashier PIN) is rejected & logged
        var wrongRes: ManagerApprovalAttemptResult? = null
        vm.submitManagerApprovalPin("4567") { wrongRes = it }
        advanceUntilIdle()
        assertTrue(wrongRes is ManagerApprovalAttemptResult.Denied)
        assertEquals(2, repo.getAllCashMovementsOnce().size)
        assertTrue(db.dao().getAllAuditLogsOnce().any { it.actionType == AuditActionType.APPROVAL_DENIED.name })

        // Valid Admin PIN approves and records Cash Out with approverName = Admin Alex
        var approveRes: ManagerApprovalAttemptResult? = null
        vm.submitManagerApprovalPin("7890") { approveRes = it }
        advanceUntilIdle()
        assertTrue(approveRes is ManagerApprovalAttemptResult.Approved)
        assertNull(vm.pendingManagerApproval.value)

        val movementsAfterApproval = repo.getAllCashMovementsOnce()
        assertEquals(3, movementsAfterApproval.size)
        val approvedOut = movementsAfterApproval.first { it.reason == "Safe drop" }
        assertEquals(150.0, approvedOut.amount, 0.0001)
        assertEquals("Cashier Mia", approvedOut.staffName)
        assertEquals("Admin Alex", approvedOut.approverName)

        val logs = db.dao().getAllAuditLogsOnce()
        assertTrue(logs.any { it.actionType == AuditActionType.APPROVAL_GRANTED.name && it.approverName == "Admin Alex" })
        assertTrue(logs.any { it.actionType == AuditActionType.CASH_OUT.name && it.approverName == "Admin Alex" && it.cashierName == "Cashier Mia" })

        // 4) Switch to Admin Alex -> Cash Out of 250.0 bypasses approval dialog completely
        vm.lockRegister()
        advanceUntilIdle()
        vm.loginWithStaffPin(admin.id, "7890") { loginRes = it }
        advanceUntilIdle()
        assertTrue(loginRes is LoginAttemptResult.Success)

        vm.recordCashMovement(CashMovementType.CASH_OUT, 250.0, "Owner withdrawal")
        advanceUntilIdle()
        assertNull(vm.pendingManagerApproval.value)
        assertEquals(4, repo.getAllCashMovementsOnce().size)
    }

    // -------------------------------------------------------------------------
    // 4. Printing & Exporting Shift Summary with Cash Movements
    // -------------------------------------------------------------------------

    @Test
    fun zReportExports_thermalEscPos_csv_andBitmapIncludeCashMovements() {
        val settings = StoreSettingsEntity(storeName = "SwiftPOS Market", currencyCode = "USD", paperWidthMm = 80)
        val shift = ShiftEntity(
            id = "shift_print_1",
            openedBy = "Cashier Mia",
            openedAtMs = baseClockMs,
            openingCash = 200.0,
            status = ShiftStatus.CLOSED.name,
            closedBy = "Cashier Mia",
            closedAtMs = baseClockMs + 3_600_000L,
            countedCash = 330.0,
            expectedCash = 330.0,
            variance = 0.0
        )
        val mvIn = CashMovementEntity(
            id = "mv_in_1",
            shiftId = shift.id,
            type = CashMovementType.CASH_IN.name,
            amount = 200.0,
            reason = "Change float",
            staffName = "Cashier Mia",
            timestampMs = baseClockMs + 10_000L
        )
        val mvOut = CashMovementEntity(
            id = "mv_out_1",
            shiftId = shift.id,
            type = CashMovementType.CASH_OUT.name,
            amount = 70.0,
            reason = "Courier COD",
            staffName = "Cashier Mia",
            timestampMs = baseClockMs + 20_000L,
            approverName = "Admin Alex"
        )
        val summary = PosCalculations.calculateZReportSummary(
            shift = shift,
            sales = emptyList(),
            creditPayments = emptyList(),
            auditLogs = emptyList(),
            cashMovements = listOf(mvIn, mvOut),
            nowMs = baseClockMs + 3_600_000L
        )

        // 1) ESC/POS thermal receipt bytes
        val escPosText = String(EscPosPrinter.buildEscPosZReportBytes(summary, settings), Charsets.UTF_8)
        assertTrue(escPosText.contains("Cash In:"))
        assertTrue(escPosText.contains("Cash Out:"))
        assertTrue(escPosText.contains("CASH MOVEMENTS (2)"))
        assertTrue(escPosText.contains("Change float"))
        assertTrue(escPosText.contains("Courier COD"))
        assertTrue(escPosText.contains("Admin Alex"))

        // 2) CSV export rows
        val (_, rows) = ExportHelper.zReportTableData(summary, settings.currencyCode)
        assertTrue(rows.any { it[0] == "Cash In" && it[1].contains("200.00") })
        assertTrue(rows.any { it[0] == "Cash Out" && it[1].contains("70.00") })
        assertTrue(rows.any { it[0].contains("CASH_IN") && it[1].contains("Change float") && it[1].contains("+") })
        assertTrue(rows.any { it[0].contains("CASH_OUT") && it[1].contains("Courier COD") && it[1].contains("-") })

        // 3) PDF / System Print bitmap renders cleanly without throwing
        val bmp = ExportHelper.renderZReportBitmap(summary, settings)
        assertTrue(bmp.width > 0 && bmp.height > 400)
        bmp.recycle()
    }

    // -------------------------------------------------------------------------
    // 5. Room Migration 15 -> 16
    // -------------------------------------------------------------------------

    @Test
    fun migration15To16_createsCashMovementsTableAndApprovalCashOutColumns() {
        val dbName = "migration_15_16_test_${System.nanoTime()}.db"
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(15) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `store_settings` (
                            `id` TEXT NOT NULL,
                            `storeName` TEXT NOT NULL,
                            `requireApprovalRefund` INTEGER NOT NULL DEFAULT 0,
                            PRIMARY KEY(`id`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL("INSERT INTO `store_settings` (`id`, `storeName`) VALUES ('default', 'Legacy Shop')")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        val helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        val sqliteDb = helper.writableDatabase
        try {
            SwiftPosDatabase.MIGRATION_15_16.migrate(sqliteDb)

            // Verify store_settings gained requireApprovalCashOut=1 and approvalCashOutLimit=100.0
            sqliteDb.query("SELECT requireApprovalCashOut, approvalCashOutLimit FROM store_settings WHERE id = 'default'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
                assertEquals(100.0, c.getDouble(1), 0.0001)
            }

            // Verify cash_movements table exists and accepts inserts
            sqliteDb.execSQL(
                """
                INSERT INTO cash_movements (id, shiftId, type, amount, reason, staffName, timestampMs, approverName)
                VALUES ('cm_mig_1', 'shift_1', 'CASH_IN', 50.0, 'Initial float', 'Admin', 1773000000000, NULL)
                """.trimIndent()
            )
            sqliteDb.query("SELECT id, type, amount, reason, staffName FROM cash_movements WHERE shiftId = 'shift_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("cm_mig_1", c.getString(0))
                assertEquals("CASH_IN", c.getString(1))
                assertEquals(50.0, c.getDouble(2), 0.0001)
                assertEquals("Initial float", c.getString(3))
                assertEquals("Admin", c.getString(4))
            }
        } finally {
            sqliteDb.close()
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    // -------------------------------------------------------------------------
    // 6. Google Drive Sync v14 (Append-Only Merge & v13 Backward Compatibility)
    // -------------------------------------------------------------------------

    @Test
    fun driveSync_mergesCashMovementsAppendOnly_andStaysCompatibleWithV13() = runTest {
        val t0 = baseClockMs
        assertTrue(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION >= 14)

        val mvA = CashMovementEntity(
            id = "cm_phone_a",
            shiftId = "shift_shared",
            type = CashMovementType.CASH_IN.name,
            amount = 100.0,
            reason = "Change float",
            staffName = "Cashier A",
            timestampMs = t0 + 1_000L
        )
        val mvB = CashMovementEntity(
            id = "cm_phone_b",
            shiftId = "shift_shared",
            type = CashMovementType.CASH_OUT.name,
            amount = 250.0,
            reason = "Safe drop",
            staffName = "Cashier B",
            timestampMs = t0 + 2_000L,
            approverName = "Admin Alex"
        )

        val phoneASnap = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = t0 + 5_000L,
            settingsUpdatedAtMs = t0 + 5_000L,
            storeSettings = StoreSettingsEntity(
                requireApprovalCashOut = true,
                approvalCashOutLimit = 75.0
            ),
            cashMovements = listOf(mvA)
        )
        val phoneBSnap = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = t0 + 10_000L,
            settingsUpdatedAtMs = t0 + 10_000L,
            storeSettings = StoreSettingsEntity(
                requireApprovalCashOut = true,
                approvalCashOutLimit = 200.0
            ),
            cashMovements = listOf(mvB)
        )

        val serializedB = GoogleDriveSyncRepository.serializeSnapshot(phoneBSnap)
        assertTrue(serializedB.contains("\"schemaVersion\":${GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION}"))
        assertTrue(serializedB.contains("\"cashMovements\""))
        assertTrue(serializedB.contains("\"approvalCashOutLimit\":200"))

        val parsedB = GoogleDriveSyncRepository.parseSnapshot(serializedB)
        assertNotNull(parsedB)
        assertEquals(1, parsedB!!.cashMovements.size)
        assertEquals("Admin Alex", parsedB.cashMovements[0].approverName)
        assertEquals(200.0, parsedB.storeSettings!!.approvalCashOutLimit, 0.0001)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(phoneASnap, parsedB, nowMs = t0 + 12_000L)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, merged.schemaVersion)
        assertEquals(2, merged.cashMovements.size)
        assertTrue(merged.cashMovements.any { it.id == "cm_phone_a" })
        assertTrue(merged.cashMovements.any { it.id == "cm_phone_b" })
        assertEquals(200.0, merged.storeSettings!!.approvalCashOutLimit, 0.0001)

        // Applying merged snapshot saves both records in Room
        repo.applyMergedDriveSnapshot(merged, nowMs = t0 + 12_000L)
        val persisted = repo.getAllCashMovementsOnce()
        assertEquals(2, persisted.size)
        assertEquals(200.0, db.dao().getSettingsOnce()!!.approvalCashOutLimit, 0.0001)

        // Backward compatibility: legacy v13 JSON without cashMovements or Cash Out settings parses cleanly
        val legacyV13Json = """
            {
              "schemaVersion": 13,
              "updatedAtMs": $t0,
              "storeSettings": {
                "storeName": "Legacy v13 Shop",
                "currencyCode": "USD"
              },
              "products": [],
              "batches": [],
              "sales": [],
              "staff": []
            }
        """.trimIndent()
        val parsedV13 = GoogleDriveSyncRepository.parseSnapshot(legacyV13Json)
        assertNotNull(parsedV13)
        assertEquals(13, parsedV13!!.schemaVersion)
        assertTrue(parsedV13.cashMovements.isEmpty())
        assertTrue(parsedV13.storeSettings!!.requireApprovalCashOut)
        assertEquals(100.0, parsedV13.storeSettings.approvalCashOutLimit, 0.0001)

        val mergedWithLegacy = GoogleDriveSyncRepository.mergeSnapshots(phoneASnap, parsedV13, nowMs = t0 + 15_000L)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, mergedWithLegacy.schemaVersion)
        assertEquals(1, mergedWithLegacy.cashMovements.size)
    }

    // -------------------------------------------------------------------------
    // 7. Localized AppStrings Across All 5 Languages
    // -------------------------------------------------------------------------

    @Test
    fun appStrings_providesCashMovementTranslationsInAllLanguages() {
        val en = Translations.forCode("en")
        val locales = listOf("en", "ar", "tl", "hi", "ur")
        for (code in locales) {
            val s = Translations.forCode(code)
            assertTrue("cashInLabel blank for $code", s.cashInLabel.isNotBlank())
            assertTrue("cashOutLabel blank for $code", s.cashOutLabel.isNotBlank())
            assertTrue("cashMovementsTitle blank for $code", s.cashMovementsTitle.isNotBlank())
            assertTrue("cashMovementAmountLabel blank for $code", s.cashMovementAmountLabel.isNotBlank())
            assertTrue("cashMovementReasonLabel blank for $code", s.cashMovementReasonLabel.isNotBlank())
            assertTrue("cashOutLimitNotice blank for $code", s.cashOutLimitNotice.isNotBlank())
            assertTrue("requireApprovalCashOut blank for $code", s.requireApprovalCashOut.isNotBlank())
            assertTrue("approvalCashOutLimitLabel blank for $code", s.approvalCashOutLimitLabel.isNotBlank())
            assertTrue("recordCashInButton blank for $code", s.recordCashInButton.isNotBlank())
            assertTrue("recordCashOutButton blank for $code", s.recordCashOutButton.isNotBlank())
            assertTrue("auditFilterCashMovements blank for $code", s.auditFilterCashMovements.isNotBlank())
            if (code != "en") {
                assertFalse("cashMovementsTitle not localized for $code", s.cashMovementsTitle == en.cashMovementsTitle)
                assertFalse("requireApprovalCashOut not localized for $code", s.requireApprovalCashOut == en.requireApprovalCashOut)
            }
        }
    }
}
