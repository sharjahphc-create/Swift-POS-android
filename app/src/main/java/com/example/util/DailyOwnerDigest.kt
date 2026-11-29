package com.example.util

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.BatchEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.PosCalculations
import com.example.data.model.SaleStatus
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class BatchExpiryDigestItem(
    val batchId: String,
    val productId: String,
    val productName: String,
    val unit: String,
    val quantity: Double,
    val expiryDateEpochMs: Long,
    val daysRemaining: Int,
    val isExpired: Boolean
)

data class DailyDigestSummary(
    val dateLabel: String,
    val salesCount: Int,
    val netSales: Double,
    val grossProfit: Double,
    val utangCollected: Double,
    val lowStockCount: Int,
    val outOfStockCount: Int,
    val expiringBatches: List<BatchExpiryDigestItem> = emptyList()
)

/**
 * Pure, zero-cost on-device calculator for the Daily Owner Digest.
 * Summarizes today's net sales, gross profit (from stored cost snapshots),
 * utang collected, low-stock items, and expiring/expired batches per unit.
 */
object DailyOwnerDigestCalculator {

    fun computeForDay(
        sales: List<SaleEntity>,
        creditPayments: List<CreditPaymentEntity>,
        products: List<ProductEntity>,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        batches: List<BatchEntity> = emptyList()
    ): DailyDigestSummary {
        val startCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val dayStartMs = startCal.timeInMillis
        val endCal = (startCal.clone() as Calendar).apply {
            add(Calendar.DAY_OF_YEAR, 1)
        }
        val dayEndMs = endCal.timeInMillis

        val todaySales = sales.filter { sale ->
            sale.timestampMs in dayStartMs until dayEndMs &&
                sale.status != SaleStatus.REFUNDED.name
        }

        val netSales = PosCalculations.round2(
            todaySales.sumOf { (it.total - it.refundedAmount).coerceAtLeast(0.0) }
        )
        val profitSummary = PosCalculations.calculatePeriodProfitSummary(todaySales)

        val utangCollected = PosCalculations.round2(
            creditPayments
                .filter { it.timestampMs in dayStartMs until dayEndMs }
                .sumOf { it.amount.coerceAtLeast(0.0) }
        )

        val lowStockCount = products.count { it.stock <= it.minStock }
        val outOfStockCount = products.count { it.stock <= 0.0 }

        val productsById = products.associateBy { it.id }
        val expiringBatches = if (batches.isNotEmpty()) {
            batches.mapNotNull { b ->
                val exp = b.expiryDateEpochMs ?: return@mapNotNull null
                if (b.quantity <= BatchManager.EPSILON) return@mapNotNull null
                val prod = productsById[b.productId] ?: return@mapNotNull null
                val days = PosCalculations.daysUntilExpiry(exp, nowMs)
                if (days > 30) return@mapNotNull null
                BatchExpiryDigestItem(
                    batchId = b.id,
                    productId = prod.id,
                    productName = prod.name,
                    unit = prod.unit,
                    quantity = b.quantity,
                    expiryDateEpochMs = exp,
                    daysRemaining = days,
                    isExpired = PosCalculations.isExpired(exp, nowMs)
                )
            }.sortedBy { it.expiryDateEpochMs }
        } else {
            emptyList()
        }

        val dateFmt = SimpleDateFormat("EEE, MMM d", Locale.US).apply {
            this.timeZone = timeZone
        }
        return DailyDigestSummary(
            dateLabel = dateFmt.format(Date(nowMs)),
            salesCount = todaySales.size,
            netSales = netSales,
            grossProfit = profitSummary.grossProfit,
            utangCollected = utangCollected,
            lowStockCount = lowStockCount,
            outOfStockCount = outOfStockCount,
            expiringBatches = expiringBatches
        )
    }

