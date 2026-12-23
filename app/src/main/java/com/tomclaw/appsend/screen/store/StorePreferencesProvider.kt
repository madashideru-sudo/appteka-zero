package com.tomclaw.appsend.screen.store

import android.content.Context
import android.content.Context.MODE_PRIVATE
import android.content.SharedPreferences

interface StorePreferencesProvider {

    fun isDarkTheme(): Boolean

    fun isHideSuspicious(): Boolean

    fun setHideSuspicious(value: Boolean)

    fun isHideMalware(): Boolean

    fun setHideMalware(value: Boolean)

    fun getBlockedTags(): Set<String>

    fun setBlockedTags(tags: Set<String>)

    fun addBlockedTag(tag: String)

    fun removeBlockedTag(tag: String)

    fun isTagBlocked(tag: String): Boolean

    fun getLocalContentFilter(): Set<String>

    fun setLocalContentFilter(codes: Set<String>)

    fun isGridLayout(): Boolean

    fun setGridLayout(value: Boolean)

}

class StorePreferencesProviderImpl(
    context: Context
) : StorePreferencesProvider {

    private val preferences: SharedPreferences = context.getSharedPreferences(
        context.packageName + "_preferences", MODE_PRIVATE
    )

    override fun isDarkTheme(): Boolean {
        return preferences.getBoolean(DARK_THEME_PREF_KEY, false)
    }

    override fun isHideSuspicious(): Boolean {
        return preferences.getBoolean(HIDE_SUSPICIOUS_PREF_KEY, false)
    }

    override fun setHideSuspicious(value: Boolean) {
        preferences.edit().putBoolean(HIDE_SUSPICIOUS_PREF_KEY, value).apply()
    }

    override fun isHideMalware(): Boolean {
        return preferences.getBoolean(HIDE_MALWARE_PREF_KEY, false)
    }

    override fun setHideMalware(value: Boolean) {
        preferences.edit().putBoolean(HIDE_MALWARE_PREF_KEY, value).apply()
    }

    override fun getBlockedTags(): Set<String> {
        return preferences.getStringSet(BLOCKED_TAGS_PREF_KEY, null)
            ?.mapNotNull { normalizeBlockedTag(it).takeIf(String::isNotEmpty) }
            ?.toSet()
            ?: emptySet()
    }

    override fun setBlockedTags(tags: Set<String>) {
        val normalized = tags
            .mapNotNull { normalizeBlockedTag(it).takeIf(String::isNotEmpty) }
            .toSet()
        preferences.edit().putStringSet(BLOCKED_TAGS_PREF_KEY, HashSet(normalized)).apply()
    }

    override fun addBlockedTag(tag: String) {
        val normalized = normalizeBlockedTag(tag)
        if (normalized.isEmpty()) return
        val updated = getBlockedTags().toMutableSet()
        updated.add(normalized)
        setBlockedTags(updated)
    }

    override fun removeBlockedTag(tag: String) {
        val normalized = normalizeBlockedTag(tag)
        if (normalized.isEmpty()) return
        val updated = getBlockedTags().toMutableSet()
        if (updated.remove(normalized)) {
            setBlockedTags(updated)
        }
    }

    override fun isTagBlocked(tag: String): Boolean {
        val normalized = normalizeBlockedTag(tag)
        return normalized.isNotEmpty() && normalized in getBlockedTags()
    }

    override fun getLocalContentFilter(): Set<String> {
        return preferences.getStringSet(LOCAL_CONTENT_FILTER_PREF_KEY, null)
            ?.toSet()
            ?: emptySet()
    }

    override fun setLocalContentFilter(codes: Set<String>) {
        preferences.edit().putStringSet(LOCAL_CONTENT_FILTER_PREF_KEY, HashSet(codes)).apply()
    }

    override fun isGridLayout(): Boolean {
        return preferences.getBoolean(GRID_LAYOUT_PREF_KEY, false)
    }

    override fun setGridLayout(value: Boolean) {
        preferences.edit().putBoolean(GRID_LAYOUT_PREF_KEY, value).apply()
    }

}

fun normalizeBlockedTag(raw: String): String =
    raw.replace(Regex("[,\\s]+"), " ").trim().lowercase()

const val DARK_THEME_PREF_KEY = "pref_dark_theme"
const val HIDE_SUSPICIOUS_PREF_KEY = "pref_hide_suspicious"
const val HIDE_MALWARE_PREF_KEY = "pref_hide_malware"
const val BLOCKED_TAGS_PREF_KEY = "pref_blocked_tags"
const val LOCAL_CONTENT_FILTER_PREF_KEY = "pref_local_content_filter"
const val GRID_LAYOUT_PREF_KEY = "pref_grid_layout"
