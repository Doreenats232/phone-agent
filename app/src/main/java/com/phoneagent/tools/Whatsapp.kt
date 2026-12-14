package com.phoneagent.tools

import android.content.Context
import android.telephony.TelephonyManager

object WhatsappTools {

    private val dial = mapOf(
        "ug" to "256", "ke" to "254", "tz" to "255", "rw" to "250", "bi" to "257", "ss" to "211", "cd" to "243",
        "et" to "251", "ng" to "234", "gh" to "233", "za" to "27", "zm" to "260", "zw" to "263", "us" to "1",
        "ca" to "1", "gb" to "44", "in" to "91", "ae" to "971", "sa" to "966", "eg" to "20", "cn" to "86",
        "de" to "49", "fr" to "33"
    )

    /** Turns a phone number into the international digits WhatsApp links need, or null if the country is unknown. */
    fun normalize(ctx: Context, raw: String): String? {
        val trimmed = raw.trim()
        val digits = trimmed.filter { it.isDigit() }
        if (digits.length < 7) return null
        if (trimmed.startsWith("+")) return digits
        if (digits.startsWith("00")) return digits.drop(2)
        if (digits.startsWith("0")) {
            val sim = runCatching { ctx.getSystemService(TelephonyManager::class.java).simCountryIso }.getOrNull().orEmpty().lowercase()
            val code = dial[sim] ?: return null
            return code + digits.drop(1)
        }
        return if (digits.length >= 10) digits else null
    }
}
