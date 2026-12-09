package com.phoneagent.messaging

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** SMS read/send, contact lookup, and inline notification replies. */
class MessagingManager(private val context: Context) {

    private val timeFormat = SimpleDateFormat("MMM d HH:mm", Locale.getDefault())

    fun readSms(limit: Int): List<String> {
        return try {
            val out = mutableListOf<String>()
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                null,
                null,
                "${Telephony.Sms.DATE} DESC LIMIT $limit"
            )?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val address = c.getString(0).orEmpty()
                    val body = c.getString(1).orEmpty()
                    val date = c.getLong(2)
                    out += "${timeFormat.format(Date(date))} from $address: $body"
                }
            }
            out
        } catch (e: SecurityException) {
            listOf("SMS permission not granted. Enable it in Settings.")
        }
    }

    /** Returns a dialable number for a phone number string or a contact name, or null. */
    fun resolveNumber(to: String): String? {
        val t = to.trim()
        if (Regex("^\\+?[0-9 ()-]{5,}$").matches(t)) {
            return t.filter { it.isDigit() || it == '+' }
        }
        return try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
                arrayOf("%$t%"),
                null
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: SecurityException) {
            null
        }
    }

    @Suppress("DEPRECATION")
    fun sendSms(number: String, text: String) {
        val sms: SmsManager = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(SmsManager::class.java)
        } else {
            SmsManager.getDefault()
        }
        sms.sendMultipartTextMessage(number, null, sms.divideMessage(text), null, null)
    }

    /** Sends an inline reply through the notification's RemoteInput action. */
    fun reply(message: IncomingMsg, text: String): Boolean {
        val action = message.reply ?: return false
        val inputs = action.remoteInputs ?: return false
        val fillIn = Intent()
        val results = Bundle()
        inputs.forEach { results.putCharSequence(it.resultKey, text) }
        RemoteInput.addResultsToIntent(inputs, fillIn, results)
        return try {
            action.actionIntent.send(context, 0, fillIn)
            true
        } catch (e: PendingIntent.CanceledException) {
            false
        }
    }
}
