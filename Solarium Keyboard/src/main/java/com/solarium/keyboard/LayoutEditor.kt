package com.solarium.keyboard

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material.icons.rounded.EmojiEmotions
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardCapslock
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.min

// ============================================================================
// CUSTOM KEY SLOTS
// For each layout (language, “symbols”, “symbols 2”) and the number row, the order of all keys is stored — letters, digits,
// signs and service keys (space, “,”, emoji, language switch, Shift, ⌫, Enter). A key moves as a whole — with its
// long-press variants; a letter in a letter's slot takes the slot's width, the rest keep their own. A letter or sign
// can be replaced with your own character. The old format (character keys only, without the bottom row) is still read.
// ============================================================================

object UserLayouts {
    private const val KEY = "user_layouts"
    /** The number row above the letters is a separate layout: its keys are swapped among themselves. */
    const val NUMBERS = "numbers"
    /** Row boundary in the stored order. */
    private const val ROW = "§/"
    private const val SERVICE = "§"
    /** A key added in the editor: in a row it supplements the slots rather than taking someone else's. */
    private const val ADDED = "§+"
    private const val ENCODED = "§K:"

    fun parse(raw: String): Map<String, List<String>> = runCatching {
        if (raw.isBlank()) return emptyMap()
        val o = JSONObject(raw)
        o.keys().asSequence().associateWith { k ->
            val a = o.getJSONArray(k)
            (0 until a.length()).map { a.getString(it) }
        }
    }.getOrDefault(emptyMap())

    /** How a key is recorded in the order: a character key by its label, a service key by its type. */
    fun token(k: KeyModel): String = when {
        k.type == KeyType.CHARACTER -> if (k.added) ADDED + k.label else k.label
        else -> SERVICE + k.type.name
    }

