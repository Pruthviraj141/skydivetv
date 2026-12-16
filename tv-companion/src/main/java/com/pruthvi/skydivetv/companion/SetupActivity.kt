package com.pruthvi.skydivetv.companion

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** One D-pad navigable setup screen. Approval is a physical action on the television. */
class SetupActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var allow: Button
    private lateinit var accessibility: Button
    private lateinit var start: Button
    private lateinit var disconnect: Button
    private lateinit var forget: Button
    private var wasPending = false
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun background(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(16).toFloat()
        setColor(if (focused) Color.rgb(120, 170, 255) else Color.rgb(34, 48, 70))
        setStroke(dp(if (focused) 3 else 1), if (focused) Color.WHITE else Color.rgb(92, 113, 145))
    }
    private fun button(label: String, action: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 19f
        setTextColor(Color.WHITE)
        isFocusable = true
        isFocusableInTouchMode = true
        minHeight = dp(64)
        background = this@SetupActivity.background(false)
        setOnFocusChangeListener { _, focused ->
            background = this@SetupActivity.background(focused)
            setTextColor(if (focused) Color.rgb(8, 18, 36) else Color.WHITE)
            elevation = dp(if (focused) 10 else 0).toFloat()
        }
        setOnClickListener { action() }
    }
    private val update = object : Runnable { override fun run() {
        val server = ObserverService.instance?.server
        val enabled = ObserverService.instance != null
        val pending = server?.approvalPending == true
        status.text = when {
            !enabled -> "Accessibility is off. Select Enable accessibility, then turn on SkyDiveTV Companion in TV settings. Return here afterward."
            server == null -> "Accessibility is on. Companion service is starting."
            server.authorised -> "Ready: phone connected and screen observation available."
            pending -> "A phone is requesting access. Select Allow this phone below on this TV."
            else -> "Accessibility is on. Open SkyDiveTV on your phone to connect."
        } + "\n\nConnection: ${server?.status ?: "waiting"}"
        allow.visibility = if (pending) View.VISIBLE else View.GONE
        start.visibility = if (enabled && server == null) View.VISIBLE else View.GONE
        disconnect.visibility = if (server != null) View.VISIBLE else View.GONE
        forget.visibility = if (server != null) View.VISIBLE else View.GONE
        if (pending && !wasPending) allow.requestFocus()
        wasPending = pending
        handler.postDelayed(this, 700)
    } }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(Color.rgb(8, 15, 27))
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(52), dp(36), dp(52), dp(36))
            gravity = Gravity.CENTER_HORIZONTAL
        }
        layout.addView(TextView(this).apply {
            text = "SkyDiveTV Companion"
            textSize = 32f
            setTextColor(Color.WHITE)
        })
        status = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.rgb(215, 226, 245))
            setPadding(0, dp(22), 0, dp(28))
        }
        layout.addView(status)
        accessibility = button("Enable accessibility") {
            runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                .onFailure { status.text = "Could not open accessibility settings: ${it.message}" }
        }
        allow = button("Allow this phone") {
            if (ObserverService.instance?.server?.approvePending() != true)
                status.text = "Approval request expired. Reopen SkyDiveTV on the phone and retry."
        }.apply { visibility = View.GONE }
        start = button("Start companion connection") { ObserverService.instance?.startEndpoint() }
            .apply { visibility = View.GONE }
        disconnect = button("Stop companion connection") { ObserverService.instance?.stopEndpoint() }
        forget = button("Forget authorised phone") { ObserverService.instance?.forgetPhone() }
        listOf(accessibility, allow, start, disconnect, forget).forEach { button ->
            layout.addView(button, LinearLayout.LayoutParams(dp(480), dp(68)).apply { bottomMargin = dp(12) })
        }
        setContentView(ScrollView(this).apply { addView(layout) })
        accessibility.requestFocus()
    }
    override fun onStart() { super.onStart(); handler.post(update) }
    override fun onStop() { handler.removeCallbacks(update); super.onStop() }
}
