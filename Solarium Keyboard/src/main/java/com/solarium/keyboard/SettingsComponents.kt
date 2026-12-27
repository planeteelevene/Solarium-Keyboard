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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.ui.text.input.KeyboardType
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
// 13. SETTINGS COMPONENTS (MATERIAL 3 EXPRESSIVE)
// ============================================================================

@Composable
internal fun HeroCard(
    spec: WavySpec,
    imeEnabled: Boolean,
    imeSelected: Boolean,
    micGranted: Boolean,
    onEnable: () -> Unit,
    onSelect: () -> Unit,
    onMic: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ready = imeEnabled && imeSelected
    // spin the badge only while the keyboard isn't set up yet — it draws attention and doesn't spend frames afterwards
    val rotation = remember { Animatable(0f) }
    LaunchedEffect(ready) {
        if (!ready) while (true) rotation.animateTo(rotation.value + 360f, tween(16000, easing = LinearEasing))
        else rotation.animateTo(rotation.value + 45f, spring(dampingRatio = 0.5f, stiffness = 120f))
    }
    val container by animateColorAsState(if (ready) cs.primaryContainer else cs.tertiaryContainer, label = "heroBg")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(container).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(84.dp).wavyBackground(spec, if (ready) cs.primary else cs.tertiary) { rotation.value % 360f },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (ready) Icons.Rounded.Check else Icons.Rounded.Keyboard, null,
                    tint = if (ready) cs.onPrimary else cs.onTertiary, modifier = Modifier.size(38.dp)
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    tr(if (ready) "Everything's ready" else "Almost ready"),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (ready) cs.onPrimaryContainer else cs.onTertiaryContainer
                )
                Text(
                    tr(if (ready) "The keyboard is on and set as default" else "Turn on the keyboard and set it as the default"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = (if (ready) cs.onPrimaryContainer else cs.onTertiaryContainer).copy(alpha = 0.8f)
                )
            }
        }
        AnimatedVisibility(
            visible = !ready || !micGranted,
            enter = expandVertically(spring(dampingRatio = 0.8f, stiffness = 400f)) + fadeIn(),
            exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 400f)) + fadeOut()
        ) {
            Column(Modifier.clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                // the next step — the first one not done yet: only it is filled with colour
                val next = when { !imeEnabled -> 1; !imeSelected -> 2; !micGranted -> 3; else -> 0 }
                StepRow(1, "Enable in system settings", imeEnabled, "Turn on", next == 1, ready, onEnable)
                StepRow(2, "Set as default", imeSelected, "Choose", next == 2, ready, onSelect)
                StepRow(3, "Microphone for voice input", micGranted, "Allow", next == 3, ready, onMic)
            }
        }
    }
}

@Composable
internal fun StepRow(n: Int, title: String, done: Boolean, action: String, isNext: Boolean, ready: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    // the rows are lighter cards of the same shade, not grey slabs over a coloured background
    val accent = if (ready) cs.primary else cs.tertiary
    val onAccent = if (ready) cs.onPrimary else cs.onTertiary
    val text = if (ready) cs.onPrimaryContainer else cs.onTertiaryContainer
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(text.copy(alpha = 0.07f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(if (done) accent else accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            if (done) Icon(Icons.Rounded.Check, null, tint = onAccent, modifier = Modifier.size(18.dp))
            else Text("$n", color = text, fontWeight = FontWeight.ExtraBold)
        }
        Text(
            tr(title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
            color = if (done) text.copy(alpha = 0.6f) else text
        )
        if (!done) {
            // the current step gets a filled button, the others tonal ones — it's immediately clear what to press
            if (isNext) Button(
                onClick = onClick, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = onAccent)
            ) { Text(tr(action), fontWeight = FontWeight.Bold) }
            else FilledTonalButton(
                onClick = onClick, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = accent.copy(alpha = 0.16f), contentColor = text)
            ) { Text(tr(action), fontWeight = FontWeight.Bold) }
        }
    }
}

/** M3 Expressive pill field: filled, no border; on focus it changes shade and tints the icon. */
@Composable
internal fun PillField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    /** A tonal field (search) is more prominent than a neutral one (keyboard test). */
    tonal: Boolean = false
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val rest = if (tonal) cs.secondaryContainer else cs.surfaceContainerHighest
    val bg by animateColorAsState(if (focused) cs.primaryContainer else rest, label = "pillBg")
    val tint by animateColorAsState(
        if (focused) cs.onPrimaryContainer else if (tonal) cs.onSecondaryContainer else cs.onSurfaceVariant, label = "pillTint"
    )
    TextField(
        value = value,
        onValueChange = onValueChange,
        // the multi-line keyboard test doesn't grow forever: after a couple of lines the text scrolls inside,
        // and the field stays the same "pill" instead of stretching into an oval
        modifier = modifier.fillMaxWidth().then(
            if (singleLine) Modifier.heightIn(min = 56.dp)
            else Modifier.heightIn(min = 56.dp, max = 112.dp)
        ),
        shape = RoundedCornerShape(28.dp),
        singleLine = singleLine,
        interactionSource = interaction,
        placeholder = { Text(tr(placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(icon, null, tint = tint, modifier = Modifier.padding(start = 6.dp)) },
        trailingIcon = {
            AnimatedVisibility(value.isNotEmpty(), enter = scaleIn(spring(dampingRatio = 0.5f, stiffness = 600f)) + fadeIn(), exit = scaleOut() + fadeOut()) {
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
                IconButton(onClick = {
                    clearTapCount++
                    onValueChange("")
                }) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.Close, tr("Clear"),
                            modifier = Modifier.graphicsLayer {
                                transformOrigin = TransformOrigin.Center
                                rotationZ = clearRot.value
                                scaleX = clearScale.value
                                scaleY = clearScale.value
                            }
                        )
                    }
                }
            }
        },
        keyboardOptions = keyboardOptions,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = bg, unfocusedContainerColor = bg,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent
        )
    )
}

// --------------------------------------------------------------------------- page filter

