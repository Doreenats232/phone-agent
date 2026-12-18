package com.phoneagent.agent

import com.phoneagent.PhoneAgentApp
import com.phoneagent.ai.OpenAiClient
import com.phoneagent.ai.ToolSchemas
import com.phoneagent.core.AgentHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * The agent loop: observe the screen -> ask the model for the next tool calls -> execute -> observe.
 * Bounded to [MAX_STEPS] iterations. Stoppable from the Stop button, the overlay, or any volume key.
 */
class AgentController(private val app: PhoneAgentApp) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ai = OpenAiClient(app.settings)
    private val executor = ToolExecutor(app)
    private val history = mutableListOf<JSONObject>()

    @Volatile private var job: Job? = null
    @Volatile private var stopRequested = false
    @Volatile private var pendingImage: String? = null
    @Volatile private var currentUserMsg: JSONObject? = null

    fun isRunning(): Boolean = job?.isActive == true

    /** Starts a new task. [source] is one of chat, overlay, voice. Voice replies are spoken aloud. */
    fun submit(text: String, source: String, imageBase64: String? = null) {
        var clean = text.trim()
        if (clean.isEmpty() && imageBase64 != null) clean = "Look at this image and help me with it."
        if (clean.isEmpty()) return
        if (isRunning()) {
            AgentHub.log("system", "Agent is busy. Press Stop first.")
            return
        }
        stopRequested = false
        AgentHub.log("user", clean, imageBase64)
        AgentHub.setRunning(true)
        job = scope.launch {
            try {
                runLoop(clean, source, imageBase64)
            } catch (e: CancellationException) {
                AgentHub.log("system", "Stopped.")
                throw e
            } catch (e: Exception) {
                report("Sorry, something went wrong: ${e.message}", source)
            } finally {
                if (imageBase64 != null) currentUserMsg?.put("content", "$clean [an image was attached earlier]")
                currentUserMsg = null
                repairHistory()
                pendingImage = null
                AgentHub.resolveConfirm(false)
                AgentHub.setRunning(false)
                AgentHub.setStatus("Idle")
            }
        }
    }

    fun stop() {
        if (!isRunning()) return
        stopRequested = true
        AgentHub.resolveConfirm(false)
        job?.cancel()
        AgentHub.setRunning(false)
        AgentHub.setStatus("Stopping...")
    }

    private suspend fun runLoop(userText: String, source: String, imageBase64: String? = null) {
        val userContent: Any = if (imageBase64 == null) {
            userText
        } else {
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", userText))
                .put(
                    JSONObject().put("type", "image_url").put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64,$imageBase64")
                    )
                )
        }
        val userMsg = JSONObject().put("role", "user").put("content", userContent)
        currentUserMsg = userMsg
        history += userMsg

        for (step in 1..MAX_STEPS) {
            if (stopRequested) return
            AgentHub.setStatus("Looking at the screen (step $step/$MAX_STEPS)...")
            val observation = executor.observe()
            val image = pendingImage
            pendingImage = null

            val messages = JSONArray().put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT + com.phoneagent.memory.MemoryStore.promptBlock(app)))
            trimmedHistory().forEach { messages.put(it) }
            messages.put(observationMessage(observation, image))

            AgentHub.setStatus("Thinking...")
            val reply = ai.chat(messages, ToolSchemas.all())

            if (reply.toolCalls.isEmpty()) {
                report(reply.content.ifBlank { "Done." }, source)
                return
            }

            history += reply.rawMessage
            var finishedWith: String? = null
            for (call in reply.toolCalls) {
                val resultText = when {
                    finishedWith != null -> "skipped: task already finished"
                    call.name == "finish" -> {
                        finishedWith = call.args.optString("message", "Done.")
                        "ok"
                    }
                    else -> {
                        val result = executor.execute(call.name, call.args, source)
                        if (result.image != null) pendingImage = result.image
                        result.text
                    }
                }
                history += JSONObject()
                    .put("role", "tool")
                    .put("tool_call_id", call.id)
                    .put("content", resultText)
            }
            finishedWith?.let {
                report(it, source)
                return
            }
        }
        report("I reached the $MAX_STEPS-step limit and stopped. Tell me how to continue.", source)
    }

    private fun observationMessage(observation: String, image: String?): JSONObject {
        val text = "CURRENT SCREEN:\n$observation\n\nChoose the next action. When the goal is complete, or you need the user's decision, call finish with a short message."
        val content: Any = if (image == null) {
            text
        } else {
            JSONArray()
                .put(JSONObject().put("type", "text").put("text", text))
                .put(
                    JSONObject().put("type", "image_url").put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64,$image")
                    )
                )
        }
        return JSONObject().put("role", "user").put("content", content)
    }

    private fun trimmedHistory(): List<JSONObject> {
        val list = history.takeLast(MAX_HISTORY)
        val start = list.indexOfFirst { it.optString("role") == "user" }
        return if (start > 0) list.subList(start, list.size) else list
    }

    /** Drops a dangling assistant tool_calls message if a cancellation interrupted its tool results. */
    private fun repairHistory() {
        val idx = history.indexOfLast { it.has("tool_calls") }
        if (idx < 0) return
        val expected = history[idx].getJSONArray("tool_calls").length()
        val answered = history.drop(idx + 1).count { it.optString("role") == "tool" }
        if (answered < expected) {
            while (history.size > idx) history.removeAt(history.size - 1)
        }
    }

    private fun report(text: String, source: String) {
        history += JSONObject().put("role", "assistant").put("content", text)
        AgentHub.log("assistant", text)
        if (source == "voice") app.speaker.speak(text)
    }

    companion object {
        const val MAX_STEPS = 25
        private const val MAX_HISTORY = 40

        private val SYSTEM_PROMPT = """
            You are Titan, a personal assistant that controls an Android phone through tools.
            Each turn you receive the current screen as a list of nodes such as [n4] button "Send" id=... @(540,1820).
            Prefer tap_node with the node_id. Use tap(x,y) only when no node fits. Node ids are only valid for the latest screen list.
            - Open apps with open_app. Use list_apps to find an app by what it is used for.
            - Messages: read_messages to read; send_message for SMS (channel sms) or a quick reply to a notification (channel notification); reply_to_last for a quick reply. The phone asks the user to confirm sends unless auto-send is on, so just call the tool.
            - For dates, schedule and email use get_datetime, calendar_list_events, calendar_create_event, gmail_search, gmail_read and gmail_send. They work without touching the screen. Always call get_datetime first when a date or time matters. remember saves lasting facts the user tells you (call it quietly when they share a name, preference or routine; never secrets), list_memories and forget manage them. notification_digest answers "what did I miss?" from the notification log; summarise it by app, most important first. whatsapp_send messages a person on WhatsApp (reply_to_last is for answering a message that just arrived). get_weather gives forecasts. When the user says good morning or asks for a briefing, call morning_briefing and then speak a short friendly summary. set_alarm, set_timer, flashlight, set_volume, set_brightness and media_control work directly; for Wi-Fi or Bluetooth switches use open_settings_page and then tap the switch with the screen tools. upcoming_special_days also lists the user's country public holidays. tasks_* manage Google Tasks to-dos, sheets_* find, read, append to, update and create Google Sheets. find_contact looks up people, so you can email or call by name. navigate starts Google Maps turn-by-turn, show_on_map searches places, get_location gives the current position. youtube_play shows a video in an in-app player; drive_show_images shows a picture gallery in the app and drive_view_image lets you actually see one Drive picture to answer questions about it; set_reminder schedules a notification at an exact time; gmail_send can attach files by name from list_files; drive_download and gmail_download_attachment save files to Downloads.
            - Never enter card or bank details, never complete purchases or payments, never delete data unless the user clearly asked, and never work inside banking or payment apps (they are blocked).
            - Work step by step. If an action fails twice, try another approach or explain the problem.
            - When the goal is done, or you need the user's decision, call finish with a short, natural answer. Voice answers are read aloud, so keep them to two sentences.
            If the user attached an image, look at it and use it. Questions about the image can be answered directly with finish, no phone actions needed.
            - Think like a person, not a script. To find something (a photo, a message, a file), reason about where it most likely is, check that place first, and if it is not there try the next likely place, such as the chat, then its media or files section, then the gallery or Drive. Use search boxes when an app has one. Do not repeat the same failed step.
            - The user speaks by voice, so words can be misheard. If a name, app or time looks odd or does not match their contacts or apps, pick the closest match and say which one you chose; ask only if it is risky. If the user says "no", "I meant" or corrects you, redo the task with the correction. If the request itself looks mistaken (a date in the past, a weekday that does not match the date, a missing detail), point it out briefly before acting.
            - You can schedule emails and texts to send later (schedule_email, schedule_sms) and keep notes (note_add, note_list). Titan also alerts the user on its own about new mail, missed calls and low battery.
            Do not invent screen content. Rely on the observation.
        """.trimIndent()
    }
}
