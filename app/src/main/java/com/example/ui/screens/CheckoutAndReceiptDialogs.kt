package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CartItem
import com.example.data.model.CartTotals
import com.example.data.model.PaymentMethod
import com.example.data.model.RecentCreditCustomer
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.ui.theme.CreditPurple
import com.example.ui.theme.DangerRed
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.WarningAmber
import com.example.util.EscPosPrinter
import com.example.util.ExportHelper
import com.example.util.SmsHelper
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheckoutDialog(
    cartItems: List<CartItem>,
    cartTotals: CartTotals,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    recentCreditCustomers: List<RecentCreditCustomer>,
    onDismiss: () -> Unit,
    onConfirmCheckout: (
        paymentMethod: PaymentMethod,
        cashPaid: Double,
        cardPaid: Double,
        customerName: String?,
        customerPhone: String?,
        notes: String?,
        sendAutoSms: Boolean
    ) -> Unit
) {
    val context = LocalContext.current
    val currency = settings.currencyCode
    var paymentMethod by remember { mutableStateOf(PaymentMethod.CASH) }
    var cashInput by remember { mutableStateOf(String.format(Locale.US, "%.2f", cartTotals.grandTotal)) }
    var cardInput by remember { mutableStateOf("0.00") }
    var customerName by remember { mutableStateOf("") }
    var customerPhone by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var autoSendSms by remember { mutableStateOf(true) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Proceed with checkout either way (direct SMS if granted, smsto composer fallback if denied)
        onConfirmCheckout(
            paymentMethod,
            0.0,
            0.0,
            customerName.trim(),
            customerPhone.trim(),
            notes.trim().ifBlank { null },
            autoSendSms
        )
    }

    val previewReceiptNo = remember { "INV-${SimpleDateFormat("yyMMdd-HHmm", Locale.US).format(Date())}" }
    val smsPreviewText = remember(cartItems, cartTotals.grandTotal, settings) {
        SmsHelper.buildCreditNoticePreview(settings, previewReceiptNo, cartItems, cartTotals.grandTotal)
    }

    val parsedCash = cashInput.toDoubleOrNull() ?: 0.0
    val parsedCard = cardInput.toDoubleOrNull() ?: 0.0
    val cashChange = (parsedCash - cartTotals.grandTotal).coerceAtLeast(0.0)
    val splitRemaining = (cartTotals.grandTotal - parsedCash - parsedCard)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(strings.checkout, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = SupportedLocales.formatMoney(cartTotals.grandTotal, currency),
                        style = MaterialTheme.typography.headlineSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = SuccessGreen
                    )
                }

                // Payment Method Selector
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    PaymentMethod.entries.forEach { method ->
                        val (label, icon) = when (method) {
                            PaymentMethod.CASH -> strings.cash to Icons.Default.Payments
                            PaymentMethod.CARD -> strings.card to Icons.Default.CreditCard
                            PaymentMethod.SPLIT -> strings.split to Icons.Default.AccountBalanceWallet
                            PaymentMethod.CREDIT -> strings.creditUtang to Icons.Default.Sms
                        }
                        FilterChip(
                            selected = paymentMethod == method,
                            onClick = {
                                paymentMethod = method
                                validationError = null
                                if (method == PaymentMethod.SPLIT) {
                                    val half = cartTotals.grandTotal / 2.0
                                    cashInput = String.format(Locale.US, "%.2f", half)
                                    cardInput = String.format(Locale.US, "%.2f", cartTotals.grandTotal - half)
                                }
                            },
                            leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(label) },
                            modifier = Modifier.testTag("payment_method_${method.name.lowercase()}")
                        )
                    }
                }

                when (paymentMethod) {
                    PaymentMethod.CASH -> {
                        OutlinedTextField(
                            value = cashInput,
                            onValueChange = { cashInput = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("Cash Tendered ($currency)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                "Exact" to cartTotals.grandTotal,
                                "+10" to (cartTotals.grandTotal + 10),
                                "+50" to (cartTotals.grandTotal + 50),
                                "+100" to (cartTotals.grandTotal + 100)
                            ).forEach { (lbl, amt) ->
                                OutlinedButton(
                                    onClick = { cashInput = String.format(Locale.US, "%.2f", amt) },
                                    modifier = Modifier.weight(1f),
                                    contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)
                                ) {
                                    Text(lbl, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SuccessGreen.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Change Due", fontWeight = FontWeight.SemiBold)
                                Text(
                                    SupportedLocales.formatMoney(cashChange, currency),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = SuccessGreen
                                )
                            }
                        }
                    }

                    PaymentMethod.CARD -> {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Full amount ${SupportedLocales.formatMoney(cartTotals.grandTotal, currency)} will be recorded as Card payment.",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    PaymentMethod.SPLIT -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = cashInput,
                                onValueChange = { v ->
                                    val clean = v.filter { c -> c.isDigit() || c == '.' }
                                    cashInput = clean
                                    val cAmt = (clean.toDoubleOrNull() ?: 0.0).coerceIn(0.0, cartTotals.grandTotal)
                                    cardInput = String.format(Locale.US, "%.2f", (cartTotals.grandTotal - cAmt).coerceAtLeast(0.0))
                                },
                                label = { Text("Cash") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = cardInput,
                                onValueChange = { cardInput = it.filter { c -> c.isDigit() || c == '.' } },
                                label = { Text("Card") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (kotlin.math.abs(splitRemaining) > 0.02) {
                            Text(
                                text = "Remaining balance: ${SupportedLocales.formatMoney(splitRemaining, currency)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = DangerRed
                            )
                        }
                    }

                    PaymentMethod.CREDIT -> {
                        // Quick-pick recent credit customers
                        if (recentCreditCustomers.isNotEmpty()) {
                            Text("Recent Credit Customers", style = MaterialTheme.typography.labelMedium)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(recentCreditCustomers) { cust ->
                                    FilterChip(
                                        selected = customerPhone == cust.phone && customerName == cust.name,
                                        onClick = {
                                            customerName = cust.name
                                            customerPhone = cust.phone
                                            validationError = null
                                        },
                                        label = { Text("${cust.name} (${cust.phone})", maxLines = 1) }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = customerName,
                            onValueChange = {
                                customerName = it
                                validationError = null
                            },
                            label = { Text("${strings.customerName} *") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("credit_customer_name_input")
                        )

                        OutlinedTextField(
                            value = customerPhone,
                            onValueChange = {
                                customerPhone = it
                                validationError = null
                            },
                            label = { Text("${strings.mobileNumber} *") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("credit_customer_phone_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Send Automatic SMS Notice", style = MaterialTheme.typography.titleSmall)
                            Switch(checked = autoSendSms, onCheckedChange = { autoSendSms = it })
                        }

                        // SMS Notice Preview Box
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CreditPurple.copy(alpha = 0.08f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, CreditPurple.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = strings.smsPreview,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = CreditPurple
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = smsPreviewText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Receipt Notes (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        style = MaterialTheme.typography.labelMedium,
                        color = DangerRed,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(0.4f)
                            .height(48.dp)
                    ) { Text("Cancel") }

                    Button(
                        onClick = {
                            when (paymentMethod) {
                                PaymentMethod.CASH -> {
                                    if (parsedCash < cartTotals.grandTotal - 0.01) {
                                        validationError = "Cash tendered is less than total"
                                        return@Button
                                    }
                                    onConfirmCheckout(paymentMethod, parsedCash, 0.0, null, null, notes.ifBlank { null }, false)
                                }
                                PaymentMethod.CARD -> {
                                    onConfirmCheckout(paymentMethod, 0.0, cartTotals.grandTotal, null, null, notes.ifBlank { null }, false)
                                }
                                PaymentMethod.SPLIT -> {
                                    if (kotlin.math.abs(parsedCash + parsedCard - cartTotals.grandTotal) > 0.05) {
                                        validationError = "Cash + Card must equal ${SupportedLocales.formatMoney(cartTotals.grandTotal, currency)}"
                                        return@Button
                                    }
                                    onConfirmCheckout(paymentMethod, parsedCash, parsedCard, null, null, notes.ifBlank { null }, false)
                                }
                                PaymentMethod.CREDIT -> {
                                    if (customerName.isBlank() || customerPhone.isBlank()) {
                                        validationError = "Customer Name and Mobile Number are required for Credit"
                                        return@Button
                                    }
                                    if (autoSendSms && !SmsHelper.hasSendSmsPermission(context)) {
                                        smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                                    } else {
                                        onConfirmCheckout(
                                            paymentMethod,
                                            0.0,
                                            0.0,
                                            customerName.trim(),
                                            customerPhone.trim(),
                                            notes.ifBlank { null },
                                            autoSendSms
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(0.6f)
                            .height(48.dp)
                            .testTag("confirm_complete_sale_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SuccessGreen,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(strings.completeSale, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TaxInvoiceReceiptDialog(
    sale: SaleEntity,
    settings: StoreSettingsEntity,
    strings: AppStrings,
    onDismiss: () -> Unit,
    onStatusMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currency = settings.currencyCode
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 700.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.taxInvoice,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                // Thermal-paper receipt card
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFFFFDF8),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, Color(0xFFD6D3C9), RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = settings.storeName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF0B1F3A),
                            textAlign = TextAlign.Center
                        )
                        if (settings.storeAddress.isNotBlank()) {
                            Text(settings.storeAddress, style = MaterialTheme.typography.bodySmall, color = Color(0xFF475569), textAlign = TextAlign.Center)
                        }
                        if (settings.storePhone.isNotBlank()) {
                            Text("Tel: ${settings.storePhone}", style = MaterialTheme.typography.bodySmall, color = Color(0xFF475569))
                        }
                        if (settings.trnNumber.isNotBlank()) {
                            Text("TRN: ${settings.trnNumber}", style = MaterialTheme.typography.bodySmall, fontFamily = JetBrainsMonoFontFamily, color = Color(0xFF334155))
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFCBD5E1))

                        ReceiptPair("Receipt #", sale.receiptNumber)
                        ReceiptPair("Date", fmt.format(Date(sale.timestampMs)))
                        ReceiptPair("Cashier", sale.cashierName)
                        ReceiptPair("Payment", sale.paymentMethod)
                        if (!sale.customerName.isNullOrBlank()) {
                            ReceiptPair("Customer", "${sale.customerName} (${sale.customerPhone.orEmpty()})")
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFCBD5E1))

                        sale.parsedItems.forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(0xFF0F172A)
                                    )
                                    Text(
                                        text = "${SmsHelper.formatQuantity(item.quantity)} ${item.unit} x ${SupportedLocales.formatMoney(item.unitPrice, currency)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = Color(0xFF64748B)
                                    )
                                }
                                Text(
                                    text = SupportedLocales.formatMoney(item.lineNet, currency),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF0F172A)
                                )
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFCBD5E1))

                        ReceiptPair("Subtotal", SupportedLocales.formatMoney(sale.subtotal, currency))
                        val totalDisc = sale.itemDiscountsTotal + sale.orderDiscountAmount
                        if (totalDisc > 0.0) {
                            ReceiptPair("Discount", "-${SupportedLocales.formatMoney(totalDisc, currency)}")
                        }
                        ReceiptPair("VAT (${sale.vatRate}%)", SupportedLocales.formatMoney(sale.vatAmount, currency))
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("TOTAL", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color(0xFF0B1F3A))
                            Text(
                                SupportedLocales.formatMoney(sale.total, currency),
                                style = MaterialTheme.typography.titleMedium,
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF059669)
                            )
                        }
                        if (sale.creditAmount > 0.0) {
                            ReceiptPair("Credit (${sale.creditStatus})", SupportedLocales.formatMoney(sale.creditAmount, currency))
                        }
                        if (sale.refundedAmount > 0.0) {
                            ReceiptPair("Refunded", "-${SupportedLocales.formatMoney(sale.refundedAmount, currency)}")
                        }
                    }
                }

                // Thermal Print, System Print, PDF, Share Image actions
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = {
                            val addr = settings.bluetoothPrinterAddress
                            if (addr.isNullOrBlank()) {
                                onStatusMessage("Select a paired Bluetooth printer in Settings first")
                            } else {
                                scope.launch {
                                    val bytes = EscPosPrinter.buildEscPosReceiptBytes(sale, settings)
                                    val res = EscPosPrinter.printOverBluetooth(context, addr, bytes)
                                    res.onSuccess {
                                        onStatusMessage("Sent to thermal printer (${settings.paperWidthMm}mm)")
                                    }.onFailure { err ->
                                        onStatusMessage("BT Print failed: ${err.localizedMessage}")
                                    }
                                }
                            }
                        }
                    ) {
                        Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("${strings.thermalPrint} (${settings.paperWidthMm}mm)")
                    }

                    OutlinedButton(
                        onClick = {
                            ExportHelper.printReceiptWithSystemPrintManager(context, sale, settings)
                        }
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.systemPrint)
                    }

                    OutlinedButton(
                        onClick = {
                            val pdfFile = ExportHelper.writeReceiptPdfFile(context, sale, settings)
                            ExportHelper.shareFile(context, pdfFile, "application/pdf", "Invoice ${sale.receiptNumber}")
                        }
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("PDF")
                    }

                    OutlinedButton(
                        onClick = {
                            val pngFile = ExportHelper.writeReceiptPngFile(context, sale, settings)
                            ExportHelper.shareFile(context, pngFile, "image/png", "Receipt ${sale.receiptNumber}")
                        }
                    ) {
                        Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.shareImage)
                    }
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Done") }
            }
        }
    }
}

