package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.BatchEntity
import com.example.data.local.ProductEntity
import com.example.data.local.PurchaseEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SupplierEntity
import com.example.data.local.SupplierPaymentEntity
import com.example.data.model.PosCalculations
import com.example.data.model.StaffRole
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.BatchManager
import com.example.util.PurchaseEngine
import com.example.util.PurchaseLineItem
import com.example.util.SupplierLedgerEntry
import com.example.util.SupplierLedgerEntryType
import com.example.util.SupplierPayableSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private fun formatStockQty(qty: Double): String =
    if (qty % 1.0 == 0.0) qty.toLong().toString() else String.format(Locale.US, "%.2f", qty)

private data class DraftPurchaseLine(
    val lineKey: String = UUID.randomUUID().toString(),
    val product: ProductEntity,
    val qtyText: String = "1",
    val unitCostText: String = "",
    val expiryDateEpochMs: Long? = null,
    val expiryWarningConfirmed: Boolean = false
) {
    val parsedQty: Double
        get() = qtyText.trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0

    val parsedUnitCost: Double
        get() = unitCostText.trim().toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0

    val lineTotal: Double
        get() = PosCalculations.round2(parsedQty * parsedUnitCost)

    fun toPurchaseLineItem(): PurchaseLineItem = PurchaseLineItem(
        productId = product.id,
        productName = product.name,
        unit = product.unit,
        quantity = parsedQty,
        unitCost = parsedUnitCost,
        expiryDateEpochMs = if (product.isPerishable) expiryDateEpochMs else null
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReceiveStockScreen(
    staffRole: StaffRole,
    products: List<ProductEntity>,
    suppliers: List<SupplierEntity>,
    purchases: List<PurchaseEntity>,
    supplierPayments: List<SupplierPaymentEntity>,
    supplierPayableSummaries: List<SupplierPayableSummary>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    batches: List<BatchEntity> = emptyList(),
    lastAddedQtyByProduct: Map<String, Double> = emptyMap(),
    onBack: () -> Unit,
    onSaveSupplier: (SupplierEntity, ((Result<SupplierEntity>) -> Unit)?) -> Unit,
    onRecordPurchase: (
        supplierId: String,
        invoiceNumber: String,
        items: List<PurchaseLineItem>,
        paidAmount: Double,
        dateEpochMs: Long,
        notes: String,
        onResult: ((Result<PurchaseEntity>) -> Unit)?
    ) -> Unit,
    onRecordSupplierPayment: (
        supplierId: String,
        amount: Double,
        paymentMethod: String,
        purchaseId: String?,
        notes: String,
        onResult: ((Result<SupplierPaymentEntity>) -> Unit)?
    ) -> Unit,
    onStatusMessage: (String, Boolean) -> Unit
) {
    BackHandler { onBack() }

    if (staffRole != StaffRole.ADMIN) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = WarningAmber,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = strings.receiveStockTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = strings.adminOnlyFeature,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onBack,
                        modifier = Modifier.testTag("receive_stock_locked_back_button")
                    ) {
                        Text("Back")
                    }
                }
            }
        }
        return
    }

    val currency = settings.currencyCode
    val dateFormat = remember { SimpleDateFormat("MMM dd, yyyy", Locale.US) }

    // 0 = Receive Stock, 1 = Suppliers & Payables
    var activeTab by remember { mutableIntStateOf(0) }

    // Receive Stock draft state
    var selectedSupplierId by remember { mutableStateOf(suppliers.firstOrNull()?.id.orEmpty()) }
    var supplierDropdownExpanded by remember { mutableStateOf(false) }
    var invoiceNumber by remember { mutableStateOf("") }
    var purchaseDateMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showPurchaseDatePicker by remember { mutableStateOf(false) }
    var purchaseNotes by remember { mutableStateOf("") }
    var productSearchQuery by remember { mutableStateOf("") }
    var showScannerDialog by remember { mutableStateOf(false) }
    var draftLines by remember { mutableStateOf<List<DraftPurchaseLine>>(emptyList()) }
    var paidAmountText by remember { mutableStateOf("0") }
    var isSavingPurchase by remember { mutableStateOf(false) }

    // Suppliers & Payables dialogs/state
    var showSupplierEditor by remember { mutableStateOf(false) }
    var editingSupplier by remember { mutableStateOf<SupplierEntity?>(null) }
    var payingSupplierSummary by remember { mutableStateOf<SupplierPayableSummary?>(null) }
    var expandedSupplierIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var supplierSearchQuery by remember { mutableStateOf("") }

    // Keep selectedSupplierId valid when suppliers list updates
    LaunchedEffect(suppliers) {
        if (selectedSupplierId.isBlank() || suppliers.none { it.id == selectedSupplierId }) {
            selectedSupplierId = suppliers.firstOrNull()?.id.orEmpty()
        }
    }

    val selectedSupplier = remember(suppliers, selectedSupplierId) {
        suppliers.firstOrNull { it.id == selectedSupplierId }
    }

    val draftTotal = remember(draftLines) {
        PosCalculations.round2(draftLines.sumOf { it.lineTotal })
    }
    val parsedPaidAmount = remember(paidAmountText, draftTotal) {
        (paidAmountText.trim().toDoubleOrNull() ?: 0.0).coerceIn(0.0, draftTotal.coerceAtLeast(0.0))
    }
    val draftBalanceOwed = remember(draftTotal, parsedPaidAmount) {
        PosCalculations.round2((draftTotal - parsedPaidAmount).coerceAtLeast(0.0))
    }

    val totalOwedAllSuppliers = remember(supplierPayableSummaries) {
        PosCalculations.round2(supplierPayableSummaries.sumOf { it.balanceOwed })
    }
    val suppliersWithDebtCount = remember(supplierPayableSummaries) {
        supplierPayableSummaries.count { it.balanceOwed > 0.005 }
    }

    val batchesByProduct = remember(batches) { batches.groupBy { it.productId } }

    fun addProductToDraft(product: ProductEntity) {
        val existingIdx = draftLines.indexOfFirst { it.product.id == product.id }
        if (existingIdx >= 0) {
            val current = draftLines[existingIdx]
            val nextQty = current.parsedQty + 1.0
            val formattedQty = if (nextQty % 1.0 == 0.0) nextQty.toInt().toString() else String.format(Locale.US, "%.2f", nextQty)
            draftLines = draftLines.toMutableList().apply {
                this[existingIdx] = current.copy(qtyText = formattedQty)
            }
        } else {
            val defaultCost = if (product.cost > 0.0) product.cost else product.price
            val formattedCost = String.format(Locale.US, "%.2f", defaultCost)
            val suggestedQty = lastAddedQtyByProduct[product.id] ?: 1.0
            val formattedSuggestedQty = formatStockQty(suggestedQty)
            draftLines = draftLines + DraftPurchaseLine(
                product = product,
                qtyText = formattedSuggestedQty,
                unitCostText = formattedCost,
                expiryDateEpochMs = null,
                expiryWarningConfirmed = false
            )
        }
    }

    val matchingProducts = remember(products, productSearchQuery) {
        val q = productSearchQuery.trim().lowercase(Locale.US)
        if (q.isEmpty()) {
            products.take(6)
        } else {
            products.filter { p ->
                p.name.lowercase(Locale.US).contains(q) ||
                    p.sku.lowercase(Locale.US).contains(q) ||
                    p.barcode.lowercase(Locale.US).contains(q) ||
                    p.category.lowercase(Locale.US).contains(q)
            }.take(12)
        }
    }

    val filteredPayableSummaries = remember(supplierPayableSummaries, supplierSearchQuery) {
        val q = supplierSearchQuery.trim().lowercase(Locale.US)
        if (q.isEmpty()) {
            supplierPayableSummaries
        } else {
            supplierPayableSummaries.filter { s ->
                s.supplier.name.lowercase(Locale.US).contains(q) ||
                    s.supplier.phone.lowercase(Locale.US).contains(q) ||
                    s.supplier.email.lowercase(Locale.US).contains(q)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("receive_stock_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back"
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = strings.suppliersPayablesTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = strings.receiveStockTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = {
                    editingSupplier = null
                    showSupplierEditor = true
                },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.testTag("receive_stock_add_supplier_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.addSupplier, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        // Two-Tab Switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (activeTab == 0) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = if (activeTab == 0) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable { activeTab = 0 }
                    .testTag("receive_tab_receive")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.LocalShipping,
                        contentDescription = null,
                        tint = if (activeTab == 0) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = strings.receiveTabLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (activeTab == 0) FontWeight.Bold else FontWeight.Medium,
                        color = if (activeTab == 0) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (activeTab == 1) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = if (activeTab == 1) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable { activeTab = 1 }
                    .testTag("receive_tab_suppliers")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Storefront,
                        contentDescription = null,
                        tint = if (activeTab == 1) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    val badgeSuffix = if (suppliersWithDebtCount > 0) " ($suppliersWithDebtCount)" else ""
                    Text(
                        text = "${strings.suppliersTabLabel}$badgeSuffix",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (activeTab == 1) FontWeight.Bold else FontWeight.Medium,
                        color = if (activeTab == 1) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (activeTab == 0) {
            // ================= TAB 1: RECEIVE STOCK =================
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                // 1. Supplier & Invoice Details Card
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = strings.selectSupplierLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                TextButton(
                                    onClick = {
                                        editingSupplier = null
                                        showSupplierEditor = true
                                    }
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(strings.addSupplier)
                                }
                            }

                            if (suppliers.isEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = WarningAmber.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, WarningAmber.copy(alpha = 0.4f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = strings.noSuppliersMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            } else {
                                Box(modifier = Modifier.fillMaxWidth()) {
                                    OutlinedButton(
                                        onClick = { supplierDropdownExpanded = true },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("purchase_supplier_selector")
                                    ) {
                                        Icon(Icons.Default.Storefront, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = selectedSupplier?.name ?: strings.selectSupplierLabel,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                                    }
                                    DropdownMenu(
                                        expanded = supplierDropdownExpanded,
                                        onDismissRequest = { supplierDropdownExpanded = false }
                                    ) {
                                        suppliers.forEach { sup ->
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(sup.name, fontWeight = FontWeight.SemiBold)
                                                        if (sup.phone.isNotBlank()) {
                                                            Text(
                                                                sup.phone,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                    }
                                                },
                                                onClick = {
                                                    selectedSupplierId = sup.id
                                                    supplierDropdownExpanded = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = invoiceNumber,
                                    onValueChange = { invoiceNumber = it },
                                    label = { Text(strings.invoiceNumberLabel) },
                                    placeholder = { Text("INV-1001") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("purchase_invoice_input")
                                )
                                OutlinedButton(
                                    onClick = { showPurchaseDatePicker = true },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp),
                                    modifier = Modifier
                                        .heightIn(min = 56.dp)
                                        .testTag("purchase_date_button")
                                ) {
                                    Icon(Icons.Default.CalendarMonth, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = dateFormat.format(Date(purchaseDateMs)),
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = purchaseNotes,
                                onValueChange = { purchaseNotes = it },
                                label = { Text("Notes (optional)") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                // 2. Scan or Search Product Card
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = productSearchQuery,
                                    onValueChange = { productSearchQuery = it },
                                    placeholder = {
                                        Text(
                                            strings.scanOrSearchProductHint,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                    trailingIcon = {
                                        if (productSearchQuery.isNotBlank()) {
                                            IconButton(onClick = { productSearchQuery = "" }) {
                                                Icon(Icons.Default.Close, contentDescription = "Clear")
                                            }
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("receive_product_search_input")
                                )
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clickable { showScannerDialog = true }
                                        .testTag("receive_scan_barcode_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.QrCodeScanner,
                                            contentDescription = strings.scanBarcode,
                                            tint = MaterialTheme.colorScheme.onSecondaryContainer
                                        )
                                    }
                                }
                            }

                            if (matchingProducts.isEmpty()) {
                                Text(
                                    text = "No matching products found",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    matchingProducts.forEach { prod ->
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { addProductToDraft(prod) }
                                                .testTag("receive_pick_product_${prod.id}")
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = prod.name,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "Stock: ${formatStockQty(prod.stock)} ${prod.unit} • Cost: ${SupportedLocales.formatMoney(prod.cost, currency)}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Icon(
                                                    imageVector = Icons.Default.Add,
                                                    contentDescription = "Add ${prod.name}",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Draft Received Items Header
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${strings.purchaseItemsLabel} (${draftLines.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (draftLines.isNotEmpty()) {
                            TextButton(onClick = { draftLines = emptyList() }) {
                                Text("Clear", color = DangerRed)
                            }
                        }
                    }
                }

                if (draftLines.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Inventory2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(32.dp)
                                )
                                Text(
                                    text = strings.scanOrSearchProductHint,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(draftLines, key = { it.lineKey }) { line ->
                        val existingProdBatches = batchesByProduct[line.product.id].orEmpty()
                        DraftPurchaseLineCard(
                            line = line,
                            existingBatches = existingProdBatches,
                            currency = currency,
                            strings = strings,
                            onQtyChange = { newQty ->
                                draftLines = draftLines.map {
                                    if (it.lineKey == line.lineKey) it.copy(qtyText = newQty) else it
                                }
                            },
                            onUnitCostChange = { newCost ->
                                draftLines = draftLines.map {
                                    if (it.lineKey == line.lineKey) it.copy(unitCostText = newCost) else it
                                }
                            },
                            onExpiryChange = { newMs ->
                                draftLines = draftLines.map {
                                    if (it.lineKey == line.lineKey) {
                                        it.copy(expiryDateEpochMs = newMs, expiryWarningConfirmed = false)
                                    } else it
                                }
                            },
                            onWarningConfirmedChange = { confirmed ->
                                draftLines = draftLines.map {
                                    if (it.lineKey == line.lineKey) it.copy(expiryWarningConfirmed = confirmed) else it
                                }
                            },
                            onRemove = {
                                draftLines = draftLines.filterNot { it.lineKey == line.lineKey }
                            }
                        )
                    }
                }

                // 4. Totals, Payment & Save Purchase Card
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 3.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = strings.total,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = SupportedLocales.formatMoney(draftTotal, currency),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = paidAmountText,
                                    onValueChange = { paidAmountText = it },
                                    label = { Text(strings.paidAmountLabel) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("purchase_paid_input")
                                )
                                OutlinedButton(
                                    onClick = { paidAmountText = String.format(Locale.US, "%.2f", draftTotal) },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("purchase_pay_full_button")
                                ) {
                                    Text(strings.payFullButton, style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = { paidAmountText = "0" },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("purchase_pay_unpaid_button")
                                ) {
                                    Text(strings.unpaidCreditButton, style = MaterialTheme.typography.labelMedium)
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = strings.balanceOwedLabel,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = SupportedLocales.formatMoney(draftBalanceOwed, currency),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = if (draftBalanceOwed > 0.005) DangerRed else SuccessGreen
                                )
                            }

                            Button(
                                onClick = {
                                    val supId = selectedSupplier?.id
                                    if (supId.isNullOrBlank()) {
                                        onStatusMessage("Please select or add a supplier first", true)
                                        return@Button
                                    }
                                    val validDrafts = draftLines.filter { it.parsedQty > 0.0 }
                                    val validItems = validDrafts.map { it.toPurchaseLineItem() }
                                    if (validItems.isEmpty()) {
                                        onStatusMessage("Add at least one product with quantity > 0", true)
                                        return@Button
                                    }
                                    val missingExpiryLine = validDrafts.firstOrNull {
                                        it.product.isPerishable && it.expiryDateEpochMs == null
                                    }
                                    if (missingExpiryLine != null) {
                                        onStatusMessage("${strings.expiryDateRequiredError}: ${missingExpiryLine.product.name}", true)
                                        return@Button
                                    }
                                    val unconfirmedWarningLine = validDrafts.firstOrNull { line ->
                                        if (!line.product.isPerishable) false
                                        else {
                                            val w = BatchManager.evaluateExpiryWarning(
                                                line.expiryDateEpochMs,
                                                batchesByProduct[line.product.id].orEmpty()
                                            )
                                            w.hasWarning && !line.expiryWarningConfirmed
                                        }
                                    }
                                    if (unconfirmedWarningLine != null) {
                                        onStatusMessage("${strings.expiryWarningConfirmCheckbox}: ${unconfirmedWarningLine.product.name}", true)
                                        return@Button
                                    }
                                    isSavingPurchase = true
                                    onRecordPurchase(
                                        supId,
                                        invoiceNumber.trim(),
                                        validItems,
                                        parsedPaidAmount,
                                        purchaseDateMs,
                                        purchaseNotes.trim()
                                    ) { result ->
                                        isSavingPurchase = false
                                        if (result.isSuccess) {
                                            draftLines = emptyList()
                                            invoiceNumber = ""
                                            paidAmountText = "0"
                                            purchaseNotes = ""
                                            purchaseDateMs = System.currentTimeMillis()
                                        }
                                    }
                                },
                                enabled = !isSavingPurchase && selectedSupplier != null && draftLines.any { it.parsedQty > 0.0 },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .testTag("receive_stock_save_button")
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = strings.savePurchaseButton,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // ================= TAB 2: SUPPLIERS & PAYABLES =================
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                // Summary Banner
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (totalOwedAllSuppliers > 0.005) {
                            DangerRed.copy(alpha = 0.09f)
                        } else {
                            SuccessGreen.copy(alpha = 0.09f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (totalOwedAllSuppliers > 0.005) DangerRed.copy(alpha = 0.35f) else SuccessGreen.copy(alpha = 0.35f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.totalOwedToSuppliers,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = SupportedLocales.formatMoney(totalOwedAllSuppliers, currency),
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = if (totalOwedAllSuppliers > 0.005) DangerRed else SuccessGreen
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "${supplierPayableSummaries.size} ${strings.suppliersTabLabel}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${purchases.size} invoices",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Search suppliers
                if (supplierPayableSummaries.size > 3) {
                    item {
                        OutlinedTextField(
                            value = supplierSearchQuery,
                            onValueChange = { supplierSearchQuery = it },
                            placeholder = { Text("Search suppliers...") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                if (filteredPayableSummaries.isEmpty()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Storefront,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = strings.noSuppliersMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(filteredPayableSummaries, key = { it.supplier.id }) { summary ->
                        val isExpanded = summary.supplier.id in expandedSupplierIds
                        val ledgerEntries = remember(summary.supplier.id, purchases, supplierPayments, isExpanded) {
                            if (isExpanded) {
                                PurchaseEngine.buildSupplierLedgerEntries(
                                    supplierId = summary.supplier.id,
                                    purchases = purchases,
                                    payments = supplierPayments
                                )
                            } else {
                                emptyList()
                            }
                        }
                        SupplierPayableCard(
                            summary = summary,
                            currency = currency,
                            dateFormat = dateFormat,
                            strings = strings,
                            isExpanded = isExpanded,
                            ledgerEntries = ledgerEntries,
                            onToggleExpand = {
                                expandedSupplierIds = if (isExpanded) {
                                    expandedSupplierIds - summary.supplier.id
                                } else {
                                    expandedSupplierIds + summary.supplier.id
                                }
                            },
                            onPaySupplier = { payingSupplierSummary = summary },
                            onEditSupplier = {
                                editingSupplier = summary.supplier
                                showSupplierEditor = true
                            },
                            onReceiveFromSupplier = {
                                selectedSupplierId = summary.supplier.id
                                activeTab = 0
                            }
                        )
                    }
                }
            }
        }
    }

    // Purchase Date Picker
    if (showPurchaseDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = purchaseDateMs)
        DatePickerDialog(
            onDismissRequest = { showPurchaseDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { purchaseDateMs = it }
                        showPurchaseDatePicker = false
                    }
                ) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showPurchaseDatePicker = false }) { Text("Cancel") }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    // Camera Barcode Scanner Dialog
    if (showScannerDialog) {
        CameraBarcodeScannerDialog(
            products = products,
            unmatchedBarcode = null,
            captureOnly = true,
            onDismiss = { showScannerDialog = false },
            onCodeSubmitted = { code ->
                showScannerDialog = false
                val matched = products.firstOrNull {
                    it.barcode.equals(code, ignoreCase = true) || it.sku.equals(code, ignoreCase = true)
                }
                if (matched != null) {
                    addProductToDraft(matched)
                    onStatusMessage("Added ${matched.name} to purchase draft", false)
                } else {
                    productSearchQuery = code
                    onStatusMessage("No product found for barcode: $code", true)
                }
            },
            onLinkBarcodeToProduct = { _, _ -> showScannerDialog = false }
        )
    }

    // Add / Edit Supplier Dialog
    if (showSupplierEditor) {
        SupplierEditorDialog(
            existing = editingSupplier,
            strings = strings,
            onDismiss = {
                showSupplierEditor = false
                editingSupplier = null
            },
            onSave = { sup ->
                onSaveSupplier(sup) { res ->
                    if (res.isSuccess) {
                        val saved = res.getOrNull()
                        if (saved != null && editingSupplier == null) {
                            selectedSupplierId = saved.id
                        }
                        showSupplierEditor = false
                        editingSupplier = null
                    }
                }
            }
        )
    }

    // Pay Supplier Dialog
    val activePayTarget = payingSupplierSummary
    if (activePayTarget != null) {
        PaySupplierDialog(
            summary = activePayTarget,
            currency = currency,
            strings = strings,
            onDismiss = { payingSupplierSummary = null },
            onConfirmPayment = { amount, method, notes ->
                onRecordSupplierPayment(
                    activePayTarget.supplier.id,
                    amount,
                    method,
                    null,
                    notes
                ) { res ->
                    if (res.isSuccess) {
                        payingSupplierSummary = null
                    }
                }
            }
        )
    }
}

@Composable
private fun DraftPurchaseLineCard(
    line: DraftPurchaseLine,
    existingBatches: List<BatchEntity>,
    currency: String,
    strings: AppStrings,
    onQtyChange: (String) -> Unit,
    onUnitCostChange: (String) -> Unit,
    onExpiryChange: (Long?) -> Unit,
    onWarningConfirmedChange: (Boolean) -> Unit,
    onRemove: () -> Unit
) {
    val projectedAvgCost = remember(line.product.stock, line.product.cost, line.parsedQty, line.parsedUnitCost) {
        PurchaseEngine.calculateWeightedAverageCost(
            currentStock = line.product.stock,
            currentCost = line.product.cost,
            addedQty = line.parsedQty,
            newUnitCost = line.parsedUnitCost
        )
    }
    val expiryWarning = remember(line.expiryDateEpochMs, existingBatches, line.product.isPerishable) {
        if (line.product.isPerishable) {
            BatchManager.evaluateExpiryWarning(line.expiryDateEpochMs, existingBatches)
        } else {
            com.example.util.ExpiryDateWarning()
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = line.product.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Current stock: ${formatStockQty(line.product.stock)} ${line.product.unit}" +
                            if (line.product.isPerishable) " • ${strings.perishableLabel}" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = SupportedLocales.formatMoney(line.lineTotal, currency),
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                IconButton(onClick = onRemove) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remove item",
                        tint = DangerRed
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = line.qtyText,
                    onValueChange = onQtyChange,
                    label = { Text("Qty (${line.product.unit})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("draft_qty_${line.product.id}")
                )
                OutlinedTextField(
                    value = line.unitCostText,
                    onValueChange = onUnitCostChange,
                    label = { Text(strings.unitCostLabel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("draft_cost_${line.product.id}")
                )
            }

            // Weighted Avg Cost preview
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = InfoBlue.copy(alpha = 0.1f)
            ) {
                Text(
                    text = "${strings.weightedAvgCostLabel}: ${SupportedLocales.formatMoney(line.product.cost, currency)} -> ${SupportedLocales.formatMoney(projectedAvgCost, currency)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = InfoBlue,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            // Shared Batch Expiry Date selector (Date Picker + Month/Year shortcut + warning confirm)
            if (line.product.isPerishable) {
                ExpiryDateSelectorRow(
                    expiryDateEpochMs = line.expiryDateEpochMs,
                    isRequired = true,
                    strings = strings,
                    onExpiryChange = onExpiryChange,
                    testTagPrefix = "receive_expiry_${line.product.id}"
                )
                ExpiryWarningConfirmationCard(
                    warning = expiryWarning,
                    confirmed = line.expiryWarningConfirmed,
                    onConfirmedChange = onWarningConfirmedChange,
                    strings = strings,
                    testTagPrefix = "receive_expiry_warning_${line.product.id}"
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.nonPerishableNote,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SupplierPayableCard(
    summary: SupplierPayableSummary,
    currency: String,
    dateFormat: SimpleDateFormat,
    strings: AppStrings,
    isExpanded: Boolean,
    ledgerEntries: List<SupplierLedgerEntry>,
    onToggleExpand: () -> Unit,
    onPaySupplier: () -> Unit,
    onEditSupplier: () -> Unit,
    onReceiveFromSupplier: () -> Unit
) {
    val hasDebt = summary.balanceOwed > 0.005

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        border = BorderStroke(
            width = 1.dp,
            color = if (hasDebt) DangerRed.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("supplier_card_${summary.supplier.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = summary.supplier.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val contactInfo = listOf(summary.supplier.phone, summary.supplier.email)
                        .filter { it.isNotBlank() }
                        .joinToString(" • ")
                    if (contactInfo.isNotBlank()) {
                        Text(
                            text = contactInfo,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (!hasDebt) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = SuccessGreen.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = strings.settledBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = SuccessGreen,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onEditSupplier,
                    modifier = Modifier.testTag("edit_supplier_button_${summary.supplier.id}")
                ) {
                    Icon(Icons.Default.Edit, contentDescription = strings.editSupplier)
                }
            }

            // Financial Summary Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = strings.totalPurchasedLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = SupportedLocales.formatMoney(summary.totalPurchased, currency),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = strings.totalPaidLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = SupportedLocales.formatMoney(summary.totalPaid, currency),
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        color = SuccessGreen
                    )
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(
                        text = strings.balanceOwedLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = SupportedLocales.formatMoney(summary.balanceOwed, currency),
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = if (hasDebt) DangerRed else SuccessGreen
                    )
                }
            }

            // Action Buttons Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onPaySupplier,
                    enabled = hasDebt,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (hasDebt) SuccessGreen else MaterialTheme.colorScheme.surfaceVariant
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("pay_supplier_button_${summary.supplier.id}")
                ) {
                    Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.paySupplierButton, style = MaterialTheme.typography.labelMedium)
                }

                OutlinedButton(
                    onClick = onToggleExpand,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("supplier_ledger_toggle_${summary.supplier.id}")
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${strings.supplierLedgerTitle} (${summary.purchasesCount})",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.weight(1f))

                TextButton(
                    onClick = onReceiveFromSupplier,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(strings.receiveTabLabel, style = MaterialTheme.typography.labelMedium)
                }
            }

            // Expandable Chronological Supplier Ledger
            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider()
                    if (ledgerEntries.isEmpty()) {
                        Text(
                            text = strings.noPurchasesMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 6.dp)
                        )
                    } else {
                        ledgerEntries.forEach { entry ->
                            val isPayment = entry.type == SupplierLedgerEntryType.PAYMENT
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPayment) Icons.Default.Payments else Icons.AutoMirrored.Filled.ReceiptLong,
                                        contentDescription = null,
                                        tint = if (isPayment) SuccessGreen else InfoBlue,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${dateFormat.format(Date(entry.timestampMs))} • ${entry.subtitle}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        val deltaLabel = when {
                                            isPayment -> "-${SupportedLocales.formatMoney(entry.grossAmount, currency)}"
                                            else -> SupportedLocales.formatMoney(entry.grossAmount, currency)
                                        }
                                        Text(
                                            text = deltaLabel,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isPayment) SuccessGreen else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Bal: ${SupportedLocales.formatMoney(entry.runningBalance, currency)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            color = if (entry.runningBalance > 0.005) DangerRed else SuccessGreen
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SupplierEditorDialog(
    existing: SupplierEntity?,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onSave: (SupplierEntity) -> Unit
) {
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var phone by remember(existing) { mutableStateOf(existing?.phone.orEmpty()) }
    var email by remember(existing) { mutableStateOf(existing?.email.orEmpty()) }
    var address by remember(existing) { mutableStateOf(existing?.address.orEmpty()) }
    var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (existing == null) strings.addSupplier else strings.editSupplier,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        errorText = null
                    },
                    label = { Text(strings.supplierNameLabel) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("supplier_name_input")
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text(strings.supplierPhoneLabel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(strings.supplierEmailLabel) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(strings.supplierAddressLabel) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = DangerRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = name.trim()
                    if (trimmed.isEmpty()) {
                        errorText = "Supplier name is required"
                        return@Button
                    }
                    val now = System.currentTimeMillis()
                    onSave(
                        SupplierEntity(
                            id = existing?.id ?: "sup_${UUID.randomUUID().toString().take(8)}",
                            name = trimmed,
                            phone = phone.trim(),
                            email = email.trim(),
                            address = address.trim(),
                            notes = notes.trim(),
                            createdAtMs = existing?.createdAtMs ?: now,
                            updatedAtMs = now
                        )
                    )
                },
                modifier = Modifier.testTag("supplier_save_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaySupplierDialog(
    summary: SupplierPayableSummary,
    currency: String,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onConfirmPayment: (amount: Double, method: String, notes: String) -> Unit
) {
    var amountText by remember(summary) {
        mutableStateOf(String.format(Locale.US, "%.2f", summary.balanceOwed))
    }
    var selectedMethod by remember { mutableStateOf(PurchaseEngine.PAYMENT_METHODS.first()) }
    var notes by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "${strings.paySupplierButton}: ${summary.supplier.name}",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DangerRed.copy(alpha = 0.08f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.balanceOwedLabel,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = SupportedLocales.formatMoney(summary.balanceOwed, currency),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = DangerRed
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = {
                            amountText = it
                            errorText = null
                        },
                        label = { Text(strings.paidAmountLabel) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pay_supplier_amount_input")
                    )
                    OutlinedButton(
                        onClick = {
                            amountText = String.format(Locale.US, "%.2f", summary.balanceOwed)
                            errorText = null
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text(strings.payFullButton)
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PurchaseEngine.PAYMENT_METHODS.forEach { method ->
                        FilterChip(
                            selected = selectedMethod == method,
                            onClick = { selectedMethod = method },
                            label = {
                                Text(
                                    when (method) {
                                        "CASH" -> strings.cash
                                        "CARD" -> strings.card
                                        "BANK_TRANSFER" -> "Bank Transfer"
                                        else -> method
                                    }
                                )
                            }
                        )
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Reference / Notes (optional)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (errorText != null) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = DangerRed
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val amt = amountText.trim().toDoubleOrNull()
                    if (amt == null || amt <= 0.0) {
                        errorText = "Enter a valid payment amount"
                        return@Button
                    }
                    onConfirmPayment(amt, selectedMethod, notes.trim())
                },
                colors = ButtonDefaults.buttonColors(containerColor = SuccessGreen),
                modifier = Modifier.testTag("confirm_pay_supplier_button")
            ) {
                Text(strings.paySupplierButton)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
