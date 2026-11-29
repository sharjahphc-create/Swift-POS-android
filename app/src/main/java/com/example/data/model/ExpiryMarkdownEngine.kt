package com.example.data.model

import androidx.compose.runtime.Immutable
import com.example.data.local.BatchEntity
import com.example.data.local.ProductEntity
import com.example.data.local.StoreSettingsEntity
import org.json.JSONArray
import org.json.JSONObject

@Immutable
data class ExpiryMarkdownRule(
    val daysThreshold: Int,
    val discountPercent: Double
) {
    companion object {
        val defaultRules: List<ExpiryMarkdownRule> = listOf(
            ExpiryMarkdownRule(daysThreshold = 30, discountPercent = 10.0),
            ExpiryMarkdownRule(daysThreshold = 14, discountPercent = 25.0),
            ExpiryMarkdownRule(daysThreshold = 7, discountPercent = 40.0)
        )

        const val DEFAULT_RULES_JSON: String =
            """[{"days":30,"percent":10},{"days":14,"percent":25},{"days":7,"percent":40}]"""

        fun parseRulesJson(rawJson: String?): List<ExpiryMarkdownRule> {
            if (rawJson.isNullOrBlank()) return defaultRules
            return try {
                val arr = JSONArray(rawJson)
                val parsed = linkedMapOf<Int, ExpiryMarkdownRule>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val days = obj.optInt("days", -1)
                    val pct = obj.optDouble("percent", -1.0)
                    if (days in 1..365 && !pct.isNaN() && pct in 1.0..95.0) {
                        parsed[days] = ExpiryMarkdownRule(
                            daysThreshold = days,
                            discountPercent = PosCalculations.round2(pct)
                        )
                    }
                }
                if (parsed.isEmpty()) defaultRules
                else parsed.values.sortedByDescending { it.daysThreshold }
            } catch (_: Exception) {
                defaultRules
            }
        }

        fun toJsonString(rules: List<ExpiryMarkdownRule>): String {
            val cleaned = rules
                .filter { it.daysThreshold in 1..365 && it.discountPercent in 1.0..95.0 }
                .associateBy { it.daysThreshold }
                .values
                .sortedByDescending { it.daysThreshold }
            val effective = cleaned.ifEmpty { defaultRules }
            val arr = JSONArray()
            for (rule in effective) {
                arr.put(
                    JSONObject().apply {
                        put("days", rule.daysThreshold)
                        put("percent", PosCalculations.round2(rule.discountPercent))
                    }
                )
            }
            return arr.toString()
        }
    }
}

@Immutable
data class ExpiryMarkdownSuggestion(
    val productId: String,
    val productName: String,
    val currentPrice: Double,
    val daysRemaining: Int,
    val matchedRule: ExpiryMarkdownRule,
    val suggestedDiscountPercent: Double,
    val markdownPrice: Double,
    val savingsAmount: Double,
    val batchId: String? = null
)

/**
 * 100% on-device Expiry Auto-Markdown rules engine.
 * Evaluates configurable near-expiry discount tiers (default: 30d -> 10%, 14d -> 25%, 7d -> 40%)
 * and computes suggested shelf markdown prices or automatic cart line discounts.
 */
object ExpiryMarkdownEngine {

    fun calculateMarkdownPrice(currentPrice: Double, discountPercent: Double): Double {
        if (currentPrice <= 0.0) return 0.0
        val safePct = discountPercent.coerceIn(0.0, 95.0)
        return PosCalculations.round2((currentPrice * (1.0 - safePct / 100.0)).coerceAtLeast(0.0))
    }

    fun maxConfiguredAlertDays(settings: StoreSettingsEntity): Int {
        if (!settings.expiryMarkdownEnabled) return 30
        val rules = ExpiryMarkdownRule.parseRulesJson(settings.expiryMarkdownRulesJson)
        return maxOf(30, rules.maxOfOrNull { it.daysThreshold } ?: 30)
    }

    fun suggestMarkdownForBatch(
        product: ProductEntity,
        batch: BatchEntity,
        settings: StoreSettingsEntity,
        nowMs: Long = System.currentTimeMillis()
    ): ExpiryMarkdownSuggestion? {
        if (batch.quantity <= 0.0001) return null
        return suggestMarkdown(
            productId = product.id,
            productName = product.name,
            currentPrice = product.price,
            expiryDateEpochMs = batch.expiryDateEpochMs,
            enabled = settings.expiryMarkdownEnabled,
            rules = ExpiryMarkdownRule.parseRulesJson(settings.expiryMarkdownRulesJson),
            nowMs = nowMs
        )?.copy(batchId = batch.id)
    }

    fun bestMarkdownForBatches(
        product: ProductEntity,
        batches: List<BatchEntity>,
        settings: StoreSettingsEntity,
        nowMs: Long = System.currentTimeMillis()
    ): ExpiryMarkdownSuggestion? {
        val active = batches.filter { it.productId == product.id && it.quantity > 0.0001 }
        if (active.isEmpty()) return suggestMarkdown(product, settings, nowMs)
        return active
            .mapNotNull { suggestMarkdownForBatch(product, it, settings, nowMs) }
            .maxByOrNull { it.suggestedDiscountPercent }
    }

    fun suggestMarkdown(
        product: ProductEntity,
        settings: StoreSettingsEntity,
        nowMs: Long = System.currentTimeMillis()
    ): ExpiryMarkdownSuggestion? {
        return suggestMarkdown(
            productId = product.id,
            productName = product.name,
            currentPrice = product.price,
            expiryDateEpochMs = product.expiryDateEpochMs,
            enabled = settings.expiryMarkdownEnabled,
            rules = ExpiryMarkdownRule.parseRulesJson(settings.expiryMarkdownRulesJson),
            nowMs = nowMs
        )
    }

    fun suggestMarkdown(
        productId: String,
        productName: String,
        currentPrice: Double,
        expiryDateEpochMs: Long?,
        enabled: Boolean,
        rules: List<ExpiryMarkdownRule>,
        nowMs: Long = System.currentTimeMillis()
    ): ExpiryMarkdownSuggestion? {
        if (!enabled || expiryDateEpochMs == null || currentPrice <= 0.0) return null
        // Already-expired products should never be auto-discounted for sale
        if (PosCalculations.isExpired(expiryDateEpochMs, nowMs)) return null

        val daysRemaining = PosCalculations.daysUntilExpiry(expiryDateEpochMs, nowMs)
        if (daysRemaining < 0) return null

        // Pick the tightest (smallest daysThreshold) matching tier so 5d left triggers 7d:40% instead of 30d:10%
        val matched = rules
            .filter { it.daysThreshold in 1..365 && it.discountPercent in 1.0..95.0 }
            .filter { daysRemaining <= it.daysThreshold }
            .minByOrNull { it.daysThreshold }
            ?: return null

        val discounted = calculateMarkdownPrice(currentPrice, matched.discountPercent)
        val savings = PosCalculations.round2((currentPrice - discounted).coerceAtLeast(0.0))
        return ExpiryMarkdownSuggestion(
            productId = productId,
            productName = productName,
            currentPrice = PosCalculations.round2(currentPrice),
            daysRemaining = daysRemaining,
            matchedRule = matched,
            suggestedDiscountPercent = matched.discountPercent,
            markdownPrice = discounted,
            savingsAmount = savings
        )
    }
}
