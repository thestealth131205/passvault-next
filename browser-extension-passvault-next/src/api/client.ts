import { ApiException, NetworkException } from './errors'
import type {
    ApiErrorBody,
    AttachmentDto,
    AttachmentListResponse,
    AuthParamsResponse,
    ChangePasswordRequest,
    ChangePasswordResponse,
    CreateAttachmentRequest,
    CreateAttachmentResponse,
    CreateItemRequest,
    CreateItemResponse,
    CreateVaultRequest,
    CreateVaultResponse,
    CreatePasskeyRequest,
    CreatePasskeyResponse,
    DeleteAttachmentResponse,
    DeleteItemResponse,
    DeletePasskeyResponse,
    DeleteVaultResponse,
    ItemListResponse,
    ItemLookupResponse,
    LoginRequest,
    LoginResponse,
    PasskeyHeaderResponse,
    PasskeySyncListResponse,
    PutPasskeyHeaderRequest,
    RegisterRequest,
    RegisterResponse,
    RotateKeyRequest,
    RotateKeyResponse,
    UpdateItemRequest,
    UpdateItemResponse,
    UpdatePasskeyRequest,
    UpdatePasskeyResponse,
    VaultListResponse,
} from './types'

/**
 * Typisierter Fetch-Client gegen die Nextcloud-PassVault-API, exakt nach
 * `nextcloud-passvault-next/appinfo/routes.php`. Authentifizierung über HTTP-Basic-Auth
 * (Nextcloud-Benutzername + App-Passwort, siehe `src/shared/settings.ts`) — das ist die vom
 * Server ohnehin verlangte Nextcloud-Session-/App-Passwort-Schicht, unabhängig von der
 * PassVault-eigenen Master-Passwort-Prüfung (Abschnitt 0/10 der Krypto-Spezifikation).
 *
 * Läuft ausschließlich im Hintergrund-Service-Worker (`src/background/`) — Popup und
 * Content-Script sprechen nie direkt mit dem Server, sondern über `chrome.runtime`-Messaging mit
 * dem Service Worker (siehe `src/shared/messages.ts`), der allein das entschlüsselte
 * Schlüsselmaterial der laufenden Session hält.
 */
export interface PassVaultApiConfig {
    serverBaseUrl: string
    username: string
    appPassword: string
}

export class PassVaultApiClient {
    private readonly baseUrl: string
    private readonly authHeader: string

    constructor(config: PassVaultApiConfig) {
        this.baseUrl = config.serverBaseUrl.replace(/\/+$/, '') + '/index.php/apps/passvault_next/api/v1'
        this.authHeader = 'Basic ' + btoa(`${config.username}:${config.appPassword}`)
    }

    authParams(): Promise<AuthParamsResponse> {
        return this.request<AuthParamsResponse>('GET', '/auth/params')
    }

    register(body: RegisterRequest): Promise<RegisterResponse> {
        return this.request<RegisterResponse>('POST', '/auth/register', body)
    }

    login(body: LoginRequest): Promise<LoginResponse> {
        return this.request<LoginResponse>('POST', '/auth/login', body)
    }

    changePassword(body: ChangePasswordRequest): Promise<ChangePasswordResponse> {
        return this.request<ChangePasswordResponse>('POST', '/auth/change-password', body)
    }

    listVaults(): Promise<VaultListResponse> {
        return this.request<VaultListResponse>('GET', '/vaults')
    }

    createVault(body: CreateVaultRequest): Promise<CreateVaultResponse> {
        return this.request<CreateVaultResponse>('POST', '/vaults', body)
    }

    deleteVault(vaultId: string): Promise<DeleteVaultResponse> {
        return this.request<DeleteVaultResponse>('DELETE', `/vaults/${encodeURIComponent(vaultId)}`)
    }

    rotateVaultKey(vaultId: string, body: RotateKeyRequest): Promise<RotateKeyResponse> {
        return this.request<RotateKeyResponse>('POST', `/vaults/${encodeURIComponent(vaultId)}/rotate-key`, body)
    }

    listItems(vaultId: string): Promise<ItemListResponse> {
        return this.request<ItemListResponse>('GET', `/vaults/${encodeURIComponent(vaultId)}/items`)
    }

