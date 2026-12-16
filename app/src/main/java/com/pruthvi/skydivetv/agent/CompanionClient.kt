package com.pruthvi.skydivetv.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.json.JSONObject
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class CompanionClient(context: Context, private val scope: CoroutineScope) {
    val status=MutableStateFlow("Companion disconnected")
    val screen=MutableStateFlow<JSONObject?>(null)
    val authorised=MutableStateFlow(false)
    private val prefs=context.getSharedPreferences("agent_identity",0)
    private var socket: WebSocketClient?=null
    private var connection: Job?=null
    val connecting get() = connection?.isActive == true
    private val pending=ConcurrentHashMap<String,CompletableDeferred<JSONObject>>()
    private var receivedAt=0L
    val fresh get()=authorised.value && android.os.SystemClock.elapsedRealtime()-receivedAt < 5000
    private fun key(): SecretKey {
        val store=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (store.getKey("agent_token",null) as? SecretKey) ?: KeyGenerator.getInstance("AES","AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("agent_token",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun saveToken(token: String, identity: String) {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE,key())
        prefs.edit().putString("token_$identity",Base64.encodeToString(cipher.iv+cipher.doFinal(token.toByteArray()),Base64.NO_WRAP)).apply()
    }
    private fun token(identity: String): String = runCatching {
        val data=Base64.decode(prefs.getString("token_$identity","").orEmpty(),Base64.NO_WRAP)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data.copyOfRange(0,12)))
        String(cipher.doFinal(data.copyOfRange(12,data.size)))
    }.getOrDefault("")
    fun connect(host: String, fingerprint: String, identity: String) {
        close()
        val pin=fingerprint.replace(":","").replace(" ","").uppercase()
        if (!pin.matches(Regex("[0-9A-F]{64}"))) { status.value="Enter the full SHA-256 fingerprint shown on TV"; return }
        if (prefs.getString("pin_$identity","") != pin) {
            if (prefs.getString("pin","") == pin && prefs.contains("token"))
                prefs.edit().putString("token_$identity",prefs.getString("token","")).apply()
            else if (prefs.getString("pin_$identity","").orEmpty().isBlank()) {
                val old = prefs.all.entries.firstOrNull { it.key.startsWith("pin_") && it.value == pin }
                old?.let { prefs.getString("token_${it.key.removePrefix("pin_")}",null) }?.let { prefs.edit().putString("token_$identity",it).apply() }
            }
            else prefs.edit().remove("token_$identity").apply()
        }
        prefs.edit().putString("pin_$identity",pin).apply()
        connection=scope.launch(Dispatchers.IO) {
            var delayMs=1000L
            while(isActive) {
                val ended=CompletableDeferred<Unit>()
                status.value="Connecting to companion $host:6470"
                val trust=object : X509TrustManager {
                    override fun getAcceptedIssuers()= emptyArray<X509Certificate>()
                    override fun checkClientTrusted(chain: Array<out X509Certificate>, type: String) { throw java.security.cert.CertificateException("Client certificates not accepted") }
                    override fun checkServerTrusted(chain: Array<out X509Certificate>, type: String) {
                        val actual=MessageDigest.getInstance("SHA-256").digest(chain.first().encoded).joinToString("") { "%02X".format(it) }
                        if (actual != pin) throw java.security.cert.CertificateException("Companion fingerprint mismatch")
                        chain.first().checkValidity()
                    }
                }
                val tls=SSLContext.getInstance("TLS").apply { init(null,arrayOf(trust),null) }
                val client=object : WebSocketClient(URI("wss://$host:6470")) {
                    // The explicitly approved certificate pin replaces DNS hostname authentication for local IPs.
                    override fun onSetSSLParameters(parameters: javax.net.ssl.SSLParameters) { parameters.endpointIdentificationAlgorithm="" }
                    override fun onOpen(handshake: ServerHandshake) { send(JSONObject().put("type","auth").put("token",token(identity)).toString()) }
                    override fun onMessage(text: String) {
                        if (this@CompanionClient.socket !== this) return
                        if (text.length>2500000) { close(); return }
                        runCatching {
                            val m=JSONObject(text)
                            when(m.optString("type")) {
                                "authorised" -> { saveToken(m.getString("token"),identity); authorised.value=true; status.value="Companion authorised · accessibility enabled" }
                                "approval_pending" -> status.value="Open SkyDiveTV Companion on the TV and select Allow this phone"
                                "screen" -> { ScreenState.parse(m); screen.value=m; receivedAt=android.os.SystemClock.elapsedRealtime() }
                                "error" -> status.value=m.optString("error")
                            }
                            pending.remove(m.optString("id"))?.complete(m)
                        }.onFailure { status.value="Invalid companion response: ${it.message}" }
                    }
                    override fun onClose(code: Int, reason: String, remote: Boolean) {
                        ended.complete(Unit)
                        if (this@CompanionClient.socket !== this) return
                        if (reason.startsWith("Saved phone authorization rejected")) prefs.edit().remove("token_$identity").apply()
                        authorised.value=false; screen.value=null
                        status.value=if (reason.startsWith("Saved phone authorization rejected")) "Approval required: select Allow this phone on the TV" else "Companion disconnected: $reason"
                        pending.values.forEach { it.completeExceptionally(IllegalStateException(status.value)) }; pending.clear(); ended.complete(Unit)
                    }
                    override fun onError(error: Exception) { if (this@CompanionClient.socket !== this) { ended.complete(Unit); return }; status.value="Companion error: ${error.message}"; ended.complete(Unit) }
                }
                socket=client; client.setSocketFactory(tls.socketFactory); client.connectionLostTimeout=20
                try { client.connect(); withTimeout(180000) { while(!authorised.value && !ended.isCompleted) delay(50) }; ended.await() }
                catch(e: CancellationException) { client.close(); throw e }
                catch(e: Exception) { status.value="Companion connection failed: ${e.message}" }
                finally { client.close(); if(socket === client) authorised.value=false }
                if (status.value.contains("Authorization rejected",true)) return@launch
                delay(delayMs); delayMs=(delayMs*2).coerceAtMost(15000)
            }
        }
    }
    fun savedPin(identity: String, host: String)=prefs.getString("pin_$identity",null)
        ?: if(prefs.getString("host","")==host) prefs.getString("pin","").orEmpty() else ""
    fun hasSavedToken(identity: String)=token(identity).isNotBlank()
    suspend fun request(action: String, data: JSONObject=JSONObject()): JSONObject {
        check(authorised.value) { "Companion not authorised" }
        val id=UUID.randomUUID().toString(); val wait=CompletableDeferred<JSONObject>(); pending[id]=wait
        val start=android.os.SystemClock.elapsedRealtime()
        try {
            val client=socket?.takeIf { it.isOpen } ?: error("Companion socket disconnected")
            client.send(data.put("id",id).put("action",action).toString())
            return withTimeout(7000) { wait.await() }
        }
        finally { pending.remove(id); android.util.Log.d("SkyDiveAgent","$action round trip ${android.os.SystemClock.elapsedRealtime()-start}ms") }
    }
    fun close() { connection?.cancel(); connection=null; val old=socket; socket=null; old?.close(); pending.values.forEach { it.cancel() }; pending.clear(); authorised.value=false; screen.value=null; status.value="Companion disconnected" }
}
