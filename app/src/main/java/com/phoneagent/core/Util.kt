package com.phoneagent.core

import android.app.Notification
import android.app.Service
import androidx.core.app.ServiceCompat

/**
 * Promotes a service to foreground. [type] must be a ServiceInfo.FOREGROUND_SERVICE_TYPE_* value
 * on Android 10+ (pass 0 on older releases).
 */
fun Service.startForegroundCompat(id: Int, notification: Notification, type: Int) {
    ServiceCompat.startForeground(this, id, notification, type)
}
