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
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.AuditActionType
import com.example.data.model.CartItem
import com.example.data.model.CartTotals
import com.example.data.model.CreditCustomerSummary
import com.example.data.model.CreditLimitCheckResult
import com.example.data.model.CreditStatus
import com.example.data.model.CustomerLedgerAccount
import com.example.data.model.DiscountType
import com.example.data.model.ExpiryAlertItem
import com.example.data.model.ExpiryMarkdownEngine
import com.example.data.model.LoyaltyEngine
import com.example.data.model.PaymentMethod
import com.example.data.model.PosCalculations
import com.example.data.model.RecentCreditCustomer
import com.example.data.model.SaleLineItem
import com.example.data.model.SaleStatus
import com.example.data.model.ShiftStatus
import com.example.data.model.StaffRole
import com.example.data.model.SyncConnectionState
import com.example.data.model.SyncStatusUi
import com.example.data.model.ZReportSummary
import com.example.data.remote.DriveSession
import com.example.data.remote.GoogleDriveAuthManager
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.data.repository.PosRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

import com.example.util.DailyDigestScheduler

sealed interface PosUiEvent {
    data class ShowMessage(val message: String, val isWarning: Boolean = false) : PosUiEvent
    data class SendCreditSms(val phone: String, val message: String) : PosUiEvent
    data class OpenReceipt(val sale: SaleEntity) : PosUiEvent
}

