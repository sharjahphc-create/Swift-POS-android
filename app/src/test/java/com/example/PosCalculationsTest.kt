package com.example

import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CartItem
import com.example.data.model.DiscountType
import com.example.data.model.PosCalculations
import com.example.data.model.ProductUnits
import com.example.data.model.SaleLineItem
import com.example.i18n.SupportedLocales
import com.example.util.ExportHelper
import com.example.util.SmsHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class PosCalculationsTest {

    @Test
    fun cartTotals_computesLineDiscountsOrderDiscountAndVatAccurately() {
        val items = listOf(
            CartItem(
                productId = "p1",
                name = "Milk 1L",
                sku = "M1",
                unit = "Bottle",
                unitPrice = 10.0,
                quantity = 2.0,
                discountType = DiscountType.PERCENT,
                discountValue = 10.0 // 20.0 -> -2.0 = 18.0
            ),
            CartItem(
                productId = "p2",
                name = "Rice",
                sku = "R1",
                unit = "Kg",
                unitPrice = 30.0,
                quantity = 1.0,
                discountType = DiscountType.FIXED,
                discountValue = 3.0 // 30.0 -> -3.0 = 27.0
            )
        )
        // Gross = 50.0, Item Discounts = 5.0, After Items = 45.0
        // Order discount 10% = 4.5, Taxable = 40.5, VAT 5% = 2.03, Total = 42.53
        val totals = PosCalculations.calculateCartTotals(
            items = items,
            orderDiscountType = DiscountType.PERCENT,
            orderDiscountValue = 10.0,
            vatPercent = 5.0
        )
        assertEquals(50.0, totals.grossSubtotal, 0.001)
        assertEquals(5.0, totals.itemDiscountsTotal, 0.001)
        assertEquals(4.5, totals.orderDiscountAmount, 0.001)
        assertEquals(40.5, totals.taxableAmount, 0.001)
        assertEquals(2.03, totals.vatAmount, 0.001)
        assertEquals(42.53, totals.grandTotal, 0.001)
        assertEquals(3, totals.totalItemCount)
    }

    @Test
    fun partialRefund_calculatesVatInclusiveAmountCorrectly() {
        val items = listOf(
            SaleLineItem(
                productId = "p1",
                name = "Eggs",
                unit = "Tray",
                quantity = 2.0,
                unitPrice = 20.0,
                discountAmount = 0.0
            )
        )
        val refund = PosCalculations.calculateRefundAmount(
            saleItems = items,
            refundQuantities = mapOf("p1" to 1.0),
            vatRate = 5.0
        )
        assertEquals(21.0, refund, 0.001)
    }

    @Test
    fun productUnits_resolvesStandardAndCustomOtherUnits() {
        assertEquals("Bottle", ProductUnits.resolveDisplayUnit("Bottle", ""))
        assertEquals("Dozen", ProductUnits.resolveDisplayUnit("Other", " Dozen "))
        assertEquals("Unit", ProductUnits.resolveDisplayUnit("Other", "   "))
    }

    @Test
    fun expiryDetection_identifiesExpiredAndWithin30Days() {
        val now = 1_700_000_000_000L
        val day = PosCalculations.MILLIS_PER_DAY
        assertTrue(PosCalculations.isExpired(now - day, now))
        assertTrue(PosCalculations.isExpiringWithin30Days(now - day, now))
        assertFalse(PosCalculations.isExpired(now + day * 10, now))
        assertTrue(PosCalculations.isExpiringWithin30Days(now + day * 10, now))
        assertFalse(PosCalculations.isExpiringWithin30Days(now + day * 45, now))
    }

    @Test
    fun csvParser_importsProductsWithUnitsAndExpiry() {
        val csv = """
            Name,SKU,Barcode,Category,Price,Cost,Stock,MinStock,Unit,Expiry
            "Fresh Milk",DRY-1,6291001,Dairy,7.50,5.00,12,4,Bottle,2026-12-30
            "Cane Sugar",GRC-2,6291002,Grocery,4.00,2.50,20,5,Kg,
        """.trimIndent()
        val parsed = ExportHelper.parseProductsCsv(ByteArrayInputStream(csv.toByteArray()))
        assertEquals(2, parsed.size)
        assertEquals("Fresh Milk", parsed[0].name)
        assertEquals("Bottle", parsed[0].unit)
        assertTrue(parsed[0].expiryDateEpochMs != null)
        assertEquals("Kg", parsed[1].unit)
        assertEquals(null, parsed[1].expiryDateEpochMs)
    }

    @Test
    fun smsPreviewAndMultiCurrencyFormatWorkProperly() {
        val settings = StoreSettingsEntity(storeName = "Al Noor Mart", currencyCode = "PHP")
        val preview = SmsHelper.buildCreditNoticePreview(
            settings = settings,
            receiptNumber = "INV-77",
            items = listOf(CartItem("p1", "Rice", "R1", "Kg", 50.0, 2.0)),
            unpaidAmount = 100.0
        )
        assertTrue(preview.contains("Al Noor Mart"))
        assertTrue(preview.contains("INV-77"))
        assertTrue(preview.contains("Rice (2 Kg)"))
        assertTrue(preview.contains("₱100.00"))
        assertEquals(androidx.compose.ui.unit.LayoutDirection.Rtl, SupportedLocales.layoutDirectionFor("ar"))
        assertEquals(androidx.compose.ui.unit.LayoutDirection.Ltr, SupportedLocales.layoutDirectionFor("en"))
    }
}
