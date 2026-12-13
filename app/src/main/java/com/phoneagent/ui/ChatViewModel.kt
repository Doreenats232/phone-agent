package com.phoneagent.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import com.phoneagent.voice.OneShotListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** Bridges the chat UI to the agent, the shared hub state, the microphone and call mode. */
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val phone = application as PhoneAgentApp

    val messages = AgentHub.messages
    val status = AgentHub.status
    val running = AgentHub.running
    val confirm = AgentHub.confirm

    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    private val _attached = MutableStateFlow<String?>(null)
    val attached: StateFlow<String?> = _attached.asStateFlow()

    private val _files = MutableStateFlow<List<String>>(emptyList())
    val files: StateFlow<List<String>> = _files.asStateFlow()

    private val _inCall = MutableStateFlow(false)
    val inCall: StateFlow<Boolean> = _inCall.asStateFlow()

    /** listening, thinking or speaking */
    private val _callPhase = MutableStateFlow("listening")
    val callPhase: StateFlow<String> = _callPhase.asStateFlow()

    private var listener: OneShotListener? = null
    private var callJob: Job? = null
    private var callError: String = ""

    fun send(text: String) {
        val img = _attached.value
        val names = _files.value
        _attached.value = null
        _files.value = emptyList()
        val note = if (names.isEmpty()) "" else "\n[Attached files: ${names.joinToString()}. Use these names with gmail_send or drive_upload.]"
        phone.agent.submit(text + note, "chat", img)
    }

    fun attachFile(uri: Uri) {
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) { com.phoneagent.files.AttachmentStore.fromUri(getApplication(), uri) }
            if (name != null) _files.value = _files.value + name else AgentHub.log("system", "Couldn't read that file (max 20 MB).")
        }
    }

    fun removeFile(name: String) {
        _files.value = _files.value - name
    }

    fun attachImage(uri: Uri) {
        viewModelScope.launch {
            val b64 = withContext(Dispatchers.IO) { encodeImage(uri) }
            if (b64 != null) _attached.value = b64 else AgentHub.log("system", "Couldn't read that image.")
        }
    }

    fun attachBase64(b64: String) {
        _attached.value = b64
    }

    fun clearAttachment() {
        _attached.value = null
    }

    private fun encodeImage(uri: Uri): String? = runCatching {
        val resolver = getApplication<Application>().contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val scale = 1024f / maxOf(bmp.width, bmp.height)
        if (scale < 1f) {
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }.getOrNull()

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

    // ---- Call mode: hands-free listen -> think -> speak loop ----

    fun startCall() {
        if (_inCall.value) return
        _listening.value = false
        listener?.cancel()
        _inCall.value = true
        phone.speaker.forceSpeak = true
        callJob = viewModelScope.launch { callLoop() }
    }

    fun endCall() {
        _inCall.value = false
        callJob?.cancel()
        callJob = null
        listener?.cancel()
        listener = null
        phone.speaker.stopNow()
        phone.speaker.forceSpeak = false
        if (AgentHub.running.value) phone.agent.stop()
    }

    private suspend fun callLoop() {
        var misses = 0
        while (_inCall.value) {
            _callPhase.value = "listening"
            val text = listenOnce()
            if (!_inCall.value) break
            if (text == null) {
                misses++
                val fatal = callError.contains("permission", true) || callError.contains("not available", true)
                if (fatal || misses >= 6) {
                    AgentHub.log("system", if (fatal) "Call ended: $callError" else "Call ended: I didn't hear anything.")
                    endCall()
                    break
                }
                delay(300)
                continue
            }
            misses = 0
            _callPhase.value = "thinking"
            phone.agent.submit(text, "voice")
            delay(400)
            AgentHub.running.first { !it }
            if (!_inCall.value) break
            _callPhase.value = "speaking"
            delay(500)
            while (phone.speaker.isSpeaking() && _inCall.value) delay(200)
            delay(300)
        }
    }

    private suspend fun listenOnce(): String? = suspendCancellableCoroutine { cont ->
        val l = OneShotListener(
            getApplication<Application>(),
            { t -> if (cont.isActive) cont.resume(t) },
            { r ->
                callError = r
                if (cont.isActive) cont.resume(null)
            }
        )
        listener = l
        cont.invokeOnCancellation { l.cancel() }
        l.start()
    }

    override fun onCleared() {
        listener?.cancel()
        callJob?.cancel()
        super.onCleared()
    }
}
