package com.solarium.keyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
  * A verification code caught from a notification (SMS, messenger, bank). Lives for two minutes
  * or until pasted into a field or dismissed; the same code is never shown twice.
  * The notification service calls [offer], the keyboard reads [active] and draws the chip.
 */
object OtpCapture {
    const val TTL_MS = 120_000L

    var code by mutableStateOf<String?>(null)
        private set
    var postedAt by mutableStateOf(0L)
        private set
    private var dismissed: String? = null

    /** The current code, or null — expired or dismissed. */
    val active: String?
        get() = code?.takeIf {
            postedAt > 0L && android.os.SystemClock.elapsedRealtime() - postedAt < TTL_MS
        }

    fun offer(newCode: String) {
        if (newCode == dismissed) return
        code = newCode
        postedAt = android.os.SystemClock.elapsedRealtime()
    }

    /** The code has been pasted into a field: remove it and don't offer it again. */
    fun consume() {
        dismissed = code
        code = null
    }

    /** The code was dismissed by hand. */
    fun dismiss() {
        dismissed = code
        code = null
    }

    private val CODE_REGEX = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])")
    private val CODE_HINTS = listOf(
        "code", "otp", "verification", "verify", "confirm", "passcode", "pin", "auth",
        "код", "подтвер", "пин-код", "парол"
    )

    /** Pulls the code out of the notification text: hinted lines first, then any candidate. */
    fun extract(text: String): String? {
        if (text.length > 800) return null
        val lower = text.lowercase()
        if (CODE_HINTS.none { it in lower }) return null
        var fallback: String? = null
        for (line in text.lines()) {
            val match = CODE_REGEX.findAll(line)
                .map { it.groupValues[1] }
                .firstOrNull(::plausible) ?: continue
            if (CODE_HINTS.any { line.lowercase().contains(it) }) return match
            if (fallback == null) fallback = match
        }
        return fallback
    }

    /** Rejects things that look like a code but aren't: 1111, 1234, years, service numbers. */
    private fun plausible(value: String): Boolean = when {
        value.toSet().size == 1 -> false
        value == "1234" || value == "0000" || value == "2580" || value == "1122" || value == "1212" -> false
        value.length == 4 && (value.startsWith("19") || value.startsWith("20")) -> false
        else -> true
    }
}
