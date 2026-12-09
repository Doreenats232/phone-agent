package com.phoneagent.voice

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Downloads the small offline Vosk English model (~40 MB) and installs it under filesDir/vosk-model. */
object ModelDownloader {

    private const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"

    suspend fun download(context: Context): String = withContext(Dispatchers.IO) {
        val zip = File(context.cacheDir, "vosk-model.zip")
        val target = File(context.filesDir, "vosk-model")
        val conn = URL(MODEL_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            if (conn.responseCode !in 200..299) throw IOException("HTTP ${conn.responseCode}")
            conn.inputStream.use { input -> zip.outputStream().use { input.copyTo(it) } }
        } finally {
            conn.disconnect()
        }

        val tmp = File(context.filesDir, "vosk-model.tmp")
        tmp.deleteRecursively()
        tmp.mkdirs()
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                // The archive wraps everything in one top-level folder; strip it.
                val rel = entry.name.substringAfter('/', "")
                if (rel.isNotEmpty()) {
                    val out = File(tmp, rel)
                    if (!out.canonicalPath.startsWith(tmp.canonicalPath)) throw IOException("Unsafe zip entry")
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zin.copyTo(it) }
                    }
                }
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
        zip.delete()
        target.deleteRecursively()
        if (!tmp.renameTo(target)) throw IOException("Could not install the model")
        target.absolutePath
    }
}
