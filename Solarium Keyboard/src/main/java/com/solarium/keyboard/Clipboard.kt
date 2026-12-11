package com.solarium.keyboard

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// ============================================================================
// PICTURES IN THE CLIPBOARD
// A history entry is a string. A picture is stored as a file in files/clips, and what gets into the history
// is a reference string with an invisible prefix: this way text and pictures live in one list and are pinned
// and deleted the same way.
// ============================================================================

object ClipImages {
    private const val PREFIX = "\u0000img:"
    private const val MAX_BYTES = 256L * 1024 * 1024

    fun isImage(entry: String) = entry.startsWith(PREFIX)

    fun file(entry: String): File = File(entry.removePrefix(PREFIX).substringBefore('\u0000'))

    fun mime(entry: String): String = entry.substringAfterLast('\u0000', "image/png").ifEmpty { "image/png" }

    private const val MAX_CACHED_SCREENSHOTS = 20

    private fun dir(context: Context) = File(context.filesDir, "clips").apply { mkdirs() }

    private fun screenshotsDir(context: Context) = File(context.cacheDir, "clipboard_screenshots").apply { mkdirs() }

    /** Copies a screenshot into cacheDir/clipboard_screenshots/ and prunes older cached files automatically. */
    suspend fun saveScreenshot(context: Context, uri: Uri, mime: String, stamp: Long, id: Long = 0L): String? =
        saveInto(context, screenshotsDir(context), uri, mime, stamp, id, pruneLimit = MAX_CACHED_SCREENSHOTS)

    /** Copies the picture from the clipboard to itself: access to a foreign uri disappears, but the history must live on. */
    suspend fun save(context: Context, uri: Uri, mime: String, stamp: Long, id: Long = 0L): String? =
        saveInto(context, dir(context), uri, mime, stamp, id, pruneLimit = 0)

    private suspend fun saveInto(
        context: Context,
        targetDir: File,
        uri: Uri,
        mime: String,
        stamp: Long,
        id: Long,
        pruneLimit: Int
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "png"
            val filename = if (id > 0L) "clip_${id}_$stamp.$ext" else "clip_$stamp.$ext"
            val out = File(targetDir, filename)
            if (!out.exists() || out.length() == 0L) {
                val input = context.contentResolver.openInputStream(uri) ?: return@runCatching null
                try {
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) throw IllegalStateException("too big")
                            o.write(buf, 0, n)
                        }
                    }
                } finally {
                    runCatching { input.close() }
                }
            }
            if (!out.exists() || out.length() == 0L) {
                out.delete()
                return@runCatching null
            }
            if (pruneLimit > 0) pruneOldest(targetDir, pruneLimit, keepPath = out.absolutePath)
            PREFIX + out.absolutePath + "\u0000" + mime
        }.getOrElse { null }
    }

    private fun pruneOldest(targetDir: File, maxFiles: Int, keepPath: String) {
        runCatching {
            val files = targetDir.listFiles()?.filter { it.isFile } ?: return
            if (files.size <= maxFiles) return
            files.sortedByDescending { it.lastModified() }
                .drop(maxFiles)
                .forEach { if (it.absolutePath != keepPath) it.delete() }
        }
    }

    fun delete(entry: String) {
        if (isImage(entry)) runCatching { file(entry).delete() }
    }

    /** Delete the files nothing refers to any more across both clips and cached screenshots. */
    fun cleanup(context: Context, keep: Collection<String>) {
        val used = keep.filter { isImage(it) }.map { file(it).absolutePath }.toSet()
        runCatching { dir(context).listFiles()?.forEach { if (it.absolutePath !in used) it.delete() } }
        runCatching { screenshotsDir(context).listFiles()?.forEach { if (it.absolutePath !in used) it.delete() } }
    }

    /** Thumbnails of already opened pictures: the clipboard panel does not decode them again on every open. */
    private val thumbs = object : android.util.LruCache<String, ImageBitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    fun cachedThumbnail(entry: String, maxPx: Int): ImageBitmap? = thumbs.get("$maxPx|$entry")

    /** A reduced copy for a tile: no more than maxPx on the longer side. */
    fun thumbnail(entry: String, maxPx: Int): ImageBitmap? = cachedThumbnail(entry, maxPx) ?: runCatching {
        val f = file(entry)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= maxPx || o.outHeight / (sample * 2) >= maxPx) sample *= 2
        BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }.getOrNull()?.also { thumbs.put("$maxPx|$entry", it) }
}

