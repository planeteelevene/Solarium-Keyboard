package com.solarium.keyboard

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Paint as AndroidPaint
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap

// ============================================================================
// EMOJI: THE UNICODE 18 CATALOGUE, SEARCH, SKIN TONES AND BUILT-IN STYLES
// The catalogue and the style sheets are assembled by the script tools/emoji/build_emoji.py.
// ============================================================================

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
        tone = modifiers.lastOrNull() ?: 0
        loaded = true
        KeyboardPrefs.edit(context) { putInt(KEY, tone) }
    }

    fun apply(item: EmojiItem?, emoji: String): String {
        if (item == null || item.variants.isEmpty() || tone == 0) return emoji
        if (emoji.codePoints().anyMatch { it in 0x1F3FB..0x1F3FF }) return emoji
        return item.variants.firstOrNull { variant ->
            val mods = variant.codePoints().toArray().filter { it in 0x1F3FB..0x1F3FF }
            mods.isNotEmpty() && mods.all { it == tone }
        } ?: emoji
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

    private fun isSupportedGlyphSequence(paint: AndroidPaint, emoji: String): Boolean {
        val ok = runCatching { paint.hasGlyph(emoji) }.getOrDefault(true)
        if (!ok) return false
        if ('\u200D' in emoji && !paint.hasGlyph(emoji)) return false
        return true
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
                val ok = isSupportedGlyphSequence(paint, emoji)
                if (!ok) continue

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
    fun item(emoji: String): EmojiItem? = items[emoji]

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

/** Built-in emoji styles — pictures in 16×16 sheets, so that fonts need not be downloaded. */
object EmojiStyles {
    const val SYSTEM = "SYSTEM"
    const val CUSTOM = "CUSTOM"
    const val SAMSUNG = "SAMSUNG"
    private const val CELL = 64
    private const val GRID = 16

    /** id → (name, licence). */
    val builtIn: List<Triple<String, String, String>> = listOf(
        Triple("twemoji", "Twemoji (Discord, X)", "CC-BY 4.0"),
        Triple("noto", "Noto (Google, Android)", "Apache 2.0"),
        Triple("blob", "Blob (Android 7)", "Apache 2.0"),
        Triple("openmoji", "OpenMoji", "CC BY-SA 4.0")
    )

    fun isImageStyle(style: String) = builtIn.any { it.first == style }

    private val have = ConcurrentHashMap<String, BitSet>()
    private val sheets = LruCache<String, ImageBitmap>(4)

    private fun index(context: Context, style: String): BitSet = have.getOrPut(style) {
        val bits = BitSet()
        runCatching {
            val s = context.assets.open("emoji/$style/index.txt").bufferedReader().use { it.readText() }
            for (i in s.indices) if (s[i] == '1') bits.set(i)
        }
        bits
    }

    fun has(context: Context, style: String, index: Int): Boolean = index >= 0 && index(context, style).get(index)

    fun cached(style: String, sheet: Int): ImageBitmap? = sheets.get("$style/$sheet")

    suspend fun sheet(context: Context, style: String, sheet: Int): ImageBitmap? {
        val key = "$style/$sheet"
        sheets.get(key)?.let { return it }
        return withContext(Dispatchers.IO) {
            sheets.get(key) ?: runCatching {
                context.assets.open("emoji/$key.webp").use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
            }.getOrNull()?.also { sheets.put(key, it) }
        }
    }

    fun srcOffset(index: Int): IntOffset {
        val i = index % (GRID * GRID)
        return IntOffset((i % GRID) * CELL, (i / GRID) * CELL)
    }

    val srcSize = IntSize(CELL, CELL)
}

/** The emoji style from the settings: a built-in picture set, an own font or the system font. */
@Composable
fun EmojiGlyph(emoji: String, size: Dp, style: String, font: FontFamily?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val index = remember(emoji, EmojiCatalog.categories) { EmojiCatalog.indexOf(emoji) }
    val image = EmojiStyles.isImageStyle(style) && EmojiStyles.has(context, style, index)
    if (image) {
        val sheetNo = index / 256
        val sheet by produceState(EmojiStyles.cached(style, sheetNo), style, sheetNo) {
            if (value == null) value = EmojiStyles.sheet(context, style, sheetNo)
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
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        val glyphFont = when (style) {
            EmojiStyles.CUSTOM -> font
            EmojiStyles.SAMSUNG -> FontRepository.samsungEmoji(context)
            else -> null
        }
        Text(emoji, fontSize = (size.value * 0.78f).sp, fontFamily = glyphFont, maxLines = 1)
    }
}
