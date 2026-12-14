/**
 * Formular-Erkennung (Login-/Registrierungs-Formulare) per Heuristik: `input[type=password]` +
 * zugehöriges Benutzername-/E-Mail-Feld, auch innerhalb von Shadow-DOM-Bäumen, wo praktikabel
 * (offene `shadowRoot`s — geschlossene Shadow-DOMs sind laut Spezifikation aus dem Content-Script
 * heraus grundsätzlich nicht erreichbar, das ist eine bewusste Browser-Sicherheitsgrenze, keine
 * Lücke dieser Implementierung).
 */

export interface DetectedForm {
    formEl: HTMLFormElement | null
    passwordInput: HTMLInputElement
    usernameInput: HTMLInputElement | null
}

const USERNAME_INPUT_TYPES = new Set(['text', 'email', 'tel', ''])

/** Durchsucht `root` und alle offenen Shadow-DOM-Teilbäume rekursiv nach Elementen, die `selector` matchen. */
export function queryAllDeep(root: ParentNode, selector: string): Element[] {
    const results: Element[] = Array.from(root.querySelectorAll(selector))

    const allElements = root.querySelectorAll('*')
    for (const el of allElements) {
        const shadowRoot = (el as Element).shadowRoot
        if (shadowRoot) {
            results.push(...queryAllDeep(shadowRoot, selector))
        }
    }

    return results
}

function isVisible(el: HTMLElement): boolean {
    if (el.hidden) return false
    const style = window.getComputedStyle(el)
    if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false
    const rect = el.getBoundingClientRect()
    return rect.width > 0 && rect.height > 0
}

/** Sucht innerhalb eines gemeinsamen Containers (Formular oder Dokument) alle fokussierbaren Text-/E-Mail-Eingaben. */
function candidateUsernameInputs(container: ParentNode): HTMLInputElement[] {
    return queryAllDeep(container, 'input')
        .filter((el): el is HTMLInputElement => el instanceof HTMLInputElement)
        .filter((input) => USERNAME_INPUT_TYPES.has(input.type) && !input.disabled)
}

/**
 * Wählt zu einem Passwortfeld das wahrscheinlichste Benutzername-/E-Mail-Feld: bevorzugt
 * `autocomplete="username"`/`"email"`, sonst das Textfeld unmittelbar vor dem Passwortfeld im
 * DOM-Dokumentreihenfolge innerhalb desselben Formulars (bzw. Dokuments, falls kein `<form>`
 * vorhanden ist — viele moderne Single-Page-Apps verzichten auf ein echtes `<form>`-Element).
 */
function findUsernameInput(passwordInput: HTMLInputElement, container: ParentNode): HTMLInputElement | null {
    const candidates = candidateUsernameInputs(container)
    if (candidates.length === 0) return null

    const byAutocomplete = candidates.find((input) => {
        const autocomplete = input.autocomplete?.toLowerCase() ?? ''
        return autocomplete === 'username' || autocomplete === 'email'
    })
    if (byAutocomplete) return byAutocomplete

    const position = passwordInput.compareDocumentPosition.bind(passwordInput)
    const before = candidates.filter((input) => position(input) & Node.DOCUMENT_POSITION_PRECEDING)
    if (before.length > 0) {
        return before[before.length - 1] ?? null
    }

    return candidates[0] ?? null
}

/** Erkennt alle sichtbaren Login-/Registrierungs-Formulare im übergebenen Dokument (inkl. Shadow-DOM). */
export function detectForms(doc: Document = document): DetectedForm[] {
    const passwordInputs = queryAllDeep(doc, 'input[type="password"]')
        .filter((el): el is HTMLInputElement => el instanceof HTMLInputElement)
        .filter((input) => !input.disabled && isVisible(input))

    return passwordInputs.map((passwordInput) => {
        const formEl = passwordInput.closest('form')
        const container: ParentNode = formEl ?? doc
        const usernameInput = findUsernameInput(passwordInput, container)
        return { formEl, passwordInput, usernameInput }
    })
}
