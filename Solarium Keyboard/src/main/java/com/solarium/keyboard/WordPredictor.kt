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
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.UserDictionary
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SpellCheckerSession
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import android.view.textservice.TextServicesManager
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
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ============================================================================
// 6. СЛОВАРЬ, ПОДСКАЗКИ И АВТОИСПРАВЛЕНИЕ
// Частотные словари на ~50 000 слов (ru/en встроены, остальные скачиваются),
// поиск опечаток с учётом соседних клавиш и осторожные правила замены:
// слово из словаря или выученное (см. LEARNED) не исправляется.
// ============================================================================

/** Куда попал палец: смещение от центра нажатой клавиши в долях её ширины и высоты (-0.5…0.5). */
data class KeyTouch(val dx: Float, val dy: Float)

data class UndoAutoCorrectState(
    val originalWord: String,
    val committedText: String,
    val fieldId: Int = 0,
    val startOffset: Int = -1,
    val endOffset: Int = -1,
    val sequence: Long = 0L
)

/**
 * Deterministic undo-on-backspace state machine for autocorrect, shortcut/saved-word expansion,
 * and suggestion-chip replacements. Survives spurious/delayed onUpdateSelection callbacks while
 * the cursor remains immediately after the replacement, and suppresses immediate re-autocorrect
 * on the restored raw token until the user types further or moves away.
 */
internal class UndoRevertTracker {
    private var seq: Long = 0L

    @Volatile
    var pending: UndoAutoCorrectState? = null
        private set

    @Volatile
    var suppressedToken: String? = null
        private set

    fun record(
        originalWord: String,
        committedText: String,
        fieldId: Int,
        startOffset: Int,
        endOffset: Int
    ): UndoAutoCorrectState {
        val state = UndoAutoCorrectState(
            originalWord = originalWord,
            committedText = committedText,
            fieldId = fieldId,
            startOffset = startOffset,
            endOffset = endOffset,
            sequence = ++seq
        )
        pending = state
        suppressedToken = null
        return state
    }

    fun isSuppressed(token: String): Boolean =
        token.isNotEmpty() && suppressedToken == token

    fun clearSuppressed() {
        suppressedToken = null
    }

    fun clearPending() {
        pending = null
    }

    fun clearAll() {
        pending = null
        suppressedToken = null
    }

    fun isStillAtReplacement(
        fieldId: Int,
        selStart: Int,
        selEnd: Int,
        textBeforeCursor: String?
    ): Boolean {
        val u = pending ?: return false
        if (u.fieldId != 0 && fieldId != 0 && u.fieldId != fieldId) return false
        if (selStart >= 0 && selEnd >= 0 && selStart != selEnd) return false
        if (u.endOffset >= 0 && selStart >= 0 && selStart == u.endOffset) {
            if (textBeforeCursor == null || textBeforeCursor.endsWith(u.committedText)) return true
        }
        if (textBeforeCursor != null && textBeforeCursor.endsWith(u.committedText)) {
            if (selStart >= 0) {
                pending = u.copy(
                    startOffset = (selStart - u.committedText.length).coerceAtLeast(0),
                    endOffset = selStart
                )
            }
            return true
        }
        return false
    }

    fun consumeForBackspace(
        fieldId: Int,
        selStart: Int,
        selEnd: Int,
        textBeforeCursor: String?
    ): UndoAutoCorrectState? {
        val u = pending ?: return null
        pending = null
        if (u.fieldId != 0 && fieldId != 0 && u.fieldId != fieldId) return null
        if (selStart >= 0 && selEnd >= 0 && selStart != selEnd) return null
        val textMatches = textBeforeCursor == null || textBeforeCursor.endsWith(u.committedText)
        val rangeMatches = u.endOffset < 0 || selStart < 0 || selStart == u.endOffset
        if (!textMatches) return null
        if (!rangeMatches && textBeforeCursor == null) return null
        suppressedToken = u.originalWord
        return u
    }
}

@Immutable
data class SuggestionChipModel(
    val displayText: String,
    val commitWord: String,
    val isPrimary: Boolean = false,
    val isKeepExact: Boolean = false,
    val isUndo: Boolean = false,
    val isCalculation: Boolean = false,
    val isGrammar: Boolean = false,
    val isSaveWord: Boolean = false,
    val originalGrammarText: String = ""
) {
    val isEmpty: Boolean get() = commitWord.isEmpty() && !isUndo && !isGrammar && !isSaveWord

    companion object {
        val EMPTY = SuggestionChipModel("", "")
        val EMPTY_ROW = listOf(EMPTY, EMPTY.copy(isPrimary = true), EMPTY)
    }
}

/**
 * [autoCorrection] — что заменит пробел (своё исправление, сведённое с системной проверкой),
 * [ownCorrection] — только своё: если системный ответ придёт позже, по пробелу их сводят заново.
 */
data class PredictionSnapshot(
    val chips: List<SuggestionChipModel>,
    val autoCorrection: String?,
    val forWord: String,
    val ownCorrection: String? = autoCorrection,
    val usedSystem: Boolean = false,
    /** Слово есть в словаре (или его подтвердила системная проверка). */
    val known: Boolean = false
)

object WordPredictorEngine {
    const val DATA_PREFS = "solarium_keyboard_v8_data"
    private const val KEY_WORDS = "user_words"
    private const val KEY_BIGRAMS = "user_bigrams"
    private const val KEY_TRIGRAMS = "user_trigrams"
    private const val KEY_BLOCKED_WORDS = "blocked_words"
    private const val KEY_WORD_CASE = "user_word_case"

