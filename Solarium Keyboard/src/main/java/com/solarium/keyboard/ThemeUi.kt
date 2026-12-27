@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.ui.text.ExperimentalTextApi::class
)

package com.solarium.keyboard

import android.Manifest
import android.content.ClipData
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
import kotlinx.coroutines.CoroutineStart

// ============================================================================
// THEMES: a gallery with live preview, settings for the chosen theme and a custom-theme editor.
// The preview draws the real skin keys (drawSkinKey) — just like on the keyboard.
// ============================================================================

private data class MiniKey(val label: String, val type: KeyType, val w: Float)

private fun miniRows(settings: KeyboardSettings): List<List<MiniKey>> {
    val languages = Languages.enabled(settings)
    val language = languages.first()
    return KeyboardLayouts.rows(language, 0, settings.showNumberRow, settings.showGlobeKey,
        settings.showEmojiKey, settings.punctuationKeys, languages.map { it.label },
        settings.spaceLeftKey, settings.spaceRightKey, settings.userLayoutMap).map { row ->
        row.keys.map { key ->
            val label = when (key.type) {
                KeyType.ENTER -> "↵"
                KeyType.STICKERS -> "☺"
                KeyType.GLOBE -> language.label
                else -> key.label
            }
            MiniKey(label, key.type, key.weight)
        }
    }
}

/** Whether the keyboard is currently dark: from the theme mode in settings. */
@Composable
internal fun keyboardIsDark(settings: KeyboardSettings): Boolean {
    val system = isSystemInDarkTheme()
    return when (settings.themeMode) {
        "DARK", "AMOLED" -> true
        "LIGHT" -> false
        else -> system
    }
}

private fun compactRows(@Suppress("UNUSED_PARAMETER") english: Boolean): List<List<MiniKey>> = listOf(
    listOf("q", "w", "e", "r", "t").map { MiniKey(it, KeyType.CHARACTER, 1f) },
    listOf(MiniKey("⇧", KeyType.SHIFT, 1.35f), MiniKey("a", KeyType.CHARACTER, 1f), MiniKey("s", KeyType.CHARACTER, 1f), MiniKey("d", KeyType.CHARACTER, 1f), MiniKey("⌫", KeyType.BACKSPACE, 1.35f)),
    listOf(MiniKey("?123", KeyType.MODE_SYMBOLS, 1.35f), MiniKey(" ", KeyType.SPACE, 2.7f), MiniKey("↵", KeyType.ENTER, 1.55f))
)

