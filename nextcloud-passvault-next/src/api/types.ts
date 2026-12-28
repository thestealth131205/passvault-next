/** DTOs der Nextcloud-API, exakt nach den Controllern in lib/Controller/. */

export interface AuthParamsResponse {
    registered: boolean
    userSalt?: string
    kdfVersion?: number
    kdfParams?: { m: number; t: number; p: number }
}

export interface RegisterRequest {
    userSalt: string
    kdfVersion: number
    kdfParams: { m: number; t: number; p: number }
    ak: string
    askBlob: string
    vault: { vaultId: string; vkBlob: string; nameBlob?: string }
}

export interface RegisterResponse {
    registered: true
    createdAt: number
}

export interface LoginRequest {
    ak: string
}

export interface LoginResponse {
    askBlob: string
    vaults: Array<{ vaultId: string; vkBlob: string; nameBlob?: string | null }>
}

export interface ChangePasswordRequest {
    oldAk: string
    newUserSalt: string
    newKdfVersion: number
    newKdfParams: { m: number; t: number; p: number }
    newAk: string
    newAskBlob: string
}

export interface VaultDto {
    vaultId: string
    vkBlob: string
    nameBlob: string | null
    encCount: number
    createdAt: number
    updatedAt: number
}

export interface ItemDto {
    itemId: string
    vaultId: string
    blob: string
    createdAt: number
    updatedAt: number
}

export interface BatchDeleteItemsResponse {
    deleted: string[]
    notFound: string[]
}

export interface AttachmentMetaDto {
    attachmentId: string
    itemId: string
    vaultId: string
    envelopeVersion: number
    size: number
    createdAt: number
    updatedAt: number
}

export interface AttachmentDto extends AttachmentMetaDto {
    blob: string
}

/** Sync-Objekt eines echten WebAuthn-Passkeys (Abschnitt 12.3.2) — `blob` ist das vom Client verschlüsselte JSON-Objekt. */
export interface PasskeyDto {
    credentialId: string
    rpId: string
    blob: string
    revision: number
    deviceId: string
    deleted: boolean
    createdAt: number
    updatedAt: number
}

export interface ApiErrorBody {
    error: string
    message?: string
}