    /** Stores non-default key properties in the layout token; plain legacy tokens remain readable. */
    private fun persistedToken(k: KeyModel): String {
        if (k.type != KeyType.CHARACTER) return token(k)
        val hasExtraProperties = k.weight != 1f || k.extraVariants.isNotEmpty() || k.output != null ||
            k.customVariants != null || k.upperLabel != null || k.langVariants != null || k.action != null
        if (!hasExtraProperties) return token(k)
        val bytes = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(bytes).use { out ->
            fun writeList(values: List<String>?) {
                out.writeInt(values?.size ?: -1)
                values?.forEach(out::writeUTF)
            }
            fun writeString(value: String?) {
                out.writeBoolean(value != null)
                if (value != null) out.writeUTF(value)
            }
            out.writeUTF(k.label)
            out.writeFloat(k.weight)
            out.writeBoolean(k.added)
            writeList(k.extraVariants)
            writeString(k.output)
            writeList(k.customVariants)
            writeString(k.upperLabel)
            writeList(k.langVariants)
            writeString(k.action)
        }
        return ENCODED + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray())
    }

    private fun decodePersistedToken(value: String): KeyModel? = runCatching {
        if (!value.startsWith(ENCODED)) return null
        val bytes = java.util.Base64.getUrlDecoder().decode(value.removePrefix(ENCODED))
        java.io.DataInputStream(java.io.ByteArrayInputStream(bytes)).use { input ->
            fun readList(): List<String>? {
                val size = input.readInt()
                return if (size < 0) null else List(size) { input.readUTF() }
            }
            fun readString(): String? = if (input.readBoolean()) input.readUTF() else null
            KeyModel(
                label = input.readUTF(), weight = input.readFloat(), added = input.readBoolean(),
                extraVariants = readList().orEmpty(), output = readString(), customVariants = readList(),
                upperLabel = readString(), langVariants = readList(), action = readString()
            )
        }
    }.getOrNull()

    /** The order of all the rows' keys (spacers not counted) — for saving. */
    fun encode(rows: List<List<KeyModel>>): List<String> =
        rows.flatMapIndexed { i, r -> (if (i > 0) listOf(ROW) else emptyList()) + r.map(::persistedToken) }

    /** The rows' character keys in order — the old format. */
    fun editable(rows: List<KeyRow>): List<KeyModel> = rows.flatMap { r -> r.keys.filter { it.type == KeyType.CHARACTER } }

    /**
     * Arrange the keys in the stored order. tail is a row that the new format rearranges too
     * (the bottom row: space, Enter…), while the old format leaves it as it was.
     */
    fun apply(rows: List<KeyRow>, order: List<String>?, tail: KeyRow? = null): List<KeyRow> {
        val all = if (tail != null) rows + tail else rows
        if (order.isNullOrEmpty()) return all
        // the old format — exactly as many characters as there are slots; if there are more keys (own ones added) — the new format
        if (ROW !in order && order.none { it.startsWith(SERVICE) || it.startsWith(ENCODED) } && order.size == editable(rows).size) {
            return applyOld(rows, order) + listOfNotNull(tail)
        }
        return applyFull(all, order)
    }

    /** How many keys fit in one row: beyond that the keys become too narrow. */
    const val MAX_ROW = 14

    private fun applyOld(rows: List<KeyRow>, order: List<String>): List<KeyRow> {
        val original = editable(rows)
        if (original.size != order.size) return rows
        val pool = original.toMutableList()
        val placed = order.map { label ->
            val i = pool.indexOfFirst { it.label == label }
            if (i >= 0) pool.removeAt(i) else null
        }
        var k = 0
        return rows.map { r ->
            KeyRow(r.keys.map { key ->
                if (key.type != KeyType.CHARACTER) key
                else {
                    val idx = k++
                    // the width belongs to the slot, the key is the one moved here (or a new one with its own character)
                    (placed[idx] ?: KeyModel(order[idx])).copy(weight = key.weight)
                }
            }, r.heightWeight)
        }
    }

    /**
     * The new format: the recorded order is the order of the keys in the row. A key is looked up in the current layout
     * by its record (label or type), so a character replacement is always applied rather than cancelled as a whole because
     * the layout happened to change (the number row, 🌐 or emoji was turned on).
     *
     * Service keys stay in their places: a key added to a row cannot push the space into the language-switch
     * slot. If, however, the service keys were deliberately rearranged (the space and 🌐 swapped), the recorded
     * order is respected. Keys added in the editor are marked and always supplement a row rather than take
     * someone else's slot.
     */
    private fun applyFull(rows: List<KeyRow>, order: List<String>): List<KeyRow> {
        val want = ArrayList<MutableList<String>>().apply { add(ArrayList()) }
        for (t in order) if (t == ROW) want += ArrayList<String>() else want.last() += t
        // Records are aligned to the bottom edge: the layout may have gained or lost a top row (the number row,
        // a new row of letters), while the bottom row with the space and Enter always stays last.
        val shift = want.size - rows.size
        fun wanted(ri: Int): List<String> = want.getOrNull(ri + shift).orEmpty()

        val pool = rows.flatMap { r -> r.keys.filter { it.type != KeyType.SPACER } }.toMutableList()
        return rows.mapIndexed { ri, r ->
            val places = r.keys.filter { it.type != KeyType.SPACER }
            val recorded = wanted(ri)
            // a row unknown to the record stays as in the layout (its keys can no longer “move” into another
            // row — otherwise they would be duplicated)
            if (recorded.isEmpty()) {
                for (key in places) {
                    val i = pool.indexOfFirst { it === key }
                    if (i >= 0) pool.removeAt(i)
                }
                return@mapIndexed r
            }

            // keys added in the editor take no slot: they simply supplement the row.
            // Service keys were not rearranged — keep them in their places; otherwise respect the record.
            val base = recorded.filterNot { it.startsWith(ADDED) }
            val anchored = serviceOrderKept(base, places)

            val claimed = BooleanArray(places.size)
            fun claim(match: (Int) -> Boolean): Int {
                for (i in places.indices) if (!claimed[i] && match(i)) {
                    claimed[i] = true
                    return i
                }
                return -1
            }
            fun placeKey(pi: Int): KeyModel {
                val key = places[pi]
                val i = pool.indexOfFirst { it === key }
                if (i >= 0) pool.removeAt(i)
                return key
            }

            val line = ArrayList<KeyModel>(recorded.size + 2)
            // the slot taken by the key (-1 — added, takes no slot)
            val linePlace = ArrayList<Int>(recorded.size + 2)

            if (anchored) {
                // characters fill character slots in order; service keys stay in their places
                val charPlaces = places.indices.filter { places[it].type == KeyType.CHARACTER }
                var nextChar = 0
                for (t in recorded) {
                    if (t.startsWith(ADDED)) {
                        line += KeyModel(t.removePrefix(ADDED), added = true)
                        linePlace += -1
                        continue
                    }
                    if (t.startsWith(SERVICE) && !t.startsWith(ENCODED)) {
                        val pi = claim { token(places[it]) == t }
                        if (pi >= 0) {
                            line += placeKey(pi)
                            linePlace += pi
                        }
                        continue
                    }
                    while (nextChar < charPlaces.size && claimed[charPlaces[nextChar]]) nextChar++
                    val pi = charPlaces.getOrNull(nextChar)
                    val i = pool.indexOfFirst { token(it) == t }
                    val key = decodePersistedToken(t) ?: if (i >= 0) pool.removeAt(i) else KeyModel(t)
                    if (pi == null) {
                        line += key
                        linePlace += -1
                    } else {
                        claimed[pi] = true
                        nextChar++
                        // a letter in a letter's slot — the slot's width (rows stay even)
                        line += if (key.type == KeyType.CHARACTER && places[pi].type == KeyType.CHARACTER) {
                            if (t.startsWith(ENCODED)) key else key.copy(weight = places[pi].weight)
                        } else key
                        linePlace += pi
                    }
                }
            } else {
                // service keys were deliberately rearranged — respect the stored order
                for ((k, t) in recorded.withIndex()) {
                    if (t.startsWith(ADDED)) {
                        line += KeyModel(t.removePrefix(ADDED), added = true)
                        linePlace += -1
                        continue
                    }
                    if (t.startsWith(SERVICE) && !t.startsWith(ENCODED)) {
                        val pi = claim { token(places[it]) == t }
                        if (pi >= 0) {
                            line += placeKey(pi)
                            linePlace += pi
                        }
                        continue
                    }
                    val i = pool.indexOfFirst { token(it) == t }
                    val key = decodePersistedToken(t) ?: if (i >= 0) pool.removeAt(i) else KeyModel(t)
                    // its own slot: first the key with the same label, otherwise the slot with the same number
                    var pi = claim { token(places[it]) == t }
                    if (pi < 0 && k < places.size) pi = claim { it == k && places[it].type == KeyType.CHARACTER }
                    line += if (key.type == KeyType.CHARACTER && pi >= 0 && places[pi].type == KeyType.CHARACTER) {
                        if (t.startsWith(ENCODED)) key else key.copy(weight = places[pi].weight)
                    } else key
                    linePlace += pi
                }
            }
            // a service key the record does not know about yet (🌐, emoji was turned on) — into its own place
            for (i in places.indices) {
                if (claimed[i] || places[i].type == KeyType.CHARACTER) continue
                claimed[i] = true
                val at = linePlace.indexOfFirst { it > i }.let { if (it < 0) line.size else it }
                line.add(at, placeKey(i))
                linePlace.add(at, i)
            }

            // the row's spacers (the half-spaces by Shift and ⌫) stay in their places
            val spacers = HashMap<Int, MutableList<KeyModel>>()
            var slots = 0
            for (place in r.keys) {
                if (place.type == KeyType.SPACER) spacers.getOrPut(slots) { mutableListOf() } += place else slots++
            }
            val keys = ArrayList<KeyModel>(line.size + 2)
            val spacerDone = HashSet<Int>()
            for ((idx, key) in line.withIndex()) {
                val place = linePlace[idx]
                if (place >= 0) spacers[place]?.let { keys.addAll(it); spacerDone += place }
                keys += key
            }
            // spacers left after the last key (the row became shorter)
            for (i in 0..slots) if (i !in spacerDone) spacers[i]?.let { keys.addAll(it) }
            KeyRow(keys, r.heightWeight)
        }
    }

    /** The order of the service keys in the record does not contradict the layout (they were not swapped). */
    private fun serviceOrderKept(base: List<String>, places: List<KeyModel>): Boolean {
        val current = places.filter { it.type != KeyType.CHARACTER }.map(::token)
        val recorded = base.filter { t -> t.startsWith(SERVICE) && current.any { it == t } }
        var i = 0
        for (t in current) if (i < recorded.size && recorded[i] == t) i++
        return i == recorded.size
    }

    fun save(context: Context, current: Map<String, List<String>>, id: String, order: List<String>?) {
        val next = current.toMutableMap()
        if (order == null) next.remove(id) else next[id] = order
        val o = JSONObject()
        next.forEach { (k, v) -> o.put(k, JSONArray(v)) }
        KeyboardPrefs.edit(context) { putString(KEY, if (next.isEmpty()) "" else o.toString()) }
    }
}

