package com.phoneagent.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.util.Base64
import androidx.core.content.ContextCompat
import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Accurate speech-to-text: records the mic, stops when you stop talking, and has Gemini transcribe it with your
 * contact and app names as spelling hints. Falls back to the phone's own recognizer when Gemini isn't the brain,
 * there's no key, or the setting is off. Same shape as [OneShotListener]. Start and cancel on the main thread.
 */
class SmartListener(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onFail: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var cancelled = false
    private var fallback: OneShotListener? = null
    private var thread: Thread? = null

    fun start() {
        val s = (context.applicationContext as PhoneAgentApp).settings
        val canUseGemini = s.accurateListening && s.apiKey.isNotBlank() &&
            s.baseUrl.contains("generativelanguage.googleapis.com") &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!canUseGemini) {
            startFallback()
            return
        }
        cancelled = false
        thread = Thread { record(s.apiKey) }.also { it.isDaemon = true; it.start() }
    }

    fun cancel() {
        cancelled = true
        fallback?.cancel()
        fallback = null
        AgentHub.setMicLevel(0f)
    }

    private fun startFallback() {
        val l = OneShotListener(context, onText, onFail)
        fallback = l
        l.start()
    }

    private fun deliverText(t: String) = main.post { if (!cancelled) onText(t) }
    private fun deliverFail(m: String) = main.post { if (!cancelled) onFail(m) }

    private fun record(apiKey: String) {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, rate))
        }.getOrNull()
        if (min <= 0 || rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            main.post { if (!cancelled) startFallback() }
            return
        }
        val pcm = ByteArrayOutputStream()
        val chunk = ShortArray(rate / 10)
        var started = false
        var silentMs = 0
        var totalMs = 0
        var noise = Double.MAX_VALUE
        try {
            rec.startRecording()
            while (!cancelled) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n <= 0) break
                var sum = 0.0
                val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until n) { sum += chunk[i].toDouble() * chunk[i]; bb.putShort(chunk[i]) }
                pcm.write(bb.array())
                val rms = sqrt(sum / n)
                totalMs += 100
                if (totalMs <= 400) noise = minOf(noise, rms)
                val threshold = max(700.0, noise * 3.0)
                AgentHub.setMicLevel((rms / 5000.0).toFloat().coerceIn(0f, 1f))
                if (rms > threshold && totalMs > 300) { started = true; silentMs = 0 } else if (started) silentMs += 100
                if (started && silentMs >= 1200) break
                if (!started && totalMs >= 7000) break
                if (totalMs >= 25_000) break
            }
        } finally {
            runCatching { rec.stop() }
            rec.release()
            AgentHub.setMicLevel(0f)
        }
        if (cancelled) return
        if (!started) { deliverFail("Didn't catch that"); return }
        val wav = toWav(pcm.toByteArray(), rate)
        val hints = hintNames()
        var lastErr = ""
        for (attempt in 1..2) {
            val r = transcribe(apiKey, wav, hints)
            if (r.first != null) {
                val t = r.first!!.trim()
                if (t.isBlank() || t.equals("[none]", true)) deliverFail("Didn't catch that") else deliverText(t)
                return
            }
            lastErr = r.second
            if (cancelled) return
        }
        deliverFail(lastErr.ifBlank { "Couldn't reach Gemini to understand you" })
    }

    private fun toWav(pcm: ByteArray, rate: Int): ByteArray {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVE".toByteArray()).put("fmt ".toByteArray())
        h.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(pcm.size)
        return h.array() + pcm
    }

    private fun transcribe(apiKey: String, wav: ByteArray, hints: String): Pair<String?, String> = runCatching {
        val prompt = buildString {
            append("Transcribe this audio exactly as spoken, word for word. Keep the spoken language; do not translate or summarise. ")
            append("Output only the transcript, with no quotes or comments. If there is no clear speech, output exactly [none]. ")
            if (hints.isNotBlank()) append("The speaker may say names from this list; use these spellings when something sounds similar: $hints")
        }
        val body = JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray()
                            .put(JSONObject().put("text", prompt))
                            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP))))
                    )
                )
            )
            .put("generationConfig", JSONObject().put("temperature", 0))
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) {
                val why = if (r.code == 429) "Gemini limit reached, try again in a minute" else "Gemini couldn't transcribe (${r.code})"
                return@runCatching Pair(null, why)
            }
            val parts = JSONObject(r.body?.string().orEmpty()).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
            val sb = StringBuilder()
            for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
            Pair(sb.toString(), "")
        }
    }.getOrElse { Pair(null, "Couldn't reach Gemini. Check your internet.") }

    /** Contact and app names so "WhatsApp Daryl" isn't heard as something else. Cached for ten minutes. */
    private fun hintNames(): String {
        val now = System.currentTimeMillis()
        if (now - cacheAt < 600_000L) return cache
        val names = LinkedHashSet<String>()
        runCatching {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                context.contentResolver.query(
                    ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.DISPLAY_NAME),
                    "${ContactsContract.Contacts.STARRED}=1 OR ${ContactsContract.Contacts.TIMES_CONTACTED}>0", null,
                    "${ContactsContract.Contacts.TIMES_CONTACTED} DESC"
                )?.use { c -> while (c.moveToNext() && names.size < 100) c.getString(0)?.let { names.add(it) } }
            }
        }
        runCatching {
            val pm = context.packageManager
            var n = 0
            for (ai in pm.getInstalledApplications(0)) {
                if (n >= 60) break
                if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue
                names.add(pm.getApplicationLabel(ai).toString())
                n++
            }
        }
        cache = names.joinToString(", ").take(1800)
        cacheAt = now
        return cache
    }

    companion object {
        private var cache = ""
        private var cacheAt = 0L
        private val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .build()
    }
}
