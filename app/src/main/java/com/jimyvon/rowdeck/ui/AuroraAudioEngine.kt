package com.jimyvon.rowdeck.ui

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Native procedural 432 Hz adaptive music & SFX engine for Aurora Chase.
 *
 * Three completely distinct musical moods with smooth crossfades:
 *  1. STAGE_TRANQUIL: Lush, non-repetitive 4-chord ambient progressions per biome +
 *     sparse generative felt-piano/harp phrases with natural quiet pauses and a
 *     dreamy 400ms echo tail (plus subtle proximity tension only if chaser creeps close).
 *  2. BOSS_BATTLE: High-energy HIIT chase score with driving minor synth bassline,
 *     synthesized low taiko/kick pulse, and dramatic soaring tension leads.
 *  3. VICTORY_GLIDE: Radiant major-9th recovery shimmer with gentle echoed harp chimes
 *     during the 12-second active HIIT recovery breather.
 *
 * Streams 22.05 kHz 16-bit PCM on one background thread with zero per-buffer allocations.
 */
class AuroraAudioEngine {

    enum class MusicMode {
        STAGE_TRANQUIL,
        BOSS_BATTLE,
        VICTORY_GLIDE,
        PAUSED_CAUGHT
    }

    enum class Sfx {
        OAR_CATCH,
        OAR_FINISH,
        DIAMOND,
        PRISM_DIAMOND,
        POWERUP_READY,
        FLARE,
        SURGE,
        SHIELD_UP,
        SHIELD_BLOCK,
        ARC_BOLT,
        PURSUER_HIT,
        HOP,
        LAND_SPLASH,
        EVOLVE,
        WARNING_SURGE,
        BOSS_ENTER,
        BOSS_HIT,
        BOSS_DEFEATED,
        WAVE_ATTACK,
        DAMAGE,
        GAME_OVER
    }

    @Volatile var muted: Boolean = false
    @Volatile private var running = false
    @Volatile private var active = false

    // Live gameplay parameters polled smoothly by the audio thread
    @Volatile var musicMode: MusicMode = MusicMode.STAGE_TRANQUIL
    @Volatile var biomeIndex: Int = 0         // 0=Harbor, 1=Polar, 2=Eclipse, 3=Dawn
    @Volatile var levelNumber: Int = 1        // 1, 2, 3... scales Boss BPM slightly
    @Volatile var flowMultiplier: Int = 1     // 1..5
    @Volatile var rowingIntensity: Float = 0f // 0..1 based on watts
    @Volatile var threatProximity: Float = 0f // 0=safe lead, 1=chaser right on tail
    @Volatile var surgeWarning: Boolean = false

    private var audioThread: Thread? = null

    private class Voice {
        @Volatile var active = false
        var type = 0 // 0=dualTone, 1=sweep, 2=filteredNoise
        var phase = 0.0
        var phase2 = 0.0
        var freqStart = 432.0
        var freqEnd = 432.0
        var age = 0f
        var duration = 0.4f
        var attack = 0.01f
        var gain = 0.3f
        var filterState = 0f
        var filterAlpha = 0.15f
    }

    private val voices = Array(18) { Voice() }
    private var voiceCursor = 0
    private val voiceLock = Any()

    // 432 Hz tuned harmonic scale (D-minor / F-major / Bb-major compatible notes)
    // Indices:
    //  0:A2(108)  1:Bb2(114.4) 2:C3(128.4) 3:D3(144.2) 4:E3(161.8) 5:F3(171.4) 6:G3(192.4)
    //  7:A3(216)  8:Bb3(228.8) 9:C4(256.9) 10:D4(288.3) 11:E4(323.6) 12:F4(342.9) 13:G4(384.9)
    // 14:A4(432) 15:C5(513.7) 16:D5(576.7) 17:E5(647.3) 18:F5(685.8) 19:G5(769.7) 20:A5(864)
    private val notes432 = doubleArrayOf(
        108.00, 114.42, 128.43, 144.16, 161.82, 171.44, 192.43,
        216.00, 228.84, 256.87, 288.33, 323.63, 342.88, 384.87,
        432.00, 513.74, 576.65, 647.27, 685.76, 769.74, 864.00
    )

