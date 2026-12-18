package com.phoneagent.agent

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import com.phoneagent.data.ActionLogEntity
import com.phoneagent.data.PinVault
import com.phoneagent.core.GalleryImage
import com.phoneagent.core.MediaItem
import com.phoneagent.files.AttachmentStore
import com.phoneagent.tools.ContactLookup
import com.phoneagent.memory.MemoryStore
import com.phoneagent.messaging.NotifLog
import com.phoneagent.tools.WhatsappTools
import com.phoneagent.tools.MapsTools
import com.phoneagent.tools.PhoneControls
import com.phoneagent.weather.Weather
import com.phoneagent.files.ImageUtil
import com.phoneagent.reminders.ReminderScheduler
import com.phoneagent.reminders.ReminderStore
import com.phoneagent.reminders.SpecialDays
import com.phoneagent.ui.MainActivity
import com.phoneagent.google.GoogleAccess
import com.phoneagent.google.GoogleApi
import com.phoneagent.messaging.IncomingMsg
import com.phoneagent.messaging.Inbox
import com.phoneagent.messaging.MessagingManager
import com.phoneagent.service.PhoneAccessibilityService
import com.phoneagent.service.Unlocker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Executes one tool call at a time, applying denylist and confirmation rules, and logs every action. */
class ToolExecutor(private val app: PhoneAgentApp) {

    data class Result(val text: String, val image: String? = null)

    private val settings = app.settings
    private val messaging = MessagingManager(app)
    private val vault = PinVault(app)

    private val service: PhoneAccessibilityService?
        get() = PhoneAccessibilityService.instance

    /** The observation sent to the model each step: lock state plus the current screen node list. */
    fun observe(): String {
        val svc = service
            ?: return "ACCESSIBILITY SERVICE OFF. Ask the user to enable PhoneAgent under Settings > Accessibility. Only open_app, list_apps and messaging tools work."
        val locked = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val prefix = if (locked) "NOTE: the device is locked.\n" else ""
        return prefix + svc.snapshot()
    }

