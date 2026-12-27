@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.ui.text.ExperimentalTextApi::class
)

package com.solarium.keyboard

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Typeface as AndroidTypeface
import android.graphics.drawable.ColorDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ============================================================================
// 7. LAYOUTS, LONG-PRESS VARIANTS, EMOJI, GIF, TRANSLATOR
// ============================================================================

enum class KeyType { CHARACTER, SHIFT, BACKSPACE, MODE_SYMBOLS, SYMBOLS_PAGE, GLOBE, STICKERS, SPACE, ENTER, SPACER }

enum class ShiftState { OFF, SINGLE, CAPS_LOCK }

/** Uppercases single alphabetic letters (excluding 'ß' which expands to "SS"), preserving punctuation, quotes, symbols, and multi-character shortcodes verbatim. */
internal fun uppercaseVariantPreservingSymbols(variant: String): String =
    if (variant.length == 1 && variant[0].isLetter() && variant[0] != 'ß') variant.uppercase() else variant

/** EMOJI_SEARCH / GIF_SEARCH — search: the keyboard types into the search field. */
/** AI_WRITE — the "AI" panel above the keyboard; AI_PROMPT — the keyboard types its own instruction for the AI. */
/** SCRIPT_INPUT — the keyboard types into a mod's input field (kb.prompt and the input element on a mod's panel). */
enum class ActivePanel { KEYBOARD, EMOJI, EMOJI_SEARCH, TRANSLATE, GIF, GIF_SEARCH, CLIPBOARD, VOICE, PLUGINS, AI_WRITE, AI_PROMPT, SCRIPT_INPUT }

@Immutable
data class KeyModel(
    val label: String,
    val type: KeyType = KeyType.CHARACTER,
    val weight: Float = 1f,
    val extraVariants: List<String> = emptyList(),
    /** What the key types when it is not its label (plugin keys: "→" types "->"). */
    val output: String? = null,
    /** Custom long-press variants from a plugin; null — from the catalogue. */
    val customVariants: List<String>? = null,
    /** The Shift letter for scripts without case (Hindi, Georgian, Korean). */
    val upperLabel: String? = null,
    /** Variants from the language description (diacritics, top-row digit). */
    val langVariants: List<String>? = null,
    /** A plugin script command "pluginId/command" — the key invokes it instead of typing text. */
    val action: String? = null,
    /** The key was added in the layout editor: it extends the row rather than taking someone else's place. */
    val added: Boolean = false
) {
    fun variants(upper: Boolean): List<String> {
        // the user's own symbols come first (the "Long-press symbols" setting)
        if (type == KeyType.CHARACTER || customVariants != null) UserVariants.variants(label, upper)?.let { return it }
        if (customVariants != null) {
            val filtered = if (type == KeyType.CHARACTER) customVariants.filterNot { it.equals(label, ignoreCase = true) } else customVariants
            return if (upper) filtered.map { upperOf(it) } else filtered
        }
        if (type != KeyType.CHARACTER) return extraVariants
        PluginRepository.variants[label.lowercase()]?.let { v ->
            val filtered = v.filterNot { it.equals(label, ignoreCase = true) }
            return if (upper) filtered.map { upperOf(it) } else filtered
        }
        langVariants?.let { v ->
            val filtered = v.filterNot { it.equals(label, ignoreCase = true) }
            return if (upper) filtered.map { upperOf(it) } else filtered
        }
        return KeyVariantsCatalog.getVariantsFor(label, upper)
    }

    private fun upperOf(s: String): String = if (s == label && upperLabel != null) upperLabel else uppercaseVariantPreservingSymbols(s)

    fun shownLabel(upper: Boolean): String = if (upper && type == KeyType.CHARACTER) upperLabel ?: label.uppercase() else label

    fun text(upper: Boolean): String {
        if (upper && type == KeyType.CHARACTER && output == null && upperLabel != null) return upperLabel
        val t = output ?: label
        return if (upper && type == KeyType.CHARACTER) t.uppercase() else t
    }
}

@Immutable
data class KeyRow(val keys: List<KeyModel>, val heightWeight: Float = 1f)

object KeyVariantsCatalog {
    private val variantsMap: Map<String, List<String>> = mapOf(
        "и" to listOf("ї", "й", "і"), "е" to listOf("5", "є", "ё", "э"), "ь" to listOf("ы", "ъ", "ѣ"),
        "ш" to listOf("щ", "8"), "щ" to listOf("ш", "9"), "й" to listOf("ї", "1", "і"),
        "ц" to listOf("@", "2"), "у" to listOf("ў", "3"), "к" to listOf("$", "4"),
        "н" to listOf("%", "6"), "г" to listOf("ґ", "7"), "з" to listOf("№", "0"),
        "х" to listOf("[", "ъ", "]"), "ф" to listOf("~", "|"), "ы" to listOf("і", "ї"),
        "в" to listOf("#", "№"), "а" to listOf("@", "&"), "п" to listOf("§", "¶"),
        "р" to listOf("₽", "®"), "о" to listOf("°", "º"), "л" to listOf("/", "\\"),
        "д" to listOf(":", ";"), "ж" to listOf("\"", "'"), "э" to listOf("є", "ё"),
        "я" to listOf("«", "»"), "ч" to listOf("<", ">"), "с" to listOf("©", "$"),
        "м" to listOf("µ", "№"), "т" to listOf("™", "+"), "б" to listOf("„", "“"),
        "ю" to listOf("…", "•"),
        // in the top row the digit sits exactly in the middle (size / 2) — it is picked by long-press without shift, like q/w/r/t/p
        "a" to listOf("à", "á", "â", "ä", "æ", "ã"), "e" to listOf("è", "é", "ê", "3", "ë", "ē"),
        "i" to listOf("ì", "í", "î", "8", "ï", "ī"), "o" to listOf("ò", "ó", "ô", "9", "ö", "õ", "ø"),
        "u" to listOf("ù", "ú", "û", "7", "ü", "ū"), "c" to listOf("ç", "ć", "č"), "n" to listOf("ñ", "ń", "ň"),
        "s" to listOf("ß", "ś", "š"), "y" to listOf("ÿ", "ý", "6", "¥"), "z" to listOf("ž", "ź", "ż"),
        "q" to listOf("!", "1", "@"), "w" to listOf("@", "2", "#"), "r" to listOf("4", "®"),
        "t" to listOf("%", "5", "™"), "p" to listOf("[", "0", "]"), "d" to listOf("ď", "đ"),
        "f" to listOf("%", "&"), "g" to listOf("ğ", "*"), "h" to listOf("(", ")"),
        "j" to listOf("-", "+"), "k" to listOf(":", ";"), "l" to listOf("ł", "/"),
        "x" to listOf("×", "÷"), "v" to listOf("!", "?"), "b" to listOf("\"", "'"),
        "m" to listOf("µ", "№"),
        "1" to listOf("¹", "½", "⅓", "¼"), "2" to listOf("²", "⅔", "№"), "3" to listOf("³", "¾", "⅜"),
        "4" to listOf("⁴", "₽", "$", "€"), "5" to listOf("⁵", "‰", "⅝"), "6" to listOf("⁶", "^"),
        "7" to listOf("⁷", "&", "⅞"), "8" to listOf("⁸", "∞", "×"), "9" to listOf("⁹", "(", "«"),
        "0" to listOf("°", "∅", "⁰"), "." to listOf("…", "!", "?", ",", ":"),
        "," to listOf(";", "!", "?", "—", "…"),
        "-" to listOf("–", "—", "•", "±"), "+" to listOf("±", "×", "÷", "="),
        "\"" to listOf("«", "»", "„", "“", "”"), "'" to listOf("‘", "’", "`"),
        "?" to listOf("¿", "‽"), "!" to listOf("¡", "‼")
    )

