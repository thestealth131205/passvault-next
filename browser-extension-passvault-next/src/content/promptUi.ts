/**
 * "Passwort speichern?"-Prompt — eigenes In-Page-UI, isoliert via Shadow DOM (`mode: 'closed'`
 * wäre für Seiten-Skripte undurchdringlicher, aber `mode: 'open'` reicht hier aus, da das Ziel
 * nur die CSS-Isolation von der Host-Seite ist, nicht die Abschirmung vor der Seite selbst — die
 * Seite bekäme ohnehin niemals Zugriff auf die übermittelten Klartext-Zugangsdaten, die nur
 * innerhalb dieses Content-Script-Kontexts und per `chrome.runtime`-Messaging an den
 * Hintergrund-Service-Worker fließen). Eigene `<style>` im Shadow Root verhindert, dass
 * Seiten-CSS (globale `* { all: unset }`-Regeln o. ä.) den Prompt verunstaltet.
 */

export interface SavePromptChoice {
    action: 'save' | 'update' | 'dismiss'
}

export function showSavePrompt(
    hostname: string,
    username: string,
    isUpdate: boolean,
    onChoice: (choice: SavePromptChoice) => void,
): void {
    const hostElement = document.createElement('div')
    hostElement.id = 'passvault-next-save-prompt-host'
    hostElement.style.all = 'initial'
    hostElement.style.position = 'fixed'
    hostElement.style.top = '16px'
    hostElement.style.right = '16px'
    hostElement.style.zIndex = '2147483647'

    const shadow = hostElement.attachShadow({ mode: 'open' })

    const style = document.createElement('style')
    style.textContent = `
        :host { all: initial; }
        .card {
            font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
            background: #1f2430;
            color: #f1f3f8;
            border-radius: 10px;
            box-shadow: 0 8px 24px rgba(0, 0, 0, 0.35);
            padding: 16px 18px;
            width: 300px;
            box-sizing: border-box;
        }
        .title { font-size: 14px; font-weight: 600; margin: 0 0 6px 0; }
        .subtitle { font-size: 12px; color: #a9b0c3; margin: 0 0 14px 0; word-break: break-all; }
        .actions { display: flex; gap: 8px; justify-content: flex-end; }
        button {
            font-family: inherit;
            font-size: 13px;
            border: none;
            border-radius: 6px;
            padding: 7px 12px;
            cursor: pointer;
        }
        .primary { background: #5b8def; color: #ffffff; }
        .primary:hover { background: #4a78da; }
        .secondary { background: transparent; color: #a9b0c3; }
        .secondary:hover { color: #f1f3f8; }
    `

    const card = document.createElement('div')
    card.className = 'card'

    const title = document.createElement('p')
    title.className = 'title'
    title.textContent = isUpdate ? 'PassVault Next — Passwort aktualisieren?' : 'PassVault Next — Passwort speichern?'

    const subtitle = document.createElement('p')
    subtitle.className = 'subtitle'
    subtitle.textContent = `${username || '(ohne Benutzername)'} · ${hostname}`

    const actions = document.createElement('div')
    actions.className = 'actions'

    const dismissButton = document.createElement('button')
    dismissButton.className = 'secondary'
    dismissButton.textContent = 'Nie für diese Seite'
    dismissButton.addEventListener('click', () => {
        cleanup()
        onChoice({ action: 'dismiss' })
    })

    const saveButton = document.createElement('button')
    saveButton.className = 'primary'
    saveButton.textContent = isUpdate ? 'Aktualisieren' : 'Speichern'
    saveButton.addEventListener('click', () => {
        cleanup()
        onChoice({ action: isUpdate ? 'update' : 'save' })
    })

    actions.append(dismissButton, saveButton)
    card.append(title, subtitle, actions)
    shadow.append(style, card)
    document.documentElement.append(hostElement)

    const autoHideTimer = window.setTimeout(() => {
        cleanup()
        onChoice({ action: 'dismiss' })
    }, 20_000)

    function cleanup(): void {
        window.clearTimeout(autoHideTimer)
        hostElement.remove()
    }
}
