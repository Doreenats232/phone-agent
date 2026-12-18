package com.phoneagent.google

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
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

    /** Unread inbox mail from the last two days as (id, from, subject). */
    suspend fun unreadInbox(token: String, max: Int): List<Triple<String, String, String>> {
        val list = get(token, url("$GMAIL/messages", "q" to "is:unread in:inbox newer_than:2d", "maxResults" to max.coerceIn(1, 20).toString()))
        val msgs = list.optJSONArray("messages") ?: return emptyList()
        val out = mutableListOf<Triple<String, String, String>>()
        for (i in 0 until msgs.length()) {
            val id = msgs.getJSONObject(i).getString("id")
            val m = get(
                token,
                url("$GMAIL/messages/$id", "format" to "metadata", "metadataHeaders" to "From", "metadataHeaders" to "Subject")
            )
            val headers = m.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
            fun h(n: String): String {
                for (k in 0 until headers.length()) {
                    val o = headers.getJSONObject(k)
                    if (o.optString("name").equals(n, true)) return o.optString("value")
                }
                return ""
            }
            out.add(Triple(id, h("From"), h("Subject")))
        }
        return out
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
        val atts = mutableListOf<String>()
        collectAttachments(payload, atts)
        val attText = if (atts.isEmpty()) "" else "\n\nAttachments:\n" + atts.joinToString("\n")
        return "From: ${h("From")}\nTo: ${h("To")}\nDate: ${h("Date")}\nSubject: ${h("Subject")}\n\n${body.trim().take(3000)}$attText"
    }

    private fun collectAttachments(part: JSONObject, out: MutableList<String>) {
        val fn = part.optString("filename")
        val aid = part.optJSONObject("body")?.optString("attachmentId").orEmpty()
        if (fn.isNotBlank() && aid.isNotBlank()) {
            out += "- $fn | attachment_id=$aid | ${part.optJSONObject("body")?.optLong("size") ?: 0} bytes"
        }
        val parts = part.optJSONArray("parts") ?: return
        for (i in 0 until parts.length()) collectAttachments(parts.getJSONObject(i), out)
    }

    suspend fun downloadAttachment(token: String, messageId: String, attachmentId: String): ByteArray {
        val j = get(token, url("$GMAIL/messages/$messageId/attachments/$attachmentId"))
        return Base64.decode(j.getString("data"), Base64.URL_SAFE)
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

    suspend fun sendEmail(token: String, to: String, subject: String, body: String, files: List<java.io.File> = emptyList()): String {
        val encSubject = "=?UTF-8?B?" + Base64.encodeToString(subject.toByteArray(Charsets.UTF_8), Base64.NO_WRAP) + "?="
        val sb = StringBuilder()
        sb.append("To: $to\r\nSubject: $encSubject\r\nMIME-Version: 1.0\r\n")
        if (files.isEmpty()) {
            sb.append("Content-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: 8bit\r\n\r\n$body")
        } else {
            val b = "pa_${System.nanoTime()}"
            sb.append("Content-Type: multipart/mixed; boundary=\"$b\"\r\n\r\n")
            sb.append("--$b\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: 8bit\r\n\r\n$body\r\n")
            for (f in files) {
                val mime = com.phoneagent.files.AttachmentStore.mimeOf(f.name)
                sb.append("--$b\r\nContent-Type: $mime; name=\"${f.name}\"\r\n")
                sb.append("Content-Disposition: attachment; filename=\"${f.name}\"\r\nContent-Transfer-Encoding: base64\r\n\r\n")
                sb.append(Base64.encodeToString(f.readBytes(), Base64.DEFAULT)).append("\r\n")
            }
            sb.append("--$b--")
        }
        val raw = Base64.encodeToString(sb.toString().toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP)
        post(token, url("$GMAIL/messages/send"), JSONObject().put("raw", raw))
        return "Email sent to $to" + if (files.isEmpty()) "." else " with ${files.size} attachment(s)."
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
    // ---------- YouTube ----------

    suspend fun youtubeSearch(token: String, query: String): List<Triple<String, String, String>> {
        val j = get(
            token,
            url(
                "https://www.googleapis.com/youtube/v3/search",
                "part" to "snippet", "type" to "video", "maxResults" to "5",
                "videoEmbeddable" to "true", "q" to query
            )
        )
        val items = j.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).map {
            val o = items.getJSONObject(it)
            val sn = o.getJSONObject("snippet")
            Triple(o.getJSONObject("id").getString("videoId"), sn.optString("title"), sn.optString("channelTitle"))
        }
    }

    // ---------- Drive ----------

    data class DriveFile(val id: String, val name: String, val mime: String, val modified: String, val size: Long)

    private fun driveQuery(query: String, imagesOnly: Boolean, mime: String? = null): String {
        val parts = mutableListOf("trashed=false")
        if (mime != null) parts += "mimeType='$mime'"
        if (imagesOnly) parts += "mimeType contains 'image/'"
        val q = query.trim().replace("\\", "\\\\").replace("'", "\\'")
        if (q.isNotEmpty()) parts += "name contains '$q'"
        return parts.joinToString(" and ")
    }

    suspend fun driveFiles(token: String, query: String, count: Int, imagesOnly: Boolean, mime: String? = null): List<DriveFile> {
        val j = get(
            token,
            url(
                "https://www.googleapis.com/drive/v3/files",
                "q" to driveQuery(query, imagesOnly, mime),
                "pageSize" to count.coerceIn(1, 25).toString(),
                "orderBy" to "modifiedTime desc",
                "fields" to "files(id,name,mimeType,modifiedTime,size)"
            )
        )
        val arr = j.optJSONArray("files") ?: return emptyList()
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            DriveFile(o.getString("id"), o.optString("name"), o.optString("mimeType"), o.optString("modifiedTime").take(10), o.optLong("size", 0))
        }
    }

    private suspend fun bytes(token: String, u: okhttp3.HttpUrl): ByteArray = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(u).header("Authorization", "Bearer $token").build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Google API ${r.code}: ${r.body?.string().orEmpty().take(200)}")
            r.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun driveBytes(token: String, id: String): ByteArray = bytes(token, url("https://www.googleapis.com/drive/v3/files/$id", "alt" to "media"))

    /** Returns the file's name and bytes. Google Docs, Sheets and Slides are exported as PDF. */
    suspend fun driveDownload(token: String, id: String): Pair<String, ByteArray> {
        val meta = get(token, url("https://www.googleapis.com/drive/v3/files/$id", "fields" to "name,mimeType,size"))
        val name = meta.optString("name", "file")
        val mime = meta.optString("mimeType")
        if (meta.optLong("size", 0) > 20L * 1024 * 1024) throw IOException("File is over 20 MB")
        return if (mime.startsWith("application/vnd.google-apps")) {
            val data = bytes(token, url("https://www.googleapis.com/drive/v3/files/$id/export", "mimeType" to "application/pdf"))
            (if (name.endsWith(".pdf")) name else "$name.pdf") to data
        } else {
            name to bytes(token, url("https://www.googleapis.com/drive/v3/files/$id", "alt" to "media"))
        }
    }

    suspend fun driveUpload(token: String, name: String, mime: String, data: ByteArray): String {
        val metaBody = JSONObject().put("name", name).toString().toRequestBody("application/json; charset=UTF-8".toMediaType())
        val fileBody = data.toRequestBody(mime.toMediaType())
        val multipart = MultipartBody.Builder().setType("multipart/related".toMediaType()).addPart(metaBody).addPart(fileBody).build()
        val r = call(
            Request.Builder()
                .url(url("https://www.googleapis.com/upload/drive/v3/files", "uploadType" to "multipart", "fields" to "id,name"))
                .header("Authorization", "Bearer $token")
                .post(multipart).build()
        )
        return "Uploaded \"${r.optString("name", name)}\" to Google Drive."
    }
    // ---------- generic write helper ----------

    private suspend fun send(token: String, method: String, u: okhttp3.HttpUrl, body: JSONObject?): JSONObject =
        call(
            Request.Builder().url(u).header("Authorization", "Bearer $token")
                .method(
                    method,
                    if (method == "DELETE") null else (body ?: JSONObject()).toString().toRequestBody("application/json".toMediaType())
                ).build()
        )

    // ---------- Google Tasks ----------

    private const val TASKS = "https://tasks.googleapis.com/tasks/v1/lists/@default/tasks"

    suspend fun tasksList(token: String): String {
        val j = get(token, url(TASKS, "showCompleted" to "false", "maxResults" to "50"))
        val items = j.optJSONArray("items") ?: return "No open tasks."
        if (items.length() == 0) return "No open tasks."
        return (0 until items.length()).joinToString("\n") {
            val o = items.getJSONObject(it)
            val due = o.optString("due").take(10)
            "id=${o.getString("id")} | ${o.optString("title")}" + (if (due.isNotBlank()) " | due $due" else "") +
                (if (o.optString("notes").isNotBlank()) " | ${o.optString("notes").take(80)}" else "")
        }
    }

    suspend fun tasksAdd(token: String, title: String, dueDate: String, notes: String): String {
        val body = JSONObject().put("title", title)
        if (dueDate.isNotBlank()) body.put("due", "${dueDate.trim().take(10)}T00:00:00.000Z")
        if (notes.isNotBlank()) body.put("notes", notes)
        send(token, "POST", url(TASKS), body)
        return "Task added: $title" + if (dueDate.isNotBlank()) " (due ${dueDate.trim().take(10)})" else ""
    }

    suspend fun tasksComplete(token: String, id: String): String {
        send(token, "PATCH", url("$TASKS/$id"), JSONObject().put("status", "completed"))
        return "Task marked done."
    }

    suspend fun tasksDelete(token: String, id: String): String {
        send(token, "DELETE", url("$TASKS/$id"), null)
        return "Task deleted."
    }

    // ---------- Google Sheets ----------

    private const val SHEETS = "https://sheets.googleapis.com/v4/spreadsheets"

    private fun sheetValuesUrl(id: String, range: String, suffix: String = ""): okhttp3.HttpUrl =
        SHEETS.toHttpUrl().newBuilder().addPathSegment(id).addPathSegment("values").addPathSegment(range + suffix).build()

    suspend fun sheetsFind(token: String, query: String): String {
        val files = driveFiles(token, query, 10, false, "application/vnd.google-apps.spreadsheet")
        return if (files.isEmpty()) "No spreadsheets found." else files.joinToString("\n") { "id=${it.id} | ${it.name} | ${it.modified}" }
    }

    suspend fun sheetsRead(token: String, id: String, range: String): String {
        val j = get(token, sheetValuesUrl(id, range.ifBlank { "A1:Z50" }))
        val rows = j.optJSONArray("values") ?: return "That range is empty."
        val out = StringBuilder()
        for (i in 0 until minOf(rows.length(), 60)) {
            val r = rows.getJSONArray(i)
            out.append((0 until r.length()).joinToString(" | ") { r.optString(it) }).append('\n')
        }
        return out.toString().trim().take(3500)
    }

    suspend fun sheetsAppend(token: String, id: String, range: String, values: JSONArray): String {
        val u = sheetValuesUrl(id, range.ifBlank { "A1" }, ":append").newBuilder()
            .addQueryParameter("valueInputOption", "USER_ENTERED")
            .addQueryParameter("insertDataOption", "INSERT_ROWS").build()
        send(token, "POST", u, JSONObject().put("values", values))
        return "Added ${values.length()} row(s) to the sheet."
    }

    suspend fun sheetsUpdate(token: String, id: String, range: String, values: JSONArray): String {
        val u = sheetValuesUrl(id, range).newBuilder().addQueryParameter("valueInputOption", "USER_ENTERED").build()
        send(token, "PUT", u, JSONObject().put("range", range).put("values", values))
        return "Updated $range."
    }

    suspend fun sheetsCreate(token: String, title: String, values: JSONArray?): String {
        val j = send(token, "POST", SHEETS.toHttpUrl(), JSONObject().put("properties", JSONObject().put("title", title)))
        val id = j.getString("spreadsheetId")
        if (values != null && values.length() > 0) sheetsUpdate(token, id, "A1", values)
        return "Created spreadsheet \"$title\" (id=$id): ${j.optString("spreadsheetUrl")}"
    }
    // ---------- Public holidays ----------

    suspend fun holidayEvents(token: String, cc: String, year: Int): List<Pair<String, String>> {
        val calId = "en.${cc.lowercase()}#holiday@group.v.calendar.google.com"
        val u = "https://www.googleapis.com/calendar/v3/calendars".toHttpUrl().newBuilder()
            .addPathSegment(calId).addPathSegment("events")
            .addQueryParameter("timeMin", "$year-01-01T00:00:00Z")
            .addQueryParameter("timeMax", "${year + 1}-01-01T00:00:00Z")
            .addQueryParameter("singleEvents", "true")
            .addQueryParameter("maxResults", "250")
            .build()
        val items = get(token, u).optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull {
            val o = items.getJSONObject(it)
            val d = o.optJSONObject("start")?.optString("date").orEmpty()
            if (d.isBlank()) null else d to o.optString("summary")
        }
    }

    suspend fun nagerHolidays(cc: String, year: Int): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url("https://date.nager.at/api/v3/PublicHolidays/$year/$cc").build()).execute().use { r ->
            if (!r.isSuccessful) return@withContext emptyList()
            val arr = JSONArray(r.body?.string().orEmpty())
            (0 until arr.length()).map { arr.getJSONObject(it).let { o -> o.getString("date") to o.optString("name") } }
        }
    }
}
