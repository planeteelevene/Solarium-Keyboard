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
// SETTINGS: THEME, FONT, COLOURS AND BACKGROUND, KEYS
// ============================================================================

/** Theme mode: light, dark, AMOLED or follow the system — at the top of the "Themes" section. */
@Composable
internal fun ThemeModeItem(settings: KeyboardSettings) {
    val context = LocalContext.current
    ChoiceItem(
        Icons.Rounded.DarkMode, "Light or dark", "AMOLED — pure black for OLED screens",
        listOf("SYSTEM" to "Auto", "LIGHT" to "Light", "DARK" to "Dark", "AMOLED" to "AMOLED"),
        settings.themeMode
    ) { mode -> KeyboardPrefs.edit(context) { putString("theme_mode", mode) } }
}

/** The "Font" section. */
@Composable
internal fun FontPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var savedFonts by remember(settings.customFontVersion, settings.appCustomFontVersion) {
        mutableStateOf(KeyboardPrefs.listSavedFonts(context))
    }
    val baseFontOptions = listOf(
        "ROUNDED" to "Rounded",
        "QILKA" to "Qilka Bold",
        "SYSTEM" to "System",
        "SERIF" to "Serif",
        "MONOSPACE" to "Monospace",
        "PIXEL" to "Pixel"
    )
    val fontOptions = remember(savedFonts) {
        baseFontOptions + savedFonts.map { it.id to it.name }
    }
    fun fontSubtitle(style: String, customName: String): String = when {
        style.startsWith("CUSTOM:") -> "Custom font: ${savedFonts.firstOrNull { it.id == style }?.name ?: customName}"
        style == "CUSTOM" -> "Custom font: $customName"
        else -> fontOptions.firstOrNull { it.first == style }?.second ?: "Rounded"
    }

    val fontLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val res = withContext(Dispatchers.IO) { importPersistentCustomFont(context, uri) }
            if (res != null) {
                val (name, storedFile) = res
                val styleId = KeyboardPrefs.addSavedFont(context, name, storedFile)
                KeyboardPrefs.saveCustomFont(context, name, styleId)
                savedFonts = KeyboardPrefs.listSavedFonts(context)
                Toast.makeText(context, "Font ‘$name’ applied", Toast.LENGTH_SHORT).show()
            } else Toast.makeText(context, "Choose a valid .ttf or .otf font file", Toast.LENGTH_LONG).show()
        }
    }
    val appFontLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val res = withContext(Dispatchers.IO) {
                importPersistentCustomFont(context, uri, KeyboardPrefs.CUSTOM_APP_FONT_FILENAME)
            }
            if (res != null) {
                val (name, storedFile) = res
                val styleId = KeyboardPrefs.addSavedFont(context, name, storedFile)
                KeyboardPrefs.saveCustomAppFont(context, name, styleId)
                savedFonts = KeyboardPrefs.listSavedFonts(context)
                Toast.makeText(context, "App font ‘$name’ applied", Toast.LENGTH_SHORT).show()
            } else Toast.makeText(context, "Choose a valid .ttf or .otf font file", Toast.LENGTH_LONG).show()
        }
    }
    SettingsSection("Font") {
        if (settings.skinPlugin.isNotEmpty()) {
            GroupItem {
                Text(
                    "This theme has its own font. Choose which font takes priority in Themes → Theme font.",
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
            }
        }
        ChoiceItem(
            Icons.Rounded.TextFields,
            if (settings.separateAppFont) "Keyboard font family" else "Font family",
            fontSubtitle(settings.fontStyle, settings.customFontName),
            fontOptions,
            settings.fontStyle,
            compactChips = true
        ) { f -> KeyboardPrefs.edit(context) { putString("font_style", f) } }
        SliderItem(
            icon = Icons.Rounded.FormatSize, title = "Text size",
            value = settings.keyLabelScale, range = 0.7f..2f,
            format = { "${(it * 100).roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("key_label_scale", v) } }
        )
        ActionItem(
            icon = Icons.Rounded.FontDownload,
            title = if (settings.separateAppFont) "Import keyboard font" else "Import a font",
            subtitle = ".ttf or .otf file",
            onClick = { fontLauncher.launch("*/*") },
            trailing = if (settings.customFontName.isNotEmpty()) {
                {
                    IconButton(onClick = { KeyboardPrefs.resetCustomFont(context) }) {
                        Icon(Icons.Rounded.DeleteOutline, "Remove font", tint = cs.error)
                    }
                }
            } else null
        )
    }
    SettingsSection("App font", keywords = listOf("app font", "separate", "settings font", "interface font", "keyboard font")) {
        ToggleItem(
            icon = Icons.Rounded.TextFormat,
            title = "App font",
            subtitle = if (settings.separateAppFont) "The app uses its own font independent of the keyboard"
            else "App menus and settings use the keyboard font",
            checked = settings.separateAppFont
        ) { enabled ->
            KeyboardPrefs.edit(context) {
                putBoolean("separate_app_font", enabled)
                if (enabled && !KeyboardPrefs.prefs(context).contains("app_font_style")) {
                    putString("app_font_style", if (settings.fontStyle == "CUSTOM") "ROUNDED" else settings.fontStyle)
                }
            }
        }
        AnimatedVisibility(
            visible = settings.separateAppFont,
            enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ChoiceItem(
                    Icons.Rounded.TextFields,
                    "App font family",
                    fontSubtitle(settings.appFontStyle, settings.appCustomFontName),
                    fontOptions,
                    settings.appFontStyle,
                    compactChips = true
                ) { f -> KeyboardPrefs.edit(context) { putString("app_font_style", f) } }
                ActionItem(
                    icon = Icons.Rounded.FontDownload,
                    title = "Import app font",
                    subtitle = ".ttf or .otf file",
                    onClick = { appFontLauncher.launch("*/*") },
                    trailing = if (settings.appCustomFontName.isNotEmpty()) {
                        {
                            IconButton(onClick = { KeyboardPrefs.resetCustomAppFont(context) }) {
                                Icon(Icons.Rounded.DeleteOutline, "Remove app font", tint = cs.error)
                            }
                        }
                    } else null
                )
            }
        }
    }
}

