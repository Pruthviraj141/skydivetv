package com.pruthvi.skydivetv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    private val pairing = PairingManager()
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var multicastLock: WifiManager.MulticastLock? = null
    private var session: RemoteSession? = null
    private var connectionJob: Job? = null
    private var retryJob: Job? = null
    private var selected: TvDiscovery.FoundTv? = null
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
    val connected get() = session?.isReady == true

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { scope.launch { restartDiscovery() } }
        override fun onLost(network: Network) { scope.launch { session?.fail("NETWORK_LOST", "Network changed"); restartDiscovery() } }
    }
    fun start() {
        multicastLock = wifi.createMulticastLock("SkyDiveTV-mDNS").apply { setReferenceCounted(false); acquire() }
        connectivity.registerNetworkCallback(NetworkRequest.Builder().build(), networkCallback)
        discovery.start()
    }
    fun stop() {
        agent.close()
        retryJob?.cancel(); connectionJob?.cancel(); pairing.cancel(); session?.close()
        discovery.stop(); runCatching { connectivity.unregisterNetworkCallback(networkCallback) }
        multicastLock?.release(); scope.cancel()
    }
    private fun restartDiscovery() { discovery.stop(); devices.clear(); discovery.start() }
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
        if (error != null) { state = "Discovery unavailable"; detail = error }
    } }
    fun select(tv: TvDiscovery.FoundTv) {
        if (selected == tv && (connectionJob?.isActive == true || connected || state == "Pairing")) return
        selected = tv; manual = false; retryJob?.cancel(); val old = session; session = null; ready = false; old?.close(); connect(tv)
    }
    fun connectIp(host: String) {
        if (host.isBlank()) return
        manual = true
        val tv = TvDiscovery.FoundTv(host, host.trim(), 6466, emptyMap())
        selected = tv; retryJob?.cancel(); val old = session; session = null; ready = false; old?.close(); connect(tv)
    }
    fun reconnect() { selected?.let { tv -> retryJob?.cancel(); connect(tv) } }
    private fun connect(tv: TvDiscovery.FoundTv) {
        connectionJob?.cancel()
        connectionJob = scope.launch {
            ready = false; state = "Connecting"; detail = "Opening TV controls at ${tv.host}:6466"
            val fingerprint = preferences.getString(tv.serviceName, null)
            if (fingerprint == null) { beginPairing(tv); return@launch }
            try {
                val s = RemoteSession(tv.host, fingerprint, this@TvController)
                session = s
                withContext(Dispatchers.IO) { s.connect(scope) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                session = null
                if (e is RemoteSession.RemoteException && e.code == "PAIRING_REQUIRED") beginPairing(tv)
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
            preferences.edit().putString(tv.serviceName, result.serverCertFingerprint).apply()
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
    var code by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    val enabled = remote.ready
    MaterialTheme(colorScheme = darkColorScheme()) {
        Column(Modifier.fillMaxSize().background(Color(0xFF101116)).verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("SkyDiveTV", style = MaterialTheme.typography.headlineMedium)
            Text(remote.state, color = MaterialTheme.colorScheme.primary)
            Text(remote.detail)
            if (remote.state == "Unavailable") Button(onClick = { remote.reconnect() }) { Text("Reconnect") }
            if (remote.devices.size > 1) remote.devices.values.forEach { tv ->
                Button(onClick = { remote.select(tv) }) { Text(tv.serviceName + "  " + tv.host) }
            }
            if (remote.state == "Pairing") {
                OutlinedTextField(value = code, onValueChange = { code = it.take(6) }, label = { Text("TV pairing code") }, singleLine = true)
                Button(onClick = { remote.submitCode(code) }, enabled = code.length == 6) { Text("Pair") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = ip, onValueChange = { ip = it }, label = { Text("Manual IP fallback") }, modifier = Modifier.weight(1f), singleLine = true)
                Button(onClick = { remote.connectIp(ip) }) { Text("Connect") }
            }
            Spacer(Modifier.height(20.dp))
            @Composable fun key(label: String, keyCode: Int) { Button(onClick = { remote.sendKey(keyCode) }, enabled = enabled, modifier = Modifier.padding(3.dp)) { Text(label) } }
            key("↑", KeyEvent.KEYCODE_DPAD_UP)
            Row { key("←", KeyEvent.KEYCODE_DPAD_LEFT); key("OK", KeyEvent.KEYCODE_DPAD_CENTER); key("→", KeyEvent.KEYCODE_DPAD_RIGHT) }
            key("↓", KeyEvent.KEYCODE_DPAD_DOWN)
            Row { key("Back", KeyEvent.KEYCODE_BACK); key("Home", KeyEvent.KEYCODE_HOME) }
            Row { key("Vol +", KeyEvent.KEYCODE_VOLUME_UP); key("Vol −", KeyEvent.KEYCODE_VOLUME_DOWN); key("Mute", KeyEvent.KEYCODE_MUTE) }
            Row { key("Play/Pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); key("Power", KeyEvent.KEYCODE_POWER) }
            Button(onClick = { remote.openApp("https://www.youtube.com") }, enabled = enabled && remote.appLinksAvailable) { Text("YouTube") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("TV keyboard") }, modifier = Modifier.weight(1f), singleLine = true)
                Button(onClick = { remote.sendText(text); text = "" }, enabled = enabled && remote.imeAvailable && text.isNotEmpty()) { Text("Send") }
            }
            AgentPanel(remote)
        }
    }
}
