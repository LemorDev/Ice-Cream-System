package com.icecreampost.pos.security

import kotlinx.serialization.Serializable

private const val PASSWORD_ATTEMPT_LIMIT = 5
private const val SECONDS_PER_MINUTE = 60L
private const val PASSWORD_ATTEMPT_WINDOW_SECONDS = 15 * SECONDS_PER_MINUTE

@Serializable
internal data class PasswordAttempts(val count: Int = 0, val until: Long = 0) {
    fun afterRejection(now: Long): PasswordAttempts {
        if (count >= PASSWORD_ATTEMPT_LIMIT && until > now) return this
        val nextCount = if (until > now) count + 1 else 1
        val deadline = if (nextCount == 1 || nextCount == PASSWORD_ATTEMPT_LIMIT) {
            now + PASSWORD_ATTEMPT_WINDOW_SECONDS
        } else {
            until
        }
        return PasswordAttempts(nextCount, deadline)
    }

    fun cooldownMessage(now: Long): String? {
        if (count < PASSWORD_ATTEMPT_LIMIT || now >= until) return null
        val minutes = (until - now + SECONDS_PER_MINUTE - 1) / SECONDS_PER_MINUTE
        return "0 attempts left on this POS. Try again in $minutes ${if (minutes == 1L) "minute" else "minutes"}."
    }

    fun rejectionMessage(now: Long): String {
        cooldownMessage(now)?.let { return it }
        val remaining = PASSWORD_ATTEMPT_LIMIT - count
        val attempts = if (remaining == 1) "attempt" else "attempts"
        return "Check the stall code, employee ID, and password. $remaining $attempts left on this POS."
    }
}
