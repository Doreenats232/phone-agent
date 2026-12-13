package com.phoneagent.google

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** Thin REST client for the Gmail and Google Calendar APIs. Every call takes a fresh OAuth access token. */
object GoogleApi {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private const val GMAIL = "https://gmail.googleapis.com/gmail/v1/users/me"
    private const val CAL = "https://www.googleapis.com/calendar/v3/calendars/primary/events"

    private fun url(base: String, vararg q: Pair<String, String>) =
        base.toHttpUrl().newBuilder().apply { q.forEach { addQueryParameter(it.first, it.second) } }.build()

    private suspend fun call(request: Request): JSONObject = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("Google API ${r.code}: ${text.take(250)}")
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    private suspend fun get(token: String, u: okhttp3.HttpUrl) =
        call(Request.Builder().url(u).header("Authorization", "Bearer $token").build())

    private suspend fun post(token: String, u: okhttp3.HttpUrl, body: JSONObject) =
        call(
            Request.Builder().url(u).header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        )

    suspend fun email(token: String): String =
        runCatching { get(token, url("$GMAIL/profile")).optString("emailAddress") }.getOrDefault("")

    suspend fun searchEmails(token: String, query: String, count: Int): String {
        val list = get(token, url("$GMAIL/messages", "q" to query, "maxResults" to count.coerceIn(1, 15).toString()))
        val msgs = list.optJSONArray("messages") ?: return "No emails found."
        val out = StringBuilder()
        for (i in 0 until msgs.length()) {
            val id = msgs.getJSONObject(i).getString("id")
            val m = get(
                token,
                url(
                    "$GMAIL/messages/$id", "format" to "metadata",
                    "metadataHeaders" to "From", "metadataHeaders" to "Subject", "metadataHeaders" to "Date"
                )
            )
            val headers = m.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
            fun h(n: String): String {
                for (k in 0 until headers.length()) {
                    val o = headers.getJSONObject(k)
                    if (o.optString("name").equals(n, true)) return o.optString("value")
                }
                return ""
            }
            out.append("id=$id | ${h("Date")} | From: ${h("From")} | Subject: ${h("Subject")}\n")
                .append("   ").append(m.optString("snippet").take(160)).append('\n')
        }
        return out.toString().trim()
    }

    suspend fun readEmail(token: String, id: String): String {
        val m = get(token, url("$GMAIL/messages/$id", "format" to "full"))
        val payload = m.getJSONObject("payload")
        val headers = payload.optJSONArray("headers") ?: JSONArray()
        fun h(n: String): String {
            for (k in 0 until headers.length()) {
                val o = headers.getJSONObject(k)
                if (o.optString("name").equals(n, true)) return o.optString("value")
            }
            return ""
        }
        var body = findBody(payload, "text/plain")
        if (body.isBlank()) body = findBody(payload, "text/html").replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ")
        return "From: ${h("From")}\nTo: ${h("To")}\nDate: ${h("Date")}\nSubject: ${h("Subject")}\n\n${body.trim().take(3000)}"
    }

    private fun findBody(part: JSONObject, mime: String): String {
        val data = part.optJSONObject("body")?.optString("data").orEmpty()
        if (part.optString("mimeType") == mime && data.isNotEmpty()) {
            return String(Base64.decode(data, Base64.URL_SAFE), Charsets.UTF_8)
        }
        val parts = part.optJSONArray("parts") ?: return ""
        for (i in 0 until parts.length()) {
            val t = findBody(parts.getJSONObject(i), mime)
            if (t.isNotBlank()) return t
        }
        return ""
    }

    suspend fun sendEmail(token: String, to: String, subject: String, body: String): String {
        val encSubject = "=?UTF-8?B?" + Base64.encodeToString(subject.toByteArray(Charsets.UTF_8), Base64.NO_WRAP) + "?="
        val mime = "To: $to\r\nSubject: $encSubject\r\nMIME-Version: 1.0\r\n" +
            "Content-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: 8bit\r\n\r\n$body"
        val raw = Base64.encodeToString(mime.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP)
        post(token, url("$GMAIL/messages/send"), JSONObject().put("raw", raw))
        return "Email sent to $to."
    }

    suspend fun listEvents(token: String, days: Int): String {
        val now = OffsetDateTime.now()
        val fmt = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        val res = get(
            token,
            url(
                CAL,
                "timeMin" to now.format(fmt),
                "timeMax" to now.plusDays(days.coerceIn(1, 60).toLong()).format(fmt),
                "singleEvents" to "true",
                "orderBy" to "startTime",
                "maxResults" to "30"
            )
        )
        val items = res.optJSONArray("items") ?: return "No events in the next $days day(s)."
        if (items.length() == 0) return "No events in the next $days day(s)."
        val out = StringBuilder()
        for (i in 0 until items.length()) {
            val e = items.getJSONObject(i)
            val s = e.optJSONObject("start")
            val when_ = s?.optString("dateTime")?.ifEmpty { s.optString("date") + " (all day)" }.orEmpty()
            out.append("$when_ | ${e.optString("summary", "(no title)")}")
            val loc = e.optString("location")
            if (loc.isNotBlank()) out.append(" @ $loc")
            out.append('\n')
        }
        return out.toString().trim()
    }

    suspend fun createEvent(token: String, title: String, start: String, end: String, description: String, location: String): String {
        val zone = ZoneId.systemDefault().id
        val body = JSONObject()
            .put("summary", title)
            .put("start", JSONObject().put("dateTime", start).put("timeZone", zone))
            .put("end", JSONObject().put("dateTime", end).put("timeZone", zone))
        if (description.isNotBlank()) body.put("description", description)
        if (location.isNotBlank()) body.put("location", location)
        post(token, url(CAL), body)
        return "Event \"$title\" added to your calendar ($start to $end)."
    }
}
