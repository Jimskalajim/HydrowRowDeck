package com.jimyvon.rowdeck.engine

import com.jimyvon.rowdeck.data.FamilyProfile
import com.jimyvon.rowdeck.data.ProfileSex
import com.jimyvon.rowdeck.model.HeartRateState
import com.jimyvon.rowdeck.model.HrAnalyticsState
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.StrokeIqLiveState
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Real-time biomechanical stroke analysis & pro heart-rate analytics engine.
 *
 * Consumes ~120 Hz (handlePosNorm, force, driveWatts) samples during each drive to:
 *  - Reconstruct and normalize the live rowing force curve (24 bins, 0%..100% drive)
 *  - Score Precision (0..1000) from force-curve shape match, catch Rate of Force
 *    Development (RFD), drive:recovery smoothness, and stroke consistency
 *  - Score Power (0..1000) from the best 7 consecutive strokes (age/sex/weight normalized)
 *  - Score Endurance (0..1000) from the best continuous 5-minute output (with provisional
 *    estimate on shorter rows) + pace/power decoupling & form fatigue tracking
 *  - Generate plain-English coaching insights diagnosing curve flaws & pillar balance
 *  - Compute age-calibrated 5-zone HR distribution, Watts/Beat, Cardiac Drift, TRIMP,
 *    BLE RR-interval HRV (RMSSD), and Keytel HR-adjusted calories when an HR strap is linked
 */
class StrokeIqEngine {

    /** Per-stroke biomechanical summary emitted to the Calibration & Live Tuner. */
    data class StrokeCalSample(
        val catchPosM: Float,
        val engagePosM: Float,
        val releasePosM: Float,
        val finishPosM: Float,
        val engagedSpanM: Float,
        val catchSlipCm: Float,
        val peakForceN: Float,
        val peakPosPct: Int,
        val catchRfd: Int,
        val curve: FloatArray
    )

    private val lock = Any()

    // User-tunable sensor & curve calibration parameters
    @Volatile var forceEngageThresholdN: Float = 10f
    @Volatile var targetPeakPct: Int = 38
    @Volatile var useCalibratedFullSlide: Boolean = false
    @Volatile var calibratedCatchPosM: Float = Float.NaN
    @Volatile var calibratedFinishPosM: Float = Float.NaN
    @Volatile var calibratedEngagedSpanM: Float = 0f

    // Live 120 Hz sensor telemetry exposed for RowerCalibrationView
    @Volatile var latestRawPosM: Float = Float.NaN
        private set
    @Volatile var latestRawForceN: Float = 0f
        private set
    @Volatile var latestRawWatts: Float = 0f
        private set
    @Volatile var latestEngagedSpanM: Float = 0f
        private set
    @Volatile var latestCatchSlipCm: Float = 0f
        private set
    @Volatile var latestPeakForceN: Float = 0f
        private set
    @Volatile var latestEngageStartM: Float = Float.NaN
        private set
    @Volatile var latestEngageEndM: Float = Float.NaN
        private set
    @Volatile var latestDriveCatchM: Float = Float.NaN
        private set
    @Volatile var latestDriveFinishM: Float = Float.NaN
        private set
    @Volatile var onStrokeCompleted: ((StrokeCalSample) -> Unit)? = null

    // Active drive raw sample capture (~120 Hz)
    private var wasDriving = false
    private var driveHadRealForce = false
    private var driveStartCatchM = Float.NaN
    private var driveMaxFinishM = Float.NaN
    // True clutch-engaged force samples (handleForce >= forceEngageThresholdN)
    private val drivePos = FloatArray(MAX_DRIVE_SAMPLES)
    private val driveRawPos = FloatArray(MAX_DRIVE_SAMPLES)
    private val driveForce = FloatArray(MAX_DRIVE_SAMPLES)
    private var driveCount = 0
    // Fallback buffer for Simulator / older V1 firmware without separate Newton force sensor
    private val fallbackPos = FloatArray(MAX_DRIVE_SAMPLES)
    private val fallbackRawPos = FloatArray(MAX_DRIVE_SAMPLES)
    private val fallbackForce = FloatArray(MAX_DRIVE_SAMPLES)
    private var fallbackCount = 0

    // Latest & running-average normalized force curves (24 bins, 0..1)
    private var latestCurve = FloatArray(CURVE_BINS)
    private val sumCurve = DoubleArray(CURVE_BINS)
    private var avgCurve = FloatArray(CURVE_BINS)
    private var analyzedStrokes = 0

    // Per-stroke rolling biomechanics history
    private val strokePrecisions = ArrayList<Int>(256)
    private val strokePeakPositions = ArrayList<Float>(16)
    private val strokeLengths = ArrayList<Double>(16)
    private val recent7StrokeWatts = ArrayDeque<Double>(8)
    private var best7StrokeWatts = 0.0

    // Flaw occurrence counters across the session for post-row insights
    private var lateFinishCount = 0
    private var doublePeakCount = 0
    private var softCatchCount = 0
    private var rushedSlideCount = 0

    // Latest per-stroke metrics
    private var latestPeakPosPct = 0
    private var latestCatchRfd = 0
    private var latestRecoverySmooth = 0
    private var latestConsistency = 0
    private var latestStrokePrecision = 0
    private var latestLiveCue = "Row 3+ strokes for Stroke IQ"
    private var latestLiveCueColor = "#94A3B8"

    // 1-Hz active wattage history for 5-minute sliding Endurance PR & pace decoupling
    private var oneSecAccumSec = 0.0
    private val activeWattsPerSec = ArrayList<Double>(1800)
    private var rolling5MinSum = 0.0
    private var best5MinWatts = 0.0
    private var hasQualified5Min = false
    private var latestDrRatio = 0.0
    private var latestStrokeLengthM = 0.0
    private var latestAvgWatts = 0.0