    // 4-chord tranquil ambient progressions per biome (each chord = [bass, pad1, pad2, pad3])
    // Cycles slowly every ~9.5 seconds so stage music breathes and never feels static!
    private val biomeProgressions = arrayOf(
        // 0: Harbor Lights — Dm9 -> Bbmaj7 -> Fmaj9 -> C6/9
        arrayOf(
            intArrayOf(3, 7, 10, 12),
            intArrayOf(1, 5, 10, 14),
            intArrayOf(5, 9, 12, 14),
            intArrayOf(2, 6, 11, 13)
        ),
        // 1: Polar Sound — Fmaj9 -> Am7 -> Dm9 -> Csus2
        arrayOf(
            intArrayOf(5, 9, 12, 16),
            intArrayOf(0, 7, 11, 15),
            intArrayOf(3, 7, 10, 14),
            intArrayOf(2, 6, 10, 15)
        ),
        // 2: Astral Eclipse — Dm9 -> Gm7 -> Bbmaj7 -> Asus4
        arrayOf(
            intArrayOf(3, 7, 10, 14),
            intArrayOf(6, 8, 10, 13),
            intArrayOf(1, 5, 10, 12),
            intArrayOf(0, 7, 10, 14)
        ),
        // 3: Golden Dawn — Fmaj7 -> Cmaj9 -> Dm9 -> Bbmaj7
        arrayOf(
            intArrayOf(5, 9, 14, 16),
            intArrayOf(2, 6, 11, 15),
            intArrayOf(3, 7, 12, 14),
            intArrayOf(1, 5, 10, 14)
        )
    )

    // Pentatonic melody pool for sparse tranquil felt-piano / glass-harp phrases
    private val tranquilMelodyPool = intArrayOf(10, 12, 13, 14, 15, 16, 18, 19, 20)

    // Driving heroic minor bass ostinato for Boss Showdowns (16 eighth-note steps)
    private val bossBassPattern = intArrayOf(
        3, 3, 7, 3, 5, 3, 6, 5,
        1, 1, 5, 1, 2, 2, 6, 4
    )
    // Dramatic Boss lead counter-melody notes
    private val bossLeadPattern = intArrayOf(
        10, 12, 14, 12, 13, 12, 10, 9,
        8, 10, 12, 10, 11, 13, 14, 16
    )

    fun start() {
        active = true
        if (running) return
        running = true
        audioThread = Thread({ renderLoop() }, "AuroraAudio").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
    }

    fun pause() {
        active = false
    }

    fun resume() {
        if (!running) {
            start()
        } else {
            active = true
        }
    }

    fun release() {
        active = false
        running = false
        audioThread?.interrupt()
        audioThread = null
    }

