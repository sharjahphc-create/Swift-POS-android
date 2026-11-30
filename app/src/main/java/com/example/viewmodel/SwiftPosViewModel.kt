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
import com.example.data.local.BatchEntity
import com.example.data.local.CashMovementEntity
import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ExpenseEntity
import com.example.data.local.HeldOrderEntity
import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.ProductEntity
import com.example.data.local.PurchaseEntity
import com.example.data.local.SaleEntity
import com.example.data.local.ShiftEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SupplierEntity
import com.example.data.local.SupplierPaymentEntity
import com.example.data.local.SwiftPosDatabase
import com.example.data.model.AuditActionType
import com.example.data.model.BatchAllocation
import com.example.data.model.CartItem
import com.example.data.model.CartTotals
import com.example.data.model.CashMovementType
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

import com.example.util.BatchManager
import com.example.util.DailyDigestScheduler
import com.example.util.LoginLockoutManager
import com.example.util.LoginLockoutState
import com.example.util.ManagerApprovalAction
import com.example.util.ManagerApprovalAttemptResult
import com.example.util.ManagerApprovalPolicy
import com.example.util.PendingManagerApproval
import com.example.util.PinSecurity
import com.example.util.PurchaseEngine
import com.example.util.PurchaseLineItem
import com.example.util.SupplierPayableSummary
import kotlin.math.abs

sealed interface PosUiEvent {
    data class ShowMessage(val message: String, val isWarning: Boolean = false) : PosUiEvent
    data class SendCreditSms(val phone: String, val message: String) : PosUiEvent
    data class OpenReceipt(val sale: SaleEntity) : PosUiEvent
}

sealed interface LoginAttemptResult {
    data object Success : LoginAttemptResult
    data class MustChangeDefaultPin(val staff: StaffEntity) : LoginAttemptResult
    data class InvalidPin(val lockoutState: LoginLockoutState) : LoginAttemptResult
    data class LockedOut(val remainingSeconds: Long) : LoginAttemptResult
}

