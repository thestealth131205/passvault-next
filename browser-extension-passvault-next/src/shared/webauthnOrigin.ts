/**
 * Strikte Origin↔rpId-Validierung nach der WebAuthn-Spezifikation (§5.1.3/§5.1.4: "RP ID must be
 * equal to the caller's origin's effective domain, or a registrable domain suffix of it") —
 * docs/crypto-spec.md Abschnitt 12.5.2 verlangt diese Prüfung "vor jeder Signatur/Erstellung".
 *
 * Bewusst ohne Public-Suffix-Liste (gleiche Abwägung wie `shared/domain.ts` für
 * Autofill-Domain-Matching) — hier aber *strenger* als dort: Eine fehlende Public-Suffix-Liste
 * kann WebAuthn-rpId-Checks theoretisch zu lax machen (z. B. `rp_id = "co.uk"` würde fälschlich
 * als gültiges Suffix jeder `*.co.uk`-Seite durchgehen), das ist aber kein Sicherheitsgewinn für
 * einen Angreifer: `rp_id` wird von der aufrufenden Seite selbst vorgegeben und muss ohnehin schon
 * mit der Origin übereinstimmen oder ein Suffix davon sein — ein Angreifer auf `evil.com` kann
 * nicht einfach `rp_id: "example.com"` beanspruchen, da `evil.com` kein Suffix-Match mit
 * `example.com` ist. Das verbleibende Restrisiko (zu breite Matches auf Public-Suffix-Domains wie
 * `co.uk` selbst) betrifft nur Seiten, die exakt auf einer Public-Suffix-Domain ohne eigene Dritte-
 * Ebene liefen — ein Rand, der für diesen lokalen Vault-Client bewusst in Kauf genommen wird statt
 * eine zusätzliche, separat zu pflegende PSL-Datei zu bündeln.
 */

/** Effektive Domain einer Origin (Hostname, ohne Schema/Port) — WebAuthn kennt nur `https`/`http` für lokale Entwicklung. */
export function effectiveDomain(origin: string): string | null {
    try {
        return new URL(origin).hostname.toLowerCase()
    } catch {
        return null
    }
}

/**
 * Prüft, ob `rpId` ein gültiges WebAuthn-rpId für die gegebene Origin ist: `rpId` muss gleich der
 * effektiven Domain sein oder ein durch Punkt getrenntes Suffix davon ("registrable domain
 * suffix"). `localhost` wird zusätzlich für lokale Entwicklung erlaubt (Chrome selbst behandelt
 * `localhost` ebenfalls als potenziell vertrauenswürdigen Ursprung für WebAuthn).
 */
export function isValidRpIdForOrigin(origin: string, rpId: string): boolean {
    const domain = effectiveDomain(origin)
    if (!domain || !rpId) return false
    const normalizedRpId = rpId.toLowerCase()

    if (domain === normalizedRpId) return true
    if (domain === 'localhost' || normalizedRpId === 'localhost') return domain === normalizedRpId

    return domain.endsWith(`.${normalizedRpId}`)
}

/** WebAuthn erlaubt `publicKey.rp.id` standardmäßig weglassen — dann gilt die volle Origin-Domain als rpId. */
export function resolveRpId(origin: string, requestedRpId: string | undefined): string | null {
    if (!requestedRpId) return effectiveDomain(origin)
    return requestedRpId
}
