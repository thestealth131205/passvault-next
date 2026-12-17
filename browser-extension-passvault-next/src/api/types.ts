/**
 * DTOs der Nextcloud-PassVault-API, exakt nach den Controllern in
 * `nextcloud-passvault-next/lib/Controller/` und `nextcloud-passvault-next/appinfo/routes.php`.
 * Alle Byte-Werte (Salts, AK, Blobs) sind hier Base64-Strings, wie sie über die JSON-API
 * transportiert werden — die Umwandlung in/aus `Uint8Array` erfolgt in `src/api/client.ts` bzw.
 * `src/crypto/*`.
 */

export interface KdfParamsDto {
    m: number
    t: number
    p: number
}

export interface AuthParamsResponse {
    registered: boolean
    userSalt?: string
    kdfVersion?: number
    kdfParams?: KdfParamsDto
}

export interface VaultRefDto {
    vaultId: string
    vkBlob: string
}

export interface RegisterRequest {
    userSalt: string
    kdfVersion: number
    kdfParams: KdfParamsDto
    ak: string
    askBlob: string
    vault: VaultRefDto
}

export interface RegisterResponse {
    registered: boolean
    createdAt: number
}

export interface LoginRequest {
    ak: string
}

export interface LoginResponse {
    askBlob: string
    vaults: VaultRefDto[]
}

export interface ChangePasswordRequest {
    oldAk: string
    newUserSalt: string
    newKdfVersion: number
    newKdfParams: KdfParamsDto
    newAk: string
    newAskBlob: string
}

export interface ChangePasswordResponse {
    changed: boolean
}

export interface VaultDto {
    vaultId: string
    vkBlob: string
    /** Abschnitt 15: ASK-verschlüsselter Tresor-Name (in der Erweiterung derzeit nicht angezeigt). */
    nameBlob?: string | null
    encCount: number
    createdAt: number
    updatedAt: number
}

export interface VaultListResponse {
    vaults: VaultDto[]
}

export interface CreateVaultRequest {
    vaultId: string
    vkBlob: string
}

export interface CreateVaultResponse {
    vaultId: string
    createdAt: number
}

export interface DeleteVaultResponse {
    deleted: boolean
}

export interface RotateKeyItemDto {
    itemId: string
    blob: string
}

export interface RotateKeyAttachmentDto {
    attachmentId: string
    blob: string
}

export interface RotateKeyRequest {
    newVkBlob: string
    items: RotateKeyItemDto[]
    attachments: RotateKeyAttachmentDto[]
}

export interface RotateKeyResponse {
    rotated: boolean
    vaultId: string
    encCount: number
}

export interface ItemDto {
    itemId: string
    vaultId: string
    blob: string
    /** Abschnitt 14: nur gesetzt, wenn "Passwörter immer bereitstellen" beim Speichern aktiv war. */
    plainUrl: string | null
    createdAt: number
    updatedAt: number
}

export interface ItemListResponse {
    items: ItemDto[]
}

export interface CreateItemRequest {
    itemId: string
    blob: string
    /** Abschnitt 14: leer lassen, wenn die Komfort-Funktion deaktiviert ist. */
    plainUrl?: string
}

export interface CreateItemResponse {
    itemId: string
    createdAt: number
}

export interface UpdateItemRequest {
    blob: string
    plainUrl?: string
}

export interface UpdateItemResponse {
    itemId: string
    updatedAt: number
}

export interface DeleteItemResponse {
    deleted: boolean
}

/** Treffer von `ItemController::lookup()` — nur IDs, niemals Blob/Inhalt (Abschnitt 14). */
export interface ItemLookupMatch {
    itemId: string
    vaultId: string
}

export interface ItemLookupResponse {
    matches: ItemLookupMatch[]
}

/**
 * Metadaten-Variante eines Dateianhangs ohne `blob` (Pendant zu `AttachmentController::index()`
 * in `nextcloud-passvault-next/lib/Controller/AttachmentController.php`) — der volle Envelope
 * wird erst einzeln über `getAttachment()`/`AttachmentDto` nachgeladen, da Anhänge groß sein
 * können.
 */
export interface AttachmentMetaDto {
    attachmentId: string
    itemId: string
    vaultId: string
    envelopeVersion: number
    size: number
    createdAt: number
    updatedAt: number
}

export interface AttachmentDto {
    attachmentId: string
    itemId: string
    vaultId: string
    envelopeVersion: number
    blob: string
    createdAt: number
    updatedAt: number
}

export interface AttachmentListResponse {
    attachments: AttachmentMetaDto[]
}

export interface CreateAttachmentRequest {
    attachmentId: string
    blob: string
}

export interface CreateAttachmentResponse {
    attachmentId: string
    createdAt: number
}

export interface DeleteAttachmentResponse {
    deleted: boolean
}

export interface ApiErrorBody {
    error: string
    message?: string
}

/**
 * Passkey-Sync-Endpunkte nach Abschnitt 12.3/12.4 der Krypto-Spezifikation, implementiert in
 * `nextcloud-passvault-next/lib/Controller/PasskeyController.php` nach demselben Muster wie
 * `AttachmentController`. `blob` ist hier (anders als bei `ItemDto`/`AttachmentDto`) kein
 * Base64-Envelope, sondern der vollständige, vom Client erzeugte JSON-String des verschlüsselten
 * Passkey-Objekts (`EncryptedPasskeyCredential`, siehe `src/crypto/passkeyVaultCodec.ts`) — der
 * Server behandelt ihn als opake Nutzlast.
 */
export interface PasskeyHeaderResponse {
    kdfMemoryKib: number
    kdfIterations: number
    kdfParallelism: number
    kdfSaltB64: string
    verifierNonceB64: string
    verifierCiphertextB64: string
    updatedAt: number
}

export interface PutPasskeyHeaderRequest {
    kdfMemoryKib: number
    kdfIterations: number
    kdfParallelism: number
    kdfSaltB64: string
    verifierNonceB64: string
    verifierCiphertextB64: string
}

export interface PasskeySyncEntryDto {
    credentialId: string
    rpId: string
    blob: string
    revision: number
    deviceId: string
    deleted: boolean
    createdAt: number
    updatedAt: number
}

export interface PasskeySyncListResponse {
    passkeys: PasskeySyncEntryDto[]
    cursor: number
}

export interface CreatePasskeyRequest {
    credentialId: string
    rpId: string
    blob: string
    revision: number
    deviceId: string
}

export interface CreatePasskeyResponse {
    credentialId: string
    createdAt: number
}

export interface UpdatePasskeyRequest {
    blob: string
    revision: number
    deviceId: string
}

export interface UpdatePasskeyResponse {
    credentialId: string
    revision: number
    updatedAt: number
}

export interface DeletePasskeyResponse {
    deleted: boolean
}
