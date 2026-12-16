package com.pruthvi.skydivetv

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.dp
import com.pruthvi.skydivetv.protocol.*
import com.pruthvi.skydivetv.agent.*
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private lateinit var remote: TvController
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        remote = TvController(this)
        setContent { RemoteScreen(remote) }
        remote.start()
    }
    override fun onDestroy() { remote.stop(); super.onDestroy() }
}

class TvController(private val context: Context) : TvDiscovery.Listener, RemoteSession.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val preferences = context.getSharedPreferences("paired_tvs", Context.MODE_PRIVATE)
    private val discovery = TvDiscovery(context, this)
    private val companionByHost = mutableMapOf<String, String>()
    private val companionDiscovery = CompanionDiscovery(context) { host, pin -> scope.launch {
        companionByHost[host] = pin
        if (selected?.host == host) { companionPin = pin; connectCompanionIfReady() }
    } }
    private val pairing = PairingManager()
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var session: RemoteSession? = null
    private var connectionJob: Job? = null
    private var retryJob: Job? = null
    private var selected: TvDiscovery.FoundTv? = null
    private var wifiNetwork: Network? = null
    private var manual = false
    val contextForAgent: Context get() = context
    val agent = AgentController(CompanionClient(context, scope), this, scope)
    val tvHost get() = selected?.host.orEmpty()
    val devices = mutableStateMapOf<String, TvDiscovery.FoundTv>()
    var state by mutableStateOf("Discovering TVs")
        private set
    var detail by mutableStateOf("")
        private set
    var imeAvailable by mutableStateOf(false)
        private set
    var appLinksAvailable by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var pairingChanged by mutableStateOf(false)
        private set
    var companionPin by mutableStateOf("")
        private set
    val tvIdentity get() = selected?.serviceName.orEmpty()
    val connected get() = session?.isReady == true

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { scope.launch {
            if (wifiNetwork != null && wifiNetwork != network) {
                agent.stop(); session?.fail("NETWORK_CHANGED", "Wi-Fi changed"); agent.companion.close()
            }
            wifiNetwork = network
            restartDiscovery()
        } }
        override fun onLost(network: Network) { scope.launch {
            if (wifiNetwork == network) {
                wifiNetwork = null; agent.stop(); session?.fail("NETWORK_LOST", "Wi-Fi disconnected")
                agent.companion.close(); restartDiscovery()
            }
        } }
    }
    fun start() {
        multicastLock = wifi.createMulticastLock("SkyDiveTV-mDNS").apply { setReferenceCounted(false); acquire() }
        connectivity.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), networkCallback)
        discovery.start()
        companionDiscovery.start()
    }
    fun stop() {
        agent.close()
        retryJob?.cancel(); connectionJob?.cancel(); pairing.cancel(); session?.close()
        discovery.stop(); companionDiscovery.stop(); runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        multicastLock?.release(); scope.cancel()
    }
    private fun restartDiscovery() { discovery.stop(); companionDiscovery.stop(); devices.clear(); discovery.start(); companionDiscovery.start() }
    override fun onFound(tv: TvDiscovery.FoundTv) { scope.launch {
        devices[tv.serviceName] = tv
        if (!manual && (selected == null || selected?.serviceName == tv.serviceName) &&
            (devices.size == 1 || selected?.serviceName == tv.serviceName)) select(tv)
    } }
    override fun onLost(serviceName: String) { scope.launch {
        devices.remove(serviceName)
        if (selected?.serviceName == serviceName && !connected) state = "Unavailable"
    } }
    override fun onStateChanged(running: Boolean, error: String?) { scope.launch {
        if (error != null && !ready) { state = "Discovery unavailable"; detail = error }
    } }
    fun select(tv: TvDiscovery.FoundTv) {
        if (selected == tv && (connectionJob?.isActive == true || connected || state == "Pairing")) return
        agent.stop()
        selected = tv; manual = false; companionPin = companionByHost[tv.host] ?: agent.companion.savedPin(tv.serviceName,tv.host); agent.companion.close()
        retryJob?.cancel(); val old = session; session = null; ready = false; old?.close(); connect(tv)
    }
    fun connectIp(host: String) {
        if (host.isBlank()) return
        manual = true
        val tv = TvDiscovery.FoundTv(host, host.trim(), 6466, emptyMap())
        agent.stop()
        selected = tv; companionPin = companionByHost[tv.host] ?: agent.companion.savedPin(tv.serviceName,tv.host); agent.companion.close()
        retryJob?.cancel(); val old = session; session = null; ready = false; old?.close(); connect(tv)
    }
    fun reconnect() { selected?.let { tv -> retryJob?.cancel(); session?.close(); session=null; ready=false; connect(tv) } }
    fun pairAgain() { selected?.let { tv -> retryJob?.cancel(); connectionJob?.cancel(); session?.close(); session=null; ready=false; pairingChanged=false; scope.launch { beginPairing(tv) } } }
    private fun connectCompanionIfReady() {
        val tv = selected ?: return
        if (ready && companionPin.isNotBlank() && !agent.companion.authorised.value && !agent.companion.connecting)
            agent.companion.connect(tv.host, companionPin, tv.serviceName)
    }
    fun reconnectCompanion() { connectCompanionIfReady() }
    private fun connect(tv: TvDiscovery.FoundTv) {
        connectionJob?.cancel()
        connectionJob = scope.launch {
            ready = false; pairingChanged=false; state = "Connecting"; detail = "Opening TV controls at ${tv.host}:6466"
            // mDNS display names can change, while the paired TV certificate remains stable.
            // A fallback identity is safe because RemoteSession still pins the TV certificate.
            val fingerprint = preferences.getString(tv.serviceName, null)
                ?: preferences.getString("primary_fingerprint", null)
            if (fingerprint == null) { beginPairing(tv); return@launch }
            if (!withContext(Dispatchers.IO) { CertManager.hasIdentity() }) {
                detail = "This phone's pairing identity is missing; pair with the TV once more"
                beginPairing(tv)
                return@launch
            }
            try {
                val s = RemoteSession(tv.host, fingerprint, this@TvController)
                session = s
                withContext(Dispatchers.IO) { s.connect(scope) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                session = null
                if (e is RemoteSession.RemoteException && e.code == "PAIRING_REQUIRED") beginPairing(tv)
                else if (e is RemoteSession.RemoteException && e.code == "TV_CHANGED") {
                    pairingChanged=true; state="Authorization changed"
                    detail="TV certificate changed. Confirm this is your TV, then select Pair again."
                }
                else { state = "Unavailable"; detail = "TV controls failed: ${e.message ?: "Connection error"}"; scheduleRetry(tv) }
            }
        }
    }
    private suspend fun beginPairing(tv: TvDiscovery.FoundTv) {
        try {
            state = "Connecting"; detail = "Requesting pairing on ${tv.serviceName}"
            withContext(Dispatchers.IO) { pairing.start(tv.host, "SkyDiveTV") }
            state = "Pairing"; detail = "Enter the code shown on the TV"
        } catch (e: Exception) {
            state = "Unavailable"; detail = e.message ?: "Pairing failed"
        }
    }
    fun submitCode(code: String) { val tv = selected ?: return; scope.launch {
        try {
            val result = withContext(Dispatchers.IO) { pairing.finish(code) }
            preferences.edit().putString(tv.serviceName, result.serverCertFingerprint)
                .putString("primary_fingerprint", result.serverCertFingerprint)
                .putString("last_host", tv.host).apply()
            connect(tv)
        } catch (e: Exception) { state = "Pairing"; detail = e.message ?: "Incorrect code" }
    } }
    private fun scheduleRetry(tv: TvDiscovery.FoundTv) {
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            val delays = listOf(1000L, 2000L, 4000L, 8000L, 15000L)
            var attempt = 0
            while (isActive) {
                val delayMs = delays[attempt.coerceAtMost(delays.lastIndex)]
                delay(delayMs)
                if (!manual && !devices.containsKey(tv.serviceName)) return@launch
                if (connected || state == "Pairing") return@launch
                connect(tv)
                connectionJob?.join()
                attempt++
            }
        }
    }
    fun sendKey(code: Int) { agent.stop(); agentSendKey(code) }
    suspend fun executeAgentKey(code: Int) { withContext(Dispatchers.IO) {
        ensureActive(); val s = session ?: error("Remote disconnected")
        s.sendKey(code, RemoteSession.Direction.SHORT)
    } }
    suspend fun executeAgentText(text: String) { withContext(Dispatchers.IO) {
        ensureActive(); val s = session ?: error("Remote disconnected"); s.sendText(text)
    } }
    suspend fun executeAgentAppLink(link: String) { withContext(Dispatchers.IO) {
        ensureActive(); val s = session ?: error("Remote disconnected"); s.launchApp(link)
    } }
    fun agentSendKey(code: Int) { val s = session ?: return; scope.launch(Dispatchers.IO) {
        runCatching { s.sendKey(code, RemoteSession.Direction.SHORT) }.onFailure { s.fail("SEND_FAILED", it.message ?: "Send failed") }
    } }
    fun sendText(text: String) { agent.stop(); agentSendText(text) }
    fun agentSendText(text: String) { val s = session ?: return; scope.launch(Dispatchers.IO) {
        runCatching { s.sendText(text) }.onFailure { scope.launch { detail = it.message ?: "Text failed" } }
    } }
    fun openApp(link: String) { agent.stop(); val s = session ?: return; scope.launch(Dispatchers.IO) {
        runCatching { s.launchApp(link) }.onFailure { scope.launch { detail = it.message ?: "App launch failed" } }
    } }
    override fun onReady(session: RemoteSession) { scope.launch {
        if (this@TvController.session == session) {
            ready = true; state = "Ready"; detail = "TV controls connected: ${selected?.serviceName ?: "TV"}"
            imeAvailable = session.activeFeatures and RemoteSession.FEATURE_IME != 0
            appLinksAvailable = session.activeFeatures and RemoteSession.FEATURE_APP_LINK != 0
            connectCompanionIfReady()
        }
    } }
    override fun onClosed(session: RemoteSession, error: RemoteSession.RemoteException?) { scope.launch {
        if (this@TvController.session == session) {
            this@TvController.session = null; ready = false; state = "Unavailable"
            detail = "TV controls disconnected: ${error?.message ?: "Connection closed"}"
            selected?.let { scheduleRetry(it) }
        }
    } }
    override fun onPowerState(isOn: Boolean) { scope.launch { if (connected) detail = if (isOn) "TV screen on" else "TV screen off" } }
    override fun onVolume(level: Int, max: Int, muted: Boolean) {}
    override fun onCurrentApp(packageName: String) {}
    override fun onDeviceInfo(vendor: String, model: String, appVersion: String) { scope.launch {
        if (vendor.contains("Thomson", true) || model.contains("Thomson", true)) detail = "Thomson $model"
    } }
    override fun onImeShow(currentText: String) {}
}

