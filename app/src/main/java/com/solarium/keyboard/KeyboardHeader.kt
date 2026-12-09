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
import kotlinx.coroutines.withTimeoutOrNull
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
// TOP BAR: SUGGESTIONS, AUTOFILL, TOOLBAR
// ============================================================================

/** What is currently in the bar above the keyboard. */
internal enum class HeaderMode { TOOLS, CANDIDATES, INLINE, OFFER, CALCULATION, SUGGESTIONS, EMOJI_SEARCH }

@Composable
internal fun HeaderBar(
    state: KeyboardState,
    actions: KeyboardActions,
    settings: KeyboardSettings,
    palette: KeyPalette,
    font: FontFamily,
    spec: WavySpec
) {
    val panel = state.panel
    val candidates = state.candidates
    val showCandidates = candidates.isNotEmpty() && panel == ActivePanel.KEYBOARD && !state.toolbarOpen
    // passwords and logins from the autofill service — until anything is typed; then they yield to word suggestions
    val inline = state.inlineSuggestions.takeIf {
        it.isNotEmpty() && panel == ActivePanel.KEYBOARD && !state.toolbarOpen && !showCandidates &&
            state.suggestions.none { c -> !c.isEmpty && !c.isUndo && c.isKeepExact && c.isPrimary }
    }
    val visibleOffer = state.clipOffer.takeIf {
        panel == ActivePanel.KEYBOARD && !settings.incognito &&
            (state.clipOfferSecret || settings.clipboardHistory && !state.passwordField)
    }
    val compactOffer = visibleOffer != null && state.clipOfferCollapsed &&
        !state.clipOfferSecret && settings.clipboardCompactOffer in setOf("LEFT", "RIGHT") && !state.toolbarOpen
    val showCalculation = panel == ActivePanel.KEYBOARD && !state.toolbarOpen &&
        settings.inlineCalculator && state.calculation != null
    val offer = visibleOffer.takeIf {
        !compactOffer &&
        (settings.clipboardOfferPosition == "SUGGESTIONS" || state.clipOfferSecret || it?.let(ClipImages::isImage) == true) &&
            inline == null && !state.toolbarOpen && !showCandidates && !showCalculation
    }
    if (visibleOffer != null && offer == null && !compactOffer && settings.clipboardOfferPosition != "SUGGESTIONS") {
        ClipOfferStrip(visibleOffer, actions, palette, font, secret = state.clipOfferSecret)
    }
    // an empty field — the functions menu instead of suggestions
    // in the translator — suggestions for the word being typed there
    val translating = panel == ActivePanel.TRANSLATE && settings.showSuggestions
    val tools = !state.emojiSearchActive && !showCandidates && offer == null && inline == null &&
        (state.toolbarOpen || (!translating && (panel != ActivePanel.KEYBOARD || !settings.showSuggestions || (state.fieldEmpty && !state.toolsDismissed && !settings.pinnedTools))))
    val headerH = (if (settings.landscape) settings.headerHeightDp - 8f else settings.headerHeightDp).dp
    val button = headerH - 2.dp
    val skinButtons = LocalSkin.current?.buttons
    val btnFg = skinButtons?.let { it.text ?: palette.onFunc } ?: palette.onAccent
    val headerButton: @Composable (() -> Unit, (() -> Unit)?, @Composable BoxScope.() -> Unit) -> Unit = { onClick, onLong, content ->
        if (skinButtons != null) SkinButton(skinButtons, palette, button, onClick, onLong, content)
        else CookieButton(spec, palette.accent, button, onClick, onLong, content)
    }
    val context = LocalContext.current
    val isEmojiSearch = state.emojiSearchActive && panel == ActivePanel.KEYBOARD
    val wordsShown = panel == ActivePanel.KEYBOARD && !tools && !showCandidates && inline == null && offer == null &&
        state.suggestions.any { !it.isEmpty }
    val sideHidden = (settings.suggestionsFullWidth && wordsShown) || isEmojiSearch
    Row(
        modifier = Modifier.fillMaxWidth().height(headerH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (sideHidden) 0.dp else 6.dp)
    ) {
        // the functions panel button can be removed; “back” in the panels always stays
        if ((panel != ActivePanel.KEYBOARD || settings.toolsButton) && !sideHidden) headerButton({ actions.headerMenu() }, {
            // press and hold on the keyboard: by the setting — the functions panel as a row above the suggestions, or the editing panel
            if (panel == ActivePanel.KEYBOARD) {
                if (settings.toolsLongPress == "EDIT_BAR") KeyboardPrefs.edit(context) { putBoolean("edit_bar", !settings.editBar) }
                else KeyboardPrefs.edit(context) { putBoolean("pinned_tools", !settings.pinnedTools) }
            }
        }) {
            if (panel != ActivePanel.KEYBOARD) {
                SlotIcon("back", btnFg, 22.dp) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = btnFg, modifier = Modifier.size(22.dp)) }
            } else {
                SlotIcon("menu", btnFg, 22.dp) { GlyphIcon(Glyph.GRID, btnFg, 22.dp) }
            }
        }
        if (compactOffer && settings.clipboardCompactOffer == "LEFT") CompactClipOffer(actions, palette, button)
        val hideOnSwipe = settings.swipeDownHide && panel == ActivePanel.KEYBOARD
        val cActionsHide by rememberUpdatedState(actions)
        Box(
            Modifier.weight(1f).fillMaxHeight().then(
                if (!hideOnSwipe) Modifier else Modifier.pointerInput(Unit) {
                    // a swipe down hides the keyboard; events are not consumed — suggestions and their scrolling work as before
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val threshold = 28.dp.toPx()
                        var fired = false
                        while (!fired) {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) break
                            val dy = ch.position.y - down.position.y
                            val dx = kotlin.math.abs(ch.position.x - down.position.x)
                            if (dy > threshold && dy > dx * 1.5f) {
                                fired = true
                                cActionsHide.hideKeyboard()
                            } else if (dx > threshold * 1.5f) break
                        }
                    }
                }
            ),
            contentAlignment = Alignment.Center
        ) {
            val mode = when {
                state.emojiSearchActive && panel == ActivePanel.KEYBOARD -> HeaderMode.EMOJI_SEARCH
                showCalculation -> HeaderMode.CALCULATION
                tools -> HeaderMode.TOOLS
                showCandidates -> HeaderMode.CANDIDATES
                inline != null -> HeaderMode.INLINE
                offer != null -> HeaderMode.OFFER
                else -> HeaderMode.SUGGESTIONS
            }
            // each state draws only its own content: previously the outgoing bar showed the same thing as the new
            // one during the transition — two copies flickered on top of each other
            val content: @Composable (HeaderMode) -> Unit = { m ->
                when (m) {
                    HeaderMode.EMOJI_SEARCH -> EmojiSearchBarInHeader(state, actions, palette, font, settings)
                    HeaderMode.TOOLS -> ToolbarPill(state, actions, settings, palette)
                    HeaderMode.CANDIDATES -> CandidateStrip(candidates, actions, palette, font)
                    HeaderMode.INLINE -> inline?.let { InlineSuggestionStrip(it) }
                    HeaderMode.OFFER -> offer?.let { ClipOfferStrip(it, actions, palette, font, secret = state.clipOfferSecret) }
                    HeaderMode.CALCULATION -> state.calculation?.let {
                        SuggestionStrip(listOf(SuggestionChipModel.EMPTY, it, SuggestionChipModel.EMPTY), actions, palette, font)
                    }
                    HeaderMode.SUGGESTIONS -> SuggestionStrip(state.suggestions, actions, palette, font)
                }
            }
            if (settings.panelAnimations && mode != HeaderMode.INLINE) {
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = {
                        // the window has only just appeared — without animation; otherwise a short fade-in
                        if (state.instantUi) EnterTransition.None togetherWith ExitTransition.None
                        else fadeIn(tween((120 / settings.panelAnimSpeed).roundToInt())) togetherWith
                            fadeOut(tween((70 / settings.panelAnimSpeed).roundToInt()))
                    },
                    label = "headerSwap"
                ) { m -> content(m) }
            } else content(mode)
        }
        if (compactOffer && settings.clipboardCompactOffer == "RIGHT") CompactClipOffer(actions, palette, button)
        if (settings.showMicButton && !sideHidden) {
            // the right button: the microphone or another action from the settings (“Right button”)
            val act = settings.micAction
            val onMic: () -> Unit = when (act) {
                "EMOJI" -> { { actions.togglePanel(ActivePanel.EMOJI) } }
                "CLIPBOARD" -> { { actions.togglePanel(ActivePanel.CLIPBOARD) } }
                "TRANSLATE" -> { { actions.togglePanel(ActivePanel.TRANSLATE) } }
                "GIF" -> { { actions.togglePanel(ActivePanel.GIF) } }
                "UNDO" -> { { actions.editKey("undo") } }
                "HIDE" -> { { actions.hideKeyboard() } }
                "LANG" -> { { actions.switchLanguage() } }
                else -> { { actions.togglePanel(ActivePanel.VOICE) } }
            }
            // press and hold — Rambler: unhurried dictation, the AI removes “er”, repeats and false starts (on the microphone);
            // for other actions, press and hold is ordinary voice input, so that it is not lost altogether
            val onRambler: () -> Unit = if (act == "VOICE") { { actions.rambler() } } else { { actions.togglePanel(ActivePanel.VOICE) } }
            val micIcon = when (act) {
                "EMOJI" -> Icons.Rounded.EmojiEmotions
                "CLIPBOARD" -> Icons.Rounded.ContentPaste
                "TRANSLATE" -> Icons.Rounded.Translate
                "GIF" -> Icons.Rounded.Gif
                "UNDO" -> Icons.AutoMirrored.Rounded.Undo
                "HIDE" -> Icons.Rounded.KeyboardHide
                "LANG" -> Icons.Rounded.Language
                else -> Icons.Rounded.Mic
            }
            val mic: @Composable BoxScope.() -> Unit = {
                when (act) {
                    "VOICE" -> SlotIcon("mic", btnFg, 22.dp) { Icon(micIcon, null, tint = btnFg, modifier = Modifier.size(22.dp)) }
                    "LANG" -> SlotIcon("globe", btnFg, 22.dp) { Icon(micIcon, null, tint = btnFg, modifier = Modifier.size(22.dp)) }
                    else -> Icon(micIcon, null, tint = btnFg, modifier = Modifier.size(22.dp))
                }
            }
            if (skinButtons != null) SkinButton(skinButtons, palette, button, onMic, onRambler, mic)
            else BubblyButton(palette.accent, button, onMic, onRambler, mic)
        }
    }
}

