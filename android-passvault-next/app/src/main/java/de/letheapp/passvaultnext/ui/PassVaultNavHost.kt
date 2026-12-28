package de.letheapp.passvaultnext.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.fragment.app.FragmentActivity
import androidx.navigation.compose.NavHost
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.flow.MutableStateFlow
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.data.BiometricConfirmation
import de.letheapp.passvaultnext.data.BiometricUnlockManager
import de.letheapp.passvaultnext.data.CredentialsStore
import de.letheapp.passvaultnext.data.ExportFileWriter
import de.letheapp.passvaultnext.data.PasskeyRepository
import de.letheapp.passvaultnext.data.SessionState
import de.letheapp.passvaultnext.data.SessionStatus
import de.letheapp.passvaultnext.data.local.PassVaultLocalDatabase
import de.letheapp.passvaultnext.importer.ImportQueueDrainer
import de.letheapp.passvaultnext.items.DuplicateEntry
import de.letheapp.passvaultnext.items.DuplicateFinder
import de.letheapp.passvaultnext.ui.screens.AddressListScreen
import de.letheapp.passvaultnext.ui.screens.ChangePasswordScreen
import de.letheapp.passvaultnext.ui.screens.DuplicatesScreen
import de.letheapp.passvaultnext.ui.screens.ErrorScreen
import de.letheapp.passvaultnext.ui.screens.ExportScreen
import de.letheapp.passvaultnext.ui.screens.ImportScreen
import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.ui.screens.ItemEditorScreen
import de.letheapp.passvaultnext.ui.screens.OverviewScreen
import de.letheapp.passvaultnext.ui.screens.RegisterScreen
import de.letheapp.passvaultnext.ui.screens.ServerSetupScreen
import de.letheapp.passvaultnext.ui.screens.SyncScreen
import de.letheapp.passvaultnext.ui.screens.TotpCodesScreen
import de.letheapp.passvaultnext.ui.screens.TotpSetupScreen
import de.letheapp.passvaultnext.ui.screens.UnlockScreen
import de.letheapp.passvaultnext.ui.screens.VaultListScreen

private const val ROUTE_SERVER_SETUP = "server_setup"
private const val ROUTE_REGISTER = "register"
private const val ROUTE_UNLOCK = "unlock"
private const val ROUTE_OVERVIEW = "overview"
private const val ROUTE_ADDRESS_LIST = "address_list"
private const val ROUTE_TOTP_CODES = "totp_codes_list"
private const val ROUTE_VAULT_LIST = "vault_list?category={category}"
private const val ROUTE_CHANGE_PASSWORD = "change_password"
private const val ROUTE_ITEM_EDITOR = "item_editor/{itemId}?category={category}"
private const val ROUTE_IMPORT = "import"
private const val ROUTE_EXPORT = "export"
private const val ROUTE_SYNC = "sync"
private const val ROUTE_DUPLICATES = "duplicates"
private const val ROUTE_TOTP_SETUP_BASE = "totp_setup"
private const val ROUTE_TOTP_SETUP = "$ROUTE_TOTP_SETUP_BASE?secret={secret}"
private const val NEW_ITEM_MARKER = "__new__"

/**
 * Zentraler Navigationsgraph. Der Einstiegspunkt hängt davon ab, ob bereits Nextcloud-Zugangsdaten
 * hinterlegt sind ([PassVaultApplication.sessionManager] ist dann nicht-null) und, falls ja, vom
 * [SessionStatus] (needs-registration/locked/unlocked, Abschnitt 4/5).
 *
 * @param pendingTotpLink ein von außen per `otpauth://`-Link übergebener, noch nicht übernommener
 * TOTP-Schlüssel (siehe [MainActivity]/[AndroidManifest.xml]) — wird konsumiert, sobald der Tresor
 * entsperrt ist, und öffnet dann direkt „TOTP erstellen" mit vorausgefülltem Schlüssel.
 */
