package app.zenbrowser.android.diagnostics

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import app.zenbrowser.android.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class CrashLogEntry(
    val id: String,
    val timestampMs: Long,
    val timestampLabel: String,
    val exceptionSummary: String,
    val threadName: String,
    val fullReport: String
)

/**
 * Strictly local-only uncaught crash recorder.
 * Stores up to [MAX_LOGS] plain-text stack traces inside app-private filesDir/crash_logs/.
 * Redacts URLs and email addresses from exception messages and stack traces before writing
 * or sharing. Never uploads logs automatically.
 */
object CrashLogManager {
    private const val DIR_NAME = "crash_logs"
    private const val MAX_LOGS = 20
    private const val MAX_TRACE_CHARS = 180_000
    private val SAFE_ID_REGEX = Regex("^crash_[0-9]+_[0-9]+\\.log$")

    private val URL_REGEX = Regex(
        """(?i)\b(?:https?|ftp|wss?|file|content|intent|magnet|javascript|vbscript|blob|data):[^\s"'<>)\]]+"""
    )
    private val EMAIL_REGEX = Regex(
        """[a-zA-Z0-9._%+\-]+@[a-zA-Z0-9.\-]+\.[a-zA-Z]{2,}"""
    )

    @Volatile
    private var installed = false

    fun redactSensitiveText(input: String): String {
        if (input.isEmpty()) return input
        return input
            .replace(URL_REGEX, "[REDACTED_URL]")
            .replace(EMAIL_REGEX, "[REDACTED_EMAIL]")
    }

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeCrashToDir(
                    dir = File(appContext.filesDir, DIR_NAME),
                    threadName = thread.name,
                    throwable = throwable,
                    appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL}",
                    androidInfo = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                )
            } catch (_: Throwable) {
                // Never mask or loop inside the crash handler.
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    /**
     * Records a handled (non-crash) failure, e.g. a yt-dlp error, in the same local log list
     * shown on the Crash logs screen. URLs and emails are redacted; nothing is uploaded.
     */
    fun logNonFatal(context: Context, label: String, throwable: Throwable) {
        writeCrashToDir(
            dir = File(context.applicationContext.filesDir, DIR_NAME),
            threadName = label,
            throwable = throwable,
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidInfo = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        )
    }

    internal fun writeCrashToDir(
        dir: File,
        threadName: String,
        throwable: Throwable,
        appVersion: String,
        deviceInfo: String,
        androidInfo: String,
        timestampMs: Long = System.currentTimeMillis()
    ): File? {
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val formattedTime = formatUtc(timestampMs)
            val traceWriter = StringWriter()
            throwable.printStackTrace(PrintWriter(traceWriter))
            val trace = redactSensitiveText(traceWriter.toString()).take(MAX_TRACE_CHARS)
            val summary = redactSensitiveText(buildSummaryLine(throwable))

            val report = buildString {
                appendLine("Zen Browser Crash Report")
                appendLine("Time (UTC): $formattedTime")
                appendLine("App: $appVersion")
                appendLine("Device: $deviceInfo")
                appendLine("OS: $androidInfo")
                appendLine("Thread: ${redactSensitiveText(threadName)}")
                appendLine("Exception: $summary")
                appendLine("--- Stack Trace ---")
                append(trace)
            }

            val nonce = (System.nanoTime() and 0xFFFF).toString()
            val file = File(dir, "crash_${timestampMs}_$nonce.log")
            file.writeText(report, Charsets.UTF_8)
            pruneOldLogs(dir, MAX_LOGS)
            file
        }.getOrNull()
    }

    internal fun pruneOldLogs(dir: File, maxLogs: Int) {
        val files = dir.listFiles { f -> f.isFile && SAFE_ID_REGEX.matches(f.name) }
            ?.sortedByDescending { it.name }
            ?: return
        if (files.size > maxLogs) {
            files.drop(maxLogs).forEach { runCatching { it.delete() } }
        }
    }

    fun listLogs(context: Context): List<CrashLogEntry> {
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.exists()) return emptyList()
        val files = dir.listFiles { f -> f.isFile && SAFE_ID_REGEX.matches(f.name) }
            ?.sortedByDescending { it.name }
            ?: return emptyList()
        return files.mapNotNull { file ->
            runCatching {
                val content = redactSensitiveText(file.readText(Charsets.UTF_8))
                val ts = file.name.removePrefix("crash_").substringBefore('_').toLongOrNull()
                    ?: file.lastModified()
                val timeLine = extractHeaderValue(content, "Time (UTC): ")
                    .ifBlank { formatUtc(ts) }
                val excLine = extractHeaderValue(content, "Exception: ")
                    .ifBlank { "Unexpected error" }
                val threadLine = extractHeaderValue(content, "Thread: ")
                    .ifBlank { "unknown" }
                CrashLogEntry(
                    id = file.name,
                    timestampMs = ts,
                    timestampLabel = timeLine,
                    exceptionSummary = excLine,
                    threadName = threadLine,
                    fullReport = content
                )
            }.getOrNull()
        }
    }

    fun deleteLog(context: Context, id: String): Boolean {
        if (!SAFE_ID_REGEX.matches(id)) return false
        val file = File(File(context.filesDir, DIR_NAME), id)
        return file.exists() && file.delete()
    }

    fun clearAll(context: Context) {
        val dir = File(context.filesDir, DIR_NAME)
        if (!dir.exists()) return
        dir.listFiles { f -> f.isFile && SAFE_ID_REGEX.matches(f.name) }
            ?.forEach { runCatching { it.delete() } }
    }

    fun shareLog(context: Context, entry: CrashLogEntry): Boolean {
        val sanitizedReport = redactSensitiveText(entry.fullReport)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Zen Browser crash log (${entry.timestampLabel})")
            putExtra(Intent.EXTRA_TEXT, sanitizedReport)
        }
        val chooser = Intent.createChooser(sendIntent, "Share crash log").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(chooser)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    private fun extractHeaderValue(content: String, prefix: String): String {
        return content.lineSequence()
            .firstOrNull { it.startsWith(prefix) }
            ?.removePrefix(prefix)
            ?.trim()
            .orEmpty()
    }

    private fun buildSummaryLine(throwable: Throwable): String {
        val name = throwable::class.java.simpleName.ifBlank { throwable::class.java.name }
        val msg = throwable.message?.replace('\n', ' ')?.trim()?.take(180).orEmpty()
        return if (msg.isNotEmpty()) "$name: $msg" else name
    }

    private fun formatUtc(timestampMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(timestampMs))
    }
}
