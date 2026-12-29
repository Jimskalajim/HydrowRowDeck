package com.jimyvon.hydrowrowdeck.model

/**
 * Single timed segment inside a Circuit / Interval workout.
 */
data class IntervalPhase(
    val label: String,
    val durationSeconds: Int,
    val targetMinSpm: Int,
    val targetMaxSpm: Int,
    val zoneColorHex: String,
    val cue: String,
    val targetDrag: Int = 104
) {
    val targetSpmText: String
        get() = if (targetMinSpm == targetMaxSpm) "$targetMinSpm s/m" else "$targetMinSpm-$targetMaxSpm s/m"
}

/**
 * User-selectable drag intensity profile for Circuit & Interval workouts.
 */
enum class CircuitIntensity(val label: String, val badge: String) {
    LIGHT("Light", "LIGHT"),
    MEDIUM("Medium", "MED"),
    HEAVY("Heavy", "HEAVY");

    fun resolveDrag(baseDrag: Int): Int {
        val d = when (this) {
            LIGHT -> when {
                baseDrag <= 95 -> (baseDrag - 15).coerceAtLeast(55)
                baseDrag <= 110 -> baseDrag - 10
                else -> (baseDrag - 20).coerceAtLeast(105)
            }
            MEDIUM -> when {
                baseDrag <= 104 -> baseDrag
                else -> 104 + ((baseDrag - 104) * 2.0).toInt()
            }
            HEAVY -> when {
                baseDrag <= 95 -> baseDrag
                baseDrag <= 110 -> baseDrag + 25
                else -> 104 + ((baseDrag - 104) * 4.2).toInt()
            }
        }
        return d.coerceIn(50, 300)
    }
}

/**
 * Structured multi-phase Circuit / Interval workout preset with automatic
 * per-phase Hydrow electromagnetic drag targets.
 */