    /** Master currency set prominently including Nigerian Naira (₦); every currency key offers all others. */
    internal val MASTER_CURRENCIES = listOf(
        "₦", "$", "€", "£", "¥", "₹", "¢", "₩", "₱", "₺", "₽", "₿",
        "₵", "₫", "₴", "₸", "₼", "₾", "₭", "₪", "฿", "₡", "₲", "₳", "¤"
    )
    private val EXTRA_CURRENCIES = listOf("֏", "₮", "৳", "ج.م")
    private val currencyVariants: Map<String, List<String>> = buildMap {
        for (c in MASTER_CURRENCIES + EXTRA_CURRENCIES) {
            put(c, MASTER_CURRENCIES.filterNot { it == c })
        }
    }

    private val extraVariants = mapOf(
        "a" to listOf("‘"),
        "b" to listOf("₿", "•"),
        "c" to listOf("¢", "₵", "©", "♣"),
        "d" to listOf("₫", "÷"),
        "e" to listOf("€", "£", "≈", "≠"),
        "g" to listOf("₾", "≥"),
        "h" to listOf("₴", "–", "♥", "♦", "♠"),
        "i" to listOf("∞"),
        "j" to listOf("➔", "➤", "➜", "✖", "✕", "✦", "✔", "✓"),
        "k" to listOf("₭", "⌘"),
        "l" to listOf("≤", "⚡"),
        "m" to listOf("₼", "·"),
        "n" to listOf("₦", "№"),
        "o" to listOf("°", "‰", "⌥"),
        "p" to listOf("₱", "…", "§", "¶", "±"),
        "q" to listOf("«", "“"),
        "r" to listOf("₹", "₽", "√"),
        "s" to listOf("$", "’", "★"),
        "t" to listOf("₺", "₸"),
        "v" to listOf("√"),
        "w" to listOf("₩", "»", "”"),
        "y" to listOf("¥"),
        "z" to listOf("⚡")
    )

    fun getVariantsFor(label: String, upper: Boolean): List<String> {
        val base = PluginRepository.variants[label.lowercase()] ?: variantsMap[label.lowercase()] ?: currencyVariants[label] ?: emptyList()
        val extras = extraVariants[label.lowercase()].orEmpty().filterNot { it == "☆" || it == "✧" }
        val merged = (base + extras).filterNot { it.equals(label, ignoreCase = true) }.distinct()
        return if (upper) merged.map(::uppercaseVariantPreservingSymbols) else merged
    }
}

object KeyboardLayouts {
    internal const val NUMBER_PAD_SPACE_LABEL = "␣"

    /** Four rows for number and phone fields. */
    fun numberPad(phone: Boolean): List<KeyRow> {
        fun c(l: String, vararg more: String) = KeyModel(l, customVariants = more.toList().ifEmpty { null })
        val back = KeyModel("⌫", KeyType.BACKSPACE)
        val enter = KeyModel("↵", KeyType.ENTER)
        val space = KeyModel(NUMBER_PAD_SPACE_LABEL, KeyType.SPACE)
        return mirrored(listOf(
            KeyRow(listOf(c("1"), c("2"), c("3"), back)),
            KeyRow(listOf(c("4"), c("5"), c("6"), enter)),
            KeyRow(listOf(c("7"), c("8"), c("9"), if (phone) c("*") else c(".", ","))),
            KeyRow(
                if (phone) listOf(c("+", "-", "±"), c("0"), c("#"), space)
                else listOf(c("-"), c("0"), c("+"), space)
            )
        ))
    }

    private fun c(vararg s: String): List<KeyModel> = s.map { KeyModel(it) }
    private fun gap(w: Float) = KeyModel("", KeyType.SPACER, w)
    private fun shift(w: Float) = KeyModel("⇧", KeyType.SHIFT, w)
    private fun back(w: Float) = KeyModel("⌫", KeyType.BACKSPACE, w)
    private val punctuation = listOf("!", ",", ".", "?", ":")

    /** Long-press on «,» and «.» — secondary symbols only (never duplicating the key itself). */
    private val COMMA_VARIANTS = listOf(";", ":", "'", "\"")
    /** Amharic and Tigrinya: their own marks — ። (full stop), ፣ (comma), ፤ ፥ ፦ ፧ — on long-press of «.» and «,». */
    private val ETH_PERIOD = listOf("?", "፧", "።", "!", "፦")
    private val ETH_COMMA = listOf("፤", "፥", "፣", ";", ":")

    private fun withEthiopicPunct(rows: List<KeyRow>): List<KeyRow> = rows.map { r ->
        KeyRow(r.keys.map { k ->
            when {
                k.type != KeyType.CHARACTER -> k
                k.label == "." -> k.copy(customVariants = ETH_PERIOD)
                k.label == "," -> k.copy(customVariants = ETH_COMMA)
                else -> k
            }
        }, r.heightWeight)
    }
    private val PERIOD_VARIANTS = listOf("?", "!", "…", ",", ":", "-")

    /** A custom key beside the space bar on the letter layout: «,» and «.» get Gboard-style variants, anything else comes from the catalogue. */
    private fun slotKey(symbol: String): KeyModel? {
        val s = symbol.trim().take(4)
        if (s.isEmpty()) return null
        return KeyModel(
            s, weight = 1f, customVariants = when (s) {
                "," -> COMMA_VARIANTS
                "." -> PERIOD_VARIANTS
                else -> null
            }
        )
    }

