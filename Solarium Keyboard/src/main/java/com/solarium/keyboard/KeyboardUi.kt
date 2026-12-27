@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.ui.text.ExperimentalTextApi::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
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
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.zIndex
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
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
import kotlinx.coroutines.CoroutineStart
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
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ============================================================================
// 8. KEYBOARD UI (MATERIAL 3 EXPRESSIVE, TO THE MOCK-UP)
// ============================================================================

/** onBackground(colour, transparent navigation) — the background under the system navigation bar. */
@Composable
fun KeyboardRoot(
    state: KeyboardState,
    actions: KeyboardActions,
    voice: VoiceInput,
    onBackground: (Color, Boolean) -> Unit,
    onWindowBlur: (Int, Color, Float) -> Unit = { _, _, _ -> },
    /** Floating keyboard: its bounds in the window (only there does the window catch touches); null — ordinary, at the bottom. */
    onFloatBounds: (android.graphics.Rect?) -> Unit = {},
    onModBounds: (android.graphics.Rect?, android.graphics.Rect?) -> Unit = { _, _ -> },
    /** Window Y offset of the docked keyboard Surface top edge (below the transparent toast headroom). */
    onKeyboardTop: (Int) -> Unit = {}
) {
    val prefs by KeyboardPrefs.observe()
    val raw = remember(prefs, PowerState.saver) { prefs.forPower(PowerState.saver) }
    val systemDark = isSystemInDarkTheme()
    val dark = when (raw.themeMode) {
        "DARK", "AMOLED" -> true
        "LIGHT" -> false
        else -> systemDark
    }
    val activePlugins = PluginRepository.active
    val scriptSkin = ScriptHost.skinOverride
    // the theme with its settings and in the user's accent colour; recomputed only when something of this changes
    val skin = remember(activePlugins, scriptSkin, raw.skinPlugin, raw.skinOptions, raw.userAccent, raw.colorAccentText, raw.keyOpacity, raw.liquidGlass, dark) {
        PluginRepository.resolvedSkin(raw, dark)
    }
    val configuration = LocalConfiguration.current
    val modScreen = ScriptHost.modScreen
    val landscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val floating = raw.floating
    val settings = remember(raw, skin, landscape, configuration.screenHeightDp) {
        val s0 = skin?.applyColors(raw) ?: raw
        val s = if (landscape) s0.forLandscape(configuration.screenHeightDp) else s0
        // floating is more compact: lower keys, no one-handed mode or own width (the window sets the width)
        if (s.floating) s.copy(
            bottomOffsetDp = min(s.bottomOffsetDp, 4f),
            oneHanded = "OFF", keyboardWidth = 1f
        ) else s
    }
    ExpressiveTheme(settings) {
        val palette = rememberKeyPalette(settings)
        val baseFont = LocalKeyFont.current
        val font = remember(baseFont, skin) { skin?.fontFamily(baseFont) ?: baseFont }
        val video = settings.hasBackgroundVideo
        val image = if (settings.hasBackgroundImage && (!video || skin?.usesGlass == true)) {
            rememberBackgroundBitmap(settings.bgImageVersion, video)
        } else null
        val hasMedia = video || image != null
        val density = LocalDensity.current
        SideEffect { PatternTiles.density = density.density }
        val backdrop = remember { Backdrop() }
        var rootSize by remember { mutableStateOf(IntSize.Zero) }
        // real glass: the keyboard window blurs the app underneath it (Android 12+, if the system allows)
        val blurSupported = rememberWindowBlurSupported()
        // blur: as in the theme, or on/off for any theme
        val wantBlur = when (settings.windowBlur) {
            "ON" -> settings.windowBlurDp
            "OFF" -> null
            else -> skin?.windowBlur?.let { if (raw.windowBlurDp != 32f) raw.windowBlurDp else it }
        }
        // window blur does not suit the floating keyboard: the window is full screen, the whole app would blur
        val blurDp = wantBlur?.takeIf { it > 0f && blurSupported && !hasMedia && !floating && modScreen == null }
        // haze over the blur: the theme's own, otherwise — the keyboard's semi-transparent background
        val blurTint0 = skin?.blurTint ?: palette.background.copy(alpha = if (palette.background.luminance() < 0.5f) 0.62f else 0.55f)
        // a transparent background: the app is visible through the keyboard, only the keys remain
        val bgAlpha = 1f - settings.bgTransparency
        val blurTint = blurTint0.copy(alpha = blurTint0.alpha * bgAlpha)
        val navigation = WindowInsets.navigationBars.union(WindowInsets.tappableElement).union(WindowInsets.captionBar)
        val safeEdges = WindowInsets.displayCutout.union(navigation)
        val navigationBottom = with(density) { navigation.getBottom(this).toDp() }
        val bottom = with(density) {
            val baseGap = BOTTOM_OFFSET_BASE_GAP_DP.dp
            val cutout = if (floating) 0.dp else WindowInsets.displayCutout.getBottom(this).toDp()
            val reference = if (floating) baseGap else maxOf(
                WindowInsets.navigationBars.getBottom(this).toDp(),
                WindowInsets.captionBar.getBottom(this).toDp(),
                WindowInsets.tappableElement.getBottom(this).toDp() + baseGap,
                cutout + baseGap
            )
            // the base without the live shift: the bottom handle's live value is read only when measuring (see liveBottomOffset),
            // otherwise every drag point would rebuild the whole window
            (reference + settings.bottomOffsetDp.dp).coerceAtLeast(cutout)
        }
        val overlapsNavigation = !floating && bottom < navigationBottom
        val decorated = hasMedia || skin?.hasBackground == true || blurDp != null || bgAlpha < 0.99f || floating
        val transparentNavigation = decorated || overlapsNavigation
        LaunchedEffect(palette.background, transparentNavigation) {
            onBackground(palette.background, transparentNavigation)
        }
        // without the top bar there is nothing to round the top of the background with: the first row of keys
        // would sit flush against the cut-out and the corners would look chopped — the top of the sheet is made straight
        val corner = if (floating) min(skin?.corner ?: 24f, 24f) else if (settings.showHeader) skin?.corner ?: 28f else 0f
        LaunchedEffect(blurDp, blurTint, corner) {
            onWindowBlur(if (blurDp == null) 0 else with(density) { blurDp.dp.roundToPx() }, blurTint, corner)
        }
        // the backdrop for glass is computed in the background and only when the theme is glassy (with window blur it is not needed)
        LaunchedEffect(skin, image, palette.background, settings.bgDim, settings.photoFrame, rootSize, blurDp) {
            val needsBackdrop = skin != null && skin.usesGlass && (blurDp == null || (skin.usesLiquid && Build.VERSION.SDK_INT >= 33))
            backdrop.overWindowBlur = blurDp != null
            if (skin == null || !needsBackdrop || rootSize.width == 0 || rootSize.height == 0) {
                backdrop.bitmap = null
                return@LaunchedEffect
            }
            // the window lays out over several frames: the pause keeps the backdrop from being redrawn at every intermediate size
            delay(50L)
            val (bmp, s) = withContext(Dispatchers.Default) {
                renderBackdrop(rootSize.width, rootSize.height, density, skin, palette.background, image, settings.photoFrame, settings.bgDim)
            }
            backdrop.scale = s
            backdrop.bitmap = bmp
        }
        val headroomDp = if (landscape) 40.dp else ActionFeedback.TOAST_HEADROOM_DP.dp
        val toastClearanceDp = if (landscape) 8.dp else ActionFeedback.TOAST_CLEARANCE_DP.dp
        LaunchedEffect(floating, modScreen) {
            if (floating || modScreen != null) onKeyboardTop(0)
        }
        CompositionLocalProvider(LocalSkin provides skin, LocalBackdrop provides backdrop) {
          ModScreenFrame(modScreen, palette, font, onModBounds, normal = {
          FloatingFrame(
              floating, settings, safeEdges, palette, corner, onFloatBounds,
              toastOverlay = {
                  ActionToastOverlay(state, palette, font, settings.colorActionToast, bottomClearance = toastClearanceDp)
              }
          ) { keyHeight ->
            Column(Modifier.fillMaxWidth()) {
              if (!floating) {
                  // Transparent non-blocking headroom above the keyboard top edge:
                  // touches pass straight through to the app via onComputeInsets (contentTopInsets = keyboardTopPx).
                  Box(Modifier.fillMaxWidth().height(headroomDp)) {
                      ActionToastOverlay(state, palette, font, settings.colorActionToast, bottomClearance = toastClearanceDp)
                  }
              }
              Surface(
                modifier = Modifier.fillMaxWidth().onGloballyPositioned { coords ->
                    if (!floating) onKeyboardTop(coords.positionInWindow().y.roundToInt().coerceAtLeast(0))
                },
                shape = if (floating) RectangleShape else RoundedCornerShape(topStart = corner.dp, topEnd = corner.dp),
                // with window blur the window itself draws the background (haze over the blur)
                // blur was requested but the system does not give it — the background is “frosted”: almost opaque rather than transparent
                color = if (blurDp != null) Color.Transparent
                else palette.background.copy(alpha = palette.background.alpha * if (wantBlur != null && wantBlur > 0f && !hasMedia) max(bgAlpha, 0.92f) else bgAlpha)
              ) {
                Box(
                    Modifier.fillMaxWidth().onGloballyPositioned {
                        backdrop.coords = it
                        // in resize mode the size changes every frame: writing to rootSize rebuilt
                        // the whole composition on every frame of the gesture — updated by the final size after the drag
                        if (it.size != rootSize && !state.keyboardResizeMode) rootSize = it.size
                    }
                ) {
                    if (skin != null && skin.hasBackground && blurDp == null && bgAlpha > 0.01f) {
                        Canvas(Modifier.matchParentSize().graphicsLayer { alpha = bgAlpha }) { drawSkinBackground(skin, size) }
                    }
                    if (hasMedia && bgAlpha > 0.01f) {
                        if (video) KeyboardVideo(
                            settings, Modifier.matchParentSize(), bgAlpha,
                            // the background lives only on the symbols: on the letters it is frozen, a static frame
                            play = state.symbolsPage != 0 || state.numberPad || state.phoneField
                        )
                        else if (image != null) KeyboardPhoto(image, settings, Modifier.matchParentSize(), bgAlpha)
                        if (settings.bgDim > 0f) Box(Modifier.matchParentSize().background(palette.background.copy(alpha = settings.bgDim * bgAlpha)))
                    }
                    // the background goes to the very edges of the screen, the keys keep clear of the camera cut-out, side
                    // navigation bar and rounded screen corners; the insets are the same on both sides, otherwise in landscape
                    // one half pressed against the edge while the other had an empty cut-out
                    val side = with(density) {
                        val l = safeEdges.getLeft(this, LayoutDirection.Ltr)
                        val r = safeEdges.getRight(this, LayoutDirection.Ltr)
                        max(max(l, r).toDp(), if (settings.landscape) 20.dp else 0.dp)
                    }
                    Box(
                        Modifier.fillMaxWidth()
                            // the floating one does not sit at the screen edge: insets for the navigation bar and cut-out are not needed
                            .then(
                                if (floating) Modifier
                                else Modifier.padding(horizontal = side)
                            )
                            .padding(bottom = bottom)
                            .liveBottomOffset(state, settings.bottomOffsetDp)
                    ) {
                        val screenSettings = remember(settings, keyHeight) {
                            if (settings.keyHeightDp == keyHeight) settings else settings.copy(keyHeightDp = keyHeight)
                        }
                        KeyboardScreen(state, actions, voice, screenSettings, palette, font)
                    }
                    // the rim of the glass sheet: a light line along the top edge, fading into nothing along the rounding
                    skin?.edge?.let { edge ->
                        Canvas(Modifier.matchParentSize()) { drawTopEdge(edge, corner.dp.toPx()) }
                    }
                    // text enhancement: the pill with the indicator over the keyboard
                    AiGlowOverlay(state.aiBusy, state.aiDone, palette, font)
                }
              }
            }
          }
          }) { screen, rotated ->
              val screenSettings = if (rotated) settings.forLandscape(configuration.screenWidthDp) else settings
              KeyboardScreen(state, actions, voice, screenSettings, palette, font, screen)
          }
        }
    }
}