data class IntervalWorkout(
    val id: String,
    val name: String,
    val subtitle: String,
    val phases: List<IntervalPhase>,
    val videoId: String? = null,
    val videoStartSec: Int = 0
) {
    val hasVideo: Boolean
        get() = !videoId.isNullOrBlank()
    val totalSeconds: Int
        get() = phases.sumOf { it.durationSeconds }

    val totalMinutesLabel: String
        get() = "${totalSeconds / 60} min"

    fun evaluate(elapsedSeconds: Double, intensity: CircuitIntensity = CircuitIntensity.MEDIUM): IntervalLiveState {
        val elapsed = elapsedSeconds.coerceAtLeast(0.0)
        var cursor = 0.0
        for (i in phases.indices) {
            val p = phases[i]
            val end = cursor + p.durationSeconds
            if (elapsed < end || i == phases.lastIndex) {
                val intoPhase = (elapsed - cursor).coerceIn(0.0, p.durationSeconds.toDouble())
                val rem = (p.durationSeconds - intoPhase).coerceAtLeast(0.0)
                val progress = if (p.durationSeconds > 0) (intoPhase / p.durationSeconds).toFloat().coerceIn(0f, 1f) else 1f
                val next = phases.getOrNull(i + 1)
                val complete = elapsed >= totalSeconds.toDouble()
                val resolvedDrag = intensity.resolveDrag(p.targetDrag)
                return IntervalLiveState(
                    workoutName = name,
                    phaseIndex = i,
                    totalPhases = phases.size,
                    phaseLabel = p.label,
                    cue = p.cue,
                    targetMinSpm = p.targetMinSpm,
                    targetMaxSpm = p.targetMaxSpm,
                    targetDrag = resolvedDrag,
                    zoneColorHex = p.zoneColorHex,
                    phaseRemainingSec = rem,
                    phaseProgress = progress,
                    nextPhaseLabel = next?.let { "${it.label} (D${intensity.resolveDrag(it.targetDrag)})" } ?: "FINISH",
                    isComplete = complete
                )
            }
            cursor = end
        }
        val last = phases.last()
        return IntervalLiveState(
            workoutName = name,
            phaseIndex = phases.lastIndex,
            totalPhases = phases.size,
            phaseLabel = last.label,
            cue = last.cue,
            targetMinSpm = last.targetMinSpm,
            targetMaxSpm = last.targetMaxSpm,
            targetDrag = intensity.resolveDrag(last.targetDrag),
            zoneColorHex = last.zoneColorHex,
            phaseRemainingSec = 0.0,
            phaseProgress = 1f,
            nextPhaseLabel = "FINISH",
            isComplete = true
        )
    }

    companion object {
        val PRESETS: List<IntervalWorkout> = listOf(
            // 1) HIIT Sprints (12 min)
            IntervalWorkout(
                id = "hiit_sprints",
                name = "HIIT Sprints",
                subtitle = "12 min • 6x (45s Sprint D135 / 60s Recover D85)",
                phases = buildList {
                    add(IntervalPhase("WARMUP", 120, 18, 20, "#38BDF8", "Loose & smooth — build rhythm", targetDrag = 95))
                    for (round in 1..6) {
                        add(IntervalPhase("SPRINT $round/6", 45, 28, 32, "#F97316", "Drive hard through the legs!", targetDrag = 135))
                        add(IntervalPhase("RECOVER $round/6", 60, 18, 20, "#22C55E", "Breathe deep — long easy strokes", targetDrag = 85))
                    }
                    add(IntervalPhase("COOLDOWN", 90, 16, 18, "#60A5FA", "Paddle easy and bring heart rate down", targetDrag = 85))
                }
            ),
            // 2) Pyramid Power (14 min)
            IntervalWorkout(
                id = "pyramid_power",
                name = "Pyramid Power",
                subtitle = "14 min • 1-2-3-2-1 Ladder (D108 -> D145 -> D104)",
                phases = listOf(
                    IntervalPhase("WARMUP", 120, 18, 20, "#38BDF8", "Settle into clean technique", targetDrag = 95),
                    IntervalPhase("CLIMB 1", 60, 22, 24, "#10B981", "Steady tempo — strong catch", targetDrag = 108),
                    IntervalPhase("CLIMB 2", 120, 25, 27, "#F59E0B", "Lift the rate, hold split low", targetDrag = 125),
                    IntervalPhase("PEAK 3 MIN", 180, 28, 30, "#EF4444", "Summit push — stay connected!", targetDrag = 145),
                    IntervalPhase("DESCEND 2", 120, 25, 27, "#F59E0B", "Controlled power on the way down", targetDrag = 120),
                    IntervalPhase("DESCEND 1", 60, 22, 24, "#10B981", "Long, crisp finishes", targetDrag = 104),
                    IntervalPhase("COOLDOWN", 180, 16, 18, "#60A5FA", "Easy paddle to finish", targetDrag = 85)
                )
            ),
            // 3) Tabata Blast (8 min)
            IntervalWorkout(
                id = "tabata_blast",
                name = "Tabata Blast",
                subtitle = "8 min • 8x (20s All-Out D140 / 10s Float D80)",
                phases = buildList {
                    add(IntervalPhase("WARMUP", 120, 18, 20, "#38BDF8", "Prep legs & lats for bursts", targetDrag = 95))
                    for (round in 1..8) {
                        add(IntervalPhase("ALL OUT $round/8", 20, 30, 34, "#EC4899", "Max power — explosive drive!", targetDrag = 140))
                        add(IntervalPhase("FLOAT $round/8", 10, 16, 20, "#22C55E", "Quick breath — stay moving", targetDrag = 80))
                    }
                    add(IntervalPhase("COOLDOWN", 120, 16, 18, "#60A5FA", "Smooth recovery paddle", targetDrag = 85))
                }
            ),
            // 4) Steady Build (15 min)
            IntervalWorkout(
                id = "steady_build",
                name = "Steady Build",
                subtitle = "15 min • Base D104 -> Tempo D118 -> Push D135",
                phases = listOf(
                    IntervalPhase("BASE PACE", 300, 18, 20, "#38BDF8", "Aerobic groove — crisp catch", targetDrag = 104),
                    IntervalPhase("TEMPO", 300, 22, 25, "#F59E0B", "Drop split 5s — stay relaxed", targetDrag = 118),
                    IntervalPhase("FINAL PUSH", 180, 26, 30, "#F97316", "Empty the tank to the line!", targetDrag = 135),
                    IntervalPhase("COOLDOWN", 120, 16, 18, "#60A5FA", "Easy strokes to finish", targetDrag = 90)
                )
            ),
            // 5) Techno HIIT 45/15 (20 min — syncs 1:1 with 20-min 45/15 EDM/Techno timer mixes)
            IntervalWorkout(
                id = "techno_hiit_45_15",
                name = "Techno HIIT 45/15",
                subtitle = "20 min • 20x (45s Push D135 / 15s Drop D80) — Beat Sync",
                phases = buildList {
                    for (round in 1..20) {
                        add(IntervalPhase("DROP $round/20", 45, 26, 30, "#A855F7", "Lock onto the beat — heavy drive!", targetDrag = 135))
                        add(IntervalPhase("BREATHE $round/20", 15, 16, 20, "#22C55E", "Light spin — reset for next drop", targetDrag = 80))
                    }
                }
            ),
            // 6) RowBeats 20/40 HIIT — Video-Synced to RowAlong (3pFkxhHcUX4)
            // Video chapters: 02:01 Warmup (4m) -> 06:01 RowBeats 20/40 (27m) -> 33:01 Cooldown
            IntervalWorkout(
                id = "rowbeats_20_40",
                name = "RowBeats 20/40 (Video)",
                subtitle = "33 min • Video-Synced 27x (20s Blast / 40s Cruise) + Auto-Drag",
                videoId = "3pFkxhHcUX4",
                videoStartSec = 121,
                phases = buildList {
                    add(IntervalPhase("WARMUP", 240, 18, 20, "#38BDF8", "RowAlong warmup — find the house beat", targetDrag = 95))
                    for (round in 1..27) {
                        add(IntervalPhase("BLAST $round/27", 20, 30, 34, "#EC4899", "20s explosive sprint — drive hard!", targetDrag = 145))
                        add(IntervalPhase("CRUISE $round/27", 40, 18, 20, "#22C55E", "40s smooth recovery — breathe deep", targetDrag = 85))
                    }
                    add(IntervalPhase("COOLDOWN", 160, 16, 18, "#60A5FA", "Easy paddle as the beat fades", targetDrag = 85))
                }
            ),
            // 7) RowBeats Cardio Onslaught — Video-Synced to RowAlong (RcHbMRxC0KI)
            // Video chapters: 01:52 Warmup (~6m10s) -> 08:02 RowBeats #4 (15m) -> 23:02 Cooldown
            IntervalWorkout(
                id = "rowbeats_onslaught_20",
                name = "RowBeats Onslaught (Video)",
                subtitle = "23 min • Video-Synced 5m Warmup + 15m Beat Intervals + Auto-Drag",
                videoId = "RcHbMRxC0KI",
                videoStartSec = 112,
                phases = buildList {
                    add(IntervalPhase("WARMUP", 370, 18, 20, "#38BDF8", "Warmup — lock into the beat", targetDrag = 95))
                    for (round in 1..15) {
                        add(IntervalPhase("PUSH $round/15", 40, 26, 30, "#F97316", "40s beat push — strong leg drive!", targetDrag = 138))
                        add(IntervalPhase("GLIDE $round/15", 20, 18, 20, "#22C55E", "20s active recovery — stay loose", targetDrag = 85))
                    }
                    add(IntervalPhase("COOLDOWN", 145, 16, 18, "#60A5FA", "Smooth cooldown strokes", targetDrag = 85))
                }
            ),
            // 8) Tech House 60/20 — Video-Synced to Hypnose SMB House Timer (vAU5W605QuE)
            // 15 rounds of 60s Drive / 20s Float (20 min total)
            IntervalWorkout(
                id = "tech_house_60_20",
                name = "Tech House 60/20 (Video)",
                subtitle = "20 min • Video-Synced 15x (60s Drive / 20s Float) + Auto-Drag",
                videoId = "vAU5W605QuE",
                videoStartSec = 0,
                phases = buildList {
                    for (round in 1..15) {
                        add(IntervalPhase("DRIVE $round/15", 60, 24, 28, "#A855F7", "60s sustained house-beat drive!", targetDrag = 135))
                        add(IntervalPhase("FLOAT $round/15", 20, 16, 20, "#22C55E", "20s light spin — reset for next drop", targetDrag = 80))
                    }
                }
            )
        )
    }
}

/**
 * Live snapshot of the active interval phase shared with MainActivity & MediaGhostOverlayService.
 */
data class IntervalLiveState(
    val workoutName: String,
    val phaseIndex: Int,
    val totalPhases: Int,
    val phaseLabel: String,
    val cue: String,
    val targetMinSpm: Int,
    val targetMaxSpm: Int,
    val targetDrag: Int,
    val zoneColorHex: String,
    val phaseRemainingSec: Double,
    val phaseProgress: Float,
    val nextPhaseLabel: String,
    val isComplete: Boolean
) {
    val targetSpmText: String
        get() = if (targetMinSpm == targetMaxSpm) "$targetMinSpm s/m" else "$targetMinSpm-$targetMaxSpm s/m"

    fun cadenceFeedback(currentSpm: Int): Pair<String, String> {
        if (currentSpm <= 0) return "ROW TO START" to "#94A3B8"
        return when {
            currentSpm < targetMinSpm -> "FASTER ↑" to "#FBBF24"
            currentSpm > targetMaxSpm -> "EASE ↓" to "#38BDF8"
            else -> "✓ ON TARGET" to "#4ADE80"
        }
    }
}
