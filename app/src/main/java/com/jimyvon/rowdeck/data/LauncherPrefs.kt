package com.jimyvon.rowdeck.data

import android.content.Context
import java.io.File

/**
 * Built-in static high-resolution scenic water photographs (bundled in drawable-nodpi)
 * plus support for a user-selected custom photo from device storage.
 */
enum class WallpaperTheme(
    val id: String,
    val title: String,
    val subtitle: String,
    val accentHex: String,
    val drawableName: String
) {
    ALPINE_SUNRISE("alpine", "Maligne Lake Sunrise", "Jasper National Park peaks & glassy alpine water", "#F59E0B", "wp_alpine"),
    TROPICAL_LAGOON("lagoon", "Turquoise Lagoon", "Crystal-clear Andaman Sea sandy lagoon", "#06B6D4", "wp_lagoon"),
    GOLDEN_RIVER("river", "Golden Hour River", "Mirror-calm sunset reflection on the river", "#F97316", "wp_river"),
    PACIFIC_SUNSET("sunset", "Ocean Sunset Cove", "Warm coastal twilight over calm sea swells", "#EC4899", "wp_sunset"),
    MISTY_LAKE("mistlake", "Sunlit Lake Mist", "Tranquil lake with glowing twilight sunbeams", "#6366F1", "wp_mist_lake"),
    CUSTOM_PHOTO("custom", "Custom Photo", "Your own photograph from device storage", "#10B981", "");

    companion object {
        fun fromId(id: String?): WallpaperTheme =
            values().firstOrNull { it.id == id } ?: ALPINE_SUNRISE
    }
}

/**
 * Per-user Pull-to-Start preference when pulling the handle on the Home screen.
 */
enum class PullToStartMode(val id: String, val label: String) {
    OFF("off", "Off (Stay on Home)"),
    LAST_USED("last", "Last Used Game/View"),
    AURORA("aurora", "Aurora Chase"),
    FIGHTER("fighter", "Rocket Fighter Chase"),
    ROCKET("rocket", "Vertical Rocket Race"),
    WATER("water", "Scenic Water Pace");

    companion object {
        fun fromId(id: String?): PullToStartMode =
            values().firstOrNull { it.id == id } ?: OFF
    }
}

/**
 * Persists RowDeck launcher preferences:
 * - Global black-screen & wake-up profile picker idle timeout (default 20 minutes)
 * - Per-user static water photograph & custom photo path
 * - Per-user Pull-to-Start behavior
 * - Per-user MRU (most-recently-used) ordering for each Projectivy card row
 */
