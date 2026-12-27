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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.Role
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
// 11. MATERIAL 3 EXPRESSIVE SETTINGS SCREEN (ANDROID 16)
// ============================================================================

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        super.onCreate(savedInstanceState)
        EmojiCompatSupport.ensureInit(this)
        KeyboardPrefs.ensureInit(this)
        WordPredictorEngine.ensureInitialized(this)
        IconStore.ensureLoaded(this)
        PluginRepository.ensureLoaded(this)
        EmojiCatalog.warmUp(this)
        enableEdgeToEdge()
        setContent {
            val settings by KeyboardPrefs.observe()
            ExpressiveTheme(settings, appUi = true) {
                // "Allow microphone" from the voice-input panel: system prompt as soon as the app opens
                val micPromptLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
                LaunchedEffect(MicPermissionPrompt.pending) {
                    if (MicPermissionPrompt.pending) {
                        MicPermissionPrompt.pending = false
                        if (!hasMicPermission(this@MainActivity)) micPromptLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                // "Grant access" from the clipboard panel: system photo permission prompt as soon as the app opens
                val photoPromptLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
                    if (ClipStore.hasPhotoAccess(this@MainActivity)) {
                        KeyboardPrefs.edit(this@MainActivity) { putBoolean("clip_screenshots", true) }
                    }
                }
                LaunchedEffect(PhotoPermissionPrompt.pending) {
                    if (PhotoPermissionPrompt.pending) {
                        PhotoPermissionPrompt.pending = false
                        if (!ClipStore.hasPhotoAccess(this@MainActivity)) {
                            photoPromptLauncher.launch(ClipStore.photoPermissions())
                        }
                    }
                }
                // new users get the first-run setup first: theme, shapes, the features they need
                var onboarding by remember { mutableStateOf(Onboarding.needed(this@MainActivity)) }
                if (onboarding) OnboardingScreen(settings) {
                    Onboarding.finish(this@MainActivity)
                    onboarding = false
                } else SettingsScreen(settings)
            }
        }
    }
}

enum class SettingsPage(val title: String, val subtitle: String, val icon: ImageVector, val shape: ExpressiveShapePreset) {
    HOME("Solarium Keyboard", "", Icons.Rounded.Keyboard, ExpressiveShapePreset.COOKIE_12),
    WHATS_NEW("What's new", "Everything new in this update can be configured right here", Icons.Rounded.NewReleases, ExpressiveShapePreset.SUNNY_8),
    THEMES("Themes", "Light or dark; Minecraft, Samsung, Nothing, glass; theme settings and your own themes", Icons.Rounded.Style, ExpressiveShapePreset.FLOWER_6),
    THEME_EDITOR("Theme editor", "All the styling: background, keys, shape, shadows, font", Icons.Rounded.Brush, ExpressiveShapePreset.SUNNY_8),
    COLORS("Colours", "Material You palette and key colours", Icons.Rounded.ColorLens, ExpressiveShapePreset.FLOWER_6),
    BACKGROUND("Keyboard background", "Photo or video from your gallery", Icons.Rounded.Image, ExpressiveShapePreset.FLOWER_6),
    EMOJI_STYLE("Emoji and icons", "Emoji style and size, custom icons", Icons.Rounded.EmojiEmotions, ExpressiveShapePreset.SUNNY_8),
    FONT("Font", "Typeface, weight, letter size and a custom font", Icons.Rounded.TextFields, ExpressiveShapePreset.SUNNY_8),
    BUTTON_SHAPES("Button shapes", "“Cookies”, flowers, waves and ready-made shapes", Icons.Rounded.Interests, ExpressiveShapePreset.COOKIE_12),
    SIZE("Size and position", "Height, width, floating mode and one-handed mode", Icons.Rounded.Straighten, ExpressiveShapePreset.CLOVER_4),
    KEYS("Keys and buttons", "Number row, buttons beside the space bar, long-press symbols", Icons.Rounded.Keyboard, ExpressiveShapePreset.CLOVER_4),
    LAYOUT("Custom key layout", "Swap any keys around: letters, numbers, space, comma, emoji…", Icons.Rounded.SwapHoriz, ExpressiveShapePreset.SUNNY_8),
    LONG_PRESS("Long-press symbols", "Custom symbols on any key: é on «e», £ on «p»", Icons.Rounded.TouchApp, ExpressiveShapePreset.FLOWER_6),
    ANIMATIONS("Animations", "Key presses, custom animations, speed, hints and panels", Icons.Rounded.Animation, ExpressiveShapePreset.CLOVER_4),
    TOOLBAR("Toolbar", "Button order and visibility", Icons.Rounded.DragIndicator, ExpressiveShapePreset.FLOWER_6),
    LANGUAGES("Languages", "Layouts, Chinese and Japanese input, suggestion dictionaries", Icons.Rounded.Language, ExpressiveShapePreset.COOKIE_12),
    MY_WORDS("My dictionary", "Add your own words: accented forms, names, terms", Icons.Rounded.MenuBook, ExpressiveShapePreset.SUNNY_8),
    AI_AGENTS("AI agents", "Proofreading, tone, API keys, models, clean dictation", Icons.Rounded.AutoAwesome, ExpressiveShapePreset.SUNNY_8),
    TYPING("Suggestions and corrections", "Auto-correction, dashes, capitalisation, incognito", Icons.Rounded.Spellcheck, ExpressiveShapePreset.SUNNY_8),
    GESTURES("Gestures and speed", "Swipe typing, swipes on the space bar and ⌫, long-press, paired symbols", Icons.Rounded.Gesture, ExpressiveShapePreset.CLOVER_4),
    CLIPBOARD("Clipboard and GIFs", "History, how much to keep, screenshots in the clipboard, GIFs", Icons.Rounded.ContentPaste, ExpressiveShapePreset.FLOWER_6),
    FEEDBACK("Vibration and sound", "Strength, duration and character of the response", Icons.Rounded.Vibration, ExpressiveShapePreset.COOKIE_12),
    POWER("Power saving", "When it kicks in and what it switches off", Icons.Rounded.BatterySaver, ExpressiveShapePreset.CLOVER_4),
    PLUGINS("Plugins and mods", "Scripts, custom panels and buttons, drawing over the keyboard, themes", Icons.Rounded.Extension, ExpressiveShapePreset.FLOWER_6),
    BACKUP("Backup", "Export and import settings, reset, learned words", Icons.Rounded.Backup, ExpressiveShapePreset.CLOVER_4),
    USAGE_STATS("Usage statistics", "Copied, pasted, clean pastes and typing stats", Icons.Rounded.BarChart, ExpressiveShapePreset.COOKIE_12),
    FEATURES("Features", "All recent capabilities, features and innovations", Icons.Rounded.Stars, ExpressiveShapePreset.SUNNY_8),
    LICENSES("Licences & Credits", "Open-source software, fonts and emoji credits", Icons.Rounded.Article, ExpressiveShapePreset.SUNNY_8),
    ABOUT("About", "Version, features and licences", Icons.Rounded.Info, ExpressiveShapePreset.CIRCLE);

