package com.solarium.keyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// ============================================================================
// UI LANGUAGE: British English (default), Spanish, Russian, German, French, etc.
// ============================================================================

object I18n {
    var lang by mutableStateOf(systemLang())
        private set

    private fun systemLang(): String = "en"

    fun apply(setting: String) {
        lang = setting.ifBlank { "en" }
    }

    val isEnglish: Boolean get() = lang == "en" || lang.startsWith("en")
}

/** Substitutions {0}, {1}…: tr("Dictionary “{0}”: {1} words", name, n). */
fun tr(s: String): String = when {
    I18n.lang.startsWith("es") -> ES_EXTRA[s] ?: ES_STRINGS[s] ?: s
    I18n.lang.startsWith("ru") -> RU_STRINGS[s] ?: ES_STRINGS[s] ?: s
    I18n.lang.startsWith("de") -> DE_STRINGS[s] ?: ES_STRINGS[s] ?: s
    I18n.lang.startsWith("fr") -> FR_STRINGS[s] ?: ES_STRINGS[s] ?: s
    else -> s
}

fun tr(s: String, vararg args: Any?): String {
    var out = tr(s)
    args.forEachIndexed { i, a -> out = out.replace("{$i}", a.toString()) }
    return out
}