    // Heart rate analytics accumulators
    private val zoneSeconds = IntArray(5)
    private var hrSum = 0L
    private var hrSamples = 0
    private var maxHrObserved = 0
    private var trimpScore = 0.0
    private var hrCalories = 0.0
    private val rrHistory = ArrayDeque<Int>(32)
    private var lastRrTimestampMs = 0L
    private var latestRmssdMs = 0.0
    private val wattsPerBeatHistory = ArrayList<Double>(1800)
    private var lastEndRowHr = 0
    private var endRowTimestampMs = 0L
    private var hrr60DropBpm = 0

    @Volatile
    var latestStrokeIq: StrokeIqLiveState = StrokeIqLiveState()
        private set

    @Volatile
    var latestHrAnalytics: HrAnalyticsState = HrAnalyticsState()
        private set

    fun resetSession() {
        synchronized(lock) {
            wasDriving = false
            driveHadRealForce = false
            driveStartCatchM = Float.NaN
            driveMaxFinishM = Float.NaN
            driveCount = 0
            fallbackCount = 0
            latestCurve = FloatArray(CURVE_BINS)
            sumCurve.fill(0.0)
            avgCurve = FloatArray(CURVE_BINS)
            analyzedStrokes = 0
            strokePrecisions.clear()
            strokePeakPositions.clear()
            strokeLengths.clear()
            recent7StrokeWatts.clear()
            best7StrokeWatts = 0.0
            lateFinishCount = 0
            doublePeakCount = 0
            softCatchCount = 0
            rushedSlideCount = 0
            latestPeakPosPct = 0
            latestCatchRfd = 0
            latestRecoverySmooth = 0
            latestConsistency = 0
            latestStrokePrecision = 0
            latestLiveCue = "Row 3+ strokes for Stroke IQ"
            latestLiveCueColor = "#94A3B8"
            oneSecAccumSec = 0.0
            activeWattsPerSec.clear()
            rolling5MinSum = 0.0
            best5MinWatts = 0.0
            hasQualified5Min = false
            latestDrRatio = 0.0
            latestStrokeLengthM = 0.0
            latestAvgWatts = 0.0
            zoneSeconds.fill(0)
            hrSum = 0L
            hrSamples = 0
            maxHrObserved = 0
            trimpScore = 0.0
            hrCalories = 0.0
            rrHistory.clear()
            lastRrTimestampMs = 0L
            latestRmssdMs = 0.0
            wattsPerBeatHistory.clear()
            lastEndRowHr = 0
            endRowTimestampMs = 0L
            hrr60DropBpm = 0
            latestStrokeIq = StrokeIqLiveState()
            latestHrAnalytics = HrAnalyticsState()
        }
    }

    /** Called at ~120 Hz from RowerSerialClient (or ~30 Hz from Simulator) on every handle sample. */
    fun onForceSample(
        posNorm: Float,
        force: Float,
        driveWatts: Float,
        isDriving: Boolean,
        @Suppress("UNUSED_PARAMETER") strokeCount: Int,
        @Suppress("UNUSED_PARAMETER") nowMs: Long,
        rawPosM: Float = Float.NaN
    ) {
        if (rawPosM.isFinite()) latestRawPosM = rawPosM
        latestRawForceN = abs(force)
        latestRawWatts = driveWatts.coerceAtLeast(0f)

        val engageThresh = forceEngageThresholdN.coerceIn(5f, 40f)
        var completedSample: StrokeCalSample? = null

        synchronized(lock) {
            if (isDriving) {
                if (!wasDriving) {
                    driveCount = 0
                    fallbackCount = 0
                    driveHadRealForce = false
                    driveStartCatchM = rawPosM
                    driveMaxFinishM = rawPosM
                }
                if (rawPosM.isFinite()) {
                    if (!driveStartCatchM.isFinite()) driveStartCatchM = rawPosM
                    if (!driveMaxFinishM.isFinite() || abs(rawPosM - driveStartCatchM) > abs(driveMaxFinishM - driveStartCatchM)) {
                        driveMaxFinishM = rawPosM
                    }
                }

                val absF = abs(force)
                if (absF >= engageThresh) {
                    // True clutch-engaged handle force (trims out the ~20-25 cm 0 N freewheel dead-zone!)
                    driveHadRealForce = true
                    if (driveCount < MAX_DRIVE_SAMPLES) {
                        drivePos[driveCount] = posNorm.coerceIn(0f, 1f)
                        driveRawPos[driveCount] = rawPosM
                        driveForce[driveCount] = absF
                        driveCount++
                    }
                } else if (!driveHadRealForce && driveWatts >= 15f && fallbackCount < MAX_DRIVE_SAMPLES) {
                    // Fallback for Simulator / V1 firmware where separate Newton force is unavailable
                    fallbackPos[fallbackCount] = posNorm.coerceIn(0f, 1f)
                    fallbackRawPos[fallbackCount] = rawPosM
                    fallbackForce[fallbackCount] = driveWatts.coerceAtLeast(0f)
                    fallbackCount++
                }
                wasDriving = true
            } else {
                if (wasDriving) {
                    if (driveCount >= 6) {
                        completedSample = analyzeCompletedDriveLocked(useFallback = false)
                    } else if (!driveHadRealForce && fallbackCount >= 6) {
                        completedSample = analyzeCompletedDriveLocked(useFallback = true)
                    }
                }
                wasDriving = false
                driveHadRealForce = false
                driveCount = 0
                fallbackCount = 0
            }
        }

        if (completedSample != null) {
            onStrokeCompleted?.invoke(completedSample!!)
        }
    }