/** Mini keyboard in the skin’s style. interactive — keys can be pressed; compact — larger keys; showLabels — labels. */
@Composable
internal fun SkinMiniPreview(
    skin: KeyboardSkin?,
    settings: KeyboardSettings,
    modifier: Modifier,
    interactive: Boolean = false,
    showHeader: Boolean = false,
    compact: Boolean = false,
    showLabels: Boolean = true,
    clipShape: Shape = RoundedCornerShape(20.dp),
    media: ImageBitmap? = rememberBackgroundBitmap(settings.bgImageVersion, settings.hasBackgroundVideo)
) {
    val shown = remember(skin, settings) { skin?.applyColors(settings) ?: settings }
    val palette = rememberKeyPalette(shown)
    val baseFont = LocalKeyFont.current
    val font = remember(skin, baseFont) { skin?.fontFamily(baseFont) ?: baseFont }
    val measurer = rememberTextMeasurer(cacheSize = 96)
    val density = LocalDensity.current
    SideEffect { PatternTiles.density = density.density }
    val rows = remember(compact, I18n.isEnglish, settings, PluginRepository.active, ScriptHost.layoutOverrides) {
        if (compact) compactRows(I18n.isEnglish) else miniRows(settings)
    }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    val backdrop = remember(skin) { Backdrop() }
    LaunchedEffect(previewSize, skin, media, palette.background, settings.photoFrame, settings.bgDim, density) {
        if (skin?.usesGlass == true && previewSize.width > 0 && previewSize.height > 0) {
            val (bitmap, scale) = withContext(Dispatchers.Default) {
                renderBackdrop(previewSize.width, previewSize.height, density, skin, palette.background,
                    media, settings.photoFrame, settings.bgDim)
            }
            backdrop.bitmap = bitmap
            backdrop.scale = scale
        }
    }
    val caches = remember(skin) { HashMap<Int, SkinKeyCache>() }
    val textCache = remember(font, skin, settings.fontWeight, settings.keyLabelScale, density) { HashMap<Long, TextLayoutResult>() }
    val rects = remember { ArrayList<Pair<Int, Rect>>() }
    var pressedIdx by remember { mutableIntStateOf(-1) }
    val press = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val pressAnim = remember(skin, settings.animPress, settings.customAnims) { Anims.forKey(settings, skin?.styleFor(KeyType.CHARACTER, "a")) }
    val accentSpec = remember(settings.shapePreset, settings.waveCount, settings.waveAmplitudePercent, settings.shapeAmount) {
        settings.accentSpec().accent(settings)
    }
    val headerPath = remember { Path() }
    val offscreenPaint = remember { Paint() }
    Canvas(
        modifier.clip(clipShape).onSizeChanged { previewSize = it }
            .then(
                if (!interactive) Modifier else Modifier.pointerInput(skin) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val hit = rects.firstOrNull { it.second.contains(down.position) } ?: return@awaitEachGesture
                        pressedIdx = hit.first
                        caches[hit.first]?.touch = down.position - hit.second.topLeft
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            press.snapTo(0.6f)
                            press.animateTo(1f, spring(dampingRatio = 1f, stiffness = 4000f))
                        }
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.changes.none { it.pressed }) break
                        }
                        scope.launch { press.animateTo(0f, spring(dampingRatio = pressAnim.damping, stiffness = pressAnim.stiffness)) }
                    }
                }
            )
    ) {
        drawRect(palette.background)
        skin?.let { if (it.hasBackground) drawSkinBackground(it, size) }
        if (media != null) {
            drawKeyboardPhoto(media, size, settings.photoFrame, 1f - settings.bgTransparency)
            if (settings.bgDim > 0f) drawRect(palette.background.copy(alpha = settings.bgDim))
        }
        val scale = if (compact) (size.width / 200.dp.toPx()).coerceIn(0.6f, 1.25f)
            else (size.width / 380.dp.toPx()).coerceIn(0.42f, 1.15f)
        val padX = (if (compact) 7.dp else 6.dp).toPx() * scale
        val padY = (if (compact) 7.dp else 7.dp).toPx() * scale
        val gap = (if (compact) 4.dp.toPx() * scale else (settings.keySpacingDp.dp.toPx() * scale).coerceIn(1.5.dp.toPx(), 5.dp.toPx()))
        val rowGap = (if (compact) 5.dp.toPx() * scale else (settings.rowSpacingDp.dp.toPx() * scale).coerceIn(2.dp.toPx(), 6.5.dp.toPx()))
        val headerH = if (showHeader && !compact) (28.dp.toPx() * scale).coerceIn(18.dp.toPx(), 30.dp.toPx()) else 0f
        val headerGap = if (headerH > 0f) (6.dp.toPx() * scale).coerceAtLeast(3.dp.toPx()) else 0f
        if (headerH > 0f) {
            val cy = padY + headerH / 2f
            val badgeR = headerH * 0.46f
            val badgeCx = padX + badgeR
            val pillBg = if (skin == null) palette.func.copy(alpha = 0.72f) else palette.panel.copy(alpha = 0.72f)
            val pillDot = (if (skin == null) palette.onFunc else palette.onLetter).copy(alpha = 0.28f)
            if (skin == null) {
                buildWavyPath(accentSpec, badgeCx, cy, badgeR, headerPath)
                drawPath(headerPath, palette.accent)
            } else {
                drawCircle(palette.accent, badgeR, Offset(badgeCx, cy))
            }
            val gridS = badgeR * 0.92f
            inset(badgeCx - gridS / 2f, cy - gridS / 2f, size.width - (badgeCx + gridS / 2f), size.height - (cy + gridS / 2f)) {
                drawGlyph(Glyph.GRID, palette.onAccent)
            }
            val hasMic = settings.showMicButton
            val rightLimit = if (hasMic) size.width - padX - badgeR * 2f - gap * 2f else size.width - padX
            val pillLeft = padX + badgeR * 2f + gap * 2f
            val pillW = (rightLimit - pillLeft).coerceAtLeast(0f)
            if (pillW > 24.dp.toPx()) {
                val pillH = headerH * 0.72f
                val pillY = cy - pillH / 2f
                drawRoundRect(
                    color = pillBg,
                    topLeft = Offset(pillLeft, pillY),
                    size = Size(pillW, pillH),
                    cornerRadius = CornerRadius(pillH / 2f, pillH / 2f)
                )
                // neat minimalist tool dots instead of fake words
                val dotR = (pillH * 0.14f).coerceAtLeast(1.5f)
                val dotSpan = min(pillW * 0.44f, 64.dp.toPx())
                val startX = pillLeft + (pillW - dotSpan) / 2f
                for (d in 0 until 4) {
                    val dx = startX + dotSpan * (d / 3f)
                    drawCircle(pillDot, dotR, Offset(dx, cy))
                }
            }
            if (hasMic) {
                val micCx = size.width - padX - badgeR
                if (skin == null) {
                    buildWavyPath(accentSpec, micCx, cy, badgeR, headerPath)
                    drawPath(headerPath, palette.accent)
                } else {
                    drawCircle(palette.accent, badgeR, Offset(micCx, cy))
                }
                val rMic = badgeR * 0.24f
                drawRoundRect(
                    palette.onAccent,
                    topLeft = Offset(micCx - rMic, cy - badgeR * 0.42f),
                    size = Size(rMic * 2f, badgeR * 0.54f),
                    cornerRadius = CornerRadius(rMic, rMic)
                )
                drawArc(
                    palette.onAccent,
                    startAngle = 15f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(micCx - badgeR * 0.42f, cy - badgeR * 0.28f),
                    size = Size(badgeR * 0.84f, badgeR * 0.68f),
                    style = Stroke(width = (1.4f * scale).coerceAtLeast(1f) * density.density, cap = StrokeCap.Round)
                )
            }
        }
        val keysTop = padY + headerH + headerGap
        val availH = (size.height - keysTop - padY).coerceAtLeast(1f)
        val rowH = (availH - rowGap * (rows.size - 1)) / rows.size
        val corner = settings.cornerRadiusDp.dp.toPx() * scale
        rects.clear()
        var idx = 0
        rows.forEachIndexed { ri, row ->
            val total = row.sumOf { it.w.toDouble() }.toFloat()
            val unit = (size.width - padX * 2 - gap * (row.size - 1)) / total
            var x = padX
            val y = keysTop + ri * (rowH + rowGap)
            for (k in row) {
                val w = unit * k.w
                if (k.type == KeyType.SPACER) {
                    x += w + gap
                    continue
                }
                val i = idx++
                val rect = Rect(x, y, x + w, y + rowH)
                rects += i to rect
                x += w + gap
                val p = if (i == pressedIdx) press.value.coerceIn(0f, 1f) else 0f
                val a = if (i == pressedIdx) press.value else 0f
                val stRaw = skin?.styleFor(k.type, k.label)
                val st = if (!settings.keyBackground && k.type == KeyType.CHARACTER && p < 0.01f) stRaw?.withoutPlate() else stRaw
                val colors = keyColors(k.type, ShiftState.OFF, palette)
                val cache = caches.getOrPut(i) { SkinKeyCache() }
                val center = rect.center
                withTransform({
                    val k2 = a * settings.pressAnimation
                    scale(1f + (pressAnim.scaleX - 1f) * k2, 1f + (pressAnim.scaleY - 1f) * k2, center)
                    translate(0f, pressAnim.lift * density.density * scale * k2)
                    rotate(pressAnim.rotate * k2, center)
                }) {
                    inset(rect.left, rect.top, size.width - rect.right, size.height - rect.bottom) {
                        val m = min(this.size.width, this.size.height)
                        val fr = shapeFractions(k.type)
                        var rest = fr.first * m
                        if (k.type == KeyType.CHARACTER) rest = min(rest, corner)
                        val showPlate = settings.keyBackground || k.type != KeyType.CHARACTER || p > 0.01f
                        if (st != null) {
                            drawSkinKey(st, colors, p, rest, fr.second * m, cache, backdrop) { rect.topLeft }
                        } else if (showPlate) {
                            val r = rest + (fr.second * m - rest) * p
                            drawRoundRect(lerp(colors.bg, colors.activeBg, p), cornerRadius = CornerRadius(r, r))
                            if (settings.showKeyBorders) {
                                drawRoundRect(
                                    palette.outline.copy(alpha = 0.65f),
                                    cornerRadius = CornerRadius(r, r),
                                    style = Stroke((0.8f * scale).coerceAtLeast(0.6f) * density.density)
                                )
                            }
                        }
                        if (showLabels) {
                            val fg = pressedLabelColor(st, colors, p > 0.5f)
                            val customLabel = st?.label?.takeIf { k.type != KeyType.CHARACTER }
                            val glyph: Glyph? = if (customLabel != null) null else when (k.type) {
                                KeyType.SHIFT -> Glyph.SHIFT
                                KeyType.BACKSPACE -> if (skin != null) Glyph.BACKSPACE_TAG else Glyph.BACKSPACE
                                KeyType.ENTER -> if (skin != null) Glyph.RETURN else Glyph.ARROW
                                KeyType.STICKERS -> Glyph.EMOJI
                                KeyType.GLOBE -> Glyph.GLOBE
                                else -> null
                            }
                            if (glyph != null) {
                                val gs = (min(this.size.width, this.size.height) * 0.52f).coerceAtLeast(4f)
                                val gx = (this.size.width - gs) / 2f
                                val gy = (this.size.height - gs) / 2f
                                if (glyph == Glyph.EMOJI) {
                                    drawIntoCanvas { c ->
                                        c.saveLayer(Rect(gx, gy, gx + gs, gy + gs), offscreenPaint)
                                        inset(gx, gy, this.size.width - gx - gs, this.size.height - gy - gs) {
                                            drawGlyph(glyph, fg)
                                        }
                                        c.restore()
                                    }
                                } else {
                                    inset(gx, gy, this.size.width - gx - gs, this.size.height - gy - gs) {
                                        drawGlyph(glyph, fg)
                                    }
                                }
                            } else {
                                val labelStr = customLabel ?: k.label
                                if (labelStr.isNotBlank()) {
                                    val maxByWidth = when (k.type) {
                                        KeyType.SPACE, KeyType.MODE_SYMBOLS -> this.size.width * 0.34f
                                        else -> this.size.width * 0.62f
                                    }
                                    val baseSize = when (k.type) {
                                        KeyType.SPACE, KeyType.MODE_SYMBOLS -> rowH * 0.30f
                                        else -> rowH * 0.45f * settings.keyLabelScale.coerceIn(0.8f, 2f) * (st?.fontScale ?: 1f)
                                    }
                                    val textSize = min(baseSize, maxByWidth).coerceAtLeast(4f)
                                    val drawColor = if (k.type == KeyType.SPACE) fg.copy(alpha = 0.70f) else fg
                                    val cacheKey = (labelStr.hashCode().toLong() shl 32) xor
                                        ((textSize.roundToInt().toLong() and 0xFF) shl 24) xor
                                        (drawColor.toArgb().toLong() and 0xFFFFFF)
                                    val layout = textCache.getOrPut(cacheKey) {
                                        val shadow = st?.textShadow?.takeIf { it.alpha > 0.01f }?.let { Shadow(it, Offset(1.2f * density.density * scale, 1.2f * density.density * scale), 0f) }
                                            ?: st?.textGlow?.let { Shadow(it, Offset.Zero, 10f * scale) }
                                        measurer.measure(
                                            AnnotatedString(labelStr),
                                            TextStyle(
                                                color = drawColor,
                                                fontSize = with(density) { textSize.toSp() },
                                                fontFamily = font,
                                                fontWeight = FontWeight(st?.fontWeight ?: settings.fontWeight),
                                                fontStyle = if (st?.italic == true) FontStyle.Italic else null,
                                                shadow = shadow
                                            ),
                                            maxLines = 1
                                        )
                                    }
                                    val tl = Offset((this.size.width - layout.size.width) / 2f, (this.size.height - layout.size.height) / 2f)
                                    if (st?.labelEffect == LabelEffect.DOTS) {
                                        drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, this.size), offscreenPaint) }
                                        drawText(layout, topLeft = tl)
                                        drawRect(PatternTiles.dotMask((1.6f * scale).coerceAtLeast(0.8f).dp.toPx()), blendMode = BlendMode.DstIn)
                                        drawIntoCanvas { it.restore() }
                                    } else drawText(layout, topLeft = tl)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Theme card in the 2-column M3 Expressive gallery: a clean preview with a selection ring and a caption below. */
@Composable
private fun ThemeCard(
    title: String,
    subtitle: String?,
    selected: Boolean,
    skin: KeyboardSkin?,
    settings: KeyboardSettings,
    media: ImageBitmap?,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val outerCorner by animateDpAsState(
        targetValue = when {
            pressed -> 18.dp
            selected -> 24.dp
            else -> 20.dp
        },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
        label = "themeCorner"
    )
    val ringPad by animateDpAsState(
        targetValue = if (selected) 3.dp else 0.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f),
        label = "themeRingPad"
    )
    val safeRingPad = ringPad.coerceAtLeast(0.dp)
    val borderColor by animateColorAsState(
        targetValue = if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.28f),
        label = "themeBorder"
    )
    Column(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(outerCorner))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(outerCorner))
                .border(if (selected) 2.5.dp else 1.dp, borderColor, RoundedCornerShape(outerCorner))
                .padding(safeRingPad)
        ) {
            SkinMiniPreview(
                skin = skin,
                settings = settings,
                modifier = Modifier.fillMaxWidth().height(106.dp),
                compact = true,
                showLabels = false,
                clipShape = RoundedCornerShape((outerCorner - safeRingPad).coerceAtLeast(14.dp)),
                media = media
            )
            androidx.compose.animation.AnimatedVisibility(
                visible = selected,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                enter = scaleIn(spring(dampingRatio = 0.55f, stiffness = 500f)) + fadeIn(),
                exit = scaleOut() + fadeOut()
            ) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(cs.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Check, tr("Selected"), tint = cs.onPrimary, modifier = Modifier.size(14.dp))
                }
            }
        }
        Text(
            tr(title),
            modifier = Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = if (selected) cs.primary else cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** The theme’s skin for preview — with its settings and accent, as on the keyboard. */
private fun previewSkin(p: KeyboardPlugin?, settings: KeyboardSettings, dark: Boolean): KeyboardSkin? =
    if (p == null) null else runCatching { ThemeOptions.build(p, p.skin ?: return null, ThemeOptions.values(settings, p.id), settings, dark) }.getOrNull()

@Composable
internal fun ThemesPage(settings: KeyboardSettings, onNavigate: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val dark = keyboardIsDark(settings)
    val plugins = PluginRepository.plugins
    val media = rememberBackgroundBitmap(settings.bgImageVersion, settings.hasBackgroundVideo)
    var confirmDelete by remember { mutableStateOf<KeyboardPlugin?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val r = withContext(Dispatchers.IO) { PluginRepository.importFrom(context, uri) }
            r.onSuccess { p ->
                if (p.skin != null) ThemeEditor.apply(context, p.id)
                Toast.makeText(context, tr("Theme “{0}” installed", tr(p.name)), Toast.LENGTH_SHORT).show()
            }.onFailure { Toast.makeText(context, tr("Error: {0}", it.message), Toast.LENGTH_LONG).show() }
        }
    }

    // gallery: built-in styles + plugin and custom themes (directly, without double-nested cards)
    val designSkins = DesignStyle.entries.map { it.skin }.toSet()
    val extra = plugins.filter { it.skin != null && it.id !in designSkins }
    SettingsSection(null) { ThemeModeItem(settings) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 560.dp) 3 else 2
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // the page filter hides theme cards by name, like any other item
            val filterQuery = LocalSettingsFilter.current
            val items = (DesignStyle.entries.map { Triple(it.title, it.subtitle, it.skin) } +
                extra.map { Triple(it.name, it.description, it.id) })
                .filter { (title, subtitle, _) -> filterMatches(filterQuery, title, subtitle) }
            items.chunked(columns).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { (title, subtitle, skinId) ->
                        val design = DesignStyle.entries.firstOrNull { it.skin == skinId }
                        val previewSettings = remember(settings, design, skinId) {
                            settings.copy(skinPlugin = skinId, designStyle = design?.id ?: DesignStyle.EXPRESSIVE.id,
                                shapePreset = design?.shape?.id ?: settings.shapePreset,
                                cornerRadiusDp = design?.corner ?: settings.cornerRadiusDp)
                        }
                        val plugin = plugins.firstOrNull { it.id == skinId }
                        val skin = remember(plugin, previewSettings, dark) { previewSkin(plugin, previewSettings, dark) }
                        Box(Modifier.weight(1f)) {
                            ThemeCard(title, subtitle, settings.skinPlugin == skinId, skin, previewSettings, media) {
                                if (design != null) design.apply(context) else ThemeEditor.apply(context, skinId)
                            }
                        }
                    }
                    if (pair.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    SettingsSection(null) {
        ActionItem(Icons.Rounded.ColorLens, "Accent colour and key colours", "Enter, Shift and highlighting in any theme — in your colour", onClick = {
            onNavigate(SettingsPage.COLORS)
        })
    }

    SettingsSection("Appearance") {
        ToggleItem(
            Icons.Rounded.ViewAgenda,
            "Classic settings layout",
            "No bottom bar — all sections in a single list",
            settings.classicSettingsUi
        ) { KeyboardPrefs.edit(context) { putBoolean("classic_settings_ui", it) } }
    }

    if (Build.VERSION.SDK_INT >= 33) SettingsSection("Liquid glass") {
        ToggleItem(
            Icons.Rounded.BlurOn, "Liquid glass on any theme",
            "Keys become glass lenses: they bend and smear the background, with volumetric highlights. Blurring the app behind the keyboard switches on automatically",
            settings.liquidGlass
        ) { KeyboardPrefs.edit(context) { putBoolean("liquid_glass", it) } }
        ToggleItem(
            Icons.Rounded.BlurOn, "Merging keys",
            "A pressed glass key merges with its neighbours, like droplets",
            settings.glassMerge
        ) { KeyboardPrefs.edit(context) { putBoolean("glass_merge", it) } }
    }

    // settings for the chosen theme
    val current = PluginRepository.skinPlugin(settings)
    val currentPalette = rememberKeyPalette(settings)
    if (current?.skin != null) ThemeOptionsSections(current, settings, dark)

    SettingsSection("Your themes") {
        ActionItem(Icons.Rounded.Brush, "Create a theme from the current one", "Change everything: background, every key group, shape, shadows, font, popups", onClick = {
            ThemeEditor.start(ThemeEditor.draftFrom(current, settings, currentPalette, dark), ThemeEditor.copyOptions(current, settings))
            onNavigate(SettingsPage.THEME_EDITOR)
        })
        ActionItem(Icons.Rounded.AddCircleOutline, "Create a theme from scratch", "A simple light and dark base", onClick = {
            ThemeEditor.start(ThemeEditor.blank())
            onNavigate(SettingsPage.THEME_EDITOR)
        })
        ActionItem(Icons.Rounded.FileOpen, "Import a theme", "A .json file someone shared with you", onClick = {
            importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
        })
        plugins.filter { it.skin != null && !it.builtIn }.forEach { p ->
            ActionItem(Icons.Rounded.Palette, tr(p.name), if (settings.skinPlugin == p.id) tr("Applied") else tr("Tap to apply"), onClick = {
                ThemeEditor.apply(context, p.id)
            }, trailing = {
                Row {
                    IconButton(onClick = {
                        ThemeEditor.start(ThemeEditor.load(context, p) ?: return@IconButton)
                        onNavigate(SettingsPage.THEME_EDITOR)
                    }) { Icon(Icons.Rounded.Edit, tr("Edit")) }
                    IconButton(onClick = { ThemeEditor.share(context, p) }) { Icon(Icons.Rounded.Share, tr("Share")) }
                    IconButton(onClick = { confirmDelete = p }) { Icon(Icons.Rounded.DeleteOutline, tr("Delete"), tint = cs.error) }
                }
            })
        }
    }

    confirmDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            icon = { Icon(Icons.Rounded.DeleteOutline, null) },
            title = { Text(tr("Delete “{0}”?", tr(p.name))) },
            confirmButton = {
                Button(onClick = {
                    if (settings.skinPlugin == p.id) PluginRepository.removeSkin(context)
                    PluginRepository.delete(context, p.id)
                    confirmDelete = null
                }) { Text(tr("Delete")) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(tr("Cancel")) } }
        )
    }
}

