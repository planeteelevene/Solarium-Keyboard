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
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath

// ============================================================================
// 1. MATERIAL 3 EXPRESSIVE SHAPES
// The shapes are the official MaterialShapes from material3 (androidx.graphics.shapes.RoundedPolygon).
// If the user changes the number of waves or their depth, the shape is built the same way as
// in MaterialShapes: RoundedPolygon.star with rounded vertices.
// ============================================================================

/** SINE/LOBES — waves with adjustable count and depth; CIRCLE — a circle; FIXED — a ready-made MaterialShapes shape, as is. */
enum class ShapeProfile { SINE, LOBES, CIRCLE, FIXED }

enum class ExpressiveShapePreset(
    val id: String,
    val title: String,
    val profile: ShapeProfile,
    val defaultWaves: Int,
    val defaultAmplitude: Float
) {
    COOKIE_12("COOKIE_12", "Cookie", ShapeProfile.SINE, 12, 6f),
    SUNNY_8("WAVY_8", "Sunny", ShapeProfile.SINE, 8, 8f),
    FLOWER_6("FLOWER_6", "Flower", ShapeProfile.LOBES, 6, 10f),
    CLOVER_4("CLOVER_4", "Clover", ShapeProfile.LOBES, 4, 12f),
    CIRCLE("CIRCLE", "Circle", ShapeProfile.CIRCLE, 12, 0f),
    SQUARE("SQUARE", "Square", ShapeProfile.FIXED, 12, 6f),
    SLANTED("SLANTED", "Slanted", ShapeProfile.FIXED, 12, 6f),
    ARCH("ARCH", "Arch", ShapeProfile.FIXED, 12, 6f),
    SEMICIRCLE("SEMICIRCLE", "Semicircle", ShapeProfile.FIXED, 12, 6f),
    OVAL("OVAL", "Oval", ShapeProfile.FIXED, 12, 6f),
    PILL("PILL", "Pill", ShapeProfile.FIXED, 12, 6f),
    TRIANGLE("TRIANGLE", "Triangle", ShapeProfile.FIXED, 12, 6f),
    ARROW("ARROW", "Arrow", ShapeProfile.FIXED, 12, 6f),
    FAN("FAN", "Fan", ShapeProfile.FIXED, 12, 6f),
    DIAMOND("DIAMOND", "Diamond", ShapeProfile.FIXED, 12, 6f),
    CLAMSHELL("CLAMSHELL", "Clamshell", ShapeProfile.FIXED, 12, 6f),
    PENTAGON("PENTAGON", "Pentagon", ShapeProfile.FIXED, 12, 6f),
    GEM("GEM", "Gem", ShapeProfile.FIXED, 12, 6f),
    VERY_SUNNY("VERY_SUNNY", "Very sunny", ShapeProfile.FIXED, 12, 6f),
    COOKIE_4("COOKIE_4", "Cookie 4", ShapeProfile.FIXED, 12, 6f),
    COOKIE_6("COOKIE_6", "Cookie 6", ShapeProfile.FIXED, 12, 6f),
    COOKIE_7("COOKIE_7", "Cookie 7", ShapeProfile.FIXED, 12, 6f),
    COOKIE_9("COOKIE_9", "Cookie 9", ShapeProfile.FIXED, 12, 6f),
    CLOVER_8("CLOVER_8", "Clover 8", ShapeProfile.FIXED, 12, 6f),
    BURST("BURST", "Burst", ShapeProfile.FIXED, 12, 6f),
    SOFT_BURST("SOFT_BURST", "Soft burst", ShapeProfile.FIXED, 12, 6f),
    BOOM("BOOM", "Boom", ShapeProfile.FIXED, 12, 6f),
    SOFT_BOOM("SOFT_BOOM", "Soft boom", ShapeProfile.FIXED, 12, 6f),
    PUFFY("PUFFY", "Puffy", ShapeProfile.FIXED, 12, 6f),
    PUFFY_DIAMOND("PUFFY_DIAMOND", "Puffy diamond", ShapeProfile.FIXED, 12, 6f),
    GHOSTISH("GHOSTISH", "Ghostish", ShapeProfile.FIXED, 12, 6f),
    PIXEL_CIRCLE("PIXEL_CIRCLE", "Pixel circle", ShapeProfile.FIXED, 12, 6f),
    PIXEL_TRIANGLE("PIXEL_TRIANGLE", "Pixel triangle", ShapeProfile.FIXED, 12, 6f),
    BUN("BUN", "Bun", ShapeProfile.FIXED, 12, 6f),
    HEART("HEART", "Heart", ShapeProfile.FIXED, 12, 6f);

    /** The same shape from the MaterialShapes set. */
    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    val material: RoundedPolygon
        get() = when (this) {
            COOKIE_12 -> MaterialShapes.Cookie12Sided
            SUNNY_8 -> MaterialShapes.Sunny
            FLOWER_6 -> MaterialShapes.Flower
            CLOVER_4 -> MaterialShapes.Clover4Leaf
            CIRCLE -> MaterialShapes.Circle
            SQUARE -> MaterialShapes.Square
            SLANTED -> MaterialShapes.Slanted
            ARCH -> MaterialShapes.Arch
            SEMICIRCLE -> MaterialShapes.SemiCircle
            OVAL -> MaterialShapes.Oval
            PILL -> MaterialShapes.Pill
            TRIANGLE -> MaterialShapes.Triangle
            ARROW -> MaterialShapes.Arrow
            FAN -> MaterialShapes.Fan
            DIAMOND -> MaterialShapes.Diamond
            CLAMSHELL -> MaterialShapes.ClamShell
            PENTAGON -> MaterialShapes.Pentagon
            GEM -> MaterialShapes.Gem
            VERY_SUNNY -> MaterialShapes.VerySunny
            COOKIE_4 -> MaterialShapes.Cookie4Sided
            COOKIE_6 -> MaterialShapes.Cookie6Sided
            COOKIE_7 -> MaterialShapes.Cookie7Sided
            COOKIE_9 -> MaterialShapes.Cookie9Sided
            CLOVER_8 -> MaterialShapes.Clover8Leaf
            BURST -> MaterialShapes.Burst
            SOFT_BURST -> MaterialShapes.SoftBurst
            BOOM -> MaterialShapes.Boom
            SOFT_BOOM -> MaterialShapes.SoftBoom
            PUFFY -> MaterialShapes.Puffy
            PUFFY_DIAMOND -> MaterialShapes.PuffyDiamond
            GHOSTISH -> MaterialShapes.Ghostish
            PIXEL_CIRCLE -> MaterialShapes.PixelCircle
            PIXEL_TRIANGLE -> MaterialShapes.PixelTriangle
            BUN -> MaterialShapes.Bun
            HEART -> MaterialShapes.Heart
        }

    /** Whether the wave count and depth can be changed (ready-made shapes and the circle need no sliders). */
    val tunable: Boolean get() = profile == ShapeProfile.SINE || profile == ShapeProfile.LOBES

    companion object {
        fun fromId(id: String): ExpressiveShapePreset = entries.firstOrNull { it.id == id } ?: COOKIE_12

        /** Compact "round" shapes for decorations: plugin and tile badges (semicircle, arrow etc. look poor there). */
        val decorative: List<ExpressiveShapePreset> = listOf(
            COOKIE_12, SUNNY_8, FLOWER_6, CLOVER_4, COOKIE_6, COOKIE_7, COOKIE_9, CLOVER_8,
            SOFT_BURST, VERY_SUNNY, PUFFY, GEM, PENTAGON, SQUARE
        )
    }
}

