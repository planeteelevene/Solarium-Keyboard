package com.solarium.keyboard

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

// ============================================================================
// ANIMATIONS
// A key press is described by a single "formula": how much the key squashes in width and height,
// how it shifts, rotates and fades, and how springily it returns. The built-in animations are such
// formulas, and custom ones are assembled with sliders. Separately: the speed of all animations, the
// key popup and the transitions between panels.
// ============================================================================

data class PressAnim(
    val id: String,
    val title: String,
    val scaleX: Float = 0.94f,
    val scaleY: Float = 0.94f,
    /** Vertical shift, dp: positive — down (pressed in), negative — up (a hop). */
    val lift: Float = 0f,
    val rotate: Float = 0f,
    val alpha: Float = 1f,
    /** Return bounciness: 0.2 swings for a long time, 1 — no oscillation. */
    val damping: Float = 0.5f,
    /** Return speed (spring stiffness). */
    val stiffness: Float = 600f,
    val custom: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("sx", scaleX.toDouble()).put("sy", scaleY.toDouble())
        .put("lift", lift.toDouble()).put("rot", rotate.toDouble()).put("alpha", alpha.toDouble())
        .put("damping", damping.toDouble()).put("stiffness", stiffness.toDouble())

    companion object {
        fun fromJson(o: JSONObject) = PressAnim(
            id = o.optString("id"), title = o.optString("title", "Custom"),
            scaleX = o.optDouble("sx", 0.94).toFloat().coerceIn(0.5f, 1.5f),
            scaleY = o.optDouble("sy", 0.94).toFloat().coerceIn(0.5f, 1.5f),
            lift = o.optDouble("lift", 0.0).toFloat().coerceIn(-16f, 16f),
            rotate = o.optDouble("rot", 0.0).toFloat().coerceIn(-45f, 45f),
            alpha = o.optDouble("alpha", 1.0).toFloat().coerceIn(0.1f, 1f),
            damping = o.optDouble("damping", 0.5).toFloat().coerceIn(0.15f, 1f),
            stiffness = o.optDouble("stiffness", 600.0).toFloat().coerceIn(100f, 3000f),
            custom = true
        )
    }
}

object Anims {
    val presets = listOf(
        // keep the return short: every animation frame redraws the whole keyboard, long swings heated the phone
        PressAnim("scale", "Squash", 0.94f, 0.94f, damping = 0.8f, stiffness = 1400f),
        PressAnim("jelly", "Jelly", 1.07f, 0.93f, damping = 0.45f, stiffness = 1100f),
        PressAnim("bounce", "Spring", 1.07f, 1.07f, damping = 0.55f, stiffness = 1200f),
        PressAnim("sink", "Sink", 0.98f, 0.98f, lift = 2.5f, damping = 0.85f, stiffness = 1400f),
        PressAnim("pop", "Pop", 1.1f, 1.1f, lift = -5f, damping = 0.5f, stiffness = 1000f),
        PressAnim("squish", "Squish", 1.12f, 0.82f, lift = 2f, damping = 0.5f, stiffness = 1000f),
        PressAnim("tilt", "Tilt", 0.95f, 0.95f, rotate = -6f, damping = 0.55f, stiffness = 1000f),
        PressAnim("fade", "Fade", 0.97f, 0.97f, alpha = 0.5f, damping = 1f, stiffness = 1200f),
        PressAnim("twist", "Twirl", 0.87f, 0.87f, lift = -3f, rotate = 16f, damping = 0.56f, stiffness = 1250f),
        PressAnim("stretch", "Stretch", 0.83f, 1.19f, lift = -2f, damping = 0.48f, stiffness = 1150f),
        PressAnim("none", "No animation", 1f, 1f, damping = 1f, stiffness = 1500f)
    )

    /** The theme’s animation — the same formula as the built-in ones. */
    fun fromEffect(e: PressEffect?, pressScale: Float?): PressAnim = when (e) {
        PressEffect.JELLY -> presets[1]
        PressEffect.BOUNCE -> presets[2].let { if (pressScale != null) it.copy(scaleX = pressScale, scaleY = pressScale) else it }
        PressEffect.SINK -> presets[3]
        PressEffect.NONE -> presets.last()
        else -> presets[0].let { if (pressScale != null) it.copy(scaleX = pressScale, scaleY = pressScale) else it }
    }

    @Volatile private var parsedRaw = ""
    @Volatile private var parsed: List<PressAnim> = emptyList()

    fun custom(settings: KeyboardSettings): List<PressAnim> {
        val raw = settings.customAnims
        if (raw != parsedRaw) {
            parsed = runCatching {
                val a = JSONArray(raw.ifBlank { "[]" })
                (0 until a.length()).map { PressAnim.fromJson(a.getJSONObject(it)) }
            }.getOrDefault(emptyList())
            parsedRaw = raw
        }
        return parsed
    }

