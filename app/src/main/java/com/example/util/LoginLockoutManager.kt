package com.example.util

import android.content.Context
import android.content.SharedPreferences
import kotlin.math.ceil

data class LoginLockoutState(
    val failedAttempts: Int = 0,
    val lockoutUntilMs: Long = 0L,
    val remainingSeconds: Long = 0L
) {
    val isLocked: Boolean
        get() = remainingSeconds > 0L

    val attemptsRemainingBeforeLockout: Int
        get() = (LoginLockoutManager.MAX_ATTEMPTS_BEFORE_LOCKOUT - failedAttempts).coerceAtLeast(0)
}

/**
 * Persists failed PIN login attempts and enforces exponential backoff lockout:
 * 30s after 5 wrong PINs, doubling on each subsequent failure (60s, 120s, 240s, ...).
 */
class LoginLockoutManager(
    private val prefs: SharedPreferences,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    constructor(
        context: Context,
        clockMs: () -> Long = { System.currentTimeMillis() }
    ) : this(
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        clockMs = clockMs
    )

    fun currentState(): LoginLockoutState {
        val now = clockMs()
        val failed = prefs.getInt(KEY_FAILED_ATTEMPTS, 0).coerceAtLeast(0)
        val until = prefs.getLong(KEY_LOCKOUT_UNTIL_MS, 0L).coerceAtLeast(0L)
        val remainingMs = (until - now).coerceAtLeast(0L)
        val remainingSec = if (remainingMs > 0L) ceil(remainingMs / 1000.0).toLong() else 0L
        return LoginLockoutState(
            failedAttempts = failed,
            lockoutUntilMs = if (remainingSec > 0L) until else 0L,
            remainingSeconds = remainingSec
        )
    }

    fun recordFailedAttempt(): LoginLockoutState {
        val now = clockMs()
        val existingUntil = prefs.getLong(KEY_LOCKOUT_UNTIL_MS, 0L)
        if (existingUntil > now) {
            return currentState()
        }
        val nextFailed = (prefs.getInt(KEY_FAILED_ATTEMPTS, 0).coerceAtLeast(0)) + 1
        val nextUntil = if (nextFailed >= MAX_ATTEMPTS_BEFORE_LOCKOUT) {
            val exponent = (nextFailed - MAX_ATTEMPTS_BEFORE_LOCKOUT).coerceAtMost(MAX_BACKOFF_EXPONENT)
            val durationSec = (BASE_LOCKOUT_SECONDS * (1L shl exponent)).coerceAtMost(MAX_LOCKOUT_SECONDS)
            now + durationSec * 1000L
        } else {
            0L
        }
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, nextFailed)
            .putLong(KEY_LOCKOUT_UNTIL_MS, nextUntil)
            .apply()
        return currentState()
    }

    fun recordSuccess(): LoginLockoutState {
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
            .apply()
        return LoginLockoutState()
    }

    companion object {
        const val PREFS_NAME = "swiftpos_login_security"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_UNTIL_MS = "lockout_until_ms"

        const val MAX_ATTEMPTS_BEFORE_LOCKOUT = 5
        const val BASE_LOCKOUT_SECONDS = 30L
        private const val MAX_BACKOFF_EXPONENT = 12
        private const val MAX_LOCKOUT_SECONDS = 24L * 3600L
    }
}
