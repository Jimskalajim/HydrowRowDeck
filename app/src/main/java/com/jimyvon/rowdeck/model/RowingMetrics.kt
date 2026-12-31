package com.jimyvon.rowdeck.model

import android.graphics.Color

/** Real-time stroke phase detected from live handle motion & drive force. */
enum class StrokePhase(val label: String) {
    IDLE("IDLE"),
    CATCH("CATCH"),
    DRIVE("DRIVE"),
    FINISH("FINISH"),
    RECOVERY("REC")
}

/** Auto-detected brake controller serial protocol dialect. */
enum class SerialProtocolMode(val label: String) {
    AUTO("AUTO"),
    V2_FLOAT("di2/ds2"),
    V1_INTEGER("Di/Ds")
}

/** Live serial link health, drag echo confirmation, and sample integrity diagnostics. */
data class SerialDiagnostics(
    val protocol: SerialProtocolMode = SerialProtocolMode.AUTO,
    val activePort: String = "",
    val confirmedDrag: Int = -1,
    val pendingDrag: Int = -1,
    val dragConfirmed: Boolean = false,
    val totalSamples: Long = 0L,
    val droppedSamples: Long = 0L,
    val duplicateSamples: Long = 0L,
    val outOfOrderSamples: Long = 0L,
    val corruptFrames: Long = 0L,
    val distanceResets: Int = 0,
    val recording: Boolean = false,
    val replaying: Boolean = false,
    val recordedLines: Long = 0L,
    val activeLogName: String = ""
)

/**
 * Snapshot of live rowing metrics from serial telemetry, replay, or the built-in simulator.
 */
data class RowingMetrics(
    val distanceMeters: Double = 0.0,
    val goalDistanceMeters: Double = 0.0,
    val splitSecondsPer500m: Double = 135.0,
    val avgSplitSecondsPer500m: Double = 0.0,
    val watts: Int = 0,
    val avgWatts: Int = 0,
    val peakWatts: Int = 0,
    val strokePeakWatts: Int = 0,
    val calories: Double = 0.0,
    val spm: Int = 0,
    val elapsedSeconds: Double = 0.0,
    val profileName: String = "Default",
    val source: Source = Source.IDLE,
    val timestampMs: Long = System.currentTimeMillis(),
    val handlePosNorm: Float = 0f,
    val isDriving: Boolean = false,
    val driveTimeSec: Double = 0.0,
    val recoveryTimeSec: Double = 0.0,
    val driveRecoveryRatio: Double = 0.0,
    val strokeLengthM: Double = 0.0,
    val strokePhase: StrokePhase = StrokePhase.IDLE
) {
    enum class Source { IDLE, CATCH_LIVE, SIMULATOR }

    /** Boat velocity in meters per second derived from the /500m split. */
    val metersPerSecond: Double
        get() = if (splitSecondsPer500m > 30.0) 500.0 / splitSecondsPer500m else 0.0
}

/** Selectable workout goal mode for RowDeck. */
data class RowGoal(
    val type: GoalType,
    val targetMeters: Double = 0.0,
    val targetSeconds: Double = 0.0,
    val label: String
) {
    enum class GoalType { DISTANCE, TIME, OPEN }

    companion object {
        val PRESETS = listOf(
            RowGoal(GoalType.DISTANCE, targetMeters = 1000.0, label = "1,000 m"),
            RowGoal(GoalType.DISTANCE, targetMeters = 2000.0, label = "2,000 m"),
            RowGoal(GoalType.DISTANCE, targetMeters = 5000.0, label = "5,000 m"),
            RowGoal(GoalType.DISTANCE, targetMeters = 10000.0, label = "10,000 m"),
            RowGoal(GoalType.TIME, targetSeconds = 600.0, label = "10 min"),
            RowGoal(GoalType.TIME, targetSeconds = 900.0, label = "15 min"),
            RowGoal(GoalType.TIME, targetSeconds = 1200.0, label = "20 min"),
            RowGoal(GoalType.TIME, targetSeconds = 1800.0, label = "30 min"),
            RowGoal(GoalType.OPEN, label = "Just Row")
        )
        val DEFAULT = PRESETS[1] // 2,000 m
    }
}

