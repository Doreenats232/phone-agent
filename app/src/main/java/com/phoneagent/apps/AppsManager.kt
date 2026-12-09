package com.phoneagent.apps

import android.content.Intent
import com.phoneagent.PhoneAgentApp
import com.phoneagent.ai.OpenAiClient
import com.phoneagent.data.InstalledAppEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Keeps the Room table of launchable apps in sync, asks the model what each app is for,
 * and resolves names like "WhatsApp" or "food delivery" to a package to launch.
 */
class AppsManager(private val app: PhoneAgentApp) {

    private val dao = app.db.apps()
    private val pm = app.packageManager
    private val ai = OpenAiClient(app.settings)

    private fun launchableApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
    }

    /** Full refresh. Returns the packages that were not in the table before. */
    suspend fun sync(): List<String> = withContext(Dispatchers.IO) {
        val apps = launchableApps()
        val existing = dao.all().associateBy { it.packageName }
        val fresh = apps.map { it.first }.filter { it !in existing }
        dao.upsertAll(apps.map { (pkg, label) ->
            existing[pkg]?.copy(label = label) ?: InstalledAppEntity(pkg, label)
        })
        val live = apps.map { it.first }.toSet()
        existing.keys.filter { it !in live }.forEach { dao.delete(it) }
        fresh
    }

    /** Called by PackageReceiver on PACKAGE_ADDED. Returns the stored entity, or null if not launchable. */
    suspend fun onInstalled(pkg: String): InstalledAppEntity? = withContext(Dispatchers.IO) {
        if (pm.getLaunchIntentForPackage(pkg) == null) return@withContext null
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        val entity = InstalledAppEntity(pkg, label)
        dao.upsert(entity)
        val described = describe(pkg, label)
        val updated = if (described != null) {
            entity.copy(description = described.first, category = described.second, described = true)
        } else {
            entity
        }
        dao.upsert(updated)
        updated
    }

    suspend fun onRemoved(pkg: String) = withContext(Dispatchers.IO) { dao.delete(pkg) }

    /** Describes every app that has no description yet. Returns how many were described. */
    suspend fun describeMissing(): Int = withContext(Dispatchers.IO) {
        if (dao.all().isEmpty()) sync()
        var count = 0
        for (entry in dao.undescribed()) {
            val d = describe(entry.packageName, entry.label) ?: continue
            dao.upsert(entry.copy(description = d.first, category = d.second, described = true))
            count++
        }
        count
    }

    private suspend fun describe(pkg: String, label: String): Pair<String, String>? = try {
        val messages = JSONArray()
            .put(
                JSONObject().put("role", "system").put(
                    "content",
                    "You classify Android apps. Reply with JSON only: {\"description\": \"one short sentence on what the app is used for\", \"category\": \"messaging|social|shopping|banking|finance|media|productivity|browser|maps|games|health|system|other\"}"
                )
            )
            .put(JSONObject().put("role", "user").put("content", "App name: $label\nPackage: $pkg"))
        val text = ai.chat(messages, null, 150).content
        val json = JSONObject(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1))
        json.optString("description") to json.optString("category", "other")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Fuzzy lookup: exact label, prefix, contains, then package or squashed name. */
    suspend fun find(name: String): InstalledAppEntity? = withContext(Dispatchers.IO) {
        if (dao.all().isEmpty()) sync()
        val all = dao.all()
        val q = name.trim().lowercase()
        val squashed = q.replace(" ", "")
        all.firstOrNull { it.label.equals(q, ignoreCase = true) }
            ?: all.firstOrNull { it.label.lowercase().startsWith(q) }
            ?: all.firstOrNull { it.label.lowercase().contains(q) }
            ?: all.firstOrNull {
                it.label.lowercase().replace(" ", "").contains(squashed) ||
                    it.packageName.lowercase().contains(squashed)
            }
            ?: all.firstOrNull { entity ->
                val haystack = (entity.label + " " + entity.description + " " + entity.category).lowercase()
                q.split(" ").filter { it.length > 2 }.isNotEmpty() &&
                    q.split(" ").filter { it.length > 2 }.all { haystack.contains(it) }
            }
    }

    /** Text listing for the model: label (package) and what it is used for. */
    suspend fun search(query: String): String = withContext(Dispatchers.IO) {
        if (dao.all().isEmpty()) sync()
        val q = query.trim().lowercase()
        val all = dao.all()
        val matches = if (q.isEmpty()) all else all.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) ||
                it.description.lowercase().contains(q) || it.category.lowercase().contains(q)
        }
        if (matches.isEmpty()) return@withContext "No installed app matches \"$query\"."
        matches.take(40).joinToString("\n") { a ->
            val desc = a.description.ifBlank { "no description yet" }
            "${a.label} (${a.packageName}) [${a.category.ifBlank { "?" }}]: $desc"
        }
    }

    fun launch(pkg: String): Boolean {
        val intent = pm.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(intent)
        return true
    }
}
