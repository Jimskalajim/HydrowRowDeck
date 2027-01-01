package com.jimyvon.rowdeck.system

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Self-contained rooted-console setup, companion app installer (SmartTube & Aurora Store),
 * and GitHub Releases 1-tap self-updater for RowDeck.
 *
 * Allows a user with a freshly rooted Android 10 serial rowing console to simply download
 * RowDeck.apk on the console, tap Install, grant Magisk superuser access, and complete
 * permissions, /dev/ttyS1 boot persistence, optional companion apps, and future updates
 * with zero PC or terminal commands.
 */
object ConsoleSetupManager {

    private const val ROWDECK_PKG = "com.jimyvon.rowdeck"
    private const val ROWDECK_RELEASE_API = "https://api.github.com/repos/Jimskalajim/RowDeck/releases/latest"
    private const val SMARTTUBE_RELEASE_API = "https://api.github.com/repos/yuliskov/SmartTube/releases/latest"
    private const val AURORA_FDROID_API = "https://f-droid.org/api/v1/packages/com.aurora.store"
    private const val USER_AGENT = "RowDeck-Android-Updater"

    data class SetupStatus(
        val hasRoot: Boolean,
        val overlayGranted: Boolean,
        val locationGranted: Boolean,
        val serialBootScriptInstalled: Boolean,
        val isDefaultHome: Boolean,
        val smartTubeInstalled: Boolean,
        val auroraStoreInstalled: Boolean
    ) {
        val coreReady: Boolean
            get() = overlayGranted && locationGranted && serialBootScriptInstalled
    }

    data class ReleaseInfo(
        val tagName: String,
        val versionName: String,
        val releaseNotes: String,
        val apkUrl: String,
        val apkName: String,
        val apkSizeBytes: Long,
        val isNewer: Boolean
    )

    fun isOverlayGranted(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isLocationGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun isDefaultHomeLauncher(context: Context): Boolean {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            resolved?.activityInfo?.packageName == context.packageName
        } catch (_: Throwable) {
            false
        }
    }

    fun isSmartTubeInstalled(context: Context): Boolean {
        val pkgs = listOf(
            "org.smarttube.stable",
            "org.smarttube.beta",
            "com.teamsmart.videomanager.tv",
            "com.liskovsoft.smarttubetv.beta"
        )
        return pkgs.any { isPackageInstalled(context, it) }
    }

    fun isAuroraStoreInstalled(context: Context): Boolean =
        isPackageInstalled(context, "com.aurora.store")

