package com.pruthvi.skydivetv.companion

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import android.util.Base64
import java.io.ByteArrayOutputStream

class ObserverService : AccessibilityService() {
    companion object { @Volatile var instance: ObserverService? = null }
    val handler = Handler(Looper.getMainLooper())
    var server: CompanionServer? = null
    private var advertisement: NsdManager.RegistrationListener? = null
    @Volatile private var revision = 0L
    private var signature = ""
    private var latest = JSONObject()
    private var generation = 0L
    private var capturedGeneration = -1L
    private var lastShot = 0L
    private val extract = Runnable { observe(false) }
    override fun onServiceConnected() { instance = this; startEndpoint() }
    fun startEndpoint() {
        if (server != null) return
        runCatching {
            server = CompanionServer(this).also { it.start() }
            val nsd = getSystemService(NsdManager::class.java)
            val info = NsdServiceInfo().apply {
                serviceName = "SkyDiveTV Companion"
                serviceType = "_skydivetv._tcp"
                port = 6470
                setAttribute("fp", server!!.fingerprint)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { android.util.Log.e("SkyDiveCompanion", "mDNS registration failed: $errorCode") }
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            }
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            advertisement = listener
        }.onFailure { android.util.Log.e("SkyDiveCompanion", "Endpoint startup failed", it) }
    }
    fun stopEndpoint() {
        advertisement?.let { listener -> runCatching { getSystemService(NsdManager::class.java).unregisterService(listener) } }
        advertisement = null
        server?.shutdown(); server = null; handler.removeCallbacks(extract)
    }
    fun forgetPhone() { stopEndpoint(); getSharedPreferences("companion",0).edit().clear().apply(); startEndpoint() }
    override fun onDestroy() { stopEndpoint(); instance = null; super.onDestroy() }
    override fun onInterrupt() { server?.active = false }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        generation++
        if (server?.authorised != true) return
        handler.removeCallbacks(extract)
        val focusEvent = event?.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED || event?.eventType == AccessibilityEvent.TYPE_VIEW_SELECTED
        handler.postDelayed(extract, if (server?.active != true) 350 else if (focusEvent) 45 else 90)
    }
    private fun walk(node: AccessibilityNodeInfo, path: String, depth: Int, budget: IntArray, visit: (AccessibilityNodeInfo, String, String?) -> Unit) {
        if (depth > 18 || budget[0]++ >= 240) return
        visit(node, path, path.substringBeforeLast('.', "").takeIf { it.isNotEmpty() })
        for (i in 0 until node.childCount.coerceAtMost(60)) {
            if (budget[0]>=240) break
            val child = node.getChild(i) ?: continue
            try { walk(child, "$path.$i", depth+1, budget, visit) } finally { child.recycle() }
        }
    }
    fun observe(force: Boolean) {
        if (server?.authorised != true) return
        val start = SystemClock.elapsedRealtime()
        val root = rootInActiveWindow ?: windows.firstOrNull { it.isFocused }?.root
        val inputFocus = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val accessibilityFocus = root?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        val nodes = JSONArray()
        var focused: String? = null
        var accessibilityFocusedId: String? = null
        val dm = resources.displayMetrics
        val state = JSONObject().put("packageName", root?.packageName?.toString()).put("windowId",root?.windowId ?: -1).put("screenWidth",dm.widthPixels).put("screenHeight",dm.heightPixels)
        val windowInfo = JSONArray()
        windows.take(8).forEach { w -> val b = Rect(); w.getBoundsInScreen(b); windowInfo.put(JSONObject().put("id",w.id).put("type",w.type).put("active",w.isActive).put("focused",w.isFocused).put("bounds",JSONArray(listOf(b.left,b.top,b.right,b.bottom)))) }
        state.put("windows",windowInfo)
        root?.let { try { walk(it,"n",0,intArrayOf(0)) { n,id,parent ->
            if (n.isVisibleToUser) {
                val b=Rect(); n.getBoundsInScreen(b)
                val sensitive = n.isPassword || n.isEditable
                val text = if (sensitive) "" else n.text?.toString()?.take(180).orEmpty()
                if (text.isNotBlank() || !n.contentDescription.isNullOrBlank() || n.isFocusable || n.isClickable || n.isScrollable || n.isEditable) {
                    val inputFocused = n == inputFocus || n.isFocused
                    val a11yFocused = n == accessibilityFocus || n.isAccessibilityFocused
                    if (inputFocused) focused=id
                    if (a11yFocused) accessibilityFocusedId=id
                    nodes.put(JSONObject().put("id",id).put("parentId",parent).put("text",text)
                        .put("description",if (sensitive) "" else n.contentDescription?.toString()?.take(180).orEmpty())
                        .put("resourceId",n.viewIdResourceName).put("className",n.className?.toString())
                        .put("bounds",JSONArray(listOf(b.left,b.top,b.right,b.bottom))).put("focused",inputFocused)
                        .put("accessibilityFocused",a11yFocused).put("selected",n.isSelected).put("focusable",n.isFocusable).put("visible",true).put("clickable",n.isClickable)
                        .put("scrollable",n.isScrollable).put("editable",n.isEditable).put("enabled",n.isEnabled)
                        .put("textLength",if(n.isEditable && !n.isPassword) n.text?.length ?: 0 else -1)
                        .put("collectionItem",n.collectionItemInfo!=null).put("row",n.collectionItemInfo?.rowIndex ?: -1).put("column",n.collectionItemInfo?.columnIndex ?: -1).put("password",n.isPassword).put("actions",JSONArray(n.actionList.map { a -> a.id })))
                }
            }
        } } finally { it.recycle() } }
        inputFocus?.recycle(); accessibilityFocus?.recycle()
        state.put("focusedNodeId",focused).put("accessibilityFocusedNodeId",accessibilityFocusedId).put("nodes",nodes).put("accessibility",true)
        val next = state.toString()
        if (next != signature) { revision++; signature=next }
        capturedGeneration=generation
        state.put("revision",revision).put("timestamp",System.currentTimeMillis()).put("type","screen")
        latest=state
        if (force || next != lastSent) { lastSent=next; server?.send(state) }
        android.util.Log.d("SkyDiveCompanion","observe ${SystemClock.elapsedRealtime()-start}ms revision=$revision")
    }
    private var lastSent = ""
    fun request(msg: JSONObject) {
        val id=msg.optString("id")
        fun result(status: String, error: String = "") { server?.send(JSONObject().put("type","result").put("id",id).put("status",status).put("error",error).put("revision",revision)) }
        try {
            when(msg.optString("action")) {
                "STOP" -> { server?.active=false; result("accepted") }
                "OBSERVE" -> { server?.active=msg.optBoolean("active",false); observe(true); result("accepted") }
                "SCREENSHOT" -> screenshot(id)
                "APPS" -> {
                    val intent=android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
                    val apps=JSONArray()
                    packageManager.queryIntentActivities(intent,0).take(80).forEach { apps.put(JSONObject().put("name",it.loadLabel(packageManager)).put("packageName",it.activityInfo.packageName)) }
                    server?.send(JSONObject().put("type","apps").put("id",id).put("apps",apps))
                }
                "OPEN_APP" -> {
                    val pkg=msg.getString("packageName")
                    val launch=packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: throw IllegalStateException("No installed TV launch intent")
                    startActivity(launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); result("accepted")
                }
                else -> {
                    observe(false)
                    if (msg.getLong("revision") != revision || capturedGeneration != generation) { result("failed","Stale screen; observe again"); return }
                    val root=rootInActiveWindow ?: throw IllegalStateException("No accessible window")
                    var accepted=false
                    try { walk(root,"n",0,intArrayOf(0)) { n,path,_ ->
                        if (path==msg.optString("nodeId") && n.isVisibleToUser && n.isEnabled && !n.isPassword) {
                            val action=when(msg.optString("action")) {
                                "CLICK_NODE" -> AccessibilityNodeInfo.ACTION_CLICK
                                "FOCUS_NODE" -> AccessibilityNodeInfo.ACTION_FOCUS
                                "SCROLL_FORWARD" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                                "SCROLL_BACKWARD" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                                "TYPE_TEXT" -> AccessibilityNodeInfo.ACTION_SET_TEXT
                                else -> 0
                            }
                            if (n.actionList.any { it.id==action }) accepted=n.performAction(action,android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,msg.optString("text")) })
                        }
                    } } finally { root.recycle() }
                    result(if (accepted) "accepted" else "failed",if (accepted) "" else "Node action unsupported or target unavailable")
                }
            }
        } catch(e: Exception) { result("failed", e.message ?: "Action failed") }
    }
    private fun screenshot(id: String) {
        if (android.os.Build.VERSION.SDK_INT < 30) {
            server?.send(JSONObject().put("type","screenshot").put("id",id).put("error","Screenshot unsupported: Android 11 / API 30 required; accessibility observation remains available"))
            return
        }
        val now=SystemClock.elapsedRealtime()
        if (now-lastShot < 1000) { server?.send(JSONObject().put("type","screenshot").put("id",id).put("error","Capture throttled")); return }
        lastShot=now
        observe(true)
        val rev=revision
        ScreenshotApi30.capture(this,id,rev,{ rev == revision }) { server?.send(it) }

    }
}
