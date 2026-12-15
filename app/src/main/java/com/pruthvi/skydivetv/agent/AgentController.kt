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
    val groq=GroqClient(remote.contextForAgent)
    var lastInstruction=""
    var lastSuccess=""
    val state=MutableStateFlow("IDLE")
    val activity=MutableStateFlow("")
    val log=MutableStateFlow<List<String>>(emptyList())
    val ocr=MutableStateFlow("")
    private var ocrRevision = -1L
    init { scope.launch { companion.screen.collect { if(it?.optLong("revision") != ocrRevision) ocr.value="" } } }
    private var task: Job?=null
    private var actions=0
    private val recognizer=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private fun note(text: String) { activity.value=text; log.value=(log.value+text).takeLast(12) }
    fun stop() { task?.cancel(); task=null; state.value="CANCELLED"; note("Stopped"); scope.launch { runCatching { companion.request("STOP") } } }
    fun close() { stop(); recognizer.close(); companion.close() }
    fun execute(instruction: String) {
        val previous=task
        task?.cancel()
        task=scope.launch {
            previous?.join()
            val started=android.os.SystemClock.elapsedRealtime(); actions=0
            try {
                state.value="INTERPRETING"; note("Understanding instruction")
                val input=instruction.trim(); check(input.isNotBlank()) { "Enter a command" }
                check(!Regex("(?i)\\b(buy|purchase|subscribe|payment|account|uninstall|reset|permission|password|allow|grant|install|delete|remove)\\b").containsMatchIn(input)) { "Sensitive task requires manual control" }
                val screen=companion.screen.value
                val app=screen?.optString("packageName").orEmpty()
                var goals=IntentParser.parse(input,app)
                if(goals.single().intent=="UNKNOWN" && groq.enabled && groq.hasKey()) {
                    val labels=screen?.optJSONArray("nodes")?.let { a -> (0 until minOf(a.length(),12)).joinToString(", ") { a.getJSONObject(it).optString("text") } }.orEmpty()
                    goals=listOf(groq.interpret(input,"app=$app labels=$labels"))
                }
                check(goals.none { it.intent=="UNKNOWN" }) { "Instruction unclear; edit it or enable Groq fallback" }
                lastInstruction=input
                withTimeout(60000) { goals.forEach { goal -> currentCoroutineContext().ensureActive(); runGoal(goal) } }
                lastSuccess=input; state.value="COMPLETED"; note("Instruction processed; see action result above")
            } catch(e: CancellationException) { state.value="CANCELLED"; note("Stopped") }
            catch(e: Exception) { state.value="FAILED"; note(e.message ?: "Task failed") }
            finally { android.util.Log.d("SkyDiveAgent","task ${android.os.SystemClock.elapsedRealtime()-started}ms") }
        }
    }
    private suspend fun runGoal(goal:AgentGoal) {
        if(goal.intent in listOf("STOP","CANCEL")) { stop(); return }
        check(remote.ready) { "TV remote disconnected" }
        when(goal.intent) {
            "GO_HOME" -> directKey(3,"Home")
            "GO_BACK" -> directKey(4,"Back")
            "VOLUME_UP" -> repeat(goal.count) { directKey(24,"Volume up") }
            "VOLUME_DOWN" -> repeat(goal.count) { directKey(25,"Volume down") }
            "MUTE" -> directKey(91,"Mute")
            "PLAY","PAUSE","PLAY_PAUSE" -> directKey(85,"Play/pause")
            "MOVE_FOCUS","SCROLL" -> repeat(goal.count) { key(goal.direction) }
            "OPEN_APP" -> open(goal.app)
            "SELECT_ITEM" -> select(goal.target)
            "TYPE_TEXT" -> type(goal.target)
            "READ_SCREEN" -> read()
            "SEARCH" -> { select("Search"); type(goal.query) }
            "PLAY_CONTENT","NEXT_ITEM","PREVIOUS_ITEM","CORRECT_TASK" -> error("${goal.intent} needs Stage 3 navigation or a visible target; no action taken")
            else -> error("Unsupported goal ${goal.intent}")
        }
    }
    private suspend fun directKey(code:Int,label:String) {
        currentCoroutineContext().ensureActive(); state.value="EXECUTING"; note(label)
        remote.executeAgentKey(code)
        note("$label command sent; TV result may be unobservable")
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
    suspend fun executeAction(action: String, target: String = ""): JSONObject? {
        when(action) {
            "OBSERVE" -> return observe()
            "WAIT_FOR_CHANGE" -> { val before=observe(); return change(before) }
            "STOP" -> { stop(); return null }
            "OPEN_APP" -> open(target)
            "TYPE_TEXT" -> type(target)
            "CLICK_NODE" -> select(target)
            "FOCUS_NODE" -> { val s=observe(); val n=nodes(s).singleOrNull { label(it).equals(target,true) } ?: error("Target absent or ambiguous"); check(node(action,n,s)) { "Focus rejected" } }
            "SCROLL_FORWARD" -> key("DOWN")
            "SCROLL_BACKWARD" -> key("UP")
            else -> key(action)
        }
        return companion.screen.value
    }
    private fun requireSafeScreen(s: JSONObject) {
        val visible=nodes(s).joinToString(" ") { label(it) }
        check(!Regex("(?i)(confirm purchase|payment method|credit card|factory reset|subscribe now|grant permission|switch account|uninstall app)").containsMatchIn(visible)) { "Sensitive screen: use manual control and explicit confirmation" }
    }
    private fun sensitive(text: String)=Regex("(?i)\\b(buy|purchase|subscribe|payment|account|reset|uninstall|grant|allow|delete|remove|install)\\b").containsMatchIn(text)
    suspend fun key(action: String) {
        val code=when(action) { "UP"->19; "DOWN"->20; "LEFT"->21; "RIGHT"->22; "OK"->23; "HOME"->3; "BACK"->4; "PLAY_PAUSE"->85; "VOLUME_UP"->24; "VOLUME_DOWN"->25; "MUTE"->91; else->error("Unsupported command: $action") }
        val before=observe()
        if(action=="OK") requireSafeScreen(before)
        if(action=="OK") check(!nodes(before).any { it.optBoolean("focused") && sensitive(label(it)) }) { "Sensitive action requires manual confirmation" }
        guard(); note("Sending $action"); remote.executeAgentKey(code)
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
            requireSafeScreen(s)
            note("Found ${label(target)}")
            if (target.optBoolean("clickable") && node("CLICK_NODE",target,s)) {
                check(change(s) { next -> next.optString("packageName")!=s.optString("packageName") ||
                    nodes(next).none { label(it).equals(label(target),true) } ||
                    nodes(next).any { it.optBoolean("focused") && !label(it).equals(label(target),true) }
                }!=null) { "Click accepted, expected transition unconfirmed" }; note("Click produced an observed transition"); return
            }
            if (node("FOCUS_NODE",target,s)) {
                val next=change(s) { nodes(it).any { n -> n.optBoolean("focused") && label(n).equals(label(target),true) && n.optString("resourceId")==target.optString("resourceId") } }
                if (next!=null) { key("OK"); return }
            }
            if(companion.screen.value?.optLong("revision") != s.optLong("revision")) return@repeat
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
        val field=nodes(before).firstOrNull { it.optBoolean("editable") && it.optBoolean("focused") && !it.optBoolean("password") } ?: error("No observable focused editable field; type manually")
        val expected: Int
        if(remote.imeAvailable) { remote.executeAgentText(text); expected=field.optInt("textLength",0)+text.length }
        else {
            val result=companion.request("TYPE_TEXT",JSONObject().put("revision",before.getLong("revision")).put("nodeId",field.getString("id")).put("text",text))
            check(result.optString("status")=="accepted") { result.optString("error") }; expected=text.length
        }
        check(change(before) { s -> nodes(s).any { it.optBoolean("editable") && it.optBoolean("focused") && it.optInt("textLength",-1)==expected } } != null) { "Text sent; resulting field length not verified" }
        note("Verified editable field length changed as expected; contents remain private")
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
            val result=kotlin.coroutines.suspendCoroutine<com.google.mlkit.vision.text.Text> { cont ->
                recognizer.process(InputImage.fromBitmap(bitmap,0)).addOnSuccessListener { cont.resume(it) }.addOnFailureListener { cont.resumeWithException(it) }
            }
            currentCoroutineContext().ensureActive()
            check(companion.screen.value?.optLong("revision")==rev) { "OCR discarded: screen changed" }
            ocrRevision=rev
            ocr.value=result.textBlocks.joinToString("\n") { b -> "${b.text} ${b.boundingBox}" }
            note("OCR (revision $rev, text evidence only): ${result.text.take(1000)}")
            check(result.text.isNotBlank()) { "Screen cannot currently be interpreted" }
        } finally { bitmap.recycle() }
    }
}
