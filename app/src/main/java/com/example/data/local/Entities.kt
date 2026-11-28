package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.CreditStatus
import com.example.data.model.DiscountType
import com.example.data.model.PaymentMethod
import com.example.data.model.SaleLineItem
import com.example.data.model.SaleStatus
import com.example.data.model.StaffRole

@Entity(tableName = "staff")
data class StaffEntity(
    @PrimaryKey val id: String,
    val name: String,
    val role: String, // "ADMIN" or "CASHIER"
    val pin: String,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val staffRole: StaffRole
        get() = StaffRole.entries.firstOrNull { it.name == role } ?: StaffRole.CASHIER
}

@Entity(tableName = "products")
data class ProductEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sku: String,
    val barcode: String,
    val category: String,
    val price: Double,
    val cost: Double,
    val stock: Double,
    val minStock: Double,
    val unit: String,
    val expiryDateEpochMs: Long? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val photoBase64: String? = null
)

@Entity(tableName = "stock_logs")
data class StockLogEntity(
    @PrimaryKey val id: String,
    val productId: String,
    val productName: String,
    val delta: Double,
    val newStock: Double,
    val reason: String,
    val staffName: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "sales")
data class SaleEntity(
    @PrimaryKey val id: String,
    val receiptNumber: String,
    val itemsJson: String,
    val subtotal: Double,
    val itemDiscountsTotal: Double,
    val orderDiscountType: String,
    val orderDiscountValue: Double,
    val orderDiscountAmount: Double,
    val vatRate: Double,
    val vatAmount: Double,
    val total: Double,
    val paymentMethod: String, // CASH, CARD, SPLIT, CREDIT
    val cashPaid: Double,
    val cardPaid: Double,
    val creditAmount: Double,
    val creditStatus: String, // NONE, UNPAID, PAID
    val customerName: String? = null,
    val customerPhone: String? = null,
    val cashierName: String,
    val status: String, // COMPLETED, PARTIAL_REFUND, REFUNDED
    val refundedAmount: Double = 0.0,
    val timestampMs: Long = System.currentTimeMillis(),
    val notes: String? = null,
    val totalCost: Double = 0.0,
    val creditDueDateEpochMs: Long? = null,
    val creditPaidAmount: Double = 0.0,
    val qrPaid: Double = 0.0,
    val qrWalletName: String? = null,
    val loyaltyPhone: String? = null,
    val loyaltyEarned: Double = 0.0,
    val loyaltyRedeemed: Double = 0.0,
    val loyaltyDiscountAmount: Double = 0.0,
    val loyaltyBalanceAfter: Double? = null
) {
    val parsedItems: List<SaleLineItem>
        get() = SaleLineItem.listFromJsonString(itemsJson)

    val paymentMethodEnum: PaymentMethod
        get() = PaymentMethod.entries.firstOrNull { it.name == paymentMethod } ?: PaymentMethod.CASH

    val creditStatusEnum: CreditStatus
        get() = CreditStatus.entries.firstOrNull { it.name == creditStatus } ?: CreditStatus.NONE

    val statusEnum: SaleStatus
        get() = SaleStatus.entries.firstOrNull { it.name == status } ?: SaleStatus.COMPLETED

    val orderDiscountTypeEnum: DiscountType
        get() = DiscountType.entries.firstOrNull { it.name == orderDiscountType } ?: DiscountType.NONE

    val remainingCreditBalance: Double
        get() = if (creditAmount <= 0.0 || creditStatus == CreditStatus.PAID.name) {
            0.0
        } else {
            (creditAmount - refundedAmount - creditPaidAmount).coerceAtLeast(0.0)
        }

    fun isCreditOverdue(nowMs: Long = System.currentTimeMillis()): Boolean {
        val due = creditDueDateEpochMs ?: return false
        return creditStatus == CreditStatus.UNPAID.name && remainingCreditBalance > 0.005 && due < nowMs
    }
}

@Entity(tableName = "held_orders")
data class HeldOrderEntity(
    @PrimaryKey val id: String,
    val label: String,
    val itemsJson: String,
    val orderDiscountType: String,
    val orderDiscountValue: Double,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "store_settings")
data class StoreSettingsEntity(
    @PrimaryKey val id: String = "default",
    val storeName: String = "SwiftPOS Store",
    val storeAddress: String = "Main Retail Avenue",
    val storePhone: String = "+971 50 000 0000",
    val trnNumber: String = "100-0000-0000-003",
    val currencyCode: String = "AED",
    val vatPercent: Double = 5.0,
    val languageCode: String = "en",
    val darkThemeMode: String = "SYSTEM",
    val paperWidthMm: Int = 58,
    val bluetoothPrinterAddress: String? = null,
    val bluetoothPrinterName: String? = null,
    val smsTemplate: String = "Thank you for shopping at {store}! Receipt #{receipt}. Items: {items}. Unpaid Credit Balance: {amount}.",
    val expiryMarkdownEnabled: Boolean = true,
    val expiryMarkdownRulesJson: String = com.example.data.model.ExpiryMarkdownRule.DEFAULT_RULES_JSON,
    val expiryAutoCartDiscount: Boolean = true,
    val qrWalletsJson: String = "[]",
    val dailyDigestEnabled: Boolean = false,
    val dailyDigestHour: Int = 20,
    val dailyDigestMinute: Int = 0,
    val loyaltyEnabled: Boolean = false,
    val loyaltyMode: String = "POINTS", // "POINTS" or "STAMPS"
    val loyaltySpendPerUnit: Double = 10.0,
    val loyaltyRewardThreshold: Double = 10.0,
    val loyaltyRewardDiscount: Double = 5.0
)

@Entity(tableName = "sync_queue")
data class SyncQueueEntity(
    @PrimaryKey val queueKey: String, // e.g. "products:prod_1"
    val collectionName: String,
    val documentId: String,
    val action: String, // "UPSERT" or "DELETE"
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "credit_payments")
data class CreditPaymentEntity(
    @PrimaryKey val id: String,
    val saleId: String,
    val customerKey: String,
    val customerName: String,
    val customerPhone: String,
    val amount: Double,
    val paymentMethod: String, // "CASH" or "CARD"
    val cashierName: String,
    val notes: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "credit_customers")
data class CreditCustomerEntity(
    @PrimaryKey val customerKey: String,
    val name: String,
    val phone: String,
    val creditLimit: Double? = null,
    val blockWhenExceeded: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "shifts")
data class ShiftEntity(
    @PrimaryKey val id: String,
    val openedBy: String,
    val closedBy: String? = null,
    val openedAtMs: Long,
    val closedAtMs: Long? = null,
    val openingCash: Double,
    val expectedCash: Double? = null,
    val countedCash: Double? = null,
    val variance: Double? = null,
    val status: String, // "OPEN" or "CLOSED"
    val notes: String? = null
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val actionType: String, // VOID, REFUND, DISCOUNT, PRICE_EDIT, STOCK_ADJUST, SHIFT_OPEN, SHIFT_CLOSE
    val entityId: String,
    val summary: String,
    val details: String,
    val amountDelta: Double? = null,
    val cashierName: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "loyalty_members")
data class LoyaltyMemberEntity(
    @PrimaryKey val phoneKey: String,
    val displayPhone: String,
    val customerName: String = "",
    val pointsBalance: Double = 0.0,
    val lifetimeEarned: Double = 0.0,
    val lifetimeRedeemed: Double = 0.0,
    val visitsCount: Int = 0,
    val updatedAtMs: Long = System.currentTimeMillis()
)