/**
 * The floating keyboard: the keyboard's window is full screen and transparent, the keyboard itself is a card that is
 * dragged by the handle at the top. Touches outside the card go to the app (the bounds are reported to the service).
 * The position is read only at layout: dragging does not recompose the keyboard.
 */
@Composable
internal fun FloatingFrame(
    enabled: Boolean,
    settings: KeyboardSettings,
    safeEdges: WindowInsets,
    palette: KeyPalette,
    cornerDp: Float,
    onBounds: (android.graphics.Rect?) -> Unit,
    toastOverlay: @Composable BoxScope.() -> Unit = {},
    content: @Composable (Float) -> Unit
) {
    if (!enabled) {
        LaunchedEffect(Unit) { onBounds(null) }
        content(settings.keyHeightDp)
        return
    }
    val context = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(safeEdges)) {
        val density = LocalDensity.current
        val conf = LocalConfiguration.current
        // in case of a firmware where the keyboard window does not bound the height: take the screen height
        val maxW = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else with(density) { conf.screenWidthDp.dp.toPx() }
        val maxH = if (constraints.hasBoundedHeight) constraints.maxHeight.toFloat() else with(density) { conf.screenHeightDp.dp.toPx() }
        // the width can be stretched by the corner tab on the handle: during the gesture it is live, on release it is saved
        val liveWidth = remember { mutableStateOf(settings.floatWidth) }
        val liveHeight = remember { mutableStateOf(settings.floatKeyHeightDp) }
        LaunchedEffect(settings.floatWidth, settings.floatKeyHeightDp) {
            liveWidth.value = settings.floatWidth
            liveHeight.value = settings.floatKeyHeightDp
        }
        val widthPx = maxW * liveWidth.value
        val kbH = remember { mutableIntStateOf(0) }
        val pos = remember(maxW, maxH) { mutableStateOf<Offset?>(null) }
        // while the corner tab is dragged: the right and bottom edges of the card stay put, it grows left-upwards, towards the finger
        val anchorRight = remember { mutableStateOf<Float?>(null) }
        val anchorBottom = remember { mutableStateOf<Float?>(null) }
        val fx = settings.floatX
        val fy = settings.floatY
        fun place(): Offset {
            val width = maxW * liveWidth.value
            val freeX = (maxW - width).coerceAtLeast(0f)
            val freeY = (maxH - kbH.intValue).coerceAtLeast(0f)
            val base = pos.value ?: Offset(freeX * fx, freeY * (1f - fy))
            val p = Offset(anchorRight.value?.let { it - width } ?: base.x, anchorBottom.value?.let { it - kbH.intValue } ?: base.y)
            return Offset(p.x.coerceIn(0f, freeX), p.y.coerceIn(0f, freeY))
        }
        fun save() {
            val p = place()
            val freeX = (maxW * (1f - liveWidth.value)).coerceAtLeast(1f)
            val freeY = (maxH - kbH.intValue).coerceAtLeast(1f)
            KeyboardPrefs.edit(context) {
                putFloat("float_x", (p.x / freeX).coerceIn(0f, 1f))
                putFloat("float_y", (1f - p.y / freeY).coerceIn(0f, 1f))
            }
        }
        val shape = RoundedCornerShape(cornerDp.dp)
        val handleBg = palette.background.copy(alpha = max(palette.background.alpha, 0.94f))
        val toastHeadroomPx = with(density) { ActionFeedback.TOAST_HEADROOM_DP.dp.toPx() }
        Box(
            Modifier
                .offset {
                    val p = place()
                    IntOffset(p.x.roundToInt(), (p.y - toastHeadroomPx).coerceAtLeast(0f).roundToInt())
                }
                .width(with(density) { widthPx.toDp() })
                .height(ActionFeedback.TOAST_HEADROOM_DP.dp)
        ) {
            toastOverlay()
        }
        Column(
            Modifier
                .offset { place().let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
                .width(with(density) { widthPx.toDp() })
                .onSizeChanged { kbH.intValue = it.height }
                .onGloballyPositioned { c ->
                    val b = c.boundsInWindow()
                    onBounds(android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.roundToInt(), b.bottom.roundToInt()))
                }
                .shadow(10.dp, shape)
                .clip(shape)
        ) {
            Box(
                Modifier.fillMaxWidth().height(26.dp).background(handleBg)
                    .pointerInput(maxW, maxH, widthPx) {
                        detectDragGestures(onDragEnd = { save() }, onDragCancel = { save() }) { change, drag ->
                            change.consume()
                            pos.value = place() + drag
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(width = 44.dp, height = 5.dp).clip(CircleShape).background(palette.onFunc.copy(alpha = 0.45f)))
                // the corner tab (the card's top-left corner): leftwards — wider, upwards — taller keys; the size changes at once.
                Box(
                    Modifier.align(Alignment.CenterStart).padding(start = 2.dp).size(width = 36.dp, height = 26.dp)
                        .pointerInput(maxW) {
                            var startW = 0f
                            var startH = 0f
                            var dxSum = 0f
                            var dySum = 0f
                            fun finish() {
                                val p = place()
                                anchorRight.value = null
                                anchorBottom.value = null
                                pos.value = p
                                KeyboardPrefs.edit(context) {
                                    putFloat("float_width", liveWidth.value)
                                    putFloat("float_key_height_dp", liveHeight.value)
                                }
                                save()
                            }
                            detectDragGestures(
                                onDragStart = {
                                    val p = place()
                                    startW = liveWidth.value
                                    startH = liveHeight.value
                                    dxSum = 0f
                                    dySum = 0f
                                    anchorRight.value = p.x + maxW * startW
                                    anchorBottom.value = p.y + kbH.intValue
                                },
                                onDragEnd = { finish() },
                                onDragCancel = { finish() }
                            ) { change, drag ->
                                change.consume()
                                dxSum += drag.x
                                dySum += drag.y
                                liveWidth.value = (startW - dxSum / maxW).coerceIn(0.5f, 1f)
                                // ~4 rows of keys: the finger up by N dp — the keyboard taller by roughly the same
                                val h = ((startH - dySum / density.density / 4f) * 2f).roundToInt() / 2f
                                liveHeight.value = h.coerceIn(28f, 68f)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(palette.func), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.OpenInFull, tr("Resize"), tint = palette.onFunc, modifier = Modifier.size(14.dp))
                    }
                }
                // dock the keyboard at the bottom, in its usual place
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(22.dp).clip(CircleShape).background(palette.func)
                        .clickable { KeyboardPrefs.edit(context) { putBoolean("floating_keyboard", false) } },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.VerticalAlignBottom, tr("Dock to bottom"), tint = palette.onFunc, modifier = Modifier.size(15.dp))
                }
            }
            content(liveHeight.value)
        }
    }
}

