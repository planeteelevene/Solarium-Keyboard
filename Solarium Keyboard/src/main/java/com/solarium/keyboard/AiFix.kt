package com.solarium.keyboard

import android.content.Context
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.proofreading.Proofreader
import com.google.mlkit.genai.proofreading.ProofreaderOptions
import com.google.mlkit.genai.proofreading.Proofreading
import com.google.mlkit.genai.proofreading.ProofreadingRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

// ============================================================================
// TEXT CORRECTION
// Who does the correcting — chosen in the settings:
//  • Gemini Nano right on the phone (AICore): no key or internet, but not on all phones and not for all languages;
//  • Gemini API (a free key from Google AI Studio), Claude API, OpenAI, Groq — with the user's key;
//  • LanguageTool — free and keyless, but it is not AI.
// “Auto”: Nano if it can; otherwise the first service with a key; otherwise LanguageTool.
// ============================================================================

enum class AiProvider(val id: String, val title: String) {
    AUTO("AUTO", "Auto"),
    NANO("NANO", "On the phone"),
    GEMINI("GEMINI", "Gemini"),
    CLAUDE("CLAUDE", "Claude"),
    OPENAI("OPENAI", "OpenAI"),
    GROQ("GROQ", "Groq"),
    OPENROUTER("OPENROUTER", "OpenRouter"),
    LANGUAGETOOL("LANGUAGETOOL", "LanguageTool"),
    /** The user's own service from their list; stored in the settings as “CUSTOM:<id>”. */
    CUSTOM("CUSTOM", "Own service");

    companion object {
        fun from(id: String) = if (id.startsWith("CUSTOM:")) CUSTOM else entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/**
 * A custom AI provider: any service with an OpenAI-style API (DeepSeek, Mistral, xAI, Together, Cerebras, your own server,
 * Ollama and LM Studio on the home network) or an Anthropic-style one. The key may be empty — for local servers.
 */
data class CustomAi(
    val id: String,
    val name: String,
    val url: String,
    val key: String = "",
    val model: String = "",
    /** openai — /chat/completions; anthropic — /messages. */
    val format: String = "openai"
) {
    /** The API address without the /chat/completions tail; a bare domain gets /v1. */
    fun base(): String {
        var u = url.trim().trimEnd('/')
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        u = u.removeSuffix("/chat/completions").removeSuffix("/messages").removeSuffix("/models").trimEnd('/')
        val path = u.substringAfter("://").substringAfter('/', "")
        return if (path.isEmpty()) "$u/v1" else u
    }

    val title get() = name.ifBlank { url.substringAfter("://").substringBefore('/') }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url).put("key", key)
        .put("model", model).put("format", format)

    companion object {
        fun parse(json: String): List<CustomAi> = runCatching {
            val a = JSONArray(json)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                CustomAi(
                    o.optString("id").ifBlank { return@mapNotNull null }, o.optString("name"), o.optString("url"),
                    o.optString("key"), o.optString("model"), o.optString("format", "openai")
                ).takeIf { it.url.isNotBlank() }
            }
        }.getOrDefault(emptyList())

        fun serialize(list: List<CustomAi>): String = JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        fun newId() = java.lang.Long.toString(System.currentTimeMillis(), 36)

        /** Ready-made presets: the address and model are filled in, only the key is left to insert. */
        val PRESETS = listOf(
            CustomAi("", "DeepSeek", "https://api.deepseek.com/v1", model = "deepseek-chat"),
            CustomAi("", "Mistral", "https://api.mistral.ai/v1", model = "mistral-small-latest"),
            CustomAi("", "xAI Grok", "https://api.x.ai/v1"),
            CustomAi("", "Cerebras", "https://api.cerebras.ai/v1"),
            CustomAi("", "Together", "https://api.together.xyz/v1"),
            CustomAi("", "Ollama", "http://192.168.1.2:11434/v1"),
            CustomAi("", "LM Studio", "http://192.168.1.2:1234/v1"),
            CustomAi("", "Anthropic-compatible", "https://api.anthropic.com/v1", format = "anthropic"),
        )
    }
}