@Composable
private fun RemoteScreen(remote: TvController) {
    val context = LocalContext.current
    val uiPrefs = remember { context.getSharedPreferences("ui_settings", Context.MODE_PRIVATE) }
    var code by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var light by remember { mutableStateOf(uiPrefs.getBoolean("light",false)) }
    var diagnostics by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val scrollScope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val colors = if (light) lightColorScheme(
        primary = Color(0xFF3157B7), onPrimary = Color.White,
        background = Color(0xFFF6F8FD), onBackground = Color(0xFF111827),
        surface = Color.White, onSurface = Color(0xFF111827),
        surfaceVariant = Color(0xFFE7EDFA), onSurfaceVariant = Color(0xFF3B485F), outline = Color(0xFF5D6D86)
    ) else darkColorScheme(
        primary = Color(0xFF8FB4FF), onPrimary = Color(0xFF07152F),
        background = Color(0xFF0C111C), onBackground = Color(0xFFF2F5FF),
        surface = Color(0xFF192232), onSurface = Color(0xFFF2F5FF),
        surfaceVariant = Color(0xFF263247), onSurfaceVariant = Color(0xFFD3DEF3), outline = Color(0xFF7D91AF)
    )
    MaterialTheme(colorScheme = colors) {
        val enabled = remote.ready
        val companionReady by remote.agent.companion.authorised.collectAsState()
        val companionStatus by remote.agent.companion.status.collectAsState()
        val screen by remote.agent.companion.screen.collectAsState()
        val agentState by remote.agent.state.collectAsState()
        val agentAction by remote.agent.activity.collectAsState()
        @Composable fun remoteKey(label: String, code: Int, modifier: Modifier = Modifier) {
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            val scale by animateFloatAsState(if (pressed) 0.94f else 1f, label = "key press")
            Button(
                onClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); remote.sendKey(code) },
                enabled = enabled,
                interactionSource = interaction,
                modifier = modifier.defaultMinSize(minHeight = 48.dp).scale(scale),
                shape = if (code in listOf(KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_POWER)) CircleShape else MaterialTheme.shapes.large,
                colors = ButtonDefaults.buttonColors(containerColor = if (code==KeyEvent.KEYCODE_DPAD_CENTER) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, contentColor = if (code==KeyEvent.KEYCODE_DPAD_CENTER) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant),
                contentPadding = PaddingValues(horizontal = 8.dp)
            ) { Text(label) }
        }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(remote.tvIdentity.ifBlank { "SkyDiveTV" }, style = MaterialTheme.typography.titleLarge)
                    Text(if (enabled) "TV connected · Companion ${if (companionReady) "connected" else "setup needed"}" else remote.state, color = MaterialTheme.colorScheme.primary)
                }
                TextButton(onClick = { scrollScope.launch { scroll.animateScrollTo(scroll.maxValue) } }) { Text("Agent") }
                remoteKey("⏻", KeyEvent.KEYCODE_POWER, Modifier.size(52.dp))
            }
            if (!enabled && remote.detail.isNotBlank()) Text(remote.detail, style = MaterialTheme.typography.bodySmall)
            if (remote.state == "Unavailable") Button(onClick = { remote.reconnect() }) { Text("Reconnect TV") }
            if (remote.pairingChanged) Button(onClick = { remote.pairAgain() }) { Text("Pair again with this TV") }
            if (remote.devices.size > 1) remote.devices.values.forEach { tv ->
                TextButton(onClick = { remote.select(tv) }) { Text(tv.serviceName) }
            }
            if (remote.state == "Pairing") {
                OutlinedTextField(code, { input -> code = input.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(6) }, label = { Text("TV code · letters A–F and digits") }, singleLine = true)
                Button(onClick = { remote.submitCode(code) }, enabled = PairingSecret.normalizeCode(code) != null) { Text("Pair TV") }
            }
            Spacer(Modifier.height(20.dp))
            Box(Modifier.size(270.dp).background(MaterialTheme.colorScheme.surface, CircleShape).border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=0.45f),CircleShape)) {
                remoteKey("▲", KeyEvent.KEYCODE_DPAD_UP, Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(68.dp))
                remoteKey("◀", KeyEvent.KEYCODE_DPAD_LEFT, Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(68.dp))
                remoteKey("OK", KeyEvent.KEYCODE_DPAD_CENTER, Modifier.align(Alignment.Center).size(78.dp))
                remoteKey("▶", KeyEvent.KEYCODE_DPAD_RIGHT, Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(68.dp))
                remoteKey("▼", KeyEvent.KEYCODE_DPAD_DOWN, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).size(68.dp))
            }
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                remoteKey("Back", KeyEvent.KEYCODE_BACK)
                remoteKey("Home", KeyEvent.KEYCODE_HOME)
                remoteKey("Play / Pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                remoteKey("Vol −", KeyEvent.KEYCODE_VOLUME_DOWN)
                remoteKey("Mute", KeyEvent.KEYCODE_MUTE)
                remoteKey("Vol +", KeyEvent.KEYCODE_VOLUME_UP)
            }
            if (remote.appLinksAvailable) TextButton(onClick = { remote.openApp("https://www.youtube.com") }, enabled = enabled) { Text("Open YouTube") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, label = { Text("TV keyboard") }, modifier = Modifier.weight(1f), singleLine = true)
                Button(onClick = { remote.sendText(text); text = "" }, enabled = enabled && remote.imeAvailable && text.isNotEmpty()) { Text("Send") }
            }
            HorizontalDivider(Modifier.padding(vertical = 20.dp))
            AgentPanel(remote)
            TextButton(onClick = { diagnostics = !diagnostics }) { Text("Settings & diagnostics") }
            if (diagnostics) {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Light theme"); Switch(light, { light = it; uiPrefs.edit().putBoolean("light",it).apply() }) }
                Text("Remote: ${remote.state} · ${remote.detail}")
                Text("Companion: $companionStatus")
                Text("TV: ${remote.tvIdentity.ifBlank { "none" }} · ${remote.tvHost.ifBlank { "no address" }}")
                Text("Screen: ${screen?.optString("packageName").orEmpty()} · revision ${screen?.optLong("revision") ?: 0} · ${screen?.optLong("timestamp") ?: 0}")
                Text("Agent: $agentState · $agentAction")
                Button(onClick = {
                    val report = "SkyDiveTV diagnostics\nRemote: ${remote.state}\nTV: ${remote.tvIdentity} ${remote.tvHost}\nCompanion: $companionStatus\nScreen package: ${screen?.optString("packageName").orEmpty()}\nScreen revision: ${screen?.optLong("revision") ?: 0}\nAgent: $agentState"
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("SkyDiveTV diagnostics", report))
                }) { Text("Copy sanitized diagnostics") }
                OutlinedTextField(ip, { ip = it }, label = { Text("Manual IP fallback") }, singleLine = true)
                Button(onClick = { remote.connectIp(ip) }, enabled = ip.isNotBlank()) { Text("Connect to IP") }
            }
        }
        }
    }
}
