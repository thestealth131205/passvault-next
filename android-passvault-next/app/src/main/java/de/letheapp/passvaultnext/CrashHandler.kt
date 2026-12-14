package de.letheapp.passvaultnext

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Globaler Uncaught-Exception-Handler: schreibt vor dem Prozess-Ende den vollen Stacktrace
 * als Textdatei in den öffentlichen "Documents"-Ordner (Unterordner "PassVaultNext"), damit ein
 * Absturz (z. B. direkt nach Eingabe des Tresor-Master-Passworts) ohne ADB/Root über eine normale
 * Dateimanager-App einsehbar ist. Ab Android 10 (API 29) ist der direkte Dateizugriff auf den
 * öffentlichen Speicher durch Scoped Storage verboten — dort wird daher über `MediaStore`
 * geschrieben. Auf API 26–28 (unterhalb von Scoped Storage) wird noch per klassischem `File`-API
 * in `Environment.getExternalStoragePublicDirectory` geschrieben, was dort ohne Laufzeit-Permission
 * funktioniert, solange die App selbst keine Runtime-Permission-Abfrage erzwingt.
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
        val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val fileName = "crash_$timestamp.log"

        val stackTrace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        val content = buildString {
            appendLine("PassVault Next Crash Log")
            appendLine("Zeitpunkt: $timestamp")
            appendLine("Thread: ${thread.name}")
            appendLine("App-Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Gerät: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine()
            append(stackTrace)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeViaMediaStore(fileName, content)
        } else {
            writeViaLegacyFile(fileName, content)
        }
    }

    private fun writeViaMediaStore(fileName: String, content: String) {
        val resolver = appContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$CRASH_LOG_SUBDIR")
        }
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: return
        resolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }

        pruneOldMediaStoreLogs(resolver, collection)
    }

    private fun writeViaLegacyFile(fileName: String, content: String) {
        @Suppress("DEPRECATION")
        val documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val dir = File(documentsDir, CRASH_LOG_SUBDIR)
        if (!dir.exists()) dir.mkdirs()
        File(dir, fileName).writeText(content)
        pruneOldLegacyLogs(dir)
    }

    /** Behält nur die letzten 20 Crash-Logs, damit der Documents-Ordner nicht unbegrenzt wächst. */
    private fun pruneOldLegacyLogs(dir: File) {
        val logs = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        logs.drop(20).forEach { it.delete() }
    }

    private fun pruneOldMediaStoreLogs(resolver: android.content.ContentResolver, collection: android.net.Uri) {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ?"
        val selectionArgs = arrayOf("${Environment.DIRECTORY_DOCUMENTS}/$CRASH_LOG_SUBDIR/")
        resolver.query(collection, projection, selection, selectionArgs, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            var row = 0
            while (cursor.moveToNext()) {
                row++
                if (row > 20) {
                    val id = cursor.getLong(idColumn)
                    val itemUri = android.content.ContentUris.withAppendedId(collection, id)
                    resolver.delete(itemUri, null, null)
                }
            }
        }
    }

    companion object {
        private const val CRASH_LOG_SUBDIR = "PassVaultNext"
    }
}
