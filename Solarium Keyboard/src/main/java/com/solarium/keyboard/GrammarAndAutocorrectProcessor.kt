package com.solarium.keyboard

data class GrammarPill(
    val originalText: String,
    val replacementText: String,
    val label: String,
    val reason: String
)

data class RevertState(
    val typedWord: String,
    val fixedWord: String
)

object GrammarAndAutocorrectProcessor {

    private val CONTRACTIONS = mapOf(
        "dont" to "don't",
        "doesnt" to "doesn't",
        "didnt" to "didn't",
        "isnt" to "isn't",
        "arent" to "aren't",
        "wasnt" to "wasn't",
        "werent" to "weren't",
        "havent" to "haven't",
        "hasnt" to "hasn't",
        "hadnt" to "hadn't",
        "cant" to "can't",
        "couldnt" to "couldn't",
        "wont" to "won't",
        "wouldnt" to "wouldn't",
        "shouldnt" to "shouldn't",
        "im" to "I'm",
        "ive" to "I've",
        "ill" to "I'll",
        "id" to "I'd",
        "youre" to "you're",
        "youve" to "you've",
        "youll" to "you'll",
        "youd" to "you'd",
        "hes" to "he's",
        "shes" to "she's",
        "its" to "it's",
        "theyre" to "they're",
        "theyve" to "they've",
        "theyll" to "they'll",
        "theyd" to "they'd",
        "weve" to "we've",
        "thats" to "that's",
        "whats" to "what's",
        "wheres" to "where's",
        "whens" to "when's",
        "whys" to "why's",
        "hows" to "how's",
        "i" to "I"
    )

    @Volatile
    var lastRevertState: RevertState? = null

    /**
     * Checks if a typed word should be auto-corrected on space commit (e.g. dont -> don't, im -> I'm).
     * Returns the replacement string if corrected, or null if unchanged.
     */
    fun checkContractionOnSpace(typedWord: String, enabled: Boolean): String? {
        if (!enabled || typedWord.isBlank()) return null
        val lower = typedWord.lowercase()
        val fix = CONTRACTIONS[lower] ?: return null

        val replacement = when {
            typedWord.all { it.isUpperCase() } -> fix.uppercase()
            typedWord.firstOrNull()?.isUpperCase() == true -> fix.replaceFirstChar { it.uppercase() }
            else -> fix
        }

        if (replacement != typedWord) {
            lastRevertState = RevertState(typedWord = typedWord, fixedWord = replacement)
            return replacement
        }
        return null
    }

    /**
     * Reverts the last auto-correction if Backspace is pressed immediately after space commit.
     * Returns the original word state if reverted, or null if no revert is needed.
     */
    fun handleBackspaceRevert(enabled: Boolean): RevertState? {
        if (!enabled) return null
        val state = lastRevertState
        lastRevertState = null
        return state
    }