    /** Where "Back" leads: nested pages return to their section, the rest to Home. */
    val parent: SettingsPage
        get() = when (this) {
            THEME_EDITOR -> THEMES
            FEATURES, LICENSES -> ABOUT
            else -> HOME
        }
}

private enum class SettingsTab(val title: String, val icon: ImageVector, val pages: List<SettingsPage>) {
    APPEARANCE("Appearance", Icons.Rounded.Palette, listOf(
        SettingsPage.THEMES, SettingsPage.COLORS, SettingsPage.BACKGROUND,
        SettingsPage.FONT, SettingsPage.BUTTON_SHAPES, SettingsPage.ANIMATIONS, SettingsPage.EMOJI_STYLE
    )),
    KEYBOARD("Keyboard", Icons.Rounded.Keyboard, listOf(
        SettingsPage.SIZE, SettingsPage.KEYS, SettingsPage.LAYOUT, SettingsPage.GESTURES,
        SettingsPage.TOOLBAR, SettingsPage.LANGUAGES, SettingsPage.TYPING, SettingsPage.MY_WORDS,
        SettingsPage.AI_AGENTS, SettingsPage.CLIPBOARD, SettingsPage.FEEDBACK, SettingsPage.POWER
    )),
    APP("Settings", Icons.Rounded.Settings, listOf(
        SettingsPage.BACKUP
    ))
}

internal const val FEATURE_AVAILABLE = com.google.mlkit.genai.common.FeatureStatus.AVAILABLE
internal const val FEATURE_DOWNLOADABLE = com.google.mlkit.genai.common.FeatureStatus.DOWNLOADABLE
internal const val FEATURE_DOWNLOADING = com.google.mlkit.genai.common.FeatureStatus.DOWNLOADING

internal fun isImeEnabled(context: Context): Boolean = runCatching {
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    imm.enabledInputMethodList.any { it.packageName == context.packageName }
}.getOrDefault(false)

internal fun isImeSelected(context: Context): Boolean = runCatching {
    val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
    id.substringBefore('/') == context.packageName
}.getOrDefault(false)

internal fun hasMicPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** "Allow microphone" from the keyboard: open settings and show the system prompt at once. */
internal object MicPermissionPrompt {
    var pending by mutableStateOf(false)
}

/** "Grant access" for screenshots from the clipboard panel: open settings and show the system photo prompt at once. */
internal object PhotoPermissionPrompt {
    var pending by mutableStateOf(false)
}

internal fun importCustomFont(
    context: Context,
    uri: Uri,
    fileName: String = KeyboardPrefs.CUSTOM_FONT_FILENAME
): String? = importPersistentCustomFont(context, uri, fileName)?.first

/**
 * Copies an imported .ttf / .otf font into persistent internal storage (both the legacy slot
 * and custom_fonts/) and validates it so it remains available and selectable across restarts.
 * Returns (displayName, storedFileName) or null if invalid.
 */
internal fun importPersistentCustomFont(
    context: Context,
    uri: Uri,
    legacyFileName: String = KeyboardPrefs.CUSTOM_FONT_FILENAME
): Pair<String, String>? = runCatching {
    var name = "CustomFont.ttf"
    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) name = c.getString(idx) ?: name
    }
    val ext = name.substringAfterLast('.', "ttf").lowercase().let { if (it == "otf" || it == "ttf") it else "ttf" }
    val safeBase = name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_').ifBlank { "font" }.take(40)
    val temp = File(context.cacheDir, "font_check.$ext")
    context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } } ?: return null
    val valid = runCatching { AndroidTypeface.createFromFile(temp) }.getOrNull() != null ||
        runCatching { AndroidTypeface.Builder(temp).build() }.getOrNull() != null
    if (!valid || temp.length() <= 0L) {
        temp.delete()
        return null
    }
    val dir = File(context.filesDir, KeyboardPrefs.CUSTOM_FONTS_DIR).apply { mkdirs() }
    val storedName = "${safeBase}.$ext"
    temp.copyTo(File(dir, storedName), overwrite = true)
    temp.copyTo(File(context.filesDir, legacyFileName), overwrite = true)
    temp.delete()
    name to storedName
}.getOrNull()

/** The image is shrunk to ~1600 px and re-encoded — the keyboard does not keep a 50-megapixel photo in memory. */
internal fun importBackground(context: Context, uri: Uri, fileName: String = KeyboardPrefs.BG_IMAGE_FILENAME): Boolean = runCatching {
    val bmp = if (Build.VERSION.SDK_INT >= 28) {
        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            val edge = max(info.size.width, info.size.height)
            if (edge > 1600) decoder.setTargetSize(
                (info.size.width * (1600f / edge)).toInt().coerceAtLeast(1),
                (info.size.height * (1600f / edge)).toInt().coerceAtLeast(1)
            )
        }
    } else {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        if (maxSide <= 0) return false
        var sample = 1
        while (maxSide / (sample * 2) >= 1600) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) } ?: return false
    }
    val file = android.util.AtomicFile(File(context.filesDir, fileName))
    try {
        val stream = file.startWrite()
        try {
            check(bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, stream))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
    } finally {
        bmp.recycle()
    }
    true
}.getOrDefault(false)

@Composable
fun SettingsScreen(settings: KeyboardSettings) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)) {
        SettingsNavigation(settings)
    }
}

private val globalScrollStates = java.util.concurrent.ConcurrentHashMap<Any, Int>()

@Composable
private fun rememberPersistedScrollState(key: Any): ScrollState {
    val initial = globalScrollStates[key] ?: 0
    val scrollState = remember(key) { ScrollState(initial) }
    DisposableEffect(key) {
        onDispose {
            globalScrollStates[key] = scrollState.value
        }
    }
    LaunchedEffect(scrollState.value) {
        globalScrollStates[key] = scrollState.value
    }
    return scrollState
}

