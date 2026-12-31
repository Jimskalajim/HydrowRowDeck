package com.jimyvon.rowdeck.engine

import com.jimyvon.rowdeck.data.WorkoutDatabase
import com.jimyvon.rowdeck.model.AwardBadge
import com.jimyvon.rowdeck.model.GhostState
import com.jimyvon.rowdeck.model.RowGoal
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.WorkoutSample
import com.jimyvon.rowdeck.model.WorkoutSession
import com.jimyvon.rowdeck.model.WorkoutSummary
import kotlin.math.sin

/**
 * Tracks an active row per profile, interpolates Yesterday's ghost and
 * the Historical Average ghost at the current elapsed time, evaluates
 * earned awards, and saves completed workouts on stop.
 */
class GhostPacerEngine(private val db: WorkoutDatabase) {

    private var yesterdayCurve: List<WorkoutSample> = emptyList()
    private var sessionStartMs: Long = 0L
    private val currentSamples = mutableListOf<WorkoutSample>()
    private var lastSampleSec: Double = -10.0

    var yesterdaySession: WorkoutSession? = null
        private set

    var avgSplitSeconds: Double = 135.0
        private set

    var avgSessionDistanceMeters: Double = 0.0
        private set

    var activeProfile: String = "Default"
        private set

    var isRacing: Boolean = false
        private set

    fun reloadGhosts(profileName: String = activeProfile) {
        activeProfile = profileName.trim().ifEmpty { "Default" }
        yesterdaySession = db.getYesterdaySession(activeProfile)
        yesterdayCurve = db.getYesterdayCurve(activeProfile)
        avgSplitSeconds = db.getHistoricalAverageSplit(activeProfile)
        avgSessionDistanceMeters = db.getHistoricalAverageDistance(activeProfile)
    }

    fun startSession(profileName: String = activeProfile) {
        reloadGhosts(profileName)
        sessionStartMs = System.currentTimeMillis()
        currentSamples.clear()
        lastSampleSec = -10.0
        isRacing = true
    }

    fun stopAndSave(): Long {
        if (!isRacing) return -1L
        isRacing = false
        val id = if (currentSamples.size >= 2) {
            db.saveWorkout(sessionStartMs, activeProfile, currentSamples)
        } else {
            -1L
        }
        reloadGhosts(activeProfile)
        return id
    }

    /**
     * Stops the active row, evaluates all earned medals against pre-save history,
     * persists the session + badges, and returns a WorkoutSummary for the finish card.
     */
    fun stopAndSaveWithAwards(
        goal: RowGoal,
        peakWatts: Int,
        finalMetrics: RowingMetrics,
        avgHr: Int = 0,
        maxHr: Int = 0
    ): WorkoutSummary? {
        if (!isRacing) return null
        isRacing = false

        // Ensure final point is captured even on short test rows
        if (finalMetrics.distanceMeters >= 5.0 || finalMetrics.elapsedSeconds >= 3.0) {
            if (currentSamples.isEmpty()) {
                currentSamples.add(WorkoutSample(0.0, 0.0, finalMetrics.splitSecondsPer500m))
            }
            val last = currentSamples.last()
            if (finalMetrics.elapsedSeconds > last.elapsedSeconds + 0.5 ||
                finalMetrics.distanceMeters > last.distanceMeters + 1.0
            ) {
                currentSamples.add(
                    WorkoutSample(
                        finalMetrics.elapsedSeconds,
                        finalMetrics.distanceMeters,
                        finalMetrics.splitSecondsPer500m
                    )
                )
            }
        }

        val totalDist = finalMetrics.distanceMeters
        val totalSec = finalMetrics.elapsedSeconds
        val avgSplit = if (totalDist >= 10.0 && totalSec >= 3.0) {
            (totalSec / (totalDist / 500.0)).coerceIn(60.0, 420.0)
        } else {
            currentSamples.map { it.splitSecondsPer500m }.filter { it > 0.0 }.average()
                .takeIf { !it.isNaN() } ?: 0.0
        }

        // Evaluate awards against PRIOR history before saving
        val badges = mutableListOf<AwardBadge>()
        val goalReached = when (goal.type) {
            RowGoal.GoalType.DISTANCE -> goal.targetMeters > 0.0 && totalDist >= goal.targetMeters - 1.0
            RowGoal.GoalType.TIME -> goal.targetSeconds > 0.0 && totalSec >= goal.targetSeconds - 1.0
            RowGoal.GoalType.OPEN -> false
        }
        if (goalReached) badges.add(AwardBadge.GOAL_COMPLETE)

        val priorBestSplit = db.getPersonalBestSplit(activeProfile)
        val priorBestDist = db.getPersonalBestDistance(activeProfile)
        val yest = yesterdaySession

        if (totalDist >= 50.0) {
            if (avgSplit > 60.0 && avgSplit < avgSplitSeconds - 0.1) {
                badges.add(AwardBadge.BEAT_AVG)
            } else if (avgSessionDistanceMeters > 0.0 && totalDist > avgSessionDistanceMeters + 1.0) {
                badges.add(AwardBadge.BEAT_AVG)
            }

            if (yest != null) {
                if (avgSplit > 60.0 && yest.avgSplitSecondsPer500m > 60.0 && avgSplit < yest.avgSplitSecondsPer500m - 0.1) {
                    badges.add(AwardBadge.BEAT_YEST_PACE)
                }
                if (yest.totalDistanceMeters > 0.0 && totalDist > yest.totalDistanceMeters + 1.0) {
                    badges.add(AwardBadge.BEAT_YEST_DIST)
                }
            }

            if (priorBestSplit != null && avgSplit > 60.0 && totalDist >= 100.0 && avgSplit < priorBestSplit - 0.1) {
                badges.add(AwardBadge.NEW_PR_SPLIT)
            }
            if (priorBestDist > 0.0 && totalDist > priorBestDist + 1.0) {
                badges.add(AwardBadge.NEW_PR_DIST)
            }
        }

        val savedId = if (currentSamples.size >= 2 && totalDist >= 5.0) {
            // Check if saving keeps/builds a multi-day streak
            val previewStreak = db.getStreakDays(activeProfile)
            if (previewStreak >= 1 && !badges.contains(AwardBadge.STREAK_KEPT)) {
                badges.add(AwardBadge.STREAK_KEPT)
            }
            db.saveWorkout(sessionStartMs, activeProfile, currentSamples, badges, avgHr, maxHr)
        } else {
            -1L
        }

        reloadGhosts(activeProfile)
        val stats = db.getProfileStats(activeProfile)

        return WorkoutSummary(
            sessionId = savedId,
            distanceMeters = totalDist,
            durationSeconds = totalSec,
            avgSplitSeconds = avgSplit,
            peakWatts = peakWatts,
            goalLabel = goal.label,
            badges = badges,
            streakDays = stats.streakDays,
            weeklyMeters = stats.weeklyMeters,
            avgHr = avgHr,
            maxHr = maxHr
        )
    }

