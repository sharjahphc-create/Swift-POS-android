package com.example

import android.graphics.Bitmap
import android.graphics.Color
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.model.QrWalletConfig
import com.example.data.model.SaleLineItem
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import com.example.util.EscPosPrinter
import com.example.util.QrImageCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QrWalletPaymentTest {

    @Test
    fun qrWalletConfig_roundTripAndCapAtMaxWallets() {
        val input = (1..12).map { i ->
            QrWalletConfig(
                id = "qr_$i",
                name = "Wallet $i",
                accountNote = "0917-000-000$i",
                imageBase64 = "BASE64_PAYLOAD_$i",
                updatedAtMs = 1_766_000_000_000L + i
            )
        }
        val json = QrWalletConfig.toJsonString(input)
        val parsed = QrWalletConfig.parseListJson(json)

        assertEquals(QrWalletConfig.MAX_WALLETS, parsed.size)
        assertEquals("Wallet 1", parsed.first().name)
        assertEquals("0917-000-0001", parsed.first().accountNote)
        assertEquals("BASE64_PAYLOAD_1", parsed.first().imageBase64)
    }

    @Test
    fun qrWalletConfig_handlesCorruptJsonAndBlankEntriesSafely() {
        assertTrue(QrWalletConfig.parseListJson("{corrupt").isEmpty())
        assertTrue(QrWalletConfig.parseListJson("").isEmpty())
        assertTrue(QrWalletConfig.parseListJson(null).isEmpty())

        val partialJson = """
            [
              {"id":"qr_ok","name":"GCash","accountNote":"Juan","imageBase64":"ABC123","updatedAtMs":1000},
              {"id":"qr_no_img","name":"Maya","imageBase64":""},
              {"id":"qr_no_name","name":"","imageBase64":"XYZ"}
            ]
        """.trimIndent()
        val parsed = QrWalletConfig.parseListJson(partialJson)
        assertEquals(1, parsed.size)
        assertEquals("GCash", parsed[0].name)
    }

    @Test
    fun qrImageCodec_compressesDownscalesAndDecodesBitmap() {
        val largeBitmap = Bitmap.createBitmap(1024, 512, Bitmap.Config.ARGB_8888)
        largeBitmap.eraseColor(Color.WHITE)

        val base64 = QrImageCodec.compressBitmapToBase64(largeBitmap, maxDimPx = 512, jpegQuality = 82)
        assertTrue(base64.isNotBlank())

        val decoded = QrImageCodec.decodeBase64ToBitmap(base64)
        assertNotNull(decoded)
        assertTrue(decoded!!.width <= 512)
        assertTrue(decoded.height <= 256)

        assertNull(QrImageCodec.decodeBase64ToBitmap(null))
        assertNull(QrImageCodec.decodeBase64ToBitmap(""))
        assertNull(QrImageCodec.decodeBase64ToBitmap("==="))
    }

    @Test
    fun zReportCalculation_tracksQrSalesSeparatelyFromCashDrawerExpectedCash() {
        val start = 1_766_000_000_000L
        val shift = ShiftEntity(
            id = "shift_qr_1",
            openedBy = "Maria",
            openedAtMs = start,
            openingCash = 500.0,
            status = "OPEN"
        )
        val itemsJson = SaleLineItem.listToJsonString(
            listOf(SaleLineItem("p1", "Coffee", "Cup", 1.0, 100.0, 0.0, 0.0, 40.0))
        )
        val cashSale = SaleEntity(
            id = "s_cash",
            receiptNumber = "INV-1",
            itemsJson = itemsJson,
            subtotal = 100.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 100.0,
            paymentMethod = PaymentMethod.CASH.name,
            cashPaid = 100.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            customerName = null,
            customerPhone = null,
            cashierName = "Maria",
            status = "COMPLETED",
            refundedAmount = 0.0,
            timestampMs = start + 10_000L,
            notes = null
        )
        val qrSale = cashSale.copy(
            id = "s_qr",
            receiptNumber = "INV-2",
            total = 250.0,
            subtotal = 250.0,
            paymentMethod = PaymentMethod.QR_EWALLET.name,
            cashPaid = 0.0,
            cardPaid = 0.0,
            qrPaid = 250.0,
            qrWalletName = "GCash",
            timestampMs = start + 20_000L
        )
        val qrFallbackSale = cashSale.copy(
            id = "s_qr_2",
            receiptNumber = "INV-3",
            total = 150.0,
            subtotal = 150.0,
            paymentMethod = PaymentMethod.QR_EWALLET.name,
            cashPaid = 0.0,
            cardPaid = 0.0,
            qrPaid = 0.0, // fallback to sale.total when qrPaid is 0
            qrWalletName = "Maya",
            timestampMs = start + 30_000L
        )

        val zReport = PosCalculations.calculateZReportSummary(
            shift = shift,
            sales = listOf(cashSale, qrSale, qrFallbackSale),
            creditPayments = emptyList(),
            auditLogs = emptyList()
        )

        assertEquals(3, zReport.salesCount)
        assertEquals(500.0, zReport.grossSales, 0.001)
        assertEquals(100.0, zReport.cashSalesCollected, 0.001)
        assertEquals(400.0, zReport.qrSalesCollected, 0.001)
        // Expected cash drawer must ONLY include openingCash (500) + cashSales (100) = 600, NOT QR sales!
        assertEquals(600.0, zReport.expectedCash, 0.001)

        // Verify ESC/POS receipt & Z-report include QR E-Wallet details
        val settings = StoreSettingsEntity(storeName = "Nena Store", currencyCode = "PHP", paperWidthMm = 58)
        val receiptText = String(EscPosPrinter.buildEscPosReceiptBytes(qrSale, settings), Charsets.UTF_8)
        assertTrue(receiptText.contains("GCash"))
        val zReportText = String(EscPosPrinter.buildEscPosZReportBytes(zReport, settings), Charsets.UTF_8)
        assertTrue(zReportText.contains("QR E-Wallet:"))
    }

    @Test
    fun allFiveLanguages_haveNonEmptyQrEwalletStrings() {
        SupportedLocales.languages.forEach { lang ->
            val s = Translations.forCode(lang.code)
            assertTrue("qrEwallet empty for ${lang.code}", s.qrEwallet.isNotBlank())
            assertTrue("qrWalletsSettings empty for ${lang.code}", s.qrWalletsSettings.isNotBlank())
            assertTrue("addQrWallet empty for ${lang.code}", s.addQrWallet.isNotBlank())
            assertTrue("showFullScreenQr empty for ${lang.code}", s.showFullScreenQr.isNotBlank())
            assertTrue("markAsPaid empty for ${lang.code}", s.markAsPaid.isNotBlank())
            assertTrue("scanToPay empty for ${lang.code}", s.scanToPay.isNotBlank())
            assertTrue("qrSales empty for ${lang.code}", s.qrSales.isNotBlank())
        }
    }
}
