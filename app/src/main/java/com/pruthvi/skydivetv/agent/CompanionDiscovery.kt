package com.pruthvi.skydivetv.agent

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.Inet4Address
import android.util.Log

/** Discovers the companion independently, then binds it to the selected Remote v2 TV by IP. */
class CompanionDiscovery(context: Context, private val found: (String, String) -> Unit) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var listener: NsdManager.DiscoveryListener? = null
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    fun start() {
        if (listener != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { Log.w("SkyDiveCompanion", "Discovery failed: $code"); listener = null }
            override fun onStopDiscoveryFailed(type: String, code: Int) { Log.w("SkyDiveCompanion", "Discovery stop failed: $code") }
            override fun onServiceFound(info: NsdServiceInfo) { synchronized(pending) { pending.add(info); if (!resolving) next() } }
            override fun onServiceLost(info: NsdServiceInfo) {}
        }
        listener = l
        runCatching { nsd.discoverServices("_skydivetv._tcp", NsdManager.PROTOCOL_DNS_SD, l) }
            .onFailure { listener = null; Log.w("SkyDiveCompanion", "Discovery unavailable", it) }
    }
    @Suppress("DEPRECATION")
    private fun next() {
        val info = pending.removeFirstOrNull() ?: run { resolving = false; return }
        resolving = true
        runCatching { nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { synchronized(pending) { next() } }
            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                val pin = serviceInfo.attributes["fp"]?.toString(Charsets.UTF_8).orEmpty().replace(":", "")
                val addresses = if (Build.VERSION.SDK_INT >= 34) serviceInfo.hostAddresses else listOfNotNull(serviceInfo.host)
                val host = (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull())?.hostAddress.orEmpty()
                if (serviceInfo.port == 6470 && pin.matches(Regex("[0-9a-fA-F]{64}")) && host.isNotBlank()) found(host, pin)
                synchronized(pending) { next() }
            }
        }) }.onFailure { synchronized(pending) { next() } }
    }
    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        synchronized(pending) { pending.clear(); resolving = false }
    }
}
