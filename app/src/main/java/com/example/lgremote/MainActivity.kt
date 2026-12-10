package com.example.lgremote

import android.content.SharedPreferences
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private lateinit var client: LgTvClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("lg", MODE_PRIVATE)
        client = LgTvClient { key -> prefs.edit().putString("key", key).apply() }

        // auto-reconnect to the last used TV
        val lastIp = prefs.getString("ip", "") ?: ""
        if (lastIp.isNotEmpty()) client.connect(lastIp, prefs.getString("key", null))

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { App(client, prefs) }
            }
        }
    }

    // Phone volume buttons control the TV volume
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (client.conn.value == Conn.CONNECTED) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> { client.cmd("audio/volumeUp"); return true }
                KeyEvent.KEYCODE_VOLUME_DOWN -> { client.cmd("audio/volumeDown"); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        client.disconnect()
    }
}

// ------------------------------------------------------------------ UI

@Composable
fun Btn(label: String, modifier: Modifier = Modifier, color: Color? = null, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val colors = if (color != null)
        ButtonDefaults.filledTonalButtonColors(containerColor = color, contentColor = Color.White)
    else ButtonDefaults.filledTonalButtonColors()
    FilledTonalButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onClick()
        },
        modifier = modifier.height(48.dp),
        colors = colors,
        contentPadding = PaddingValues(2.dp)
    ) { Text(label, maxLines = 1) }
}

@Composable
fun App(client: LgTvClient, prefs: SharedPreferences) {
    var tab by remember { mutableIntStateOf(0) }
    val titles = listOf("Connect", "Remote", "Apps", "More")
    val icons = listOf("🔌", "🎮", "📺", "⚙️")
    Scaffold(bottomBar = {
        NavigationBar {
            titles.forEachIndexed { i, t ->
                NavigationBarItem(
                    selected = tab == i,
                    onClick = { tab = i },
                    icon = { Text(icons[i]) },
                    label = { Text(t) }
                )
            }
        }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> ConnectTab(client, prefs) { tab = 1 }
                1 -> RemoteTab(client)
                2 -> AppsTab(client)
                else -> MoreTab(client, prefs)
            }
        }
    }
}

@Composable
fun ConnectTab(client: LgTvClient, prefs: SharedPreferences, onConnected: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val conn by client.conn.collectAsState()
    val msg by client.message.collectAsState()
    var ip by remember { mutableStateOf(prefs.getString("ip", "") ?: "") }
    var scanning by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf(listOf<String>()) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("LG webOS TV Remote", style = MaterialTheme.typography.headlineSmall)
        Text("Phone and TV must be on the same WiFi.\nOn the TV: Settings > General > Mobile TV On > turn on 'Turn on via Wi-Fi'.")
        OutlinedTextField(
            value = ip, onValueChange = { ip = it }, label = { Text("TV IP address (e.g. 192.168.1.20)") },
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn(if (scanning) "Scanning..." else "🔍 Scan for TV", Modifier.weight(1f)) {
                if (!scanning) scope.launch {
                    scanning = true
                    found = Net.discover(ctx)
                    if (found.size == 1) ip = found[0]
                    scanning = false
                }
            }
            Btn(if (conn == Conn.DISCONNECTED) "Connect" else "Disconnect", Modifier.weight(1f), Color(0xFF1565C0)) {
                if (conn == Conn.DISCONNECTED) {
                    prefs.edit().putString("ip", ip.trim()).apply()
                    client.connect(ip, prefs.getString("key", null))
                } else client.disconnect()
            }
        }
        if (found.isNotEmpty()) {
            Text("Found:")
            found.forEach { Btn(it, Modifier.fillMaxWidth()) { ip = it } }
        } else if (!scanning && found.isEmpty()) {
            Text("Tip: if the scan finds nothing, type the IP manually (TV: Settings > Network > Wi-Fi Connection > Advanced).",
                style = MaterialTheme.typography.bodySmall)
        }
        Text("Status: $msg", style = MaterialTheme.typography.titleMedium)
        if (conn == Conn.CONNECTED) Btn("Open remote ▶", Modifier.fillMaxWidth(), Color(0xFF2E7D32)) { onConnected() }
    }
}

