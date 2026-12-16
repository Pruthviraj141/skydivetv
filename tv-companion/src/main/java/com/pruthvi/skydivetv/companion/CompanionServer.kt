package com.pruthvi.skydivetv.companion

import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import org.java_websocket.server.DefaultSSLWebSocketServerFactory
import org.json.JSONObject
import java.net.InetSocketAddress
import java.security.KeyStore
import java.util.UUID
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

class CompanionServer(private val service: ObserverService) : WebSocketServer(InetSocketAddress(6470)) {
    val fingerprint: String
    @Volatile var approvalPending = false
        private set
    private var pendingPhone: WebSocket? = null
    private val prefs = service.getSharedPreferences("companion", 0)
    private var phone: WebSocket? = null
    @Volatile var status = "Starting"
    @Volatile var active = false
    val authorised get() = phone?.isOpen == true
    init {
        CertManager.generateIfNeeded()
        fingerprint = CertManager.fingerprint(CertManager.certificate())
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, null) }
        val tls = SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
        setWebSocketFactory(DefaultSSLWebSocketServerFactory(tls))
        connectionLostTimeout = 20
        isReuseAddr = true
    }
    /** Physical TV approval is the only way to authorize a new phone. */
    @Synchronized fun approvePending(): Boolean {
        val conn = pendingPhone?.takeIf { it.isOpen } ?: return false
        val token = UUID.randomUUID().toString() + UUID.randomUUID().toString()
        prefs.edit().putString("token", token).apply()
        phone?.takeIf { it != conn }?.close()
        phone = conn; pendingPhone = null; approvalPending = false
        status = "Phone authorised"
        conn.send(JSONObject().put("type", "authorised").put("token", token).toString())
        service.handler.post { service.observe(true) }
        return true
    }
    override fun onStart() { status = "Waiting for phone on port 6470" }
    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        // Only local unicast peers; never a public listener intended for port forwarding.
        if (!conn.remoteSocketAddress.address.isSiteLocalAddress && !conn.remoteSocketAddress.address.isLinkLocalAddress) { conn.close(1008, "Local network only"); return }
        conn.send(JSONObject().put("type", "hello").put("accessibility", true).toString())
        service.handler.postDelayed({ if (conn != phone) conn.close(1008, "Authorization timeout") }, 180000)
    }
    override fun onMessage(conn: WebSocket, message: String) {
        if (message.length > 32768) { conn.close(1009, "Request too large"); return }
        try {
            val msg = JSONObject(message)
            if (msg.optString("type") == "auth") {
                val token = prefs.getString("token", null)
                val supplied = msg.optString("token")
                if (token != null && supplied == token) {
                    phone?.takeIf { it != conn }?.close(); phone = conn; status = "Phone authorised"
                    conn.send(JSONObject().put("type", "authorised").put("token", token).toString())
                    service.handler.post { service.observe(true) }
                } else if (supplied.isBlank()) {
                    pendingPhone?.takeIf { it != conn }?.close()
                    pendingPhone = conn; approvalPending = true
                    status = "Phone approval requested — open Companion on TV and select Allow"
                    conn.send(JSONObject().put("type", "approval_pending").toString())
                } else { conn.close(1008, "Saved phone authorization rejected; approve again on TV") }
                return
            }
            if (conn != phone) { conn.close(1008, "Authorization required"); return }
            service.handler.post { service.request(msg) }
        } catch (e: Exception) { conn.send(JSONObject().put("type", "error").put("error", e.message).toString()) }
    }
    override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
        if (pendingPhone == conn) { pendingPhone = null; approvalPending = false; status = "Approval request ended" }
        if (phone == conn) { phone = null; active = false; status = "Disconnected: $reason" }
    }
    override fun onError(conn: WebSocket?, ex: Exception) { status = "Connection error: ${ex.message}"; android.util.Log.e("SkyDiveCompanion", status, ex) }
    fun send(msg: JSONObject) { phone?.takeIf { it.isOpen }?.send(msg.toString()) }
    fun shutdown() { active = false; pendingPhone?.close(); pendingPhone = null; phone?.close(); phone = null; Thread { runCatching { stop(1000) } }.start() }
}