/** Round “bubbly” toolbar button (microphone): smooth circle without waves, springy squish with overshoot on press. */
@Composable
private fun BubblyButton(
    color: Color,
    size: Dp,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.82f else 1f,
        spring(dampingRatio = 0.35f, stiffness = 380f),
        label = "bubblyScale"
    )
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(color)
            .combinedClickable(interactionSource = interaction, indication = null, onLongClick = onLongClick, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content
    )
}

@Composable
private fun CompactClipOffer(actions: KeyboardActions, palette: KeyPalette, size: Dp) {    Box(
        Modifier.size(size).clip(CircleShape).background(palette.accentSoft)
            .combinedClickable(onClick = { actions.pasteClipOffer() }, onLongClick = { actions.dismissClipOffer() }),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.ContentPaste, tr("Paste from clipboard"), tint = palette.onAccentSoft, modifier = Modifier.size(20.dp))
    }
}


@Composable
internal fun SuggestionStrip(chips: List<SuggestionChipModel>, actions: KeyboardActions, palette: KeyPalette, font: FontFamily) {
    val skin = LocalSkin.current
    if (skin?.plainChips == true) {
        val plainFg = skin.chips?.text ?: palette.onLetter
        PlainSuggestionStrip(chips, actions, plainFg, font, skin.chips?.pressedText ?: plainFg)
        return
    }
    val chipStyle = skin?.chips
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in 0 until 3) {
            val chip = chips.getOrNull(i) ?: SuggestionChipModel.EMPTY
            val primary = i == 1
            val fg = chipStyle?.let { if (primary) it.pressedText ?: it.text else it.text } ?: if (primary) palette.onAccentSoft else palette.onFunc
            val interaction = remember { MutableInteractionSource() }
            val down by interaction.collectIsPressedAsState()
            val corner by animateDpAsState(if (down) 10.dp else 20.dp, spring(dampingRatio = 0.6f, stiffness = 800f), label = "chipCorner")
            val chipFill = chipStyle?.let { if (primary && it.pressedFill != null) it.copy(fill = it.pressedFill) else it }
            Box(
                modifier = Modifier
                    // a long word gets more room, its short neighbours — less
                    .weight((if (primary) 1.15f else 1f) * chipWeight(chip))
                    .height(40.dp)
                    .chipBackground(chipFill, if (primary) palette.accentSoft else palette.func, RoundedCornerShape(corner))
                    .combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = !chip.isEmpty,
                        // a long press — forget the learned word
                        onLongClick = { actions.forgetSuggestion(chip.commitWord) }
                    ) { actions.pickSuggestion(chip) }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                FitText(
                    text = if (chip.isEmpty) "…" else chip.displayText,
                    color = if (chip.isEmpty) fg.copy(alpha = 0.5f) else fg,
                    font = font,
                    maxSize = 15f,
                    weight = if (primary) FontWeight.ExtraBold else FontWeight.SemiBold
                )
            }
        }
    }
}

