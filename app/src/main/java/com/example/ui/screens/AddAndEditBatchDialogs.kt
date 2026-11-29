package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.util.BatchManager
import com.example.util.SmsHelper
import java.util.Locale

/**
 * Dedicated Add Stock dialog for batches:
 * 1) Scan barcode (instant product lookup) or search product
 * 2) Pre-fills quantity from remembered last added quantity for that product
 * 3) Expiry date via Date Picker or Month / Year shortcut (required for perishable, omitted for non-perishable)
 * 4) Earlier-than-existing / past-date warning requiring confirmation (not a hard block)
 * 5) Optional cost per unit
 */
@Composable
fun AddStockBatchDialog(
    products: List<ProductEntity>,
    batchesByProduct: Map<String, List<BatchEntity>>,
    lastAddedQtyByProduct: Map<String, Double>,
    initialProduct: ProductEntity? = null,
    currencyCode: String,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onConfirm: (productId: String, quantity: Double, expiryDateEpochMs: Long?, costPerUnit: Double?) -> Unit
) {
    var selectedProduct by remember { mutableStateOf(initialProduct) }
    var searchQuery by remember { mutableStateOf("") }
    var showScanner by remember { mutableStateOf(false) }

    var qtyText by remember { mutableStateOf("") }
    var expiryDateEpochMs by remember { mutableStateOf<Long?>(null) }
    var costText by remember { mutableStateOf("") }
    var warningConfirmed by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // Whenever the selected product changes, pre-fill remembered last added quantity
    LaunchedEffect(selectedProduct?.id) {
        val prod = selectedProduct
        if (prod != null) {
            val remembered = lastAddedQtyByProduct[prod.id]
            qtyText = remembered?.let { SmsHelper.formatQuantity(it) } ?: "1"
            expiryDateEpochMs = null
            costText = ""
            warningConfirmed = false
            errorMsg = null
        }
    }

    val matchingProducts = remember(products, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.US)
        if (q.isEmpty()) {
            products.take(6)
        } else {
            products.filter { p ->
                p.name.lowercase(Locale.US).contains(q) ||
                    p.sku.lowercase(Locale.US).contains(q) ||
                    p.barcode.lowercase(Locale.US).contains(q)
            }.take(8)
        }
    }

    val existingBatches = remember(selectedProduct?.id, batchesByProduct) {
        selectedProduct?.let { batchesByProduct[it.id].orEmpty() }.orEmpty()
    }
    val expiryWarning = remember(expiryDateEpochMs, existingBatches, selectedProduct?.isPerishable) {
        if (selectedProduct?.isPerishable == true) {
            BatchManager.evaluateExpiryWarning(expiryDateEpochMs, existingBatches)
        } else {
            com.example.util.ExpiryDateWarning()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = strings.addStockTitle,
                style = MaterialTheme.typography.titleLarge,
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
                val prod = selectedProduct
                if (prod == null) {
                    // Product scan or search picker
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it
                                errorMsg = null
                            },
                            label = { Text(strings.selectProductPrompt) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotBlank()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = strings.clear)
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("add_stock_product_search_input")
                        )
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier
                                .size(52.dp)
                                .clickable { showScanner = true }
                                .testTag("add_stock_scan_barcode_button")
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
                            matchingProducts.forEach { candidate ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clickable {
                                            selectedProduct = candidate
                                            searchQuery = ""
                                            errorMsg = null
                                        }
                                        .testTag("add_stock_pick_product_${candidate.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = candidate.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "Stock: ${SmsHelper.formatQuantity(candidate.stock)} ${candidate.unit}" +
                                                    if (candidate.isPerishable) " • ${strings.perishableLabel}" else "",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.Inventory2,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // Selected product header card
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = prod.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Current stock: ${SmsHelper.formatQuantity(prod.stock)} ${prod.unit}" +
                                        if (prod.isPerishable) " • ${strings.perishableLabel}" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = { selectedProduct = null },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("add_stock_change_product_button")
                            ) {
                                Text("Change")
                            }
                        }
                    }

                    // Quantity field (pre-filled with last added quantity)
                    val rememberedQty = lastAddedQtyByProduct[prod.id]
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = {
                            qtyText = it.filter { c -> c.isDigit() || c == '.' }
                            errorMsg = null
                        },
                        label = { Text("${strings.batchQuantityLabel} (${prod.unit}) *") },
                        supportingText = rememberedQty?.let { lastQty ->
                            {
                                Text("${strings.lastAddedQtyHint}: ${SmsHelper.formatQuantity(lastQty)} ${prod.unit}")
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_stock_qty_input")
                    )

                    // Expiry Date section: required for perishable, single null-expiry batch for non-perishable
                    if (prod.isPerishable) {
                        ExpiryDateSelectorRow(
                            expiryDateEpochMs = expiryDateEpochMs,
                            isRequired = true,
                            strings = strings,
                            onExpiryChange = { newMs ->
                                expiryDateEpochMs = newMs
                                warningConfirmed = false
                                errorMsg = null
                            },
                            testTagPrefix = "add_stock_expiry"
                        )

                        ExpiryWarningConfirmationCard(
                            warning = expiryWarning,
                            confirmed = warningConfirmed,
                            onConfirmedChange = {
                                warningConfirmed = it
                                errorMsg = null
                            },
                            strings = strings,
                            testTagPrefix = "add_stock_expiry_warning"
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

                    // Optional cost per unit
                    OutlinedTextField(
                        value = costText,
                        onValueChange = { costText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("${strings.costPerUnitOptionalLabel} ($currencyCode)") },
                        placeholder = {
                            if (prod.cost > 0.0) {
                                Text(SupportedLocales.formatMoney(prod.cost, currencyCode))
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_stock_cost_input")
                    )
                }

                if (errorMsg != null) {
                    Text(
                        text = errorMsg!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = DangerRed
                    )
                }
            }
        },
        confirmButton = {
            val prod = selectedProduct
            val parsedQty = qtyText.toDoubleOrNull() ?: 0.0
            val expiryValid = prod != null && (!prod.isPerishable || expiryDateEpochMs != null)
            val warningSatisfied = !expiryWarning.hasWarning || warningConfirmed
            Button(
                onClick = {
                    if (prod == null) {
                        errorMsg = strings.selectProductPrompt
                        return@Button
                    }
                    if (parsedQty <= BatchManager.EPSILON) {
                        errorMsg = "Enter a quantity greater than zero"
                        return@Button
                    }
                    if (prod.isPerishable && expiryDateEpochMs == null) {
                        errorMsg = strings.expiryDateRequiredError
                        return@Button
                    }
                    if (expiryWarning.hasWarning && !warningConfirmed) {
                        errorMsg = strings.expiryWarningConfirmCheckbox
                        return@Button
                    }
                    val parsedCost = costText.trim().takeIf { it.isNotBlank() }?.toDoubleOrNull()?.coerceAtLeast(0.0)
                    onConfirm(
                        prod.id,
                        parsedQty,
                        if (prod.isPerishable) expiryDateEpochMs else null,
                        parsedCost
                    )
                },
                enabled = prod != null && parsedQty > BatchManager.EPSILON && expiryValid && warningSatisfied,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("add_stock_confirm_button")
            ) {
                Text(strings.addStockButton)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )

    if (showScanner) {
        CameraBarcodeScannerDialog(
            products = products,
            unmatchedBarcode = null,
            captureOnly = true,
            onDismiss = { showScanner = false },
            onCodeSubmitted = { code ->
                showScanner = false
                val matched = products.firstOrNull {
                    it.barcode.equals(code, ignoreCase = true) || it.sku.equals(code, ignoreCase = true)
                }
                if (matched != null) {
                    selectedProduct = matched
                    searchQuery = ""
                    errorMsg = null
                } else {
                    searchQuery = code
                    errorMsg = "No product found for barcode: $code"
                }
            },
            onLinkBarcodeToProduct = { _, _ -> showScanner = false }
        )
    }
}

/**
 * Dialog to edit an existing batch's quantity and/or expiry date.
 * Writes a StockLogEntity entry and respects Manager Approval when requireApprovalStockAdjust is enabled.
 */
@Composable
fun EditBatchDialog(
    product: ProductEntity,
    batch: BatchEntity,
    productBatches: List<BatchEntity>,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onConfirm: (batchId: String, newQty: Double, newExpiryMs: Long?, reason: String) -> Unit
) {
    var qtyText by remember(batch.id) { mutableStateOf(SmsHelper.formatQuantity(batch.quantity)) }
    var expiryDateEpochMs by remember(batch.id) { mutableStateOf(batch.expiryDateEpochMs) }
    var reasonText by remember(batch.id) { mutableStateOf("Edit batch") }
    var warningConfirmed by remember(batch.id) { mutableStateOf(false) }
    var errorMsg by remember(batch.id) { mutableStateOf<String?>(null) }

    val expiryChanged = !BatchManager.isSameExpiryDate(expiryDateEpochMs, batch.expiryDateEpochMs)
    val expiryWarning = remember(expiryDateEpochMs, productBatches, product.isPerishable, expiryChanged) {
        if (product.isPerishable && expiryChanged) {
            BatchManager.evaluateExpiryWarning(
                newExpiryMs = expiryDateEpochMs,
                existingBatches = productBatches,
                excludeBatchId = batch.id
            )
        } else {
            com.example.util.ExpiryDateWarning()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(
                    text = strings.editBatchTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = product.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = qtyText,
                    onValueChange = {
                        qtyText = it.filter { c -> c.isDigit() || c == '.' }
                        errorMsg = null
                    },
                    label = { Text("${strings.batchQuantityLabel} (${product.unit})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_batch_qty_input")
                )

                if (product.isPerishable) {
                    ExpiryDateSelectorRow(
                        expiryDateEpochMs = expiryDateEpochMs,
                        isRequired = true,
                        strings = strings,
                        onExpiryChange = { newMs ->
                            expiryDateEpochMs = newMs
                            warningConfirmed = false
                            errorMsg = null
                        },
                        testTagPrefix = "edit_batch_expiry"
                    )
                    ExpiryWarningConfirmationCard(
                        warning = expiryWarning,
                        confirmed = warningConfirmed,
                        onConfirmedChange = {
                            warningConfirmed = it
                            errorMsg = null
                        },
                        strings = strings,
                        testTagPrefix = "edit_batch_expiry_warning"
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

                OutlinedTextField(
                    value = reasonText,
                    onValueChange = { reasonText = it },
                    label = { Text("Reason") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_batch_reason_input")
                )

                if (errorMsg != null) {
                    Text(
                        text = errorMsg!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = DangerRed
                    )
                }
            }
        },
        confirmButton = {
            val parsedQty = qtyText.toDoubleOrNull()
            val expiryValid = !product.isPerishable || expiryDateEpochMs != null
            val warningSatisfied = !expiryWarning.hasWarning || warningConfirmed
            Button(
                onClick = {
                    if (parsedQty == null || parsedQty < 0.0) {
                        errorMsg = "Enter a valid quantity (0 or greater)"
                        return@Button
                    }
                    if (product.isPerishable && expiryDateEpochMs == null) {
                        errorMsg = strings.expiryDateRequiredError
                        return@Button
                    }
                    if (expiryWarning.hasWarning && !warningConfirmed) {
                        errorMsg = strings.expiryWarningConfirmCheckbox
                        return@Button
                    }
                    onConfirm(
                        batch.id,
                        parsedQty,
                        if (product.isPerishable) expiryDateEpochMs else null,
                        reasonText.trim().ifBlank { "Edit batch" }
                    )
                },
                enabled = parsedQty != null && parsedQty >= 0.0 && expiryValid && warningSatisfied,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("edit_batch_confirm_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel")
            }
        }
    )
}
