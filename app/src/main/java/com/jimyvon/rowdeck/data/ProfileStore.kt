package com.jimyvon.rowdeck.data

import android.content.Context

data class FamilyProfile(
    val name: String,
    val accentHex: String,
    val showOnLeaderboard: Boolean
)

/**
 * Lightweight SharedPreferences-backed store for family rower profiles
 * and per-profile opt-in leaderboard visibility.
 */
class ProfileStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        if (!prefs.contains(KEY_PROFILES)) {
            saveProfiles(
                listOf(
                    FamilyProfile("Rower 1", "#38BDF8", showOnLeaderboard = true),
                    FamilyProfile("Rower 2", "#F59E0B", showOnLeaderboard = true),
                    FamilyProfile("Guest", "#EC4899", showOnLeaderboard = false)
                )
            )
            prefs.edit().putString(KEY_ACTIVE, "Rower 1").apply()
        }
    }

    fun getProfiles(): List<FamilyProfile> {
        val raw = prefs.getString(KEY_PROFILES, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split('\n').mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size >= 3 && parts[0].isNotBlank()) {
                FamilyProfile(
                    name = parts[0],
                    accentHex = parts[1],
                    showOnLeaderboard = parts[2] == "1"
                )
            } else {
                null
            }
        }
    }

    fun getActiveProfile(): FamilyProfile {
        val list = getProfiles()
        val activeName = prefs.getString(KEY_ACTIVE, "Rower 1") ?: "Rower 1"
        return list.firstOrNull { it.name.equals(activeName, ignoreCase = true) }
            ?: list.firstOrNull()
            ?: FamilyProfile("Rower 1", "#38BDF8", true)
    }

    fun setActiveProfile(name: String) {
        prefs.edit().putString(KEY_ACTIVE, name.trim()).apply()
    }

    fun addProfile(name: String, showOnLeaderboard: Boolean): FamilyProfile? {
        val clean = name.trim().replace("|", "").replace("\n", "")
        if (clean.isEmpty()) return null
        val current = getProfiles().toMutableList()
        if (current.any { it.name.equals(clean, ignoreCase = true) }) {
            return current.first { it.name.equals(clean, ignoreCase = true) }
        }
        val color = PALETTE[current.size % PALETTE.size]
        val created = FamilyProfile(clean, color, showOnLeaderboard)
        current.add(created)
        saveProfiles(current)
        return created
    }

    fun setLeaderboardOptIn(name: String, optIn: Boolean) {
        val updated = getProfiles().map { p ->
            if (p.name.equals(name, ignoreCase = true)) p.copy(showOnLeaderboard = optIn) else p
        }
        saveProfiles(updated)
    }

    fun renameProfile(oldName: String, newName: String): FamilyProfile? {
        val cleanNew = newName.trim().replace("|", "").replace("\n", "")
        if (cleanNew.isEmpty()) return null
        val current = getProfiles()
        val targetIdx = current.indexOfFirst { it.name.equals(oldName, ignoreCase = true) }
        if (targetIdx < 0) return null
        val duplicate = current.withIndex().any { (idx, p) ->
            idx != targetIdx && p.name.equals(cleanNew, ignoreCase = true)
        }
        if (duplicate) return null

        val renamed = current[targetIdx].copy(name = cleanNew)
        val updated = current.toMutableList().apply { set(targetIdx, renamed) }
        saveProfiles(updated)
        val activeName = prefs.getString(KEY_ACTIVE, "") ?: ""
        if (activeName.equals(oldName, ignoreCase = true)) {
            prefs.edit().putString(KEY_ACTIVE, cleanNew).apply()
        }
        return renamed
    }

    fun deleteProfile(name: String): Boolean {
        val current = getProfiles()
        if (current.size <= 1) return false
        val remaining = current.filterNot { it.name.equals(name, ignoreCase = true) }
        if (remaining.size == current.size) return false
        saveProfiles(remaining)
        val activeName = prefs.getString(KEY_ACTIVE, "") ?: ""
        if (activeName.equals(name, ignoreCase = true)) {
            prefs.edit().putString(KEY_ACTIVE, remaining.first().name).apply()
        }
        return true
    }

    private fun saveProfiles(list: List<FamilyProfile>) {
        val encoded = list.joinToString("\n") { p ->
            "${p.name}|${p.accentHex}|${if (p.showOnLeaderboard) "1" else "0"}"
        }
        prefs.edit().putString(KEY_PROFILES, encoded).apply()
    }

    companion object {
        private const val PREFS_NAME = "rowdeck_profiles"
        private const val KEY_PROFILES = "profiles_v1"
        private const val KEY_ACTIVE = "active_profile"
        private val PALETTE = listOf("#38BDF8", "#F59E0B", "#EC4899", "#22C55E", "#A855F7", "#F97316")
    }
}
