package de.letheapp.passvaultnext.matching

import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import java.net.URI

/**
 * Clientseitiger Abgleich zwischen einem entschlüsselten Eintrag und dem gerade auszufüllenden
 * Formular (docs/crypto-spec.md Abschnitt 17 — läuft ausschließlich auf dem Gerät, nie auf dem
 * Server). Verbindliche Regeln, identisch zur Browser-Erweiterung (`src/shared/domain.ts`):
 *
 * 1. **Webseiten** werden über die Basis-Domain verglichen, nie über die vollständige URL: Ein
 *    Eintrag `https://www.dhl.de/de/privatkunden.html` passt auf `dhl.de`, `www.dhl.de`,
 *    `paket.dhl.de`, `sso.dhl.de` usw. — Pfad, Query, Port und `www.` spielen keine Rolle.
 *    Eine andere Top-Level-Domain (`dhl.com`) ist eine andere Domain und passt nicht.
 * 2. Mehrteilige öffentliche Suffixe (`co.uk`, `com.au`, …) und Hosting-Plattformen, unter denen
 *    fremde Personen eigene Subdomains bekommen (`github.io`, `myfritz.net`, …), zählen als
 *    Suffix: `a.github.io` und `b.github.io` sind verschiedene Domains.
 * 3. IP-Adressen und `localhost` müssen exakt übereinstimmen.
 * 4. **Apps** (`androidapp://<paket>`) passen immer auf genau dieses Paket. Zusätzlich wird aus dem
 *    Paketnamen eine Domain abgeleitet (`de.dhl.paket` → `dhl.de`), aber nur, wenn
 *    [MatchTarget.App.allowDomainHeuristic] gesetzt ist (Schutz vor nachgebauten Phishing-Apps).
 * 5. Hat ein Eintrag keine URL, wird der Titel verwendet, sofern er wie eine Domain aussieht
 *    (Brave/Chrome-Exporte schreiben den Host in die Spalte `name`).
 */
object DomainMatcher {
    private const val ANDROID_APP_SCHEME = ItemCategory.ANDROID_APP_URL_PREFIX

    /**
     * Mehrteilige öffentliche Suffixe sowie Plattformen mit nutzereigenen Subdomains. Unter diesen
     * Suffixen besteht die Basis-Domain aus einem Label mehr.
     */
    private val MULTI_LABEL_SUFFIXES = setOf(
        // Länderspezifische zweite Ebenen
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "ltd.uk", "plc.uk", "net.uk", "sch.uk", "nhs.uk",
        "co.at", "or.at", "gv.at", "ac.at",
        "com.au", "net.au", "org.au", "edu.au", "gov.au", "id.au",
        "co.nz", "org.nz", "net.nz", "govt.nz",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp",
        "com.br", "net.br", "org.br", "gov.br",
        "com.tr", "com.mx", "com.cn", "net.cn", "org.cn", "com.hk", "com.sg", "com.ar", "com.co",
        "com.pl", "com.tw", "com.ua", "com.my", "com.ph", "com.vn", "com.eg", "com.sa", "com.pe",
        "co.za", "co.in", "co.kr", "co.il", "co.id", "co.th", "net.in", "org.in", "gov.in",
        // Hosting-/DynDNS-Plattformen mit nutzereigenen Subdomains
        "github.io", "gitlab.io", "pages.dev", "workers.dev", "web.app", "firebaseapp.com",
        "appspot.com", "herokuapp.com", "netlify.app", "vercel.app", "blogspot.com",
        "azurewebsites.net", "cloudfront.net", "onrender.com", "fly.dev", "glitch.me",
        "ngrok.io", "ngrok-free.app", "duckdns.org", "dyndns.org", "no-ip.org", "ddns.net",
        "myfritz.net", "ddnss.de", "dynv6.net", "selfhost.de", "spdns.de",
    )

    fun matches(item: ItemPlaintext, target: MatchTarget): Boolean = matches(item.url, item.title, target)

    fun matches(itemUrl: String, itemTitle: String, target: MatchTarget): Boolean {
        val reference = itemReference(itemUrl, itemTitle) ?: return false
        return when (reference) {
            is ItemReference.AppPackage -> matchesAppEntry(reference.packageName, target)
            is ItemReference.Host -> matchesWebEntry(reference.host, target)
        }
    }

    /** Basis-Domain eines Hosts (`login.dhl.de` → `dhl.de`) oder `null` bei IP/localhost/ungültig. */
    fun baseDomainOf(host: String): String? {
        val normalized = normalizeHost(host)
        if (isIpOrLocal(normalized)) return null
        return baseDomain(normalized)
    }

