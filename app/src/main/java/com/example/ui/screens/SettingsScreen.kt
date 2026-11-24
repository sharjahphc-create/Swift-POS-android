package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Store
import androidx.compose.material.icons.filled.Sync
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.data.local.StaffEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.StaffRole
import com.example.data.model.SyncStatusUi
import com.example.data.remote.GoogleAuthHelper
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.util.EscPosPrinter
import com.example.util.PairedBluetoothPrinter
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
    onUpdateSettings: (StoreSettingsEntity) -> Unit,
    onAddStaff: (String, StaffRole, String, String, (Result<StaffEntity>) -> Unit) -> Unit,
    onUpdateStaffPin: (String, String, String, (Result<Unit>) -> Unit) -> Unit,
    onDeleteStaff: (String, (Result<Unit>) -> Unit) -> Unit,
    onBeforeGoogleSignOut: () -> Unit,
    onForceCloudSync: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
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
    var isGoogleLoading by remember { mutableStateOf(false) }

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
        // 1. Cloud Sync & Online Owner Monitoring (Firebase Auth + Cloud Firestore)
        item {
            SettingsSectionCard(
                title = strings.cloudSyncTitle,
                icon = Icons.Default.CloudSync
            ) {
                SyncStatusPill(syncStatus = syncStatus, strings = strings, onClick = onForceCloudSync)
                Spacer(Modifier.height(4.dp))
                if (syncStatus.ownerEmail != null) {
                    Text(
                        text = "Signed in as ${syncStatus.ownerEmail}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = SuccessGreen
                    )
                    val syncTime = syncStatus.lastSyncedAtMs?.let {
                        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(it))
                    } ?: "Pending"
                    Text(
                        text = "Real-time sync active • Pending offline queue: ${syncStatus.pendingCount} • Last sync: $syncTime",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = onForceCloudSync,
                            modifier = Modifier.testTag("settings_force_sync_button")
                        ) {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sync Now")
                        }
                        OutlinedButton(
                            onClick = {
                                GoogleAuthHelper.signOut(
                                    credentialManager = credentialManager,
                                    scope = scope,
                                    onBeforeSignOut = onBeforeGoogleSignOut,
                                    onSignOutComplete = { onShowMessage("Signed out of Cloud Sync (Local offline mode active)") }
                                )
                            },
                            modifier = Modifier.testTag("settings_google_signout_button")
                        ) {
                            Icon(Icons.Default.Logout, contentDescription = null, modifier = Modifier.size(16.dp), tint = DangerRed)
                            Spacer(Modifier.width(6.dp))
                            Text("Sign Out", color = DangerRed)
                        }
                    }
                } else {
                    Text(
                        text = "Sign in with Google to automatically sync store settings, inventory, sales, refunds, and credit (Utang) updates to Cloud Firestore in real time—and monitor live from another phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            isGoogleLoading = true
                            GoogleAuthHelper.onGoogleSignInClicked(
                                context = context,
                                credentialManager = credentialManager,
                                onAuthSuccess = {
                                    isGoogleLoading = false
                                    onShowMessage("Google Cloud Sync enabled!")
                                },
                                onAuthError = { msg ->
                                    isGoogleLoading = false
                                    onShowMessage(msg)
                                },
                                scope = scope,
                                onAuthCancelled = { isGoogleLoading = false }
                            )
                        },
                        enabled = !isGoogleLoading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_google_signin_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen, contentColor = Color.White)
                    ) {
                        if (isGoogleLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                        } else {
                            Text("Sign in with Google", fontWeight = FontWeight.Bold)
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
                                        text = "${staff.role} • PIN: ${"•".repeat(staff.pin.length)}",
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
private fun SettingsSectionCard(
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
