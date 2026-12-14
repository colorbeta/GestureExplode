package com.gesture.explode.data

import android.content.Context
import androidx.core.content.edit
import com.gesture.explode.domain.InkEngineMode
import com.gesture.explode.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class UserPreferences(
    val themeMode: ThemeMode,
    val dynamicColorEnabled: Boolean,
    val hapticsEnabled: Boolean,
    val hapticStrength: Float,
    val searchAppsEnabled: Boolean,
    val searchContactsEnabled: Boolean,
    val searchSettingsEnabled: Boolean,
    val searchIconPacksEnabled: Boolean,
    val smartRankingEnabled: Boolean,
    val writingSpeedDelay: Long,
    val inkEngineMode: InkEngineMode
)

class PreferencesRepository(context: Context) {

    private val prefs = context.getSharedPreferences("gesture_prefs", Context.MODE_PRIVATE)
    private val usagePrefs = context.getSharedPreferences("gesture_usage_stats", Context.MODE_PRIVATE)

    private val _preferences = MutableStateFlow(readPreferences())
    val preferences: StateFlow<UserPreferences> = _preferences.asStateFlow()

    private val _usageMap = MutableStateFlow(readUsageMap())
    val usageMap: StateFlow<Map<String, UsageRecord>> = _usageMap.asStateFlow()

    private fun readPreferences(): UserPreferences = UserPreferences(
        themeMode = ThemeMode.fromPref(prefs.getString("theme_mode", ThemeMode.SYSTEM.prefValue)),
        dynamicColorEnabled = prefs.getBoolean("dynamic_color", true),
        hapticsEnabled = prefs.getBoolean("haptics_enabled", true),
        hapticStrength = prefs.getFloat("haptic_strength", 0.6f).coerceIn(0.2f, 1.0f),
        searchAppsEnabled = prefs.getBoolean("search_apps", true),
        searchContactsEnabled = prefs.getBoolean("search_contacts_v2", false),
        searchSettingsEnabled = prefs.getBoolean("search_settings", true),
        searchIconPacksEnabled = prefs.getBoolean("search_icon_packs", false),
        smartRankingEnabled = prefs.getBoolean("smart_ranking", true),
        writingSpeedDelay = prefs.getLong("writing_delay", 500L),
        inkEngineMode = InkEngineMode.fromPref(prefs.getString("ink_engine_mode", InkEngineMode.BUILTIN_DUAL.prefValue))
    )

    private fun readUsageMap(): Map<String, UsageRecord> {
        val result = HashMap<String, UsageRecord>()
        for ((key, value) in usagePrefs.all) {
            val raw = value as? String ?: continue
            val sep = raw.indexOf(':')
            if (sep <= 0) continue
            val count = raw.substring(0, sep).toIntOrNull() ?: continue
            val lastMs = raw.substring(sep + 1).toLongOrNull() ?: continue
            if (count > 0) {
                result[key] = UsageRecord(count = count, lastUsedMs = lastMs)
            }
        }
        return result
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit { putString("theme_mode", mode.prefValue) }
        _preferences.update { it.copy(themeMode = mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        prefs.edit { putBoolean("dynamic_color", enabled) }
        _preferences.update { it.copy(dynamicColorEnabled = enabled) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        prefs.edit { putBoolean("haptics_enabled", enabled) }
        _preferences.update { it.copy(hapticsEnabled = enabled) }
    }

    fun setHapticStrength(strength: Float) {
        val clamped = strength.coerceIn(0.2f, 1.0f)
        prefs.edit { putFloat("haptic_strength", clamped) }
        _preferences.update { it.copy(hapticStrength = clamped) }
    }

    fun setSearchApps(enabled: Boolean) {
        prefs.edit { putBoolean("search_apps", enabled) }
        _preferences.update { it.copy(searchAppsEnabled = enabled) }
    }

    fun setSearchContacts(enabled: Boolean) {
        prefs.edit { putBoolean("search_contacts_v2", enabled) }
        _preferences.update { it.copy(searchContactsEnabled = enabled) }
    }

    fun setSearchSettings(enabled: Boolean) {
        prefs.edit { putBoolean("search_settings", enabled) }
        _preferences.update { it.copy(searchSettingsEnabled = enabled) }
    }

    fun setSearchIconPacks(enabled: Boolean) {
        prefs.edit { putBoolean("search_icon_packs", enabled) }
        _preferences.update { it.copy(searchIconPacksEnabled = enabled) }
    }

    fun setSmartRanking(enabled: Boolean) {
        prefs.edit { putBoolean("smart_ranking", enabled) }
        _preferences.update { it.copy(smartRankingEnabled = enabled) }
    }

    fun setWritingSpeedDelay(delayMs: Long) {
        prefs.edit { putLong("writing_delay", delayMs) }
        _preferences.update { it.copy(writingSpeedDelay = delayMs) }
    }

    fun setInkEngineMode(mode: InkEngineMode) {
        prefs.edit { putString("ink_engine_mode", mode.prefValue) }
        _preferences.update { it.copy(inkEngineMode = mode) }
    }

    fun recordLaunch(uniqueKey: String, nowMs: Long = System.currentTimeMillis()) {
        var updatedRecord: UsageRecord? = null
        _usageMap.update { current ->
            val next = HashMap(current)
            val prev = next[uniqueKey]
            val rec = UsageRecord(count = (prev?.count ?: 0) + 1, lastUsedMs = nowMs)
            updatedRecord = rec
            next[uniqueKey] = rec
            next
        }
        updatedRecord?.let { rec ->
            usagePrefs.edit { putString(uniqueKey, "${rec.count}:${rec.lastUsedMs}") }
        }
    }
}
