package com.solarium.keyboard

data class SearchResult(
    val title: String,
    val page: SettingsPage,
    val path: String,
    val targetId: String
)

/** Comprehensive search over all settings, pages, toggles, and options across the app. */
object SettingsSearch {
    private val index: List<SearchResult> = buildList {
        fun add(page: SettingsPage, vararg items: Pair<String, String>) {
            items.forEach { (title, id) -> add(SearchResult(title, page, page.title, id)) }
        }

        // App / Gear Tab & Home items
        add(SettingsPage.HOME,
            "Keyboard preview" to "keyboard_preview",
            "App language" to "app_language",
            "Check for updates" to "check_updates",
            "Check on launch" to "check_on_launch"
        )

        // Usage statistics
        add(SettingsPage.USAGE_STATS,
            "Usage statistics" to "usage_statistics",
            "Copied" to "usage_statistics",
            "Pasted" to "usage_statistics",
            "Clean pastes" to "usage_statistics",
            "Reset statistics" to "usage_statistics"
        )

        // AI Agents
        add(SettingsPage.AI_AGENTS,
            "AI agents" to "ai_agents",
            "AI text correction" to "ai_text_correction",
            "Fix provider" to "fix_provider",
            "Gemini key" to "gemini_key",
            "Claude API key" to "anthropic_key",
            "OpenAI key" to "openai_key",
            "Groq key" to "groq_key",
            "OpenRouter key" to "openrouter_key",
            "Gemini model" to "gemini_model",
            "Claude model" to "anthropic_model",
            "OpenAI model" to "openai_model",
            "Groq model" to "groq_model",
            "OpenRouter model" to "openrouter_model",
            "Test connection" to "test_connection",
            "Clean dictation (AI)" to "clean_dictation_ai",
            "Clean dictation" to "clean_dictation_ai"
        )

        // Themes
        add(SettingsPage.THEMES,
            "Classic settings view" to "classic_settings_view",
            "Classic settings layout" to "classic_settings_view",
            "Minecraft" to "minecraft",
            "Samsung" to "samsung",
            "Nothing" to "nothing",
            "Liquid glass" to "liquid_glass",
            "Neumorphism" to "neumorphism",
            "Neon" to "neon",
            "Theme settings" to "theme_settings",
            "Create a theme" to "create_theme",
            "Your own theme" to "your_own_theme",
            "Import a theme" to "import_theme",
            "Key blur" to "key_blur",
            "Glass grain" to "glass_grain",
            "Tint with my accent colour" to "tint_accent",
            "Light or dark" to "light_dark",
            "Dark theme" to "dark_theme",
            "AMOLED" to "amoled",
            "Font in this theme" to "theme_font",
            "Key corner radius in the theme" to "theme_corner_radius"
        )

        // Animations
        add(SettingsPage.ANIMATIONS,
            "Key press animation" to "key_press_animation",
            "Key press animation strength" to "press_animation_strength",
            "Custom animations" to "custom_animations",
            "Create an animation" to "create_animation",
            "Animation speed" to "animation_speed",
            "Key press speed" to "key_press_speed",
            "Panel transition speed" to "panel_transition_speed",
            "Import animations" to "import_animations",
            "Export animations" to "export_animations",
            "Popup above a key" to "popup_above_key",
            "Transition between panels" to "panel_transition"
        )

        // Colours
        add(SettingsPage.COLORS,
            "Accent colour" to "accent_colour",
            "Accent: Enter, Shift, key press, highlight" to "accent_details",
            "Text on the accent" to "text_on_accent",
            "App palette" to "app_palette",
            "Keyboard palette" to "keyboard_palette",
            "Shadows react to tilt" to "shadows_tilt",
            "Letter keys" to "letter_keys",
            "Text on the letters" to "text_letters",
            "Special keys" to "special_keys",
            "Key opacity" to "key_opacity",
            "Key background" to "key_background",
            "Action toast colour" to "action_toast_colour",
            "Toast colour" to "action_toast_colour",
            "Restore theme colours" to "restore_colours"
        )

        // Background
        add(SettingsPage.BACKGROUND,
            "Static photo blur" to "static_blur",
            "Keyboard background" to "keyboard_background",
            "Photo or video from the gallery" to "gallery_photo",
            "Background placement" to "background_placement",
            "Background width" to "background_width",
            "Background height" to "background_height",
            "Background scale" to "background_scale",
            "Blur behind the keyboard" to "blur_keyboard",
            "Blur strength" to "blur_strength",
            "Pick a background" to "pick_background",
            "Dimming" to "dimming",
            "Blur" to "blur"
        )

        // Size
        add(SettingsPage.SIZE,
            "Key height" to "key_height",
            "Key corner radius" to "key_corner_radius",
            "Gap between keys" to "gap_keys",
            "Gap between rows" to "gap_rows",
            "Side padding" to "side_padding",
            "Bottom padding" to "bottom_padding",
            "One-handed mode" to "one_handed_mode",
            "Keyboard width" to "keyboard_width",
            "Keyboard size in landscape" to "landscape_size",
            "Floating keyboard" to "floating_keyboard",
            "Floating keyboard width" to "floating_width",
            "Floating keyboard key height" to "floating_height"
        )

        // Keys
        add(SettingsPage.KEYS,
            "Number row" to "number_row",
            "Key hints" to "key_hints",
            "Popup letter on press" to "popup_letter",
            "Key outline" to "key_outline",
            "Language switch button" to "lang_switch_button",
            "Emoji button" to "emoji_button",
            "Microphone button" to "mic_button",
            "Top bar" to "top_bar",
            "Suggestion row" to "suggestion_row",
            "Editing panel" to "editing_panel",
            "Long-press on the toolbar button" to "toolbar_long_press",
            "Long-press on the language button" to "lang_long_press",
            "Key to the left of space" to "left_of_space",
            "Key to the right of space" to "right_of_space",
            "Button at the top right" to "top_right_button",
            "Full width for the suggestions" to "full_width_suggestions",
            "Long-press popup appearance" to "popup_appearance",
            "Keep symbol pages open" to "keep_symbol_pages_open"
        )

        // Font
        add(SettingsPage.FONT,
            "Font" to "font",
            "Typeface" to "typeface",
            "Letter size" to "letter_size",
            "Load your own font" to "load_font",
            "Separate app font" to "separate_app_font",
            "App font" to "app_font"
        )

        // Button shapes
        add(SettingsPage.BUTTON_SHAPES,
            "Button shape" to "button_shape",
            "Number of waves" to "number_waves",
            "Wave depth" to "wave_depth"
        )

        // Layout
        add(SettingsPage.LAYOUT,
            "Custom key positions" to "custom_layout",
            "Swap places" to "swap_places",
            "Restore as it was" to "restore_layout",
            "Symbol on a key" to "symbol_on_key",
            "Add a key" to "add_key"
        )

        // Toolbar
        add(SettingsPage.TOOLBAR,
            "Toolbar button" to "toolbar_button",
            "Buttons" to "toolbar_buttons",
            "Default order" to "default_order",
            "Action bar" to "action_bar"
        )

        // Emoji style
        add(SettingsPage.EMOJI_STYLE,
            "Emoji size" to "emoji_size",
            "Emoji style" to "emoji_style",
            "Back to letters after emoji" to "back_to_letters",
            "Custom emoji font" to "custom_emoji_font",
            "Replace button icons" to "replace_icons",
            "Restore all icons" to "restore_icons",
            "Clear recent emoji" to "clear_recent_emojis",
            "Clear recent emojis" to "clear_recent_emojis"
        )

        // My words
        add(SettingsPage.MY_WORDS,
            "Add words" to "add_words",
            "Your own words" to "user_words",
            "User dictionary" to "user_dictionary",
            "Diacritics" to "diacritics",
            "Load a dictionary from a file" to "load_dictionary",
            "Abbreviations" to "abbreviations",
            "Shortcuts" to "shortcuts",
            "Quick phrase" to "quick_phrase",
            "Clear learned words" to "clear_learned_words"
        )

        // Power
        add(SettingsPage.POWER,
            "When to turn on" to "power_when",
            "Battery saving" to "battery_saving",
            "Blur and liquid glass" to "eco_blur",
            "Key-press animation" to "eco_press",
            "Panel animations" to "eco_panels",
            "Swipe-typing trail" to "eco_trail",
            "Pop-up letter on keypress" to "eco_preview",
            "Vibration" to "eco_haptics",
            "Key-press sound" to "eco_sound",
            "Word suggestions" to "eco_suggestions"
        )

        // Long press
        add(SettingsPage.LONG_PRESS,
            "Symbols on long press" to "long_press_symbols",
            "Your own symbols" to "own_symbols",
            "Add or edit" to "add_edit_symbol",
            "Restore standard symbols" to "restore_symbols"
        )

        // Languages
        add(SettingsPage.LANGUAGES,
            "Language layout" to "language_layout",
            "Custom layout" to "custom_layout",
            "Enabled languages" to "enabled_languages",
            "Add a language" to "add_language",
            "Download the dictionary automatically" to "auto_download_dict",
            "Chinese (pinyin)" to "chinese_pinyin",
            "Japanese (rōmaji → kana)" to "japanese_romaji"
        )

        // Typing
        add(SettingsPage.TYPING,
            "Calculator" to "calculator",
            "Answer after the '=' sign" to "answer_after_equals",
            "Auto-correction" to "auto_correction",
            "T9" to "t9",
            "How boldly to correct" to "correct_boldly",
            "System spell check" to "system_spell_check",
            "Punctuation after a space" to "punctuation_after_space",
            "Space after punctuation" to "space_after_punctuation",
            "Capital at the start of a sentence" to "capital_start_sentence",
            "Full stop on double space" to "full_stop_double_space",
            "Two hyphens make an em dash" to "em_dash",
            "Incognito" to "incognito",
            "Correct in all apps" to "correct_all_apps",
            "Dynamic key zones" to "dynamic_key_zones",
            "Space after pasting" to "space_after_pasting"
        )

        // Gestures
        add(SettingsPage.GESTURES,
            "Instant input" to "instant_input",
            "Glide typing" to "glide_typing",
            "Finger trail" to "finger_trail",
            "Swipe up on a key" to "swipe_up_key",
            "Long-press on space" to "long_press_space",
            "Key swipe sensitivity" to "swipe_sensitivity",
            "Send with a long press on Enter" to "send_long_press_enter",
            "Enter long-press delay" to "enter_delay",
            "Paired symbols" to "paired_symbols",
            "Swipe on space" to "swipe_on_space",
            "Free-roam space bar cursor" to "space_bar_cursor",
            "Swipe in any direction" to "swipe_any_direction",
            "Swipe left on ⌫" to "swipe_left_backspace",
            "Speed up deletion while holding ⌫" to "speed_up_deletion",
            "Swipe down to hide" to "swipe_down_hide",
            "Codes from notifications" to "codes_notifications",
            "Long-press delay" to "long_press_delay"
        )

        // Clipboard
        add(SettingsPage.CLIPBOARD,
            "Auto-clean messy paste" to "auto_clean_messy_paste",
            "Clean paste" to "auto_clean_messy_paste",
            "Clipboard history" to "clipboard_history",
            "How long to keep" to "clipboard_keep",
            "Number of entries" to "clipboard_entries",
            "Screenshots to clipboard" to "screenshots_clipboard",
            "GIPHY API key" to "giphy_api_key",
            "KLIPY key" to "klipy_key",
            "Pinned at the top" to "pinned_top"
        )

        // Feedback
        add(SettingsPage.FEEDBACK,
            "Vibrate on tap" to "vibrate_on_tap",
            "Response style" to "response_style",
            "Duration" to "duration",
            "Strength" to "strength",
            "Keypress sound" to "keypress_sound",
            "Volume" to "volume",
            "Custom keypress sound" to "custom_keypress_sound",
            "Stronger on Shift, Enter and space" to "strong_special_vibration",
            "Vibrate on release" to "vibrate_on_release"
        )

        // Plugins
        add(SettingsPage.PLUGINS,
            "Import from a file" to "import_plugin_file",
            "Import from the clipboard" to "import_plugin_clipboard",
            "Save a sample mod (.js)" to "save_sample_mod",
            "Save a sample plugin" to "save_sample_plugin",
            "Import from link" to "import_plugin_link",
            "Check plugins for updates" to "check_plugin_updates"
        )

        // Backup
        add(SettingsPage.BACKUP,
            "Export settings" to "export_settings",
            "Import settings" to "import_settings",
            "Reset settings" to "reset_settings",
            "Delete all personal data" to "delete_personal_data",
            "Auto-copy to a folder" to "auto_copy_folder",
            "Save a copy now" to "save_copy_now",
            "Turn off auto-copy" to "turn_off_auto_copy"
        )

        // What's new & About
        add(SettingsPage.WHATS_NEW, "What's new" to "whats_new")
        add(SettingsPage.ABOUT, "About" to "about")
    }

    fun find(query: String): List<SearchResult> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val pages = SettingsPage.entries.filter { it != SettingsPage.HOME && it != SettingsPage.THEME_EDITOR }
            .filter { page ->
                val matchesSection = tr(page.title).lowercase().contains(q) || tr(page.subtitle).lowercase().contains(q) || page.title.lowercase().contains(q)
                val matchesActionBar = page == SettingsPage.TOOLBAR && (q.contains("action bar") || "action bar".contains(q))
                matchesSection || matchesActionBar
            }
            .map { SearchResult(tr(it.title), it, tr(it.title), it.name.lowercase()) }
        val items = index.filter { (t, _, p) -> tr(t).lowercase().contains(q) || t.lowercase().contains(q) || tr(p).lowercase().contains(q) }
            .map { (t, page, path, id) -> SearchResult(tr(t), page, tr(path), id) }
        return (items + pages).distinctBy { it.title }.take(30)
    }
}