    fun all(settings: KeyboardSettings): List<PressAnim> = cached(settings)

    /** Cached list and id→animation map: forKey runs for every key, and the list used to be rebuilt each time. */
    @Volatile private var allRaw = ""
    @Volatile private var allCached: List<PressAnim> = presets
    @Volatile private var byId: Map<String, PressAnim> = presets.associateBy { it.id }

    private fun cached(settings: KeyboardSettings): List<PressAnim> {
        val raw = settings.customAnims
        if (raw != allRaw) {
            val list = presets + custom(settings)
            val map = HashMap<String, PressAnim>(list.size * 2)
            // on duplicate ids the first one wins, as firstOrNull did before
            list.forEach { map.putIfAbsent(it.id, it) }
            byId = map
            allCached = list
            allRaw = raw
        }
        return allCached
    }

    /** Press animation for a key: the one chosen in settings or the theme’s. */
    fun forKey(settings: KeyboardSettings, style: KeyStyle?): PressAnim {
        cached(settings)
        val id = settings.animPress
        if (id != "THEME") byId[id]?.let { return it }
        return fromEffect(style?.press, style?.pressScale)
    }

    fun saveCustom(context: android.content.Context, settings: KeyboardSettings, anim: PressAnim?, removeId: String? = null) {
        val list = custom(settings).filter { it.id != (anim?.id ?: removeId) }.toMutableList()
        if (anim != null) list += anim.copy(custom = true)
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        KeyboardPrefs.edit(context) {
            putString("custom_anims", a.toString())
            if (anim != null) putString("anim_press", anim.id)
            else if (settings.animPress == removeId) putString("anim_press", "THEME")
        }
    }

    fun exportCustom(settings: KeyboardSettings): String = JSONObject()
        .put("format", "expressive-keyboard-animations")
        .put("version", 1)
        .put("animations", JSONArray(custom(settings).map { it.toJson() }))
        .toString(2)

    fun importCustom(context: Context, json: String): Int {
        val text = json.removePrefix("\uFEFF").trim()
        val entries = if (text.startsWith("[")) JSONArray(text) else {
            val document = JSONObject(text)
            if (document.has("animations")) document.getJSONArray("animations") else JSONArray().put(document)
        }
        require(entries.length() in 1..100) { "Expected 1–100 animations" }
        val existing = custom(KeyboardPrefs.current(context)).associateByTo(linkedMapOf()) { it.id }
        val reserved = presets.mapTo(hashSetOf("THEME")) { it.id }
        val imported = List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            require(listOf("sx", "sy", "lift", "rot", "alpha").any(entry::has)) { "Invalid animation" }
            val animation = PressAnim.fromJson(entry)
            require(listOf(animation.scaleX, animation.scaleY, animation.lift, animation.rotate,
                animation.alpha, animation.damping, animation.stiffness).all(Float::isFinite)) { "Invalid animation values" }
            val id = animation.id.takeIf { it.isNotBlank() && it.length <= 128 && it !in reserved }
                ?: "custom.${java.util.UUID.randomUUID()}"
            animation.copy(id = id, title = animation.title.take(24).ifBlank { tr("My animation") })
        }
        imported.forEach { existing[it.id] = it }
        KeyboardPrefs.edit(context) { putString("custom_anims", JSONArray(existing.values.map { it.toJson() }).toString()) }
        return imported.size
    }

    /** a — press progress (may overshoot past 1 or dip below 0 with bouncy animations). */
    fun apply(scope: androidx.compose.ui.graphics.GraphicsLayerScope, anim: PressAnim, a: Float, strength: Float) {
        val k = a * strength
        scope.scaleX = 1f + (anim.scaleX - 1f) * k
        scope.scaleY = 1f + (anim.scaleY - 1f) * k
        if (anim.lift != 0f) scope.translationY = anim.lift * scope.density * k
        if (anim.rotate != 0f) scope.rotationZ = anim.rotate * k
        if (anim.alpha < 1f) scope.alpha = (1f - (1f - anim.alpha) * k.coerceIn(0f, 1f)).coerceIn(0f, 1f)
    }
}

// ----------------------------------------------------------------------- settings screen

