package com.jimyvon.rowdeck.serial

import android.util.Log
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.telemetry.LiveTelemetryBus
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Direct serial-bus rower (/dev/ttyS1 -> /dev/ttyMT1) telemetry reader.
 * Verified format (921600 baud, 8N1, raw mode, \r-delimited ASCII @ ~120 Hz):
 *   di2 <deltaMeters> <handleForce> <driveWatts> <handlePosM> <sampleIdx>
 *   ds2 <catchPosM> <finishPosM> <strokeDistM> <strokeAvgWatts> <startIdx> <endIdx> <strokeCount>
 *   dd  <dragFactor> <val2> <val3>
 *
 * No AccessibilityService, no Jetpack Compose overhead, zero scraping.
 */
class RowerSerialClient(
    private val onStatus: (String) -> Unit,
    private val onRawLine: (String) -> Unit,
    private val onDragFactor: (Double) -> Unit,
    private val onStrokeCount: (Int) -> Unit
) {

    private val running = AtomicBoolean(false)
    private var readerThread: Thread? = null
    private var suProcess: Process? = null

    @Volatile
    private var activeProfileName: String = "Rower 1"

    private var strokeCount = 0
    private var lastStrokeTimeMs = 0L
    private var currentSpm = 0
    private var estimatedDistanceM = 0.0
    private var windowDistanceM = 0.0
    private var windowPeakDriveWatts = 0.0
    private var smoothedSpeedMps = 0.0
    private var estimatedWatts = 0
    private var lastStrokeWatts = 0.0
    private var lastDi2EmitMs = 0L
    private var sessionStartMs = 0L

    fun setProfile(profileName: String) {
        activeProfileName = profileName.trim().ifEmpty { "Rower 1" }
    }

    fun start(profileName: String = "Rower 1") {
        activeProfileName = profileName.trim().ifEmpty { "Rower 1" }
        if (!running.compareAndSet(false, true)) return
        sessionStartMs = System.currentTimeMillis()
        readerThread = Thread({
            readLoop()
        }, "RowerSerialReader").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running.set(false)
        try {
            suProcess?.destroy()
        } catch (_: Exception) {
        }
        suProcess = null
        readerThread?.interrupt()
        readerThread = null
        LiveTelemetryBus.setServiceConnected(false)
    }

    fun resetMetrics() {
        strokeCount = 0
        currentSpm = 0
        estimatedDistanceM = 0.0
        windowDistanceM = 0.0
        windowPeakDriveWatts = 0.0
        smoothedSpeedMps = 0.0
        estimatedWatts = 0
        lastStrokeWatts = 0.0
        lastStrokeTimeMs = 0L
        lastDi2EmitMs = 0L
        sessionStartMs = System.currentTimeMillis()
    }

    /**
     * Hardware drag-write for electromagnetic brake (/dev/ttyS1).
     * Protocol (921600 baud, 8N1, <LF><CR> terminated):
     *   TX: "Cl <drag>\n\r"  ->  RX: "Rl <drag>\n\r"
     * Clamps to safe controller range (50..300; water feel = 104).
     */
    fun setDrag(targetDrag: Int): Boolean {
        val clamped = targetDrag.coerceIn(50, 300)
        return sendCommand("Cl $clamped")
    }

    /**
     * Sends a single <LF><CR>-terminated ASCII command to /dev/ttyS1 on a worker thread.
     * Uses su fallback if SELinux blocks direct app writes to /dev/ttyS1.
     */
    fun sendCommand(command: String): Boolean {
        val clean = command.trim()
        if (clean.isEmpty()) return false
        Thread({
            val payload = "$clean\n\r"
            var written = false
            try {
                val dev = if (File(SERIAL_PATH).exists()) File(SERIAL_PATH) else File(SERIAL_SYMLINK)
                if (dev.canWrite()) {
                    java.io.FileOutputStream(dev).use { out ->
                        out.write(payload.toByteArray(Charsets.US_ASCII))
                        out.flush()
                    }
                    written = true
                    Log.i(TAG, "TX direct -> $clean")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Direct TX failed for '$clean', falling back to su: ${e.message}")
            }

            if (!written) {
                try {
                    val escaped = clean.replace("'", "")
                    val proc = Runtime.getRuntime().exec(
                        arrayOf("su", "-c", "printf '%s\\n\\r' '$escaped' > $SERIAL_PATH")
                    )
                    val code = proc.waitFor()
                    Log.i(TAG, "TX via su -> $clean (exit=$code)")
                } catch (e: Exception) {
                    Log.e(TAG, "su TX failed for '$clean'", e)
                }
            }
        }, "RowerSerialTx").apply {
            isDaemon = true
            start()
        }
        return true
    }

    private fun readLoop() {
        var stream: InputStream? = null
        try {
            // Self-bootstrap /dev/ttyS1 permissions & 921600 8N1 raw mode on freshly rooted consoles
            initSerialPortViaSu()

            // Try direct open first (/dev/ttyS1 is crw-rw-rw- after init)
            stream = openDirect() ?: openViaSu()
            if (stream == null) {
                onStatus("Serial unavailable (grant Magisk root?)")
                LiveTelemetryBus.setServiceConnected(false)
                running.set(false)
                return
            }

            LiveTelemetryBus.setServiceConnected(true)
            onStatus("Serial LIVE (/dev/ttyS1)")
            // Ensure a freshly booted controller starts streaming telemetry frames
            sendCommand("Cs")

            val lineBuf = StringBuilder(128)
            val chunk = ByteArray(1024)

            while (running.get()) {
                val n = stream.read(chunk)
                if (n < 0) break
                for (i in 0 until n) {
                    val c = chunk[i].toInt().toChar()
                    if (c == '\r' || c == '\n') {
                        if (lineBuf.isNotEmpty()) {
                            handleLine(lineBuf.toString().trim(), activeProfileName)
                            lineBuf.setLength(0)
                        }
                    } else if (lineBuf.length < 120) {
                        lineBuf.append(c)
                    }
                }
            }
        } catch (e: Exception) {
            if (running.get()) {
                Log.w(TAG, "Serial read error", e)
                onStatus("Serial stopped: ${e.message ?: "error"}")
            }
        } finally {
            try {
                stream?.close()
            } catch (_: Exception) {
            }
            try {
                suProcess?.destroy()
            } catch (_: Exception) {
            }
            suProcess = null
            LiveTelemetryBus.setServiceConnected(false)
            running.set(false)
        }
    }

    /**
     * Configures /dev/ttyS1 (chmod 666 + 921600 8N1 raw) via Magisk su so RowDeck
     * works out of the box on a freshly rooted console with no external boot scripts.
     */
    private fun initSerialPortViaSu() {
        try {
            val cmd = "chmod 666 $SERIAL_PATH 2>/dev/null; stty -F $SERIAL_PATH 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null"
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            proc.waitFor()
        } catch (e: Exception) {
            Log.w(TAG, "Serial port su init skipped: ${e.message}")
        }
    }

    private fun openDirect(): InputStream? {
        return try {
            val dev = if (File(SERIAL_PATH).exists()) File(SERIAL_PATH) else File(SERIAL_SYMLINK)
            if (dev.canRead()) {
                Log.i(TAG, "Opened ${dev.path} directly")
                FileInputStream(dev)
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct open failed, will try su", e)
            null
        }
    }

    private fun openViaSu(): InputStream? {
        return try {
            val cmd = "stty -F $SERIAL_PATH 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null; cat $SERIAL_PATH"
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            suProcess = proc
            Log.i(TAG, "Opened $SERIAL_PATH via su")
            proc.inputStream
        } catch (e: Exception) {
            Log.e(TAG, "su open failed", e)
            null
        }
    }

    private fun handleLine(line: String, profileName: String) {
        if (line.isEmpty()) return
        val parts = line.split(' ')
        when (parts[0].lowercase()) {
            "rl" -> {
                // Rl 104 (confirmation echo from Cl 104)
                val confirmedDrag = parts.getOrNull(1)?.toDoubleOrNull() ?: return
                onDragFactor(abs(confirmedDrag))
                onRawLine(line)
            }

            "rv", "rh", "rs", "rm" -> {
                onRawLine(line)
            }

            "dd" -> {
                // dd -112.014 4.054 1.663
                val rawDrag = parts.getOrNull(1)?.toDoubleOrNull() ?: return
                onDragFactor(abs(rawDrag))
                onRawLine(line)
            }

            "ds2" -> {
                // ds2 <catchPosM> <finishPosM> <strokeDistM> <strokeAvgWatts> <startIdx> <endIdx> <strokeCount>
                onRawLine(line)
                val now = System.currentTimeMillis()
                parts.getOrNull(4)?.toDoubleOrNull()?.let { w ->
                    if (w in 1.0..1500.0) lastStrokeWatts = w
                }
                val rawCount = parts.getOrNull(7)?.toIntOrNull()
                if (rawCount != null && rawCount > strokeCount) {
                    strokeCount = rawCount
                } else {
                    strokeCount += 1
                }
                if (lastStrokeTimeMs > 0L) {
                    val deltaSec = (now - lastStrokeTimeMs) / 1000.0
                    if (deltaSec in 0.8..8.0) {
                        val instantSpm = (60.0 / deltaSec).coerceIn(0.0, 65.0)
                        currentSpm = if (currentSpm == 0) {
                            Math.round(instantSpm).toInt()
                        } else {
                            // Smooth 2-stroke blend for steady s/m readout
                            Math.round(currentSpm * 0.35 + instantSpm * 0.65).toInt()
                        }
                    }
                }
                lastStrokeTimeMs = now
                onStrokeCount(strokeCount)
                publishMetrics(now, profileName)
            }

            "di2" -> {
                // di2 <deltaMeters> <handleForce> <driveWatts> <handlePosM> <sampleIdx>
                // col1 = flywheel/boat glide distance per ~120 Hz sample (meters) -> smooth distance, split & base cruise flame
                // col3 = instantaneous oar drive watts (0 on recovery, peaks on pull) -> afterburner blast on top of cruise flame
                val now = System.currentTimeMillis()
                val deltaMeters = parts.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                val driveWatts = parts.getOrNull(3)?.toDoubleOrNull() ?: 0.0
                if (deltaMeters > 0.0001 && deltaMeters < 0.5) {
                    estimatedDistanceM += deltaMeters
                    windowDistanceM += deltaMeters
                }
                if (driveWatts > windowPeakDriveWatts) {
                    windowPeakDriveWatts = driveWatts
                }

                // Emit smooth UI updates at ~10 Hz
                if (now - lastDi2EmitMs >= 100L) {
                    if (lastDi2EmitMs > 0L) {
                        val dtSec = ((now - lastDi2EmitMs) / 1000.0).coerceIn(0.05, 0.5)
                        val instantSpeedMps = windowDistanceM / dtSec
                        smoothedSpeedMps = if (smoothedSpeedMps <= 0.05) {
                            instantSpeedMps
                        } else {
                            // Light EMA so boat speed glides naturally without jitter
                            smoothedSpeedMps * 0.65 + instantSpeedMps * 0.35
                        }
                        if (smoothedSpeedMps < 0.05) smoothedSpeedMps = 0.0
                    }

                    // Drop s/m cleanly to 0 if no stroke for > 5 seconds
                    if (lastStrokeTimeMs > 0L && now - lastStrokeTimeMs > 5000L) {
                        currentSpm = 0
                    }

                    // Combo thrust:
                    // 1) Base cruise flame scales with flywheel glide speed (off when stopped)
                    val cruiseFlameWatts = if (smoothedSpeedMps >= 0.25) {
                        (2.80 * smoothedSpeedMps * smoothedSpeedMps * smoothedSpeedMps).coerceIn(12.0, 120.0)
                    } else {
                        0.0
                    }
                    // 2) Pull blast adds proportional extra flame the harder you pull
                    val pullBlastWatts = if (windowPeakDriveWatts >= 3.0) {
                        windowPeakDriveWatts * 1.15
                    } else {
                        0.0
                    }
                    estimatedWatts = (cruiseFlameWatts + pullBlastWatts).toInt().coerceIn(0, 1500)

                    windowDistanceM = 0.0
                    windowPeakDriveWatts = 0.0
                    lastDi2EmitMs = now

                    onRawLine(line)
                    publishMetrics(now, profileName)
                }
            }
        }
    }

    private fun publishMetrics(nowMs: Long, profileName: String) {
        val elapsedSec = ((nowMs - sessionStartMs) / 1000.0).coerceAtLeast(0.0)
        // Live split directly from gliding boat velocity (m/s -> seconds per 500m)
        val splitSec = if (smoothedSpeedMps >= 0.4) {
            (500.0 / smoothedSpeedMps).coerceIn(75.0, 420.0)
        } else {
            0.0
        }

        LiveTelemetryBus.publish(
            RowingMetrics(
                distanceMeters = estimatedDistanceM,
                goalDistanceMeters = 2000.0,
                splitSecondsPer500m = if (splitSec > 0.0) splitSec else 0.0,
                watts = estimatedWatts,
                spm = currentSpm,
                elapsedSeconds = elapsedSec,
                profileName = profileName,
                source = RowingMetrics.Source.CATCH_LIVE,
                timestampMs = nowMs
            )
        )
    }

    companion object {
        private const val TAG = "RowDeckSerial"
        private const val SERIAL_PATH = "/dev/ttyS1"
        private const val SERIAL_SYMLINK = "/dev/ttyMT1"
    }
}
