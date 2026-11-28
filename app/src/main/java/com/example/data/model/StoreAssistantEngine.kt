package com.example.data.model

import androidx.compose.runtime.Immutable
import com.example.data.local.CreditCustomerEntity
import com.example.data.local.CreditPaymentEntity
import com.example.data.local.ProductEntity
import com.example.data.local.SaleEntity
import com.example.i18n.AppStrings
import com.example.i18n.SupportedLocales
import com.example.util.SmsHelper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

enum class StoreIntent {
    BEST_SELLERS_WEEK,
    WHO_OWES_MOST,
    PROFIT_TODAY,
    WHAT_TO_RESTOCK,
    EXPIRES_SOON,
    SALES_TODAY,
    UNKNOWN
}

@Immutable
data class AssistantBarItem(
    val label: String,
    val value: Double,
    val formattedValue: String,
    val isAlert: Boolean = false
)

@Immutable
data class AssistantListRow(
    val title: String,
    val subtitle: String,
    val valueText: String,
    val isAlert: Boolean = false
)

@Immutable
data class AssistantAnswer(
    val intent: StoreIntent,
    val headline: String,
    val subtitle: String? = null,
    val bars: List<AssistantBarItem> = emptyList(),
    val rows: List<AssistantListRow> = emptyList(),
    val suggestions: List<String> = emptyList()
)

@Immutable
data class IntentMatchResult(
    val intent: StoreIntent,
    val score: Int,
    val rankedAlternatives: List<StoreIntent>
)

/**
 * 100% offline, zero-cost multilingual intent parser & local store query engine.
 * Supports English, Arabic, Filipino/Tagalog, Hindi, and Urdu with keyword + fuzzy typo matching.
 */
object StoreAssistantEngine {

    private data class IntentRule(
        val intent: StoreIntent,
        val phrases: List<String>,
        val keywords: List<String>
    )