class SwiftPosViewModel(
    private val repository: PosRepository,
    private val driveSync: GoogleDriveSyncRepository?,
    appContext: Context? = null,
    private val lockoutManager: LoginLockoutManager? = appContext?.let { LoginLockoutManager(it) }
) : ViewModel() {

    private val appCtx: Context? = appContext?.applicationContext

    private val _currentStaff = MutableStateFlow<StaffEntity?>(null)
    val currentStaff: StateFlow<StaffEntity?> = _currentStaff.asStateFlow()

    private val _pendingPinChangeStaff = MutableStateFlow<StaffEntity?>(null)
    val pendingPinChangeStaff: StateFlow<StaffEntity?> = _pendingPinChangeStaff.asStateFlow()

    private val _loginLockoutState = MutableStateFlow(lockoutManager?.currentState() ?: LoginLockoutState())
    val loginLockoutState: StateFlow<LoginLockoutState> = _loginLockoutState.asStateFlow()

    private val _pendingManagerApproval = MutableStateFlow<PendingManagerApproval?>(null)
    val pendingManagerApproval: StateFlow<PendingManagerApproval?> = _pendingManagerApproval.asStateFlow()
    private var pendingApprovalActionBlock: ((StaffEntity?) -> Unit)? = null
    private var lastApprovedDiscountApproverName: String? = null

    private val lastAddedQtyPrefs = appCtx?.getSharedPreferences("swiftpos_last_added_qty", Context.MODE_PRIVATE)
    private val _lastAddedQtyByProduct = MutableStateFlow<Map<String, Double>>(
        buildMap {
            lastAddedQtyPrefs?.all?.forEach { (k, v) ->
                val parsed = when (v) {
                    is Float -> v.toDouble()
                    is Double -> v
                    is String -> v.toDoubleOrNull()
                    else -> null
                }
                if (parsed != null && parsed > BatchManager.EPSILON) {
                    put(k, parsed)
                }
            }
        }
    )
    val lastAddedQtyByProduct: StateFlow<Map<String, Double>> = _lastAddedQtyByProduct.asStateFlow()

    fun rememberLastAddedQuantity(productId: String, qty: Double) {
        val clean = BatchManager.roundQty(qty)
        if (productId.isBlank() || clean <= BatchManager.EPSILON) return
        _lastAddedQtyByProduct.value = _lastAddedQtyByProduct.value + (productId to clean)
        lastAddedQtyPrefs?.edit()?.putString(productId, clean.toString())?.apply()
    }

    fun getLastAddedQuantity(productId: String): Double? = _lastAddedQtyByProduct.value[productId]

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
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val batches: StateFlow<List<BatchEntity>> = repository.batches
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val stockLogs: StateFlow<List<StockLogEntity>> = repository.stockLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sales: StateFlow<List<SaleEntity>> = repository.sales
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val heldOrders: StateFlow<List<HeldOrderEntity>> = repository.heldOrders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<StoreSettingsEntity> = repository.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, StoreSettingsEntity())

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

    val cashMovements: StateFlow<List<CashMovementEntity>> = repository.cashMovements
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val auditLogs: StateFlow<List<AuditLogEntity>> = repository.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val loyaltyMembers: StateFlow<List<LoyaltyMemberEntity>> = repository.loyaltyMembers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val expenses: StateFlow<List<ExpenseEntity>> = repository.expenses
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val suppliers: StateFlow<List<SupplierEntity>> = repository.suppliers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val purchases: StateFlow<List<PurchaseEntity>> = repository.purchases
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val supplierPayments: StateFlow<List<SupplierPaymentEntity>> = repository.supplierPayments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val supplierPayableSummaries: StateFlow<List<SupplierPayableSummary>> = combine(
        suppliers,
        purchases,
        supplierPayments
    ) { supList, purList, payList ->
        PurchaseEngine.buildSupplierPayableSummaries(supList, purList, payList)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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

    // Derived alerts per batch (including suggested expiry markdown prices when rules match)
    val expiryAlerts: StateFlow<List<ExpiryAlertItem>> = combine(products, batches, settings) { list, allBatches, st ->
        val now = System.currentTimeMillis()
        val maxWindowDays = ExpiryMarkdownEngine.maxConfiguredAlertDays(st)
        val batchesByProduct = allBatches.groupBy { it.productId }
        val alerts = mutableListOf<ExpiryAlertItem>()
        for (p in list) {
            val activeBatches = BatchManager.activeBatchesFefo(batchesByProduct[p.id].orEmpty())
            if (activeBatches.isNotEmpty()) {
                for (b in activeBatches) {
                    val exp = b.expiryDateEpochMs ?: continue
                    val days = PosCalculations.daysUntilExpiry(exp, now)
                    if (days > maxWindowDays) continue
                    val suggestion = ExpiryMarkdownEngine.suggestMarkdownForBatch(p, b, st, now)
                    alerts += ExpiryAlertItem(
                        productId = p.id,
                        productName = p.name,
                        unit = p.unit,
                        stock = b.quantity,
                        expiryDateEpochMs = exp,
                        daysRemaining = days,
                        isExpired = exp < now,
                        currentPrice = p.price,
                        suggestedDiscountPercent = suggestion?.suggestedDiscountPercent,
                        suggestedMarkdownPrice = suggestion?.markdownPrice,
                        batchId = b.id
                    )
                }
            } else {
                val exp = p.expiryDateEpochMs ?: continue
                if (p.stock <= BatchManager.EPSILON) continue
                val days = PosCalculations.daysUntilExpiry(exp, now)
                if (days > maxWindowDays) continue
                val suggestion = ExpiryMarkdownEngine.suggestMarkdown(p, st, now)
                alerts += ExpiryAlertItem(
                    productId = p.id,
                    productName = p.name,
                    unit = p.unit,
                    stock = p.stock,
                    expiryDateEpochMs = exp,
                    daysRemaining = days,
                    isExpired = exp < now,
                    currentPrice = p.price,
                    suggestedDiscountPercent = suggestion?.suggestedDiscountPercent,
                    suggestedMarkdownPrice = suggestion?.markdownPrice,
                    batchId = null
                )
            }
        }
        alerts.sortedBy { it.expiryDateEpochMs }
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
            repository.ensureRecurringMonthlyExpenses()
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
                        if (outcome.needsFollowUpSync) {
                            syncTriggerChannel.trySend(
                                DriveSyncRequest(reason = "Follow-up sync for preserved local changes")
                            )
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

    fun refreshLoginLockout() {
        val state = lockoutManager?.currentState() ?: LoginLockoutState()
        _loginLockoutState.value = state
    }

    fun loginWithStaffPin(staffId: String, pin: String, onResult: (LoginAttemptResult) -> Unit) {
        viewModelScope.launch {
            val currentLockout = lockoutManager?.currentState() ?: LoginLockoutState()
            _loginLockoutState.value = currentLockout
            if (currentLockout.isLocked) {
                onResult(LoginAttemptResult.LockedOut(currentLockout.remainingSeconds))
                return@launch
            }

            val staff = repository.authenticateStaff(staffId, pin)
            if (staff != null) {
                val cleared = lockoutManager?.recordSuccess() ?: LoginLockoutState()
                _loginLockoutState.value = cleared
                if (staff.mustChangePin || PinSecurity.isDefaultPin(pin)) {
                    _pendingPinChangeStaff.value = staff
                    onResult(LoginAttemptResult.MustChangeDefaultPin(staff))
                } else {
                    _pendingPinChangeStaff.value = null
                    _currentStaff.value = staff
                    onResult(LoginAttemptResult.Success)
                }
            } else {
                val nextLockout = lockoutManager?.recordFailedAttempt() ?: LoginLockoutState()
                _loginLockoutState.value = nextLockout
                if (nextLockout.isLocked) {
                    onResult(LoginAttemptResult.LockedOut(nextLockout.remainingSeconds))
                } else {
                    onResult(LoginAttemptResult.InvalidPin(nextLockout))
                }
            }
        }
    }

    fun completeForcedPinChange(
        staffId: String,
        newPin: String,
        confirmPin: String,
        onComplete: (Result<Unit>) -> Unit
    ) {
        viewModelScope.launch {
            val res = repository.updateStaffPin(staffId, newPin, confirmPin)
            res.onSuccess { updatedStaff ->
                _pendingPinChangeStaff.value = null
                _currentStaff.value = updatedStaff
                triggerImmediateDriveSync("Default PIN updated for ${updatedStaff.name}")
                onComplete(Result.success(Unit))
            }.onFailure { err ->
                onComplete(Result.failure(err))
            }
        }
    }

    fun cancelForcedPinChange() {
        _pendingPinChangeStaff.value = null
    }

    fun lockRegister() {
        _pendingPinChangeStaff.value = null
        cancelManagerApproval()
        _currentStaff.value = null
        refreshLoginLockout()
    }

    // --- MANAGER APPROVAL WORKFLOW ---

    private fun runWithManagerApproval(
        action: ManagerApprovalAction,
        entityId: String,
        summary: String,
        details: String,
        amountDelta: Double? = null,
        discountPercent: Double = 0.0,
        cashOutAmount: Double = 0.0,
        settingsOverride: StoreSettingsEntity? = null,
        onApproved: (StaffEntity?) -> Unit
    ) {
        val currentUser = _currentStaff.value
        val activeSettings = settingsOverride ?: settings.value
        val requires = ManagerApprovalPolicy.requiresApproval(
            action = action,
            staffRole = currentUser?.staffRole,
            settings = activeSettings,
            discountPercent = discountPercent,
            cashOutAmount = cashOutAmount
        )
        if (!requires) {
            onApproved(null)
            return
        }
        refreshLoginLockout()
        pendingApprovalActionBlock = onApproved
        _pendingManagerApproval.value = PendingManagerApproval(
            action = action,
            entityId = entityId,
            summary = summary,
            details = details,
            amountDelta = amountDelta,
            requesterName = currentUser?.name ?: "Cashier"
        )
    }

    fun submitManagerApprovalPin(
        pin: String,
        preferredAdminId: String? = null,
        onResult: (ManagerApprovalAttemptResult) -> Unit
    ) {
        val pending = _pendingManagerApproval.value ?: return
        val capturedBlock = pendingApprovalActionBlock
        viewModelScope.launch {
            val currentLockout = lockoutManager?.currentState() ?: LoginLockoutState()
            _loginLockoutState.value = currentLockout
            if (currentLockout.isLocked) {
                repository.logAuditEvent(
                    actionType = AuditActionType.APPROVAL_DENIED,
                    entityId = pending.entityId,
                    summary = "Approval Locked: ${pending.summary}",
                    details = "${pending.action.name} • Locked out (${currentLockout.remainingSeconds}s remaining)",
                    amountDelta = pending.amountDelta,
                    cashierName = pending.requesterName,
                    approverName = null
                )
                onResult(ManagerApprovalAttemptResult.LockedOut(currentLockout.remainingSeconds))
                return@launch
            }

            val approver = repository.authenticateAdminForApproval(pin, preferredAdminId)
            if (_pendingManagerApproval.value != pending) {
                return@launch
            }
            if (approver != null) {
                val cleared = lockoutManager?.recordSuccess() ?: LoginLockoutState()
                _loginLockoutState.value = cleared
                repository.logAuditEvent(
                    actionType = AuditActionType.APPROVAL_GRANTED,
                    entityId = pending.entityId,
                    summary = "Approved: ${pending.summary}",
                    details = "${pending.action.name} • ${pending.details}",
                    amountDelta = pending.amountDelta,
                    cashierName = pending.requesterName,
                    approverName = approver.name
                )
                _pendingManagerApproval.value = null
                pendingApprovalActionBlock = null
                if (capturedBlock != null) {
                    capturedBlock.invoke(approver)
                } else {
                    emitMessage("Approval succeeded but the action was lost, please retry", isWarning = true)
                }
                onResult(ManagerApprovalAttemptResult.Approved(approver))
            } else {
                val nextLockout = lockoutManager?.recordFailedAttempt() ?: LoginLockoutState()
                _loginLockoutState.value = nextLockout
                repository.logAuditEvent(
                    actionType = AuditActionType.APPROVAL_DENIED,
                    entityId = pending.entityId,
                    summary = "Approval Denied: ${pending.summary}",
                    details = "${pending.action.name} • Invalid admin PIN (attempt ${nextLockout.failedAttempts})",
                    amountDelta = pending.amountDelta,
                    cashierName = pending.requesterName,
                    approverName = null
                )
                triggerImmediateDriveSync("Manager approval denied")
                if (nextLockout.isLocked) {
                    onResult(ManagerApprovalAttemptResult.LockedOut(nextLockout.remainingSeconds))
                } else {
                    onResult(ManagerApprovalAttemptResult.Denied(nextLockout))
                }
            }
        }
    }

    fun cancelManagerApproval() {
        _pendingManagerApproval.value = null
        pendingApprovalActionBlock = null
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
            res.onSuccess { updated ->
                if (_currentStaff.value?.id == staffId) {
                    _currentStaff.value = updated
                }
                triggerImmediateDriveSync("Staff PIN updated")
                onComplete(Result.success(Unit))
            }.onFailure { err ->
                onComplete(Result.failure(err))
            }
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

    fun addProductToCart(product: ProductEntity, forceExpiryDiscountPercent: Double? = null): Boolean {
        return addProductToCartInternal(
            product = product,
            forceExpiryDiscountPercent = forceExpiryDiscountPercent,
            overrideBatches = null
        )
    }

    private fun addProductToCartInternal(
        product: ProductEntity,
        forceExpiryDiscountPercent: Double? = null,
        overrideBatches: List<BatchEntity>? = null
    ): Boolean {
        val now = System.currentTimeMillis()
        val st = settings.value
        val strings = com.example.i18n.Translations.forCode(st.languageCode)
        val latestProduct = products.value.firstOrNull { it.id == product.id } ?: product
        val prodBatches = overrideBatches ?: batches.value.filter { it.productId == latestProduct.id }
        val availableStock = BatchManager.availableStock(latestProduct, prodBatches)
        val current = _cartItems.value
        val existingTotalQty = BatchManager.roundQty(
            current.filter { it.productId == latestProduct.id }.sumOf { it.quantity }
        )
        val newTotalQty = BatchManager.roundQty(existingTotalQty + 1.0)

        if (!st.allowSellOutOfStock && newTotalQty > availableStock + BatchManager.EPSILON) {
            if (availableStock <= BatchManager.EPSILON) {
                emitMessage(strings.formatOutOfStock(latestProduct.name), isWarning = true)
            } else {
                emitMessage(
                    strings.formatOnlyLeftInStock(com.example.util.SmsHelper.formatQuantity(availableStock)),
                    isWarning = true
                )
            }
            return false
        }

        val rebuiltLines = BatchManager.buildCartLinesForProduct(
            product = latestProduct,
            productBatches = prodBatches,
            totalQty = newTotalQty,
            settings = st,
            nowMs = now,
            forceExpiryDiscountPercent = forceExpiryDiscountPercent?.takeIf { it > 0.0 }
        )

        val firstLine = rebuiltLines.firstOrNull()
        val earliestExpiry = firstLine?.expiryDateEpochMs ?: latestProduct.expiryDateEpochMs
        if (rebuiltLines.size > 1) {
            emitMessage("${latestProduct.name}: split into ${rebuiltLines.size} price lines by batch expiry")
        } else if (PosCalculations.isExpired(earliestExpiry, now)) {
            emitMessage("WARNING: ${latestProduct.name} has an EXPIRED batch!", isWarning = true)
        } else if (firstLine != null && firstLine.discountType == DiscountType.PERCENT && firstLine.discountValue > 0.0 && earliestExpiry != null) {
            val days = PosCalculations.daysUntilExpiry(earliestExpiry, now)
            val pctStr = com.example.util.SmsHelper.formatQuantity(firstLine.discountValue)
            emitMessage("Expiry auto-markdown: ${latestProduct.name} -$pctStr% (expires in ${days}d)")
        } else if (PosCalculations.isExpiringWithin30Days(earliestExpiry, now) && earliestExpiry != null) {
            val days = PosCalculations.daysUntilExpiry(earliestExpiry, now)
            emitMessage("Notice: ${latestProduct.name} expires in $days day(s)", isWarning = true)
        }

        val firstIdx = current.indexOfFirst { it.productId == latestProduct.id }
        val withoutProduct = current.filterNot { it.productId == latestProduct.id }.toMutableList()
        if (firstIdx >= 0) {
            withoutProduct.addAll(firstIdx.coerceAtMost(withoutProduct.size), rebuiltLines)
        } else {
            withoutProduct.addAll(rebuiltLines)
        }
        _cartItems.value = withoutProduct
        return true
    }

    fun handleBarcodeScanned(code: String, onNotFound: (String) -> Unit) {
        val clean = code.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            val found = repository.findProductByCode(clean)
            if (found != null) {
                val dbBatches = repository.getBatchesForProductOnce(found.id)
                val added = addProductToCartInternal(found, overrideBatches = dbBatches)
                if (added) {
                    emitMessage("Added ${found.name} (${found.unit})")
                }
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

    fun updateCartItemQuantity(lineKeyOrProductId: String, newQty: Double) {
        val current = _cartItems.value
        val target = current.firstOrNull { it.lineKey == lineKeyOrProductId }
            ?: current.firstOrNull { it.productId == lineKeyOrProductId }
            ?: return

        val st = settings.value
        val strings = com.example.i18n.Translations.forCode(st.languageCode)
        val product = products.value.firstOrNull { it.id == target.productId }
        val prodBatches = batches.value.filter { it.productId == target.productId }
        val availableStock: Double? = when {
            product != null -> BatchManager.availableStock(product, prodBatches)
            prodBatches.isNotEmpty() -> BatchManager.totalStock(prodBatches)
            else -> null
        }
        val roundedRequestedQty = BatchManager.roundQty(newQty)

        if (target.manualDiscountOverride) {
            if (roundedRequestedQty <= BatchManager.EPSILON) {
                removeCartItem(target.lineKey)
                return
            }
            val otherLinesQty = BatchManager.roundQty(
                current.filter { it.productId == target.productId && it.lineKey != target.lineKey }
                    .sumOf { it.quantity }
            )
            val requestedTotal = BatchManager.roundQty(otherLinesQty + roundedRequestedQty)
            val finalLineQty = if (!st.allowSellOutOfStock && availableStock != null && requestedTotal > availableStock + BatchManager.EPSILON) {
                if (availableStock <= BatchManager.EPSILON) {
                    emitMessage(strings.formatOutOfStock(target.name), isWarning = true)
                } else {
                    emitMessage(
                        strings.formatOnlyLeftInStock(com.example.util.SmsHelper.formatQuantity(availableStock)),
                        isWarning = true
                    )
                }
                BatchManager.roundQty((availableStock - otherLinesQty).coerceAtLeast(0.0))
            } else {
                roundedRequestedQty
            }
            if (finalLineQty <= BatchManager.EPSILON) {
                removeCartItem(target.lineKey)
                return
            }
            _cartItems.value = current.map {
                if (it.lineKey == target.lineKey) it.copy(quantity = finalLineQty) else it
            }
            return
        }

        val prodLines = current.filter { it.productId == target.productId }
        val otherManualLines = prodLines.filter { it.manualDiscountOverride }
        val otherManualQty = BatchManager.roundQty(otherManualLines.sumOf { it.quantity })
        val delta = roundedRequestedQty - target.quantity
        var newTotalQty = BatchManager.roundQty((prodLines.sumOf { it.quantity } + delta).coerceAtLeast(0.0))
        if (newTotalQty <= BatchManager.EPSILON) {
            _cartItems.value = current.filterNot { it.productId == target.productId }
            return
        }

        if (!st.allowSellOutOfStock && availableStock != null && newTotalQty > availableStock + BatchManager.EPSILON) {
            if (availableStock <= BatchManager.EPSILON) {
                emitMessage(strings.formatOutOfStock(target.name), isWarning = true)
            } else {
                emitMessage(
                    strings.formatOnlyLeftInStock(com.example.util.SmsHelper.formatQuantity(availableStock)),
                    isWarning = true
                )
            }
            newTotalQty = BatchManager.roundQty(availableStock.coerceAtLeast(0.0))
            if (newTotalQty <= BatchManager.EPSILON) {
                _cartItems.value = current.filterNot { it.productId == target.productId }
                return
            }
        }

        if (product == null) {
            val otherLinesQty = BatchManager.roundQty(
                prodLines.filter { it.lineKey != target.lineKey }.sumOf { it.quantity }
            )
            val finalLineQty = BatchManager.roundQty((newTotalQty - otherLinesQty).coerceAtLeast(0.0))
            if (finalLineQty <= BatchManager.EPSILON) {
                removeCartItem(target.lineKey)
            } else {
                _cartItems.value = current.map {
                    if (it.lineKey == target.lineKey) it.copy(quantity = finalLineQty) else it
                }
            }
            return
        }

        val rebuiltQty = BatchManager.roundQty((newTotalQty - otherManualQty).coerceAtLeast(0.0))
        val rebuiltNonManual = if (rebuiltQty > BatchManager.EPSILON) {
            BatchManager.buildCartLinesForProduct(
                product = product,
                productBatches = prodBatches,
                totalQty = rebuiltQty,
                settings = st,
                nowMs = System.currentTimeMillis()
            )
        } else {
            emptyList()
        }
        val combinedLines = if (otherManualLines.isNotEmpty()) {
            otherManualLines + rebuiltNonManual
        } else {
            rebuiltNonManual
        }
        val firstIdx = current.indexOfFirst { it.productId == target.productId }
        val withoutProduct = current.filterNot { it.productId == target.productId }.toMutableList()
        if (firstIdx >= 0) {
            withoutProduct.addAll(firstIdx.coerceAtMost(withoutProduct.size), combinedLines)
        } else {
            withoutProduct.addAll(combinedLines)
        }
        _cartItems.value = withoutProduct
    }

    fun updateCartItemDiscount(lineKeyOrProductId: String, type: DiscountType, value: Double) {
        val current = _cartItems.value
        val matchByKey = current.any { it.lineKey == lineKeyOrProductId }
        val target = current.firstOrNull {
            if (matchByKey) it.lineKey == lineKeyOrProductId else it.productId == lineKeyOrProductId
        } ?: return
        val cleanVal = value.coerceAtLeast(0.0)
        val effectivePct = ManagerApprovalPolicy.effectiveDiscountPercent(type, cleanVal, target.lineGross)
        val projectedDiscount = target.copy(discountType = type, discountValue = cleanVal).lineDiscountAmount
        runWithManagerApproval(
            action = ManagerApprovalAction.DISCOUNT,
            entityId = target.productId,
            summary = "Item Discount: ${target.name} (${String.format(Locale.US, "%.1f", effectivePct)}%)",
            details = "${type.name} ${String.format(Locale.US, "%.2f", cleanVal)} on ${target.name}",
            amountDelta = -projectedDiscount,
            discountPercent = effectivePct
        ) { approver ->
            if (approver != null) {
                lastApprovedDiscountApproverName = approver.name
            }
            val latest = _cartItems.value
            val latestMatchByKey = latest.any { it.lineKey == lineKeyOrProductId }
            _cartItems.value = latest.map {
                val matches = if (latestMatchByKey) it.lineKey == lineKeyOrProductId else it.productId == lineKeyOrProductId
                if (matches) {
                    it.copy(
                        discountType = type,
                        discountValue = cleanVal,
                        manualDiscountOverride = true
                    )
                } else {
                    it
                }
            }
        }
    }

    fun removeCartItem(lineKeyOrProductId: String) {
        val current = _cartItems.value
        val matchByKey = current.any { it.lineKey == lineKeyOrProductId }
        _cartItems.value = if (matchByKey) {
            current.filterNot { it.lineKey == lineKeyOrProductId }
        } else {
            current.filterNot { it.productId == lineKeyOrProductId }
        }
    }

    fun setOrderDiscount(type: DiscountType, value: Double) {
        val cleanVal = value.coerceAtLeast(0.0)
        val baseAmount = PosCalculations.round2(_cartItems.value.sumOf { it.lineNet })
        val effectivePct = ManagerApprovalPolicy.effectiveDiscountPercent(type, cleanVal, baseAmount)
        val projectedDiscount = when (type) {
            DiscountType.NONE -> 0.0
            DiscountType.PERCENT -> PosCalculations.round2(baseAmount * (cleanVal.coerceIn(0.0, 100.0) / 100.0))
            DiscountType.FIXED -> PosCalculations.round2(cleanVal.coerceAtMost(baseAmount))
        }
        runWithManagerApproval(
            action = ManagerApprovalAction.DISCOUNT,
            entityId = "order_discount",
            summary = "Order Discount (${String.format(Locale.US, "%.1f", effectivePct)}%)",
            details = "${type.name} ${String.format(Locale.US, "%.2f", cleanVal)} on subtotal ${String.format(Locale.US, "%.2f", baseAmount)}",
            amountDelta = -projectedDiscount,
            discountPercent = effectivePct
        ) { approver ->
            if (approver != null) {
                lastApprovedDiscountApproverName = approver.name
            }
            _orderDiscountType.value = type
            _orderDiscountValue.value = cleanVal
        }
    }

    fun clearCart(recordVoidAudit: Boolean = true) {
        val currentItems = _cartItems.value
        if (!recordVoidAudit || currentItems.isEmpty()) {
            _cartItems.value = emptyList()
            _orderDiscountType.value = DiscountType.NONE
            _orderDiscountValue.value = 0.0
            lastApprovedDiscountApproverName = null
            return
        }
        val totalsSnapshot = PosCalculations.calculateCartTotals(
            items = currentItems,
            orderDiscountType = _orderDiscountType.value,
            orderDiscountValue = _orderDiscountValue.value,
            vatPercent = settings.value.vatPercent
        )
        val staffName = _currentStaff.value?.name ?: "Admin"
        val itemNames = currentItems.take(4).joinToString(", ") { "${it.name} x${com.example.util.SmsHelper.formatQuantity(it.quantity)}" }
        val extra = if (currentItems.size > 4) " +${currentItems.size - 4} more" else ""
        val voidEntityId = "cart_${System.currentTimeMillis()}"
        runWithManagerApproval(
            action = ManagerApprovalAction.VOID,
            entityId = voidEntityId,
            summary = "Cart Voided (${currentItems.size} items)",
            details = "$itemNames$extra",
            amountDelta = -totalsSnapshot.grandTotal
        ) { approver ->
            _cartItems.value = emptyList()
            _orderDiscountType.value = DiscountType.NONE
            _orderDiscountValue.value = 0.0
            lastApprovedDiscountApproverName = null
            viewModelScope.launch {
                repository.logAuditEvent(
                    actionType = AuditActionType.VOID,
                    entityId = voidEntityId,
                    summary = "Cart Voided (${currentItems.size} items)",
                    details = "$itemNames$extra",
                    amountDelta = -totalsSnapshot.grandTotal,
                    cashierName = staffName,
                    approverName = approver?.name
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
                        put("lineKey", item.lineKey)
                        item.batchId?.let { put("batchId", it) }
                        put("manualDiscountOverride", item.manualDiscountOverride)
                        if (item.batchAllocations.isNotEmpty()) {
                            put("batchAllocations", JSONArray().apply {
                                item.batchAllocations.forEach { put(it.toJson()) }
                            })
                        }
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
                    val allocs = mutableListOf<BatchAllocation>()
                    val allocArr = o.optJSONArray("batchAllocations")
                    if (allocArr != null) {
                        for (j in 0 until allocArr.length()) {
                            val ao = allocArr.optJSONObject(j) ?: continue
                            val a = BatchAllocation.fromJson(ao)
                            if (a.batchId.isNotBlank() && a.quantity > 0.0) allocs += a
                        }
                    }
                    val prodId = o.optString("productId")
                    val discType = DiscountType.entries.firstOrNull { it.name == o.optString("discountType") }
                        ?: DiscountType.NONE
                    val discVal = o.optDouble("discountValue", 0.0)
                    val expMs = if (o.has("expiryDateEpochMs") && !o.isNull("expiryDateEpochMs")) o.optLong("expiryDateEpochMs") else null
                    CartItem(
                        productId = prodId,
                        name = o.optString("name"),
                        sku = o.optString("sku"),
                        unit = o.optString("unit", "PCs"),
                        unitPrice = o.optDouble("unitPrice", 0.0),
                        quantity = o.optDouble("quantity", 1.0),
                        discountType = discType,
                        discountValue = discVal,
                        expiryDateEpochMs = expMs,
                        unitCost = heldCost,
                        lineKey = o.optString("lineKey").ifBlank { BatchManager.buildLineKey(prodId, discType, discVal, expMs) },
                        batchId = o.optString("batchId").takeIf { it.isNotBlank() },
                        batchAllocations = allocs,
                        manualDiscountOverride = o.optBoolean("manualDiscountOverride", false)
                    )
                }
                val st = repository.getSettingsOnce() ?: settings.value
                val strings = com.example.i18n.Translations.forCode(st.languageCode)
                val now = System.currentTimeMillis()

                val finalCart: List<CartItem>
                val stockChanges = mutableListOf<String>()

                if (st.allowSellOutOfStock) {
                    finalCart = restored
                } else {
                    val grouped = linkedMapOf<String, MutableList<CartItem>>()
                    restored.forEach { item ->
                        grouped.getOrPut(item.productId) { mutableListOf() }.add(item)
                    }
                    val adjusted = mutableListOf<CartItem>()
                    for ((prodId, lines) in grouped) {
                        val dbProd = repository.getProductByIdOnce(prodId)
                        val dbBatches = repository.getBatchesForProductOnce(prodId)
                        val available = if (dbProd != null) {
                            BatchManager.availableStock(dbProd, dbBatches)
                        } else {
                            0.0
                        }
                        val requestedTotal = BatchManager.roundQty(lines.sumOf { it.quantity })
                        val displayName = dbProd?.name ?: lines.first().name
                        when {
                            available <= BatchManager.EPSILON -> {
                                stockChanges += "$displayName (${strings.removedOutOfStockLabel})"
                            }
                            requestedTotal > available + BatchManager.EPSILON -> {
                                val hasManualOverride = lines.any { it.manualDiscountOverride }
                                if (!hasManualOverride && dbProd != null) {
                                    adjusted += BatchManager.buildCartLinesForProduct(
                                        product = dbProd,
                                        productBatches = dbBatches,
                                        totalQty = available,
                                        settings = st,
                                        nowMs = now
                                    )
                                } else {
                                    var remaining = available
                                    for (line in lines) {
                                        if (remaining <= BatchManager.EPSILON) break
                                        val take = BatchManager.roundQty(minOf(line.quantity, remaining))
                                        if (take > BatchManager.EPSILON) {
                                            adjusted += line.copy(quantity = take)
                                            remaining = BatchManager.roundQty((remaining - take).coerceAtLeast(0.0))
                                        }
                                    }
                                }
                                stockChanges += "$displayName (${com.example.util.SmsHelper.formatQuantity(requestedTotal)} -> ${com.example.util.SmsHelper.formatQuantity(available)})"
                            }
                            else -> {
                                adjusted += lines
                            }
                        }
                    }
                    finalCart = adjusted
                }

                _cartItems.value = finalCart
                if (finalCart.isEmpty()) {
                    _orderDiscountType.value = DiscountType.NONE
                    _orderDiscountValue.value = 0.0
                } else {
                    _orderDiscountType.value = DiscountType.entries.firstOrNull { it.name == order.orderDiscountType }
                        ?: DiscountType.NONE
                    _orderDiscountValue.value = order.orderDiscountValue
                }
                repository.deleteHeldOrder(order.id)
                triggerImmediateDriveSync("Held order resumed: ${order.label}")
                if (stockChanges.isEmpty()) {
                    emitMessage("Resumed ${order.label}")
                } else {
                    emitMessage(
                        "${strings.heldOrderStockAdjustedPrefix}: ${stockChanges.joinToString(", ")}",
                        isWarning = true
                    )
                }
            } catch (_: Exception) {
                emitMessage("Failed to resume held order", isWarning = true)
            }
        }
    }

    fun deleteHeldOrder(orderId: String) {
        val target = heldOrders.value.firstOrNull { it.id == orderId }
        val staffName = _currentStaff.value?.name ?: "Admin"
        val summary = "Held Order Voided: ${target?.label ?: orderId}"
        runWithManagerApproval(
            action = ManagerApprovalAction.VOID,
            entityId = orderId,
            summary = summary,
            details = "Held order deleted from queue",
            amountDelta = null
        ) { approver ->
            viewModelScope.launch {
                repository.deleteHeldOrder(orderId)
                repository.logAuditEvent(
                    actionType = AuditActionType.VOID,
                    entityId = orderId,
                    summary = summary,
                    details = "Held order deleted from queue",
                    amountDelta = null,
                    cashierName = staffName,
                    approverName = approver?.name
                )
                triggerImmediateDriveSync("Held order removed")
            }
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
                unitCost = it.unitCost,
                batchAllocations = it.batchAllocations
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
            // Final authoritative stock check against live Room database before saving sale
            val latestSettings = repository.getSettingsOnce() ?: st
            if (!latestSettings.allowSellOutOfStock) {
                val shortfalls = repository.checkStockShortfalls(lineItems)
                if (shortfalls.isNotEmpty()) {
                    val strings = com.example.i18n.Translations.forCode(latestSettings.languageCode)
                    val affectedList = shortfalls.joinToString(", ") { sf ->
                        val availStr = com.example.util.SmsHelper.formatQuantity(sf.availableQty)
                        val reqStr = com.example.util.SmsHelper.formatQuantity(sf.requestedQty)
                        "${sf.productName} ($availStr/$reqStr)"
                    }
                    emitMessage(
                        "${strings.checkoutInsufficientStockPrefix}: $affectedList",
                        isWarning = true
                    )
                    return@launch
                }
            }

            // Load authoritative loyalty members from Room so prior balance is never missed or overwritten
            val dbExistingMember = if (latestSettings.loyaltyEnabled && !resolvedLoyaltyPhone.isNullOrBlank()) {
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
                    cashierName = cashier,
                    approverName = lastApprovedDiscountApproverName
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
            val existing = products.value.firstOrNull { it.id == product.id }
                ?: repository.getProductByIdOnce(product.id)
            if (existing != null && abs(existing.price - product.price) > 0.005) {
                val prev = existing
                runWithManagerApproval(
                    action = ManagerApprovalAction.PRICE_OVERRIDE,
                    entityId = product.id,
                    summary = "Price Override: ${product.name}",
                    details = "Price ${String.format(Locale.US, "%.2f", prev.price)} -> ${String.format(Locale.US, "%.2f", product.price)}",
                    amountDelta = PosCalculations.round2(product.price - prev.price)
                ) { approver ->
                    viewModelScope.launch {
                        repository.saveProduct(product, staffName, approverName = approver?.name)
                        triggerImmediateDriveSync("Product price updated: ${product.name}")
                        emitMessage("Saved ${product.name}")
                    }
                }
            } else {
                repository.saveProduct(product, staffName)
                triggerImmediateDriveSync("Product registered: ${product.name}")
                emitMessage("Saved ${product.name}")
            }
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
        val staffName = _currentStaff.value?.name ?: "Admin"
        runWithManagerApproval(
            action = ManagerApprovalAction.PRODUCT_DELETE,
            entityId = product.id,
            summary = "Delete Product: ${product.name}",
            details = "SKU ${product.sku.ifBlank { "-" }} • Stock ${com.example.util.SmsHelper.formatQuantity(product.stock)} ${product.unit}",
            amountDelta = null
        ) { approver ->
            viewModelScope.launch {
                repository.deleteProduct(product.id, staffName, approverName = approver?.name)
                triggerImmediateDriveSync("Product deleted: ${product.name}")
                emitMessage("Deleted ${product.name}")
            }
        }
    }

    fun addStockBatch(
        productId: String,
        quantity: Double,
        expiryDateEpochMs: Long?,
        costPerUnit: Double? = null,
        reason: String = "Add stock",
        onComplete: ((Result<ProductEntity>) -> Unit)? = null
    ) {
        val staff = _currentStaff.value?.name ?: "Admin"
        viewModelScope.launch {
            val res = repository.addStockToBatch(
                productId = productId,
                quantity = quantity,
                expiryDateEpochMs = expiryDateEpochMs,
                costPerUnit = costPerUnit,
                reason = reason.ifBlank { "Add stock" },
                staffName = staff
            )
            res.onSuccess { p ->
                rememberLastAddedQuantity(productId, quantity)
                triggerImmediateDriveSync("Stock added: ${p.name}")
                emitMessage("Added ${com.example.util.SmsHelper.formatQuantity(quantity)} ${p.unit} to ${p.name} (stock: ${com.example.util.SmsHelper.formatQuantity(p.stock)})")
            }.onFailure { err ->
                emitMessage(err.message ?: "Add stock failed", isWarning = true)
            }
            onComplete?.invoke(res)
        }
    }

    fun editBatch(
        batchId: String,
        newQuantity: Double,
        newExpiryDateEpochMs: Long?,
        reason: String,
        onComplete: ((Result<ProductEntity>) -> Unit)? = null
    ) {
        val staff = _currentStaff.value?.name ?: "Admin"
        val existingBatch = batches.value.firstOrNull { it.id == batchId }
        val product = existingBatch?.let { b -> products.value.firstOrNull { it.id == b.productId } }
        val delta = existingBatch?.let { BatchManager.roundQty(newQuantity - it.quantity) }
        val prodLabel = product?.name ?: batchId
        val unitLabel = product?.unit ?: ""
        val oldQtyStr = existingBatch?.let { com.example.util.SmsHelper.formatQuantity(it.quantity) } ?: "?"
        val newQtyStr = com.example.util.SmsHelper.formatQuantity(newQuantity)
        val oldExpStr = BatchManager.expiryDayKey(existingBatch?.expiryDateEpochMs) ?: "None"
        val newExpStr = BatchManager.expiryDayKey(newExpiryDateEpochMs) ?: "None"

        runWithManagerApproval(
            action = ManagerApprovalAction.STOCK_ADJUST,
            entityId = product?.id ?: batchId,
            summary = "Edit Batch: $prodLabel",
            details = "Qty $oldQtyStr -> $newQtyStr $unitLabel • Expiry $oldExpStr -> $newExpStr • ${reason.ifBlank { "Edit batch" }}",
            amountDelta = delta
        ) { approver ->
            viewModelScope.launch {
                val res = repository.editBatch(
                    batchId = batchId,
                    newQuantity = newQuantity,
                    newExpiryDateEpochMs = newExpiryDateEpochMs,
                    reason = reason,
                    staffName = staff,
                    approverName = approver?.name
                )
                res.onSuccess { p ->
                    triggerImmediateDriveSync("Batch updated: ${p.name}")
                    emitMessage("Updated ${p.name} batch (stock: ${com.example.util.SmsHelper.formatQuantity(p.stock)} ${p.unit})")
                }.onFailure { err ->
                    emitMessage(err.message ?: "Batch update failed", isWarning = true)
                }
                onComplete?.invoke(res)
            }
        }
    }

    fun adjustStock(
        productId: String,
        delta: Double,
        reason: String,
        expiryDateEpochMs: Long? = null,
        costPerUnit: Double? = null
    ) {
        val staff = _currentStaff.value?.name ?: "Admin"
        val prod = products.value.firstOrNull { it.id == productId }
        val deltaPrefix = if (delta >= 0) "+" else ""
        runWithManagerApproval(
            action = ManagerApprovalAction.STOCK_ADJUST,
            entityId = productId,
            summary = "Stock Adjust: ${prod?.name ?: productId}",
            details = "$deltaPrefix${com.example.util.SmsHelper.formatQuantity(delta)} ${prod?.unit ?: ""} • ${reason.ifBlank { "Manual Adjustment" }}",
            amountDelta = delta
        ) { approver ->
            viewModelScope.launch {
                val res = repository.adjustStock(
                    productId = productId,
                    delta = delta,
                    reason = reason,
                    staffName = staff,
                    expiryDateEpochMs = expiryDateEpochMs,
                    costPerUnit = costPerUnit,
                    approverName = approver?.name
                )
                res.onSuccess { p ->
                    if (delta > BatchManager.EPSILON) {
                        rememberLastAddedQuantity(productId, delta)
                    }
                    triggerImmediateDriveSync("Stock updated: ${p.name}")
                    emitMessage("Updated ${p.name} stock to ${com.example.util.SmsHelper.formatQuantity(p.stock)} ${p.unit}")
                }.onFailure { err ->
                    emitMessage(err.message ?: "Stock update failed", isWarning = true)
                }
            }
        }
    }

    fun writeOffExpiredStock(productId: String? = null) {
        val staff = _currentStaff.value?.name ?: "Admin"
        val strings = com.example.i18n.Translations.forCode(settings.value.languageCode)
        viewModelScope.launch {
            val res = repository.writeOffExpiredStock(staffName = staff, productId = productId)
            res.onSuccess { outcome ->
                if (outcome.batchesRemoved == 0) {
                    emitMessage(strings.noExpiredStockMessage)
                } else {
                    triggerImmediateDriveSync("Expired stock write-off")
                    val unitsText = com.example.util.SmsHelper.formatQuantity(outcome.totalUnitsWrittenOff)
                    emitMessage("${strings.writeOffSuccessPrefix}: $unitsText (${outcome.batchesRemoved})")
                }
            }.onFailure { err ->
                emitMessage(err.message ?: "Write-off failed", isWarning = true)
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
        val resolvedQtys = PosCalculations.resolveRefundQtyPerLine(sale.parsedItems, refundQuantities)
        val refundSummaryDetails = sale.parsedItems.mapIndexedNotNull { idx, item ->
            val q = resolvedQtys[idx]
            if (q > 0.0001) "${item.name} x${com.example.util.SmsHelper.formatQuantity(q)}" else null
        }.joinToString(", ").ifBlank { sale.receiptNumber }

        runWithManagerApproval(
            action = ManagerApprovalAction.REFUND,
            entityId = sale.id,
            summary = "Refund ${sale.receiptNumber}",
            details = refundSummaryDetails,
            amountDelta = -PosCalculations.round2(refundAmount)
        ) { approver ->
            viewModelScope.launch {
                val res = repository.processRefund(
                    saleId = sale.id,
                    refundQuantities = refundQuantities,
                    refundAmount = refundAmount,
                    staffName = staffName,
                    approverName = approver?.name
                )
                res.onSuccess {
                    triggerImmediateDriveSync("Refund: ${sale.receiptNumber}")
                    emitMessage("Refund processed & stock restored")
                }.onFailure { err ->
                    emitMessage(err.message ?: "Refund failed", isWarning = true)
                }
            }
        }
    }

    // --- SHIFTS, CASH DRAWER & Z-REPORT ---

    fun buildZReportForShift(shift: ShiftEntity): ZReportSummary {
        return PosCalculations.calculateZReportSummary(
            shift = shift,
            sales = sales.value,
            creditPayments = creditPayments.value,
            auditLogs = auditLogs.value,
            cashMovements = cashMovements.value
        )
    }

    fun recordCashMovement(
        type: CashMovementType,
        amount: Double,
        reason: String,
        onComplete: ((Result<CashMovementEntity>) -> Unit)? = null
    ) {
        val roundedAmount = PosCalculations.round2(amount)
        if (roundedAmount <= 0.0 || amount.isNaN() || amount.isInfinite()) {
            val err = IllegalArgumentException("Amount must be greater than 0")
            emitMessage("Enter a valid amount greater than 0", isWarning = true)
            onComplete?.invoke(Result.failure(err))
            return
        }
        val cleanReason = reason.trim()
        if (cleanReason.isBlank()) {
            val err = IllegalArgumentException("Reason is required")
            emitMessage("Please enter a reason", isWarning = true)
            onComplete?.invoke(Result.failure(err))
            return
        }

        viewModelScope.launch {
            val openShift = activeOpenShift.value ?: repository.getOpenShiftOnce()
            if (openShift == null) {
                val err = IllegalStateException("No open shift for cash movement")
                emitMessage("Open a shift first before recording cash movements", isWarning = true)
                onComplete?.invoke(Result.failure(err))
                return@launch
            }
            val currentSettings = repository.getSettingsOnce() ?: settings.value
            val staffName = _currentStaff.value?.name ?: "Staff"
            val currency = currentSettings.currencyCode
            val executeMovement: (StaffEntity?) -> Unit = { approver ->
                viewModelScope.launch {
                    val res = repository.recordCashMovement(
                        shiftId = openShift.id,
                        type = type,
                        amount = roundedAmount,
                        reason = cleanReason,
                        staffName = staffName,
                        approverName = approver?.name
                    )
                    res.onSuccess { saved ->
                        val label = if (type == CashMovementType.CASH_IN) "Cash In" else "Cash Out"
                        triggerImmediateDriveSync("$label: ${saved.amount}")
                        emitMessage(
                            "$label recorded: ${com.example.i18n.SupportedLocales.formatMoney(saved.amount, currency)}"
                        )
                    }.onFailure { err ->
                        emitMessage(err.message ?: "Unable to record cash movement", isWarning = true)
                    }
                    onComplete?.invoke(res)
                }
            }

            if (type == CashMovementType.CASH_OUT) {
                runWithManagerApproval(
                    action = ManagerApprovalAction.CASH_OUT,
                    entityId = openShift.id,
                    summary = "Cash Out ${com.example.i18n.SupportedLocales.formatMoney(roundedAmount, currency)}",
                    details = "Reason: $cleanReason • Limit ${com.example.i18n.SupportedLocales.formatMoney(currentSettings.approvalCashOutLimit, currency)}",
                    amountDelta = -roundedAmount,
                    cashOutAmount = roundedAmount,
                    settingsOverride = currentSettings,
                    onApproved = executeMovement
                )
            } else {
                executeMovement(null)
            }
        }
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

    // --- EXPENSES (ADMIN ONLY) ---

    fun saveExpense(expense: ExpenseEntity, onResult: ((Result<ExpenseEntity>) -> Unit)? = null) {
        if (_currentStaff.value?.staffRole != StaffRole.ADMIN) {
            val err = IllegalAccessException("Admin access required")
            emitMessage("Admin access required", isWarning = true)
            onResult?.invoke(Result.failure(err))
            return
        }
        viewModelScope.launch {
            val res = repository.saveExpense(expense)
            res.onSuccess { saved ->
                triggerImmediateDriveSync("Expense saved: ${saved.category}")
                emitMessage("Expense saved: ${saved.category}")
            }.onFailure { err ->
                emitMessage(err.message ?: "Unable to save expense", isWarning = true)
            }
            onResult?.invoke(res)
        }
    }

    fun deleteExpense(expense: ExpenseEntity) {
        if (_currentStaff.value?.staffRole != StaffRole.ADMIN) {
            emitMessage("Admin access required", isWarning = true)
            return
        }
        viewModelScope.launch {
            repository.deleteExpense(expense.id)
            triggerImmediateDriveSync("Expense deleted: ${expense.category}")
            emitMessage("Expense deleted")
        }
    }

    fun refreshRecurringExpenses() {
        viewModelScope.launch {
            val generated = repository.ensureRecurringMonthlyExpenses()
            if (generated.isNotEmpty()) {
                triggerImmediateDriveSync("Generated ${generated.size} recurring monthly expense(s)")
            }
        }
    }

    // --- SUPPLIERS & PURCHASES (ADMIN ONLY) ---

    fun saveSupplier(
        supplier: SupplierEntity,
        onResult: ((Result<SupplierEntity>) -> Unit)? = null
    ) {
        if (_currentStaff.value?.staffRole != StaffRole.ADMIN) {
            val err = IllegalAccessException("Admin access required")
            emitMessage("Admin access required", isWarning = true)
            onResult?.invoke(Result.failure(err))
            return
        }
        viewModelScope.launch {
            val res = repository.saveSupplier(supplier)
            res.onSuccess { saved ->
                triggerImmediateDriveSync("Supplier saved: ${saved.name}")
                emitMessage("Supplier saved: ${saved.name}")
            }.onFailure { err ->
                emitMessage(err.message ?: "Unable to save supplier", isWarning = true)
            }
            onResult?.invoke(res)
        }
    }

    fun recordPurchase(
        supplierId: String,
        invoiceNumber: String,
        items: List<PurchaseLineItem>,
        paidAmount: Double,
        dateEpochMs: Long,
        notes: String = "",
        onResult: ((Result<PurchaseEntity>) -> Unit)? = null
    ) {
        val staff = _currentStaff.value
        if (staff?.staffRole != StaffRole.ADMIN) {
            val err = IllegalAccessException("Admin access required")
            emitMessage("Admin access required", isWarning = true)
            onResult?.invoke(Result.failure(err))
            return
        }
        viewModelScope.launch {
            val res = repository.recordPurchase(
                supplierId = supplierId,
                invoiceNumber = invoiceNumber,
                items = items,
                paidAmount = paidAmount,
                dateEpochMs = dateEpochMs,
                receivedBy = staff.name,
                notes = notes
            )
            res.onSuccess { saved ->
                items.forEach { line ->
                    if (line.quantity > BatchManager.EPSILON) {
                        rememberLastAddedQuantity(line.productId, line.quantity)
                    }
                }
                triggerImmediateDriveSync("Stock received: ${saved.invoiceNumber}")
                emitMessage("Stock received & weighted average cost updated (#${saved.invoiceNumber})")
            }.onFailure { err ->
                emitMessage(err.message ?: "Unable to record purchase", isWarning = true)
            }
            onResult?.invoke(res)
        }
    }

    fun recordSupplierPayment(
        supplierId: String,
        amount: Double,
        paymentMethod: String,
        purchaseId: String? = null,
        notes: String = "",
        onResult: ((Result<SupplierPaymentEntity>) -> Unit)? = null
    ) {
        val staff = _currentStaff.value
        if (staff?.staffRole != StaffRole.ADMIN) {
            val err = IllegalAccessException("Admin access required")
            emitMessage("Admin access required", isWarning = true)
            onResult?.invoke(Result.failure(err))
            return
        }
        viewModelScope.launch {
            val res = repository.recordSupplierPayment(
                supplierId = supplierId,
                amount = amount,
                paymentMethod = paymentMethod,
                paidBy = staff.name,
                purchaseId = purchaseId,
                notes = notes
            )
            res.onSuccess { pay ->
                triggerImmediateDriveSync("Supplier payment: ${pay.supplierName}")
                emitMessage(
                    "Paid ${com.example.i18n.SupportedLocales.formatMoney(pay.amount, settings.value.currencyCode)} to ${pay.supplierName}"
                )
            }.onFailure { err ->
                emitMessage(err.message ?: "Unable to record supplier payment", isWarning = true)
            }
            onResult?.invoke(res)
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
