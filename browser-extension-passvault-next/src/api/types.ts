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
    createdAt: number
    updatedAt: number
}

export interface ItemListResponse {
    items: ItemDto[]
}

export interface CreateItemRequest {
    itemId: string
    blob: string
}

export interface CreateItemResponse {
    itemId: string
    createdAt: number
}

export interface UpdateItemRequest {
    blob: string
}

export interface UpdateItemResponse {
    itemId: string
    updatedAt: number
}

export interface DeleteItemResponse {
    deleted: boolean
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
