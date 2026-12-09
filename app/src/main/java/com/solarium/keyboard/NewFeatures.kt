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

    SettingsSection("Recent highlights") {
        ActionItem(
            Icons.Rounded.Brush,
            "Theming & visual polish",
            "Separate colour palettes for menus and the keyboard surface, a dedicated keyboard colour picker, manual number entry on sliders, rounded pill keys for Shift, Symbols, Delete, and Enter, bubbly pill styling for Microphone with matching colours, and a steady letters backdrop with lively motion when switching to symbols.",
            onClick = { onNavigate(SettingsPage.THEMES) }
        )
        ActionItem(
            Icons.Rounded.GridView,
            "Layout & geometry",
            "Pinned 1–0 number row across Letters, Symbols, and Symbols 2 with balanced special-character backfilling, plus locked height, row geometry, and alignment across page switches with zero stretching.",
            onClick = { onNavigate(SettingsPage.LAYOUT) }
        )
        ActionItem(
            Icons.Rounded.Navigation,
            "Typing & cursor control",
            "Omnidirectional free-roam cursor movement and two-way Shift + Spacebar text selection alongside Shift double-tap Caps Lock and new-sentence autocorrect.",
            onClick = { onNavigate(SettingsPage.GESTURES) }
        )
    }

    SettingsSection("Core features included") {
        ActionItem(
            Icons.Rounded.Extension,
            "Customisation & mods",
            "Material You theming from your wallpaper or any colour you choose, custom button rearrangement and emoji-tab icons, and JavaScript mods for custom panels, buttons, keys, events, and suggestions.",
            onClick = { onNavigate(SettingsPage.PLUGINS) }
        )
        ActionItem(
            Icons.Rounded.Language,
            "Languages & emoji",
            "Multi-language typing with frequency dictionaries, Pinyin, Kana, Hangul, and Telex, plus full Unicode 16 emoji with search and built-in styles.",
            onClick = { onNavigate(SettingsPage.LANGUAGES) }
        )
        ActionItem(
            Icons.Rounded.Gesture,
            "Gestures & everyday tools",
            "Omnidirectional spacebar swipe cursor control, Backspace swipe word deletion, Shift + Spacebar text selection, adaptive suggestions and auto-correction that learn your words, translator, GIFs, clipboard, and voice input.",
            onClick = { onNavigate(SettingsPage.GESTURES) }
        )
        ActionItem(
            Icons.Rounded.Category,
            "Categorised settings & path search",
            "Clear categories in the settings menu so you can find options faster, alongside a search memory feature that displays the exact path whenever you search.",
            onClick = { onNavigate(SettingsPage.HOME) }
        )
        ActionItem(
            Icons.Rounded.History,
            "Scroll position memory",
            "Remembers your last scroll position, bringing you right back to where you left off when you return to a screen.",
            onClick = { onNavigate(SettingsPage.SIZE) }
        )
        ActionItem(
            Icons.Rounded.Search,
            "Updated emoji search bar",
            "Refreshed the emoji search bar section for quicker, cleaner discovery.",
            onClick = { onNavigate(SettingsPage.EMOJI_STYLE) }
        )
        ActionItem(
            Icons.Rounded.Translate,
            "Universal language selection",
            "Select and manage languages universally across the entire app.",
            onClick = { onNavigate(SettingsPage.LANGUAGES) }
        )
        ActionItem(
            Icons.Rounded.Animation,
            "Smoother animations & bug fixes",
            "Tweaked interface animations for a noticeably smoother feel, squashed several bugs, and polished the whole app.",
            onClick = { onNavigate(SettingsPage.ANIMATIONS) }
        )
        ActionItem(
            Icons.Rounded.DataArray,
            "Paired symbols support",
            "Automatic pairing and quick-access support for matching delimiters and quotation marks, keeping the cursor positioned neatly inside the pair for faster typing.",
            onClick = { onNavigate(SettingsPage.TYPING) }
        )
        ActionItem(
            Icons.Rounded.AutoAwesome,
            "And many more",
            "Continuous updates bringing state-of-the-art keyboard performance, customization, and seamless typing experiences.",
            onClick = { onNavigate(SettingsPage.HOME) }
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