/** A key's label for the editor's button text. */
private fun keyTitle(k: KeyModel, lang: KeyboardLanguage): String = when (k.type) {
    KeyType.CHARACTER -> k.label
    KeyType.SPACE -> lang.activeDisplayLabel().ifBlank { tr("Space") }
    KeyType.SHIFT -> "Shift"
    KeyType.BACKSPACE -> "⌫"
    KeyType.ENTER -> "Enter"
    KeyType.GLOBE -> tr("Language switch")
    KeyType.STICKERS -> tr("Emoji")
    else -> k.label
}

/** An editor key: the section (layout or number row), row, slot in the row, and the key itself. */
private class EditorSlot(val section: String, val row: Int, val index: Int, val key: KeyModel, val id: String)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LayoutEditorPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val languages = remember(settings.languages, settings.langLayouts, Languages.extra) { Languages.enabled(settings) }
    val activeLang = rememberActiveLanguage(settings)
    var langId by remember(activeLang.id) { mutableStateOf(activeLang.id) }
    var page by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<EditorSlot?>(null) }
    val lang = languages.firstOrNull { it.id == langId } ?: languages.first()
    val id = KeyboardLayouts.userLayoutId(lang, page)
    val user = settings.userLayoutMap
    val langLabels = remember(languages) { languages.map { it.label } }
    // the same rows as on the keyboard: with the bottom row and the number row
    val rows = remember(lang, lang.rows, page, user, settings.showGlobeKey, settings.showEmojiKey, settings.punctuationKeys, settings.spaceLeftKey, settings.spaceRightKey, settings.showNumberRow, langLabels, PluginRepository.layouts, ScriptHost.layoutOverrides) {
        KeyboardLayouts.rows(
            lang, page, settings.showNumberRow && page == 0, settings.showGlobeKey, settings.showEmojiKey, settings.punctuationKeys,
            langLabels, settings.spaceLeftKey, settings.spaceRightKey, user
        )
    }
    val hasNumbers = settings.showNumberRow && page == 0
    // how many keys the default layout's rows have — a row cannot be made shorter than this (only added keys are removed)
    val baseCounts = remember(lang, lang.rows, page, settings.showGlobeKey, settings.showEmojiKey, settings.punctuationKeys, settings.spaceLeftKey, settings.spaceRightKey, hasNumbers, langLabels, PluginRepository.layouts, ScriptHost.layoutOverrides) {
        val base = KeyboardLayouts.rows(
            lang, page, hasNumbers, settings.showGlobeKey, settings.showEmojiKey, settings.punctuationKeys,
            langLabels, settings.spaceLeftKey, settings.spaceRightKey, emptyMap()
        ).map { r -> r.keys.count { it.type != KeyType.SPACER } }
        if (hasNumbers) mapOf(UserLayouts.NUMBERS to base.take(1), id to base.drop(1)) else mapOf(id to base)
    }
    // adding a key: the section and row where it will go
    var adding by remember { mutableStateOf<Pair<String, Int>?>(null) }
    // keys by section; each has a permanent name (label + repeat number) by which the key “flies” to its new place
    val slots = remember(rows, id) {
        val seen = HashMap<String, Int>()
        rows.mapIndexed { ri, r ->
            val section = if (hasNumbers && ri == 0) UserLayouts.NUMBERS else id
            val rowInSection = if (hasNumbers) ri - (if (ri == 0) 0 else 1) else ri
            r.keys.filter { it.type != KeyType.SPACER }.mapIndexed { j, k ->
                val t = section + ":" + UserLayouts.token(k)
                val n = seen.getOrDefault(t, 0)
                seen[t] = n + 1
                EditorSlot(section, rowInSection, j, k, "$t#$n")
            }
        }
    }
    val positions = remember(id) { HashMap<String, Offset>() }
    val bounds = remember(id) { HashMap<String, Rect>() }
    val root = remember { CoordsHolder() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    var target by remember { mutableStateOf<String?>(null) }
    val pickedSlot = selected?.let { sel -> slots.flatten().firstOrNull { it.id == sel } }

    fun sectionRows(section: String): List<List<EditorSlot>> = slots.filter { r -> r.firstOrNull()?.section == section }

    fun saveSection(section: String, rowsOf: List<List<KeyModel>>?) {
        UserLayouts.save(context, user, section, rowsOf?.let { UserLayouts.encode(it) })
        selected = null
    }

    fun swap(a: String, b: String) {
        val sa = slots.flatten().firstOrNull { it.id == a } ?: return
        val sb = slots.flatten().firstOrNull { it.id == b } ?: return
        if (a == b) return
        if (sa.section != sb.section) {
            // the number row and the other keys are different layouts
            android.widget.Toast.makeText(context, tr("Number row keys can only be swapped with each other"), android.widget.Toast.LENGTH_SHORT).show()
            selected = null
            return
        }
        val grid = sectionRows(sa.section).map { r -> r.map { it.key }.toMutableList() }
        grid[sa.row][sa.index] = sb.key
        grid[sb.row][sb.index] = sa.key
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        saveSection(sa.section, grid)
    }

    InfoCard(
        Icons.Rounded.SwapHoriz,
        "Drag one key onto another, or tap two keys in turn — they will swap places. Any keys can be swapped: " +
            "letters, digits, signs, space, comma, emoji, language switch, Shift, ⌫ and Enter. To replace a letter or sign " +
            "with another character, tap it and choose “Replace character” (or press and hold it). “Add a key” places " +
            "a new key after the selected one; added keys can be removed."
    )
    SettingsSection("Layout") {
        ChoiceItem(
            Icons.Rounded.SwapHoriz, "Page", null,
            listOf("0" to "Letters", "1" to "Symbols", "2" to "Symbols 2"), page.toString()
        ) { page = it.toInt(); selected = null }
    }
    SettingsSection(lang.displayTitle(), keywords = listOf("swap", "keys", "grid", "editor", "layout")) {
        GroupItem {
            Box(Modifier.fillMaxWidth().padding(10.dp).onGloballyPositioned { root.coords = it }) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    rows.forEachIndexed { ri, r ->
                        if (hasNumbers && ri == 1) Spacer(Modifier.height(4.dp))
                        val rowSlots = slots[ri]
                        Row(Modifier.fillMaxWidth().height(if (hasNumbers && ri == 0) 38.dp else 46.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            var j = 0
                            for (k in r.keys) {
                                if (k.type == KeyType.SPACER) {
                                    Spacer(Modifier.weight(k.weight))
                                    continue
                                }
                                val slot = rowSlots[j++]
                                key(slot.id) {
                                    EditorKey(
                                        slot = slot,
                                        lang = lang,
                                        selected = selected == slot.id,
                                        dragged = dragging == slot.id,
                                        dragDelta = if (dragging == slot.id) dragDelta else Offset.Zero,
                                        isTarget = target == slot.id,
                                        positions = positions,
                                        bounds = bounds,
                                        root = root,
                                        modifier = Modifier.weight(k.weight).fillMaxHeight(),
                                        onTap = {
                                            val s = selected
                                            when {
                                                s == null -> {
                                                    selected = slot.id
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                                s == slot.id -> selected = null
                                                else -> swap(s, slot.id)
                                            }
                                        },
                                        onLongPress = {
                                            if (slot.key.type == KeyType.CHARACTER) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                editing = slot
                                            }
                                        },
                                        onDragStart = {
                                            dragging = slot.id
                                            dragDelta = Offset.Zero
                                            selected = null
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        },
                                        onDrag = { d ->
                                            dragDelta += d
                                            val b = bounds[slot.id]
                                            val p = b?.center?.plus(dragDelta)
                                            val over = p?.let { pt -> bounds.entries.firstOrNull { it.key != slot.id && it.value.contains(pt) }?.key }
                                            if (over != target) {
                                                target = over
                                                if (over != null) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        },
                                        onDragEnd = {
                                            val over = target
                                            dragging = null
                                            dragDelta = Offset.Zero
                                            target = null
                                            if (over != null) swap(slot.id, over)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (pickedSlot != null && pickedSlot.key.type == KeyType.CHARACTER) {
            // as many keys can be removed as were added to this row: fewer than in the default layout is not allowed
            val rowKeys = sectionRows(pickedSlot.section).getOrNull(pickedSlot.row).orEmpty()
            val baseSize = baseCounts[pickedSlot.section]?.getOrNull(pickedSlot.row) ?: rowKeys.size
            if (rowKeys.size > baseSize) {
                ActionItem(
                    Icons.Rounded.RemoveCircleOutline, tr("Remove the “{0}” key", pickedSlot.key.label),
                    tr("The row gets one key shorter"), onClick = {
                        val grid = sectionRows(pickedSlot.section).map { r -> r.map { it.key }.toMutableList() }
                        grid[pickedSlot.row].removeAt(pickedSlot.index)
                        saveSection(pickedSlot.section, grid)
                    }
                )
            }
        }
        ActionItem(
            Icons.Rounded.AddCircleOutline,
            if (pickedSlot != null) tr("Add a key after “{0}”", keyTitle(pickedSlot.key, lang)) else tr("Add a key"),
            tr("A new key with any character, word or emoji. Drag it anywhere"),
            onClick = { adding = pickedSlot?.let { it.section to it.row } ?: (id to 0) }
        )
        if (user.containsKey(id) || (hasNumbers && user.containsKey(UserLayouts.NUMBERS))) {
            ActionItem(Icons.Rounded.RestartAlt, "Restore as it was", "For this layout only", onClick = {
                var next = user - id
                if (hasNumbers) next = next - UserLayouts.NUMBERS
                UserLayouts.save(context, next, id, null)
                selected = null
            })
        }
    }

    if (pickedSlot != null && pickedSlot.key.type == KeyType.CHARACTER) {
        SettingsSection(tr("Update keys")) {
            ActionItem(
                Icons.Rounded.Edit, tr("Update existing key: {0}", pickedSlot.key.label),
                tr("Change this key while keeping its other properties"), onClick = { editing = pickedSlot }
            )
        }
    }

    adding?.let { start ->
        var text by remember { mutableStateOf("") }
        var where by remember { mutableStateOf(start) }
        val after = selected?.let { sel -> slots.flatten().firstOrNull { it.id == sel } }
        // rows to choose from: the number row (if shown) and the layout's rows, including the bottom one
        val choices = buildList {
            if (hasNumbers) add((UserLayouts.NUMBERS to 0) to tr("Digits"))
            sectionRows(id).indices.forEach { add((id to it) to (it + 1).toString()) }
        }
        val full = (sectionRows(where.first).getOrNull(where.second)?.size ?: 0) >= UserLayouts.MAX_ROW
        AlertDialog(
            onDismissRequest = { adding = null },
            icon = { Icon(Icons.Rounded.AddCircleOutline, null) },
            title = { Text(tr("New key")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = text, onValueChange = { if (it.length <= 8) text = it }, singleLine = true,
                        label = { Text(tr("Letter, digit, sign or emoji")) }, shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(tr("Row"), style = MaterialTheme.typography.labelLarge, color = cs.primary)
                    ButtonGroup(choices.map { (k, label) -> "${k.first}|${k.second}" to label }, "${where.first}|${where.second}") { v ->
                        where = v.substringBeforeLast('|') to v.substringAfterLast('|').toInt()
                    }
                    if (full) Text(tr("The row already has {0} keys — no room for more", UserLayouts.MAX_ROW), color = cs.error, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                androidx.compose.material3.Button(enabled = text.isNotBlank() && !full, onClick = {
                    val grid = sectionRows(where.first).map { r -> r.map { it.key }.toMutableList() }
                    val row = grid.getOrNull(where.second) ?: return@Button
                    // after the selected key, if it is in this row, otherwise — at the end of the row
                    val pos = if (after != null && after.section == where.first && after.row == where.second) after.index + 1 else row.size
                    row.add(pos, KeyModel(text.trim(), added = true))
                    saveSection(where.first, grid)
                    adding = null
                }) { Text(tr("Add")) }
            },
            dismissButton = { TextButton(onClick = { adding = null }) { Text(tr("Cancel")) } }
        )
    }

    val e = editing
    if (e != null) {
        var text by remember(e) { mutableStateOf(e.key.label) }
        val rawVariants = KeyboardPrefs.prefs(context).getString(UserVariants.PREF, null)
        UserVariants.update(rawVariants)
        val initialSecondary = remember(e, rawVariants) { UserVariants.editorText(e.key.label) }
        var secondary by remember(e, initialSecondary) {
            mutableStateOf(TextFieldValue(text = initialSecondary, selection = TextRange(initialSecondary.length)))
        }
        var secondaryChanged by remember(e) { mutableStateOf(false) }
        var updateMatching by remember(e) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(tr("Update existing key")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.take(8) }, singleLine = true,
                        label = { Text(tr("Letter, digit, sign or emoji")) },
                        placeholder = { Text(e.key.label) },
                        supportingText = { Text(tr("Current key: {0}. Other key properties are kept.", e.key.label)) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = updateMatching, onCheckedChange = { updateMatching = it })
                        Text(tr("Update every matching key in this layout"), style = MaterialTheme.typography.bodyMedium)
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 1.dp
                    ) {
                        OutlinedTextField(
                            value = secondary,
                            onValueChange = { next ->
                                val clamped = if (next.text.length <= 80) next else next.copy(
                                    text = next.text.take(80),
                                    selection = TextRange(next.selection.start.coerceAtMost(80), next.selection.end.coerceAtMost(80))
                                )
                                secondary = clamped
                                secondaryChanged = true
                            },
                            singleLine = false,
                            label = { Text("Long-press characters") },
                            placeholder = { Text("e.g. á à â") },
                            supportingText = { Text("The first character is the key's secondary output; the rest appear in the long-press picker.") },
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surface,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                                disabledContainerColor = MaterialTheme.colorScheme.surface
                            ),
                            modifier = Modifier.fillMaxWidth().padding(8.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = {
                    val grid = sectionRows(e.section).map { r -> r.map { it.key }.toMutableList() }
                    val primary = text.trim()
                    val targets = if (updateMatching) {
                        grid.flatMapIndexed { rowIndex, row ->
                            row.indices.filter { row[it].label == e.key.label }.map { rowIndex to it }
                        }
                    } else listOf(e.row to e.index)
                    targets.forEach { (row, index) -> grid[row][index] = grid[row][index].copy(label = primary) }

                    val variants = UserVariants.map.toMutableMap()
                    val oldKey = e.key.label.lowercase()
                    val newKey = primary.lowercase()
                    if (secondaryChanged) {
                        val extras = UserVariants.split(secondary.text)
                            .filterNot { it.equals(primary, ignoreCase = true) }
                            .distinct()
                        if (newKey != oldKey) variants.remove(oldKey)
                        if (extras.isEmpty()) variants.remove(newKey)
                        else variants[newKey] = extras
                    } else if (newKey != oldKey) {
                        val existing = UserVariants.savedSecondary(e.key.label)
                            .filterNot { it.equals(primary, ignoreCase = true) }
                            .distinct()
                        if (existing.isNotEmpty()) {
                            variants.remove(oldKey)
                            variants[newKey] = existing
                        }
                    }
                    if (variants != UserVariants.map) UserVariants.save(context, variants)
                    saveSection(e.section, grid)
                    editing = null
                }) { Text(tr("Done")) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(tr("Cancel")) } }
        )
    }
}

/**
 * The editor key. A rearranged key does not jump but flies from its old place to the new one with a spring
 * (we remember where it stood and animate the difference); the selected key wobbles, the dragged one is lifted.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorKey(
    slot: EditorSlot,
    lang: KeyboardLanguage,
    selected: Boolean,
    dragged: Boolean,
    dragDelta: Offset,
    isTarget: Boolean,
    positions: HashMap<String, Offset>,
    bounds: HashMap<String, Rect>,
    root: CoordsHolder,
    modifier: Modifier,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val fly = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val lift by animateFloatAsState(
        when {
            dragged -> 1.18f
            isTarget -> 0.88f
            selected -> 1.08f
            else -> 1f
        },
        spring(dampingRatio = 0.5f, stiffness = 500f), label = "editLift"
    )
    val wobble = if (selected && !dragged) {
        val t = rememberInfiniteTransition(label = "editWobble")
        t.animateFloat(-3f, 3f, infiniteRepeatable(tween(130), RepeatMode.Reverse), label = "editWobbleAngle").value
    } else 0f
    val service = slot.key.type != KeyType.CHARACTER
    val bg by animateColorAsState(
        when {
            selected || dragged -> cs.primary
            isTarget -> cs.tertiaryContainer
            service -> cs.secondaryContainer
            else -> cs.surfaceContainerHighest
        },
        label = "editKey"
    )
    val fg = when {
        selected || dragged -> cs.onPrimary
        isTarget -> cs.onTertiaryContainer
        service -> cs.onSecondaryContainer
        else -> cs.onSurface
    }
    val cTap by rememberUpdatedState(onTap)
    val cLong by rememberUpdatedState(onLongPress)
    val cStart by rememberUpdatedState(onDragStart)
    val cDrag by rememberUpdatedState(onDrag)
    val cEnd by rememberUpdatedState(onDragEnd)
    val cDelta by rememberUpdatedState(dragDelta)
    Box(
        modifier
            .zIndex(if (dragged) 2f else if (fly.isRunning) 1f else 0f)
            .onPlaced { c ->
                val r = root.coords ?: return@onPlaced
                val p = runCatching { r.localPositionOf(c, Offset.Zero) }.getOrNull() ?: return@onPlaced
                bounds[slot.id] = Rect(p, androidx.compose.ui.geometry.Size(c.size.width.toFloat(), c.size.height.toFloat()))
                val old = positions[slot.id]
                positions[slot.id] = p
                if (old != null && (abs(old.x - p.x) > 1f || abs(old.y - p.y) > 1f)) {
                    scope.launch {
                        fly.snapTo(fly.value + old - p)
                        fly.animateTo(Offset.Zero, spring(dampingRatio = 0.62f, stiffness = 320f))
                    }
                }
            }
            .graphicsLayer {
                val move = if (dragged) dragDelta else fly.value
                translationX = move.x
                translationY = move.y
                // in flight the key grows slightly and tilts along its path
                val flight = min(1f, fly.value.getDistance() / (size.width.coerceAtLeast(1f) * 2f))
                scaleX = lift * (1f + 0.12f * flight)
                scaleY = lift * (1f + 0.12f * flight)
                rotationZ = wobble + (-fly.value.x / size.width.coerceAtLeast(1f)).coerceIn(-1f, 1f) * 8f
            }
            .then(if (dragged) Modifier.shadow(10.dp, RoundedCornerShape(10.dp)) else Modifier)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .then(if (isTarget) Modifier.border(2.dp, cs.tertiary, RoundedCornerShape(10.dp)) else Modifier)
            .pointerInput(slot.id) {
                // the key keeps flying from where it was released: to the new place or back to its own
                fun endDrag() {
                    val from = cDelta
                    scope.launch {
                        fly.snapTo(from)
                        fly.animateTo(Offset.Zero, spring(dampingRatio = 0.62f, stiffness = 320f))
                    }
                    cEnd()
                }
                detectDragGestures(
                    onDragStart = { cStart() },
                    onDrag = { ch, d ->
                        ch.consume()
                        cDrag(d)
                    },
                    onDragEnd = { endDrag() },
                    onDragCancel = { endDrag() }
                )
            }
            .combinedClickable(onLongClick = { cLong() }) { cTap() },
        contentAlignment = Alignment.Center
    ) {
        val icon = when (slot.key.type) {
            KeyType.SHIFT -> Icons.Rounded.KeyboardCapslock
            KeyType.BACKSPACE -> Icons.AutoMirrored.Rounded.Backspace
            KeyType.GLOBE -> Icons.Rounded.Language
            KeyType.STICKERS -> Icons.Rounded.EmojiEmotions
            KeyType.ENTER -> Icons.AutoMirrored.Rounded.KeyboardReturn
            else -> null
        }
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(20.dp))
        else Text(
            if (slot.key.type == KeyType.SPACE) lang.activeDisplayLabel().ifBlank { tr("Space") } else slot.key.label,
            color = fg, fontSize = if (slot.key.label.length > 2 || slot.key.type == KeyType.SPACE) 13.sp else 17.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1
        )
    }
}
