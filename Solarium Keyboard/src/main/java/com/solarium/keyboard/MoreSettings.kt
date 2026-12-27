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
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.zIndex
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
// 16. SETTINGS: LANGUAGES AND DICTIONARIES, ICONS, TOOLBAR
// ============================================================================

@Composable
internal fun MyanmarOrderSection(settings: KeyboardSettings) {
    val context = LocalContext.current
    SettingsSection("Myanmar") {
        ToggleItem(
            Icons.Rounded.Language, "ေ and ြ before the consonant",
            "Type as you see it on screen: the text lands in the field in the correct Unicode order. Turn off if you type the consonant first",
            settings.myanmarVisual
        ) { KeyboardPrefs.edit(context) { putBoolean("myanmar_visual", it) } }
    }
}

@Composable
internal fun LanguagesPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val enabled = Languages.enabled(settings)
    val dictVersion = Dictionaries.version
    val status = Dictionaries.status
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var layoutFor by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }

    PillField(query, { query = it }, "Search: German, Deutsch, de…", Icons.Rounded.Search, tonal = true)

    fun save(list: List<KeyboardLanguage>) {
        val prevPrimary = enabled.firstOrNull()?.id
        KeyboardPrefs.edit(context) { putString("languages", list.joinToString(",") { it.id }) }
        if (list.isNotEmpty()) {
            val activeId = context.getSharedPreferences(WordPredictorEngine.DATA_PREFS, Context.MODE_PRIVATE)
                .getString(Languages.LAST_LANGUAGE_KEY, null)
            val primaryChanged = list.first().id != prevPrimary
            if (activeId == null || list.none { it.id.equals(activeId, ignoreCase = true) } || primaryChanged) {
                Languages.setActive(context, list.first().id)
            }
        }
    }

    fun download(lang: KeyboardLanguage) {
        val code = lang.dict ?: return
        scope.launch {
            Dictionaries.download(context, code)
                .onSuccess { Toast.makeText(context, tr("Dictionary “{0}”: {1} words", lang.displayTitle(), it), Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, tr("Couldn't download the dictionary: {0}", it.message), Toast.LENGTH_LONG).show() }
        }
    }

    SettingsSection("Enabled languages") {
        enabled.forEachIndexed { i, lang ->
            key(dictVersion, lang.id, lang.rows, lang.customLayout) {
                LanguageRow(
                    lang,
                    dictState(context, lang, status),
                    trailing = {
                        IconButton(onClick = { layoutFor = lang.id }) {
                            Icon(Icons.Rounded.Keyboard, tr("Layout"), tint = if (lang.customLayout) cs.primary else cs.onSurfaceVariant)
                        }
                        if (enabled.size > 1) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, tr("Language actions")) }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    if (i > 0) DropdownMenuItem(text = { Text(tr("Move up")) }, onClick = {
                                        menu = false
                                        save(enabled.toMutableList().also { java.util.Collections.swap(it, i, i - 1) })
                                    })
                                    if (i < enabled.lastIndex) DropdownMenuItem(text = { Text(tr("Move down")) }, onClick = {
                                        menu = false
                                        save(enabled.toMutableList().also { java.util.Collections.swap(it, i, i + 1) })
                                    })
                                    DropdownMenuItem(text = { Text(tr("Remove")) }, onClick = {
                                        menu = false
                                        save(enabled - lang)
                                    })
                                }
                            }
                        }
                    },
                    onDict = { download(lang) }
                )
            }
        }
    }
    if (enabled.any { it.id == "my" }) MyanmarOrderSection(settings)
    SettingsSection("Add a language", keywords = listOf("import", "custom", "file", "json", "layout")) {
        // any language of the user's own: a .json layout file or the same JSON pasted as text
        LanguageImportActions { added ->
            save((enabled + added).distinctBy { it.id })
            if (settings.dictAutoDownload) added.filter { it.dict != null && !Dictionaries.isInstalled(context, it.dict) }.forEach(::download)
        }
        val terms = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        // the language search string is built once, not for every keystroke across all 120 languages
        val searchKeys = remember(I18n.isEnglish, Languages.all.size) {
            Languages.all.associate {
                val english = Locale.forLanguageTag(it.locale).getDisplayName(Locale.ENGLISH)
                it.id to "${it.id}|${it.title}|${it.displayTitle()}|${it.spaceLabel}|$english".lowercase()
            }
        }
        val available = Languages.all.filter { it !in enabled }
            .filter { lang -> terms.all { searchKeys[lang.id]?.contains(it) == true } }
        // the full list (over a hundred rows) is built only on request: the page opens straight away
        val shown = if (terms.isNotEmpty() || showAll) available else available.take(LANGS_PREVIEW)
        shown.forEach { lang ->
                key(dictVersion, lang.id) {
                    LanguageRow(lang, dictState(context, lang, status, enabled = false), trailing = {
                        FilledTonalIconButton(onClick = {
                            save(enabled + lang)
                            if (settings.dictAutoDownload && lang.dict != null && !Dictionaries.isInstalled(context, lang.dict)) download(lang)
                        }) { Icon(Icons.Rounded.Add, "Add") }
                    }, onDict = null)
                }
            }
        if (shown.size < available.size) {
            ActionItem(Icons.Rounded.KeyboardArrowDown, tr("Show all languages ({0})", available.size), null, onClick = { showAll = true })
        }
    }
    SettingsSection("Dictionaries") {
        ToggleItem(Icons.Rounded.CloudDownload, "Download dictionaries automatically", "When a language is added and when you first type in it", settings.dictAutoDownload) {
            KeyboardPrefs.edit(context) { putBoolean("dict_auto_download", it) }
        }
    }
    enabled.firstOrNull { it.id == layoutFor }?.let { lang -> LangLayoutDialog(lang) { layoutFor = null } }
}

private const val LANGS_PREVIEW = 12

private fun dictState(context: Context, lang: KeyboardLanguage, status: Map<String, String>, enabled: Boolean = true): String {
    if (lang.composer == Composer.PINYIN) return tr("Built-in Pinyin dictionary — 40,000 words")
    if (lang.composer == Composer.KANA) return tr("Hiragana and katakana from Latin letters")
    val code = lang.dict ?: return tr("No dictionary — suggestions from your words")
    status[code]?.let { return if (it == "downloading…") tr("Dictionary is downloading…") else tr("Error: {0}", it) }
    return when {
        Dictionaries.bundled(context, code) -> tr("Dictionary built in")
        // in the “Add a language” list the disk is left alone: a file check for each of a hundred rows made scrolling sluggish
        !enabled -> tr("Suggestion dictionary available")
        Dictionaries.isInstalled(context, code) -> tr("Dictionary downloaded")
        enabled -> tr("Dictionary not downloaded — tap to download")
        else -> tr("Suggestion dictionary available")
    }
}

