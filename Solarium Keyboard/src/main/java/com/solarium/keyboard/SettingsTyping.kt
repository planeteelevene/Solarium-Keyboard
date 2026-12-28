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
// SETTINGS: TYPING, GESTURES, CLIPBOARD, FEEDBACK
// ============================================================================

@Composable
internal fun TypingPage(settings: KeyboardSettings, part: SettingsPage) {
    val context = LocalContext.current
    var giphyDialog by remember { mutableStateOf(false) }
    var klipyDialog by remember { mutableStateOf(false) }
    var keyDialog by remember { mutableStateOf<String?>(null) }
    var modelDialog by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val aiScope = rememberCoroutineScope()
    // поиск по разделу «Буфер и GIF»: фильтрует карточки, печатать можно своей клавиатурой
    var clipQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    if (part == SettingsPage.CLIPBOARD) {
        PillField(clipQuery, { clipQuery = it }, "Search clipboard and GIF settings…", Icons.Rounded.Search, tonal = true)
    }
    val q = clipQuery.trim()
    fun hit(vararg texts: String?) = q.isBlank() || texts.any { t -> t != null && (t.contains(q, true) || tr(t).contains(q, true)) }
    // whether the phone supports on-device correction (Gemini Nano) — shown as the subtitle
    var nanoStatus by remember { mutableStateOf<Int?>(-1) }
    LaunchedEffect(part) {
        if (part == SettingsPage.TYPING) nanoStatus = AiFix.nanoStatus(context, "en")
    }
    if (part == SettingsPage.GESTURES) SettingsSection("Speed") {
        ToggleItem(Icons.Rounded.Bolt, "Instant input", "The letter appears the moment you touch, not when you lift your finger", settings.instantInput) {
            KeyboardPrefs.edit(context) { putBoolean("instant_input", it) }
        }
    }
    if (part == SettingsPage.GESTURES) SettingsSection("Typing without lifting your finger") {
        ToggleItem(Icons.Rounded.Gesture, "Glide typing", "Slide your finger from letter to letter and the word is typed itself; more options are in the suggestions", settings.glideTyping) {
            KeyboardPrefs.edit(context) { putBoolean("glide_typing", it) }
        }
        AnimatedVisibility(settings.glideTyping) {
            ToggleItem(Icons.Rounded.Timeline, "Finger trail", null, settings.glideTrail) {
                KeyboardPrefs.edit(context) { putBoolean("glide_trail", it) }
            }
        }
    }
    if (part == SettingsPage.GESTURES) SettingsSection("Gestures on keys") {
        ToggleItem(Icons.Rounded.North, "Swipe up on a key", "Types the small alternate symbol without a long press", settings.swipeUpHint) {
            KeyboardPrefs.edit(context) { putBoolean("swipe_up_hint", it) }
        }
        SliderItem(
            icon = Icons.Rounded.TouchApp, title = "Key swipe sensitivity",
            value = settings.flickSensitivity, range = 0f..1f,
            format = { "${(it * 100).roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("flick_sensitivity", v) } }
        )
        ToggleItem(Icons.AutoMirrored.Rounded.Backspace, "Swipe left on ⌫", "Deletes whole words", settings.backspaceSwipe) {
            KeyboardPrefs.edit(context) { putBoolean("backspace_swipe", it) }
        }
        ToggleItem(Icons.Rounded.FastRewind, "Speed up deletion while holding ⌫", "First erases letter by letter faster, then whole words at a time", settings.fastBackspaceRepeat) {
            KeyboardPrefs.edit(context) { putBoolean("fast_backspace_repeat", it) }
        }
    }
    if (part == SettingsPage.GESTURES) SettingsSection("Space bar") {
        ChoiceItem(
            Icons.Rounded.Swipe, "Swipe on space",
            when (settings.spaceSwipe) {
                "CURSOR" -> "Slide your finger across the space bar — the cursor moves"
                "LANGUAGE" -> "A swipe changes the language"
                "BOTH" -> "A quick swipe changes the language; hold and slide to move the cursor"
                else -> "Gesture off"
            },
            listOf("CURSOR" to "Cursor", "LANGUAGE" to "Language", "BOTH" to "Both", "OFF" to "Off"), settings.spaceSwipe
        ) { v -> KeyboardPrefs.edit(context) { putString("space_swipe", v) } }
        ChoiceItem(
            Icons.Rounded.Swipe, "Free-roam space bar cursor",
            when (settings.spaceSwipeVertical) {
                "CURSOR" -> "Swipe the space bar in any direction to move the cursor — across lines and along the text"
                "LANGUAGE" -> "A swipe changes the language"
                else -> "Gesture off"
            },
            listOf("OFF" to "Off", "CURSOR" to "Cursor", "LANGUAGE" to "Language"), settings.spaceSwipeVertical
        ) { v -> KeyboardPrefs.edit(context) { putString("space_swipe_vertical", v) } }
        SliderItem(
            icon = Icons.Rounded.Swipe, title = "Horizontal cursor speed",
            value = settings.spaceCursorSpeed, range = 0.25f..4f,
            format = { "${"%.1f".format(java.util.Locale.US, it)}×" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("space_cursor_speed", v) } }
        )
        SliderItem(
            icon = Icons.Rounded.Swipe, title = "Vertical cursor speed",
            value = settings.spaceVerticalSpeed, range = 0.25f..4f,
            format = { "${"%.1f".format(java.util.Locale.US, it)}×" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("space_vertical_speed", v) } }
        )
        val spaceActions = listOf(
            "PICKER" to "Keyboard picker", "LANGUAGE" to "Change language", "AI_FIX" to "Improve text", "VOICE" to "Voice input", "EMOJI" to "Emoji",
            "CLIPBOARD" to "Clipboard", "TOOLBAR" to "Toolbar", "SETTINGS" to "Settings", "OFF" to "Nothing"
        )
        ChoiceItem(
            Icons.Rounded.SpaceBar, "Long-press on space",
            spaceActions.firstOrNull { it.first == settings.spaceLongAction }?.second ?: "Keyboard picker",
            spaceActions, settings.spaceLongAction
        ) { v ->
            KeyboardPrefs.edit(context) {
                putString("space_long_action", v)
                putBoolean("space_long_press", v != "OFF")
            }
        }
    }
    if (part == SettingsPage.GESTURES) SettingsSection("Enter") {
        ToggleItem(Icons.Rounded.Send, "Send with a long press on Enter",
            "If the app supports the send IME action", settings.enterHoldSend
        ) { KeyboardPrefs.edit(context) { putBoolean("enter_hold_send", it) } }
        if (settings.enterHoldSend) SliderItem(
            icon = Icons.Rounded.Timer, title = "Enter long-press delay",
            value = settings.enterHoldMs, range = 300f..1500f,
            format = { "${it.roundToInt()} " + tr("ms") },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("enter_hold_ms", v) } }
        )
    }
    if (part == SettingsPage.TYPING) SettingsSection("Calculator") {
        ToggleItem(Icons.Rounded.Calculate, "Answer after the '=' sign",
            "For example, 199+123= shows 322. Tap the answer to insert it.", settings.inlineCalculator
        ) { KeyboardPrefs.edit(context) { putBoolean("inline_calculator", it) } }
    }
    if (part == SettingsPage.GESTURES) SettingsSection("Conveniences") {
        ToggleItem(Icons.Rounded.DataArray, "Paired symbols", "( [ { « \" ' are closed straight away, with the cursor inside", settings.autoPair) {
            KeyboardPrefs.edit(context) { putBoolean("auto_pair", it) }
        }
        ToggleItem(Icons.Rounded.SwipeDown, "Swipe down to hide", "Swipe down on the suggestion row and the keyboard hides", settings.swipeDownHide) {
            KeyboardPrefs.edit(context) { putBoolean("swipe_down_hide", it) }
        }
        ToggleItem(Icons.Rounded.Password, "Codes from notifications", "Catches verification codes from texts and messaging apps and offers them with one tap", settings.autoCodeDetect) { on ->
            KeyboardPrefs.edit(context) { putBoolean("auto_code_detect", on) }
            if (on && !MediaBridge.hasAccess(context)) {
                runCatching {
                    context.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            }
        }
    }
    if (part == SettingsPage.TYPING) SettingsSection("Corrections") {
        ToggleItem(
            Icons.Rounded.Spellcheck, "Auto-correction",
            "Fixes typos on space based on where your finger landed, plus frequent mistakes ('recieve', 'teh'). ⌫ straight after undoes it",
            settings.autoCorrect
        ) {
            KeyboardPrefs.edit(context) { putBoolean("auto_correct_enabled", it) }
        }
        ToggleItem(
            Icons.Rounded.AutoFixHigh, "Smart contraction autocorrect",
            "Auto-insert missing apostrophes on space: dont -> don't, im -> I'm, werent -> weren't",
            settings.smartContractionAutocorrect
        ) { v -> KeyboardPrefs.edit(context) { putBoolean("smart_contraction_autocorrect", v) } }
        ToggleItem(
            Icons.AutoMirrored.Rounded.Undo, "Backspace to undo autocorrect",
            "Tapping backspace immediately after an auto-fix restores what you typed",
            settings.backspaceUndoAutocorrect
        ) { v -> KeyboardPrefs.edit(context) { putBoolean("backspace_undo_autocorrect", v) } }
        ToggleItem(
            Icons.Rounded.CheckCircle, "Live grammar pills",
            "Show distinct grammar & context corrections on the suggestion strip",
            settings.liveGrammarPills
        ) { v -> KeyboardPrefs.edit(context) { putBoolean("live_grammar_pills", v) } }
        ToggleItem(
            Icons.Rounded.TouchApp, "Dynamic key zones",
            "Like on iPhone: a tap near the edge of a key counts as the letter that best fits the word. The middle of a key is always that key itself",
            settings.dynamicZones
        ) { KeyboardPrefs.edit(context) { putBoolean("dynamic_zones", it) } }
        AnimatedVisibility(settings.autoCorrect) {
            ToggleItem(
                Icons.Rounded.Apps, "Correct in all apps",
                "Some apps ask the keyboard not to correct text. Passwords, email addresses and web addresses are never corrected",
                settings.correctEverywhere
            ) { KeyboardPrefs.edit(context) { putBoolean("correct_everywhere", it) } }
        }
        AnimatedVisibility(settings.autoCorrect) {
            ChoiceItem(
                Icons.Rounded.Tune, "How boldly to correct",
                if (settings.autoCorrectStrength == "NORMAL") "Fixes ambiguous typos too — like Gboard"
                else "Only obvious typos: a neighbouring key, a missing or extra letter",
                listOf("SAFE" to "Cautious", "NORMAL" to "Bold"), settings.autoCorrectStrength
            ) { v -> KeyboardPrefs.edit(context) { putString("auto_correct_strength", v) } }
        }
        val spellName = remember { SystemSpell.currentName(context) }
        ToggleItem(
            Icons.Rounded.Spellcheck, "System spell check",
            (if (spellName != null) tr("Current: {0}.", spellName) + " " else "") +
                tr("Corrections and options come from the phone's spell checker — usually Gboard's dictionary. Choose it in Settings → System → Languages & input → Spell checker"),
            settings.systemSpellcheck
        ) {
            KeyboardPrefs.edit(context) { putBoolean("system_spellcheck", it) }
        }
        // The red underline and the 'Add to dictionary / Remove' menu are drawn by the app itself (Chrome, Telegram) using
        // the system spell check; Chrome hides the keyboard while the menu is open — otherwise an email field could not be
        // reached. The keyboard cannot remove this menu, but it can point to where spell check is switched off
        ActionItem(
            Icons.Rounded.FormatStrikethrough, "Red underline in apps",
            "If tapping a word pops up 'Add to dictionary / Remove' and the keyboard closes — switch off the phone's spell check here",
            onClick = { SystemSpell.openSettings(context) }
        )
        ToggleItem(Icons.Rounded.MoreHoriz, "Punctuation after a space", "'word ,' → 'word, ' — the space moves after the comma or full stop", settings.smartPunctuation) {
            KeyboardPrefs.edit(context) { putBoolean("smart_punctuation", it) }
        }
        ToggleItem(Icons.Rounded.SpaceBar, "Space after punctuation", "After ',', '!', '?', ';' and ':' a space is added after the word automatically — the next space is not doubled", settings.autoSpacePunct) {
            KeyboardPrefs.edit(context) { putBoolean("auto_space_punct", it) }
        }
        ToggleItem(Icons.Rounded.KeyboardCapslock, "Capital at the start of a sentence", null, settings.autoCapitalize) {
            KeyboardPrefs.edit(context) { putBoolean("auto_capitalize", it) }
        }
        ToggleItem(Icons.Rounded.MoreHoriz, "Full stop on double space", null, settings.doubleSpacePeriod) {
            KeyboardPrefs.edit(context) { putBoolean("double_space_period", it) }
        }
        ToggleItem(Icons.Rounded.HorizontalRule, "Two hyphens make an em dash", "'--' instantly becomes '—'", settings.dashMerge) {
            KeyboardPrefs.edit(context) { putBoolean("dash_merge", it) }
        }
    }
    if (part == SettingsPage.TYPING) SettingsSection("Privacy") {
        ToggleItem(
            Icons.Rounded.Psychology,
            "Continuous learning",
            "Automatically learn accepted corrections and newly typed words faster",
            settings.continuousLearning
        ) {
            KeyboardPrefs.edit(context) { putBoolean("continuous_learning", it) }
            WordPredictorEngine.continuousLearning = it
        }
        ToggleItem(Icons.Rounded.VisibilityOff, "Incognito", "Doesn't learn new words or remember the clipboard. The button is on the toolbar too", settings.incognito) {
            KeyboardPrefs.edit(context) { putBoolean("incognito", it) }
        }
    }
    if (part == SettingsPage.CLIPBOARD && hit(
            "Clipboard", "Auto-clean messy paste", "Clean paste", "Space after pasting", "Hide once typing starts", "Pinned at the top",
            "Clipboard button after typing", "Where to show copied text", "Clipboard history",
            "How long to keep", "Unlimited entries", "Number of entries", "Screenshots to clipboard"
        )
    ) SettingsSection("Clipboard") {
        ToggleItem(
            Icons.Rounded.AutoFixHigh,
            "Auto-clean messy paste",
            "Tidy Markdown, HTML tags, bullet lists, and broken line wraps automatically when pasting",
            settings.autoCleanMessyPaste,
            id = "auto_clean_messy_paste"
        ) { KeyboardPrefs.edit(context) { putBoolean("auto_clean_messy_paste", it) } }
        ToggleItem(Icons.Rounded.SpaceBar, "Space after pasting", "Add a space after pasted text", settings.clipboardSpaceAfterPaste) {
            KeyboardPrefs.edit(context) { putBoolean("clipboard_space_after_paste", it) }
        }
        ToggleItem(
            Icons.Rounded.KeyboardHide, "Hide once typing starts",
            "The offer to paste your copied text disappears as soon as you start typing",
            settings.clipboardHideOnType
        ) { KeyboardPrefs.edit(context) { putBoolean("clipboard_hide_on_type", it) } }
        ToggleItem(
            Icons.Rounded.PushPin, "Pinned at the top",
            "Pinned items stay at the top so you can paste what you need instantly",
            settings.clipboardPinnedTop
        ) { KeyboardPrefs.edit(context) { putBoolean("clipboard_pinned_top", it) } }
        ChoiceItem(
            Icons.Rounded.ContentPaste, "Clipboard button after typing",
            "After a letter or digit is typed, the offer folds into a button. Tap to paste; hold to hide.",
            listOf("OFF" to "Off", "LEFT" to "Left", "RIGHT" to "Right"), settings.clipboardCompactOffer
        ) { v -> KeyboardPrefs.edit(context) { putString("clipboard_compact_offer", v) } }
        ChoiceItem(
            Icons.Rounded.ContentPaste, "Where to show copied text", null,
            listOf("ABOVE" to "Above the toolbar", "SUGGESTIONS" to "In the suggestions"), settings.clipboardOfferPosition
        ) { v -> KeyboardPrefs.edit(context) { putString("clipboard_offer_position", v) } }
        ToggleItem(
            Icons.Rounded.ContentPaste, "Clipboard history",
            "Kept only on the phone and survives the keyboard closing. Passwords are never saved", settings.clipboardHistory
        ) {
            KeyboardPrefs.edit(context) { putBoolean("clipboard_history", it) }
        }
        AnimatedVisibility(settings.clipboardHistory) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ChoiceItem(
                    Icons.Rounded.Schedule, "How long to keep", "Pinned entries are kept for ever",
                    listOf("1H" to "An hour", "1D" to "A day", "7D" to "A week", "30D" to "A month", "FOREVER" to "For ever"), settings.clipboardKeep
                ) { v -> KeyboardPrefs.edit(context) { putString("clipboard_keep", v) } }
                val unlimited = settings.clipboardSize == Int.MAX_VALUE
                ToggleItem(
                    Icons.Rounded.AllInclusive, "Unlimited entries", "Old entries are not removed until you delete them yourself", unlimited
                ) { KeyboardPrefs.edit(context) { putInt("clipboard_size", if (it) 0 else 50) } }
                if (!unlimited) SliderItem(
                    icon = Icons.Rounded.History, title = "Number of entries",
                    value = settings.clipboardSize.toFloat(), range = 5f..1000f,
                    format = { "${it.roundToInt()}" },
                    onCommit = { v -> KeyboardPrefs.edit(context) { putInt("clipboard_size", v.roundToInt()) } }
                )
                ScreenshotClipItem(settings)
            }
        }
    }
    if (part == SettingsPage.CLIPBOARD && hit("GIF", "KLIPY key", "GIPHY API key", "GIF search already works")) SettingsSection("GIF") {
        val builtIn = BuildConfig.KLIPY_API_KEY.isNotBlank() || BuildConfig.GIPHY_API_KEY.isNotBlank()
        if (builtIn) InfoCard(Icons.Rounded.GifBox, "GIF search already works — you don't need your own key. You can add one if you like.")
        ActionItem(
            Icons.Rounded.GifBox, "KLIPY key",
            if (settings.klipyKey.isBlank()) "Free at partner.klipy.com — search for any GIF" else "Set",
            onClick = { klipyDialog = true }
        )
        ActionItem(
            Icons.Rounded.GifBox, "GIPHY API key",
            if (settings.giphyKey.isBlank()) "Optional — a fallback source" else "Set",
            onClick = { giphyDialog = true }
        )
    }
    if (klipyDialog) {
        TextInputDialog("KLIPY key", settings.klipyKey, "The key from partner.klipy.com", onDismiss = { klipyDialog = false }) { v ->
            KeyboardPrefs.edit(context) { putString("klipy_key", SecretBox.encrypt(v.trim())) }
            klipyDialog = false
        }
    }
    if (giphyDialog) {
        TextInputDialog("GIPHY API key", settings.giphyKey, "The key from developers.giphy.com", onDismiss = { giphyDialog = false }) { v ->
            KeyboardPrefs.edit(context) { putString("giphy_key", SecretBox.encrypt(v.trim())) }
            giphyDialog = false
        }
    }
}

