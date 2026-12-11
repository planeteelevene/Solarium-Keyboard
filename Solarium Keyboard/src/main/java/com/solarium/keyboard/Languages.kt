package com.solarium.keyboard

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

// ============================================================================
// 13. LANGUAGES: LAYOUTS, LONG-PRESS VARIANTS, DICTIONARIES, KOREAN AND VIETNAMESE COMPOSERS
// A language is letter rows (Shift and ⌫ are added to the last row automatically), which gives
// Shift for scripts without case, long-press variants and a suggestion dictionary code.
// ============================================================================

/** How typed keys become a word: plain letters, Hangul syllables or Telex. */
enum class Composer { NONE, HANGUL, TELEX, PINYIN, KANA, ETHIOPIC }

@Immutable
class KeyboardLanguage(
    val id: String,
    /** Short code on the language-switch key: "RU". */
    val label: String,
    /** Label on the spacebar — in the language itself. */
    val spaceLabel: String,
    /** Display name for settings. */
    val title: String,
    /** Locale for voice input and translation. */
    val locale: String,
    val rows: List<List<String>>,
    /** What the Shifted key types when the script has no capitals (Hindi, Thai, Georgian, Korean). */
    val shiftMap: Map<String, String> = emptyMap(),
    /** Accented letters on long press: the key is the base letter on the keycap. */
    val accents: Map<String, List<String>> = emptyMap(),
    /** FrequencyWords dictionary code; null means no dictionary, suggestions come from learned words only. */
    val dict: String? = null,
    val hasCase: Boolean = true,
    val composer: Composer = Composer.NONE,
    /** Words are not separated by spaces (Thai) — space-based autocorrect is pointless. */
    val autoCorrect: Boolean = true,
    val rtl: Boolean = false,
    val fromPlugin: String? = null,
    /** Rows replaced by a custom layout from settings. */
    val customLayout: Boolean = false
) {
    /** The same language (dictionary, voice, translation) with different letter rows. */
    fun withRows(newRows: List<List<String>>): KeyboardLanguage = KeyboardLanguage(
        id, label, spaceLabel, title, locale, newRows, shiftMap, accents, dict, hasCase, composer, autoCorrect, rtl, fromPlugin, true
    )

    /** Language of rules and dictionary: all English variants behave like "en". */
    val baseId: String get() = if (dict == "en") "en" else id

    override fun equals(other: Any?): Boolean = other is KeyboardLanguage && other.id == id && other.fromPlugin == fromPlugin
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = id

    /** Dynamic spacebar & dictionary label derived from this language's locale (e.g. "English (UK)" for en-GB). */
    fun activeDisplayLabel(): String = Languages.formatLocaleLabel(locale, spaceLabel.ifBlank { title })

    /** Display name for settings in the interface language: the system name in English, otherwise the title. */
    fun displayTitle(): String {
        if (!I18n.isEnglish) return title
        val name = runCatching { Locale.forLanguageTag(locale).getDisplayName(Locale.ENGLISH) }.getOrNull()
        return when (composer) {
            Composer.PINYIN -> "Chinese ${if (id == "zh-tw") "Traditional " else ""}(Pinyin)"
            Composer.KANA -> "Japanese (Romaji → Kana)"
            Composer.TELEX -> "Vietnamese (Telex)"
            Composer.ETHIOPIC -> if (id == "ti") "Tigrinya" else "Amharic"
            else -> name?.takeIf { it.isNotBlank() && it != locale } ?: title
        }
    }

    /** All letters of the layout — for swipe typing and finding neighbouring keys. */
    val letters: Set<String> by lazy { rows.flatten().toSet() }

    /** Key positions (row, column with row offset) — neighbouring keys are cheaper to check when fixing typos. */
    val keyPositions: Map<Char, Pair<Float, Float>> by lazy {
        val m = HashMap<Char, Pair<Float, Float>>()
        val widest = rows.maxOfOrNull { it.size } ?: 10
        rows.forEachIndexed { r, row ->
            val shift = (widest - row.size) / 2f
            row.forEachIndexed { c, k -> if (k.length == 1) m[k[0]] = r.toFloat() to (c + shift) }
        }
        m
    }

    companion object {
        val RU: KeyboardLanguage get() = Languages.RU
        val EN: KeyboardLanguage get() = Languages.EN
    }
}

object Languages {
    internal const val LAST_LANGUAGE_KEY = "last_language"

    /** Bumped whenever the active keyboard language changes so Compose views recompose immediately. */
    var activeVersion by mutableStateOf(0)
        private set

