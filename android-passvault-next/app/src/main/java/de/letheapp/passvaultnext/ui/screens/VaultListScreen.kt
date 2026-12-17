package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.api.VaultDto
import de.letheapp.passvaultnext.crypto.Constants
import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.ui.ui
import kotlinx.coroutines.launch

/**
 * Hauptbildschirm nach dem Entsperren: Tresor-Auswahl + Liste der entschlüsselten Einträge
 * (Abschnitt 5/7 — die Entschlüsselung ist zu diesem Zeitpunkt bereits durch [VaultRepository]
 * erfolgt, diese Oberfläche sieht nur noch Klartext-DTOs, nie Blobs).
 *
 * Kategorie-Filter (Abschnitt 7.1) als Chip-Leiste, das Plus-Menü fragt die Kategorie eines neuen
 * Eintrags ab. Tresore lassen sich über das Stift-Symbol umbenennen (Abschnitt 15) — die
 * `vaultId` bleibt dabei unverändert.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultListScreen(
    vaults: List<VaultDto>,
    activeVaultId: String?,
    vaultDisplayName: (String) -> String,
    items: List<Pair<String, ItemPlaintext>>,
    loading: Boolean,
    onSelectVault: suspend (String) -> Unit,
    onCreateVault: suspend (name: String) -> Unit,
    onRenameVault: suspend (vaultId: String, name: String) -> Unit,
    onOpenItem: (itemId: String) -> Unit,
    onNewItem: (category: ItemCategory) -> Unit,
    onDeleteItem: suspend (String) -> Unit,
    onLock: () -> Unit,
    onOpenChangePassword: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenExport: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var vaultMenuExpanded by remember { mutableStateOf(false) }
    var overflowMenuExpanded by remember { mutableStateOf(false) }
    var newItemMenuExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeCategory by remember { mutableStateOf<ItemCategory?>(null) }
    /** `null` = kein Dialog, sonst (vaultId oder null für "neu", Startwert). */
    var vaultNameDialog by remember { mutableStateOf<Pair<String?, String>?>(null) }
    val categoryCounts = remember(items) { items.groupingBy { it.second.resolvedCategory }.eachCount() }
    val filteredItems = remember(items, searchQuery, activeCategory) {
        val query = searchQuery.trim()
        items.filter { (_, item) ->
            (activeCategory == null || item.resolvedCategory == activeCategory) &&
                (
                    query.isEmpty() ||
                        item.title.contains(query, ignoreCase = true) ||
                        item.username.contains(query, ignoreCase = true) ||
                        item.url.contains(query, ignoreCase = true) ||
                        item.customFields.any { !it.sensitive && it.value.contains(query, ignoreCase = true) }
                    )
        }
    }

    vaultNameDialog?.let { (dialogVaultId, initialName) ->
        VaultNameDialog(
            isNew = dialogVaultId == null,
            initialName = initialName,
            onDismiss = { vaultNameDialog = null },
            onConfirm = { name ->
                if (dialogVaultId == null) onCreateVault(name) else onRenameVault(dialogVaultId, name)
                vaultNameDialog = null
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val activeLabel = activeVaultId?.let(vaultDisplayName) ?: "Tresor wählen"
                    ExposedDropdownMenuBox(expanded = vaultMenuExpanded, onExpandedChange = { vaultMenuExpanded = it }) {
                        Text(
                            text = "$activeLabel ▾",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(8.dp),
                        )
                        ExposedDropdownMenu(expanded = vaultMenuExpanded, onDismissRequest = { vaultMenuExpanded = false }) {
                            for (vault in vaults) {
                                DropdownMenuItem(
                                    text = { Text(vaultDisplayName(vault.vaultId)) },
                                    onClick = {
                                        vaultMenuExpanded = false
                                        scope.launch { onSelectVault(vault.vaultId) }
                                    },
                                    trailingIcon = {
                                        IconButton(onClick = {
                                            vaultMenuExpanded = false
                                            vaultNameDialog = vault.vaultId to vaultDisplayName(vault.vaultId)
                                        }) {
                                            Icon(Icons.Filled.Edit, contentDescription = "Tresor umbenennen")
                                        }
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Neuen Tresor anlegen") },
                                onClick = {
                                    vaultMenuExpanded = false
                                    vaultNameDialog = null to ""
                                },
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onLock) {
                        Icon(Icons.Filled.Lock, contentDescription = "Sperren")
                    }
                    IconButton(onClick = { overflowMenuExpanded = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Mehr")
                    }
                    DropdownMenu(expanded = overflowMenuExpanded, onDismissRequest = { overflowMenuExpanded = false }) {
                        if (activeVaultId != null) {
                            DropdownMenuItem(
                                text = { Text("Tresor umbenennen") },
                                onClick = {
                                    overflowMenuExpanded = false
                                    vaultNameDialog = activeVaultId to vaultDisplayName(activeVaultId)
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Einträge importieren") },
                            onClick = {
                                overflowMenuExpanded = false
                                onOpenImport()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Einträge exportieren") },
                            onClick = {
                                overflowMenuExpanded = false
                                onOpenExport()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Master-Passwort ändern") },
                            onClick = {
                                overflowMenuExpanded = false
                                onOpenChangePassword()
                            },
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            Box {
                FloatingActionButton(onClick = { newItemMenuExpanded = true }) {
                    Icon(Icons.Filled.Add, contentDescription = "Eintrag hinzufügen")
                }
                DropdownMenu(expanded = newItemMenuExpanded, onDismissRequest = { newItemMenuExpanded = false }) {
                    for (category in ItemCategory.entries) {
                        DropdownMenuItem(
                            text = { Text(category.singular) },
                            leadingIcon = { Icon(category.ui.icon, contentDescription = null) },
                            onClick = {
                                newItemMenuExpanded = false
                                onNewItem(category)
                            },
                        )
                    }
                }
            }
        },
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Suche nach Titel, Benutzername oder URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = activeCategory == null,
                    onClick = { activeCategory = null },
                    label = { Text("Alle (${items.size})") },
                )
                for (category in ItemCategory.entries) {
                    FilterChip(
                        selected = activeCategory == category,
                        onClick = { activeCategory = if (activeCategory == category) null else category },
                        label = { Text("${category.label} (${categoryCounts[category] ?: 0})") },
                        leadingIcon = { Icon(category.ui.icon, contentDescription = null) },
                    )
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                if (loading) {
                    CircularProgressIndicator(modifier = Modifier.padding(32.dp))
                } else if (items.isEmpty()) {
                    Text(
                        text = "Noch keine Einträge in diesem Tresor.",
                        modifier = Modifier.padding(32.dp),
                    )
                } else if (filteredItems.isEmpty()) {
                    Text(
                        text = if (searchQuery.isBlank() && activeCategory != null) {
                            "Keine Einträge in „${activeCategory?.label}“."
                        } else {
                            "Keine Einträge gefunden."
                        },
                        modifier = Modifier.padding(32.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(filteredItems, key = { it.first }) { (itemId, item) ->
                            ItemRow(
                                item = item,
                                onClick = { onOpenItem(itemId) },
                                onDelete = { scope.launch { onDeleteItem(itemId) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemRow(item: ItemPlaintext, onClick: () -> Unit, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = item.resolvedCategory.ui.icon,
                contentDescription = item.resolvedCategory.singular,
                modifier = Modifier.padding(end = 12.dp, top = 4.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = item.title.ifBlank { "(Ohne Titel)" }, style = MaterialTheme.typography.titleMedium)
                val subtitle = itemSubtitle(item)
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row {
                TextButton(onClick = onClick) { Text("Bearbeiten") }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "Löschen")
                }
            }
        }
    }
}

/**
 * Zweite Zeile je Kategorie: Benutzername/URL für Logins, erstes sichtbares Zusatzfeld bzw. erste
 * Textzeile für Pins und Notizen. Verdeckte Feldwerte werden nie angezeigt.
 */
private fun itemSubtitle(item: ItemPlaintext): String = when (item.resolvedCategory) {
    ItemCategory.PIN, ItemCategory.NOTE -> {
        item.customFields.firstOrNull { !it.sensitive && it.value.isNotBlank() }
            ?.let { "${it.label}: ${it.value}" }
            ?: item.notes.lineSequence().firstOrNull().orEmpty().take(80)
    }
    else -> item.username.ifBlank { item.url }
}

@Composable
private fun VaultNameDialog(
    isNew: Boolean,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: suspend (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initialName) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (isNew) "Neuer Tresor" else "Tresor umbenennen") },
        text = {
            Column {
                Text(
                    text = "Der Name wird verschlüsselt gespeichert. Die Tresor-ID bleibt unverändert.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= Constants.VAULT_NAME_MAX_LENGTH) name = it },
                    label = { Text("Name des Tresors") },
                    singleLine = true,
                    enabled = !saving,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                if (error.isNotBlank()) {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && name.isNotBlank(),
                onClick = {
                    saving = true
                    error = ""
                    scope.launch {
                        try {
                            onConfirm(name)
                        } catch (e: Exception) {
                            error = e.message ?: "Speichern fehlgeschlagen."
                        } finally {
                            saving = false
                        }
                    }
                },
            ) {
                Text(if (isNew) "Anlegen" else "Umbenennen")
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}
