package com.phoneagent.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

data class ChatLine(
    val role: String,
    val text: String,
    val time: Long = System.currentTimeMillis(),
    val image: String? = null
)

enum class SiriState { OFF, LISTENING, THINKING, SPEAKING, ANSWER }

data class GalleryImage(val name: String, val b64: String)

sealed class MediaItem {
    data class Video(val id: String, val title: String) : MediaItem()
    data class Gallery(val title: String, val images: List<GalleryImage>) : MediaItem()
}

class PendingConfirm(val title: String, val detail: String) {
    internal val result = CompletableDeferred<Boolean>()
}

/**
 * Process-wide observable state shared by the chat screen, the overlay bubble,
 * the voice service and the agent loop.
 */
object AgentHub {
    private val _messages = MutableStateFlow<List<ChatLine>>(emptyList())
    val messages: StateFlow<List<ChatLine>> = _messages.asStateFlow()

    private val _status = MutableStateFlow("Idle")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _siri = MutableStateFlow(SiriState.OFF)
    val siri: StateFlow<SiriState> = _siri.asStateFlow()

    fun setSiri(s: SiriState) {
        _siri.value = s
    }

    private val _mic = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _mic.asStateFlow()

    fun setMicLevel(v: Float) {
        _mic.value = v
    }

    private val _hideBubble = MutableStateFlow(false)
    val hideBubble: StateFlow<Boolean> = _hideBubble.asStateFlow()

    fun setHideBubble(b: Boolean) {
        _hideBubble.value = b
    }

    private val _media = MutableStateFlow<MediaItem?>(null)
    val media: StateFlow<MediaItem?> = _media.asStateFlow()

    fun showMedia(item: MediaItem) {
        _media.value = item
    }

    fun closeMedia() {
        _media.value = null
    }

    private val _confirm = MutableStateFlow<PendingConfirm?>(null)
    val confirm: StateFlow<PendingConfirm?> = _confirm.asStateFlow()

    fun log(role: String, text: String, image: String? = null) {
        _messages.update { (it + ChatLine(role, text, image = image)).takeLast(300) }
    }

    fun setStatus(text: String) {
        _status.value = text
    }

    fun setRunning(value: Boolean) {
        _running.value = value
    }

    fun clearChat() {
        _messages.value = emptyList()
    }

    /** Suspends the agent until the user allows or denies (times out as a denial after 2 minutes). */
    suspend fun askConfirm(title: String, detail: String): Boolean {
        val pending = PendingConfirm(title, detail)
        _confirm.value = pending
        return try {
            withTimeoutOrNull(120_000L) { pending.result.await() } ?: false
        } finally {
            _confirm.value = null
        }
    }

    fun resolveConfirm(allowed: Boolean) {
        _confirm.value?.result?.complete(allowed)
    }
}
