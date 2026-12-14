package de.letheapp.passvaultnext.importer

/**
 * Minimaler, abhängigkeitsfreier CSV-Parser für den Import-Flow (Schritt 5). Unterstützt
 * Anführungszeichen-maskierte Felder mit eingebetteten Kommas/Zeilenumbrüchen sowie `""` als
 * escapetes Anführungszeichen — deckt die Exportformate von Chrome, Bitwarden, 1Password und
 * generischen CSV-Exports ab, ohne eine externe Bibliothek einzubinden. Entspricht
 * nextcloud-passvault-next/src/import/csvParser.ts.
 */
object CsvParser {
    fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false

        fun pushField() {
            row.add(field.toString())
            field.setLength(0)
        }
        fun pushRow() {
            pushField()
            rows.add(row)
            row = mutableListOf()
        }

        var i = 0
        while (i < text.length) {
            val char = text[i]

            if (inQuotes) {
                if (char == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(char)
                }
                i++
                continue
            }

            when (char) {
                '"' -> inQuotes = true
                ',' -> pushField()
                '\r' -> {
                    // wird mit folgendem \n übersprungen, oder allein als Zeilenende behandelt
                    if (i + 1 >= text.length || text[i + 1] != '\n') {
                        pushRow()
                    }
                }
                '\n' -> pushRow()
                else -> field.append(char)
            }
            i++
        }

        if (field.isNotEmpty() || row.isNotEmpty()) {
            pushRow()
        }

        return rows.filter { it.size > 1 || (it.size == 1 && it[0] != "") }
    }
}
