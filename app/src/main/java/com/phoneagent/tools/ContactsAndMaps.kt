package com.phoneagent.tools

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import java.util.Locale

data class ContactInfo(val name: String, val phones: List<String>, val emails: List<String>)

object ContactLookup {

    fun hasPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Finds up to 5 contacts whose name contains [name]. */
    fun find(ctx: Context, name: String): List<ContactInfo> {
        val resolver = ctx.contentResolver
        val out = mutableListOf<ContactInfo>()
        resolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
            "${ContactsContract.Contacts.DISPLAY_NAME} LIKE ?",
            arrayOf("%${name.trim()}%"),
            "${ContactsContract.Contacts.DISPLAY_NAME} ASC"
        )?.use { c ->
            while (c.moveToNext() && out.size < 5) {
                val id = c.getString(0)
                val display = c.getString(1).orEmpty()
                val phones = mutableListOf<String>()
                resolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?", arrayOf(id), null
                )?.use { p -> while (p.moveToNext()) p.getString(0)?.let { n -> if (n !in phones) phones += n } }
                val emails = mutableListOf<String>()
                resolver.query(
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS),
                    "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?", arrayOf(id), null
                )?.use { e -> while (e.moveToNext()) e.getString(0)?.let { m -> if (m !in emails) emails += m } }
                out += ContactInfo(display, phones, emails)
            }
        }
        return out
    }

    fun describe(list: List<ContactInfo>): String =
        if (list.isEmpty()) "No matching contacts." else list.joinToString("\n") {
            "${it.name} | phones: ${it.phones.ifEmpty { listOf("none") }.joinToString()} | emails: ${it.emails.ifEmpty { listOf("none") }.joinToString()}"
        }
}

object MapsTools {

    private const val MAPS_PKG = "com.google.android.apps.maps"

    private fun launch(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }

    private fun mapsIntent(ctx: Context, uri: Uri): Intent {
        val withPkg = Intent(Intent.ACTION_VIEW, uri).setPackage(MAPS_PKG)
        return if (withPkg.resolveActivity(ctx.packageManager) != null) withPkg else Intent(Intent.ACTION_VIEW, uri)
    }

    fun navigate(ctx: Context, destination: String, mode: String): Boolean {
        val uri = when (mode.lowercase()) {
            "transit" -> Uri.parse("https://www.google.com/maps/dir/?api=1&travelmode=transit&destination=" + Uri.encode(destination))
            else -> {
                val m = when (mode.lowercase()) {
                    "walking" -> "w"
                    "bicycling" -> "b"
                    "motorcycle" -> "l"
                    else -> "d"
                }
                Uri.parse("google.navigation:q=" + Uri.encode(destination) + "&mode=" + m)
            }
        }
        return launch(ctx, mapsIntent(ctx, uri))
    }

    fun search(ctx: Context, query: String): Boolean =
        launch(ctx, mapsIntent(ctx, Uri.parse("geo:0,0?q=" + Uri.encode(query))))

    fun dial(ctx: Context, number: String): Boolean =
        launch(ctx, Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))))

    @SuppressLint("MissingPermission")
    fun lastKnown(ctx: Context): Location? {
        val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val lm = ctx.getSystemService(LocationManager::class.java)
        return lm.getProviders(true).mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }.maxByOrNull { it.time }
    }

    @Suppress("DEPRECATION")
    fun describe(ctx: Context, loc: Location): String {
        val addr = runCatching {
            Geocoder(ctx, Locale.getDefault()).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.getAddressLine(0)
        }.getOrNull()
        val ageMin = (System.currentTimeMillis() - loc.time) / 60000
        return "Lat ${"%.5f".format(loc.latitude)}, Lon ${"%.5f".format(loc.longitude)}" +
            (if (addr != null) " | $addr" else "") + " | fix is about $ageMin min old"
    }
}
