package com.phoneagent.apps

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.phoneagent.PhoneAgentApp
import com.phoneagent.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Detects new installs and removals; describes new apps with AI and notifies the user. */
class PackageReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.data?.schemeSpecificPart ?: return
        if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
        val app = context.applicationContext as PhoneAgentApp
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    Intent.ACTION_PACKAGE_ADDED -> {
                        val entity = app.apps.onInstalled(pkg)
                        if (entity != null) {
                            val detail = if (entity.described) entity.description
                            else "Installed. Add an API key to get an AI description."
                            notifyNewApp(context, entity.label, detail, pkg)
                        }
                    }
                    Intent.ACTION_PACKAGE_REMOVED -> app.apps.onRemoved(pkg)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun notifyNewApp(context: Context, label: String, detail: String, pkg: String) {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) {
            return
        }
        val open = PendingIntent.getActivity(
            context,
            pkg.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, PhoneAgentApp.CH_ALERT)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("New app: $label")
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(pkg.hashCode(), n)
        } catch (e: SecurityException) {
            // Notification permission not granted; nothing else to do.
        }
    }
}
