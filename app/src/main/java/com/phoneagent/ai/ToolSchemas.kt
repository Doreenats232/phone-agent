package com.phoneagent.ai

import org.json.JSONArray
import org.json.JSONObject

/** OpenAI function-calling schemas for every tool the agent can use. */
object ToolSchemas {

    private fun prop(type: String, description: String, values: List<String>? = null): JSONObject {
        val o = JSONObject().put("type", type).put("description", description)
        if (values != null) o.put("enum", JSONArray(values))
        return o
    }

    private fun tool(
        name: String,
        description: String,
        props: Map<String, JSONObject> = emptyMap(),
        required: List<String> = emptyList()
    ): JSONObject {
        val properties = JSONObject()
        props.forEach { (k, v) -> properties.put(k, v) }
        val params = JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", JSONArray(required))
        return JSONObject()
            .put("type", "function")
            .put(
                "function",
                JSONObject().put("name", name).put("description", description).put("parameters", params)
            )
    }

    private val ARR2D_ROWS: JSONObject = JSONObject().put("type", "array")
        .put("items", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")))
        .put("description", "rows of cell values, e.g. [[\"Name\",\"Amount\"],[\"Rent\",\"500\"]]")

    fun all(): JSONArray {
        val arr = JSONArray()
        listOf(
            tool(
                "get_datetime",
                "Get the current date, weekday, time and time zone. Use for anything about today, tomorrow, deadlines or scheduling."
            ),
            tool(
                "calendar_list_events",
                "List the user's upcoming Google Calendar events (needs Google connected in Settings).",
                mapOf("days" to prop("integer", "how many days ahead to look, default 7")),
                emptyList()
            ),
            tool(
                "calendar_create_event",
                "Add an event to the user's Google Calendar. Times are local ISO format like 2026-12-14T15:00:00.",
                mapOf(
                    "title" to prop("string", "event title"),
                    "start" to prop("string", "start, local ISO datetime"),
                    "end" to prop("string", "end, local ISO datetime"),
                    "description" to prop("string", "optional notes"),
                    "location" to prop("string", "optional place")
                ),
                listOf("title", "start", "end")
            ),
            tool(
                "gmail_search",
                "Search the user's Gmail. Uses Gmail search syntax, e.g. is:unread, from:bob, newer_than:2d. Returns ids, senders, subjects and snippets.",
                mapOf(
                    "query" to prop("string", "Gmail search query, empty for latest mail"),
                    "count" to prop("integer", "how many results, default 5, max 15")
                )
            ),
            tool(
                "gmail_read",
                "Read the full text of one email by id from gmail_search.",
                mapOf("message_id" to prop("string", "id from gmail_search")),
                listOf("message_id")
            ),
            tool(
                "gmail_send",
                "Send an email from the user's Gmail. The user is asked to confirm first.",
                mapOf(
                    "to" to prop("string", "recipient email address"),
                    "subject" to prop("string", "subject line"),
                    "body" to prop("string", "plain text body"),
                    "attachments" to JSONObject().put("type", "array")
                        .put("items", JSONObject().put("type", "string"))
                        .put("description", "optional file names from list_files to attach")
                ),
                listOf("to", "subject", "body")
            ),
            tool(
                "youtube_search",
                "Search YouTube for videos (needs Google connected). Returns video ids, titles and channels.",
                mapOf("query" to prop("string", "what to search for")),
                listOf("query")
            ),
            tool(
                "youtube_play",
                "Play a YouTube video in a player inside this app. Give a search query (plays the best match) or a video_id from youtube_search.",
                mapOf(
                    "query" to prop("string", "what to search for and play"),
                    "video_id" to prop("string", "exact YouTube video id"),
                    "title" to prop("string", "optional title to show")
                )
            ),
            tool(
                "drive_list",
                "List or search files in the user's Google Drive, newest first.",
                mapOf(
                    "query" to prop("string", "part of the file name, empty for latest files"),
                    "count" to prop("integer", "how many, default 10")
                )
            ),
            tool(
                "drive_show_images",
                "Show a preview gallery of pictures from the user's Google Drive inside the app. Optional name filter.",
                mapOf(
                    "query" to prop("string", "part of the picture name, empty for latest pictures"),
                    "count" to prop("integer", "how many, default 6, max 8")
                )
            ),
            tool(
                "drive_view_image",
                "Load one picture from Google Drive (file_id from drive_list or drive_show_images) so you can look at it and answer questions about it. Also shows it in the app.",
                mapOf("file_id" to prop("string", "Drive file id of an image")),
                listOf("file_id")
            ),
            tool(
                "drive_download",
                "Download a Drive file (by file_id from drive_list) to the phone's Downloads folder. Docs, Sheets and Slides come as PDF.",
                mapOf("file_id" to prop("string", "Drive file id")),
                listOf("file_id")
            ),
            tool(
                "drive_upload",
                "Upload a file the user attached (or downloaded earlier) to Google Drive. Use list_files to see names.",
                mapOf("name" to prop("string", "file name from list_files")),
                listOf("name")
            ),
            tool(
                "list_files",
                "List the files the user attached in the chat or that were downloaded earlier. These names can be used for gmail_send attachments and drive_upload."
            ),
            tool(
                "gmail_download_attachment",
                "Download an email attachment (ids come from gmail_read) to the phone's Downloads folder.",
                mapOf(
                    "message_id" to prop("string", "email id"),
                    "attachment_id" to prop("string", "attachment id from gmail_read"),
                    "filename" to prop("string", "file name to save as")
                ),
                listOf("message_id", "attachment_id", "filename")
            ),
            tool(
                "set_reminder",
                "Set a reminder that shows a notification at a specific date and time. Time is local ISO like 2026-12-24T09:00:00.",
                mapOf(
                    "title" to prop("string", "what to remind about"),
                    "when" to prop("string", "local ISO datetime"),
                    "repeat" to prop("string", "how often to repeat", listOf("none", "daily", "weekly", "yearly")),
                    "note" to prop("string", "optional extra text")
                ),
                listOf("title", "when")
            ),
            tool("list_reminders", "List the user's pending reminders with ids."),
            tool(
                "cancel_reminder",
                "Cancel a reminder by id from list_reminders.",
                mapOf("id" to prop("integer", "reminder id")),
                listOf("id")
            ),
            tool(
                "schedule_email",
                "Schedule an email to be sent automatically later, even if the app is closed. The user approves it now. Time is local ISO like 2026-12-24T18:00:00.",
                mapOf(
                    "to" to prop("string", "email address or contact name"),
                    "subject" to prop("string", "subject line"),
                    "body" to prop("string", "email text"),
                    "when" to prop("string", "local ISO datetime to send")
                ),
                listOf("to", "subject", "body", "when")
            ),
            tool(
                "schedule_sms",
                "Schedule a text message (SMS) to be sent automatically later. The user approves it now. Time is local ISO.",
                mapOf(
                    "to" to prop("string", "phone number or contact name"),
                    "text" to prop("string", "message text"),
                    "when" to prop("string", "local ISO datetime to send")
                ),
                listOf("to", "text", "when")
            ),
            tool("list_scheduled", "List scheduled emails and texts that have not been sent yet, with ids."),
            tool(
                "cancel_scheduled",
                "Cancel a scheduled email or text by id from list_scheduled.",
                mapOf("id" to prop("integer", "scheduled action id")),
                listOf("id")
            ),
            tool(
                "note_add",
                "Save a note in the user's notepad on the phone (ideas, lists, things to remember).",
                mapOf("text" to prop("string", "note text"), "title" to prop("string", "optional short title")),
                listOf("text")
            ),
            tool(
                "note_list",
                "Search or list the user's notes. An empty query lists the most recent notes.",
                mapOf("query" to prop("string", "words to search for"))
            ),
            tool(
                "note_delete",
                "Delete a note by id from note_list.",
                mapOf("id" to prop("integer", "note id")),
                listOf("id")
            ),
            tool(
                "upcoming_special_days",
                "List well-known special days and holidays coming up (Christmas, Easter, etc.).",
                mapOf("days" to prop("integer", "how many days ahead, default 60"))
            ),
            tool(
                "find_contact",
                "Look up a contact by name in the phone's contacts. Returns phone numbers and emails.",
                mapOf("name" to prop("string", "name or part of a name")),
                listOf("name")
            ),
            tool(
                "call_phone",
                "Open the phone dialer with a number or contact name filled in (the user taps call).",
                mapOf("to" to prop("string", "phone number or contact name")),
                listOf("to")
            ),
            tool(
                "navigate",
                "Start turn-by-turn navigation to a place in Google Maps.",
                mapOf(
                    "destination" to prop("string", "place name or address"),
                    "mode" to prop("string", "travel mode", listOf("driving", "walking", "bicycling", "motorcycle", "transit"))
                ),
                listOf("destination")
            ),
            tool(
                "show_on_map",
                "Search for places on the map, e.g. 'pharmacy' or 'coffee near me'. Opens Google Maps.",
                mapOf("query" to prop("string", "what to search for")),
                listOf("query")
            ),
            tool("get_location", "Get the phone's current location (coordinates and address). Needs the Location permission."),
            tool("tasks_list", "List the user's open Google Tasks (to-dos) with ids and due dates."),
            tool(
                "tasks_add",
                "Add a to-do to Google Tasks.",
                mapOf(
                    "title" to prop("string", "task title"),
                    "due" to prop("string", "optional due date YYYY-MM-DD"),
                    "notes" to prop("string", "optional notes")
                ),
                listOf("title")
            ),
            tool(
                "tasks_complete",
                "Mark a Google Task as done by task_id from tasks_list.",
                mapOf("task_id" to prop("string", "task id")),
                listOf("task_id")
            ),
            tool(
                "tasks_delete",
                "Delete a Google Task by task_id from tasks_list. Asks the user first.",
                mapOf("task_id" to prop("string", "task id")),
                listOf("task_id")
            ),
            tool(
                "sheets_find",
                "Find the user's Google Sheets spreadsheets by name.",
                mapOf("query" to prop("string", "part of the name, empty for latest"))
            ),
            tool(
                "sheets_read",
                "Read cells from a spreadsheet. Range like Sheet1!A1:D20; empty reads the first sheet's A1:Z50.",
                mapOf("spreadsheet_id" to prop("string", "id from sheets_find"), "range" to prop("string", "A1 range")),
                listOf("spreadsheet_id")
            ),
            tool(
                "sheets_append",
                "Add new rows at the end of a spreadsheet. Asks the user first.",
                mapOf(
                    "spreadsheet_id" to prop("string", "id from sheets_find"),
                    "range" to prop("string", "sheet or range, default A1"),
                    "values" to ARR2D_ROWS
                ),
                listOf("spreadsheet_id", "values")
            ),
            tool(
                "sheets_update",
                "Overwrite cells in a spreadsheet range. Asks the user first.",
                mapOf(
                    "spreadsheet_id" to prop("string", "id from sheets_find"),
                    "range" to prop("string", "range such as Sheet1!B2:C3"),
                    "values" to ARR2D_ROWS
                ),
                listOf("spreadsheet_id", "range", "values")
            ),
            tool(
                "sheets_create",
                "Create a new Google Sheets spreadsheet, optionally filled with rows (first row = headers).",
                mapOf("title" to prop("string", "spreadsheet title"), "values" to ARR2D_ROWS),
                listOf("title")
            ),
            tool(
                "get_weather",
                "Get the weather and a 3-day forecast. Give a place name, or leave empty to use the phone's location.",
                mapOf("place" to prop("string", "city or place name, empty for here"), "days" to prop("integer", "days of forecast, default 3"))
            ),
            tool(
                "morning_briefing",
                "Gather today's briefing in one go: date, weather, special days, reminders, calendar, tasks and unread email. Then summarise it for the user in a short friendly spoken style."
            ),
            tool(
                "set_alarm",
                "Set an alarm in the phone's clock app. Optional repeat days like [\"mon\",\"wed\"].",
                mapOf(
                    "hour" to prop("integer", "hour 0-23"),
                    "minute" to prop("integer", "minute 0-59"),
                    "label" to prop("string", "alarm name"),
                    "repeat_days" to JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "optional days: mon..sun")
                ),
                listOf("hour", "minute")
            ),
            tool(
                "set_timer",
                "Start a countdown timer in the clock app.",
                mapOf("seconds" to prop("integer", "length in seconds"), "label" to prop("string", "timer name")),
                listOf("seconds")
            ),
            tool(
                "flashlight",
                "Turn the phone's flashlight on or off.",
                mapOf("on" to prop("boolean", "true for on, false for off")),
                listOf("on")
            ),
            tool(
                "set_volume",
                "Set a volume level as a percentage. Streams: media, ring, alarm, notification.",
                mapOf("percent" to prop("integer", "0-100"), "stream" to prop("string", "which volume, default media")),
                listOf("percent")
            ),
            tool(
                "set_brightness",
                "Set the screen brightness as a percentage (needs the 'modify system settings' permission).",
                mapOf("percent" to prop("integer", "1-100")),
                listOf("percent")
            ),
            tool(
                "media_control",
                "Control whatever music or video is playing: play, pause, play_pause, next, previous, stop.",
                mapOf("action" to prop("string", "the action", listOf("play", "pause", "play_pause", "next", "previous", "stop"))),
                listOf("action")
            ),
            tool(
                "open_settings_page",
                "Open a phone settings page (wifi, bluetooth, display, sound, battery, location, apps, airplane, dnd, hotspot, data, storage). To flip a switch, open the page then use the screen tools to tap it.",
                mapOf("page" to prop("string", "which page")),
                listOf("page")
            ),
            tool(
                "remember",
                "Save one short lasting fact or preference the user told you (e.g. 'Mum's name is Grace', 'prefers short answers'). Never save passwords, PINs or card numbers.",
                mapOf("fact" to prop("string", "the fact, one short sentence")),
                listOf("fact")
            ),
            tool("list_memories", "List the facts saved about the user, with ids."),
            tool(
                "forget",
                "Delete one saved fact by id from list_memories.",
                mapOf("id" to prop("integer", "memory id")),
                listOf("id")
            ),
            tool(
                "notification_digest",
                "Summarise-ready list of recent notifications from all apps (answers 'what did I miss?'). Needs notification access.",
                mapOf(
                    "hours" to prop("integer", "how far back, default 12"),
                    "app" to prop("string", "optional app name filter"),
                    "count" to prop("integer", "max items, default 30")
                )
            ),
            tool(
                "whatsapp_send",
                "Send a WhatsApp message to a person by contact name or phone number. Opens the chat with the text typed and presses Send. The user is asked to confirm first.",
                mapOf("to" to prop("string", "contact name or phone number"), "text" to prop("string", "the message")),
                listOf("to", "text")
            ),
            tool(
                "read_screen",
                "Re-read the current screen as a node list. Use after the screen changed without your action."
            ),
            tool(
                "tap",
                "Tap screen coordinates in pixels. Prefer tap_node when a node fits.",
                mapOf("x" to prop("integer", "X pixel"), "y" to prop("integer", "Y pixel")),
                listOf("x", "y")
            ),
            tool(
                "tap_node",
                "Tap a node from the latest screen list by node_id (preferred) or by visible text.",
                mapOf(
                    "node_id" to prop("string", "node id such as n12"),
                    "text" to prop("string", "visible label, partial match allowed")
                )
            ),
            tool(
                "long_press",
                "Long-press a node by node_id, or at pixel x,y.",
                mapOf(
                    "node_id" to prop("string", "node id"),
                    "x" to prop("integer", "X pixel"),
                    "y" to prop("integer", "Y pixel")
                )
            ),
            tool(
                "swipe",
                "Swipe the finger across the screen in a direction.",
                mapOf(
                    "direction" to prop("string", "finger direction", listOf("up", "down", "left", "right")),
                    "duration_ms" to prop("integer", "100-2000, default 300")
                ),
                listOf("direction")
            ),
            tool(
                "scroll",
                "Scroll content to reveal more of it. 'down' reveals content below.",
                mapOf("direction" to prop("string", "scroll direction", listOf("up", "down", "left", "right"))),
                listOf("direction")
            ),
            tool(
                "type_text",
                "Type text into the focused (or first) editable field.",
                mapOf(
                    "text" to prop("string", "text to type"),
                    "append" to prop("boolean", "append instead of replacing the field"),
                    "submit" to prop("boolean", "press the keyboard Enter/Send action afterwards")
                ),
                listOf("text")
            ),
            tool(
                "global_action",
                "Press a system button.",
                mapOf(
                    "action" to prop(
                        "string",
                        "system action",
                        listOf("back", "home", "recents", "notifications", "quick_settings", "lock_screen", "power_dialog")
                    )
                ),
                listOf("action")
            ),
            tool(
                "take_screenshot",
                "Take a screenshot. The image is attached to your next observation (if vision is enabled)."
            ),
            tool(
                "wait",
                "Wait for animations or loading to finish.",
                mapOf("ms" to prop("integer", "200-5000")),
                listOf("ms")
            ),
            tool(
                "open_app",
                "Open an installed app by name.",
                mapOf("name" to prop("string", "app name, e.g. WhatsApp")),
                listOf("name")
            ),
            tool(
                "list_apps",
                "Search installed apps by name, package or purpose (for example 'food delivery').",
                mapOf("query" to prop("string", "search text, may be empty"))
            ),
            tool(
                "read_messages",
                "Read recent notifications and SMS messages.",
                mapOf(
                    "limit" to prop("integer", "1-30"),
                    "source" to prop("string", "message source", listOf("all", "sms", "notifications"))
                )
            ),
            tool(
                "send_message",
                "Send a message. channel 'sms' sends a new SMS. channel 'notification' quick-replies to the latest message from that sender.",
                mapOf(
                    "to" to prop("string", "phone number, contact name, or sender name for notification replies"),
                    "text" to prop("string", "message body"),
                    "channel" to prop("string", "delivery channel", listOf("sms", "notification"))
                ),
                listOf("to", "text")
            ),
            tool(
                "reply_to_last",
                "Quick-reply to the most recent message that supports inline reply.",
                mapOf("text" to prop("string", "reply text")),
                listOf("text")
            ),
            tool(
                "unlock_phone",
                "Unlock the phone with the stored PIN, if the user enabled PIN unlock.",
                mapOf("passphrase" to prop("string", "passphrase, only if the user configured one"))
            ),
            tool(
                "finish",
                "End the task and give the user the final answer.",
                mapOf("message" to prop("string", "short final answer for the user")),
                listOf("message")
            )
        ).forEach { arr.put(it) }
        return arr
    }
}