    fun play(sfx: Sfx, flowLevel: Int = flowMultiplier) {
        if (muted || !active) return
        val fIdx = (flowLevel - 1).coerceIn(0, 4)
        when (sfx) {
            Sfx.OAR_CATCH -> {
                triggerNoise(duration = 0.22f, gain = 0.21f, alpha = 0.14f, attack = 0.015f)
                triggerSweep(160.0, 92.0, duration = 0.14f, gain = 0.13f, attack = 0.008f)
            }
            Sfx.OAR_FINISH -> {
                triggerNoise(duration = 0.16f, gain = 0.14f, alpha = 0.24f, attack = 0.01f)
            }
            Sfx.DIAMOND -> {
                val baseFreq = notes432[(14 + fIdx).coerceAtMost(notes432.lastIndex)]
                triggerTone(baseFreq, baseFreq * 1.5, duration = 0.42f, gain = 0.24f, attack = 0.006f)
            }
            Sfx.PRISM_DIAMOND -> {
                triggerTone(576.65, 864.00, duration = 0.58f, gain = 0.26f, attack = 0.008f)
                triggerSweep(432.0, 864.0, duration = 0.34f, gain = 0.17f, attack = 0.01f)
            }
            Sfx.POWERUP_READY -> {
                triggerTone(432.0, 685.76, duration = 0.48f, gain = 0.24f, attack = 0.01f)
                triggerSweep(513.74, 864.0, duration = 0.30f, gain = 0.17f, attack = 0.02f)
            }
            Sfx.FLARE -> {
                triggerSweep(155.0, 45.0, duration = 0.68f, gain = 0.40f, attack = 0.01f)
                triggerNoise(duration = 0.55f, gain = 0.25f, alpha = 0.18f, attack = 0.02f)
                triggerTone(576.65, 864.0, duration = 0.72f, gain = 0.22f, attack = 0.03f)
            }
            Sfx.SURGE -> {
                triggerSweep(216.0, 685.76, duration = 0.62f, gain = 0.26f, attack = 0.03f)
                triggerNoise(duration = 0.45f, gain = 0.17f, alpha = 0.26f, attack = 0.04f)
            }
            Sfx.SHIELD_UP -> {
                triggerTone(342.88, 513.74, duration = 0.60f, gain = 0.24f, attack = 0.03f)
                triggerSweep(256.87, 513.74, duration = 0.40f, gain = 0.15f, attack = 0.02f)
            }
            Sfx.SHIELD_BLOCK -> {
                triggerTone(685.76, 864.0, duration = 0.36f, gain = 0.28f, attack = 0.005f)
                triggerSweep(280.0, 110.0, duration = 0.22f, gain = 0.20f, attack = 0.005f)
            }
            Sfx.ARC_BOLT -> {
                triggerSweep(780.0, 240.0, duration = 0.20f, gain = 0.25f, attack = 0.004f)
            }
            Sfx.PURSUER_HIT -> {
                triggerSweep(180.0, 52.0, duration = 0.36f, gain = 0.34f, attack = 0.006f)
                triggerNoise(duration = 0.28f, gain = 0.24f, alpha = 0.16f, attack = 0.008f)
            }
            Sfx.HOP -> {
                triggerSweep(190.0, 420.0, duration = 0.22f, gain = 0.19f, attack = 0.01f)
                triggerNoise(duration = 0.16f, gain = 0.13f, alpha = 0.22f, attack = 0.01f)
            }
            Sfx.LAND_SPLASH -> {
                triggerNoise(duration = 0.26f, gain = 0.23f, alpha = 0.15f, attack = 0.01f)
                triggerSweep(140.0, 72.0, duration = 0.18f, gain = 0.17f, attack = 0.008f)
            }
            Sfx.EVOLVE -> {
                triggerTone(288.33, 432.0, duration = 1.25f, gain = 0.30f, attack = 0.04f)
                triggerTone(576.65, 864.0, duration = 1.15f, gain = 0.22f, attack = 0.08f)
                triggerSweep(144.16, 288.33, duration = 0.85f, gain = 0.24f, attack = 0.04f)
            }
            Sfx.WARNING_SURGE -> {
                triggerSweep(220.0, 172.0, duration = 0.42f, gain = 0.22f, attack = 0.02f)
            }
            Sfx.BOSS_ENTER -> {
                // Deep cinematic horn/sub drop announcing Boss arrival
                triggerSweep(144.16, 72.08, duration = 1.10f, gain = 0.42f, attack = 0.05f)
                triggerTone(108.0, 161.82, duration = 1.20f, gain = 0.28f, attack = 0.08f)
                triggerNoise(duration = 0.70f, gain = 0.22f, alpha = 0.10f, attack = 0.06f)
            }
            Sfx.BOSS_HIT -> {
                triggerSweep(220.0, 62.0, duration = 0.38f, gain = 0.36f, attack = 0.005f)
                triggerTone(432.0, 576.65, duration = 0.28f, gain = 0.20f, attack = 0.006f)
            }
            Sfx.BOSS_DEFEATED -> {
                // Huge victorious explosion + triumphant radiant chord bloom!
                triggerSweep(165.0, 38.0, duration = 0.95f, gain = 0.44f, attack = 0.01f)
                triggerNoise(duration = 0.85f, gain = 0.30f, alpha = 0.14f, attack = 0.015f)
                triggerTone(342.88, 513.74, duration = 1.50f, gain = 0.28f, attack = 0.12f)
                triggerTone(576.65, 864.0, duration = 1.60f, gain = 0.22f, attack = 0.18f)
            }
            Sfx.WAVE_ATTACK -> {
                triggerNoise(duration = 0.42f, gain = 0.24f, alpha = 0.16f, attack = 0.03f)
                triggerSweep(180.0, 110.0, duration = 0.36f, gain = 0.20f, attack = 0.02f)
            }
            Sfx.DAMAGE -> {
                triggerSweep(140.0, 58.0, duration = 0.32f, gain = 0.34f, attack = 0.005f)
                triggerNoise(duration = 0.22f, gain = 0.22f, alpha = 0.14f, attack = 0.005f)
            }
            Sfx.GAME_OVER -> {
                triggerSweep(288.33, 144.16, duration = 0.90f, gain = 0.26f, attack = 0.03f)
            }
        }
    }

