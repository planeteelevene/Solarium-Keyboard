package com.solarium.keyboard

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Paint as AndroidPaint
import android.text.Spanned
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.emoji2.bundled.BundledEmojiCompatConfig
import androidx.emoji2.text.EmojiCompat
import androidx.emoji2.text.EmojiSpan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

// ============================================================================
// EMOJI: THE UNICODE 18 CATALOGUE, SEARCH, SKIN TONES AND BUILT-IN STYLES
// The catalogue and the style sheets are assembled by the script tools/emoji/build_emoji.py.
// ============================================================================

/**
 * Configures EmojiCompat (emoji2-bundled 1.7.0) with replaceAll=true and
 * useAfterUpdatableSystemFonts=true (API 35+) so composite directional hand emojis
 * and multi-skin-tone ligatures render as atomic glyphs rather than split blocks.
 */
object EmojiCompatSupport {
    private val initExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SolariumEmojiCompat").apply { isDaemon = true }
    }

    /** Increments when EmojiCompat finishes loading so Compose emoji grids re-evaluate immediately. */
    var readyVersion by mutableStateOf(0)
        private set

    fun isReady(): Boolean = runCatching {
        EmojiCompat.isConfigured() && EmojiCompat.get().loadState == EmojiCompat.LOAD_STATE_SUCCEEDED
    }.getOrDefault(false)

    fun ensureInit(context: Context) {
        if (runCatching { EmojiCompat.isConfigured() }.getOrDefault(false)) return
        val app = context.applicationContext
        runCatching {
            val config = BundledEmojiCompatConfig(app, initExecutor)
                .setReplaceAll(true)
                .setUseAfterUpdatableSystemFonts(true)
                .registerInitCallback(object : EmojiCompat.InitCallback() {
                    override fun onInitialized() {
                        EmojiRenderGuard.clearCache()
                        readyVersion++
                        EmojiCatalog.onEmojiCompatReady(app)
                        EmojiRecents.sanitize(app)
                    }

                    override fun onFailed(throwable: Throwable?) {
                        android.util.Log.w("SolariumKeyboard", "EmojiCompat init failed", throwable)
                    }
                })
            EmojiCompat.init(config)
        }
    }
}

/**
 * Pure, deterministic skin-tone builder for standard handshake 🤝 and single-base emojis.
 */
object EmojiSkinToneBuilder {
    val FITZPATRICK_TONES: List<Int> = listOf(0x1F3FB, 0x1F3FC, 0x1F3FD, 0x1F3FE, 0x1F3FF)
    const val HANDSHAKE_CP = 0x1F91D

    private fun cpToString(cp: Int): String = String(Character.toChars(cp))

    /** True for standard Handshake 🤝 (with or without single-tone modifier). */
    fun isHandshake(emoji: String): Boolean {
        val base = emoji.codePoints().toArray().filterNot { isFitzpatrickModifier(it) || it == 0xFE0F }
        return base.size == 1 && base[0] == HANDSHAKE_CP
    }

    /** Builds a valid single-modifier Unicode handshake emoji (🤝 or 🤝🏻..🤝🏿). */
    fun buildHandshake(toneCp: Int?): String {
        val t = toneCp?.takeIf(::isFitzpatrickModifier)
        if (t == null) return cpToString(HANDSHAKE_CP)
        return StringBuilder().appendCodePoint(HANDSHAKE_CP).appendCodePoint(t).toString()
    }

    /** Applies a single Fitzpatrick modifier directly after a single-base hand/handshake emoji. */
    fun applySingleTone(baseEmoji: String, toneCp: Int): String {
        val normalized = normalizeEmojiForRendering(baseEmoji)
        if (!isFitzpatrickModifier(toneCp)) return normalized
        if (isHandshake(normalized)) return buildHandshake(toneCp)
        val baseCps = normalized.codePoints().toArray().filterNot { isFitzpatrickModifier(it) || it == 0xFE0F }
        if (baseCps.size == 1) {
            return StringBuilder().appendCodePoint(baseCps[0]).appendCodePoint(toneCp).toString()
        }
        return normalized
    }

    /** Builds the 5 Fitzpatrick single-tone variants for a single-base emoji or 🤝. */
    fun singleToneVariants(baseEmoji: String): List<String> =
        FITZPATRICK_TONES.map { applySingleTone(baseEmoji, it) }
}

object SkinTone {
    private const val KEY = "global_emoji_skin_tone"
    private var loaded = false
    var tone by mutableStateOf(0)
        private set

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        tone = runCatching { KeyboardPrefs.prefs(context).getInt(KEY, 0) }.getOrDefault(0)
            .takeIf { it in 0x1F3FB..0x1F3FF } ?: 0
    }

    fun choose(context: Context, emoji: String) {
        val modifiers = emoji.codePoints().toArray().filter { it in 0x1F3FB..0x1F3FF }
        tone = modifiers.firstOrNull() ?: 0
        loaded = true
        KeyboardPrefs.edit(context) { putInt(KEY, tone) }
    }

    fun apply(item: EmojiItem?, emoji: String): String {
        if (tone == 0) {
            if (EmojiSkinToneBuilder.isHandshake(emoji)) {
                return EmojiSkinToneBuilder.buildHandshake(null)
            }
            if (item != null) return item.emoji
            return emoji
        }

        if (EmojiSkinToneBuilder.isHandshake(emoji)) {
            return EmojiSkinToneBuilder.applySingleTone(emoji, tone)
        }

        if (item != null && item.variants.isNotEmpty()) {
            val matched = item.variants.firstOrNull { variant ->
                val mods = variant.codePoints().toArray().filter { it in 0x1F3FB..0x1F3FF }
                mods.isNotEmpty() && mods.all { it == tone }
            }
            if (matched != null) return matched
        }

        val baseCps = emoji.codePoints().toArray().filterNot { it in 0x1F3FB..0x1F3FF || it == 0xFE0F }
        if (baseCps.size == 1) {
            return StringBuilder().appendCodePoint(baseCps[0]).appendCodePoint(tone).toString()
        }

        return emoji
    }
}

