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
import androidx.compose.ui.graphics.vector.path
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

    // Micro-animation triggers for header Back/Menu and Mic buttons
    var backAnimTick by remember { mutableIntStateOf(0) }
    val backTx = remember { Animatable(0f) }
    val backScale = remember { Animatable(1f) }
    val backNudgePx = with(LocalDensity.current) { -4.dp.toPx() }
    LaunchedEffect(backAnimTick) {
        if (backAnimTick == 0) return@LaunchedEffect
        if (panel != ActivePanel.KEYBOARD) {
            backTx.animateTo(backNudgePx, tween(90, easing = FastOutSlowInEasing))
            backTx.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 520f))
        } else {
            backScale.animateTo(1.18f, tween(85, easing = FastOutSlowInEasing))
            backScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 520f))
        }
    }

    var micAnimTick by remember { mutableIntStateOf(0) }
    val micPulseScale = remember { Animatable(1f) }
    LaunchedEffect(micAnimTick) {
        if (micAnimTick == 0) return@LaunchedEffect
        micPulseScale.animateTo(1.22f, tween(95, easing = FastOutSlowInEasing))
        micPulseScale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 480f))
    }

    Row(
        modifier = Modifier.fillMaxWidth().height(headerH),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (sideHidden) 0.dp else 6.dp)
    ) {
        // the functions panel button can be removed; “back” in the panels always stays
        if ((panel != ActivePanel.KEYBOARD || settings.toolsButton) && !sideHidden) headerButton({
            backAnimTick++
            actions.headerMenu()
        }, {
            // press and hold on the keyboard: by the setting — the functions panel as a row above the suggestions, or the editing panel
            if (panel == ActivePanel.KEYBOARD) {
                if (settings.toolsLongPress == "EDIT_BAR") KeyboardPrefs.edit(context) { putBoolean("edit_bar", !settings.editBar) }
                else KeyboardPrefs.edit(context) { putBoolean("pinned_tools", !settings.pinnedTools) }
            }
        }) {
            Box(
                Modifier.graphicsLayer {
                    translationX = backTx.value
                    scaleX = backScale.value
                    scaleY = backScale.value
                },
                contentAlignment = Alignment.Center
            ) {
                if (panel != ActivePanel.KEYBOARD) {
                    SlotIcon("back", btnFg, 22.dp) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = btnFg, modifier = Modifier.size(22.dp)) }
                } else {
                    SlotIcon("menu", btnFg, 22.dp) { GlyphIcon(Glyph.GRID, btnFg, 22.dp) }
                }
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
                    HeaderMode.SUGGESTIONS -> SuggestionStrip(
                        state.suggestions,
                        actions,
                        palette,
                        font,
                        pendingAction = state.pendingSuggestionAction
                    )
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
            val micFeedbackState = rememberEditButtonFeedbackState("toolbar_mic", holdMs = 650L)
            val onMicRaw: () -> Unit = when (act) {
                "EMOJI" -> { { actions.togglePanel(ActivePanel.EMOJI) } }
                "CLIPBOARD" -> { { actions.togglePanel(ActivePanel.CLIPBOARD) } }
                "TRANSLATE" -> { { actions.togglePanel(ActivePanel.TRANSLATE) } }
                "GIF" -> { { actions.togglePanel(ActivePanel.GIF) } }
                "UNDO" -> { { actions.editKey("undo") } }
                "HIDE" -> { { actions.hideKeyboard() } }
                "LANG" -> { { actions.switchLanguage() } }
                else -> { { actions.togglePanel(ActivePanel.VOICE) } }
            }
            val onMic: () -> Unit = {
                micAnimTick++
                micFeedbackState.trigger()
                onMicRaw()
            }
            // press and hold — Rambler: unhurried dictation, the AI removes “er”, repeats and false starts (on the microphone);
            // for other actions, press and hold is ordinary voice input, so that it is not lost altogether
            val onRambler: () -> Unit = {
                micAnimTick++
                micFeedbackState.trigger()
                if (act == "VOICE") actions.rambler() else actions.togglePanel(ActivePanel.VOICE)
            }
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
                Box(
                    Modifier.graphicsLayer {
                        scaleX = micPulseScale.value
                        scaleY = micPulseScale.value
                    },
                    contentAlignment = Alignment.Center
                ) {
                    val isVoiceAct = act == "VOICE"
                    val isActive = micFeedbackState.isActive && isVoiceAct
                    val animMs = ActionFeedback.COPY_MORPH_ANIM_MS
                    AnimatedContent(
                        targetState = isActive,
                        transitionSpec = {
                            (fadeIn(tween(animMs, easing = FastOutSlowInEasing)) +
                                scaleIn(tween(animMs, easing = FastOutSlowInEasing), initialScale = 0.75f)) togetherWith
                                (fadeOut(tween(animMs, easing = FastOutSlowInEasing)) +
                                    scaleOut(tween(animMs, easing = FastOutSlowInEasing), targetScale = 0.75f))
                        },
                        contentAlignment = Alignment.Center,
                        label = "micToSoundwaveMorph"
                    ) { active ->
                        if (active) {
                            RhythmicSoundwaveIcon(color = btnFg, modifier = Modifier.size(22.dp))
                        } else {
                            when (act) {
                                "VOICE" -> SlotIcon("mic", btnFg, 22.dp) { Icon(micIcon, null, tint = btnFg, modifier = Modifier.size(22.dp)) }
                                "LANG" -> SlotIcon("globe", btnFg, 22.dp) { Icon(micIcon, null, tint = btnFg, modifier = Modifier.size(22.dp)) }
                                else -> Icon(micIcon, null, tint = btnFg, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }
            if (skinButtons != null) SkinButton(skinButtons, palette, button, onMic, onRambler, mic)
            else BubblyButton(palette.accent, button, onMic, onRambler, mic)
        }
    }
}

/** Rhythmic 3-bar animated soundwave / equalizer icon shown when voice / microphone action is tapped. */
@Composable
internal fun RhythmicSoundwaveIcon(
    color: Color,
    modifier: Modifier = Modifier,
    barWidth: Dp = 2.5.dp,
    gap: Dp = 3.dp
) {
    val transition = rememberInfiniteTransition(label = "soundwavePulse")
    val phase1 by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(220, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar1"
    )
    val phase2 by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(260, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar2"
    )
    val phase3 by transition.animateFloat(
        initialValue = 0.4f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bar3"
    )

    Canvas(modifier = modifier.size(22.dp)) {
        val w = barWidth.toPx()
        val g = gap.toPx()
        val totalW = 3 * w + 2 * g
        val startX = (size.width - totalW) / 2f
        val centerY = size.height / 2f
        val maxH = size.height * 0.75f

        val h1 = (maxH * phase1).coerceAtLeast(w)
        val h2 = (maxH * phase2).coerceAtLeast(w)
        val h3 = (maxH * phase3).coerceAtLeast(w)

        drawRoundRect(
            color = color,
            topLeft = Offset(startX, centerY - h1 / 2f),
            size = Size(w, h1),
            cornerRadius = CornerRadius(w / 2f, w / 2f)
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(startX + w + g, centerY - h2 / 2f),
            size = Size(w, h2),
            cornerRadius = CornerRadius(w / 2f, w / 2f)
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(startX + 2 * (w + g), centerY - h3 / 2f),
            size = Size(w, h3),
            cornerRadius = CornerRadius(w / 2f, w / 2f)
        )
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
internal fun SuggestionStrip(
    chips: List<SuggestionChipModel>,
    actions: KeyboardActions,
    palette: KeyPalette,
    font: FontFamily,
    pendingAction: SuggestionActionPrompt? = null
) {
    if (pendingAction != null) {
        SuggestionActionBar(pendingAction, actions, palette, font)
        return
    }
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
                        // Long press: open inline delete / save action bar
                        onLongClick = { actions.openSuggestionAction(chip) }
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

/** Inline confirmation/action bar shown when long-pressing a suggestion chip (Save / Remove / Cancel). */
@Composable
private fun SuggestionActionBar(
    prompt: SuggestionActionPrompt,
    actions: KeyboardActions,
    palette: KeyPalette,
    font: FontFamily
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().height(40.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (prompt.canSave) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.accentSoft)
                    .clickable { actions.saveSuggestionWord(prompt.word) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                FitText(
                    text = "+ ${tr("Save")} “${prompt.word}”",
                    color = palette.onAccentSoft,
                    font = font,
                    maxSize = 14f,
                    weight = FontWeight.Bold
                )
            }
        }
        if (prompt.canDelete) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(cs.errorContainer)
                    .clickable { actions.forgetSuggestion(prompt.word) }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                FitText(
                    text = "${tr("Delete")} “${prompt.word}”",
                    color = cs.onErrorContainer,
                    font = font,
                    maxSize = 14f,
                    weight = FontWeight.Bold
                )
            }
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(palette.func)
                .clickable { actions.dismissSuggestionAction() },
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Close, tr("Cancel"), tint = palette.onFunc, modifier = Modifier.size(18.dp))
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
    val context = LocalContext.current
    val tint = LocalSkin.current?.buttons?.text ?: palette.onFunc
    val controls = linkedMapOf(
        "home" to Icons.Rounded.FirstPage,
        "select_all" to Icons.Rounded.SelectAll,
        "deselect_all" to DeselectAllIcon,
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
    val initialOrder = remember(settings.editBarOrder, settings.editBarHidden) {
        (settings.editBarOrderList.filter { it in controls } + controls.keys.filter { it !in settings.editBarOrderList })
            .filter { it !in settings.editBarHiddenSet }
    }
    var order by remember(initialOrder) { mutableStateOf(initialOrder) }
    var dragging by remember(initialOrder) { mutableStateOf<String?>(null) }
    var dragDx by remember(initialOrder) { mutableFloatStateOf(0f) }
    val nudges = remember { mutableMapOf<String, Float>() }
    var nudgeGen by remember { mutableStateOf(0) }
    var settleTo by remember { mutableStateOf<Pair<String, Float>?>(null) }
    var dragEndedAt by remember { mutableLongStateOf(0L) }
    val density = LocalDensity.current

    BoxWithConstraints(Modifier.fillMaxWidth().height(40.dp)) {
        val totalWidth = maxWidth
        val stepPx = if (order.isNotEmpty()) with(density) { totalWidth.toPx() } / order.size else 1f

        Row(
            modifier = Modifier.fillMaxSize().pointerInput(initialOrder) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val dragStarted = withTimeoutOrNull(200L) {
                        while (true) {
                            val e = awaitPointerEvent()
                            if (e.changes.none { it.pressed }) return@withTimeoutOrNull false
                            val change = e.changes.firstOrNull { it.id == down.id } ?: continue
                            if (change.isConsumed || change.positionChange() != Offset.Zero) return@withTimeoutOrNull false
                        }
                        @Suppress("UNREACHABLE_CODE") false
                    } ?: true
                    if (!dragStarted) return@awaitEachGesture
                    val i = (down.position.x / stepPx).toInt().coerceIn(0, order.lastIndex)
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
                            if (dragDx > stepPx / 2f && cur in 0 until order.lastIndex) {
                                val neighbour = order[cur + 1]
                                order = order.toMutableList().also { java.util.Collections.swap(it, cur, cur + 1) }
                                dragDx -= stepPx
                                nudges[neighbour] = stepPx
                                nudgeGen++
                                actions.keyTick()
                            } else if (dragDx < -stepPx / 2f && cur > 0) {
                                val neighbour = order[cur - 1]
                                order = order.toMutableList().also { java.util.Collections.swap(it, cur, cur - 1) }
                                dragDx += stepPx
                                nudges[neighbour] = -stepPx
                                nudgeGen++
                                actions.keyTick()
                            }
                        }
                    } finally {
                        if (dragging != null) {
                            val all = order + controls.keys.filter { it !in order }
                            KeyboardPrefs.edit(context) { putString("edit_bar_order", all.joinToString(",")) }
                            settleTo = dragging?.let { it to dragDx }
                        }
                        dragging = null
                        dragDx = 0f
                        dragEndedAt = SystemClock.uptimeMillis()
                    }
                }
            },
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            order.forEach { id ->
                key(id) {
                    val isDrag = dragging == id
                    val lift by animateFloatAsState(
                        if (isDrag) 1f else 0f,
                        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                        label = "editBarLift"
                    )
                    val shiftX = remember(id) { Animatable(0f) }
                    LaunchedEffect(nudgeGen) {
                        val nudge = nudges[id] ?: return@LaunchedEffect
                        shiftX.snapTo(nudge)
                        shiftX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
                    }
                    val settleDx = settleTo?.takeIf { it.first == id }?.second ?: 0f
                    LaunchedEffect(settleDx, isDrag) {
                        when {
                            isDrag -> shiftX.snapTo(0f)
                            settleDx != 0f -> {
                                shiftX.snapTo(settleDx)
                                shiftX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
                            }
                        }
                        if (!isDrag && settleTo?.first == id) settleTo = null
                    }

                    Box(
                        Modifier.weight(1f).height(40.dp)
                            .zIndex(if (isDrag) 1f else 0f)
                            .graphicsLayer {
                                translationX = (if (isDrag) dragDx else 0f) + shiftX.value
                                val s = 1f + 0.12f * lift
                                scaleX = s
                                scaleY = s
                            }
                    ) {
                        if (id == "resize") KeyboardHeightResizerButton(state, tint)
                        else EditButton(controls.getValue(id), id, tint, palette, actions, repeat = id in setOf("up", "left", "right", "down"))
                    }
                }
            }
        }
    }
}