    /**
     * Called from MainActivity uiTick to update 1-Hz Power/Endurance windows,
     * age/sex/weight-normalized scores, coaching insights, and Pro HR analytics.
     */
    fun onTick(
        metrics: RowingMetrics,
        hr: HeartRateState,
        profile: FamilyProfile,
        isRacing: Boolean,
        dtSec: Double
    ): Pair<StrokeIqLiveState, HrAnalyticsState> {
        synchronized(lock) {
            latestDrRatio = metrics.driveRecoveryRatio
            latestStrokeLengthM = metrics.strokeLengthM
            // Derive split-consistent continuous watts (2.80 * v^3) so Endurance & Efficiency stay honest!
            val splitWatts = if (metrics.metersPerSecond >= 0.5) {
                (2.80 * metrics.metersPerSecond * metrics.metersPerSecond * metrics.metersPerSecond).coerceIn(0.0, 1500.0)
            } else {
                0.0
            }
            val activeW = when {
                splitWatts >= 15.0 -> splitWatts
                metrics.watts > 0 -> metrics.watts.toDouble()
                metrics.avgWatts > 0 -> metrics.avgWatts.toDouble()
                else -> 0.0
            }
            if (activeW >= 15.0) latestAvgWatts = activeW

            // Ingest new RR-intervals for HRV (RMSSD)
            if (hr.connected && hr.rrIntervalsMs.isNotEmpty() && hr.updatedAtMs > lastRrTimestampMs) {
                lastRrTimestampMs = hr.updatedAtMs
                for (rr in hr.rrIntervalsMs) {
                    if (rrHistory.size >= 24) rrHistory.removeFirst()
                    rrHistory.addLast(rr)
                }
                latestRmssdMs = computeRmssdLocked()
            }

            // Track 1-Hz sliding windows (Endurance 5m, HR zones, TRIMP, Keytel calories, W/bpm)
            oneSecAccumSec += dtSec
            if (oneSecAccumSec >= 1.0) {
                val stepSec = oneSecAccumSec
                oneSecAccumSec = 0.0

                val rowingActive = activeW >= 15.0 || metrics.spm > 0
                if (rowingActive) {
                    activeWattsPerSec.add(activeW)
                    rolling5MinSum += activeW
                    if (activeWattsPerSec.size > 300) {
                        rolling5MinSum -= activeWattsPerSec[activeWattsPerSec.size - 301]
                    }
                    if (activeWattsPerSec.size >= 300) {
                        hasQualified5Min = true
                        val avg5m = rolling5MinSum / 300.0
                        if (avg5m > best5MinWatts) best5MinWatts = avg5m
                    }
                }

                // Heart rate analytics (active whenever BLE HR is reading BPM)
                if (hr.connected && hr.bpm in 35..235) {
                    val maxHr = profile.maxHrBpm
                    val zIdx = hr.zoneIndexForMaxHr(maxHr)
                    if (isRacing || rowingActive) {
                        if (zIdx in 1..5) {
                            zoneSeconds[zIdx - 1] += stepSec.roundToInt().coerceAtLeast(1)
                        }
                        hrSum += hr.bpm
                        hrSamples++
                        if (hr.bpm > maxHrObserved) maxHrObserved = hr.bpm

                        // Banister TRIMP increment
                        val restHr = 60.0
                        val hrReserve = ((hr.bpm - restHr) / (maxHr - restHr).coerceAtLeast(40.0)).coerceIn(0.0, 1.15)
                        val k = when (profile.sex) {
                            ProfileSex.MALE -> 1.92
                            ProfileSex.FEMALE -> 1.67
                            ProfileSex.UNSPECIFIED -> 1.80
                        }
                        trimpScore += (stepSec / 60.0) * hrReserve * 0.64 * exp(k * hrReserve)

                        // Keytel et al. HR-adjusted kcal/min (uses Age/Sex/Weight when set)
                        val kcalPerMin = computeKeytelKcalPerMin(hr.bpm, profile)
                        if (kcalPerMin > 0.0) {
                            hrCalories += kcalPerMin * (stepSec / 60.0)
                        }

                        if (activeW >= 25.0) {
                            wattsPerBeatHistory.add(activeW / hr.bpm.toDouble())
                        }
                    } else if (lastEndRowHr > 0 && endRowTimestampMs > 0L) {
                        val elapsedSinceEnd = System.currentTimeMillis() - endRowTimestampMs
                        if (elapsedSinceEnd in 5_000L..65_000L) {
                            val drop = (lastEndRowHr - hr.bpm).coerceAtLeast(0)
                            if (drop > hrr60DropBpm) hrr60DropBpm = drop
                        }
                    }
                }
            }

            // Build current StrokeIqLiveState snapshot
            val sessionPrecision = if (strokePrecisions.isNotEmpty()) {
                strokePrecisions.average().roundToInt().coerceIn(0, 1000)
            } else {
                0
            }

            val powerScore = if (best7StrokeWatts > 10.0) {
                wattsToNormalizedScore(best7StrokeWatts, isEndurance = false, profile = profile)
            } else if (activeW >= 25.0 && analyzedStrokes >= 2) {
                // Early live estimate before 7 strokes are complete
                wattsToNormalizedScore(activeW, isEndurance = false, profile = profile)
            } else {
                0
            }

            val enduranceScore = if (hasQualified5Min && best5MinWatts > 10.0) {
                wattsToNormalizedScore(best5MinWatts, isEndurance = true, profile = profile)
            } else {
                0
            }

            val provisionalEndurance = if (hasQualified5Min) {
                enduranceScore
            } else if (activeWattsPerSec.size >= 15) {
                val curAvg = activeWattsPerSec.average()
                wattsToNormalizedScore(curAvg, isEndurance = true, profile = profile)
            } else {
                0
            }

            val effEnd = if (enduranceScore > 0) enduranceScore else provisionalEndurance
            val overall = computeComposite(sessionPrecision, powerScore, effEnd)
            val formFatigue = computeFormFatigueDeltaLocked()
            val paceDecoupling = computePaceDecouplingLocked()
            val wPerKg = if (profile.weightKg > 20.0 && activeW > 0.0) activeW / profile.weightKg else 0.0

            val avgHrVal = if (hrSamples > 0) (hrSum / hrSamples).toInt() else hr.bpm
            val maxHr = profile.maxHrBpm
            val pctMax = if (hr.bpm > 0) ((hr.bpm * 100.0) / maxHr).roundToInt().coerceIn(0, 120) else 0
            val zIdx = hr.zoneIndexForMaxHr(maxHr)
            val liveWPerBeat = if (wattsPerBeatHistory.isNotEmpty()) {
                // Report true session-average W/bpm so coast-down watts at Finish never drag it to 0.13!
                wattsPerBeatHistory.average()
            } else if (hr.bpm > 0 && activeW >= 15.0) {
                activeW / hr.bpm.toDouble()
            } else {
                0.0
            }
            val cardiacDrift = computeCardiacDriftLocked()

            val hrState = HrAnalyticsState(
                connected = hr.connected,
                bpm = hr.bpm,
                maxHr = maxHr,
                pctMaxHr = pctMax,
                zoneIndex = zIdx,
                zoneLabel = hr.zoneLabelForMaxHr(maxHr),
                zoneName = zoneNameForIndex(zIdx),
                zoneColorHex = hr.zoneColorForMaxHr(maxHr),
                zoneSeconds = zoneSeconds.copyOf(),
                avgHr = avgHrVal,
                maxHrObserved = max(maxHrObserved, hr.bpm),
                wattsPerBeat = liveWPerBeat,
                cardiacDriftPct = cardiacDrift,
                trimpScore = trimpScore,
                hrvRmssdMs = latestRmssdMs,
                hrCalories = hrCalories,
                hrr60DropBpm = hrr60DropBpm
            )

            val insights = buildCoachingInsightsLocked(
                precision = sessionPrecision,
                power = powerScore,
                endurance = effEnd,
                formFatigue = formFatigue,
                paceDecoupling = paceDecoupling,
                hrAnalytics = hrState
            )

            val iqState = StrokeIqLiveState(
                overallScore = overall,
                precisionScore = sessionPrecision,
                powerScore = powerScore,
                enduranceScore = enduranceScore,
                provisionalEndurance = provisionalEndurance,
                hasQualified5Min = hasQualified5Min,
                strokeSamplesCount = analyzedStrokes,
                forceCurve = latestCurve.copyOf(),
                avgForceCurve = avgCurve.copyOf(),
                peakForcePosPct = latestPeakPosPct,
                catchRfdScore = latestCatchRfd,
                recoverySmoothnessScore = latestRecoverySmooth,
                consistencyScore = latestConsistency,
                formFatigueDelta = formFatigue,
                paceDecouplingPct = paceDecoupling,
                best7StrokeWatts = best7StrokeWatts,
                best5MinWatts = best5MinWatts,
                wattsPerKg = wPerKg,
                liveCue = latestLiveCue,
                liveCueColorHex = latestLiveCueColor,
                coachingInsights = insights
            )

            latestStrokeIq = iqState
            latestHrAnalytics = hrState
            return iqState to hrState
        }
    }

