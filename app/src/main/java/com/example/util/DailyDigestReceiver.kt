package com.example.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.local.StoreSettingsEntity
import com.example.data.local.SwiftPosDatabase
import com.example.i18n.Translations
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Internal receiver triggered by our local AlarmManager schedule.
 * Reads Room directly on-device, posts the localized Daily Owner Digest notification,
 * and schedules the next day's alarm automatically.
 */
class DailyDigestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != DailyDigestScheduler.ACTION_DAILY_DIGEST_ALARM) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dao = SwiftPosDatabase.getInstance(appContext).dao()
                val settings = dao.getSettingsOnce() ?: StoreSettingsEntity()
                if (settings.dailyDigestEnabled) {
                    val sales = dao.getAllSalesOnce()
                    val creditPayments = dao.getAllCreditPaymentsOnce()
                    val products = dao.getAllProductsOnce()
                    val batches = dao.getAllBatchesOnce()
                    val summary = DailyOwnerDigestCalculator.computeForDay(
                        sales = sales,
                        creditPayments = creditPayments,
                        products = products,
                        batches = batches
                    )
                    val strings = Translations.forCode(settings.languageCode)
                    DailyDigestScheduler.postDigestNotificationNow(
                        context = appContext,
                        summary = summary,
                        settings = settings,
                        strings = strings
                    )
                    DailyDigestScheduler.syncSchedule(appContext, settings)
                }
            } catch (_: Exception) {
                // Never crash background receiver
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Protected system broadcast receiver that restores the local Daily Owner Digest alarm
 * after device reboot or system time/timezone changes.
 */
class DailyDigestBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_TIME_CHANGED &&
            action != Intent.ACTION_TIMEZONE_CHANGED
        ) {
            return
        }
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val dao = SwiftPosDatabase.getInstance(appContext).dao()
                val settings = dao.getSettingsOnce() ?: return@launch
                if (settings.dailyDigestEnabled) {
                    DailyDigestScheduler.syncSchedule(appContext, settings)
                }
            } catch (_: Exception) {
                // Safe ignore on cold boot edge cases
            } finally {
                pendingResult.finish()
            }
        }
    }
}
