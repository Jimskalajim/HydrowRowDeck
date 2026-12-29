package com.jimyvon.hydrowrowdeck.telemetry

import com.jimyvon.hydrowrowdeck.model.GhostState
import com.jimyvon.hydrowrowdeck.model.HeartRateState
import com.jimyvon.hydrowrowdeck.model.IntervalLiveState
import com.jimyvon.hydrowrowdeck.model.LiveAwardBanner
import com.jimyvon.hydrowrowdeck.model.RowGoal
import com.jimyvon.hydrowrowdeck.model.RowingMetrics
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
}
