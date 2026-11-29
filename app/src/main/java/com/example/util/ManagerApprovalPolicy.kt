package com.example.util

import com.example.data.local.StaffEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.DiscountType
import com.example.data.model.StaffRole

enum class ManagerApprovalAction {
    REFUND,
    VOID,
    DISCOUNT,
    PRICE_OVERRIDE,
    PRODUCT_DELETE,
    CASH_OUT,
    STOCK_ADJUST
}

data class PendingManagerApproval(
    val action: ManagerApprovalAction,
    val entityId: String,
    val summary: String,
    val details: String,
    val amountDelta: Double? = null,
    val requesterName: String
)

sealed interface ManagerApprovalAttemptResult {
    data class Approved(val approver: StaffEntity) : ManagerApprovalAttemptResult
    data class Denied(val lockoutState: LoginLockoutState) : ManagerApprovalAttemptResult
    data class LockedOut(val remainingSeconds: Long) : ManagerApprovalAttemptResult
}

object ManagerApprovalPolicy {
    const val DEFAULT_DISCOUNT_THRESHOLD_PERCENT = 10.0
    const val DEFAULT_CASH_OUT_LIMIT = 100.0
    private const val EPSILON = 0.0001

    /**
     * Converts either a percentage or fixed discount into an effective percentage of [baseAmount].
     */
    fun effectiveDiscountPercent(
        discountType: DiscountType,
        discountValue: Double,
        baseAmount: Double
    ): Double {
        if (discountValue <= 0.0 || discountValue.isNaN()) return 0.0
        return when (discountType) {
            DiscountType.NONE -> 0.0
            DiscountType.PERCENT -> discountValue.coerceIn(0.0, 100.0)
            DiscountType.FIXED -> {
                if (baseAmount <= EPSILON) {
                    0.0
                } else {
                    ((discountValue / baseAmount) * 100.0).coerceIn(0.0, 100.0)
                }
            }
        }
    }

    /**
     * Returns true only when [staffRole] is not ADMIN and the corresponding setting requires approval.
     * Admins always bypass the manager approval prompt.
     */
    fun requiresApproval(
        action: ManagerApprovalAction,
        staffRole: StaffRole?,
        settings: StoreSettingsEntity,
        discountPercent: Double = 0.0,
        cashOutAmount: Double = 0.0
    ): Boolean {
        if (staffRole == StaffRole.ADMIN) return false
        return when (action) {
            ManagerApprovalAction.REFUND -> settings.requireApprovalRefund
            ManagerApprovalAction.VOID -> settings.requireApprovalVoid
            ManagerApprovalAction.DISCOUNT -> {
                val threshold = settings.approvalDiscountThresholdPercent.coerceIn(0.0, 100.0)
                settings.requireApprovalDiscount && discountPercent > threshold + EPSILON
            }
            ManagerApprovalAction.PRICE_OVERRIDE -> settings.requireApprovalPriceOverride
            ManagerApprovalAction.PRODUCT_DELETE -> settings.requireApprovalProductDelete
            ManagerApprovalAction.CASH_OUT -> {
                val limit = settings.approvalCashOutLimit.coerceAtLeast(0.0)
                settings.requireApprovalCashOut && cashOutAmount > limit + EPSILON
            }
            ManagerApprovalAction.STOCK_ADJUST -> settings.requireApprovalStockAdjust
        }
    }
}
