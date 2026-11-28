package com.example.data.model

import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.StoreSettingsEntity
import com.example.i18n.AppStrings
import com.example.util.SmsHelper
import kotlin.math.ceil
import kotlin.math.floor

enum class LoyaltyMode {
    POINTS,
    STAMPS
}

data class LoyaltyCheckoutPreview(
    val phoneKey: String,
    val displayPhone: String,
    val mode: LoyaltyMode,
    val existingBalance: Double,
    val threshold: Double,
    val rewardDiscountConfig: Double,
    val availableRewardsCount: Int,
    val maxRedeemableRewards: Int,
    val canRedeem: Boolean,
    val redeemedRewardsCount: Int,
    val redeemedUnits: Double,
    val rewardDiscountApplied: Double,
    val payableTotal: Double,
    val paidInFullByLoyalty: Boolean,
    val earnedUnits: Double,
    val newBalance: Double,
    val remainingToNextReward: Double
)

/**
 * Pure, zero-cost on-device Customer Loyalty engine supporting both
 * Points (earn proportional points per X spent) and Stamp Cards (earn 1 stamp per qualifying visit),
 * keyed by normalized phone number.
 */
object LoyaltyEngine {

    fun parseMode(raw: String?): LoyaltyMode =
        if (raw.equals(LoyaltyMode.STAMPS.name, ignoreCase = true)) {
            LoyaltyMode.STAMPS
        } else {
            LoyaltyMode.POINTS
        }

    /**
     * Normalizes a customer phone number into a stable digits-only key.
     * Requires at least 4 digits to be considered a valid loyalty phone number.
     */
    fun normalizePhoneKey(rawPhone: String?): String {
        val digits = rawPhone.orEmpty().filter(Char::isDigit)
        if (digits.length < 4) return ""
        return digits.takeLast(15)
    }

    /**
     * Matches an existing loyalty member by exact phoneKey first, then falls back
     * to matching the trailing 9 digits (ignoring leading 0 or country code differences
     * such as "09171234567" vs "+63 917 123 4567" vs "9171234567").
     */
    fun findMemberByPhone(
        members: List<LoyaltyMemberEntity>,
        rawPhone: String?
    ): LoyaltyMemberEntity? {
        val key = normalizePhoneKey(rawPhone)
        if (key.isBlank()) return null
        members.firstOrNull { it.phoneKey == key }?.let { return it }
        if (key.length >= 9) {
            val tail = key.takeLast(9)
            members.firstOrNull { m ->
                m.phoneKey.length >= 9 && m.phoneKey.takeLast(9) == tail
            }?.let { return it }
        }
        return null
    }

