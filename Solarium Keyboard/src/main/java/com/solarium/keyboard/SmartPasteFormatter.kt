package com.solarium.keyboard

/** Result of inspecting and optionally cleaning clipboard text before pasting. */
data class CleanPasteResult(
    val text: String,
    val wasCleaned: Boolean
)

/**
 * Universal Smart Clean Paste engine.
 *
 * Uses a strict messy-text detection threshold so normal prose, URLs, emails, phone numbers,
 * and passwords are always pasted verbatim, while copied Markdown, HTML fragments, raw bullet
 * lists, and broken mid-sentence PDF/web wraps are tidied into clean readable text.
 */
object SmartPasteFormatter {
    private val URL_ONLY = Regex("""^(?:https?://|ftp://|www\.|mailto:)\S+$""", RegexOption.IGNORE_CASE)
    private val EMAIL_ONLY = Regex("""^[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}$""")
    private val PHONE_ONLY = Regex("""^\+?[\d\s\-().]{6,22}$""")
    private val CODE_FENCE_LINE = Regex("""^\s*```[A-Za-z0-9_+\-.]*\s*$""")
    private val HEADING_LINE = Regex("""^\s{0,3}#{1,6}\s+(.+?)\s*#*\s*$""")
    private val DIVIDER_LINE = Regex("""^\s*([-*_])(?:\s*\1){2,}\s*$""")
    private val BULLET_LINE = Regex("""^\s*[*+\-]\s+(.+)$""")
    private val NUMBERED_LINE = Regex("""^\s*(\d+)[.)]\s+(.+)$""")
    private val BOLD_ASTERISK = Regex("""\*\*([^*\n]+?)\*\*""")
    private val BOLD_UNDERSCORE = Regex("""(?<!\w)__([^_\n]+?)__(?!\w)""")
    private val ITALIC_ASTERISK = Regex("""(?<!\*)\*([^*\n]+?)\*(?!\*)""")
    private val ITALIC_UNDERSCORE = Regex("""(?<!\w)_([^_\n]+?)_(?!\w)""")
    private val STRIKETHROUGH = Regex("""~~([^~\n]+?)~~""")
    private val INLINE_CODE = Regex("""`([^`\n]+?)`""")
    private val MD_LINK = Regex("""\[([^\]]+)\]\((https?://[^)\s]+)\)""")
    private val HTML_TAG = Regex(
        """</?(?:br|p|div|li|ul|ol|b|strong|i|em|u|span|h[1-6]|blockquote|pre|code)\b[^>]*>""",
        RegexOption.IGNORE_CASE
    )
    private val HTML_ENTITY = Regex("""&(?:nbsp|amp|lt|gt|quot|#39|apos);""", RegexOption.IGNORE_CASE)
    private val EXCESSIVE_BLANKS = Regex("""\n[ \t]*\n[ \t]*\n+""")
    private val MULTI_SPACES = Regex("""[ \t]{2,}""")

