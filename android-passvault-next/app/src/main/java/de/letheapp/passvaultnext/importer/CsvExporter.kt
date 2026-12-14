package de.letheapp.passvaultnext.importer

import de.letheapp.passvaultnext.crypto.ItemPlaintext

/**
 * Baut aus entschlüsselten [ItemPlaintext]-Einträgen eine CSV mit der Kopfzeile
 * `name,url,username,password,note` — das Format von Google Password Manager / Brave-Exporten,
 * damit die erzeugte Datei sowohl dort importierbar ist als auch beim Re-Import über
 * [ImportMapping] (Aliase "name"/"url"/"username"/"password"/"note" sind dort bereits gelistet)
 * wieder korrekt erkannt wird. Rein clientseitig, verlässt das Gerät nie unverschlüsselt über
 * das Netzwerk — nur über das vom Nutzer gewählte Dateiziel.
 */
object CsvExporter {
    private val HEADER = listOf("name", "url", "username", "password", "note")

    fun buildCsv(items: List<ItemPlaintext>): String {
        val builder = StringBuilder()
        appendRow(builder, HEADER)
        for (item in items) {
            appendRow(builder, listOf(item.title, item.url, item.username, item.password, item.notes))
        }
        return builder.toString()
    }

    private fun appendRow(builder: StringBuilder, fields: List<String>) {
        builder.append(fields.joinToString(",") { escapeField(it) })
        builder.append("\r\n")
    }

    /** Muss [CsvParser]s Escaping exakt spiegeln, da sonst Felder mit `,`/`"`/Zeilenumbruch beim Re-Import zerbrechen. */
    private fun escapeField(value: String): String {
        val needsQuoting = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
        return if (needsQuoting) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }
    }
}