/** A sample key: tap it and the animation plays. */
@Composable
internal fun AnimSample(anim: PressAnim, speed: Float, strength: Float, selected: Boolean, label: String, onClick: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val a = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Column(
        Modifier.width(92.dp).clip(RoundedCornerShape(20.dp))
            .background(if (selected) cs.primaryContainer else cs.surfaceContainerHigh)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier.size(48.dp)
                .graphicsLayer { Anims.apply(this, anim, a.value, strength) }
                .clip(RoundedCornerShape(14.dp))
                .background(if (selected) cs.primary else cs.secondaryContainer)
                .pointerInput(anim, speed) {
                    awaitEachGesture {
                        awaitFirstDown()
                        scope.launch(start = CoroutineStart.UNDISPATCHED) {
                            a.snapTo(0.6f)
                            a.animateTo(1f, spring(dampingRatio = 1f, stiffness = 3500f * speed * speed))
                        }
                        while (true) {
                            val ev = awaitPointerEvent()
                            if (ev.changes.none { it.pressed }) break
                        }
                        scope.launch { a.animateTo(0f, spring(dampingRatio = anim.damping, stiffness = anim.stiffness * speed * speed)) }
                        onClick?.invoke()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text("A", color = if (selected) cs.onPrimary else cs.onSecondaryContainer, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        Text(
            tr(label), style = MaterialTheme.typography.labelMedium, color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
            maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
internal fun AnimationsPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val fileScope = rememberCoroutineScope()
    val importAnimations = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) fileScope.launch {
            val result = runCatching {
                val json = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader().use { reader ->
                        val buffer = CharArray(8192)
                        buildString {
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(length + count <= 1_048_576) { "Animation file is too large" }
                                appendRange(buffer, 0, count)
                            }
                        }
                    }
                }
                Anims.importCustom(context, json)
            }
            result.onSuccess { Toast.makeText(context, tr("Imported animations: {0}", it), Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(context, tr("Error: {0}", it.message), Toast.LENGTH_LONG).show() }
        }
    }
    val exportAnimations = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) fileScope.launch {
            val json = Anims.exportCustom(KeyboardPrefs.current(context))
            val saved = withContext(Dispatchers.IO) {
                runCatching { requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(json) } }.isSuccess
            }
            Toast.makeText(context, tr(if (saved) "File saved" else "Couldn’t save"), Toast.LENGTH_SHORT).show()
        }
    }
    var editing by remember { mutableStateOf<PressAnim?>(null) }
    val speed = settings.pressAnimSpeed
    InfoCard(Icons.Rounded.Animation, "Tap any sample key to see its animation. “As in theme” gives each theme its own press animation.")
    SettingsSection("Key press") {
        GroupItem {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val themeAnim = Anims.fromEffect(PluginRepository.activeSkin(settings)?.styleFor(KeyType.CHARACTER, "a")?.press, null)
                AnimSample(themeAnim, speed, settings.pressAnimation.coerceAtLeast(0.3f), settings.animPress == "THEME", "As in theme") {
                    KeyboardPrefs.edit(context) { putString("anim_press", "THEME") }
                }
                Anims.all(settings).forEach { anim ->
                    AnimSample(anim, speed, settings.pressAnimation.coerceAtLeast(0.3f), settings.animPress == anim.id, anim.title) {
                        KeyboardPrefs.edit(context) { putString("anim_press", anim.id) }
                    }
                }
            }
        }
        SliderItem(
            icon = Icons.Rounded.Animation, title = "Press animation strength",
            value = settings.pressAnimation, range = 0f..2f,
            format = { if (it < 0.05f) tr("Off") else "${(it * 100).roundToInt()}%" },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("press_animation", if (v < 0.05f) 0f else v) } }
        )
        SliderItem(
            icon = Icons.Rounded.Speed, title = "Key press speed",
            value = settings.pressAnimSpeed, range = 0.5f..2f,
            format = { String.format("×%.1f", it) },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("press_anim_speed", v) } }
        )
    }
    SettingsSection("Custom animations") {
        ActionItem(Icons.Rounded.FileOpen, "Import animations", null,
            onClick = { importAnimations.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
        if (Anims.custom(settings).isNotEmpty()) {
            ActionItem(Icons.Rounded.Download, "Export animations", null,
                onClick = { exportAnimations.launch("expressive-animations.json") })
        }
        Anims.custom(settings).forEach { anim ->
            ActionItem(Icons.Rounded.AutoAwesome, anim.title, animSummary(anim), onClick = { editing = anim }, trailing = {
                IconButton(onClick = { Anims.saveCustom(context, settings, null, anim.id) }) {
                    Icon(Icons.Rounded.DeleteOutline, tr("Delete"), tint = MaterialTheme.colorScheme.error)
                }
            })
        }
        ActionItem(Icons.Rounded.Add, "Create an animation", "Squash, shift, rotation, transparency and bounce — all with sliders", onClick = {
            editing = PressAnim("custom.${System.currentTimeMillis()}", tr("My animation"), custom = true)
        })
    }
    SettingsSection("Key popup") {
        ChoiceItem(
            Icons.Rounded.ChatBubbleOutline, "How it appears", null,
            listOf("POP" to "Spring", "ZOOM" to "From a point", "SLIDE" to "Slides in", "FADE" to "Fade in", "NONE" to "Instant"),
            settings.animPopup
        ) { v -> KeyboardPrefs.edit(context) { putString("anim_popup", v) } }
    }
    SettingsSection("Panels") {
        SliderItem(
            icon = Icons.Rounded.Speed, title = "Panel transition speed",
            value = settings.panelAnimSpeed, range = 0.5f..2f,
            format = { String.format("×%.1f", it) },
            onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("panel_anim_speed", v) } }
        )
        val power = context.getSystemService(android.os.PowerManager::class.java)
        val hiddenByPowerSaving = settings.panelAnimations &&
            !settings.forPower(power?.isPowerSaveMode == true).panelAnimations
        ChoiceItem(
            Icons.Rounded.Layers, "Transition between letters, symbols and panels", null,
            listOf(
                "CENTER" to "From centre", "SPLIT" to "Burst", "FOLD" to "Flip",
                "WAVE" to "Wave across the keys", "WAVE_SCALE" to "Wave with scaling",
                "CASCADE" to "Row cascade", "SWEEP" to "Rows to the side",
                "SCALE" to "Zoom", "SLIDE" to "Slide", "FADE" to "Fade in", "NONE" to "No animation"
            ),
            if (settings.panelAnimations) settings.animPanel else "NONE"
        ) { v ->
            KeyboardPrefs.edit(context) {
                putString("anim_panel", v)
                putBoolean("panel_animations", v != "NONE")
            }
        }
        if (hiddenByPowerSaving) {
            ActionItem(
                Icons.Rounded.Animation,
                "Enable transitions in power saving",
                "Power saving has switched off the panel animations",
                onClick = { KeyboardPrefs.edit(context) { putBoolean("eco_panels", false) } }
            )
        }
    }
    editing?.let { a -> AnimEditorDialog(a, settings, onDismiss = { editing = null }) { Anims.saveCustom(context, settings, it); editing = null } }
}