/** "Theme settings": each theme has its own (from its file) plus ones shared by all. */
@Composable
private fun ThemeOptionsSections(plugin: KeyboardPlugin, settings: KeyboardSettings, dark: Boolean) {
    val context = LocalContext.current
    val values = ThemeOptions.values(settings, plugin.id)
    val declared = remember(plugin) { ThemeOptions.declared(plugin.skinJson) }
    val common = remember(plugin) { ThemeOptions.common(plugin.skin!!) }
    // while the slider is dragged the preview updates at once; the value is saved on release
    var dragging by remember { mutableStateOf<Pair<String, Float>?>(null) }
    val live = dragging?.let { values + (it.first to it.second) } ?: values
    val skin = remember(plugin, live, settings.userAccent, settings.colorAccentText, settings.keyOpacity, dark) {
        runCatching { ThemeOptions.build(plugin, plugin.skin!!, live, settings, dark) }.getOrNull()
    }
    if (settings.showKeyboardPreview) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            SkinMiniPreview(
                skin = skin ?: plugin.skin,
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
    SettingsSection(tr("“{0}” theme settings", tr(plugin.name))) {
        declared.forEach { OptionItem(plugin.id, it, values, settings) { id, v -> dragging = id to v } }
        if (declared.isEmpty()) {
            GroupItem {
                Text(
                    tr("This theme has no settings of its own — general settings for all themes are below."),
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    SettingsSection("General theme settings") {
        common.forEach { OptionItem(plugin.id, it, values, settings) { id, v -> dragging = id to v } }
        ActionItem(Icons.Rounded.RestartAlt, "Reset theme settings", "Restore everything as the theme intended", onClick = { ThemeOptions.reset(context, settings, plugin.id) })
    }
    LaunchedEffect(values) { dragging = null }
}

@Composable
private fun OptionItem(skinId: String, opt: SkinOption, values: Map<String, Any>, settings: KeyboardSettings, onDrag: (String, Float) -> Unit) {
    val context = LocalContext.current
    val v = ThemeOptions.valueOf(opt, values)
    when (opt.type) {
        OptionType.SLIDER -> SliderItem(
            icon = Icons.Rounded.Tune, title = opt.title,
            value = (v as? Number)?.toFloat() ?: 1f, range = opt.min..opt.max,
            format = { ThemeOptions.format(opt, it) },
            onCommit = { ThemeOptions.set(context, settings, skinId, opt.id, it.toDouble()) },
            onDrag = { onDrag(opt.id, it) }
        )
        OptionType.TOGGLE -> ToggleItem(Icons.Rounded.ToggleOn, opt.title, null, v == true || v.toString() == "true") {
            ThemeOptions.set(context, settings, skinId, opt.id, it)
        }
        OptionType.CHOICE -> ChoiceItem(Icons.Rounded.Style, opt.title, null, opt.choices.map { it.id to it.title }, v.toString()) {
            ThemeOptions.set(context, settings, skinId, opt.id, it)
        }
    }
}

// ============================================================================
// THEME EDITOR
// The draft is the plugin JSON with a "skin". Each editor field changes one value in it; the preview
// re-parses the draft. The dark variant is edits under "skin" → "dark" applied on top of the light one.
// ============================================================================

object ThemeEditor {
    var json by mutableStateOf("")
        private set
    var editDark by mutableStateOf(false)
    /** Selected key group: "*", "letter", "func", "enter", "key:a"… */
    var group by mutableStateOf("*")
    private var draftOptions = emptyMap<String, Any>()

    fun start(o: JSONObject, options: Map<String, Any> = emptyMap()) {
        json = o.toString()
        editDark = false
        group = "*"
        draftOptions = options
    }

    fun root(): JSONObject = runCatching { JSONObject(json) }.getOrDefault(JSONObject())

    fun update(block: (JSONObject) -> Unit) {
        val o = root()
        block(o)
        json = o.toString()
    }

    /** The object to edit: path inside "skin" (or inside "skin.dark" in dark mode). */
    fun target(o: JSONObject, path: List<String>, create: Boolean, dark: Boolean = editDark): JSONObject? {
        var cur = o.optJSONObject("skin") ?: if (create) JSONObject().also { o.put("skin", it) } else return null
        if (dark) cur = cur.optJSONObject("dark") ?: if (create) JSONObject().also { cur.put("dark", it) } else return null
        for (p in path) cur = cur.optJSONObject(p) ?: if (create) JSONObject().also { cur.put(p, it) } else return null
        return cur
    }

    fun get(path: List<String>, field: String): Any? = target(root(), path, false)?.opt(field)?.takeIf { it != JSONObject.NULL }

    /** The value from the light variant when the dark one has none: shown with its origin. */
    fun inherited(path: List<String>, field: String): Any? =
        if (editDark) target(root(), path, false, dark = false)?.opt(field)?.takeIf { it != JSONObject.NULL } else null

    fun effective(path: List<String>, field: String): Any? = get(path, field) ?: inherited(path, field)

    fun set(path: List<String>, field: String, value: Any?) = update { o ->
        val t = target(o, path, true)!!
        if (value == null) t.remove(field) else t.put(field, value)
    }

    fun skin(): KeyboardSkin? = runCatching { SkinParser.parse(root().getJSONObject("skin")) }.getOrNull()
    fun error(): String? = runCatching { SkinParser.parse(root().getJSONObject("skin")); null }.getOrElse { it.message ?: "error" }

    fun preview(settings: KeyboardSettings): KeyboardSkin? = runCatching {
        val plugin = PluginParser.parse(json, false)
        plugin.skin?.let {
            val options = ThemeOptions.values(settings, plugin.id) + draftOptions
            ThemeOptions.build(plugin, it, options, settings, editDark)
        }
    }.getOrElse { skin()?.forMode(editDark) }

    fun blank(): JSONObject = JSONObject(
        """{"id":"user.theme.${System.currentTimeMillis()}","name":"${tr("My theme")}","version":"1.0","author":"","description":"","icon":"🎨",
        "skin":{"keyboard":{"background":"#ECEFF4","corner":24},
        "colors":{"background":"#ECEFF4","key":"#FFFFFF","keyText":"#1B1B1F","func":"#D5DAE3","funcText":"#1B1B1F","accent":"#4F6BFF","accentText":"#FFFFFF"},
        "keys":{"*":{"material":"solid","background":"#FFFFFF","text":"#1B1B1F","radius":12,"shadow":2,"shadowY":1,"shadowColor":"#26000000"},
          "func":{"background":"#D5DAE3"},"enter":{"background":"#4F6BFF","text":"#FFFFFF"}},
        "dark":{"keyboard":{"background":"#16181D"},
          "colors":{"background":"#16181D","key":"#2C3038","keyText":"#F1F3F8","func":"#22252C","funcText":"#E6E9F0","accent":"#7B8FFF","accentText":"#FFFFFF"},
          "keys":{"*":{"background":"#2C3038","text":"#F1F3F8","shadowColor":"#59000000"},"func":{"background":"#22252C"},"enter":{"background":"#7B8FFF"}}}}}"""
    )

    /** A copy of the theme, with all variants chosen in its settings. */
    fun draftFrom(p: KeyboardPlugin?, settings: KeyboardSettings, palette: KeyPalette, dark: Boolean): JSONObject {
        if (p?.skinJson == null) return blank().also { draft ->
            target(draft, listOf("colors"), true, dark)?.apply {
                put("background", colorString(palette.background.toArgb()))
                put("key", colorString(palette.letter.toArgb()))
                put("keyText", colorString(palette.onLetter.toArgb()))
                put("func", colorString(palette.func.toArgb()))
                put("funcText", colorString(palette.onFunc.toArgb()))
                put("accent", colorString(palette.accent.toArgb()))
                put("accentText", colorString(palette.onAccent.toArgb()))
            }
            val selectedSkin = target(draft, emptyList(), true, dark)
            selectedSkin?.remove("keys")
            target(draft, listOf("keyboard"), true, dark)?.put("background", colorString(palette.background.toArgb()))
            if (dark) {
                // Keep the light styles from imposing their colors on a dark palette.
                val keys = target(draft, listOf("keys"), true, dark)!!
                keys.put("*", JSONObject().put("background", colorString(palette.letter.toArgb())).put("text", colorString(palette.onLetter.toArgb())))
                keys.put("func", JSONObject().put("background", colorString(palette.func.toArgb())))
                keys.put("enter", JSONObject().put("background", colorString(palette.accent.toArgb())).put("text", colorString(palette.onAccent.toArgb())))
            }
        }
        var skin = JSONObject(p.skinJson)
        val values = ThemeOptions.values(settings, p.id)
        for (opt in ThemeOptions.declared(p.skinJson)) {
            val v = values[opt.id] ?: opt.default
            val patch = when (opt.type) {
                OptionType.CHOICE -> opt.choices.firstOrNull { it.id == v.toString() }?.patch
                OptionType.TOGGLE -> if (v == true || v.toString() == "true") opt.on else opt.off
                OptionType.SLIDER -> null
            } ?: continue
            skin = ThemeOptions.merge(skin, patch)
        }
        val sliders = skin.optJSONArray("options")
        if (sliders != null) {
            val kept = JSONArray()
            for (i in 0 until sliders.length()) {
                val option = sliders.optJSONObject(i) ?: continue
                if (option.optString("type") !in setOf("choice", "toggle")) {
                    values[option.optString("id")]?.let { option.put("default", it) }
                    kept.put(option)
                }
            }
            skin.put("options", kept)
        }
        return JSONObject()
            .put("id", "user.theme.${System.currentTimeMillis()}")
            .put("name", tr("{0} — mine", p.name).take(40))
            .put("version", "1.0").put("author", "").put("description", p.description)
            .put("icon", p.icon.takeIf { !it.startsWith("data:") } ?: "🎨")
            .put("skin", skin)
    }

    fun copyOptions(p: KeyboardPlugin?, settings: KeyboardSettings): Map<String, Any> {
        val skin = p?.skin ?: return emptyMap()
        val ids = ThemeOptions.common(skin).mapTo(HashSet()) { it.id }
        return ThemeOptions.values(settings, p.id).filterKeys { it in ids }
    }

    fun load(context: Context, p: KeyboardPlugin): JSONObject? =
        runCatching { JSONObject(File(File(context.filesDir, "plugins"), "${p.id}.json").readText()) }.getOrNull()

    fun apply(context: Context, id: String) {
        if (!PluginRepository.isEnabled(id)) PluginRepository.setEnabled(context, id, true)
        KeyboardPrefs.edit(context) {
            putString("skin_plugin", id)
            putString("design_style", "CUSTOM")
        }
    }

    fun save(context: Context): Result<KeyboardPlugin> {
        val o = root()
        if (!o.optString("id").startsWith("user.")) o.put("id", "user.theme.${System.currentTimeMillis()}")
        if (o.optString("name").isBlank()) o.put("name", tr("My theme"))
        return PluginRepository.importText(context, o.toString(2)).onSuccess {
            if (draftOptions.isNotEmpty()) {
                val sp = KeyboardPrefs.current(context)
                val options = runCatching { JSONObject(sp.skinOptions.ifBlank { "{}" }) }.getOrDefault(JSONObject())
                options.put(it.id, JSONObject(draftOptions))
                KeyboardPrefs.edit(context) { putString(ThemeOptions.PREF, options.toString()) }
            }
            apply(context, it.id)
        }
    }

    fun share(context: Context, p: KeyboardPlugin) {
        val text = load(context, p)?.toString(2) ?: return
        shareText(context, text, p.name)
    }

    /**
     * Themes are shared as a .json file, not as a string: the app receiving a theme must get a file it can
     * import, not message text. It also keeps a large JSON from hitting the Intent limit.
     */
    fun shareText(context: Context, text: String, name: String) {
        val title = name.ifBlank { tr("My theme") }
        val fromFile = runCatching {
            val dir = File(context.cacheDir, "shared_themes").apply { mkdirs() }
            // old files are no longer needed: the recipient has already copied them
            dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }?.forEach { it.delete() }
            val safe = title.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim('.', ' ').take(64).ifBlank { "theme" }
            val file = File(dir, "$safe.json")
            file.writeText(text)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, tr("Theme file “{0}” for Solarium Keyboard. Import it in “Themes” → “Import theme”.", title))
                clipData = ClipData.newRawUri(title, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(send, tr("Share theme")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        if (fromFile.isSuccess) return
        // the phone may have no app that accepts .json: in that case send the text as a fallback
        runCatching {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text).putExtra(Intent.EXTRA_SUBJECT, title)
            context.startActivity(Intent.createChooser(send, tr("Share theme")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(context, tr("Couldn't share the theme"), Toast.LENGTH_SHORT).show()
        }
    }
}

private val GROUPS = listOf(
    "*" to "All keys", "letter" to "Letters", "digit" to "Digits", "func" to "Function", "shift" to "Shift",
    "backspace" to "Backspace", "mode" to "?123", "globe" to "Language", "emoji" to "Emoji", "space" to "Space", "enter" to "Enter"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThemeEditorPage(settings: KeyboardSettings, onNavigate: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val json = ThemeEditor.json
    if (json.isEmpty()) {
        Text(tr("Open the editor from the Themes section"), color = cs.onSurfaceVariant)
        return
    }
    val root = remember(json) { ThemeEditor.root() }
    val skin = remember(json, ThemeEditor.editDark, settings) { ThemeEditor.preview(settings) }
    val error = remember(json) { ThemeEditor.error() }
    var keyInput by remember { mutableStateOf(false) }
    var section by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("base") }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceBright,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.28f))
    ) {
        Column {
            SkinMiniPreview(
                skin = skin,
                settings = settings,
                modifier = Modifier.fillMaxWidth().height(if (settings.showHeader) 196.dp else 168.dp),
                interactive = true,
                showHeader = settings.showHeader,
                clipShape = RectangleShape
            )
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (error != null) Text(error, color = cs.error, style = MaterialTheme.typography.bodySmall)
                ButtonGroup(listOf("light" to "Light", "dark" to "Dark"), if (ThemeEditor.editDark) "dark" else "light") {
                    ThemeEditor.editDark = it == "dark"
                }
                Text(
                    tr(if (ThemeEditor.editDark) "Dark-version edits sit on top of the light version: anything not set is taken from the light one." else "The light version is the theme’s base."),
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
            }
        }
    }
    Button(
        onClick = {
            ThemeEditor.save(context)
                .onSuccess {
                    Toast.makeText(context, tr("Theme “{0}” saved and applied", it.name), Toast.LENGTH_SHORT).show()
                    onNavigate(SettingsPage.THEMES)
                }
                .onFailure { Toast.makeText(context, tr("Error: {0}", it.message), Toast.LENGTH_LONG).show() }
        }, enabled = error == null, modifier = Modifier.fillMaxWidth()
    ) { Text(tr("Save and apply")) }
    ButtonGroup(listOf("base" to "General", "colors" to "Background", "keys" to "Keys", "panels" to "Panels"), section) { section = it }
    if (section == "base") SettingsSection("General") {
        GroupItem {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = root.optString("name"), onValueChange = { v -> ThemeEditor.update { it.put("name", v.take(40)) } },
                    label = { Text(tr("Name")) }, singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = root.optString("icon"), onValueChange = { v -> ThemeEditor.update { it.put("icon", v.take(4)) } },
                    label = { Text(tr("Icon (emoji)")) }, singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                )
            }
        }
        EChoice(listOf("keyboard"), "font", "Font", listOf("" to "From settings", "sans" to "System", "pixel" to "Pixel", "mono" to "Mono", "serif" to "Serif", "cursive" to "Cursive"))
        ESlider(listOf("keyboard"), "corner", "Keyboard corner rounding", 0f..48f, "dp")
        EColor(listOf("keyboard"), "trail", "Swipe trail")
        EColor(listOf("keyboard"), "edge", "Line along the top edge")
    }
    if (section == "colors") SettingsSection("Background") {
        EFill(listOf("keyboard"), "background", "Keyboard background")
        EToggleNum(listOf("keyboard"), "windowBlur", "Blur the app behind the keyboard", 32.0)
        if (ThemeEditor.effective(listOf("keyboard"), "windowBlur") != null) {
            ESlider(listOf("keyboard"), "windowBlur", "Blur strength", 4f..100f, "dp")
            EColor(listOf("keyboard"), "blurTint", "Haze over the blur")
        }
    }
    if (section == "colors") SettingsSection("Theme colours") {
        listOf(
            "background" to "Background (for panels)", "key" to "Keys", "keyText" to "Key text", "func" to "Function keys",
            "funcText" to "Function key text", "accent" to "Accent", "accentText" to "Text on accent"
        ).forEach { (k, t) -> EColor(listOf("colors"), k, t) }
    }
    if (section == "keys") SettingsSection("Keys") {
        GroupItem {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("What to edit: start with “All keys”, then each group's differences"), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val light = ThemeEditor.target(root, listOf("keys"), false, dark = false)
                    val dark = ThemeEditor.target(root, listOf("keys"), false, dark = true)
                    val own = listOfNotNull(light, dark).flatMap {
                        it.keys().asSequence().filter { key -> key.startsWith("key:") }.toList()
                    }.distinct()
                    (GROUPS + own.map { it to it.removePrefix("key:") }).forEach { (id, title) ->
                        FilterChip(selected = ThemeEditor.group == id, onClick = { ThemeEditor.group = id }, label = { Text(tr(title)) })
                    }
                    AssistChip(onClick = { keyInput = true }, label = { Text(tr("Single key…")) }, leadingIcon = { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)) })
                }
            }
        }
        StyleEditor(listOf("keys", ThemeEditor.group), full = true)
    }
    if (section == "panels") {
        SettingsSection("Key popup") { StyleEditor(listOf("popup"), full = false) }
        SettingsSection("Word suggestions") { StyleEditor(listOf("chips"), full = false) }
        SettingsSection("Round buttons at the top") { StyleEditor(listOf("buttons"), full = false) }
        SettingsSection("Panels (emoji, clipboard, translator)") { StyleEditor(listOf("panel"), full = false) }
    }
    SettingsSection(null) {
        GroupItem {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { ThemeEditor.shareText(context, root.toString(2), root.optString("name")) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr("Share theme file"))
                }
                TextButton(onClick = { onNavigate(SettingsPage.THEMES) }, modifier = Modifier.fillMaxWidth()) { Text(tr("Exit without saving")) }
            }
        }
    }
    if (keyInput) {
        TextInputDialog("Custom key", "", "A letter or symbol on the key, e.g. “é”", onDismiss = { keyInput = false }) { t ->
            keyInput = false
            val k = t.trim().lowercase().take(4)
            if (k.isNotEmpty()) {
                ThemeEditor.update { o -> ThemeEditor.target(o, listOf("keys", "key:$k"), true) }
                ThemeEditor.group = "key:$k"
            }
        }
    }
}

