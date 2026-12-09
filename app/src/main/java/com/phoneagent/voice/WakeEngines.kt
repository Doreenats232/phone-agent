package com.phoneagent.voice

import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineManager
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import java.io.File

/** Offline keyword spotter. Implementations own the microphone while started. */
interface WakeEngine {
    val name: String
    fun start()
    fun stop()
    fun release()
}

/**
 * Primary engine: Picovoice Porcupine. Uses a custom .ppn file when present (for "Hey Phone"),
 * otherwise a built-in keyword such as JARVIS. Requires a free Picovoice AccessKey.
 */
class PorcupineEngine(
    private val context: Context,
    private val accessKey: String,
    private val keywordFile: File?,
    private val builtin: Porcupine.BuiltInKeyword?,
    private val onWake: () -> Unit,
    private val onError: (String) -> Unit
) : WakeEngine {

    override val name = "Porcupine"
    private var manager: PorcupineManager? = null

    override fun start() {
        if (manager == null) {
            val builder = PorcupineManager.Builder()
                .setAccessKey(accessKey)
                .setSensitivities(floatArrayOf(0.6f))
            val file = keywordFile
            if (file != null && file.exists()) {
                builder.setKeywordPaths(arrayOf(file.absolutePath))
            } else {
                builder.setKeywords(arrayOf(builtin ?: Porcupine.BuiltInKeyword.JARVIS))
            }
            builder.setErrorCallback { e -> onError(e.message ?: "Porcupine error") }
            manager = builder.build(context) { _ -> onWake() }
        }
        manager?.start()
    }

    override fun stop() {
        runCatching { manager?.stop() }
    }

    override fun release() {
        stop()
        runCatching { manager?.delete() }
        manager = null
    }
}

/**
 * Fallback engine: Vosk with a grammar restricted to the wake phrase, so it stays offline and
 * only fires on the phrase. The model is downloaded once from Settings.
 */
class VoskEngine(
    private val modelDir: File,
    private val phrases: List<String>,
    private val onWake: () -> Unit,
    private val reportError: (String) -> Unit
) : WakeEngine {

    override val name = "Vosk"
    private var model: Model? = null
    private var speech: SpeechService? = null
    @Volatile private var fired = false

    override fun start() {
        stop()
        fired = false
        val m = model ?: Model(modelDir.absolutePath).also { model = it }
        val grammar = JSONArray(phrases.map { it.lowercase() } + "[unk]").toString()
        val recognizer = Recognizer(m, 16000f, grammar)
        val service = SpeechService(recognizer, 16000f)
        service.startListening(object : org.vosk.android.RecognitionListener {
            override fun onPartialResult(hypothesis: String?) = handle(hypothesis, "partial")
            override fun onResult(hypothesis: String?) = handle(hypothesis, "text")
            override fun onFinalResult(hypothesis: String?) = handle(hypothesis, "text")
            override fun onError(exception: Exception?) {
                reportError(exception?.message ?: "Vosk error")
            }
            override fun onTimeout() = Unit
        })
        speech = service
    }

    private fun handle(json: String?, key: String) {
        if (fired) return
        val text = runCatching { JSONObject(json ?: "{}").optString(key) }.getOrDefault("")
        if (text.isNotBlank() && phrases.any { text.contains(it.lowercase()) }) {
            fired = true
            stop()
            onWake()
        }
    }

    override fun stop() {
        speech?.stop()
        speech?.shutdown()
        speech = null
    }

    override fun release() {
        stop()
        model?.close()
        model = null
    }
}
