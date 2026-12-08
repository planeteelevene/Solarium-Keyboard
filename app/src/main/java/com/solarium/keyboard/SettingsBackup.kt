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
// SETTINGS: BACKUP
// ============================================================================

@Composable
internal fun BackupPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(KeyboardPrefs.exportJson(context).toByteArray()) } }.isSuccess
            }
            Toast.makeText(context, if (ok) tr("Settings saved") else tr("Couldn't save"), Toast.LENGTH_SHORT).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: error("The file didn't open")
                    KeyboardPrefs.importJson(context, raw.trimStart { it.code == 0xFEFF || it.isWhitespace() })
                }
            }
            r.onSuccess { Toast.makeText(context, tr("Settings restored: {0}", it), Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, tr("Error: {0}", it.message), Toast.LENGTH_LONG).show() }
        }
    }
    T9BackupSection()
    SettingsSection("Settings") {
        ActionItem(Icons.Rounded.Upload, "Export settings", "Save all parameters to a .json file", onClick = {
            exportLauncher.launch("expressive-keyboard-settings.json")
        })
        ActionItem(Icons.Rounded.Download, "Import settings", "Restore from a file", onClick = {
            // on some phones (MIUI, One UI) a list of MIME types together with */* hides or blocks files
            runCatching { importLauncher.launch(arrayOf("*/*")) }.onFailure {
                Toast.makeText(context, tr("No file picker app on this phone"), Toast.LENGTH_LONG).show()
            }
        })
        ActionItem(Icons.Rounded.RestartAlt, "Reset settings", "The dictionary, plugins and recent emoji are kept", onClick = { confirm = "settings" })
    }
    SettingsSection("Data") {
        ActionItem(Icons.Rounded.AutoFixHigh, "Clear learned words", "Suggestions will forget your words and word pairs", onClick = { confirm = "dict" })
        ActionItem(Icons.Rounded.History, "Clear recent emoji", null, onClick = {
            EmojiRecents.clear(context)
            Toast.makeText(context, tr("Done"), Toast.LENGTH_SHORT).show()
        })
        ActionItem(Icons.Rounded.DeleteForever, "Delete all personal data", "Learned words, clipboard history, recent emoji and API keys", onClick = { confirm = "all" })
    }
    confirm?.let { what ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(Icons.Rounded.RestartAlt, null) },
            title = { Text(tr(when (what) { "dict" -> "Clear the dictionary?"; "all" -> "Delete personal data?"; else -> "Reset settings?" })) },
            text = {
                Text(
                    tr(when (what) {
                        "dict" -> "All learned words will be deleted."
                        "all" -> "The keyboard will forget your words, clipboard history, recent emoji and the keys for AI services and GIFs. Settings and themes will stay."
                        else -> "Sizes, colours, theme, font, background and vibration will return to their defaults."
                    })
                )
            },
            confirmButton = {
                Button(onClick = {
                    when (what) {
                        "dict" -> {
                            WordPredictorEngine.clearUserData()
                            CjkUser.clear()
                        }
                        "all" -> {
                            PrivateData.wipe(context)
                            Toast.makeText(context, tr("Personal data deleted"), Toast.LENGTH_SHORT).show()
                        }
                        else -> KeyboardPrefs.resetAll(context)
                    }
                    confirm = null
                }) { Text(tr(when (what) { "dict" -> "Clear"; "all" -> "Delete"; else -> "Reset" })) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(tr("Cancel")) } }
        )
    }
}

/** The T9 dictionary survives a reinstall: an automatic copy into a user folder, plus export and restore. */
@Composable
internal fun T9BackupSection(title: String = "T9 dictionary", compact: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var folder by remember { mutableStateOf(LearnedBackup.folder(context)) }
    var last by remember { mutableStateOf(LearnedBackup.lastSavedMs(context)) }
    var found by remember { mutableStateOf<String?>(null) }
    fun restore(raw: String) = scope.launch {
        val r = withContext(Dispatchers.IO) { runCatching { LearnedBackup.restore(context, raw) } }
        r.onSuccess { Toast.makeText(context, tr("Restored: {0} words, {1} settings", it.words, it.settings), Toast.LENGTH_LONG).show() }
            .onFailure { Toast.makeText(context, tr("Error: {0}", it.message), Toast.LENGTH_LONG).show() }
    }
    fun saveNow() = scope.launch {
        val ok = withContext(Dispatchers.IO) { LearnedBackup.saveNow(context) }
        last = LearnedBackup.lastSavedMs(context)
        Toast.makeText(context, if (ok) tr("Backup saved") else tr("No access to the folder, pick it again"), Toast.LENGTH_SHORT).show()
    }
    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val old = withContext(Dispatchers.IO) { LearnedBackup.setFolder(context, uri) }
            folder = LearnedBackup.folder(context)
            if (old != null) found = old else saveNow()
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                WordPredictorEngine.flush()
                delay(300)
                runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(LearnedBackup.build(context).toByteArray()) } }.isSuccess
            }
            Toast.makeText(context, if (ok) tr("Backup saved") else tr("Couldn't save"), Toast.LENGTH_SHORT).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val raw = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            }
            if (raw != null) restore(raw) else Toast.makeText(context, tr("The file didn't open"), Toast.LENGTH_SHORT).show()
        }
    }
    SettingsSection(title) {
        val sub = if (folder == null) "Pick a folder (for example, “Documents”) — the dictionary and settings will be saved there and come back after a reinstall"
        else if (last > 0) tr("On · last backup {0}", java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(last)))
        else "On"
        ActionItem(Icons.Rounded.FolderOpen, "Auto-copy to a folder", sub, onClick = {
            runCatching { treeLauncher.launch(null) }.onFailure {
                Toast.makeText(context, tr("No file picker app on this phone"), Toast.LENGTH_LONG).show()
            }
        })
        if (folder != null && !compact) {
            ActionItem(Icons.Rounded.Save, "Save a copy now", null, onClick = { saveNow() })
            ActionItem(Icons.Rounded.FolderOff, "Turn off auto-copy", "The file in the folder will stay", onClick = {
                LearnedBackup.clearFolder(context)
                folder = null
                last = 0L
            })
        }
        if (!compact) ActionItem(Icons.Rounded.Upload, "Export the dictionary and settings", "Learned words, word pairs and “My dictionary” in a single .json", onClick = {
            exportLauncher.launch(LearnedBackup.FILE_NAME)
        })
        ActionItem(Icons.Rounded.Download, "Restore from a copy", "Words will be added to the ones already learned", onClick = {
            runCatching { importLauncher.launch(arrayOf("*/*")) }.onFailure {
                Toast.makeText(context, tr("No file picker app on this phone"), Toast.LENGTH_LONG).show()
            }
        })
    }
    found?.let { raw ->
        AlertDialog(
            onDismissRequest = { found = null; saveNow() },
            icon = { Icon(Icons.Rounded.Restore, null) },
            title = { Text(tr("There is already a backup in this folder")) },
            text = { Text(tr("Restore the dictionary and settings from it? Words learned on this phone will stay.")) },
            confirmButton = {
                Button(onClick = {
                    found = null
                    scope.launch {
                        restore(raw).join()
                        saveNow()
                    }
                }) { Text(tr("Restore")) }
            },
            dismissButton = { TextButton(onClick = { found = null; saveNow() }) { Text(tr("Replace with a new one")) } }
        )
    }
}

// ----------------------------------------------------------------------- about the app
