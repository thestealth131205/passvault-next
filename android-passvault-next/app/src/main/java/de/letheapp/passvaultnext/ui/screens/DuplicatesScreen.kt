package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.items.DuplicateEntry
import de.letheapp.passvaultnext.items.DuplicateFinder
import de.letheapp.passvaultnext.items.DuplicateGroup
import de.letheapp.passvaultnext.ui.ui
import kotlinx.coroutines.launch

/**
 * Dubletten-Ansicht (Abschnitt 18.3), erreichbar über das ⋮-Menü der Eintragsliste — 1:1-Gegenstück
 * zu `nextcloud-passvault-next/src/components/DuplicatesView.vue`. [groups] stammt aus
 * [DuplicateFinder.findDuplicateGroups] über alle entschlüsselten Einträge aller Tresore.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesScreen(
    loading: Boolean,
    groups: List<DuplicateGroup>,
    vaultDisplayName: (String) -> String,
    onBack: () -> Unit,
    onDeleteItems: suspend (List<String>) -> Unit,
) {
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmOpen by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val duplicateEntryCount = groups.sumOf { it.entries.size }
    val olderCount = duplicateEntryCount - groups.size

    fun toggle(itemId: String) {
        selected = if (itemId in selected) selected - itemId else selected + itemId
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Doppelte Einträge") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Text(
                text = "Gesucht wird in allen Tresoren, egal ob ein Eintrag per CSV-Import, in der Android-App, in " +
                    "der Browser-Erweiterung oder in Nextcloud angelegt wurde. Als doppelt gelten Logins mit " +
                    "derselben Seite (Basis-Domain, App und Webseite derselben Domain zählen gleich) und demselben " +
                    "Benutzernamen sowie Pins und Notizen mit gleichem Titel und gleichem Inhalt. Der neueste " +
                    "Eintrag jeder Gruppe steht oben.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )

            when {
                loading -> {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 12.dp))
                        Text("Lade und vergleiche alle Einträge …")
                    }
                }
                groups.isEmpty() -> {
                    Text("Keine doppelten Einträge gefunden.", modifier = Modifier.padding(16.dp))
                }
                else -> {
                    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(
                            text = "${groups.size} ${if (groups.size == 1) "Gruppe" else "Gruppen"} · " +
                                "$duplicateEntryCount Einträge · $olderCount davon älter als der jeweils neueste",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Row(
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(onClick = { selected = DuplicateFinder.olderDuplicateIds(groups) }) {
                                Text("Ältere Dubletten auswählen")
                            }
                            TextButton(onClick = { selected = emptySet() }, enabled = selected.isNotEmpty()) {
                                Text("Auswahl aufheben")
                            }
                        }
                        TextButton(
                            onClick = { confirmOpen = true },
                            enabled = selected.isNotEmpty(),
                        ) {
                            Text(
                                "${selected.size} ausgewählte löschen",
                                color = if (selected.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        errorMessage?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 4.dp))
                        }
                    }

                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        for (group in groups) {
                            item(key = "group:${group.key}") {
                                Text(
                                    text = "${group.label} (${group.entries.size}×)",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                                )
                            }
                            val newestPassword = group.entries.firstOrNull()?.item?.password
                            val hasPassword = group.entries.any { it.item.password.isNotEmpty() }
                            items(group.entries, key = { "entry:${it.itemId}" }) { entry ->
                                val index = group.entries.indexOf(entry)
                                DuplicateEntryRow(
                                    entry = entry,
                                    vaultName = vaultDisplayName(entry.vaultId),
                                    badge = when {
                                        index == 0 -> "neuester"
                                        hasPassword && entry.item.password == newestPassword -> "gleiches Passwort"
                                        hasPassword -> "anderes Passwort"
                                        else -> null
                                    },
                                    isWarningBadge = hasPassword && index != 0 && entry.item.password != newestPassword,
                                    selected = entry.itemId in selected,
                                    onToggle = { toggle(entry.itemId) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmOpen) {
        val fullyRemoved = groups.count { group -> group.entries.all { it.itemId in selected } }
        AlertDialog(
            onDismissRequest = { if (!deleting) confirmOpen = false },
            title = { Text("${selected.size} Einträge löschen?") },
            text = {
                Column {
                    Text(
                        if (fullyRemoved == 0) {
                            "Von jeder Gruppe bleibt mindestens ein Eintrag erhalten."
                        } else {
                            "Achtung: Bei $fullyRemoved ${if (fullyRemoved == 1) "Gruppe sind" else "Gruppen sind"} alle " +
                                "Einträge ausgewählt — davon bleibt dann nichts übrig."
                        },
                    )
                    Text("Diese Aktion kann nicht rückgängig gemacht werden.", modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !deleting,
                    onClick = {
                        scope.launch {
                            deleting = true
                            errorMessage = null
                            runCatching { onDeleteItems(selected.toList()) }
                                .onSuccess {
                                    selected = emptySet()
                                    confirmOpen = false
                                }
                                .onFailure { errorMessage = it.message ?: "Löschen fehlgeschlagen." }
                            deleting = false
                        }
                    },
                ) {
                    if (deleting) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp))
                    }
                    Text("Löschen", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(enabled = !deleting, onClick = { confirmOpen = false }) { Text("Abbrechen") }
            },
        )
    }
}

@Composable
private fun DuplicateEntryRow(
    entry: DuplicateEntry,
    vaultName: String,
    badge: String?,
    isWarningBadge: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
            Icon(
                entry.item.resolvedCategory.ui.icon,
                contentDescription = null,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.item.title.ifBlank { "(ohne Titel)" }, style = MaterialTheme.typography.titleSmall)
                val subtitle = listOf(entry.item.username, entry.item.url).filter { it.isNotBlank() }.joinToString(" · ")
                Text(subtitle.ifBlank { "—" }, style = MaterialTheme.typography.bodySmall)
                Text(
                    text = "$vaultName · Angelegt ${formatItemTimestamp(entry.timestamps.createdAt)} · " +
                        "Geändert ${formatItemTimestamp(entry.timestamps.updatedAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            badge?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isWarningBadge) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}
