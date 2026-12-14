/**
 * Läuft im `MAIN`-Weltkontext der Seite (siehe `manifest.json` → zweiter `content_scripts`-Eintrag
 * mit `"world": "MAIN"`), also im selben JS-Realm wie das aufrufende Seiten-Skript — nur von dort
 * aus lässt sich `navigator.credentials.create`/`.get` überschreiben, ein isoliertes Content-Script
 * (`webauthnRelay.ts`) sieht ein eigenes `navigator`-Objekt und könnte das der Seite nicht patchen.
 *
 * Enthält selbst keinerlei Schlüsselmaterial: jede Anfrage wird per `window.postMessage` an
 * `webauthnRelay.ts` (isolierte Welt derselben Seite) weitergereicht, das den eigentlichen
 * `chrome.runtime.sendMessage`-Aufruf an den Hintergrund-Service-Worker übernimmt (MAIN-World-
 * Skripte haben keinen `chrome.runtime`-Zugriff). Antworten kommen über denselben Kanal zurück.
 *
 * Bewusst nur `discoverable`/`platform`-Credentials im Sinne dieser Erweiterung: `attestation`
 * wird immer als `none` beantwortet (siehe `webauthnSigner.ts` in `background/passkeySession.ts`),
 * exakt wie von Abschnitt 12.5.2 vorgegeben.
 */

const CHANNEL = 'passvault-next-webauthn'

interface PendingRequest {
    resolve: (value: unknown) => void
    reject: (reason: Error) => void
}

const pending = new Map<string, PendingRequest>()

function bufferToBase64Url(buffer: ArrayBuffer | ArrayBufferView): string {
    const bytes = buffer instanceof ArrayBuffer ? new Uint8Array(buffer) : new Uint8Array(buffer.buffer, buffer.byteOffset, buffer.byteLength)
    let binary = ''
    for (const byte of bytes) binary += String.fromCharCode(byte)
    return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
}

function base64UrlToBuffer(base64Url: string): ArrayBuffer {
    const padded = base64Url.replace(/-/g, '+').replace(/_/g, '/')
    const padLength = (4 - (padded.length % 4)) % 4
    const binary = atob(padded + '='.repeat(padLength))
    const bytes = new Uint8Array(binary.length)
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i)
    return bytes.buffer
}

function callRelay<T>(payload: Record<string, unknown>): Promise<T> {
    const requestId = crypto.randomUUID()
    return new Promise<T>((resolve, reject) => {
        pending.set(requestId, { resolve: resolve as (value: unknown) => void, reject })
        window.postMessage({ channel: CHANNEL, direction: 'to-relay', requestId, ...payload }, window.location.origin)
    })
}

window.addEventListener('message', (event: MessageEvent) => {
    if (event.source !== window) return
    const data = event.data as Record<string, unknown> | undefined
    if (!data || data.channel !== CHANNEL || data.direction !== 'from-relay') return

    const requestId = data.requestId as string
    const waiting = pending.get(requestId)
    if (!waiting) return
    pending.delete(requestId)

    if (data.error) {
        waiting.reject(new Error(String(data.error)))
    } else {
        waiting.resolve(data.result)
    }
})

async function createPasskey(options: CredentialCreationOptions): Promise<Credential | null> {
    const publicKey = options.publicKey
    if (!publicKey) throw new DOMException('Nur publicKey-Credentials werden unterstützt.', 'NotSupportedError')

    const clientDataJson = JSON.stringify({
        type: 'webauthn.create',
        challenge: bufferToBase64Url(publicKey.challenge),
        origin: window.location.origin,
        crossOrigin: false,
    })

    const result = await callRelay<{
        credentialIdB64u: string
        attestationObjectB64u: string
        publicKeySpkiB64u: string
    }>({
        type: 'PASSKEY_CREATE',
        rpId: publicKey.rp.id ?? window.location.hostname,
        userHandleB64u: bufferToBase64Url(publicKey.user.id),
        userName: publicKey.user.name,
        userDisplayName: publicKey.user.displayName,
        excludeCredentialIds: (publicKey.excludeCredentials ?? []).map((c) => bufferToBase64Url(c.id)),
    })

    const credentialIdBuffer = base64UrlToBuffer(result.credentialIdB64u)

    return {
        id: result.credentialIdB64u,
        rawId: credentialIdBuffer,
        type: 'public-key',
        authenticatorAttachment: 'platform',
        response: {
            clientDataJSON: new TextEncoder().encode(clientDataJson).buffer,
            attestationObject: base64UrlToBuffer(result.attestationObjectB64u),
            getTransports: () => ['internal'],
            getPublicKey: () => base64UrlToBuffer(result.publicKeySpkiB64u),
            getPublicKeyAlgorithm: () => -7,
            getAuthenticatorData: () => base64UrlToBuffer(result.attestationObjectB64u),
        },
        getClientExtensionResults: () => ({}),
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
    } as any as Credential
}

async function getPasskey(options: CredentialRequestOptions): Promise<Credential | null> {
    const publicKey = options.publicKey
    if (!publicKey) throw new DOMException('Nur publicKey-Credentials werden unterstützt.', 'NotSupportedError')

    const rpId = publicKey.rpId ?? window.location.hostname
    const allowedIds = (publicKey.allowCredentials ?? []).map((c) => bufferToBase64Url(c.id))

    const candidates = await callRelay<{ credentialIdB64u: string }[]>({
        type: 'PASSKEY_LIST_FOR_RP',
        rpId,
    })
    const picked = allowedIds.length > 0 ? candidates.find((c) => allowedIds.includes(c.credentialIdB64u)) : candidates[0]
    if (!picked) return null

    const clientDataJson = JSON.stringify({
        type: 'webauthn.get',
        challenge: bufferToBase64Url(publicKey.challenge),
        origin: window.location.origin,
        crossOrigin: false,
    })
    const clientDataBytes = new TextEncoder().encode(clientDataJson)
    const clientDataHashBuffer = await crypto.subtle.digest('SHA-256', clientDataBytes)

    const result = await callRelay<{
        credentialIdB64u: string
        authenticatorDataB64u: string
        signatureB64u: string
        userHandleB64u: string
    }>({
        type: 'PASSKEY_SIGN',
        credentialIdB64u: picked.credentialIdB64u,
        clientDataHashB64u: bufferToBase64Url(clientDataHashBuffer),
    })

    return {
        id: result.credentialIdB64u,
        rawId: base64UrlToBuffer(result.credentialIdB64u),
        type: 'public-key',
        authenticatorAttachment: 'platform',
        response: {
            clientDataJSON: clientDataBytes.buffer,
            authenticatorData: base64UrlToBuffer(result.authenticatorDataB64u),
            signature: base64UrlToBuffer(result.signatureB64u),
            userHandle: base64UrlToBuffer(result.userHandleB64u),
        },
        getClientExtensionResults: () => ({}),
        // eslint-disable-next-line @typescript-eslint/no-explicit-any
    } as any as Credential
}

const nativeCreate = navigator.credentials.create.bind(navigator.credentials)
const nativeGet = navigator.credentials.get.bind(navigator.credentials)

navigator.credentials.create = (async (options?: CredentialCreationOptions) => {
    if (!options?.publicKey) return nativeCreate(options)
    return createPasskey(options)
}) as typeof navigator.credentials.create

navigator.credentials.get = (async (options?: CredentialRequestOptions) => {
    if (!options?.publicKey) return nativeGet(options)
    return getPasskey(options)
}) as typeof navigator.credentials.get
