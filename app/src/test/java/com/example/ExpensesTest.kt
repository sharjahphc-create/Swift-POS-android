package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ExpenseEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StaffEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.PaymentMethod
import com.example.data.model.SaleLineItem
import com.example.data.model.SaleStatus
import com.example.data.model.StaffRole
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.i18n.Translations
import com.example.util.ExpenseEngine
import com.example.util.ExportHelper
import com.example.util.LoginLockoutManager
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
import java.util.TimeZone
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpensesTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repo: PosRepository
    private val utc = TimeZone.getTimeZone("UTC")
    private val baseClockMs = 1_770_000_000_000L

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

    private fun utcDateMs(year: Int, month1Based: Int, day: Int, hour: Int = 10): Long {
        return Calendar.getInstance(utc).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month1Based - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun buildSale(
        id: String,
        timestampMs: Long,
        unitPrice: Double,
        costPrice: Double,
        qty: Double,
        refundedAmount: Double = 0.0
    ): SaleEntity {
        val lineNet = unitPrice * qty
        val item = SaleLineItem(
            productId = "p1",
            name = "Coffee",
            unit = "pcs",
            quantity = qty,
            unitPrice = unitPrice,
            discountAmount = 0.0,
            refundedQty = 0.0,
            unitCost = costPrice
        )
        return SaleEntity(
            id = id,
            receiptNumber = "INV-$id",
            itemsJson = SaleLineItem.listToJsonString(listOf(item)),
            subtotal = lineNet,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = lineNet,
            paymentMethod = PaymentMethod.CASH.name,
            cashPaid = lineNet,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = "Admin",
            status = SaleStatus.COMPLETED.name,
            refundedAmount = refundedAmount,
            timestampMs = timestampMs,
            totalCost = costPrice * qty
        )
    }

    // -------------------------------------------------------------------------
    // 1. Repository CRUD + Delete Tombstones
    // -------------------------------------------------------------------------

    @Test
    fun repository_crudAndDeleteTombstoneEnqueued() = runTest {
        val t1 = utcDateMs(2026, 3, 5)
        val savedRes = repo.saveExpense(
            ExpenseEntity(
                id = "",
                category = "  Rent  ",
                amount = 1500.456,
                note = "March shop lease",
                dateEpochMs = t1,
                paidBy = "Bank Transfer",
                updatedAtMs = t1
            ),
            nowMs = t1 + 100
        )
        assertTrue(savedRes.isSuccess)
        val saved = savedRes.getOrThrow()
        assertTrue(saved.id.startsWith("exp_"))
        assertEquals("Rent", saved.category)
        assertEquals(1500.46, saved.amount, 0.0001)

        // Validation rejects empty category or non-positive amount
        assertTrue(repo.saveExpense(saved.copy(category = "   ")).isFailure)
        assertTrue(repo.saveExpense(saved.copy(amount = 0.0)).isFailure)
        assertTrue(repo.saveExpense(saved.copy(amount = -20.0)).isFailure)

        // Edit existing expense
        val edited = repo.saveExpense(
            saved.copy(amount = 1600.0, note = "Updated lease"),
            nowMs = t1 + 500
        ).getOrThrow()
        assertEquals(saved.id, edited.id)
        assertEquals(1600.0, db.dao().getExpenseById(saved.id)!!.amount, 0.0001)
        assertEquals("Updated lease", db.dao().getExpenseById(saved.id)!!.note)

        // Delete creates tombstone in sync_queue and removes row
        repo.deleteExpense(saved.id)
        assertNull(db.dao().getExpenseById(saved.id))
        val snap = repo.buildLocalDriveSnapshot(nowMs = t1 + 1000)
        assertTrue(snap.deletedExpenseIds.containsKey(saved.id))
        assertTrue(snap.expenses.none { it.id == saved.id })
    }

    // -------------------------------------------------------------------------
    // 2. Month & Category Filtering + Monthly Totals
    // -------------------------------------------------------------------------

    @Test
    fun expenseEngine_filtersByMonthAndCategory_andComputesTotals() {
        val e1 = ExpenseEntity("e1", "Rent", 1200.0, "Jan rent", utcDateMs(2026, 1, 1), "Bank Transfer", 100L)
        val e2 = ExpenseEntity("e2", "Utilities", 180.50, "Jan power", utcDateMs(2026, 1, 12), "Cash", 200L)
        val e3 = ExpenseEntity("e3", "Utilities", 69.50, "Jan water", utcDateMs(2026, 1, 20), "Cash", 300L)
        val e4 = ExpenseEntity("e4", "Rent", 1200.0, "Feb rent", utcDateMs(2026, 2, 1), "Bank Transfer", 400L)
        val all = listOf(e1, e2, e3, e4)

        val janAll = ExpenseEngine.filterExpenses(all, monthKey = "2026-01", category = "ALL", timeZone = utc)
        assertEquals(3, janAll.size)
        assertEquals(1450.0, ExpenseEngine.totalAmount(janAll), 0.0001)
        // Sorted newest date first
        assertEquals("e3", janAll.first().id)

        val janUtilities = ExpenseEngine.filterExpenses(all, monthKey = "2026-01", category = "Utilities", timeZone = utc)
        assertEquals(2, janUtilities.size)
        assertEquals(250.0, ExpenseEngine.totalAmount(janUtilities), 0.0001)

        val febAll = ExpenseEngine.filterExpenses(all, monthKey = "2026-02", category = "ALL", timeZone = utc)
        assertEquals(1, febAll.size)
        assertEquals(1200.0, ExpenseEngine.totalAmount(febAll), 0.0001)

        val allRent = ExpenseEngine.filterExpenses(all, monthKey = "ALL", category = "Rent", timeZone = utc)
        assertEquals(2, allRent.size)
        assertEquals(2400.0, ExpenseEngine.totalAmount(allRent), 0.0001)

        assertEquals("2026-02", ExpenseEngine.shiftMonthKey("2026-01", 1))
        assertEquals("2025-12", ExpenseEngine.shiftMonthKey("2026-01", -1))
    }

    // -------------------------------------------------------------------------
    // 3. Recurring Monthly Expenses (Backfill, End-of-Month Clamping, Idempotency & Tombstones)
    // -------------------------------------------------------------------------

    @Test
    fun recurringMonthlyExpenses_generatesDeterministicOccurrences_clampsFeb28_andRespectsTombstones() {
        val jan31 = utcDateMs(2026, 1, 31, hour = 9)
        val template = ExpenseEntity(
            id = "exp_rent_tpl",
            category = "Rent",
            amount = 2000.0,
            note = "Monthly rent",
            dateEpochMs = jan31,
            paidBy = "Bank Transfer",
            updatedAtMs = jan31,
            isRecurringMonthly = true
        )

        // Advance clock to April 5, 2026 -> Feb 28 and Mar 31 have passed; Apr 30 has NOT arrived yet
        val apr5 = utcDateMs(2026, 4, 5, hour = 12)
        val generated = ExpenseEngine.generateMissingRecurringExpenses(
            existingExpenses = listOf(template),
            deletedExpenseIds = emptySet(),
            nowMs = apr5,
            timeZone = utc
        )
        assertEquals(2, generated.size)
        assertEquals(ExpenseEngine.recurringOccurrenceId("exp_rent_tpl", "2026-02"), generated[0].id)
        assertEquals(ExpenseEngine.recurringOccurrenceId("exp_rent_tpl", "2026-03"), generated[1].id)

        // Verify Feb 28 clamping (2026 is not a leap year)
        val febCal = Calendar.getInstance(utc).apply { timeInMillis = generated[0].dateEpochMs }
        assertEquals(2026, febCal.get(Calendar.YEAR))
        assertEquals(Calendar.FEBRUARY, febCal.get(Calendar.MONTH))
        assertEquals(28, febCal.get(Calendar.DAY_OF_MONTH))

        val marCal = Calendar.getInstance(utc).apply { timeInMillis = generated[1].dateEpochMs }
        assertEquals(Calendar.MARCH, marCal.get(Calendar.MONTH))
        assertEquals(31, marCal.get(Calendar.DAY_OF_MONTH))

        // Running again with already-generated rows produces ZERO duplicates
        val secondRun = ExpenseEngine.generateMissingRecurringExpenses(
            existingExpenses = listOf(template) + generated,
            deletedExpenseIds = emptySet(),
            nowMs = apr5,
            timeZone = utc
        )
        assertTrue(secondRun.isEmpty())

        // Deleting Feb occurrence and re-running with tombstone does NOT re-create Feb
        val deletedFebId = generated[0].id
        val thirdRun = ExpenseEngine.generateMissingRecurringExpenses(
            existingExpenses = listOf(template, generated[1]),
            deletedExpenseIds = setOf(deletedFebId),
            nowMs = apr5,
            timeZone = utc
        )
        assertTrue(thirdRun.isEmpty())
    }

    @Test
    fun repository_recurringExpense_persistsOccurrencesAndNeverRegeneratesDeletedOccurrence() = runTest {
        val jan10 = utcDateMs(2026, 1, 10)
        val mar15 = utcDateMs(2026, 3, 15)

        val saved = repo.saveExpense(
            ExpenseEntity(
                id = "exp_internet",
                category = "Utilities",
                amount = 100.0,
                note = "Fiber internet",
                dateEpochMs = jan10,
                paidBy = "Card",
                updatedAtMs = jan10,
                isRecurringMonthly = true
            ),
            nowMs = mar15
        ).getOrThrow()
        assertEquals("exp_internet", saved.id)

        val allAfterSave = repo.getAllExpensesOnce()
        // Original Jan + auto-generated Feb & Mar
        assertEquals(3, allAfterSave.size)
        val febId = ExpenseEngine.recurringOccurrenceId("exp_internet", "2026-02")
        val marId = ExpenseEngine.recurringOccurrenceId("exp_internet", "2026-03")
        assertTrue(allAfterSave.any { it.id == febId })
        assertTrue(allAfterSave.any { it.id == marId })

        // Delete Feb occurrence, then re-run ensureRecurringMonthlyExpenses
        repo.deleteExpense(febId)
        val regenerated = repo.ensureRecurringMonthlyExpenses(nowMs = mar15)
        assertTrue(regenerated.isEmpty())
        assertEquals(2, repo.getAllExpensesOnce().size)
        assertNull(db.dao().getExpenseById(febId))
    }

    // -------------------------------------------------------------------------
    // 4. Net Profit = Sales Profit Minus Expenses + Category Breakdown
    // -------------------------------------------------------------------------

    @Test
    fun netProfit_subtractsExpensesFromSalesProfit_andComputesCategoryBreakdown() {
        val now = utcDateMs(2026, 5, 10)
        // Sale 1: 10 units @ $20 selling, $12 cost -> revenue 200, gross profit 80
        // Sale 2: 5 units @ $40 selling, $24 cost -> revenue 200, gross profit 80
        // Total sales gross profit = 160.0, net revenue = 400.0
        val sales = listOf(
            buildSale("s1", now, unitPrice = 20.0, costPrice = 12.0, qty = 10.0),
            buildSale("s2", now, unitPrice = 40.0, costPrice = 24.0, qty = 5.0)
        )
        val expenses = listOf(
            ExpenseEntity("e1", "Rent", 60.0, "", now, "Bank Transfer", now),
            ExpenseEntity("e2", "Utilities", 25.0, "", now, "Cash", now),
            ExpenseEntity("e3", "Utilities", 15.0, "", now, "Cash", now)
        )

        val summary = ExpenseEngine.calculateNetProfit(sales, expenses)
        assertEquals(400.0, summary.netRevenue, 0.0001)
        assertEquals(160.0, summary.salesGrossProfit, 0.0001)
        assertEquals(100.0, summary.totalExpenses, 0.0001)
        assertEquals(60.0, summary.netProfit, 0.0001)
        assertEquals(15.0, summary.netMarginPercent, 0.0001)

        assertEquals(2, summary.expenseBreakdown.size)
        assertEquals("Rent", summary.expenseBreakdown[0].category)
        assertEquals(60.0, summary.expenseBreakdown[0].totalAmount, 0.0001)
        assertEquals(1, summary.expenseBreakdown[0].count)
        assertEquals(60.0, summary.expenseBreakdown[0].sharePercent, 0.0001)

        assertEquals("Utilities", summary.expenseBreakdown[1].category)
        assertEquals(40.0, summary.expenseBreakdown[1].totalAmount, 0.0001)
        assertEquals(2, summary.expenseBreakdown[1].count)
        assertEquals(40.0, summary.expenseBreakdown[1].sharePercent, 0.0001)

        // When expenses exceed sales profit, netProfit is negative (loss)
        val heavyExpenses = expenses + ExpenseEntity("e4", "Salaries", 200.0, "", now, "Cash", now)
        val lossSummary = ExpenseEngine.calculateNetProfit(sales, heavyExpenses)
        assertEquals(300.0, lossSummary.totalExpenses, 0.0001)
        assertEquals(-140.0, lossSummary.netProfit, 0.0001)
    }

    // -------------------------------------------------------------------------
    // 5. Room Migration 13 -> 14
    // -------------------------------------------------------------------------

    @Test
    fun migration13To14_createsExpensesTableAndIndex() {
        val dbName = "test_mig_13_14.db"
        context.deleteDatabase(dbName)
        val factory = FrameworkSQLiteOpenHelperFactory()
        val helper = factory.create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(13) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS store_settings (id INTEGER NOT NULL PRIMARY KEY)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqlDb = helper.writableDatabase
        SwiftPosDatabase.MIGRATION_13_14.migrate(sqlDb)

        // Verify insert & query on migrated expenses table
        sqlDb.execSQL(
            """
            INSERT INTO expenses (id, category, amount, note, dateEpochMs, paidBy, updatedAtMs, isRecurringMonthly, recurringParentId, recurringMonthKey)
            VALUES ('exp_m1', 'Rent', 950.0, 'Shop rent', 1770000000000, 'Cash', 1770000000001, 1, NULL, NULL)
            """.trimIndent()
        )
        sqlDb.query("SELECT id, category, amount, paidBy, isRecurringMonthly FROM expenses WHERE id = 'exp_m1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("exp_m1", cursor.getString(0))
            assertEquals("Rent", cursor.getString(1))
            assertEquals(950.0, cursor.getDouble(2), 0.0001)
            assertEquals("Cash", cursor.getString(3))
            assertEquals(1, cursor.getInt(4))
        }
        sqlDb.close()
        context.deleteDatabase(dbName)
    }

    // -------------------------------------------------------------------------
    // 6. Google Drive Sync v12: Latest updatedAtMs Wins, Tombstones, Backward Compatibility with v11
    // -------------------------------------------------------------------------

    @Test
    fun driveSync_mergesExpensesLatestWins_respectsTombstones_andStaysCompatibleWithV11() = runTest {
        val t0 = baseClockMs
        val localSnap = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = t0 + 10_000L,
            expenses = listOf(
                ExpenseEntity("exp_shared", "Rent", 1000.0, "Old amount", t0, "Cash", updatedAtMs = t0 + 1_000L),
                ExpenseEntity("exp_deleted_remote", "Supplies", 45.0, "Paper", t0, "Cash", updatedAtMs = t0 + 1_000L),
                ExpenseEntity("exp_revived", "Utilities", 80.0, "Edited after delete", t0, "Card", updatedAtMs = t0 + 9_000L)
            ),
            deletedExpenseIds = mapOf("exp_deleted_local" to (t0 + 5_000L))
        )
        val remoteSnap = DriveSnapshot(
            schemaVersion = GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION,
            updatedAtMs = t0 + 10_000L,
            expenses = listOf(
                ExpenseEntity("exp_shared", "Rent", 1150.0, "Newer rent", t0, "Bank Transfer", updatedAtMs = t0 + 6_000L, isRecurringMonthly = true),
                ExpenseEntity("exp_deleted_local", "Marketing", 60.0, "Flyers", t0, "Cash", updatedAtMs = t0 + 2_000L),
                ExpenseEntity("exp_remote_only", "Delivery", 30.0, "Courier", t0, "Cash", updatedAtMs = t0 + 3_000L)
            ),
            deletedExpenseIds = mapOf(
                "exp_deleted_remote" to (t0 + 4_000L),
                "exp_revived" to (t0 + 2_000L)
            )
        )

        val serialized = GoogleDriveSyncRepository.serializeSnapshot(remoteSnap)
        assertTrue(serialized.contains("\"schemaVersion\":${GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION}"))
        assertTrue(serialized.contains("\"expenses\""))
        assertTrue(serialized.contains("\"deletedExpenseIds\""))

        val parsedRemote = GoogleDriveSyncRepository.parseSnapshot(serialized)
        assertNotNull(parsedRemote)
        assertEquals(3, parsedRemote!!.expenses.size)
        assertEquals(2, parsedRemote.deletedExpenseIds.size)

        val merged = GoogleDriveSyncRepository.mergeSnapshots(localSnap, parsedRemote, nowMs = t0 + 12_000L)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, merged.schemaVersion)

        // exp_shared takes newer remote edit (1150.0, isRecurringMonthly = true)
        val shared = merged.expenses.first { it.id == "exp_shared" }
        assertEquals(1150.0, shared.amount, 0.0001)
        assertEquals("Bank Transfer", shared.paidBy)
        assertTrue(shared.isRecurringMonthly)

        // exp_deleted_remote & exp_deleted_local are removed by newer tombstones
        assertFalse(merged.expenses.any { it.id == "exp_deleted_remote" })
        assertFalse(merged.expenses.any { it.id == "exp_deleted_local" })
        assertTrue(merged.deletedExpenseIds.containsKey("exp_deleted_remote"))
        assertTrue(merged.deletedExpenseIds.containsKey("exp_deleted_local"))

        // exp_revived survives because edit (t0 + 9_000) is newer than tombstone (t0 + 2_000)
        assertTrue(merged.expenses.any { it.id == "exp_revived" })
        assertFalse(merged.deletedExpenseIds.containsKey("exp_revived"))

        // exp_remote_only is merged in
        assertTrue(merged.expenses.any { it.id == "exp_remote_only" })

        // Applying merged snapshot to repository persists merged rows and deletes tombstoned ones
        repo.saveExpense(ExpenseEntity("exp_deleted_remote", "Supplies", 45.0, "Local copy", t0, "Cash", t0), nowMs = t0)
        repo.applyMergedDriveSnapshot(merged, nowMs = t0 + 12_000L)
        assertNull(db.dao().getExpenseById("exp_deleted_remote"))
        assertEquals(1150.0, db.dao().getExpenseById("exp_shared")!!.amount, 0.0001)
        assertNotNull(db.dao().getExpenseById("exp_remote_only"))

        // Backward compatibility: legacy v11 snapshot JSON without expenses/deletedExpenseIds parses cleanly
        val legacyV11Json = """
            {
              "schemaVersion": 11,
              "updatedAtMs": $t0,
              "products": [],
              "batches": [],
              "sales": [],
              "staff": []
            }
        """.trimIndent()
        val parsedV11 = GoogleDriveSyncRepository.parseSnapshot(legacyV11Json)
        assertNotNull(parsedV11)
        assertEquals(11, parsedV11!!.schemaVersion)
        assertTrue(parsedV11.expenses.isEmpty())
        assertTrue(parsedV11.deletedExpenseIds.isEmpty())

        val mergedWithLegacy = GoogleDriveSyncRepository.mergeSnapshots(localSnap, parsedV11, nowMs = t0 + 15_000L)
        assertEquals(GoogleDriveSyncRepository.CURRENT_SCHEMA_VERSION, mergedWithLegacy.schemaVersion)
        assertEquals(3, mergedWithLegacy.expenses.size)
    }

    // -------------------------------------------------------------------------
    // 7. Admin-Only ViewModel Enforcement
    // -------------------------------------------------------------------------

    @Test
    fun viewModel_enforcesAdminOnlyForExpenseCreateEditDelete() = runTest {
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

        val vm = SwiftPosViewModel(
            repository = repo,
            driveSync = null,
            appContext = context,
            lockoutManager = LoginLockoutManager(context, clockMs = { baseClockMs })
        )
        advanceUntilIdle()

        // Log in as Cashier -> blocked from saving expense
        var loginRes: LoginAttemptResult? = null
        vm.loginWithStaffPin(cashier.id, "7391") { loginRes = it }
        advanceUntilIdle()
        assertTrue(loginRes is LoginAttemptResult.Success)

        var cashierSaveResult: Result<ExpenseEntity>? = null
        vm.saveExpense(
            ExpenseEntity("exp_blocked", "Rent", 500.0, "Blocked", baseClockMs, "Cash", baseClockMs)
        ) { cashierSaveResult = it }
        advanceUntilIdle()
        assertNotNull(cashierSaveResult)
        assertTrue(cashierSaveResult!!.isFailure)
        assertTrue(repo.getAllExpensesOnce().isEmpty())

        // Log in as Admin -> allowed to create & delete
        vm.lockRegister()
        vm.loginWithStaffPin(admin.id, "4829") { loginRes = it }
        advanceUntilIdle()
        assertTrue(loginRes is LoginAttemptResult.Success)

        var adminSaveResult: Result<ExpenseEntity>? = null
        vm.saveExpense(
            ExpenseEntity("exp_allowed", "Rent", 900.0, "Allowed", baseClockMs, "Bank Transfer", baseClockMs)
        ) { adminSaveResult = it }
        advanceUntilIdle()
        val savedByAdmin = checkNotNull(adminSaveResult).getOrThrow()
        assertEquals(1, repo.getAllExpensesOnce().size)

        // Switch back to Cashier -> blocked from deleting
        vm.lockRegister()
        vm.loginWithStaffPin(cashier.id, "7391") { loginRes = it }
        advanceUntilIdle()
        vm.deleteExpense(savedByAdmin)
        advanceUntilIdle()
        assertEquals(1, repo.getAllExpensesOnce().size)

        // Admin deletes successfully
        vm.lockRegister()
        vm.loginWithStaffPin(admin.id, "4829") { loginRes = it }
        advanceUntilIdle()
        vm.deleteExpense(savedByAdmin)
        advanceUntilIdle()
        assertTrue(repo.getAllExpensesOnce().isEmpty())
    }

    // -------------------------------------------------------------------------
    // 8. ExportHelper & Localized AppStrings Across All 5 Languages
    // -------------------------------------------------------------------------

    @Test
    fun exportHelperAndAppStrings_allFiveLanguagesHaveLocalizedExpenseStrings() {
        val (headers, rows) = ExportHelper.expensesTableData(
            expenses = listOf(
                ExpenseEntity("e1", "Rent", 1500.0, "Store lease", baseClockMs, "Bank Transfer", baseClockMs, isRecurringMonthly = true)
            ),
            currencyCode = "USD"
        )
        assertEquals(listOf("Date", "Category", "Amount (USD)", "Paid By", "Recurring", "Note"), headers)
        assertEquals(1, rows.size)
        assertEquals("Rent", rows[0][1])
        assertEquals("1500.00", rows[0][2])
        assertEquals("Monthly Template", rows[0][4])

        val locales = listOf("en", "ar", "tl", "hi", "ur")
        locales.forEach { code ->
            val s = Translations.forCode(code)
            assertTrue("expensesTitle blank for $code", s.expensesTitle.isNotBlank())
            assertTrue("addExpense blank for $code", s.addExpense.isNotBlank())
            assertTrue("editExpense blank for $code", s.editExpense.isNotBlank())
            assertTrue("deleteExpense blank for $code", s.deleteExpense.isNotBlank())
            assertTrue("recurringMonthlyLabel blank for $code", s.recurringMonthlyLabel.isNotBlank())
            assertTrue("monthlyTotalLabel blank for $code", s.monthlyTotalLabel.isNotBlank())
            assertTrue("netProfit blank for $code", s.netProfit.isNotBlank())
            assertTrue("totalExpenses blank for $code", s.totalExpenses.isNotBlank())
            assertTrue("salesProfit blank for $code", s.salesProfit.isNotBlank())
            assertTrue("expenseBreakdownTitle blank for $code", s.expenseBreakdownTitle.isNotBlank())
            assertTrue("manageExpensesButton blank for $code", s.manageExpensesButton.isNotBlank())
        }
        // Verify non-English languages have distinct translations
        val en = Translations.forCode("en")
        listOf("ar", "tl", "hi", "ur").forEach { code ->
            val localized = Translations.forCode(code)
            assertFalse("expensesTitle not translated for $code", localized.expensesTitle == en.expensesTitle)
            assertFalse("netProfit not translated for $code", localized.netProfit == en.netProfit)
        }
    }
}
