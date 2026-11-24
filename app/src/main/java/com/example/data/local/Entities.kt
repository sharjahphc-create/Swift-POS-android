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
    val updatedAtMs: Long = System.currentTimeMillis()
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
    val notes: String? = null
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
    val smsTemplate: String = "Thank you for shopping at {store}! Receipt #{receipt}. Items: {items}. Unpaid Credit Balance: {amount}."
)

@Entity(tableName = "sync_queue")
data class SyncQueueEntity(
    @PrimaryKey val queueKey: String, // e.g. "products:prod_1"
    val collectionName: String,
    val documentId: String,
    val action: String, // "UPSERT" or "DELETE"
    val createdAtMs: Long = System.currentTimeMillis()
)
