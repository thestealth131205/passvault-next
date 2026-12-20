package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.ui.ui

/**
 * Plus-Button mit Kategorie-Auswahl (Abschnitt 7.1) — von allen Listen-/Übersichts-Screens
 * gemeinsam genutzt, damit überall dieselbe Auswahl angeboten wird (Spiegel des „+ Neu"-Menüs im
 * Vue-Frontend). Darunter „TOTP erstellen" (Abschnitt 19.3): öffnet den eigenen TOTP-Screen, in
 * dem der Schlüssel einem vorhandenen oder neuen Login (App/Webseite) zugeordnet wird.
 */
@Composable
fun NewItemFab(onNewItem: (ItemCategory) -> Unit, onNewTotp: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FloatingActionButton(onClick = { expanded = true }) {
            Icon(Icons.Filled.Add, contentDescription = "Eintrag hinzufügen")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (category in ItemCategory.entries) {
                DropdownMenuItem(
                    text = { Text(category.singular) },
                    leadingIcon = { Icon(category.ui.icon, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onNewItem(category)
                    },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("TOTP erstellen") },
                leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                onClick = {
                    expanded = false
                    onNewTotp()
                },
            )
        }
    }
}
