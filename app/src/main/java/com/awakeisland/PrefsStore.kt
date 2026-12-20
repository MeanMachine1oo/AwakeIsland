package com.awakeisland

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

/**
 * Lightweight SharedPreferences wrapper for AwakeIsland settings and daily awake-time counters.
 */
class PrefsStore(context: Context) {

    val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var offsetX: Int
        get() = prefs.getInt(KEY_OFFSET_X, 0)
        set(value) = prefs.edit().putInt(KEY_OFFSET_X, value).apply()

    var offsetY: Int
        get() = prefs.getInt(KEY_OFFSET_Y, 0)
        set(value) = prefs.edit().putInt(KEY_OFFSET_Y, value).apply()

    var lockScreenOnClose: Boolean
        get() = prefs.getBoolean(KEY_LOCK_SCREEN_ON_CLOSE, true)
        set(value) = prefs.edit().putBoolean(KEY_LOCK_SCREEN_ON_CLOSE, value).apply()

    var showInApps: Boolean
        get() = prefs.getBoolean(KEY_SHOW_IN_APPS, true)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_IN_APPS, value).apply()

    var otaRepo: String
        get() = prefs.getString(KEY_OTA_REPO, DEFAULT_OTA_REPO) ?: DEFAULT_OTA_REPO
        set(value) = prefs.edit().putString(KEY_OTA_REPO, value.trim()).apply()

    data class DailyStats(
        val date: LocalDate,
        val totalSeconds: Long,
        val appSeconds: MutableMap<String, Long>
    )

    fun loadDailyStats(): DailyStats {
        val today = LocalDate.now()
        val savedDateStr = prefs.getString(KEY_STATS_DATE, null)
        if (savedDateStr != today.toString()) {
            val fresh = DailyStats(today, 0L, mutableMapOf())
            saveDailyStats(fresh)
            return fresh
        }

        val total = prefs.getLong(KEY_TOTAL_SECONDS, 0L)
        val map = mutableMapOf<String, Long>()
        val jsonStr = prefs.getString(KEY_APP_SECONDS_JSON, null)
        if (!jsonStr.isNullOrEmpty()) {
            runCatching {
                val obj = JSONObject(jsonStr)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val pkg = keys.next()
                    map[pkg] = obj.optLong(pkg, 0L)
                }
            }
        }
        return DailyStats(today, total, map)
    }

    fun saveDailyStats(stats: DailyStats) {
        val json = JSONObject()
        for ((pkg, secs) in stats.appSeconds) {
            json.put(pkg, secs)
        }
        prefs.edit()
            .putString(KEY_STATS_DATE, stats.date.toString())
            .putLong(KEY_TOTAL_SECONDS, stats.totalSeconds)
            .putString(KEY_APP_SECONDS_JSON, json.toString())
            .apply()
    }

    companion object {
        const val PREFS_NAME = "awake_island_prefs"
        const val KEY_OFFSET_X = "offset_x"
        const val KEY_OFFSET_Y = "offset_y"
        const val KEY_LOCK_SCREEN_ON_CLOSE = "lock_screen_on_close"
        const val KEY_SHOW_IN_APPS = "show_in_apps"
        private const val KEY_OTA_REPO = "ota_repo"
        private const val DEFAULT_OTA_REPO = "MeanMachine1oo/AwakeIsland"
        private const val KEY_STATS_DATE = "stats_date"
        private const val KEY_TOTAL_SECONDS = "total_seconds_today"
        private const val KEY_APP_SECONDS_JSON = "app_seconds_today_json"

        fun formatDuration(seconds: Long): String {
            val hours = seconds / 3600L
            val minutes = (seconds % 3600L) / 60L
            val secs = seconds % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%02d:%02d", hours, minutes)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, secs)
            }
        }
    }
}
