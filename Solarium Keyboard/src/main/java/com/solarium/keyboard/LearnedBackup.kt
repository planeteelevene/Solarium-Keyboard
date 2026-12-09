package com.solarium.keyboard

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import org.json.JSONObject

// ============================================================================
// BACKUP OF THE T9 DICTIONARY AND SETTINGS
// An app's data is deleted together with it, so after a reinstall learned words used to disappear.
// The backup is a single .json: settings (without API keys) + learned words, word pairs and “My dictionary”.
// The auto-copy is written to a folder chosen by the user (for example, “Documents”): that folder
// is not deleted with the app, and after a reinstall the dictionary is restored from it.
// Plus Android's system backup (data_extraction_rules.xml): on reinstalling
// and moving to a new phone Android itself restores the dictionary, if backup is enabled.
// ============================================================================

object LearnedBackup {
    const val FORMAT = "expressive-keyboard-backup"
    const val FILE_NAME = "SolariumKeyboard-backup.json"

    /** Local, does not go into the backup or the export: access to the folder disappears after a reinstall anyway. */
    private const val LOCAL_PREFS = "solarium_keyboard_local"
    private const val KEY_TREE = "backup_tree_uri"
    private const val KEY_LAST = "backup_last_ms"
    private const val MIN_INTERVAL_MS = 5 * 60_000L

    private const val CJK = "cjk_user_words"

    @Volatile private var lastAutoSave = 0L

    private fun local(context: Context) = context.applicationContext.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE)

    fun folder(context: Context): Uri? = local(context).getString(KEY_TREE, null)?.let(Uri::parse)

    fun lastSavedMs(context: Context): Long = local(context).getLong(KEY_LAST, 0L)

    fun build(context: Context): String {
        val app = context.applicationContext
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", 1)
        root.put("app_version", BuildConfig.VERSION_NAME)
        root.put("created", System.currentTimeMillis())
        root.put("settings", JSONObject(KeyboardPrefs.exportJson(app)))
        val dict = JSONObject()
        WordPredictorEngine.exportUserData(app).forEach { (k, v) -> dict.put(k, v) }
        CjkUser.export(app)?.let { dict.put(CJK, it) }
        root.put("dictionary", dict)
        return root.toString()
    }

    class Restored(val settings: Int, val words: Int)

    /**
     * Understands both the full backup and the old “Export settings” file.
     * The dictionary is merged with the current one, the settings — only if [withSettings].
     */
    fun restore(context: Context, raw: String, withSettings: Boolean = true): Restored {
        val app = context.applicationContext
        val text = raw.trimStart { it.code == 0xFEFF || it.isWhitespace() }
        val root = JSONObject(text)
        if (root.optString("format") == "expressive-keyboard-settings") {
            return Restored(KeyboardPrefs.importJson(app, text), 0)
        }
        require(root.optString("format") == FORMAT) { "This is not a keyboard backup" }
        val settings = if (withSettings) root.optJSONObject("settings")?.let { KeyboardPrefs.importJson(app, it.toString()) } ?: 0 else 0
        var words = 0
        root.optJSONObject("dictionary")?.let { d ->
            val map = HashMap<String, String>()
            for (k in d.keys()) if (k != CJK) map[k] = d.optString(k)
            words = WordPredictorEngine.mergeUserData(app, map)
            d.optString(CJK).takeIf { it.isNotEmpty() }?.let { CjkUser.merge(app, it) }
        }
        return Restored(settings, words)
    }

    /** The user chose a folder for the auto-copy; returns an old backup found in it (if any). */
    fun setFolder(context: Context, tree: Uri): String? {
        val app = context.applicationContext
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        local(app).edit().putString(KEY_TREE, tree.toString()).apply()
        return runCatching {
            findFile(app, tree)?.let { uri -> app.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
        }.getOrNull()
    }

    fun clearFolder(context: Context) {
        val app = context.applicationContext
        folder(app)?.let { t ->
            runCatching { app.contentResolver.releasePersistableUriPermission(t, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        local(app).edit().remove(KEY_TREE).remove(KEY_LAST).apply()
    }

    /** Called after the dictionary is saved (in the background). */
    fun autoSave(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (lastAutoSave != 0L && now - lastAutoSave < MIN_INTERVAL_MS) return
        if (folder(context) == null) return
        lastAutoSave = now
        saveNow(context)
    }

    /** Writes the backup to the chosen folder; false — no folder chosen or access to it has lapsed. */
    fun saveNow(context: Context): Boolean {
        val app = context.applicationContext
        val tree = folder(app) ?: return false
        return runCatching {
            val uri = findFile(app, tree) ?: run {
                val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                DocumentsContract.createDocument(app.contentResolver, dir, "application/json", FILE_NAME)
            } ?: error("no file")
            val bytes = build(app).toByteArray()
            val out = runCatching { app.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
                ?: app.contentResolver.openOutputStream(uri, "w")
                ?: error("no stream")
            out.use { it.write(bytes) }
            local(app).edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
        }.isSuccess
    }

    private fun findFile(context: Context, tree: Uri): Uri? {
        val parent = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == FILE_NAME) return DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
            }
        }
        return null
    }
}
