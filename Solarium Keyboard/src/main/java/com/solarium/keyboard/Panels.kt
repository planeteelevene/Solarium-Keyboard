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
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PushPin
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
// 9. ПАНЕЛИ: ПЕРЕВОДЧИК, ЭМОДЗИ, GIF, БУФЕР, ГОЛОС
// ============================================================================

internal val PanelShape = RoundedCornerShape(24.dp)

@Composable
internal fun PillButton(text: String, bg: Color, fg: Color, font: FontFamily, onClick: () -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = SquishSpringSpec,
        label = "pillSquish"
    )
    Box(
        modifier = Modifier
            .height(44.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(bg)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = fg, fontFamily = font, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, maxLines = 1)
    }
}

@Composable
internal fun SquishButton(
    modifier: Modifier = Modifier,
    onClickLabel: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = SquishSpringSpec,
        label = "squishAnim"
    )
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClickLabel = onClickLabel,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
internal fun RepeatingBackspace(
    palette: KeyPalette,
    settings: KeyboardSettings? = null,
    width: Dp = 64.dp,
    height: Dp = 44.dp,
    shape: Shape = CircleShape,
    bg: Color = palette.accent,
    fg: Color = palette.onAccent,
    onDelete: () -> Unit
) {
    val cb by rememberUpdatedState(onDelete)
    // the emoji panel passes its settings: every press gives the configured key feedback
    val hapticContext = LocalContext.current
    val hapticView = LocalView.current
    val hapticSettings by rememberUpdatedState(settings)
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = SquishSpringSpec,
        label = "deleteSquish"
    )
    Box(
        modifier = Modifier
            .requiredSize(width = width, height = height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bg)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    hapticSettings?.let { HapticsEngine.keyPress(hapticContext, hapticView, it, false) }
                    cb()
                    var interval = 420L
                    try {
                        while (true) {
                            val ended = withTimeoutOrNull(interval) { awaitPressEnd(down.id) }
                            if (ended != null) break
                            hapticSettings?.let { HapticsEngine.keyPress(hapticContext, hapticView, it, false) }
                            cb()
                            interval = 55L
                        }
                    } finally {
                        isPressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(Glyph.BACKSPACE_TAG, fg, 20.dp)
    }
}

/** Язык в панели выбора перевода: код для настройки, название на самом языке и пояснение. */
private class TranslateLang(val code: String, val name: String, val sub: String)

/** Свои языки, потом разновидности английского, потом все остальные языки приложения по алфавиту. */
private fun translateLanguages(settings: KeyboardSettings): Triple<List<TranslateLang>, List<TranslateLang>, List<TranslateLang>> {
    fun of(l: KeyboardLanguage) = TranslateLang(l.id, l.activeDisplayLabel().substringBefore(" · "), l.displayTitle())
    val english = EnglishVariants.LIST.map { (code, name, sub) -> TranslateLang(code, name, tr(sub)) }
    val mine = Languages.enabled(settings).filter { !it.id.startsWith("en-") && it.id != "en" }.map(::of)
    val mineIds = mine.map { it.code }.toSet()
    val rest = Languages.all.filter { !it.id.startsWith("en-") && it.id != "en" && it.id !in mineIds }.sortedBy { it.displayTitle() }.map(::of)
    return Triple(mine, english, rest)
}

