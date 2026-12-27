package com.solarium.keyboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.ui.graphics.toArgb
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.Undefined
import java.net.HttpURLConnection
import java.net.URL
import org.mozilla.javascript.Context as Rhino

// ============================================================================
// 14. MODS: PLUGIN JAVASCRIPT SCRIPTS
// A plugin with a "script" field (or a .js file / .zip archive) gets its own JavaScript sandbox
// (ES6, no access to Java classes or files) and a kb object: keyboard events, text input and
// reading, custom buttons, panels, command keys, storage, network, timers, icons.
// Every call is time-limited — a hung script cannot freeze the keyboard.
// The full API is described in PLUGINS.md.
// ============================================================================

/** What scripts can ask of the keyboard service. Implemented by ComposeKeyboardService. */
interface ScriptBridge {
    fun scriptCommit(text: String)
    fun scriptDelete(before: Int, after: Int)
    fun scriptTextBefore(n: Int): String
    fun scriptTextAfter(n: Int): String
    fun scriptSelected(): String
    fun scriptSetSelection(start: Int, end: Int)
    fun scriptKey(name: String)
    fun scriptLanguage(): String
    fun scriptSetLanguage(id: String): Boolean
    fun scriptShift(): String
    fun scriptSetShift(state: String)
    fun scriptField(): Map<String, Any?>
    fun scriptOpenPanel(id: String)
    fun scriptStatus(text: String)
    fun scriptVibrate(ms: Int)
    fun scriptClipboard(): List<String>
    fun scriptCopy(text: String)
    /** pick — a custom handler for picking a suggestion (word, index); null — the suggestion is simply inserted. */
    fun scriptSuggestions(words: List<String>, pick: ((String, Int) -> Unit)? = null)
    fun scriptHide()
    fun scriptSetComposing(text: String) {}
    fun scriptFinishComposing() {}
    /** [start, end] of the selection in the field; empty — the field did not tell. */
    fun scriptCursor(): List<Int> = emptyList()
    fun scriptAllText(): String = ""
    fun scriptReplaceSelection(text: String) {}
    fun scriptReplaceAll(text: String) {}
    fun scriptSendKey(code: Int, meta: Int) {}
    fun scriptEditorAction(name: String) {}
    fun scriptCommitImage(bytes: ByteArray, mime: String): Boolean = false
    /** Open (true) or close the mod's input field. */
    fun scriptPrompt(open: Boolean) {}
}

@Immutable
data class ScriptButton(val pluginId: String, val id: String, val title: String, val icon: String, val toolbar: Boolean)

@Immutable
data class ScriptPanel(val pluginId: String, val id: String, val title: String, val icon: String)

/** A reference to a script function (a tap handler in a panel). */
@Stable
class ScriptCall internal constructor(
    val pluginId: String,
    internal val fn: PluginScriptFunction,
    internal val runtime: PluginScriptRuntime
)

/** Panel elements drawn by the script: render() returns an array of these objects. */
@Immutable
sealed interface UiNode {
    data class Text(
        val text: String, val size: Float, val bold: Boolean, val color: Int?, val center: Boolean,
        val align: String = "start", val maxLines: Int = Int.MAX_VALUE, val mono: Boolean = false, val italic: Boolean = false
    ) : UiNode
    data class Button(
        val text: String, val icon: String, val accent: Boolean, val wide: Boolean, val action: ScriptCall?, val value: Any?,
        val color: Int? = null, val textColor: Int? = null, val longAction: ScriptCall? = null, val disabled: Boolean = false
    ) : UiNode
    /** An input field: the keyboard types into it on tap (onChange fires per letter, onSubmit on ✓/Enter). */
    data class Input(
        val title: String, val hint: String, val value: String, val onSubmit: ScriptCall?, val onChange: ScriptCall?
    ) : UiNode
    data class Toggle(val text: String, val checked: Boolean, val action: ScriptCall?) : UiNode
    data class Slider(val text: String, val value: Float, val min: Float, val max: Float, val step: Float, val action: ScriptCall?) : UiNode
    /** value null — an endless "working" strip. */
    data class Progress(val value: Float?) : UiNode
    object Divider : UiNode
    data class Box(
        val children: List<UiNode>, val color: Int?, val radius: Float, val padding: Float, val border: Int?,
        val action: ScriptCall?, val value: Any?
    ) : UiNode
    data class Tabs(val items: List<GridItem>, val selected: Any?, val action: ScriptCall?) : UiNode
    /** A canvas: items like kb.overlay (coordinates from the canvas corner); onTap(x, y) on touch. */
    data class Canvas(val height: Float, val items: List<OverlayItem>, val action: ScriptCall?) : UiNode
    data class Scroll(val children: List<UiNode>, val horizontal: Boolean, val height: Float) : UiNode
    data class Row(val children: List<UiNode>) : UiNode
    data class Column(val children: List<UiNode>) : UiNode
    /** columns > 0 — exactly that many equal-width columns (the calculator does not "jump" at another dpi). */
    data class Grid(
        val items: List<GridItem>, val minWidth: Float, val height: Float, val action: ScriptCall?,
        val columns: Int = 0
    ) : UiNode
    data class Spacer(val size: Float) : UiNode
    data class Image(val src: String, val size: Float, val action: ScriptCall?, val value: Any?) : UiNode
    data class Error(val message: String) : UiNode
}

@Immutable
data class GridItem(val text: String, val icon: String, val value: Any?)

private class Mod(val plugin: KeyboardPlugin) {
    lateinit var runtime: PluginScriptRuntime
    val handlers = HashMap<String, MutableList<PluginScriptFunction>>()
    val commands = HashMap<String, PluginScriptFunction>()
    val buttons = LinkedHashMap<String, Pair<ScriptButton, PluginScriptFunction?>>()
    val panels = LinkedHashMap<String, Pair<ScriptPanel, PluginScriptFunction?>>()
    val timers = HashMap<Int, Runnable>()
    /** Timers that fired while the keyboard was hidden: they wait for it to be shown instead of keeping the process busy in the background. */
    val parked = ArrayList<Runnable>()
    var nextTimer = 1
    /** What the mod draws above the keyboard (kb.overlay). */
    var overlay: List<OverlayItem> = emptyList()
    /** What the mod draws under the keys, over the keyboard background (kb.background). */
    var background: List<OverlayItem> = emptyList()
    /** Layouts set on the fly (kb.setLayout). */
    val layouts = HashMap<String, List<KeyRow>>()
    /** How many times the mod overran its time budget: after three, its handlers are disabled until reload. */
    var timeouts = 0
    /** Consecutive runtime errors: after five, the mod is isolated and disabled so it cannot hang or drop input. */
    var consecutiveErrors = 0
    /** Timestamps of recent kb.http requests — at most 20 per minute. */
    val httpTimes = ArrayDeque<Long>()
    /** A skin set on the fly (kb.setSkin). */
    var skin: KeyboardSkin? = null
    /** Timestamps of recent kb.ai requests — at most 10 per minute. */
    val aiTimes = ArrayDeque<Long>()
    /** Sounds the mod is currently playing (kb.playAudio). */
    val players = HashMap<Int, ModVoice>()
    val accessAt = HashMap<String, Long>()
    var nextPlayer = 1
    /** The mod wants keyboard touches (kb.captureTouches): while active, typing is blocked. */
    var touches = false
    var panZoom = false
    /** Key effects (kb.keyEffects). */
    var keyFx: Map<String, KeyFx> = emptyMap()
    /** The mod is listening to the microphone (kb.audio.start). */
    var audio = false
    fun has(p: String) = p in plugin.permissions
}

object ScriptHost {
    internal var modScreen by mutableStateOf<ModScreen?>(null)
        private set
    private var screenOwner: Mod? = null
    private var screenActionOwner: Mod? = null
    @Volatile private var glAudioMods = emptySet<String>()

    internal fun glAudioLevel(plugin: String) = if (!privateMode && plugin in glAudioMods) ModAudio.level else 0f

    internal fun recentAccess(): List<PluginAccess> {
        if (!shown || privateMode) return emptyList()
        val now = SystemClock.uptimeMillis()
        return mods.values.filter { m -> !m.plugin.builtIn && m.plugin.permissions.any { it in sensitivePluginPermissions } }
            .map { m ->
                val live = m.accessAt.filterValues { now - it <= 4000L }.keys
                PluginAccess(m.plugin.name, live.isNotEmpty(), "microphone" in live, m.has("network"))
            }
    }

    fun closeModScreen() {
        val owner = screenOwner ?: return
        val screen = modScreen ?: return
        screenOwner = null
        modScreen = null
        owner.touches = false
        publishTouches()
        sendScreenEvent(owner, screen, false)
    }

    private fun sendScreenEvent(owner: Mod, screen: ModScreen, open: Boolean) {
        for (handler in owner.handlers["screen"]?.toList().orEmpty()) exec(owner, CALL_BUDGET_MS) {
            owner.runtime.call(handler, arrayOf(mapOf("open" to open, "mode" to if (screen.floating) "floating" else "fullscreen")))
        }
    }

