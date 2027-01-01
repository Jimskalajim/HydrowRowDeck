package com.jimyvon.rowdeck.serial

import android.os.SystemClock
import android.util.Log
import com.jimyvon.rowdeck.model.RowingMetrics
import com.jimyvon.rowdeck.model.SerialDiagnostics
import com.jimyvon.rowdeck.model.SerialProtocolMode
import com.jimyvon.rowdeck.model.StrokePhase
import com.jimyvon.rowdeck.telemetry.LiveTelemetryBus
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FileReader
import java.io.FileWriter
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Direct serial-bus brake controller telemetry reader & recorder/replayer.
 *
 * Supports both firmware dialects automatically at 921600 baud 8N1 raw (<LF><CR> TX):
 *  - Newer float protocol (`di2`/`ds2`/`dd`/`rl`):
 *      di2 <deltaMeters> <handleForce> <driveWatts> <handlePosM> <sampleIdx>
 *      ds2 <catchPosM> <finishPosM> <strokeDistM> <strokeAvgWatts> <startIdx> <endIdx> <strokeCount>
 *      dd  <dragFactor> <val2> <val3>
 *      rl  <confirmedDrag>
 *  - Older integer protocol (`Di`/`Ds`):
 *      Auto-detected on arrival; estimates drag, distance, power & calories via a
 *      flywheel deceleration model and sends a health query (`Ch\n\r`) every 30 s.
 *
 * Includes multi-port fallback with root fallback only on permission denial, drag echo
 * verification (`Cl <N>` + `Ql`), live catch/finish phase detection, stroke peak watt
 * hold through recovery, monotonic SPM timing, per-packet calories, corrupt-frame &
 * counter-reset protection, sample integrity counters, and raw log record/replay.
 */
