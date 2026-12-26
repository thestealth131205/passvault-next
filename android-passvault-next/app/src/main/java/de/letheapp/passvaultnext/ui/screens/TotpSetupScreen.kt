package de.letheapp.passvaultnext.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.crypto.SecureBytes
import de.letheapp.passvaultnext.crypto.Totp
import de.letheapp.passvaultnext.crypto.TotpFormatException
import de.letheapp.passvaultnext.ui.TotpCodeCard
import de.letheapp.passvaultnext.ui.decodeQrCodeFromImage
import de.letheapp.passvaultnext.ui.rememberTotpCode
import de.letheapp.passvaultnext.ui.ui
import kotlinx.coroutines.launch

/** Höchstzahl angezeigter Treffer in der Login-Auswahl — bei über 1000 importierten Einträgen grenzt die Suche ein. */
private const val MAX_VISIBLE_LOGINS = 30

private enum class TotpTarget { EXISTING, NEW }

/**
 * Eigener Screen „TOTP erstellen" aus dem Plus-Menü (docs/crypto-spec.md Abschnitt 19.3):
 *
 * 1. Schlüssel eintippen/einfügen oder QR-Code aus einem Bild lesen — der laufende Code erscheint
 *    sofort als Vorschau.
 * 2. Ziel wählen: einen vorhandenen Login (App oder Webseite, über alle Tresore, durchsuchbar)
 *    oder einen neuen Login anlegen (Kategorie App oder Webseite).
 *
 * Gespeichert wird wie im Editor nur der Schlüssel in Speicherform ([Totp.normalize]),
 * verschlüsselt im Feld `totpSecret` des Eintrags — nie der Code. Hat der gewählte Login schon
 * einen anderen Schlüssel, wird vor dem Ersetzen nachgefragt.
 *
 * @param logins entschlüsselte Logins (nur Apps/Webseiten) über alle Tresore, neuester zuerst.
 * @param initialSecret vorausgefüllter Schlüssel bzw. `otpauth://`-Link, z. B. aus einem von außen
 * geöffneten QR-Code-Link (siehe [de.letheapp.passvaultnext.ui.MainActivity]) — wird wie ein
 * manuell eingegebener Link behandelt (Vorschau, Anbieter/Konto-Übernahme).
 * @param onAttachToExisting schreibt den Schlüssel in den vorhandenen Eintrag `itemId`.
 * @param onCreateNew legt einen neuen Eintrag im aktiven Tresor an (inkl. Biometrie-Bestätigung, Abschnitt 16).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TotpSetupScreen(
    logins: List<Pair<String, ItemPlaintext>>,
    initialSecret: String? = null,
    vaultNameOf: (itemId: String) -> String?,
    onAttachToExisting: suspend (itemId: String, item: ItemPlaintext) -> Unit,
    onCreateNew: suspend (item: ItemPlaintext) -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    var totpSecret by remember { mutableStateOf("") }
    var totpInfo by remember { mutableStateOf("") }
    var isReadingQr by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(TotpTarget.EXISTING) }

    var searchQuery by remember { mutableStateOf("") }
    var filterCategory by remember { mutableStateOf<ItemCategory?>(null) }
    var selectedItemId by remember { mutableStateOf<String?>(null) }

    var newCategory by remember { mutableStateOf(ItemCategory.WEBSITE) }
    var newTitle by remember { mutableStateOf("") }
    var newUsername by remember { mutableStateOf("") }
    var newUrl by remember { mutableStateOf("") }

    var isSaving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf("") }
    var confirmReplaceFor by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val code = rememberTotpCode(totpSecret)
    val validationError = remember(totpSecret) {
        if (totpSecret.isBlank()) {
            null
        } else {
            try {
                SecureBytes.wipe(Totp.parse(totpSecret).secret)
                null
            } catch (e: TotpFormatException) {
                e.message
            }
        }
    }
    val linkInfo = remember(totpSecret, validationError) {
        if (validationError != null || totpSecret.isBlank()) {
            null
        } else {
            val parameters = Totp.parse(totpSecret)
            SecureBytes.wipe(parameters.secret)
            parameters.issuer to parameters.accountName
        }
    }
    val caption = linkInfo?.let { (issuer, account) -> listOfNotNull(issuer, account).joinToString(" · ").ifBlank { null } }

    /** Übernimmt Anbieter/Konto aus einem `otpauth://`-Link in leere Felder (Suche bzw. neuer Login). */
    fun prefillFromLink(issuer: String?, accountName: String?) {
        if (searchQuery.isBlank()) issuer?.let { searchQuery = it }
        if (newTitle.isBlank()) issuer?.let { newTitle = it }
        if (newUsername.isBlank()) accountName?.let { newUsername = it }
    }

    // Von außen übergebener Schlüssel (z. B. QR-Code-Scanner-App → otpauth://-Link) — wird wie
    // eine manuelle Eingabe behandelt, inkl. Vorschau und Anbieter/Konto-Übernahme.
    LaunchedEffect(initialSecret) {
        val link = initialSecret
        if (!link.isNullOrBlank()) {
            totpSecret = link
            if (Totp.isUri(link)) {
                runCatching { Totp.parse(link) }.getOrNull()?.let { parameters ->
                    SecureBytes.wipe(parameters.secret)
                    prefillFromLink(parameters.issuer, parameters.accountName)
                }
            }
        }
    }

    val pickQrImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) {
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            isReadingQr = true
            totpInfo = ""
            try {
                val text = decodeQrCodeFromImage(context, uri)
                when {
                    text == null -> totpInfo = "Im Bild wurde kein QR-Code gefunden. Tipp: QR-Code möglichst groß und vollständig im Screenshot."
                    !Totp.isUri(text) -> totpInfo = "Der QR-Code enthält keinen TOTP-Schlüssel (otpauth://totp/…)."
                    else -> {
                        val parameters = Totp.parse(text)
                        SecureBytes.wipe(parameters.secret)
                        totpSecret = text.trim()
                        prefillFromLink(parameters.issuer, parameters.accountName)
                        totpInfo = "QR-Code übernommen" + (parameters.issuer?.let { " ($it)" } ?: "") + "."
                    }
                }
            } catch (e: TotpFormatException) {
                totpInfo = e.message ?: "Der QR-Code enthält keinen gültigen TOTP-Schlüssel."
            } catch (e: Exception) {
                totpInfo = "Bild konnte nicht gelesen werden: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                isReadingQr = false
            }
        }
    }

    val filteredLogins = remember(logins, searchQuery, filterCategory) {
        val query = searchQuery.trim().lowercase()
        logins.filter { (_, item) ->
            (filterCategory == null || item.resolvedCategory == filterCategory) &&
                (
                    query.isEmpty() ||
                        item.title.lowercase().contains(query) ||
                        item.username.lowercase().contains(query) ||
                        item.url.lowercase().contains(query)
                    )
        }
    }
    val selectedItem = selectedItemId?.let { id -> logins.firstOrNull { it.first == id }?.second }

    fun save(replaceConfirmed: Boolean) {
        saveError = ""
        val storedSecret = try {
            Totp.normalize(totpSecret)
        } catch (e: TotpFormatException) {
            saveError = "TOTP-Schlüssel ungültig: ${e.message}"
            return
        }
        if (storedSecret.isEmpty()) {
            saveError = "Bitte zuerst einen TOTP-Schlüssel eingeben oder einen QR-Code lesen."
            return
        }
        when (target) {
            TotpTarget.EXISTING -> {
                val itemId = selectedItemId
                val item = selectedItem
                if (itemId == null || item == null) {
                    saveError = "Bitte einen Login auswählen."
                    return
                }
                if (!replaceConfirmed && item.totpSecret.isNotBlank() && item.totpSecret != storedSecret) {
                    confirmReplaceFor = itemId
                    return
                }
                isSaving = true
                scope.launch {
                    try {
                        onAttachToExisting(itemId, item.copy(totpSecret = storedSecret))
                        onDone()
                    } catch (e: Exception) {
                        saveError = e.message ?: "Speichern fehlgeschlagen."
                    } finally {
                        isSaving = false
                    }
                }
            }
            TotpTarget.NEW -> {
                if (newTitle.isBlank()) {
                    saveError = "Bitte einen Titel für den neuen Login eingeben."
                    return
                }
                isSaving = true
                scope.launch {
                    try {
                        onCreateNew(
                            ItemPlaintext(
                                category = newCategory.wireValue,
                                title = newTitle.trim(),
                                username = newUsername.trim(),
                                password = "",
                                url = newUrl.trim(),
                                notes = "",
                                totpSecret = storedSecret,
                            ),
                        )
                        onDone()
                    } catch (e: Exception) {
                        saveError = e.message ?: "Speichern fehlgeschlagen."
                    } finally {
                        isSaving = false
                    }
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("TOTP erstellen") },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Zurück")
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(text = "1. Schlüssel", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = totpSecret,
                onValueChange = {
                    totpSecret = it
                    totpInfo = ""
                    if (Totp.isUri(it)) {
                        runCatching { Totp.parse(it) }.getOrNull()?.let { parameters ->
                            SecureBytes.wipe(parameters.secret)
                            prefillFromLink(parameters.issuer, parameters.accountName)
                        }
                    }
                },
                label = { Text("TOTP-Schlüssel") },
                placeholder = { Text("z. B. JBSW Y3DP EHPK 3PXP") },
                supportingText = {
                    Text(validationError ?: "Schlüssel von der Webseite („manuell eingeben“) oder otpauth://-Link")
                },
                isError = validationError != null,
                singleLine = true,
                // Passwort-Tastatur: keine Wortvorschläge, die Tastatur lernt den Schlüssel nicht.
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { pickQrImageLauncher.launch("image/*") }, enabled = !isReadingQr) {
                    Text(if (isReadingQr) "Lese QR-Code …" else "QR-Code aus Bild lesen")
                }
                if (isReadingQr) {
                    CircularProgressIndicator(modifier = Modifier.padding(start = 12.dp))
                }
            }
            if (totpInfo.isNotBlank()) {
                Text(text = totpInfo, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
            if (code != null) {
                TotpCodeCard(code = code, caption = caption, modifier = Modifier.padding(top = 8.dp))
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 20.dp))

            Text(text = "2. Für welche App oder Webseite?", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                FilterChip(
                    selected = target == TotpTarget.EXISTING,
                    onClick = { target = TotpTarget.EXISTING },
                    label = { Text("Vorhandener Login") },
                )
                FilterChip(
                    selected = target == TotpTarget.NEW,
                    onClick = { target = TotpTarget.NEW },
                    label = { Text("Neuer Login") },
                )
            }

            when (target) {
                TotpTarget.EXISTING -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        FilterChip(
                            selected = filterCategory == null,
                            onClick = { filterCategory = null },
                            label = { Text("Alle") },
                        )
                        for (category in listOf(ItemCategory.APP, ItemCategory.WEBSITE)) {
                            FilterChip(
                                selected = filterCategory == category,
                                onClick = { filterCategory = category },
                                label = { Text(category.label) },
                                leadingIcon = { Icon(category.ui.icon, contentDescription = null) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Suchen (Titel, Benutzername, URL)") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )

                    // Ausgewählter Login bleibt sichtbar, auch wenn die Suche ihn gerade ausblendet.
                    if (selectedItem != null && filteredLogins.none { it.first == selectedItemId }) {
                        LoginChoiceRow(
                            item = selectedItem,
                            vaultName = vaultNameOf(selectedItemId!!),
                            selected = true,
                            onSelect = {},
                        )
                    }
                    if (filteredLogins.isEmpty()) {
                        Text(
                            text = if (logins.isEmpty()) {
                                "Noch keine Apps oder Webseiten gespeichert — lege oben einen neuen Login an."
                            } else {
                                "Kein passender Login gefunden. Suche ändern oder „Neuer Login“ wählen."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    } else {
                        for ((itemId, item) in filteredLogins.take(MAX_VISIBLE_LOGINS)) {
                            LoginChoiceRow(
                                item = item,
                                vaultName = vaultNameOf(itemId),
                                selected = itemId == selectedItemId,
                                onSelect = { selectedItemId = itemId },
                            )
                        }
                        if (filteredLogins.size > MAX_VISIBLE_LOGINS) {
                            Text(
                                text = "${filteredLogins.size - MAX_VISIBLE_LOGINS} weitere Treffer — Suche verfeinern.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }
                TotpTarget.NEW -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        for (category in listOf(ItemCategory.APP, ItemCategory.WEBSITE)) {
                            FilterChip(
                                selected = newCategory == category,
                                onClick = { newCategory = category },
                                label = { Text(category.singular) },
                                leadingIcon = { Icon(category.ui.icon, contentDescription = null) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = newTitle,
                        onValueChange = { newTitle = it },
                        label = { Text("Titel") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    OutlinedTextField(
                        value = newUsername,
                        onValueChange = { newUsername = it },
                        label = { Text(newCategory.ui.usernameLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    OutlinedTextField(
                        value = newUrl,
                        onValueChange = { newUrl = it },
                        label = { Text(newCategory.ui.urlLabel) },
                        placeholder = { Text(newCategory.ui.urlPlaceholder) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    Text(
                        text = "Ein Passwort kannst du später im Eintrag ergänzen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            if (saveError.isNotBlank()) {
                Text(
                    text = saveError,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }

            Button(
                onClick = { save(replaceConfirmed = false) },
                enabled = !isSaving && totpSecret.isNotBlank() && validationError == null &&
                    (if (target == TotpTarget.EXISTING) selectedItem != null else newTitle.isNotBlank()),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) {
                Text(if (isSaving) "Speichere …" else "TOTP speichern")
            }
        }
    }

    confirmReplaceFor?.let { itemId ->
        val title = logins.firstOrNull { it.first == itemId }?.second?.title.orEmpty()
        AlertDialog(
            onDismissRequest = { confirmReplaceFor = null },
            title = { Text("Schlüssel ersetzen?") },
            text = {
                Text("„$title“ hat bereits einen anderen TOTP-Schlüssel. Wird er ersetzt, erzeugt PassVault für diesen Login nur noch Codes mit dem neuen Schlüssel.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmReplaceFor = null
                    save(replaceConfirmed = true)
                }) { Text("Ersetzen") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReplaceFor = null }) { Text("Abbrechen") }
            },
        )
    }
}

/** Eine auswählbare Zeile der Login-Liste: Kategorie-Icon, Titel, Benutzername, URL/Tresor, Hinweis auf vorhandenen Schlüssel. */
@Composable
private fun LoginChoiceRow(
    item: ItemPlaintext,
    vaultName: String?,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Card(
        colors = if (selected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.cardColors()
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clickable(onClick = onSelect),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(8.dp)) {
            RadioButton(selected = selected, onClick = onSelect)
            Icon(item.resolvedCategory.ui.icon, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title.ifBlank { "(ohne Titel)" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.username.isNotBlank()) {
                    Text(
                        text = item.username,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val details = listOfNotNull(item.url.ifBlank { null }, vaultName).joinToString(" · ")
                if (details.isNotBlank()) {
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.totpSecret.isNotBlank()) {
                    Text(
                        text = "Hat bereits einen TOTP-Schlüssel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
    }
}
