package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

sealed class OpenFoodFactsResult {
    data class Found(
        val barcode: String,
        val name: String,
        val category: String,
        val suggestedUnit: String? = null,
        val brand: String? = null
    ) : OpenFoodFactsResult()

    data class NotFound(val barcode: String) : OpenFoodFactsResult()

    data class OfflineOrError(val reason: String) : OpenFoodFactsResult()
}

/**
 * Zero-cost, keyless product barcode lookup using the open-source Open Food Facts API v2.
 * Fails fast and degrades gracefully offline so manual entry always works seamlessly.
 */
object OpenFoodFactsClient {

    private val defaultHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun sanitizeBarcode(raw: String): String =
        raw.trim().filter { it.isLetterOrDigit() || it == '-' }.take(40)

    suspend fun lookupBarcode(
        rawBarcode: String,
        httpClient: OkHttpClient = defaultHttpClient
    ): OpenFoodFactsResult = withContext(Dispatchers.IO) {
        val barcode = sanitizeBarcode(rawBarcode)
        if (barcode.length < 4) {
            return@withContext OpenFoodFactsResult.NotFound(barcode)
        }

        val url = HttpUrl.Builder()
            .scheme("https")
            .host("world.openfoodfacts.org")
            .addPathSegment("api")
            .addPathSegment("v2")
            .addPathSegment("product")
            .addPathSegment("$barcode.json")
            .addQueryParameter("fields", "product_name,product_name_en,brands,categories,categories_tags,quantity")
            .build()

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "SwiftPOS-Android/1.0 (offline-first-pos)")
            .header("Accept", "application/json")
            .get()
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    return@withContext OpenFoodFactsResult.NotFound(barcode)
                }
                if (!response.isSuccessful) {
                    return@withContext OpenFoodFactsResult.OfflineOrError("Service unavailable (${response.code})")
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext OpenFoodFactsResult.NotFound(barcode)
                }
                parseProductJson(barcode, body)
            }
        } catch (e: IOException) {
            OpenFoodFactsResult.OfflineOrError("Offline or network timeout")
        } catch (e: Exception) {
            OpenFoodFactsResult.OfflineOrError(e.message ?: "Lookup error")
        }
    }

    fun parseProductJson(barcode: String, rawJson: String): OpenFoodFactsResult {
        return try {
            val root = JSONObject(rawJson)
            val status = root.optInt("status", 0)
            val productObj = root.optJSONObject("product")
            if (status != 1 || productObj == null) {
                return OpenFoodFactsResult.NotFound(barcode)
            }

            val primaryName = productObj.optString("product_name", "").trim()
                .ifBlank { productObj.optString("product_name_en", "").trim() }
            val brand = productObj.optString("brands", "")
                .split(",")
                .firstOrNull()
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            val quantity = productObj.optString("quantity", "").trim().takeIf { it.isNotBlank() }

            val combinedName = buildDisplayName(primaryName, brand, quantity)
            if (combinedName.isBlank()) {
                return OpenFoodFactsResult.NotFound(barcode)
            }

            val categoriesStr = productObj.optString("categories", "")
            val tags = buildList {
                val arr: JSONArray? = productObj.optJSONArray("categories_tags")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val tag = arr.optString(i, "").trim()
                        if (tag.isNotBlank()) add(tag)
                    }
                }
            }
            val category = mapCategory(categoriesStr, tags)
            val suggestedUnit = inferUnit(quantity, categoriesStr)

            OpenFoodFactsResult.Found(
                barcode = barcode,
                name = combinedName.take(120),
                category = category,
                suggestedUnit = suggestedUnit,
                brand = brand
            )
        } catch (_: Exception) {
            OpenFoodFactsResult.OfflineOrError("Invalid response format")
        }
    }

    internal fun buildDisplayName(name: String, brand: String?, quantity: String?): String {
        val base = when {
            name.isBlank() && !brand.isNullOrBlank() -> brand
            name.isNotBlank() && !brand.isNullOrBlank() &&
                !name.contains(brand, ignoreCase = true) -> "$brand $name"
            else -> name
        }.trim()
        if (base.isBlank()) return ""
        return if (!quantity.isNullOrBlank() && !base.contains(quantity, ignoreCase = true)) {
            "$base $quantity".trim()
        } else {
            base
        }
    }

    internal fun mapCategory(rawCategories: String, categoryTags: List<String>): String {
        val hay = (rawCategories + " " + categoryTags.joinToString(" ")).lowercase(Locale.US)
        return when {
            listOf("beverage", "drink", "water", "soda", "juice", "coffee", "tea", "cola", "energy-drink").any { hay.contains(it) } -> "Beverages"
            listOf("dairy", "milk", "cheese", "yogurt", "yoghurt", "butter", "cream", "egg").any { hay.contains(it) } -> "Dairy"
            listOf("bread", "bakery", "pastry", "cake", "bun", "croissant", "biscuit", "cookie").any { hay.contains(it) } -> "Bakery"
            listOf("snack", "chip", "crisp", "chocolate", "candy", "sweet", "confection", "cracker", "nut").any { hay.contains(it) } -> "Snacks"
            listOf("frozen", "ice-cream", "ice cream").any { hay.contains(it) } -> "Frozen"
            listOf("soap", "shampoo", "toothpaste", "hygiene", "cosmetic", "personal-care", "deodorant", "lotion").any { hay.contains(it) } -> "Personal Care"
            listOf("detergent", "cleaning", "household", "dishwash", "tissue", "paper-towel").any { hay.contains(it) } -> "Household"
            listOf("rice", "noodle", "pasta", "oil", "sugar", "flour", "sauce", "canned", "condiment", "spice", "cereal", "grain", "food", "grocery").any { hay.contains(it) } -> "Grocery"
            else -> {
                val firstReadable = rawCategories.split(",")
                    .map { it.trim().removePrefix("en:").replace('-', ' ').trim() }
                    .firstOrNull { it.length in 3..28 && !it.contains(':') }
                firstReadable?.replaceFirstChar { ch -> ch.titlecase(Locale.US) } ?: "General"
            }
        }
    }

    internal fun inferUnit(quantity: String?, rawCategories: String): String? {
        val q = quantity?.lowercase(Locale.US).orEmpty()
        val c = rawCategories.lowercase(Locale.US)
        return when {
            q.contains("ml") || q.contains("cl") || c.contains("bottle") || c.contains("water") -> "Bottle"
            Regex("""\b\d+(\.\d+)?\s*l\b""").containsMatchIn(q) -> "Liter"
            q.contains("kg") -> "Kg"
            Regex("""\b\d+\s*g\b""").containsMatchIn(q) -> "Pack"
            c.contains("sachet") -> "Sachet"
            else -> null
        }
    }
}
