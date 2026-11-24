package com.example.viewmodel

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.HeldOrderEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.CartItem
import com.example.data.model.CartTotals
import com.example.data.model.CreditCustomerSummary
import com.example.data.model.CreditStatus
import com.example.data.model.DiscountType
import com.example.data.model.ExpiryAlertItem
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.model.RecentCreditCustomer
import com.example.data.model.SaleLineItem
import com.example.data.model.SaleStatus
import com.example.data.model.StaffRole
import com.example.data.model.SyncConnectionState
import com.example.data.model.SyncStatusUi
import com.example.data.remote.CloudSyncRepository
import com.example.data.remote.GoogleAuthHelper
import com.example.data.repository.PosRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed interface PosUiEvent {
    data class ShowMessage(val message: String, val isWarning: Boolean = false) : PosUiEvent
    data class SendCreditSms(val phone: String, val message: String) : PosUiEvent
    data class OpenReceipt(val sale: SaleEntity) : PosUiEvent
}

class SwiftPosViewModel(
    private val repository: PosRepository,
    private val cloudSync: CloudSyncRepository?,
    appContext: Context? = null
) : ViewModel() {

    private val _currentStaff = MutableStateFlow<StaffEntity?>(null)
    val currentStaff: StateFlow<StaffEntity?> = _currentStaff.asStateFlow()

    private val _firebaseUser = MutableStateFlow<FirebaseUser?>(null)
    val firebaseUser: StateFlow<FirebaseUser?> = _firebaseUser.asStateFlow()

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isSyncingNow = MutableStateFlow(false)
    private val _lastSyncedAtMs = MutableStateFlow<Long?>(null)
    private val _syncError = MutableStateFlow<String?>(null)

    private val _events = MutableSharedFlow<PosUiEvent>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    // Core persisted streams
    val staffList: StateFlow<List<StaffEntity>> = repository.staff
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val products: StateFlow<List<ProductEntity>> = repository.products
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val stockLogs: StateFlow<List<StockLogEntity>> = repository.stockLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sales: StateFlow<List<SaleEntity>> = repository.sales
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val heldOrders: StateFlow<List<HeldOrderEntity>> = repository.heldOrders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<StoreSettingsEntity> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StoreSettingsEntity())

    val syncQueue = repository.syncQueue
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Cart state
    private val _cartItems = MutableStateFlow<List<CartItem>>(emptyList())
    val cartItems: StateFlow<List<CartItem>> = _cartItems.asStateFlow()

    private val _orderDiscountType = MutableStateFlow(DiscountType.NONE)
    val orderDiscountType: StateFlow<DiscountType> = _orderDiscountType.asStateFlow()

    private val _orderDiscountValue = MutableStateFlow(0.0)
    val orderDiscountValue: StateFlow<Double> = _orderDiscountValue.asStateFlow()

    val cartTotals: StateFlow<CartTotals> = combine(
        _cartItems,
        _orderDiscountType,
        _orderDiscountValue,
        settings
    ) { items, discType, discVal, st ->
        PosCalculations.calculateCartTotals(items, discType, discVal, st.vatPercent)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        PosCalculations.calculateCartTotals(emptyList(), DiscountType.NONE, 0.0, 5.0)
    )

    // Derived alerts
    val expiryAlerts: StateFlow<List<ExpiryAlertItem>> = products.combine(settings) { list, _ ->
        val now = System.currentTimeMillis()
        list.mapNotNull { p ->
            val exp = p.expiryDateEpochMs ?: return@mapNotNull null
            if (!PosCalculations.isExpiringWithin30Days(exp, now)) return@mapNotNull null
            val days = PosCalculations.daysUntilExpiry(exp, now)
            ExpiryAlertItem(
                productId = p.id,
                productName = p.name,
                unit = p.unit,
                stock = p.stock,
                expiryDateEpochMs = exp,
                daysRemaining = days,
                isExpired = exp < now
            )
        }.sortedBy { it.expiryDateEpochMs }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentCreditCustomers: StateFlow<List<RecentCreditCustomer>> = sales.combine(settings) { allSales, _ ->
        allSales
            .filter { !it.customerName.isNullOrBlank() && !it.customerPhone.isNullOrBlank() }
            .distinctBy { "${it.customerName?.lowercase(Locale.US)}|${it.customerPhone}" }
            .take(8)
            .map { RecentCreditCustomer(it.customerName!!, it.customerPhone!!) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncStatus: StateFlow<SyncStatusUi> = combine(
        _firebaseUser,
        _isOnline,
        _isSyncingNow,
        syncQueue,
        _lastSyncedAtMs
    ) { user, online, syncing, queue, lastSync ->
        val state = when {
            user == null -> SyncConnectionState.LOCAL_ONLY
            syncing -> SyncConnectionState.SYNCING
            !online -> SyncConnectionState.OFFLINE_QUEUED
            _syncError.value != null -> SyncConnectionState.ERROR
            else -> SyncConnectionState.CLOUD_LIVE
        }
        SyncStatusUi(
            state = state,
            pendingCount = queue.size,
            ownerEmail = user?.email,
            lastSyncedAtMs = lastSync,
            errorMessage = _syncError.value
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SyncStatusUi())

    private var cloudListenersJob: Job? = null
    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null
    private val connectivityManager: ConnectivityManager? =
        appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    init {
        viewModelScope.launch {
            repository.initializeDefaults()
        }
        observeAuthAndCloud()
        registerNetworkMonitor()
    }

    private fun observeAuthAndCloud() {
        val auth = try {
            Firebase.auth
        } catch (_: Exception) {
            null
        } ?: return

        viewModelScope.launch {
            GoogleAuthHelper.authStateFlow(auth).collect { user ->
                _firebaseUser.value = user
                if (user != null && user.uid.isNotBlank()) {
                    startCloudSyncSession(user.uid)
                } else {
                    stopCloudSyncSession()
                }
            }
        }
    }

    private fun registerNetworkMonitor() {
        val cm = connectivityManager ?: return
        try {
            val activeNet = cm.activeNetwork
            val caps = cm.getNetworkCapabilities(activeNet)
            _isOnline.value = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _isOnline.value = true
                    if (_firebaseUser.value != null) {
                        flushPendingSync()
                    }
                }

                override fun onLost(network: Network) {
                    _isOnline.value = false
                }
            }
            connectivityCallback = cb
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
        } catch (e: Exception) {
            Log.w("SwiftPosVM", "Network monitor unavailable: ${e.message}")
        }
    }

    private fun startCloudSyncSession(uid: String) {
        stopCloudSyncSession()
        val sync = cloudSync ?: return
        _syncError.value = null

        // Push any locally queued offline mutations immediately
        viewModelScope.launch {
            repository.enqueueFullLocalSnapshot()
            flushPendingSync()
        }

        // Attach real-time Firestore snapshot listeners (strictly authenticated with non-blank uid)
        cloudListenersJob = viewModelScope.launch {
            launch {
                sync.observeProducts(uid)
                    .catch { error -> handleCloudStreamError("products", error) }
                    .collect { remote ->
                        repository.mergeRemoteProducts(remote)
                        _lastSyncedAtMs.value = System.currentTimeMillis()
                    }
            }
            launch {
                sync.observeSales(uid)
                    .catch { error -> handleCloudStreamError("sales", error) }
                    .collect { remote ->
                        repository.mergeRemoteSales(remote)
                        _lastSyncedAtMs.value = System.currentTimeMillis()
                    }
            }
            launch {
                sync.observeStoreSettings(uid)
                    .catch { error -> handleCloudStreamError("store_settings", error) }
                    .collect { remote ->
                        if (remote != null) {
                            repository.mergeRemoteSettings(remote)
                            _lastSyncedAtMs.value = System.currentTimeMillis()
                        }
                    }
            }
            launch {
                sync.observeStockLogs(uid)
                    .catch { error -> handleCloudStreamError("stock_logs", error) }
                    .collect { remote ->
                        repository.mergeRemoteStockLogs(remote)
                        _lastSyncedAtMs.value = System.currentTimeMillis()
                    }
            }
        }
    }

    private fun handleCloudStreamError(streamName: String, error: Throwable) {
        val firestoreError = generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
        if (firestoreError == null && error is CancellationException) throw error
        val root = firestoreError ?: error
        Log.w("SwiftPosVM", "Cloud stream error ($streamName): ${root.message}", root)
        _syncError.value = root.localizedMessage ?: "Cloud sync paused"
    }

    fun stopCloudSyncSession() {
        cloudListenersJob?.cancel()
        cloudListenersJob = null
        _syncError.value = null
    }

    fun flushPendingSync() {
        if (_firebaseUser.value == null || cloudSync == null) return
        viewModelScope.launch {
            _isSyncingNow.value = true
            _syncError.value = null
            val res = repository.flushSyncQueue()
            _isSyncingNow.value = false
            res.onSuccess {
                _lastSyncedAtMs.value = System.currentTimeMillis()
            }.onFailure { err ->
                _syncError.value = err.localizedMessage ?: "Sync error"
            }
        }
    }

    fun forceFullCloudSync() {
        if (_firebaseUser.value == null) {
            emitMessage("Sign in with Google first to sync with cloud", isWarning = true)
            return
        }
        viewModelScope.launch {
            repository.enqueueFullLocalSnapshot()
            flushPendingSync()
            emitMessage("Cloud sync completed")
        }
    }

    // --- PIN AUTHENTICATION ---

    fun loginWithPin(pin: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val staff = repository.authenticatePin(pin)
            if (staff != null) {
                _currentStaff.value = staff
                onResult(true)
            } else {
                onResult(false)
            }
        }
    }

    fun lockRegister() {
        _currentStaff.value = null
    }

    fun addStaff(name: String, role: StaffRole, pin: String, confirmPin: String, onComplete: (Result<StaffEntity>) -> Unit) {
        if (pin != confirmPin) {
            onComplete(Result.failure(IllegalArgumentException("PIN and confirmation do not match")))
            return
        }
        viewModelScope.launch {
            val res = repository.addStaff(name, role.name, pin)
            onComplete(res)
        }
    }

    fun updateStaffPin(staffId: String, newPin: String, confirmPin: String, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val res = repository.updateStaffPin(staffId, newPin, confirmPin)
            if (res.isSuccess && _currentStaff.value?.id == staffId) {
                _currentStaff.value = _currentStaff.value?.copy(pin = newPin.trim())
            }
            onComplete(res)
        }
    }

    fun deleteStaff(staffId: String, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val res = repository.deleteStaff(staffId)
            onComplete(res)
        }
    }

    // --- CART & REGISTER OPERATIONS ---

    fun addProductToCart(product: ProductEntity) {
        val now = System.currentTimeMillis()
        if (PosCalculations.isExpired(product.expiryDateEpochMs, now)) {
            emitMessage("WARNING: ${product.name} is EXPIRED!", isWarning = true)
        } else if (PosCalculations.isExpiringWithin30Days(product.expiryDateEpochMs, now)) {
            val days = PosCalculations.daysUntilExpiry(product.expiryDateEpochMs!!, now)
            emitMessage("Notice: ${product.name} expires in $days day(s)", isWarning = true)
        }

        val current = _cartItems.value.toMutableList()
        val idx = current.indexOfFirst { it.productId == product.id }
        if (idx >= 0) {
            val item = current[idx]
            current[idx] = item.copy(quantity = item.quantity + 1.0)
        } else {
            current.add(
                CartItem(
                    productId = product.id,
                    name = product.name,
                    sku = product.sku,
                    unit = product.unit,
                    unitPrice = product.price,
                    quantity = 1.0,
                    expiryDateEpochMs = product.expiryDateEpochMs
                )
            )
        }
        _cartItems.value = current
    }

    fun handleBarcodeScanned(code: String, onNotFound: (String) -> Unit) {
        val clean = code.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            val found = repository.findProductByCode(clean)
            if (found != null) {
                addProductToCart(found)
                emitMessage("Added ${found.name} (${found.unit})")
            } else {
                onNotFound(clean)
            }
        }
    }

    fun linkBarcodeToProduct(productId: String, barcode: String) {
        viewModelScope.launch {
            val target = products.value.firstOrNull { it.id == productId } ?: return@launch
            val updated = target.copy(barcode = barcode.trim())
            repository.saveProduct(updated, isCloudReady())
            addProductToCart(updated)
            emitMessage("Linked barcode $barcode to ${updated.name}")
        }
    }

    fun updateCartItemQuantity(productId: String, newQty: Double) {
        if (newQty <= 0.0) {
            removeCartItem(productId)
            return
        }
        _cartItems.value = _cartItems.value.map {
            if (it.productId == productId) it.copy(quantity = newQty) else it
        }
    }

    fun updateCartItemDiscount(productId: String, type: DiscountType, value: Double) {
        _cartItems.value = _cartItems.value.map {
            if (it.productId == productId) it.copy(discountType = type, discountValue = value.coerceAtLeast(0.0))
            else it
        }
    }

    fun removeCartItem(productId: String) {
        _cartItems.value = _cartItems.value.filterNot { it.productId == productId }
    }

    fun setOrderDiscount(type: DiscountType, value: Double) {
        _orderDiscountType.value = type
        _orderDiscountValue.value = value.coerceAtLeast(0.0)
    }

    fun clearCart() {
        _cartItems.value = emptyList()
        _orderDiscountType.value = DiscountType.NONE
        _orderDiscountValue.value = 0.0
    }

    // --- HOLD / RESUME ORDERS ---

    fun holdCurrentOrder(label: String) {
        val items = _cartItems.value
        if (items.isEmpty()) return
        viewModelScope.launch {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("productId", item.productId)
                        put("name", item.name)
                        put("sku", item.sku)
                        put("unit", item.unit)
                        put("unitPrice", item.unitPrice)
                        put("quantity", item.quantity)
                        put("discountType", item.discountType.name)
                        put("discountValue", item.discountValue)
                        item.expiryDateEpochMs?.let { put("expiryDateEpochMs", it) }
                    }
                )
            }
            val order = HeldOrderEntity(
                id = "hold_${UUID.randomUUID().toString().replace("-", "").take(10)}",
                label = label.trim().ifBlank { "Order ${SimpleDateFormat("HH:mm", Locale.US).format(Date())}" },
                itemsJson = arr.toString(),
                orderDiscountType = _orderDiscountType.value.name,
                orderDiscountValue = _orderDiscountValue.value
            )
            repository.saveHeldOrder(order)
            clearCart()
            emitMessage("Order placed on hold")
        }
    }

    fun resumeHeldOrder(order: HeldOrderEntity) {
        viewModelScope.launch {
            try {
                val arr = JSONArray(order.itemsJson)
                val restored = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    CartItem(
                        productId = o.optString("productId"),
                        name = o.optString("name"),
                        sku = o.optString("sku"),
                        unit = o.optString("unit", "PCs"),
                        unitPrice = o.optDouble("unitPrice", 0.0),
                        quantity = o.optDouble("quantity", 1.0),
                        discountType = DiscountType.entries.firstOrNull { it.name == o.optString("discountType") }
                            ?: DiscountType.NONE,
                        discountValue = o.optDouble("discountValue", 0.0),
                        expiryDateEpochMs = if (o.has("expiryDateEpochMs")) o.optLong("expiryDateEpochMs") else null
                    )
                }
                _cartItems.value = restored
                _orderDiscountType.value = DiscountType.entries.firstOrNull { it.name == order.orderDiscountType }
                    ?: DiscountType.NONE
                _orderDiscountValue.value = order.orderDiscountValue
                repository.deleteHeldOrder(order.id)
                emitMessage("Resumed ${order.label}")
            } catch (_: Exception) {
                emitMessage("Failed to resume held order", isWarning = true)
            }
        }
    }

    fun deleteHeldOrder(orderId: String) {
        viewModelScope.launch {
            repository.deleteHeldOrder(orderId)
        }
    }

    // --- CHECKOUT & CREDIT (UTANG) ---

    fun completeCheckout(
        paymentMethod: PaymentMethod,
        cashTendered: Double,
        cardPaid: Double,
        customerName: String?,
        customerPhone: String?,
        notes: String?,
        sendAutoSms: Boolean
    ) {
        val items = _cartItems.value
        if (items.isEmpty()) return
        val totals = cartTotals.value
        val st = settings.value
        val cashier = _currentStaff.value?.name ?: "Admin"
        val now = System.currentTimeMillis()
        val receiptNo = "INV-${SimpleDateFormat("yyMMdd-HHmmss", Locale.US).format(Date(now))}"

        val lineItems = items.map {
            SaleLineItem(
                productId = it.productId,
                name = it.name,
                unit = it.unit,
                quantity = it.quantity,
                unitPrice = it.unitPrice,
                discountAmount = it.lineDiscountAmount,
                refundedQty = 0.0
            )
        }

        val finalCash = when (paymentMethod) {
            PaymentMethod.CASH -> totals.grandTotal
            PaymentMethod.SPLIT -> cashTendered.coerceIn(0.0, totals.grandTotal)
            else -> 0.0
        }
        val finalCard = when (paymentMethod) {
            PaymentMethod.CARD -> totals.grandTotal
            PaymentMethod.SPLIT -> cardPaid.coerceIn(0.0, totals.grandTotal)
            else -> 0.0
        }
        val finalCredit = if (paymentMethod == PaymentMethod.CREDIT) totals.grandTotal else 0.0
        val creditStatus = if (paymentMethod == PaymentMethod.CREDIT) CreditStatus.UNPAID else CreditStatus.NONE

        val sale = SaleEntity(
            id = "sale_${UUID.randomUUID().toString().replace("-", "").take(12)}",
            receiptNumber = receiptNo,
            itemsJson = SaleLineItem.listToJsonString(lineItems),
            subtotal = totals.grossSubtotal,
            itemDiscountsTotal = totals.itemDiscountsTotal,
            orderDiscountType = _orderDiscountType.value.name,
            orderDiscountValue = _orderDiscountValue.value,
            orderDiscountAmount = totals.orderDiscountAmount,
            vatRate = totals.vatRate,
            vatAmount = totals.vatAmount,
            total = totals.grandTotal,
            paymentMethod = paymentMethod.name,
            cashPaid = finalCash,
            cardPaid = finalCard,
            creditAmount = finalCredit,
            creditStatus = creditStatus.name,
            customerName = customerName?.trim()?.takeIf { it.isNotEmpty() },
            customerPhone = customerPhone?.trim()?.takeIf { it.isNotEmpty() },
            cashierName = cashier,
            status = SaleStatus.COMPLETED.name,
            refundedAmount = 0.0,
            timestampMs = now,
            notes = notes?.trim()?.takeIf { it.isNotEmpty() }
        )

        viewModelScope.launch {
            repository.saveSaleAndDeductStock(sale, isCloudReady())
            clearCart()
            _events.emit(PosUiEvent.OpenReceipt(sale))

            if (paymentMethod == PaymentMethod.CREDIT && sendAutoSms && !sale.customerPhone.isNullOrBlank()) {
                val smsText = com.example.util.SmsHelper.buildCreditNoticeForSale(st, sale)
                _events.emit(PosUiEvent.SendCreditSms(sale.customerPhone, smsText))
            }
        }
    }

    // --- INVENTORY OPERATIONS ---

    fun saveProduct(product: ProductEntity) {
        viewModelScope.launch {
            repository.saveProduct(product, isCloudReady())
            emitMessage("Saved ${product.name}")
        }
    }

    fun deleteProduct(product: ProductEntity) {
        viewModelScope.launch {
            repository.deleteProduct(product.id, isCloudReady())
            emitMessage("Deleted ${product.name}")
        }
    }

    fun adjustStock(productId: String, delta: Double, reason: String) {
        val staff = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.adjustStock(productId, delta, reason, staff, isCloudReady())
            res.onSuccess { p ->
                emitMessage("Updated ${p.name} stock to ${com.example.util.SmsHelper.formatQuantity(p.stock)} ${p.unit}")
            }.onFailure { err ->
                emitMessage(err.message ?: "Stock update failed", isWarning = true)
            }
        }
    }

    fun importProducts(imported: List<ProductEntity>) {
        if (imported.isEmpty()) {
            emitMessage("No valid products found in CSV", isWarning = true)
            return
        }
        viewModelScope.launch {
            repository.importProducts(imported, isCloudReady())
            emitMessage("Imported ${imported.size} products")
        }
    }

    // --- HISTORY, CREDIT COLLECTION & REFUNDS ---

    fun markCreditPaid(sale: SaleEntity, paidViaCard: Boolean) {
        viewModelScope.launch {
            val res = repository.markCreditPaid(sale.id, paidViaCard, isCloudReady())
            res.onSuccess {
                emitMessage("Credit ${sale.receiptNumber} marked as PAID")
            }.onFailure { err ->
                emitMessage(err.message ?: "Failed to update credit", isWarning = true)
            }
        }
    }

    fun processRefund(sale: SaleEntity, refundQuantities: Map<String, Double>) {
        val refundAmount = PosCalculations.calculateRefundAmount(
            saleItems = sale.parsedItems,
            refundQuantities = refundQuantities,
            vatRate = sale.vatRate
        )
        if (refundAmount <= 0.0) {
            emitMessage("Select at least one item quantity to refund", isWarning = true)
            return
        }
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.processRefund(sale.id, refundQuantities, refundAmount, staffName, isCloudReady())
            res.onSuccess {
                emitMessage("Refund processed & stock restored")
            }.onFailure { err ->
                emitMessage(err.message ?: "Refund failed", isWarning = true)
            }
        }
    }

    // --- SETTINGS ---

    fun updateSettings(updated: StoreSettingsEntity) {
        viewModelScope.launch {
            repository.saveSettings(updated, isCloudReady())
        }
    }

    // --- REPORTS CREDIT SUMMARY HELPER ---

    fun computeCreditCustomerSummaries(allSales: List<SaleEntity>, unpaidOnly: Boolean): List<CreditCustomerSummary> {
        val creditSales = allSales.filter {
            it.paymentMethod == PaymentMethod.CREDIT.name &&
                (!unpaidOnly || it.creditStatus == CreditStatus.UNPAID.name)
        }
        return creditSales
            .groupBy { "${it.customerName.orEmpty().trim().lowercase(Locale.US)}|${it.customerPhone.orEmpty().trim()}" }
            .values
            .map { group ->
                val first = group.first()
                val totalCredit = group.sumOf { (it.creditAmount - it.refundedAmount).coerceAtLeast(0.0) }
                val unpaid = group
                    .filter { it.creditStatus == CreditStatus.UNPAID.name }
                    .sumOf { (it.creditAmount - it.refundedAmount).coerceAtLeast(0.0) }
                val paid = (totalCredit - unpaid).coerceAtLeast(0.0)
                CreditCustomerSummary(
                    customerName = first.customerName?.ifBlank { "Unnamed Customer" } ?: "Unnamed Customer",
                    customerPhone = first.customerPhone.orEmpty(),
                    totalCreditAmount = PosCalculations.round2(totalCredit),
                    unpaidAmount = PosCalculations.round2(unpaid),
                    paidAmount = PosCalculations.round2(paid),
                    ordersCount = group.size,
                    unpaidOrdersCount = group.count { it.creditStatus == CreditStatus.UNPAID.name },
                    latestTimestampMs = group.maxOf { it.timestampMs }
                )
            }
            .sortedByDescending { it.unpaidAmount }
    }

    fun emitMessage(message: String, isWarning: Boolean = false) {
        _events.tryEmit(PosUiEvent.ShowMessage(message, isWarning))
    }

    private fun isCloudReady(): Boolean = _firebaseUser.value != null && _isOnline.value

    override fun onCleared() {
        super.onCleared()
        stopCloudSyncSession()
        connectivityCallback?.let { cb ->
            try {
                connectivityManager?.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        fun provideFactory(appContext: Context): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    val db = SwiftPosDatabase.getInstance(appContext)
                    val cloud = try {
                        CloudSyncRepository(appContext)
                    } catch (e: Exception) {
                        Log.w("SwiftPosVM", "CloudSyncRepository init skipped: ${e.message}")
                        null
                    }
                    val repo = PosRepository(db.dao(), cloud)
                    return SwiftPosViewModel(repo, cloud, appContext) as T
                }
            }
    }
}
