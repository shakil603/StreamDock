package org.streamdock.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds a plain-text, copy-friendly problem report.
 *
 * Pure (no Android types) so it is unit-testable on the JVM. Secrets and raw
 * stream/page URLs are redacted by [DiagnosticText] before they can end up in
 * a report the user pastes somewhere public.
 */
object ProblemReport {
    fun build(
        appVersion: String,
        device: String,
        androidRelease: String,
        sdkInt: Int,
        abis: List<String>,
        stage: String,
        sourceUrl: String?,
        engine: String?,
        error: Throwable?,
        recentLog: String,
        now: Date = Date()
    ): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now)
        val sb = StringBuilder()
        sb.appendLine("=== StreamDock problem report ===")
        sb.appendLine("Time: $time")
        sb.appendLine("App: StreamDock $appVersion")
        sb.appendLine("Device: $device")
        sb.appendLine("Android: $androidRelease (API $sdkInt)")
        sb.appendLine("ABI: ${abis.joinToString()}")
        sb.appendLine("Engines: YouTube = NewPipe only · other platforms = yt-dlp (Python) only")
        if (!engine.isNullOrBlank()) sb.appendLine("Engine used: $engine")
        if (!stage.isBlank()) sb.appendLine("What failed: $stage")
        if (!sourceUrl.isNullOrBlank()) {
            val host = EngineRouter.hostOf(sourceUrl)
            sb.appendLine("Link host: ${host.ifBlank { "(not a URL)" }}")
        }
        if (error != null) {
            sb.appendLine("Error: ${error.javaClass.name}: ${error.message.orEmpty().take(600)}")
            var cause = error.cause
            var depth = 0
            while (cause != null && depth < 5) {
                sb.appendLine("Caused by: ${cause.javaClass.name}: ${cause.message.orEmpty().take(400)}")
                cause = cause.cause
                depth++
            }
        }
        sb.appendLine("--- Recent app log (URLs & secrets removed) ---")
        sb.append(recentLog.ifBlank { "No diagnostic events recorded yet." })
        return DiagnosticText.redact(sb.toString()).takeLast(20_000)
    }
}

/** On-device only. No analytics, no upload, no raw metadata/stream URLs. */
object Diagnostics {
    private lateinit var file: File
    private lateinit var header: String
    @Volatile private var appVersion: String = ""
    @Volatile private var lastFailure: String = ""

    fun install(context: Context) {
        file = File(context.filesDir, "diagnostics.txt")
        appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        header = "StreamDock $appVersion\n${Build.MANUFACTURER} ${Build.MODEL}\n" +
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "ABI: ${Build.SUPPORTED_ABIS.joinToString()}\n" +
            "YouTube: NewPipe v0.26.5 (only) / Other platforms: yt-dlp via youtubedl-android 0.18.1 (Python)\n"
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (error !is VirtualMachineError && error !is ThreadDeath) error("Uncaught / ${thread.name}", error)
            } catch (_: Throwable) {
                // Reporting must never replace the platform's crash handler.
            } finally {
                if (previous != null) previous.uncaughtException(thread, error)
                else { android.os.Process.killProcess(android.os.Process.myPid()); kotlin.system.exitProcess(1) }
            }
        }
        stage("Application opened")
    }

    @Synchronized fun stage(value: String) { append(value) }

    @Synchronized fun error(stage: String, error: Throwable) {
        append("$stage\n${DiagnosticText.redact(Log.getStackTraceString(error))}")
    }

    private fun append(value: String) {
        if (!::file.isInitialized) return
        try {
            val old = if (file.exists()) file.readText().takeLast(24_000) else ""
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            file.writeText((old + "\n[$time] " + DiagnosticText.redact(value) + "\n").takeLast(40_000))
        } catch (_: Exception) { /* Disk full or file unavailable: keep the original result. */ }
    }

    @Synchronized fun report(): String = try {
        header + "\n" + if (file.exists()) file.readText() else "No diagnostic events."
    } catch (_: Exception) { "Diagnostic file unavailable." }

    /** Records a failure and returns the full copyable report for it. */
    @Synchronized fun failureReport(stage: String, sourceUrl: String? = null, engine: String? = null, error: Throwable?): String {
        if (error != null) error(stage, error)
        val text = ProblemReport.build(
            appVersion = appVersion,
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            abis = Build.SUPPORTED_ABIS.toList(),
            stage = stage,
            sourceUrl = sourceUrl,
            engine = engine,
            error = error,
            recentLog = try { if (::file.isInitialized && file.exists()) file.readText().takeLast(12_000) else "" } catch (_: Exception) { "" }
        )
        lastFailure = text
        return text
    }

    /** The most recent failure report, or the general diagnostic log. */
    @Synchronized fun latestReport(): String = lastFailure.ifBlank { report() }

    /** Copy [text] to the clipboard so the user can paste the report anywhere. */
    fun copy(context: Context, text: String): Boolean = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("StreamDock problem report", text))
        true
    }.getOrDefault(false)
}
