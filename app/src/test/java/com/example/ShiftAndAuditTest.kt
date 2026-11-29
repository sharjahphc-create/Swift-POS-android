package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AuditLogEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.AuditActionType
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import com.example.data.model.ShiftStatus
import com.example.data.repository.PosRepository
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import com.example.util.EscPosPrinter
import com.example.util.ExportHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShiftAndAuditTest {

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
    fun openAndCloseShift_preventsDuplicateOpen_andComputesExpectedCashAndVariance() = runTest {
        val opened = repository.openShift(openingCash = 500.0, staffName = "Maria", notes = "Morning float")
        assertTrue(opened.isSuccess)
        val shift = opened.getOrThrow()
        assertEquals(ShiftStatus.OPEN.name, shift.status)
        assertEquals(500.0, shift.openingCash, 0.001)

        // Opening a second shift while one is open must fail
        val duplicate = repository.openShift(openingCash = 200.0, staffName = "Admin")
        assertTrue(duplicate.isFailure)

        // Cash sale of 150.00 during shift
        val cashSale = SaleEntity(
            id = "sale_shift_1",
            receiptNumber = "INV-SH-1",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("p1", "Coffee", "Pack", 3.0, 50.0, 0.0))
            ),
            subtotal = 150.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 150.0,
            paymentMethod = "CASH",
            cashPaid = 150.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = "Maria",
            status = "COMPLETED",
            timestampMs = System.currentTimeMillis()
        )
        repository.saveSaleAndDeductStock(cashSale)

        // Credit sale of 100.00 followed by 40.00 partial cash payment inside the SAME shift
        // (Must NOT double-count the 40.00 cash!)
        val creditSale = SaleEntity(
            id = "sale_shift_2",
            receiptNumber = "INV-SH-2",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("p2", "Rice", "Kg", 2.0, 50.0, 0.0))
            ),
            subtotal = 100.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 100.0,
            paymentMethod = "CREDIT",
            cashPaid = 0.0,
            cardPaid = 0.0,
            creditAmount = 100.0,
            creditStatus = "UNPAID",
            customerName = "Juan",
            customerPhone = "09171234567",
            cashierName = "Maria",
            status = "COMPLETED",
            timestampMs = System.currentTimeMillis()
        )
        repository.saveSaleAndDeductStock(creditSale)
        val payRes = repository.recordCreditPayment(
            saleId = creditSale.id,
            amount = 40.0,
            paidViaCard = false,
            cashierName = "Maria"
        )
        assertTrue(payRes.isSuccess)

        // Expected cash = 500 (opening) + 150 (cash sale) + 40 (utang cash payment) = 690.00
        // Counted cash = 685.00 -> Variance = -5.00 (SHORT)
        val closedRes = repository.closeShift(
            shiftId = shift.id,
            countedCash = 685.0,
            staffName = "Maria",
            notes = "Short 5 coins"
        )
        assertTrue(closedRes.isSuccess)
        val (closedShift, zReport) = closedRes.getOrThrow()

        assertEquals(ShiftStatus.CLOSED.name, closedShift.status)
        assertEquals(690.0, zReport.expectedCash, 0.001)
        assertEquals(685.0, zReport.countedCash!!, 0.001)
        assertEquals(-5.0, zReport.variance!!, 0.001)
        assertEquals(150.0, zReport.cashSalesCollected, 0.001)
        assertEquals(40.0, zReport.utangCashCollected, 0.001)
        assertEquals(100.0, zReport.creditSalesIssued, 0.001)
        assertEquals(2, zReport.salesCount)

        // Verify SHIFT_OPEN and SHIFT_CLOSE audit logs were recorded
        val logs = repository.auditLogs.first()
        assertTrue(logs.any { it.actionType == AuditActionType.SHIFT_OPEN.name && it.cashierName == "Maria" })
        assertTrue(logs.any { it.actionType == AuditActionType.SHIFT_CLOSE.name && it.cashierName == "Maria" })
    }

    @Test
    fun zReportCalculation_subtractsCashRefundsAndCountsVoidsAndOverVariance() {
        val t0 = 1_760_000_000_000L
        val shift = ShiftEntity(
            id = "shift_math_1",
            openedBy = "Admin",
            closedBy = "Admin",
            openedAtMs = t0,
            closedAtMs = t0 + 3_600_000L,
            openingCash = 1000.0,
            expectedCash = null,
            countedCash = 1175.0,
            variance = null,
            status = ShiftStatus.OPEN.name
        )
        val sales = listOf(
            // Cash sale 200 with 50 refunded -> net cash from sale = 150
            SaleEntity(
                id = "s1",
                receiptNumber = "INV-1",
                itemsJson = "[]",
                subtotal = 200.0,
                itemDiscountsTotal = 10.0,
                orderDiscountType = "FIXED",
                orderDiscountValue = 5.0,
                orderDiscountAmount = 5.0,
                vatRate = 5.0,
                vatAmount = 9.52,
                total = 200.0,
                paymentMethod = "CASH",
                cashPaid = 200.0,
                cardPaid = 0.0,
                creditAmount = 0.0,
                creditStatus = "NONE",
                cashierName = "Admin",
                status = "PARTIAL_REFUND",
                refundedAmount = 50.0,
                timestampMs = t0 + 60_000L
            ),
            // Card sale 300 (does not affect cash drawer)
            SaleEntity(
                id = "s2",
                receiptNumber = "INV-2",
                itemsJson = "[]",
                subtotal = 300.0,
                itemDiscountsTotal = 0.0,
                orderDiscountType = "NONE",
                orderDiscountValue = 0.0,
                orderDiscountAmount = 0.0,
                vatRate = 5.0,
                vatAmount = 14.29,
                total = 300.0,
                paymentMethod = "CARD",
                cashPaid = 0.0,
                cardPaid = 300.0,
                creditAmount = 0.0,
                creditStatus = "NONE",
                cashierName = "Admin",
                status = "COMPLETED",
                refundedAmount = 0.0,
                timestampMs = t0 + 120_000L
            ),
            // Sale OUTSIDE shift window must be ignored
            SaleEntity(
                id = "s_outside",
                receiptNumber = "INV-OUT",
                itemsJson = "[]",
                subtotal = 999.0,
                itemDiscountsTotal = 0.0,
                orderDiscountType = "NONE",
                orderDiscountValue = 0.0,
                orderDiscountAmount = 0.0,
                vatRate = 0.0,
                vatAmount = 0.0,
                total = 999.0,
                paymentMethod = "CASH",
                cashPaid = 999.0,
                cardPaid = 0.0,
                creditAmount = 0.0,
                creditStatus = "NONE",
                cashierName = "Admin",
                status = "COMPLETED",
                timestampMs = t0 - 10_000L
            )
        )
        val payments = listOf(
            CreditPaymentEntity("cp_old", "s_old", "ph:123456", "Ben", "123456", 20.0, "CASH", "Admin", null, t0 + 180_000L),
            CreditPaymentEntity("cp_card", "s_old", "ph:123456", "Ben", "123456", 30.0, "CARD", "Admin", null, t0 + 190_000L)
        )
        val audits = listOf(
            AuditLogEntity("a1", AuditActionType.VOID.name, "cart_1", "Cart Voided", "2 items", -25.0, "Cashier", t0 + 200_000L),
            AuditLogEntity("a2", AuditActionType.VOID.name, "hold_1", "Held Order Voided", "Table 2", null, "Cashier", t0 + 210_000L)
        )

        val summary = PosCalculations.calculateZReportSummary(shift, sales, payments, audits, nowMs = t0 + 3_600_000L)
        assertEquals(2, summary.salesCount)
        assertEquals(2, summary.voidsCount)
        assertEquals(1, summary.refundsCount)
        assertEquals(500.0, summary.grossSales, 0.001)
        assertEquals(15.0, summary.discountsTotal, 0.001)
        assertEquals(50.0, summary.refundsTotal, 0.001)
        assertEquals(450.0, summary.netSales, 0.001)
        assertEquals(200.0, summary.cashSalesCollected, 0.001)
        assertEquals(300.0, summary.cardSalesCollected, 0.001)
        assertEquals(20.0, summary.utangCashCollected, 0.001)
        assertEquals(30.0, summary.utangCardCollected, 0.001)
        assertEquals(50.0, summary.cashRefunds, 0.001)
        // Expected cash = 1000 + 200 + 20 - 50 = 1170.00
        assertEquals(1170.0, summary.expectedCash, 0.001)
        // Counted 1175 -> OVER +5.00
        assertEquals(5.0, summary.variance!!, 0.001)
    }

    @Test
    fun auditLogging_tracksPriceEditStockAdjustRefundVoidAndDiscount() = runTest {
        val prod = ProductEntity(
            id = "prod_aud_1",
            name = "Sugar 1Kg",
            sku = "SUG-1",
            barcode = "111222333",
            category = "Grocery",
            price = 60.0,
            cost = 45.0,
            stock = 20.0,
            minStock = 5.0,
            unit = "Pack"
        )
        repository.saveProduct(prod, staffName = "Admin")
        // Initial create should NOT produce PRICE_EDIT; modifying price MUST produce PRICE_EDIT
        repository.saveProduct(prod.copy(price = 65.0), staffName = "Owner")

        // Stock adjustment
        val adjRes = repository.adjustStock("prod_aud_1", -3.0, "Damaged bag", "Cashier Ana")
        assertTrue(adjRes.isSuccess)

        // Sale + Refund
        val sale = SaleEntity(
            id = "sale_aud_1",
            receiptNumber = "INV-AUD-1",
            itemsJson = SaleLineItem.listToJsonString(
                listOf(SaleLineItem("prod_aud_1", "Sugar 1Kg", "Pack", 2.0, 65.0, 5.0))
            ),
            subtotal = 130.0,
            itemDiscountsTotal = 5.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 125.0,
            paymentMethod = "CASH",
            cashPaid = 125.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = "Cashier Ana",
            status = "COMPLETED"
        )
        repository.saveSaleAndDeductStock(sale)
        repository.logAuditEvent(
            actionType = AuditActionType.DISCOUNT,
            entityId = sale.id,
            summary = "Discount on INV-AUD-1",
            details = "Item disc: 5.00",
            amountDelta = -5.0,
            cashierName = "Cashier Ana"
        )
        repository.logAuditEvent(
            actionType = AuditActionType.VOID,
            entityId = "cart_99",
            summary = "Cart Voided (1 item)",
            details = "Sugar 1Kg x1",
            amountDelta = -65.0,
            cashierName = "Cashier Ana"
        )
        val refRes = repository.processRefund(sale.id, mapOf("prod_aud_1" to 1.0), 62.5, "Admin")
        assertTrue(refRes.isSuccess)

        val logs = repository.auditLogs.first()
        assertTrue(logs.any { it.actionType == AuditActionType.PRICE_EDIT.name && it.cashierName == "Owner" && it.details.contains("60.00 -> 65.00") })
        assertTrue(logs.any { it.actionType == AuditActionType.STOCK_ADJUST.name && it.cashierName == "Cashier Ana" && it.details.contains("Damaged bag") })
        assertTrue(logs.any { it.actionType == AuditActionType.REFUND.name && it.cashierName == "Admin" && it.summary.contains("INV-AUD-1") })
        assertTrue(logs.any { it.actionType == AuditActionType.DISCOUNT.name && it.cashierName == "Cashier Ana" })
        assertTrue(logs.any { it.actionType == AuditActionType.VOID.name && it.cashierName == "Cashier Ana" })

        val (auditHeaders, auditRows) = ExportHelper.auditLogTableData(logs, "PHP")
        assertEquals(7, auditHeaders.size)
        assertEquals(logs.size, auditRows.size)
    }

    @Test
    fun zReportEscPos58And80mm_andTableCsvExport_produceValidOutput() {
        val shift = ShiftEntity(
            id = "shift_print_01",
            openedBy = "Admin",
            closedBy = "Admin",
            openedAtMs = 1_760_000_000_000L,
            closedAtMs = 1_760_010_000_000L,
            openingCash = 500.0,
            expectedCash = 750.0,
            countedCash = 750.0,
            variance = 0.0,
            status = ShiftStatus.CLOSED.name,
            notes = "Balanced drawer"
        )
        val summary = PosCalculations.calculateZReportSummary(shift, emptyList(), emptyList(), emptyList(), nowMs = 1_760_010_000_000L)

        val bytes58 = EscPosPrinter.buildEscPosZReportBytes(
            summary,
            StoreSettingsEntity(storeName = "Al Noor Grocery", paperWidthMm = 58, currencyCode = "AED")
        )
        val text58 = String(bytes58, Charsets.UTF_8)
        assertTrue(text58.contains("Al Noor Grocery"))
        assertTrue(text58.contains("Z-REPORT"))
        assertTrue(text58.contains("EXACT"))
        assertTrue(text58.contains("Balanced drawer"))

        val bytes80 = EscPosPrinter.buildEscPosZReportBytes(
            summary,
            StoreSettingsEntity(storeName = "Al Noor Grocery", paperWidthMm = 80, currencyCode = "AED")
        )
        assertTrue(bytes80.size > bytes58.size)

        val (headers, rows) = ExportHelper.zReportTableData(summary, "AED")
        assertEquals(listOf("Metric", "Value"), headers)
        assertTrue(rows.any { it[0] == "Expected Cash" && it[1].contains("750.00") })
        assertTrue(rows.any { it[0] == "Cash Variance" && it[1].contains("EXACT") })

        val csvFile = ExportHelper.writeCsvFile(context, "test_zreport.csv", headers, rows)
        assertTrue(csvFile.exists() && csvFile.length() > 50)
        assertNotNull(csvFile.readText().takeIf { it.contains("Expected Cash") })
    }

    @Test
    fun allFiveLanguages_haveLocalizedShiftAndAuditStrings() {
        SupportedLocales.languages.forEach { lang ->
            val s = Translations.forCode(lang.code)
            assertTrue("Missing shiftAndDrawer for ${lang.code}", s.shiftAndDrawer.isNotBlank())
            assertTrue("Missing openShift for ${lang.code}", s.openShift.isNotBlank())
            assertTrue("Missing closeShift for ${lang.code}", s.closeShift.isNotBlank())
            assertTrue("Missing startingCash for ${lang.code}", s.startingCash.isNotBlank())
            assertTrue("Missing countedCash for ${lang.code}", s.countedCash.isNotBlank())
            assertTrue("Missing expectedCash for ${lang.code}", s.expectedCash.isNotBlank())
            assertTrue("Missing cashVariance for ${lang.code}", s.cashVariance.isNotBlank())
            assertTrue("Missing zReport for ${lang.code}", s.zReport.isNotBlank())
            assertTrue("Missing shiftOpen for ${lang.code}", s.shiftOpen.isNotBlank())
            assertTrue("Missing shiftClosed for ${lang.code}", s.shiftClosed.isNotBlank())
            assertTrue("Missing auditLog for ${lang.code}", s.auditLog.isNotBlank())
            assertTrue("Missing printZReport for ${lang.code}", s.printZReport.isNotBlank())
            assertTrue("Missing exportZReportPdf for ${lang.code}", s.exportZReportPdf.isNotBlank())
            assertTrue("Missing shiftHistory for ${lang.code}", s.shiftHistory.isNotBlank())
        }
    }
}