/** Persistent medals earned on a completed row. */
enum class AwardBadge(val icon: String, val title: String, val colorHex: String) {
    GOAL_COMPLETE("🏁", "Goal Complete", "#10B981"),
    BEAT_AVG("⚡", "Beat Average", "#38BDF8"),
    BEAT_YEST_PACE("🏆", "Beat Yesterday Pace", "#F59E0B"),
    BEAT_YEST_DIST("🚀", "Beat Yesterday Dist", "#F97316"),
    NEW_PR_SPLIT("🔥", "New Best Split PR", "#EC4899"),
    NEW_PR_DIST("👑", "Longest Row PR", "#A855F7"),
    STREAK_KEPT("📅", "Streak Kept", "#22C55E");

    companion object {
        fun parseCsv(csv: String?): List<AwardBadge> {
            if (csv.isNullOrBlank()) return emptyList()
            return csv.split(',').mapNotNull { token ->
                values().firstOrNull { it.name == token.trim() }
            }
        }

        fun toCsv(badges: List<AwardBadge>): String = badges.joinToString(",") { it.name }
    }
}

/** Transient glowing banner + particle burst rendered on the rocket canvas mid-row. */
data class LiveAwardBanner(
    val title: String,
    val subtitle: String,
    val accentColor: Int = Color.parseColor("#F59E0B"),
    val createdAtMs: Long = System.currentTimeMillis(),
    val durationMs: Long = 3500L
)

/** Live Bluetooth LE Heart Rate Monitor (0x180D) state with optional RR-intervals. */
data class HeartRateState(
    val bpm: Int = 0,
    val connected: Boolean = false,
    val deviceName: String = "",
    val status: String = "Not connected",
    val updatedAtMs: Long = 0L,
    val rrIntervalsMs: List<Int> = emptyList()
) {
    /** Approximate 5-zone intensity label for quick visual feedback. */
    val zoneLabel: String
        get() = zoneLabelForMaxHr(185)

    val zoneColorHex: String
        get() = zoneColorForMaxHr(185)

    fun zoneIndexForMaxHr(maxHr: Int): Int {
        if (bpm <= 0) return 0
        val pct = bpm.toDouble() / maxHr.coerceIn(130, 210)
        return when {
            pct < 0.60 -> 1
            pct < 0.70 -> 2
            pct < 0.80 -> 3
            pct < 0.90 -> 4
            else -> 5
        }
    }

    fun zoneLabelForMaxHr(maxHr: Int): String = when (zoneIndexForMaxHr(maxHr)) {
        1 -> "Z1"
        2 -> "Z2"
        3 -> "Z3"
        4 -> "Z4"
        5 -> "Z5"
        else -> ""
    }

    fun zoneColorForMaxHr(maxHr: Int): String = when (zoneIndexForMaxHr(maxHr)) {
        1 -> "#38BDF8"
        2 -> "#4ADE80"
        3 -> "#FACC15"
        4 -> "#FB923C"
        5 -> "#F43F5E"
        else -> "#94A3B8"
    }
}

/** Real-time Stroke IQ analysis: 0..1000 Precision/Power/Endurance scores, force curve & coaching cues. */
data class StrokeIqLiveState(
    val overallScore: Int = 0,
    val precisionScore: Int = 0,
    val powerScore: Int = 0,
    val enduranceScore: Int = 0,
    val provisionalEndurance: Int = 0,
    val hasQualified5Min: Boolean = false,
    val strokeSamplesCount: Int = 0,
    val forceCurve: FloatArray = FloatArray(24),
    val avgForceCurve: FloatArray = FloatArray(24),
    val peakForcePosPct: Int = 0,
    val catchRfdScore: Int = 0,
    val recoverySmoothnessScore: Int = 0,
    val consistencyScore: Int = 0,
    val formFatigueDelta: Int = 0,
    val paceDecouplingPct: Double = 0.0,
    val best7StrokeWatts: Double = 0.0,
    val best5MinWatts: Double = 0.0,
    val wattsPerKg: Double = 0.0,
    val liveCue: String = "Row 3+ strokes for Stroke IQ",
    val liveCueColorHex: String = "#94A3B8",
    val coachingInsights: List<String> = emptyList()
)

/** Rolling 30-day Performance Index persisted per profile (easy days never hurt Power/Endurance PRs). */
data class RollingIndexSummary(
    val overallIndex: Int = 0,
    val precision30d: Int = 0,
    val power30d: Int = 0,
    val endurance30d: Int = 0,
    val best7StrokeWatts30d: Double = 0.0,
    val best5MinWatts30d: Double = 0.0,
    val qualifiedRows30d: Int = 0,
    val powerPrHit: Boolean = false,
    val endurancePrHit: Boolean = false
)