    /** Marks the end of a row so post-row 1-minute HR Recovery (HRR-60) can track the drop. */
    fun markRowEnded(currentHrBpm: Int) {
        synchronized(lock) {
            if (currentHrBpm in 50..230) {
                lastEndRowHr = currentHrBpm
                endRowTimestampMs = System.currentTimeMillis()
                hrr60DropBpm = 0
            }
        }
    }

    private fun analyzeCompletedDriveLocked(useFallback: Boolean): StrokeCalSample? {
        val count = if (useFallback) fallbackCount else driveCount
        val posArr = if (useFallback) fallbackPos else drivePos
        val rawPosArr = if (useFallback) fallbackRawPos else driveRawPos
        val forceArr = if (useFallback) fallbackForce else driveForce
        if (count < 6) return null

        // 1) Measure true clutch-engaged handle span, peak force (N), and Catch Slip (cm)
        var minP = Float.MAX_VALUE
        var maxP = -Float.MAX_VALUE
        var peakForce = 0f
        var hasRawM = true
        for (i in 0 until count) {
            val rp = rawPosArr[i]
            if (!rp.isFinite()) hasRawM = false
            val p = if (hasRawM) rp else posArr[i]
            val f = forceArr[i]
            if (p < minP) minP = p
            if (p > maxP) maxP = p
            if (f > peakForce) peakForce = f
        }
        if (peakForce < 8f) return null

        val engageStartM = if (hasRawM) rawPosArr[0] else Float.NaN
        val engageEndM = if (hasRawM) rawPosArr[count - 1] else Float.NaN
        val engagedSpanM = if (hasRawM) abs(maxP - minP) else 0f
        val catchSlipCm = if (hasRawM && driveStartCatchM.isFinite()) {
            (abs(engageStartM - driveStartCatchM) * 100f).coerceIn(0f, 65f)
        } else {
            0f
        }
        latestPeakForceN = peakForce
        latestEngagedSpanM = engagedSpanM
        latestCatchSlipCm = catchSlipCm
        latestEngageStartM = engageStartM
        latestEngageEndM = engageEndM
        latestDriveCatchM = driveStartCatchM
        latestDriveFinishM = driveMaxFinishM

        // Choose binning coordinate range: either per-stroke engaged span [minP..maxP]
        // OR the user's calibrated full slide span (so legs-only shows in front half, arms-only in back half!).
        val useFullSlideScale = useCalibratedFullSlide &&
            hasRawM &&
            calibratedCatchPosM.isFinite() &&
            calibratedFinishPosM.isFinite() &&
            calibratedEngagedSpanM >= 0.35f

        val scaleStart: Float
        val scaleSpan: Float
        if (useFullSlideScale) {
            val pullDir = if (calibratedFinishPosM >= calibratedCatchPosM) 1f else -1f
            // Anchor 0% at typical clutch engage position (catch + ~18cm) through full finish
            val typicalSlipM = (abs(calibratedFinishPosM - calibratedCatchPosM) - calibratedEngagedSpanM).coerceIn(0.08f, 0.28f)
            scaleStart = calibratedCatchPosM + pullDir * typicalSlipM
            scaleSpan = (calibratedFinishPosM - scaleStart).let { if (abs(it) < 0.35f) pullDir * 0.85f else it }
        } else {
            scaleStart = if (hasRawM && engageEndM < engageStartM) maxP else minP
            val rawSpan = maxP - minP
            scaleSpan = if (hasRawM && engageEndM < engageStartM) -rawSpan.coerceAtLeast(0.08f) else rawSpan.coerceAtLeast(0.08f)
        }

        val binSum = FloatArray(CURVE_BINS)
        val binCnt = IntArray(CURVE_BINS)

        for (i in 0 until count) {
            val coord = if (hasRawM) rawPosArr[i] else posArr[i]
            val normP = if (abs(maxP - minP) >= 0.06f) {
                ((coord - scaleStart) / scaleSpan).coerceIn(0f, 0.999f)
            } else {
                (i.toFloat() / count.toFloat()).coerceIn(0f, 0.999f)
            }
            val b = (normP * CURVE_BINS).toInt().coerceIn(0, CURVE_BINS - 1)
            binSum[b] += forceArr[i]
            binCnt[b]++
        }

        // Fill interior empty bins via linear interpolation (keep outer unreached bins at 0 in Full Slide mode!)
        val curve = FloatArray(CURVE_BINS)
        var firstFilled = -1
        var lastFilled = -1
        for (b in 0 until CURVE_BINS) {
            if (binCnt[b] > 0) {
                curve[b] = (binSum[b] / binCnt[b]) / peakForce
                if (firstFilled < 0) firstFilled = b
                lastFilled = b
            } else {
                curve[b] = -1f
            }
        }
        for (b in 0 until CURVE_BINS) {
            if (curve[b] < 0f) {
                if (useFullSlideScale && (b < firstFilled || b > lastFilled)) {
                    curve[b] = 0f
                } else {
                    var l = b - 1
                    while (l >= 0 && curve[l] < 0f) l--
                    var r = b + 1
                    while (r < CURVE_BINS && curve[r] < 0f) r++
                    curve[b] = when {
                        l >= 0 && r < CURVE_BINS -> curve[l] + (curve[r] - curve[l]) * ((b - l).toFloat() / (r - l))
                        l >= 0 -> curve[l]
                        r < CURVE_BINS -> curve[r]
                        else -> 0f
                    }
                }
            }
        }
        // Light 3-tap smoothing so sensor jitter doesn't create false dips
        val smooth = FloatArray(CURVE_BINS)
        for (b in 0 until CURVE_BINS) {
            val prev = if (b > 0) curve[b - 1] else curve[b] * 0.5f
            val next = if (b < CURVE_BINS - 1) curve[b + 1] else curve[b] * 0.5f
            smooth[b] = ((prev + 2f * curve[b] + next) / 4f).coerceIn(0f, 1f)
        }
        val maxSmooth = smooth.maxOrNull()?.coerceAtLeast(0.05f) ?: 1f
        for (b in 0 until CURVE_BINS) {
            smooth[b] = (smooth[b] / maxSmooth).coerceIn(0f, 1f)
        }

        latestCurve = smooth
        analyzedStrokes++
        for (b in 0 until CURVE_BINS) {
            sumCurve[b] = sumCurve[b] + smooth[b].toDouble()
            avgCurve[b] = (sumCurve[b] / analyzedStrokes).toFloat()
        }

        // 2) Peak force position & double-peak (mid-drive dip) detection
        var peakBin = 0
        for (b in 1 until CURVE_BINS) {
            if (smooth[b] > smooth[peakBin]) peakBin = b
        }
        latestPeakPosPct = ((peakBin + 0.5f) / CURVE_BINS * 100f).roundToInt().coerceIn(5, 95)

        var hasDoublePeak = false
        var leftPeak = 0f
        var dipAfterLeft = 1f
        var rightPeakAfterDip = 0f
        for (b in 3 until CURVE_BINS - 3) {
            val v = smooth[b]
            if (v > leftPeak && dipAfterLeft > 0.92f) {
                leftPeak = v
            } else if (leftPeak >= 0.60f && v < dipAfterLeft) {
                dipAfterLeft = v
                rightPeakAfterDip = v
            } else if (dipAfterLeft < leftPeak - 0.14f && v > rightPeakAfterDip) {
                rightPeakAfterDip = v
            }
        }
        if (leftPeak >= 0.60f && rightPeakAfterDip - dipAfterLeft >= 0.14f) {
            hasDoublePeak = true
        }

        // 3) Shape Match Score (0..1000) against user-tuned ideal curve (default 38% peak)
        val idealCurve = buildIdealCurve(targetPeakPct)
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        var absDiffSum = 0.0
        for (b in 0 until CURVE_BINS) {
            val a = smooth[b].toDouble()
            val t = idealCurve[b].toDouble()
            dot += a * t
            normA += a * a
            normB += t * t
            absDiffSum += abs(a - t)
        }
        val cosine = if (normA > 0.0 && normB > 0.0) (dot / (sqrt(normA) * sqrt(normB))).coerceIn(0.0, 1.0) else 0.0
        val mae = absDiffSum / CURVE_BINS
        val shapeRaw = ((cosine * 0.60 + (1.0 - mae * 1.45).coerceIn(0.0, 1.0) * 0.40) * 1000.0)
        val doublePeakPenalty = if (hasDoublePeak) 95.0 else 0.0
        val shapeScore = (shapeRaw - doublePeakPenalty).roundToInt().coerceIn(150, 1000)

        // 4) Recalibrated Catch Rate of Force Development (RFD) for true clutch-engaged force:
        // combines steepness of the initial engaged ramp (bins 0..3) + clutch-slip crispness (cm)
        val earlyMean = ((smooth[0] + smooth[1] + smooth[2] + smooth[3]) / 4.0)
        val rampScore = ((earlyMean / 0.72).coerceIn(0.20, 1.0) * 1000.0)
        val slipScore = if (hasRawM && catchSlipCm > 0.5f) {
            (1000.0 - ((catchSlipCm - 18.0).coerceAtLeast(0.0) * 20.0)).coerceIn(450.0, 1000.0)
        } else {
            rampScore
        }
        latestCatchRfd = (rampScore * 0.75 + slipScore * 0.25).roundToInt().coerceIn(150, 1000)

        // 5) Tail-heaviness relative to user's tuned targetPeakPct (default 38% -> late > 52%)
        val tailMean = ((smooth[16] + smooth[17] + smooth[18] + smooth[19] + smooth[20]) / 5.0)
        val latePeakCutoff = (targetPeakPct + 14).coerceIn(48, 66)
        val isLateFinish = latestPeakPosPct > latePeakCutoff || tailMean > 0.70

        // 6) Recovery smoothness (Drive:Recovery ratio ideal ~1:2.0 => ratio 1.8..2.4)
        val dr = latestDrRatio
        val isRushedSlide = dr in 0.2..1.52
        latestRecoverySmooth = when {
            dr <= 0.1 -> 720 // Neutral until D:R settles
            dr in 1.75..2.45 -> 960
            dr < 1.75 -> (960.0 - (1.75 - dr) * 480.0).roundToInt().coerceIn(250, 950)
            else -> (960.0 - (dr - 2.45) * 220.0).roundToInt().coerceIn(450, 950)
        }

        // 7) Stroke-to-stroke consistency (peak position & length variance over last 10 strokes)
        if (strokePeakPositions.size >= 10) strokePeakPositions.removeAt(0)
        strokePeakPositions.add(latestPeakPosPct.toFloat())
        if (latestStrokeLengthM in 0.5..2.2) {
            if (strokeLengths.size >= 10) strokeLengths.removeAt(0)
            strokeLengths.add(latestStrokeLengthM)
        }
        val peakStd = stdDevFloat(strokePeakPositions)
        val lenStd = stdDevDouble(strokeLengths)
        latestConsistency = if (strokePeakPositions.size >= 3) {
            val peakPen = (peakStd * 18.0).coerceAtMost(350.0)
            val lenPen = (lenStd * 1400.0).coerceAtMost(350.0)
            (980.0 - peakPen - lenPen).roundToInt().coerceIn(250, 1000)
        } else {
            760
        }

        // 8) Combine into per-stroke Precision (0..1000)
        latestStrokePrecision = (
            shapeScore * 0.45 +
                latestCatchRfd * 0.20 +
                latestRecoverySmooth * 0.20 +
                latestConsistency * 0.15
            ).roundToInt().coerceIn(150, 1000)
        strokePrecisions.add(latestStrokePrecision)

        // 9) Update flaw counters & live 1-line cue
        if (isLateFinish) lateFinishCount++
        if (hasDoublePeak) doublePeakCount++
        if (earlyMean < 0.34) softCatchCount++
        if (isRushedSlide) rushedSlideCount++

        when {
            hasDoublePeak -> {
                latestLiveCue = "Mid-drive dip • brace core legs→back"
                latestLiveCueColor = "#FB923C"
            }
            isLateFinish -> {
                latestLiveCue = "Heavy finish • drive earlier, ease layback"
                latestLiveCueColor = "#FACC15"
            }
            earlyMean < 0.34 -> {
                latestLiveCue = "Soft catch • lock lats & push heels"
                latestLiveCueColor = "#FB923C"
            }
            isRushedSlide -> {
                latestLiveCue = "Rushing slide • slow recovery to 1:2"
                latestLiveCueColor = "#FACC15"
            }
            latestStrokePrecision >= 840 -> {
                latestLiveCue = "Dialed stroke! Clean leg drive"
                latestLiveCueColor = "#4ADE80"
            }
            else -> {
                latestLiveCue = "Smooth curve • hold steady catch"
                latestLiveCueColor = "#38BDF8"
            }
        }

        // 10) Update sliding 7-consecutive-stroke peak Power window using true pace/stroke watts
        val strokeW = latestAvgWatts
        if (strokeW >= 15.0) {
            if (recent7StrokeWatts.size >= 7) recent7StrokeWatts.removeFirst()
            recent7StrokeWatts.addLast(strokeW)
            if (recent7StrokeWatts.size >= 7) {
                val avg7 = recent7StrokeWatts.average()
                if (avg7 > best7StrokeWatts) best7StrokeWatts = avg7
            }
        }

        return StrokeCalSample(
            catchPosM = if (driveStartCatchM.isFinite()) driveStartCatchM else engageStartM,
            engagePosM = engageStartM,
            releasePosM = engageEndM,
            finishPosM = if (driveMaxFinishM.isFinite()) driveMaxFinishM else engageEndM,
            engagedSpanM = engagedSpanM,
            catchSlipCm = catchSlipCm,
            peakForceN = peakForce,
            peakPosPct = latestPeakPosPct,
            catchRfd = latestCatchRfd,
            curve = smooth.copyOf()
        )
    }

