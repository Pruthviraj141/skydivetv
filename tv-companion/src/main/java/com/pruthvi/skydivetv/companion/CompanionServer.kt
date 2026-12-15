package com.pruthvi.skydivetv.companion

import android.os.SystemClock
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.java_websocket.server.DefaultSSLWebSocketServerFactory
import org.json.JSONObject
import java.net.InetSocketAddress
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

class CompanionServer(private val service: ObserverService) : WebSocketServer(InetSocketAddress(6470)) {
    val fingerprint: String
    @Volatile var code = ""
        private set
    private var expiry = 0L
    private val prefs = service.getSharedPreferences("companion", 0)
    private var phone: WebSocket? = null
    @Volatile var status = "Starting"
    @Volatile var active = false
    val authorised get() = phone?.isOpen == true
    private var failures = 0
    init {
        newCode()
        CertManager.generateIfNeeded()
        fingerprint = CertManager.fingerprint(CertManager.certificate())
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, null) }
        val tls = SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
        setWebSocketFactory(DefaultSSLWebSocketServerFactory(tls))
        connectionLostTimeout = 20
        isReuseAddr = true
    }
    @Synchronized fun newCode() {
        code = (SecureRandom().nextInt(900000) + 100000).toString()
        expiry = SystemClock.elapsedRealtime() + 300000
        failures = 0
    }
    override fun onStart() { status = "Waiting for phone on port 6470" }
    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        // Only local unicast peers; never a public listener intended for port forwarding.
        if (!conn.remoteSocketAddress.address.isSiteLocalAddress && !conn.remoteSocketAddress.address.isLinkLocalAddress) { conn.close(1008, "Local network only"); return }
        conn.send(JSONObject().put("type", "hello").put("accessibility", true).toString())
        service.handler.postDelayed({ if (conn != phone) conn.close(1008, "Authorization timeout") }, 120000)
    }
    override fun onMessage(conn: WebSocket, message: String) {
        if (message.length > 32768) { conn.close(1009, "Request too large"); return }
        try {
            val msg = JSONObject(message)
            if (msg.optString("type") == "auth") {
                val token = prefs.getString("token", null)
                val supplied = msg.optString("token")
                val codeValid = failures < 5 && SystemClock.elapsedRealtime() < expiry && msg.optString("code") == code
                if ((token != null && supplied == token) || (token == null && codeValid)) {
                    val saved = token ?: UUID.randomUUID().toString().also { prefs.edit().putString("token", it).apply() }
                    phone?.takeIf { it != conn }?.close(); phone = conn; status = "Phone authorised"
                    conn.send(JSONObject().put("type", "authorised").put("token", saved).toString())
                    service.handler.post { service.observe(true) }
                } else { failures++; conn.close(1008, "Authorization rejected; restart or forget phone on TV") }
                return
            }
            if (conn != phone) { conn.close(1008, "Authorization required"); return }
            service.handler.post { service.request(msg) }
        } catch (e: Exception) { conn.send(JSONObject().put("type", "error").put("error", e.message).toString()) }
    }
    override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
        if (phone == conn) { phone = null; active = false; status = "Disconnected: $reason" }
    }
    override fun onError(conn: WebSocket?, ex: Exception) { status = "Connection error: ${ex.message}"; android.util.Log.e("SkyDiveCompanion", status, ex) }
    fun send(msg: JSONObject) { phone?.takeIf { it.isOpen }?.send(msg.toString()) }
    fun shutdown() { active = false; phone?.close(); phone = null; Thread { runCatching { stop(1000) } }.start() }
}
