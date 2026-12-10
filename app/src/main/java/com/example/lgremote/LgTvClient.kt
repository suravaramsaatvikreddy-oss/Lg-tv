package com.example.lgremote

import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class Conn { DISCONNECTED, CONNECTING, PAIRING, CONNECTED }
data class TvApp(val id: String, val title: String)
data class TvInput(val id: String, val label: String)

/**
 * Talks to LG webOS TVs using the SSAP WebSocket protocol (ws://TV_IP:3000).
 * Buttons (arrows, OK, numbers...) go through a second "pointer input" socket.
 */
class LgTvClient(private val onNewKey: (String) -> Unit) {

    val conn = MutableStateFlow(Conn.DISCONNECTED)
    val message = MutableStateFlow("Not connected")
    val volume = MutableStateFlow(0)
    val muted = MutableStateFlow(false)
    val apps = MutableStateFlow<List<TvApp>>(emptyList())
    val inputs = MutableStateFlow<List<TvInput>>(emptyList())

    private val http = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private var ws: WebSocket? = null
    private var pointer: WebSocket? = null
    private var host = ""
    private var clientKey: String? = null
    private val counter = AtomicInteger()
    private val callbacks = ConcurrentHashMap<String, Pair<Boolean, (JSONObject) -> Unit>>()

    // ---------- connection ----------

