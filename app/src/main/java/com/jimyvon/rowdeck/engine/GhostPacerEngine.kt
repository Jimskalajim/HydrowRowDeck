package com.jimyvon.rowdeck.engine

import com.jimyvon.rowdeck.data.WorkoutDatabase
import com.jimyvon.rowdeck.model.AwardBadge
import com.jimyvon.rowdeck.model.GhostState
import com.jimyvon.rowdeck.model.HrAnalyticsState
import com.jimyvon.rowdeck.model.RollingIndexSummary
import com.jimyvon.rowdeck.model.RowGoal
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.StrokeIqLiveState
import com.jimyvon.rowdeck.model.StrokePhase
import com.jimyvon.rowdeck.model.WorkoutSample
import com.jimyvon.rowdeck.model.WorkoutSession
import com.jimyvon.rowdeck.model.WorkoutSummary
import kotlin.math.max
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

    // Simulator derived-metric accumulators (reset on each new simulated row)
    private var simCalories: Double = 0.0
    private var simPeakWatts: Int = 0
    private var simStrokePeakWatts: Double = 0.0
    private var simHeldStrokePeakWatts: Double = 0.0
    private var simWattsSum: Double = 0.0
    private var simWattsSec: Double = 0.0
    private var simWasDriving: Boolean = false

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
        maxHr: Int = 0,
        strokeIq: StrokeIqLiveState? = null,
        hrAnalytics: HrAnalyticsState? = null,
        goalCompletedOverride: Boolean = false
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
        val goalReached = goalCompletedOverride || when (goal.type) {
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

        val priorRolling = db.getRolling30DayIndex(activeProfile)
        val splitDerivedAvgWatts = if (avgSplit in 60.0..420.0) {
            val v = 500.0 / avgSplit
            (2.80 * v * v * v).toInt().coerceIn(0, 1500)
        } else {
            finalMetrics.avgWatts
        }
        val effectiveAvgWatts = if (splitDerivedAvgWatts > 0) splitDerivedAvgWatts else finalMetrics.avgWatts
        val effectivePeakWatts = max(max(peakWatts, finalMetrics.peakWatts), effectiveAvgWatts)
        val effectiveCalories = if (hrAnalytics != null && hrAnalytics.connected && hrAnalytics.hrCalories >= 1.0) {
            hrAnalytics.hrCalories
        } else {
            finalMetrics.calories
        }

        val qualPrecision = if (strokeIq != null && (totalSec >= 115.0 || strokeIq.strokeSamplesCount >= 30)) {
            strokeIq.precisionScore
        } else {
            0
        }
        val qualPower = if (strokeIq != null && strokeIq.best7StrokeWatts > 10.0) {
            strokeIq.powerScore
        } else {
            0
        }
        val qualEndurance = if (strokeIq != null && strokeIq.hasQualified5Min) {
            strokeIq.enduranceScore
        } else {
            0
        }
        val powerPrHit = qualPower > 0 && qualPower > priorRolling.power30d
        val endurancePrHit = qualEndurance > 0 && qualEndurance > priorRolling.endurance30d

        val savedId = if (currentSamples.size >= 2 && totalDist >= 5.0) {
            // Check if saving keeps/builds a multi-day streak
            val previewStreak = db.getStreakDays(activeProfile)
            if (previewStreak >= 1 && !badges.contains(AwardBadge.STREAK_KEPT)) {
                badges.add(AwardBadge.STREAK_KEPT)
            }
            db.saveWorkout(
                startedAtMs = sessionStartMs,
                profileName = activeProfile,
                samples = currentSamples,
                badges = badges,
                avgHr = avgHr,
                maxHr = maxHr,
                precisionScore = qualPrecision,
                powerScore = qualPower,
                enduranceScore = qualEndurance,
                indexScore = strokeIq?.overallScore ?: 0,
                best7Watts = strokeIq?.best7StrokeWatts ?: 0.0,
                best5mWatts = strokeIq?.best5MinWatts ?: 0.0,
                avgWatts = effectiveAvgWatts,
                peakWatts = effectivePeakWatts,
                calories = effectiveCalories
            )
        } else {
            -1L
        }

        reloadGhosts(activeProfile)
        val stats = db.getProfileStats(activeProfile)
        val updatedRolling = db.getRolling30DayIndex(activeProfile).copy(
            powerPrHit = powerPrHit,
            endurancePrHit = endurancePrHit
        )

        return WorkoutSummary(
            sessionId = savedId,
            distanceMeters = totalDist,
            durationSeconds = totalSec,
            avgSplitSeconds = avgSplit,
            avgWatts = effectiveAvgWatts,
            peakWatts = effectivePeakWatts,
            calories = effectiveCalories,
            goalLabel = goal.label,
            badges = badges,
            streakDays = stats.streakDays,
            weeklyMeters = stats.weeklyMeters,
            avgHr = avgHr,
            maxHr = maxHr,
            strokeIq = strokeIq,
            rollingIndex = updatedRolling,
            hrAnalytics = hrAnalytics
        )
    }

    /** Generates a realistic Zone 2 stroke simulation when testing off the rower. */
    fun stepSimulator(elapsedSec: Double, prevDistance: Double, dtSec: Double): RowingMetrics {
        if (elapsedSec <= dtSec + 0.05 || prevDistance <= 0.1) {
            simCalories = 0.0
            simPeakWatts = 0
            simStrokePeakWatts = 0.0
            simHeldStrokePeakWatts = 0.0
            simWattsSum = 0.0
            simWattsSec = 0.0
            simWasDriving = false
        }

        val wave = sin(elapsedSec * 0.12) * 3.0
        val split = 131.5 + wave // ~2:11.5 / 500m
        val spm = 20 + (sin(elapsedSec * 0.25) * 1.5).toInt()
        val baseWatts = (2.80 / Math.pow(split / 500.0, 3.0))
        // Simulate realistic drive (38%) / recovery (62%) stroke cycle for oar & craft animation
        val strokeCycleSec = 60.0 / spm.coerceAtLeast(16)
        val driveTimeSec = strokeCycleSec * 0.38
        val recoveryTimeSec = strokeCycleSec * 0.62
        val strokesPerSec = 1.0 / strokeCycleSec
        val cyclePhase = (elapsedSec * strokesPerSec) % 1.0
        val driving = cyclePhase < 0.38
        val handleNorm = if (driving) {
            (cyclePhase / 0.38).toFloat().coerceIn(0f, 1f)
        } else {
            (1.0 - (cyclePhase - 0.38) / 0.62).toFloat().coerceIn(0f, 1f)
        }
        val driveSurge = if (driving) sin((cyclePhase / 0.38) * Math.PI) * 55.0 else 0.0
        val instantWatts = if (driving) baseWatts + driveSurge else 0.0

        // Hold per-stroke peak drive watts across recovery just like live telemetry
        if (driving) {
            if (!simWasDriving) simStrokePeakWatts = 0.0
            if (instantWatts > simStrokePeakWatts) simStrokePeakWatts = instantWatts
            if (simStrokePeakWatts > simHeldStrokePeakWatts) simHeldStrokePeakWatts = simStrokePeakWatts
        } else if (simWasDriving && simStrokePeakWatts > 0.0) {
            simHeldStrokePeakWatts = simStrokePeakWatts
        }
        simWasDriving = driving

        val displayWatts = (if (simHeldStrokePeakWatts > 0.0) simHeldStrokePeakWatts else baseWatts).toInt()
        if (displayWatts > simPeakWatts) simPeakWatts = displayWatts
        simWattsSum += baseWatts * dtSec
        simWattsSec += dtSec
        val avgWatts = if (simWattsSec > 0.1) (simWattsSum / simWattsSec).toInt() else displayWatts
        simCalories += ((4.0 * baseWatts + 300.0) / 3600.0) * dtSec

        val dist = prevDistance + (500.0 / split) * dtSec
        val avgSplit = if (dist >= 5.0 && elapsedSec >= 1.0) {
            (elapsedSec / (dist / 500.0)).coerceIn(60.0, 420.0)
        } else {
            split
        }
        val phase = when {
            driving && cyclePhase < 0.06 -> StrokePhase.CATCH
            driving -> StrokePhase.DRIVE
            cyclePhase < 0.44 -> StrokePhase.FINISH
            else -> StrokePhase.RECOVERY
        }

        val nowWall = System.currentTimeMillis()
        val simStrokeCount = (elapsedSec * strokesPerSec).toInt()
        com.jimyvon.rowdeck.telemetry.LiveTelemetryBus.publishHandle(
            posNorm = handleNorm,
            isDriving = driving,
            driveWatts = driveSurge.toFloat(),
            strokeCount = simStrokeCount,
            nowMs = nowWall
        )
        // Synthesize realistic front-loaded haystack force sample so Stroke IQ works in Simulator mode too
        val simForce = if (driving) {
            val u = (cyclePhase / 0.38).coerceIn(0.0, 1.0)
            val bell = sin(Math.pow(u, 0.78) * Math.PI)
            ((baseWatts * 1.45) * bell).toFloat().coerceAtLeast(0f)
        } else {
            0f
        }
        com.jimyvon.rowdeck.telemetry.LiveTelemetryBus.emitDriveForceSample(
            posNorm = handleNorm,
            force = simForce,
            driveWatts = instantWatts.toFloat(),
            isDriving = driving,
            strokeCount = simStrokeCount,
            nowMs = nowWall
        )
        return RowingMetrics(
            distanceMeters = dist,
            splitSecondsPer500m = split,
            avgSplitSecondsPer500m = avgSplit,
            watts = displayWatts,
            avgWatts = avgWatts,
            peakWatts = simPeakWatts,
            strokePeakWatts = simHeldStrokePeakWatts.toInt(),
            calories = simCalories,
            spm = spm,
            elapsedSeconds = elapsedSec,
            profileName = activeProfile,
            source = RowingMetrics.Source.SIMULATOR,
            handlePosNorm = handleNorm,
            isDriving = driving,
            driveTimeSec = driveTimeSec,
            recoveryTimeSec = recoveryTimeSec,
            driveRecoveryRatio = recoveryTimeSec / driveTimeSec,
            strokeLengthM = 1.32,
            strokePhase = phase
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
