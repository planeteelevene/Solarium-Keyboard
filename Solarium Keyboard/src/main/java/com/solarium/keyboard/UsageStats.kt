package com.solarium.keyboard

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import java.text.NumberFormat
import java.util.Locale

private val Context.usageStatsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "solarium_usage_stats"
)

enum class UsageAction {
    COPY,
    PASTE,
    CUT,
    SELECT_ALL,
    UNDO,
    REDO,
    CLEAN_PASTE
}

@Immutable
data class UsageStatsSnapshot(
    val copyCount: Long = 0L,
    val pasteCount: Long = 0L,
    val cutCount: Long = 0L,
    val selectAllCount: Long = 0L,
    val undoCount: Long = 0L,
    val redoCount: Long = 0L,
    val cleanPasteCount: Long = 0L
) {
    /** Total editing actions recorded locally (Clean Pastes are counted within Pasted). */
    val totalActions: Long
        get() = copyCount + pasteCount + cutCount + selectAllCount + undoCount + redoCount

    /** Highest non-zero editing action label and count, or null if no actions have been recorded yet. */
    val mostUsedAction: Pair<String, Long>?
        get() = listOf(
            "Copied" to copyCount,
            "Pasted" to pasteCount,
            "Cut" to cutCount,
            "Selected All" to selectAllCount,
            "Undone" to undoCount,
            "Redone" to redoCount
        ).maxByOrNull { it.second }?.takeIf { it.second > 0L }
}

/**
 * Local-only reactive repository backed by a singleton Jetpack Preferences DataStore shared
 * directly between [ComposeKeyboardService] and the Settings UI. Zero network or cloud calls.
 */
object UsageStatsRepository {
    private val KEY_COPY = longPreferencesKey("copy_count")
    private val KEY_PASTE = longPreferencesKey("paste_count")
    private val KEY_CUT = longPreferencesKey("cut_count")
    private val KEY_SELECT_ALL = longPreferencesKey("select_all_count")
    private val KEY_UNDO = longPreferencesKey("undo_count")
    private val KEY_REDO = longPreferencesKey("redo_count")
    private val KEY_CLEAN_PASTE = longPreferencesKey("clean_paste_count")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var sharedFlow: StateFlow<UsageStatsSnapshot>? = null

    fun observe(context: Context): StateFlow<UsageStatsSnapshot> {
        sharedFlow?.let { return it }
        return synchronized(this) {
            sharedFlow ?: context.applicationContext.usageStatsDataStore.data
                .catch { e ->
                    if (e is IOException) emit(emptyPreferences()) else throw e
                }
                .map { p ->
                    UsageStatsSnapshot(
                        copyCount = p[KEY_COPY] ?: 0L,
                        pasteCount = p[KEY_PASTE] ?: 0L,
                        cutCount = p[KEY_CUT] ?: 0L,
                        selectAllCount = p[KEY_SELECT_ALL] ?: 0L,
                        undoCount = p[KEY_UNDO] ?: 0L,
                        redoCount = p[KEY_REDO] ?: 0L,
                        cleanPasteCount = p[KEY_CLEAN_PASTE] ?: 0L
                    )
                }
                .stateIn(scope, SharingStarted.Eagerly, UsageStatsSnapshot())
                .also { sharedFlow = it }
        }
    }

    fun record(context: Context, action: UsageAction) {
        val app = context.applicationContext
        // Ensure singleton flow is warm so UI subscribers see changes instantaneously
        observe(app)
        val key = when (action) {
            UsageAction.COPY -> KEY_COPY
            UsageAction.PASTE -> KEY_PASTE
            UsageAction.CUT -> KEY_CUT
            UsageAction.SELECT_ALL -> KEY_SELECT_ALL
            UsageAction.UNDO -> KEY_UNDO
            UsageAction.REDO -> KEY_REDO
            UsageAction.CLEAN_PASTE -> KEY_CLEAN_PASTE
        }
        scope.launch {
            runCatching {
                app.usageStatsDataStore.edit { prefs ->
                    prefs[key] = (prefs[key] ?: 0L) + 1L
                }
            }
        }
    }

    /** Atomically increments pasteCount, and also cleanPasteCount when Smart Clean Paste cleaned the text. */
    fun recordPaste(context: Context, wasCleaned: Boolean) {
        val app = context.applicationContext
        observe(app)
        scope.launch {
            runCatching {
                app.usageStatsDataStore.edit { prefs ->
                    prefs[KEY_PASTE] = (prefs[KEY_PASTE] ?: 0L) + 1L
                    if (wasCleaned) {
                        prefs[KEY_CLEAN_PASTE] = (prefs[KEY_CLEAN_PASTE] ?: 0L) + 1L
                    }
                }
            }
        }
    }

    suspend fun reset(context: Context) {
        val app = context.applicationContext
        observe(app)
        runCatching {
            app.usageStatsDataStore.edit { prefs ->
                prefs[KEY_COPY] = 0L
                prefs[KEY_PASTE] = 0L
                prefs[KEY_CUT] = 0L
                prefs[KEY_SELECT_ALL] = 0L
                prefs[KEY_UNDO] = 0L
                prefs[KEY_REDO] = 0L
                prefs[KEY_CLEAN_PASTE] = 0L
            }
        }
    }
}