/**
 * What to do with the text. Every service can proofread; the rest (tone, shortening, a custom instruction, continuing,
 * dictation cleanup) — only key-based AI: Gemini Nano on the phone and LanguageTool can only proofread.
 */
enum class AiTask(val id: String, val title: String, val icon: String, val prompt: String) {
    PROOFREAD("proofread", "Proofread", "✓", ""),
    PROFESSIONAL("professional", "Professional", "💼",
        "Rewrite the text in a professional, polite and clear business tone. Keep every fact and the meaning."),
    CASUAL("casual", "Friendly", "😊",
        "Rewrite the text in a relaxed, friendly, conversational tone, as if writing to a friend. Keep the meaning."),
    CONCISE("concise", "Shorter", "✂️",
        "Make the text noticeably shorter and clearer: remove filler and repetition, keep every important point."),
    EMOTIVE("emotive", "More emotive", "🔥",
        "Rewrite the text to be warmer, more expressive and emotional, while keeping the meaning."),
    EMOJIFY("emojify", "Emoji", "✨",
        "Keep the text as it is (fix obvious typos only) and add fitting emoji in natural places. Do not overdo it."),
    ELABORATE("elaborate", "More detail", "📝",
        "Expand the text a little: make it more complete and detailed, keeping the same tone and meaning."),
    CONTINUE("continue", "Continue", "✍️",
        "Continue the text naturally with the most likely next words: from a few words up to one sentence, in the same " +
            "language, voice and style. Reply with the continuation only, do not repeat the given text."),
    CUSTOM("custom", "Own instruction", "🪄", ""),
    DICTATION("dictation", "Clean up dictation", "🎙", "");

    companion object {
        fun from(id: String) = entries.firstOrNull { it.id == id } ?: PROOFREAD
        /** The “AI” panel's buttons in order. */
        val TOOLS = listOf(PROOFREAD, PROFESSIONAL, CASUAL, CONCISE, EMOTIVE, EMOJIFY, ELABORATE, CONTINUE)
    }
}

/** Keys and the chosen service — from the settings. */
data class AiModels(val gemini: String = "", val claude: String = "", val openai: String = "", val groq: String = "", val openrouter: String = "")

data class AiKeys(
    val provider: AiProvider, val gemini: String, val claude: String, val openai: String, val groq: String, val openrouter: String,
    val models: AiModels = AiModels(),
    val custom: List<CustomAi> = emptyList(),
    /** id of the own service, if it is the one selected. */
    val customId: String = ""
) {
    val selectedCustom get() = custom.firstOrNull { it.id == customId }

    companion object {
        fun of(s: KeyboardSettings) = AiKeys(
            AiProvider.from(s.aiProvider), s.geminiKey, s.anthropicKey, s.openaiKey, s.groqKey, s.openrouterKey,
            AiModels(s.geminiModel, s.claudeModel, s.openaiModel, s.groqModel, s.openrouterModel),
            s.aiCustom, s.aiProvider.substringAfter("CUSTOM:", "")
        )
    }
}

/** Where to send the request: the built-in service or an own one. */
data class AiTarget(val provider: AiProvider, val custom: CustomAi? = null) {
    val title get() = custom?.title ?: provider.title
}

object AiFix {
    const val CLAUDE_MODEL = "claude-opus-5-5"
    const val GEMINI_MODEL = "gemini-flash-latest"
    const val OPENAI_MODEL = "gpt-4.1-mini"
    const val GROQ_MODEL = "llama-3.3-70b-versatile"
    const val OPENROUTER_MODEL = "openrouter/auto"
    private const val MAX_CHARS = 8000
    private val THINK = Regex("(?s)<think>.*?</think>")

    private val SYSTEM = """
        You fix text typed on a phone keyboard. Correct spelling, typos, apostrophes, possessives (e.g. people's, don't),
        grammar, punctuation and capitalisation. Preserve exact proper-noun and hyphenated casing (e.g. Muhammad-Taha).
        Keep the original language, meaning, tone, slang, emoji, line breaks and formatting. Do not translate,
        shorten, expand, explain or add anything. If the text is already correct, return it unchanged.
        Reply with the corrected text only.
    """.trimIndent()

