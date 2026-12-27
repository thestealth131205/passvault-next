package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.ui.SettingsActivity
import de.letheapp.passvaultnext.ui.ui

/**
 * Übersichtsseite zwischen Entsperren und der eigentlichen Eintragsliste: eine Kachel pro
 * Eintrags-Kategorie (Abschnitt 7.1 — Apps, Webseiten, Passkeys, Pins, Notizen) mit Anzahl der
 * Einträge im aktiven Tresor, darüber „Alle Einträge", darunter „Adressen" (Vorbereitung für das
 * künftige Adress-Autofill, noch ohne Datenmodell — daher immer 0).
 *
 * Eine Kategorie-Kachel öffnet die Eintragsliste mit vorausgewähltem Kategorie-Filter; der
 * Plus-Button legt direkt von hier aus einen neuen Eintrag der gewählten Kategorie an.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    vaultName: String?,
    totalCount: Int,
    categoryCounts: Map<ItemCategory, Int>,
    addressCount: Int,
    totpCount: Int,
    onOpenAll: () -> Unit,
    onOpenCategory: (ItemCategory) -> Unit,
    onOpenAddresses: () -> Unit,
    onOpenTotpCodes: () -> Unit,
    onNewItem: (ItemCategory) -> Unit,
    onNewTotp: () -> Unit,
    onLock: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("PassVault Next")
                        if (!vaultName.isNullOrBlank()) {
                            Text(
                                text = vaultName,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = {
                    val context = LocalContext.current
                    var menuExpanded by remember { mutableStateOf(false) }
                    IconButton(onClick = onLock) {
                        Icon(Icons.Filled.Lock, contentDescription = "Sperren")
                    }
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "Mehr")
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Info") },
                            onClick = {
                                menuExpanded = false
                                context.startActivity(SettingsActivity.buildIntent(context, startOnInfo = true))
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Einstellungen") },
                            onClick = {
                                menuExpanded = false
                                context.startActivity(SettingsActivity.buildIntent(context, startOnInfo = false))
                            },
                        )
                    }
                },
            )
        },
        floatingActionButton = { NewItemFab(onNewItem = onNewItem, onNewTotp = onNewTotp) },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            OverviewCategoryRow(
                icon = Icons.Filled.List,
                label = "Alle Einträge",
                count = totalCount,
                onClick = onOpenAll,
            )
            for (category in ItemCategory.entries) {
                OverviewCategoryRow(
                    icon = category.ui.icon,
                    label = category.label,
                    count = categoryCounts[category] ?: 0,
                    onClick = { onOpenCategory(category) },
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            OverviewCategoryRow(
                icon = Icons.Filled.Home,
                label = "Adressen",
                count = addressCount,
                onClick = onOpenAddresses,
                modifier = Modifier.padding(top = 12.dp),
            )
            OverviewCategoryRow(
                icon = Icons.Filled.Refresh,
                label = "Authenticator-Codes",
                count = totpCount,
                onClick = onOpenTotpCodes,
                modifier = Modifier.padding(top = 12.dp, bottom = 88.dp),
            )
        }
    }
}

@Composable
private fun OverviewCategoryRow(
    icon: ImageVector,
    label: String,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = label, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (count == 1) "1 Eintrag" else "$count Einträge",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}
