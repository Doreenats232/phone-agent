package com.phoneagent.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.phoneagent.PhoneAgentApp
import com.phoneagent.google.GoogleAccess
import com.phoneagent.google.GoogleApi
import com.phoneagent.messaging.MessagingManager
import com.phoneagent.reminders.Notifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** An action the user approved once and Titan performs later on its own. */
data class ScheduledAction(val id: Int, val kind: String, val whenMillis: Long, val to: String, val subject: String, val body: String)

object ScheduledStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "scheduled.json")

    @Synchronized
    fun all(ctx: Context): List<ScheduledAction> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                ScheduledAction(o.getInt("id"), o.getString("kind"), o.getLong("when"), o.getString("to"), o.optString("subject"), o.optString("body"))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun save(ctx: Context, list: List<ScheduledAction>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("kind", it.kind).put("when", it.whenMillis).put("to", it.to).put("subject", it.subject).put("body", it.body))
        }
        file(ctx).writeText(arr.toString())
    }

    @Synchronized
    fun add(ctx: Context, kind: String, whenMillis: Long, to: String, subject: String, body: String): ScheduledAction {
        val list = all(ctx)
        val a = ScheduledAction((list.maxOfOrNull { it.id } ?: 5000) + 1, kind, whenMillis, to, subject, body)
        save(ctx, list + a)
        return a
    }

    @Synchronized
    fun remove(ctx: Context, id: Int): Boolean {
        val list = all(ctx)
        if (list.none { it.id == id }) return false
        save(ctx, list.filter { it.id != id })
        return true
    }
}

object ScheduledScheduler {
    private fun pi(ctx: Context, id: Int) = PendingIntent.getBroadcast(
        ctx, id,
        Intent(ctx, ScheduledReceiver::class.java).setAction("com.phoneagent.SCHEDULED").putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun schedule(ctx: Context, a: ScheduledAction) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        val at = maxOf(a.whenMillis, System.currentTimeMillis() + 2000L)
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ctx, a.id))
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(ctx, a.id))
    }

    fun cancel(ctx: Context, id: Int) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pi(ctx, id))
    }

    fun rescheduleAll(ctx: Context) {
        ScheduledStore.all(ctx).forEach { schedule(ctx, it) }
    }
}

/** Fires at the scheduled time and sends the pre-approved email or SMS, then tells the user what happened. */
class ScheduledReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        val a = ScheduledStore.all(context).firstOrNull { it.id == id } ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val result = runCatching { perform(context, a) }
                ScheduledStore.remove(context, id)
                val ok = result.isSuccess
                val what = if (a.kind == "email") "email to ${a.to}" else "text to ${a.to}"
                val text = if (ok) "Sent your scheduled $what." else "Couldn't send the scheduled $what: ${result.exceptionOrNull()?.message ?: "unknown error"}"
                Alerts.notify(context, 7300 + id % 100, if (ok) "Scheduled message sent" else "Scheduled message failed", text, "Boss, $text")
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun perform(ctx: Context, a: ScheduledAction) {
        when (a.kind) {
            "email" -> {
                val auth = GoogleAccess.authorize(ctx)
                if (auth !is GoogleAccess.AuthResult.Token) error("Google needs you to sign in again")
                val r = GoogleApi.sendEmail(auth.token, a.to, a.subject, a.body)
                if (r.startsWith("Error", true)) error(r)
            }
            "sms" -> MessagingManager(ctx).sendSms(a.to, a.body)
            else -> error("unknown action")
        }
    }
}
