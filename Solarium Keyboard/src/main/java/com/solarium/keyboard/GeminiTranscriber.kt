package com.solarium.keyboard

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.log10
import kotlin.math.sqrt

/** Saved Gemini key and model for optional voice transcription. */
data class GeminiVoiceConfig(val key: String, val model: String)

/** Records 16 kHz mono 16-bit PCM with AudioRecord (up to two minutes) for Gemini transcription. */
internal class GeminiRecorder {
    @Volatile private var running = false
    private var thread: Thread? = null
    private val pcm = ByteArrayOutputStream()

    val isRecording: Boolean get() = running

    @SuppressLint("MissingPermission")
    fun start(onLevel: (Float) -> Unit): Boolean {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
        }.getOrNull() ?: return false
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        synchronized(pcm) { pcm.reset() }
        if (runCatching { rec.startRecording() }.isFailure) {
            rec.release()
            return false
        }
        running = true
        thread = Thread {
            val buf = ByteArray(min)
            try {
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    val full = synchronized(pcm) {
                        if (pcm.size() < MAX_BYTES) pcm.write(buf, 0, n)
                        pcm.size() >= MAX_BYTES
                    }
                    var sum = 0.0
                    var i = 0
                    while (i + 1 < n) {
                        val s = (buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)
                        sum += s.toDouble() * s
                        i += 2
                    }
                    val rms = sqrt(sum / (n / 2).coerceAtLeast(1))
                    onLevel(((20 * log10(rms.coerceAtLeast(1.0)) - 40) / 4).toFloat().coerceIn(0f, 10f))
                    if (full) running = false
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }.apply {
            name = "gemini-voice"
            start()
        }
        return true
    }

    /** Stops recording and returns a WAV file, or null when almost nothing was recorded. */
    fun stop(): ByteArray? {
        running = false
        runCatching { thread?.join(1_000) }
        thread = null
        val data = synchronized(pcm) { pcm.toByteArray().also { pcm.reset() } }
        if (data.size < RATE / 2) return null // under a quarter of a second
        return wav(data)
    }

    fun cancel() {
        running = false
        thread = null
        synchronized(pcm) { pcm.reset() }
    }

    private fun wav(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(data.size + 44)
        fun int(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF); out.write(v shr 16 and 0xFF); out.write(v shr 24 and 0xFF) }
        fun short(v: Int) { out.write(v and 0xFF); out.write(v shr 8 and 0xFF) }
        out.write("RIFF".toByteArray()); int(36 + data.size); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); int(16); short(1); short(1); int(RATE); int(RATE * 2); short(2); short(16)
        out.write("data".toByteArray()); int(data.size); out.write(data)
        return out.toByteArray()
    }

    companion object {
        const val RATE = 16_000
        private const val MAX_BYTES = RATE * 2 * 120
    }
}

/** Sends recorded speech to the Gemini API with the user's own key and returns the transcript. */
internal object GeminiTranscriber {
    fun transcribe(wav: ByteArray, config: GeminiVoiceConfig, locale: String): String {
        val english = locale.startsWith("en", ignoreCase = true)
        val prompt = buildString {
            append("Transcribe this speech recording accurately. ")
            if (english) append("Write it in British English (en-GB) spelling and punctuation. ")
            else append("Keep the language that is spoken (expected locale: $locale); do not translate. ")
            append("Add natural punctuation and capitalisation, remove filler sounds such as um and uh, and convert spoken ")
            append("punctuation commands (comma, full stop, question mark, new line, new paragraph) into the symbols. ")
            append("Do not summarise, rephrase or add anything. Reply with the transcript only. If there is no speech, reply with nothing.")
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray()
                .put(JSONObject().put("inline_data", JSONObject()
                    .put("mime_type", "audio/wav")
                    .put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
                .put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0))
        val model = config.model.removePrefix("models/").ifBlank { AiFix.GEMINI_MODEL }
        val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 45_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", config.key)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            when {
                code == 401 || code == 403 || (code == 400 && raw.contains("API_KEY_INVALID")) -> throw IllegalStateException(tr("Invalid {0} key", "Gemini"))
                code == 429 -> throw IllegalStateException(tr("Too many requests — try again in a minute"))
                code !in 200..299 -> throw IllegalStateException(tr("{0} error: {1}", "Gemini", code))
            }
            val parts = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                ?: return ""
            return (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }.trim()
        } catch (e: java.io.IOException) {
            throw IllegalStateException(tr("Can't reach the server"))
        } finally {
            conn.disconnect()
        }
    }
}
