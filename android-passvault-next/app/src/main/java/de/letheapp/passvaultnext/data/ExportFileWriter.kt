package de.letheapp.passvaultnext.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Schreibt die CSV-Export-Datei in den öffentlichen "Documents/PassVaultNext"-Ordner — exakt
 * dasselbe MediaStore- (API 29+, Scoped Storage) bzw. klassische File-API-Vorgehen (API 26–28)
 * wie [CrashHandler], damit keine zusätzliche Permission-Logik nötig ist (die bereits vorhandene
 * `WRITE_EXTERNAL_STORAGE`-Permission mit `maxSdkVersion 28` deckt beide Zweige ab).
 */
object ExportFileWriter {
    private const val EXPORT_SUBDIR = "PassVaultNext"

    /** Liefert den für den Nutzer sichtbaren Pfad zurück (zur Anzeige in der UI nach Erfolg). */
    fun writeExportCsv(context: Context, content: String): String {
        val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val fileName = "passvault-export-$timestamp.csv"

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeViaMediaStore(context, fileName, content)
        } else {
            writeViaLegacyFile(fileName, content)
        }
    }

    private fun writeViaMediaStore(context: Context, fileName: String, content: String): String {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$EXPORT_SUBDIR")
        }
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("Export-Datei konnte nicht angelegt werden.")
        resolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
            ?: throw IllegalStateException("Export-Datei konnte nicht beschrieben werden.")
        return "Documents/$EXPORT_SUBDIR/$fileName"
    }

    private fun writeViaLegacyFile(fileName: String, content: String): String {
        @Suppress("DEPRECATION")
        val documentsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val dir = File(documentsDir, EXPORT_SUBDIR)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, fileName)
        file.writeText(content)
        return file.absolutePath
    }
}
