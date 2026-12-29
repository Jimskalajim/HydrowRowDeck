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
    val phases: List<IntervalPhase>
) {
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
            // 6) RowBeats 20/40 Sprints (20 min — explosive power bursts on the beat)
            IntervalWorkout(
                id = "rowbeats_20_40",
                name = "RowBeats 20/40",
                subtitle = "20 min • 15x (20s Blast D145 / 40s Cruise D85)",
                phases = buildList {
                    add(IntervalPhase("WARMUP", 180, 18, 20, "#38BDF8", "Find the 128 BPM groove (1 stroke / 6 beats)", targetDrag = 95))
                    for (round in 1..15) {
                        add(IntervalPhase("BLAST $round/15", 20, 30, 34, "#EC4899", "1 stroke / 4 beats — explosive power!", targetDrag = 145))
                        add(IntervalPhase("CRUISE $round/15", 40, 18, 20, "#22C55E", "Smooth glide — shake out the legs", targetDrag = 85))
                    }
                    add(IntervalPhase("COOLDOWN", 120, 16, 18, "#60A5FA", "Easy paddle as the beat fades", targetDrag = 85))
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
