package com.solarium.keyboard

import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

// ============================================================================
// CUSTOM LONG-PRESS SYMBOLS
// Any key (in any layout) can have its own set of long-press symbols: 'г → ғ',
// 'd → $ ₽ €'. The first symbol is the primary one: it sits in the middle (picked by holding without sliding) and
// is shown in small print on the key. A custom set takes priority over both the catalogue and the 'like Gboard' mode.
// ============================================================================

object UserVariants {
    const val PREF = "key_variants"

    /** Key label in lowercase → symbols; the first one is primary. */
    @Volatile var map: Map<String, List<String>> = emptyMap()
        private set
    private var raw: String? = null

    /** Normalize keys to lowercase and strip any primary-key self-duplicates from a variant map. */
    internal fun sanitize(source: Map<String, List<String>>): Map<String, List<String>> = buildMap {
        for ((k, v) in source) {
            val normKey = k.lowercase()
            val list = v.filter { it.isNotEmpty() && !it.equals(normKey, ignoreCase = true) }.distinct()
            if (normKey.isNotEmpty() && list.isNotEmpty()) put(normKey, list)
        }
    }

    fun parse(s: String?): Map<String, List<String>> = runCatching {
        if (s.isNullOrBlank()) return emptyMap()
        val o = JSONObject(s)
        val rawMap = buildMap {
            for (k in o.keys()) {
                val a = o.optJSONArray(k) ?: continue
                put(k, (0 until a.length()).map { a.optString(it) })
            }
        }
        sanitize(rawMap)
    }.getOrDefault(emptyMap())

    /** Called when settings are read: if the string has not changed there is no need to re-parse. */
    fun update(s: String?) {
        if (s == raw) return
        raw = s
        map = parse(s)
    }

    internal fun setForTest(m: Map<String, List<String>>) {
        raw = null
        map = sanitize(m)
    }

    /** Currently saved secondary characters for [label] in their saved order, never duplicating the primary key. */
    fun savedSecondary(label: String, source: Map<String, List<String>> = map): List<String> =
        source[label.lowercase()]
            ?.filter { it.isNotEmpty() && !it.equals(label, ignoreCase = true) }
            ?.distinct()
            .orEmpty()

    /** Pre-filled editor string for a key's currently saved secondary characters. */
    fun editorText(label: String, source: Map<String, List<String>> = map): String {
        val saved = savedSecondary(label, source)
        return if (saved == listOf(",")) "," else saved.joinToString(" ")
    }

    fun has(label: String): Boolean = savedSecondary(label).isNotEmpty()

    /** The primary secondary symbol (the hint shown on the key). */
    fun primary(label: String): String? = savedSecondary(label).firstOrNull()

    /** Variants for the long-press popup: strictly configured secondary symbols without duplicating the primary key. */
    fun variants(label: String, upper: Boolean): List<String>? {
        val list = savedSecondary(label)
        if (list.isEmpty()) return null
        val first = list.first()
        val rest = list.drop(1).toMutableList()
        rest.add((rest.size + 1) / 2, first)
        return if (upper) rest.map(::uppercaseVariantPreservingSymbols) else rest
    }

    fun save(context: Context, m: Map<String, List<String>>) {
        val o = JSONObject()
        for ((k, v) in m) {
            val normKey = k.lowercase()
            val cleaned = v.filter { it.isNotEmpty() && !it.equals(normKey, ignoreCase = true) }.distinct()
            if (normKey.isNotEmpty() && cleaned.isNotEmpty()) o.put(normKey, JSONArray(cleaned))
        }
        KeyboardPrefs.edit(context) { putString(PREF, o.toString()) }
        update(o.toString())
    }