class RowerSerialClient(
    private val onStatus: (String) -> Unit,
    private val onRawLine: (String) -> Unit,
    private val onDragFactor: (Double) -> Unit,
    private val onStrokeCount: (Int) -> Unit,
    private val recordingsDir: File? = null
) {

    private val running = AtomicBoolean(false)
    private var readerThread: Thread? = null
    private var suProcess: Process? = null

    @Volatile private var activeProfileName: String = "Rower 1"
    @Volatile private var activePortPath: String = CANDIDATE_PORTS.first()
    @Volatile private var protocolMode: SerialProtocolMode = SerialProtocolMode.AUTO
    @Volatile private var lastHealthQueryMonoMs: Long = 0L
    @Volatile private var streamPausedForSleep: Boolean = false

    // Drag command verification state
    @Volatile private var pendingDragTarget: Int = -1
    @Volatile private var confirmedBrakeDrag: Int = -1
    @Volatile private var dragConfirmed: Boolean = false

    // Monotonic session & stroke timing
    private var sessionStartMonoMs = 0L
    private var lastStrokeMonoMs = 0L
    private var lastPacketMonoMs = 0L
    private var lastDi2EmitMonoMs = 0L
    private var lastHandleEmitMonoMs = 0L
    private var strokeCount = 0
    private var currentSpm = 0

    // Distance & counter-reset resilience
    private var estimatedDistanceM = 0.0
    private var windowDistanceM = 0.0
    private var lastRawCumulativeDistM = 0.0
    private var cumulativeDistOffsetM = 0.0
    private var distanceResets = 0
    private var smoothedSpeedMps = 0.0

    // Watts (live held stroke peak, session avg, session peak) & calories
    private var currentStrokePeakWatts = 0.0
    private var heldStrokePeakWatts = 0.0
    private var windowPeakDriveWatts = 0.0
    private var sessionPeakWatts = 0
    private var activeWattsSum = 0.0
    private var activeWattsDurationSec = 0.0
    private var estimatedWatts = 0
    private var lastStrokeWatts = 0.0
    private var totalCalories = 0.0

    // Live handle tracking, real-time catch/finish detection, & stroke timing
    private var latestHandlePosNorm = 0f
    private var catchHandlePos = Double.NaN
    private var finishHandlePos = Double.NaN
    private var prevRawHandlePos = Double.NaN
    private var filteredHandleVel = 0.0
    private var isDrivingNow = false
    private var lastDriveSeenMonoMs = 0L
    private var lastInstantDriveWatts = 0f
    private var strokePhase: StrokePhase = StrokePhase.IDLE

    private var liveCatchPosM = Double.NaN
    private var liveFinishPosM = Double.NaN
    private var liveCatchSampleIdx = -1L
    private var liveFinishSampleIdx = -1L
    private var prevStrokeEndIdx = -1L
    private var estimatedSampleRateHz = DEFAULT_SAMPLE_RATE_HZ
    private var driveTimeSec = 0.0
    private var recoveryTimeSec = 0.0
    private var strokeLengthM = 0.0

    // Sample integrity counters
    private var lastSampleIdx = -1L
    private var totalSamples = 0L
    private var droppedSamples = 0L
    private var duplicateSamples = 0L
    private var outOfOrderSamples = 0L
    private var corruptFrames = 0L

    // Older Di/Ds integer flywheel deceleration model state
    private var v1PrevFlywheelPos = Long.MIN_VALUE
    private var v1PrevOmega = 0.0
    private var v1EstimatedDrag = 104.0
    private var v1CoastDecelSamples = 0

    // Raw serial record & replay state
    private val recordLock = Any()
    @Volatile private var recording = false
    private var recordWriter: BufferedWriter? = null
    private var recordFile: File? = null
    private var recordStartMonoMs = 0L
    private var recordedLines = 0L

    private val replaying = AtomicBoolean(false)
    private var replayThread: Thread? = null
    @Volatile private var activeReplayName = ""

    fun setProfile(profileName: String) {
        activeProfileName = profileName.trim().ifEmpty { "Rower 1" }
    }

    fun isRecording(): Boolean = recording
    fun isReplaying(): Boolean = replaying.get()

    fun start(profileName: String = "Rower 1") {
        activeProfileName = profileName.trim().ifEmpty { "Rower 1" }
        if (!running.compareAndSet(false, true)) return
        sessionStartMonoMs = SystemClock.elapsedRealtime()
        readerThread = Thread({
            readLoop()
        }, "RowerSerialReader").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        stopRecording()
        stopReplay()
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
        val nowMono = SystemClock.elapsedRealtime()
        sessionStartMonoMs = nowMono
        lastStrokeMonoMs = 0L
        lastPacketMonoMs = 0L
        lastDi2EmitMonoMs = 0L
        lastHandleEmitMonoMs = 0L
        strokeCount = 0
        currentSpm = 0
        estimatedDistanceM = 0.0
        windowDistanceM = 0.0
        lastRawCumulativeDistM = 0.0
        cumulativeDistOffsetM = 0.0
        distanceResets = 0
        smoothedSpeedMps = 0.0
        currentStrokePeakWatts = 0.0
        heldStrokePeakWatts = 0.0
        windowPeakDriveWatts = 0.0
        sessionPeakWatts = 0
        activeWattsSum = 0.0
        activeWattsDurationSec = 0.0
        estimatedWatts = 0
        lastStrokeWatts = 0.0
        totalCalories = 0.0
        latestHandlePosNorm = 0f
        prevRawHandlePos = Double.NaN
        filteredHandleVel = 0.0
        isDrivingNow = false
        lastDriveSeenMonoMs = 0L
        lastInstantDriveWatts = 0f
        strokePhase = StrokePhase.IDLE
        liveCatchPosM = Double.NaN
        liveFinishPosM = Double.NaN
        liveCatchSampleIdx = -1L
        liveFinishSampleIdx = -1L
        prevStrokeEndIdx = -1L
        driveTimeSec = 0.0
        recoveryTimeSec = 0.0
        strokeLengthM = 0.0
        lastSampleIdx = -1L
        totalSamples = 0L
        droppedSamples = 0L
        duplicateSamples = 0L
        outOfOrderSamples = 0L
        corruptFrames = 0L
        v1PrevFlywheelPos = Long.MIN_VALUE
        v1PrevOmega = 0.0
        v1CoastDecelSamples = 0
        LiveTelemetryBus.publishHandle(0f, false, 0f, 0, System.currentTimeMillis())
        publishDiagnostics()
    }

    /**
     * Hardware drag-write for the electromagnetic brake controller.
     * Clamps to safe range (50..300), sends `Cl <drag>\n\r`, then queries `Ql\n\r`
     * so the `rl <N>` echo confirms the active brake setting.
     */
    fun setDrag(targetDrag: Int): Boolean {
        val clamped = targetDrag.coerceIn(50, 300)
        pendingDragTarget = clamped
        dragConfirmed = false
        publishDiagnostics()
        Thread({
            writeCommandSync("Cl $clamped")
            try {
                Thread.sleep(60L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            // Query active brake load so `rl <N>` confirms the hardware accepted it
            writeCommandSync("Ql")
        }, "RowerDragSet").apply {
            isDaemon = true
            start()
        }
        return true
    }

    /**
     * Pauses the brake controller's continuous 120 Hz telemetry stream (`Cm 0`) right before
     * Android enters deep sleep so UART1 stays silent and `UARTIRQ` doesn't bounce the screen awake.
     */
    fun pauseTelemetryStream() {
        streamPausedForSleep = true
        sendCommand("Cm 0")
    }

    /**
     * Resumes continuous brake telemetry (`Cm 1`, `Cs`, `Ql`) immediately when the display wakes.
     */
    fun resumeTelemetryStream() {
        streamPausedForSleep = false
        Thread({
            writeCommandSync("Cm 1")
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            writeCommandSync("Cs")
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            writeCommandSync("Ql")
        }, "RowerSerialResume").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Sends a single <LF><CR>-terminated ASCII command to the active serial port on a worker thread.
     * Tries direct write first; falls back to Magisk `su` only if Android denies direct access.
     */
    fun sendCommand(command: String): Boolean {
        val clean = command.trim()
        if (clean.isEmpty()) return false
        Thread({
            writeCommandSync(clean)
        }, "RowerSerialTx").apply {
            isDaemon = true
            start()
        }
        return true
    }

    private fun writeCommandSync(command: String): Boolean {
        val clean = command.trim()
        if (clean.isEmpty()) return false
        val payload = "$clean\n\r"
        val targetPath = activePortPath
        try {
            val dev = File(targetPath)
            if (dev.exists() && dev.canWrite()) {
                FileOutputStream(dev).use { out ->
                    out.write(payload.toByteArray(Charsets.US_ASCII))
                    out.flush()
                }
                Log.i(TAG, "TX direct ($targetPath) -> $clean")
                return true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct TX failed on $targetPath for '$clean', trying su: ${e.message}")
        }

        return try {
            val escaped = clean.replace("'", "")
            val proc = Runtime.getRuntime().exec(
                arrayOf("su", "-c", "printf '%s\\n\\r' '$escaped' > $targetPath")
            )
            val code = proc.waitFor()
            Log.i(TAG, "TX via su ($targetPath) -> $clean (exit=$code)")
            code == 0
        } catch (e: Exception) {
            Log.e(TAG, "su TX failed on $targetPath for '$clean'", e)
            false
        }
    }

    // --- Raw Serial Recording & Real-Time Replay ---

    fun startRecording(): File? {
        val dir = recordingsDir ?: return null
        synchronized(recordLock) {
            if (recording) return recordFile
            return try {
                dir.mkdirs()
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val file = File(dir, "serial_$stamp.log")
                recordWriter = BufferedWriter(FileWriter(file, false))
                recordFile = file
                recordStartMonoMs = SystemClock.elapsedRealtime()
                recordedLines = 0L
                recording = true
                publishDiagnostics()
                file
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start serial recording", e)
                null
            }
        }
    }

    fun stopRecording(): File? {
        synchronized(recordLock) {
            val finished = recordFile
            recording = false
            try {
                recordWriter?.flush()
                recordWriter?.close()
            } catch (_: Exception) {
            }
            recordWriter = null
            publishDiagnostics()
            return finished
        }
    }

    fun listRecordings(): List<File> {
        val dir = recordingsDir ?: return emptyList()
        if (!dir.exists()) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun startReplay(file: File, onFinished: (() -> Unit)? = null): Boolean {
        if (!file.exists() || !file.canRead()) return false
        stopReplay()
        resetMetrics()
        activeReplayName = file.name
        replaying.set(true)
        LiveTelemetryBus.setServiceConnected(true)
        onStatus("Replaying ${file.name}")
        publishDiagnostics()

        replayThread = Thread({
            try {
                BufferedReader(FileReader(file)).use { reader ->
                    var prevTsMs = -1L
                    var line = reader.readLine()
                    while (replaying.get() && line != null) {
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                            val tabIdx = trimmed.indexOf('\t')
                            val rawPayload: String
                            val sleepMs: Long
                            if (tabIdx > 0) {
                                val ts = trimmed.substring(0, tabIdx).toLongOrNull()
                                rawPayload = trimmed.substring(tabIdx + 1).trim()
                                sleepMs = if (ts != null && prevTsMs >= 0L) {
                                    (ts - prevTsMs).coerceIn(0L, 250L)
                                } else {
                                    0L
                                }
                                if (ts != null) prevTsMs = ts
                            } else {
                                rawPayload = trimmed
                                // Default ~120 Hz pacing for plain raw logs without timestamps
                                sleepMs = 8L
                            }

                            if (sleepMs > 0L) {
                                Thread.sleep(sleepMs)
                            }
                            if (replaying.get() && rawPayload.isNotEmpty()) {
                                handleLine(rawPayload, activeProfileName)
                            }
                        }
                        line = reader.readLine()
                    }
                }
            } catch (_: InterruptedException) {
            } catch (e: Exception) {
                Log.w(TAG, "Replay error for ${file.name}", e)
            } finally {
                replaying.set(false)
                activeReplayName = ""
                onStatus(if (running.get()) "Serial LIVE ($activePortPath)" else "Replay finished")
                publishDiagnostics()
                onFinished?.invoke()
            }
        }, "RowerSerialReplay").apply {
            isDaemon = true
            start()
        }
        return true
    }

    fun stopReplay() {
        if (!replaying.compareAndSet(true, false)) return
        replayThread?.interrupt()
        replayThread = null
        activeReplayName = ""
        publishDiagnostics()
    }

    private fun recordLineIfActive(rawLine: String) {
        if (!recording) return
        synchronized(recordLock) {
            val writer = recordWriter ?: return
            try {
                val relMs = (SystemClock.elapsedRealtime() - recordStartMonoMs).coerceAtLeast(0L)
                writer.write(relMs.toString())
                writer.write('\t'.code)
                writer.write(rawLine)
                writer.newLine()
                recordedLines++
                if (recordedLines % 120L == 0L) {
                    writer.flush()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Recording write failed, stopping recorder", e)
                recording = false
            }
        }
    }

    // --- Serial Port Discovery & Reader Loop ---

    private fun readLoop() {
        var stream: InputStream? = null
        try {
            val opened = openBestSerialPort()
            if (opened == null) {
                onStatus("Serial unavailable (grant Magisk root?)")
                LiveTelemetryBus.setServiceConnected(false)
                running.set(false)
                publishDiagnostics()
                return
            }

            activePortPath = opened.first
            stream = opened.second
            LiveTelemetryBus.setServiceConnected(true)
            onStatus("Serial LIVE ($activePortPath)")
            publishDiagnostics()

            // Start continuous streaming on both firmware variants (`Cm 1` + `Cs`)
            sendCommand("Cm 1")
            sendCommand("Cs")
            sendCommand("Ql")

            val lineBuf = StringBuilder(160)
            val chunk = ByteArray(1024)

            while (running.get()) {
                val n = stream.read(chunk)
                if (n < 0) break
                for (i in 0 until n) {
                    val c = chunk[i].toInt().toChar()
                    if (c == '\r' || c == '\n') {
                        if (lineBuf.isNotEmpty()) {
                            val raw = lineBuf.toString().trim()
                            lineBuf.setLength(0)
                            if (!replaying.get()) {
                                recordLineIfActive(raw)
                                handleLine(raw, activeProfileName)
                            }
                        }
                    } else if (lineBuf.length < 150) {
                        lineBuf.append(c)
                    }
                }
                maybeSendV1HealthQuery()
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
            if (!replaying.get()) {
                LiveTelemetryBus.setServiceConnected(false)
            }
            running.set(false)
            publishDiagnostics()
        }
    }

    /**
     * Multi-port fallback:
     *  1. Try direct open across candidate serial devices (configuring 921600 8N1 raw without root if permitted).
     *  2. Only if direct access is denied, fall back to Magisk `su` (`chmod 666` + `stty`), then re-try direct open.
     *  3. Final fallback: stream via `su` `cat <port>`.
     */
    private fun openBestSerialPort(): Pair<String, InputStream>? {
        val existingPorts = CANDIDATE_PORTS.filter { path ->
            try {
                File(path).exists()
            } catch (_: Exception) {
                false
            }
        }.ifEmpty { listOf(CANDIDATE_PORTS.first()) }

        // Pass 1: Direct open without root
        for (path in existingPorts) {
            val direct = tryOpenDirect(path, configureDirect = true)
            if (direct != null) return path to direct
        }

        // Pass 2: Root fallback (chmod 666 + 921600 8N1 raw), then try direct open again
        for (path in existingPorts) {
            configurePortViaSu(path)
            val direct = tryOpenDirect(path, configureDirect = false)
            if (direct != null) return path to direct
        }

        // Pass 3: Root cat stream fallback (if SELinux blocks direct app open even after chmod)
        for (path in existingPorts) {
            val viaSu = openViaSu(path)
            if (viaSu != null) return path to viaSu
        }

        return null
    }

    private fun tryOpenDirect(path: String, configureDirect: Boolean): InputStream? {
        return try {
            val dev = File(path)
            if (!dev.exists() || !dev.canRead()) return null
            if (configureDirect) {
                try {
                    Runtime.getRuntime().exec(
                        arrayOf("stty", "-F", path, "921600", "cs8", "-cstopb", "-parenb", "raw", "-echo", "-crtscts")
                    ).waitFor()
                } catch (_: Exception) {
                    // Best-effort non-root stty; su pass handles it if denied
                }
            }
            val stream = FileInputStream(dev)
            Log.i(TAG, "Opened $path directly")
            stream
        } catch (e: Exception) {
            Log.w(TAG, "Direct open denied on $path: ${e.message}")
            null
        }
    }

    private fun configurePortViaSu(path: String) {
        try {
            val cmd = "chmod 666 $path 2>/dev/null; stty -F $path 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null"
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            proc.waitFor()
        } catch (e: Exception) {
            Log.w(TAG, "su port setup skipped for $path: ${e.message}")
        }
    }

    private fun openViaSu(path: String): InputStream? {
        return try {
            val cmd = "stty -F $path 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null; cat $path"
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            suProcess = proc
            Log.i(TAG, "Opened $path via su")
            proc.inputStream
        } catch (e: Exception) {
            Log.e(TAG, "su open failed on $path", e)
            null
        }
    }

    /** On older `Di`/`Ds` integer firmware, poll controller health (`Ch\n\r`) every 30 seconds. */
    private fun maybeSendV1HealthQuery() {
        if (protocolMode != SerialProtocolMode.V1_INTEGER || replaying.get() || streamPausedForSleep) return
        val nowMono = SystemClock.elapsedRealtime()
        if (lastHealthQueryMonoMs == 0L || nowMono - lastHealthQueryMonoMs >= HEALTH_QUERY_INTERVAL_MS) {
            lastHealthQueryMonoMs = nowMono
            sendCommand("Ch")
        }
    }

    // --- Packet Parsing, Validation & Derived Metrics ---

    internal fun handleLine(line: String, profileName: String) {
        if (line.isEmpty()) return
        val parts = line.split(' ').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return
        val head = parts[0]

        // Auto-detect older uppercase Di/Ds integer dialect vs newer lowercase di2/ds2 float dialect
        if (head == "Di") {
            if (protocolMode != SerialProtocolMode.V1_INTEGER) {
                protocolMode = SerialProtocolMode.V1_INTEGER
                lastHealthQueryMonoMs = 0L
                publishDiagnostics()
            }
            handleV1DataPacket(parts, line, profileName)
            return
        }
        if (head == "Ds") {
            if (protocolMode != SerialProtocolMode.V1_INTEGER) {
                protocolMode = SerialProtocolMode.V1_INTEGER
                lastHealthQueryMonoMs = 0L
                publishDiagnostics()
            }
            handleV1StrokePacket(parts, line, profileName)
            return
        }

        when (head.lowercase()) {
            "rl" -> {
                // rl <N> confirmation echo from Cl <drag> / Ql
                val confirmed = parseValidDouble(parts.getOrNull(1), -500.0, 500.0)
                if (confirmed == null) {
                    corruptFrames++
                    publishDiagnostics()
                    return
                }
                val dragVal = abs(confirmed)
                if (dragVal in 50.0..300.0) {
                    confirmedBrakeDrag = Math.round(dragVal).toInt()
                    dragConfirmed = (pendingDragTarget < 0 || abs(confirmedBrakeDrag - pendingDragTarget) <= 2)
                    onDragFactor(dragVal)
                    publishDiagnostics()
                } else {
                    corruptFrames++
                }
                onRawLine(line)
            }

            "rv", "rh", "rs", "rm" -> {
                onRawLine(line)
            }

            "dd" -> {
                // dd <dragFactor> <val2> <val3>
                val rawDrag = parseValidDouble(parts.getOrNull(1), -500.0, 500.0)
                if (rawDrag == null) {
                    corruptFrames++
                    return
                }
                val absDrag = abs(rawDrag)
                if (absDrag in 40.0..350.0) {
                    // Only override UI drag from coast-down dd if we don't have a freshly confirmed Cl/Ql echo
                    if (!dragConfirmed) {
                        onDragFactor(absDrag)
                    }
                } else {
                    corruptFrames++
                }
                onRawLine(line)
            }

            "ds2" -> {
                if (protocolMode != SerialProtocolMode.V2_FLOAT) {
                    protocolMode = SerialProtocolMode.V2_FLOAT
                    publishDiagnostics()
                }
                handleV2StrokePacket(parts, line, profileName)
            }

            "di2" -> {
                if (protocolMode != SerialProtocolMode.V2_FLOAT) {
                    protocolMode = SerialProtocolMode.V2_FLOAT
                    publishDiagnostics()
                }
                handleV2DataPacket(parts, line, profileName)
            }
        }
    }

    private fun handleV2DataPacket(parts: List<String>, line: String, profileName: String) {
        // di2 <deltaMeters> <handleForce> <driveWatts> <handlePosM> <sampleIdx>
        val nowMono = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()

        val deltaMeters = parseValidDouble(parts.getOrNull(1), -0.05, 500_000.0)
        val handleForce = parseValidDouble(parts.getOrNull(2), -2000.0, 5000.0)
        val driveWatts = parseValidDouble(parts.getOrNull(3), -20.0, 2500.0)
        val handlePosM = parseValidDouble(parts.getOrNull(4), -1.0, 4.0)
        val sampleIdx = parts.getOrNull(5)?.toLongOrNull()

        if (deltaMeters == null || handleForce == null || driveWatts == null) {
            corruptFrames++
            return
        }

        // Validate sample index integrity (dropped / duplicate / out-of-order)
        val integrityOk = trackSampleIntegrity(sampleIdx, nowMono)
        val dtPacketSec = if (lastPacketMonoMs > 0L) {
            ((nowMono - lastPacketMonoMs) / 1000.0).coerceIn(0.002, 0.25)
        } else {
            1.0 / estimatedSampleRateHz
        }
        lastPacketMonoMs = nowMono

        val cleanDriveWatts = driveWatts.coerceAtLeast(0.0)
        val pullingSample = cleanDriveWatts >= 2.5 || abs(handleForce) >= 3.0
        if (pullingSample) {
            lastDriveSeenMonoMs = nowMono
        }
        lastInstantDriveWatts = cleanDriveWatts.toFloat()

        // Update real-time handle calibration, catch/finish phase detection & stroke peak watts
        updateLiveStrokePhase(
            handlePosM = handlePosM,
            pullingSample = pullingSample,
            driveWatts = cleanDriveWatts,
            sampleIdx = sampleIdx,
            nowMono = nowMono
        )

        // Stream ~120 Hz force-curve sample directly into StrokeIqEngine (including rawPosM in meters for clutch-slip calibration!)
        LiveTelemetryBus.emitDriveForceSample(
            posNorm = latestHandlePosNorm,
            force = handleForce.toFloat(),
            driveWatts = lastInstantDriveWatts,
            isDriving = isDrivingNow,
            strokeCount = strokeCount,
            nowMs = nowWall,
            rawPosM = handlePosM?.toFloat() ?: Float.NaN
        )

        // Publish 60 Hz handle state for silky 1:1 oar & craft animation without allocations
        if (nowMono - lastHandleEmitMonoMs >= 16L) {
            lastHandleEmitMonoMs = nowMono
            LiveTelemetryBus.publishHandle(
                posNorm = latestHandlePosNorm,
                isDriving = isDrivingNow,
                driveWatts = lastInstantDriveWatts,
                strokeCount = strokeCount,
                nowMs = nowWall
            )
        }

        // Distance protection: reject impossible single-sample jumps and duplicate/out-of-order packets
        if (integrityOk) {
            if (deltaMeters < -0.001) {
                corruptFrames++
            } else if (deltaMeters > MAX_SINGLE_SAMPLE_DELTA_M) {
                // Reject impossible single-sample spike (> 0.35 m in ~8ms = > 42 m/s!)
                corruptFrames++
            } else if (deltaMeters > 0.0001) {
                estimatedDistanceM += deltaMeters
                windowDistanceM += deltaMeters
            }

            if (cleanDriveWatts > windowPeakDriveWatts) {
                windowPeakDriveWatts = cleanDriveWatts
            }

            // Per-packet calorie & active-watt accumulation using true continuous ergometer pace power
            // (2.80 * v^3 matches the /500m split without raw 8ms pull-phase spikes inflating Avg W!)
            val paceWatts = if (smoothedSpeedMps >= 0.4) {
                (2.80 * smoothedSpeedMps * smoothedSpeedMps * smoothedSpeedMps).coerceIn(0.0, 1500.0)
            } else if (lastStrokeWatts >= 5.0 && strokePhase != StrokePhase.IDLE) {
                lastStrokeWatts.coerceIn(0.0, 1500.0)
            } else {
                0.0
            }
            accumulateCaloriesAndAvgWatts(paceWatts, dtPacketSec)
        }

        // Emit smooth UI metrics at ~10 Hz
        if (nowMono - lastDi2EmitMonoMs >= 100L) {
            val dtSec = if (lastDi2EmitMonoMs > 0L) {
                ((nowMono - lastDi2EmitMonoMs) / 1000.0).coerceIn(0.05, 0.5)
            } else {
                0.1
            }
            updateSmoothedSpeedAndWatts(dtSec, nowMono)
            windowDistanceM = 0.0
            windowPeakDriveWatts = 0.0
            lastDi2EmitMonoMs = nowMono

            onRawLine(line)
            publishMetrics(nowMono, nowWall, profileName)
            publishDiagnostics()
        }
    }

    private fun handleV2StrokePacket(parts: List<String>, line: String, profileName: String) {
        // ds2 <catchPosM> <finishPosM> <strokeDistM> <strokeAvgWatts> <startIdx> <endIdx> <strokeCount>
        onRawLine(line)
        val nowMono = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()

        val dsCatch = parseValidDouble(parts.getOrNull(1), -1.0, 4.0)
        val dsFinish = parseValidDouble(parts.getOrNull(2), -1.0, 4.0)
        val dsDist = parseValidDouble(parts.getOrNull(3), 0.0, 500_000.0)
        val dsWatts = parseValidDouble(parts.getOrNull(4), 0.0, 2500.0)
        val startIdx = parts.getOrNull(5)?.toLongOrNull()
        val endIdx = parts.getOrNull(6)?.toLongOrNull()
        val rawCount = parts.getOrNull(7)?.toIntOrNull()

        if (dsCatch != null && dsFinish != null) {
            val len = abs(dsFinish - dsCatch)
            if (len in 0.15..2.30) {
                strokeLengthM = len
                catchHandlePos = if (catchHandlePos.isNaN()) dsCatch else catchHandlePos * 0.4 + dsCatch * 0.6
                finishHandlePos = if (finishHandlePos.isNaN()) dsFinish else finishHandlePos * 0.4 + dsFinish * 0.6
            }
        }

        // Compute drive & recovery timing from brake sample index deltas
        if (startIdx != null && endIdx != null) {
            val driveSamples = idxDelta(startIdx, endIdx)
            if (driveSamples in 10..600) {
                driveTimeSec = driveSamples / estimatedSampleRateHz
            }
            if (prevStrokeEndIdx >= 0L) {
                val recSamples = idxDelta(prevStrokeEndIdx, startIdx)
                if (recSamples in 10..1200) {
                    recoveryTimeSec = recSamples / estimatedSampleRateHz
                }
            }
            prevStrokeEndIdx = endIdx
        }

        // Distance counter reset resilience (if brake reports cumulative distance in ds2 and resets mid-row)
        if (dsDist != null && dsDist > 15.0) {
            applyCumulativeDistanceSample(dsDist)
        }

        if (dsWatts != null && dsWatts in 1.0..1500.0) {
            lastStrokeWatts = dsWatts
            heldStrokePeakWatts = dsWatts
            if (dsWatts.toInt() > sessionPeakWatts) {
                sessionPeakWatts = dsWatts.toInt()
            }
        }

        updateMonotonicSpmAndStrokeCount(rawCount, nowMono)
        onStrokeCount(strokeCount)
        publishMetrics(nowMono, nowWall, profileName)
        publishDiagnostics()
    }

    // --- Older Integer Protocol (`Di`/`Ds`) with Flywheel Deceleration Model ---

    private fun handleV1DataPacket(parts: List<String>, line: String, profileName: String) {
        // Older integer format: Di <flywheelPosOrDelta> <handlePosTicks> <forceOrVel> <sampleIdx>
        val nowMono = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()

        val col1 = parts.getOrNull(1)?.toLongOrNull()
        val col2 = parts.getOrNull(2)?.toLongOrNull()
        val col3 = parts.getOrNull(3)?.toLongOrNull()
        val sampleIdx = parts.getOrNull(4)?.toLongOrNull() ?: parts.getOrNull(3)?.toLongOrNull()

        if (col1 == null || col2 == null) {
            corruptFrames++
            return
        }

        val integrityOk = trackSampleIntegrity(sampleIdx, nowMono)
        val dtSec = if (lastPacketMonoMs > 0L) {
            ((nowMono - lastPacketMonoMs) / 1000.0).coerceIn(0.002, 0.25)
        } else {
            1.0 / estimatedSampleRateHz
        }
        lastPacketMonoMs = nowMono

        // Normalize handle position ticks (typical older encoder counts ~0..1500 mm or ticks)
        val handlePosM = (col2 / 1000.0).coerceIn(-0.5, 3.0)

        // Flywheel angular velocity (rad/s) from encoder ticks
        val omega = if (v1PrevFlywheelPos != Long.MIN_VALUE) {
            val dTicks = col1 - v1PrevFlywheelPos
            when {
                dTicks in 0..5000 -> (dTicks * V1_RAD_PER_TICK) / dtSec
                dTicks < 0 && col1 in 0..500 -> {
                    // Counter wrap/reset on older controller
                    distanceResets++
                    v1PrevOmega
                }
                else -> {
                    corruptFrames++
                    v1PrevOmega
                }
            }
        } else {
            0.0
        }
        v1PrevFlywheelPos = col1

        // Flywheel deceleration drag estimation during coast-down (when angular velocity is decreasing)
        val dOmegaDt = (omega - v1PrevOmega) / dtSec
        val driving = (col3 != null && col3 > 15L) || dOmegaDt > 2.5
        if (!driving && omega > 10.0 && dOmegaDt < -0.5 && dOmegaDt > -400.0) {
            // Deceleration model: -d(omega)/dt = (k / I) * omega^2 -> dragFactor scaled to 50..300
            val kOverI = (-dOmegaDt) / (omega * omega)
            val estDrag = (kOverI * V1_DRAG_SCALE).coerceIn(50.0, 300.0)
            v1EstimatedDrag = v1EstimatedDrag * 0.90 + estDrag * 0.10
            v1CoastDecelSamples++
            if (v1CoastDecelSamples % 30 == 0 && !dragConfirmed) {
                onDragFactor(v1EstimatedDrag)
            }
        }

        // Convert flywheel speed + drag into boat velocity, distance, power & calories
        val effectiveDrag = if (confirmedBrakeDrag in 50..300) confirmedBrakeDrag.toDouble() else v1EstimatedDrag
        val dragNorm = (effectiveDrag / 104.0).coerceIn(0.45, 3.0)
        val instPower = if (omega > 1.5) {
            val coastPower = V1_FLYWHEEL_K * dragNorm * omega * omega * omega
            val accelPower = if (dOmegaDt > 0.0) V1_FLYWHEEL_INERTIA * omega * dOmegaDt else 0.0
            (coastPower + accelPower).coerceIn(0.0, 1500.0)
        } else {
            0.0
        }
        val instSpeedMps = if (instPower >= 1.0) {
            Math.cbrt(instPower / 2.80).coerceIn(0.0, 8.5)
        } else {
            0.0
        }
        v1PrevOmega = omega

        if (driving) {
            lastDriveSeenMonoMs = nowMono
        }
        lastInstantDriveWatts = instPower.toFloat()

        updateLiveStrokePhase(
            handlePosM = handlePosM,
            pullingSample = driving,
            driveWatts = if (driving) instPower else 0.0,
            sampleIdx = sampleIdx,
            nowMono = nowMono
        )

        // Stream force-curve sample for older Di/Ds firmware as well
        LiveTelemetryBus.emitDriveForceSample(
            posNorm = latestHandlePosNorm,
            force = if (driving) instPower.toFloat() else 0f,
            driveWatts = lastInstantDriveWatts,
            isDriving = isDrivingNow,
            strokeCount = strokeCount,
            nowMs = nowWall,
            rawPosM = handlePosM.toFloat()
        )

        if (nowMono - lastHandleEmitMonoMs >= 16L) {
            lastHandleEmitMonoMs = nowMono
            LiveTelemetryBus.publishHandle(
                posNorm = latestHandlePosNorm,
                isDriving = isDrivingNow,
                driveWatts = lastInstantDriveWatts,
                strokeCount = strokeCount,
                nowMs = nowWall
            )
        }

        if (integrityOk) {
            val deltaM = instSpeedMps * dtSec
            if (deltaM in 0.0001..MAX_SINGLE_SAMPLE_DELTA_M) {
                estimatedDistanceM += deltaM
                windowDistanceM += deltaM
            }
            if (driving && instPower > windowPeakDriveWatts) {
                windowPeakDriveWatts = instPower
            }
            accumulateCaloriesAndAvgWatts(instPower, dtSec)
        }

        if (nowMono - lastDi2EmitMonoMs >= 100L) {
            val windowDt = if (lastDi2EmitMonoMs > 0L) {
                ((nowMono - lastDi2EmitMonoMs) / 1000.0).coerceIn(0.05, 0.5)
            } else {
                0.1
            }
            updateSmoothedSpeedAndWatts(windowDt, nowMono)
            windowDistanceM = 0.0
            windowPeakDriveWatts = 0.0
            lastDi2EmitMonoMs = nowMono

            onRawLine(line)
            publishMetrics(nowMono, nowWall, profileName)
            publishDiagnostics()
        }
    }

    private fun handleV1StrokePacket(parts: List<String>, line: String, profileName: String) {
        // Older integer stroke packet: Ds <catchTicks> <finishTicks> <strokeDistCm?> <startIdx?> <endIdx?> <count?>
        onRawLine(line)
        val nowMono = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()

        val c1 = parts.getOrNull(1)?.toLongOrNull()
        val c2 = parts.getOrNull(2)?.toLongOrNull()
        if (c1 != null && c2 != null) {
            val lenM = abs(c2 - c1) / 1000.0
            if (lenM in 0.15..2.30) {
                strokeLengthM = lenM
            }
        }
        val startIdx = parts.getOrNull(4)?.toLongOrNull()
        val endIdx = parts.getOrNull(5)?.toLongOrNull()
        if (startIdx != null && endIdx != null) {
            val driveSamples = idxDelta(startIdx, endIdx)
            if (driveSamples in 10..600) driveTimeSec = driveSamples / estimatedSampleRateHz
            if (prevStrokeEndIdx >= 0L) {
                val recSamples = idxDelta(prevStrokeEndIdx, startIdx)
                if (recSamples in 10..1200) recoveryTimeSec = recSamples / estimatedSampleRateHz
            }
            prevStrokeEndIdx = endIdx
        }
        val rawCount = parts.getOrNull(6)?.toIntOrNull()
        updateMonotonicSpmAndStrokeCount(rawCount, nowMono)
        onStrokeCount(strokeCount)
        publishMetrics(nowMono, nowWall, profileName)
        publishDiagnostics()
    }

    // --- Live Catch/Finish Phase Detection, Peak Watt Hold & Integrity Helpers ---

    private fun updateLiveStrokePhase(
        handlePosM: Double?,
        pullingSample: Boolean,
        driveWatts: Double,
        sampleIdx: Long?,
        nowMono: Long
    ) {
        var movingTowardFinish = false

        if (handlePosM != null) {
            if (catchHandlePos.isNaN()) {
                catchHandlePos = handlePosM
                finishHandlePos = handlePosM + 1.05
            }
            if (!pullingSample && nowMono - lastDriveSeenMonoMs > 260L) {
                if (finishHandlePos >= catchHandlePos) {
                    if (handlePosM < catchHandlePos) catchHandlePos = handlePosM
                } else {
                    if (handlePosM > catchHandlePos) catchHandlePos = handlePosM
                }
            } else if (pullingSample) {
                val distFromCatch = abs(handlePosM - catchHandlePos)
                val curSpan = abs(finishHandlePos - catchHandlePos)
                if (distFromCatch > 0.12 && (curSpan < 0.25 || distFromCatch > curSpan)) {
                    finishHandlePos = handlePosM
                } else if (!prevRawHandlePos.isNaN()) {
                    val deltaPos = handlePosM - prevRawHandlePos
                    if (abs(deltaPos) > 0.008) {
                        val pullSign = if (deltaPos > 0.0) 1.0 else -1.0
                        val curSign = if (finishHandlePos >= catchHandlePos) 1.0 else -1.0
                        if (pullSign != curSign && curSpan < 0.4) {
                            finishHandlePos = catchHandlePos + pullSign * 1.05
                        }
                    }
                }
            }

            val signedSpan = finishHandlePos - catchHandlePos
            val safeSpan = if (abs(signedSpan) >= 0.25) signedSpan else if (signedSpan >= 0.0) 1.05 else -1.05
            latestHandlePosNorm = ((handlePosM - catchHandlePos) / safeSpan).toFloat().coerceIn(0f, 1f)

            if (!prevRawHandlePos.isNaN()) {
                val signedDelta = (handlePosM - prevRawHandlePos) * (if (safeSpan >= 0.0) 1.0 else -1.0)
                filteredHandleVel = filteredHandleVel * 0.65 + signedDelta * 0.35
                movingTowardFinish = filteredHandleVel > 0.0022
            }
            prevRawHandlePos = handlePosM
        }

        val wasDriving = isDrivingNow
        isDrivingNow = pullingSample || (nowMono - lastDriveSeenMonoMs <= 140L && movingTowardFinish)

        // Real-time Catch & Finish transition detection directly from handle motion + drive force
        if (isDrivingNow && !wasDriving) {
            // CATCH transition (start of new drive)
            strokePhase = StrokePhase.CATCH
            currentStrokePeakWatts = driveWatts
            if (handlePosM != null) liveCatchPosM = handlePosM
            if (sampleIdx != null) {
                if (liveFinishSampleIdx >= 0L) {
                    val recSamples = idxDelta(liveFinishSampleIdx, sampleIdx)
                    if (recSamples in 10..1200) {
                        recoveryTimeSec = recSamples / estimatedSampleRateHz
                    }
                }
                liveCatchSampleIdx = sampleIdx
            }
        } else if (isDrivingNow) {
            // Active DRIVE phase — track live peak drive watts for this stroke
            strokePhase = StrokePhase.DRIVE
            if (driveWatts > currentStrokePeakWatts) {
                currentStrokePeakWatts = driveWatts
            }
            if (currentStrokePeakWatts > heldStrokePeakWatts) {
                heldStrokePeakWatts = currentStrokePeakWatts
            }
        } else if (wasDriving) {
            // FINISH transition (end of drive -> hold stroke peak envelope, while sessionPeakWatts tracks smoothed/ds2 watts)
            strokePhase = StrokePhase.FINISH
            if (currentStrokePeakWatts >= 5.0) {
                heldStrokePeakWatts = currentStrokePeakWatts
            }
            if (handlePosM != null) {
                liveFinishPosM = handlePosM
                if (!liveCatchPosM.isNaN()) {
                    val len = abs(liveFinishPosM - liveCatchPosM)
                    if (len in 0.15..2.30) strokeLengthM = len
                }
            }
            if (sampleIdx != null) {
                if (liveCatchSampleIdx >= 0L) {
                    val drvSamples = idxDelta(liveCatchSampleIdx, sampleIdx)
                    if (drvSamples in 10..600) {
                        driveTimeSec = drvSamples / estimatedSampleRateHz
                    }
                }
                liveFinishSampleIdx = sampleIdx
            }
        } else {
            // RECOVERY or IDLE
            val idleSinceDriveMs = if (lastDriveSeenMonoMs > 0L) nowMono - lastDriveSeenMonoMs else Long.MAX_VALUE
            strokePhase = if (idleSinceDriveMs <= 5000L) StrokePhase.RECOVERY else StrokePhase.IDLE
            if (strokePhase == StrokePhase.IDLE) {
                heldStrokePeakWatts = 0.0
                currentStrokePeakWatts = 0.0
            }
        }
    }

    private fun updateSmoothedSpeedAndWatts(dtSec: Double, nowMono: Long) {
        val instantSpeedMps = windowDistanceM / dtSec
        smoothedSpeedMps = if (smoothedSpeedMps <= 0.05) {
            instantSpeedMps
        } else {
            smoothedSpeedMps * 0.65 + instantSpeedMps * 0.35
        }
        if (smoothedSpeedMps < 0.05) smoothedSpeedMps = 0.0

        // Drop SPM cleanly to 0 if no stroke for > 5 seconds (monotonic clock)
        if (lastStrokeMonoMs > 0L && nowMono - lastStrokeMonoMs > 5000L) {
            currentSpm = 0
        }

        // Use smooth split-consistent ergometer power (2.80 * v^3) blended with verified per-stroke
        // ds2 average watts so raw 8ms handle spikes never blow up live power or Peak Watts!
        val cruiseWatts = if (smoothedSpeedMps >= 0.25) {
            (2.80 * smoothedSpeedMps * smoothedSpeedMps * smoothedSpeedMps).coerceIn(10.0, 1500.0)
        } else {
            0.0
        }
        val smoothStrokeWatts = when {
            strokePhase == StrokePhase.IDLE && cruiseWatts < 10.0 -> 0.0
            cruiseWatts >= 10.0 && lastStrokeWatts >= 10.0 -> (cruiseWatts * 0.65 + lastStrokeWatts * 0.35)
            cruiseWatts >= 10.0 -> cruiseWatts
            lastStrokeWatts >= 10.0 -> lastStrokeWatts
            else -> 0.0
        }
        val displayWatts = smoothStrokeWatts.toInt().coerceIn(0, 1500)
        estimatedWatts = displayWatts
        if (displayWatts > sessionPeakWatts) {
            sessionPeakWatts = displayWatts
        }
    }

    private fun accumulateCaloriesAndAvgWatts(packetWatts: Double, dtSec: Double) {
        if (packetWatts < 5.0 || dtSec <= 0.0) return
        // Standard rowing ergometer calorie formula: kcal/hr = 4 * watts + 300
        val deltaKcal = ((4.0 * packetWatts + 300.0) / 3600.0) * dtSec
        if (deltaKcal.isFinite() && deltaKcal > 0.0 && deltaKcal < 1.0) {
            totalCalories += deltaKcal
        }
        activeWattsSum += packetWatts * dtSec
        activeWattsDurationSec += dtSec
    }

    private fun applyCumulativeDistanceSample(rawCumDistM: Double) {
        if (!rawCumDistM.isFinite() || rawCumDistM < 0.0) {
            corruptFrames++
            return
        }
        // Detect brake cumulative distance counter reset to 0 mid-row
        if (lastRawCumulativeDistM > 20.0 && rawCumDistM + 5.0 < lastRawCumulativeDistM) {
            cumulativeDistOffsetM += lastRawCumulativeDistM
            distanceResets++
            Log.w(TAG, "Detected distance counter reset ($lastRawCumulativeDistM -> $rawCumDistM), offset=$cumulativeDistOffsetM")
        }
        lastRawCumulativeDistM = rawCumDistM
        val seamlessTotal = cumulativeDistOffsetM + rawCumDistM
        if (seamlessTotal > estimatedDistanceM && (seamlessTotal - estimatedDistanceM) < 40.0) {
            estimatedDistanceM = seamlessTotal
        }
    }

    private fun updateMonotonicSpmAndStrokeCount(rawCount: Int?, nowMono: Long) {
        if (rawCount != null && rawCount > strokeCount) {
            strokeCount = rawCount
        } else {
            strokeCount += 1
        }
        if (lastStrokeMonoMs > 0L) {
            val deltaSec = (nowMono - lastStrokeMonoMs) / 1000.0
            if (deltaSec in 0.8..8.0) {
                val instantSpm = (60.0 / deltaSec).coerceIn(0.0, 65.0)
                currentSpm = if (currentSpm == 0) {
                    Math.round(instantSpm).toInt()
                } else {
                    Math.round(currentSpm * 0.35 + instantSpm * 0.65).toInt()
                }
            }
        }
        lastStrokeMonoMs = nowMono
    }

    /**
     * Tracks sampleIdx integrity (dropped / duplicate / out-of-order) and adapts sample rate.
     * Returns false for duplicate or out-of-order samples so distance/calories aren't double-counted.
     */
    private fun trackSampleIntegrity(sampleIdx: Long?, nowMono: Long): Boolean {
        totalSamples++
        if (sampleIdx == null) return true
        if (lastSampleIdx < 0L) {
            lastSampleIdx = sampleIdx
            return true
        }
        val rawDiff = sampleIdx - lastSampleIdx
        // Allow clean 16-bit (65536) counter wraparound
        val diff = if (rawDiff < -60_000L) rawDiff + 65_536L else rawDiff
        return when {
            diff == 0L -> {
                duplicateSamples++
                false
            }
            diff < 0L -> {
                outOfOrderSamples++
                false
            }
            diff > 1L -> {
                if (diff < 10_000L) {
                    droppedSamples += (diff - 1L)
                }
                lastSampleIdx = sampleIdx
                true
            }
            else -> {
                // Smoothly track true hardware sample rate (~120 Hz nominal)
                if (lastPacketMonoMs > 0L) {
                    val dtMs = nowMono - lastPacketMonoMs
                    if (dtMs in 3L..30L) {
                        val instHz = 1000.0 / dtMs
                        estimatedSampleRateHz = (estimatedSampleRateHz * 0.96 + instHz * 0.04).coerceIn(60.0, 240.0)
                    }
                }
                lastSampleIdx = sampleIdx
                true
            }
        }
    }

    private fun idxDelta(startIdx: Long, endIdx: Long): Long {
        val d = endIdx - startIdx
        return if (d < -60_000L) d + 65_536L else d
    }

    private fun parseValidDouble(token: String?, minVal: Double, maxVal: Double): Double? {
        val v = token?.toDoubleOrNull() ?: return null
        if (!v.isFinite()) return null
        if (v < minVal || v > maxVal) return null
        return v
    }

    private fun publishMetrics(nowMono: Long, nowWall: Long, profileName: String) {
        val elapsedSec = if (sessionStartMonoMs > 0L) {
            ((nowMono - sessionStartMonoMs) / 1000.0).coerceAtLeast(0.0)
        } else {
            0.0
        }
        val splitSec = if (smoothedSpeedMps >= 0.4) {
            (500.0 / smoothedSpeedMps).coerceIn(75.0, 420.0)
        } else {
            0.0
        }
        val avgSplitSec = if (estimatedDistanceM >= 10.0 && elapsedSec >= 3.0) {
            (elapsedSec / (estimatedDistanceM / 500.0)).coerceIn(60.0, 420.0)
        } else {
            0.0
        }
        val sessionAvgWatts = if (activeWattsDurationSec >= 0.5) {
            (activeWattsSum / activeWattsDurationSec).toInt().coerceIn(0, 1500)
        } else {
            0
        }
        val drRatio = if (driveTimeSec >= 0.1 && recoveryTimeSec >= 0.1) {
            (recoveryTimeSec / driveTimeSec).coerceIn(0.3, 6.0)
        } else {
            0.0
        }

        LiveTelemetryBus.publish(
            RowingMetrics(
                distanceMeters = estimatedDistanceM,
                goalDistanceMeters = 2000.0,
                splitSecondsPer500m = splitSec,
                avgSplitSecondsPer500m = avgSplitSec,
                watts = estimatedWatts,
                avgWatts = sessionAvgWatts,
                peakWatts = sessionPeakWatts,
                strokePeakWatts = heldStrokePeakWatts.toInt().coerceIn(0, 1500),
                calories = totalCalories,
                spm = currentSpm,
                elapsedSeconds = elapsedSec,
                profileName = profileName,
                source = RowingMetrics.Source.CATCH_LIVE,
                timestampMs = nowWall,
                handlePosNorm = latestHandlePosNorm,
                isDriving = isDrivingNow,
                driveTimeSec = driveTimeSec,
                recoveryTimeSec = recoveryTimeSec,
                driveRecoveryRatio = drRatio,
                strokeLengthM = strokeLengthM,
                strokePhase = strokePhase
            )
        )
    }

    private fun publishDiagnostics() {
        LiveTelemetryBus.publishDiagnostics(
            SerialDiagnostics(
                protocol = protocolMode,
                activePort = activePortPath,
                confirmedDrag = confirmedBrakeDrag,
                pendingDrag = pendingDragTarget,
                dragConfirmed = dragConfirmed,
                totalSamples = totalSamples,
                droppedSamples = droppedSamples,
                duplicateSamples = duplicateSamples,
                outOfOrderSamples = outOfOrderSamples,
                corruptFrames = corruptFrames,
                distanceResets = distanceResets,
                recording = recording,
                replaying = replaying.get(),
                recordedLines = recordedLines,
                activeLogName = if (replaying.get()) activeReplayName else (recordFile?.name ?: "")
            )
        )
    }

    companion object {
        private const val TAG = "RowDeckSerial"
        private val CANDIDATE_PORTS = listOf(
            "/dev/ttyS1",
            "/dev/ttyMT1",
            "/dev/ttyS0",
            "/dev/ttyS2",
            "/dev/ttyUSB0",
            "/dev/ttyACM0"
        )
        private const val DEFAULT_SAMPLE_RATE_HZ = 120.0
        private const val MAX_SINGLE_SAMPLE_DELTA_M = 0.35
        private const val HEALTH_QUERY_INTERVAL_MS = 30_000L

        // Older integer Di/Ds flywheel deceleration constants
        private const val V1_RAD_PER_TICK = 0.0085
        private const val V1_DRAG_SCALE = 1100.0
        private const val V1_FLYWHEEL_K = 0.00018
        private const val V1_FLYWHEEL_INERTIA = 0.095
    }
}
