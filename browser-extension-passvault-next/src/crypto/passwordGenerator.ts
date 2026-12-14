import { randomBytes } from './random'

/**
 * Generator für Passwortvorschläge in Popup/Content-Script. Nutzt denselben CSPRNG wie die
 * Schlüsselableitung (`crypto.getRandomValues()`), nicht `Math.random()` — auch wenn hier "nur"
 * ein Tresor-Eintrag-Passwort generiert wird, nicht Schlüsselmaterial, gilt dieselbe Anforderung
 * an Kryptografiequalität.
 */
const LOWER = 'abcdefghijkmnopqrstuvwxyz'
const UPPER = 'ABCDEFGHJKLMNPQRSTUVWXYZ'
const DIGITS = '23456789'
const SYMBOLS = '!@#$%^&*()-_=+[]{}'

export interface PasswordGeneratorOptions {
    length: number
    useUpper: boolean
    useDigits: boolean
    useSymbols: boolean
}

export const DEFAULT_PASSWORD_OPTIONS: PasswordGeneratorOptions = {
    length: 20,
    useUpper: true,
    useDigits: true,
    useSymbols: true,
}

export function generatePassword(options: PasswordGeneratorOptions): string {
    let alphabet = LOWER
    if (options.useUpper) alphabet += UPPER
    if (options.useDigits) alphabet += DIGITS
    if (options.useSymbols) alphabet += SYMBOLS

    const bytes = randomBytes(options.length)
    let result = ''
    for (let i = 0; i < options.length; i++) {
        const byte = bytes[i] as number
        result += alphabet[byte % alphabet.length]
    }
    return result
}
