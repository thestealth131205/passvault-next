import type { VaultItemSummary } from '@/shared/messages'

/**
 * Autofill-Icon + Dropdown, das pro erkanntem Benutzername-/Passwortfeld-Paar eingeblendet wird.
 * Eigenes Shadow-DOM-Overlay (wie `promptUi.ts`) zur CSS-Isolation von der Host-Seite. Füllt nach
 * Nutzerauswahl die entschlüsselten Zugangsdaten in die erkannten Felder ein — die Entschlüsselung
 * selbst ist bereits vorher im Hintergrund-Service-Worker erfolgt (`FIND_ITEMS_FOR_DOMAIN`,
 * Abschnitt 7: domain-gematchtes Autofill arbeitet ausschließlich clientseitig gegen bereits
 * entschlüsselte Items).
 */

function dispatchNativeInput(input: HTMLInputElement, value: string): void {
    const nativeSetter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value')?.set
    if (nativeSetter) {
        nativeSetter.call(input, value)
    } else {
        input.value = value
    }
    input.dispatchEvent(new Event('input', { bubbles: true }))
    input.dispatchEvent(new Event('change', { bubbles: true }))
}

export function fillCredentials(
    usernameInput: HTMLInputElement | null,
    passwordInput: HTMLInputElement,
    item: VaultItemSummary,
): void {
    if (usernameInput && item.item.username) {
        dispatchNativeInput(usernameInput, item.item.username)
    }
    dispatchNativeInput(passwordInput, item.item.password)
}

export function attachAutofillIcon(
    usernameInput: HTMLInputElement | null,
    passwordInput: HTMLInputElement,
    loadMatches: () => Promise<{ matches: VaultItemSummary[]; lockedMatchExists: boolean }>,
): void {
    const anchor = usernameInput ?? passwordInput
    if (anchor.dataset.passvaultNextIconAttached === 'true') return
    anchor.dataset.passvaultNextIconAttached = 'true'

    const hostElement = document.createElement('div')
    hostElement.style.all = 'initial'
    hostElement.style.position = 'absolute'
    hostElement.style.zIndex = '2147483647'

    const shadow = hostElement.attachShadow({ mode: 'open' })
    const style = document.createElement('style')
    style.textContent = `
        :host { all: initial; }
        .icon {
            width: 22px;
            height: 22px;
            border-radius: 5px;
            background: #5b8def;
            color: #fff;
            font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
            font-size: 12px;
            font-weight: 700;
            display: flex;
            align-items: center;
            justify-content: center;
            cursor: pointer;
            box-shadow: 0 1px 3px rgba(0,0,0,0.3);
        }
        .dropdown {
            position: absolute;
            top: 26px;
            right: 0;
            min-width: 220px;
            max-height: 240px;
            overflow-y: auto;
            background: #1f2430;
            color: #f1f3f8;
            border-radius: 8px;
            box-shadow: 0 8px 24px rgba(0,0,0,0.35);
            font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
            font-size: 13px;
            display: none;
        }
        .dropdown.open { display: block; }
        .entry { padding: 8px 12px; cursor: pointer; border-bottom: 1px solid rgba(255,255,255,0.08); }
        .entry:last-child { border-bottom: none; }
        .entry:hover { background: #2a3142; }
        .entry .title { font-weight: 600; }
        .entry .username { color: #a9b0c3; font-size: 11px; }
        .empty { padding: 10px 12px; color: #a9b0c3; }
    `

    const icon = document.createElement('div')
    icon.className = 'icon'
    icon.textContent = 'PV'

    const dropdown = document.createElement('div')
    dropdown.className = 'dropdown'

    icon.addEventListener('click', async (event) => {
        event.stopPropagation()
        const isOpen = dropdown.classList.contains('open')
        if (isOpen) {
            dropdown.classList.remove('open')
            return
        }

        dropdown.innerHTML = ''
        const { matches, lockedMatchExists } = await loadMatches()
        if (matches.length === 0) {
            const empty = document.createElement('div')
            empty.className = 'empty'
            empty.textContent = lockedMatchExists
                ? 'Eintrag gefunden — PassVault Next zum Anzeigen entsperren.'
                : 'Keine passenden Einträge gefunden.'
            dropdown.append(empty)
        } else {
            for (const match of matches) {
                const entry = document.createElement('div')
                entry.className = 'entry'

                const title = document.createElement('div')
                title.className = 'title'
                title.textContent = match.item.title || match.item.url || '(ohne Titel)'

                const usernameLine = document.createElement('div')
                usernameLine.className = 'username'
                usernameLine.textContent = match.item.username || '(ohne Benutzername)'

                entry.append(title, usernameLine)
                entry.addEventListener('click', () => {
                    fillCredentials(usernameInput, passwordInput, match)
                    dropdown.classList.remove('open')
                })
                dropdown.append(entry)
            }
        }
        dropdown.classList.add('open')
    })

    document.addEventListener('click', () => {
        dropdown.classList.remove('open')
    })

    shadow.append(style, icon, dropdown)
    document.documentElement.append(hostElement)

    function reposition(): void {
        const rect = anchor.getBoundingClientRect()
        hostElement.style.top = `${window.scrollY + rect.top + (rect.height - 22) / 2}px`
        hostElement.style.left = `${window.scrollX + rect.right - 26}px`
    }

    reposition()
    window.addEventListener('resize', reposition)
    window.addEventListener('scroll', reposition, true)
}