/**
 * Independent per-button copy-to-tick feedback controller.
 * Calling [trigger] switches [isCopied] to true and resets the countdown cleanly.
 */
@Stable
internal class CopyFeedbackState {
    var isCopied by mutableStateOf(false)
        private set
    internal var triggerCount by mutableIntStateOf(0)
        private set

    fun trigger() {
        isCopied = true
        triggerCount++
    }

    internal fun reset() {
        isCopied = false
    }
}

@Composable
internal fun rememberCopyFeedbackState(key: Any? = Unit): CopyFeedbackState {
    val state = remember(key) { CopyFeedbackState() }
    LaunchedEffect(state.triggerCount) {
        if (state.triggerCount == 0) return@LaunchedEffect
        delay(ActionFeedback.COPY_TICK_DURATION_MS)
        state.reset()
    }
    return state
}

/** Closed / snipped scissors vector icon for Cut confirmation morphing. */
internal val ClosedCutIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ClosedCut",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(6f, 19f)
            curveTo(4.34f, 19f, 3f, 17.66f, 3f, 16f)
            curveTo(3f, 14.34f, 4.34f, 13f, 6f, 13f)
            curveTo(7.17f, 13f, 8.18f, 13.67f, 8.68f, 14.64f)
            lineTo(10.5f, 12f)
            lineTo(8.68f, 9.36f)
            curveTo(8.18f, 10.33f, 7.17f, 11f, 6f, 11f)
            curveTo(4.34f, 11f, 3f, 9.66f, 3f, 8f)
            curveTo(3f, 6.34f, 4.34f, 5f, 6f, 5f)
            curveTo(7.48f, 5f, 8.74f, 6.07f, 8.95f, 7.5f)
            lineTo(19.5f, 11.4f)
            curveTo(19.9f, 11.6f, 20f, 12f, 20f, 12f)
            curveTo(20f, 12f, 19.9f, 12.4f, 19.5f, 12.6f)
            lineTo(8.95f, 16.5f)
            curveTo(8.74f, 17.93f, 7.48f, 19f, 6f, 19f)
            close()

            moveTo(6f, 7f)
            curveTo(5.45f, 7f, 5f, 7.45f, 5f, 8f)
            curveTo(5f, 8.55f, 5.45f, 9f, 6f, 9f)
            curveTo(6.55f, 9f, 7f, 8.55f, 7f, 8f)
            curveTo(7f, 7.45f, 6.55f, 7f, 6f, 7f)
            close()

            moveTo(6f, 15f)
            curveTo(5.45f, 15f, 5f, 15.45f, 5f, 16f)
            curveTo(5f, 16.55f, 5.45f, 17f, 6f, 17f)
            curveTo(6.55f, 17f, 7f, 16.55f, 7f, 16f)
            curveTo(7f, 15.45f, 6.55f, 15f, 6f, 15f)
            close()
        }
    }.build()
}

