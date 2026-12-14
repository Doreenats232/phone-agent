package com.phoneagent.call

import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import com.phoneagent.core.SiriState
import com.phoneagent.voice.OneShotListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The Siri-style "one request" flow: listen, work, speak, then everything folds away.
 * Used by the wake word, the bubble's Talk button, and the "ask about this area" tool.
 */
object AssistantFlow {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val stopWords = setOf("stop", "cancel", "never mind", "nevermind", "stop it")
    private var listener: OneShotListener? = null
    private var job: Job? = null
    private var done: (() -> Unit)? = null

    fun talk(app: PhoneAgentApp, onDone: () -> Unit = {}) {
        if (AgentHub.siri.value != SiriState.OFF) {
            onDone()
            return
        }
        done = onDone
        AgentHub.setSiri(SiriState.LISTENING)
        val l = OneShotListener(app, { text -> onText(app, text) }, { reason -> onFail(app, reason) })
        listener = l
        l.start()
    }

    private fun onText(app: PhoneAgentApp, text: String) {
        listener = null
        if (text.lowercase().trim() in stopWords) {
            app.agent.stop()
            finish()
            return
        }
        AgentHub.setSiri(SiriState.THINKING)
        app.agent.submit(text, "voice")
        job = scope.launch {
            delay(400)
            AgentHub.running.first { !it }
            AgentHub.setSiri(SiriState.SPEAKING)
            delay(500)
            while (app.speaker.isSpeaking()) delay(200)
            delay(1200)
            finish()
        }
    }

    private fun onFail(app: PhoneAgentApp, reason: String) {
        listener = null
        AgentHub.log("system", "Voice: $reason")
        finish()
    }

    /** Sends a screenshot (of an area or the whole screen) plus a question; the answer stays on screen until dismissed. */
    fun askImage(app: PhoneAgentApp, question: String, imageB64: String) {
        done = null
        AgentHub.setSiri(SiriState.THINKING)
        app.agent.submit(
            question + "\n\n(The attached image is a screenshot of part of my phone screen. Answer from the image only and do not use any phone tools.)",
            "area",
            imageB64
        )
        job?.cancel()
        job = scope.launch {
            delay(400)
            AgentHub.running.first { !it }
            AgentHub.setSiri(SiriState.ANSWER)
        }
    }

    fun cancel(app: PhoneAgentApp) {
        listener?.cancel()
        listener = null
        job?.cancel()
        job = null
        if (AgentHub.running.value) app.agent.stop()
        app.speaker.stopNow()
        finish()
    }

    private fun finish() {
        job = null
        AgentHub.setSiri(SiriState.OFF)
        AgentHub.setMicLevel(0f)
        val d = done
        done = null
        d?.invoke()
    }
}
