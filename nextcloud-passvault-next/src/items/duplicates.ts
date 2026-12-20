import type { ItemCategory, ItemPlaintext } from '../crypto/constants'
import { resolveItemCategory } from '../crypto/constants'
import { itemSiteKey } from '../matching/domain'
import type { ItemTimestamps } from './timestamps'
import { compareNewestFirst } from './timestamps'

/**
 * Dubletten-Erkennung (docs/crypto-spec.md Abschnitt 18.3) — rein clientseitig über die bereits
 * entschlüsselten Einträge aller Tresore, der Server erfährt davon nichts.
 *
 * Zwei Einträge gelten als doppelt, wenn sie denselben Schlüssel haben:
 * - Logins (Apps und Webseiten): gleiche Seite nach [itemSiteKey] und gleicher Benutzername
 *   (ohne Leerzeichen am Rand, ohne Groß-/Kleinschreibung). App- und Webseiten-Einträge derselben
 *   Seite landen in derselben Gruppe — so wird z. B. ein in der Android-App über „In PassVault
 *   speichern?" angelegter Login als Dublette des importierten Webseiten-Logins erkannt.
 *   Lässt sich keine Seite bestimmen, zählen Titel und Benutzername.
 * - Passkey-Notizen: wie Logins, aber nur untereinander.
 * - Pins und Notizen: gleicher Titel und identischer Inhalt (PIN/Passwort, Text, Zusatzfelder).
 *
 * Der Abgleich ist absichtlich unabhängig davon, woher ein Eintrag stammt (CSV-Import, Android,
 * Browser-Erweiterung, Web-Oberfläche).
 */
export interface DuplicateEntry {
    itemId: string
    vaultId: string
    item: ItemPlaintext
    timestamps: ItemTimestamps
}

export interface DuplicateGroup {
    key: string
    /** Lesbare Bezeichnung der Gruppe, z. B. `dhl.de · max@example.com`. */
    label: string
    category: ItemCategory
    /** Neuester Eintrag zuerst (Abschnitt 18.1). */
    entries: DuplicateEntry[]
}

function normalizeText(value: string): string {
    return value.trim().toLowerCase()
}

function contentFingerprint(item: ItemPlaintext): string {
    const fields = item.customFields
        .map((f) => `${f.label.trim()}=${f.value}`)
        .sort()
        .join('\u0000')
    return JSON.stringify([item.password, item.notes.trim(), item.totpSecret.trim(), fields])
}

/** Schlüssel und Anzeigename eines Eintrags; `null`, wenn er nicht sinnvoll vergleichbar ist. */
export function duplicateKeyOf(item: ItemPlaintext): { key: string; label: string; category: ItemCategory } | null {
    const category = resolveItemCategory(item)
    const username = normalizeText(item.username)
    const title = normalizeText(item.title)

    if (category === 'app' || category === 'website' || category === 'passkey') {
        const group = category === 'passkey' ? 'passkey' : 'login'
        const site = itemSiteKey(item)
        if (site !== null) {
            return {
                key: `${group}|site:${site}|${username}`,
                label: username ? `${site} · ${item.username.trim()}` : `${site} · (ohne Benutzername)`,
                category,
            }
        }
        if (!title && !username) {
            return null
        }
        return {
            key: `${group}|title:${title}|${username}`,
            label: username ? `${item.title.trim()} · ${item.username.trim()}` : item.title.trim(),
            category,
        }
    }

    if (!title && !item.password && !item.notes.trim()) {
        return null
    }
    return {
        key: `${category}|${title}|${contentFingerprint(item)}`,
        label: item.title.trim() || '(ohne Titel)',
        category,
    }
}

/** Gruppiert alle Einträge und liefert nur Gruppen mit mindestens zwei Einträgen. */
export function findDuplicateGroups(entries: DuplicateEntry[]): DuplicateGroup[] {
    const groups = new Map<string, DuplicateGroup>()
    for (const entry of entries) {
        const key = duplicateKeyOf(entry.item)
        if (key === null) {
            continue
        }
        const existing = groups.get(key.key)
        if (existing) {
            existing.entries.push(entry)
        } else {
            groups.set(key.key, { key: key.key, label: key.label, category: key.category, entries: [entry] })
        }
    }

    const result = [...groups.values()].filter((group) => group.entries.length > 1)
    for (const group of result) {
        group.entries.sort(compareNewestFirst)
    }
    // Gruppen mit den meisten Dubletten zuerst, dann alphabetisch.
    return result.sort((a, b) => b.entries.length - a.entries.length || a.label.localeCompare(b.label, 'de'))
}

/** Alle Einträge außer dem jeweils neuesten — Vorauswahl für „Ältere Dubletten auswählen". */
export function olderDuplicateIds(groups: DuplicateGroup[]): string[] {
    return groups.flatMap((group) => group.entries.slice(1).map((entry) => entry.itemId))
}