/** Every style property of a key group (or popup, buttons, panel). */
@Composable
private fun StyleEditor(path: List<String>, full: Boolean) {
    val material = (ThemeEditor.get(path, "material") ?: ThemeEditor.inherited(path, "material"))?.toString()
    EChoice(
        path, "material", "Material",
        listOf("" to "Same as all", "solid" to "Solid", "glass" to "Glass", "outline" to "Outline", "neumorph" to "Neumorphic", "bevel" to "Pixel", "none" to "No background")
    )
    EFill(path, "background", "Fill")
    if (path.first() != "panel") EFill(path, "pressedBackground", "Fill when pressed")
    EColor(path, "text", "Text colour")
    if (full || path.first() == "popup") EColor(path, "pressedText", "Text when pressed")
    EColor(path, "border", "Border colour")
    ESlider(path, "borderWidth", "Border width", 0f..6f, "dp1")
    EChoice(path, "borderStyle", "Border style", listOf("" to "Same as all", "solid" to "Solid", "dots" to "Dots", "dashed" to "Dashed"))
    ESlider(path, "radius", "Corner rounding", 0f..40f, "dp")
    if (full) {
        ESlider(path, "pressedRadius", "Corner rounding when pressed", 0f..40f, "dp")
        EChoice(path, "shape", "Shape", listOf("" to "Same as all", "rounded" to "Rounded", "pill" to "Pill", "cut" to "Cut corners", "squircle" to "Squircle", "wavy" to "Wavy"))
        ESlider(path, "shadow", "Shadow", 0f..16f, "dp")
        ESlider(path, "shadowY", "Shadow offset", -8f..8f, "dp")
        EColor(path, "shadowColor", "Shadow colour")
        EColor(path, "glow", "Glow")
        EColor(path, "textGlow", "Text glow")
        EColor(path, "textShadow", "Letter shadow (no blur)")
        ESlider(path, "fontScale", "Letter size", 0.5f..2f, "x")
        ESlider(path, "fontWeight", "Letter weight", 100f..900f, "int", steps = 7)
        EToggle(path, "italic", "Italic")
        EChoice(path, "labelEffect", "Letters", listOf("" to "Same as all", "none" to "Normal", "dots" to "Dotted"))
        EText(path, "label", "Custom label (function keys)")
        EChoice(path, "press", "Press animation", listOf("" to "Same as all", "scale" to "Squash", "jelly" to "Jelly", "bounce" to "Spring", "sink" to "Sink", "none" to "None"))
        ESlider(path, "pressScale", "Scale when pressed", 0.8f..1.2f, "x")
        ESlider(path, "inset", "Inset within the cell", 0f..8f, "dp1")
        if (material == "bevel") ESlider(path, "bevel", "Bevel depth", 0f..6f, "dp1")
        EToggle(path, "hideHint", "Hide the corner hint symbol")
    }
    if (material == "glass") {
        val g = path + "glass"
        ESlider(g, "frost", "Frost (matte)", 0f..1f, "pct")
        ESlider(g, "grain", "Grain", 0f..1f, "pct")
        ESlider(g, "refraction", "Refraction", 0f..1f, "pct")
        ESlider(g, "highlight", "Highlight", 0f..1f, "pct")
        ESlider(g, "rim", "Rim", 0f..1f, "pct")
        ESlider(g, "dispersion", "Rainbow fringe", 0f..1f, "pct")
        ESlider(g, "blur", "Background blur under the glass", 0f..40f, "dp")
        EColor(g, "tint", "Glass tint")
    }
    ActionItem(Icons.Rounded.RestartAlt, "Reset this group", null, onClick = {
        ThemeEditor.update { o ->
            val parent = ThemeEditor.target(o, path.dropLast(1), false)
            parent?.remove(path.last())
        }
    })
}

