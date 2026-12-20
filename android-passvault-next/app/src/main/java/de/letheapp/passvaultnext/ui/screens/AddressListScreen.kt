package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.crypto.ItemCategory

/**
 * Platzhalter-Liste für Adressen — Vorbereitung für das künftige Adress-Autofill. Es gibt noch
 * kein Adress-Datenmodell/Backend (eigener Item-Typ bzw. eigene Tabelle folgt erst mit der
 * eigentlichen Autofill-Implementierung), daher zeigt dieser Screen aktuell nur den leeren
 * Zustand. Der Plus-Button bietet trotzdem — wie auf allen anderen Listen — das Anlegen eines
 * Eintrags beliebiger Kategorie an.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddressListScreen(
    onBack: () -> Unit,
    onNewItem: (ItemCategory) -> Unit,
    onNewTotp: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Adressen") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
        floatingActionButton = { NewItemFab(onNewItem = onNewItem, onNewTotp = onNewTotp) },
    ) { paddingValues ->
        Box(
            modifier = Modifier.fillMaxSize().padding(paddingValues).padding(32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Noch keine Adressen gespeichert. Diese Funktion folgt mit dem Adress-Autofill.")
        }
    }
}