    fun connect(ip: String, key: String?) {
        disconnect()
        host = ip.trim()
        clientKey = key
        conn.value = Conn.CONNECTING
        message.value = "Connecting to $host ..."
        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                register()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { handle(text) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === ws) {
                    conn.value = Conn.DISCONNECTED
                    message.value = "Connection failed: ${t.message}"
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket === ws) {
                    conn.value = Conn.DISCONNECTED
                    message.value = "Disconnected"
                }
            }
        }
        ws = http.newWebSocket(Request.Builder().url("ws://$host:3000").build(), listener)
    }

    fun disconnect() {
        val old = ws
        val oldPointer = pointer
        ws = null
        pointer = null
        callbacks.clear()
        old?.close(1000, null)
        oldPointer?.close(1000, null)
        conn.value = Conn.DISCONNECTED
        message.value = "Not connected"
    }

    private fun register() {
        val perms = JSONArray(
            listOf(
                "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED",
                "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK",
                "CONTROL_INPUT_MEDIA_RECORDING", "CONTROL_INPUT_MEDIA_PLAYBACK",
                "CONTROL_INPUT_TV", "CONTROL_POWER", "CONTROL_TV_SCREEN", "CONTROL_TV_STANDBY",
                "CONTROL_FAVORITE_GROUP", "CONTROL_USER_INFO", "CONTROL_BLUETOOTH",
                "CONTROL_TIMER_INFO", "CONTROL_RECORDING", "CONTROL_MOUSE_AND_KEYBOARD",
                "CONTROL_INPUT_TEXT", "READ_APP_STATUS", "READ_CURRENT_CHANNEL",
                "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE", "READ_RUNNING_APPS",
                "READ_TV_CHANNEL_LIST", "READ_POWER_STATE", "READ_COUNTRY_INFO",
                "READ_SETTINGS", "READ_INSTALLED_APPS", "READ_TV_CURRENT_TIME",
                "WRITE_NOTIFICATION_TOAST", "WRITE_NOTIFICATION_ALERT"
            )
        )
        val manifest = JSONObject()
            .put("manifestVersion", 1)
            .put("appVersion", "1.1")
            .put("permissions", perms)
        val payload = JSONObject()
            .put("forcePairing", false)
            .put("pairingType", "PROMPT")
            .put("manifest", manifest)
        clientKey?.takeIf { it.isNotEmpty() }?.let { payload.put("client-key", it) }
        send(JSONObject().put("type", "register").put("id", "register_0").put("payload", payload))
    }

    private fun send(j: JSONObject) {
        ws?.send(j.toString())
    }

    private fun handle(text: String) {
        val j = JSONObject(text)
        val type = j.optString("type")
        val id = j.optString("id")
        val p = j.optJSONObject("payload") ?: JSONObject()
        when (type) {
            "registered" -> {
                val key = p.optString("client-key")
                if (key.isNotEmpty()) {
                    clientKey = key
                    onNewKey(key)
                }
                conn.value = Conn.CONNECTED
                message.value = "Connected to TV"
                afterConnect()
            }
            "response" -> {
                if (id == "register_0") {
                    conn.value = Conn.PAIRING
                    message.value = "Accept the pairing request on your TV screen"
                } else {
                    callbacks[id]?.let { (sub, cb) ->
                        if (!sub) callbacks.remove(id)
                        cb(p)
                    }
                }
            }
            "error" -> {
                callbacks.remove(id)
                message.value = j.optString("error", "Error")
                if (id == "register_0") conn.value = Conn.DISCONNECTED
            }
        }
    }

    private fun afterConnect() {
        request("ssap://audio/getVolume", subscribe = true) { p ->
            val vs = p.optJSONObject("volumeStatus")
            val vol = when {
                p.has("volume") -> p.optInt("volume")
                vs != null -> vs.optInt("volume")
                else -> volume.value
            }
            val mute = when {
                p.has("muted") -> p.optBoolean("muted")
                vs != null -> vs.optBoolean("muteStatus", false)
                else -> muted.value
            }
            volume.value = vol
            muted.value = mute
        }
        request("ssap://com.webos.service.networkinput/getPointerInputSocket") { p ->
            openPointer(p.optString("socketPath"))
        }
        loadApps()
        loadInputs()
    }

    private fun openPointer(path: String) {
        if (path.isEmpty()) {
            message.value = "TV did not give a pointer socket (arrow keys may not work)"
            return
        }
        pointer = http.newWebSocket(Request.Builder().url(path).build(), object : WebSocketListener() {
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === pointer) pointer = null
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket === pointer) pointer = null
            }
        })
    }

    // ---------- generic requests ----------

    fun request(
        uri: String,
        payload: JSONObject? = null,
        subscribe: Boolean = false,
        cb: ((JSONObject) -> Unit)? = null
    ) {
        val id = "r${counter.incrementAndGet()}"
        if (cb != null) callbacks[id] = Pair(subscribe, cb)
        val j = JSONObject()
            .put("type", if (subscribe) "subscribe" else "request")
            .put("id", id)
            .put("uri", uri)
        if (payload != null) j.put("payload", payload)
        send(j)
    }

    /** Shortcut: cmd("audio/volumeUp") -> ssap://audio/volumeUp */
    fun cmd(path: String) = request("ssap://$path")

    // ---------- pointer / buttons ----------

    private fun sendPointer(text: String) {
        val p = pointer
        if (p == null) message.value = "Pointer socket not ready yet - reconnect"
        else p.send(text)
    }

    fun key(name: String) = sendPointer("type:button\nname:$name\n\n")
    fun click() = sendPointer("type:click\n\n")
    fun move(dx: Int, dy: Int) = sendPointer("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n")
    fun scroll(dy: Int) = sendPointer("type:scroll\ndx:0\ndy:$dy\n\n")

    // ---------- features ----------

    fun setVolume(v: Int) = request("ssap://audio/setVolume", JSONObject().put("volume", v))
    fun toggleMute() = request("ssap://audio/setMute", JSONObject().put("mute", !muted.value))
    fun launch(id: String) = request("ssap://system.launcher/launch", JSONObject().put("id", id))
    fun switchInput(id: String) = request("ssap://tv/switchInput", JSONObject().put("inputId", id))
    fun toast(msg: String) =
        request("ssap://system.notifications/createToast", JSONObject().put("message", msg))

    fun typeText(t: String) =
        request("ssap://com.webos.service.ime/insertText", JSONObject().put("text", t).put("replace", 0))

    fun enterKey() = cmd("com.webos.service.ime/sendEnterKey")
    fun backspace() =
        request("ssap://com.webos.service.ime/deleteCharacters", JSONObject().put("count", 1))

    fun set3D(on: Boolean) =
        cmd(if (on) "com.webos.service.tv.display/set3DOn" else "com.webos.service.tv.display/set3DOff")

    fun loadApps() {
        request("ssap://com.webos.applicationManager/listLaunchPoints") { p ->
            val a = p.optJSONArray("launchPoints") ?: return@request
            apps.value = (0 until a.length()).map {
                val o = a.getJSONObject(it)
                TvApp(o.optString("id"), o.optString("title"))
            }.sortedBy { it.title.lowercase() }
        }
    }

    fun loadInputs() {
        request("ssap://tv/getExternalInputList") { p ->
            val a = p.optJSONArray("devices") ?: return@request
            inputs.value = (0 until a.length()).map {
                val o = a.getJSONObject(it)
                TvInput(o.optString("id"), o.optString("label"))
            }
        }
    }
}
