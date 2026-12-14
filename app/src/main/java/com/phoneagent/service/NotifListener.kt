package com.phoneagent.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.phoneagent.messaging.IncomingMsg
import com.phoneagent.messaging.Inbox

/**
 * Reads message notifications from every app. Those offering an inline reply (RemoteInput)
 * can be answered by the agent without opening the app.
 */
class NotifListener : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n: Notification = sbn.notification ?: return
        val extras = n.extras ?: return
        recordForDigest(sbn, n, extras)
        val replyAction = n.actions?.firstOrNull { action ->
            action.remoteInputs?.any { it.allowFreeFormInput } == true
        }
        val isMessage = n.category == Notification.CATEGORY_MESSAGE || replyAction != null
        if (!isMessage) return
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (text.isNullOrBlank()) return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val appLabel = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (e: Exception) {
            sbn.packageName
        }
        Inbox.add(IncomingMsg(sbn.key, sbn.packageName, appLabel, title, text, sbn.postTime, replyAction))
    }

    private fun recordForDigest(sbn: StatusBarNotification, n: Notification, extras: android.os.Bundle) {
        if (!(application as com.phoneagent.PhoneAgentApp).settings.logNotifications) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0 || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (e: Exception) {
            sbn.packageName
        }
        com.phoneagent.messaging.NotifLog.add(this, com.phoneagent.messaging.NotifEntry(sbn.key, label, title, text, sbn.postTime))
    }

    companion object {
        @Volatile
        var instance: NotifListener? = null
    }
}
