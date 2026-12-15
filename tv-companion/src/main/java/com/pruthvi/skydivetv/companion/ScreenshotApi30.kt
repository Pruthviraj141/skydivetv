package com.pruthvi.skydivetv.companion

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.view.Display
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** Loaded only by the guarded API 30+ path. */
@android.annotation.TargetApi(30)
internal object ScreenshotApi30 {
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    fun capture(service:AccessibilityService,id:String,rev:Long,valid:()->Boolean,send:(JSONObject)->Unit) {
        service.takeScreenshot(Display.DEFAULT_DISPLAY,service.mainExecutor,object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val buffer=result.hardwareBuffer
                worker.execute { try {
                    val hw=Bitmap.wrapHardwareBuffer(buffer,result.colorSpace) ?: error("No bitmap")
                    val copy=hw.copy(Bitmap.Config.ARGB_8888,false); hw.recycle()
                    val scale=960f/maxOf(copy.width,copy.height)
                    val small=Bitmap.createScaledBitmap(copy,(copy.width*scale.coerceAtMost(1f)).toInt().coerceAtLeast(1),(copy.height*scale.coerceAtMost(1f)).toInt().coerceAtLeast(1),true)
                    val bytes=ByteArrayOutputStream(); small.compress(Bitmap.CompressFormat.JPEG,70,bytes)
                    val width=small.width; val height=small.height
                    if (small !== copy) small.recycle(); copy.recycle()
                    if (!valid()) error("Screen changed during capture")
                    send(JSONObject().put("type","screenshot").put("id",id).put("revision",rev).put("width",width).put("height",height).put("jpeg",Base64.encodeToString(bytes.toByteArray(),Base64.NO_WRAP)))
                } catch(e: Exception) { send(JSONObject().put("type","screenshot").put("id",id).put("error",e.message)) }
                finally { buffer.close() } }
            }
            override fun onFailure(code: Int) { send(JSONObject().put("type","screenshot").put("id",id).put("error","Screenshot unavailable/protected (Android error $code)")) }
        })
    }
}