@Composable
internal fun KeyboardScreen(
    state: KeyboardState,
    actions: KeyboardActions,
    voice: VoiceInput,
    settings: KeyboardSettings,
    palette: KeyPalette,
    font: FontFamily,
    modScreen: ModScreen? = null
) {
    val popup = remember { PopupController() }
    val glide = remember { GlideController() }
    val layer = remember { CoordsHolder() }
    DisposableEffect(settings.dynamicShadows) {
        ScriptHost.setDynamicShadows(settings.dynamicShadows)
        onDispose { if (settings.dynamicShadows) ScriptHost.setDynamicShadows(false) }
    }
    val spec = remember(settings.shapePreset, settings.waveCount, settings.waveAmplitudePercent, settings.shapeAmount) { settings.accentSpec().accent(settings) }
    val panel = state.panel
    val lang = remember(state.language, settings.langLayouts, Languages.extra) {
        Languages.applyUserLayouts(settings.langLayouts)
        Languages.withUser(state.language)
    }
    // The letter layout sets the height; symbol rows share that space.
    val letters = if (state.numberPad) 4 else lang.rows.size + 1
    val numbers = settings.showNumberRow && !state.numberPad
    val rowWeight = letters + if (numbers) settings.numberRowScale else 0f
    val rowGaps = letters - if (numbers) 0 else 1
    LaunchedEffect(settings.keyHeightDp) {
        val live = state.liveKeyHeightDp
        if (live != null && kotlin.math.abs(live - settings.keyHeightDp) < 0.5f) {
            state.liveKeyHeightDp = null
        }
    }
    LaunchedEffect(settings.bottomOffsetDp) {
        val live = state.liveBottomOffsetDp
        if (live != null && kotlin.math.abs(live - settings.bottomOffsetDp) < 0.5f) {
            state.liveBottomOffsetDp = null
        }
    }
    // the top handle's live height does not reach the composition: the base comes from the settings, the live delta at measuring (liveKeyHeight)
    val trailColor = LocalSkin.current?.trail ?: palette.accent.copy(alpha = 0.85f)
    val density = LocalDensity.current
    SideEffect {
        KeyboardGeometry.layer = layer
        KeyboardGeometry.density = density
        KeyboardGeometry.actions = actions
        KeyboardGeometry.palette = palette
    }
    DisposableEffect(layer) {
        onDispose { if (KeyboardGeometry.layer === layer) KeyboardGeometry.layer = null }
    }
    val gap = if (settings.landscape) 4.dp else 8.dp
    var keyAreaHeight by remember(modScreen) { mutableIntStateOf(0) }

    Box(
        (if (modScreen == null) Modifier.fillMaxWidth() else Modifier.fillMaxSize()).onGloballyPositioned { layer.coords = it }
            .then(if (ModFx.wantsPointer) Modifier.modPointerWatch() else Modifier)
    ) {
        // the mod layer under the keys — first, so that the keys land on top
        ScriptBackgroundLayer()
        modScreen?.panel?.let {
            ScriptPanelView(it, palette, font, Modifier.fillMaxSize().padding(
                top = 52.dp, bottom = with(density) { keyAreaHeight.toDp() }
            ))
        }
        GlassMergeLayer(
            settings.glassMerge && LocalSkin.current?.usesGlass == true,
            palette.background,
            settings.cornerRadiusDp
        )
        if (modScreen?.keys != false) {
            val resizing = state.keyboardResizeMode && panel == ActivePanel.KEYBOARD
            // the frame's corner = the rounding of the keyboard's own top corners (Surface), so that the contours coincide
            val resizeCorner = if (settings.showHeader) LocalSkin.current?.corner ?: 28f else 0f
            // the frame is drawn on the keyboard's outer contour (along the Surface boundary): no extra
            // padding in resize mode, otherwise the highlight would sit off the borders and jump on toggling
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .then(
                        if (resizing) Modifier.border(
                            2.dp, palette.accent,
                            RoundedCornerShape(topStart = resizeCorner.dp, topEnd = resizeCorner.dp)
                        ) else Modifier
                    )
            ) {
            val lockedDp = if (state.lockedKeyboardHeightPx > 0) with(LocalDensity.current) { state.lockedKeyboardHeightPx.toDp() } else Dp.Unspecified
            Column(
                modifier = Modifier.fillMaxWidth()
                    .then(if (!state.emojiSearchActive && panel == ActivePanel.KEYBOARD) {
                        Modifier.onSizeChanged { size -> if (size.height > 0) state.lockedKeyboardHeightPx = size.height }
                    } else Modifier)
                    .then(if (state.emojiSearchActive && panel == ActivePanel.KEYBOARD && lockedDp != Dp.Unspecified) {
                        Modifier.height(lockedDp)
                    } else Modifier)
                    .then(if (modScreen?.panel != null) Modifier.onSizeChanged { keyAreaHeight = it.height } else Modifier)
                    .then(if (ModFx.layerActive) Modifier.modKeyboardLayer() else Modifier)
                    .padding(horizontal = settings.sidePaddingDp.dp, vertical = gap),
                verticalArrangement = Arrangement.spacedBy(gap)
            ) {
            if (settings.editBar && !settings.landscape) {
                EditBar(state, actions, settings, palette)
            }
            val headerH = (if (settings.landscape) settings.headerHeightDp - 8f else settings.headerHeightDp).dp
            val topSlotMode = when {
                state.emojiSearchActive && panel == ActivePanel.KEYBOARD -> 1
                panel == ActivePanel.TRANSLATE -> 2
                settings.showHeader || panel != ActivePanel.KEYBOARD || state.toolbarOpen -> 3
                else -> 0
            }
            if (topSlotMode != 0) {
                Box(Modifier.fillMaxWidth().height(headerH), contentAlignment = Alignment.Center) {
                    if (settings.panelAnimations) {
                        AnimatedContent(
                            targetState = topSlotMode,
                            transitionSpec = {
                                val enterDur = (140 / settings.panelAnimSpeed).roundToInt().coerceAtLeast(40)
                                val exitDur = (90 / settings.panelAnimSpeed).roundToInt().coerceAtLeast(30)
                                val enter = fadeIn(tween(enterDur)) + slideInHorizontally(tween(enterDur)) { if (targetState == 2) it / 8 else -it / 8 }
                                val exit = fadeOut(tween(exitDur)) + slideOutHorizontally(tween(exitDur)) { if (targetState == 2) -it / 8 else it / 8 }
                                (enter togetherWith exit).using(SizeTransform(clip = false))
                            },
                            label = "topHeaderSwap"
                        ) { mode ->
                            when (mode) {
                                1 -> EmojiSearchBarInHeader(state, actions, palette, settings = settings)
                                2 -> TranslatorBar(state, actions, settings, palette, font)
                                else -> HeaderBar(state, actions, settings, palette, font, spec)
                            }
                        }
                    } else {
                        when (topSlotMode) {
                            1 -> EmojiSearchBarInHeader(state, actions, palette, settings = settings)
                            2 -> TranslatorBar(state, actions, settings, palette, font)
                            else -> HeaderBar(state, actions, settings, palette, font, spec)
                        }
                    }
                }
            }
            if (panel == ActivePanel.EMOJI_SEARCH) EmojiSearchBar(state, actions, settings, palette, font)
            if (panel == ActivePanel.GIF_SEARCH) GifSearchBar(state, actions, palette, font)
            if (panel == ActivePanel.AI_WRITE || panel == ActivePanel.AI_PROMPT) AiWriteBar(state, actions, palette, font)
            if (panel == ActivePanel.SCRIPT_INPUT) ScriptInputBar(actions, palette, font)
            // a one-time verification code from a notification: one button — insert
            if (panel == ActivePanel.KEYBOARD && settings.autoCodeDetect) {
                OtpCapture.active?.let { code -> OtpCodeStrip(code, actions, palette, font) }
            }
            Box(Modifier.fillMaxWidth().liveKeyHeight(state, settings.keyHeightDp, rowWeight, settings.rowSpacingDp, rowGaps)) {
                val targetBody = when (panel) {
                    ActivePanel.EMOJI, ActivePanel.GIF, ActivePanel.CLIPBOARD, ActivePanel.VOICE, ActivePanel.PLUGINS ->
                        KeyboardBody(panel)
                    ActivePanel.TRANSLATE -> KeyboardBody(ActivePanel.KEYBOARD, state.symbolsPage, lang)
                    else -> KeyboardBody(panel, state.symbolsPage, lang)
                }
                if (settings.panelAnimations && settings.animPanel != "NONE") {
                    val motion = remember(settings.animPanel, settings.panelAnimSpeed) {
                        KeyboardBodyMotion(settings.animPanel, settings.panelAnimSpeed)
                    }
                    AnimatedContent(
                        targetState = targetBody,
                        transitionSpec = {
                            val instant = state.instantUi
                            val enter = if (instant || (motion.staggersKeys && targetState.language != null)) {
                                EnterTransition.None
                            } else motion.enter()
                            val exit = if (instant || (motion.staggersKeys && initialState.language != null)) {
                                ExitTransition.None
                            } else motion.exit()
                            (enter togetherWith exit).using(null)
                        },
                        modifier = Modifier.fillMaxSize(),
                        label = "Keyboard body"
                    ) { target ->
                        val active = target == targetBody
                        val keyMotion = motion.takeIf { it.staggersKeys && !state.instantUi }
                        Box(Modifier.fillMaxSize().then(if (active) Modifier else Modifier.inactiveBody())) {
                            PanelBody(target, state, actions, voice, settings, palette, font, spec, popup, layer, glide,
                                active = active, keyMotion = keyMotion, animationScope = this@AnimatedContent)
                        }
                    }
                } else {
                    PanelBody(targetBody, state, actions, voice, settings, palette, font, spec, popup, layer, glide)
                }
            }
            }
            // the floating buttons and handles of resize mode over the keyboard
            if (resizing) KeyboardResizeOverlay(state, settings, palette)
            }
        }
        GlideTrailLayer(glide, trailColor, settings.glideTrail)
        ScriptOverlayLayer()
        if (!state.numberPad && !state.numericField) {
            PopupLayer(popup, palette, font, spec.decor(settings), settings.animPopup, settings.pressAnimSpeed, settings.popupStyle)
        }
        ScriptFrameTicker()
        ModFxTicker()
    }
}