@Composable
private fun LanguageRow(lang: KeyboardLanguage, state: String, trailing: @Composable RowScope.() -> Unit, onDict: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val error = state.startsWith(tr("Error: {0}", ""))
    val canDownload = onDict != null && (state == tr("Dictionary not downloaded — tap to download") || error)
    GroupItem(onClick = if (canDownload) onDict else null, filterTitle = lang.title, filterSubtitle = lang.displayTitle()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                Text(lang.label, color = cs.onSecondaryContainer, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
            }
            Column(Modifier.weight(1f)) {
                Text(lang.displayTitle(), style = MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    state, style = MaterialTheme.typography.bodySmall,
                    color = if (error) cs.error else if (canDownload) cs.primary else cs.onSurfaceVariant
                )
                if (lang.customLayout) {
                    Text(
                        tr("Custom layout: {0}", lang.rows.firstOrNull()?.take(6)?.joinToString("").orEmpty() + "…"),
                        style = MaterialTheme.typography.bodySmall, color = cs.primary
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
        }
    }
}

// ----------------------------------------------------------------------- icons

@Composable
internal fun DefaultSlotIcon(slot: String, tint: Color, size: Dp) {
    val v: ImageVector? = when (slot) {
        "back" -> Icons.AutoMirrored.Rounded.ArrowBack
        "mic" -> Icons.Rounded.Mic
        "plugins" -> Icons.Rounded.Extension
        "translate" -> Icons.Rounded.Translate
        "gif" -> Icons.Rounded.GifBox
        "clipboard" -> Icons.Rounded.ContentPaste
        "emoji" -> Icons.Rounded.EmojiEmotions
        "one_handed" -> Icons.Rounded.SwapHoriz
        "incognito" -> Icons.Rounded.VisibilityOff
        "settings" -> Icons.Rounded.Settings
        "hide" -> Icons.Rounded.KeyboardHide
        "send" -> Icons.AutoMirrored.Rounded.Send
        "search" -> Icons.Rounded.Search
        "done" -> Icons.Rounded.Check
        else -> null
    }
    when {
        v != null -> Icon(v, null, tint = tint, modifier = Modifier.size(size))
        slot == "menu" -> GlyphIcon(Glyph.GRID, tint, size)
        slot == "globe" -> GlyphIcon(Glyph.GLOBE, tint, size)
        slot == "emoji_key" -> GlyphIcon(Glyph.EMOJI, tint, size)
        slot == "shift" -> GlyphIcon(Glyph.SHIFT, tint, size)
        slot == "caps" -> GlyphIcon(Glyph.CAPS, tint, size)
        slot == "backspace" -> GlyphIcon(Glyph.BACKSPACE, tint, size)
        slot == "enter" -> GlyphIcon(Glyph.RETURN, tint, size)
        slot == "go" -> GlyphIcon(Glyph.ARROW, tint, size)
        slot == "layout_swap" -> LayoutSwapIcon(tint, size)
        slot == "emoji_recent" -> Icon(Icons.Rounded.History, null, tint = tint, modifier = Modifier.size(size))
        slot.startsWith("emoji_cat_") -> {
            // Emoji tabs in the settings use vector icons, like the other icons.
            val v = when (slot.removePrefix("emoji_cat_").toIntOrNull() ?: 0) {
                1 -> Icons.Rounded.People
                2 -> Icons.Rounded.Pets
                3 -> Icons.Rounded.Restaurant
                4 -> Icons.Rounded.Flight
                5 -> Icons.Rounded.SportsSoccer
                6 -> Icons.Rounded.Lightbulb
                7 -> Icons.Rounded.Favorite
                8 -> Icons.Rounded.Flag
                else -> Icons.Rounded.Mood
            }
            Icon(v, null, tint = tint, modifier = Modifier.size(size))
        }
    }
}

@Composable
internal fun EmojiSettings(settings: KeyboardSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmClearRecentEmoji by remember { mutableStateOf(false) }
    val emojiFontLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val temp = File(context.cacheDir, "emoji_check.ttf")
                    context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } } ?: error("open")
                    requireNotNull(AndroidTypeface.Builder(temp).build())
                    temp.copyTo(File(context.filesDir, KeyboardPrefs.EMOJI_FONT_FILENAME), overwrite = true)
                    temp.delete()
                }.isSuccess
            }
            if (ok) KeyboardPrefs.setEmojiFont(context)
            else Toast.makeText(context, tr("A .ttf font file with colour emoji is needed"), Toast.LENGTH_LONG).show()
        }
    }

    SettingsSection("Emoji style", keywords = listOf("emoji", "size", "style", "font")) {
        EmojiSizeItem(settings)
        GroupItem { EmojiStylePicker(settings) { emojiFontLauncher.launch("*/*") } }
        ToggleItem(
            Icons.Rounded.Keyboard, "Return to letters after emoji",
            "Like in Gboard: pick an emoji — the panel closes and you can keep typing right away",
            settings.emojiReturnToKeyboard
        ) { on -> KeyboardPrefs.edit(context) { putBoolean("emoji_return_keyboard", on) } }
        ActionItem(
            Icons.Rounded.History, "Clear recent emoji", null,
            onClick = { confirmClearRecentEmoji = true }
        )
        if (settings.emojiFontVersion != 0L) {
            ActionItem(
                Icons.Rounded.DeleteOutline, "Remove custom emoji font", null,
                onClick = { KeyboardPrefs.resetEmojiFont(context) }
            )
        }
    }

    if (confirmClearRecentEmoji) {
        AlertDialog(
            onDismissRequest = { confirmClearRecentEmoji = false },
            icon = { Icon(Icons.Rounded.History, null) },
            title = { Text(tr("Clear recent emoji?")) },
            text = { Text(tr("All recently used emojis will be cleared.")) },
            confirmButton = {
                Button(onClick = {
                    confirmClearRecentEmoji = false
                    EmojiRecents.clear(context)
                    Toast.makeText(context, tr("Done"), Toast.LENGTH_SHORT).show()
                }) { Text(tr("Clear")) }
            },
            dismissButton = { TextButton(onClick = { confirmClearRecentEmoji = false }) { Text(tr("Cancel")) } }
        )
    }
}