@Immutable
data class WavySpec(val profile: ShapeProfile, val waves: Int, val amplitude: Float, val preset: ExpressiveShapePreset? = null) {
    companion object {
        val Circle = WavySpec(ShapeProfile.CIRCLE, 12, 0f, ExpressiveShapePreset.CIRCLE)
        fun of(preset: ExpressiveShapePreset) = WavySpec(preset.profile, preset.defaultWaves, preset.defaultAmplitude / 100f, preset)
    }
}

/**
 * How many expressive shapes appear in the UI (the "Shapes" setting on the first page and in "Colours and background"):
 * FULL — everywhere, as Expressive intended; ACCENTS — only on the main buttons (the keyboard’s menu and
 * microphone, the main card), the rest become circles and rounding; NONE — no wavy shapes.
 */
object ShapeAmount {
    const val FULL = "FULL"
    const val ACCENTS = "ACCENTS"
    const val NONE = "NONE"
}

/** The shape for the main accent: only disappears in "no shapes" mode. */
fun WavySpec.accent(settings: KeyboardSettings): WavySpec = if (settings.shapeAmount == ShapeAmount.NONE) WavySpec.Circle else this

/** The shape for decorations (tiles, colours, popup letters): only in "full shapes" mode. */
fun WavySpec.decor(settings: KeyboardSettings): WavySpec = if (settings.shapeAmount == ShapeAmount.FULL) this else WavySpec.Circle

