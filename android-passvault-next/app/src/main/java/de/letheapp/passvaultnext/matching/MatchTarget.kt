package de.letheapp.passvaultnext.matching

/**
 * Gegenstück eines Abgleichs: wofür gerade Zugangsdaten gesucht werden (docs/crypto-spec.md
 * Abschnitt 17). Wird von Autofill, Credential Manager und dem Speichern-Dialog gleichermaßen
 * verwendet, damit überall dieselben Regeln gelten.
 */
sealed interface MatchTarget {
    /** Webseite im Browser oder in einer WebView. [host] ohne Schema/Pfad, z. B. `paket.dhl.de`. */
    data class Web(val host: String) : MatchTarget

    /**
     * Native App. [allowDomainHeuristic] ist nur `true`, wenn [AppMatchPolicy] die App als
     * vertrauenswürdig eingestuft hat — erst dann darf aus dem Paketnamen eine Domain abgeleitet
     * werden (`de.dhl.paket` → `dhl.de`).
     */
    data class App(val packageName: String, val allowDomainHeuristic: Boolean) : MatchTarget
}
