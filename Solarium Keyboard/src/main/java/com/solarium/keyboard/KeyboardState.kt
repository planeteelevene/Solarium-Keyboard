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
// СОСТОЯНИЕ КЛАВИАТУРЫ, ДЕЙСТВИЯ И ГОЛОСОВОЙ ВВОД
// ============================================================================

@Stable
@Immutable
data class SuggestionActionPrompt(
    val word: String,
    val canSave: Boolean,
    val canDelete: Boolean
)

class KeyboardState {
    var language by mutableStateOf(KeyboardLanguage.EN)
    var shift by mutableStateOf(ShiftState.OFF)
    var symbolsPage by mutableIntStateOf(0)
    /** Поле числа или телефона: вместо букв — цифровая клавиатура. */
    var numberPad by mutableStateOf(false)
    var phoneField by mutableStateOf(false)
    /** True on numeric, PIN, phone, or date/time input fields (suppresses key pop-up previews and suggestions). */
    var numericField by mutableStateOf(false)
    private var activePanel by mutableStateOf(ActivePanel.KEYBOARD)
    var emojiRecents by mutableStateOf(emptyList<String>())
        private set
    var panel: ActivePanel
        get() = activePanel
        set(value) {
            if ((value == ActivePanel.EMOJI || value == ActivePanel.EMOJI_SEARCH) &&
                activePanel != ActivePanel.EMOJI && activePanel != ActivePanel.EMOJI_SEARCH
            ) emojiRecents = EmojiRecents.items.toList()
            // emoji search overlay stays active when switching between EMOJI panel and KEYBOARD
            if (value != ActivePanel.EMOJI && value != ActivePanel.KEYBOARD) {
                if (emojiSearchActive) {
                    emojiSearchActive = false
                    emojiQuery = ""
                }
                emojiSearchKeyboard = true
            } else if (activePanel != ActivePanel.EMOJI && activePanel != ActivePanel.KEYBOARD && activePanel != ActivePanel.EMOJI_SEARCH) {
                emojiQuery = ""
                emojiSearchActive = false
                emojiSearchKeyboard = true
            }
            activePanel = value
        }
    /** The emoji search is open right inside the panel: no page switch, the keyboard height stays as it is. */
    var emojiSearchActive by mutableStateOf(false)
    /** true — the typing keyboard is shown in the panel, false — the results grid (Enter hides the keyboard). */
    var emojiSearchKeyboard by mutableStateOf(true)
    var calculation by mutableStateOf<SuggestionChipModel?>(null)
    /** Голосовая панель открыта удержанием микрофона — режим Rambler. */
    var rambler by mutableStateOf(false)
    var toolbarOpen by mutableStateOf(true)
    var suggestions by mutableStateOf(SuggestionChipModel.EMPTY_ROW)
    var pendingSuggestionAction by mutableStateOf<SuggestionActionPrompt?>(null)
    /** Варианты китайского/японского ввода: показываются лентой вместо трёх подсказок. */
    var candidates by mutableStateOf<List<String>>(emptyList())
    var enterAction by mutableIntStateOf(EditorInfo.IME_ACTION_UNSPECIFIED)
    var translatorInput by mutableStateOf("")
    /** Позиция курсора в набранном тексте переводчика: можно вернуться и исправить любое слово. */
    var translatorCursor by mutableIntStateOf(0)
    var translatorResult by mutableStateOf("")
    var translatorLoading by mutableStateOf(false)
    var emojiQuery by mutableStateOf("")
    /** Подсказки автозаполнения (пароли, логины из Google Паролей и т. п.) — готовые View от системы. */
    var inlineSuggestions by mutableStateOf<List<View>>(emptyList())
    /** Идёт исправление текста — кнопка на панели крутится, по клавиатуре бежит сияние. */
    var aiBusy by mutableStateOf(false)
    /** Текст только что исправлен — короткая вспышка. Число растёт с каждым исправлением. */
    var aiDone by mutableIntStateOf(0)
    /** Своё указание для ИИ, которое печатается на клавиатуре (панель AI_PROMPT). */
    var aiPrompt by mutableStateOf("")
    /** Что ИИ делает сейчас (id задачи) — эта кнопка панели крутится. */
    var aiTask by mutableStateOf("")
    /** Последнюю правку ИИ можно отменить кнопкой на панели. */
    var aiCanUndo by mutableStateOf(false)
    /** Short status message shown when an AI call falls back or degrades. */
    var aiStatusMessage by mutableStateOf("")
    /** True when the last AI request failed and can be retried with one tap. */
    var aiCanRetry by mutableStateOf(false)
    /** Поле пустое: вместо подсказок — панель функций. */
    var fieldEmpty by mutableStateOf(false)
    /** На пустом поле панель функций убрали кнопкой меню — вместо неё подсказки первого слова. */
    var toolsDismissed by mutableStateOf(false)
    var symbolsSwitchTapCount by mutableIntStateOf(0)
    /** Режим выделения на панели редактирования: стрелки расширяют выделение, как с зажатым Shift. */
    var selectMode by mutableStateOf(false)
    /** Shift was turned on by auto-capitalization, not by the user (FUTO Shift+space must ignore it). */
    var autoShift by mutableStateOf(false)
    /** Temporary key height while the in-keyboard resizer is being dragged. */
    var liveKeyHeightDp by mutableStateOf<Float?>(null)
    /** Measured height of main keyboard container to hard-lock emoji search mode height. */
    var lockedKeyboardHeightPx by mutableIntStateOf(0)
    /** Временный отступ снизу, пока тянется ручка вертикального положения в режиме размера. */
    var liveBottomOffsetDp by mutableStateOf<Float?>(null)
    /** Shows the full-width keyboard resize handle until the user toggles it off. */
    var keyboardResizeMode by mutableStateOf(false)
    /** Запрос поиска GIF: набирается в строке над клавиатурой, по Enter — результаты в панели GIF. */
    var gifQuery by mutableStateOf("")
    var pluginTab by mutableStateOf("")
    var pluginStatus by mutableStateOf("")
    /** Печать свайпом разрешена в этом поле (не пароль, не почта/адрес). */
    var glideAllowed by mutableStateOf(true)
    val clipboard = mutableStateListOf<String>()
    /** Только что скопированное: предлагается вставить одним нажатием над клавиатурой. */
    var clipOffer by mutableStateOf<String?>(null)
    var clipOfferCollapsed by mutableStateOf(false)
    /** Предложенная вставка — пароль (IS_SENSITIVE): показывается точками, не сохраняется. */
    var clipOfferSecret by mutableStateOf(false)
    var passwordField by mutableStateOf(false)
    /** Закреплённые записи буфера: хранятся на диске и не стираются кнопкой «Очистить». */
    val pinnedClips = mutableStateListOf<String>()
    /** Окно клавиатуры только что появилось: панели и строка подсказок встают на место без анимаций. */
    var instantUi by mutableStateOf(true)
    /** Transient non-blocking confirmation pill shown at the top of the IME window. */
    var actionToast by mutableStateOf<ActionToastState?>(null)