    /**
     * Bottom row: ?123 · 🌐 · 😀 · [custom key] · space · [custom key] · enter;
     * on symbol pages, «,» and «.» flank the space bar instead of the custom keys.
     * Hidden buttons give their width to the space bar.
     * Long-press 🌐 for the language list.
     */
    private fun bottom(
        mode: String, space: String, letters: Boolean, globe: Boolean, emoji: Boolean, punct: Boolean,
        languages: List<String>, leftSlot: String = "", rightSlot: String = ""
    ): KeyRow {
        // «,» and «.» only on symbol pages (?123); on letters, the keys chosen in settings
        val withPunct = punct && !letters
        val left = if (letters) slotKey(leftSlot) else null
        val right = if (letters) slotKey(rightSlot) else null
        // the row is 11 shares, like a row of 11 letters; the space bar takes whatever is left from the other keys. Previously each
        // added key («,» beside the space) took width only from the space bar, and it became very narrow
        val small = listOf(globe, emoji, withPunct, withPunct, left != null, right != null).count { it }
        val tight = small >= 3
        val modeW = if (tight) 1.3f else 1.5f
        val enterW = if (tight) 1.4f else 1.6f
        val sideW = if (tight) 0.9f else 1f
        val others = modeW + enterW + (if (globe) sideW else 0f) + (if (emoji) sideW else 0f) + (if (withPunct) 2 * sideW else 0f) +
            (if (left != null) sideW else 0f) + (if (right != null) sideW else 0f)
        val spaceWeight = max(4.4f, 11f - others)
        return KeyRow(
            buildList {
                add(KeyModel(mode, KeyType.MODE_SYMBOLS, modeW, if (letters && !withPunct) punctuation else emptyList()))
                if (globe) add(KeyModel("globe", KeyType.GLOBE, sideW, if (languages.size > 1) languages else emptyList()))
                if (emoji) add(KeyModel("emoji", KeyType.STICKERS, sideW))
                if (withPunct) add(KeyModel(",", weight = sideW, customVariants = COMMA_VARIANTS))
                left?.let { add(it.copy(weight = sideW)) }
                add(KeyModel(space, KeyType.SPACE, spaceWeight))
                right?.let { add(it.copy(weight = sideW)) }
                if (withPunct) add(KeyModel(".", weight = sideW, customVariants = PERIOD_VARIANTS))
                add(KeyModel("enter", KeyType.ENTER, enterW))
            }
        )
    }

    /**
     * The modifier keys mirror each other: Shift is exactly as wide as ⌫, and ?123 as Enter —
     * the pair splits its total width in half. The row's sum does not change, so the letters keep
     * their size and switching pages does not move the keys. Corner radius, padding and height are
     * already shared by all keys; only the widths differed.
     */
    private fun mirrored(rows: List<KeyRow>): List<KeyRow> = rows.map { row ->
        val keys = row.keys
        val shift = keys.indexOfFirst { it.type == KeyType.SHIFT }
        val page = keys.indexOfFirst { it.type == KeyType.SYMBOLS_PAGE }
        val mode = keys.indexOfFirst { it.type == KeyType.MODE_SYMBOLS }
        val back = keys.indexOfFirst { it.type == KeyType.BACKSPACE }
        val enter = keys.indexOfFirst { it.type == KeyType.ENTER }
        val left = if (shift >= 0) shift else if (page >= 0) page else mode
        // the pair on the same row: Shift (or =\< / ?123 on symbol pages) with ⌫, ?123 (ABC) with Enter
        val right = when {
            (shift >= 0 || page >= 0) && back >= 0 -> back
            mode >= 0 && enter >= 0 -> enter
            else -> -1
        }
        if (left < 0 || right < 0 || left == right) row
        else {
            val w = (keys[left].weight + keys[right].weight) / 2f
            KeyRow(keys.mapIndexed { i, k -> if (i == left || i == right) k.copy(weight = w) else k }, row.heightWeight)
        }
    }

