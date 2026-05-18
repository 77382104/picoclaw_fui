package com.sipeed.zeroclaw.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.sipeed.zeroclaw.MainActivity
import com.sipeed.zeroclaw.ZeroClawApp
import com.sipeed.zeroclaw.runtime.RuntimeLaunchRequest
import com.sipeed.zeroclaw.util.HealthChecker
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.util.UUID
import java.util.zip.ZipFile
import kotlin.math.max

class ZeroClawService : Service() {
    companion object {
        private const val TAG = "ZeroClawService"
        private const val NOTIFICATION_ID = 1
        private const val BINARY_NAME = "zeroclaw"
        private const val DEFAULT_PORT = 42617
        private const val FIXED_HOME_PATH = "/data/coclaw"
        private const val FIXED_WORKSPACE_NAME = ".zeroclaw"
        private const val FIXED_RUNTIME_LOG_NAME = "zeroclaw.log"
        private const val PREF_NAME = "zeroclaw_prefs"
        private const val KEY_RUNTIME_TOKEN = "runtime_token"
        private const val KEY_DASHBOARD_PORT = "dashboard_port"
        private const val ACTION_START = "com.sipeed.zeroclaw.action.ZEROCLAW_START"
        private const val ACTION_STOP = "com.sipeed.zeroclaw.action.ZEROCLAW_STOP"
        private const val EXTRA_PROFILE_ID = "profile_id"
        private const val EXTRA_HOST = "host"
        private const val EXTRA_PORT = "port"
        private const val EXTRA_PUBLIC_MODE = "public_mode"
        private const val EXTRA_EXTRA_ARGS = "extra_args"

        @Volatile
        var isRunning = false
            private set

        @Volatile
        var lastLog = ""
            private set

        @Volatile
        var processId: Int = -1
            private set

        @Volatile
        var lastRuntimeLogReadError: String = ""
            private set

        @Volatile
        var lastStopAttemptedPid: Int = -1
            private set

        @Volatile
        var lastStopAttemptAt: String = ""
            private set

        @Volatile
        var lastStopSucceeded: Boolean? = null
            private set

        @Volatile
        var lastStopDiagnostics: String = ""
            private set

        data class RuntimeProbeResult(
            val pid: Int,
            val source: String,
        )

        private data class KillRuntimeResult(
            val success: Boolean,
            val details: String,
        )

        fun start(context: Context, request: RuntimeLaunchRequest? = null) {
            val launchRequest = request ?: defaultLaunchRequest(context)
            val intent = Intent(context, ZeroClawService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PROFILE_ID, launchRequest.profileId)
                putExtra(EXTRA_HOST, launchRequest.host)
                putExtra(EXTRA_PORT, launchRequest.port)
                putExtra(EXTRA_PUBLIC_MODE, launchRequest.publicMode)
                putStringArrayListExtra(EXTRA_EXTRA_ARGS, ArrayList(launchRequest.extraArgs))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ZeroClawService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun getHomePath(context: Context): String {
            val homeDir = File(FIXED_HOME_PATH)
            homeDir.mkdirs()
            return homeDir.absolutePath
        }

        fun getWorkspacePath(context: Context): String {
            val workspace = File(getHomePath(context), FIXED_WORKSPACE_NAME)
            workspace.mkdirs()
            return workspace.absolutePath
        }

        fun getConfigPath(context: Context): String {
            return File(getWorkspacePath(context), "config.toml").absolutePath
        }

        fun getRuntimeLogPath(context: Context): String {
            return File(getHomePath(context), FIXED_RUNTIME_LOG_NAME).absolutePath
        }

        fun readRuntimeLogText(context: Context): String {
            val runtimeLog = File(getRuntimeLogPath(context))
            return if (!runtimeLog.exists()) {
                lastRuntimeLogReadError = "Log file does not exist: ${runtimeLog.absolutePath}"
                ""
            } else {
                try {
                    val text = runtimeLog.readText()
                    lastRuntimeLogReadError = if (text.isBlank()) {
                        "Log file is empty: ${runtimeLog.absolutePath}"
                    } else {
                        ""
                    }
                    text
                } catch (e: Exception) {
                    val error = "Failed to read ${runtimeLog.absolutePath}: ${e.message}"
                    lastRuntimeLogReadError = error
                    error
                }
            }
        }

        fun getRuntimeDiagnostics(context: Context): Map<String, Any?> {
            val homeDir = File(FIXED_HOME_PATH)
            val workspaceDir = File(homeDir, FIXED_WORKSPACE_NAME)
            val configFile = File(workspaceDir, "config.toml")
            val runtimeLog = File(homeDir, FIXED_RUNTIME_LOG_NAME)
            val activeProbe = probeExistingRuntime(context)

            return mapOf(
                "appUid" to android.os.Process.myUid(),
                "appPid" to android.os.Process.myPid(),
                "serviceRunning" to isRunning,
                "serviceTrackedPid" to processId,
                "detectedRuntimePid" to (activeProbe?.pid ?: -1),
                "detectedRuntimeSource" to (activeProbe?.source ?: ""),
                "homePath" to homeDir.absolutePath,
                "homeExists" to homeDir.exists(),
                "homeReadable" to homeDir.canRead(),
                "homeWritable" to homeDir.canWrite(),
                "workspacePath" to workspaceDir.absolutePath,
                "workspaceExists" to workspaceDir.exists(),
                "workspaceReadable" to workspaceDir.canRead(),
                "workspaceWritable" to workspaceDir.canWrite(),
                "configPath" to configFile.absolutePath,
                "configExists" to configFile.exists(),
                "configReadable" to configFile.canRead(),
                "runtimeLogPath" to runtimeLog.absolutePath,
                "runtimeLogExists" to runtimeLog.exists(),
                "runtimeLogReadable" to runtimeLog.canRead(),
                "runtimeLogWritable" to runtimeLog.canWrite(),
                "runtimeLogSizeBytes" to if (runtimeLog.exists()) runtimeLog.length() else 0L,
                "lastRuntimeLogReadError" to lastRuntimeLogReadError,
                "lastStopAttemptedPid" to lastStopAttemptedPid,
                "lastStopAttemptAt" to lastStopAttemptAt,
                "lastStopSucceeded" to lastStopSucceeded,
                "lastStopDiagnostics" to lastStopDiagnostics,
            )
        }

        fun readConfigText(context: Context): String {
            val config = File(getConfigPath(context))
            return if (config.exists()) config.readText() else ""
        }

        fun writeConfigText(context: Context, content: String) {
            val config = File(getConfigPath(context))
            config.parentFile?.mkdirs()
            config.writeText(content)
        }

        fun getDashboardUrl(): String = "http://127.0.0.1:$DEFAULT_PORT"

        fun getDashboardUrl(context: Context): String = "http://127.0.0.1:${getDashboardPort(context)}"

        fun getRuntimeToken(context: Context): String {
            val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val existing = prefs.getString(KEY_RUNTIME_TOKEN, "")
            if (!existing.isNullOrBlank()) return existing
            val generated = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_RUNTIME_TOKEN, generated).apply()
            return generated
        }

        fun readCoreVersion(context: Context): String {
            return try {
                val binaryFile = resolveBinaryFile(context)
                val pb = ProcessBuilder(binaryFile.absolutePath, "version")
                    .directory(File(getWorkspacePath(context)))
                    .redirectErrorStream(true)
                pb.environment().putAll(buildEnvironment(context))
                val process = pb.start()
                val output = process.inputStream.bufferedReader().readText().trim()
                val exitCode = process.waitFor()
                if (exitCode == 0 && output.isNotBlank()) output.lineSequence().firstOrNull().orEmpty() else "unknown"
            } catch (e: Exception) {
                Log.w(TAG, "readCoreVersion failed: ${e.message}", e)
                "unknown"
            }
        }

        fun getDashboardPort(context: Context): Int {
            return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getInt(KEY_DASHBOARD_PORT, DEFAULT_PORT)
        }

        fun getServiceStatus(context: Context): Map<String, Any?> {
            val activeProbe = probeExistingRuntime(context)
            if (activeProbe != null) {
                isRunning = true
                if (processId <= 0) {
                    processId = activeProbe.pid
                }
                if (lastLog.isBlank()) {
                    lastLog = "Detected existing zeroclaw runtime via ${activeProbe.source} (PID: ${activeProbe.pid})"
                }
            } else {
                isRunning = false
                processId = -1
            }

            return mapOf(
                "isRunning" to isRunning,
                "pid" to processId,
                "lastLog" to lastLog,
                "configPath" to getConfigPath(context),
            )
        }

        private fun defaultLaunchRequest(context: Context): RuntimeLaunchRequest {
            return RuntimeLaunchRequest(
                profileId = "zeroclaw",
                host = "127.0.0.1",
                port = getDashboardPort(context),
                publicMode = false,
                workspacePath = null,
                extraArgs = emptyList(),
                envOverrides = emptyMap(),
            )
        }

        private fun buildEnvironment(context: Context): Map<String, String> {
            val homeDir = File(getHomePath(context))
            homeDir.mkdirs()
            val workspace = File(getWorkspacePath(context))
            workspace.mkdirs()
            val tmpDir = File(context.cacheDir, "tmp")
            tmpDir.mkdirs()
            val configPath = File(workspace, "config.toml")

            return mapOf(
                "HOME" to homeDir.absolutePath,
                "ZEROCLAW_HOME" to homeDir.absolutePath,
                "ZEROCLAW_WORKSPACE" to FIXED_WORKSPACE_NAME,
                "ZEROCLAW_CONFIG" to configPath.absolutePath,
                "ZEROCLAW_TOKEN" to getRuntimeToken(context),
                "TMPDIR" to tmpDir.absolutePath,
                "PATH" to "/system/bin:/system/xbin",
                "LANG" to "en_US.UTF-8",
                "SSL_CERT_DIR" to "/system/etc/security/cacerts",
            )
        }

        private fun resolveBinaryFile(context: Context): File {
            val workspaceBinary = File(getWorkspacePath(context), BINARY_NAME)
            if (workspaceBinary.exists()) return workspaceBinary

            val nativeBinary = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
            if (nativeBinary.exists()) return nativeBinary

            val extracted = extractBinaryFromApk(context, BINARY_NAME)
            if (extracted != null) return extracted

            throw IllegalStateException("ZeroClaw binary not found: $BINARY_NAME")
        }

        private fun extractBinaryFromApk(context: Context, binaryName: String): File? {
            return try {
                val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
                val zipEntryPath = "lib/$abi/$binaryName"
                val outputFile = File(getWorkspacePath(context), binaryName)
                if (outputFile.exists() && outputFile.canExecute()) {
                    return outputFile
                }

                ZipFile(context.applicationInfo.sourceDir).use { zipFile ->
                    val entry = zipFile.getEntry(zipEntryPath)
                        ?: zipFile.getEntry("lib/arm64-v8a/$binaryName")
                        ?: zipFile.getEntry("lib/armeabi-v7a/$binaryName")
                        ?: return null
                    zipFile.getInputStream(entry).use { input ->
                        FileOutputStream(outputFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
                outputFile.setExecutable(true)
                outputFile
            } catch (e: Exception) {
                Log.w(TAG, "extractBinaryFromApk failed: ${e.message}", e)
                null
            }
        }

        fun probeExistingRuntime(context: Context): RuntimeProbeResult? {
            // 先通过 health check 探测
            val health = try {
                HealthChecker("http://127.0.0.1:${getDashboardPort(context)}/health").check()
            } catch (_: Exception) {
                null
            }
            if (health?.isHealthy == true) {
                val pid = if (health.pid > 0) health.pid else findRuntimePid()
                return RuntimeProbeResult(pid, "health")
            }

            // 再通过进程扫描探测
            val pid = findRuntimePid()
            return if (pid > 0) RuntimeProbeResult(pid, "process-scan") else null
        }

        private fun findRuntimePid(): Int {
            val candidates = listOf(
                listOf("pidof", BINARY_NAME),
                listOf("/system/bin/pidof", BINARY_NAME),
                listOf("toybox", "pidof", BINARY_NAME),
            )

            for (command in candidates) {
                val pid = runPidCommand(command)
                if (pid > 0) {
                    return pid
                }
            }

            return scanRuntimePidFromPs()
        }

        private fun runPidCommand(command: List<String>): Int {
            return try {
                val output = ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start()
                    .inputStream
                    .bufferedReader()
                    .readText()
                    .trim()
                output
                    .split(Regex("\\s+"))
                    .firstOrNull()
                    ?.toIntOrNull()
                    ?: -1
            } catch (_: Exception) {
                -1
            }
        }

        private fun scanRuntimePidFromPs(): Int {
            val psCommands = listOf(
                listOf("ps", "-A"),
                listOf("/system/bin/ps", "-A"),
                listOf("toybox", "ps", "-A"),
            )

            for (command in psCommands) {
                val pid = runPsCommand(command)
                if (pid > 0) {
                    return pid
                }
            }

            return -1
        }

        private fun runPsCommand(command: List<String>): Int {
            return try {
                val output = ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start()
                    .inputStream
                    .bufferedReader()
                    .readLines()

                output.firstNotNullOfOrNull { line ->
                    val normalized = line.trim()
                    if (normalized.isEmpty() || normalized.startsWith("PID")) {
                        return@firstNotNullOfOrNull null
                    }
                    if (!normalized.contains(BINARY_NAME)) {
                        return@firstNotNullOfOrNull null
                    }
                    val columns = normalized.split(Regex("\\s+"))
                    columns.firstOrNull { it.toIntOrNull() != null }?.toIntOrNull()
                } ?: -1
            } catch (_: Exception) {
                -1
            }
        }

        private fun runCommandForDiagnostics(command: List<String>): Pair<Int, String> {
            return try {
                val process = ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start()
                val output = process.inputStream.bufferedReader().readText().trim()
                val exitCode = process.waitFor()
                exitCode to output
            } catch (e: Exception) {
                -1 to "Exception: ${e.message}"
            }
        }

        private fun killRuntimePid(pid: Int): KillRuntimeResult {
            if (pid <= 0) {
                return KillRuntimeResult(
                    success = false,
                    details = "No valid runtime PID to terminate.",
                )
            }

            val terminateCommands = listOf(
                listOf("kill", "-TERM", pid.toString()),
                listOf("/system/bin/kill", "-TERM", pid.toString()),
                listOf("toybox", "kill", "-TERM", pid.toString()),
            )
            val diagnostics = mutableListOf<String>()
            diagnostics += "Attempting to stop runtime PID $pid"

            terminateCommands.forEach { command ->
                val (exitCode, output) = runCommandForDiagnostics(command)
                diagnostics += "TERM `${command.joinToString(" ")}` -> exit=$exitCode output=${output.ifBlank { "<empty>" }}"
            }

            repeat(10) {
                Thread.sleep(300)
                if (findRuntimePid() <= 0) {
                    return KillRuntimeResult(
                        success = true,
                        details = diagnostics.joinToString("\n"),
                    )
                }
            }

            val forceKillCommands = listOf(
                listOf("kill", "-KILL", pid.toString()),
                listOf("/system/bin/kill", "-KILL", pid.toString()),
                listOf("toybox", "kill", "-KILL", pid.toString()),
            )

            forceKillCommands.forEach { command ->
                val (exitCode, output) = runCommandForDiagnostics(command)
                diagnostics += "KILL `${command.joinToString(" ")}` -> exit=$exitCode output=${output.ifBlank { "<empty>" }}"
            }

            repeat(5) {
                Thread.sleep(200)
                if (findRuntimePid() <= 0) {
                    return KillRuntimeResult(
                        success = true,
                        details = diagnostics.joinToString("\n"),
                    )
                }
            }

            val remainingPid = findRuntimePid()
            diagnostics += "Runtime still detected after kill attempts: pid=$remainingPid"
            return KillRuntimeResult(
                success = remainingPid <= 0,
                details = diagnostics.joinToString("\n"),
            )
        }
    }

    private var process: Process? = null
    private var serviceThread: Thread? = null
    private var logThread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val logBuffer = StringBuilder()
    private val serviceLock = Object()
    @Volatile private var stopped = false
    private var restartCount = 0
    private val maxRestartAttempts = 3

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "Service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRuntime()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIFICATION_ID, createNotification("Starting..."))
                acquireWakeLock()
                persistLaunchState(intent)
                val request = RuntimeLaunchRequest(
                    profileId = intent?.getStringExtra(EXTRA_PROFILE_ID).orEmpty().ifBlank { "zeroclaw" },
                    host = intent?.getStringExtra(EXTRA_HOST).orEmpty().ifBlank { "127.0.0.1" },
                    port = intent?.getIntExtra(EXTRA_PORT, DEFAULT_PORT) ?: DEFAULT_PORT,
                    publicMode = intent?.getBooleanExtra(EXTRA_PUBLIC_MODE, false) ?: false,
                    workspacePath = null,
                    extraArgs = intent?.getStringArrayListExtra(EXTRA_EXTRA_ARGS)?.toList().orEmpty(),
                    envOverrides = emptyMap(),
                )
                startRuntime(request)
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        stopRuntime()
        releaseWakeLock()
        isRunning = false
        super.onDestroy()
    }

    private fun startRuntime(request: RuntimeLaunchRequest) {
        synchronized(serviceLock) {
            if (serviceThread?.isAlive == true || process?.isAlive == true) return
            val existingRuntime = probeExistingRuntime(this)
            if (existingRuntime != null) {
                isRunning = true
                processId = existingRuntime.pid
                lastLog = "Reusing existing zeroclaw runtime via ${existingRuntime.source} (PID: ${existingRuntime.pid})"
                updateNotification("Running (PID: $processId)")
                return
            }
            stopped = false
            restartCount = 0
            serviceThread = Thread {
                try {
                    val binary = resolveBinaryFile(this)
                    if (!binary.canExecute()) {
                        binary.setExecutable(true)
                    }
                    testBinary(binary)
                    runRuntime(binary, request)
                } catch (e: Exception) {
                    if (!stopped) {
                        lastLog = "Error: ${e.message}"
                        updateNotification(lastLog)
                        Log.e(TAG, "Failed to start ZeroClaw runtime", e)
                    }
                }
            }.also { it.start() }
        }
    }

    private fun persistLaunchState(intent: Intent?) {
        val prefs = getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putInt(KEY_DASHBOARD_PORT, intent?.getIntExtra(EXTRA_PORT, DEFAULT_PORT) ?: DEFAULT_PORT)
            .apply()
    }

    private fun testBinary(binaryFile: File) {
        val pb = ProcessBuilder(binaryFile.absolutePath, "version")
            .directory(File(getWorkspacePath(this)))
            .redirectErrorStream(true)
        pb.environment().putAll(buildEnvironment())
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader().readText().trim()
        val exitCode = proc.waitFor()
        if (exitCode != 0) {
            throw IllegalStateException("zeroclaw binary test failed (exit $exitCode): $output")
        }
    }

    private fun buildEnvironment(): Map<String, String> {
        val homeDir = File(getHomePath(this))
        homeDir.mkdirs()
        val workspace = File(getWorkspacePath(this))
        workspace.mkdirs()
        val tmpDir = File(cacheDir, "tmp")
        tmpDir.mkdirs()
        return mapOf(
            "HOME" to homeDir.absolutePath,
            "ZEROCLAW_HOME" to homeDir.absolutePath,
            "ZEROCLAW_WORKSPACE" to FIXED_WORKSPACE_NAME,
            "ZEROCLAW_CONFIG" to getConfigPath(this),
            "ZEROCLAW_TOKEN" to getRuntimeToken(this),
            "TMPDIR" to tmpDir.absolutePath,
            "PATH" to "/system/bin:/system/xbin",
            "LANG" to "en_US.UTF-8",
            "SSL_CERT_DIR" to "/system/etc/security/cacerts",
        )
    }

    private fun runRuntime(binaryFile: File, request: RuntimeLaunchRequest) {
        if (stopped) return

        val workspace = File(getWorkspacePath(this))
        workspace.mkdirs()
        val configFile = File(workspace, "config.toml")

        if (!configFile.exists()) {
            configFile.writeText(
                """
                [runtime]
                profile = "${request.profileId}"
                host = "${request.host}"
                port = ${request.port}
                public_mode = ${request.publicMode}
                """.trimIndent()
            )
        }

        val cmdList = mutableListOf(binaryFile.absolutePath, "daemon")
        cmdList.addAll(request.extraArgs)
        if (request.publicMode) {
            cmdList.add("--public")
        }

        val pb = ProcessBuilder(cmdList)
            .directory(workspace)
            .redirectErrorStream(true)
        pb.environment().putAll(buildEnvironment())
        pb.environment().putAll(request.envOverrides)

        val proc = pb.start()
        synchronized(serviceLock) {
            if (stopped) {
                proc.destroyForcibly()
                return
            }
            process = proc
            isRunning = true
        }

        processId = try {
            val pidField = proc.javaClass.getDeclaredField("pid")
            pidField.isAccessible = true
            pidField.getInt(proc)
        } catch (_: Exception) {
            -1
        }

        updateNotification("Running (PID: $processId)")

        logThread = Thread({
            try {
                val reader = BufferedReader(InputStreamReader(proc.inputStream))
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val logLine = line ?: continue
                    Log.d(TAG, logLine)
                    appendLog(logLine)
                }
            } catch (e: Exception) {
                if (!stopped) {
                    Log.w(TAG, "Log reader interrupted", e)
                }
            }
        }, "zeroclaw-log-reader").apply {
            isDaemon = true
            start()
        }

        val exitCode = proc.waitFor()
        isRunning = false
        processId = -1
        try { logThread?.join(2000) } catch (_: InterruptedException) {}

        if (stopped) return

        val lastOutput = logBuffer.toString().takeLast(500)
        lastLog = "Process exited (code $exitCode)\n$lastOutput"
        updateNotification("Stopped (exit code $exitCode)")
        if (exitCode != 0) {
            restartCount++
            if (restartCount <= maxRestartAttempts) {
                Thread.sleep(5000)
                if (!stopped) runRuntime(binaryFile, request)
            } else {
                lastLog = "Service crashed $restartCount times, stopped retrying"
                updateNotification("Error: too many restarts")
            }
        }
    }

    private fun stopRuntime() {
        val detectedPid = if (processId > 0) {
            processId
        } else {
            probeExistingRuntime(this)?.pid ?: -1
        }
        lastStopAttemptedPid = detectedPid
        lastStopAttemptAt = java.time.Instant.now().toString()
        lastStopSucceeded = null
        lastStopDiagnostics = if (detectedPid > 0) {
            "Stop requested for runtime PID $detectedPid"
        } else {
            "Stop requested but no runtime PID was detected."
        }

        synchronized(serviceLock) {
            stopped = true
            process?.let { proc ->
                try {
                    proc.destroy()
                    val thread = Thread {
                        try {
                            proc.waitFor()
                        } catch (_: InterruptedException) {
                        }
                    }
                    thread.start()
                    thread.join(2_000)
                    if (proc.isAlive) {
                        proc.destroyForcibly()
                        lastStopDiagnostics += "\nTracked Process was still alive after destroy(); destroyForcibly() was used."
                    } else {
                        lastStopDiagnostics += "\nTracked Process exited after destroy()."
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error stopping ZeroClaw process", e)
                    lastStopDiagnostics += "\nTracked Process stop error: ${e.message}"
                }
            }
            process = null
            isRunning = false
            processId = -1
            logThread?.interrupt()
            logThread = null
        }
        serviceThread?.let {
            try {
                it.join(2_000)
            } catch (_: InterruptedException) {
            }
        }
        serviceThread = null
        restartCount = 0

        // 在后台线程中终止进程，避免阻塞主线程
        if (detectedPid > 0) {
            Thread {
                val killResult = killRuntimePid(detectedPid)
                lastStopSucceeded = killResult.success
                lastStopDiagnostics = buildString {
                    append(lastStopDiagnostics)
                    append("\n")
                    append(killResult.details)
                }
                if (!killResult.success) {
                    Log.w(TAG, "Failed to terminate zeroclaw runtime pid=$detectedPid")
                }
            }.start()
        } else {
            lastStopSucceeded = true
        }
    }

    private fun createNotification(status: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ZeroClawService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, ZeroClawApp.CHANNEL_ID)
            .setContentTitle("ZeroClaw")
            .setContentText(status)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPendingIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification(status: String) {
        try {
            val manager = getSystemService(android.app.NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, createNotification(status))
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update notification", e)
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "ZeroClaw::ServiceWakeLock"
        ).apply {
            acquire(24 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }
        wakeLock = null
    }

    @Synchronized
    private fun appendLog(line: String) {
        logBuffer.appendLine(line)
        if (logBuffer.length > 64 * 1024) {
            logBuffer.delete(0, max(0, logBuffer.length - 64 * 1024))
        }
        lastLog = line
    }
}
