package com.phoneagent.notes

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

data class Note(val id: Int, val title: String, val text: String, val created: String)

/** A simple on-phone notepad the assistant can write to and search. */
object NoteStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "notes.json")

    @Synchronized
    fun all(ctx: Context): List<Note> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Note(o.getInt("id"), o.optString("title"), o.getString("text"), o.optString("created"))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun save(ctx: Context, list: List<Note>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("title", it.title).put("text", it.text).put("created", it.created)) }
        file(ctx).writeText(arr.toString())
    }

    @Synchronized
    fun add(ctx: Context, title: String, text: String): Note {
        val list = all(ctx)
        val n = Note((list.maxOfOrNull { it.id } ?: 0) + 1, title.trim(), text.trim(), LocalDateTime.now().format(DateTimeFormatter.ofPattern("d MMM yyyy HH:mm")))
        save(ctx, list + n)
        return n
    }

    @Synchronized
    fun remove(ctx: Context, id: Int): Boolean {
        val list = all(ctx)
        if (list.none { it.id == id }) return false
        save(ctx, list.filter { it.id != id })
        return true
    }

    fun search(ctx: Context, query: String): List<Note> {
        val q = query.trim().lowercase()
        val all = all(ctx).sortedByDescending { it.id }
        return if (q.isEmpty()) all.take(30) else all.filter { it.title.lowercase().contains(q) || it.text.lowercase().contains(q) }.take(30)
    }
}
