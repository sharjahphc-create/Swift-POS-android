package com.example

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.PaymentMethod
import com.example.data.model.SaleLineItem
import com.example.data.model.SaleStatus
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import com.example.util.DailyDigestScheduler
import com.example.util.DailyOwnerDigestCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DailyOwnerDigestTest {

    @Test
    fun computeForDay_aggregatesTodaySalesProfitUtangAndLowStockOnly() {
        val tz = TimeZone.getTimeZone("UTC")
        val nowMs = Calendar.getInstance(tz).apply {
            set(2026, Calendar.NOVEMBER, 26, 15, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val todayMorningMs = nowMs - 4 * 3_600_000L
        val yesterdayMs = nowMs - 24 * 3_600_000L

        val line1 = SaleLineItem.listToJsonString(
            listOf(SaleLineItem("p1", "Coffee", "Cup", 2.0, 50.0, 0.0, 0.0, 30.0))
        )
        val line2 = SaleLineItem.listToJsonString(
            listOf(SaleLineItem("p2", "Bread", "Pack", 1.0, 40.0, 0.0, 0.0, 25.0))
        )

        val saleToday1 = SaleEntity(
            id = "s_today_1",
            receiptNumber = "INV-101",
            itemsJson = line1,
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
            cashierName = "Admin",
            status = SaleStatus.COMPLETED.name,
            refundedAmount = 0.0,
            timestampMs = todayMorningMs,
            notes = null,
            totalCost = 60.0
        )
        val saleTodayRefunded = saleToday1.copy(
            id = "s_today_refunded",
            receiptNumber = "INV-102",
            status = SaleStatus.REFUNDED.name,
            refundedAmount = 100.0,
            timestampMs = nowMs - 1_800_000L
        )
        val saleYesterday = saleToday1.copy(
            id = "s_yesterday",
            receiptNumber = "INV-100",
            itemsJson = line2,
            subtotal = 40.0,
            total = 40.0,
            cashPaid = 40.0,
            totalCost = 25.0,
            timestampMs = yesterdayMs
        )

        val utangToday = CreditPaymentEntity(
            id = "cp_1",
            saleId = "s_old_credit",
            customerKey = "juan",
            customerName = "Juan",
            customerPhone = "09170000001",
            amount = 75.5,
            paymentMethod = "CASH",
            cashierName = "Admin",
            timestampMs = todayMorningMs + 60_000L
        )
        val utangYesterday = utangToday.copy(
            id = "cp_old",
            amount = 200.0,
            timestampMs = yesterdayMs
        )

        val products = listOf(
            ProductEntity("p1", "Coffee", "C1", "111", "Beverages", 50.0, 30.0, stock = 20.0, minStock = 5.0, unit = "Cup"),
            ProductEntity("p2", "Bread", "B1", "222", "Bakery", 40.0, 25.0, stock = 3.0, minStock = 5.0, unit = "Pack"),
            ProductEntity("p3", "Milk", "M1", "333", "Dairy", 80.0, 60.0, stock = 0.0, minStock = 4.0, unit = "Bottle")
        )

        val summary = DailyOwnerDigestCalculator.computeForDay(
            sales = listOf(saleToday1, saleTodayRefunded, saleYesterday),
            creditPayments = listOf(utangToday, utangYesterday),
            products = products,
            nowMs = nowMs,
            timeZone = tz
        )

        assertEquals(1, summary.salesCount)
        assertEquals(100.0, summary.netSales, 0.001)
        assertEquals(40.0, summary.grossProfit, 0.001)
        assertEquals(75.5, summary.utangCollected, 0.001)
        assertEquals(2, summary.lowStockCount)
        assertEquals(1, summary.outOfStockCount)
    }

    @Test
    fun computeNextTriggerEpochMs_schedulesTodayWhenFutureAndTomorrowWhenPassed() {
        val tz = TimeZone.getTimeZone("UTC")
        val nowMs = Calendar.getInstance(tz).apply {
            set(2026, Calendar.NOVEMBER, 26, 18, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        // 20:00 is still ahead today -> schedules on Nov 26 at 20:00 UTC
        val laterToday = DailyOwnerDigestCalculator.computeNextTriggerEpochMs(20, 0, nowMs, tz)
        val calLater = Calendar.getInstance(tz).apply { timeInMillis = laterToday }
        assertEquals(26, calLater.get(Calendar.DAY_OF_MONTH))
        assertEquals(20, calLater.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, calLater.get(Calendar.MINUTE))

        // 18:00 already passed -> schedules on Nov 27 at 18:00 UTC
        val tomorrow = DailyOwnerDigestCalculator.computeNextTriggerEpochMs(18, 0, nowMs, tz)
        val calTomorrow = Calendar.getInstance(tz).apply { timeInMillis = tomorrow }
        assertEquals(27, calTomorrow.get(Calendar.DAY_OF_MONTH))
        assertEquals(18, calTomorrow.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, calTomorrow.get(Calendar.MINUTE))

        // Exact current minute (18:30) rolls to tomorrow to prevent tight firing loop
        val exactSame = DailyOwnerDigestCalculator.computeNextTriggerEpochMs(18, 30, nowMs, tz)
        assertTrue(exactSame > nowMs)
    }

    @Test
    fun formatTimeLabel_andNotificationTextFormatting() {
        assertEquals("12:05 AM", DailyOwnerDigestCalculator.formatTimeLabel(0, 5))
        assertEquals("12:00 PM", DailyOwnerDigestCalculator.formatTimeLabel(12, 0))
        assertEquals("8:30 PM", DailyOwnerDigestCalculator.formatTimeLabel(20, 30))

        val settings = StoreSettingsEntity(storeName = "Aling Nena Store", currencyCode = "PHP", languageCode = "en")
        val strings = Translations.forCode("en")
        val summary = DailyOwnerDigestCalculator.computeForDay(
            sales = emptyList(),
            creditPayments = emptyList(),
            products = listOf(
                ProductEntity("p1", "Salt", "S1", "111", "Grocery", 10.0, 5.0, stock = 1.0, minStock = 5.0, unit = "Pack")
            )
        )

        val title = DailyOwnerDigestCalculator.buildNotificationTitle(settings.storeName, strings)
        val shortText = DailyOwnerDigestCalculator.buildShortSummaryText(summary, settings, strings)
        val body = DailyOwnerDigestCalculator.buildExpandedBodyText(summary, settings, strings)

        assertTrue(title.contains("Aling Nena Store"))
        assertTrue(shortText.contains(strings.digestSalesLabel))
        assertTrue(body.contains(strings.digestUtangCollectedLabel))
        assertTrue(body.contains("${strings.digestLowStockLabel}: 1"))
    }

    @Test
    fun scheduler_syncScheduleRegistersAndCancelsAlarmInAlarmManager() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = shadowOf(alarmManager)

        DailyDigestScheduler.syncSchedule(
            context,
            StoreSettingsEntity(dailyDigestEnabled = true, dailyDigestHour = 21, dailyDigestMinute = 15)
        )
        assertNotNull("Enabling daily digest should schedule a local alarm", shadowAlarm.nextScheduledAlarm)

        DailyDigestScheduler.syncSchedule(
            context,
            StoreSettingsEntity(dailyDigestEnabled = false, dailyDigestHour = 21, dailyDigestMinute = 15)
        )
        assertNull("Disabling daily digest should cancel the local alarm", shadowAlarm.nextScheduledAlarm)
    }

    @Test
    fun allFiveLanguages_haveNonEmptyDailyDigestStrings() {
        SupportedLocales.languages.forEach { lang ->
            val s = Translations.forCode(lang.code)
            assertTrue("dailyOwnerDigest empty for ${lang.code}", s.dailyOwnerDigest.isNotBlank())
            assertTrue("enableDailyDigest empty for ${lang.code}", s.enableDailyDigest.isNotBlank())
            assertTrue("digestTimeLabel empty for ${lang.code}", s.digestTimeLabel.isNotBlank())
            assertTrue("sendTestDigest empty for ${lang.code}", s.sendTestDigest.isNotBlank())
            assertTrue("digestSentSuccess empty for ${lang.code}", s.digestSentSuccess.isNotBlank())
            assertTrue("digestPermissionRequired empty for ${lang.code}", s.digestPermissionRequired.isNotBlank())
            assertTrue("digestSalesLabel empty for ${lang.code}", s.digestSalesLabel.isNotBlank())
            assertTrue("digestProfitLabel empty for ${lang.code}", s.digestProfitLabel.isNotBlank())
            assertTrue("digestUtangCollectedLabel empty for ${lang.code}", s.digestUtangCollectedLabel.isNotBlank())
            assertTrue("digestLowStockLabel empty for ${lang.code}", s.digestLowStockLabel.isNotBlank())
            assertTrue("digestPreviewTitle empty for ${lang.code}", s.digestPreviewTitle.isNotBlank())
        }
    }
}
