package com.example

import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import com.example.util.ExportHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProfitAnalyticsTest {

    private fun sampleSale(
        id: String,
        items: List<SaleLineItem>,
        orderDiscountAmount: Double = 0.0,
        vatRate: Double = 5.0,
        timestampMs: Long = 1_750_000_000_000L,
        totalCost: Double = items.sumOf { (it.unitCost ?: 0.0) * it.quantity }
    ): SaleEntity {
        val subtotal = items.sumOf { it.unitPrice * it.quantity }
        val itemDisc = items.sumOf { it.discountAmount }
        val taxable = (subtotal - itemDisc - orderDiscountAmount).coerceAtLeast(0.0)
        val vat = PosCalculations.round2(taxable * (vatRate / 100.0))
        return SaleEntity(
            id = id,
            receiptNumber = "INV-$id",
            itemsJson = SaleLineItem.listToJsonString(items),
            subtotal = subtotal,
            itemDiscountsTotal = itemDisc,
            orderDiscountType = if (orderDiscountAmount > 0.0) "FIXED" else "NONE",
            orderDiscountValue = orderDiscountAmount,
            orderDiscountAmount = orderDiscountAmount,
            vatRate = vatRate,
            vatAmount = vat,
            total = taxable + vat,
            paymentMethod = "CASH",
            cashPaid = taxable + vat,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            cashierName = "Admin",
            status = "COMPLETED",
            timestampMs = timestampMs,
            totalCost = totalCost
        )
    }

    @Test
    fun unitMarginPercent_handlesPositiveNegativeAndZeroPrice() {
        assertEquals(40.0, PosCalculations.calculateUnitMarginPercent(10.0, 6.0), 0.01)
        assertEquals(-25.0, PosCalculations.calculateUnitMarginPercent(8.0, 10.0), 0.01)
        assertEquals(0.0, PosCalculations.calculateUnitMarginPercent(0.0, 5.0), 0.01)
    }

    @Test
    fun saleProfit_accountsForLineDiscountsOrderDiscountAndExcludesVat() {
        val items = listOf(
            // Gross 20.0 - 2.0 line discount = 18.0; cost = 6.0 * 2 = 12.0
            SaleLineItem("p1", "Milk", "Bottle", 2.0, 10.0, 2.0, unitCost = 6.0),
            // Gross 30.0 - 0.0 = 30.0; cost = 20.0 * 1 = 20.0
            SaleLineItem("p2", "Rice", "Kg", 1.0, 30.0, 0.0, unitCost = 20.0)
        )
        // After line discounts = 48.0; order discount = 4.0 -> net rev (excl. VAT) = 44.0
        // Total COGS = 32.0 -> gross profit = 12.0 -> margin = 12/44 = 27.27%
        val breakdown = PosCalculations.calculateSaleProfit(items, orderDiscountAmount = 4.0)
        assertEquals(44.0, breakdown.netRevenueExclVat, 0.01)
        assertEquals(32.0, breakdown.netCost, 0.01)
        assertEquals(12.0, breakdown.grossProfit, 0.01)
        assertEquals(27.27, breakdown.marginPercent, 0.01)
    }

    @Test
    fun saleProfit_adjustsAccuratelyForPartialAndFullRefunds() {
        // 4 items @ 10.0 (cost 6.0), 1 refunded -> 3 net items -> rev 30.0, cost 18.0, profit 12.0 (40%)
        val partialItems = listOf(
            SaleLineItem("p1", "Coffee", "Pack", quantity = 4.0, unitPrice = 10.0, discountAmount = 0.0, refundedQty = 1.0, unitCost = 6.0)
        )
        val partial = PosCalculations.calculateSaleProfit(partialItems, orderDiscountAmount = 0.0)
        assertEquals(30.0, partial.netRevenueExclVat, 0.01)
        assertEquals(18.0, partial.netCost, 0.01)
        assertEquals(12.0, partial.grossProfit, 0.01)
        assertEquals(40.0, partial.marginPercent, 0.01)

        // Full refund -> 0 revenue, 0 cost, 0 profit
        val fullItems = listOf(
            SaleLineItem("p1", "Coffee", "Pack", quantity = 4.0, unitPrice = 10.0, discountAmount = 0.0, refundedQty = 4.0, unitCost = 6.0)
        )
        val full = PosCalculations.calculateSaleProfit(fullItems, orderDiscountAmount = 0.0)
        assertEquals(0.0, full.netRevenueExclVat, 0.01)
        assertEquals(0.0, full.netCost, 0.01)
        assertEquals(0.0, full.grossProfit, 0.01)
    }

    @Test
    fun saleProfit_preservesHistoricalCostSnapshotEvenIfProductCostChangesLater() {
        // Past sale snapshotted unitCost = 5.0 when product sold for 10.0
        val oldSale = sampleSale(
            id = "s_old",
            items = listOf(SaleLineItem("p1", "Sugar", "Kg", 2.0, 10.0, 0.0, unitCost = 5.0))
        )
        // Later sale after supplier raised cost to 8.0
        val newSale = sampleSale(
            id = "s_new",
            items = listOf(SaleLineItem("p1", "Sugar", "Kg", 2.0, 10.0, 0.0, unitCost = 8.0))
        )

        val oldProfit = PosCalculations.calculatePeriodProfitSummary(listOf(oldSale))
        val newProfit = PosCalculations.calculatePeriodProfitSummary(listOf(newSale))
        val combined = PosCalculations.calculatePeriodProfitSummary(listOf(oldSale, newSale))

        assertEquals(10.0, oldProfit.grossProfit, 0.01) // 20 - 10
        assertEquals(4.0, newProfit.grossProfit, 0.01)  // 20 - 16
        assertEquals(14.0, combined.grossProfit, 0.01)
        assertEquals(35.0, combined.marginPercent, 0.01) // 14 / 40
    }

    @Test
    fun mostProfitableProducts_aggregatesAndRanksByGrossProfit() {
        val s1 = sampleSale(
            id = "s1",
            items = listOf(
                SaleLineItem("p_rice", "Rice", "Kg", 1.0, 40.0, 0.0, unitCost = 35.0), // profit 5
                SaleLineItem("p_coffee", "Coffee", "Sachet", 10.0, 3.0, 0.0, unitCost = 1.0) // profit 20
            )
        )
        val s2 = sampleSale(
            id = "s2",
            items = listOf(
                SaleLineItem("p_water", "Water", "Bottle", 10.0, 2.0, 0.0, unitCost = 0.5), // profit 15
                SaleLineItem("p_coffee", "Coffee", "Sachet", 5.0, 3.0, 0.0, unitCost = 1.0) // +profit 10 -> total 30
            )
        )

        val ranked = PosCalculations.calculateMostProfitableProducts(listOf(s1, s2), limit = 5)
        assertEquals(3, ranked.size)
        assertEquals("Coffee", ranked[0].name)
        assertEquals(30.0, ranked[0].grossProfit, 0.01)
        assertEquals(15.0, ranked[0].netQuantitySold, 0.01)
        assertEquals("Water", ranked[1].name)
        assertEquals(15.0, ranked[1].grossProfit, 0.01)
        assertEquals("Rice", ranked[2].name)
        assertEquals(5.0, ranked[2].grossProfit, 0.01)
    }

    @Test
    fun profitTrend_bucketsChronologicallyAndHandlesLossDays() {
        val day1 = 1_750_000_000_000L
        val day2 = day1 + PosCalculations.MILLIS_PER_DAY
        val s1 = sampleSale(
            id = "d1",
            items = listOf(SaleLineItem("p1", "Bread", "Pack", 2.0, 10.0, 0.0, unitCost = 6.0)), // +8 profit
            timestampMs = day1
        )
        val s2 = sampleSale(
            id = "d2",
            items = listOf(SaleLineItem("p2", "Clearance Milk", "Bottle", 2.0, 5.0, 0.0, unitCost = 7.0)), // -4 loss
            timestampMs = day2
        )

        val trend = PosCalculations.calculateProfitTrend(listOf(s2, s1), bucketLimit = 7)
        assertEquals(2, trend.size)
        assertTrue(trend[0].sortKey < trend[1].sortKey)
        assertEquals(8.0, trend[0].grossProfit, 0.01)
        assertEquals(-4.0, trend[1].grossProfit, 0.01)
    }

    @Test
    fun csvImportAndExport_preservesOptionalCostPriceAndHeaderAliases() {
        val csv = """
            Name,SKU,Barcode,Category,Price,Cost Price,Stock,MinStock,Unit,Expiry
            "Sardines Can",CAN-1,480001,Canned,25.00,19.50,30,5,PCs,
            "Promo Sticker",PRM-1,480002,Misc,5.00,,10,2,PCs,
        """.trimIndent()
        val imported = ExportHelper.parseProductsCsv(ByteArrayInputStream(csv.toByteArray()))
        assertEquals(2, imported.size)
        assertEquals(19.50, imported[0].cost, 0.001)
        assertEquals(0.0, imported[1].cost, 0.001)

        val (headers, rows) = ExportHelper.inventoryTableData(imported)
        assertTrue(headers.contains("Cost"))
        assertEquals("19.50", rows[0][headers.indexOf("Cost")])
        assertEquals("0.00", rows[1][headers.indexOf("Cost")])

        // Sales CSV/Excel table includes Cost & Gross Profit columns
        val sale = sampleSale(
            id = "exp1",
            items = listOf(SaleLineItem("p1", "Sardines Can", "PCs", 2.0, 25.0, 0.0, unitCost = 19.5))
        )
        val (sHeaders, sRows) = ExportHelper.salesTableData(listOf(sale))
        assertTrue(sHeaders.contains("Cost"))
        assertTrue(sHeaders.contains("Gross Profit"))
        assertEquals("39.00", sRows[0][sHeaders.indexOf("Cost")])
        assertEquals("11.00", sRows[0][sHeaders.indexOf("Gross Profit")])
    }

    @Test
    fun legacyV1SaleLineItemWithoutUnitCost_deserializesSafelyWithoutDataLoss() {
        val legacyJson = """[{"productId":"p1","name":"Rice","unit":"Kg","quantity":2,"unitPrice":30,"discountAmount":0,"refundedQty":0}]"""
        val parsed = SaleLineItem.listFromJsonString(legacyJson)
        assertEquals(1, parsed.size)
        assertEquals("Rice", parsed[0].name)
        assertNull(parsed[0].unitCost)

        val breakdown = PosCalculations.calculateSaleProfit(parsed, orderDiscountAmount = 0.0)
        assertEquals(60.0, breakdown.netRevenueExclVat, 0.01)
        assertEquals(0.0, breakdown.netCost, 0.01)
        assertEquals(60.0, breakdown.grossProfit, 0.01)
    }

    @Test
    fun allFiveLanguages_provideLocalizedCostAndProfitStrings() {
        SupportedLocales.languages.forEach { lang ->
            val s = Translations.forCode(lang.code)
            assertTrue("Missing grossProfit for ${lang.code}", s.grossProfit.isNotBlank())
            assertTrue("Missing profitMargin for ${lang.code}", s.profitMargin.isNotBlank())
            assertTrue("Missing costPriceOptional for ${lang.code}", s.costPriceOptional.isNotBlank())
            assertTrue("Missing mostProfitableProducts for ${lang.code}", s.mostProfitableProducts.isNotBlank())
            assertTrue("Missing profitTrend for ${lang.code}", s.profitTrend.isNotBlank())
        }
    }
}