    private val REWRITE = """
        You are a sharp writing assistant built into a phone keyboard. You receive text the user typed, optional
        preceding context, and a task. Always answer in the same language and register as the text (never translate
        unless the task explicitly asks). Preserve names, exact casing, numbers, links, and facts. Fix typos,
        apostrophes and punctuation naturally. No quotes around the answer, no comments, no explanations,
        no alternatives. Reply with the resulting text only.
    """.trimIndent()

    private val CUSTOM = """
        You are a sharp writing assistant built into a phone keyboard. Follow the user's instruction accurately.
        If text is given, apply the instruction to that text (edit, rewrite, translate, reply to it, or expand it);
        if no text is given, write what the instruction asks for. Use optional preceding context to stay coherent
        with the conversation. Use the language of the text, or of the instruction if there is no text, unless the
        instruction asks otherwise. Reply with the resulting text only, without quotes, comments or explanations.
    """.trimIndent()

    private val DICTATION = """
        You clean up speech-to-text dictation like a careful human transcriber. Remove filler words and hesitations
        (um, uh, er, like, you know, ну, э, это самое, короче, типа, как бы, вот), stutters, repeated words and false
        starts. When the speaker corrects themselves ("at two, no, three"), keep only the correction ("at three").
        Add proper punctuation, capitalization and paragraph breaks; write numbers, times and dates naturally.
        Keep the speaker's words, language, meaning and style: do not rephrase, summarize, translate or add anything.
        Reply with the cleaned text only.
    """.trimIndent()

    /** Whether there is a key for at least one AI service (without one, only proofreading is available). */
    fun hasLlm(keys: AiKeys): Boolean =
        keys.custom.isNotEmpty() || listOf(keys.gemini, keys.claude, keys.openai, keys.groq, keys.openrouter).any { it.isNotBlank() }

    private val CLOUD = listOf(AiProvider.GEMINI, AiProvider.CLAUDE, AiProvider.OPENAI, AiProvider.GROQ, AiProvider.OPENROUTER)

    /** AI services in order: the one chosen in the settings, then the built-in ones with a key, then own ones. */
    fun llmOrder(keys: AiKeys): List<AiTarget> = buildList {
        when (keys.provider) {
            AiProvider.CUSTOM -> keys.selectedCustom?.let { add(AiTarget(AiProvider.CUSTOM, it)) }
            in CLOUD -> add(AiTarget(keys.provider))
            else -> {}
        }
        if (keys.gemini.isNotBlank()) add(AiTarget(AiProvider.GEMINI))
        if (keys.claude.isNotBlank()) add(AiTarget(AiProvider.CLAUDE))
        if (keys.openai.isNotBlank()) add(AiTarget(AiProvider.OPENAI))
        if (keys.groq.isNotBlank()) add(AiTarget(AiProvider.GROQ))
        if (keys.openrouter.isNotBlank()) add(AiTarget(AiProvider.OPENROUTER))
        keys.custom.forEach { add(AiTarget(AiProvider.CUSTOM, it)) }
    }.distinct()

    /** Set whenever a call had to fall back from the preferred provider to a secondary one. */
    @Volatile var lastStatusNote: String = ""
        private set