    /**
     * Maps watts to a 0..1000 score adjusted by profile Age, Sex, and Weight.
     *  - ~500 = solid recreational rower
     *  - ~750 = strong club/fit rower
     *  - ~900+ = elite/competitive output
     */
    private fun wattsToNormalizedScore(
        watts: Double,
        isEndurance: Boolean,
        profile: FamilyProfile
    ): Int {
        if (watts <= 5.0) return 0
        // Base male adult reference for score=650 (strong fitness)
        var refWatts = if (isEndurance) 195.0 else 280.0

        // Sex factor (standard rowing benchmark ratio)
        refWatts *= when (profile.sex) {
            ProfileSex.MALE -> 1.00
            ProfileSex.FEMALE -> 0.74
            ProfileSex.UNSPECIFIED -> 0.88
        }

        // Age factor (peak 20..30; smooth masters adjustment above 30)
        if (profile.age in 12..95) {
            val ageFactor = when {
                profile.age < 19 -> (0.82 + (profile.age - 12) * 0.025).coerceIn(0.80, 1.0)
                profile.age <= 30 -> 1.0
                else -> (1.0 - (profile.age - 30) * 0.0065).coerceIn(0.62, 1.0)
            }
            refWatts *= ageFactor
        }

        // Weight factor (rowing allometric exponent 0.67 relative to sex baseline)
        if (profile.weightKg in 35.0..200.0) {
            val refKg = when (profile.sex) {
                ProfileSex.MALE -> 82.0
                ProfileSex.FEMALE -> 66.0
                ProfileSex.UNSPECIFIED -> 74.0
            }
            val weightFactor = (profile.weightKg / refKg).pow(0.67).coerceIn(0.76, 1.26)
            refWatts *= weightFactor
        }

        // Smooth asymptotic curve: ratio 0.5 -> ~340, 1.0 -> ~680, 1.5 -> ~870, 2.0 -> ~965
        val ratio = (watts / refWatts).coerceAtLeast(0.0)
        val score = 1000.0 * (1.0 - exp(-1.14 * ratio.pow(1.12)))
        return score.roundToInt().coerceIn(50, 1000)
    }