    private val intentRules: List<IntentRule> = listOf(
        IntentRule(
            intent = StoreIntent.BEST_SELLERS_WEEK,
            phrases = listOf(
                "best seller", "best sellers", "top seller", "top selling", "most sold", "most popular",
                "pinakamabenta", "malakas benta", "malakas mabenta", "mabili",
                "الاكثر مبيعا", "اكثر مبيعا", "افضل المنتجات", "الاكثر طلبا",
                "सबसे ज्यादा बिका", "सबसे ज्यादा बिकने", "टॉप प्रोडक्ट", "sabse zyada bika",
                "سب سے زیادہ فروخت", "سب سے زیادہ بکنے", "زیادہ فروخت"
            ),
            keywords = listOf(
                "best", "seller", "sellers", "top", "popular", "week", "weekly", "bestseller", "bestsellers",
                "pinakamabenta", "mabenta", "mabili", "linggo",
                "الاكثر", "مبيعا", "اسبوع", "الاسبوع", "افضل",
                "बिका", "बिकने", "हफ्ते", "सप्ताह", "टॉप", "zyada", "hafta",
                "فروخت", "بکنے", "ہفتے", "بہترین"
            )
        ),
        IntentRule(
            intent = StoreIntent.WHO_OWES_MOST,
            phrases = listOf(
                "who owes", "owes me", "most debt", "unpaid credit", "top debtor", "credit balance",
                "may utang", "malaking utang", "pinakamalaking utang", "sino utang", "hindi bayad",
                "اكبر دين", "من عليه دين", "الديون", "الاجل", "غير مدفوع", "عملاء الاجل",
                "किस पर उधार", "ज्यादा उधार", "बाकी उधार", "उधार खाता", "kis par udhar", "baki udhar",
                "زیادہ ادھار", "ادھار کس پر", "باقی ادھار", "قرض", "واجب الادا"
            ),
            keywords = listOf(
                "owe", "owes", "owed", "debt", "debtor", "debtors", "credit", "credits", "unpaid", "overdue", "ledger", "balance",
                "utang", "pautang", "mayutang", "sino", "bayad", "singil",
                "دين", "ديون", "الديون", "اجل", "الاجل", "مديون", "مدفوع",
                "उधार", "बकाया", "कर्ज", "खाता", "udhar", "bakaya", "karz",
                "ادھار", "بقایا", "قرض", "کھاتہ", "کس"
            )
        ),
        IntentRule(
            intent = StoreIntent.PROFIT_TODAY,
            phrases = listOf(
                "profit today", "today profit", "gross profit", "net profit", "profit margin", "how much did i make", "earnings today",
                "kita ngayon", "kita ngayong araw", "magkano kita", "tubo ngayon",
                "الربح اليوم", "ربح اليوم", "ارباح اليوم", "هامش الربح", "كم ربحت",
                "आज का लाभ", "आज का मुनाफा", "लाभ आज", "aaj ka labh", "aaj ka munafa", "munafa",
                "آج کا منافع", "منافع آج", "نفع آج", "کمائی"
            ),
            keywords = listOf(
                "profit", "profits", "margin", "earn", "earned", "earnings", "income", "gain",
                "kita", "tubo", "puhunan", "kinikita",
                "ربح", "الربح", "ارباح", "هامش", "مكسب",
                "लाभ", "मुनाफा", "कमाई", "मार्जिन", "labh", "munafa", "kamai",
                "منافع", "نفع", "کمائی", "مارجن"
            )
        ),
        IntentRule(
            intent = StoreIntent.WHAT_TO_RESTOCK,
            phrases = listOf(
                "what to restock", "need to restock", "low stock", "out of stock", "running low", "order list", "reorder",
                "kailangan i-restock", "ubos na", "paubos", "konting stock", "kulang stock",
                "اعاده تخزين", "مخزون منخفض", "نفاد المخزون", "نقص المخزون", "المنتجات الناقصه",
                "क्या रीस्टॉक", "कम स्टॉक", "स्टॉक खत्म", "स्टॉक कम", "kam stock", "restock",
                "ری اسٹاک", "کم اسٹاک", "اسٹاک ختم", "اسٹاک کم"
            ),
            keywords = listOf(
                "restock", "reorder", "low", "stock", "stocks", "inventory", "empty", "out", "shortage", "replenish", "order",
                "paubos", "ubos", "konti", "kulang", "imbentaryo", "bili",
                "تخزين", "مخزون", "المخزون", "منخفض", "ناقص", "نفد", "شراء",
                "रीस्टॉक", "स्टॉक", "खत्म", "कम", "इन्वेंटरी", "khatam",
                "اسٹاک", "ختم", "کم", "ری"
            )
        ),
        IntentRule(
            intent = StoreIntent.EXPIRES_SOON,
            phrases = listOf(
                "expires soon", "expire soon", "expiring soon", "what expires", "expiry date", "about to expire", "expired items",
                "malapit ma-expire", "malapit maexpire", "paso na", "mag-eexpire",
                "ينتهي قريبا", "تنتهي قريبا", "منتهي الصلاحيه", "تاريخ الصلاحيه", "صلاحيه",
                "जल्द एक्सपायर", "एक्सपायर होने", "एक्सपायरी", "जल्दी खराब", "expire hone",
                "جلد ایکسپائر", "ایکسپائر ہونے", "میعاد ختم", "تاریخ تنسیخ"
            ),
            keywords = listOf(
                "expire", "expires", "expired", "expiring", "expiry", "expiration", "spoil", "spoiling", "perishable",
                "maexpire", "paso", "bulok", "expir",
                "ينتهي", "تنتهي", "منتهي", "صلاحيه", "الصلاحيه", "قريبا",
                "एक्सपायर", "एक्सपायरी", "खराब", "तारीख",
                "ایکسپائر", "میعاد", "خراب", "ختم"
            )
        ),
        IntentRule(
            intent = StoreIntent.SALES_TODAY,
            phrases = listOf(
                "sales today", "today sales", "revenue today", "how much sold today", "total sales today", "orders today",
                "benta ngayon", "benta ngayong araw", "magkano benta",
                "مبيعات اليوم", "المبيعات اليوم", "كم بعنا اليوم", "ايرادات اليوم",
                "आज की बिक्री", "आज बिक्री", "कुल बिक्री", "aaj ki bikri", "bikri",
                "آج کی فروخت", "کل فروخت", "آج فروخت"
            ),
            keywords = listOf(
                "sales", "sale", "revenue", "sold", "turnover", "orders", "cash",
                "benta", "nabenta",
                "مبيعات", "المبيعات", "ايرادات", "طلبات",
                "बिक्री", "सेल", "ऑर्डर", "bikri",
                "فروخت", "آمدنی", "آرڈر"
            )
        )
    )

