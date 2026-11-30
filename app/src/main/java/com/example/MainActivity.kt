package com.example

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.SaleEntity
import com.example.data.model.SmartRestockEngine
import com.example.data.model.StaffRole
import com.example.data.model.ZReportSummary
import com.example.data.remote.DriveAuthOutcome
import com.example.data.remote.GoogleDriveAuthManager
import com.example.i18n.SupportedLocales
import com.example.i18n.Translations
import com.example.ui.screens.AskStoreScreen
import com.example.ui.screens.AuditLogScreen
import com.example.ui.screens.CameraBarcodeScannerDialog
import com.example.ui.screens.CheckoutDialog
import com.example.ui.screens.CustomerLedgerScreen
import com.example.ui.screens.ExpensesScreen
import com.example.ui.screens.ExpiryAlertsDialog
import com.example.ui.screens.ExpiryWarningBanner
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.InventoryScreen
import com.example.ui.screens.ManagerApprovalDialog
import com.example.ui.screens.PinLockScreen
import com.example.ui.screens.ReceiveStockScreen
import com.example.ui.screens.RegisterScreen
import com.example.ui.screens.ReportsScreen
import com.example.ui.screens.RestockListScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ShiftDrawerScreen
import com.example.ui.screens.ShiftStatusPill
import com.example.ui.screens.SyncStatusPill
import com.example.ui.screens.TaxInvoiceReceiptDialog
import com.example.ui.screens.ZReportDialog
import com.example.ui.theme.SwiftPosTheme
import com.example.util.SmsHelper
import com.example.util.SmsSendResult
import com.example.viewmodel.PosUiEvent
import com.example.viewmodel.SwiftPosViewModel
import kotlinx.coroutines.launch