    fun showActionToast(message: String) {
        actionToast = ActionFeedback.nextToast(actionToast, message)
    }

    fun dismissActionToast(id: Long? = null) {
        if (id == null || actionToast?.id == id) actionToast = null
    }
}

/** State for the self-dismissing floating action toast inside the IME window. */
@Immutable
data class ActionToastState(
    val message: String,
    val id: Long
)

/** Shared constants and pure state transitions for action toasts and copy-to-tick button feedback. */
internal object ActionFeedback {
    const val TOAST_DURATION_MS = 1200L
    const val COPY_TICK_DURATION_MS = 650L
    const val COPY_MORPH_ANIM_MS = 180
    /** Transparent non-blocking headroom above the keyboard top edge for elevated action toasts. */
    const val TOAST_HEADROOM_DP = 44f
    const val TOAST_CLEARANCE_DP = 10f

    const val MSG_UNDONE = "Undone"
    const val MSG_REDONE = "Redone"
    const val MSG_PASTED = "Pasted"
    const val MSG_CLEAN_PASTE = "Clean Paste"
    const val MSG_COPIED = "Copied"
    const val MSG_CUT = "Cut"
    const val MSG_ALL_SELECTED = "All selected"
    const val MSG_DESELECTED = "Deselected"
    const val MSG_CURSOR_LEFT = "Cursor Left"
    const val MSG_CURSOR_RIGHT = "Cursor Right"
    const val MSG_CURSOR_UP = "Cursor Up"
    const val MSG_CURSOR_DOWN = "Cursor Down"
    const val MSG_HOME = "Start of Line"
    const val MSG_END = "End of Line"
    const val MSG_RESIZE = "Resize Keyboard"
    const val MSG_FIX_LAYOUT = "Layout Fixed"
    const val MSG_ONE_HANDED = "One-Handed Mode"
    const val MSG_FLOATING = "Floating Keyboard"
    const val MSG_INCOGNITO = "Incognito Mode"
    const val MSG_HIDE = "Hide Keyboard"

