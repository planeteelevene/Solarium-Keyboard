package com.expressive.keyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Код подтверждения, пойманный из уведомления (SMS, мессенджер, банк). Живёт две минуты
 * или до вставки в поле либо скрытия; один и тот же код второй раз не показывается.
 * Служба уведомлений вызывает [offer], клавиатура читает [active] и рисует чип.
 */
object OtpCapture {
    const val TTL_MS = 120_000L

    var code by mutableStateOf<String?>(null)
        private set
    var postedAt by mutableStateOf(0L)
        private set
    private var dismissed: String? = null

    /** Актуальный код или null — истёк либо скрыт. */
    val active: String?
        get() = code?.takeIf {
            postedAt > 0L && android.os.SystemClock.elapsedRealtime() - postedAt < TTL_MS
        }

    fun offer(newCode: String) {
        if (newCode == dismissed) return
        code = newCode
        postedAt = android.os.SystemClock.elapsedRealtime()
    }

    /** Код вставлен в поле: убрать и не предлагать повторно. */
    fun consume() {
        dismissed = code
        code = null
    }

    /** Код скрыт вручную. */
    fun dismiss() {
        dismissed = code
        code = null
    }

    private val CODE_REGEX = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])")
    private val CODE_HINTS = listOf(
        "code", "otp", "verification", "verify", "confirm", "passcode", "pin", "auth",
        "код", "подтвер", "пин-код", "парол"
    )

    /** Вытаскивает код из текста уведомления: сначала строки с подсказкой, потом любой кандидат. */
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

    /** Отбрасывает то, что похоже на код, но им не является: 1111, 1234, годы, сервисные номера. */
    private fun plausible(value: String): Boolean = when {
        value.toSet().size == 1 -> false
        value == "1234" || value == "0000" || value == "2580" || value == "1122" || value == "1212" -> false
        value.length == 4 && (value.startsWith("19") || value.startsWith("20")) -> false
        else -> true
    }
}