    /**
     * Computes the next local epoch millis for [hour]:[minute] strictly after [nowMs].
     * If today's scheduled time has already passed (or equals nowMs), schedules for tomorrow.
     */
    fun computeNextTriggerEpochMs(
        hour: Int,
        minute: Int,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): Long {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, safeHour)
            set(Calendar.MINUTE, safeMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    fun formatTimeLabel(hour: Int, minute: Int): String {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val amPm = if (h < 12) "AM" else "PM"
        val hour12 = when {
            h == 0 -> 12
            h > 12 -> h - 12
            else -> h
        }
        return String.format(Locale.US, "%d:%02d %s", hour12, m, amPm)
    }

    fun buildNotificationTitle(storeName: String, strings: AppStrings): String {
        val cleanName = storeName.trim().ifBlank { "SwiftPOS" }
        return "$cleanName — ${strings.dailyOwnerDigest}"
    }

    fun buildShortSummaryText(
        summary: DailyDigestSummary,
        settings: StoreSettingsEntity,
        strings: AppStrings
    ): String {
        val salesText = SupportedLocales.formatMoney(summary.netSales, settings.currencyCode)
        val profitText = SupportedLocales.formatMoney(summary.grossProfit, settings.currencyCode)
        return "${strings.digestSalesLabel}: $salesText • ${strings.digestProfitLabel}: $profitText"
    }

    fun buildExpandedBodyText(
        summary: DailyDigestSummary,
        settings: StoreSettingsEntity,
        strings: AppStrings
    ): String {
        val salesText = SupportedLocales.formatMoney(summary.netSales, settings.currencyCode)
        val profitText = SupportedLocales.formatMoney(summary.grossProfit, settings.currencyCode)
        val utangText = SupportedLocales.formatMoney(summary.utangCollected, settings.currencyCode)
        val lowText = if (summary.outOfStockCount > 0) {
            "${summary.lowStockCount} (${summary.outOfStockCount} out)"
        } else {
            "${summary.lowStockCount}"
        }
        val expDateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return buildString {
            append("${summary.dateLabel} (${summary.salesCount})\n")
            append("${strings.digestSalesLabel}: $salesText\n")
            append("${strings.digestProfitLabel}: $profitText\n")
            append("${strings.digestUtangCollectedLabel}: $utangText\n")
            append("${strings.digestLowStockLabel}: $lowText")
            if (summary.expiringBatches.isNotEmpty()) {
                append("\n${strings.digestExpiryBatchesLabel}:")
                summary.expiringBatches.take(6).forEach { b ->
                    val statusTag = if (b.isExpired) strings.expired else "${b.daysRemaining}d"
                    val dateStr = expDateFmt.format(Date(b.expiryDateEpochMs))
                    append("\n• ${b.productName}: ${SmsHelper.formatQuantity(b.quantity)} ${b.unit} ($dateStr • $statusTag)")
                }
            }
        }
    }
}

/**
 * Play-Policy-compliant local scheduler using Android's free on-device AlarmManager
 * (inexact Doze-safe `setAndAllowWhileIdle` — no restricted exact-alarm permission required).
 */
object DailyDigestScheduler {
    const val CHANNEL_ID = "swiftpos_daily_owner_digest"
    const val NOTIFICATION_ID = 9001
    const val ALARM_REQUEST_CODE = 9001
    const val ACTION_DAILY_DIGEST_ALARM = "com.example.swiftpos.ACTION_DAILY_DIGEST_ALARM"

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureNotificationChannel(context: Context, strings: AppStrings) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                strings.dailyOwnerDigest,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = strings.enableDailyDigest
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun syncSchedule(context: Context, settings: StoreSettingsEntity) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildAlarmPendingIntent(context)
        if (!settings.dailyDigestEnabled) {
            alarmManager.cancel(pendingIntent)
            return
        }
        val triggerAtMs = DailyOwnerDigestCalculator.computeNextTriggerEpochMs(
            hour = settings.dailyDigestHour,
            minute = settings.dailyDigestMinute
        )
        alarmManager.cancel(pendingIntent)
        try {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
        } catch (_: SecurityException) {
            alarmManager.set(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
        }
    }

    fun postDigestNotificationNow(
        context: Context,
        summary: DailyDigestSummary,
        settings: StoreSettingsEntity,
        strings: AppStrings
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        ensureNotificationChannel(context, strings)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = DailyOwnerDigestCalculator.buildNotificationTitle(settings.storeName, strings)
        val shortText = DailyOwnerDigestCalculator.buildShortSummaryText(summary, settings, strings)
        val bigText = DailyOwnerDigestCalculator.buildExpandedBodyText(summary, settings, strings)

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(shortText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        return try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun buildAlarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, DailyDigestReceiver::class.java).apply {
            action = ACTION_DAILY_DIGEST_ALARM
        }
        return PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