@Composable
fun PassVaultNavHost(
    app: PassVaultApplication,
    pendingTotpLink: String? = null,
    onConsumePendingTotpLink: () -> Unit = {},
) {
    val navController = rememberNavController()
    var connected by remember { mutableStateOf(app.sessionManager != null) }

    // Nicht `app.sessionManager?.state?.collectAsState()`: ein bedingter Compose-Aufruf hinter `?.`
    // wäre nur so lange unproblematisch, wie sessionManager nie von null auf nicht-null wechselt —
    // das tut er aber beim ersten Verbinden. Stattdessen wie bei `passkeyRepository` unten: immer
    // einen echten StateFlow beobachten, nötigenfalls einen leeren Platzhalter.
    val emptySessionState = remember { MutableStateFlow(SessionState()) }
    val sessionStatus = (app.sessionManager?.state ?: emptySessionState).collectAsState().value.status
    LaunchedEffect(pendingTotpLink, sessionStatus) {
        if (pendingTotpLink != null && sessionStatus == SessionStatus.UNLOCKED) {
            onConsumePendingTotpLink()
            navController.navigate("$ROUTE_TOTP_SETUP_BASE?secret=${Uri.encode(pendingTotpLink)}")
        }
    }

    NavHost(navController = navController, startDestination = if (connected) ROUTE_UNLOCK else ROUTE_SERVER_SETUP) {
        composable(ROUTE_SERVER_SETUP) {
            ServerSetupScreen { serverUrl, username, appPassword ->
                try {
                    app.connect(serverUrl, username, appPassword)
                    app.sessionManager!!.init(username)
                    when (app.sessionManager!!.state.value.status) {
                        SessionStatus.NEEDS_REGISTRATION -> {
                            app.credentialsStore.save(CredentialsStore.ServerCredentials(serverUrl, username, appPassword))
                            connected = true
                            navController.navigate(ROUTE_REGISTER) { popUpTo(ROUTE_SERVER_SETUP) { inclusive = true } }
                        }
                        SessionStatus.LOCKED -> {
                            app.credentialsStore.save(CredentialsStore.ServerCredentials(serverUrl, username, appPassword))
                            connected = true
                            navController.navigate(ROUTE_UNLOCK) { popUpTo(ROUTE_SERVER_SETUP) { inclusive = true } }
                        }
                        SessionStatus.UNLOCKED -> {
                            app.credentialsStore.save(CredentialsStore.ServerCredentials(serverUrl, username, appPassword))
                            connected = true
                            navController.navigate(ROUTE_OVERVIEW) { popUpTo(ROUTE_SERVER_SETUP) { inclusive = true } }
                        }
                        else -> {
                            val message = app.sessionManager!!.state.value.errorMessage
                            app.disconnect()
                            return@ServerSetupScreen Result.failure(IllegalStateException(message.ifBlank { "Verbindung fehlgeschlagen." }))
                        }
                    }
                    Result.success(Unit)
                } catch (e: Exception) {
                    app.disconnect()
                    Result.failure(e)
                }
            }
        }

        composable(ROUTE_REGISTER) {
            RegisterScreen { password ->
                try {
                    app.sessionManager!!.registerAccount(password)
                    navController.navigate(ROUTE_OVERVIEW) { popUpTo(ROUTE_REGISTER) { inclusive = true } }
                    Result.success(Unit)
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
        }

        composable(ROUTE_UNLOCK) {
            // Wird beim manuellen/biometrischen Entsperren gesetzt: Dann navigiert UnlockScreen selbst
            // weiter (ggf. erst nach dem „Zugangsdaten speichern?"-Dialog), statt dass die
            // UNLOCKED-Weiterleitung unten den Bildschirm sofort verlässt.
            var unlockingHere by remember { mutableStateOf(false) }
            val session = app.sessionManager
            if (session == null) {
                LaunchedEffect(Unit) { navController.navigate(ROUTE_SERVER_SETUP) { popUpTo(0) } }
                return@composable
            }
            val sessionState by session.state.collectAsState()
            if (sessionState.status == SessionStatus.LOADING) {
                LaunchedEffect(Unit) {
                    val username = app.credentialsStore.load()?.username ?: sessionState.userId
                    session.init(username)
                }
                return@composable
            }
            if (sessionState.status == SessionStatus.NEEDS_REGISTRATION) {
                LaunchedEffect(Unit) {
                    navController.navigate(ROUTE_REGISTER) { popUpTo(ROUTE_UNLOCK) { inclusive = true } }
                }
                return@composable
            }
            if (sessionState.status == SessionStatus.UNLOCKED && !unlockingHere) {
                // Dauerhaft entsperrte Sitzung (Abschnitt 16) wurde beim Prozessstart wiederhergestellt.
                LaunchedEffect(Unit) {
                    navController.navigate(ROUTE_OVERVIEW) { popUpTo(ROUTE_UNLOCK) { inclusive = true } }
                }
                return@composable
            }
            if (sessionState.status == SessionStatus.ERROR) {
                ErrorScreen(message = sessionState.errorMessage) {
                    app.disconnect()
                    connected = false
                    navController.navigate(ROUTE_SERVER_SETUP) { popUpTo(0) }
                }
                return@composable
            }
            val activity = LocalContext.current as FragmentActivity
            val biometricManager = remember { BiometricUnlockManager(activity) }
            UnlockScreen(
                activity = activity,
                biometricManager = biometricManager,
                onUnlock = { password ->
                    unlockingHere = true
                    try {
                        session.unlock(password)
                        Result.success(Unit)
                    } catch (e: Exception) {
                        unlockingHere = false
                        Result.failure(e)
                    }
                },
                onUnlocked = {
                    app.refreshInBackground()
                    navController.navigate(ROUTE_OVERVIEW) { popUpTo(ROUTE_UNLOCK) { inclusive = true } }
                },
            )
        }

        composable(ROUTE_OVERVIEW) {
            val session = app.sessionManager
            val vaultRepository = app.vaultRepository
            if (session == null || vaultRepository == null) {
                LaunchedEffect(Unit) { navController.navigate(ROUTE_SERVER_SETUP) { popUpTo(0) } }
                return@composable
            }

            val vaultState by vaultRepository.state.collectAsState()
            LaunchedEffect(Unit) {
                runCatching { vaultRepository.loadVaults() }
                app.refreshInBackground()
            }

            val emptyPasskeyState = remember { MutableStateFlow(PasskeyRepository.PasskeyRepositoryState()) }
            val passkeyState by (app.passkeyRepository?.state ?: emptyPasskeyState).collectAsState()
            val passkeyCount = passkeyState.credentials.size
            val categoryCounts = remember(vaultState.activeItems, passkeyCount) {
                val counts = vaultState.activeItems.groupingBy { it.second.resolvedCategory }.eachCount().toMutableMap()
                // Echte WebAuthn-Passkeys (Abschnitt 12) zählen in der Kategorie „Passkeys" mit.
                counts[ItemCategory.PASSKEY] = (counts[ItemCategory.PASSKEY] ?: 0) + passkeyCount
                counts.toMap()
            }
            OverviewScreen(
                vaultName = vaultState.activeVaultId?.let { vaultState.displayName(it) },
                totalCount = vaultState.activeItems.size + passkeyCount,
                categoryCounts = categoryCounts,
                addressCount = 0,
                totpCount = vaultState.allItemsNewestFirst.count { it.second.totpSecret.isNotBlank() },
                onOpenAll = { navController.navigate("vault_list") },
                onOpenCategory = { category -> navController.navigate("vault_list?category=${category.wireValue}") },
                onOpenAddresses = { navController.navigate(ROUTE_ADDRESS_LIST) },
                onOpenTotpCodes = { navController.navigate(ROUTE_TOTP_CODES) },
                onNewItem = { category -> navController.navigate(newItemRoute(category)) },
                onNewTotp = { navController.navigate(ROUTE_TOTP_SETUP_BASE) },
                onLock = {
                    app.lockVault()
                    navController.navigate(ROUTE_UNLOCK) { popUpTo(0) }
                },
            )
        }

        composable(ROUTE_ADDRESS_LIST) {
            AddressListScreen(
                onBack = { navController.popBackStack() },
                onNewItem = { category -> navController.navigate(newItemRoute(category)) },
                onNewTotp = { navController.navigate(ROUTE_TOTP_SETUP_BASE) },
            )
        }

        composable(ROUTE_TOTP_CODES) {
            val vaultRepository = app.vaultRepository ?: return@composable
            val vaultState by vaultRepository.state.collectAsState()
            // Tresorübergreifend, wie die Passkey-Liste — ein Zwei-Faktor-Code kann in jedem Tresor liegen.
            val totpItems = remember(vaultState) {
                vaultState.allItemsNewestFirst.filter { it.second.totpSecret.isNotBlank() }
            }
            TotpCodesScreen(
                totpItems = totpItems,
                vaultNameOf = { itemId -> vaultState.vaultIdOf(itemId)?.let { vaultState.displayName(it) } },
                onBack = { navController.popBackStack() },
            )
        }

        composable(
            ROUTE_VAULT_LIST,
            arguments = listOf(
                navArgument("category") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) { backStackEntry ->
            val initialCategory = ItemCategory.fromWireValue(backStackEntry.arguments?.getString("category"))
            val session = app.sessionManager
            val vaultRepository = app.vaultRepository
            if (session == null || vaultRepository == null) {
                LaunchedEffect(Unit) { navController.navigate(ROUTE_SERVER_SETUP) { popUpTo(0) } }
                return@composable
            }

            val vaultState by vaultRepository.state.collectAsState()
            val passkeyRepository = app.passkeyRepository
            val emptyPasskeyState = remember { MutableStateFlow(PasskeyRepository.PasskeyRepositoryState()) }
            val passkeyState by (passkeyRepository?.state ?: emptyPasskeyState).collectAsState()
            LaunchedEffect(Unit) {
                runCatching { vaultRepository.loadVaults() }
                passkeyRepository?.refresh()
            }

            VaultListScreen(
                vaults = vaultState.vaults,
                activeVaultId = vaultState.activeVaultId,
                vaultDisplayName = { vaultId -> vaultState.displayName(vaultId) },
                items = vaultState.activeItems,
                loading = vaultState.loading,
                onSelectVault = { vaultId -> vaultRepository.selectVault(vaultId) },
                onCreateVault = { name -> vaultRepository.createVault(name) },
                onRenameVault = { vaultId, name -> vaultRepository.renameVault(vaultId, name) },
                onOpenItem = { itemId -> navController.navigate("item_editor/$itemId") },
                onNewItem = { category -> navController.navigate(newItemRoute(category)) },
                onNewTotp = { navController.navigate(ROUTE_TOTP_SETUP_BASE) },
                onDeleteItem = { itemId -> vaultRepository.deleteItem(itemId) },
                onLock = {
                    app.lockVault()
                    navController.navigate(ROUTE_UNLOCK) { popUpTo(0) }
                },
                onOpenChangePassword = { navController.navigate(ROUTE_CHANGE_PASSWORD) },
                onOpenImport = { navController.navigate(ROUTE_IMPORT) },
                onOpenExport = { navController.navigate(ROUTE_EXPORT) },
                onOpenSync = { navController.navigate(ROUTE_SYNC) },
                onOpenDuplicates = { navController.navigate(ROUTE_DUPLICATES) },
                passkeys = passkeyState.credentials,
                onDeletePasskey = { credentialId ->
                    passkeyRepository?.deleteCredential(credentialId)
                        ?: throw IllegalStateException("PassVault Next ist nicht mit einem Server verbunden.")
                },
                initialCategory = initialCategory,
            )
        }

        composable(
            ROUTE_TOTP_SETUP,
            arguments = listOf(
                navArgument("secret") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) { backStackEntry ->
            val initialSecret = backStackEntry.arguments?.getString("secret")
            val vaultRepository = app.vaultRepository ?: return@composable
            val vaultState by vaultRepository.state.collectAsState()
            val activity = LocalContext.current as FragmentActivity
            val logins = remember(vaultState) {
                vaultState.allItemsNewestFirst.filter { it.second.resolvedCategory.isAutofillCandidate }
            }
            TotpSetupScreen(
                logins = logins,
                initialSecret = initialSecret,
                vaultNameOf = { itemId -> vaultState.vaultIdOf(itemId)?.let { vaultState.displayName(it) } },
                onAttachToExisting = { itemId, item -> vaultRepository.updateItem(itemId, item) },
                onCreateNew = { item ->
                    // Neue Daten hochladen verlangt immer eine Biometrie-Bestätigung (Abschnitt 16).
                    BiometricConfirmation.require(activity, "Neuen Eintrag speichern", item.title)
                    vaultRepository.createItem(item)
                },
                onDone = { navController.popBackStack() },
                onCancel = { navController.popBackStack() },
            )
        }

        composable(ROUTE_IMPORT) {
            val vaultRepository = app.vaultRepository ?: return@composable
            val vaultState by vaultRepository.state.collectAsState()
            val vaultId = vaultState.activeVaultId ?: return@composable
            ImportScreen(
                vaultId = vaultId,
                onFinished = { navController.popBackStack() },
                onCancel = { navController.popBackStack() },
            )
        }

        composable(ROUTE_EXPORT) {
            val vaultRepository = app.vaultRepository ?: return@composable
            val context = LocalContext.current
            ExportScreen(
                onExport = { vaultRepository.exportAllItemsAsCsv() },
                onWriteFile = { csv -> ExportFileWriter.writeExportCsv(context, csv) },
                onCancel = { navController.popBackStack() },
            )
        }

        composable(ROUTE_SYNC) {
            val vaultRepository = app.vaultRepository
            val session = app.sessionManager
            if (session == null || vaultRepository == null) {
                LaunchedEffect(Unit) { navController.navigate(ROUTE_SERVER_SETUP) { popUpTo(0) } }
                return@composable
            }
            val context = LocalContext.current
            val pendingPushCount by remember {
                PassVaultLocalDatabase.getInstance(context).pendingImportItemDao().observeTotalPendingCount()
            }.collectAsState(initial = 0)

            SyncScreen(
                pendingPushCount = pendingPushCount,
                onBack = { navController.popBackStack() },
                onPull = {
                    vaultRepository.refreshAllVaults()
                    app.passkeyRepository?.sync()
                },
                onPush = { ImportQueueDrainer.drain(context, vaultRepository, session) },
            )
        }

        composable(ROUTE_DUPLICATES) {
            val vaultRepository = app.vaultRepository ?: return@composable
            var loading by remember { mutableStateOf(true) }
            val vaultState by vaultRepository.state.collectAsState()
            LaunchedEffect(Unit) {
                runCatching { vaultRepository.refreshAllVaults() }
                loading = false
            }
            val groups = remember(vaultState) {
                val entries = vaultState.decryptedItems.map { (itemId, item) ->
                    DuplicateEntry(
                        itemId = itemId,
                        vaultId = vaultState.vaultIdOf(itemId) ?: "",
                        item = item,
                        timestamps = vaultState.timestampsOf(itemId),
                    )
                }
                DuplicateFinder.findDuplicateGroups(entries)
            }

            DuplicatesScreen(
                loading = loading,
                groups = groups,
                vaultDisplayName = { vaultId -> vaultState.displayName(vaultId) },
                onBack = { navController.popBackStack() },
                onDeleteItems = { ids -> for (id in ids) vaultRepository.deleteItem(id) },
            )
        }

        composable(ROUTE_CHANGE_PASSWORD) {
            val session = app.sessionManager ?: return@composable
            ChangePasswordScreen(
                onChangePassword = { old, new ->
                    try {
                        session.changePassword(old, new)
                        Result.success(Unit)
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                },
                onCancel = { navController.popBackStack() },
            )
        }

        composable(
            ROUTE_ITEM_EDITOR,
            arguments = listOf(
                navArgument("itemId") { type = NavType.StringType },
                navArgument("category") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) { backStackEntry ->
            val itemId = backStackEntry.arguments?.getString("itemId")
            val initialCategory = ItemCategory.fromWireValue(backStackEntry.arguments?.getString("category"))
            val session = app.sessionManager ?: return@composable
            val vaultRepository = app.vaultRepository ?: return@composable
            val sessionState by session.state.collectAsState()
            val vaultState by vaultRepository.state.collectAsState()
            val isNewItem = itemId == null || itemId == NEW_ITEM_MARKER
            val existingItem = if (isNewItem) null else vaultState.decryptedItems[itemId]
            val existingItemId = if (isNewItem) null else itemId
            val activity = LocalContext.current as FragmentActivity
            val biometricManager = remember { BiometricUnlockManager(activity) }

            ItemEditorScreen(
                existingItemId = existingItemId,
                existingItem = existingItem,
                timestamps = if (existingItem != null && existingItemId != null) vaultState.timestampsOf(existingItemId) else null,
                initialCategory = initialCategory,
                attachments = existingItemId?.let { vaultState.attachmentsByItem[it] } ?: emptyList(),
                revealUnlocked = sessionState.revealUnlocked,
                biometricRevealAvailable = BiometricConfirmation.isAvailable(activity) || biometricManager.isEnabled(),
                onVerifyMasterPasswordForReveal = { password ->
                    try {
                        session.unlock(password)
                        session.unlockReveal()
                        Result.success(Unit)
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                },
                onRequestBiometricReveal = { onResult ->
                    if (BiometricConfirmation.isAvailable(activity)) {
                        // Reine Anzeige-Freigabe (kein Schlüsselmaterial nötig) — Biometrie-Bestätigung genügt.
                        BiometricConfirmation.confirm(activity, "Passwörter anzeigen", null) { result ->
                            onResult(result.map { session.unlockReveal() })
                        }
                    } else {
                        biometricManager.authenticate(activity) { result ->
                            result.onSuccess { password -> de.letheapp.passvaultnext.crypto.SecureBytes.wipe(password) }
                            onResult(result.map { session.unlockReveal() })
                        }
                    }
                },
                onSave = { item ->
                    if (existingItem == null || itemId == null || itemId == NEW_ITEM_MARKER) {
                        // Neue Daten hochladen verlangt immer eine Biometrie-Bestätigung (Abschnitt 16).
                        BiometricConfirmation.require(activity, "Neuen Eintrag speichern", item.title)
                        vaultRepository.createItem(item)
                    } else {
                        vaultRepository.updateItem(itemId, item)
                    }
                    navController.popBackStack()
                },
                onCancel = { navController.popBackStack() },
                onLoadAttachments = { vaultRepository.listAttachments(existingItemId!!) },
                onUploadAttachment = { fileName, mimeType, bytes ->
                    vaultRepository.uploadAttachment(existingItemId!!, fileName, mimeType, bytes)
                },
                onDownloadAttachment = { attachmentId ->
                    vaultRepository.downloadAttachment(attachmentId, existingItemId!!)
                },
                onDeleteAttachment = { attachmentId ->
                    vaultRepository.deleteAttachment(attachmentId, existingItemId!!)
                },
            )
        }
    }
}

private fun newItemRoute(category: ItemCategory): String = "item_editor/$NEW_ITEM_MARKER?category=${category.wireValue}"