// ----------------------------------------------------------------------- editor fields

private fun colorString(argb: Int): String = String.format("#%08X", argb)

private fun parseColorAny(v: Any?): Int? = (v as? String)?.let { PluginParser.parseColor(it) }

@Composable
private fun EColor(path: List<String>, field: String, title: String) {
    var open by remember { mutableStateOf(false) }
    val own = parseColorAny(ThemeEditor.get(path, field))
    val inh = parseColorAny(ThemeEditor.inherited(path, field))
    val cs = MaterialTheme.colorScheme
    GroupItem(onClick = { open = true }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            ColorSwatch(own ?: inh)
            Column(Modifier.weight(1f)) {
                Text(tr(title), style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                Text(
                    when {
                        own != null -> colorString(own)
                        inh != null -> tr("Same as light")
                        else -> tr("Not set")
                    },
                    style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant
                )
            }
            if (own != null) IconButton(onClick = { ThemeEditor.set(path, field, null) }) { Icon(Icons.Rounded.Close, tr("Reset")) }
        }
    }
    if (open) {
        ColorPickerDialog(title, own ?: inh ?: 0xFF4F6BFF.toInt(), allowAuto = true, onDismiss = { open = false }, withAlpha = true, autoLabel = "No colour") { c ->
            ThemeEditor.set(path, field, if (c == 0) null else colorString(c))
            open = false
        }
    }
}

