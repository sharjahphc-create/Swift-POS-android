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
        out.write(twoCol("VAT (${sale.vatRate}%):", SupportedLocales.formatMoney(sale.vatAmount, currency), width).toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_ON)
        out.write(twoCol("TOTAL:", SupportedLocales.formatMoney(sale.total, currency), width).toByteArray(Charsets.UTF_8))
        out.write(CMD_BOLD_OFF)
        out.write(divider.toByteArray(Charsets.UTF_8))
        out.write(twoCol("Payment:", sale.paymentMethod, width).toByteArray(Charsets.UTF_8))
        if (sale.cashPaid > 0.0) {
            out.write(twoCol("Cash Paid:", SupportedLocales.formatMoney(sale.cashPaid, currency), width).toByteArray(Charsets.UTF_8))
        }
        if (sale.cardPaid > 0.0) {
            out.write(twoCol("Card Paid:", SupportedLocales.formatMoney(sale.cardPaid, currency), width).toByteArray(Charsets.UTF_8))
        }
        if (sale.creditAmount > 0.0) {
            out.write(twoCol("Credit (${sale.creditStatus}):", SupportedLocales.formatMoney(sale.creditAmount, currency), width).toByteArray(Charsets.UTF_8))
        }
        out.write(CMD_ALIGN_CENTER)
        out.write("\nThank you for your business!\n".toByteArray(Charsets.UTF_8))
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
