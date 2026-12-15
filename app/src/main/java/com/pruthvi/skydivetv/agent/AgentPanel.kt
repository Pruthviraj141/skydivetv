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
    DisposableEffect(Unit) {
        agent.onInterrupt={ transcriptionJob?.cancel(); voice.cancel() }
        val owner=context as? androidx.lifecycle.LifecycleOwner
        val observer=androidx.lifecycle.LifecycleEventObserver { _,event -> if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP) { transcriptionJob?.cancel(); voice.cancel(); agent.stop() } }
        owner?.lifecycle?.addObserver(observer)
        onDispose { agent.onInterrupt=null; transcriptionJob?.cancel(); voice.close(); owner?.lifecycle?.removeObserver(observer) }
    }
    var provider by remember { mutableStateOf("Android") }
    var language by remember { mutableStateOf("Automatic") }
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
    var code by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var setup by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var keyEntry by remember { mutableStateOf("") }
    var keySlot by remember { mutableStateOf(agent.groq.primary) }
    var groqEnabled by remember { mutableStateOf(agent.groq.enabled) }
    var backupEnabled by remember { mutableStateOf(agent.groq.backups) }
    var visionEnabled by remember { mutableStateOf(agent.groq.cloudVision) }
    var advanced by remember { mutableStateOf(agent.groq.advancedModel) }
    var visionModel by remember { mutableStateOf(agent.groq.visionModel) }
    var validation by remember { mutableStateOf("") }
    val cloudDiagnostics by agent.groq.diagnostics.collectAsState()
    val currentGoal by agent.currentGoal.collectAsState()
    var intentModel by remember { mutableStateOf(agent.groq.model) }
    LaunchedEffect(partial) { if(partial.isNotBlank()) command=partial }
    Text("SkyDiveTV Agent",style=MaterialTheme.typography.titleLarge)
    Text(status)
    Text("Accessibility: ${if(authorised) "enabled" else "unknown / disconnected"}")
    Text("Application: ${screen?.optString("packageName").orEmpty()}")
    val nodes=screen?.optJSONArray("nodes")
    val focused=nodes?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optBoolean("focused") } }
    Text("Focus: ${focused?.optString("text")?.ifBlank { focused.optString("description") }.orEmpty()}")
    if(remote.ready && !authorised) {
        Text(if(remote.companionPin.isBlank()) "Open SkyDiveTV Companion on the TV and enable its Accessibility service. Keep both devices on the same Wi-Fi." else "Open SkyDiveTV Companion on the TV, then enter its six-digit approval code once.")
        if(remote.companionPin.isNotBlank()) {
            OutlinedTextField(code,{code=it.filter(Char::isDigit).take(6)},label={Text("Companion approval code")},singleLine=true)
            Button(onClick={remote.authoriseCompanion(code);code=""},enabled=code.length==6) { Text("Connect agent") }
        }
    }
    TextButton(onClick={settings=!settings}) { Text("Voice and Groq settings") }
    if(settings) {
        Row { listOf("Android","Groq").forEach { choice -> TextButton(onClick={provider=choice}) { Text(if(provider==choice) "✓ $choice" else choice) } } }
        Text("Groq audio sends your recording to Groq only when Groq mode is selected.")
        Text("Recognition language")
        Row { listOf("Automatic","en-IN","hi-IN","mr-IN").forEach { option -> TextButton(onClick={language=option}) { Text(if(language==option) "✓ $option" else option) } } }
        Row { Checkbox(checked=groqEnabled,onCheckedChange={groqEnabled=it; agent.groq.enabled=it}); Text("Use Groq for unclear instructions") }
        Row { (1..4).forEach { slot -> TextButton(onClick={keySlot=slot; keyEntry=""}) { Text("Key $slot${if(agent.groq.hasKey(slot)) " saved" else ""}") } } }
        OutlinedTextField(keyEntry,{keyEntry=it},label={Text("Masked key $keySlot, or paste KEY=value lines")},visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation())
        Button(onClick={
            val keys=keyEntry.lines().map { it.substringAfter('=',it).trim() }.filter { it.isNotBlank() }
            if(keys.size>1) keys.take(4).forEachIndexed { i,value -> agent.groq.saveKey(value,i+1) } else agent.groq.saveKey(keyEntry,keySlot)
            keyEntry=""; validation="Keys encrypted and saved"
        },enabled=keyEntry.isNotBlank()) { Text("Save keys") }
        TextButton(onClick={agent.groq.primary=keySlot; validation="Primary key $keySlot"}) { Text("Use key $keySlot as primary") }
        Row { Checkbox(backupEnabled,{backupEnabled=it; agent.groq.backups=it}); Text("Authorize backups on authentication failure only") }
        Row { Checkbox(visionEnabled,{visionEnabled=it; agent.groq.cloudVision=it}); Text("Allow cloud screenshots: send eligible TV images to Groq") }
        OutlinedTextField(advanced,{advanced=it; agent.groq.advancedModel=it},label={Text("Recovery model")})
        OutlinedTextField(visionModel,{visionModel=it; agent.groq.visionModel=it},label={Text("Vision model")})
        Button(onClick={uiScope.launch { validation=runCatching { agent.groq.validateModels() }.getOrElse { it.message.orEmpty() } }}) { Text("Validate credentials / models") }
        Text(validation); Text(cloudDiagnostics)
        OutlinedTextField(intentModel,{intentModel=it; agent.groq.model=it},label={Text("Intent model")})

    }
    Text("Voice: $voiceState ${if(voiceError.isNotBlank()) "· $voiceError" else ""}")
    if(voiceState=="FAILED" && provider=="Android" && agent.groq.hasKey()) TextButton(onClick={provider="Groq"}) { Text("Retry with Groq audio (uploads recording)") }
    Row {
        Button(onClick={
            if(voiceState=="LISTENING") {
                if(provider=="Groq") { val file=voice.finishGroq(); val id=voice.sessionId; if(file!=null) transcriptionJob=uiScope.launch {
                    try { voice.setGroqResult(agent.groq.transcribe(file),id) } catch(e:kotlinx.coroutines.CancellationException) { throw e } catch(e:Exception) { voice.setGroqError(e.message ?: "Transcription failed") } finally { file.delete() }
                } } else voice.finish()
            } else {
                transcriptionJob?.cancel(); agent.stop()
                if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) { if(provider=="Groq") voice.startGroq() else voice.start(language) }
                else permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) { Text(if(voiceState=="LISTENING") "Finish speech" else "🎙 Speak") }
        Button(onClick={transcriptionJob?.cancel(); voice.cancel()}) { Text("Cancel voice") }
    }
    if(partial.isNotBlank()) Text("Heard: $partial")
    OutlinedTextField(command,{command=it},label={Text("Edit or type TV instruction")})
    Row {
        Button(onClick={transcriptionJob?.cancel(); voice.cancel(); agent.execute(command)},enabled=remote.ready && command.isNotBlank()) { Text("Execute") }
        Button(onClick={transcriptionJob?.cancel(); voice.cancel(); agent.stop()}) { Text("Stop") }
    }
    Text(currentGoal)
    Text("$state · $activity")
    log.takeLast(6).forEach { Text(it) }
}
