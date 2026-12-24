package com.tomclaw.appsend.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class LocalAppEntry(
    val appId: String,
    val icon: String?,
    val title: String,
    val rating: Float,
    val downloads: Int,
    val version: String?,
    val size: Long,
    val timestamp: Long = System.currentTimeMillis(),
    val ref: String? = null,
)

class LocalProfileStore(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        context.packageName + "_preferences",
        Context.MODE_PRIVATE
    )

    fun getDownloads(): List<LocalAppEntry> = readList(KEY_LOCAL_DOWNLOADS)

    fun recordDownload(entry: LocalAppEntry) {
        val list = readList(KEY_LOCAL_DOWNLOADS).toMutableList()
        list.removeAll { it.appId == entry.appId }
        list.add(0, entry.copy(timestamp = System.currentTimeMillis()))
        val trimmed = if (list.size > MAX_ENTRIES) list.subList(0, MAX_ENTRIES) else list
        writeList(KEY_LOCAL_DOWNLOADS, trimmed)
    }

    fun clearDownloads() {
        prefs.edit().remove(KEY_LOCAL_DOWNLOADS).apply()
    }

    fun getFavorites(): List<LocalAppEntry> = readList(KEY_LOCAL_FAVORITES)

    fun isFavorite(appId: String): Boolean {
        return readList(KEY_LOCAL_FAVORITES).any { it.appId == appId }
    }

    fun setFavorite(entry: LocalAppEntry, favorite: Boolean) {
        val list = readList(KEY_LOCAL_FAVORITES).toMutableList()
        list.removeAll { it.appId == entry.appId }
        if (favorite) {
            list.add(0, entry.copy(timestamp = System.currentTimeMillis()))
        }
        writeList(KEY_LOCAL_FAVORITES, list)
    }

    fun toggleFavorite(entry: LocalAppEntry): Boolean {
        val nowFavorite = !isFavorite(entry.appId)
        setFavorite(entry, nowFavorite)
        return nowFavorite
    }

    private fun readList(key: String): List<LocalAppEntry> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            val result = ArrayList<LocalAppEntry>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val appId = obj.optString("appId")
                if (appId.isBlank()) continue
                result.add(
                    LocalAppEntry(
                        appId = appId,
                        icon = obj.optString("icon").takeIf { it.isNotEmpty() },
                        title = obj.optString("title"),
                        rating = obj.optDouble("rating", 0.0).toFloat(),
                        downloads = obj.optInt("downloads", 0),
                        version = obj.optString("version").takeIf { it.isNotEmpty() },
                        size = obj.optLong("size", 0L),
                        timestamp = obj.optLong("timestamp", 0L),
                    )
                )
            }
            result
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun writeList(key: String, list: List<LocalAppEntry>) {
        val array = JSONArray()
        list.forEach { entry ->
            val obj = JSONObject().apply {
                put("appId", entry.appId)
                if (!entry.icon.isNullOrEmpty()) put("icon", entry.icon)
                put("title", entry.title)
                put("rating", entry.rating.toDouble())
                put("downloads", entry.downloads)
                if (!entry.version.isNullOrEmpty()) put("version", entry.version)
                put("size", entry.size)
                put("timestamp", entry.timestamp)
            }
            array.put(obj)
        }
        prefs.edit().putString(key, array.toString()).apply()
    }

    companion object {
        private const val KEY_LOCAL_DOWNLOADS = "pref_local_download_history"
        private const val KEY_LOCAL_FAVORITES = "pref_local_favorites"
        private const val MAX_ENTRIES = 200
    }
}