/** The "Button shapes" section. */
@Composable
internal fun ButtonShapesPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    // wavy "cookie" shapes: the menu and microphone buttons and the key popup (if the theme has none of its own)
    SettingsSection("Button shapes") {
        GroupItem { Column(Modifier.padding(vertical = 16.dp)) { ShapePicker(settings) } }
        // the ready-made shapes (heart, diamond, arrow…) and the circle have no waves
        val tunable = ExpressiveShapePreset.fromId(settings.shapePreset).tunable
        if (tunable) SliderItem(
            icon = Icons.Rounded.AutoAwesome, title = "Wave count",
            value = settings.waveCount.toFloat(), range = 4f..18f, steps = 13,
            format = { "${it.roundToInt()}" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putInt("wave_count", v.roundToInt()) } }
        )
        if (tunable) SliderItem(
            icon = Icons.Rounded.Tune, title = "Wave depth",
            value = settings.waveAmplitudePercent, range = 0f..14f,
            format = { "${it.roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("wave_amplitude_percent", v) } }
        )
    }
}

// ----------------------------------------------------------------------- colours and background

private data class ColorTarget(val key: String, val title: String)

@Composable
internal fun ColorsPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var picker by remember { mutableStateOf<ColorTarget?>(null) }
    // авто-цвета клавиатуры считаются от её собственной палитры, а не от темы приложения
    val kbDark = keyboardIsDark(settings)
    val kbScheme = remember(kbDark, settings.themeMode, settings.kbColorSource, settings.kbSeedColor) {
        resolveColorScheme(context, kbDark, settings.themeMode == "AMOLED", settings, keyboardPalette = true)
    }
    val auto = remember(kbScheme) { buildKeyPalette(kbScheme, KeyboardSettings()) }
    val monet = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    if (settings.showKeyboardPreview) PreviewSection(settings)
    SettingsSection("Shapes", keywords = listOf("shape", "amount", "wave", "cookie", "flower", "clover")) {
        GroupItem {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ShapeAmountPicker(settings)
                Text(
                    tr("Cookies, flowers and clovers from Material 3 Expressive. “Accents only” keeps them on the menu, microphone and main card; “No shapes” removes them completely."),
                    Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
            }
        }
    }
    SettingsSection("App palette", keywords = listOf("colour", "color", "theme", "monet", "wallpaper", "seed", "swatch")) {
        ChoiceItem(
            Icons.Rounded.Palette, "App theme palette",
            if (settings.colorSource == "SEED") "The menus and settings are built from the chosen colour"
            else if (monet) "Menus and settings follow the wallpaper (Monet)" else "Monet needs Android 12 — the base palette is used",
            listOf("DYNAMIC" to "From wallpaper", "SEED" to "Custom colour"),
            settings.colorSource
        ) { v -> KeyboardPrefs.edit(context) { putString("color_source", v) } }
        AnimatedVisibility(
            visible = settings.colorSource == "SEED",
            enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            GroupItem {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SWATCHES.chunked(6).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { c ->
                                ColorDot(Color(c), settings.seedColor == c) { KeyboardPrefs.edit(context) { putInt("seed_color", c) } }
                            }
                        }
                    }
                    FilledTonalButton(onClick = { picker = ColorTarget("seed_color", "Base colour") }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Colorize, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Pick any colour"))
                    }
                }
            }
        }
    }
    SettingsSection("Keyboard palette", keywords = listOf("colour", "color", "monet", "wallpaper", "seed", "swatch")) {
        ChoiceItem(
            Icons.Rounded.Palette, "Keyboard palette",
            if (settings.kbColorSource == "SEED") "The keyboard is built from the chosen colour"
            else if (monet) "Keyboard colours come from the wallpaper (Monet)" else "Monet needs Android 12 — the base palette is used",
            listOf("DYNAMIC" to "From wallpaper", "SEED" to "Custom colour"),
            settings.kbColorSource
        ) { v -> KeyboardPrefs.edit(context) { putString("kb_color_source", v) } }
        AnimatedVisibility(
            visible = settings.kbColorSource == "SEED",
            enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            GroupItem {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SWATCHES.chunked(6).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { c ->
                                ColorDot(Color(c), settings.kbSeedColor == c) { KeyboardPrefs.edit(context) { putInt("kb_seed_color", c) } }
                            }
                        }
                    }
                    FilledTonalButton(onClick = { picker = ColorTarget("kb_seed_color", "Keyboard base colour") }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Colorize, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Pick any colour"))
                    }
                }
            }
        }
    }
    SettingsSection("Key colours", keywords = listOf("accent", "colour", "color", "keys", "opacity", "transparency", "plates")) {
        // the accent is the keyboard's main colour: it lives here with the other keyboard colours
        val themeColors = PluginRepository.skinPlugin(settings)?.skin?.forMode(keyboardIsDark(settings))?.colors
        val themeAccent = themeColors?.get("accent")?.let { Color(it) }
        val themeAccentText = themeColors?.get("accentText")?.let { Color(it) }
        ColorRow("Accent: Enter, Shift, press, highlight", settings.colorAccent, themeAccent ?: auto.accent) { picker = ColorTarget("color_accent", "Accent") }
        ColorRow("Text on accent", settings.colorAccentText, themeAccentText ?: auto.onAccent) { picker = ColorTarget("color_accent_text", "Text on accent") }
        GroupItem {
            Text(
                tr(
                    if (settings.skinPlugin.isNotEmpty()) "The accent also recolours the chosen theme: Enter, the highlight and the glow. To switch it off for a theme — “Themes” → “Paint with my accent colour”. “Auto” uses the theme’s own colour."
                    else "“Auto” picks a colour from the keyboard palette above."
                ),
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
            )
        }
        if (settings.skinPlugin.isNotEmpty()) {
            GroupItem {
                Text(
                    tr("The theme has its own key colours — these only apply where the theme doesn’t set them."),
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
            }
        }
        ColorRow("Keyboard background", settings.colorBackground, auto.background) { picker = ColorTarget("color_background", "Keyboard background") }
        ColorRow("Letter keys", settings.colorKey, auto.letter) { picker = ColorTarget("color_key", "Letter keys") }
        ColorRow("Text on letters", settings.colorKeyText, auto.onLetter) { picker = ColorTarget("color_key_text", "Text on letters") }
        ColorRow("Function keys", settings.colorFunc, auto.func) { picker = ColorTarget("color_func", "Function keys") }
        ColorRow("Function key text", settings.colorFuncText, auto.onFunc) { picker = ColorTarget("color_func_text", "Function key text") }
        ToggleItem(
            Icons.Rounded.Layers, "Key plates",
            if (settings.keyBackground) "Plates behind the letters — as in the theme"
            else "No plates: just the letters on the background. They’re invisible when blurred, too",
            settings.keyBackground
        ) { on -> KeyboardPrefs.edit(context) { putBoolean("key_background", on) } }
        SliderItem(
            icon = Icons.Rounded.Opacity, title = "Key opacity",
            value = settings.keyOpacity, range = 0.2f..1f,
            format = { "${(it * 100).roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("key_opacity", v) } }
        )
        SliderItem(
            icon = Icons.Rounded.Opacity, title = "Background transparency",
            value = settings.bgTransparency, range = 0f..1f,
            format = { if (it < 0.01f) tr("None") else "${(it * 100).roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("bg_transparency", v) } }
        )
        ActionItem(Icons.Rounded.RestartAlt, "Restore theme colours", "Reset the accent, manual colours and transparency", onClick = { KeyboardPrefs.resetColors(context) })
    }
    SettingsSection("Action toast colour", keywords = listOf("toast", "action", "copied", "cut", "pasted", "undone", "colour", "color", "pill")) {
        val themeColors = PluginRepository.skinPlugin(settings)?.skin?.forMode(keyboardIsDark(settings))?.colors
        val fallbackAccent = themeColors?.get("accent")?.let { Color(it) } ?: auto.accent
        val fallbackOnAccent = themeColors?.get("accentText")?.let { Color(it) } ?: auto.onAccent
        val (previewBgArgb, previewFgArgb) = remember(settings.colorActionToast, fallbackAccent, fallbackOnAccent) {
            ActionFeedback.resolveToastColors(settings.colorActionToast, fallbackAccent.toArgb(), fallbackOnAccent.toArgb())
        }
        val previewBg = Color(previewBgArgb)
        val previewFg = Color(previewFgArgb)
        ColorRow("Action toast colour", settings.colorActionToast, fallbackAccent) {
            picker = ColorTarget("color_action_toast", "Action toast colour")
        }
        GroupItem {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        tr("Preview"),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurfaceVariant
                    )
                    Row(
                        Modifier
                            .shadow(4.dp, CircleShape, clip = false)
                            .clip(CircleShape)
                            .background(previewBg)
                            .border(1.dp, previewFg.copy(alpha = 0.14f), CircleShape)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Check, null, tint = previewFg, modifier = Modifier.size(15.dp))
                        Text(
                            tr("Copied"),
                            color = previewFg,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = settings.colorActionToast == 0,
                        onClick = { KeyboardPrefs.edit(context) { putInt("color_action_toast", 0) } },
                        label = { Text(tr("Theme accent")) },
                        leadingIcon = if (settings.colorActionToast == 0) {
                            { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp)) }
                        } else null
                    )
                    FilledTonalButton(
                        onClick = { picker = ColorTarget("color_action_toast", "Action toast colour") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Colorize, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Custom / HEX"))
                    }
                }
                SWATCHES.chunked(6).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { c ->
                            ColorDot(Color(c), settings.colorActionToast == c) {
                                KeyboardPrefs.edit(context) { putInt("color_action_toast", c) }
                            }
                        }
                    }
                }
            }
        }
    }
    picker?.let { t ->
        val current = when (t.key) {
            "seed_color" -> settings.seedColor
            "kb_seed_color" -> settings.kbSeedColor
            "color_background" -> settings.colorBackground
            "color_key" -> settings.colorKey
            "color_key_text" -> settings.colorKeyText
            "color_func" -> settings.colorFunc
            "color_func_text" -> settings.colorFuncText
            "color_accent" -> settings.colorAccent
            "color_action_toast" -> settings.colorActionToast
            else -> settings.colorAccentText
        }
        ColorPickerDialog(t.title, current, allowAuto = t.key != "seed_color" && t.key != "kb_seed_color", onDismiss = { picker = null }) { c ->
            KeyboardPrefs.edit(context) {
                putInt(t.key, c)
                if (t.key == "seed_color") putString("color_source", "SEED")
                if (t.key == "kb_seed_color") putString("kb_color_source", "SEED")
            }
            picker = null
        }
    }
}

