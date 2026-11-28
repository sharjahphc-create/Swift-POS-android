package com.example.data.model

import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@Immutable
data class QrWalletConfig(
    val id: String = "qr_${UUID.randomUUID().toString().replace("-", "").take(10)}",
    val name: String,
    val accountNote: String = "",
    val imageBase64: String,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name.trim().take(48))
        put("accountNote", accountNote.trim().take(100))
        put("imageBase64", imageBase64)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        const val MAX_WALLETS = 8
        val presetWalletNames = listOf("GCash", "Maya", "UPI", "PayNow", "GrabPay", "PromptPay")

        fun parseListJson(rawJson: String?): List<QrWalletConfig> {
            if (rawJson.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(rawJson)
                buildList {
                    for (i in 0 until arr.length()) {
                        if (size >= MAX_WALLETS) break
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        val name = obj.optString("name").trim()
                        val b64 = obj.optString("imageBase64").trim()
                        if (id.isNotBlank() && name.isNotBlank() && b64.isNotBlank()) {
                            add(
                                QrWalletConfig(
                                    id = id.take(64),
                                    name = name.take(48),
                                    accountNote = obj.optString("accountNote", "").trim().take(100),
                                    imageBase64 = b64,
                                    updatedAtMs = obj.optLong("updatedAtMs", 0L).coerceAtLeast(0L)
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

        fun toJsonString(wallets: List<QrWalletConfig>): String {
            val arr = JSONArray()
            wallets.take(MAX_WALLETS)
                .filter { it.name.isNotBlank() && it.imageBase64.isNotBlank() }
                .forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}