    fun defaultSuggestionChips(strings: AppStrings): List<String> = listOf(
        strings.chipBestSellers,
        strings.chipWhoOwesMost,
        strings.chipProfitToday,
        strings.chipWhatToRestock,
        strings.chipExpiresSoon,
        strings.chipSalesToday
    )

    fun suggestionTextForIntent(intent: StoreIntent, strings: AppStrings): String = when (intent) {
        StoreIntent.BEST_SELLERS_WEEK -> strings.chipBestSellers
        StoreIntent.WHO_OWES_MOST -> strings.chipWhoOwesMost
        StoreIntent.PROFIT_TODAY -> strings.chipProfitToday
        StoreIntent.WHAT_TO_RESTOCK -> strings.chipWhatToRestock
        StoreIntent.EXPIRES_SOON -> strings.chipExpiresSoon
        StoreIntent.SALES_TODAY -> strings.chipSalesToday
        StoreIntent.UNKNOWN -> strings.chipBestSellers
    }

    fun normalizeText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.lowercase(Locale.ROOT)) {
            val mapped = when (ch) {
                'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                'ة' -> 'ه'
                'ى' -> 'ي'
                'ؤ' -> 'و'
                'ئ' -> 'ي'
                '؟', '?', '!', ',', '.', '،', ';', ':', '"', '\'', '(', ')', '[', ']', '/', '\\', '-' -> ' '
                else -> ch
            }
            // Strip Arabic/Urdu diacritics (harakat)
            if (mapped in '\u064B'..'\u065F' || mapped == '\u0670') continue
            sb.append(mapped)
        }
        return sb.toString().trim().replace(Regex("\\s+"), " ")
    }

    fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        if (abs(a.length - b.length) > 3) return abs(a.length - b.length)

        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..b.length) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = min(
                    min(curr[j - 1] + 1, prev[j] + 1),
                    prev[j - 1] + cost
                )
            }
            for (j in 0..b.length) prev[j] = curr[j]
        }
        return prev[b.length]
    }

    fun parseIntent(query: String): IntentMatchResult {
        val normalized = normalizeText(query)
        if (normalized.isBlank()) {
            return IntentMatchResult(
                intent = StoreIntent.UNKNOWN,
                score = 0,
                rankedAlternatives = listOf(
                    StoreIntent.BEST_SELLERS_WEEK,
                    StoreIntent.WHO_OWES_MOST,
                    StoreIntent.PROFIT_TODAY,
                    StoreIntent.WHAT_TO_RESTOCK,
                    StoreIntent.EXPIRES_SOON
                )
            )
        }
        val tokens = normalized.split(' ').filter { it.isNotBlank() }

        val scores = linkedMapOf<StoreIntent, Int>()
        for (rule in intentRules) {
            var score = 0
            // 1. Phrase match (highest signal)
            for (phrase in rule.phrases) {
                val normPhrase = normalizeText(phrase)
                if (normPhrase.isNotBlank() && normalized.contains(normPhrase)) {
                    score += 12
                }
            }
            // 2. Exact & fuzzy token matches
            for (tok in tokens) {
                var bestTokScore = 0
                for (kw in rule.keywords) {
                    val normKw = normalizeText(kw)
                    if (normKw.isBlank()) continue
                    if (tok == normKw) {
                        bestTokScore = maxOf(bestTokScore, 6)
                        break
                    }
                    if (tok.length >= 4 && normKw.length >= 4) {
                        if (tok.startsWith(normKw) || normKw.startsWith(tok)) {
                            bestTokScore = maxOf(bestTokScore, 5)
                        } else {
                            val dist = levenshteinDistance(tok, normKw)
                            val maxAllowed = if (maxOf(tok.length, normKw.length) >= 7) 2 else 1
                            if (dist <= maxAllowed) {
                                val fuzzyScore = if (dist == 1) 5 else 3
                                bestTokScore = maxOf(bestTokScore, fuzzyScore)
                            }
                        }
                    }
                }
                score += bestTokScore
            }
            scores[rule.intent] = score
        }

        // Disambiguate PROFIT_TODAY vs SALES_TODAY if profit keywords are present
        val profitScore = scores[StoreIntent.PROFIT_TODAY] ?: 0
        val salesScore = scores[StoreIntent.SALES_TODAY] ?: 0
        if (profitScore >= 6 && salesScore >= 6 && profitScore >= salesScore - 2) {
            scores[StoreIntent.PROFIT_TODAY] = profitScore + 3
        }

        val ranked = scores.entries.sortedByDescending { it.value }
        val top = ranked.firstOrNull()
        val winningIntent = if (top != null && top.value >= 5) top.key else StoreIntent.UNKNOWN
        val alternatives = ranked.filter { it.value > 0 }.map { it.key }.ifEmpty {
            listOf(
                StoreIntent.BEST_SELLERS_WEEK,
                StoreIntent.WHO_OWES_MOST,
                StoreIntent.PROFIT_TODAY,
                StoreIntent.WHAT_TO_RESTOCK,
                StoreIntent.EXPIRES_SOON
            )
        }
        return IntentMatchResult(
            intent = winningIntent,
            score = top?.value ?: 0,
            rankedAlternatives = alternatives.take(4)
        )
    }

    fun answerQuestion(
        query: String,
        products: List<ProductEntity>,
        sales: List<SaleEntity>,
        creditPayments: List<CreditPaymentEntity>,
        creditCustomers: List<CreditCustomerEntity>,
        currencyCode: String,
        strings: AppStrings,
        nowMs: Long = System.currentTimeMillis()
    ): AssistantAnswer {
        val match = parseIntent(query)
        return when (match.intent) {
            StoreIntent.BEST_SELLERS_WEEK -> answerBestSellersWeek(sales, currencyCode, strings, nowMs)
            StoreIntent.WHO_OWES_MOST -> answerWhoOwesMost(sales, creditPayments, creditCustomers, currencyCode, strings, nowMs)
            StoreIntent.PROFIT_TODAY -> answerProfitToday(sales, currencyCode, strings, nowMs)
            StoreIntent.WHAT_TO_RESTOCK -> answerWhatToRestock(products, strings)
            StoreIntent.EXPIRES_SOON -> answerExpiresSoon(products, strings, nowMs)
            StoreIntent.SALES_TODAY -> answerSalesToday(sales, currencyCode, strings, nowMs)
            StoreIntent.UNKNOWN -> {
                val closeChips = match.rankedAlternatives.map { suggestionTextForIntent(it, strings) }.distinct()
                val finalSuggestions = if (closeChips.size >= 3) closeChips else defaultSuggestionChips(strings)
                AssistantAnswer(
                    intent = StoreIntent.UNKNOWN,
                    headline = strings.didYouMean,
                    suggestions = finalSuggestions
                )
            }
        }
    }

    private fun startOfTodayMs(nowMs: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun answerBestSellersWeek(
        sales: List<SaleEntity>,
        currencyCode: String,
        strings: AppStrings,
        nowMs: Long
    ): AssistantAnswer {
        val cutoff = nowMs - 7L * PosCalculations.MILLIS_PER_DAY
        val weekSales = sales.filter { it.timestampMs >= cutoff }
        if (weekSales.isEmpty()) {
            return AssistantAnswer(
                intent = StoreIntent.BEST_SELLERS_WEEK,
                headline = "${strings.chipBestSellers}: 0",
                subtitle = "No sales recorded in the last 7 days.",
                suggestions = listOf(strings.chipWhatToRestock, strings.chipWhoOwesMost)
            )
        }
        data class Acc(val name: String, val unit: String, var qty: Double = 0.0, var rev: Double = 0.0)
        val map = linkedMapOf<String, Acc>()
        weekSales.forEach { sale ->
            sale.parsedItems.forEach { item ->
                val netQty = item.remainingRefundableQty
                if (netQty <= 0.0) return@forEach
                val ratio = if (item.quantity > 0.0) (netQty / item.quantity).coerceIn(0.0, 1.0) else 0.0
                val key = "${item.name.lowercase(Locale.US)}|${item.unit}"
                val acc = map.getOrPut(key) { Acc(item.name, item.unit) }
                acc.qty += netQty
                acc.rev += item.lineNet * ratio
            }
        }
        val top5 = map.values.sortedByDescending { it.qty }.take(5)
        if (top5.isEmpty()) {
            return AssistantAnswer(
                intent = StoreIntent.BEST_SELLERS_WEEK,
                headline = "${strings.chipBestSellers}: 0",
                subtitle = "All items sold this week were refunded."
            )
        }
        val leader = top5.first()
        val totalRev = weekSales.sumOf { (it.total - it.refundedAmount).coerceAtLeast(0.0) }
        return AssistantAnswer(
            intent = StoreIntent.BEST_SELLERS_WEEK,
            headline = "#1 ${leader.name} (${SmsHelper.formatQuantity(leader.qty)} ${leader.unit})",
            subtitle = "${weekSales.size} orders • ${SupportedLocales.formatMoney(totalRev, currencyCode)} (${strings.days7})",
            bars = top5.map {
                AssistantBarItem(
                    label = it.name,
                    value = it.qty,
                    formattedValue = "${SmsHelper.formatQuantity(it.qty)} ${it.unit}"
                )
            },
            rows = top5.mapIndexed { idx, item ->
                AssistantListRow(
                    title = "${idx + 1}. ${item.name}",
                    subtitle = "${SmsHelper.formatQuantity(item.qty)} ${item.unit} sold",
                    valueText = SupportedLocales.formatMoney(item.rev, currencyCode)
                )
            }
        )
    }

    private fun answerWhoOwesMost(
        sales: List<SaleEntity>,
        creditPayments: List<CreditPaymentEntity>,
        creditCustomers: List<CreditCustomerEntity>,
        currencyCode: String,
        strings: AppStrings,
        nowMs: Long
    ): AssistantAnswer {
        val accounts = PosCalculations.buildCustomerLedgerAccounts(sales, creditPayments, creditCustomers, nowMs)
            .filter { it.currentBalance > 0.005 }
            .sortedByDescending { it.currentBalance }

        if (accounts.isEmpty()) {
            return AssistantAnswer(
                intent = StoreIntent.WHO_OWES_MOST,
                headline = "${strings.unpaidCreditsTotal}: ${SupportedLocales.formatMoney(0.0, currencyCode)}",
                subtitle = "Great news — no customers currently owe unpaid utang."
            )
        }
        val totalOwed = accounts.sumOf { it.currentBalance }
        val overdueCount = accounts.count { it.isOverdue }
        val top5 = accounts.take(5)
        val top = top5.first()
        val sub = buildString {
            append("${accounts.size} customer(s) • Total ${SupportedLocales.formatMoney(totalOwed, currencyCode)}")
            if (overdueCount > 0) append(" • $overdueCount ${strings.overdue}")
        }
        return AssistantAnswer(
            intent = StoreIntent.WHO_OWES_MOST,
            headline = "${top.customerName}: ${SupportedLocales.formatMoney(top.currentBalance, currencyCode)}",
            subtitle = sub,
            bars = top5.map {
                AssistantBarItem(
                    label = it.customerName,
                    value = it.currentBalance,
                    formattedValue = SupportedLocales.formatMoney(it.currentBalance, currencyCode),
                    isAlert = it.isOverdue
                )
            },
            rows = top5.map { acct ->
                val statusTag = if (acct.isOverdue) "${strings.overdue} • " else ""
                AssistantListRow(
                    title = acct.customerName,
                    subtitle = "$statusTag${acct.unpaidSalesCount} unpaid • ${acct.customerPhone.ifBlank { "No phone" }}",
                    valueText = SupportedLocales.formatMoney(acct.currentBalance, currencyCode),
                    isAlert = acct.isOverdue
                )
            }
        )
    }

    private fun answerProfitToday(
        sales: List<SaleEntity>,
        currencyCode: String,
        strings: AppStrings,
        nowMs: Long
    ): AssistantAnswer {
        val todayStart = startOfTodayMs(nowMs)
        val todaySales = sales.filter { it.timestampMs >= todayStart }
        if (todaySales.isEmpty()) {
            return AssistantAnswer(
                intent = StoreIntent.PROFIT_TODAY,
                headline = "${strings.grossProfit} (${strings.today}): ${SupportedLocales.formatMoney(0.0, currencyCode)}",
                subtitle = "No sales recorded today yet.",
                suggestions = listOf(strings.chipBestSellers, strings.chipWhoOwesMost)
            )
        }
        val summary = PosCalculations.calculatePeriodProfitSummary(todaySales)
        val topProfitable = PosCalculations.calculateMostProfitableProducts(todaySales, limit = 3)
        val marginStr = String.format(Locale.US, "%.1f%%", summary.marginPercent)
        return AssistantAnswer(
            intent = StoreIntent.PROFIT_TODAY,
            headline = "${strings.grossProfit}: ${SupportedLocales.formatMoney(summary.grossProfit, currencyCode)} ($marginStr)",
            subtitle = "${todaySales.size} orders • ${strings.netRevenue}: ${SupportedLocales.formatMoney(summary.netRevenueExclVat, currencyCode)} • ${strings.costLabel}: ${SupportedLocales.formatMoney(summary.totalCost, currencyCode)}",
            bars = listOf(
                AssistantBarItem(strings.netRevenue, summary.netRevenueExclVat, SupportedLocales.formatMoney(summary.netRevenueExclVat, currencyCode)),
                AssistantBarItem(strings.costLabel, summary.totalCost, SupportedLocales.formatMoney(summary.totalCost, currencyCode)),
                AssistantBarItem(
                    strings.grossProfit,
                    summary.grossProfit.coerceAtLeast(0.0),
                    SupportedLocales.formatMoney(summary.grossProfit, currencyCode),
                    isAlert = summary.grossProfit < 0.0
                )
            ),
            rows = topProfitable.map { p ->
                AssistantListRow(
                    title = p.name,
                    subtitle = "${SmsHelper.formatQuantity(p.netQuantitySold)} ${p.unit} • ${strings.marginLabel}: ${String.format(Locale.US, "%.1f%%", p.marginPercent)}",
                    valueText = SupportedLocales.formatMoney(p.grossProfit, currencyCode),
                    isAlert = p.grossProfit < 0.0
                )
            }
        )
    }

    private fun answerWhatToRestock(
        products: List<ProductEntity>,
        strings: AppStrings
    ): AssistantAnswer {
        val lowItems = products
            .filter { it.stock <= it.minStock }
            .sortedWith(compareBy<ProductEntity> { it.stock <= 0.0 }.reversed().thenBy { it.stock - it.minStock })

        if (lowItems.isEmpty()) {
            return AssistantAnswer(
                intent = StoreIntent.WHAT_TO_RESTOCK,
                headline = "${strings.lowStock}: 0",
                subtitle = "All ${products.size} products are above minimum stock levels."
            )
        }
        val outCount = lowItems.count { it.stock <= 0.0001 }
        val top6 = lowItems.take(6)
        return AssistantAnswer(
            intent = StoreIntent.WHAT_TO_RESTOCK,
            headline = "${lowItems.size} item(s) need restock ($outCount out of stock)",
            subtitle = "Sorted by lowest remaining stock vs minimum threshold.",
            rows = top6.map { p ->
                val suggestedOrder = ((p.minStock * 2.0) - p.stock).coerceAtLeast(1.0)
                val statusPrefix = if (p.stock <= 0.0001) "OUT • " else ""
                AssistantListRow(
                    title = p.name,
                    subtitle = "${statusPrefix}Min ${SmsHelper.formatQuantity(p.minStock)} • Suggest +${SmsHelper.formatQuantity(suggestedOrder)} ${p.unit}",
                    valueText = "${SmsHelper.formatQuantity(p.stock)} ${p.unit}",
                    isAlert = true
                )
            }
        )
    }

    private fun answerExpiresSoon(
        products: List<ProductEntity>,
        strings: AppStrings,
        nowMs: Long
    ): AssistantAnswer {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val expiring = products
            .mapNotNull { p ->
                val exp = p.expiryDateEpochMs ?: return@mapNotNull null
                if (!PosCalculations.isExpiringWithin30Days(exp, nowMs)) return@mapNotNull null
                val days = PosCalculations.daysUntilExpiry(exp, nowMs)
                Triple(p, exp, days)
            }
            .sortedBy { it.second }

        if (expiring.isEmpty()) {
            return AssistantAnswer(
                intent = StoreIntent.EXPIRES_SOON,
                headline = "${strings.expiringSoon}: 0",
                subtitle = "No products are expired or expiring within the next 30 days."
            )
        }
        val expiredCount = expiring.count { it.second < nowMs }
        return AssistantAnswer(
            intent = StoreIntent.EXPIRES_SOON,
            headline = "${expiring.size} item(s) expiring within 30 days ($expiredCount expired)",
            subtitle = "Review items closest to expiry first to avoid stock loss.",
            rows = expiring.take(6).map { (p, exp, days) ->
                val badge = if (exp < nowMs) strings.expired else "${days}d left"
                AssistantListRow(
                    title = p.name,
                    subtitle = "Exp: ${dateFmt.format(Date(exp))} • Stock: ${SmsHelper.formatQuantity(p.stock)} ${p.unit}",
                    valueText = badge,
                    isAlert = exp < nowMs || days <= 7
                )
            }
        )
    }

    private fun answerSalesToday(
        sales: List<SaleEntity>,
        currencyCode: String,
        strings: AppStrings,
        nowMs: Long
    ): AssistantAnswer {
        val todayStart = startOfTodayMs(nowMs)
        val todaySales = sales.filter { it.timestampMs >= todayStart }
        if (todaySales.isEmpty()) {
            return AssistantAnswer(
                intent = StoreIntent.SALES_TODAY,
                headline = "${strings.chipSalesToday}: ${SupportedLocales.formatMoney(0.0, currencyCode)}",
                subtitle = "0 orders completed today so far.",
                suggestions = listOf(strings.chipBestSellers, strings.chipWhatToRestock)
            )
        }
        val gross = todaySales.sumOf { it.total }
        val refunds = todaySales.sumOf { it.refundedAmount }
        val net = (gross - refunds).coerceAtLeast(0.0)
        val cash = todaySales.sumOf { it.cashPaid }
        val card = todaySales.sumOf { it.cardPaid }
        val credit = todaySales.sumOf { it.creditAmount }

        return AssistantAnswer(
            intent = StoreIntent.SALES_TODAY,
            headline = "${strings.chipSalesToday}: ${SupportedLocales.formatMoney(net, currencyCode)}",
            subtitle = "${todaySales.size} orders • ${strings.grossSales}: ${SupportedLocales.formatMoney(gross, currencyCode)}",
            bars = listOf(
                AssistantBarItem(strings.cash, cash, SupportedLocales.formatMoney(cash, currencyCode)),
                AssistantBarItem(strings.card, card, SupportedLocales.formatMoney(card, currencyCode)),
                AssistantBarItem(strings.creditUtang, credit, SupportedLocales.formatMoney(credit, currencyCode), isAlert = credit > 0.0)
            ).filter { it.value > 0.005 },
            rows = listOf(
                AssistantListRow(strings.cash, "Cash collected today", SupportedLocales.formatMoney(cash, currencyCode)),
                AssistantListRow(strings.card, "Card collected today", SupportedLocales.formatMoney(card, currencyCode)),
                AssistantListRow(strings.creditUtang, "Credit issued today", SupportedLocales.formatMoney(credit, currencyCode), isAlert = credit > 0.0)
            )
        )
    }
}
