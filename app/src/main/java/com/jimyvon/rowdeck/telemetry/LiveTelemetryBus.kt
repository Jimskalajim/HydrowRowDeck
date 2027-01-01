package com.jimyvon.rowdeck.telemetry

import com.jimyvon.rowdeck.model.GhostState
import com.jimyvon.rowdeck.model.HeartRateState
import com.jimyvon.rowdeck.model.HrAnalyticsState
import com.jimyvon.rowdeck.model.IntervalLiveState
import com.jimyvon.rowdeck.model.LiveAwardBanner
import com.jimyvon.rowdeck.model.RollingIndexSummary
import com.jimyvon.rowdeck.model.RowGoal
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.SerialDiagnostics
import com.jimyvon.rowdeck.model.StrokeIqLiveState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Shared in-process bus carrying live serial metrics, computed GhostState,
 * active goal, active interval state, heart rate state, and mid-row award banners
 * between MainActivity and MediaGhostOverlayService.
 */
object LiveTelemetryBus {
    private val _liveMetrics = MutableStateFlow(RowingMetrics())
    val liveMetrics: StateFlow<RowingMetrics> = _liveMetrics.asStateFlow()

    private val _ghostState = MutableStateFlow(GhostState())
    val ghostState: StateFlow<GhostState> = _ghostState.asStateFlow()

    private val _activeGoal = MutableStateFlow(RowGoal.DEFAULT)
    val activeGoal: StateFlow<RowGoal> = _activeGoal.asStateFlow()

    private val _intervalState = MutableStateFlow<IntervalLiveState?>(null)
    val intervalState: StateFlow<IntervalLiveState?> = _intervalState.asStateFlow()

    private val _latestBanner = MutableStateFlow<LiveAwardBanner?>(null)
    val latestBanner: StateFlow<LiveAwardBanner?> = _latestBanner.asStateFlow()

    private val _serviceConnected = MutableStateFlow(false)
    val serviceConnected: StateFlow<Boolean> = _serviceConnected.asStateFlow()

    private val _circuitSyncTrigger = MutableStateFlow(0L)
    val circuitSyncTrigger: StateFlow<Long> = _circuitSyncTrigger.asStateFlow()

    private val _heartRate = MutableStateFlow(HeartRateState())
    val heartRate: StateFlow<HeartRateState> = _heartRate.asStateFlow()

    private val _diagnostics = MutableStateFlow(SerialDiagnostics())
    val diagnostics: StateFlow<SerialDiagnostics> = _diagnostics.asStateFlow()

    private val _strokeIq = MutableStateFlow(StrokeIqLiveState())
    val strokeIq: StateFlow<StrokeIqLiveState> = _strokeIq.asStateFlow()

    private val _hrAnalytics = MutableStateFlow(HrAnalyticsState())
    val hrAnalytics: StateFlow<HrAnalyticsState> = _hrAnalytics.asStateFlow()

    private val _rollingIndex = MutableStateFlow(RollingIndexSummary())
    val rollingIndex: StateFlow<RollingIndexSummary> = _rollingIndex.asStateFlow()

    private val _waitingForFirstPull = MutableStateFlow(false)
    val waitingForFirstPull: StateFlow<Boolean> = _waitingForFirstPull.asStateFlow()

    /** Direct high-rate (~120 Hz) drive force-curve hook for StrokeIqEngine. */
    @Volatile
    var onDriveForceSample: ((posNorm: Float, force: Float, driveWatts: Float, isDriving: Boolean, strokeCount: Int, nowMs: Long, rawPosM: Float) -> Unit)? = null

    fun emitDriveForceSample(
        posNorm: Float,
        force: Float,
        driveWatts: Float,
        isDriving: Boolean,
        strokeCount: Int,
        nowMs: Long,
        rawPosM: Float = Float.NaN
    ) {
        onDriveForceSample?.invoke(posNorm.coerceIn(0f, 1f), force, driveWatts.coerceAtLeast(0f), isDriving, strokeCount, nowMs, rawPosM)
    }

    // High-frequency (~60 Hz) zero-allocation handle telemetry for 1:1 oar & thruster sync
    @Volatile var handlePosNorm: Float = 0f
        private set
    @Volatile var handleIsDriving: Boolean = false
        private set
    @Volatile var handleDriveWatts: Float = 0f
        private set
    @Volatile var handleStrokeCount: Int = 0
        private set
    @Volatile var handleUpdatedAtMs: Long = 0L
        private set

    fun publishHandle(posNorm: Float, isDriving: Boolean, driveWatts: Float, strokeCount: Int, nowMs: Long) {
        handlePosNorm = posNorm.coerceIn(0f, 1f)
        handleIsDriving = isDriving
        handleDriveWatts = driveWatts.coerceAtLeast(0f)
        handleStrokeCount = strokeCount
        handleUpdatedAtMs = nowMs
    }

    fun publish(metrics: RowingMetrics) {
        _liveMetrics.value = metrics
    }

    fun publishGhostState(state: GhostState) {
        _ghostState.value = state
    }

    fun setActiveGoal(goal: RowGoal) {
        _activeGoal.value = goal
    }

    fun publishIntervalState(state: IntervalLiveState?) {
        _intervalState.value = state
    }

    fun publishBanner(banner: LiveAwardBanner) {
        _latestBanner.value = banner
    }

    fun setServiceConnected(connected: Boolean) {
        _serviceConnected.value = connected
    }

    fun triggerCircuitSync() {
        _circuitSyncTrigger.value = System.currentTimeMillis()
    }

    fun publishHeartRate(state: HeartRateState) {
        _heartRate.value = state
    }

    fun publishDiagnostics(state: SerialDiagnostics) {
        _diagnostics.value = state
    }

    fun publishStrokeIq(state: StrokeIqLiveState) {
        _strokeIq.value = state
    }

    fun publishHrAnalytics(state: HrAnalyticsState) {
        _hrAnalytics.value = state
    }

    fun publishRollingIndex(state: RollingIndexSummary) {
        _rollingIndex.value = state
    }

    fun setWaitingForFirstPull(waiting: Boolean) {
        _waitingForFirstPull.value = waiting
    }
}
