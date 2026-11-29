package com.example.ui.screens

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.graphics.Color
import com.example.data.local.BatchEntity
import com.example.data.local.ProductEntity
import com.example.data.local.StockLogEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.ExpiryMarkdownEngine
import com.example.data.model.PosCalculations
import com.example.data.model.ProductUnits
import com.example.data.remote.OpenFoodFactsClient
import com.example.data.remote.OpenFoodFactsResult
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.BatchManager
import com.example.util.ExportHelper
import com.example.util.QrImageCodec
import com.example.util.SmsHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

private enum class InventoryFilter { ALL, LOW_STOCK, EXPIRING_30D }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InventoryScreen(
    products: List<ProductEntity>,
    batches: List<BatchEntity> = emptyList(),
    stockLogs: List<StockLogEntity>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean = true,
    urgentRestockCount: Int = 0,
    lastAddedQtyByProduct: Map<String, Double> = emptyMap(),
    onSaveProduct: (ProductEntity) -> Unit,
    onDeleteProduct: (ProductEntity) -> Unit,
    onAdjustStock: (String, Double, String, Long?) -> Unit,
    onAddStockBatch: (productId: String, quantity: Double, expiryDateEpochMs: Long?, costPerUnit: Double?) -> Unit = { id, q, exp, _ ->
        onAdjustStock(id, q, "Add stock", exp)
    },
    onEditBatch: (batchId: String, newQuantity: Double, newExpiryDateEpochMs: Long?, reason: String) -> Unit = { _, _, _, _ -> },
    onWriteOffExpired: (String?) -> Unit = {},
    onImportProducts: (List<ProductEntity>) -> Unit,
    onOpenRestockList: () -> Unit = {},
    onOpenReceiveStock: () -> Unit = {},
    onApplyExpiryMarkdown: (productId: String, discountPercent: Double) -> Unit = { _, _ -> },
    pendingNewProductBarcode: String? = null,
    onClearPendingBarcode: () -> Unit = {},
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(InventoryFilter.ALL) }
    var editingProduct by remember { mutableStateOf<ProductEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var addDialogPrefillBarcode by remember { mutableStateOf("") }
    var showInventoryScanner by remember { mutableStateOf(false) }
    var adjustingProduct by remember { mutableStateOf<ProductEntity?>(null) }
    var showAddStockDialog by remember { mutableStateOf(false) }
    var addStockInitialProduct by remember { mutableStateOf<ProductEntity?>(null) }
    var editingBatchTarget by remember { mutableStateOf<Pair<ProductEntity, BatchEntity>?>(null) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf<ProductEntity?>(null) }
    var confirmingWriteOffProduct by remember { mutableStateOf<ProductEntity?>(null) }
    var showWriteOffAllConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(pendingNewProductBarcode) {
        if (!pendingNewProductBarcode.isNullOrBlank()) {
            addDialogPrefillBarcode = pendingNewProductBarcode
            showAddDialog = true
            onClearPendingBarcode()
        }
    }

    val csvImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val parsed = ExportHelper.parseProductsCsv(stream)
                    onImportProducts(parsed)
                }
            } catch (e: Exception) {
                onShowMessage("CSV import failed: ${e.localizedMessage}")
            }
        }
    }

    val now = System.currentTimeMillis()
    val batchesByProduct = remember(batches) { batches.groupBy { it.productId } }
    val expiredBatches = remember(batches, now) {
        batches.filter {
            it.expiryDateEpochMs != null &&
                PosCalculations.isExpired(it.expiryDateEpochMs, now) &&
                it.quantity > BatchManager.EPSILON
        }
    }

    fun hasExpiringBatch(product: ProductEntity): Boolean {
        val active = BatchManager.activeBatchesFefo(batchesByProduct[product.id].orEmpty())
        return if (active.isNotEmpty()) {
            active.any { PosCalculations.isExpiringWithin30Days(it.expiryDateEpochMs, now) }
        } else {
            PosCalculations.isExpiringWithin30Days(product.expiryDateEpochMs, now)
        }
    }

    val filtered = remember(products, batchesByProduct, searchQuery, filter) {
        val q = searchQuery.trim().lowercase(Locale.US)
        products.filter { p ->
            val qMatch = q.isEmpty() ||
                p.name.lowercase(Locale.US).contains(q) ||
                p.sku.lowercase(Locale.US).contains(q) ||
                p.barcode.lowercase(Locale.US).contains(q) ||
                p.category.lowercase(Locale.US).contains(q)
            val fMatch = when (filter) {
                InventoryFilter.ALL -> true
                InventoryFilter.LOW_STOCK -> p.stock <= p.minStock
                InventoryFilter.EXPIRING_30D -> hasExpiringBatch(p)
            }
            qMatch && fMatch
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Search + Add button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search product, SKU, barcode...", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("inventory_search_input")
            )
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier
                    .size(52.dp)
                    .clickable { showInventoryScanner = true }
                    .testTag("inventory_scan_barcode_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.QrCodeScanner,
                        contentDescription = strings.scanBarcode,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
            Button(
                onClick = {
                    addDialogPrefillBarcode = ""
                    showAddDialog = true
                },
                modifier = Modifier
                    .height(52.dp)
                    .testTag("add_product_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add")
            }
        }

        // Filter Chips + Import/Export Tools
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FilterChip(
                selected = filter == InventoryFilter.ALL,
                onClick = { filter = InventoryFilter.ALL },
                label = { Text("${strings.allCategories} (${products.size})") }
            )
            FilterChip(
                selected = filter == InventoryFilter.LOW_STOCK,
                onClick = { filter = InventoryFilter.LOW_STOCK },
                label = { Text("${strings.lowStock} (${products.count { it.stock <= it.minStock }})") }
            )
            FilterChip(
                selected = filter == InventoryFilter.EXPIRING_30D,
                onClick = { filter = InventoryFilter.EXPIRING_30D },
                label = {
                    val count = products.count { hasExpiringBatch(it) }
                    Text("${strings.expiringSoon} ($count)")
                },
                modifier = Modifier.testTag("inventory_expiring_filter")
            )
        }

        // Responsive Import / Export / Logs action bar
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = {
                    addStockInitialProduct = null
                    showAddStockDialog = true
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("inventory_add_stock_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.addStockButton, style = MaterialTheme.typography.labelSmall)
            }
            if (expiredBatches.isNotEmpty()) {
                OutlinedButton(
                    onClick = { showWriteOffAllConfirm = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("inventory_write_off_expired_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = DangerRed,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${strings.writeOffExpiredStock} (${expiredBatches.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = DangerRed
                    )
                }
            }
            if (isAdmin) {
                OutlinedButton(
                    onClick = onOpenReceiveStock,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("inventory_receive_stock_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.LocalShipping,
                        contentDescription = null,
                        tint = SuccessGreen,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = strings.receiveStockTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = SuccessGreen
                    )
                }
            }
            OutlinedButton(
                onClick = onOpenRestockList,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = Modifier.testTag("inventory_open_restock_list_button")
            ) {
                Icon(
                    imageVector = Icons.Default.LocalShipping,
                    contentDescription = null,
                    tint = if (urgentRestockCount > 0) DangerRed else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (urgentRestockCount > 0) "${strings.restockList} ($urgentRestockCount)" else strings.restockList,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (urgentRestockCount > 0) DangerRed else MaterialTheme.colorScheme.primary
                )
            }
            OutlinedButton(
                onClick = { showLogsDialog = true },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.stockLogs, style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(
                onClick = { csvImportLauncher.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.importCsv, style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(
                onClick = {
                    val (headers, rows) = ExportHelper.inventoryTableData(filtered)
                    val file = ExportHelper.writeCsvFile(context, "swiftpos_inventory.csv", headers, rows)
                    ExportHelper.shareFile(context, file, "text/csv", "Inventory CSV")
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.exportCsv, style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(
                onClick = {
                    val (headers, rows) = ExportHelper.inventoryTableData(filtered)
                    val file = ExportHelper.writeXlsxFile(context, "swiftpos_inventory.xlsx", "Inventory", headers, rows)
                    ExportHelper.shareFile(
                        context,
                        file,
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                        "Inventory Excel"
                    )
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.TableChart, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.exportExcel, style = MaterialTheme.typography.labelSmall)
            }
            OutlinedButton(
                onClick = {
                    val (headers, rows) = ExportHelper.inventoryTableData(filtered)
                    val file = ExportHelper.writeTablePdfFile(
                        context = context,
                        fileName = "swiftpos_inventory.pdf",
                        title = "${settings.storeName} — Inventory Report",
                        subtitle = "Total Products: ${filtered.size}",
                        headers = headers,
                        rows = rows
                    )
                    ExportHelper.shareFile(context, file, "application/pdf", "Inventory PDF")
                },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(strings.exportPdf, style = MaterialTheme.typography.labelSmall)
            }
        }

        // Responsive Mobile Product Cards List
        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Inventory2, contentDescription = null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                    Spacer(Modifier.height(6.dp))
                    Text("No products match this filter", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 20.dp)
            ) {
                items(filtered, key = { it.id }) { product ->
                    val productBatches = batchesByProduct[product.id].orEmpty()
                    val suggestion = remember(product, productBatches, settings) {
                        if (productBatches.isNotEmpty()) {
                            ExpiryMarkdownEngine.bestMarkdownForBatches(product, productBatches, settings, now)
                        } else {
                            ExpiryMarkdownEngine.suggestMarkdown(product, settings, now)
                        }
                    }
                    InventoryProductCard(
                        product = product,
                        productBatches = productBatches,
                        settings = settings,
                        strings = strings,
                        isAdmin = isAdmin,
                        markdownSuggestion = suggestion,
                        onAddStock = {
                            addStockInitialProduct = product
                            showAddStockDialog = true
                        },
                        onEditBatch = { batch ->
                            editingBatchTarget = product to batch
                        },
                        onAdjust = { adjustingProduct = product },
                        onEdit = { editingProduct = product },
                        onDelete = { confirmingDelete = product },
                        onWriteOffExpired = { confirmingWriteOffProduct = product },
                        onApplyMarkdown = { pct -> onApplyExpiryMarkdown(product.id, pct) }
                    )
                }
            }
        }
    }

    if (showInventoryScanner) {
        CameraBarcodeScannerDialog(
            products = products,
            unmatchedBarcode = null,
            createProductLabel = strings.createProductWithBarcode,
            onDismiss = { showInventoryScanner = false },
            onCodeSubmitted = { code ->
                showInventoryScanner = false
                val existing = products.firstOrNull {
                    it.barcode.equals(code, ignoreCase = true) || it.sku.equals(code, ignoreCase = true)
                }
                if (existing != null) {
                    editingProduct = existing
                } else {
                    addDialogPrefillBarcode = code
                    showAddDialog = true
                }
            },
            onLinkBarcodeToProduct = { _, _ -> showInventoryScanner = false },
            onCreateNewProduct = { code ->
                showInventoryScanner = false
                addDialogPrefillBarcode = code
                showAddDialog = true
            }
        )
    }

    if (showAddDialog) {
        ProductEditorDialog(
            initialProduct = null,
            initialBarcode = addDialogPrefillBarcode,
            currencyCode = settings.currencyCode,
            strings = strings,
            isAdmin = isAdmin,
            onDismiss = {
                showAddDialog = false
                addDialogPrefillBarcode = ""
            },
            onSave = { p ->
                onSaveProduct(p)
                showAddDialog = false
                addDialogPrefillBarcode = ""
            }
        )
    }

    editingProduct?.let { prod ->
        ProductEditorDialog(
            initialProduct = prod,
            initialBarcode = "",
            currencyCode = settings.currencyCode,
            strings = strings,
            isAdmin = isAdmin,
            onDismiss = { editingProduct = null },
            onSave = { p ->
                onSaveProduct(p)
                editingProduct = null
            }
        )
    }

    if (showAddStockDialog) {
        AddStockBatchDialog(
            products = products,
            batchesByProduct = batchesByProduct,
            lastAddedQtyByProduct = lastAddedQtyByProduct,
            initialProduct = addStockInitialProduct,
            currencyCode = settings.currencyCode,
            strings = strings,
            onDismiss = {
                showAddStockDialog = false
                addStockInitialProduct = null
            },
            onConfirm = { prodId, qty, expMs, costPerUnit ->
                onAddStockBatch(prodId, qty, expMs, costPerUnit)
                showAddStockDialog = false
                addStockInitialProduct = null
            }
        )
    }

    editingBatchTarget?.let { (prod, batch) ->
        EditBatchDialog(
            product = prod,
            batch = batch,
            productBatches = batchesByProduct[prod.id].orEmpty(),
            strings = strings,
            onDismiss = { editingBatchTarget = null },
            onConfirm = { batchId, newQty, newExpMs, reason ->
                onEditBatch(batchId, newQty, newExpMs, reason)
                editingBatchTarget = null
            }
        )
    }

    adjustingProduct?.let { prod ->
        StockAdjustmentDialog(
            product = prod,
            productBatches = batchesByProduct[prod.id].orEmpty(),
            lastAddedQty = lastAddedQtyByProduct[prod.id],
            strings = strings,
            onDismiss = { adjustingProduct = null },
            onConfirm = { delta, reason, expiryMs ->
                onAdjustStock(prod.id, delta, reason, expiryMs)
                adjustingProduct = null
            }
        )
    }

    if (showLogsDialog) {
        StockLogsModal(
            logs = stockLogs,
            onDismiss = { showLogsDialog = false }
        )
    }

    confirmingDelete?.let { prod ->
        AlertDialog(
            onDismissRequest = { confirmingDelete = null },
            title = { Text("Delete Product?") },
            text = { Text("Remove \"${prod.name}\" from inventory? Existing sales history will be kept.") },
            confirmButton = {
                Button(onClick = {
                    onDeleteProduct(prod)
                    confirmingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = null }) { Text("Cancel") }
            }
        )
    }

    if (showWriteOffAllConfirm) {
        val totalExpiredUnits = expiredBatches.sumOf { it.quantity }
        AlertDialog(
            onDismissRequest = { showWriteOffAllConfirm = false },
            title = { Text(strings.writeOffConfirmTitle) },
            text = {
                Text(
                    "${strings.writeOffConfirmMessage}\n\n" +
                        "${expiredBatches.size} ${strings.batchesLabel.lowercase(Locale.US)} " +
                        "(${SmsHelper.formatQuantity(totalExpiredUnits)} units)"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onWriteOffExpired(null)
                        showWriteOffAllConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_write_off_all_expired_button")
                ) {
                    Text(strings.writeOffExpiredStock)
                }
            },
            dismissButton = {
                TextButton(onClick = { showWriteOffAllConfirm = false }) { Text("Cancel") }
            }
        )
    }

    confirmingWriteOffProduct?.let { prod ->
        val prodExpired = (batchesByProduct[prod.id].orEmpty()).filter {
            it.expiryDateEpochMs != null &&
                PosCalculations.isExpired(it.expiryDateEpochMs, now) &&
                it.quantity > BatchManager.EPSILON
        }
        val expiredUnits = prodExpired.sumOf { it.quantity }
        AlertDialog(
            onDismissRequest = { confirmingWriteOffProduct = null },
            title = { Text("${strings.writeOffConfirmTitle}: ${prod.name}") },
            text = {
                Text(
                    "${strings.writeOffConfirmMessage}\n\n" +
                        "${prodExpired.size} ${strings.batchesLabel.lowercase(Locale.US)} " +
                        "(${SmsHelper.formatQuantity(expiredUnits)} ${prod.unit})"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onWriteOffExpired(prod.id)
                        confirmingWriteOffProduct = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_write_off_product_${prod.id}")
                ) {
                    Text(strings.writeOffExpiredStock)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingWriteOffProduct = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InventoryProductCard(
    product: ProductEntity,
    productBatches: List<BatchEntity> = emptyList(),
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean,
    markdownSuggestion: com.example.data.model.ExpiryMarkdownSuggestion? = null,
    onAddStock: () -> Unit = {},
    onEditBatch: (BatchEntity) -> Unit = {},
    onAdjust: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onWriteOffExpired: () -> Unit = {},
    onApplyMarkdown: (Double) -> Unit = {}
) {
    val currencyCode = settings.currencyCode
    val now = System.currentTimeMillis()
    val activeBatches = remember(productBatches) { BatchManager.activeBatchesFefo(productBatches) }
    val hasExpiredBatch = activeBatches.any { PosCalculations.isExpired(it.expiryDateEpochMs, now) }
    val isExpired = hasExpiredBatch || PosCalculations.isExpired(product.expiryDateEpochMs, now)
    val isExpiring = !isExpired && (
        activeBatches.any { PosCalculations.isExpiringWithin30Days(it.expiryDateEpochMs, now) } ||
            PosCalculations.isExpiringWithin30Days(product.expiryDateEpochMs, now)
        )
    val isLow = product.stock <= product.minStock
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }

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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val thumbBitmap = remember(product.photoBase64) {
                product.photoBase64?.let { QrImageCodec.decodeBase64ToBitmap(it)?.asImageBitmap() }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap,
                        contentDescription = product.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = product.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${product.category} • SKU: ${product.sku.ifBlank { "-" }} • BC: ${product.barcode.ifBlank { "-" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = SupportedLocales.formatMoney(product.price, currencyCode),
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "per ${product.unit}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Status Badges Row (FlowRow prevents overlap on small phones!)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val stockColor = if (isLow) DangerRed else SuccessGreen
                Surface(shape = RoundedCornerShape(8.dp), color = stockColor.copy(alpha = 0.14f)) {
                    Text(
                        text = "Stock: ${SmsHelper.formatQuantity(product.stock)} ${product.unit} (min ${SmsHelper.formatQuantity(product.minStock)})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = stockColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                if (isAdmin && product.cost > 0.0) {
                    val marginPct = PosCalculations.calculateUnitMarginPercent(product.price, product.cost)
                    val marginColor = if (marginPct >= 0.0) MaterialTheme.colorScheme.primary else DangerRed
                    Surface(shape = RoundedCornerShape(8.dp), color = marginColor.copy(alpha = 0.12f)) {
                        Text(
                            text = "${strings.costLabel}: ${SupportedLocales.formatMoney(product.cost, currencyCode)} • ${String.format(Locale.US, "%.1f%%", marginPct)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            color = marginColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                if (activeBatches.isEmpty() && product.expiryDateEpochMs != null) {
                    val expColor = when {
                        isExpired -> DangerRed
                        isExpiring -> WarningAmber
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val expLabel = if (isExpired) {
                        "EXPIRED (${fmt.format(Date(product.expiryDateEpochMs))})"
                    } else {
                        "Exp: ${fmt.format(Date(product.expiryDateEpochMs))}"
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = expColor.copy(alpha = 0.14f)) {
                        Text(
                            text = expLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = expColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                if (markdownSuggestion != null) {
                    val pctStr = SmsHelper.formatQuantity(markdownSuggestion.suggestedDiscountPercent)
                    Surface(shape = RoundedCornerShape(8.dp), color = WarningAmber.copy(alpha = 0.16f)) {
                        Text(
                            text = "-$pctStr% -> ${SupportedLocales.formatMoney(markdownSuggestion.markdownPrice, currencyCode)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = WarningAmber,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Per-product Batches Breakdown (FEFO order with color-coded expiry status)
            if (activeBatches.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("product_batches_${product.id}")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "${strings.batchesLabel} (${activeBatches.size})",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        activeBatches.forEach { batch ->
                            val batchExpired = PosCalculations.isExpired(batch.expiryDateEpochMs, now)
                            val batchExpiring = !batchExpired && PosCalculations.isExpiringWithin30Days(batch.expiryDateEpochMs, now)
                            val batchColor = when {
                                batchExpired -> DangerRed
                                batchExpiring -> WarningAmber
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            val batchExpText = when {
                                batch.expiryDateEpochMs == null -> strings.noExpiryLabel
                                batchExpired -> "EXPIRED (${fmt.format(Date(batch.expiryDateEpochMs))})"
                                else -> "Exp: ${fmt.format(Date(batch.expiryDateEpochMs))}"
                            }
                            val batchMarkdown = ExpiryMarkdownEngine.suggestMarkdownForBatch(product, batch, settings, now)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (batchExpired || batchExpiring) batchColor.copy(alpha = 0.12f)
                                        else Color.Transparent
                                    )
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = batchExpText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (batchExpired || batchExpiring) FontWeight.Bold else FontWeight.Medium,
                                    color = batchColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (batchMarkdown != null) {
                                        Text(
                                            text = "-${SmsHelper.formatQuantity(batchMarkdown.suggestedDiscountPercent)}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = WarningAmber
                                        )
                                    }
                                    Text(
                                        text = "${SmsHelper.formatQuantity(batch.quantity)} ${product.unit}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = if (batchExpired) DangerRed else MaterialTheme.colorScheme.onSurface
                                    )
                                    IconButton(
                                        onClick = { onEditBatch(batch) },
                                        modifier = Modifier.testTag("edit_batch_${batch.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "${strings.editBatchAction} ${product.name}",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onAddStock,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("inventory_add_stock_product_${product.id}")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings.addStockButton, style = MaterialTheme.typography.labelSmall, color = SuccessGreen)
                }
                if (hasExpiredBatch) {
                    OutlinedButton(
                        onClick = onWriteOffExpired,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("inventory_write_off_product_${product.id}")
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = DangerRed, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.writeOffExpiredStock, style = MaterialTheme.typography.labelSmall, color = DangerRed)
                    }
                }
                if (isAdmin && markdownSuggestion != null) {
                    val pctStr = SmsHelper.formatQuantity(markdownSuggestion.suggestedDiscountPercent)
                    OutlinedButton(
                        onClick = { onApplyMarkdown(markdownSuggestion.suggestedDiscountPercent) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("inventory_apply_markdown_${product.id}")
                    ) {
                        Icon(Icons.Default.LocalOffer, contentDescription = null, tint = WarningAmber, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("${strings.applyMarkdownPrice} (-$pctStr%)", style = MaterialTheme.typography.labelSmall, color = WarningAmber)
                    }
                }
                OutlinedButton(
                    onClick = onAdjust,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Adjust Stock", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Edit", style = MaterialTheme.typography.labelSmall)
                }
                OutlinedButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = DangerRed, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Delete", style = MaterialTheme.typography.labelSmall, color = DangerRed)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ProductEditorDialog(
    initialProduct: ProductEntity?,
    initialBarcode: String = "",
    currencyCode: String,
    strings: AppStrings,
    isAdmin: Boolean,
    onDismiss: () -> Unit,
    onSave: (ProductEntity) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val utcFmt = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
    }
    var name by remember { mutableStateOf(initialProduct?.name.orEmpty()) }
    var sku by remember { mutableStateOf(initialProduct?.sku.orEmpty()) }
    var barcode by remember { mutableStateOf(initialProduct?.barcode?.ifBlank { initialBarcode } ?: initialBarcode) }
    var category by remember { mutableStateOf(initialProduct?.category ?: "General") }
    var price by remember { mutableStateOf(initialProduct?.price?.toString().orEmpty()) }
    var cost by remember { mutableStateOf(initialProduct?.cost?.takeIf { it > 0.0 }?.toString().orEmpty()) }
    var stock by remember { mutableStateOf(initialProduct?.stock?.toString() ?: "0") }
    var minStock by remember { mutableStateOf(initialProduct?.minStock?.toString() ?: "5") }
    var photoBase64 by remember { mutableStateOf(initialProduct?.photoBase64) }

    val initialIsStandard = initialProduct == null || initialProduct.unit in ProductUnits.standardUnits
    var selectedUnit by remember {
        mutableStateOf(if (initialIsStandard) (initialProduct?.unit ?: "PCs") else "Other")
    }
    var customUnit by remember {
        mutableStateOf(if (!initialIsStandard) initialProduct.unit else "")
    }
    var unitMenuOpen by remember { mutableStateOf(false) }

    var isPerishable by remember {
        mutableStateOf(initialProduct?.isPerishable ?: false)
    }
    var expiryText by remember {
        mutableStateOf(initialProduct?.expiryDateEpochMs?.let { fmt.format(Date(it)) }.orEmpty())
    }
    var showExpiryDatePicker by remember { mutableStateOf(false) }
    var showMonthYearPicker by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var isLookingUp by remember { mutableStateOf(false) }
    var lookupStatusText by remember { mutableStateOf<String?>(null) }
    var lookupStatusIsSuccess by remember { mutableStateOf(false) }
    var showInlineBarcodeScanner by remember { mutableStateOf(false) }

    val photoPreview = remember(photoBase64) {
        photoBase64?.let { QrImageCodec.decodeBase64ToBitmap(it)?.asImageBitmap() }
    }

    // Zero-permission Android Photo Picker (Google Play compliant)
    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val encoded = QrImageCodec.compressUriToBase64(context, uri, maxDimPx = 256, jpegQuality = 75)
            if (encoded != null) {
                photoBase64 = encoded
            }
        }
    }

    // Zero-storage-permission Camera Thumbnail Capture
    val cameraPreviewLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicturePreview()
    ) { bmp ->
        if (bmp != null) {
            photoBase64 = QrImageCodec.compressBitmapToBase64(bmp, maxDimPx = 256, jpegQuality = 75)
        }
    }

    fun triggerBarcodeLookup(codeToLookup: String) {
        val clean = OpenFoodFactsClient.sanitizeBarcode(codeToLookup)
        if (clean.length < 4 || isLookingUp) return
        isLookingUp = true
        lookupStatusText = strings.lookingUpBarcode
        lookupStatusIsSuccess = false
        scope.launch {
            when (val res = OpenFoodFactsClient.lookupBarcode(clean)) {
                is OpenFoodFactsResult.Found -> {
                    if (name.isBlank()) name = res.name
                    if (category.isBlank() || category == "General") category = res.category
                    if (initialProduct == null && res.suggestedUnit != null && res.suggestedUnit in ProductUnits.standardUnits) {
                        selectedUnit = res.suggestedUnit
                    }
                    lookupStatusText = strings.barcodeFoundFilled
                    lookupStatusIsSuccess = true
                }
                is OpenFoodFactsResult.NotFound -> {
                    lookupStatusText = strings.barcodeNotFoundManual
                    lookupStatusIsSuccess = false
                }
                is OpenFoodFactsResult.OfflineOrError -> {
                    lookupStatusText = strings.barcodeLookupOffline
                    lookupStatusIsSuccess = false
                }
            }
            isLookingUp = false
        }
    }

    // Auto-lookup once when opened directly from a freshly scanned barcode
    LaunchedEffect(initialBarcode) {
        if (initialProduct == null && initialBarcode.isNotBlank()) {
            triggerBarcodeLookup(initialBarcode)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialProduct == null) strings.addProduct else strings.editProduct) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Product Photo Picker & Camera Capture (compressed locally)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            if (photoPreview != null) {
                                Image(
                                    bitmap = photoPreview,
                                    contentDescription = strings.productPhoto,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    Icons.Default.Inventory2,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = strings.productPhoto,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        galleryPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("product_photo_gallery_button")
                                ) {
                                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(strings.pickPhotoGallery, style = MaterialTheme.typography.labelSmall)
                                }
                                OutlinedButton(
                                    onClick = { cameraPreviewLauncher.launch(null) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("product_photo_camera_button")
                                ) {
                                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(strings.takePhotoCamera, style = MaterialTheme.typography.labelSmall)
                                }
                                if (photoBase64 != null) {
                                    TextButton(
                                        onClick = { photoBase64 = null },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        modifier = Modifier.testTag("product_photo_remove_button")
                                    ) {
                                        Text(strings.removePhoto, style = MaterialTheme.typography.labelSmall, color = DangerRed)
                                    }
                                }
                            }
                        }
                    }
                }

                // Barcode + Scan Barcode (fills field) + Optional Free Open Food Facts Lookup
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = barcode,
                        onValueChange = {
                            barcode = it
                            lookupStatusText = null
                        },
                        label = { Text("Barcode") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_barcode_input")
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier
                            .size(54.dp)
                            .clickable { showInlineBarcodeScanner = true }
                            .testTag("product_editor_scan_barcode_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.QrCodeScanner,
                                contentDescription = strings.scanBarcode,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = { showInlineBarcodeScanner = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("product_editor_scan_barcode_chip")
                    ) {
                        Icon(
                            Icons.Default.QrCodeScanner,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(strings.scanBarcode, style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { triggerBarcodeLookup(barcode) },
                        enabled = !isLookingUp && OpenFoodFactsClient.sanitizeBarcode(barcode).length >= 4,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("product_barcode_lookup_button")
                    ) {
                        if (isLookingUp) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.CloudDownload, contentDescription = strings.lookupBarcodeOnline, modifier = Modifier.size(16.dp), tint = InfoBlue)
                            Spacer(Modifier.width(6.dp))
                            Text(strings.lookupBarcodeOnline, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }

                lookupStatusText?.let { status ->
                    val statusTint = if (lookupStatusIsSuccess) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (lookupStatusIsSuccess) FontWeight.SemiBold else FontWeight.Normal,
                        color = statusTint,
                        modifier = Modifier.testTag("product_barcode_lookup_status")
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorMsg = null },
                    label = { Text("Product Name *") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("product_name_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = sku,
                        onValueChange = { sku = it },
                        label = { Text("SKU") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("product_category_input")
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = price,
                        onValueChange = { price = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Price ($currencyCode) *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    if (isAdmin) {
                        OutlinedTextField(
                            value = cost,
                            onValueChange = { cost = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text(strings.costPriceOptional, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("product_cost_input")
                        )
                    }
                }
                if (isAdmin) {
                    val pVal = price.toDoubleOrNull() ?: 0.0
                    val cVal = cost.toDoubleOrNull() ?: 0.0
                    if (pVal > 0.0 && cVal > 0.0) {
                        val unitProfit = PosCalculations.round2(pVal - cVal)
                        val unitMargin = PosCalculations.calculateUnitMarginPercent(pVal, cVal)
                        val profitTint = if (unitProfit >= 0.0) SuccessGreen else DangerRed
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = profitTint.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${strings.profitLabel}: ${SupportedLocales.formatMoney(unitProfit, currencyCode)}  •  ${strings.marginLabel}: ${String.format(Locale.US, "%.1f%%", unitMargin)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = profitTint,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = stock,
                        onValueChange = { stock = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Stock") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = minStock,
                        onValueChange = { minStock = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Min Alert") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Product Units Dropdown (PCs, Kg, Gram, Liter, Bottle, Pack, Sachet, Tray, Other)
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = selectedUnit,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Product Unit") },
                        trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { unitMenuOpen = true }
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clickable { unitMenuOpen = true }
                            .testTag("product_unit_dropdown")
                    )
                    DropdownMenu(
                        expanded = unitMenuOpen,
                        onDismissRequest = { unitMenuOpen = false }
                    ) {
                        ProductUnits.standardUnits.forEach { u ->
                            DropdownMenuItem(
                                text = { Text(u) },
                                onClick = {
                                    selectedUnit = u
                                    unitMenuOpen = false
                                }
                            )
                        }
                    }
                }

                if (selectedUnit == "Other") {
                    OutlinedTextField(
                        value = customUnit,
                        onValueChange = { customUnit = it },
                        label = { Text("Custom Unit Name (e.g. Box, Can, Dozen)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_unit_input")
                    )
                }

                // Perishable product switch (requires expiry date when adding stock)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = strings.perishableLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (isPerishable) strings.perishableHelper else strings.nonPerishableNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = isPerishable,
                            onCheckedChange = { checked ->
                                isPerishable = checked
                                if (!checked) {
                                    expiryText = ""
                                }
                                errorMsg = null
                            },
                            modifier = Modifier.testTag("product_perishable_switch")
                        )
                    }
                }

                // Expiry Date controls (shown when Perishable is ON)
                if (isPerishable) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = expiryText,
                            onValueChange = {
                                expiryText = it
                                errorMsg = null
                            },
                            label = { Text("Expiry Date (optional)") },
                            placeholder = { Text("YYYY-MM-DD") },
                            singleLine = true,
                            trailingIcon = {
                                if (expiryText.isNotBlank()) {
                                    IconButton(
                                        onClick = {
                                            expiryText = ""
                                            errorMsg = null
                                        },
                                        modifier = Modifier.testTag("product_expiry_clear_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear expiry date"
                                        )
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("product_expiry_input")
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .size(54.dp)
                                .clickable { showExpiryDatePicker = true }
                                .testTag("product_expiry_date_picker_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CalendarMonth,
                                    contentDescription = "Pick expiry date",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { showExpiryDatePicker = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.CalendarMonth,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("Pick Date") },
                            modifier = Modifier.testTag("product_expiry_pick_date_chip")
                        )
                        FilterChip(
                            selected = false,
                            onClick = { showMonthYearPicker = true },
                            label = { Text(strings.monthYearShortcutLabel) },
                            modifier = Modifier.testTag("product_expiry_month_year_chip")
                        )
                        listOf("+7d" to 7L, "+25d" to 25L, "+90d" to 90L, "+365d" to 365L).forEach { (lbl, days) ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    expiryText = fmt.format(Date(System.currentTimeMillis() + days * PosCalculations.MILLIS_PER_DAY))
                                    errorMsg = null
                                },
                                label = { Text(lbl) }
                            )
                        }
                        if (expiryText.isNotBlank()) {
                            FilterChip(
                                selected = false,
                                onClick = {
                                    expiryText = ""
                                    errorMsg = null
                                },
                                label = { Text("Clear") }
                            )
                        }
                    }
                }

                if (errorMsg != null) {
                    Text(errorMsg!!, color = DangerRed, style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                if (name.isBlank()) {
                    errorMsg = "Product name is required"
                    return@Button
                }
                val parsedPrice = price.toDoubleOrNull()
                if (parsedPrice == null || parsedPrice < 0.0) {
                    errorMsg = "Enter a valid selling price"
                    return@Button
                }
                val expiryMs = if (!isPerishable || expiryText.isBlank()) {
                    null
                } else {
                    try {
                        fmt.isLenient = false
                        fmt.parse(expiryText.trim())?.time
                    } catch (_: Exception) {
                        errorMsg = "Expiry date must be YYYY-MM-DD"
                        return@Button
                    }
                }
                val unit = ProductUnits.resolveDisplayUnit(selectedUnit, customUnit)
                val parsedStock = (stock.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
                onSave(
                    ProductEntity(
                        id = initialProduct?.id ?: "prod_${UUID.randomUUID().toString().replace("-", "").take(10)}",
                        name = name.trim(),
                        sku = sku.trim(),
                        barcode = barcode.trim(),
                        category = category.trim().ifBlank { "General" },
                        price = parsedPrice,
                        cost = if (isAdmin) {
                            (cost.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
                        } else {
                            initialProduct?.cost ?: 0.0
                        },
                        stock = parsedStock,
                        minStock = (minStock.toDoubleOrNull() ?: 5.0).coerceAtLeast(0.0),
                        unit = unit,
                        expiryDateEpochMs = expiryMs,
                        isPerishable = isPerishable,
                        updatedAtMs = initialProduct?.updatedAtMs ?: System.currentTimeMillis(),
                        photoBase64 = photoBase64,
                        openingStock = initialProduct?.openingStock ?: parsedStock
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )

    if (showMonthYearPicker) {
        val currentParsedMs = remember(expiryText) {
            expiryText.trim().takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { utcFmt.parse(raw)?.time }.getOrNull()
            }
        }
        MonthYearPickerDialog(
            initialEpochMs = currentParsedMs,
            strings = strings,
            onDismiss = { showMonthYearPicker = false },
            onSelectEpochMs = { resolvedMs ->
                expiryText = BatchManager.expiryDayKey(resolvedMs).orEmpty()
                errorMsg = null
                showMonthYearPicker = false
            }
        )
    }

    if (showExpiryDatePicker) {
        val initialSelectedUtcMillis = remember(expiryText) {
            val parsed = expiryText.trim().takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { utcFmt.parse(raw)?.time }.getOrNull()
            }
            parsed ?: runCatching { utcFmt.parse(fmt.format(Date()))?.time }.getOrNull()
                ?: System.currentTimeMillis()
        }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = initialSelectedUtcMillis
        )
        DatePickerDialog(
            onDismissRequest = { showExpiryDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { selectedUtcMs ->
                            expiryText = utcFmt.format(Date(selectedUtcMs))
                            errorMsg = null
                        }
                        showExpiryDatePicker = false
                    },
                    modifier = Modifier.testTag("product_expiry_date_picker_confirm")
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showExpiryDatePicker = false },
                    modifier = Modifier.testTag("product_expiry_date_picker_cancel")
                ) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showInlineBarcodeScanner) {
        CameraBarcodeScannerDialog(
            products = emptyList(),
            unmatchedBarcode = null,
            captureOnly = true,
            onDismiss = { showInlineBarcodeScanner = false },
            onCodeSubmitted = { scannedCode ->
                barcode = scannedCode.trim()
                lookupStatusText = null
                showInlineBarcodeScanner = false
                triggerBarcodeLookup(scannedCode)
            },
            onLinkBarcodeToProduct = { _, _ -> showInlineBarcodeScanner = false }
        )
    }
}

@Composable
private fun StockAdjustmentDialog(
    product: ProductEntity,
    productBatches: List<BatchEntity>,
    lastAddedQty: Double?,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onConfirm: (Double, String, Long?) -> Unit
) {
    var isAdd by remember { mutableStateOf(true) }
    var amountText by remember {
        mutableStateOf(lastAddedQty?.let { SmsHelper.formatQuantity(it) } ?: "10")
    }
    var reason by remember { mutableStateOf("Restock") }
    var expiryDateEpochMs by remember { mutableStateOf<Long?>(null) }
    var warningConfirmed by remember { mutableStateOf(false) }

    val expiryWarning = remember(isAdd, expiryDateEpochMs, productBatches, product.isPerishable) {
        if (isAdd && product.isPerishable) {
            BatchManager.evaluateExpiryWarning(expiryDateEpochMs, productBatches)
        } else {
            com.example.util.ExpiryDateWarning()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adjust Stock: ${product.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Current Stock: ${SmsHelper.formatQuantity(product.stock)} ${product.unit}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = isAdd, onClick = { isAdd = true; reason = "Restock" }, label = { Text("+ Add Stock") })
                    FilterChip(selected = !isAdd, onClick = { isAdd = false; reason = "Damaged / Shrinkage" }, label = { Text("- Deduct Stock") })
                }
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Quantity (${product.unit})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stock_adjust_qty_input")
                )
                if (isAdd) {
                    if (product.isPerishable) {
                        ExpiryDateSelectorRow(
                            expiryDateEpochMs = expiryDateEpochMs,
                            isRequired = true,
                            strings = strings,
                            onExpiryChange = { newMs ->
                                expiryDateEpochMs = newMs
                                warningConfirmed = false
                            },
                            testTagPrefix = "stock_adjust_expiry"
                        )
                        ExpiryWarningConfirmationCard(
                            warning = expiryWarning,
                            confirmed = warningConfirmed,
                            onConfirmedChange = { warningConfirmed = it },
                            strings = strings,
                            testTagPrefix = "stock_adjust_expiry_warning"
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = InfoBlue.copy(alpha = 0.1f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = strings.nonPerishableNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = InfoBlue,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Reason") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            val parsedQty = amountText.toDoubleOrNull() ?: 0.0
            val expiryValid = !isAdd || !product.isPerishable || expiryDateEpochMs != null
            val warningSatisfied = !expiryWarning.hasWarning || warningConfirmed
            Button(
                onClick = {
                    if (parsedQty > 0.0 && expiryValid && warningSatisfied) {
                        onConfirm(
                            if (isAdd) parsedQty else -parsedQty,
                            reason.trim().ifBlank { "Manual Adjustment" },
                            if (isAdd && product.isPerishable) expiryDateEpochMs else null
                        )
                    }
                },
                enabled = parsedQty > 0.0 && expiryValid && warningSatisfied,
                modifier = Modifier.testTag("stock_adjust_confirm_button")
            ) { Text("Apply") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun StockLogsModal(
    logs: List<StockLogEntity>,
    onDismiss: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.US) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stock Adjustment History (${logs.size})") },
        text = {
            if (logs.isEmpty()) {
                Text("No stock adjustments recorded yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(logs, key = { it.id }) { log ->
                        val isPositive = log.delta >= 0.0
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(log.productName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(
                                        text = "${if (isPositive) "+" else ""}${SmsHelper.formatQuantity(log.delta)}",
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isPositive) SuccessGreen else DangerRed
                                    )
                                }
                                Text(
                                    text = "${log.reason} • New: ${SmsHelper.formatQuantity(log.newStock)} • ${log.staffName} • ${fmt.format(Date(log.timestampMs))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}