    private fun triggerTone(f1: Double, f2: Double, duration: Float, gain: Float, attack: Float) {
        synchronized(voiceLock) {
            val v = voices[voiceCursor % voices.size]
            voiceCursor++
            v.type = 0
            v.freqStart = f1
            v.freqEnd = f2
            v.phase = 0.0
            v.phase2 = 0.0
            v.age = 0f
            v.duration = duration
            v.attack = attack
            v.gain = gain
            v.active = true
        }
    }

    private fun triggerSweep(fStart: Double, fEnd: Double, duration: Float, gain: Float, attack: Float) {
        synchronized(voiceLock) {
            val v = voices[voiceCursor % voices.size]
            voiceCursor++
            v.type = 1
            v.freqStart = fStart
            v.freqEnd = fEnd
            v.phase = 0.0
            v.age = 0f
            v.duration = duration
            v.attack = attack
            v.gain = gain
            v.active = true
        }
    }

    private fun triggerNoise(duration: Float, gain: Float, alpha: Float, attack: Float) {
        synchronized(voiceLock) {
            val v = voices[voiceCursor % voices.size]
            voiceCursor++
            v.type = 2
            v.age = 0f
            v.duration = duration
            v.attack = attack
            v.gain = gain
            v.filterAlpha = alpha
            v.filterState = 0f
            v.active = true
        }
    }

    private fun renderLoop() {
        val sampleRate = 22050
        val chunkFrames = 1024
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(chunkFrames * 4)

        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Throwable) {
            running = false
            return
        }

        val pcm = ShortArray(chunkFrames)
        val dt = 1.0f / sampleRate
        val twoPiOverSr = (2.0 * PI) / sampleRate

        // Lightweight circular echo/delay line (~400ms reverb tail for lush non-repetitive melody!)
        val echoLen = 8820
        val echoBuf = FloatArray(echoLen)
        var echoIdx = 0

        // Ambient tranquil pad phases
        var bassPhase = 0.0
        var pad1Phase = 0.0
        var pad2Phase = 0.0
        var pad3Phase = 0.0
        var omenPhase = 0.0

        // Sparse organic generative melody state (felt-piano / glass harp)
        var melodyPhase = 0.0
        var melodyFreq = 432.0
        var melodyAge = 10f
        var melodyGain = 0f
        var nextNoteDelay = 0.9f
        var phraseNotesLeft = 3
        var melodyPoolIdx = 3

        // Distinct Epic Boss Battle soundtrack state
        var bossBassPhase = 0.0
        var bossLeadPhase = 0.0
        var bossStepTimer = 0f
        var bossStep = 0
        var bossKickAge = 10f
        var bossKickPhase = 0.0
        var bossBassFreq = 144.16
        var bossLeadFreq = 288.33

        // Smooth crossfade weights between moods
        var stageWeight = 1f
        var bossWeight = 0f
        var victoryWeight = 0f
        var smoothThreat = 0f
        var masterVol = 0f

        var musicTime = 0.0
        var chordTimer = 0f
        var chordIdx = 0
        var waterNoiseLP = 0f
        var rngState = 0x2468ACE1L

        var smoothBassFreq = 144.16
        var smoothPad1Freq = 216.0
        var smoothPad2Freq = 288.33
        var smoothPad3Freq = 342.88