@Composable
internal fun BackgroundPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val blurAllowed = rememberWindowBlurSupported()
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            importing = true
            try {
                val ok = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    val type = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                    when {
                        type?.startsWith("video/") != true && importBackground(context, uri) -> {
                            KeyboardPrefs.setBackgroundImage(context, video = false)
                            true
                        }
                        type?.startsWith("image/") != true && importBackgroundVideo(context, uri) -> {
                            KeyboardPrefs.setBackgroundImage(context, video = true)
                            true
                        }
                        else -> false
                    }
                }
                if (!ok) Toast.makeText(context, tr("Couldn’t open the photo or video"), Toast.LENGTH_LONG).show()
            } finally {
                importing = false
            }
        }
    }
    if (settings.showKeyboardPreview) PreviewSection(settings)
    SettingsSection("Blur") {
        ToggleItem(Icons.Rounded.LightMode, "Shadows react to tilt", "For themes with shadows on the keys", settings.dynamicShadows) {
            KeyboardPrefs.edit(context) { putBoolean("dynamic_shadows", it) }
        }
        ChoiceItem(
            Icons.Rounded.BlurOn, "Blur behind the keyboard",
            when {
                Build.VERSION.SDK_INT < 31 -> "Requires Android 12 or newer"
                settings.windowBlur != "OFF" && !blurAllowed -> "The system isn’t allowing window blur right now: battery saver is on, “Reduce transparency/blur” is set in accessibility, or the phone doesn’t support it"
                settings.windowBlur == "ON" -> "The app behind the keyboard shows through the frosted background. Costs battery: the GPU keeps redrawing the screen"
                settings.windowBlur == "OFF" -> "A plain background — the most battery-friendly"
                else -> "When the theme asks for it (e.g. “Liquid glass”)"
            },
            listOf("THEME" to "As in theme", "ON" to "On", "OFF" to "Off"), settings.windowBlur
        ) { v -> KeyboardPrefs.edit(context) { putString("window_blur", v) } }
        if (settings.windowBlur != "OFF") {
            SliderItem(
                Icons.Rounded.Opacity, "Blur strength", settings.windowBlurDp, 4f..100f, { "${it.roundToInt()} dp" },
                onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("window_blur_dp", v) } }
            )
        }
    }
    SettingsSection("Keyboard background") {
        ActionItem(
            icon = Icons.Rounded.Wallpaper,
            title = if (settings.hasBackgroundImage) "Change background" else "Choose a background",
            subtitle = if (importing) "Loading…" else "A photo or video from the gallery",
            onClick = { if (!importing) bgLauncher.launch(arrayOf("image/*", "video/*")) },
            trailing = if (settings.hasBackgroundImage) {
                {
                    IconButton(enabled = !importing, onClick = { KeyboardPrefs.clearBackgroundImage(context) }) {
                        Icon(Icons.Rounded.DeleteOutline, tr("Remove background"), tint = cs.error)
                    }
                }
            } else null
        )
        AnimatedVisibility(settings.hasBackgroundImage) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val frame = settings.photoFrame
                val video = settings.hasBackgroundVideo
                val image = if (video) null else rememberBackgroundBitmap(settings.bgImageVersion)
                if (video || image != null) {
                    val palette = rememberKeyPalette(settings)
                    Box(Modifier.fillMaxWidth().height(128.dp).clip(RoundedCornerShape(20.dp)).background(palette.background)) {
                        val alpha = 1f - settings.bgTransparency
                        if (video) KeyboardVideo(settings, Modifier.matchParentSize(), alpha)
                        else if (image != null) KeyboardPhoto(image, settings, Modifier.matchParentSize(), alpha)
                        Box(Modifier.matchParentSize().background(palette.background.copy(alpha = settings.bgDim)))
                    }
                }
                ChoiceItem(Icons.Rounded.Crop, "Background placement", null,
                    listOf("COVER" to "Fill", "FIT" to "Fit", "STRETCH" to "Stretch"), frame.mode.name
                ) { mode -> KeyboardPrefs.edit(context) { putString("photo_fit", mode) } }
                val sliders = listOf(
                    Triple("Background scale", "photo_zoom", frame.zoom to (0.5f..3f)),
                    Triple("Background width", "photo_width", frame.width to (0.5f..2f)),
                    Triple("Background height", "photo_height", frame.height to (0.5f..2f)),
                    Triple("Horizontal background shift", "photo_x", frame.x to (-1f..1f)),
                    Triple("Vertical background shift", "photo_y", frame.y to (-1f..1f))
                )
                for ((title, pref, control) in sliders) {
                    SliderItem(
                        icon = Icons.Rounded.Tune, title = title, value = control.first, range = control.second,
                        format = { "${(it * 100).roundToInt()}%" },
                        onCommit = { v -> KeyboardPrefs.edit(context) { putFloat(pref, v) } }
                    )
                }
                ActionItem(Icons.Rounded.RestartAlt, "Reset background position", null, onClick = {
                    KeyboardPrefs.edit(context) {
                        remove("photo_fit")
                        sliders.forEach { remove(it.second) }
                    }
                })
                SliderItem(
                    icon = Icons.Rounded.Brightness6, title = "Dimming",
                    value = settings.bgDim, range = 0f..0.9f,
                    format = { "${(it * 100).roundToInt()}%" },
                    onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("bg_dim", v) } }
                )
                if (!video) {
                    ToggleItem(Icons.Rounded.BlurOn, "Static photo blur", null, settings.staticPhotoBlur) {
                        KeyboardPrefs.edit(context) { putBoolean("static_photo_blur", it) }
                    }
                }
                if (!video && (settings.staticPhotoBlur || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)) {
                    SliderItem(
                        icon = Icons.Rounded.BlurOn, title = "Blur",
                        value = settings.bgBlurDp, range = 0f..24f,
                        format = { if (it < 0.5f) tr("None") else "${it.roundToInt()} dp" },
                        onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("bg_blur_dp", v) } }
                    )
                }
            }
        }
    }

}

