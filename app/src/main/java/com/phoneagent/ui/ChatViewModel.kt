package com.phoneagent.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import com.phoneagent.voice.OneShotListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Bridges the chat UI to the agent, the shared hub state, and the one-shot microphone. */
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val phone = application as PhoneAgentApp

    val messages = AgentHub.messages
    val status = AgentHub.status
    val running = AgentHub.running
    val confirm = AgentHub.confirm

    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    private var listener: OneShotListener? = null

    fun send(text: String) {
        phone.agent.submit(text, "chat")
    }

    fun stop() {
        phone.agent.stop()
    }

    fun decide(allowed: Boolean) {
        AgentHub.resolveConfirm(allowed)
    }

    fun clearChat() {
        AgentHub.clearChat()
    }

    fun toggleMic() {
        if (_listening.value) {
            listener?.cancel()
            listener = null
            _listening.value = false
            return
        }
        _listening.value = true
        val l = OneShotListener(
            getApplication<Application>(),
            { text ->
                _listening.value = false
                listener = null
                send(text)
            },
            { reason ->
                _listening.value = false
                listener = null
                AgentHub.log("system", "Mic: $reason")
            }
        )
        listener = l
        l.start()
    }

    override fun onCleared() {
        listener?.cancel()
        super.onCleared()
    }
}