    private fun computeComposite(prec: Int, pow: Int, end: Int): Int {
        val parts = listOf(prec to 0.35, pow to 0.30, end to 0.35).filter { it.first > 0 }
        if (parts.isEmpty()) return 0
        val wSum = parts.sumOf { it.second }
        return (parts.sumOf { it.first * it.second } / wSum).roundToInt().coerceIn(0, 1000)
    }

    private fun computeFormFatigueDeltaLocked(): Int {
        val n = strokePrecisions.size
        if (n < 12) return 0
        val q = (n / 4).coerceAtLeast(3)
        val firstAvg = strokePrecisions.subList(0, q).average()
        val lastAvg = strokePrecisions.subList(n - q, n).average()
        return (lastAvg - firstAvg).roundToInt()
    }

    private fun computePaceDecouplingLocked(): Double {
        val n = activeWattsPerSec.size
        if (n < 60) return 0.0
        val q = (n / 4).coerceAtLeast(15)
        val firstAvg = activeWattsPerSec.subList(0, q).average()
        val lastAvg = activeWattsPerSec.subList(n - q, n).average()
        if (firstAvg < 20.0) return 0.0
        return ((firstAvg - lastAvg) / firstAvg * 100.0).coerceIn(-50.0, 50.0)
    }

    private fun computeCardiacDriftLocked(): Double {
        val n = wattsPerBeatHistory.size
        if (n < 120) return 0.0
        val half = n / 2
        val firstHalf = wattsPerBeatHistory.subList(0, half).average()
        val secondHalf = wattsPerBeatHistory.subList(half, n).average()
        if (firstHalf <= 0.1) return 0.0
        return ((firstHalf - secondHalf) / firstHalf * 100.0).coerceIn(-30.0, 40.0)
    }