@Composable
internal fun IconsPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf<IconSlot?>(null) }
    var textFor by remember { mutableStateOf<IconSlot?>(null) }
    var menuFor by remember { mutableStateOf<IconSlot?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    // the list of a few dozen icons is rarely needed — it expands on tap
    var showIcons by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val slot = target
        if (uri != null && slot != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { IconStore.setImage(context, slot.id, uri) }
            if (!ok) Toast.makeText(context, tr("Couldn't open the picture"), Toast.LENGTH_LONG).show()
        }
        target = null
    }
    SettingsSection("Custom icons") {
        ActionItem(
            if (showIcons) Icons.Rounded.ExpandLess else Icons.Rounded.Brush,
            if (showIcons) "Hide the icon list" else "Replace button icons",
            "Your own picture or emoji in place of any icon: menu, microphone, ⌫, Enter, emoji tabs",
            onClick = { showIcons = !showIcons }
        )
    }
    if (showIcons) IconStore.slots.groupBy { it.group }.forEach { (group, slots) ->
        SettingsSection(group) {
            for (slot in slots) {
                val custom = IconStore.userIcon(slot.id)
                GroupItem(onClick = { menuFor = slot }, filterTitle = slot.title) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                            SlotIcon(slot.id, cs.onPrimaryContainer, 24.dp) { DefaultSlotIcon(slot.id, cs.onPrimaryContainer, 24.dp) }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(tr(slot.title), style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                            Text(
                                when (custom) {
                                    null -> tr(if (IconStore.get(slot.id) != null) "From a plugin" else "Default")
                                    is CustomIcon.Picture -> tr(if (custom.tint) "Own picture · tinted with the theme colour" else "Own picture")
                                    is CustomIcon.Label -> tr("Own text: {0}", custom.text)
                                },
                                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                            )
                        }
                        if (custom != null) {
                            IconButton(onClick = { IconStore.reset(context, slot.id) }) { Icon(Icons.Rounded.RestartAlt, "Restore default") }
                        }
                    }
                }
            }
        }
    }
    if (showIcons) SettingsSection(null) {
        ActionItem(Icons.Rounded.RestartAlt, "Restore all icons", null, onClick = { confirmReset = true })
    }

    menuFor?.let { slot ->
        val custom = IconStore.userIcon(slot.id)
        AlertDialog(
            onDismissRequest = { menuFor = null },
            icon = { SlotIcon(slot.id, cs.primary, 32.dp) { DefaultSlotIcon(slot.id, cs.primary, 32.dp) } },
            title = { Text(tr(slot.title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { target = slot; menuFor = null; imageLauncher.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Image, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Picture from gallery"))
                    }
                    FilledTonalButton(onClick = { textFor = slot; menuFor = null }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.EmojiEmotions, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(tr("Emoji or text"))
                    }
                    if (custom is CustomIcon.Picture) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("Tint with theme colour"), Modifier.weight(1f))
                            Switch(checked = custom.tint, onCheckedChange = { IconStore.setTint(context, slot.id, it) })
                        }
                    }
                    if (custom != null) {
                        OutlinedButton(onClick = { IconStore.reset(context, slot.id); menuFor = null }, modifier = Modifier.fillMaxWidth()) {
                            Text(tr("Restore default"))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text(tr("Done")) } }
        )
    }
    textFor?.let { slot ->
        TextInputDialog(slot.title, (IconStore.userIcon(slot.id) as? CustomIcon.Label)?.text.orEmpty(), "Emoji or up to 6 characters", onDismiss = { textFor = null }) { v ->
            if (v.isNotBlank()) IconStore.setText(context, slot.id, v.trim()) else IconStore.reset(context, slot.id)
            textFor = null
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(tr("Restore all icons?")) },
            text = { Text(tr("Your pictures and texts will be deleted.")) },
            confirmButton = { Button(onClick = { IconStore.resetAll(context); confirmReset = false }) { Text(tr("Restore")) } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(tr("Cancel")) } }
        )
    }
}

// ----------------------------------------------------------------------- toolbar

internal fun computeReorderRowStridePx(
    columnHeightPx: Float,
    itemCount: Int,
    spacingPx: Float,
    fallbackStridePx: Float
): Float {
    return if (columnHeightPx > 0f && itemCount > 0) {
        (columnHeightPx + spacingPx) / itemCount
    } else {
        fallbackStridePx
    }
}

internal fun reorderListItem(list: List<String>, draggedId: String, targetId: String): List<String>? {
    val fromIndex = list.indexOf(draggedId)
    val toIndex = list.indexOf(targetId)
    if (fromIndex < 0 || toIndex < 0 || fromIndex == toIndex) return null
    val next = list.toMutableList()
    val moved = next.removeAt(fromIndex)
    next.add(toIndex, moved)
    return next
}