    private fun isPackageInstalled(context: Context, pkg: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun inspectStatusAsync(context: Context, onResult: (SetupStatus) -> Unit) {
        val appCtx = context.applicationContext
        Thread({
            val rootOk = runSuCommand("id").second.contains("uid=0")
            val scriptOk = if (rootOk) {
                runSuCommand("[ -f /data/adb/service.d/99-rowdeck-serial.sh ] && echo YES || echo NO").second.contains("YES")
            } else {
                false
            }
            val status = SetupStatus(
                hasRoot = rootOk,
                overlayGranted = isOverlayGranted(appCtx),
                locationGranted = isLocationGranted(appCtx),
                serialBootScriptInstalled = scriptOk,
                isDefaultHome = isDefaultHomeLauncher(appCtx),
                smartTubeInstalled = isSmartTubeInstalled(appCtx),
                auroraStoreInstalled = isAuroraStoreInstalled(appCtx)
            )
            onResult(status)
        }, "RowDeckSetupCheck").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Runs complete 1-tap console setup via Magisk `su`:
     *  - Grants Ghost HUD overlay & BLE Heart Rate permissions
     *  - Enables Bluetooth
     *  - Installs standalone /data/adb/service.d/99-rowdeck-serial.sh boot script
     *  - Configures idle sleep timers
     *  - Optionally sets RowDeck as the default Home launcher
     */
    fun runOneTapConsoleSetup(
        setAsHomeLauncher: Boolean,
        onProgress: (String) -> Unit,
        onDone: (Boolean, String) -> Unit
    ) {
        Thread({
            onProgress("Checking Magisk root access...")
            val (rootCode, rootOut) = runSuCommand("id")
            if (rootCode != 0 || !rootOut.contains("uid=0")) {
                onDone(false, "Magisk root access was denied or unavailable. Open Magisk and grant Superuser to RowDeck, then try again.")
                return@Thread
            }

            onProgress("Granting Ghost HUD overlay & BLE Heart Rate permissions...")
            runSuCommand("appops set $ROWDECK_PKG SYSTEM_ALERT_WINDOW allow")
            runSuCommand("pm grant $ROWDECK_PKG android.permission.ACCESS_FINE_LOCATION")
            runSuCommand("svc bluetooth enable")

            onProgress("Installing /dev/ttyS1 serial boot script (921600 8N1 raw)...")
            val bootScriptCmd = """
                mkdir -p /data/adb/service.d &&
                cat <<'EOF' > /data/adb/service.d/99-rowdeck-serial.sh
                #!/system/bin/sh
                sleep 5
                chmod 666 /dev/ttyS1 2>/dev/null
                stty -F /dev/ttyS1 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null
                EOF
                chmod 755 /data/adb/service.d/99-rowdeck-serial.sh &&
                chmod 666 /dev/ttyS1 2>/dev/null;
                stty -F /dev/ttyS1 921600 cs8 -cstopb -parenb raw -echo -crtscts 2>/dev/null;
                settings put global stay_on_while_plugged_in 0;
                settings put system screen_off_timeout 300000
            """.trimIndent()
            runSuCommand(bootScriptCmd)

            if (setAsHomeLauncher) {
                onProgress("Setting RowDeck as default Home launcher...")
                runSuCommand("cmd package set-home-activity $ROWDECK_PKG/.MainActivity")
            }

            onDone(true, "Console setup complete! Permissions, Bluetooth, and /dev/ttyS1 boot persistence are ready.")
        }, "RowDeckOneTapSetup").apply {
            isDaemon = true
            start()
        }
    }

    fun setHomeLauncherAsync(enableRowDeck: Boolean, onDone: (Boolean, String) -> Unit) {
        Thread({
            val cmd = if (enableRowDeck) {
                "cmd package set-home-activity $ROWDECK_PKG/.MainActivity"
            } else {
                "pm clear-package-preferred-activities $ROWDECK_PKG"
            }
            val (code, out) = runSuCommand(cmd)
            if (code == 0) {
                val msg = if (enableRowDeck) {
                    "RowDeck is now set as your default Home launcher."
                } else {
                    "Cleared RowDeck as default Home — pressing Home will let you choose another launcher."
                }
                onDone(true, msg)
            } else {
                onDone(false, "Could not update Home launcher (${out.ifBlank { "exit $code" }}).")
            }
        }, "RowDeckHomeToggle").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Downloads and installs the latest official stable SmartTube APK from GitHub Releases
     * via Magisk `pm install -r` so Video Workouts & ad-free Scenic Rows work out of the box.
     */
    fun installSmartTubeAsync(
        context: Context,
        onProgress: (String) -> Unit,
        onDone: (Boolean, String) -> Unit
    ) {
        val appCtx = context.applicationContext
        Thread({
            try {
                onProgress("Checking official SmartTube GitHub release...")
                val jsonText = fetchText(SMARTTUBE_RELEASE_API)
                val obj = JSONObject(jsonText)
                val tag = obj.optString("tag_name", "latest")
                val assets = obj.optJSONArray("assets")
                if (assets == null || assets.length() == 0) {
                    onDone(false, "No downloadable APK assets found in SmartTube release $tag.")
                    return@Thread
                }

                val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
                val preferArm64 = abis.any { it.contains("arm64") }
                var chosenUrl: String? = null
                var chosenName = "SmartTube.apk"
                var chosenSize = 0L

                val apkAssets = mutableListOf<Triple<String, String, Long>>()
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name", "")
                    val url = a.optString("browser_download_url", "")
                    val size = a.optLong("size", 0L)
                    if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                        apkAssets.add(Triple(name, url, size))
                    }
                }
                val picked = when {
                    preferArm64 -> apkAssets.firstOrNull { it.first.contains("arm64", ignoreCase = true) }
                        ?: apkAssets.firstOrNull { it.first.contains("universal", ignoreCase = true) }
                        ?: apkAssets.firstOrNull { it.first.contains("armeabi", ignoreCase = true) }
                    else -> apkAssets.firstOrNull { it.first.contains("armeabi", ignoreCase = true) }
                        ?: apkAssets.firstOrNull { it.first.contains("universal", ignoreCase = true) }
                } ?: apkAssets.firstOrNull()

                if (picked != null) {
                    chosenName = picked.first
                    chosenUrl = picked.second
                    chosenSize = picked.third
                }
                if (chosenUrl.isNullOrBlank()) {
                    onDone(false, "Could not locate SmartTube APK for this device.")
                    return@Thread
                }

                val localApk = File(appCtx.cacheDir, "smarttube_latest.apk")
                downloadFile(chosenUrl, localApk, chosenSize) { pct ->
                    onProgress("Downloading SmartTube $tag ($pct%)...")
                }

                onProgress("Installing SmartTube via Magisk...")
                val (ok, msg) = installApkViaRoot(localApk)
                localApk.delete()
                if (ok) {
                    onDone(true, "SmartTube $tag ($chosenName) installed! Video Workouts are ready.")
                } else {
                    onDone(false, "SmartTube install failed: $msg")
                }
            } catch (e: Throwable) {
                onDone(false, "SmartTube download failed: ${e.message ?: "check Wi-Fi connection"}")
            }
        }, "RowDeckInstallSmartTube").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Downloads and installs the latest official open-source Aurora Store APK from F-Droid
     * so users can install Netflix, Prime Video, Disney+, Plex, Brave, etc. right on the console.
     */
    fun installAuroraStoreAsync(
        context: Context,
        onProgress: (String) -> Unit,
        onDone: (Boolean, String) -> Unit
    ) {
        val appCtx = context.applicationContext
        Thread({
            try {
                onProgress("Checking official Aurora Store release on F-Droid...")
                val jsonText = fetchText(AURORA_FDROID_API)
                val obj = JSONObject(jsonText)
                var verCode = obj.optInt("suggestedVersionCode", 0)
                var verName = ""
                val pkgs = obj.optJSONArray("packages")
                if (pkgs != null && pkgs.length() > 0) {
                    if (verCode <= 0) {
                        verCode = pkgs.getJSONObject(0).optInt("versionCode", 0)
                    }
                    for (i in 0 until pkgs.length()) {
                        val p = pkgs.getJSONObject(i)
                        if (p.optInt("versionCode", -1) == verCode) {
                            verName = p.optString("versionName", "")
                            break
                        }
                    }
                }
                if (verCode <= 0) {
                    onDone(false, "Could not resolve Aurora Store version from F-Droid.")
                    return@Thread
                }

                val url = "https://f-droid.org/repo/com.aurora.store_${verCode}.apk"
                val localApk = File(appCtx.cacheDir, "aurora_store_latest.apk")
                downloadFile(url, localApk, 0L) { pct ->
                    val label = if (verName.isNotBlank()) "v$verName" else "#$verCode"
                    onProgress("Downloading Aurora Store $label ($pct%)...")
                }

                onProgress("Installing Aurora Store via Magisk...")
                val (ok, msg) = installApkViaRoot(localApk)
                localApk.delete()
                if (ok) {
                    val label = if (verName.isNotBlank()) "v$verName" else "#$verCode"
                    onDone(true, "Aurora Store $label installed! Open it to grab Netflix, Prime Video, Disney+, Plex, or Brave.")
                } else {
                    onDone(false, "Aurora Store install failed: $msg")
                }
            } catch (e: Throwable) {
                onDone(false, "Aurora Store download failed: ${e.message ?: "check Wi-Fi connection"}")
            }
        }, "RowDeckInstallAurora").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Checks GitHub Releases (`Jimskalajim/RowDeck`) for a newer RowDeck APK.
     */
    fun checkRowDeckUpdateAsync(
        currentVersionName: String,
        onDone: (ReleaseInfo?, String?) -> Unit
    ) {
        Thread({
            try {
                val jsonText = fetchText(ROWDECK_RELEASE_API)
                val obj = JSONObject(jsonText)
                val tag = obj.optString("tag_name", "").trim()
                val verName = tag.removePrefix("v").removePrefix("V").trim()
                val notes = obj.optString("body", "").trim()
                val assets = obj.optJSONArray("assets")
                var apkUrl = ""
                var apkName = ""
                var apkSize = 0L
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val name = a.optString("name", "")
                        val url = a.optString("browser_download_url", "")
                        if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                            apkName = name
                            apkUrl = url
                            apkSize = a.optLong("size", 0L)
                            break
                        }
                    }
                }
                if (tag.isBlank() || apkUrl.isBlank()) {
                    onDone(null, "No published APK found on GitHub Releases yet.")
                    return@Thread
                }
                val isNewer = compareVersions(verName, currentVersionName) > 0
                onDone(
                    ReleaseInfo(
                        tagName = tag,
                        versionName = verName,
                        releaseNotes = notes,
                        apkUrl = apkUrl,
                        apkName = apkName,
                        apkSizeBytes = apkSize,
                        isNewer = isNewer
                    ),
                    null
                )
            } catch (e: Throwable) {
                onDone(null, "Could not reach GitHub Releases (${e.message ?: "check Wi-Fi"}).")
            }
        }, "RowDeckUpdateCheck").apply {
            isDaemon = true
            start()
        }
    }

