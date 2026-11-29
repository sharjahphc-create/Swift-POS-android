package com.example.util

import com.example.data.local.ExpenseEntity
import com.example.data.local.SaleEntity
import com.example.data.model.PosCalculations
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class ExpenseCategoryBreakdown(
    val category: String,
    val totalAmount: Double,
    val count: Int,
    val sharePercent: Double
)

data class NetProfitSummary(
    val netRevenue: Double,
    val salesGrossProfit: Double,
    val totalExpenses: Double,
    val netProfit: Double,
    val netMarginPercent: Double,
    val expenseBreakdown: List<ExpenseCategoryBreakdown>
)

/**
 * Pure domain calculations for store expenses, recurring monthly generation,
 * month/category filtering, and Net Profit (sales profit minus expenses).
 */
object ExpenseEngine {

    const val ALL_CATEGORIES_FILTER = "ALL"
    const val ALL_MONTHS_FILTER = "ALL"
    private const val MAX_RECURRING_BACKFILL_MONTHS = 24

    val DEFAULT_CATEGORIES: List<String> = listOf(
        "Rent",
        "Utilities",
        "Salaries",
        "Supplies",
        "Maintenance",
        "Marketing",
        "Delivery",
        "Other"
    )

    val DEFAULT_PAID_BY_OPTIONS: List<String> = listOf(
        "Cash",
        "Card",
        "Bank Transfer",
        "Owner"
    )

