package com.phoneagent.ai

import com.phoneagent.data.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ToolCall(val id: String, val name: String, val args: JSONObject)

/** [rawMessage] is the assistant message exactly as returned, so it can be replayed in history. */
data class AiReply(val content: String, val toolCalls: List<ToolCall>, val rawMessage: JSONObject)

class AiException(message: String) : Exception(message)

/**
 * Minimal client for any OpenAI-compatible Chat Completions endpoint with function calling
 * (OpenAI, OpenRouter, Groq, Together, LM Studio, Ollama's /v1, Azure-compatible proxies...).
 */
class OpenAiClient(private val settings: AppSettings) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun chat(messages: JSONArray, tools: JSONArray?, maxTokens: Int = 1024): AiReply =
        withContext(Dispatchers.IO) {
            val key = settings.apiKey
            if (key.isBlank()) throw AiException("No API key set. Add one in Settings.")

            val body = JSONObject()
                .put("model", settings.model)
                .put("messages", messages)
                .put("max_tokens", maxTokens)
                .put("temperature", 0.2)
            if (tools != null && tools.length() > 0) {
                body.put("tools", tools)
                body.put("tool_choice", "auto")
            }

            val request = Request.Builder()
                .url(settings.baseUrl.trim().trimEnd('/') + "/chat/completions")
                .addHeader("Authorization", "Bearer $key")
                .addHeader("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()

            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw AiException("HTTP ${response.code}: ${text.take(300)}")
                }
                val message = JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                val content = if (message.isNull("content")) "" else message.optString("content", "")
                val calls = mutableListOf<ToolCall>()
                message.optJSONArray("tool_calls")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val tc = arr.getJSONObject(i)
                        val fn = tc.getJSONObject("function")
                        val argString = fn.optString("arguments", "{}").ifBlank { "{}" }
                        val args = try {
                            JSONObject(argString)
                        } catch (e: Exception) {
                            JSONObject()
                        }
                        calls += ToolCall(tc.optString("id", "call_$i"), fn.getString("name"), args)
                    }
                }
                AiReply(content, calls, message)
            }
        }

    /** Used by Settings > Test connection. */
    suspend fun testConnection(): String {
        val msgs = JSONArray().put(
            JSONObject().put("role", "user").put("content", "Reply with the single word OK.")
        )
        return chat(msgs, null, 8).content.ifBlank { "(empty reply)" }
    }
}
