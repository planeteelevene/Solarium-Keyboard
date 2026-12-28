@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.ui.text.ExperimentalTextApi::class
)

package com.solarium.keyboard

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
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
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.text.Spannable
import android.text.SpannableString
import android.text.style.SuggestionSpan
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InlineSuggestionsRequest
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
// 10. STATE, VOICE AND KEYBOARD SERVICE
// ============================================================================

private val OFFER_BREAKERS = setOf(KeyType.CHARACTER, KeyType.SPACE, KeyType.BACKSPACE, KeyType.ENTER)

internal val AUTO_PAIRS = mapOf(
    '(' to ')',
    '[' to ']',
    '{' to '}',
    '«' to '»',
    '<' to '>',
    '‹' to '›',
    '"' to '"',
    '\'' to '\'',
    '“' to '”',
    '‘' to '’'
)
internal val AUTO_PAIR_CLOSERS = AUTO_PAIRS.values.toSet()
private val SINGLE_QUOTE_OPENERS = setOf('\'', '‘')
private val DOUBLE_QUOTE_OPENERS = setOf('"', '“')
private val SINGLE_QUOTE_PREFIX_OPENERS = setOf('(', '[', '{', '«', '<', '‹', '"', '“')

internal sealed class AutoPairAction {
    data object Bypass : AutoPairAction()
    data object SkipClosing : AutoPairAction()
    data class InsertPair(val open: Char, val close: Char) : AutoPairAction()
}

private fun isAdjacentWordChar(ch: Char?): Boolean = ch != null && ch.isLetterOrDigit()

internal fun shouldAutoPairSingleQuote(beforeChar: Char?): Boolean {
    if (beforeChar == null) return true
    if (beforeChar.isLetterOrDigit()) return false
    return beforeChar.isWhitespace() || beforeChar in SINGLE_QUOTE_PREFIX_OPENERS
}

internal fun resolveAutoPairAction(ch: Char, beforeChar: Char?, afterChar: Char?): AutoPairAction {
    val adjacentLetter = isAdjacentWordChar(beforeChar) || isAdjacentWordChar(afterChar)
    // Apostrophe/contraction guard: single quotes (' or ‘) adjacent to a letter or digit
    // bypass paired-symbol logic completely and insert a single character.
    if (ch in SINGLE_QUOTE_OPENERS) {
        if (beforeChar != null && beforeChar.isLetterOrDigit()) return AutoPairAction.Bypass
        if (ch in AUTO_PAIR_CLOSERS && afterChar == ch) return AutoPairAction.SkipClosing
        if (isAdjacentWordChar(afterChar)) return AutoPairAction.Bypass
        val close = AUTO_PAIRS[ch]
        if (close != null && shouldAutoPairSingleQuote(beforeChar)) {
            return AutoPairAction.InsertPair(ch, close)
        }
        return AutoPairAction.Bypass
    }
    // Overtype / skip-closing matches strictly the exact closing character (" -> ", ” -> ”, ’ -> ’, ) -> ), etc.).
    if (ch in AUTO_PAIR_CLOSERS && afterChar == ch) {
        return AutoPairAction.SkipClosing
    }
    // Context-aware double quotes (" or “): insert a single mark when adjacent to a letter or digit.
    if (ch in DOUBLE_QUOTE_OPENERS && adjacentLetter) {
        return AutoPairAction.Bypass
    }
    val close = AUTO_PAIRS[ch]
    if (close != null) return AutoPairAction.InsertPair(ch, close)
    return AutoPairAction.Bypass
}

internal fun isEmptyAutoPair(beforeChar: Char?, afterChar: Char?): Boolean =
    beforeChar != null && afterChar != null && AUTO_PAIRS[beforeChar] == afterChar

/**
 * Determines the symbols page after committing a symbol or alternate-page key:
 * - When [keepSymbolPagesOpen] is true (or in numeric-only fields), remain on the current page.
 * - When false, return to the primary alphabet layout (page 0).
 */
internal fun nextSymbolsPageAfterCommit(
    currentPage: Int,
    keepSymbolPagesOpen: Boolean,
    isNumericField: Boolean = false
): Int {
    if (currentPage == 0) return 0
    return if (keepSymbolPagesOpen || isNumericField) currentPage else 0
}

/** The input field could not be determined — keep the symbols page until the nearest window restart. */
private const val KEEP_PAGE_ANY_FIELD = "*"

internal data class FieldFlags(
    val isPassword: Boolean = false,
    val suggestions: Boolean = true,
    val autoCorrect: Boolean = true,
    val autoCap: Boolean = false,
    val directTyping: Boolean = false
)

/** The “↶ …” suggestion: bring back the piece of text just deleted. */
private const val RESTORE_DELETED = "\u0000restore"

/** The last two words before the cursor, with only spaces between them. */
private val PREV2_RE = Regex("([\\p{L}\\p{M}'’-]+)\\s+([\\p{L}\\p{M}'’-]+)\\s*$")

