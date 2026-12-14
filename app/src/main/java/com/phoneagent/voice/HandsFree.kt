package com.phoneagent.voice

import android.content.Intent
import com.phoneagent.PhoneAgentApp
import java.io.File

/** One-tap setup for "say the name and it listens": picks the offline wake engine, downloads its model, starts the service. */
object HandsFree {

    suspend fun enable(app: PhoneAgentApp, say: (String) -> Unit): Boolean {
        val s = app.settings
        if (s.picovoiceKey.isBlank()) {
            s.useVosk = true
            if (!File(app.filesDir, "vosk-model").isDirectory) {
                say("Setting up hands-free: downloading the wake-word model (about 40 MB)...")
                try {
                    ModelDownloader.download(app)
                } catch (e: Exception) {
                    say("Download failed: ${e.message}. Check your internet and tap Turn on again.")
                    return false
                }
            }
        }
        s.voiceEnabled = true
        VoiceService.start(app)
        say("Hands-free is on. Say \"${s.wakeLabel}\" from any screen.")
        return true
    }

    fun disable(app: PhoneAgentApp) {
        app.settings.voiceEnabled = false
        app.stopService(Intent(app, VoiceService::class.java))
    }
}
