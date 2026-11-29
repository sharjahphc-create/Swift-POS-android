package com.example.util

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.ShiftStatus
import com.example.data.model.ZReportSummary
import com.example.i18n.SupportedLocales
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class PairedBluetoothPrinter(
    val name: String,
    val address: String
)

object EscPosPrinter {
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private val CMD_INIT = byteArrayOf(0x1B, 0x40)
    private val CMD_ALIGN_LEFT = byteArrayOf(0x1B, 0x61, 0x00)
    private val CMD_ALIGN_CENTER = byteArrayOf(0x1B, 0x61, 0x01)
    private val CMD_BOLD_ON = byteArrayOf(0x1B, 0x45, 0x01)
    private val CMD_BOLD_OFF = byteArrayOf(0x1B, 0x45, 0x00)
    private val CMD_DOUBLE_SIZE = byteArrayOf(0x1D, 0x21, 0x11)
    private val CMD_NORMAL_SIZE = byteArrayOf(0x1D, 0x21, 0x00)
    private val CMD_FEED_AND_CUT = byteArrayOf(0x1B, 0x64, 0x04, 0x1D, 0x56, 0x00)

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun listPairedPrinters(context: Context): List<PairedBluetoothPrinter> {
        if (!hasBluetoothConnectPermission(context)) return emptyList()
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter = manager?.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        return adapter.bondedDevices.orEmpty().map { device ->
            PairedBluetoothPrinter(
                name = device.name ?: "Bluetooth Printer",
                address = device.address
            )
        }.sortedBy { it.name }
    }

    fun buildEscPosReceiptBytes(
        sale: SaleEntity,
        settings: StoreSettingsEntity
    ): ByteArray {
        val width = if (settings.paperWidthMm == 80) 48 else 32
        val divider = "-".repeat(width) + "\n"
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(sale.timestampMs))
        val currency = settings.currencyCode