    fun messageForEditAction(actionId: String): String? = when (actionId.lowercase()) {
        "undo" -> MSG_UNDONE
        "redo" -> MSG_REDONE
        "paste" -> MSG_PASTED
        "copy" -> MSG_COPIED
        "cut" -> MSG_CUT
        "select_all" -> MSG_ALL_SELECTED
        "deselect_all" -> MSG_DESELECTED
        "left" -> MSG_CURSOR_LEFT
        "right" -> MSG_CURSOR_RIGHT
        "up" -> MSG_CURSOR_UP
        "down" -> MSG_CURSOR_DOWN
        "home" -> MSG_HOME
        "end" -> MSG_END
        "resize" -> MSG_RESIZE
        "fix_layout", "case" -> MSG_FIX_LAYOUT
        "one_handed" -> MSG_ONE_HANDED
        "floating" -> MSG_FLOATING
        "incognito" -> MSG_INCOGNITO
        "hide" -> MSG_HIDE
        else -> null
    }

    /** Produces a fresh toast state with a strictly increasing id so rapid taps replace and reset cleanly. */
    fun nextToast(current: ActionToastState?, message: String): ActionToastState =
        ActionToastState(message = message, id = (current?.id ?: 0L) + 1L)

    /**
     * Resolves (backgroundArgb, foregroundArgb) for the floating action toast pill.
     * When [customArgb] is 0 ("Auto"), uses the active keyboard theme accent colours;
     * otherwise computes a high-contrast foreground colour from relative sRGB luminance.
     */
    fun resolveToastColors(customArgb: Int, fallbackBgArgb: Int, fallbackFgArgb: Int): Pair<Int, Int> {
        if (customArgb == 0) return fallbackBgArgb to fallbackFgArgb
        val bg = customArgb or (0xFF shl 24)
        val r = ((bg ushr 16) and 0xFF) / 255.0
        val g = ((bg ushr 8) and 0xFF) / 255.0
        val b = (bg and 0xFF) / 255.0
        val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
        val fg = if (lum > 0.52) 0xFF1B1B1F.toInt() else 0xFFFCFCFF.toInt()
        return bg to fg
    }
}

