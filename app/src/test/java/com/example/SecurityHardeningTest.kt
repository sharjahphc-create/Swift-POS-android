package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.StaffEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import com.example.i18n.Translations
import com.example.util.LoginLockoutManager
import com.example.util.PinSecurity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.example.viewmodel.LoginAttemptResult
import com.example.viewmodel.SwiftPosViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
class SecurityHardeningTest {

    private lateinit var context: Context
    private lateinit var db: SwiftPosDatabase
    private lateinit var repository: PosRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("swiftpos_login_security", Context.MODE_PRIVATE).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(context, SwiftPosDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
        repository = PosRepository(db.dao(), driveSync = null)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun pinSecurity_saltedHashesDifferPerCallAndVerifyCorrectly() {
        val h1 = PinSecurity.hashPin("2468")
        val h2 = PinSecurity.hashPin("2468")

        assertTrue(PinSecurity.isHashedPin(h1))
        assertTrue(PinSecurity.isHashedPin(h2))
        assertNotEquals("Salted hashes for same PIN must use distinct random salts", h1, h2)
        assertFalse(h1.contains("2468"))

        assertTrue(PinSecurity.verifyPin("2468", h1))
        assertTrue(PinSecurity.verifyPin("2468", h2))
        assertFalse(PinSecurity.verifyPin("2469", h1))
        assertFalse(PinSecurity.verifyPin("2468", "2468"))
        assertFalse(PinSecurity.verifyPin("2468", "pbkdf2_sha256\$10\$zz\$zz"))

        assertTrue(PinSecurity.isDefaultPin("1234"))
        assertTrue(PinSecurity.isDefaultPin("0000"))
        assertFalse(PinSecurity.isDefaultPin("4321"))
    }

    @Test
    fun roomMigration9to10_hashesPlainPinsFlagsDefaultsAndDeduplicatesNames() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null) // in-memory SQLite DB
                .callback(object : SupportSQLiteOpenHelper.Callback(9) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `staff` (
                                `id` TEXT NOT NULL,
                                `name` TEXT NOT NULL,
                                `role` TEXT NOT NULL,
                                `pin` TEXT NOT NULL,
                                `createdAtMs` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL("INSERT INTO `staff` VALUES ('s1', 'Admin', 'ADMIN', '1234', 1000)")
                        db.execSQL("INSERT INTO `staff` VALUES ('s2', 'Cashier', 'CASHIER', '0000', 2000)")
                        db.execSQL("INSERT INTO `staff` VALUES ('s3', 'Elena', 'CASHIER', '4321', 3000)")
                        db.execSQL("INSERT INTO `staff` VALUES ('s4', 'admin', 'CASHIER', '7890', 4000)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        val supportDb = helper.writableDatabase
        try {
            SwiftPosDatabase.MIGRATION_9_10.migrate(supportDb)

            data class MigratedRow(val id: String, val name: String, val pinHash: String, val mustChangePin: Int)
            val rows = mutableListOf<MigratedRow>()
            supportDb.query("SELECT id, name, pinHash, mustChangePin FROM staff ORDER BY createdAtMs ASC").use { c ->
                while (c.moveToNext()) {
                    rows += MigratedRow(
                        id = c.getString(0),
                        name = c.getString(1),
                        pinHash = c.getString(2),
                        mustChangePin = c.getInt(3)
                    )
                }
            }

            assertEquals(4, rows.size)
            val s1 = rows.first { it.id == "s1" }
            val s2 = rows.first { it.id == "s2" }
            val s3 = rows.first { it.id == "s3" }
            val s4 = rows.first { it.id == "s4" }

            assertTrue(PinSecurity.isHashedPin(s1.pinHash))
            assertTrue(PinSecurity.verifyPin("1234", s1.pinHash))
            assertEquals(1, s1.mustChangePin)

            assertTrue(PinSecurity.isHashedPin(s2.pinHash))
            assertTrue(PinSecurity.verifyPin("0000", s2.pinHash))
            assertEquals(1, s2.mustChangePin)

            assertTrue(PinSecurity.isHashedPin(s3.pinHash))
            assertTrue(PinSecurity.verifyPin("4321", s3.pinHash))
            assertEquals(0, s3.mustChangePin)

            // Legacy case-insensitive duplicate name 'admin' was deduplicated to preserve unique index
            assertEquals("Admin", s1.name)
            assertEquals("admin (2)", s4.name)
            assertTrue(PinSecurity.verifyPin("7890", s4.pinHash))
            assertEquals(0, s4.mustChangePin)

            // Unique NOCASE index rejects case-insensitive duplicate inserts
            var threwConstraint = false
            try {
                supportDb.execSQL(
                    "INSERT INTO `staff` (id, name, role, pinHash, createdAtMs, mustChangePin) VALUES ('s5', 'ELENA', 'CASHIER', ?, 5000, 0)",
                    arrayOf(PinSecurity.hashPin("9876"))
                )
            } catch (_: SQLiteConstraintException) {
                threwConstraint = true
            }
            assertTrue("Expected unique case-insensitive staff name constraint", threwConstraint)
        } finally {
            supportDb.close()
            helper.close()
        }
    }

    @Test
    fun driveSync_serializesOnlyPinHashAndAcceptsLegacyPlainPinSnapshots() {
        val adminHash = PinSecurity.hashPin("8642")
        val snapshot = DriveSnapshot(
            schemaVersion = 10,
            updatedAtMs = 1_750_000_000_000L,
            staff = listOf(
                StaffEntity(
                    id = "staff_admin",
                    name = "Admin",
                    role = "ADMIN",
                    pinHash = adminHash,
                    createdAtMs = 1_000L,
                    mustChangePin = false
                )
            )
        )

        val serialized = GoogleDriveSyncRepository.serializeSnapshot(snapshot)
        assertTrue(serialized.contains("\"pinHash\""))
        assertFalse("Serialized Drive snapshot must not emit plaintext pin key", serialized.contains("\"pin\""))
        assertFalse("Serialized Drive snapshot must not leak plaintext PIN", serialized.contains("8642"))

        val roundTripped = GoogleDriveSyncRepository.parseSnapshot(serialized)
        assertNotNull(roundTripped)
        assertEquals(1, roundTripped!!.staff.size)
        assertEquals(adminHash, roundTripped.staff[0].pinHash)
        assertFalse(roundTripped.staff[0].mustChangePin)

        // Legacy v9 snapshot using plain "pin" field (including one default PIN and one custom PIN)
        val legacyJson = """
            {
              "schemaVersion": 9,
              "updatedAtMs": 1750000001000,
              "staff": [
                {"id": "staff_admin", "name": "Admin", "role": "ADMIN", "pin": "1234", "createdAtMs": 1000},
                {"id": "staff_elena", "name": "Elena", "role": "CASHIER", "pin": "7890", "createdAtMs": 2000}
              ],
              "products": [],
              "sales": []
            }
        """.trimIndent()

        val parsedLegacy = GoogleDriveSyncRepository.parseSnapshot(legacyJson)
        assertNotNull(parsedLegacy)
        assertEquals(2, parsedLegacy!!.staff.size)

        val legacyAdmin = parsedLegacy.staff.first { it.id == "staff_admin" }
        val legacyElena = parsedLegacy.staff.first { it.id == "staff_elena" }

        assertTrue(PinSecurity.isHashedPin(legacyAdmin.pinHash))
        assertTrue(PinSecurity.verifyPin("1234", legacyAdmin.pinHash))
        assertTrue("Legacy default PIN 1234 must require PIN change", legacyAdmin.mustChangePin)

        assertTrue(PinSecurity.isHashedPin(legacyElena.pinHash))
        assertTrue(PinSecurity.verifyPin("7890", legacyElena.pinHash))
        assertFalse("Legacy non-default PIN 7890 should not force change", legacyElena.mustChangePin)
    }

    @Test
    fun addStaff_rejectsDuplicateNamesCaseInsensitivelyAndRejectsDefaultPins() = runTest {
        repository.initializeDefaults()

        val first = repository.addStaff("Alice", "CASHIER", "2468")
        assertTrue(first.isSuccess)
        assertTrue(PinSecurity.isHashedPin(first.getOrThrow().pinHash))
        assertFalse(first.getOrThrow().mustChangePin)

        val duplicateExact = repository.addStaff("Alice", "CASHIER", "3579")
        assertTrue(duplicateExact.isFailure)

        val duplicateCase = repository.addStaff("aLiCe", "CASHIER", "3579")
        assertTrue(duplicateCase.isFailure)

        val defaultPin1234 = repository.addStaff("Bob", "CASHIER", "1234")
        assertTrue(defaultPin1234.isFailure)

        val defaultPin0000 = repository.addStaff("Cara", "CASHIER", "0000")
        assertTrue(defaultPin0000.isFailure)
    }

    @Test
    fun loginLockoutManager_locks30sAfter5FailuresDoublesEachTimeAndPersistsAcrossInstances() {
        var nowMs = 1_000_000L
        val prefs = context.getSharedPreferences("test_lockout_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val manager1 = LoginLockoutManager(prefs) { nowMs }

        // First 4 failures do not lock
        for (attempt in 1..4) {
            val state = manager1.recordFailedAttempt()
            assertEquals(attempt, state.failedAttempts)
            assertFalse(state.isLocked)
            assertEquals(5 - attempt, state.attemptsRemainingBeforeLockout)
        }

        // 5th failure locks for 30s
        val lock1 = manager1.recordFailedAttempt()
        assertEquals(5, lock1.failedAttempts)
        assertTrue(lock1.isLocked)
        assertEquals(30L, lock1.remainingSeconds)

        // New instance backed by same SharedPreferences sees persisted counter and active lockout
        nowMs += 10_000L
        val manager2 = LoginLockoutManager(prefs) { nowMs }
        val persistedState = manager2.currentState()
        assertEquals(5, persistedState.failedAttempts)
        assertTrue(persistedState.isLocked)
        assertEquals(20L, persistedState.remainingSeconds)

        // Advance past first lockout; 6th failure locks for 60s
        nowMs += 25_000L
        assertFalse(manager2.currentState().isLocked)
        val lock2 = manager2.recordFailedAttempt()
        assertEquals(6, lock2.failedAttempts)
        assertEquals(60L, lock2.remainingSeconds)

        // Advance past 60s; 7th failure locks for 120s
        nowMs += 61_000L
        val lock3 = manager2.recordFailedAttempt()
        assertEquals(7, lock3.failedAttempts)
        assertEquals(120L, lock3.remainingSeconds)

        // Advance past 120s; 8th failure locks for 240s
        nowMs += 121_000L
        val lock4 = manager2.recordFailedAttempt()
        assertEquals(8, lock4.failedAttempts)
        assertEquals(240L, lock4.remainingSeconds)

        // Success clears persisted counter and lockout
        nowMs += 241_000L
        val cleared = manager2.recordSuccess()
        assertEquals(0, cleared.failedAttempts)
        assertFalse(cleared.isLocked)

        val manager3 = LoginLockoutManager(prefs) { nowMs }
        assertEquals(0, manager3.currentState().failedAttempts)
        assertFalse(manager3.currentState().isLocked)
    }

    @Test
    fun viewModelLogin_forcesPinChangeOnDefaultPinAndEnforcesLockout() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val viewModelStore = ViewModelStore()
        try {
            var nowMs = 5_000_000L
            val prefs = context.getSharedPreferences("test_vm_lockout_prefs", Context.MODE_PRIVATE)
            prefs.edit().clear().commit()
            val lockoutManager = LoginLockoutManager(prefs) { nowMs }

            repository.initializeDefaults()
            val vm = ViewModelProvider(
                viewModelStore,
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        return SwiftPosViewModel(
                            repository = repository,
                            driveSync = null,
                            appContext = null,
                            lockoutManager = lockoutManager
                        ) as T
                    }
                }
            )[SwiftPosViewModel::class.java]

            suspend fun attemptLogin(staffId: String, pin: String): LoginAttemptResult {
                val deferred = CompletableDeferred<LoginAttemptResult>()
                vm.loginWithStaffPin(staffId, pin) { deferred.complete(it) }
                return withTimeout(5_000L) { deferred.await() }
            }

            suspend fun attemptForcedChange(staffId: String, newPin: String, confirmPin: String): Result<Unit> {
                val deferred = CompletableDeferred<Result<Unit>>()
                vm.completeForcedPinChange(staffId, newPin, confirmPin) { deferred.complete(it) }
                return withTimeout(5_000L) { deferred.await() }
            }

            // 1. Default PIN 1234 requires mandatory PIN change before entering register
            val firstLogin = attemptLogin("staff_admin", "1234")
            assertTrue(firstLogin is LoginAttemptResult.MustChangeDefaultPin)
            assertNull("Must not enter register until default PIN is changed", vm.currentStaff.value)
            assertEquals("staff_admin", vm.pendingPinChangeStaff.value?.id)

            // 2. Reject another default PIN during forced change
            val defaultReject = attemptForcedChange("staff_admin", "0000", "0000")
            assertTrue(defaultReject.isFailure)
            assertNull(vm.currentStaff.value)

            // 3. Accept a new non-default PIN and log in
            val accepted = attemptForcedChange("staff_admin", "7788", "7788")
            assertTrue(accepted.isSuccess)
            assertNull(vm.pendingPinChangeStaff.value)
            assertEquals("staff_admin", vm.currentStaff.value?.id)
            assertFalse(vm.currentStaff.value!!.mustChangePin)

            // 4. Lock register and verify 5 failed PIN attempts lock login for 30s
            vm.lockRegister()
            assertNull(vm.currentStaff.value)

            repeat(4) {
                val bad = attemptLogin("staff_admin", "9999")
                assertTrue(bad is LoginAttemptResult.InvalidPin)
            }

            val locked = attemptLogin("staff_admin", "9999")
            assertTrue(locked is LoginAttemptResult.LockedOut)
            assertEquals(30L, (locked as LoginAttemptResult.LockedOut).remainingSeconds)

            // Even the correct PIN is blocked while locked out
            val blockedValid = attemptLogin("staff_admin", "7788")
            assertTrue(blockedValid is LoginAttemptResult.LockedOut)
            assertNull(vm.currentStaff.value)

            // Once lockout expires, correct new PIN succeeds directly without forced change
            nowMs += 31_000L
            vm.refreshLoginLockout()
            val unlocked = attemptLogin("staff_admin", "7788")
            assertEquals(LoginAttemptResult.Success, unlocked)
            assertEquals("staff_admin", vm.currentStaff.value?.id)
        } finally {
            viewModelStore.clear()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun manifestAllowBackupIsDisabled_andAllFiveLanguagesHaveSecurityStrings() {
        val flags = context.applicationInfo.flags
        assertEquals(
            "android:allowBackup must be false",
            0,
            flags and ApplicationInfo.FLAG_ALLOW_BACKUP
        )

        listOf("en", "ar", "tl", "hi", "ur").forEach { code ->
            val s = Translations.forCode(code)
            assertTrue("$code selectStaffTitle", s.selectStaffTitle.isNotBlank())
            assertTrue("$code changeStaffButton", s.changeStaffButton.isNotBlank())
            assertTrue("$code unlockRegister", s.unlockRegister.isNotBlank())
            assertTrue("$code loginLockedPrefix", s.loginLockedPrefix.isNotBlank())
            assertTrue("$code attemptsRemainingPrefix", s.attemptsRemainingPrefix.isNotBlank())
            assertTrue("$code forcePinChangeTitle", s.forcePinChangeTitle.isNotBlank())
            assertTrue("$code forcePinChangeMessage", s.forcePinChangeMessage.isNotBlank())
            assertTrue("$code newPinLabel", s.newPinLabel.isNotBlank())
            assertTrue("$code confirmNewPinLabel", s.confirmNewPinLabel.isNotBlank())
            assertTrue("$code saveNewPinButton", s.saveNewPinButton.isNotBlank())
            assertTrue("$code defaultPinNotAllowed", s.defaultPinNotAllowed.isNotBlank())
            assertTrue("$code duplicateStaffNameError", s.duplicateStaffNameError.isNotBlank())
        }
    }
}