@Composable
private fun TranslatePill(l: TranslateLang, target: String, palette: KeyPalette, font: FontFamily, onPick: (String) -> Unit) {
    val sel = l.code == target
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (sel) palette.accent else palette.func)
            .clickable { onPick(l.code) }
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            l.name, color = if (sel) palette.onAccent else palette.onFunc, fontFamily = font, fontWeight = FontWeight.ExtraBold,
            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Text(
            l.sub, color = (if (sel) palette.onAccent else palette.onFunc).copy(alpha = 0.65f), fontFamily = font,
            fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun TranslateHeader(title: String, palette: KeyPalette, font: FontFamily) {
    Text(title, color = palette.muted, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
}

/** Перевод с автоопределением языка; нажатие на чип языка открывает панель выбора. Текст виден целиком. */
@Composable
internal fun TranslatorBar(state: KeyboardState, actions: KeyboardActions, settings: KeyboardSettings, palette: KeyPalette, font: FontFamily) {
    val context = LocalContext.current
    val input = state.translatorInput
    val target = settings.translateTarget
    val groups = remember(settings.languages, Languages.extra) { translateLanguages(settings) }
    val targetName = remember(target, groups) {
        (groups.second + groups.first + groups.third).firstOrNull { it.code.equals(target, ignoreCase = true) }?.name
            ?: target.uppercase()
    }
    var pick by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(input, target) {
        failed = false
        if (input.isBlank()) {
            state.translatorResult = ""
            state.translatorLoading = false
            return@LaunchedEffect
        }
        state.translatorLoading = true
        // региональный английский переводит ИИ по ключу пользователя: запросов меньше — ждём, пока допечатают
        val region = EnglishVariants.regionName(target)
        val keys = AiKeys.of(settings)
        val viaAi = region != null && AiFix.hasLlm(keys)
        delay(if (viaAi) 900L else 350L)
        // нет сети в первый раз — ещё одна попытка, прежде чем сдаться
        // языки раскладок — подсказка, на каком языке набран текст (текущая — первой)
        val hints = (listOf(state.language.id) + Languages.enabled(settings).map { it.id }).map { it.substringBefore('-') }.distinct()
        var r: Result<String> = Result.failure(IllegalStateException())
        if (viaAi) {
            val ai = AiFix.run(
                context, input, keys, "en", AiTask.CUSTOM,
                "Translate the text into $region: use that region's spelling, vocabulary and idioms. " +
                    "Keep the meaning, tone and formatting. Output only the translation, nothing else."
            )
            r = ai.map { it.first.trim() }.let { if (it.getOrNull().isNullOrBlank()) Result.failure(IllegalStateException()) else it }
        }
        if (r.isFailure) r = Translator.translate(input, "auto", target, hints)
        if (r.isFailure) {
            delay(800L)
            r = Translator.translate(input, "auto", target, hints)
        }
        state.translatorResult = r.getOrElse { "" }
        failed = r.isFailure
        state.translatorLoading = false
    }
    val headerH = (if (settings.landscape) settings.headerHeightDp - 8f else settings.headerHeightDp).dp
    val btnSize = (headerH - 6.dp).coerceAtLeast(32.dp)
    val allLangs = remember(groups) { (groups.first + groups.second + groups.third).distinctBy { it.code } }

    Box(Modifier.fillMaxWidth().height(headerH), contentAlignment = Alignment.Center) {
        if (pick) {
            Row(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    Modifier.size(btnSize).clip(CircleShape).background(palette.func).clickable { pick = false },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, tr("Close"), tint = palette.onFunc, modifier = Modifier.size(18.dp))
                }
                LazyRow(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(allLangs) { _, lang ->
                        val active = lang.code == target
                        Box(
                            Modifier
                                .height(btnSize)
                                .clip(CircleShape)
                                .background(if (active) palette.accent else palette.func)
                                .clickable {
                                    KeyboardPrefs.edit(context) { putString("translate_target", lang.code) }
                                    pick = false
                                }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                lang.name,
                                color = if (active) palette.onAccent else palette.onFunc,
                                fontFamily = font,
                                fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            return@Box
        }

        Row(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Back button (borderless tonal circle)
            Box(
                Modifier.size(btnSize).clip(CircleShape).background(palette.func).clickable {
                    actions.togglePanel(ActivePanel.KEYBOARD)
                },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr("Back"), tint = palette.onFunc, modifier = Modifier.size(18.dp))
            }
            // Language selector pill side-by-side with inline input (borderless tonal pill)
            Box(
                Modifier
                    .height(btnSize)
                    .clip(CircleShape)
                    .background(palette.func)
                    .clickable { pick = true }
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    tr("Auto") + " → $targetName",
                    color = palette.onFunc,
                    fontFamily = font,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
            // Inline single-row translate input + live result preview (horizontal scroll keeps height strictly locked)
            val inputScroll = rememberScrollState()
            var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
            val cursor = state.translatorCursor.coerceIn(0, input.length)
            val result = when {
                state.translatorLoading -> tr("Translating…")
                failed -> tr("No connection")
                else -> state.translatorResult
            }
            LaunchedEffect(input, cursor, result, textLayout) {
                if (inputScroll.maxValue <= 0) return@LaunchedEffect
                if (cursor >= input.length) inputScroll.scrollTo(inputScroll.maxValue)
                else textLayout?.let { layout ->
                    val r = layout.getCursorRect(cursor)
                    val viewport = inputScroll.viewportSize
                    when {
                        r.left < inputScroll.value -> inputScroll.scrollTo(r.left.toInt())
                        viewport > 0 && r.right > inputScroll.value + viewport ->
                            inputScroll.scrollTo((r.right - viewport).toInt())
                    }
                }
            }
            Box(
                Modifier
                    .weight(1f)
                    .height(btnSize)
                    .clip(CircleShape)
                    .background(palette.letter.copy(alpha = 0.88f))
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(inputScroll),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val empty = input.isEmpty()
                    Text(
                        if (empty) tr("Type to translate…") else input,
                        color = if (empty) palette.muted else palette.onLetter,
                        fontFamily = font,
                        fontSize = 13.sp,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .then(
                                if (empty) Modifier else Modifier.pointerInput(input, textLayout) {
                                    detectTapGestures { offset ->
                                        textLayout?.let { layout ->
                                            actions.setTranslatorCursor(layout.getOffsetForPosition(offset))
                                        }
                                    }
                                }
                            )
                            .drawWithContent {
                                drawContent()
                                val layout = textLayout
                                if (!empty && layout != null) {
                                    val r = layout.getCursorRect(cursor)
                                    drawRect(
                                        color = palette.accent,
                                        topLeft = Offset(r.left, r.top),
                                        size = Size(1.5.dp.toPx(), r.height)
                                    )
                                }
                            },
                        onTextLayout = { textLayout = it }
                    )
                    if (result.isNotEmpty()) {
                        Text(
                            "→ $result",
                            color = palette.accent,
                            fontFamily = font,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            if (input.isNotEmpty()) {
                Box(
                    Modifier.size(btnSize).clip(CircleShape).background(palette.func).clickable {
                        state.translatorInput = ""
                        state.translatorCursor = 0
                    },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Close, tr("Clear"), tint = palette.onFunc, modifier = Modifier.size(16.dp))
                }
                Box(
                    Modifier.size(btnSize).clip(CircleShape).background(palette.accent).clickable { actions.insertTranslation() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Send, tr("Send"), tint = palette.onAccent, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Standard AndroidX EmojiPickerView panel with ABC return and backspace bar. */
private data class EmojiSection(val id: String, val title: String, val icon: String, val emojis: List<String>)

@Composable
internal fun EmojiPanel(
    state: KeyboardState,
    actions: KeyboardActions,
    settings: KeyboardSettings,
    palette: KeyPalette,
    font: FontFamily,
    popup: PopupController,
    layer: CoordsHolder,
    glide: GlideController
) {
    val context = LocalContext.current
    SkinTone.load(context)
    val compatVersion = EmojiCompatSupport.readyVersion
    val recents = state.emojiRecents
    val cats = EmojiCatalog.categories
    var variantsOf by remember { mutableStateOf<Pair<EmojiItem, String>?>(null) }
    val style = EmojiStyles.normalizeStyle(settings.emojiStyle)
    val fontVersion = settings.emojiFontVersion
    val glyphSize = settings.emojiSizeDp.dp
    val cellHeight = (settings.emojiSizeDp + 14f).dp
    val emojiFont = remember(fontVersion, style) {
        when (style) {
            EmojiStyles.CUSTOM -> FontRepository.emoji(context, fontVersion)
            else -> EmojiStyles.fontAssetPath(context, style)?.let { FontRepository.assetEmojiFont(context, it) }
        }
    }
    val categorized = remember(cats, style, fontVersion, compatVersion, context) {
        cats.mapNotNull { category ->
            val emojis = category.items.mapNotNull { item ->
                EmojiRenderGuard.resolveForDisplay(context, item.emoji, style, fontVersion)
            }.distinct()
            if (emojis.isEmpty()) null else EmojiSection(category.id, category.title.uppercase(), category.icon, emojis)
        }
    }
    val renderableRecents = remember(recents, style, fontVersion, compatVersion, context) {
        recents.mapNotNull { EmojiRenderGuard.resolveForDisplay(context, it, style, fontVersion) }.distinct()
    }
    val recentTitle = tr("RECENTLY USED").uppercase()
    val sections = remember(categorized, renderableRecents, recentTitle) {
        listOf(EmojiSection("recent", recentTitle, "🕒", renderableRecents)) + categorized
    }
    val starts = remember(sections) {
        var offset = 0
        sections.map { section ->
            offset.also { offset += 1 + section.emojis.size.coerceAtLeast(1) }
        }
    }
    val grid = rememberLazyGridState()
    val tabsRow = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val tab by remember(starts, grid) {
        derivedStateOf {
            if (!grid.canScrollForward && grid.canScrollBackward) starts.lastIndex
            else starts.indexOfLast { it <= grid.firstVisibleItemIndex }.coerceAtLeast(0)
        }
    }
    LaunchedEffect(tab) {
        if (tab + 1 !in tabsRow.layoutInfo.visibleItemsInfo.map { it.index }) {
            tabsRow.animateScrollToItem((tab - 1).coerceAtLeast(0))
        }
    }
    fun openSection(index: Int) {
        variantsOf = null
        starts.getOrNull(index)?.let { start -> scope.launch { grid.scrollToItem(start) } }
    }
    val hapticView = LocalView.current
    fun hapticTap() {
        hapticView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        HapticsEngine.tick(context, hapticView, settings)
    }

    Column(Modifier.fillMaxSize().panelSurface(palette)) {
        val activeVariants = variantsOf
        if (activeVariants != null) {
            val (itemWithVariants, activeVariantEmoji) = activeVariants
            if (EmojiSkinToneBuilder.isHandshake(itemWithVariants.emoji) || EmojiSkinToneBuilder.isHandshake(activeVariantEmoji)) {
                HandshakeVariantBar(
                    initialEmoji = activeVariantEmoji,
                    cellHeight = cellHeight,
                    glyphSize = glyphSize,
                    style = style,
                    emojiFont = emojiFont,
                    fontVersion = fontVersion,
                    palette = palette,
                    onHaptic = ::hapticTap,
                    onCommit = { chosen, updateGlobalSingleTone ->
                        if (updateGlobalSingleTone) SkinTone.choose(context, chosen)
                        actions.commitEmoji(chosen)
                        variantsOf = null
                    },
                    onClose = { variantsOf = null }
                )
            } else {
                val validVariants = remember(itemWithVariants, style, fontVersion, compatVersion) {
                    val base = EmojiRenderGuard.resolveForDisplay(context, itemWithVariants.emoji, style, fontVersion)
                    val tones = EmojiRenderGuard.supportedVariants(context, itemWithVariants, style, fontVersion)
                    (listOfNotNull(base) + tones).distinct()
                }
                if (validVariants.size <= 1) {
                    variantsOf = null
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp).clip(RoundedCornerShape(18.dp))
                            .background(palette.accentSoft).padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                            validVariants.forEach { e ->
                                SquishButton(
                                    modifier = Modifier.size(cellHeight).clip(RoundedCornerShape(14.dp)),
                                    onClick = {
                                        hapticTap()
                                        SkinTone.choose(context, e)
                                        actions.commitEmoji(e)
                                        variantsOf = null
                                    }
                                ) { EmojiGlyph(e, glyphSize, style, emojiFont, customFontVersion = fontVersion) }
                            }
                        }
                        SquishButton(
                            modifier = Modifier.size(40.dp).clip(CircleShape),
                            onClickLabel = tr("Close"),
                            onClick = {
                                hapticTap()
                                variantsOf = null
                            }
                        ) {
                            Icon(Icons.Rounded.Close, tr("Close"), tint = palette.onAccentSoft, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        // Category Tab Bar MUST BE AT THE TOP (Below Top Toolbar, NEVER at the Bottom)
        Row(
            modifier = Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SquishButton(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(Color.Transparent),
                onClickLabel = tr("Search emoji"),
                onClick = {
                    hapticTap()
                    state.emojiSearchActive = true
                    state.emojiQuery = ""
                    actions.togglePanel(ActivePanel.KEYBOARD)
                }
            ) {
                Icon(Icons.Rounded.Search, tr("Search emoji"), tint = palette.onLetter, modifier = Modifier.size(20.dp))
            }
            LazyRow(
                modifier = Modifier.weight(1f),
                state = tabsRow,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                itemsIndexed(sections, key = { _, section -> section.id }) { i, section ->
                    EmojiTab(tab == i, palette, section.id, section.title) {
                        hapticTap()
                        openSection(i)
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive((settings.emojiSizeDp + 12f).dp),
                state = grid,
                modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 64.dp)
            ) {
                sections.forEach { section ->
                    item(key = section.id, span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
                        Text(
                            section.title,
                            Modifier.padding(start = 8.dp, top = 12.dp, bottom = 6.dp),
                            color = Color(0xFFE8D1A3),
                            fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 12.sp
                        )
                    }
                    if (section.emojis.isEmpty()) {
                        item(key = "${section.id}:empty", span = { GridItemSpan(maxLineSpan) }) {
                            Text(tr("Nothing here yet"), Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = palette.muted, fontFamily = font, fontSize = 12.sp)
                        }
                    }
                    gridItems(section.emojis, key = { "${section.id}:$it" }, contentType = { "emoji" }) { e ->
                        val item = remember(e) { EmojiCatalog.item(e) }
                        EmojiCell(
                            emoji = e,
                            item = item,
                            cellHeight = cellHeight,
                            glyphSize = glyphSize,
                            style = style,
                            emojiFont = emojiFont,
                            customFontVersion = fontVersion,
                            palette = palette,
                            onCommit = { actions.commitEmoji(it) },
                            onVariants = { variantItem, displayed -> variantsOf = variantItem to displayed }
                        )
                    }
                }
            }

            Box(
                Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.BottomStart
            ) {
                PillButton("ABC", palette.func, palette.onFunc, font) {
                    hapticTap()
                    actions.togglePanel(ActivePanel.KEYBOARD)
                }
            }
            Box(
                Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.BottomEnd
            ) {
                EmojiPanelBackspacePill(
                    onHaptic = ::hapticTap,
                    onDelete = { actions.deleteBackward() }
                )
            }
        }
    }
}

/** One emoji in a grid: tap inserts it, a long press opens the tone variants. */
@Composable
private fun EmojiCell(
    emoji: String,
    item: EmojiItem?,
    cellHeight: Dp,
    glyphSize: Dp,
    style: String,
    emojiFont: FontFamily?,
    customFontVersion: Long,
    palette: KeyPalette,
    onCommit: (String) -> Unit,
    onVariants: (EmojiItem, String) -> Unit
) {
    val context = LocalContext.current
    val compatVersion = EmojiCompatSupport.readyVersion
    val tonedEmoji = SkinTone.apply(item, emoji)
    val displayedEmoji = remember(tonedEmoji, style, customFontVersion, compatVersion) {
        EmojiRenderGuard.resolveForDisplay(context, tonedEmoji, style, customFontVersion) ?: emoji
    }
    val hasVariants = remember(item, emoji, style, customFontVersion, compatVersion) {
        item != null && (
            EmojiSkinToneBuilder.isHandshake(emoji) ||
                EmojiRenderGuard.supportedVariants(context, item, style, customFontVersion).isNotEmpty()
            )
    }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = SquishSpringSpec,
        label = "emojiCellSquish"
    )
    Box(
        Modifier
            .height(cellHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onLongClick = item?.takeIf { hasVariants }?.let { withVariants -> { onVariants(withVariants, displayedEmoji) } }
            ) { onCommit(displayedEmoji) },
        contentAlignment = Alignment.Center
    ) {
        EmojiGlyph(displayedEmoji, glyphSize, style, emojiFont, customFontVersion = customFontVersion)
        if (hasVariants && item != null && (item.emoji == emoji || EmojiSkinToneBuilder.isHandshake(emoji))) {
            // the dot in the corner: the emoji has supported skin tones
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 4.dp).size(4.dp)
                    .clip(CircleShape).background(palette.muted)
            )
        }
    }
}

/** The blinking caret: the search bar is focused right away, typing goes into the query. */
@Composable
private fun EmojiCaret(color: Color) {
    val alpha by rememberInfiniteTransition(label = "EmojiCaret").animateFloat(
        initialValue = 0.15f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
        label = "EmojiCaretAlpha"
    )
    Box(Modifier.padding(start = 2.dp).width(2.dp).height(18.dp).background(color.copy(alpha = alpha)))
}

/**
 * Single-slot top bar swap for Emoji Search in HeaderBar:
 * ← Back button + [ 🔍 Search emoji... × ] Input pill + horizontal matching emoji results strip.
 */
@Composable
internal fun EmojiSearchBarInHeader(
    state: KeyboardState,
    actions: KeyboardActions,
    palette: KeyPalette,
    font: FontFamily = FontFamily.Default,
    settings: KeyboardSettings
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val query = state.emojiQuery
    val cats = EmojiCatalog.categories
    val recents = state.emojiRecents
    val results by produceState(
        initialValue = if (query.isBlank()) recents.mapNotNull { EmojiCatalog.item(it) }.distinct() else emptyList(),
        query, cats
    ) {
        if (query.isBlank()) value = recents.mapNotNull { EmojiCatalog.item(it) }.distinct()
        else {
            delay(30L)
            value = withContext(Dispatchers.Default) { EmojiCatalog.search(query, 30) }
        }
    }
    val style = EmojiStyles.normalizeStyle(settings.emojiStyle)
    val glyphSize = settings.emojiSizeDp.dp
    val searchFont = remember(context, settings) { FontRepository.resolve(context, settings) }
    val emojiFont = remember(settings.emojiFontVersion, style) {
        when (style) {
            EmojiStyles.CUSTOM -> FontRepository.emoji(context, settings.emojiFontVersion)
            else -> EmojiStyles.fontAssetPath(context, style)?.let { FontRepository.assetEmojiFont(context, it) }
        }
    }

    val headerH = (if (settings.landscape) settings.headerHeightDp - 8f else settings.headerHeightDp).dp
    val buttonSize = headerH - 2.dp
    val pillHeight = headerH - 4.dp
    var backTick by remember { mutableIntStateOf(0) }
    val backNudge = remember { Animatable(0f) }
    LaunchedEffect(backTick) {
        if (backTick == 0) return@LaunchedEffect
        backNudge.animateTo(-3.5f * density.density, tween(75))
        backNudge.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 500f))
    }

    Row(
        Modifier.fillMaxWidth().height(headerH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SquishButton(
            modifier = Modifier.requiredSize(buttonSize).clip(CircleShape).background(Color(0xFFE8D1A3)),
            onClickLabel = tr("Back"),
            onClick = {
                backTick++
                HapticsEngine.tick(context, view, settings)
                state.emojiSearchActive = false
                state.emojiQuery = ""
                actions.togglePanel(ActivePanel.EMOJI)
            }
        ) {
            Icon(
                Icons.AutoMirrored.Rounded.ArrowBack,
                tr("Back"),
                tint = Color(0xFF2B251E),
                modifier = Modifier.size(20.dp).graphicsLayer { translationX = backNudge.value }
            )
        }

        Row(
            Modifier.weight(1f).height(pillHeight).clip(RoundedCornerShape(22.dp))
                .background(palette.accentSoft)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Search, tr("Search"), tint = palette.onAccentSoft, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            if (query.isEmpty()) {
                EmojiCaret(palette.onAccentSoft)
                Text(
                    tr("Search emoji…"),
                    Modifier.padding(start = 2.dp).weight(1f),
                    color = palette.onAccentSoft.copy(alpha = 0.5f),
                    fontFamily = searchFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Text(
                    query,
                    color = palette.onAccentSoft,
                    fontFamily = searchFont,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1
                )
                EmojiCaret(palette.onAccentSoft)
                Spacer(Modifier.weight(1f))
                var clearTapCount by remember { mutableIntStateOf(0) }
                val clearRot = remember { Animatable(0f) }
                val clearScale = remember { Animatable(1f) }
                LaunchedEffect(clearTapCount) {
                    if (clearTapCount == 0) return@LaunchedEffect
                    val r = launch {
                        clearRot.animateTo(
                            clearRot.value + 180f,
                            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
                        )
                        clearRot.snapTo(0f)
                    }
                    val s = launch {
                        clearScale.animateTo(1.18f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
                        clearScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
                    }
                    r.join(); s.join()
                }
                SquishButton(
                    modifier = Modifier.requiredSize(22.dp).clip(CircleShape),
                    onClickLabel = tr("Clear"),
                    onClick = {
                        clearTapCount++
                        HapticsEngine.tick(context, view, settings)
                        state.emojiQuery = ""
                    }
                ) {
                    Box(Modifier.size(12.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Close, tr("Clear"),
                            tint = palette.onAccentSoft,
                            modifier = Modifier.size(12.dp).graphicsLayer {
                                transformOrigin = TransformOrigin.Center
                                rotationZ = clearRot.value
                                scaleX = clearScale.value
                                scaleY = clearScale.value
                            }
                        )
                    }
                }
            }
        }

        Box(
            Modifier.weight(1.1f).height(pillHeight),
            contentAlignment = Alignment.CenterStart
        ) {
            if (results.isNotEmpty()) {
                val compatVersion = EmojiCompatSupport.readyVersion
                val displayItems = remember(results, style, settings.emojiFontVersion, compatVersion, SkinTone.tone) {
                    results.mapNotNull { item ->
                        EmojiRenderGuard.resolveForDisplay(
                            context, SkinTone.apply(item, item.emoji), style, settings.emojiFontVersion
                        )
                    }.distinct()
                }
                LazyRow(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    items(displayItems.size, key = { "srch_row:${displayItems[it]}" }) { i ->
                        val displayed = displayItems[i]
                        SquishButton(
                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)),
                            onClick = {
                                HapticsEngine.tick(context, view, settings)
                                actions.commitEmoji(displayed)
                            }
                        ) {
                            EmojiGlyph(displayed, (glyphSize.value * 0.85f).dp, style, emojiFont, customFontVersion = settings.emojiFontVersion)
                        }
                    }
                }
            } else if (query.isNotBlank()) {
                Text(tr("Nothing found"), color = palette.muted, fontFamily = font, fontSize = 12.sp)
            }
        }
    }
}

/**
 * In-place top swap for Suggestion Strip slot when Emoji Search is active:
 * Dedicated horizontal scrolling strip of matching emojis directly underneath the search bar.
 */
@Composable
internal fun EmojiResultsStrip(
    state: KeyboardState,
    actions: KeyboardActions,
    palette: KeyPalette,
    settings: KeyboardSettings,
    font: FontFamily
) {
    val context = LocalContext.current
    val view = LocalView.current
    val query = state.emojiQuery
    val cats = EmojiCatalog.categories
    val recents = state.emojiRecents
    val results by produceState(
        initialValue = if (query.isBlank()) recents.mapNotNull { EmojiCatalog.item(it) }.distinct() else emptyList(),
        query, cats
    ) {
        if (query.isBlank()) value = recents.mapNotNull { EmojiCatalog.item(it) }.distinct()
        else {
            delay(40L)
            value = withContext(Dispatchers.Default) { EmojiCatalog.search(query) }
        }
    }
    val style = EmojiStyles.normalizeStyle(settings.emojiStyle)
    val glyphSize = settings.emojiSizeDp.dp
    val cellSize = 38.dp
    val emojiFont = remember(settings.emojiFontVersion, style) {
        when (style) {
            EmojiStyles.CUSTOM -> FontRepository.emoji(context, settings.emojiFontVersion)
            else -> EmojiStyles.fontAssetPath(context, style)?.let { FontRepository.assetEmojiFont(context, it) }
        }
    }

    Box(
        Modifier.fillMaxWidth().height(42.dp)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        if (results.isNotEmpty()) {
            val compatVersion = EmojiCompatSupport.readyVersion
            val displayItems = remember(results, style, settings.emojiFontVersion, compatVersion, SkinTone.tone) {
                results.mapNotNull { item ->
                    EmojiRenderGuard.resolveForDisplay(
                        context, SkinTone.apply(item, item.emoji), style, settings.emojiFontVersion
                    )
                }.distinct()
            }
            LazyRow(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                items(displayItems.size, key = { "header_emoji:${displayItems[it]}" }) { i ->
                    val displayed = displayItems[i]
                    SquishButton(
                        modifier = Modifier.size(cellSize).clip(RoundedCornerShape(12.dp)),
                        onClick = {
                            HapticsEngine.tick(context, view, settings)
                            actions.commitEmoji(displayed)
                        }
                    ) {
                        EmojiGlyph(displayed, glyphSize, style, emojiFont, customFontVersion = settings.emojiFontVersion)
                    }
                }
            }
        } else if (query.isNotBlank()) {
            Text(
                tr("Nothing found"),
                color = palette.onAccentSoft.copy(alpha = 0.6f),
                fontFamily = font,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

/** The results state: a scrollable grid of matches (or the recent emoji while the query is empty). */
@Composable
private fun EmojiSearchResults(
    actions: KeyboardActions,
    settings: KeyboardSettings,
    palette: KeyPalette,
    font: FontFamily,
    results: List<EmojiItem>,
    emojiFont: FontFamily?,
    glyphSize: Dp,
    style: String,
    modifier: Modifier = Modifier,
    onVariants: (EmojiItem) -> Unit
) {
    val cellHeight = (settings.emojiSizeDp + 14f).dp
    LazyVerticalGrid(
        columns = GridCells.Adaptive((settings.emojiSizeDp + 12f).dp),
        modifier = modifier.padding(horizontal = 6.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 6.dp)
    ) {
        if (results.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    tr("Nothing found"),
                    Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = palette.muted, fontFamily = font, fontSize = 14.sp
                )
            }
        }
        gridItems(results, key = { "search:${it.emoji}" }, contentType = { "emoji" }) { item ->
            EmojiCell(
                emoji = item.emoji,
                item = item,
                cellHeight = cellHeight,
                glyphSize = glyphSize,
                style = style,
                emojiFont = emojiFont,
                customFontVersion = settings.emojiFontVersion,
                palette = palette,
                onCommit = { actions.commitEmoji(it) },
                onVariants = { variantItem, _ -> onVariants(variantItem) }
            )
        }
    }
}

@Composable
private fun EmojiTab(sel: Boolean, palette: KeyPalette, categoryId: String, title: String, onClick: () -> Unit) {
    val icon = when (categoryId) {
        "recent" -> Icons.Rounded.History
        "people" -> Icons.Rounded.People
        "nature" -> Icons.Rounded.Pets
        "food" -> Icons.Rounded.Restaurant
        "travel" -> Icons.Rounded.Flight
        "activities" -> Icons.Rounded.SportsSoccer
        "objects" -> Icons.Rounded.Lightbulb
        "symbols" -> Icons.Rounded.Favorite
        "flags" -> Icons.Rounded.Flag
        else -> Icons.Rounded.Mood
    }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = SquishSpringSpec,
        label = "emojiTabSquish"
    )
    val indicatorWidth by animateDpAsState(
        targetValue = if (sel) 16.dp else 6.dp,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "emojiTabIndicator"
    )
    var tapTick by remember { mutableIntStateOf(0) }
    Column(
        Modifier
            .width(40.dp)
            .fillMaxHeight()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clip(RoundedCornerShape(12.dp))
            .background(if (sel) palette.accentSoft else Color.Transparent)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClickLabel = title
            ) {
                tapTick++
                onClick()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        AnimatedEmojiCategoryIcon(
            categoryId = categoryId,
            icon = icon,
            selected = sel,
            tapTick = tapTick,
            tint = if (sel) palette.onAccentSoft else palette.muted,
            size = 20.dp
        )
        Spacer(Modifier.height(2.dp))
        Box(
            Modifier.width(indicatorWidth).height(2.dp).clip(CircleShape)
                .background(if (sel) palette.accent else Color.Transparent)
        )
    }
}

/** Поиск эмодзи: запрос печатается обычной клавиатурой, результаты — лентой над ней. */
@Composable
internal fun EmojiSearchBar(state: KeyboardState, actions: KeyboardActions, settings: KeyboardSettings, palette: KeyPalette, font: FontFamily) {
    val context = LocalContext.current
    val view = LocalView.current
    val query = state.emojiQuery
    val cats = EmojiCatalog.categories
    val style = EmojiStyles.normalizeStyle(settings.emojiStyle)
    val glyphSize = settings.emojiSizeDp.dp
    val cellSize = (settings.emojiSizeDp + 14f).dp
    val emojiFont = remember(settings.emojiFontVersion, style) {
        when (style) {
            EmojiStyles.CUSTOM -> FontRepository.emoji(context, settings.emojiFontVersion)
            else -> EmojiStyles.fontAssetPath(context, style)?.let { FontRepository.assetEmojiFont(context, it) }
        }
    }
    // Поиск по всему каталогу — не работа для главного потока: пока он идёт, клавиатура должна успевать набирать.
    // Небольшая пауза склеивает быстрый набор: следующая буква отменяет предыдущий запрос.
    val recents = state.emojiRecents
    val results by produceState(
        initialValue = if (query.isBlank()) recents.mapNotNull { EmojiCatalog.item(it) }.distinct() else emptyList(),
        query, cats
    ) {
        if (query.isBlank()) {
            value = recents.mapNotNull { EmojiCatalog.item(it) }.distinct()
        } else {
            delay(40L)
            value = withContext(Dispatchers.Default) { EmojiCatalog.search(query) }
        }
    }
    Column(
        Modifier.fillMaxWidth().panelSurface(palette).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Search, null, tint = palette.muted, modifier = Modifier.padding(start = 6.dp).size(20.dp))
            Text(
                query.ifEmpty { tr("Find emoji: cat, heart, smile…") }, Modifier.weight(1f),
                color = if (query.isEmpty()) palette.muted else palette.onLetter, fontFamily = font, fontSize = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            SquishButton(
                modifier = Modifier.size(36.dp).clip(CircleShape),
                onClickLabel = tr("Close"),
                onClick = {
                    HapticsEngine.tick(context, view, settings)
                    actions.togglePanel(ActivePanel.EMOJI)
                }
            ) { Icon(Icons.Rounded.Close, tr("Close"), tint = palette.muted, modifier = Modifier.size(20.dp)) }
        }
        val compatVersion = EmojiCompatSupport.readyVersion
        val displayItems = remember(results, style, settings.emojiFontVersion, compatVersion, SkinTone.tone) {
            results.mapNotNull { item ->
                EmojiRenderGuard.resolveForDisplay(
                    context, SkinTone.apply(item, item.emoji), style, settings.emojiFontVersion
                )
            }.distinct()
        }
        LazyRow(Modifier.fillMaxWidth().height(cellSize), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (displayItems.isEmpty()) item {
                Box(Modifier.fillMaxHeight().padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                    Text(tr("Nothing found"), color = palette.muted, fontFamily = font, fontSize = 14.sp)
                }
            }
            items(displayItems.size) { i ->
                val displayed = displayItems[i]
                SquishButton(
                    modifier = Modifier.size(cellSize).clip(RoundedCornerShape(14.dp)),
                    onClick = {
                        HapticsEngine.tick(context, view, settings)
                        actions.commitEmoji(displayed)
                    }
                ) { EmojiGlyph(displayed, glyphSize, style, emojiFont, customFontVersion = settings.emojiFontVersion) }
            }
        }
    }
}

/** Строка поиска GIF над клавиатурой: печатаете запрос, Enter или 🔍 — результаты в панели GIF. */
@Composable
internal fun GifSearchBar(state: KeyboardState, actions: KeyboardActions, palette: KeyPalette, font: FontFamily) {
    val query = state.gifQuery
    Row(
        Modifier.fillMaxWidth().height(48.dp).panelSurface(palette).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(Icons.Rounded.Search, null, tint = palette.muted, modifier = Modifier.padding(start = 6.dp).size(20.dp))
        Text(
            query.ifEmpty { tr("Search GIFs: hello, cat, yay…") }, Modifier.weight(1f),
            color = if (query.isEmpty()) palette.muted else palette.onLetter, fontFamily = font, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Box(
            Modifier.height(36.dp).clip(CircleShape).background(palette.accent)
                .clickable { actions.togglePanel(ActivePanel.GIF) }.padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) { Text(tr("Search"), color = palette.onAccent, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
    }
}

@Composable
internal fun GifPanel(state: KeyboardState, actions: KeyboardActions, settings: KeyboardSettings, palette: KeyPalette, font: FontFamily) {
    val context = LocalContext.current
    val loader = remember { GifImageLoader.get(context) }
    // запрос из строки поиска важнее категории; пустой запрос — выбранная категория
    val search = state.gifQuery.trim()
    var cat by remember { mutableIntStateOf(0) }
    val online = GifCatalog.online(settings.klipyKey, settings.giphyKey)
    val gifs = remember { mutableStateListOf<TenorGifResult>() }
    var next by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val (title, catQuery) = GifCatalog.categories[cat]
    val query = search.ifEmpty { catQuery }
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    suspend fun load(reset: Boolean) {
        if (loading) return
        loading = true
        val page = GifCatalog.fetch(title, query, if (reset) null else next, settings.klipyKey, settings.giphyKey)
        if (reset) gifs.clear()
        gifs.addAll(page.items.filter { n -> gifs.none { it.id == n.id } })
        next = page.next
        error = page.error
        loading = false
    }
    LaunchedEffect(query, settings.klipyKey, settings.giphyKey) {
        next = null
        loading = false
        load(true)
        grid.scrollToItem(0)
    }
    // докручено почти до конца — следующая страница
    val nearEnd by remember { derivedStateOf { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= gifs.size - 8 } == true } }
    LaunchedEffect(nearEnd, next) {
        if (nearEnd && next != null && !loading) load(false)
    }

    Column(
        modifier = Modifier.fillMaxSize().panelSurface(palette).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // поиск: открывает строку над клавиатурой
            Box(
                Modifier.clip(CircleShape).background(if (search.isNotEmpty()) palette.accent else palette.func)
                    .clickable { actions.togglePanel(ActivePanel.GIF_SEARCH) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.Search, tr("Search"), tint = if (search.isNotEmpty()) palette.onAccent else palette.onFunc, modifier = Modifier.size(16.dp))
                    if (search.isNotEmpty()) {
                        Text(search.take(18), color = palette.onAccent, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
            GifCatalog.categories.forEachIndexed { i, (label, _) ->
                val sel = i == cat && search.isEmpty()
                Box(
                    Modifier.clip(CircleShape).background(if (sel) palette.accent else palette.func)
                        .clickable {
                            cat = i
                            // категория сбрасывает поиск
                            if (state.gifQuery.isNotEmpty()) state.gifQuery = ""
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(tr(label), color = if (sel) palette.onAccent else palette.onFunc, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
        if (!online) {
            Text(
                tr("This is a built-in set. To search any GIF, add a free KLIPY key in Settings → “Clipboard & GIF”."),
                color = palette.muted, fontFamily = font, fontSize = 12.sp, lineHeight = 15.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 110.dp),
                state = grid,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                gridItems(gifs, key = { it.id }) { gif ->
                    Box(
                        Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(14.dp)).background(palette.func)
                            .clickable { actions.commitGif(gif) }
                    ) {
                        AsyncImage(
                            model = gif.previewUrl,
                            imageLoader = loader,
                            contentDescription = gif.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                if (loading) item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                        LoadingIndicator(Modifier.size(30.dp), color = palette.accent)
                    }
                }
            }
            if (!loading && gifs.isEmpty()) {
                Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (error != null) tr("Couldn't load GIFs: {0}", error.orEmpty()) else tr("Nothing found"),
                        color = palette.muted, fontFamily = font, fontSize = 14.sp, textAlign = TextAlign.Center
                    )
                    if (error != null) {
                        Spacer(Modifier.height(8.dp))
                        PillButton(tr("Retry"), palette.func, palette.onFunc, font) { scope.launch { load(true) } }
                    }
                }
            }
        }
    }
}

/** Нажатие — вставить, ✕ — удалить запись (с подтверждением), 📌 (или долгое нажатие) — закрепить: закреплённые не стираются «Очистить». */
@Composable
internal fun ClipboardPanel(state: KeyboardState, actions: KeyboardActions, settings: KeyboardSettings, palette: KeyPalette, font: FontFamily) {
    // ✕ и «Очистить» сначала спрашивают подтверждение: до нажатия кнопки ничего не удаляется и не регистрируется
    var pendingDelete by remember { mutableStateOf<String?>(null) }
    var pendingClear by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        ClipboardPanelContent(
            state, actions, settings, palette, font,
            onAskDelete = { pendingDelete = it },
            onAskClear = { pendingClear = true }
        )
        pendingDelete?.let { clip ->
            ClipboardConfirmOverlay(
                palette, font,
                title = tr("Delete this clip?"),
                message = tr("It will be removed from the clipboard history."),
                confirmLabel = tr("Delete"),
                onConfirm = {
                    actions.removeClip(clip)
                    pendingDelete = null
                },
                onDismiss = { pendingDelete = null }
            )
        }
        if (pendingClear) {
            ClipboardConfirmOverlay(
                palette, font,
                title = tr("Clear the clipboard?"),
                message = tr("All unpinned clips will be removed. Pinned ones stay."),
                confirmLabel = tr("Clear"),
                onConfirm = {
                    actions.clearClipboard()
                    pendingClear = false
                },
                onDismiss = { pendingClear = false }
            )
        }
    }
}

@Composable
private fun ClipboardPanelContent(
    state: KeyboardState, actions: KeyboardActions, settings: KeyboardSettings, palette: KeyPalette, font: FontFamily,
    onAskDelete: (String) -> Unit, onAskClear: () -> Unit
) {
    val pinned = state.pinnedClips.toList()
    var onlyPinned by remember { mutableStateOf(false) }
    val activeOnlyPinned = onlyPinned && pinned.isNotEmpty()
    val unpinned = state.clipboard.filter { it !in pinned }
    val items = when {
        activeOnlyPinned -> pinned
        settings.clipboardPinnedTop -> pinned + unpinned
        else -> unpinned + pinned
    }
    Column(
        modifier = Modifier.fillMaxSize().panelSurface(palette).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // высота шапки постоянная — записи не прыгают, когда «Очистить» пропадает
        val context = LocalContext.current
        val view = LocalView.current
        val triggerHaptic = {
            HapticsEngine.keyPress(context, view, settings, false)
        }

        Row(
            Modifier.fillMaxWidth().height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(tr("Clipboard"), Modifier.weight(1f), color = palette.onLetter, fontFamily = font, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            if (pinned.isNotEmpty()) {
                val pinInteraction = remember { MutableInteractionSource() }
                val pinPressed by pinInteraction.collectIsPressedAsState()
                val pinScale by animateFloatAsState(
                    targetValue = if (pinPressed) 0.86f else 1f,
                    animationSpec = SquishSpringSpec,
                    label = "pinFilterSquish"
                )
                Box(
                    Modifier.size(36.dp)
                        .graphicsLayer {
                            scaleX = pinScale
                            scaleY = pinScale
                        }
                        .clip(CircleShape)
                        .background(if (activeOnlyPinned) palette.accent else palette.func)
                        .clickable(interactionSource = pinInteraction, indication = null) {
                            triggerHaptic()
                            onlyPinned = !onlyPinned
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (activeOnlyPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                        tr("Fijados"),
                        tint = if (activeOnlyPinned) palette.onAccent else palette.onFunc,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (!activeOnlyPinned && items.size > pinned.size) {
                PillButton(tr("Clear"), palette.func, palette.onFunc, font) {
                    triggerHaptic()
                    onAskClear()
                }
            }
        }
        val needsPhotoAccess = settings.clipScreenshots && !settings.incognito && !ClipStore.hasPhotoAccess(context)
        if (needsPhotoAccess) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(palette.accentSoft)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.Screenshot, null, tint = palette.onAccentSoft, modifier = Modifier.size(18.dp))
                Text(
                    tr("Allow photo access to capture screenshots"),
                    color = palette.onAccentSoft,
                    fontFamily = font,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    modifier = Modifier.weight(1f)
                )
                PillButton(tr("Grant access"), palette.accent, palette.onAccent, font) {
                    actions.requestPhotoPermission()
                }
            }
        }
        if (items.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(tr("Copy text or an image — it will appear here"), color = palette.muted, fontFamily = font)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                gridItems(items, key = { it }) { t ->
                    val isPinned = t in pinned
                    val image = ClipImages.isImage(t)
                    val copyFeedback = rememberCopyFeedbackState(t)
                    Box(
                        Modifier.fillMaxWidth()
                            .animateItem()
                            .then(if (!image) Modifier.defaultMinSize(minHeight = 96.dp) else Modifier)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (isPinned) palette.accentSoft else palette.onLetter.copy(alpha = 0.07f).compositeOver(palette.letter))
                            .then(if (isPinned) Modifier.border(1.5.dp, palette.accent.copy(alpha = 0.6f), RoundedCornerShape(16.dp)) else Modifier)
                            .combinedClickable(onLongClick = { actions.togglePinClip(t) }) { actions.commitClip(t) }
                    ) {
                        if (image) {
                            ClipThumb(t, Modifier.fillMaxWidth().height(112.dp), palette.func)
                        } else {
                            Text(
                                t, color = if (isPinned) palette.onAccentSoft else palette.onLetter, fontFamily = font, fontSize = 14.sp,
                                maxLines = 4, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 36.dp)
                            )
                        }
                        val badgeBg = if (image) Color.Black.copy(alpha = 0.45f) else Color.Transparent
                        val badgeFg = if (image) Color.White else palette.muted
                        Column(Modifier.align(Alignment.TopEnd).padding(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            var delCardTapCount by remember(t) { mutableIntStateOf(0) }
                            val delCardRot = remember(t) { Animatable(0f) }
                            val delCardScale = remember(t) { Animatable(1f) }
                            LaunchedEffect(delCardTapCount) {
                                if (delCardTapCount == 0) return@LaunchedEffect
                                val r = launch {
                                    delCardRot.animateTo(
                                        delCardRot.value + 180f,
                                        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
                                    )
                                    delCardRot.snapTo(0f)
                                }
                                val s = launch {
                                    delCardScale.animateTo(1.18f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
                                    delCardScale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow))
                                }
                                r.join(); s.join()
                            }
                            Box(
                                Modifier.size(28.dp).clip(CircleShape).background(badgeBg).clickable {
                                    delCardTapCount++
                                    onAskDelete(t)
                                },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.Close, tr("Delete"),
                                        tint = badgeFg,
                                        modifier = Modifier.size(16.dp).graphicsLayer {
                                            transformOrigin = TransformOrigin.Center
                                            rotationZ = delCardRot.value
                                            scaleX = delCardScale.value
                                            scaleY = delCardScale.value
                                        }
                                    )
                                }
                            }
                            Box(
                                Modifier.size(28.dp).clip(CircleShape).background(badgeBg).clickable { actions.togglePinClip(t) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    if (isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin, tr("Pin"),
                                    tint = if (isPinned) palette.accent else badgeFg, modifier = Modifier.size(16.dp)
                                )
                            }
                            Box(
                                Modifier.size(28.dp).clip(CircleShape)
                                    .background(if (copyFeedback.isCopied && !image) palette.accent.copy(alpha = 0.14f) else badgeBg)
                                    .clickable {
                                        copyFeedback.trigger()
                                        actions.copyClip(t)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                MorphingCopyIcon(
                                    copied = copyFeedback.isCopied,
                                    tint = badgeFg,
                                    copiedTint = if (image) Color.White else palette.accent,
                                    size = 16.dp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Подтверждение удаления: затемнение поверх панели; «Отмена», клик мимо карточки или свайп вниз ничего не меняют. */
@Composable
private fun ClipboardConfirmOverlay(
    palette: KeyPalette,
    font: FontFamily,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(palette.panel)
                .border(1.dp, palette.outline.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                // карточка глушит касания, чтобы тап по ней не закрывал диалог
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                title, color = palette.onLetter, fontFamily = font,
                fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Text(message, color = palette.muted, fontFamily = font, fontSize = 14.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(tr("Cancel"), palette.func, palette.onFunc, font, onDismiss)
                PillButton(confirmLabel, palette.accent, palette.onAccent, font, onConfirm)
            }
        }
    }
}

@Composable
internal fun VoicePanel(
    state: KeyboardState,
    actions: KeyboardActions,
    voice: VoiceInput,
    settings: KeyboardSettings,
    palette: KeyPalette,
    font: FontFamily,
    spec: WavySpec
) {
    val context = LocalContext.current
    val listening = voice.listening
    var autoStop by remember(settings.voiceAutoStop) { mutableStateOf(settings.voiceAutoStop) }
    // вращение крутится только во время записи — в покое панель не перерисовывается каждый кадр
    val rotation = remember { Animatable(0f) }
    LaunchedEffect(listening) {
        if (listening) {
            while (true) {
                rotation.animateTo(rotation.value + 360f, tween(9000, easing = LinearEasing))
            }
        } else {
            rotation.snapTo(rotation.value % 360f)
            rotation.animateTo(if (rotation.value > 180f) 360f else 0f, spring(dampingRatio = 0.6f, stiffness = 200f))
        }
    }
    Column(
        modifier = Modifier.fillMaxSize().panelSurface(palette).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly
    ) {
        Text((if (state.rambler) "Rambler" else tr("Voice input")) + " · ${state.language.label}", color = palette.onLetter, fontFamily = font, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Box(
            modifier = Modifier
                .size(112.dp)
                .graphicsLayer {
                    val s = if (voice.listening) 1f + (voice.rms.coerceIn(0f, 10f) / 10f) * 0.18f else 1f
                    scaleX = s
                    scaleY = s
                }
                .then(
                    LocalSkin.current?.buttons?.let { b -> Modifier.skinButtonSurface(b, palette, listening) }
                        ?: Modifier.wavyBackground(spec, if (listening) palette.accent else palette.func) { rotation.value % 360f }
                )
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { actions.toggleVoice() },
            contentAlignment = Alignment.Center
        ) {
            val idleTint = LocalSkin.current?.buttons?.text ?: palette.onFunc
            Icon(Icons.Rounded.Mic, null, tint = if (listening) palette.onAccent else idleTint, modifier = Modifier.size(44.dp))
        }
        if (voice.transcribing) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = palette.accent
                )
                Text(
                    tr("Transcribing…"),
                    color = palette.accent,
                    fontFamily = font,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        } else {
            Text(
                voice.partial.ifEmpty { voice.status },
                color = if (voice.partial.isNotEmpty()) palette.accent else palette.muted,
                fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
            )
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.func.copy(alpha = 0.35f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Stop automatically", color = palette.onLetter, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("Off: keep listening until you stop", color = palette.muted, fontFamily = font, fontSize = 11.sp)
            }
            Switch(
                checked = autoStop,
                onCheckedChange = { value ->
                    autoStop = value
                    voice.setAutoStop(value)
                    KeyboardPrefs.edit(context) { putBoolean("voice_auto_stop", value) }
                }
            )
        }
        if (!voice.permissionGranted) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(tr("Allow microphone"), palette.accent, palette.onAccent, font) { actions.requestMicPermission() }
                PillButton(tr("Other voice input"), palette.func, palette.onFunc, font) { actions.openVoiceFallback() }
            }
        } else if (voice.needsFallback) {
            PillButton(tr("Other voice input"), palette.accent, palette.onAccent, font) { actions.openVoiceFallback() }
        }
    }
}

@Immutable
internal data class PluginTab(
    val key: String,
    val icon: String,
    val title: String,
    val plugin: KeyboardPlugin,
    val pack: SymbolPack?,
    val panel: ScriptPanel? = null
)

/** Кнопка на вкладке действий: декларативное действие плагина или кнопка скрипта. */
@Immutable
internal data class PluginEntry(val icon: String, val title: String, val actionIndex: Int, val buttonId: String?)

@Composable
internal fun PluginsPanel(state: KeyboardState, actions: KeyboardActions, palette: KeyPalette, font: FontFamily) {
    val active = PluginRepository.active
    val scriptButtons = ScriptHost.buttons
    val scriptPanels = ScriptHost.panels
    val tabs = remember(active, scriptButtons, scriptPanels) {
        buildList {
            for (p in active) {
                if (p.actions.isNotEmpty() || scriptButtons.any { it.pluginId == p.id }) add(PluginTab("${p.id}#a", p.icon, p.name, p, null))
                scriptPanels.filter { it.pluginId == p.id }.forEach { sp -> add(PluginTab("${p.id}#p:${sp.id}", sp.icon, sp.title, p, null, sp)) }
                p.symbols.forEachIndexed { i, s -> add(PluginTab("${p.id}#s$i", s.icon, s.title, p, s)) }
            }
        }
    }
    val selected = tabs.indexOfFirst { it.key == state.pluginTab }.coerceAtLeast(0)
    val tab = tabs.getOrNull(selected)
    Column(Modifier.fillMaxSize().panelSurface(palette)) {
        if (tab == null) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
            ) {
                Icon(Icons.Rounded.Extension, null, tint = palette.muted, modifier = Modifier.size(36.dp))
                Text(
                    tr("No plugins with actions or symbols"),
                    color = palette.onLetter, fontFamily = font, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                )
                PillButton(tr("Open plugins"), palette.accent, palette.onAccent, font) { actions.openSettings() }
            }
        } else {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(tabs, key = { _, t -> t.key }) { i, t ->
                    val sel = i == selected
                    // вкладка всегда таблетка: квадратная выбранная вкладка выбивалась из скруглённой панели
                    val bg by animateColorAsState(if (sel) palette.accent else palette.func, tween(180), label = "ptabBg")
                    val fg by animateColorAsState(if (sel) palette.onAccent else palette.onFunc, tween(180), label = "ptabFg")
                    Row(
                        Modifier.height(36.dp).clip(CircleShape)
                            .background(bg)
                            .clickable { state.pluginTab = t.key }
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SpecIcon(t.icon, fg, 18.dp)
                        Text(
                            tr(t.title), color = fg, fontFamily = font,
                            fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1
                        )
                    }
                }
            }
            val pack = tab.pack
            val scriptPanel = tab.panel
            if (scriptPanel != null) {
                ScriptPanelView(scriptPanel, palette, font, Modifier.weight(1f).fillMaxWidth())
            } else if (pack != null) {
                val wide = remember(pack) { pack.items.any { it.length > 3 } }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(if (wide) 96.dp else 46.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    gridItems(pack.items) { s ->
                        Box(
                            Modifier.height(46.dp).clip(RoundedCornerShape(14.dp))
                                .background(if (wide) palette.letter else Color.Transparent)
                                .clickable { actions.commitSymbol(s) }.padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                tr(s), color = palette.onLetter, fontFamily = font, fontSize = if (wide) 14.sp else 24.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else {
                val plugin = tab.plugin
                val entries = remember(plugin, scriptButtons) {
                    plugin.actions.mapIndexed { i, a -> PluginEntry(a.icon, a.title, i, null) } +
                        scriptButtons.filter { it.pluginId == plugin.id }.map { PluginEntry(it.icon, it.title, -1, it.id) }
                }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    gridItems(entries) { e ->
                        val interaction = remember { MutableInteractionSource() }
                        val down by interaction.collectIsPressedAsState()
                        val corner by animateDpAsState(if (down) 26.dp else 16.dp, spring(dampingRatio = 0.55f, stiffness = 700f), label = "pact")
                        Row(
                            Modifier.height(48.dp).clip(RoundedCornerShape(corner)).background(palette.letter)
                                .clickable(interactionSource = interaction, indication = null) {
                                    if (e.buttonId != null) actions.runScriptButton(plugin.id, e.buttonId) else actions.runPluginAction(plugin.id, e.actionIndex)
                                }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SpecIcon(e.icon, palette.onLetter, 18.dp)
                            Text(
                                tr(e.title), color = palette.onLetter, fontFamily = font, fontWeight = FontWeight.Bold,
                                fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp
                            )
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillButton("ABC", palette.func, palette.onFunc, font) { actions.togglePanel(ActivePanel.KEYBOARD) }
            Text(
                tr(state.pluginStatus), Modifier.weight(1f), color = palette.muted, fontFamily = font, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
            )
            RepeatingBackspace(palette) { actions.deleteBackward() }
        }
    }
}
// ----------------------------------------------------------------------------- панели скриптов

/** Панель, которую рисует скрипт плагина: render() вызывается заново после kb.refresh(). */
@Composable
internal fun ScriptPanelView(panel: ScriptPanel, palette: KeyPalette, font: FontFamily, modifier: Modifier) {
    val tick = ScriptHost.renderTick
    var clicks by remember { mutableIntStateOf(0) }
    val nodes = remember(panel, tick, clicks) { ScriptHost.render(panel) }
    val onClick: (ScriptCall, Any?) -> Unit = { call, value ->
        ScriptHost.invoke(call, value)
        clicks++
    }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (n in nodes) ScriptNode(n, palette, font, onClick)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScriptNode(n: UiNode, palette: KeyPalette, font: FontFamily, onClick: (ScriptCall, Any?) -> Unit) {
    when (n) {
        is UiNode.Text -> Text(
            tr(n.text), color = n.color?.let { Color(it) } ?: palette.onLetter,
            fontFamily = if (n.mono) FontFamily.Monospace else font, fontSize = n.size.sp,
            fontWeight = if (n.bold) FontWeight.ExtraBold else FontWeight.Medium,
            fontStyle = if (n.italic) androidx.compose.ui.text.font.FontStyle.Italic else null,
            textAlign = when (n.align) {
                "center" -> TextAlign.Center
                "end", "right" -> TextAlign.End
                else -> TextAlign.Start
            },
            maxLines = n.maxLines, overflow = TextOverflow.Ellipsis,
            modifier = if (n.align != "start") Modifier.fillMaxWidth() else Modifier
        )
        is UiNode.Button -> {
            val bg = n.color?.let { Color(it) } ?: if (n.accent) palette.accent else palette.letter
            val fg = n.textColor?.let { Color(it) } ?: if (n.accent) palette.onAccent else palette.onLetter
            val enabled = !n.disabled && (n.action != null || n.longAction != null)
            Row(
                Modifier.then(if (n.wide) Modifier.fillMaxWidth() else Modifier).height(44.dp).clip(RoundedCornerShape(18.dp))
                    .background(if (n.disabled) bg.copy(alpha = bg.alpha * 0.4f) else bg)
                    .combinedClickable(
                        enabled = enabled,
                        onLongClick = n.longAction?.let { la -> { onClick(la, n.value) } }
                    ) { n.action?.let { onClick(it, n.value) } }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                if (n.icon.isNotEmpty()) SpecIcon(n.icon, fg, 18.dp)
                if (n.text.isNotEmpty()) Text(tr(n.text), color = fg, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
            }
        }
        is UiNode.Input -> {
            val empty = n.value.isEmpty()
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (n.title.isNotEmpty()) Text(tr(n.title), color = palette.muted, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(16.dp)).background(palette.letter)
                        .border(1.5.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                        .clickable { ScriptHost.openInput(n) }.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("✎", color = palette.accent, fontSize = 14.sp)
                    Text(
                        if (empty) tr(n.hint).ifEmpty { tr("Tap to type") } else n.value,
                        color = if (empty) palette.muted else palette.onLetter, fontFamily = font, fontSize = 14.sp,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        is UiNode.Toggle -> Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.letter)
                .clickable(enabled = n.action != null) { n.action?.let { onClick(it, !n.checked) } }
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(tr(n.text), color = palette.onLetter, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Switch(
                checked = n.checked, onCheckedChange = { v -> n.action?.let { onClick(it, v) } },
                colors = SwitchDefaults.colors(checkedTrackColor = palette.accent, checkedThumbColor = palette.onAccent)
            )
        }
        is UiNode.Slider -> {
            val range = n.min..maxOf(n.max, n.min + 0.001f)
            val fmt: (Float) -> String = { x -> if (n.step >= 1f || (n.max - n.min) >= 20f) x.roundToInt().toString() else "%.2f".format(java.util.Locale.US, x) }
            var v by remember(n.value) { mutableFloatStateOf(n.value) }
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (n.text.isNotEmpty()) {
                        Text(tr(n.text), Modifier.weight(1f), color = palette.onLetter, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    StepperValuePill(
                        title = n.text.ifEmpty { "Value" },
                        value = v,
                        range = range,
                        format = fmt,
                        explicitStep = n.step,
                        pillContainerColor = palette.accentSoft,
                        pillContentColor = palette.onAccentSoft,
                        stepContainerColor = palette.func,
                        stepContentColor = palette.onFunc,
                        allowManualInput = false,
                        onValueChange = { next ->
                            v = next
                            n.action?.let { onClick(it, next.toDouble()) }
                        }
                    )
                }
                Slider(
                    value = v.coerceIn(range.start, range.endInclusive),
                    onValueChange = { x -> v = if (n.step > 0f) (kotlin.math.round((x - n.min) / n.step) * n.step + n.min).coerceIn(n.min, n.max) else x },
                    onValueChangeFinished = { n.action?.let { onClick(it, v.toDouble()) } },
                    valueRange = range,
                    colors = SliderDefaults.colors(thumbColor = palette.accent, activeTrackColor = palette.accent)
                )
            }
        }
        is UiNode.Progress -> {
            val p = n.value
            if (p == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth(), color = palette.accent, trackColor = palette.letter)
            else LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = palette.accent, trackColor = palette.letter)
        }
        is UiNode.Divider -> HorizontalDivider(color = palette.muted.copy(alpha = 0.3f))
        is UiNode.Box -> {
            val shape = RoundedCornerShape(n.radius.dp)
            Column(
                Modifier.fillMaxWidth().clip(shape).background(n.color?.let { Color(it) } ?: palette.letter)
                    .then(if (n.border != null) Modifier.border(1.5.dp, Color(n.border), shape) else Modifier)
                    .clickable(enabled = n.action != null) { n.action?.let { onClick(it, n.value) } }
                    .padding(n.padding.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (c in n.children) ScriptNode(c, palette, font, onClick)
            }
        }
        is UiNode.Tabs -> Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (item in n.items) {
                val sel = item.value == n.selected || item.text == n.selected?.toString()
                Row(
                    Modifier.clip(CircleShape).background(if (sel) palette.accent else palette.func)
                        .clickable(enabled = n.action != null) { n.action?.let { onClick(it, item.value) } }
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val fg = if (sel) palette.onAccent else palette.onFunc
                    if (item.icon.isNotEmpty()) SpecIcon(item.icon, fg, 16.dp)
                    if (item.text.isNotEmpty()) Text(tr(item.text), color = fg, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
        is UiNode.Canvas -> {
            val dens = LocalDensity.current.density
            ScriptCanvas(n.items,
                Modifier.fillMaxWidth().height(n.height.dp).clip(RoundedCornerShape(16.dp))
                    .then(
                        if (n.action != null) Modifier.pointerInput(n.action) {
                            detectTapGestures { p -> onClick(n.action, mapOf("x" to (p.x / dens).toDouble(), "y" to (p.y / dens).toDouble())) }
                        } else Modifier
                    )
            )
        }
        is UiNode.Scroll -> {
            val sized = if (n.height > 0f) Modifier.heightIn(max = n.height.dp) else Modifier
            if (n.horizontal) Row(
                Modifier.fillMaxWidth().then(sized).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (c in n.children) ScriptNode(c, palette, font, onClick)
            } else Column(
                Modifier.fillMaxWidth().then(sized).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (c in n.children) ScriptNode(c, palette, font, onClick)
            }
        }
        is UiNode.Row -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in n.children) ScriptNode(c, palette, font, onClick)
        }
        is UiNode.Column -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in n.children) ScriptNode(c, palette, font, onClick)
        }
        is UiNode.Grid -> if (n.columns > 0) {
            // фиксированное число колонок: ширина ячейки считается от ширины панели, а не от dpi
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in n.items.chunked(n.columns)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (item in row) {
                            ScriptGridItem(item, n, palette, font, onClick, Modifier.weight(1f))
                        }
                        repeat(n.columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        } else FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (item in n.items) {
                ScriptGridItem(item, n, palette, font, onClick, Modifier.widthIn(min = n.minWidth.dp))
            }
        }
        is UiNode.Spacer -> Spacer(Modifier.height(n.size.dp))
        is UiNode.Image -> {
            val img = remember(n.src) { IconStore.decodeDataUri(n.src) }
            if (img != null) Image(
                img, null,
                Modifier.size(n.size.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = n.action != null) { n.action?.let { onClick(it, n.value) } }
            )
        }
        is UiNode.Error -> Text("⚠ ${n.message}", color = palette.accent, fontFamily = font, fontSize = 13.sp)
    }
}

/** Ячейка сетки мода: одинаковая ширина в режиме фиксированных колонок, иначе — по minWidth. */
@Composable
private fun ScriptGridItem(
    item: GridItem,
    grid: UiNode.Grid,
    palette: KeyPalette,
    font: FontFamily,
    onClick: (ScriptCall, Any?) -> Unit,
    modifier: Modifier
) {
    Row(
        modifier.height(grid.height.dp).clip(RoundedCornerShape(14.dp))
            .background(palette.letter.copy(alpha = palette.letter.alpha * 0.7f))
            .clickable(enabled = grid.action != null) { grid.action?.let { onClick(it, item.value) } }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
    ) {
        if (item.icon.isNotEmpty()) SpecIcon(item.icon, palette.onLetter, 20.dp)
        if (item.text.isNotEmpty()) Text(
            tr(item.text), color = palette.onLetter, fontFamily = font,
            fontSize = if (item.text.length <= 2) 22.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

/** Поле ввода мода над клавиатурой: заголовок, набранный текст, ← закрыть, ✓ отправить. */
@Composable
internal fun ScriptInputBar(actions: KeyboardActions, palette: KeyPalette, font: FontFamily) {
    val text = ScriptHost.promptText
    val title = ScriptHost.promptTitle
    Row(
        Modifier.fillMaxWidth().panelSurface(palette).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(palette.func).clickable { actions.scriptPromptDone(false) },
            contentAlignment = Alignment.Center
        ) { Text("←", color = palette.onFunc, fontFamily = font, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp) }
        Column(Modifier.weight(1f)) {
            if (title.isNotEmpty()) Text(tr(title), color = palette.accent, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
            Text(
                if (text.isEmpty()) tr(ScriptHost.promptHint).ifEmpty { tr("Type text") } else text + "▏",
                color = if (text.isEmpty()) palette.muted else palette.onLetter,
                fontFamily = font, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(palette.accent).clickable { actions.scriptPromptDone(true) },
            contentAlignment = Alignment.Center
        ) { Text("✓", color = palette.onAccent, fontFamily = font, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp) }
    }
}

/**
 * Панель ИИ над клавиатурой (как инструменты письма Gboard в PixelBoard): исправить, тон, короче, эмодзи, дописать
 * и своё указание. Работает с выделением или со всем текстом поля; последнюю правку можно отменить.
 */
@Composable
internal fun AiWriteBar(state: KeyboardState, actions: KeyboardActions, palette: KeyPalette, font: FontFamily) {
    if (state.panel == ActivePanel.AI_PROMPT) {
        val prompt = state.aiPrompt
        Row(
            Modifier.fillMaxWidth().panelSurface(palette).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(palette.func).clickable { actions.togglePanel(ActivePanel.AI_WRITE) },
                contentAlignment = Alignment.Center
            ) { Text("←", color = palette.onFunc, fontFamily = font, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp) }
            Text(
                if (prompt.isEmpty()) tr("What to do? E.g. \"reply politely\", \"translate to English\"") else prompt,
                color = if (prompt.isEmpty()) palette.muted else palette.onLetter,
                fontFamily = font, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val ready = prompt.isNotBlank()
            val bg by animateColorAsState(if (ready) palette.accent else palette.func, label = "aiSend")
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(bg).clickable(enabled = ready) { actions.aiTool("send") },
                contentAlignment = Alignment.Center
            ) { Text("↑", color = if (ready) palette.onAccent else palette.muted, fontFamily = font, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp) }
        }
        return
    }
    Row(
        Modifier.fillMaxWidth().panelSurface(palette).horizontalScroll(rememberScrollState()).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(state.aiCanUndo, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            AiChip("↶", tr("Undo"), false, true, palette, font) { actions.aiTool("undo") }
        }
        AnimatedVisibility(state.aiCanRetry && !state.aiBusy, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            AiChip("↻", tr("Retry"), false, true, palette, font) { actions.aiTool("retry") }
        }
        if (state.aiStatusMessage.isNotBlank() && !state.aiBusy) {
            Text(
                state.aiStatusMessage,
                color = palette.muted,
                fontFamily = font,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp).widthIn(max = 180.dp)
            )
        }
        for (task in AiTask.TOOLS) {
            AiChip(task.icon, tr(task.title), state.aiTask == task.id, task == AiTask.PROOFREAD, palette, font) { actions.aiTool(task.id) }
        }
        AiChip(AiTask.CUSTOM.icon, tr(AiTask.CUSTOM.title), false, false, palette, font) { actions.aiTool("prompt") }
    }
}

@Composable
private fun AiChip(icon: String, title: String, busy: Boolean, accent: Boolean, palette: KeyPalette, font: FontFamily, onClick: () -> Unit) {
    // кнопка, над которой думает ИИ, мягко «дышит»
    val pulse = if (busy) {
        rememberInfiniteTransition(label = "aiChip").animateFloat(0.55f, 1f, infiniteRepeatable(tween(520), RepeatMode.Reverse), label = "aiChipA").value
    } else 1f
    val bg = if (accent || busy) palette.accent else palette.func
    val fg = if (accent || busy) palette.onAccent else palette.onFunc
    Row(
        Modifier.clip(CircleShape).background(bg.copy(alpha = bg.alpha * pulse)).clickable(enabled = !busy, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(icon, fontSize = 14.sp, color = fg)
        Text(if (busy) tr("AI is thinking…") else title, color = fg, fontFamily = font, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, maxLines = 1)
    }
}