    fun evaluateCheckout(
        orderTotalBeforeLoyalty: Double,
        settings: StoreSettingsEntity,
        rawPhone: String?,
        existingMember: LoyaltyMemberEntity?,
        redeemRequested: Boolean,
        redeemRewardCount: Int = 1
    ): LoyaltyCheckoutPreview? {
        if (!settings.loyaltyEnabled) return null
        val normalizedKey = normalizePhoneKey(rawPhone)
        if (normalizedKey.isBlank()) return null

        // Preserve existing member's primary key so local/international variants update the same card
        val resolvedKey = existingMember?.phoneKey?.takeIf { it.isNotBlank() } ?: normalizedKey

        val mode = parseMode(settings.loyaltyMode)
        val spendPerUnit = settings.loyaltySpendPerUnit.coerceAtLeast(0.01)
        val threshold = settings.loyaltyRewardThreshold.coerceAtLeast(1.0)
        val rewardDiscountCfg = settings.loyaltyRewardDiscount.coerceAtLeast(0.0)
        val safeOrderTotal = orderTotalBeforeLoyalty.coerceAtLeast(0.0)
        val existingBal = (existingMember?.pointsBalance ?: 0.0).coerceAtLeast(0.0)

        val availableRewardsCount = floor((existingBal + 1e-6) / threshold).toInt().coerceAtLeast(0)
        val maxRewardsForOrder = if (rewardDiscountCfg > 0.0 && safeOrderTotal > 0.0) {
            ceil(safeOrderTotal / rewardDiscountCfg - 1e-6).toInt().coerceAtLeast(1)
        } else {
            0
        }
        val maxRedeemableRewards = minOf(availableRewardsCount, maxRewardsForOrder)
        val canRedeem = maxRedeemableRewards >= 1 && rewardDiscountCfg > 0.0 && safeOrderTotal > 0.0

        val redeemedRewardsCount = if (redeemRequested && canRedeem) {
            redeemRewardCount.coerceIn(1, maxRedeemableRewards)
        } else {
            0
        }
        val redeemedUnits = PosCalculations.round2(redeemedRewardsCount * threshold)
        val rewardDiscountApplied = if (redeemedRewardsCount > 0) {
            PosCalculations.round2(minOf(redeemedRewardsCount * rewardDiscountCfg, safeOrderTotal))
        } else {
            0.0
        }
        val payableTotal = PosCalculations.round2((safeOrderTotal - rewardDiscountApplied).coerceAtLeast(0.0))
        val paidInFullByLoyalty = redeemedRewardsCount > 0 && payableTotal <= 0.005

        // Points mode awards proportional points rounded to 2 decimals so small everyday purchases still build balance.
        // Stamp Card mode awards 1 whole stamp per qualifying visit (>= spendPerUnit).
        val earnedUnits = when (mode) {
            LoyaltyMode.POINTS -> if (payableTotal > 0.005) {
                PosCalculations.round2((payableTotal / spendPerUnit).coerceAtLeast(0.0))
            } else {
                0.0
            }
            LoyaltyMode.STAMPS -> if (payableTotal + 1e-6 >= spendPerUnit) 1.0 else 0.0
        }
        val newBalance = PosCalculations.round2((existingBal - redeemedUnits + earnedUnits).coerceAtLeast(0.0))
        val remainingToNextReward = PosCalculations.round2((threshold - existingBal).coerceAtLeast(0.0))

        return LoyaltyCheckoutPreview(
            phoneKey = resolvedKey,
            displayPhone = existingMember?.displayPhone?.takeIf { it.isNotBlank() }
                ?: rawPhone?.trim()?.take(32).orEmpty().ifBlank { resolvedKey },
            mode = mode,
            existingBalance = existingBal,
            threshold = threshold,
            rewardDiscountConfig = rewardDiscountCfg,
            availableRewardsCount = availableRewardsCount,
            maxRedeemableRewards = maxRedeemableRewards,
            canRedeem = canRedeem,
            redeemedRewardsCount = redeemedRewardsCount,
            redeemedUnits = redeemedUnits,
            rewardDiscountApplied = rewardDiscountApplied,
            payableTotal = payableTotal,
            paidInFullByLoyalty = paidInFullByLoyalty,
            earnedUnits = earnedUnits,
            newBalance = newBalance,
            remainingToNextReward = remainingToNextReward
        )
    }

    fun applyToMember(
        existingMember: LoyaltyMemberEntity?,
        preview: LoyaltyCheckoutPreview,
        customerName: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ): LoyaltyMemberEntity {
        val resolvedName = customerName?.trim()?.takeIf { it.isNotBlank() }
            ?: existingMember?.customerName.orEmpty()
        return LoyaltyMemberEntity(
            phoneKey = preview.phoneKey,
            displayPhone = preview.displayPhone.ifBlank { existingMember?.displayPhone ?: preview.phoneKey },
            customerName = resolvedName.take(80),
            pointsBalance = preview.newBalance,
            lifetimeEarned = PosCalculations.round2((existingMember?.lifetimeEarned ?: 0.0) + preview.earnedUnits),
            lifetimeRedeemed = PosCalculations.round2((existingMember?.lifetimeRedeemed ?: 0.0) + preview.redeemedUnits),
            visitsCount = (existingMember?.visitsCount ?: 0) + 1,
            updatedAtMs = nowMs
        )
    }

    fun formatUnits(units: Double, mode: LoyaltyMode, strings: AppStrings): String {
        val num = SmsHelper.formatQuantity(units)
        val label = if (mode == LoyaltyMode.STAMPS) strings.loyaltyStampsUnit else strings.loyaltyPointsUnit
        return "$num $label"
    }
}