/** Clipboard Check vector icon for Paste confirmation morphing. */
internal val ClipboardCheckIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "ClipboardCheck",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(19f, 3f)
            lineTo(14.82f, 3f)
            curveTo(14.4f, 1.84f, 13.3f, 1f, 12f, 1f)
            curveTo(10.7f, 1f, 9.6f, 1.84f, 9.18f, 3f)
            lineTo(5f, 3f)
            curveTo(3.9f, 3f, 3f, 3.9f, 3f, 5f)
            lineTo(3f, 19f)
            curveTo(3f, 20.1f, 3.9f, 21f, 5f, 21f)
            lineTo(19f, 21f)
            curveTo(20.1f, 21f, 21f, 20.1f, 21f, 19f)
            lineTo(21f, 5f)
            curveTo(21f, 3.9f, 20.1f, 3f, 19f, 3f)
            close()

            moveTo(12f, 3f)
            curveTo(12.55f, 3f, 13f, 3.45f, 13f, 4f)
            curveTo(13f, 4.55f, 12.55f, 5f, 12f, 5f)
            curveTo(11.45f, 5f, 11f, 4.55f, 11f, 4f)
            curveTo(11f, 3.45f, 11.45f, 3f, 12f, 3f)
            close()

            moveTo(10f, 17f)
            lineTo(5.8f, 12.8f)
            lineTo(7.2f, 11.4f)
            lineTo(10f, 14.2f)
            lineTo(16.8f, 7.4f)
            lineTo(18.2f, 8.8f)
            lineTo(10f, 17f)
            close()
        }
    }.build()
}

