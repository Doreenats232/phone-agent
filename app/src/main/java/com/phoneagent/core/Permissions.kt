package com.phoneagent.core

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.phoneagent.service.PhoneAccessibilityService

/**
 * One row in the Settings permission checklist.
 * [runtime] is set for normal runtime permissions (requested in-app);
 * [intent] opens the system page for special permissions.
 */
data class PermItem(
    val title: String,
    val why: String,
    val granted: Boolean,
    val runtime: String?,
    val intent: Intent?
)

object Permissions {

    fun items(ctx: Context): List<PermItem> {
        val pkg = ctx.packageName
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val pm = ctx.getSystemService(PowerManager::class.java)
        val notifRuntime = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
        val fullScreenOk = if (Build.VERSION.SDK_INT >= 34) nm.canUseFullScreenIntent() else true
        return listOf(
            PermItem(
                "Accessibility service",
                "Read screens, tap, type, unlock",
                accessibilityEnabled(ctx),
                null,
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            ),
            PermItem(
                "Notification access",
                "Read and reply to messages from any app",
                notificationListenerEnabled(ctx),
                null,
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            ),
            PermItem(
                "Display over other apps",
                "Floating chat bubble",
                Settings.canDrawOverlays(ctx),
                null,
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg"))
            ),
            PermItem(
                "Microphone",
                "Voice commands and wake word",
                granted(ctx, Manifest.permission.RECORD_AUDIO),
                Manifest.permission.RECORD_AUDIO,
                null
            ),
            PermItem(
                "Location",
                "Navigation and \"where am I\"",
                granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION),
                Manifest.permission.ACCESS_FINE_LOCATION,
                null
            ),
            PermItem(
                "Notifications",
                "Alerts and new-app notices",
                Build.VERSION.SDK_INT < 33 || granted(ctx, Manifest.permission.POST_NOTIFICATIONS),
                notifRuntime,
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            ),
            PermItem(
                "SMS read",
                "Read text messages",
                granted(ctx, Manifest.permission.READ_SMS),
                Manifest.permission.READ_SMS,
                null
            ),
            PermItem(
                "SMS send",
                "Send text messages (always confirmed unless auto-send)",
                granted(ctx, Manifest.permission.SEND_SMS),
                Manifest.permission.SEND_SMS,
                null
            ),
            PermItem(
                "Contacts",
                "Resolve names like 'Mom' to phone numbers",
                granted(ctx, Manifest.permission.READ_CONTACTS),
                Manifest.permission.READ_CONTACTS,
                null
            ),
            PermItem(
                "Unrestricted battery",
                "Keeps the wake-word listener alive in Doze",
                pm.isIgnoringBatteryOptimizations(pkg),
                null,
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$pkg"))
            ),
            PermItem(
                "Full-screen alerts",
                "Wake the screen on the wake word (Android 14+)",
                fullScreenOk,
                null,
                if (Build.VERSION.SDK_INT >= 34) {
                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$pkg"))
                } else {
                    null
                }
            )
        )
    }

    fun granted(ctx: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED

    fun accessibilityEnabled(ctx: Context): Boolean {
        if (PhoneAccessibilityService.instance != null) return true
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val target = ComponentName(ctx, PhoneAccessibilityService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(target, ignoreCase = true) }
    }

    fun notificationListenerEnabled(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return enabled.contains(ctx.packageName)
    }
}
