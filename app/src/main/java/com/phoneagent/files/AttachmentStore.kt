package com.phoneagent.files

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File

/** Files the user attached or the agent downloaded. Kept in the app cache so tools can refer to them by name. */
object AttachmentStore {

    private const val MAX_BYTES = 20 * 1024 * 1024

    private fun dir(ctx: Context) = File(ctx.cacheDir, "attachments").apply { mkdirs() }

    fun safeName(name: String): String =
        name.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().take(100).ifBlank { "file" }

    fun put(ctx: Context, name: String, bytes: ByteArray): String {
        val n = safeName(name)
        File(dir(ctx), n).writeBytes(bytes)
        return n
    }

    fun get(ctx: Context, name: String): File? = File(dir(ctx), safeName(name)).takeIf { it.exists() }

    fun list(ctx: Context): List<File> = dir(ctx).listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    /** Copies a picked document into the store. Returns its stored name, or null if unreadable or too big. */
    fun fromUri(ctx: Context, uri: Uri): String? = runCatching {
        val resolver = ctx.contentResolver
        var name = "file"
        resolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: "file"
        }
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (bytes.size > MAX_BYTES) return null
        put(ctx, name, bytes)
    }.getOrNull()

    /** Saves to the phone's Downloads folder. Returns a human-readable location. */
    fun saveToDownloads(ctx: Context, name: String, bytes: ByteArray): String {
        val safe = safeName(name)
        val mime = mimeOf(safe)
        return if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safe)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/PhoneAgent")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Couldn't create the file in Downloads")
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            "Downloads/PhoneAgent/$safe"
        } else {
            val d = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
            d.mkdirs()
            val f = File(d, safe)
            f.writeBytes(bytes)
            f.absolutePath
        }
    }
}
