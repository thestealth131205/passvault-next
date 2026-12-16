package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.api.VaultDto
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import kotlinx.coroutines.launch

/**
 * Hauptbildschirm nach dem Entsperren: Tresor-Auswahl + Liste der entschlüsselten Einträge
 * (Abschnitt 5/7 — die Entschlüsselung ist zu diesem Zeitpunkt bereits durch [VaultRepository]
 * erfolgt, diese Oberfläche sieht nur noch Klartext-DTOs, nie Blobs).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VaultListScreen(
    vaults: List<VaultDto>,
    activeVaultId: String?,
    items: List<Pair<String, ItemPlaintext>>,
    loading: Boolean,
    onSelectVault: suspend (String) -> Unit,
    onCreateVault: suspend () -> Unit,
    onOpenItem: (itemId: String?) -> Unit,
    onDeleteItem: suspend (String) -> Unit,
    onLock: () -> Unit,
    onOpenChangePassword: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenExport: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var vaultMenuExpanded by remember { mutableStateOf(false) }
    var overflowMenuExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val filteredItems = remember(items, searchQuery) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            items
        } else {
            items.filter { (_, item) ->
                item.title.contains(query, ignoreCase = true) ||
                    item.username.contains(query, ignoreCase = true) ||
                    item.url.contains(query, ignoreCase = true)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val activeLabel = vaults.firstOrNull { it.vaultId == activeVaultId }?.vaultId ?: "Tresor wählen"
                    ExposedDropdownMenuBox(expanded = vaultMenuExpanded, onExpandedChange = { vaultMenuExpanded = it }) {
                        Text(
                            text = activeLabel,
                            modifier = Modifier.padding(8.dp),
                        )
                        ExposedDropdownMenu(expanded = vaultMenuExpanded, onDismissRequest = { vaultMenuExpanded = false }) {
                            for (vault in vaults) {
                                DropdownMenuItem(
                                    text = { Text(vault.vaultId) },
                                    onClick = {
                                        vaultMenuExpanded = false
                                        scope.launch { onSelectVault(vault.vaultId) }
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Neuen Tresor anlegen") },
                                onClick = {
                                    vaultMenuExpanded = false
                                    scope.launch { onCreateVault() }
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
            FloatingActionButton(onClick = { onOpenItem(null) }) {
                Icon(Icons.Filled.Add, contentDescription = "Eintrag hinzufügen")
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
                        text = "Keine Einträge gefunden.",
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
            Column(modifier = Modifier.weight(1f)) {
                Text(text = item.title.ifBlank { "(Ohne Titel)" }, style = MaterialTheme.typography.titleMedium)
                Text(text = item.username, style = MaterialTheme.typography.bodyMedium)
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