@Composable
internal fun ToolbarPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val cs = MaterialTheme.colorScheme
    val setScrollEnabled = LocalSettingsScrollEnabled.current
    val latestSettings by rememberUpdatedState(settings)

    val rowSpacing = 2.dp
    val rowSpacingPx = with(density) { rowSpacing.toPx() }
    val fallbackStridePx = with(density) { 62.dp.toPx() }

    val catalog = Toolbar.catalog()
    val byId = catalog.associateBy { it.id }
    val latestById by rememberUpdatedState(byId)
    val hidden = settings.toolbarHiddenSet
    val arranger = PluginRepository.toolbarArranger

    val savedToolbarOrder = remember(catalog, settings.toolbarOrder, hidden) {
        Toolbar.arrange(catalog.map { it.id }, settings.toolbarOrderList, hidden, includeHidden = true)
    }
    var workingToolbarItems by remember { mutableStateOf(savedToolbarOrder) }
    var draggingToolbarId by remember { mutableStateOf<String?>(null) }
    var toolbarFingerY by remember { mutableFloatStateOf(0f) }
    var toolbarGrabOffsetY by remember { mutableFloatStateOf(0f) }
    var toolbarColumnHeightPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(savedToolbarOrder) {
        if (draggingToolbarId == null) {
            workingToolbarItems = savedToolbarOrder
        }
    }

    fun saveOrder(list: List<String>) = KeyboardPrefs.edit(context) {
        putString("toolbar_order", list.joinToString(","))
    }

    val editLabels = linkedMapOf(
        "home" to "Start of line", "end" to "End of line", "select_all" to "Select all",
        "deselect_all" to "Deselect all",
        "up" to "Up arrow", "left" to "Left arrow", "resize" to "Resize keyboard",
        "right" to "Right arrow", "down" to "Down arrow", "cut" to "Cut",
        "copy" to "Copy", "paste" to "Paste", "undo" to "Undo",
        "redo" to "Redo"
    )
    val savedEditOrder = remember(settings.editBarOrder) {
        val stored = settings.editBarOrderList
        stored.filter { it in editLabels } + editLabels.keys.filter { it !in stored }
    }
    var workingEditItems by remember { mutableStateOf(savedEditOrder) }
    var draggingEditId by remember { mutableStateOf<String?>(null) }
    var editFingerY by remember { mutableFloatStateOf(0f) }
    var editGrabOffsetY by remember { mutableFloatStateOf(0f) }
    var editColumnHeightPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(savedEditOrder) {
        if (draggingEditId == null) {
            workingEditItems = savedEditOrder
        }
    }

    fun saveEditOrder(ids: List<String>) = KeyboardPrefs.edit(context) {
        putString("edit_bar_order", ids.joinToString(","))
    }

    val isAnyDragging = draggingToolbarId != null || draggingEditId != null
    DisposableEffect(isAnyDragging) {
        setScrollEnabled(!isAnyDragging)
        onDispose { setScrollEnabled(true) }
    }

    // поиск по странице: фильтрует разделы; печатать можно своей клавиатурой
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    PillField(query, { query = it }, "Search the toolbar settings…", Icons.Rounded.Search, tonal = true)
    val q = query.trim()
    val latestQuery by rememberUpdatedState(q)
    fun hit(vararg texts: String?) = q.isBlank() || texts.any { t -> t != null && (t.contains(q, true) || tr(t).contains(q, true)) }

    InfoCard(
        Icons.Rounded.DragIndicator,
        "The order of the toolbar buttons (the grid button at the top left). The order on the keyboard itself " +
            "changes too: press and hold a button, then drag it left or right."
    )
    if (hit("Size", "Top bar thickness")) SettingsSection("Size") {
        SliderItem(
            icon = Icons.Rounded.Height, title = "Top bar thickness",
            value = settings.headerHeightDp, range = 40f..60f,
            format = { "${it.roundToInt()} dp" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("header_height_dp", v) } }
        )
    }
    if (hit("Toolbar button", "Functions panel button")) SettingsSection("Toolbar button") {
        ToggleItem(
            Icons.Rounded.Apps, "Functions panel button",
            if (!settings.showHeader) "The top bar is off"
            else if (settings.toolsButton) "The grid button, to the left of the suggestions"
            else if (settings.showSuggestions) "Hidden: the functions panel appears when the field is empty"
            else "Hidden: suggestions are off, so the functions panel is always visible",
            settings.toolsButton
        ) { KeyboardPrefs.edit(context) { putBoolean("tools_button", it) } }
    }
    if (arranger != null && hit("Restore the default toolbar order", arranger.name)) SettingsSection(null) {
        ActionItem(Icons.Rounded.Extension, "Restore the default toolbar order", arranger.name,
            onClick = { PluginRepository.setToolbarLayoutOwner(context, null) })
    }

    fun currentShownToolbarItems(): List<String> {
        val queryNow = latestQuery
        val mapNow = latestById
        return workingToolbarItems.filter { id ->
            queryNow.isBlank() || listOf("Toolbar buttons", "Buttons", mapNow[id]?.title).any { t ->
                t != null && (t.contains(queryNow, true) || tr(t).contains(queryNow, true))
            }
        }
    }

    val shownButtons = workingToolbarItems.filter { id -> hit("Toolbar buttons", "Buttons", byId[id]?.title) }

    if (shownButtons.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                tr("Toolbar buttons"),
                modifier = Modifier.padding(start = 16.dp),
                style = MaterialTheme.typography.titleSmall.copy(letterSpacing = 0.15.sp),
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
            val totalItems = shownButtons.size
            val rowStridePx = computeReorderRowStridePx(
                columnHeightPx = toolbarColumnHeightPx,
                itemCount = totalItems,
                spacingPx = rowSpacingPx,
                fallbackStridePx = fallbackStridePx
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { clip = false }
                    .onGloballyPositioned { coords ->
                        if (coords.size.height > 0) toolbarColumnHeightPx = coords.size.height.toFloat()
                    }
                    .pointerInput(Unit) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { offset ->
                                val currentItems = currentShownToolbarItems()
                                if (currentItems.isEmpty()) return@detectDragGesturesAfterLongPress
                                val stride = computeReorderRowStridePx(
                                    columnHeightPx = toolbarColumnHeightPx,
                                    itemCount = currentItems.size,
                                    spacingPx = rowSpacingPx,
                                    fallbackStridePx = fallbackStridePx
                                )
                                val hitIndex = (offset.y / stride).toInt().coerceIn(0, currentItems.lastIndex)
                                draggingToolbarId = currentItems[hitIndex]
                                toolbarFingerY = offset.y
                                toolbarGrabOffsetY = offset.y - hitIndex * stride
                                setScrollEnabled(false)
                                HapticsEngine.tick(context, view, latestSettings)
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val id = draggingToolbarId ?: return@detectDragGesturesAfterLongPress
                                toolbarFingerY += dragAmount.y
                                val currentItems = currentShownToolbarItems()
                                if (currentItems.isEmpty()) return@detectDragGesturesAfterLongPress
                                val stride = computeReorderRowStridePx(
                                    columnHeightPx = toolbarColumnHeightPx,
                                    itemCount = currentItems.size,
                                    spacingPx = rowSpacingPx,
                                    fallbackStridePx = fallbackStridePx
                                )
                                val rowHeightPx = (stride - rowSpacingPx).coerceAtLeast(1f)
                                val currentIndex = currentItems.indexOf(id)
                                if (currentIndex >= 0) {
                                    val cardCenterY = (toolbarFingerY - toolbarGrabOffsetY) + rowHeightPx * 0.5f
                                    val targetIndex = (cardCenterY / stride).toInt().coerceIn(0, currentItems.lastIndex)
                                    if (targetIndex != currentIndex) {
                                        val targetId = currentItems[targetIndex]
                                        val nextList = reorderListItem(workingToolbarItems, id, targetId)
                                        if (nextList != null) {
                                            workingToolbarItems = nextList
                                            saveOrder(nextList)
                                            HapticsEngine.tick(context, view, latestSettings)
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                if (draggingToolbarId != null) {
                                    saveOrder(workingToolbarItems)
                                    draggingToolbarId = null
                                    toolbarFingerY = 0f
                                    toolbarGrabOffsetY = 0f
                                    setScrollEnabled(true)
                                }
                            },
                            onDragCancel = {
                                if (draggingToolbarId != null) {
                                    saveOrder(workingToolbarItems)
                                    draggingToolbarId = null
                                    toolbarFingerY = 0f
                                    toolbarGrabOffsetY = 0f
                                    setScrollEnabled(true)
                                }
                            }
                        )
                    },
                verticalArrangement = Arrangement.spacedBy(rowSpacing)
            ) {
                shownButtons.forEachIndexed { index, id ->
                    val def = byId[id] ?: return@forEachIndexed
                    val visible = id !in hidden
                    val isDragging = draggingToolbarId == id
                    val slotTopY = index * rowStridePx
                    val visualOffsetY = if (isDragging) (toolbarFingerY - toolbarGrabOffsetY - slotTopY) else 0f
                    val cardShape = groupCardShape(index, totalItems, outerCorner = 24.dp, innerCorner = 6.dp)

                    key(id) {
                        Surface(
                            modifier = Modifier
                                .zIndex(if (isDragging) 10f else 0f)
                                .graphicsLayer {
                                    translationY = visualOffsetY
                                    val s = if (isDragging) 1.025f else 1f
                                    scaleX = s
                                    scaleY = s
                                    shadowElevation = 0f
                                    clip = false
                                }
                                .fillMaxWidth(),
                            shape = cardShape,
                            color = cs.surfaceBright,
                            shadowElevation = 0.dp,
                            tonalElevation = 0.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(Modifier.size(40.dp).clip(CircleShape).background(if (visible) cs.secondaryContainer else cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                                    val tint = if (visible) cs.onSecondaryContainer else cs.outline
                                    when {
                                        def.slot != null && def.icon != null -> SlotIcon(def.slot, tint, 20.dp) { Icon(def.icon, null, tint = tint, modifier = Modifier.size(20.dp)) }
                                        def.spec != null -> SpecIcon(def.spec, tint, 20.dp)
                                        def.icon != null -> Icon(def.icon, null, tint = tint, modifier = Modifier.size(20.dp))
                                    }
                                }
                                Text(
                                    tr(def.title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                                    color = if (visible) cs.onSurface else cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Icon(Icons.Rounded.DragIndicator, "Press and hold to drag", tint = cs.outline, modifier = Modifier.padding(end = 4.dp))
                                Switch(
                                    checked = visible,
                                    onCheckedChange = { on -> Toolbar.setHidden(context, if (on) hidden - id else hidden + id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val editHidden = settings.editBarHiddenSet
    val editIcons = mapOf(
        "home" to Icons.Rounded.FirstPage, "end" to Icons.Rounded.LastPage,
        "select_all" to Icons.Rounded.SelectAll, "deselect_all" to DeselectAllIcon,
        "resize" to Icons.Rounded.CropFree,
        "up" to Icons.Rounded.KeyboardArrowUp, "left" to Icons.Rounded.KeyboardArrowLeft,
        "right" to Icons.Rounded.KeyboardArrowRight, "down" to Icons.Rounded.KeyboardArrowDown,
        "cut" to Icons.Rounded.ContentCut, "copy" to Icons.Rounded.ContentCopy,
        "paste" to Icons.Rounded.ContentPaste, "undo" to Icons.AutoMirrored.Rounded.Undo,
        "redo" to Icons.AutoMirrored.Rounded.Redo
    )

    fun currentShownEditItems(): List<String> {
        val queryNow = latestQuery
        return workingEditItems.filter { id ->
            queryNow.isBlank() || listOf("Action bar", "Editing bar", "Choose which editing controls appear", editLabels[id]).any { t ->
                t != null && (t.contains(queryNow, true) || tr(t).contains(queryNow, true))
            }
        }
    }

    val shownEdit = workingEditItems.filter { id -> hit("Action bar", "Editing bar", "Choose which editing controls appear", editLabels[id]) }

    if (shownEdit.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                tr("Action bar"),
                modifier = Modifier.padding(start = 16.dp),
                style = MaterialTheme.typography.titleSmall.copy(letterSpacing = 0.15.sp),
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                tr("Choose which editing controls appear. Press and hold the drag handle, then move an item to any position."),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val totalEditItems = shownEdit.size
            val editRowStridePx = computeReorderRowStridePx(
                columnHeightPx = editColumnHeightPx,
                itemCount = totalEditItems,
                spacingPx = rowSpacingPx,
                fallbackStridePx = fallbackStridePx
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { clip = false }
                    .onGloballyPositioned { coords ->
                        if (coords.size.height > 0) editColumnHeightPx = coords.size.height.toFloat()
                    }
                    .pointerInput(Unit) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { offset ->
                                val currentItems = currentShownEditItems()
                                if (currentItems.isEmpty()) return@detectDragGesturesAfterLongPress
                                val stride = computeReorderRowStridePx(
                                    columnHeightPx = editColumnHeightPx,
                                    itemCount = currentItems.size,
                                    spacingPx = rowSpacingPx,
                                    fallbackStridePx = fallbackStridePx
                                )
                                val hitIndex = (offset.y / stride).toInt().coerceIn(0, currentItems.lastIndex)
                                draggingEditId = currentItems[hitIndex]
                                editFingerY = offset.y
                                editGrabOffsetY = offset.y - hitIndex * stride
                                setScrollEnabled(false)
                                HapticsEngine.tick(context, view, latestSettings)
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val id = draggingEditId ?: return@detectDragGesturesAfterLongPress
                                editFingerY += dragAmount.y
                                val currentItems = currentShownEditItems()
                                if (currentItems.isEmpty()) return@detectDragGesturesAfterLongPress
                                val stride = computeReorderRowStridePx(
                                    columnHeightPx = editColumnHeightPx,
                                    itemCount = currentItems.size,
                                    spacingPx = rowSpacingPx,
                                    fallbackStridePx = fallbackStridePx
                                )
                                val rowHeightPx = (stride - rowSpacingPx).coerceAtLeast(1f)
                                val currentIndex = currentItems.indexOf(id)
                                if (currentIndex >= 0) {
                                    val cardCenterY = (editFingerY - editGrabOffsetY) + rowHeightPx * 0.5f
                                    val targetIndex = (cardCenterY / stride).toInt().coerceIn(0, currentItems.lastIndex)
                                    if (targetIndex != currentIndex) {
                                        val targetId = currentItems[targetIndex]
                                        val nextList = reorderListItem(workingEditItems, id, targetId)
                                        if (nextList != null) {
                                            workingEditItems = nextList
                                            saveEditOrder(nextList)
                                            HapticsEngine.tick(context, view, latestSettings)
                                        }
                                    }
                                }
                            },
                            onDragEnd = {
                                if (draggingEditId != null) {
                                    saveEditOrder(workingEditItems)
                                    draggingEditId = null
                                    editFingerY = 0f
                                    editGrabOffsetY = 0f
                                    setScrollEnabled(true)
                                }
                            },
                            onDragCancel = {
                                if (draggingEditId != null) {
                                    saveEditOrder(workingEditItems)
                                    draggingEditId = null
                                    editFingerY = 0f
                                    editGrabOffsetY = 0f
                                    setScrollEnabled(true)
                                }
                            }
                        )
                    },
                verticalArrangement = Arrangement.spacedBy(rowSpacing)
            ) {
                shownEdit.forEachIndexed { index, id ->
                    val visible = id !in editHidden
                    val isDragging = draggingEditId == id
                    val slotTopY = index * editRowStridePx
                    val visualOffsetY = if (isDragging) (editFingerY - editGrabOffsetY - slotTopY) else 0f
                    val cardShape = groupCardShape(index, totalEditItems, outerCorner = 24.dp, innerCorner = 6.dp)

                    key(id) {
                        Surface(
                            modifier = Modifier
                                .zIndex(if (isDragging) 10f else 0f)
                                .graphicsLayer {
                                    translationY = visualOffsetY
                                    val s = if (isDragging) 1.025f else 1f
                                    scaleX = s
                                    scaleY = s
                                    shadowElevation = 0f
                                    clip = false
                                }
                                .fillMaxWidth(),
                            shape = cardShape,
                            color = cs.surfaceBright,
                            shadowElevation = 0.dp,
                            tonalElevation = 0.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape).background(if (visible) cs.secondaryContainer else cs.surfaceContainerHighest),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val tint = if (visible) cs.onSecondaryContainer else cs.outline
                                    Icon(editIcons.getValue(id), null, tint = tint, modifier = Modifier.size(20.dp))
                                }
                                Text(
                                    tr(editLabels.getValue(id)), Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (visible) cs.onSurface else cs.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Icon(Icons.Rounded.DragIndicator, "Press and hold to drag", tint = cs.outline, modifier = Modifier.padding(end = 4.dp))
                                Switch(checked = visible, onCheckedChange = { on ->
                                    KeyboardPrefs.edit(context) {
                                        val next = if (on) editHidden - id else editHidden + id
                                        putString("edit_bar_hidden", next.joinToString(","))
                                    }
                                })
                            }
                        }
                    }
                }
            }
        }
    }
    if (hit("Reset button order", "Show all toolbar buttons")) SettingsSection(null) {
        ActionItem(Icons.Rounded.RestartAlt, "Reset button order", "Show all toolbar buttons", onClick = {
            KeyboardPrefs.edit(context) {
                remove("toolbar_order"); remove("toolbar_hidden")
                remove("edit_bar_order"); remove("edit_bar_hidden")
            }
        })
    }
}

/** Emoji styles: the system set, all discovered built-in packs (sprites & .ttf fonts), and a custom font. */
@Composable
internal fun EmojiStylePicker(settings: KeyboardSettings, onCustom: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val font = remember(settings.emojiFontVersion) { FontRepository.emoji(context, settings.emojiFontVersion) }
    val packs = remember(context) { EmojiStyles.builtIn(context) }
    val catalogCount = EmojiCatalog.categories.sumOf { it.items.size }
    val packCounts by produceState(initialValue = emptyMap<String, Int>(), packs, catalogCount) {
        value = withContext(Dispatchers.Default) {
            packs.associate { p -> p.id to EmojiStyles.emojiCount(context, p) }
        }
    }
    val activeStyle = EmojiStyles.normalizeStyle(settings.emojiStyle)

    data class StyleOption(val id: String, val title: String, val countLabel: String)
    val options = buildList {
        add(StyleOption(EmojiStyles.SYSTEM, tr("System"), if (catalogCount > 0) "$catalogCount emojis" else tr("Device default")))
        for (p in packs) {
            val n = packCounts[p.id] ?: 0
            val label = if (n > 0) "$n emojis" else p.license
            add(StyleOption(p.id, p.title, label))
        }
        add(StyleOption(EmojiStyles.CUSTOM, tr("Custom font…"), if (settings.emojiFontVersion != 0L) tr("Imported .ttf") else tr("Pick a .ttf file")))
    }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { opt ->
            val sel = activeStyle == opt.id
            Column(
                Modifier.width(142.dp).clip(RoundedCornerShape(if (sel) 26.dp else 16.dp))
                    .background(if (sel) cs.primaryContainer else cs.surfaceContainerHigh)
                    .clickable {
                        if (opt.id == EmojiStyles.CUSTOM && settings.emojiFontVersion == 0L) onCustom()
                        else KeyboardPrefs.edit(context) { putString("emoji_style", opt.id) }
                    }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf("😀", "😍", "👍🏽", "🍕").forEach {
                        EmojiGlyph(it, 26.dp, opt.id, font, customFontVersion = settings.emojiFontVersion)
                    }
                }
                Text(
                    opt.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (sel) cs.onPrimaryContainer else cs.onSurface,
                    maxLines = 2,
                    minLines = 2
                )
                Text(
                    opt.countLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (sel) cs.onPrimaryContainer.copy(alpha = 0.78f) else cs.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

// ----------------------------------------------------------------------- custom language layout

/** Save a language's rows (null — restore the language's default layout). */
private fun saveLangLayout(context: Context, langId: String, rows: List<List<String>>?) {
    val stored = KeyboardPrefs.current(context).langLayouts
    val o = runCatching { JSONObject(stored.ifBlank { "{}" }) }.getOrDefault(JSONObject())
    if (rows == null) o.remove(langId) else o.put(langId, JSONArray(rows.map { JSONArray(it) }))
    KeyboardPrefs.edit(context) { putString("lang_layouts", if (o.length() == 0) "" else o.toString()) }
}

@Composable
internal fun LangLayoutDialog(lang: KeyboardLanguage, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val original = remember(lang.id) { Languages.original(lang.id) ?: lang }
    var text by remember(lang.id) { mutableStateOf(lang.rows.joinToString("\n", transform = Languages::rowToText)) }
    var pickingLayout by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    val rows = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val parsed = rows.map { Languages.parseRowText(it) }
    val error = when {
        parsed.isEmpty() -> tr("At least one row is needed")
        parsed.size > 5 -> tr("No more than 5 rows")
        parsed.any { it.size > 14 } -> tr("No more than 14 keys per row")
        else -> null
    }
    fun fill(rows: List<List<String>>) {
        text = rows.joinToString("\n", transform = Languages::rowToText)
        pickingLayout = false
    }
    if (pickingLayout) {
        val query = search.trim()
        val presets = Languages.presets.filter { (name, _) -> name.contains(query, ignoreCase = true) }
        val choices = remember(search, lang.id, Languages.extra) {
            Languages.all.filter {
                it.id != lang.id &&
                    listOf(it.displayTitle(), it.title, it.spaceLabel, it.id).any { label -> label.contains(query, ignoreCase = true) }
            }
        }
        AlertDialog(
            onDismissRequest = { pickingLayout = false },
            title = { Text(tr("Choose a layout")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(search, { search = it }, label = { Text(tr("Layout or language name")) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (query.isNotEmpty() && choices.isEmpty() && presets.isEmpty()) Text(tr("Nothing found"))
                    val layoutListState = androidx.compose.foundation.lazy.rememberLazyListState()
                    val showDefault = query.isEmpty()
                    val totalLayoutItems = (if (showDefault) 1 else 0) + presets.size + choices.size
                    Box(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                        LazyColumn(state = layoutListState, modifier = Modifier.fillMaxWidth()) {
                            if (showDefault) item {
                                ListItem(
                                    headlineContent = { Text(tr("Language default")) },
                                    modifier = Modifier.clickable { fill(original.rows) }
                                )
                            }
                            items(presets) { (name, rows) ->
                                ListItem(
                                    headlineContent = { Text(name) },
                                    modifier = Modifier.clickable { fill(rows.map(Languages::parseRowText)) }
                                )
                            }
                            items(choices, key = { it.id }) { choice ->
                                ListItem(
                                    headlineContent = { Text(choice.displayTitle()) },
                                    supportingContent = { Text(choice.rows.first().take(6).joinToString(" ")) },
                                    modifier = Modifier.clickable { fill(choice.rows) }
                                )
                            }
                        }
                        ConditionalLazyFastScrollbar(
                            listState = layoutListState,
                            totalItems = totalLayoutItems,
                            letterForIndex = { idx ->
                                val afterDefault = if (showDefault) idx - 1 else idx
                                when {
                                    afterDefault < 0 -> null
                                    afterDefault < presets.size -> presets[afterDefault].first
                                    else -> choices.getOrNull(afterDefault - presets.size)?.displayTitle()
                                }
                            }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingLayout = false }) { Text(tr("Back")) } }
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Keyboard, null) },
        title = { Text(tr("Layout: {0}", lang.displayTitle())) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    tr("Dictionary, suggestions and voice input stay with the language — only the keys change. The last row gets Shift and ⌫."),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
                OutlinedButton(onClick = { search = ""; pickingLayout = true }) { Text(tr("Choose a layout")) }
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    label = { Text(tr("Rows — one per line")) },
                    supportingText = { Text(error ?: tr("Letras sueltas: qwerty. Teclas de varios caracteres: sh ch ŋ. Una tecla de varios caracteres: [\"sh\"].")) },
                    isError = error != null,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val same = parsed == original.rows
                saveLangLayout(context, lang.id, if (same) null else parsed)
                onDismiss()
            }, enabled = error == null) { Text(tr("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

private const val MY_WORDS_SHOWN = 200

/** “My dictionary”: words that are not in the language's dictionary (accented forms, names, terms). */
@Composable
internal fun MyWordsPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val langs = remember(settings.languages, settings.langLayouts, Languages.extra) { Languages.enabled(settings) }
    val lang = rememberActiveLanguage(settings)
    val activeLabel = lang.activeDisplayLabel()
    val code = lang.dict ?: lang.id
    var all by remember { mutableStateOf(WordPredictorEngine.readMyWords(context)) }
    var adding by remember { mutableStateOf(false) }
    var editingWord by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmClearLearnedWords by remember { mutableStateOf(false) }
    // shortcuts live here too, inside “My dictionary”: on a space they expand into the full text
    var shortcuts by remember { mutableStateOf(WordPredictorEngine.readMyShortcuts(context)) }
    val scope = rememberCoroutineScope()
    val words = all[code].orEmpty()
    // поиск по словарю: фильтрует слова и ярлыки, печатать можно своей клавиатурой
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    PillField(query, { query = it }, "Search my dictionary…", Icons.Rounded.Search, tonal = true)
    val q = query.trim()
    val shownWords = remember(words, q) {
        val filtered = if (q.isBlank()) words else words.filter { it.contains(q, true) }
        filtered.take(MY_WORDS_SHOWN)
    }
    val shownShortcuts = remember(shortcuts, q) {
        if (q.isBlank()) shortcuts.entries.sortedBy { it.key }
        else shortcuts.entries.filter { (s, p) -> s.contains(q, true) || p.contains(q, true) }.sortedBy { it.key }
    }
    val fastScrollLetters = LocalFastScrollLetters.current
    LaunchedEffect(shownWords, shownShortcuts) {
        fastScrollLetters.value = buildList {
            addAll(shownWords.sortedBy { it.lowercase() })
            addAll(shownShortcuts.map { it.key })
        }
    }
    DisposableEffect(Unit) {
        onDispose { fastScrollLetters.value = emptyList() }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val input = context.contentResolver.openInputStream(uri) ?: error(tr("The file didn't open"))
                    // streamed: a dictionary of hundreds of megabytes must not end up in memory in full
                    input.use { WordPredictorEngine.importMyWords(context, lang, it) }
                }
            }
            all = WordPredictorEngine.readMyWords(context)
            r.onSuccess { n ->
                val capped = all[code].orEmpty().size >= WordPredictorEngine.MAX_MY_WORDS
                val msg = when {
                    capped && n <= 0 -> tr("The dictionary is already full: {0} words", WordPredictorEngine.MAX_MY_WORDS)
                    capped -> tr("Words added: {0}. Dictionary limit: {1} words", n, WordPredictorEngine.MAX_MY_WORDS)
                    n > 0 -> tr("Words added: {0}", n)
                    else -> tr("Nothing to add")
                }
                Toast.makeText(context, msg, if (capped) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(context, tr("Error: {0}", it.message), Toast.LENGTH_LONG).show() }
        }
    }

    // ярлыки больше не закреплены наверху страницы: они живут в списке внизу,
    // и новое сохранение появляется ниже, а не всплывает над «Add words»
    var editingShortcut by remember { mutableStateOf<String?>(null) }
    SettingsSection(null) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = cs.primaryContainer
            ) {
                Text(
                    activeLabel,
                    Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.weight(1f))
            Surface(
                shape = RoundedCornerShape(50),
                color = cs.secondaryContainer
            ) {
                Text(
                    tr("Shortcuts: {0}", shortcuts.size) + "  ·  " + tr("Words: {0}", words.size),
                    Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSecondaryContainer
                )
            }
        }
        if (langs.size > 1) {
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                langs.forEach { l ->
                    FilterChip(
                        selected = l.id == lang.id,
                        onClick = { Languages.setActive(context, l.id) },
                        label = { Text(l.activeDisplayLabel(), maxLines = 1) }
                    )
                }
            }
        }
        val topCount = if (words.isNotEmpty()) 4 else 3
        var topIdx = 0
        ActionItem(Icons.Rounded.Add, "Add words", activeLabel, shape = groupCardShape(topIdx++, topCount), onClick = { adding = true })
        ActionItem(
            Icons.Rounded.UploadFile, "Import a dictionary from a file",
            "A .txt file: words on separate lines or separated by spaces; a Gboard export works too",
            shape = groupCardShape(topIdx++, topCount),
            onClick = {
                runCatching { fileLauncher.launch(arrayOf("*/*")) }.onFailure {
                    Toast.makeText(context, tr("No file picker app on this phone"), Toast.LENGTH_LONG).show()
                }
            }
        )
        if (words.isNotEmpty()) ActionItem(Icons.Rounded.DeleteForever, "Delete all words", activeLabel, shape = groupCardShape(topIdx++, topCount), onClick = { confirmClear = true })
        ActionItem(
            Icons.Rounded.AutoFixHigh,
            "Clear learned words",
            "Suggestions will forget your words and word pairs",
            shape = groupCardShape(topIdx++, topCount),
            onClick = { confirmClearLearnedWords = true }
        )
    }

    if (shownWords.isNotEmpty() || shownShortcuts.isNotEmpty()) {
        SettingsSection("Custom words & shortcuts") {
            val customTotal = shownWords.size + shownShortcuts.size
            var customIdx = 0
            // a large imported dictionary is not shown in full: a long list slows the page down
            if (q.isBlank() && words.size > MY_WORDS_SHOWN) Text(
                tr("Showing the latest {0}", MY_WORDS_SHOWN),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
            )
            shownWords.forEach { w ->
                GroupItem(onClick = { editingWord = w }, shape = groupCardShape(customIdx++, customTotal)) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(w, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = {
                            WordPredictorEngine.removeMyWord(context, lang, w)
                            all = WordPredictorEngine.readMyWords(context)
                        }) { Icon(Icons.Rounded.Close, tr("Delete")) }
                    }
                }
            }
            shownShortcuts.forEach { (s, p) ->
                GroupItem(onClick = { editingShortcut = s }, shape = groupCardShape(customIdx++, customTotal)) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(s, style = MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(p, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = {
                            WordPredictorEngine.removeMyShortcut(context, s)
                            shortcuts = WordPredictorEngine.readMyShortcuts(context)
                        }) { Icon(Icons.Rounded.Close, tr("Delete")) }
                    }
                }
            }
        }
    }

    if (confirmClearLearnedWords) {
        AlertDialog(
            onDismissRequest = { confirmClearLearnedWords = false },
            icon = { Icon(Icons.Rounded.RestartAlt, null) },
            title = { Text(tr("Clear the dictionary?")) },
            text = { Text(tr("All learned words will be deleted.")) },
            confirmButton = {
                Button(onClick = {
                    confirmClearLearnedWords = false
                    WordPredictorEngine.clearUserData()
                    CjkUser.clear()
                    Toast.makeText(context, tr("Done"), Toast.LENGTH_SHORT).show()
                }) { Text(tr("Clear")) }
            },
            dismissButton = { TextButton(onClick = { confirmClearLearnedWords = false }) { Text(tr("Cancel")) } }
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(tr("Delete all words?")) },
            text = { Text(tr("My dictionary for “{0}” will be emptied", activeLabel)) },
            confirmButton = {
                Button(onClick = {
                    confirmClear = false
                    WordPredictorEngine.clearMyWords(context, lang)
                    all = WordPredictorEngine.readMyWords(context)
                }) { Text(tr("Delete")) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("Cancel")) } }
        )
    }
    if (adding) {
        AddWordsDialog(onDismiss = { adding = false }) { sh, ph ->
            adding = false
            when {
                sh.isNotEmpty() && WordPredictorEngine.addMyShortcut(context, sh, ph) -> {
                    shortcuts = WordPredictorEngine.readMyShortcuts(context)
                }
                sh.isEmpty() && ph.isNotEmpty() -> {
                    WordPredictorEngine.addMyWords(context, lang, ph)
                    all = WordPredictorEngine.readMyWords(context)
                }
                else -> Toast.makeText(context, tr("The shortcut wasn't added: the field is empty or it contains a space"), Toast.LENGTH_SHORT).show()
            }
        }
    }
    if (editingWord != null) {
        // a saved word opens the same shortcut + full-text dialogue for updating;
        // the shortcut field starts empty: an update must not re-save a slot at the top of the page
        val oldShortcut = shortcuts.entries.firstOrNull { it.value == editingWord }?.key
        AddWordsDialog(
            initialShortcut = "",
            initialPhrase = editingWord ?: "",
            onDismiss = { editingWord = null }
        ) { sh, ph ->
            val old = editingWord ?: return@AddWordsDialog
            editingWord = null
            // правка остаётся на месте прежнего слова в списке, а не всплывает наверх как «свежая»
            if (ph.isNotEmpty() && ph != old) WordPredictorEngine.updateMyWord(context, lang, old, ph)
            when {
                // ярлык сохраняется только если пользователь сам его вписал
                sh.isNotEmpty() && ph.isNotEmpty() -> {
                    if (oldShortcut != null && !oldShortcut.equals(sh, ignoreCase = true)) {
                        WordPredictorEngine.removeMyShortcut(context, oldShortcut)
                    }
                    WordPredictorEngine.addMyShortcut(context, sh, ph)
                }
                // пустое поле стирает и автоматический ярлык-зеркало (старое слово → новое)
                sh.isEmpty() && oldShortcut != null && oldShortcut.equals(old.trim(), ignoreCase = true) ->
                    WordPredictorEngine.removeMyShortcut(context, oldShortcut)
            }
            all = WordPredictorEngine.readMyWords(context)
            shortcuts = WordPredictorEngine.readMyShortcuts(context)
        }
    }
    if (editingShortcut != null) {
        // правка ярлыка: обновляет его же запись, не создавая новую и не поднимая наверх
        AddWordsDialog(
            initialShortcut = editingShortcut ?: "",
            initialPhrase = shortcuts[editingShortcut] ?: "",
            onDismiss = { editingShortcut = null }
        ) { sh, ph ->
            val oldKey = editingShortcut
            editingShortcut = null
            if (sh.isNotEmpty() && ph.isNotEmpty()) {
                if (oldKey != null && !oldKey.equals(sh, ignoreCase = true)) {
                    WordPredictorEngine.removeMyShortcut(context, oldKey)
                }
                WordPredictorEngine.addMyShortcut(context, sh, ph)
            }
            shortcuts = WordPredictorEngine.readMyShortcuts(context)
        }
    }
}

/** The “Add words” dialogue: full text above and shortcut below with clear labels. */
@Composable
private fun AddWordsDialog(
    initialShortcut: String = "",
    initialPhrase: String = "",
    onDismiss: () -> Unit,
    onDone: (shortcut: String, phrase: String) -> Unit
) {
    var short by remember { mutableStateOf(initialShortcut) }
    var phrase by remember { mutableStateOf(initialPhrase) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Add words")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Full text"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    value = phrase, onValueChange = { phrase = it },
                    placeholder = { Text(tr("Full text: for example, on my way")) },
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(tr("Shortcut"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    value = short, onValueChange = { short = it }, singleLine = true,
                    placeholder = { Text(tr("Shortcut: for example, omw")) },
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            // сокращение необязательно: можно сохранить и просто слово — правка не обязана заводить ярлык
            Button(
                onClick = { onDone(short.trim(), phrase.trim()) },
                enabled = phrase.isNotBlank() && (short.isBlank() || !short.any { it.isWhitespace() })
            ) { Text(tr("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}