class SwiftPosViewModel(
    private val repository: PosRepository,
    private val driveSync: GoogleDriveSyncRepository?,
    appContext: Context? = null
) : ViewModel() {

    private val appCtx: Context? = appContext?.applicationContext

    private val _currentStaff = MutableStateFlow<StaffEntity?>(null)
    val currentStaff: StateFlow<StaffEntity?> = _currentStaff.asStateFlow()

    private val _driveSession = MutableStateFlow(DriveSession())
    val driveSession: StateFlow<DriveSession> = _driveSession.asStateFlow()

    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isSyncingNow = MutableStateFlow(false)
    private val _lastSyncedAtMs = MutableStateFlow<Long?>(null)
    private val _lastSyncEvent = MutableStateFlow<String?>(null)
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

    val creditPayments: StateFlow<List<CreditPaymentEntity>> = repository.creditPayments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val creditCustomers: StateFlow<List<CreditCustomerEntity>> = repository.creditCustomers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val shifts: StateFlow<List<ShiftEntity>> = repository.shifts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeOpenShift: StateFlow<ShiftEntity?> = shifts
        .map { list -> list.firstOrNull { it.status == ShiftStatus.OPEN.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val auditLogs: StateFlow<List<AuditLogEntity>> = repository.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val loyaltyMembers: StateFlow<List<LoyaltyMemberEntity>> = repository.loyaltyMembers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val customerLedgerAccounts: StateFlow<List<CustomerLedgerAccount>> = combine(
        sales,
        creditPayments,
        creditCustomers
    ) { allSales, allPayments, allProfiles ->
        PosCalculations.buildCustomerLedgerAccounts(allSales, allPayments, allProfiles)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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

    // Derived alerts (including suggested expiry markdown prices when rules match)
    val expiryAlerts: StateFlow<List<ExpiryAlertItem>> = products.combine(settings) { list, st ->
        val now = System.currentTimeMillis()
        val maxWindowDays = ExpiryMarkdownEngine.maxConfiguredAlertDays(st)
        list.mapNotNull { p ->
            val exp = p.expiryDateEpochMs ?: return@mapNotNull null
            val days = PosCalculations.daysUntilExpiry(exp, now)
            if (days > maxWindowDays) return@mapNotNull null
            val suggestion = ExpiryMarkdownEngine.suggestMarkdown(p, st, now)
            ExpiryAlertItem(
                productId = p.id,
                productName = p.name,
                unit = p.unit,
                stock = p.stock,
                expiryDateEpochMs = exp,
                daysRemaining = days,
                isExpired = exp < now,
                currentPrice = p.price,
                suggestedDiscountPercent = suggestion?.suggestedDiscountPercent,
                suggestedMarkdownPrice = suggestion?.markdownPrice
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
        _driveSession,
        _isOnline,
        _isSyncingNow,
        syncQueue,
        _lastSyncedAtMs
    ) { session, online, syncing, queue, lastSync ->
        val state = when {
            !session.isConnected -> SyncConnectionState.LOCAL_ONLY
            syncing -> SyncConnectionState.SYNCING
            !online -> SyncConnectionState.OFFLINE_QUEUED
            _syncError.value != null -> SyncConnectionState.ERROR
            else -> SyncConnectionState.CLOUD_LIVE
        }
        SyncStatusUi(
            state = state,
            pendingCount = queue.size,
            ownerEmail = session.ownerEmail,
            lastSyncedAtMs = lastSync,
            lastSyncEvent = _lastSyncEvent.value,
            errorMessage = _syncError.value
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SyncStatusUi())

    private data class DriveSyncRequest(
        val reason: String,
        val notifyUserOnComplete: Boolean = false
    )

    private val syncMutex = Mutex()
    private val syncTriggerChannel = Channel<DriveSyncRequest>(capacity = Channel.CONFLATED)

    @Volatile
    private var lastKnownRemoteModifiedTime: String? = null

    private var remoteMonitorJob: Job? = null
    private var connectivityCallback: ConnectivityManager.NetworkCallback? = null
    private val connectivityManager: ConnectivityManager? =
        appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    init {
        viewModelScope.launch {
            repository.initializeDefaults()
        }
        appCtx?.let { ctx ->
            viewModelScope.launch {
                repository.settings
                    .distinctUntilChangedBy {
                        Triple(it.dailyDigestEnabled, it.dailyDigestHour, it.dailyDigestMinute)
                    }
                    .collect { st ->
                        DailyDigestScheduler.syncSchedule(ctx, st)
                    }
            }
        }
        startSyncWorker()
        observeDriveAuthSession()
        registerNetworkMonitor()
    }

    private fun startSyncWorker() {
        viewModelScope.launch {
            for (req in syncTriggerChannel) {
                if (!_driveSession.value.isConnected || driveSync == null) continue
                if (!_isOnline.value) {
                    _lastSyncEvent.value = "Queued offline (${req.reason})"
                    continue
                }
                syncMutex.withLock {
                    if (!_driveSession.value.isConnected || !_isOnline.value) return@withLock
                    _isSyncingNow.value = true
                    _syncError.value = null
                    val res = repository.syncWithGoogleDrive()
                    _isSyncingNow.value = false
                    res.onSuccess { outcome ->
                        lastKnownRemoteModifiedTime = outcome.remoteModifiedTime
                        _lastSyncedAtMs.value = System.currentTimeMillis()
                        _lastSyncEvent.value = req.reason
                        if (req.notifyUserOnComplete) {
                            emitMessage("Synced to Google Drive (${GoogleDriveSyncRepository.SYNC_FOLDER_NAME})")
                        }
                    }.onFailure { err ->
                        Log.w("SwiftPosVM", "Google Drive sync error (${req.reason}): ${err.message}")
                        _syncError.value = err.localizedMessage ?: "Google Drive sync failed"
                        if (req.notifyUserOnComplete) {
                            emitMessage(_syncError.value!!, isWarning = true)
                        }
                    }
                }
            }
        }
    }

    private fun observeDriveAuthSession() {
        viewModelScope.launch {
            GoogleDriveAuthManager.session.collect { session ->
                _driveSession.value = session
                if (session.isConnected) {
                    startDriveSyncSession()
                } else {
                    stopDriveSyncSession()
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
                    if (_driveSession.value.isConnected) {
                        triggerImmediateDriveSync("Reconnected — flushing offline queue")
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

    private fun startDriveSyncSession() {
        stopDriveSyncSession()
        _syncError.value = null
        // Immediate initial pull+merge+push upon connecting Google Drive
        triggerImmediateDriveSync("Google Drive connected")

        // Background owner monitoring loop (lightweight metadata check every 15s)
        remoteMonitorJob = viewModelScope.launch {
            while (isActive) {
                delay(15_000L)
                if (!_driveSession.value.isConnected || !_isOnline.value || _isSyncingNow.value) continue
                val pending = repository.getPendingSyncCount()
                if (pending > 0) {
                    triggerImmediateDriveSync("Pending changes")
                } else {
                    pollRemoteDriveUpdates()
                }
            }
        }
    }

    fun stopDriveSyncSession() {
        remoteMonitorJob?.cancel()
        remoteMonitorJob = null
        lastKnownRemoteModifiedTime = null
        driveSync?.clearCachedIds()
        _syncError.value = null
    }

    /**
     * Immediately pushes updated store data to Google Drive whenever a purchase or any change occurs.
     * Uses a conflated single-worker channel so bursts coalesce cleanly without ever dropping a sync.
     */
    fun triggerImmediateDriveSync(reason: String, notifyUserOnComplete: Boolean = false) {
        if (!_driveSession.value.isConnected || driveSync == null) return
        if (!_isOnline.value) {
            _lastSyncEvent.value = "Queued offline ($reason)"
            return
        }
        syncTriggerChannel.trySend(DriveSyncRequest(reason, notifyUserOnComplete))
    }

    private suspend fun pollRemoteDriveUpdates() {
        val drive = driveSync ?: return
        if (syncMutex.isLocked) return
        syncMutex.withLock {
            if (!_driveSession.value.isConnected || !_isOnline.value) return@withLock
            val modRes = drive.checkRemoteModifiedTime()
            modRes.onSuccess { remoteMod ->
                if (remoteMod != null && remoteMod != lastKnownRemoteModifiedTime) {
                    _isSyncingNow.value = true
                    val pullRes = repository.pullLatestFromGoogleDrive()
                    _isSyncingNow.value = false
                    pullRes.onSuccess { outcome ->
                        if (outcome != null) {
                            lastKnownRemoteModifiedTime = outcome.remoteModifiedTime ?: remoteMod
                            _lastSyncedAtMs.value = System.currentTimeMillis()
                            _lastSyncEvent.value = "Remote Drive update pulled"
                            _syncError.value = null
                        }
                    }.onFailure { err ->
                        _syncError.value = err.localizedMessage ?: "Drive pull error"
                    }
                }
            }.onFailure { err ->
                Log.w("SwiftPosVM", "Drive poll check skipped: ${err.message}")
            }
        }
    }

    fun forceFullCloudSync() {
        if (!_driveSession.value.isConnected) {
            emitMessage("Connect Google Drive first to sync your store data", isWarning = true)
            return
        }
        triggerImmediateDriveSync("Manual Drive sync", notifyUserOnComplete = true)
    }

    // --- PIN AUTHENTICATION & STAFF REGISTRATION ---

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
            if (res.isSuccess) {
                triggerImmediateDriveSync("Staff registered: ${name.trim()}")
            }
            onComplete(res)
        }
    }

    fun updateStaffPin(staffId: String, newPin: String, confirmPin: String, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val res = repository.updateStaffPin(staffId, newPin, confirmPin)
            if (res.isSuccess) {
                if (_currentStaff.value?.id == staffId) {
                    _currentStaff.value = _currentStaff.value?.copy(pin = newPin.trim())
                }
                triggerImmediateDriveSync("Staff PIN updated")
            }
            onComplete(res)
        }
    }

    fun deleteStaff(staffId: String, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            val res = repository.deleteStaff(staffId)
            if (res.isSuccess) {
                triggerImmediateDriveSync("Staff removed")
            }
            onComplete(res)
        }
    }

    // --- CART & REGISTER OPERATIONS ---

    fun addProductToCart(product: ProductEntity, forceExpiryDiscountPercent: Double? = null) {
        val now = System.currentTimeMillis()
        val st = settings.value
        val suggestion = ExpiryMarkdownEngine.suggestMarkdown(product, st, now)
        val autoPercent = when {
            forceExpiryDiscountPercent != null && forceExpiryDiscountPercent > 0.0 -> forceExpiryDiscountPercent
            st.expiryMarkdownEnabled && st.expiryAutoCartDiscount && suggestion != null -> suggestion.suggestedDiscountPercent
            else -> null
        }

        if (PosCalculations.isExpired(product.expiryDateEpochMs, now)) {
            emitMessage("WARNING: ${product.name} is EXPIRED!", isWarning = true)
        } else if (autoPercent != null && product.expiryDateEpochMs != null) {
            val days = PosCalculations.daysUntilExpiry(product.expiryDateEpochMs, now)
            val pctStr = com.example.util.SmsHelper.formatQuantity(autoPercent)
            emitMessage("Expiry auto-markdown: ${product.name} -$pctStr% (expires in ${days}d)")
        } else if (PosCalculations.isExpiringWithin30Days(product.expiryDateEpochMs, now)) {
            val days = PosCalculations.daysUntilExpiry(product.expiryDateEpochMs!!, now)
            emitMessage("Notice: ${product.name} expires in $days day(s)", isWarning = true)
        }

        val current = _cartItems.value.toMutableList()
        val idx = current.indexOfFirst { it.productId == product.id }
        if (idx >= 0) {
            val item = current[idx]
            val shouldApplyAuto = autoPercent != null && item.discountType == DiscountType.NONE
            current[idx] = item.copy(
                quantity = item.quantity + 1.0,
                discountType = if (shouldApplyAuto) DiscountType.PERCENT else item.discountType,
                discountValue = if (shouldApplyAuto) autoPercent else item.discountValue
            )
        } else {
            current.add(
                CartItem(
                    productId = product.id,
                    name = product.name,
                    sku = product.sku,
                    unit = product.unit,
                    unitPrice = product.price,
                    quantity = 1.0,
                    discountType = if (autoPercent != null) DiscountType.PERCENT else DiscountType.NONE,
                    discountValue = autoPercent ?: 0.0,
                    expiryDateEpochMs = product.expiryDateEpochMs,
                    unitCost = product.cost.takeIf { it > 0.0 }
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
            val staff = _currentStaff.value?.name ?: "Admin"
            repository.saveProduct(updated, staff)
            triggerImmediateDriveSync("Barcode linked: ${updated.name}")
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

    fun clearCart(recordVoidAudit: Boolean = true) {
        val currentItems = _cartItems.value
        val totalsSnapshot = cartTotals.value
        _cartItems.value = emptyList()
        _orderDiscountType.value = DiscountType.NONE
        _orderDiscountValue.value = 0.0
        if (recordVoidAudit && currentItems.isNotEmpty()) {
            val staffName = _currentStaff.value?.name ?: "Admin"
            val itemNames = currentItems.take(4).joinToString(", ") { "${it.name} x${com.example.util.SmsHelper.formatQuantity(it.quantity)}" }
            val extra = if (currentItems.size > 4) " +${currentItems.size - 4} more" else ""
            viewModelScope.launch {
                repository.logAuditEvent(
                    actionType = AuditActionType.VOID,
                    entityId = "cart_${System.currentTimeMillis()}",
                    summary = "Cart Voided (${currentItems.size} items)",
                    details = "$itemNames$extra",
                    amountDelta = -totalsSnapshot.grandTotal,
                    cashierName = staffName
                )
                triggerImmediateDriveSync("Cart voided")
            }
        }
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
                        item.unitCost?.let { put("unitCost", it) }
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
            clearCart(recordVoidAudit = false)
            triggerImmediateDriveSync("Order held: ${order.label}")
            emitMessage("Order placed on hold")
        }
    }

    fun resumeHeldOrder(order: HeldOrderEntity) {
        viewModelScope.launch {
            try {
                val arr = JSONArray(order.itemsJson)
                val restored = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val heldCost = if (o.has("unitCost") && !o.isNull("unitCost")) {
                        o.optDouble("unitCost", 0.0).takeIf { !it.isNaN() && it > 0.0 }
                    } else {
                        null
                    }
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
                        expiryDateEpochMs = if (o.has("expiryDateEpochMs")) o.optLong("expiryDateEpochMs") else null,
                        unitCost = heldCost
                    )
                }
                _cartItems.value = restored
                _orderDiscountType.value = DiscountType.entries.firstOrNull { it.name == order.orderDiscountType }
                    ?: DiscountType.NONE
                _orderDiscountValue.value = order.orderDiscountValue
                repository.deleteHeldOrder(order.id)
                triggerImmediateDriveSync("Held order resumed: ${order.label}")
                emitMessage("Resumed ${order.label}")
            } catch (_: Exception) {
                emitMessage("Failed to resume held order", isWarning = true)
            }
        }
    }

    fun deleteHeldOrder(orderId: String) {
        val target = heldOrders.value.firstOrNull { it.id == orderId }
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            repository.deleteHeldOrder(orderId)
            repository.logAuditEvent(
                actionType = AuditActionType.VOID,
                entityId = orderId,
                summary = "Held Order Voided: ${target?.label ?: orderId}",
                details = "Held order deleted from queue",
                amountDelta = null,
                cashierName = staffName
            )
            triggerImmediateDriveSync("Held order removed")
        }
    }

    // --- CHECKOUT & CREDIT (PURCHASE EVENTS -> IMMEDIATE DRIVE UPDATE) ---

    fun completeCheckout(
        paymentMethod: PaymentMethod,
        cashTendered: Double,
        cardPaid: Double,
        creditAmount: Double = 0.0,
        customerName: String?,
        customerPhone: String?,
        notes: String?,
        sendAutoSms: Boolean,
        creditDueDateEpochMs: Long? = null,
        qrWalletName: String? = null,
        loyaltyPhone: String? = null,
        redeemLoyaltyReward: Boolean = false,
        redeemRewardCount: Int = 1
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
                refundedQty = 0.0,
                unitCost = it.unitCost
            )
        }
        val totalCostSnapshot = PosCalculations.round2(
            lineItems.sumOf { (it.unitCost ?: 0.0).coerceAtLeast(0.0) * it.quantity }
        )
        val orderDiscountTypeSnapshot = _orderDiscountType.value.name
        val orderDiscountValueSnapshot = _orderDiscountValue.value

        val resolvedLoyaltyPhone = loyaltyPhone?.trim()?.takeIf { it.isNotBlank() }
            ?: customerPhone?.trim()?.takeIf { it.isNotBlank() }

        viewModelScope.launch {
            // Load authoritative loyalty members from Room so prior balance is never missed or overwritten
            val dbExistingMember = if (st.loyaltyEnabled && !resolvedLoyaltyPhone.isNullOrBlank()) {
                val allMembers = repository.getAllLoyaltyMembersOnce()
                LoyaltyEngine.findMemberByPhone(allMembers, resolvedLoyaltyPhone)
                    ?: LoyaltyEngine.findMemberByPhone(loyaltyMembers.value, resolvedLoyaltyPhone)
            } else {
                null
            }

            val loyaltyPreview = LoyaltyEngine.evaluateCheckout(
                orderTotalBeforeLoyalty = totals.grandTotal,
                settings = st,
                rawPhone = resolvedLoyaltyPhone,
                existingMember = dbExistingMember,
                redeemRequested = redeemLoyaltyReward,
                redeemRewardCount = redeemRewardCount
            )
            val payableTotal = loyaltyPreview?.payableTotal ?: totals.grandTotal

            val finalCash = when (paymentMethod) {
                PaymentMethod.CASH -> payableTotal
                PaymentMethod.SPLIT -> cashTendered.coerceIn(0.0, payableTotal)
                else -> 0.0
            }
            val finalCard = when (paymentMethod) {
                PaymentMethod.CARD -> payableTotal
                PaymentMethod.SPLIT -> cardPaid.coerceIn(0.0, (payableTotal - finalCash).coerceAtLeast(0.0))
                else -> 0.0
            }
            val finalQr = when (paymentMethod) {
                PaymentMethod.QR_EWALLET -> payableTotal
                else -> 0.0
            }
            val finalQrWalletName = if (paymentMethod == PaymentMethod.QR_EWALLET) {
                qrWalletName?.trim()?.takeIf { it.isNotEmpty() }?.take(60) ?: "QR E-Wallet"
            } else {
                null
            }
            val finalCredit = when (paymentMethod) {
                PaymentMethod.CREDIT -> payableTotal
                PaymentMethod.SPLIT -> creditAmount.coerceIn(0.0, (payableTotal - finalCash - finalCard).coerceAtLeast(0.0))
                else -> 0.0
            }
            val hasCredit = finalCredit > 0.005
            if (hasCredit) {
                val custKey = PosCalculations.normalizeCustomerKey(customerName, customerPhone)
                val existingAcct = customerLedgerAccounts.value.firstOrNull { it.customerKey == custKey }
                val limitCheck = PosCalculations.evaluateCreditLimit(
                    currentUnpaidBalance = existingAcct?.currentBalance ?: 0.0,
                    newCreditAmount = finalCredit,
                    creditLimit = existingAcct?.creditLimit,
                    blockWhenExceeded = existingAcct?.blockWhenExceeded ?: false
                )
                if (limitCheck is CreditLimitCheckResult.Blocked) {
                    emitMessage("Credit limit exceeded for ${customerName.orEmpty().ifBlank { "customer" }}", isWarning = true)
                    return@launch
                }
            }
            val creditStatus = if (hasCredit) CreditStatus.UNPAID else CreditStatus.NONE

            val sale = SaleEntity(
                id = "sale_${UUID.randomUUID().toString().replace("-", "").take(12)}",
                receiptNumber = receiptNo,
                itemsJson = SaleLineItem.listToJsonString(lineItems),
                subtotal = totals.grossSubtotal,
                itemDiscountsTotal = totals.itemDiscountsTotal,
                orderDiscountType = orderDiscountTypeSnapshot,
                orderDiscountValue = orderDiscountValueSnapshot,
                orderDiscountAmount = totals.orderDiscountAmount,
                vatRate = totals.vatRate,
                vatAmount = totals.vatAmount,
                total = payableTotal,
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
                notes = notes?.trim()?.takeIf { it.isNotEmpty() },
                totalCost = totalCostSnapshot,
                creditDueDateEpochMs = if (hasCredit) creditDueDateEpochMs else null,
                creditPaidAmount = 0.0,
                qrPaid = finalQr,
                qrWalletName = finalQrWalletName,
                loyaltyPhone = loyaltyPreview?.displayPhone,
                loyaltyEarned = loyaltyPreview?.earnedUnits ?: 0.0,
                loyaltyRedeemed = loyaltyPreview?.redeemedUnits ?: 0.0,
                loyaltyDiscountAmount = loyaltyPreview?.rewardDiscountApplied ?: 0.0,
                loyaltyBalanceAfter = loyaltyPreview?.newBalance
            )

            repository.saveSaleAndDeductStock(sale)
            if (loyaltyPreview != null) {
                val updatedMember = LoyaltyEngine.applyToMember(
                    existingMember = dbExistingMember,
                    preview = loyaltyPreview,
                    customerName = customerName,
                    nowMs = now
                )
                repository.upsertLoyaltyMember(updatedMember)
            }
            val totalDiscount = PosCalculations.round2(
                totals.itemDiscountsTotal + totals.orderDiscountAmount + (loyaltyPreview?.rewardDiscountApplied ?: 0.0)
            )
            if (totalDiscount > 0.005) {
                val discParts = buildList {
                    if (totals.itemDiscountsTotal > 0.005) {
                        add("Item disc: ${String.format(Locale.US, "%.2f", totals.itemDiscountsTotal)}")
                    }
                    if (totals.orderDiscountAmount > 0.005) {
                        add("Order disc ($orderDiscountTypeSnapshot): ${String.format(Locale.US, "%.2f", totals.orderDiscountAmount)}")
                    }
                    if ((loyaltyPreview?.rewardDiscountApplied ?: 0.0) > 0.005) {
                        add("Loyalty reward: ${String.format(Locale.US, "%.2f", loyaltyPreview!!.rewardDiscountApplied)}")
                    }
                }.joinToString(" • ")
                repository.logAuditEvent(
                    actionType = AuditActionType.DISCOUNT,
                    entityId = sale.id,
                    summary = "Discount on ${sale.receiptNumber}",
                    details = discParts,
                    amountDelta = -totalDiscount,
                    cashierName = cashier
                )
            }
            clearCart(recordVoidAudit = false)
            _events.emit(PosUiEvent.OpenReceipt(sale))
            // Immediately push purchase + updated stock levels to Google Drive
            triggerImmediateDriveSync("Purchase $receiptNo")

            if (hasCredit && sendAutoSms && !sale.customerPhone.isNullOrBlank()) {
                val smsText = com.example.util.SmsHelper.buildCreditNoticeForSale(st, sale)
                _events.emit(PosUiEvent.SendCreditSms(sale.customerPhone, smsText))
            }
        }
    }

    // --- INVENTORY OPERATIONS (REGISTER EVENTS -> IMMEDIATE DRIVE UPDATE) ---

    fun saveProduct(product: ProductEntity) {
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            repository.saveProduct(product, staffName)
            triggerImmediateDriveSync("Product registered: ${product.name}")
            emitMessage("Saved ${product.name}")
        }
    }

    fun applyExpiryPriceMarkdown(productId: String, discountPercent: Double) {
        if (_currentStaff.value?.staffRole != StaffRole.ADMIN) {
            emitMessage("Admin access required to update shelf prices", isWarning = true)
            return
        }
        val product = products.value.firstOrNull { it.id == productId } ?: return
        val newPrice = ExpiryMarkdownEngine.calculateMarkdownPrice(product.price, discountPercent)
        if (newPrice >= product.price) {
            emitMessage("No price change needed for ${product.name}")
            return
        }
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val updated = product.copy(price = newPrice, updatedAtMs = System.currentTimeMillis())
            repository.saveProduct(updated, staffName)
            triggerImmediateDriveSync("Expiry markdown: ${product.name}")
            val newFmt = com.example.i18n.SupportedLocales.formatMoney(newPrice, settings.value.currencyCode)
            val pctStr = com.example.util.SmsHelper.formatQuantity(discountPercent)
            emitMessage("Applied -$pctStr% markdown to ${product.name} (now $newFmt)")
        }
    }

    fun deleteProduct(product: ProductEntity) {
        viewModelScope.launch {
            repository.deleteProduct(product.id)
            triggerImmediateDriveSync("Product deleted: ${product.name}")
            emitMessage("Deleted ${product.name}")
        }
    }

    fun adjustStock(productId: String, delta: Double, reason: String) {
        val staff = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.adjustStock(productId, delta, reason, staff)
            res.onSuccess { p ->
                triggerImmediateDriveSync("Stock updated: ${p.name}")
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
            repository.importProducts(imported)
            triggerImmediateDriveSync("Imported ${imported.size} products")
            emitMessage("Imported ${imported.size} products")
        }
    }

    // --- HISTORY, CREDIT COLLECTION & REFUNDS (IMMEDIATE DRIVE UPDATE) ---

    fun markCreditPaid(sale: SaleEntity, paidViaCard: Boolean) {
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.markCreditPaid(sale.id, paidViaCard, staffName)
            res.onSuccess {
                triggerImmediateDriveSync("Credit paid: ${sale.receiptNumber}")
                emitMessage("Credit ${sale.receiptNumber} marked as PAID")
            }.onFailure { err ->
                emitMessage(err.message ?: "Failed to update credit", isWarning = true)
            }
        }
    }

    fun recordPartialCreditPayment(
        sale: SaleEntity,
        amount: Double,
        paidViaCard: Boolean,
        notes: String? = null
    ) {
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.recordCreditPayment(
                saleId = sale.id,
                amount = amount,
                paidViaCard = paidViaCard,
                cashierName = staffName,
                notes = notes
            )
            res.onSuccess { (updatedSale, payment) ->
                val fmt = com.example.i18n.SupportedLocales.formatMoney(payment.amount, settings.value.currencyCode)
                triggerImmediateDriveSync("Credit payment ${sale.receiptNumber}: $fmt")
                val statusMsg = if (updatedSale.creditStatus == CreditStatus.PAID.name) {
                    "Payment $fmt recorded — ${sale.receiptNumber} is now PAID"
                } else {
                    "Payment $fmt recorded for ${sale.receiptNumber}"
                }
                emitMessage(statusMsg)
            }.onFailure { err ->
                emitMessage(err.message ?: "Payment failed", isWarning = true)
            }
        }
    }

    fun recordCustomerLedgerPayment(
        customerKey: String,
        amount: Double,
        paidViaCard: Boolean,
        notes: String? = null
    ) {
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.recordCustomerPayment(
                customerKey = customerKey,
                amount = amount,
                paidViaCard = paidViaCard,
                cashierName = staffName,
                notes = notes
            )
            res.onSuccess { applied ->
                val fmt = com.example.i18n.SupportedLocales.formatMoney(applied, settings.value.currencyCode)
                triggerImmediateDriveSync("Customer ledger payment: $fmt")
                emitMessage("Recorded payment of $fmt")
            }.onFailure { err ->
                emitMessage(err.message ?: "Payment failed", isWarning = true)
            }
        }
    }

    fun saveCustomerCreditLimit(
        customerKey: String,
        name: String,
        phone: String,
        creditLimit: Double?,
        blockWhenExceeded: Boolean
    ) {
        viewModelScope.launch {
            repository.saveCreditCustomerProfile(
                customerKey = customerKey,
                name = name,
                phone = phone,
                creditLimit = creditLimit,
                blockWhenExceeded = blockWhenExceeded
            )
            triggerImmediateDriveSync("Credit limit updated: $name")
            emitMessage("Saved credit limit for $name")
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
            val res = repository.processRefund(sale.id, refundQuantities, refundAmount, staffName)
            res.onSuccess {
                triggerImmediateDriveSync("Refund: ${sale.receiptNumber}")
                emitMessage("Refund processed & stock restored")
            }.onFailure { err ->
                emitMessage(err.message ?: "Refund failed", isWarning = true)
            }
        }
    }

    // --- SHIFTS, CASH DRAWER & Z-REPORT ---

    fun buildZReportForShift(shift: ShiftEntity): ZReportSummary {
        return PosCalculations.calculateZReportSummary(
            shift = shift,
            sales = sales.value,
            creditPayments = creditPayments.value,
            auditLogs = auditLogs.value
        )
    }

    fun openShift(openingCash: Double, notes: String? = null, onOpened: ((ShiftEntity) -> Unit)? = null) {
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.openShift(openingCash, staffName, notes)
            res.onSuccess { shift ->
                triggerImmediateDriveSync("Shift opened by $staffName")
                emitMessage("Shift opened with ${com.example.i18n.SupportedLocales.formatMoney(shift.openingCash, settings.value.currencyCode)}")
                onOpened?.invoke(shift)
            }.onFailure { err ->
                emitMessage(err.message ?: "Unable to open shift", isWarning = true)
            }
        }
    }

    fun closeActiveShift(countedCash: Double, notes: String? = null, onClosed: (ZReportSummary) -> Unit) {
        val openShift = activeOpenShift.value
        if (openShift == null) {
            emitMessage("No open shift to close", isWarning = true)
            return
        }
        val staffName = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.closeShift(openShift.id, countedCash, staffName, notes)
            res.onSuccess { (_, summary) ->
                triggerImmediateDriveSync("Shift closed by $staffName")
                emitMessage("Shift closed — Z-Report ready")
                onClosed(summary)
            }.onFailure { err ->
                emitMessage(err.message ?: "Unable to close shift", isWarning = true)
            }
        }
    }

    // --- SETTINGS ---

    fun updateSettings(updated: StoreSettingsEntity) {
        viewModelScope.launch {
            repository.saveSettings(updated)
            triggerImmediateDriveSync("Store settings updated")
        }
    }

    // --- REPORTS CREDIT SUMMARY HELPER ---

    fun computeCreditCustomerSummaries(allSales: List<SaleEntity>, unpaidOnly: Boolean): List<CreditCustomerSummary> {
        val accounts = PosCalculations.buildCustomerLedgerAccounts(
            sales = allSales,
            payments = creditPayments.value,
            profiles = creditCustomers.value
        )
        return accounts
            .filter { acct ->
                acct.totalSalesCount > 0 && (!unpaidOnly || acct.currentBalance > 0.005)
            }
            .map { acct ->
                CreditCustomerSummary(
                    customerName = acct.customerName,
                    customerPhone = acct.customerPhone,
                    totalCreditAmount = acct.totalCreditAmount,
                    unpaidAmount = acct.currentBalance,
                    paidAmount = acct.totalPaidAmount,
                    ordersCount = acct.totalSalesCount,
                    unpaidOrdersCount = acct.unpaidSalesCount,
                    latestTimestampMs = acct.latestActivityMs,
                    customerKey = acct.customerKey,
                    creditLimit = acct.creditLimit,
                    blockWhenExceeded = acct.blockWhenExceeded,
                    isOverdue = acct.isOverdue,
                    overdueAmount = acct.overdueAmount
                )
            }
            .sortedWith(
                compareByDescending<CreditCustomerSummary> { it.isOverdue }
                    .thenByDescending { it.unpaidAmount }
            )
    }

    fun adjustLoyaltyMemberBalance(phoneKey: String, delta: Double) {
        if (_currentStaff.value?.staffRole != StaffRole.ADMIN) return
        viewModelScope.launch {
            val existing = repository.getLoyaltyMemberByPhoneKey(phoneKey) ?: return@launch
            val nextBal = PosCalculations.round2((existing.pointsBalance + delta).coerceAtLeast(0.0))
            val updated = existing.copy(
                pointsBalance = nextBal,
                lifetimeEarned = if (delta > 0.0) {
                    PosCalculations.round2(existing.lifetimeEarned + delta)
                } else {
                    existing.lifetimeEarned
                },
                updatedAtMs = System.currentTimeMillis()
            )
            repository.upsertLoyaltyMember(updated)
            triggerImmediateDriveSync("Loyalty adjust ${existing.displayPhone}")
        }
    }

    fun emitMessage(message: String, isWarning: Boolean = false) {
        _events.tryEmit(PosUiEvent.ShowMessage(message, isWarning))
    }

    override fun onCleared() {
        super.onCleared()
        stopDriveSyncSession()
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
                    val drive = try {
                        GoogleDriveSyncRepository(appContext)
                    } catch (e: Exception) {
                        Log.w("SwiftPosVM", "GoogleDriveSyncRepository init skipped: ${e.message}")
                        null
                    }
                    val repo = PosRepository(db.dao(), drive)
                    return SwiftPosViewModel(repo, drive, appContext) as T
                }
            }
    }
}
