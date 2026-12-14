package com.phoneagent.tools

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import java.util.Calendar

/** Small system controls that need no screen automation. */
object PhoneControls {

    private fun launch(ctx: Context, i: Intent): Boolean = try {
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }

    fun setAlarm(ctx: Context, hour: Int, minute: Int, label: String, days: List<String>): Boolean {
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val map = mapOf(
            "mon" to Calendar.MONDAY, "tue" to Calendar.TUESDAY, "wed" to Calendar.WEDNESDAY, "thu" to Calendar.THURSDAY,
            "fri" to Calendar.FRIDAY, "sat" to Calendar.SATURDAY, "sun" to Calendar.SUNDAY
        )
        val d = days.mapNotNull { map[it.lowercase().take(3)] }
        if (d.isNotEmpty()) i.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(d))
        return launch(ctx, i)
    }

    fun setTimer(ctx: Context, seconds: Int, label: String): Boolean =
        launch(
            ctx,
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_MESSAGE, label)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )

    fun flashlight(ctx: Context, on: Boolean): Boolean = runCatching {
        val cm = ctx.getSystemService(CameraManager::class.java)
        val id = cm.cameraIdList.first { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        cm.setTorchMode(id, on)
        true
    }.getOrDefault(false)

    private fun stream(name: String): Int = when (name.lowercase()) {
        "ring", "ringer", "ringtone" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "notification" -> AudioManager.STREAM_NOTIFICATION
        else -> AudioManager.STREAM_MUSIC
    }

    /** Sets a volume stream to a percentage. Returns the percentage actually set, or null on failure. */
    fun setVolume(ctx: Context, which: String, percent: Int): Int? = runCatching {
        val am = ctx.getSystemService(AudioManager::class.java)
        val s = stream(which)
        val max = am.getStreamMaxVolume(s)
        val idx = (percent.coerceIn(0, 100) * max / 100.0).toInt()
        am.setStreamVolume(s, idx, AudioManager.FLAG_SHOW_UI)
        if (max == 0) 0 else idx * 100 / max
    }.getOrNull()

    fun getVolume(ctx: Context, which: String): Int {
        val am = ctx.getSystemService(AudioManager::class.java)
        val s = stream(which)
        val max = am.getStreamMaxVolume(s)
        return if (max == 0) 0 else am.getStreamVolume(s) * 100 / max
    }

    fun mediaKey(ctx: Context, action: String): Boolean {
        val code = when (action.lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        return runCatching {
            val am = ctx.getSystemService(AudioManager::class.java)
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            true
        }.getOrDefault(false)
    }

    /** Returns null on success, otherwise a message to give the user. */
    fun setBrightness(ctx: Context, percent: Int): String? {
        if (!Settings.System.canWrite(ctx)) {
            launch(ctx, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}")))
            return "Brightness needs the 'Modify system settings' permission. I opened that page: ask the user to allow it, then try again."
        }
        return runCatching {
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (percent.coerceIn(1, 100) * 255 / 100))
            null
        }.getOrElse { "Couldn't change brightness." }
    }

    fun openSettingsPage(ctx: Context, page: String): Boolean {
        val action = when (page.lowercase()) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            "dnd" -> "android.settings.ZEN_MODE_PRIORITY_SETTINGS"
            "hotspot" -> Settings.ACTION_WIRELESS_SETTINGS
            "data" -> Settings.ACTION_DATA_ROAMING_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return launch(ctx, Intent(action))
    }
}
