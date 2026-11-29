package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.PosCalculations
import com.example.data.model.RestockShareLine
import com.example.data.model.RestockUrgency
import com.example.data.model.SmartRestockEngine
import com.example.data.model.SmartRestockItem
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.InfoBlue
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val WhatsAppGreen = Color(0xFF16A34A)
private val CriticalOrange = Color(0xFFEA580C)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun RestockListScreen(
    products: List<ProductEntity>,
    sales: List<SaleEntity>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    isAdmin: Boolean,
    onBack: () -> Unit,
    onApplyRestock: (productId: String, quantity: Double, reason: String, expiryDateEpochMs: Long?) -> Unit,
    onStatusMessage: (String) -> Unit
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    var lookbackDays by remember { mutableIntStateOf(SmartRestockEngine.DEFAULT_LOOKBACK_DAYS) }
    var targetCoverDays by remember { mutableIntStateOf(SmartRestockEngine.DEFAULT_TARGET_COVER_DAYS) }
    var selectedUrgencyFilter by remember { mutableStateOf<RestockUrgency?>(null) }
    var showHealthyItems by remember { mutableStateOf(false) }
    var includeCostInShare by remember { mutableStateOf(false) }
    var confirmingRestockItem by remember { mutableStateOf<Pair<SmartRestockItem, Double>?>(null) }

    val report = remember(products, sales, lookbackDays, targetCoverDays) {
        SmartRestockEngine.computeRestockReport(
            products = products,
            sales = sales,
            lookbackDays = lookbackDays,
            targetCoverDays = targetCoverDays
        )
    }

    // Track user-selected product IDs and custom edited order quantities
    val selectedIds = remember { mutableStateMapOf<String, Boolean>() }
    val customOrderQtys = remember { mutableStateMapOf<String, Double>() }

    // Initialize selection & default order quantities when report updates
    LaunchedEffect(report) {
        val currentProductIds = report.items.map { it.product.id }.toSet()
        selectedIds.keys.retainAll(currentProductIds)
        customOrderQtys.keys.retainAll(currentProductIds)

        for (item in report.items) {
            if (item.product.id !in selectedIds) {
                selectedIds[item.product.id] = item.urgency != RestockUrgency.HEALTHY
            }
            if (item.product.id !in customOrderQtys) {
                customOrderQtys[item.product.id] = if (item.suggestedOrderQty > 0.0) item.suggestedOrderQty else 5.0
            }
        }
    }

    // Reset custom quantities when user changes lookback or target cover days
    LaunchedEffect(lookbackDays, targetCoverDays) {
        for (item in report.items) {
            customOrderQtys[item.product.id] = if (item.suggestedOrderQty > 0.0) item.suggestedOrderQty else 5.0
        }
    }

    val visibleItems = remember(report, selectedUrgencyFilter, showHealthyItems) {
        when {
            selectedUrgencyFilter != null -> report.items.filter { it.urgency == selectedUrgencyFilter }
            showHealthyItems -> report.items
            else -> report.urgentItems
        }
    }

    val shareLines = remember(report, selectedIds.toMap(), customOrderQtys.toMap()) {
        report.items.mapNotNull { item ->
            val checked = selectedIds[item.product.id] ?: (item.urgency != RestockUrgency.HEALTHY)
            if (!checked) return@mapNotNull null
            val qty = (customOrderQtys[item.product.id] ?: item.suggestedOrderQty).coerceAtLeast(0.0)
            if (qty <= 0.0) return@mapNotNull null
            RestockShareLine(
                productName = item.product.name,
                unit = item.product.unit,
                currentStock = item.product.stock,
                orderQty = qty,
                urgency = item.urgency,
                estimatedDaysUntilStockout = item.estimatedDaysUntilStockout,
                unitCost = item.product.cost
            )
        }
    }

    val shareableText = remember(shareLines, settings, strings, includeCostInShare, isAdmin) {
        SmartRestockEngine.buildShareableRestockText(
            storeName = settings.storeName,
            currencyCode = settings.currencyCode,
            lines = shareLines,
            strings = strings,
            includeEstimatedCost = isAdmin && includeCostInShare
        )
    }

    val totalSelectedCost = remember(shareLines) {
        PosCalculations.round2(shareLines.sumOf { it.unitCost.coerceAtLeast(0.0) * it.orderQty })
    }

    val onShareWhatsApp: () -> Unit = {
        if (shareLines.isEmpty()) {
            onStatusMessage("Select at least one item to share")
        } else {
            val outcome = shareRestockViaWhatsApp(context, shareableText, strings.restockList)
            if (outcome != null) onStatusMessage(outcome)
        }
    }

    val onShareSms: () -> Unit = {
        if (shareLines.isEmpty()) {
            onStatusMessage("Select at least one item to share")
        } else {
            val outcome = shareRestockViaSms(context, shareableText, strings.restockList)
            if (outcome != null) onStatusMessage(outcome)
        }
    }

    val onShareGeneric: () -> Unit = {
        if (shareLines.isEmpty()) {
            onStatusMessage("Select at least one item to share")
        } else {
            shareRestockViaSystemChooser(context, shareableText, strings.restockList)
        }
    }

    val onCopyText: () -> Unit = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(strings.restockList, shareableText))
        onStatusMessage("Restock list copied to clipboard")
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isTabletWide = maxWidth >= 840.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // Top Bar Header
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("restock_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = strings.restockList,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (report.urgentCount > 0) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = DangerRed.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = "${report.urgentCount}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = DangerRed,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "${strings.coverDaysLabel}: ${targetCoverDays}d • ${strings.avgDailySales} (${report.effectiveDaysUsed}d)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilterChip(
                        selected = showHealthyItems,
                        onClick = {
                            showHealthyItems = !showHealthyItems
                            if (selectedUrgencyFilter == RestockUrgency.HEALTHY && !showHealthyItems) {
                                selectedUrgencyFilter = null
                            }
                        },
                        label = {
                            Text(
                                text = "${strings.allCategories} (${report.items.size})",
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        modifier = Modifier.testTag("restock_show_all_chip")
                    )
                }
            }
            HorizontalDivider()

            if (isTabletWide) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Left Pane: Urgency KPIs + Controls + Grouped Restock Items
                    Column(
                        modifier = Modifier
                            .weight(1.35f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RestockUrgencySummaryBar(
                            outOfStockCount = report.outOfStockCount,
                            criticalCount = report.criticalCount,
                            soonCount = report.soonCount,
                            selectedFilter = selectedUrgencyFilter,
                            strings = strings,
                            onSelectFilter = { clicked ->
                                selectedUrgencyFilter = if (selectedUrgencyFilter == clicked) null else clicked
                            }
                        )
                        RestockControlsRow(
                            lookbackDays = lookbackDays,
                            targetCoverDays = targetCoverDays,
                            strings = strings,
                            onLookbackChange = { lookbackDays = it },
                            onCoverDaysChange = { targetCoverDays = it }
                        )
                        RestockGroupedList(
                            items = visibleItems,
                            selectedIds = selectedIds,
                            customOrderQtys = customOrderQtys,
                            currencyCode = settings.currencyCode,
                            strings = strings,
                            isAdmin = isAdmin,
                            onToggleItem = { id, checked -> selectedIds[id] = checked },
                            onToggleGroup = { groupItems, selectAll ->
                                groupItems.forEach { selectedIds[it.product.id] = selectAll }
                            },
                            onChangeQty = { id, newQty -> customOrderQtys[id] = newQty.coerceAtLeast(1.0) },
                            onQuickRestock = { item, qty -> confirmingRestockItem = item to qty },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Right Pane: Live Plain-Text Supplier Order Preview & Share Actions
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier
                            .weight(0.9f)
                            .fillMaxHeight()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        text = "${strings.restockList} (${shareLines.size})",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (isAdmin && totalSelectedCost > 0.0) {
                                        Text(
                                            text = "${strings.costLabel}: ~${SupportedLocales.formatMoney(totalSelectedCost, settings.currencyCode)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = onCopyText,
                                    modifier = Modifier.testTag("restock_copy_button")
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy")
                                }
                            }

                            if (isAdmin && totalSelectedCost > 0.0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = strings.costLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Switch(
                                        checked = includeCostInShare,
                                        onCheckedChange = { includeCostInShare = it }
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            ) {
                                Text(
                                    text = shareableText,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .padding(12.dp)
                                )
                            }

                            RestockShareButtonsRow(
                                selectedCount = shareLines.size,
                                strings = strings,
                                onShareWhatsApp = onShareWhatsApp,
                                onShareSms = onShareSms,
                                onShareGeneric = onShareGeneric
                            )
                        }
                    }
                }
            } else {
                // Phone Compact Layout
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RestockUrgencySummaryBar(
                        outOfStockCount = report.outOfStockCount,
                        criticalCount = report.criticalCount,
                        soonCount = report.soonCount,
                        selectedFilter = selectedUrgencyFilter,
                        strings = strings,
                        onSelectFilter = { clicked ->
                            selectedUrgencyFilter = if (selectedUrgencyFilter == clicked) null else clicked
                        }
                    )
                    RestockControlsRow(
                        lookbackDays = lookbackDays,
                        targetCoverDays = targetCoverDays,
                        strings = strings,
                        onLookbackChange = { lookbackDays = it },
                        onCoverDaysChange = { targetCoverDays = it }
                    )
                    RestockGroupedList(
                        items = visibleItems,
                        selectedIds = selectedIds,
                        customOrderQtys = customOrderQtys,
                        currencyCode = settings.currencyCode,
                        strings = strings,
                        isAdmin = isAdmin,
                        onToggleItem = { id, checked -> selectedIds[id] = checked },
                        onToggleGroup = { groupItems, selectAll ->
                            groupItems.forEach { selectedIds[it.product.id] = selectAll }
                        },
                        onChangeQty = { id, newQty -> customOrderQtys[id] = newQty.coerceAtLeast(1.0) },
                        onQuickRestock = { item, qty -> confirmingRestockItem = item to qty },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Pinned Bottom Share Bar for Phone
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${shareLines.size} selected",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (isAdmin && totalSelectedCost > 0.0) {
                                    Text(
                                        text = "~${SupportedLocales.formatMoney(totalSelectedCost, settings.currencyCode)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                IconButton(
                                    onClick = onCopyText,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("restock_copy_button")
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        RestockShareButtonsRow(
                            selectedCount = shareLines.size,
                            strings = strings,
                            onShareWhatsApp = onShareWhatsApp,
                            onShareSms = onShareSms,
                            onShareGeneric = onShareGeneric
                        )
                    }
                }
            }
        }
    }

    confirmingRestockItem?.let { (item, initialQty) ->
        val fmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
        val utcFmt = remember {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
                isLenient = false
            }
        }
        var qtyText by remember(item.product.id, initialQty) {
            mutableStateOf(SmsHelper.formatQuantity(initialQty))
        }
        var expiryText by remember(item.product.id) { mutableStateOf("") }
        var showExpiryDatePicker by remember { mutableStateOf(false) }
        val parsedQty = qtyText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0

        AlertDialog(
            onDismissRequest = { confirmingRestockItem = null },
            title = { Text("${strings.markRestocked}: ${item.product.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Current stock: ${SmsHelper.formatQuantity(item.product.stock)} ${item.product.unit} • " +
                            "New stock: ${SmsHelper.formatQuantity(item.product.stock + parsedQty)} ${item.product.unit}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = qtyText,
                        onValueChange = { qtyText = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Quantity (${item.product.unit})") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("restock_dialog_qty_input")
                    )
                    OutlinedTextField(
                        value = expiryText,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(strings.batchExpiryDateLabel) },
                        placeholder = { Text("YYYY-MM-DD (${strings.noExpiryLabel})") },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (expiryText.isNotBlank()) {
                                    IconButton(onClick = { expiryText = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear expiry date")
                                    }
                                }
                                IconButton(
                                    onClick = { showExpiryDatePicker = true },
                                    modifier = Modifier.testTag("restock_dialog_expiry_picker_button")
                                ) {
                                    Icon(Icons.Default.CalendarMonth, contentDescription = "Pick expiry date")
                                }
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showExpiryDatePicker = true }
                            .testTag("restock_dialog_expiry_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (parsedQty > 0.0) {
                            val parsedExpiryMs = expiryText.trim().takeIf { it.isNotBlank() }?.let { raw ->
                                runCatching {
                                    fmt.isLenient = false
                                    fmt.parse(raw)?.time
                                }.getOrNull()
                            }
                            onApplyRestock(item.product.id, parsedQty, "Smart Restock", parsedExpiryMs)
                            confirmingRestockItem = null
                        }
                    },
                    enabled = parsedQty > 0.0,
                    modifier = Modifier.testTag("restock_confirm_apply_button")
                ) {
                    Text(strings.markRestocked)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRestockItem = null }) {
                    Text("Cancel")
                }
            }
        )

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
                            }
                            showExpiryDatePicker = false
                        }
                    ) { Text("OK") }
                },
                dismissButton = {
                    TextButton(onClick = { showExpiryDatePicker = false }) { Text("Cancel") }
                }
            ) {
                DatePicker(state = datePickerState)
            }
        }
    }
}

