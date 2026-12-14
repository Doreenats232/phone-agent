package com.phoneagent.memory

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Memory(val id: Int, val text: String, val time: Long)

/** Short facts the user told the agent, kept on the phone and added to the agent's instructions each run. */
object MemoryStore {

    private const val MAX = 100

    private fun file(ctx: Context) = File(ctx.filesDir, "memories.json")

    @Synchronized
    fun all(ctx: Context): List<Memory> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Memory(o.getInt("id"), o.getString("text"), o.optLong("time"))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun save(ctx: Context, list: List<Memory>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("text", it.text).put("time", it.time)) }
        file(ctx).writeText(arr.toString())
    }

    /** Returns an error message, or null when saved. Secrets are refused. */
    @Synchronized
    fun add(ctx: Context, raw: String): String? {
        val text = raw.trim().take(240)
        if (text.length < 3) return "Nothing to remember."
        val lower = text.lowercase()
        val secret = Regex("\\d{12,19}").containsMatchIn(text.replace(" ", "").replace("-", "")) ||
            listOf("password", "passcode", "cvv", "pin is", "my pin", "secret key", "api key").any { lower.contains(it) }
        if (secret) return "I don't save passwords, PINs, card numbers or keys."
        val list = all(ctx)
        if (list.any { it.text.equals(text, ignoreCase = true) }) return null
        val next = (list.maxOfOrNull { it.id } ?: 0) + 1
        save(ctx, (list + Memory(next, text, System.currentTimeMillis())).takeLast(MAX))
        return null
    }

    @Synchronized
    fun remove(ctx: Context, id: Int): Boolean {
        val list = all(ctx)
        if (list.none { it.id == id }) return false
        save(ctx, list.filter { it.id != id })
        return true
    }

    @Synchronized
    fun clear(ctx: Context) {
        file(ctx).delete()
    }

    fun promptBlock(ctx: Context): String {
        val list = all(ctx)
        if (list.isEmpty()) return ""
        return "\n\nThings the user told you earlier (use them naturally when relevant, never recite them unprompted):\n" +
            list.joinToString("\n") { "- ${it.text}" }
    }
}