@Composable
private fun ColorSwatch(argb: Int?) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier.size(36.dp).clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(Color(0xFFCCCCCC), Color.White, Color(0xFFCCCCCC))))
            .background(if (argb != null) Color(argb) else Color.Transparent)
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) { if (argb == null) Icon(Icons.Rounded.FormatColorReset, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp)) }
}

/** Fill: a colour, gradient or pattern (pixels, dots, planks). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EFill(path: List<String>, field: String, title: String) {
    val cs = MaterialTheme.colorScheme
    val own = ThemeEditor.get(path, field)
    val v = own ?: ThemeEditor.inherited(path, field)
    val obj = v as? JSONObject
    val kind = when {
        v == null -> ""
        v is String -> "solid"
        obj?.has("pattern") == true -> "pattern"
        obj?.has("colors") == true -> "gradient"
        else -> "solid"
    }
    val colors: List<Int> = when {
        v is String -> listOfNotNull(PluginParser.parseColor(v))
        obj != null -> obj.optJSONArray("colors")?.let { a -> (0 until a.length()).mapNotNull { PluginParser.parseColor(a.optString(it)) } } ?: emptyList()
        else -> emptyList()
    }
    var picking by remember { mutableStateOf<Int?>(null) }
    fun write(k: String, cols: List<Int>, extra: (JSONObject) -> Unit = {}) {
        val value: Any? = when (k) {
            "" -> null
            "solid" -> colorString(cols.firstOrNull() ?: 0xFFFFFFFF.toInt())
            else -> JSONObject().apply {
                put("colors", JSONArray(cols.map(::colorString)))
                if (k == "gradient") put("angle", obj?.optDouble("angle", 90.0) ?: 90.0)
                if (k == "pattern") {
                    put("pattern", obj?.optString("pattern")?.ifEmpty { null } ?: "pixels")
                    put("cell", obj?.optDouble("cell", 3.0) ?: 3.0)
                }
                extra(this)
            }
        }
        ThemeEditor.set(path, field, value)
    }
    GroupItem {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr(title), style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
            ButtonGroup(listOf("" to "None", "solid" to "Colour", "gradient" to "Gradient", "pattern" to "Pattern"), kind) { k ->
                val base = colors.ifEmpty { listOf(0xFFFFFFFF.toInt()) }
                write(k, if (k == "solid") base.take(1) else if (base.size < 2) base + base.first() else base)
            }
            if (own != null && ThemeEditor.editDark) {
                TextButton(onClick = { ThemeEditor.set(path, field, null) }) { Text(tr("Use the light version")) }
            }
            if (kind.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    colors.forEachIndexed { i, c ->
                        Box(Modifier.clickable { picking = i }) { ColorSwatch(c) }
                    }
                    val stopBtnBg = lerp(cs.secondaryContainer, cs.onSecondaryContainer, 0.14f)
                    if (kind != "solid" && colors.size < 6) {
                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(stopBtnBg).clickable {
                            write(kind, colors + (colors.lastOrNull() ?: 0xFFFFFFFF.toInt()))
                        }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = cs.onSecondaryContainer) }
                    }
                    if (kind != "solid" && colors.size > 2) {
                        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(stopBtnBg).clickable {
                            write(kind, colors.dropLast(1))
                        }, contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Remove, null, tint = cs.onSecondaryContainer) }
                    }
                }
            }
            if (kind == "gradient") {
                val angle = obj?.optDouble("angle", 90.0)?.toFloat() ?: 90f
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Direction"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                    StepperValuePill(
                        title = "Direction",
                        value = angle,
                        range = 0f..360f,
                        format = { "${it.roundToInt()}°" },
                        explicitStep = 15f,
                        onValueChange = { a -> write(kind, colors) { it.put("angle", a.roundToInt()) } }
                    )
                }
                Slider(value = angle.coerceIn(0f, 360f), onValueChange = { a -> write(kind, colors) { it.put("angle", a.roundToInt()) } }, valueRange = 0f..360f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = obj?.optString("type") == "radial", onCheckedChange = { r -> write(kind, colors) { it.put("type", if (r) "radial" else "linear") } })
                    Text(tr("Centre out"))
                }
            }
            if (kind == "pattern") {
                val pk = obj?.optString("pattern") ?: "pixels"
                ButtonGroup(listOf("pixels" to "Pixels", "planks" to "Planks", "dots" to "Dots"), pk) { k -> write(kind, colors) { it.put("pattern", k) } }
                val cell = obj?.optDouble("cell", 3.0)?.toFloat() ?: 3f
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("Cell size"), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                    StepperValuePill(
                        title = "Cell size",
                        value = cell,
                        range = 1f..16f,
                        format = { "${it.roundToInt()} dp" },
                        explicitStep = 1f,
                        onValueChange = { c -> write(kind, colors) { it.put("cell", c.roundToInt()) } }
                    )
                }
                Slider(value = cell.coerceIn(1f, 16f), onValueChange = { c -> write(kind, colors) { it.put("cell", c.roundToInt()) } }, valueRange = 1f..16f)
            }
        }
    }
    picking?.let { i ->
        ColorPickerDialog(title, colors.getOrElse(i) { 0xFFFFFFFF.toInt() }, allowAuto = false, onDismiss = { picking = null }, withAlpha = true) { c ->
            write(kind, colors.toMutableList().also { if (i < it.size) it[i] = c else it += c })
            picking = null
        }
    }
}

@Composable
private fun ESlider(path: List<String>, field: String, title: String, range: ClosedFloatingPointRange<Float>, unit: String, steps: Int = 0) {
    val own = (ThemeEditor.get(path, field) as? Number)?.toFloat()
    val inh = (ThemeEditor.inherited(path, field) as? Number)?.toFloat()
    val shown = own ?: inh
    val cs = MaterialTheme.colorScheme
    val fmt: (Float) -> String = { v ->
        when (unit) {
            "dp" -> "${v.roundToInt()} dp"
            "dp1" -> String.format(java.util.Locale.US, "%.1f dp", v)
            "x" -> String.format(java.util.Locale.US, "×%.2f", v)
            "pct" -> "${(v * 100).roundToInt()}%"
            else -> "${v.roundToInt()}"
        }
    }
    var local by remember(path, field, ThemeEditor.editDark, shown) { mutableFloatStateOf(shown ?: range.start) }
    fun commit(v: Float) {
        local = v
        val out: Any = if (unit == "int" || unit == "dp") v.roundToInt() else (v * 100).roundToInt() / 100.0
        ThemeEditor.set(path, field, out)
    }
    GroupItem {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr(title), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                StepperValuePill(
                    title = title,
                    value = local,
                    range = range,
                    format = fmt,
                    steps = steps,
                    displayOverride = if (shown == null && local == range.start) tr("Not set") else null,
                    pillContainerColor = if (own != null) cs.primaryContainer else cs.surfaceContainerHighest,
                    pillContentColor = if (own != null) cs.onPrimaryContainer else cs.onSurfaceVariant,
                    onValueChange = ::commit
                )
                if (own != null) IconButton(onClick = { ThemeEditor.set(path, field, null) }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, tr("Reset"), Modifier.size(16.dp))
                }
            }
            Slider(
                value = local.coerceIn(range.start, range.endInclusive),
                onValueChange = { local = it },
                onValueChangeFinished = { commit(local) },
                valueRange = range, steps = steps
            )
        }
    }
}

@Composable
private fun EChoice(path: List<String>, field: String, title: String, options: List<Pair<String, String>>) {
    val v = (ThemeEditor.get(path, field) ?: "").toString().lowercase()
    ChoiceItem(Icons.Rounded.Style, title, null, options, v) { ThemeEditor.set(path, field, it.ifEmpty { null }) }
}

@Composable
private fun EToggle(path: List<String>, field: String, title: String) {
    val v = ThemeEditor.get(path, field) == true
    ToggleItem(Icons.Rounded.ToggleOn, title, null, v) { ThemeEditor.set(path, field, if (it) true else null) }
}

/** A toggle that enables a numeric field with a default value. */
@Composable
private fun EToggleNum(path: List<String>, field: String, title: String, default: Double) {
    val v = ThemeEditor.get(path, field) != null
    ToggleItem(Icons.Rounded.BlurOn, title, "Android 12+", v) { ThemeEditor.set(path, field, if (it) default else null) }
}

@Composable
private fun EText(path: List<String>, field: String, title: String) {
    val v = ThemeEditor.get(path, field)?.toString().orEmpty()
    GroupItem {
        OutlinedTextField(
            value = v, onValueChange = { t -> ThemeEditor.set(path, field, t.take(12).ifEmpty { null }) },
            label = { Text(tr(title)) }, singleLine = true, shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().padding(12.dp)
        )
    }
}
