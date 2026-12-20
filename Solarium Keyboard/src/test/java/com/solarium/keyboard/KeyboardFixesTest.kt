package com.solarium.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardFixesTest {

    @Test
    fun dynamicLanguageLabelFormatsActiveLocale() {
        assertEquals("English (UK)", Languages.formatLocaleLabel("en-GB"))
        assertEquals("English (US)", Languages.formatLocaleLabel("en-US"))
        assertEquals("English (AU)", Languages.formatLocaleLabel("en-AU"))
        assertEquals("English (UK)", Languages.EN.activeDisplayLabel())

        val enUs = Languages.builtIn.first { it.id == "en-us" }
        assertEquals("English (US)", enUs.activeDisplayLabel())

        // Spacebar label follows the active language dynamically on both letters and symbols pages
        val ukSpace = KeyboardLayouts.rows(Languages.EN, page = 0, withNumbers = false)
            .flatMap { it.keys }.first { it.type == KeyType.SPACE }.label
        val usSpace = KeyboardLayouts.rows(enUs, page = 0, withNumbers = false)
            .flatMap { it.keys }.first { it.type == KeyType.SPACE }.label
        val ukSymbolsSpace = KeyboardLayouts.rows(Languages.EN, page = 1, withNumbers = false)
            .flatMap { it.keys }.first { it.type == KeyType.SPACE }.label
        assertEquals("English (UK)", ukSpace)
        assertEquals("English (US)", usSpace)
        assertEquals("English (UK)", ukSymbolsSpace)
    }

    @Test
    fun longPressPopupsExcludePrimaryKeySymbol() {
        val legacyRaw = mapOf(
            "-" to listOf("-", "•", "—"),
            "^" to listOf("^", "№"),
            "n" to listOf("₦", "ñ", "ń", "ň"),
            "b" to listOf("b", "“", "”")
        )
        val sanitized = UserVariants.sanitize(legacyRaw)
        assertEquals(listOf("•", "—"), sanitized["-"])
        assertEquals(listOf("№"), sanitized["^"])
        assertEquals(listOf("₦", "ñ", "ń", "ň"), sanitized["n"])
        assertEquals(listOf("“", "”"), sanitized["b"])

        UserVariants.setForTest(legacyRaw)
        try {
            val hyphenPopup = UserVariants.variants("-", false).orEmpty()
            assertFalse("Hyphen popup must not contain primary '-'", "-" in hyphenPopup)
            assertEquals(setOf("•", "—"), hyphenPopup.toSet())
            assertEquals("•", UserVariants.primary("-"))

            val caretPopup = UserVariants.variants("^", false).orEmpty()
            assertEquals(listOf("№"), caretPopup)
            assertEquals("№", hintFor("^", caretPopup))
        } finally {
            UserVariants.setForTest(emptyMap())
        }

        // Standard catalog and symbol layers must not include primary key symbol
        for (sym in listOf("-", "\"", "'", "?", "!", "$", "£", "€", "f", "j", "b", "v")) {
            val vars = KeyVariantsCatalog.getVariantsFor(sym, false)
            assertFalse("Key '$sym' should not appear in its own popup: $vars", vars.any { it.equals(sym, true) })
        }

        val symbolsPage1 = KeyboardLayouts.rows(Languages.EN, page = 1, withNumbers = false)
            .flatMap { it.keys }
            .filter { it.type == KeyType.CHARACTER }
        for (key in symbolsPage1) {
            val vars = key.variants(false)
            assertFalse(
                "Symbols page key '${key.label}' must not duplicate itself in $vars",
                vars.any { it.equals(key.label, ignoreCase = true) }
            )
        }

        val french = Languages.builtIn.first { it.id == "fr" }
        val frA = Languages.variantsFor(french, "a", "1").orEmpty()
        assertFalse("Language variants must not auto-include primary key 'a'", frA.any { it.equals("a", true) })
        assertTrue("Top-row digit should remain in variants", "1" in frA)
    }

    @Test
    fun secondaryKeyEditorPrefillsExistingSavedCharactersInOrder() {
        val saved = UserVariants.sanitize(
            mapOf(
                "-" to listOf("-", "•", "—"),
                "n" to listOf("₦", "ñ", "ń", "ň"),
                "^" to listOf("^", "№"),
                "b" to listOf("b", "“", "”")
            )
        )
        assertEquals("• —", UserVariants.editorText("-", saved))
        assertEquals("₦ ñ ń ň", UserVariants.editorText("n", saved))
        assertEquals("№", UserVariants.editorText("^", saved))
        assertEquals("“ ”", UserVariants.editorText("b", saved))
        assertEquals("", UserVariants.editorText("z", saved))
    }

    @Test
    fun keepSymbolPagesOpenDefaultAndStateTransitions() {
        // Enabled by default
        assertTrue(KeyboardSettings().keepSymbolPagesOpen)

        // When enabled (true), stays locked on Symbols 1 and Symbols 2 after committing symbols
        assertEquals(1, nextSymbolsPageAfterCommit(currentPage = 1, keepSymbolPagesOpen = true))
        assertEquals(2, nextSymbolsPageAfterCommit(currentPage = 2, keepSymbolPagesOpen = true))
        assertEquals(0, nextSymbolsPageAfterCommit(currentPage = 0, keepSymbolPagesOpen = true))

        // When disabled (false), automatically returns to letters (page 0) on non-numeric fields
        assertEquals(0, nextSymbolsPageAfterCommit(currentPage = 1, keepSymbolPagesOpen = false))
        assertEquals(0, nextSymbolsPageAfterCommit(currentPage = 2, keepSymbolPagesOpen = false))
        assertEquals(0, nextSymbolsPageAfterCommit(currentPage = 0, keepSymbolPagesOpen = false))

        // Numeric-only input fields remain on their symbols/number page even when toggle is off
        assertEquals(1, nextSymbolsPageAfterCommit(currentPage = 1, keepSymbolPagesOpen = false, isNumericField = true))
    }

    @Test
    fun arrowsAndCheckStarSymbolsConsolidatedExclusivelyUnderJ() {
        val jOnlyArrows = setOf("➔", "➤", "➜")
        val disallowedArrows = setOf(
            "←", "→", "↑", "↓", "↔", "↕", "↖", "↗", "↘", "↙",
            "⇐", "⇒", "⇑", "⇓", "⇔", "↩", "↪", "⬅", "➡", "⬆", "⬇"
        )
        val jOnlyChecksAndStars = setOf("✖", "✕", "✦", "✔", "✓")

        val jVars = KeyVariantsCatalog.getVariantsFor("j", false)
        // J preserves existing non-conflicting characters (-, +) and includes only the 3 arrows + 5 check/star symbols
        assertTrue("J must preserve '-'", "-" in jVars)
        assertTrue("J must preserve '+'", "+" in jVars)
        for (sym in jOnlyArrows + jOnlyChecksAndStars) {
            assertTrue("J must contain '$sym': $jVars", sym in jVars)
        }
        for (sym in disallowedArrows) {
            assertFalse("J must NOT contain standard arrow '$sym': $jVars", sym in jVars)
        }
        assertEquals("J must not have duplicates", jVars.distinct(), jVars)

        // No other letter, digit, or symbol key may contain ANY arrow or check/star symbol
        val otherKeys = (('a'..'z').map { it.toString() } - "j") +
            ('0'..'9').map { it.toString() } +
            listOf(".", ",", "-", "+", "\"", "'", "?", "!")
        for (key in otherKeys) {
            val vars = KeyVariantsCatalog.getVariantsFor(key, false)
            for (sym in jOnlyArrows + disallowedArrows + jOnlyChecksAndStars) {
                assertFalse("Key '$key' must not contain '$sym': $vars", sym in vars)
            }
        }
    }

    @Test
    fun currencySymbolsMappedToVisualLetterLookalikesWithoutClashes() {
        val expected = mapOf(
            "n" to listOf("₦"),
            "s" to listOf("$"),
            "e" to listOf("€", "£"),
            "y" to listOf("¥"),
            "r" to listOf("₹", "₽"),
            "c" to listOf("¢", "₵"),
            "b" to listOf("₿"),
            "w" to listOf("₩"),
            "p" to listOf("₱"),
            "t" to listOf("₺", "₸"),
            "d" to listOf("₫"),
            "g" to listOf("₾"),
            "k" to listOf("₭"),
            "m" to listOf("₼"),
            "h" to listOf("₴")
        )
        for ((letter, currencies) in expected) {
            val vars = KeyVariantsCatalog.getVariantsFor(letter, false)
            assertEquals("No duplicates on '$letter'", vars.distinct(), vars)
            for (cur in currencies) {
                assertTrue("Letter '$letter' must include '$cur': $vars", cur in vars)
            }
        }

        // Preserve existing non-conflicting accents and punctuation
        assertTrue("n preserves ñ", "ñ" in KeyVariantsCatalog.getVariantsFor("n", false))
        assertTrue("e preserves é", "é" in KeyVariantsCatalog.getVariantsFor("e", false))
        assertTrue("c preserves ç", "ç" in KeyVariantsCatalog.getVariantsFor("c", false))
        assertTrue("d preserves ď", "ď" in KeyVariantsCatalog.getVariantsFor("d", false))
        assertTrue("s preserves ß", "ß" in KeyVariantsCatalog.getVariantsFor("s", false))

        // No misplaced currency symbols on unrelated letters (including £ NOT on L)
        val allMappedCurrencies = expected.values.flatten().toSet()
        for (ch in 'a'..'z') {
            val letter = ch.toString()
            val allowed = expected[letter].orEmpty().toSet()
            val vars = KeyVariantsCatalog.getVariantsFor(letter, false)
            for (cur in allMappedCurrencies - allowed) {
                assertFalse("Letter '$letter' must NOT contain misplaced currency '$cur': $vars", cur in vars)
            }
        }
        assertFalse("L must NOT contain £", "£" in KeyVariantsCatalog.getVariantsFor("l", false))
    }

    @Test
    fun everyCurrencyKeyOffersFullMasterCurrencySetExcludingSelf() {
        val master = KeyVariantsCatalog.MASTER_CURRENCIES
        assertTrue("Master currency list must prominently include ₦", "₦" in master)
        assertEquals(25, master.size)

        for (currency in master) {
            val vars = KeyVariantsCatalog.getVariantsFor(currency, false)
            assertFalse("Currency key '$currency' must not include itself", currency in vars)
            assertEquals(master.filterNot { it == currency }, vars)
        }
    }

    @Test
    fun actionToastMessagesMatchRequiredLabelsAndDurations() {
        assertEquals("Undone", ActionFeedback.messageForEditAction("undo"))
        assertEquals("Redone", ActionFeedback.messageForEditAction("redo"))
        assertEquals("Pasted", ActionFeedback.messageForEditAction("paste"))
        assertEquals("Clean Paste", ActionFeedback.MSG_CLEAN_PASTE)
        assertEquals("Copied", ActionFeedback.messageForEditAction("copy"))
        assertEquals("All selected", ActionFeedback.messageForEditAction("select_all"))
        assertEquals("Undone", ActionFeedback.messageForEditAction("UNDO"))
        assertEquals("Cursor Left", ActionFeedback.messageForEditAction("left"))
        assertEquals("Cursor Right", ActionFeedback.messageForEditAction("right"))
        assertEquals("Start of Line", ActionFeedback.messageForEditAction("home"))

        assertEquals(1200L, ActionFeedback.TOAST_DURATION_MS)
        assertEquals(650L, ActionFeedback.COPY_TICK_DURATION_MS)
        assertTrue(
            "Copy morph transition should be 150-200ms",
            ActionFeedback.COPY_MORPH_ANIM_MS in 150..200
        )
    }

    @Test
    fun rapidConsecutiveToastsReplaceImmediatelyWithUniqueIds() {
        val first = ActionFeedback.nextToast(null, ActionFeedback.MSG_UNDONE)
        val second = ActionFeedback.nextToast(first, ActionFeedback.MSG_UNDONE)
        val third = ActionFeedback.nextToast(second, ActionFeedback.MSG_REDONE)

        assertEquals("Undone", first.message)
        assertEquals("Undone", second.message)
        assertEquals("Redone", third.message)
        assertTrue("Repeated identical toast must get a fresh id to reset timer", second.id > first.id)
        assertTrue("Subsequent toast must get a fresh id to replace cleanly", third.id > second.id)
    }

    @Test
    fun copyFeedbackStateIsIndependentPerRowAndResetsCleanly() {
        val rowA = CopyFeedbackState()
        val rowB = CopyFeedbackState()

        assertFalse(rowA.isCopied)
        assertFalse(rowB.isCopied)

        rowA.trigger()
        assertTrue("Row A enters copied state", rowA.isCopied)
        assertEquals(1, rowA.triggerCount)
        assertFalse("Row B must remain untouched when Row A is copied", rowB.isCopied)
        assertEquals(0, rowB.triggerCount)

        rowA.trigger()
        assertTrue(rowA.isCopied)
        assertEquals("Re-tapping Row A bumps triggerCount to restart its timer", 2, rowA.triggerCount)

        rowA.reset()
        assertFalse(rowA.isCopied)
    }

    @Test
    fun builtInEmojiPacksRemoveBlobAndNormalizeRenamedPacks() {
        assertFalse(
            "Obsolete 'blob' emoji pack must not appear in default built-in registry",
            EmojiStyles.defaultBuiltIn.any { it.id.equals("blob", ignoreCase = true) }
        )
        assertFalse(
            "Removed 'google' emoji pack must not appear in default built-in registry",
            EmojiStyles.defaultBuiltIn.any { it.id.equals(EmojiStyles.GOOGLE, ignoreCase = true) }
        )
        assertFalse(
            "Removed 'openmoji' emoji pack must not appear in default built-in registry",
            EmojiStyles.defaultBuiltIn.any { it.id.equals(EmojiStyles.OPENMOJI, ignoreCase = true) }
        )
        val ids = EmojiStyles.defaultBuiltIn.map { it.id }.toSet()
        assertTrue(EmojiStyles.TWEMOJI in ids)
        assertTrue(EmojiStyles.SAMSUNG in ids)
        assertTrue(EmojiStyles.FACEBOOK in ids)
        assertTrue(EmojiStyles.MICROSOFT in ids)

        // Legacy and removed style normalization
        assertEquals(EmojiStyles.SYSTEM, EmojiStyles.normalizeStyle("noto"))
        assertEquals(EmojiStyles.SYSTEM, EmojiStyles.normalizeStyle("GOOGLE"))
        assertEquals(EmojiStyles.SYSTEM, EmojiStyles.normalizeStyle("openmoji"))
        assertEquals(EmojiStyles.SAMSUNG, EmojiStyles.normalizeStyle("SAMSUNG"))
        assertEquals(EmojiStyles.FACEBOOK, EmojiStyles.normalizeStyle("Facebook"))
        assertEquals(EmojiStyles.MICROSOFT, EmojiStyles.normalizeStyle("microsoft"))
        assertEquals(EmojiStyles.SYSTEM, EmojiStyles.normalizeStyle("blob"))
        assertEquals(EmojiStyles.SYSTEM, EmojiStyles.normalizeStyle("BLOB"))
        assertEquals(EmojiStyles.SYSTEM, EmojiStyles.normalizeStyle(""))
        assertEquals(EmojiStyles.CUSTOM, EmojiStyles.normalizeStyle("custom"))
    }

    @Test
    fun cutActionToastAndCustomToastColorContrastResolution() {
        assertEquals("Cut", ActionFeedback.messageForEditAction("cut"))
        assertEquals("Cut", ActionFeedback.messageForEditAction("CUT"))

        val fallbackBg = 0xFF2B251E.toInt()
        val fallbackFg = 0xFFFCFCFF.toInt()

        // 0 = Auto / Theme accent uses fallback colours unchanged
        assertEquals(
            fallbackBg to fallbackFg,
            ActionFeedback.resolveToastColors(0, fallbackBg, fallbackFg)
        )

        // Light custom background resolves dark readable ink foreground
        val (lightBg, lightFg) = ActionFeedback.resolveToastColors(0xFFFFFFFF.toInt(), fallbackBg, fallbackFg)
        assertEquals(0xFFFFFFFF.toInt(), lightBg)
        assertEquals(0xFF1B1B1F.toInt(), lightFg)

        // Dark custom background resolves light readable foreground
        val (darkBg, darkFg) = ActionFeedback.resolveToastColors(0xFF1C1B1F.toInt(), fallbackBg, fallbackFg)
        assertEquals(0xFF1C1B1F.toInt(), darkBg)
        assertEquals(0xFFFCFCFF.toInt(), darkFg)

        // Default setting uses theme accent (0)
        assertEquals(0, KeyboardSettings().colorActionToast)
    }

    @Test
    fun emojiSkinToneNormalizationPreservesJoinedSequencesAndStripsStrayVs16() {
        // Stray U+FE0F immediately preceding Fitzpatrick skin-tone modifier must be stripped per UTS #51
        assertEquals("\u270C\uD83C\uDFFD", normalizeEmojiForRendering("\u270C\uFE0F\uD83C\uDFFD"))
        assertEquals("\u270B\uD83C\uDFFE", normalizeEmojiForRendering("\u270B\uFE0F\uD83C\uDFFE"))

        // Standard hand + skin-tone sequences remain intact
        for (sample in listOf("👍🏽", "👈🏾", "👉🏿", "😀", "👨‍👩‍👧‍👦")) {
            assertEquals("Valid sequence '$sample' must be preserved", sample, normalizeEmojiForRendering(sample))
        }
    }

    @Test
    fun screenshotClipboardDetectionAndRecencyRules() {
        // Default setting keeps screenshot-to-clipboard enabled
        assertTrue(KeyboardSettings().clipScreenshots)

        // Positive matches (path, filename prefix, OEM names, IS_SCREENSHOT flag)
        assertTrue(ClipStore.isScreenshotCandidate("Screenshot_20261210-120000.png", "Pictures/Screenshots/", ""))
        assertTrue(ClipStore.isScreenshotCandidate("IMG_999.png", "DCIM/Screenshots/", ""))
        assertTrue(ClipStore.isScreenshotCandidate("cap.png", "Pictures/Screencapture/", ""))
        assertTrue(ClipStore.isScreenshotCandidate("raw.png", "DCIM/Camera/", "", isScreenshotVal = 1))

        // Negative matches (regular camera / download images)
        assertFalse(ClipStore.isScreenshotCandidate("IMG_20261210_120000.jpg", "DCIM/Camera/", "/storage/emulated/0/DCIM/Camera/IMG_20261210_120000.jpg"))
        assertFalse(ClipStore.isScreenshotCandidate("photo.webp", "Download/", "/storage/emulated/0/Download/photo.webp"))

        // Timestamp normalization (seconds -> ms) & 10-second recency guard
        assertEquals(1_700_000_000_000L, ClipStore.normalizeTimestamp(1_700_000_000L))
        assertEquals(1_700_000_000_500L, ClipStore.normalizeTimestamp(1_700_000_000_500L))

        val now = 1_700_000_050_000L
        assertTrue(ClipStore.isRecentScreenshot(now - 3_000L, now))
        assertTrue(ClipStore.isRecentScreenshot(now - 10_000L, now))
        assertFalse(ClipStore.isRecentScreenshot(now - 15_000L, now))
    }

    @Test
    fun renderabilityGuardFallsBackInsteadOfSplittingMultiToneSequences() {
        val fullSupport: (String) -> Boolean = { true }
        assertEquals("🤝", resolveRenderableEmojiSequence("🤝", fullSupport))
        assertEquals("👍🏽", resolveRenderableEmojiSequence("👍🏽", fullSupport))

        val neutralHandshakeOnly: (String) -> Boolean = { it == "🤝" }
        assertEquals("🤝", resolveRenderableEmojiSequence("🤝", neutralHandshakeOnly))

        // General multi-tone ZWJ sequence falls back to unified single-tone, then neutral
        val unifiedOnly: (String) -> Boolean = { it == "👩🏽‍🤝‍👨🏽" }
        assertEquals("👩🏽‍🤝‍👨🏽", resolveRenderableEmojiSequence("👩🏽‍🤝‍👨🏿", unifiedOnly))
        val neutralCoupleOnly: (String) -> Boolean = { it == "👩‍🤝‍👨" }
        assertEquals("👩‍🤝‍👨", resolveRenderableEmojiSequence("👩🏽‍🤝‍👨🏿", neutralCoupleOnly))

        // Standalone Fitzpatrick colour blocks or unsupported base emojis are hidden (null)
        assertEquals(null, resolveRenderableEmojiSequence("🏼", fullSupport))
        assertEquals(null, resolveRenderableEmojiSequence("🏽", fullSupport))
    }

    @Test
    fun recentEmojisSanitizerPurgesStaleInvalidAndSplitEntries() {
        val supported = setOf("😂", "🤝", "👍🏽")
        val raw = listOf("😂", "🏼", "", "👍🏽", "🫩")
        val cleaned = EmojiRecents.sanitizeRecentList(raw) { entry ->
            val cps = entry.codePoints().toArray()
            if (cps.any { it in 0x1FAF1..0x1FAFA }) return@sanitizeRecentList null
            resolveRenderableEmojiSequence(entry) { it in supported }
        }
        assertEquals(listOf("😂", "👍🏽"), cleaned)
    }

    @Test
    fun classicHandshakeAndSkinToneBuilder() {
        val medLight = 0x1F3FC

        // Standard Handshake 🤝 and its single-tone variants (🤝🏻..🤝🏿)
        assertTrue(EmojiSkinToneBuilder.isHandshake("🤝"))
        assertTrue(EmojiSkinToneBuilder.isHandshake("🤝🏽"))
        assertFalse(EmojiSkinToneBuilder.isHandshake("👍"))

        assertEquals("🤝", EmojiSkinToneBuilder.buildHandshake(null))
        assertEquals("🤝🏼", EmojiSkinToneBuilder.buildHandshake(medLight))

        val singleVariants = EmojiSkinToneBuilder.singleToneVariants("🤝")
        assertEquals(5, singleVariants.size)
        assertTrue("🤝🏼" in singleVariants)
    }

    @Test
    fun uppercasePressAndHoldPreservesSymbolsAndDefersInstantInput() {
        // Single letters uppercase cleanly; German ß, quotes, symbols, and shortcodes remain verbatim
        assertEquals("É", uppercaseVariantPreservingSymbols("é"))
        assertEquals("Ñ", uppercaseVariantPreservingSymbols("ñ"))
        assertEquals("ß", uppercaseVariantPreservingSymbols("ß"))
        for (sym in listOf("“", "”", "‘", "’", "\"", "'", "!", "?", "√", "₿", "•", "...", ":)")) {
            assertEquals(sym, uppercaseVariantPreservingSymbols(sym))
        }

        // Uppercase V and B preserve their secondary catalog and user-configured symbols/quotes verbatim
        val upperB = KeyVariantsCatalog.getVariantsFor("B", true)
        assertTrue("Uppercase B must preserve ₿: $upperB", "₿" in upperB)
        assertFalse("Uppercase B must not include B itself: $upperB", upperB.any { it.equals("b", true) })

        UserVariants.setForTest(
            mapOf(
                "v" to listOf("“", "”", "√", ":)"),
                "b" to listOf("‘", "’", "₿", "!")
            )
        )
        try {
            assertEquals(listOf("”", "√", "“", ":)"), UserVariants.variants("V", true))
            assertEquals(listOf("’", "₿", "‘", "!"), UserVariants.variants("B", true))
        } finally {
            UserVariants.setForTest(emptyMap())
        }

        // Instant finger-down input is disabled when Shift/Caps is active (keyUpper == true)
        // so press-and-hold on uppercase V, B, or any shifted letter never commits/drops prematurely
        assertFalse(shouldUseInstantInput(letterKey = true, keyUpper = true, instantSetting = true, out = "V"))
        assertFalse(shouldUseInstantInput(letterKey = true, keyUpper = true, instantSetting = true, out = "B"))
        assertTrue(shouldUseInstantInput(letterKey = true, keyUpper = false, instantSetting = true, out = "v"))
        assertFalse(shouldUseInstantInput(letterKey = true, keyUpper = false, instantSetting = false, out = "v"))
        assertFalse(shouldUseInstantInput(letterKey = false, keyUpper = false, instantSetting = true, out = "v"))
    }

    @Test
    fun singleGlyphWidthGuardRejectsSplitGlyphPairsAndAcceptsAtomicLigatures() {
        val ref = 64f
        assertTrue("Exact single emoji width passes", isSingleGlyphWidth(64f, ref))
        assertTrue("Slightly wider atomic ligature passes", isSingleGlyphWidth(80f, ref))
        assertFalse("Split base + colour square (~2x width) is rejected", isSingleGlyphWidth(128f, ref))
        assertFalse("Split 1.6x width is rejected", isSingleGlyphWidth(102.4f, ref))
        assertTrue("Zero reference width fails open safely", isSingleGlyphWidth(64f, 0f))
    }

    @Test
    fun smartPasteFormatterPreservesNormalTextUrlsEmailsPhonesAndPasswordsVerbatim() {
        assertTrue("Auto-clean messy paste is enabled by default", KeyboardSettings().autoCleanMessyPaste)

        val untouchedSamples = listOf(
            "Hello, let's meet at 5pm tomorrow.",
            "https://github.com/planeteelevene/Solarium-Keyboard?tab=readme-ov-file#top",
            "user.name+tag@example.co.uk",
            "+44 7700 900123",
            "P@ssw0rd_#2026!SecretToken",
            "First sentence.\nSecond sentence on a new line.",
            "Plain prose with an *unpaired asterisk and a - hyphen."
        )
        for (sample in untouchedSamples) {
            val res = SmartPasteFormatter.format(sample)
            assertFalse("Expected verbatim paste for: $sample", res.wasCleaned)
            assertEquals(sample, res.text)
        }
    }

    @Test
    fun smartPasteFormatterCleansMarkdownHtmlBulletsAndBrokenWraps() {
        val messyMarkdown = """
            ### Project Update
            ---
            Here is **important** news about _Solarium_ and `clean paste`.

            * First bullet item
            - Second **bold** item
            + Third item

            1. Step one
            2. Step two
        """.trimIndent()
        val mdResult = SmartPasteFormatter.format(messyMarkdown)
        assertTrue("Markdown payload should trigger clean paste", mdResult.wasCleaned)
        assertFalse("Should strip ### heading markers", mdResult.text.contains("###"))
        assertFalse("Should strip --- dividers", mdResult.text.contains("---"))
        assertFalse("Should strip **bold** markers", mdResult.text.contains("**"))
        assertFalse("Should strip backticks", mdResult.text.contains("`"))
        assertTrue("Should convert bullets to •", mdResult.text.contains("• First bullet item"))
        assertTrue("Should clean bold inside bullet", mdResult.text.contains("• Second bold item"))
        assertTrue("Should convert + bullet to •", mdResult.text.contains("• Third item"))
        assertTrue("Should keep numbered list aligned", mdResult.text.contains("1. Step one\n2. Step two"))

        val messyHtml = "<p>Hello <b>world</b>&nbsp;&amp; friends!</p><br><ul><li>Alpha</li><li>Beta</li></ul>"
        val htmlResult = SmartPasteFormatter.format(messyHtml)
        assertTrue("HTML payload should trigger clean paste", htmlResult.wasCleaned)
        assertFalse("HTML tags must be stripped", htmlResult.text.contains("<"))
        assertTrue("Entities decoded", htmlResult.text.contains("Hello world & friends!"))
        assertTrue("HTML list items become bullets", htmlResult.text.contains("• Alpha"))
        assertTrue("HTML list items become bullets", htmlResult.text.contains("• Beta"))

        val brokenPdfWrap = "This sentence was copied from a narrow PDF column\nand wrapped awkwardly in the middle of\nthe paragraph.\n\n\n\nSecond paragraph stays separate."
        val wrapResult = SmartPasteFormatter.format(brokenPdfWrap)
        assertTrue("Broken wraps + excessive blank lines should trigger clean paste", wrapResult.wasCleaned)
        assertEquals(
            "This sentence was copied from a narrow PDF column and wrapped awkwardly in the middle of the paragraph.\n\nSecond paragraph stays separate.",
            wrapResult.text
        )
    }

    @Test
    fun usageStatsSnapshotTotalsAndMostUsedAction() {
        val empty = UsageStatsSnapshot()
        assertEquals(0L, empty.totalActions)
        assertEquals(null, empty.mostUsedAction)

        val active = UsageStatsSnapshot(
            copyCount = 12L,
            pasteCount = 25L,
            cutCount = 4L,
            selectAllCount = 3L,
            undoCount = 9L,
            redoCount = 2L,
            cleanPasteCount = 11L
        )
        // Clean pastes are a subset of pastes so totalActions sums the 6 editing actions without double-counting
        assertEquals(55L, active.totalActions)
        assertEquals("Pasted" to 25L, active.mostUsedAction)
    }
}