    private inline fun withScreenAction(owner: Mod, block: () -> Unit) {
        val previous = screenActionOwner
        screenActionOwner = owner
        try {
            block()
        } finally {
            screenActionOwner = previous
        }
    }
    private val main = Handler(Looper.getMainLooper())
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO + BackgroundErrors)
    private var mods: Map<String, Mod> = emptyMap()
    private var appContext: Context? = null

    @Volatile var bridge: ScriptBridge? = null

    var buttons by mutableStateOf<List<ScriptButton>>(emptyList())
        private set
    var panels by mutableStateOf<List<ScriptPanel>>(emptyList())
        private set
    /** Incremented by kb.refresh() — script panels redraw. */
    var renderTick by mutableIntStateOf(0)
        private set
    /** Script log: console.log, errors and run times. */
    val logs = mutableStateMapOf<String, List<String>>()
    /** Everything the mods draw above the keyboard. */
    var overlayItems by mutableStateOf<List<OverlayItem>>(emptyList())
        private set
    /** Everything the mods draw under the keys. */
    var backgroundItems by mutableStateOf<List<OverlayItem>>(emptyList())
        private set
    /** There are "frame" subscribers — the keyboard sends animation frames. */
    var wantsFrames by mutableStateOf(false)
        private set
    /** Layouts from kb.setLayout: take priority over layouts from plugin manifests. */
    var layoutOverrides by mutableStateOf<Map<String, List<KeyRow>>>(emptyMap())
        private set
    /** A skin from kb.setSkin: takes priority over the one chosen in settings. */
    var skinOverride by mutableStateOf<KeyboardSkin?>(null)
        private set
    /**
     * A password field or incognito mode: events carrying typed text and the clipboard (key, word, suggest, press,
     * start, clipboard) do not reach the mods — even with the read_text permission.
     */
    @Volatile var privateMode = false
        set(value) {
            if (field == value) return
            field = value
            main.post {
                if (privateMode) {
                    closeModScreen()
                    releaseTouches()
                }
                syncDevices()
            }
        }

    /** Voice input is open: it needs the microphone, and the mods do not take it. */
    var voiceBusy = false
        set(value) {
            if (field == value) return
            field = value
            syncDevices()
        }

    // --- the mod's input field (kb.prompt, the input element)
    private class Prompt(val m: Mod, val onSubmit: PluginScriptFunction?, val onChange: PluginScriptFunction?, val call: ScriptCall?, val change: ScriptCall?)
    private var prompt: Prompt? = null
    var promptTitle by mutableStateOf("")
        private set
    var promptHint by mutableStateOf("")
        private set
    var promptText by mutableStateOf("")
        private set

    /** A mod is intercepting keyboard touches (kb.captureTouches) — the mod's layer catches them instead of the keys. */
    var touchCapture by mutableStateOf(false)
        private set

    /** Promise wrappers over callback-based functions: kb.fetch(url).then(...). */
    private val PRELUDE = """
        (function () {
          var storage = kb.storage;
          var read = storage.get, write = storage.set;
          var parse = JSON.parse, stringify = JSON.stringify;
          storage.get = function (key, fallback) {
            var raw = read(key);
            return raw === null ? fallback : parse(raw);
          };
          storage.set = function (key, value) { write(key, stringify(value)); };
          function later(fn) { return new Promise(fn); }
          function done(res, rej) { return function (e, r) { if (e) rej(new Error(e)); else res(r); }; }
          kb.fetch = function (url, o) {
            var q = {}; o = o || {};
            for (var k in o) q[k] = o[k];
            q.url = url;
            return later(function (res, rej) { kb.http(q, done(res, rej)); });
          };
          kb.ask = function (prompt, text) { return later(function (res, rej) { kb.ai({ prompt: prompt, text: text || "" }, done(res, rej)); }); };
          kb.translateAsync = function (text, to) { return later(function (res, rej) { kb.translate(text, to, done(res, rej)); }); };
          kb.sleep = function (ms) { return later(function (res) { setTimeout(res, ms || 0); }); };
          kb.input = function (o) { return later(function (res) { kb.prompt(o || {}, res); }); };
        })();
    """.trimIndent()

    private const val CALL_BUDGET_MS = 300L
    private const val LOAD_BUDGET_MS = 2000L
    private const val MAX_TIMERS = 64
    /** Events that expose typed text or the clipboard reach only plugins with the permission. */
    private val EVENT_PERMS = mapOf(
        "key" to "read_text", "word" to "read_text", "suggest" to "read_text", "start" to "read_text", "press" to "read_text",
        "selection" to "read_text", "pick" to "read_text", "voice" to "read_text", "autocorrect" to "read_text", "glide" to "read_text",
        "typing" to "read_text", "shake" to "sensors",
        // the finger's coordinates on the keyboard are the text being typed
        "pointer" to "read_text",
        "clipboard" to "clipboard",
        "tilt" to "sensors", "gyro" to "sensors", "audio" to "microphone", "app" to "app_info", "media" to "media"
    )

    fun log(pluginId: String, line: String) {
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        logs[pluginId] = ((logs[pluginId] ?: emptyList()) + "$t  $line").takeLast(80)
    }

    private fun describe(t: Throwable): String = when (t) {
        is RhinoException -> "${t.details()} (line ${t.lineNumber()})"
        is ScriptTimeout -> t.message.orEmpty()
        else -> t.message ?: t.javaClass.simpleName
    }

    private fun disableMod(m: Mod, reason: String) {
        m.handlers.clear()
        m.timers.values.forEach(main::removeCallbacks)
        m.timers.clear()
        m.parked.clear()
        if (m.touches) {
            m.touches = false
            touchCapture = mods.values.any { it.touches }
        }
        log(m.plugin.id, "⏸ $reason")
    }

    private fun <T> exec(m: Mod, budgetMs: Long, block: () -> T): Result<T> {
        return try {
            val res = m.runtime.execute(budgetMs, block)
            m.consecutiveErrors = 0
            Result.success(res)
        } catch (t: Throwable) {
            log(m.plugin.id, "✕ " + describe(t))
            // Isolate misbehaving mods so they cannot freeze typing, drop input, or lock touchCapture
            if (t is ScriptTimeout && ++m.timeouts >= 3 && m.handlers.isNotEmpty()) {
                disableMod(m, tr("the mod was slowing the keyboard down and is disabled until restart"))
            } else if (++m.consecutiveErrors >= 5 && m.handlers.isNotEmpty()) {
                disableMod(m, tr("the mod threw repeated errors and is disabled until restart"))
            }
            Result.failure(t)
        }
    }

    // ------------------------------------------------------------------ loading

    /** The first mod load waits for the keyboard to appear: starting JavaScript must not delay the first frame. */
    private var firstLoad = true
    /** The first script run is deferred: this holds the freshest list of mods by then. */
    private var deferred: Pair<Context, List<KeyboardPlugin>>? = null

    fun reload(context: Context, plugins: List<KeyboardPlugin>) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { reload(context, plugins) }
            return
        }
        if (deferred != null) {
            deferred = context to plugins
            return
        }
        if (firstLoad && plugins.any { it.script != null }) {
            firstLoad = false
            deferred = context to plugins
            // mod scripts start when the main thread is idle — not during the first key presses
            main.postDelayed({
                Looper.myQueue().addIdleHandler {
                    val d = deferred
                    deferred = null
                    if (d != null) reload(d.first, d.second)
                    false
                }
            }, 1200L)
            return
        }
        firstLoad = false
        appContext = context.applicationContext
        closeModScreen()
        mods.values.forEach(::stop)
        mods = emptyMap()
        if (prompt != null) {
            prompt = null
            bridge?.scriptPrompt(false)
        }
        touchCapture = false
        ModFx.reset()
        OverlayGroups.clear()
        ScriptView.reset()
        val prelude = PRELUDE + "\n" + context.assets.open("kb/prelude-extra.js").bufferedReader().use { it.readText() }
        val next = LinkedHashMap<String, Mod>()
        for (p in plugins) {
            val src = p.script ?: continue
            val m = Mod(p)
            val started = SystemClock.uptimeMillis()
            val runtime = runCatching {
                when (p.scriptEngine) {
                    PluginScriptEngine.RHINO -> RhinoPluginRuntime()
                    PluginScriptEngine.QUICKJS -> QuickJsPluginRuntime(context.assets)
                }
            }.onFailure { log(p.id, "✕ " + describe(it)) }.getOrNull() ?: continue
            m.runtime = runtime
            exec(m, LOAD_BUDGET_MS) {
                runtime.load(bindings(m), prelude, src, p.id + ".js")
            }.onSuccess {
                next[p.id] = m
                log(p.id, "✓ " + tr("loaded in {0} ms", SystemClock.uptimeMillis() - started))
            }.onFailure { stop(m) }
        }
        mods = next
        lastApp = ""
        publish()
        if (shown) {
            bridge?.let { b -> if (has("start")) emit("start", b.scriptField()) }
            emit("show")
        }
        renderTick++
    }

    private fun stop(m: Mod) {
        m.timers.values.forEach(main::removeCallbacks)
        m.timers.clear()
        m.parked.clear()
        m.players.values.forEach { it.stop() }
        m.players.clear()
        m.runtime.close()
    }

    private fun publish() {
        buttons = mods.values.flatMap { m -> m.buttons.values.map { it.first } }
        panels = mods.values.flatMap { m -> m.panels.values.map { it.first } }
        publishOverlay()
        wantsFrames = mods.values.any { it.handlers["frame"]?.isNotEmpty() == true }
        val lay = HashMap<String, List<KeyRow>>()
        for (m in mods.values) for ((k, v) in m.layouts) lay.putIfAbsent(k, v)
        if (lay != layoutOverrides) layoutOverrides = lay
        val skin = mods.values.firstNotNullOfOrNull { it.skin }
        if (skin !== skinOverride) skinOverride = skin
        publishKeyFx()
        syncDevices()
    }

    private fun publishKeyFx() {
        val fx = HashMap<String, KeyFx>()
        for (m in mods.values) fx.putAll(m.keyFx)
        ModFx.updateKeyFx(fx)
    }

    private fun listens(event: String): Boolean {
        val perm = EVENT_PERMS[event]
        return mods.values.any { m -> m.handlers[event]?.isNotEmpty() == true && (perm == null || m.has(perm)) }
    }

    fun setDynamicShadows(enabled: Boolean) {
        if (ModSensors.updateShadowSetting(enabled)) syncDevices()
    }

    fun refreshMediaAccess() {
        main.post { syncDevices() }
    }

    fun mediaChanged(state: Map<String, Any>) {
        if (shown && !privateMode) emit("media", state)
    }

    /** Sensors, the microphone and finger tracking: only while the keyboard is on screen and someone needs them. */
    private fun syncDevices() {
        val ctx = appContext ?: return
        if (!shown) ModFx.clearPointers()
        val usable = shown && !privateMode
        val glLayers = (overlayItems + backgroundItems).filterIsInstance<OverlayItem.GlSurface>()
        val glTilt = usable && glLayers.any { it.sensors && "iTilt" in it.frag }
        val nativeTilt = ModSensors.dynamicShadows || ModFx.usesTilt() || ModFx.shaderItems || ModFx.post != null || glTilt
        ModSensors.sync(ctx, shown && nativeTilt || usable && listens("tilt"), usable && listens("gyro"), usable && listens("shake"))
        ModAudio.sync(ctx, usable && !voiceBusy && mods.values.any { it.audio && it.has("microphone") })
        glAudioMods = if (usable && !voiceBusy) glLayers.mapNotNull { layer ->
            mods[layer.pluginId]?.takeIf { it.audio && it.has("microphone") }?.plugin?.id
        }.toSet() else emptySet()
        MediaBridge.sync(ctx, usable && mods.values.any {
            it.has("media") && it.handlers["media"]?.isNotEmpty() == true && MediaBridge.isGranted(ctx, it.plugin.id)
        })
        ModFx.usesPointer(usable && (listens("pointer") || glLayers.any { "iTouch" in it.frag }))
    }

    private fun parseItems(m: Mod, raw: Any?): List<OverlayItem> {
        val list = raw as? List<*> ?: listOfNotNull(raw)
        return list.take(4000).mapNotNull { v ->
            val item = OverlayItem.parse(v)
            if (item is OverlayItem.GlSurface) {
                val layer = item.copy(pluginId = m.plugin.id, sensors = m.has("sensors"))
                layer.liveKey?.let(GlSupport::dropLive)
                appContext?.let { ctx ->
                    for (texture in layer.textures) {
                        if (!texture.isEmpty && !texture.src.startsWith("data:") &&
                            !GlTextureFiles.register(ctx, m.plugin, texture.src)) {
                            log(m.plugin.id, "✕ gl: missing texture ${texture.name}")
                        }
                    }
                }
                layer
            } else if (item is OverlayItem.Group) item.copy(pluginId = m.plugin.id)
            else item ?: null.also {
                val o = v as? Map<*, *>
                if (o?.get("type") == "shader") {
                    val src = o["src"]?.toString().orEmpty()
                    log(m.plugin.id, "✕ shader: " + (ModShaders.error(src) ?: tr("requires Android 13 or newer")))
                }
            }
        }
    }

    private var lastPointerEvent = 0L

    /** A finger on the keyboard: moves at most 60 times per second; down and up are always delivered. */
    fun pointerEvent(type: String, x: Float, y: Float, id: Int) {
        if (!has("pointer")) return
        val now = SystemClock.uptimeMillis()
        if (type == "move" && now - lastPointerEvent < 16L) return
        lastPointerEvent = now
        emit("pointer", mapOf("type" to type, "x" to x, "y" to y, "pointer" to id))
    }

    private var lastApp = ""

    /** Another app's field came into focus: an "app" event with its name and icon colour. */
    fun appChanged(pkg: String) {
        if (pkg == lastApp || pkg.isEmpty()) return
        lastApp = pkg
        if (!has("app") || privateMode) return
        val ctx = appContext ?: return
        io.launch {
            val info = appInfoOf(ctx, pkg)
            withContext(Dispatchers.Main) { if (lastApp == pkg) emit("app", info) }
        }
    }

    private fun appInfoOf(ctx: Context, pkg: String): Map<String, Any?> =
        mapOf("package" to pkg, "name" to ModApps.label(ctx, pkg), "color" to ModApps.color(ctx, pkg))

    private fun publishOverlay() {
        val items = mods.values.flatMap { it.overlay }
        if (items.isNotEmpty() || overlayItems.isNotEmpty()) overlayItems = items
        val back = mods.values.flatMap { it.background }
        if (back.isNotEmpty() || backgroundItems.isNotEmpty()) backgroundItems = back
        val shaders = items.any { it is OverlayItem.Shader } || back.any { it is OverlayItem.Shader }
        if (shaders != ModFx.shaderItems || items.any { it is OverlayItem.GlSurface } || back.any { it is OverlayItem.GlSurface } || glAudioMods.isNotEmpty()) {
            ModFx.shaderItems = shaders
            syncDevices()
        }
    }

    /** The keyboard is on screen. While hidden, mod timers pause: otherwise a mod with setInterval would wake the process every tick. */
    @Volatile var visible = true
        private set

    /** The keyboard window is really shown. Mods also load from the settings app: the microphone and sensors must not switch on there. */
    @Volatile private var shown = false

    fun setVisible(v: Boolean) {
        if (shown != v) {
            shown = v
            if (!v) closeModScreen()
            syncDevices()
        }
        if (visible == v) return
        visible = v
        if (!v) return
        for (m in mods.values) {
            val waiting = m.parked.toList()
            m.parked.clear()
            for (r in waiting) if (m.timers.containsValue(r)) main.post(r)
        }
    }

    /** An animation frame for "frame" subscribers: dt is the milliseconds since the previous frame. */
    fun frame(dt: Long) {
        emit("frame", dt.toDouble())
    }

    // ------------------------------------------------------------------ events

    fun has(event: String): Boolean = mods.values.any { it.handlers[event]?.isNotEmpty() == true }

    /** Invokes the event's handlers in all mods. Results (already in Kotlin form) come back in order. */
    /** Events whose handlers are currently running: kb.enter() inside "enter" will not trigger "enter" again. */
    private val running = HashSet<String>()

    fun emit(event: String, vararg args: Any?): List<Any?> {
        if (!has(event) || !running.add(event)) return emptyList()
        val out = ArrayList<Any?>()
        try {
            for (m in mods.values.toList()) {
                val hs = m.handlers[event] ?: continue
                val perm = EVENT_PERMS[event]
                if (perm != null && (privateMode || !m.has(perm))) continue
                if (event == "media" && appContext?.let {
                    MediaBridge.hasAccess(it) && MediaBridge.isGranted(it, m.plugin.id)
                } != true) continue
                if (perm != null && perm in sensitivePluginPermissions && hs.isNotEmpty()) m.accessAt[perm] = SystemClock.uptimeMillis()
                for (h in hs.toList()) {
                    exec(m, CALL_BUDGET_MS) {
                        fromJs(m.runtime.call(h, args, readResult = true))
                    }.onSuccess { out += it }
                }
            }
        } finally {
            running.remove(event)
        }
        return out
    }

    /** "key": a handler may return a string (type it instead of the letter) or false (cancel the keypress). */
    fun filterKey(text: String): String? {
        val results = emit("key", mapOf("text" to text))
        var cur: String? = text
        for (r in results) {
            if (r == false) return null
            if (r is String) cur = r
        }
        return cur
    }

    /** true — some handler returned false (cancel the default action). */
    fun cancelled(event: String, vararg args: Any?): Boolean = emit(event, *args).any { it == false }

    fun suggestions(word: String, previous: String): List<String> =
        emit("suggest", mapOf("word" to word, "previous" to previous))
            .flatMap { r -> (r as? List<*>)?.mapNotNull { it?.toString()?.takeIf(String::isNotBlank) } ?: emptyList() }
            .distinct()

    fun runButton(pluginId: String, id: String) {
        val m = mods[pluginId] ?: return
        val fn = m.buttons[id]?.second ?: return
        withScreenAction(m) { exec(m, CALL_BUDGET_MS) { m.runtime.call(fn, emptyArray()) } }
    }

    /** A layout key with an "action": "pluginId/command". */
    fun runCommand(spec: String): Boolean {
        val m = mods[spec.substringBefore('/')] ?: return false
        val fn = m.commands[spec.substringAfter('/')] ?: return false
        withScreenAction(m) { exec(m, CALL_BUDGET_MS) { m.runtime.call(fn, emptyArray()) } }
        return true
    }

    fun invoke(call: ScriptCall, vararg args: Any?) {
        val m = mods[call.pluginId]?.takeIf { it.runtime === call.runtime } ?: return
        withScreenAction(m) {
            exec(m, CALL_BUDGET_MS) { m.runtime.call(call.fn, args) }
        }
    }

    fun render(panel: ScriptPanel): List<UiNode> {
        val m = mods[panel.pluginId] ?: return listOf(UiNode.Error("The plugin is disabled"))
        val fn = m.panels[panel.id]?.second ?: return emptyList()
        return exec(m, CALL_BUDGET_MS) { parseNodes(m, m.runtime.call(fn, emptyArray(), readResult = true)) }
            .getOrElse { listOf(UiNode.Error(describe(it))) }
    }

    // ------------------------------------------------------------------ the mod's input field

    private fun openPrompt(p: Prompt, title: String, hint: String, value: String) {
        prompt = p
        promptTitle = title
        promptHint = hint
        promptText = value
        bridge?.scriptPrompt(true)
    }

    /** The input field from a mod panel's input element. */
    fun openInput(node: UiNode.Input) {
        val m = mods[node.onSubmit?.pluginId ?: node.onChange?.pluginId ?: return] ?: return
        openPrompt(Prompt(m, null, null, node.onSubmit, node.onChange), node.title, node.hint, node.value)
    }

    /** The keyboard changed the text in the mod's field. */
    fun promptChanged(text: String) {
        promptText = text
        val p = prompt ?: return
        p.change?.let { invoke(it, text) }
        p.onChange?.let { fn -> exec(p.m, CALL_BUDGET_MS) { p.m.runtime.call(fn, arrayOf(text)) } }
    }

    /** ✓ or Enter. true — the handler immediately opened the next field. */
    fun promptSubmit(): Boolean {
        val p = prompt ?: return false
        prompt = null
        val text = promptText
        p.call?.let { invoke(it, text) }
        p.onSubmit?.let { fn -> exec(p.m, CALL_BUDGET_MS) { p.m.runtime.call(fn, arrayOf(text)) } }
        renderTick++
        return prompt != null
    }

    /** The field was closed without submitting: kb.prompt receives null. */
    fun promptClosed(): Boolean {
        val p = prompt ?: return false
        prompt = null
        p.onSubmit?.let { fn -> exec(p.m, CALL_BUDGET_MS) { p.m.runtime.call(fn, arrayOf(null)) } }
        return prompt != null
    }

    /** The user changed a mod setting on its card: an "option" event to that mod. */
    fun optionChanged(pluginId: String, id: String, value: Any?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { optionChanged(pluginId, id, value) }
            return
        }
        val m = mods[pluginId] ?: return
        val hs = m.handlers["option"] ?: return
        for (h in hs.toList()) exec(m, CALL_BUDGET_MS) {
            m.runtime.call(h, arrayOf(mapOf("id" to id, "value" to value)))
        }
        renderTick++
    }

    // ------------------------------------------------------------------ touches, device, messages

    /** A touch on a mod's layer (dp from the keyboard's corner); type is down, move, up. */
    fun touch(type: String, x: Float, y: Float, pointer: Int) {
        if (privateMode) return
        for (m in mods.values) {
            if (!m.touches || (screenOwner != null && screenOwner !== m)) continue
            val hs = m.handlers["touch"] ?: continue
            for (h in hs.toList()) exec(m, CALL_BUDGET_MS) {
                m.runtime.call(h, arrayOf(mapOf("type" to type, "x" to x, "y" to y, "pointer" to pointer)))
            }
        }
    }

    private fun publishTouches() {
        touchCapture = !privateMode && mods.values.any { it.touches && (screenOwner == null || screenOwner === it) }
        ScriptView.enabled = touchCapture && mods.values.any { it.touches && it.panZoom && (screenOwner == null || screenOwner === it) }
    }

    private var lastViewEvent = 0L
    internal fun viewChanged(ended: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (privateMode || (!ended && now - lastViewEvent < 100L)) return
        lastViewEvent = now
        for (owner in mods.values) {
            if (!owner.touches || !owner.panZoom || (screenOwner != null && screenOwner !== owner)) continue
            for (handler in owner.handlers["view"]?.toList().orEmpty()) exec(owner, CALL_BUDGET_MS) {
                owner.runtime.call(handler, arrayOf(ScriptView.toMap()))
            }
        }
    }

    /** The ✕ button above the keyboard: release touch capture from all mods (they receive a touch with type "cancel"). */
    fun releaseTouches() {
        val held = mods.values.filter { it.touches }
        held.forEach { it.touches = false }
        publishTouches()
        for (m in held) {
            val hs = m.handlers["touch"] ?: continue
            for (h in hs.toList()) exec(m, CALL_BUDGET_MS) {
                m.runtime.call(h, arrayOf(mapOf("type" to "cancel", "x" to 0, "y" to 0, "pointer" to 0)))
            }
        }
    }

    /** What a mod can learn about the device and screen — no personal data. */
    fun device(): Map<String, Any?> {
        val ctx = appContext ?: return emptyMap()
        val cfg = ctx.resources.configuration
        val bat = runCatching { ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager }.getOrNull()
        return mapOf(
            "sdk" to android.os.Build.VERSION.SDK_INT,
            "android" to android.os.Build.VERSION.RELEASE,
            "manufacturer" to android.os.Build.MANUFACTURER,
            "model" to android.os.Build.MODEL,
            "dark" to ((cfg.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES),
            "landscape" to (cfg.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE),
            "screenWidth" to cfg.screenWidthDp,
            "screenHeight" to cfg.screenHeightDp,
            "locale" to cfg.locales[0].toLanguageTag(),
            "battery" to bat?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY),
            "charging" to (bat?.isCharging ?: false),
            "powerSave" to PowerState.saver,
            "appVersion" to runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull(),
            "time" to System.currentTimeMillis(),
            "timezone" to java.util.TimeZone.getDefault().id
        )
    }

    /** kb.broadcast: a "message" event in all mods except the sender. */
    private fun broadcast(from: Mod, name: String, data: Any?) {
        main.post {
            for (m in mods.values) {
                if (m === from) continue
                val hs = m.handlers["message"] ?: continue
                for (h in hs.toList()) exec(m, CALL_BUDGET_MS) {
                    m.runtime.call(h, arrayOf(mapOf("from" to from.plugin.id, "name" to name, "data" to data)))
                }
            }
        }
    }

    // ------------------------------------------------------------------ sound and voice

    private var tts: android.speech.tts.TextToSpeech? = null
    private var ttsReady = false
    private val pendingSpeech = ArrayList<Triple<String, String, Pair<Float, Float>>>()
    private var activeTones = 0

    private fun speak(ctx: Context, text: String, lang: String, rate: Float, pitch: Float) {
        if (tts == null) {
            tts = android.speech.tts.TextToSpeech(ctx) { status ->
                main.post {
                    ttsReady = status == android.speech.tts.TextToSpeech.SUCCESS
                    if (ttsReady) pendingSpeech.forEach { (tx, l, rp) -> speakNow(tx, l, rp.first, rp.second) }
                    pendingSpeech.clear()
                }
            }
        }
        if (!ttsReady) {
            if (pendingSpeech.size < 20) pendingSpeech += Triple(text, lang, rate to pitch)
            return
        }
        speakNow(text, lang, rate, pitch)
    }

    private fun speakNow(text: String, lang: String, rate: Float, pitch: Float) {
        val t = tts ?: return
        if (lang.isNotEmpty()) runCatching { t.language = java.util.Locale.forLanguageTag(lang) }
        t.setSpeechRate(rate)
        t.setPitch(pitch)
        t.speak(text, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "mod-${SystemClock.uptimeMillis()}")
    }

    /** A synthesised tone: frequency (Hz), duration, volume 0..1, waveform. */
    private fun tone(freq: Double, ms: Int, volume: Float, wave: String) {
        if (activeTones >= 8) return
        activeTones++
        io.launch {
            try {
                val rate = 22050
                val n = (rate.toLong() * ms / 1000).toInt().coerceIn(1, rate * 5)
                val buf = ShortArray(n)
                val fadeIn = rate * 0.004
                val fadeOut = rate * 0.012
                for (i in 0 until n) {
                    val ph = (i * freq / rate) % 1.0
                    val v = when (wave) {
                        "square" -> if (ph < 0.5) 1.0 else -1.0
                        "saw" -> 2 * ph - 1
                        "triangle" -> 4 * kotlin.math.abs(ph - 0.5) - 1
                        "noise" -> Math.random() * 2 - 1
                        else -> kotlin.math.sin(2 * Math.PI * ph)
                    }
                    val env = minOf(1.0, i / fadeIn, (n - i) / fadeOut)
                    buf[i] = (v * env * volume * 0.6 * Short.MAX_VALUE).toInt().toShort()
                }
                val track = android.media.AudioTrack.Builder()
                    .setAudioAttributes(
                        android.media.AudioAttributes.Builder()
                            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                    )
                    .setAudioFormat(
                        android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build()
                    )
                    .setBufferSizeInBytes(n * 2)
                    .setTransferMode(android.media.AudioTrack.MODE_STATIC)
                    .build()
                try {
                    track.write(buf, 0, n)
                    track.play()
                    kotlinx.coroutines.delay(ms + 80L)
                } finally {
                    track.release()
                }
            } finally {
                withContext(Dispatchers.Main) { activeTones-- }
            }
        }
    }

    /** A sound from a data: URI or a mod archive file — into a temporary file and a MediaPlayer. */
    private fun playAudio(ctx: Context, m: Mod, src: String, options: Map<*, *>): Int {
        require(m.players.size < 8) { "playAudio: no more than 8 sounds at once" }
        val b64 = when {
            src.startsWith("data:") -> src.substringAfter(',')
            else -> m.plugin.files[src] ?: throw IllegalArgumentException("playAudio: no file “$src”")
        }
        val f = if (b64.startsWith(PluginArchive.PREFIX) && !src.startsWith("data:")) {
            requireNotNull(PluginArchive.file(ctx, m.plugin.id, b64)) { "playAudio: the archive file is unavailable" }
        } else {
            val bytes = requireNotNull(PluginArchive.bytes(ctx, m.plugin.id, b64, PluginArchive.MAX_INLINE))
            val dir = java.io.File(ctx.cacheDir, "mod_audio").apply { mkdirs() }
            val name = digest("SHA-256", b64)
            java.io.File(dir, "$name.bin").also {
                if (!it.exists() || it.length() != bytes.size.toLong()) it.writeBytes(bytes)
            }
        }
        val pid = m.nextPlayer++
        val player = ModVoice(f.absolutePath, options["loop"] == true, options["gapless"] == true) {
            m.players.remove(pid)
        }
        player.update(options)
        player.start()
        m.players[pid] = player
        return pid
    }

    private fun haptic(ctx: Context, kind: String, pattern: LongArray?) {
        runCatching {
            val vib = if (android.os.Build.VERSION.SDK_INT >= 31) {
                (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
            } else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as android.os.Vibrator)
            val effect = when {
                pattern != null -> android.os.VibrationEffect.createWaveform(pattern, -1)
                android.os.Build.VERSION.SDK_INT >= 29 -> android.os.VibrationEffect.createPredefined(
                    when (kind) {
                        "click" -> android.os.VibrationEffect.EFFECT_CLICK
                        "heavy" -> android.os.VibrationEffect.EFFECT_HEAVY_CLICK
                        "double" -> android.os.VibrationEffect.EFFECT_DOUBLE_CLICK
                        else -> android.os.VibrationEffect.EFFECT_TICK
                    }
                )
                else -> android.os.VibrationEffect.createOneShot(if (kind == "heavy") 40L else 15L, android.os.VibrationEffect.DEFAULT_AMPLITUDE)
            }
            vib.vibrate(effect)
        }
    }

    /** Mod files: a private folder, simple names only, at most 32 MB in total. */
    private fun modDir(ctx: Context, m: Mod): java.io.File =
        java.io.File(java.io.File(ctx.filesDir, "plugin_files"), m.plugin.id.replace(Regex("[^A-Za-z0-9._-]"), "_")).apply { mkdirs() }

    private fun modFile(ctx: Context, m: Mod, name: String): java.io.File {
        require(Regex("^[A-Za-z0-9._-]{1,100}$").matches(name) && name != "." && name != "..") {
            "files: file names use Latin letters, digits, . _ - (up to 100 characters)"
        }
        return java.io.File(modDir(ctx, m), name)
    }

    private fun checkQuota(ctx: Context, m: Mod, adding: Int, replacing: java.io.File) {
        val used = modDir(ctx, m).listFiles()?.filter { it != replacing }?.sumOf { it.length() } ?: 0L
        require(used + adding <= 32L * 1024 * 1024) { "files: a mod has at most 32 MB of files" }
    }

    private fun digest(algo: String, text: String): String =
        java.security.MessageDigest.getInstance(algo).digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /** A key by name for kb.sendKey: "a", "f5", "tab", "page_up", or a number — an Android key code. */
    private fun keyCodeOf(v: Any?): Int {
        if (v is Number) return v.toInt()
        val name = v?.toString()?.trim()?.lowercase().orEmpty()
        val alias = when (name) {
            "esc" -> "escape"
            "backspace" -> "del"
            "delete" -> "forward_del"
            "home" -> "move_home"
            "end" -> "move_end"
            "pageup" -> "page_up"
            "pagedown" -> "page_down"
            "return" -> "enter"
            " " -> "space"
            else -> name
        }
        val code = android.view.KeyEvent.keyCodeFromString("KEYCODE_" + alias.uppercase())
        require(code != android.view.KeyEvent.KEYCODE_UNKNOWN) { "sendKey: unknown key “$name”" }
        return code
    }

    // ------------------------------------------------------------------ JS ⇄ Kotlin conversions

    internal fun fromJs(v: Any?, depth: Int = 0): Any? = when {
        v == null || v is Undefined -> null
        v is CharSequence -> v.toString()
        v is Boolean -> v
        v is Number -> v.toDouble()
        v is org.mozilla.javascript.Function -> RhinoPluginFunction(v)
        v is PluginScriptFunction || v is Map<*, *> || v is List<*> -> v
        // deeper than 32 levels — almost certainly a self-referencing object
        depth > 32 -> null
        v is NativeArray -> (0 until minOf(v.length, 100_000L).toInt()).map { fromJs(v.get(it, v), depth + 1) }
        v is Scriptable -> v.ids.associate { id ->
            id.toString() to fromJs(if (id is Number) v.get(id.toInt(), v) else v.get(id.toString(), v), depth + 1)
        }
        else -> v.toString()
    }

    private fun str(a: Array<Any?>, i: Int, def: String = ""): String =
        a.getOrNull(i)?.takeIf { it !is Undefined && it != null }?.let { Rhino.toString(it) } ?: def

    private fun num(a: Array<Any?>, i: Int, def: Double): Double =
        a.getOrNull(i)?.takeIf { it !is Undefined && it != null }?.let { Rhino.toNumber(it) }?.takeIf { !it.isNaN() } ?: def

    private fun opts(a: Array<Any?>, i: Int): Map<String, Any?> = (fromJs(a.getOrNull(i)) as? Map<*, *>)
        ?.entries?.associate { it.key.toString() to it.value } ?: emptyMap()

    private fun need(m: Mod, perm: String) {
        if (!m.has(perm)) throw IllegalStateException("the \"$perm\" permission is required in the permissions field")
        if (shown && !privateMode && perm in sensitivePluginPermissions &&
            (perm != "media" || appContext?.let { MediaBridge.isGranted(it, m.plugin.id) && MediaBridge.hasAccess(it) } == true)) {
            m.accessAt[perm] = SystemClock.uptimeMillis()
        }
    }

    // ------------------------------------------------------------------ API kb.*

    private fun bindings(m: Mod): Map<String, Any?> {
        val globals = linkedMapOf<String, Any?>()
        val ctx = appContext!!
        val id = m.plugin.id
        fun def(obj: MutableMap<String, Any?>, name: String, body: (Array<Any?>) -> Any?) {
            obj[name] = ScriptBinding(name, body)
        }
        fun b() = bridge
        fun canUseMedia() = shown && !privateMode && MediaBridge.isGranted(ctx, id) && MediaBridge.hasAccess(ctx)

        val kb = linkedMapOf<String, Any?>("pluginId" to id, "apiVersion" to 4)
        def(kb, "screenOpen") { a ->
            need(m, "screen")
            val display = m.plugin.display ?: return@def false
            if (screenActionOwner !== m || !shown || privateMode || !ModScreenGrant.has(ctx, id)) return@def false
            val options = opts(a, 0)
            val panel = options["panel"]?.toString()?.let { m.panels[it]?.first }
            if (display == "floating" && (panel == null || KeyboardPrefs.current(ctx).floating)) return@def false
            fun dimension(name: String, fallback: Float, min: Float, max: Float) =
                (options[name] as? Number)?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(min, max) ?: fallback
            val screen = ModScreen(id, display, options["keys"] != false, panel,
                dimension("width", 320f, 160f, 600f), dimension("height", 340f, 120f, 700f),
                options["exit"]?.toString().orEmpty())
            main.post {
                if (shown && !privateMode && mods[id] === m && ModScreenGrant.has(ctx, id)) {
                    closeModScreen()
                    screenOwner = m
                    modScreen = screen
                    publishTouches()
                    sendScreenEvent(m, screen, true)
                }
            }
            true
        }
        def(kb, "screenClose") { _ -> main.post { if (screenOwner === m) closeModScreen() }; Unit }
        // --- registration
        def(kb, "on") { a ->
            val ev = str(a, 0)
            val fn = a.getOrNull(1).scriptFunction() ?: throw IllegalArgumentException("kb.on(event, function)")
            m.handlers.getOrPut(ev) { ArrayList() } += fn
            main.post { publish() }
            Unit
        }
        def(kb, "off") { a -> m.handlers.remove(str(a, 0)); main.post { publish() }; Unit }
        def(kb, "addButton") { a ->
            val o = opts(a, 0)
            val title = o["title"]?.toString() ?: throw IllegalArgumentException("addButton: title is required")
            val bid = o["id"]?.toString() ?: title
            m.buttons[bid] = ScriptButton(id, bid, title, o["icon"]?.toString() ?: "🔘", o["toolbar"] == true) to (o["onClick"].scriptFunction())
            main.post { publish() }
            bid
        }
        def(kb, "removeButton") { a -> m.buttons.remove(str(a, 0)); main.post { publish() }; Unit }
        def(kb, "addPanel") { a ->
            val o = opts(a, 0)
            val title = o["title"]?.toString() ?: throw IllegalArgumentException("addPanel: title is required")
            val pid = o["id"]?.toString() ?: title
            m.panels[pid] = ScriptPanel(id, pid, title, o["icon"]?.toString() ?: m.plugin.icon) to (o["render"].scriptFunction())
            main.post { publish() }
            pid
        }
        def(kb, "addCommand") { a ->
            val fn = a.getOrNull(1).scriptFunction() ?: throw IllegalArgumentException("kb.addCommand(name, function)")
            m.commands[str(a, 0)] = fn
            Unit
        }
        def(kb, "refresh") { _ -> main.post { renderTick++ }; Unit }

        // --- text
        def(kb, "commit") { a -> b()?.scriptCommit(str(a, 0)); Unit }
        def(kb, "insert") { a -> b()?.scriptCommit(str(a, 0)); Unit }
        def(kb, "deleteBefore") { a -> b()?.scriptDelete(num(a, 0, 1.0).toInt().coerceIn(0, 5_000), 0); Unit }
        def(kb, "deleteAfter") { a -> b()?.scriptDelete(0, num(a, 0, 1.0).toInt().coerceIn(0, 100_000)); Unit }
        def(kb, "replaceBefore") { a ->
            b()?.scriptDelete(num(a, 0, 0.0).toInt().coerceIn(0, 100_000), 0)
            b()?.scriptCommit(str(a, 1))
            Unit
        }
        def(kb, "textBefore") { a -> need(m, "read_text"); if (privateMode) "" else b()?.scriptTextBefore(num(a, 0, 200.0).toInt().coerceIn(0, 5_000)).orEmpty() }
        def(kb, "textAfter") { a -> need(m, "read_text"); if (privateMode) "" else b()?.scriptTextAfter(num(a, 0, 200.0).toInt().coerceIn(0, 5_000)).orEmpty() }
        def(kb, "selectedText") { _ -> need(m, "read_text"); b()?.scriptSelected().orEmpty() }
        def(kb, "currentWord") { _ ->
            need(m, "read_text")
            Regex("[\\p{L}\\p{M}\\p{N}'_-]+$").find(b()?.scriptTextBefore(64).orEmpty())?.value.orEmpty()
        }
        def(kb, "setSelection") { a -> b()?.scriptSetSelection(num(a, 0, 0.0).toInt(), num(a, 1, num(a, 0, 0.0)).toInt()); Unit }
        def(kb, "key") { a -> b()?.scriptKey(str(a, 0).lowercase()); Unit }
        def(kb, "enter") { _ -> b()?.scriptKey("enter"); Unit }

        // --- keyboard state
        def(kb, "language") { _ -> b()?.scriptLanguage() ?: "" }
        def(kb, "setLanguage") { a -> b()?.scriptSetLanguage(str(a, 0)) ?: false }
        def(kb, "languages") { _ -> Languages.enabled(KeyboardPrefs.current(ctx)).map { it.id } }
        def(kb, "shift") { _ -> b()?.scriptShift() ?: "off" }
        def(kb, "setShift") { a -> b()?.scriptSetShift(str(a, 0)); Unit }
        // the app and the field's hint reveal where the person is typing (a bank, a messenger) — only with read_text
        def(kb, "field") { _ ->
            val f = b()?.scriptField() ?: emptyMap<String, Any?>()
            if (m.has("read_text") && !privateMode) f else f - setOf("package", "hint")
        }
        def(kb, "openPanel") { a -> b()?.scriptOpenPanel(str(a, 0, "keyboard")); Unit }
        def(kb, "closePanel") { _ -> b()?.scriptOpenPanel("keyboard"); Unit }
        def(kb, "hide") { _ -> b()?.scriptHide(); Unit }
        def(kb, "status") { a -> b()?.scriptStatus(str(a, 0)); Unit }
        def(kb, "toast") { a -> Toast.makeText(ctx, str(a, 0), Toast.LENGTH_SHORT).show(); Unit }
        def(kb, "vibrate") { a -> b()?.scriptVibrate(num(a, 0, 20.0).toInt().coerceIn(1, 400)); Unit }

        // --- the layer above the keyboard, keys and animation
        def(kb, "overlay") { a ->
            m.overlay = parseItems(m, fromJs(a.getOrNull(0)))
            publishOverlay()
            Unit
        }
        def(kb, "clearOverlay") { _ -> m.overlay = emptyList(); publishOverlay(); Unit }
        def(kb, "defineGroup") { a ->
            val key = str(a, 0).take(64)
            if (key.isBlank()) return@def false
            OverlayGroups.put(id, key, parseItems(m, fromJs(a.getOrNull(1))).filterNot {
                it is OverlayItem.GlSurface || it is OverlayItem.Gl
            })
            true
        }
        def(kb, "removeGroup") { a -> OverlayGroups.remove(id, str(a, 0).take(64)) }
        def(kb, "view") { a ->
            val o = opts(a, 0)
            ScriptView.set((o["x"] as? Number)?.toFloat(), (o["y"] as? Number)?.toFloat(), (o["zoom"] as? Number)?.toFloat())
            ScriptView.toMap()
        }
        def(kb, "toWorld") { a ->
            mapOf("x" to (num(a, 0, 0.0) - ScriptView.panX) / ScriptView.zoom,
                "y" to (num(a, 1, 0.0) - ScriptView.panY) / ScriptView.zoom)
        }
        def(kb, "toScreen") { a ->
            mapOf("x" to num(a, 0, 0.0) * ScriptView.zoom + ScriptView.panX,
                "y" to num(a, 1, 0.0) * ScriptView.zoom + ScriptView.panY)
        }
        def(kb, "panZoom") { a ->
            m.panZoom = a.getOrNull(0) != false
            if (m.panZoom) {
                val options = opts(a, 0).ifEmpty { opts(a, 1) }
                fun limit(key: String, fallback: Float) =
                    (options[key] as? Number)?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(0.01f, 100f) ?: fallback
                ScriptView.minZoom = limit("min", 0.2f)
                ScriptView.maxZoom = limit("max", 8f).coerceAtLeast(ScriptView.minZoom)
                ScriptView.mode = if (options["mode"] == "any") "any" else "two"
                ScriptView.set(null, null, ScriptView.zoom)
            }
            publishTouches()
            Unit
        }
        // the same, but under the keys: background, waves, particles — the keys stay on top
        def(kb, "background") { a ->
            m.background = parseItems(m, fromJs(a.getOrNull(0)))
            publishOverlay()
            Unit
        }
        def(kb, "clearBackground") { _ -> m.background = emptyList(); publishOverlay(); Unit }
        // --- tilt and key effects, a shader for the whole keyboard
        def(kb, "keyEffects") { a ->
            val v = fromJs(a.getOrNull(0)) as? Map<*, *>
            m.keyFx = v?.entries?.take(200)?.mapNotNull { (k, x) -> (x as? Map<*, *>)?.let { k.toString() to KeyFx.parse(it) } }?.toMap() ?: emptyMap()
            publishKeyFx()
            Unit
        }
        def(kb, "keyboardEffect") { a ->
            ModFx.keyboardFx = (fromJs(a.getOrNull(0)) as? Map<*, *>)?.let { KeyFx.parse(it) }
            Unit
        }
        def(kb, "postEffect") { a ->
            val o = fromJs(a.getOrNull(0)) as? Map<*, *>
            if (o == null) {
                ModFx.post = null
                syncDevices()
                return@def true
            }
            val src = o["src"]?.toString().orEmpty()
            val prog = ModShaders.program(src)
            if (prog == null || !prog.hasContent) {
                log(id, "✕ postEffect: " + (ModShaders.error(src) ?: if (prog == null) tr("requires Android 13 or newer") else tr("the shader needs uniform shader content")))
                ModFx.post = null
                syncDevices()
                return@def false
            }
            ModFx.post = PostEffect(prog, (o["uniforms"] as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value } ?: emptyMap())
            syncDevices()
            true
        }
        def(kb, "shaderError") { a -> ModShaders.error(str(a, 0)) }
        def(kb, "glslError") { a -> PluginGl.error(str(a, 0)) }
        def(kb, "glError") { a -> GlSupport.error(str(a, 0)) ?: PluginGl.error(str(a, 0)) }
        def(kb, "glDebug") { a ->
            (a.getOrNull(0) == true).also { GlSupport.perfVisible.value = it }
        }
        def(kb, "glUniforms") { a ->
            val name = str(a, 0).take(64)
            val patch = fromJs(a.getOrNull(1)) as? Map<*, *> ?: return@def false
            if (name.isBlank() || (m.overlay + m.background).none { it is OverlayItem.GlSurface && it.id == name }) return@def false
            GlSupport.putUniforms(GlSupport.liveKey(id, name), patch.entries.take(64).associate { it.key.toString() to it.value })
            true
        }
        def(kb, "supports") { a ->
            when (str(a, 0)) {
                "gl", "batch", "groups", "panZoom", "glFeedback", "glInstancing", "glDebug", "glQuality", "glTextures", "imageSettings" -> true
                "screen" -> m.has("screen") && m.plugin.display != null
                "shader", "postEffect" -> ModShaders.supported
                "glsl", "mesh3d" -> true
                "labelBlur" -> android.os.Build.VERSION.SDK_INT >= 31
                "particles", "keyEffects", "pointer" -> true
                "sensors" -> ModSensors.available(ctx)
                "microphone" -> m.has("microphone") && ModAudio.hasPermission(ctx)
                "mediaInfo" -> m.has("media") && canUseMedia()
                else -> false
            }
        }

        val media = linkedMapOf<String, Any?>()
        def(media, "state") { _ -> need(m, "media"); if (canUseMedia()) MediaBridge.state(ctx) else MediaBridge.EMPTY }
        def(media, "art") { _ -> need(m, "media"); if (canUseMedia()) MediaBridge.art(ctx) else "" }
        for (command in listOf("play", "pause", "toggle", "next", "previous")) {
            def(media, command) { _ -> need(m, "media"); canUseMedia() && MediaBridge.control(ctx, command) }
        }
        def(media, "seek") { a ->
            need(m, "media")
            canUseMedia() && MediaBridge.control(ctx, "seek", num(a, 0, 0.0).toLong())
        }
        kb["media"] = media

        // --- particles: computed by the keyboard, not the script
        val particles = linkedMapOf<String, Any?>()
        fun sysKey(name: String) = "$id/$name"
        def(particles, "set") { a ->
            val name = str(a, 0, "default")
            require(ModFx.system(sysKey(name)) != null || ModFx.systemsOf("$id/") < 8) { "particles: no more than 8 systems per mod" }
            ModFx.setSystem(sysKey(name), ParticleConfig.parse(opts(a, 1)))
            syncDevices()
            Unit
        }
        def(particles, "emit") { a ->
            val sys = ModFx.system(sysKey(str(a, 0, "default"))) ?: throw IllegalArgumentException("particles.emit: call particles.set first")
            val o = opts(a, 1)
            fun f(k: String, def: Float) = (o[k] as? Number)?.toFloat() ?: def
            sys.emit(f("count", 10f).toInt(), f("x", 0f), f("y", 0f), f("w", 0f), f("h", 0f), f("speed", 0f), f("angle", 0f), f("spread", 360f))
            Unit
        }
        def(particles, "clear") { a -> ModFx.system(sysKey(str(a, 0, "default")))?.clear(); Unit }
        def(particles, "remove") { a -> ModFx.removeSystem(sysKey(str(a, 0, "default"))); syncDevices(); Unit }
        def(particles, "count") { a -> ModFx.system(sysKey(str(a, 0, "default")))?.count ?: 0 }
        kb["particles"] = particles

        // --- microphone: volume level and frequency bands only, not the audio itself
        val audio = linkedMapOf<String, Any?>()
        def(audio, "start") { _ ->
            need(m, "microphone")
            if (!ModAudio.hasPermission(ctx)) return@def false
            m.audio = true
            syncDevices()
            true
        }
        def(audio, "stop") { _ -> m.audio = false; syncDevices(); Unit }
        def(audio, "level") { _ -> if (m.audio && m.has("microphone") && !privateMode) ModAudio.level else 0f }
        kb["audio"] = audio

        def(kb, "tilt") { _ ->
            need(m, "sensors")
            if (privateMode) mapOf("x" to 0f, "y" to 0f, "z" to 0f)
            else mapOf("x" to ModSensors.tiltX, "y" to ModSensors.tiltY, "z" to ModSensors.tiltZ)
        }
        def(kb, "appInfo") { _ ->
            need(m, "app_info")
            val pkg = lastApp
            if (privateMode || pkg.isEmpty()) emptyMap<String, Any?>() else appInfoOf(ctx, pkg)
        }

        def(kb, "keyboardSize") { _ ->
            val sz = KeyboardGeometry.size()
            mapOf("width" to (sz?.width ?: 0f), "height" to (sz?.height ?: 0f))
        }
        def(kb, "keys") { _ ->
            KeyboardGeometry.visible().mapNotNull { (h, r) ->
                val name = KeyboardGeometry.nameOf(h)
                if (name.isEmpty()) null
                else mapOf(
                    "label" to name, "type" to h.key.type.name.lowercase(), "x" to r.left, "y" to r.top,
                    "w" to r.width, "h" to r.height, "cx" to r.center.x, "cy" to r.center.y
                )
            }
        }
        def(kb, "keyRect") { a ->
            val h = KeyboardGeometry.find(str(a, 0)) ?: return@def null
            val r = KeyboardGeometry.rectOf(h) ?: return@def null
            mapOf("x" to r.left, "y" to r.top, "w" to r.width, "h" to r.height, "cx" to r.center.x, "cy" to r.center.y)
        }
        def(kb, "pressKey") { a ->
            val h = KeyboardGeometry.find(str(a, 0)) ?: return@def false
            h.pulse()
            if (opts(a, 1)["type"] != false) {
                val k = h.key
                val text = when (k.type) {
                    KeyType.CHARACTER -> k.text(b()?.scriptShift().let { it != null && it != "off" })
                    KeyType.SPACE -> " "
                    else -> ""
                }
                KeyboardGeometry.actions?.commitKey(k, text)
            }
            true
        }
        def(kb, "colors") { _ ->
            val p = KeyboardGeometry.palette ?: return@def emptyMap<String, Any?>()
            fun hex(c: androidx.compose.ui.graphics.Color) = String.format("#%08X", c.toArgb())
            mapOf(
                "background" to hex(p.background), "key" to hex(p.letter), "keyText" to hex(p.onLetter),
                "func" to hex(p.func), "funcText" to hex(p.onFunc), "accent" to hex(p.accent), "accentText" to hex(p.onAccent)
            )
        }
        def(kb, "setLayout") { a ->
            val lid = str(a, 0)
            require(lid in PluginParser.LAYOUT_IDS || Regex("^[a-z]{2,3}([-_][a-z0-9]{2,8})?$").matches(lid)) { "setLayout: a language code, symbols or symbols2" }
            val rows = fromJs(a.getOrNull(1)) as? List<*>
            if (rows == null) m.layouts.remove(lid)
            else m.layouts[lid] = rows.take(8).mapNotNull { r ->
                (r as? List<*>)?.let { keys ->
                    KeyboardLayouts.parseRow(JSONArray(keys.map { x -> if (x is Map<*, *>) JSONObject(x) else x }), lid !in PluginParser.LAYOUT_IDS, id)
                }
            }.filter { it.keys.isNotEmpty() }
            publish()
            Unit
        }
        def(kb, "setSkin") { a ->
            val v = fromJs(a.getOrNull(0)) as? Map<*, *>
            m.skin = v?.let { SkinParser.parse(JSONObject(it)) }
            publish()
            Unit
        }

        // --- clipboard
        def(kb, "clipboard") { _ -> need(m, "clipboard"); b()?.scriptClipboard() ?: emptyList<String>() }
        // writing to the clipboard also requires permission: otherwise a mod could silently swap the copied text
        def(kb, "copy") { a -> need(m, "clipboard"); b()?.scriptCopy(str(a, 0).take(100_000)); Unit }

        // --- icons
        def(kb, "setIcon") { a -> IconStore.setPluginIcon(id, str(a, 0), str(a, 1)); Unit }
        def(kb, "resetIcon") { a -> IconStore.setPluginIcon(id, str(a, 0), ""); Unit }

        // --- files from the plugin archive
        def(kb, "asset") { a ->
            val path = str(a, 0)
            val stored = m.plugin.files[path] ?: return@def null
            val data = if (stored.startsWith(PluginArchive.PREFIX)) {
                val bytes = PluginArchive.bytes(ctx, id, stored, PluginArchive.MAX_INLINE) ?: return@def null
                android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            } else stored
            if (path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".webp") || path.endsWith(".gif")) {
                "data:image/${path.substringAfterLast('.')};base64,$data"
            } else String(android.util.Base64.decode(data, android.util.Base64.DEFAULT))
        }

        // --- plugin storage (survives a restart)
        val prefs = ctx.getSharedPreferences("plugin_storage_$id", Context.MODE_PRIVATE)
        val storage = linkedMapOf<String, Any?>()
        def(storage, "get") { a -> prefs.getString(str(a, 0), null) }
        def(storage, "set") { a ->
            val raw = str(a, 1, "undefined")
            require(raw.length < 256 * 1024) { "storage: the value is larger than 256 KB" }
            prefs.edit().putString(str(a, 0), raw).apply()
            Unit
        }
        def(storage, "remove") { a -> prefs.edit().remove(str(a, 0)).apply(); Unit }
        def(storage, "keys") { _ -> prefs.all.keys.toList() }
        def(storage, "clear") { _ -> prefs.edit().clear().apply(); Unit }
        kb["storage"] = storage
        val savePrefs = ctx.getSharedPreferences("plugin_saves", Context.MODE_PRIVATE)
        val savePrefix = "$id/"
        val saves = linkedMapOf<String, Any?>()
        val saveName = Regex("^(slot|hs)\\.[A-Za-z0-9_. -]{1,40}$")
        fun saveKey(args: Array<Any?>): String {
            val name = str(args, 0)
            require(saveName.matches(name)) { "Invalid save name" }
            return savePrefix + name
        }
        def(saves, "rawGet") { a -> savePrefs.getString(saveKey(a), null) }
        def(saves, "rawSet") { a ->
            val key = saveKey(a)
            val value = str(a, 1, "null")
            require(value.length <= 256 * 1024) { "Save is larger than 256 KB" }
            val other = savePrefs.all.filterKeys { it != key && it.startsWith(savePrefix) }
            require(other.size < 100 && other.values.sumOf { (it as? String)?.length ?: 0 } + value.length <= 8 * 1024 * 1024) {
                "Plugin save storage is full"
            }
            savePrefs.edit().putString(key, value).apply()
            Unit
        }
        def(saves, "rawRemove") { a -> savePrefs.edit().remove(saveKey(a)).apply(); Unit }
        def(saves, "rawKeys") { _ -> savePrefs.all.keys.filter { it.startsWith(savePrefix) }.map { it.removePrefix(savePrefix) } }
        kb["saves"] = saves

        // --- keyboard settings
        val settings = linkedMapOf<String, Any?>()
        def(settings, "get") { a -> KeyboardPrefs.prefs(ctx).all[str(a, 0)] }
        def(settings, "set") { a ->
            val v = fromJs(a.getOrNull(1)) ?: return@def false
            KeyboardPrefs.applyPluginSettings(ctx, mapOf(str(a, 0) to v)) > 0
        }
        kb["settings"] = settings

        // --- network
        def(kb, "http") { a ->
            need(m, "network")
            val o = opts(a, 0)
            val cb = a.getOrNull(1).scriptFunction()
            val url = o["url"]?.toString() ?: throw IllegalArgumentException("http: url is required")
            require(url.startsWith("https://")) { "http: only https addresses are allowed" }
            require(!isPrivateHost(url)) { "http: home-network and the phone's own addresses are unreachable" }
            val now = SystemClock.uptimeMillis()
            while (m.httpTimes.isNotEmpty() && now - m.httpTimes.first() > 60_000L) m.httpTimes.removeFirst()
            require(m.httpTimes.size < 60) { "http: no more than 60 requests per minute" }
            m.httpTimes.addLast(now)
            io.launch {
                val r = runCatching { httpCall(url, o) }
                withContext(Dispatchers.Main) {
                    if (cb == null || mods[id] !== m) return@withContext
                    exec(m, CALL_BUDGET_MS) {
                        r.fold(
                            onSuccess = { (code, body) ->
                                val b64 = o["responseType"] == "base64"
                                val res = linkedMapOf<String, Any?>(
                                    "status" to code, (if (b64) "base64" else "text") to body, "ok" to (code in 200..299)
                                )
                                if (!b64) res["json"] = ScriptJson(body)
                                m.runtime.call(cb, arrayOf(null, res))
                            },
                            onFailure = { e -> m.runtime.call(cb, arrayOf(e.message ?: "network error", null)) }
                        )
                    }
                }
            }
            Unit
        }
        def(kb, "translate") { a ->
            need(m, "network")
            val text = str(a, 0)
            val to = str(a, 1, "en")
            val cb = a.getOrNull(2).scriptFunction()
            io.launch {
                val r = Translator.translate(text, "auto", to)
                withContext(Dispatchers.Main) {
                    if (cb == null || mods[id] !== m) return@withContext
                    exec(m, CALL_BUDGET_MS) { m.runtime.call(cb, arrayOf(r.exceptionOrNull()?.message, r.getOrNull())) }
                }
            }
            Unit
        }

        // --- log
        val logFn: (Array<Any?>) -> Any? = { a -> log(id, a.joinToString(" ") { v -> if (v is Undefined) "undefined" else Rhino.toString(v) }); Unit }
        def(kb, "log", logFn)
        val console = linkedMapOf<String, Any?>()
        def(console, "log", logFn)
        def(console, "warn", logFn)
        def(console, "error", logFn)
        globals["console"] = console

        // --- timers
        fun timer(a: Array<Any?>, repeat: Boolean): Int {
            val fn = a.getOrNull(0).scriptFunction() ?: throw IllegalArgumentException("a function is required")
            require(m.timers.size < MAX_TIMERS) { "too many timers" }
            require(mods.values.sumOf { it.timers.size } < MAX_TIMERS * 2) { "too many timers across all mods combined" }
            val delay = num(a, 1, 0.0).toLong().coerceIn(if (repeat) 50L else 0L, 24 * 3600_000L)
            val tid = m.nextTimer++
            val r = object : Runnable {
                override fun run() {
                    if (mods[id] !== m) return
                    if (!visible) {
                        // the keyboard is hidden: do not run the mod and do not restart the timer — it resumes when shown
                        if (m.timers.containsKey(tid)) m.parked += this
                        return
                    }
                    if (!repeat) m.timers.remove(tid)
                    exec(m, CALL_BUDGET_MS) { m.runtime.call(fn, emptyArray()) }
                    if (repeat && m.timers.containsKey(tid)) main.postDelayed(this, delay)
                }
            }
            m.timers[tid] = r
            main.postDelayed(r, delay)
            return tid
        }
        val clear: (Array<Any?>) -> Any? = { a -> m.timers.remove(num(a, 0, -1.0).toInt())?.let(main::removeCallbacks); Unit }
        def(globals, "setTimeout") { a -> timer(a, false) }
        def(globals, "setInterval") { a -> timer(a, true) }
        def(globals, "clearTimeout", clear)
        def(globals, "clearInterval", clear)

        // ================================================================ API 3: everything else

        // --- the custom set: the "composing" word, cursor, all text, real keys
        def(kb, "setComposing") { a -> b()?.scriptSetComposing(str(a, 0).take(5_000)); Unit }
        def(kb, "finishComposing") { _ -> b()?.scriptFinishComposing(); Unit }
        def(kb, "cursor") { _ ->
            need(m, "read_text")
            val c = b()?.scriptCursor().orEmpty()
            if (c.size < 2 || privateMode) null else mapOf("start" to c[0], "end" to c[1])
        }
        def(kb, "allText") { _ -> need(m, "read_text"); if (privateMode) "" else b()?.scriptAllText().orEmpty() }
        def(kb, "replaceSelection") { a -> b()?.scriptReplaceSelection(str(a, 0).take(1_000_000)); Unit }
        def(kb, "replaceAll") { a -> b()?.scriptReplaceAll(str(a, 0).take(1_000_000)); Unit }
        def(kb, "sendKey") { a ->
            val o = opts(a, 1)
            var meta = 0
            if (o["ctrl"] == true) meta = meta or android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON
            if (o["alt"] == true) meta = meta or android.view.KeyEvent.META_ALT_ON or android.view.KeyEvent.META_ALT_LEFT_ON
            if (o["shift"] == true) meta = meta or android.view.KeyEvent.META_SHIFT_ON or android.view.KeyEvent.META_SHIFT_LEFT_ON
            if (o["meta"] == true) meta = meta or android.view.KeyEvent.META_META_ON or android.view.KeyEvent.META_META_LEFT_ON
            b()?.scriptSendKey(keyCodeOf(fromJs(a.getOrNull(0))), meta)
            Unit
        }
        def(kb, "editorAction") { a -> b()?.scriptEditorAction(str(a, 0, "done")); Unit }
        def(kb, "commitImage") { a ->
            val src = str(a, 0)
            val encoded = if (src.startsWith("data:")) src.substringAfter(',') else m.plugin.files[src]
                ?: throw IllegalArgumentException("commitImage: data:image/… or a file from the mod's archive")
            val mime = if (src.startsWith("data:")) src.substringAfter("data:").substringBefore(';').ifEmpty { "image/png" }
                else "image/${src.substringAfterLast('.', "png")}"
            val bytes = requireNotNull(PluginArchive.bytes(ctx, id, encoded, 16L * 1024 * 1024)) {
                "commitImage: the image is unavailable or larger than 16 MB"
            }
            b()?.scriptCommitImage(bytes, if (mime == "image/jpg") "image/jpeg" else mime) ?: false
        }
        // suggestions with a custom handler: this is how mods build their own input methods, menus and autocompletion
        def(kb, "setSuggestions") { a ->
            val words = (fromJs(a.getOrNull(0)) as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()
            val fn = a.getOrNull(1).scriptFunction()
            val pick: ((String, Int) -> Unit)? = fn?.let { f ->
                { w: String, i: Int ->
                    if (mods[id] === m) exec(m, CALL_BUDGET_MS) { m.runtime.call(f, arrayOf(w, i.toDouble())) }
                }
            }
            b()?.scriptSuggestions(words, pick)
            Unit
        }

        // --- the mod's input field: the keyboard types into it instead of the app
        def(kb, "prompt") { a ->
            val o = opts(a, 0)
            val fn = a.getOrNull(1).scriptFunction() ?: (o["onSubmit"].scriptFunction())
            openPrompt(
                Prompt(m, fn, o["onChange"].scriptFunction(), null, null),
                o["title"]?.toString().orEmpty(), o["hint"]?.toString().orEmpty(), o["value"]?.toString().orEmpty()
            )
            Unit
        }
        def(kb, "closePrompt") { _ ->
            if (prompt?.m === m) {
                promptClosed()
                bridge?.scriptPrompt(false)
            }
            Unit
        }

        // --- keyboard touches: games and drawing over the keys (while enabled, keys do not press)
        def(kb, "captureTouches") { a ->
            m.touches = !privateMode && a.getOrNull(0).let { it == null || it is Undefined || Rhino.toBoolean(it) }
            publishTouches()
            Unit
        }

        // --- device and mods
        def(kb, "device") { _ -> device() }
        // the mod's own settings from the "config" block: kb.config("id") or kb.config() — all at once
        def(kb, "config") { a ->
            val key = str(a, 0)
            if (key.isEmpty()) ModConfig.all(ctx, m.plugin)
            else m.plugin.config.firstOrNull { it.id == key }?.let { ModConfig.get(ctx, m.plugin, it) }
        }
        def(kb, "setConfig") { a ->
            val key = str(a, 0)
            require(m.plugin.config.any { it.id == key }) { "setConfig: no setting “$key” in the config block" }
            require(m.plugin.config.none { it.id == key && it.type == "image" }) { "Choose an image in the plugin settings" }
            ModConfig.set(ctx, m.plugin, key, fromJs(a.getOrNull(1)))
            Unit
        }
        // several settings at once (a custom preset): the mod's card shows the new values right away
        def(kb, "setConfigs") { a ->
            val v = fromJs(a.getOrNull(0)) as? Map<*, *> ?: throw IllegalArgumentException("setConfigs: an object is required")
            ModConfig.setAll(ctx, m.plugin, v.entries.associate { it.key.toString() to it.value })
        }
        def(kb, "mods") { _ -> mods.values.map { mapOf("id" to it.plugin.id, "name" to it.plugin.name, "version" to it.plugin.version) } }
        def(kb, "broadcast") { a -> broadcast(m, str(a, 0), fromJs(a.getOrNull(1))); Unit }

        // --- sound, vibration, voice
        def(kb, "tone") { a ->
            val o = opts(a, 2)
            tone(num(a, 0, 440.0).coerceIn(20.0, 20_000.0), num(a, 1, 120.0).toInt().coerceIn(5, 5000),
                (o["volume"] as? Double)?.toFloat()?.coerceIn(0f, 1f) ?: 0.5f, o["wave"]?.toString() ?: "sine")
            Unit
        }
        def(kb, "playAudio") { a ->
            playAudio(ctx, m, str(a, 0), opts(a, 1))
        }
        def(kb, "setAudio") { a ->
            val voice = m.players[num(a, 0, -1.0).toInt()] ?: return@def false
            voice.update(opts(a, 1))
            true
        }
        def(kb, "stopAudio") { a ->
            val pid = num(a, 0, -1.0).toInt()
            val list = if (pid < 0) m.players.keys.toList() else listOf(pid)
            list.forEach { k -> m.players.remove(k)?.stop() }
            Unit
        }
        def(kb, "sound") { a ->
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val fx = when (str(a, 0)) {
                "space" -> android.media.AudioManager.FX_KEYPRESS_SPACEBAR
                "delete" -> android.media.AudioManager.FX_KEYPRESS_DELETE
                "enter", "return" -> android.media.AudioManager.FX_KEYPRESS_RETURN
                "click" -> android.media.AudioManager.FX_KEY_CLICK
                else -> android.media.AudioManager.FX_KEYPRESS_STANDARD
            }
            am.playSoundEffect(fx, num(a, 1, 0.6).toFloat().coerceIn(0f, 1f))
            Unit
        }
        def(kb, "haptic") { a ->
            val v = fromJs(a.getOrNull(0))
            val pattern = (v as? List<*>)?.mapNotNull { (it as? Double)?.toLong()?.coerceIn(0L, 2000L) }?.take(40)?.toLongArray()
            if (pattern != null) require(pattern.sum() <= 6000L) { "haptic: the pattern is longer than 6 seconds" }
            haptic(ctx, v?.toString() ?: "tick", pattern)
            Unit
        }
        def(kb, "speak") { a ->
            val o = opts(a, 1)
            speak(ctx, str(a, 0).take(4000), o["lang"]?.toString() ?: (b()?.scriptLanguage() ?: ""),
                (o["rate"] as? Double)?.toFloat()?.coerceIn(0.1f, 4f) ?: 1f, (o["pitch"] as? Double)?.toFloat()?.coerceIn(0.1f, 4f) ?: 1f)
            Unit
        }
        def(kb, "stopSpeaking") { _ -> tts?.stop(); Unit }

        // --- links, apps, "Share"
        fun start(i: android.content.Intent): Boolean = runCatching {
            ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        def(kb, "openUrl") { a ->
            need(m, "launch")
            val url = str(a, 0)
            val scheme = url.substringBefore(':').lowercase()
            require(scheme in setOf("https", "http", "mailto", "tel", "sms", "geo", "market", "tg", "whatsapp")) { "openUrl: this link cannot be opened" }
            start(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }
        def(kb, "share") { a ->
            need(m, "launch")
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, str(a, 0).take(100_000))
            start(android.content.Intent.createChooser(send, null))
        }
        def(kb, "launchApp") { a ->
            need(m, "launch")
            val i = ctx.packageManager.getLaunchIntentForPackage(str(a, 0)) ?: return@def false
            start(i)
        }

        // --- AI with the user's keys (Gemini, Claude, OpenAI, Groq — whatever is configured)
        def(kb, "ai") { a ->
            need(m, "ai")
            val o = opts(a, 0)
            val cb = a.getOrNull(1).scriptFunction()
            val promptText = o["prompt"]?.toString() ?: throw IllegalArgumentException("ai: prompt is required")
            val now = SystemClock.uptimeMillis()
            while (m.aiTimes.isNotEmpty() && now - m.aiTimes.first() > 60_000L) m.aiTimes.removeFirst()
            require(m.aiTimes.size < 10) { "ai: no more than 10 requests per minute" }
            m.aiTimes.addLast(now)
            val st = KeyboardPrefs.current(ctx)
            val keys = AiKeys.of(st)
            val lang = (b()?.scriptLanguage() ?: "en").substringBefore('-')
            io.launch {
                val r = AiFix.run(ctx, o["text"]?.toString().orEmpty().take(8000), keys, lang, AiTask.CUSTOM, promptText.take(4000))
                withContext(Dispatchers.Main) {
                    if (cb == null || mods[id] !== m) return@withContext
                    exec(m, CALL_BUDGET_MS) { m.runtime.call(cb, arrayOf(r.exceptionOrNull()?.message, r.getOrNull()?.first)) }
                }
            }
            Unit
        }

        // --- the keyboard's dictionary and suggestions
        val dict = linkedMapOf<String, Any?>()
        fun langOf(a: Array<Any?>, i: Int): KeyboardLanguage {
            val lid = str(a, i).ifEmpty { b()?.scriptLanguage().orEmpty() }
            return Languages.withUser(Languages.byId(lid) ?: Languages.byId(b()?.scriptLanguage().orEmpty()) ?: KeyboardLanguage.RU)
        }
        def(dict, "predict") { a ->
            val lang = langOf(a, 2)
            WordPredictorEngine.predict(str(a, 0), str(a, 1), null, lang, false)
                ?.chips?.filter { !it.isEmpty }?.map { it.commitWord }.orEmpty()
        }
        def(dict, "correct") { a -> WordPredictorEngine.autoCorrectionFor(str(a, 0), langOf(a, 1), "SAFE") }
        def(dict, "learn") { a -> if (!privateMode) WordPredictorEngine.learn(langOf(a, 1), "", str(a, 0).take(64)); Unit }
        def(dict, "forget") { a -> WordPredictorEngine.forget(langOf(a, 1), str(a, 0)); Unit }
        def(dict, "nextLetters") { a ->
            WordPredictorEngine.nextLetters(langOf(a, 1), str(a, 0)).entries.sortedByDescending { it.value }.take(30)
                .associate { it.key.toString() to it.value.toDouble() }
        }
        kb["dictionary"] = dict

        // --- emoji
        val emoji = linkedMapOf<String, Any?>()
        def(emoji, "search") { a ->
            EmojiCatalog.search(str(a, 0), num(a, 1, 40.0).toInt().coerceIn(1, 500)).map { mapOf("emoji" to it.emoji, "name" to it.nameEn) }
        }
        def(emoji, "recent") { _ -> EmojiRecents.items }
        kb["emoji"] = emoji

        // --- mod files (a private folder, up to 32 MB)
        val files = linkedMapOf<String, Any?>()
        def(files, "write") { a ->
            val f = modFile(ctx, m, str(a, 0))
            val bytes = str(a, 1).toByteArray()
            checkQuota(ctx, m, bytes.size, f)
            f.writeBytes(bytes)
            Unit
        }
        def(files, "append") { a ->
            val f = modFile(ctx, m, str(a, 0))
            val bytes = str(a, 1).toByteArray()
            checkQuota(ctx, m, (f.length() + bytes.size).toInt(), f)
            f.appendBytes(bytes)
            Unit
        }
        def(files, "read") { a -> modFile(ctx, m, str(a, 0)).takeIf { it.exists() }?.readText() }
        def(files, "writeBase64") { a ->
            val f = modFile(ctx, m, str(a, 0))
            val bytes = android.util.Base64.decode(str(a, 1).substringAfter("base64,"), android.util.Base64.DEFAULT)
            checkQuota(ctx, m, bytes.size, f)
            f.writeBytes(bytes)
            Unit
        }
        def(files, "readBase64") { a ->
            modFile(ctx, m, str(a, 0)).takeIf { it.exists() }?.let { android.util.Base64.encodeToString(it.readBytes(), android.util.Base64.NO_WRAP) }
        }
        def(files, "exists") { a -> modFile(ctx, m, str(a, 0)).exists() }
        def(files, "delete") { a -> modFile(ctx, m, str(a, 0)).delete() }
        def(files, "list") { _ ->
            modDir(ctx, m).listFiles()?.map { mapOf("name" to it.name, "size" to it.length(), "modified" to it.lastModified()) }.orEmpty()
        }
        kb["files"] = files

        // --- utilities: hashes, base64, uuid, dates
        val util = linkedMapOf<String, Any?>()
        def(util, "sha256") { a -> digest("SHA-256", str(a, 0)) }
        def(util, "sha1") { a -> digest("SHA-1", str(a, 0)) }
        def(util, "md5") { a -> digest("MD5", str(a, 0)) }
        def(util, "base64Encode") { a -> android.util.Base64.encodeToString(str(a, 0).toByteArray(), android.util.Base64.NO_WRAP) }
        def(util, "base64Decode") { a -> String(android.util.Base64.decode(str(a, 0), android.util.Base64.DEFAULT)) }
        def(util, "urlEncode") { a -> java.net.URLEncoder.encode(str(a, 0), "UTF-8") }
        def(util, "urlDecode") { a -> java.net.URLDecoder.decode(str(a, 0), "UTF-8") }
        def(util, "uuid") { _ -> java.util.UUID.randomUUID().toString() }
        def(util, "now") { _ -> System.currentTimeMillis().toDouble() }
        def(util, "formatDate") { a ->
            java.text.SimpleDateFormat(str(a, 1, "yyyy-MM-dd HH:mm"), java.util.Locale.getDefault()).format(java.util.Date(num(a, 0, System.currentTimeMillis().toDouble()).toLong()))
        }
        // all the transform actions: upper, translit, layout_swap, calc, bold, …
        def(util, "transform") { a ->
            val o = opts(a, 2)
            val name = str(a, 0)
            require(name in PluginParser.TRANSFORMS) { "transform: unknown transform “$name”" }
            PluginTransforms.apply(
                PluginAction("", "", PluginActionType.TRANSFORM, transform = name, prefix = o["prefix"]?.toString().orEmpty(),
                    suffix = o["suffix"]?.toString().orEmpty(), pattern = o["pattern"]?.toString().orEmpty(),
                    replacement = o["replacement"]?.toString().orEmpty()),
                str(a, 1)
            )
        }
        kb["util"] = util
        def(globals, "btoa") { a -> android.util.Base64.encodeToString(str(a, 0).toByteArray(Charsets.ISO_8859_1), android.util.Base64.NO_WRAP) }
        def(globals, "atob") { a -> String(android.util.Base64.decode(str(a, 0), android.util.Base64.DEFAULT), Charsets.ISO_8859_1) }

        globals["kb"] = kb
        return globals
    }

    /** The router, the phone itself, the local network: mods must not scan the home network. */
    internal fun isPrivateHost(url: String): Boolean {
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.lowercase()?.trim('[', ']') ?: return true
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".localhost") || host.endsWith(".internal") || host.endsWith(".lan")) return true
        val isIpLiteral = host.all { it.isDigit() || it == '.' } || (':' in host && host.all { it.isLetterOrDigit() || it == ':' || it == '.' })
        if (!isIpLiteral) return false
        val addr = runCatching { java.net.InetAddress.getByName(host) }.getOrNull() ?: return true
        return addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress ||
            addr.isMulticastAddress || (addr is java.net.Inet6Address && (addr.address[0].toInt() and 0xFE) == 0xFC)
    }

    private fun httpCall(url: String, o: Map<String, Any?>): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            // a redirect could take the request into the home network, bypassing the address check
            conn.instanceFollowRedirects = false
            val method = o["method"]?.toString()?.uppercase() ?: "GET"
            conn.requestMethod = if (method in setOf("GET", "POST", "PUT", "DELETE", "PATCH")) method else "GET"
            conn.setRequestProperty("User-Agent", "SolariumKeyboard-Plugin")
            (o["headers"] as? Map<*, *>)?.forEach { (k, v) -> conn.setRequestProperty(k.toString(), v.toString()) }
            val body = o["body"]?.let { if (it is Map<*, *> || it is List<*>) JSONObject.wrap(it).toString() else it.toString() }
            if (body != null && conn.requestMethod != "GET") {
                conn.doOutput = true
                if (conn.getRequestProperty("Content-Type") == null) conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            // images and other files — base64 (up to 10 MB)
            if (o["responseType"] == "base64") {
                val bytes = stream?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (out.size() < 10 * 1024 * 1024) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: ByteArray(0)
                return code to android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            }
            val text = stream?.bufferedReader()?.use { r ->
                val sb = StringBuilder()
                val buf = CharArray(8192)
                while (sb.length < 1_000_000) {
                    val n = r.read(buf)
                    if (n < 0) break
                    sb.append(buf, 0, n)
                }
                sb.toString()
            }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    // ------------------------------------------------------------------ script panels

    private fun parseNodes(m: Mod, raw: Any?): List<UiNode> {
        val list = when (val v = fromJs(raw)) {
            is List<*> -> v
            null -> emptyList<Any?>()
            else -> listOf(v)
        }
        return list.mapNotNull { node(m, it) }
    }

    private fun call(m: Mod, v: Any?) = (v.scriptFunction())?.let { ScriptCall(m.plugin.id, it, m.runtime) }

    private fun node(m: Mod, v: Any?): UiNode? {
        if (v is String) return UiNode.Text(v, 14f, false, null, false)
        val o = v as? Map<*, *> ?: return null
        fun s(k: String, def: String = "") = o[k]?.toString() ?: def
        fun f(k: String, def: Float) = (o[k] as? Double)?.toFloat() ?: def
        fun kids() = (o["children"] as? List<*>)?.mapNotNull { node(m, it) } ?: emptyList()
        fun color(k: String) = PluginParser.parseColor(o[k]?.toString())
        fun items(k: String) = (o[k] as? List<*>)?.take(2000)?.map { it2 ->
            when (it2) {
                is Map<*, *> -> GridItem(it2["text"]?.toString().orEmpty(), it2["icon"]?.toString().orEmpty(), it2["value"] ?: it2["text"])
                else -> GridItem(it2?.toString().orEmpty(), "", it2)
            }
        } ?: emptyList()
        return when (s("type", "text")) {
            "text" -> UiNode.Text(
                s("text"), f("size", 14f).coerceIn(8f, 40f), o["bold"] == true, color("color"), o["center"] == true,
                s("align", if (o["center"] == true) "center" else "start"), f("maxLines", 1000f).toInt().coerceIn(1, 1000),
                o["mono"] == true, o["italic"] == true
            )
            "button" -> UiNode.Button(
                s("text"), s("icon"), o["accent"] == true, o["wide"] == true, call(m, o["onClick"]), o["value"],
                color("color"), color("textColor"), call(m, o["onLongClick"]), o["disabled"] == true
            )
            "input" -> UiNode.Input(s("title"), s("hint"), s("value"), call(m, o["onSubmit"]), call(m, o["onChange"]))
            "toggle", "switch" -> UiNode.Toggle(s("text"), o["checked"] == true || o["value"] == true, call(m, o["onChange"]))
            "slider" -> {
                val min = f("min", 0f)
                val max = f("max", 1f).coerceAtLeast(min + 0.0001f)
                UiNode.Slider(s("text"), f("value", min).coerceIn(min, max), min, max, f("step", 0f).coerceAtLeast(0f), call(m, o["onChange"]))
            }
            "progress" -> UiNode.Progress((o["value"] as? Double)?.toFloat()?.coerceIn(0f, 1f))
            "divider" -> UiNode.Divider
            "box", "card" -> UiNode.Box(
                kids(), color("color"), f("radius", 18f).coerceIn(0f, 100f), f("padding", 10f).coerceIn(0f, 64f), color("border"),
                call(m, o["onClick"]), o["value"]
            )
            "tabs", "chips" -> UiNode.Tabs(items("items"), o["selected"], call(m, o["onClick"]))
            "canvas" -> UiNode.Canvas(
                f("height", 120f).coerceIn(8f, 600f),
                (o["items"] as? List<*>)?.take(4000)?.mapNotNull { OverlayItem.parse(it) } ?: emptyList(),
                call(m, o["onTap"])
            )
            "scroll" -> UiNode.Scroll(kids(), o["horizontal"] == true, f("height", 0f).coerceIn(0f, 800f))
            "row" -> UiNode.Row(kids())
            "column" -> UiNode.Column(kids())
            "grid" -> UiNode.Grid(
                (o["items"] as? List<*>)?.take(2000)?.map { it2 ->
                    when (it2) {
                        is Map<*, *> -> GridItem(it2["text"]?.toString().orEmpty(), it2["icon"]?.toString().orEmpty(), it2["value"] ?: it2["text"])
                        else -> GridItem(it2?.toString().orEmpty(), "", it2)
                    }
                } ?: emptyList(),
                f("minWidth", 46f).coerceIn(24f, 400f),
                f("height", 46f).coerceIn(24f, 200f),
                call(m, o["onClick"]),
                f("columns", 0f).toInt().coerceIn(0, 20)
            )
            "spacer" -> UiNode.Spacer(f("size", 8f).coerceIn(0f, 200f))
            "image" -> UiNode.Image(s("src"), f("size", 48f).coerceIn(8f, 300f), call(m, o["onClick"]), o["value"])
            else -> UiNode.Text(s("text"), 14f, false, null, false)
        }
    }
}