/** The range of key heights — the same as in the appearance settings and when reading the pref. */
private const val RESIZE_KEY_HEIGHT_MIN = 32f
private const val RESIZE_KEY_HEIGHT_MAX = 96f
private const val RESIZE_KEY_HEIGHT_DEFAULT = 54f

/**
 * The live height of the keys' body while the top handle is dragged: the value is read only in the
 * measurement phase, so every frame of the gesture recomputes the layout rather than rebuilding the tree.
 * The height is imposed on the body itself (by the measurement constraints), not on a filler under it —
 * the keys scale at once, with no empty strip at the bottom, and on release nothing has to “settle”.
 * A valid size (≥ 0) is reported: Compose crashes on a negative size, and in a window relayout frame
 * the body can be measured as zero.
 */
private fun Modifier.liveKeyHeight(
    state: KeyboardState,
    keyHeightDp: Float,
    rowWeight: Float,
    rowSpacingDp: Float,
    rowGaps: Int,
): Modifier =
    layout { measurable, constraints ->
        val live = state.liveKeyHeightDp
        val h = (((live ?: keyHeightDp) * rowWeight + rowSpacingDp * rowGaps).dp.roundToPx()).coerceAtLeast(0)
        val placeable = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

/** The bottom handle's live shift: the same — only a layout recomputation, without recomposition. */
private fun Modifier.liveBottomOffset(state: KeyboardState, baseDp: Float): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val extra = ((state.liveBottomOffsetDp ?: baseDp) - baseDp).dp.roundToPx()
        layout(placeable.width, (placeable.height + extra).coerceAtLeast(0)) { placeable.place(0, 0) }
    }

