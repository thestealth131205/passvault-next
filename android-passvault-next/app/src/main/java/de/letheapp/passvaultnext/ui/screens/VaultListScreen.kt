package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.api.VaultDto
import de.letheapp.passvaultnext.crypto.Constants
import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.data.PasskeySummary
import de.letheapp.passvaultnext.data.local.PassVaultLocalDatabase
import de.letheapp.passvaultnext.ui.copySensitiveToClipboard
import de.letheapp.passvaultnext.ui.rememberTotpCode
import de.letheapp.passvaultnext.ui.ui
import kotlinx.coroutines.launch
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * Hauptbildschirm nach dem Entsperren: Tresor-Auswahl + Liste der entschlüsselten Einträge
 * (Abschnitt 5/7 — die Entschlüsselung ist zu diesem Zeitpunkt bereits durch [VaultRepository]
 * erfolgt, diese Oberfläche sieht nur noch Klartext-DTOs, nie Blobs).
 *
 * Kategorie-Filter (Abschnitt 7.1) als Chip-Leiste, das Plus-Menü fragt die Kategorie eines neuen
 * Eintrags ab. In „Passkeys" (und „Alle") erscheinen zusätzlich die echten WebAuthn-Passkeys aus
 * dem Passkey-Zweig (Abschnitt 12) — tresorübergreifend, nur mit ihren Klartext-Metadaten. Tresore lassen sich über das Stift-Symbol umbenennen (Abschnitt 15) — die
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
    onNewTotp: () -> Unit,
    onDeleteItem: suspend (String) -> Unit,
    onLock: () -> Unit,
    onOpenChangePassword: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenDuplicates: () -> Unit,
    passkeys: List<PasskeySummary> = emptyList(),
    onDeletePasskey: suspend (credentialIdB64u: String) -> Unit = {},
    initialCategory: ItemCategory? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val pendingSyncCount by remember {
        PassVaultLocalDatabase.getInstance(context).pendingImportItemDao().observeTotalPendingCount()
    }.collectAsState(initial = 0)
    var vaultMenuExpanded by remember { mutableStateOf(false) }
    var overflowMenuExpanded by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeCategory by rememberSaveable { mutableStateOf(initialCategory) }
    /** `null` = kein Dialog, sonst (vaultId oder null für "neu", Startwert). */
    var vaultNameDialog by remember { mutableStateOf<Pair<String?, String>?>(null) }
    var passkeyToDelete by remember { mutableStateOf<PasskeySummary?>(null) }
    val categoryCounts = remember(items, passkeys) {
        val counts = items.groupingBy { it.second.resolvedCategory }.eachCount().toMutableMap()
        counts[ItemCategory.PASSKEY] = (counts[ItemCategory.PASSKEY] ?: 0) + passkeys.size
        counts.toMap()
    }
    val filteredPasskeys = remember(passkeys, searchQuery, activeCategory) {
        val query = searchQuery.trim()
        if (activeCategory != null && activeCategory != ItemCategory.PASSKEY) {
            emptyList()
        } else {
            passkeys.filter { passkey ->
                query.isEmpty() ||
                    passkey.rpId.contains(query, ignoreCase = true) ||
                    passkey.userName.contains(query, ignoreCase = true) ||
                    passkey.userDisplayName.contains(query, ignoreCase = true)
            }
        }
    }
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

    passkeyToDelete?.let { passkey ->
        DeletePasskeyDialog(
            passkey = passkey,
            onDismiss = { passkeyToDelete = null },
            onConfirm = {
                onDeletePasskey(passkey.credentialIdB64u)
                passkeyToDelete = null
            },
        )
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
                        DropdownMenuItem(
                            text = { Text("Synchronisieren") },
                            onClick = {
                                overflowMenuExpanded = false
                                onOpenSync()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Doppelte Einträge") },
                            onClick = {
                                overflowMenuExpanded = false
                                onOpenDuplicates()
                            },
                        )
                    }
                },
            )
        },
        floatingActionButton = { NewItemFab(onNewItem = onNewItem, onNewTotp = onNewTotp) },
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
            if (pendingSyncCount > 0) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            }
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
                    label = { Text("Alle (${items.size + passkeys.size})") },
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
                } else if (filteredItems.isEmpty() && filteredPasskeys.isEmpty()) {
                    Column(modifier = Modifier.padding(32.dp)) {
                        Text(
                            text = when {
                                items.isEmpty() && passkeys.isEmpty() -> "Noch keine Einträge in diesem Tresor."
                                searchQuery.isBlank() && activeCategory != null -> "Keine Einträge in „${activeCategory?.label}“."
                                else -> "Keine Einträge gefunden."
                            },
                        )
                        if (activeCategory == ItemCategory.PASSKEY) {
                            PasskeyImportHint(modifier = Modifier.padding(top = 16.dp))
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(filteredItems, key = { it.first }) { (itemId, item) ->
                            ItemRow(
                                item = item,
                                onClick = { onOpenItem(itemId) },
                                onDelete = { scope.launch { onDeleteItem(itemId) } },
                            )
                        }
                        if (filteredPasskeys.isNotEmpty()) {
                            item(key = "passkey-header") {
                                Text(
                                    text = "Gespeicherte Passkeys (alle Tresore)",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                                )
                            }
                            items(filteredPasskeys, key = { "passkey:${it.credentialIdB64u}" }) { passkey ->
                                PasskeyRow(passkey = passkey, onDelete = { passkeyToDelete = passkey })
                            }
                        }
                        if (activeCategory == ItemCategory.PASSKEY) {
                            item(key = "passkey-hint") {
                                PasskeyImportHint(modifier = Modifier.padding(16.dp))
                            }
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
                // Aktueller Zwei-Faktor-Code (Abschnitt 19) — Tippen kopiert ihn.
                val totpCode = if (item.resolvedCategory.isAutofillCandidate) rememberTotpCode(item.totpSecret) else null
                if (totpCode != null) {
                    val context = LocalContext.current
                    TextButton(
                        onClick = { copySensitiveToClipboard(context, "TOTP-Code", totpCode.code) },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text(
                            text = "2FA ${totpCode.grouped} · ${totpCode.secondsRemaining} s",
                            fontFamily = FontFamily.Monospace,
                        )
                    }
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

@Composable
private fun PasskeyRow(passkey: PasskeySummary, onDelete: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = ItemCategory.PASSKEY.ui.icon,
                contentDescription = "Passkey",
                modifier = Modifier.padding(end = 12.dp, top = 4.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(text = passkey.rpId, style = MaterialTheme.typography.titleMedium)
                val user = passkey.userName.ifBlank { passkey.userDisplayName }
                if (user.isNotBlank()) {
                    Text(
                        text = user,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                formatPasskeyDate(passkey.createdAt)?.let { date ->
                    Text(text = "Angelegt am $date", style = MaterialTheme.typography.bodySmall)
                }
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "Passkey löschen")
            }
        }
    }
}

/**
 * Erklärt, warum Passkeys aus anderen Passwort-Managern hier nicht auftauchen: Weder der
 * Google-Passwortmanager noch Brave exportieren Passkeys in ihre CSV-Dateien.
 */
@Composable
private fun PasskeyImportHint(modifier: Modifier = Modifier) {
    Text(
        text = "Passkeys aus dem Google-Passwortmanager sind nicht in dessen CSV-Export enthalten — " +
            "Google gibt die privaten Schlüssel nicht heraus. Lege für jede Webseite einmal einen neuen " +
            "Passkey mit PassVault Next an (auf der Webseite „Passkey erstellen“ wählen und PassVault Next " +
            "als Anbieter auswählen). Ab dann erscheint er hier.",
        style = MaterialTheme.typography.bodySmall,
        modifier = modifier,
    )
}

@Composable
private fun DeletePasskeyDialog(passkey: PasskeySummary, onDismiss: () -> Unit, onConfirm: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        title = { Text("Passkey löschen?") },
        text = {
            Column {
                Text(
                    "Der Passkey für ${passkey.rpId} (${passkey.userName.ifBlank { passkey.userDisplayName }}) wird auf allen " +
                        "Geräten entfernt. Danach ist die Anmeldung mit diesem Passkey nicht mehr möglich — bei der " +
                        "Webseite bleibt er eingetragen, bis du ihn dort ebenfalls entfernst.",
                )
                if (error.isNotBlank()) {
                    Text(text = error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !deleting,
                onClick = {
                    deleting = true
                    error = ""
                    scope.launch {
                        try {
                            onConfirm()
                        } catch (e: Exception) {
                            error = e.message ?: "Löschen fehlgeschlagen."
                        } finally {
                            deleting = false
                        }
                    }
                },
            ) { Text("Löschen") }
        },
        dismissButton = {
            TextButton(enabled = !deleting, onClick = onDismiss) { Text("Abbrechen") }
        },
    )
}

private fun formatPasskeyDate(isoTimestamp: String): String? = try {
    OffsetDateTime.parse(isoTimestamp).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
} catch (e: Exception) {
    null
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