@Composable
private fun SettingsNavigation(settings: KeyboardSettings) {
    val context = LocalContext.current
    var history by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(arrayListOf<SettingsPage>()) }
    val page = history.lastOrNull() ?: SettingsPage.HOME
    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(SettingsTab.APPEARANCE) }
    var targetSettingId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }

    val back: () -> Unit = {
        targetSettingId = null
        history = ArrayList(history.dropLast(1))
    }
    val navigate: (SettingsPage) -> Unit = { next ->
        targetSettingId = null
        if (next == SettingsPage.HOME) history = arrayListOf()
        else if (next != page) history = ArrayList(history + next)
    }
    val navigateWithTarget: (SettingsPage, String?) -> Unit = { next, targetId ->
        targetSettingId = targetId
        val tab = SettingsTab.entries.firstOrNull { tab -> next in tab.pages }
        if (tab != null) {
            section = tab
        }
        if (next == SettingsPage.HOME) {
            if (targetId == "keyboard_preview") {
                section = SettingsTab.KEYBOARD
            }
            history = arrayListOf()
        } else if (next != page) history = ArrayList(history + next)
    }
    val selectSection: (SettingsTab) -> Unit = {
        section = it
        targetSettingId = null
        history = arrayListOf()
    }

    var lastBackPressTimeMs by remember { mutableStateOf(0L) }
    androidx.activity.compose.BackHandler(enabled = history.isEmpty()) {
        val now = System.currentTimeMillis()
        if (now - lastBackPressTimeMs < 2000L) {
            (context as? android.app.Activity)?.finish()
        } else {
            lastBackPressTimeMs = now
            Toast.makeText(context, tr("Press back again to leave the app"), Toast.LENGTH_SHORT).show()
        }
    }
    androidx.activity.compose.BackHandler(enabled = history.isNotEmpty(), onBack = back)

    // M3 window size classes: from 840 dp (expanded) — a two-pane "list — details" layout,
    // sections on the left, the selected page on the right; at 600–839 dp one pane, but no wider than 720 dp (rows do not stretch)
    val widthDp = LocalConfiguration.current.screenWidthDp
    if (widthDp >= 840) {
        val detail = if (page == SettingsPage.HOME) section.pages.firstOrNull() ?: SettingsPage.THEMES else page
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(if (widthDp >= 1200) 420.dp else 360.dp).fillMaxHeight()) {
                SettingsPageScaffold(SettingsPage.HOME, settings, onNavigate = navigate, selected = detail,
                    section = section, onSection = selectSection, targetSettingId = targetSettingId, onClearTarget = { targetSettingId = null }, navigateWithTarget = navigateWithTarget)
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                AnimatedContent(
                    targetState = detail,
                    transitionSpec = {
                        ((fadeIn(tween(180, easing = LinearOutSlowInEasing)) + scaleIn(tween(220, easing = FastOutSlowInEasing), 0.97f)) togetherWith
                            fadeOut(tween(140, easing = FastOutLinearInEasing))).using(SizeTransform(clip = false))
                    },
                    label = "detailPane"
                ) { p ->
                    SettingsPageScaffold(p, settings, onNavigate = {
                        if (history.isEmpty() && it != SettingsPage.HOME) history = arrayListOf(p, it)
                        else navigate(it)
                    }, showBack = history.isNotEmpty(), onBack = back, targetSettingId = targetSettingId, onClearTarget = { targetSettingId = null }, navigateWithTarget = navigateWithTarget)
                }
            }
        }
        return
    }
    AnimatedContent(
        targetState = page,
        transitionSpec = {
            val forward = initialState == SettingsPage.HOME || history.indexOf(targetState) >= history.indexOf(initialState)
            val enterEasing = FastOutSlowInEasing
            val exitEasing = FastOutLinearInEasing
            if (forward) {
                ((slideInHorizontally(tween(240, easing = enterEasing)) { (it * 0.22f).toInt() } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(200, easing = exitEasing)) { (-it * 0.12f).toInt() } + fadeOut(tween(140)))).using(SizeTransform(clip = false))
            } else {
                ((slideInHorizontally(tween(240, easing = enterEasing)) { (-it * 0.12f).toInt() } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(200, easing = exitEasing)) { (it * 0.22f).toInt() } + fadeOut(tween(140)))).using(SizeTransform(clip = false))
            }
        },
        label = "settingsPage"
    ) { p ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Box(Modifier.widthIn(max = 720.dp)) {
                SettingsPageScaffold(p, settings, onNavigate = navigate, section = section, onSection = selectSection, onBack = back, targetSettingId = targetSettingId, onClearTarget = { targetSettingId = null }, navigateWithTarget = navigateWithTarget)
            }
        }
    }
}

