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
 * Pure, minimal procedural rawhide drum engine for River Drum.
 *
 * Produces ONE clean, deep, organic rawhide hand-drum beat at the start of each
 * stroke — no river noise, no recovery shaker, no flute melodies, and no overlapping
 * double-hits. Streams 22.05 kHz 16-bit PCM with zero per-buffer allocations and
 * pauses/flushes AudioTrack whenever idle or muted so no AudioMix wake lock is held.
 */
class RiverDrumAudioEngine {

    enum class AudioMode(val label: String) {
        DRUM_ON("🔊 DRUM"),
        SILENT("🔇 MUTE")
    }

    enum class DrumSfx {
        BEAT_STEADY,
        BEAT_POWER,
        BEAT_THUNDER
    }

    @Volatile var audioMode: AudioMode = AudioMode.DRUM_ON
    @Volatile var stageIndex: Int = 0
    @Volatile var earbudTone: Boolean = false

    @Volatile private var running = false
    @Volatile private var active = false
    private var audioThread: Thread? = null

    private class Voice {
        @Volatile var active = false
        var kind = 0 // 0=rawhideMembrane, 1=malletThump
        var phase = 0.0
        var phase2 = 0.0
        var freqStart = 110.0
        var freqEnd = 60.0
        var overtoneRatio = 1.56
        var pitchDropRate = 22.0
        var age = 0f
        var duration = 0.44f
        var attack = 0.004f
        var decayRate = 7.8f
        var gain = 0.50f
        var filterState = 0f
        var filterAlpha = 0.14f
    }

    private val voices = Array(8) { Voice() }
    private var voiceCursor = 0
    private val voiceLock = Any()

