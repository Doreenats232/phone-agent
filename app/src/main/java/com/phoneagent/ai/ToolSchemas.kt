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
                    "body" to prop("string", "plain text body")
                ),
                listOf("to", "subject", "body")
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