/** Detailed live & session heart-rate analytics (age-calibrated zones, W/bpm, TRIMP, HRV, HR calories). */
data class HrAnalyticsState(
    val connected: Boolean = false,
    val bpm: Int = 0,
    val maxHr: Int = 185,
    val pctMaxHr: Int = 0,
    val zoneIndex: Int = 0,
    val zoneLabel: String = "",
    val zoneName: String = "",
    val zoneColorHex: String = "#94A3B8",
    val zoneSeconds: IntArray = IntArray(5),
    val avgHr: Int = 0,
    val maxHrObserved: Int = 0,
    val wattsPerBeat: Double = 0.0,
    val cardiacDriftPct: Double = 0.0,
    val trimpScore: Double = 0.0,
    val hrvRmssdMs: Double = 0.0,
    val hrCalories: Double = 0.0,
    val hrr60DropBpm: Int = 0
) {
    val totalZoneSeconds: Int
        get() = zoneSeconds.sum()
}

/** Summary shown in the finish-line Mission Complete card. */
data class WorkoutSummary(
    val sessionId: Long,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val avgSplitSeconds: Double,
    val peakWatts: Int,
    val goalLabel: String,
    val badges: List<AwardBadge>,
    val streakDays: Int,
    val weeklyMeters: Double,
    val avgHr: Int = 0,
    val maxHr: Int = 0,
    val avgWatts: Int = 0,
    val calories: Double = 0.0,
    val strokeIq: StrokeIqLiveState? = null,
    val rollingIndex: RollingIndexSummary? = null,
    val hrAnalytics: HrAnalyticsState? = null
)

/** Lifetime trophy-shelf stats for the active profile. */
data class ProfileStats(
    val totalRows: Int,
    val lifetimeMeters: Double,
    val bestSplitSeconds: Double,
    val longestDistanceMeters: Double,
    val streakDays: Int,
    val weeklyMeters: Double
)

/** A single saved point along a completed workout curve. */
data class WorkoutSample(
    val elapsedSeconds: Double,
    val distanceMeters: Double,
    val splitSecondsPer500m: Double
)

/** Metadata for a saved workout session. */
data class WorkoutSession(
    val id: Long,
    val startedAtMs: Long,
    val profileName: String,
    val durationSeconds: Double,
    val totalDistanceMeters: Double,
    val avgSplitSecondsPer500m: Double,
    val badgesCsv: String = "",
    val avgHr: Int = 0,
    val maxHr: Int = 0
) {
    val badges: List<AwardBadge>
        get() = AwardBadge.parseCsv(badgesCsv)
}

/** Live comparison state against both ghost boats. */
data class GhostState(
    val metrics: RowingMetrics = RowingMetrics(),
    val yesterdayDistanceMeters: Double = 0.0,
    val yesterdaySplitSeconds: Double = 138.0,
    val avgDistanceMeters: Double = 0.0,
    val avgSplitSeconds: Double = 135.0,
    val isRacing: Boolean = false,
    val catchBridgeActive: Boolean = false
) {
    val deltaVsYesterdayMeters: Double
        get() = metrics.distanceMeters - yesterdayDistanceMeters

    val deltaVsAvgMeters: Double
        get() = metrics.distanceMeters - avgDistanceMeters

    val deltaVsYesterdaySplit: Double
        get() = metrics.splitSecondsPer500m - yesterdaySplitSeconds

    val deltaVsAvgSplit: Double
        get() = metrics.splitSecondsPer500m - avgSplitSeconds
}

fun formatSplit(secondsPer500m: Double): String {
    if (secondsPer500m <= 0.0 || secondsPer500m.isNaN() || secondsPer500m.isInfinite()) {
        return "--:--"
    }
    val totalTenths = (secondsPer500m * 10.0).toInt()
    val mins = totalTenths / 600
    val secs = (totalTenths % 600) / 10
    val tenths = totalTenths % 10
    return "%d:%02d.%d".format(mins, secs, tenths)
}

fun formatClock(elapsedSeconds: Double): String {
    val total = elapsedSeconds.toInt().coerceAtLeast(0)
    val mins = total / 60
    val secs = total % 60
    return "%02d:%02d".format(mins, secs)
}
