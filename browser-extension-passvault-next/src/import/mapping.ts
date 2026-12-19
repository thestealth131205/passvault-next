import { ANDROID_APP_URL_PREFIX, GOOGLE_ANDROID_URL_PREFIX, ITEM_SCHEMA_VERSION, androidPackageFromUrl, resolveItemCategory } from '@/crypto/constants'
import type { ItemPlaintext } from '@/crypto/constants'
import { parseCsv } from './csvParser'

/**
 * Eigenständige Browser-Extension-Portierung von
 * `nextcloud-passvault-next/src/import/mapping.ts` (bewusst ohne Cross-Import, siehe
 * `csvParser.ts`).
 *
 * Erkannte Spaltennamen je `ItemPlaintext`-Feld, case-insensitiv — deckt die gängigen
 * Export-Spaltennamen von Chrome, Bitwarden, 1Password (CSV-Export) und generischen Exporten ab.
 * Erste Übereinstimmung gewinnt, daher sind spezifischere Namen vor generischeren gelistet.
 */
const HEADER_ALIASES: Record<keyof Pick<ItemPlaintext, 'title' | 'username' | 'password' | 'url' | 'notes'>, string[]> = {
    title: ['title', 'name'],
    username: ['username', 'login_username', 'login username', 'user'],
    password: ['password', 'login_password', 'login password'],
    url: ['url', 'login_uri', 'login uri', 'website'],
    notes: ['notes', 'note', 'extra'],
}

export interface ImportRowResult {
    item: ItemPlaintext
    rowIndex: number
}

export interface ImportParseResult {
    headers: string[]
    items: ImportRowResult[]
    skippedRows: number
}

function findColumnIndex(headers: string[], aliases: string[]): number {
    const normalized = headers.map((h) => h.trim().toLowerCase())
    for (const alias of aliases) {
        const index = normalized.indexOf(alias)
        if (index !== -1) {
            return index
        }
    }
    return -1
}

const URL_WITH_SCHEME = /^[a-z][a-z0-9+.-]*:\/\//i

/**
 * Repariert Zeilen mit mehr Feldern als die Kopfzeile. Google/Chrome setzen den App-Namen beim
 * Export nicht in Anführungszeichen, ein Komma darin (`Aufladen - Guthaben, Giftcard`) schiebt dann
 * alle folgenden Spalten nach rechts — das Passwort landete im Notizfeld. Die überzähligen Felder
 * werden wieder zum Titel zusammengefügt, und zwar genau so viele, bis an der URL-Stelle tatsächlich
 * eine URL mit Schema steht. Bleiben danach noch Felder übrig und ist die Notizspalte die letzte,
 * gehören sie zur Notiz. Lässt sich die Zeile so nicht eindeutig reparieren, bleibt sie unverändert.
 * Identisch zu `ImportMapping.repairShiftedRow()` in der Android-App.
 */
function repairShiftedRow(row: string[], columnCount: number, titleIndex: number, urlIndex: number, notesIndex: number): string[] {
    const extra = row.length - columnCount
    if (extra <= 0 || titleIndex === -1 || urlIndex === -1 || titleIndex >= urlIndex) {
        return row
    }

    for (let merged = 1; merged <= extra; merged++) {
        if (!URL_WITH_SCHEME.test((row[urlIndex + merged] ?? '').trim())) {
            continue
        }

        const repaired = [
            ...row.slice(0, titleIndex),
            row.slice(titleIndex, titleIndex + merged + 1).join(','),
            ...row.slice(titleIndex + merged + 1),
        ]

        if (repaired.length > columnCount) {
            if (notesIndex !== columnCount - 1) {
                continue
            }
            return [...repaired.slice(0, notesIndex), repaired.slice(notesIndex).join(',')]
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
function normalizeImportedUrl(url: string): string {
    if (!url.toLowerCase().startsWith(GOOGLE_ANDROID_URL_PREFIX)) {
        return url
    }
    const packageName = androidPackageFromUrl(url)
    return packageName !== null ? ANDROID_APP_URL_PREFIX + packageName : url
}

/**
 * Parst eine generische Passwort-Export-CSV und mappt sie auf `ItemPlaintext[]` (Abschnitt 7 der
 * Krypto-Spezifikation). Zeilen ohne erkennbaren Titel werden übersprungen — ein Eintrag ohne
 * Titel ist in der UI nicht sinnvoll darstellbar/bearbeitbar.
 */
export function parseImportCsv(text: string): ImportParseResult {
    const rows = parseCsv(text)
    if (rows.length === 0) {
        return { headers: [], items: [], skippedRows: 0 }
    }

    const [headerRow, ...dataRows] = rows
    const headers = headerRow ?? []

    const columns = {
        title: findColumnIndex(headers, HEADER_ALIASES.title),
        username: findColumnIndex(headers, HEADER_ALIASES.username),
        password: findColumnIndex(headers, HEADER_ALIASES.password),
        url: findColumnIndex(headers, HEADER_ALIASES.url),
        notes: findColumnIndex(headers, HEADER_ALIASES.notes),
    }

    const items: ImportRowResult[] = []
    let skippedRows = 0

    dataRows.forEach((rawRow, index) => {
        const row = repairShiftedRow(rawRow, headers.length, columns.title, columns.url, columns.notes)
        const title = columns.title !== -1 ? (row[columns.title] ?? '').trim() : ''
        if (!title) {
            skippedRows++
            return
        }

        const url = normalizeImportedUrl(columns.url !== -1 ? (row[columns.url] ?? '').trim() : '')

        items.push({
            rowIndex: index,
            item: {
                schemaVersion: ITEM_SCHEMA_VERSION,
                category: resolveItemCategory({ url }),
                title,
                username: columns.username !== -1 ? (row[columns.username] ?? '').trim() : '',
                password: columns.password !== -1 ? (row[columns.password] ?? '') : '',
                url,
                notes: columns.notes !== -1 ? (row[columns.notes] ?? '') : '',
                totpSecret: '',
                customFields: [],
            },
        })
    })

    return { headers, items, skippedRows }
}