    createItem(vaultId: string, body: CreateItemRequest): Promise<CreateItemResponse> {
        return this.request<CreateItemResponse>('POST', `/vaults/${encodeURIComponent(vaultId)}/items`, body)
    }

    updateItem(itemId: string, body: UpdateItemRequest): Promise<UpdateItemResponse> {
        return this.request<UpdateItemResponse>('PUT', `/items/${encodeURIComponent(itemId)}`, body)
    }

    deleteItem(itemId: string): Promise<DeleteItemResponse> {
        return this.request<DeleteItemResponse>('DELETE', `/items/${encodeURIComponent(itemId)}`)
    }

    /**
     * Abschnitt 14: Domain-Matching über `plainUrl` ohne Blob — funktioniert unabhängig vom
     * Tresor-Sperrzustand, solange die Erweiterung gegenüber dem Server authentifiziert ist.
     */
    lookupItemsByUrl(plainUrl: string): Promise<ItemLookupResponse> {
        return this.request<ItemLookupResponse>('GET', `/items/lookup?plainUrl=${encodeURIComponent(plainUrl)}`)
    }

    listAttachments(itemId: string): Promise<AttachmentListResponse> {
        return this.request<AttachmentListResponse>('GET', `/items/${encodeURIComponent(itemId)}/attachments`)
    }

    createAttachment(itemId: string, body: CreateAttachmentRequest): Promise<CreateAttachmentResponse> {
        return this.request<CreateAttachmentResponse>('POST', `/items/${encodeURIComponent(itemId)}/attachments`, body)
    }

    getAttachment(attachmentId: string): Promise<AttachmentDto> {
        return this.request<AttachmentDto>('GET', `/attachments/${encodeURIComponent(attachmentId)}`)
    }

    deleteAttachment(attachmentId: string): Promise<DeleteAttachmentResponse> {
        return this.request<DeleteAttachmentResponse>('DELETE', `/attachments/${encodeURIComponent(attachmentId)}`)
    }

    /** 404 `{error:"not_found"}` wirft eine `ApiException` mit `code === 'not_found'` — Aufrufer fängt das ab (Abschnitt 12.3.1, Erstanlage). */
    getPasskeyHeader(): Promise<PasskeyHeaderResponse> {
        return this.request<PasskeyHeaderResponse>('GET', '/passkeys/header')
    }

    putPasskeyHeader(body: PutPasskeyHeaderRequest): Promise<PasskeyHeaderResponse> {
        return this.request<PasskeyHeaderResponse>('PUT', '/passkeys/header', body)
    }

    listPasskeys(since: number): Promise<PasskeySyncListResponse> {
        return this.request<PasskeySyncListResponse>('GET', `/passkeys?since=${encodeURIComponent(String(since))}`)
    }

    createPasskey(body: CreatePasskeyRequest): Promise<CreatePasskeyResponse> {
        return this.request<CreatePasskeyResponse>('POST', '/passkeys', body)
    }

    updatePasskey(credentialId: string, body: UpdatePasskeyRequest): Promise<UpdatePasskeyResponse> {
        return this.request<UpdatePasskeyResponse>('PUT', `/passkeys/${encodeURIComponent(credentialId)}`, body)
    }

    deletePasskey(credentialId: string): Promise<DeletePasskeyResponse> {
        return this.request<DeletePasskeyResponse>('DELETE', `/passkeys/${encodeURIComponent(credentialId)}`)
    }

    private async request<T>(method: string, path: string, body?: unknown): Promise<T> {
        let response: Response
        try {
            response = await fetch(this.baseUrl + path, {
                method,
                headers: {
                    Authorization: this.authHeader,
                    'OCS-APIRequest': 'true',
                    ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
                },
                body: body !== undefined ? JSON.stringify(body) : undefined,
                credentials: 'omit',
            })
        } catch (error) {
            throw new NetworkException(
                error instanceof Error
                    ? `Server nicht erreichbar: ${error.message}`
                    : 'Server nicht erreichbar.',
            )
        }

        const text = await response.text()
        const parsed = text.length > 0 ? (JSON.parse(text) as unknown) : {}

        if (!response.ok) {
            const errorBody = parsed as Partial<ApiErrorBody>
            throw new ApiException(response.status, errorBody.error ?? 'unknown_error', errorBody.message)
        }

        return parsed as T
    }
}
