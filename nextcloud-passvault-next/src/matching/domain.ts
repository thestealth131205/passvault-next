/**
 * Domain-Abgleich — rein clientseitig gegen bereits entschlüsselte Items. Die Abgleich-Funktionen
 * sind eine Kopie von `browser-extension-passvault-next/src/shared/domain.ts` und müssen mit ihr
 * und mit `matching/DomainMatcher.kt` identisch bleiben; zusätzlich gibt es hier
 * [itemSiteKey] für die Dubletten-Erkennung (Abschnitt 18.3)
 * (docs/crypto-spec.md Abschnitt 7 und 17: der Server kennt keine URLs/Domains im Klartext,
 * außer bei aktivierter Option „Passwörter immer bereitstellen", Abschnitt 14).
 *
 * Verbindliche Regeln, identisch zur Android-App (`matching/DomainMatcher.kt`):
 * 1. Webseiten werden über die Basis-Domain verglichen, nie über die vollständige URL: Ein Eintrag
 *    `https://www.dhl.de/de/privatkunden.html` passt auf `dhl.de`, `www.dhl.de`, `paket.dhl.de`
 *    usw. Pfad, Query, Port und `www.` spielen keine Rolle. `dhl.com` ist eine andere Domain.
 * 2. Mehrteilige öffentliche Suffixe (`co.uk`, …) und Plattformen mit nutzereigenen Subdomains
 *    (`github.io`, `myfritz.net`, …) zählen als Suffix — `a.github.io` und `b.github.io` sind
 *    verschiedene Domains.
 * 3. IP-Adressen und `localhost` müssen exakt übereinstimmen.
 * 4. App-Einträge (`androidapp://de.dhl.paket`, ebenso Googles `android://<hash>@de.dhl.paket/`) passen auf die aus dem Paketnamen abgeleitete
 *    Domain (`dhl.de`) — die Domain der Seite hat der Browser verifiziert.
 * 5. Ohne URL wird der Titel verwendet, sofern er wie eine Domain aussieht (Brave/Chrome-Exporte
 *    schreiben den Host in die Spalte `name`).
 */

import { ANDROID_APP_URL_PREFIX, GOOGLE_ANDROID_URL_PREFIX, androidPackageFromUrl } from '../crypto/constants'

/** Mehrteilige öffentliche Suffixe sowie Plattformen mit nutzereigenen Subdomains. */
const MULTI_LABEL_SUFFIXES = new Set<string>([
    // Länderspezifische zweite Ebenen
    'co.uk', 'org.uk', 'ac.uk', 'gov.uk', 'me.uk', 'ltd.uk', 'plc.uk', 'net.uk', 'sch.uk', 'nhs.uk',
    'co.at', 'or.at', 'gv.at', 'ac.at',
    'com.au', 'net.au', 'org.au', 'edu.au', 'gov.au', 'id.au',
    'co.nz', 'org.nz', 'net.nz', 'govt.nz',
    'co.jp', 'ne.jp', 'or.jp', 'ac.jp', 'go.jp',
    'com.br', 'net.br', 'org.br', 'gov.br',
    'com.tr', 'com.mx', 'com.cn', 'net.cn', 'org.cn', 'com.hk', 'com.sg', 'com.ar', 'com.co',
    'com.pl', 'com.tw', 'com.ua', 'com.my', 'com.ph', 'com.vn', 'com.eg', 'com.sa', 'com.pe',
    'co.za', 'co.in', 'co.kr', 'co.il', 'co.id', 'co.th', 'net.in', 'org.in', 'gov.in',
    // Hosting-/DynDNS-Plattformen mit nutzereigenen Subdomains
    'github.io', 'gitlab.io', 'pages.dev', 'workers.dev', 'web.app', 'firebaseapp.com',
    'appspot.com', 'herokuapp.com', 'netlify.app', 'vercel.app', 'blogspot.com',
    'azurewebsites.net', 'cloudfront.net', 'onrender.com', 'fly.dev', 'glitch.me',
    'ngrok.io', 'ngrok-free.app', 'duckdns.org', 'dyndns.org', 'no-ip.org', 'ddns.net',
    'myfritz.net', 'ddnss.de', 'dynv6.net', 'selfhost.de', 'spdns.de',
])

/** Normalisiert einen Host: Kleinschreibung, ohne abschließenden Punkt, Port und `www.`. */
function normalizeHost(host: string): string {
    let result = host.trim().toLowerCase().replace(/\.+$/, '')
    if (!result.startsWith('[') && (result.match(/:/g) ?? []).length === 1) {
        result = result.slice(0, result.indexOf(':'))
    }
    return result.replace(/^www\./, '')
}

function isIpOrLocal(host: string): boolean {
    if (host === 'localhost' || host.includes(':') || host.startsWith('[')) return true
    return host.split('.').every((label) => label.length > 0 && /^\d+$/.test(label))
}

function baseDomain(host: string): string | null {
    const labels = host.split('.').filter((label) => label.length > 0)
    if (labels.length < 2) return null
    const lastTwo = labels.slice(-2).join('.')
    if (MULTI_LABEL_SUFFIXES.has(lastTwo)) {
        return labels.length >= 3 ? labels.slice(-3).join('.') : null
    }
    return lastTwo
}