@Stable
interface KeyboardActions {
    fun keyDown(key: KeyModel)
    fun keyUp()
    fun keyTick()
    fun commitKey(key: KeyModel, text: String)
    fun holdEnter() {}
    /** Где именно нажата следующая клавиша: смещение от её центра в долях ширины и высоты (-0.5…0.5). */
    fun keyTouch(fx: Float, fy: Float) {}
    fun swipeSpace(direction: Int)
    fun pickSuggestion(chip: SuggestionChipModel)
    fun commitText(text: String)
    fun commitEmoji(emoji: String)
    fun deleteBackward()
    fun commitGif(gif: TenorGifResult)
    fun headerMenu()
    fun togglePanel(panel: ActivePanel)
    fun toggleVoice()
    fun openSettings()
    fun openVoiceFallback()
    /** Открыть настройки и сразу показать системный запрос доступа к микрофону. */
    fun requestMicPermission() {}
    /** Открыть настройки и сразу показать системный запрос доступа к фото/скриншотам. */
    fun requestPhotoPermission() {}
    fun hideKeyboard()
    fun clearClipboard()
    fun insertTranslation()
    /** Поставить курсор в тексте переводчика (тап по слову) и обновить подсказки. */
    fun setTranslatorCursor(pos: Int) {}
    fun commitSymbol(text: String)
    fun runPluginAction(pluginId: String, index: Int)
    /** Мгновенный ввод: буква уже вставлена при касании — заменить её вариантом (или убрать, если new пустой). */
    fun replaceLast(old: String, new: String)
    /** tapLetter — буква, уже вставленная мгновенным вводом с первой клавиши свайпа: слово заменит её. */
    fun commitGlide(path: List<Offset>, keys: Map<Char, Offset>, keyWidth: Float, tapLetter: String? = null)
    fun switchKeyboard()
    fun runScriptButton(pluginId: String, id: String)
    fun removeClip(text: String)
    fun togglePinClip(text: String)
    /** Long-press on a suggestion chip: open inline delete/save action bar. */
    fun openSuggestionAction(chip: SuggestionChipModel) {}
    /** Confirm removing a word from learned/saved suggestions. */
    fun forgetSuggestion(word: String)
    /** Save a newly typed or selected word into My dictionary. */
    fun saveSuggestionWord(word: String) {}
    /** Dismiss the inline suggestion action bar. */
    fun dismissSuggestionAction() {}
    /** Выбор варианта иероглифов/каны из ленты. */
    fun pickCandidate(index: Int) {}
    /** Вставить запись буфера: текст или картинку. */
    fun commitClip(entry: String) {}
    /** Paste a clipboard text entry verbatim without Smart Clean Paste formatting. */
    fun commitClipRaw(entry: String) {}
    /** Скопировать запись буфера в системный буфер обмена. */
    fun copyClip(entry: String) {}
    fun pasteClipOffer() {}
    fun dismissClipOffer() {}
    /** Удержание кнопки языка, если в настройках выбрано не «список языков». */
    fun globeHold() {}
    /** Следующий включённый язык: кнопка «смена языка» справа вверху. */
    fun switchLanguage() {}
    /** Кнопка панели редактирования: home, end, up, down, left, right, select, select_all, copy, paste. */
    fun editKey(id: String) {}
    /** Исправить выделенный текст (или весь текст поля): Claude по ключу или бесплатная проверка. */
    fun aiFix() {}
    /** Кнопка панели ИИ: id задачи (AiTask), "prompt" — набрать своё указание, "send" — выполнить его, "undo". */
    fun aiTool(id: String) {}
    /** Удержание пробела — действие из настроек. */
    fun spaceHold() {}
    /** Удержание Shift — CAPS LOCK (двойной тап Shift занят режимом выделения). */
    fun shiftHold() {}
    /** Тап по пробелу в режиме выделения — выделить следующее слово. */
    fun spaceSelectWord() {}
    /** Свайп влево по ⌫: выделить столько слов перед курсором (0 — снять выделение). */
    fun backspaceSelect(words: Int) {}
    /** Свайп влево по ⌫ в посимвольном режиме: выделить столько символов перед курсором (0 — снять выделение). */
    fun backspaceSelectChars(chars: Int) {}
    /** Курсор на шаг влево/вправо (удержание пробела в режиме «свайп — язык, удержание — курсор»). */
    fun spaceCursor(direction: Int) {}
    fun spaceCursorVertical(direction: Int) {}
    fun swipeSpaceVertical(direction: Int) {}
    /** Свайп по ⌫ закончился: delete — стереть выделенное, иначе оставить текст как был. */
    fun backspaceSelectDone(delete: Boolean) {}
    /** Удержание микрофона: Rambler — диктовка без спешки, ИИ убирает «э-э», повторы и оговорки. */
    fun rambler() {}
    /** Поле ввода мода: submit — отправить набранное (✓), иначе закрыть без отправки (←). */
    fun scriptPromptDone(submit: Boolean) {}
}