    fun monthKey(epochMs: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = epochMs }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        return String.format(Locale.US, "%04d-%02d", year, month)
    }

    fun currentMonthKey(nowMs: Long = System.currentTimeMillis(), timeZone: TimeZone = TimeZone.getDefault()): String =
        monthKey(nowMs, timeZone)

    fun shiftMonthKey(yearMonth: String, deltaMonths: Int): String {
        val parts = yearMonth.split("-")
        if (parts.size != 2) return currentMonthKey()
        val year = parts[0].toIntOrNull() ?: return currentMonthKey()
        val month = parts[1].toIntOrNull() ?: return currentMonthKey()
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, (month - 1).coerceIn(0, 11))
            set(Calendar.DAY_OF_MONTH, 1)
            add(Calendar.MONTH, deltaMonths)
        }
        return String.format(Locale.US, "%04d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }

    fun formatMonthLabel(yearMonth: String, locale: Locale = Locale.US): String {
        val parts = yearMonth.split("-")
        if (parts.size != 2) return yearMonth
        val year = parts[0].toIntOrNull() ?: return yearMonth
        val month = parts[1].toIntOrNull() ?: return yearMonth
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, (month - 1).coerceIn(0, 11))
            set(Calendar.DAY_OF_MONTH, 1)
        }
        return SimpleDateFormat("MMM yyyy", locale).format(Date(cal.timeInMillis))
    }

    fun filterExpenses(
        expenses: List<ExpenseEntity>,
        monthKey: String?,
        category: String?,
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<ExpenseEntity> {
        val cleanMonth = monthKey?.takeIf { it.isNotBlank() && it != ALL_MONTHS_FILTER }
        val cleanCategory = category?.trim()?.takeIf { it.isNotBlank() && !it.equals(ALL_CATEGORIES_FILTER, ignoreCase = true) }
        return expenses
            .filter { exp ->
                val matchesMonth = cleanMonth == null || monthKey(exp.dateEpochMs, timeZone) == cleanMonth
                val matchesCat = cleanCategory == null || exp.category.equals(cleanCategory, ignoreCase = true)
                matchesMonth && matchesCat
            }
            .sortedWith(compareByDescending<ExpenseEntity> { it.dateEpochMs }.thenByDescending { it.updatedAtMs })
    }

    fun totalAmount(expenses: List<ExpenseEntity>): Double =
        PosCalculations.round2(expenses.sumOf { it.amount.coerceAtLeast(0.0) })

    fun categoryBreakdown(expenses: List<ExpenseEntity>): List<ExpenseCategoryBreakdown> {
        val total = totalAmount(expenses)
        if (expenses.isEmpty()) return emptyList()
        return expenses
            .groupBy { it.category.trim().ifBlank { "Other" } }
            .map { (cat, list) ->
                val sum = totalAmount(list)
                val pct = if (total > 0.005) PosCalculations.round2((sum / total) * 100.0) else 0.0
                ExpenseCategoryBreakdown(
                    category = cat,
                    totalAmount = sum,
                    count = list.size,
                    sharePercent = pct
                )
            }
            .sortedByDescending { it.totalAmount }
    }

    /**
     * Computes Net Profit = Sales Gross Profit - Total Expenses for a reporting period,
     * along with a sorted category breakdown of those expenses.
     */
    fun calculateNetProfit(
        sales: List<SaleEntity>,
        expenses: List<ExpenseEntity>
    ): NetProfitSummary {
        val salesProfit = PosCalculations.calculatePeriodProfitSummary(sales)
        val expTotal = totalAmount(expenses)
        val netProfit = PosCalculations.round2(salesProfit.grossProfit - expTotal)
        val netMargin = if (salesProfit.netRevenueExclVat > 0.005) {
            PosCalculations.round2((netProfit / salesProfit.netRevenueExclVat) * 100.0)
        } else {
            0.0
        }
        return NetProfitSummary(
            netRevenue = salesProfit.netRevenueExclVat,
            salesGrossProfit = salesProfit.grossProfit,
            totalExpenses = expTotal,
            netProfit = netProfit,
            netMarginPercent = netMargin,
            expenseBreakdown = categoryBreakdown(expenses)
        )
    }

    fun recurringOccurrenceId(parentId: String, yearMonth: String): String =
        "exp_rec_${parentId}_${yearMonth}"

    /**
     * Materializes missing monthly occurrences for all active recurring monthly expenses
     * up to [nowMs]. Uses deterministic IDs (`exp_rec_<parentId>_<YYYY-MM>`) so multiple
     * devices syncing via Google Drive converge cleanly without duplicates, and respects
     * [deletedExpenseIds] tombstones so deleted occurrences are not re-created.
     */
    fun generateMissingRecurringExpenses(
        existingExpenses: List<ExpenseEntity>,
        deletedExpenseIds: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): List<ExpenseEntity> {
        val templates = existingExpenses.filter { it.isRecurringMonthly && it.recurringParentId == null }
        if (templates.isEmpty()) return emptyList()

        val existingIds = existingExpenses.map { it.id }.toSet()
        val existingParentMonths = existingExpenses
            .mapNotNull { exp ->
                val p = exp.recurringParentId
                val m = exp.recurringMonthKey ?: monthKey(exp.dateEpochMs, timeZone)
                if (p != null) "$p|$m" else null
            }
            .toSet()

        val nowCal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
        val targetYear = nowCal.get(Calendar.YEAR)
        val targetMonth = nowCal.get(Calendar.MONTH)
        val targetTotalMonths = targetYear * 12 + targetMonth

        val generated = mutableListOf<ExpenseEntity>()

        for (template in templates) {
            val startCal = Calendar.getInstance(timeZone).apply { timeInMillis = template.dateEpochMs }
            val startTotalMonths = startCal.get(Calendar.YEAR) * 12 + startCal.get(Calendar.MONTH)
            if (startTotalMonths >= targetTotalMonths) continue

            val desiredDay = startCal.get(Calendar.DAY_OF_MONTH)
            val desiredHour = startCal.get(Calendar.HOUR_OF_DAY)
            val desiredMinute = startCal.get(Calendar.MINUTE)

            val firstMonthIndex = maxOf(
                startTotalMonths + 1,
                targetTotalMonths - MAX_RECURRING_BACKFILL_MONTHS + 1
            )

            for (mIdx in firstMonthIndex..targetTotalMonths) {
                val yr = mIdx / 12
                val mo = mIdx % 12
                val ym = String.format(Locale.US, "%04d-%02d", yr, mo + 1)
                val occId = recurringOccurrenceId(template.id, ym)

                if (occId in existingIds) continue
                if (occId in deletedExpenseIds) continue
                if ("${template.id}|$ym" in existingParentMonths) continue

                val occCal = Calendar.getInstance(timeZone).apply {
                    clear()
                    set(Calendar.YEAR, yr)
                    set(Calendar.MONTH, mo)
                    set(Calendar.DAY_OF_MONTH, 1)
                    val maxDay = getActualMaximum(Calendar.DAY_OF_MONTH)
                    set(Calendar.DAY_OF_MONTH, desiredDay.coerceAtMost(maxDay))
                    set(Calendar.HOUR_OF_DAY, desiredHour)
                    set(Calendar.MINUTE, desiredMinute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }

                // Only generate once the occurrence date has arrived (or is in a past month)
                if (mIdx == targetTotalMonths && occCal.timeInMillis > nowMs) continue

                generated += ExpenseEntity(
                    id = occId,
                    category = template.category,
                    amount = PosCalculations.round2(template.amount.coerceAtLeast(0.0)),
                    note = template.note,
                    dateEpochMs = occCal.timeInMillis,
                    paidBy = template.paidBy,
                    updatedAtMs = nowMs,
                    isRecurringMonthly = false,
                    recurringParentId = template.id,
                    recurringMonthKey = ym
                )
            }
        }

        return generated
    }
}
