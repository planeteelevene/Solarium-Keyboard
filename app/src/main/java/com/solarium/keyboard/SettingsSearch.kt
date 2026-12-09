package com.solarium.keyboard

/** Search over the settings on the main screen: an entry → the section it belongs to with its breadcrumb path. */
object SettingsSearch {
    private val index: List<Triple<String, SettingsPage, String>> = buildList {
        fun add(page: SettingsPage, vararg titles: String) = titles.forEach { add(Triple(it, page, page.title)) }
        add(SettingsPage.THEMES, "Minecraft", "Samsung", "Nothing", "Liquid glass", "Neumorphism", "Neon", "Theme settings",
            "Create a theme", "Your own theme", "Import a theme", "Key blur", "Glass grain", "Tint with my accent colour",
            "Light or dark", "Dark theme", "AMOLED", "Font in this theme", "Key corner radius in the theme")
        add(SettingsPage.ANIMATIONS, "Key press animation", "Key press animation strength", "Custom animations", "Create an animation", "Animation speed",
            "Key press speed", "Panel transition speed", "Import animations", "Export animations",
            "Popup above a key", "Transition between panels")
        add(SettingsPage.COLORS, "Accent colour", "Accent: Enter, Shift, key press, highlight", "Text on the accent", "App palette", "Keyboard palette",
            "Shadows react to tilt", "Letter keys", "Text on the letters", "Special keys",
            "Key opacity", "Key background", "Restore theme colours")
        add(SettingsPage.BACKGROUND, "Static photo blur", "Keyboard background", "Photo or video from the gallery",
            "Background placement", "Background width", "Background height", "Background scale", "Blur behind the keyboard",
            "Blur strength", "Pick a background", "Dimming", "Blur")
        add(SettingsPage.SIZE, "Key height", "Key corner radius", "Gap between keys", "Gap between rows",
            "Side padding", "Bottom padding", "One-handed mode", "Keyboard width", "Keyboard size in landscape",
            "Floating keyboard", "Floating keyboard width", "Floating keyboard key height")
        add(SettingsPage.KEYS, "Number row", "Key hints",
            "Popup letter on press", "Key outline", "Language switch button", "Emoji button", "Microphone button",
            "Top bar", "Suggestion row", "Editing panel", "Long-press on the toolbar button", "Long-press on the language button", "Key to the left of space", "Key to the right of space")
        add(SettingsPage.FONT, "Font", "Typeface", "Letter weight", "Letter size", "Load your own font")
        add(SettingsPage.BUTTON_SHAPES, "Button shape", "Number of waves", "Wave depth")
        add(SettingsPage.LAYOUT, "Custom key positions", "Swap places", "Restore as it was", "Symbol on a key", "Add a key")
        add(SettingsPage.TOOLBAR, "Toolbar button", "Buttons", "Default order")
        add(SettingsPage.EMOJI_STYLE, "Emoji size", "Emoji style", "Back to letters after emoji",
            "Custom emoji font", "Replace button icons", "Restore all icons")
        add(SettingsPage.MY_WORDS, "Add words", "Your own words", "User dictionary", "Diacritics", "Load a dictionary from a file", "Abbreviations", "Shortcuts", "Quick phrase")
        add(SettingsPage.POWER, "When to turn on", "Battery saving", "Key press animation", "Blur and liquid glass")
        add(SettingsPage.KEYS, "Button at the top right", "Full width for the suggestions", "Long-press popup appearance")
        add(SettingsPage.LONG_PRESS, "Symbols on long press", "Your own symbols", "Add or edit", "Restore standard symbols")
        add(SettingsPage.LANGUAGES, "Language layout", "Custom layout", "Enabled languages", "Add a language", "Download the dictionary automatically", "Chinese (pinyin)", "Japanese (rōmaji → kana)")
        add(SettingsPage.TYPING, "Calculator", "Answer after the '=' sign", "Auto-correction", "T9", "How boldly to correct", "System spell check",
            "Punctuation after a space", "Space after punctuation", "Claude API key", "Gemini key", "OpenAI key", "Groq key", "OpenRouter key", "Fix provider", "Add your own service", "Test connection",
            "AI text correction", "Capital at the start of a sentence", "Full stop on double space", "Two hyphens make an em dash", "Em dash", "Incognito", "Correct in all apps", "Dynamic key zones")
        add(SettingsPage.GESTURES, "Instant input", "Glide typing", "Finger trail", "Swipe up on a key", "Long-press on space",
            "Key swipe sensitivity", "Send with a long press on Enter", "Enter long-press delay", "Paired symbols", "Swipe on space", "Free-roam space bar cursor", "Swipe in any direction", "Swipe left on ⌫", "Long-press delay")
        add(SettingsPage.CLIPBOARD, "Clipboard history", "How long to keep", "Number of entries", "Screenshots to clipboard", "GIPHY API key", "KLIPY key", "Pinned at the top")
        add(SettingsPage.FEEDBACK, "Vibrate on tap", "Response style", "Duration", "Strength", "Keypress sound", "Volume", "Custom keypress sound")
        add(SettingsPage.PLUGINS, "Import from a file", "Import from the clipboard", "Save a sample mod (.js)", "Save a sample plugin")
        add(SettingsPage.BACKUP, "Export settings", "Import settings", "Reset settings", "Clear learned words", "Clear recent emojis")
        add(SettingsPage.HOME, "Classic settings view", "Keyboard preview")
    }

    fun find(query: String): List<Triple<String, SettingsPage, String>> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val pages = SettingsPage.entries.filter { it != SettingsPage.HOME && it != SettingsPage.THEME_EDITOR }
            .filter { tr(it.title).lowercase().contains(q) || tr(it.subtitle).lowercase().contains(q) || it.title.lowercase().contains(q) }
            .map { Triple(tr(it.title), it, tr(it.title)) }
        val items = index.filter { (t, _, p) -> tr(t).lowercase().contains(q) || t.lowercase().contains(q) || tr(p).lowercase().contains(q) }
            .map { (t, page, path) -> Triple(tr(t), page, tr(path)) }
        return (pages + items).distinctBy { it.first }.take(30)
    }
}