/**
 * A Gboard-style resize mode: a rounded frame around the keyboard (drawn on the
 * column), a half-handle on the top edge — height, on the bottom — vertical position,
 * and three floating round buttons above the middle row: Reset, a four-way move handle
 * and Done. No grids or crosshairs.
 */
@Composable
private fun BoxScope.KeyboardResizeOverlay(
    state: KeyboardState,
    settings: KeyboardSettings,
    palette: KeyPalette
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    fun resetAll() {
        state.liveKeyHeightDp = RESIZE_KEY_HEIGHT_DEFAULT
        state.liveBottomOffsetDp = DEFAULT_BOTTOM_OFFSET_DP
        KeyboardPrefs.edit(context) {
            putFloat("key_height_dp", RESIZE_KEY_HEIGHT_DEFAULT)
            putFloat("bottom_offset_dp", DEFAULT_BOTTOM_OFFSET_DP)
        }
    }

    // the handle on the top edge: flush on the very top border, inside the frame
    Box(
        Modifier.align(Alignment.TopCenter).size(width = 44.dp, height = 16.dp)
            .background(palette.accent, RoundedCornerShape(8.dp))
            // a raw gesture without touch slop: the height follows the very first movement of the finger, the pref on release
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var h = state.liveKeyHeightDp ?: settings.keyHeightDp
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dy = change.positionChange().y
                            if (dy != 0f) {
                                h = (h - dy / density.density).coerceIn(RESIZE_KEY_HEIGHT_MIN, RESIZE_KEY_HEIGHT_MAX)
                                state.liveKeyHeightDp = h
                            }
                            change.consume()
                        }
                    } finally {
                        KeyboardPrefs.edit(context) { putFloat("key_height_dp", h) }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.UnfoldMore, null, tint = palette.onAccent, modifier = Modifier.size(13.dp))
    }
    // the handle on the bottom edge: flush on the very bottom border, inside the frame
    Box(
        Modifier.align(Alignment.BottomCenter).size(width = 44.dp, height = 16.dp)
            .background(palette.accent, RoundedCornerShape(8.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var o = state.liveBottomOffsetDp ?: settings.bottomOffsetDp
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dy = change.positionChange().y
                            if (dy != 0f) {
                                o = (o - dy / density.density).coerceIn(BOTTOM_OFFSET_RANGE.start, BOTTOM_OFFSET_RANGE.endInclusive)
                                state.liveBottomOffsetDp = o
                            }
                            change.consume()
                        }
                    } finally {
                        KeyboardPrefs.edit(context) { putFloat("bottom_offset_dp", o) }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.UnfoldMore, null, tint = palette.onAccent, modifier = Modifier.size(13.dp))
    }
    // three floating buttons above the middle row
    Row(
        Modifier.align(Alignment.Center),
        horizontalArrangement = Arrangement.spacedBy(22.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ResizeFab(palette.accent, palette.onAccent, Icons.Rounded.Refresh, "Reset") { resetAll() }
        // the four-way handle: dragging moves the keyboard vertically
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(palette.func)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var o = state.liveBottomOffsetDp ?: settings.bottomOffsetDp
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                val dy = change.positionChange().y
                                if (dy != 0f) {
                                    o = (o - dy / density.density).coerceIn(BOTTOM_OFFSET_RANGE.start, BOTTOM_OFFSET_RANGE.endInclusive)
                                    state.liveBottomOffsetDp = o
                                }
                                change.consume()
                            }
                        } finally {
                            KeyboardPrefs.edit(context) { putFloat("bottom_offset_dp", o) }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.OpenWith, "Move", tint = palette.onFunc, modifier = Modifier.size(22.dp))
        }
        ResizeFab(palette.accent, palette.onAccent, Icons.Rounded.Check, "Done") {
            state.keyboardResizeMode = false
        }
    }
}