// ----------------------------------------------------------------------- keys

@Composable
internal fun EmojiSizeItem(settings: KeyboardSettings) {
    val context = LocalContext.current
    SliderItem(
        icon = Icons.Rounded.EmojiEmotions, title = "Emoji size",
        value = settings.emojiSizeDp, range = 24f..56f,
        format = { "${it.roundToInt()} dp" },
        onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("emoji_size_dp", v) } }
    )
}

@Composable
internal fun KeyboardSizePage(settings: KeyboardSettings) {
    val context = LocalContext.current
    SettingsSection("Sizes") {
        SliderItem(
            icon = Icons.Rounded.Height, title = "Key height",
            // on a tablet (600 dp and up) the keys can be made noticeably taller
            value = settings.keyHeightDp, range = 32f..96f,
            format = { "${it.roundToInt()} dp" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("key_height_dp", v) } }
        )
        SliderItem(
            icon = Icons.Rounded.Straighten, title = "Keyboard width",
            value = settings.keyboardWidth, range = 0.5f..1f,
            format = { "${(it * 100).roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("keyboard_width", if (v > 0.98f) 1f else v) } }
        )
        LandscapeScaleItem(settings)
        EmojiSizeItem(settings)
        SliderItem(
            icon = Icons.Rounded.RoundedCorner, title = "Key corner rounding",
            value = settings.cornerRadiusDp, range = 6f..30f,
            format = { "${it.roundToInt()} dp" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("corner_radius_dp", v) } }
        )
        SliderItem(
            icon = Icons.Rounded.SpaceBar, title = "Gap between keys",
            value = settings.keySpacingDp, range = 2f..8f,
            format = { "${it.roundToInt()} dp" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("key_spacing_dp", v) } }
        )
        SliderItem(
            icon = Icons.Rounded.Menu, title = "Gap between rows",
            value = settings.rowSpacingDp, range = 2f..12f,
            format = { "${it.roundToInt()} dp" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("row_spacing_dp", v) } }
        )
        SliderItem(
            icon = Icons.Rounded.Straighten, title = "Side padding",
            value = settings.sidePaddingDp, range = 0f..32f,
            format = { "${it.roundToInt()} dp" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("side_padding_dp", v) } }
        )
        SliderItem(
            icon = Icons.Rounded.VerticalAlignBottom, title = "Bottom offset",
            value = settings.bottomOffsetDp, range = BOTTOM_OFFSET_RANGE,
            format = { "${it.roundToInt()} dp" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("bottom_offset_dp", v) } }
        )
    }
    SettingsSection("One-handed mode") {
        ChoiceItem(
            Icons.Rounded.SwapHoriz, "Position", "Also toggled with the ⇄ button on the toolbar",
            listOf("OFF" to "Off", "LEFT" to "Left", "RIGHT" to "Right"), settings.oneHanded
        ) { v -> KeyboardPrefs.edit(context) { putString("one_handed", v) } }
        SliderItem(
            icon = Icons.Rounded.Straighten, title = "Keyboard width",
            value = settings.oneHandedWidth, range = 0.55f..0.9f,
            format = { "${(it * 100).roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("one_handed_w", v) } }
        )
    }
    SettingsSection("Floating keyboard") {
        ToggleItem(
            Icons.Rounded.PictureInPictureAlt, "Floating keyboard",
            "A small window on top of the app: drag it by the strip at the top. Also toggled with a button on the toolbar",
            settings.floating
        ) { KeyboardPrefs.edit(context) { putBoolean("floating_keyboard", it) } }
        AnimatedVisibility(settings.floating) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SliderItem(
                    icon = Icons.Rounded.Straighten, title = "Floating keyboard width",
                    value = settings.floatWidth, range = 0.5f..1f,
                    format = { "${(it * 100).roundToInt()}%" },
                    onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("float_width", v) } }
                )
                SliderItem(
                    icon = Icons.Rounded.Height, title = "Floating keyboard key height",
                    value = settings.floatKeyHeightDp, range = 28f..68f,
                    format = { "${it.roundToInt()} dp" },
                    onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("float_key_height_dp", v) } }
                )
            }
        }
    }
}