/**
 * Все действия клавиатуры — через эту обёртку: ошибка в одном нажатии (поле ввода другого приложения,
 * словарь, мод) пишется в журнал, а не роняет клавиатуру вместе с приложением.
 */
internal class SafeActions(private val a: KeyboardActions, private val onError: () -> Unit) : KeyboardActions {
    private inline fun guard(block: () -> Unit) {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.e("SolariumKeyboard", "action failed", e)
            runCatching(onError)
        }
    }

    override fun keyDown(key: KeyModel) = guard { a.keyDown(key) }
    override fun keyUp() = guard { a.keyUp() }
    override fun keyTick() = guard { a.keyTick() }
    override fun commitKey(key: KeyModel, text: String) = guard { a.commitKey(key, text) }
    override fun holdEnter() = guard { a.holdEnter() }
    override fun keyTouch(fx: Float, fy: Float) = guard { a.keyTouch(fx, fy) }
    override fun swipeSpace(direction: Int) = guard { a.swipeSpace(direction) }
    override fun spaceCursor(direction: Int) = guard { a.spaceCursor(direction) }
    override fun spaceCursorVertical(direction: Int) = guard { a.spaceCursorVertical(direction) }
    override fun swipeSpaceVertical(direction: Int) = guard { a.swipeSpaceVertical(direction) }
    override fun pickSuggestion(chip: SuggestionChipModel) = guard { a.pickSuggestion(chip) }
    override fun commitText(text: String) = guard { a.commitText(text) }
    override fun commitEmoji(emoji: String) = guard { a.commitEmoji(emoji) }
    override fun deleteBackward() = guard { a.deleteBackward() }
    override fun commitGif(gif: TenorGifResult) = guard { a.commitGif(gif) }
    override fun headerMenu() = guard { a.headerMenu() }
    override fun togglePanel(panel: ActivePanel) = guard { a.togglePanel(panel) }
    override fun toggleVoice() = guard { a.toggleVoice() }
    override fun openSettings() = guard { a.openSettings() }
    override fun openVoiceFallback() = guard { a.openVoiceFallback() }
    override fun requestMicPermission() = guard { a.requestMicPermission() }
    override fun requestPhotoPermission() = guard { a.requestPhotoPermission() }
    override fun hideKeyboard() = guard { a.hideKeyboard() }
    override fun clearClipboard() = guard { a.clearClipboard() }
    override fun insertTranslation() = guard { a.insertTranslation() }
    override fun setTranslatorCursor(pos: Int) = guard { a.setTranslatorCursor(pos) }
    override fun commitSymbol(text: String) = guard { a.commitSymbol(text) }
    override fun runPluginAction(pluginId: String, index: Int) = guard { a.runPluginAction(pluginId, index) }
    override fun replaceLast(old: String, new: String) = guard { a.replaceLast(old, new) }
    override fun commitGlide(path: List<Offset>, keys: Map<Char, Offset>, keyWidth: Float, tapLetter: String?) =
        guard { a.commitGlide(path, keys, keyWidth, tapLetter) }
    override fun switchKeyboard() = guard { a.switchKeyboard() }
    override fun runScriptButton(pluginId: String, id: String) = guard { a.runScriptButton(pluginId, id) }
    override fun removeClip(text: String) = guard { a.removeClip(text) }
    override fun togglePinClip(text: String) = guard { a.togglePinClip(text) }
    override fun openSuggestionAction(chip: SuggestionChipModel) = guard { a.openSuggestionAction(chip) }
    override fun forgetSuggestion(word: String) = guard { a.forgetSuggestion(word) }
    override fun saveSuggestionWord(word: String) = guard { a.saveSuggestionWord(word) }
    override fun dismissSuggestionAction() = guard { a.dismissSuggestionAction() }
    override fun pickCandidate(index: Int) = guard { a.pickCandidate(index) }
    override fun commitClip(entry: String) = guard { a.commitClip(entry) }
    override fun commitClipRaw(entry: String) = guard { a.commitClipRaw(entry) }
    override fun copyClip(entry: String) = guard { a.copyClip(entry) }
    override fun pasteClipOffer() = guard { a.pasteClipOffer() }
    override fun dismissClipOffer() = guard { a.dismissClipOffer() }
    override fun globeHold() = guard { a.globeHold() }
    override fun switchLanguage() = guard { a.switchLanguage() }
    override fun editKey(id: String) = guard { a.editKey(id) }
    override fun aiFix() = guard { a.aiFix() }
    override fun aiTool(id: String) = guard { a.aiTool(id) }
    override fun spaceHold() = guard { a.spaceHold() }
    override fun shiftHold() = guard { a.shiftHold() }
    override fun spaceSelectWord() = guard { a.spaceSelectWord() }
    override fun backspaceSelect(words: Int) = guard { a.backspaceSelect(words) }
    override fun backspaceSelectChars(chars: Int) = guard { a.backspaceSelectChars(chars) }
    override fun backspaceSelectDone(delete: Boolean) = guard { a.backspaceSelectDone(delete) }
    override fun rambler() = guard { a.rambler() }
    override fun scriptPromptDone(submit: Boolean) = guard { a.scriptPromptDone(submit) }
}

