package com.pruthvi.skydivetv.agent

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import com.pruthvi.skydivetv.TvController

@Composable
fun AgentPanel(remote: TvController) {
    val agent=remote.agent
    val context=LocalContext.current
    val uiScope=rememberCoroutineScope()
    var transcriptionJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val voice=remember { VoiceController(context) { agent.execute(it) } }
    DisposableEffect(Unit) { onDispose { voice.close() } }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if(ok) { if(provider=="Groq") voice.startGroq() else voice.start(language) } }
    val status by agent.companion.status.collectAsState()
    val screen by agent.companion.screen.collectAsState()
    val state by agent.state.collectAsState()
    val activity by agent.activity.collectAsState()
    val log by agent.log.collectAsState()
    val authorised by agent.companion.authorised.collectAsState()
    val voiceState by voice.state.collectAsState()
    val partial by voice.transcript.collectAsState()
    val voiceError by voice.error.collectAsState()
    var pin by remember { mutableStateOf(agent.companion.savedPin()) }
    var code by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var setup by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var keyEntry by remember { mutableStateOf("") }
    var intentModel by remember { mutableStateOf(agent.groq.model) }
    var provider by remember { mutableStateOf("Android") }
    var language by remember { mutableStateOf("Automatic") }
    LaunchedEffect(partial) { if(partial.isNotBlank()) command=partial }
    LaunchedEffect(remote.ready,remote.tvHost) { if(remote.ready && remote.tvHost.isNotBlank() && pin.isNotBlank()) agent.companion.connect(remote.tvHost,pin,"") }
    Text("Agent · Stage 2",style=MaterialTheme.typography.titleLarge)
    Text(status)
    Text("Accessibility: ${if(authorised) "enabled" else "unknown / disconnected"}")
    Text("Application: ${screen?.optString("packageName").orEmpty()}")
    val nodes=screen?.optJSONArray("nodes")
    val focused=nodes?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optBoolean("focused") } }
    Text("Focus: ${focused?.optString("text")?.ifBlank { focused.optString("description") }.orEmpty()}")
    TextButton(onClick={setup=!setup}) { Text("Companion setup") }
    if(setup) {
        OutlinedTextField(pin,{pin=it},label={Text("Full TV TLS fingerprint")})
        OutlinedTextField(code,{code=it},label={Text("TV companion code")})
        Button(onClick={agent.companion.connect(remote.tvHost,pin,code)},enabled=remote.tvHost.isNotBlank()) { Text("Authorize / reconnect companion") }
    }
    TextButton(onClick={settings=!settings}) { Text("Voice and Groq settings") }
    if(settings) {
        Row { listOf("Android","Groq").forEach { choice -> TextButton(onClick={provider=choice}) { Text(if(provider==choice) "✓ $choice" else choice) } } }
        Text("Groq audio sends your recording to Groq only when Groq mode is selected.")
        Text("Recognition language")
        Row { listOf("Automatic","en-IN","hi-IN","mr-IN").forEach { option -> TextButton(onClick={language=option}) { Text(if(language==option) "✓ $option" else option) } } }
        Row { Checkbox(checked=agent.groq.enabled,onCheckedChange={agent.groq.enabled=it}); Text("Use Groq for unclear instructions") }
        OutlinedTextField(keyEntry,{keyEntry=it},label={Text(if(agent.groq.hasKey()) "Groq key saved (enter to replace)" else "Groq API key")},visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation())
        Button(onClick={agent.groq.saveKey(keyEntry); keyEntry=""},enabled=keyEntry.isNotBlank()) { Text("Save key") }
        OutlinedTextField(intentModel,{intentModel=it; agent.groq.model=it},label={Text("Intent model")})

    }
    Text("Voice: $voiceState ${if(voiceError.isNotBlank()) "· $voiceError" else ""}")
    Row {
        Button(onClick={
            if(voiceState=="LISTENING") {
                if(provider=="Groq") { val file=voice.finishGroq(); if(file!=null) transcriptionJob=uiScope.launch {
                    try { voice.setGroqResult(agent.groq.transcribe(file)) } catch(e:Exception) { voice.setGroqError(e.message ?: "Transcription failed") } finally { file.delete() }
                } } else voice.finish()
            } else {
                agent.stop()
                if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) { if(provider=="Groq") voice.startGroq() else voice.start(language) }
                else permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) { Text(if(voiceState=="LISTENING") "Finish speech" else "🎙 Speak") }
        Button(onClick={transcriptionJob?.cancel(); voice.cancel()}) { Text("Cancel voice") }
    }
    if(partial.isNotBlank()) Text("Heard: $partial")
    OutlinedTextField(command,{command=it},label={Text("Edit or type TV instruction")})
    Row {
        Button(onClick={voice.cancel(); agent.execute(command)},enabled=remote.ready && command.isNotBlank()) { Text("Execute") }
        Button(onClick={transcriptionJob?.cancel(); voice.cancel(); agent.stop()}) { Text("Stop") }
    }
    Text("$state · $activity")
    log.takeLast(6).forEach { Text(it) }
}