    const val NUMBER_ROW_WEIGHT = 0.78f
    private val numberRow = KeyRow(c("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), NUMBER_ROW_WEIGHT)

    private val englishLetters = listOf(
        KeyRow(c("q", "w", "e", "r", "t", "y", "u", "i", "o", "p")),
        KeyRow(listOf(gap(0.45f)) + c("a", "s", "d", "f", "g", "h", "j", "k", "l") + gap(0.45f)),
        // no extra gaps at Shift and ⌫: the row matches the second one in width, and the inset from the letters is shared
        KeyRow(listOf(shift(1.35f)) + c("z", "x", "c", "v", "b", "n", "m") + back(1.55f))
    )

    private val russianLetters = listOf(
        KeyRow(c("й", "ц", "у", "к", "е", "н", "г", "ш", "щ", "з", "х")),
        KeyRow(c("ф", "ы", "в", "а", "п", "р", "о", "л", "д", "ж", "э")),
        KeyRow(listOf(shift(1.3f)) + c("я", "ч", "с", "м", "и", "т", "ь", "б", "ю") + back(1.5f))
    )

    private val symbols1 = listOf(
        KeyRow(c("@", "#", "₽", "_", "&", "-", "+", "(", ")", "/")),
        // вторая строка содержимого: цифры сверху добавляет rows() — тем же рядом, что и на буквах
        KeyRow(c("%", "€", "$", "¥", "^", "°", "=", "{", "}", "\\")),
        // ширины как в третьем ряду букв (1.35 + 7 + 1.55): страница переключается без сдвига Shift и ⌫
        KeyRow(listOf(KeyModel("=\\<", KeyType.SYMBOLS_PAGE, 1.35f)) + c("*", "\"", "'", ":", ";", "!", "?") + back(1.55f))
    )

    /**
     * The currency on the «?123» page is per language: «₽» used to appear everywhere, and the English
     * layout had no «$». The other currencies are available on long-press (see CURRENCIES in the variants catalogue).
     */
    fun currencyFor(lang: KeyboardLanguage): String {
        val loc = lang.locale.lowercase()
        val l = loc.substringBefore('-')
        val region = loc.substringAfter('-', "")
        return when {
            l in setOf("ru", "tt", "ba", "cv", "sah", "os", "ce", "be", "udm", "mhr", "kv") -> "₽"
            l == "uk" -> "₴"
            l == "kk" -> "₸"
            l == "az" -> "₼"
            l == "ka" -> "₾"
            l == "hy" -> "֏"
            l == "tr" -> "₺"
            l == "he" || l == "iw" -> "₪"
            l == "ko" -> "₩"
            l == "ja" || l == "zh" -> "¥"
            l == "th" -> "฿"
            l == "vi" -> "₫"
            l == "fil" || l == "tl" -> "₱"
            l == "mn" -> "₮"
            l == "lo" -> "₭"
            l == "km" -> "៛"
            region == "eg" -> "ج.م"
            l == "pl" || l == "cs" || l == "hu" || l == "ro" || l == "bg" || l == "sv" || l == "da" || l == "no" || l == "nb" -> "€"
            region == "bd" || l == "bn" && region == "bd" -> "৳"
            region == "in" || l in setOf("hi", "mr", "ta", "te", "kn", "ml", "gu", "pa", "or", "as", "ne") -> "₹"
            region == "gb" -> "£"
            l == "am" || l == "ti" -> "$"
            l in setOf("de", "fr", "es", "it", "pt", "nl", "fi", "el", "et", "lv", "lt", "sk", "sl", "mt", "ga", "ca", "eu", "gl", "hr", "lb") &&
                region != "br" && region != "mx" && region != "ar" && region != "us" -> "€"
            else -> "$"
        }
    }

    private val symbolsByCurrency = java.util.concurrent.ConcurrentHashMap<String, List<KeyRow>>()

    private fun symbols1For(lang: KeyboardLanguage): List<KeyRow> {
        val cur = currencyFor(lang)
        if (cur == "₽") return symbols1
        return symbolsByCurrency.getOrPut(cur) {
            symbols1.map { r -> KeyRow(r.keys.map { k -> if (k.type == KeyType.CHARACTER && k.label == "₽") k.copy(label = cur) else k }, r.heightWeight) }
        }
    }

    private val symbols2 = listOf(
        KeyRow(c("~", "`", "|", "•", "√", "π", "÷", "×", "¶", "∆")),
        KeyRow(listOf(gap(0.45f)) + c("«", "»", "‹", "›", "¡", "¿", "±", "¬", "¦") + gap(0.45f)),
        // «<» and «>» are unavailable on the English layout and in long-press variants, so the keys are needed here.
        // «®» and «™» remain available on long-press of «р»/«т», «№» — on long-press of «з»
        KeyRow(listOf(KeyModel("?123", KeyType.SYMBOLS_PAGE, 1.35f)) + c("%", "©", "№", "[", "]", "<", ">") + back(1.55f))
    )

    /** Rows per language and its letters: a custom layout of the same language is a different key. */
    private val languageRows = java.util.concurrent.ConcurrentHashMap<KeyboardLanguage, Pair<KeyboardLanguage, List<KeyRow>>>()

    private fun lettersFor(lang: KeyboardLanguage): List<KeyRow> = when {
        lang.id == "ru" && lang.fromPlugin == null && !lang.customLayout -> russianLetters
        lang.baseId == "en" && lang.fromPlugin == null && !lang.customLayout -> englishLetters
        else -> {
            val cached = languageRows[lang]
            if (cached?.first === lang) cached.second
            else Languages.buildRows(lang).also { languageRows[lang] = lang to it }
        }
    }

    fun rows(
        lang: KeyboardLanguage,
        page: Int,
        withNumbers: Boolean,
        globe: Boolean = true,
        emoji: Boolean = true,
        punct: Boolean = true,
        languages: List<String> = emptyList(),
        leftSlot: String = "",
        rightSlot: String = "",
        user: Map<String, List<String>> = emptyMap()
    ): List<KeyRow> {
        // a plugin layout: without {space} it replaces only the upper rows, with {space} the whole keyboard
        val id = layoutId(lang, page)
        val custom = ScriptHost.layoutOverrides[id] ?: PluginRepository.layouts[id]
        val spaceLabel = lang.activeDisplayLabel()
        if (custom != null && custom.any { r -> r.keys.any { it.type == KeyType.SPACE } }) {
            return custom.map { r ->
                KeyRow(r.keys.map {
                    when (it.type) {
                        KeyType.SPACE -> it.copy(label = spaceLabel)
                        KeyType.GLOBE -> it.copy(extraVariants = if (languages.size > 1) languages else emptyList())
                        else -> it
                    }
                }, r.heightWeight)
            }
        }
        // custom key layout (settings → "Custom key layout")
        val order = user[userLayoutId(lang, page)]?.let { saved ->
            if (page == 0 && lang.id == "fa" && custom == null) {
                val oldShift = UserLayouts.token(shift(1f))
                saved.map { if (it == oldShift) Languages.PERSIAN_HALF_SPACE_LABEL else it }
            } else saved
        }
        return mirrored(when (page) {
            // the number row is the same as on the letters (including its own editing in the editor):
            // 1–0 stay in place on all pages, the freed space is taken by the signs
            1 -> {
                val base = UserLayouts.apply(custom ?: symbols1For(lang), order, bottom("ABC", spaceLabel, false, globe, emoji, punct, languages))
                if (withNumbers) UserLayouts.apply(listOf(numberRow), user[UserLayouts.NUMBERS]) + base else base
            }
            2 -> {
                val base = UserLayouts.apply(custom ?: symbols2, order, bottom("ABC", spaceLabel, false, globe, emoji, punct, languages))
                if (withNumbers) UserLayouts.apply(listOf(numberRow), user[UserLayouts.NUMBERS]) + base else base
            }
            else -> {
                val base = UserLayouts.apply(
                    custom ?: lettersFor(lang), order,
                    bottom("?123", spaceLabel, true, globe, emoji, punct, languages, leftSlot, rightSlot)
                )
                val rows = if (withNumbers) UserLayouts.apply(listOf(numberRow), user[UserLayouts.NUMBERS]) + base else base
                if (lang.composer == Composer.ETHIOPIC) withEthiopicPunct(rows) else rows
            }
        })
    }

    /**
     * Split keyboard (landscape): a gap in the middle of each row, the space bar splits in two —
     * half under each thumb. The gap has the same share in every row, so the halves are even.
     */
    fun split(rows: List<KeyRow>, gapShare: Float = 0.3f): List<KeyRow> = rows.map { row ->
        val total = row.keys.sumOf { it.weight.toDouble() }.toFloat()
        val gapW = total * gapShare / (1f - gapShare)
        val keys = row.keys
        val space = keys.indexOfFirst { it.type == KeyType.SPACE }
        val out = ArrayList<KeyModel>(keys.size + 2)
        if (space >= 0) {
            val sp = keys[space]
            keys.forEachIndexed { i, k ->
                if (i == space) {
                    out += sp.copy(weight = sp.weight / 2f)
                    out += KeyModel("", KeyType.SPACER, gapW)
                    out += sp.copy(weight = sp.weight / 2f)
                } else out += k
            }
        } else {
            // the gap goes where the row divides into equal halves by width
            var acc = 0f
            var at = keys.size / 2
            for ((i, k) in keys.withIndex()) {
                if (acc + k.weight / 2f >= total / 2f) {
                    at = i
                    break
                }
                acc += k.weight
            }
            keys.forEachIndexed { i, k ->
                if (i == at) out += KeyModel("", KeyType.SPACER, gapW)
                out += k
            }
        }
        KeyRow(out, row.heightWeight)
    }

    /**
     * Long-press as in Gboard: a letter → the symbol from the same spot on the «?123» page (й/q → 1, ф/a → @ …).
     * Letter rows without the number row and the bottom row map onto symbol rows in order, keys by position from the left.
     */
    fun holdSymbols(letterRows: List<KeyRow>, symbolRows: List<KeyRow>): Map<KeyModel, String> {
        val letters = letterRows.filter { r -> r.heightWeight >= 1f && r.keys.none { it.type == KeyType.SPACE } }
            .map { r -> r.keys.filter { it.type == KeyType.CHARACTER } }
        // first, second and last content rows: digits, the @# row and the =\< row — the middle additions stay aside
        val content = symbolRows.filter { r -> r.keys.none { it.type == KeyType.SPACE } }
        val symbols = listOfNotNull(content.firstOrNull(), content.getOrNull(1), content.lastOrNull())
            .distinct()
            .map { r -> r.keys.filter { it.type == KeyType.CHARACTER }.map { it.text(false) } }
        val out = HashMap<KeyModel, String>()
        letters.forEachIndexed { ri, row ->
            val sym = symbols.getOrNull(ri)?.takeIf { it.isNotEmpty() } ?: return@forEachIndexed
            // by position left to right, as in Gboard: й→1 … з→0; letters beyond the symbol row have none — they keep their usual variants
            row.forEachIndexed { ci, k -> sym.getOrNull(ci)?.let { out[k] = it } }
        }
        return out
    }

    fun layoutId(lang: KeyboardLanguage, page: Int): String = when (page) {
        1 -> "symbols"
        2 -> "symbols2"
        else -> lang.id
    }

    fun userLayoutId(lang: KeyboardLanguage, page: Int): String {
        val id = layoutId(lang, page)
        if (page != 0 || !lang.customLayout) return id
        return lang.rows.joinToString(prefix = "$id:rows:", separator = ";") { row ->
            row.joinToString(separator = "") { key -> "${key.length}:$key" }
        }
    }

    /**
     * A row from a plugin. A string is a plain key; "{shift}", "{backspace:1.5}", "{space}", "{enter}", "{symbols}",
     * "{page}", "{globe}", "{emoji}", "{gap:0.5}" are service tokens; the object {"label","output","weight","variants"} is a custom key.
     */
    fun parseRow(arr: JSONArray, punctuationOnMode: Boolean, pluginId: String = ""): KeyRow {
        val keys = ArrayList<KeyModel>()
        var height = 1f
        for (i in 0 until min(arr.length(), 20)) {
            val o = arr.opt(i)
            if (o is JSONObject) {
                if (o.has("rowHeight")) {
                    height = o.optDouble("rowHeight", 1.0).toFloat().coerceIn(0.5f, 1.6f)
                    continue
                }
                val label = o.optString("label").take(12)
                if (label.isEmpty()) continue
                val vars = o.optJSONArray("variants")?.let { a -> (0 until min(a.length(), 12)).map { a.optString(it) }.filter { it.isNotEmpty() } }
                keys += KeyModel(
                    label = label,
                    weight = o.optDouble("weight", 1.0).toFloat().coerceIn(0.2f, 8f),
                    output = o.optString("output").takeIf { o.has("output") }?.take(200),
                    customVariants = vars?.takeIf { it.isNotEmpty() },
                    action = o.optString("action").trim().takeIf { it.isNotEmpty() && pluginId.isNotEmpty() }?.let { "$pluginId/$it" }
                )
                continue
            }
            val s = o?.toString() ?: continue
            if (s.isEmpty()) continue
            val m = Regex("^\\{([a-z]+)(?::([0-9.]+))?\\}$").find(s)
            if (m == null) {
                keys += KeyModel(s.take(12))
                continue
            }
            val w = m.groupValues[2].toFloatOrNull()?.coerceIn(0.1f, 8f)
            keys += when (m.groupValues[1]) {
                "shift" -> shift(w ?: 1.3f)
                "backspace" -> back(w ?: 1.5f)
                "space" -> KeyModel("", KeyType.SPACE, w ?: 4f)
                "enter" -> KeyModel("enter", KeyType.ENTER, w ?: 1.8f)
                "symbols" -> KeyModel("?123", KeyType.MODE_SYMBOLS, w ?: 1.5f, if (punctuationOnMode) punctuation else emptyList())
                "abc" -> KeyModel("ABC", KeyType.MODE_SYMBOLS, w ?: 1.5f)
                "page" -> KeyModel("=\\<", KeyType.SYMBOLS_PAGE, w ?: 1.35f)
                "globe" -> KeyModel("globe", KeyType.GLOBE, w ?: 1.1f)
                "emoji" -> KeyModel("emoji", KeyType.STICKERS, w ?: 1.1f)
                "gap" -> gap(w ?: 0.5f)
                else -> KeyModel(s.take(12))
            }
        }
        return KeyRow(keys, height)
    }
}

object EmojiRecents {
    private val DEFAULTS = listOf("😂", "❤️", "🔥", "✨", "👍", "🥹", "😍", "🎉")
    var items by mutableStateOf(DEFAULTS)
        private set
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(WordPredictorEngine.DATA_PREFS, Context.MODE_PRIVATE)

    /** Pure helper for sanitizing stored recent emoji lists (deduplicated, fallback-resolved, capped at 32). */
    internal fun sanitizeRecentList(raw: List<String>, resolve: (String) -> String?): List<String> {
        val seen = LinkedHashSet<String>()
        for (entry in raw) {
            val cleaned = resolve(entry)
            if (!cleaned.isNullOrBlank()) {
                seen += cleaned
                if (seen.size >= 32) break
            }
        }
        return seen.toList()
    }

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val raw = prefs(context).getString("recent_emojis", null)
        if (!raw.isNullOrBlank()) {
            val parsed = raw.split(",").filter { it.isNotBlank() }
            val settings = runCatching { KeyboardPrefs.current(context) }.getOrDefault(KeyboardSettings())
            val cleaned = sanitizeRecentList(parsed) {
                EmojiRenderGuard.resolveForDisplay(context, it, settings.emojiStyle, settings.emojiFontVersion)
            }
            items = cleaned.ifEmpty { DEFAULTS }
            if (cleaned != parsed) {
                prefs(context).edit().putString("recent_emojis", items.joinToString(",")).apply()
            }
        }
    }

    /** Re-validates persisted recents after EmojiCompat initializes or style changes, purging stale invalid entries. */
    fun sanitize(context: Context) {
        val raw = prefs(context).getString("recent_emojis", null)
        val source = if (!raw.isNullOrBlank()) raw.split(",").filter { it.isNotBlank() } else items
        if (source.isEmpty()) return
        val settings = runCatching { KeyboardPrefs.current(context) }.getOrDefault(KeyboardSettings())
        val cleaned = sanitizeRecentList(source) {
            EmojiRenderGuard.resolveForDisplay(context, it, settings.emojiStyle, settings.emojiFontVersion)
        }
        val next = cleaned.ifEmpty { DEFAULTS }
        if (next != items || (raw != null && next.joinToString(",") != raw)) {
            items = next
            if (raw != null) {
                prefs(context).edit().putString("recent_emojis", next.joinToString(",")).apply()
            }
        }
    }

    fun clear(context: Context) {
        items = emptyList()
        prefs(context).edit().remove("recent_emojis").apply()
    }

    fun add(context: Context, emoji: String) {
        val settings = runCatching { KeyboardPrefs.current(context) }.getOrDefault(KeyboardSettings())
        val safe = EmojiRenderGuard.resolveForDisplay(context, emoji, settings.emojiStyle, settings.emojiFontVersion)
            ?: normalizeEmojiForRendering(emoji)
        if (safe.isBlank()) return
        items = (listOf(safe) + items.filter { it != safe }).take(32)
        prefs(context).edit().putString("recent_emojis", items.joinToString(",")).apply()
    }
}

@Immutable
data class TenorGifResult(val id: String, val title: String, val previewUrl: String, val fullGifUrl: String, val category: String)

object GifImageLoader {
    @Volatile private var loader: ImageLoader? = null