@Stable
class VoiceInput(
    private val context: Context,
    private val onResult: (String) -> Unit,
    private val onPartial: (String) -> Unit = {},
    /** Службы распознавания нет: попробовать системное окно распознавания. true — запущено. */
    private val onNoEngine: () -> Boolean = { false },
    private val geminiConfig: () -> GeminiVoiceConfig? = { null },
    private val geminiEnabled: () -> Boolean = { false }
) {
    var listening by mutableStateOf(false)
        private set
    var transcribing by mutableStateOf(false)
        private set
    var status by mutableStateOf(tr("Tap the microphone and speak"))
        private set
    var partial by mutableStateOf("")
        private set
    var rms by mutableFloatStateOf(0f)
        private set
    /** Встроенное распознавание не работает — показать кнопку другого голосового ввода. */
    var needsFallback by mutableStateOf(false)
        private set
    private val geminiRecorder = GeminiRecorder()
    private var geminiActive = false
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    /** Кто сейчас распознаёт: null — системный сервис по умолчанию, иначе явный компонент. */
    private var engine: ComponentName? = null
    private var onDevice = false
    /** Варианты сервисов для этого запуска: если один падает сразу, пробуем следующий. */
    private var options: List<Pair<ComponentName?, Boolean>> = emptyList()
    private var optionIndex = 0
    private var heardSomething = false
    private var lastLanguage: KeyboardLanguage? = null
    /** Идёт запуск/распознавание; после stop() поздние ошибки отмены не показываем. */
    private var active = false
    private val restartHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val restartRecognition = Runnable {
        if (active && continuous) lastLanguage?.let(::launch)
    }
    private fun scheduleRestart(delayMs: Long = 300L) {
        restartHandler.removeCallbacks(restartRecognition)
        restartHandler.postDelayed(restartRecognition, delayMs)
    }
    /** Continuous recognition restarts after each phrase until the user stops it. */
    private var continuous = false
    private var ramblerMode = false
    val activeSession: Boolean get() = active

    fun setAutoStop(autoStop: Boolean) {
        continuous = ramblerMode || !autoStop
    }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Разрешение на момент последней проверки: панель перерисовывается, когда оно меняется. */
    var permissionGranted by mutableStateOf(hasPermission())
        private set

    /** Перечитать разрешение: его могли выдать в настройках, пока клавиатура была скрыта. */
    fun refreshPermission() {
        val granted = hasPermission()
        if (permissionGranted != granted) permissionGranted = granted
        if (granted && status == tr("Microphone access is needed")) status = tr("Tap the microphone and speak")
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            status = tr("Speak…")
        }
        override fun onBeginningOfSpeech() {
            heardSomething = true
        }
        override fun onRmsChanged(rmsdB: Float) {
            rms = rmsdB
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            if (!continuous) listening = false
            rms = 0f
            status = tr("Recognising…")
        }
        override fun onError(error: Int) {
            listening = false
            rms = 0f
            if (!active) return
            val languageUnavailable = error == 12 || error == 13
            val permissionDenied = error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
            val recoverable = !languageUnavailable && !permissionDenied
            if (continuous && recoverable) {
                val restartEngine = error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_SERVER || error == 11 ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_AUDIO
                if (restartEngine) {
                    if (optionIndex + 1 < options.size) optionIndex++
                    else if (options.size > 1) optionIndex = 0
                    destroyRecognizer()
                }
                status = tr("Still listening — tap the microphone to stop")
                scheduleRestart(
                    if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_AUDIO) 1_000L else 450L
                )
                return
            }
            active = false
            status = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> tr("Didn't catch that. Tap the microphone again")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> tr("No internet connection for speech recognition")
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> tr("Microphone access is needed")
                SpeechRecognizer.ERROR_AUDIO -> tr("The microphone is in use by another app")
                12, 13 -> tr("Speech recognition doesn't support this language")
                else -> {
                    needsFallback = true
                    tr("Recognition failed. Try another keyboard's voice input")
                }
            }
            if (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_SERVER || error == 11) destroyRecognizer()
        }
        override fun onResults(results: Bundle?) {
            if (!continuous) active = false
            listening = false
            rms = 0f
            onPartial("")
            val all = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            // вариант без «звёздочек» вместо слов — если сервис всё-таки прикрыл часть слов, а часть вариантов нет
            val best = (all.firstOrNull { '*' !in it } ?: all.firstOrNull())?.trim().orEmpty()
            if (best.isNotEmpty()) {
                partial = ""
                status = tr("Inserted: {0}", best)
                onResult(best)
            } else status = tr("Speech not recognised")
            if (continuous) scheduleRestart()
        }
        override fun onPartialResults(partialResults: Bundle?) {
            val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (p.isNotEmpty()) {
                partial = p
                onPartial(p)
            }
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    fun start(language: KeyboardLanguage, rambler: Boolean = false, autoStop: Boolean = false) {
        restartHandler.removeCallbacks(restartRecognition)
        active = false
        geminiActive = false
        ramblerMode = rambler
        continuous = rambler || !autoStop
        refreshPermission()
        if (!permissionGranted) {
            status = tr("Microphone access is needed")
            return
        }
        needsFallback = false
        lastLanguage = language
        val gCfg = if (geminiEnabled()) geminiConfig() else null
        if (gCfg != null && gCfg.key.isNotBlank()) {
            val started = geminiRecorder.start { level ->
                mainHandler.post { if (geminiActive) rms = level }
            }
            if (started) {
                active = true
                geminiActive = true
                listening = true
                partial = ""
                status = tr("Recording for Gemini… tap to finish")
                return
            }
            status = tr("Gemini recorder unavailable — using device recognition")
        }
        options = findEngines()
        optionIndex = 0
        if (options.isEmpty()) {
            if (onNoEngine()) return
            needsFallback = true
            status = tr("This device has no speech recognition service. Tap “Other voice input”")
            return
        }
        launch(language)
    }

    /**
     * Все способы распознавания по порядку. На многих телефонах (Xiaomi, Honor, без сервисов Google по умолчанию)
     * системный сервис не назначен и isRecognitionAvailable() возвращает false, хотя распознавание Google
     * установлено, — тогда обращаемся к нему напрямую.
     */
    private fun findEngines(): List<Pair<ComponentName?, Boolean>> {
        val out = ArrayList<Pair<ComponentName?, Boolean>>()
        if (Build.VERSION.SDK_INT >= 31 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)) {
            out += null to true
        }
        if (runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)) out += null to false
        val services = runCatching {
            context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        }.getOrDefault(emptyList())
        val preferred = listOf("com.google.android.googlequicksearchbox", "com.google.android.tts", "com.google.android.as")
        services.sortedBy { s -> preferred.indexOf(s.serviceInfo.packageName).let { if (it < 0) 99 else it } }.forEach { s ->
            val c = ComponentName(s.serviceInfo.packageName, s.serviceInfo.name)
            if (out.none { it.first == c }) out += c to false
        }
        return out
    }

    private fun launch(language: KeyboardLanguage) {
        active = true
        lastLanguage = language
        heardSomething = false
        val (component, local) = options[optionIndex]
        val r = recognizer?.takeIf { engine == component && onDevice == local } ?: run {
            destroyRecognizer()
            val created = runCatching {
                when {
                    local && Build.VERSION.SDK_INT >= 31 -> SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    component != null -> SpeechRecognizer.createSpeechRecognizer(context, component)
                    else -> SpeechRecognizer.createSpeechRecognizer(context)
                }
            }.getOrNull()
            if (created == null) {
                if (optionIndex + 1 < options.size) {
                    optionIndex++
                    launch(language)
                } else if (continuous) {
                    status = tr("Still listening — tap the microphone to stop")
                    scheduleRestart(1_000L)
                } else {
                    active = false
                    needsFallback = true
                    status = tr("Couldn't start recognition")
                }
                return
            }
            created.setRecognitionListener(listener)
            engine = component
            onDevice = local
            recognizer = created
            created
        }
        val targetLocale = if (language.baseId == "en") "en-GB" else language.locale
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetLocale)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
                putExtra(RecognizerIntent.EXTRA_HIDE_PARTIAL_TRAILING_PUNCTUATION, false)
                putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
            }
            VoiceBridge.uncensored(this)
            if (continuous) {
                // Allow natural pauses mid-sentence without prematurely stopping dictation
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 7000L)
            }
        }
        partial = ""
        listening = true
        status = if (continuous) tr("Rambler: speak freely, AI will clean it up") else tr("Listening ({0})…", language.label)
        runCatching { r.startListening(intent) }.onFailure {
            listening = false
            destroyRecognizer()
            if (optionIndex + 1 < options.size) {
                optionIndex++
                launch(language)
            } else if (continuous) {
                status = tr("Still listening — tap the microphone to stop")
                scheduleRestart(1_000L)
            } else {
                active = false
                needsFallback = true
                status = tr("Couldn't start recognition")
            }
        }
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.destroy() }
        recognizer = null
        engine = null
        onDevice = false
    }

    fun stop() {
        restartHandler.removeCallbacks(restartRecognition)
        if (geminiActive) {
            geminiActive = false
            active = false
            listening = false
            rms = 0f
            val cfg = geminiConfig()
            val locale = if (lastLanguage?.baseId == "en") "en-GB" else (lastLanguage?.locale ?: "en-GB")
            val wav = geminiRecorder.stop()
            if (wav == null || cfg == null || cfg.key.isBlank()) {
                transcribing = false
                status = tr("Nothing recorded — tap the microphone again")
                return
            }
            transcribing = true
            status = tr("Transcribing…")
            Thread {
                val res = runCatching { GeminiTranscriber.transcribe(wav, cfg, locale) }
                mainHandler.post {
                    transcribing = false
                    res.onSuccess { text ->
                        val cleaned = text.trim()
                        if (cleaned.isNotEmpty()) {
                            partial = ""
                            status = tr("Inserted: {0}", cleaned)
                            onResult(cleaned)
                        } else {
                            status = tr("Speech not recognised")
                        }
                    }.onFailure { err ->
                        status = err.message ?: tr("Gemini transcription failed — try again")
                    }
                }
            }.apply {
                name = "gemini-transcribe"
                start()
            }
            return
        }
        active = false
        ramblerMode = false
        continuous = false
        runCatching { recognizer?.cancel() }
        listening = false
        rms = 0f
    }

    fun release() {
        restartHandler.removeCallbacks(restartRecognition)
        geminiRecorder.cancel()
        geminiActive = false
        transcribing = false
        active = false
        continuous = false
        ramblerMode = false
        destroyRecognizer()
        listening = false
        rms = 0f
    }
}

/** Сколько живёт предложение вставить только что скопированное (или только что сделанный скриншот). */
internal const val CLIP_OFFER_MS = 5 * 60_000L
/** Сколько минимум показывается анимация улучшения текста. */
internal const val MIN_AI_ANIM_MS = 700L
