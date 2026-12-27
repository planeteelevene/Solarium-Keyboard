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
// 3. ШРИФТЫ (ВСТРОЕННЫЙ ОКРУГЛЫЙ NUNITO + СВОЙ ФАЙЛ)
// ============================================================================

object FontRepository {
    private const val BUNDLED = "fonts/rounded.ttf"
    private var bundledChecked = false
    private var bundled: FontFamily? = null
    private var customVersion = -1L
    private var custom: FontFamily? = null
    private var customAppVersion = -1L
    private var customApp: FontFamily? = null
    private val savedFontsCache = ConcurrentHashMap<String, FontFamily>()

    fun resolve(context: Context, s: KeyboardSettings): FontFamily =
        resolveByStyle(context, s.fontStyle, s.customFontVersion, isApp = false)

    fun resolveApp(context: Context, s: KeyboardSettings): FontFamily =
        if (s.separateAppFont) resolveByStyle(context, s.appFontStyle, s.appCustomFontVersion, isApp = true)
        else resolve(context, s)

    private fun resolveByStyle(context: Context, style: String, version: Long, isApp: Boolean): FontFamily = when {
        style == "SYSTEM" -> FontFamily.SansSerif
        style == "SERIF" -> FontFamily.Serif
        style == "MONOSPACE" -> FontFamily.Monospace
        style == "PIXEL" -> pixel
        style == "QILKA" -> qilka(context) ?: bundled(context) ?: FontFamily.SansSerif
        style.startsWith("CUSTOM:") -> savedFont(context, style.removePrefix("CUSTOM:")) ?: bundled(context) ?: FontFamily.SansSerif
        style == "CUSTOM" -> (if (isApp) customApp(context, version) else custom(context, version)) ?: bundled(context) ?: FontFamily.SansSerif
        else -> bundled(context) ?: FontFamily.SansSerif
    }

    private fun savedFont(context: Context, fileName: String): FontFamily? {
        if (fileName.isBlank()) return null
        savedFontsCache[fileName]?.let { return it }
        val f = File(File(context.filesDir, KeyboardPrefs.CUSTOM_FONTS_DIR), fileName)
        if (!f.exists() || f.length() <= 0L) return null
        return runCatching { FontFamily(AndroidTypeface.createFromFile(f)) }.getOrNull()?.also {
            savedFontsCache[fileName] = it
        }
    }

    private fun bundled(context: Context): FontFamily? {
        if (!bundledChecked) {
            bundledChecked = true
            bundled = runCatching {
                val am = context.applicationContext.assets
                AndroidTypeface.createFromAsset(am, BUNDLED)
                FontFamily(
                    listOf(400, 500, 600, 700, 800, 900).map { w ->
                        Font(
                            BUNDLED,
                            am,
                            weight = FontWeight(w),
                            variationSettings = FontVariation.Settings(FontVariation.weight(w))
                        )
                    }
                )
            }.getOrNull()
        }
        return bundled
    }

    /** Пиксельный шрифт (Pixelify Sans, OFL): тема Minecraft и выбор «Пиксели» в настройках шрифта. */
    val pixel: FontFamily by lazy {
        FontFamily(
            listOf(400, 500, 600, 700).map { w ->
                Font(R.font.pixelify, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
            }
        )
    }

    private var qilkaChecked = false
    private var qilkaFont: FontFamily? = null

    private fun qilka(context: Context): FontFamily? {
        if (!qilkaChecked) {
            qilkaChecked = true
            qilkaFont = runCatching {
                val path = "fonts/qilka-bold.otf"
                val assets = context.applicationContext.assets
                AndroidTypeface.createFromAsset(assets, path)
                FontFamily(Font(path, assets, weight = FontWeight.Bold))
            }.getOrNull()
        }
        return qilkaFont
    }

    private val assetEmojiTypefaces = ConcurrentHashMap<String, AndroidTypeface>()
    private val assetEmojiMissing = ConcurrentHashMap.newKeySet<String>()
    private val assetEmojiFonts = ConcurrentHashMap<String, FontFamily>()

    fun assetEmojiTypeface(context: Context, assetPath: String): AndroidTypeface? {
        if (assetPath.isBlank() || assetPath in assetEmojiMissing) return null
        assetEmojiTypefaces[assetPath]?.let { return it }
        val loaded = runCatching {
            AndroidTypeface.createFromAsset(context.applicationContext.assets, assetPath)
        }.getOrNull()
        if (loaded != null) assetEmojiTypefaces[assetPath] = loaded
        else assetEmojiMissing.add(assetPath)
        return loaded
    }

    fun assetEmojiFont(context: Context, assetPath: String): FontFamily? {
        if (assetPath.isBlank() || assetPath in assetEmojiMissing) return null
        assetEmojiFonts[assetPath]?.let { return it }
        val tf = assetEmojiTypeface(context, assetPath) ?: return null
        return FontFamily(tf).also { assetEmojiFonts[assetPath] = it }
    }

    fun samsungEmoji(context: Context): FontFamily? =
        EmojiStyles.fontAssetPath(context, EmojiStyles.SAMSUNG)?.let { assetEmojiFont(context, it) }

    private var emojiVersion = -1L
    private var emojiTypeface: AndroidTypeface? = null
    private var emoji: FontFamily? = null

    /** Raw AndroidTypeface for custom user-imported colour emoji .ttf font; null — system emoji. */
    fun emojiTypeface(context: Context, version: Long): AndroidTypeface? {
        if (version == 0L) return null
        if (version != emojiVersion) {
            emojiVersion = version
            val f = File(context.filesDir, KeyboardPrefs.EMOJI_FONT_FILENAME)
            emojiTypeface = if (f.exists() && f.length() > 0L) runCatching { AndroidTypeface.createFromFile(f) }.getOrNull() else null
            emoji = emojiTypeface?.let { FontFamily(it) }
        }
        return emojiTypeface
    }

    /** Шрифт эмодзи из настроек (цветной .ttf); null — системные эмодзи. */
    fun emoji(context: Context, version: Long): FontFamily? {
        if (version == 0L) return null
        emojiTypeface(context, version)
        return emoji
    }

    /** Resolves the AndroidTypeface for any emoji style id (built-in font pack, custom font, or null for system). */
    fun emojiTypefaceForStyle(context: Context, style: String, customVersion: Long): AndroidTypeface? {
        val norm = EmojiStyles.normalizeStyle(style)
        return when (norm) {
            EmojiStyles.CUSTOM -> emojiTypeface(context, customVersion)
            EmojiStyles.SYSTEM -> null
            else -> EmojiStyles.fontAssetPath(context, norm)?.let { assetEmojiTypeface(context, it) }
        }
    }

    private fun custom(context: Context, version: Long): FontFamily? {
        if (version != customVersion) {
            customVersion = version
            val f = File(context.filesDir, KeyboardPrefs.CUSTOM_FONT_FILENAME)
            custom = if (f.exists() && f.length() > 0L) {
                runCatching { FontFamily(AndroidTypeface.createFromFile(f)) }.getOrNull()
            } else null
        }
        return custom
    }

    private fun customApp(context: Context, version: Long): FontFamily? {
        if (version != customAppVersion) {
            customAppVersion = version
            val f = File(context.filesDir, KeyboardPrefs.CUSTOM_APP_FONT_FILENAME)
            customApp = if (f.exists() && f.length() > 0L) {
                runCatching { FontFamily(AndroidTypeface.createFromFile(f)) }.getOrNull()
            } else null
        }
        return customApp
    }
}

val LocalKeyFont = staticCompositionLocalOf<FontFamily> { FontFamily.SansSerif }
