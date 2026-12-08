package com.solarium.keyboard

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt

// The "What's new" and "Power saving" pages.

/** Keyboard size in landscape: available in both "Keys and buttons" and "What's new". */
@Composable
internal fun LandscapeScaleItem(settings: KeyboardSettings) {
    val context = LocalContext.current
    SliderItem(
        icon = Icons.Rounded.ScreenRotation, title = "Keyboard size in landscape",
        value = settings.landscapeScale, range = 0.7f..1.8f,
        format = { "${(it * 100).roundToInt()}%" },
        onCommit = { v -> KeyboardPrefs.edit(context) { putFloat("landscape_scale", v) } }
    )
}

@Composable
internal fun WhatsNewPage(onNavigate: (SettingsPage) -> Unit) {
    InfoCard(Icons.Rounded.NewReleases, tr("In version {0}", BuildConfig.VERSION_NAME.substringBefore('-')))
    SettingsSection("In this update") {
        ActionItem(
            Icons.Rounded.Vibration,
            "Tactile emoji category bar",
            "Every tab and icon in the emoji panel's bottom bar gives a light tick on tap, following your vibration settings.",
            onClick = { onNavigate(SettingsPage.EMOJI_STYLE) }
        )
        ActionItem(
            Icons.Rounded.Backspace,
            "Emoji panel ⌫ with haptics",
            "The delete button in the emoji panel now responds like a key press, respecting your haptics and sound settings.",
            onClick = { onNavigate(SettingsPage.EMOJI_STYLE) }
        )
        ActionItem(
            Icons.Rounded.Palette,
            "Refreshed Material 3 Expressive",
            "Smooth panel fades, a new bottom navigation (the classic list can be restored), a floating test field and a two-column theme gallery.",
            onClick = { onNavigate(SettingsPage.THEMES) }
        )
        ActionItem(
            Icons.Rounded.TextFields,
            "Separate “Font” and “Button shapes” sections",
            "Font and button shapes have moved to “Appearance”, “Plugins and mods” now sits beside “What’s new”, and “Power saving” is under “Keyboard”.",
            onClick = { onNavigate(SettingsPage.FONT) }
        )
        ActionItem(
            Icons.Rounded.Spellcheck,
            "Improved T9 and language model",
            "Personal trigram learning, sharper suggestions for Russian and English, and correction of run-together words.",
            onClick = { onNavigate(SettingsPage.TYPING) }
        )
        ActionItem(
            Icons.Rounded.ContentPaste,
            "Clipboard",
            "A pinned filter in the panel, hiding copied text as soon as you start typing, and reliable entry removal.",
            onClick = { onNavigate(SettingsPage.CLIPBOARD) }
        )
        ActionItem(
            Icons.Rounded.Swipe,
            "Space-bar cursor and faster ⌫",
            "Fixed the cursor speed on the space bar and added accelerated word-by-word deletion when ⌫ is held down.",
            onClick = { onNavigate(SettingsPage.GESTURES) }
        )
    }
}

@Composable
private fun EcoWhenItem(settings: KeyboardSettings) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { PowerState.update(context) }
    val on = when (settings.ecoWhen) {
        "ALWAYS" -> true
        "NEVER" -> false
        else -> PowerState.saver
    }
    ChoiceItem(
        Icons.Rounded.BatterySaver, "When to switch on", if (on) "Currently on" else "Currently off",
        listOf("SYSTEM" to "With the system", "ALWAYS" to "Always", "NEVER" to "Never"), settings.ecoWhen
    ) { v -> KeyboardPrefs.edit(context) { putString("eco_when", v) } }
}

@Composable
internal fun PowerPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    fun set(key: String, v: Boolean) = KeyboardPrefs.edit(context) { putBoolean(key, v) }
    SettingsSection(null) { EcoWhenItem(settings) }
    SettingsSection("What gets switched off") {
        ToggleItem(Icons.Rounded.BlurOn, "Blur and liquid glass", "Most noticeable on battery: app blur and the lenses on the keys", settings.ecoBlur) { set("eco_blur", it) }
        ToggleItem(Icons.Rounded.Animation, "Key-press animation", null, settings.ecoPress) { set("eco_press", it) }
        ToggleItem(Icons.Rounded.Animation, "Panel animations", null, settings.ecoPanels) { set("eco_panels", it) }
        ToggleItem(Icons.Rounded.Gesture, "Swipe-typing trail", null, settings.ecoTrail) { set("eco_trail", it) }
        ToggleItem(Icons.Rounded.TouchApp, "Pop-up letter on keypress", null, settings.ecoPreview) { set("eco_preview", it) }
        ToggleItem(Icons.Rounded.Vibration, "Vibration", null, settings.ecoHaptics) { set("eco_haptics", it) }
        ToggleItem(Icons.Rounded.VolumeUp, "Key-press sound", null, settings.ecoSound) { set("eco_sound", it) }
        ToggleItem(Icons.Rounded.Spellcheck, "Word suggestions", null, settings.ecoSuggestions) { set("eco_suggestions", it) }
    }
}
