package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.model.CreditStatus
import com.example.data.model.DiscountType
import com.example.data.model.PaymentMethod
import com.example.data.model.SaleLineItem
import com.example.data.model.SaleStatus
import com.example.data.model.StaffRole

@Entity(
    tableName = "staff",
    indices = [Index(value = ["name"], unique = true)]
)
data class StaffEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val role: String, // "ADMIN" or "CASHIER"
    val pinHash: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val mustChangePin: Boolean = false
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
    val isPerishable: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val photoBase64: String? = null,
    val openingStock: Double = stock
)

@Entity(
    tableName = "batches",
    indices = [Index(value = ["productId"])]
)
data class BatchEntity(
    @PrimaryKey val id: String,
    val productId: String,
    val quantity: Double,
    val expiryDateEpochMs: Long? = null,
    val costPerUnit: Double = 0.0,
    val receivedAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "stock_logs",
    indices = [Index(value = ["productId"])]
)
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
    val loyaltyRewardDiscount: Double = 5.0,
    val requireApprovalRefund: Boolean = false,
    val requireApprovalVoid: Boolean = false,
    val requireApprovalDiscount: Boolean = false,
    val approvalDiscountThresholdPercent: Double = 10.0,
    val requireApprovalPriceOverride: Boolean = false,
    val requireApprovalProductDelete: Boolean = false,
    val requireApprovalCashOut: Boolean = true,
    val approvalCashOutLimit: Double = 100.0,
    val requireApprovalStockAdjust: Boolean = false,
    val allowSellOutOfStock: Boolean = false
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
    val actionType: String, // VOID, REFUND, DISCOUNT, PRICE_EDIT, STOCK_ADJUST, PRODUCT_DELETE, EXPIRED_WRITE_OFF, APPROVAL_GRANTED, APPROVAL_DENIED, SHIFT_OPEN, SHIFT_CLOSE, CASH_IN, CASH_OUT
    val entityId: String,
    val summary: String,
    val details: String,
    val amountDelta: Double? = null,
    val cashierName: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val approverName: String? = null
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

@Entity(
    tableName = "expenses",
    indices = [Index(value = ["dateEpochMs"])]
)
data class ExpenseEntity(
    @PrimaryKey val id: String,
    val category: String,
    val amount: Double,
    val note: String = "",
    val dateEpochMs: Long,
    val paidBy: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val isRecurringMonthly: Boolean = false,
    val recurringParentId: String? = null,
    val recurringMonthKey: String? = null
)

@Entity(tableName = "suppliers")
data class SupplierEntity(
    @PrimaryKey val id: String,
    val name: String,
    val phone: String = "",
    val email: String = "",
    val address: String = "",
    val notes: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "purchases",
    indices = [
        Index(value = ["supplierId"]),
        Index(value = ["dateEpochMs"])
    ]
)
data class PurchaseEntity(
    @PrimaryKey val id: String,
    val supplierId: String,
    val supplierName: String,
    val invoiceNumber: String,
    val itemsJson: String,
    val totalAmount: Double,
    val paidAmount: Double,
    val dateEpochMs: Long,
    val receivedBy: String,
    val notes: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val parsedItems: List<com.example.util.PurchaseLineItem>
        get() = com.example.util.PurchaseLineItem.listFromJsonString(itemsJson)

    val initialUnpaidAmount: Double
        get() = (totalAmount - paidAmount).coerceAtLeast(0.0)
}

@Entity(
    tableName = "supplier_payments",
    indices = [
        Index(value = ["supplierId"]),
        Index(value = ["timestampMs"])
    ]
)
data class SupplierPaymentEntity(
    @PrimaryKey val id: String,
    val supplierId: String,
    val supplierName: String,
    val purchaseId: String? = null,
    val amount: Double,
    val paymentMethod: String, // CASH, CARD, BANK_TRANSFER
    val paidBy: String,
    val notes: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cash_movements",
    indices = [
        Index(value = ["shiftId"]),
        Index(value = ["timestampMs"])
    ]
)
data class CashMovementEntity(
    @PrimaryKey val id: String,
    val shiftId: String,
    val type: String, // "CASH_IN" or "CASH_OUT"
    val amount: Double,
    val reason: String,
    val staffName: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val approverName: String? = null
)



