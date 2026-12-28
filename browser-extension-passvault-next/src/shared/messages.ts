import type { ItemPlaintext } from '@/crypto/constants'
import type { AttachmentMetaDto } from '@/api/types'
import type { PasskeyMetadataForRp } from '@/background/passkeySession'
import type { UpdateStatus } from '@/shared/updateCheck'

/**
 * `chrome.runtime`-Messaging-Vertrag zwischen Popup, Options-Seite, Content-Scripts und dem
 * Hintergrund-Service-Worker (`src/background/index.ts`). Der Service Worker ist die einzige
 * Komponente, die jemals entschlüsseltes Schlüsselmaterial oder entschlüsselte Tresor-Einträge im
 * Speicher hält (Abschnitt 11) — Popup/Content-Script fragen bei Bedarf danach, sie cachen selbst
 * nichts Sensibles über das Ende einer einzelnen Nachricht hinaus.
 */

export type SessionStatus = 'loading' | 'needs_registration' | 'locked' | 'unlocked' | 'error'

export interface SessionStatusPayload {
    status: SessionStatus
    userId: string | null
    activeVaultId: string | null
    vaultIds: string[]
    autoLockMinutes: number
    errorMessage?: string
}

export interface VaultItemSummary {
    itemId: string
    vaultId: string
    item: ItemPlaintext
    /** Anlegezeitpunkt in ms (Abschnitt 18.1, verschlüsselter Wert oder Server-Zeitstempel), 0 = unbekannt. */
    createdAt: number
    /** Letzter Änderungszeitpunkt in ms; Listen sind danach absteigend sortiert (neu → alt). */
    updatedAt: number
}

/** Nachrichten, die an den Hintergrund-Service-Worker gesendet werden (Request-Teil). */
export type BackgroundRequest =
    | { type: 'GET_SESSION_STATUS' }
    | { type: 'REGISTER'; password: string }
    | { type: 'UNLOCK'; password: string }
    | { type: 'LOCK' }
    | { type: 'CHANGE_PASSWORD'; oldPassword: string; newPassword: string }
    | { type: 'LIST_VAULTS' }
    | { type: 'SELECT_VAULT'; vaultId: string }
    | { type: 'CREATE_VAULT' }
    | { type: 'DELETE_VAULT'; vaultId: string }
    | { type: 'LIST_ACTIVE_VAULT_ITEMS' }
    | { type: 'FIND_ITEMS_FOR_DOMAIN'; hostname: string; pathname?: string }
    | { type: 'CHECK_LOCKED_MATCH_FOR_DOMAIN'; hostname: string }
    | { type: 'CREATE_ITEM'; item: ItemPlaintext }
    | { type: 'UPDATE_ITEM'; itemId: string; item: ItemPlaintext }
    | { type: 'DELETE_ITEM'; itemId: string }
    | { type: 'GENERATE_PASSWORD' }
    | { type: 'RECORD_SUBMITTED_CREDENTIALS'; hostname: string; username: string; password: string }
    | { type: 'STASH_PENDING_SAVE'; pending: PendingSaveCredentials }
    | { type: 'TAKE_PENDING_SAVE' }
    | { type: 'LOAD_ATTACHMENTS'; itemId: string }
    | { type: 'UPLOAD_ATTACHMENT'; itemId: string; fileName: string; mimeType: string; dataBase64: string }
    | { type: 'DOWNLOAD_ATTACHMENT'; attachmentId: string; itemId: string }
    | { type: 'DELETE_ATTACHMENT'; attachmentId: string; itemId: string }
    | { type: 'PASSKEY_LIST_ALL' }
    | { type: 'PASSKEY_LIST_FOR_RP'; rpId: string }
    | { type: 'PASSKEY_CREATE'; rpId: string; userHandleB64u: string; userName: string; userDisplayName: string; excludeCredentialIds: string[] }
    | { type: 'PASSKEY_SIGN'; credentialIdB64u: string; clientDataHashB64u: string }
    | { type: 'PASSKEY_DELETE'; credentialIdB64u: string }
    | { type: 'GET_UPDATE_STATUS' }
    | { type: 'CHECK_FOR_UPDATE' }

/** Generische Response-Hülle: entweder Erfolg mit Daten, oder ein maschinenlesbarer Fehler-Code. */
export type BackgroundResponse<T = unknown> =
    | { ok: true; data: T }
    | { ok: false; error: string; message?: string }

/** Nachrichten vom Hintergrund-Service-Worker an Popup/Content-Scripts (z. B. Broadcast bei Sperrung). */
export type BackgroundBroadcast =
    | { type: 'SESSION_STATUS_CHANGED'; status: SessionStatusPayload }
    | { type: 'UPDATE_STATUS_CHANGED'; status: UpdateStatus }

export interface PendingSaveCredentials {
    hostname: string
    pageUrl: string
    username: string
    password: string
    existingItemId: string | null
}

/**
 * Nachrichten von Popup an das Content-Script einer bestimmten Tab (`chrome.tabs.sendMessage`,
 * nicht `chrome.runtime.sendMessage` — anderer Zustellweg, siehe `src/content/index.ts`). Dient
 * dem manuellen "Ausfüllen"-Button im Popup (Eintrag-Details), der unabhängig vom
 * domain-gematchten Autofill-Dropdown direkt einen vom Nutzer gewählten Eintrag in die aktive
 * Seite einfüllt.
 */
export type ContentScriptRequest = { type: 'FILL_ITEM'; item: VaultItemSummary }

/**
 * Antwort auf `DOWNLOAD_ATTACHMENT`: entschlüsselter Klartext des Anhangs (Abschnitt 7) — `data`
 * bleibt hier bewusst Base64-kodiert (Transport über `chrome.runtime`-Messaging, gleiches Muster
 * wie alle anderen Blob-Felder), die aufrufende Seite (Optionsseite) dekodiert es erst unmittelbar
 * vor dem Erzeugen des Download-`Blob`.
 */
export interface DownloadedAttachment {
    fileName: string
    mimeType: string
    dataBase64: string
}

export type { AttachmentMetaDto, PasskeyMetadataForRp }