    /**
     * Any task of the “AI” panel. Everything except proofreading needs key-based AI: first the service chosen
     * in the settings, then any other one with a key.
     */
    suspend fun run(
        context: Context, text: String, keys: AiKeys, lang: String, task: AiTask, instruction: String = "",
        contextBefore: String = ""
    ): Result<Pair<String, AiTarget>> = withContext(Dispatchers.IO) {
        lastStatusNote = ""
        if (task == AiTask.PROOFREAD) return@withContext fix(context, text, keys, lang)
        if (text.isBlank() && task != AiTask.CUSTOM) return@withContext Result.failure(IllegalArgumentException(tr("No text")))
        if (text.length > MAX_CHARS) return@withContext Result.failure(IllegalArgumentException(tr("The text is too long")))
        val order = llmOrder(keys)
        if (order.isEmpty()) {
            return@withContext Result.failure(IllegalStateException(tr("Needs an AI key: Settings → Typing → Gemini key (free)")))
        }
        val ctxSnippet = contextBefore.trim().takeLast(600).takeIf { it.isNotEmpty() && !text.contains(it) }
        val contextBlock = if (ctxSnippet != null) "Recent context:\n$ctxSnippet\n\n" else ""
        val (system, user) = when (task) {
            AiTask.CUSTOM -> CUSTOM to (if (text.isBlank()) "${contextBlock}Instruction: $instruction" else "${contextBlock}Instruction: $instruction\n\nText:\n$text")
            AiTask.DICTATION -> DICTATION to text
            else -> REWRITE to "${contextBlock}Task: ${task.prompt}\n\nText:\n$text"
        }
        var last: Throwable? = null
        for ((idx, p) in order.withIndex()) {
            try {
                val out = ask(p, system, user, keys)
                if (idx > 0) lastStatusNote = tr("Switched to {0} after {1} failed", p.title, order.first().title)
                return@withContext Result.success((if (task == AiTask.CONTINUE) out.trimEnd() else out.trim()) to p)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                last = if (e is Skip || e is IllegalStateException) e else IllegalStateException(e.message ?: e.javaClass.simpleName)
            }
        }
        Result.failure(last ?: IllegalStateException(tr("Couldn't process the text")))
    }

    private fun ask(t: AiTarget, system: String, user: String, keys: AiKeys): String = when (t.provider) {
        AiProvider.GEMINI -> gemini(user, keys.gemini.trim(), system, keys.models.gemini.ifBlank { GEMINI_MODEL })
        AiProvider.CLAUDE -> claude(user, keys.claude.trim(), system, keys.models.claude.ifBlank { CLAUDE_MODEL })
        AiProvider.OPENAI -> openAiCompatible("https://api.openai.com/v1", keys.models.openai.ifBlank { OPENAI_MODEL }, user, keys.openai.trim(), "OpenAI", system)
        AiProvider.GROQ -> openAiCompatible("https://api.groq.com/openai/v1", keys.models.groq.ifBlank { GROQ_MODEL }, user, keys.groq.trim(), "Groq", system)
        AiProvider.OPENROUTER -> openAiCompatible("https://openrouter.ai/api/v1", keys.models.openrouter.ifBlank { OPENROUTER_MODEL }, user, keys.openrouter.trim(), "OpenRouter", system)
        AiProvider.CUSTOM -> custom(t.custom ?: throw Skip(tr("Custom service not found")), user, system)
        else -> throw Skip("unsupported")
    }

    private fun custom(c: CustomAi, text: String, system: String): String =
        if (c.format == "anthropic") anthropicHttp(c.base(), c.model.ifBlank { CLAUDE_MODEL }, text, c.key.trim(), c.title, system)
        else openAiCompatible(c.base(), c.model.trim(), text, c.key.trim(), c.title, system)

