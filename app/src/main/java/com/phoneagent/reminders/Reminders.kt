package com.phoneagent.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

data class Reminder(val id: Int, val title: String, val whenMillis: Long, val repeat: String, val note: String)

/** Reminders live in a small JSON file so they survive app restarts. */
object ReminderStore {
    private fun file(ctx: Context) = File(ctx.filesDir, "reminders.json")

    @Synchronized
    fun all(ctx: Context): List<Reminder> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                Reminder(o.getInt("id"), o.getString("title"), o.getLong("when"), o.optString("repeat", "none"), o.optString("note"))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun save(ctx: Context, list: List<Reminder>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("title", it.title).put("when", it.whenMillis).put("repeat", it.repeat).put("note", it.note))
        }
        file(ctx).writeText(arr.toString())
    }

    @Synchronized
    fun add(ctx: Context, title: String, whenMillis: Long, repeat: String, note: String): Reminder {
        val list = all(ctx)
        val r = Reminder((list.maxOfOrNull { it.id } ?: 1000) + 1, title, whenMillis, repeat, note)
        save(ctx, list + r)
        return r
    }

    @Synchronized
    fun remove(ctx: Context, id: Int): Boolean {
        val list = all(ctx)
        if (list.none { it.id == id }) return false
        save(ctx, list.filter { it.id != id })
        return true
    }

    @Synchronized
    fun replace(ctx: Context, r: Reminder) {
        save(ctx, all(ctx).filter { it.id != r.id } + r)
    }

    fun parseLocal(iso: String): Long {
        val ldt = LocalDateTime.parse(iso.trim())
        return ldt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    fun format(millis: Long): String =
        ZonedDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm"))

    fun nextTime(millis: Long, repeat: String): Long? {
        val z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault())
        val next = when (repeat) {
            "daily" -> z.plusDays(1)
            "weekly" -> z.plusWeeks(1)
            "yearly" -> z.plusYears(1)
            else -> return null
        }
        return next.toInstant().toEpochMilli()
    }
}

object ReminderScheduler {
    private const val DAILY_CODE = 77

    private fun setAlarm(ctx: Context, at: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun reminderIntent(ctx: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, id,
            Intent(ctx, ReminderReceiver::class.java).setAction("com.phoneagent.REMINDER").putExtra("id", id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun schedule(ctx: Context, r: Reminder) {
        if (r.whenMillis > System.currentTimeMillis()) setAlarm(ctx, r.whenMillis, reminderIntent(ctx, r.id))
    }

    fun cancel(ctx: Context, id: Int) {
        ctx.getSystemService(AlarmManager::class.java).cancel(reminderIntent(ctx, id))
    }

    fun rescheduleAll(ctx: Context) {
        ReminderStore.all(ctx).forEach { schedule(ctx, it) }
    }

    /** Schedules the next 8:00 AM heads-up check. */
    fun scheduleDaily(ctx: Context) {
        val now = ZonedDateTime.now()
        var next = now.withHour(8).withMinute(0).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val pi = PendingIntent.getBroadcast(
            ctx, DAILY_CODE,
            Intent(ctx, DailyReceiver::class.java).setAction("com.phoneagent.DAILY"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        setAlarm(ctx, next.toInstant().toEpochMilli(), pi)
    }
}