class ComposeKeyboardService : InputMethodService(),
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner, KeyboardActions, ScriptBridge {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    // an error in a background task (suggestions, clipboard, GIF) is written to the log rather than crashing the keyboard
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.e("SolariumKeyboard", "background task failed", e) }
    )

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val kb = KeyboardState()
    /**
     * The field where the language was switched away from the symbols page. Switching the language reconnects the input
     * subtype, and the system may reopen the input window in the same field — then the symbols page must be brought
     * back, otherwise it throws you onto the letters.
     */
    private var keepSymbolsPageFor: String? = null
    /** Actions for the interface: a single key press failing resets the typing rather than crashing the keyboard. */
    private val safeActions: KeyboardActions = SafeActions(this) { recoverInputState() }
    private lateinit var voice: VoiceInput
    private var clipboardManager: ClipboardManager? = null
    /** The copy time of the last clipboard entry already seen. */
    private var lastClipStamp = -1L
    private var dismissedClipText: String? = null
    private val removedClipsInSession = HashSet<String>()
    private var clipClearedInSession = false
    private var clipOfferAt = 0L
    /** The word tapped on: its variants go in the suggestion bar, picking one replaces the word in full. */
    private data class TapWord(val start: Int, val end: Int, val word: String)
    private var tapWord: TapWord? = null
    private var inputView: View? = null
    private var composeView: ComposeView? = null
    private var navColor: Int? = null
    /** The blur under the keyboard window (px) and the haze over it — “Liquid glass”. */
    private var blurRadius = 0
    private var blurTint = AndroidColor.TRANSPARENT
    private var blurCornerDp = 28f
    private var navLight = false
    /** What has already been applied to the window: the background and blur are changed only when they change — otherwise the window
     *  is relaid out on every show, and the app under the keyboard judders and scrolls. */
    private var appliedBg: Any? = null
    private var appliedWindow: Window? = null
    private var appliedEco: Boolean? = null
    /** The window background we set for the blur: if the system or firmware has swapped it, set it again. */
    private var blurDrawable: android.graphics.drawable.Drawable? = null
    private var overflowStreak = 0
    /** The pause between blur checks: while all is well it grows — no need to wake the main thread every 1.5 s. */
    private var blurWatchDelay = 1500L
    private val blurWatch = object : Runnable {
        override fun run() {
            val v = inputView ?: return
            if (!v.isAttachedToWindow) return
            if (isInputViewShown) {
                fitBlurToKeyboard()
                restoreBlurIfLost()
            }
            v.postDelayed(this, blurWatchDelay)
            blurWatchDelay = (blurWatchDelay + 1500L).coerceAtMost(6000L)
        }
    }

    /** The system's power-saver mode: key-press animations are switched off. */
    private val powerReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = PowerState.update(this@ComposeKeyboardService)
    }

    // --- text tracking (no synchronous IPC requests to the input field) ---
    private var composing = ""
    private var composingStart = -1
    private var expSelStart = -1
    private var expSelEnd = -1
    private var lastCommittedWord = ""
    private var lastTypedChar: Char? = null
    private var inputFieldId: Int = 0
    private val undoTracker = UndoRevertTracker()
    private var undo: UndoAutoCorrectState?
        get() = undoTracker.pending
        set(value) {
            if (value == null) undoTracker.clearPending()
            else undoTracker.record(
                originalWord = value.originalWord,
                committedText = value.committedText,
                fieldId = if (value.fieldId != 0) value.fieldId else inputFieldId,
                startOffset = value.startOffset,
                endOffset = value.endOffset
            )
        }

    private fun recordUndo(originalWord: String, committedText: String, startOffset: Int) {
        val endOffset = if (startOffset >= 0) startOffset + committedText.length else -1
        undoTracker.record(
            originalWord = originalWord,
            committedText = committedText,
            fieldId = inputFieldId,
            startOffset = startOffset,
            endOffset = endOffset
        )
    }
    private var autoSpace = false
    private var lastActionWasSpace = false
    private var charBeforeSpace: Char? = null
    private var charBeforeAutoSpace: Char? = null
    /** The space we inserted ourselves after a comma/“!”/“?” — the next “/”, “@” or bracket removes it. */
    private var punctSpace = false
    private var lastSpaceTime = 0L
    private var lastShiftTime = 0L
    private var lastDeleteAt = 0L
    private var flags = FieldFlags()
    private var predictionJob: Job? = null
    private var precomputed: String? = null
    private var precomputedOwn: String? = null
    private var precomputedFor = ""
    /** The current “word” before the cursor contains non-letters (for example “:date”) — only then does autocorrect need to read the field. */
    private var tokenHasSymbol = true
    /** Shift was turned on by the keyboard itself (start of a sentence), not by the user. */
    private var autoShift: Boolean
        get() = kb.autoShift
        set(value) { kb.autoShift = value }
    /** The word was started with a capital by hand (a name, a title) or after @ # / — it is not corrected. */
    private var noCorrectWord = false
    /** The last word was inserted with a swipe: the next letter starts a new word, ⌫ deletes it in full. */
    private var glideWord = false
    private var glideJob: Job? = null
    /** The case before the last letter — to restore it if a tap turned into a swipe. */
    private var shiftBeforeKey = ShiftState.OFF
    /** The pressed keys of the current word for Korean (syllables) and Vietnamese (Telex): composing = compose(raw). */
    private var rawComposing = ""
    /** The touch point of the last key and the touches on the current word's letters (for autocorrect). */
    private var pendingTouch: KeyTouch? = null
    private val wordTouches = ArrayList<KeyTouch?>()
    private var touchesFor = ""
    /** The variants for the current pinyin/romaji input and for which input they were computed. */
    private var cjk: List<CjkCandidate> = emptyList()
    private var cjkFor = ""
    /** A phrase assembled in parts from one input: remembered in full when the input ends. */
    private var cjkPhraseRaw = ""
    private val cjkPhrase = StringBuilder()
    private var cjkPieces = 0

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { syncClipboard() }

    /**
     * forPower() copies the settings object when power saving is on, and settings is read on every key press
     * and every redraw. We keep the last result: the original object changes only when the settings are edited.
     */
    private var settingsBase: KeyboardSettings? = null
    private var settingsSaver: Boolean? = null
    @Volatile private var settingsCached: KeyboardSettings? = null

    private val settings: KeyboardSettings get() {
        val base = KeyboardPrefs.current(this)
        val saver = PowerState.saver
        val cached = settingsCached
        if (cached != null && base === settingsBase && saver == settingsSaver) return cached
        return base.forPower(saver).also {
            settingsBase = base
            settingsSaver = saver
            settingsCached = it
        }
    }

    /** The string the keyboard currently types into instead of the field: the translator or the emoji search. */
    private var panelInput: String?
        get() = when (kb.panel) {
            ActivePanel.TRANSLATE -> kb.translatorInput
            // the in-place emoji search lives on the EMOJI panel — it owns the typed text while it is open
            ActivePanel.EMOJI -> kb.emojiQuery.takeIf { kb.emojiSearchActive }
            ActivePanel.EMOJI_SEARCH -> kb.emojiQuery
            ActivePanel.GIF_SEARCH -> kb.gifQuery
            ActivePanel.AI_PROMPT -> kb.aiPrompt
            ActivePanel.SCRIPT_INPUT -> ScriptHost.promptText
            else -> null
        }
        set(v) {
            when (kb.panel) {
                ActivePanel.TRANSLATE -> {
                    val text = v.orEmpty()
                    kb.translatorInput = text
                    kb.translatorCursor = kb.translatorCursor.coerceIn(0, text.length)
                }
                ActivePanel.EMOJI -> if (kb.emojiSearchActive) kb.emojiQuery = v.orEmpty()
                ActivePanel.EMOJI_SEARCH -> kb.emojiQuery = v.orEmpty()
                ActivePanel.GIF_SEARCH -> kb.gifQuery = v.orEmpty()
                ActivePanel.AI_PROMPT -> kb.aiPrompt = v.orEmpty()
                ActivePanel.SCRIPT_INPUT -> ScriptHost.promptChanged(v.orEmpty())
                else -> Unit
            }
            // in the translator — suggestions and corrections for the word being typed, as in an ordinary field
            if (kb.panel == ActivePanel.TRANSLATE) schedulePanelPredictions()
        }

    private class PanelWord(val text: String, val start: Int, val end: Int, val prev: String)
    private class PanelFix(val start: Int, val end: Int, val word: String, val fix: String)
    private class PanelUndo(val after: String, val before: String, val cursor: Int)

    /** The translator cursor, always within the text. */
    private fun translatorCursor(): Int = kb.translatorCursor.coerceIn(0, kb.translatorInput.length)

    private fun isPanelWordChar(ch: Char) = isWordLetter(ch) || ch == '\'' || ch == '’' || ch == '-'

    /** The word under the cursor: tapping inside it edits the whole word, not just the part after the cursor. */
    private fun panelWordAt(text: String, cursor: Int): PanelWord? {
        var probe = cursor.coerceIn(0, text.length)
        if (probe >= text.length || !isPanelWordChar(text[probe])) {
            if (probe > 0 && isPanelWordChar(text[probe - 1])) probe-- else return null
        }
        var start = probe
        while (start > 0 && isPanelWordChar(text[start - 1])) start--
        var end = probe + 1
        while (end < text.length && isPanelWordChar(text[end])) end++
        val word = text.substring(start, end)
        val prev = Regex("([\\p{L}\\p{M}'’-]+)\\s+$").find(text.substring(0, start))
            ?.groupValues?.get(1).orEmpty()
        return PanelWord(word, start, end, prev)
    }

    /** Insert text at the translator cursor position. */
    private fun translatorInsert(text: String) {
        val t = kb.translatorInput
        val c = translatorCursor()
        panelUndo = null
        kb.translatorCursor = c + text.length
        panelInput = t.substring(0, c) + text + t.substring(c)
    }

    /** Replace a piece of the translator text (e.g. the word swapped for the chosen suggestion). */
    private fun translatorReplace(start: Int, end: Int, text: String) {
        val t = kb.translatorInput
        val s = start.coerceIn(0, t.length)
        val e = end.coerceIn(s, t.length)
        panelUndo = null
        kb.translatorCursor = s + text.length
        panelInput = t.substring(0, s) + text + t.substring(e)
    }

    /** Correction for the word under the cursor: (bounds, word, fix), computed ahead of time. */
    private var panelCorrection: PanelFix? = null
    /** A space in the translator corrected a word: (text after, text before, cursor) — ⌫ undoes it. */
    private var panelUndo: PanelUndo? = null

    private fun schedulePanelPredictions() {
        predictionJob?.cancel()
        panelCorrection = null
        if (!settings.showSuggestions) return
        val text = kb.translatorInput
        val cursor = translatorCursor()
        val at = panelWordAt(text, cursor)
        val word = at?.text.orEmpty()
        val prev = at?.prev ?: Regex("([\\p{L}\\p{M}'’-]+)\\s+$")
            .find(text.substring(0, cursor))?.groupValues?.get(1).orEmpty()
        val lang = Languages.withUser(kb.language)
        val s = settings
        predictionJob = serviceScope.launch {
            val snap = withContext(Dispatchers.Default) {
                val me = coroutineContext[Job]
                WordPredictorEngine.predict(word, prev, null, lang, false, s.autoCorrectStrength, s.autoCorrect, null, null) { me?.isActive == false }
            } ?: return@launch
            // the cursor may have moved to another word while we were computing — the old suggestions are no longer needed
            if (kb.translatorInput != text || kb.translatorCursor != cursor || kb.panel != ActivePanel.TRANSLATE) return@launch
            kb.suggestions = snap.chips
            if (at != null && word.isNotEmpty()) {
                panelCorrection = snap.autoCorrection?.takeIf { it != word && s.autoCorrect }
                    ?.let { PanelFix(at.start, at.end, word, it) }
            }
        }
    }

    /** Space in the translator: at the end of the text a misspelled word gets corrected; ⌫ right after undoes it. */
    private fun panelSpace(t: String) {
        // emoji search, GIF search and the mod field still append to the end
        if (kb.panel != ActivePanel.TRANSLATE) {
            panelInput = "$t "
            return
        }
        val c = translatorCursor()
        val fix = panelCorrection?.takeIf { c == t.length && it.end == c && it.word.isNotEmpty() }
        if (fix != null) {
            val next = t.substring(0, fix.start) + fix.fix + " " + t.substring(fix.end)
            panelUndo = PanelUndo(next, t, t.length)
            kb.translatorCursor = fix.start + fix.fix.length + 1
            panelInput = next
        } else translatorInsert(" ")
    }

    private fun dataPrefs() = getSharedPreferences(WordPredictorEngine.DATA_PREFS, Context.MODE_PRIVATE)

    override fun onCreate() {
        super.onCreate()
        window?.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        CrashLog.install(this)
        EmojiCompatSupport.ensureInit(this)
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        KeyboardPrefs.ensureInit(this)
        WordPredictorEngine.ensureInitialized(this)
        EmojiCatalog.warmUp(this)
        EmojiRecents.load(this)
        IconStore.ensureLoaded(this)
        ScriptHost.bridge = this
        PluginRepository.ensureLoaded(this)
        // the language we finished with last time
        val enabled = Languages.enabled(settings)
        kb.language = Languages.active(this, settings)
        WordPredictorEngine.onDictionaryLoaded = { if (composing.isEmpty() || precomputedFor != composing) schedulePredictions() }
        // Refresh the composing word when the system spell checker reports a misspelling.
        SystemSpell.onResult = { w ->
            if (composing == w) refreshComposingUnderline()
            if (composing == w || (composing.isEmpty() && tapWord?.word == w)) schedulePredictions()
        }
        WordPredictorEngine.prepare(this, kb.language)
        Cjk.prepare(this, kb.language)
        runCatching {
            val dp = dataPrefs()
            lastClipStamp = dp.getLong("last_clip_stamp", -1L)
            dismissedClipText = dp.getString("dismissed_clip_text", null)
            val arr = JSONArray(dp.getString("pinned_clips", "[]"))
            for (i in 0 until arr.length()) kb.pinnedClips += arr.getString(i)
        }
        // the clipboard history survives the system closing the keyboard. Disk and JSON parsing go to a background thread:
        // with a long history they would cause a noticeable pause before the first frame
        val bootSettings = settings
        val pinned = kb.pinnedClips.toList()
        if (bootSettings.clipboardHistory && !bootSettings.incognito) {
            serviceScope.launch(Dispatchers.IO) {
                val loaded = ClipStore.load(this@ComposeKeyboardService, bootSettings).take(bootSettings.clipboardSize)
                val keep = withContext(Dispatchers.Main.immediate) {
                    if (!clipClearedInSession) {
                        // anything copied after startup stays on top and isn't duplicated; items the user deleted don't come back
                        val fresh = kb.clipboard.filter { it !in loaded }
                        val older = loaded.filter { it !in fresh && it !in removedClipsInSession }
                        kb.clipboard.clear()
                        kb.clipboard.addAll(fresh + older)
                    }
                    kb.pinnedClips + kb.clipboard
                }
                ClipImages.cleanup(this@ComposeKeyboardService, keep)
            }
        } else {
            serviceScope.launch(Dispatchers.IO) {
                ClipImages.cleanup(this@ComposeKeyboardService, pinned)
            }
        }
        voice = VoiceInput(
            this,
            onResult = ::commitVoice,
            onPartial = ::commitPartialVoice,
            onNoEngine = ::launchVoiceWindow,
            geminiConfig = {
                val s = settings
                if (s.geminiKey.isBlank()) null else GeminiVoiceConfig(s.geminiKey.trim(), s.geminiModel)
            },
            geminiEnabled = { settings.voiceGeminiTranscribe }
        )
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboardManager?.addPrimaryClipChangedListener(clipListener)
        syncClipboard()
        PowerState.update(this)
        runCatching { registerReceiver(powerReceiver, android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)) }
        Subtypes.register(this, enabled)
        // mod events about panel and Shift changes — from the state, wherever it was changed
        serviceScope.launch {
            var lastPanel = kb.panel
            androidx.compose.runtime.snapshotFlow { kb.panel }.collect { p ->
                if (lastPanel == ActivePanel.SCRIPT_INPUT && p != ActivePanel.SCRIPT_INPUT) ScriptHost.promptClosed()
                lastPanel = p
                ScriptHost.voiceBusy = p == ActivePanel.VOICE
                if (ScriptHost.has("panel")) ScriptHost.emit("panel", p.name.lowercase())
            }
        }
        serviceScope.launch {
            androidx.compose.runtime.snapshotFlow { kb.shift }.collect { s ->
                if (ScriptHost.has("shift")) ScriptHost.emit("shift", scriptShift())
            }
        }
        serviceScope.launch {
            androidx.compose.runtime.snapshotFlow { settings.languages to Languages.activeVersion }.collect {
                val desired = Languages.active(this@ComposeKeyboardService, settings)
                if (desired != kb.language) {
                    kb.language = desired
                    WordPredictorEngine.prepare(this@ComposeKeyboardService, desired)
                    Cjk.prepare(this@ComposeKeyboardService, desired)
                    Subtypes.register(this@ComposeKeyboardService, Languages.enabled(settings))
                    Subtypes.switchTo(this@ComposeKeyboardService, desired)
                    schedulePredictions()
                }
            }
        }
        // Persistent descendant-aware MediaStore screenshot observer tied to service onCreate/onDestroy lifecycle
        ClipStore.watch(this, settings, ::onScreenshot)
        serviceScope.launch {
            androidx.compose.runtime.snapshotFlow {
                Triple(settings.clipScreenshots, settings.clipboardHistory, settings.incognito)
            }.collect {
                ClipStore.watch(this@ComposeKeyboardService, settings, ::onScreenshot)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        invalidatePredictions()
        pendingTouch = null
        DynamicZones.disable()
        super.onConfigurationChanged(newConfig)
        if (isInputViewShown) schedulePredictions()
        if (ScriptHost.has("device")) ScriptHost.emit("device", ScriptHost.device())
    }

    /** New screenshot: copied into cacheDir/clipboard_screenshots/, exposed via FileProvider, and added to clipboard history. */
    private fun onScreenshot(uri: Uri, mime: String, at: Long, id: Long) {
        val s = settings
        if (!s.clipboardHistory || !s.clipScreenshots || s.incognito) return
        serviceScope.launch {
            var entry = ClipImages.saveScreenshot(this@ComposeKeyboardService, uri, mime, at, id)
            if (entry == null) {
                delay(500L)
                entry = ClipImages.saveScreenshot(this@ComposeKeyboardService, uri, mime, at, id)
            }
            if (entry == null) return@launch
            if (kb.clipboard.contains(entry) || kb.pinnedClips.contains(entry)) return@launch
            addClip(entry, System.currentTimeMillis())
            runCatching {
                val clipUri = FileProvider.getUriForFile(this@ComposeKeyboardService, "$packageName.fileprovider", ClipImages.file(entry))
                val clipData = android.content.ClipData.newUri(contentResolver, "Screenshot", clipUri)
                clipboardManager?.setPrimaryClip(clipData)
            }
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    /** Bounds of the floating keyboard in the window; null — the keyboard is regular, at the bottom of the screen. */
    private var floatRect: android.graphics.Rect? = null
    private var modKeyboardRect: android.graphics.Rect? = null
    private var modCardRect: android.graphics.Rect? = null
    /** Top edge Y of the docked keyboard Surface inside the IME window (below the transparent toast headroom). */
    private var keyboardTopPx: Int = 0

    /**
      * Floating keyboard: the app isn't squeezed or shifted (the keyboard is "zero height" to it),
      * and touches are caught only on the card itself — outside it they go to the app.
      * Docked keyboard: excludes the transparent action-toast headroom strip above the keyboard from
      * content/visible/touchable insets so touches pass straight through to the app underneath.
     */
    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val h = window?.window?.decorView?.height ?: return
        if (h <= 0) return
        val modScreen = ScriptHost.modScreen
        if (modScreen != null && !modScreen.floating) {
            outInsets.contentTopInsets = h
            outInsets.visibleTopInsets = h
            outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_FRAME
            return
        }
        if (modScreen?.floating == true && modKeyboardRect != null) {
            val keyboard = requireNotNull(modKeyboardRect)
            outInsets.contentTopInsets = keyboard.top
            outInsets.visibleTopInsets = keyboard.top
            outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.set(keyboard)
            modCardRect?.let { outInsets.touchableRegion.union(it) }
            return
        }
        val r = floatRect
        if (r != null) {
            outInsets.contentTopInsets = h
            outInsets.visibleTopInsets = h
            outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
            outInsets.touchableRegion.set(r)
            return
        }
        if (keyboardTopPx > 0) {
            val top = keyboardTopPx.coerceIn(0, h)
            outInsets.contentTopInsets = top
            outInsets.visibleTopInsets = top
            outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_CONTENT
        }
    }

    /** Surface against the blur flicker (see BlurGuard); exists only on Android 16+. */
    private var blurGuard: View? = null

    override fun onCreateInputView(): View {
        // Android recreates the keyboard window (rotation, theme change): the old layout lives on until the service
        // is destroyed, and its keys clash with the new ones — dispose it explicitly
        composeView?.disposeComposition()
        window?.window?.decorView?.let { d ->
            d.setViewTreeLifecycleOwner(this)
            d.setViewTreeViewModelStoreOwner(this)
            d.setViewTreeSavedStateRegistryOwner(this)
        }
        val view = ComposeView(this).apply {
            setBackgroundColor(AndroidColor.TRANSPARENT)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setViewTreeLifecycleOwner(this@ComposeKeyboardService)
            setViewTreeViewModelStoreOwner(this@ComposeKeyboardService)
            setViewTreeSavedStateRegistryOwner(this@ComposeKeyboardService)
            // with Arabic/Hebrew in the system the window got a right-to-left direction, and Compose mirrored the rows
            // (p o i … q). Layouts set key order themselves, and suggestion text follows bidi anyway
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setContent {
              CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                KeyboardRoot(kb, safeActions, voice, onBackground = { bg, transparent ->
                    navColor = if (transparent) AndroidColor.TRANSPARENT else bg.toArgb()
                    navLight = bg.luminance() > 0.5f
                    applyWindowColors()
                }, onWindowBlur = { radius, tint, corner ->
                    blurRadius = radius
                    blurTint = tint.toArgb()
                    blurCornerDp = corner
                    applyWindowColors()
                }, onFloatBounds = { r ->
                    if (r != floatRect) {
                        floatRect = r
                        // the window recalculates where to catch touches on the next draw pass
                        inputView?.invalidate()
                    }
                }, onModBounds = { keyboard, card ->
                    if (modKeyboardRect != keyboard || modCardRect != card) {
                        modKeyboardRect = keyboard
                        modCardRect = card
                        inputView?.requestLayout()
                    }
                }, onKeyboardTop = { top ->
                    if (top != keyboardTopPx) {
                        keyboardTopPx = top
                        inputView?.requestLayout()
                        if (blurRadius > 0) applyWindowColors()
                    }
                })
              }
            }
        }
        composeView = view
        // under the keyboard — an invisible 1 px surface (see BlurGuard), the keyboard itself sits on top.
        // Only on Android 16+, and only while blur is enabled: an extra surface in the keyboard window
        // isn't needed where there is no flicker for it to fix
        blurGuard = null
        val root = android.widget.FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            if (Build.VERSION.SDK_INT >= 36) {
                val g = BlurGuard(this@ComposeKeyboardService).apply { visibility = View.GONE }
                blurGuard = g
                addView(g, android.widget.FrameLayout.LayoutParams(1, 1, android.view.Gravity.BOTTOM or android.view.Gravity.START))
            }
            addView(view, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        inputView = root
        applyWindowColors()
        return root
    }

    private fun moveLifecycle(target: Lifecycle.State) {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        lifecycleRegistry.currentState = target
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        if (!restarting) {
            inputFieldId++
            undoTracker.clearAll()
        }
        // the app is in focus again after the recognition window — commit what was spoken (slightly later: the field needs to come alive)
        if (VoiceBridge.hasPending) serviceScope.launch {
            delay(150)
            commitPendingVoice()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DEL && (event?.repeatCount ?: 0) == 0 &&
            composing.isEmpty() && undoTracker.pending != null && settings.backspaceUndoAutocorrect
        ) {
            deleteBackward()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        typingStats = null
        moveLifecycle(Lifecycle.State.RESUMED)
        // the permission may have been granted while the keyboard was hidden (e.g. from settings) — refresh the panel
        voice.refreshPermission()
        WordPredictorEngine.loadPersonalDictionary(this)
        if (PrivateData.wipeClipboard) {
            PrivateData.wipeClipboard = false
            kb.clipboard.clear()
            kb.pinnedClips.clear()
            kb.clipOffer = null
            ClipStore.clear(this)
        }
        resetForInput(info, restarting)
        applyWindowColors()
        // the input subtype (the app's spell-check language) follows the current keyboard language
        val enabled = Languages.enabled(settings)
        // after the window is shown: switching the subtype at the very start of input would confuse the app
        serviceScope.launch(Dispatchers.Main) {
            Subtypes.register(this@ComposeKeyboardService, enabled)
            Subtypes.switchTo(this@ComposeKeyboardService, kb.language, verify = !restarting)
        }
        ClipStore.scanScreenshots(this, settings, ::onScreenshot)
    }

    // ------------------------------------------------------------------ autofill (Android 11+)

    /** Ask the autofill service (Google Passwords etc.) for suggestions for the field — like Gboard. */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? = runCatching {
        val d = resources.displayMetrics.density
        val p = KeyboardGeometry.palette
        val chipColor = (p?.func ?: androidx.compose.ui.graphics.Color(0xFF3A3F4B)).toArgb()
        val textColor = (p?.onFunc ?: androidx.compose.ui.graphics.Color.White).toArgb()
        val chip = androidx.autofill.inline.common.ViewStyle.Builder()
            .setBackground(android.graphics.drawable.Icon.createWithResource(this, R.drawable.inline_chip).setTint(chipColor))
            .setPadding((12 * d).toInt(), 0, (12 * d).toInt(), 0)
            .build()
        val style = androidx.autofill.inline.v1.InlineSuggestionUi.newStyleBuilder()
            .setSingleIconChipStyle(chip)
            .setChipStyle(chip)
            .setTitleStyle(androidx.autofill.inline.common.TextViewStyle.Builder().setTextColor(textColor).setTextSize(14f).build())
            .setSubtitleStyle(
                androidx.autofill.inline.common.TextViewStyle.Builder()
                    .setTextColor(androidx.core.graphics.ColorUtils.setAlphaComponent(textColor, 170)).setTextSize(12f).build()
            )
            .setStartIconStyle(androidx.autofill.inline.common.ImageViewStyle.Builder().setLayoutMargin(0, 0, (6 * d).toInt(), 0).build())
            .build()
        val styles = androidx.autofill.inline.UiVersions.newStylesBuilder().addStyle(style).build()
        val spec = android.widget.inline.InlinePresentationSpec.Builder(
            // no wider than the space between the menu and microphone buttons: a wide chip wouldn't fit there
            android.util.Size((64 * d).toInt(), (34 * d).toInt()),
            android.util.Size((200 * d).toInt(), (38 * d).toInt())
        ).setStyle(styles).build()
        InlineSuggestionsRequest.Builder(listOf(spec)).setMaxSuggestionCount(6).build()
    }.getOrNull()

    /** Suggestions arrived: inflate them into Views and show them in the suggestion row. */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val list = response.inlineSuggestions
        if (list.isEmpty()) {
            kb.inlineSuggestions = emptyList()
            return true
        }
        val views = arrayOfNulls<View>(list.size)
        var left = list.size
        val size = android.util.Size(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        list.forEachIndexed { i, s ->
            runCatching {
                s.inflate(this, size, mainExecutor) { v ->
                    views[i] = v
                    if (--left == 0) kb.inlineSuggestions = views.filterNotNull()
                }
            }.onFailure { if (--left == 0) kb.inlineSuggestions = views.filterNotNull() }
        }
        return true
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        ScriptHost.closeModScreen()
        deletedText = null
        invalidatePredictions()
        inputGeneration++
        kb.inlineSuggestions = emptyList()
        composing = ""
        composingStart = -1
        rawComposing = ""
        undo = null
        autoSpace = false
        // the "Undo" AI edit applies only to this field and this showing of the keyboard
        clearAiUndo()
        kb.dismissActionToast()
        if (kb.panel == ActivePanel.VOICE) voice.stop()
        WordPredictorEngine.flush()
        ScriptHost.emit("finish")
    }

    override fun onWindowShown() {
        super.onWindowShown()
        kb.instantUi = false
        moveLifecycle(Lifecycle.State.RESUMED)
        voice.refreshPermission()
        syncClipboard()
        if (kb.clipOffer?.let { isTemporaryClipOffer(it) } == true &&
            System.currentTimeMillis() - clipOfferAt > CLIP_OFFER_MS
        ) clearClipOffer()
        expireClips()
        applyWindowColors()
        // the system sometimes silently resets the window blur (after another window on top, a setup wizard, a theme change):
        // the hazy background remains but there is no blur — the keyboard just looked translucent. Reapply the radius on
        // every showing: it's cheap and doesn't flicker, and the window background isn't touched
        if (Build.VERSION.SDK_INT >= 31 && blurRadius > 0 && blurDrawable != null) {
            runCatching { window?.window?.setBackgroundBlurRadius(blurRadius) }
        }
        // the window height is compared with the keyboard once, when the window is already shown: it used to be done on every
        // relayout, and mid-animation the answer flickered — blur switched off and on, the whole keyboard
        // redrew and "jumped"
        inputView?.postDelayed({ fitBlurToKeyboard() }, 450L)
        // a check every second and a half while the keyboard is on screen: blur and the backing layer must not disappear
        // "at a random moment", and the window height could change after the first check
        inputView?.let { it.removeCallbacks(blurWatch); blurWatchDelay = 1500L; it.postDelayed(blurWatch, 1500L) }
        ScriptHost.setVisible(true)
        ScriptHost.emit("show")
    }

    /** Entries older than the "Keep" setting expire from the history (pinned ones stay). */
    private fun expireClips() {
        val old = ClipStore.expired(kb.clipboard, settings).filter { it !in kb.pinnedClips }
        if (old.isEmpty()) return
        kb.clipboard.removeAll(old.toSet())
        old.forEach {
            ClipStore.forget(it)
            if (it != kb.clipOffer) ClipImages.delete(it)
        }
        ClipStore.save(this, kb.clipboard)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        kb.instantUi = true
        deletedText = null
        toolsAfterPanel = false
        invalidatePredictions()
        inputView?.removeCallbacks(blurWatch)
        voice.stop()
        kb.panel = ActivePanel.KEYBOARD
        kb.toolbarOpen = false
        kb.dismissActionToast()
        WordPredictorEngine.flush()
        moveLifecycle(Lifecycle.State.CREATED)
        ScriptHost.emit("hide")
        ScriptHost.setVisible(false)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && !isInputViewShown) WordPredictorEngine.trimMemory()
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        applyWindowColors()
    }

    override fun onDestroy() {
        if (ScriptHost.bridge === this) ScriptHost.bridge = null
        WordPredictorEngine.onDictionaryLoaded = null
        SystemSpell.onResult = null
        SystemSpell.close()
        clipboardManager?.removePrimaryClipChangedListener(clipListener)
        ClipStore.stop(this)
        runCatching { unregisterReceiver(powerReceiver) }
        predictionJob?.cancel()
        voice.release()
        WordPredictorEngine.flush()
        serviceScope.cancel()
        super.onDestroy()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
    }

    private fun applyWindowColors() {
        val w = window?.window ?: return
        runCatching {
            val blur = Build.VERSION.SDK_INT >= 31 && blurRadius > 0
            blurGuard?.let { g -> (if (blur) View.VISIBLE else View.GONE).let { v -> if (g.visibility != v) g.visibility = v } }
            val blurTopInset = if (blur && floatRect == null) keyboardTopPx.coerceAtLeast(0) else 0
            val bg = if (blur) listOf(blurRadius, blurTint, blurCornerDp, blurTopInset) else 0
            if (w !== appliedWindow) {
                // once per window: a second call re-distributes the window insets, and the keyboard shifted for a frame
                WindowCompat.setDecorFitsSystemWindows(w, false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) w.isNavigationBarContrastEnforced = false
                // in landscape the window extends under the camera cutout — the app isn't visible at the sides under the keyboard
                if (Build.VERSION.SDK_INT >= 30) w.attributes = w.attributes.apply {
                    layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= 28) w.attributes = w.attributes.apply {
                    layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            if (bg != appliedBg || w !== appliedWindow) {
                appliedWindow = w
                appliedBg = bg
                if (blur) {
                    // blur follows the shape of the window background: a top-rounded rectangle with a haze
                    val r = blurCornerDp * resources.displayMetrics.density
                    val shape = android.graphics.drawable.GradientDrawable().apply {
                        setColor(blurTint)
                        // the same radius for all corners: only then is the background outline a rounded rectangle,
                        // and the system rounds the blur along it (otherwise it sticks out past the keyboard corners)
                        cornerRadius = r
                    }
                    val drawable: android.graphics.drawable.Drawable = if (blurTopInset > 0) {
                        android.graphics.drawable.InsetDrawable(shape, 0, blurTopInset, 0, 0)
                    } else shape
                    blurDrawable = drawable
                    w.setBackgroundDrawable(drawable)
                    w.setBackgroundBlurRadius(blurRadius)
                } else {
                    blurDrawable = null
                    w.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
                    if (Build.VERSION.SDK_INT >= 31) w.setBackgroundBlurRadius(0)
                }
            }
            // the keyboard doesn't touch the refresh rate: capping to 60 Hz switched the whole screen to 60 Hz
            // (on 90/120 Hz phones everything started "lagging"), and switching the rate caused flicker
            if (appliedEco != false) {
                appliedEco = false
                if (w.attributes.preferredRefreshRate != 0f) w.attributes = w.attributes.apply { preferredRefreshRate = 0f }
            }
            navColor?.let {
                @Suppress("DEPRECATION")
                if (w.navigationBarColor != it) w.navigationBarColor = it
            }
            val insets = WindowInsetsControllerCompat(w, w.decorView)
            if (insets.isAppearanceLightNavigationBars != navLight) insets.isAppearanceLightNavigationBars = navLight
        }
    }

    /**
      * Blur is drawn by the system along the window bounds. On some firmwares the keyboard window is taller than the
      * keyboard itself — the blur would then cover the whole screen; in that case we disable it and draw a plain theme background.
     */
    private fun restoreBlurIfLost() {
        if (Build.VERSION.SDK_INT < 31 || blurRadius <= 0) return
        val w = window?.window ?: return
        // the window background was swapped (window change, configuration, firmware) — the blur would be left without
        // its backing and haze: the keyboard would just look transparent. Set everything again. The system may wrap
        // the drawable, so compare by presence rather than identity: no background, or it became a plain colour
        val bg = w.decorView.background
        if (blurDrawable != null && (bg == null || bg is ColorDrawable)) {
            appliedBg = null
            // something changed — check more often until the background settles again
            blurWatchDelay = 1500L
            applyWindowColors()
        }
    }

    private fun fitBlurToKeyboard() {
        if (Build.VERSION.SDK_INT < 31) return
        val decor = window?.window?.decorView ?: return
        val v = inputView ?: return
        if (!v.isAttachedToWindow || v.height == 0 || decor.height == 0 || !isInputViewShown) return
        val d = resources.displayMetrics.density
        // at the bottom the window may be taller than the keyboard by the navigation bar, which since Android 13 the system
        // draws inside the keyboard window: the blur under it just continues the background downwards. It used to make
        // many people lose blur (gesture navigation, Android 13+). Disable it only when the window is much taller.
        val overflow = decor.height - v.height > (96 * d).toInt() || decor.width - v.width > (4 * d).toInt()
        // disable blur only if the window is tall for several checks in a row: it can be briefly taller during an animation
        overflowStreak = if (overflow) overflowStreak + 1 else 0
        val off = overflowStreak >= 3
        if (off != WindowBlur.overflow) {
            WindowBlur.overflow = off
            // the window changed — make the next checks more frequent
            blurWatchDelay = 1500L
        }
    }

    // ------------------------------------------------------------------ input field

    private fun computeFlags(info: EditorInfo?): FieldFlags {
        if (info == null) return FieldFlags()
        val type = info.inputType
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        val text = cls == InputType.TYPE_CLASS_TEXT
        val password = (text && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        val addressLike = text && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_URI)
        val noSuggest = (type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
        // Minecraft's chat can retain the previous composing text when it is replaced.
        // Commit each key separately there so the editor never receives the prefix twice.
        val directTyping = info.packageName == "com.mojang.minecraftpe"
        val suggestions = text && !password && !addressLike && !directTyping
        return FieldFlags(
            isPassword = password,
            suggestions = suggestions,
            // many apps put "no suggestions" on ordinary message fields — because of that corrections
            // only worked in some apps; by setting, we correct everywhere except passwords, email and addresses
            autoCorrect = suggestions && (!noSuggest || settings.correctEverywhere),
            // universal case sensor: capitalise the start of a sentence in all ordinary text
            // fields, even if the app didn't ask for it (search fields often lack CAP_SENTENCES). Email, addresses
            // and passwords are excluded — capitals only get in the way there; the master switch is the auto-capitalisation setting
            autoCap = text && !password && !addressLike,
            directTyping = directTyping
        )
    }

    /** The input field, to tell a window restart in the same field apart from moving to a new one. */
    private fun fieldKey(info: EditorInfo?): String =
        (info?.packageName ?: "") + "/" + (info?.fieldId ?: -1)

    private fun resetForInput(info: EditorInfo?, restarting: Boolean) {
        invalidatePredictions()
        deletedText = null
        pendingTouch = null
        wordTouches.clear()
        touchesFor = ""
        inputGeneration++
        flags = computeFlags(info)
        kb.passwordField = flags.isPassword
        // in a password field and in incognito, mods see neither the typed text nor the clipboard
        ScriptHost.privateMode = flags.isPassword || settings.incognito
        kb.glideAllowed = flags.suggestions
        glideWord = false
        tokenHasSymbol = true
        composing = ""
        composingStart = -1
        rawComposing = ""
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        lastCommittedWord = ""
        lastTypedChar = null
        // sync with active/enabled language (it may have changed in settings)
        val activeLang = Languages.active(this, settings)
        if (activeLang != kb.language) {
            kb.language = activeLang
            WordPredictorEngine.prepare(this, activeLang)
            Cjk.prepare(this, activeLang)
        }
        expSelStart = info?.initialSelStart ?: -1
        expSelEnd = info?.initialSelEnd ?: -1
        val imeOptions = info?.imeOptions ?: 0
        kb.enterAction = if ((imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) ENTER_NEWLINE
        else imeOptions and EditorInfo.IME_MASK_ACTION
        if (!restarting) {
            toolsAfterPanel = false
            kb.panel = ActivePanel.KEYBOARD
            kb.toolbarOpen = true
            kb.toolsDismissed = false
            kb.translatorInput = ""
            kb.translatorCursor = 0
        }
        val cls = (info?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
        val numeric = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE ||
            cls == InputType.TYPE_CLASS_DATETIME
        // a language change reconnects the input subtype, and the window may restart in the same field: the symbols
        // page stays ("?123" doesn't turn back into letters); when restarting — the same input session
        val keepPage = keepSymbolsPageFor?.let { it == KEEP_PAGE_ANY_FIELD || it == fieldKey(info) } == true
        keepSymbolsPageFor = null
        kb.symbolsPage = when {
            numeric -> 1
            restarting || keepPage -> kb.symbolsPage
            else -> 0
        }
        kb.numberPad = settings.numberPad && (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE)
        kb.phoneField = cls == InputType.TYPE_CLASS_PHONE
        kb.numericField = numeric
        if (numeric || flags.isPassword) {
            kb.suggestions = SuggestionChipModel.EMPTY_ROW
            kb.pendingSuggestionAction = null
            GrammarAndAutocorrectProcessor.lastRevertState = null
            undoTracker.clearAll()
        }
        tapWord = null
        // a soft restart of the same field (apps often do it on selection change) must not
        // switch selection mode off — reset it only on a real field change
        android.util.Log.d("SelDebug", "onStartInputView restarting=$restarting field=${info?.fieldId} selectMode=${kb.selectMode}")
        if (!restarting) {
            kb.selectMode = false
            selTracked = null
            selDir = 0
            selEdgeLeft = true
        }
        kb.shift = if (autoCapAllowed() && startsSentence(info)) ShiftState.SINGLE else ShiftState.OFF
        autoShift = kb.shift == ShiftState.SINGLE
        noCorrectWord = false
        schedulePredictions()
        if (ScriptHost.has("start")) ScriptHost.emit("start", scriptField())
        ScriptHost.appChanged(info?.packageName.orEmpty())
    }

    /**
      * The cursor sits at the start of a sentence. Look at the text itself: many apps hand out initialCapsMode
      * and initialSelStart haphazardly, and after hiding the keyboard mid-phrase it reopened with a capital.
     */
    private fun startsSentence(info: EditorInfo?): Boolean {
        val before = runCatching { currentInputConnection?.getTextBeforeCursor(64, 0) }.getOrNull()
        if (before == null) return (info?.initialCapsMode ?: 0) != 0 || (info?.initialSelStart ?: -1) == 0
        return capsAfter(before)
    }

    private val NO_CAP_ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "jr", "sr", "st", "vs", "etc",
        "eg", "e.g", "ie", "i.e", "fig", "no", "inc", "ltd", "co",
        "approx", "dept", "govt", "ave", "blvd", "rd", "jan", "feb",
        "mar", "apr", "aug", "sept", "oct", "nov", "dec"
    )

    private fun capsAfter(before: CharSequence): Boolean {
        // invisible characters (zero-width space U+200B and other Cf) are transparent to case: some
        // apps (WhatsApp search) put them in an empty field — without this the capital didn't kick in
        val trimmed = before.trimEnd { it.isWhitespace() || it.category == CharCategory.FORMAT }
        if (trimmed.isEmpty()) return true
        if (before.lastOrNull() == '\n') return true
        // a capital only after an end-of-sentence mark and a space
        if (trimmed.length >= before.length) return false
        val end = trimmed.last()
        if (end !in ".!?…") return false
        // Ellipses ("...", "…") should not trigger auto-capitalisation
        if (end == '…') return false
        if (end == '.' && trimmed.length >= 2 && trimmed[trimmed.length - 2] == '.') return false
        // Inspect the token immediately before the punctuation mark
        val lastToken = trimmed.toString().substringAfterLast(' ').substringAfterLast('\n')
        val withoutEnd = lastToken.dropLast(1)
        if (withoutEnd.isEmpty()) return false
        val lowerToken = withoutEnd.lowercase()
        // Avoid false capitals after URLs, emails, or decimal/version numbers
        if (lowerToken.contains('@') || lowerToken.contains("://") || lowerToken.startsWith("www.")) return false
        if (end == '.' && withoutEnd.last().isDigit() && withoutEnd.contains('.')) return false
        // Avoid false capitals after common abbreviations (Mr., Dr., e.g., i.e., etc.)
        if (end == '.' && lowerToken in NO_CAP_ABBREVIATIONS) return false
        return true
    }

    /** For scripts without capitals, Shift enables a second letter row — it must not turn on automatically. */
    private fun autoCapAllowed() = flags.autoCap && settings.autoCapitalize && kb.language.hasCase

    private fun requestAutoCap() {
        if (autoCapAllowed() && kb.shift == ShiftState.OFF) {
            kb.shift = ShiftState.SINGLE
            autoShift = true
        }
    }

    /**
     * Auto-capitalise right after a boundary the keyboard typed itself (". ", "! ", "? ", "… "):
     * the state is read from the field at once, without waiting for the editor's cursor update —
     * in many apps that update arrives late or only when the cursor is moved, and the capital lagged.
     * A real sentence end only: the punctuation run must sit right after a letter or digit, so
     * "..." in a row and "1.5" don't capitalise the next word.
     */
    private fun requestAutoCapNow() {
        if (!autoCapAllowed() || kb.shift != ShiftState.OFF) return
        val before = runCatching { currentInputConnection?.getTextBeforeCursor(8, 0) }.getOrNull() ?: return
        val trimmed = before.trimEnd { it.isWhitespace() || it.category == CharCategory.FORMAT }
        if (trimmed.isEmpty() || trimmed.last() !in ".!?…") return
        if (!capsAfter(before)) return
        val stem = trimmed.trimEnd { it in ".!?…" }
        if (stem.isEmpty() || !stem.last().isLetterOrDigit()) return
        kb.shift = ShiftState.SINGLE
        autoShift = true
    }

    /** A field in our own app: cursor-shift handling is deferred until the current edit finishes. */
    private val selectionHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var deferredSelection = false
    private var inputGeneration = 0

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        // a field in this same app (keyboard test in settings): the system calls onUpdateSelection from inside
        // setComposingText — before the keyboard has recorded what it typed. The cursor shift looked foreign, the word
        // was "released", and the next letter inserted it again: "PrPrhello". Handle such shifts after the edit
        if (!deferredSelection && currentInputEditorInfo?.packageName == packageName) {
            val generation = inputGeneration
            selectionHandler.post {
                if (generation != inputGeneration) return@post
                deferredSelection = true
                try {
                    onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
                } finally {
                    deferredSelection = false
                }
            }
            return
        }
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (ScriptHost.has("selection")) ScriptHost.emit("selection", mapOf("start" to newSelStart, "end" to newSelEnd))
        // text appeared in the field — the tools panel yields to suggestions at once, without waiting for predictions
        if (kb.fieldEmpty && (newSelStart > 0 || newSelEnd > 0 || candidatesEnd > 0)) kb.fieldEmpty = false
        if (expSelStart < 0 || expSelEnd < 0) {
            if (composing.isNotEmpty()) {
                composingStart = if (candidatesStart >= 0) candidatesStart else newSelStart
                expect(composingStart + composing.length)
            } else {
                expSelStart = newSelStart
                expSelEnd = newSelEnd
                if (newSelStart == newSelEnd && newSelStart >= 0) {
                    inspectCursor(newSelStart)
                    schedulePredictions()
                }
            }
            return
        }
        if (isBelatedUpdate(oldSelStart, newSelStart, oldSelEnd, newSelEnd)) return
        // the app shifted the text its own way (something was inserted before the word, positions recalculated), but the
        // composing word is intact and the cursor sits right after it — this is still our typing. The word used to be cut
        // short here: suggestions and corrections barely worked in such apps
        if (composing.isNotEmpty() && candidatesStart >= 0 && candidatesEnd - candidatesStart == composing.length &&
            newSelStart == newSelEnd && newSelStart == candidatesEnd
        ) {
            composingStart = candidatesStart
            expect(candidatesEnd)
            return
        }
        // the cursor was moved by the user or by the app itself
        deletedText = null
        tokenHasSymbol = true
        expSelStart = newSelStart
        expSelEnd = newSelEnd
        if (composing.isNotEmpty()) {
            currentInputConnection?.finishComposingText()
            composing = ""
            composingStart = -1
        }
        lastCommittedWord = ""
        lastTypedChar = null
        // Preserve pending undo if this selection update merely reflects the just-committed replacement
        val keepPendingUndo = undoTracker.pending?.let { pending ->
            val beforeNow = runCatching {
                currentInputConnection?.getTextBeforeCursor(pending.committedText.length + 2, 0)?.toString()
            }.getOrNull()
            undoTracker.isStillAtReplacement(inputFieldId, newSelStart, newSelEnd, beforeNow)
        } ?: false
        if (!keepPendingUndo) {
            undoTracker.clearAll()
        }
        GrammarAndAutocorrectProcessor.lastRevertState = null
        kb.pendingSuggestionAction = null
        autoSpace = false
        lastActionWasSpace = false
        glideWord = false
        tapWord = null
        if (newSelStart == newSelEnd && newSelStart >= 0) inspectCursor(newSelStart)
        schedulePredictions()
    }

    /** Cursor moved: Shift by position in the sentence, and the word under the cursor for correction. */
    private var manualShiftOverride = false

    private fun inspectCursor(pos: Int) {
        val ic = currentInputConnection ?: return
        val before = runCatching { ic.getTextBeforeCursor(48, 0) }.getOrNull() ?: return
        if (autoCapAllowed() && kb.shift != ShiftState.CAPS_LOCK && !manualShiftOverride &&
            // a fresh manual Shift (Shift+Space) must not be undone by a racing cursor update
            SystemClock.uptimeMillis() - lastShiftTime > 600L
        ) {
            val cap = capsAfter(before)
            if (cap != (kb.shift == ShiftState.SINGLE)) {
                kb.shift = if (cap) ShiftState.SINGLE else ShiftState.OFF
                autoShift = cap
            }
        }
        if (manualShiftOverride && before.isNotEmpty() && !before.last().isWhitespace()) {
            manualShiftOverride = false
        }
        if (!flags.suggestions || flags.isPassword || kb.language.composer != Composer.NONE) return
        val after = runCatching { ic.getTextAfterCursor(48, 0) }.getOrNull() ?: return
        var l = before.length
        while (l > 0 && (isWordLetter(before[l - 1]) || before[l - 1] in "'’")) l--
        var r = 0
        while (r < after.length && (isWordLetter(after[r]) || after[r] in "'’")) r++
        // the word must fit entirely in the chunk we read
        if ((l == 0 && before.length == 48) || r == 48) return
        val word = (before.substring(l) + after.substring(0, r)).trim('\'', '’')
        if (word.length < 2 || word.any { it.isDigit() }) return
        val left = before.substring(l).takeWhile { it in "'’" }.length
        val start = pos - (before.length - l) + left
        tapWord = TapWord(start, start + word.length, word)
    }

    private fun isBelatedUpdate(oldStart: Int, newStart: Int, oldEnd: Int, newEnd: Int): Boolean {
        if (expSelStart == newStart && expSelEnd == newEnd) return true
        if (expSelStart == oldStart && expSelEnd == oldEnd && (oldStart != newStart || oldEnd != newEnd)) return false
        return newStart == newEnd &&
            (newStart - oldStart).toLong() * (expSelStart - newStart) >= 0 &&
            (newEnd - oldEnd).toLong() * (expSelEnd - newEnd) >= 0
    }

    private fun expect(pos: Int) {
        expSelStart = pos
        expSelEnd = pos
    }

    private fun expectUnknown() {
        expSelStart = -1
        expSelEnd = -1
    }

    private fun selectionStart(): Int = if (expSelStart < 0) -1 else min(expSelStart, expSelEnd)

    private fun composingUnderline(word: String): CharSequence {
        if (word.length < 2 || flags.isPassword || settings.incognito || !word.all(WordPredictorEngine::isWordChar)) return word
        val lang = Languages.withUser(kb.language)
        val result = if (systemSpellAllowed()) SystemSpell.cached(lang, word)?.takeIf { it.hasOpinion } else null
        val misspelled = result?.let { it.typo && !it.inDictionary }
            ?: if (precomputedFor == word) (precomputedOwn != null && precomputedOwn != word) else false
        if (!misspelled) return word
        val suggestions = result?.suggestions.orEmpty().take(5).toTypedArray()
        val span = SuggestionSpan(this, suggestions, SuggestionSpan.FLAG_MISSPELLED)
        return SpannableString(word).apply {
            setSpan(span, 0, word.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** Reapplies the typo underline to the composing word — but only when nothing is selected:
            setComposingText wipes the selection, and the selected text would be replaced by the composing word. */
    private fun refreshComposingUnderline() {
        if (composing.isEmpty()) return
        val ic = currentInputConnection ?: return
        val selected = runCatching {
            val ex = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
            if (ex != null && ex.selectionStart != ex.selectionEnd) return
            ic.getSelectedText(0)?.toString()
        }.getOrNull()
        if (!selected.isNullOrEmpty()) return
        runCatching { ic.setComposingText(composingUnderline(composing), 1) }
    }

    private fun icSetComposing(ic: InputConnection, word: String) {
        tapWord = null
        if (composing.isEmpty() || composingStart < 0) composingStart = selectionStart()
        composing = word
        lastTypedChar = word.lastOrNull()
        if (composingStart >= 0) expect(composingStart + word.length) else expectUnknown()
        ic.setComposingText(composingUnderline(word), 1)
    }

    private fun icCommit(ic: InputConnection, text: String): Boolean {
        tapWord = null
        val base = if (composing.isNotEmpty()) composingStart else selectionStart()
        composing = ""
        composingStart = -1
        if (text.isNotEmpty()) lastTypedChar = text.last()
        if (base >= 0) expect(base + text.length) else expectUnknown()
        // very long text (from the clipboard) goes to the app in chunks: a single call hits the system limit
        if (text.length <= 50_000) return ic.commitText(text, 1)
        for (chunk in text.chunked(50_000)) if (!ic.commitText(chunk, 1)) return false
        return true
    }

    private fun icDeleteBefore(ic: InputConnection, count: Int) {
        tapWord = null
        ic.deleteSurroundingText(count, 0)
        if (expSelStart >= 0 && expSelStart == expSelEnd) expect(max(0, expSelStart - count)) else expectUnknown()
        lastTypedChar = null
    }

    private fun resolveCorrection(word: String): String? {
        if (!settings.autoCorrect || !flags.autoCorrect) return null
        if (word == "i" && kb.language.baseId == "en") return "I"
        if (noCorrectWord) return null
        val lang = Languages.withUser(kb.language)
        val strength = settings.autoCorrectStrength
        val own = if (precomputedFor == word) precomputedOwn else runCatching {
            WordPredictorEngine.autoCorrectionFor(word, lang, strength, lastCommittedWord, touchesOf(word))
        }.getOrNull()
        // the system spell-check reply has usually arrived already; wait for it (briefly) only if we intend to change the word —
        // otherwise every space while typing fast stalled the keyboard
        val sys = if (!systemSpellAllowed()) null
        else SystemSpell.cached(lang, word) ?: if (own != null) SystemSpell.await(lang, word, 8L) else null
        var c = if (systemSpellAllowed()) WordPredictorEngine.mergeSystem(word, own, sys, lang, strength) else own
        // a mod may cancel the correction (false) or offer its own (a string)
        if (ScriptHost.has("autocorrect") && !flags.isPassword) {
            for (r in ScriptHost.emit("autocorrect", mapOf("word" to word, "correction" to c))) {
                if (r == false) return null
                if (r is String && r.isNotEmpty()) c = r
            }
        }
        return if (c != null && c != word) c else null
    }

    /** System spell-check: not for passwords, incognito, or scripts without spaces or with syllable composing. */
    private fun systemSpellAllowed(): Boolean {
        val s = settings
        return s.systemSpellcheck && !s.incognito && flags.suggestions && !flags.isPassword &&
            kb.language.autoCorrect && kb.language.composer == Composer.NONE
    }

    /** Key touches for the letters of a word — only if they definitely belong to it (the word was typed letter by letter). */
    private fun touchesOf(word: String): List<KeyTouch?>? =
        if (word.isNotEmpty() && touchesFor == word && wordTouches.size == word.length) wordTouches.toList() else null

    private fun trackTouch(before: String, after: String, touch: KeyTouch?) {
        if (touchesFor != before || wordTouches.size != before.length) {
            wordTouches.clear()
            repeat(before.length) { wordTouches.add(null) }
        }
        repeat(after.length - before.length) { wordTouches.add(touch) }
        touchesFor = after
    }

    private fun trimTouches(before: String, after: String) {
        if (touchesFor != before) return
        while (wordTouches.size > after.length) wordTouches.removeAt(wordTouches.lastIndex)
        touchesFor = after
    }

    private fun invalidatePredictions() {
        predictionJob?.cancel()
        precomputed = null
        precomputedOwn = null
        precomputedFor = ""
        kb.suggestions = SuggestionChipModel.EMPTY_ROW
        kb.candidates = emptyList()
        cjk = emptyList()
        cjkFor = ""
        kb.calculation = null
    }

    private fun editorCalculation(): String? {
        if (!settings.inlineCalculator || !flags.suggestions || kb.panel != ActivePanel.KEYBOARD) return null
        if (expSelStart >= 0 && expSelStart != expSelEnd) return null
        val before = runCatching { currentInputConnection?.getTextBeforeCursor(Calc.EDITOR_LOOKBACK, 0) }.getOrNull() ?: return null
        return Calc.resultAfterEquals(before)
    }

    private fun schedulePredictions() {
        kb.calculation = if (lastTypedChar == '=') editorCalculation()?.let {
            SuggestionChipModel(it, it, isPrimary = true, isKeepExact = true, isCalculation = true)
        } else null
        if (kb.panel == ActivePanel.TRANSLATE) {
            schedulePanelPredictions()
            return
        }
        // in a mod field, suggestions for the app's text would be out of place
        if (kb.panel == ActivePanel.SCRIPT_INPUT) {
            predictionJob?.cancel()
            if (scriptPickRow == null || kb.suggestions !== scriptPickRow) kb.suggestions = SuggestionChipModel.EMPTY_ROW
            return
        }
        predictionJob?.cancel()
        deletedText?.let { d ->
            val shown = d.trim().replace(Regex("\\s+"), " ").let { if (it.length > 18) "…" + it.takeLast(17) else it }
            kb.suggestions = listOf(
                SuggestionChipModel.EMPTY,
                SuggestionChipModel("< $shown", RESTORE_DELETED, isPrimary = true),
                SuggestionChipModel.EMPTY
            )
            return
        }
        val comp = kb.language.composer
        if (Cjk.isCjk(comp) && flags.suggestions && composing.isNotEmpty() && rawComposing.isNotEmpty()) {
            val raw = rawComposing
            val lang = Languages.withUser(kb.language)
            kb.suggestions = SuggestionChipModel.EMPTY_ROW
            predictionJob = serviceScope.launch {
                val list = withContext(Dispatchers.Default) { Cjk.candidates(lang, raw) }
                cjk = list
                cjkFor = raw
                kb.candidates = list.map { it.text }
            }
            return
        }
        if (kb.candidates.isNotEmpty()) kb.candidates = emptyList()
        updateZones()
        if (!flags.suggestions || kb.numberPad || kb.numericField) {
            kb.suggestions = SuggestionChipModel.EMPTY_ROW
            kb.pendingSuggestionAction = null
            precomputed = null
            precomputedOwn = null
            precomputedFor = ""
            return
        }
        val tw = tapWord
        updateFieldEmpty()
        if (tw != null && composing.isEmpty()) {
            scheduleTapWord(tw)
            return
        }
        val word = composing
        val prev = lastCommittedWord
        val u = undo
        val lang = Languages.withUser(kb.language)
        val capNext = kb.shift != ShiftState.OFF && lang.hasCase
        val s = settings
        val correct = s.autoCorrect && flags.autoCorrect && !(noCorrectWord && word.isNotEmpty())
        val sys = if (word.isNotEmpty() && systemSpellAllowed()) {
            // to another process — only when the fingers have stopped; the request goes out at once before a space (flush)
            SystemSpell.request(this, lang, word, debounceMs = 90L)
            SystemSpell.cached(lang, word)
        } else null
        predictionJob = serviceScope.launch {
            // Context requests to the app and mod execution aren't needed for intermediate key presses.
            delay(24L)
            val touches = touchesOf(word)
            val shortcut = if (word.isNotEmpty()) PluginRepository.shortcuts[word] ?: PluginRepository.shortcuts[word.lowercase()] else null
            val myShortcut = if (word.isNotEmpty() && shortcut == null) WordPredictorEngine.resolveShortcut(word) else null
            val prev2 = if (flags.isPassword) "" else wordBeforePrevious(prev)
            val extra = if (ScriptHost.has("suggest")) ScriptHost.suggestions(word, prev) else emptyList()
            val snap = withContext(Dispatchers.Default) {
                val me = coroutineContext[Job]
                WordPredictorEngine.predict(word, prev, u, lang, capNext, s.autoCorrectStrength, correct, touches, sys, previous2 = prev2, cancelled = { me?.isActive == false })
            } ?: return@launch
            val chips = snap.chips.toMutableList()
            if (extra.isNotEmpty()) {
                chips[0] = SuggestionChipModel(extra[0], extra[0], isKeepExact = true)
                extra.getOrNull(1)?.let { chips[2] = SuggestionChipModel(it, it, isKeepExact = true) }
            }
            if (shortcut != null) {
                // a plugin shortcut is shown as the primary suggestion
                val expanded = PluginTemplates.expand(shortcut, clipboard = firstTextClip())
                chips[1] = SuggestionChipModel("➜ " + expanded.replace('\n', ' ').take(24), expanded, isPrimary = true, isKeepExact = true)
            } else if (myShortcut != null) {
                // a shortcut from the keyboard settings: a tap expands it, a space will expand it itself
                chips[1] = SuggestionChipModel("➜ " + myShortcut.replace('\n', ' ').take(24), myShortcut, isPrimary = true, isKeepExact = true)
            }
            if (settings.liveGrammarPills && word.isEmpty()) {
                val ic = currentInputConnection
                if (ic != null) {
                    val contextText = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
                    val pill = GrammarAndAutocorrectProcessor.findGrammarPill(contextText, true)
                    if (pill != null) {
                        chips[1] = SuggestionChipModel(
                            displayText = "✦ " + pill.label,
                            commitWord = pill.replacementText,
                            isPrimary = true,
                            isGrammar = true,
                            originalGrammarText = pill.originalText
                        )
                    }
                }
            }
            kb.suggestions = chips
            precomputed = snap.autoCorrection
            precomputedOwn = snap.ownCorrection
            precomputedFor = snap.forWord
            if (composing == snap.forWord) refreshComposingUnderline()
        }
    }

    /** Dynamic key zones — based on the composing word; none in passwords, email, or without a dictionary. */
    private fun updateZones() {
        val lang = kb.language
        val split = settings.landscapeSplit && !settings.floating &&
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val ok = settings.dynamicZones && flags.suggestions && !flags.isPassword && lang.composer == Composer.NONE &&
            !split && kb.symbolsPage == 0 && panelInput == null && (composing.isEmpty() || composing.all { isWordLetter(it) })
        if (!ok) {
            DynamicZones.disable()
            return
        }
        val layout = Languages.withUser(lang)
        if (WordPredictorEngine.hasDictionary(layout)) DynamicZones.update(layout, composing)
        else DynamicZones.disable()
    }

    /** Is the field empty: query the field only when the cursor is at the very start or unknown. */
    private fun updateFieldEmpty() {
        val empty = composing.isEmpty() && rawComposing.isEmpty() && !flags.isPassword && run {
            val pos = selectionStart()
            if (pos > 0) return@run false
            // position unknown — don't query the field on every letter, keep the previous value
            if (pos < 0) return@run kb.fieldEmpty
            val ic = currentInputConnection ?: return@run false
            runCatching {
                ic.getTextBeforeCursor(1, 0).isNullOrEmpty() && ic.getTextAfterCursor(1, 0).isNullOrEmpty()
            }.getOrDefault(false)
        }
        if (kb.fieldEmpty != empty) kb.fieldEmpty = empty
        if (!empty && kb.toolsDismissed) kb.toolsDismissed = false
    }

    /** Options for the word that was tapped: only if it's misspelled or unknown. */
    private fun scheduleTapWord(tw: TapWord) {
        val lang = Languages.withUser(kb.language)
        val s = settings
        val sys = if (systemSpellAllowed()) {
            SystemSpell.request(this, lang, tw.word)
            SystemSpell.cached(lang, tw.word)
        } else null
        // don't clear the suggestion row early: an empty row for a moment and then options — flicker
        predictionJob = serviceScope.launch {
            val snap = withContext(Dispatchers.Default) {
                val me = coroutineContext[Job]
                WordPredictorEngine.predict(tw.word, "", null, lang, false, s.autoCorrectStrength, true, null, sys, true) { me?.isActive == false }
            } ?: return@launch
            if (tapWord != tw) return@launch
            val useful = !(snap.known && snap.autoCorrection == null) && snap.chips.any { !it.isEmpty && it.commitWord != tw.word }
            kb.suggestions = if (useful) snap.chips else SuggestionChipModel.EMPTY_ROW
        }
    }

    /** Replace the word under the cursor with the chosen option. */
    private fun replaceTapWord(ic: InputConnection, tw: TapWord, chip: SuggestionChipModel) {
        val word = chip.commitWord
        if (chip.isKeepExact && word == tw.word) {
            WordPredictorEngine.rejectCorrection(kb.language, word)
            learn("", word, WordPredictorEngine.LEARNED_TYPO)
        } else {
            ic.beginBatchEdit()
            ic.setComposingRegion(tw.start, tw.end)
            ic.commitText(word, 1)
            ic.endBatchEdit()
            expect(tw.start + word.length)
            learn("", word)
        }
        tapWord = null
        // next come suggestions for the following word, not an empty row until the first letter
        lastCommittedWord = word
        schedulePredictions()
    }

    /**
      * The word before the previous one — for word trigrams. Taken from the text before the cursor only if
      * the words are separated by spaces alone: past a punctuation mark the context is already different.
     */
    private fun wordBeforePrevious(prev: String): String {
        if (prev.isEmpty()) return ""
        val ic = currentInputConnection ?: return ""
        val before = runCatching { ic.getTextBeforeCursor(96, 0)?.toString() }.getOrNull() ?: return ""
        val text = if (composing.isNotEmpty() && before.endsWith(composing)) before.dropLast(composing.length) else before
        val m = PREV2_RE.find(text) ?: return ""
        return if (m.groupValues[2].equals(prev, ignoreCase = true)) m.groupValues[1] else ""
    }

    private fun learn(previous: String, word: String, boost: Int = 1) {
        // pinyin/romaji Latin letters are not words of the language
        if (Cjk.isCjk(kb.language.composer)) return
        WordPredictorEngine.continuousLearning = settings.continuousLearning
        if (!flags.isPassword && flags.suggestions && !settings.incognito) {
            val prev2 = if (previous.isNotEmpty()) wordBeforePrevious(previous) else ""
            WordPredictorEngine.learn(kb.language, previous, word, boost, prev2)
        }
        if (ScriptHost.has("word") && !flags.isPassword && !settings.incognito) ScriptHost.emit("word", mapOf("word" to word, "previous" to previous))
    }

    // ------------------------------------------------------------------ Korean and Telex

    private fun composeRaw(c: Composer, raw: String): String = when (c) {
        Composer.HANGUL -> Hangul.compose(raw)
        Composer.TELEX -> Telex.compose(raw)
        Composer.KANA -> Kana.compose(raw)
        Composer.ETHIOPIC -> Ethiopic.compose(raw)
        Composer.PINYIN, Composer.NONE -> raw
    }

    /** Letters, vowel signs and the Persian half-space continue a word. */
    private fun isWordLetter(ch: Char): Boolean {
        if (ch.isLetter() || (ch == Languages.ZERO_WIDTH_NON_JOINER && kb.language.id == "fa")) return true
        val t = Character.getType(ch)
        return t == Character.NON_SPACING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt()
    }

    // ------------------------------------------------------------------ typing

    private fun typeCharacter(text: String, touch: KeyTouch? = null, typingShift: ShiftState = kb.shift) {
        val ic = currentInputConnection ?: return
        // the self-inserted space may need erasing — then erase and type as one action,
        // otherwise the space in the field vanished and reappeared for a frame
        val batch = punctSpace
        if (batch) ic.beginBatchEdit()
        try {
            typeCharacterIn(ic, text, touch, typingShift)
        } finally {
            if (batch) ic.endBatchEdit()
        }
    }

    private fun typeCharacterIn(ic: InputConnection, text: String, touch: KeyTouch?, typingShift: ShiftState) {
        GrammarAndAutocorrectProcessor.lastRevertState = null
        kb.pendingSuggestionAction = null
        undoTracker.clearAll()
        val afterSpace = lastActionWasSpace
        lastActionWasSpace = false
        val ch = text.singleOrNull()
        val comp = kb.language.composer
        val compoundLetter = ch == null && text.isNotEmpty() && comp == Composer.NONE && text.all(::isWordLetter)
        // "http:" + "/" or "word," + "@": the self-inserted space is in the way here
        if (punctSpace) {
            punctSpace = false
            if (autoSpace && composing.isEmpty() && ch != null && ch in "/\\@)]}") {
                icDeleteBefore(ic, 1)
                autoSpace = false
            }
        }
        val midWordMark = composing.isNotEmpty() && (ch == '\'' || ch == '’' || ch == '-')
        if (!compoundLetter && !midWordMark && (ch == null || (!isWordLetter(ch) && !ch.isWhitespace()))) tokenHasSymbol = true
        if (ch != null && ch.isWhitespace()) tokenHasSymbol = false
        // a letter right after a swiped word starts a new word
        if (glideWord && composing.isNotEmpty() && (compoundLetter || ch?.isLetter() == true)) {
            learn(lastCommittedWord, composing)
            lastCommittedWord = composing
            icCommit(ic, "$composing ")
        }
        glideWord = false
        if (ch != null && settings.autoPair && tryAutoPair(ic, ch)) return
        // "--" → "—" (not in passwords, addresses and email: there two hyphens are two hyphens)
        if (ch == '-' && flags.suggestions && settings.dashMerge && mergeDash(ic)) return
        if (flags.directTyping || (!flags.suggestions && (comp == Composer.NONE || Cjk.isCjk(comp)))) {
            icCommit(ic, composing + text)
            undo = null
            autoSpace = false
            return
        }
        if (Cjk.isCjk(comp)) {
            typeCjk(ic, comp, text, ch)
            return
        }
        if (compoundLetter || (ch != null && (isWordLetter(ch) || ((ch == '\'' || ch == '’' || ch == '-') && composing.isNotEmpty())))) {
            undo = null
            autoSpace = false
            if (comp != Composer.NONE) {
                // the word is assembled from pressed keys: ㅎㅏㄴ → 한, tieengs → tiếng
                if (composeRaw(comp, rawComposing) != composing) rawComposing = composing
                rawComposing += text
                icSetComposing(ic, composeRaw(comp, rawComposing))
            } else {
                val before = composing
                if (before.isEmpty()) {
                    noCorrectWord = typingShift == ShiftState.CAPS_LOCK || (typingShift == ShiftState.SINGLE && !autoShift) ||
                        lastTypedChar?.let { it in "@#/_\\" } == true
                }
                icSetComposing(ic, before + text)
                trackTouch(before, composing, touch)
            }
            schedulePredictions()
            return
        }
        if (ch != null && ch in ".,!?:;") {
            // after a word (not after a digit: "1.5", "12:30") a comma, "!", "?", ";" and ":" are immediately followed by a space
            var afterWord = composing.isNotEmpty() || (afterSpace && charBeforeSpace?.let { isWordLetter(it) } == true) ||
                (autoSpace && charBeforeAutoSpace?.let { isWordLetter(it) } == true) || lastTypedChar?.let { isWordLetter(it) } == true
            // the cursor was placed after a word typed earlier: ask the field what's before it (one character)
            if (!afterWord && !afterSpace && !autoSpace && settings.autoSpacePunct && ch in ",!?;:" && composing.isEmpty()) {
                afterWord = runCatching { ic.getTextBeforeCursor(1, 0)?.lastOrNull() }.getOrNull()?.let { isWordLetter(it) } == true
            }
            val spaceAfter = settings.autoSpacePunct && ch in ",!?;:" && afterWord
            // "word ," → "word, ": the space after the word moves behind the mark, as in Gboard
            if (settings.smartPunctuation && afterSpace && !autoSpace && composing.isEmpty() && charBeforeSpace?.isLetterOrDigit() == true) {
                ic.beginBatchEdit()
                icDeleteBefore(ic, 1)
                icCommit(ic, "$text ")
                ic.endBatchEdit()
                tokenHasSymbol = true
                undo = null
                markPunctSpace(ch)
                requestAutoCapNow()
                schedulePredictions()
                return
            }
            commitWithBoundary(ic, if (spaceAfter) "$text " else text)
            if (spaceAfter) markPunctSpace(ch)
            return
        }
        val word = composing
        if (word.isNotEmpty()) {
            learn(lastCommittedWord, word)
            lastCommittedWord = word
        }
        icCommit(ic, word + text)
        undo = null
        autoSpace = false
        schedulePredictions()
    }

    /** A second hyphen in a row: the pair "--" becomes an em dash "—". */
    private fun mergeDash(ic: InputConnection): Boolean {
        if (composing.isNotEmpty()) {
            // "word-" is typed as one word — the hyphen at its end is the first of the pair
            if (!composing.endsWith('-') || kb.language.composer != Composer.NONE) return false
            val word = composing.dropLast(1)
            ic.beginBatchEdit()
            if (word.isNotEmpty()) {
                learn(lastCommittedWord, word)
                lastCommittedWord = word
            }
            icCommit(ic, "$word—")
            ic.endBatchEdit()
        } else {
            if (lastTypedChar != '-') return false
            if (runCatching { ic.getTextBeforeCursor(1, 0) }.getOrNull()?.toString() != "-") return false
            ic.beginBatchEdit()
            icDeleteBefore(ic, 1)
            icCommit(ic, "—")
            ic.endBatchEdit()
        }
        undo = null
        autoSpace = false
        tokenHasSymbol = true
        schedulePredictions()
        return true
    }

    /** Pinyin and romaji: Latin letters accumulate in the composing text, everything else first commits the best candidate. */
    private fun typeCjk(ic: InputConnection, comp: Composer, text: String, ch: Char?) {
        undo = null
        autoSpace = false
        val latin = ch != null && (ch in 'a'..'z' || ch in 'A'..'Z')
        val joiner = composing.isNotEmpty() && ((ch == '\'' && comp == Composer.PINYIN) || (ch == '-' && comp == Composer.KANA))
        if (latin || joiner) {
            if (composing.isEmpty()) {
                rawComposing = ""
                cjkPieces = 0
                cjkPhrase.clear()
            }
            rawComposing += ch!!.lowercaseChar()
            icSetComposing(ic, Cjk.display(comp, rawComposing))
            schedulePredictions()
            return
        }
        ic.beginBatchEdit()
        if (composing.isNotEmpty() && rawComposing.isNotEmpty()) commitCjk(ic, 0, all = true)
        icCommit(ic, Cjk.punctuation(comp, text))
        ic.endBatchEdit()
        schedulePredictions()
    }

    /** Commits a candidate; if it covered only the start of the composing text, the rest keeps being typed. */
    private fun commitCjk(ic: InputConnection, index: Int, all: Boolean = false) {
        val raw = rawComposing
        val list = if (cjkFor == raw && cjk.isNotEmpty()) cjk else Cjk.candidates(kb.language, raw)
        val c = list.getOrNull(index) ?: CjkCandidate(raw, raw.length)
        var text = c.text
        var rest = raw.drop(c.consumed).trimStart('\'')
        // before a punctuation mark everything typed is committed: the best candidate and the rest as is
        if (all && rest.isNotEmpty()) {
            text += Cjk.display(kb.language.composer, rest)
            rest = ""
        }
        ic.beginBatchEdit()
        icCommit(ic, text)
        rawComposing = rest
        if (rest.isNotEmpty()) icSetComposing(ic, Cjk.display(kb.language.composer, rest))
        ic.endBatchEdit()
        cjk = emptyList()
        cjkFor = ""
        // remember the choice: both the piece and the whole phrase, if it was assembled in parts
        if (!flags.isPassword && !settings.incognito) {
            val lang = kb.language
            val usedRaw = raw.substring(0, minOf(raw.length, raw.length - rest.length))
            if (c.text != raw) CjkUser.learn(lang, usedRaw.trimEnd('\''), c.text)
            if (cjkPieces == 0) cjkPhraseRaw = raw
            cjkPhrase.append(c.text)
            cjkPieces++
            if (rest.isEmpty()) {
                if (cjkPieces > 1) CjkUser.learn(lang, cjkPhraseRaw, cjkPhrase.toString())
                cjkPhrase.clear()
                cjkPieces = 0
            }
        }
    }

    override fun pickCandidate(index: Int) {
        val ic = currentInputConnection ?: return
        if (composing.isEmpty() || rawComposing.isEmpty()) return
        HapticsEngine.keyPress(this, inputView, settings, false)
        commitCjk(ic, index)
        schedulePredictions()
    }

    /** "(" inserts "()" and puts the cursor inside; a closing bracket/quote before an exact match steps over it. */
    private fun tryAutoPair(ic: InputConnection, ch: Char): Boolean {
        val beforeChar = composing.lastOrNull() ?: runCatching { ic.getTextBeforeCursor(1, 0)?.lastOrNull() }.getOrNull()
        val afterChar = runCatching { ic.getTextAfterCursor(1, 0)?.firstOrNull() }.getOrNull()
        return when (val action = resolveAutoPairAction(ch, beforeChar, afterChar)) {
            AutoPairAction.Bypass -> false
            AutoPairAction.SkipClosing -> {
                ic.beginBatchEdit()
                try {
                    if (composing.isNotEmpty()) {
                        learn(lastCommittedWord, composing)
                        lastCommittedWord = composing
                        ic.finishComposingText()
                        composing = ""
                        composingStart = -1
                    }
                    val pos = expSelStart
                    if (pos >= 0) {
                        ic.setSelection(pos + 1, pos + 1)
                        expect(pos + 1)
                    } else {
                        sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
                        expectUnknown()
                    }
                    lastTypedChar = ch
                    schedulePredictions()
                } finally {
                    ic.endBatchEdit()
                }
                true
            }
            is AutoPairAction.InsertPair -> {
                val word = composing
                if (word.isNotEmpty()) {
                    learn(lastCommittedWord, word)
                    lastCommittedWord = word
                }
                ic.beginBatchEdit()
                try {
                    icCommit(ic, "$word${action.open}${action.close}")
                    val pos = expSelStart
                    if (pos > 0) {
                        ic.setSelection(pos - 1, pos - 1)
                        expect(pos - 1)
                    } else {
                        sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
                        expectUnknown()
                    }
                    undo = null
                    autoSpace = false
                    lastTypedChar = action.open
                    schedulePredictions()
                } finally {
                    ic.endBatchEdit()
                }
                true
            }
        }
    }

    /** The space after a mark is already there: the next space won't double it, "!" and "?" start a sentence. */
    private fun markPunctSpace(ch: Char) {
        autoSpace = true
        punctSpace = true
        charBeforeAutoSpace = ch
        lastActionWasSpace = false
        if (ch in ".!?") requestAutoCap()
    }

    /**
      * The app itself "released" the composing word (recalculated the text, reset the underline) and the keyboard lost it:
      * there was nothing to correct on space — in some apps auto-correct "didn't work". Read the word
      * before the cursor from the field itself and correct it from there.
     */
    private fun lateCorrect(ic: InputConnection, suffix: String): Boolean {
        if (!settings.autoCorrect || !flags.autoCorrect || kb.language.composer != Composer.NONE) return false
        val first = suffix.firstOrNull() ?: return false
        if (first != ' ' && first !in ".,!?;:") return false
        if (autoSpace || lastActionWasSpace) return false
        if (lastTypedChar?.let { !isWordLetter(it) } == true) return false
        val before = runCatching { ic.getTextBeforeCursor(48, 0) }.getOrNull()?.toString() ?: return false
        var l = before.length
        while (l > 0 && (isWordLetter(before[l - 1]) || before[l - 1] in "'’")) l--
        val tail = before.substring(l)
        if (tail.length < 2) return false
        // the word must not be part of another: no letter after the cursor, and before the word — not a digit/symbol of a merged token
        val after = runCatching { ic.getTextAfterCursor(1, 0) }.getOrNull()?.toString().orEmpty()
        if (after.isNotEmpty() && isWordLetter(after[0])) return false
        if (l > 0 && before[l - 1] in "@#/_\\.:") return false
        if (undoTracker.isSuppressed(tail)) return false
        val correction = resolveCorrection(tail) ?: return false
        val startOffset = if (expSelStart >= tail.length) expSelStart - tail.length else -1
        val committed = correction + suffix
        ic.beginBatchEdit()
        icDeleteBefore(ic, tail.length)
        icCommit(ic, committed)
        ic.endBatchEdit()
        recordUndo(tail, committed, startOffset)
        if (' ' !in correction) learn(lastCommittedWord, correction)
        lastCommittedWord = correction.substringAfterLast(' ')
        autoSpace = false
        schedulePredictions()
        return true
    }

    private fun commitWithBoundary(ic: InputConnection, suffix: String) {
        if (suffix.isNotBlank()) tokenHasSymbol = true
        val word = composing
        if (word.isEmpty()) {
            if (lateCorrect(ic, suffix)) return
            if (autoSpace && suffix.firstOrNull()?.let { it in ".,!?:;" } == true) {
                ic.beginBatchEdit()
                icDeleteBefore(ic, 1)
                icCommit(ic, suffix.trimEnd() + " ")
                ic.endBatchEdit()
            } else {
                icCommit(ic, suffix)
                autoSpace = false
            }
            undoTracker.clearAll()
            requestAutoCapNow()
            schedulePredictions()
            return
        }
        val startOffset = composingStart.takeIf { it >= 0 } ?: selectionStart()
        val correction = if (undoTracker.isSuppressed(word)) null else resolveCorrection(word)
        if (correction != null) {
            val committed = correction + suffix
            icCommit(ic, committed)
            recordUndo(word, committed, startOffset)
            // the corrected word is learned too — frequency and word pairs grow, as in Gboard
            if (' ' !in correction) learn(lastCommittedWord, correction)
            lastCommittedWord = correction.substringAfterLast(' ')
        } else {
            icCommit(ic, word + suffix)
            undoTracker.clearAll()
            learn(lastCommittedWord, word)
            lastCommittedWord = word
        }
        autoSpace = false
        requestAutoCapNow()
        schedulePredictions()
    }

    /** Auto-expand shortcuts from plugins and settings on space. IPC to the field only if there are shortcuts with symbols. */
    private fun tryExpandShortcut(ic: InputConnection): Boolean {
        val pluginMap = PluginRepository.shortcuts
        val myMap = WordPredictorEngine.myShortcuts
        if ((pluginMap.isEmpty() && myMap.isEmpty()) || flags.isPassword) return false
        var token: String? = null
        var expandedText: String? = null
        var fromComposing = false
        if (composing.isNotEmpty() && !undoTracker.isSuppressed(composing) && !WordPredictorEngine.isCorrectionRejected(kb.language, composing)) {
            val p = pluginMap[composing]?.let { PluginTemplates.expand(it, clipboard = firstTextClip()) }
            val m = if (p == null) WordPredictorEngine.resolveShortcut(composing) else null
            if (p != null || m != null) {
                token = composing
                expandedText = p ?: m
                fromComposing = true
            }
        }
        if (token == null && PluginRepository.hasSymbolShortcuts && tokenHasSymbol) {
            val before = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
            val sym = Regex("\\S+$").find(before)?.value
            if (sym != null && !undoTracker.isSuppressed(sym) && pluginMap.containsKey(sym)) {
                token = sym
                expandedText = pluginMap[sym]?.let { PluginTemplates.expand(it, clipboard = firstTextClip()) }
            }
        }
        val t = token ?: return false
        val text = expandedText ?: return false
        if (text == t) return false
        val committed = "$text "
        val startOffset = if (fromComposing) {
            composingStart.takeIf { it >= 0 } ?: selectionStart()
        } else {
            if (expSelStart >= t.length) expSelStart - t.length else -1
        }
        ic.beginBatchEdit()
        if (fromComposing) {
            // Atomically replace composing span so expSelStart stays exact and no spurious selection jump clears undo
            icCommit(ic, committed)
        } else {
            if (composing.isNotEmpty()) {
                ic.finishComposingText()
                composing = ""
                composingStart = -1
            }
            icDeleteBefore(ic, t.length)
            icCommit(ic, committed)
        }
        ic.endBatchEdit()
        recordUndo(t, committed, startOffset)
        autoSpace = false
        lastActionWasSpace = false
        lastCommittedWord = text.substringAfterLast(' ')
        lastTypedChar = ' '
        schedulePredictions()
        return true
    }

    private fun typeSpace() {
        val ic = currentInputConnection ?: return
        glideWord = false
        if (ScriptHost.has("space") && ScriptHost.cancelled("space")) return
        if (kb.numberPad) {
            icCommit(ic, " ")
            return
        }
        android.util.Log.d("ShiftDebug", "typeSpace shift=${kb.shift} autoShift=$autoShift selectMode=${kb.selectMode}")
        // Shift+Space — selection mode (as in FUTO): a manual one-shot Shift followed by Space enters
        // the selection and grabs the first word at once, so the gesture is visible immediately.
        // The auto-capitalization Shift and CAPS LOCK don't trigger it, so typing in caps keeps its spaces.
        if (kb.shift == ShiftState.SINGLE && !autoShift && !kb.selectMode) {
            kb.shift = ShiftState.OFF
            toggleSelectionMode()
            spaceSelectWord()
            return
        }
        if (Cjk.isCjk(kb.language.composer) && composing.isNotEmpty() && rawComposing.isNotEmpty()) {
            commitCjk(ic, 0)
            schedulePredictions()
            return
        }
        if (tryExpandShortcut(ic)) {
            tokenHasSymbol = false
            return
        }
        tokenHasSymbol = false
        val now = SystemClock.uptimeMillis()
        if (composing.isEmpty() && lastActionWasSpace && settings.doubleSpacePeriod &&
            now - lastSpaceTime < 450L && charBeforeSpace?.isLetterOrDigit() == true && !autoSpace
        ) {
            ic.beginBatchEdit()
            icDeleteBefore(ic, 1)
            icCommit(ic, ". ")
            ic.endBatchEdit()
            undo = null
            lastActionWasSpace = false
            requestAutoCap()
            schedulePredictions()
            return
        }
        val prevChar = if (autoSpace && composing.isEmpty()) charBeforeAutoSpace else composing.lastOrNull() ?: lastTypedChar
        if (composing.isNotEmpty()) {
            commitWithBoundary(ic, " ")
        } else if (autoSpace) {
            autoSpace = false // the space after the suggestion is already there
        } else {
            val wordBefore = ic.getTextBeforeCursor(32, 0)?.toString()?.takeIf { it.isNotEmpty() && !it.endsWith(" ") }?.split(Regex("\\s+"))?.lastOrNull().orEmpty()
            val contraction = GrammarAndAutocorrectProcessor.checkContractionOnSpace(wordBefore, settings.smartContractionAutocorrect)
            if (contraction != null && wordBefore.isNotEmpty() && !undoTracker.isSuppressed(wordBefore) && !WordPredictorEngine.isCorrectionRejected(kb.language, wordBefore)) {
                val startOffset = if (expSelStart >= wordBefore.length) expSelStart - wordBefore.length else -1
                val committed = "$contraction "
                ic.beginBatchEdit()
                icDeleteBefore(ic, wordBefore.length)
                icCommit(ic, committed)
                ic.endBatchEdit()
                GrammarAndAutocorrectProcessor.lastRevertState = null
                recordUndo(wordBefore, committed, startOffset)
                lastActionWasSpace = true
                lastSpaceTime = now
                schedulePredictions()
                return
            }
            icCommit(ic, " ")
            undoTracker.clearAll()
            GrammarAndAutocorrectProcessor.lastRevertState = null
        }
        charBeforeSpace = prevChar
        if (prevChar != null && prevChar in ".!?") requestAutoCap()
        // the field itself tells whether a new sentence starts — not every app reports the cursor shift in time
        requestAutoCapNow()
        lastActionWasSpace = true
        lastSpaceTime = now
        if (kb.symbolsPage != 0 && !settings.keepSymbolPagesOpen && flags.suggestions) kb.symbolsPage = 0
        schedulePredictions()
    }

    override fun deleteBackward() {
        if (kb.emojiSearchActive && kb.panel == ActivePanel.KEYBOARD) {
            if (kb.emojiQuery.isNotEmpty()) {
                kb.emojiQuery = kb.emojiQuery.dropLast(1)
            }
            return
        }
        kb.pendingSuggestionAction = null
        val inputConn = currentInputConnection
        val revert = GrammarAndAutocorrectProcessor.handleBackspaceRevert(settings.backspaceUndoAutocorrect)
        if (revert != null && inputConn != null) {
            val textBefore = inputConn.getTextBeforeCursor(revert.fixedWord.length + 1, 0)?.toString().orEmpty()
            val delCount = when {
                textBefore.endsWith(revert.fixedWord + " ") -> revert.fixedWord.length + 1
                textBefore.endsWith(revert.fixedWord) -> revert.fixedWord.length
                else -> 0
            }
            if (delCount > 0) {
                inputConn.beginBatchEdit()
                icDeleteBefore(inputConn, delCount)
                icSetComposing(inputConn, revert.typedWord)
                inputConn.endBatchEdit()
                WordPredictorEngine.rejectCorrection(kb.language, revert.typedWord)
                kb.showActionToast(ActionFeedback.MSG_UNDONE)
                schedulePredictions()
                return
            }
        }
        if (inputConn != null && settings.autoPair) {
            val before = inputConn.getTextBeforeCursor(1, 0)?.firstOrNull()
            val after = inputConn.getTextAfterCursor(1, 0)?.firstOrNull()
            if (isEmptyAutoPair(before, after)) {
                inputConn.beginBatchEdit()
                try {
                    inputConn.deleteSurroundingText(1, 1)
                    if (expSelStart > 0) expect(expSelStart - 1) else expectUnknown()
                } finally {
                    inputConn.endBatchEdit()
                }
                undo = null
                schedulePredictions()
                return
            }
        }
        deletedText = null
        clearAiUndo()
        panelInput?.let { t ->
            val u = panelUndo
            panelUndo = null
            if (u != null && u.after == t) {
                kb.translatorCursor = u.cursor.coerceIn(0, u.before.length)
                panelInput = u.before
            } else if (kb.panel == ActivePanel.TRANSLATE) {
                val c = translatorCursor()
                if (c > 0) {
                    kb.translatorCursor = c - 1
                    panelInput = t.removeRange(c - 1, c)
                }
            } else if (t.isNotEmpty()) panelInput = t.dropLast(1)
            return
        }
        val ic = currentInputConnection ?: return
        if (ScriptHost.has("backspace") && ScriptHost.cancelled("backspace")) return
        lastActionWasSpace = false
        if (glideWord && composing.isNotEmpty()) {
            // a swiped word is deleted whole, as in Gboard
            glideWord = false
            icCommit(ic, "")
            schedulePredictions()
            return
        }
        glideWord = false
        if (composing.isNotEmpty()) {
            GrammarAndAutocorrectProcessor.lastRevertState = null
            val comp = kb.language.composer
            if (comp != Composer.NONE && rawComposing.isNotEmpty() && composeRaw(comp, rawComposing) == composing) {
                // erase the last key pressed: 한 → 하
                rawComposing = rawComposing.dropLast(1)
                val c = composeRaw(comp, rawComposing)
                if (c.isEmpty()) icCommit(ic, "") else icSetComposing(ic, c)
                schedulePredictions()
                return
            }
            val before = composing
            val trimmed = if (composing.length >= 2 && composing.last().isLowSurrogate()) composing.dropLast(2) else composing.dropLast(1)
            if (trimmed.isEmpty()) {
                // User deleted the entire composing word (including a reverted word) — clear any temporary suppression
                // and rejection so retyping the same word starts fresh in the composing/suggestion pipeline.
                undoTracker.suppressedToken?.let { WordPredictorEngine.clearRejection(kb.language, it) }
                WordPredictorEngine.clearRejection(kb.language, before)
                undoTracker.clearSuppressed()
                icCommit(ic, "")
            } else {
                icSetComposing(ic, trimmed)
            }
            trimTouches(before, trimmed)
            schedulePredictions()
            return
        }
        val pending = undoTracker.pending
        if (pending != null) {
            if (settings.backspaceUndoAutocorrect) {
                val beforeCursor = runCatching {
                    ic.getTextBeforeCursor(pending.committedText.length + 2, 0)?.toString()
                }.getOrNull()
                val u = undoTracker.consumeForBackspace(inputFieldId, expSelStart, expSelEnd, beforeCursor)
                if (u != null) {
                    GrammarAndAutocorrectProcessor.lastRevertState = null
                    tapWord = null
                    deletedText = null
                    val targetStart = when {
                        u.startOffset >= 0 -> u.startOffset
                        expSelStart >= u.committedText.length -> expSelStart - u.committedText.length
                        else -> -1
                    }
                    ic.beginBatchEdit()
                    icDeleteBefore(ic, u.committedText.length)
                    composingStart = targetStart
                    icSetComposing(ic, u.originalWord)
                    ic.endBatchEdit()
                    if (targetStart >= 0) expect(targetStart + u.originalWord.length) else expectUnknown()
                    autoSpace = false
                    lastActionWasSpace = false
                    tokenHasSymbol = false
                    noCorrectWord = false
                    kb.showActionToast(ActionFeedback.MSG_UNDONE)
                    schedulePredictions()
                    return
                }
            } else {
                undoTracker.clearPending()
            }
        }
        // while ⌫ is held (repeat every ~55 ms) don't read the field: an extra query to the app on every character
        val now = SystemClock.uptimeMillis()
        val repeating = now - lastDeleteAt < 250L
        lastDeleteAt = now
        if (!repeating && resumeWordAfterDelete(ic)) return
        // read the text before the cursor before ⌫: the remaining mark decides whether a capital is needed
        val beforeDelete = if (!repeating && expSelStart >= 0 && expSelStart == expSelEnd)
            runCatching { ic.getTextBeforeCursor(4, 0) }.getOrNull() else null
        autoSpace = false
        tokenHasSymbol = true
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        if (expSelStart >= 0) {
            if (expSelStart != expSelEnd) expect(min(expSelStart, expSelEnd)) else expect(max(0, expSelStart - 1))
        }
        lastTypedChar = null
        if (expSelStart == 0) requestAutoCap()
        // ⌫ up to an end-of-sentence mark — the next letter is capital; ⌫ on the mark itself — lowercase again
        val charAfterDelete = beforeDelete?.dropLast(1)?.lastOrNull()
        if (charAfterDelete != null && autoCapAllowed() && kb.shift != ShiftState.CAPS_LOCK) {
            if (charAfterDelete in ".!?…") requestAutoCap()
            else if (autoShift && kb.shift == ShiftState.SINGLE) {
                kb.shift = ShiftState.OFF
                autoShift = false
            }
        }
        schedulePredictions()
    }

    /**
      * "hello," + ⌫ → "hello" is being typed again: suggestions complete this word, and the chosen suggestion
      * replaces it entirely. The suggestion used to stick to it: "hel" + "hello" → "helhello".
     */
    private fun resumeWordAfterDelete(ic: InputConnection): Boolean {
        if (!flags.suggestions || kb.language.composer != Composer.NONE) return false
        val pos = expSelStart
        if (pos < 2 || expSelEnd != pos) return false
        val before = ic.getTextBeforeCursor(48, 0)?.toString() ?: return false
        val last = before.lastOrNull() ?: return false
        if (last.isSurrogate() || isWordLetter(last) || last.isDigit()) return false
        val rest = before.dropLast(1)
        val word = Regex("[\\p{L}\\p{M}]+(?:['’-][\\p{L}\\p{M}]+)*$").find(rest)?.value ?: return false
        // the whole word: before it is the start of the text or a non-letter
        if (rest.length > word.length && isWordLetter(rest[rest.length - word.length - 1])) return false
        val end = pos - 1
        ic.beginBatchEdit()
        ic.deleteSurroundingText(1, 0)
        ic.setComposingRegion(end - word.length, end)
        ic.endBatchEdit()
        composing = word
        composingStart = end - word.length
        rawComposing = ""
        expect(end)
        lastTypedChar = word.last()
        lastCommittedWord = Regex("([\\p{L}\\p{M}'’-]+)\\s+$").find(rest.dropLast(word.length))?.groupValues?.get(1).orEmpty()
        undo = null
        autoSpace = false
        tokenHasSymbol = false
        schedulePredictions()
        return true
    }

    private fun performEnter() {
        val ic = currentInputConnection ?: return
        if (ScriptHost.has("enter") && ScriptHost.cancelled("enter")) return
        glideWord = false
        if (Cjk.isCjk(kb.language.composer) && composing.isNotEmpty() && rawComposing.isNotEmpty()) {
            // Enter while composing commits what was typed as is: pinyin Latin or kana
            icCommit(ic, Cjk.display(kb.language.composer, rawComposing))
            rawComposing = ""
            schedulePredictions()
            return
        }
        if (composing.isNotEmpty()) {
            // Enter also corrects the last word — like space: in chats the message is sent by Enter without a trailing space
            val fix = runCatching { resolveCorrection(composing) }.getOrNull()
            if (fix != null) {
                learn(lastCommittedWord, fix)
                icCommit(ic, fix)
            } else {
                learn(lastCommittedWord, composing)
                ic.finishComposingText()
                composing = ""
                composingStart = -1
            }
        }
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        lastCommittedWord = ""
        val info = currentInputEditorInfo
        val action = (info?.imeOptions ?: 0) and EditorInfo.IME_MASK_ACTION
        val noEnterAction = info != null && (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val customAction = info?.takeIf { it.actionLabel != null }?.actionId
        val actionable = !noEnterAction && (customAction != null ||
            (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED))
        val multiline = ((info?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
        when {
            actionable -> {
                ic.performEditorAction(customAction ?: action)
                expectUnknown()
            }
            multiline -> icCommit(ic, "\n")
            else -> {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                expectUnknown()
            }
        }
        lastTypedChar = '\n'
        tokenHasSymbol = false
        requestAutoCap()
        schedulePredictions()
    }

    override fun holdEnter() {
        if (kb.panel != ActivePanel.KEYBOARD || !settings.enterHoldSend) return
        val info = currentInputEditorInfo ?: return
        if ((info.imeOptions and EditorInfo.IME_MASK_ACTION) != EditorInfo.IME_ACTION_SEND) return
        val connection = currentInputConnection ?: return
        if (ScriptHost.has("enter") && ScriptHost.cancelled("enter")) return
        // A multiline editor can advertise Send while reserving a short Enter for a newline.
        connection.performEditorAction(EditorInfo.IME_ACTION_SEND)
    }

    private fun toggleShift() {
        val wasAuto = autoShift
        autoShift = false
        val now = SystemClock.uptimeMillis()
        android.util.Log.d("ShiftDebug", "toggleShift before=${kb.shift} selectMode=${kb.selectMode} wasAuto=$wasAuto dt=${now - lastShiftTime}")
        // in selection mode a Shift tap ends the selection (as in Gboard) — Caps Lock, if the
        // selection began under it, comes back so caps typing continues seamlessly
        if (kb.selectMode) {
            lastShiftTime = 0L
            toggleSelectionMode()
            schedulePredictions()
            return
        }
        // double-tap Shift — CAPS LOCK, as in FUTO's KeyboardState.onShiftTapForShiftLockTimer:
        // the second press within the window TOGGLES the lock (a tap right after locking unlocks,
        // a tap right after unlocking locks). The window is a bit wider than FUTO's 300 ms so a
        // relaxed double-tap lands inside it too.
        if (now - lastShiftTime < 450L) {
            lastShiftTime = 0L
            kb.shift = if (kb.shift == ShiftState.CAPS_LOCK) ShiftState.OFF else ShiftState.CAPS_LOCK
            schedulePredictions()
            return
        }
        kb.shift = when {
            kb.shift == ShiftState.CAPS_LOCK -> ShiftState.OFF
            // a tap over the auto-capitalization Shift makes it a manual Shift, not off —
            // otherwise Shift+Space after auto-cap never sees a manual SINGLE
            kb.shift == ShiftState.SINGLE && wasAuto -> ShiftState.SINGLE
            kb.shift == ShiftState.SINGLE -> ShiftState.OFF
            else -> ShiftState.SINGLE
        }
        manualShiftOverride = (kb.shift == ShiftState.OFF)
        lastShiftTime = now
        schedulePredictions()
    }

    /** Double-tapping Shift toggles selection mode — the same as the "select" button of the editing panel. */
    private fun toggleSelectionMode() {
        if (flags.isPassword || kb.panel != ActivePanel.KEYBOARD) return
        kb.selectMode = !kb.selectMode
        val ic = currentInputConnection
        if (kb.selectMode) {
            // selection and composing don't coexist: finish the composing word so Shift+arrows work from a clean cursor
            selCaps = kb.shift == ShiftState.CAPS_LOCK
            if (kb.shift == ShiftState.SINGLE) kb.shift = ShiftState.OFF
            autoShift = false
            if (ic != null) finishComposing(ic)
            undo = null
            autoSpace = false
            lastCommittedWord = ""
            kb.suggestions = SuggestionChipModel.EMPTY_ROW
            selTracked = null
            selDir = 0
            selEdgeLeft = true
        } else {
            kb.shift = if (selCaps) ShiftState.CAPS_LOCK else ShiftState.OFF
            selCaps = false
        }
        HapticsEngine.keyPress(this, inputView, settings, false)
        schedulePredictions()
    }

    /** Selected text gathered by our own gestures (space tap/swipe): in Keep the editor doesn't hand out
            the selection via getSelectedText and ExtractedText, and the clipboard needs the text when copying. */
    private var selTracked: String? = null

    /** Direction of the last selection movement (for the space tap): 1 — right, -1 — left. */
    private var selDir = 0

    /** FUTO isRightSidePointer inverted: true moves selectionStart (left/anchor side). */
    private var selEdgeLeft = true

    /** Caps Lock was on when the selection started — restored when the selection ends. */
    private var selCaps = false

    /**
     * FUTO InputLogic.cursorStep: move one side of the selection by [chars].
     * start/end may cross so reversing mid-drag stays continuous (Android keeps inverted anchor/focus).
     */
    private fun moveSelectionEdge(ic: android.view.inputmethod.InputConnection, chars: Int): Boolean {
        if (chars == 0) return true
        val ex = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
        if (ex?.text != null && ex.selectionStart >= 0 && ex.selectionEnd >= 0) {
            val text = ex.text
            val offset = ex.startOffset.coerceAtLeast(0)
            var start = ex.selectionStart.coerceIn(0, text.length)
            var end = ex.selectionEnd.coerceIn(0, text.length)
            if (start == end) selEdgeLeft = chars < 0
            if (selEdgeLeft) start = (start + chars).coerceIn(0, text.length)
            else end = (end + chars).coerceIn(0, text.length)
            val lo = minOf(start, end)
            val hi = maxOf(start, end)
            selTracked = if (hi > lo) text.subSequence(lo, hi).toString() else null
            val absStart = offset + start
            val absEnd = offset + end
            android.util.Log.d("SelDebug", "moveSelectionEdge ex chars=$chars edge=${if (selEdgeLeft) "L" else "R"} [$absStart,$absEnd)")
            runCatching { ic.setSelection(absStart, absEnd) }
            expSelStart = absStart
            expSelEnd = absEnd
            return true
        }
        // No ExtractedText (Keep / some Compose fields): use tracked caret + surrounding text
        var start = if (expSelStart >= 0) expSelStart else return false
        var end = if (expSelEnd >= 0) expSelEnd else return false
        val beforeLen = runCatching { ic.getTextBeforeCursor(10_000, 0)?.length ?: 0 }.getOrDefault(0)
        val afterLen = runCatching { ic.getTextAfterCursor(10_000, 0)?.length ?: 0 }.getOrDefault(0)
        val selLen = abs(end - start)
        // When collapsed, beforeLen is the absolute caret; with a selection, before is left of the range
        val maxPos = if (start == end) beforeLen + afterLen else beforeLen + selLen + afterLen
        if (start == end) {
            start = beforeLen
            end = beforeLen
            selEdgeLeft = chars < 0
        }
        if (selEdgeLeft) start = (start + chars).coerceIn(0, maxPos)
        else end = (end + chars).coerceIn(0, maxPos)
        val lo = minOf(start, end)
        val hi = maxOf(start, end)
        selTracked = when {
            hi <= lo -> null
            chars < 0 && selEdgeLeft -> runCatching { ic.getTextBeforeCursor(hi - lo, 0)?.toString() }.getOrNull()
            chars > 0 && !selEdgeLeft -> runCatching { ic.getTextAfterCursor(hi - lo, 0)?.toString() }.getOrNull()
            else -> selTracked
        }
        android.util.Log.d("SelDebug", "moveSelectionEdge fb chars=$chars edge=${if (selEdgeLeft) "L" else "R"} [$start,$end)")
        runCatching { ic.setSelection(start, end) }
        expSelStart = start
        expSelEnd = end
        return true
    }

    /** Manual one-shot Shift (not auto-cap) or CAPS LOCK — FUTO selects while either is on
            (onMovePointer: MANUAL_SHIFTED || MANUAL_SHIFT_LOCKED). A space tap under CAPS LOCK still
            types a space; selection under CAPS LOCK comes from the spacebar slide. */
    private fun shiftSelects(): Boolean =
        (kb.shift == ShiftState.SINGLE && !autoShift) || kb.shift == ShiftState.CAPS_LOCK

    /** Enter selection mode for FUTO Shift+space without touching Caps Lock typing. */
    private fun ensureSelectModeForShiftSpace() {
        if (kb.selectMode || flags.isPassword || kb.panel != ActivePanel.KEYBOARD) return
        toggleSelectionMode()
    }

    /** The next enabled language (or the previous one when direction < 0). */
    private fun toggleLanguage(direction: Int = 1) {
        val list = Languages.enabled(settings)
        if (list.size < 2) return
        // the current language may be left over from earlier typing — start from the first one then, not jump at random
        val i = list.indexOf(kb.language).let { if (it < 0) 0 else it }
        setLanguage(list[(i + (if (direction < 0) -1 else 1)).mod(list.size)])
    }

    /**
      * The system "Change language" button (in the navigation bar, in the shade, Ctrl+Space) switches the input subtype.
      * The keyboard has two subtypes but there may be more languages — so we cycle through our own languages.
     */
    override fun onCurrentInputMethodSubtypeChanged(newSubtype: android.view.inputmethod.InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        runCatching {
            // a reply to our own subtype switch on a language change
            if (Subtypes.isOwnSwitch(newSubtype)) return
            Subtypes.noteCurrent(newSubtype)
            val enabled = Languages.enabled(settings)
            val lang = Subtypes.languageOf(newSubtype, enabled, kb.language)
            if (lang != null) {
                if (lang != kb.language) {
                    if (isInputViewShown) HapticsEngine.tick(this, inputView, settings)
                    setLanguage(lang, syncSubtype = false)
                }
                return
            }
            // when picking a keyboard from the list the subtype "changes" too — cycle languages only while it is on screen
            if (!isInputViewShown || enabled.size < 2) return
            HapticsEngine.tick(this, inputView, settings)
            toggleLanguage()
        }
    }

    private fun setLanguage(lang: KeyboardLanguage, syncSubtype: Boolean = true) {
        currentInputConnection?.let { ic ->
            if (composing.isNotEmpty()) {
                learn(lastCommittedWord, composing)
                lastCommittedWord = composing
                ic.finishComposingText()
                composing = ""
                composingStart = -1
            }
        }
        rawComposing = ""
        undo = null
        if (kb.language == lang) return
        // a language change on the symbols page must not fall back to letters: the input subtype restarts the window
        if (isInputViewShown && kb.symbolsPage != 0) {
            keepSymbolsPageFor = currentInputEditorInfo?.let(::fieldKey) ?: KEEP_PAGE_ANY_FIELD
        }
        kb.language = lang
        if (!lang.hasCase && kb.shift == ShiftState.SINGLE) kb.shift = ShiftState.OFF
        WordPredictorEngine.prepare(this, lang)
        Cjk.prepare(this, lang)
        // the app's spell-check follows the subtype — switch it together with the language
        if (syncSubtype) Subtypes.switchTo(this, lang)
        Languages.setActive(this, lang.id)
        schedulePredictions()
        ScriptHost.emit("language", lang.id)
    }

    // ------------------------------------------------------------------ KeyboardActions

    private var typingStats: TypingStats? = null

    override fun keyDown(key: KeyModel) {
        val feature = when (key.type) {
            KeyType.SPACE -> HapticFeature.SPACE
            KeyType.ENTER -> HapticFeature.ENTER
            KeyType.BACKSPACE -> HapticFeature.DELETE
            KeyType.SHIFT -> HapticFeature.SHIFT
            else -> HapticFeature.KEY
        }
        val special = feature != HapticFeature.KEY
        HapticsEngine.keyPress(this, inputView, settings, special, feature)
        if (ScriptHost.has("press") && !flags.isPassword) {
            ScriptHost.emit("press", mapOf("label" to KeyboardGeometry.nameOf(key), "type" to key.type.name.lowercase()))
        }
        if (ScriptHost.has("typing") && !ScriptHost.privateMode) {
            val stats = typingStats ?: TypingStats().also { typingStats = it }
            val kind = when (key.type) {
                KeyType.SPACE -> "space"
                KeyType.BACKSPACE -> "backspace"
                KeyType.ENTER -> "enter"
                KeyType.SHIFT -> "shift"
                KeyType.CHARACTER -> "letter"
                else -> "other"
            }
            ScriptHost.emit("typing", stats.press(kind, SystemClock.uptimeMillis()))
        } else {
            typingStats = null
        }
    }

    override fun keyUp() = HapticsEngine.release(this, settings)

    override fun keyTick() = HapticsEngine.tick(this, inputView, settings, HapticFeature.LONG_PRESS)

    override fun commitKey(key: KeyModel, text: String) {
        deletedText = null
        clearAiUndo()
        // an error in handling one key press (field, dictionary, mod) must not bring down the whole keyboard
        try {
            commitKeySafe(key, text)
        } catch (e: RuntimeException) {
            android.util.Log.e("SolariumKeyboard", "key ${key.type} failed", e)
            recoverInputState()
        }
    }

    /** After a crash — forget what was being typed: the next key press starts from a clean state. */
    private fun recoverInputState() {
        runCatching { currentInputConnection?.finishComposingText() }
        composing = ""
        composingStart = -1
        rawComposing = ""
        undo = null
        autoSpace = false
        tapWord = null
        expectUnknown()
        runCatching { schedulePredictions() }
    }

    private fun commitKeySafe(key: KeyModel, text: String) {
        if (kb.emojiSearchActive && kb.panel == ActivePanel.KEYBOARD) {
            when (key.type) {
                KeyType.CHARACTER -> {
                    kb.emojiQuery += text
                    return
                }
                KeyType.SPACE -> {
                    kb.emojiQuery += " "
                    return
                }
                KeyType.ENTER -> {
                    kb.emojiSearchActive = false
                    return
                }
                KeyType.BACKSPACE -> {
                    deleteBackward()
                    return
                }
                else -> {}
            }
        }
        // FUTO's onPressKey: any key other than Shift cancels the double-tap-to-caps-lock window,
        // so the window is always measured from the immediately previous Shift press
        if (key.type != KeyType.SHIFT) lastShiftTime = 0L
        // any key press changes the text — the word under the cursor and its bounds are no longer valid
        tapWord = null
        if ((toolsAfterPanel || kb.toolbarOpen) && kb.panel == ActivePanel.KEYBOARD &&
            (key.type == KeyType.CHARACTER || key.type == KeyType.SPACE)
        ) {
            toolsAfterPanel = false
            kb.toolbarOpen = false
        }
        if (kb.fieldEmpty && panelInput == null && (key.type == KeyType.CHARACTER || key.type == KeyType.SPACE)) kb.fieldEmpty = false
        if (key.type in OFFER_BREAKERS && panelInput == null && kb.clipOffer != null) {
            if (settings.clipboardHideOnType) {
                clearClipOffer()
            } else if (key.type == KeyType.CHARACTER && text.any { it.isLetterOrDigit() } &&
                settings.clipboardCompactOffer != "OFF" && !kb.clipOfferSecret
            ) {
                kb.clipOfferCollapsed = true
            } else if (kb.clipOffer?.let { isTemporaryClipOffer(it) } == true) {
                clearClipOffer()
            }
        }
        when (key.type) {
            KeyType.CHARACTER -> {
                // a command key from a plugin layout
                key.action?.let { if (ScriptHost.runCommand(it)) return }
                // ordinary typing leaves selection mode: the text replaces the selection, as in any editor
                if (kb.selectMode) {
                    kb.selectMode = false
                    selTracked = null
                }
                val typingShift = kb.shift
                shiftBeforeKey = typingShift
                val pi = panelInput
                val typed = if (pi == null && ScriptHost.has("key") && !flags.isPassword) {
                    ScriptHost.filterKey(text) ?: return
                } else text
                if (typingShift == ShiftState.SINGLE && typed.any { isWordLetter(it) || it.isDigit() }) {
                    kb.shift = ShiftState.OFF
                }
                if (pi != null) {
                    if (kb.panel == ActivePanel.TRANSLATE) {
                        val c = translatorCursor()
                        when {
                            kb.language.id == "my" -> {
                                val e = MyanmarInput.edit(pi.substring(0, c), text, settings.myanmarVisual, myanmarPending)
                                myanmarPending = e.pending
                                translatorReplace(c - e.delete, c, e.insert)
                            }
                            text == "-" && c > 0 && pi[c - 1] == '-' && settings.dashMerge -> translatorReplace(c - 1, c, "—")
                            else -> translatorInsert(text)
                        }
                    } else panelInput = if (kb.language.id == "my") {
                        val e = MyanmarInput.edit(pi, text, settings.myanmarVisual, myanmarPending)
                        myanmarPending = e.pending
                        pi.dropLast(e.delete) + e.insert
                    } else if (text == "-" && pi.endsWith('-') && settings.dashMerge) pi.dropLast(1) + "—" else pi + text
                } else {
                    if (typed.isNotEmpty() && (kb.language.id != "my" || !typeMyanmar(typed))) typeCharacter(typed, pendingTouch, typingShift)
                }
                pendingTouch = null
                kb.symbolsPage = nextSymbolsPageAfterCommit(kb.symbolsPage, settings.keepSymbolPagesOpen, isNumericInputField())
            }
            KeyType.SHIFT -> toggleShift()
            KeyType.BACKSPACE -> if (text == DELETE_WORD) deleteWord() else deleteBackward()
            KeyType.MODE_SYMBOLS -> {
                kb.symbolsPage = if (kb.symbolsPage == 0) 1 else 0
                if (kb.shift == ShiftState.SINGLE && kb.symbolsPage != 0) kb.shift = ShiftState.OFF
            }
            KeyType.SYMBOLS_PAGE -> kb.symbolsPage = if (kb.symbolsPage == 1) 2 else 1
            // tap — the next language, hold — pick from the list (text = the language code)
            KeyType.GLOBE -> {
                // on the symbols page a language change returns to the letters of the new language
                if (kb.symbolsPage != 0) kb.symbolsPage = 0
                Languages.enabled(settings).firstOrNull { it.label == text }?.let { setLanguage(it) } ?: toggleLanguage()
            }
            KeyType.STICKERS -> togglePanel(ActivePanel.EMOJI)
            KeyType.SPACE -> panelInput?.let { panelSpace(it) } ?: typeSpace()
            KeyType.ENTER -> when {
                // the in-place emoji search: Enter hides the typing keyboard and shows the results
                kb.panel == ActivePanel.EMOJI && kb.emojiSearchActive -> kb.emojiSearchKeyboard = false
                kb.panel == ActivePanel.EMOJI_SEARCH -> kb.panel = ActivePanel.EMOJI
                kb.panel == ActivePanel.GIF_SEARCH -> kb.panel = ActivePanel.GIF
                kb.panel == ActivePanel.TRANSLATE && kb.translatorResult.isNotBlank() -> insertTranslation()
                kb.panel == ActivePanel.AI_PROMPT -> aiTool("send")
                kb.panel == ActivePanel.SCRIPT_INPUT -> scriptPromptDone(true)
                else -> performEnter()
            }
            KeyType.SPACER -> Unit
        }
    }

    private fun isNumericInputField(): Boolean {
        val cls = (currentInputEditorInfo?.inputType ?: 0) and InputType.TYPE_MASK_CLASS
        return cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE ||
            cls == InputType.TYPE_CLASS_DATETIME
    }

    /** How many ေ and ြ letters are waiting for the next consonant. */
    private var myanmarPending = 0

    /** true — the letter has already been inserted with a rearrangement; false — insert as usual. */
    private fun typeMyanmar(text: String): Boolean {
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(16, 0)?.toString().orEmpty()
        val e = MyanmarInput.edit(before, text, settings.myanmarVisual, myanmarPending)
        myanmarPending = e.pending
        if (e.delete == 0) return false
        ic.beginBatchEdit()
        finishComposing(ic)
        icDeleteBefore(ic, e.delete)
        icCommit(ic, e.insert)
        ic.endBatchEdit()
        schedulePredictions()
        return true
    }

    override fun keyTouch(fx: Float, fy: Float) {
        pendingTouch = KeyTouch(fx, fy)
    }

    override fun swipeSpace(direction: Int) {
        if (kb.panel == ActivePanel.TRANSLATE) {
            spaceCursor(direction)
            return
        }
        // only the swipe chosen for it in settings changes the language; the other gestures move the cursor
        when (settings.spaceSwipe) {
            "LANGUAGE", "BOTH" -> toggleLanguage(direction)
            "CURSOR" -> if (panelInput == null) moveCursor(direction)
        }
    }

    private var lastCursorTickAt = 0L

    override fun spaceCursor(direction: Int) {
        if (direction == 0) return
        if (kb.panel == ActivePanel.TRANSLATE) {
            val text = kb.translatorInput
            var cursor = translatorCursor()
            val boundaries = android.icu.text.BreakIterator.getCharacterInstance().apply { setText(text) }
            var moved = false
            repeat(abs(direction)) {
                val next = if (direction > 0) boundaries.following(cursor) else boundaries.preceding(cursor)
                if (next != android.icu.text.BreakIterator.DONE) {
                    cursor = next
                    moved = true
                }
            }
            if (moved) {
                setTranslatorCursor(cursor)
                val now = SystemClock.uptimeMillis()
                if (now - lastCursorTickAt >= 32L) {
                    lastCursorTickAt = now
                    keyTick()
                }
            }
        } else if (panelInput == null) {
            // FUTO: Shift held (manual) or select mode → space drag selects; Caps Lock does not
            if (!kb.selectMode && shiftSelects()) ensureSelectModeForShiftSpace()
            if (kb.selectMode) {
                selDir = if (direction > 0) 1 else -1
                val ic = currentInputConnection ?: return
                finishComposing(ic)
                undo = null
                autoSpace = false
                lastActionWasSpace = false
                lastCommittedWord = ""
                val chars = direction.coerceIn(-24, 24)
                val ok = moveSelectionEdge(ic, chars)
                if (!ok) {
                    expectUnknown()
                    val meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
                    val keyCode = if (chars < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                    val n = abs(chars)
                    if (n > 0) {
                        selTracked = when {
                            chars < 0 && selEdgeLeft -> runCatching { ic.getTextBeforeCursor(n, 0)?.toString() }.getOrNull()
                                ?.takeLast(n) + (selTracked ?: "")
                            chars > 0 && selEdgeLeft -> (selTracked ?: "").drop(n)
                            chars < 0 -> (selTracked ?: "").dropLast(n)
                            else -> (selTracked ?: "") + (runCatching { ic.getTextAfterCursor(n, 0)?.toString() }.getOrNull()
                                ?.take(n) ?: "")
                        }
                        if (selTracked?.isEmpty() == true) {
                            selTracked = null
                            selEdgeLeft = chars < 0
                        }
                        repeat(n) { sendChord(ic, keyCode, meta) }
                    }
                }
                val now = SystemClock.uptimeMillis()
                if (now - lastCursorTickAt >= 32L) {
                    lastCursorTickAt = now
                    HapticsEngine.tick(this, inputView, settings)
                }
                schedulePredictions()
            } else moveCursor(direction)
        }
    }

    /** A space tap in selection mode: move the live edge by one word (FUTO-style). */
    override fun spaceSelectWord() {
        // KeyView treats manual Shift like selectMode for the space gesture; enter for real here
        if (!kb.selectMode && shiftSelects()) ensureSelectModeForShiftSpace()
        if (!kb.selectMode) return
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        lastCommittedWord = ""
        val ex = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
        var handled = false
        if (ex?.text != null && ex.selectionStart >= 0 && ex.selectionEnd >= 0) {
            val text = ex.text
            val start = ex.selectionStart.coerceIn(0, text.length)
            val end = ex.selectionEnd.coerceIn(0, text.length)
            var dir = if (selDir != 0) selDir else -1
            fun wordChars(d: Int): Int {
                val from = when {
                    start == end -> start
                    selEdgeLeft -> start
                    else -> end
                }
                val bi = android.icu.text.BreakIterator.getWordInstance().apply { setText(text) }
                // FUTO getWordBoundarySteps: skip the whitespace hugging the anchor first, then the
                // whole word — so a tap after a typed space grabs the word, not the lone space.
                return if (d < 0) {
                    var stop = from
                    while (stop > 0 && text[stop - 1] <= ' ') stop--
                    val bound = if (stop > 0) bi.preceding(stop).takeIf { it != android.icu.text.BreakIterator.DONE } ?: 0 else 0
                    bound - from
                } else {
                    var stop = from
                    while (stop < text.length && text[stop] <= ' ') stop++
                    val bound = if (stop < text.length) bi.following(stop).takeIf { it != android.icu.text.BreakIterator.DONE } ?: text.length else text.length
                    bound - from
                }
            }
            var chars = wordChars(dir)
            if (chars == 0) {
                dir = -dir
                chars = wordChars(dir)
            }
            if (chars != 0) {
                handled = moveSelectionEdge(ic, chars)
                if (handled) selDir = dir
                android.util.Log.d("SelDebug", "spaceSelectWord dir=$dir chars=$chars ok=$handled")
            }
        }
        if (!handled) {
            val meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
            var dir = if (selDir != 0) selDir else -1
            fun compute(d: Int): Pair<String, Int> {
                return if (d < 0) {
                    val before = runCatching { ic.getTextBeforeCursor(200, 0)?.toString().orEmpty() }.getOrDefault("")
                    val bi = android.icu.text.BreakIterator.getWordInstance().apply { setText(before) }
                    var stop = before.length
                    while (stop > 0 && before[stop - 1] <= ' ') stop--
                    val start = if (stop > 0) bi.preceding(stop).takeIf { it != android.icu.text.BreakIterator.DONE } ?: 0 else 0
                    Pair(before.substring(start), (before.length - start).coerceAtLeast(1))
                } else {
                    val after = runCatching { ic.getTextAfterCursor(200, 0)?.toString().orEmpty() }.getOrDefault("")
                    val bi = android.icu.text.BreakIterator.getWordInstance().apply { setText(after) }
                    var stop = 0
                    while (stop < after.length && after[stop] <= ' ') stop++
                    val end = if (stop < after.length) bi.following(stop).takeIf { it != android.icu.text.BreakIterator.DONE } ?: after.length else after.length
                    Pair(after.substring(0, minOf(end, after.length)), end.coerceAtLeast(1))
                }
            }
            var (chunk, steps) = compute(dir)
            if (chunk.isEmpty()) {
                dir = -dir
                val r = compute(dir)
                chunk = r.first
                steps = r.second
            }
            if (chunk.isNotEmpty()) {
                selDir = dir
                if (dir < 0) selTracked = chunk + (selTracked ?: "") else selTracked = (selTracked ?: "") + chunk
                android.util.Log.d("SelDebug", "spaceSelectWord fb dir=$dir chunk='$chunk'")
                repeat(steps) { sendChord(ic, if (dir < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT, meta) }
            }
        }
        HapticsEngine.tick(this, inputView, settings)
        schedulePredictions()
    }

    override fun spaceCursorVertical(direction: Int) {
        if (direction == 0 || kb.panel == ActivePanel.TRANSLATE || panelInput != null) return
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        lastCommittedWord = ""
        expectUnknown()
        val keyCode = if (direction > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        // Select vertically only in select mode / manual Shift — never via Caps Lock
        if (!kb.selectMode && shiftSelects()) ensureSelectModeForShiftSpace()
        if (kb.selectMode) {
            repeat(abs(direction).coerceAtMost(12)) {
                sendChord(ic, keyCode, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
            }
        } else repeat(abs(direction).coerceAtMost(12)) { sendDownUpKeyEvents(keyCode) }
        val now = SystemClock.uptimeMillis()
        if (now - lastCursorTickAt >= 32L) {
            lastCursorTickAt = now
            HapticsEngine.tick(this, inputView, settings)
        }
        schedulePredictions()
    }

    override fun swipeSpaceVertical(direction: Int) = toggleLanguage(direction)

    private fun finishComposing(ic: InputConnection) {
        if (composing.isEmpty()) return
        learn(lastCommittedWord, composing)
        ic.finishComposingText()
        composing = ""
        composingStart = -1
    }

    private fun moveCursor(steps: Int) {
        if (steps == 0) return
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        lastCommittedWord = ""
        expectUnknown()
        val movedDirect = runCatching {
            val et = ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0)
            if (et != null && et.text != null && et.selectionEnd >= 0) {
                val target = (et.selectionEnd + steps).coerceIn(0, et.text.length)
                ic.setSelection(target, target)
            } else false
        }.getOrDefault(false)
        if (!movedDirect) {
            val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            repeat(abs(steps).coerceAtMost(24)) { sendDownUpKeyEvents(keyCode) }
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastCursorTickAt >= 32L) {
            lastCursorTickAt = now
            HapticsEngine.tick(this, inputView, settings)
        }
        schedulePredictions()
    }

    private fun deleteWord() {
        if (kb.panel == ActivePanel.TRANSLATE) {
            val t = kb.translatorInput
            val c = translatorCursor()
            if (c > 0) {
                val n = Regex("(\\S+\\s*|\\s+)$").find(t.substring(0, c))?.value?.length ?: 1
                kb.translatorCursor = (c - n).coerceAtLeast(0)
                panelInput = t.removeRange(c - n, c)
            }
            return
        }
        panelInput?.let { t ->
            if (t.isNotEmpty()) panelInput = t.trimEnd().substringBeforeLast(' ', "").let { if (it.isEmpty()) "" else "$it " }
            return
        }
        val ic = currentInputConnection ?: return
        lastActionWasSpace = false
        undo = null
        autoSpace = false
        if (composing.isNotEmpty()) {
            icCommit(ic, "")
            rawComposing = ""
            schedulePredictions()
            return
        }
        if (!ic.getSelectedText(0).isNullOrEmpty()) {
            ic.commitText("", 1)
            expectUnknown()
            schedulePredictions()
            return
        }
        val before = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        if (before.isEmpty()) return
        val n = Regex("(\\S+\\s*|\\s+)$").find(before)?.value?.length ?: 1
        icDeleteBefore(ic, n)
        if (expSelStart == 0 || before.length == n) requestAutoCap()
        schedulePredictions()
    }

    // ------------------------------------------------------------------ selection by swiping on ⌫

    /** Один символ перед курсором — для посимвольного свайпа по ⌫ там, где якорь недоступен. */
    private fun deleteChar() {
        if (kb.panel == ActivePanel.TRANSLATE) {
            val t = kb.translatorInput
            val c = translatorCursor()
            if (c > 0) {
                kb.translatorCursor = (c - 1).coerceAtLeast(0)
                panelInput = t.removeRange(c - 1, c)
            }
            return
        }
        panelInput?.let { t ->
            if (t.isNotEmpty()) panelInput = t.dropLast(1)
            return
        }
        val ic = currentInputConnection ?: return
        lastActionWasSpace = false
        undo = null
        autoSpace = false
        if (composing.isNotEmpty()) {
            icCommit(ic, "")
            rawComposing = ""
            schedulePredictions()
            return
        }
        icDeleteBefore(ic, 1)
        schedulePredictions()
    }

    /** Where the cursor stood when the swipe on ⌫ began (-1 — no swipe), and the text before it. */
    /** The chunk just deleted (swipe on ⌫, selection): shown as "↶ …" in suggestions, as in Gboard. */
    private var deletedText: String? = null
    private var swipeWords = 0
    /** Свайп считает символы, а не слова (посимвольное удаление). */
    private var swipeChars = false
    /** There was already a selection before the swipe — delete it whole, don't count steps. */
    private var swipeHadSelection = false
    /** How many steps the swipe has already selected (KeyView reports the total, we move by the delta). */
    private var swipeReported = 0

    override fun backspaceSelect(words: Int) {
        swipeWords = words
        swipeChars = false
        backspaceSelectImpl(false)
    }

    override fun backspaceSelectChars(chars: Int) {
        swipeWords = chars
        swipeChars = true
        backspaceSelectImpl(true)
    }

    /** FUTO's onMoveDeletePointer: the swipe grows a live selection step by step — the editor
            highlights it as it goes — and backspaceSelectDone deletes the selected text whole. */
    private fun backspaceSelectImpl(byChar: Boolean) {
        if (panelInput != null) return
        val ic = currentInputConnection ?: return
        if (swipeReported == 0) {
            finishComposing(ic)
            rawComposing = ""
            undo = null
            autoSpace = false
            lastActionWasSpace = false
            lastCommittedWord = ""
            expectUnknown()
            swipeHadSelection = !runCatching { ic.getSelectedText(0) }.getOrNull().isNullOrEmpty()
        }
        if (swipeHadSelection) return
        // KeyView reports the total selected so far — we move the edge by the delta
        val steps = (swipeWords - swipeReported).coerceIn(-24, 24)
        if (steps == 0) return
        swipeReported = swipeWords
        if (swipeReported == 0) {
            // the swipe shrank back to nothing: a fresh step grows leftwards again
            selEdgeLeft = true
        }
        val ok = moveSelectionEdge(ic, -steps)
        if (!ok) {
            // fallback (the editor didn't hand out the text): Shift+DPAD — the editor itself moves the edge;
            // track selTracked from the text around the cursor
            val meta = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
            val n = abs(steps)
            if (n > 0) {
                selTracked = when {
                    steps < 0 && selEdgeLeft -> runCatching { ic.getTextBeforeCursor(n, 0)?.toString() }.getOrNull()
                        ?.takeLast(n) + (selTracked ?: "")
                    steps > 0 && selEdgeLeft -> (selTracked ?: "").drop(n)
                    steps < 0 -> (selTracked ?: "").dropLast(n)
                    else -> (selTracked ?: "") + (runCatching { ic.getTextAfterCursor(n, 0)?.toString() }.getOrNull()
                        ?.take(n) ?: "")
                }
                if (selTracked?.isEmpty() == true) selTracked = null
                repeat(n) { sendChord(ic, if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT, meta) }
            }
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastCursorTickAt >= 32L) {
            lastCursorTickAt = now
            HapticsEngine.tick(this, inputView, settings)
        }
        schedulePredictions()
    }

    override fun backspaceSelectDone(delete: Boolean) {
        val hadSelection = swipeHadSelection
        val reported = swipeReported
        val byChar = swipeChars
        val count = swipeWords
        swipeHadSelection = false
        swipeReported = 0
        swipeWords = 0
        selTracked = null
        panelInput?.let {
            if (delete) repeat(count) { if (byChar) deleteChar() else deleteWord() }
            return
        }
        val ic = currentInputConnection ?: return
        if (hadSelection) {
            if (delete) {
                deletedText = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()?.takeIf { it.isNotEmpty() }
                ic.commitText("", 1)
                expectUnknown()
                schedulePredictions()
            }
            return
        }
        // our own live selection: read it and delete whole, like a cut without the clipboard
        val sel = runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()?.takeIf { it.isNotEmpty() }
        if (delete) {
            if (sel.isNullOrEmpty() && reported <= 0) return
            deletedText = sel?.takeIf { it.isNotBlank() }
            ic.commitText("", 1)
            expectUnknown()
            HapticsEngine.tick(this, inputView, settings)
            schedulePredictions()
        }
    }

    override fun pickSuggestion(chip: SuggestionChipModel) {
        if (chip.isEmpty) return
        kb.pendingSuggestionAction = null
        GrammarAndAutocorrectProcessor.lastRevertState = null
        if (chip.isSaveWord) {
            val savedWord = chip.commitWord.trim()
            if (savedWord.isNotEmpty()) {
                HapticsEngine.keyPress(this, inputView, settings, false)
                WordPredictorEngine.saveUserWord(this, kb.language, savedWord)
                Toast.makeText(this, tr("“{0}” saved to dictionary", savedWord), Toast.LENGTH_SHORT).show()
                val icSave = currentInputConnection
                if (icSave != null && composing.isNotEmpty()) {
                    icCommit(icSave, "$savedWord ")
                    charBeforeAutoSpace = savedWord.lastOrNull()
                    lastCommittedWord = savedWord
                    autoSpace = true
                    lastActionWasSpace = false
                    if (kb.shift == ShiftState.SINGLE) kb.shift = ShiftState.OFF
                }
                schedulePredictions()
            }
            return
        }
        if (chip.isGrammar) {
            val ic = currentInputConnection ?: return
            val orig = chip.originalGrammarText
            val repl = chip.commitWord
            if (orig.isNotEmpty() && repl.isNotEmpty()) {
                val before = ic.getTextBeforeCursor(orig.length + 24, 0)?.toString().orEmpty()
                val edit = GrammarAndAutocorrectProcessor.applyGrammarReplacement(before, orig, repl)
                if (edit != null) {
                    val (delLen, newText) = edit
                    ic.beginBatchEdit()
                    if (composing.isNotEmpty()) {
                        ic.finishComposingText()
                        composing = ""
                        composingStart = -1
                    }
                    icDeleteBefore(ic, delLen)
                    icCommit(ic, newText)
                    ic.endBatchEdit()
                    lastCommittedWord = repl.substringAfterLast(' ')
                    HapticsEngine.keyPress(this, inputView, settings, false)
                    schedulePredictions()
                }
            }
            // Never fall through to normal chip commit — avoids appending a duplicate word if context changed
            return
        }
        if (chip.isCalculation) {
            val result = editorCalculation()
            if (result == chip.commitWord) {
                HapticsEngine.keyPress(this, inputView, settings, false)
                commitText(result)
            }
            return
        }
        if (chip.commitWord == RESTORE_DELETED) {
            val d = deletedText
            deletedText = null
            val ic = currentInputConnection
            if (d != null && ic != null) {
                HapticsEngine.keyPress(this, inputView, settings, false)
                ic.commitText(d, 1)
                expectUnknown()
                kb.showActionToast(ActionFeedback.MSG_UNDONE)
            }
            schedulePredictions()
            return
        }
        deletedText = null
        // suggestions shown by a mod with its own handler: the pick belongs to it
        val pick = scriptPick
        if (pick != null && kb.suggestions === scriptPickRow) {
            HapticsEngine.keyPress(this, inputView, settings, false)
            pick(chip.commitWord, kb.suggestions.indexOf(chip).let { listOf(1, 0, 2).getOrElse(it) { it } })
            return
        }
        if (ScriptHost.has("pick") && !flags.isPassword && ScriptHost.cancelled("pick", mapOf("word" to chip.commitWord))) return
        HapticsEngine.keyPress(this, inputView, settings, false)
        // a suggestion in the translator replaces the word under the cursor (not just the last one)
        if (kb.panel == ActivePanel.TRANSLATE) {
            val t = kb.translatorInput
            val at = panelWordAt(t, translatorCursor())
            panelUndo = null
            if (at == null) {
                translatorInsert(chip.commitWord + " ")
            } else {
                val rest = t.substring(at.end)
                val nextChar = rest.firstOrNull()
                // after the word: a space only if a new word follows, not a punctuation mark
                val sep = when {
                    nextChar == null -> " "
                    nextChar.isWhitespace() -> ""
                    nextChar in ".,!?;:…)]}\"'»" -> ""
                    else -> " "
                }
                val word = chip.commitWord
                val next = t.substring(0, at.start) + word + sep + rest
                // the cursor lands after the word (and the space) so typing can continue
                val advance = when {
                    sep.isNotEmpty() -> sep.length
                    nextChar != null && nextChar.isWhitespace() -> 1
                    else -> 0
                }
                kb.translatorCursor = at.start + word.length + advance
                panelInput = next
            }
            return
        }
        val ic = currentInputConnection ?: return
        glideWord = false
        val tw = tapWord
        if (tw != null && composing.isEmpty() && !chip.isUndo) {
            replaceTapWord(ic, tw, chip)
            return
        }
        var nextUndo: UndoAutoCorrectState? = null
        val u = undo
        if (chip.isUndo && u != null) {
            ic.beginBatchEdit()
            icDeleteBefore(ic, u.committedText.length)
            icCommit(ic, u.originalWord + " ")
            ic.endBatchEdit()
            WordPredictorEngine.rejectCorrection(kb.language, u.originalWord)
            learn("", u.originalWord, WordPredictorEngine.LEARNED_TYPO)
            lastCommittedWord = u.originalWord
            kb.showActionToast(ActionFeedback.MSG_UNDONE)
        } else {
            val typedBefore = composing
            val startOffset = composingStart.takeIf { it >= 0 } ?: selectionStart()
            var word = chip.commitWord
            // "keep as is" — don't correct this word any more
            if (chip.isKeepExact && typedBefore.isNotEmpty() && word == typedBefore) WordPredictorEngine.rejectCorrection(kb.language, word)
            if (typedBefore.isEmpty() && kb.shift != ShiftState.OFF) word = word.replaceFirstChar { it.uppercase() }
            // the cursor sits right against the word (it was moved) — the next word must not stick to it
            val glue = typedBefore.isEmpty() && ic.getTextBeforeCursor(1, 0)?.lastOrNull()?.let { isWordLetter(it) || it.isDigit() } == true
            val committed = (if (glue) " " else "") + "$word "
            icCommit(ic, committed)
            if (typedBefore.isNotEmpty() && !chip.isKeepExact && word != typedBefore) {
                nextUndo = UndoAutoCorrectState(
                    originalWord = typedBefore,
                    committedText = committed,
                    fieldId = inputFieldId,
                    startOffset = startOffset,
                    endOffset = if (startOffset >= 0) startOffset + committed.length else -1
                )
            }
            charBeforeAutoSpace = word.lastOrNull()
            // a chosen suggestion is a stronger signal than a merely typed word
            learn(lastCommittedWord, word, if (chip.isKeepExact) WordPredictorEngine.LEARNED_TYPO else 2)
            lastCommittedWord = word
        }
        undo = nextUndo
        autoSpace = true
        lastActionWasSpace = false
        if (kb.shift == ShiftState.SINGLE) kb.shift = ShiftState.OFF
        schedulePredictions()
    }

    override fun commitText(text: String) {
        commitEditorText(text)
    }

    private fun commitEditorText(text: String): Boolean {
        deletedText = null
        val ic = currentInputConnection ?: return false
        val sanitizedText = if (text.codePoints().anyMatch { it in 0x1F3FB..0x1F3FF } &&
            !EmojiRenderGuard.isSupportedSingleGlyph(text)
        ) {
            EmojiRenderGuard.stripSkinTones(text)
        } else text

        // pinyin/romaji composing first turns into characters/kana, not committed as Latin
        if (Cjk.isCjk(kb.language.composer) && composing.isNotEmpty() && rawComposing.isNotEmpty()) commitCjk(ic, 0, all = true)
        val word = composing
        if (word.isNotEmpty()) {
            learn(lastCommittedWord, word)
            lastCommittedWord = word
        }
        val committed = icCommit(ic, word + sanitizedText)
        tokenHasSymbol = true
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        schedulePredictions()
        return committed
    }

    override fun commitEmoji(emoji: String) {
        SkinTone.load(this)
        val selectedTone = emoji.codePoints().toArray().any { it in 0x1F3FB..0x1F3FF }
        val item = EmojiCatalog.item(emoji)
        if (selectedTone && item != null) SkinTone.choose(this, emoji)
        val candidate = if (selectedTone) emoji else SkinTone.apply(item, emoji)
        var committedEmoji = EmojiRenderGuard.resolveForDisplay(
            this, candidate, settings.emojiStyle, settings.emojiFontVersion
        ) ?: normalizeEmojiForRendering(candidate)

        if (committedEmoji.codePoints().anyMatch { it in 0x1F3FB..0x1F3FF } &&
            !EmojiRenderGuard.isSupportedSingleGlyph(committedEmoji)
        ) {
            committedEmoji = EmojiRenderGuard.stripSkinTones(committedEmoji)
        }

        deletedText = null
        if (settings.clipboardHideOnType && kb.clipOffer != null) clearClipOffer()
        HapticsEngine.keyPress(this, inputView, settings, false)
        EmojiRecents.add(this, committedEmoji)
        commitText(committedEmoji)
        // as in Gboard: an emoji was picked — return to letters at once, without closing the panel by hand
        if (settings.emojiReturnToKeyboard && (kb.panel == ActivePanel.EMOJI || kb.panel == ActivePanel.EMOJI_SEARCH)) {
            kb.panel = ActivePanel.KEYBOARD
            kb.emojiQuery = ""
            kb.toolbarOpen = false
        }
    }

    private var toolsAfterPanel = false

    private fun showToolsAfterPanel() {
        toolsAfterPanel = true
        kb.toolbarOpen = true
        kb.toolsDismissed = false
    }

    override fun headerMenu() {
        HapticsEngine.keyPress(this, inputView, settings, false)
        if (kb.panel != ActivePanel.KEYBOARD) {
            if (kb.panel == ActivePanel.VOICE) voice.stop()
            val wasTranslate = kb.panel == ActivePanel.TRANSLATE
            kb.panel = ActivePanel.KEYBOARD
            showToolsAfterPanel()
            if (wasTranslate) schedulePredictions()
            return
        }
        toolsAfterPanel = false
        if (settings.pinnedTools) {
            // the tools panel is pinned above the suggestions: pressing again removes it,
            // rather than opening a second identical row below
            KeyboardPrefs.edit(this) { putBoolean("pinned_tools", false) }
            kb.toolbarOpen = false
            if (kb.fieldEmpty) kb.toolsDismissed = true
        } else if (kb.toolbarOpen || (kb.fieldEmpty && !kb.toolsDismissed)) {
            // the panel opened on its own (empty field) or manually — remove it; on an empty field the suggestions remain
            kb.toolbarOpen = false
            if (kb.fieldEmpty) kb.toolsDismissed = true
        } else kb.toolbarOpen = true
    }

    override fun togglePanel(panel: ActivePanel) {
        HapticsEngine.keyPress(this, inputView, settings, false)
        val old = kb.panel
        val next = if (old == panel) ActivePanel.KEYBOARD else panel
        if (old == ActivePanel.VOICE && next != ActivePanel.VOICE) voice.stop()
        if (next == ActivePanel.CLIPBOARD) syncClipboard()
        if (next == ActivePanel.EMOJI || next == ActivePanel.EMOJI_SEARCH) EmojiCatalog.warmUp(this, now = true)
        if (next == ActivePanel.EMOJI_SEARCH) {
            kb.emojiQuery = ""
            kb.symbolsPage = 0
        }
        if (next == ActivePanel.GIF_SEARCH) {
            kb.gifQuery = ""
            kb.symbolsPage = 0
        }
        if (next == ActivePanel.AI_PROMPT) {
            kb.aiPrompt = ""
            kb.symbolsPage = 0
        }
        kb.panel = next
        if (next == ActivePanel.KEYBOARD && old != ActivePanel.KEYBOARD) showToolsAfterPanel()
        else if (next != ActivePanel.KEYBOARD && toolsAfterPanel) {
            toolsAfterPanel = false
            kb.toolbarOpen = false
        }
        if (next == ActivePanel.VOICE) {
            kb.rambler = false
            voice.start(kb.language, autoStop = settings.voiceAutoStop)
        }
        // translator or ordinary field suggestions — depending on where we now type
        if (next == ActivePanel.TRANSLATE || old == ActivePanel.TRANSLATE) schedulePredictions()
    }

    override fun toggleVoice() {
        HapticsEngine.keyPress(this, inputView, settings, true)
        if (voice.activeSession) voice.stop() else voice.start(kb.language, kb.rambler, settings.voiceAutoStop)
    }

    override fun rambler() {
        HapticsEngine.tick(this, inputView, settings)
        val s = settings
        val keys = AiKeys.of(s)
        if (kb.panel == ActivePanel.VOICE) voice.stop()
        kb.rambler = true
        kb.panel = ActivePanel.VOICE
        kb.toolbarOpen = false
        voice.start(kb.language, rambler = true, autoStop = settings.voiceAutoStop)
    }

    override fun openSettings() {
        runCatching {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun requestMicPermission() {
        MicPermissionPrompt.pending = true
        runCatching {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun requestPhotoPermission() {
        PhotoPermissionPrompt.pending = true
        runCatching {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Recognition through another app's window; the text is inserted when the field regains focus. */
    private fun launchVoiceWindow(): Boolean {
        if (!VoiceBridge.available(this)) return false
        if (!VoiceBridge.launch(this, kb.language.locale)) return false
        kb.panel = ActivePanel.KEYBOARD
        return true
    }

    /** Text from the recognition window, if it arrived while the field had no focus. */
    private fun commitPendingVoice() {
        val text = VoiceBridge.take() ?: return
        runCatching { commitVoice(text) }
    }

    private fun commitPartialVoice(text: String) {
        val ic = currentInputConnection ?: return
        var t = text.trim()
        if (t.isEmpty()) {
            ic.finishComposingText()
            return
        }
        if (kb.shift != ShiftState.OFF && kb.language.hasCase && startsSentence(currentInputEditorInfo)) {
            t = t.replaceFirstChar { it.uppercase() }
        }
        val before = runCatching { ic.getTextBeforeCursor(1, 0) }.getOrNull()?.lastOrNull()
        if (before != null && !before.isWhitespace() && before !in "([{«\"'„“" && t.first() !in ",.?!;:)") t = " $t"
        ic.setComposingText(t, 1)
    }

    /**
      * A recognised phrase: spoken punctuation & local cleanup applied cleanly, capitalised only at
      * a real sentence boundary, separated by a single space when adjacent to a word.
     */
    private fun commitVoice(text: String) {
        val ic = currentInputConnection ?: return
        ic.finishComposingText()
        composing = ""
        composingStart = -1
        var t = text.trim()
        if (t.isEmpty()) return
        val langId = if (kb.language.baseId == "en") "en" else kb.language.id.substringBefore('-')
        // a mod may replace the recognised text (a string) or refuse to insert it (false)
        if (ScriptHost.has("voice")) for (r in ScriptHost.emit("voice", mapOf("text" to t))) {
            if (r == false) return
            if (r is String) t = r.trim()
        }
        if (t.isEmpty()) return
        if (settings.voiceSpokenPunct) t = LocalSpeechClean.spokenPunctuation(t, langId)
        if (settings.voiceAutoPunct) {
            t = LocalSpeechClean.clean(t, langId)
            t = LocalSpeechClean.autoPunctuate(t, langId)
        }
        if (t.isEmpty()) return
        val atSentenceStart = kb.shift != ShiftState.OFF || startsSentence(currentInputEditorInfo)
        if (atSentenceStart && kb.language.hasCase && t.first().isLowerCase()) {
            t = t.replaceFirstChar { it.uppercase() }
        } else if (!atSentenceStart && kb.shift == ShiftState.OFF && kb.language.hasCase &&
            t.length >= 2 && t.first().isUpperCase() && t[1].isLowerCase() &&
            !(langId == "en" && (t.startsWith("I ") || t.startsWith("I'")))
        ) {
            t = t.replaceFirstChar { it.lowercase() }
        }
        val before = runCatching { ic.getTextBeforeCursor(1, 0) }.getOrNull()?.lastOrNull()
        val startsWithPunct = t.first() in ",.?!;:)\n"
        if (before != null && !before.isWhitespace() && before !in "([{«\"'„“" && !startsWithPunct) t = " $t"
        val trailing = if (t.endsWith("\n")) "" else " "
        commitText(t + trailing)
        if (kb.shift == ShiftState.SINGLE) kb.shift = ShiftState.OFF
        cleanVoice(t + trailing)
    }

    /**
      * Clean dictation, like Rambler on Pixel: the phrase goes into the field at once, while the AI in the background removes "er", repetitions and slips
      * and adds punctuation. We replace only if the phrase still sits right before the cursor (it hasn't been changed yet).
     */
    private fun cleanVoice(committed: String) {
        val s = settings
        // in Rambler mode always clean, even short phrases and with dictation cleanup off
        val rambler = kb.rambler
        if ((!s.aiVoiceCleanup && !rambler) || flags.isPassword || committed.trim().split(' ').size < (if (rambler) 2 else 3)) return
        val keys = AiKeys.of(s)
        val llm = AiFix.hasLlm(keys)
        val langId = kb.language.id.substringBefore('-')
        serviceScope.launch {
            // without an AI key — local cleanup (filler words, repetitions), no network
            val clean = if (llm) AiFix.run(this@ComposeKeyboardService, committed.trim(), keys, langId, AiTask.DICTATION)
                .getOrNull()?.first?.trim()?.takeIf { it.isNotEmpty() } ?: return@launch
            else LocalSpeechClean.clean(committed, langId).takeIf { it.isNotEmpty() } ?: return@launch
            val ic = currentInputConnection ?: return@launch
            val lead = committed.takeWhile { it == ' ' }
            val out = lead + clean + " "
            if (out == committed) return@launch
            val b = runCatching { ic.getTextBeforeCursor(committed.length, 0)?.toString() }.getOrNull()
            if (b != committed || composing.isNotEmpty()) return@launch
            ic.beginBatchEdit()
            ic.deleteSurroundingText(committed.length, 0)
            ic.commitText(out, 1)
            ic.endBatchEdit()
            expectUnknown()
        }
    }

    override fun openVoiceFallback() {
        if (launchVoiceWindow()) return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        // a keyboard with a voice mode (Google voice typing, Gboard etc.): switch straight to it
        val voiceIme = runCatching {
            imm.enabledInputMethodList.filter { it.packageName != packageName }.firstNotNullOfOrNull { ime ->
                imm.getEnabledInputMethodSubtypeList(ime, true).firstOrNull { it.mode == "voice" }?.let { ime to it }
            }
        }.getOrNull()
        if (voiceIme != null && Build.VERSION.SDK_INT >= 28) {
            runCatching { switchInputMethod(voiceIme.first.id, voiceIme.second) }.onSuccess { return }
        }
        // nothing to recognise with at all — offer to install Google speech recognition
        val store = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=com.google.android.tts"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { startActivity(store) }.isSuccess) {
            Toast.makeText(this, tr("Install “Speech Recognition & Synthesis from Google”"), Toast.LENGTH_LONG).show()
            return
        }
        imm.showInputMethodPicker()
    }

    override fun hideKeyboard() {
        requestHideSelf(0)
    }

    override fun clearClipboard() {
        clipClearedInSession = true
        val keep = kb.pinnedClips.toSet()
        kb.clipboard.filter { it !in keep }.forEach {
            removedClipsInSession += it
            ClipImages.delete(it)
            ClipStore.forget(it)
        }
        kb.clipboard.retainAll(keep)
        if (kb.clipOffer?.let { it !in keep } == true) clearClipOffer()
        markCurrentSystemClipDismissed()
        ClipStore.save(this, kb.clipboard, immediate = true)
    }

    override fun removeClip(text: String) {
        HapticsEngine.tick(this, inputView, settings)
        removedClipsInSession += text
        kb.clipboard.remove(text)
        if (kb.pinnedClips.remove(text)) savePinned()
        if (kb.clipOffer == text) clearClipOffer()
        if (!ClipImages.isImage(text)) {
            dismissedClipText = text
            dataPrefs().edit().putString("dismissed_clip_text", text).apply()
        }
        markCurrentSystemClipDismissed()
        ClipImages.delete(text)
        ClipStore.forget(text)
        ClipStore.save(this, kb.clipboard, immediate = true)
    }

    private fun markCurrentSystemClipDismissed() {
        runCatching {
            val clip = clipboardManager?.primaryClip ?: return
            if (clip.itemCount == 0) return
            val desc = clip.description
            val stamp = if (Build.VERSION.SDK_INT >= 26) desc?.timestamp ?: 0L else 0L
            val currentText = clip.getItemAt(0)?.coerceToText(this)?.toString()?.trim()
            val ed = dataPrefs().edit()
            if (stamp != 0L) {
                lastClipStamp = stamp
                ed.putLong("last_clip_stamp", stamp)
            }
            if (!currentText.isNullOrEmpty()) {
                dismissedClipText = currentText
                ed.putString("dismissed_clip_text", currentText)
            }
            ed.apply()
        }
    }

    fun showActionToast(message: String, wasCleaned: Boolean = false) {
        val finalMsg = if (wasCleaned) ActionFeedback.MSG_CLEAN_PASTE else message
        when (finalMsg) {
            ActionFeedback.MSG_COPIED -> UsageStatsRepository.record(this, UsageAction.COPY)
            ActionFeedback.MSG_CUT -> UsageStatsRepository.record(this, UsageAction.CUT)
            ActionFeedback.MSG_ALL_SELECTED -> UsageStatsRepository.record(this, UsageAction.SELECT_ALL)
            ActionFeedback.MSG_UNDONE -> UsageStatsRepository.record(this, UsageAction.UNDO)
            ActionFeedback.MSG_REDONE -> UsageStatsRepository.record(this, UsageAction.REDO)
            ActionFeedback.MSG_PASTED -> UsageStatsRepository.recordPaste(this, wasCleaned = false)
            ActionFeedback.MSG_CLEAN_PASTE -> UsageStatsRepository.recordPaste(this, wasCleaned = true)
        }
        kb.showActionToast(finalMsg)
    }

    /** A pasted entry moves to the top — the most recently used are always at hand. */
    private fun bumpClip(entry: String) {
        ClipStore.touch(entry)
        val p = kb.pinnedClips.indexOf(entry)
        if (p > 0) {
            kb.pinnedClips.removeAt(p)
            kb.pinnedClips.add(0, entry)
            savePinned()
        }
        val i = kb.clipboard.indexOf(entry)
        if (i > 0) {
            kb.clipboard.removeAt(i)
            kb.clipboard.add(0, entry)
        }
        if (i >= 0 && !settings.incognito) ClipStore.save(this, kb.clipboard)
    }

    override fun commitClip(entry: String) {
        bumpClip(entry)
        if (!ClipImages.isImage(entry)) {
            val result = if (settings.autoCleanMessyPaste) SmartPasteFormatter.format(entry) else CleanPasteResult(entry, wasCleaned = false)
            if (commitPastedText(result.text)) {
                if (kb.clipOffer == entry) clearClipOffer()
                showActionToast(if (result.wasCleaned) ActionFeedback.MSG_CLEAN_PASTE else ActionFeedback.MSG_PASTED, wasCleaned = result.wasCleaned)
            }
            return
        }
        HapticsEngine.keyPress(this, inputView, settings, false)
        val info = currentInputEditorInfo ?: return
        val ic = currentInputConnection ?: return
        val mime = ClipImages.mime(entry)
        val accepts = EditorInfoCompat.getContentMimeTypes(info).any { ClipDescription.compareMimeTypes(mime, it) }
        if (!accepts) {
            Toast.makeText(this, tr("This field doesn't accept images"), Toast.LENGTH_SHORT).show()
            return
        }
        val ok = runCatching {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", ClipImages.file(entry))
            val content = InputContentInfoCompat(uri, ClipDescription("image", arrayOf(mime)), null)
            InputConnectionCompat.commitContent(ic, info, content, InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        }.getOrDefault(false)
        if (ok) {
            if (kb.clipOffer == entry) clearClipOffer()
            showActionToast(ActionFeedback.MSG_PASTED, wasCleaned = false)
        } else Toast.makeText(this, tr("Couldn't paste the image"), Toast.LENGTH_SHORT).show()
    }

    override fun commitClipRaw(entry: String) {
        bumpClip(entry)
        if (!ClipImages.isImage(entry)) {
            if (commitPastedText(entry)) {
                if (kb.clipOffer == entry) clearClipOffer()
                showActionToast(ActionFeedback.MSG_PASTED, wasCleaned = false)
            }
        }
    }

    override fun copyClip(entry: String) {
        HapticsEngine.tick(this, inputView, settings)
        val copied = if (ClipImages.isImage(entry)) {
            runCatching {
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", ClipImages.file(entry))
                val clipData = android.content.ClipData.newUri(contentResolver, "Image", uri)
                clipboardManager?.setPrimaryClip(clipData)
                true
            }.getOrDefault(false)
        } else {
            runCatching {
                clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("text", entry))
                true
            }.getOrDefault(false)
        }
        if (copied) {
            // Record the timestamp so syncClipboard does not reorder the grid while the checkmark animates
            val stamp = if (Build.VERSION.SDK_INT >= 26) clipboardManager?.primaryClip?.description?.timestamp ?: 0L else 0L
            if (stamp != 0L) {
                lastClipStamp = stamp
                dataPrefs().edit().putLong("last_clip_stamp", stamp).apply()
            }
            showActionToast(ActionFeedback.MSG_COPIED)
        }
    }

    override fun pasteClipOffer() {
        val entry = kb.clipOffer ?: return
        // a password is pasted as is: into neither the history nor "recents"
        if (kb.clipOfferSecret) {
            if (commitEditorText(entry)) {
                clearClipOffer()
                showActionToast(ActionFeedback.MSG_PASTED)
            }
        } else if (settings.clipboardHistory && !flags.isPassword && !settings.incognito) commitClip(entry)
    }

    private fun commitPastedText(text: String): Boolean {
        if (text.isEmpty()) return false
        val suffix = if (settings.clipboardSpaceAfterPaste && flags.suggestions && !text.last().isWhitespace()) " " else ""
        return commitEditorText(text + suffix)
    }

    private fun pasteFromEditorToolbar(ic: InputConnection): Boolean {
        val text = runCatching {
            val clip = clipboardManager?.primaryClip ?: return@runCatching null
            if (clip.itemCount != 1 || clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) {
                return@runCatching null
            }
            val item = clip.getItemAt(0)
            if (item.uri != null && item.text == null || item.intent != null) {
                return@runCatching null
            }
            item.coerceToText(this)?.toString()?.takeIf { it.isNotEmpty() }
        }.getOrNull()

        var cleaned = false
        var pasteText = text ?: ""
        if (text != null && settings.autoCleanMessyPaste) {
            val res = SmartPasteFormatter.format(text)
            pasteText = res.text
            cleaned = res.wasCleaned
        }

        var pasted = if (text == null || !flags.suggestions) {
            android.util.Log.d("SelDebug", "paste ctx text=$text")
            ic.performContextMenuAction(android.R.id.paste)
        } else {
            commitPastedText(pasteText).also { android.util.Log.d("SelDebug", "paste commit '$pasteText' ok=$it") }
        }
        if (!pasted) {
            val raw = runCatching { clipboardManager?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
            if (!raw.isNullOrEmpty()) {
                val res = if (settings.autoCleanMessyPaste) SmartPasteFormatter.format(raw) else CleanPasteResult(raw, wasCleaned = false)
                pasted = ic.commitText(res.text, 1)
                cleaned = res.wasCleaned
            }
        }
        if (pasted) {
            if (text != null && text.trim() == kb.clipOffer) clearClipOffer()
            showActionToast(if (cleaned) ActionFeedback.MSG_CLEAN_PASTE else ActionFeedback.MSG_PASTED, wasCleaned = cleaned)
        }
        return pasted
    }

    /** Holding Shift — CAPS LOCK: the same state the double-tap gives. */
    override fun shiftHold() {
        kb.shift = ShiftState.CAPS_LOCK
        // the hold is also a "shift press" for the double-tap window: a tap right after a hold
        // must unlock (through the toggle above), not be judged against a stale press time
        lastShiftTime = SystemClock.uptimeMillis()
        autoShift = false
        HapticsEngine.keyPress(this, inputView, settings, false)
        schedulePredictions()
    }

    override fun spaceHold() {
        if (kb.panel == ActivePanel.TRANSLATE) return
        when (settings.spaceLongAction) {
            "AI_FIX" -> aiFix()
            "LANGUAGE" -> toggleLanguage()
            "VOICE" -> togglePanel(ActivePanel.VOICE)
            "EMOJI" -> togglePanel(ActivePanel.EMOJI)
            "CLIPBOARD" -> togglePanel(ActivePanel.CLIPBOARD)
            "TOOLBAR" -> headerMenu()
            "SETTINGS" -> openSettings()
            "OFF" -> Unit
            else -> switchKeyboard()
        }
    }

    /** What the AI last inserted and what was there before: (inserted text before the cursor, previous text). */
    private var aiBackup: Pair<String, String>? = null
    private var lastAiTask: AiTask? = null
    private var lastAiInstruction: String = ""
    private var lastAiFixOnly: Boolean = false

    /** The user kept typing or closed the keyboard — there is nothing left to undo of the AI edit. */
    private fun clearAiUndo() {
        if (aiBackup == null && !kb.aiCanUndo && !kb.aiCanRetry && kb.aiStatusMessage.isEmpty()) return
        aiBackup = null
        kb.aiCanUndo = false
        kb.aiCanRetry = false
        kb.aiStatusMessage = ""
    }

    override fun aiTool(id: String) {
        when (id) {
            "prompt" -> {
                togglePanel(ActivePanel.AI_PROMPT)
                return
            }
            "retry" -> {
                if (lastAiFixOnly) aiFix()
                else lastAiTask?.let { aiRun(it, lastAiInstruction) }
                return
            }
            "undo" -> {
                val (inserted, original) = aiBackup ?: return
                val ic = currentInputConnection ?: return
                HapticsEngine.keyPress(this, inputView, settings, false)
                val b = runCatching { ic.getTextBeforeCursor(inserted.length, 0)?.toString() }.getOrNull()
                if (b != inserted) {
                    Toast.makeText(this, tr("The text changed — tap again"), Toast.LENGTH_SHORT).show()
                } else {
                    finishComposing(ic)
                    ic.beginBatchEdit()
                    ic.deleteSurroundingText(inserted.length, 0)
                    ic.commitText(original, 1)
                    ic.endBatchEdit()
                    expectUnknown()
                    kb.showActionToast(ActionFeedback.MSG_UNDONE)
                    schedulePredictions()
                }
                aiBackup = null
                kb.aiCanUndo = false
                return
            }
            "send" -> {
                val instruction = kb.aiPrompt.trim()
                if (instruction.isEmpty()) return
                kb.panel = ActivePanel.AI_WRITE
                aiRun(AiTask.CUSTOM, instruction)
            }
            else -> aiRun(AiTask.from(id), "")
        }
    }

    private fun aiRun(task: AiTask, instruction: String) {
        if (kb.aiBusy) return
        val ic = currentInputConnection ?: return
        if (flags.isPassword) return
        HapticsEngine.keyPress(this, inputView, settings, false)
        val t = runCatching {
            if (task == AiTask.CONTINUE) {
                finishComposing(ic)
                val b = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
                if (b.isBlank()) null else TextTarget(b, false, "", "", "")
            } else takeTarget(ic, "selection_or_text")
        }.getOrNull()
        if ((t == null || t.text.isBlank()) && task != AiTask.CUSTOM) {
            Toast.makeText(this, tr("No text to fix"), Toast.LENGTH_SHORT).show()
            return
        }
        val s = settings
        val keys = AiKeys.of(s)
        val contextBefore = if (t != null && t.selection) {
            runCatching { ic.getTextBeforeCursor(600, 0)?.toString().orEmpty() }.getOrDefault("")
        } else ""
        lastAiTask = task
        lastAiInstruction = instruction
        lastAiFixOnly = false
        kb.aiBusy = true
        kb.aiTask = task.id
        kb.aiCanRetry = false
        kb.aiStatusMessage = ""
        val started = SystemClock.uptimeMillis()
        serviceScope.launch {
            val r = try {
                AiFix.run(
                    this@ComposeKeyboardService, t?.text.orEmpty(), keys,
                    kb.language.id.substringBefore('-'), task, instruction, contextBefore
                ).also {
                    if (it.isSuccess) delay(MIN_AI_ANIM_MS - (SystemClock.uptimeMillis() - started))
                }
            } finally {
                kb.aiBusy = false
                kb.aiTask = ""
            }
            val c = currentInputConnection ?: return@launch
            r.onSuccess { (out0, _) ->
                val note = AiFix.lastStatusNote
                kb.aiStatusMessage = note
                if (note.isNotEmpty()) Toast.makeText(this@ComposeKeyboardService, note, Toast.LENGTH_SHORT).show()
                when {
                    // continue and write from scratch — insertion at the cursor
                    task == AiTask.CONTINUE || t == null -> {
                        finishComposing(c)
                        val before = runCatching { c.getTextBeforeCursor(1, 0)?.toString() }.getOrNull().orEmpty()
                        var out = out0
                        if (before.isNotEmpty() && !before.last().isWhitespace() && out.firstOrNull()?.let { it.isLetterOrDigit() } == true) out = " $out"
                        if (out.isBlank()) return@onSuccess
                        c.commitText(out, 1)
                        expectUnknown()
                        aiBackup = out to ""
                        kb.aiCanUndo = true
                        kb.aiDone++
                        schedulePredictions()
                    }
                    out0 == t.text -> Toast.makeText(this@ComposeKeyboardService, tr(if (task == AiTask.PROOFREAD) "No mistakes found" else "The text didn't change"), Toast.LENGTH_SHORT).show()
                    !targetStillValid(c, t) -> Toast.makeText(this@ComposeKeyboardService, tr("The text changed — tap again"), Toast.LENGTH_SHORT).show()
                    else -> {
                        replaceTarget(c, t, out0)
                        aiBackup = if (t.selection) out0 to t.text
                        else if (t.afterText.isEmpty()) (out0 + t.trailing) to (t.beforeText) else null
                        kb.aiCanUndo = aiBackup != null
                        kb.aiDone++
                    }
                }
            }.onFailure { e ->
                val msg = e.message ?: tr("Couldn't process the text")
                kb.aiStatusMessage = msg
                kb.aiCanRetry = true
                Toast.makeText(this@ComposeKeyboardService, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun aiFix() {
        if (kb.aiBusy) return
        val ic = currentInputConnection ?: return
        if (flags.isPassword) return
        HapticsEngine.keyPress(this, inputView, settings, false)
        val t = runCatching { takeTarget(ic, "selection_or_text") }.getOrNull()
        if (t == null || t.text.isBlank()) {
            Toast.makeText(this, tr("No text to fix"), Toast.LENGTH_SHORT).show()
            return
        }
        val s = settings
        val keys = AiKeys.of(s)
        lastAiFixOnly = true
        lastAiTask = AiTask.PROOFREAD
        kb.aiBusy = true
        kb.aiCanRetry = false
        kb.aiStatusMessage = ""
        val started = SystemClock.uptimeMillis()
        serviceScope.launch {
            val r = try {
                AiFix.fix(this@ComposeKeyboardService, t.text, keys, kb.language.id.substringBefore('-')).also {
                    // a quick reply — let the animation "charge up" so it doesn't flash by and vanish
                    if (it.isSuccess) delay(MIN_AI_ANIM_MS - (SystemClock.uptimeMillis() - started))
                }
            } finally {
                kb.aiBusy = false
            }
            val c = currentInputConnection ?: return@launch
            r.onSuccess { (out, _) ->
                val note = AiFix.lastStatusNote
                kb.aiStatusMessage = note
                if (note.isNotEmpty()) Toast.makeText(this@ComposeKeyboardService, note, Toast.LENGTH_SHORT).show()
                when {
                    out == t.text -> Toast.makeText(this@ComposeKeyboardService, tr("No mistakes found"), Toast.LENGTH_SHORT).show()
                    // while waiting for the reply the text was changed — don't overwrite what the user has typed since
                    !targetStillValid(c, t) -> Toast.makeText(this@ComposeKeyboardService, tr("The text changed — tap again"), Toast.LENGTH_SHORT).show()
                    else -> {
                        replaceTarget(c, t, out)
                        kb.aiDone++
                    }
                }
            }.onFailure { e ->
                val msg = e.message ?: tr("Couldn't fix the text")
                kb.aiStatusMessage = msg
                kb.aiCanRetry = true
                Toast.makeText(this@ComposeKeyboardService, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun editKey(id: String) {
        val ic = currentInputConnection ?: return
        if (id == "paste") android.util.Log.d("SelDebug", "editKey paste enter")
        if (id == "copy") android.util.Log.d("SelDebug", "editKey copy sel=${ic.getSelectedText(0)}")
        HapticsEngine.tick(this, inputView, settings)
        if (id == "select") {
            kb.selectMode = !kb.selectMode
            selTracked = null
            selDir = 0
            selEdgeLeft = true
            return
        }
        // "Done" in the action row of selection mode — just exit
        if (id == "done") {
            kb.selectMode = false
            selTracked = null
            selDir = 0
            selEdgeLeft = true
            schedulePredictions()
            return
        }
        if (id == "backspace") {
            deleteBackward()
            return
        }
        val arrow = when (id) {
            "left" -> KeyEvent.KEYCODE_DPAD_LEFT
            "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            "up" -> KeyEvent.KEYCODE_DPAD_UP
            "down" -> KeyEvent.KEYCODE_DPAD_DOWN
            "home" -> KeyEvent.KEYCODE_MOVE_HOME
            "end" -> KeyEvent.KEYCODE_MOVE_END
            else -> null
        }
        runCatching {
            if (arrow != null && kb.selectMode) {
                // an arrow with Shift — move the "live" edge of the selection by one character (the FUTO model):
                // left — the left edge, right — the right one; keys are the fallback
                if (arrow == KeyEvent.KEYCODE_DPAD_RIGHT) selDir = 1 else if (arrow == KeyEvent.KEYCODE_DPAD_LEFT) selDir = -1
                finishComposing(ic)
                val setOk = if (arrow == KeyEvent.KEYCODE_DPAD_LEFT || arrow == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    moveSelectionEdge(ic, if (arrow == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
                } else false
                if (!setOk) sendChord(ic, arrow, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
                expectUnknown()
                undo = null
                autoSpace = false
                lastCommittedWord = ""
                schedulePredictions()
            } else {
                if (id == "cut" && kb.selectMode) {
                    val selText = SelectionActions.trackedOrRead(ic, selTracked)
                    android.util.Log.d("SelDebug", "editKey cut selText='$selText'")
                    ic.performContextMenuAction(android.R.id.cut)
                    sendChord(ic, KeyEvent.KEYCODE_X, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
                    if (!selText.isNullOrEmpty()) {
                        serviceScope.launch {
                            kotlinx.coroutines.delay(300)
                            writeClip(selText)
                        }
                    }
                    showActionToast(ActionFeedback.MSG_CUT)
                } else if (id == "copy") {
                    SelectionActions.copy(ic, selTracked, clipboardManager, this)?.let { android.util.Log.d("SelDebug", "editKey copy text='$it'") }
                    showActionToast(ActionFeedback.MSG_COPIED)
                } else if (id == "paste") {
                    val rawClip = runCatching {
                        val clip = clipboardManager?.primaryClip ?: return@runCatching null
                        if (clip.itemCount != 1 || clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return@runCatching null
                        val item = clip.getItemAt(0)
                        if (item.uri != null && item.text == null || item.intent != null) return@runCatching null
                        item.coerceToText(this)?.toString()?.takeIf { it.isNotEmpty() }
                    }.getOrNull()

                    val (pasteText, wasCleaned) = if (rawClip != null && settings.autoCleanMessyPaste) {
                        val res = SmartPasteFormatter.format(rawClip)
                        res.text to res.wasCleaned
                    } else (rawClip ?: "") to false

                    if (SelectionActions.paste(ic, clipboardManager, this, selTracked) { commitPastedText(if (pasteText.isNotEmpty()) pasteText else it) }) {
                        showActionToast(if (wasCleaned) ActionFeedback.MSG_CLEAN_PASTE else ActionFeedback.MSG_PASTED, wasCleaned = wasCleaned)
                    }
                } else if (id == "deselect_all") {
                    val ext = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
                    val endPos = ext?.selectionEnd ?: 0
                    ic.setSelection(endPos, endPos)
                    kb.selectMode = false
                    selTracked = null
                    showActionToast(ActionFeedback.MSG_DESELECTED)
                } else pluginKey(ic, id)
                if (id in setOf("left", "right", "up", "down", "home", "end")) {
                    val toastMsg = when (id) {
                        "left" -> ActionFeedback.MSG_CURSOR_LEFT
                        "right" -> ActionFeedback.MSG_CURSOR_RIGHT
                        "up" -> ActionFeedback.MSG_CURSOR_UP
                        "down" -> ActionFeedback.MSG_CURSOR_DOWN
                        "home" -> ActionFeedback.MSG_HOME
                        "end" -> ActionFeedback.MSG_END
                        else -> null
                    }
                    if (toastMsg != null) showActionToast(toastMsg)
                }
                // copied or pasted — the selection is no longer needed
                if (id == "copy" || id == "paste" || id == "cut") {
                    kb.selectMode = false
                    selTracked = null
                }
            }
        }
    }

    override fun globeHold() {
        when (settings.globeLongPress) {
            "SYSTEM" -> (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker()
            "EMOJI" -> togglePanel(ActivePanel.EMOJI)
            "CLIPBOARD" -> togglePanel(ActivePanel.CLIPBOARD)
            "VOICE" -> togglePanel(ActivePanel.VOICE)
            "SETTINGS" -> openSettings()
            "ONE_HANDED" -> KeyboardPrefs.edit(this) { putString("one_handed", if (settings.oneHanded == "OFF") "RIGHT" else "OFF") }
        }
    }

    /** The "change language" button top right: cycles through the enabled languages. */
    override fun switchLanguage() {
        if (Languages.enabled(settings).size < 2) {
            Toast.makeText(this, tr("Turn on a second language in settings"), Toast.LENGTH_SHORT).show()
            return
        }
        // on the symbols page a language change returns to the letters of the new language, like the globe key
        if (kb.symbolsPage != 0) kb.symbolsPage = 0
        toggleLanguage()
    }

    override fun dismissClipOffer() {
        HapticsEngine.tick(this, inputView, settings)
        clearClipOffer()
    }

    private fun isTemporaryClipOffer(entry: String): Boolean = kb.clipOfferSecret || ClipImages.isImage(entry)

    private fun clearClipOffer() {
        kb.clipOffer = null
        kb.clipOfferSecret = false
        kb.clipOfferCollapsed = false
    }

    /** The first text entry of the clipboard — for {clipboard} templates. */
    private fun firstTextClip(): String = kb.clipboard.firstOrNull { !ClipImages.isImage(it) }.orEmpty()

    private fun addClip(entry: String, stamp: Long) {
        val s = settings
        ClipStore.touch(entry, if (stamp > 0) stamp else System.currentTimeMillis())
        if (kb.clipboard.firstOrNull() != entry) {
            kb.clipboard.remove(entry)
            kb.clipboard.add(0, entry)
            while (kb.clipboard.size > s.clipboardSize) {
                val gone = kb.clipboard.removeAt(kb.clipboard.lastIndex)
                ClipStore.forget(gone)
                if (gone !in kb.pinnedClips && gone != kb.clipOffer) ClipImages.delete(gone)
            }
        }
        ClipStore.save(this, kb.clipboard)
        // copied just now — offer to paste it (as in Gboard)
        val now = System.currentTimeMillis()
        if (!flags.isPassword && (!ClipImages.isImage(entry) || stamp > 0 && now - stamp in 0..CLIP_OFFER_MS)) {
            kb.clipOffer = entry
            kb.clipOfferSecret = false
            kb.clipOfferCollapsed = false
            clipOfferAt = stamp
        }
    }

    override fun togglePinClip(text: String) {
        HapticsEngine.tick(this, inputView, settings)
        if (!kb.pinnedClips.remove(text)) kb.pinnedClips.add(0, text)
        savePinned()
    }

    private fun savePinned() {
        val arr = JSONArray()
        kb.pinnedClips.forEach { arr.put(it) }
        dataPrefs().edit().putString("pinned_clips", arr.toString()).apply()
    }

    override fun openSuggestionAction(chip: SuggestionChipModel) {
        if (chip.isEmpty || chip.isUndo || chip.isGrammar || chip.isCalculation) return
        val word = chip.commitWord.trim()
        if (word.isEmpty() || word == RESTORE_DELETED) return
        HapticsEngine.tick(this, inputView, settings)
        val alreadySaved = WordPredictorEngine.isSavedInMyWords(this, kb.language, word)
        val canSave = !alreadySaved && word.length >= 2 && word.none { it.isWhitespace() }
        val canDelete = !chip.isSaveWord
        kb.pendingSuggestionAction = SuggestionActionPrompt(
            word = word,
            canSave = canSave,
            canDelete = canDelete
        )
    }

    override fun forgetSuggestion(word: String) {
        kb.pendingSuggestionAction = null
        if (word.isBlank()) return
        HapticsEngine.tick(this, inputView, settings)
        WordPredictorEngine.hideSuggestion(this, kb.language, word)
        if (Cjk.isCjk(kb.language.composer)) CjkUser.forget(kb.language, word)
        Toast.makeText(this, tr("“{0}” removed from suggestions", word), Toast.LENGTH_SHORT).show()
        schedulePredictions()
    }

    override fun saveSuggestionWord(word: String) {
        kb.pendingSuggestionAction = null
        val clean = word.trim()
        if (clean.length < 2) return
        HapticsEngine.tick(this, inputView, settings)
        WordPredictorEngine.saveUserWord(this, kb.language, clean)
        Toast.makeText(this, tr("“{0}” saved to dictionary", clean), Toast.LENGTH_SHORT).show()
        schedulePredictions()
    }

    override fun dismissSuggestionAction() {
        kb.pendingSuggestionAction = null
    }

    override fun runScriptButton(pluginId: String, id: String) {
        HapticsEngine.keyPress(this, inputView, settings, false)
        ScriptHost.runButton(pluginId, id)
    }

    override fun insertTranslation() {
        val result = kb.translatorResult
        if (result.isBlank()) return
        kb.translatorInput = ""
        kb.translatorCursor = 0
        kb.translatorResult = ""
        commitText("$result ")
    }

    override fun setTranslatorCursor(pos: Int) {
        if (kb.panel != ActivePanel.TRANSLATE) return
        val cursor = pos.coerceIn(0, kb.translatorInput.length)
        if (cursor == kb.translatorCursor) return
        panelUndo = null
        kb.translatorCursor = cursor
        schedulePanelPredictions()
    }

    private fun syncClipboard() {
        val s = settings
        if (s.incognito) return
        // a password from a password manager: never enters the history or mods, but is offered once for pasting
        // (hidden, as in Gboard) — including in a password field
        if (offerSecretClip()) return
        // password field: what is copied enters neither the history nor mods
        if (flags.isPassword) return
        if (!s.clipboardHistory) {
            if (kb.clipboard.isNotEmpty()) {
                kb.clipboard.clear()
                ClipStore.clear(this)
            }
            return
        }
        runCatching {
            val clip = clipboardManager?.primaryClip ?: return
            if (clip.itemCount == 0) return
            val desc = clip.description
            // passwords flagged sensitive by the system don't enter the history
            // (password managers set this flag on older Android too — always check)
            if (desc?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return
            val stamp = if (Build.VERSION.SDK_INT >= 26) desc?.timestamp ?: 0L else 0L
            // this entry has been processed already (stamp 0 — old Android: compare by content below)
            if (stamp != 0L && stamp == lastClipStamp) return
            val item = clip.getItemAt(0)
            val uri = item.uri
            val imageMime = desc?.let { d -> (0 until d.mimeTypeCount).map { d.getMimeType(it) }.firstOrNull { it.startsWith("image/") } }
            if (uri != null && imageMime != null) {
                lastClipStamp = stamp
                if (stamp != 0L) dataPrefs().edit().putLong("last_clip_stamp", stamp).apply()
                serviceScope.launch {
                    val entry = ClipImages.save(this@ComposeKeyboardService, uri, imageMime, if (stamp > 0) stamp else System.currentTimeMillis())
                    if (entry != null) addClip(entry, stamp)
                }
                return
            }
            val text = item.coerceToText(this)?.toString()?.trim()
            // while the keyboard is hidden the system may hand out an empty entry — re-read when it appears
            if (text.isNullOrEmpty()) return
            if (stamp == 0L && (kb.clipboard.firstOrNull() == text || dismissedClipText == text)) return
            lastClipStamp = stamp
            removedClipsInSession.remove(text)
            dismissedClipText = null
            dataPrefs().edit()
                .putLong("last_clip_stamp", stamp)
                .remove("dismissed_clip_text")
                .apply()
            addClip(text, stamp)
            val entry = text
            if (!ScriptHost.privateMode) ScriptHost.emit("clipboard", entry)
        }
    }

    /** true — the clipboard holds a password (the IS_SENSITIVE flag); a fresh one is offered for pasting, stored nowhere. */
    private fun offerSecretClip(): Boolean = runCatching {
        val clip = clipboardManager?.primaryClip ?: return false
        val desc = clip.description ?: return false
        if (desc.extras?.getBoolean("android.content.extra.IS_SENSITIVE") != true) return false
        val stamp = if (Build.VERSION.SDK_INT >= 26) desc.timestamp else 0L
        if (stamp != 0L && stamp == lastClipStamp) return true
        lastClipStamp = stamp
        val text = clip.getItemAt(0).coerceToText(this)?.toString()?.trim()
        val now = System.currentTimeMillis()
        if (!text.isNullOrEmpty() && stamp > 0 && now - stamp in 0..CLIP_OFFER_MS) {
            kb.clipOffer = text
            kb.clipOfferSecret = true
            kb.clipOfferCollapsed = false
            clipOfferAt = stamp
        }
        true
    }.getOrDefault(false)

    override fun commitSymbol(text: String) {
        HapticsEngine.keyPress(this, inputView, settings, false)
        commitText(text)
    }

    // ------------------------------------------------------------------ glide typing and swipe

    override fun replaceLast(old: String, new: String) {
        panelInput?.let { t ->
            if (kb.panel == ActivePanel.TRANSLATE) {
                val c = translatorCursor()
                if (c >= old.length && t.substring(c - old.length, c) == old) {
                    translatorReplace(c - old.length, c, new)
                }
                if (new.isEmpty()) kb.shift = shiftBeforeKey
                else kb.symbolsPage = nextSymbolsPageAfterCommit(kb.symbolsPage, settings.keepSymbolPagesOpen, isNumericInputField())
                return
            }
            if (t.endsWith(old)) panelInput = t.dropLast(old.length) + new
            if (new.isEmpty()) kb.shift = shiftBeforeKey
            else kb.symbolsPage = nextSymbolsPageAfterCommit(kb.symbolsPage, settings.keepSymbolPagesOpen, isNumericInputField())
            return
        }
        val ic = currentInputConnection ?: return
        // Another key may have fired before the gesture ended: don't replace someone else's letter.
        if (old.isEmpty() || ic.getTextBeforeCursor(old.length, 0)?.toString() != old) return
        ic.beginBatchEdit()
        if (composing.isNotEmpty() && composing.endsWith(old)) {
            val rest = composing.dropLast(old.length)
            if (rest.isEmpty()) icCommit(ic, "") else icSetComposing(ic, rest)
        } else {
            icDeleteBefore(ic, old.length)
        }
        if (new.isNotEmpty()) {
            typeCharacter(new)
            kb.symbolsPage = nextSymbolsPageAfterCommit(kb.symbolsPage, settings.keepSymbolPagesOpen, isNumericInputField())
        }
        ic.endBatchEdit()
        if (new.isEmpty()) {
            kb.shift = shiftBeforeKey
            schedulePredictions()
        }
    }

    override fun commitGlide(path: List<Offset>, keys: Map<Char, Offset>, keyWidth: Float, tapLetter: String?) {
        if (settings.clipboardHideOnType && kb.clipOffer != null) clearClipOffer()
        val lang = kb.language
        // the letter from the first key has already cleared single Shift — the word takes the case it had before it
        val shift = if (tapLetter != null) shiftBeforeKey else kb.shift
        // the word before the swipe: the composing word (it is about to become the previous one) or the last committed one
        val prev = if (panelInput == null) composing.ifEmpty { lastCommittedWord } else ""
        glideJob?.cancel()
        glideJob = serviceScope.launch {
            val words = withContext(Dispatchers.Default) {
                GlideDecoder.decode(path, keys, keyWidth, WordPredictorEngine.glideLexicon(lang), 3, WordPredictorEngine.glideContext(lang, prev))
            }
            if (words.isEmpty()) {
                // the word wasn't recognised — the letter it started with remains, nothing is lost
                HapticsEngine.tick(this@ComposeKeyboardService, inputView, settings)
                return@launch
            }
            insertGlideWords(words.map { w ->
                when (shift) {
                    ShiftState.CAPS_LOCK -> w.uppercase()
                    ShiftState.SINGLE -> w.replaceFirstChar { it.uppercase() }
                    ShiftState.OFF -> w
                }
            }, tapLetter)
        }
    }

    private fun insertGlideWords(words: List<String>, tapLetter: String? = null) {
        var best = words.first()
        if (ScriptHost.has("glide")) for (r in ScriptHost.emit("glide", mapOf("word" to best, "alternatives" to words))) {
            if (r == false) return
            if (r is String && r.isNotBlank()) best = r
        }
        panelInput?.let { t0 ->
            if (kb.panel == ActivePanel.TRANSLATE) {
                val c = translatorCursor()
                // the letter inserted by the tap at the start of the swipe was right before the cursor
                val remove = tapLetter != null && c >= tapLetter.length &&
                    t0.substring(c - tapLetter.length, c) == tapLetter
                val start = if (remove) c - tapLetter.length else c
                val before = t0.getOrNull(start - 1)
                val after = t0.getOrNull(c)
                val glue = if (before != null && !before.isWhitespace()) " " else ""
                val tail = if (after != null && isPanelWordChar(after)) " " else ""
                val insert = glue + best + tail
                kb.translatorCursor = start + insert.length
                panelInput = t0.substring(0, start) + insert + t0.substring(c)
                return
            }
            val t = if (tapLetter != null && t0.endsWith(tapLetter)) t0.dropLast(tapLetter.length) else t0
            panelInput = if (t.isEmpty() || t.endsWith(' ')) t + best else "$t $best"
            return
        }
        val ic = currentInputConnection ?: return
        // what stands before the word is read BEFORE the edits: in the middle of their own edit many apps return stale text
        // (still with the letter swiped away), and a second space got inserted before the word
        val removeTap = tapLetter != null && (
            (composing.isNotEmpty() && composing.endsWith(tapLetter)) ||
                (composing.isEmpty() && lastTypedChar?.toString() == tapLetter.takeLast(1)))
        val keepComposing = if (removeTap && composing.isNotEmpty()) composing.dropLast(tapLetter!!.length) else composing
        val beforeWord: Char? = if (keepComposing.isNotEmpty()) ' ' else {
            val drop = if (removeTap) tapLetter!!.length else composing.length
            val t = runCatching { ic.getTextBeforeCursor(drop + 1, 0)?.toString() }.getOrNull().orEmpty()
            t.dropLast(min(drop, t.length)).lastOrNull()
        }
        ic.beginBatchEdit()
        // remove the letter inserted by the tap at the start of the swipe — as one action with inserting the word
        if (removeTap) {
            if (composing.isNotEmpty()) {
                if (keepComposing.isEmpty()) icCommit(ic, "") else icSetComposing(ic, keepComposing)
            } else {
                icDeleteBefore(ic, tapLetter!!.length)
            }
        }
        if (composing.isNotEmpty()) {
            learn(lastCommittedWord, composing)
            lastCommittedWord = composing
            icCommit(ic, "$composing ")
        } else if (beforeWord != null && !beforeWord.isWhitespace() && beforeWord !in "([{«\"'„“/@#") {
            icCommit(ic, " ")
        }
        icSetComposing(ic, best)
        ic.endBatchEdit()
        glideWord = true
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        tokenHasSymbol = false
        if (kb.shift == ShiftState.SINGLE) kb.shift = ShiftState.OFF
        // the other candidates go into suggestions; picking one replaces the word
        predictionJob?.cancel()
        precomputed = null
        precomputedOwn = null
        precomputedFor = best
        kb.suggestions = listOf(
            words.getOrNull(1)?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY,
            SuggestionChipModel(best, best, isPrimary = true),
            words.getOrNull(2)?.let { SuggestionChipModel(it, it) } ?: SuggestionChipModel.EMPTY
        )
    }

    override fun switchKeyboard() {
        HapticsEngine.tick(this, inputView, settings)
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker()
    }

    // ------------------------------------------------------------------ plugins

    private class TextTarget(val text: String, val selection: Boolean, val beforeText: String, val afterText: String, val trailing: String)

    private fun takeTarget(ic: InputConnection, scope: String): TextTarget? {
        finishComposing(ic)
        val sel = ic.getSelectedText(0)?.toString().orEmpty()
        if (scope != "text" && scope != "word" && sel.isNotEmpty()) return TextTarget(sel, true, "", "", "")
        if (scope == "selection") return null
        if (scope == "text" || scope == "selection_or_text") {
            val b = ic.getTextBeforeCursor(20000, 0)?.toString().orEmpty()
            val a = ic.getTextAfterCursor(20000, 0)?.toString().orEmpty()
            return if (b.isEmpty() && a.isEmpty()) null else TextTarget(b + a, false, b, a, "")
        }
        val before = ic.getTextBeforeCursor(128, 0)?.toString().orEmpty()
        val m = Regex("(\\S+)(\\s*)$").find(before) ?: return null
        return TextTarget(m.groupValues[1], false, m.value, "", m.groupValues[2])
    }

    private fun targetStillValid(ic: InputConnection, t: TextTarget): Boolean = runCatching {
        if (t.selection) return ic.getSelectedText(0)?.toString() == t.text
        val b = ic.getTextBeforeCursor(t.beforeText.length, 0)?.toString().orEmpty()
        val a = if (t.afterText.isEmpty()) "" else ic.getTextAfterCursor(t.afterText.length, 0)?.toString().orEmpty()
        b == t.beforeText && a == t.afterText
    }.getOrDefault(false)

    private fun replaceTarget(ic: InputConnection, t: TextTarget, out: String) {
        ic.beginBatchEdit()
        if (t.selection) {
            ic.commitText(out, 1)
        } else {
            ic.deleteSurroundingText(t.beforeText.length, t.afterText.length)
            ic.commitText(out + t.trailing, 1)
        }
        ic.endBatchEdit()
        expectUnknown()
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        lastCommittedWord = ""
        schedulePredictions()
    }

    private fun sendChord(ic: InputConnection, code: Int, meta: Int) {
        val t = SystemClock.uptimeMillis()
        ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0, meta))
    }

    /** Selection text: getSelectedText is sometimes null (Keep), then read by bounds from ExtractedText. */
    private fun readSelection(ic: InputConnection): String? {
        runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()?.let { return it.ifEmpty { null } }
        val ex = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull() ?: return null
        val s = minOf(ex.selectionStart, ex.selectionEnd)
        val e = maxOf(ex.selectionStart, ex.selectionEnd)
        android.util.Log.d("SelDebug", "readSelection ex bounds=$s..$e text=${ex.text != null}")
        if (s < 0 || s >= e) return null
        return ex.text?.substring(s, e)?.toString()
            ?: run {
                val before = runCatching { ic.getTextBeforeCursor(s, 0)?.toString() }.getOrNull() ?: return null
                val len = e - s
                val after = runCatching { ic.getTextAfterCursor(len, 0)?.toString() }.getOrNull() ?: return null
                before + after
            }
    }

    /** Write the selection to the clipboard ourselves: performContextMenuAction(copy) in Keep puts an empty clip. */
    private fun writeClip(text: String) {
        clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("text", text))
    }

    private fun pluginKey(ic: InputConnection, key: String) {
        if (key == "enter") return performEnter()
        if (key == "delete_word") return deleteWord()
        finishComposing(ic)
        val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        when (key) {
            "tab" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_TAB)
            "left" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
            "right" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
            "up" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_UP)
            "down" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DPAD_DOWN)
            "home" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_MOVE_HOME)
            "end" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_MOVE_END)
            "escape" -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ESCAPE)
            "select_all" -> {
                ic.performContextMenuAction(android.R.id.selectAll)
                showActionToast(ActionFeedback.MSG_ALL_SELECTED)
            }
            "copy" -> {
                ic.performContextMenuAction(android.R.id.copy)
                showActionToast(ActionFeedback.MSG_COPIED)
            }
            "cut" -> {
                ic.performContextMenuAction(android.R.id.cut)
                showActionToast(ActionFeedback.MSG_CUT)
            }
            "paste" -> pasteFromEditorToolbar(ic)
            "undo" -> {
                sendChord(ic, KeyEvent.KEYCODE_Z, ctrl)
                showActionToast(ActionFeedback.MSG_UNDONE)
            }
            "redo" -> {
                sendChord(ic, KeyEvent.KEYCODE_Z, ctrl or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON)
                showActionToast(ActionFeedback.MSG_REDONE)
            }
        }
        expectUnknown()
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        lastCommittedWord = ""
        schedulePredictions()
    }

    override fun runPluginAction(pluginId: String, index: Int) {
        val plugin = PluginRepository.active.firstOrNull { it.id == pluginId } ?: return
        val a = plugin.actions.getOrNull(index) ?: return
        HapticsEngine.keyPress(this, inputView, settings, false)
        val ic = currentInputConnection ?: return
        val clip = firstTextClip()
        runCatching {
            when (a.type) {
                PluginActionType.INSERT -> {
                    val sel = ic.getSelectedText(0)?.toString().orEmpty()
                    commitText(PluginTemplates.expand(a.text, sel, clip))
                    kb.pluginStatus = "✓ ${tr(a.title)}"
                }
                PluginActionType.TRANSFORM -> {
                    val t = takeTarget(ic, a.scope)
                    if (t == null) {
                        kb.pluginStatus = tr("No text for “{0}”", tr(a.title))
                    } else {
                        replaceTarget(ic, t, PluginTransforms.apply(a, t.text))
                        kb.pluginStatus = "✓ ${tr(a.title)}"
                    }
                }
                PluginActionType.KEY -> {
                    pluginKey(ic, a.key)
                    kb.pluginStatus = "✓ ${tr(a.title)}"
                }
                PluginActionType.HTTP -> {
                    val t = takeTarget(ic, a.scope)
                    kb.pluginStatus = "⏳ ${tr(a.title)}…"
                    serviceScope.launch {
                        val r = PluginHttp.run(a, t?.text.orEmpty(), clip)
                        val ic2 = currentInputConnection ?: return@launch
                        r.onSuccess { out ->
                            if (a.output == "replace" && t != null && targetStillValid(ic2, t)) replaceTarget(ic2, t, out)
                            else commitText(out)
                            kb.pluginStatus = "✓ ${tr(a.title)}"
                        }.onFailure { kb.pluginStatus = "✕ ${tr(a.title)}: ${it.message ?: tr("network error")}" }
                    }
                }
            }
        }.onFailure { kb.pluginStatus = "✕ ${tr(a.title)}: ${it.message ?: tr("error")}" }
    }

    // ------------------------------------------------------------------ ScriptBridge: what mod scripts can do

    override fun scriptCommit(text: String) = commitText(text)

    override fun scriptDelete(before: Int, after: Int) {
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        ic.deleteSurroundingText(before, after)
        expectUnknown()
        undo = null
        autoSpace = false
        lastActionWasSpace = false
        schedulePredictions()
    }

    override fun scriptTextBefore(n: Int): String = currentInputConnection?.getTextBeforeCursor(n, 0)?.toString().orEmpty()

    override fun scriptTextAfter(n: Int): String = currentInputConnection?.getTextAfterCursor(n, 0)?.toString().orEmpty()

    override fun scriptSelected(): String = currentInputConnection?.getSelectedText(0)?.toString().orEmpty()

    override fun scriptSetSelection(start: Int, end: Int) {
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        ic.setSelection(max(0, start), max(0, end))
        expectUnknown()
        schedulePredictions()
    }

    override fun scriptKey(name: String) {
        val ic = currentInputConnection ?: return
        when (name) {
            "space" -> typeSpace()
            "backspace", "delete" -> deleteBackward()
            "shift" -> toggleShift()
            "language", "globe" -> toggleLanguage()
            else -> pluginKey(ic, name)
        }
    }

    override fun scriptLanguage(): String = kb.language.id

    override fun scriptSetLanguage(id: String): Boolean {
        val lang = Languages.byId(id) ?: return false
        setLanguage(lang)
        return true
    }

    override fun scriptShift(): String = when (kb.shift) {
        ShiftState.OFF -> "off"
        ShiftState.SINGLE -> "single"
        ShiftState.CAPS_LOCK -> "caps"
    }

    override fun scriptSetShift(state: String) {
        kb.shift = when (state.lowercase()) {
            "single", "on" -> ShiftState.SINGLE
            "caps", "lock" -> ShiftState.CAPS_LOCK
            else -> ShiftState.OFF
        }
    }

    override fun scriptField(): Map<String, Any?> {
        val info = currentInputEditorInfo
        val type = info?.inputType ?: 0
        return mapOf(
            "package" to (info?.packageName ?: ""),
            "inputType" to type,
            "password" to flags.isPassword,
            "multiLine" to ((type and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0),
            "action" to when (kb.enterAction) {
                EditorInfo.IME_ACTION_SEARCH -> "search"
                EditorInfo.IME_ACTION_SEND -> "send"
                EditorInfo.IME_ACTION_GO -> "go"
                EditorInfo.IME_ACTION_DONE -> "done"
                EditorInfo.IME_ACTION_NEXT -> "next"
                else -> "enter"
            },
            "hint" to (info?.hintText?.toString() ?: "")
        )
    }

    override fun scriptOpenPanel(id: String) {
        if (id.startsWith("plugin:")) {
            // "plugin:<plugin id>/<panel id>" — straight to the wanted tab
            val spec = id.removePrefix("plugin:")
            kb.pluginTab = if ('/' in spec) "${spec.substringBefore('/')}#p:${spec.substringAfter('/')}" else "$spec#a"
            if (kb.panel != ActivePanel.PLUGINS) togglePanel(ActivePanel.PLUGINS)
            return
        }
        val panel = when (id.lowercase()) {
            "emoji" -> ActivePanel.EMOJI
            "clipboard" -> ActivePanel.CLIPBOARD
            "translate", "translator" -> ActivePanel.TRANSLATE
            "gif" -> ActivePanel.GIF
            "voice" -> ActivePanel.VOICE
            "plugins" -> ActivePanel.PLUGINS
            else -> ActivePanel.KEYBOARD
        }
        if (panel == ActivePanel.KEYBOARD) {
            if (kb.panel == ActivePanel.VOICE) voice.stop()
            kb.panel = ActivePanel.KEYBOARD
            kb.toolbarOpen = false
        } else if (kb.panel != panel) togglePanel(panel)
    }

    override fun scriptStatus(text: String) {
        kb.pluginStatus = text
    }

    override fun scriptVibrate(ms: Int) {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= 31) (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
            vib.vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    override fun scriptClipboard(): List<String> = (kb.pinnedClips + kb.clipboard).distinct().filter { !ClipImages.isImage(it) }

    override fun scriptCopy(text: String) {
        val copied = runCatching {
            clipboardManager?.setPrimaryClip(android.content.ClipData.newPlainText("plugin", text))
            true
        }.getOrDefault(false)
        if (copied) kb.showActionToast(ActionFeedback.MSG_COPIED)
    }

    /** Suggestions a mod showed with its own pick handler, and that suggestion row itself. */
    private var scriptPick: ((String, Int) -> Unit)? = null
    private var scriptPickRow: List<SuggestionChipModel>? = null

    override fun scriptSuggestions(words: List<String>, pick: ((String, Int) -> Unit)?) {
        val w = words.filter { it.isNotBlank() }
        val row = listOf(
            w.getOrNull(1)?.let { SuggestionChipModel(it, it, isKeepExact = true) } ?: SuggestionChipModel.EMPTY,
            w.getOrNull(0)?.let { SuggestionChipModel(it, it, isPrimary = true, isKeepExact = true) } ?: SuggestionChipModel.EMPTY.copy(isPrimary = true),
            w.getOrNull(2)?.let { SuggestionChipModel(it, it, isKeepExact = true) } ?: SuggestionChipModel.EMPTY
        )
        kb.suggestions = row
        scriptPick = pick
        scriptPickRow = if (pick != null) row else null
    }

    override fun scriptHide() = requestHideSelf(0)

    /** The mod's own composing word (underlined, like normal typing): this is how mods build their own input methods. */
    override fun scriptSetComposing(text: String) {
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        ic.setComposingText(text, 1)
        expectUnknown()
    }

    override fun scriptFinishComposing() {
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        ic.finishComposingText()
        expectUnknown()
        schedulePredictions()
    }

    override fun scriptCursor(): List<Int> {
        val ic = currentInputConnection ?: return emptyList()
        val et = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull() ?: return emptyList()
        return listOf(et.startOffset + et.selectionStart, et.startOffset + et.selectionEnd)
    }

    override fun scriptAllText(): String {
        val ic = currentInputConnection ?: return ""
        val et = runCatching {
            ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest().apply { hintMaxChars = 100_000 }, 0)
        }.getOrNull()
        et?.text?.let { return it.toString() }
        return scriptTextBefore(50_000) + scriptSelected() + scriptTextAfter(50_000)
    }

    override fun scriptReplaceSelection(text: String) {
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        ic.commitText(text, 1)
        expectUnknown()
        schedulePredictions()
    }

    override fun scriptReplaceAll(text: String) {
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        ic.beginBatchEdit()
        ic.performContextMenuAction(android.R.id.selectAll)
        ic.commitText(text, 1)
        ic.endBatchEdit()
        expectUnknown()
        schedulePredictions()
    }

    /** A real key press (with Ctrl, Alt, Shift, Meta): Ctrl+Z, Ctrl+B, F5, arrows — whatever the app understands. */
    override fun scriptSendKey(code: Int, meta: Int) {
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        val now = SystemClock.uptimeMillis()
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
        expectUnknown()
    }

    override fun scriptEditorAction(name: String) {
        val ic = currentInputConnection ?: return
        finishComposing(ic)
        val action = when (name.lowercase()) {
            "search" -> EditorInfo.IME_ACTION_SEARCH
            "send" -> EditorInfo.IME_ACTION_SEND
            "go" -> EditorInfo.IME_ACTION_GO
            "next" -> EditorInfo.IME_ACTION_NEXT
            "previous" -> EditorInfo.IME_ACTION_PREVIOUS
            else -> EditorInfo.IME_ACTION_DONE
        }
        ic.performEditorAction(action)
    }

    /** An image from a mod — like an image from the clipboard: as a file in the clips folder and via commitContent. */
    override fun scriptCommitImage(bytes: ByteArray, mime: String): Boolean {
        val info = currentInputEditorInfo ?: return false
        val ic = currentInputConnection ?: return false
        if (EditorInfoCompat.getContentMimeTypes(info).none { ClipDescription.compareMimeTypes(mime, it) }) return false
        return runCatching {
            val dir = java.io.File(filesDir, "clips").apply { mkdirs() }
            dir.listFiles { f -> f.name.startsWith("mod_") && System.currentTimeMillis() - f.lastModified() > 3_600_000L }?.forEach { it.delete() }
            val ext = mime.substringAfter('/').substringBefore('+').ifEmpty { "png" }
            val f = java.io.File(dir, "mod_${System.currentTimeMillis()}.$ext")
            f.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            val content = InputContentInfoCompat(uri, ClipDescription("image", arrayOf(mime)), null)
            InputConnectionCompat.commitContent(ic, info, content, InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        }.getOrDefault(false)
    }

    /** Where to return when the mod input field closes: to the mod panel or the keyboard. */
    private var promptBack = ActivePanel.KEYBOARD

    /** Mod input field: the keyboard types into it while it is open. */
    override fun scriptPrompt(open: Boolean) {
        if (open) {
            if (kb.panel == ActivePanel.VOICE) voice.stop()
            if (kb.panel != ActivePanel.SCRIPT_INPUT) promptBack = kb.panel
            kb.symbolsPage = 0
            kb.panel = ActivePanel.SCRIPT_INPUT
            kb.toolbarOpen = false
            schedulePredictions()
        } else if (kb.panel == ActivePanel.SCRIPT_INPUT) {
            kb.panel = promptBack
        }
    }

    override fun scriptPromptDone(submit: Boolean) {
        // the handler may have opened the next field at once (a multi-step dialog) — then stay in it
        val reopened = if (submit) ScriptHost.promptSubmit() else ScriptHost.promptClosed()
        if (!reopened && kb.panel == ActivePanel.SCRIPT_INPUT) kb.panel = promptBack
    }

    override fun commitGif(gif: TenorGifResult) {
        HapticsEngine.keyPress(this, inputView, settings, false)
        val info = currentInputEditorInfo ?: return
        val ic = currentInputConnection ?: return
        val supports = EditorInfoCompat.getContentMimeTypes(info).any {
            ClipDescription.compareMimeTypes(it, "image/gif") || ClipDescription.compareMimeTypes(it, "image/*")
        }
        if (!supports) {
            commitText("${gif.fullGifUrl} ")
            Toast.makeText(this, tr("The field doesn't accept GIFs — a link was inserted"), Toast.LENGTH_SHORT).show()
            return
        }
        serviceScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(cacheDir, "gifs").apply { mkdirs() }
                    val file = File(dir, "gif_${gif.id}.gif")
                    if (!file.exists() || file.length() == 0L) {
                        URL(gif.fullGifUrl).openStream().use { input -> file.outputStream().use { input.copyTo(it) } }
                    }
                    val uri = FileProvider.getUriForFile(this@ComposeKeyboardService, "$packageName.fileprovider", file)
                    val content = InputContentInfoCompat(uri, ClipDescription(gif.title, arrayOf("image/gif")), Uri.parse(gif.fullGifUrl))
                    uri to content
                }.getOrNull()
            }
            val committed = ok != null && InputConnectionCompat.commitContent(
                ic, info, ok.second, InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null
            )
            if (!committed) commitText("${gif.fullGifUrl} ")
        }
    }
}

/**
  * An invisible 1 px surface under the keyboard window. When the keyboard blurs the app and at the same time keeps
  * redrawing (animated mods), the system (seen on Android 17, Pixel) "bakes" the app's picture
  * together with the blur into a cache and, while typing, shows that stale cache for a frame: the typed text vanishes and reappears.
  * The system does this only if there are no other layers between the app and the blurring window — this layer is that
  * "other" one: the cache is built the usual way, without blur, and the flicker goes away.
 */
private class BlurGuard(context: Context) : android.view.SurfaceView(context), android.view.SurfaceHolder.Callback {
    init {
        holder.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun paint(h: android.view.SurfaceHolder) {
        val c = runCatching { h.lockCanvas() }.getOrNull() ?: return
        try {
            // a nearly transparent pixel: the system may ignore a layer with an empty buffer
            c.drawColor(AndroidColor.argb(1, 0, 0, 0), android.graphics.PorterDuff.Mode.SRC)
        } finally {
            runCatching { h.unlockCanvasAndPost(c) }
        }
    }

    override fun surfaceCreated(holder: android.view.SurfaceHolder) = paint(holder)
    override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) = paint(holder)
    override fun surfaceDestroyed(holder: android.view.SurfaceHolder) = Unit
}
