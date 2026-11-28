package com.example.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.CartItem
import com.example.i18n.SupportedLocales

sealed interface SmsSendResult {
    data class SentDirectly(val phone: String) : SmsSendResult
    data class OpenedComposer(val phone: String) : SmsSendResult
    data class Failed(val reason: String) : SmsSendResult
}

object SmsHelper {

    fun formatQuantity(qty: Double): String {
        return if (qty % 1.0 == 0.0) qty.toInt().toString() else String.format("%.2f", qty)
    }

    fun buildCreditNoticePreview(
        settings: StoreSettingsEntity,
        receiptNumber: String,
        items: List<CartItem>,
        unpaidAmount: Double
    ): String {
        val itemsSummary = items.joinToString(", ") {
            "${it.name} (${formatQuantity(it.quantity)} ${it.unit})"
        }.take(240)
        val formattedAmount = SupportedLocales.formatMoney(unpaidAmount, settings.currencyCode)
        return settings.smsTemplate
            .replace("{store}", settings.storeName)
            .replace("{receipt}", receiptNumber)
            .replace("{items}", itemsSummary)
            .replace("{amount}", formattedAmount)
    }

    fun buildCreditNoticeForSale(
        settings: StoreSettingsEntity,
        sale: SaleEntity,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val itemsSummary = sale.parsedItems.joinToString(", ") {
            "${it.name} (${formatQuantity(it.quantity)} ${it.unit})"
        }.take(240)
        val unpaid = sale.remainingCreditBalance
        val formattedAmount = SupportedLocales.formatMoney(unpaid, settings.currencyCode)
        val base = settings.smsTemplate
            .replace("{store}", settings.storeName)
            .replace("{receipt}", sale.receiptNumber)
            .replace("{items}", itemsSummary)
            .replace("{amount}", formattedAmount)
        val dueMs = sale.creditDueDateEpochMs
        return if (dueMs != null && unpaid > 0.005) {
            val dateFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val dueStr = dateFmt.format(java.util.Date(dueMs))
            val overdueTag = if (sale.isCreditOverdue(nowMs)) " (OVERDUE)" else ""
            "$base Due: $dueStr$overdueTag."
        } else {
            base
        }
    }

    fun buildOverdueCustomerReminder(
        settings: StoreSettingsEntity,
        customerName: String,
        unpaidBalance: Double,
        overdueAmount: Double,
        earliestDueDateMs: Long?
    ): String {
        val totalFmt = SupportedLocales.formatMoney(unpaidBalance, settings.currencyCode)
        val overdueFmt = SupportedLocales.formatMoney(overdueAmount, settings.currencyCode)
        val dueSuffix = if (earliestDueDateMs != null) {
            val dateFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            " (due ${dateFmt.format(java.util.Date(earliestDueDateMs))})"
        } else ""
        val greeting = if (customerName.isNotBlank()) "Hi $customerName, " else "Hello, "
        return if (overdueAmount > 0.005) {
            "${greeting}friendly reminder from ${settings.storeName}: your credit balance is $totalFmt, with $overdueFmt overdue$dueSuffix. Please settle at your earliest convenience. Thank you!"
        } else {
            "${greeting}friendly reminder from ${settings.storeName}: your current credit balance is $totalFmt. Thank you!"
        }
    }

    fun hasSendSmsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun sendCreditSms(
        context: Context,
        phoneNumber: String,
        message: String
    ): SmsSendResult {
        val cleanPhone = phoneNumber.trim()
        if (cleanPhone.isBlank()) {
            return SmsSendResult.Failed("Customer mobile number is required")
        }

        val hasTelephony = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        if (hasSendSmsPermission(context) && hasTelephony) {
            try {
                val smsManager: SmsManager? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                if (smsManager != null) {
                    val parts = smsManager.divideMessage(message)
                    if (parts.size > 1) {
                        smsManager.sendMultipartTextMessage(cleanPhone, null, parts, null, null)
                    } else {
                        smsManager.sendTextMessage(cleanPhone, null, message, null, null)
                    }
                    return SmsSendResult.SentDirectly(cleanPhone)
                }
            } catch (_: Exception) {
                // Fall back to SMS composer intent below
            }
        }

        return try {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("smsto:${Uri.encode(cleanPhone)}")
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            SmsSendResult.OpenedComposer(cleanPhone)
        } catch (e: Exception) {
            SmsSendResult.Failed(e.localizedMessage ?: "No SMS app available on this device")
        }
    }
}
