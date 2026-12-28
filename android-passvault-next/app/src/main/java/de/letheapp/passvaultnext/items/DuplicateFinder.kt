package de.letheapp.passvaultnext.items

import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.data.ItemTimestamps
import de.letheapp.passvaultnext.matching.DomainMatcher

/**
 * Dubletten-Erkennung (docs/crypto-spec.md Abschnitt 18.3) — rein clientseitig über die bereits
 * entschlüsselten Einträge aller Tresore, der Server erfährt davon nichts. 1:1-Port von
 * nextcloud-passvault-next/src/items/duplicates.ts, damit beide Oberflächen dieselben Gruppen
 * finden.
 *
 * Zwei Einträge gelten als doppelt, wenn sie denselben Schlüssel haben:
 * - Logins (Apps und Webseiten): gleiche Seite nach [DomainMatcher.siteKeyOf] und gleicher
 *   Benutzername (ohne Leerzeichen am Rand, ohne Groß-/Kleinschreibung). App- und
 *   Webseiten-Einträge derselben Seite landen in derselben Gruppe. Lässt sich keine Seite
 *   bestimmen, zählen Titel und Benutzername.
 * - Passkey-Notizen: wie Logins, aber nur untereinander.
 * - Pins und Notizen: gleicher Titel und identischer Inhalt (PIN/Passwort, Text, Zusatzfelder).
 */
data class DuplicateEntry(
    val itemId: String,
    val vaultId: String,
    val item: ItemPlaintext,
    val timestamps: ItemTimestamps,
)

data class DuplicateGroup(
    val key: String,
    /** Lesbare Bezeichnung der Gruppe, z. B. `dhl.de · max@example.com`. */
    val label: String,
    val category: ItemCategory,
    /** Neuester Eintrag zuerst (Abschnitt 18.1). */
    val entries: List<DuplicateEntry>,
)

object DuplicateFinder {
    private data class Key(val key: String, val label: String, val category: ItemCategory)

    private fun normalizeText(value: String): String = value.trim().lowercase()

    private fun contentFingerprint(item: ItemPlaintext): String {
        val fields = item.customFields
            .map { "${it.label.trim()}=${it.value}" }
            .sorted()
            .joinToString("\u0000")
        return listOf(item.password, item.notes.trim(), item.totpSecret.trim(), fields).joinToString("\u0001")
    }

    private fun duplicateKeyOf(item: ItemPlaintext): Key? {
        val category = item.resolvedCategory
        val username = normalizeText(item.username)
        val title = normalizeText(item.title)

        if (category == ItemCategory.APP || category == ItemCategory.WEBSITE || category == ItemCategory.PASSKEY) {
            val group = if (category == ItemCategory.PASSKEY) "passkey" else "login"
            val site = DomainMatcher.siteKeyOf(item)
            if (site != null) {
                val label = if (username.isNotEmpty()) "$site · ${item.username.trim()}" else "$site · (ohne Benutzername)"
                return Key("$group|site:$site|$username", label, category)
            }
            if (title.isEmpty() && username.isEmpty()) return null
            val label = if (username.isNotEmpty()) "${item.title.trim()} · ${item.username.trim()}" else item.title.trim()
            return Key("$group|title:$title|$username", label, category)
        }

        if (title.isEmpty() && item.password.isEmpty() && item.notes.trim().isEmpty()) return null
        val label = item.title.trim().ifEmpty { "(ohne Titel)" }
        return Key("${category.wireValue}|$title|${contentFingerprint(item)}", label, category)
    }

    /** Gruppiert alle Einträge und liefert nur Gruppen mit mindestens zwei Einträgen. */
    fun findDuplicateGroups(entries: List<DuplicateEntry>): List<DuplicateGroup> {
        val grouped = LinkedHashMap<String, Pair<Key, MutableList<DuplicateEntry>>>()
        for (entry in entries) {
            val key = duplicateKeyOf(entry.item) ?: continue
            val bucket = grouped.getOrPut(key.key) { key to mutableListOf() }
            bucket.second.add(entry)
        }

        val newestFirst = compareByDescending<DuplicateEntry> { it.timestamps.updatedAt }
            .thenBy { it.item.title.lowercase() }
            .thenBy { it.item.username.lowercase() }

        return grouped.values
            .filter { it.second.size > 1 }
            .map { (key, list) -> DuplicateGroup(key.key, key.label, key.category, list.sortedWith(newestFirst)) }
            .sortedWith(compareByDescending<DuplicateGroup> { it.entries.size }.thenBy { it.label.lowercase() })
    }

    /** Alle Einträge außer dem jeweils neuesten — Vorauswahl für „Ältere Dubletten auswählen". */
    fun olderDuplicateIds(groups: List<DuplicateGroup>): Set<String> =
        groups.flatMap { it.entries.drop(1).map { entry -> entry.itemId } }.toSet()
}