/** Solid filled selection square vector icon for Select All confirmation morphing. */
internal val SolidSelectAllIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "SolidSelectAll",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 5f)
            curveTo(3f, 3.9f, 3.9f, 3f, 5f, 3f)
            lineTo(7f, 3f)
            lineTo(7f, 5f)
            lineTo(5f, 5f)
            lineTo(5f, 7f)
            lineTo(3f, 7f)
            close()

            moveTo(17f, 3f)
            lineTo(19f, 3f)
            curveTo(20.1f, 3f, 21f, 3.9f, 21f, 5f)
            lineTo(21f, 7f)
            lineTo(19f, 7f)
            lineTo(19f, 5f)
            lineTo(17f, 5f)
            close()

            moveTo(19f, 17f)
            lineTo(21f, 17f)
            lineTo(21f, 19f)
            curveTo(21f, 20.1f, 20.1f, 21f, 19f, 21f)
            lineTo(17f, 21f)
            lineTo(17f, 19f)
            lineTo(19f, 19f)
            close()

            moveTo(5f, 19f)
            lineTo(7f, 19f)
            lineTo(7f, 21f)
            lineTo(5f, 21f)
            curveTo(3.9f, 21f, 3f, 20.1f, 3f, 19f)
            lineTo(3f, 17f)
            lineTo(5f, 17f)
            close()

            moveTo(7.5f, 7.5f)
            lineTo(16.5f, 7.5f)
            lineTo(16.5f, 16.5f)
            lineTo(7.5f, 16.5f)
            close()
        }
    }.build()
}

/** Dashed selection frame with an inward cursor/uncheck mark for Deselect All. */
internal val DeselectAllIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "DeselectAll",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.Black)) {
            moveTo(3f, 5f)
            curveTo(3f, 3.9f, 3.9f, 3f, 5f, 3f)
            lineTo(7f, 3f)
            lineTo(7f, 5f)
            lineTo(5f, 5f)
            lineTo(5f, 7f)
            lineTo(3f, 7f)
            close()

            moveTo(17f, 3f)
            lineTo(19f, 3f)
            curveTo(20.1f, 3f, 21f, 3.9f, 21f, 5f)
            lineTo(21f, 7f)
            lineTo(19f, 7f)
            lineTo(19f, 5f)
            lineTo(17f, 5f)
            close()

            moveTo(19f, 17f)
            lineTo(21f, 17f)
            lineTo(21f, 19f)
            curveTo(21f, 20.1f, 20.1f, 21f, 19f, 21f)
            lineTo(17f, 21f)
            lineTo(17f, 19f)
            lineTo(19f, 19f)
            close()

            moveTo(5f, 19f)
            lineTo(7f, 19f)
            lineTo(7f, 21f)
            lineTo(5f, 21f)
            curveTo(3.9f, 21f, 3f, 20.1f, 3f, 19f)
            lineTo(3f, 17f)
            lineTo(5f, 17f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(9f, 12f)
            lineTo(11f, 14f)
            lineTo(15f, 10f)
        }
    }.build()
}

/** Single cursor line icon for Deselect All confirmation morphing. */
internal val SingleCursorIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "SingleCursor",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.5f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(12f, 5f)
            lineTo(12f, 19f)
            moveTo(9f, 5f)
            lineTo(15f, 5f)
            moveTo(9f, 19f)
            lineTo(15f, 19f)
        }
    }.build()
}

/** Independent state tracking for top action bar button confirmation morphs. */
@Stable
internal class EditButtonFeedbackState {
    var isActive by mutableStateOf(false)
        private set
    internal var triggerCount by mutableIntStateOf(0)
        private set

    fun trigger() {
        isActive = true
        triggerCount++
    }

    internal fun reset() {
        isActive = false
    }
}

@Composable
internal fun rememberEditButtonFeedbackState(key: Any? = Unit, holdMs: Long = 650L): EditButtonFeedbackState {
    val state = remember(key) { EditButtonFeedbackState() }
    LaunchedEffect(state.triggerCount) {
        if (state.triggerCount == 0) return@LaunchedEffect
        delay(holdMs)
        state.reset()
    }
    return state
}

/**
 * Smoothly morphs between Copy and Checkmark icons using a
 * cross-fade and subtle scale transition (~180 ms).
 */