/** The search query of the current settings page: a non-empty value hides items that don't match. */
val LocalSettingsFilter = compositionLocalOf { "" }

/** The filter state of one section: items report into it, the header follows the count. */
internal class SectionFilter {
    var titleHit: Boolean = true
    var countedFor: String? = null
    var visibleCount by mutableStateOf(0)
}

internal val LocalSectionFilter = compositionLocalOf<SectionFilter?> { null }

/** Does any of the texts match the page filter? An empty query matches everything. */
internal fun filterMatches(query: String, vararg texts: String?): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return texts.any { t -> !t.isNullOrBlank() && (t.contains(q, true) || tr(t).contains(q, true)) }
}

/** Standard items call it at the top: true means "hide me". Matching items are counted into the section. */
@Composable
internal fun filterHidden(title: String, subtitle: String? = null): Boolean {
    val query = LocalSettingsFilter.current
    if (query.isBlank()) return false
    val section = LocalSectionFilter.current
    if (section == null || section.titleHit) return false
    val hit = filterMatches(query, title, subtitle)
    if (hit) section.visibleCount++
    return !hit
}

/** Group in the Android 16 style: shared large outer rounding, small rounding between items. */
@Composable
internal fun SettingsSection(title: String?, keywords: List<String> = emptyList(), content: @Composable ColumnScope.() -> Unit) {
    val query = LocalSettingsFilter.current
    val filtering = query.isNotBlank()
    val filter = remember { SectionFilter() }
    val titleHit = !filtering || filterMatches(query, title, *keywords.toTypedArray())
    filter.titleHit = titleHit
    val counted = filter.countedFor == query
    // the count from the previous pass: the header keeps it until the items recount for the new query
    val lastCount = filter.visibleCount
    // while the items recount, the section stays open — the fresh count arrives on the next pass
    val open = !filtering || titleHit || lastCount > 0 || !counted
    if (!open) return
    if (filtering && !counted) filter.visibleCount = 0
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title != null && (!filtering || titleHit || lastCount > 0 || !counted)) {
            Text(
                tr(title),
                modifier = Modifier.padding(start = 16.dp),
                style = MaterialTheme.typography.titleSmall.copy(letterSpacing = 0.15.sp),
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        CompositionLocalProvider(LocalSectionFilter provides filter) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = content
            )
        }
        if (filtering) filter.countedFor = query
    }
}

/** A rounding that can be animated without recomposition: the radius is read when the layer is drawn. */
internal fun Modifier.roundedLayer(radius: () -> androidx.compose.ui.unit.Dp): Modifier = graphicsLayer {
    shape = RoundedCornerShape(radius())
    clip = true
}

internal val LocalTargetSettingId = compositionLocalOf<String?> { null }
internal val LocalClearTarget = compositionLocalOf<() -> Unit> { {} }
internal val LocalSettingsScrollState = compositionLocalOf<ScrollState?> { null }
internal val LocalSettingsScrollEnabled = compositionLocalOf<(Boolean) -> Unit> { {} }

internal fun groupCardShape(index: Int, total: Int, outerCorner: Dp = 24.dp, innerCorner: Dp = 4.dp): RoundedCornerShape {
    if (total <= 1) return RoundedCornerShape(outerCorner)
    return when (index) {
        0 -> RoundedCornerShape(topStart = outerCorner, topEnd = outerCorner, bottomStart = innerCorner, bottomEnd = innerCorner)
        total - 1 -> RoundedCornerShape(topStart = innerCorner, topEnd = innerCorner, bottomStart = outerCorner, bottomEnd = outerCorner)
        else -> RoundedCornerShape(innerCorner)
    }
}

/** Group item: on press the corners "swell" — M3 Expressive shape morphing. */
@Composable
internal fun GroupItem(
    id: String? = null,
    title: String? = null,
    onClick: (() -> Unit)? = null,
    filterTitle: String? = null,
    filterSubtitle: String? = null,
    shape: Shape? = null,
    content: @Composable () -> Unit
) {
    if (filterTitle != null && filterHidden(filterTitle, filterSubtitle)) return
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val defaultCorner = animateDpAsState(if (pressed) 22.dp else 4.dp, spring(dampingRatio = 0.6f, stiffness = 700f), label = "itemCorner")

    val currentTargetId = LocalTargetSettingId.current
    val clearTarget = LocalClearTarget.current
    val scrollState = LocalSettingsScrollState.current
    val normalizedTitle = title?.lowercase()?.replace(Regex("[^a-z0-9]+"), "_")?.trim('_')
    val isTarget = currentTargetId != null && (
        (id != null && currentTargetId == id) ||
        (normalizedTitle != null && currentTargetId == normalizedTitle) ||
        (title != null && currentTargetId.equals(title, ignoreCase = true))
    )

    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val coroutineScope = rememberCoroutineScope()
    var isHighlighted by rememberSaveable(currentTargetId, id, title) { mutableStateOf(isTarget) }
    var scrolledToTarget by remember { mutableStateOf(false) }
    val highlightAnim = remember { Animatable(0f) }

    LaunchedEffect(isHighlighted) {
        if (isHighlighted) {
            kotlinx.coroutines.delay(180)
            repeat(3) {
                highlightAnim.animateTo(0.28f, animationSpec = tween(200))
                highlightAnim.animateTo(0f, animationSpec = tween(200))
            }
            isHighlighted = false
            clearTarget()
        }
    }

    val highlightColor = MaterialTheme.colorScheme.primary.copy(alpha = highlightAnim.value)
    val itemShape = shape ?: RoundedCornerShape(defaultCorner.value)

    Box(
        Modifier.fillMaxWidth()
            .bringIntoViewRequester(bringIntoViewRequester)
            .onGloballyPositioned { coordinates ->
                if (isHighlighted && !scrolledToTarget && scrollState != null) {
                    scrolledToTarget = true
                    coroutineScope.launch {
                        val rowY = coordinates.positionInParent().y
                        val target = (rowY - 250f).coerceIn(0f, scrollState.maxValue.toFloat())
                        scrollState.animateScrollTo(target.roundToInt())
                    }
                }
            }
            .clip(itemShape)
            .background(highlightColor)
            .background(MaterialTheme.colorScheme.surfaceBright)
            .then(
                if (onClick != null) Modifier.clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
                else Modifier
            )
    ) { content() }
}