/** 'Screenshots to clipboard': the toggle and the photo-access request without which new screenshots cannot be seen. */
@Composable
private fun ScreenshotClipItem(settings: KeyboardSettings) {
    val context = LocalContext.current
    val focused = LocalWindowInfo.current.isWindowFocused
    var granted by remember { mutableStateOf(ClipStore.hasPhotoAccess(context)) }
    LaunchedEffect(focused) { if (focused) granted = ClipStore.hasPhotoAccess(context) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = ClipStore.hasPhotoAccess(context)
        if (granted) KeyboardPrefs.edit(context) { putBoolean("clip_screenshots", true) }
    }
    ToggleItem(
        Icons.Rounded.Screenshot, "Screenshots to clipboard",
        if (!granted) "Photo access is needed — tap to allow" else "A new screenshot appears in the clipboard at once and is offered for pasting",
        settings.clipScreenshots && granted
    ) { on ->
        if (on && !granted) launcher.launch(ClipStore.photoPermissions())
        else KeyboardPrefs.edit(context) { putBoolean("clip_screenshots", on) }
    }
}

// ----------------------------------------------------------------------- vibration

@Composable
internal fun FeedbackPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // custom sound: the file is copied locally — access to the picked file is lost later
    val soundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val out = java.io.File(context.filesDir, HapticsEngine.SOUND_FILE)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = input.readBytes()
                        require(bytes.size in 1..1_048_576)
                        out.writeBytes(bytes)
                    } ?: error("no input")
                    true
                }.getOrDefault(false)
            }
            if (ok) KeyboardPrefs.edit(context) {
                putLong("custom_sound_version", System.currentTimeMillis())
                putString("sound_style", KeySoundStyle.CUSTOM.id)
            }
            else Toast.makeText(context, tr("Couldn't open the sound (needs a file up to 1 MB)"), Toast.LENGTH_LONG).show()
        }
    }
    SettingsSection("Vibration") {
        ToggleItem(Icons.Rounded.Vibration, "Vibrate on tap", null, settings.hapticsEnabled) {
            KeyboardPrefs.edit(context) { putBoolean("haptics_enabled", it) }
            if (it) HapticsEngine.preview(context, HapticMode.fromId(settings.hapticMode), settings.vibrationMs, settings.vibrationAmplitude)
        }
        AnimatedVisibility(
            visible = settings.hapticsEnabled,
            enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ChoiceItem(
                    Icons.Rounded.TouchApp, "Response style", null,
                    HapticMode.entries.map { it.id to it.title }, settings.hapticMode
                ) { id ->
                    KeyboardPrefs.edit(context) { putString("haptic_mode", id) }
                    HapticsEngine.preview(context, HapticMode.fromId(id), settings.vibrationMs, settings.vibrationAmplitude)
                }
                AnimatedVisibility(visible = settings.hapticMode == HapticMode.CUSTOM.id) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SliderItem(
                            icon = Icons.Rounded.Timer, title = "Duration",
                            value = settings.vibrationMs, range = 1f..80f,
                            explicitStep = 1f,
                            unboundedUpper = true,
                            format = { "${it.roundToInt()} " + tr("ms") },
                            onDrag = { v -> HapticsEngine.preview(context, HapticMode.CUSTOM, v, settings.vibrationAmplitude) },
                            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("vibration_ms", v) } }
                        )
                        SliderItem(
                            icon = Icons.Rounded.Bolt, title = "Strength",
                            value = settings.vibrationAmplitude, range = 1f..255f,
                            explicitStep = 2.55f,
                            unboundedUpper = true,
                            format = { "${(it / 2.55f).roundToInt()}%" },
                            onDrag = { v -> HapticsEngine.preview(context, HapticMode.CUSTOM, settings.vibrationMs, v) },
                            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("vibration_amplitude", v) } }
                        )
                    }
                }
                ToggleItem(Icons.Rounded.SwapVert, "Vibrate on release", null, settings.vibrateOnRelease) {
                    KeyboardPrefs.edit(context) { putBoolean("vibrate_on_release", it) }
                }
                ActionItem(
                    icon = Icons.Rounded.RestartAlt,
                    title = "Reset per-feature levels",
                    subtitle = "Match all individual key levels to the global preset",
                    onClick = {
                        KeyboardPrefs.edit(context) {
                            HapticFeature.entries.forEach { f -> remove(f.prefKey) }
                        }
                        Toast.makeText(context, "Vibration levels reset", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
    AnimatedVisibility(
        visible = settings.hapticsEnabled,
        enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        SettingsSection("Per-feature vibration") {
            val featureIcons = mapOf(
                HapticFeature.KEY to Icons.Rounded.Keyboard,
                HapticFeature.SHIFT to Icons.Rounded.ArrowUpward,
                HapticFeature.SPACE to Icons.Rounded.SpaceBar,
                HapticFeature.DELETE to Icons.Rounded.Backspace,
                HapticFeature.ENTER to Icons.Rounded.KeyboardReturn,
                HapticFeature.LONG_PRESS to Icons.Rounded.TouchApp,
                HapticFeature.SWIPE to Icons.Rounded.Swipe,
                HapticFeature.SUGGESTION to Icons.Rounded.AutoAwesome,
                HapticFeature.RELEASE to Icons.Rounded.SwapVert
            )
            HapticFeature.entries.forEach { feature ->
                val currentAmp = settings.vibrationFor(feature)
                SliderItem(
                    icon = featureIcons[feature] ?: Icons.Rounded.Vibration,
                    title = feature.title,
                    value = currentAmp,
                    range = 0f..255f,
                    explicitStep = 2.55f,
                    unboundedUpper = true,
                    format = { v -> if (v <= 0.5f) tr("Off") else "${(v / 2.55f).roundToInt()}%" },
                    onDrag = { v -> if (v > 0f) HapticsEngine.preview(context, HapticMode.CUSTOM, settings.vibrationMs, v) },
                    onCommit = { v -> KeyboardPrefs.edit(context) { putFloat(feature.prefKey, v) } }
                )
            }
        }
    }
    SettingsSection("Sound") {
        ToggleItem(Icons.Rounded.MusicNote, "Keypress sound", null, settings.soundEnabled) {
            KeyboardPrefs.edit(context) { putBoolean("sound_enabled", it) }
            if (it) HapticsEngine.previewSound(context, settings)
        }
        AnimatedVisibility(settings.soundEnabled) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val styles = KeySoundStyle.entries.filter { it != KeySoundStyle.CUSTOM || settings.customSoundVersion != 0L }
                ChoiceItem(
                    Icons.Rounded.GraphicEq, "Key sounds", "Tap to listen",
                    styles.map { it.id to it.title }, settings.soundStyle
                ) { id ->
                    KeyboardPrefs.edit(context) { putString("sound_style", id) }
                    HapticsEngine.previewSound(context, settings.copy(soundStyle = id))
                }
                SliderItem(
                    icon = Icons.Rounded.VolumeUp, title = "Volume",
                    value = settings.soundVolume, range = 0.05f..1f,
                    format = { "${(it * 100).roundToInt()}%" },
                    onCommit = { v ->
                        KeyboardPrefs.edit(context) { putFloat("sound_volume", v) }
                        HapticsEngine.previewSound(context, settings.copy(soundVolume = v))
                    }
                )
                ActionItem(
                    Icons.Rounded.AudioFile,
                    if (settings.customSoundVersion != 0L) "Change custom sound" else "Custom keypress sound",
                    "A short audio file (up to 1 MB): mp3, ogg, wav",
                    onClick = { soundLauncher.launch("audio/*") }
                )
                if (settings.customSoundVersion != 0L) {
                    ActionItem(Icons.Rounded.DeleteOutline, "Remove custom sound", null, onClick = {
                        java.io.File(context.filesDir, HapticsEngine.SOUND_FILE).delete()
                        KeyboardPrefs.edit(context) {
                            putLong("custom_sound_version", 0L)
                            if (settings.soundStyle == KeySoundStyle.CUSTOM.id) putString("sound_style", KeySoundStyle.SYSTEM.id)
                        }
                    })
                }
            }
        }
    }
}