    /**
     * Format a BCP-47 locale tag dynamically for spacebar and dictionary headers
     * (e.g. "en-GB" -> "English (UK)", "en-US" -> "English (US)").
     */
    internal fun formatLocaleLabel(localeTag: String, fallback: String = ""): String {
        val tag = localeTag.trim().replace('_', '-')
        if (tag.isEmpty()) return fallback
        val loc = Locale.forLanguageTag(tag)
        val langName = loc.getDisplayLanguage(loc)
            .takeIf { it.isNotBlank() && !it.equals(loc.language, ignoreCase = true) }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(loc) else it.toString() }
            ?: return fallback.ifBlank { tag }
        val country = loc.country.uppercase(Locale.ROOT)
        if (loc.language.equals("en", ignoreCase = true)) {
            if (country.isEmpty()) return langName
            val regionLabel = when (country) {
                "GB" -> "UK"
                else -> country
            }
            return "$langName ($regionLabel)"
        }
        if (fallback.isNotBlank()) return fallback
        val display = loc.getDisplayName(loc)
            .takeIf { it.isNotBlank() && !it.equals(tag, ignoreCase = true) }
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase(loc) else it.toString() }
        return display ?: if (country.isNotEmpty()) "$langName ($country)" else langName
    }

    /** Currently active keyboard language from enabled languages and persisted last_language. */
    fun active(context: Context, settings: KeyboardSettings): KeyboardLanguage {
        val enabled = enabled(settings)
        val lastId = context.getSharedPreferences(WordPredictorEngine.DATA_PREFS, Context.MODE_PRIVATE)
            .getString(LAST_LANGUAGE_KEY, null)
        return lastId?.let { id -> enabled.firstOrNull { it.id.equals(id, ignoreCase = true) } }
            ?: enabled.first()
    }

    /** Persist the active keyboard language and notify observers. */
    fun setActive(context: Context, langId: String) {
        val prefs = context.getSharedPreferences(WordPredictorEngine.DATA_PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(LAST_LANGUAGE_KEY, null) != langId) {
            prefs.edit().putString(LAST_LANGUAGE_KEY, langId).apply()
        }
        activeVersion++
    }

    /** "qwerty" → per character; "ض ص لا" (with spaces) → per word. */
    private fun r(s: String): List<String> =
        if (' ' in s) s.split(' ').filter { it.isNotEmpty() }
        else buildList { var i = 0; while (i < s.length) { val cp = s.codePointAt(i); add(String(Character.toChars(cp))); i += Character.charCount(cp) } }

    /** "aàá eé" → a: [à, á], e: [é]. */
    private fun acc(s: String): Map<String, List<String>> =
        s.split(' ').filter { it.isNotEmpty() }.associate { t -> val p = r(t); p.first() to p.drop(1) }

    /** "aA bB" → a→A, b→B (Shift for scripts without case). */
    private fun sh(s: String): Map<String, String> =
        s.split(' ').filter { it.isNotEmpty() }.associate { t -> val p = r(t); p[0] to p.drop(1).joinToString("") }

    private fun L(
        id: String, label: String, space: String, title: String, locale: String, rows: List<String>,
        accents: String = "", shift: String = "", dict: String? = id, hasCase: Boolean = true,
        composer: Composer = Composer.NONE, autoCorrect: Boolean = true, rtl: Boolean = false
    ) = KeyboardLanguage(
        id, label, space, title, locale, rows.map(::r), sh(shift), acc(accents), dict, hasCase, composer, autoCorrect, rtl
    )

    private val QWERTY = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    private val BENGALI_ROWS = listOf(
        "অ আ ই ঈ উ ঊ এ ঐ ও ঔ",
        "ক খ গ ঘ ঙ চ ছ জ ঝ ঞ",
        "ট ঠ ড ঢ ণ ত থ দ ধ ন",
        "প ফ ব ভ ম য র ল শ ষ",
        "স হ ড় ঢ় য় ৎ ং ঃ ঁ ্"
    )
    private val ARABIC_ROWS = listOf(
        "ض ص ث ق ف غ ع ه خ ح ج د",
        "ش س ي ب ل ا ت ن م ك ط",
        "ئ ء ؤ ر لا ى ة و ز ظ"
    )

    /** Amharic and Tigrinya: the Latin key shows its syllable in small print (long press inserts it straight away). */
    private const val ETHIOPIC_ACCENTS = "hህሕ lል mም rር sስሽጽ xሽ qቅ bብ vቭ tትጥ cችጭ nንኝ kክ wው zዝዥ yይ dድ jጅ gግ fፍ pፕጵ aአ uኡ iኢ eእኤ oኦ"

    /** InScript (Hindi): other Indic scripts use the same keys — their Unicode blocks run in parallel. */
    private val INSCRIPT_ROWS = listOf("ौ ै ा ी ू ब ह ग द ज ड", "ो े ् ि ु प र क त च ट", "ं म न व ल स य")
    private const val INSCRIPT_SHIFT = "ौऔ ैऐ ाआ ीई ूऊ बभ हङ गघ दध जझ डढ ोओ ेए ्अ िइ ुउ पफ रऱ कख तथ चछ टठ ंँ मण नञ वऋ लळ सश यष"

    /** The InScript layout in another script: shift the code point; letters that do not exist there are simply absent. */
    private fun indic(id: String, label: String, space: String, title: String, locale: String, offset: Int, dict: String?): KeyboardLanguage {
        fun conv(t: String): String? {
            val r = t.map { c -> if (c in '\u0900'..'\u097F') c + offset else c }.joinToString("")
            return r.takeIf { it.all { ch -> Character.getType(ch) != Character.UNASSIGNED.toInt() } }
        }
        fun convAll(s: String) = s.split(' ').filter { it.isNotEmpty() }.mapNotNull(::conv).joinToString(" ")
        return L(id, label, space, title, locale, INSCRIPT_ROWS.map(::convAll), shift = convAll(INSCRIPT_SHIFT), dict = dict, hasCase = false)
    }
    private val QWERTZ = listOf("qwertzuiop", "asdfghjkl", "yxcvbnm")
    private const val RU_ROWS_1 = "йцукенгшщзх"
    private const val RU_ROWS_2 = "фывапролджэ"
    private const val RU_ROWS_3 = "ячсмитьбю"

    val RU = L("ru", "RU", "Русский", "Russian", "ru-RU", listOf(RU_ROWS_1, RU_ROWS_2, RU_ROWS_3), dict = "ru")
    val EN = L("en-gb", "GBR", "English (UK)", "English (UK)", "en-GB", QWERTY, dict = "en")

    val builtIn: List<KeyboardLanguage> = listOf(
        EN,
        L("en-us", "USA", "English (US)", "English (US)", "en-US", QWERTY, dict = "en"),
        // English regional variants use the same layout and dictionary, with their own speech locale.
        L("en-au", "AUS", "English (AU)", "English (Australia)", "en-AU", QWERTY, dict = "en"),
        L("en-ca", "CAN", "English (CA)", "English (Canada)", "en-CA", QWERTY, dict = "en"),
        L("en-in", "IND", "English (IN)", "English (India)", "en-IN", QWERTY, dict = "en"),
        L("en-ie", "IRL", "English (IE)", "English (Ireland)", "en-IE", QWERTY, dict = "en"),
        L("en-nz", "NZL", "English (NZ)", "English (New Zealand)", "en-NZ", QWERTY, dict = "en"),
        L("en-za", "ZAF", "English (ZA)", "English (South Africa)", "en-ZA", QWERTY, dict = "en"),
        L("uk", "UK", "Українська", "Ukrainian", "uk-UA", listOf("йцукенгшщзхї", "фівапролджє", "ячсмитьбю"), "гґ ь'ʼ"),
        L("be", "BE", "Беларуская", "Belarusian", "be-BY", listOf("йцукенгшўзх'", "фывапролджэ", "ячсмітьбю"), "её гґ", dict = null),
        L("kk", "KK", "Қазақ", "Kazakh", "kk-KZ", listOf("әіңғүұқөһ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = "kk"),
        L("ky", "KY", "Кыргызча", "Kyrgyz", "ky-KG", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), "нң оө уү", dict = null),
        L("tg", "TG", "Тоҷикӣ", "Tajik", "tg-TJ", listOf("ғӣқӯҳҷ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("tt", "TT", "Татарча", "Tatar", "tt-RU", listOf("әөүҗңһ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("ba", "BA", "Башҡортса", "Bashkir", "ba-RU", listOf("әөүғҡңҙҫһ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("mn", "MN", "Монгол", "Mongolian", "mn-MN", listOf("фцужэнгшүзкъ", "йыбөахролдп", "ячёсмитьвю"), "её", dict = null),
        L("bg", "BG", "Български", "Bulgarian", "bg-BG", listOf("явертъуиопшщ", "асдфгхйклчю", "зьцжбнм"), "иѝ", dict = "bg"),
        L("sr", "SR", "Српски", "Serbian", "sr-RS", listOf("љњертзуиопшђ", "асдфгхјклчћ", "џцвбнмж"), dict = "sr"),
        L("mk", "MK", "Македонски", "Macedonian", "mk-MK", listOf("љњертѕуиопшѓ", "асдфгхјклчќ", "зџцвбнмж"), "иѝ еѐ", dict = "mk"),
        L("de", "DE", "Deutsch", "German", "de-DE", listOf("qwertzuiopü", "asdfghjklöä", "yxcvbnm"), "sß eéè aàâ oô", dict = "de"),
        L("fr", "FR", "Français", "French", "fr-FR", listOf("azertyuiop", "qsdfghjklm", "wxcvbn'"), "aàâæä eéèêë iîï oôœö uùûü cç yÿ", dict = "fr"),
        L("es", "ES", "Español", "Spanish", "es-ES", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"), "aá eé ií oó uúü nñ", dict = "es"),
        L("it", "IT", "Italiano", "Italian", "it-IT", QWERTY, "aà eèé iì oò uù", dict = "it"),
        L("pt", "PT", "Português", "Portuguese", "pt-BR", listOf("qwertyuiop", "asdfghjklç", "zxcvbnm"), "aãáàâ eéê ií oõóô uúü", dict = "pt"),
        L("nl", "NL", "Nederlands", "Dutch", "nl-NL", QWERTY, "eéëè iïí oóö uúü aá", dict = "nl"),
        L("pl", "PL", "Polski", "Polish", "pl-PL", QWERTY, "aą cć eę lł nń oó sś zżź", dict = "pl"),
        L("cs", "CS", "Čeština", "Czech", "cs-CZ", listOf("qwertzuiopú", "asdfghjklů", "yxcvbnm"), "aá cč dď eéě ií nň oó rř sš tť uúů yý zž", dict = "cs"),
        L("sk", "SK", "Slovenčina", "Slovak", "sk-SK", listOf("qwertzuiopú", "asdfghjklô", "yxcvbnmä"), "aáä cč dď eé ií lĺľ nň oóô rŕ sš tť uú yý zž", dict = "sk"),
        L("sl", "SL", "Slovenščina", "Slovenian", "sl-SI", listOf("qwertzuiopš", "asdfghjklčž", "yxcvbnm"), "cčć sš zž", dict = "sl"),
        L("hr", "HR", "Hrvatski", "Croatian", "hr-HR", listOf("qwertzuiopšđ", "asdfghjklčćž", "yxcvbnm"), dict = "hr"),
        L("bs", "BS", "Bosanski", "Bosnian", "bs-BA", listOf("qwertzuiopšđ", "asdfghjklčćž", "yxcvbnm"), dict = "bs"),
        L("sq", "SQ", "Shqip", "Albanian", "sq-AL", listOf("qwertzuiopç", "asdfghjklë", "yxcvbnm"), dict = "sq"),
        L("hu", "HU", "Magyar", "Hungarian", "hu-HU", listOf("qwertzuiopőú", "asdfghjkléáű", "yxcvbnmöüó"), "aá eé ií oóöő uúüű", dict = "hu"),
        L("ro", "RO", "Română", "Romanian", "ro-RO", QWERTY, "aăâ iî sș tț", dict = "ro"),
        L("tr", "TR", "Türkçe", "Turkish", "tr-TR", listOf("qwertyuıopğü", "asdfghjklşi", "zxcvbnmöç"), "aâ iî uû", dict = "tr"),
        L("az", "AZ", "Azərbaycan", "Azerbaijani", "az-AZ", listOf("qwertyuiopöğ", "asdfghjklıə", "zxcvbnmçş"), "uü", dict = null),
        L("uz", "UZ", "Oʻzbek", "Uzbek", "uz-UZ", listOf("qwertyuiopʻ", "asdfghjkl", "zxcvbnm"), "oʻ gʻ", dict = null),
        L("sv", "SV", "Svenska", "Swedish", "sv-SE", listOf("qwertyuiopå", "asdfghjklöä", "zxcvbnm"), "eé aá", dict = "sv"),
        L("fi", "FI", "Suomi", "Finnish", "fi-FI", listOf("qwertyuiopå", "asdfghjklöä", "zxcvbnm"), "sš zž", dict = "fi"),
        L("no", "NO", "Norsk", "Norwegian", "nb-NO", listOf("qwertyuiopå", "asdfghjkløæ", "zxcvbnm"), "eéè oóòô aàá", dict = "no"),
        L("da", "DA", "Dansk", "Danish", "da-DK", listOf("qwertyuiopå", "asdfghjklæø", "zxcvbnm"), "eé aá oó", dict = "da"),
        L("is", "IS", "Íslenska", "Icelandic", "is-IS", listOf("qwertyuiopð", "asdfghjklæ", "zxcvbnmþ"), "aá eé ií oóö uú yý", dict = "is"),
        L("et", "ET", "Eesti", "Estonian", "et-EE", listOf("qwertyuiopüõ", "asdfghjklöä", "zxcvbnm"), "sš zž", dict = "et"),
        L("lv", "LV", "Latviešu", "Latvian", "lv-LV", QWERTY, "aā cč eē gģ iī kķ lļ nņ sš uū zž", dict = "lv"),
        L("lt", "LT", "Lietuvių", "Lithuanian", "lt-LT", listOf("ąčęėįšųūž", "qwertyuiop", "asdfghjkl", "zxcvbnm"), dict = "lt"),
        L("ca", "CA", "Català", "Catalan", "ca-ES", listOf("qwertyuiop", "asdfghjklç", "zxcvbnm"), "aà eéè ií oóò uúü l·", dict = "ca"),
        L("eu", "EU", "Euskara", "Basque", "eu-ES", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"), dict = "eu"),
        L("gl", "GL", "Galego", "Galician", "gl-ES", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"), "aá eé ií oó uúü", dict = "gl"),
        L("eo", "EO", "Esperanto", "Esperanto", "eo", QWERTY, "cĉ gĝ hĥ jĵ sŝ uŭ", dict = "eo"),
        L("mt", "MT", "Malti", "Maltese", "mt-MT", listOf("qwertyuiopġħ", "asdfghjklċ", "zxcvbnmż"), "aà eè iì oò uù", dict = null),
        L("ga", "GA", "Gaeilge", "Irish", "ga-IE", QWERTY, "aá eé ií oó uú", dict = null),
        L("cy", "CY", "Cymraeg", "Welsh", "cy-GB", QWERTY, "aâ eê iî oô uû wŵ yŷ", dict = null),
        L("af", "AF", "Afrikaans", "Afrikaans", "af-ZA", QWERTY, "eéèêë iîï oôö uûü yý", dict = "af"),
        L("id", "ID", "Indonesia", "Indonesian", "id-ID", QWERTY, dict = "id"),
        L("ms", "MS", "Melayu", "Malay", "ms-MY", QWERTY, dict = "ms"),
        L("tl", "TL", "Filipino", "Filipino", "fil-PH", QWERTY, "nñ", dict = "tl"),
        L("sw", "SW", "Kiswahili", "Swahili", "sw-KE", QWERTY, dict = null),
        L("vi", "VI", "Tiếng Việt", "Vietnamese (Telex)", "vi-VN", QWERTY, "aăâ dđ eê oôơ uư", dict = "vi", composer = Composer.TELEX, autoCorrect = false),
        L(
            "el", "EL", "Ελληνικά", "Greek", "el-GR", listOf("ςερτυθιοπ", "ασδφγηξκλ", "ζχψωβνμ"),
            "αά εέ ηή ιίϊΐ οό υύϋΰ ωώ σς", dict = "el"
        ),
        L(
            "ka", "KA", "ქართული", "Georgian", "ka-GE", listOf("ქწერტყუიოპ", "ასდფგჰჯკლ", "ზხცვბნმ"),
            shift = "წჭ რღ ტთ სშ ჯჟ ზძ ცჩ", dict = "ka", hasCase = false
        ),
        L(
            "hy", "HY", "Հայերեն", "Armenian", "hy-AM", listOf("էթփձջրչճժծ", "քոեռտըւիօպ", "ասդֆգհյկլխ", "զղցվբնմշ"),
            "եև", dict = "hy"
        ),
        L("he", "HE", "עברית", "Hebrew", "he-IL", listOf("קראטוןםפ", "שדגכעיחלךף", "זסבהנמצתץ"), dict = "he", hasCase = false, rtl = true),
        L(
            "ar", "AR", "العربية", "Arabic", "ar-SA",
            ARABIC_ROWS,
            "اأإآ يى هة وؤ", dict = "ar", hasCase = false, rtl = true
        ),
        L(
            "ar-eg", "EG", "العربية (مصر)", "Arabic (Egypt)", "ar-EG", ARABIC_ROWS,
            "اأإآ يى هة وؤ ًَ ٌُ ٍِ", shift = "ضَ صً ثُ قٌ فِ غٍ عْ هّ خـ اٱ يئ",
            dict = "ar", hasCase = false, rtl = true
        ),
        L(
            "fa", "FA", "فارسی", "Persian", "fa-IR",
            listOf("ض ص ث ق ف غ ع ه خ ح ج چ", "ش س ی ب ل ا ت ن م ک گ", "ظ ط ز ر ذ د پ و ژ"),
            "اآأ یئ هۀ وؤ", dict = "fa", hasCase = false, rtl = true
        ),
        L(
            "ur", "UR", "اردو", "Urdu", "ur-PK",
            listOf("ط ص ھ د ٹ پ ت ب ج ح", "م و ر ن ل ہ ا ک ی", "ق ف ے س ش غ ع"),
            "دڈذ رڑزژ نں سث تث ضظ حخ جچ کگ اآ یئ ہۃ", dict = "ur", hasCase = false, rtl = true
        ),
        L(
            "hi", "HI", "हिन्दी", "Hindi", "hi-IN",
            listOf("ौ ै ा ी ू ब ह ग द ज ड", "ो े ् ि ु प र क त च ट", "ं म न व ल स य"),
            accents = "रृऋ",
            shift = "ौऔ ैऐ ाआ ीई ूऊ बभ हङ गघ दध जझ डढ ोओ ेए ्अ िइ ुउ पफ रऱ कख तथ चछ टठ ंँ मण नञ वऋ लळ सश यष",
            dict = "hi", hasCase = false
        ),
        L(
            "mr", "MR", "मराठी", "Marathi", "mr-IN",
            listOf("ौ ै ा ी ू ब ह ग द ज ड", "ो े ् ि ु प र क त च ट", "ं म न व ल स य"),
            accents = "रृऋ लळ",
            shift = "ौऔ ैऐ ाआ ीई ूऊ बभ हङ गघ दध जझ डढ ोओ ेए ्अ िइ ुउ पफ रऱ कख तथ चछ टठ ंँ मण नञ वऋ लळ सश यष",
            dict = null, hasCase = false
        ),
        L(
            "ne", "NE", "नेपाली", "Nepali", "ne-NP",
            listOf("ौ ै ा ी ू ब ह ग द ज ड", "ो े ् ि ु प र क त च ट", "ं म न व ल स य"),
            shift = "ौऔ ैऐ ाआ ीई ूऊ बभ हङ गघ दध जझ डढ ोओ ेए ्अ िइ ुउ पफ रऱ कख तथ चछ टठ ंँ मण नञ वऋ लळ सश यष",
            dict = null, hasCase = false
        ),
        L(
            "th", "TH", "ไทย", "Thai", "th-TH",
            listOf("ๅภถุึคตจขช", "ๆไำพะัีรนยบลฃ", "ฟหกดเ้่าสวง", "ผปแอิืทมใฝ"),
            shift = "ๅ+ ภ๑ ถ๒ ุ๓ ึ๔ คู ต฿ จ๕ ข๖ ช๗ ไ\" ำฎ พฑ ะธ ัํ ี๊ รณ นฯ ยญ บฐ ฃฅ ฟฤ หฆ กฏ ดโ เฌ ้็ ่๋ าษ สศ วซ ผ( ป) แฉ อฮ ิฺ ื์ มฒ ใฬ ฝฦ",
            dict = "th", hasCase = false, autoCorrect = false
        ),
        // Burmese (Myanmar): like Myanmar in Windows and Gboard — letters in Unicode logical order
        L(
            "my", "MY", "မြန်မာ", "Burmese (Myanmar)", "my-MM",
            listOf("ဆ တ န မ အ ပ က င သ စ ဟ", "ေ ျ ိ ် ါ ့ ြ ု ူ း ဒ", "ဖ ထ ခ လ ဘ ည ာ ယ ရ"),
            accents = "း၊။ ဧ၏ ယ၎",
            shift = "ဆဈ တဝ နဣ မ၎ အဤ ပ၌ ကဥ င၍ သဿ စဏ ဟဧ ေဗ ျှ ိီ ်္ ါွ ့ံ ြဲ ုဍ ူဓ းဂ ဒဎ ဖဇ ထဌ ခဃ လဠ ဘဋ ညဉ ာဦ ယဩ ရဪ",
            dict = null, hasCase = false, autoCorrect = false
        ),
        // Khmer: NiDA layout
        L(
            "km", "KM", "ខ្មែរ", "Khmer", "km-KH",
            listOf("ឆ ឹ េ រ ត យ ុ ិ ោ ផ ៀ ឪ", "ា ស ដ ថ ង ហ ្ ក ល ើ ់", "ឋ ខ ច វ ប ន ម ។ ៊"),
            accents = "អឯឰឱឲឳ ។ៗ៕",
            shift = "ឆឈ ឹឺ េែ រឬ តទ យួ ុូ ិី ោៅ ផភ ៀឿ ឪឧ ាាំ សៃ ដឌ ថធ ងអ ហះ ្ញ កគ លឡ ើោះ ់៉ ឋឍ ខឃ ចជ វេះ បព នណ មំ ។៕ ៊ុះ",
            dict = null, hasCase = false, autoCorrect = false
        ),
        // Lao: the top row holds the letters that sit on the digits of a standard Lao keyboard
        L(
            "lo", "LO", "ລາວ", "Lao", "lo-LA",
            listOf("ຢ ຟ ໂ ຖ ຸ ູ ຄ ຕ ຈ ຂ ຊ ໍ", "ົ ໄ ຳ ພ ະ ິ ີ ຮ ນ ຍ ບ ລ", "ັ ຫ ກ ດ ເ ້ ່ າ ສ ວ ງ", "ຜ ປ ແ ອ ຶ ື ທ ມ ໃ ຝ"),
            shift = "ຫໜ ມໝ ້໊ ່໋ ຍຽ ໃຼ",
            dict = null, hasCase = false, autoCorrect = false
        ),
        // Sinhala: Wijesekara layout
        L(
            "si", "SI", "සිංහල", "Sinhala", "si-LK",
            listOf("ු අ ැ ර එ හ ම ස ද ච ඤ", "් ි ා ෙ ට ය ව න ක ත", "ං ජ ඩ ඉ බ ප ල ග"),
            accents = "අආඇඈ එඒඓ ඔඕඖ ෙෛොෝෞ දඳ ඩඬ ගඟ ජඦ ංඃ",
            shift = "ුූ අඋ ැෑ රඍ එඔ හශ මඹ සෂ දධ චඡ ඤඥ ිී ාෘ ෙෆ ටඨ ය්‍ය වළු නණ කඛ තථ ංඞ ජඣ ඩඪ ඉඊ බභ පඵ ලළ ගඝ",
            dict = "si", hasCase = false
        ),
        L(
            "ps", "PS", "پښتو", "Pashto", "ps-AF",
            listOf("ض ص ث ق ف غ ع ه خ ح ج چ", "ش س ی ب ل ا ت ن م ک ګ", "ظ ط ز ر ذ د پ و ږ ژ"),
            "تټ دډ رړ سښ نڼ یۍېئ جځ حڅ اآ", dict = null, hasCase = false, rtl = true
        ),
        L(
            "ckb", "CKB", "کوردی", "Kurdish (Sorani)", "ckb-IQ",
            listOf("ق و ە ر ت ی ئ ح ۆ پ ع", "ا س ش د ف گ ھ ژ ک ل", "ز خ ج چ ڤ ب ن م غ"),
            "رڕ لڵ یێ", dict = null, hasCase = false, rtl = true
        ),
        L(
            "ug", "UG", "ئۇيغۇرچە", "Uyghur", "ug-CN",
            listOf("چ ۋ ې ر ت ي ۇ ڭ و پ ف ج", "ھ س د ا ە ى ق ك ل گ خ", "ز ش غ ۈ ب ن م ۆ ژ"),
            "ىئ", dict = null, hasCase = false, rtl = true
        ),
        // Languages of Russia and its neighbours in Cyrillic: the Russian layout plus a row of their own letters
        L("cv", "CV", "Чӑвашла", "Chuvash", "cv-RU", listOf("ӑӗҫӳ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("sah", "SAH", "Саха тыла", "Yakut", "sah-RU", listOf("ҕҥөһү", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("os", "OS", "Ирон", "Ossetian", "os-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), "аӕ", dict = null),
        L("ce", "CE", "Нохчийн", "Chechen", "ce-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("kbd", "KBD", "Адыгэбзэ", "Kabardian", "kbd-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("av", "AV", "Магӏарул", "Avar", "av-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("udm", "UDM", "Удмурт", "Udmurt", "udm-RU", listOf("ӝӟӥӧӵ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("mhr", "MHR", "Марий", "Meadow Mari", "mhr-RU", listOf("ӓҥӧӱ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("kv", "KV", "Коми", "Komi", "kv-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), "иі оӧ", dict = null),
        L("bua", "BUA", "Буряад", "Buryat", "bua-RU", listOf("үөһ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("tyv", "TYV", "Тыва", "Tuvan", "tyv-RU", listOf("ңөү", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("kjh", "KJH", "Хакас", "Khakas", "kjh-RU", listOf("іғңӧӱӌ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("crh", "CRH", "Qırımtatar", "Crimean Tatar", "crh-UA", QWERTY, "cç gğ iı nñ oö sş uü", dict = null),
        L("gag", "GAG", "Gagauz", "Gagauz", "gag-MD", QWERTY, "aä eê iı oö sş tţ uü", dict = null),
        // European languages in Latin script
        L("oc", "OC", "Occitan", "Occitan", "oc-FR", QWERTY, "aàá eèé iíï oòó uúü cç", dict = null),
        L("co", "CO", "Corsu", "Corsican", "co-FR", QWERTY, "aà eè iì oò uù", dict = null),
        L("ast", "AST", "Asturianu", "Asturian", "ast-ES", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"), "aá eé ií oó uúü hḥ lḷ", dict = null),
        L("rm", "RM", "Rumantsch", "Romansh", "rm-CH", QWERTZ, "aàä eèéë iì oòö uùü", dict = null),
        L("sc", "SC", "Sardu", "Sardinian", "sc-IT", QWERTY, "aà eè iì oò uù", dict = null),
        // Africa
        L("rw", "RW", "Kinyarwanda", "Kinyarwanda", "rw-RW", QWERTY, dict = null),
        L("sn", "SN", "chiShona", "Shona", "sn-ZW", QWERTY, dict = null),
        L("ny", "NY", "Chichewa", "Chewa (Nyanja)", "ny-MW", QWERTY, "wŵ", dict = null),
        L("st", "ST", "Sesotho", "Sesotho", "st-ZA", QWERTY, dict = null),
        L("tn", "TN", "Setswana", "Setswana", "tn-BW", QWERTY, "eê oô", dict = null),
        L("ig", "IG", "Igbo", "Igbo", "ig-NG", QWERTY, "iị oọ uụ nṅ", dict = null),
        L("om", "OM", "Afaan Oromoo", "Oromo", "om-ET", QWERTY, dict = null),
        L("ln", "LN", "Lingála", "Lingala", "ln-CD", QWERTY, "eɛé oɔó aá ií uú", dict = null),
        L("ak", "AK", "Twi", "Twi (Akan)", "ak-GH", QWERTY, "eɛ oɔ nŋ", dict = null),
        L("ee", "EE", "Eʋegbe", "Ewe", "ee-GH", QWERTY, "dɖ fƒ gɣ vʋ eɛ oɔ nŋ", dict = null),
        L("ff", "FF", "Pulaar", "Fula", "ff-SN", QWERTY, "bɓ dɗ nŋñ yƴ", dict = null),
        L("bm", "BM", "Bamanankan", "Bambara", "bm-ML", QWERTY, "eɛ oɔ nɲŋ", dict = null),
        L("wo", "WO", "Wolof", "Wolof", "wo-SN", QWERTY, "aà eéë oó nñŋ", dict = null),
        L("kab", "KAB", "Taqbaylit", "Kabyle", "kab-DZ", QWERTY, "cč dḍ gǧɣ hḥ rṛ sṣ tṭ zẓ eɛ", dict = null),
        // Asia and Oceania in Latin script
        L("hmn", "HMN", "Hmoob", "Hmong", "hmn", QWERTY, dict = null),
        L("sm", "SM", "Gagana Samoa", "Samoan", "sm-WS", QWERTY, "aā eē iī oō uū", dict = null),
        L("to", "TO", "Lea faka-Tonga", "Tongan", "to-TO", QWERTY, "aā eē iī oō uū", dict = null),
        L("fj", "FJ", "Vosa Vakaviti", "Fijian", "fj-FJ", QWERTY, dict = null),
        // Americas
        L("qu", "QU", "Runa Simi", "Quechua", "qu-PE", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"), dict = null),
        L("gn", "GN", "Avañeʼẽ", "Guarani", "gn-PY", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnmʼ"), "aã eẽ iĩ oõ uũ yỹ", dict = null),
        L("bn", "BN", "বাংলা", "Bengali", "bn-IN", BENGALI_ROWS, accents = "আা ইি ঈী উু ঊূ এে ঐৈ ওো ঔৌ", shift = "আা ইি ঈী উু ঊূ এে ঐৈ ওো ঔৌ", dict = "bn", hasCase = false),
        L("bn-bd", "BD", "বাংলা (বাংলাদেশ)", "Bengali (Bangladesh)", "bn-BD", BENGALI_ROWS, accents = "আা ইি ঈী উু ঊূ এে ঐৈ ওো ঔৌ", shift = "আা ইি ঈী উু ঊূ এে ঐৈ ওো ঔৌ", dict = "bn", hasCase = false),
        indic("pa", "PA", "ਪੰਜਾਬੀ", "Punjabi", "pa-IN", 0x100, null),
        indic("gu", "GU", "ગુજરાતી", "Gujarati", "gu-IN", 0x180, null),
        indic("or", "OR", "ଓଡ଼ିଆ", "Odia", "or-IN", 0x200, null),
        indic("ta", "TA", "தமிழ்", "Tamil", "ta-IN", 0x280, "ta"),
        indic("te", "TE", "తెలుగు", "Telugu", "te-IN", 0x300, "te"),
        indic("kn", "KN", "ಕನ್ನಡ", "Kannada", "kn-IN", 0x380, null),
        indic("ml", "ML", "മലയാളം", "Malayalam", "ml-IN", 0x400, "ml"),
        L("zh", "中", "中文 · 拼音", "Chinese (Pinyin)", "zh-CN", QWERTY, dict = null, hasCase = false, composer = Composer.PINYIN, autoCorrect = false),
        L("zh-tw", "繁", "中文 · 繁體", "Chinese Traditional (Pinyin)", "zh-TW", QWERTY, dict = null, hasCase = false, composer = Composer.PINYIN, autoCorrect = false),
        L("ja", "あ", "日本語", "Japanese (Romaji → Kana)", "ja-JP", QWERTY, dict = null, hasCase = false, composer = Composer.KANA, autoCorrect = false),
        L("br", "BR", "Brezhoneg", "Breton", "br-FR", QWERTY, "eê uùü nñ", dict = "br"),
        L("la", "LA", "Latina", "Latin", "la", QWERTY, "aā eē iī oō uū", dict = null),
        L("lb", "LB", "Lëtzebuergesch", "Luxembourgish", "lb-LU", QWERTZ, "eéëè aä uü", dict = null),
        L("fy", "FY", "Frysk", "Frisian", "fy-NL", QWERTY, "aâ eêé oô uûú", dict = null),
        L("fo", "FO", "Føroyskt", "Faroese", "fo-FO", listOf("qwertyuiopå", "asdfghjklæø", "zxcvbnmð"), "aá ií oó uú yý", dict = null),
        L("gd", "GD", "Gàidhlig", "Scottish Gaelic", "gd-GB", QWERTY, "aà eè iì oò uù", dict = null),
        L("ht", "HT", "Kreyòl", "Haitian Creole", "ht-HT", QWERTY, "aà eè oò", dict = null),
        L("mi", "MI", "Māori", "Māori", "mi-NZ", QWERTY, "aā eē iī oō uū", dict = null),
        L("haw", "HAW", "ʻŌlelo Hawaiʻi", "Hawaiian", "haw-US", QWERTY, "aā eē iī oō uū", dict = null),
        L("so", "SO", "Soomaali", "Somali", "so-SO", QWERTY, dict = null),
        L("yo", "YO", "Yorùbá", "Yoruba", "yo-NG", QWERTY, "eẹéè oọóò sṣ aáà iíì uúù", dict = null),
        L("ha", "HA", "Hausa", "Hausa", "ha-NG", QWERTY, "bɓ dɗ kƙ yƴ", dict = null),
        L("zu", "ZU", "isiZulu", "Zulu", "zu-ZA", QWERTY, dict = null),
        L("xh", "XH", "isiXhosa", "Xhosa", "xh-ZA", QWERTY, dict = null),
        L("jv", "JV", "Jawa", "Javanese", "jv-ID", QWERTY, "eéè", dict = null),
        L("su", "SU", "Sunda", "Sundanese", "su-ID", QWERTY, "eé", dict = null),
        L("ceb", "CEB", "Cebuano", "Cebuano", "ceb-PH", QWERTY, dict = null),
        L("mg", "MG", "Malagasy", "Malagasy", "mg-MG", QWERTY, "oô", dict = null),
        L("tk", "TK", "Türkmen", "Turkmen", "tk-TM", listOf("qwertyuiopňä", "asdfghjklşü", "zxcvbnmçöý"), "zž", dict = null),
        L("ku", "KU", "Kurdî", "Kurdish (Kurmanji)", "ku-TR", QWERTY, "eê iî uû cç sş", dict = null),
        // Ethiopic script: Latin input becomes syllables (sel → ሰል, selam → ሰላም), see Ethiopic.
        // The small label and long press are the syllable itself: it can also be inserted directly
        L(
            "am", "AM", "አማርኛ", "Amharic", "am-ET", QWERTY, ETHIOPIC_ACCENTS,
            dict = "am", hasCase = false, composer = Composer.ETHIOPIC, autoCorrect = false
        ),
        L(
            "ti", "TI", "ትግርኛ", "Tigrinya", "ti-ER", QWERTY, ETHIOPIC_ACCENTS,
            dict = null, hasCase = false, composer = Composer.ETHIOPIC, autoCorrect = false
        ),
        // ---- Languages of Russia and neighbours (Cyrillic)
        L("myv", "MYV", "Эрзянь", "Erzya", "myv-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("mdf", "MDF", "Мокшень", "Moksha", "mdf-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), "аӓ ыә", dict = null),
        L("xal", "XAL", "Хальмг", "Kalmyk", "xal-RU", listOf("әҗңөүһ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("alt", "ALT", "Алтай", "Altai", "alt-RU", listOf("јҥӧӱ", RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("krc", "KRC", "Къарачай-Малкъар", "Karachay-Balkar", "krc-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), "уў", dict = null),
        L("kum", "KUM", "Къумукъ", "Kumyk", "kum-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), dict = null),
        L("nog", "NOG", "Ногай", "Nogai", "nog-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"), "аӓ оӧ уӱ", dict = null),
        L("ady", "ADY", "Адыгабзэ", "Adyghe", "ady-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("inh", "INH", "Гӏалгӏай", "Ingush", "inh-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("lez", "LEZ", "Лезги", "Lezgin", "lez-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("dar", "DAR", "Дарган", "Dargwa", "dar-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("lbe", "LBE", "Лакку", "Lak", "lbe-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("tab", "TAB", "Табасаран", "Tabasaran", "tab-RU", listOf(RU_ROWS_1 + "ъ", RU_ROWS_2 + "ӏ", RU_ROWS_3 + "ё"), dict = null),
        L("ab", "AB", "Аԥсуа", "Abkhaz", "ab-GE", listOf("ҕҙҟҭҳҷҽҿ", RU_ROWS_1 + "ъ", RU_ROWS_2 + "ԥ", RU_ROWS_3 + "ә"), dict = null),
        L("kaa", "KAA", "Qaraqalpaq", "Karakalpak", "kaa-UZ", QWERTY, "aá gǵ iı nń oó uú", dict = null),
        // ---- Europe (Latin script)
        L("hsb", "HSB", "Hornjoserbšćina", "Upper Sorbian", "hsb-DE", QWERTZ, "cčć eě lł nń oó rř sš zž", dict = null),
        L("dsb", "DSB", "Dolnoserbšćina", "Lower Sorbian", "dsb-DE", QWERTZ, "cčć eě lł nń oó rŕ sšś zžź", dict = null),
        L("szl", "SZL", "Ślōnsko", "Silesian", "szl-PL", QWERTY, "aã oōôõŏ uů cć lł nń sś zżź", dict = null),
        L("csb", "CSB", "Kaszëbsczi", "Kashubian", "csb-PL", QWERTY, "aąã eéë oòóô uù lł nń zż", dict = null),
        L("se", "SE", "Davvisámegiella", "Northern Sámi", "se-NO", listOf("áqwertyuiopå", "asdfghjklöä", "zčŧcvbnmđŋš"), "zž", dict = null),
        L("kl", "KL", "Kalaallisut", "Greenlandic", "kl-GL", listOf("qwertyuiopå", "asdfghjklæø", "zxcvbnm"), dict = null),
        L("wa", "WA", "Walon", "Walloon", "wa-BE", listOf("azertyuiop", "qsdfghjklm", "wxcvbn"), "aâå eèéêë iî oô uû", dict = null),
        L("li", "LI", "Limburgs", "Limburgish", "li-NL", QWERTY, "eèéë oó", dict = null),
        L("scn", "SCN", "Sicilianu", "Sicilian", "scn-IT", QWERTY, "aàâ eèê iìî oòô uùû", dict = null),
        L("vec", "VEC", "Vèneto", "Venetian", "vec-IT", QWERTY, "aà eèé iì oòó uù", dict = null),
        L("fur", "FUR", "Furlan", "Friulian", "fur-IT", QWERTY, "aàâ eèê iìî oòô uùû cç", dict = null),
        L("lij", "LIJ", "Lìgure", "Ligurian", "lij-IT", QWERTY, "aàâ eèéê iì oòóô uùû", dict = null),
        L("an", "AN", "Aragonés", "Aragonese", "an-ES", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"), "aá eé ií oó uúü", dict = null),
        L("ia", "IA", "Interlingua", "Interlingua", "ia-001", QWERTY, dict = null),
        L("io", "IO", "Ido", "Ido", "io-001", QWERTY, dict = null),
        // ---- Africa, Oceania, Americas (Latin script)
        L("lg", "LG", "Luganda", "Luganda", "lg-UG", QWERTY, "nŋ", dict = null),
        L("rn", "RN", "Ikirundi", "Kirundi", "rn-BI", QWERTY, dict = null),
        L("ki", "KI", "Gĩkũyũ", "Kikuyu", "ki-KE", QWERTY, "iĩ uũ", dict = null),
        L("nso", "NSO", "Sepedi", "Northern Sotho", "nso-ZA", QWERTY, "eê oô sš", dict = null),
        L("ss", "SS", "SiSwati", "Swati", "ss-SZ", QWERTY, dict = null),
        L("ve", "VE", "Tshivenḓa", "Venda", "ve-ZA", QWERTY, "dḓ lḽ nṋṅ tṱ", dict = null),
        L("ts", "TS", "Xitsonga", "Tsonga", "ts-ZA", QWERTY, dict = null),
        L("sg", "SG", "Sängö", "Sango", "sg-CF", QWERTY, "aâä eêë iîï oôö uûü", dict = null),
        L("kg", "KG", "Kikongo", "Kongo", "kg-CD", QWERTY, dict = null),
        L("tpi", "TPI", "Tok Pisin", "Tok Pisin", "tpi-PG", QWERTY, dict = null),
        L("bi", "BI", "Bislama", "Bislama", "bi-VU", QWERTY, dict = null),
        L("ty", "TY", "Reo Tahiti", "Tahitian", "ty-PF", QWERTY, "aā eē iī oō uū", dict = null),
        L("ch", "CH", "Chamoru", "Chamorro", "ch-GU", QWERTY, "aå nñ", dict = null),
        L("ay", "AY", "Aymar aru", "Aymara", "ay-BO", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"), "aä iï uü", dict = null),
        L("nah", "NAH", "Nāhuatl", "Nahuatl", "nah-MX", QWERTY, "aā eē iī oō", dict = null),
        L("pap", "PAP", "Papiamentu", "Papiamentu", "pap-CW", listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm"), "aá eèé ií oòó uùúü", dict = null),
        // ---- Asia: scripts
        L(
            "sd", "SD", "سنڌي", "Sindhi", "sd-PK",
            listOf("ق ص ي ر ت ٽ ث ع ڳ و ڦ", "ا س د ف گ ه ج ڪ ل ک", "ز خ ط ڄ ب ن م ڇ چ"),
            "دڏڌڊڍ جڃڄ بٻڀ نڻ گڱ ڪک اآ يئ", dict = null, hasCase = false, rtl = true
        ),
        L(
            "dv", "DV", "ދިވެހި", "Dhivehi", "dv-MV",
            listOf("ަ ާ ި ީ ު ޫ ެ ޭ ޮ ޯ ް", "ހ ށ ނ ރ ބ ޅ ކ އ", "ވ މ ފ ދ ތ ލ ގ ޏ", "ސ ޑ ޒ ޓ ޔ ޕ ޖ ޗ"),
            "ހޙޚ ތޘ ޒޛޜޡ ސޝޞ ދޟ ޓޠ އޢ ގޣ ކޤ ވޥ",
            dict = null, hasCase = false, rtl = true, autoCorrect = false
        ),
        L(
            "bo", "BO", "བོད་ཡིག", "Tibetan", "bo-CN",
            listOf("ཀ ཁ ག ང ཅ ཆ ཇ ཉ ཏ ཐ", "ད ན པ ཕ བ མ ཙ ཚ ཛ ཝ", "ཞ ཟ འ ཡ ར ལ ཤ ས ཧ ཨ", "ི ུ ེ ོ ་ ། ྱ ྲ ླ"),
            shift = "ཀྐ ཁྑ གྒ ངྔ ཅྕ ཆྖ ཇྗ ཉྙ ཏྟ ཐྠ དྡ ནྣ པྤ ཕྥ བྦ མྨ ཙྩ ཚྪ ཛྫ ཝྭ ཞྮ ཟྯ འྰ ཡྻ རྼ ལླ ཤྵ སྶ ཧྷ ཨྸ",
            dict = null, hasCase = false, autoCorrect = false
        ),
        L("yi", "YI", "ייִדיש", "Yiddish", "yi-001", listOf("קראטוןםפ", "שדגכעיחלךף", "זסבהנמצתץ"), "אאַאָ ווּװױ ייִײײַ פפּפֿ ככּ ששׂ תתּ", dict = null, hasCase = false, rtl = true),
        indic("sa", "SA", "संस्कृतम्", "Sanskrit", "sa-IN", 0, null),
        indic("mai", "MAI", "मैथिली", "Maithili", "mai-IN", 0, null),
        indic("as", "AS", "অসমীয়া", "Assamese", "as-IN", 0x80, null),
        L(
            "ko", "KO", "한국어", "Korean", "ko-KR",
            listOf("ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔ", "ㅁㄴㅇㄹㅎㅗㅓㅏㅣ", "ㅋㅌㅊㅍㅠㅜㅡ"),
            shift = "ㅂㅃ ㅈㅉ ㄷㄸ ㄱㄲ ㅅㅆ ㅐㅒ ㅔㅖ",
            dict = "ko", hasCase = false, composer = Composer.HANGUL, autoCorrect = false
        )
    )

    /** Languages from plugins (the "languages" field). */
    var extra by mutableStateOf<List<KeyboardLanguage>>(emptyList())

    /** Languages the user imported from files; they survive restarts. */
    var imported by mutableStateOf<List<KeyboardLanguage>>(emptyList())
        private set

    private const val USER_LANGS_KEY = "user_languages"

    val all: List<KeyboardLanguage>
        get() = builtIn +
            imported.filter { i -> builtIn.none { it.id == i.id } } +
            extra.filter { e -> builtIn.none { it.id == e.id } && imported.none { it.id == e.id } }

    fun byId(id: String): KeyboardLanguage? =
        (extra.firstOrNull { it.id == id } ?: imported.firstOrNull { it.id == id }
            ?: builtIn.firstOrNull { it.id == id } ?: if (id == "en") EN else null)?.let(::withUser)

    /** Returns the unmodified layout declared by the app, a plugin or an imported file. */
    fun original(id: String): KeyboardLanguage? =
        extra.firstOrNull { it.id == id } ?: imported.firstOrNull { it.id == id }
            ?: builtIn.firstOrNull { it.id == id } ?: if (id == "en") EN else null

    // ------------------------------------------------------------------ imported language files

    /** Restores the languages imported earlier; call once at start, before the settings are read. */
    fun loadImported(context: Context) {
        val raw = runCatching { KeyboardPrefs.prefs(context).getString(USER_LANGS_KEY, null) }.getOrNull() ?: return
        if (raw.isBlank() || imported.isNotEmpty()) return
        imported = runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                runCatching { parse(o, "user") }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Parses an imported language file: one language object, a bare array of them
     * or {"languages": [...]}. Languages with the same id are replaced. Returns what was added.
     */
    fun importFile(context: Context, text: String): List<KeyboardLanguage> {
        val trimmed = text.trim()
        require(trimmed.isNotEmpty()) { "The file is empty" }
        val arr: JSONArray = when (trimmed.first()) {
            '[' -> JSONArray(trimmed)
            else -> JSONObject(trimmed).optJSONArray("languages") ?: JSONArray().put(JSONObject(trimmed))
        }
        require(arr.length() in 1..20) { "No languages in the file" }
        val parsed = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            runCatching { parse(o, "user") }.getOrElse { e ->
                throw IllegalArgumentException("${o.optString("id", "?")}: ${e.message}", e)
            }
        }
        require(parsed.isNotEmpty()) { "No valid languages found" }
        imported = imported.filter { old -> parsed.none { it.id == old.id } } + parsed
        KeyboardPrefs.edit(context) {
            putString(USER_LANGS_KEY, JSONArray().apply { imported.forEach { put(it.toJson()) } }.toString())
        }
        return parsed
    }

    /** Forgets an imported language (only the ones from files, not built-ins or plugins). */
    fun removeImported(context: Context, id: String) {
        if (imported.none { it.id == id }) return
        imported = imported.filter { it.id != id }
        KeyboardPrefs.edit(context) {
            putString(USER_LANGS_KEY, JSONArray().apply { imported.forEach { put(it.toJson()) } }.toString())
        }
    }

    /** The language in the import format: the same schema that parse() reads. */
    private fun KeyboardLanguage.toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", spaceLabel)
        put("label", label)
        put("title", title)
        put("locale", locale)
        put("rows", JSONArray().apply { rows.forEach { put(JSONArray(it)) } })
        if (shiftMap.isNotEmpty()) put("shift", JSONObject().apply { shiftMap.forEach { (k, v) -> put(k, v) } })
        if (accents.isNotEmpty()) put("variants", JSONObject().apply { accents.forEach { (k, v) -> put(k, JSONArray(v)) } })
        if (dict != null) put("dictionary", dict)
        put("hasCase", hasCase)
        put("autoCorrect", autoCorrect)
        put("rtl", rtl)
    }

    fun enabled(settings: KeyboardSettings): List<KeyboardLanguage> {
        applyUserLayouts(settings.langLayouts)
        val selected = settings.languages.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals("ru", ignoreCase = true) }
            .distinct()
            .mapNotNull(::byId)
        return (selected.ifEmpty { listOf(EN).map(::withUser) })
            .let { languages ->
                if (languages.any { it.baseId == "en" }) languages.sortedBy { if (it.baseId == "en") 0 else 1 }
                else listOf(withUser(EN)) + languages
            }
    }

    // ------------------------------------------------------------------ custom layouts

    @Volatile private var userRaw = ""
    /** Language code → custom layout rows (the "lang_layouts" setting). */
    @Volatile var userRows: Map<String, List<List<String>>> = emptyMap()
        private set
    private val userCache = HashMap<String, Pair<KeyboardLanguage, KeyboardLanguage>>()

    @Synchronized
    fun applyUserLayouts(raw: String) {
        if (raw == userRaw) return
        userRows = parseUserLayouts(raw)
        userCache.clear()
        userRaw = raw
    }

    fun parseUserLayouts(raw: String): Map<String, List<List<String>>> = runCatching {
        if (raw.isBlank()) return emptyMap()
        val o = JSONObject(raw)
        o.keys().asSequence().mapNotNull { id ->
            val saved = o.optJSONArray(id) ?: return@mapNotNull null
            val rows = (0 until saved.length()).mapNotNull { index ->
                when (val row = saved.opt(index)) {
                    is JSONArray -> (0 until row.length()).mapNotNull { row.opt(it) as? String }.takeIf { keys -> keys.none { it.isBlank() } }
                    is String -> parseRowText(row)
                    else -> null
                }?.takeIf { it.isNotEmpty() }
            }
            if (rows.size in 1..5 && rows.all { it.size <= 14 }) id to rows else null
        }.toMap()
    }.getOrDefault(emptyMap())

    /** The language with its custom layout, if one is set; otherwise the language itself. */
    @Synchronized
    fun withUser(lang: KeyboardLanguage): KeyboardLanguage {
        val base = original(lang.id) ?: lang
        val rows = userRows[base.id] ?: return base
        val cached = userCache[base.id]
        if (cached?.first === base) return cached.second
        return base.withRows(rows).also { userCache[base.id] = base to it }
    }

    /** "qwerty" — per character, "sh ch q" — per key, ["sh"] — a single key. */
    fun rowToText(row: List<String>): String {
        val spaced = row.joinToString(" ")
        val compact = row.joinToString("")
        return when {
            parseRowText(compact) == row -> compact
            parseRowText(spaced) == row -> spaced
            else -> JSONArray(row).toString()
        }
    }

    fun parseRowText(text: String): List<String> {
        val row = text.trim()
        if (row.startsWith('[') && row.endsWith(']')) {
            runCatching {
                val keys = JSONArray(row)
                (0 until keys.length()).map { keys.get(it) as String }.takeIf { it.none(String::isBlank) }
            }.getOrNull()?.let { return it }
        }
        return if (row.any(Char::isWhitespace)) row.split(Regex("\\s+")).filter { it.isNotBlank() } else r(row)
    }

    /** Preset layouts: the well-known Latin and Cyrillic ones and the layouts of all languages. */
    val presets: List<Pair<String, List<String>>> by lazy {
        listOf(
            "QWERTY" to QWERTY,
            "QWERTZ" to QWERTZ,
            "AZERTY" to listOf("azertyuiop", "qsdfghjklm", "wxcvbn"),
            "Colemak" to listOf("qwfpgjluy", "arstdhneio", "zxcvbkm"),
            "Dvorak" to listOf("pyfgcrl", "aoeuidhtns", "qjkxbmwvz"),
            "ЙЦУКЕН" to listOf(RU_ROWS_1, RU_ROWS_2, RU_ROWS_3),
            "ЙЦУКЕН + ё ъ" to listOf(RU_ROWS_1 + "ъ", RU_ROWS_2, RU_ROWS_3 + "ё"),
            "YAVERTY (phonetic)" to listOf("явертыуиопшщ", "асдфгчйклэю", "зьцжбнмх")
        )
    }

    /** Language from a plugin: { "id", "name", "label", "locale", "rows": ["...", ...], "shift": {..}, "variants": {..} }. */
    fun parse(o: JSONObject, pluginId: String): KeyboardLanguage {
        val id = o.optString("id").trim().lowercase()
        require(Regex("^[a-z]{2,3}([-_][a-z0-9]{2,8})?$").matches(id)) { "languages: id must look like \"xx\" or \"xx-yy\"" }
        val rowsArr = o.optJSONArray("rows") ?: throw IllegalArgumentException("languages.$id: rows are required")
        require(rowsArr.length() in 1..5) { "languages.$id: from 1 to 5 rows" }
        val rows = (0 until rowsArr.length()).map { i ->
            val v = rowsArr.get(i)
            if (v is org.json.JSONArray) (0 until min(v.length(), 14)).map { v.optString(it) }.filter { it.isNotEmpty() }
            else r(v.toString()).take(14)
        }.filter { it.isNotEmpty() }
        val shift = HashMap<String, String>()
        o.optJSONObject("shift")?.let { s -> s.keys().forEach { k -> shift[k] = s.optString(k) } }
        val accents = HashMap<String, List<String>>()
        o.optJSONObject("variants")?.let { s ->
            s.keys().forEach { k -> s.optJSONArray(k)?.let { a -> accents[k] = (0 until min(a.length(), 12)).map { a.optString(it) } } }
        }
        val name = o.optString("name", id).take(30)
        return KeyboardLanguage(
            id = id,
            label = o.optString("label", id.take(2).uppercase()).take(4),
            spaceLabel = name,
            title = o.optString("title", name).take(30),
            locale = o.optString("locale", id),
            rows = rows,
            shiftMap = shift,
            accents = accents,
            dict = if (o.isNull("dictionary")) null else o.optString("dictionary").takeIf { it.isNotBlank() },
            hasCase = o.optBoolean("hasCase", shift.isEmpty()),
            composer = Composer.NONE,
            autoCorrect = o.optBoolean("autoCorrect", true),
            rtl = o.optBoolean("rtl", false),
            fromPlugin = pluginId
        )
    }

    /** Long-press variants: strictly secondary symbols (never auto-including the key's primary symbol). */
    fun variantsFor(lang: KeyboardLanguage, key: String, digit: String?): List<String>? {
        val acc = lang.accents[key].orEmpty()
        val shifted = lang.shiftMap[key]
        val primary: String
        val others = ArrayList<String>()
        when {
            digit != null -> {
                primary = digit
                if (shifted != null && !lang.hasCase) others += shifted
                others += acc
            }
            acc.isNotEmpty() -> {
                primary = acc.first()
                others += acc.drop(1)
            }
            shifted != null && !lang.hasCase -> {
                primary = shifted
            }
            else -> return null
        }
        val list = others.distinct()
            .filter { it != primary && !it.equals(key, ignoreCase = true) }
            .take(8)
            .toMutableList()
        if (!primary.equals(key, ignoreCase = true)) {
            list.add(min((list.size + 1) / 2, list.size), primary)
        }
        return list.ifEmpty { null }
    }

    internal const val ZERO_WIDTH_NON_JOINER = '\u200C'
    internal const val PERSIAN_HALF_SPACE_LABEL = "نیم‌فاصله"

    /** Utility key in the last row and padding at the edges of short rows. */
    fun buildRows(lang: KeyboardLanguage): List<KeyRow> {
        val widest = max(10, lang.rows.maxOf { it.size })
        val last = lang.rows.lastIndex
        val digits = "1234567890"
        return lang.rows.mapIndexed { ri, row ->
            val keys = ArrayList<KeyModel>()
            val digitRow = ri == 0 && row.size >= 8
            val models = row.mapIndexed { ci, k ->
                val digit = if (digitRow && ci < 10) digits[ci].toString() else null
                KeyModel(
                    label = k,
                    upperLabel = lang.shiftMap[k],
                    langVariants = variantsFor(lang, k, digit)
                )
            }
            if (ri == last) {
                val side = max(1.2f, (widest - row.size) / 2f)
                keys += if (lang.id == "fa") {
                    KeyModel(PERSIAN_HALF_SPACE_LABEL, weight = side, output = ZERO_WIDTH_NON_JOINER.toString(),
                        customVariants = emptyList())
                } else KeyModel("⇧", KeyType.SHIFT, side)
                keys += models
                keys += KeyModel("⌫", KeyType.BACKSPACE, side + 0.1f)
            } else {
                val pad = (widest - row.size) / 2f
                if (pad > 0f) keys += KeyModel("", KeyType.SPACER, pad)
                keys += models
                if (pad > 0f) keys += KeyModel("", KeyType.SPACER, pad)
            }
            KeyRow(keys)
        }
    }
}

// ----------------------------------------------------------------------------- Hangul

object Hangul {
    private const val CHO = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ"
    private const val JUNG = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ"
    private const val JONG = "\u0000ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ"
    private val VOWEL_PAIRS = mapOf("ㅗㅏ" to 'ㅘ', "ㅗㅐ" to 'ㅙ', "ㅗㅣ" to 'ㅚ', "ㅜㅓ" to 'ㅝ', "ㅜㅔ" to 'ㅞ', "ㅜㅣ" to 'ㅟ', "ㅡㅣ" to 'ㅢ')
    private val FINAL_PAIRS = mapOf(
        "ㄱㅅ" to 'ㄳ', "ㄴㅈ" to 'ㄵ', "ㄴㅎ" to 'ㄶ', "ㄹㄱ" to 'ㄺ', "ㄹㅁ" to 'ㄻ', "ㄹㅂ" to 'ㄼ',
        "ㄹㅅ" to 'ㄽ', "ㄹㅌ" to 'ㄾ', "ㄹㅍ" to 'ㄿ', "ㄹㅎ" to 'ㅀ', "ㅂㅅ" to 'ㅄ'
    )
    private val FINAL_SPLIT = FINAL_PAIRS.entries.associate { (k, v) -> v to (k[0] to k[1]) }

    fun isJamo(c: Char) = c in 'ㄱ'..'ㅣ'

    /** A 2-set beolsik letter sequence → syllables: ㅎㅏㄴㄱㅡㄹ → 한글. */
    fun compose(raw: String): String {
        val out = StringBuilder()
        var l = -1
        var v = -1
        var t = 0
        fun flush() {
            when {
                l >= 0 && v >= 0 -> out.append((0xAC00 + (l * 21 + v) * 28 + t).toChar())
                l >= 0 -> out.append(CHO[l])
                v >= 0 -> out.append(JUNG[v])
            }
            l = -1; v = -1; t = 0
        }
        for (c in raw) {
            if (!isJamo(c)) {
                flush(); out.append(c); continue
            }
            val ci = CHO.indexOf(c)
            val vi = JUNG.indexOf(c)
            if (vi < 0) { // consonant
                when {
                    v < 0 -> { flush(); l = ci }
                    l < 0 -> { flush(); l = ci }
                    t == 0 -> {
                        val ti = JONG.indexOf(c)
                        if (ti > 0) t = ti else { flush(); l = ci }
                    }
                    else -> {
                        val pair = FINAL_PAIRS["${JONG[t]}$c"]
                        if (pair != null) t = JONG.indexOf(pair) else { flush(); l = ci }
                    }
                }
            } else { // vowel
                when {
                    v < 0 -> v = vi
                    t == 0 -> {
                        val pair = VOWEL_PAIRS["${JUNG[v]}$c"]
                        if (pair != null) v = JUNG.indexOf(pair) else { flush(); v = vi }
                    }
                    else -> {
                        // the final consonant moves to the start of the new syllable: 한+ㅏ → 하나
                        val fin = JONG[t]
                        val split = FINAL_SPLIT[fin]
                        val moved: Char
                        if (split != null) { t = JONG.indexOf(split.first); moved = split.second } else { t = 0; moved = fin }
                        flush()
                        l = CHO.indexOf(moved)
                        v = vi
                    }
                }
            }
        }
        flush()
        return out.toString()
    }
}

// ----------------------------------------------------------------------------- Telex

/** Simplified Telex: aa→â, aw→ă, ee→ê, oo→ô, ow→ơ, uw/w→ư, dd→đ; s f r x j are tone marks, z removes the tone. */
object Telex {
    private const val BASE = "aăâeêioôơuưy"
    private val TONES = listOf(
        "aăâeêioôơuưy",
        "áắấéếíóốớúứý", // s
        "àằầèềìòồờùừỳ", // f
        "ảẳẩẻểỉỏổởủửỷ", // r
        "ãẵẫẽễĩõỗỡũữỹ", // x
        "ạặậẹệịọộợụựỵ"  // j
    )
    private val TONE_KEYS = "sfrxj"

    private fun splitTone(c: Char): Pair<Char, Int> {
        val lower = c.lowercaseChar()
        for ((ti, row) in TONES.withIndex()) {
            val i = row.indexOf(lower)
            if (i >= 0) return BASE[i] to ti
        }
        return lower to -1
    }

    private fun withTone(base: Char, tone: Int, upper: Boolean): Char {
        val i = BASE.indexOf(base)
        val c = if (i < 0 || tone <= 0) base else TONES[tone][i]
        return if (upper) c.uppercaseChar() else c
    }

    private fun isVowel(c: Char) = splitTone(c).first in BASE

    fun compose(raw: String): String {
        val w = StringBuilder()
        for (ch in raw) {
            val lower = ch.lowercaseChar()
            val up = ch.isUpperCase()
            val last = w.lastOrNull()
            val (lastBase, lastTone) = last?.let { splitTone(it) } ?: (' ' to -1)
            val lastUp = last?.isUpperCase() == true
            val mod: Char? = when {
                lower == 'a' && lastBase == 'a' -> 'â'
                lower == 'w' && lastBase == 'a' -> 'ă'
                lower == 'e' && lastBase == 'e' -> 'ê'
                lower == 'o' && lastBase == 'o' -> 'ô'
                lower == 'w' && lastBase == 'o' -> 'ơ'
                lower == 'w' && lastBase == 'u' -> 'ư'
                else -> null
            }
            if (mod != null && last != null) {
                w.setCharAt(w.length - 1, withTone(mod, lastTone, lastUp))
                continue
            }
            if (lower == 'd' && last?.lowercaseChar() == 'd') {
                w.setCharAt(w.length - 1, if (lastUp) 'Đ' else 'đ')
                continue
            }
            val tone = TONE_KEYS.indexOf(lower) + 1
            if ((tone > 0 || lower == 'z') && w.any { isVowel(it) }) {
                val pos = tonePosition(w)
                if (pos >= 0) {
                    val (b, cur) = splitTone(w[pos])
                    val target = if (lower == 'z') 0 else tone
                    if (cur == target && target != 0) {
                        // the tone is repeated — remove it and type the letter
                        w.setCharAt(pos, withTone(b, 0, w[pos].isUpperCase()))
                        w.append(ch)
                    } else w.setCharAt(pos, withTone(b, target, w[pos].isUpperCase()))
                    continue
                }
            }
            if (lower == 'w' && (last == null || !isVowel(last))) {
                w.append(if (up) 'Ư' else 'ư')
                continue
            }
            w.append(ch)
        }
        return w.toString()
    }

    /** Where to place the tone: on ăâêôơư, otherwise by the vowel-cluster rules (qu/gi are not vowels). */
    private fun tonePosition(w: CharSequence): Int {
        val s = w.toString().lowercase()
        var start = 0
        if (s.startsWith("qu") || (s.startsWith("gi") && s.length > 2 && isVowel(s[2]))) start = 2
        var end = s.length - 1
        while (end >= start && !isVowel(s[end])) end--
        if (end < start) return -1
        var begin = end
        while (begin - 1 >= start && isVowel(s[begin - 1])) begin--
        for (i in begin..end) if (splitTone(s[i]).first in "ăâêôơư") return i
        val cluster = end - begin + 1
        val closed = end < s.length - 1
        return when {
            cluster == 1 -> begin
            closed -> end
            cluster >= 3 -> begin + 1
            else -> begin
        }
    }
}

/**
 * Reactively observes the currently active keyboard language/subtype across both the IME
 * and Settings screens, updating immediately whenever enabled languages or last_language change.
 */
@Composable
internal fun rememberActiveLanguage(settings: KeyboardSettings): KeyboardLanguage {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(WordPredictorEngine.DATA_PREFS, Context.MODE_PRIVATE)
    }
    var prefTick by remember { mutableStateOf(0) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == Languages.LAST_LANGUAGE_KEY) prefTick++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val version = Languages.activeVersion
    return remember(settings.languages, settings.langLayouts, Languages.extra, version, prefTick) {
        Languages.active(context, settings)
    }
}
