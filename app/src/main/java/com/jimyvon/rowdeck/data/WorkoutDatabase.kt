package com.jimyvon.rowdeck.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.jimyvon.rowdeck.model.AwardBadge
import com.jimyvon.rowdeck.model.ProfileStats
import com.jimyvon.rowdeck.model.RollingIndexSummary
import com.jimyvon.rowdeck.model.WorkoutSample
import com.jimyvon.rowdeck.model.WorkoutSession
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Local SQLite store for completed rowing workouts, sampled pace curves,
 * earned award badges, streaks, and lifetime profile stats.
 */
class WorkoutDatabase(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE sessions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                started_at_ms INTEGER NOT NULL,
                profile TEXT NOT NULL DEFAULT 'Default',
                duration_s REAL NOT NULL,
                total_distance_m REAL NOT NULL,
                avg_split_s REAL NOT NULL,
                badges TEXT NOT NULL DEFAULT '',
                avg_hr INTEGER NOT NULL DEFAULT 0,
                max_hr INTEGER NOT NULL DEFAULT 0,
                precision_score INTEGER NOT NULL DEFAULT 0,
                power_score INTEGER NOT NULL DEFAULT 0,
                endurance_score INTEGER NOT NULL DEFAULT 0,
                index_score INTEGER NOT NULL DEFAULT 0,
                best_7_watts REAL NOT NULL DEFAULT 0,
                best_5m_watts REAL NOT NULL DEFAULT 0,
                avg_watts INTEGER NOT NULL DEFAULT 0,
                peak_watts INTEGER NOT NULL DEFAULT 0,
                calories REAL NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE samples (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id INTEGER NOT NULL,
                elapsed_s REAL NOT NULL,
                distance_m REAL NOT NULL,
                split_s REAL NOT NULL,
                FOREIGN KEY(session_id) REFERENCES sessions(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_samples_session ON samples(session_id, elapsed_s)")
        db.execSQL("CREATE INDEX idx_sessions_profile ON sessions(profile, started_at_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE sessions ADD COLUMN profile TEXT NOT NULL DEFAULT 'Default'")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sessions_profile ON sessions(profile, started_at_ms)")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE sessions ADD COLUMN badges TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE sessions ADD COLUMN avg_hr INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN max_hr INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE sessions ADD COLUMN precision_score INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN power_score INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN endurance_score INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN index_score INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN best_7_watts REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN best_5m_watts REAL NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN avg_watts INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN peak_watts INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE sessions ADD COLUMN calories REAL NOT NULL DEFAULT 0")
        }
    }

    fun saveWorkout(
        startedAtMs: Long,
        profileName: String,
        samples: List<WorkoutSample>,
        badges: List<AwardBadge> = emptyList(),
        avgHr: Int = 0,
        maxHr: Int = 0,
        precisionScore: Int = 0,
        powerScore: Int = 0,
        enduranceScore: Int = 0,
        indexScore: Int = 0,
        best7Watts: Double = 0.0,
        best5mWatts: Double = 0.0,
        avgWatts: Int = 0,
        peakWatts: Int = 0,
        calories: Double = 0.0
    ): Long {
        if (samples.isEmpty()) return -1L
        val last = samples.last()
        val avgSplit = samples.map { it.splitSecondsPer500m }.filter { it > 0.0 }.average()
            .takeIf { !it.isNaN() } ?: 135.0
        val cleanProfile = profileName.trim().ifEmpty { "Default" }

        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("started_at_ms", startedAtMs)
                put("profile", cleanProfile)
                put("duration_s", last.elapsedSeconds)
                put("total_distance_m", last.distanceMeters)
                put("avg_split_s", avgSplit)
                put("badges", AwardBadge.toCsv(badges))
                put("avg_hr", avgHr)
                put("max_hr", maxHr)
                put("precision_score", precisionScore.coerceIn(0, 1000))
                put("power_score", powerScore.coerceIn(0, 1000))
                put("endurance_score", enduranceScore.coerceIn(0, 1000))
                put("index_score", indexScore.coerceIn(0, 1000))
                put("best_7_watts", best7Watts.coerceAtLeast(0.0))
                put("best_5m_watts", best5mWatts.coerceAtLeast(0.0))
                put("avg_watts", avgWatts.coerceAtLeast(0))
                put("peak_watts", peakWatts.coerceAtLeast(0))
                put("calories", calories.coerceAtLeast(0.0))
            }
            val sessionId = db.insert("sessions", null, cv)
            for (s in samples) {
                val scv = ContentValues().apply {
                    put("session_id", sessionId)
                    put("elapsed_s", s.elapsedSeconds)
                    put("distance_m", s.distanceMeters)
                    put("split_s", s.splitSecondsPer500m)
                }
                db.insert("samples", null, scv)
            }
            db.setTransactionSuccessful()
            return sessionId
        } finally {
            db.endTransaction()
        }
    }

    /** Returns the most recent session metadata from before today (or latest saved). */
    fun getYesterdaySession(profileName: String): WorkoutSession? {
        val db = readableDatabase
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        val startOfToday = startOfDayMs(0)

        val beforeToday = db.rawQuery(
            "SELECT id, started_at_ms, profile, duration_s, total_distance_m, avg_split_s, badges, avg_hr, max_hr FROM sessions WHERE profile = ? AND started_at_ms < ? ORDER BY started_at_ms DESC LIMIT 1",
            arrayOf(cleanProfile, startOfToday.toString())
        ).use { c ->
            if (c.moveToFirst()) readSession(c) else null
        }
        if (beforeToday != null) return beforeToday

        return db.rawQuery(
            "SELECT id, started_at_ms, profile, duration_s, total_distance_m, avg_split_s, badges, avg_hr, max_hr FROM sessions WHERE profile = ? ORDER BY started_at_ms DESC LIMIT 1",
            arrayOf(cleanProfile)
        ).use { c ->
            if (c.moveToFirst()) readSession(c) else null
        }
    }

    /** Returns the most recent session curve for this profile from before today (or latest saved). */
    fun getYesterdayCurve(profileName: String): List<WorkoutSample> {
        val session = getYesterdaySession(profileName) ?: return emptyList()
        return getSamplesForSession(session.id)
    }

    /** Returns the rolling average split across recent saved workouts for this profile. */
    fun getHistoricalAverageSplit(profileName: String, limitSessions: Int = 14): Double {
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        return readableDatabase.rawQuery(
            "SELECT AVG(avg_split_s) FROM (SELECT avg_split_s FROM sessions WHERE profile = ? ORDER BY started_at_ms DESC LIMIT ?)",
            arrayOf(cleanProfile, limitSessions.toString())
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getDouble(0) else 135.0
        }
    }

    /** Returns the rolling average distance across recent saved workouts. */
    fun getHistoricalAverageDistance(profileName: String, limitSessions: Int = 14): Double {
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        return readableDatabase.rawQuery(
            "SELECT AVG(total_distance_m) FROM (SELECT total_distance_m FROM sessions WHERE profile = ? ORDER BY started_at_ms DESC LIMIT ?)",
            arrayOf(cleanProfile, limitSessions.toString())
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getDouble(0) else 0.0
        }
    }

    fun getPersonalBestSplit(profileName: String): Double? {
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        return readableDatabase.rawQuery(
            "SELECT MIN(avg_split_s) FROM sessions WHERE profile = ? AND avg_split_s > 60.0 AND total_distance_m >= 100.0",
            arrayOf(cleanProfile)
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getDouble(0) else null
        }
    }

    fun getPersonalBestDistance(profileName: String): Double {
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        return readableDatabase.rawQuery(
            "SELECT MAX(total_distance_m) FROM sessions WHERE profile = ?",
            arrayOf(cleanProfile)
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getDouble(0) else 0.0
        }
    }

    fun getWeeklyMeters(profileName: String): Double {
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        val weekAgo = startOfDayMs(-6)
        return readableDatabase.rawQuery(
            "SELECT SUM(total_distance_m) FROM sessions WHERE profile = ? AND started_at_ms >= ?",
            arrayOf(cleanProfile, weekAgo.toString())
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getDouble(0) else 0.0
        }
    }

    fun getStreakDays(profileName: String): Int {
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        val dayKeys = LinkedHashSet<Long>()
        readableDatabase.rawQuery(
            "SELECT started_at_ms FROM sessions WHERE profile = ? ORDER BY started_at_ms DESC LIMIT 90",
            arrayOf(cleanProfile)
        ).use { c ->
            while (c.moveToNext()) {
                dayKeys.add(dayNumber(c.getLong(0)))
            }
        }
        if (dayKeys.isEmpty()) return 0
        val today = dayNumber(System.currentTimeMillis())
        var cursor = when {
            dayKeys.contains(today) -> today
            dayKeys.contains(today - 1) -> today - 1
            else -> return 0
        }
        var streak = 0
        while (dayKeys.contains(cursor)) {
            streak++
            cursor--
        }
        return streak
    }

    fun getProfileStats(profileName: String): ProfileStats {
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        var totalRows = 0
        var lifetimeMeters = 0.0
        var bestSplit = 0.0
        var longestMeters = 0.0
        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(total_distance_m), 0), COALESCE(MIN(CASE WHEN avg_split_s > 60 THEN avg_split_s END), 0), COALESCE(MAX(total_distance_m), 0) FROM sessions WHERE profile = ?",
            arrayOf(cleanProfile)
        ).use { c ->
            if (c.moveToFirst()) {
                totalRows = c.getInt(0)
                lifetimeMeters = c.getDouble(1)
                bestSplit = c.getDouble(2)
                longestMeters = c.getDouble(3)
            }
        }
        return ProfileStats(
            totalRows = totalRows,
            lifetimeMeters = lifetimeMeters,
            bestSplitSeconds = bestSplit,
            longestDistanceMeters = longestMeters,
            streakDays = getStreakDays(cleanProfile),
            weeklyMeters = getWeeklyMeters(cleanProfile)
        )
    }

    /**
     * Computes the rolling 30-day Performance Index per profile:
     *  - Precision: average of qualified sessions (>= 120s or precision_score > 0)
     *  - Power: 30-day peak power_score (best 7-stroke burst PR; easy rows never lower it)
     *  - Endurance: 30-day peak endurance_score (best 5-min continuous PR; easy rows never lower it)
     */
    fun getRolling30DayIndex(profileName: String): RollingIndexSummary {
        val cleanProfile = profileName.trim().ifEmpty { "Default" }
        val cutoffMs = System.currentTimeMillis() - 30L * 24L * 60L * 60L * 1000L
        var precSum = 0.0
        var precCount = 0
        var maxPower = 0
        var maxEndurance = 0
        var best7W = 0.0
        var best5mW = 0.0
        var qualifiedRows = 0

        readableDatabase.rawQuery(
            """
            SELECT precision_score, power_score, endurance_score, best_7_watts, best_5m_watts, duration_s
            FROM sessions
            WHERE profile = ? AND started_at_ms >= ?
            ORDER BY started_at_ms DESC
            """.trimIndent(),
            arrayOf(cleanProfile, cutoffMs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val prec = c.getInt(0)
                val pow = c.getInt(1)
                val end = c.getInt(2)
                val b7 = c.getDouble(3)
                val b5m = c.getDouble(4)
                val dur = c.getDouble(5)
                if (prec > 0 && dur >= 115.0) {
                    precSum += prec
                    precCount++
                }
                if (pow > maxPower) maxPower = pow
                if (end > maxEndurance) maxEndurance = end
                if (b7 > best7W) best7W = b7
                if (b5m > best5mW) best5mW = b5m
                if (prec > 0 || pow > 0 || end > 0) qualifiedRows++
            }
        }

        val avgPrec = if (precCount > 0) (precSum / precCount).roundToInt().coerceIn(0, 1000) else 0
        val overall = computeCompositeIndex(avgPrec, maxPower, maxEndurance)
        return RollingIndexSummary(
            overallIndex = overall,
            precision30d = avgPrec,
            power30d = maxPower,
            endurance30d = maxEndurance,
            best7StrokeWatts30d = best7W,
            best5MinWatts30d = best5mW,
            qualifiedRows30d = qualifiedRows
        )
    }

    private fun computeCompositeIndex(prec: Int, pow: Int, end: Int): Int {
        val parts = listOf(prec to 0.35, pow to 0.30, end to 0.35).filter { it.first > 0 }
        if (parts.isEmpty()) return 0
        val weightSum = parts.sumOf { it.second }
        return (parts.sumOf { it.first * it.second } / weightSum).roundToInt().coerceIn(0, 1000)
    }

    fun getRecentSessions(profileFilter: String? = null, limit: Int = 50): List<WorkoutSession> {
        val list = mutableListOf<WorkoutSession>()
        val sql: String
        val args: Array<String>
        if (!profileFilter.isNullOrBlank()) {
            sql = "SELECT id, started_at_ms, profile, duration_s, total_distance_m, avg_split_s, badges, avg_hr, max_hr FROM sessions WHERE profile = ? ORDER BY started_at_ms DESC LIMIT ?"
            args = arrayOf(profileFilter.trim(), limit.toString())
        } else {
            sql = "SELECT id, started_at_ms, profile, duration_s, total_distance_m, avg_split_s, badges, avg_hr, max_hr FROM sessions ORDER BY started_at_ms DESC LIMIT ?"
            args = arrayOf(limit.toString())
        }
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                list.add(readSession(c))
            }
        }
        return list
    }

    fun deleteSession(sessionId: Long): Boolean {
        val db = writableDatabase
        db.delete("samples", "session_id = ?", arrayOf(sessionId.toString()))
        val rows = db.delete("sessions", "id = ?", arrayOf(sessionId.toString()))
        return rows > 0
    }

    fun renameProfileSessions(oldName: String, newName: String): Int {
        val cleanOld = oldName.trim()
        val cleanNew = newName.trim()
        if (cleanOld.isEmpty() || cleanNew.isEmpty()) return 0
        val cv = ContentValues().apply { put("profile", cleanNew) }
        return writableDatabase.update(
            "sessions",
            cv,
            "LOWER(profile) = LOWER(?)",
            arrayOf(cleanOld)
        )
    }

    fun clearAllSessions(profileFilter: String? = null): Int {
        val db = writableDatabase
        return if (!profileFilter.isNullOrBlank()) {
            val clean = profileFilter.trim()
            db.execSQL(
                "DELETE FROM samples WHERE session_id IN (SELECT id FROM sessions WHERE profile = ?)",
                arrayOf(clean)
            )
            db.delete("sessions", "profile = ?", arrayOf(clean))
        } else {
            db.delete("samples", null, null)
            db.delete("sessions", null, null)
        }
    }

    /** Seeds 3 realistic Zone 2 demo workouts for a profile if it has no history yet. */
    fun seedDemoHistoryIfEmpty(profileName: String = "Rower 1"): Int {
        val clean = profileName.trim().ifEmpty { "Rower 1" }
        if (getRecentSessions(clean, 1).isNotEmpty()) return 0
        val dayMs = 24L * 60L * 60L * 1000L
        val now = System.currentTimeMillis()
        val splits = listOf(140.0, 136.0, 133.0) // Yesterday = 2:13 / 500m, avg = ~2:16.3
        splits.forEachIndexed { idx, baseSplit ->
            val start = now - (3 - idx) * dayMs
            val samples = (0..600 step 5).map { sec ->
                val drift = if (sec > 300) -1.5 else 0.5
                val split = baseSplit + drift
                val dist = (500.0 / split) * sec
                WorkoutSample(sec.toDouble(), dist, split)
            }
            saveWorkout(start, clean, samples)
        }
        return splits.size
    }

    private fun readSession(c: android.database.Cursor): WorkoutSession =
        WorkoutSession(
            id = c.getLong(0),
            startedAtMs = c.getLong(1),
            profileName = c.getString(2) ?: "Default",
            durationSeconds = c.getDouble(3),
            totalDistanceMeters = c.getDouble(4),
            avgSplitSecondsPer500m = c.getDouble(5),
            badgesCsv = c.getString(6) ?: "",
            avgHr = if (c.columnCount > 7) c.getInt(7) else 0,
            maxHr = if (c.columnCount > 8) c.getInt(8) else 0
        )

    private fun startOfDayMs(dayOffset: Int): Long =
        Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, dayOffset)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun dayNumber(timeMs: Long): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = timeMs }
        return cal.get(Calendar.YEAR) * 1000L + cal.get(Calendar.DAY_OF_YEAR)
    }

    private fun getSamplesForSession(sessionId: Long): List<WorkoutSample> {
        val list = mutableListOf<WorkoutSample>()
        readableDatabase.rawQuery(
            "SELECT elapsed_s, distance_m, split_s FROM samples WHERE session_id = ? ORDER BY elapsed_s ASC",
            arrayOf(sessionId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                list.add(WorkoutSample(c.getDouble(0), c.getDouble(1), c.getDouble(2)))
            }
        }
        return list
    }

    companion object {
        private const val DB_NAME = "ghost_pacer.db"
        private const val DB_VERSION = 5
    }
}