/** `de.dhl.paket` → `dhl.de`; `null`, wenn sich keine sinnvolle Domain ergibt. */
function packageDomain(packageName: string): string | null {
    const labels = packageName.toLowerCase().split('.').filter((label) => label.length > 0)
    if (labels.length < 2) return null
    if (labels.some((label) => !/^[a-z0-9_-]+$/.test(label))) return null
    return baseDomain(labels.reverse().join('.'))
}

/** Extrahiert den (normalisierten) Hostnamen aus einer gespeicherten Item-URL oder `null`. */
export function extractHostname(url: string): string | null {
    if (!url) return null
    try {
        const trimmed = url.trim()
        const withScheme = /^[a-zA-Z][a-zA-Z0-9+.-]*:\/\//.test(trimmed) ? trimmed : `https://${trimmed}`
        const host = normalizeHost(new URL(withScheme).hostname)
        return host.length > 0 ? host : null
    } catch {
        return null
    }
}

/**
 * Basis-Domain einer URL oder eines Hosts, z. B. `login.example.com` → `example.com` — auch für
 * die optionale „Passwörter immer bereitstellen"-Funktion (Abschnitt 14), damit Speicherung und
 * Abgleich dieselbe Regel verwenden. IP-Adressen/`localhost` werden unverändert zurückgegeben.
 * `null` bei leerer/ungültiger Eingabe.
 */
export function extractRegistrableDomain(url: string): string | null {
    const host = extractHostname(url)
    if (!host) return null
    if (isIpOrLocal(host)) return host
    return baseDomain(host) ?? host
}

/** Prüft, ob zwei Hosts zur selben Domain gehören (Regeln 1–3). */
export function hostsMatch(itemHost: string, pageHost: string): boolean {
    const a = normalizeHost(itemHost)
    const b = normalizeHost(pageHost)
    if (a.length === 0 || b.length === 0) return false
    if (a === b) return true
    if (isIpOrLocal(a) || isIpOrLocal(b)) return false
    const baseA = baseDomain(a)
    return baseA !== null && baseA === baseDomain(b)
}

/** Prüft, ob ein Eintrag (URL, ersatzweise Titel) zur Seite mit Host [pageHost] passt (Regeln 1–5). */
export function itemMatchesHost(item: { url: string; title: string }, pageHost: string): boolean {
    const rawUrl = item.url.trim().toLowerCase()
    if (rawUrl.startsWith(ANDROID_APP_URL_PREFIX) || rawUrl.startsWith(GOOGLE_ANDROID_URL_PREFIX)) {
        const packageName = androidPackageFromUrl(rawUrl)
        if (packageName === null) return false
        const page = normalizeHost(pageHost)
        if (isIpOrLocal(page)) return false
        const fromPackage = packageDomain(packageName)
        return fromPackage !== null && fromPackage === baseDomain(page)
    }
    if (rawUrl.length > 0) {
        const itemHost = extractHostname(rawUrl)
        return itemHost !== null && hostsMatch(itemHost, pageHost)
    }
    const title = item.title.trim().toLowerCase()
    if (title.length === 0 || /\s/.test(title) || !title.includes('.')) return false
    const titleHost = extractHostname(title)
    if (titleHost === null || (!isIpOrLocal(titleHost) && baseDomain(titleHost) === null)) return false
    return hostsMatch(titleHost, pageHost)
}

/**
 * Gemeinsamer Schlüssel „zu welcher Seite gehört dieser Eintrag" für die Dubletten-Erkennung
 * (Abschnitt 18.3) — nach denselben Regeln wie der Abgleich oben:
 * - Webseiten: Basis-Domain der URL (`https://login.dhl.de/x` → `dhl.de`), IP/localhost exakt.
 * - Apps (`androidapp://de.dhl.paket`, Googles `android://<hash>@de.dhl.paket/`): die aus dem
 *   Paketnamen abgeleitete Domain (`dhl.de`), damit ein in der App gespeicherter Login und der
 *   importierte Webseiten-Login als gleich erkannt werden; ohne ableitbare Domain `app:<paket>`.
 *   Die Einschränkung auf Store-Apps aus Abschnitt 17.3 gilt hier nicht — die Erkennung schlägt
 *   nur vor, gelöscht wird erst nach Bestätigung.
 * - Ohne URL: der Titel, sofern er wie eine Domain aussieht (Brave/Chrome-Exporte).
 * `null`, wenn sich keine Seite bestimmen lässt.
 */
export function itemSiteKey(item: { url: string; title: string }): string | null {
    const rawUrl = item.url.trim().toLowerCase()
    if (rawUrl.startsWith(ANDROID_APP_URL_PREFIX) || rawUrl.startsWith(GOOGLE_ANDROID_URL_PREFIX)) {
        const packageName = androidPackageFromUrl(rawUrl)
        if (packageName === null) return null
        return packageDomain(packageName) ?? `app:${packageName}`
    }
    if (rawUrl.length > 0) {
        return extractRegistrableDomain(rawUrl)
    }
    const title = item.title.trim().toLowerCase()
    if (title.length === 0 || /\s/.test(title) || !title.includes('.')) return null
    const titleHost = extractHostname(title)
    if (titleHost === null) return null
    if (isIpOrLocal(titleHost)) return titleHost
    return baseDomain(titleHost)
}
