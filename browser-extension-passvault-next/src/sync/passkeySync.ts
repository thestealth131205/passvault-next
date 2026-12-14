import type { PasskeySyncEntryDto } from '@/api/types'
import { parseCredentialBlob, serializeCredentialBlob, type EncryptedPasskeyCredential } from '@/crypto/passkeyVaultCodec'

/**
 * Delta-Sync-Logik für Passkeys nach docs/crypto-spec.md Abschnitt 12.4 — reine, von
 * API-Client/Krypto entkoppelte Merge-Entscheidungen (Pendant zu `crypto/vault_sync.ts` aus der
 * Modulstruktur in Abschnitt 12.6), damit die Konfliktregeln unabhängig vom
 * Service-Worker-Zustand nachvollziehbar/testbar bleiben. Die eigentliche Ver-/Entschlüsselung
 * sowie die API-Aufrufe orchestriert `background/passkeySession.ts`.
 */

export interface PullResult {
    /** `credentialId -> entschlüsselbares Blob-Objekt`, nach Anwenden aller Remote-Änderungen. */
    updated: Map<string, EncryptedPasskeyCredential>
    /** `credentialId`s, die als Tombstone (`deleted: true`) ankamen und lokal entfernt wurden. */
    tombstoned: string[]
    cursor: number
}

/**
 * Metadaten-Konfliktregel (12.4.2): Last-Write-Wins zuerst über `revision`, bei Gleichstand über
 * `updated_at` (ISO-8601-String, lexikographisch vergleichbar) — ein aus einem `GET ?since=`
 * stammender Remote-Eintrag ist per Konstruktion ohnehin immer neuer oder gleich dem lokal
 * bekannten Stand, diese Funktion ist daher hauptsächlich zur Absicherung gegen doppelte/veraltete
 * Zustellung da.
 */
export function remoteWinsOverLocal(local: EncryptedPasskeyCredential | undefined, remote: EncryptedPasskeyCredential): boolean {
    if (!local) return true
    if (remote.sync_meta.revision !== local.sync_meta.revision) {
        return remote.sync_meta.revision > local.sync_meta.revision
    }
    return remote.updated_at >= local.updated_at
}

/**
 * Wendet eine Seite von Sync-Einträgen (aus `GET /passkeys?since=`) auf den lokalen
 * Credential-Bestand an. Tombstones (`deleted: true`) werden entfernt, niemals wieder auferstehen
 * gelassen (12.4.1, Punkt 1) — ein späterer, lokal erzeugter Eintrag mit derselben `credentialId`
 * kann das nur durch eine neue, höhere `revision` überschreiben (was hier über
 * {@link remoteWinsOverLocal} ohnehin korrekt gehandhabt wird).
 */
export function applyPull(
    local: ReadonlyMap<string, EncryptedPasskeyCredential>,
    remoteEntries: readonly PasskeySyncEntryDto[],
): PullResult {
    const updated = new Map(local)
    const tombstoned: string[] = []
    let cursor = 0

    for (const entry of remoteEntries) {
        cursor = Math.max(cursor, entry.updatedAt)

        if (entry.deleted) {
            updated.delete(entry.credentialId)
            tombstoned.push(entry.credentialId)
            continue
        }

        const remoteCredential = parseCredentialBlob(entry.blob)
        const localCredential = local.get(entry.credentialId)
        if (remoteWinsOverLocal(localCredential, remoteCredential)) {
            updated.set(entry.credentialId, remoteCredential)
        }
    }

    return { updated, tombstoned, cursor }
}

/** `sign_count`-Merge bei Schreibkonflikten (12.4.2): niemals das Maximum unterschreiten. */
export function mergeSignCount(localSignCount: number, remoteSignCount: number): number {
    return Math.max(localSignCount, remoteSignCount)
}

/** Serialisiert einen (lokal geänderten) Credential für `POST`/`PUT /passkeys` — reiner Formatierungs-Helfer. */
export function credentialToBlob(credential: EncryptedPasskeyCredential): string {
    return serializeCredentialBlob(credential)
}