@Immutable
class EmojiItem(
    val emoji: String,
    /** The number in the style sheets; a tone variant's numbers follow straight after the base one. */
    val index: Int,
    val variants: List<String>,
    val nameEn: String,
    val nameRu: String,
    /** Names and keywords in lowercase, words separated by spaces — for search. */
    val haystack: String,
    /** The system font can draw this emoji (new emoji on old Android — it cannot). */
    val system: Boolean
) {
    // Lowercase names are computed once when the catalogue loads: the search runs for every typed letter,
    // and lowercase() used to be called for each of the ~3800 emoji on every request.
    val nameEnLower: String = nameEn.lowercase()
    val nameRuLower: String = nameRu.lowercase()
}

@Immutable
data class EmojiCategory(val id: String, val icon: String, val items: List<EmojiItem>) {
    val title: String get() = tr(TITLES[id] ?: id)

    companion object {
        val TITLES = mapOf(
            "smileys" to "Smileys & emotion", "people" to "People", "nature" to "Animals & nature",
            "food" to "Food & drink", "travel" to "Travel & places", "activities" to "Activities",
            "objects" to "Objects", "symbols" to "Symbols", "flags" to "Flags"
        )
        val ICONS = mapOf(
            "smileys" to "😀", "people" to "👋", "nature" to "🐻", "food" to "🍔", "travel" to "✈️",
            "activities" to "⚽", "objects" to "💡", "symbols" to "💕", "flags" to "🏳️"
        )
    }
}