@Composable
internal fun KeysPage(settings: KeyboardSettings, onNavigate: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    SettingsSection("Keys and buttons") {
        ToggleItem(Icons.Rounded.Dialpad, "Number row", null, settings.showNumberRow) {
            KeyboardPrefs.edit(context) { putBoolean("show_number_row", it) }
        }
        AnimatedVisibility(settings.showNumberRow) {
            SliderItem(
                icon = Icons.Rounded.Height, title = "Number row height",
                value = settings.numberRowScale, range = 0.6f..1.1f,
                format = { "${(it * 100).roundToInt()}%" },
                onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("number_row_scale", v) } }
            )
        }
        SliderItem(
            icon = Icons.Rounded.KeyboardReturn, title = "Enter key width",
            value = settings.enterWidth, range = 1f..1.8f,
            format = { "${(it * 100).roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("enter_width", v) } }
        )
        ToggleItem(Icons.AutoMirrored.Rounded.Label, "Key hints", "A small symbol shown while the key is held", settings.showHints) {
            KeyboardPrefs.edit(context) { putBoolean("show_hints", it) }
        }
        ChoiceItem(
            Icons.Rounded.PanTool, "Holding a letter",
            if (settings.holdMode == "SYMBOLS") "The symbol that sits in the same spot on the “?123” page — like Gboard"
            else "Letter variants (é, ü, accented letters) and symbols",
            listOf("VARIANTS" to "Variants", "SYMBOLS" to "Like Gboard"), settings.holdMode
        ) { v -> KeyboardPrefs.edit(context) { putString("hold_mode", v) } }
        ToggleItem(
            Icons.Rounded.ScreenRotation, "Split keyboard in landscape",
            "Turn the phone sideways and the keyboard splits into two halves at the edges, so every letter is easy to reach",
            settings.landscapeSplit
        ) { KeyboardPrefs.edit(context) { putBoolean("landscape_split", it) } }
        ChoiceItem(
            Icons.Rounded.Interests, "Long-press popup style", "What the symbols that pop up when you hold a key look like",
            listOf("SHAPE" to "Shapes", "CIRCLE" to "Circles", "BOX" to "Squares", "PANEL" to "One panel"), settings.popupStyle
        ) { v -> KeyboardPrefs.edit(context) { putString("popup_style", v) } }
        ToggleItem(Icons.Rounded.TouchApp, "Popup letter on key press", null, settings.keyPreview) {
            KeyboardPrefs.edit(context) { putBoolean("key_preview", it) }
        }
        ToggleItem(Icons.Rounded.BorderOuter, "Key outlines", null, settings.showKeyBorders) {
            KeyboardPrefs.edit(context) { putBoolean("show_key_borders", it) }
        }
        ToggleItem(Icons.Rounded.SelectAll, "Editing toolbar", "Above the keyboard: cursor, selection, copy and paste", settings.editBar) {
            KeyboardPrefs.edit(context) { putBoolean("edit_bar", it) }
        }
        ChoiceItem(
            Icons.Rounded.TouchApp, "Toolbar button long-press",
            "A short press opens and closes the toolbar",
            listOf("PIN" to "Pin the toolbar", "EDIT_BAR" to "Editing toolbar"),
            settings.toolsLongPress
        ) { v ->
            KeyboardPrefs.edit(context) {
                putString("tools_long_press", v)
                // choosing "editing toolbar" frees the button from the pinned toolbar row
                if (v == "EDIT_BAR") putBoolean("pinned_tools", false)
            }
        }
        ToggleItem(Icons.Rounded.Language, "Language switch button", "Without it the language changes by swiping the space bar", settings.showGlobeKey) {
            KeyboardPrefs.edit(context) { putBoolean("show_globe_key", it) }
        }
        if (settings.showGlobeKey) {
            val globeActions = listOf(
                "LANGUAGES" to "Language list", "SYSTEM" to "Keyboard picker", "EMOJI" to "Emoji", "CLIPBOARD" to "Clipboard",
                "VOICE" to "Voice input", "SETTINGS" to "Settings", "ONE_HANDED" to "One-handed mode", "OFF" to "Nothing"
            )
            ChoiceItem(
                Icons.Rounded.TouchApp, "Language button long-press",
                globeActions.firstOrNull { it.first == settings.globeLongPress }?.second ?: "Language list",
                globeActions, settings.globeLongPress
            ) { v -> KeyboardPrefs.edit(context) { putString("globe_long_press", v) } }
        }
        ToggleItem(Icons.Rounded.MoreHoriz, "Comma and full stop on the ?123 page", "Either side of the space bar. Long-press for other marks: ; : ' \" ? ! …", settings.punctuationKeys) {
            KeyboardPrefs.edit(context) { putBoolean("punctuation_keys", it) }
        }
        ToggleItem(
            Icons.Rounded.PushPin, "Keep symbol pages open",
            "Stay on the symbols or alternate page after typing a symbol instead of returning to letters",
            settings.keepSymbolPagesOpen
        ) { KeyboardPrefs.edit(context) { putBoolean("keep_symbol_pages_open", it) } }
        ToggleItem(Icons.Rounded.EmojiEmotions, "Emoji button", null, settings.showEmojiKey) {
            KeyboardPrefs.edit(context) { putBoolean("show_emoji_key", it) }
        }
        SpaceSlotItem(
            Icons.Rounded.SpaceBar, "Key to the left of the space bar", settings.spaceLeftKey, "space_left_key",
            "For example a comma. Long-press “,” to get ; : ' \" and other marks"
        )
        SpaceSlotItem(
            Icons.Rounded.SpaceBar, "Key to the right of the space bar", settings.spaceRightKey, "space_right_key",
            "For example a full stop. Long-press “.” to get ? ! … and other marks"
        )
        ToggleItem(Icons.Rounded.Mic, "Microphone button", null, settings.showMicButton) {
            KeyboardPrefs.edit(context) { putBoolean("show_mic_button", it) }
        }
        AnimatedVisibility(settings.showMicButton) {
            ChoiceItem(
                Icons.Rounded.TouchApp, "Top-right button", "What the microphone button does. Long-press for voice input",
                listOf(
                    "VOICE" to "Microphone", "EMOJI" to "Emoji", "CLIPBOARD" to "Clipboard", "TRANSLATE" to "Translate",
                    "GIF" to "GIF", "UNDO" to "Undo", "HIDE" to "Hide", "LANG" to "Switch language"
                ), settings.micAction
            ) { v -> KeyboardPrefs.edit(context) { putString("mic_action", v) } }
        }
        ToggleItem(
            Icons.Rounded.WidthFull, "Full width for suggestions",
            "While words are suggested, the menu and microphone buttons hide", settings.suggestionsFullWidth
        ) { KeyboardPrefs.edit(context) { putBoolean("suggestions_full_width", it) } }
        ToggleItem(
            Icons.Rounded.Dialpad, "Number pad for numbers",
            "In number and phone number fields, a 4×4 pad of large digits, like the system keyboard",
            settings.numberPad
        ) { KeyboardPrefs.edit(context) { putBoolean("number_pad", it) } }
        ToggleItem(
            Icons.Rounded.VerticalAlignTop, "Top bar",
            "Suggestions, microphone and buttons above the keyboard. Switching it off makes the keyboard shorter",
            settings.showHeader
        ) { KeyboardPrefs.edit(context) { putBoolean("show_header", it) } }
        ToggleItem(Icons.Rounded.Lightbulb, "Suggestion row", "When off, the toolbar always sits at the top", settings.showSuggestions) {
            KeyboardPrefs.edit(context) { putBoolean("show_suggestions", it) }
        }
        ActionItem(Icons.Rounded.TouchApp, "Long-press symbols", "Custom symbols on any key: é on “e”, $ on “d”", onClick = {
            onNavigate(SettingsPage.LONG_PRESS)
        })
    }
}

/** A custom key next to the space bar on the letter layout: none, ",", "." or any symbol (up to 4 characters). */
@Composable
private fun SpaceSlotItem(icon: ImageVector, title: String, value: String, prefKey: String, subtitle: String) {
    val context = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    val selected = when (value) {
        "", ",", "." -> value
        else -> "custom"
    }
    ChoiceItem(
        icon, title, if (selected == "custom") tr("Custom: “{0}”", value) else subtitle,
        listOf("" to "None", "," to ",", "." to ".", "custom" to "Custom…"), selected
    ) { v ->
        if (v == "custom") dialog = true else KeyboardPrefs.edit(context) { putString(prefKey, v) }
    }
    if (dialog) {
        TextInputDialog(title, if (selected == "custom") value else "", "A symbol, letter or emoji — up to 4 characters", onDismiss = { dialog = false }) { v ->
            KeyboardPrefs.edit(context) { putString(prefKey, v.trim().take(4)) }
            dialog = false
        }
    }
}

// ----------------------------------------------------------------------- input
