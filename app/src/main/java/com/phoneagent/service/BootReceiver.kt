package com.phoneagent.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.phoneagent.PhoneAgentApp
import com.phoneagent.voice.VoiceService

/**
 * Restarts the voice listener after reboot, after an app update, and when the watchdog alarm
 * fires (set when the OS kills the service while voice is enabled).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PhoneAgentApp
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            runCatching {
                com.phoneagent.reminders.ReminderScheduler.rescheduleAll(context)
                com.phoneagent.reminders.ReminderScheduler.scheduleDaily(context)
                com.phoneagent.automation.ScheduledScheduler.rescheduleAll(context)
                com.phoneagent.automation.Pulse.schedule(context)
            }
        }
        if (app.settings.bubbleEnabled && android.provider.Settings.canDrawOverlays(context) &&
            (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED)
        ) {
            com.phoneagent.service.OverlayService.start(context)
        }
        if (!app.settings.voiceEnabled) return
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                if (app.settings.bootAutostart) VoiceService.start(context)
            }
            ACTION_RESTART -> VoiceService.start(context)
        }
    }

    companion object {
        const val ACTION_RESTART = "com.phoneagent.RESTART_VOICE"
    }
}