/**
 * Material You-style text enhancement: the keys are gently dimmed, in the centre there is a tonal pill
 * with a morphing indicator (like LoadingIndicator from Material 3 Expressive). When done — the indicator
 * changes to a tick, the pill lingers briefly and goes away.
 */
@Composable
internal fun BoxScope.AiGlowOverlay(busy: Boolean, done: Int, palette: KeyPalette, font: FontFamily?) {
    var doneShown by remember { mutableStateOf(false) }
    LaunchedEffect(done) {
        if (done == 0) return@LaunchedEffect
        doneShown = true
        delay(900)
        doneShown = false
    }
    val visible = busy || doneShown
    val scrim by animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) 250 else 400), label = "aiScrim")
    if (scrim > 0.001f) Box(Modifier.matchParentSize().background(palette.background.copy(alpha = 0.55f * scrim)))
    AnimatedVisibility(
        visible,
        Modifier.align(Alignment.Center),
        enter = fadeIn(tween(200)) + scaleIn(spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.8f),
        exit = fadeOut(tween(250)) + scaleOut(tween(250), targetScale = 0.92f)
    ) {
        Row(
            Modifier
                .shadow(6.dp, RoundedCornerShape(50), clip = false)
                .clip(RoundedCornerShape(50))
                .background(palette.accentSoft)
                .padding(start = 14.dp, end = 22.dp, top = 12.dp, bottom = 12.dp)
                .animateContentSize(spring(stiffness = Spring.StiffnessMedium)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Crossfade(doneShown && !busy, label = "aiState") { ok ->
                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                    if (ok) {
                        Box(Modifier.size(28.dp).clip(CircleShape).background(palette.accent), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Check, null, tint = palette.onAccent, modifier = Modifier.size(20.dp))
                        }
                    } else MorphIndicator(palette.accent, Modifier.size(30.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(
                tr(if (doneShown && !busy) "Done" else "Enhancing the text…"),
                color = palette.onAccentSoft, fontFamily = font, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1
            )
        }
    }
}

/** The M3 Expressive loading indicator: a shape that spins and morphs between MaterialShapes. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MorphIndicator(color: Color, modifier: Modifier) {
    LoadingIndicator(modifier = modifier, color = color)
}

/** Passwords and logins from the autofill service: the system draws the chips itself, we just lay them out. */
@Composable
internal fun InlineSuggestionStrip(views: List<android.view.View>) {
    // autofill suggestions are drawn by the system on a separate surface above the window: Compose clipping does not
    // apply to it, and while scrolling they ran into the menu and microphone buttons. So without scrolling:
    // only the ones that fit in full are shown, the rest are moved off screen
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    androidx.compose.ui.layout.Layout(
        content = {
            for (v in views) {
                key(v) {
                    androidx.compose.ui.viewinterop.AndroidView(
                        factory = { (v.parent as? android.view.ViewGroup)?.removeView(v); v },
                        modifier = Modifier.wrapContentSize()
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth().height(40.dp).clipToBounds()
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            var x = 0
            var hidden = false
            for (p in placeables) {
                val y = (constraints.maxHeight - p.height) / 2
                if (!hidden && x + p.width <= constraints.maxWidth) {
                    p.place(x, y)
                    x += p.width + gap
                } else {
                    hidden = true
                    p.place(OFFSCREEN_PX, y)
                }
            }
        }
    }
}

/** Where to move suggestions that did not fit: beyond any screen. */
private const val OFFSCREEN_PX = 100_000

/** Editing bar controls, ordered and hidden through the existing toolbar settings. */
@Composable
internal fun EditBar(state: KeyboardState, actions: KeyboardActions, settings: KeyboardSettings, palette: KeyPalette) {
    val tint = LocalSkin.current?.buttons?.text ?: palette.onFunc
    val controls = linkedMapOf(
        "home" to Icons.Rounded.FirstPage,
        "select_all" to Icons.Rounded.SelectAll,
        "up" to Icons.Rounded.KeyboardArrowUp,
        "left" to Icons.Rounded.KeyboardArrowLeft,
        "resize" to Icons.Rounded.CropFree,
        "right" to Icons.Rounded.KeyboardArrowRight,
        "down" to Icons.Rounded.KeyboardArrowDown,
        "cut" to Icons.Rounded.ContentCut,
        "copy" to Icons.Rounded.ContentCopy,
        "paste" to Icons.Rounded.ContentPaste,
        "undo" to Icons.AutoMirrored.Rounded.Undo,
        "redo" to Icons.AutoMirrored.Rounded.Redo,
        "end" to Icons.Rounded.LastPage
    )
    val order = remember(settings.editBarOrder, settings.editBarHidden) {
        (settings.editBarOrderList.filter { it in controls } + controls.keys.filter { it !in settings.editBarOrderList })
            .filter { it !in settings.editBarHiddenSet }
    }
    Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        order.forEach { id ->
            if (id == "resize") KeyboardHeightResizerButton(state, tint)
            else EditButton(controls.getValue(id), id, tint, palette, actions, repeat = id in setOf("up", "left", "right", "down"))
        }
    }
}

@Composable
private fun RowScope.EditButton(
    icon: ImageVector,
    id: String,
    tint: Color,
    palette: KeyPalette,
    actions: KeyboardActions,
    repeat: Boolean = false,
    selected: Boolean = false
) {
    val cActions by rememberUpdatedState(actions)
    var down by remember { mutableStateOf(false) }
    Box(
        Modifier.weight(1f).height(40.dp)
            .pointerInput(id, repeat) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    down = true
                    cActions.editKey(id)
                    try {
                        if (repeat) {
                            // press and hold the arrow — the cursor keeps moving, faster and faster
                            var delayMs = 380L
                            while (true) {
                                val up = withTimeoutOrNull(delayMs) { waitForUpOrCancellation() }
                                if (up != null) break
                                if (currentEvent.changes.none { it.pressed }) break
                                cActions.editKey(id)
                                delayMs = 60L
                            }
                        } else waitForUpOrCancellation()
                    } finally {
                        down = false
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(34.dp).clip(CircleShape)
                .background(if (selected) palette.accent else if (down) tint.copy(alpha = 0.14f) else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = if (selected) palette.onAccent else tint, modifier = Modifier.size(21.dp))
        }
    }
}

@Composable
private fun RowScope.KeyboardHeightResizerButton(
    state: KeyboardState,
    tint: Color
) {
    val active = state.keyboardResizeMode
    Box(
        Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp))
            .background(if (active) tint.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(
                onClickLabel = if (active) "Turn keyboard resize mode off" else "Turn keyboard resize mode on"
            ) { state.keyboardResizeMode = !state.keyboardResizeMode },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.Rounded.CropFree,
            if (active) "Resize mode on" else "Resize keyboard",
            tint = tint,
            modifier = Modifier.size(21.dp)
        )
    }
}

/** Just copied: a tap pastes it, ✕ dismisses. Like in Gboard. */
@Composable
internal fun ClipOfferStrip(entry: String, actions: KeyboardActions, palette: KeyPalette, font: FontFamily, secret: Boolean = false) {
    val image = !secret && ClipImages.isImage(entry)
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(19.dp)).background(palette.accentSoft)
                .clickable { actions.pasteClipOffer() }.padding(start = 6.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (image) {
                ClipThumb(entry, Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)), palette.func, maxPx = 96)
            } else {
                Box(Modifier.size(28.dp).clip(CircleShape).background(palette.accent), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.ContentPaste, null, tint = palette.onAccent, modifier = Modifier.size(16.dp))
                }
            }
            Text(
                if (image) tr("Paste image") else if (secret) tr("Paste password") + "  ••••••••" else entry.replace('\n', ' '),
                color = palette.onAccentSoft, fontFamily = font, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier.size(34.dp).clip(CircleShape).clickable { actions.dismissClipOffer() },
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Rounded.Close, tr("Dismiss"), tint = palette.onFunc.copy(alpha = 0.7f), modifier = Modifier.size(18.dp)) }
    }
}

