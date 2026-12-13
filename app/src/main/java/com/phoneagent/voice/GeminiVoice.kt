package com.phoneagent.voice

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Natural-sounding speech from the Gemini TTS models, using the same API key as the chat brain. */
object GeminiVoice {

    class Audio(val pcm: ByteArray, val sampleRate: Int)

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .build()

    private val FALLBACK_MODELS = listOf("gemini-2.5-flash-preview-tts")

    /** Blocking. Returns null on any failure so the caller can fall back to the phone's own voice. */
    fun synthesize(apiKey: String, model: String, voice: String, text: String): Audio? {
        for (m in listOf(model) + FALLBACK_MODELS) {
            val a = request(apiKey, m, voice, text)
            if (a != null) return a
        }
        return null
    }

    private fun request(apiKey: String, model: String, voice: String, text: String): Audio? = runCatching {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice.ifBlank { "Kore" }))
                        )
                    )
            )
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .header("x-goog-api-key", apiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return null
            val j = JSONObject(r.body?.string().orEmpty())
            val parts = j.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            for (i in 0 until parts.length()) {
                val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                val data = inline.optString("data")
                if (data.isBlank()) continue
                val rate = Regex("rate=(\\d+)").find(inline.optString("mimeType"))?.groupValues?.get(1)?.toIntOrNull() ?: 24000
                return Audio(Base64.decode(data, Base64.DEFAULT), rate)
            }
            null
        }
    }.getOrNull()
}
