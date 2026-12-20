/**
 * Zentrale Konstanten aus docs/crypto-spec.md (v1, kdfVersion = 1).
 *
 * Jeder Wert hier referenziert den Abschnitt der Spezifikation, aus dem er stammt — Abweichungen
 * zwischen Nextcloud-Frontend, Android und Browser-Erweiterung sind laut Spezifikation ein Bug,
 * daher keine lokalen Default-Überschreibungen außerhalb dieser Datei.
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

/** Abschnitt 15: AAD für den ASK-verschlüsselten Tresor-Namen. */
export function aadVaultName(vaultId: string): string {
    return `vault-name|v1|${vaultId}`
}

/** Abschnitt 15: maximale Länge eines Tresor-Namens in Zeichen. */
export const VAULT_NAME_MAX_LENGTH = 200

/** Abschnitt 7: Klartext-Schema eines Tresor-Eintrags. */
export const ITEM_SCHEMA_VERSION = 1

export interface ItemCustomField {
    label: string
    value: string
    sensitive: boolean
}

/**
 * Abschnitt 7.1: Kategorie eines Eintrags. Liegt ausschließlich im verschlüsselten Klartext-JSON
 * (der Server sieht sie nie). Fehlt das Feld (Einträge vor Einführung der Kategorien), wird sie
 * über `resolveItemCategory()` abgeleitet.
 */
export type ItemCategory = 'app' | 'website' | 'passkey' | 'pin' | 'note'

export const ITEM_CATEGORIES: readonly ItemCategory[] = ['app', 'website', 'passkey', 'pin', 'note'] as const

export const ITEM_CATEGORY_LABELS: Record<ItemCategory, string> = {
    app: 'Apps',
    website: 'Webseiten',
    passkey: 'Passkeys',
    pin: 'Pins',
    note: 'Notizen',
}

/** Singular-Bezeichnung für Menüeinträge wie "Neue(r) …". */
export const ITEM_CATEGORY_SINGULAR: Record<ItemCategory, string> = {
    app: 'App',
    website: 'Webseite',
    passkey: 'Passkey',
    pin: 'Pin',
    note: 'Notiz',
}

/** Präfix, mit dem Android-App-Einträge ihre Paket-ID im `url`-Feld ablegen. */
export const ANDROID_APP_URL_PREFIX = 'androidapp://'

/** Format, in dem Google/Chrome/Brave App-Logins exportieren: `android://<Zertifikats-Hash>@<paket>/`. */
export const GOOGLE_ANDROID_URL_PREFIX = 'android://'

/**
 * Paketname eines App-Eintrags oder `null`, wenn die URL keine App bezeichnet. Versteht das eigene
 * Format `androidapp://<paket>` und Googles Exportformat `android://<hash>@<paket>/` (Spec 7.1/17)
 * — identisch zu `ItemCategory.androidPackageFromUrl()` in der Android-App.
 */
export function androidPackageFromUrl(url: string): string | null {
    const raw = url.trim().toLowerCase()
    let rest: string
    if (raw.startsWith(ANDROID_APP_URL_PREFIX)) {
        rest = raw.slice(ANDROID_APP_URL_PREFIX.length)
    } else if (raw.startsWith(GOOGLE_ANDROID_URL_PREFIX)) {
        const withoutScheme = raw.slice(GOOGLE_ANDROID_URL_PREFIX.length)
        rest = withoutScheme.slice(withoutScheme.lastIndexOf('@') + 1)
    } else {
        return null
    }
    const packageName = (rest.split(/[/?#]/)[0] ?? '').trim()
    return packageName.length > 0 ? packageName : null
}

/**
 * Leitet die Kategorie eines Eintrags ab (Abschnitt 7.1): ein gültiges `category`-Feld gewinnt,
 * sonst gilt `androidapp://…` bzw. Googles `android://…@paket` als App und alles andere als Webseite — so bleiben Bestandseinträge
 * ohne Migration korrekt einsortiert.
 */
export function resolveItemCategory(item: Pick<ItemPlaintext, 'category' | 'url'>): ItemCategory {
    if (item.category && (ITEM_CATEGORIES as readonly string[]).includes(item.category)) {
        return item.category
    }
    if (androidPackageFromUrl(item.url) !== null) {
        return 'app'
    }
    return 'website'
}

export interface ItemPlaintext {
    schemaVersion: number
    /** Abschnitt 7.1 — optional für Abwärtskompatibilität mit älteren Einträgen. */
    category?: ItemCategory
    title: string
    username: string
    password: string
    url: string
    notes: string
    totpSecret: string
    customFields: ItemCustomField[]
    /**
     * Abschnitt 7/18.1 — Anlege- und letzter Änderungszeitpunkt als Unix-Zeit in Millisekunden,
     * verschlüsselt im Eintrag. Optional für Einträge aus der Zeit davor; dann gelten die
     * Server-Zeitstempel (`ItemDto.createdAt`/`updatedAt`, Sekunden).
     */
    createdAt?: number
    updatedAt?: number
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