@Composable
internal fun UsageStatsPage(settings: KeyboardSettings) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val stats by UsageStatsRepository.observe(context).collectAsStateWithLifecycle()
    var sandboxText by remember {
        mutableStateOf("Try copying, cutting, pasting, selecting all, undoing, or redoing right here.")
    }
    var confirmReset by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Compact "Try It Live" sandbox field
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = cs.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.EditNote,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = tr("Try It Live"),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = cs.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = tr("Updates in real time"),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant
                    )
                }
                TextField(
                    value = sandboxText,
                    onValueChange = { sandboxText = it },
                    placeholder = {
                        Text(
                            tr("Tap to open the keyboard and test actions…"),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    maxLines = 3,
                    shape = RoundedCornerShape(16.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = cs.surfaceContainerLowest,
                        unfocusedContainerColor = cs.surfaceContainerLowest,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Summary card: Total editing actions + Most-used action
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = cs.primaryContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BarChart,
                            contentDescription = null,
                            tint = cs.onPrimaryContainer.copy(alpha = 0.8f),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = tr("Total editing actions"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                    RollingCounterText(
                        count = stats.totalActions,
                        style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = cs.onPrimaryContainer
                    )
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = cs.onPrimaryContainer.copy(alpha = 0.12f)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = cs.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = tr("Most used"),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onPrimaryContainer.copy(alpha = 0.8f)
                            )
                        }
                        val top = stats.mostUsedAction
                        Text(
                            text = if (top != null) tr(top.first) else tr("None yet"),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = cs.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (top != null) {
                            Text(
                                text = formatStatCount(top.second),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onPrimaryContainer.copy(alpha = 0.82f)
                            )
                        }
                    }
                }
            }
        }

        // 2-column borderless stat cards for the 6 core editing actions
        val pairs = listOf(
            StatCardModel(tr("Copied"), stats.copyCount, Icons.Rounded.ContentCopy, cs.secondaryContainer, cs.onSecondaryContainer) to
                StatCardModel(tr("Pasted"), stats.pasteCount, Icons.Rounded.ContentPaste, cs.secondaryContainer, cs.onSecondaryContainer),
            StatCardModel(tr("Cut"), stats.cutCount, Icons.Rounded.ContentCut, cs.tertiaryContainer, cs.onTertiaryContainer) to
                StatCardModel(tr("Selected All"), stats.selectAllCount, Icons.Rounded.SelectAll, cs.tertiaryContainer, cs.onTertiaryContainer),
            StatCardModel(tr("Undone"), stats.undoCount, Icons.AutoMirrored.Rounded.Undo, cs.surfaceContainerHigh, cs.onSurface) to
                StatCardModel(tr("Redone"), stats.redoCount, Icons.AutoMirrored.Rounded.Redo, cs.surfaceContainerHigh, cs.onSurface)
        )
        pairs.forEach { (left, right) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StatPillCard(left, Modifier.weight(1f))
                StatPillCard(right, Modifier.weight(1f))
            }
        }

        // Dedicated full-width borderless Clean Pastes pill
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = cs.secondaryContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(cs.onSecondaryContainer.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoFixHigh,
                        contentDescription = null,
                        tint = cs.onSecondaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = tr("Clean Pastes"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = cs.onSecondaryContainer
                    )
                    Text(
                        text = tr("Messy Markdown, HTML & broken wraps tidied automatically"),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSecondaryContainer.copy(alpha = 0.78f),
                        maxLines = 2
                    )
                }
                RollingCounterText(
                    count = stats.cleanPasteCount,
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                    color = cs.onSecondaryContainer
                )
            }
        }

        Spacer(Modifier.height(4.dp))

        // Reset Statistics button with confirmation dialog
        FilledTonalButton(
            onClick = { confirmReset = true },
            enabled = stats.totalActions > 0L || stats.cleanPasteCount > 0L,
            shape = CircleShape,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = cs.errorContainer,
                contentColor = cs.onErrorContainer
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
        ) {
            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = tr("Reset statistics"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, contentDescription = null) },
            title = { Text(tr("Reset usage statistics?")) },
            text = { Text(tr("All local editing counters will be cleared back to zero. This only affects statistics on this device.")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        scope.launch { UsageStatsRepository.reset(context) }
                    }
                ) {
                    Text(tr("Reset"), color = cs.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text(tr("Cancel"))
                }
            }
        )
    }
}

private data class StatCardModel(
    val label: String,
    val count: Long,
    val icon: ImageVector,
    val containerColor: Color,
    val contentColor: Color
)

@Composable
private fun StatPillCard(model: StatCardModel, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = model.containerColor,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(model.contentColor.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = model.icon,
                        contentDescription = null,
                        tint = model.contentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = model.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = model.contentColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            RollingCounterText(
                count = model.count,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.ExtraBold),
                color = model.contentColor
            )
        }
    }
}

/** Rolling vertical digit transition for live-updating local counters. */
@Composable
private fun RollingCounterText(
    count: Long,
    style: androidx.compose.ui.text.TextStyle,
    color: Color
) {
    val formatted = remember(count) { formatStatCount(count) }
    AnimatedContent(
        targetState = formatted,
        transitionSpec = {
            val increasing = (targetState.filter { it.isDigit() }.toLongOrNull() ?: 0L) >=
                (initialState.filter { it.isDigit() }.toLongOrNull() ?: 0L)
            val enter = slideInVertically(tween(220)) { h -> if (increasing) h else -h } + fadeIn(tween(180))
            val exit = slideOutVertically(tween(220)) { h -> if (increasing) -h else h } + fadeOut(tween(140))
            (enter togetherWith exit).using(SizeTransform(clip = false))
        },
        label = "rollingCounter"
    ) { text ->
        Text(
            text = text,
            style = style,
            color = color,
            maxLines = 1
        )
    }
}

private fun formatStatCount(count: Long): String =
    NumberFormat.getIntegerInstance(Locale.getDefault()).format(count)
