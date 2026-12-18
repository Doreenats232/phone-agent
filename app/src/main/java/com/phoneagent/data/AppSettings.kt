package com.phoneagent.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * All user settings, stored in EncryptedSharedPreferences (AES-256-GCM values, AES-256-SIV keys,
 * master key held in the Android Keystore).
 */
class AppSettings(context: Context) {

    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "phoneagent_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    private fun str(key: String, default: String): String = prefs.getString(key, default) ?: default
    private fun bool(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    private fun putStr(key: String, value: String) = prefs.edit().putString(key, value).apply()
    private fun putBool(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()

    // ---- Alerts ----
    var spokenAlerts: Boolean
        get() = bool("spoken_alerts", true)
        set(value) { putBool("spoken_alerts", value) }

    var alertEmail: Boolean
        get() = bool("alert_email", true)
        set(value) { putBool("alert_email", value) }

    var alertCalls: Boolean
        get() = bool("alert_calls", true)
        set(value) { putBool("alert_calls", value) }

    var alertBattery: Boolean
        get() = bool("alert_battery", true)
        set(value) { putBool("alert_battery", value) }

    var quietHours: Boolean
        get() = bool("quiet_on", true)
        set(value) { putBool("quiet_on", value) }

    var quietStart: Int
        get() = prefs.getInt("quiet_start", 22)
        set(value) { prefs.edit().putInt("quiet_start", value.coerceIn(0, 23)).apply() }

    var quietEnd: Int
        get() = prefs.getInt("quiet_end", 6)
        set(value) { prefs.edit().putInt("quiet_end", value.coerceIn(0, 23)).apply() }

    var callName: String
        get() = str("call_name", "boss")
        set(value) { putStr("call_name", value.trim().ifBlank { "boss" }) }

    // ---- Google account ----
    var googleConnected: Boolean
        get() = bool("google_on", false)
        set(value) {
            putBool("google_on", value)
        }

    var googleEmail: String
        get() = str("google_email", "")
        set(value) {
            putStr("google_email", value)
        }

    var bubbleEnabled: Boolean
        get() = bool("bubble_on", false)
        set(value) {
            putBool("bubble_on", value)
        }

    var logNotifications: Boolean
        get() = bool("log_notifs", true)
        set(value) {
            putBool("log_notifs", value)
        }

    var accurateListening: Boolean
        get() = bool("accurate_listening", true)
        set(value) {
            putBool("accurate_listening", value)
        }

    var naturalVoice: Boolean
        get() = bool("natural_voice", true)
        set(value) {
            putBool("natural_voice", value)
        }

    var voiceName: String
        get() = str("voice_name", "Kore")
        set(value) {
            putStr("voice_name", value.trim())
        }

    var voiceModel: String
        get() = str("voice_model", "gemini-3.1-flash-tts-preview")
        set(value) {
            putStr("voice_model", value.trim())
        }

    var countryCode: String
        get() = str("country_code", "")
        set(value) {
            putStr("country_code", value.trim().uppercase())
        }

    var dailyHeadsUp: Boolean
        get() = bool("daily_headsup", true)
        set(value) {
            putBool("daily_headsup", value)
        }

    // ---- AI brain ----
    var baseUrl: String
        get() = str("base_url", "https://api.openai.com/v1")
        set(value) {
            putStr("base_url", value.trim().trimEnd('/'))
        }

    var apiKey: String
        get() = str("api_key", "")
        set(value) {
            putStr("api_key", value.trim())
        }

    var model: String
        get() = str("model", "gpt-4o-mini")
        set(value) {
            putStr("model", value.trim())
        }

    // ---- Voice / wake word ----
    var voiceEnabled: Boolean
        get() = bool("voice_enabled", false)
        set(value) {
            putBool("voice_enabled", value)
        }

    var bootAutostart: Boolean
        get() = bool("boot_autostart", true)
        set(value) {
            putBool("boot_autostart", value)
        }

    var wakeLabel: String
        get() = str("wake_label", "Hey Phone")
        set(value) {
            putStr("wake_label", value.trim().ifEmpty { "Hey Phone" })
        }

    var picovoiceKey: String
        get() = str("picovoice_key", "")
        set(value) {
            putStr("picovoice_key", value.trim())
        }

    /** Porcupine built-in keyword name used when no custom .ppn file is present. */
    var wakePreset: String
        get() = str("wake_preset", "JARVIS")
        set(value) {
            putStr("wake_preset", value.trim().uppercase().ifEmpty { "JARVIS" })
        }

    /** File name of a custom Porcupine keyword (.ppn) inside the app's wake folder. */
    var customKeyword: String
        get() = str("custom_keyword", "hey_phone.ppn")
        set(value) {
            putStr("custom_keyword", value.trim())
        }

    var useVosk: Boolean
        get() = bool("use_vosk", true)
        set(value) {
            putBool("use_vosk", value)
        }

    var speakReplies: Boolean
        get() = bool("speak_replies", true)
        set(value) {
            putBool("speak_replies", value)
        }

    // ---- Automation & safety ----
    var autoSend: Boolean
        get() = bool("auto_send", false)
        set(value) {
            putBool("auto_send", value)
        }

    var sendScreenshots: Boolean
        get() = bool("send_screenshots", true)
        set(value) {
            putBool("send_screenshots", value)
        }

    var denylist: String
        get() = str("denylist", DEFAULT_DENYLIST)
        set(value) {
            putStr("denylist", value)
        }

    fun denylistEntries(): List<String> =
        denylist.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    // ---- Unlock ----
    var pinEnabled: Boolean
        get() = bool("pin_enabled", false)
        set(value) {
            putBool("pin_enabled", value)
        }

    fun setPassphrase(passphrase: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString("pp_salt", hex(salt))
            .putString("pp_hash", pbkdf2(salt, passphrase))
            .apply()
    }

    fun clearPassphrase() {
        prefs.edit().remove("pp_salt").remove("pp_hash").apply()
    }

    fun hasPassphrase(): Boolean = prefs.contains("pp_hash")

    fun checkPassphrase(candidate: String): Boolean {
        val salt = prefs.getString("pp_salt", null) ?: return false
        val stored = prefs.getString("pp_hash", null) ?: return false
        return pbkdf2(unhex(salt), candidate) == stored
    }

    private fun pbkdf2(salt: ByteArray, secret: String): String {
        val spec = PBEKeySpec(secret.toCharArray(), salt, 120_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return hex(key)
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { i ->
        s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }

    companion object {
        const val DEFAULT_DENYLIST =
            "bank,paypal,venmo,cashapp,wallet,paytm,phonepe,paisa,gpay,zelle,payment,binance,coinbase"
    }
}
