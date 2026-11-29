package com.example.taskertorch

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Reads a sentence aloud in Marathi with the phone's text-to-speech voice (one voice, any sentence).
 * It plays on the alarm volume, so it is heard even when the phone is on silent.
 *
 * [onReady] is called once on the main thread: true = a Marathi voice is ready, false = the
 * phone has no Marathi voice (install one in Settings > Text-to-speech).
 */
class MarathiSpeaker(context: Context, private val onReady: (Boolean) -> Unit) {

    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var stopped = false

    private var text = ""
    private var times = 1 // 0 or less = repeat until stop()
    private var spoken = 0
    private var onFinished: (() -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status -> handler.post { onInit(status) } }
    }

    private fun onInit(status: Int) {
        val engine = tts ?: return
        if (stopped) return
        if (status != TextToSpeech.SUCCESS) {
            onReady(false)
            return
        }
        val result = engine.setLanguage(Locale("mr", "IN"))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            onReady(false)
            return
        }
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                handler.post { afterSentence() }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                handler.post { finish() }
            }
        })
        ready = true
        onReady(true)
    }

    /** Says [text] [times] times (0 = again and again until [stop]). [onFinished] runs after the last one. */
    fun speak(text: String, times: Int, onFinished: (() -> Unit)? = null) {
        if (!ready) {
            onFinished?.invoke()
            return
        }
        this.text = text
        this.times = times
        this.spoken = 0
        this.onFinished = onFinished
        stopped = false
        sayOnce()
    }

    private fun sayOnce() {
        val engine = tts ?: return
        if (stopped) return
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
    }

    private fun afterSentence() {
        if (stopped) return
        spoken++
        if (times > 0 && spoken >= times) {
            finish()
            return
        }
        handler.postDelayed({ sayOnce() }, PAUSE_MS)
    }

    private fun finish() {
        if (stopped) return
        stopped = true
        onFinished?.invoke()
    }

    fun stop() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        tts?.stop()
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
    }

    companion object {
        private const val UTTERANCE_ID = "aquire_marathi"
        private const val PAUSE_MS = 1200L
    }
}