object EmojiCatalog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + BackgroundErrors)
    var categories by mutableStateOf<List<EmojiCategory>>(emptyList())
        private set
    @Volatile private var started = false
    /** The emoji and its variants (with and without FE0F) → the number in the sheets. */
    @Volatile private var indices: Map<String, Int> = emptyMap()
    @Volatile private var items: Map<String, EmojiItem> = emptyMap()
    /** A flat list of base emoji: the search does not walk the categories and variant lists. */
    @Volatile private var allItems: List<EmojiItem> = emptyList()

    /** The emoji panel is open — load straight away, without a delay. */
    @Volatile private var urgent = false

    private const val EMOJI_CACHE_VER_KEY = "emoji_catalog_cache_version_v2"

    private fun normalizeBaseKey(emoji: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < emoji.length) {
            val cp = emoji.codePointAt(i)
            val len = Character.charCount(cp)
            if (cp !in 0x1F3FB..0x1F3FF && cp != 0xFE0F) {
                sb.appendCodePoint(cp)
            }
            i += len
        }
        return sb.toString()
    }

    /**
     * The catalogue (≈3800 emoji, checked for what the system can draw) is assembled in the background. When the
     * keyboard starts — with a delay, so as not to hinder the first key presses; if the emoji panel was opened earlier — at once.
     */
    fun warmUp(context: Context, now: Boolean = false) {
        if (now) urgent = true
        val currentVer = BuildConfig.VERSION_CODE
        val prefs = KeyboardPrefs.prefs(context)
        if (prefs.getInt(EMOJI_CACHE_VER_KEY, -1) != currentVer) {
            started = false
            synchronized(cache) { cache.clear() }
            prefs.edit().putInt(EMOJI_CACHE_VER_KEY, currentVer).apply()
        }
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            var waited = 0
            while (!urgent && waited < 4000) {
                delay(100)
                waited += 100
            }
            val list = runCatching { load(app) }.getOrDefault(emptyList())
            withContext(Dispatchers.Main) { categories = list }
        }
    }

    /** Re-evaluates catalog system/EmojiCompat support once EmojiCompat metadata finishes loading. */
    fun onEmojiCompatReady(context: Context) {
        if (categories.isEmpty()) return
        val app = context.applicationContext
        scope.launch {
            val refreshed = runCatching { load(app) }.getOrDefault(emptyList())
            if (refreshed.isNotEmpty()) {
                synchronized(cache) { cache.clear() }
                withContext(Dispatchers.Main) { categories = refreshed }
            }
        }
    }

    private fun load(context: Context): List<EmojiCategory> {
        val paint = AndroidPaint()
        val out = ArrayList<EmojiCategory>()
        val idx = HashMap<String, Int>(8192)
        val byEmoji = HashMap<String, EmojiItem>(4096)
        val flat = ArrayList<EmojiItem>(4096)
        val seenBaseKeys = HashSet<String>()
        var group: String? = null
        var groupItems = ArrayList<EmojiItem>()
        var n = 0
        fun flush() {
            val g = group ?: return
            out += EmojiCategory(g, EmojiCategory.ICONS[g] ?: "😀", groupItems)
        }
        context.assets.open("emoji/emoji.txt").bufferedReader().useLines { lines ->
            for (line in lines) {
                if (line.isEmpty()) continue
                // the heading is “#symbols”; the emoji row #️⃣ also starts with “#”, but a tab follows it.
                // It used to open an extra “😀” tab before the flags, and the tab icons in the settings shifted by one
                if (line[0] == '#' && line.length > 1 && line.indexOf('\t') < 0 && line[1].isLetter()) {
                    flush()
                    group = line.substring(1)
                    groupItems = ArrayList()
                    seenBaseKeys.clear()
                    continue
                }
                val p = line.split('\t')
                if (p.size < 5) continue
                val emoji = p[0]
                val baseKey = normalizeBaseKey(emoji)
                val ok = EmojiRenderGuard.canRenderWithSystemOrCompat(emoji, paint)

                val variants = if (p[1].isEmpty()) emptyList() else p[1].split(' ')
                val hay = " " + (p[2] + " " + p[3] + " " + p[4]).lowercase().replace(" | ", " ") + " "
                val spriteVariants = p.getOrNull(5)?.toIntOrNull() ?: variants.size
                val item = EmojiItem(emoji, if (spriteVariants >= 0) n else -1, variants, p[2], p[3], hay, ok)

                // Deduplicate base emoji entries in the primary grid
                if (seenBaseKeys.add(baseKey)) {
                    groupItems += item
                    flat += item
                }
                byEmoji[emoji] = item
                if (spriteVariants >= 0) {
                    idx[emoji] = n
                    idx.putIfAbsent(emoji.replace("️", ""), n)
                    n++
                }
                for ((i, v) in variants.withIndex()) {
                    byEmoji[v] = item
                    if (i >= spriteVariants) continue
                    idx[v] = n
                    idx.putIfAbsent(v.replace("️", ""), n)
                    n++
                }
            }
        }
        flush()
        indices = idx
        items = byEmoji
        allItems = flat
        return out
    }

    fun indexOf(emoji: String): Int = indices[emoji] ?: indices[emoji.replace("️", "")] ?: -1

    /** The base emoji (for a tone variant — its base). */
    fun item(emoji: String): EmojiItem? =
        items[emoji]
            ?: items[normalizeEmojiForRendering(emoji)]
            ?: if (EmojiSkinToneBuilder.isHandshake(emoji)) items["🤝"] else null

    /**
     * Recent queries: the search panel is recomputed for every typed letter, and a full scan of the catalogue
     * with sorting is the most expensive part. The cache is small, so memory does not grow.
     */
    private val cache = object : LinkedHashMap<String, List<EmojiItem>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<EmojiItem>>?): Boolean = size > 24
    }

    /** Splitting the query on spaces without Regex: it was compiled on every search call. */
    private fun words(query: String): List<String> {
        val out = ArrayList<String>(4)
        val sb = StringBuilder()
        for (ch in query) {
            if (ch.isWhitespace()) {
                if (sb.isNotEmpty()) { out += sb.toString(); sb.clear() }
            } else sb.append(ch)
        }
        if (sb.isNotEmpty()) out += sb.toString()
        return out
    }

    /** Search by names and keywords in English and Russian (e.g. "cat", "heart", "laughter"). */
    fun search(query: String, limit: Int = 120): List<EmojiItem> {
        val tokens = words(query.trim().lowercase())
        val list = allItems
        if (tokens.isEmpty() || list.isEmpty()) return emptyList()
        val key = "$limit|${tokens.joinToString(" ")}"
        synchronized(cache) { cache[key] }?.let { return it }
        val scored = ArrayList<Pair<Int, EmojiItem>>()
        for (it in list) {
            var score = 0
            for (t in tokens) {
                val s = when {
                    it.nameRuLower == t || it.nameEnLower == t -> 0
                    it.haystack.contains(" $t ") -> 1
                    it.haystack.contains(" $t") -> 2
                    it.haystack.contains(t) -> 4
                    else -> -1
                }
                if (s < 0) { score = -1; break }
                score += s
            }
            if (score >= 0) scored += score to it
        }
        val result = scored.sortedWith(compareBy({ it.first }, { it.second.index })).take(limit).map { it.second }
        synchronized(cache) { cache[key] = result }
        return result
    }
}

/** Kind of built-in emoji pack discovered under assets/emoji/. */
enum class EmojiPackKind { SPRITE, FONT }

/** Metadata for a built-in emoji pack discovered under assets/emoji/. */
@Immutable
data class EmojiPackDef(
    val id: String,
    val title: String,
    val license: String,
    val kind: EmojiPackKind,
    /** Folder path for SPRITE packs ("emoji/google") or font asset path for FONT packs ("emoji/samsung/Samsung One UI 8.5 Emoji.ttf"). */
    val assetPath: String
)

/**
 * Normalises an emoji sequence before shaping/rendering:
 * removes stray U+FE0F immediately preceding a Fitzpatrick skin-tone modifier (U+1F3FB..U+1F3FF),
 * which per UTS #51 prevents HarfBuzz from splitting the base emoji and tone swatch.
 */
