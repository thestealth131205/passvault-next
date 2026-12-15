package de.letheapp.passvaultnext.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * Übersichtsseite zwischen Entsperren und der eigentlichen Eintragsliste: zeigt pro Kategorie
 * (Logindaten, Adressen) nur die Anzahl gespeicherter Einträge an. "Adressen" ist die Vorbereitung
 * für das künftige Adress-Autofill (Abschnitt 5 Baufortschritt) — die Liste existiert bereits als
 * eigener Screen, aber ohne Datenmodell/Backend dahinter, daher ist die Zahl hier immer 0.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    loginCount: Int,
    addressCount: Int,
    onOpenLogins: () -> Unit,
    onOpenAddresses: () -> Unit,
    onLock: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PassVault Next") },
                actions = {
                    IconButton(onClick = onLock) {
                        Icon(Icons.Filled.Lock, contentDescription = "Sperren")
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(modifier = Modifier.fillMaxSize().padding(paddingValues).padding(16.dp)) {
            OverviewCategoryRow(
                label = "Logindaten",
                count = loginCount,
                onClick = onOpenLogins,
            )
            OverviewCategoryRow(
                label = "Adressen",
                count = addressCount,
                onClick = onOpenAddresses,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun OverviewCategoryRow(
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
            Column(modifier = Modifier.weight(1f)) {
                Text(text = label, style = MaterialTheme.typography.titleMedium)
                Text(text = "$count Einträge", style = MaterialTheme.typography.bodyMedium)
            }
            Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}
