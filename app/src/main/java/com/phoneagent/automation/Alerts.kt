package com.phoneagent.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.speech.tts.TextToSpeech
import com.phoneagent.PhoneAgentApp
import com.phoneagent.google.GoogleAccess
import com.phoneagent.google.GoogleApi
import com.phoneagent.reminders.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.util.Locale

/** Notification plus (optionally) a spoken line. Both stay quiet during quiet hours. */
object Alerts {
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val queue = ArrayDeque<String>()

    fun quietNow(ctx: Context): Boolean {
        val s = (ctx.applicationContext as PhoneAgentApp).settings
        if (!s.quietHours) return false
        val h = LocalTime.now().hour
        val a = s.quietStart
        val b = s.quietEnd
        return if (a == b) false else if (a < b) h in a until b else h >= a || h < b
    }

    fun notify(ctx: Context, id: Int, title: String, text: String, spoken: String = text) {
        val quiet = quietNow(ctx)
        Notifier.post(ctx, id, title, text, silent = quiet)
        if (!quiet) say(ctx, spoken)
    }

    private fun say(ctx: Context, text: String) {
        val app = ctx.applicationContext as PhoneAgentApp
        if (!app.settings.spokenAlerts) return
        val am = ctx.getSystemService(AudioManager::class.java)
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL || am.mode != AudioManager.MODE_NORMAL) return
        synchronized(this) {
            if (ttsReady) {
                tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "alert")
            } else {
                queue.add(text)
                if (tts == null) {
                    tts = TextToSpeech(app) { status ->
                        synchronized(this) {
                            if (status == TextToSpeech.SUCCESS) {
                                tts?.language = Locale.getDefault()
                                ttsReady = true
                                while (queue.isNotEmpty()) tts?.speak(queue.removeFirst(), TextToSpeech.QUEUE_ADD, null, "alert")
                            } else {
                                tts = null
                                queue.clear()
                            }
                        }
                    }
                }
            }
        }
    }
}

object Pulse {
    private const val CODE = 78
    private const val EVERY = 15 * 60_000L

    /** Starts the cycle only if it isn't already running, so opening the app doesn't keep pushing it back. */
    fun ensure(ctx: Context) {
        val existing = PendingIntent.getBroadcast(
            ctx, CODE, Intent(ctx, PulseReceiver::class.java).setAction("com.phoneagent.PULSE"),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing == null) schedule(ctx)
    }

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, CODE, Intent(ctx, PulseReceiver::class.java).setAction("com.phoneagent.PULSE"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + EVERY, pi)
    }
}

/** Every ~15 minutes: new mail, battery full. Reschedules itself. */
class PulseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Pulse.schedule(context)
        val app = context.applicationContext as PhoneAgentApp
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (app.settings.alertBattery) batteryCheck(context)
                if (app.settings.alertEmail && app.settings.googleConnected) emailCheck(context)
            } finally {
                pending.finish()
            }
        }
    }

    private fun batteryCheck(ctx: Context) {
        val st = ctx.getSharedPreferences("alert_state", Context.MODE_PRIVATE)
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else return
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val name = (ctx.applicationContext as PhoneAgentApp).settings.callName
        if (charging && pct >= 100 && !st.getBoolean("full", false)) {
            st.edit().putBoolean("full", true).apply()
            Alerts.notify(ctx, 7102, "Battery full", "Your phone is fully charged. You can unplug it.", "Hey $name, your phone is fully charged. You can unplug it.")
        }
        if (!charging || pct < 95) st.edit().putBoolean("full", false).apply()
        if (!charging && pct <= 15 && !st.getBoolean("low", false)) {
            st.edit().putBoolean("low", true).apply()
            Alerts.notify(ctx, 7101, "Battery low", "Battery is at $pct%. Plug in soon.", "Hey $name, your battery is at $pct percent. Plug in soon.")
        }
        if (charging || pct >= 25) st.edit().putBoolean("low", false).apply()
    }

    private suspend fun emailCheck(ctx: Context) {
        val auth = GoogleAccess.authorize(ctx)
        if (auth !is GoogleAccess.AuthResult.Token) return
        val mails = runCatching { GoogleApi.unreadInbox(auth.token, 10) }.getOrNull() ?: return
        val st = ctx.getSharedPreferences("alert_state", Context.MODE_PRIVATE)
        val seen = st.getStringSet("seen_mail", null)
        val ids = mails.map { it.first }
        if (seen == null) {
            st.edit().putStringSet("seen_mail", ids.toSet()).apply()
            return
        }
        val fresh = mails.filter { it.first !in seen }
        st.edit().putStringSet("seen_mail", (seen + ids).toList().takeLast(200).toSet()).apply()
        if (fresh.isEmpty()) return
        val name = (ctx.applicationContext as PhoneAgentApp).settings.callName
        fun who(from: String) = from.substringBefore('<').trim().trim('"').ifBlank { from }
        val text = if (fresh.size == 1) "New email from ${who(fresh[0].second)}: ${fresh[0].third}"
        else "${fresh.size} new emails, latest from ${who(fresh[0].second)}: ${fresh[0].third}"
        Alerts.notify(ctx, 7103, "New email", text, "Hey $name, " + text.replaceFirstChar { it.lowercase() })
    }
}

/** Android sends this when the battery drops to about 15%. */
class BatteryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PhoneAgentApp
        if (!app.settings.alertBattery || intent.action != Intent.ACTION_BATTERY_LOW) return
        val st = context.getSharedPreferences("alert_state", Context.MODE_PRIVATE)
        if (st.getBoolean("low", false)) return
        st.edit().putBoolean("low", true).apply()
        Alerts.notify(context, 7101, "Battery low", "Battery is low. Plug in soon.", "Hey ${app.settings.callName}, your battery is low. Plug in soon.")
    }
}