internal fun normalizeEmojiForRendering(emoji: String): String {
    if (emoji.isEmpty()) return emoji
    val cps = emoji.codePoints().toArray()
    if (cps.size < 2) return emoji
    var changed = false
    val sb = StringBuilder(emoji.length)
    for (i in cps.indices) {
        val cp = cps[i]
        val next = cps.getOrNull(i + 1)
        if (cp == 0xFE0F && next != null && next in 0x1F3FB..0x1F3FF) {
            changed = true
            continue
        }
        sb.appendCodePoint(cp)
    }
    return if (changed) sb.toString() else emoji
}

internal fun isFitzpatrickModifier(cp: Int): Boolean = cp in 0x1F3FB..0x1F3FF

/**
 * Single-glyph advance width guard: a combined emoji ligature (e.g. 🫹🏼, 🫺🏼, 🫱🏻‍🫲🏼)
 * measures close to one reference emoji width (😀 ≈ 1.0×), whereas a split fallback
 * (yellow base emoji + side colour square or two adjacent hands) measures ~2.0× wider.
 */
internal fun isSingleGlyphWidth(seqWidth: Float, refEmojiWidth: Float): Boolean =
    refEmojiWidth <= 0f || seqWidth <= refEmojiWidth * 1.45f

/**
 * Pure, deterministic fallback resolver for composite skin-tone and multi-skin-tone ZWJ emojis.
 * Prevents split yellow-hand + colour-square rendering by validating the full sequence against [canRender]
 * and automatically falling back to a supported single-tone or neutral base emoji (or null to hide).
 */
internal fun resolveRenderableEmojiSequence(
    emoji: String,
    canRender: (String) -> Boolean
): String? {
    val trimmed = emoji.trim()
    if (trimmed.isEmpty()) return null
    val normalized = normalizeEmojiForRendering(trimmed)
    val cps = normalized.codePoints().toArray()
    if (cps.isEmpty()) return null

    // Reject stray standalone Fitzpatrick tone blocks / ZWJ / VS16 fragments
    if (cps.all { isFitzpatrickModifier(it) || it == 0xFE0F || it == 0x200D }) return null

    if (canRender(normalized)) return normalized

    val modifiers = cps.filter { isFitzpatrickModifier(it) }
    if (modifiers.isEmpty()) return null

    // General multi-skin-tone ZWJ sequences: try unified single-tone first
    if (modifiers.size >= 2 && modifiers.distinct().size > 1) {
        val primaryMod = modifiers.first()
        val unified = buildString {
            for (cp in cps) appendCodePoint(if (isFitzpatrickModifier(cp)) primaryMod else cp)
        }
        if (unified != normalized && canRender(unified)) return unified
    }

    // Neutral base fallback (strip all Fitzpatrick modifiers)
    val withoutMods = cps.filterNot { isFitzpatrickModifier(it) }
    val neutral = buildString {
        for (cp in withoutMods) appendCodePoint(cp)
    }
    if (neutral.isNotEmpty() && canRender(neutral)) return neutral

    // Some text-default base emojis (e.g. ✌, ☝, ⛹) expect VS16 when stripped of a skin tone
    if (withoutMods.size == 1) {
        val neutralVs16 = buildString {
            appendCodePoint(withoutMods[0])
            appendCodePoint(0xFE0F)
        }
        if (canRender(neutralVs16)) return neutralVs16
    }

    return null
}

/**
 * Validates emoji & skin-tone ligature renderability via EmojiCompat single-span verification
 * and Paint.hasGlyph + single-glyph advance width measurement so split yellow-base + colour-square
 * sequences are always rejected and cleanly replaced with their single-glyph fallback.
 */
object EmojiRenderGuard {
    private const val WIDTH_REF_EMOJI = "\uD83D\uDE00"
    private val cache = ConcurrentHashMap<String, Boolean>()
    private val paintByKey = ConcurrentHashMap<String, AndroidPaint>()

    fun clearCache() {
        cache.clear()
        paintByKey.clear()
    }

    private fun systemPaint(): AndroidPaint = paintByKey.getOrPut("SYSTEM") { AndroidPaint() }

    private fun fontPaint(context: Context, style: String, customFontVersion: Long): AndroidPaint? {
        val key = "$style:$customFontVersion"
        paintByKey[key]?.let { return it }
        val tf = FontRepository.emojiTypefaceForStyle(context, style, customFontVersion) ?: return null
        return AndroidPaint().apply { typeface = tf }.also { paintByKey[key] = it }
    }

    private fun needsSingleGlyphCheck(cps: IntArray): Boolean =
        cps.size > 1 && cps.any { isFitzpatrickModifier(it) || it == 0x200D }

    /**
     * True only if bundled EmojiCompat recognizes and replaces the ENTIRE [emoji] sequence
     * with ONE single full-range [EmojiSpan] (never partial spans that split base + tone square).
     */
    @Suppress("DEPRECATION")
    fun isSingleEmojiCompatSpan(emoji: String): Boolean {
        val normalized = normalizeEmojiForRendering(emoji)
        if (normalized.isEmpty() || !EmojiCompatSupport.isReady()) return false
        return runCatching {
            val ec = EmojiCompat.get()
            if (ec.getEmojiMatch(normalized, Int.MAX_VALUE) != EmojiCompat.EMOJI_SUPPORTED ||
                !ec.hasEmojiGlyph(normalized)
            ) return@runCatching false
            val processed = ec.process(normalized)
            if (processed !is Spanned) return@runCatching false
            val spans = processed.getSpans(0, processed.length, EmojiSpan::class.java)
            spans.size == 1 &&
                processed.getSpanStart(spans[0]) == 0 &&
                processed.getSpanEnd(spans[0]) == processed.length
        }.getOrDefault(false)
    }

