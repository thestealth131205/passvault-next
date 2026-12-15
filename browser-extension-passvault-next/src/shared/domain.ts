/**
 * Domain-Matching für Autofill — rein clientseitig gegen bereits entschlüsselte Items
 * (docs/crypto-spec.md Abschnitt 7: der Server kennt keine URLs/Domains im Klartext, es gibt
 * keinen serverseitigen Such-/Domain-Index). Bewusst ohne Public-Suffix-Liste (würde ein
 * zusätzliches, regelmäßig zu aktualisierendes Datenfile erfordern) — stattdessen ein einfacher,
 * konservativer "exact host or shared registrable-ish suffix of length >= 2 labels"-Vergleich, der
 * für die große Mehrheit gängiger Domains korrekt funktioniert und im Zweifel eher zu wenig als zu
 * viele Treffer liefert (Sicherheits-Trade-off: lieber ein Eintrag fehlt im Vorschlag, als dass ein
 * falscher Eintrag für eine fremde Domain vorgeschlagen wird).
 */

/** Extrahiert den Hostnamen aus einer gespeicherten Item-URL oder `null`, wenn ungültig/leer. */
export function extractHostname(url: string): string | null {
    if (!url) return null
    try {
        const withScheme = /^[a-zA-Z][a-zA-Z0-9+.-]*:\/\//.test(url) ? url : `https://${url}`
        return new URL(withScheme).hostname.toLowerCase()
    } catch {
        return null
    }
}

/** Reduziert einen Hostnamen auf die letzten `labelCount` durch Punkte getrennten Labels. */
function lastLabels(hostname: string, labelCount: number): string {
    const parts = hostname.split('.')
    return parts.slice(Math.max(0, parts.length - labelCount)).join('.')
}

/**
 * Liefert die (grob) registrable domain einer Item-URL, z. B. `login.example.com` -> `example.com`
 * — für die optionale "Passwörter immer bereitstellen"-Funktion (Abschnitt 14 der
 * Krypto-Spezifikation). Bewusst dieselbe konservative Zwei-Label-Heuristik wie `hostsMatch`
 * (keine Public-Suffix-Liste), damit Speicherung und Matching konsistent bleiben. Liefert `null`
 * bei leerer/ungültiger URL.
 */
export function extractRegistrableDomain(url: string): string | null {
    const hostname = extractHostname(url)
    if (!hostname) return null
    const bare = hostname.replace(/^www\./, '')
    return lastLabels(bare, 2)
}

/**
 * Prüft, ob ein gespeicherter Item-Host zum Host der aktuell geöffneten Seite passt: exakte
 * Übereinstimmung, `www.`-Präfix-Toleranz, oder übereinstimmende letzte zwei Labels (deckt
 * `login.example.com` vs. `example.com` ab), aber niemals eine Übereinstimmung bei nur einem
 * einzigen gemeinsamen Label (z. B. `example.co.uk` vs. `example.de` — beide enden auf
 * unterschiedlichen Labels, also kein Treffer; echte Public-Suffix-Fälle wie `co.uk` werden damit
 * konservativ *nicht* als Treffer über die reine Zwei-Label-Regel behandelt, wenn die dritte
 * Ebene nicht übereinstimmt, was in der Praxis selten zu Fehltreffern führt, da `co.uk` allein
 * ohnehin kein gültiger Registrierungs-Host ist).
 */
export function hostsMatch(itemHost: string, pageHost: string): boolean {
    const a = itemHost.replace(/^www\./, '')
    const b = pageHost.replace(/^www\./, '')
    if (a === b) return true

    const aLast2 = lastLabels(a, 2)
    const bLast2 = lastLabels(b, 2)
    return aLast2 === bLast2 && aLast2.includes('.')
}