// ----------------------------------------------------------------------- plugins
@Composable
internal fun AiAgentsPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    var nanoStatus by remember { mutableStateOf<Int?>(-1) }
    LaunchedEffect(Unit) {
        nanoStatus = AiFix.nanoStatus(context, "en")
    }
    var keyDialog by remember { mutableStateOf<String?>(null) }
    var modelDialog by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val aiScope = rememberCoroutineScope()

    SettingsSection("AI agents") {
        InfoCard(
            Icons.Rounded.AutoFixHigh,
            "The AI button on the toolbar opens the AI panel: fix, business or friendly tone, shorter, more expressive, emojis, " +
                "expand, keep writing and your own instruction. It works on the selected text, or on everything in the field if nothing is selected. " +
                "Every service can fix text; the rest need an AI key. Cloud services receive the text being processed."
        )
        val providers = AiProvider.entries.filter { it != AiProvider.CUSTOM }.map { it.id to it.title } +
            settings.aiCustom.map { "CUSTOM:${it.id}" to it.title }
        val nanoText = when (nanoStatus) {
            -1 -> "checking…"
            FEATURE_AVAILABLE -> "ready"
            FEATURE_DOWNLOADABLE, FEATURE_DOWNLOADING -> "downloads on the first fix"
            else -> "not supported on this phone"
        }
        ChoiceItem(
            Icons.Rounded.AutoFixHigh, "Fix provider",
            when (AiProvider.from(settings.aiProvider)) {
                AiProvider.AUTO -> tr("On the phone first, then a service with a key, then LanguageTool")
                AiProvider.NANO -> tr("Gemini Nano on the phone: offline, English and 6 more languages (no Russian) — {0}", tr(nanoText))
                AiProvider.GEMINI -> tr("Google Gemini — free key in Google AI Studio")
                AiProvider.CLAUDE -> tr("Claude by Anthropic — paid key")
                AiProvider.OPENAI -> tr("OpenAI — paid key")
                AiProvider.GROQ -> tr("Groq — fast, has a free key")
                AiProvider.OPENROUTER -> tr("OpenRouter — one account for hundreds of models, some are free")
                AiProvider.LANGUAGETOOL -> tr("Free check without a key (not AI)")
                AiProvider.CUSTOM -> AiKeys.of(settings).selectedCustom?.let { tr("Custom service: {0}", it.base().substringAfter("://")) }
                    ?: tr("The custom service was removed — pick another one")
            },
            providers, settings.aiProvider,
            shape = RoundedCornerShape(24.dp)
        ) { v -> KeyboardPrefs.edit(context) { putString("ai_provider", v) } }
        CustomAiItems(settings)
        val keyItems = listOf("gemini_key", "anthropic_key", "openai_key", "groq_key", "openrouter_key")
        keyItems.forEachIndexed { idx, keyId ->
            val (title, valStr, defaultSub) = when (keyId) {
                "gemini_key" -> Triple("Gemini key", settings.geminiKey, "Free: aistudio.google.com → Get API key")
                "anthropic_key" -> Triple("Claude API key", settings.anthropicKey, "console.anthropic.com")
                "openai_key" -> Triple("OpenAI key", settings.openaiKey, "platform.openai.com")
                "groq_key" -> Triple("Groq key", settings.groqKey, "Free: console.groq.com")
                else -> Triple("OpenRouter key", settings.openrouterKey, "openrouter.ai/keys — some models are free")
            }
            ActionItem(
                Icons.Rounded.Key, title,
                if (valStr.isBlank()) defaultSub else "Set",
                shape = groupCardShape(idx, keyItems.size),
                onClick = { keyDialog = keyId }
            )
        }
        val modelItems = listOf("gemini_model", "anthropic_model", "openai_model", "groq_model", "openrouter_model")
        modelItems.forEachIndexed { idx, modelId ->
            val (title, valStr, defaultVal) = when (modelId) {
                "gemini_model" -> Triple("Gemini model", settings.geminiModel, AiFix.GEMINI_MODEL)
                "anthropic_model" -> Triple("Claude model", settings.claudeModel, AiFix.CLAUDE_MODEL)
                "openai_model" -> Triple("OpenAI model", settings.openaiModel, AiFix.OPENAI_MODEL)
                "groq_model" -> Triple("Groq model", settings.groqModel, AiFix.GROQ_MODEL)
                else -> Triple("OpenRouter model", settings.openrouterModel, AiFix.OPENROUTER_MODEL)
            }
            ActionItem(
                Icons.Rounded.Tune, title, valStr.ifBlank { tr("Default: {0}", defaultVal) },
                shape = groupCardShape(idx, modelItems.size),
                onClick = { modelDialog = modelId }
            )
        }
        ActionItem(
            Icons.Rounded.NetworkCheck, "Test connection",
            if (testing) tr("Checking…") else tr("Sends a test phrase to the selected service and shows the reply or the error"),
            shape = RoundedCornerShape(24.dp),
            onClick = {
                if (testing) return@ActionItem
                testing = true
                val keys = AiKeys.of(settings)
                val p = AiFix.llmOrder(keys).firstOrNull()
                if (p == null) {
                    testing = false
                    Toast.makeText(context, tr("Paste a key first"), Toast.LENGTH_LONG).show()
                } else aiScope.launch {
                    val r = AiFix.test(context, keys, p)
                    testing = false
                    Toast.makeText(
                        context,
                        r.fold({ "${p.title}: $it" }, { "${tr("Error: {0}", it.message ?: "")} · ${p.title}" }),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
        ToggleItem(
            Icons.Rounded.AutoFixHigh, "Clean dictation (AI)",
            "Removes filler words ('um', 'uh'), adds punctuation and fixes obvious mishearings. Needs an AI key",
            settings.aiVoiceCleanup,
            shape = groupCardShape(0, 4)
        ) { KeyboardPrefs.edit(context) { putBoolean("ai_voice_cleanup", it) } }
        ToggleItem(
            Icons.Rounded.RecordVoiceOver, "Spoken punctuation",
            "Convert 'comma', 'full stop', 'question mark', 'new line' and similar commands into punctuation",
            settings.voiceSpokenPunct,
            shape = groupCardShape(1, 4)
        ) { KeyboardPrefs.edit(context) { putBoolean("voice_spoken_punct", it) } }
        ToggleItem(
            Icons.Rounded.Spellcheck, "Auto punctuation",
            "Strip fillers ('um', 'uh'), fix capitalisation and add commas, full stops and question marks locally",
            settings.voiceAutoPunct,
            shape = groupCardShape(2, 4)
        ) { KeyboardPrefs.edit(context) { putBoolean("voice_auto_punct", it) } }
        ToggleItem(
            Icons.Rounded.Mic, "Gemini transcription",
            "Record 16 kHz mono audio and transcribe via your saved Gemini API key in British English (en-GB). Falls back cleanly if unavailable",
            settings.voiceGeminiTranscribe,
            shape = groupCardShape(3, 4)
        ) { KeyboardPrefs.edit(context) { putBoolean("voice_gemini_transcribe", it) } }
    }
    keyDialog?.let { k ->
        val (title, current, hint) = when (k) {
            "gemini_key" -> Triple("Gemini key", settings.geminiKey, "The key from aistudio.google.com")
            "openai_key" -> Triple("OpenAI key", settings.openaiKey, "The key from platform.openai.com")
            "groq_key" -> Triple("Groq key", settings.groqKey, "The key from console.groq.com")
            "openrouter_key" -> Triple("OpenRouter key", settings.openrouterKey, "The key from openrouter.ai/keys")
            else -> Triple("Claude API key", settings.anthropicKey, "The key from console.anthropic.com")
        }
        TextInputDialog(title, current, hint, onDismiss = { keyDialog = null }) { v ->
            KeyboardPrefs.edit(context) { putString(k, SecretBox.encrypt(v.trim())) }
            keyDialog = null
        }
    }
    modelDialog?.let { k ->
        val (title, current) = when (k) {
            "gemini_model" -> "Gemini model" to settings.geminiModel
            "openai_model" -> "OpenAI model" to settings.openaiModel
            "groq_model" -> "Groq model" to settings.groqModel
            "openrouter_model" -> "OpenRouter model" to settings.openrouterModel
            else -> "Claude model" to settings.claudeModel
        }
        TextInputDialog(title, current, "Leave empty for the default model", onDismiss = { modelDialog = null }) { v ->
            KeyboardPrefs.edit(context) { putString(k, v.trim()) }
            modelDialog = null
        }
    }
}
