package com.phoneagent.messaging

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class NotifEntry(val key: String, val app: String, val title: String, val text: String, val time: Long)

/** A rolling log of recent notifications from every app, kept on the phone so the agent can answer "what did I miss?". */
object NotifLog {

    private const val MAX = 200
    private val items = ArrayList<NotifEntry>()
    private var loaded = false

    private fun file(ctx: Context) = File(ctx.filesDir, "notiflog.json")

    @Synchronized
    private fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val f = file(ctx)
        if (!f.exists()) return
        runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items += NotifEntry(o.getString("key"), o.getString("app"), o.optString("title"), o.optString("text"), o.getLong("time"))
            }
        }
    }

    @Synchronized
    private fun save(ctx: Context) {
        val arr = JSONArray()
        items.forEach { arr.put(JSONObject().put("key", it.key).put("app", it.app).put("title", it.title).put("text", it.text).put("time", it.time)) }
        runCatching { file(ctx).writeText(arr.toString()) }
    }

    @Synchronized
    fun add(ctx: Context, e: NotifEntry) {
        load(ctx)
        items.removeAll { it.key == e.key && it.text == e.text }
        items.add(0, e)
        while (items.size > MAX) items.removeAt(items.size - 1)
        save(ctx)
    }

    @Synchronized
    fun clear(ctx: Context) {
        items.clear()
        loaded = true
        file(ctx).delete()
    }

    @Synchronized
    fun digest(ctx: Context, hours: Int, app: String, limit: Int): String {
        load(ctx)
        val since = System.currentTimeMillis() - hours.coerceIn(1, 168) * 3_600_000L
        val fmt = DateTimeFormatter.ofPattern("EEE HH:mm").withZone(ZoneId.systemDefault())
        val hits = items.filter { it.time >= since && (app.isBlank() || it.app.contains(app, ignoreCase = true)) }.take(limit.coerceIn(1, 80))
        if (hits.isEmpty()) return "No notifications logged in the last $hours hour(s)."
        return hits.joinToString("\n") {
            "[${fmt.format(Instant.ofEpochMilli(it.time))}] ${it.app} | ${it.title}: ${it.text.take(160)}"
        }
    }
}