    private fun computeRmssdLocked(): Double {
        if (rrHistory.size < 4) return 0.0
        var sumSq = 0.0
        var count = 0
        for (i in 1 until rrHistory.size) {
            val diff = (rrHistory[i] - rrHistory[i - 1]).toDouble()
            if (abs(diff) <= 300.0) {
                sumSq += diff * diff
                count++
            }
        }
        return if (count >= 3) sqrt(sumSq / count) else 0.0
    }

    /** Keytel et al. (2005) physiological HR calorie rate (kcal/min) using Age/Sex/Weight. */
    private fun computeKeytelKcalPerMin(bpm: Int, profile: FamilyProfile): Double {
        val age = if (profile.age in 12..95) profile.age.toDouble() else 40.0
        val kg = if (profile.weightKg in 35.0..200.0) profile.weightKg else 76.0
        val kjPerMin = when (profile.sex) {
            ProfileSex.MALE ->
                -55.0969 + (0.6309 * bpm) + (0.1988 * kg) + (0.2017 * age)
            ProfileSex.FEMALE ->
                -20.4022 + (0.4472 * bpm) - (0.1263 * kg) + (0.074 * age)
            ProfileSex.UNSPECIFIED ->
                -37.75 + (0.539 * bpm) + (0.036 * kg) + (0.138 * age)
        }
        return (kjPerMin / 4.184).coerceIn(1.5, 28.0)
    }