enum class MainTab { REGISTER, INVENTORY, HISTORY, REPORTS, SETTINGS }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: SwiftPosViewModel = viewModel(
                factory = SwiftPosViewModel.provideFactory(applicationContext)
            )
            SwiftPosRootApp(viewModel = viewModel)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwiftPosRootApp(viewModel: SwiftPosViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currentStaff by viewModel.currentStaff.collectAsStateWithLifecycle()
    val staffList by viewModel.staffList.collectAsStateWithLifecycle()
    val products by viewModel.products.collectAsStateWithLifecycle()
    val batches by viewModel.batches.collectAsStateWithLifecycle()
    val stockLogs by viewModel.stockLogs.collectAsStateWithLifecycle()
    val sales by viewModel.sales.collectAsStateWithLifecycle()
    val heldOrders by viewModel.heldOrders.collectAsStateWithLifecycle()
    val cartItems by viewModel.cartItems.collectAsStateWithLifecycle()
    val cartTotals by viewModel.cartTotals.collectAsStateWithLifecycle()
    val orderDiscountType by viewModel.orderDiscountType.collectAsStateWithLifecycle()
    val orderDiscountValue by viewModel.orderDiscountValue.collectAsStateWithLifecycle()
    val expiryAlerts by viewModel.expiryAlerts.collectAsStateWithLifecycle()
    val recentCreditCustomers by viewModel.recentCreditCustomers.collectAsStateWithLifecycle()
    val creditPayments by viewModel.creditPayments.collectAsStateWithLifecycle()
    val creditCustomers by viewModel.creditCustomers.collectAsStateWithLifecycle()
    val customerLedgerAccounts by viewModel.customerLedgerAccounts.collectAsStateWithLifecycle()
    val shifts by viewModel.shifts.collectAsStateWithLifecycle()
    val activeOpenShift by viewModel.activeOpenShift.collectAsStateWithLifecycle()
    val cashMovements by viewModel.cashMovements.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val loyaltyMembers by viewModel.loyaltyMembers.collectAsStateWithLifecycle()
    val expenses by viewModel.expenses.collectAsStateWithLifecycle()
    val suppliers by viewModel.suppliers.collectAsStateWithLifecycle()
    val purchases by viewModel.purchases.collectAsStateWithLifecycle()
    val supplierPayments by viewModel.supplierPayments.collectAsStateWithLifecycle()
    val supplierPayableSummaries by viewModel.supplierPayableSummaries.collectAsStateWithLifecycle()
    val lastAddedQtyByProduct by viewModel.lastAddedQtyByProduct.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val loginLockoutState by viewModel.loginLockoutState.collectAsStateWithLifecycle()
    val pendingPinChangeStaff by viewModel.pendingPinChangeStaff.collectAsStateWithLifecycle()
    val pendingManagerApproval by viewModel.pendingManagerApproval.collectAsStateWithLifecycle()

    val strings = remember(settings.languageCode) { Translations.forCode(settings.languageCode) }
    val layoutDirection = remember(settings.languageCode) { SupportedLocales.layoutDirectionFor(settings.languageCode) }

    var activeTab by remember { mutableStateOf(MainTab.REGISTER) }
    var showCustomerLedger by remember { mutableStateOf(false) }
    var selectedLedgerCustomerKey by remember { mutableStateOf<String?>(null) }
    var showShiftDrawer by remember { mutableStateOf(false) }
    var showAuditLog by remember { mutableStateOf(false) }
    var showAskStore by remember { mutableStateOf(false) }
    var showRestockList by remember { mutableStateOf(false) }
    var showExpenses by remember { mutableStateOf(false) }
    var showReceiveStock by remember { mutableStateOf(false) }
    val urgentRestockCount = remember(products, sales) {
        SmartRestockEngine.computeRestockReport(products, sales).urgentCount
    }
    var activeZReport by remember { mutableStateOf<ZReportSummary?>(null) }
    var showCheckoutDialog by remember { mutableStateOf(false) }
    var receiptSale by remember { mutableStateOf<SaleEntity?>(null) }
    var showScannerDialog by remember { mutableStateOf(false) }
    var unmatchedScannedCode by remember { mutableStateOf<String?>(null) }
    var pendingNewProductBarcode by remember { mutableStateOf<String?>(null) }
    var showExpiryDialog by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    var isDriveConnecting by remember { mutableStateOf(false) }
    var pendingDriveHintEmail by remember { mutableStateOf<String?>(null) }

    val credentialManager = remember(context) { CredentialManager.create(context) }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { activityResult ->
        scope.launch {
            val outcome = GoogleDriveAuthManager.handleConsentActivityResult(
                context = context,
                resultCode = activityResult.resultCode,
                data = activityResult.data,
                hintEmail = pendingDriveHintEmail
            )
            pendingDriveHintEmail = null
            isDriveConnecting = false
            when (outcome) {
                is DriveAuthOutcome.Authorized -> {
                    viewModel.emitMessage("Google Drive Sync connected (${outcome.ownerEmail})")
                }
                is DriveAuthOutcome.Error -> {
                    viewModel.emitMessage(outcome.message, isWarning = true)
                }
                DriveAuthOutcome.Cancelled -> Unit
                is DriveAuthOutcome.NeedsResolution -> Unit
            }
        }
    }

    val onConnectGoogleDrive: () -> Unit = {
        if (!isDriveConnecting) {
            isDriveConnecting = true
            scope.launch {
                when (val outcome = GoogleDriveAuthManager.connectGoogleDrive(context, credentialManager)) {
                    is DriveAuthOutcome.Authorized -> {
                        isDriveConnecting = false
                        viewModel.emitMessage("Google Drive Sync connected (${outcome.ownerEmail})")
                    }
                    is DriveAuthOutcome.NeedsResolution -> {
                        pendingDriveHintEmail = outcome.hintEmail
                        driveConsentLauncher.launch(
                            IntentSenderRequest.Builder(outcome.pendingIntent.intentSender).build()
                        )
                    }
                    DriveAuthOutcome.Cancelled -> {
                        isDriveConnecting = false
                    }
                    is DriveAuthOutcome.Error -> {
                        isDriveConnecting = false
                        viewModel.emitMessage(outcome.message, isWarning = true)
                    }
                }
            }
        }
    }

    val onDisconnectGoogleDrive: () -> Unit = {
        if (currentStaff?.staffRole != StaffRole.ADMIN) {
            viewModel.emitMessage("Admin access required to disconnect Google Drive", isWarning = true)
        } else {
            scope.launch {
                GoogleDriveAuthManager.signOut(
                    context = context,
                    credentialManager = credentialManager,
                    onBeforeSignOut = { viewModel.stopDriveSyncSession() }
                )
                viewModel.emitMessage("Disconnected Google Drive (Local offline mode active)")
            }
        }
    }

    // Silent Google Drive session restore on startup for previously linked owners
    LaunchedEffect(Unit) {
        GoogleDriveAuthManager.trySilentRestore(context)
    }

    // Collect one-shot UI events (Top notice banners, Credit SMS auto-send, Receipt modal)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is PosUiEvent.ShowMessage -> {
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            SwiftPosSnackbarVisuals(
                                message = event.message,
                                isWarning = event.isWarning,
                                duration = if (event.isWarning) SnackbarDuration.Long else SnackbarDuration.Short
                            )
                        )
                    }
                }
                is PosUiEvent.OpenReceipt -> {
                    receiptSale = event.sale
                }
                is PosUiEvent.SendCreditSms -> {
                    val result = SmsHelper.sendCreditSms(context, event.phone, event.message)
                    val msg = when (result) {
                        is SmsSendResult.SentDirectly -> "Credit SMS sent automatically to ${result.phone}"
                        is SmsSendResult.OpenedComposer -> "Opened SMS composer for ${result.phone}"
                        is SmsSendResult.Failed -> "SMS notice error: ${result.reason}"
                    }
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            SwiftPosSnackbarVisuals(
                                message = msg,
                                isWarning = result is SmsSendResult.Failed,
                                duration = SnackbarDuration.Short
                            )
                        )
                    }
                }
            }
        }
    }

    // Hardware Back handling across tabs & double-back to exit at root
    BackHandler(enabled = currentStaff != null && !showCustomerLedger && !showShiftDrawer && !showAuditLog && !showAskStore && !showRestockList && !showExpenses && !showReceiveStock) {
        when {
            activeZReport != null -> activeZReport = null
            showCheckoutDialog -> showCheckoutDialog = false
            receiptSale != null -> receiptSale = null
            showScannerDialog -> {
                showScannerDialog = false
                unmatchedScannedCode = null
            }
            showExpiryDialog -> showExpiryDialog = false
            activeTab != MainTab.REGISTER -> activeTab = MainTab.REGISTER
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackPressMs < 2000L) {
                    (context as? Activity)?.finish()
                } else {
                    lastBackPressMs = now
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            SwiftPosSnackbarVisuals(
                                message = strings.pressBackAgainToExit,
                                isWarning = false,
                                duration = SnackbarDuration.Short
                            )
                        )
                    }
                }
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        SwiftPosTheme(darkThemeMode = settings.darkThemeMode) {
            val staff = currentStaff
            if (staff == null) {
                Box(modifier = Modifier.fillMaxSize()) {
                    PinLockScreen(
                        settings = settings,
                        strings = strings,
                        syncStatus = syncStatus,
                        isDriveConnecting = isDriveConnecting,
                        staffList = staffList,
                        lockoutState = loginLockoutState,
                        pendingPinChangeStaff = pendingPinChangeStaff,
                        onLoginStaffPin = { staffId, pin, cb -> viewModel.loginWithStaffPin(staffId, pin, cb) },
                        onRefreshLockout = { viewModel.refreshLoginLockout() },
                        onCompleteForcedPinChange = { staffId, newPin, confirmPin, cb ->
                            viewModel.completeForcedPinChange(staffId, newPin, confirmPin, cb)
                        },
                        onCancelForcedPinChange = { viewModel.cancelForcedPinChange() },
                        onChangeLanguage = { code -> viewModel.updateSettings(settings.copy(languageCode = code)) },
                        onToggleTheme = {
                            val next = if (settings.darkThemeMode == "DARK") "LIGHT" else "DARK"
                            viewModel.updateSettings(settings.copy(darkThemeMode = next))
                        },
                        onConnectGoogleDrive = onConnectGoogleDrive
                    )
                    TopNoticeSnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            } else {
                val navItems = remember(strings, staff.staffRole) {
                    buildList {
                        add(NavEntry(MainTab.REGISTER, strings.registerTab, Icons.Default.PointOfSale))
                        add(NavEntry(MainTab.INVENTORY, strings.inventoryTab, Icons.Default.Inventory2))
                        add(NavEntry(MainTab.HISTORY, strings.historyTab, Icons.AutoMirrored.Filled.ReceiptLong))
                        if (staff.staffRole == StaffRole.ADMIN) {
                            add(NavEntry(MainTab.REPORTS, strings.reportsTab, Icons.Default.BarChart))
                        }
                        add(NavEntry(MainTab.SETTINGS, strings.settingsTab, Icons.Default.Settings))
                    }
                }

                // If cashier somehow was on Reports, return to Register
                if (activeTab == MainTab.REPORTS && staff.staffRole != StaffRole.ADMIN) {
                    activeTab = MainTab.REGISTER
                }

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useNavRail = maxWidth >= 840.dp

                    Scaffold(
                        contentWindowInsets = WindowInsets.safeDrawing,
                        topBar = {
                            TopAppBar(
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.surface
                                ),
                                title = {
                                    Column {
                                        Text(
                                            text = settings.storeName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${staff.name} (${staff.role})",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                },
                                actions = {
                                    if (staff.staffRole == StaffRole.ADMIN) {
                                        IconButton(
                                            onClick = {
                                                showCustomerLedger = false
                                                showShiftDrawer = false
                                                showAuditLog = false
                                                showRestockList = false
                                                showExpenses = false
                                                showReceiveStock = false
                                                showAskStore = true
                                            },
                                            modifier = Modifier.testTag("header_ask_store_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AutoAwesome,
                                                contentDescription = strings.askYourStore,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    ShiftStatusPill(
                                        activeShift = activeOpenShift,
                                        strings = strings,
                                        onClick = {
                                            showCustomerLedger = false
                                            showAuditLog = false
                                            showAskStore = false
                                            showRestockList = false
                                            showExpenses = false
                                            showReceiveStock = false
                                            showShiftDrawer = true
                                        },
                                        modifier = Modifier.padding(end = 4.dp)
                                    )
                                    SyncStatusPill(
                                        syncStatus = syncStatus,
                                        strings = strings,
                                        onClick = {
                                            showCustomerLedger = false
                                            showShiftDrawer = false
                                            showAuditLog = false
                                            showAskStore = false
                                            showRestockList = false
                                            showExpenses = false
                                            showReceiveStock = false
                                            activeTab = MainTab.SETTINGS
                                        }
                                    )
                                    IconButton(
                                        onClick = { showExpiryDialog = true },
                                        modifier = Modifier.testTag("header_expiry_bell_button")
                                    ) {
                                        BadgedBox(
                                            badge = {
                                                if (expiryAlerts.isNotEmpty()) {
                                                    Badge { Text(expiryAlerts.size.toString()) }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Notifications,
                                                contentDescription = "Expiry Alerts"
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { viewModel.lockRegister() },
                                        modifier = Modifier.testTag("header_lock_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Lock,
                                            contentDescription = strings.logoutLock
                                        )
                                    }
                                }
                            )
                        },
                        bottomBar = {
                            if (!useNavRail) {
                                NavigationBar {
                                    navItems.forEach { item ->
                                        NavigationBarItem(
                                            selected = !showCustomerLedger && !showShiftDrawer && !showAuditLog && !showAskStore && !showRestockList && !showExpenses && !showReceiveStock && activeTab == item.tab,
                                            onClick = {
                                                showCustomerLedger = false
                                                showShiftDrawer = false
                                                showAuditLog = false
                                                showAskStore = false
                                                showRestockList = false
                                                showExpenses = false
                                                showReceiveStock = false
                                                activeTab = item.tab
                                            },
                                            icon = { Icon(item.icon, contentDescription = item.label) },
                                            label = {
                                                Text(
                                                    item.label,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            modifier = Modifier.testTag("nav_tab_${item.tab.name.lowercase()}")
                                        )
                                    }
                                }
                            }
                        }
                    ) { innerPadding ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            if (useNavRail) {
                                NavigationRail {
                                    navItems.forEach { item ->
                                        NavigationRailItem(
                                            selected = !showCustomerLedger && !showShiftDrawer && !showAuditLog && !showAskStore && !showRestockList && !showExpenses && !showReceiveStock && activeTab == item.tab,
                                            onClick = {
                                                showCustomerLedger = false
                                                showShiftDrawer = false
                                                showAuditLog = false
                                                showAskStore = false
                                                showRestockList = false
                                                showExpenses = false
                                                showReceiveStock = false
                                                activeTab = item.tab
                                            },
                                            icon = { Icon(item.icon, contentDescription = item.label) },
                                            label = { Text(item.label, maxLines = 1) },
                                            modifier = Modifier.testTag("rail_tab_${item.tab.name.lowercase()}")
                                        )
                                    }
                                }
                            }

                            Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                                if (expiryAlerts.isNotEmpty()) {
                                    ExpiryWarningBanner(
                                        alerts = expiryAlerts,
                                        onClick = { showExpiryDialog = true },
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                }

                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    if (showReceiveStock) {
                                        ReceiveStockScreen(
                                            staffRole = staff.staffRole,
                                            products = products,
                                            batches = batches,
                                            lastAddedQtyByProduct = lastAddedQtyByProduct,
                                            suppliers = suppliers,
                                            purchases = purchases,
                                            supplierPayments = supplierPayments,
                                            supplierPayableSummaries = supplierPayableSummaries,
                                            settings = settings,
                                            strings = strings,
                                            onBack = { showReceiveStock = false },
                                            onSaveSupplier = { sup, cb -> viewModel.saveSupplier(sup, cb) },
                                            onRecordPurchase = { supId, inv, items, paid, dateMs, notes, cb ->
                                                viewModel.recordPurchase(supId, inv, items, paid, dateMs, notes, cb)
                                            },
                                            onRecordSupplierPayment = { supId, amt, method, purId, notes, cb ->
                                                viewModel.recordSupplierPayment(supId, amt, method, purId, notes, cb)
                                            },
                                            onStatusMessage = { msg, warn -> viewModel.emitMessage(msg, isWarning = warn) }
                                        )
                                    } else if (showExpenses) {
                                        LaunchedEffect(Unit) {
                                            viewModel.refreshRecurringExpenses()
                                        }
                                        ExpensesScreen(
                                            staffRole = staff.staffRole,
                                            expenses = expenses,
                                            settings = settings,
                                            strings = strings,
                                            onBack = { showExpenses = false },
                                            onSaveExpense = { viewModel.saveExpense(it) },
                                            onDeleteExpense = { viewModel.deleteExpense(it) }
                                        )
                                    } else if (showRestockList) {
                                        RestockListScreen(
                                            products = products,
                                            sales = sales,
                                            settings = settings,
                                            strings = strings,
                                            isAdmin = staff.staffRole == StaffRole.ADMIN,
                                            onBack = { showRestockList = false },
                                            onApplyRestock = { prodId, qty, reason, expiryMs ->
                                                viewModel.adjustStock(prodId, qty, reason, expiryMs)
                                            },
                                            onStatusMessage = { viewModel.emitMessage(it) }
                                        )
                                    } else if (showAskStore) {
                                        AskStoreScreen(
                                            staffRole = staff.staffRole,
                                            products = products,
                                            sales = sales,
                                            creditPayments = creditPayments,
                                            creditCustomers = creditCustomers,
                                            settings = settings,
                                            strings = strings,
                                            onBack = { showAskStore = false },
                                            onStatusMessage = { viewModel.emitMessage(it) }
                                        )
                                    } else if (showAuditLog) {
                                        AuditLogScreen(
                                            staffRole = staff.staffRole,
                                            auditLogs = auditLogs,
                                            settings = settings,
                                            strings = strings,
                                            onBack = { showAuditLog = false }
                                        )
                                    } else if (showShiftDrawer) {
                                        ShiftDrawerScreen(
                                            staffRole = staff.staffRole,
                                            shifts = shifts,
                                            activeShift = activeOpenShift,
                                            settings = settings,
                                            strings = strings,
                                            buildZReport = { sh -> viewModel.buildZReportForShift(sh) },
                                            onBack = { showShiftDrawer = false },
                                            onOpenShift = { openingCash, notes ->
                                                viewModel.openShift(openingCash, notes)
                                            },
                                            onCloseShift = { countedCash, notes, onClosed ->
                                                viewModel.closeActiveShift(countedCash, notes, onClosed)
                                            },
                                            onViewZReport = { summary -> activeZReport = summary },
                                            onOpenAuditLog = { showAuditLog = true },
                                            cashMovements = cashMovements,
                                            onRecordCashMovement = { type, amt, reason ->
                                                viewModel.recordCashMovement(type, amt, reason)
                                            }
                                        )
                                    } else if (showCustomerLedger) {
                                        CustomerLedgerScreen(
                                            accounts = customerLedgerAccounts,
                                            sales = sales,
                                            payments = creditPayments,
                                            settings = settings,
                                            strings = strings,
                                            initialCustomerKey = selectedLedgerCustomerKey,
                                            onBack = {
                                                showCustomerLedger = false
                                                selectedLedgerCustomerKey = null
                                            },
                                            onRecordCustomerPayment = { key, amt, viaCard, note ->
                                                viewModel.recordCustomerLedgerPayment(key, amt, viaCard, note)
                                            },
                                            onSaveCreditLimit = { key, name, phone, limit, block ->
                                                viewModel.saveCustomerCreditLimit(key, name, phone, limit, block)
                                            },
                                            onSendSmsReminder = { phone, body ->
                                                val res = SmsHelper.sendCreditSms(context, phone, body)
                                                val msg = when (res) {
                                                    is SmsSendResult.SentDirectly -> "Overdue reminder SMS sent to ${res.phone}"
                                                    is SmsSendResult.OpenedComposer -> "Opened SMS composer for ${res.phone}"
                                                    is SmsSendResult.Failed -> "SMS failed: ${res.reason}"
                                                }
                                                viewModel.emitMessage(msg, isWarning = res is SmsSendResult.Failed)
                                            }
                                        )
                                    } else when (activeTab) {
                                        MainTab.REGISTER -> RegisterScreen(
                                            products = products,
                                            cartItems = cartItems,
                                            cartTotals = cartTotals,
                                            orderDiscountType = orderDiscountType,
                                            orderDiscountValue = orderDiscountValue,
                                            heldOrders = heldOrders,
                                            settings = settings,
                                            strings = strings,
                                            onAddProduct = { viewModel.addProductToCart(it) },
                                            onUpdateQty = { id, q -> viewModel.updateCartItemQuantity(id, q) },
                                            onRemoveItem = { viewModel.removeCartItem(it) },
                                            onUpdateItemDiscount = { id, t, v -> viewModel.updateCartItemDiscount(id, t, v) },
                                            onSetOrderDiscount = { t, v -> viewModel.setOrderDiscount(t, v) },
                                            onClearCart = { viewModel.clearCart() },
                                            onHoldOrder = { lbl -> viewModel.holdCurrentOrder(lbl) },
                                            onResumeHeldOrder = { viewModel.resumeHeldOrder(it) },
                                            onDeleteHeldOrder = { viewModel.deleteHeldOrder(it) },
                                            onOpenScanner = {
                                                unmatchedScannedCode = null
                                                showScannerDialog = true
                                            },
                                            onBarcodeWedgeScanned = { code ->
                                                viewModel.handleBarcodeScanned(code) { notFound ->
                                                    unmatchedScannedCode = notFound
                                                    showScannerDialog = true
                                                }
                                            },
                                            onOpenCheckout = { showCheckoutDialog = true },
                                            batches = batches
                                        )

                                        MainTab.INVENTORY -> InventoryScreen(
                                            products = products,
                                            batches = batches,
                                            stockLogs = stockLogs,
                                            settings = settings,
                                            strings = strings,
                                            isAdmin = staff.staffRole == StaffRole.ADMIN,
                                            urgentRestockCount = urgentRestockCount,
                                            lastAddedQtyByProduct = lastAddedQtyByProduct,
                                            onSaveProduct = { viewModel.saveProduct(it) },
                                            onDeleteProduct = { viewModel.deleteProduct(it) },
                                            onAdjustStock = { id, d, r, exp -> viewModel.adjustStock(id, d, r, exp) },
                                            onAddStockBatch = { id, qty, exp, cost ->
                                                viewModel.addStockBatch(id, qty, exp, cost)
                                            },
                                            onEditBatch = { batchId, newQty, newExp, reason ->
                                                viewModel.editBatch(batchId, newQty, newExp, reason)
                                            },
                                            onWriteOffExpired = { prodId -> viewModel.writeOffExpiredStock(prodId) },
                                            onImportProducts = { viewModel.importProducts(it) },
                                            onOpenRestockList = { showRestockList = true },
                                            onOpenReceiveStock = { showReceiveStock = true },
                                            onApplyExpiryMarkdown = { prodId, pct ->
                                                viewModel.applyExpiryPriceMarkdown(prodId, pct)
                                            },
                                            pendingNewProductBarcode = pendingNewProductBarcode,
                                            onClearPendingBarcode = { pendingNewProductBarcode = null },
                                            onShowMessage = { viewModel.emitMessage(it) }
                                        )

                                        MainTab.HISTORY -> HistoryScreen(
                                            sales = sales,
                                            creditPayments = creditPayments,
                                            settings = settings,
                                            strings = strings,
                                            onOpenReceipt = { receiptSale = it },
                                            onResendCreditSms = { sale ->
                                                val phone = sale.customerPhone
                                                if (!phone.isNullOrBlank()) {
                                                    val body = SmsHelper.buildCreditNoticeForSale(settings, sale)
                                                    val res = SmsHelper.sendCreditSms(context, phone, body)
                                                    val msg = when (res) {
                                                        is SmsSendResult.SentDirectly -> "Reminder SMS sent to ${res.phone}"
                                                        is SmsSendResult.OpenedComposer -> "Opened SMS composer for ${res.phone}"
                                                        is SmsSendResult.Failed -> "SMS failed: ${res.reason}"
                                                    }
                                                    viewModel.emitMessage(msg)
                                                }
                                            },
                                            onMarkCreditPaid = { s, viaCard -> viewModel.markCreditPaid(s, viaCard) },
                                            onRecordPartialCreditPayment = { s, amt, viaCard, note ->
                                                viewModel.recordPartialCreditPayment(s, amt, viaCard, note)
                                            },
                                            onOpenCustomerLedger = { key ->
                                                selectedLedgerCustomerKey = key
                                                showCustomerLedger = true
                                            },
                                            onProcessRefund = { s, map -> viewModel.processRefund(s, map) }
                                        )

                                        MainTab.REPORTS -> ReportsScreen(
                                            staffRole = staff.staffRole,
                                            sales = sales,
                                            products = products,
                                            expiryAlerts = expiryAlerts,
                                            settings = settings,
                                            strings = strings,
                                            computeCreditCustomers = { list, unpaid ->
                                                viewModel.computeCreditCustomerSummaries(list, unpaid)
                                            },
                                            expenses = expenses,
                                            onOpenCustomerLedger = { key ->
                                                selectedLedgerCustomerKey = key
                                                showCustomerLedger = true
                                            },
                                            onOpenShiftDrawer = {
                                                showShiftDrawer = true
                                            },
                                            onOpenAuditLog = {
                                                showAuditLog = true
                                            },
                                            onOpenAskStore = {
                                                showAskStore = true
                                            },
                                            onOpenRestockList = {
                                                showRestockList = true
                                            },
                                            onOpenExpenses = {
                                                showExpenses = true
                                            },
                                            onOpenReceiveStock = {
                                                showReceiveStock = true
                                            }
                                        )

                                        MainTab.SETTINGS -> SettingsScreen(
                                            currentStaff = staff,
                                            staffList = staffList,
                                            settings = settings,
                                            strings = strings,
                                            syncStatus = syncStatus,
                                            isDriveConnecting = isDriveConnecting,
                                            onUpdateSettings = { viewModel.updateSettings(it) },
                                            onAddStaff = { n, r, p, c, cb -> viewModel.addStaff(n, r, p, c, cb) },
                                            onUpdateStaffPin = { id, p, c, cb -> viewModel.updateStaffPin(id, p, c, cb) },
                                            onDeleteStaff = { id, cb -> viewModel.deleteStaff(id, cb) },
                                            onConnectGoogleDrive = onConnectGoogleDrive,
                                            onDisconnectGoogleDrive = onDisconnectGoogleDrive,
                                            onForceCloudSync = { viewModel.forceFullCloudSync() },
                                            onShowMessage = { viewModel.emitMessage(it) },
                                            sales = sales,
                                            creditPayments = creditPayments,
                                            products = products,
                                            batches = batches,
                                            loyaltyMembers = loyaltyMembers,
                                            onAdjustLoyaltyBalance = { phoneKey, delta ->
                                                viewModel.adjustLoyaltyMemberBalance(phoneKey, delta)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Keep expiry warnings and status notices at the top so they never cover the bottom Checkout bar
                    TopNoticeSnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }

                // Modals
                if (showCheckoutDialog) {
                    CheckoutDialog(
                        cartItems = cartItems,
                        cartTotals = cartTotals,
                        settings = settings,
                        strings = strings,
                        recentCreditCustomers = recentCreditCustomers,
                        ledgerAccounts = customerLedgerAccounts,
                        loyaltyMembers = loyaltyMembers,
                        onDismiss = { showCheckoutDialog = false },
                        onConfirmCheckout = { method, cash, card, credit, cName, cPhone, notes, sendSms, dueDateMs, qrWalletName, loyaltyPhone, redeemLoyalty, redeemCount ->
                            showCheckoutDialog = false
                            viewModel.completeCheckout(
                                paymentMethod = method,
                                cashTendered = cash,
                                cardPaid = card,
                                creditAmount = credit,
                                customerName = cName,
                                customerPhone = cPhone,
                                notes = notes,
                                sendAutoSms = sendSms,
                                creditDueDateEpochMs = dueDateMs,
                                qrWalletName = qrWalletName,
                                loyaltyPhone = loyaltyPhone,
                                redeemLoyaltyReward = redeemLoyalty,
                                redeemRewardCount = redeemCount
                            )
                        }
                    )
                }

                receiptSale?.let { sale ->
                    TaxInvoiceReceiptDialog(
                        sale = sale,
                        settings = settings,
                        strings = strings,
                        onDismiss = { receiptSale = null },
                        onStatusMessage = { viewModel.emitMessage(it) }
                    )
                }

                if (showScannerDialog) {
                    CameraBarcodeScannerDialog(
                        products = products,
                        unmatchedBarcode = unmatchedScannedCode,
                        createProductLabel = strings.createProductWithBarcode,
                        onDismiss = {
                            showScannerDialog = false
                            unmatchedScannedCode = null
                        },
                        onCodeSubmitted = { code ->
                            viewModel.handleBarcodeScanned(code) { notFound ->
                                unmatchedScannedCode = notFound
                            }
                            if (products.any { it.barcode.equals(code, true) || it.sku.equals(code, true) }) {
                                showScannerDialog = false
                                unmatchedScannedCode = null
                            }
                        },
                        onLinkBarcodeToProduct = { productId, code ->
                            viewModel.linkBarcodeToProduct(productId, code)
                            unmatchedScannedCode = null
                        },
                        onCreateNewProduct = { code ->
                            showScannerDialog = false
                            unmatchedScannedCode = null
                            showCustomerLedger = false
                            showShiftDrawer = false
                            showAuditLog = false
                            showAskStore = false
                            showRestockList = false
                            pendingNewProductBarcode = code
                            activeTab = MainTab.INVENTORY
                        }
                    )
                }

                if (showExpiryDialog) {
                    ExpiryAlertsDialog(
                        alerts = expiryAlerts,
                        currencyCode = settings.currencyCode,
                        strings = strings,
                        isAdmin = staff.staffRole == StaffRole.ADMIN,
                        onApplyPriceMarkdown = { prodId, pct ->
                            viewModel.applyExpiryPriceMarkdown(prodId, pct)
                        },
                        onAddToCartWithDiscount = { prodId, pct ->
                            val target = products.firstOrNull { it.id == prodId }
                            if (target != null) {
                                viewModel.addProductToCart(target, forceExpiryDiscountPercent = pct)
                                showExpiryDialog = false
                                showCustomerLedger = false
                                showShiftDrawer = false
                                showAuditLog = false
                                showAskStore = false
                                showRestockList = false
                                activeTab = MainTab.REGISTER
                            }
                        },
                        onWriteOffExpired = {
                            viewModel.writeOffExpiredStock(null)
                            showExpiryDialog = false
                        },
                        onDismiss = { showExpiryDialog = false }
                    )
                }

                activeZReport?.let { summary ->
                    ZReportDialog(
                        summary = summary,
                        settings = settings,
                        strings = strings,
                        onDismiss = { activeZReport = null },
                        onStatusMessage = { viewModel.emitMessage(it) }
                    )
                }

                pendingManagerApproval?.let { pending ->
                    ManagerApprovalDialog(
                        pending = pending,
                        adminStaffList = remember(staffList) {
                            staffList.filter { it.staffRole == StaffRole.ADMIN }
                        },
                        lockoutState = loginLockoutState,
                        strings = strings,
                        onRefreshLockout = { viewModel.refreshLoginLockout() },
                        onSubmitPin = { pin, preferredAdminId, onResult ->
                            viewModel.submitManagerApprovalPin(pin, preferredAdminId, onResult)
                        },
                        onCancel = { viewModel.cancelManagerApproval() }
                    )
                }
            }
        }
    }
}

private data class NavEntry(
    val tab: MainTab,
    val label: String,
    val icon: ImageVector
)

private class SwiftPosSnackbarVisuals(
    override val message: String,
    val isWarning: Boolean,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = true,
    override val duration: SnackbarDuration = SnackbarDuration.Short
) : SnackbarVisuals

@Composable
private fun TopNoticeSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    SnackbarHost(
        hostState = hostState,
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 8.dp, start = 12.dp, end = 12.dp)
            .widthIn(max = 560.dp)
            .testTag("top_notice_snackbar_host")
    ) { data ->
        val isWarning = (data.visuals as? SwiftPosSnackbarVisuals)?.isWarning == true
        val isExpired = isWarning && data.visuals.message.contains("EXPIRED", ignoreCase = true)
        val containerColor = when {
            isExpired -> MaterialTheme.colorScheme.error
            isWarning -> MaterialTheme.colorScheme.tertiaryContainer
            else -> MaterialTheme.colorScheme.inverseSurface
        }
        val contentColor = when {
            isExpired -> MaterialTheme.colorScheme.onError
            isWarning -> MaterialTheme.colorScheme.onTertiaryContainer
            else -> MaterialTheme.colorScheme.inverseOnSurface
        }
        Snackbar(
            snackbarData = data,
            containerColor = containerColor,
            contentColor = contentColor,
            dismissActionContentColor = contentColor,
            shape = RoundedCornerShape(14.dp)
        )
    }
}