    private fun matchesAppEntry(itemPackage: String, target: MatchTarget): Boolean = when (target) {
        is MatchTarget.App -> {
            val targetPackage = target.packageName.lowercase()
            itemPackage == targetPackage ||
                (target.allowDomainHeuristic && sameBase(packageDomain(itemPackage), packageDomain(targetPackage)))
        }
        // Ein in einer App gespeicherter Login passt auch auf die zugehörige Webseite — die
        // Domain der Webseite hat der Browser verifiziert, der Paketname dient nur als Hinweis.
        is MatchTarget.Web -> {
            val targetHost = normalizeHost(target.host)
            !isIpOrLocal(targetHost) && sameBase(packageDomain(itemPackage), baseDomain(targetHost))
        }
    }

    private fun matchesWebEntry(itemHost: String, target: MatchTarget): Boolean = when (target) {
        is MatchTarget.Web -> hostsMatch(itemHost, normalizeHost(target.host))
        is MatchTarget.App -> {
            val targetPackage = target.packageName.lowercase()
            // Ältere Einträge enthalten den Paketnamen direkt als URL (ohne `androidapp://`).
            itemHost == targetPackage ||
                (target.allowDomainHeuristic && !isIpOrLocal(itemHost) && sameBase(baseDomain(itemHost), packageDomain(targetPackage)))
        }
    }

    private fun hostsMatch(itemHost: String, targetHost: String): Boolean {
        if (itemHost.isEmpty() || targetHost.isEmpty()) return false
        if (itemHost == targetHost) return true
        if (isIpOrLocal(itemHost) || isIpOrLocal(targetHost)) return false
        return sameBase(baseDomain(itemHost), baseDomain(targetHost))
    }

    private fun sameBase(a: String?, b: String?): Boolean = a != null && b != null && a == b

    private sealed interface ItemReference {
        data class AppPackage(val packageName: String) : ItemReference
        data class Host(val host: String) : ItemReference
    }

    private fun itemReference(itemUrl: String, itemTitle: String): ItemReference? {
        val raw = itemUrl.trim().lowercase()
        if (raw.startsWith(ANDROID_APP_SCHEME)) {
            val packageName = raw.removePrefix(ANDROID_APP_SCHEME).substringBefore('/').trim()
            return if (packageName.isEmpty()) null else ItemReference.AppPackage(packageName)
        }
        if (raw.isNotEmpty()) {
            return hostOf(raw)?.let { ItemReference.Host(it) }
        }
        val title = itemTitle.trim().lowercase()
        if (title.isEmpty() || title.any { it.isWhitespace() } || !title.contains('.')) return null
        val host = hostOf(title) ?: return null
        return if (isIpOrLocal(host) || baseDomain(host) != null) ItemReference.Host(host) else null
    }

    private fun hostOf(url: String): String? {
        val withScheme = if (url.contains("://")) url else "https://$url"
        val host = try {
            URI(withScheme).host
        } catch (e: Exception) {
            null
        } ?: return null
        return normalizeHost(host).ifEmpty { null }
    }

    private fun normalizeHost(host: String): String {
        var result = host.trim().lowercase().trimEnd('.')
        // Port abtrennen (`host:8443`), IPv6-Literale (`[::1]`, mehrere Doppelpunkte) unverändert lassen.
        if (!result.startsWith('[') && result.count { it == ':' } == 1) {
            result = result.substringBefore(':')
        }
        return result.removePrefix("www.")
    }

    private fun isIpOrLocal(host: String): Boolean =
        host == "localhost" ||
            host.contains(':') ||
            host.startsWith('[') ||
            host.split('.').all { label -> label.isNotEmpty() && label.all { it.isDigit() } }

    private fun baseDomain(host: String): String? {
        val labels = host.split('.').filter { it.isNotEmpty() }
        if (labels.size < 2) return null
        val lastTwo = labels.takeLast(2).joinToString(".")
        if (lastTwo in MULTI_LABEL_SUFFIXES) {
            return if (labels.size >= 3) labels.takeLast(3).joinToString(".") else null
        }
        return lastTwo
    }

    /** `de.dhl.paket` → Basis-Domain `dhl.de`; `null`, wenn sich keine sinnvolle Domain ergibt. */
    private fun packageDomain(packageName: String): String? {
        val labels = packageName.lowercase().split('.').filter { it.isNotEmpty() }
        if (labels.size < 2) return null
        if (labels.any { label -> label.any { !(it.isLetterOrDigit() || it == '-' || it == '_') } }) return null
        return baseDomain(labels.reversed().joinToString("."))
    }
}