    suspend fun execute(name: String, args: JSONObject, source: String): Result {
        val result = try {
            dispatch(name, args)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result("Error: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
        }
        val ok = !(result.text.startsWith("Error") || result.text.startsWith("BLOCKED") || result.text.startsWith("DECLINED"))
        val logged = if (name == "unlock_phone") "{}" else args.toString()
        withContext(Dispatchers.IO) {
            app.db.actions().insert(
                ActionLogEntity(
                    source = source,
                    tool = name,
                    args = logged,
                    result = result.text.take(500),
                    success = ok
                )
            )
        }
        AgentHub.log("tool", "${if (ok) "✓" else "✗"} $name: ${result.text.replace('\n', ' ').take(160)}")
        return result.copy(text = result.text.take(4000))
    }

    private suspend fun dispatch(name: String, a: JSONObject): Result {
        return when (name) {
        "read_screen" -> Result(observe())
        "tap" -> tap(a.optInt("x"), a.optInt("y"))
        "tap_node" -> tapNode(a, longPress = false)
        "long_press" ->
            if (a.has("node_id") || a.has("text")) tapNode(a, longPress = true)
            else longPress(a.optInt("x"), a.optInt("y"))
        "swipe" -> scroll(a.optString("direction"), a.optLong("duration_ms", 300L), invert = false)
        "scroll" -> scroll(a.optString("direction"), 350L, invert = true)
        "type_text" -> typeText(a)
        "global_action" -> globalAction(a.optString("action"))
        "take_screenshot" -> screenshot()
        "wait" -> {
            AgentHub.setStatus("Waiting for the screen to settle...")
            delay(a.optLong("ms", 800L).coerceIn(200L, 5000L))
            Result("waited")
        }
        "open_app" -> openApp(a.optString("name"))
        "list_apps" -> Result(app.apps.search(a.optString("query")))
        "read_messages" -> readMessages(a)
        "send_message" -> sendMessage(a)
        "reply_to_last" -> replyLast(a.optString("text"))
        "unlock_phone" -> unlock(a.optString("passphrase"))
        "get_datetime" -> Result(
            java.time.ZonedDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, yyyy-MM-dd HH:mm (zzzz)"))
        )
        "calendar_list_events" -> google { GoogleApi.listEvents(it, a.optInt("days", 7)) }
        "calendar_create_event" -> {
            val title = a.optString("title")
            confirmOr("Add calendar event", "$title\n${a.optString("start")} to ${a.optString("end")}")
                ?: google {
                    GoogleApi.createEvent(it, title, a.optString("start"), a.optString("end"), a.optString("description"), a.optString("location"))
                }
        }
        "gmail_search" -> google { GoogleApi.searchEmails(it, a.optString("query"), a.optInt("count", 5)) }
        "gmail_read" -> google { GoogleApi.readEmail(it, a.optString("message_id")) }
        "find_contact" -> {
            if (!ContactLookup.hasPermission(app)) Result("Error: Contacts permission not granted. Ask the user to allow it in Settings.")
            else Result(ContactLookup.describe(ContactLookup.find(app, a.optString("name"))))
        }
        "call_phone" -> {
            val to = a.optString("to").trim()
            val number = if (to.any { it.isLetter() }) {
                if (!ContactLookup.hasPermission(app)) return Result("Error: Contacts permission not granted.")
                val hit = ContactLookup.find(app, to).firstOrNull { it.phones.isNotEmpty() }
                    ?: return Result("Error: no contact with a phone number matches \"$to\".")
                hit.phones.first()
            } else to
            if (MapsTools.dial(app, number)) Result("Opened the dialer with $number. The user taps the call button.") else Result("Error: couldn't open the dialer.")
        }
        "navigate" -> {
            val dest = a.optString("destination")
            if (MapsTools.navigate(app, dest, a.optString("mode", "driving"))) Result("Started navigation to \"$dest\" in Google Maps.")
            else Result("Error: couldn't open Google Maps.")
        }
        "show_on_map" -> if (MapsTools.search(app, a.optString("query"))) Result("Opened the map search for \"${a.optString("query")}\".") else Result("Error: couldn't open Google Maps.")
        "get_location" -> {
            val loc = MapsTools.lastKnown(app)
            if (loc == null) Result("Error: location unavailable. Ask the user to allow Location in Settings and turn on GPS.")
            else Result(MapsTools.describe(app, loc))
        }
        "tasks_list" -> google { GoogleApi.tasksList(it) }
        "tasks_add" -> google { GoogleApi.tasksAdd(it, a.optString("title"), a.optString("due"), a.optString("notes")) }
        "tasks_complete" -> google { GoogleApi.tasksComplete(it, a.optString("task_id")) }
        "tasks_delete" -> confirmOr("Delete task", "Delete this task permanently?") ?: google { GoogleApi.tasksDelete(it, a.optString("task_id")) }
        "sheets_find" -> google { GoogleApi.sheetsFind(it, a.optString("query")) }
        "sheets_read" -> google { GoogleApi.sheetsRead(it, a.optString("spreadsheet_id"), a.optString("range")) }
        "sheets_append" -> {
            val rows = a.optJSONArray("values") ?: return Result("Error: values must be rows of cells.")
            confirmOr("Add rows to sheet", "${rows.length()} row(s):\n${rows.toString().take(300)}")
                ?: google { GoogleApi.sheetsAppend(it, a.optString("spreadsheet_id"), a.optString("range"), rows) }
        }
        "sheets_update" -> {
            val rows = a.optJSONArray("values") ?: return Result("Error: values must be rows of cells.")
            confirmOr("Change sheet cells", "${a.optString("range")}:\n${rows.toString().take(300)}")
                ?: google { GoogleApi.sheetsUpdate(it, a.optString("spreadsheet_id"), a.optString("range"), rows) }
        }
        "sheets_create" -> google { GoogleApi.sheetsCreate(it, a.optString("title"), a.optJSONArray("values")) }
        "get_weather" -> getWeather(a)
        "morning_briefing" -> morningBriefing()
        "set_alarm" -> {
            val days = a.optJSONArray("repeat_days")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()
            val h = a.optInt("hour", -1)
            val m = a.optInt("minute", -1)
            if (h !in 0..23 || m !in 0..59) Result("Error: hour must be 0-23 and minute 0-59.")
            else if (PhoneControls.setAlarm(app, h, m, a.optString("label"), days)) Result("Alarm set for %02d:%02d.".format(h, m) + if (days.isNotEmpty()) " Repeats ${days.joinToString()}." else "")
            else Result("Error: couldn't set the alarm.")
        }
        "set_timer" -> {
            val sec = a.optInt("seconds", 0)
            if (sec <= 0) Result("Error: give the timer length in seconds.")
            else if (PhoneControls.setTimer(app, sec, a.optString("label"))) Result("Timer started for ${sec / 60} min ${sec % 60} s.")
            else Result("Error: couldn't start the timer.")
        }
        "flashlight" -> if (PhoneControls.flashlight(app, a.optBoolean("on", true))) Result("Flashlight ${if (a.optBoolean("on", true)) "on" else "off"}.") else Result("Error: couldn't use the flashlight.")
        "set_volume" -> {
            val set = PhoneControls.setVolume(app, a.optString("stream", "media"), a.optInt("percent", 50))
            if (set != null) Result("${a.optString("stream", "media")} volume set to about $set%.") else Result("Error: couldn't change that volume (Do Not Disturb can block the ring volume).")
        }
        "set_brightness" -> PhoneControls.setBrightness(app, a.optInt("percent", 50))?.let { Result("Error: $it") } ?: Result("Brightness set to ${a.optInt("percent", 50)}%.")
        "media_control" -> if (PhoneControls.mediaKey(app, a.optString("action"))) Result("Sent ${a.optString("action")} to the media player.") else Result("Error: couldn't send the media key.")
        "open_settings_page" -> if (PhoneControls.openSettingsPage(app, a.optString("page"))) Result("Opened the ${a.optString("page")} settings page.") else Result("Error: couldn't open that page.")
        "remember" -> MemoryStore.add(app, a.optString("fact"))?.let { Result("Not saved: $it") } ?: Result("Saved.")
        "list_memories" -> {
            val m = MemoryStore.all(app)
            Result(if (m.isEmpty()) "Nothing saved yet." else m.joinToString("\n") { "id=${it.id} | ${it.text}" })
        }
        "forget" -> Result(if (MemoryStore.remove(app, a.optInt("id", -1))) "Forgotten." else "Error: no memory with that id.")
        "notification_digest" -> Result(
            if (!settings.logNotifications) "The notification log is switched off in Settings."
            else NotifLog.digest(app, a.optInt("hours", 12), a.optString("app"), a.optInt("count", 30))
        )
        "whatsapp_send" -> whatsappSend(a)
        "gmail_send" -> {
            var to = a.optString("to").trim()
            if (!to.contains("@")) {
                if (!ContactLookup.hasPermission(app)) return Result("Error: \"$to\" isn't an email address and Contacts permission isn't granted.")
                val emails = ContactLookup.find(app, to).flatMap { it.emails }.distinct()
                to = when (emails.size) {
                    0 -> return Result("Error: no email address found for \"$to\". Ask the user for the address.")
                    1 -> emails.first()
                    else -> return Result("Error: several emails match \"$to\": ${emails.joinToString()}. Ask the user which one.")
                }
            }
            val names = a.optJSONArray("attachments")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()
            val files = names.map { n -> AttachmentStore.get(app, n) ?: return Result("Error: no attached file named \"$n\". Use list_files.") }
            if (files.sumOf { it.length() } > 15L * 1024 * 1024) return Result("Error: attachments are over 15 MB total.")
            confirmOr(
                "Send email",
                "To: $to\nSubject: ${a.optString("subject")}\n" +
                    (if (files.isNotEmpty()) "Attachments: ${names.joinToString()}\n" else "") +
                    "\n${a.optString("body").take(400)}"
            ) ?: google { GoogleApi.sendEmail(it, to, a.optString("subject"), a.optString("body"), files) }
        }
        "gmail_download_attachment" -> google {
            val data = GoogleApi.downloadAttachment(it, a.optString("message_id"), a.optString("attachment_id"))
            val name = AttachmentStore.put(app, a.optString("filename", "attachment"), data)
            val where = AttachmentStore.saveToDownloads(app, name, data)
            "Saved $name to $where (${data.size / 1024} KB). It is also available by name for upload or email."
        }
        "youtube_search" -> google {
            val hits = GoogleApi.youtubeSearch(it, a.optString("query"))
            if (hits.isEmpty()) "No videos found." else hits.joinToString("\n") { h -> "id=${h.first} | ${h.second} | ${h.third}" }
        }
        "youtube_play" -> youtubePlay(a)
        "drive_list" -> google {
            val files = GoogleApi.driveFiles(it, a.optString("query"), a.optInt("count", 10), false)
            if (files.isEmpty()) "No files found." else files.joinToString("\n") { f -> "id=${f.id} | ${f.name} | ${f.mime.substringAfterLast('/')} | ${f.modified}" }
        }
        "drive_show_images" -> driveShowImages(a)
        "drive_view_image" -> driveViewImage(a)
        "drive_download" -> google {
            val (name, data) = GoogleApi.driveDownload(it, a.optString("file_id"))
            val stored = AttachmentStore.put(app, name, data)
            val where = AttachmentStore.saveToDownloads(app, stored, data)
            "Saved $stored to $where (${data.size / 1024} KB). It is also available by name for upload or email."
        }
        "drive_upload" -> {
            val f = AttachmentStore.get(app, a.optString("name"))
                ?: return Result("Error: no file named \"${a.optString("name")}\". Use list_files.")
            google { GoogleApi.driveUpload(it, f.name, AttachmentStore.mimeOf(f.name), f.readBytes()) }
        }
        "list_files" -> {
            val files = AttachmentStore.list(app)
            Result(if (files.isEmpty()) "No attached or downloaded files." else files.joinToString("\n") { f -> "${f.name} (${f.length() / 1024} KB)" })
        }
        "set_reminder" -> setReminder(a)
        "list_reminders" -> {
            val rs = ReminderStore.all(app).sortedBy { it.whenMillis }
            Result(
                if (rs.isEmpty()) "No reminders." else rs.joinToString("\n") { r ->
                    "id=${r.id} | ${ReminderStore.format(r.whenMillis)} | ${r.title}" + if (r.repeat != "none") " (repeats ${r.repeat})" else ""
                }
            )
        }
        "cancel_reminder" -> {
            val id = a.optInt("id", -1)
            ReminderScheduler.cancel(app, id)
            Result(if (ReminderStore.remove(app, id)) "Reminder cancelled." else "Error: no reminder with id $id.")
        }
        "schedule_email" -> scheduleEmail(a)
        "schedule_sms" -> scheduleSms(a)
        "list_scheduled" -> {
            val list = com.phoneagent.automation.ScheduledStore.all(app).sortedBy { it.whenMillis }
            Result(
                if (list.isEmpty()) "Nothing scheduled." else list.joinToString("\n") {
                    "id=${it.id} | ${ReminderStore.format(it.whenMillis)} | ${it.kind} to ${it.to}" + if (it.subject.isNotBlank()) " | ${it.subject}" else ""
                }
            )
        }
        "cancel_scheduled" -> {
            val id = a.optInt("id", -1)
            com.phoneagent.automation.ScheduledScheduler.cancel(app, id)
            Result(if (com.phoneagent.automation.ScheduledStore.remove(app, id)) "Scheduled message cancelled." else "Error: nothing scheduled with id $id.")
        }
        "note_add" -> {
            val text = a.optString("text").trim()
            if (text.isEmpty()) Result("Error: the note is empty.") else {
                val n = com.phoneagent.notes.NoteStore.add(app, a.optString("title"), text)
                Result("Saved note #${n.id}.")
            }
        }
        "note_list" -> {
            val notes = com.phoneagent.notes.NoteStore.search(app, a.optString("query"))
            Result(
                if (notes.isEmpty()) "No notes found." else notes.joinToString("\n\n") {
                    "#${it.id} (${it.created})" + (if (it.title.isNotBlank()) " ${it.title}" else "") + "\n" + it.text
                }
            )
        }
        "note_delete" -> {
            val id = a.optInt("id", -1)
            Result(if (com.phoneagent.notes.NoteStore.remove(app, id)) "Note deleted." else "Error: no note with id $id.")
        }
        "upcoming_special_days" -> {
            val today = java.time.LocalDate.now()
            val days = a.optInt("days", 60)
            runCatching {
                com.phoneagent.reminders.Holidays.ensure(app, today.year)
                if (today.plusDays(days.toLong()).year != today.year) com.phoneagent.reminders.Holidays.ensure(app, today.year + 1)
            }
            Result(SpecialDays.upcoming(app, today, days))
        }
        else -> Result("Error: unknown tool $name")
        }
    }

    // ---------- helpers ----------

    private suspend fun google(block: suspend (String) -> String): Result {
        if (!settings.googleConnected) {
            return Result("Error: Google isn't connected. Ask the user to connect it in Settings > Google account.")
        }
        return when (val r = GoogleAccess.authorize(app)) {
            is GoogleAccess.AuthResult.Token -> Result(block(r.token))
            is GoogleAccess.AuthResult.NeedsUi ->
                Result("Error: Google needs the user to sign in again. Ask them to reconnect in Settings > Google account.")
            is GoogleAccess.AuthResult.Failed -> Result("Error: Google auth failed: ${r.message}")
        }
    }


    private suspend fun youtubePlay(a: JSONObject): Result {
        val direct = a.optString("video_id").trim()
        if (direct.isNotEmpty()) return playVideo(direct, a.optString("title").ifBlank { "YouTube video" })
        val query = a.optString("query").trim()
        if (query.isEmpty()) return Result("Error: give a query or a video_id.")
        if (!settings.googleConnected) return Result("Error: Google isn't connected. Ask the user to connect it in Settings > Google account.")
        val auth = GoogleAccess.authorize(app)
        if (auth !is GoogleAccess.AuthResult.Token) return Result("Error: Google needs reconnecting in Settings > Google account (new permissions were added).")
        val hit = GoogleApi.youtubeSearch(auth.token, query).firstOrNull() ?: return Result("No playable videos found for \"$query\".")
        return playVideo(hit.first, hit.second)
    }

    private fun playVideo(id: String, title: String): Result {
        AgentHub.showMedia(MediaItem.Video(id, title))
        bringAppToFront()
        return Result("Now playing \"$title\" in the app player.")
    }

    private fun bringAppToFront() {
        runCatching {
            app.startActivity(
                android.content.Intent(app, MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
    }

    private suspend fun driveShowImages(a: JSONObject): Result = google { token ->
        val files = GoogleApi.driveFiles(token, a.optString("query"), a.optInt("count", 6).coerceIn(1, 8), true)
        if (files.isEmpty()) {
            "No pictures found in Drive."
        } else {
            val images = mutableListOf<GalleryImage>()
            val ids = mutableListOf<String>()
            for (f in files) {
                if (f.size > 12L * 1024 * 1024) continue
                val data = runCatching { GoogleApi.driveBytes(token, f.id) }.getOrNull() ?: continue
                val b64 = ImageUtil.thumbBase64(data, 900) ?: continue
                images += GalleryImage(f.name, b64)
                ids += f.id
            }
            if (images.isEmpty()) {
                "Found pictures but couldn't load previews."
            } else {
                AgentHub.showMedia(MediaItem.Gallery("Google Drive pictures", images))
                bringAppToFront()
                "Showing ${images.size} picture(s) in the app: ${images.indices.joinToString { i -> "${images[i].name} (id=${ids[i]})" }}. Use drive_view_image to look at one."
            }
        }
    }



    private suspend fun whatsappSend(a: JSONObject): Result {
        val to = a.optString("to").trim()
        val text = a.optString("text").trim()
        if (to.isEmpty() || text.isEmpty()) return Result("Error: to and text are required.")
        val raw = if (to.any { it.isLetter() }) {
            if (!ContactLookup.hasPermission(app)) return Result("Error: Contacts permission isn't granted, so I can't look up \"$to\".")
            ContactLookup.find(app, to).firstOrNull { it.phones.isNotEmpty() }?.phones?.first()
                ?: return Result("Error: no contact with a phone number matches \"$to\".")
        } else to
        val number = WhatsappTools.normalize(app, raw)
            ?: return Result("Error: I need that number with its country code (like +256...). Ask the user.")
        gate(Safety.Kind.SEND, "WhatsApp to $to: \"$text\"")?.let { return it }
        AgentHub.setStatus("Opening WhatsApp chat...")
        val uri = android.net.Uri.parse("https://wa.me/$number?text=" + android.net.Uri.encode(text))
        var launched = false
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b", null)) {
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, uri).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            if (pkg != null) i.setPackage(pkg)
            if (runCatching { app.startActivity(i) }.isSuccess) {
                launched = true
                break
            }
        }
        if (!launched) return Result("Error: couldn't open WhatsApp.")
        delay(3500)
        val svc = service ?: return Result("Opened the chat with the message typed in. Accessibility is off, so the user must tap Send.")
        repeat(3) {
            svc.snapshot()
            val ref = svc.findExact("Send") ?: svc.findByLabel("Send")
            if (ref != null && svc.clickRef(ref)) return Result("WhatsApp message sent to $to.")
            delay(1000)
        }
        return Result("Opened the chat with the message typed in, but couldn't find the Send button. Use read_screen and tap Send.")
    }

    private suspend fun getWeather(a: JSONObject): Result {
        val place = a.optString("place").trim()
        val days = a.optInt("days", 3)
        return try {
            if (place.isNotEmpty()) {
                val g = Weather.geocode(place) ?: return Result("Error: couldn't find a place called \"$place\".")
                Result(Weather.forecast(g.first, g.second, g.third, days))
            } else {
                val loc = MapsTools.lastKnown(app)
                    ?: return Result("Error: location unavailable. Ask the user for a city name or to allow Location.")
                Result(Weather.forecast(loc.latitude, loc.longitude, "your location", days))
            }
        } catch (e: Exception) {
            Result("Error: weather service failed: ${e.message}")
        }
    }

    private suspend fun morningBriefing(): Result {
        val sb = StringBuilder()
        val today = java.time.LocalDate.now()
        sb.appendLine("Now: " + java.time.ZonedDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy, HH:mm")))
        runCatching { com.phoneagent.reminders.Holidays.ensure(app, today.year) }
        val specials = SpecialDays.on(app, today).map { "Today is $it" } + SpecialDays.on(app, today.plusDays(1)).map { "Tomorrow is $it" }
        if (specials.isNotEmpty()) sb.appendLine("Special days: " + specials.joinToString("; "))
        val endOfTomorrow = java.time.LocalDate.now().plusDays(2).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val reminders = ReminderStore.all(app).filter { it.whenMillis < endOfTomorrow }.sortedBy { it.whenMillis }
        if (reminders.isNotEmpty()) sb.appendLine("Reminders: " + reminders.joinToString("; ") { "${ReminderStore.format(it.whenMillis)} ${it.title}" })
        val loc = MapsTools.lastKnown(app)
        if (loc != null) {
            runCatching { Weather.forecast(loc.latitude, loc.longitude, "your location", 2) }
                .onSuccess { sb.appendLine(it) }
        } else {
            sb.appendLine("Weather: unavailable (no location permission or fix).")
        }
        if (settings.googleConnected) {
            val auth = GoogleAccess.authorize(app)
            if (auth is GoogleAccess.AuthResult.Token) {
                runCatching { GoogleApi.listEvents(auth.token, 2) }.onSuccess { sb.appendLine("Calendar (next 2 days):\n$it") }
                runCatching { GoogleApi.tasksList(auth.token) }.onSuccess { sb.appendLine("Open tasks:\n${it.lines().take(6).joinToString("\n")}") }
                runCatching { GoogleApi.searchEmails(auth.token, "is:unread in:inbox newer_than:2d", 4) }
                    .onSuccess { sb.appendLine("Unread email (latest):\n$it") }
            } else {
                sb.appendLine("Google: needs reconnecting in Settings.")
            }
        } else {
            sb.appendLine("Google isn't connected, so no calendar, tasks or email.")
        }
        return Result(sb.toString().trim())
    }

    private suspend fun driveViewImage(a: JSONObject): Result {
        if (!settings.googleConnected) return Result("Error: Google isn't connected. Ask the user to connect it in Settings > Google account.")
        val auth = GoogleAccess.authorize(app)
        if (auth !is GoogleAccess.AuthResult.Token) return Result("Error: Google needs reconnecting in Settings > Google account.")
        val (name, data) = GoogleApi.driveDownload(auth.token, a.optString("file_id"))
        val b64 = ImageUtil.thumbBase64(data, 1024) ?: return Result("Error: that file isn't a readable image.")
        AgentHub.showMedia(MediaItem.Gallery(name, listOf(GalleryImage(name, b64))))
        return Result("Loaded picture \"$name\". Look at it and answer the user's question.", image = b64)
    }

    private suspend fun scheduleEmail(a: JSONObject): Result {
        if (!settings.googleConnected) return Result("Error: Google isn't connected. Ask the user to connect it in Settings > Google account.")
        var to = a.optString("to").trim()
        if (!to.contains("@")) {
            if (!ContactLookup.hasPermission(app)) return Result("Error: \"$to\" isn't an email address and Contacts permission isn't granted.")
            val emails = ContactLookup.find(app, to).flatMap { it.emails }.distinct()
            to = when (emails.size) {
                0 -> return Result("Error: no email address found for \"$to\". Ask the user for the address.")
                1 -> emails.first()
                else -> return Result("Error: several emails match \"$to\": ${emails.joinToString()}. Ask the user which one.")
            }
        }
        val at = try {
            ReminderStore.parseLocal(a.optString("when"))
        } catch (e: Exception) {
            return Result("Error: time must be local ISO like 2026-12-24T18:00:00. Call get_datetime first if unsure.")
        }
        if (at <= System.currentTimeMillis()) return Result("Error: that time has already passed.")
        val subject = a.optString("subject")
        val body = a.optString("body")
        confirmOr(
            "Schedule email",
            "To: $to\nSend at: ${ReminderStore.format(at)}\nSubject: $subject\n\n${body.take(400)}"
        )?.let { return it }
        val s = com.phoneagent.automation.ScheduledStore.add(app, "email", at, to, subject, body)
        com.phoneagent.automation.ScheduledScheduler.schedule(app, s)
        return Result("Scheduled: email to $to will be sent ${ReminderStore.format(at)} (id=${s.id}).")
    }

    private suspend fun scheduleSms(a: JSONObject): Result {
        var to = a.optString("to").trim()
        if (!Regex("^[+0-9 ()-]{6,}$").matches(to)) {
            if (!ContactLookup.hasPermission(app)) return Result("Error: \"$to\" isn't a phone number and Contacts permission isn't granted.")
            val phones = ContactLookup.find(app, to).flatMap { it.phones }.distinct()
            to = when (phones.size) {
                0 -> return Result("Error: no phone number found for \"$to\". Ask the user for the number.")
                1 -> phones.first()
                else -> return Result("Error: several numbers match \"$to\": ${phones.joinToString()}. Ask the user which one.")
            }
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.SEND_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return Result("Error: SMS permission isn't granted. Ask the user to allow it in the Settings permission checklist.")
        }
        val at = try {
            ReminderStore.parseLocal(a.optString("when"))
        } catch (e: Exception) {
            return Result("Error: time must be local ISO like 2026-12-24T18:00:00. Call get_datetime first if unsure.")
        }
        if (at <= System.currentTimeMillis()) return Result("Error: that time has already passed.")
        val text = a.optString("text")
        confirmOr("Schedule text", "To: $to\nSend at: ${ReminderStore.format(at)}\n\n${text.take(400)}")?.let { return it }
        val s = com.phoneagent.automation.ScheduledStore.add(app, "sms", at, to, "", text)
        com.phoneagent.automation.ScheduledScheduler.schedule(app, s)
        return Result("Scheduled: text to $to will be sent ${ReminderStore.format(at)} (id=${s.id}).")
    }

    private fun setReminder(a: JSONObject): Result {
        val title = a.optString("title").trim()
        if (title.isEmpty()) return Result("Error: reminder needs a title.")
        val at = try {
            ReminderStore.parseLocal(a.optString("when"))
        } catch (e: Exception) {
            return Result("Error: time must be local ISO like 2026-12-24T09:00:00. Call get_datetime first if unsure.")
        }
        if (at <= System.currentTimeMillis()) return Result("Error: that time has already passed.")
        val repeat = a.optString("repeat", "none").ifBlank { "none" }
        val r = ReminderStore.add(app, title, at, repeat, a.optString("note"))
        ReminderScheduler.schedule(app, r)
        return Result("Reminder set for ${ReminderStore.format(at)}: $title" + if (repeat != "none") " (repeats $repeat)" else "")
    }

    /** Asks the user to confirm unless auto-send is on. Null means go ahead. */
    private suspend fun confirmOr(title: String, detail: String): Result? {
        if (settings.autoSend) return null
        AgentHub.setStatus("Waiting for your confirmation...")
        return if (AgentHub.askConfirm(title, detail)) null else Result("DECLINED by user: $title")
    }

    private fun noService() = Result("Error: accessibility service is off. Enable PhoneAgent in Accessibility settings.")

    private fun blocked(pkg: String?) =
        Result("BLOCKED: ${pkg ?: "this app"} is on the denylist. Banking and payment apps are never automated.")

    private fun isBlocked(pkg: String?): Boolean = Safety.isDenied(pkg, settings.denylistEntries())

    /** Returns null when the action may proceed, otherwise a DECLINED result. */
    private suspend fun gate(kind: Safety.Kind, detail: String): Result? {
        if (kind == Safety.Kind.NONE) return null
        if (kind != Safety.Kind.PAYMENT && settings.autoSend) return null
        AgentHub.setStatus("Waiting for your confirmation...")
        val allowed = AgentHub.askConfirm("Confirm ${kind.name.lowercase()}", detail)
        return if (allowed) null else Result("DECLINED by user: $detail")
    }

    private fun tapPoint(x: Float, y: Float) = PhoneAccessibilityService.tapPath(x, y)

    // ---------- screen actions ----------

    private suspend fun tap(x: Int, y: Int): Result {
        val svc = service ?: return noService()
        val pkg = svc.currentPackage()
        if (isBlocked(pkg)) return blocked(pkg)
        val label = svc.labelAt(x, y)
        gate(Safety.kind(label), "Tap \"${label.ifBlank { "($x,$y)" }}\" in ${pkg ?: "current app"}")?.let { return it }
        AgentHub.setStatus("Tapping ${label.ifBlank { "screen" }}...")
        return if (svc.gesture(tapPoint(x.toFloat(), y.toFloat()), 60)) {
            Result("tapped ($x,$y)")
        } else {
            Result("Error: tap was not dispatched")
        }
    }

    private suspend fun longPress(x: Int, y: Int): Result {
        val svc = service ?: return noService()
        val pkg = svc.currentPackage()
        if (isBlocked(pkg)) return blocked(pkg)
        val label = svc.labelAt(x, y)
        gate(Safety.kind(label), "Long-press \"${label.ifBlank { "($x,$y)" }}\" in ${pkg ?: "current app"}")?.let { return it }
        AgentHub.setStatus("Long-pressing ${label.ifBlank { "screen" }}...")
        return if (svc.gesture(tapPoint(x.toFloat(), y.toFloat()), 700)) {
            Result("long-pressed ($x,$y)")
        } else {
            Result("Error: long press was not dispatched")
        }
    }

    private suspend fun tapNode(a: JSONObject, longPress: Boolean): Result {
        val svc = service ?: return noService()
        val nodeId = a.optString("node_id")
        val byId = if (nodeId.isNotBlank()) svc.ref(nodeId) else null
        val byText = a.optString("text").takeIf { it.isNotBlank() }?.let { svc.findByLabel(it) }
        val ref = byId ?: byText
            ?: return Result("Error: node not found. Call read_screen and use a current node id.")
        val pkg = svc.currentPackage()
        if (isBlocked(pkg)) return blocked(pkg)
        val label = ref.label.ifBlank { ref.id }
        gate(Safety.kind(label), "Tap \"$label\" in ${pkg ?: "current app"}")?.let { return it }
        val cx = ref.rect.exactCenterX()
        val cy = ref.rect.exactCenterY()
        if (longPress) {
            AgentHub.setStatus("Long-pressing $label...")
            return if (svc.gesture(tapPoint(cx, cy), 700)) Result("long-pressed $label")
            else Result("Error: long press was not dispatched")
        }
        AgentHub.setStatus("Tapping $label...")
        if (svc.clickRef(ref)) return Result("clicked ${ref.id} \"$label\"")
        return if (svc.gesture(tapPoint(cx, cy), 60)) Result("tapped ${ref.id} \"$label\" by coordinates")
        else Result("Error: could not tap $label")
    }

    private suspend fun typeText(a: JSONObject): Result {
        val svc = service ?: return noService()
        val pkg = svc.currentPackage()
        if (isBlocked(pkg)) return blocked(pkg)
        val text = a.optString("text")
        val node = svc.passwordOrEditable()
            ?: return Result("Error: no text field is focused. Tap the field first.")
        AgentHub.setStatus("Typing...")
        val newText = if (a.optBoolean("append")) node.text?.toString().orEmpty() + text else text
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        var ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) {
            // Fallback for fields that reject ACTION_SET_TEXT: clipboard paste.
            val cm = app.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("phoneagent", text))
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            ok = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        if (ok && a.optBoolean("submit")) svc.pressEnter(node)
        return if (ok) Result("typed ${text.length} characters") else Result("Error: the field rejected the text")
    }

    private suspend fun scroll(direction: String, durationMs: Long, invert: Boolean): Result {
        val svc = service ?: return noService()
        val pkg = svc.currentPackage()
        if (isBlocked(pkg)) return blocked(pkg)
        val w = svc.screenW().toFloat()
        val h = svc.screenH().toFloat()
        val dir = if (invert) {
            when (direction) {
                "up" -> "down"
                "down" -> "up"
                "left" -> "right"
                "right" -> "left"
                else -> direction
            }
        } else {
            direction
        }
        val path = when (dir) {
            "up" -> PhoneAccessibilityService.linePath(w / 2, h * 0.75f, w / 2, h * 0.25f)
            "down" -> PhoneAccessibilityService.linePath(w / 2, h * 0.25f, w / 2, h * 0.75f)
            "left" -> PhoneAccessibilityService.linePath(w * 0.85f, h / 2, w * 0.15f, h / 2)
            "right" -> PhoneAccessibilityService.linePath(w * 0.15f, h / 2, w * 0.85f, h / 2)
            else -> return Result("Error: direction must be up, down, left or right")
        }
        AgentHub.setStatus("Scrolling $direction...")
        return if (svc.gesture(path, durationMs)) Result("moved $direction")
        else Result("Error: gesture was not dispatched")
    }

    private fun globalAction(action: String): Result {
        val svc = service ?: return noService()
        val code = when (action) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "lock_screen" -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            "power_dialog" -> AccessibilityService.GLOBAL_ACTION_POWER_DIALOG
            else -> return Result("Error: unknown action $action")
        }
        AgentHub.setStatus("Pressing ${action.replace('_', ' ')}...")
        return if (svc.globalAction(code)) Result("performed $action")
        else Result("Error: $action is not supported on this device")
    }

    private suspend fun screenshot(): Result {
        val svc = service ?: return noService()
        AgentHub.setStatus("Taking screenshot...")
        val b64 = svc.screenshotBase64() ?: return Result("Error: screenshot failed (requires Android 11+)")
        return if (settings.sendScreenshots) {
            Result("screenshot captured; image attached to your next observation", image = b64)
        } else {
            Result("screenshot captured (vision disabled, image not sent)")
        }
    }

    // ---------- apps ----------

    private suspend fun openApp(name: String): Result {
        if (name.isBlank()) return Result("Error: name is required")
        val target = app.apps.find(name)
            ?: return Result("Error: no installed app matches \"$name\". Use list_apps to search.")
        if (isBlocked(target.packageName)) return blocked(target.packageName)
        AgentHub.setStatus("Opening ${target.label}...")
        if (!app.apps.launch(target.packageName)) return Result("Error: ${target.label} has no launcher screen")
        delay(1400)
        return Result("opened ${target.label}")
    }

    // ---------- messages ----------

    private fun readMessages(a: JSONObject): Result {
        val limit = a.optInt("limit", 10).coerceIn(1, 30)
        val source = a.optString("source", "all")
        val lines = mutableListOf<String>()
        if (source == "all" || source == "notifications") {
            Inbox.recent(limit).forEach { lines += "[notification] ${it.app} | ${it.title}: ${it.text}" }
        }
        if (source == "all" || source == "sms") {
            messaging.readSms(limit).forEach { lines += "[sms] $it" }
        }
        return Result(if (lines.isEmpty()) "No recent messages." else lines.joinToString("\n"))
    }

    private suspend fun sendMessage(a: JSONObject): Result {
        val to = a.optString("to").trim()
        val text = a.optString("text").trim()
        if (to.isEmpty() || text.isEmpty()) return Result("Error: to and text are required")
        if (a.optString("channel", "sms") == "notification") {
            val target = Inbox.findBySender(to)
                ?: return Result("Error: no recent notification from \"$to\" supports quick reply.")
            return replyTo(target, text)
        }
        val number = messaging.resolveNumber(to)
            ?: return Result("Error: \"$to\" is not a phone number or a known contact.")
        gate(Safety.Kind.SEND, "Send SMS to $to ($number): \"$text\"")?.let { return it }
        AgentHub.setStatus("Sending message to $to...")
        return try {
            messaging.sendSms(number, text)
            Result("SMS sent to $to")
        } catch (e: SecurityException) {
            Result("Error: SMS permission denied")
        }
    }

    private suspend fun replyLast(text: String): Result {
        if (text.isBlank()) return Result("Error: text is required")
        val target = Inbox.lastReplyable() ?: return Result("Error: no recent message supports quick reply.")
        return replyTo(target, text)
    }

    private suspend fun replyTo(target: IncomingMsg, text: String): Result {
        gate(Safety.Kind.SEND, "Reply to ${target.title} in ${target.app}: \"$text\"")?.let { return it }
        AgentHub.setStatus("Replying to ${target.title}...")
        return if (messaging.reply(target, text)) Result("replied to ${target.title} in ${target.app}")
        else Result("Error: the reply could not be sent")
    }

    // ---------- unlock ----------

    private suspend fun unlock(passphrase: String): Result {
        if (!settings.pinEnabled) {
            return Result("Error: PIN unlock is disabled. Enable it in Settings > Security.")
        }
        if (settings.hasPassphrase() && !settings.checkPassphrase(passphrase)) {
            return Result("DECLINED: the passphrase did not match.")
        }
        val svc = service ?: return noService()
        val pin = runCatching { vault.load() }.getOrNull() ?: return Result("Error: no PIN is stored.")
        AgentHub.setStatus("Unlocking phone...")
        return Result(Unlocker.unlock(svc, pin))
    }
}
