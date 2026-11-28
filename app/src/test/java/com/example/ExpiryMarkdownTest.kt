package com.example

import com.example.data.local.ProductEntity
import com.example.data.local.StoreSettingsEntity
import com.example.data.model.ExpiryMarkdownEngine
import com.example.data.model.ExpiryMarkdownRule
import com.example.data.model.PosCalculations
import com.example.i18n.Translations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpiryMarkdownTest {

    private fun sampleProduct(
        id: String = "p1",
        price: Double = 100.0,
        expiryMs: Long?
    ) = ProductEntity(
        id = id,
        name = "Fresh Milk",
        sku = "MLK-1",
        barcode = "12345",
        category = "Dairy",
        price = price,
        cost = 60.0,
        stock = 10.0,
        minStock = 3.0,
        unit = "Bottle",
        expiryDateEpochMs = expiryMs
    )

    @Test
    fun suggestMarkdown_matchesTightestRuleAcross30d14d7dBoundaries() {
        val now = 1_750_000_000_000L
        val day = PosCalculations.MILLIS_PER_DAY
        val settings = StoreSettingsEntity(
            expiryMarkdownEnabled = true,
            expiryMarkdownRulesJson = ExpiryMarkdownRule.DEFAULT_RULES_JSON
        )

        // 5 days left -> matches 7d: 40%
        val s5 = ExpiryMarkdownEngine.suggestMarkdown(sampleProduct(expiryMs = now + 5 * day + 3600_000L), settings, now)
        assertNotNull(s5)
        assertEquals(40.0, s5!!.suggestedDiscountPercent, 0.01)
        assertEquals(60.0, s5.markdownPrice, 0.01)
        assertEquals(40.0, s5.savingsAmount, 0.01)

        // 10 days left -> matches 14d: 25%
        val s10 = ExpiryMarkdownEngine.suggestMarkdown(sampleProduct(expiryMs = now + 10 * day + 3600_000L), settings, now)
        assertNotNull(s10)
        assertEquals(25.0, s10!!.suggestedDiscountPercent, 0.01)
        assertEquals(75.0, s10.markdownPrice, 0.01)

        // 22 days left -> matches 30d: 10%
        val s22 = ExpiryMarkdownEngine.suggestMarkdown(sampleProduct(expiryMs = now + 22 * day + 3600_000L), settings, now)
        assertNotNull(s22)
        assertEquals(10.0, s22!!.suggestedDiscountPercent, 0.01)
        assertEquals(90.0, s22.markdownPrice, 0.01)

        // 45 days left -> healthy, no suggestion
        assertNull(ExpiryMarkdownEngine.suggestMarkdown(sampleProduct(expiryMs = now + 45 * day), settings, now))

        // Already expired -> must NOT suggest markdown for sale
        assertNull(ExpiryMarkdownEngine.suggestMarkdown(sampleProduct(expiryMs = now - day), settings, now))

        // No expiry date -> no suggestion
        assertNull(ExpiryMarkdownEngine.suggestMarkdown(sampleProduct(expiryMs = null), settings, now))
    }

    @Test
    fun suggestMarkdown_respectsDisabledFlagAndCustomRules() {
        val now = 1_750_000_000_000L
        val day = PosCalculations.MILLIS_PER_DAY
        val product = sampleProduct(price = 49.99, expiryMs = now + 2 * day + 3600_000L)

        val disabledSettings = StoreSettingsEntity(expiryMarkdownEnabled = false)
        assertNull(ExpiryMarkdownEngine.suggestMarkdown(product, disabledSettings, now))

        val customJson = ExpiryMarkdownRule.toJsonString(
            listOf(
                ExpiryMarkdownRule(daysThreshold = 3, discountPercent = 50.0),
                ExpiryMarkdownRule(daysThreshold = 20, discountPercent = 15.0)
            )
        )
        val customSettings = StoreSettingsEntity(
            expiryMarkdownEnabled = true,
            expiryMarkdownRulesJson = customJson
        )
        val suggestion = ExpiryMarkdownEngine.suggestMarkdown(product, customSettings, now)
        assertNotNull(suggestion)
        assertEquals(50.0, suggestion!!.suggestedDiscountPercent, 0.01)
        assertEquals(25.0, suggestion.markdownPrice, 0.01)
    }

    @Test
    fun rulesJson_roundTripAndCorruptFallback() {
        val rules = listOf(
            ExpiryMarkdownRule(daysThreshold = 7, discountPercent = 35.0),
            ExpiryMarkdownRule(daysThreshold = 21, discountPercent = 12.5),
            ExpiryMarkdownRule(daysThreshold = 7, discountPercent = 45.0) // duplicate day overrides
        )
        val json = ExpiryMarkdownRule.toJsonString(rules)
        val parsed = ExpiryMarkdownRule.parseRulesJson(json)
        assertEquals(2, parsed.size)
        // Sorted descending by daysThreshold
        assertEquals(21, parsed[0].daysThreshold)
        assertEquals(12.5, parsed[0].discountPercent, 0.01)
        assertEquals(7, parsed[1].daysThreshold)
        assertEquals(45.0, parsed[1].discountPercent, 0.01)

        // Corrupt JSON falls back cleanly to defaults (30d:10%, 14d:25%, 7d:40%)
        val fallback = ExpiryMarkdownRule.parseRulesJson("{not valid json")
        assertEquals(3, fallback.size)
        assertEquals(30, fallback[0].daysThreshold)
        assertEquals(7, fallback[2].daysThreshold)
    }

    @Test
    fun expiryMarkdownStrings_localizedInAllFiveLanguages() {
        listOf("en", "ar", "tl", "hi", "ur").forEach { code ->
            val s = Translations.forCode(code)
            assertTrue("Missing expiryAutoMarkdown for $code", s.expiryAutoMarkdown.isNotBlank())
            assertTrue("Missing applyMarkdownPrice for $code", s.applyMarkdownPrice.isNotBlank())
            assertTrue("Missing autoCartDiscountLabel for $code", s.autoCartDiscountLabel.isNotBlank())
            assertTrue("Missing saveRules for $code", s.saveRules.isNotBlank())
        }
    }
}
