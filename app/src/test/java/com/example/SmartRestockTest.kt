package com.example

import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.model.PosCalculations
import com.example.data.model.RestockShareLine
import com.example.data.model.RestockUrgency
import com.example.data.model.SaleLineItem
import com.example.data.model.SmartRestockEngine
import com.example.i18n.Translations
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
class SmartRestockTest {

    private fun product(
        id: String,
        name: String,
        stock: Double,
        minStock: Double = 5.0,
        price: Double = 50.0,
        cost: Double = 30.0,
        unit: String = "PCs"
    ) = ProductEntity(
        id = id,
        name = name,
        sku = id.uppercase(),
        barcode = "100$id",
        category = "Grocery",
        price = price,
        cost = cost,
        stock = stock,
        minStock = minStock,
        unit = unit
    )

    private fun sale(
        id: String,
        timestampMs: Long,
        items: List<SaleLineItem>
    ) = SaleEntity(
        id = id,
        receiptNumber = "INV-$id",
        itemsJson = SaleLineItem.listToJsonString(items),
        subtotal = items.sumOf { it.lineNet },
        itemDiscountsTotal = 0.0,
        orderDiscountType = "NONE",
        orderDiscountValue = 0.0,
        orderDiscountAmount = 0.0,
        vatRate = 0.0,
        vatAmount = 0.0,
        total = items.sumOf { it.lineNet },
        paymentMethod = "CASH",
        cashPaid = items.sumOf { it.lineNet },
        cardPaid = 0.0,
        creditAmount = 0.0,
        creditStatus = "NONE",
        cashierName = "Owner",
        status = "COMPLETED",
        timestampMs = timestampMs,
        totalCost = items.sumOf { (it.unitCost ?: 0.0) * it.quantity }
    )

    @Test
    fun computeRestockReport_calculatesDailyVelocityDaysUntilStockoutAndUrgencyGroups() {
        val now = 1_750_000_000_000L
        val day = PosCalculations.MILLIS_PER_DAY

        val products = listOf(
            product("p_out", "Sugar 1kg", stock = 0.0, minStock = 5.0, cost = 45.0, unit = "Kg"),
            product("p_crit", "Coke 1.5L", stock = 5.0, minStock = 6.0, cost = 50.0, unit = "Bottle"),
            product("p_soon", "Instant Noodles", stock = 20.0, minStock = 10.0, cost = 10.0, unit = "Pack"),
            product("p_ok", "Cooking Oil", stock = 80.0, minStock = 10.0, cost = 90.0, unit = "Bottle")
        )

        // Store has been operating for at least 10 days (earliest sale 9 days ago -> effectiveDays = 10)
        val sales = listOf(
            sale(
                "s1",
                now - 9 * day,
                listOf(
                    SaleLineItem("p_crit", "Coke 1.5L", "Bottle", quantity = 15.0, unitPrice = 70.0, discountAmount = 0.0, refundedQty = 0.0, unitCost = 50.0),
                    SaleLineItem("p_soon", "Instant Noodles", "Pack", quantity = 25.0, unitPrice = 15.0, discountAmount = 0.0, refundedQty = 5.0, unitCost = 10.0),
                    SaleLineItem("p_ok", "Cooking Oil", "Bottle", quantity = 10.0, unitPrice = 120.0, discountAmount = 0.0, refundedQty = 0.0, unitCost = 90.0)
                )
            ),
            sale(
                "s2",
                now - 2 * day,
                listOf(
                    // Total net Coke sold = 15 + 10 = 25 over 10 days => 2.5/day; stock 5 => 2.0 days left (CRITICAL)
                    SaleLineItem("p_crit", "Coke 1.5L", "Bottle", quantity = 10.0, unitPrice = 70.0, discountAmount = 0.0, refundedQty = 0.0, unitCost = 50.0),
                    // Total net Noodles sold = (25 - 5 refunded) + 20 = 40 over 10 days => 4.0/day; stock 20 => 5.0 days left (SOON)
                    SaleLineItem("p_soon", "Instant Noodles", "Pack", quantity = 20.0, unitPrice = 15.0, discountAmount = 0.0, refundedQty = 0.0, unitCost = 10.0)
                )
            )
        )

        val report = SmartRestockEngine.computeRestockReport(
            products = products,
            sales = sales,
            lookbackDays = 30,
            targetCoverDays = 14,
            nowMs = now
        )

        assertEquals(10, report.effectiveDaysUsed)
        assertEquals(1, report.outOfStockCount)
        assertEquals(1, report.criticalCount)
        assertEquals(1, report.soonCount)
        assertEquals(1, report.healthyCount)
        assertEquals(3, report.urgentCount)

        // Verify urgency sort order: OUT_OF_STOCK -> CRITICAL -> SOON -> HEALTHY
        assertEquals(listOf("p_out", "p_crit", "p_soon", "p_ok"), report.items.map { it.product.id })

        val outItem = report.items[0]
        assertEquals(RestockUrgency.OUT_OF_STOCK, outItem.urgency)
        assertEquals(0.0, outItem.estimatedDaysUntilStockout ?: -1.0, 0.01)
        // minStock 5 * 2 = 10 suggested order
        assertEquals(10.0, outItem.suggestedOrderQty, 0.01)

        val critItem = report.items[1]
        assertEquals(RestockUrgency.CRITICAL, critItem.urgency)
        assertEquals(2.5, critItem.avgDailySales, 0.01)
        assertEquals(2.0, critItem.estimatedDaysUntilStockout ?: -1.0, 0.01)
        // 2.5/day * 14d = 35 desired - 5 stock = 30 suggested
        assertEquals(30.0, critItem.suggestedOrderQty, 0.01)
        assertEquals(1500.0, critItem.estimatedOrderCost ?: 0.0, 0.01)

        val soonItem = report.items[2]
        assertEquals(RestockUrgency.SOON, soonItem.urgency)
        assertEquals(4.0, soonItem.avgDailySales, 0.01)
        assertEquals(5.0, soonItem.estimatedDaysUntilStockout ?: -1.0, 0.01)
        // 4.0/day * 14d = 56 desired - 20 stock = 36 suggested
        assertEquals(36.0, soonItem.suggestedOrderQty, 0.01)

        val okItem = report.items[3]
        assertEquals(RestockUrgency.HEALTHY, okItem.urgency)
        assertEquals(1.0, okItem.avgDailySales, 0.01)
        assertEquals(80.0, okItem.estimatedDaysUntilStockout ?: -1.0, 0.01)
        assertEquals(0.0, okItem.suggestedOrderQty, 0.01)
    }

