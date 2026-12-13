package com.phoneagent.reminders

import android.content.Context
import com.phoneagent.PhoneAgentApp
import com.phoneagent.google.GoogleAccess
import com.phoneagent.google.GoogleApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** Public holidays for the user's country, fetched once per year and cached on the phone. */
object Holidays {

    fun country(ctx: Context): String {
        val app = ctx.applicationContext as PhoneAgentApp
        return app.settings.countryCode.ifBlank { Locale.getDefault().country }.uppercase()
    }

    private fun file(ctx: Context, cc: String, year: Int) = File(ctx.filesDir, "holidays_${cc}_$year.json")

    fun cached(ctx: Context, date: LocalDate): List<String> {
        val cc = country(ctx)
        if (cc.isBlank()) return emptyList()
        val f = file(ctx, cc, date.year)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONObject(f.readText()).optJSONArray(date.toString()) ?: return emptyList()
            (0 until arr.length()).map { arr.getString(it) }
        }.getOrDefault(emptyList())
    }

    /** Downloads the year's holidays if not cached yet. Tries Google's holiday calendar, then the free Nager.Date service. */
    suspend fun ensure(ctx: Context, year: Int) {
        val cc = country(ctx)
        if (cc.isBlank() || file(ctx, cc, year).exists()) return
        val app = ctx.applicationContext as PhoneAgentApp
        var found: List<Pair<String, String>> = emptyList()
        if (app.settings.googleConnected) {
            val auth = GoogleAccess.authorize(ctx)
            if (auth is GoogleAccess.AuthResult.Token) found = runCatching { GoogleApi.holidayEvents(auth.token, cc, year) }.getOrDefault(emptyList())
        }
        if (found.isEmpty()) found = runCatching { GoogleApi.nagerHolidays(cc, year) }.getOrDefault(emptyList())
        if (found.isEmpty()) return
        val map = JSONObject()
        found.forEach { (date, name) ->
            val arr = map.optJSONArray(date) ?: JSONArray().also { map.put(date, it) }
            arr.put(name)
        }
        file(ctx, cc, year).writeText(map.toString())
    }
}