        var trackPlaying = false
        try {
            while (running) {
                if (!active) {
                    if (trackPlaying) {
                        masterVol = 0f
                        try {
                            track.pause()
                            track.flush()
                        } catch (_: Throwable) {
                        }
                        trackPlaying = false
                    }
                    try {
                        Thread.sleep(80L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    continue
                }
                if (!trackPlaying) {
                    try {
                        track.play()
                        trackPlaying = true
                    } catch (_: Throwable) {
                    }
                }

                val mode = musicMode
                val targetMaster = when {
                    muted -> 0f
                    mode == MusicMode.PAUSED_CAUGHT -> 0.30f
                    else -> 1f
                }
                val tgtStage = if (mode == MusicMode.STAGE_TRANQUIL || mode == MusicMode.PAUSED_CAUGHT) 1f else 0f
                val tgtBoss = if (mode == MusicMode.BOSS_BATTLE) 1f else 0f
                val tgtVictory = if (mode == MusicMode.VICTORY_GLIDE) 1f else 0f

                val bIdx = biomeIndex.coerceIn(0, biomeProgressions.lastIndex)
                val progression = biomeProgressions[bIdx]
                val flow = flowMultiplier.coerceIn(1, 5)
                val intensity = rowingIntensity.coerceIn(0f, 1f)
                val lvl = levelNumber.coerceIn(1, 12)
                val targetThreat = if (mode == MusicMode.STAGE_TRANQUIL) {
                    (threatProximity.coerceIn(0f, 1f) + (if (surgeWarning) 0.22f else 0f)).coerceIn(0f, 1f)
                } else {
                    0f
                }

                // Boss BPM ramps gently with Level (124 -> 146 BPM) for true HIIT adrenaline!
                val bossStepDur = (60f / (124f + (lvl - 1) * 3.5f).coerceAtMost(148f)) * 0.5f

                for (i in 0 until chunkFrames) {
                    masterVol += (targetMaster - masterVol) * 0.0025f
                    stageWeight += (tgtStage - stageWeight) * 0.00055f
                    bossWeight += (tgtBoss - bossWeight) * 0.00085f
                    victoryWeight += (tgtVictory - victoryWeight) * 0.00095f
                    smoothThreat += (targetThreat - smoothThreat) * 0.0007f
                    musicTime += dt

                    // Slow 4-chord ambient progression (changes every 9.5 seconds — silky & non-repetitive!)
                    chordTimer += dt
                    if (chordTimer >= 9.5f) {
                        chordTimer = 0f
                        chordIdx = (chordIdx + 1) % progression.size
                    }
                    val activeChord = if (victoryWeight > 0.5f) {
                        // Radiant Fmaj9 / Cmaj9 shimmer for Victory Recovery Glide!
                        if ((musicTime.toInt() / 4) % 2 == 0) intArrayOf(5, 9, 14, 18) else intArrayOf(2, 7, 11, 16)
                    } else {
                        progression[chordIdx]
                    }

                    val pitchTension = 1.0 + smoothThreat * 0.038
                    smoothBassFreq += (notes432[activeChord[0]] * 0.5 - smoothBassFreq) * 0.00028
                    smoothPad1Freq += (notes432[activeChord[1]] - smoothPad1Freq) * 0.00028
                    smoothPad2Freq += (notes432[activeChord[2]] - smoothPad2Freq) * 0.00028
                    smoothPad3Freq += (notes432[activeChord[3]] - smoothPad3Freq) * 0.00028

                    // Fast xorshift PRNG for organic melody choices & lake breeze
                    rngState = rngState xor (rngState shl 13)
                    rngState = rngState xor (rngState ushr 17)
                    rngState = rngState xor (rngState shl 5)
                    val randUnit = ((rngState and 0xFFFFL).toFloat() / 65536f)
                    val white = randUnit * 2f - 1f
                    waterNoiseLP += (white - waterNoiseLP) * 0.028f

                    // =====================================================================
                    // LAYER 1: TRANQUIL STAGE & VICTORY GLIDE AMBIENT SCORE
                    // =====================================================================
                    val lfo1 = (0.68 + 0.32 * sin(musicTime * 0.29)).toFloat()
                    val lfo2 = (0.68 + 0.32 * sin(musicTime * 0.19 + 1.7)).toFloat()

                    bassPhase += (smoothBassFreq * pitchTension) * twoPiOverSr
                    pad1Phase += (smoothPad1Freq * pitchTension) * twoPiOverSr
                    pad2Phase += (smoothPad2Freq * 1.0025 * pitchTension) * twoPiOverSr
                    pad3Phase += (smoothPad3Freq * 0.9975 * pitchTension) * twoPiOverSr

                    // Velvet warm strings pad (pure sine + gentle warmth, zero harsh buzz)
                    val velvetPad = (
                        sin(bassPhase).toFloat() * 0.12f * lfo1 +
                            sin(pad1Phase).toFloat() * 0.095f * lfo1 +
                            sin(pad2Phase).toFloat() * 0.085f * lfo2 +
                            sin(pad3Phase).toFloat() * (0.055f + victoryWeight * 0.045f + (flow - 1) * 0.01f) * lfo2
                        )

                    // Sparse organic felt-piano / glass-harp phrases with breathing silence between phrases
                    nextNoteDelay -= dt
                    if (nextNoteDelay <= 0f) {
                        // Gentle stepwise melodic movement (feels human & peaceful, never a rigid loop!)
                        val stepDelta = when {
                            randUnit < 0.34f -> -1
                            randUnit < 0.68f -> 1
                            randUnit < 0.84f -> 2
                            else -> -2
                        }
                        melodyPoolIdx = (melodyPoolIdx + stepDelta).coerceIn(0, tranquilMelodyPool.lastIndex)
                        melodyFreq = notes432[tranquilMelodyPool[melodyPoolIdx]] * pitchTension
                        melodyAge = 0f
                        melodyGain = 0.065f + randUnit * 0.035f + victoryWeight * 0.03f
                        phraseNotesLeft--
                        if (phraseNotesLeft <= 0) {
                            // Natural tranquil silence between phrases (1.8s - 3.6s)
                            phraseNotesLeft = 2 + ((rngState ushr 4).toInt() and 3).coerceAtMost(2)
                            nextNoteDelay = if (victoryWeight > 0.5f) 1.1f + randUnit * 0.9f else 1.85f + randUnit * 1.75f
                        } else {
                            // Flowing note spacing within a phrase (0.45s - 1.05s)
                            nextNoteDelay = 0.48f + randUnit * 0.55f
                        }
                    }
                    melodyAge += dt
                    melodyPhase += melodyFreq * twoPiOverSr
                    val melodyEnv = if (melodyAge < 0.018f) {
                        melodyAge / 0.018f
                    } else {
                        exp((-melodyAge * 2.1).toDouble()).toFloat()
                    }
                    // Warm felt-piano timbre (soft fundamental + subtle 2nd harmonic)
                    val rawMelody = (sin(melodyPhase) * 0.84 + sin(melodyPhase * 2.0) * 0.16).toFloat() * melodyEnv * melodyGain

                    // Feed melody into dreamy 400ms echo/delay buffer for atmospheric lake resonance
                    val echoedMelody = echoBuf[echoIdx]
                    echoBuf[echoIdx] = rawMelody * 0.62f + echoedMelody * 0.46f
                    echoIdx = (echoIdx + 1) % echoLen
                    val lushMelody = (rawMelody + echoedMelody * 0.65f) * (stageWeight + victoryWeight)

                    // Subtle ominous proximity tension ONLY when regular chaser gets close during stage cruise
                    var proximityOmen = 0f
                    if (stageWeight > 0.05f && smoothThreat > 0.05f) {
                        omenPhase += (smoothBassFreq * 1.4142 * pitchTension) * twoPiOverSr
                        val pulseRate = 1.8 + smoothThreat * 3.2
                        val pulse = (0.5 + 0.5 * sin(musicTime * pulseRate * PI)).toFloat()
                        val sub = (sin(bassPhase) * 0.7 + sin(bassPhase * 2.0) * 0.3).toFloat()
                        val tritone = (sin(omenPhase) * 0.65 + sin(omenPhase * 2.0) * 0.35).toFloat()
                        proximityOmen = (sub * smoothThreat * 0.16f * pulse + tritone * smoothThreat * smoothThreat * 0.15f) * stageWeight
                    }

                    val tranquilMix = (velvetPad * (stageWeight + victoryWeight) + lushMelody + proximityOmen + waterNoiseLP * 0.028f)

                    // =====================================================================
                    // LAYER 2: DISTINCT EPIC HIIT BOSS BATTLE SCORE
                    // =====================================================================
                    var bossMix = 0f
                    if (bossWeight > 0.01f) {
                        bossStepTimer += dt
                        if (bossStepTimer >= bossStepDur) {
                            bossStepTimer -= bossStepDur
                            bossStep = (bossStep + 1) % 16
                            bossBassFreq = notes432[bossBassPattern[bossStep]] * 0.5
                            bossLeadFreq = notes432[bossLeadPattern[bossStep]]
                            // Punchy taiko/kick on beats 0, 4, 8, 12 + driving syncopation on 14
                            if (bossStep % 4 == 0 || bossStep == 14) {
                                bossKickAge = 0f
                                bossKickPhase = 0.0
                            }
                        }

                        // Driving minor-key synth bass ostinato
                        bossBassPhase += bossBassFreq * twoPiOverSr
                        val bassStepEnv = exp((-bossStepTimer * 6.5).toDouble()).toFloat()
                        val bossBass = (
                            sin(bossBassPhase) * 0.58 +
                                sin(bossBassPhase * 2.0) * 0.28 +
                                sin(bossBassPhase * 3.0) * 0.14
                            ).toFloat() * (0.20f + intensity * 0.06f) * (0.35f + 0.65f * bassStepEnv)

                        // Soaring heroic/ominous Boss brass-string lead (plays every 2 steps for drama)
                        bossLeadPhase += bossLeadFreq * twoPiOverSr
                        val leadEnv = if (bossStep % 2 == 0) {
                            exp((-bossStepTimer * 3.2).toDouble()).toFloat()
                        } else {
                            0.35f * exp((-bossStepTimer * 4.5).toDouble()).toFloat()
                        }
                        val bossLead = (
                            sin(bossLeadPhase) * 0.65 +
                                sin(bossLeadPhase * 2.0) * 0.25 +
                                sin(bossLeadPhase * 0.5) * 0.10
                            ).toFloat() * 0.115f * leadEnv

                        // Synthesized low taiko/kick drum thump for motivating HIIT rhythm!
                        var kickSample = 0f
                        if (bossKickAge < 0.18f) {
                            bossKickAge += dt
                            val kNorm = bossKickAge / 0.18f
                            val kFreq = 135.0 * exp((-kNorm * 3.2).toDouble()) + 38.0
                            bossKickPhase += kFreq * twoPiOverSr
                            val kEnv = (1f - kNorm) * (1f - kNorm)
                            kickSample = sin(bossKickPhase).toFloat() * kEnv * 0.28f
                        }

                        bossMix = (bossBass + bossLead + kickSample) * bossWeight
                    }

                    var mix = tranquilMix + bossMix

                    // =====================================================================
                    // LAYER 3: ONE-SHOT GAMEPLAY SFX VOICES
                    // =====================================================================
                    for (v in voices) {
                        if (!v.active) continue
                        v.age += dt
                        if (v.age >= v.duration) {
                            v.active = false
                            continue
                        }
                        val normT = v.age / v.duration
                        val env = if (v.age < v.attack) {
                            (v.age / max(0.001f, v.attack))
                        } else {
                            (1f - normT).let { it * it }
                        }
                        val s = when (v.type) {
                            0 -> {
                                v.phase += v.freqStart * twoPiOverSr
                                v.phase2 += v.freqEnd * twoPiOverSr
                                (sin(v.phase) * 0.65 + sin(v.phase2) * 0.35).toFloat()
                            }
                            1 -> {
                                val f = v.freqStart + (v.freqEnd - v.freqStart) * normT
                                v.phase += f * twoPiOverSr
                                sin(v.phase).toFloat()
                            }
                            else -> {
                                v.filterState += (white - v.filterState) * v.filterAlpha
                                v.filterState * 2.1f
                            }
                        }
                        mix += s * env * v.gain
                    }

                    // Keep oscillator phases bounded on long 60-min rows
                    if (bassPhase > 6283.0) bassPhase -= 6283.0
                    if (pad1Phase > 6283.0) pad1Phase -= 6283.0
                    if (pad2Phase > 6283.0) pad2Phase -= 6283.0
                    if (pad3Phase > 6283.0) pad3Phase -= 6283.0
                    if (omenPhase > 6283.0) omenPhase -= 6283.0
                    if (melodyPhase > 6283.0) melodyPhase -= 6283.0
                    if (bossBassPhase > 6283.0) bossBassPhase -= 6283.0
                    if (bossLeadPhase > 6283.0) bossLeadPhase -= 6283.0

                    val out = tanh((mix * masterVol * 1.15).toDouble()).toFloat()
                    pcm[i] = (out * 29000f).toInt().coerceIn(-32767, 32767).toShort()
                }

                track.write(pcm, 0, pcm.size)
            }
        } catch (_: Throwable) {
            // Gracefully exit on thread interruption
        } finally {
            try {
                track.pause()
                track.flush()
                track.release()
            } catch (_: Throwable) {
            }
        }
    }
}