    @Test
    fun computeRestockReport_ignoresOldSalesOutsideLookbackAndHandlesZeroSalesLowStock() {
        val now = 1_750_000_000_000L
        val day = PosCalculations.MILLIS_PER_DAY

        val products = listOf(
            product("p_slow_low", "Battery AA", stock = 2.0, minStock = 10.0, cost = 0.0),
            product("p_slow_ok", "Flashlight", stock = 12.0, minStock = 5.0, cost = 100.0)
        )
        // Only a very old sale 60 days ago (outside 7-day lookback)
        val sales = listOf(
            sale(
                "old",
                now - 60 * day,
                listOf(SaleLineItem("p_slow_low", "Battery AA", "PCs", 50.0, 20.0, 0.0))
            )
        )

        val report = SmartRestockEngine.computeRestockReport(
            products = products,
            sales = sales,
            lookbackDays = 7,
            targetCoverDays = 14,
            nowMs = now
        )

        val lowItem = report.items.first { it.product.id == "p_slow_low" }
        assertEquals(0.0, lowItem.avgDailySales, 0.01)
        assertNull(lowItem.estimatedDaysUntilStockout)
        // Stock (2) <= minStock * 0.5 (5) => CRITICAL even with zero recent sales
        assertEquals(RestockUrgency.CRITICAL, lowItem.urgency)
        // Safety target = minStock * 2 = 20; 20 - 2 = 18
        assertEquals(18.0, lowItem.suggestedOrderQty, 0.01)
        assertNull(lowItem.estimatedOrderCost)

        val okItem = report.items.first { it.product.id == "p_slow_ok" }
        assertEquals(RestockUrgency.HEALTHY, okItem.urgency)
        assertNull(okItem.estimatedDaysUntilStockout)
    }

    @Test
    fun buildShareableRestockText_formatsGroupedWhatsAppAndSmsPlainText() {
        val strings = Translations.forCode("en")
        val lines = listOf(
            RestockShareLine("Sugar 1kg", "Kg", currentStock = 0.0, orderQty = 10.0, urgency = RestockUrgency.OUT_OF_STOCK, estimatedDaysUntilStockout = 0.0, unitCost = 45.0),
            RestockShareLine("Coke 1.5L", "Bottle", currentStock = 5.0, orderQty = 30.0, urgency = RestockUrgency.CRITICAL, estimatedDaysUntilStockout = 2.0, unitCost = 50.0),
            RestockShareLine("Ignored Item", "PCs", currentStock = 10.0, orderQty = 0.0, urgency = RestockUrgency.HEALTHY, estimatedDaysUntilStockout = 30.0, unitCost = 10.0)
        )

        val textNoCost = SmartRestockEngine.buildShareableRestockText(
            storeName = "Aling Nena Store",
            currencyCode = "PHP",
            lines = lines,
            strings = strings,
            includeEstimatedCost = false,
            nowMs = 1_750_000_000_000L
        )

        assertTrue(textNoCost.contains("Aling Nena Store"))
        assertTrue(textNoCost.contains("OUT OF STOCK"))
        assertTrue(textNoCost.contains("- Sugar 1kg: 10 Kg"))
        assertTrue(textNoCost.contains("- Coke 1.5L: 30 Bottle [Stock: 5, ~2.0d]"))
        assertTrue(!textNoCost.contains("Ignored Item"))
        assertTrue(textNoCost.contains("2 items"))
        assertTrue(!textNoCost.contains("Cost:"))

        val textWithCost = SmartRestockEngine.buildShareableRestockText(
            storeName = "Aling Nena Store",
            currencyCode = "PHP",
            lines = lines,
            strings = strings,
            includeEstimatedCost = true,
            nowMs = 1_750_000_000_000L
        )
        assertTrue(textWithCost.contains("1,950.00"))
    }

    @Test
    fun restockStrings_localizedInAllFiveLanguages() {
        listOf("en", "ar", "tl", "hi", "ur").forEach { code ->
            val s = Translations.forCode(code)
            assertNotNull(s.restockList)
            assertTrue("Missing restockList for $code", s.restockList.isNotBlank())
            assertTrue("Missing urgencyOutOfStock for $code", s.urgencyOutOfStock.isNotBlank())
            assertTrue("Missing urgencyCritical for $code", s.urgencyCritical.isNotBlank())
            assertTrue("Missing urgencySoon for $code", s.urgencySoon.isNotBlank())
            assertTrue("Missing shareWhatsApp for $code", s.shareWhatsApp.isNotBlank())
            assertTrue("Missing shareSms for $code", s.shareSms.isNotBlank())
            assertTrue("Missing noRestockNeeded for $code", s.noRestockNeeded.isNotBlank())
        }
    }
}
