package com.example.data.remote

import android.content.Context
import com.example.R
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.DiscountType
import com.example.data.model.SaleLineItem
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class CloudSyncRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) { "User must be signed in with Google before accessing Firestore." }
        return uid
    }

    private fun sanitizeDocId(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128)
        return cleaned.ifBlank { "doc_${System.currentTimeMillis()}" }
    }

    // --- REALTIME OBSERVATION FLOWS (ONLY COLLECTED WHEN AUTHENTICATED) ---

    fun observeProducts(userId: String): Flow<List<ProductEntity>> = flow {
        require(userId.isNotBlank()) { "userId must not be blank" }
        val path = "users/$userId/products"
        emitAll(
            db.collection("users").document(userId).collection("products")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc -> docToProduct(doc) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeSales(userId: String): Flow<List<SaleEntity>> = flow {
        require(userId.isNotBlank()) { "userId must not be blank" }
        val path = "users/$userId/sales"
        emitAll(
            db.collection("users").document(userId).collection("sales")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc -> docToSale(doc) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeStoreSettings(userId: String): Flow<StoreSettingsEntity?> = flow {
        require(userId.isNotBlank()) { "userId must not be blank" }
        val path = "users/$userId/store_settings/default"
        emitAll(
            db.collection("users").document(userId).collection("store_settings").document("default")
                .snapshots()
                .map { doc -> if (doc.exists()) docToSettings(doc) else null }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeStockLogs(userId: String): Flow<List<StockLogEntity>> = flow {
        require(userId.isNotBlank()) { "userId must not be blank" }
        val path = "users/$userId/stock_logs"
        emitAll(
            db.collection("users").document(userId).collection("stock_logs")
                .snapshots()
                .map { snapshot ->
                    snapshot.documents.mapNotNull { doc -> docToStockLog(doc) }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    // --- CRASH-SAFE MUTATIONS RETURNING Result<Unit> ---

    suspend fun upsertStoreSettings(settings: StoreSettingsEntity): Result<Unit> {
        var docPath = "users/unauthenticated/store_settings/default"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid)
                .collection("store_settings").document("default")
            docPath = ref.path
            val existingSnap = ref.get().await()
            val baseMap = buildMap<String, Any> {
                put("storeName", settings.storeName.trim().ifBlank { "SwiftPOS Store" }.take(120))
                if (settings.storeAddress.isNotBlank()) put("storeAddress", settings.storeAddress.take(250))
                if (settings.storePhone.isNotBlank()) put("storePhone", settings.storePhone.take(40))
                if (settings.trnNumber.isNotBlank()) put("trnNumber", settings.trnNumber.take(60))
                put("currencyCode", settings.currencyCode.ifBlank { "AED" }.take(10))
                put("vatPercent", settings.vatPercent.coerceIn(0.0, 100.0))
                put("languageCode", settings.languageCode.ifBlank { "en" }.take(10))
                put("darkThemeMode", settings.darkThemeMode.takeIf { it in listOf("SYSTEM", "LIGHT", "DARK") } ?: "SYSTEM")
                put("paperWidthMm", if (settings.paperWidthMm == 80) 80 else 58)
                if (settings.smsTemplate.isNotBlank()) put("smsTemplate", settings.smsTemplate.take(500))
                put("updatedAt", FieldValue.serverTimestamp())
            }
            if (existingSnap.exists()) {
                ref.update(baseMap).await()
            } else {
                val createMap = baseMap + ("createdAt" to FieldValue.serverTimestamp())
                ref.set(createMap).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun upsertProduct(product: ProductEntity): Result<Unit> {
        val docId = sanitizeDocId(product.id)
        var docPath = "users/unauthenticated/products/$docId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("products").document(docId)
            docPath = ref.path
            val existingSnap = ref.get().await()
            val baseMap = buildMap<String, Any> {
                put("name", product.name.trim().ifBlank { "Unnamed Product" }.take(160))
                put("sku", product.sku.trim().take(64))
                put("barcode", product.barcode.trim().take(80))
                put("category", product.category.trim().ifBlank { "General" }.take(60))
                put("price", product.price.coerceAtLeast(0.0))
                put("cost", product.cost.coerceAtLeast(0.0))
                put("stock", product.stock.coerceAtLeast(0.0))
                put("minStock", product.minStock.coerceAtLeast(0.0))
                put("unit", product.unit.trim().ifBlank { "PCs" }.take(30))
                product.expiryDateEpochMs?.let { if (it >= 0L) put("expiryDateEpochMs", it) }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            if (existingSnap.exists()) {
                ref.update(baseMap).await()
            } else {
                ref.set(baseMap + ("createdAt" to FieldValue.serverTimestamp())).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteProduct(productId: String): Result<Unit> {
        val docId = sanitizeDocId(productId)
        var docPath = "users/unauthenticated/products/$docId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("products").document(docId)
            docPath = ref.path
            ref.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    suspend fun upsertSale(sale: SaleEntity): Result<Unit> {
        val docId = sanitizeDocId(sale.id)
        var docPath = "users/unauthenticated/sales/$docId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("sales").document(docId)
            docPath = ref.path
            val existingSnap = ref.get().await()
            val itemsList = sale.parsedItems.take(200).map { it.toFirestoreMap() }
            if (itemsList.isEmpty()) {
                return Result.failure(IllegalArgumentException("Sale must contain at least one item"))
            }

            if (!existingSnap.exists()) {
                val createMap = buildMap<String, Any> {
                    put("receiptNumber", sale.receiptNumber.trim().ifBlank { docId }.take(60))
                    put("items", itemsList)
                    put("subtotal", sale.subtotal.coerceAtLeast(0.0))
                    put("itemDiscountsTotal", sale.itemDiscountsTotal.coerceAtLeast(0.0))
                    put("orderDiscountAmount", sale.orderDiscountAmount.coerceAtLeast(0.0))
                    put("vatRate", sale.vatRate.coerceIn(0.0, 100.0))
                    put("vatAmount", sale.vatAmount.coerceAtLeast(0.0))
                    put("total", sale.total.coerceAtLeast(0.0))
                    put("paymentMethod", sale.paymentMethod)
                    put("cashPaid", sale.cashPaid.coerceAtLeast(0.0))
                    put("cardPaid", sale.cardPaid.coerceAtLeast(0.0))
                    put("creditAmount", sale.creditAmount.coerceAtLeast(0.0))
                    put("creditStatus", sale.creditStatus)
                    sale.customerName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("customerName", it.take(120)) }
                    sale.customerPhone?.trim()?.takeIf { it.isNotEmpty() }?.let { put("customerPhone", it.take(40)) }
                    put("cashierName", sale.cashierName.trim().ifBlank { "Staff" }.take(80))
                    put("status", sale.status)
                    put("refundedAmount", sale.refundedAmount.coerceAtLeast(0.0))
                    put("saleTimestampMs", sale.timestampMs.coerceAtLeast(0L))
                    sale.notes?.trim()?.takeIf { it.isNotEmpty() }?.let { put("notes", it.take(300)) }
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                ref.set(createMap).await()
            } else {
                val existingStatus = existingSnap.getString("status") ?: "COMPLETED"
                val existingCreditStatus = existingSnap.getString("creditStatus") ?: "NONE"
                if (existingCreditStatus == "UNPAID" && sale.creditStatus == "PAID" && existingStatus == sale.status) {
                    // Action 1: Mark credit paid
                    ref.update(
                        mapOf(
                            "creditStatus" to "PAID",
                            "cashPaid" to sale.cashPaid.coerceAtLeast(0.0),
                            "cardPaid" to sale.cardPaid.coerceAtLeast(0.0),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else if (existingStatus != "REFUNDED" && sale.status in listOf("PARTIAL_REFUND", "REFUNDED")) {
                    // Action 2: Process refund
                    ref.update(
                        mapOf(
                            "status" to sale.status,
                            "refundedAmount" to sale.refundedAmount.coerceAtLeast(0.0),
                            "items" to itemsList,
                            "creditStatus" to sale.creditStatus,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createStockLog(log: StockLogEntity): Result<Unit> {
        val docId = sanitizeDocId(log.id)
        var docPath = "users/unauthenticated/stock_logs/$docId"
        return try {
            val uid = requireUserId()
            val ref = db.collection("users").document(uid).collection("stock_logs").document(docId)
            docPath = ref.path
            val existingSnap = ref.get().await()
            if (!existingSnap.exists()) {
                val payload = mapOf(
                    "productId" to log.productId.take(128),
                    "productName" to log.productName.ifBlank { "Product" }.take(160),
                    "delta" to log.delta,
                    "newStock" to log.newStock.coerceAtLeast(0.0),
                    "reason" to log.reason.ifBlank { "Adjustment" }.take(120),
                    "staffName" to log.staffName.ifBlank { "Staff" }.take(80),
                    "loggedAtMs" to log.timestampMs.coerceAtLeast(0L),
                    "createdAt" to FieldValue.serverTimestamp()
                )
                ref.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    // --- SAFE DESERIALIZERS (ESTIMATE TIMESTAMPS + NUMBER COERCION) ---

    private fun docToProduct(doc: DocumentSnapshot): ProductEntity? {
        val data = doc.data ?: return null
        val updatedAtMs = doc.getTimestamp("updatedAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            ?.toDate()?.time ?: System.currentTimeMillis()
        return ProductEntity(
            id = doc.id,
            name = (data["name"] as? String).orEmpty().ifBlank { return null },
            sku = (data["sku"] as? String).orEmpty(),
            barcode = (data["barcode"] as? String).orEmpty(),
            category = (data["category"] as? String).orEmpty().ifBlank { "General" },
            price = (data["price"] as? Number)?.toDouble() ?: 0.0,
            cost = (data["cost"] as? Number)?.toDouble() ?: 0.0,
            stock = (data["stock"] as? Number)?.toDouble() ?: 0.0,
            minStock = (data["minStock"] as? Number)?.toDouble() ?: 5.0,
            unit = (data["unit"] as? String).orEmpty().ifBlank { "PCs" },
            expiryDateEpochMs = (data["expiryDateEpochMs"] as? Number)?.toLong(),
            updatedAtMs = updatedAtMs
        )
    }

    private fun docToSale(doc: DocumentSnapshot): SaleEntity? {
        val data = doc.data ?: return null
        val rawItems = (data["items"] as? List<*>) ?: emptyList<Any>()
        val parsedItems = rawItems.mapNotNull { entry ->
            val m = entry as? Map<*, *> ?: return@mapNotNull null
            SaleLineItem(
                productId = (m["productId"] as? String).orEmpty(),
                name = (m["name"] as? String).orEmpty(),
                unit = (m["unit"] as? String).orEmpty().ifBlank { "PCs" },
                quantity = (m["quantity"] as? Number)?.toDouble() ?: 1.0,
                unitPrice = (m["unitPrice"] as? Number)?.toDouble() ?: 0.0,
                discountAmount = (m["discountAmount"] as? Number)?.toDouble() ?: 0.0,
                refundedQty = (m["refundedQty"] as? Number)?.toDouble() ?: 0.0
            )
        }
        val orderDiscount = (data["orderDiscountAmount"] as? Number)?.toDouble() ?: 0.0
        return SaleEntity(
            id = doc.id,
            receiptNumber = (data["receiptNumber"] as? String).orEmpty().ifBlank { doc.id },
            itemsJson = SaleLineItem.listToJsonString(parsedItems),
            subtotal = (data["subtotal"] as? Number)?.toDouble() ?: 0.0,
            itemDiscountsTotal = (data["itemDiscountsTotal"] as? Number)?.toDouble() ?: 0.0,
            orderDiscountType = if (orderDiscount > 0.0) DiscountType.FIXED.name else DiscountType.NONE.name,
            orderDiscountValue = orderDiscount,
            orderDiscountAmount = orderDiscount,
            vatRate = (data["vatRate"] as? Number)?.toDouble() ?: 0.0,
            vatAmount = (data["vatAmount"] as? Number)?.toDouble() ?: 0.0,
            total = (data["total"] as? Number)?.toDouble() ?: 0.0,
            paymentMethod = (data["paymentMethod"] as? String).orEmpty().ifBlank { "CASH" },
            cashPaid = (data["cashPaid"] as? Number)?.toDouble() ?: 0.0,
            cardPaid = (data["cardPaid"] as? Number)?.toDouble() ?: 0.0,
            creditAmount = (data["creditAmount"] as? Number)?.toDouble() ?: 0.0,
            creditStatus = (data["creditStatus"] as? String).orEmpty().ifBlank { "NONE" },
            customerName = data["customerName"] as? String,
            customerPhone = data["customerPhone"] as? String,
            cashierName = (data["cashierName"] as? String).orEmpty().ifBlank { "Staff" },
            status = (data["status"] as? String).orEmpty().ifBlank { "COMPLETED" },
            refundedAmount = (data["refundedAmount"] as? Number)?.toDouble() ?: 0.0,
            timestampMs = (data["saleTimestampMs"] as? Number)?.toLong() ?: System.currentTimeMillis(),
            notes = data["notes"] as? String
        )
    }

    private fun docToSettings(doc: DocumentSnapshot): StoreSettingsEntity? {
        val data = doc.data ?: return null
        return StoreSettingsEntity(
            id = "default",
            storeName = (data["storeName"] as? String).orEmpty().ifBlank { "SwiftPOS Store" },
            storeAddress = (data["storeAddress"] as? String).orEmpty(),
            storePhone = (data["storePhone"] as? String).orEmpty(),
            trnNumber = (data["trnNumber"] as? String).orEmpty(),
            currencyCode = (data["currencyCode"] as? String).orEmpty().ifBlank { "AED" },
            vatPercent = (data["vatPercent"] as? Number)?.toDouble() ?: 5.0,
            languageCode = (data["languageCode"] as? String).orEmpty().ifBlank { "en" },
            darkThemeMode = (data["darkThemeMode"] as? String).orEmpty().ifBlank { "SYSTEM" },
            paperWidthMm = (data["paperWidthMm"] as? Number)?.toInt() ?: 58,
            smsTemplate = (data["smsTemplate"] as? String).orEmpty()
                .ifBlank { StoreSettingsEntity().smsTemplate }
        )
    }

    private fun docToStockLog(doc: DocumentSnapshot): StockLogEntity? {
        val data = doc.data ?: return null
        return StockLogEntity(
            id = doc.id,
            productId = (data["productId"] as? String).orEmpty(),
            productName = (data["productName"] as? String).orEmpty(),
            delta = (data["delta"] as? Number)?.toDouble() ?: 0.0,
            newStock = (data["newStock"] as? Number)?.toDouble() ?: 0.0,
            reason = (data["reason"] as? String).orEmpty(),
            staffName = (data["staffName"] as? String).orEmpty(),
            timestampMs = (data["loggedAtMs"] as? Number)?.toLong() ?: System.currentTimeMillis()
        )
    }
}