    /**
     * Verifies both [AndroidPaint.hasGlyph] AND single-glyph advance width so fonts that shape
     * a skin-tone sequence into two adjacent glyphs (yellow base + colour swatch) fail the guard.
     */
    fun isSingleGlyphRendered(normalized: String, paint: AndroidPaint): Boolean {
        if (normalized.isEmpty()) return false
        val hasGlyph = runCatching { paint.hasGlyph(normalized) }.getOrDefault(false)
        if (!hasGlyph) return false
        val cps = normalized.codePoints().toArray()
        if (!needsSingleGlyphCheck(cps)) return true
        return runCatching {
            val measurePaint = AndroidPaint(paint).apply { textSize = 64f }
            val refW = measurePaint.measureText(WIDTH_REF_EMOJI)
            val seqW = measurePaint.measureText(normalized)
            isSingleGlyphWidth(seqW, refW)
        }.getOrDefault(true)
    }

    /** True if the active custom/.ttf font pack itself natively shapes [emoji] as one combined glyph. */
    fun packHasGlyph(context: Context, emoji: String, style: String, customFontVersion: Long = 0L): Boolean {
        val normalized = normalizeEmojiForRendering(emoji)
        if (normalized.isEmpty()) return false
        val normStyle = EmojiStyles.normalizeStyle(style)
        val p = fontPaint(context, normStyle, customFontVersion) ?: return false
        return isSingleGlyphRendered(normalized, p)
    }

    private val rawSystemPaint = AndroidPaint().apply { textSize = 64f }

    /**
     * Validates whether [sequence] renders as a single combined glyph on a raw, un-spanned system Paint
     * instance (no EmojiCompat spans attached, measuring what external apps like WhatsApp see).
     * Measures baseWidth = rawSystemPaint.measureText(baseEmoji) against modifiedWidth = rawSystemPaint.measureText(sequence).
     * If modifiedWidth > baseWidth * 1.35f, treats the skin-toned variant as unsupported (rendering base + color box).
     */
    fun isSupportedSingleGlyph(sequence: String): Boolean {
        val normalized = normalizeEmojiForRendering(sequence)
        if (normalized.isEmpty()) return false
        val cps = normalized.codePoints().toArray()
        val modifiers = cps.filter { isFitzpatrickModifier(it) }
        if (modifiers.isEmpty()) {
            return runCatching { rawSystemPaint.hasGlyph(normalized) }.getOrDefault(true)
        }
        val hasGlyph = runCatching { rawSystemPaint.hasGlyph(normalized) }.getOrDefault(false)
        if (!hasGlyph) return false

        val baseCps = cps.filterNot { isFitzpatrickModifier(it) || it == 0xFE0F }
        if (baseCps.isEmpty()) return false
        val baseEmoji = buildString { for (cp in baseCps) appendCodePoint(cp) }

        return runCatching {
            val baseWidth = rawSystemPaint.measureText(baseEmoji)
            val modifiedWidth = rawSystemPaint.measureText(normalized)
            if (baseWidth <= 0f) false
            else modifiedWidth <= baseWidth * 1.35f
        }.getOrDefault(false)
    }

    /** Strips all Fitzpatrick skin-tone modifiers (U+1F3FB–U+1F3FF) from [sequence]. */
    fun stripSkinTones(sequence: String): String {
        val normalized = normalizeEmojiForRendering(sequence)
        if (EmojiSkinToneBuilder.isHandshake(normalized)) {
            return EmojiSkinToneBuilder.buildHandshake(null)
        }
        val cps = normalized.codePoints().toArray().filterNot { isFitzpatrickModifier(it) }
        if (cps.isEmpty()) return sequence
        return buildString { for (cp in cps) appendCodePoint(cp) }
    }

    fun canRenderWithSystemOrCompat(emoji: String, fallbackPaint: AndroidPaint? = null): Boolean {
        val normalized = normalizeEmojiForRendering(emoji)
        if (normalized.isEmpty()) return false
        val cps = normalized.codePoints().toArray()
        if (cps.all { isFitzpatrickModifier(it) || it == 0xFE0F || it == 0x200D }) return false

        // Validate raw system paint pixel-width ratio for skin-tone modified sequences
        if (cps.any { isFitzpatrickModifier(it) } && !isSupportedSingleGlyph(normalized)) {
            return false
        }

        if (isSingleEmojiCompatSpan(normalized)) return true
        val paint = fallbackPaint ?: systemPaint()
        return isSingleGlyphRendered(normalized, paint)
    }