    private fun buildCoachingInsightsLocked(
        precision: Int,
        power: Int,
        endurance: Int,
        formFatigue: Int,
        paceDecoupling: Double,
        hrAnalytics: HrAnalyticsState
    ): List<String> {
        val tips = mutableListOf<String>()
        if (analyzedStrokes < 3) {
            tips.add("Complete a few steady strokes to generate your force-curve profile and coaching insights.")
            return tips
        }

        // 1) Primary biomechanical force-curve / rhythm insight
        val n = analyzedStrokes.toDouble()
        val lateRate = lateFinishCount / n
        val dipRate = doublePeakCount / n
        val catchRate = softCatchCount / n
        val rushRate = rushedSlideCount / n

        when {
            lateRate >= 0.35 -> tips.add(
                "Nice power! Your force peaks late (${latestPeakPosPct}% of drive) — you may be using your upper body too much at the finish. Drive earlier with your legs and lean back a little less."
            )
            dipRate >= 0.30 -> tips.add(
                "Your force curve shows a mid-drive dip between legs and body. Keep a firm core plank at the catch before opening your back."
            )
            catchRate >= 0.35 -> tips.add(
                "Catch connection is slightly soft (RFD ${latestCatchRfd}/1000). Lock in your lats and push through your heels the instant you reverse at the front."
            )
            rushRate >= 0.35 -> tips.add(
                "You're rushing the recovery slide. Let hands, body, and legs flow back smoothly toward a relaxed 1:2 drive-to-recovery ratio."
            )
            precision >= 820 -> tips.add(
                "Clean, smooth force curve (${precision}/1000 Precision)! Strong front-loaded leg drive and disciplined finish."
            )
            else -> tips.add(
                "Solid stroke profile (${precision}/1000 Precision). Focus on hitting the same catch and finish length every stroke to climb above 850."
            )
        }

        // 2) Cross-pillar diagnosis or fatigue check
        when {
            formFatigue <= -70 -> tips.add(
                "Form fatigue alert: Precision dropped ${abs(formFatigue)} pts late in the row. Hold posture and finish length when fatigue builds."
            )
            paceDecoupling >= 10.0 -> tips.add(
                "Power faded ${"%.0f".format(paceDecoupling)}% from start to finish — try a slightly calmer first quarter for a negative split."
            )
            power > 0 && precision > 0 && power - precision >= 130 -> tips.add(
                "High Power ($power) vs. Precision ($precision): you're muscling the handle. Smoothing your legs→core→arms sequence will unlock faster splits with less effort."
            )
            precision > 0 && power > 0 && precision - power >= 130 -> tips.add(
                "Great technique ($precision Precision)! Your form is ready for heavier leg-drive bursts to push Power ($power) higher."
            )
            power > 0 && endurance > 0 && power - endurance >= 140 -> tips.add(
                "Explosive 7-stroke Power ($power) leads Endurance ($endurance) — steady Zone 2–3 rows will raise your 5-minute ceiling."
            )
        }

        // 3) Heart-rate insight when BLE HR is active
        if (hrAnalytics.connected && hrAnalytics.totalZoneSeconds >= 20) {
            val domIdx = hrAnalytics.zoneSeconds.indices.maxByOrNull { hrAnalytics.zoneSeconds[it] } ?: 1
            val domPct = (hrAnalytics.zoneSeconds[domIdx] * 100.0 / hrAnalytics.totalZoneSeconds).roundToInt()
            val wpbStr = if (hrAnalytics.wattsPerBeat > 0.1) " • Efficiency ${"%.2f".format(hrAnalytics.wattsPerBeat)} W/bpm" else ""
            if (hrAnalytics.cardiacDriftPct >= 7.0) {
                tips.add("Cardiac drift of +${"%.1f".format(hrAnalytics.cardiacDriftPct)}% detected$wpbStr — hydrate and build steady aerobic base in Z2.")
            } else {
                tips.add("Spent $domPct% in Z${domIdx + 1} (${zoneNameForIndex(domIdx + 1)})$wpbStr • Load ${"%.0f".format(hrAnalytics.trimpScore)} TRIMP.")
            }
        }

        return tips.take(3)
    }

    private fun stdDevFloat(values: List<Float>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        var sumSq = 0.0
        for (v in values) {
            val d = v - mean
            sumSq += d * d
        }
        return sqrt(sumSq / values.size)
    }

    private fun stdDevDouble(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        var sumSq = 0.0
        for (v in values) {
            val d = v - mean
            sumSq += d * d
        }
        return sqrt(sumSq / values.size)
    }

    private fun zoneNameForIndex(zIdx: Int): String = when (zIdx) {
        1 -> "Recovery"
        2 -> "Aerobic"
        3 -> "Tempo"
        4 -> "Threshold"
        5 -> "Peak"
        else -> ""
    }

    companion object {
        const val CURVE_BINS = 24
        private const val MAX_DRIVE_SAMPLES = 256

        /**
         * Ideal biomechanical rowing force curve (24 bins across 0% catch -> 100% finish):
         * rapid leg engagement at the catch, smooth front-loaded peak at ~38%,
         * broad core transfer shoulder, and clean tapered arm finish.
         */
        val IDEAL_CURVE = buildIdealCurve(38)

        /**
         * Generates a smooth asymmetric rowing haystack curve peaking at [targetPeakPct]% (28..50).
         */
        fun buildIdealCurve(targetPeakPct: Int): FloatArray {
            val peakX = (targetPeakPct.coerceIn(28, 50) / 100.0)
            val out = FloatArray(CURVE_BINS)
            var maxVal = 0.001
            for (b in 0 until CURVE_BINS) {
                val x = (b + 0.5) / CURVE_BINS.toDouble()
                val v = if (x <= peakX) {
                    val u = (x / peakX).coerceIn(0.0, 1.0)
                    // Fast crisp catch ramp (sin^0.78)
                    Math.sin(u * Math.PI * 0.5).pow(0.78)
                } else {
                    val u = ((x - peakX) / (1.0 - peakX)).coerceIn(0.0, 1.0)
                    // Broad core transfer shoulder tapering smoothly to finish
                    Math.cos(u * Math.PI * 0.5).pow(1.15)
                }
                out[b] = v.toFloat()
                if (v > maxVal) maxVal = v
            }
            for (b in 0 until CURVE_BINS) {
                out[b] = (out[b] / maxVal).toFloat().coerceIn(0.02f, 1f)
            }
            return out
        }
    }
}