/**
 * The clipboard history on disk: it used to live only in memory and vanish as soon as the system closed
 * the keyboard. An entry is text or a picture reference plus the time it was last copied or pasted.
 */
object ClipStore {
    private const val FILE = "clip_history.json"
    private val saver = CoroutineScope(SupervisorJob() + Dispatchers.IO + BackgroundErrors)
    private var saveJob: Job? = null
    /** When the entry was last copied or pasted. */
    private val times = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** How long an entry lives: from the “Keep” setting (0 — always). */
    fun keepMs(s: KeyboardSettings): Long = when (s.clipboardKeep) {
        "1H" -> 3_600_000L
        "1D" -> 86_400_000L
        "7D" -> 7 * 86_400_000L
        "30D" -> 30 * 86_400_000L
        else -> 0L
    }

    fun touch(entry: String, at: Long = System.currentTimeMillis()) {
        times[entry] = at
    }

    fun forget(entry: String) {
        times.remove(entry)
    }

    /** Entries in order (newest on top) without expired ones. */
    fun load(context: Context, s: KeyboardSettings): List<String> = runCatching {
        val f = file(context)
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        val keep = keepMs(s)
        val now = System.currentTimeMillis()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val t = o.optString("t")
            val at = o.optLong("at", now)
            if (t.isEmpty() || (keep > 0 && now - at > keep)) continue
            if (ClipImages.isImage(t) && !ClipImages.file(t).exists()) continue
            times[t] = at
            out += t
        }
        out
    }.getOrDefault(emptyList())

    /** Remove expired entries from the list (the “Keep” setting); returns the removed ones. */
    fun expired(list: List<String>, s: KeyboardSettings): List<String> {
        val keep = keepMs(s)
        if (keep <= 0) return emptyList()
        val now = System.currentTimeMillis()
        return list.filter { now - (times[it] ?: now) > keep }
    }

    /** Save in the background (several changes in a row — one write to disk; on deletion — at once). */
    fun save(context: Context, list: List<String>, immediate: Boolean = false) {
        val app = context.applicationContext
        val snapshot = list.toList()
        synchronized(this) {
            saveJob?.cancel()
            saveJob = saver.launch {
                if (!immediate) delay(400L)
                val arr = JSONArray()
                val now = System.currentTimeMillis()
                for (t in snapshot) arr.put(JSONObject().put("t", t).put("at", times[t] ?: now))
                val f = file(app)
                val tmp = File(f.parentFile, "$FILE.tmp")
                tmp.writeText(arr.toString())
                if (!tmp.renameTo(f)) {
                    f.delete()
                    tmp.renameTo(f)
                }
            }
        }
    }

    fun clear(context: Context) {
        times.clear()
        runCatching { file(context).delete() }
    }

    // ------------------------------------------------------------------ screenshots

    private const val PREF_PROCESSED_SHOTS = "shot_processed_ids"
    internal const val SCREENSHOT_MAX_AGE_MS = 10_000L
    internal const val SCREENSHOT_PENDING_MAX_RETRIES = 3
    private const val SCREENSHOT_PENDING_RETRY_DELAY_MS = 450L
    private var observer: android.database.ContentObserver? = null
    private var scanJob: Job? = null
    private val seenIdsInSession = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()

    fun hasPhotoAccess(context: Context): Boolean {
        fun granted(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return if (android.os.Build.VERSION.SDK_INT >= 33) {
            granted(android.Manifest.permission.READ_MEDIA_IMAGES) ||
                (android.os.Build.VERSION.SDK_INT >= 34 && granted("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))
        } else granted(android.Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** Permissions for “screenshots in the clipboard” — requested by the settings screen. */
    fun photoPermissions(): Array<String> = when {
        android.os.Build.VERSION.SDK_INT >= 34 -> arrayOf(android.Manifest.permission.READ_MEDIA_IMAGES, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
        android.os.Build.VERSION.SDK_INT >= 33 -> arrayOf(android.Manifest.permission.READ_MEDIA_IMAGES)
        else -> arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /**
     * Registers a persistent, descendant-aware ContentObserver on MediaStore.Images.Media.EXTERNAL_CONTENT_URI
     * tied to the IME service lifecycle (onCreate / onDestroy) so screenshots are captured even when minimised.
     */
    fun watch(context: Context, s: KeyboardSettings, onFound: (Uri, String, Long, Long) -> Unit) {
        val app = context.applicationContext
        val on = s.clipScreenshots && s.clipboardHistory && !s.incognito && hasPhotoAccess(app)
        if (!on) {
            observer?.let { runCatching { app.contentResolver.unregisterContentObserver(it) } }
            observer = null
            return
        }
        if (observer != null) return
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val o = object : android.database.ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                onChange(selfChange, null)
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                scanJob?.cancel()
                scanJob = saver.launch {
                    // Brief initial settle delay, then query with IS_PENDING retry loop
                    delay(250L)
                    scanLatestWithRetries(app, onFound)
                }
            }
        }
        runCatching {
            app.contentResolver.registerContentObserver(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, o)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                runCatching {
                    app.contentResolver.registerContentObserver(android.provider.MediaStore.Images.Media.getContentUri("external_primary"), true, o)
                }
            }
            observer = o
        }
    }

    fun stop(context: Context) {
        observer?.let { runCatching { context.applicationContext.contentResolver.unregisterContentObserver(it) } }
        observer = null
        scanJob?.cancel()
    }

    /** Checks for any very recent screenshot when the keyboard appears (ensuring the observer is registered). */
    fun scanScreenshots(context: Context, s: KeyboardSettings, onFound: (Uri, String, Long, Long) -> Unit) {
        watch(context, s, onFound)
        if (observer == null) return
        val app = context.applicationContext
        scanJob?.cancel()
        scanJob = saver.launch { scanLatestWithRetries(app, onFound) }
    }

    internal fun isScreenshotCandidate(displayName: String, relativePath: String, dataPath: String, isScreenshotVal: Int = 0): Boolean {
        if (isScreenshotVal == 1) return true
        val nameLower = displayName.lowercase()
        val combined = "$displayName $relativePath $dataPath".lowercase()
        if (nameLower.startsWith("screenshot_")) return true
        val keywords = arrayOf(
            "screenshots", "screenshot", "screen_shot", "screen-shot", "screencap", "screen_capture",
            "screencapture", "scrn", "smartselect", "secscreenshot", "quickmemo",
            "скриншот", "снимок", "captura", "pantalla", "ecran", "écran",
            "bildschirm", "bildschirmfoto", "schermata", "cattura"
        )
        return keywords.any { it in combined }
    }

    internal fun normalizeTimestamp(raw: Long): Long {
        if (raw <= 0L) return System.currentTimeMillis()
        return if (raw < 10_000_000_000L) raw * 1000L else raw
    }

    internal fun isRecentScreenshot(addedMs: Long, nowMs: Long, maxAgeMs: Long = SCREENSHOT_MAX_AGE_MS): Boolean {
        val age = nowMs - addedMs
        return age in -2_000L..maxAgeMs
    }

    private data class FoundShot(val uri: Uri, val mime: String, val at: Long, val id: Long)

    private sealed interface QueryOutcome {
        data object None : QueryOutcome
        data object Pending : QueryOutcome
        data class Ready(val shot: FoundShot) : QueryOutcome
    }

    private suspend fun scanLatestWithRetries(app: Context, onFound: (Uri, String, Long, Long) -> Unit) {
        val prefs = app.getSharedPreferences(WordPredictorEngine.DATA_PREFS, Context.MODE_PRIVATE)
        val savedSet = prefs.getStringSet(PREF_PROCESSED_SHOTS, null)
        val processedIds = HashSet<String>(savedSet ?: emptySet())

        var ready: FoundShot? = null
        for (attempt in 0..SCREENSHOT_PENDING_MAX_RETRIES) {
            when (val outcome = queryLatestScreenshot(app, processedIds)) {
                is QueryOutcome.Ready -> {
                    ready = outcome.shot
                    break
                }
                is QueryOutcome.Pending -> {
                    if (attempt < SCREENSHOT_PENDING_MAX_RETRIES) delay(SCREENSHOT_PENDING_RETRY_DELAY_MS)
                }
                is QueryOutcome.None -> break
            }
        }

        val shot = ready ?: return
        seenIdsInSession.add(shot.id)
        processedIds.add(shot.id.toString())
        val trimmed = if (processedIds.size > 50) processedIds.toList().takeLast(50).toSet() else processedIds
        prefs.edit().putStringSet(PREF_PROCESSED_SHOTS, trimmed).apply()

        withContext(Dispatchers.Main) {
            onFound(shot.uri, shot.mime, shot.at, shot.id)
        }
    }

    private fun queryLatestScreenshot(app: Context, processedIds: Set<String>): QueryOutcome {
        val images = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val colsList = mutableListOf(
            android.provider.MediaStore.Images.Media._ID,
            android.provider.MediaStore.Images.Media.DISPLAY_NAME,
            android.provider.MediaStore.Images.Media.MIME_TYPE,
            android.provider.MediaStore.Images.Media.DATE_ADDED,
            if (android.os.Build.VERSION.SDK_INT >= 29) android.provider.MediaStore.Images.Media.RELATIVE_PATH
            else @Suppress("DEPRECATION") android.provider.MediaStore.Images.Media.DATA,
            @Suppress("DEPRECATION") android.provider.MediaStore.Images.Media.DATA
        )
        val isPendingIdx = if (android.os.Build.VERSION.SDK_INT >= 29) {
            colsList.add(android.provider.MediaStore.Images.Media.IS_PENDING)
            colsList.size - 1
        } else -1
        val isScreenshotIdx = if (android.os.Build.VERSION.SDK_INT >= 34) {
            colsList.add("is_screenshot")
            colsList.size - 1
        } else -1
        val cols = colsList.toTypedArray()

        val cursor = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                val args = android.os.Bundle().apply {
                    putStringArray(
                        android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS,
                        arrayOf(android.provider.MediaStore.Images.Media.DATE_ADDED, android.provider.MediaStore.Images.Media._ID)
                    )
                    putInt(
                        android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION,
                        android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
                    )
                    putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, 1)
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        // Include pending rows so we can explicitly detect IS_PENDING == 1 and retry cleanly
                        putInt(android.provider.MediaStore.QUERY_ARG_MATCH_PENDING, android.provider.MediaStore.MATCH_INCLUDE)
                    }
                }
                app.contentResolver.query(images, cols, args, null)
            } else {
                val sortOrder = "${android.provider.MediaStore.Images.Media.DATE_ADDED} DESC, ${android.provider.MediaStore.Images.Media._ID} DESC LIMIT 1"
                app.contentResolver.query(images, cols, null, null, sortOrder)
            }
        }.getOrNull() ?: return QueryOutcome.None

        return cursor.use { c ->
            if (!c.moveToFirst()) return@use QueryOutcome.None
            val id = c.getLong(0)
            val idStr = id.toString()
            if (id in seenIdsInSession || idStr in processedIds) return@use QueryOutcome.None

            val added = normalizeTimestamp(c.getLong(3))
            val now = System.currentTimeMillis()
            if (!isRecentScreenshot(added, now)) return@use QueryOutcome.None

            val name = c.getString(1).orEmpty()
            val relPath = c.getString(4).orEmpty()
            val dataPath = c.getString(5).orEmpty()
            val isScreenshotVal = if (isScreenshotIdx >= 0) c.getInt(isScreenshotIdx) else 0
            if (!isScreenshotCandidate(name, relPath, dataPath, isScreenshotVal)) return@use QueryOutcome.None

            val isPending = if (isPendingIdx >= 0) c.getInt(isPendingIdx) else 0
            if (isPending == 1) return@use QueryOutcome.Pending

            val mime = c.getString(2)?.takeIf { it.isNotBlank() } ?: "image/png"
            QueryOutcome.Ready(FoundShot(android.content.ContentUris.withAppendedId(images, id), mime, added, id))
        }
    }
}

/** A thumbnail of a picture from the clipboard; while loading — an empty backing. */
@Composable
internal fun ClipThumb(entry: String, modifier: Modifier, placeholder: Color, maxPx: Int = 360) {
    val bmp = produceState(ClipImages.cachedThumbnail(entry, maxPx), entry) {
        if (value == null) value = withContext(Dispatchers.IO) { ClipImages.thumbnail(entry, maxPx) }
    }.value
    if (bmp != null) Image(bmp, null, modifier, contentScale = ContentScale.Crop)
    else Box(modifier.background(placeholder))
}