    /**
     * Downloads the release APK and installs it in-place (`pm install -r`, preserving all profiles
     * and workout history) via a detached Magisk shell that relaunches RowDeck immediately after.
     */
    fun downloadAndInstallRowDeckUpdateAsync(
        context: Context,
        release: ReleaseInfo,
        onProgress: (String) -> Unit,
        onDone: (Boolean, String) -> Unit
    ) {
        val appCtx = context.applicationContext
        Thread({
            try {
                val localApk = File(appCtx.cacheDir, "rowdeck_update.apk")
                downloadFile(release.apkUrl, localApk, release.apkSizeBytes) { pct ->
                    onProgress("Downloading ${release.apkName} ($pct%)...")
                }

                onProgress("Installing RowDeck ${release.tagName} (relaunching automatically)...")
                val tmpPath = "/data/local/tmp/rowdeck_update.apk"
                val (cpCode, cpOut) = runSuCommand("cp '${localApk.absolutePath}' '$tmpPath' && chmod 644 '$tmpPath'")
                localApk.delete()
                if (cpCode != 0) {
                    onDone(false, "Could not stage update APK via Magisk: $cpOut")
                    return@Thread
                }

                // Run detached so Android replacing our own process does not kill the installer mid-flight
                val cmd = "(sleep 1; pm install -r '$tmpPath' >/dev/null 2>&1; rm -f '$tmpPath'; " +
                    "cmd package set-home-activity $ROWDECK_PKG/.MainActivity >/dev/null 2>&1; " +
                    "am start -S -n $ROWDECK_PKG/.MainActivity >/dev/null 2>&1) </dev/null >/dev/null 2>&1 &"
                runSuCommand(cmd)
                onDone(true, "Installing ${release.tagName}... RowDeck will restart in a few seconds.")
            } catch (e: Throwable) {
                onDone(false, "Update failed: ${e.message ?: "check Wi-Fi connection"}")
            }
        }, "RowDeckSelfUpdate").apply {
            isDaemon = true
            start()
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private fun installApkViaRoot(localApk: File): Pair<Boolean, String> {
        val tmpPath = "/data/local/tmp/rowdeck_companion.apk"
        val cmd = "cp '${localApk.absolutePath}' '$tmpPath' && chmod 644 '$tmpPath' && " +
            "pm install -r '$tmpPath'; rc=\$?; rm -f '$tmpPath'; exit \$rc"
        val (code, out) = runSuCommand(cmd)
        val ok = code == 0 && (out.contains("Success", ignoreCase = true) || out.isBlank())
        return ok to out.ifBlank { "exit $code" }
    }

    private fun runSuCommand(cmd: String): Pair<Int, String> {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val stdout = proc.inputStream.bufferedReader().readText().trim()
            val stderr = proc.errorStream.bufferedReader().readText().trim()
            val code = proc.waitFor()
            val combined = listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n")
            code to combined
        } catch (e: Throwable) {
            -1 to (e.message ?: "su failed")
        }
    }

    private fun fetchText(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 12_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadFile(
        urlStr: String,
        dest: File,
        expectedBytes: Long,
        onPercent: (Int) -> Unit
    ) {
        var currentUrl = urlStr
        var redirects = 0
        var conn: HttpURLConnection
        while (true) {
            conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 30_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", USER_AGENT)
            }
            val code = conn.responseCode
            if (code in 300..399 && redirects < 6) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) throw IllegalStateException("Empty redirect")
                currentUrl = URL(URL(currentUrl), loc).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
            break
        }

        try {
            val total = conn.contentLengthLong.let { if (it > 0L) it else expectedBytes }
            var downloaded = 0L
            var lastPct = -1
            BufferedInputStream(conn.inputStream, 16 * 1024).use { input ->
                FileOutputStream(dest).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        downloaded += n
                        if (total > 0L) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct && (pct - lastPct >= 3 || pct == 100)) {
                                lastPct = pct
                                onPercent(pct)
                            }
                        }
                    }
                    output.flush()
                }
            }
            if (downloaded < 10_000L) {
                throw IllegalStateException("Downloaded file too small ($downloaded bytes)")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.removePrefix("v").split('.').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val pb = b.removePrefix("v").split('.').map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