    /**
     * Inspects current text context and returns a GrammarPill if a sentence-level grammar or punctuation slip is detected.
     */
    fun findGrammarPill(contextText: String, enabled: Boolean): GrammarPill? {
        if (!enabled || contextText.isBlank()) return null
        val trimmed = contextText.trimEnd()
        if (trimmed.isEmpty()) return null

        val words = trimmed.split(Regex("\\s+"))
        if (words.isEmpty()) return null

        val lastToken = words.last().trim()
        val lastWord = lastToken.trimEnd('.', ',', '!', '?')
        val lastPunct = lastToken.substring(lastWord.length)
        val prevToken = if (words.size >= 2) words[words.size - 2].trim() else ""
        val prevWordRaw = prevToken.trimEnd('.', ',', '!', '?')
        val prevWord = prevWordRaw.lowercase()
        val lastLower = lastWord.lowercase()

        // 1. Repeated word check (e.g. "the the", "Word word", "word word.") — skip across sentence boundaries ("done. Done")
        val prevEndsSentence = prevToken.endsWith(".") || prevToken.endsWith("!") || prevToken.endsWith("?")
        if (words.size >= 2 && !prevEndsSentence && lastLower == prevWord && lastLower.length >= 2 && lastLower.all { it.isLetter() }) {
            val kept = prevWordRaw + lastPunct
            return GrammarPill(
                originalText = "$prevWordRaw $lastToken",
                replacementText = kept,
                label = "Remove duplicate '$lastWord'",
                reason = "Repeated word"
            )
        }

        // 1b. Stray single space-bar-adjacent letter between two words (e.g. "do n you" -> "do you")
        if (words.size >= 3 && prevToken.length == 1) {
            val strayChar = prevToken[0].lowercaseChar()
            if (strayChar in "bvnmxzc") {
                val prev2Token = words[words.size - 3].trim()
                val prev2Clean = prev2Token.trimEnd('.', ',', '!', '?')
                val prev2EndsSentence = prev2Token.endsWith(".") || prev2Token.endsWith("!") || prev2Token.endsWith("?")
                if (!prev2EndsSentence && prev2Clean.length >= 2 && lastWord.length >= 2 &&
                    prev2Clean.all { it.isLetter() || it == '\'' || it == '’' } &&
                    lastWord.all { it.isLetter() || it == '\'' || it == '’' }
                ) {
                    return GrammarPill(
                        originalText = "$prev2Token $prevToken $lastToken",
                        replacementText = "$prev2Token $lastToken",
                        label = "$prev2Token $lastWord",
                        reason = "Stray letter"
                    )
                }
            }
        }

        // 2. your vs you're
        val verbsOrAdjectives = setOf("welcome", "great", "going", "awesome", "right", "doing", "late", "smart", "cool", "here", "there")
        if (prevWord == "your" && lastLower in verbsOrAdjectives) {
            return GrammarPill(
                originalText = "your $lastWord",
                replacementText = "you're $lastWord",
                label = "you're $lastWord",
                reason = "Grammar: 'you're'"
            )
        }

        // 3. its vs it's
        val adjectivesOrVerbs = setOf("cold", "hot", "working", "done", "ready", "time", "fine", "ok", "okay", "good")
        if (prevWord == "its" && lastLower in adjectivesOrVerbs) {
            return GrammarPill(
                originalText = "its $lastWord",
                replacementText = "it's $lastWord",
                label = "it's $lastWord",
                reason = "Grammar: 'it's'"
            )
        }

        // 3b. Missing-apostrophe possessives (e.g. "peoples" -> "people's" when context fits)
        val pluralPeoplesModifiers = setOf(
            "indigenous", "native", "many", "different", "ancient", "other", "diverse", "various",
            "several", "multiple", "local", "tribal", "nomadic", "ethnic", "two", "three"
        )
        val possessiveMap = mapOf(
            "peoples" to "people's",
            "childrens" to "children's",
            "womens" to "women's",
            "mens" to "men's",
            "everyones" to "everyone's",
            "someones" to "someone's",
            "anyones" to "anyone's",
            "nobodys" to "nobody's",
            "everybodys" to "everybody's",
            "somebodys" to "somebody's",
            "anybodys" to "anybody's",
            "todays" to "today's",
            "tomorrows" to "tomorrow's",
            "yesterdays" to "yesterday's"
        )
        val possessiveFix = possessiveMap[lastLower]
        if (possessiveFix != null && !(lastLower == "peoples" && prevWord in pluralPeoplesModifiers)) {
            val casedFix = if (lastWord.firstOrNull()?.isUpperCase() == true) {
                possessiveFix.replaceFirstChar { it.uppercase() }
            } else possessiveFix
            return GrammarPill(
                originalText = lastWord,
                replacementText = casedFix,
                label = casedFix,
                reason = "Possessive"
            )
        }

        // 4. Missing sentence-start capitalization (e.g. ". hello")
        if (words.size >= 2) {
            val antecedent = words[words.size - 2]
            if (antecedent.endsWith(".") || antecedent.endsWith("!") || antecedent.endsWith("?")) {
                if (lastWord.firstOrNull()?.isLowerCase() == true && lastWord.length >= 2) {
                    val capWord = lastWord.replaceFirstChar { it.uppercase() }
                    return GrammarPill(
                        originalText = lastWord,
                        replacementText = capWord,
                        label = capWord,
                        reason = "Capitalization"
                    )
                }
            }
        }

        return null
    }

    /**
     * Computes the exact (deleteCount, replacementText) to apply before the cursor for a GrammarPill,
     * preserving trailing whitespace and matching case-insensitively across arbitrary inter-word spaces.
     * Returns null if the text before the cursor no longer ends with [originalText].
     */
    fun applyGrammarReplacement(
        beforeCursor: String,
        originalText: String,
        replacementText: String
    ): Pair<Int, String>? {
        if (beforeCursor.isEmpty() || originalText.isBlank() || replacementText.isEmpty()) return null
        val trailingWs = beforeCursor.takeLastWhile { it.isWhitespace() }
        val core = beforeCursor.dropLast(trailingWs.length)
        if (core.isEmpty()) return null
        val tokens = originalText.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val pattern = tokens.joinToString("\\s+") { Regex.escape(it) } + "$"
        val match = Regex(pattern, RegexOption.IGNORE_CASE).find(core) ?: return null
        val delLen = beforeCursor.length - match.range.first
        if (delLen <= 0) return null
        return delLen to (replacementText + trailingWs)
    }
}