@Composable
fun RemoteTab(c: LgTvClient) {
    val vol by c.volume.collectAsState()
    val muted by c.muted.collectAsState()
    var sv by remember(vol) { mutableFloatStateOf(vol.coerceAtLeast(0).toFloat()) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("⏻ Power off", Modifier.weight(1f), Color(0xFFB00020)) { c.cmd("system/turnOff") }
            Btn(if (muted) "🔇 Unmute" else "🔊 Mute", Modifier.weight(1f)) { c.toggleMute() }
            Btn("🏠 Home", Modifier.weight(1f)) { c.key("HOME") }
        }

        // D-pad
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f)); Btn("▲", Modifier.weight(1f)) { c.key("UP") }; Spacer(Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("◀", Modifier.weight(1f)) { c.key("LEFT") }
            Btn("OK", Modifier.weight(1f), Color(0xFF1565C0)) { c.key("ENTER") }
            Btn("▶", Modifier.weight(1f)) { c.key("RIGHT") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.weight(1f)); Btn("▼", Modifier.weight(1f)) { c.key("DOWN") }; Spacer(Modifier.weight(1f))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("↩ Back", Modifier.weight(1f)) { c.key("BACK") }
            Btn("Exit", Modifier.weight(1f)) { c.key("EXIT") }
            Btn("Menu", Modifier.weight(1f)) { c.key("MENU") }
            Btn("Info", Modifier.weight(1f)) { c.key("INFO") }
        }

        // Volume & channel
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Btn("VOL +", Modifier.fillMaxWidth()) { c.cmd("audio/volumeUp") }
                Text("Vol ${vol}")
                Btn("VOL −", Modifier.fillMaxWidth()) { c.cmd("audio/volumeDown") }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Btn("CH +", Modifier.fillMaxWidth()) { c.cmd("tv/channelUp") }
                Text("Channel")
                Btn("CH −", Modifier.fillMaxWidth()) { c.cmd("tv/channelDown") }
            }
        }
        Slider(
            value = sv, onValueChange = { sv = it }, valueRange = 0f..100f,
            onValueChangeFinished = { c.setVolume(sv.toInt()) }
        )

        // Media
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Btn("⏪", Modifier.weight(1f)) { c.cmd("media.controls/rewind") }
            Btn("▶", Modifier.weight(1f)) { c.cmd("media.controls/play") }
            Btn("⏸", Modifier.weight(1f)) { c.cmd("media.controls/pause") }
            Btn("⏹", Modifier.weight(1f)) { c.cmd("media.controls/stop") }
            Btn("⏩", Modifier.weight(1f)) { c.cmd("media.controls/fastForward") }
        }

        // Colour keys
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Btn("", Modifier.weight(1f), Color(0xFFC62828)) { c.key("RED") }
            Btn("", Modifier.weight(1f), Color(0xFF2E7D32)) { c.key("GREEN") }
            Btn("", Modifier.weight(1f), Color(0xFFF9A825)) { c.key("YELLOW") }
            Btn("", Modifier.weight(1f), Color(0xFF1565C0)) { c.key("BLUE") }
        }

        // Number pad
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9")).forEach { r ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                r.forEach { n -> Btn(n, Modifier.weight(1f)) { c.key(n) } }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("List", Modifier.weight(1f)) { c.key("LIST") }
            Btn("0", Modifier.weight(1f)) { c.key("0") }
            Btn("-", Modifier.weight(1f)) { c.key("DASH") }
        }

        // Touchpad (move pointer, tap = click) + scroll strip
        Text("Touchpad (drag = move pointer, tap = click)", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(200.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF2A2A2A))
                    .pointerInput(Unit) { detectTapGestures(onTap = { c.click() }) }
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            c.move(drag.x.toInt(), drag.y.toInt())
                        }
                    }
            )
            Box(
                Modifier.width(48.dp).height(200.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF3A3A3A))
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { change, dy ->
                            change.consume()
                            c.scroll(dy.toInt())
                        }
                    },
                contentAlignment = Alignment.Center
            ) { Text("⇅") }
        }
    }
}

@Composable
fun AppsTab(c: LgTvClient) {
    val apps by c.apps.collectAsState()
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Netflix", Modifier.weight(1f), Color(0xFFB00020)) { c.launch("netflix") }
            Btn("YouTube", Modifier.weight(1f), Color(0xFFC62828)) { c.launch("youtube.leanback.v4") }
            Btn("Prime", Modifier.weight(1f), Color(0xFF1565C0)) { c.launch("amazon") }
        }
        Btn("🔄 Refresh app list", Modifier.fillMaxWidth()) { c.loadApps() }
        if (apps.isEmpty()) Text("No apps loaded yet - connect to the TV first.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(apps) { a -> Btn(a.title, Modifier.fillMaxWidth()) { c.launch(a.id) } }
        }
    }
}

@Composable
fun MoreTab(c: LgTvClient, prefs: SharedPreferences) {
    val scope = rememberCoroutineScope()
    val inputs by c.inputs.collectAsState()
    var text by remember { mutableStateOf("") }
    var toast by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf(prefs.getString("mac", "") ?: "") }
    var wolMsg by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Keyboard (types into the TV's text box)", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Text") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("Send text", Modifier.weight(1f)) { c.typeText(text); text = "" }
            Btn("⌫", Modifier.weight(1f)) { c.backspace() }
            Btn("Enter", Modifier.weight(1f)) { c.enterKey() }
        }

        Text("Show message on TV", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(toast, { toast = it }, Modifier.fillMaxWidth(), label = { Text("Message") }, singleLine = true)
        Btn("Send message", Modifier.fillMaxWidth()) { c.toast(toast) }

        Text("3D (your TV supports it)", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Btn("3D ON", Modifier.weight(1f)) { c.set3D(true) }
            Btn("3D OFF", Modifier.weight(1f)) { c.set3D(false) }
        }

        Text("Inputs", style = MaterialTheme.typography.titleSmall)
        Btn("🔄 Refresh inputs", Modifier.fillMaxWidth()) { c.loadInputs() }
        inputs.forEach { i -> Btn(i.label, Modifier.fillMaxWidth()) { c.switchInput(i.id) } }

        Text("Power on (Wake-on-LAN)", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            mac, { mac = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("TV MAC address (AA:BB:CC:DD:EE:FF)") }
        )
        Btn("⏻ Turn TV ON", Modifier.fillMaxWidth(), Color(0xFF2E7D32)) {
            prefs.edit().putString("mac", mac).apply()
            scope.launch { wolMsg = if (Net.wake(mac)) "Wake signal sent" else "Invalid MAC address" }
        }
        if (wolMsg.isNotEmpty()) Text(wolMsg)
        Text(
            "MAC: TV Settings > General > Network > Wi-Fi Connection > Advanced Wi-Fi Settings. " +
                "Also enable Settings > General > Mobile TV On > Turn on via Wi-Fi.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}