/** Suggestions like in Gboard and iOS: three words with thin separators, the main one bold in the centre. */
@Composable
internal fun PlainSuggestionStrip(chips: List<SuggestionChipModel>, actions: KeyboardActions, fg: Color, font: FontFamily, primaryFg: Color = fg) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 3) {
            val chip = chips.getOrNull(i) ?: SuggestionChipModel.EMPTY
            val primary = i == 1
            if (i > 0) Box(Modifier.width(1.dp).height(20.dp).background(fg.copy(alpha = 0.18f)))
            val interaction = remember { MutableInteractionSource() }
            val down by interaction.collectIsPressedAsState()
            Box(
                modifier = Modifier
                    .weight(chipWeight(chip))
                    .fillMaxHeight()
                    .padding(vertical = 2.dp)
                    .clip(CircleShape)
                    .background(if (down) fg.copy(alpha = 0.1f) else Color.Transparent)
                    .combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = !chip.isEmpty,
                        onLongClick = { actions.forgetSuggestion(chip.commitWord) }
                    ) { actions.pickSuggestion(chip) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                if (!chip.isEmpty) {
                    FitText(
                        text = chip.displayText,
                        color = if (primary) primaryFg else fg.copy(alpha = 0.82f),
                        font = font,
                        maxSize = 16f,
                        weight = if (primary) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

/** Chinese and Japanese input candidates: a scrollable strip, the first candidate is the main one (space will insert it). */
@Composable
internal fun CandidateStrip(candidates: List<String>, actions: KeyboardActions, palette: KeyPalette, font: FontFamily) {
    val listState = rememberLazyListState()
    val plain = LocalSkin.current?.plainChips == true
    LaunchedEffect(candidates) { listState.scrollToItem(0) }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth().height(40.dp).clip(CircleShape).background(if (plain) Color.Transparent else palette.func),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(horizontal = 4.dp)
    ) {
        itemsIndexed(candidates) { i, c ->
            val first = i == 0
            Box(
                Modifier.height(34.dp).clip(RoundedCornerShape(17.dp))
                    .background(if (first) palette.accentSoft else Color.Transparent)
                    .combinedClickable(onLongClick = { actions.forgetSuggestion(c) }) { actions.pickCandidate(i) }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    c, color = if (first) palette.onAccentSoft else palette.onFunc, fontFamily = font,
                    fontSize = 18.sp, fontWeight = if (first) FontWeight.ExtraBold else FontWeight.SemiBold, maxLines = 1
                )
            }
        }
    }
}

/** A toolbar button: built-in, a plugin's pinned action or a script button. */
@Immutable
data class ToolDef(val id: String, val title: String, val slot: String?, val icon: ImageVector?, val spec: String?)

object Toolbar {
    /** All the buttons in the default order. Reads the plugins' state — call from a composition or the main thread. */
    fun catalog(): List<ToolDef> = buildList {
        add(ToolDef("plugins", tr("Plugins"), "plugins", Icons.Rounded.Extension, null))
        for (p in PluginRepository.active) {
            p.actions.forEachIndexed { i, a ->
                if (a.pinned) add(ToolDef("pin:${p.id}#$i", tr(a.title), if (a.icon == "@layout_swap") "layout_swap" else null, null, a.icon))
            }
        }
        for (b in ScriptHost.buttons) if (b.toolbar) add(ToolDef("btn:${b.pluginId}:${b.id}", tr(b.title), null, null, b.icon))
        add(ToolDef("translate", tr("Translator"), "translate", Icons.Rounded.Translate, null))
        add(ToolDef("ai_fix", tr("Fix text"), "ai_fix", Icons.Rounded.AutoFixHigh, null))
        add(ToolDef("gif", "GIF", "gif", Icons.Rounded.GifBox, null))
        add(ToolDef("clipboard", tr("Clipboard"), "clipboard", Icons.Rounded.ContentPaste, null))
        add(ToolDef("emoji", tr("Emoji"), "emoji", Icons.Rounded.EmojiEmotions, null))
        add(ToolDef("one_handed", tr("One hand"), "one_handed", Icons.Rounded.SwapHoriz, null))
        add(ToolDef("floating", tr("Floating keyboard"), null, Icons.Rounded.PictureInPictureAlt, null))
        add(ToolDef("incognito", tr("Incognito"), "incognito", Icons.Rounded.VisibilityOff, null))
        add(ToolDef("settings", tr("Settings"), "settings", Icons.Rounded.Settings, null))
        add(ToolDef("hide", tr("Hide keyboard"), "hide", Icons.Rounded.KeyboardHide, null))
    }

    /** The stored order; new buttons are placed next to their default neighbours. */
    fun arrange(available: List<String>, order: List<String>, hidden: Set<String>, includeHidden: Boolean = false): List<String> {
        val result = ArrayList<String>()
        for (id in order) if (id in available && id !in result) result += id
        available.forEachIndexed { i, id ->
            if (id in result) return@forEachIndexed
            val prev = available.subList(0, i).lastOrNull { it in result }
            result.add(if (prev == null) 0 else result.indexOf(prev) + 1, id)
        }
        return if (includeHidden) result else result.filter { it !in hidden }
    }

    /** The visible buttons in the new order; hidden ones keep their places at the end of the list. */
    fun save(context: Context, visible: List<String>, hidden: Set<String>) {
        val all = visible + catalog().map { it.id }.filter { it in hidden && it !in visible }
        KeyboardPrefs.edit(context) { putString("toolbar_order", all.joinToString(",")) }
    }

    fun setHidden(context: Context, hidden: Set<String>) =
        KeyboardPrefs.edit(context) { putString("toolbar_hidden", hidden.joinToString(",")) }
}

/** A long press on a button and dragging changes the order; the order is also configured in the settings. */
@Composable
internal fun ToolbarPill(state: KeyboardState, actions: KeyboardActions, settings: KeyboardSettings, palette: KeyPalette) {
    val context = LocalContext.current
    val chipStyle = LocalSkin.current?.chips
    val fg = chipStyle?.text ?: palette.onFunc
    val catalog = Toolbar.catalog()
    val byId = remember(catalog) { catalog.associateBy { it.id } }
    val toolbarLayout = PluginRepository.toolbarArranger?.toolbarLayout
    val ids = remember(catalog, settings.toolbarOrder, settings.toolbarHidden, toolbarLayout) {
        val available = catalog.map { it.id }
        val hidden = settings.toolbarHiddenSet
        toolbarLayout?.arrange(available, settings.toolbarOrderList, hidden)
            ?: Toolbar.arrange(available, settings.toolbarOrderList, hidden)
    }
    var order by remember(ids) { mutableStateOf(ids) }
    var dragging by remember(ids, toolbarLayout) { mutableStateOf<String?>(null) }
    var dragDx by remember(ids, toolbarLayout) { mutableFloatStateOf(0f) }
    // shifts of neighbours when slots change: id → the offset in px from which the button smoothly travels to its place
    val nudges = remember { mutableMapOf<String, Float>() }
    var nudgeGen by remember { mutableStateOf(0) }
    // the smooth travel of the lifted button into its slot after release: id → the remaining offset in px
    var settleTo by remember { mutableStateOf<Pair<String, Float>?>(null) }
    // a release after a long press/drag does not count as a tap
    var dragEndedAt by remember { mutableLongStateOf(0L) }
    val step = with(LocalDensity.current) { 42.dp.toPx() }
    val hidden = settings.toolbarHiddenSet

    fun click(id: String) {
        if (dragging != null || SystemClock.uptimeMillis() - dragEndedAt < 400L) return
        when {
            id == "plugins" -> actions.togglePanel(ActivePanel.PLUGINS)
            id == "translate" -> actions.togglePanel(ActivePanel.TRANSLATE)
            id == "ai_fix" -> actions.togglePanel(ActivePanel.AI_WRITE)
            id == "gif" -> actions.togglePanel(ActivePanel.GIF)
            id == "clipboard" -> actions.togglePanel(ActivePanel.CLIPBOARD)
            id == "emoji" -> actions.togglePanel(ActivePanel.EMOJI)
            id == "one_handed" -> KeyboardPrefs.edit(context) { putString("one_handed", if (settings.oneHanded == "OFF") "RIGHT" else "OFF") }
            id == "floating" -> KeyboardPrefs.edit(context) { putBoolean("floating_keyboard", !settings.floating) }
            id == "incognito" -> {
                KeyboardPrefs.edit(context) { putBoolean("incognito", !settings.incognito) }
                Toast.makeText(context, tr(if (settings.incognito) "Incognito is off" else "Incognito: words and the clipboard are not remembered"), Toast.LENGTH_SHORT).show()
            }
            id == "settings" -> actions.openSettings()
            id == "hide" -> actions.hideKeyboard()
            id.startsWith("pin:") -> {
                val rest = id.removePrefix("pin:")
                actions.runPluginAction(rest.substringBeforeLast('#'), rest.substringAfterLast('#').toIntOrNull() ?: return)
            }
            id.startsWith("btn:") -> {
                val rest = id.removePrefix("btn:")
                actions.runScriptButton(rest.substringBefore(':'), rest.substringAfter(':'))
            }
        }
    }

    val gapPx = with(LocalDensity.current) { 2.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxWidth().height(44.dp).chipBackground(chipStyle, palette.func, CircleShape)) {
        val minWidth = maxWidth
        Row(
                // few buttons — they sit centred; many — the row scrolls
                modifier = Modifier.fillMaxHeight().horizontalScroll(rememberScrollState()).widthIn(min = minWidth).padding(horizontal = 4.dp)
                    .pointerInput(ids, toolbarLayout) {
                        if (toolbarLayout != null) return@pointerInput
                        // rearranging starts right away: a short hold (200 ms) lifts the button instead of a long press.
                        // Movement before the hold — scrolling the row, we leave it alone
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val dragStarted = withTimeoutOrNull(200L) {
                                while (true) {
                                    val e = awaitPointerEvent()
                                    if (e.changes.none { it.pressed }) return@withTimeoutOrNull false
                                    // the finger moved or scrolling took the event — this is not a rearrangement but a row scroll
                                    val change = e.changes.firstOrNull { it.id == down.id } ?: continue
                                    if (change.isConsumed || change.positionChange() != Offset.Zero) return@withTimeoutOrNull false
                                }
                                @Suppress("UNREACHABLE_CODE") false
                            } ?: true
                            if (!dragStarted) return@awaitEachGesture
                            // lifting the button: as in the old onDragStart
                            val used = order.size * step - gapPx
                            val offset = max(0f, (size.width - used) / 2f)
                            val i = ((down.position.x - offset) / step).toInt()
                            dragging = order.getOrNull(i) ?: return@awaitEachGesture
                            dragDx = 0f
                            nudges.clear()
                            settleTo = null
                            actions.keyTick()
                            try {
                                while (true) {
                                    val e = awaitPointerEvent()
                                    val change = e.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    val amount = change.positionChange()
                            change.consume()
                            val id = dragging ?: break
                            dragDx += amount.x
                            val cur = order.indexOf(id)
                            if (dragDx > step / 2f && cur in 0 until order.lastIndex) {
                                val neighbour = order[cur + 1]
                                order = order.toMutableList().also { java.util.Collections.swap(it, cur, cur + 1) }
                                dragDx -= step
                                // the neighbour moved to the slot on the left: starts from its old position and travels there smoothly
                                nudges[neighbour] = step
                                nudgeGen++
                                actions.keyTick()
                            } else if (dragDx < -step / 2f && cur > 0) {
                                val neighbour = order[cur - 1]
                                order = order.toMutableList().also { java.util.Collections.swap(it, cur, cur - 1) }
                                dragDx += step
                                // the neighbour moved to the slot on the right: starts from its old position and travels there smoothly
                                nudges[neighbour] = -step
                                nudgeGen++
                                actions.keyTick()
                            }
                        }
                    } finally {
                        if (dragging != null) {
                            Toolbar.save(context, order, hidden)
                            // the lifted button does not teleport into its slot but travels there smoothly
                            settleTo = dragging?.let { it to dragDx }
                        }
                        dragging = null
                        dragDx = 0f
                        dragEndedAt = SystemClock.uptimeMillis()
                    }
                }
            },
        horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (id in order) {
            val def = byId[id] ?: continue
            key(id) {
                val selected = when (id) {
                    "plugins" -> state.panel == ActivePanel.PLUGINS
                    "translate" -> state.panel == ActivePanel.TRANSLATE
                    "ai_fix" -> state.aiBusy || state.panel == ActivePanel.AI_WRITE || state.panel == ActivePanel.AI_PROMPT
                    "gif" -> state.panel == ActivePanel.GIF || state.panel == ActivePanel.GIF_SEARCH
                    "clipboard" -> state.panel == ActivePanel.CLIPBOARD
                    "emoji" -> state.panel == ActivePanel.EMOJI || state.panel == ActivePanel.EMOJI_SEARCH
                    "one_handed" -> settings.oneHanded != "OFF"
                    "floating" -> settings.floating
                    "incognito" -> settings.incognito
                    else -> false
                }
                val isDrag = dragging == id
                // the lift: a slight enlargement and a growing shadow, springy, at the moment the long press fires
                val lift by animateFloatAsState(
                    if (isDrag) 1f else 0f,
                    spring(dampingRatio = 0.6f, stiffness = 500f),
                    label = "toolLift"
                )
                val shiftX = remember(id) { Animatable(0f) }
                // neighbours give up their slot smoothly as the dragged button crosses their middle
                LaunchedEffect(nudgeGen) {
                    val nudge = nudges[id] ?: return@LaunchedEffect
                    shiftX.snapTo(nudge)
                    shiftX.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 500f))
                }
                // after release the lifted button travels to its slot under a spring
                val settleDx = settleTo?.takeIf { it.first == id }?.second ?: 0f
                LaunchedEffect(settleDx, isDrag) {
                    when {
                        isDrag -> shiftX.snapTo(0f)
                        settleDx != 0f -> {
                            shiftX.snapTo(settleDx)
                            shiftX.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 400f))
                        }
                    }
                    if (!isDrag && settleTo?.first == id) settleTo = null
                }
                Box(
                    Modifier
                        .zIndex(if (isDrag) 1f else 0f)
                        .graphicsLayer {
                            // dragDx is read in the drawing phase: the finger leads the button without recomposing the row
                            translationX = (if (isDrag) dragDx else 0f) + shiftX.value
                            val s = 1f + 0.05f * lift
                            scaleX = s
                            scaleY = s
                            if (lift > 0.01f) {
                                shape = CircleShape
                                shadowElevation = 20f * lift
                            }
                        }
                ) {
                    ToolButton(def, selected || isDrag, palette, fg) { click(id) }
                }
            }
        }
    }
  }
}

