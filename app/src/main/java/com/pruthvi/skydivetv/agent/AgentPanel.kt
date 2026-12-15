package com.pruthvi.skydivetv.agent

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import com.pruthvi.skydivetv.TvController

@Composable
fun AgentPanel(remote: TvController) {
    val agent=remote.agent
    val status by agent.companion.status.collectAsState()
    val screen by agent.companion.screen.collectAsState()
    val state by agent.state.collectAsState()
    val activity by agent.activity.collectAsState()
    val log by agent.log.collectAsState()
    val authorised by agent.companion.authorised.collectAsState()
    var pin by remember { mutableStateOf(agent.companion.savedPin()) }
    var code by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var setup by remember { mutableStateOf(false) }
    LaunchedEffect(remote.ready, remote.tvHost) {
        if (remote.ready && remote.tvHost.isNotBlank() && pin.isNotBlank()) agent.companion.connect(remote.tvHost,pin,"")
    }
    Text("Agent · Stage 1",style=MaterialTheme.typography.titleLarge)
    Text(status)
    Text("Accessibility: ${if(authorised) "enabled" else "unknown / disconnected"}")
    Text("Application: ${screen?.optString("packageName").orEmpty()}")
    val nodes=screen?.optJSONArray("nodes")
    val focused=nodes?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optBoolean("focused") } }
    Text("Focus: ${focused?.optString("text")?.ifBlank { focused.optString("description") }.orEmpty()}")
    TextButton(onClick={ setup=!setup }) { Text("Companion setup") }
    if(setup) {
        Text("Use the identity and code shown in SkyDiveTV Companion on your TV. Remote pairing is separate.")
        OutlinedTextField(pin,{pin=it},label={Text("Full TV TLS fingerprint")})
        OutlinedTextField(code,{code=it},label={Text("TV companion code")})
        Button(onClick={agent.companion.connect(remote.tvHost,pin,code)},enabled=remote.tvHost.isNotBlank()) { Text("Authorize / reconnect companion") }
    }
    OutlinedTextField(command,{command=it},label={Text("TV instruction")})
    Row {
        Button(onClick={agent.execute(command)},enabled=authorised && remote.ready && state !in listOf("OBSERVING","EXECUTING","WAITING")) { Text("Execute") }
        Button(onClick={agent.stop()}) { Text("Stop") }
    }
    Text("$state · $activity")
    log.takeLast(6).forEach { Text(it) }
    Text("Microphone · Stage 2")
}
