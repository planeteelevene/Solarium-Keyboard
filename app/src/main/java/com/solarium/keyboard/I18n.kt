package com.solarium.keyboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// ============================================================================
// UI LANGUAGE: British English (default) or Spanish.
// All strings in the code are written in English (United Kingdom); tr()
// returns the Spanish translation when Spanish is selected, otherwise the
// English text itself. Spanish tables live in I18nEs.kt and I18nExtra.kt.
// ============================================================================

object I18n {
    var lang by mutableStateOf(systemLang())
        private set

    private fun systemLang(): String = "en"

    /** The app interface uses British English unless Spanish is chosen. */
    fun apply(setting: String) {
        lang = if (setting == "es") "es" else "en"
    }

    /** Demo rows and previews always use Latin script. */
    val isEnglish: Boolean get() = true
}

/** Substitutions {0}, {1}…: tr("Dictionary “{0}”: {1} words", name, n). */
fun tr(s: String): String = if (I18n.lang == "es") ES_EXTRA[s] ?: ES_STRINGS[s] ?: s else s

fun tr(s: String, vararg args: Any?): String {
    var out = tr(s)
    args.forEachIndexed { i, a -> out = out.replace("{$i}", a.toString()) }
    return out
}
