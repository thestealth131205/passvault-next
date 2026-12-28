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
 * 4. **Apps** (`androidapp://<paket>`, ebenso Googles Exportformat `android://<hash>@<paket>/`) passen immer auf genau dieses Paket. Zusätzlich wird aus dem
 *    Paketnamen eine Domain abgeleitet (`de.dhl.paket` → `dhl.de`), aber nur, wenn
 *    [MatchTarget.App.allowDomainHeuristic] gesetzt ist (Schutz vor nachgebauten Phishing-Apps).
 * 5. Hat ein Eintrag keine URL, wird der Titel verwendet, sofern er wie eine Domain aussieht
 *    (Brave/Chrome-Exporte schreiben den Host in die Spalte `name`).
 *
 * Passen mehrere Einträge, sortiert [closenessRank] sie nach Nähe zum Ziel (Abschnitt 17.4):
 * exakter Host bzw. exaktes Paket zuerst, dann die meisten gemeinsamen Domain-Labels. Bei
 * gleicher Nähe entscheidet der Aufrufer nach `updatedAt` (neu → alt, Abschnitt 18.1).
 */
object DomainMatcher {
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

    /**
     * Nähe eines passenden Eintrags zum Ziel (docs/crypto-spec.md Abschnitt 17.4) — größer = näher,
     * `-1` = passt nicht. Der Wert ist identisch zu `closenessRank` in der Browser-Erweiterung
     * (`src/shared/domain.ts`) ohne Pfad-Anteil, den Android-Autofill nicht kennt.
     */
    fun closenessRank(item: ItemPlaintext, target: MatchTarget): Int = closenessRank(item.url, item.title, target)

    fun closenessRank(itemUrl: String, itemTitle: String, target: MatchTarget): Int {
        val reference = itemReference(itemUrl, itemTitle) ?: return -1
        if (!matches(itemUrl, itemTitle, target)) return -1
        val hostScore = when (target) {
            is MatchTarget.Web -> {
                val targetHost = normalizeHost(target.host)
                when (reference) {
                    is ItemReference.Host -> if (reference.host == targetHost) RANK_EXACT else labelScore(RANK_SAME_SITE, reference.host, targetHost)
                    is ItemReference.AppPackage -> labelScore(RANK_APP_FOR_WEB, packageAsHost(reference.packageName), targetHost)
                }
            }
            is MatchTarget.App -> {
                val targetPackage = target.packageName.lowercase()
                when (reference) {
                    is ItemReference.AppPackage ->
                        if (reference.packageName == targetPackage) RANK_EXACT
                        else labelScore(RANK_SAME_SITE, packageAsHost(reference.packageName), packageAsHost(targetPackage))
                    is ItemReference.Host ->
                        if (reference.host == targetPackage) RANK_EXACT
                        else labelScore(RANK_SAME_SITE, reference.host, packageAsHost(targetPackage))
                }
            }
        }
        return hostScore * PATH_FACTOR
    }

    /** Basis-Domain eines Hosts (`login.dhl.de` → `dhl.de`) oder `null` bei IP/localhost/ungültig. */
    fun baseDomainOf(host: String): String? {
        val normalized = normalizeHost(host)
        if (isIpOrLocal(normalized)) return null
        return baseDomain(normalized)
    }

    /**
     * Schlüssel für die Dubletten-Erkennung (Abschnitt 18.3) — identisch zu `itemSiteKey` in der
     * Browser-Erweiterung (`src/matching/domain.ts`): Apps über die abgeleitete Domain, Webseiten
     * über die Basis-Domain (Fallback: voller Host, falls keine Basis-Domain bestimmbar), URL-lose
     * Einträge über den Titel, sofern er wie eine Domain aussieht. `null`, wenn sich keine Seite
     * bestimmen lässt (dann greift der Titel/Benutzername-Fallback in [de.letheapp.passvaultnext.items.DuplicateFinder]).
     */
    fun siteKeyOf(item: ItemPlaintext): String? = siteKeyOf(item.url, item.title)

    fun siteKeyOf(itemUrl: String, itemTitle: String): String? {
        val raw = itemUrl.trim().lowercase()
        if (raw.startsWith(ItemCategory.ANDROID_APP_URL_PREFIX) || raw.startsWith(ItemCategory.GOOGLE_ANDROID_URL_PREFIX)) {
            val packageName = ItemCategory.androidPackageFromUrl(raw) ?: return null
            return packageDomain(packageName) ?: "app:$packageName"
        }
        if (raw.isNotEmpty()) {
            val host = hostOf(raw) ?: return null
            return if (isIpOrLocal(host)) host else (baseDomain(host) ?: host)
        }
        val title = itemTitle.trim().lowercase()
        if (title.isEmpty() || title.any { it.isWhitespace() } || !title.contains('.')) return null
        val titleHost = hostOf(title) ?: return null
        return if (isIpOrLocal(titleHost)) titleHost else baseDomain(titleHost)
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

    /**
     * [base] + 10 × gemeinsame Labels von rechts − Labels, die nur der Eintrag hat (höchstens 9).
     * `sso.arbeitsagentur.de` als Ziel: `sso.arbeitsagentur.de` (exakt) > `arbeitsagentur.de` >
     * `www2.arbeitsagentur.de` (Geschwister-Subdomain) > `a.b.arbeitsagentur.de`.
     */
    private fun labelScore(base: Int, itemHost: String, targetHost: String): Int {
        val itemLabels = itemHost.split('.').filter { it.isNotEmpty() }.reversed()
        val targetLabels = targetHost.split('.').filter { it.isNotEmpty() }.reversed()
        var shared = 0
        while (shared < itemLabels.size && shared < targetLabels.size && itemLabels[shared] == targetLabels[shared]) shared++
        val extra = (itemLabels.size - shared).coerceAtMost(MAX_EXTRA_LABELS)
        return base + shared.coerceAtMost(MAX_SHARED_LABELS) * 10 - extra
    }

    /** `de.dhl.paket` → `paket.dhl.de`, damit Pakete wie Hosts labelweise verglichen werden können. */
    private fun packageAsHost(packageName: String): String =
        packageName.lowercase().split('.').filter { it.isNotEmpty() }.reversed().joinToString(".")

    private const val RANK_EXACT = 1000
    private const val RANK_SAME_SITE = 500
    private const val RANK_APP_FOR_WEB = 100
    private const val MAX_SHARED_LABELS = 30
    private const val MAX_EXTRA_LABELS = 9
    private const val PATH_FACTOR = 100

    private fun sameBase(a: String?, b: String?): Boolean = a != null && b != null && a == b

    private sealed interface ItemReference {
        data class AppPackage(val packageName: String) : ItemReference
        data class Host(val host: String) : ItemReference
    }

    private fun itemReference(itemUrl: String, itemTitle: String): ItemReference? {
        val raw = itemUrl.trim().lowercase()
        if (raw.startsWith(ItemCategory.ANDROID_APP_URL_PREFIX) || raw.startsWith(ItemCategory.GOOGLE_ANDROID_URL_PREFIX)) {
            return ItemCategory.androidPackageFromUrl(raw)?.let { ItemReference.AppPackage(it) }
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
