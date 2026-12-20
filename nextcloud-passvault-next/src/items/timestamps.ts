import type { ItemDto } from '../api/types'
import type { ItemPlaintext } from '../crypto/constants'
import { isValidItemTimestamp } from '../crypto/keyHierarchy'

/**
 * Anlege- und Änderungszeitpunkt eines Eintrags (docs/crypto-spec.md Abschnitt 18.1).
 *
 * Vorrang haben die verschlüsselten Zeitstempel im Eintrag selbst (`createdAt`/`updatedAt`,
 * Millisekunden). Fehlen sie (Einträge aus der Zeit davor oder von älteren Client-Versionen),
 * gelten die Server-Zeitstempel aus `ItemDto` (Sekunden). Gibt es auch die nicht, ist das
 * Ergebnis 0 — solche Einträge stehen beim Sortieren ganz hinten.
 */
export interface ItemTimestamps {
    createdAt: number
    updatedAt: number
}

export function resolveItemTimestamps(item: ItemPlaintext, dto?: Pick<ItemDto, 'createdAt' | 'updatedAt'>): ItemTimestamps {
    const serverCreated = dto && dto.createdAt > 0 ? dto.createdAt * 1000 : 0
    const serverUpdated = dto && dto.updatedAt > 0 ? dto.updatedAt * 1000 : 0
    const createdAt = isValidItemTimestamp(item.createdAt) ? item.createdAt : serverCreated
    const updatedAt = isValidItemTimestamp(item.updatedAt) ? item.updatedAt : (serverUpdated || createdAt)
    return { createdAt, updatedAt: Math.max(updatedAt, createdAt) }
}

/** Sortierfunktion „neu → alt" nach Änderungszeitpunkt, bei Gleichstand nach Titel. */
export function compareNewestFirst(
    a: { timestamps: ItemTimestamps; item: ItemPlaintext },
    b: { timestamps: ItemTimestamps; item: ItemPlaintext },
): number {
    if (b.timestamps.updatedAt !== a.timestamps.updatedAt) {
        return b.timestamps.updatedAt - a.timestamps.updatedAt
    }
    return a.item.title.localeCompare(b.item.title, 'de')
}

const DATE_TIME_FORMAT = new Intl.DateTimeFormat('de-DE', {
    day: '2-digit',
    month: '2-digit',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
})

/** `20.12.2026, 03:49` — oder „unbekannt" für 0. */
export function formatItemTimestamp(millis: number): string {
    return millis > 0 ? DATE_TIME_FORMAT.format(new Date(millis)) : 'unbekannt'
}