@Composable
internal fun MorphingCopyIcon(
    copied: Boolean,
    tint: Color,
    copiedTint: Color = tint,
    size: Dp = 21.dp,
    contentDescription: String? = tr("Copy")
) {
    val animMs = ActionFeedback.COPY_MORPH_ANIM_MS
    AnimatedContent(
        targetState = copied,
        transitionSpec = {
            (fadeIn(tween(animMs, easing = FastOutSlowInEasing)) +
                scaleIn(tween(animMs, easing = FastOutSlowInEasing), initialScale = 0.72f)) togetherWith
                (fadeOut(tween(animMs, easing = FastOutSlowInEasing)) +
                    scaleOut(tween(animMs, easing = FastOutSlowInEasing), targetScale = 0.72f))
        },
        contentAlignment = Alignment.Center,
        label = "copyToTickMorph"
    ) { isTick ->
        Icon(
            imageVector = if (isTick) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
            contentDescription = if (isTick) tr("Copied") else contentDescription,
            tint = if (isTick) copiedTint else tint,
            modifier = Modifier.size(size)
        )
    }
}

/**
 * Lightweight, non-blocking borderless floating pill overlay rendered in the dedicated transparent headroom
 * above the keyboard's toolbar and top key row.
 * Rapid consecutive taps immediately update the message and reset the timer cleanly.
 * Stationary pop-in-place animation (scaleIn(initialScale = 0.82f) + fadeIn(tween(110)) paired with fadeOut(tween(90)),
 * anchored in the exact same centred position) so each new toast pops directly on top of the previous one cleanly with zero sliding.
 */
