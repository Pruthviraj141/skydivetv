package com.pruthvi.skydivetv.agent

import android.graphics.BitmapFactory
import android.util.Base64
import android.view.KeyEvent
import com.pruthvi.skydivetv.TvController
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

class AgentController(val companion: CompanionClient, private val remote: TvController, private val scope: CoroutineScope) {
    val state=MutableStateFlow("IDLE")
    val activity=MutableStateFlow("")
    val log=MutableStateFlow<List<String>>(emptyList())
    val ocr=MutableStateFlow("")
    private var task: Job?=null
    private var actions=0
    private val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private fun note(text: String) { activity.value=text; log.value=(log.value+text).takeLast(12) }
    fun stop() { task?.cancel(); task=null; state.value="CANCELLED"; note("Stopped"); scope.launch { runCatching { companion.request("STOP") } } }
    fun close() { stop(); recognizer.close(); companion.close() }
    fun execute(instruction: String) {
        stop()
        task=scope.launch {
            val started=android.os.SystemClock.elapsedRealtime(); actions=0
            try {
                withTimeout(60000) {
                    check(remote.ready) { "TV remote is disconnected" }
                    observe()
                    val input=instruction.trim()
                    check(input.isNotBlank()) { "Enter a command" }
                    check(!Regex("(?i)\\b(buy|purchase|subscribe|payment|account|uninstall|reset|permission|password|allow|grant|install|delete|remove)\\b").containsMatchIn(input)) { "Sensitive task requires manual control and explicit confirmation" }
                    when {
                        input.equals("Read the current screen",true) -> read()
                        input.startsWith("type ",true) -> type(input.substring(5).removeSurrounding("\""))
                        input.startsWith("open youtube and search for ",true) -> { open("YouTube"); select("Search"); type(input.substring("open youtube and search for ".length)); note("Search text entered; submission requires another explicit action") }
                        input.startsWith("open ",true) -> open(input.substring(5))
                        input.startsWith("select ",true) -> select(input.substring(7))
                        input.startsWith("click ",true) -> select(input.substring(6))
                        input.startsWith("scroll ",true) -> {
                            val match=Regex("(?i)scroll (up|down|left|right)(?: (one|two|three|[1-9]) times?)?").matchEntire(input) ?: error("Use scroll down, or scroll down three times")
                            val count=when(match.groupValues[2].lowercase()) { "","one"->1; "two"->2; "three"->3; else->match.groupValues[2].toInt() }
                            repeat(count) { key(match.groupValues[1].uppercase()) }
                        }
                        else -> key(when(input.lowercase()) { "go home"->"HOME"; "go back"->"BACK"; else->input.uppercase().replace(' ','_') })
                    }
                }
                state.value="COMPLETED"; note("Completed with observed evidence")
            } catch(e: CancellationException) { state.value="CANCELLED"; note("Cancelled or task time limit reached") }
            catch(e: Exception) { state.value="FAILED"; note(e.message ?: "Task failed") }
            finally { runCatching { withContext(NonCancellable) { withTimeout(1000) { companion.request("STOP") } } }; android.util.Log.d("SkyDiveAgent","task ${android.os.SystemClock.elapsedRealtime()-started}ms") }
        }
    }
    suspend fun observe(): JSONObject {
        state.value="OBSERVING"
        companion.request("OBSERVE",JSONObject().put("active",true))
        check(companion.fresh) { "Screen observation stale or unavailable" }
        return companion.screen.value ?: error("No screen state")
    }
    private suspend fun change(before: JSONObject, predicate: (JSONObject)->Boolean = { it.optLong("revision") != before.optLong("revision") }): JSONObject? {
        state.value="WAITING"
        return withTimeoutOrNull(2200) { companion.screen.filterNotNull().first { predicate(it) } }
    }
    private suspend fun guard() { currentCoroutineContext().ensureActive(); check(remote.ready && companion.authorised.value) { "TV connection lost" }; check(++actions<=35) { "Action limit reached" }; state.value="EXECUTING" }
    suspend fun key(action: String) {
        val code=when(action) { "UP"->19; "DOWN"->20; "LEFT"->21; "RIGHT"->22; "OK"->23; "HOME"->3; "BACK"->4; "PLAY_PAUSE"->85; "VOLUME_UP"->24; "VOLUME_DOWN"->25; "MUTE"->91; else->error("Unsupported command: $action") }
        val before=observe(); guard(); note("Sending $action"); remote.executeAgentKey(code)
        val after=change(before)
        if (action in listOf("VOLUME_UP","VOLUME_DOWN","MUTE","PLAY_PAUSE")) { note("Command sent; result unknown without observable player/volume state"); error("Result unknown; use manual control to confirm") }
        check(after != null) { "$action sent; no observable change — result unknown" }
        note("$action: screen changed")
    }
    private fun nodes(s: JSONObject)=s.optJSONArray("nodes")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
    private fun label(n: JSONObject)=n.optString("text").ifBlank { n.optString("description") }
    private suspend fun node(action: String, n: JSONObject, s: JSONObject): Boolean {
        guard(); val r=companion.request(action,JSONObject().put("nodeId",n.getString("id")).put("revision",s.getLong("revision")))
        return r.optString("status")=="accepted"
    }
    suspend fun select(name: String) {
        val visited=mutableMapOf<String,Int>()
        repeat(16) {
            val s=observe(); val all=nodes(s)
            val matches=all.filter { it.optBoolean("enabled") && (label(it).equals(name,true) || label(it).contains(name,true)) }
            val exact=matches.filter { label(it).equals(name,true) }
            val target=(if (exact.isNotEmpty()) exact else matches).singleOrNull()
            if (target==null) { read(); error("Target '$name' absent or ambiguous; OCR provides text only, no verified focus") }
            check(!Regex("(?i)(purchase|subscribe|buy|payment|reset|uninstall|permission|account|allow|grant|delete|remove)").containsMatchIn(label(target))) { "Sensitive target requires manual confirmation" }
            val focused=all.firstOrNull { it.optBoolean("focused") }
            if (focused?.optString("id")==target.optString("id")) { key("OK"); return }
            note("Found ${label(target)}")
            if (target.optBoolean("clickable") && node("CLICK_NODE",target,s)) {
                check(change(s)!=null) { "Click accepted, result unknown" }; note("Click produced a screen transition"); return
            }
            if (node("FOCUS_NODE",target,s)) {
                val next=change(s) { it.optString("focusedNodeId")==target.optString("id") }
                if (next!=null) { key("OK"); return }
            }
            val current=focused ?: run { read(); error("No reliable focused item; stopping") }
            val signature=s.optString("packageName")+current.optString("id")+label(current)
            visited[signature]=(visited[signature]?:0)+1
            check(visited.getValue(signature)<=2) { "Focus stuck or cycling" }
            val a=current.getJSONArray("bounds"); val b=target.getJSONArray("bounds")
            val dx=(b.getInt(0)+b.getInt(2)-a.getInt(0)-a.getInt(2))/2
            val dy=(b.getInt(1)+b.getInt(3)-a.getInt(1)-a.getInt(3))/2
            key(if(abs(dx)>abs(dy)) { if(dx>0) "RIGHT" else "LEFT" } else { if(dy>0) "DOWN" else "UP" })
        }
        error("Target not reached within navigation limit")
    }
    suspend fun open(name: String) {
        val apps=companion.request("APPS").getJSONArray("apps")
        val matches=(0 until apps.length()).map { apps.getJSONObject(it) }.filter { it.getString("name").equals(name,true) || it.getString("packageName")==name }
        val app=matches.singleOrNull() ?: error("Installed TV app '$name' absent or ambiguous")
        val before=observe(); guard()
        val result=companion.request("OPEN_APP",JSONObject().put("packageName",app.getString("packageName")))
        check(result.optString("status")=="accepted") { result.optString("error") }
        check(change(before) { it.optString("packageName")==app.getString("packageName") }!=null) { "App launch accepted; active package not verified" }
        note("Verified app ${app.getString("name")}")
    }
    suspend fun type(text: String) {
        val before=observe(); guard()
        check(nodes(before).any { it.optBoolean("editable") && it.optBoolean("focused") }) { "No observable focused editable field; type manually" }
        remote.executeAgentText(text)
        // Editable contents are deliberately redacted by the observer.
        change(before); error("Text sent; field contents are private, result unknown")
    }
    suspend fun read() {
        val s=observe(); val text=nodes(s).map { label(it) }.filter { it.isNotBlank() }.distinct()
        if(text.isNotEmpty() && s.optString("focusedNodeId").isNotBlank()) { note(text.joinToString(" · ").take(1000)); return }
        val image=companion.request("SCREENSHOT")
        check(!image.has("error")) { image.optString("error") }
        val rev=image.getLong("revision")
        val bytes=Base64.decode(image.getString("jpeg"),Base64.NO_WRAP)
        val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: error("Invalid screenshot")
        try {
            val result=suspendCancellableCoroutine<com.google.mlkit.vision.text.Text> { cont ->
                recognizer.process(InputImage.fromBitmap(bitmap,0)).addOnSuccessListener { if(cont.isActive) cont.resume(it) }.addOnFailureListener { if(cont.isActive) cont.resumeWithException(it) }
            }
            check(companion.screen.value?.optLong("revision")==rev) { "OCR discarded: screen changed" }
            ocr.value=result.textBlocks.joinToString("\n") { b -> "${b.text} ${b.boundingBox}" }
            note("OCR (revision $rev, text evidence only): ${result.text.take(1000)}")
            check(result.text.isNotBlank()) { "Screen cannot currently be interpreted" }
        } finally { bitmap.recycle() }
    }
}
