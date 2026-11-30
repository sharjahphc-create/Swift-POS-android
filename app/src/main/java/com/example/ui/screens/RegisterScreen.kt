package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.ShoppingCartCheckout
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.BatchEntity
import com.example.data.local.HeldOrderEntity
import com.example.data.local.ProductEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CartItem
import com.example.data.model.CartTotals
import com.example.data.model.DiscountType
import com.example.data.model.PosCalculations
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.BatchManager
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RegisterScreen(
    products: List<ProductEntity>,
    cartItems: List<CartItem>,
    cartTotals: CartTotals,
    orderDiscountType: DiscountType,
    orderDiscountValue: Double,
    heldOrders: List<HeldOrderEntity>,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onAddProduct: (ProductEntity) -> Unit,
    onUpdateQty: (String, Double) -> Unit,
    onRemoveItem: (String) -> Unit,
    onUpdateItemDiscount: (String, DiscountType, Double) -> Unit,
    onSetOrderDiscount: (DiscountType, Double) -> Unit,
    onClearCart: () -> Unit,
    onHoldOrder: (String) -> Unit,
    onResumeHeldOrder: (HeldOrderEntity) -> Unit,
    onDeleteHeldOrder: (String) -> Unit,
    onOpenScanner: () -> Unit,
    onBarcodeWedgeScanned: (String) -> Unit,
    onOpenCheckout: () -> Unit,
    batches: List<BatchEntity> = emptyList()
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("ALL") }
    var showMobileCartSheet by remember { mutableStateOf(false) }
    var showHeldOrdersDialog by remember { mutableStateOf(false) }
    var showHoldLabelDialog by remember { mutableStateOf(false) }
    var editingItemDiscount by remember { mutableStateOf<CartItem?>(null) }
    var editingItemQuantity by remember { mutableStateOf<CartItem?>(null) }
    var showOrderDiscountDialog by remember { mutableStateOf(false) }

    val batchesByProduct = remember(batches) { batches.groupBy { it.productId } }

    // HID USB/Bluetooth Keyboard Wedge Barcode Scanner Buffer
    var hidBuffer by remember { mutableStateOf("") }
    var lastHidKeyTimeMs by remember { mutableStateOf(0L) }

    // Hardware back closes cart sheet first instead of leaving register
    BackHandler(enabled = showMobileCartSheet) {
        showMobileCartSheet = false
    }

    val categories = remember(products) {
        listOf("ALL") + products.map { it.category }.distinct().sorted()
    }

    val filteredProducts = remember(products, searchQuery, selectedCategory) {
        val q = searchQuery.trim().lowercase(Locale.US)
        products.filter { p ->
            val catOk = selectedCategory == "ALL" || p.category == selectedCategory
            val qOk = q.isEmpty() ||
                p.name.lowercase(Locale.US).contains(q) ||
                p.sku.lowercase(Locale.US).contains(q) ||
                p.barcode.lowercase(Locale.US).contains(q)
            catOk && qOk
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown) {
                    val now = System.currentTimeMillis()
                    if (keyEvent.key == Key.Enter || keyEvent.key == Key.NumPadEnter) {
                        if (hidBuffer.length >= 4 && (now - lastHidKeyTimeMs) < 350L) {
                            val code = hidBuffer
                            hidBuffer = ""
                            onBarcodeWedgeScanned(code)
                            return@onPreviewKeyEvent true
                        }
                        hidBuffer = ""
                    } else {
                        val cp = keyEvent.utf16CodePoint
                        if (cp in 32..126) {
                            if (now - lastHidKeyTimeMs > 250L) {
                                hidBuffer = ""
                            }
                            hidBuffer += cp.toChar()
                            lastHidKeyTimeMs = now
                        }
                    }
                }
                false
            }
    ) {
        val isTabletWide = maxWidth >= 840.dp
        val gridColumns = when {
            maxWidth >= 1100.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }

        Row(modifier = Modifier.fillMaxSize()) {
            // Left / Main Catalog Pane
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    // Search + Barcode Scanner + Held Orders bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    strings.searchProductsHint,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Search") },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Default.Clear, contentDescription = "Clear search")
                                    }
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val trimmed = searchQuery.trim()
                                    val exact = products.firstOrNull {
                                        it.barcode.equals(trimmed, ignoreCase = true) ||
                                            it.sku.equals(trimmed, ignoreCase = true)
                                    }
                                    if (exact != null) {
                                        onAddProduct(exact)
                                        searchQuery = ""
                                    }
                                }
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("register_search_input")
                        )

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .size(52.dp)
                                .clickable(onClick = onOpenScanner)
                                .testTag("open_barcode_scanner_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.QrCodeScanner,
                                    contentDescription = strings.scanBarcode,
                                    tint = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .size(52.dp)
                                .clickable { showHeldOrdersDialog = true }
                                .testTag("open_held_orders_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                BadgedBox(
                                    badge = {
                                        if (heldOrders.isNotEmpty()) {
                                            Badge { Text(heldOrders.size.toString()) }
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PauseCircleOutline,
                                        contentDescription = strings.heldOrders,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))

                    // Category Filter Row
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(categories) { category ->
                            FilterChip(
                                selected = selectedCategory == category,
                                onClick = { selectedCategory = category },
                                label = {
                                    Text(
                                        if (category == "ALL") strings.allCategories else category,
                                        maxLines = 1
                                    )
                                }
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Product Grid
                    if (filteredProducts.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    Icons.Default.ShoppingBag,
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                )
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    "No matching products",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(gridColumns),
                            contentPadding = PaddingValues(
                                top = 4.dp,
                                bottom = if (!isTabletWide && cartItems.isNotEmpty()) 92.dp else 16.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            items(filteredProducts, key = { it.id }) { product ->
                                val inCartQty = cartItems.filter { it.productId == product.id }.sumOf { it.quantity }
                                val prodBatches = batchesByProduct[product.id].orEmpty()
                                val availableStock = BatchManager.availableStock(product, prodBatches)
                                ProductRegisterCard(
                                    product = product,
                                    availableStock = availableStock,
                                    allowSellOutOfStock = settings.allowSellOutOfStock,
                                    inCartQty = inCartQty,
                                    currencyCode = settings.currencyCode,
                                    strings = strings,
                                    onClick = { onAddProduct(product) }
                                )
                            }
                        }
                    }
                }

                // Floating Mobile Bottom Cart Bar
                if (!isTabletWide && cartItems.isNotEmpty() && !showMobileCartSheet) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.primary,
                        shadowElevation = 10.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .clickable { showMobileCartSheet = true }
                            .testTag("mobile_cart_summary_bar")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(SuccessGreen)
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "${cartTotals.totalItemCount}",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Column {
                                    Text(
                                        text = strings.cartTitle,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                                    )
                                    Text(
                                        text = SupportedLocales.formatMoney(cartTotals.grandTotal, settings.currencyCode),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = strings.checkout,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = SuccessGreen,
                                    fontWeight = FontWeight.Bold
                                )
                                Icon(
                                    imageVector = Icons.Default.ShoppingCartCheckout,
                                    contentDescription = null,
                                    tint = SuccessGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Permanent Side Cart Panel on Wide Tablets
            if (isTabletWide) {
                Surface(
                    modifier = Modifier
                        .width(380.dp)
                        .fillMaxHeight(),
                    tonalElevation = 2.dp,
                    shadowElevation = 4.dp
                ) {
                    CartPanelContent(
                        cartItems = cartItems,
                        cartTotals = cartTotals,
                        orderDiscountType = orderDiscountType,
                        orderDiscountValue = orderDiscountValue,
                        settings = settings,
                        strings = strings,
                        showAddMoreButton = false,
                        onAddMoreItems = {},
                        onUpdateQty = onUpdateQty,
                        onEditItemQuantity = { editingItemQuantity = it },
                        onRemoveItem = onRemoveItem,
                        onEditItemDiscount = { editingItemDiscount = it },
                        onEditOrderDiscount = { showOrderDiscountDialog = true },
                        onClearCart = onClearCart,
                        onHoldOrder = { showHoldLabelDialog = true },
                        onCheckout = onOpenCheckout
                    )
                }
            }
        }

        // Mobile Bottom Cart Sheet with Tap-Empty-Space / Backdrop / Drag-Bar Return to Register
        if (!isTabletWide) {
            AnimatedVisibility(
                visible = showMobileCartSheet,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.52f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            // Tapping empty space / backdrop returns to Register to add more items
                            showMobileCartSheet = false
                        }
                        .testTag("mobile_cart_backdrop")
                ) {
                    AnimatedVisibility(
                        visible = showMobileCartSheet,
                        enter = slideInVertically { it },
                        exit = slideOutVertically { it },
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                            color = MaterialTheme.colorScheme.surface,
                            shadowElevation = 16.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = this@BoxWithConstraints.maxHeight * 0.86f)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    // Consume clicks inside the sheet body so only backdrop/drag-bar/empty-area dismisses
                                }
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                // Tappable Drag Bar to return to Register
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showMobileCartSheet = false }
                                        .padding(top = 10.dp, bottom = 6.dp)
                                        .testTag("mobile_cart_drag_bar"),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(44.dp)
                                            .height(5.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(MaterialTheme.colorScheme.outline)
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = strings.tapEmptyToReturn,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                CartPanelContent(
                                    cartItems = cartItems,
                                    cartTotals = cartTotals,
                                    orderDiscountType = orderDiscountType,
                                    orderDiscountValue = orderDiscountValue,
                                    settings = settings,
                                    strings = strings,
                                    showAddMoreButton = true,
                                    onAddMoreItems = { showMobileCartSheet = false },
                                    onUpdateQty = onUpdateQty,
                                    onEditItemQuantity = { editingItemQuantity = it },
                                    onRemoveItem = onRemoveItem,
                                    onEditItemDiscount = { editingItemDiscount = it },
                                    onEditOrderDiscount = { showOrderDiscountDialog = true },
                                    onClearCart = {
                                        onClearCart()
                                        showMobileCartSheet = false
                                    },
                                    onHoldOrder = { showHoldLabelDialog = true },
                                    onCheckout = {
                                        showMobileCartSheet = false
                                        onOpenCheckout()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Hold Order Label Dialog
    if (showHoldLabelDialog) {
        var label by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showHoldLabelDialog = false },
            title = { Text("Hold Current Order") },
            text = {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Order Reference / Customer Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onHoldOrder(label)
                    showHoldLabelDialog = false
                    showMobileCartSheet = false
                }) { Text("Hold") }
            },
            dismissButton = {
                TextButton(onClick = { showHoldLabelDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Resume Held Orders Dialog
    if (showHeldOrdersDialog) {
        val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
        AlertDialog(
            onDismissRequest = { showHeldOrdersDialog = false },
            title = { Text("${strings.heldOrders} (${heldOrders.size})") },
            text = {
                if (heldOrders.isEmpty()) {
                    Text(
                        "No held orders right now.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(heldOrders, key = { it.id }) { order ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(order.label, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            "Held at ${timeFmt.format(Date(order.createdAtMs))}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row {
                                        IconButton(onClick = {
                                            onResumeHeldOrder(order)
                                            showHeldOrdersDialog = false
                                        }) {
                                            Icon(Icons.Default.Restore, contentDescription = "Resume", tint = SuccessGreen)
                                        }
                                        IconButton(onClick = {
                                            showHeldOrdersDialog = false
                                            onDeleteHeldOrder(order.id)
                                        }) {
                                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = DangerRed)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHeldOrdersDialog = false }) { Text("Close") }
            }
        )
    }

    // Line-Item Discount Dialog
    editingItemDiscount?.let { item ->
        DiscountEditorDialog(
            title = "Discount: ${item.name}",
            initialType = item.discountType,
            initialValue = item.discountValue,
            currencyCode = settings.currencyCode,
            onDismiss = { editingItemDiscount = null },
            onSave = { type, value ->
                onUpdateItemDiscount(item.lineKey, type, value)
                editingItemDiscount = null
            }
        )
    }

    // Line-Item Decimal Quantity Dialog (supports weighted items like kg/L)
    editingItemQuantity?.let { item ->
        QuantityEditorDialog(
            item = item,
            strings = strings,
            onDismiss = { editingItemQuantity = null },
            onSave = { qty ->
                onUpdateQty(item.lineKey, qty)
                editingItemQuantity = null
            }
        )
    }

    // Order-Level Discount Dialog
    if (showOrderDiscountDialog) {
        DiscountEditorDialog(
            title = "Order-Level Discount",
            initialType = orderDiscountType,
            initialValue = orderDiscountValue,
            currencyCode = settings.currencyCode,
            onDismiss = { showOrderDiscountDialog = false },
            onSave = { type, value ->
                onSetOrderDiscount(type, value)
                showOrderDiscountDialog = false
            }
        )
    }
}

@Composable
private fun ProductRegisterCard(
    product: ProductEntity,
    availableStock: Double,
    allowSellOutOfStock: Boolean,
    inCartQty: Double,
    currencyCode: String,
    strings: AppStrings,
    onClick: () -> Unit
) {
    val now = System.currentTimeMillis()
    val isOutOfStock = availableStock <= BatchManager.EPSILON
    val isDisabledOutOfStock = isOutOfStock && !allowSellOutOfStock
    val isExpired = PosCalculations.isExpired(product.expiryDateEpochMs, now)
    val isExpiringSoon = !isExpired && PosCalculations.isExpiringWithin30Days(product.expiryDateEpochMs, now)
    val isLowStock = availableStock <= product.minStock

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isDisabledOutOfStock) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        tonalElevation = if (isDisabledOutOfStock) 0.dp else 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (!isDisabledOutOfStock && inCartQty > 0) 2.dp else 1.dp,
                color = when {
                    isDisabledOutOfStock -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    inCartQty > 0 -> SuccessGreen
                    isOutOfStock -> DangerRed.copy(alpha = 0.6f)
                    isExpired -> DangerRed.copy(alpha = 0.6f)
                    else -> MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(enabled = !isDisabledOutOfStock, onClick = onClick)
            .testTag("product_card_${product.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.alpha(if (isDisabledOutOfStock) 0.55f else 1f)
                ) {
                    Text(
                        text = product.unit,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        maxLines = 1
                    )
                }

                if (isDisabledOutOfStock) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        modifier = Modifier.testTag("out_of_stock_label_${product.id}")
                    ) {
                        Text(
                            text = strings.outOfStockLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1
                        )
                    }
                } else if (inCartQty > 0) {
                    Surface(
                        shape = CircleShape,
                        color = SuccessGreen
                    ) {
                        Text(
                            text = "x${SmsHelper.formatQuantity(inCartQty)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                } else if (isOutOfStock) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = DangerRed.copy(alpha = 0.16f),
                        modifier = Modifier.testTag("out_of_stock_badge_${product.id}")
                    ) {
                        Text(
                            text = strings.outOfStockLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = DangerRed,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            maxLines = 1
                        )
                    }
                } else if (isExpired) {
                    Surface(shape = RoundedCornerShape(6.dp), color = DangerRed.copy(alpha = 0.16f)) {
                        Text(
                            text = strings.expired,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = DangerRed,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                } else if (isExpiringSoon) {
                    val days = PosCalculations.daysUntilExpiry(product.expiryDateEpochMs!!, now)
                    Surface(shape = RoundedCornerShape(6.dp), color = WarningAmber.copy(alpha = 0.16f)) {
                        Text(
                            text = "${days}d exp",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = WarningAmber,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            val thumbBmp = remember(product.photoBase64) {
                product.photoBase64?.let { com.example.util.QrImageCodec.decodeBase64ToBitmap(it)?.asImageBitmap() }
            }
            if (thumbBmp != null) {
                Image(
                    bitmap = thumbBmp,
                    contentDescription = product.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .alpha(if (isDisabledOutOfStock) 0.35f else 1f)
                )
            }

            Text(
                text = product.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (isDisabledOutOfStock) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                minLines = 2
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = SupportedLocales.formatMoney(product.price, currencyCode),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = if (isDisabledOutOfStock) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (isOutOfStock) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (isDisabledOutOfStock) {
                            Color.Transparent
                        } else {
                            DangerRed.copy(alpha = 0.14f)
                        }
                    ) {
                        Text(
                            text = strings.outOfStockLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDisabledOutOfStock) {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            } else {
                                DangerRed
                            },
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(
                                horizontal = if (isDisabledOutOfStock) 0.dp else 5.dp,
                                vertical = if (isDisabledOutOfStock) 0.dp else 1.dp
                            ),
                            maxLines = 1
                        )
                    }
                } else {
                    Text(
                        text = "${SmsHelper.formatQuantity(availableStock)} left",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isLowStock) DangerRed else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (isLowStock) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun CartPanelContent(
    cartItems: List<CartItem>,
    cartTotals: CartTotals,
    orderDiscountType: DiscountType,
    orderDiscountValue: Double,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    showAddMoreButton: Boolean,
    onAddMoreItems: () -> Unit,
    onUpdateQty: (String, Double) -> Unit,
    onEditItemQuantity: (CartItem) -> Unit,
    onRemoveItem: (String) -> Unit,
    onEditItemDiscount: (CartItem) -> Unit,
    onEditOrderDiscount: () -> Unit,
    onClearCart: () -> Unit,
    onHoldOrder: () -> Unit,
    onCheckout: () -> Unit
) {
    val currency = settings.currencyCode
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        // Cart Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${strings.cartTitle} (${cartTotals.totalItemCount})",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showAddMoreButton) {
                    TextButton(
                        onClick = onAddMoreItems,
                        modifier = Modifier.testTag("cart_add_more_items_button")
                    ) {
                        Icon(Icons.Default.AddShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.addMoreItems)
                    }
                }
                if (cartItems.isNotEmpty()) {
                    IconButton(onClick = onClearCart) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Clear Cart", tint = DangerRed)
                    }
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

        if (cartItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .clickable(enabled = showAddMoreButton, onClick = onAddMoreItems),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(strings.emptyCartTitle, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        strings.emptyCartHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 310.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val cartDateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                items(cartItems, key = { it.lineKey }) { item ->
                    val isSplitProduct = cartItems.count { it.productId == item.productId } > 1
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${SupportedLocales.formatMoney(item.unitPrice, currency)} / ${item.unit}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (item.expiryDateEpochMs != null && (isSplitProduct || item.discountValue > 0.0)) {
                                        Text(
                                            text = "Exp: ${cartDateFmt.format(Date(item.expiryDateEpochMs))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = WarningAmber
                                        )
                                    }
                                }
                                Text(
                                    text = SupportedLocales.formatMoney(item.lineNet, currency),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Spacer(Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Qty stepper
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clickable { onUpdateQty(item.lineKey, item.quantity - 1.0) }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.Remove, contentDescription = "Decrease", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier
                                            .clickable { onEditItemQuantity(item) }
                                            .testTag("cart_qty_value_${item.lineKey}")
                                    ) {
                                        Text(
                                            text = "${SmsHelper.formatQuantity(item.quantity)} ${item.unit}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                        )
                                    }
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clickable { onUpdateQty(item.lineKey, item.quantity + 1.0) }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(Icons.Default.Add, contentDescription = "Increase", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    TextButton(
                                        onClick = { onEditItemDiscount(item) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Icon(Icons.Default.LocalOffer, contentDescription = null, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = if (item.lineDiscountAmount > 0.0) {
                                                "-${SupportedLocales.formatMoney(item.lineDiscountAmount, currency)}"
                                            } else {
                                                "Disc."
                                            },
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRemoveItem(item.lineKey) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Clear,
                                            contentDescription = "Remove item",
                                            tint = DangerRed,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            // Totals breakdown
            SummaryLine(strings.subtotal, SupportedLocales.formatMoney(cartTotals.grossSubtotal, currency))
            if (cartTotals.itemDiscountsTotal > 0.0) {
                SummaryLine("Item Discounts", "-${SupportedLocales.formatMoney(cartTotals.itemDiscountsTotal, currency)}", DangerRed)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onEditOrderDiscount)
                    .padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.LocalOffer, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
                    Text(
                        text = if (orderDiscountType == DiscountType.NONE) "Add Order Discount" else "Order Discount",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = if (cartTotals.orderDiscountAmount > 0.0) {
                        "-${SupportedLocales.formatMoney(cartTotals.orderDiscountAmount, currency)}"
                    } else {
                        "Edit"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = if (cartTotals.orderDiscountAmount > 0.0) DangerRed else MaterialTheme.colorScheme.secondary
                )
            }
            SummaryLine("${strings.vat} (${cartTotals.vatRate}%)", SupportedLocales.formatMoney(cartTotals.vatAmount, currency))
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(strings.total, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = SupportedLocales.formatMoney(cartTotals.grandTotal, currency),
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = SuccessGreen
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onHoldOrder,
                    modifier = Modifier
                        .weight(0.38f)
                        .height(48.dp)
                        .testTag("cart_hold_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(strings.holdOrder, maxLines = 1)
                }
                Button(
                    onClick = onCheckout,
                    modifier = Modifier
                        .weight(0.62f)
                        .height(48.dp)
                        .testTag("cart_checkout_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SuccessGreen,
                        contentColor = Color.White
                    )
                ) {
                    Icon(Icons.Default.ShoppingCartCheckout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(strings.checkout, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SummaryLine(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = JetBrainsMonoFontFamily, color = valueColor)
    }
}

@Composable
private fun DiscountEditorDialog(
    title: String,
    initialType: DiscountType,
    initialValue: Double,
    currencyCode: String,
    onDismiss: () -> Unit,
    onSave: (DiscountType, Double) -> Unit
) {
    var selectedType by remember {
        mutableStateOf(if (initialType == DiscountType.NONE) DiscountType.PERCENT else initialType)
    }
    var rawValue by remember {
        mutableStateOf(if (initialValue > 0.0) initialValue.toString() else "")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedType == DiscountType.PERCENT,
                        onClick = { selectedType = DiscountType.PERCENT },
                        label = { Text("Percent (%)") }
                    )
                    FilterChip(
                        selected = selectedType == DiscountType.FIXED,
                        onClick = { selectedType = DiscountType.FIXED },
                        label = { Text("Fixed ($currencyCode)") }
                    )
                }
                OutlinedTextField(
                    value = rawValue,
                    onValueChange = { rawValue = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text(if (selectedType == DiscountType.PERCENT) "Discount %" else "Discount Amount") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val parsed = rawValue.toDoubleOrNull() ?: 0.0
                if (parsed <= 0.0) onSave(DiscountType.NONE, 0.0)
                else onSave(selectedType, parsed)
            }) { Text("Apply") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { onSave(DiscountType.NONE, 0.0) }) { Text("Remove") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun QuantityEditorDialog(
    item: CartItem,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onSave: (Double) -> Unit
) {
    var rawQty by remember(item.lineKey, item.quantity) {
        mutableStateOf(SmsHelper.formatQuantity(item.quantity))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "${strings.editQuantityDialogTitle}: ${item.name}",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            OutlinedTextField(
                value = rawQty,
                onValueChange = { input ->
                    val filtered = input.filter { it.isDigit() || it == '.' }
                    if (filtered.count { it == '.' } <= 1) {
                        rawQty = filtered
                    }
                },
                label = { Text("${strings.batchQuantityLabel} (${item.unit})") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cart_qty_input")
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsed = rawQty.toDoubleOrNull() ?: 0.0
                    onSave(parsed)
                },
                modifier = Modifier.testTag("cart_qty_save_button")
            ) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
