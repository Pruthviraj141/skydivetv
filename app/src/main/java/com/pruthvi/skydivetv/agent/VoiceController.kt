package com.pruthvi.skydivetv.agent

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

class VoiceController(private val context:Context, private val submit:(String)->Unit) {
    val state=MutableStateFlow("IDLE")
    val transcript=MutableStateFlow("")
    val error=MutableStateFlow("")
    private var recognizer:SpeechRecognizer?=null
    private var recorder:android.media.MediaRecorder?=null
    private var audio:java.io.File?=null
    private var generation=0
    private var started=0L
    val sessionId get()=generation
    private val handler=android.os.Handler(android.os.Looper.getMainLooper())
    private fun bound(id:Int) { handler.postDelayed({ if(id==generation && state.value in listOf("LISTENING","TRANSCRIBING")) { cancel(); error.value="20-second speech limit reached; retry a shorter instruction" } },20000) }
    fun start(language:String="Automatic") {
        cancel(); val id=++generation; transcript.value=""; error.value=""
        if(!SpeechRecognizer.isRecognitionAvailable(context)) { state.value="FAILED"; error.value="No Android speech recognition service installed"; return }
        recognizer=if(android.os.Build.VERSION.SDK_INT>=31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(context) else SpeechRecognizer.createSpeechRecognizer(context)
        recognizer?.setRecognitionListener(object:RecognitionListener {
            private fun valid()=id==generation
            override fun onReadyForSpeech(params:Bundle?) { if(valid()) state.value="LISTENING" }
            override fun onBeginningOfSpeech() { if(valid()) state.value="LISTENING" }
            override fun onRmsChanged(rmsdB:Float) {}
            override fun onBufferReceived(buffer:ByteArray?) {}
            override fun onEndOfSpeech() { if(valid()) state.value="TRANSCRIBING" }
            override fun onError(code:Int) { if(valid()) { generation++; state.value="FAILED"; error.value="Speech recognition error $code. Retry or use Groq mode."; cleanup() } }
            override fun onResults(results:Bundle?) {
                if(!valid()) return
                val text=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                generation++; transcript.value=text; cleanup()
                if(text.isBlank()) { state.value="FAILED"; error.value="No speech heard" } else { state.value="COMPLETED"; submit(text) }
                android.util.Log.d("SkyDiveVoice","speech final ${SystemClock.elapsedRealtime()-started}ms")
            }
            override fun onPartialResults(results:Bundle?) { if(valid()) { transcript.value=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty(); android.util.Log.d("SkyDiveVoice","partial ${SystemClock.elapsedRealtime()-started}ms") } }
            override fun onEvent(eventType:Int,params:Bundle?) {}
        })
        val intent=Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true).putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,1)
        if(language!="Automatic") intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE,language).putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE,language)
        if(android.os.Build.VERSION.SDK_INT>=34 && language=="Automatic") {
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION,true)
            intent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES,arrayListOf("en-IN","hi-IN","mr-IN"))
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
        }
        started=SystemClock.elapsedRealtime(); state.value="LISTENING"; bound(id); runCatching { recognizer?.startListening(intent) }.onFailure { cancel(); error.value=it.message.orEmpty() }
    }
    fun startGroq() {
        cancel(); transcript.value=""; error.value=""
        try {
            val file=java.io.File.createTempFile("voice-", ".m4a", context.cacheDir)
            val r=if(android.os.Build.VERSION.SDK_INT>=31) android.media.MediaRecorder(context) else android.media.MediaRecorder()
            r.setAudioSource(android.media.MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(android.media.MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(android.media.MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64000); r.setAudioSamplingRate(16000); r.setOutputFile(file.absolutePath)
            recorder=r; audio=file; r.prepare(); r.start(); state.value="LISTENING"; bound(generation)
        } catch(e:Exception) { recorder?.release(); recorder=null; audio?.delete(); audio=null; state.value="FAILED"; error.value=e.message ?: "Recording failed" }
    }
    fun finishGroq():java.io.File? {
        val file=audio; audio=null
        try { recorder?.stop(); state.value="TRANSCRIBING"; return file }
        catch(e:Exception) { file?.delete(); state.value="FAILED"; error.value="Recording too short or failed"; return null }
        finally { recorder?.release(); recorder=null }
    }
    fun setGroqResult(text:String,id:Int=sessionId) { if(id!=generation) return; generation++; transcript.value=text; state.value="COMPLETED"; submit(text) }
    fun setGroqError(message:String) { error.value=message; state.value="FAILED" }
    fun finish() { if(state.value=="LISTENING") { state.value="TRANSCRIBING"; recognizer?.stopListening() } }
    fun cancel() { generation++; handler.removeCallbacksAndMessages(null); cleanup(); recorder?.let { runCatching { it.stop() }; it.release() }; recorder=null; audio?.delete(); audio=null; state.value="CANCELLED" }
    private fun cleanup() { recognizer?.destroy(); recognizer=null }
    fun close()=cancel()
}
