import { sendToBackground } from './backgroundRelay'
import type { BackgroundRequest } from '@/shared/messages'

/**
 * Läuft in der isolierten Welt des Content-Scripts (zusammen mit `index.ts`) — Brücke zwischen
 * `webauthnPageScript.ts` (läuft im `MAIN`-Weltkontext der Seite, hat keinen `chrome.runtime`-
 * Zugriff) und dem Hintergrund-Service-Worker. Reicht nur strukturierte, bereits base64url-kodierte
 * Felder durch, entschlüsselt oder signiert hier selbst nichts (Abschnitt 12.5.2: das Signieren
 * geschieht ausschließlich im Hintergrund-Kontext, siehe `background/passkeySession.ts`).
 *
 * `window.postMessage` statt `chrome.runtime.sendMessage` als Kanal zur Seite, weil MAIN-World-
 * Skripte keinen Zugriff auf die Extension-APIs haben — beide Content-Script-Instanzen (MAIN und
 * ISOLATED) laufen aber im selben Tab/Frame und teilen sich denselben `window`.
 */

const CHANNEL = 'passvault-next-webauthn'

type RelayRequest =
    | { type: 'PASSKEY_CREATE'; rpId: string; userHandleB64u: string; userName: string; userDisplayName: string; excludeCredentialIds: string[] }
    | { type: 'PASSKEY_LIST_FOR_RP'; rpId: string }
    | { type: 'PASSKEY_SIGN'; credentialIdB64u: string; clientDataHashB64u: string }

export function initWebauthnRelay(): void {
    window.addEventListener('message', (event: MessageEvent) => {
        if (event.source !== window) return
        const data = event.data as Record<string, unknown> | undefined
        if (!data || data.channel !== CHANNEL || data.direction !== 'to-relay') return

        const requestId = data.requestId as string
        const { channel: _channel, direction: _direction, requestId: _requestId, ...rest } = data
        const request = rest as RelayRequest

        forward(request)
            .then((result) => {
                window.postMessage({ channel: CHANNEL, direction: 'from-relay', requestId, result }, window.location.origin)
            })
            .catch((error: unknown) => {
                window.postMessage(
                    { channel: CHANNEL, direction: 'from-relay', requestId, error: error instanceof Error ? error.message : String(error) },
                    window.location.origin,
                )
            })
    })
}

async function forward(request: RelayRequest): Promise<unknown> {
    return sendToBackground(request as BackgroundRequest)
}