    /** True if the string looks like a URL, email, phone number, token, or password that must never be altered. */
    private fun isProtectedVerbatim(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.length < 3) return true
        val singleLine = !trimmed.contains('\n') && !trimmed.contains('\r')
        if (singleLine) {
            if (URL_ONLY.matches(trimmed)) return true
            if (EMAIL_ONLY.matches(trimmed)) return true
            if (PHONE_ONLY.matches(trimmed) && trimmed.count { it.isDigit() } >= 6) return true
            // Single contiguous token with no whitespace (passwords, API keys, file paths, identifiers)
            if (trimmed.none { it.isWhitespace() }) {
                val hasStrongHtml = HTML_TAG.containsMatchIn(trimmed) || HTML_ENTITY.containsMatchIn(trimmed)
                val hasStrongMdBold = BOLD_ASTERISK.containsMatchIn(trimmed) || BOLD_UNDERSCORE.containsMatchIn(trimmed)
                if (!hasStrongHtml && !hasStrongMdBold) return true
            }
        }
        return false
    }

    /**
     * Evaluates whether [raw] crosses the strict messy-text detection threshold.
     * Triggers on unambiguous Markdown/HTML syntax OR at least 2 independent structural red flags.
     */
    internal fun isMessyText(raw: String): Boolean {
        if (isProtectedVerbatim(raw)) return false
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')

        // 1. Unambiguous Markdown / HTML syntax triggers
        if (HTML_TAG.containsMatchIn(normalized) || HTML_ENTITY.containsMatchIn(normalized)) return true
        if (lines.any { CODE_FENCE_LINE.matches(it) }) return true
        if (lines.any { HEADING_LINE.matches(it) }) return true
        if (BOLD_ASTERISK.containsMatchIn(normalized) || BOLD_UNDERSCORE.containsMatchIn(normalized)) return true
        if (lines.any { DIVIDER_LINE.matches(it) }) return true
        val bulletLineCount = lines.count { BULLET_LINE.matches(it) }
        if (bulletLineCount >= 2) return true

        // 2. Independent structural red flags (require >= 2 to avoid false positives on plain prose)
        var redFlags = 0
        if (bulletLineCount == 1 && lines.size >= 2) redFlags++
        if (ITALIC_ASTERISK.containsMatchIn(normalized) || ITALIC_UNDERSCORE.containsMatchIn(normalized)) redFlags++
        if (INLINE_CODE.containsMatchIn(normalized)) redFlags++
        if (MD_LINK.containsMatchIn(normalized)) redFlags++
        if (EXCESSIVE_BLANKS.containsMatchIn(normalized)) redFlags++
        if (hasMidSentenceLineWrap(lines)) redFlags++
        if (hasStrayWhitespaceAnomalies(lines)) redFlags++

        return redFlags >= 2
    }

    private fun hasMidSentenceLineWrap(lines: List<String>): Boolean {
        var wraps = 0
        for (i in 0 until lines.lastIndex) {
            val cur = lines[i].trim()
            val next = lines[i + 1].trim()
            if (cur.isEmpty() || next.isEmpty()) continue
            if (isBlockBoundaryLine(cur) || isBlockBoundaryLine(next)) continue
            val endsCleanly = cur.last() in ".!?:"
            val nextStartsContinuation = next.first().isLowerCase() ||
                (!endsCleanly && cur.last().isLetterOrDigit() && cur.length >= 24)
            if (!endsCleanly && nextStartsContinuation) {
                wraps++
                if (wraps >= 1) return true
            }
        }
        return false
    }

    private fun hasStrayWhitespaceAnomalies(lines: List<String>): Boolean {
        var hits = 0
        for (line in lines) {
            if (line.isBlank()) continue
            if (MULTI_SPACES.containsMatchIn(line.trim())) hits++
            if (line.startsWith("\t") || line.endsWith("  ")) hits++
            if (hits >= 1) return true
        }
        return false
    }

    private fun isBlockBoundaryLine(trimmed: String): Boolean =
        HEADING_LINE.matches(trimmed) ||
            BULLET_LINE.matches(trimmed) ||
            NUMBERED_LINE.matches(trimmed) ||
            DIVIDER_LINE.matches(trimmed) ||
            CODE_FENCE_LINE.matches(trimmed) ||
            trimmed.startsWith("• ")

    /**
     * Cleans [raw] only when it crosses [isMessyText].
     * Returns `wasCleaned = false` with the original [raw] verbatim whenever no cleaning was needed.
     */
    fun format(raw: String): CleanPasteResult {
        if (!isMessyText(raw)) return CleanPasteResult(raw, wasCleaned = false)

        var text = raw.replace("\r\n", "\n").replace('\r', '\n')

        // 1. HTML structure tags & entities -> clean text / newlines
        text = text
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""</(?:p|div|h[1-6]|blockquote|pre)>""", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("""<li\b[^>]*>""", RegexOption.IGNORE_CASE), "\n• ")
            .replace(HTML_TAG, "")
            .replace(Regex("""&nbsp;""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""&amp;""", RegexOption.IGNORE_CASE), "&")
            .replace(Regex("""&lt;""", RegexOption.IGNORE_CASE), "<")
            .replace(Regex("""&gt;""", RegexOption.IGNORE_CASE), ">")
            .replace(Regex("""&quot;""", RegexOption.IGNORE_CASE), "\"")
            .replace(Regex("""&#39;|&apos;""", RegexOption.IGNORE_CASE), "'")

        // 2. Parse lines into structured blocks (headings, bullets, numbered items, paragraphs, breaks)
        val rawLines = text.split('\n')
        val blocks = ArrayList<Block>()
        var inCodeFence = false

        for (rawLine in rawLines) {
            if (CODE_FENCE_LINE.matches(rawLine)) {
                inCodeFence = !inCodeFence
                if (blocks.lastOrNull() !is Block.Blank) blocks += Block.Blank
                continue
            }
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) {
                if (blocks.isNotEmpty() && blocks.last() !is Block.Blank) {
                    blocks += Block.Blank
                }
                continue
            }
            if (inCodeFence) {
                blocks += Block.Verbatim(trimmed)
                continue
            }
            if (DIVIDER_LINE.matches(trimmed)) {
                if (blocks.isNotEmpty() && blocks.last() !is Block.Blank) {
                    blocks += Block.Blank
                }
                continue
            }
            val headingMatch = HEADING_LINE.matchEntire(trimmed)
            if (headingMatch != null) {
                val title = cleanInline(headingMatch.groupValues[1])
                if (title.isNotEmpty()) {
                    if (blocks.isNotEmpty() && blocks.last() !is Block.Blank) blocks += Block.Blank
                    blocks += Block.Heading(title)
                    blocks += Block.Blank
                }
                continue
            }
            val bulletMatch = BULLET_LINE.matchEntire(trimmed)
            if (bulletMatch != null) {
                val item = cleanInline(bulletMatch.groupValues[1])
                if (item.isNotEmpty()) blocks += Block.ListItem("• $item")
                continue
            }
            if (trimmed.startsWith("• ")) {
                val item = cleanInline(trimmed.removePrefix("• "))
                if (item.isNotEmpty()) blocks += Block.ListItem("• $item")
                continue
            }
            val numberedMatch = NUMBERED_LINE.matchEntire(trimmed)
            if (numberedMatch != null) {
                val num = numberedMatch.groupValues[1]
                val item = cleanInline(numberedMatch.groupValues[2])
                if (item.isNotEmpty()) blocks += Block.ListItem("$num. $item")
                continue
            }

            val cleaned = cleanInline(trimmed)
            if (cleaned.isEmpty()) continue

            val prev = blocks.lastOrNull()
            when {
                prev is Block.Paragraph -> {
                    // Merge awkward mid-sentence line wraps smoothly into a single paragraph
                    blocks[blocks.lastIndex] = Block.Paragraph("${prev.text} $cleaned")
                }
                prev is Block.ListItem && !prev.text.last().let { it in ".!?:" } &&
                    (rawLine.startsWith("  ") || rawLine.startsWith("\t") || cleaned.first().isLowerCase()) -> {
                    blocks[blocks.lastIndex] = Block.ListItem("${prev.text} $cleaned")
                }
                else -> blocks += Block.Paragraph(cleaned)
            }
        }

        // Trim leading/trailing blanks and assemble cleanly
        while (blocks.firstOrNull() is Block.Blank) blocks.removeAt(0)
        while (blocks.lastOrNull() is Block.Blank) blocks.removeAt(blocks.lastIndex)

        val out = StringBuilder()
        for (i in blocks.indices) {
            when (val b = blocks[i]) {
                Block.Blank -> {
                    if (out.isNotEmpty() && !out.endsWith("\n\n")) {
                        if (out.endsWith("\n")) out.append('\n') else out.append("\n\n")
                    }
                }
                is Block.Heading -> {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append("\n\n")
                    out.append(b.text)
                }
                is Block.ListItem -> {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    out.append(b.text)
                }
                is Block.Paragraph -> {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    out.append(b.text)
                }
                is Block.Verbatim -> {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    out.append(b.text)
                }
            }
        }

        val finalText = out.toString()
            .replace(EXCESSIVE_BLANKS, "\n\n")
            .trim()

        if (finalText.isEmpty() || finalText == raw) {
            return CleanPasteResult(raw, wasCleaned = false)
        }
        return CleanPasteResult(finalText, wasCleaned = true)
    }

    private fun cleanInline(line: String): String {
        var s = line
        s = MD_LINK.replace(s) { m -> "${m.groupValues[1]} (${m.groupValues[2]})" }
        s = INLINE_CODE.replace(s) { it.groupValues[1] }
        s = BOLD_ASTERISK.replace(s) { it.groupValues[1] }
        s = BOLD_UNDERSCORE.replace(s) { it.groupValues[1] }
        s = STRIKETHROUGH.replace(s) { it.groupValues[1] }
        s = ITALIC_ASTERISK.replace(s) { it.groupValues[1] }
        s = ITALIC_UNDERSCORE.replace(s) { it.groupValues[1] }
        s = MULTI_SPACES.replace(s, " ")
        return s.trim()
    }

    private sealed class Block {
        data object Blank : Block()
        data class Heading(val text: String) : Block()
        data class ListItem(val text: String) : Block()
        data class Paragraph(val text: String) : Block()
        data class Verbatim(val text: String) : Block()
    }
}