    fun canRender(context: Context, emoji: String, style: String, customFontVersion: Long = 0L): Boolean {
        val normalized = normalizeEmojiForRendering(emoji)
        if (normalized.isEmpty()) return false
        val normStyle = EmojiStyles.normalizeStyle(style)
        val cacheKey = "$normStyle|$customFontVersion|${EmojiCompatSupport.readyVersion}|$normalized"
        cache[cacheKey]?.let { return it }

        val result = when {
            EmojiStyles.isImageStyle(context, normStyle) -> {
                val idx = EmojiCatalog.indexOf(normalized)
                EmojiStyles.has(context, normStyle, idx) || canRenderWithSystemOrCompat(normalized)
            }
            normStyle == EmojiStyles.CUSTOM || EmojiStyles.isFontStyle(context, normStyle) -> {
                val p = fontPaint(context, normStyle, customFontVersion)
                val packHas = p != null && isSingleGlyphRendered(normalized, p)
                packHas || canRenderWithSystemOrCompat(normalized)
            }
            else -> canRenderWithSystemOrCompat(normalized)
        }
        if (cache.size > 16_000) cache.clear()
        cache[cacheKey] = result
        return result
    }

    /** Returns the emoji or its supported single-tone / neutral base fallback, or null if unrenderable. */
    fun resolveForDisplay(context: Context, emoji: String, style: String, customFontVersion: Long = 0L): String? =
        resolveRenderableEmojiSequence(emoji) { candidate ->
            canRender(context, candidate, style, customFontVersion)
        }

    /** Filters an item's skin-tone variants down to only those renderable as atomic ligatures. */
    fun supportedVariants(context: Context, item: EmojiItem, style: String, customFontVersion: Long = 0L): List<String> {
        val candidates = when {
            item.variants.isNotEmpty() -> item.variants
            EmojiSkinToneBuilder.isHandshake(item.emoji) ->
                EmojiSkinToneBuilder.singleToneVariants(item.emoji)
            else -> emptyList()
        }
        if (candidates.isEmpty()) return emptyList()
        return candidates.filter { canRender(context, it, style, customFontVersion) }
    }
}

/** Built-in emoji styles — dynamically scanned from assets/emoji/ (sprite sheets and .ttf/.otf font packs). */
object EmojiStyles {
    const val SYSTEM = "SYSTEM"
    const val CUSTOM = "CUSTOM"
    const val SAMSUNG = "samsung"
    const val GOOGLE = "google"
    const val TWEMOJI = "twemoji"
    const val OPENMOJI = "openmoji"
    const val FACEBOOK = "facebook"
    const val MICROSOFT = "microsoft"
    private const val CELL = 64
    private const val GRID = 16

    private val REMOVED_PACKS = setOf("blob")

    private val PACK_ORDER = listOf(TWEMOJI, GOOGLE, OPENMOJI, SAMSUNG, FACEBOOK, MICROSOFT)

    private val KNOWN_META: Map<String, Pair<String, String>> = mapOf(
        TWEMOJI to ("Twemoji (Discord, X)" to "CC-BY 4.0"),
        GOOGLE to ("Google Noto Emoji" to "Apache 2.0"),
        OPENMOJI to ("OpenMoji" to "CC BY-SA 4.0"),
        SAMSUNG to ("Samsung One UI 8.5" to "Built-in font"),
        FACEBOOK to ("Facebook Emoji" to "Built-in font"),
        MICROSOFT to ("Microsoft Emoji" to "Built-in font")
    )

    /** Fallback static registry (used in pure JVM tests without an Android Context). */
    val defaultBuiltIn: List<EmojiPackDef> = listOf(
        EmojiPackDef(TWEMOJI, "Twemoji (Discord, X)", "CC-BY 4.0", EmojiPackKind.SPRITE, "emoji/twemoji"),
        EmojiPackDef(GOOGLE, "Google Noto Emoji", "Apache 2.0", EmojiPackKind.SPRITE, "emoji/google"),
        EmojiPackDef(OPENMOJI, "OpenMoji", "CC BY-SA 4.0", EmojiPackKind.SPRITE, "emoji/openmoji"),
        EmojiPackDef(SAMSUNG, "Samsung One UI 8.5", "Built-in font", EmojiPackKind.FONT, "emoji/samsung/Samsung One UI 8.5 Emoji.ttf"),
        EmojiPackDef(FACEBOOK, "Facebook Emoji", "Built-in font", EmojiPackKind.FONT, "emoji/facebook/Facebook Emoji.ttf"),
        EmojiPackDef(MICROSOFT, "Microsoft Emoji", "Built-in font", EmojiPackKind.FONT, "emoji/microsoft/Microsoft Emoji Package.ttf")
    )

    /** Maps legacy/removed emoji style identifiers onto valid current pack ids. */
    fun normalizeStyle(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return SYSTEM
        return when (trimmed.lowercase()) {
            "system" -> SYSTEM
            "custom" -> CUSTOM
            "noto" -> GOOGLE
            "blob" -> SYSTEM
            "samsung" -> SAMSUNG
            "facebook" -> FACEBOOK
            "microsoft" -> MICROSOFT
            "google" -> GOOGLE
            "twemoji" -> TWEMOJI
            "openmoji" -> OPENMOJI
            else -> trimmed.lowercase().takeIf { it !in REMOVED_PACKS } ?: SYSTEM
        }
    }

    @Volatile private var discovered: List<EmojiPackDef>? = null
    private val have = ConcurrentHashMap<String, BitSet>()
    private val counts = ConcurrentHashMap<String, Int>()
    private val sheets = LruCache<String, ImageBitmap>(4)

