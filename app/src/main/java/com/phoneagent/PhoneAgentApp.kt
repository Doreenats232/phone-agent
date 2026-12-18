package com.phoneagent

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.phoneagent.agent.AgentController
import com.phoneagent.apps.AppsManager
import com.phoneagent.data.AgentDatabase
import com.phoneagent.data.AppSettings
import com.phoneagent.voice.Speaker

class PhoneAgentApp : Application() {

    val settings: AppSettings by lazy { AppSettings(this) }
    val db: AgentDatabase by lazy { AgentDatabase.get(this) }
    val speaker: Speaker by lazy { Speaker(this, settings) }
    val agent: AgentController by lazy { AgentController(this) }
    val apps: AppsManager by lazy { AppsManager(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        listOf(
            NotificationChannel(CH_VOICE, "Voice assistant", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Shown while the wake-word listener is running" },
            NotificationChannel(CH_ALERT, "Alerts and new apps", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = "New app detection and agent alerts" },
            NotificationChannel(CH_WAKE, "Wake-up", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Wakes the screen when the wake word is heard" },
            NotificationChannel(CH_REMINDER, "Reminders and heads-ups", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "Your reminders and special-day heads-ups" },
            NotificationChannel(CH_OVERLAY, "Floating bubble", NotificationManager.IMPORTANCE_MIN)
                .apply { description = "Keeps the floating assistant bubble alive" }
        ).forEach { nm.createNotificationChannel(it) }
        runCatching { com.phoneagent.reminders.ReminderScheduler.scheduleDaily(this) }
        runCatching { com.phoneagent.automation.Pulse.ensure(this) }
        com.phoneagent.overlay.SiriOverlay.start(this)
    }

    companion object {
        const val CH_VOICE = "voice"
        const val CH_ALERT = "alerts"
        const val CH_WAKE = "wake"
        const val CH_OVERLAY = "overlay"
        const val CH_REMINDER = "reminders"
        lateinit var instance: PhoneAgentApp
    }
}