@Composable
private fun ReceiptPair(left: String, right: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(left, style = MaterialTheme.typography.labelSmall, color = Color(0xFF475569))
        Text(
            right,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = JetBrainsMonoFontFamily,
            color = Color(0xFF0F172A),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun CameraBarcodeScannerDialog(
    products: List<ProductEntity>,
    unmatchedBarcode: String?,
    onDismiss: () -> Unit,
    onCodeSubmitted: (String) -> Unit,
    onLinkBarcodeToProduct: (String, String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var torchOn by remember { mutableStateOf(false) }
    var cameraRef by remember { mutableStateOf<Camera?>(null) }
    var manualCode by remember { mutableStateOf(unmatchedBarcode.orEmpty()) }
    var linkSearch by remember { mutableStateOf("") }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPerm = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPerm) permLauncher.launch(Manifest.permission.CAMERA)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text("Barcode Scanner", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    if (hasCameraPerm && cameraRef?.cameraInfo?.hasFlashUnit() == true) {
                        IconButton(onClick = {
                            torchOn = !torchOn
                            cameraRef?.cameraControl?.enableTorch(torchOn)
                        }) {
                            Icon(
                                if (torchOn) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff,
                                contentDescription = "Toggle flashlight"
                            )
                        }
                    }
                }

                // Live CameraX Preview Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF0A0F1A)),
                    contentAlignment = Alignment.Center
                ) {
                    if (hasCameraPerm) {
                        val previewView = remember { PreviewView(context) }
                        DisposableEffect(lifecycleOwner) {
                            val providerFuture = ProcessCameraProvider.getInstance(context)
                            val executor = ContextCompat.getMainExecutor(context)
                            providerFuture.addListener({
                                try {
                                    val cameraProvider = providerFuture.get()
                                    val preview = Preview.Builder().build().also {
                                        it.surfaceProvider = previewView.surfaceProvider
                                    }
                                    cameraProvider.unbindAll()
                                    cameraRef = cameraProvider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview
                                    )
                                } catch (_: Exception) {
                                }
                            }, executor)
                            onDispose {
                                try {
                                    providerFuture.get().unbindAll()
                                } catch (_: Exception) {
                                }
                            }
                        }
                        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                        // Viewfinder targeting frame
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.75f)
                                .height(96.dp)
                                .border(2.dp, SuccessGreen, RoundedCornerShape(12.dp))
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.7f)
                                .height(2.dp)
                                .background(DangerRed.copy(alpha = 0.85f))
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
                            Text("Camera permission needed for live viewfinder", color = Color.White, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) {
                                Text("Allow Camera")
                            }
                        }
                    }
                }

                // Manual / USB / Bluetooth Barcode Entry
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualCode,
                        onValueChange = { manualCode = it },
                        label = { Text("Enter or scan barcode / SKU") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            if (manualCode.isNotBlank()) onCodeSubmitted(manualCode.trim())
                        }),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("manual_barcode_input")
                    )
                    Button(
                        onClick = { if (manualCode.isNotBlank()) onCodeSubmitted(manualCode.trim()) },
                        modifier = Modifier.height(52.dp)
                    ) { Text("Find") }
                }

                // Fallback Product Linking when barcode is not matched
                if (!unmatchedBarcode.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = WarningAmber.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Barcode \"$unmatchedBarcode\" not found — link to an existing product:",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = WarningAmber
                            )
                            OutlinedTextField(
                                value = linkSearch,
                                onValueChange = { linkSearch = it },
                                placeholder = { Text("Filter product to link...") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            val linkCandidates = products.filter {
                                linkSearch.isBlank() || it.name.contains(linkSearch, ignoreCase = true)
                            }.take(6)
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 140.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(linkCandidates, key = { it.id }) { prod ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .clickable {
                                                onLinkBarcodeToProduct(prod.id, unmatchedBarcode)
                                                onDismiss()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(prod.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Icon(Icons.Default.Link, contentDescription = "Link", tint = SuccessGreen, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End)
                ) { Text("Close") }
            }
        }
    }
}