    /**
     * Scans assets/emoji/ for all built-in sprite packs (index.txt + *.webp) and font packs (*.ttf / *.otf),
     * excluding removed packs such as "blob".
     */
    fun builtIn(context: Context): List<EmojiPackDef> {
        discovered?.let { return it }
        val assets = context.applicationContext.assets
        val dirs = runCatching { assets.list("emoji").orEmpty() }.getOrDefault(emptyArray())
        val found = ArrayList<EmojiPackDef>()
        for (entry in dirs) {
            val id = entry.lowercase()
            if (id in REMOVED_PACKS || entry.startsWith(".") || entry.endsWith(".txt")) continue
            val children = runCatching { assets.list("emoji/$entry").orEmpty() }.getOrDefault(emptyArray())
            if (children.isEmpty()) continue
            val hasIndex = children.any { it == "index.txt" }
            val hasWebp = children.any { it.endsWith(".webp", ignoreCase = true) }
            val fontFile = children.firstOrNull { it.endsWith(".ttf", ignoreCase = true) || it.endsWith(".otf", ignoreCase = true) }
            val jsonFile = children.firstOrNull { it.endsWith(".json", ignoreCase = true) }
            val metaFromJson = jsonFile?.let { jf ->
                runCatching {
                    val obj = org.json.JSONObject(assets.open("emoji/$entry/$jf").bufferedReader().use { r -> r.readText() })
                    val t = obj.optString("title").ifBlank { obj.optString("name") }
                    val lic = obj.optString("license").ifBlank { obj.optString("licence") }
                    if (t.isNotBlank()) t to lic else null
                }.getOrNull()
            }
            val known = KNOWN_META[id]
            when {
                hasIndex && hasWebp -> {
                    val title = metaFromJson?.first ?: known?.first ?: entry.replaceFirstChar { it.uppercase() }
                    val lic = metaFromJson?.second?.ifBlank { null } ?: known?.second ?: "Built-in"
                    found += EmojiPackDef(id, title, lic, EmojiPackKind.SPRITE, "emoji/$entry")
                }
                fontFile != null -> {
                    val fallbackTitle = fontFile.substringBeforeLast('.').replace('_', ' ').trim()
                    val title = metaFromJson?.first ?: known?.first ?: fallbackTitle
                    val lic = metaFromJson?.second?.ifBlank { null } ?: known?.second ?: "Built-in font"
                    found += EmojiPackDef(id, title, lic, EmojiPackKind.FONT, "emoji/$entry/$fontFile")
                }
            }
        }
        val sorted = if (found.isEmpty()) defaultBuiltIn else found.sortedWith(
            compareBy<EmojiPackDef> { val i = PACK_ORDER.indexOf(it.id); if (i >= 0) i else Int.MAX_VALUE }
                .thenBy { it.title.lowercase() }
        )
        discovered = sorted
        return sorted
    }

    fun findPack(context: Context, style: String): EmojiPackDef? {
        val norm = normalizeStyle(style)
        return builtIn(context).firstOrNull { it.id == norm }
    }

    fun isImageStyle(context: Context, style: String): Boolean =
        findPack(context, style)?.kind == EmojiPackKind.SPRITE

    fun isFontStyle(context: Context, style: String): Boolean =
        findPack(context, style)?.kind == EmojiPackKind.FONT

    fun fontAssetPath(context: Context, style: String): String? =
        findPack(context, style)?.takeIf { it.kind == EmojiPackKind.FONT }?.assetPath

    private fun index(context: Context, style: String): BitSet {
        val norm = normalizeStyle(style)
        return have.getOrPut(norm) {
            val bits = BitSet()
            val pack = findPack(context, norm)
            val basePath = pack?.assetPath ?: "emoji/$norm"
            runCatching {
                val s = context.assets.open("$basePath/index.txt").bufferedReader().use { it.readText() }
                for (i in s.indices) if (s[i] == '1') bits.set(i)
            }
            bits
        }
    }

    fun emojiCount(context: Context, pack: EmojiPackDef): Int {
        counts[pack.id]?.let { return it }
        val count = when (pack.kind) {
            EmojiPackKind.SPRITE -> index(context, pack.id).cardinality()
            EmojiPackKind.FONT -> {
                val catalogCount = EmojiCatalog.categories.sumOf { it.items.size }
                if (catalogCount > 0) {
                    val tf = FontRepository.assetEmojiTypeface(context, pack.assetPath)
                    if (tf != null) {
                        val paint = AndroidPaint().apply { typeface = tf }
                        EmojiCatalog.categories.sumOf { cat ->
                            cat.items.count { item -> runCatching { paint.hasGlyph(item.emoji) }.getOrDefault(false) }
                        }.takeIf { it > 0 } ?: catalogCount
                    } else catalogCount
                } else 0
            }
        }
        if (count > 0) counts[pack.id] = count
        return count
    }

    fun has(context: Context, style: String, index: Int): Boolean =
        index >= 0 && index(context, style).get(index)

    fun cached(style: String, sheet: Int): ImageBitmap? = sheets.get("${normalizeStyle(style)}/$sheet")

    suspend fun sheet(context: Context, style: String, sheet: Int): ImageBitmap? {
        val norm = normalizeStyle(style)
        val key = "$norm/$sheet"
        sheets.get(key)?.let { return it }
        val basePath = findPack(context, norm)?.assetPath ?: "emoji/$norm"
        return withContext(Dispatchers.IO) {
            sheets.get(key) ?: runCatching {
                context.assets.open("$basePath/$sheet.webp").use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
            }.getOrNull()?.also { sheets.put(key, it) }
        }
    }

