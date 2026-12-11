@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.solarium.keyboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Shared spring spec matching keyboard key squishy press-down & spring-back feel. */
internal val SquishSpringSpec = spring<Float>(
    dampingRatio = 0.48f,
    stiffness = 550f
)

/**
 * Single-tone variant selector bar for standard handshake emoji (🤝, 🤝🏻..🤝🏿).
 */
@Composable
internal fun HandshakeVariantBar(
    initialEmoji: String,
    cellHeight: Dp,
    glyphSize: Dp,
    style: String,
    emojiFont: androidx.compose.ui.text.font.FontFamily?,
    fontVersion: Long,
    palette: KeyPalette,
    onHaptic: () -> Unit,
    onCommit: (emoji: String, updateGlobalSingleTone: Boolean) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val compatVersion = EmojiCompatSupport.readyVersion
    val singleTones = remember(style, fontVersion, compatVersion) {
        (listOf("🤝") + EmojiSkinToneBuilder.singleToneVariants("🤝")).mapNotNull { candidate ->
            EmojiRenderGuard.resolveForDisplay(context, candidate, style, fontVersion)
        }.distinct()
    }
    val swatchSize = (cellHeight.value * 0.88f).coerceIn(34f, 42f).dp
    val swatchGlyph = (glyphSize.value * 0.82f).coerceIn(20f, 26f).dp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(palette.accentSoft)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            singleTones.forEach { e ->
                SquishButton(
                    modifier = Modifier
                        .size(swatchSize)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.onAccentSoft.copy(alpha = 0.08f)),
                    onClick = {
                        onHaptic()
                        onCommit(e, true)
                    }
                ) {
                    EmojiGlyph(e, swatchGlyph, style, emojiFont, customFontVersion = fontVersion)
                }
            }
        }

        SquishButton(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape),
            onClickLabel = tr("Close"),
            onClick = {
                onHaptic()
                onClose()
            }
        ) {
            Icon(Icons.Rounded.Close, tr("Close"), tint = palette.onAccentSoft, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Tailored one-shot category icon micro-animation (~250–350ms) when an emoji category tab becomes
 * active (by tap or grid scroll). Inactive icons remain completely static.
 */
@Composable
internal fun AnimatedEmojiCategoryIcon(
    categoryId: String,
    icon: ImageVector,
    selected: Boolean,
    tapTick: Int,
    tint: Color,
    size: Dp = 20.dp
) {
    val density = LocalDensity.current
    val scale = remember { Animatable(1f) }
    val rotation = remember { Animatable(0f) }
    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    var wasSelected by remember { mutableStateOf(selected) }
    var lastTapTick by remember { mutableIntStateOf(tapTick) }

    LaunchedEffect(selected, tapTick) {
        val becameSelected = selected && !wasSelected
        val tappedWhileSelected = selected && tapTick != lastTapTick
        wasSelected = selected
        lastTapTick = tapTick

        if (!selected) {
            scale.snapTo(1f)
            rotation.snapTo(0f)
            offsetX.snapTo(0f)
            offsetY.snapTo(0f)
            return@LaunchedEffect
        }
        if (!becameSelected && !tappedWhileSelected) return@LaunchedEffect

        val dpPx = density.density
        val snappySpring = spring<Float>(dampingRatio = 0.45f, stiffness = 460f)
        coroutineScope {
            when (categoryId) {
                "recent" -> {
                    launch {
                        rotation.snapTo(0f)
                        rotation.animateTo(-42f, tween(110))
                        rotation.animateTo(0f, snappySpring)
                    }
                    launch {
                        scale.animateTo(1.16f, tween(100))
                        scale.animateTo(1f, snappySpring)
                    }
                }
                "travel" -> {
                    launch {
                        offsetX.animateTo(3.5f * dpPx, tween(120))
                        offsetX.animateTo(0f, snappySpring)
                    }
                    launch {
                        offsetY.animateTo(-3.5f * dpPx, tween(120))
                        offsetY.animateTo(0f, snappySpring)
                    }
                    launch {
                        scale.animateTo(1.18f, tween(110))
                        scale.animateTo(1f, snappySpring)
                    }
                }
                "activities" -> {
                    launch {
                        offsetY.animateTo(-4.5f * dpPx, tween(100))
                        offsetY.animateTo(0f, spring(dampingRatio = 0.38f, stiffness = 420f))
                    }
                    launch {
                        rotation.snapTo(0f)
                        rotation.animateTo(26f, tween(110))
                        rotation.animateTo(0f, snappySpring)
                    }
                    launch {
                        scale.animateTo(1.15f, tween(100))
                        scale.animateTo(1f, snappySpring)
                    }
                }
                "objects" -> {
                    launch {
                        offsetY.animateTo(-2.5f * dpPx, tween(100))
                        offsetY.animateTo(0f, snappySpring)
                    }
                    launch {
                        scale.animateTo(1.26f, tween(110))
                        scale.animateTo(1f, snappySpring)
                    }
                }
                "symbols" -> {
                    // Heartbeat double-pulse
                    launch {
                        scale.animateTo(1.26f, tween(85))
                        scale.animateTo(1.02f, tween(70))
                        scale.animateTo(1.18f, tween(80))
                        scale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 450f))
                    }
                }
                "flags" -> {
                    // Flag wave
                    launch {
                        rotation.animateTo(-14f, tween(75))
                        rotation.animateTo(12f, tween(90))
                        rotation.animateTo(-5f, tween(75))
                        rotation.animateTo(0f, snappySpring)
                    }
                    launch {
                        scale.animateTo(1.14f, tween(95))
                        scale.animateTo(1f, snappySpring)
                    }
                }
                "nature", "people" -> {
                    launch {
                        offsetY.animateTo(-3.5f * dpPx, tween(100))
                        offsetY.animateTo(0f, snappySpring)
                    }
                    launch {
                        rotation.animateTo(-11f, tween(80))
                        rotation.animateTo(9f, tween(85))
                        rotation.animateTo(0f, snappySpring)
                    }
                    launch {
                        scale.animateTo(1.18f, tween(100))
                        scale.animateTo(1f, snappySpring)
                    }
                }
                else -> {
                    // Smileys, food, and any custom category: cheerful pop + subtle tilt wiggle
                    launch {
                        scale.animateTo(1.22f, tween(105))
                        scale.animateTo(1f, snappySpring)
                    }
                    launch {
                        rotation.animateTo(-11f, tween(80))
                        rotation.animateTo(10f, tween(85))
                        rotation.animateTo(0f, snappySpring)
                    }
                }
            }
        }
    }

    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                rotationZ = rotation.value
                translationX = offsetX.value
                translationY = offsetY.value
            }
    )
}

/**
 * Emoji panel bottom-end Backspace pill with uniform squishy press-down/spring-release feedback
 * and hold-to-repeat deletion.
 */
@Composable
internal fun EmojiPanelBackspacePill(
    onHaptic: () -> Unit,
    onDelete: () -> Unit
) {
    val cb by rememberUpdatedState(onDelete)
    val hapticCb by rememberUpdatedState(onHaptic)
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.86f else 1f,
        animationSpec = SquishSpringSpec,
        label = "emojiBackspaceSquish"
    )
    Box(
        modifier = Modifier
            .height(42.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(21.dp))
            .background(Color(0xFFE8D1A3))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    isPressed = true
                    hapticCb()
                    cb()
                    var interval = 420L
                    try {
                        while (true) {
                            val ended = withTimeoutOrNull(interval) { awaitPressEnd(down.id) }
                            if (ended != null) break
                            hapticCb()
                            cb()
                            interval = 55L
                        }
                    } finally {
                        isPressed = false
                    }
                }
            }
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(Glyph.BACKSPACE, Color(0xFF2B251E), 20.dp)
    }
}