        val out = ByteArrayOutputStream()
        out.write(CMD_INIT)
        out.write(CMD_ALIGN_CENTER)
        out.write(CMD_BOLD_ON)
        out.write(CMD_DOUBLE_SIZE)
        out.write("${settings.storeName}\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_NORMAL_SIZE)
        out.write(CMD_BOLD_OFF)

        if (settings.storeAddress.isNotBlank()) {
            out.write("${settings.storeAddress}\n".toByteArray(Charsets.UTF_8))
        }
        if (settings.storePhone.isNotBlank()) {
            out.write("Tel: ${settings.storePhone}\n".toByteArray(Charsets.UTF_8))
        }
        if (settings.trnNumber.isNotBlank()) {
            out.write("TRN: ${settings.trnNumber}\n".toByteArray(Charsets.UTF_8))
        }
        out.write(CMD_BOLD_ON)
        out.write("TAX INVOICE\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_OFF)
        out.write(CMD_ALIGN_LEFT)
        out.write(divider.toByteArray(Charsets.UTF_8))
        out.write(twoCol("Receipt:", sale.receiptNumber, width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Date:", dateStr, width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Cashier:", sale.cashierName, width).toByteArray(Charsets.UTF_8))
        if (!sale.customerName.isNullOrBlank()) {
            out.write(twoCol("Customer:", sale.customerName, width).toByteArray(Charsets.UTF_8))
        }
        out.write(divider.toByteArray(Charsets.UTF_8))

        sale.parsedItems.forEach { item ->
            val qtyLabel = "${SmsHelper.formatQuantity(item.quantity)} ${item.unit}"
            val priceLabel = SupportedLocales.formatMoney(item.lineNet, currency)
            out.write("${item.name}\n".toByteArray(Charsets.UTF_8))
            out.write(
                twoCol(
                    "  $qtyLabel x ${SupportedLocales.formatMoney(item.unitPrice, currency)}",
                    priceLabel,
                    width
                ).toByteArray(Charsets.UTF_8)
            )
            if (item.discountAmount > 0.0) {
                out.write(
                    twoCol(
                        "  Item Disc.",
                        "-${SupportedLocales.formatMoney(item.discountAmount, currency)}",
                        width
                    ).toByteArray(Charsets.UTF_8)
                )
            }
        }

        out.write(divider.toByteArray(Charsets.UTF_8))
        out.write(twoCol("Subtotal:", SupportedLocales.formatMoney(sale.subtotal, currency), width).toByteArray(Charsets.UTF_8))
        val totalDiscount = sale.itemDiscountsTotal + sale.orderDiscountAmount
        if (totalDiscount > 0.0) {
            out.write(twoCol("Discount:", "-${SupportedLocales.formatMoney(totalDiscount, currency)}", width).toByteArray(Charsets.UTF_8))
        }
        if (sale.loyaltyDiscountAmount > 0.005) {
            out.write(twoCol("Loyalty Reward:", "-${SupportedLocales.formatMoney(sale.loyaltyDiscountAmount, currency)}", width).toByteArray(Charsets.UTF_8))
        }
        out.write(twoCol("VAT (${sale.vatRate}%):", SupportedLocales.formatMoney(sale.vatAmount, currency), width).toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_ON)
        out.write(twoCol("TOTAL:", SupportedLocales.formatMoney(sale.total, currency), width).toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_OFF)
        out.write(divider.toByteArray(Charsets.UTF_8))
        val paymentDisplay = if (sale.paymentMethod == "QR_EWALLET") {
            "QR (${sale.qrWalletName ?: "E-Wallet"})"
        } else {
            sale.paymentMethod
        }
        out.write(twoCol("Payment:", paymentDisplay, width).toByteArray(Charsets.UTF_8))
        if (sale.cashPaid > 0.0) {
            out.write(twoCol("Cash Paid:", SupportedLocales.formatMoney(sale.cashPaid, currency), width).toByteArray(Charsets.UTF_8))
        }
        if (sale.cardPaid > 0.0) {
            out.write(twoCol("Card Paid:", SupportedLocales.formatMoney(sale.cardPaid, currency), width).toByteArray(Charsets.UTF_8))
        }
        if (sale.qrPaid > 0.0) {
            out.write(twoCol("QR Paid (${sale.qrWalletName ?: "QR"}):", SupportedLocales.formatMoney(sale.qrPaid, currency), width).toByteArray(Charsets.UTF_8))
        }
        if (sale.creditAmount > 0.0) {
            out.write(twoCol("Credit (${sale.creditStatus}):", SupportedLocales.formatMoney(sale.creditAmount, currency), width).toByteArray(Charsets.UTF_8))
        }
        if (!sale.loyaltyPhone.isNullOrBlank()) {
            val unitLabel = if (settings.loyaltyMode == "STAMPS") "stamps" else "pts"
            out.write(divider.toByteArray(Charsets.UTF_8))
            out.write(twoCol("Loyalty:", sale.loyaltyPhone, width).toByteArray(Charsets.UTF_8))
            if (sale.loyaltyRedeemed > 0.005) {
                out.write(twoCol("Redeemed:", "-${SmsHelper.formatQuantity(sale.loyaltyRedeemed)} $unitLabel", width).toByteArray(Charsets.UTF_8))
            }
            if (sale.loyaltyEarned > 0.005) {
                out.write(twoCol("Earned:", "+${SmsHelper.formatQuantity(sale.loyaltyEarned)} $unitLabel", width).toByteArray(Charsets.UTF_8))
            }
            sale.loyaltyBalanceAfter?.let { bal ->
                out.write(twoCol("Balance:", "${SmsHelper.formatQuantity(bal)} $unitLabel", width).toByteArray(Charsets.UTF_8))
            }
        }
        out.write(CMD_ALIGN_CENTER)
        out.write("\nThank you for your business!\n".toByteArray(Charsets.UTF_8))
        out.write("Powered by SwiftPOS\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_FEED_AND_CUT)
        return out.toByteArray()
    }

    fun buildEscPosZReportBytes(
        summary: ZReportSummary,
        settings: StoreSettingsEntity
    ): ByteArray {
        val width = if (settings.paperWidthMm == 80) 48 else 32
        val divider = "-".repeat(width) + "\n"
        val dtFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val currency = settings.currencyCode
        fun money(v: Double) = SupportedLocales.formatMoney(v, currency)

        val out = ByteArrayOutputStream()
        out.write(CMD_INIT)
        out.write(CMD_ALIGN_CENTER)
        out.write(CMD_BOLD_ON)
        out.write(CMD_DOUBLE_SIZE)
        out.write("${settings.storeName}\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_NORMAL_SIZE)
        out.write("Z-REPORT / SHIFT SUMMARY\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_OFF)
        if (settings.storeAddress.isNotBlank()) {
            out.write("${settings.storeAddress}\n".toByteArray(Charsets.UTF_8))
        }
        out.write(CMD_ALIGN_LEFT)
        out.write(divider.toByteArray(Charsets.UTF_8))
        out.write(twoCol("Shift:", summary.shiftId.takeLast(10), width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Status:", summary.status.name, width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Opened By:", summary.openedBy, width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Opened:", dtFmt.format(Date(summary.openedAtMs)), width).toByteArray(Charsets.UTF_8))
        summary.closedBy?.let {
            out.write(twoCol("Closed By:", it, width).toByteArray(Charsets.UTF_8))
        }
        summary.closedAtMs?.let {
            out.write(twoCol("Closed:", dtFmt.format(Date(it)), width).toByteArray(Charsets.UTF_8))
        }
        out.write(divider.toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_ON)
        out.write("SALES SUMMARY\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_OFF)
        out.write(twoCol("Orders / Voids / Ref:", "${summary.salesCount}/${summary.voidsCount}/${summary.refundsCount}", width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Gross Sales:", money(summary.grossSales), width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Discounts:", "-${money(summary.discountsTotal)}", width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Refunds:", "-${money(summary.refundsTotal)}", width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("VAT Collected:", money(summary.vatTotal), width).toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_ON)
        out.write(twoCol("Net Sales:", money(summary.netSales), width).toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_OFF)
        out.write(divider.toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_ON)
        out.write("PAYMENTS & COLLECTIONS\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_OFF)
        out.write(twoCol("Cash Sales:", money(summary.cashSalesCollected), width).toByteArray(Charsets.UTF_8))
        out.write(twoCol("Card Sales:", money(summary.cardSalesCollected), width).toByteArray(Charsets.UTF_8))
        if (summary.qrSalesCollected > 0.005) {
            out.write(twoCol("QR E-Wallet:", money(summary.qrSalesCollected), width).toByteArray(Charsets.UTF_8))
        }
        out.write(twoCol("Credit Issued:", money(summary.creditSalesIssued), width).toByteArray(Charsets.UTF_8))
        if (summary.utangCashCollected > 0.005) {
            out.write(twoCol("Utang Cash Coll.:", money(summary.utangCashCollected), width).toByteArray(Charsets.UTF_8))
        }
        if (summary.utangCardCollected > 0.005) {
            out.write(twoCol("Utang Card Coll.:", money(summary.utangCardCollected), width).toByteArray(Charsets.UTF_8))
        }
        if (summary.cashRefunds > 0.005) {
            out.write(twoCol("Cash Refunds:", "-${money(summary.cashRefunds)}", width).toByteArray(Charsets.UTF_8))
        }
        out.write(divider.toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_ON)
        out.write("CASH DRAWER RECONCILIATION\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_OFF)
        out.write(twoCol("Opening Cash:", money(summary.openingCash), width).toByteArray(Charsets.UTF_8))
        if (summary.cashInTotal > 0.005 || summary.cashMovements.isNotEmpty()) {
            out.write(twoCol("Cash In:", "+${money(summary.cashInTotal)}", width).toByteArray(Charsets.UTF_8))
        }
        if (summary.cashOutTotal > 0.005 || summary.cashMovements.isNotEmpty()) {
            out.write(twoCol("Cash Out:", "-${money(summary.cashOutTotal)}", width).toByteArray(Charsets.UTF_8))
        }
        out.write(twoCol("Expected Cash:", money(summary.expectedCash), width).toByteArray(Charsets.UTF_8))
        summary.countedCash?.let { counted ->
            out.write(twoCol("Counted Cash:", money(counted), width).toByteArray(Charsets.UTF_8))
        }
        summary.variance?.let { v ->
            val tag = when {
                v > 0.005 -> "OVER +"
                v < -0.005 -> "SHORT "
                else -> "EXACT "
            }
            out.write(CMD_BOLD_ON)
            out.write(twoCol("Variance:", "$tag${money(v)}", width).toByteArray(Charsets.UTF_8))
            out.write(CMD_BOLD_OFF)
        }
        if (summary.cashMovements.isNotEmpty()) {
            val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
            out.write(divider.toByteArray(Charsets.UTF_8))
            out.write(CMD_BOLD_ON)
            out.write("CASH MOVEMENTS (${summary.cashMovements.size})\n".toByteArray(Charsets.UTF_8))
            out.write(CMD_BOLD_OFF)
            summary.cashMovements.forEach { mov ->
                val isIn = mov.type == com.example.data.model.CashMovementType.CASH_IN.name
                val sign = if (isIn) "+" else "-"
                val tag = if (isIn) "IN" else "OUT"
                val headerLeft = "${timeFmt.format(Date(mov.timestampMs))} $tag (${mov.staffName.take(10)})"
                out.write(twoCol(headerLeft, "$sign${money(mov.amount)}", width).toByteArray(Charsets.UTF_8))
                val reasonLine = "  ${mov.reason.take(width - 2)}\n"
                out.write(reasonLine.toByteArray(Charsets.UTF_8))
                mov.approverName?.takeIf { it.isNotBlank() }?.let { approver ->
                    val apprLine = "  Approved by ${approver.take((width - 14).coerceAtLeast(8))}\n"
                    out.write(apprLine.toByteArray(Charsets.UTF_8))
                }
            }
        }
        if (!summary.notes.isNullOrBlank()) {
            out.write(divider.toByteArray(Charsets.UTF_8))
            out.write("Notes: ${summary.notes}\n".toByteArray(Charsets.UTF_8))
        }
        out.write(CMD_ALIGN_CENTER)
        out.write("\nPrinted ${dtFmt.format(Date())}\n".toByteArray(Charsets.UTF_8))
        out.write("Powered by SwiftPOS\n".toByteArray(Charsets.UTF_8))
        out.write(CMD_FEED_AND_CUT)
        return out.toByteArray()
    }

    @SuppressLint("MissingPermission")
    suspend fun printOverBluetooth(
        context: Context,
        printerAddress: String,
        escPosBytes: ByteArray
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!hasBluetoothConnectPermission(context)) {
            return@withContext Result.failure(SecurityException("Bluetooth permission not granted"))
        }
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
            ?: return@withContext Result.failure(IllegalStateException("Bluetooth is not supported on this device"))
        if (!adapter.isEnabled) {
            return@withContext Result.failure(IllegalStateException("Please turn on Bluetooth first"))
        }
        try {
            val device = adapter.getRemoteDevice(printerAddress)
            val socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            socket.use { s ->
                s.connect()
                s.outputStream.write(escPosBytes)
                s.outputStream.flush()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun twoCol(left: String, right: String, width: Int): String {
        val cleanLeft = left.take((width - right.length - 1).coerceAtLeast(1))
        val spaces = (width - cleanLeft.length - right.length).coerceAtLeast(1)
        return "$cleanLeft${" ".repeat(spaces)}$right\n"
    }
}
