package com.pruthvi.skydivetv.companion

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.Intent
import android.provider.Settings
import android.widget.*

class SetupActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private val update = object : Runnable { override fun run() {
        val service = ObserverService.instance
        status.text = "Accessibility: ${if (service == null) "disabled — enable in Settings" else "enabled"}\n" +
            "Connection: ${service?.server?.status ?: "stopped"}\nObserving: ${service?.server?.authorised == true}\n" +
            "TLS fingerprint: ${service?.server?.fingerprint ?: "Enable service first"}\n" +
            "Confirm ending on phone: ${service?.server?.fingerprint?.replace(":","")?.takeLast(12) ?: "—"}\n" +
            "Authorization code: ${service?.server?.code ?: "—"} (valid 5 minutes after Start)"
        handler.postDelayed(this, 1000)
    } }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(35,25,35,25) }
        status = TextView(this).apply { textSize = 17f; setTextIsSelectable(true) }
        layout.addView(TextView(this).apply { text = "SkyDiveTV Companion"; textSize = 25f })
        layout.addView(status)
        fun button(label: String, action: () -> Unit) { layout.addView(Button(this).apply { text = label; setOnClickListener { action() } }) }
        button("Accessibility settings") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        button("Start / new authorization code") { ObserverService.instance?.let { it.startEndpoint(); it.server?.newCode() } }
        button("Stop and disconnect") { ObserverService.instance?.stopEndpoint() }
        button("Forget authorised phone") { ObserverService.instance?.forgetPhone() }
        setContentView(ScrollView(this).apply { addView(layout) })
    }
    override fun onStart() { super.onStart(); handler.post(update) }
    override fun onStop() { handler.removeCallbacks(update); super.onStop() }
}
