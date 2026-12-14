import type { BackgroundRequest, BackgroundResponse } from '@/shared/messages'

/**
 * Gemeinsamer `chrome.runtime.sendMessage`-Helfer für alle Content-Script-Module (Formular-
 * Erkennung in `index.ts` sowie der WebAuthn-Relay in `webauthnRelay.ts`) — ursprünglich nur in
 * `index.ts` lokal definiert, hierher ausgelagert, damit beide Module dieselbe
 * Promise-/Fehlerbehandlung gegen den Hintergrund-Service-Worker verwenden.
 */
export function sendToBackground<T>(request: BackgroundRequest): Promise<T> {
    return new Promise((resolve, reject) => {
        chrome.runtime.sendMessage(request, (response: BackgroundResponse<T> | undefined) => {
            if (chrome.runtime.lastError) {
                reject(new Error(chrome.runtime.lastError.message))
                return
            }
            if (!response) {
                reject(new Error('Keine Antwort vom Hintergrund-Service-Worker erhalten.'))
                return
            }
            if (!response.ok) {
                reject(new Error(response.message ?? response.error))
                return
            }
            resolve(response.data)
        })
    })
}