    fun get(context: Context): ImageLoader = loader ?: synchronized(this) {
        loader ?: ImageLoader.Builder(context.applicationContext)
            .components {
                if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory()) else add(GifDecoder.Factory())
            }
            .crossfade(true)
            .build()
            .also { loader = it }
    }
}

/** A results page: GIFs and where to continue from (null — nothing further). */
@Immutable
data class GifPage(val items: List<TenorGifResult>, val next: String?, val error: String? = null)

/**
 * Online GIFs. KLIPY (a free replacement for the closed Tenor, compatible with the Tenor API) or GIPHY — by API key:
 * the user's key from settings takes priority over the key baked in at build time. Without keys — the built-in set.
 */
object GifCatalog {
    val categories: List<Pair<String, String>> = listOf(
        "🔥 Top" to "",
        "👋 Hello" to "hello",
        "😂 Funny" to "lol funny",
        "❤️ Love" to "love",
        "👍 Yes" to "yes",
        "🙅 No" to "no",
        "🙏 Thank you" to "thank you",
        "😢 Sad" to "sad",
        "😮 Wow" to "wow",
        "🎉 Party" to "party celebrate",
        "💃 Dance" to "dance",
        "😎 Memes" to "meme",
        "🐱 Cats" to "cute cat",
        "🐶 Dogs" to "cute dog",
        "🤔 Hmm" to "thinking",
        "😴 Sleepy" to "sleepy tired"
    )

