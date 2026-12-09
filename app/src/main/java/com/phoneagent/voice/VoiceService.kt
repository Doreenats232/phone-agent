package com.phoneagent.voice

import ai.picovoice.porcupine.Porcupine
import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.phoneagent.PhoneAgentApp
import com.phoneagent.core.AgentHub
import com.phoneagent.core.Permissions
import com.phoneagent.core.startForegroundCompat
import com.phoneagent.service.BootReceiver
import com.phoneagent.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/**
 * Always-on voice assistant. Holds the microphone in a foreground service (type microphone),
 * listens offline for the wake word, then runs one spoken command through the agent and speaks the reply.
 * Turns the screen on when the wake word is heard.
 */
class VoiceService : Service() {

    private lateinit var app: PhoneAgentApp
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var engine: WakeEngine? = null
    private var listener: OneShotListener? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var inCommand = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        app = application as PhoneAgentApp
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneAgent:voice")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            app.settings.voiceEnabled = false
            stopSelf()
            return START_NOT_STICKY
        }

        // Must be called promptly after startForegroundService().
        startForegroundCompat(
            NOTIF_ID,
            buildNotification("Starting..."),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        )

        if (!Permissions.granted(this, Manifest.permission.RECORD_AUDIO)) {
            AgentHub.setStatus("Microphone permission is missing for voice")
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock?.isHeld != true) wakeLock?.acquire()
        startWakeEngine()
        return START_STICKY
    }

    private fun customKeywordFile(): File? {
        val name = app.settings.customKeyword
        if (name.isBlank()) return null
        return File(wakeDir(this), name).takeIf { it.exists() }
    }

    private fun startWakeEngine() {
        releaseEngine()
        val s = app.settings
        val keyword = customKeywordFile()
        val displayLabel = if (keyword != null) s.wakeLabel
        else s.wakePreset.lowercase().replaceFirstChar { it.uppercase() }

        var started = false
        if (s.picovoiceKey.isNotBlank()) {
            try {
                val builtin = runCatching { Porcupine.BuiltInKeyword.valueOf(s.wakePreset) }.getOrNull()
                val porcupine = PorcupineEngine(this, s.picovoiceKey, keyword, builtin, { onWakeDetected() }, { msg -> onEngineError(msg) })
                porcupine.start()
                engine = porcupine
                started = true
            } catch (ex: Exception) {
                onEngineError("Porcupine: ${ex.message}")
            }
        }
        if (!started && s.useVosk) {
            val dir = File(filesDir, "vosk-model")
            if (dir.isDirectory) {
                try {
                    val vosk = VoskEngine(dir, listOf(s.wakeLabel), { onWakeDetected() }, { msg -> onEngineError(msg) })
                    vosk.start()
                    engine = vosk
                    started = true
                } catch (ex: Exception) {
                    onEngineError("Vosk: ${ex.message}")
                }
            }
        }
        val status = if (started) {
            "Listening for \"$displayLabel\"..."
        } else {
            "No wake engine running. Add a Picovoice key or download the offline model in Settings."
        }
        AgentHub.setStatus(status)
        updateNotification(status)
    }

    private fun onEngineError(message: String) {
        main.post {
            AgentHub.setStatus("Wake engine error: $message")
        }
    }

    private fun releaseEngine() {
        engine?.release()
        engine = null
    }

    /** Called from the audio thread of the wake engine. */
    private fun onWakeDetected() {
        main.post {
            if (inCommand) return@post
            inCommand = true
            releaseEngine()
            wakeScreen()
            AgentHub.setStatus("Yes? Listening for your command...")
            app.speaker.speak("Yes?")
            main.postDelayed({ startCommandListener() }, 900L)
        }
    }

    private fun startCommandListener() {
        val l = OneShotListener(this, { text -> onCommand(text) }, { reason -> onCommandFailed(reason) })
        listener = l
        l.start()
    }

    private fun onCommand(text: String) {
        listener = null
        val lower = text.lowercase().trim()
        if (lower in STOP_WORDS) {
            app.agent.stop()
            app.speaker.speak("Okay, stopped.")
            finishCommand()
            return
        }
        app.agent.submit(text, "voice")
        scope.launch {
            delay(400)
            AgentHub.running.first { !it }
            finishCommand()
        }
    }

    private fun onCommandFailed(reason: String) {
        listener = null
        AgentHub.log("system", "Voice: $reason")
        if (reason.startsWith("Didn't")) app.speaker.speak("Sorry, I didn't catch that.")
        finishCommand()
    }

    private fun finishCommand() {
        inCommand = false
        listener = null
        if (app.settings.voiceEnabled) startWakeEngine()
    }

    /** Turns the screen on and surfaces the app (full-screen intent, plus a direct start where allowed). */
    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        val pm = getSystemService(PowerManager::class.java)
        val wl = pm.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "PhoneAgent:wake"
        )
        wl.acquire(15_000L)

        val openIntent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_VOICE_WAKE, true)
        val pi = PendingIntent.getActivity(
            this, 2, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val wakeNote = NotificationCompat.Builder(this, PhoneAgentApp.CH_WAKE)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("PhoneAgent is listening")
            .setContentText("Say your command")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(pi, true)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_WAKE_ID, wakeNote)
        runCatching { startActivity(openIntent) }
        main.postDelayed({ getSystemService(NotificationManager::class.java).cancel(NOTIF_WAKE_ID) }, 4000L)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, VoiceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, PhoneAgentApp.CH_VOICE)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("PhoneAgent voice is on")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Turn off", stop)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun scheduleRestart() {
        val pi = PendingIntent.getBroadcast(
            this, 42,
            Intent(this, BootReceiver::class.java).setAction(BootReceiver.ACTION_RESTART),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        getSystemService(AlarmManager::class.java).set(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + 3000L,
            pi
        )
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (app.settings.voiceEnabled) scheduleRestart()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        releaseEngine()
        listener?.cancel()
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        AgentHub.setStatus("Voice listener off")
        if (app.settings.voiceEnabled) scheduleRestart()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.phoneagent.voice.STOP"
        private const val NOTIF_ID = 1001
        private const val NOTIF_WAKE_ID = 1002
        private val STOP_WORDS = setOf("stop", "cancel", "never mind", "nevermind", "stop it")

        /** Custom .ppn keywords and other user files live here (adb-pushable and visible to file managers). */
        fun wakeDir(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "wake")

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, VoiceService::class.java))
            }
        }
    }
}
