/**
 * Minimaler, abhängigkeitsfreier CSV-Parser für den Import-Flow (Schritt 5). Unterstützt
 * Anführungszeichen-maskierte Felder mit eingebetteten Kommas/Zeilenumbrüchen sowie `""` als
 * escapetes Anführungszeichen — deckt die Exportformate von Chrome, Bitwarden, 1Password und
 * generischen CSV-Exports ab, ohne eine externe Bibliothek einzubinden.
 */
export function parseCsv(text: string): string[][] {
    const rows: string[][] = []
    let row: string[] = []
    let field = ''
    let inQuotes = false

    const pushField = (): void => {
        row.push(field)
        field = ''
    }
    const pushRow = (): void => {
        pushField()
        rows.push(row)
        row = []
    }

    for (let i = 0; i < text.length; i++) {
        const char = text[i]

        if (inQuotes) {
            if (char === '"') {
                if (text[i + 1] === '"') {
                    field += '"'
                    i++
                } else {
                    inQuotes = false
                }
            } else {
                field += char
            }
            continue
        }

        if (char === '"') {
            inQuotes = true
        } else if (char === ',') {
            pushField()
        } else if (char === '\r') {
            // wird mit folgendem \n übersprungen, oder allein als Zeilenende behandelt
            if (text[i + 1] !== '\n') {
                pushRow()
            }
        } else if (char === '\n') {
            pushRow()
        } else {
            field += char
        }
    }

    if (field.length > 0 || row.length > 0) {
        pushRow()
    }

    return rows.filter((r) => r.length > 1 || (r.length === 1 && r[0] !== ''))
}