@Composable
internal fun BoxScope.ActionToastOverlay(
    state: KeyboardState,
    palette: KeyPalette,
    font: FontFamily,
    customColorArgb: Int = 0,
    bottomClearance: Dp = ActionFeedback.TOAST_CLEARANCE_DP.dp
) {
    val toast = state.actionToast

    LaunchedEffect(toast?.id) {
        val active = toast ?: return@LaunchedEffect
        delay(ActionFeedback.TOAST_DURATION_MS)
        state.dismissActionToast(active.id)
    }

    val (bgArgb, fgArgb) = remember(customColorArgb, palette.accent, palette.onAccent) {
        ActionFeedback.resolveToastColors(customColorArgb, palette.accent.toArgb(), palette.onAccent.toArgb())
    }
    val pillBg = Color(bgArgb)
    val pillFg = Color(fgArgb)

    AnimatedVisibility(
        visible = toast != null,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = bottomClearance)
            .zIndex(20f),
        enter = scaleIn(initialScale = 0.82f) + fadeIn(tween(110)),
        exit = fadeOut(tween(90))
    ) {
        AnimatedContent(
            targetState = toast,
            transitionSpec = {
                (scaleIn(initialScale = 0.82f) + fadeIn(tween(110))) togetherWith fadeOut(tween(90))
            },
            contentAlignment = Alignment.Center,
            label = "actionToastOverlayPopInPlace"
        ) { activeToast ->
            if (activeToast != null) {
                val icon = when (activeToast.message) {
                    ActionFeedback.MSG_UNDONE -> Icons.AutoMirrored.Rounded.Undo
                    ActionFeedback.MSG_REDONE -> Icons.AutoMirrored.Rounded.Redo
                    ActionFeedback.MSG_PASTED -> Icons.Rounded.ContentPaste
                    ActionFeedback.MSG_COPIED -> Icons.Rounded.Check
                    ActionFeedback.MSG_CUT -> Icons.Rounded.ContentCut
                    ActionFeedback.MSG_ALL_SELECTED -> Icons.Rounded.SelectAll
                    ActionFeedback.MSG_DESELECTED -> DeselectAllIcon
                    ActionFeedback.MSG_CURSOR_LEFT -> Icons.AutoMirrored.Rounded.KeyboardArrowLeft
                    ActionFeedback.MSG_CURSOR_RIGHT -> Icons.AutoMirrored.Rounded.KeyboardArrowRight
                    ActionFeedback.MSG_CURSOR_UP -> Icons.Rounded.KeyboardArrowUp
                    ActionFeedback.MSG_CURSOR_DOWN -> Icons.Rounded.KeyboardArrowDown
                    ActionFeedback.MSG_HOME -> Icons.Rounded.FirstPage
                    ActionFeedback.MSG_END -> Icons.Rounded.LastPage
                    ActionFeedback.MSG_RESIZE -> Icons.Rounded.CropFree
                    ActionFeedback.MSG_FIX_LAYOUT -> Icons.Rounded.TextFormat
                    ActionFeedback.MSG_ONE_HANDED -> Icons.Rounded.StayCurrentPortrait
                    ActionFeedback.MSG_FLOATING -> Icons.Rounded.OpenInNew
                    ActionFeedback.MSG_INCOGNITO -> Icons.Rounded.VisibilityOff
                    ActionFeedback.MSG_HIDE -> Icons.Rounded.KeyboardHide
                    else -> null
                }
                Row(
                    modifier = Modifier
                        .shadow(6.dp, CircleShape, clip = false)
                        .clip(CircleShape)
                        .background(pillBg)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = pillFg,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = tr(activeToast.message),
                        color = pillFg,
                        fontFamily = font,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun EditButton(
    icon: ImageVector,
    id: String,
    tint: Color,
    palette: KeyPalette,
    actions: KeyboardActions,
    repeat: Boolean = false,
    selected: Boolean = false
) {
    val cActions by rememberUpdatedState(actions)
    val isActionWithFeedback = id in setOf("copy", "cut", "paste", "undo", "redo", "select_all", "deselect_all", "left", "right", "up", "down", "home", "end", "resize")
    val feedbackState = if (isActionWithFeedback) rememberEditButtonFeedbackState(id, holdMs = 650L) else null
    var down by remember { mutableStateOf(false) }

    val pressScale by animateFloatAsState(
        targetValue = if (down) 0.86f else 1f,
        animationSpec = spring(dampingRatio = 0.48f, stiffness = 600f),
        label = "editPressScale"
    )
    val animScale = remember(id) { Animatable(1f) }
    val animRotation = remember(id) { Animatable(0f) }
    val animTx = remember(id) { Animatable(0f) }
    val animTy = remember(id) { Animatable(0f) }
    val highlightAlpha = remember(id) { Animatable(0f) }
    val density = LocalDensity.current

    val triggerCount = feedbackState?.triggerCount ?: 0
    LaunchedEffect(triggerCount) {
        if (triggerCount == 0) return@LaunchedEffect
        val dpPx = density.density
        when (id) {
            "cut" -> {
                val s = launch {
                    animScale.animateTo(1.18f, tween(70, easing = FastOutSlowInEasing))
                    animScale.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 550f))
                }
                val r = launch {
                    animRotation.snapTo(-25f)
                    animRotation.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 520f))
                }
                val h = launch {
                    highlightAlpha.snapTo(1f)
                    highlightAlpha.animateTo(0f, tween(300))
                }
                s.join(); r.join(); h.join()
            }
            "undo" -> {
                val r = launch {
                    animRotation.snapTo(-180f)
                    animRotation.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
                }
                val s = launch {
                    animScale.animateTo(1.12f, tween(130))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
                }
                val h = launch {
                    highlightAlpha.snapTo(1f)
                    highlightAlpha.animateTo(0f, tween(400))
                }
                r.join(); s.join(); h.join()
            }
            "redo" -> {
                val r = launch {
                    animRotation.snapTo(180f)
                    animRotation.animateTo(0f, tween(260, easing = FastOutSlowInEasing))
                }
                val s = launch {
                    animScale.animateTo(1.12f, tween(130))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
                }
                val h = launch {
                    highlightAlpha.snapTo(1f)
                    highlightAlpha.animateTo(0f, tween(400))
                }
                r.join(); s.join(); h.join()
            }
            "paste" -> {
                val y = launch {
                    animTy.animateTo(4.5f * dpPx, tween(75, easing = FastOutSlowInEasing))
                    animTy.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 580f))
                }
                val s = launch {
                    animScale.animateTo(0.86f, tween(75, easing = FastOutSlowInEasing))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 580f))
                }
                y.join(); s.join()
            }
            "select_all" -> {
                animScale.animateTo(1.24f, tween(85, easing = FastOutSlowInEasing))
                animScale.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 520f))
            }
            "deselect_all" -> {
                animScale.animateTo(0.80f, tween(85, easing = FastOutSlowInEasing))
                animScale.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 520f))
            }
            "copy" -> {
                animScale.animateTo(1.15f, tween(80, easing = FastOutSlowInEasing))
                animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 550f))
            }
            "left" -> {
                val x = launch {
                    animTx.animateTo(-4f * dpPx, tween(75, easing = FastOutSlowInEasing))
                    animTx.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                val s = launch {
                    animScale.animateTo(1.15f, tween(75, easing = FastOutSlowInEasing))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                x.join(); s.join()
            }
            "right" -> {
                val x = launch {
                    animTx.animateTo(4f * dpPx, tween(75, easing = FastOutSlowInEasing))
                    animTx.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                val s = launch {
                    animScale.animateTo(1.15f, tween(75, easing = FastOutSlowInEasing))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                x.join(); s.join()
            }
            "home" -> {
                val x = launch {
                    animTx.animateTo(-6f * dpPx, tween(85, easing = FastOutSlowInEasing))
                    animTx.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                val s = launch {
                    animScale.animateTo(1.18f, tween(85, easing = FastOutSlowInEasing))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                x.join(); s.join()
            }
            "end" -> {
                val x = launch {
                    animTx.animateTo(6f * dpPx, tween(85, easing = FastOutSlowInEasing))
                    animTx.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                val s = launch {
                    animScale.animateTo(1.18f, tween(85, easing = FastOutSlowInEasing))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                x.join(); s.join()
            }
            "up" -> {
                val y = launch {
                    animTy.animateTo(-4f * dpPx, tween(80, easing = FastOutSlowInEasing))
                    animTy.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                val s = launch {
                    animScale.animateTo(1.15f, tween(80, easing = FastOutSlowInEasing))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                y.join(); s.join()
            }
            "down" -> {
                val y = launch {
                    animTy.animateTo(4f * dpPx, tween(80, easing = FastOutSlowInEasing))
                    animTy.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                val s = launch {
                    animScale.animateTo(1.15f, tween(80, easing = FastOutSlowInEasing))
                    animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 550f))
                }
                y.join(); s.join()
            }
            "resize" -> {
                animScale.animateTo(1.22f, tween(85, easing = FastOutSlowInEasing))
                animScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 520f))
            }
        }
    }

    Box(
        Modifier.fillMaxSize()
            .pointerInput(id, repeat) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    down = true
                    feedbackState?.trigger()
                    cActions.editKey(id)
                    try {
                        if (repeat) {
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
        val isActive = feedbackState?.isActive == true
        val circleBg = when {
            selected -> palette.accent
            isActive -> palette.accent.copy(alpha = 0.16f)
            down -> tint.copy(alpha = 0.14f)
            else -> Color.Transparent
        }
        val activeTint = if (selected) palette.onAccent else if (isActive) palette.accent else tint
        val activeRingAlpha = highlightAlpha.value

        Box(
            Modifier.size(34.dp)
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .clip(CircleShape)
                .background(circleBg)
                .then(
                    if (activeRingAlpha > 0.01f) {
                        Modifier.border(1.5.dp, palette.accent.copy(alpha = 0.6f * activeRingAlpha), CircleShape)
                    } else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            val animMs = ActionFeedback.COPY_MORPH_ANIM_MS
            val (currentIcon, isMorphed) = when (id) {
                "copy" -> (if (isActive) Icons.Rounded.Check else icon) to isActive
                "cut" -> (if (isActive) ClosedCutIcon else icon) to isActive
                "paste" -> (if (isActive) ClipboardCheckIcon else icon) to isActive
                "undo" -> icon to isActive
                "redo" -> icon to isActive
                "select_all" -> (if (isActive) SolidSelectAllIcon else icon) to isActive
                "deselect_all" -> (if (isActive) SingleCursorIcon else icon) to isActive
                "left" -> (if (isActive) Icons.Rounded.FirstPage else icon) to isActive
                "right" -> (if (isActive) Icons.Rounded.LastPage else icon) to isActive
                "home" -> (if (isActive) Icons.Rounded.FirstPage else icon) to isActive
                "end" -> (if (isActive) Icons.Rounded.LastPage else icon) to isActive
                else -> icon to false
            }

            AnimatedContent(
                targetState = isMorphed to currentIcon,
                transitionSpec = {
                    (fadeIn(tween(animMs, easing = FastOutSlowInEasing)) +
                        scaleIn(tween(animMs, easing = FastOutSlowInEasing), initialScale = 0.72f)) togetherWith
                        (fadeOut(tween(animMs, easing = FastOutSlowInEasing)) +
                            scaleOut(tween(animMs, easing = FastOutSlowInEasing), targetScale = 0.72f))
                },
                contentAlignment = Alignment.Center,
                label = "editButtonMorph"
            ) { (_, targetIcon) ->
                Icon(
                    targetIcon,
                    contentDescription = null,
                    tint = activeTint,
                    modifier = Modifier
                        .size(21.dp)
                        .graphicsLayer {
                            scaleX = animScale.value
                            scaleY = animScale.value
                            rotationZ = animRotation.value
                            translationX = animTx.value
                            translationY = animTy.value
                        }
                )
            }
        }
    }
}

@Composable
private fun KeyboardHeightResizerButton(
    state: KeyboardState,
    tint: Color
) {
    val active = state.keyboardResizeMode
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.86f else 1f,
        spring(dampingRatio = 0.48f, stiffness = 600f),
        label = "resizeBtnScale"
    )
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) tint.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClickLabel = if (active) "Turn keyboard resize mode off" else "Turn keyboard resize mode on"
            ) {
                state.keyboardResizeMode = !state.keyboardResizeMode
                state.showActionToast(ActionFeedback.MSG_RESIZE)
            },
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
            val isGrammarPill = chip.isGrammar
            val chipBg = when {
                isGrammarPill -> MaterialTheme.colorScheme.tertiaryContainer
                down -> fg.copy(alpha = 0.1f)
                else -> Color.Transparent
            }
            val chipFg = if (isGrammarPill) MaterialTheme.colorScheme.onTertiaryContainer else if (primary) primaryFg else fg.copy(alpha = 0.82f)
            Box(
                modifier = Modifier
                    .weight(chipWeight(chip))
                    .fillMaxHeight()
                    .padding(vertical = 2.dp)
                    .clip(CircleShape)
                    .background(chipBg)
                    .combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = !chip.isEmpty,
                        onLongClick = { actions.openSuggestionAction(chip) }
                    ) { actions.pickSuggestion(chip) }
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                if (!chip.isEmpty) {
                    FitText(
                        text = chip.displayText,
                        color = chipFg,
                        font = font,
                        maxSize = 16f,
                        weight = if (primary || isGrammarPill) FontWeight.Bold else FontWeight.Normal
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
        val filteredAvailable = available.filter { it != "select_all" && it != "deselect_all" }
        val result = ArrayList<String>()
        for (id in order) if (id in filteredAvailable && id !in result) result += id
        filteredAvailable.forEachIndexed { i, id ->
            if (id in result) return@forEachIndexed
            val prev = filteredAvailable.subList(0, i).lastOrNull { it in result }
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
            id == "select_all" -> actions.editKey("select_all")
            id == "deselect_all" -> actions.editKey("deselect_all")
            id == "one_handed" -> {
                KeyboardPrefs.edit(context) { putString("one_handed", if (settings.oneHanded == "OFF") "RIGHT" else "OFF") }
                state.showActionToast(ActionFeedback.MSG_ONE_HANDED)
            }
            id == "floating" -> {
                KeyboardPrefs.edit(context) { putBoolean("floating_keyboard", !settings.floating) }
                state.showActionToast(ActionFeedback.MSG_FLOATING)
            }
            id == "incognito" -> {
                KeyboardPrefs.edit(context) { putBoolean("incognito", !settings.incognito) }
                state.showActionToast(ActionFeedback.MSG_INCOGNITO)
            }
            id == "settings" -> actions.openSettings()
            id == "hide" -> {
                actions.hideKeyboard()
                state.showActionToast(ActionFeedback.MSG_HIDE)
            }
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
                modifier = Modifier.fillMaxHeight().horizontalScroll(rememberScrollState(), enabled = dragging == null).widthIn(min = minWidth).padding(horizontal = 4.dp)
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
                    spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                    label = "toolLift"
                )
                val shiftX = remember(id) { Animatable(0f) }
                // neighbours give up their slot smoothly as the dragged button crosses their middle
                LaunchedEffect(nudgeGen) {
                    val nudge = nudges[id] ?: return@LaunchedEffect
                    shiftX.snapTo(nudge)
                    shiftX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
                }
                // after release the lifted button travels to its slot under a spring
                val settleDx = settleTo?.takeIf { it.first == id }?.second ?: 0f
                LaunchedEffect(settleDx, isDrag) {
                    when {
                        isDrag -> shiftX.snapTo(0f)
                        settleDx != 0f -> {
                            shiftX.snapTo(settleDx)
                            shiftX.animateTo(0f, spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow))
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
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.84f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = 560f),
        label = "toolPressScale"
    )
    var tapTick by remember(def.id) { mutableIntStateOf(0) }
    val iconScaleX = remember(def.id) { Animatable(1f) }
    val iconScaleY = remember(def.id) { Animatable(1f) }
    val iconRotation = remember(def.id) { Animatable(0f) }
    val iconTy = remember(def.id) { Animatable(0f) }
    val density = LocalDensity.current

    LaunchedEffect(tapTick) {
        if (tapTick == 0) return@LaunchedEffect
        val dpPx = density.density
        when (def.id) {
            "emoji" -> {
                // Upward pop-and-wiggle (scale 1.22f, ±12° tilt -> 0°)
                val up = launch {
                    iconScaleX.animateTo(1.22f, tween(90, easing = FastOutSlowInEasing))
                }
                val upY = launch {
                    iconScaleY.animateTo(1.22f, tween(90, easing = FastOutSlowInEasing))
                }
                val w1 = launch {
                    iconRotation.animateTo(-12f, tween(70, easing = FastOutSlowInEasing))
                    iconRotation.animateTo(12f, tween(85, easing = FastOutSlowInEasing))
                    iconRotation.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 520f))
                }
                up.join(); upY.join()
                launch { iconScaleX.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 520f)) }
                launch { iconScaleY.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 520f)) }
                w1.join()
            }
            "clipboard" -> {
                // Document-flip tilt (rotationZ 12°, translationY -3dp -> 0dp)
                val r = launch { iconRotation.animateTo(12f, tween(95, easing = FastOutSlowInEasing)) }
                val y = launch { iconTy.animateTo(-3f * dpPx, tween(95, easing = FastOutSlowInEasing)) }
                r.join(); y.join()
                launch { iconRotation.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 520f)) }
                launch { iconTy.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = 520f)) }
            }
            "plugins" -> {
                // Puzzle-snap twist (rotationZ -15° -> +10° -> 0°, scale 1.18f pop)
                val sx = launch { iconScaleX.animateTo(1.18f, tween(95, easing = FastOutSlowInEasing)) }
                val sy = launch { iconScaleY.animateTo(1.18f, tween(95, easing = FastOutSlowInEasing)) }
                val rot = launch {
                    iconRotation.animateTo(-15f, tween(80, easing = FastOutSlowInEasing))
                    iconRotation.animateTo(10f, tween(85, easing = FastOutSlowInEasing))
                    iconRotation.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 520f))
                }
                sx.join(); sy.join()
                launch { iconScaleX.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f)) }
                launch { iconScaleY.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f)) }
                rot.join()
            }
            "translate" -> {
                // Horizontal card-flip/swap pulse (scaleX 0.75f -> 1.15f -> 1.0f)
                iconScaleX.animateTo(0.75f, tween(85, easing = FastOutSlowInEasing))
                iconScaleX.animateTo(1.15f, tween(90, easing = FastOutSlowInEasing))
                iconScaleX.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 520f))
            }
            "gif" -> {
                // Kinetic badge bounce (scale 1.22f, -6° tilt -> 0°)
                val sx = launch { iconScaleX.animateTo(1.22f, tween(95, easing = FastOutSlowInEasing)) }
                val sy = launch { iconScaleY.animateTo(1.22f, tween(95, easing = FastOutSlowInEasing)) }
                val r = launch { iconRotation.animateTo(-6f, tween(95, easing = FastOutSlowInEasing)) }
                sx.join(); sy.join(); r.join()
                launch { iconScaleX.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f)) }
                launch { iconScaleY.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 500f)) }
                launch { iconRotation.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = 500f)) }
            }
            "ai_fix" -> {
                // Magical wand flick (rotationZ -22° -> +14° -> 0°, scale 1.24f pop)
                val sx = launch { iconScaleX.animateTo(1.24f, tween(95, easing = FastOutSlowInEasing)) }
                val sy = launch { iconScaleY.animateTo(1.24f, tween(95, easing = FastOutSlowInEasing)) }
                val rot = launch {
                    iconRotation.animateTo(-22f, tween(85, easing = FastOutSlowInEasing))
                    iconRotation.animateTo(14f, tween(90, easing = FastOutSlowInEasing))
                    iconRotation.animateTo(0f, spring(dampingRatio = 0.46f, stiffness = 500f))
                }
                sx.join(); sy.join()
                launch { iconScaleX.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 480f)) }
                launch { iconScaleY.animateTo(1f, spring(dampingRatio = 0.48f, stiffness = 480f)) }
                rot.join()
            }
            "settings" -> {
                // Smooth mechanical gear turn (+60° cumulative spring ease)
                iconRotation.animateTo(
                    iconRotation.value + 60f,
                    spring(dampingRatio = 0.62f, stiffness = 340f)
                )
            }
            else -> {
                val sx = launch { iconScaleX.animateTo(1.18f, tween(85, easing = FastOutSlowInEasing)) }
                val sy = launch { iconScaleY.animateTo(1.18f, tween(85, easing = FastOutSlowInEasing)) }
                sx.join(); sy.join()
                launch { iconScaleX.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 520f)) }
                launch { iconScaleY.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 520f)) }
            }
        }
    }

    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .toolHighlight(selected, palette.accent)
            .clickable(interactionSource = interaction, indication = null) {
                tapTick++
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.graphicsLayer {
                scaleX = iconScaleX.value
                scaleY = iconScaleY.value
                rotationZ = iconRotation.value
                translationY = iconTy.value
            },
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
}

@Composable
internal fun ToolIcon(icon: ImageVector, selected: Boolean, palette: KeyPalette, tint: Color = palette.onFunc, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) palette.onAccent else tint, tween(160), label = "toolFg")
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed) 0.84f else 1f,
        spring(dampingRatio = 0.45f, stiffness = 560f),
        label = "toolIconScale"
    )
    Box(
        modifier = Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .toolHighlight(selected, palette.accent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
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