    fun srcOffset(index: Int): IntOffset {
        val i = index % (GRID * GRID)
        return IntOffset((i % GRID) * CELL, (i / GRID) * CELL)
    }

    val srcSize = IntSize(CELL, CELL)
}

/**
 * Renders an emoji cleanly at any size without splitting Fitzpatrick skin-tone modifiers onto a second line.
 * Sprite packs draw directly from their 64×64 sheet; system and .ttf font packs render via a single-line,
 * unconstrained-width StaticLayout routed through EmojiCompat (only when covered by a single atomic EmojiSpan)
 * and centered symmetrically.
 */
@Composable
fun EmojiGlyph(
    emoji: String,
    size: Dp,
    style: String,
    font: FontFamily?,
    modifier: Modifier = Modifier,
    customFontVersion: Long = 0L
) {
    val context = LocalContext.current
    val compatVersion = EmojiCompatSupport.readyVersion
    val normalizedStyle = EmojiStyles.normalizeStyle(style)
    val effectiveVersion = if (customFontVersion != 0L) customFontVersion else KeyboardPrefs.observe().value.emojiFontVersion
    val renderedEmoji = remember(emoji, normalizedStyle, effectiveVersion, compatVersion) {
        EmojiRenderGuard.resolveForDisplay(context, emoji, normalizedStyle, effectiveVersion)
            ?: normalizeEmojiForRendering(emoji)
    }
    val index = remember(renderedEmoji, EmojiCatalog.categories) { EmojiCatalog.indexOf(renderedEmoji) }
    val image = EmojiStyles.isImageStyle(context, normalizedStyle) && EmojiStyles.has(context, normalizedStyle, index)
    if (image) {
        val sheetNo = index / 256
        val sheet by produceState(EmojiStyles.cached(normalizedStyle, sheetNo), normalizedStyle, sheetNo) {
            if (value == null) value = EmojiStyles.sheet(context, normalizedStyle, sheetNo)
        }
        val s = sheet
        if (s != null) {
            val src = EmojiStyles.srcOffset(index)
            Canvas(modifier.size(size)) {
                drawImage(
                    s, srcOffset = src, srcSize = EmojiStyles.srcSize,
                    dstSize = IntSize(this.size.width.toInt(), this.size.height.toInt()), filterQuality = FilterQuality.Medium
                )
            }
            return
        }
    }

    val packTypeface = remember(normalizedStyle, effectiveVersion, font) {
        FontRepository.emojiTypefaceForStyle(context, normalizedStyle, effectiveVersion)
    }
    // If the active .ttf pack lacks this newer composite/multi-tone glyph (e.g. 🫹🏼, 🫺🏼, 🫱🏻‍🫲🏼),
    // fall back to system/EmojiCompat font instead of splitting or reverting to yellow.
    val typeface = remember(renderedEmoji, packTypeface, normalizedStyle, effectiveVersion) {
        if (packTypeface != null && EmojiRenderGuard.packHasGlyph(context, renderedEmoji, normalizedStyle, effectiveVersion)) {
            packTypeface
        } else null
    }
    val processed: CharSequence = remember(renderedEmoji, typeface, compatVersion) {
        if (typeface != null) renderedEmoji
        else runCatching {
            // Only route through EmojiCompat when bundled metadata covers the ENTIRE sequence
            // as ONE atomic EmojiSpan. Otherwise leave raw string for system HarfBuzz shaping
            // so partial spans never split a base emoji and side colour box.
            if (EmojiRenderGuard.isSingleEmojiCompatSpan(renderedEmoji)) {
                EmojiCompat.get().process(renderedEmoji) ?: renderedEmoji
            } else renderedEmoji
        }.getOrDefault(renderedEmoji)
    }
    val textPaint = remember(typeface) {
        android.text.TextPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            color = android.graphics.Color.BLACK
        }
    }
    Canvas(modifier.size(size)) {
        val boxW = this.size.width
        val boxH = this.size.height
        if (boxW <= 1f || boxH <= 1f) return@Canvas
        val targetPx = minOf(boxW, boxH)
        // Pixel-exact text size independent of system fontScale; generous unconstrained layout width
        // guarantees multi-codepoint emojis + Fitzpatrick modifiers NEVER wrap or split onto two lines.
        textPaint.textSize = targetPx * 0.80f
        val layoutWidth = maxOf((targetPx * 4f).toInt(), 2048)
        val layout = android.text.StaticLayout.Builder
            .obtain(processed, 0, processed.length, textPaint, layoutWidth)
            .setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setMaxLines(1)
            .build()
        val lineW = layout.getLineWidth(0).coerceAtLeast(1f)
        val lineH = layout.height.toFloat().coerceAtLeast(1f)
        val maxContent = targetPx * 0.94f
        val scale = minOf(1f, maxContent / maxOf(lineW, lineH))
        val drawnW = lineW * scale
        val drawnH = lineH * scale
        val dx = (boxW - drawnW) / 2f
        val dy = (boxH - drawnH) / 2f
        val native = drawContext.canvas.nativeCanvas
        native.save()
        native.translate(dx, dy)
        if (scale < 0.999f) native.scale(scale, scale)
        layout.draw(native)
        native.restore()
    }
}