    /** '$ ₽ €', '$₽€' or '$, ₽, €' → symbols. A run without spaces is split one symbol at a time (emoji-aware). */
    fun split(text: String): List<String> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        val parts = t.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        if (parts.size > 1) return parts.distinct().take(12)
        val out = ArrayList<String>()
        val it = java.text.BreakIterator.getCharacterInstance()
        it.setText(t)
        var start = it.first()
        var end = it.next()
        while (end != java.text.BreakIterator.DONE) {
            out += t.substring(start, end)
            start = end
            end = it.next()
        }
        return out.distinct().take(12)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LongPressPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val current = remember(settings.keyVariants) { UserVariants.parse(settings.keyVariants) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmReset by rememberSaveable { mutableStateOf(false) }

    SettingsSection(null) {
        GroupItem {
            Row(
                Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(tr("Your symbols"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                FilledTonalButton(onClick = { editing = "" }) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(tr("Add"))
                }
            }
        }
        if (current.isEmpty()) {
            GroupItem {
                Text(tr("No custom symbols yet — the standard ones are used"), Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        current.entries.sortedBy { it.key }.forEach { (key, variants) ->
            GroupItem(onClick = { editing = key }, filterTitle = key) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(shape = RoundedCornerShape(16.dp), color = colors.primaryContainer) {
                        Box(Modifier.sizeIn(minWidth = 44.dp, minHeight = 44.dp).widthIn(max = 72.dp)
                            .padding(6.dp), contentAlignment = Alignment.Center) {
                            Text(key, style = MaterialTheme.typography.titleLarge, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                    FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        variants.forEachIndexed { index, variant ->
                            Surface(shape = RoundedCornerShape(10.dp),
                                color = if (index == 0) colors.secondaryContainer else colors.surfaceContainerHighest) {
                                Text(variant, Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    Icon(Icons.Rounded.Edit, tr("Edit"), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
    if (current.isNotEmpty()) {
        SettingsSection(null) {
            ActionItem(Icons.Rounded.RestartAlt, "Restore standard symbols", null,
                onClick = { confirmReset = true })
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(tr("Restore standard symbols")) },
            text = { Text(tr("Remove all your sets")) },
            confirmButton = {
                TextButton(onClick = {
                    UserVariants.save(context, emptyMap())
                    confirmReset = false
                }) { Text(tr("Reset")) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(tr("Cancel")) } }
        )
    }
    editing?.let { original ->
        var label by rememberSaveable(original) { mutableStateOf(original) }
        val initialSymbols = remember(original, current) { UserVariants.editorText(original, current) }
        var symbols by remember(original, initialSymbols) {
            mutableStateOf(TextFieldValue(text = initialSymbols, selection = TextRange(initialSymbols.length)))
        }
        var symbolsEdited by remember(original) { mutableStateOf(false) }
        val key = label.lowercase()
        val savedForKey = UserVariants.savedSecondary(key, current)
        val parsed = if (!symbolsEdited && symbols.text == initialSymbols && original.isNotEmpty()) {
            savedForKey
        } else {
            UserVariants.split(symbols.text).filterNot { it.equals(key, ignoreCase = true) }.distinct()
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(tr(if (original.isEmpty()) "Add" else "Edit")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = { next ->
                            val trimmed = next.trim().take(4)
                            label = trimmed
                            if (original.isEmpty() && !symbolsEdited) {
                                val prefill = UserVariants.editorText(trimmed, current)
                                symbols = TextFieldValue(text = prefill, selection = TextRange(prefill.length))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Key")) },
                        singleLine = true,
                        placeholder = { Text("г") }
                    )
                    OutlinedTextField(
                        value = symbols,
                        onValueChange = { next ->
                            val clamped = if (next.text.length <= 80) next else next.copy(
                                text = next.text.take(80),
                                selection = TextRange(next.selection.start.coerceAtMost(80), next.selection.end.coerceAtMost(80))
                            )
                            symbols = clamped
                            symbolsEdited = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(tr("Symbols")) },
                        placeholder = { Text("ғ г") }
                    )
                    Text(tr("Hold the key without sliding to type the first symbol."),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    if (original.isNotEmpty()) {
                        TextButton(onClick = {
                            UserVariants.save(context, current - original)
                            editing = null
                        }) { Text(tr("Delete"), color = colors.error) }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val updated = if (parsed.isEmpty()) current - original - key
                        else current - original + (key to parsed)
                        UserVariants.save(context, updated)
                        editing = null
                    },
                    enabled = key.isNotEmpty() && (parsed.isNotEmpty() || original.isNotEmpty() || current.containsKey(key))
                ) { Text(tr("Save")) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(tr("Cancel")) } }
        )
    }
}
