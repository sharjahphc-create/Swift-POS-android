package com.example.data.repository

import com.example.data.local.AuditLogEntity
import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.HeldOrderEntity
import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDao
import com.example.data.local.SwiftPosDatabase
import com.example.data.local.SyncQueueEntity
import com.example.data.model.AuditActionType
import com.example.data.model.CreditStatus
import com.example.data.model.PosCalculations
import com.example.data.model.ShiftStatus
import com.example.data.model.ZReportSummary
import com.example.data.remote.DriveSnapshot
import com.example.data.remote.DriveSyncOutcome
import com.example.data.remote.GoogleDriveSyncRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

class PosRepository(
    private val dao: SwiftPosDao,
    private val driveSync: GoogleDriveSyncRepository? = null
) {
    val staff: Flow<List<StaffEntity>> = dao.observeStaff()
    val products: Flow<List<ProductEntity>> = dao.observeProducts()
    val stockLogs: Flow<List<StockLogEntity>> = dao.observeStockLogs()
    val sales: Flow<List<SaleEntity>> = dao.observeSales()
    val heldOrders: Flow<List<HeldOrderEntity>> = dao.observeHeldOrders()
    val settings: Flow<StoreSettingsEntity> = dao.observeSettings().map { it ?: StoreSettingsEntity() }
    val syncQueue: Flow<List<SyncQueueEntity>> = dao.observeSyncQueue()
    val creditPayments: Flow<List<CreditPaymentEntity>> = dao.observeCreditPayments()
    val creditCustomers: Flow<List<CreditCustomerEntity>> = dao.observeCreditCustomers()
    val shifts: Flow<List<ShiftEntity>> = dao.observeShifts()
    val auditLogs: Flow<List<AuditLogEntity>> = dao.observeAuditLogs()
    val loyaltyMembers: Flow<List<LoyaltyMemberEntity>> = dao.observeLoyaltyMembers()

    @Volatile
    private var lastSettingsUpdatedAtMs: Long = 0L

    suspend fun initializeDefaults() {
        SwiftPosDatabase.seedDefaultsIfEmpty(dao)
    }

    // --- STAFF & PIN MANAGEMENT (REGISTER EVENTS) ---

    suspend fun authenticatePin(pin: String): StaffEntity? = dao.findStaffByPin(pin)

    suspend fun addStaff(name: String, role: String, pin: String): Result<StaffEntity> {
        val cleanName = name.trim()
        val cleanPin = pin.trim()
        if (cleanName.isBlank()) return Result.failure(IllegalArgumentException("Name is required"))
        if (cleanPin.length < 4 || cleanPin.length > 6 || !cleanPin.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("PIN must be 4-6 digits"))
        }
        val existingPinOwner = dao.findStaffByPin(cleanPin)
        if (existingPinOwner != null) {
            return Result.failure(IllegalArgumentException("PIN is already assigned to ${existingPinOwner.name}"))
        }
        val entity = StaffEntity(
            id = "staff_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            name = cleanName,
            role = role,
            pin = cleanPin,
            createdAtMs = System.currentTimeMillis()
        )
        dao.upsertStaff(entity)
        enqueueChange("staff", entity.id, "UPSERT")
        return Result.success(entity)
    }

    suspend fun updateStaffPin(staffId: String, newPin: String, confirmPin: String): Result<Unit> {
        val cleanPin = newPin.trim()
        if (cleanPin != confirmPin.trim()) {
            return Result.failure(IllegalArgumentException("PIN and confirmation do not match"))
        }
        if (cleanPin.length < 4 || cleanPin.length > 6 || !cleanPin.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("PIN must be 4-6 digits"))
        }
        val duplicate = dao.findStaffByPin(cleanPin)
        if (duplicate != null && duplicate.id != staffId) {
            return Result.failure(IllegalArgumentException("PIN already used by ${duplicate.name}"))
        }
        val all = dao.getAllStaffOnce()
        val target = all.firstOrNull { it.id == staffId }
            ?: return Result.failure(IllegalArgumentException("Staff member not found"))
        dao.upsertStaff(target.copy(pin = cleanPin, createdAtMs = System.currentTimeMillis()))
        enqueueChange("staff", target.id, "UPSERT")
        return Result.success(Unit)
    }

    suspend fun deleteStaff(staffId: String): Result<Unit> {
        val all = dao.getAllStaffOnce()
        val target = all.firstOrNull { it.id == staffId }
            ?: return Result.failure(IllegalArgumentException("Staff member not found"))
        if (target.role == "ADMIN" && all.count { it.role == "ADMIN" } <= 1) {
            return Result.failure(IllegalArgumentException("Cannot delete the last remaining Admin"))
        }
        dao.deleteStaffById(staffId)
        enqueueChange("staff", staffId, "DELETE")
        return Result.success(Unit)
    }

    // --- PRODUCTS & INVENTORY (REGISTER EVENTS) ---

    suspend fun findProductByCode(code: String): ProductEntity? =
        dao.findProductByBarcodeOrSku(code.trim())

    suspend fun saveProduct(product: ProductEntity, staffName: String = "Admin") {
        val existing = dao.getProductById(product.id)
        val updated = product.copy(updatedAtMs = System.currentTimeMillis())
        dao.upsertProduct(updated)
        enqueueChange("products", updated.id, "UPSERT")
        if (existing != null) {
            val priceChanged = abs(existing.price - updated.price) > 0.005
            val costChanged = abs(existing.cost - updated.cost) > 0.005
            if (priceChanged || costChanged) {
                val changes = buildList {
                    if (priceChanged) {
                        add(
                            "Price ${String.format(Locale.US, "%.2f", existing.price)} -> ${
                                String.format(Locale.US, "%.2f", updated.price)
                            }"
                        )
                    }
                    if (costChanged) {
                        add(
                            "Cost ${String.format(Locale.US, "%.2f", existing.cost)} -> ${
                                String.format(Locale.US, "%.2f", updated.cost)
                            }"
                        )
                    }
                }.joinToString(" | ")
                logAuditEvent(
                    actionType = AuditActionType.PRICE_EDIT,
                    entityId = updated.id,
                    summary = "Price Edit: ${updated.name}",
                    details = changes,
                    amountDelta = PosCalculations.round2(updated.price - existing.price),
                    cashierName = staffName
                )
            }
        }
    }

    suspend fun deleteProduct(productId: String) {
        dao.deleteProductById(productId)
        enqueueChange("products", productId, "DELETE")
    }

    suspend fun adjustStock(
        productId: String,
        delta: Double,
        reason: String,
        staffName: String
    ): Result<ProductEntity> {
        val existing = dao.getProductById(productId)
            ?: return Result.failure(IllegalArgumentException("Product not found"))
        val newStock = (existing.stock + delta).coerceAtLeast(0.0)
        val updated = existing.copy(stock = newStock, updatedAtMs = System.currentTimeMillis())
        dao.upsertProduct(updated)
        val cleanReason = reason.ifBlank { "Manual Adjustment" }
        val log = StockLogEntity(
            id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            productId = updated.id,
            productName = updated.name,
            delta = delta,
            newStock = newStock,
            reason = cleanReason,
            staffName = staffName,
            timestampMs = System.currentTimeMillis()
        )
        dao.upsertStockLog(log)
        enqueueChange("products", updated.id, "UPSERT")
        enqueueChange("stock_logs", log.id, "UPSERT")
        val deltaPrefix = if (delta >= 0) "+" else ""
        logAuditEvent(
            actionType = AuditActionType.STOCK_ADJUST,
            entityId = updated.id,
            summary = "Stock Adjust: ${updated.name} ($deltaPrefix${String.format(Locale.US, "%.2f", delta)} ${updated.unit})",
            details = "$cleanReason • Stock ${String.format(Locale.US, "%.2f", existing.stock)} -> ${String.format(Locale.US, "%.2f", newStock)}",
            amountDelta = delta,
            cashierName = staffName
        )
        return Result.success(updated)
    }

    suspend fun importProducts(products: List<ProductEntity>) {
        val now = System.currentTimeMillis()
        val stamped = products.map { it.copy(updatedAtMs = now) }
        dao.upsertProducts(stamped)
        stamped.forEach { p ->
            enqueueChange("products", p.id, "UPSERT")
        }
    }

    // --- SALES, CREDIT & REFUNDS (PURCHASE EVENTS) ---

    suspend fun saveSaleAndDeductStock(sale: SaleEntity) {
        dao.upsertSale(sale)
        enqueueChange("sales", sale.id, "UPSERT")
        if (sale.creditAmount > 0.005) {
            val custKey = PosCalculations.normalizeCustomerKey(sale.customerName, sale.customerPhone)
            if (custKey != "unknown") {
                val existingProfile = dao.getCreditCustomerByKey(custKey)
                val resolvedName = sale.customerName?.trim()?.takeIf { it.isNotBlank() }
                    ?: existingProfile?.name
                    ?: "Unnamed Customer"
                val resolvedPhone = sale.customerPhone?.trim()?.takeIf { it.isNotBlank() }
                    ?: existingProfile?.phone.orEmpty()
                val profile = CreditCustomerEntity(
                    customerKey = custKey,
                    name = resolvedName,
                    phone = resolvedPhone,
                    creditLimit = existingProfile?.creditLimit,
                    blockWhenExceeded = existingProfile?.blockWhenExceeded ?: false,
                    updatedAtMs = System.currentTimeMillis()
                )
                dao.upsertCreditCustomer(profile)
                enqueueChange("credit_customers", profile.customerKey, "UPSERT")
            }
        }
        sale.parsedItems.forEach { item ->
            val prod = dao.getProductById(item.productId)
            if (prod != null) {
                val newStock = (prod.stock - item.quantity).coerceAtLeast(0.0)
                val updatedProd = prod.copy(stock = newStock, updatedAtMs = System.currentTimeMillis())
                dao.upsertProduct(updatedProd)
                val log = StockLogEntity(
                    id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                    productId = prod.id,
                    productName = prod.name,
                    delta = -item.quantity,
                    newStock = newStock,
                    reason = "Sale ${sale.receiptNumber}",
                    staffName = sale.cashierName,
                    timestampMs = sale.timestampMs
                )
                dao.upsertStockLog(log)
                enqueueChange("products", updatedProd.id, "UPSERT")
                enqueueChange("stock_logs", log.id, "UPSERT")
            }
        }
    }

    suspend fun getAllLoyaltyMembersOnce(): List<LoyaltyMemberEntity> =
        dao.getAllLoyaltyMembersOnce()

    suspend fun getLoyaltyMemberByPhoneKey(phoneKey: String): LoyaltyMemberEntity? =
        dao.getLoyaltyMemberByPhoneKey(phoneKey)

    suspend fun upsertLoyaltyMember(member: LoyaltyMemberEntity) {
        dao.upsertLoyaltyMember(member)
        enqueueChange("loyalty_members", member.phoneKey, "UPSERT")
    }

    suspend fun recordCreditPayment(
        saleId: String,
        amount: Double,
        paidViaCard: Boolean,
        cashierName: String = "Staff",
        notes: String? = null
    ): Result<Pair<SaleEntity, CreditPaymentEntity>> {
        val sale = dao.getSaleById(saleId)
            ?: return Result.failure(IllegalArgumentException("Sale not found"))
        if (sale.creditStatus != CreditStatus.UNPAID.name) {
            return Result.failure(IllegalArgumentException("Credit is already settled"))
        }
        val remaining = sale.remainingCreditBalance
        if (remaining <= 0.005) {
            return Result.failure(IllegalArgumentException("No remaining credit balance"))
        }
        if (amount <= 0.005) {
            return Result.failure(IllegalArgumentException("Payment amount must be greater than zero"))
        }

        val applied = PosCalculations.round2(amount.coerceAtMost(remaining))
        val newPaidTotal = PosCalculations.round2(sale.creditPaidAmount + applied)
        val newRemaining = PosCalculations.round2((sale.creditAmount - sale.refundedAmount - newPaidTotal).coerceAtLeast(0.0))
        val isNowPaid = newRemaining <= 0.01

        val updatedSale = sale.copy(
            creditPaidAmount = newPaidTotal,
            creditStatus = if (isNowPaid) CreditStatus.PAID.name else CreditStatus.UNPAID.name,
            cashPaid = if (paidViaCard) sale.cashPaid else PosCalculations.round2(sale.cashPaid + applied),
            cardPaid = if (paidViaCard) PosCalculations.round2(sale.cardPaid + applied) else sale.cardPaid
        )
        val payment = CreditPaymentEntity(
            id = "cpay_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            saleId = sale.id,
            customerKey = PosCalculations.normalizeCustomerKey(sale.customerName, sale.customerPhone),
            customerName = sale.customerName.orEmpty(),
            customerPhone = sale.customerPhone.orEmpty(),
            amount = applied,
            paymentMethod = if (paidViaCard) "CARD" else "CASH",
            cashierName = cashierName.ifBlank { "Staff" },
            notes = notes?.trim()?.takeIf { it.isNotBlank() },
            timestampMs = System.currentTimeMillis()
        )
        dao.upsertCreditPayment(payment)
        dao.upsertSale(updatedSale)
        enqueueChange("credit_payments", payment.id, "UPSERT")
        enqueueChange("sales", updatedSale.id, "UPSERT")
        return Result.success(updatedSale to payment)
    }

    suspend fun recordCustomerPayment(
        customerKey: String,
        amount: Double,
        paidViaCard: Boolean,
        cashierName: String = "Staff",
        notes: String? = null
    ): Result<Double> {
        if (amount <= 0.005) {
            return Result.failure(IllegalArgumentException("Payment amount must be greater than zero"))
        }
        val unpaidSales = dao.getAllSalesOnce()
            .filter {
                it.creditStatus == CreditStatus.UNPAID.name &&
                    it.remainingCreditBalance > 0.005 &&
                    PosCalculations.normalizeCustomerKey(it.customerName, it.customerPhone) == customerKey
            }
            .sortedWith(
                compareBy<SaleEntity> { it.creditDueDateEpochMs ?: Long.MAX_VALUE }
                    .thenBy { it.timestampMs }
            )
        if (unpaidSales.isEmpty()) {
            return Result.failure(IllegalArgumentException("Customer has no unpaid credit balance"))
        }
        var remainingToApply = PosCalculations.round2(amount)
        var totalApplied = 0.0
        for (sale in unpaidSales) {
            if (remainingToApply <= 0.005) break
            val portion = remainingToApply.coerceAtMost(sale.remainingCreditBalance)
            val res = recordCreditPayment(
                saleId = sale.id,
                amount = portion,
                paidViaCard = paidViaCard,
                cashierName = cashierName,
                notes = notes
            )
            if (res.isSuccess) {
                val applied = res.getOrThrow().second.amount
                totalApplied = PosCalculations.round2(totalApplied + applied)
                remainingToApply = PosCalculations.round2((remainingToApply - applied).coerceAtLeast(0.0))
            }
        }
        return if (totalApplied > 0.0) {
            Result.success(totalApplied)
        } else {
            Result.failure(IllegalArgumentException("Unable to apply payment"))
        }
    }

    suspend fun saveCreditCustomerProfile(
        customerKey: String,
        name: String,
        phone: String,
        creditLimit: Double?,
        blockWhenExceeded: Boolean
    ): CreditCustomerEntity {
        val cleanLimit = creditLimit?.takeIf { it > 0.0 }?.let { PosCalculations.round2(it) }
        val profile = CreditCustomerEntity(
            customerKey = customerKey,
            name = name.trim().ifBlank { "Unnamed Customer" },
            phone = phone.trim(),
            creditLimit = cleanLimit,
            blockWhenExceeded = blockWhenExceeded && cleanLimit != null,
            updatedAtMs = System.currentTimeMillis()
        )
        dao.upsertCreditCustomer(profile)
        enqueueChange("credit_customers", profile.customerKey, "UPSERT")
        return profile
    }

    suspend fun markCreditPaid(
        saleId: String,
        paidViaCard: Boolean,
        cashierName: String = "Staff"
    ): Result<SaleEntity> {
        val sale = dao.getSaleById(saleId)
            ?: return Result.failure(IllegalArgumentException("Sale not found"))
        if (sale.creditStatus != CreditStatus.UNPAID.name) {
            return Result.failure(IllegalArgumentException("Credit is already settled"))
        }
        val remaining = sale.remainingCreditBalance
        if (remaining <= 0.005) {
            val settled = sale.copy(creditStatus = CreditStatus.PAID.name)
            dao.upsertSale(settled)
            enqueueChange("sales", settled.id, "UPSERT")
            return Result.success(settled)
        }
        return recordCreditPayment(
            saleId = saleId,
            amount = remaining,
            paidViaCard = paidViaCard,
            cashierName = cashierName,
            notes = "Full settlement"
        ).map { it.first }
    }

    suspend fun processRefund(
        saleId: String,
        refundQuantities: Map<String, Double>,
        refundAmount: Double,
        staffName: String
    ): Result<SaleEntity> {
        val sale = dao.getSaleById(saleId)
            ?: return Result.failure(IllegalArgumentException("Sale not found"))
        if (sale.status == "REFUNDED") {
            return Result.failure(IllegalArgumentException("Sale is already fully refunded"))
        }
        val updatedItems = sale.parsedItems.map { item ->
            val req = (refundQuantities[item.productId] ?: 0.0)
                .coerceIn(0.0, item.remainingRefundableQty)
            if (req > 0.0) {
                val prod = dao.getProductById(item.productId)
                if (prod != null) {
                    val restored = prod.stock + req
                    val updatedProd = prod.copy(stock = restored, updatedAtMs = System.currentTimeMillis())
                    dao.upsertProduct(updatedProd)
                    val log = StockLogEntity(
                        id = "log_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                        productId = prod.id,
                        productName = prod.name,
                        delta = req,
                        newStock = restored,
                        reason = "Refund ${sale.receiptNumber}",
                        staffName = staffName,
                        timestampMs = System.currentTimeMillis()
                    )
                    dao.upsertStockLog(log)
                    enqueueChange("products", updatedProd.id, "UPSERT")
                    enqueueChange("stock_logs", log.id, "UPSERT")
                }
            }
            item.copy(refundedQty = item.refundedQty + req)
        }
        val isFullyRefunded = updatedItems.all { it.remainingRefundableQty <= 0.0001 }
        val newRefundedTotal = (sale.refundedAmount + refundAmount).coerceAtMost(sale.total)
        val remainingAfterRefund = (sale.creditAmount - newRefundedTotal - sale.creditPaidAmount).coerceAtLeast(0.0)
        val newCreditStatus = if ((isFullyRefunded || remainingAfterRefund <= 0.01) && sale.creditStatus == "UNPAID") "PAID" else sale.creditStatus
        val updatedSale = sale.copy(
            itemsJson = com.example.data.model.SaleLineItem.listToJsonString(updatedItems),
            refundedAmount = newRefundedTotal,
            status = if (isFullyRefunded) "REFUNDED" else "PARTIAL_REFUND",
            creditStatus = newCreditStatus
        )
        dao.upsertSale(updatedSale)
        enqueueChange("sales", updatedSale.id, "UPSERT")
        val refundedItemsSummary = updatedItems.mapNotNull { item ->
            val req = (refundQuantities[item.productId] ?: 0.0)
            if (req > 0.0001) "${item.name} x${String.format(Locale.US, "%.2f", req)}" else null
        }.joinToString(", ")
        logAuditEvent(
            actionType = AuditActionType.REFUND,
            entityId = updatedSale.id,
            summary = "Refund ${updatedSale.receiptNumber}",
            details = refundedItemsSummary.ifBlank { updatedSale.status },
            amountDelta = -PosCalculations.round2(refundAmount),
            cashierName = staffName
        )
        return Result.success(updatedSale)
    }

    // --- SHIFTS, CASH DRAWER & AUDIT LOG ---

    suspend fun logAuditEvent(
        actionType: AuditActionType,
        entityId: String,
        summary: String,
        details: String,
        amountDelta: Double? = null,
        cashierName: String
    ): AuditLogEntity {
        val entry = AuditLogEntity(
            id = "aud_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            actionType = actionType.name,
            entityId = entityId.take(128),
            summary = summary.trim().take(160),
            details = details.trim().take(300),
            amountDelta = amountDelta?.let { PosCalculations.round2(it) },
            cashierName = cashierName.ifBlank { "Staff" }.take(80),
            timestampMs = System.currentTimeMillis()
        )
        dao.upsertAuditLog(entry)
        enqueueChange("audit_logs", entry.id, "UPSERT")
        return entry
    }

    suspend fun openShift(
        openingCash: Double,
        staffName: String,
        notes: String? = null
    ): Result<ShiftEntity> {
        if (openingCash < 0.0 || openingCash.isNaN()) {
            return Result.failure(IllegalArgumentException("Starting cash cannot be negative"))
        }
        val existingOpen = dao.getOpenShiftOnce()
        if (existingOpen != null) {
            return Result.failure(IllegalArgumentException("A shift is already open (opened by ${existingOpen.openedBy})"))
        }
        val now = System.currentTimeMillis()
        val shift = ShiftEntity(
            id = "shift_${UUID.randomUUID().toString().replace("-", "").take(10)}",
            openedBy = staffName.ifBlank { "Staff" },
            openedAtMs = now,
            openingCash = PosCalculations.round2(openingCash),
            status = ShiftStatus.OPEN.name,
            notes = notes?.trim()?.takeIf { it.isNotBlank() }
        )
        dao.upsertShift(shift)
        enqueueChange("shifts", shift.id, "UPSERT")
        logAuditEvent(
            actionType = AuditActionType.SHIFT_OPEN,
            entityId = shift.id,
            summary = "Shift Opened",
            details = "Starting cash: ${String.format(Locale.US, "%.2f", shift.openingCash)}${shift.notes?.let { " • $it" }.orEmpty()}",
            amountDelta = shift.openingCash,
            cashierName = shift.openedBy
        )
        return Result.success(shift)
    }

    suspend fun closeShift(
        shiftId: String,
        countedCash: Double,
        staffName: String,
        notes: String? = null
    ): Result<Pair<ShiftEntity, ZReportSummary>> {
        if (countedCash < 0.0 || countedCash.isNaN()) {
            return Result.failure(IllegalArgumentException("Counted cash cannot be negative"))
        }
        val existing = dao.getShiftById(shiftId)
            ?: return Result.failure(IllegalArgumentException("Shift not found"))
        if (existing.status == ShiftStatus.CLOSED.name) {
            return Result.failure(IllegalArgumentException("Shift is already closed"))
        }
        val now = System.currentTimeMillis()
        val allSales = dao.getAllSalesOnce()
        val allCreditPayments = dao.getAllCreditPaymentsOnce()
        val allAudits = dao.getAllAuditLogsOnce()

        val liveSummary = PosCalculations.calculateZReportSummary(
            shift = existing,
            sales = allSales,
            creditPayments = allCreditPayments,
            auditLogs = allAudits,
            nowMs = now
        )
        val roundedCounted = PosCalculations.round2(countedCash)
        val variance = PosCalculations.round2(roundedCounted - liveSummary.expectedCash)
        val mergedNotes = listOfNotNull(
            existing.notes?.takeIf { it.isNotBlank() },
            notes?.trim()?.takeIf { it.isNotBlank() }
        ).joinToString(" | ").takeIf { it.isNotBlank() }

        val closedShift = existing.copy(
            closedBy = staffName.ifBlank { "Staff" },
            closedAtMs = now,
            expectedCash = liveSummary.expectedCash,
            countedCash = roundedCounted,
            variance = variance,
            status = ShiftStatus.CLOSED.name,
            notes = mergedNotes
        )
        dao.upsertShift(closedShift)
        enqueueChange("shifts", closedShift.id, "UPSERT")

        val finalSummary = PosCalculations.calculateZReportSummary(
            shift = closedShift,
            sales = allSales,
            creditPayments = allCreditPayments,
            auditLogs = allAudits,
            nowMs = now
        )
        val varSign = if (variance >= 0.0) "+" else ""
        logAuditEvent(
            actionType = AuditActionType.SHIFT_CLOSE,
            entityId = closedShift.id,
            summary = "Shift Closed (Variance $varSign${String.format(Locale.US, "%.2f", variance)})",
            details = "Expected ${String.format(Locale.US, "%.2f", finalSummary.expectedCash)} • Counted ${String.format(Locale.US, "%.2f", roundedCounted)} • Sales ${finalSummary.salesCount}",
            amountDelta = variance,
            cashierName = closedShift.closedBy ?: staffName
        )
        return Result.success(closedShift to finalSummary)
    }

    // --- HELD ORDERS ---

    suspend fun saveHeldOrder(order: HeldOrderEntity) {
        dao.upsertHeldOrder(order)
        enqueueChange("held_orders", order.id, "UPSERT")
    }

    suspend fun deleteHeldOrder(orderId: String) {
        dao.deleteHeldOrderById(orderId)
        enqueueChange("held_orders", orderId, "DELETE")
    }

    // --- SETTINGS ---

    suspend fun saveSettings(settings: StoreSettingsEntity) {
        lastSettingsUpdatedAtMs = System.currentTimeMillis()
        dao.upsertSettings(settings)
        enqueueChange("store_settings", "default", "UPSERT")
    }

    // --- GOOGLE DRIVE SNAPSHOT SYNC ---

    suspend fun buildLocalDriveSnapshot(): DriveSnapshot {
        val queue = dao.getSyncQueueOnce()
        val deletedProducts = queue
            .filter { it.collectionName == "products" && it.action == "DELETE" }
            .associate { it.documentId to it.createdAtMs }
        val deletedStaff = queue
            .filter { it.collectionName == "staff" && it.action == "DELETE" }
            .associate { it.documentId to it.createdAtMs }
        val deletedHeldOrders = queue
            .filter { it.collectionName == "held_orders" && it.action == "DELETE" }
            .associate { it.documentId to it.createdAtMs }
        return DriveSnapshot(
            schemaVersion = 9,
            updatedAtMs = System.currentTimeMillis(),
            settingsUpdatedAtMs = lastSettingsUpdatedAtMs,
            storeSettings = dao.getSettingsOnce(),
            staff = dao.getAllStaffOnce(),
            products = dao.getAllProductsOnce(),
            sales = dao.getAllSalesOnce(),
            stockLogs = dao.getAllStockLogsOnce(),
            heldOrders = dao.getAllHeldOrdersOnce(),
            deletedProductIds = deletedProducts,
            deletedStaffIds = deletedStaff,
            deletedHeldOrderIds = deletedHeldOrders,
            creditPayments = dao.getAllCreditPaymentsOnce(),
            creditCustomers = dao.getAllCreditCustomersOnce(),
            shifts = dao.getAllShiftsOnce(),
            auditLogs = dao.getAllAuditLogsOnce(),
            loyaltyMembers = dao.getAllLoyaltyMembersOnce()
        )
    }

    suspend fun applyMergedDriveSnapshot(merged: DriveSnapshot) {
        // Apply products + remove tombstoned products
        if (merged.products.isNotEmpty()) {
            dao.upsertProducts(merged.products)
        }
        val activeProductIds = merged.products.map { it.id }.toSet()
        merged.deletedProductIds.keys.forEach { delId ->
            if (delId !in activeProductIds) {
                dao.deleteProductById(delId)
            }
        }

        // Apply sales, stock logs, held orders, Utang 2.0, shifts & audit logs
        if (merged.sales.isNotEmpty()) {
            dao.upsertSales(merged.sales)
        }
        if (merged.creditPayments.isNotEmpty()) {
            dao.upsertCreditPayments(merged.creditPayments)
        }
        if (merged.creditCustomers.isNotEmpty()) {
            dao.upsertCreditCustomers(merged.creditCustomers)
        }
        if (merged.shifts.isNotEmpty()) {
            dao.upsertShifts(merged.shifts)
        }
        if (merged.auditLogs.isNotEmpty()) {
            dao.upsertAuditLogs(merged.auditLogs)
        }
        if (merged.loyaltyMembers.isNotEmpty()) {
            dao.upsertLoyaltyMembers(merged.loyaltyMembers)
        }
        if (merged.stockLogs.isNotEmpty()) {
            dao.upsertStockLogs(merged.stockLogs)
        }
        if (merged.heldOrders.isNotEmpty()) {
            dao.upsertHeldOrders(merged.heldOrders)
        }
        val activeHeldIds = merged.heldOrders.map { it.id }.toSet()
        merged.deletedHeldOrderIds.keys.forEach { delId ->
            if (delId !in activeHeldIds) {
                dao.deleteHeldOrderById(delId)
            }
        }

        // Apply staff (preserving at least one Admin)
        if (merged.staff.any { it.role == "ADMIN" }) {
            dao.upsertStaffList(merged.staff)
            val activeStaffIds = merged.staff.map { it.id }.toSet()
            merged.deletedStaffIds.keys.forEach { delId ->
                if (delId !in activeStaffIds) {
                    dao.deleteStaffById(delId)
                }
            }
        }

        // Apply store settings while preserving local Bluetooth printer binding
        merged.storeSettings?.let { remoteSettings ->
            val local = dao.getSettingsOnce()
            dao.upsertSettings(
                remoteSettings.copy(
                    bluetoothPrinterAddress = local?.bluetoothPrinterAddress,
                    bluetoothPrinterName = local?.bluetoothPrinterName
                )
            )
            if (merged.settingsUpdatedAtMs > lastSettingsUpdatedAtMs) {
                lastSettingsUpdatedAtMs = merged.settingsUpdatedAtMs
            }
        }
    }

    /**
     * Full bi-directional Google Drive sync: pulls remote file, merges safely, uploads merged file,
     * applies merged records locally, and removes flushed sync_queue entries.
     */
    suspend fun syncWithGoogleDrive(): Result<DriveSyncOutcome> {
        val drive = driveSync
            ?: return Result.failure(IllegalStateException("Google Drive sync is unavailable"))
        val snapshotKeysBeforeSync = dao.getSyncQueueOnce().map { it.queueKey }
        val localSnapshot = buildLocalDriveSnapshot()
        val result = drive.syncSnapshot(localSnapshot)
        result.onSuccess { outcome ->
            applyMergedDriveSnapshot(outcome.mergedSnapshot)
            snapshotKeysBeforeSync.forEach { key ->
                dao.removeSyncItem(key)
            }
        }
        return result
    }

    /**
     * Pulls remote changes from Google Drive without overwriting if no local writes are pending.
     */
    suspend fun pullLatestFromGoogleDrive(): Result<DriveSyncOutcome?> {
        val drive = driveSync ?: return Result.success(null)
        val localSnapshot = buildLocalDriveSnapshot()
        val result = drive.pullAndMerge(localSnapshot)
        result.onSuccess { outcome ->
            if (outcome != null) {
                applyMergedDriveSnapshot(outcome.mergedSnapshot)
            }
        }
        return result
    }

    suspend fun getPendingSyncCount(): Int = dao.getSyncQueueOnce().size

    private suspend fun enqueueChange(collection: String, docId: String, action: String) {
        dao.enqueueSync(
            SyncQueueEntity(
                queueKey = "$collection:$docId",
                collectionName = collection,
                documentId = docId,
                action = action,
                createdAtMs = System.currentTimeMillis()
            )
        )
    }
}