private fun animSummary(a: PressAnim): String = buildList {
    if (a.scaleX != 1f || a.scaleY != 1f) add(tr("size {0}×{1}", "%.2f".format(a.scaleX), "%.2f".format(a.scaleY)))
    if (a.lift != 0f) add(tr("offset {0} dp", a.lift.roundToInt()))
    if (a.rotate != 0f) add(tr("rotation {0}°", a.rotate.roundToInt()))
    if (a.alpha < 1f) add(tr("transparency {0}%", ((1f - a.alpha) * 100).roundToInt()))
}.joinToString(" · ").ifEmpty { tr("no changes") }

@Composable
private fun AnimEditorDialog(initial: PressAnim, settings: KeyboardSettings, onDismiss: () -> Unit, onSave: (PressAnim) -> Unit) {
    var a by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Custom animation")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    AnimSample(a, settings.pressAnimSpeed, 1f, true, "Tap", null)
                }
                OutlinedTextField(
                    value = a.title, onValueChange = { a = a.copy(title = it.take(24)) }, singleLine = true,
                    label = { Text(tr("Name")) }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
                )
                AnimSlider("Width", a.scaleX, 0.6f..1.4f, { "%.2f".format(it) }) { a = a.copy(scaleX = it) }
                AnimSlider("Height", a.scaleY, 0.6f..1.4f, { "%.2f".format(it) }) { a = a.copy(scaleY = it) }
                AnimSlider("Shift down / up", a.lift, -12f..12f, { "${it.roundToInt()} dp" }) { a = a.copy(lift = it) }
                AnimSlider("Rotation", a.rotate, -30f..30f, { "${it.roundToInt()}°" }) { a = a.copy(rotate = it) }
                AnimSlider("Visibility", a.alpha, 0.2f..1f, { "${(it * 100).roundToInt()}%" }) { a = a.copy(alpha = it) }
                AnimSlider("Bounciness (lower — swings for longer)", a.damping, 0.15f..1f, { "%.2f".format(it) }) { a = a.copy(damping = it) }
                AnimSlider("Return speed", a.stiffness, 150f..2000f, { "${it.roundToInt()}" }) { a = a.copy(stiffness = it) }
            }
        },
        confirmButton = { Button(onClick = { onSave(a.copy(title = a.title.ifBlank { tr("My animation") })) }) { Text(tr("Save")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } }
    )
}

@Composable
private fun AnimSlider(title: String, value: Float, range: ClosedFloatingPointRange<Float>, format: (Float) -> String, onChange: (Float) -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(tr(title), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            StepperValuePill(
                title = title,
                value = value,
                range = range,
                format = format,
                onValueChange = onChange
            )
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}
