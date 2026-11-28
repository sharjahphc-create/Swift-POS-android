package com.example

import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.model.PosCalculations
import com.example.data.model.SaleLineItem
import com.example.data.model.StoreAssistantEngine
import com.example.data.model.StoreIntent
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StoreAssistantTest {

    @Test
    fun parseIntent_matchesAllFiveLanguagesAccurately() {
        // English
        assertEquals(StoreIntent.BEST_SELLERS_WEEK, StoreAssistantEngine.parseIntent("Best sellers this week").intent)
        assertEquals(StoreIntent.WHO_OWES_MOST, StoreAssistantEngine.parseIntent("Who owes me most?").intent)
        assertEquals(StoreIntent.PROFIT_TODAY, StoreAssistantEngine.parseIntent("Profit today").intent)
        assertEquals(StoreIntent.WHAT_TO_RESTOCK, StoreAssistantEngine.parseIntent("What to restock?").intent)
        assertEquals(StoreIntent.EXPIRES_SOON, StoreAssistantEngine.parseIntent("What expires soon?").intent)
        assertEquals(StoreIntent.SALES_TODAY, StoreAssistantEngine.parseIntent("Sales today").intent)

        // Arabic
        assertEquals(StoreIntent.BEST_SELLERS_WEEK, StoreAssistantEngine.parseIntent("الأكثر مبيعاً هذا الأسبوع").intent)
        assertEquals(StoreIntent.WHO_OWES_MOST, StoreAssistantEngine.parseIntent("من عليه أكبر دين؟").intent)
        assertEquals(StoreIntent.PROFIT_TODAY, StoreAssistantEngine.parseIntent("الربح اليوم").intent)
        assertEquals(StoreIntent.WHAT_TO_RESTOCK, StoreAssistantEngine.parseIntent("ماذا يحتاج إعادة تخزين؟").intent)
        assertEquals(StoreIntent.EXPIRES_SOON, StoreAssistantEngine.parseIntent("ما ينتهي قريباً؟").intent)

        // Filipino / Tagalog
        assertEquals(StoreIntent.BEST_SELLERS_WEEK, StoreAssistantEngine.parseIntent("Pinakamabenta ngayong linggo").intent)
        assertEquals(StoreIntent.WHO_OWES_MOST, StoreAssistantEngine.parseIntent("Sino ang may pinakamalaking utang?").intent)
        assertEquals(StoreIntent.PROFIT_TODAY, StoreAssistantEngine.parseIntent("Kita ngayong araw").intent)
        assertEquals(StoreIntent.WHAT_TO_RESTOCK, StoreAssistantEngine.parseIntent("Ano ang kailangan i-restock?").intent)
        assertEquals(StoreIntent.EXPIRES_SOON, StoreAssistantEngine.parseIntent("Ano ang malapit ma-expire?").intent)

        // Hindi
        assertEquals(StoreIntent.BEST_SELLERS_WEEK, StoreAssistantEngine.parseIntent("इस हफ्ते सबसे ज्यादा बिका").intent)
        assertEquals(StoreIntent.WHO_OWES_MOST, StoreAssistantEngine.parseIntent("सबसे ज्यादा उधार किस पर है?").intent)
        assertEquals(StoreIntent.PROFIT_TODAY, StoreAssistantEngine.parseIntent("आज का लाभ").intent)
        assertEquals(StoreIntent.WHAT_TO_RESTOCK, StoreAssistantEngine.parseIntent("क्या रीस्टॉक करना है?").intent)
        assertEquals(StoreIntent.EXPIRES_SOON, StoreAssistantEngine.parseIntent("जल्द एक्सपायर होने वाले आइटम").intent)

        // Urdu
        assertEquals(StoreIntent.BEST_SELLERS_WEEK, StoreAssistantEngine.parseIntent("اس ہفتے سب سے زیادہ فروخت").intent)
        assertEquals(StoreIntent.WHO_OWES_MOST, StoreAssistantEngine.parseIntent("سب سے زیادہ ادھار کس پر ہے؟").intent)
        assertEquals(StoreIntent.PROFIT_TODAY, StoreAssistantEngine.parseIntent("آج کا منافع").intent)
        assertEquals(StoreIntent.WHAT_TO_RESTOCK, StoreAssistantEngine.parseIntent("کیا ری اسٹاک کرنا ہے؟").intent)
        assertEquals(StoreIntent.EXPIRES_SOON, StoreAssistantEngine.parseIntent("جلد ایکسپائر ہونے والی اشیاء").intent)
    }

    @Test
    fun parseIntent_handlesFuzzyTypos_andUnknownReturnsClosestSuggestions() {
        assertEquals(StoreIntent.PROFIT_TODAY, StoreAssistantEngine.parseIntent("proft today").intent)
        assertEquals(StoreIntent.WHAT_TO_RESTOCK, StoreAssistantEngine.parseIntent("what to restok").intent)
        assertEquals(StoreIntent.EXPIRES_SOON, StoreAssistantEngine.parseIntent("what expirng soon").intent)
        assertEquals(StoreIntent.WHO_OWES_MOST, StoreAssistantEngine.parseIntent("who has utng").intent)

        val unknown = StoreAssistantEngine.answerQuestion(
            query = "tell me the weather on mars",
            products = emptyList(),
            sales = emptyList(),
            creditPayments = emptyList(),
            creditCustomers = emptyList(),
            currencyCode = "PHP",
            strings = Translations.forCode("en")
        )
        assertEquals(StoreIntent.UNKNOWN, unknown.intent)
        assertTrue(unknown.suggestions.size >= 3)
    }

    @Test
    fun answerQuestion_returnsAccurateMetricsForAllIntents() {
        val now = 1_765_000_000_000L
        val en = Translations.forCode("en")

        val products = listOf(
            ProductEntity("p1", "Coffee 3-in-1", "COF", "111", "Drinks", 15.0, 10.0, 0.0, 10.0, "Sachet"),
            ProductEntity("p2", "Fresh Milk", "MLK", "222", "Dairy", 80.0, 55.0, 4.0, 5.0, "Bottle", expiryDateEpochMs = now + 5L * PosCalculations.MILLIS_PER_DAY),
            ProductEntity("p3", "Bread Loaf", "BRD", "333", "Bakery", 50.0, 35.0, 12.0, 3.0, "Pack", expiryDateEpochMs = now - 2L * PosCalculations.MILLIS_PER_DAY),
            ProductEntity("p4", "Bottled Water", "WTR", "444", "Drinks", 20.0, 12.0, 50.0, 10.0, "Bottle")
        )

        val sales = listOf(
            // Today's sale: 5 Coffee (rev 75, cost 50) + 2 Milk (rev 160, cost 110) => Gross Profit = 75
            SaleEntity(
                id = "s_today",
                receiptNumber = "INV-T1",
                itemsJson = SaleLineItem.listToJsonString(
                    listOf(
                        SaleLineItem("p1", "Coffee 3-in-1", "Sachet", 5.0, 15.0, 0.0, unitCost = 10.0),
                        SaleLineItem("p2", "Fresh Milk", "Bottle", 2.0, 80.0, 0.0, unitCost = 55.0)
                    )
                ),
                subtotal = 235.0,
                itemDiscountsTotal = 0.0,
                orderDiscountType = "NONE",
                orderDiscountValue = 0.0,
                orderDiscountAmount = 0.0,
                vatRate = 0.0,
                vatAmount = 0.0,
                total = 235.0,
                paymentMethod = "CASH",
                cashPaid = 235.0,
                cardPaid = 0.0,
                creditAmount = 0.0,
                creditStatus = "NONE",
                cashierName = "Admin",
                status = "COMPLETED",
                timestampMs = now - 60_000L,
                totalCost = 160.0
            ),
            // 3 days ago: Overdue credit sale for Pedro (500 unpaid)
            SaleEntity(
                id = "s_utang_1",
                receiptNumber = "INV-U1",
                itemsJson = SaleLineItem.listToJsonString(
                    listOf(SaleLineItem("p4", "Bottled Water", "Bottle", 25.0, 20.0, 0.0, unitCost = 12.0))
                ),
                subtotal = 500.0,
                itemDiscountsTotal = 0.0,
                orderDiscountType = "NONE",
                orderDiscountValue = 0.0,
                orderDiscountAmount = 0.0,
                vatRate = 0.0,
                vatAmount = 0.0,
                total = 500.0,
                paymentMethod = "CREDIT",
                cashPaid = 0.0,
                cardPaid = 0.0,
                creditAmount = 500.0,
                creditStatus = "UNPAID",
                customerName = "Pedro Cruz",
                customerPhone = "09171112222",
                cashierName = "Admin",
                status = "COMPLETED",
                timestampMs = now - 3L * PosCalculations.MILLIS_PER_DAY,
                totalCost = 300.0,
                creditDueDateEpochMs = now - PosCalculations.MILLIS_PER_DAY
            ),
            // 20 days ago (outside 7d window!) — should not appear in Best Sellers This Week
            SaleEntity(
                id = "s_old",
                receiptNumber = "INV-OLD",
                itemsJson = SaleLineItem.listToJsonString(
                    listOf(SaleLineItem("p3", "Bread Loaf", "Pack", 99.0, 50.0, 0.0, unitCost = 35.0))
                ),
                subtotal = 4950.0,
                itemDiscountsTotal = 0.0,
                orderDiscountType = "NONE",
                orderDiscountValue = 0.0,
                orderDiscountAmount = 0.0,
                vatRate = 0.0,
                vatAmount = 0.0,
                total = 4950.0,
                paymentMethod = "CASH",
                cashPaid = 4950.0,
                cardPaid = 0.0,
                creditAmount = 0.0,
                creditStatus = "NONE",
                cashierName = "Admin",
                status = "COMPLETED",
                timestampMs = now - 20L * PosCalculations.MILLIS_PER_DAY,
                totalCost = 3465.0
            )
        )

        val payments = emptyList<CreditPaymentEntity>()
        val profiles = emptyList<CreditCustomerEntity>()

        // 1. Best sellers this week -> Bottled Water (25) beats Coffee (5), ignores Bread Loaf (20d ago)
        val best = StoreAssistantEngine.answerQuestion("Best sellers this week", products, sales, payments, profiles, "PHP", en, now)
        assertEquals(StoreIntent.BEST_SELLERS_WEEK, best.intent)
        assertTrue(best.headline.contains("Bottled Water"))
        assertTrue(best.bars.isNotEmpty())
        assertTrue(best.rows.none { it.title.contains("Bread Loaf") })

        // 2. Who owes me most -> Pedro Cruz (500.00, overdue)
        val owes = StoreAssistantEngine.answerQuestion("Who owes me most?", products, sales, payments, profiles, "PHP", en, now)
        assertEquals(StoreIntent.WHO_OWES_MOST, owes.intent)
        assertTrue(owes.headline.contains("Pedro Cruz"))
        assertTrue(owes.headline.contains("500.00"))
        assertTrue(owes.rows.first().isAlert)

        // 3. Profit today -> 75.00 profit
        val profit = StoreAssistantEngine.answerQuestion("Profit today", products, sales, payments, profiles, "PHP", en, now)
        assertEquals(StoreIntent.PROFIT_TODAY, profit.intent)
        assertTrue(profit.headline.contains("75.00"))
        assertEquals(3, profit.bars.size)

        // 4. What to restock -> Coffee (0 stock, OUT) and Fresh Milk (4 <= 5)
        val restock = StoreAssistantEngine.answerQuestion("What to restock?", products, sales, payments, profiles, "PHP", en, now)
        assertEquals(StoreIntent.WHAT_TO_RESTOCK, restock.intent)
        assertEquals(2, restock.rows.size)
        assertEquals("Coffee 3-in-1", restock.rows.first().title)

        // 5. What expires soon -> Bread Loaf (expired) then Fresh Milk (5d left)
        val expiry = StoreAssistantEngine.answerQuestion("What expires soon?", products, sales, payments, profiles, "PHP", en, now)
        assertEquals(StoreIntent.EXPIRES_SOON, expiry.intent)
        assertEquals(2, expiry.rows.size)
        assertEquals("Bread Loaf", expiry.rows.first().title)
        assertTrue(expiry.rows.first().isAlert)
    }

    @Test
    fun allFiveLanguages_haveLocalizedAskStoreStrings() {
        SupportedLocales.languages.forEach { lang ->
            val s = Translations.forCode(lang.code)
            assertTrue("Missing askYourStore for ${lang.code}", s.askYourStore.isNotBlank())
            assertTrue("Missing askStoreHint for ${lang.code}", s.askStoreHint.isNotBlank())
            assertTrue("Missing chipBestSellers for ${lang.code}", s.chipBestSellers.isNotBlank())
            assertTrue("Missing chipWhoOwesMost for ${lang.code}", s.chipWhoOwesMost.isNotBlank())
            assertTrue("Missing chipProfitToday for ${lang.code}", s.chipProfitToday.isNotBlank())
            assertTrue("Missing chipWhatToRestock for ${lang.code}", s.chipWhatToRestock.isNotBlank())
            assertTrue("Missing chipExpiresSoon for ${lang.code}", s.chipExpiresSoon.isNotBlank())
            assertTrue("Missing didYouMean for ${lang.code}", s.didYouMean.isNotBlank())
        }
    }
}