class LauncherPrefs(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val appContext = context.applicationContext

    // --- Global Monitor Sleep & Wake-Up Login Timeout ---

    /** Minutes of idle time before wake-up Login Screen. 0 = Always on wake (Default), -1 = Never. */
    fun getLoginTimeoutMinutes(): Int = prefs.getInt(KEY_LOGIN_TIMEOUT_MIN, 0)

    fun setLoginTimeoutMinutes(minutes: Int) {
        prefs.edit().putInt(KEY_LOGIN_TIMEOUT_MIN, minutes).apply()
    }

    fun getLoginTimeoutLabel(): String = when (val m = getLoginTimeoutMinutes()) {
        0 -> "Always on wake"
        -1 -> "Off (Never)"
        else -> "$m min idle"
    }

    fun setPendingLoginOnWake(pending: Boolean) {
        prefs.edit().putBoolean(KEY_PENDING_LOGIN_WAKE, pending).apply()
    }

    fun consumePendingLoginOnWake(): Boolean {
        val pending = prefs.getBoolean(KEY_PENDING_LOGIN_WAKE, false)
        if (pending) {
            prefs.edit().putBoolean(KEY_PENDING_LOGIN_WAKE, false).apply()
        }
        return pending
    }

    fun markActiveNow() {
        prefs.edit().putLong(KEY_LAST_ACTIVE_MS, System.currentTimeMillis()).apply()
    }

    fun shouldShowProfilePickerOnWake(isActivelyRowing: Boolean): Boolean {
        if (isActivelyRowing) return false
        val timeoutMin = getLoginTimeoutMinutes()
        if (timeoutMin < 0) return false
        if (timeoutMin == 0) return true
        val lastMs = prefs.getLong(KEY_LAST_ACTIVE_MS, 0L)
        if (lastMs <= 0L) return true
        val elapsedMs = System.currentTimeMillis() - lastMs
        return elapsedMs >= timeoutMin * 60_000L
    }

    // --- Per-User Wallpaper ---

    fun getWallpaper(profileName: String): WallpaperTheme =
        WallpaperTheme.fromId(prefs.getString(profileKey("wp", profileName), WallpaperTheme.ALPINE_SUNRISE.id))

    fun setWallpaper(profileName: String, theme: WallpaperTheme) {
        prefs.edit().putString(profileKey("wp", profileName), theme.id).apply()
    }

    fun getCustomWallpaperFile(profileName: String): File {
        val dir = File(appContext.filesDir, "wallpapers").apply { mkdirs() }
        val safe = profileName.lowercase().replace(Regex("[^a-z0-9]"), "_").ifBlank { "default" }
        return File(dir, "custom_$safe.jpg")
    }

    // --- Per-User Pull-to-Start ---

    fun getPullToStart(profileName: String): PullToStartMode =
        PullToStartMode.fromId(prefs.getString(profileKey("pts", profileName), PullToStartMode.OFF.id))

    fun setPullToStart(profileName: String, mode: PullToStartMode) {
        prefs.edit().putString(profileKey("pts", profileName), mode.id).apply()
    }

    // --- Per-User MRU Card Ordering per Row ---

    fun recordCardUsed(profileName: String, rowKey: String, cardId: String) {
        val key = profileKey("mru_$rowKey", profileName)
        val existing = (prefs.getString(key, "") ?: "")
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != cardId }
        val updated = (listOf(cardId) + existing).take(24).joinToString(",")
        prefs.edit().putString(key, updated).apply()
    }

    fun getLastUsedCardId(profileName: String, rowKey: String): String? {
        val key = profileKey("mru_$rowKey", profileName)
        return (prefs.getString(key, "") ?: "")
            .split(',')
            .firstOrNull { it.isNotBlank() }
    }

    fun <T> sortRowByRecent(
        profileName: String,
        rowKey: String,
        items: List<T>,
        idSelector: (T) -> String
    ): List<T> {
        val key = profileKey("mru_$rowKey", profileName)
        val mruList = (prefs.getString(key, "") ?: "")
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (mruList.isEmpty()) return items
        val rank = mruList.withIndex().associate { (idx, id) -> id to idx }
        return items.withIndex()
            .sortedWith(compareBy<IndexedValue<T>> { rank[idSelector(it.value)] ?: Int.MAX_VALUE }
                .thenBy { it.index })
            .map { it.value }
    }

    private fun profileKey(prefix: String, profileName: String): String =
        "${prefix}_${profileName.trim().lowercase()}"

    companion object {
        private const val PREFS_NAME = "rowdeck_launcher_prefs"
        private const val KEY_LOGIN_TIMEOUT_MIN = "login_timeout_min"
        private const val KEY_LAST_ACTIVE_MS = "last_active_ms"
        private const val KEY_PENDING_LOGIN_WAKE = "pending_login_on_wake"

        const val ROW_WORKOUTS = "workouts"
        const val ROW_VIDEO_WORKOUTS = "video_workouts"
        const val ROW_GAMES = "games"
        const val ROW_APPS = "apps"
        const val ROW_SETTINGS = "settings"

        val TIMEOUT_OPTIONS = listOf(
            0 to "Always on wake (Default)",
            5 to "5 minutes idle",
            15 to "15 minutes idle",
            20 to "20 minutes idle",
            30 to "30 minutes idle",
            60 to "60 minutes idle",
            -1 to "Off (Stay signed in)"
        )
    }
}
