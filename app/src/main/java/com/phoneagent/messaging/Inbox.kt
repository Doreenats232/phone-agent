package com.phoneagent.messaging

import android.app.Notification

/** A message-like notification captured by NotifListener. [reply] is the inline-reply action if the app offers one. */
data class IncomingMsg(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val time: Long,
    val reply: Notification.Action?
)

/** In-memory ring buffer of recent message notifications (newest first). */
object Inbox {
    private val items = ArrayDeque<IncomingMsg>()

    @Synchronized
    fun add(message: IncomingMsg) {
        items.removeAll { it.key == message.key }
        items.addFirst(message)
        while (items.size > 100) items.removeLast()
    }

    @Synchronized
    fun recent(limit: Int): List<IncomingMsg> = items.take(limit)

    @Synchronized
    fun lastReplyable(): IncomingMsg? = items.firstOrNull { it.reply != null }

    @Synchronized
    fun findBySender(name: String): IncomingMsg? = items.firstOrNull {
        it.reply != null && (it.title.contains(name, ignoreCase = true) || it.app.contains(name, ignoreCase = true))
    }
}
