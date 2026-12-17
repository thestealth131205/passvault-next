import { ITEM_SCHEMA_VERSION } from '@/crypto/constants'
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

    dataRows.forEach((row, index) => {
        const title = columns.title !== -1 ? (row[columns.title] ?? '').trim() : ''
        if (!title) {
            skippedRows++
            return
        }

        items.push({
            rowIndex: index,
            item: {
                schemaVersion: ITEM_SCHEMA_VERSION,
                category: 'website',
                title,
                username: columns.username !== -1 ? (row[columns.username] ?? '').trim() : '',
                password: columns.password !== -1 ? (row[columns.password] ?? '') : '',
                url: columns.url !== -1 ? (row[columns.url] ?? '').trim() : '',
                notes: columns.notes !== -1 ? (row[columns.notes] ?? '') : '',
                totpSecret: '',
                customFields: [],
            },
        })
    })

    return { headers, items, skippedRows }
}