@Composable
private fun RestockUrgencySummaryBar(
    outOfStockCount: Int,
    criticalCount: Int,
    soonCount: Int,
    selectedFilter: RestockUrgency?,
    strings: AppStrings,
    onSelectFilter: (RestockUrgency) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        UrgencySummaryTile(
            label = strings.urgencyOutOfStock,
            count = outOfStockCount,
            accent = DangerRed,
            selected = selectedFilter == RestockUrgency.OUT_OF_STOCK,
            onClick = { onSelectFilter(RestockUrgency.OUT_OF_STOCK) },
            modifier = Modifier
                .weight(1f)
                .testTag("restock_filter_out_of_stock")
        )
        UrgencySummaryTile(
            label = strings.urgencyCritical,
            count = criticalCount,
            accent = CriticalOrange,
            selected = selectedFilter == RestockUrgency.CRITICAL,
            onClick = { onSelectFilter(RestockUrgency.CRITICAL) },
            modifier = Modifier
                .weight(1f)
                .testTag("restock_filter_critical")
        )
        UrgencySummaryTile(
            label = strings.urgencySoon,
            count = soonCount,
            accent = WarningAmber,
            selected = selectedFilter == RestockUrgency.SOON,
            onClick = { onSelectFilter(RestockUrgency.SOON) },
            modifier = Modifier
                .weight(1f)
                .testTag("restock_filter_soon")
        )
    }
}

