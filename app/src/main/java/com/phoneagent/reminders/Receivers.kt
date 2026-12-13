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
    fun post(ctx: Context, id: Int, title: String, text: String) {
        val open = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(ctx, PhoneAgentApp.CH_REMINDER)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (_: SecurityException) {
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        val r = ReminderStore.all(context).firstOrNull { it.id == id } ?: return
        Notifier.post(context, id, "Reminder", if (r.note.isBlank()) r.title else "${r.title}\n${r.note}")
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