    private fun g(id: String, title: String, cat: String): TenorGifResult {
        val url = "https://media.giphy.com/media/$id/giphy.gif"
        return TenorGifResult(id, title, url, url, cat)
    }

    private val builtIn = listOf(
        g("Ju7l5y9osyymQ", "Rickroll Dance", "💃 Dance"),
        g("3o7abKhOpu0NwenH3O", "Awesome Thumbs Up", "👍 Yes"),
        g("l0MYt5jPR6QX5pnqM", "Party Celebration", "🎉 Party"),
        g("26ufdipQqU2lhNA4g", "Mind Blown Galaxy", "😮 Wow"),
        g("xT5LMHxhOfscxPfIfm", "Homer Simpson Yes", "👍 Yes"),
        g("5GoVLqeAOo6PK", "Excited Jonah Hill", "😮 Wow"),
        g("QMHoU66sBXqqLqYvGO", "This Is Fine Dog", "😎 Memes"),
        g("YnkMcHgNIMW4Yfmjxr", "Stonks Up", "😎 Memes"),
        g("a93jwI0wkWTQs", "Homer Backing Into Bushes", "😎 Memes"),
        g("3o7527pa7qs9kCG78A", "Confused Dog", "🤔 Hmm"),
        g("d3mlE7uhX8KFgEmY", "Smart Thinking", "🤔 Hmm"),
        g("10UeedrT5MIfPG", "Laughing Hysterically", "😂 Funny"),
        g("pUeXcg80cO8I8", "Michael Jackson Popcorn", "😂 Funny"),
        g("7rj2ZgttvgomY", "Slow Clap Applause", "🎉 Party"),
        g("JIX9t2j0ZTN9S", "Hacker Cat Typing", "🐱 Cats"),
        g("MDJ9IbxxvDUQM", "Cat Sending Love Kiss", "🐱 Cats"),
        g("VbnUQpnihPSIgIXuZv", "Computer Cat Glasses", "🐱 Cats"),
        g("3M4NpbLCTxBqU", "Warm Ghost Hug", "❤️ Love"),
        g("l4pTdcifPZLpDjL1e", "Sending Big Love Hearts", "❤️ Love")
    )

    /** Built-in set: by category or by words of the title. */
    fun fallback(category: String, query: String = ""): List<TenorGifResult> {
        val q = query.trim().lowercase()
        if (q.isNotEmpty()) return builtIn.filter { g -> q.split(' ').any { it.isNotBlank() && g.title.lowercase().contains(it) } }
        return builtIn.filter { it.category == category }.ifEmpty { builtIn }
    }

    /** Key: the user's from settings → the one baked in at build time. */
    private fun klipyKey(user: String) = user.trim().ifBlank { BuildConfig.KLIPY_API_KEY }
    private fun giphyKey(user: String) = user.trim().ifBlank { BuildConfig.GIPHY_API_KEY }

    /** Whether there is any way to search online at all. */
    fun online(klipyUser: String, giphyUser: String) = klipyKey(klipyUser).isNotBlank() || giphyKey(giphyUser).isNotBlank()

    private const val PAGE = 30

    suspend fun fetch(
        category: String,
        query: String,
        next: String?,
        klipyUser: String,
        giphyUser: String
    ): GifPage = withContext(Dispatchers.IO) {
        val klipy = klipyKey(klipyUser)
        val giphy = giphyKey(giphyUser)
        if (klipy.isBlank() && giphy.isBlank()) {
            return@withContext GifPage(if (next == null) fallback(category, query) else emptyList(), null)
        }
        val r = if (klipy.isNotBlank()) runCatching { klipy(klipy, category, query, next) } else null
        if (r != null && r.isSuccess && r.getOrThrow().items.isNotEmpty()) return@withContext r.getOrThrow()
        val g = if (giphy.isNotBlank()) runCatching { giphy(giphy, category, query, next) } else null
        if (g != null && g.isSuccess) return@withContext g.getOrThrow()
        val err = (g?.exceptionOrNull() ?: r?.exceptionOrNull())?.message ?: "no response"
        GifPage(if (next == null) fallback(category, query) else emptyList(), null, err)
    }

    private fun get(url: String): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("User-Agent", "SolariumKeyboard")
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readLimited().orEmpty()
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun locale(): String = java.util.Locale.getDefault().let { "${it.language}_${it.country.ifEmpty { it.language.uppercase() }}" }

    /** KLIPY in Tenor v2 format: results[].media_formats.{tinygif, gif…}; continuation is the next field. */
    private fun klipy(key: String, category: String, query: String, next: String?): GifPage {
        val k = URLEncoder.encode(key, "UTF-8")
        val base = if (query.isBlank()) "https://api.klipy.com/v2/featured?key=$k"
        else "https://api.klipy.com/v2/search?key=$k&q=${URLEncoder.encode(query, "UTF-8")}"
        val url = "$base&limit=$PAGE&client_key=solarium_keyboard&contentfilter=medium&locale=${locale()}" +
            "&media_filter=tinygif,gif,mediumgif" + (next?.let { "&pos=" + URLEncoder.encode(it, "UTF-8") } ?: "")
        val root = get(url)
        val results = root.optJSONArray("results") ?: JSONArray()
        val items = (0 until results.length()).mapNotNull { i ->
            val item = results.optJSONObject(i) ?: return@mapNotNull null
            val f = item.optJSONObject("media_formats") ?: return@mapNotNull null
            fun u(name: String) = f.optJSONObject(name)?.optString("url").orEmpty()
            val preview = u("tinygif").ifEmpty { u("nanogif") }.ifEmpty { u("gif") }
            val full = u("mediumgif").ifEmpty { u("gif") }.ifEmpty { preview }
            if (preview.isEmpty()) null
            else TenorGifResult(item.optString("id", "k$i"), item.optString("content_description", item.optString("title", "GIF")), preview, full, category)
        }
        val nxt = root.optString("next").takeIf { it.isNotBlank() && it != "0" && items.isNotEmpty() }
        return GifPage(items, nxt)
    }

