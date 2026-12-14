package de.letheapp.passvaultnext

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Globaler Uncaught-Exception-Handler: schreibt vor dem Prozess-Ende den vollen Stacktrace
 * als Textdatei nach `filesDir/crashlogs/`, damit ein Absturz (z. B. direkt nach Eingabe des
 * Tresor-Master-Passworts) nachträglich diagnostizierbar ist, auch ohne angeschlossenes `adb logcat`.
 * Delegiert danach an den vorherigen Default-Handler, damit sich die App weiterhin normal beendet.
 */
class CrashHandler(
    private val appContext: Context,
    private val previousHandler: Thread.UncaughtExceptionHandler?,
) : Thread.UncaughtExceptionHandler {

    override fun uncaughtException(thread: Thread, throwable: Throwable) {
        try {
            writeCrashLog(thread, throwable)
        } catch (_: Throwable) {
            // Darf das Crash-Reporting selbst niemals sekundär zum Absturz bringen.
        }
        previousHandler?.uncaughtException(thread, throwable)
    }

    private fun writeCrashLog(thread: Thread, throwable: Throwable) {
        val dir = File(appContext.filesDir, "crashlogs")
        if (!dir.exists()) dir.mkdirs()

        val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val file = File(dir, "crash_$timestamp.log")

        val stackTrace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()

        file.writeText(
            buildString {
                appendLine("PassVault Next Crash Log")
                appendLine("Zeitpunkt: $timestamp")
                appendLine("Thread: ${thread.name}")
                appendLine("App-Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("Gerät: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine()
                append(stackTrace)
            },
        )

        pruneOldLogs(dir)
    }

    /** Behält nur die letzten 20 Crash-Logs, damit der interne Speicher nicht unbegrenzt wächst. */
    private fun pruneOldLogs(dir: File) {
        val logs = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        logs.drop(20).forEach { it.delete() }
    }

    companion object {
        /** Liste aller bisher geschriebenen Crash-Logs, neueste zuerst — für eine spätere "Crash-Logs anzeigen/teilen"-UI. */
        fun listCrashLogs(context: Context): List<File> {
            val dir = File(context.filesDir, "crashlogs")
            return dir.listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()
        }
    }
}