/** A normalised (0..1) shape as an android Path — built once per shape. */
private val unitPaths = ConcurrentHashMap<WavySpec, android.graphics.Path>()

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun polygonFor(spec: WavySpec): RoundedPolygon {
    val preset = spec.preset
    if (spec.profile == ShapeProfile.CIRCLE) return MaterialShapes.Circle
    // fixed shapes: waves and depth don’t affect them
    if (spec.profile == ShapeProfile.FIXED) return (preset ?: ExpressiveShapePreset.CIRCLE).material
    if (preset != null && spec.waves == preset.defaultWaves && abs(spec.amplitude - preset.defaultAmplitude / 100f) < 0.001f) {
        return preset.material
    }
    val waves = spec.waves.coerceIn(3, 24)
    val amp = spec.amplitude.coerceIn(0f, 0.16f)
    return when (spec.profile) {
        // "cookie": rounded wave vertices, as in Cookie9Sided / Cookie12Sided
        ShapeProfile.SINE -> RoundedPolygon.star(
            numVerticesPerRadius = waves, radius = 1f, innerRadius = (1f - amp * 2.2f).coerceIn(0.5f, 1f),
            rounding = CornerRounding(0.5f), innerRounding = CornerRounding(0.5f)
        )
        // "flower" and "clover": round petals with sharp dips between them
        else -> RoundedPolygon.star(
            numVerticesPerRadius = waves, radius = 1f, innerRadius = (1f - amp * 3.5f).coerceIn(0.35f, 0.95f),
            rounding = CornerRounding(1f), innerRounding = CornerRounding(0.15f)
        )
    }.normalized()
}

private fun isPresetDefault(spec: WavySpec): Boolean {
    val preset = spec.preset ?: return false
    return spec.waves == preset.defaultWaves && abs(spec.amplitude - preset.defaultAmplitude / 100f) < 0.001f
}

/**
 * A custom "cookie"/"sun" (wave count or depth changed): a sine wave around a circle, as before 11.1.10.
 * RoundedPolygon.star with rounding 0.5 turned deep waves into a blob — little stars (5 waves, deep amplitude)
 * became impossible; and at depth 0 the inner radius equalled the outer one, and star() crashed the keyboard.
 */
private fun sinePath(spec: WavySpec, out: android.graphics.Path) {
    val waves = spec.waves.coerceIn(3, 24)
    val amp = spec.amplitude.coerceIn(0f, 0.16f)
    val steps = (waves * 20).coerceIn(120, 400)
    for (i in 0 until steps) {
        val t = i.toDouble() / steps * 2.0 * PI
        val k = 1f - amp + amp * cos(waves * t).toFloat()
        val a = t - PI / 2.0
        val x = 0.5f + 0.5f * k * cos(a).toFloat()
        val y = 0.5f + 0.5f * k * sin(a).toFloat()
        if (i == 0) out.moveTo(x, y) else out.lineTo(x, y)
    }
    out.close()
}

private fun unitPath(spec: WavySpec): android.graphics.Path = unitPaths.getOrPut(spec) {
    android.graphics.Path().also { p ->
        if (spec.profile == ShapeProfile.SINE && !isPresetDefault(spec)) sinePath(spec, p)
        else runCatching { polygonFor(spec).toPath(p) }.onFailure { p.reset(); p.addOval(0f, 0f, 1f, 1f, android.graphics.Path.Direction.CW) }
    }
}

private val shapeMatrix = ThreadLocal.withInitial { android.graphics.Matrix() }

fun buildWavyPath(spec: WavySpec, cx: Float, cy: Float, radius: Float, path: Path = Path()): Path {
    path.reset()
    val m = shapeMatrix.get()!!
    m.setScale(radius * 2f, radius * 2f)
    m.postTranslate(cx - radius, cy - radius)
    unitPath(spec).transform(m, path.asAndroidPath())
    return path
}

/** The shape as a compose Shape for clip/background — from the same figure. */
class WavyShape(private val spec: WavySpec) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Generic(buildWavyPath(spec, size.width / 2f, size.height / 2f, min(size.width, size.height) / 2f))
}

/** Wavy background without clip/shadow: the path is cached per size, rotation is read only when drawing. */
fun Modifier.wavyBackground(spec: WavySpec, color: Color, rotation: () -> Float = { 0f }): Modifier =
    this.drawWithCache {
        val path = buildWavyPath(spec, size.width / 2f, size.height / 2f, min(size.width, size.height) / 2f)
        onDrawBehind {
            rotate(rotation(), center) { drawPath(path, color) }
        }
    }