    /** GIPHY: offset for continuation, preview is fixed_width_downsampled. */
    private fun giphy(key: String, category: String, query: String, next: String?): GifPage {
        val k = URLEncoder.encode(key, "UTF-8")
        val offset = next?.toIntOrNull() ?: 0
        val lang = java.util.Locale.getDefault().language
        val url = if (query.isBlank()) "https://api.giphy.com/v1/gifs/trending?api_key=$k&limit=$PAGE&offset=$offset&rating=pg-13"
        else "https://api.giphy.com/v1/gifs/search?api_key=$k&q=${URLEncoder.encode(query, "UTF-8")}&limit=$PAGE&offset=$offset&rating=pg-13&lang=$lang"
        val root = get(url)
        val data = root.optJSONArray("data") ?: JSONArray()
        val items = (0 until data.length()).mapNotNull { i ->
            val item = data.getJSONObject(i)
            val images = item.optJSONObject("images")
            val preview = images?.optJSONObject("fixed_width_downsampled")?.optString("url")
                ?: images?.optJSONObject("fixed_height")?.optString("url").orEmpty()
            val full = images?.optJSONObject("downsized")?.optString("url")
                ?: images?.optJSONObject("original")?.optString("url") ?: preview
            if (preview.isNullOrEmpty()) null
            else TenorGifResult(item.optString("id", "g$i"), item.optString("title", "GIF"), preview, full, category)
        }
        val p = root.optJSONObject("pagination")
        val total = p?.optInt("total_count", 0) ?: 0
        val end = offset + (p?.optInt("count", items.size) ?: items.size)
        return GifPage(items, if (items.isNotEmpty() && end < total && end < 4999) end.toString() else null)
    }
}

object Translator {
    /**
     * Translation through several free endpoints in turn: the main Google endpoint is unavailable for some
     * carriers and in some countries, or errors on frequent requests — then we try the next one.
     */
    suspend fun translate(text: String, from: String, target: String, hints: List<String> = emptyList()): Result<String> = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext Result.success("")
        // "en-GB" and other English varieties: the service translates into English, and we fix the spelling ourselves
        val to = serviceCode(target)
        val src = if (from == "auto") guessSource(clean, to, hints) else from
        var last: Throwable? = null
        for ((attempt, limit) in listOf(::viaGtx to 4500, ::viaDictExt to 1500, ::viaMyMemory to 450)) {
            // long messages are split by paragraphs and sentences: the fallback endpoints have limits of a few hundred characters
            val r = runCatching {
                splitText(clean, limit).joinToString("") { piece ->
                    val trail = piece.takeLastWhile { it.isWhitespace() }
                    attempt(piece.trim(), src, to).trim() + trail
                }
            }
            val out = r.getOrNull()?.trim()
            if (!out.isNullOrEmpty()) return@withContext Result.success(EnglishVariants.apply(out, target))
            last = r.exceptionOrNull() ?: last
        }
        Result.failure(last ?: java.io.IOException("empty translation"))
    }

    /** Splits text into pieces no longer than max by paragraphs, sentences and spaces; joined together they give the original text. */
    internal fun splitText(text: String, max: Int): List<String> {
        if (text.length <= max) return listOf(text)
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + max, text.length)
            if (end < text.length) {
                val window = text.substring(start, end)
                val cut = listOf(window.lastIndexOf('\n'), window.lastIndexOf(". "), window.lastIndexOf("! "), window.lastIndexOf("? "), window.lastIndexOf(' '))
                    .firstOrNull { it > max / 3 }
                if (cut != null) end = start + cut + 1
            }
            // whitespace after a piece stays in it — joining the pieces reproduces the text exactly
            while (end < text.length && text[end].isWhitespace() && text[end] != '\n') end++
            out += text.substring(start, end)
            start = end
        }
        return out
    }

    /** Translation language code from the panel → code for the translation service. */
    fun serviceCode(target: String): String = when {
        target.startsWith("en-") -> "en"
        target == "zh" -> "zh-CN"
        target == "zh-tw" -> "zh-TW"
        else -> target
    }

    private val CYRILLIC_LANGS = setOf("ru", "uk", "be", "bg", "sr", "mk", "kk", "ky", "tg", "tt", "ba", "mn")

    /**
     * We guess the text's language ourselves when the letters make it clear: Google detects a short word at
     * random — «попа» was once detected as Bulgarian («священника») and translated as "pop". Cyrillic means the
     * user's layout language (from hints), not any Cyrillic language in the world. If unsure, let the service decide ("auto").
     */
    private fun guessSource(text: String, to: String, hints: List<String>): String {
        val guess = when {
            text.any { it in 'Ѐ'..'ӿ' } -> when {
                text.any { it in "іїєґІЇЄҐ" } -> "uk"
                text.any { it in "ўЎ" } -> "be"
                else -> hints.firstOrNull { it in CYRILLIC_LANGS && it != "uk" && it != "be" } ?: "ru"
            }
            else -> return "auto"
        }
        // translating into the same language means the text is probably in another; let the service detect it
        return if (guess == to) "auto" else guess
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 6000
        readTimeout = 8000
        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36")
    }

    private fun HttpURLConnection.body(): String = try {
        if (responseCode !in 200..299) throw java.io.IOException("HTTP $responseCode")
        inputStream.readLimited()
    } finally {
        disconnect()
    }

    /** The main endpoint; the text goes in the request body so long phrases do not hit the URL length limit. */
    private fun viaGtx(text: String, from: String, to: String): String {
        val conn = open("https://translate.googleapis.com/translate_a/single?client=gtx&sl=$from&tl=$to&dt=t&ie=UTF-8&oe=UTF-8")
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
        conn.outputStream.use { it.write(("q=" + URLEncoder.encode(text, "UTF-8")).toByteArray()) }
        val parts = JSONArray(conn.body()).optJSONArray(0) ?: return ""
        return buildString {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONArray(i) ?: continue
                if (!p.isNull(0)) append(p.optString(0))
            }
        }
    }

    /** Google's fallback endpoint (the browser extension one): the response is [["translation","language"]] or ["translation"]. */
    private fun viaDictExt(text: String, from: String, to: String): String {
        val raw = open(
            "https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=$from&tl=$to&q=" + URLEncoder.encode(text, "UTF-8")
        ).body()
        val root = JSONArray(raw)
        return buildString {
            for (i in 0 until root.length()) {
                when (val v = root.opt(i)) {
                    is String -> append(v)
                    is JSONArray -> append(v.optString(0))
                }
            }
        }
    }

    /** Not Google: MyMemory. It needs the source language — we guess it from the alphabet. */
    private fun viaMyMemory(text: String, from: String, to: String): String {
        val src = if (from != "auto") from else when {
            text.any { it in 'Ѐ'..'ӿ' } -> if (text.any { it in "іїєґІЇЄҐ" }) "uk" else "ru"
            text.any { it in '一'..'鿿' } -> "zh"
            text.any { it in '぀'..'ヿ' } -> "ja"
            text.any { it in '가'..'힯' } -> "ko"
            text.any { it in '؀'..'ۿ' } -> "ar"
            else -> "en"
        }
        if (src == to) return text
        val raw = open(
            "https://api.mymemory.translated.net/get?langpair=$src%7C$to&q=" + URLEncoder.encode(text, "UTF-8")
        ).body()
        val o = JSONObject(raw)
        if (o.optInt("responseStatus", 200) != 200) return ""
        return o.optJSONObject("responseData")?.optString("translatedText").orEmpty()
    }
}

