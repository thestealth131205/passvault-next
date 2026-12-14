package de.letheapp.passvaultnext.importer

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

        dataRows.forEachIndexed { index, row ->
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
                        url = cell(row, urlIndex).trim(),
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