    /** The Anthropic Messages API over HTTP — for own addresses (proxies, compatible services). */
    private fun anthropicHttp(base: String, model: String, text: String, key: String, name: String, system: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 8000)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", text)))
        val headers = buildMap {
            put("anthropic-version", "2023-06-01")
            if (key.isNotEmpty()) {
                put("x-api-key", key)
                put("Authorization", "Bearer $key")
            }
        }
        val root = try {
            post("$base/messages", body, headers, name)
        } catch (e: ModelNotFound) {
            throw IllegalStateException(e.message)
        }
        val content = root.optJSONArray("content") ?: throw IllegalStateException(tr("Empty response"))
        return (0 until content.length()).mapNotNull { content.optJSONObject(it)?.takeIf { o -> o.optString("type") == "text" }?.optString("text") }
            .joinToString("").trim().ifEmpty { throw IllegalStateException(tr("Empty response")) }
    }

    /** An error after which, in “Auto” mode, the next service is worth trying (rather than showing it at once). */
    private class Skip(message: String) : Exception(message)

    /** The service does not know the model (or the key has no access to it) — HTTP 404. */
    private class ModelNotFound(message: String) : Exception(message)

    /** The model the service itself suggested after a 404: base URL → model id. */
    private val pickedModel = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Connection check: a short request to the service; the answer is the corrected phrase or the reason for the error. */
    suspend fun test(context: Context, keys: AiKeys, target: AiTarget): Result<String> = withContext(Dispatchers.IO) {
        runCatching { run(target, context, "helo wrold", keys, "en") }.recoverCatching { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw IllegalStateException(e.message ?: e.javaClass.simpleName)
        }
    }

    /** The corrected text and who corrected it, or an understandable error. lang — the keyboard language's code (en, de, …). */
    suspend fun fix(context: Context, text: String, keys: AiKeys, lang: String): Result<Pair<String, AiTarget>> =
        withContext(Dispatchers.IO) {
            lastStatusNote = ""
            if (text.isBlank()) return@withContext Result.failure(IllegalArgumentException(tr("No text")))
            if (text.length > MAX_CHARS) return@withContext Result.failure(IllegalArgumentException(tr("The text is too long")))
            val order = when (keys.provider) {
                AiProvider.AUTO -> listOf(AiTarget(AiProvider.NANO)) + llmOrder(keys) + AiTarget(AiProvider.LANGUAGETOOL)
                AiProvider.CUSTOM -> listOf(AiTarget(AiProvider.CUSTOM, keys.selectedCustom))
                else -> listOf(AiTarget(keys.provider))
            }
            var last: Throwable? = null
            var degradedFrom: AiTarget? = null
            for (p in order) {
                try {
                    val out = run(p, context, text, keys, lang)
                    if (degradedFrom != null && p.provider == AiProvider.LANGUAGETOOL) {
                        lastStatusNote = tr("Used LanguageTool (fallback)")
                    }
                    return@withContext Result.success(out to p)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // in “Auto” — on to the next service (a network, quota or server error with one does not hinder the others);
                    // with an explicit choice — show the reason
                    if (degradedFrom == null && p.provider != AiProvider.NANO) degradedFrom = p
                    last = if (e is Skip || e is IllegalStateException) e else IllegalStateException(e.message ?: e.javaClass.simpleName)
                    if (keys.provider != AiProvider.AUTO) break
                }
            }
            Result.failure(last ?: IllegalStateException(tr("Couldn't fix the text")))
        }

    private fun run(t: AiTarget, context: Context, text: String, keys: AiKeys, lang: String): String = when (val p = t.provider) {
        AiProvider.CUSTOM -> custom(t.custom ?: throw Skip(tr("Custom service not found")), text, SYSTEM)
        AiProvider.NANO -> nano(context, text, lang)
        AiProvider.GEMINI -> gemini(text, keys.gemini.trim().ifBlank { throw Skip(tr("{0} key is not set", "Gemini")) }, SYSTEM, keys.models.gemini.ifBlank { GEMINI_MODEL })
        AiProvider.CLAUDE -> claude(text, keys.claude.trim().ifBlank { throw Skip(tr("{0} key is not set", "Claude")) }, SYSTEM, keys.models.claude.ifBlank { CLAUDE_MODEL })
        AiProvider.OPENAI -> openAiCompatible(
            "https://api.openai.com/v1", keys.models.openai.ifBlank { OPENAI_MODEL }, text,
            keys.openai.trim().ifBlank { throw Skip(tr("{0} key is not set", "OpenAI")) }, "OpenAI"
        )
        AiProvider.GROQ -> openAiCompatible(
            "https://api.groq.com/openai/v1", keys.models.groq.ifBlank { GROQ_MODEL }, text,
            keys.groq.trim().ifBlank { throw Skip(tr("{0} key is not set", "Groq")) }, "Groq"
        )
        AiProvider.OPENROUTER -> openAiCompatible(
            "https://openrouter.ai/api/v1", keys.models.openrouter.ifBlank { OPENROUTER_MODEL }, text,
            keys.openrouter.trim().ifBlank { throw Skip(tr("{0} key is not set", "OpenRouter")) }, "OpenRouter"
        )
        AiProvider.LANGUAGETOOL -> languageTool(text, lang)
        AiProvider.AUTO -> throw IllegalStateException("auto")
    }

    // ------------------------------------------------------------------ Gemini Nano on the phone

    private val NANO_LANGS = mapOf(
        "en" to ProofreaderOptions.Language.ENGLISH, "ja" to ProofreaderOptions.Language.JAPANESE,
        "de" to ProofreaderOptions.Language.GERMAN, "fr" to ProofreaderOptions.Language.FRENCH,
        "it" to ProofreaderOptions.Language.ITALIAN, "es" to ProofreaderOptions.Language.SPANISH,
        "ko" to ProofreaderOptions.Language.KOREAN
    )

    @Volatile private var nanoClient: Proofreader? = null
    @Volatile private var nanoLang = -1
    /** Languages for which on-phone correction is unavailable: no 10-second waits for the check on every key press. */
    private val nanoUnavailable = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    /** The on-phone correction state (FeatureStatus) for the language, or null if the language is not supported. */
    suspend fun nanoStatus(context: Context, lang: String): Int? = withContext(Dispatchers.IO) {
        val l = NANO_LANGS[lang] ?: return@withContext null
        runCatching { proofreader(context, l).checkFeatureStatus().get(10, TimeUnit.SECONDS) }.getOrNull()
    }

    private fun proofreader(context: Context, l: Int): Proofreader = synchronized(this) {
        nanoClient?.takeIf { nanoLang == l } ?: run {
            runCatching { nanoClient?.close() }
            Proofreading.getClient(
                ProofreaderOptions.builder(context.applicationContext)
                    .setInputType(ProofreaderOptions.InputType.KEYBOARD)
                    .setLanguage(l)
                    .build()
            ).also {
                nanoClient = it
                nanoLang = l
            }
        }
    }

    private fun nano(context: Context, text: String, lang: String): String {
        val l = NANO_LANGS[lang] ?: throw Skip(tr("On-phone correction doesn't support this language"))
        if (l in nanoUnavailable) throw Skip(tr("On-phone correction isn't available"))
        val pr = try {
            proofreader(context, l)
        } catch (e: Throwable) {
            nanoUnavailable += l
            throw Skip(tr("On-phone correction isn't available"))
        }
        val status = runCatching { pr.checkFeatureStatus().get(5, TimeUnit.SECONDS) }.getOrNull()
        if (status == null || status == FeatureStatus.UNAVAILABLE) {
            nanoUnavailable += l
            throw Skip(tr("On-phone correction isn't available"))
        }
        // the model is not downloaded yet — the first request will download it itself; we wait longer
        val wait = if (status == FeatureStatus.AVAILABLE) 30L else 180L
        val result = try {
            pr.runInference(ProofreadingRequest.builder(text).build()).get(wait, TimeUnit.SECONDS)
        } catch (e: Throwable) {
            throw Skip(tr("On-phone correction failed"))
        }
        val fixText = result.results.firstOrNull()?.text?.trim()?.takeIf { it.isNotEmpty() }
        if (fixText == null || fixText == text) {
            throw Skip(tr("On-phone correction produced no change"))
        }
        return fixText
    }

    // ------------------------------------------------------------------ Claude (Anthropic SDK)

    @Volatile private var claudeClient: AnthropicClient? = null
    @Volatile private var claudeKey = ""

    private fun claudeClient(key: String): AnthropicClient = synchronized(this) {
        // the keyboard cannot wait minutes: a short timeout and one retry
        claudeClient?.takeIf { claudeKey == key } ?: AnthropicOkHttpClient.builder().apiKey(key)
            .timeout(java.time.Duration.ofSeconds(30)).maxRetries(1).build().also {
                claudeClient = it
                claudeKey = key
            }
    }

    private fun claude(text: String, key: String, system: String = SYSTEM, model: String = CLAUDE_MODEL): String = try {
        fun params(effort: Boolean) = MessageCreateParams.builder()
            .model(model)
            .maxTokens(16000L)
            .system(system)
            .apply {
                // a simple edit: low effort — a faster answer (not every model accepts this parameter)
                if (effort) outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
            }
            .addUserMessage(text)
            .build()
        val msg = try {
            claudeClient(key).messages().create(params(true))
        } catch (e: com.anthropic.errors.BadRequestException) {
            // the model does not know the “effort” parameter — retry without it
            claudeClient(key).messages().create(params(false))
        }
        if (msg.stopReason().map { it.toString() }.orElse("") == "refusal") {
            throw IllegalStateException(tr("Claude declined to process this text"))
        }
        msg.content().mapNotNull { b -> b.text().map { it.text() }.orElse(null) }.joinToString("").trim()
            .ifEmpty { throw IllegalStateException(tr("Empty response")) }
    } catch (e: UnauthorizedException) {
        throw IllegalStateException(tr("Invalid {0} key", "Claude"))
    } catch (e: PermissionDeniedException) {
        throw IllegalStateException(tr("The {0} key lacks permission", "Claude"))
    } catch (e: RateLimitException) {
        throw IllegalStateException(tr("Too many requests — try again in a minute"))
    } catch (e: AnthropicServiceException) {
        throw IllegalStateException(tr("{0} error: {1}", "Claude", e.statusCode()) + (e.message?.let { " — " + it.take(160) } ?: ""))
    } catch (e: AnthropicIoException) {
        throw IllegalStateException(tr("Can't reach the server"))
    }

    // ------------------------------------------------------------------ Gemini API, OpenAI, Groq (HTTP)

    private fun post(url: String, body: JSONObject, headers: Map<String, String>, name: String, attempt: Int = 0): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 20000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)?.readLimited().orEmpty()
            // an explanation from the service itself — so the message shows the reason
            val detail = runCatching {
                JSONObject(raw).let { o -> o.optJSONObject("error")?.optString("message") ?: o.optString("message") }
            }.getOrNull().orEmpty().take(160)
            if (code in listOf(502, 503, 504) && attempt == 0) {
                conn.disconnect()
                return post(url, body, headers, name, attempt + 1)
            }
            when {
                code == 401 || code == 403 || (code == 400 && raw.contains("API_KEY_INVALID")) ->
                    throw IllegalStateException(tr("Invalid {0} key", name))
                code == 429 -> throw IllegalStateException(tr("Too many requests — try again in a minute"))
                code == 404 -> throw ModelNotFound(tr("{0} error: {1}", name, code) + if (detail.isNotEmpty()) " — $detail" else "")
                code !in 200..299 -> throw IllegalStateException(tr("{0} error: {1}", name, code) + if (detail.isNotEmpty()) " — $detail" else "")
            }
            return JSONObject(raw)
        } catch (e: java.io.IOException) {
            if (attempt == 0) {
                conn.disconnect()
                return post(url, body, headers, name, attempt + 1)
            }
            throw IllegalStateException(tr("Can't reach the server"))
        } finally {
            conn.disconnect()
        }
    }

    private fun gemini(text: String, key: String, system: String = SYSTEM, model: String = GEMINI_MODEL): String {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
        val root = post(
            "https://generativelanguage.googleapis.com/v1beta/models/${model.removePrefix("models/")}:generateContent",
            body, mapOf("x-goog-api-key" to key), "Gemini"
        )
        val parts = root.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: throw IllegalStateException(tr("Empty response"))
        return (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }.trim()
            .ifEmpty { throw IllegalStateException(tr("Empty response")) }
    }

    /**
     * OpenAI and everything that speaks its language (Groq): /chat/completions. If the model is missing (404) —
     * ask the service for the list of models available to the key, pick a suitable one and remember it.
     */
    private fun openAiCompatible(base: String, model: String, text: String, key: String, name: String, system: String = SYSTEM): String {
        val slot = "$base|$model"
        // no model given (own service) — take the first the service returns from /models
        val current = pickedModel[slot] ?: model.ifBlank {
            availableModel(base, key, name, preferred = emptyList())?.also { pickedModel[slot] = it }
                ?: throw IllegalStateException(tr("{0}: set a model", name))
        }
        return try {
            chat(base, current, text, key, name, system)
        } catch (e: ModelNotFound) {
            val other = availableModel(base, key, name, preferred = listOfNotNull(model.ifBlank { null })) ?: throw IllegalStateException(e.message)
            if (other == current) throw IllegalStateException(e.message)
            pickedModel[slot] = other
            try {
                chat(base, other, text, key, name, system)
            } catch (e2: ModelNotFound) {
                throw IllegalStateException(e2.message)
            }
        }
    }

    /** Models available to the key (GET /models): familiar ones first, then any text one. */
    private fun availableModel(base: String, key: String, name: String, preferred: List<String>): String? = runCatching {
        val conn = (URL("$base/models").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            if (key.isNotEmpty()) setRequestProperty("Authorization", "Bearer $key")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val data = JSONObject(conn.inputStream.readLimited()).optJSONArray("data") ?: return@runCatching null
            val ids = (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotBlank() } }
            // not chat models: speech recognition, text-to-speech, moderation, embeddings, images
            val chat = ids.filter { id ->
                listOf("whisper", "tts", "orpheus", "guard", "embed", "moderation", "dall-e", "image", "audio", "realtime", "transcribe", "search")
                    .none { id.contains(it, ignoreCase = true) }
            }
            val known = preferred + listOf(
                "openai/gpt-oss-120b", "llama-3.3-70b-versatile", "openai/gpt-oss-20b", "llama-3.1-8b-instant",
                "gpt-4.1-mini", "gpt-4o-mini", "gpt-5-mini", "gpt-4.1", "gpt-4o"
            )
            known.firstOrNull { it in chat } ?: chat.firstOrNull()
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun chat(base: String, model: String, text: String, key: String, name: String, system: String = SYSTEM): String {
        val body = JSONObject()
            .put("model", model)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", text))
            )
        val root = post("$base/chat/completions", body, if (key.isEmpty()) emptyMap() else mapOf("Authorization" to "Bearer $key"), name)
        // reasoning models (DeepSeek R1, Qwen in Ollama) send their chain of thought in <think>…</think> — it is not needed
        return root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
            ?.replace(THINK, "")?.trim()?.ifEmpty { null } ?: throw IllegalStateException(tr("Empty response"))
    }

    // ------------------------------------------------------------------ LanguageTool (free, not AI)

    private fun languageTool(text: String, lang: String): String {
        val l = when (lang) {
            "", "auto" -> "auto"
            "en" -> "en-GB"
            "de" -> "de-DE"
            "pt" -> "pt-BR"
            "ru" -> "ru-RU"
            "uk" -> "uk-UA"
            "pl" -> "pl-PL"
            else -> lang
        }
        return try {
            languageTool(text, l, retry = l != "auto")
        } catch (e: UnsupportedLanguage) {
            // LanguageTool does not know the keyboard's language — let it detect it itself
            languageTool(text, "auto", retry = false)
        }
    }

    private class UnsupportedLanguage : Exception()

    private fun languageTool(text: String, l: String, retry: Boolean): String {
        val conn = (URL("https://api.languagetool.org/v2/check").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 8000
            readTimeout = 12000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
        }
        val body = "text=" + URLEncoder.encode(text, "UTF-8") + "&language=" + URLEncoder.encode(l, "UTF-8")
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            if (code == 429) throw IllegalStateException(tr("Too many requests — try again in a minute"))
            if (code == 400 && retry) throw UnsupportedLanguage()
            if (code !in 200..299) throw IllegalStateException(tr("{0} error: {1}", "LanguageTool", code))
            val root = JSONObject(conn.inputStream.readLimited())
            val matches = root.optJSONArray("matches") ?: return text
            val fixes = (0 until matches.length()).mapNotNull { i ->
                val m = matches.getJSONObject(i)
                val rep = m.optJSONArray("replacements")?.optJSONObject(0)?.optString("value") ?: return@mapNotNull null
                Triple(m.optInt("offset"), m.optInt("length"), rep)
            }.sortedByDescending { it.first }
            val sb = StringBuilder(text)
            var lastStart = Int.MAX_VALUE
            for ((off, len, rep) in fixes) {
                // overlapping fixes are skipped
                if (off < 0 || off + len > sb.length || off + len > lastStart) continue
                sb.replace(off, off + len, rep)
                lastStart = off
            }
            return sb.toString()
        } catch (e: java.io.IOException) {
            throw IllegalStateException(tr("Can't reach the server"))
        } finally {
            conn.disconnect()
        }
    }
}