/**
 * English varieties for the translator. The service returns American English, so British, Australian,
 * Canadian and Indian spelling is produced by word substitution: -or → -our, -er → -re, -ize → -ise and so on.
 */
object EnglishVariants {
    /** Code → (name, region). "en" — American, as the service returns it. */
    val LIST: List<Triple<String, String, String>> = listOf(
        Triple("en-GB", "English (UK)", "United Kingdom"),
        Triple("en", "English (US)", "United States"),
        Triple("en-AU", "English (AU)", "Australia"),
        Triple("en-CA", "English (CA)", "Canada"),
        Triple("en-IN", "English (IN)", "India")
    )

    /** What to call the AI variant; null — American English, as returned by the translation service itself. */
    fun regionName(code: String): String? = when (code) {
        "en-GB" -> "British English (United Kingdom)"
        "en-AU" -> "Australian English"
        "en-CA" -> "Canadian English"
        "en-IN" -> "Indian English"
        else -> null
    }

    private class Rules(val our: Boolean, val re: Boolean, val ise: Boolean, val ence: Boolean, val ogue: Boolean, val ll: Boolean, val misc: Boolean, val vocab: Boolean)

    private val rules = mapOf(
        "en-GB" to Rules(our = true, re = true, ise = true, ence = true, ogue = true, ll = true, misc = true, vocab = true),
        "en-AU" to Rules(our = true, re = true, ise = true, ence = true, ogue = true, ll = true, misc = true, vocab = true),
        "en-IN" to Rules(our = true, re = true, ise = true, ence = true, ogue = true, ll = true, misc = true, vocab = false),
        "en-CA" to Rules(our = true, re = true, ise = false, ence = true, ogue = true, ll = true, misc = true, vocab = false)
    )

    private val OUR = "color favor honor humor labor neighbor behavior flavor harbor rumor savior vapor odor armor rigor vigor valor endeavor clamor tumor parlor splendor".split(' ')
    private val OUR_SUFFIX = listOf("", "s", "ed", "ing", "ful", "less", "able", "ably", "ite", "ites")
    private val IZE = ("organize realize recognize apologize criticize emphasize summarize specialize optimize customize utilize minimize maximize " +
        "authorize categorize centralize finalize generalize legalize memorize normalize personalize prioritize standardize visualize civilize " +
        "colonize modernize harmonize symbolize synchronize hospitalize familiarize materialize mobilize neutralize patronize penalize privatize " +
        "publicize randomize rationalize revolutionize scrutinize socialize stabilize sterilize stigmatize sympathize terrorize theorize " +
        "trivialize vandalize capitalize characterize commercialize computerize criminalize democratize digitize dramatize economize energize " +
        "equalize evangelize fertilize globalize hypothesize idealize immunize industrialize internalize italicize jeopardize localize magnetize " +
        "marginalize monetize naturalize notarize").split(' ')
    private val IZE_SUFFIX = listOf("e", "es", "ed", "ing", "ation", "ations", "er", "ers")
    private val YZE = "analyze paralyze catalyze".split(' ')
    private val RE = "center theater liter fiber caliber somber luster centimeter millimeter kilometer".split(' ')
    private val ENCE = "defense offense pretense".split(' ')
    private val OGUE = "catalog dialog analog".split(' ')
    private val LL = ("traveler travelers traveling traveled canceled canceling labeled labeling modeling modeled fueled fueling signaled signaling " +
        "marveled marveling counselor counselors leveled leveling totaled totaling").split(' ')
    private val MISC = mapOf(
        "gray" to "grey", "jewelry" to "jewellery", "pajamas" to "pyjamas", "aluminum" to "aluminium", "plow" to "plough", "plowed" to "ploughed",
        "mold" to "mould", "skeptic" to "sceptic", "skeptical" to "sceptical", "sulfur" to "sulphur", "cozy" to "cosy", "donut" to "doughnut",
        "donuts" to "doughnuts", "aging" to "ageing", "artifact" to "artefact", "mustache" to "moustache", "maneuver" to "manoeuvre"
    )
    private val VOCAB = mapOf("mom" to "mum", "moms" to "mums", "gotten" to "got", "sidewalk" to "pavement", "sidewalks" to "pavements", "vacation" to "holiday", "vacations" to "holidays")

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Regex, Map<String, String>>>()

    private fun build(code: String): Pair<Regex, Map<String, String>>? {
        val r = rules[code] ?: return null
        val m = LinkedHashMap<String, String>()
        if (r.our) for (w in OUR) for (s in OUR_SUFFIX) m[w + s] = w.dropLast(2) + "our" + s
        if (r.re) for (w in RE) { m[w] = w.dropLast(2) + "re"; m[w + "s"] = w.dropLast(2) + "res" }
        if (r.ise) {
            for (w in IZE) { val st = w.dropLast(1); for (s in IZE_SUFFIX) m[st + s] = st.dropLast(1) + "s" + s }
            for (w in YZE) { val st = w.dropLast(1); for (s in listOf("e", "es", "ed", "ing")) m[st + s] = st.dropLast(1) + "s" + s }
        }
        if (r.ence) for (w in ENCE) { m[w] = w.dropLast(2) + "ce"; m[w + "s"] = w.dropLast(2) + "ces" }
        if (r.ogue) for (w in OGUE) { m[w] = w + "ue"; m[w + "s"] = w + "ues" }
        if (r.ll) for (w in LL) m[w] = ll(w)
        if (r.misc) m.putAll(MISC)
        if (r.vocab) m.putAll(VOCAB)
        val re = Regex("\\b(" + m.keys.sortedByDescending { it.length }.joinToString("|") + ")\\b", RegexOption.IGNORE_CASE)
        return re to m
    }

    /** traveler → traveller, canceled → cancelled, counselor → counsellor. */
    private fun ll(w: String): String = when {
        w.startsWith("counselor") -> w.replaceFirst("counselor", "counsellor")
        w.endsWith("ed") -> w.dropLast(2) + "led"
        w.endsWith("ing") -> w.dropLast(3) + "ling"
        w.endsWith("ers") -> w.dropLast(3) + "lers"
        w.endsWith("er") -> w.dropLast(2) + "ler"
        else -> w
    }

    fun apply(text: String, code: String): String {
        val (re, map) = cache[code] ?: (build(code) ?: return text).also { cache[code] = it }
        return re.replace(text) { mr ->
            val src = mr.value
            val to = map[src.lowercase()] ?: return@replace src
            when {
                src.length > 1 && src.all { !it.isLetter() || it.isUpperCase() } -> to.uppercase()
                src.first().isUpperCase() -> to.replaceFirstChar { it.uppercase() }
                else -> to
            }
        }
    }
}
