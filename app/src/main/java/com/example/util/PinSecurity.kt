package com.example.util

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic PIN hashing and verification using salted PBKDF2-HMAC-SHA256.
 * Uses pure RFC 2898 PBKDF2 over HmacSHA256 so hashes are 100% deterministic across
 * all Android API levels (24+) and JVM tests, enabling seamless cross-device Drive sync.
 *
 * Storage format: "pbkdf2_sha256$<iterations>$<saltHex>$<hashHex>"
 */
object PinSecurity {
    const val HASH_ALGORITHM = "pbkdf2_sha256"
    const val DEFAULT_ITERATIONS = 50_000
    private const val SALT_LENGTH_BYTES = 16
    private const val DERIVED_KEY_BYTES = 32

    val DEFAULT_PINS: Set<String> = setOf("1234", "0000")

    private val secureRandom = SecureRandom()

    fun isValidPinFormat(pin: String): Boolean {
        val clean = pin.trim()
        return clean.length in 4..6 && clean.all(Char::isDigit)
    }

    fun isDefaultPin(pin: String): Boolean = pin.trim() in DEFAULT_PINS

    fun isHashedPin(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val parts = value.split('$')
        if (parts.size != 4) return false
        if (parts[0] != HASH_ALGORITHM) return false
        val iterations = parts[1].toIntOrNull() ?: return false
        if (iterations < 1_000 || iterations > 1_000_000) return false
        val salt = hexToBytesOrNull(parts[2]) ?: return false
        val hash = hexToBytesOrNull(parts[3]) ?: return false
        return salt.size >= 8 && hash.size >= 16
    }

    fun hashPin(plainPin: String, iterations: Int = DEFAULT_ITERATIONS): String {
        val clean = plainPin.trim()
        require(clean.isNotEmpty()) { "PIN cannot be blank" }
        val safeIterations = iterations.coerceIn(1_000, 1_000_000)
        val salt = ByteArray(SALT_LENGTH_BYTES).also { secureRandom.nextBytes(it) }
        val derived = pbkdf2HmacSha256(
            password = clean.toByteArray(Charsets.UTF_8),
            salt = salt,
            iterations = safeIterations,
            keyLengthBytes = DERIVED_KEY_BYTES
        )
        return "$HASH_ALGORITHM$$safeIterations$${bytesToHex(salt)}$${bytesToHex(derived)}"
    }

    fun hashOrKeep(rawOrHashed: String): String {
        val trimmed = rawOrHashed.trim()
        return if (isHashedPin(trimmed)) trimmed else hashPin(trimmed)
    }

    fun verifyPin(plainPin: String, storedHash: String): Boolean {
        val clean = plainPin.trim()
        if (clean.isEmpty() || !isHashedPin(storedHash)) return false
        val parts = storedHash.split('$')
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = hexToBytesOrNull(parts[2]) ?: return false
        val expectedHash = hexToBytesOrNull(parts[3]) ?: return false
        val actualHash = pbkdf2HmacSha256(
            password = clean.toByteArray(Charsets.UTF_8),
            salt = salt,
            iterations = iterations,
            keyLengthBytes = expectedHash.size
        )
        return MessageDigest.isEqual(expectedHash, actualHash)
    }

    private fun pbkdf2HmacSha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        keyLengthBytes: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val hashLen = mac.macLength
        val blockCount = (keyLengthBytes + hashLen - 1) / hashLen
        val out = ByteArray(blockCount * hashLen)
        val intBlock = ByteArray(4)

        for (block in 1..blockCount) {
            intBlock[0] = (block ushr 24).toByte()
            intBlock[1] = (block ushr 16).toByte()
            intBlock[2] = (block ushr 8).toByte()
            intBlock[3] = block.toByte()

            mac.update(salt)
            var u = mac.doFinal(intBlock)
            val t = u.copyOf()

            for (i in 1 until iterations) {
                u = mac.doFinal(u)
                for (j in t.indices) {
                    t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                }
            }
            System.arraycopy(t, 0, out, (block - 1) * hashLen, hashLen)
        }
        return out.copyOf(keyLengthBytes)
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val hexChars = CharArray(bytes.size * 2)
        val alphabet = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            hexChars[i * 2] = alphabet[v ushr 4]
            hexChars[i * 2 + 1] = alphabet[v and 0x0F]
        }
        return String(hexChars)
    }

    private fun hexToBytesOrNull(hex: String): ByteArray? {
        if (hex.isEmpty() || hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi == -1 || lo == -1) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