    fun start() {
        active = true
        if (running) return
        running = true
        audioThread = Thread({ renderLoop() }, "RiverDrumAudio").apply {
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

    fun play(sfx: DrumSfx) {
        if (!active || audioMode == AudioMode.SILENT) return
        val inEar = earbudTone
        when (sfx) {
            DrumSfx.BEAT_STEADY -> {
                // Earbuds reproduce deep bass cleanly (warm 175->88 Hz rawhide thump);
                // built-in console speakers get a punchier 245->128 Hz upper-mid body.
                triggerDrum(
                    freqStart = if (inEar) 175.0 else 245.0,
                    freqEnd = if (inEar) 88.0 else 128.0,
                    overtone = 1.56,
                    pitchDrop = if (inEar) 22.0 else 24.0,
                    duration = if (inEar) 0.44f else 0.42f,
                    decay = if (inEar) 7.0f else 7.4f,
                    gain = if (inEar) 0.85f else 0.82f
                )
                triggerMallet(duration = 0.045f, gain = if (inEar) 0.36f else 0.42f, alpha = if (inEar) 0.30f else 0.34f)
            }
            DrumSfx.BEAT_POWER -> {
                triggerDrum(
                    freqStart = if (inEar) 195.0 else 270.0,
                    freqEnd = if (inEar) 82.0 else 118.0,
                    overtone = 1.58,
                    pitchDrop = 20.0,
                    duration = 0.50f,
                    decay = 6.0f,
                    gain = if (inEar) 0.94f else 0.92f
                )
                triggerMallet(duration = 0.055f, gain = if (inEar) 0.44f else 0.50f, alpha = if (inEar) 0.34f else 0.38f)
            }
            DrumSfx.BEAT_THUNDER -> {
                triggerDrum(
                    freqStart = if (inEar) 210.0 else 285.0,
                    freqEnd = if (inEar) 74.0 else 108.0,
                    overtone = 1.60,
                    pitchDrop = 18.0,
                    duration = 0.58f,
                    decay = 5.2f,
                    gain = 0.98f
                )
                triggerMallet(duration = 0.065f, gain = if (inEar) 0.50f else 0.56f, alpha = if (inEar) 0.36f else 0.40f)
            }
        }
    }

    private fun nextVoice(): Voice {
        synchronized(voiceLock) {
            val v = voices[voiceCursor]
            voiceCursor = (voiceCursor + 1) % voices.size
            return v
        }
    }

    private fun triggerDrum(
        freqStart: Double,
        freqEnd: Double,
        overtone: Double,
        pitchDrop: Double,
        duration: Float,
        decay: Float,
        gain: Float
    ) {
        val v = nextVoice()
        v.kind = 0
        v.phase = 0.0
        v.phase2 = 0.0
        v.freqStart = freqStart
        v.freqEnd = freqEnd
        v.overtoneRatio = overtone
        v.pitchDropRate = pitchDrop
        v.age = 0f
        v.duration = duration
        v.attack = 0.004f
        v.decayRate = decay
        v.gain = gain
        v.active = true
    }

    private fun triggerMallet(duration: Float, gain: Float, alpha: Float) {
        val v = nextVoice()
        v.kind = 1
        v.age = 0f
        v.duration = duration
        v.attack = 0.002f
        v.decayRate = 36f
        v.gain = gain
        v.filterState = 0f
        v.filterAlpha = alpha
        v.active = true
    }

    private fun renderLoop() {
        val sampleRate = 22050
        val dt = 1.0f / sampleRate
        val twoPiDt = (2.0 * PI) / sampleRate
        val chunkFrames = 256
        val pcm = ShortArray(chunkFrames)

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufBytes = max(minBuf, chunkFrames * 4)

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
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: Throwable) {
            running = false
            return
        }

        // Subtle warm canyon resonance tail (~210 ms)
        val delayLen = (sampleRate * 0.21f).toInt()
        val delayBuf = FloatArray(delayLen)
        var delayIdx = 0
        var rngState = 0x2F6E2B1

        var trackPlaying = false
        try {
            while (running) {
                if (!active || audioMode == AudioMode.SILENT) {
                    if (trackPlaying) {
                        try {
                            track.pause()
                            track.flush()
                        } catch (_: Throwable) {
                        }
                        trackPlaying = false
                    }
                    try {
                        Thread.sleep(80)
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

                val echoWet = if (stageIndex == 1) 0.16f else 0.11f

                for (i in 0 until chunkFrames) {
                    rngState = rngState xor (rngState shl 13)
                    rngState = rngState xor (rngState ushr 17)
                    rngState = rngState xor (rngState shl 5)
                    val white = ((rngState and 0xFFFF) / 32768f) - 1f

                    var voiceMix = 0f
                    for (v in voices) {
                        if (!v.active) continue
                        val age = v.age
                        if (age >= v.duration) {
                            v.active = false
                            continue
                        }
                        val att = if (age < v.attack) (age / v.attack).coerceIn(0f, 1f) else 1f
                        val env = att * exp((-age * v.decayRate).toDouble()).toFloat()

                        val out = if (v.kind == 0) {
                            val freq = v.freqEnd + (v.freqStart - v.freqEnd) * exp(-age * v.pitchDropRate)
                            v.phase += freq * twoPiDt
                            v.phase2 += (freq * v.overtoneRatio) * twoPiDt
                            val body = sin(v.phase).toFloat()
                            val secondHarm = sin(v.phase * 2.0).toFloat() * 0.34f
                            val skin = sin(v.phase2).toFloat() * exp((-age * 14.0)).toFloat() * 0.44f
                            val sub = sin(v.phase * 0.5).toFloat() * 0.22f
                            (body + secondHarm + skin + sub) * env * v.gain
                        } else {
                            // Crisp rawhide mallet skin-slap transient
                            v.filterState += (white - v.filterState) * v.filterAlpha
                            val snap = (white - v.filterState) * 0.65f + v.filterState * 0.85f
                            snap * env * v.gain
                        }

                        voiceMix += out
                        v.age = age + dt
                    }

                    val delayed = delayBuf[delayIdx]
                    delayBuf[delayIdx] = voiceMix * 0.26f + delayed * 0.16f
                    delayIdx = (delayIdx + 1) % delayLen

                    val mixed = voiceMix + delayed * echoWet
                    val softClipped = tanh(mixed.toDouble() * 1.25).toFloat()
                    pcm[i] = (softClipped * 30500f).toInt().coerceIn(-32767, 32767).toShort()
                }

                track.write(pcm, 0, pcm.size)
            }
        } catch (_: Throwable) {
        } finally {
            try {
                track.stop()
            } catch (_: Throwable) {
            }
            try {
                track.release()
            } catch (_: Throwable) {
            }
        }
    }
}
