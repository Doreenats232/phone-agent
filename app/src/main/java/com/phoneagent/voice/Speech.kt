package com.phoneagent.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import com.phoneagent.data.AppSettings
import java.util.Locale

/** Text-to-speech for voice replies. Queues text until the engine is ready. */
class Speaker(context: Context, private val settings: AppSettings) : TextToSpeech.OnInitListener {

    private val tts = TextToSpeech(context.applicationContext, this)
    @Volatile private var ready = false
    @Volatile var forceSpeak = false
    private val queue = mutableListOf<String>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gen = AtomicInteger(0)
    @Volatile private var job: Job? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var busy = false

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        tts.language = Locale.US
        synchronized(queue) {
            ready = true
            queue.forEach { tts.speak(it, TextToSpeech.QUEUE_ADD, null, "pa-q-${System.nanoTime()}") }
            queue.clear()
        }
    }

    private fun useGemini() =
        settings.naturalVoice && settings.apiKey.isNotBlank() && settings.baseUrl.contains("generativelanguage.googleapis.com")

    fun speak(text: String) {
        if ((!settings.speakReplies && !forceSpeak) || text.isBlank()) return
        val clip = text.take(600)
        if (useGemini()) {
            stopNow()
            val my = gen.get()
            busy = true
            job = scope.launch {
                try {
                    val audio = GeminiVoice.synthesize(settings.apiKey, settings.voiceModel, settings.voiceName, clip)
                    if (gen.get() != my) return@launch
                    if (audio != null) playPcm(audio, my) else speakNative(clip)
                } finally {
                    if (gen.get() == my) busy = false
                }
            }
            return
        }
        speakNative(clip)
    }

    private fun speakNative(clip: String) {
        synchronized(queue) {
            if (!ready) {
                queue += clip
                return
            }
        }
        tts.speak(clip, TextToSpeech.QUEUE_FLUSH, null, "pa-${System.nanoTime()}")
    }

    private suspend fun playPcm(audio: GeminiVoice.Audio, my: Int) {
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(audio.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(audio.pcm.size)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track = t
        try {
            t.write(audio.pcm, 0, audio.pcm.size)
            t.play()
            val frames = audio.pcm.size / 2
            while (gen.get() == my && t.playbackHeadPosition < frames) delay(100)
        } finally {
            runCatching { t.stop() }
            runCatching { t.release() }
            if (track === t) track = null
        }
    }

    fun isSpeaking(): Boolean = busy || (ready && tts.isSpeaking)

    fun stopNow() {
        gen.incrementAndGet()
        job?.cancel()
        runCatching { track?.stop() }
        runCatching { tts.stop() }
        busy = false
    }

    fun shutdown() {
        stopNow()
        tts.shutdown()
    }
}

/**
 * One-shot speech-to-text using the platform SpeechRecognizer (on-device when the
 * device supports it, otherwise the system recognizer). Must be started on the main thread.
 */
class OneShotListener(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onFail: (String) -> Unit
) {
    private var recognizer: SpeechRecognizer? = null

    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onFail("Speech recognition is not available on this device")
            return
        }
        finish()
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                finish()
                if (text.isNullOrBlank()) onFail("Didn't catch that") else onText(text)
            }

            override fun onError(error: Int) {
                finish()
                onFail(describeError(error))
            }

            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                com.phoneagent.core.AgentHub.setMicLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                com.phoneagent.core.AgentHub.setMicLevel(0f)
            }
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        sr.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        )
    }

    fun cancel() {
        recognizer?.cancel()
        finish()
    }

    private fun finish() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun describeError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs internet on this device"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is missing"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy, try again"
        else -> "Speech error $error"
    }
}