@Composable
internal fun IconBadge(icon: ImageVector, container: Color = MaterialTheme.colorScheme.secondaryContainer, tint: Color = MaterialTheme.colorScheme.onSecondaryContainer) {
    Box(Modifier.size(40.dp).clip(CircleShape).background(container), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun ItemTitle(icon: ImageVector, title: String, subtitle: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        IconBadge(icon)
        Column(Modifier.weight(1f)) {
            Text(tr(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                Text(tr(subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ToggleItem(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean,
    id: String? = null,
    shape: Shape? = null,
    onChange: (Boolean) -> Unit
) {
    if (filterHidden(title, subtitle)) return
    GroupItem(id = id, title = title, onClick = { onChange(!checked) }, shape = shape) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(Modifier.weight(1f)) { ItemTitle(icon, title, subtitle) }
            Switch(
                checked = checked,
                onCheckedChange = onChange,
                thumbContent = if (checked) {
                    { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                } else null
            )
        }
    }
}

@Composable
internal fun ActionItem(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    id: String? = null,
    leading: (@Composable () -> Unit)? = null,
    shape: Shape? = null
) {
    if (filterHidden(title, subtitle)) return
    GroupItem(id = id, title = title, onClick = onClick, shape = shape) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (leading != null) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    leading()
                    Column(Modifier.weight(1f)) {
                        Text(tr(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        if (subtitle != null) {
                            Text(tr(subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                Box(Modifier.weight(1f)) { ItemTitle(icon, title, subtitle) }
            }
            if (trailing != null) trailing()
            else Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Resolves a natural step increment for a slider's − / + buttons and manual input snapping. */
internal fun resolveSliderStep(
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    steps: Int = 0,
    explicitStep: Float = 0f
): Float {
    if (explicitStep > 0f) return explicitStep
    val span = (range.endInclusive - range.start).coerceAtLeast(0.0001f)
    if (steps > 0) return span / (steps + 1)
    val sampleEnd = format(range.endInclusive)
    val sampleStart = format(range.start)
    val isPercent = sampleStart.contains('%') || sampleEnd.contains('%')
    return when {
        isPercent && span <= 5f -> 0.05f
        span <= 2.5f -> 0.05f
        span <= 10f && (sampleStart.contains('.') || sampleEnd.contains('.')) -> 0.5f
        span >= 500f -> 25f
        span >= 200f -> 10f
        else -> 1f
    }
}

private fun snapSliderValue(
    v: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    unboundedUpper: Boolean = false
): Float {
    val clamped = if (unboundedUpper) v.coerceAtLeast(range.start) else v.coerceIn(range.start, range.endInclusive)
    if (step <= 0f) return clamped
    val snapped = range.start + kotlin.math.round((clamped - range.start) / step) * step
    // Avoid floating-point drift (e.g. 1.0500001f)
    val rounded = (snapped * 10000f).roundToInt() / 10000f
    return if (unboundedUpper) rounded.coerceAtLeast(range.start) else rounded.coerceIn(range.start, range.endInclusive)
}

/**
 * Soft, borderless stepper-and-value-pill control (− [value] +) matching Solarium Gallery.
 * Tapping − / + adjusts by [step]; tapping the value pill opens a borderless manual input dialog.
 */
@Composable
internal fun StepperValuePill(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
    explicitStep: Float = 0f,
    displayOverride: String? = null,
    pillContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    pillContentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    stepContainerColor: Color = Color.Unspecified,
    stepContentColor: Color = Color.Unspecified,
    allowManualInput: Boolean = true,
    unboundedUpper: Boolean = false
) {
    val cs = MaterialTheme.colorScheme
    val resolvedStepBg = if (stepContainerColor != Color.Unspecified) stepContainerColor
    else lerp(cs.surfaceContainerHighest, cs.onSurface, 0.16f)
    val resolvedStepFg = if (stepContentColor != Color.Unspecified) stepContentColor
    else cs.onSurface
    val step = remember(range, steps, explicitStep) { resolveSliderStep(range, format, steps, explicitStep) }
    var editing by remember { mutableStateOf(false) }
    val clamped = if (unboundedUpper) value.coerceAtLeast(range.start) else value.coerceIn(range.start, range.endInclusive)
    val canDec = clamped > range.start + 0.0001f
    val canInc = unboundedUpper || clamped < range.endInclusive - 0.0001f

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(resolvedStepBg.copy(alpha = if (canDec) 1f else 0.42f))
                .clickable(enabled = canDec) {
                    val next = snapSliderValue(clamped - step, range, step, unboundedUpper)
                    onValueChange(next)
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Remove,
                contentDescription = tr("Decrease"),
                tint = resolvedStepFg.copy(alpha = if (canDec) 1f else 0.45f),
                modifier = Modifier.size(16.dp)
            )
        }
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(pillContainerColor)
                .then(if (allowManualInput) Modifier.clickable { editing = true } else Modifier)
                .padding(horizontal = 11.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                displayOverride ?: format(clamped),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = pillContentColor,
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(resolvedStepBg.copy(alpha = if (canInc) 1f else 0.42f))
                .clickable(enabled = canInc) {
                    val next = snapSliderValue(clamped + step, range, step, unboundedUpper)
                    onValueChange(next)
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Add,
                contentDescription = tr("Increase"),
                tint = resolvedStepFg.copy(alpha = if (canInc) 1f else 0.45f),
                modifier = Modifier.size(16.dp)
            )
        }
    }

    if (editing && allowManualInput) {
        val sampleStart = format(range.start)
        val sampleEnd = format(range.endInclusive)
        val isPercent = (sampleStart.contains('%') || sampleEnd.contains('%')) && (range.endInclusive - range.start) <= 5f
        val mult = if (isPercent) 100f else 1f
        val unit = when {
            sampleEnd.contains('%') -> "%"
            sampleEnd.endsWith("dp") -> "dp"
            sampleEnd.endsWith("ms") -> "ms"
            sampleEnd.endsWith("°") -> "°"
            else -> ""
        }
        val allowNeg = range.start < 0f
        val allowDec = !isPercent && step < 1f
        val initialText = if (allowDec) {
            val scaled = clamped * mult
            if (scaled == scaled.roundToInt().toFloat()) scaled.roundToInt().toString()
            else "%.2f".format(java.util.Locale.US, scaled).trimEnd('0').trimEnd('.')
        } else {
            (clamped * mult).roundToInt().toString()
        }
        var text by remember(editing) { mutableStateOf(initialText) }
        fun apply() {
            val typed = text.replace(',', '.').toFloatOrNull() ?: return
            val raw = if (unboundedUpper) (typed / mult).coerceAtLeast(range.start)
            else (typed / mult).coerceIn(range.start, range.endInclusive)
            val finalVal = if (steps > 0 || explicitStep > 0f) snapSliderValue(raw, range, step, unboundedUpper) else raw
            onValueChange(finalVal)
            editing = false
        }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(tr(title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(
                        value = text,
                        onValueChange = { t ->
                            val clean = buildString {
                                var dotSeen = false
                                for ((idx, ch) in t.withIndex()) {
                                    when {
                                        ch.isDigit() -> append(ch)
                                        ch == '-' && allowNeg && idx == 0 -> append(ch)
                                        (ch == '.' || ch == ',') && !dotSeen -> {
                                            dotSeen = true
                                            append('.')
                                        }
                                    }
                                }
                            }
                            text = clean
                        },
                        singleLine = true,
                        suffix = { if (unit.isNotEmpty()) Text(unit) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (allowDec || allowNeg) KeyboardType.Decimal else KeyboardType.Number
                        ),
                        shape = RoundedCornerShape(16.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${format(range.start)} – ${format(range.endInclusive)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = { Button(onClick = ::apply) { Text(tr("Save")) } },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(tr("Cancel")) } }
        )
    }
}

/** While the slider is dragged the value is local; it's written to the settings once on release. */
@Composable
internal fun SliderItem(
    icon: ImageVector,
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onCommit: (Float) -> Unit,
    steps: Int = 0,
    explicitStep: Float = 0f,
    unboundedUpper: Boolean = false,
    onDrag: ((Float) -> Unit)? = null
) {
    if (filterHidden(title)) return
    var local by remember(value) { mutableFloatStateOf(value) }
    var lastPreview by remember { mutableLongStateOf(0L) }
    GroupItem(title = title) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(icon)
                Text(tr(title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                StepperValuePill(
                    title = title,
                    value = local,
                    range = range,
                    format = format,
                    steps = steps,
                    explicitStep = explicitStep,
                    unboundedUpper = unboundedUpper,
                    onValueChange = { v ->
                        local = v
                        onDrag?.invoke(v)
                        onCommit(v)
                    }
                )
            }
            Slider(
                value = local.coerceIn(range.start, range.endInclusive),
                onValueChange = { v ->
                    local = v
                    if (onDrag != null) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastPreview > 90L) {
                            lastPreview = now
                            onDrag(v)
                        }
                    }
                },
                onValueChangeFinished = { onCommit(local) },
                valueRange = range,
                steps = steps,
                modifier = Modifier.padding(start = 52.dp)
            )
        }
    }
}

/** Connected M3 Expressive button group: the chosen button becomes a "pill" and wider than its neighbours. */
@Composable
internal fun ButtonGroup(
    options: List<Pair<String, String>>,
    selected: String,
    spacing: Dp = ButtonGroupDefaults.ConnectedSpaceBetween,
    onSelect: (String) -> Unit
) {
    // connected button group from M3 Expressive: the outer buttons are rounded outside, the chosen one becomes a "pill"
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
        options.forEachIndexed { i, (id, label) ->
            ToggleButton(
                checked = id == selected,
                onCheckedChange = { onSelect(id) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) {
                Text(tr(label), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ChoiceItem(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    options: List<Pair<String, String>>,
    selected: String,
    shape: Shape? = null,
    compactChips: Boolean = false,
    onSelect: (String) -> Unit
) {
    if (filterHidden(title, subtitle)) return
    GroupItem(title = title, shape = shape) {
        Column(
            Modifier.padding(if (compactChips) 14.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (compactChips) 8.dp else 12.dp)
        ) {
            ItemTitle(icon, title, subtitle)
            if (compactChips) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (options.size > 4) options.chunked(2).forEach { ButtonGroup(it, selected, spacing = 3.dp, onSelect = onSelect) }
                    else ButtonGroup(options, selected, spacing = 3.dp, onSelect = onSelect)
                }
            } else {
                // too many options to fit in one row — two per row
                if (options.size > 4) options.chunked(2).forEach { ButtonGroup(it, selected, onSelect = onSelect) }
                else ButtonGroup(options, selected, onSelect = onSelect)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun ShapePicker(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    // all the shapes in a grid: there are more than thirty, they don't fit in one row
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
    ) {
        ExpressiveShapePreset.entries.forEach { preset ->
            val isSel = settings.shapePreset == preset.id
            val spec = if (isSel) settings.accentSpec()
            else WavySpec.of(preset)
            val scale by animateFloatAsState(if (isSel) 1f else 0.82f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "shapeScale")
            val rot by animateFloatAsState(if (isSel && preset.tunable) 45f else 0f, spring(dampingRatio = 0.6f, stiffness = 200f), label = "shapeRot")
            Column(
                Modifier.width(72.dp).clip(RoundedCornerShape(20.dp))
                    .clickable { KeyboardPrefs.applyPreset(context, preset) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    Modifier.size(56.dp).graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }.wavyBackground(spec, if (isSel) cs.primary else cs.secondaryContainer) { rot },
                    contentAlignment = Alignment.Center
                ) {
                    if (isSel) Icon(Icons.Rounded.Check, null, tint = cs.onPrimary)
                }
                Text(
                    tr(preset.title), style = MaterialTheme.typography.labelMedium,
                    color = if (isSel) cs.primary else cs.onSurfaceVariant, maxLines = 1
                )
            }
        }
    }
}

/** Live mini-preview of the keyboard: colours, background, shape, font and sizes come from the settings. */
@Composable
internal fun StylePreview(settings: KeyboardSettings, spec: WavySpec) {
    val activeLang = rememberActiveLanguage(settings)
    val palette = rememberKeyPalette(settings)
    val font = LocalKeyFont.current
    val weight = LocalKeyWeight.current
    val image = if (settings.hasBackgroundImage) rememberBackgroundBitmap(settings.bgImageVersion, settings.hasBackgroundVideo) else null
    val keyH = (settings.keyHeightDp * 0.9f).dp
    val gap = settings.keySpacingDp.dp
    val corner = settings.cornerRadiusDp.dp
    val labelSize = (20f * settings.keyLabelScale).sp
    Box(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(24.dp)).background(palette.background)) {
        if (image != null) {
            KeyboardPhoto(image, settings, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(palette.background.copy(alpha = settings.bgDim)))
        }
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(settings.rowSpacingDp.dp)) {
            if (settings.showHeader) {
                Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(38.dp).wavyBackground(spec, palette.accent), contentAlignment = Alignment.Center) {
                        GlyphIcon(Glyph.GRID, palette.onAccent, 18.dp)
                    }
                    if (settings.showSuggestions) {
                        listOf("hi", "hello", "there").forEachIndexed { i, w ->
                            Box(
                                Modifier.weight(1f).height(34.dp).clip(CircleShape).background(if (i == 1) palette.accentSoft else palette.func),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    w, color = if (i == 1) palette.onAccentSoft else palette.onFunc, fontFamily = font,
                                    fontWeight = if (i == 1) FontWeight.ExtraBold else FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1
                                )
                            }
                        }
                    } else {
                        Box(Modifier.weight(1f).height(34.dp).clip(CircleShape).background(palette.func))
                    }
                    if (settings.showMicButton) {
                        Box(Modifier.size(38.dp).wavyBackground(spec, palette.accent), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Mic, null, tint = palette.onAccent, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(keyH), horizontalArrangement = Arrangement.spacedBy(gap)) {
                listOf("h", "e", "l", "l", "o", "!").forEachIndexed { i, ch ->
                    val pressed = i == 2
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .clip(if (pressed) CircleShape else RoundedCornerShape(corner))
                            // without a backing only the letters are visible in the preview, as on the keyboard itself
                            .background(if (pressed) palette.accent else if (settings.keyBackground) palette.letter else Color.Transparent)
                            .then(
                                if (settings.showKeyBorders) Modifier.border(1.dp, palette.outline, RoundedCornerShape(corner)) else Modifier
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(ch, color = if (pressed) palette.onAccent else palette.onLetter, fontFamily = font, fontWeight = weight, fontSize = labelSize)
                        if (settings.showHints && !pressed) {
                            val hint = hintFor(ch, KeyVariantsCatalog.getVariantsFor(ch, false))
                            if (hint != null) {
                                Text(
                                    hint, Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 4.dp),
                                    color = palette.onLetter.copy(alpha = 0.5f), fontSize = 8.sp, fontFamily = font
                                )
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().height(keyH), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Box(Modifier.weight(1.3f).fillMaxHeight().clip(RoundedCornerShape(corner)).background(palette.accentSoft), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.SHIFT, palette.onAccentSoft, 20.dp)
                }
                if (settings.showEmojiKey) {
                    Box(Modifier.weight(1.1f).fillMaxHeight().clip(RoundedCornerShape(corner)).background(palette.letter), contentAlignment = Alignment.Center) {
                        GlyphIcon(Glyph.EMOJI, palette.onLetter, 22.dp)
                    }
                }
                Box(Modifier.weight(3f).fillMaxHeight().clip(CircleShape).background(palette.func), contentAlignment = Alignment.Center) {
                    Text(activeLang.activeDisplayLabel(), color = palette.onFunc.copy(alpha = 0.72f), fontFamily = font, fontWeight = weight, fontSize = 13.sp, maxLines = 1)
                }
                Box(Modifier.weight(1.3f).fillMaxHeight().clip(CircleShape).background(palette.func), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.BACKSPACE, palette.onFunc, 20.dp)
                }
                Box(Modifier.weight(1.6f).fillMaxHeight().clip(RoundedCornerShape(corner)).background(palette.accent), contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.ARROW, palette.onAccent, 22.dp)
                }
            }
        }
    }
}

/** Category tile on the main screen: an icon in an Expressive shape of its own colour. */
@Composable
internal fun CategoryTile(
    page: SettingsPage,
    index: Int,
    selected: Boolean,
    expressive: Boolean,
    subtitle: String = page.subtitle,
    id: String? = page.name.lowercase(),
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when (index % 3) {
        0 -> cs.primaryContainer to cs.onPrimaryContainer
        1 -> cs.secondaryContainer to cs.onSecondaryContainer
        else -> cs.tertiaryContainer to cs.onTertiaryContainer
    }
    val spec = remember(page, expressive) { if (expressive) WavySpec.of(page.shape) else WavySpec.Circle }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val rot by animateFloatAsState(if (pressed) 40f else 0f, spring(dampingRatio = 0.5f, stiffness = 300f), label = "tileRot")
    // the selected item (two panes on a tablet) — primaryContainer and 16 dp on all corners, as in the M3 list specification
    val corner = animateDpAsState(if (pressed) 22.dp else if (selected) 16.dp else 4.dp, spring(dampingRatio = 0.6f, stiffness = 700f), label = "tileCorner")
    val tileBg = androidx.compose.animation.animateColorAsState(if (selected) cs.primaryContainer else cs.surfaceBright, label = "tileBg")

    val currentTargetId = LocalTargetSettingId.current
    val clearTarget = LocalClearTarget.current
    val scrollState = LocalSettingsScrollState.current
    val isTarget = currentTargetId != null && id != null && currentTargetId == id

    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val coroutineScope = rememberCoroutineScope()
    var isHighlighted by rememberSaveable(currentTargetId, id) { mutableStateOf(isTarget) }
    var scrolledToTarget by remember { mutableStateOf(false) }
    val highlightAnim = remember { Animatable(0f) }

    LaunchedEffect(isHighlighted) {
        if (isHighlighted) {
            kotlinx.coroutines.delay(180)
            repeat(3) {
                highlightAnim.animateTo(0.28f, animationSpec = tween(200))
                highlightAnim.animateTo(0f, animationSpec = tween(200))
            }
            isHighlighted = false
            clearTarget()
        }
    }

    val highlightColor = cs.primary.copy(alpha = highlightAnim.value)

    Row(
        Modifier.fillMaxWidth()
            .bringIntoViewRequester(bringIntoViewRequester)
            .onGloballyPositioned { coordinates ->
                if (isHighlighted && !scrolledToTarget && scrollState != null) {
                    scrolledToTarget = true
                    coroutineScope.launch {
                        val rowY = coordinates.positionInParent().y
                        val target = (rowY - 250f).coerceIn(0f, scrollState.maxValue.toFloat())
                        scrollState.animateScrollTo(target.roundToInt())
                    }
                }
            }
            .roundedLayer { corner.value }
            .drawBehind { drawRect(tileBg.value) }
            .background(highlightColor)
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(Modifier.size(46.dp).wavyBackground(spec, bg) { rot }, contentAlignment = Alignment.Center) {
            Icon(page.icon, null, tint = fg, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr(page.title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = cs.onSurface)
            Text(tr(subtitle), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant.copy(alpha = 0.75f))
    }
}

// ----------------------------------------------------------------------- colour picking

internal val SWATCHES = listOf(
    0xFF6750A4, 0xFF8E4EC6, 0xFFB5338A, 0xFFD32F5B, 0xFFE5484D, 0xFFF76B15,
    0xFFFFA000, 0xFFE2B714, 0xFF8BC34A, 0xFF30A46C, 0xFF12A594, 0xFF00A2C7,
    0xFF0090FF, 0xFF3E63DD, 0xFF5B5BD6, 0xFF795548, 0xFF607D8B, 0xFF1C1B1F
).map { it.toInt() }

/** A colour shown as a wavy badge with a tick when selected. */
@Composable
internal fun ColorDot(color: Color, selected: Boolean, size: Dp = 44.dp, onClick: () -> Unit) {
    val full = KeyboardPrefs.observe().value.shapeAmount == ShapeAmount.FULL
    val spec = remember(full) { if (full) WavySpec(ShapeProfile.SINE, 9, 0.07f) else WavySpec.Circle }
    val scale by animateFloatAsState(if (selected) 1f else 0.86f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "dotScale")
    val rot by animateFloatAsState(if (selected) 40f else 0f, spring(dampingRatio = 0.6f, stiffness = 200f), label = "dotRot")
    Box(
        Modifier.size(size).graphicsLayer {
            scaleX = scale
            scaleY = scale
        }.wavyBackground(if (selected) spec else WavySpec.Circle, color) { rot }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (selected) Icon(Icons.Rounded.Check, null, tint = contentColorFor(color), modifier = Modifier.size(20.dp))
    }
}

/** A bar with a gradient and a thumb: a tap or drag sets the value 0..1. */
@Composable
internal fun GradientBar(value: Float, brush: Brush, thumb: Color, onChange: (Float) -> Unit) {
    val cb by rememberUpdatedState(onChange)
    Box(
        Modifier.fillMaxWidth().height(32.dp).clip(CircleShape).background(brush)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    cb((down.position.x / w).coerceIn(0f, 1f))
                    while (true) {
                        val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        ch.consume()
                        cb((ch.position.x / w).coerceIn(0f, 1f))
                    }
                }
            }
            .drawWithContent {
                drawContent()
                val r = size.height / 2f
                val x = r + (size.width - 2 * r) * value.coerceIn(0f, 1f)
                drawCircle(Color.White, r - 3.dp.toPx(), Offset(x, r))
                drawCircle(thumb, r - 7.dp.toPx(), Offset(x, r))
            }
    )
}

internal fun hsvColor(h: Float, s: Float, v: Float): Color = Color(AndroidColor.HSVToColor(floatArrayOf(h, s, v)))

@Composable
internal fun ColorPickerDialog(
    title: String,
    initial: Int,
    allowAuto: Boolean,
    onDismiss: () -> Unit,
    withAlpha: Boolean = false,
    autoLabel: String = "Auto",
    onPick: (Int) -> Unit
) {
    val start = remember { FloatArray(3).also { AndroidColor.colorToHSV(if (initial == 0) 0xFF6750A4.toInt() else initial, it) } }
    var h by remember { mutableFloatStateOf(start[0]) }
    var s by remember { mutableFloatStateOf(start[1]) }
    var v by remember { mutableFloatStateOf(start[2]) }
    var alpha by remember { mutableFloatStateOf(if (initial == 0 || !withAlpha) 1f else (initial ushr 24) / 255f) }
    val color = hsvColor(h, s, v).copy(alpha = alpha)
    var hex by remember { mutableStateOf(String.format("%06X", color.toArgb() and 0xFFFFFF)) }
    fun setFrom(argb: Int) {
        val t = FloatArray(3)
        AndroidColor.colorToHSV(argb, t)
        h = t[0]; s = t[1]; v = t[2]
        hex = String.format("%06X", argb and 0xFFFFFF)
    }
    fun syncHex() {
        hex = String.format("%06X", hsvColor(h, s, v).toArgb() and 0xFFFFFF)
    }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val spec = remember { WavySpec(ShapeProfile.SINE, 12, 0.06f) }
                    Box(Modifier.size(72.dp).wavyBackground(spec, color), contentAlignment = Alignment.Center) {
                        Text(tr("Aa"), color = contentColorFor(color), fontWeight = FontWeight.ExtraBold, fontSize = 22.sp)
                    }
                    OutlinedTextField(
                        value = hex,
                        onValueChange = { t ->
                            val clean = t.removePrefix("#").uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                            hex = clean
                            if (clean.length == 6) {
                                val argb = (0xFF000000 or clean.toLong(16)).toInt()
                                val tmp = FloatArray(3)
                                AndroidColor.colorToHSV(argb, tmp)
                                h = tmp[0]; s = tmp[1]; v = tmp[2]
                            }
                        },
                        prefix = { Text("#") },
                        singleLine = true,
                        label = { Text("HEX") },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(tr("Hue"), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                GradientBar(h / 360f, remember { Brush.horizontalGradient((0..6).map { hsvColor(it * 60f, 1f, 1f) }) }, hsvColor(h, 1f, 1f)) {
                    h = it * 360f
                    syncHex()
                }
                Text(tr("Saturation"), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                GradientBar(s, Brush.horizontalGradient(listOf(hsvColor(h, 0f, v), hsvColor(h, 1f, v))), color) {
                    s = it
                    syncHex()
                }
                Text(tr("Brightness"), style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                GradientBar(v, Brush.horizontalGradient(listOf(Color.Black, hsvColor(h, s, 1f))), color) {
                    v = it
                    syncHex()
                }
                if (withAlpha) {
                    Text(tr("Opacity") + " · ${(alpha * 100).roundToInt()}%", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                    GradientBar(alpha, Brush.horizontalGradient(listOf(hsvColor(h, s, v).copy(alpha = 0f), hsvColor(h, s, v))), color) { alpha = it }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SWATCHES.chunked(6).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { c -> ColorDot(Color(c), c == color.copy(alpha = 1f).toArgb(), 38.dp) { setFrom(c) } }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onPick(color.toArgb()) }) { Text(tr("Done")) } },
        dismissButton = {
            Row {
                if (allowAuto) TextButton(onClick = { onPick(0) }) { Text(tr(autoLabel)) }
                TextButton(onClick = onDismiss) { Text(tr("Cancel")) }
            }
        }
    )
}

/** An "item → colour" row; "Auto" shows the theme colour as a dashed outline. */
@Composable
internal fun ColorRow(title: String, value: Int, auto: Color, onClick: () -> Unit) {
    if (filterHidden(title)) return
    val cs = MaterialTheme.colorScheme
    GroupItem(onClick = onClick) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            val shown = if (value == 0) auto else Color(value)
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(shown)
                    .border(1.dp, cs.outlineVariant, RoundedCornerShape(14.dp))
            )
            Column(Modifier.weight(1f)) {
                Text(tr(title), style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                Text(
                    if (value == 0) tr("Auto (from theme)") else "#" + String.format("%06X", value and 0xFFFFFF),
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant
                )
            }
            Icon(Icons.Rounded.Edit, null, tint = cs.onSurfaceVariant)
        }
    }
}

@Composable
internal fun TextInputDialog(title: String, initial: String, hint: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true,
                placeholder = { Text(tr(hint)) }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { Button(onClick = { onDone(text.trim()) }) { Text(tr("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

@Composable
internal fun InfoCard(icon: ImageVector, text: String) {
    if (filterHidden(text)) return
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(cs.secondaryContainer.copy(alpha = 0.75f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(cs.secondary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = cs.onSecondaryContainer, modifier = Modifier.size(20.dp))
        }
        Text(tr(text), style = MaterialTheme.typography.bodyMedium, color = cs.onSecondaryContainer)
    }
}

// --------------------------------------------------------------------------- custom language files

/**
 * "Import a language file" and "Paste the language JSON": adds user languages of any language.
 * onImported receives the languages that were added, with their ids.
 */
@Composable
internal fun LanguageImportActions(onImported: (List<KeyboardLanguage>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var paste by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }

    fun import(text: String) {
        scope.launch {
            runCatching { Languages.importFile(context, text) }
                .onSuccess {
                    Toast.makeText(
                        context,
                        tr("Language imported: {0}", it.joinToString(", ") { l -> l.displayTitle() }),
                        Toast.LENGTH_SHORT
                    ).show()
                    pasteText = ""
                    paste = false
                    onImported(it)
                }
                .onFailure { e ->
                    Toast.makeText(context, tr("Couldn't import the language: {0}", e.message ?: "?"), Toast.LENGTH_LONG).show()
                }
        }
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            }
            if (text.isNullOrBlank()) Toast.makeText(context, tr("Couldn't read the file"), Toast.LENGTH_SHORT).show()
            else import(text)
        }
    }

    @Composable
    fun ImportRow(icon: ImageVector, title: String, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Text(tr(title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
    }

    ImportRow(Icons.Rounded.FileOpen, "Import a language file (.json)") {
        fileLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
    }
    ImportRow(Icons.Rounded.ContentPaste, "Paste the language JSON instead") { paste = true }

    if (paste) {
        AlertDialog(
            onDismissRequest = { paste = false },
            title = { Text(tr("Paste the language JSON")) },
            text = {
                OutlinedTextField(
                    value = pasteText,
                    onValueChange = { pasteText = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
                    placeholder = {
                        Text(tr("Example:\n{ \"id\": \"de\", \"name\": \"Deutsch\", \"label\": \"DE\", \"locale\": \"de-DE\",\n\"rows\": [\"qwertzuiop\", \"asdfghjkl\", \"yxcvbnm\"] }"))
                    },
                    shape = RoundedCornerShape(16.dp)
                )
            },
            confirmButton = {
                Button(onClick = { import(pasteText) }, enabled = pasteText.isNotBlank()) { Text(tr("Import")) }
            },
            dismissButton = { TextButton(onClick = { paste = false }) { Text(tr("Cancel")) } }
        )
    }
}

// --------------------------------------------------------------------------- conditional draggable fast scrollbar

/**
 * Shared state holder allowing pages inside the main settings scroll container (such as My dictionary)
 * to supply a live section letter bubble while the user drags the fast-scroll thumb.
 */
internal val LocalFastScrollLetters = compositionLocalOf<MutableState<List<String>>> {
    error("LocalFastScrollLetters not provided")
}

/**
 * Sleek, borderless vertical fast-scroll thumb for [ScrollState] containers.
 * Hidden whenever content fits within the viewport threshold; fades in on scroll/drag
 * and auto-hides after idle. Supports dragging to scrub rapidly with an optional letter bubble.
 */
@Composable
internal fun BoxScope.ConditionalFastScrollbar(
    scrollState: ScrollState,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    letters: List<String> = emptyList(),
    viewportThresholdPx: Int = 80
) {
    val maxScroll = scrollState.maxValue
    if (maxScroll <= viewportThresholdPx) return

    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(scrollState.isScrollInProgress, dragging) {
        if (scrollState.isScrollInProgress || dragging) {
            visible = true
        } else {
            delay(1200L)
            visible = false
        }
    }

    val alpha by animateFloatAsState(
        targetValue = if (visible || dragging) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible || dragging) 140 else 320),
        label = "fastScrollAlpha"
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (dragging) 8.dp else 5.dp,
        animationSpec = tween(140),
        label = "fastScrollWidth"
    )

    val fraction = (scrollState.value.toFloat() / maxScroll.coerceAtLeast(1)).coerceIn(0f, 1f)
    val activeLetter = remember(fraction, letters) {
        if (letters.isEmpty()) null
        else {
            val idx = (fraction * (letters.size - 1)).roundToInt().coerceIn(0, letters.lastIndex)
            letters[idx].firstOrNull()?.uppercaseChar()?.toString()
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(top = topPadding + 6.dp, bottom = bottomPadding + 6.dp, end = 2.dp)
            .width(32.dp)
    ) {
        val density = LocalDensity.current
        val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val thumbHeightDp = 44.dp
        val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
        val usablePx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val thumbOffsetY = usablePx * fraction

        if (dragging && activeLetter != null) {
            Surface(
                shape = CircleShape,
                color = cs.primaryContainer,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .offset { IntOffset(x = (-54.dp.roundToPx()), y = thumbOffsetY.roundToInt()) }
                    .size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = activeLetter,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onPrimaryContainer
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { this.alpha = alpha }
                .pointerInput(maxScroll, usablePx) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            val f = ((offset.y - thumbHeightPx / 2f) / usablePx).coerceIn(0f, 1f)
                            scope.launch { scrollState.scrollTo((f * maxScroll).roundToInt()) }
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            val f = ((change.position.y - thumbHeightPx / 2f) / usablePx).coerceIn(0f, 1f)
                            scope.launch { scrollState.scrollTo((f * maxScroll).roundToInt()) }
                        }
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = 0, y = thumbOffsetY.roundToInt()) }
                    .width(thumbWidth)
                    .height(thumbHeightDp)
                    .clip(CircleShape)
                    .background(if (dragging) cs.primary.copy(alpha = 0.88f) else cs.onSurfaceVariant.copy(alpha = 0.42f))
            )
        }
    }
}

/**
 * Sleek, borderless vertical fast-scroll thumb for [LazyListState] pickers and long lists.
 * Hidden automatically when all items fit inside the viewport.
 */
@Composable
internal fun BoxScope.ConditionalLazyFastScrollbar(
    listState: LazyListState,
    totalItems: Int,
    letterForIndex: ((Int) -> String?)? = null
) {
    val canScroll by remember {
        derivedStateOf { listState.canScrollForward || listState.canScrollBackward }
    }
    if (!canScroll || totalItems <= 1) return

    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(listState.isScrollInProgress, dragging) {
        if (listState.isScrollInProgress || dragging) {
            visible = true
        } else {
            delay(1200L)
            visible = false
        }
    }

    val alpha by animateFloatAsState(
        targetValue = if (visible || dragging) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible || dragging) 140 else 320),
        label = "lazyFastScrollAlpha"
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (dragging) 8.dp else 5.dp,
        animationSpec = tween(140),
        label = "lazyFastScrollWidth"
    )

    val visibleCount = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
    val maxIndex = (totalItems - visibleCount).coerceAtLeast(1)
    val fraction = (listState.firstVisibleItemIndex.toFloat() / maxIndex).coerceIn(0f, 1f)
    val activeLetter = remember(listState.firstVisibleItemIndex, totalItems) {
        letterForIndex?.invoke(listState.firstVisibleItemIndex.coerceIn(0, (totalItems - 1).coerceAtLeast(0)))
            ?.firstOrNull()?.uppercaseChar()?.toString()
    }

    BoxWithConstraints(
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(top = 4.dp, bottom = 4.dp, end = 2.dp)
            .width(28.dp)
    ) {
        val density = LocalDensity.current
        val trackHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val thumbHeightDp = 36.dp
        val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
        val usablePx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
        val thumbOffsetY = usablePx * fraction

        if (dragging && activeLetter != null) {
            Surface(
                shape = CircleShape,
                color = cs.primaryContainer,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .offset { IntOffset(x = (-48.dp.roundToPx()), y = thumbOffsetY.roundToInt()) }
                    .size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = activeLetter,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = cs.onPrimaryContainer
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { this.alpha = alpha }
                .pointerInput(totalItems, usablePx) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            val f = ((offset.y - thumbHeightPx / 2f) / usablePx).coerceIn(0f, 1f)
                            val target = (f * maxIndex).roundToInt().coerceIn(0, (totalItems - 1).coerceAtLeast(0))
                            scope.launch { listState.scrollToItem(target) }
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            val f = ((change.position.y - thumbHeightPx / 2f) / usablePx).coerceIn(0f, 1f)
                            val target = (f * maxIndex).roundToInt().coerceIn(0, (totalItems - 1).coerceAtLeast(0))
                            scope.launch { listState.scrollToItem(target) }
                        }
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset { IntOffset(x = 0, y = thumbOffsetY.roundToInt()) }
                    .width(thumbWidth)
                    .height(thumbHeightDp)
                    .clip(CircleShape)
                    .background(if (dragging) cs.primary.copy(alpha = 0.88f) else cs.onSurfaceVariant.copy(alpha = 0.42f))
            )
        }
    }
}
