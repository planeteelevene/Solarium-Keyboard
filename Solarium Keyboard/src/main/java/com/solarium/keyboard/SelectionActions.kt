package com.solarium.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Log
import android.view.inputmethod.InputConnection

/**
 * Режим выделения (двойной тап по Shift + пробел): копирование и вставка выделенного.
 *
 * Редакторы вроде Keep не отдают выделение IME (getSelectedText возвращает null),
 * поэтому выделенный текст tracked на нашей стороне. Вставка делается прямой
 * отправкой текста: performContextMenuAction(paste) в Keep и подобных — тихое
 * ничего (возвращает true, не вставляя), поэтому он только последний фолбэк.
 */
internal object SelectionActions {
    private const val TAG = "SelDebug"

    /** Текст выделения: сначала tracked, иначе то, что отдаёт редактор. */
    fun trackedOrRead(ic: InputConnection, tracked: String?): String? {
        if (!tracked.isNullOrEmpty()) return tracked
        return runCatching { ic.getSelectedText(0)?.toString() }.getOrNull()
    }

    fun copy(ic: InputConnection, tracked: String?, clip: ClipboardManager?, context: Context?): String? {
        Log.d(TAG, "sel.copy enter tracked.len=${tracked?.length}")
        val text = trackedOrRead(ic, tracked)
        if (!text.isNullOrEmpty()) {
            // свой клип пишем сами и БЕЗ performContextMenuAction(copy): у Keep и подобных
            // он асинхронно кладёт пустой клип поверх нашего. Честным редакторам наш клип тоже подходит.
            write(clip, text, context)
            Log.d(TAG, "sel.copy text='${text}' (own clip)")
            return text
        }
        runCatching { ic.performContextMenuAction(android.R.id.copy) }
            .onFailure { Log.d(TAG, "sel.copy ctx action failed: $it") }
        val fallback = trackedOrRead(ic, tracked)
        Log.d(TAG, "sel.copy text='${fallback}' (ctx)")
        if (!fallback.isNullOrEmpty()) write(clip, fallback, context)
        return fallback
    }

    fun paste(ic: InputConnection, clip: ClipboardManager?, context: Context?, tracked: String?, commit: (String) -> Boolean): Boolean {
        Log.d(TAG, "sel.paste enter tracked.len=${tracked?.length}")
        // Keep не отдаёт выделение IME и commitText вставляет в конец выделения, не заменяя его —
        // поэтому выделенное (tracked) удаляем сами: оно заканчивается под курсором
        if (!tracked.isNullOrEmpty()) {
            runCatching { ic.deleteSurroundingText(tracked.length, 0) }
                .onFailure { Log.d(TAG, "sel.paste delete selection failed: $it") }
        }
        val raw = runCatching {
            val c = clip?.primaryClip ?: return@runCatching null
            if (c.itemCount != 1 || c.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) {
                return@runCatching null
            }
            val item = c.getItemAt(0)
            if (item.uri != null && item.text == null || item.intent != null) return@runCatching null
            context?.let { item.coerceToText(it)?.toString()?.takeIf { t -> t.isNotEmpty() } }
        }.onFailure { Log.d(TAG, "sel.paste clip read failed: $it") }.getOrNull()
        Log.d(TAG, "sel.paste raw='${raw}'")
        var ok = raw != null && runCatching { commit(raw) }.onFailure {
            Log.d(TAG, "sel.paste commit failed: $it")
        }.getOrDefault(false)
        if (!ok && raw != null) ok = runCatching { ic.commitText(raw, 1) }.getOrDefault(false)
        if (!ok) ok = runCatching { ic.performContextMenuAction(android.R.id.paste) }.getOrDefault(false)
        Log.d(TAG, "sel.paste done ok=$ok")
        return ok
    }

    private fun write(clip: ClipboardManager?, text: String, context: Context?) {
        runCatching { clip?.setPrimaryClip(ClipData.newPlainText("text", text)) }
            .onFailure { Log.d(TAG, "sel.clip write failed: $it") }
    }
}