/** The round floating button of resize mode (Reset / Done). */
@Composable
private fun RowScope.ResizeFab(background: Color, tint: Color, icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(background)
            .clickable(onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/** The strip with the verification code caught from a notification: one button inserts it into the field. */
@Composable
private fun OtpCodeStrip(code: String, actions: KeyboardActions, palette: KeyPalette, font: FontFamily) {
    Row(
        Modifier.fillMaxWidth().height(36.dp)
            .background(palette.accentSoft.copy(alpha = 0.92f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Password, null, tint = palette.onAccentSoft, modifier = Modifier.size(18.dp))
        Text(tr("Code from a notification"), color = palette.onAccentSoft, fontSize = 12.sp, fontFamily = font)
        Text(code, color = palette.onAccentSoft, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = font)
        Spacer(Modifier.weight(1f))
        Box(
            Modifier.clip(CircleShape).background(palette.accent)
                .clickable(onClickLabel = tr("Paste")) {
                    actions.commitText(code)
                    OtpCapture.consume()
                }
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                tr("Paste"), color = palette.onAccent,
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = font
            )
        }
        Icon(
            Icons.Rounded.Close, tr("Dismiss"), tint = palette.onAccentSoft,
            modifier = Modifier.size(20.dp).clip(CircleShape)
                .clickable(onClickLabel = tr("Dismiss")) { OtpCapture.dismiss() }
                .padding(3.dp)
        )
    }
}

private data class KeyboardBody(val panel: ActivePanel, val page: Int = 0, val language: KeyboardLanguage? = null)

internal class KeyboardBodyMotion(private val style: String, private val speed: Float) {
    val byRow = style == "CASCADE" || style == "SWEEP"
    val byKey = when (style) {
        "WAVE", "WAVE_SCALE", "CENTER", "SPLIT", "FOLD" -> true
        else -> false
    }
    val staggersKeys = byRow || byKey

    private fun ms(value: Int) = (value / speed).roundToInt()

    fun enter(delay: Int = 0): EnterTransition {
        val fade = fadeIn(tween(ms(145), ms(delay)))
        return when (style) {
            "FADE", "WAVE" -> fade
            "SPLIT" -> fade + slideInHorizontally(tween(ms(215), ms(delay))) { it / 8 }
            "FOLD" -> fade + slideInVertically(tween(ms(215), ms(delay))) { it / 10 }
            "SWEEP" -> fade + slideInHorizontally(tween(ms(195), ms(delay), easing = LinearOutSlowInEasing)) { it / 15 }
            "CASCADE" -> fade + slideInVertically(tween(ms(195), ms(delay), easing = LinearOutSlowInEasing)) { it / 7 }
            "SLIDE" -> fade + slideInVertically(tween(ms(175), ms(delay), easing = FastOutSlowInEasing)) { it / 5 }
            else -> fade + scaleIn(tween(ms(175), ms(delay), easing = FastOutSlowInEasing), initialScale = 0.94f)
        }
    }

    fun exit(delay: Int = 0): ExitTransition {
        val fade = fadeOut(tween(ms(75), ms(delay), easing = FastOutLinearInEasing))
        return when (style) {
            "SWEEP" -> fade + slideOutHorizontally(tween(ms(80), ms(delay))) { -it / 20 }
            "CASCADE", "SLIDE" -> fade + slideOutVertically(tween(ms(80), ms(delay))) { -it / 10 }
            "SCALE" -> fade + scaleOut(tween(ms(100), ms(delay)), targetScale = 0.97f)
            else -> fade
        }
    }

    fun AnimatedVisibilityScope.row(modifier: Modifier, index: Int): Modifier =
        modifier.animateEnterExit(enter(45 + index * 14), exit(index * 7))

    @Composable
    fun progress(scope: AnimatedVisibilityScope): KeyWaveProgress {
        val reveal = scope.transition.animateFloat(
            transitionSpec = { tween(ms(340), easing = LinearEasing) }, label = "Reveal keys"
        ) { if (it == EnterExitState.PreEnter) 0f else 1f }
        val conceal = scope.transition.animateFloat(
            transitionSpec = { tween(ms(150), easing = LinearEasing) }, label = "Conceal keys"
        ) { if (it == EnterExitState.PostExit) 1f else 0f }
        return remember(reveal, conceal, style) { KeyWaveProgress(reveal, conceal, style) }
    }
}

internal class KeyWaveProgress(
    private val reveal: State<Float>,
    private val conceal: State<Float>,
    private val style: String
) {
    fun modifier(row: Float, column: Float): Modifier {
        val x = column * 2f - 1f
        val y = row * 2f - 1f
        val distance = max(abs(x), abs(y))
        val start = when (style) {
            "CENTER" -> 0.17f + 0.41f * distance
            "SPLIT" -> 0.19f + 0.27f * (1f - abs(x)) + 0.08f * row
            "FOLD" -> 0.16f + 0.39f * (1f - row)
            else -> 0.23f + 0.26f * row + 0.17f * column
        }
        val leaveStart = if (style == "CENTER") (1f - distance) * 0.39f else
            0.24f * (1f - row) + 0.16f * (1f - column)
        return Modifier.graphicsLayer {
            val progress = FastOutSlowInEasing.transform(((reveal.value - start) / 0.34f).coerceIn(0f, 1f))
            val leaving = FastOutLinearInEasing.transform(((conceal.value - leaveStart) / 0.60f).coerceIn(0f, 1f))
            alpha = progress * (1f - leaving)
            compositingStrategy = CompositingStrategy.ModulateAlpha
            val remaining = 1f - progress
            when (style) {
                "CENTER" -> {
                    translationX = -x * 24.dp.toPx() * (remaining + leaving)
                    translationY = -y * 16.dp.toPx() * (remaining + leaving)
                    scaleX = 1f - 0.36f * remaining - 0.20f * leaving
                    scaleY = scaleX
                }
                "SPLIT" -> {
                    val side = if (column < 0.5f) -1f else 1f
                    translationX = side * (36.dp.toPx() * remaining + 22.dp.toPx() * leaving)
                    rotationZ = side * (9f * remaining + 5f * leaving)
                }
                "FOLD" -> {
                    transformOrigin = TransformOrigin(0.5f, 0.85f)
                    cameraDistance = 80.dp.toPx()
                    rotationX = 76f * remaining - 48f * leaving
                    translationY = 10.dp.toPx() * remaining
                }
                else -> {
                    translationY = 14.dp.toPx() * remaining - 7.dp.toPx() * leaving
                    if (style == "WAVE_SCALE") {
                        scaleX = 1f - 0.30f * remaining - 0.12f * leaving
                        scaleY = scaleX
                    }
                }
            }
        }
    }
}

private fun Modifier.inactiveBody(): Modifier =
    semantics { hideFromAccessibility() }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }

@Composable
private fun PanelBody(
    target: KeyboardBody,
    state: KeyboardState,
    actions: KeyboardActions,
    voice: VoiceInput,
    settings: KeyboardSettings,
    palette: KeyPalette,
    font: FontFamily,
    spec: WavySpec,
    popup: PopupController,
    layer: CoordsHolder,
    glide: GlideController,
    active: Boolean = true,
    keyMotion: KeyboardBodyMotion? = null,
    animationScope: AnimatedVisibilityScope? = null
) {
    when (target.panel) {
        ActivePanel.EMOJI -> EmojiPanel(state, actions, settings, palette, font, popup, layer, glide)
        ActivePanel.GIF -> GifPanel(state, actions, settings, palette, font)
        ActivePanel.CLIPBOARD -> ClipboardPanel(state, actions, settings, palette, font)
        ActivePanel.VOICE -> VoicePanel(state, actions, voice, settings, palette, font, spec)
        ActivePanel.PLUGINS -> PluginsPanel(state, actions, palette, font)
        else -> target.language?.let { lang ->
            KeyArea(target.page, state, lang, actions, settings, palette, font, popup, layer, glide,
                active, keyMotion, animationScope)
        } ?: Unit
    }
}

/** One-handed mode: the keyboard squeezes towards an edge, and on the free space there are “move” and “expand” buttons. */
@Composable
private fun KeyArea(
    page: Int,
    state: KeyboardState,
    lang: KeyboardLanguage,
    actions: KeyboardActions,
    settings: KeyboardSettings,
    palette: KeyPalette,
    font: FontFamily,
    popup: PopupController,
    layer: CoordsHolder,
    glide: GlideController,
    active: Boolean,
    keyMotion: KeyboardBodyMotion?,
    animationScope: AnimatedVisibilityScope?
) {
    val mode = settings.oneHanded
    if (mode != "LEFT" && mode != "RIGHT") {
        // own width (on a tablet full-width keys are too long) — the keys are centred
        if (settings.keyboardWidth < 0.99f) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth(settings.keyboardWidth)) {
                    KeyGrid(page, state, lang, actions, settings, palette, font, popup, layer, glide, active, keyMotion, animationScope)
                }
            }
        } else KeyGrid(page, state, lang, actions, settings, palette, font, popup, layer, glide, active, keyMotion, animationScope)
        return
    }
    val context = LocalContext.current
    val w = settings.oneHandedWidth
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (mode == "RIGHT") OneHandRail(Modifier.weight(1f - w), palette, mode, context)
        Box(Modifier.weight(w).fillMaxHeight()) {
            KeyGrid(page, state, lang, actions, settings, palette, font, popup, layer, glide, active, keyMotion, animationScope)
        }
        if (mode == "LEFT") OneHandRail(Modifier.weight(1f - w), palette, mode, context)
    }
}