@Composable
private fun UrgencySummaryTile(
    label: String,
    count: Int,
    accent: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) accent.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
        tonalElevation = if (selected) 2.dp else 1.dp,
        modifier = modifier
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(14.dp)
            )
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleLarge,
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.ExtraBold,
                color = if (count > 0) accent else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RestockControlsRow(
    lookbackDays: Int,
    targetCoverDays: Int,
    strings: AppStrings,
    onLookbackChange: (Int) -> Unit,
    onCoverDaysChange: (Int) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = "${strings.avgDailySales}:",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
        listOf(7, 14, 30).forEach { days ->
            FilterChip(
                selected = lookbackDays == days,
                onClick = { onLookbackChange(days) },
                label = { Text("${days}d", style = MaterialTheme.typography.labelSmall) }
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = "${strings.coverDaysLabel}:",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterVertically)
        )
        listOf(7, 14, 30).forEach { cover ->
            FilterChip(
                selected = targetCoverDays == cover,
                onClick = { onCoverDaysChange(cover) },
                label = { Text("${cover}d", style = MaterialTheme.typography.labelSmall) }
            )
        }
    }
}

@Composable
private fun RestockGroupedList(
    items: List<SmartRestockItem>,
    selectedIds: Map<String, Boolean>,
    customOrderQtys: Map<String, Double>,
    currencyCode: String,
    strings: AppStrings,
    isAdmin: Boolean,
    onToggleItem: (String, Boolean) -> Unit,
    onToggleGroup: (List<SmartRestockItem>, Boolean) -> Unit,
    onChangeQty: (String, Double) -> Unit,
    onQuickRestock: (SmartRestockItem, Double) -> Unit,
    modifier: Modifier = Modifier
) {
    if (items.isEmpty()) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = SuccessGreen,
                    modifier = Modifier.size(52.dp)
                )
                Text(
                    text = strings.noRestockNeeded,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        return
    }

    val grouped = remember(items) {
        RestockUrgency.entries.mapNotNull { urgency ->
            val group = items.filter { it.urgency == urgency }
            if (group.isEmpty()) null else urgency to group
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        grouped.forEach { (urgency, groupItems) ->
            val accent = urgencyColor(urgency)
            val title = urgencyTitle(urgency, strings)
            val allChecked = groupItems.all { selectedIds[it.product.id] == true }

            item(key = "header_${urgency.name}") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                        Text(
                            text = "$title (${groupItems.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = accent
                        )
                    }
                    TextButton(
                        onClick = { onToggleGroup(groupItems, !allChecked) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (allChecked) "Unselect" else "Select all",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            items(groupItems, key = { it.product.id }) { item ->
                val checked = selectedIds[item.product.id] ?: (item.urgency != RestockUrgency.HEALTHY)
                val orderQty = customOrderQtys[item.product.id] ?: item.suggestedOrderQty.coerceAtLeast(1.0)
                RestockProductCard(
                    item = item,
                    checked = checked,
                    orderQty = orderQty,
                    currencyCode = currencyCode,
                    strings = strings,
                    isAdmin = isAdmin,
                    onToggleChecked = { onToggleItem(item.product.id, it) },
                    onChangeQty = { onChangeQty(item.product.id, it) },
                    onQuickRestock = { onQuickRestock(item, orderQty) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RestockProductCard(
    item: SmartRestockItem,
    checked: Boolean,
    orderQty: Double,
    currencyCode: String,
    strings: AppStrings,
    isAdmin: Boolean,
    onToggleChecked: (Boolean) -> Unit,
    onChangeQty: (Double) -> Unit,
    onQuickRestock: () -> Unit
) {
    val accent = urgencyColor(item.urgency)
    val product = item.product
    val step = if (orderQty >= 20.0) 5.0 else 1.0

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (checked) accent.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(16.dp)
            )
            .testTag("restock_card_${product.id}")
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
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = onToggleChecked,
                    modifier = Modifier.testTag("restock_checkbox_${product.id}")
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = product.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${product.category} • Stock: ${SmsHelper.formatQuantity(product.stock)} ${product.unit} (min ${SmsHelper.formatQuantity(product.minStock)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Metrics Chips Row (Daily Velocity + Est Days Until Stockout + Admin Est Cost)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val daysText = when {
                    product.stock <= 0.0 -> strings.urgencyOutOfStock
                    item.estimatedDaysUntilStockout != null -> {
                        val dFmt = String.format(Locale.US, "%.1f", item.estimatedDaysUntilStockout)
                        "~$dFmt ${strings.daysLeft}"
                    }
                    else -> strings.noRecentSales
                }
                Surface(shape = RoundedCornerShape(8.dp), color = accent.copy(alpha = 0.14f)) {
                    Text(
                        text = daysText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                val velocityText = if (item.avgDailySales > 0.0) {
                    "${strings.avgDailySales}: ${String.format(Locale.US, "%.1f", item.avgDailySales)} ${product.unit}"
                } else {
                    "${strings.avgDailySales}: 0"
                }
                Surface(shape = RoundedCornerShape(8.dp), color = InfoBlue.copy(alpha = 0.12f)) {
                    Text(
                        text = velocityText,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        color = InfoBlue,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                if (isAdmin && product.cost > 0.0) {
                    val estCost = PosCalculations.round2(product.cost * orderQty)
                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                        Text(
                            text = "${strings.costLabel}: ~${SupportedLocales.formatMoney(estCost, currencyCode)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            HorizontalDivider()

            // Bottom Row: Suggested Order Stepper + 1-Tap Restock Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "${strings.suggestedOrder}:",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(
                        onClick = { onChangeQty((orderQty - step).coerceAtLeast(1.0)) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("restock_qty_minus_${product.id}")
                    ) {
                        Icon(Icons.Default.Remove, contentDescription = "Decrease order quantity")
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = "${SmsHelper.formatQuantity(orderQty)} ${product.unit}",
                            style = MaterialTheme.typography.labelLarge,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                    IconButton(
                        onClick = { onChangeQty(orderQty + step) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("restock_qty_plus_${product.id}")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Increase order quantity")
                    }
                }

                OutlinedButton(
                    onClick = onQuickRestock,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("restock_apply_btn_${product.id}")
                ) {
                    Icon(Icons.Default.AddShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(strings.markRestocked, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun RestockShareButtonsRow(
    selectedCount: Int,
    strings: AppStrings,
    onShareWhatsApp: () -> Unit,
    onShareSms: () -> Unit,
    onShareGeneric: () -> Unit
) {
    val enabled = selectedCount > 0
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onShareWhatsApp,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = WhatsAppGreen),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1.2f)
                .testTag("restock_share_whatsapp_button")
        ) {
            Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(strings.shareWhatsApp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Button(
            onClick = onShareSms,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = InfoBlue),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(1f)
                .testTag("restock_share_sms_button")
        ) {
            Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(strings.shareSms, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(
            onClick = onShareGeneric,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .weight(0.95f)
                .testTag("restock_share_generic_button")
        ) {
            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(strings.shareText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun urgencyColor(urgency: RestockUrgency): Color = when (urgency) {
    RestockUrgency.OUT_OF_STOCK -> DangerRed
    RestockUrgency.CRITICAL -> CriticalOrange
    RestockUrgency.SOON -> WarningAmber
    RestockUrgency.HEALTHY -> SuccessGreen
}

private fun urgencyTitle(urgency: RestockUrgency, strings: AppStrings): String = when (urgency) {
    RestockUrgency.OUT_OF_STOCK -> strings.urgencyOutOfStock
    RestockUrgency.CRITICAL -> strings.urgencyCritical
    RestockUrgency.SOON -> strings.urgencySoon
    RestockUrgency.HEALTHY -> strings.urgencyHealthy
}

private fun shareRestockViaWhatsApp(context: Context, text: String, chooserTitle: String): String? {
    val packages = listOf("com.whatsapp", "com.whatsapp.w4b")
    for (pkg in packages) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            setPackage(pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            return null
        } catch (_: ActivityNotFoundException) {
            // Try next package
        }
    }
    // Graceful fallback if WhatsApp is not installed
    shareRestockViaSystemChooser(context, text, chooserTitle)
    return "WhatsApp not installed — opened share menu"
}

private fun shareRestockViaSms(context: Context, text: String, chooserTitle: String): String? {
    val intent = Intent(Intent.ACTION_SENDTO).apply {
        data = Uri.parse("smsto:")
        putExtra("sms_body", text)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        shareRestockViaSystemChooser(context, text, chooserTitle)
        "No SMS app found — opened share menu"
    }
}

private fun shareRestockViaSystemChooser(context: Context, text: String, chooserTitle: String) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, chooserTitle)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(chooser)
    } catch (_: Exception) {
        // Ignore on devices without share handlers
    }
}
