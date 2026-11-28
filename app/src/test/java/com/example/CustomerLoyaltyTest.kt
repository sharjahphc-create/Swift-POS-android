package com.example

import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.LoyaltyEngine
import com.example.data.model.LoyaltyMode
import com.example.i18n.Translations
import com.example.util.EscPosPrinter
import com.example.util.ExportHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CustomerLoyaltyTest {

    @Test
    fun normalizePhoneKey_andFindMemberByPhone_matchesLocalAndInternationalVariants() {
        assertEquals("639175550199", LoyaltyEngine.normalizePhoneKey("+63 917-555-0199"))
        assertEquals("971501234567", LoyaltyEngine.normalizePhoneKey("(+971) 50 123 4567"))
        assertEquals("", LoyaltyEngine.normalizePhoneKey("123"))
        assertEquals("", LoyaltyEngine.normalizePhoneKey("  -  "))
        assertEquals("", LoyaltyEngine.normalizePhoneKey(null))
        assertEquals("234567890123456", LoyaltyEngine.normalizePhoneKey("1234567890123456"))

        val savedMember = LoyaltyMemberEntity(
            phoneKey = "09175550199",
            displayPhone = "0917-555-0199",
            customerName = "Ana",
            pointsBalance = 14.5,
            lifetimeEarned = 14.5,
            lifetimeRedeemed = 0.0,
            visitsCount = 3
        )
        val members = listOf(savedMember)
        assertEquals(savedMember, LoyaltyEngine.findMemberByPhone(members, "0917-555-0199"))
        assertEquals(savedMember, LoyaltyEngine.findMemberByPhone(members, "+63 917 555 0199"))
        assertEquals(savedMember, LoyaltyEngine.findMemberByPhone(members, "9175550199"))
        assertNull(LoyaltyEngine.findMemberByPhone(members, "09189999999"))
    }

    @Test
    fun pointsMode_earnsOnSmallPurchases_andSupportsPartialAndFullBillAwardPayment() {
        val settings = StoreSettingsEntity(
            loyaltyEnabled = true,
            loyaltyMode = LoyaltyMode.POINTS.name,
            loyaltySpendPerUnit = 10.0,
            loyaltyRewardThreshold = 10.0,
            loyaltyRewardDiscount = 50.0
        )

        // Small purchase (5.50 < spendPerUnit 10.0) STILL earns proportional 0.55 pts (never stuck at 0!)
        val smallPreview = LoyaltyEngine.evaluateCheckout(
            orderTotalBeforeLoyalty = 5.50,
            settings = settings,
            rawPhone = "0917-555-0100",
            existingMember = null,
            redeemRequested = false
        )
        assertNotNull(smallPreview)
        assertEquals(0.55, smallPreview!!.earnedUnits, 0.001)
        assertEquals(0.55, smallPreview.newBalance, 0.001)
        assertFalse(smallPreview.canRedeem)
        assertEquals(10.0, smallPreview.remainingToNextReward, 0.001)

        // New customer spending 85.0 earns 8.5 points and cannot redeem yet
        val firstPreview = LoyaltyEngine.evaluateCheckout(
            orderTotalBeforeLoyalty = 85.0,
            settings = settings,
            rawPhone = "+63 917-555-0100",
            existingMember = null,
            redeemRequested = true
        )
        assertNotNull(firstPreview)
        assertEquals(LoyaltyMode.POINTS, firstPreview!!.mode)
        assertFalse(firstPreview.canRedeem)
        assertEquals(0.0, firstPreview.redeemedUnits, 0.001)
        assertEquals(0.0, firstPreview.rewardDiscountApplied, 0.001)
        assertEquals(85.0, firstPreview.payableTotal, 0.001)
        assertEquals(8.5, firstPreview.earnedUnits, 0.001)
        assertEquals(8.5, firstPreview.newBalance, 0.001)

        val memberAfterFirst = LoyaltyEngine.applyToMember(
            existingMember = null,
            preview = firstPreview,
            customerName = "Maria Santos",
            nowMs = 1_770_000_000_000L
        )
        assertEquals("639175550100", memberAfterFirst.phoneKey)
        assertEquals("Maria Santos", memberAfterFirst.customerName)
        assertEquals(8.5, memberAfterFirst.pointsBalance, 0.001)
        assertEquals(8.5, memberAfterFirst.lifetimeEarned, 0.001)
        assertEquals(0.0, memberAfterFirst.lifetimeRedeemed, 0.001)
        assertEquals(1, memberAfterFirst.visitsCount)

        // Returning customer with 12 points pays IN FULL on a 35.0 order -> discount capped at 35.0, payable = 0.0
        val existingWith12 = memberAfterFirst.copy(pointsBalance = 12.0, lifetimeEarned = 12.0)
        val paidInFullPreview = LoyaltyEngine.evaluateCheckout(
            orderTotalBeforeLoyalty = 35.0,
            settings = settings,
            rawPhone = "0917 555 0100",
            existingMember = existingWith12,
            redeemRequested = true
        )
        assertNotNull(paidInFullPreview)
        assertTrue(paidInFullPreview!!.canRedeem)
        assertTrue(paidInFullPreview.paidInFullByLoyalty)
        assertEquals("639175550100", paidInFullPreview.phoneKey)
        assertEquals(10.0, paidInFullPreview.redeemedUnits, 0.001)
        assertEquals(35.0, paidInFullPreview.rewardDiscountApplied, 0.001)
        assertEquals(0.0, paidInFullPreview.payableTotal, 0.001)
        assertEquals(0.0, paidInFullPreview.earnedUnits, 0.001)
        assertEquals(2.0, paidInFullPreview.newBalance, 0.001)

        // Returning customer with 25 points redeems 2x rewards (-100.0) on a 120.0 order -> payable = 20.0, earns 2.0 pts -> balance = 7.0
        val existingWith25 = memberAfterFirst.copy(pointsBalance = 25.0, lifetimeEarned = 25.0)
        val multiRewardPreview = LoyaltyEngine.evaluateCheckout(
            orderTotalBeforeLoyalty = 120.0,
            settings = settings,
            rawPhone = "+63 917-555-0100",
            existingMember = existingWith25,
            redeemRequested = true,
            redeemRewardCount = 2
        )
        assertNotNull(multiRewardPreview)
        assertTrue(multiRewardPreview!!.canRedeem)
        assertFalse(multiRewardPreview.paidInFullByLoyalty)
        assertEquals(2, multiRewardPreview.availableRewardsCount)
        assertEquals(2, multiRewardPreview.maxRedeemableRewards)
        assertEquals(2, multiRewardPreview.redeemedRewardsCount)
        assertEquals(20.0, multiRewardPreview.redeemedUnits, 0.001)
        assertEquals(100.0, multiRewardPreview.rewardDiscountApplied, 0.001)
        assertEquals(20.0, multiRewardPreview.payableTotal, 0.001)
        assertEquals(2.0, multiRewardPreview.earnedUnits, 0.001)
        assertEquals(7.0, multiRewardPreview.newBalance, 0.001)

        val memberAfterRedeem = LoyaltyEngine.applyToMember(
            existingMember = existingWith25,
            preview = multiRewardPreview,
            customerName = null,
            nowMs = 1_770_000_050_000L
        )
        assertEquals("Maria Santos", memberAfterRedeem.customerName)
        assertEquals(7.0, memberAfterRedeem.pointsBalance, 0.001)
        assertEquals(27.0, memberAfterRedeem.lifetimeEarned, 0.001)
        assertEquals(20.0, memberAfterRedeem.lifetimeRedeemed, 0.001)
        assertEquals(2, memberAfterRedeem.visitsCount)

        // Disabled loyalty returns null
        assertNull(
            LoyaltyEngine.evaluateCheckout(
                orderTotalBeforeLoyalty = 100.0,
                settings = settings.copy(loyaltyEnabled = false),
                rawPhone = "+63 917-555-0100",
                existingMember = existingWith12,
                redeemRequested = true
            )
        )
    }

    @Test
    fun stampCardMode_earnsOneStampPerQualifyingVisitAndRedeemsThreshold() {
        val settings = StoreSettingsEntity(
            loyaltyEnabled = true,
            loyaltyMode = LoyaltyMode.STAMPS.name,
            loyaltySpendPerUnit = 100.0,
            loyaltyRewardThreshold = 5.0,
            loyaltyRewardDiscount = 40.0
        )

        // Below minimum spend -> 0 stamps
        val underMin = LoyaltyEngine.evaluateCheckout(
            orderTotalBeforeLoyalty = 75.0,
            settings = settings,
            rawPhone = "0501234567",
            existingMember = null,
            redeemRequested = false
        )
        assertNotNull(underMin)
        assertEquals(LoyaltyMode.STAMPS, underMin!!.mode)
        assertEquals(0.0, underMin.earnedUnits, 0.001)
        assertEquals(0.0, underMin.newBalance, 0.001)

        // Qualifying visit (>= 100) -> 1 stamp regardless of how large the spend is
        val qualifying = LoyaltyEngine.evaluateCheckout(
            orderTotalBeforeLoyalty = 500.0,
            settings = settings,
            rawPhone = "0501234567",
            existingMember = null,
            redeemRequested = false
        )
        assertNotNull(qualifying)
        assertEquals(1.0, qualifying!!.earnedUnits, 0.001)
        assertEquals(1.0, qualifying.newBalance, 0.001)

        // Customer with 5 stamps redeems 5 stamps on a 150.0 order -> pays 110.0 (>= 100) -> earns 1 new stamp -> balance = 1.0
        val readyMember = LoyaltyMemberEntity(
            phoneKey = "0501234567",
            displayPhone = "0501234567",
            customerName = "Ahmed",
            pointsBalance = 5.0,
            lifetimeEarned = 5.0,
            lifetimeRedeemed = 0.0,
            visitsCount = 5
        )
        val redeemed = LoyaltyEngine.evaluateCheckout(
            orderTotalBeforeLoyalty = 150.0,
            settings = settings,
            rawPhone = "0501234567",
            existingMember = readyMember,
            redeemRequested = true
        )
        assertNotNull(redeemed)
        assertTrue(redeemed!!.canRedeem)
        assertEquals(5.0, redeemed.redeemedUnits, 0.001)
        assertEquals(40.0, redeemed.rewardDiscountApplied, 0.001)
        assertEquals(110.0, redeemed.payableTotal, 0.001)
        assertEquals(1.0, redeemed.earnedUnits, 0.001)
        assertEquals(1.0, redeemed.newBalance, 0.001)
    }

    @Test
    fun receiptOutputs_includeLoyaltyDetailsOnThermalAndBitmap() {
        val settings = StoreSettingsEntity(
            storeName = "Sari Mart",
            currencyCode = "PHP",
            loyaltyEnabled = true,
            loyaltyMode = LoyaltyMode.POINTS.name
        )
        val sale = SaleEntity(
            id = "sale_loyalty_1",
            receiptNumber = "INV-LOY-1",
            itemsJson = """[{"productId":"p1","name":"Milk Tea","unitPrice":120.0,"costPrice":60.0,"quantity":1.0,"unit":"Cup","discountPercent":0.0}]""",
            subtotal = 120.0,
            itemDiscountsTotal = 0.0,
            orderDiscountType = "NONE",
            orderDiscountValue = 0.0,
            orderDiscountAmount = 0.0,
            vatRate = 0.0,
            vatAmount = 0.0,
            total = 90.0,
            paymentMethod = "CASH",
            cashPaid = 90.0,
            cardPaid = 0.0,
            creditAmount = 0.0,
            creditStatus = "NONE",
            customerName = "Ana",
            customerPhone = "09171234567",
            cashierName = "Cashier",
            status = "COMPLETED",
            refundedAmount = 0.0,
            timestampMs = 1_770_000_000_000L,
            notes = null,
            loyaltyPhone = "09171234567",
            loyaltyEarned = 9.0,
            loyaltyRedeemed = 10.0,
            loyaltyDiscountAmount = 30.0,
            loyaltyBalanceAfter = 14.0
        )

        val receiptBytes = EscPosPrinter.buildEscPosReceiptBytes(sale, settings)
        val receiptText = String(receiptBytes, Charsets.UTF_8)
        assertTrue(receiptText.contains("Loyalty Reward:"))
        assertTrue(receiptText.contains("Loyalty:"))
        assertTrue(receiptText.contains("09171234567"))
        assertTrue(receiptText.contains("Redeemed:"))
        assertTrue(receiptText.contains("Earned:"))
        assertTrue(receiptText.contains("Balance:"))

        val bitmap = ExportHelper.renderReceiptBitmap(sale, settings)
        assertTrue(bitmap.width > 0)
        assertTrue(bitmap.height > 720)
        bitmap.recycle()
    }

    @Test
    fun allFiveLanguages_haveNonEmptyCustomerLoyaltyStrings() {
        val codes = listOf("en", "ar", "tl", "hi", "ur")
        codes.forEach { code ->
            val s = Translations.forCode(code)
            assertTrue("$code customerLoyalty", s.customerLoyalty.isNotBlank())
            assertTrue("$code enableLoyalty", s.enableLoyalty.isNotBlank())
            assertTrue("$code loyaltyPointsMode", s.loyaltyPointsMode.isNotBlank())
            assertTrue("$code loyaltyStampCardMode", s.loyaltyStampCardMode.isNotBlank())
            assertTrue("$code loyaltySpendPerUnitLabel", s.loyaltySpendPerUnitLabel.isNotBlank())
            assertTrue("$code loyaltyThresholdLabel", s.loyaltyThresholdLabel.isNotBlank())
            assertTrue("$code loyaltyRewardDiscountLabel", s.loyaltyRewardDiscountLabel.isNotBlank())
            assertTrue("$code loyaltyPhoneHint", s.loyaltyPhoneHint.isNotBlank())
            assertTrue("$code loyaltyPointsUnit", s.loyaltyPointsUnit.isNotBlank())
            assertTrue("$code loyaltyStampsUnit", s.loyaltyStampsUnit.isNotBlank())
            assertTrue("$code loyaltyBalanceLabel", s.loyaltyBalanceLabel.isNotBlank())
            assertTrue("$code loyaltyEarnedLabel", s.loyaltyEarnedLabel.isNotBlank())
            assertTrue("$code loyaltyRedeemReward", s.loyaltyRedeemReward.isNotBlank())
            assertTrue("$code loyaltyRewardApplied", s.loyaltyRewardApplied.isNotBlank())
            assertTrue("$code loyaltyPayWithAward", s.loyaltyPayWithAward.isNotBlank())
            assertTrue("$code loyaltyPaidInFull", s.loyaltyPaidInFull.isNotBlank())
            assertTrue("$code loyaltyNewBalanceLabel", s.loyaltyNewBalanceLabel.isNotBlank())
        }
    }
}