    /** Generates a realistic Zone 2 stroke simulation when testing off the rower. */
    fun stepSimulator(elapsedSec: Double, prevDistance: Double, dtSec: Double): RowingMetrics {
        val wave = sin(elapsedSec * 0.12) * 3.0
        val split = 131.5 + wave // ~2:11.5 / 500m
        val spm = 20 + (sin(elapsedSec * 0.25) * 1.5).toInt()
        val baseWatts = (2.80 / Math.pow(split / 500.0, 3.0))
        // Simulate realistic drive (38%) / recovery (62%) stroke cycle for oar & craft animation
        val strokesPerSec = (spm.coerceAtLeast(16) / 60.0)
        val cyclePhase = (elapsedSec * strokesPerSec) % 1.0
        val driving = cyclePhase < 0.38
        val handleNorm = if (driving) {
            (cyclePhase / 0.38).toFloat().coerceIn(0f, 1f)
        } else {
            (1.0 - (cyclePhase - 0.38) / 0.62).toFloat().coerceIn(0f, 1f)
        }
        val driveSurge = if (driving) sin((cyclePhase / 0.38) * Math.PI) * 55.0 else 0.0
        val watts = (baseWatts + driveSurge).toInt()
        val dist = prevDistance + (500.0 / split) * dtSec
        com.jimyvon.rowdeck.telemetry.LiveTelemetryBus.publishHandle(
            posNorm = handleNorm,
            isDriving = driving,
            driveWatts = driveSurge.toFloat(),
            strokeCount = (elapsedSec * strokesPerSec).toInt(),
            nowMs = System.currentTimeMillis()
        )
        return RowingMetrics(
            distanceMeters = dist,
            splitSecondsPer500m = split,
            watts = watts,
            spm = spm,
            elapsedSeconds = elapsedSec,
            profileName = activeProfile,
            source = RowingMetrics.Source.SIMULATOR,
            handlePosNorm = handleNorm,
            isDriving = driving
        )
    }

    fun computeState(metrics: RowingMetrics, catchConnected: Boolean): GhostState {
        if (metrics.source == RowingMetrics.Source.CATCH_LIVE &&
            metrics.profileName.isNotBlank() &&
            !metrics.profileName.equals(activeProfile, ignoreCase = true)
        ) {
            reloadGhosts(metrics.profileName)
        }

        val elapsed = metrics.elapsedSeconds
        if (isRacing && elapsed - lastSampleSec >= 5.0) {
            currentSamples.add(WorkoutSample(elapsed, metrics.distanceMeters, metrics.splitSecondsPer500m))
            lastSampleSec = elapsed
        }

        val yPair = interpolateYesterday(elapsed)
        val avgDist = (500.0 / avgSplitSeconds) * elapsed

        return GhostState(
            metrics = metrics,
            yesterdayDistanceMeters = yPair.first,
            yesterdaySplitSeconds = yPair.second,
            avgDistanceMeters = avgDist,
            avgSplitSeconds = avgSplitSeconds,
            isRacing = isRacing,
            catchBridgeActive = catchConnected
        )
    }

    private fun interpolateYesterday(elapsedSec: Double): Pair<Double, Double> {
        if (yesterdayCurve.isEmpty()) {
            val fallbackSplit = 138.0
            return ((500.0 / fallbackSplit) * elapsedSec) to fallbackSplit
        }
        val nextIdx = yesterdayCurve.indexOfFirst { it.elapsedSeconds >= elapsedSec }
        if (nextIdx <= 0) {
            val first = yesterdayCurve.first()
            return if (nextIdx == 0) first.distanceMeters to first.splitSecondsPer500m
            else {
                val last = yesterdayCurve.last()
                val extraSec = elapsedSec - last.elapsedSeconds
                val dist = last.distanceMeters + (500.0 / last.splitSecondsPer500m) * extraSec
                dist to last.splitSecondsPer500m
            }
        }
        val a = yesterdayCurve[nextIdx - 1]
        val b = yesterdayCurve[nextIdx]
        val span = (b.elapsedSeconds - a.elapsedSeconds).coerceAtLeast(0.001)
        val t = ((elapsedSec - a.elapsedSeconds) / span).coerceIn(0.0, 1.0)
        val dist = a.distanceMeters + (b.distanceMeters - a.distanceMeters) * t
        val split = a.splitSecondsPer500m + (b.splitSecondsPer500m - a.splitSecondsPer500m) * t
        return dist to split
    }
}
