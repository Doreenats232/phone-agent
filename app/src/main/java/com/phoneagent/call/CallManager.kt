package com.phoneagent.call

import android.content.Context
import android.content.Intent
import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import com.phoneagent.voice.OneShotListener
import com.phoneagent.voice.VoiceService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * The hands-free "call" loop (listen, think, speak, repeat). It lives here instead of in a screen so it keeps
 * running when the app is in the background, kept alive by [CallService].
 */
object CallManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _inCall = MutableStateFlow(false)
    val inCall: StateFlow<Boolean> = _inCall.asStateFlow()

    /** listening, thinking or speaking */
    private val _phase = MutableStateFlow("listening")
    val phase: StateFlow<String> = _phase.asStateFlow()

    private var job: Job? = null
    private var listener: OneShotListener? = null
    private var callError = ""
    private var voiceWasOn = false

    fun start(app: PhoneAgentApp) {
        if (_inCall.value) return
        _inCall.value = true
        voiceWasOn = app.settings.voiceEnabled
        if (voiceWasOn) {
            // The wake-word listener would fight the call for the microphone.
            runCatching { app.startService(Intent(app, VoiceService::class.java).setAction(VoiceService.ACTION_STOP)) }
        }
        app.speaker.forceSpeak = true
        CallService.start(app)
        job = scope.launch { loop(app) }
    }

    fun end(app: PhoneAgentApp) {
        if (!_inCall.value) return
        _inCall.value = false
        job?.cancel()
        job = null
        listener?.cancel()
        listener = null
        app.speaker.stopNow()
        app.speaker.forceSpeak = false
        if (AgentHub.running.value) app.agent.stop()
        CallService.stop(app)
        if (voiceWasOn) {
            app.settings.voiceEnabled = true
            VoiceService.start(app)
        }
    }

    private suspend fun loop(app: PhoneAgentApp) {
        var misses = 0
        while (_inCall.value) {
            _phase.value = "listening"
            val text = listenOnce(app)
            if (!_inCall.value) break
            if (text == null) {
                misses++
                val fatal = callError.contains("permission", true) || callError.contains("not available", true)
                if (fatal || misses >= 6) {
                    AgentHub.log("system", if (fatal) "Call ended: $callError" else "Call ended: I didn't hear anything.")
                    end(app)
                    break
                }
                delay(300)
                continue
            }
            misses = 0
            _phase.value = "thinking"
            app.agent.submit(text, "voice")
            delay(400)
            AgentHub.running.first { !it }
            if (!_inCall.value) break
            _phase.value = "speaking"
            delay(500)
            while (app.speaker.isSpeaking() && _inCall.value) delay(200)
            delay(300)
        }
    }

    private suspend fun listenOnce(context: Context): String? = suspendCancellableCoroutine { cont ->
        val l = OneShotListener(
            context,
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
}