@Composable
internal fun OneHandRail(modifier: Modifier, palette: KeyPalette, mode: String, context: Context) {
    Column(
        modifier.fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(palette.func)
                .clickable { KeyboardPrefs.edit(context) { putString("one_handed", if (mode == "LEFT") "RIGHT" else "LEFT") } },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Rounded.SwapHoriz, "Move to the other side", tint = palette.onFunc) }
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(palette.accentSoft)
                .clickable { KeyboardPrefs.edit(context) { putString("one_handed", "OFF") } },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Rounded.OpenInFull, "Expand", tint = palette.onAccentSoft) }
    }
}

@Composable
internal fun KeyGrid(
    page: Int,
    state: KeyboardState,
    lang: KeyboardLanguage,
    actions: KeyboardActions,
    settings: KeyboardSettings,
    palette: KeyPalette,
    font: FontFamily,
    popup: PopupController,
    layer: CoordsHolder,
    glide: GlideController,
    active: Boolean,
    keyMotion: KeyboardBodyMotion?,
    animationScope: AnimatedVisibilityScope?,
    /** Ready rows instead of the language layout: the compact keyboard inside the emoji search panel. */
    rowsOverride: List<KeyRow>? = null
) {
    val shift = state.shift
    val enter = state.enterAction
    val pluginLayouts = PluginRepository.layouts
    val scriptLayouts = ScriptHost.layoutOverrides
    val langLabels = remember(settings.languages, Languages.extra) { Languages.enabled(settings).map { it.label } }
    // the compact keyboard of the emoji search keeps its rows as given: no split, no number pad
    val split = rowsOverride == null && !state.numberPad && !settings.floating && settings.landscape && settings.landscapeSplit
    val letterRows = if (rowsOverride != null) rowsOverride else remember(
        lang, lang.rows, page, settings.showNumberRow, settings.showGlobeKey, settings.showEmojiKey, settings.punctuationKeys,
        settings.spaceLeftKey, settings.spaceRightKey, langLabels, pluginLayouts, scriptLayouts, settings.userLayouts
    ) {
        KeyboardLayouts.rows(
            lang, page, settings.showNumberRow, settings.showGlobeKey, settings.showEmojiKey, settings.punctuationKeys,
            langLabels, settings.spaceLeftKey, settings.spaceRightKey, settings.userLayoutMap
        )
    }
    val padRows = remember(state.phoneField) { KeyboardLayouts.numberPad(state.phoneField) }
    val baseRows = rowsOverride ?: if (state.numberPad) padRows else letterRows
    val rows = remember(baseRows, split) { if (split) KeyboardLayouts.split(baseRows) else baseRows }
    // press and hold as in Gboard: the symbol from the same place on the “?123” page
    val holdSymbols = remember(lang, page, settings.holdMode, baseRows, pluginLayouts, scriptLayouts, settings.userLayouts, state.numberPad) {
        if (state.numberPad || settings.holdMode != "SYMBOLS" || page != 0) emptyMap()
        else KeyboardLayouts.holdSymbols(baseRows, KeyboardLayouts.rows(lang, 1, true, user = settings.userLayoutMap))
    }
    val upper = shift != ShiftState.OFF && page == 0
    val glideEnabled = settings.glideTyping && state.glideAllowed && page == 0 && lang.composer == Composer.NONE
    val dense = remember(page, rows) { page == 0 && rows.any { r -> r.keys.count { it.type == KeyType.CHARACTER } >= 11 } }
    val hSpace = (if (dense) min(settings.keySpacingDp, 4f) else settings.keySpacingDp).dp
    val wave = if (keyMotion?.byKey == true && animationScope != null) keyMotion.progress(animationScope) else null

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(settings.rowSpacingDp.dp)) {
        rows.forEachIndexed { index, row ->
            val isNumberRow = row.heightWeight == KeyboardLayouts.NUMBER_ROW_WEIGHT
            val rowModifier = Modifier.fillMaxWidth().weight(if (isNumberRow) settings.numberRowScale else row.heightWeight)
            val animatedRow = if (keyMotion?.byRow == true && animationScope != null) with(keyMotion) {
                animationScope.row(rowModifier, index)
            } else rowModifier
            // Layout definitions list keys in physical left-to-right order, including Arabic.
            Row(animatedRow, horizontalArrangement = Arrangement.Absolute.spacedBy(hSpace)) {
                for ((column, key) in row.keys.withIndex()) {
                    if (key.type == KeyType.SPACER) {
                        Spacer(Modifier.weight(key.weight))
                        continue
                    }
                    val isChar = key.type == KeyType.CHARACTER
                    // Enter задаёт размер служебным кнопкам: Shift, ⌫, ?123 и =\< масштабируются так же
                    val wideKey = key.type == KeyType.ENTER || key.type == KeyType.BACKSPACE ||
                        key.type == KeyType.SHIFT || key.type == KeyType.MODE_SYMBOLS || key.type == KeyType.SYMBOLS_PAGE
                    KeyView(
                        key = key,
                        label = when {
                            key.type == KeyType.SPACE && settings.incognito -> "🕶 ${key.label}"
                            key.type == KeyType.GLOBE -> lang.label
                            isChar -> key.shownLabel(upper)
                            else -> key.label
                        },
                        upper = upper && isChar,
                        shift = when {
                            key.type != KeyType.SHIFT -> ShiftState.OFF
                            // in selection mode Shift lights up as locked — a visible sign of the mode
                            state.selectMode -> ShiftState.CAPS_LOCK
                            else -> shift
                        },
                        enterAction = if (key.type == KeyType.ENTER) enter else 0,
                        settings = settings,
                        palette = palette,
                        font = font,
                        popup = popup,
                        layer = layer,
                        glide = glide,
                        actions = actions,
                        glideEnabled = glideEnabled,
                        symbolsSwitchTapCount = state.symbolsSwitchTapCount,
                        interactive = active,
                        numberRow = isNumberRow,
                        modifier = Modifier.weight(
                            if (wideKey && !state.numberPad) key.weight * settings.enterWidth else key.weight
                        )
                            .fillMaxHeight()
                            .then(wave?.modifier(index.toFloat() / rows.lastIndex.coerceAtLeast(1),
                                column.toFloat() / row.keys.lastIndex.coerceAtLeast(1)) ?: Modifier),
                        holdSymbol = if (isChar) holdSymbols[key] else null,
                        translatorSpace = state.panel == ActivePanel.TRANSLATE,
                        // FUTO: manual Shift + space drag selects; auto-cap stays normal;
                        // under CAPS LOCK a tap still types a space but the drag selects
                        selectMode = state.selectMode ||
                            (state.shift == ShiftState.SINGLE && !state.autoShift),
                        capsSelects = state.shift == ShiftState.CAPS_LOCK && !state.selectMode,
                        editorEnter = state.panel == ActivePanel.KEYBOARD,
                        liveUpper = { state.shift != ShiftState.OFF && state.symbolsPage == 0 },
                        gapX = hSpace,
                        gapY = settings.rowSpacingDp.dp,
                        suppressPopup = state.numberPad || state.numericField
                    )
                }
            }
        }
    }
}
