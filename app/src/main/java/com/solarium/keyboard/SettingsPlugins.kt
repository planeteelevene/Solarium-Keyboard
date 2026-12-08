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
// SETTINGS: PLUGINS AND MODS
// ============================================================================

@Composable
internal fun PluginsPage() {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val plugins = PluginRepository.plugins
    val appSettings by KeyboardPrefs.observe()
    val errors = PluginRepository.errors
    var expanded by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<KeyboardPlugin?>(null) }
    var pendingNetwork by remember { mutableStateOf<KeyboardPlugin?>(null) }
    var linkDialog by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var downloading by remember { mutableStateOf(false) }
    var linkError by remember { mutableStateOf(false) }
    var linkPreview by remember { mutableStateOf<Pair<String, KeyboardPlugin>?>(null) }
    var previewUrl by remember { mutableStateOf("") }
    var checkingLinks by remember { mutableStateOf(false) }
    var linkRevision by remember { mutableIntStateOf(0) }

    fun onImported(r: Result<KeyboardPlugin>) {
        r.onSuccess { p ->
            Toast.makeText(context, tr("Plugin “{0}” installed", tr(p.name)), Toast.LENGTH_SHORT).show()
            expanded = p.id
            if (p.usesNetwork || p.permissions.any { it in setOf("read_text", "clipboard", "launch", "ai", "sensors", "microphone", "app_info", "media", "screen") }) pendingNetwork = p
        }.onFailure { Toast.makeText(context, tr("Error: {0}", it.message), Toast.LENGTH_LONG).show() }
    }
    val modExampleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/javascript")) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.assets.open("examples/my-mod.js").use { it.readBytes() }
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                }.isSuccess
            }
            Toast.makeText(context, if (ok) tr("Example mod saved — edit it and import") else tr("Couldn't save"), Toast.LENGTH_SHORT).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch { onImported(withContext(Dispatchers.IO) { PluginRepository.importFrom(context, uri) }) }
    }
    val exampleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(PluginRepository.EXAMPLE.toByteArray()) } }.isSuccess
            }
            Toast.makeText(context, if (ok) tr("Example saved — edit it and import") else tr("Couldn't save"), Toast.LENGTH_SHORT).show()
        }
    }

    InfoCard(
        Icons.Rounded.Extension,
        "How to install: tap “Import from file” and pick a plugin (.json, .js or .zip), or copy its text " +
            "and tap “Import from clipboard”. The plugin will appear in the list below — you can enable, disable or delete it.\n\n" +
            "How to use: on the keyboard, tap the grid button at the top left, then the “Plugins” button — the plugins' tabs " +
            "will open, with their buttons and panels. Buttons added by a plugin appear right on the toolbar.\n\n" +
            "How to make your own: save the example with the button below, edit it and import it. The format is described in PLUGINS.md."
    )
    SettingsSection("Installation") {
        ActionItem(Icons.Rounded.FileOpen, "Import from file", ".js (a mod), .zip (a mod with pictures) or .json", onClick = {
            importLauncher.launch(arrayOf("application/json", "application/javascript", "text/javascript", "application/zip", "text/plain", "application/octet-stream", "*/*"))
        })
        ActionItem(Icons.Rounded.Link, "Import from link", "An HTTPS link to a plugin file", onClick = {
            linkError = false
            linkDialog = true
        })
        val linked = remember(plugins, linkRevision) {
            plugins.mapNotNull { p -> PluginRepository.linkSource(context, p.id)?.let { p to it } }
        }
        if (linked.isNotEmpty()) {
            ActionItem(Icons.Rounded.Refresh, if (checkingLinks) "Checking for updates…" else "Check plugins for updates", null,
                onClick = {
                    if (!checkingLinks) scope.launch {
                        checkingLinks = true
                        var failed = false
                        try {
                            val update = withContext(Dispatchers.IO) {
                                linked.firstNotNullOfOrNull { (installed, source) ->
                                    runCatching { PluginRepository.previewLink(source) }.onFailure { failed = true }
                                        .getOrNull()?.takeIf { (_, plugin) ->
                                            plugin.id == installed.id && PluginLink.newer(plugin.version, installed.version)
                                        }?.let { source to it }
                                }
                            }
                            if (update != null) {
                                previewUrl = update.first
                                linkPreview = update.second
                            } else {
                                Toast.makeText(context, tr(if (failed) "Couldn't check all the updates" else "No plugin updates"), Toast.LENGTH_SHORT).show()
                            }
                        } finally {
                            checkingLinks = false
                        }
                    }
                })
        }
        ActionItem(Icons.Rounded.Code, "Save example mod (.js)", "Your own panel, button, word reactions and storage", onClick = {
            modExampleLauncher.launch("my-mod.js")
        })
        ActionItem(Icons.Rounded.ContentPaste, "Import from clipboard", "Copy the plugin's JSON or the mod's code, then tap", onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            if (text.isBlank()) Toast.makeText(context, tr("The clipboard is empty"), Toast.LENGTH_SHORT).show()
            else onImported(PluginRepository.importText(context, text))
        })
        ActionItem(Icons.Rounded.Download, "Save example plugin", "A template with every feature of the format", onClick = {
            exampleLauncher.launch("my-plugin.json")
        })
    }
    if (errors.isNotEmpty()) {
        SettingsSection("Failed to load") {
            errors.forEach { e ->
                GroupItem {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Warning, null, tint = cs.error)
                        Text(e, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                    }
                }
            }
        }
    }
    val user = plugins.filter { !it.builtIn }
    val builtIn = plugins.filter { it.builtIn }
    if (user.isNotEmpty()) {
        SettingsSection("My plugins") {
            user.forEach { p ->
                PluginCard(p, expanded == p.id, onExpand = { expanded = if (expanded == p.id) null else p.id }, onDelete = { confirmDelete = p })
            }
        }
    }
    SettingsSection("Built-in") {
        builtIn.forEach { p ->
            PluginCard(p, expanded == p.id, onExpand = { expanded = if (expanded == p.id) null else p.id }, onDelete = null)
        }
    }

    if (linkDialog) AlertDialog(
        onDismissRequest = { if (!downloading) linkDialog = false },
        title = { Text(tr("Import from link")) },
        text = {
            OutlinedTextField(url, {
                url = it
                linkError = false
            }, label = { Text(tr("HTTPS link to a plugin file")) }, enabled = !downloading, singleLine = true,
                isError = linkError, supportingText = if (linkError) {
                    { Text(tr("Couldn't download the plugin from this link")) }
                } else null)
        },
        confirmButton = {
            Button(enabled = !downloading && url.isNotBlank(), onClick = {
                scope.launch {
                    downloading = true
                    val requested = url
                    try {
                        val result = withContext(Dispatchers.IO) { runCatching { PluginRepository.previewLink(requested) } }
                        result.onSuccess {
                            linkDialog = false
                            previewUrl = requested
                            linkPreview = it
                        }.onFailure { linkError = true }
                    } finally {
                        downloading = false
                    }
                }
            }) { Text(tr(if (downloading) "Downloading…" else "Download")) }
        },
        dismissButton = { TextButton(enabled = !downloading, onClick = { linkDialog = false }) { Text(tr("Cancel")) } }
    )
    linkPreview?.let { (json, plugin) ->
        AlertDialog(
            onDismissRequest = { linkPreview = null },
            title = { Text(tr("Install “{0}”?", plugin.name)) },
            text = { Text(listOf(plugin.id, plugin.version, plugin.author, plugin.permissions.joinToString(", "))
                .filter(String::isNotBlank).joinToString("\n")) },
            confirmButton = { Button(onClick = {
                linkPreview = null
                val source = previewUrl
                scope.launch {
                    val installed = withContext(Dispatchers.IO) {
                        PluginRepository.importText(context, json).onSuccess { PluginRepository.setLinkSource(context, it.id, source) }
                    }
                    if (installed.isSuccess) linkRevision++
                    onImported(installed)
                }
            }) { Text(tr("Instalar")) } },
            dismissButton = { TextButton(onClick = { linkPreview = null }) { Text(tr("Cancel")) } }
        )
    }

    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, null) },
            title = { Text(tr("Delete “{0}”?", tr(p.name))) },
            text = { Text(tr("The plugin file will be deleted. You can import it again.")) },
            confirmButton = {
                Button(onClick = {
                    PluginRepository.delete(context, p.id)
                    confirmDelete = null
                }) { Text(tr("Delete")) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(tr("Cancel")) } }
        )
    }
    pendingNetwork?.let { p ->
        AlertDialog(
            onDismissRequest = { pendingNetwork = null },
            icon = { Icon(Icons.Rounded.Security, null) },
            title = { Text(tr("Plugin permissions")) },
            text = {
                Text(
                    tr("“{0}” asks to:", tr(p.name)) + "\n\n" + buildList {
                        if ("read_text" in p.permissions) add("• " + tr("read typed text and the text in the field"))
                        if ("clipboard" in p.permissions) add("• " + tr("read the clipboard history"))
                        if ("launch" in p.permissions) add("• " + tr("open links, apps and the share sheet"))
                        if ("ai" in p.permissions) add("• " + tr("send AI requests with your key (uses its quota)"))
                        if ("sensors" in p.permissions) add("• " + tr("see the phone's tilt and motion while the keyboard is open"))
                        if ("microphone" in p.permissions) add("• " + tr("hear microphone loudness and frequencies while the keyboard is open (the mod never gets the audio itself)"))
                        if ("app_info" in p.permissions) add("• " + tr("know which app you are typing in"))
                        if ("media" in p.permissions) add("• " + tr("see the current track and control playback"))
                        if ("screen" in p.permissions) add("• " + tr("open a separate screen over the current app"))
                        if ("network" in p.permissions) add(
                            "• " + tr("access the internet") + p.actions.filter { it.type == PluginActionType.HTTP }
                                .joinToString("") { "\n   ${tr(it.title)}: ${Uri.parse(it.url).host}" }
                        )
                    }.joinToString("\n") + "\n\n" + tr("Install mods only from sources you trust. Keep the plugin enabled?")
                )
            },
            confirmButton = { Button(onClick = { pendingNetwork = null }) { Text(tr("Keep")) } },
            dismissButton = {
                TextButton(onClick = {
                    PluginRepository.setEnabled(context, p.id, false)
                    pendingNetwork = null
                }) { Text(tr("Disable")) }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PluginCard(p: KeyboardPlugin, expanded: Boolean, onExpand: () -> Unit, onDelete: (() -> Unit)?) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val settings by KeyboardPrefs.observe()
    val scope = rememberCoroutineScope()
    fun export(uri: Uri, javascript: Boolean) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { PluginRepository.exportTo(context, p, uri, javascript) }
            Toast.makeText(context, tr(if (result.isSuccess) "File saved" else "Couldn't save"), Toast.LENGTH_SHORT).show()
        }
    }
    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) export(uri, javascript = false)
    }
    val exportZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) export(uri, false)
    }
    val exportScript = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/javascript")) { uri ->
        if (uri != null) export(uri, javascript = true)
    }
    val enabled = PluginRepository.isEnabled(p.id) && p.id !in PluginRepository.disabled
    val spec = remember(p.id, settings.shapeAmount) {
        val presets = ExpressiveShapePreset.decorative
        val pr = presets[(p.id.hashCode() and 0x7fffffff) % presets.size]
        WavySpec.of(pr).decor(settings)
    }
    GroupItem(onClick = onExpand, filterTitle = p.name, filterSubtitle = p.description) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(
                    Modifier.size(48.dp).wavyBackground(spec, if (enabled) cs.primaryContainer else cs.surfaceContainerHighest),
                    contentAlignment = Alignment.Center
                ) { SpecIcon(p.icon, if (enabled) cs.onPrimaryContainer else cs.onSurfaceVariant, 24.dp) }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr(p.name), style = MaterialTheme.typography.titleMedium, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (p.usesNetwork) Icon(Icons.Rounded.Public, "Uses the network", tint = cs.tertiary, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        listOf("v${p.version}", p.author, p.summary).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { PluginRepository.setEnabled(context, p.id, it) },
                    thumbContent = if (enabled) {
                        { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                    } else null
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (p.description.isNotBlank()) Text(tr(p.description), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                    val perms = p.permissions.filter { it in PluginParser.PERMISSIONS }
                    if (perms.isNotEmpty()) {
                        Text(tr("Permissions"), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Text(
                            perms.joinToString("  ·  ") {
                                when (it) {
                                    "read_text" -> tr("reads text")
                                    "clipboard" -> tr("clipboard")
                                    "launch" -> tr("opens apps")
                                    "ai" -> tr("AI with your key")
                                    "sensors" -> tr("motion sensors")
                                    "microphone" -> tr("microphone level")
                                    "app_info" -> tr("sees the app")
                                    "media" -> tr("media sessions")
                                    "screen" -> tr("mod screen")
                                    "settings_layout" -> tr("settings page order")
                                    "toolbar_layout" -> tr("toolbar button order")
                                    else -> tr("internet")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall, color = cs.tertiary
                        )
                    }
                    if ("media" in p.permissions) MediaPermissionControls(p)
                    if (p.display != null && "screen" in p.permissions) {
                        var allowed by remember(p) { mutableStateOf(ModScreenGrant.has(context, p.id)) }
                        ToggleItem(Icons.Rounded.OpenInFull, "Allow the mod screen", null, allowed) {
                            ModScreenGrant.set(context, p.id, it)
                            allowed = it
                        }
                    }
                    if (p.settingsLayout != null) {
                        val selected = PluginRepository.settingsLayoutOwner == p.id
                        OutlinedButton(enabled = enabled, onClick = {
                            PluginRepository.setSettingsLayoutOwner(context, p.id.takeUnless { selected })
                        }) {
                            Text(tr(if (selected) "Restore the default order" else "Apply the section order"))
                        }
                    }
                    if (p.toolbarLayout != null) {
                        val selected = PluginRepository.toolbarLayoutOwner == p.id
                        OutlinedButton(enabled = enabled, onClick = {
                            PluginRepository.setToolbarLayoutOwner(context, p.id.takeUnless { selected })
                        }) {
                            Text(tr(if (selected) "Restore the default toolbar order" else "Apply the toolbar button order"))
                        }
                    }
                    if (p.config.isNotEmpty()) {
                        Text(tr("Mod settings"), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        ModConfigEditor(p)
                    }
                    if (p.actions.isNotEmpty()) {
                        Text(tr("Actions"), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Text(
                            p.actions.joinToString("  ·  ") { if (it.icon.startsWith("@") || it.icon.startsWith("data:")) tr(it.title) else "${it.icon} ${tr(it.title)}" },
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                        )
                    }
                    if (p.script != null) {
                        val log = ScriptHost.logs[p.id].orEmpty()
                        Text(tr("Script log"), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Text(
                            if (log.isEmpty()) tr(if (enabled) "Empty" else "The mod is disabled") else log.takeLast(12).joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHighest).padding(10.dp)
                        )
                    }
                    if (p.shortcuts.isNotEmpty()) {
                        Text(tr("Shortcuts (on space)"), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Text(
                            p.shortcuts.entries.take(12).joinToString("\n") { (k, v) -> "$k → ${v.replace("\n", "⏎").take(40)}" } +
                                if (p.shortcuts.size > 12) "\n… " + tr("{0} more", p.shortcuts.size - 12) else "",
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                        )
                    }
                    if (p.symbols.isNotEmpty()) {
                        Text(tr("Symbols"), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Text(p.symbols.joinToString("  ·  ") { "${it.icon} ${tr(it.title)} (${it.items.size})" }, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                    if (p.layouts.isNotEmpty()) {
                        Text(tr("Layouts"), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                        Text(
                            p.layouts.entries.joinToString("\n") { (id, rows) -> "$id: " + rows.joinToString(" / ") { r -> r.keys.joinToString("") { it.label.take(1) } } },
                            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 6, overflow = TextOverflow.Ellipsis
                        )
                    }
                    val skinOn = p.skin != null && settings.skinPlugin == p.id
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!p.builtIn) {
                            if (p.files.values.any { it.startsWith(PluginArchive.PREFIX) }) {
                                OutlinedButton(onClick = { exportZip.launch("${p.id}.zip") }) { Text(tr("Export ZIP")) }
                            } else {
                                OutlinedButton(onClick = { exportJson.launch("${p.id}.json") }) { Text(tr("Export JSON")) }
                            }
                            if (p.script != null && p.files.isEmpty()) {
                                OutlinedButton(onClick = { exportScript.launch("${p.id}.js") }) { Text(tr("Export script")) }
                            }
                        }
                        if (p.hasLook && !skinOn) {
                            FilledTonalButton(onClick = {
                                if (!enabled) PluginRepository.setEnabled(context, p.id, true)
                                PluginRepository.applyLook(context, p)
                                Toast.makeText(context, tr("Look “{0}” applied", tr(p.name)), Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(Icons.Rounded.FormatPaint, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr("Apply look"))
                            }
                        }
                        if (skinOn) {
                            OutlinedButton(onClick = { PluginRepository.removeSkin(context) }) {
                                Icon(Icons.Rounded.FormatColorReset, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tr("Remove look"))
                            }
                        }
                        if (onDelete != null) {
                            OutlinedButton(onClick = onDelete) {
                                Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(18.dp), tint = cs.error)
                                Spacer(Modifier.width(6.dp))
                                Text(tr("Delete"), color = cs.error)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaPermissionControls(plugin: KeyboardPlugin) {
    val context = LocalContext.current
    var granted by remember(plugin) { mutableStateOf(MediaBridge.isGranted(context, plugin.id)) }
    var systemAccess by remember { mutableStateOf(MediaBridge.hasAccess(context)) }
    val systemSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        systemAccess = MediaBridge.hasAccess(context)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(tr("Playback access"), style = MaterialTheme.typography.bodyMedium)
            Text(
                tr("Current track, cover art and playback controls"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = granted, onCheckedChange = {
            MediaBridge.setGranted(context, plugin.id, it)
            granted = it
        })
    }
    if (granted && !systemAccess) {
        OutlinedButton(onClick = {
            runCatching { systemSettings.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                .onFailure { Toast.makeText(context, tr("Couldn't open Android settings"), Toast.LENGTH_SHORT).show() }
        }) { Text(tr("Allow access in Android")) }
    }
}

// ----------------------------------------------------------------------- backup
