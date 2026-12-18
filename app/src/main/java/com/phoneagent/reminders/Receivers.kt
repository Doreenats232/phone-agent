package com.phoneagent.reminders

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.phoneagent.PhoneAgentApp
import com.phoneagent.google.GoogleAccess
import com.phoneagent.google.GoogleApi
import com.phoneagent.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

object Notifier {
    fun post(ctx: Context, id: Int, title: String, text: String, snoozeTitle: String? = null, snoozeNote: String = "", silent: Boolean = false) {
        val open = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(ctx, PhoneAgentApp.CH_REMINDER)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setSilent(silent)
            .setContentIntent(open)
        if (snoozeTitle != null) {
            fun snoozeIntent(minutes: Int, code: Int) = PendingIntent.getBroadcast(
                ctx, id * 10 + code,
                Intent(ctx, ReminderReceiver::class.java).setAction(ReminderReceiver.ACTION_SNOOZE)
                    .putExtra("title", snoozeTitle).putExtra("note", snoozeNote)
                    .putExtra("minutes", minutes).putExtra("nid", id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Snooze 10 min", snoozeIntent(10, 1))
            builder.addAction(0, "Snooze 1 hour", snoozeIntent(60, 2))
        }
        val n = builder.build()
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (_: SecurityException) {
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_SNOOZE = "com.phoneagent.SNOOZE"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_SNOOZE) {
            val minutes = intent.getIntExtra("minutes", 10)
            val title = intent.getStringExtra("title").orEmpty()
            val note = intent.getStringExtra("note").orEmpty()
            val nid = intent.getIntExtra("nid", -1)
            val at = System.currentTimeMillis() + minutes * 60_000L
            val snoozed = ReminderStore.add(context, title, at, "none", note)
            ReminderScheduler.schedule(context, snoozed)
            runCatching { NotificationManagerCompat.from(context).cancel(nid) }
            return
        }
        val id = intent.getIntExtra("id", -1)
        val r = ReminderStore.all(context).firstOrNull { it.id == id } ?: return
        Notifier.post(context, id, "Reminder", if (r.note.isBlank()) r.title else "${r.title}\n${r.note}", r.title, r.note)
        val next = ReminderStore.nextTime(r.whenMillis, r.repeat)
        if (next != null) {
            val updated = r.copy(whenMillis = next)
            ReminderStore.replace(context, updated)
            ReminderScheduler.schedule(context, updated)
        } else {
            ReminderStore.remove(context, id)
        }
    }
}

/** Fires every morning at 8:00: "Tomorrow is Christmas", plus today's and tomorrow's calendar events. */
class DailyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PhoneAgentApp
        ReminderScheduler.scheduleDaily(context)
        if (!app.settings.dailyHeadsUp) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val today = LocalDate.now()
                val lines = mutableListOf<String>()
                runCatching {
                    Holidays.ensure(context, today.year)
                    if (today.monthValue == 12) Holidays.ensure(context, today.year + 1)
                }
                SpecialDays.on(context, today).forEach { lines += "Today is $it." }
                SpecialDays.on(context, today.plusDays(1)).forEach { lines += "Tomorrow is $it." }
                runCatching {
                    com.phoneagent.tools.MapsTools.lastKnown(context)?.let { loc ->
                        com.phoneagent.weather.Weather.alert(loc.latitude, loc.longitude)?.let { lines += it }
                    }
                }
                if (app.settings.googleConnected) {
                    val auth = GoogleAccess.authorize(context)
                    if (auth is GoogleAccess.AuthResult.Token) {
                        val events = runCatching { GoogleApi.listEvents(auth.token, 2) }.getOrDefault("")
                        if (events.isNotBlank() && !events.startsWith("No events")) {
                            lines += "Coming up:\n" + events.lines().take(4).joinToString("\n")
                        }
                    }
                }
                if (lines.isNotEmpty()) Notifier.post(context, 7001, "Heads-up", lines.joinToString("\n"))
            } finally {
                pending.finish()
            }
        }
    }
}
