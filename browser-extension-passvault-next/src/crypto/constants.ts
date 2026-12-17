/**
 * Zentrale Konstanten aus docs/crypto-spec.md (v1, kdfVersion = 1).
 *
 * Dies ist die eigenständige Browser-Extension-Portierung von
 * `nextcloud-passvault-next/src/crypto/constants.ts` — bewusst ohne Cross-Import zwischen den
 * Unterprojekten, damit die Extension für sich allein buildbar bleibt. Jeder Wert hier referenziert
 * den Abschnitt der Spezifikation, aus dem er stammt — Abweichungen zwischen Nextcloud-Frontend,
 * Android und Browser-Erweiterung sind laut Spezifikation ein Bug, daher keine lokalen
 * Default-Überschreibungen außerhalb dieser Datei.
 */

/** Abschnitt 2: Argon2id-Parameter für kdfVersion = 1. */
export const KDF_VERSION_1 = {
    version: 1,
    m: 65536,
    t: 3,
    p: 4,
} as const

/** Abschnitt 2: feste Byte-Längen. */
export const USER_SALT_LENGTH = 16
export const SERVER_SALT_LENGTH = 16
export const KEY_LENGTH = 32 // AK, AWK, MK, ASK, VK
export const NONCE_LENGTH = 12
export const TAG_LENGTH = 16

/** Abschnitt 7: Envelope-Version und -Aufbau (Version-Byte || Nonce || Ciphertext || Tag). */
export const ENVELOPE_VERSION = 0x01
export const ENVELOPE_OVERHEAD = 1 + NONCE_LENGTH + TAG_LENGTH

/** Abschnitt 3: HKDF-Info-Strings — versioniert, niemals stillschweigend geändert. */
export const HKDF_INFO_AUTH_KEY_V1 = 'passvault-next/auth-key/v1'
export const HKDF_INFO_WRAP_KEY_V1 = 'passvault-next/wrap-key/v1'

/** Abschnitt 7: AAD-Präfixe je Blob-Typ. */
export function aadAccountKey(userId: string): string {
    return `account-key|v1|${userId}`
}

export function aadVaultKey(vaultId: string): string {
    return `vault-key|v1|${vaultId}`
}

export function aadItem(vaultId: string, itemId: string): string {
    return `item|v1|${vaultId}|${itemId}`
}

export function aadAttachment(vaultId: string, itemId: string, attachmentId: string): string {
    return `attachment|v1|${vaultId}|${itemId}|${attachmentId}`
}

/** Abschnitt 8: harte Obergrenze an Verschlüsselungsvorgängen je VK, bevor eine Rotation nötig ist. */
export const VK_ENCRYPTION_LIMIT = 2 ** 20

/** Abschnitt 7: Klartext-Schema eines Tresor-Eintrags. */
export const ITEM_SCHEMA_VERSION = 1

export interface ItemCustomField {
    label: string
    value: string
    sensitive: boolean
}

/**
 * Abschnitt 7.1: Kategorie eines Eintrags — identisch zum Nextcloud-Frontend und zur Android-App.
 * Fehlt das Feld (ältere Einträge), wird sie über `resolveItemCategory()` abgeleitet.
 */
export type ItemCategory = 'app' | 'website' | 'passkey' | 'pin' | 'note'

const ITEM_CATEGORIES: readonly string[] = ['app', 'website', 'passkey', 'pin', 'note']

export function resolveItemCategory(item: Pick<ItemPlaintext, 'category' | 'url'>): ItemCategory {
    if (item.category && ITEM_CATEGORIES.includes(item.category)) {
        return item.category
    }
    return item.url.toLowerCase().startsWith('androidapp://') ? 'app' : 'website'
}

/** Nur Logins (Apps/Webseiten) werden per Autofill angeboten (Abschnitt 7.1). */
export function isAutofillCandidate(item: Pick<ItemPlaintext, 'category' | 'url'>): boolean {
    const category = resolveItemCategory(item)
    return category === 'app' || category === 'website'
}

export interface ItemPlaintext {
    schemaVersion: number
    /** Abschnitt 7.1 — beim Aktualisieren immer unverändert mitschreiben. */
    category?: ItemCategory
    title: string
    username: string
    password: string
    url: string
    notes: string
    totpSecret: string
    customFields: ItemCustomField[]
}

/** Erzeugt ein leeres, aber vollständiges Klartext-Objekt für einen neuen Tresor-Eintrag. */
export function emptyItemPlaintext(): ItemPlaintext {
    return {
        schemaVersion: ITEM_SCHEMA_VERSION,
        category: 'website',
        title: '',
        username: '',
        password: '',
        url: '',
        notes: '',
        totpSecret: '',
        customFields: [],
    }
}

/**
 * Klartext-Struktur eines Dateianhangs (Abschnitt 7): Dateiname und MIME-Typ sind clientseitige
 * Metadaten und müssen daher mitverschlüsselt werden — der Server kennt nach Abschnitt 7 nur den
 * fertigen Envelope, niemals Dateiname/Typ im Klartext. `data` ist der rohe Dateiinhalt,
 * Base64-kodiert innerhalb des JSON-Klartexts (gleiches Muster wie `ItemPlaintext`).
 */
export const ATTACHMENT_SCHEMA_VERSION = 1

export interface AttachmentPlaintext {
    schemaVersion: number
    fileName: string
    mimeType: string
    data: string
}