@Composable
private fun SettingsPageScaffold(
    page: SettingsPage, settings: KeyboardSettings, onNavigate: (SettingsPage) -> Unit,
    selected: SettingsPage? = null, showBack: Boolean = page != SettingsPage.HOME,
    section: SettingsTab = SettingsTab.APPEARANCE, onSection: (SettingsTab) -> Unit = {},
    onBack: () -> Unit = { onNavigate(page.parent) },
    targetSettingId: String? = null,
    onClearTarget: () -> Unit = {},
    navigateWithTarget: (SettingsPage, String?) -> Unit = { p, _ -> onNavigate(p) }
) {
    val home = page == SettingsPage.HOME
    val scrollKey = remember(page, section, settings.classicSettingsUi) {
        if (home) (if (settings.classicSettingsUi) "classic_$section" else "tab_$section") else page
    }
    val scrollState = rememberPersistedScrollState(scrollKey)
    var userScrollEnabled by remember(page) { mutableStateOf(true) }
    val showBottomBar = home && !settings.classicSettingsUi
    val cs = MaterialTheme.colorScheme

    val hasOwnSearch = page in setOf(
        SettingsPage.TOOLBAR, SettingsPage.MY_WORDS, SettingsPage.CLIPBOARD,
        SettingsPage.THEME_EDITOR, SettingsPage.LANGUAGES, SettingsPage.WHATS_NEW
    )
    var filterQuery by androidx.compose.runtime.saveable.rememberSaveable(page) { mutableStateOf("") }
    var homeQuery by androidx.compose.runtime.saveable.rememberSaveable(page) { mutableStateOf("") }

    LaunchedEffect(page) {
        if (page == SettingsPage.MY_WORDS) {
            scrollState.scrollTo(0)
        }
    }

    Scaffold(
        containerColor = cs.surfaceContainer,
        bottomBar = { if (showBottomBar) SettingsTabBar(section, settings, onSection) },
        topBar = {
            Surface(
                color = cs.surfaceContainer,
                tonalElevation = 0.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.fillMaxWidth()) {
                    TopAppBar(
                        title = {
                            Text(
                                tr(page.title),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            if (showBack) SettingsBackButton(onBack)
                        },
                        actions = {
                            if (home) {
                                val context = LocalContext.current
                                var autoCheckTriggered by remember { mutableStateOf(false) }
                                LaunchedEffect(Unit) {
                                    if (!autoCheckTriggered) {
                                        autoCheckTriggered = true
                                        Updater.autoCheck(context)
                                    }
                                }
                                val hasUpdate = Updater.available != null
                                val infiniteTransition = rememberInfiniteTransition(label = "updateBellBeacon")
                                val beaconAlpha by if (hasUpdate) {
                                    infiniteTransition.animateFloat(
                                        initialValue = 1.0f,
                                        targetValue = 0.22f,
                                        animationSpec = infiniteRepeatable(
                                            animation = tween(900, easing = LinearEasing),
                                            repeatMode = RepeatMode.Reverse
                                        ),
                                        label = "beaconAlpha"
                                    )
                                } else {
                                    rememberUpdatedState(1.0f)
                                }
                                val beaconScale by if (hasUpdate) {
                                    infiniteTransition.animateFloat(
                                        initialValue = 1.0f,
                                        targetValue = 1.14f,
                                        animationSpec = infiniteRepeatable(
                                            animation = tween(900, easing = FastOutSlowInEasing),
                                            repeatMode = RepeatMode.Reverse
                                        ),
                                        label = "beaconScale"
                                    )
                                } else {
                                    rememberUpdatedState(1.0f)
                                }

                                Box(
                                    modifier = Modifier.padding(end = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    FilledTonalIconButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/planeteelevene/Solarium-Keyboard/releases")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                            }
                                        }
                                    ) {
                                        Icon(
                                            Icons.Rounded.Notifications,
                                            contentDescription = tr("GitHub Releases"),
                                            modifier = Modifier.graphicsLayer {
                                                alpha = beaconAlpha
                                                scaleX = beaconScale
                                                scaleY = beaconScale
                                                transformOrigin = TransformOrigin.Center
                                            }
                                        )
                                    }
                                    if (hasUpdate) {
                                        Box(
                                            Modifier
                                                .size(10.dp)
                                                .align(Alignment.TopEnd)
                                                .offset(x = (-2).dp, y = 2.dp)
                                                .graphicsLayer {
                                                    alpha = beaconAlpha
                                                    scaleX = beaconScale
                                                    scaleY = beaconScale
                                                }
                                                .clip(CircleShape)
                                                .background(cs.primary)
                                        )
                                    }
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = cs.surfaceContainer,
                            scrolledContainerColor = cs.surfaceContainer
                        )
                    )
                    if (home) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                            PillField(homeQuery, { homeQuery = it }, "Find a setting: vibration, font, swipe…", Icons.Rounded.Search, tonal = true)
                        }
                    } else if (!hasOwnSearch) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                            PillField(filterQuery, { filterQuery = it }, "Filter this page: colour, size, vibration…", Icons.Rounded.Search, tonal = true)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    ) { padding ->
        val topBarPad = padding.calculateTopPadding()
        val bottomBlur = if (showBottomBar) padding.calculateBottomPadding() else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val fastScrollLetters = remember(page) { mutableStateOf<List<String>>(emptyList()) }
        Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.fillMaxSize()
                    .settingsEdgeBlur(top = 0.dp, bottom = bottomBlur, tint = cs.surfaceContainer)
                    .verticalScroll(scrollState, enabled = userScrollEnabled)
                    .padding(top = topBarPad)
                    .then(if (showBottomBar) Modifier.padding(bottom = padding.calculateBottomPadding()) else Modifier.navigationBarsPadding())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                CompositionLocalProvider(
                    LocalTargetSettingId provides targetSettingId,
                    LocalClearTarget provides onClearTarget,
                    LocalSettingsScrollState provides scrollState,
                    LocalSettingsScrollEnabled provides { enabled -> userScrollEnabled = enabled },
                    LocalSettingsFilter provides if (hasOwnSearch || home) "" else filterQuery,
                    LocalFastScrollLetters provides fastScrollLetters
                ) {
                    if (home && homeQuery.isNotBlank()) {
                        val found = SettingsSearch.find(homeQuery)
                        SettingsSection(tr("Found: {0}", found.size)) {
                            if (found.isEmpty()) GroupItem { Text(tr("Nothing found"), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            found.forEach { item ->
                                val breadcrumb = if (item.title.equals(item.path, ignoreCase = true)) item.path else "${item.title} ➜ ${item.path}"
                                ActionItem(item.page.icon, item.title, breadcrumb, onClick = {
                                    navigateWithTarget(item.page, item.targetId)
                                    homeQuery = ""
                                })
                            }
                        }
                    } else {
                        when (page) {
                            SettingsPage.HOME -> HomePage(settings, onNavigate, selected, section)
                            SettingsPage.WHATS_NEW -> WhatsNewPage(onNavigate)
                            SettingsPage.POWER -> PowerPage(settings)
                            SettingsPage.THEMES -> ThemesPage(settings, onNavigate)
                            SettingsPage.THEME_EDITOR -> ThemeEditorPage(settings, onNavigate)
                        SettingsPage.ANIMATIONS -> AnimationsPage(settings)
                        SettingsPage.COLORS -> ColorsPage(settings)
                        SettingsPage.BACKGROUND -> BackgroundPage(settings)
                        SettingsPage.EMOJI_STYLE -> {
                            EmojiSettings(settings)
                            IconsPage(settings)
                        }
                        SettingsPage.FONT -> FontPage(settings)
                        SettingsPage.BUTTON_SHAPES -> ButtonShapesPage(settings)
                        SettingsPage.SIZE -> KeyboardSizePage(settings)
                        SettingsPage.KEYS -> KeysPage(settings, onNavigate)
                        SettingsPage.LAYOUT -> LayoutEditorPage(settings)
                        SettingsPage.LONG_PRESS -> LongPressPage(settings)
                        SettingsPage.TOOLBAR -> ToolbarPage(settings)
                        SettingsPage.LANGUAGES -> LanguagesPage(settings)
                        SettingsPage.MY_WORDS -> MyWordsPage(settings)
                        SettingsPage.AI_AGENTS -> AiAgentsPage(settings)
                        SettingsPage.TYPING -> TypingPage(settings, SettingsPage.TYPING)
                        SettingsPage.GESTURES -> TypingPage(settings, SettingsPage.GESTURES)
                        SettingsPage.CLIPBOARD -> TypingPage(settings, SettingsPage.CLIPBOARD)
                        SettingsPage.FEEDBACK -> FeedbackPage(settings)
                        SettingsPage.PLUGINS -> PluginsPage()
                        SettingsPage.BACKUP -> BackupPage()
                        SettingsPage.USAGE_STATS -> UsageStatsPage(settings)
                        SettingsPage.FEATURES -> FeaturesPage()
                        SettingsPage.LICENSES -> LicensesPage()
                        SettingsPage.ABOUT -> AboutPage(settings, onNavigate)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        ConditionalFastScrollbar(
            scrollState = scrollState,
            topPadding = topBarPad,
            bottomPadding = bottomBlur,
            letters = fastScrollLetters.value
        )
    }
}
}

@Composable
internal fun rememberSpec(settings: KeyboardSettings) =
    remember(settings.shapePreset, settings.waveCount, settings.waveAmplitudePercent, settings.shapeAmount) { settings.accentSpec().accent(settings) }

// ----------------------------------------------------------------------- home

@Composable
private fun HomePage(settings: KeyboardSettings, onNavigate: (SettingsPage) -> Unit, selected: SettingsPage?, section: SettingsTab) {
    val context = LocalContext.current
    val focused = LocalWindowInfo.current.isWindowFocused
    var imeEnabled by remember { mutableStateOf(isImeEnabled(context)) }
    var imeSelected by remember { mutableStateOf(isImeSelected(context)) }
    var micGranted by remember { mutableStateOf(hasMicPermission(context)) }
    // the window regains focus when returning from system settings and after the keyboard picker closes
    LaunchedEffect(focused) {
        if (focused) {
            imeEnabled = isImeEnabled(context)
            imeSelected = isImeSelected(context)
            micGranted = hasMicPermission(context)
        }
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }
    // returning from system settings: the permission may have been granted, but the window does not know yet
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                imeEnabled = isImeEnabled(context)
                imeSelected = isImeSelected(context)
                micGranted = hasMicPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var i = 0
    val layoutOwner = PluginRepository.settingsLayoutOwner
    val arranger = PluginRepository.active.firstOrNull { it.id == layoutOwner && it.settingsLayout != null }
    val layout = arranger?.settingsLayout
    val expressive = settings.designStyle == DesignStyle.EXPRESSIVE.id && settings.shapeAmount == ShapeAmount.FULL
    if (!imeEnabled || !imeSelected) HeroCard(
        spec = rememberSpec(settings),
        imeEnabled = imeEnabled,
        imeSelected = imeSelected,
        micGranted = micGranted,
        onEnable = {
            runCatching { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
        onSelect = { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker() },
        onMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
    )
    if (settings.classicSettingsUi) {
        if (settings.showKeyboardPreview) PreviewSection(settings)
        if (arranger != null && layout != null) {
            SettingsSection(tr("Pinned settings")) {
                for (p in layout.pinned) {
                    CategoryTile(p, i++, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
                }
                ActionItem(Icons.Rounded.Extension, "Restore the default order", arranger.name,
                    onClick = { PluginRepository.setSettingsLayoutOwner(context, null) })
            }
        }
        SettingsSection("Visual Look & Canvas") {
            for (p in listOf(SettingsPage.THEMES, SettingsPage.COLORS, SettingsPage.BACKGROUND)) {
                val idx = i++
                val subtitle = if (p == SettingsPage.THEMES) {
                    PluginRepository.skinPlugin(settings)?.name ?: DesignStyle.fromId(settings.designStyle).title
                } else p.subtitle
                CategoryTile(p, idx, selected = p == selected || p == selected?.parent, expressive = expressive,
                    subtitle = subtitle) { onNavigate(p) }
            }
        }
        SettingsSection("Keys, Type & Motion") {
            for (p in listOf(SettingsPage.FONT, SettingsPage.BUTTON_SHAPES, SettingsPage.ANIMATIONS)) {
                val idx = i++
                CategoryTile(p, idx, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
        }
        SettingsSection("Emojis & Icons") {
            for (p in listOf(SettingsPage.EMOJI_STYLE)) {
                val idx = i++
                CategoryTile(p, idx, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
        }
        SettingsSection("Layout, Keys & Toolbar") {
            for (p in listOf(SettingsPage.SIZE, SettingsPage.KEYS, SettingsPage.LAYOUT, SettingsPage.GESTURES, SettingsPage.TOOLBAR)) {
                CategoryTile(p, i++, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
            ToggleItem(
                icon = Icons.Rounded.Visibility,
                title = "Keyboard preview",
                subtitle = "Show a mini keyboard in the appearance sections",
                checked = settings.showKeyboardPreview,
                id = "keyboard_preview"
            ) { KeyboardPrefs.edit(context) { putBoolean("show_keyboard_preview", it) } }
        }
        SettingsSection("Core Typing & Text") {
            for (p in listOf(SettingsPage.LANGUAGES, SettingsPage.TYPING, SettingsPage.MY_WORDS, SettingsPage.AI_AGENTS)) {
                CategoryTile(p, i++, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
        }
        SettingsSection("Clips, Feedback & Power") {
            for (p in listOf(SettingsPage.CLIPBOARD, SettingsPage.FEEDBACK, SettingsPage.POWER, SettingsPage.PLUGINS, SettingsPage.ABOUT)) {
                CategoryTile(p, i++, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
            if (imeSelected && !micGranted) {
                ActionItem(Icons.Rounded.Mic, "Microphone for voice input", null,
                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) })
            }
        }
        AboutContent(settings = settings, onNavigate = onNavigate, selected = selected, expressive = expressive)
        return
    }
    if (section == SettingsTab.APP) {
        if (arranger != null && layout != null) {
            SettingsSection(tr("Pinned settings")) {
                for (p in layout.pinned) {
                    CategoryTile(p, i++, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
                }
                ActionItem(Icons.Rounded.Extension, "Restore the default order", arranger.name,
                    onClick = { PluginRepository.setSettingsLayoutOwner(context, null) })
            }
        }
        AboutContent(settings = settings, onNavigate = onNavigate, selected = selected, expressive = expressive)
        return
    }
    if (section == SettingsTab.APPEARANCE) {
        if (settings.showKeyboardPreview) PreviewSection(settings)

        SettingsSection("Visual Look & Canvas") {
            for (p in listOf(SettingsPage.THEMES, SettingsPage.COLORS, SettingsPage.BACKGROUND)) {
                val idx = i++
                val subtitle = if (p == SettingsPage.THEMES) {
                    PluginRepository.skinPlugin(settings)?.name ?: DesignStyle.fromId(settings.designStyle).title
                } else p.subtitle
                CategoryTile(p, idx, selected = p == selected || p == selected?.parent, expressive = expressive,
                    subtitle = subtitle) { onNavigate(p) }
            }
        }
        SettingsSection("Keys, Type & Motion") {
            for (p in listOf(SettingsPage.FONT, SettingsPage.BUTTON_SHAPES, SettingsPage.ANIMATIONS)) {
                val idx = i++
                CategoryTile(p, idx, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
        }
        SettingsSection("Emojis & Icons") {
            for (p in listOf(SettingsPage.EMOJI_STYLE)) {
                val idx = i++
                CategoryTile(p, idx, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
        }
        return
    }
    if (section == SettingsTab.KEYBOARD) {
        SettingsSection("Layout, Keys & Toolbar") {
            for (p in listOf(SettingsPage.SIZE, SettingsPage.KEYS, SettingsPage.LAYOUT, SettingsPage.GESTURES, SettingsPage.TOOLBAR)) {
                CategoryTile(p, i++, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
            ToggleItem(
                icon = Icons.Rounded.Visibility,
                title = "Keyboard preview",
                subtitle = "Show a mini keyboard in the appearance sections",
                checked = settings.showKeyboardPreview,
                id = "keyboard_preview"
            ) { KeyboardPrefs.edit(context) { putBoolean("show_keyboard_preview", it) } }
        }
        SettingsSection("Core Typing & Text") {
            for (p in listOf(SettingsPage.LANGUAGES, SettingsPage.TYPING, SettingsPage.MY_WORDS, SettingsPage.AI_AGENTS)) {
                CategoryTile(p, i++, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
        }
        SettingsSection("Clips, Feedback & Power") {
            for (p in listOf(SettingsPage.CLIPBOARD, SettingsPage.FEEDBACK, SettingsPage.POWER, SettingsPage.PLUGINS)) {
                CategoryTile(p, i++, selected = p == selected || p == selected?.parent, expressive = expressive) { onNavigate(p) }
            }
            if (imeSelected && !micGranted) {
                ActionItem(Icons.Rounded.Mic, "Microphone for voice input", null,
                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) })
            }
        }
        return
    }
    val pages = layout?.arrange(section.pages) ?: section.pages
    if (pages.isNotEmpty()) {
        SettingsSection(null) {
            for (p in pages) {
                val idx = i++
                val subtitle = if (p == SettingsPage.THEMES) {
                    PluginRepository.skinPlugin(settings)?.name ?: DesignStyle.fromId(settings.designStyle).title
                } else p.subtitle
                CategoryTile(p, idx, selected = p == selected || p == selected?.parent, expressive = expressive,
                    subtitle = subtitle) { onNavigate(p) }
            }
            if (SettingsPage.TOOLBAR in pages && imeSelected && !micGranted) {
                ActionItem(Icons.Rounded.Mic, "Microphone for voice input", null,
                    onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) })
            }
        }
    }
}

@Composable
internal fun PreviewSection(settings: KeyboardSettings) {
    val skin = PluginRepository.skinPlugin(settings)?.skin
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        SkinMiniPreview(
            skin = skin,
            settings = settings,
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .padding(8.dp),
            interactive = true,
            showHeader = settings.showHeader,
            clipShape = RoundedCornerShape(18.dp)
        )
    }
}



@Composable
private fun SettingsBackButton(onBack: () -> Unit) {
    FilledTonalIconButton(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr("Back"))
    }
}

@Composable
private fun Modifier.settingsEdgeBlur(top: Dp, bottom: Dp, tint: Color): Modifier = drawWithContent {
    drawContent()
    val topPx = top.toPx().coerceIn(0f, size.height)
    val bottomPx = bottom.toPx().coerceIn(0f, size.height)
    val topFade = if (topPx > 0f) (topPx + 28.dp.toPx()).coerceAtMost(size.height * 0.42f) else 0f
    val bottomFade = if (bottomPx > 0f) (bottomPx + 34.dp.toPx()).coerceAtMost(size.height * 0.42f) else 0f
    if (topFade > 0f) {
        drawRect(
            Brush.verticalGradient(
                0.00f to tint.copy(alpha = 0.98f),
                0.22f to tint.copy(alpha = 0.92f),
                0.44f to tint.copy(alpha = 0.76f),
                0.64f to tint.copy(alpha = 0.48f),
                0.80f to tint.copy(alpha = 0.22f),
                0.92f to tint.copy(alpha = 0.06f),
                1.00f to Color.Transparent,
                startY = 0f,
                endY = topFade
            ),
            size = Size(size.width, topFade)
        )
    }
    if (bottomFade > 0f) {
        val bStart = size.height - bottomFade
        drawRect(
            Brush.verticalGradient(
                0.00f to Color.Transparent,
                0.08f to tint.copy(alpha = 0.06f),
                0.20f to tint.copy(alpha = 0.22f),
                0.36f to tint.copy(alpha = 0.48f),
                0.56f to tint.copy(alpha = 0.76f),
                0.78f to tint.copy(alpha = 0.92f),
                1.00f to tint.copy(alpha = 0.98f),
                startY = bStart,
                endY = size.height
            ),
            topLeft = Offset(0f, bStart),
            size = Size(size.width, bottomFade)
        )
    }
}

@Composable
private fun SettingsTabBar(section: SettingsTab, settings: KeyboardSettings, onSection: (SettingsTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val context = LocalContext.current
    val select: (SettingsTab) -> Unit = {
        if (it != section) {
            HapticsEngine.tick(context, view, settings)
            onSection(it)
        }
    }
    val pillBg = lerp(colors.surfaceContainerHigh, colors.secondaryContainer, 0.28f)
    val pillBorder = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.24f))
    Box(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = pillBg,
                shadowElevation = 8.dp,
                tonalElevation = 2.dp,
                border = pillBorder
            ) {
                Row(
                    Modifier.padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingsTabButton(SettingsTab.APPEARANCE, section, select)
                    SettingsTabButton(SettingsTab.KEYBOARD, section, select)
                }
            }
            val appSelected = section == SettingsTab.APP
            val appInteraction = remember { MutableInteractionSource() }
            val appPressed by appInteraction.collectIsPressedAsState()
            val settingsCorner by animateDpAsState(
                targetValue = when {
                    appPressed -> 14.dp
                    appSelected -> 24.dp
                    else -> 18.dp
                },
                animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
                label = "settingsCorner"
            )
            val appBg by animateColorAsState(
                targetValue = if (appSelected) colors.primary else colors.secondaryContainer,
                animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f),
                label = "settingsBg"
            )
            val appFg by animateColorAsState(
                targetValue = if (appSelected) colors.onPrimary else colors.onSecondaryContainer,
                animationSpec = spring(dampingRatio = 0.8f, stiffness = 400f),
                label = "settingsFg"
            )
            Surface(
                shape = RoundedCornerShape(settingsCorner),
                color = appBg,
                shadowElevation = 8.dp,
                border = if (appSelected) null else pillBorder
            ) {
                Box(
                    Modifier.size(64.dp)
                        .selectable(
                            selected = appSelected,
                            interactionSource = appInteraction,
                            indication = LocalIndication.current,
                            role = Role.Tab
                        ) { select(SettingsTab.APP) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        SettingsTab.APP.icon,
                        contentDescription = tr(SettingsTab.APP.title),
                        tint = appFg,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsTabButton(
    tab: SettingsTab, section: SettingsTab, onSelect: (SettingsTab) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val selected = tab == section
    val bg by animateColorAsState(
        targetValue = if (selected) colors.primary else Color.Transparent,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
        label = "tabBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 420f),
        label = "tabFg"
    )
    val hPad by animateDpAsState(
        targetValue = if (selected) 18.dp else 14.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f),
        label = "tabPad"
    )
    Row(
        Modifier.height(52.dp).widthIn(min = 52.dp)
            .clip(CircleShape)
            .background(bg)
            .selectable(selected, role = Role.Tab) { onSelect(tab) }
            .padding(horizontal = hPad.coerceAtLeast(0.dp)),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            tab.icon,
            contentDescription = if (selected) null else tr(tab.title),
            tint = fg,
            modifier = Modifier.size(22.dp)
        )
        AnimatedVisibility(
            visible = selected,
            enter = expandHorizontally(spring(dampingRatio = 0.72f, stiffness = 420f)) + fadeIn(tween(180)),
            exit = shrinkHorizontally(spring(dampingRatio = 0.82f, stiffness = 480f)) + fadeOut(tween(120))
        ) {
            Text(
                tr(tab.title),
                Modifier.padding(start = 8.dp).widthIn(max = 132.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun AppLanguageItem(settings: KeyboardSettings) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val current = settings.appLanguage
    ActionItem(
        Icons.Rounded.Translate, "App language",
        // язык применяется везде: строки приложения, раскладка клавиатуры и переключатель языков
        Languages.byId(current)?.displayTitle() ?: tr("Universal"),
        onClick = { open = true }
    )
    if (open) AppLanguageDialog(current, onDismiss = { open = false })
}

/**
 * Выбор языка приложения: «Universal» — английская основа, любой из встроенных языков клавиатуры
 * применяется и к строкам приложения (где перевода нет — английский), и к раскладке с переключателем.
 */
@Composable
private fun AppLanguageDialog(current: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val terms = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val searchKeys = remember(I18n.isEnglish, Languages.all.size, Languages.imported) {
        Languages.all.associate {
            val english = Locale.forLanguageTag(it.locale).getDisplayName(Locale.ENGLISH)
            it.id to "${it.id}|${it.title}|${it.displayTitle()}|${it.spaceLabel}|$english".lowercase()
        }
    }
    val langs = remember(query, searchKeys) {
        Languages.all.filter { lang -> terms.all { searchKeys[lang.id]?.contains(it) == true } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("App language")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    placeholder = { Text(tr("Search: German, Deutsch, de…")) },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true
                )
                // any language of the user's own: a file with the layout or the same JSON pasted as text
                LanguageImportActions { added ->
                    val lang = added.first()
                    val code = lang.id.substringBefore('-').substringBefore('_').lowercase()
                    KeyboardPrefs.edit(context) {
                        putString("app_language", code)
                        putString("languages", lang.id)
                    }
                    I18n.apply(code)
                    androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags(lang.locale))
                    onDismiss()
                }
                val langListState = androidx.compose.foundation.lazy.rememberLazyListState()
                val showUniversal = terms.isEmpty() || "universal".contains(query.trim().lowercase())
                val langCount = langs.size + if (showUniversal) 1 else 0
                Box(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    LazyColumn(state = langListState, modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (showUniversal) {
                            item {
                                LanguageChoice(
                                    title = tr("Universal"),
                                    subtitle = "English (UK) · ${tr("Default")}",
                                    selected = current == "en"
                                ) {
                                    KeyboardPrefs.edit(context) { putString("app_language", "en") }
                                    I18n.apply("en")
                                    androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags("en"))
                                    onDismiss()
                                }
                            }
                        }
                        items(langs, key = { it.id }) { lang ->
                            LanguageChoice(
                                title = lang.displayTitle(),
                                subtitle = lang.title,
                                selected = current == lang.id
                            ) {
                                val code = lang.id.substringBefore('-').substringBefore('_').lowercase()
                                KeyboardPrefs.edit(context) {
                                    putString("app_language", code)
                                    putString("languages", lang.id)
                                }
                                I18n.apply(code)
                                androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags(lang.locale))
                                onDismiss()
                            }
                        }
                    }
                    ConditionalLazyFastScrollbar(
                        listState = langListState,
                        totalItems = langCount,
                        letterForIndex = { idx ->
                            val adj = if (showUniversal) idx - 1 else idx
                            langs.getOrNull(adj)?.displayTitle()
                        }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

@Composable
private fun LanguageChoice(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked, null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

// ----------------------------------------------------------------------- appearance

/** Author and channel — blue Telegram links. */
@Composable
internal fun AuthorLine() {
    val context = LocalContext.current
    val blue = androidx.compose.ui.graphics.Color(0xFF2AABEE)
    fun open(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    val label = MaterialTheme.typography.bodyMedium
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // two centred lines: the handle never breaks mid-word, even on a narrow screen with large text
    @Composable
    fun Link(title: String, handle: String) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(tr(title), style = label, color = muted, maxLines = 1, softWrap = false)
            Text(
                "@$handle", style = label, fontWeight = FontWeight.Bold, color = blue, maxLines = 1, softWrap = false,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { open("https://t.me/$handle") }.padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Link("Author:", "Shahedeer")
        Link("Channel:", "materialyouboss")
    }
}

@Composable
internal fun AboutPage(settings: KeyboardSettings, onNavigate: (SettingsPage) -> Unit) {
    AboutContent(settings = settings, onNavigate = onNavigate)
}

@Composable
internal fun AboutContent(
    settings: KeyboardSettings,
    onNavigate: (SettingsPage) -> Unit,
    selected: SettingsPage? = null,
    expressive: Boolean = true
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    fun openUrl(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    // A tidy app and author card in M3 Expressive style (no "AI slop" placeholders)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceBright,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.24f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(cs.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Keyboard, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(28.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "Solarium Keyboard",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = CircleShape,
                        color = cs.secondaryContainer
                    ) {
                        Text(
                            "v$version",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSecondaryContainer
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = { openUrl("https://www.instagram.com/planete.elevene?bqrl=N3VzMHphODZtdTRl") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Rounded.Link, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("@planeteelevene", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                }
                FilledTonalButton(
                    onClick = { openUrl("https://github.com/planeteelevene") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Rounded.Code, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("GitHub", maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    // Backup section right after the author card
    SettingsSection("App") {
        CategoryTile(
            SettingsPage.BACKUP,
            index = 0,
            selected = selected == SettingsPage.BACKUP,
            expressive = expressive
        ) { onNavigate(SettingsPage.BACKUP) }
        AppLanguageItem(settings)
        CategoryTile(
            SettingsPage.USAGE_STATS,
            index = 2,
            selected = selected == SettingsPage.USAGE_STATS,
            expressive = expressive
        ) { onNavigate(SettingsPage.USAGE_STATS) }
    }
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    crash?.let { report ->
        SettingsSection("Last crash") {
            InfoCard(Icons.Rounded.BugReport, report.lineSequence().firstOrNull { it.contains("Exception") || it.contains("Error") }?.take(200) ?: report.take(200))
            val crashCopyFeedback = rememberCopyFeedbackState("crash_report")
            ActionItem(
                Icons.Rounded.ContentCopy,
                "Copy the crash report",
                "Send it to the developer — it can help find the cause",
                onClick = {
                    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("crash", report))
                    crashCopyFeedback.trigger()
                    Toast.makeText(context, tr("Copied"), Toast.LENGTH_SHORT).show()
                },
                leading = {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        MorphingCopyIcon(
                            copied = crashCopyFeedback.isCopied,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            copiedTint = MaterialTheme.colorScheme.primary,
                            size = 22.dp
                        )
                    }
                }
            )
            ActionItem(Icons.Rounded.Delete, "Remove the report", null, onClick = {
                CrashLog.clear(context)
                crash = null
            })
        }
    }
    SettingsSection("Updates") {
        ActionItem(
            Icons.Rounded.SystemUpdate, "Check for updates",
            "Open GitHub repository for releases and updates",
            shape = groupCardShape(0, 2),
            onClick = { openUrl("https://github.com/planeteelevene/Solarium-Keyboard") }
        )
        ToggleItem(Icons.Rounded.Autorenew, "Check on launch", "Once per settings launch, no background work", Updater.autoEnabled(context), shape = groupCardShape(1, 2)) { v ->
            Updater.setAuto(context, v)
        }
    }
    UpdateCard()
    SettingsSection("Information") {
        ActionItem(
            Icons.Rounded.Stars, "Features", "All recent capabilities, features and innovations",
            shape = groupCardShape(0, 2),
            onClick = { onNavigate(SettingsPage.FEATURES) }
        )
        ActionItem(
            Icons.AutoMirrored.Rounded.Article, "Licences & Credits", "Open-source software, fonts and emoji credits",
            shape = groupCardShape(1, 2),
            onClick = { onNavigate(SettingsPage.LICENSES) }
        )
    }
}

@Composable
private fun FeaturesPage() {
    val cs = MaterialTheme.colorScheme
    SettingsSection("Features") {
        val featureList = listOf(
            Icons.Rounded.AutoAwesome to "Bubbly Physics & Morphing Animations: Expressive spring animations and confirmation morphs across Delete, Shift, Enter, Symbols (?123), Microphone, and every Action Bar button.",
            Icons.Rounded.DynamicFeed to "Stationary Pop-In-Place Toasts: Instant, zero-slide confirmation pills for every editing and cursor action.",
            Icons.Rounded.AutoFixHigh to "Smart Clean Paste Engine: Automatic detection and formatting cleanup for messy Markdown, HTML tags, and broken line wraps, with raw paste fallback.",
            Icons.Rounded.BarChart to "Live Local Usage Statistics: Real-time, 100% offline counters tracking your copies, pastes, cuts, selections, undos, and redos.",
            Icons.Rounded.EmojiEmotions to "Global Emoji Skin-Tone Sync & Clean Rendering: Persistent skin-tone selection across all emojis with split-glyph protection.",
            Icons.Rounded.ViewAgenda to "Toolbar-First Launch & Streamlined Clipboard: Opens straight into your dominant feature toolbar with haptic-enabled clipboard controls.",
            Icons.Rounded.Palette to "Material You: colours from your wallpaper or any colour of your own",
            Icons.Rounded.Extension to "JavaScript mods: custom panels, buttons, keys, events and suggestions",
            Icons.Rounded.Language to tr("{0} languages — with frequency dictionaries, Pinyin, Kana, Hangul and Telex", Languages.all.size),
            Icons.Rounded.Brush to "Custom icons for any buttons and emoji tabs",
            Icons.Rounded.Swipe to "Cursor by swiping on the space bar, delete words by swiping on ⌫",
            Icons.Rounded.SwapHoriz to "One-handed mode",
            Icons.Rounded.Translate to "Translator, GIFs, clipboard, voice input",
            Icons.Rounded.Spellcheck to "Suggestions and auto-correction that learn your words"
        )
        featureList.forEachIndexed { idx, (icon, text) ->
            GroupItem(filterTitle = text, shape = groupCardShape(idx, featureList.size)) {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(icon)
                    Text(tr(text), style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                }
            }
        }
    }
}

@Composable
private fun LicensesPage() {
    val cs = MaterialTheme.colorScheme
    SettingsSection("Licences & Credits") {
        GroupItem(shape = RoundedCornerShape(24.dp)) {
            Text(
                "Twemoji © Twitter / jdecked — CC-BY 4.0\n" +
                    "Emoji names: Unicode CLDR — Unicode License\n" +
                    "Pinyin: mozillazg/pinyin-data, phrase-pinyin-data — MIT; OpenCC — Apache 2.0\n" +
                    "Word frequencies: hermitdave/FrequencyWords — MIT\n" +
                    "Amharic word list: Leipzig Corpora Collection (Wikipedia 2021, community 2017) — CC BY 4.0\n" +
                    "English word pairs: Peter Norvig, count_1w / count_2w (from Google Web 1T)\n" +
                    "Nunito font — SIL OFL 1.1",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
            )
        }
    }
}
