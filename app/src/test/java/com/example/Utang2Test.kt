package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.CreditLimitCheckResult
import com.example.data.model.CreditStatus
import com.example.data.model.LedgerEntryType
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import com.example.data.repository.PosRepository
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import com.example.util.ExportHelper
import com.example.util.SmsHelper
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Utang2Test {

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

    private fun makeCreditSale(
        id: String,
        receipt: String,
        amount: Double,
        customerName: String = "Juan Dela Cruz",
        customerPhone: String = "+63 917 555 0101",
        timestampMs: Long = 1_750_000_000_000L,
        dueDateMs: Long? = null,
        creditPaid: Double = 0.0,
        creditStatus: String = CreditStatus.UNPAID.name,
        refundedAmount: Double = 0.0
    ): SaleEntity = SaleEntity(
        id = id,
        receiptNumber = receipt,
        itemsJson = SaleLineItem.listToJsonString(
            listOf(SaleLineItem("p1", "Rice 5kg", "Pack", 1.0, amount, 0.0, unitCost = amount * 0.7))
        ),
        subtotal = amount,
        itemDiscountsTotal = 0.0,
        orderDiscountType = "NONE",
        orderDiscountValue = 0.0,
        orderDiscountAmount = 0.0,
        vatRate = 0.0,
        vatAmount = 0.0,
        total = amount,
        paymentMethod = "CREDIT",
        cashPaid = 0.0,
        cardPaid = 0.0,
        creditAmount = amount,
        creditStatus = creditStatus,
        customerName = customerName,
        customerPhone = customerPhone,
        cashierName = "Admin",
        status = if (refundedAmount > 0.0) "PARTIAL_REFUND" else "COMPLETED",
        refundedAmount = refundedAmount,
        timestampMs = timestampMs,
        totalCost = amount * 0.7,
        creditDueDateEpochMs = dueDateMs,
        creditPaidAmount = creditPaid
    )

    @Test
    fun partialPayments_updateRemainingBalance_logHistory_andAutoMarkPaidWhenZero() = runTest {
        val sale = makeCreditSale("s_part_1", "INV-P1", 100.0)
        repository.saveSaleAndDeductStock(sale)

        // First partial payment (40 cash)
        val p1 = repository.recordCreditPayment("s_part_1", 40.0, paidViaCard = false, cashierName = "Admin", notes = "1st installment")
        assertTrue(p1.isSuccess)
        val afterP1 = db.dao().getSaleById("s_part_1")!!
        assertEquals(CreditStatus.UNPAID.name, afterP1.creditStatus)
        assertEquals(40.0, afterP1.creditPaidAmount, 0.001)
        assertEquals(60.0, afterP1.remainingCreditBalance, 0.001)
        assertEquals(40.0, afterP1.cashPaid, 0.001)

        // Second partial payment (overpayment 80 -> capped to remaining 60 card)
        val p2 = repository.recordCreditPayment("s_part_1", 80.0, paidViaCard = true, cashierName = "Cashier", notes = "Final balance")
        assertTrue(p2.isSuccess)
        assertEquals(60.0, p2.getOrThrow().second.amount, 0.001)

        val afterP2 = db.dao().getSaleById("s_part_1")!!
        assertEquals(CreditStatus.PAID.name, afterP2.creditStatus)
        assertEquals(100.0, afterP2.creditPaidAmount, 0.001)
        assertEquals(0.0, afterP2.remainingCreditBalance, 0.001)
        assertEquals(60.0, afterP2.cardPaid, 0.001)

        val history = db.dao().getCreditPaymentsForSaleOnce("s_part_1")
        assertEquals(2, history.size)
        assertEquals(100.0, history.sumOf { it.amount }, 0.001)

        // Reject payment after already paid
        val p3 = repository.recordCreditPayment("s_part_1", 10.0, paidViaCard = false)
        assertTrue(p3.isFailure)
    }

    @Test
    fun recordCustomerPayment_allocatesFifoAcrossOldestAndOverdueSales() = runTest {
        val t1 = 1_750_000_000_000L
        val s1 = makeCreditSale("s_fifo_1", "INV-F1", 50.0, timestampMs = t1, dueDateMs = t1 + 3 * PosCalculations.MILLIS_PER_DAY)
        val s2 = makeCreditSale("s_fifo_2", "INV-F2", 80.0, timestampMs = t1 + 10_000L, dueDateMs = t1 + 15 * PosCalculations.MILLIS_PER_DAY)
        repository.saveSaleAndDeductStock(s1)
        repository.saveSaleAndDeductStock(s2)

        val custKey = PosCalculations.normalizeCustomerKey("Juan Dela Cruz", "+63 917 555 0101")
        val res = repository.recordCustomerPayment(custKey, 75.0, paidViaCard = false, cashierName = "Admin", notes = "Lump sum")
        assertTrue(res.isSuccess)
        assertEquals(75.0, res.getOrThrow(), 0.001)

        val afterS1 = db.dao().getSaleById("s_fifo_1")!!
        val afterS2 = db.dao().getSaleById("s_fifo_2")!!
        assertEquals(CreditStatus.PAID.name, afterS1.creditStatus)
        assertEquals(0.0, afterS1.remainingCreditBalance, 0.001)
        assertEquals(CreditStatus.UNPAID.name, afterS2.creditStatus)
        assertEquals(25.0, afterS2.creditPaidAmount, 0.001)
        assertEquals(55.0, afterS2.remainingCreditBalance, 0.001)
    }

    @Test
    fun customerLedgerEntries_computeExactChronologicalRunningBalanceIncludingLegacyCredits() {
        val t0 = 1_750_000_000_000L
        val custKey = PosCalculations.normalizeCustomerKey("Ana Reyes", "09171234567")

        val sale1 = makeCreditSale("s1", "INV-1", 100.0, "Ana Reyes", "0917-123-4567", timestampMs = t0)
            .copy(creditPaidAmount = 30.0)
        val sale2 = makeCreditSale("s2", "INV-2", 60.0, "ANA REYES", "09171234567", timestampMs = t0 + 5_000L, refundedAmount = 10.0)
        // Legacy paid credit from before Utang 2.0 (no CreditPaymentEntity rows)
        val legacyPaidSale = makeCreditSale(
            "s_legacy", "INV-0", 40.0, "Ana Reyes", "09171234567",
            timestampMs = t0 - 10_000L, creditStatus = CreditStatus.PAID.name
        )
        val pay1 = CreditPaymentEntity(
            id = "p1", saleId = "s1", customerKey = custKey, customerName = "Ana Reyes",
            customerPhone = "09171234567", amount = 30.0, paymentMethod = "CASH",
            cashierName = "Admin", timestampMs = t0 + 2_000L
        )

        val entries = PosCalculations.buildCustomerLedgerEntries(
            customerKey = custKey,
            sales = listOf(sale1, sale2, legacyPaidSale),
            payments = listOf(pay1),
            nowMs = t0 + 100_000L
        )

        // Expected timeline:
        // 1) legacy sale +40 -> bal 40
        // 2) legacy settled -40 -> bal 0
        // 3) sale1 +100 -> bal 100
        // 4) pay1 -30 -> bal 70
        // 5) sale2 +60 -> bal 130
        // 6) refund on sale2 -10 -> bal 120
        assertEquals(6, entries.size)
        assertEquals(40.0, entries[0].runningBalance, 0.001)
        assertEquals(0.0, entries[1].runningBalance, 0.001)
        assertEquals(100.0, entries[2].runningBalance, 0.001)
        assertEquals(70.0, entries[3].runningBalance, 0.001)
        assertEquals(LedgerEntryType.PAYMENT, entries[3].type)
        assertEquals(130.0, entries[4].runningBalance, 0.001)
        assertEquals(120.0, entries[5].runningBalance, 0.001)
        assertEquals(LedgerEntryType.REFUND, entries[5].type)
    }

    @Test
    fun creditLimitEvaluation_returnsOkWarningAndBlockedAccurately() {
        // No limit -> Ok
        assertEquals(CreditLimitCheckResult.Ok, PosCalculations.evaluateCreditLimit(200.0, 100.0, null, true))
        // Within limit -> Ok
        assertEquals(CreditLimitCheckResult.Ok, PosCalculations.evaluateCreditLimit(50.0, 50.0, 100.0, true))
        // Exceeded with block=false -> Warning
        val warn = PosCalculations.evaluateCreditLimit(80.0, 40.0, 100.0, blockWhenExceeded = false)
        assertTrue(warn is CreditLimitCheckResult.Warning)
        assertEquals(120.0, (warn as CreditLimitCheckResult.Warning).projectedBalance, 0.001)
        assertEquals(20.0, warn.exceededBy, 0.001)
        // Exceeded with block=true -> Blocked
        val blocked = PosCalculations.evaluateCreditLimit(80.0, 40.0, 100.0, blockWhenExceeded = true)
        assertTrue(blocked is CreditLimitCheckResult.Blocked)
        assertEquals(20.0, (blocked as CreditLimitCheckResult.Blocked).exceededBy, 0.001)
    }

    @Test
    fun overdueDetection_andSmsReminders_includeDueDateAndOverdueTag() {
        val now = 1_760_000_000_000L
        val pastDue = now - 3 * PosCalculations.MILLIS_PER_DAY
        val futureDue = now + 5 * PosCalculations.MILLIS_PER_DAY

        val overdueSale = makeCreditSale("s_ov", "INV-OV", 150.0, dueDateMs = pastDue, creditPaid = 50.0)
        val notOverdueSale = makeCreditSale("s_ok", "INV-OK", 90.0, dueDateMs = futureDue)

        assertTrue(overdueSale.isCreditOverdue(now))
        assertFalse(notOverdueSale.isCreditOverdue(now))

        val settings = StoreSettingsEntity(storeName = "Sari-Sari Mart", currencyCode = "PHP")
        val saleSms = SmsHelper.buildCreditNoticeForSale(settings, overdueSale, nowMs = now)
        assertTrue(saleSms.contains("100.00"))
        assertTrue(saleSms.contains("OVERDUE"))

        val custSms = SmsHelper.buildOverdueCustomerReminder(
            settings = settings,
            customerName = "Juan Dela Cruz",
            unpaidBalance = 190.0,
            overdueAmount = 100.0,
            earliestDueDateMs = pastDue
        )
        assertTrue(custSms.contains("Juan Dela Cruz"))
        assertTrue(custSms.contains("190.00"))
        assertTrue(custSms.contains("100.00"))
        assertTrue(custSms.contains("overdue"))
    }

    @Test
    fun customerLedgerExport_writesValidCsvAndStructuredTableData() {
        val t0 = 1_750_000_000_000L
        val custKey = PosCalculations.normalizeCustomerKey("Maria", "09181112222")
        val s1 = makeCreditSale("s1", "INV-E1", 200.0, "Maria", "09181112222", timestampMs = t0, dueDateMs = t0 - 86_400_000L)
        val p1 = CreditPaymentEntity("p1", "s1", custKey, "Maria", "09181112222", 75.0, "CASH", "Admin", "Partial", t0 + 1000L)
        val entries = PosCalculations.buildCustomerLedgerEntries(custKey, listOf(s1), listOf(p1), nowMs = t0 + 2000L)

        val (headers, rows) = ExportHelper.customerLedgerTableData(entries, "PHP")
        assertEquals(listOf("Date", "Type", "Ref", "Details", "Charge", "Payment", "Balance"), headers)
        assertEquals(2, rows.size)
        assertEquals("CREDIT (OVERDUE)", rows[0][1])
        assertEquals("₱200.00", rows[0][4])
        assertEquals("₱200.00", rows[0][6])
        assertEquals("PAYMENT", rows[1][1])
        assertEquals("₱75.00", rows[1][5])
        assertEquals("₱125.00", rows[1][6])

        val csv = ExportHelper.writeCsvFile(context, "test_ledger.csv", headers, rows)
        val csvContent = csv.readText()
        assertTrue(csv.exists() && csvContent.contains("INV-E1") && csvContent.contains("CREDIT (OVERDUE)"))
    }

    @Test
    fun allFiveLanguages_haveLocalizedUtang2Strings() {
        for (lang in SupportedLocales.languages) {
            val s = Translations.forCode(lang.code)
            assertTrue("utangLedger blank for ${lang.code}", s.utangLedger.isNotBlank())
            assertTrue("recordPayment blank for ${lang.code}", s.recordPayment.isNotBlank())
            assertTrue("paymentHistory blank for ${lang.code}", s.paymentHistory.isNotBlank())
            assertTrue("dueDateOptional blank for ${lang.code}", s.dueDateOptional.isNotBlank())
            assertTrue("overdue blank for ${lang.code}", s.overdue.isNotBlank())
            assertTrue("creditLimitLabel blank for ${lang.code}", s.creditLimitLabel.isNotBlank())
            assertTrue("blockWhenExceededLabel blank for ${lang.code}", s.blockWhenExceededLabel.isNotBlank())
            assertTrue("runningBalance blank for ${lang.code}", s.runningBalance.isNotBlank())
            assertTrue("sendOverdueReminder blank for ${lang.code}", s.sendOverdueReminder.isNotBlank())
            assertTrue("exportLedgerCsv blank for ${lang.code}", s.exportLedgerCsv.isNotBlank())
            assertTrue("exportLedgerPdf blank for ${lang.code}", s.exportLedgerPdf.isNotBlank())
            assertTrue("balanceDue blank for ${lang.code}", s.balanceDue.isNotBlank())
        }
    }

    @Test
    fun buildCustomerLedgerAccounts_mergesProfileLimitAndOverdueState() {
        val now = 1_760_000_000_000L
        val custKey = PosCalculations.normalizeCustomerKey("Pedro", "+63 917 888 9999")
        val sale = makeCreditSale(
            "s_acct", "INV-A1", 300.0, "Pedro", "639178889999",
            timestampMs = now - 5 * PosCalculations.MILLIS_PER_DAY,
            dueDateMs = now - PosCalculations.MILLIS_PER_DAY,
            creditPaid = 100.0
        )
        val profile = CreditCustomerEntity(
            customerKey = custKey,
            name = "Pedro Santos",
            phone = "+63 917 888 9999",
            creditLimit = 500.0,
            blockWhenExceeded = true,
            updatedAtMs = now
        )
        val accounts = PosCalculations.buildCustomerLedgerAccounts(
            sales = listOf(sale),
            payments = emptyList(),
            profiles = listOf(profile),
            nowMs = now
        )
        assertEquals(1, accounts.size)
        val acct = accounts.first()
        assertEquals("Pedro Santos", acct.customerName)
        assertEquals(200.0, acct.currentBalance, 0.001)
        assertEquals(500.0, acct.creditLimit!!, 0.001)
        assertTrue(acct.blockWhenExceeded)
        assertTrue(acct.isOverdue)
        assertEquals(200.0, acct.overdueAmount, 0.001)
    }
}
