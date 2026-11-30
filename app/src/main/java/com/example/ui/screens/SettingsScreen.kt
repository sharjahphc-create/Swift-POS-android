package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.BatchEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.LoyaltyMemberEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StaffEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.ExpiryMarkdownRule
import com.example.data.model.QrWalletConfig
import com.example.data.model.StaffRole
import com.example.data.model.SyncStatusUi
import com.example.data.remote.GoogleDriveSyncRepository
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.EscPosPrinter
import com.example.util.PairedBluetoothPrinter
import com.example.util.QrImageCodec
import java.util.UUID
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    currentStaff: StaffEntity,
    staffList: List<StaffEntity>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    syncStatus: SyncStatusUi,
    isDriveConnecting: Boolean,
    onUpdateSettings: (StoreSettingsEntity) -> Unit,
    onAddStaff: (String, StaffRole, String, String, (Result<StaffEntity>) -> Unit) -> Unit,
    onUpdateStaffPin: (String, String, String, (Result<Unit>) -> Unit) -> Unit,
    onDeleteStaff: (String, (Result<Unit>) -> Unit) -> Unit,
    onConnectGoogleDrive: () -> Unit,
    onDisconnectGoogleDrive: () -> Unit,
    onForceCloudSync: () -> Unit,
    onShowMessage: (String) -> Unit,
    sales: List<SaleEntity> = emptyList(),
    creditPayments: List<CreditPaymentEntity> = emptyList(),
    products: List<ProductEntity> = emptyList(),
    batches: List<BatchEntity> = emptyList(),
    loyaltyMembers: List<LoyaltyMemberEntity> = emptyList(),
    onAdjustLoyaltyBalance: (String, Double) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val isAdmin = currentStaff.staffRole == StaffRole.ADMIN

    var storeName by remember(settings.storeName) { mutableStateOf(settings.storeName) }
    var storeAddress by remember(settings.storeAddress) { mutableStateOf(settings.storeAddress) }
    var storePhone by remember(settings.storePhone) { mutableStateOf(settings.storePhone) }
    var trnNumber by remember(settings.trnNumber) { mutableStateOf(settings.trnNumber) }
    var vatText by remember(settings.vatPercent) { mutableStateOf(settings.vatPercent.toString()) }
    var smsTemplate by remember(settings.smsTemplate) { mutableStateOf(settings.smsTemplate) }

    var showCurrencyPicker by remember { mutableStateOf(false) }
    var showAddStaffDialog by remember { mutableStateOf(false) }
    var editingPinStaff by remember { mutableStateOf<StaffEntity?>(null) }
    var showPrinterPicker by remember { mutableStateOf(false) }
    var pairedPrinters by remember { mutableStateOf<List<PairedBluetoothPrinter>>(emptyList()) }

    val btPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        pairedPrinters = EscPosPrinter.listPairedPrinters(context)
        showPrinterPicker = true
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        // 1. Free Google Drive Sync & Owner Monitoring (No Firebase Subscription)
        item {
            SettingsSectionCard(
                title = strings.cloudSyncTitle,
                icon = Icons.Default.CloudSync
            ) {
                SyncStatusPill(syncStatus = syncStatus, strings = strings, onClick = onForceCloudSync)
                Spacer(Modifier.height(4.dp))
                if (syncStatus.ownerEmail != null) {
                    Text(
                        text = "Connected: ${syncStatus.ownerEmail}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SuccessGreen
                    )
                    val syncTime = syncStatus.lastSyncedAtMs?.let {
                        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it))
                    } ?: "Pending"
                    Text(
                        text = "Folder: Google Drive / ${GoogleDriveSyncRepository.SYNC_FOLDER_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Auto-syncs on every purchase or change • Pending queue: ${syncStatus.pendingCount} • Last sync: $syncTime",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    syncStatus.lastSyncEvent?.let { evt ->
                        Text(
                            text = "Last event: $evt",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    syncStatus.errorMessage?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.labelSmall,
                            color = DangerRed
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = onForceCloudSync,
                            modifier = Modifier.testTag("settings_force_sync_button")
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Now")
                        }
                        if (syncStatus.errorMessage != null) {
                            OutlinedButton(
                                onClick = onConnectGoogleDrive,
                                enabled = !isDriveConnecting
                            ) {
                                Text("Reconnect Drive")
                            }
                        }
                        if (isAdmin) {
                            OutlinedButton(
                                onClick = onDisconnectGoogleDrive,
                                modifier = Modifier.testTag("settings_google_signout_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(16.dp), tint = DangerRed)
                                Spacer(Modifier.width(6.dp))
                                Text("Disconnect", color = DangerRed)
                            }
                        }
                    }
                    if (!isAdmin) {
                        Text(
                            text = "Only an Admin can disconnect Google Drive sync.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Text(
                        text = "Sync free through your own Google Drive (no subscription required). Automatically saves and syncs to '${GoogleDriveSyncRepository.SYNC_FOLDER_NAME}' every time a purchase or any store change occurs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onConnectGoogleDrive,
                        enabled = !isDriveConnecting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_google_signin_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = Color.White)
                    ) {
                        if (isDriveConnecting) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        } else {
                            Text("Connect Google Drive (Free)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // 2. Language (RTL) & Appearance
        item {
            SettingsSectionCard(
                title = "${strings.languageLabel} & ${strings.themeMode}",
                icon = Icons.Default.Language
            ) {
                Text(strings.languageLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SupportedLocales.languages.forEach { lang ->
                        FilterChip(
                            selected = settings.languageCode == lang.code,
                            onClick = { onUpdateSettings(settings.copy(languageCode = lang.code)) },
                            label = { Text(lang.nativeName) }
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(strings.themeMode, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("SYSTEM" to "System", "LIGHT" to "Light", "DARK" to "Dark").forEach { (mode, lbl) ->
                        FilterChip(
                            selected = settings.darkThemeMode == mode,
                            onClick = { onUpdateSettings(settings.copy(darkThemeMode = mode)) },
                            leadingIcon = { Icon(Icons.Default.Palette, contentDescription = null, modifier = Modifier.size(14.dp)) },
                            label = { Text(lbl) }
                        )
                    }
                }
            }
        }

        // 3. Store Profile, Currency & Tax
        item {
            SettingsSectionCard(
                title = strings.storeProfile,
                icon = Icons.Default.Store
            ) {
                val activeCurrency = SupportedLocales.currencyFor(settings.currencyCode)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showCurrencyPicker = true }
                        .testTag("settings_currency_picker")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(strings.currencyLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "${activeCurrency.code} (${activeCurrency.symbol.trim()}) — ${activeCurrency.name}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text("Change", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }

                OutlinedTextField(
                    value = storeName,
                    onValueChange = { storeName = it },
                    label = { Text("Store Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = storeAddress,
                    onValueChange = { storeAddress = it },
                    label = { Text("Store Address") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = storePhone,
                        onValueChange = { storePhone = it },
                        label = { Text("Store Phone") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = vatText,
                        onValueChange = { vatText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("VAT %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(0.55f)
                    )
                }
                OutlinedTextField(
                    value = trnNumber,
                    onValueChange = { trnNumber = it },
                    label = { Text("TRN / Tax ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = smsTemplate,
                    onValueChange = { smsTemplate = it },
                    label = { Text("Credit SMS Template ({store}, {receipt}, {items}, {amount})") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = {
                        onUpdateSettings(
                            settings.copy(
                                storeName = storeName.trim().ifBlank { "SwiftPOS Store" },
                                storeAddress = storeAddress.trim(),
                                storePhone = storePhone.trim(),
                                trnNumber = trnNumber.trim(),
                                vatPercent = (vatText.toDoubleOrNull() ?: 5.0).coerceIn(0.0, 100.0),
                                smsTemplate = smsTemplate.trim().ifBlank { StoreSettingsEntity().smsTemplate }
                            )
                        )
                        onShowMessage("Store profile & tax settings saved")
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Store Profile")
                }
            }
        }

        // 4. Users & PIN Access (Admin-only management)
        item {
            SettingsSectionCard(
                title = strings.usersPinAccess,
                icon = Icons.Default.Key
            ) {
                if (!isAdmin) {
                    Text(
                        "Sign in with an Admin PIN to add/remove staff or update user PINs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Staff Accounts (${staffList.size})", style = MaterialTheme.typography.labelMedium)
                        OutlinedButton(
                            onClick = { showAddStaffDialog = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("add_staff_button")
                        ) {
                            Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Staff", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    staffList.forEach { staff ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(staff.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "${staff.role} • PIN: ••••",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(
                                        onClick = { editingPinStaff = staff },
                                        modifier = Modifier.testTag("change_pin_${staff.id}")
                                    ) {
                                        Text("Change PIN", style = MaterialTheme.typography.labelSmall)
                                    }
                                    IconButton(
                                        onClick = {
                                            onDeleteStaff(staff.id) { res ->
                                                res.onSuccess { onShowMessage("Removed ${staff.name}") }
                                                    .onFailure { onShowMessage(it.message ?: "Cannot delete staff") }
                                            }
                                        }
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete staff", tint = DangerRed, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Thermal ESC/POS Printer Settings (58mm / 80mm + Paired Bluetooth Device)
        item {
            SettingsSectionCard(
                title = strings.printerSettings,
                icon = Icons.Default.Bluetooth
            ) {
                Text("Receipt Paper Width", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.paperWidthMm == 58,
                        onClick = { onUpdateSettings(settings.copy(paperWidthMm = 58)) },
                        label = { Text("58mm (32 cols)") }
                    )
                    FilterChip(
                        selected = settings.paperWidthMm == 80,
                        onClick = { onUpdateSettings(settings.copy(paperWidthMm = 80)) },
                        label = { Text("80mm (48 cols)") }
                    )
                }

                Text(
                    text = "Paired Printer: ${settings.bluetoothPrinterName ?: "None selected"} ${settings.bluetoothPrinterAddress?.let { "($it)" }.orEmpty()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedButton(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !EscPosPrinter.hasBluetoothConnectPermission(context)) {
                            btPermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.BLUETOOTH_CONNECT,
                                    Manifest.permission.BLUETOOTH_SCAN
                                )
                            )
                        } else {
                            pairedPrinters = EscPosPrinter.listPairedPrinters(context)
                            showPrinterPicker = true
                        }
                    }
                ) {
                    Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Select Paired Bluetooth Printer")
                }
            }
        }

        // 6. Expiry Auto-Markdown Rules (Configurable tiers synced via Google Drive)
        item {
            ExpiryMarkdownSettingsCard(
                settings = settings,
                strings = strings,
                isAdmin = isAdmin,
                onUpdateSettings = onUpdateSettings,
                onShowMessage = onShowMessage
            )
        }

        // 7. QR E-Wallet Payments (GCash, Maya, UPI, etc. — stored locally & synced via Drive)
        item {
            QrWalletsSettingsCard(
                settings = settings,
                strings = strings,
                isAdmin = isAdmin,
                onUpdateSettings = onUpdateSettings,
                onShowMessage = onShowMessage
            )
        }

        // 8. Daily Owner Digest (Local scheduled summary notification — zero server / zero SMS cost)
        item {
            DailyDigestSettingsCard(
                settings = settings,
                strings = strings,
                isAdmin = isAdmin,
                sales = sales,
                creditPayments = creditPayments,
                products = products,
                batches = batches,
                onUpdateSettings = onUpdateSettings,
                onShowMessage = onShowMessage
            )
        }

        // 9. Customer Loyalty (Points or Stamp Card keyed by phone number)
        item {
            LoyaltySettingsCard(
                settings = settings,
                strings = strings,
                isAdmin = isAdmin,
                loyaltyMembers = loyaltyMembers,
                onUpdateSettings = onUpdateSettings,
                onShowMessage = onShowMessage,
                onAdjustLoyaltyBalance = onAdjustLoyaltyBalance
            )
        }

        // 10. Stock & Checkout Controls (Admin toggle for allowing out-of-stock sales)
        item {
            StockControlSettingsCard(
                settings = settings,
                strings = strings,
                isAdmin = isAdmin,
                onUpdateSettings = onUpdateSettings
            )
        }

        // 11. Manager Approval Rules (Admin PIN gates for sensitive cashier actions)
        item {
            ManagerApprovalSettingsCard(
                settings = settings,
                strings = strings,
                isAdmin = isAdmin,
                onUpdateSettings = onUpdateSettings,
                onShowMessage = onShowMessage
            )
        }
    }

    // Currency Picker Dialog
    if (showCurrencyPicker) {
        var cSearch by remember { mutableStateOf("") }
        val filteredCurrencies = SupportedLocales.currencies.filter {
            cSearch.isBlank() ||
                it.code.contains(cSearch, ignoreCase = true) ||
                it.name.contains(cSearch, ignoreCase = true) ||
                it.country.contains(cSearch, ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { showCurrencyPicker = false },
            title = { Text("Select Country Currency") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cSearch,
                        onValueChange = { cSearch = it },
                        placeholder = { Text("Search AED, PHP, USD, India...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filteredCurrencies, key = { it.code }) { c ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (c.code == settings.currencyCode) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onUpdateSettings(settings.copy(currencyCode = c.code))
                                        showCurrencyPicker = false
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${c.code} — ${c.name}", style = MaterialTheme.typography.titleSmall)
                                        Text(c.country, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(c.symbol.trim(), fontFamily = JetBrainsMonoFontFamily, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCurrencyPicker = false }) { Text("Close") } }
        )
    }

    // Add Staff Dialog
    if (showAddStaffDialog) {
        var sName by remember { mutableStateOf("") }
        var sRole by remember { mutableStateOf(StaffRole.CASHIER) }
        var sPin by remember { mutableStateOf("") }
        var sConfirm by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showAddStaffDialog = false },
            title = { Text("Add Staff Member") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = sName, onValueChange = { sName = it; err = null }, label = { Text("Display Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = sRole == StaffRole.CASHIER, onClick = { sRole = StaffRole.CASHIER }, label = { Text("Cashier") })
                        FilterChip(selected = sRole == StaffRole.ADMIN, onClick = { sRole = StaffRole.ADMIN }, label = { Text("Admin") })
                    }
                    OutlinedTextField(
                        value = sPin,
                        onValueChange = { sPin = it.filter(Char::isDigit).take(6); err = null },
                        label = { Text("PIN (4-6 digits)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = sConfirm,
                        onValueChange = { sConfirm = it.filter(Char::isDigit).take(6); err = null },
                        label = { Text("Confirm PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (err != null) Text(err!!, color = DangerRed, style = MaterialTheme.typography.labelMedium)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onAddStaff(sName, sRole, sPin, sConfirm) { res ->
                        res.onSuccess {
                            showAddStaffDialog = false
                            onShowMessage("Added ${it.name} (${it.role})")
                        }.onFailure { err = it.message }
                    }
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAddStaffDialog = false }) { Text("Cancel") } }
        )
    }

    // Change PIN Dialog (works for Admin & Cashier with confirm + duplicate check)
    editingPinStaff?.let { staff ->
        var newPin by remember { mutableStateOf("") }
        var confirmPin by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { editingPinStaff = null },
            title = { Text("Change PIN: ${staff.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { newPin = it.filter(Char::isDigit).take(6); err = null },
                        label = { Text("New PIN (4-6 digits)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { confirmPin = it.filter(Char::isDigit).take(6); err = null },
                        label = { Text("Confirm New PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (err != null) Text(err!!, color = DangerRed, style = MaterialTheme.typography.labelMedium)
                }
            },
            confirmButton = {
                Button(onClick = {
                    onUpdateStaffPin(staff.id, newPin, confirmPin) { res ->
                        res.onSuccess {
                            editingPinStaff = null
                            onShowMessage("PIN updated for ${staff.name}")
                        }.onFailure { err = it.message }
                    }
                }) { Text("Update PIN") }
            },
            dismissButton = { TextButton(onClick = { editingPinStaff = null }) { Text("Cancel") } }
        )
    }

    // Paired Bluetooth Printer Picker
    if (showPrinterPicker) {
        AlertDialog(
            onDismissRequest = { showPrinterPicker = false },
            title = { Text("Paired Bluetooth Printers") },
            text = {
                if (pairedPrinters.isEmpty()) {
                    Text(
                        "No paired Bluetooth devices found. Pair your 58mm/80mm thermal printer in Android Bluetooth settings first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(pairedPrinters, key = { it.address }) { dev ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onUpdateSettings(
                                            settings.copy(
                                                bluetoothPrinterName = dev.name,
                                                bluetoothPrinterAddress = dev.address
                                            )
                                        )
                                        showPrinterPicker = false
                                        onShowMessage("Selected printer: ${dev.name}")
                                    }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(dev.name, style = MaterialTheme.typography.titleSmall)
                                    Text(dev.address, style = MaterialTheme.typography.bodySmall, fontFamily = JetBrainsMonoFontFamily)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPrinterPicker = false }) { Text("Close") } }
        )
    }
}

@Composable
internal fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            HorizontalDivider()
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExpiryMarkdownSettingsCard(
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean,
    onUpdateSettings: (StoreSettingsEntity) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val parsedRules = remember(settings.expiryMarkdownRulesJson) {
        ExpiryMarkdownRule.parseRulesJson(settings.expiryMarkdownRulesJson)
    }
    var editableRows by remember(settings.expiryMarkdownRulesJson) {
        mutableStateOf(
            parsedRules.map {
                it.daysThreshold.toString() to com.example.util.SmsHelper.formatQuantity(it.discountPercent)
            }
        )
    }

    SettingsSectionCard(
        title = strings.expiryAutoMarkdown,
        icon = Icons.Default.LocalOffer
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.enableExpiryMarkdown,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = settings.expiryMarkdownEnabled,
                enabled = isAdmin,
                onCheckedChange = { enabled ->
                    onUpdateSettings(settings.copy(expiryMarkdownEnabled = enabled))
                },
                modifier = Modifier.testTag("settings_expiry_markdown_toggle")
            )
        }

        if (settings.expiryMarkdownEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.autoCartDiscountLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = settings.expiryAutoCartDiscount,
                    enabled = isAdmin,
                    onCheckedChange = { autoCart ->
                        onUpdateSettings(settings.copy(expiryAutoCartDiscount = autoCart))
                    },
                    modifier = Modifier.testTag("settings_expiry_auto_cart_toggle")
                )
            }

            HorizontalDivider()
            Text(
                text = strings.markdownRulesLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )

            if (!isAdmin) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    parsedRules.forEach { rule ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Text(
                                text = "${rule.daysThreshold}d -> -${com.example.util.SmsHelper.formatQuantity(rule.discountPercent)}%",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = JetBrainsMonoFontFamily,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            } else {
                editableRows.forEachIndexed { index, (daysStr, pctStr) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = daysStr,
                            onValueChange = { raw ->
                                val clean = raw.filter { it.isDigit() }.take(3)
                                editableRows = editableRows.toMutableList().also {
                                    it[index] = clean to pctStr
                                }
                            },
                            label = { Text(strings.daysBeforeExpiry, maxLines = 1) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("expiry_rule_days_$index")
                        )
                        OutlinedTextField(
                            value = pctStr,
                            onValueChange = { raw ->
                                val clean = raw.filter { it.isDigit() || it == '.' }.take(5)
                                editableRows = editableRows.toMutableList().also {
                                    it[index] = daysStr to clean
                                }
                            },
                            label = { Text(strings.discountPercentLabel, maxLines = 1) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("expiry_rule_pct_$index")
                        )
                        if (editableRows.size > 1) {
                            IconButton(
                                onClick = {
                                    editableRows = editableRows.toMutableList().also { it.removeAt(index) }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = "Remove rule",
                                    tint = DangerRed
                                )
                            }
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (editableRows.size < 6) {
                        OutlinedButton(
                            onClick = {
                                editableRows = editableRows + ("3" to "50")
                            },
                            modifier = Modifier.testTag("expiry_rule_add_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(strings.addRule)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            editableRows = ExpiryMarkdownRule.defaultRules.map {
                                it.daysThreshold.toString() to com.example.util.SmsHelper.formatQuantity(it.discountPercent)
                            }
                            onUpdateSettings(
                                settings.copy(expiryMarkdownRulesJson = ExpiryMarkdownRule.DEFAULT_RULES_JSON)
                            )
                            onShowMessage("Reset expiry markdown rules to defaults (30d:10%, 14d:25%, 7d:40%)")
                        },
                        modifier = Modifier.testTag("expiry_rule_reset_button")
                    ) {
                        Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.resetDefaults)
                    }
                    Button(
                        onClick = {
                            val newRules = editableRows.mapNotNull { (dStr, pStr) ->
                                val d = dStr.toIntOrNull()
                                val p = pStr.toDoubleOrNull()
                                if (d != null && d in 1..365 && p != null && p in 1.0..95.0) {
                                    ExpiryMarkdownRule(daysThreshold = d, discountPercent = p)
                                } else {
                                    null
                                }
                            }
                            if (newRules.isEmpty()) {
                                onShowMessage("Enter valid days (1-365) and discount % (1-95)")
                            } else {
                                val json = ExpiryMarkdownRule.toJsonString(newRules)
                                onUpdateSettings(settings.copy(expiryMarkdownRulesJson = json))
                                onShowMessage("Expiry markdown rules saved")
                            }
                        },
                        modifier = Modifier.testTag("expiry_rule_save_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.saveRules)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QrWalletsSettingsCard(
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean,
    onUpdateSettings: (StoreSettingsEntity) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val wallets = remember(settings.qrWalletsJson) {
        QrWalletConfig.parseListJson(settings.qrWalletsJson)
    }
    var showAddDialog by remember { mutableStateOf(false) }

    SettingsSectionCard(
        title = strings.qrWalletsSettings,
        icon = Icons.Default.QrCode2
    ) {
        Text(
            text = "Upload your store's e-wallet QR images (GCash, Maya, UPI, PayNow, etc.). Stored locally and synced across devices via Google Drive.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (wallets.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = strings.noQrWalletsConfigured,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                wallets.forEach { wallet ->
                    val bitmap = remember(wallet.imageBase64) {
                        QrImageCodec.decodeBase64ToBitmap(wallet.imageBase64)?.asImageBitmap()
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_qr_wallet_item_${wallet.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White)
                                    .border(1.dp, Color(0xFFCBD5E1), RoundedCornerShape(8.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (bitmap != null) {
                                    Image(
                                        bitmap = bitmap,
                                        contentDescription = "${wallet.name} QR code",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(3.dp)
                                    )
                                } else {
                                    Icon(
                                        Icons.Default.QrCode2,
                                        contentDescription = null,
                                        tint = Color(0xFF0F172A)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = wallet.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (wallet.accountNote.isNotBlank()) {
                                    Text(
                                        text = wallet.accountNote,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (isAdmin) {
                                IconButton(
                                    onClick = {
                                        val updated = wallets.filterNot { it.id == wallet.id }
                                        onUpdateSettings(
                                            settings.copy(qrWalletsJson = QrWalletConfig.toJsonString(updated))
                                        )
                                        onShowMessage("Removed ${wallet.name} QR")
                                    },
                                    modifier = Modifier.testTag("delete_qr_wallet_${wallet.id}")
                                ) {
                                    Icon(
                                        Icons.Default.DeleteOutline,
                                        contentDescription = "Delete ${wallet.name} QR",
                                        tint = DangerRed
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (isAdmin) {
            Button(
                onClick = { showAddDialog = true },
                enabled = wallets.size < QrWalletConfig.MAX_WALLETS,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("settings_add_qr_wallet_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("${strings.addQrWallet} (${wallets.size}/${QrWalletConfig.MAX_WALLETS})", fontWeight = FontWeight.Bold)
            }
        } else {
            Text(
                text = "Sign in with an Admin PIN to add or remove QR e-wallet images.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showAddDialog) {
        var walletName by remember { mutableStateOf("") }
        var accountNote by remember { mutableStateOf("") }
        var encodedBase64 by remember { mutableStateOf<String?>(null) }
        var errorMsg by remember { mutableStateOf<String?>(null) }

        val previewImage = remember(encodedBase64) {
            encodedBase64?.let { QrImageCodec.decodeBase64ToBitmap(it)?.asImageBitmap() }
        }

        // Zero-permission Android Photo Picker (Google Play compliant)
        val photoPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            if (uri != null) {
                val b64 = QrImageCodec.compressUriToBase64(context, uri)
                if (b64 != null) {
                    encodedBase64 = b64
                    errorMsg = null
                } else {
                    errorMsg = "Could not read that image. Please choose a valid PNG or JPG QR screenshot."
                }
            }
        }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(strings.addQrWallet, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        QrWalletConfig.presetWalletNames.forEach { preset ->
                            FilterChip(
                                selected = walletName.equals(preset, ignoreCase = true),
                                onClick = {
                                    walletName = preset
                                    errorMsg = null
                                },
                                label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = walletName,
                        onValueChange = {
                            walletName = it.take(40)
                            errorMsg = null
                        },
                        label = { Text(strings.walletNameHint) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("qr_wallet_name_input")
                    )

                    OutlinedTextField(
                        value = accountNote,
                        onValueChange = { accountNote = it.take(80) },
                        label = { Text(strings.accountNoteOptional) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("qr_wallet_note_input")
                    )

                    OutlinedButton(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("qr_wallet_pick_image_button")
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (previewImage == null) strings.pickQrImage else "Change QR Image")
                    }

                    if (previewImage != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                                .border(1.dp, Color(0xFFCBD5E1), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = previewImage,
                                contentDescription = "Selected QR preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp)
                            )
                        }
                    }

                    if (errorMsg != null) {
                        Text(errorMsg!!, color = DangerRed, style = MaterialTheme.typography.labelMedium)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = walletName.trim()
                        val b64 = encodedBase64
                        if (cleanName.isBlank()) {
                            errorMsg = "Enter a wallet name (e.g. GCash, Maya, UPI)"
                            return@Button
                        }
                        if (b64.isNullOrBlank()) {
                            errorMsg = "Please select your QR code image"
                            return@Button
                        }
                        val newWallet = QrWalletConfig(
                            id = "qr_${UUID.randomUUID().toString().replace("-", "").take(10)}",
                            name = cleanName,
                            accountNote = accountNote.trim(),
                            imageBase64 = b64,
                            updatedAtMs = System.currentTimeMillis()
                        )
                        val updated = (wallets + newWallet).take(QrWalletConfig.MAX_WALLETS)
                        onUpdateSettings(settings.copy(qrWalletsJson = QrWalletConfig.toJsonString(updated)))
                        showAddDialog = false
                        onShowMessage("Saved ${newWallet.name} QR e-wallet")
                    },
                    modifier = Modifier.testTag("qr_wallet_save_button")
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ManagerApprovalSettingsCard(
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean,
    onUpdateSettings: (StoreSettingsEntity) -> Unit,
    onShowMessage: (String) -> Unit
) {
    var thresholdText by remember(settings.approvalDiscountThresholdPercent) {
        val raw = settings.approvalDiscountThresholdPercent
        val formatted = if (raw == raw.toLong().toDouble()) {
            raw.toLong().toString()
        } else {
            String.format(Locale.US, "%.1f", raw)
        }
        mutableStateOf(formatted)
    }
    var cashOutLimitText by remember(settings.approvalCashOutLimit) {
        val raw = settings.approvalCashOutLimit
        val formatted = if (raw == raw.toLong().toDouble()) {
            raw.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", raw)
        }
        mutableStateOf(formatted)
    }

    SettingsSectionCard(
        title = strings.managerApprovalTitle,
        icon = Icons.Default.AdminPanelSettings
    ) {
        Text(
            text = strings.managerApprovalSubtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (!isAdmin) {
            val activeRules = buildList {
                if (settings.requireApprovalRefund) add(strings.requireApprovalRefund)
                if (settings.requireApprovalVoid) add(strings.requireApprovalVoid)
                if (settings.requireApprovalDiscount) {
                    add("${strings.requireApprovalDiscount} (> ${String.format(Locale.US, "%.0f", settings.approvalDiscountThresholdPercent)}%)")
                }
                if (settings.requireApprovalPriceOverride) add(strings.requireApprovalPriceOverride)
                if (settings.requireApprovalProductDelete) add(strings.requireApprovalProductDelete)
                if (settings.requireApprovalCashOut) {
                    add("${strings.requireApprovalCashOut} (> ${SupportedLocales.formatMoney(settings.approvalCashOutLimit, settings.currencyCode)})")
                }
                if (settings.requireApprovalStockAdjust) add(strings.requireApprovalStockAdjust)
            }
            Text(
                text = if (activeRules.isEmpty()) "No manager approval rules active." else activeRules.joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            ManagerApprovalSwitchRow(
                label = strings.requireApprovalRefund,
                checked = settings.requireApprovalRefund,
                testTag = "switch_approval_refund",
                onCheckedChange = { checked ->
                    onUpdateSettings(settings.copy(requireApprovalRefund = checked))
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            ManagerApprovalSwitchRow(
                label = strings.requireApprovalVoid,
                checked = settings.requireApprovalVoid,
                testTag = "switch_approval_void",
                onCheckedChange = { checked ->
                    onUpdateSettings(settings.copy(requireApprovalVoid = checked))
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            ManagerApprovalSwitchRow(
                label = strings.requireApprovalDiscount,
                checked = settings.requireApprovalDiscount,
                testTag = "switch_approval_discount",
                onCheckedChange = { checked ->
                    onUpdateSettings(settings.copy(requireApprovalDiscount = checked))
                }
            )

            if (settings.requireApprovalDiscount) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = thresholdText,
                        onValueChange = { input ->
                            val filtered = input.filter { it.isDigit() || it == '.' }
                            thresholdText = filtered
                        },
                        label = { Text(strings.approvalDiscountThresholdLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_approval_discount_threshold")
                    )
                    Button(
                        onClick = {
                            val parsed = thresholdText.toDoubleOrNull()?.coerceIn(0.0, 100.0)
                            if (parsed == null) {
                                onShowMessage("Enter a valid discount percentage (0-100)")
                            } else {
                                onUpdateSettings(settings.copy(approvalDiscountThresholdPercent = parsed))
                                onShowMessage("Discount approval threshold saved (${String.format(Locale.US, "%.1f", parsed)}%)")
                            }
                        },
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("save_approval_discount_threshold_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save")
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            ManagerApprovalSwitchRow(
                label = strings.requireApprovalPriceOverride,
                checked = settings.requireApprovalPriceOverride,
                testTag = "switch_approval_price_override",
                onCheckedChange = { checked ->
                    onUpdateSettings(settings.copy(requireApprovalPriceOverride = checked))
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            ManagerApprovalSwitchRow(
                label = strings.requireApprovalProductDelete,
                checked = settings.requireApprovalProductDelete,
                testTag = "switch_approval_product_delete",
                onCheckedChange = { checked ->
                    onUpdateSettings(settings.copy(requireApprovalProductDelete = checked))
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            ManagerApprovalSwitchRow(
                label = strings.requireApprovalCashOut,
                checked = settings.requireApprovalCashOut,
                testTag = "switch_approval_cash_out",
                onCheckedChange = { checked ->
                    onUpdateSettings(settings.copy(requireApprovalCashOut = checked))
                }
            )

            if (settings.requireApprovalCashOut) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = cashOutLimitText,
                        onValueChange = { input ->
                            cashOutLimitText = input.filter { it.isDigit() || it == '.' }
                        },
                        label = { Text("${strings.approvalCashOutLimitLabel} (${settings.currencyCode})") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("input_approval_cash_out_limit")
                    )
                    Button(
                        onClick = {
                            val parsed = cashOutLimitText.toDoubleOrNull()?.coerceAtLeast(0.0)
                            if (parsed == null) {
                                onShowMessage("Enter a valid Cash Out limit amount")
                            } else {
                                onUpdateSettings(settings.copy(approvalCashOutLimit = parsed))
                                onShowMessage("Cash Out approval limit saved (${SupportedLocales.formatMoney(parsed, settings.currencyCode)})")
                            }
                        },
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("save_approval_cash_out_limit_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Save")
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            ManagerApprovalSwitchRow(
                label = strings.requireApprovalStockAdjust,
                checked = settings.requireApprovalStockAdjust,
                testTag = "switch_approval_stock_adjust",
                onCheckedChange = { checked ->
                    onUpdateSettings(settings.copy(requireApprovalStockAdjust = checked))
                }
            )
        }
    }
}

@Composable
private fun StockControlSettingsCard(
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean,
    onUpdateSettings: (StoreSettingsEntity) -> Unit
) {
    SettingsSectionCard(
        title = strings.stockControlSectionTitle,
        icon = Icons.Default.Inventory2
    ) {
        if (!isAdmin) {
            Text(
                text = if (settings.allowSellOutOfStock) {
                    strings.allowSellOutOfStockStatusOn
                } else {
                    strings.allowSellOutOfStockStatusOff
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (settings.allowSellOutOfStock) WarningAmber else MaterialTheme.colorScheme.primary
            )
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = strings.allowSellOutOfStockTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = strings.allowSellOutOfStockHelper,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.allowSellOutOfStock,
                    onCheckedChange = { checked ->
                        onUpdateSettings(settings.copy(allowSellOutOfStock = checked))
                    },
                    modifier = Modifier.testTag("switch_allow_sell_out_of_stock")
                )
            }
        }
    }
}

@Composable
private fun ManagerApprovalSwitchRow(
    label: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}