    /** "ru:слово" → сколько раз набрано (см. LEARNED). */
    private val userWords = ConcurrentHashMap<String, Int>()
    private val userBigrams = ConcurrentHashMap<String, Int>()
    private val userTrigrams = ConcurrentHashMap<String, Int>()
    /** Preferred exact casing for learned names and multi-part/hyphenated words ("en:ibrahim" -> "Ibrahim"). */
    private val userWordCase = ConcurrentHashMap<String, String>()
    /** Words removed/hidden from suggestions by long-pressing in the suggestion bar ("en:word"). */
    private val blockedWords = ConcurrentHashMap.newKeySet<String>()
    private val dicts = ConcurrentHashMap<String, LangDict>()
    private val loading = ConcurrentHashMap.newKeySet<String>()
    /** Словарь изменили, пока он грузился: после загрузки прочитать заново, иначе правка «Моего словаря» теряется. */
    private val staleWhileLoading = ConcurrentHashMap.newKeySet<String>()
    /** Перезагрузка только из-за «Моего словаря»: файлы языка те же, их части можно не читать заново. */
    private val reuseExtras = ConcurrentHashMap.newKeySet<String>()
    /** Слова, добавленные плагинами: язык → слова. */
    @Volatile var pluginWords: Map<String, List<String>> = emptyMap()
        set(value) {
            field = value
            dicts.clear()
        }
    @Volatile private var started = false
    @Volatile private var appContext: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + BackgroundErrors)
    private var saveJob: Job? = null
    private val glideCache = ConcurrentHashMap<String, List<Pair<String, Float>>>()

    /** Система просит память, а клавиатура скрыта: сбрасываем то, что пересчитается само. */
    fun trimMemory() {
        glideCache.clear()
    }
    /** Вызывается в главном потоке, когда словарь загрузился — клавиатура обновляет подсказки. */
    @Volatile var onDictionaryLoaded: (() -> Unit)? = null

    private const val RU_SEED =
        "я ты он она оно мы вы они меня тебя его её нас вас их мне тебе ему ей нам вам им мной тобой " +
        "привет здравствуйте спасибо пожалуйста извини прости хорошо отлично супер класс круто ясно понятно ладно окей ок давай " +
        "сегодня завтра вчера сейчас потом скоро уже ещё еще всегда никогда иногда " +
        "приветик спасибки нормалек погнали увидимся созвонимся спишемся"

    private const val EN_SEED =
        "hello hi hey thanks thank please sorry yes yeah okay ok sure maybe today tomorrow tonight"

    /**
     * Частые английские сокращения с апострофом. В частотном словаре (субтитры) их нет: токенизатор оставил
     * только куски («don», «isn», «wasn»), поэтому не подсказывались «don't», «it's», и свайп не мог их выбрать.
     */
    private val EN_CONTRACTIONS = listOf(
        "don't", "it's", "i'm", "i've", "i'll", "i'd", "you're", "you've", "you'll", "you'd",
        "he's", "he'll", "he'd", "she's", "she'll", "she'd", "it'll", "it'd", "we're", "we've", "we'll", "we'd",
        "they're", "they've", "they'll", "they'd", "that's", "that'll", "that'd", "there's", "there'll", "there'd", "here's",
        "what's", "what'll", "who's", "who'll", "who'd", "where's", "when's", "why's", "how's", "let's",
        "can't", "won't", "isn't", "aren't", "wasn't", "weren't", "hasn't", "haven't", "hadn't",
        "doesn't", "didn't", "couldn't", "shouldn't", "wouldn't", "mustn't", "must've", "might've", "needn't", "shan't",
        "could've", "would've", "should've",
        "ain't", "o'clock", "ma'am", "y'all"
    )

    /** Куда ставим сокращения по частоте: среди самых ходовых слов, но не в начало (там артикли и предлоги). */
    private const val CONTRACTION_RANK = 180

    /** Вставляет сокращения на место частых слов, а не в конец словаря — иначе они считались бы редкими. */
    internal fun addEnglishContractions(all: LinkedHashSet<String>): LinkedHashSet<String> {
        val missing = EN_CONTRACTIONS.filter { it !in all }
        if (missing.isEmpty()) return all
        val out = LinkedHashSet<String>(all.size + missing.size)
        var i = 0
        for (w in all) {
            if (i == CONTRACTION_RANK) out += missing
            out += w
            i++
        }
        if (i <= CONTRACTION_RANK) out += missing
        return out
    }

    /** С чего обычно начинают сообщение — пока ничего не набрано. */
    private val SENTENCE_STARTERS = mapOf(
        "ru" to listOf("я", "привет", "да"),
        "uk" to listOf("я", "привіт", "так"),
        "en" to listOf("i", "hi", "the"),
        "de" to listOf("ich", "hallo", "ja"),
        "es" to listOf("hola", "yo", "sí"),
        "fr" to listOf("je", "salut", "oui")
    )

    private val ruBigrams: Map<String, List<String>> = mapOf(
        "привет" to listOf("как", "что", "дела"),
        "здравствуйте" to listOf("как", "подскажите", "я"),
        "как" to listOf("дела", "ты", "жизнь"),
        "дела" to listOf("хорошо", "отлично", "у"),
        "что" to listOf("делаешь", "нового", "случилось"),
        "доброе" to listOf("утро", "время", "здоровье"),
        "добрый" to listOf("день", "вечер", "человек"),
        "спокойной" to listOf("ночи", "дороги", "смены"),
        "спасибо" to listOf("большое", "тебе", "за"),
        "большое" to listOf("спасибо", "тебе", "дело"),
        "пожалуйста" to listOf("не", "помоги", "скажи"),
        "я" to listOf("не", "сейчас", "люблю"),
        "ты" to listOf("где", "как", "сегодня"),
        "мы" to listOf("сегодня", "уже", "будем"),
        "не" to listOf("знаю", "могу", "хочу"),
        "очень" to listOf("хорошо", "круто", "вкусно"),
        "давай" to listOf("завтра", "сегодня", "потом"),
        "хорошего" to listOf("дня", "вечера", "настроения"),
        "у" to listOf("меня", "тебя", "нас"),
        "меня" to listOf("все", "нет", "есть"),
        "тебя" to listOf("люблю", "как", "жду"),
        "мне" to listOf("кажется", "нужно", "нравится"),
        "это" to listOf("очень", "просто", "правда"),
        "все" to listOf("хорошо", "отлично", "будет"),
        "всё" to listOf("хорошо", "отлично", "понятно"),
        // частые продолжения в переписке: подсказки следующего слова осмысленны сразу, ещё до обучения
        "где" to listOf("ты", "вы", "мы"),
        "когда" to listOf("будешь", "ты", "придёшь"),
        "почему" to listOf("ты", "не", "так"),
        "сколько" to listOf("стоит", "времени", "можно"),
        "можно" to listOf("я", "мне", "ли"),
        "нужно" to listOf("будет", "было", "что"),
        "надо" to listOf("будет", "было", "подумать"),
        "хочу" to listOf("спать", "есть", "тебя"),
        "буду" to listOf("дома", "через", "ждать"),
        "будешь" to listOf("дома", "завтра", "сегодня"),
        "иду" to listOf("домой", "спать", "гулять"),
        "пойдём" to listOf("гулять", "домой", "завтра"),
        "скоро" to listOf("буду", "приду", "увидимся"),
        "уже" to listOf("иду", "дома", "еду"),
        "еду" to listOf("домой", "на", "в"),
        "сейчас" to listOf("приду", "буду", "занят"),
        "потом" to listOf("напишу", "позвоню", "расскажу"),
        "напиши" to listOf("мне", "когда", "как"),
        "позвони" to listOf("мне", "когда", "как"),
        "перезвоню" to listOf("позже", "через", "тебе"),
        "увидимся" to listOf("завтра", "скоро", "вечером"),
        "доброй" to listOf("ночи", "ночки"),
        "приятного" to listOf("аппетита", "вечера", "дня"),
        "с" to listOf("днём", "праздником", "тобой"),
        "в" to listOf("общем", "смысле", "итоге"),
        "на" to listOf("работе", "связи", "улице"),
        "по" to listOf("дороге", "поводу", "работе"),
        "до" to listOf("завтра", "встречи", "свидания"),
        "без" to listOf("проблем", "понятия", "разницы"),
        "так" to listOf("и", "что", "же"),
        "ну" to listOf("да", "ладно", "вот"),
        "да" to listOf("конечно", "нет", "давай"),
        "нет" to listOf("не", "проблем", "спасибо"),
        "ладно" to listOf("давай", "хорошо", "пока"),
        "хорошо" to listOf("давай", "спасибо", "что"),
        "понятно" to listOf("спасибо", "а", "хорошо"),
        "конечно" to listOf("да", "можно", "давай"),
        "извини" to listOf("пожалуйста", "что", "не"),
        "прости" to listOf("пожалуйста", "меня", "что"),
        "люблю" to listOf("тебя", "вас", "очень"),
        "скучаю" to listOf("по", "очень", "тебе"),
        "жду" to listOf("тебя", "ответа", "встречи"),
        "думаю" to listOf("что", "о", "да"),
        "знаю" to listOf("что", "как", "это"),
        "могу" to listOf("я", "ли", "сегодня"),
        "был" to listOf("на", "в", "дома"),
        "была" to listOf("на", "в", "дома"),
        "этот" to listOf("раз", "день", "момент"),
        "эта" to listOf("неделя", "тема", "песня"),
        "сегодня" to listOf("вечером", "не", "буду"),
        "завтра" to listOf("утром", "вечером", "буду"),
        "вчера" to listOf("вечером", "был", "была"),
        "вы" to listOf("где", "когда", "можете"),
        "они" to listOf("уже", "не", "сказали"),
        "он" to listOf("сказал", "не", "уже"),
        "она" to listOf("сказала", "не", "уже"),
        "тебе" to listOf("нравится", "понравится", "удобно"),
        "вам" to listOf("удобно", "нужно", "спасибо"),
        "мой" to listOf("друг", "номер", "адрес"),
        "моя" to listOf("мама", "подруга", "работа"),
        "через" to listOf("час", "минут", "пять"),
        "минут" to listOf("через", "пять", "десять")
    )

    private val enBigrams: Map<String, List<String>> = mapOf(
        "hello" to listOf("how", "there", "everyone"),
        "hi" to listOf("how", "there", "guys"),
        "hey" to listOf("how", "there", "what"),
        "how" to listOf("are", "much", "was", "is", "did", "about"),
        "are" to listOf("you", "we", "they"),
        "you" to listOf("are", "doing", "get", "know", "later", "so", "soon", "can", "want", "have"),
        "thank" to listOf("you", "goodness", "so"),
        "thanks" to listOf("for", "so", "a"),
        "i" to listOf("am", "will", "have", "don't", "think", "love", "need", "hope", "miss", "forgot"),
        "i'm" to listOf("on", "not", "so", "sorry", "going", "at"),
        "it's" to listOf("going", "not", "a", "okay", "fine", "been"),
        "don't" to listOf("know", "worry", "have", "think", "want"),
        "can't" to listOf("wait", "believe", "make", "find"),
        "won't" to listOf("be", "have", "work"),
        "let's" to listOf("go", "order", "meet", "do", "see"),
        "what" to listOf("are", "time", "do", "is", "about", "to"),
        "good" to listOf("morning", "night", "idea", "time", "luck"),
        "see" to listOf("you", "that", "what", "if"),
        "on" to listOf("my", "the", "your", "time"),
        "my" to listOf("way", "phone", "battery", "friend", "mom"),
        "way" to listOf("home", "to", "back"),
        "let" to listOf("me", "us", "you"),
        "me" to listOf("know", "when", "with", "the", "at"),
        "know" to listOf("when", "what", "if", "how"),
        "when" to listOf("you", "we", "i", "is"),
        "get" to listOf("there", "home", "back", "it"),
        "call" to listOf("you", "me", "back"),
        "back" to listOf("in", "next", "home", "to"),
        "in" to listOf("a", "the", "ten", "five"),
        "a" to listOf("good", "great", "little", "minute", "lot", "few"),
        "can" to listOf("you", "i", "we"),
        "do" to listOf("you", "it", "that", "this"),
        "did" to listOf("you", "not", "that"),
        "will" to listOf("be", "call", "pay", "see", "let"),
        "have" to listOf("to", "a", "any", "you"),
        "to" to listOf("go", "work", "do", "you", "eat", "be", "talk", "die"),
        "go" to listOf("to", "out", "home", "back"),
        "want" to listOf("to", "go", "some"),
        "going" to listOf("to", "out", "home"),
        "need" to listOf("to", "a", "some", "help"),
        "sorry" to listOf("for", "about", "i", "to"),
        "for" to listOf("the", "your", "me", "dinner", "a"),
        "your" to listOf("help", "weekend", "mom", "time"),
        "so" to listOf("much", "tired", "good", "sorry"),
        "too" to listOf("much", "late", "bad"),
        "at" to listOf("home", "the", "work"),
        "right" to listOf("now", "here", "back"),
        "next" to listOf("week", "time", "day"),
        "last" to listOf("night", "week", "time"),
        "this" to listOf("weekend", "afternoon", "morning", "week"),
        "really" to listOf("good", "nice", "great", "sorry"),
        "was" to listOf("really", "your", "a", "great"),
        "is" to listOf("going", "really", "raining", "about", "it"),
        "it" to listOf("is", "was", "cost", "will"),
        "we" to listOf("should", "had", "are", "can", "will"),
        "should" to listOf("hang", "be", "go", "do"),
        "hang" to listOf("out"),
        "pick" to listOf("up"),
        "talk" to listOf("to"),
        "take" to listOf("care", "a", "it"),
        "care" to listOf("of"),
        "feel" to listOf("better", "like", "good"),
        "better" to listOf("soon", "now", "than"),
        "happy" to listOf("birthday", "to", "new"),
        "birthday" to listOf("to"),
        "love" to listOf("you", "it", "this"),
        "miss" to listOf("you"),
        "sleep" to listOf("well"),
        "wait" to listOf("for"),
        "text" to listOf("me", "you"),
        "please" to listOf("send", "let", "call", "help"),
        "send" to listOf("me", "you", "it"),
        "about" to listOf("it", "to", "something", "that"),
        "worry" to listOf("about"),
        "sounds" to listOf("like", "good", "great"),
        "like" to listOf("a", "to", "it", "that"),
        "tell" to listOf("your", "me", "him"),
        "running" to listOf("a", "late"),
        "little" to listOf("late", "bit"),
        "late" to listOf("reply", "for", "tonight"),
        "no" to listOf("problem", "worries", "way")
    )

    private val enTrigrams: Map<String, List<String>> = mapOf(
        "how|are" to listOf("you"),
        "are|you" to listOf("doing", "free", "up", "sure", "okay"),
        "you|doing" to listOf("today", "now", "tonight"),
        "i|am" to listOf("on", "so", "running", "not", "going", "sorry"),
        "am|on" to listOf("my"),
        "on|my" to listOf("way"),
        "my|way" to listOf("home", "to", "back"),
        "what|are" to listOf("you"),
        "you|up" to listOf("to"),
        "let|me" to listOf("know", "see", "check"),
        "me|know" to listOf("when", "if", "what"),
        "know|when" to listOf("you"),
        "when|you" to listOf("get", "can", "are", "have"),
        "you|get" to listOf("there", "home", "back"),
        "see|you" to listOf("later", "next", "soon", "tomorrow", "there"),
        "you|later" to listOf("tonight", "today"),
        "i|will" to listOf("call", "be", "pay", "see", "let", "send"),
        "will|call" to listOf("you"),
        "call|you" to listOf("back", "later", "soon"),
        "you|back" to listOf("in", "next", "soon", "later"),
        "back|in" to listOf("a"),
        "in|a" to listOf("minute", "few", "bit", "second"),
        "can|you" to listOf("help", "pick", "send", "call", "let"),
        "you|help" to listOf("me"),
        "help|me" to listOf("with"),
        "me|with" to listOf("this", "that", "it"),
        "thank|you" to listOf("so", "very", "for"),
        "you|so" to listOf("much"),
        "so|much" to listOf("for"),
        "much|for" to listOf("your", "the"),
        "for|your" to listOf("help", "time", "reply"),
        "i|don't" to listOf("know", "have", "think", "want", "mind"),
        "don't|know" to listOf("what", "if", "how", "why"),
        "know|what" to listOf("to"),
        "what|to" to listOf("do", "say", "eat"),
        "do|you" to listOf("want", "have", "know", "think"),
        "you|want" to listOf("to"),
        "want|to" to listOf("go", "eat", "see", "talk", "do"),
        "to|go" to listOf("out", "to", "home"),
        "go|out" to listOf("for", "tonight", "with"),
        "out|for" to listOf("dinner", "lunch", "a"),
        "what|time" to listOf("are", "is", "do"),
        "time|are" to listOf("we"),
        "are|we" to listOf("meeting", "going"),
        "i|have" to listOf("to", "a", "no"),
        "have|to" to listOf("go", "be", "work", "do"),
        "go|to" to listOf("work", "sleep", "bed", "the"),
        "to|work" to listOf("now", "today", "tomorrow"),
        "am|running" to listOf("a", "late"),
        "running|a" to listOf("little", "bit"),
        "a|little" to listOf("late", "bit"),
        "sorry|for" to listOf("the", "being"),
        "for|the" to listOf("late", "delay", "help"),
        "the|late" to listOf("reply", "response"),
        "have|a" to listOf("good", "great", "nice", "safe"),
        "a|good" to listOf("night", "day", "time", "idea"),
        "good|night" to listOf("and", "sleep"),
        "and|sleep" to listOf("well"),
        "good|morning" to listOf("how", "everyone"),
        "morning|how" to listOf("did", "are"),
        "how|did" to listOf("you"),
        "did|you" to listOf("sleep", "see", "get", "go"),
        "happy|birthday" to listOf("to"),
        "birthday|to" to listOf("you"),
        "i|love" to listOf("you", "it", "this"),
        "love|you" to listOf("so", "too"),
        "i|miss" to listOf("you"),
        "miss|you" to listOf("a", "so", "too"),
        "you|a" to listOf("lot"),
        "we|should" to listOf("hang", "go", "meet"),
        "should|hang" to listOf("out"),
        "hang|out" to listOf("this", "soon", "tomorrow"),
        "out|this" to listOf("weekend", "week"),
        "you|see" to listOf("that", "it", "the"),
        "movie|last" to listOf("night"),
        "it|was" to listOf("really", "so", "great", "good", "a"),
        "was|really" to listOf("good", "nice", "great", "fun"),
        "i|think" to listOf("you", "so", "it", "we"),
        "think|you" to listOf("are", "should", "can"),
        "you|are" to listOf("right", "welcome", "doing", "the"),
        "that|sounds" to listOf("like", "great", "good"),
        "sounds|like" to listOf("a"),
        "like|a" to listOf("great", "good", "plan"),
        "a|great" to listOf("idea", "time", "day", "weekend"),
        "don't|worry" to listOf("about"),
        "worry|about" to listOf("it", "that"),
        "it|is" to listOf("going", "raining", "not", "a", "fine"),
        "is|going" to listOf("to"),
        "going|to" to listOf("be", "go", "get"),
        "to|be" to listOf("fine", "okay", "there", "late"),
        "please|send" to listOf("me"),
        "send|me" to listOf("the", "a", "your"),
        "forgot|my" to listOf("phone", "keys", "wallet"),
        "phone|at" to listOf("home"),
        "battery|is" to listOf("about", "low", "dying"),
        "is|about" to listOf("to"),
        "about|to" to listOf("die", "leave", "go"),
        "text|me" to listOf("when"),
        "me|when" to listOf("you"),
        "free|this" to listOf("afternoon", "weekend", "evening"),
        "i|need" to listOf("to"),
        "need|to" to listOf("talk", "go", "get", "know"),
        "to|talk" to listOf("to"),
        "talk|to" to listOf("you"),
        "to|you" to listOf("about", "soon", "later"),
        "you|about" to listOf("something", "it", "that"),
        "what|do" to listOf("you"),
        "am|so" to listOf("tired", "sorry", "happy", "glad"),
        "so|tired" to listOf("today", "now"),
        "weather|is" to listOf("really", "so", "nice"),
        "is|really" to listOf("nice", "good", "hot", "cold"),
        "nice|today" to listOf("isn't"),
        "raining|outside" to listOf("right"),
        "outside|right" to listOf("now"),
        "will|be" to listOf("there", "back", "home", "late"),
        "be|there" to listOf("in", "soon"),
        "there|in" to listOf("ten", "five", "a"),
        "in|ten" to listOf("minutes"),
        "wait|for" to listOf("me"),
        "for|me" to listOf("at", "to"),
        "me|at" to listOf("the"),
        "at|the" to listOf("entrance", "moment", "office"),
        "how|much" to listOf("does", "is"),
        "much|does" to listOf("it"),
        "does|it" to listOf("cost", "take", "work"),
        "don't|have" to listOf("any", "to", "a", "time"),
        "have|any" to listOf("money", "time", "idea"),
        "will|pay" to listOf("you"),
        "pay|you" to listOf("back"),
        "back|next" to listOf("week"),
        "you|pick" to listOf("up"),
        "pick|up" to listOf("the"),
        "kids|from" to listOf("school"),
        "tell|your" to listOf("mom"),
        "i|said" to listOf("hello", "hi"),
        "how|was" to listOf("your"),
        "was|your" to listOf("weekend", "day"),
        "we|had" to listOf("a"),
        "had|a" to listOf("great", "good", "nice"),
        "i|hope" to listOf("you", "so", "it"),
        "hope|you" to listOf("feel", "have", "are"),
        "you|feel" to listOf("better"),
        "feel|better" to listOf("soon"),
        "take|care" to listOf("of"),
        "care|of" to listOf("yourself"),
        "you|next" to listOf("week", "time")
    )

    private val ruTrigrams: Map<String, List<String>> = mapOf(
        "как|у" to listOf("тебя", "вас", "него"),
        "у|тебя" to listOf("дела", "всё", "все", "есть"),
        "у|меня" to listOf("всё", "все", "нет", "есть"),
        "я|не" to listOf("знаю", "могу", "хочу", "буду", "понял"),
        "не|знаю" to listOf("что", "как", "где", "когда", "почему"),
        "не|могу" to listOf("сейчас", "понять", "сказать", "найти"),
        "всё|будет" to listOf("хорошо", "отлично", "нормально"),
        "все|будет" to listOf("хорошо", "отлично", "нормально"),
        "спасибо|большое" to listOf("за", "тебе", "вам"),
        "что|ты" to listOf("делаешь", "думаешь", "хочешь"),
        "как|ты" to listOf("там", "себя", "думаешь"),
        "где|ты" to listOf("сейчас", "был", "была"),
        "когда|ты" to listOf("будешь", "придёшь", "освободишься"),
        "я|уже" to listOf("иду", "еду", "дома", "на", "в"),
        "я|сейчас" to listOf("на", "в", "не", "занят", "иду"),
        "скоро|буду" to listOf("дома", "на", "у"),
        "напиши|мне" to listOf("когда", "как", "потом"),
        "позвони|мне" to listOf("когда", "как", "пожалуйста"),
        "давай|завтра" to listOf("встретимся", "посмотрим", "созвонимся"),
        "с|днём" to listOf("рождения"),
        "с|днем" to listOf("рождения"),
        "мне|кажется" to listOf("что", "это", "он"),
        "я|думаю" to listOf("что", "да", "нет"),
        "ничего|не" to listOf("понимаю", "знаю", "получается", "страшного"),
        "на|самом" to listOf("деле"),
        "самом|деле" to listOf("это", "я", "не"),
        "в|любом" to listOf("случае"),
        "тем|более" to listOf("что", "я", "не"),
        "потому|что" to listOf("я", "не", "он", "это"),
        "так|что" to listOf("я", "не", "давай", "всё"),
        "если|что" to listOf("пиши", "звони", "напиши", "я"),
        "если|честно" to listOf("я", "то", "не"),
        "может|быть" to listOf("завтра", "потом", "я"),
        "всё|равно" to listOf("не", "я", "буду"),
        "все|равно" to listOf("не", "я", "буду"),
        "как|раз" to listOf("сейчас", "в", "на"),
        "только|что" to listOf("пришёл", "пришла", "увидел", "закончил"),
        "в|общем" to listOf("я", "всё", "не", "да"),
        "по|поводу" to listOf("работы", "встречи", "этого"),
        "доброе|утро" to listOf("как", "всем"),
        "спокойной|ночи" to listOf("сладких", "до")
    )

    private val ruTypos = mapOf(
        "привкт" to "привет", "првиет" to "привет", "привте" to "привет", "пирвет" to "привет",
        "превет" to "привет", "кка" to "как", "аак" to "как", "длеа" to "дела",
        "спсибо" to "спасибо", "спаисбо" to "спасибо", "сапсибо" to "спасибо", "спасбо" to "спасибо",
        "пожалуста" to "пожалуйста", "пожалуйтса" to "пожалуйста", "пожлуйста" to "пожалуйста",
        "хоршо" to "хорошо", "хрошо" to "хорошо", "хорощо" to "хорошо",
        "сегодян" to "сегодня", "сегдня" to "сегодня", "сегодя" to "сегодня",
        "сйечас" to "сейчас", "сейчса" to "сейчас", "сечас" to "сейчас",
        "потмо" to "потом", "чот" to "что", "чьо" to "что", "жто" to "это", "наврено" to "наверное",
        "кнечно" to "конечно", "коненчо" to "конечно", "конешно" to "конечно",
        "любюл" to "люблю", "тбея" to "тебя", "извени" to "извини", "извените" to "извините",
        "знаеш" to "знаешь", "можеш" to "можешь", "хочеш" to "хочешь", "будеш" to "будешь",
        "делаеш" to "делаешь", "пишеш" to "пишешь", "видиш" to "видишь", "думаеш" to "думаешь",
        "понимаеш" to "понимаешь", "слышиш" to "слышишь", "вобще" to "вообще", "вообше" to "вообще",
        "сдесь" to "здесь", "зделать" to "сделать", "зделал" to "сделал", "зделаю" to "сделаю",
        "черезчур" to "чересчур", "симпотичный" to "симпатичный", "девченка" to "девчонка",
        "ничево" to "ничего", "нормално" to "нормально",
        "впринципе" to "в принципе", "впринцепе" to "в принципе", "незнаю" to "не знаю",
        "потомучто" to "потому что", "вообщем" to "в общем", "вобщем" to "в общем",
        "помоему" to "по-моему", "ктото" to "кто-то", "чтото" to "что-то", "гдето" to "где-то",
        "когдато" to "когда-то", "както" to "как-то", "какойто" to "какой-то",
        "чтонибудь" to "что-нибудь", "ктонибудь" to "кто-нибудь", "какнибудь" to "как-нибудь",
        "всетаки" to "всё-таки", "всётаки" to "всё-таки", "изза" to "из-за", "изпод" to "из-под",
        "досихпор" to "до сих пор"
    )

    private val enTypos = mapOf(
        "teh" to "the", "hte" to "the", "adn" to "and", "nad" to "and", "taht" to "that",
        "tihs" to "this", "waht" to "what", "hwat" to "what", "hwo" to "how", "yuo" to "you",
        "uoy" to "you", "thnak" to "thank", "thnaks" to "thanks", "plaese" to "please",
        "plesae" to "please", "becuase" to "because", "awsome" to "awesome",
        "tomorow" to "tomorrow", "freind" to "friend", "recieve" to "receive",
        "dont" to "don't", "doesnt" to "doesn't", "didnt" to "didn't", "isnt" to "isn't",
        "arent" to "aren't", "wasnt" to "wasn't", "werent" to "weren't",
        "cant" to "can't", "wont" to "won't", "couldnt" to "couldn't", "shouldnt" to "shouldn't",
        "wouldnt" to "wouldn't", "hasnt" to "hasn't", "havent" to "haven't", "hadnt" to "hadn't",
        "im" to "I'm", "ive" to "I've", "youre" to "you're", "youve" to "you've",
        "theyre" to "they're", "thats" to "that's", "whats" to "what's", "heres" to "here's",
        "theres" to "there's", "lets" to "let's",
        "hes" to "he's", "hed" to "he'd", "shes" to "she's", "itll" to "it'll",
        "youll" to "you'll", "youd" to "you'd", "theyve" to "they've", "theyll" to "they'll",
        "theyd" to "they'd", "whos" to "who's", "wheres" to "where's", "whens" to "when's",
        "whys" to "why's", "hows" to "how's", "mustnt" to "mustn't", "neednt" to "needn't",
        "shant" to "shan't", "aint" to "ain't", "oclock" to "o'clock", "yall" to "y'all",
        "itd" to "it'd", "thatll" to "that'll", "thatd" to "that'd",
        "therell" to "there'll", "thered" to "there'd",
        "whatll" to "what'll", "wholl" to "who'll", "whod" to "who'd",
        "couldve" to "could've", "wouldve" to "would've", "shouldve" to "should've",
        "mightve" to "might've", "mustve" to "must've", "maam" to "ma'am",
        "childrens" to "children's", "womens" to "women's", "mens" to "men's",
        "everyones" to "everyone's", "someones" to "someone's", "anyones" to "anyone's",
        "nobodys" to "nobody's", "everybodys" to "everybody's", "somebodys" to "somebody's",
        "anybodys" to "anybody's", "todays" to "today's", "tomorrows" to "tomorrow's",
        "yesterdays" to "yesterday's",
        "definately" to "definitely", "definitly" to "definitely",
        "seperate" to "separate", "occured" to "occurred", "occurence" to "occurrence",
        "untill" to "until", "wierd" to "weird", "beleive" to "believe",
        "goverment" to "government", "accomodate" to "accommodate", "acommodate" to "accommodate",
        "embarass" to "embarrass", "necesary" to "necessary", "neccessary" to "necessary",
        "recomend" to "recommend", "reccomend" to "recommend", "calender" to "calendar",
        "collegue" to "colleague", "concious" to "conscious", "existance" to "existence",
        "foriegn" to "foreign", "gaurantee" to "guarantee", "guarentee" to "guarantee",
        "independant" to "independent", "maintainance" to "maintenance", "mischevious" to "mischievous",
        "noticable" to "noticeable", "ocasionally" to "occasionally", "parrallel" to "parallel",
        "posession" to "possession", "priveleged" to "privileged", "pronounciation" to "pronunciation",
        "rythm" to "rhythm", "suprise" to "surprise", "vaccuum" to "vacuum",
        "alright" to "all right", "wich" to "which", "becuz" to "because", "probly" to "probably",
        "alot" to "a lot", "thankyou" to "thank you", "goodnight" to "good night",
        "goodmorning" to "good morning", "ofcourse" to "of course", "rightnow" to "right now",
        "atleast" to "at least", "aswell" to "as well", "incase" to "in case", "infront" to "in front"
    )

    /**
     * Сокращения, у которых строчная форма — обычное слово («ill», «id»): исправляем только набранное
     * с заглавной буквы — там это точно сокращение, а «ill» и «id» не трогаем.
     */
    private val enCasedTypos = mapOf(
        "ill" to "I'll", "id" to "I'd"
    )

    private fun isCyrillic(c: Char): Boolean = c in 'а'..'я' || c == 'ё'

    /** Вариант системной проверки на алфавите этого языка: английские варианты к русскому слову не нужны. */
    private fun sameScript(lang: KeyboardLanguage, w: String): Boolean {
        val c = w.firstOrNull { it.isLetter() }?.lowercaseChar() ?: return false
        return lang.keyPositions.containsKey(c) || lang.keyPositions.containsKey(baseLetter(c))
    }

    fun ensureInitialized(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        appContext = app
        scope.launch {
            runCatching {
                val data = app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
                var wordsRaw = data.getString(KEY_WORDS, null)
                var bigramsRaw = data.getString(KEY_BIGRAMS, null)
                if (wordsRaw == null) {
                    // перенос словаря из v7, где он лежал в файле настроек
                    val legacy = KeyboardPrefs.prefs(app)
                    wordsRaw = legacy.getString("user_learned_words_v7", null)
                    bigramsRaw = legacy.getString("user_learned_bigrams_v7", null)
                    if (wordsRaw != null) legacy.edit().remove("user_learned_words_v7").remove("user_learned_bigrams_v7").apply()
                }
                parseInto(wordsRaw, userWords)
                parseInto(bigramsRaw, userBigrams)
                parseInto(data.getString(KEY_TRIGRAMS, null), userTrigrams)
                readStringListRaw(data, KEY_BLOCKED_WORDS).forEach { blockedWords.add(it) }
                readStringMapRaw(data, KEY_WORD_CASE).forEach { (k, v) -> userWordCase[k] = v }
                myShortcuts = readMyShortcuts(app)
                // привычки меняются: раз в 30 дней счётчики вдвое меньше, старое уступает недавнему
                val day = System.currentTimeMillis() / 86_400_000L
                val last = data.getLong(KEY_DECAY_DAY, 0L)
                val periods = if (last == 0L) 0 else ((day - last) / DECAY_DAYS).toInt()
                if (last == 0L || periods > 0) data.edit().putLong(KEY_DECAY_DAY, if (last == 0L) day else last + periods * DECAY_DAYS).apply()
                if (periods > 0) {
                    decayInto(userWords, periods, keepLearned = true)
                    decayInto(userBigrams, periods, keepLearned = false)
                    decayInto(userTrigrams, periods, keepLearned = false)
                    scheduleSave(0L)
                }
            }
            // словари только включённых языков: лишний словарь — это память и полсекунды работы процессора при каждом запуске
            val enabled = runCatching { Languages.enabled(KeyboardPrefs.current(app)) }.getOrDefault(listOf(KeyboardLanguage.RU, KeyboardLanguage.EN))
            enabled.forEach { prepare(app, it) }
        }
    }

    /** Личный словарь Android ("ru:слово", "*:слово" — для всех языков): такие слова никогда не исправляются. */
    @Volatile private var personal: Set<String> = emptySet()
    /** Сокращения из личного словаря: "омв" → "on my way". */
    @Volatile var personalShortcuts: Map<String, String> = emptyMap()
        private set

    /** Пользовательские сокращения из настроек клавиатуры: «омв» → «on my way». Общие для всех языков. */
    @Volatile var myShortcuts: Map<String, String> = emptyMap()
        set(value) {
            field = value
            val lower = HashMap<String, String>(value.size)
            for ((k, v) in value) if (k == k.lowercase()) lower[k] = v
            for ((k, v) in value) lower.putIfAbsent(k.lowercase(), v)
            myShortcutsLower = lower
        }
    @Volatile private var myShortcutsLower: Map<String, String> = emptyMap()

    /**
     * Resolves a user/default shortcut with exact-case priority (e.g. Dont -> Don't vs dont -> don't,
     * Its -> It's vs its -> it's), falling back to case-insensitive lookup (e.g. abu -> Abubakar,
     * DONT -> DON'T) and skipping identity mappings where target equals typed token.
     */
    fun resolveShortcut(token: String): String? {
        if (token.isEmpty()) return null
        val exact = myShortcuts[token]
        if (exact != null) return exact.takeIf { it != token }
        val lower = token.lowercase()
        val fallback = myShortcutsLower[lower] ?: return null
        if (fallback == token) return null
        val isAllCaps = token.length > 1 && token.all { !it.isLetter() || it.isUpperCase() } && token.any { it.isLetter() }
        val looksLikeLiteral = '@' in fallback || fallback.contains("://")
        return when {
            isAllCaps && !looksLikeLiteral -> fallback.uppercase()
            token.first().isUpperCase() && fallback.firstOrNull()?.isLowerCase() == true && !looksLikeLiteral ->
                fallback.replaceFirstChar { it.uppercase() }
            else -> fallback
        }
    }
    @Volatile private var personalLoadedAt = 0L

    /**
     * Читает личный словарь Android (Настройки → Язык → Личный словарь). Доступен только активной клавиатуре,
     * поэтому вызывается из сервиса, не чаще раза в минуту.
     */
    fun loadPersonalDictionary(context: Context) {
        val now = SystemClock.uptimeMillis()
        if (personalLoadedAt != 0L && now - personalLoadedAt < 60_000L) return
        personalLoadedAt = now
        val app = context.applicationContext
        scope.launch {
            runCatching {
                val words = HashSet<String>()
                app.contentResolver.query(
                    UserDictionary.Words.CONTENT_URI,
                    arrayOf(UserDictionary.Words.WORD, UserDictionary.Words.LOCALE),
                    null, null, null
                )?.use { c ->
                    while (c.moveToNext() && words.size < 20_000) {
                        val w = c.getString(0)?.trim().orEmpty()
                        if (w.isEmpty() || w.any { it.isWhitespace() }) continue
                        val lang = c.getString(1)?.substringBefore('_')?.substringBefore('-')?.lowercase().orEmpty().ifEmpty { "*" }
                        words += "$lang:${w.lowercase()}"
                    }
                }
                personal = words
                // System UserDictionary shortcuts are invisible in Solarium's settings and can leak
                // stale Gboard/OS expansions (e.g. "In" -> "In Sha Allah"); keep expansions strictly
                // sourced from Solarium's visible myShortcuts and active plugins.
                personalShortcuts = emptyMap()
            }
        }
    }

    private fun isPersonal(lang: KeyboardLanguage, lower: String): Boolean {
        // своё слово не исправляется, даже если похоже на частую ошибку («щас») или файл был большим и слова не «выучены»
        if (dicts[lang.dict ?: lang.id]?.mine?.containsKey(lower) == true) return true
        val p = personal
        return p.isNotEmpty() &&("*:$lower" in p || "${lang.id}:$lower" in p || "${lang.locale.substringBefore('-')}:$lower" in p)
    }

    /** Место «Моего словаря» в списке слов: после стольких самых частых слов языка. */
    private const val MY_WORDS_RANK = 1500

    private const val KEY_DECAY_DAY = "decay_day"
    private const val DECAY_DAYS = 30L

    /**
     * Затухание счётчика за periods периодов. Выученное слово им не забывается: иначе через несколько месяцев
     * его снова начало бы исправлять, поэтому число не опускается ниже порога, которого уже достигло.
     */
    internal fun decayedCount(n: Int, periods: Int, keepLearned: Boolean): Int {
        val v = n shr periods.coerceAtMost(30)
        if (!keepLearned) return v
        return when {
            n >= LEARNED_TYPO -> max(v, LEARNED_TYPO)
            n >= LEARNED -> max(v, LEARNED)
            else -> v
        }
    }

    private fun decayInto(map: ConcurrentHashMap<String, Int>, periods: Int, keepLearned: Boolean) {
        for ((k, n) in map) {
            val v = decayedCount(n, periods, keepLearned)
            if (v <= 0) map.remove(k) else map[k] = v
        }
    }

    /** Старые ключи без языка ("слово") получают язык по алфавиту. */
    private fun parseInto(raw: String?, target: ConcurrentHashMap<String, Int>) {
        if (raw.isNullOrBlank()) return
        runCatching {
            val json = JSONObject(raw)
            val keys = json.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val key = if (':' in k) k else (if (k.firstOrNull()?.let(::isCyrillic) == true) "ru:" else "en:") + k
                target[key] = json.optInt(k, 1)
            }
        }
    }

    /** Загружает словарь языка в фоне (если ещё нет). */
    fun prepare(context: Context, lang: KeyboardLanguage, force: Boolean = false) {
        val app = context.applicationContext
        appContext = appContext ?: app
        val code = lang.dict ?: lang.id
        if (!force && dicts.containsKey(code)) return
        if (!loading.add(code)) {
            if (force) staleWhileLoading.add(code)
            return
        }
        staleWhileLoading.remove(code)
        val reuse = reuseExtras.remove(code)
        scope.launch {
            var restart = false
            try {
                var words = LinkedHashSet<String>()
                Dictionaries.read(app, code)?.let { list -> list.forEach { if (it.isNotBlank()) words += it.trim() } }
                when (code) {
                    "ru" -> RU_SEED.split(' ').forEach { if (it.isNotBlank()) words += it }
                    "en" -> {
                        EN_SEED.split(' ').forEach { if (it.isNotBlank()) words += it }
                        words = addEnglishContractions(words)
                    }
                }
                pluginWords[lang.id]?.let { words += it.map { w -> w.lowercase() } }
                // свои слова пользователя не исправляются (dict.mine), но и не считаются самыми частыми: раньше они
                // вставали в начало списка, и последнее добавленное слово («hoon») предлагалось после каждого пробела
                // и при наборе любого слова. Теперь они идут после частых слов языка (если словарь у языка есть)
                val mineCase = HashMap<String, String>()
                val phraseBi = LinkedHashMap<String, MutableList<String>>()
                var frequentBase: Set<String>? = null
                readMyWords(app)[code]?.takeIf { it.isNotEmpty() }?.let { mine ->
                    // в словаре всё в нижнем регистре, а как писать — помнит mineCase;
                    // фразы с пробелами не добавляются в однословный словарь, но их слова и пары сохраняют точный регистр
                    val own = LinkedHashSet<String>()
                    for (m in mine) {
                        val trimmed = m.trim()
                        if (trimmed.isEmpty()) continue
                        if (trimmed.any { it.isWhitespace() }) {
                            val parts = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
                            for (tok in parts) {
                                val tl = tok.lowercase()
                                if (tok.any { it.isUpperCase() }) {
                                    mineCase.putIfAbsent(tl, tok)
                                }
                                if (tok.length >= 2 && tok.all(::isWordChar)) own.add(tl)
                            }
                            for (pi in 0 until parts.size - 1) {
                                val a = parts[pi].lowercase()
                                val b = parts[pi + 1]
                                val list = phraseBi.getOrPut(a) { ArrayList() }
                                if (list.none { it.equals(b, ignoreCase = true) }) list += b
                            }
                            continue
                        }
                        val lower = trimmed.lowercase()
                        own.add(lower)
                        // Exact single-word entry always sets preferred casing
                        mineCase[lower] = trimmed
                    }
                    if (own.isNotEmpty()) {
                        val base = words.filter { it.lowercase() !in own }
                        frequentBase = base.take(3000).toHashSet()
                        val at = min(base.size, MY_WORDS_RANK)
                        words.clear()
                        words.addAll(base.subList(0, at))
                        words.addAll(own)
                        words.addAll(base.subList(at, base.size))
                    }
                }
                val main = words.toList()
                // сначала частые слова — подсказки работают сразу; редкие формы дочитываются следом
                val dict = LangDict(main)
                dict.mine = mineCase
                dict.phraseBigrams = phraseBi
                dict.frequentBase = frequentBase
                if (staleWhileLoading.remove(code)) {
                    // «Мой словарь» поменяли, пока читали файлы: этот вариант уже устарел
                    restart = true
                    return@launch
                }
                // перезагрузка после правки «Моего словаря»: пары слов, ошибки и имена от неё не зависят —
                // берём готовые, а не читаем большие файлы заново
                val previous = if (reuse) dicts[code] else null
                if (previous != null) {
                    dict.typos = previous.typos
                    dict.bigrams = previous.bigrams
                    dict.trigrams = previous.trigrams
                    dict.names = previous.names
                }
                dicts[code] = dict
                glideCache.remove(code)
                withContext(Dispatchers.Main) { onDictionaryLoaded?.invoke() }
                if (previous == null || previous.typos.isEmpty()) dict.typos = Dictionaries.readTypos(app, code)
                dict.rare = Dictionaries.loadRare(app, code, main.size)
                if (dict.bigrams == null) dict.bigrams = Dictionaries.readBigrams(app, code)
                if (dict.trigrams == null) dict.trigrams = Dictionaries.readTrigrams(app, code)
                if (dict.names.isEmpty()) dict.names = Dictionaries.readNames(app, code)
            } finally {
                loading.remove(code)
                if (restart || staleWhileLoading.contains(code)) prepare(app, lang, force = true)
            }
        }
        if (lang.dict != null) Dictionaries.ensureAsync(app, lang)
    }

    /** Словарь без чтения файлов — для проверки качества исправлений на компьютере (app/src/test). */
    internal fun installDictionary(
        lang: KeyboardLanguage,
        words: List<String>,
        rare: List<Pair<String, Int>> = emptyList(),
        typos: Map<String, String> = emptyMap(),
        bigrams: BigramModel? = null,
        names: Set<String> = emptySet(),
        trigrams: BigramModel? = null,
        mine: Map<String, String> = emptyMap(),
        frequentBase: Set<String>? = null
    ) {
        dicts[lang.dict ?: lang.id] = LangDict(words, rare.takeIf { it.isNotEmpty() }?.let { RareWords(it, words.size) }, typos).also {
            it.bigrams = bigrams
            it.trigrams = trigrams
            it.names = names
            it.mine = mine
            it.frequentBase = frequentBase
        }
        glideCache.remove(lang.dict ?: lang.id)
    }

    private const val KEY_MY_WORDS = "my_words"
    /** Предел «Моего словаря» на язык: больше подсказки только замедляют набор. */
    const val MAX_MY_WORDS = 100_000

    private const val KEY_SEEDED_DEFAULT_DICT = "seeded_default_dict_v1"
    private const val KEY_SEEDED_DEFAULT_HASH = "seeded_default_dict_hash"
    private const val KEY_SEEDED_DEFAULT_WORDS = "seeded_default_dict_words"
    private const val KEY_SEEDED_DEFAULT_SHORTCUTS = "seeded_default_dict_shortcuts"
    private const val KEY_REMOVED_DEFAULT_WORDS = "removed_default_dict_words"
    private const val KEY_REMOVED_DEFAULT_SHORTCUTS = "removed_default_dict_shortcuts"

    private val defaultDictLock = Any()
    @Volatile private var defaultDictSynced = false

    internal data class DefaultDictEntry(val word: String, val shortcuts: List<String>)

    internal data class DefaultDictSyncResult(
        val mergedWords: List<String>,
        val mergedShortcuts: Map<String, String>,
        val seededWords: List<String>,
        val seededShortcuts: Map<String, String>
    )

    private fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val v = b.toInt() and 0xFF
                append("0123456789abcdef"[v ushr 4])
                append("0123456789abcdef"[v and 0x0F])
            }
        }
    }

    internal fun mergeDefaultDictionary(
        existingWords: List<String>,
        existingShortcuts: Map<String, String>,
        prevSeededWords: Set<String>,
        prevSeededShortcuts: Map<String, String>,
        newEntries: List<DefaultDictEntry>,
        removedDefaultWords: Set<String> = emptySet(),
        removedDefaultShortcuts: Set<String> = emptySet()
    ): DefaultDictSyncResult {
        val newDefaultWords = LinkedHashSet<String>()
        val newDefaultShortcuts = LinkedHashMap<String, String>()
        for (entry in newEntries) {
            val word = entry.word.trim()
            if (word.isEmpty()) continue
            newDefaultWords.add(word)
            for (rawSc in entry.shortcuts) {
                val sc = rawSc.trim()
                if (sc.isNotEmpty() && sc.none { it.isWhitespace() } && !newDefaultShortcuts.containsKey(sc)) {
                    newDefaultShortcuts[sc] = word
                }
            }
        }

        val removedDefaults = prevSeededWords - newDefaultWords
        val mergedWords = LinkedHashSet<String>()
        for (w in existingWords) {
            if (w !in removedDefaults) mergedWords.add(w)
        }
        for (w in newDefaultWords) {
            if (w !in removedDefaultWords) mergedWords.add(w)
        }

        val mergedShortcuts = LinkedHashMap<String, String>(existingShortcuts)
        for ((prevSc, prevWord) in prevSeededShortcuts) {
            if (mergedShortcuts[prevSc] == prevWord) {
                val updated = newDefaultShortcuts[prevSc]
                if (updated == null) {
                    mergedShortcuts.remove(prevSc)
                } else if (updated != prevWord) {
                    mergedShortcuts[prevSc] = updated
                }
            }
        }
        for ((sc, word) in newDefaultShortcuts) {
            if (sc !in removedDefaultShortcuts && !mergedShortcuts.containsKey(sc)) {
                mergedShortcuts[sc] = word
            }
        }

        return DefaultDictSyncResult(
            mergedWords = mergedWords.toList(),
            mergedShortcuts = mergedShortcuts,
            seededWords = newDefaultWords.toList(),
            seededShortcuts = newDefaultShortcuts
        )
    }

    private fun readMyWordsRaw(prefs: SharedPreferences): Map<String, List<String>> = runCatching {
        val raw = prefs.getString(KEY_MY_WORDS, null) ?: return@runCatching emptyMap()
        val json = JSONObject(raw)
        json.keys().asSequence().associateWith { k ->
            val a = json.getJSONArray(k)
            (0 until a.length()).map { a.getString(it) }
        }
    }.getOrDefault(emptyMap())

    private fun readMyShortcutsRaw(prefs: SharedPreferences): Map<String, String> = runCatching {
        val raw = prefs.getString(KEY_MY_SHORTCUTS, null) ?: return@runCatching emptyMap()
        val json = JSONObject(raw)
        json.keys().asSequence().mapNotNull { k ->
            val v = json.optString(k)
            if (v.isEmpty()) null else k to v
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun readStringListRaw(prefs: SharedPreferences, key: String): Set<String> = runCatching {
        val raw = prefs.getString(key, null) ?: return@runCatching emptySet()
        val a = JSONArray(raw)
        val out = LinkedHashSet<String>(a.length())
        for (i in 0 until a.length()) {
            val s = a.optString(i)
            if (s.isNotEmpty()) out.add(s)
        }
        out
    }.getOrDefault(emptySet())

    private fun readStringMapRaw(prefs: SharedPreferences, key: String): Map<String, String> = runCatching {
        val raw = prefs.getString(key, null) ?: return@runCatching emptyMap()
        val json = JSONObject(raw)
        json.keys().asSequence().mapNotNull { k ->
            val v = json.optString(k)
            if (v.isEmpty()) null else k to v
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun updateRemovedSet(
        prefs: SharedPreferences,
        key: String,
        add: Collection<String> = emptyList(),
        remove: Collection<String> = emptyList()
    ) {
        if (add.isEmpty() && remove.isEmpty()) return
        val current = readStringListRaw(prefs, key).toMutableSet()
        var changed = false
        for (item in add) if (item.isNotEmpty() && current.add(item)) changed = true
        for (item in remove) if (current.remove(item)) changed = true
        if (changed) {
            prefs.edit().putString(key, JSONArray(current.toList()).toString()).apply()
        }
    }

    fun ensureDefaultDictionarySeeded(context: Context) {
        if (defaultDictSynced) return
        val app = context.applicationContext
        synchronized(defaultDictLock) {
            if (defaultDictSynced) return
            val prefs = app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
            runCatching {
                val jsonStr = app.assets.open("default_personal_dictionary.json").bufferedReader().use { it.readText() }
                val currentHash = sha256Hex(jsonStr)
                if (prefs.getString(KEY_SEEDED_DEFAULT_HASH, null) == currentHash) {
                    defaultDictSynced = true
                    return
                }

                val root = JSONObject(jsonStr)
                val entries = root.getJSONArray("entries")
                val parsedEntries = ArrayList<DefaultDictEntry>(entries.length())
                for (i in 0 until entries.length()) {
                    val obj = entries.getJSONObject(i)
                    val word = obj.optString("word").trim()
                    if (word.isEmpty()) continue
                    val scArray = obj.optJSONArray("shortcuts")
                    val scList = if (scArray != null) {
                        (0 until scArray.length()).mapNotNull { j ->
                            scArray.optString(j).trim().takeIf { it.isNotEmpty() }
                        }
                    } else emptyList()
                    parsedEntries.add(DefaultDictEntry(word, scList))
                }

                val allWords = readMyWordsRaw(prefs).toMutableMap()
                val existingEnWords = allWords["en"].orEmpty()
                val existingShortcuts = readMyShortcutsRaw(prefs)
                val prevSeededWords = readStringListRaw(prefs, KEY_SEEDED_DEFAULT_WORDS)
                val prevSeededShortcuts = readStringMapRaw(prefs, KEY_SEEDED_DEFAULT_SHORTCUTS)
                val removedWords = readStringListRaw(prefs, KEY_REMOVED_DEFAULT_WORDS)
                val removedShortcuts = readStringListRaw(prefs, KEY_REMOVED_DEFAULT_SHORTCUTS)

                val sync = mergeDefaultDictionary(
                    existingWords = existingEnWords,
                    existingShortcuts = existingShortcuts,
                    prevSeededWords = prevSeededWords,
                    prevSeededShortcuts = prevSeededShortcuts,
                    newEntries = parsedEntries,
                    removedDefaultWords = removedWords,
                    removedDefaultShortcuts = removedShortcuts
                )

                allWords["en"] = sync.mergedWords
                val wordsJson = JSONObject()
                for ((k, v) in allWords) if (v.isNotEmpty()) wordsJson.put(k, JSONArray(v))
                val shortcutsJson = JSONObject()
                for ((k, v) in sync.mergedShortcuts) shortcutsJson.put(k, v)
                val seededWordsJson = JSONArray(sync.seededWords)
                val seededShortcutsJson = JSONObject()
                for ((k, v) in sync.seededShortcuts) seededShortcutsJson.put(k, v)

                val committed = prefs.edit()
                    .putString(KEY_MY_WORDS, wordsJson.toString())
                    .putString(KEY_MY_SHORTCUTS, shortcutsJson.toString())
                    .putString(KEY_SEEDED_DEFAULT_WORDS, seededWordsJson.toString())
                    .putString(KEY_SEEDED_DEFAULT_SHORTCUTS, seededShortcutsJson.toString())
                    .putString(KEY_SEEDED_DEFAULT_HASH, currentHash)
                    .putBoolean(KEY_SEEDED_DEFAULT_DICT, true)
                    .commit()

                if (committed) {
                    myShortcuts = sync.mergedShortcuts
                    defaultDictSynced = true
                    if (dicts.containsKey("en")) invalidate("en", sameFiles = true)
                }
            }
        }
    }

    /** «Мой словарь»: слова, которые пользователь добавил сам (с диакритикой и т. п.). Ключ — код словаря языка. */
    fun readMyWords(context: Context): Map<String, List<String>> {
        ensureDefaultDictionarySeeded(context)
        val prefs = context.applicationContext.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
        return readMyWordsRaw(prefs)
    }

    private fun writeMyWords(context: Context, map: Map<String, List<String>>) {
        val json = JSONObject()
        for ((k, v) in map) if (v.isNotEmpty()) json.put(k, JSONArray(v))
        context.applicationContext.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MY_WORDS, json.toString()).apply()
    }

    private const val KEY_MY_SHORTCUTS = "my_shortcuts"

    /** Пользовательские сокращения: «сокращение» → «полный текст» («омв» → «on my way»). */
    fun readMyShortcuts(context: Context): Map<String, String> {
        ensureDefaultDictionarySeeded(context)
        val prefs = context.applicationContext.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
        return readMyShortcutsRaw(prefs)
    }

    private fun writeMyShortcuts(context: Context, map: Map<String, String>) {
        val json = JSONObject()
        for ((k, v) in map) json.put(k, v)
        context.applicationContext.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MY_SHORTCUTS, json.toString()).apply()
    }

    /** Добавляет или обновляет сокращение. Сокращение — одно слово без пробелов, полный текст — любой. */
    fun addMyShortcut(context: Context, shortcut: String, phrase: String): Boolean {
        val s = shortcut.trim()
        val p = phrase.trim()
        if (s.isEmpty() || p.isEmpty() || s.any { it.isWhitespace() }) return false
        val app = context.applicationContext
        appContext = appContext ?: app
        val prefs = app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
        val all = readMyShortcuts(app).toMutableMap()
        all[s] = p
        writeMyShortcuts(app, all)
        updateRemovedSet(prefs, KEY_REMOVED_DEFAULT_SHORTCUTS, remove = listOf(s))
        myShortcuts = all
        return true
    }

    fun removeMyShortcut(context: Context, shortcut: String) {
        val s = shortcut.trim()
        if (s.isEmpty()) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
        val all = readMyShortcuts(app).toMutableMap()
        if (all.remove(s) != null) {
            writeMyShortcuts(app, all)
            myShortcuts = all
        }
        updateRemovedSet(prefs, KEY_REMOVED_DEFAULT_SHORTCUTS, add = listOf(s))
    }

    /**
     * Разбирает слова по одному: проверка та же, что была при импорте, но без строки со всем файлом.
     * Слова копятся до [MAX_MY_WORDS]; дальше файл можно не читать.
     */
    private class MyWordCollector(private val known: MutableSet<String>) {
        val fresh = ArrayList<String>()
        var tokens = 0
            private set
        val full: Boolean get() = known.size >= MAX_MY_WORDS

        /** true — слово добавлено; false — не подошло или словарь уже полон. */
        fun add(token: String): Boolean {
            if (full) return false
            tokens++
            // типографский апостроф (don’t) — как обычный: раньше такое слово молча отбрасывалось
            val w = token.trim().trim('.', '!', '?', ':', '"', '«', '»', '(', ')', '[', ']', '“', '”', '„')
                .replace('’', '\'').replace('ʼ', '\'')
            if (w.length < 2 || w.length > 40 || !w.all(::isWordChar)) return false
            if (!known.add(w)) return false
            fresh.add(w)
            return true
        }
    }

    private fun isWordSeparator(c: Char): Boolean = c.isWhitespace() || c == ',' || c == ';'

    /** Строки файла по одной, не длиннее [max] символов: огромный файл в память целиком не попадает. */
    private class BoundedLines(private val reader: Reader, private val max: Int) {
        private val buf = CharArray(1 shl 16)
        private var pos = 0
        private var len = 0
        private val sb = StringBuilder()
        /** Строка оборвана по пределу — остаток файла читать бессмысленно. */
        var cut = false
            private set

        private fun nextChar(): Int {
            if (pos >= len) {
                len = reader.read(buf)
                pos = 0
                if (len <= 0) return -1
            }
            return buf[pos++].code
        }

        fun next(): String? {
            sb.setLength(0)
            cut = false
            var c = nextChar()
            if (c == -1) return null
            while (c != -1 && c != '\n'.code) {
                if (c != '\r'.code) {
                    if (sb.length >= max) {
                        cut = true
                        return sb.toString()
                    }
                    sb.append(c.toChar())
                }
                c = nextChar()
            }
            return sb.toString()
        }
    }

    /** Читатель с определением кодировки по BOM (выгрузки Gboard бывают в UTF-16). */
    private fun textReader(input: InputStream): Reader {
        val bin = if (input is BufferedInputStream) input else BufferedInputStream(input, 1 shl 16)
        bin.mark(4)
        val b0 = bin.read()
        val b1 = bin.read()
        bin.reset()
        val charset = when {
            b0 == 0xFF && b1 == 0xFE -> Charsets.UTF_16LE
            b0 == 0xFE && b1 == 0xFF -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        return InputStreamReader(bin, charset)
    }

    /** Добавляет слова из текста (через пробел, запятую или строки); возвращает, сколько новых добавлено. */
    fun addMyWords(context: Context, lang: KeyboardLanguage, raw: String): Int {
        val app = context.applicationContext
        appContext = appContext ?: app
        val code = lang.dict ?: lang.id
        val all = readMyWords(app).toMutableMap()
        val old = all[code].orEmpty()
        val known = old.mapTo(HashSet()) { it }
        val collector = MyWordCollector(known)
        var i = 0
        while (i < raw.length && !collector.full) {
            while (i < raw.length && isWordSeparator(raw[i])) i++
            val start = i
            while (i < raw.length && !isWordSeparator(raw[i])) i++
            if (i > start) collector.add(raw.substring(start, i))
        }
        // слово сразу «знакомое», но не самое частое: небольшой список запоминаем и движком
        if (collector.tokens <= 200) for (w in collector.fresh) learn(lang, "", w, LEARNED)
        val added = collector.fresh.size
        if (added > 0) {
            // новые слова дописываются в конец: список растёт снизу, а не подсовывает свежие наверх
            all[code] = old + collector.fresh
            writeMyWords(app, all)
            if (code == "en") {
                updateRemovedSet(app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE), KEY_REMOVED_DEFAULT_WORDS, remove = collector.fresh)
            }
            invalidate(code, sameFiles = true)
        }
        return added
    }

    /**
     * Личный словарь из файла потоками: слова через пробел, запятую или по строкам. Понимает выгрузку Gboard
     * («сокращение⇥слово⇥язык») и списки с частотами; строки с # пропускаются. Файл на сотни мегабайт
     * не читается целиком — импорт останавливается, как только в словаре набралось [MAX_MY_WORDS] слов.
     * Поток закрывает вызывающий.
     */
    fun importMyWords(context: Context, lang: KeyboardLanguage, input: InputStream): Int {
        val app = context.applicationContext
        appContext = appContext ?: app
        val code = lang.dict ?: lang.id
        val all = readMyWords(app).toMutableMap()
        val old = all[code].orEmpty()
        val known = old.mapTo(HashSet()) { it }
        val collector = MyWordCollector(known)
        val lines = BoundedLines(textReader(input), 1 shl 20)
        var first = true
        while (!collector.full) {
            var line = lines.next() ?: break
            if (first) {
                line = line.removePrefix("\uFEFF")
                first = false
            }
            if (!line.startsWith("#")) {
                // выгрузка Gboard: «сокращение<TAB>слово<TAB>язык»; две колонки — «слово<TAB>частота»
                val cols = line.split('\t')
                val fromColumn = when {
                    cols.size >= 3 -> cols[1]
                    cols.size == 2 -> cols[0]
                    else -> null
                }
                if (fromColumn != null) {
                    // фраза из выгрузки — не слово
                    if (fromColumn.none { it.isWhitespace() }) collector.add(fromColumn)
                } else {
                    var i = 0
                    while (i < line.length && !collector.full) {
                        while (i < line.length && isWordSeparator(line[i])) i++
                        val start = i
                        while (i < line.length && !isWordSeparator(line[i])) i++
                        if (i > start) collector.add(line.substring(start, i))
                    }
                }
            }
            if (lines.cut) break
        }
        // как в addMyWords: небольшой список слово сразу «знакомое» и для движка, большой файл его не засоряет
        if (collector.tokens <= 200) for (w in collector.fresh) learn(lang, "", w, LEARNED)
        val added = collector.fresh.size
        if (added > 0) {
            // как в addMyWords: новые слова дописываются в конец списка
            all[code] = old + collector.fresh
            writeMyWords(app, all)
            if (code == "en") {
                updateRemovedSet(app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE), KEY_REMOVED_DEFAULT_WORDS, remove = collector.fresh)
            }
            invalidate(code, sameFiles = true)
        }
        return added
    }

    /** Сырые данные выученного (для резервной копии): слова, пары слов, «Мой словарь». */
    fun exportUserData(context: Context): Map<String, String> {
        val data = context.applicationContext.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
        return listOf(KEY_WORDS, KEY_BIGRAMS, KEY_MY_WORDS).mapNotNull { k -> data.getString(k, null)?.let { k to it } }.toMap()
    }

    /**
     * Восстановление из копии: слова добавляются к уже выученным (счётчик — больший из двух),
     * «Мой словарь» объединяется. Ничего из выученного на этом телефоне не теряется.
     * Возвращает число слов в копии.
     */
    fun mergeUserData(context: Context, raw: Map<String, String>): Int {
        val app = context.applicationContext
        appContext = appContext ?: app
        val w = ConcurrentHashMap<String, Int>().also { parseInto(raw[KEY_WORDS], it) }
        val b = ConcurrentHashMap<String, Int>().also { parseInto(raw[KEY_BIGRAMS], it) }
        val data = app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
        synchronized(this) {
            // сначала в файл: если движок ещё грузит словарь, он прочитает уже объединённое
            val fw = ConcurrentHashMap<String, Int>().also { parseInto(data.getString(KEY_WORDS, null), it) }
            val fb = ConcurrentHashMap<String, Int>().also { parseInto(data.getString(KEY_BIGRAMS, null), it) }
            w.forEach { (k, v) -> fw.merge(k, v, ::maxOf) }
            b.forEach { (k, v) -> fb.merge(k, v, ::maxOf) }
            data.edit()
                .putString(KEY_WORDS, JSONObject(fw.toMap()).toString())
                .putString(KEY_BIGRAMS, JSONObject(fb.toMap()).toString())
                .commit()
        }
        if (started) {
            w.forEach { (k, v) -> userWords.merge(k, v, ::maxOf) }
            b.forEach { (k, v) -> userBigrams.merge(k, v, ::maxOf) }
            glideCache.clear()
            scheduleSave(0L)
        }
        var my = 0
        raw[KEY_MY_WORDS]?.let { m ->
            runCatching {
                val json = JSONObject(m)
                val all = readMyWords(app).toMutableMap()
                for (code in json.keys()) {
                    val a = json.getJSONArray(code)
                    val incoming = (0 until a.length()).map { a.getString(it) }
                    val old = all[code].orEmpty()
                    val known = old.mapTo(HashSet()) { it }
                    val fresh = incoming.filter { known.add(it) }
                    my += incoming.size
                    if (fresh.isNotEmpty()) {
                        all[code] = (old + fresh).take(MAX_MY_WORDS)
                        invalidate(code, sameFiles = true)
                    }
                }
                writeMyWords(app, all)
            }
        }
        return w.size + my
    }

    fun clearMyWords(context: Context, lang: KeyboardLanguage) {
        val app = context.applicationContext
        appContext = appContext ?: app
        val code = lang.dict ?: lang.id
        val all = readMyWords(app).toMutableMap()
        val list = all.remove(code) ?: return
        writeMyWords(app, all)
        if (code == "en") {
            updateRemovedSet(app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE), KEY_REMOVED_DEFAULT_WORDS, add = list)
        }
        // слово могли выучить под любым языком с этим словарём
        val ids = Languages.all.filter { (it.dict ?: it.id) == code }.map { it.id }.ifEmpty { listOf(lang.id) }
        list.forEach { w -> ids.forEach { id -> userWords.remove("$id:$w") } }
        scheduleSave(500L)
        invalidate(code, sameFiles = true)
    }

    fun removeMyWord(context: Context, lang: KeyboardLanguage, word: String) {
        val app = context.applicationContext
        appContext = appContext ?: app
        val code = lang.dict ?: lang.id
        val all = readMyWords(app).toMutableMap()
        val list = all[code] ?: return
        all[code] = list.filterNot { it == word }
        writeMyWords(app, all)
        if (code == "en") {
            updateRemovedSet(app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE), KEY_REMOVED_DEFAULT_WORDS, add = listOf(word))
        }
        forget(lang, word)
        invalidate(code, sameFiles = true)
    }

    /** Заменяет слово «Моего словаря» на его месте в списке: правка не поднимает слово наверх. */
    fun updateMyWord(context: Context, lang: KeyboardLanguage, old: String, new: String) {
        val o = old.trim()
        val n = new.trim()
        if (o.isEmpty() || n.isEmpty() || n.equals(o, ignoreCase = false)) return
        val app = context.applicationContext
        appContext = appContext ?: app
        val code = lang.dict ?: lang.id
        val all = readMyWords(app).toMutableMap()
        val list = all[code] ?: return
        val idx = list.indexOfFirst { it == o }
        if (idx < 0) return
        // такое слово уже есть в списке — правка просто сливается с ним, дубликат не появляется
        val exists = list.withIndex().any { (i, w) -> i != idx && w == n }
        all[code] = if (exists) list.filterIndexed { i, _ -> i != idx }
        else list.toMutableList().also { it[idx] = n }
        writeMyWords(app, all)
        if (code == "en") {
            updateRemovedSet(app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE), KEY_REMOVED_DEFAULT_WORDS, add = listOf(o), remove = listOf(n))
        }
        forget(lang, o)
        learn(lang, "", n, LEARNED)
        invalidate(code, sameFiles = true)
    }

    /**
     * Перечитать словарь после правки «Моего словаря». Старый остаётся в работе, пока грузится новый:
     * раньше его сразу выкидывали, и на полсекунды-секунду пропадали подсказки и исправления.
     */
    fun invalidate(code: String, sameFiles: Boolean = false) {
        if (sameFiles) reuseExtras.add(code) else reuseExtras.remove(code)
        glideCache.remove(code)
        typoLike.clear()
        val ctx = appContext
        val lang = Languages.all.firstOrNull { (it.dict ?: it.id) == code }
        if (ctx == null || lang == null) {
            dicts.remove(code)
            return
        }
        prepare(ctx, lang, force = true)
    }

    private fun dictFor(lang: KeyboardLanguage): LangDict? {
        val d = dicts[lang.dict ?: lang.id]
        if (d == null) appContext?.let { prepare(it, lang) }
        return d
    }

    /** Есть ли полноценный словарь (а не только пара сотен слов-затравок). */
    fun hasDictionary(lang: KeyboardLanguage): Boolean = (dicts[lang.dict ?: lang.id]?.size ?: 0) >= 3000

    private fun uKey(lang: KeyboardLanguage, w: String) = "${lang.id}:$w"

    /** Буква, огласовка, полупробел или апостроф/дефис внутри слова. */
    fun isWordChar(c: Char): Boolean {
        if (c.isLetter() || c == '\'' || c == '-' || c == Languages.ZERO_WIDTH_NON_JOINER) return true
        val t = Character.getType(c)
        return t == Character.NON_SPACING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt()
    }

    fun learn(lang: KeyboardLanguage, previous: String, word: String, boost: Int = 1, previous2: String = "") {
        val raw = word.trim()
        val w = raw.lowercase()
        if (w.length < 2 || !w.all(::isWordChar)) return
        val k = uKey(lang, w)
        userWords[k] = (userWords[k] ?: 0) + boost
        // Preserve exact stored casing for mid-sentence names (e.g. "Muhammad-Taha" -> "Ibrahim"),
        // internal/hyphenated capitals ("Muhammad-Taha", "ChatGPT"), and non-common capitalised words.
        val hasUpper = raw.any { it.isUpperCase() }
        val isAllCaps = raw.length > 1 && raw.all { !it.isLetter() || it.isUpperCase() }
        if (hasUpper && !isAllCaps) {
            val hasInternalUpper = raw.drop(1).any { it.isUpperCase() }
            val commonRank = dictFor(lang)?.rankOf(w) ?: -1
            if (hasInternalUpper || previous.isNotBlank() || commonRank !in 0 until 2000) {
                userWordCase[k] = raw
            }
        }
        val p = previous.trim().lowercase()
        if (p.isNotEmpty() && p.all(::isWordChar)) {
            val key = "${lang.id}:$p|$w"
            userBigrams[key] = (userBigrams[key] ?: 0) + 1
            val p2 = previous2.trim().lowercase()
            if (p2.isNotEmpty() && p2.all(::isWordChar)) {
                val tKey = "${lang.id}:$p2|$p|$w"
                userTrigrams[tKey] = (userTrigrams[tKey] ?: 0) + 1
            }
        }
        scheduleSave(3000L)
    }

    /** Забыть слово (долгое нажатие на подсказку). */
    fun forget(lang: KeyboardLanguage, word: String) {
        val w = normalizeApostrophe(word.trim().lowercase())
        if (w.isEmpty()) return
        userWords.remove(uKey(lang, w))
        userWordCase.remove(uKey(lang, w))
        val suffix = "|$w"
        userBigrams.keys.filter { it.startsWith("${lang.id}:") && it.endsWith(suffix) }.forEach { userBigrams.remove(it) }
        userTrigrams.keys.filter { it.startsWith("${lang.id}:") && it.endsWith(suffix) }.forEach { userTrigrams.remove(it) }
        scheduleSave(500L)
    }

    fun isBlocked(lang: KeyboardLanguage, word: String): Boolean {
        val w = normalizeApostrophe(word.trim().lowercase())
        return w.isNotEmpty() && uKey(lang, w) in blockedWords
    }

    private fun persistBlockedWords(context: Context?) {
        val app = (context ?: appContext)?.applicationContext ?: return
        app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BLOCKED_WORDS, JSONArray(blockedWords.toList()).toString())
            .apply()
    }

    /**
     * Permanently removes a word from learned words, My dictionary (if present), and blocks it
     * from reappearing in suggestions (including built-in dictionary defaults).
     */
    fun hideSuggestion(context: Context, lang: KeyboardLanguage, word: String) {
        val clean = word.trim()
        if (clean.isEmpty()) return
        val app = context.applicationContext
        appContext = appContext ?: app
        val norm = normalizeApostrophe(clean.lowercase())
        forget(lang, clean)
        // Remove from My dictionary if present (case-insensitive match on saved entries)
        val code = lang.dict ?: lang.id
        val all = readMyWords(app).toMutableMap()
        val existing = all[code]
        if (existing != null) {
            val matched = existing.filter { normalizeApostrophe(it.lowercase()) == norm }
            if (matched.isNotEmpty()) {
                all[code] = existing.filterNot { normalizeApostrophe(it.lowercase()) == norm }
                writeMyWords(app, all)
                if (code == "en") {
                    updateRemovedSet(
                        app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE),
                        KEY_REMOVED_DEFAULT_WORDS,
                        add = matched
                    )
                }
                invalidate(code, sameFiles = true)
            }
        }
        blockedWords.add(uKey(lang, norm))
        persistBlockedWords(app)
    }

    fun isSavedInMyWords(context: Context, lang: KeyboardLanguage, word: String): Boolean {
        val norm = normalizeApostrophe(word.trim().lowercase())
        if (norm.isEmpty()) return false
        val code = lang.dict ?: lang.id
        if (dicts[code]?.mine?.containsKey(norm) == true) return true
        val saved = readMyWords(context)[code].orEmpty()
        return saved.any { normalizeApostrophe(it.lowercase()) == norm }
    }

    /**
     * Saves a newly typed word to My dictionary (unblocking it if it was previously hidden)
     * without touching existing saved words or custom font slots.
     */
    fun saveUserWord(context: Context, lang: KeyboardLanguage, word: String): Boolean {
        val clean = word.trim()
        if (clean.length < 2 || clean.any { it.isWhitespace() }) return false
        val app = context.applicationContext
        appContext = appContext ?: app
        val norm = normalizeApostrophe(clean.lowercase())
        if (blockedWords.remove(uKey(lang, norm))) {
            persistBlockedWords(app)
        }
        rejectedUntil.remove(uKey(lang, clean.lowercase()))
        rejectedUntil.remove(uKey(lang, norm))
        val added = addMyWords(app, lang, clean)
        learn(lang, "", clean, LEARNED)
        return added > 0 || isSavedInMyWords(app, lang, clean)
    }

    fun flush() = scheduleSave(0L)

    fun clearUserData() {
        userWords.clear()
        userBigrams.clear()
        userTrigrams.clear()
        userWordCase.clear()
        blockedWords.clear()
        glideCache.clear()
        persistBlockedWords(appContext)
        scheduleSave(0L)
    }

    private fun scheduleSave(delayMs: Long) {
        val app = appContext ?: return
        synchronized(this) {
            saveJob?.cancel()
            saveJob = scope.launch {
                if (delayMs > 0) delay(delayMs)
                runCatching {
                    val wj = JSONObject()
                    userWords.entries.sortedByDescending { it.value }.take(6000).forEach { wj.put(it.key, it.value) }
                    val bj = JSONObject()
                    userBigrams.entries.sortedByDescending { it.value }.take(6000).forEach { bj.put(it.key, it.value) }
                    val tj = JSONObject()
                    userTrigrams.entries.sortedByDescending { it.value }.take(4000).forEach { tj.put(it.key, it.value) }
                    val cj = JSONObject()
                    userWordCase.entries.take(4000).forEach { cj.put(it.key, it.value) }
                    app.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_WORDS, wj.toString())
                        .putString(KEY_BIGRAMS, bj.toString())
                        .putString(KEY_TRIGRAMS, tj.toString())
                        .putString(KEY_WORD_CASE, cj.toString())
                        .apply()
                }
                // копия в папку пользователя: переживает переустановку (не чаще раза в несколько минут)
                LearnedBackup.autoSave(app)
            }
        }
    }

    private fun userCount(lang: KeyboardLanguage, lower: String) = userWords[uKey(lang, lower)] ?: 0

    /**
     * Незнакомое слово становится «своим» (не исправляется и подсказывается), когда набрано 3 раза
     * или его явно оставили, выбрав «как есть» в подсказках.
     */
    private const val LEARNED = 3
    /**
     * Похожее на опечатку частого слова («привит» рядом с «привет») становится своим только после стольких наборов:
     * раньше одной отмены исправления ⌫ хватало, чтобы опечатка навсегда перестала исправляться.
     */
    const val LEARNED_TYPO = 8
    /** Opt-in continuous learning: stick accepted corrections and newly typed words much sooner. */
    @Volatile var continuousLearning: Boolean = false
    private val typoLike = ConcurrentHashMap<String, Boolean>()

    /** Слово выучено: набрано достаточно раз (опечатке частого слова — заметно больше). */
    private fun learned(lang: KeyboardLanguage, lower: String): Boolean {
        val n = userCount(lang, lower)
        val baseThreshold = if (continuousLearning) 1 else LEARNED
        val typoThreshold = if (continuousLearning) 2 else LEARNED_TYPO
        if (n < baseThreshold) return false
        return n >= typoThreshold || !looksLikeTypo(lang, lower)
    }

    /** В одной правке (другая буква, лишняя/пропущенная буква, перестановка) от частого слова словаря. */
    private fun looksLikeTypo(lang: KeyboardLanguage, lower: String): Boolean = typoLike.getOrPut(uKey(lang, lower)) {
        val d = dictFor(lang) ?: return@getOrPut false
        if (lower.length < 3 || d.rankOf(lower) in 0 until 20_000) return@getOrPut false
        fun frequent(w: String) = d.rank[w]?.let { it < 15_000 } == true
        val letters = lang.keyPositions.keys.filter { it.isLetter() && it.isLowerCase() }
        val sb = StringBuilder(lower)
        for (i in lower.indices) {
            // лишняя буква
            if (frequent(lower.removeRange(i, i + 1))) return@getOrPut true
            // другая буква: соседняя клавиша или созвучная («привит» — «привет»)
            for (c in letters) {
                if (c == lower[i]) continue
                sb.setCharAt(i, c)
                if (frequent(sb.toString())) return@getOrPut true
            }
            sb.setCharAt(i, lower[i])
            if (i + 1 < lower.length) {
                val sw = lower.substring(0, i) + lower[i + 1] + lower[i] + lower.substring(i + 2)
                if (frequent(sw)) return@getOrPut true
            }
        }
        // пропущенная буква
        for (i in 0..lower.length) for (c in letters) {
            if (frequent(lower.substring(0, i) + c + lower.substring(i))) return@getOrPut true
        }
        false
    }

    /** Словарь для печати свайпом: слово → штраф за редкость (раньше в словаре и чаще набрано — меньше). */
    fun glideLexicon(lang: KeyboardLanguage): List<Pair<String, Float>> {
        val code = lang.dict ?: lang.id
        val base = glideCache[code] ?: run {
            val d = dictFor(lang)
            val list = ArrayList<Pair<String, Float>>()
            if (d != null) {
                for (i in 0 until min(d.size, 20_000)) {
                    val w = d.words[i]
                    if (w.length >= 2 && w.all { it.isLetter() || it == '\'' || it == '-' }) list += w to kotlin.math.ln(1f + i / 20f)
                }
            }
            if (d != null) glideCache[code] = list
            list
        }
        val prefix = "${lang.id}:"
        val out = LinkedHashMap<String, Float>(base.size + 64)
        for ((w, p) in base) out[w] = p
        for ((k, n) in userWords) {
            if (!k.startsWith(prefix)) continue
            val w = k.substring(prefix.length)
            if (w.length < 2 || !w.all { it.isLetter() || it == '\'' || it == '-' } || (n < LEARNED && w !in out)) continue
            // выученное слово — как одно из пары сотен самых частых, и тем частотнее, чем чаще набрано
            val pen = max(0f, 3f - kotlin.math.ln(1f + n))
            out[w] = min(out[w] ?: Float.MAX_VALUE, pen)
        }
        return out.toList()
    }

    private fun isApostrophe(c: Char): Boolean = c == '\'' || c == '’'

    private fun normalizeApostrophe(s: String): String =
        if (s.indexOf('’') >= 0) s.replace('’', '\'') else s

    private fun matchApostropheStyle(candidate: String, typed: String): String =
        if (typed.indexOf('’') >= 0 && typed.indexOf('\'') < 0) candidate.replace('\'', '’') else candidate

    private fun stripApostrophes(s: String): String =
        if (s.indexOf('\'') >= 0 || s.indexOf('’') >= 0) s.replace("'", "").replace("’", "") else s

    /** Returns true for English possessives whose stem is a known/learned/personal word or capitalized name. */
    private fun isValidPossessive(lower: String, lang: KeyboardLanguage): Boolean {
        if (lang.baseId != "en") return false
        val norm = normalizeApostrophe(lower)
        val stem = when {
            norm.endsWith("'s") -> norm.dropLast(2)
            norm.endsWith("s'") && norm.length >= 3 -> norm.dropLast(1)
            else -> return false
        }
        if (stem.length < 2 || stem.any { !it.isLetter() && it != '-' }) return false
        if (learned(lang, stem) || isPersonal(lang, stem)) return true
        val own = dictFor(lang)
        if (own != null && (own.rankOf(stem) >= 0 || stem in own.names || stem in own.mine)) return true
        for ((_, d) in dicts) if (d !== own && (d.rankOf(stem) >= 0 || stem in d.names)) return true
        return false
    }

    /** Слово знакомо: есть в словаре любого загруженного языка с тем же алфавитом или набрано вами хотя бы дважды. */
    private fun isKnown(lower: String, lang: KeyboardLanguage): Boolean {
        val norm = normalizeApostrophe(lower)
        if (learned(lang, lower) || learned(lang, norm) || isPersonal(lang, lower) || isPersonal(lang, norm)) return true
        val own = dictFor(lang)
        if (own != null) {
            if (own.rankOf(lower) >= 0 && own.typos[lower] == null) return true
            if (norm != lower && own.rankOf(norm) >= 0 && own.typos[norm] == null) return true
        }
        for ((_, d) in dicts) {
            if (d !== own && (d.rankOf(lower) >= 0 || (norm != lower && d.rankOf(norm) >= 0))) return true
        }
        if (isValidPossessive(norm, lang)) return true
        return false
    }

    private fun applyCase(word: String, cap: Boolean, allCaps: Boolean): String = when {
        word.isEmpty() -> word
        allCaps -> word.uppercase()
        cap -> word.replaceFirstChar { it.uppercase() }
        else -> word
    }

    // ---------------------------------------------------------------- опечатки

    /**
     * Недавно отменённые исправления: слово → до какого времени его не трогать (даже в режиме инкогнито).
     * Раньше отмена действовала, пока жив процесс клавиатуры (днями) — одна отмена выключала исправление слова.
     */
    private val rejectedUntil = ConcurrentHashMap<String, Long>()
    private const val REJECT_MS = 10 * 60_000L

    /** Для тестов: забыть недавние отмены исправлений. */
    internal fun clearRejections() = rejectedUntil.clear()

    private fun isRejected(key: String): Boolean {
        val t = rejectedUntil[key] ?: return false
        if (System.currentTimeMillis() < t) return true
        rejectedUntil.remove(key)
        return false
    }
    /** Своё исправление уверенное (см. correctionLower). */
    private val confident = ConcurrentHashMap<String, Boolean>()
    /**
     * Сколько раз системная проверка назвала «словом из словаря» явную опечатку. Без словаря языка она так
     * отвечает на всё подряд — после трёх таких ответов её мнение для языка не учитывается до перезапуска.
     */
    private val systemMisses = ConcurrentHashMap<String, MutableSet<String>>()
    /**
     * Сколько раз системная проверка пометила как «опечатку» частое правильное слово из нашего словаря.
     * Бывает, когда системный спеллчекер (Samsung/MIUI/Gboard) настроен на другую локаль или без словаря языка.
     */
    private val systemFalsePositives = ConcurrentHashMap<String, MutableSet<String>>()

    fun rejectCorrection(lang: KeyboardLanguage, word: String) {
        val lower = word.trim().lowercase()
        val norm = normalizeApostrophe(lower)
        val until = System.currentTimeMillis() + REJECT_MS
        rejectedUntil[uKey(lang, lower)] = until
        if (norm != lower) rejectedUntil[uKey(lang, norm)] = until
    }

    fun isCorrectionRejected(lang: KeyboardLanguage, word: String): Boolean {
        val lower = word.trim().lowercase()
        if (lower.isEmpty()) return false
        val norm = normalizeApostrophe(lower)
        return isRejected(uKey(lang, lower)) || (norm != lower && isRejected(uKey(lang, norm)))
    }

    fun clearRejection(lang: KeyboardLanguage, word: String) {
        val lower = word.trim().lowercase()
        if (lower.isEmpty()) return
        val norm = normalizeApostrophe(lower)
        rejectedUntil.remove(uKey(lang, lower))
        if (norm != lower) rejectedUntil.remove(uKey(lang, norm))
    }

    private fun baseLetter(c: Char): Char {
        if (c == 'ё') return 'е'
        if (c.code < 0xC0) return c
        val d = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)
        return d.firstOrNull() ?: c
    }

    private fun adjacent(lang: KeyboardLanguage, a: Char, b: Char): Boolean {
        val pa = lang.keyPositions[a] ?: return false
        val pb = lang.keyPositions[b] ?: return false
        return abs(pa.first - pb.first) <= 1f && abs(pa.second - pb.second) <= 1.01f
    }

    /**
     * Модель опечаток. Все цены — в «натах» (−ln вероятности), как в Gboard: цена слова = цена ошибок пальца
     * (по геометрии касаний) + редкость слова − контекст. Слово из словаря сравнивается с тем, что набрано,
     * на одной шкале, поэтому порог «исправлять или нет» один и понятный. Числа подобраны на проверке
     * app/src/test (AutocorrectEval): тысячи слов, «напечатанных» с разбросом касаний живого пальца.
     */
    internal object Typo {
        /** Разброс касаний вокруг центра клавиши — в долях её ширины и высоты. */
        @JvmField var sigmaX = 0.33f
        @JvmField var sigmaY = 0.25f
        @JvmField var subFar = 9.4f
        @JvmField var subNear = 2.5f
        @JvmField var subSound = 4.0f
        @JvmField var subAccent = 0.9f
        @JvmField var subMin = 0.25f
        @JvmField var del = 6.0f
        @JvmField var delDouble = 3.4f
        @JvmField var delNeighbor = 4.4f
        @JvmField var ins = 3.5f
        @JvmField var insDouble = 2.0f
        @JvmField var insSoft = 3.0f
        /** Пропущенный апостроф («dont» → «don't») — FUTO считает это точным совпадением, не опечаткой. */
        @JvmField var insApostrophe = 0.1f
        @JvmField var swap = 2.7f
        /** Вес редкости слова: ln(1 + место в частотном списке / lmK). */
        @JvmField var lmScale = 1.12f
        @JvmField var lmK = 20f
        /** Цена «набранное — не опечатка, а незнакомое слово»: базовая и за каждую букву после четвёртой. */
        @JvmField var keepNormal = 9.45f
        @JvmField var keepSafe = 7.8f
        @JvmField var keepPerChar = 0.58f
        /** Два варианта ближе этого — в осторожном режиме не угадываем. */
        @JvmField var ambiguousSafe = 1.0f
        /** Слово из словаря исправляется, только если вариант вероятнее на столько. */
        @JvmField var knownMargin = 3.0f
        @JvmField var knownMinRank = 4000
        @JvmField var split = 6.0f
        /** Бонус слову из языковой модели: ctxWeight · (ctxCap + ln P(слово | предыдущее)). */
        @JvmField var ctxWeight = 0.95f
        @JvmField var ctxCap = 6.25f
        /** Известное слово меняется по контексту, только если у соседнего варианта -ln P не больше этого. */
        @JvmField var realWordMaxCost = 2.0f
        /** ...и правка стоит не больше этого: один промах по соседней клавише. */
        @JvmField var realWordMaxEdit = 2.5f
        /** Слова частотнее этого места (предлоги, союзы) по контексту не меняются. */
        @JvmField var realWordMinRank = 300
        /** Сила контекста в продолжениях по префиксу. */
        @JvmField var ctxCompletion = 2.9f
        /** Исправление в другое слово может быть на столько менее вероятным, чем лучшее продолжение набранного. */
        @JvmField var prefixSlack = 0.5f
        /** Два возможных дописывания ближе этого — не дописываем за человека. */
        @JvmField var extAmbiguous = 1.2f
        /** Дописывание с опечаткой: предел цены опечатки, надбавка к оценке и перевес, нужный против точного продолжения. */
        @JvmField var fuzzyMaxEdit = 6.5f
        @JvmField var fuzzyExtra = 0.5f
        @JvmField var fuzzyMargin = 1.0f
        /** Сколько самых частых слов с набранным началом сравниваются по контексту. */
        @JvmField var completionPool = 48
    }

    /** −ln P(касание | клавиша target) с точностью до константы: касание по клавише typed со смещением touch. */
    private fun touchCost(lang: KeyboardLanguage, typed: Char, touch: KeyTouch, target: Char): Float {
        val p = lang.keyPositions[typed] ?: return Float.MAX_VALUE
        val q = lang.keyPositions[target] ?: return Float.MAX_VALUE
        val dx = (p.second + touch.dx - q.second) / Typo.sigmaX
        val dy = (p.first + touch.dy - q.first) / Typo.sigmaY
        return 0.5f * (dx * dx + dy * dy)
    }

    /**
     * Буквы, которые путают на слух, а не пальцем: «спосибо», «сигодня», «дила».
     * Такие ошибки — самые частые в русском, поэтому стоят дешевле промаха по далёкой клавише.
     */
    private val SOUND_ALIKE: Set<String> = buildSet {
        val ru = listOf("ао", "еи", "ея", "иы", "еэ", "юу", "ёо", "шщ", "ьъ", "зс", "дт", "бп", "вф", "гк", "жш", "цс", "ия")
        val latin = listOf("ae", "ei", "io", "ou", "ua", "ai", "eo", "yi", "ck", "cs", "sz", "sc")
        for (p in ru + latin) {
            add(p)
            add(p.reversed())
        }
    }

    private fun soundAlike(a: Char, b: Char) = "$a$b" in SOUND_ALIKE

    /** Мягкие буквы, которые чаще всего пропускают при быстром наборе. */
    private fun softLetter(c: Char) = c == 'ь' || c == 'ъ' || c == 'й' || isApostrophe(c) || c == '-'

    /**
     * Цена того, что вместо b нажали a. Если известно, куда попал палец, решает геометрия: касание у границы
     * «а» и «о» делает замену почти бесплатной, удар точно в центр «а» — дорогой.
     */
    private fun subCost(lang: KeyboardLanguage, a: Char, b: Char, touch: KeyTouch?): Float {
        if (a == b) return 0f
        if (isApostrophe(a) && isApostrophe(b)) return 0f
        if (baseLetter(a) == baseLetter(b)) return Typo.subAccent
        val sound = if (soundAlike(a, b)) Typo.subSound else Typo.subFar
        if (touch != null && lang.keyPositions.containsKey(a) && lang.keyPositions.containsKey(b)) {
            val spatial = touchCost(lang, a, touch, b) - touchCost(lang, a, touch, a)
            return min(sound, spatial.coerceIn(Typo.subMin, Typo.subFar))
        }
        return min(sound, if (adjacent(lang, a, b)) Typo.subNear else Typo.subFar)
    }

    /** Цена превращения набранного typed в слово dict (взвешенное расстояние Дамерау–Левенштейна), выход после limit. */
    private fun editCost(lang: KeyboardLanguage, typed: String, dict: String, limit: Float, touches: List<KeyTouch?>?): Float {
        val n = typed.length
        val m = dict.length
        if (n > 30 || m > 30) return Float.MAX_VALUE
        var prev2 = FloatArray(m + 1)
        var prev = FloatArray(m + 1)
        // пропущенная буква: удвоенную («класный» → «классный») и мягкий знак пропускают чаще всего;
        // апостроф в слове словаря пропускают почти всегда («dont», «youve») — он почти бесплатен
        val insCost = FloatArray(m + 1)
        for (j in 1..m) {
            val b = dict[j - 1]
            insCost[j] = when {
                b == '\'' || b == '’' -> Typo.insApostrophe
                j >= 2 && dict[j - 2] == b -> Typo.insDouble
                softLetter(b) -> Typo.insSoft
                else -> Typo.ins
            }
            prev[j] = prev[j - 1] + insCost[j]
        }
        var cur = FloatArray(m + 1)
        // перестановка смотрит на два ряда назад — выходим, только если оба ряда уже дороже лимита
        var prevMin = 0f
        for (i in 1..n) {
            val a = typed[i - 1]
            val touch = touches?.getOrNull(i - 1)
            // лишняя буква: дешевле, если это дубль или соседняя клавиша (задели две сразу)
            val delCost = when {
                i >= 2 && typed[i - 2] == a -> Typo.delDouble
                (i >= 2 && adjacent(lang, typed[i - 2], a)) || (i < n && adjacent(lang, typed[i], a)) -> Typo.delNeighbor
                else -> Typo.del
            }
            cur[0] = prev[0] + delCost
            var rowMin = cur[0]
            for (j in 1..m) {
                val b = dict[j - 1]
                var v = min(
                    prev[j - 1] + subCost(lang, a, b, touch),
                    min(prev[j] + delCost, cur[j - 1] + insCost[j])
                )
                if (i >= 2 && j >= 2 && a == dict[j - 2] && typed[i - 2] == b) v = min(v, prev2[j - 2] + Typo.swap)
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > limit && prevMin > limit) return Float.MAX_VALUE
            prevMin = rowMin
            val t = prev2; prev2 = prev; prev = cur; cur = t
        }
        return prev[m]
    }

    /** UK spellings get a small ranking advantage; valid US spellings remain accepted as typed. */
    private val enGbSpellings = mapOf(
        "color" to "colour", "colors" to "colours", "colorful" to "colourful", "colorless" to "colourless",
        "colored" to "coloured", "coloring" to "colouring", "center" to "centre", "centers" to "centres",
        "centered" to "centred", "favorite" to "favourite", "favorites" to "favourites",
        "organize" to "organise", "organizes" to "organises", "organized" to "organised",
        "organizing" to "organising", "organization" to "organisation", "organizations" to "organisations",
        "realize" to "realise", "realizes" to "realises", "realized" to "realised", "realizing" to "realising",
        "analyze" to "analyse", "analyzes" to "analyses", "analyzed" to "analysed", "analyzing" to "analysing",
        "defense" to "defence", "offense" to "offence", "gray" to "grey"
    )

    private fun regionalBias(lang: KeyboardLanguage, word: String): Float = when {
        lang.id != "en-gb" -> 0f
        word in enGbSpellings -> 0.9f
        word in enGbSpellings.values -> -0.2f
        else -> 0f
    }

    private fun regionalAlternative(word: String, lang: KeyboardLanguage): String? =
        if (lang.id == "en-gb") enGbSpellings[word] else null

    /** Редкость слова: −ln частоты по закону Ципфа, с точностью до константы. */
    private fun freqCost(rank: Int): Float = Typo.lmScale * kotlin.math.ln(1f + rank / Typo.lmK)

    /** Бонус за то, что слово часто идёт после предыдущего («доброе» → «утро») или пары слов («how are» → «you»). */
    private fun contextBonus(lang: KeyboardLanguage, prev: String, w: String): Float {
        if (prev.isEmpty()) return 0f
        var bonus = 0f
        val n = userBigrams["${lang.id}:$prev|$w"] ?: 0
        if (n > 0) bonus += min(2.6f, 0.95f + 0.6f * kotlin.math.ln(1f + n))
        val p2 = prev2Local.get().orEmpty()
        if (p2.isNotEmpty()) {
            val tn = userTrigrams["${lang.id}:$p2|$prev|$w"] ?: 0
            if (tn > 0) bonus += min(3.4f, 1.4f + 0.8f * kotlin.math.ln(1f + tn))
        }
        val curatedTri = if (p2.isNotEmpty()) when (lang.baseId) {
            "ru" -> ruTrigrams["$p2|$prev"]
            "en" -> enTrigrams["$p2|$prev"]
            else -> null
        } else null
        val triIdx = curatedTri?.indexOf(w) ?: -1
        if (triIdx >= 0) bonus += (2.3f - triIdx * 0.25f).coerceAtLeast(1.1f)
        val builtin = when (lang.baseId) {
            "ru" -> ruBigrams[prev]
            "en" -> enBigrams[prev]
            else -> null
        }
        val biIdx = builtin?.indexOf(w) ?: -1
        if (biIdx >= 0) bonus += (1.55f - biIdx * 0.14f).coerceAtLeast(0.75f)
        val d = dicts[lang.dict ?: lang.id]
        val biCost = d?.bigrams?.cost(prev, w) ?: -1f
        val triCost = if (p2.isNotEmpty()) d?.trigrams?.cost("$p2|$prev", w) ?: -1f else -1f
        val biBonus = if (biCost >= 0f) (Typo.ctxWeight * (Typo.ctxCap - biCost)).coerceAtLeast(0.2f) else 0f
        val triBonus = if (triCost >= 0f) (Typo.ctxWeight * 1.32f * (Typo.ctxCap - triCost)).coerceAtLeast(0.35f) else 0f
        bonus += when {
            triBonus > 0f && biBonus > 0f -> 0.72f * triBonus + 0.28f * biBonus + 0.25f
            triBonus > 0f -> triBonus
            else -> biBonus
        }
        return bonus
    }

    private val nextCache = object : LinkedHashMap<String, Map<Char, Float>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<Char, Float>>?) = size > 96
    }

    fun cachedNextLetters(lang: KeyboardLanguage, prefix: String): Map<Char, Float>? =
        synchronized(nextCache) { nextCache["${lang.id}:${prefix.lowercase()}"] }

    /**
     * ln P(следующая буква | начало слова) по частотному словарю и вашим словам — для динамических зон клавиш.
     * Пусто — такого начала в словаре нет (имя, сленг): тогда зоны ничего не сдвигают.
     */
    fun nextLetters(lang: KeyboardLanguage, prefix: String, checkActive: (() -> Unit)? = null): Map<Char, Float> {
        val p = prefix.lowercase()
        val key = "${lang.id}:$p"
        cachedNextLetters(lang, p)?.let { return it }
        val d = dictFor(lang)
        if (d == null || d.size < 3000) return emptyMap()
        val weights = HashMap<Char, Float>()
        var lo = 0
        var hi = d.sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (d.sorted[mid] < p) lo = mid + 1 else hi = mid
        }
        var i = lo
        while (i < d.sorted.size && d.sorted[i].startsWith(p)) {
            if (i and 255 == 0) checkActive?.invoke()
            val w = d.sorted[i]
            if (w.length > p.length) {
                val r = d.rank[w] ?: Int.MAX_VALUE / 2
                val c = w[p.length]
                // апостроф/дефис — не клавиша: в динамические зоны они попасть не должны
                if (c.isLetter()) weights[c] = (weights[c] ?: 0f) + 1f / (r + 30f)
            }
            i++
        }
        val prefixKey = "${lang.id}:$p"
        var checked = 0
        for ((k, n) in userWords) {
            if (checked++ and 255 == 0) checkActive?.invoke()
            if (n < LEARNED || k.length <= prefixKey.length || !k.startsWith(prefixKey)) continue
            val c = k[prefixKey.length]
            weights[c] = (weights[c] ?: 0f) + 0.01f * n
        }
        val total = weights.values.sum()
        val out = if (total <= 0f) emptyMap() else weights.mapValues { (_, v) -> kotlin.math.ln(v / total) }
        checkActive?.invoke()
        synchronized(nextCache) { nextCache[key] = out }
        return out
    }

    /** Бонус слову свайпа за предыдущее слово («доброе» → «утро»). */
    fun glideContext(lang: KeyboardLanguage, previous: String): (String) -> Float {
        val p = previous.trim().lowercase()
        return { w -> if (p.isEmpty()) 0f else contextBonus(lang, p, w) }
    }

    /** Свои слова: набранное много раз дешевле. */
    private fun userBonus(lang: KeyboardLanguage, w: String): Float = 0.8f * kotlin.math.ln(1f + userCount(lang, w))

    private class Candidate(val word: String, val cost: Float, val score: Float, val rank: Int)

    /** Расчёт для устаревшего набора прерывается: пока считали, пользователь уже нажал следующую букву. */
    private class Cancelled : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    private val cancelCheck = ThreadLocal<(() -> Boolean)?>()
    /** Слово перед предыдущим (для троек) — на время одного predict. */
    private val prev2Local = ThreadLocal<String>()

    private fun checkCancelled() {
        if (cancelCheck.get()?.invoke() == true) throw Cancelled()
    }

    /** Collapses runs of 2+ identical characters ("hellooo" -> "hello", "thhhhe" -> "the") for high-speed burst recovery. */
    private fun collapseRepeats(s: String): String {
        if (s.length < 3) return s
        val sb = StringBuilder(s.length)
        var prev = '\u0000'
        for (c in s) {
            if (c != prev) {
                sb.append(c)
                prev = c
            }
        }
        return sb.toString()
    }

    /** Space-bar-adjacent bottom-row letters commonly hit as a stray character instead of Space ("donyou" -> "do you"). */
    private fun isSpaceAdjacentKey(lang: KeyboardLanguage, c: Char): Boolean = when (lang.baseId) {
        "ru" -> c in "итбьм"
        else -> c in "bvnmc"
    }

    /** Ближайшие слова словаря к набранному: score = цена ошибок + редкость − контекст (меньше — вероятнее). */
    private fun nearWords(
        lower: String,
        lang: KeyboardLanguage,
        maxCost: Float,
        limit: Int = 4,
        prev: String = "",
        touches: List<KeyTouch?>? = null
    ): List<Candidate> {
        val d = dictFor(lang) ?: return emptyList()
        val maxLenDiff = if (lower.length <= 4) 1 else 2
        val p = prev.trim().lowercase()
        val best = ArrayList<Candidate>()
        checkCancelled()
        // кандидаты из индекса SymSpell; «ё» ищем и как «е»
        val idx = HashSet<Int>()
        d.similar(lower, idx)
        val plain = lower.map(::baseLetter).joinToString("")
        if (plain != lower) d.similar(plain, idx)
        // High-speed burst recovery: collapse doubled/tripled stray letters ("pleasse", "hellooo")
        val collapsed = collapseRepeats(lower)
        if (collapsed != lower && collapsed.length >= 2) {
            d.similar(collapsed, idx)
        }
        // две ошибки пальцем («скпзатб» → «сказать») индекс с одной удалённой буквой не находит:
        // ищем ещё от вариантов набранного, где одна буква заменена правдоподобной соседней
        if (lower.length >= 3) {
            val chars = lower.toCharArray()
            for (i in chars.indices) {
                val a = chars[i]
                for (c in plausibleKeys(lang, a, touches?.getOrNull(i))) {
                    chars[i] = c
                    d.similarNear(String(chars), idx)
                }
                chars[i] = a
            }
        }
        checkCancelled()
        for (i in idx) {
            val w = d.words[i]
            if (abs(w.length - lower.length) > maxLenDiff || w == lower || isBlocked(lang, w)) continue
            val cost = editCost(lang, lower, w, maxCost, touches)
            if (cost > maxCost) continue
            val score = cost + freqCost(i) + regionalBias(lang, w) - userBonus(lang, w) - contextBonus(lang, p, w)
            best += Candidate(w, cost, score, i)
        }
        // Stronger fallback pass for high-speed or near-nonsense bursts: relax length/cost window using edit distance + proximity + context
        if (best.isEmpty() && lower.length >= 4 && idx.isNotEmpty()) {
            val fallbackLimit = maxCost * 1.35f + 2.0f
            val fallbackLenDiff = maxLenDiff + 1
            for (i in idx) {
                val w = d.words[i]
                if (abs(w.length - lower.length) > fallbackLenDiff || w == lower || isBlocked(lang, w)) continue
                val cost = editCost(lang, lower, w, fallbackLimit, touches)
                if (cost > fallbackLimit) continue
                val score = cost + freqCost(i) + regionalBias(lang, w) - userBonus(lang, w) - contextBonus(lang, p, w)
                best += Candidate(w, cost, score, i)
            }
        }
        best.sortBy { it.score }
        return best.distinctBy { it.word }.take(limit)
    }

    /** Клавиши, которые палец мог иметь в виду вместо нажатой a: соседние (по касанию — только близкие) и похожие на слух. */
    private fun plausibleKeys(lang: KeyboardLanguage, a: Char, touch: KeyTouch?): List<Char> {
        val out = ArrayList<Char>(6)
        for (c in lang.keyPositions.keys) {
            if (c == a || !c.isLetter()) continue
            val ok = if (adjacent(lang, a, c)) {
                touch == null || touchCost(lang, a, touch, c) - touchCost(lang, a, touch, a) < 5f
            } else soundAlike(a, c)
            if (ok) out += c
        }
        return out
    }

    /** Однобуквенные слова, которые можно отделить пропущенным пробелом. */
    private fun singleLetterWord(lang: KeyboardLanguage, s: String): Boolean = when (lang.baseId) {
        "ru" -> s in RU_SINGLE
        "en" -> s == "a" || s == "i"
        else -> false
    }

    private val RU_SINGLE = setOf("в", "с", "и", "к", "у", "я", "а", "о")

    /** Пропущенный пробел: «приветкак» → «привет как», «вкино» → «в кино», «donyou» → «do you». Возвращает пару и её цену. */
    private fun splitWords(lower: String, lang: KeyboardLanguage, normal: Boolean): Pair<String, Float>? {
        if (lower.length < (if (normal) 5 else 6)) return null
        val d = dictFor(lang) ?: return null
        // обе части — частые слова: иначе «вкусняшка» превращается в «вкус няшка»
        val maxRank = if (normal) 15_000 else 5_000
        var bestText: String? = null
        var bestScore = Float.MAX_VALUE
        for (k in 1 until lower.length) {
            val l = lower.substring(0, k)
            val r = lower.substring(k)
            if (l.length == 1 && !singleLetterWord(lang, l)) continue
            if (r.length == 1 && !singleLetterWord(lang, r)) continue
            val rl = d.rank[l]?.takeIf { it <= maxRank } ?: continue
            val rr = d.rank[r]?.takeIf { it <= maxRank } ?: continue
            val score = Typo.split + freqCost(rl) + freqCost(rr) - contextBonus(lang, l, r)
            if (score < bestScore) {
                bestScore = score
                bestText = "$l $r"
            }
        }
        // Stray space-bar-adjacent letter between two frequent words: "donyou" -> "do you", "howbare" -> "how are"
        val strayMaxRank = if (normal) 4_000 else 1_500
        if (lower.length >= 5) {
            for (k in 1 until lower.length - 1) {
                if (!isSpaceAdjacentKey(lang, lower[k])) continue
                val l = lower.substring(0, k)
                val r = lower.substring(k + 1)
                if (l.length == 1 && !singleLetterWord(lang, l)) continue
                if (r.length == 1 && !singleLetterWord(lang, r)) continue
                val rl = d.rank[l]?.takeIf { it <= strayMaxRank } ?: continue
                val rr = d.rank[r]?.takeIf { it <= strayMaxRank } ?: continue
                val ctx = contextBonus(lang, l, r)
                // Require either a real bigram/context signal or two very frequent words so normal words aren't split
                if (ctx <= 0f && (rl > 800 || rr > 800)) continue
                val score = Typo.split + 0.9f + freqCost(rl) + freqCost(rr) - ctx
                if (score < bestScore) {
                    bestScore = score
                    bestText = "$l $r"
                }
            }
        }
        val text = bestText ?: return null
        return text to bestScore
    }

    /**
     * Насколько вероятно, что набранное — начало слова, которое ещё не дописали: оценка лучшего продолжения
     * (редкость − контекст, как у исправлений; меньше — вероятнее). Нет продолжений — Float.MAX_VALUE.
     */
    private fun unfinishedScore(lower: String, lang: KeyboardLanguage, prev: String): Float {
        val d = dictFor(lang) ?: return Float.MAX_VALUE
        var i = lowerBound(d.sorted, lower)
        var seen = 0
        // три самых частых продолжения: контекст считаем только для них
        val top = arrayOfNulls<String>(3)
        val ranks = intArrayOf(Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)
        while (i < d.sorted.size && seen < 400) {
            val w = d.sorted[i++]
            if (!w.startsWith(lower)) break
            seen++
            if (w.length == lower.length) continue
            val r = d.rank[w] ?: continue
            var k = 2
            if (r >= ranks[k]) continue
            while (k > 0 && r < ranks[k - 1]) { ranks[k] = ranks[k - 1]; top[k] = top[k - 1]; k-- }
            ranks[k] = r; top[k] = w
        }
        var best = Float.MAX_VALUE
        for (k in 0..2) {
            val w = top[k] ?: continue
            best = min(best, freqCost(ranks[k]) - userBonus(lang, w) - contextBonus(lang, prev, w))
        }
        // продолжение, обычное именно после предыдущего слова, даже если само слово не из частых
        if (prev.isNotEmpty()) d.bigrams?.next(prev)?.forEach { w ->
            if (w.length > lower.length && w.startsWith(lower)) {
                val r = d.rankOf(w).takeIf { it >= 0 } ?: 100_000
                best = min(best, freqCost(r) - userBonus(lang, w) - contextBonus(lang, prev, w))
            }
        }
        return best
    }

    private fun lowerBound(sorted: Array<String>, key: String): Int {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid] < key) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * Дописывание с опечаткой в уже набранной части: «сигод» → «сегодня», «прмв» → «привет», «освабод» → «освободить».
     * Перебираются правдоподобные варианты набранного (соседняя или похожая на слух буква, перестановка, лишняя и
     * пропущенная буква), и для каждого берутся самые частые слова с таким началом. Точные продолжения сюда не входят.
     */
    private fun fuzzyCompletions(lower: String, lang: KeyboardLanguage, prev: String, touches: List<KeyTouch?>?, limit: Int): List<Candidate> {
        val d = dictFor(lang) ?: return emptyList()
        val n = lower.length
        if (n < 3 || n > 16 || lower.any { !it.isLetter() }) return emptyList()
        checkCancelled()
        val variants = LinkedHashSet<String>()
        val chars = lower.toCharArray()
        for (i in chars.indices) {
            val a = chars[i]
            for (c in plausibleKeys(lang, a, touches?.getOrNull(i))) {
                chars[i] = c
                variants += String(chars)
            }
            chars[i] = a
        }
        for (i in 0 until n - 1) if (chars[i] != chars[i + 1]) {
            val t = chars[i]; chars[i] = chars[i + 1]; chars[i + 1] = t
            variants += String(chars)
            chars[i + 1] = chars[i]; chars[i] = t
        }
        if (n >= 4) {
            for (i in 0 until n) variants += lower.removeRange(i, i + 1)
            val letters = lang.keyPositions.keys.filter { it.isLetter() }
            for (i in 1 until n) for (c in letters) variants += lower.substring(0, i) + c + lower.substring(i)
        }
        variants.remove(lower)
        val best = HashMap<String, Candidate>()
        val maxCost = Typo.fuzzyMaxEdit
        for (v in variants) {
            var i = lowerBound(d.sorted, v)
            if (i >= d.sorted.size || !d.sorted[i].startsWith(v)) continue
            // два самых частых слова с таким началом
            var w1: String? = null; var r1 = Int.MAX_VALUE
            var w2: String? = null; var r2 = Int.MAX_VALUE
            var seen = 0
            while (i < d.sorted.size && seen < 400) {
                val w = d.sorted[i++]
                if (!w.startsWith(v)) break
                seen++
                if (w.startsWith(lower)) continue
                val r = d.rank[w] ?: continue
                if (r < r1) { w2 = w1; r2 = r1; w1 = w; r1 = r } else if (r < r2) { w2 = w; r2 = r }
            }
            if (w1 == null) continue
            val cost = editCost(lang, lower, v, maxCost, touches)
            if (cost > maxCost) continue
            for ((w, r) in listOf(w1 to r1, w2 to r2)) {
                if (w == null) continue
                val score = cost + Typo.fuzzyExtra + freqCost(r) + regionalBias(lang, w) - userBonus(lang, w) - contextBonus(lang, prev, w)
                val old = best[w]
                if (old == null || score < old.score) best[w] = Candidate(w, cost, score, r)
            }
        }
        checkCancelled()
        return best.values.sortedBy { it.score }.take(limit)
    }

    /** Цена того, что набранное — не опечатка, а слово, которого нет в словаре (имя, сленг, новое слово). */
    private fun keepCost(len: Int, normal: Boolean): Float =
        (if (normal) Typo.keepNormal else Typo.keepSafe) + Typo.keepPerChar * max(0, len - 4)

    /**
     * Heuristic detector for garbled or gibberish English tokens (missing vowels, long consonant runs,
     * tripled/repeated character bursts, or near-nonsense slips) so aggressive recovery can kick in.
     */
    private fun isGibberishOrSevereTypo(lower: String, lang: KeyboardLanguage): Boolean {
        if (lower.length < 3) return false
        val letters = lower.filter { it.isLetter() }
        if (letters.length < 3) return false
        // Repeated-letter bursts (e.g. "hellooo", "plss", "aaab")
        if (collapseRepeats(letters) != letters && letters.length >= 4) {
            var run = 1
            for (i in 1 until letters.length) {
                run = if (letters[i] == letters[i - 1]) run + 1 else 1
                if (run >= 3) return true
            }
        }
        if (lang.baseId == "en") {
            val vowels = "aeiouy"
            val vowelCount = letters.count { it in vowels }
            if (vowelCount == 0 && letters.length >= 4) return true
            var consRun = 0
            for (ch in letters) {
                consRun = if (ch in vowels) 0 else consRun + 1
                if (consRun >= 4) return true
            }
        }
        return false
    }

    /**
     * Автоисправление незнакомого слова: лучший вариант по сумме «цена опечатки + редкость − контекст»,
     * если он вероятнее, чем «это не опечатка, а незнакомое слово». Касания учитываются — промах у края
     * клавиши исправляется уверенно, а точное попадание почти никогда.
     */
    private fun correctionLower(
        lower: String,
        lang: KeyboardLanguage,
        strength: String,
        prev: String,
        touches: List<KeyTouch?>?
    ): String? {
        if (lower.length < 2 || lower.any { !it.isLetter() && !isApostrophe(it) && it != '-' }) return null
        if (!lang.autoCorrect || !hasDictionary(lang)) return null
        val normLower = normalizeApostrophe(lower)
        val hasApostrophe = normLower.indexOf('\'') >= 0
        val strippedTyped = if (hasApostrophe) stripApostrophes(normLower) else ""
        val normal = strength == "NORMAL"
        val hasTouch = touches?.any { it != null } == true
        val len = normLower.length
        // короткие слова часто сленг и сокращения («спс», «оч»): без данных о касаниях их не трогаем
        if (len == 2 && (!normal || !hasTouch)) return null
        if (len == 3 && !normal && !hasTouch) return null
        var keep = keepCost(len, normal)
        // двухбуквенное — только явный промах мимо очень частого слова («мв» → «мы»)
        if (len == 2) keep -= 3.5f
        // набранное — начало частого слова («сег…одня», «пом…ощь»): скорее слово не дописали или сократили, чем
        // промахнулись мимо другого («все», «по»). Такое исправление должно быть намного убедительнее обычного
        // Исправление в другое слово должно быть не менее вероятным, чем лучшее продолжение набранного
        val unfinished = unfinishedScore(normLower, lang, prev).let { if (it == Float.MAX_VALUE) it else it + Typo.prefixSlack }
        val all = nearWords(normLower, lang, keep + 1f, 4, prev, touches)
            .filter { cand ->
                if (len == 2 && !(cand.word.length == 2 && cand.rank < 400)) return@filter false
                // Never autocorrect a word typed with an apostrophe into its apostrophe-less form (e.g. Muhammad's -> Muhammads, we'd -> wed)
                if (hasApostrophe && !cand.word.any(::isApostrophe) && stripApostrophes(cand.word) == strippedTyped) return@filter false
                true
            }
        val cands = all.filter { it.word.startsWith(normLower) || it.score <= unfinished }
        val best = cands.firstOrNull()
        val split = if (hasApostrophe) null else splitWords(normLower, lang, normal)
        if (split != null && split.second <= min(keep, unfinished) && (best == null || split.second < best.score)) return split.first
        if (best == null || best.score > keep) {
            // Aggressive rubbish / gibberish recovery in NORMAL mode: when an unknown token looks
            // garbled (no vowels, long consonant cluster, repeat bursts, or extreme typo), recover
            // the closest valid word or split phrase on spacebar instead of leaving raw rubbish.
            if (normal && len >= 3 && !isPersonal(lang, normLower) && !learned(lang, normLower)) {
                val gibberish = isGibberishOrSevereTypo(normLower, lang)
                val recoveryBudget = keep + if (gibberish) 4.5f else 2.2f
                val recoveryBest = nearWords(normLower, lang, recoveryBudget, 2, prev, touches)
                    .firstOrNull { cand ->
                        !(hasApostrophe && !cand.word.any(::isApostrophe) && stripApostrophes(cand.word) == strippedTyped)
                    }
                if (recoveryBest != null && (gibberish || recoveryBest.score <= keep + 1.5f)) {
                    confident[uKey(lang, normLower)] = true
                    return recoveryBest.word
                }
                if (split != null && gibberish) {
                    confident[uKey(lang, normLower)] = true
                    return split.first
                }
            }
            return null
        }
        // дописывание наугад: «зна» может быть и «знаю», и «знал», и «знак» — не выбираем за человека
        if (best.word.startsWith(normLower) && cands.any { it !== best && it.word.startsWith(normLower) && it.score - best.score < Typo.extAmbiguous }) return null
        val second = cands.getOrNull(1)
        // в осторожном режиме два почти равных варианта — не угадываем
        if (!normal && second != null && second.score - best.score < Typo.ambiguousSafe) return null
        // уверенное исправление — его не отменяет системная проверка
        confident[uKey(lang, normLower)] = keep - best.score >= 3f && (second == null || second.score - best.score >= 1.5f)
        return best.word
    }

    /**
     * Слово есть в словаре, но редкое, а палец явно промахнулся мимо частого соседа («люби» в центре «д»).
     * Срабатывает только при данных о касаниях и только если вы сами это слово никогда не набирали.
     */
    private fun rareWordFix(
        lower: String,
        lang: KeyboardLanguage,
        strength: String,
        prev: String,
        touches: List<KeyTouch?>?
    ): String? {
        if (touches == null || touches.none { it != null } || lower.length < 3) return null
        if (!lang.autoCorrect || !hasDictionary(lang) || userCount(lang, lower) > 0 || isPersonal(lang, lower)) return null
        if (lower.any { !it.isLetter() }) return null
        val d = dictFor(lang) ?: return null
        val r = d.rankOf(lower).takeIf { it >= 0 } ?: return null
        val normal = strength == "NORMAL"
        if (r < (if (normal) Typo.knownMinRank else Typo.knownMinRank * 2)) return null
        val margin = if (normal) Typo.knownMargin else Typo.knownMargin + 1.5f
        val keep = freqCost(r) - contextBonus(lang, prev, lower)
        val best = nearWords(lower, lang, keep - margin, 2, prev, touches).firstOrNull() ?: return null
        return if (keep - best.score >= margin) best.word else null
    }

    /**
     * Одна буква, которая словом не бывает («т» между словами): палец промахнулся мимо соседней «и».
     * Только активный режим и только если касание было у границы с этой буквой.
     */
    private fun singleLetterFix(clean: String, lang: KeyboardLanguage, strength: String, touch: KeyTouch?): String? {
        if (strength != "NORMAL" || touch == null || !lang.autoCorrect || !hasDictionary(lang)) return null
        val c = clean[0]
        val lower = c.lowercaseChar()
        if (!lower.isLetter() || singleLetterWord(lang, lower.toString())) return null
        if (isRejected(uKey(lang, lower.toString()))) return null
        val singles = when (lang.baseId) {
            "ru" -> RU_SINGLE.map { it[0] }
            "en" -> listOf('a', 'i')
            else -> return null
        }
        val best = singles.minByOrNull { subCost(lang, lower, it, touch) } ?: return null
        if (subCost(lang, lower, best, touch) > 2.5f) return null
        return if (c.isUpperCase() || (lang.baseId == "en" && best == 'i')) best.uppercase() else best.toString()
    }

    /** Исправление из таблицы частых ошибок (встроенной и из словаря языка). */
    private val EN_PLURAL_PEOPLES_MODIFIERS = setOf(
        "indigenous", "native", "many", "different", "ancient", "other", "diverse", "various",
        "several", "multiple", "local", "tribal", "nomadic", "ethnic", "all", "these", "those",
        "both", "two", "three", "world", "allied", "conquered", "neighboring", "neighbouring"
    )

    private fun contextualPossessiveFix(lang: KeyboardLanguage, lower: String, prev: String): String? {
        if (lang.baseId != "en") return null
        if (lower == "peoples" && prev !in EN_PLURAL_PEOPLES_MODIFIERS) {
            if (learned(lang, lower) || isPersonal(lang, lower)) return null
            return "people's"
        }
        return null
    }

    private fun typoFix(lang: KeyboardLanguage, lower: String, cap: Boolean = false): String? {
        val fix = when (lang.baseId) {
            "ru" -> ruTypos[lower]
            "en" -> enTypos[lower] ?: if (cap) enCasedTypos[lower] else null
            else -> null
        } ?: dictFor(lang)?.typos?.get(lower) ?: return null
        if (learned(lang, lower) || isPersonal(lang, lower)) return null
        return fix
    }

    fun autoCorrectionFor(
        word: String,
        lang: KeyboardLanguage,
        strength: String = "SAFE",
        previous: String = "",
        touches: List<KeyTouch?>? = null
    ): String? {
        val clean = word.trim()
        if (clean.length == 1) return singleLetterFix(clean, lang, strength, touches?.singleOrNull())
        if (clean.length < 2) return null
        if (clean.any { it.isDigit() }) return null
        // аббревиатуры и слова с заглавной внутри (iPhone, ООО) не трогаем
        if (clean.drop(1).any { it.isUpperCase() } && !clean.all { it.isUpperCase() }) return null
        // «кто-» или «rock'» / «rock’» — слово ещё не дописано, а не опечатка
        if (clean.last() == '-' || isApostrophe(clean.last())) return null
        val lower = clean.lowercase()
        val normLower = normalizeApostrophe(lower)
        if (isRejected(uKey(lang, lower)) || (normLower != lower && isRejected(uKey(lang, normLower)))) return null
        // Protect capitalized possessives (e.g. Muhammad's, Sarah’s) from being stripped or overwritten
        if (lang.baseId == "en" && clean.first().isUpperCase() && (normLower.endsWith("'s") || (normLower.endsWith("s'") && normLower.length >= 3))) return null
        val t = touches?.takeIf { it.size == clean.length }
        val prev = previous.trim().lowercase()
        // частая ошибка написания («пожалуста», «извени») — сразу, если вы сами так не пишете
        val fix = omissionFix(normLower, lang)
            ?: contextualPossessiveFix(lang, normLower, prev)
            ?: typoFix(lang, normLower, clean.first().isUpperCase())
            ?: if (isKnown(normLower, lang)) rareWordFix(normLower, lang, strength, prev, t) ?: realWordFix(normLower, lang, strength, prev, t)
            else correctionLower(normLower, lang, strength, prev, t)
        if (fix == null || isBlocked(lang, fix)) return null
        val styled = matchApostropheStyle(fix, clean)
        return applyCase(properCase(lang, styled), clean.first().isUpperCase(), clean.length > 1 && clean.all { it.isUpperCase() })
    }

    /**
     * FUTO's "intentional omission": «dont» matches «don't» as an exact word — the apostrophe the
     * user omitted while typing is not a typo, so the correction has the strength of an exact match
     * even when the typed form is in the dictionary or was already learned («youve», «wont»).
     * A typed form that is a frequent word on its own («its», «id») stays untouched — an exact
     * match beats an omission, as in FUTO.
     */
    private fun omissionFix(lower: String, lang: KeyboardLanguage): String? {
        if (!lang.autoCorrect || !hasDictionary(lang)) return null
        val d = dictFor(lang) ?: return null
        val w = d.omissionFor(lower) ?: return null
        val typedRank = d.rankOf(lower).takeIf { it >= 0 } ?: Int.MAX_VALUE
        // частое настоящее слово («its», «well», «were») не трогаем, а форма, попавшая в словарь
        // только из «Моего словаря» («youre»), исправлению не мешает — иначе сохранённое слово
        // блокировало бы собственное исправление
        val base = d.frequentBase
        if (typedRank < 3000 && (base == null || lower in base)) return null
        val withMark = d.rankOf(w).takeIf { it >= 0 } ?: Int.MAX_VALUE
        if (typedRank != Int.MAX_VALUE && withMark > typedRank * 4) return null
        // exact-match strength: the system spellcheck (which knows «wont» as a rare word) doesn't override it
        confident[uKey(lang, lower)] = true
        return w
    }

    private fun properCase(lang: KeyboardLanguage, w: String): String {
        val lower = w.lowercase()
        // английское «i» всегда с заглавной — и само, и в сокращениях («im» → «I'm»)
        if (lang.baseId == "en" && (lower == "i" || lower.startsWith("i'") || lower.startsWith("i’"))) return w.replaceFirstChar { it.uppercase() }
        val norm = normalizeApostrophe(lower)
        val d = dictFor(lang)
        // 1. Exact stored casing from My dictionary (e.g. "Muhammad-Taha", "Ibrahim", "ChatGPT")
        d?.mine?.get(lower)?.let { return it }
        d?.mine?.get(norm)?.let { return matchApostropheStyle(it, w) }
        // 2. Learned exact user casing (e.g. names typed mid-sentence or hyphenated)
        userWordCase[uKey(lang, lower)]?.let { return it }
        userWordCase[uKey(lang, norm)]?.let { return matchApostropheStyle(it, w) }
        // 3. Possessive stems ("muhammad-taha's" -> "Muhammad-Taha's", "ibrahim's" -> "Ibrahim's")
        if (norm.endsWith("'s") && norm.length > 3) {
            val stem = norm.dropLast(2)
            val suffix = w.takeLast(2)
            val casedStem = properCase(lang, stem)
            if (casedStem != stem) return casedStem + suffix
        }
        // 4. Hyphenated multi-part words ("muhammad-taha" -> "Muhammad-Taha")
        if ('-' in lower && lower.length > 2) {
            val segs = lower.split('-')
            val cased = segs.map { seg -> if (seg.isEmpty()) seg else properCase(lang, seg) }
            val joined = cased.joinToString("-")
            if (joined != lower) return joined
        }
        if (d != null && norm in d.names) return w.replaceFirstChar { it.uppercase() }
        return w
    }

    /**
     * Слово есть в словаре, но после предыдущего не встречается, а соседнее по клавишам — обычное продолжение
     * («хочу есть», набранное как «хочу ехть» ловит и без этого; здесь — «пишу» вместо «пищу»). Модель собрана по
     * книгам, отсутствие пары ещё не значит ошибку, поэтому условия строгие: только при данных о касаниях.
     */
    private fun realWordFix(lower: String, lang: KeyboardLanguage, strength: String, prev: String, touches: List<KeyTouch?>?): String? {
        if (strength != "NORMAL" || prev.isEmpty() || lower.length < 3 || touches == null || touches.none { it != null }) return null
        if (!lang.autoCorrect || userCount(lang, lower) > 0 || isPersonal(lang, lower) || userBigrams.containsKey("${lang.id}:$prev|$lower")) return null
        val d = dictFor(lang) ?: return null
        if (d.rankOf(lower) in 0 until Typo.realWordMinRank) return null
        val p2 = prev2Local.get().orEmpty()
        val triModel = d.trigrams
        if (p2.isNotEmpty() && triModel != null) {
            val tk = "$p2|$prev"
            if (triModel.known(tk) && triModel.cost(tk, lower) < 0f) {
                for (w in triModel.next(tk)) {
                    if (w == lower || kotlin.math.abs(w.length - lower.length) > 1) continue
                    val c = triModel.cost(tk, w)
                    if (c < 0f || c > Typo.realWordMaxCost + 0.4f) break
                    if (editCost(lang, lower, w, Typo.realWordMaxEdit, touches) <= Typo.realWordMaxEdit) return w
                }
            }
        }
        val model = d.bigrams ?: return null
        if (!model.known(prev) || model.cost(prev, lower) >= 0f) return null
        for (w in model.next(prev)) {
            if (w == lower || kotlin.math.abs(w.length - lower.length) > 1) continue
            val c = model.cost(prev, w)
            if (c < 0f || c > Typo.realWordMaxCost) break // дальше варианты только менее вероятные
            if (editCost(lang, lower, w, Typo.realWordMaxEdit, touches) <= Typo.realWordMaxEdit) return w
        }
        return null
    }

    private val QWERTY_TO_RU: Map<Char, Char> = "qwertyuiopasdfghjklzxcvbnm".zip("йцукенгшщзфывапролдячсмить").toMap()
    private val RU_TO_QWERTY: Map<Char, Char> = buildMap {
        for ((k, v) in QWERTY_TO_RU) put(v, k)
    }

    /** «ghbdtn» — забыли переключить раскладку: то же самое на русской или английской, если такое слово частое. */
    private fun otherLayoutWord(lower: String, lang: KeyboardLanguage): String? {
        if (lower.length < 3) return null
        val (table, code) = when (lang.baseId) {
            "en" -> QWERTY_TO_RU to "ru"
            "ru" -> RU_TO_QWERTY to "en"
            else -> return null
        }
        val sb = StringBuilder(lower.length)
        for (c in lower) sb.append(table[c] ?: return null)
        val w = sb.toString()
        return w.takeIf { (dicts[code]?.rank?.get(it) ?: Int.MAX_VALUE) < 20_000 }
    }

    /**
     * Сводит своё исправление с ответом системной проверки (Gboard, Samsung): слово есть в её словаре — не трогаем,
     * уверенная рекомендация — берём её, иначе решает своё. Выученные, личные и отменённые слова — всегда за нами.
     */
    fun mergeSystem(word: String, own: String?, sys: SystemSpell.Result?, lang: KeyboardLanguage, strength: String): String? {
        if (sys == null || !sys.hasOpinion || !lang.autoCorrect) return own
        val clean = word.trim()
        if (clean.length < 2 || clean.last() == '-' || isApostrophe(clean.last())) return own
        if (clean.drop(1).any { it.isUpperCase() } && !clean.all { it.isUpperCase() }) return own
        val lower = clean.lowercase()
        val normLower = normalizeApostrophe(lower)
        // слово другой письменности (английское на русской раскладке) системная проверка этого языка не поймёт
        if (!lang.keyPositions.containsKey(normLower[0])) return own
        if (isRejected(uKey(lang, lower)) || isRejected(uKey(lang, normLower)) ||
            learned(lang, lower) || learned(lang, normLower) ||
            isPersonal(lang, lower) || isPersonal(lang, normLower)
        ) return own
        if (typoFix(lang, normLower, clean.first().isUpperCase()) != null) return own
        if ((systemMisses[lang.id]?.size ?: 0) >= 3) return own
        if ((systemFalsePositives[lang.id]?.size ?: 0) >= 3) return own
        if (!sys.typo) {
            if (own != null && (confident[uKey(lang, lower)] == true || confident[uKey(lang, normLower)] == true)) {
                systemMisses.getOrPut(lang.id) { ConcurrentHashMap.newKeySet() } += normLower
                return own
            }
            return null
        }
        val wordKnown = isKnown(normLower, lang)
        if (wordKnown) {
            if (own == null && (dictFor(lang)?.rankOf(normLower) ?: Int.MAX_VALUE) < 20_000) {
                systemFalsePositives.getOrPut(lang.id) { ConcurrentHashMap.newKeySet() } += normLower
            }
            return own
        }
        val firstRaw = sys.suggestions.firstOrNull { sameScript(lang, it) } ?: return own
        val hasApostrophe = normLower.indexOf('\'') >= 0
        // Do not let system spellcheck silently strip an apostrophe from a contraction or possessive
        if (hasApostrophe && !firstRaw.any(::isApostrophe) && stripApostrophes(firstRaw).equals(stripApostrophes(normLower), ignoreCase = true)) {
            return own
        }
        val first = matchApostropheStyle(firstRaw, clean)
        val cap = clean.first().isUpperCase()
        val allCaps = clean.length > 1 && clean.all { it.isUpperCase() }
        if (own != null && sys.suggestions.take(3).any { normalizeApostrophe(it).equals(normalizeApostrophe(own), ignoreCase = true) }) return own
        if (sys.recommended) return applyCase(first, cap, allCaps)
        if (own != null) return own
        // короткие слова без уверенной рекомендации не трогаем
        if (strength != "NORMAL" || normLower.length < 3) return null
        // без рекомендации первый вариант берём, только если это действительно близкая опечатка
        val limit = when {
            normLower.length <= 4 -> 4.5f
            normLower.length <= 7 -> 7f
            else -> 9.5f
        }
        return if (editCost(lang, normLower, normalizeApostrophe(first.lowercase()), limit, null) <= limit) applyCase(first, cap, allCaps) else null
    }

    // ---------------------------------------------------------------- подсказки

    /** Продолжения по префиксу: сначала ваши частые слова, затем самые частые в языке. */
    private fun completions(lower: String, lang: KeyboardLanguage, limit: Int, prev: String = ""): List<String> {
        val scored = HashMap<String, Float>()
        val prefix = "${lang.id}:$lower"
        for ((k, n) in userWords) {
            if (k.length > prefix.length && k.startsWith(prefix)) {
                val w = k.substring(lang.id.length + 1)
                if (w.any { it.isWhitespace() }) continue
                // случайно набранное один раз (часто — опечатка) в подсказки не лезет
                if (n < LEARNED && dictFor(lang)?.rank?.containsKey(w) != true) continue
                scored[w] = min(scored[w] ?: Float.MAX_VALUE, 3f - kotlin.math.ln(1f + n))
            }
        }
        val d = dictFor(lang)
        if (d != null) {
            var lo = 0
            var hi = d.sorted.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (d.sorted[mid] < lower) lo = mid + 1 else hi = mid
            }
            val top = ArrayList<Pair<String, Int>>()
            var i = lo
            while (i < d.sorted.size && d.sorted[i].startsWith(lower)) {
                val w = d.sorted[i]
                if (w.length > lower.length && w.none { it.isWhitespace() }) top += w to (d.rank[w] ?: Int.MAX_VALUE)
                i++
            }
            top.sortBy { it.second }
            for ((w, r) in top.take(max(limit * 2, Typo.completionPool))) {
                val s = kotlin.math.ln(2f + r) - 0.7f * kotlin.math.ln(1f + userCount(lang, w))
                scored[w] = min(scored[w] ?: Float.MAX_VALUE, s)
            }
            // продолжения, обычные после предыдущего слова или пары слов, — даже если само слово не из самых частых
            if (prev.isNotEmpty()) {
                val p2 = prev2Local.get().orEmpty()
                val curatedTri = if (p2.isNotEmpty()) when (lang.baseId) {
                    "ru" -> ruTrigrams["$p2|$prev"].orEmpty()
                    "en" -> enTrigrams["$p2|$prev"].orEmpty()
                    else -> emptyList()
                } else emptyList()
                val curatedBi = when (lang.baseId) {
                    "ru" -> ruBigrams[prev].orEmpty()
                    "en" -> enBigrams[prev].orEmpty()
                    else -> emptyList()
                }
                val after = buildList {
                    addAll(curatedTri)
                    if (p2.isNotEmpty()) addAll(d.trigrams?.next("$p2|$prev").orEmpty())
                    addAll(curatedBi)
                    addAll(d.bigrams?.next(prev).orEmpty())
                }
                for (w in after) {
                    if (w.length > lower.length && w.startsWith(lower)) {
                        scored.putIfAbsent(w, kotlin.math.ln(2f + (d.rankOf(w).takeIf { it >= 0 } ?: 100_000)))
                    }
                }
            }
            // частых продолжений не хватило — редкие формы: «респонд…» → «респондентов»
            if (scored.size < limit && lower.length >= 3) {
                d.rare?.completions(lower, limit)?.forEach { (w, r) ->
                    val s = kotlin.math.ln(2f + r) - 0.7f * kotlin.math.ln(1f + userCount(lang, w))
                    scored[w] = min(scored[w] ?: Float.MAX_VALUE, s)
                }
            }
        }
        if (prev.isNotEmpty()) for (e in scored.entries) e.setValue(e.value - Typo.ctxCompletion * contextBonus(lang, prev, e.key))
        for (e in scored.entries) e.setValue(e.value + regionalBias(lang, e.key))
        return scored.entries
            .filter { !isBlocked(lang, it.key) }
            .sortedBy { it.value }
            .take(limit)
            .map { properCase(lang, it.key) }
    }

    fun predict(
        word: String,
        previous: String,
        undo: UndoAutoCorrectState?,
        lang: KeyboardLanguage,
        capitalizeNext: Boolean,
        strength: String = "SAFE",
        autoCorrect: Boolean = true,
        touches: List<KeyTouch?>? = null,
        sys: SystemSpell.Result? = null,
        wholeWord: Boolean = false,
        previous2: String = "",
        cancelled: (() -> Boolean)? = null
    ): PredictionSnapshot? {
        cancelCheck.set(cancelled)
        prev2Local.set(previous2.trim().lowercase())
        return try {
            predictInner(word, previous, undo, lang, capitalizeNext, strength, autoCorrect, touches, sys, wholeWord)
        } catch (_: Cancelled) {
            null
        } finally {
            cancelCheck.set(null)
            prev2Local.set("")
        }
    }

    private fun predictInner(
        word: String,
        previous: String,
        undo: UndoAutoCorrectState?,
        lang: KeyboardLanguage,
        capitalizeNext: Boolean,
        strength: String,
        autoCorrect: Boolean,
        touches: List<KeyTouch?>?,
        sys: SystemSpell.Result?,
        wholeWord: Boolean = false
    ): PredictionSnapshot {
        val clean = word.trim()
        if (clean.isEmpty()) return nextWords(previous, undo, lang, capitalizeNext)

        val lower = clean.lowercase()
        val normLower = normalizeApostrophe(lower)
        val allCaps = clean.length > 1 && clean.all { it.isUpperCase() }
        val cap = clean.first().isUpperCase()
        val sysOk = sys != null && sys.inDictionary && !sys.typo
        val known = isKnown(normLower, lang) || sysOk
        val own = if (autoCorrect) autoCorrectionFor(clean, lang, strength, previous, touches) else null
        val fix = if (autoCorrect) mergeSystem(clean, own, sys, lang, strength) else null
        val sysTrusted = sys != null && (systemFalsePositives[lang.id]?.size ?: 0) < 3
        // варианты системной проверки — только для неизвестного слова, когда системный спеллчекер не ошибается на частых словах
        val sysAlt = if (!known && sysTrusted && sys.typo) {
            sys.suggestions.filter { sameScript(lang, it) }
                .map { applyCase(matchApostropheStyle(it, clean), cap, allCaps) }
                .filter { it != clean && it != fix }
        } else emptyList()
        // слово уже набрано целиком (курсор поставили на него): дописывать нечего, нужны исправления
        val prevLower = previous.trim().lowercase()
        val exact = if (wholeWord && !known) emptyList() else completions(normLower, lang, 3, prevLower)
        // дописывание с опечаткой в набранной части встаёт впереди точного, только если оно заметно вероятнее
        // (у готового слова из словаря «похожие» только мешают: «или» → «ели»)
        val fuzzy = if (wholeWord || known) emptyList()
        else fuzzyCompletions(normLower, lang, prevLower, touches?.takeIf { it.size == clean.length }, 3)
        val merged = if (fuzzy.isEmpty()) exact else {
            val d = dictFor(lang)
            fun unified(w: String): Float {
                val l = w.lowercase()
                return freqCost(d?.rankOf(l)?.takeIf { it >= 0 } ?: 200_000) + regionalBias(lang, l) - userBonus(lang, l) - contextBonus(lang, prevLower, l)
            }
            val out = ArrayList<String>(3)
            var e = 0
            var f = 0
            while (out.size < 3 && (e < exact.size || f < fuzzy.size)) {
                val takeFuzzy = f < fuzzy.size && (e >= exact.size || fuzzy[f].score + Typo.fuzzyMargin < unified(exact[e]))
                val w = if (takeFuzzy) properCase(lang, fuzzy[f++].word) else exact[e++]
                if (out.none { it.equals(w, true) }) out += w
            }
            out
        }
        val comps = merged.map { applyCase(matchApostropheStyle(it, clean), cap, allCaps) }.filter { it != clean && it != fix }

        val canOfferSave = !known && clean.length >= 2 && clean.any { it.isLetter() }
        val keepLabel = if (canOfferSave) "+ $clean" else "«$clean»"
        val chips = when {
            fix != null -> listOf(
                SuggestionChipModel(keepLabel, clean, isKeepExact = true, isSaveWord = canOfferSave),
                SuggestionChipModel(fix, fix, isPrimary = true),
                (sysAlt.firstOrNull() ?: comps.firstOrNull() ?: alternativeTo(fix, lower, lang, previous, touches, cap, allCaps))
                    ?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY
            )
            sysAlt.isNotEmpty() -> listOf(
                SuggestionChipModel(sysAlt[0], sysAlt[0]),
                SuggestionChipModel(if (canOfferSave) "+ $clean" else clean, clean, isPrimary = true, isKeepExact = true, isSaveWord = canOfferSave),
                (sysAlt.getOrNull(1) ?: comps.firstOrNull())?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY
            )
            known -> {
                val regional = regionalAlternative(lower, lang)?.let { applyCase(it, cap, allCaps) }
                listOf(
                    (regional ?: comps.getOrNull(0))?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY,
                    SuggestionChipModel(clean, clean, isPrimary = true, isKeepExact = true),
                    (if (regional != null) comps.getOrNull(0) else comps.getOrNull(1))
                        ?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY
                )
            }
            comps.isNotEmpty() -> listOf(
                SuggestionChipModel(keepLabel, clean, isKeepExact = true, isSaveWord = canOfferSave),
                SuggestionChipModel(comps[0], comps[0], isPrimary = true),
                comps.getOrNull(1)?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY
            )
            else -> {
                // похожие слова — только как подсказки, без замены по пробелу
                val near = if (clean.length >= 3) nearWords(lower, lang, 9f, 2, previous, touches?.takeIf { it.size == clean.length }).map { applyCase(properCase(lang, it.word), cap, allCaps) } else emptyList()
                listOf(
                    near.getOrNull(0)?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY,
                    SuggestionChipModel(if (canOfferSave) "+ $clean" else clean, clean, isPrimary = true, isKeepExact = true, isSaveWord = canOfferSave),
                    near.getOrNull(1)?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY
                )
            }
        }
        // забыли переключить раскладку — вариант на другом языке вместо последней подсказки
        val switched = if (!known && fix == null) otherLayoutWord(lower, lang)?.let { applyCase(it, cap, allCaps) } else null
        val finalChips = if (switched != null) chips.dropLast(1) + SuggestionChipModel(switched, switched) else chips
        return PredictionSnapshot(finalChips, fix, clean, own, sys != null, known)
    }

    /** Второй по вероятности вариант исправления — для правой подсказки. */
    private fun alternativeTo(
        fix: String,
        lower: String,
        lang: KeyboardLanguage,
        previous: String,
        touches: List<KeyTouch?>?,
        cap: Boolean,
        allCaps: Boolean
    ): String? {
        if (lower.length < 3) return null
        val t = touches?.takeIf { it.size == lower.length }
        return nearWords(lower, lang, 9f, 3, previous.trim().lowercase(), t)
            .map { applyCase(it.word, cap, allCaps) }
            .firstOrNull { !it.equals(fix, ignoreCase = true) }
    }

    private fun nextWords(
        previous: String,
        undo: UndoAutoCorrectState?,
        lang: KeyboardLanguage,
        cap: Boolean
    ): PredictionSnapshot {
        val prev = previous.trim().lowercase()
        val set = LinkedHashSet<String>()
        val d = dictFor(lang)
        if (prev.isNotEmpty()) {
            val prefix = "${lang.id}:$prev|"
            val p2 = prev2Local.get().orEmpty()
            val scored = LinkedHashMap<String, Float>()
            fun addScore(raw: String, pts: Float) {
                val w = raw.lowercase()
                if (w.isBlank() || w == prev || isBlocked(lang, w)) return
                scored[w] = (scored[w] ?: 0f) + pts
            }
            // личные тройки пользователя: самые точные персональные фразы
            if (p2.isNotEmpty()) {
                val triPrefix = "${lang.id}:$p2|$prev|"
                userTrigrams.entries.asSequence()
                    .filter { it.key.startsWith(triPrefix) }
                    .sortedByDescending { it.value }
                    .take(6)
                    .forEach { e ->
                        val w = e.key.substringAfterLast('|')
                        val pts = if (e.value >= 2) 15f + 2.5f * kotlin.math.ln(1f + e.value) else 5.5f
                        addScore(w, pts)
                    }
            }
            // Phrase bigrams from My dictionary (e.g. "Muhammad-Taha Ibrahim" -> "Muhammad-Taha" predicts "Ibrahim")
            d?.phraseBigrams?.get(prev)?.forEachIndexed { idx, w ->
                addScore(w, (16.0f - idx * 1.0f).coerceAtLeast(10.0f))
            }
            // личные связки пользователя: набранные >= 2 раз имеют высокий приоритет
            userBigrams.entries.asSequence()
                .filter { it.key.startsWith(prefix) }
                .sortedByDescending { it.value }
                .take(8)
                .forEach { e ->
                    val w = e.key.substringAfter('|')
                    val pts = if (e.value >= 2) 12f + 2.2f * kotlin.math.ln(1f + e.value) else 1.8f
                    addScore(w, pts)
                }
            // разговорные тройки слов
            val curatedTri = if (p2.isNotEmpty()) when (lang.baseId) {
                "ru" -> ruTrigrams["$p2|$prev"].orEmpty()
                "en" -> enTrigrams["$p2|$prev"].orEmpty()
                else -> emptyList()
            } else emptyList()
            curatedTri.forEachIndexed { idx, w ->
                addScore(w, (9.5f - idx * 1.1f).coerceAtLeast(5.0f))
            }
            // тройки из корпусной модели (учитываем реальную вероятность -ln P)
            val triModel = d?.trigrams
            if (p2.isNotEmpty() && triModel != null) {
                val triKey = "$p2|$prev"
                triModel.next(triKey).take(8).forEachIndexed { idx, w ->
                    val c = triModel.cost(triKey, w).takeIf { it >= 0f } ?: (2.5f + idx * 0.5f)
                    addScore(w, (Typo.ctxCap - c).coerceAtLeast(0.6f) * 2.1f + (1.6f - idx * 0.15f).coerceAtLeast(0f))
                }
            }
            // разговорные пары слов: для английского компенсируют веб-корпус, для русского мягко дополняют модель
            val curatedBi = when (lang.baseId) {
                "ru" -> ruBigrams[prev].orEmpty()
                "en" -> enBigrams[prev].orEmpty()
                else -> emptyList()
            }
            val biModel = d?.bigrams
            val hasBigModel = biModel != null && lang.baseId == "ru"
            curatedBi.forEachIndexed { idx, w ->
                val base = when {
                    lang.baseId == "en" -> 6.4f
                    hasBigModel -> if (idx == 0) 2.2f else 0.9f
                    else -> if (idx == 0) 5.8f else 3.2f
                }
                addScore(w, (base - idx * 0.45f).coerceAtLeast(0.4f))
            }
            // пары из корпусной модели (учитываем -ln P)
            biModel?.next(prev)?.take(10)?.forEachIndexed { idx, w ->
                val c = biModel.cost(prev, w).takeIf { it >= 0f } ?: (3.0f + idx * 0.4f)
                addScore(w, (Typo.ctxCap - c).coerceAtLeast(0.3f) * 1.15f + (0.7f - idx * 0.06f).coerceAtLeast(0f))
            }
            scored.entries.sortedByDescending { it.value }.take(3).forEach { (w, _) ->
                set.add(properCase(lang, w))
            }
        }
        // остальное — самые частые слова языка, чтобы строка подсказок не стояла пустой («…»)
        if (set.size < 3) {
            val starters = if (prev.isEmpty()) SENTENCE_STARTERS[lang.id].orEmpty() else emptyList()
            for (w in starters) if (set.size < 3 && !isBlocked(lang, w)) set.add(w)
            val top = d?.words
            if (top != null) {
                // свои слова пользователя — не «самые частые слова языка» (если словарь не целиком из них)
                val skipMine = d.mine.size * 2 < top.size
                var i = 0
                while (set.size < 3 && i < min(top.size, 60)) {
                    val w = top[i++]
                    if (w != prev && w.isNotBlank() && w.all { it.isLetter() } && !(skipMine && d.mine.containsKey(w)) && !isBlocked(lang, w)) set.add(w)
                }
            }
        }
        val words = set.filter { it.isNotBlank() }.map { if (lang.baseId == "en" && it == "i") "I" else applyCase(it, cap, false) }
        val a = words.getOrElse(0) { "" }
        val b = words.getOrElse(1) { "" }
        val c = words.getOrElse(2) { "" }
        val left = if (undo != null) {
            SuggestionChipModel("< ${undo.originalWord}", undo.originalWord, isUndo = true)
        } else SuggestionChipModel(b, b)
        val right = if (undo != null) SuggestionChipModel(b, b) else SuggestionChipModel(c, c)
        return PredictionSnapshot(listOf(left, SuggestionChipModel(a, a, isPrimary = true), right), null, "")
    }
}
