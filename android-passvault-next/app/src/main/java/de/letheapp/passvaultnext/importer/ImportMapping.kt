package de.letheapp.passvaultnext.importer

import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.crypto.ItemPlaintext

/**
 * Erkannte Spaltennamen je [ItemPlaintext]-Feld, case-insensitiv — deckt die gängigen
 * Export-Spaltennamen von Chrome, Bitwarden, 1Password (CSV-Export) und generischen Exporten ab.
 * Erste Übereinstimmung gewinnt, daher sind spezifischere Namen vor generischeren gelistet.
 * Entspricht nextcloud-passvault-next/src/import/mapping.ts.
 */
private object HeaderAliases {
    val title = listOf("title", "name")
    val username = listOf("username", "login_username", "login username", "user")
    val password = listOf("password", "login_password", "login password")
    val url = listOf("url", "login_uri", "login uri", "website")
    val notes = listOf("notes", "note", "extra")
}

data class ImportRowResult(val item: ItemPlaintext, val rowIndex: Int)

data class ImportParseResult(val headers: List<String>, val items: List<ImportRowResult>, val skippedRows: Int)

object ImportMapping {
    private fun findColumnIndex(headers: List<String>, aliases: List<String>): Int {
        val normalized = headers.map { it.trim().lowercase() }
        for (alias in aliases) {
            val index = normalized.indexOf(alias)
            if (index != -1) {
                return index
            }
        }
        return -1
    }

    private val URL_WITH_SCHEME = Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE)

    /**
     * Repariert Zeilen mit mehr Feldern als die Kopfzeile. Google/Chrome setzen den App-Namen beim
     * Export nicht in Anführungszeichen, ein Komma darin (`Aufladen - Guthaben, Giftcard`) schiebt
     * dann alle folgenden Spalten nach rechts — das Passwort landete im Notizfeld. Die überzähligen
     * Felder werden wieder zum Titel zusammengefügt, und zwar genau so viele, bis an der URL-Stelle
     * tatsächlich eine URL mit Schema steht. Bleiben danach noch Felder übrig und ist die
     * Notizspalte die letzte, gehören sie zur Notiz. Lässt sich die Zeile so nicht eindeutig
     * reparieren, bleibt sie unverändert.
     */
    private fun repairShiftedRow(row: List<String>, columnCount: Int, titleIndex: Int, urlIndex: Int, notesIndex: Int): List<String> {
        val extra = row.size - columnCount
        if (extra <= 0 || titleIndex == -1 || urlIndex == -1 || titleIndex >= urlIndex) return row

        for (merged in 1..extra) {
            if (!URL_WITH_SCHEME.containsMatchIn(row[urlIndex + merged].trim())) continue

            val repaired = mutableListOf<String>()
            repaired.addAll(row.subList(0, titleIndex))
            repaired.add(row.subList(titleIndex, titleIndex + merged + 1).joinToString(","))
            repaired.addAll(row.subList(titleIndex + merged + 1, row.size))

            if (repaired.size > columnCount) {
                if (notesIndex != columnCount - 1) continue
                val tail = repaired.subList(notesIndex, repaired.size).joinToString(",")
                return repaired.subList(0, notesIndex) + tail
            }
            return repaired
        }
        return row
    }

    /**
     * Googles App-Login-Format `android://<Zertifikats-Hash>@<paket>/` wird in das eigene Format
     * `androidapp://<paket>` umgeschrieben (Spec 7.1) — damit landet der Eintrag in der Kategorie
     * „Apps" und zeigt den Paketnamen statt des Hashs.
     */
    private fun normalizeImportedUrl(url: String): String {
        if (!url.startsWith(ItemCategory.GOOGLE_ANDROID_URL_PREFIX, ignoreCase = true)) return url
        val packageName = ItemCategory.androidPackageFromUrl(url) ?: return url
        return ItemCategory.ANDROID_APP_URL_PREFIX + packageName
    }

    /**
     * Parst eine generische Passwort-Export-CSV und mappt sie auf [ItemPlaintext] (Abschnitt 7
     * der Krypto-Spezifikation). Zeilen ohne erkennbaren Titel werden übersprungen — ein Eintrag
     * ohne Titel ist in der UI nicht sinnvoll darstellbar/bearbeitbar.
     */
    fun parseImportCsv(text: String): ImportParseResult {
        val rows = CsvParser.parse(text)
        if (rows.isEmpty()) {
            return ImportParseResult(emptyList(), emptyList(), 0)
        }

        val headers = rows.first()
        val dataRows = rows.drop(1)

        val titleIndex = findColumnIndex(headers, HeaderAliases.title)
        val usernameIndex = findColumnIndex(headers, HeaderAliases.username)
        val passwordIndex = findColumnIndex(headers, HeaderAliases.password)
        val urlIndex = findColumnIndex(headers, HeaderAliases.url)
        val notesIndex = findColumnIndex(headers, HeaderAliases.notes)

        fun cell(row: List<String>, index: Int): String = if (index != -1 && index < row.size) row[index] else ""

        val items = mutableListOf<ImportRowResult>()
        var skippedRows = 0

        dataRows.forEachIndexed { index, rawRow ->
            val row = repairShiftedRow(rawRow, headers.size, titleIndex, urlIndex, notesIndex)
            val title = cell(row, titleIndex).trim()
            if (title.isEmpty()) {
                skippedRows++
                return@forEachIndexed
            }

            items.add(
                ImportRowResult(
                    rowIndex = index,
                    item = ItemPlaintext(
                        title = title,
                        username = cell(row, usernameIndex).trim(),
                        password = cell(row, passwordIndex),
                        url = normalizeImportedUrl(cell(row, urlIndex).trim()),
                        notes = cell(row, notesIndex),
                        totpSecret = "",
                        customFields = emptyList(),
                    ),
                ),
            )
        }

        return ImportParseResult(headers, items, skippedRows)
    }
}