@Composable
internal fun ToolButton(def: ToolDef, selected: Boolean, palette: KeyPalette, tint: Color, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) palette.onAccent else tint, tween(160), label = "toolFg")
    Box(
        modifier = Modifier.toolHighlight(selected, palette.accent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val slot = def.slot
        when {
            slot != null && def.icon != null -> SlotIcon(slot, color, 20.dp) { Icon(def.icon, def.title, tint = color, modifier = Modifier.size(20.dp)) }
            def.spec != null -> SpecIcon(def.spec, color, 20.dp)
            def.icon != null -> Icon(def.icon, def.title, tint = color, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun ToolIcon(icon: ImageVector, selected: Boolean, palette: KeyPalette, tint: Color = palette.onFunc, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) palette.onAccent else tint, tween(160), label = "toolFg")
    Box(
        modifier = Modifier.toolHighlight(selected, palette.accent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
    }
}

/**
 * The toolbar button 40×36 inside a 44 dp “pill”: the selected highlight is also a pill with a 4 dp inset, that is, it
 * follows the pill's rounding and does not stick out square at the edges. It appears with a spring from the centre, not in a jump.
 */
@Composable
private fun Modifier.toolHighlight(selected: Boolean, accent: Color): Modifier {
    val t by animateFloatAsState(if (selected) 1f else 0f, spring(dampingRatio = 0.55f, stiffness = 700f), label = "toolSel")
    return this
        .size(width = 40.dp, height = 36.dp)
        .clip(CircleShape)
        .drawBehind {
            if (t > 0.01f) {
                val s = 0.6f + 0.4f * t
                val w = size.width * s
                val h = size.height * s
                drawRoundRect(
                    accent.copy(alpha = accent.alpha * t.coerceIn(0f, 1f)),
                    topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                    size = Size(w, h), cornerRadius = CornerRadius(h / 2f)
                )
            }
        }
}

@Composable
internal fun ToolText(text: String, tint: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(width = 40.dp, height = 36.dp).clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = tint, fontSize = if (text.length > 2) 11.sp else 17.sp, maxLines = 1, fontWeight = FontWeight.Bold)
    }
}

/** The share of the suggestion's width: a long word (up to 1.8×) squeezes short ones so as not to be cut off. */
private fun chipWeight(chip: SuggestionChipModel): Float =
    if (chip.isEmpty) 0.8f else (chip.displayText.length / 7f).coerceIn(1f, 1.8f)

/**
 * The whole suggestion: if the word does not fit, the font shrinks smoothly (down to 10 sp), and only then — “…”.
 * Long suggestions used to be simply cut off.
 */
@Composable
private fun FitText(text: String, color: Color, font: FontFamily, maxSize: Float, weight: FontWeight) {
    androidx.compose.foundation.text.BasicText(
        text = text,
        style = androidx.compose.ui.text.TextStyle(color = color, fontFamily = font, fontWeight = weight, fontSize = maxSize.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = maxSize.sp, stepSize = 0.5.sp)
    )
}
