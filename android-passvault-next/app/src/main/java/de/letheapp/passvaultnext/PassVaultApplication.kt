package de.letheapp.passvaultnext

import android.app.Application
import de.letheapp.passvaultnext.api.ApiClient
import de.letheapp.passvaultnext.api.PassVaultApi
import de.letheapp.passvaultnext.data.CredentialsStore
import de.letheapp.passvaultnext.data.PasskeyRepository
import de.letheapp.passvaultnext.data.SessionManager
import de.letheapp.passvaultnext.data.SessionPersistence
import de.letheapp.passvaultnext.data.VaultRepository
import de.letheapp.passvaultnext.importer.ImportQueueScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Hält die Anwendungsweit geteilten Komponenten (Credentials-Speicher, API-Client,
 * Sitzungs-/Tresor-Zustand). Bewusst ohne DI-Framework (Hilt/Dagger) — der Komponentengraph ist
 * klein und linear (Credentials → API-Client → Session → Vault), ein manueller Container bleibt
 * hier übersichtlicher. [connect] wird einmalig aufgerufen, sobald Server-URL und
 * Nextcloud-Zugangsdaten bekannt sind (siehe `ui/screens/ServerSetupScreen.kt`); [PassVaultAutofillService]
 * und [PassVaultCredentialProviderService] greifen auf dieselbe Instanz zu, damit sie denselben
 * entschlüsselten Tresor-Zustand sehen wie die UI, ohne eigene Netzwerk-/Krypto-Logik zu duplizieren.
 *
 * Dauerhafte Entsperrung (docs/crypto-spec.md Abschnitt 16): Startet Android den Prozess neu —
 * etwa weil der Autofill-Dienst nach längerer Pause wieder gebunden wird —, stellt [connect] die
 * Sitzung samt letztem Tresor-Stand synchron aus [SessionPersistence] wieder her, bevor der Dienst
 * seine erste Anfrage beantwortet. Ein dauerhaft laufender Vordergrunddienst ist dafür nicht nötig:
 * Android bindet Autofill- und Credential-Provider-Dienst bei Bedarf selbst.
 */
class PassVaultApplication : Application() {
    lateinit var credentialsStore: CredentialsStore
        private set

    var api: PassVaultApi? = null
        private set
    var sessionManager: SessionManager? = null
        private set
    var vaultRepository: VaultRepository? = null
        private set
    var passkeyRepository: PasskeyRepository? = null
        private set

    lateinit var sessionPersistence: SessionPersistence
        private set

    /** Prozessweiter Scope für Hintergrund-Abgleiche, unabhängig von Activity-Lebenszyklen. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var refreshJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        Thread.setDefaultUncaughtExceptionHandler(
            CrashHandler(this, Thread.getDefaultUncaughtExceptionHandler()),
        )
        credentialsStore = CredentialsStore(this)
        sessionPersistence = SessionPersistence(this)

        val saved = credentialsStore.load()
        if (saved != null) {
            connect(saved.serverBaseUrl, saved.username, saved.appPassword)
        }
    }

    /** Baut API-Client, [SessionManager] und [VaultRepository] gegen die übergebene Server-Instanz neu auf. */
    fun connect(serverBaseUrl: String, username: String, appPassword: String) {
        val newApi = ApiClient.create(serverBaseUrl, username, appPassword)
        val newSession = SessionManager(newApi, sessionPersistence)
        val newVaultRepository = VaultRepository(newApi, newSession, sessionPersistence)
        api = newApi
        sessionManager = newSession
        vaultRepository = newVaultRepository
        passkeyRepository = PasskeyRepository(this, newApi)

        if (newSession.restorePersisted(username)) {
            newVaultRepository.restoreFromCache()
            refreshInBackground()
        }
    }

    /**
     * Gleicht Tresore/Einträge aller Tresore, Passkeys und die Import-Warteschlange im Hintergrund
     * mit dem Server ab. Fehler (z. B. offline) werden geschluckt — der zuletzt bekannte Stand
     * bleibt dann für Autofill verfügbar.
     */
    fun refreshInBackground() {
        val session = sessionManager ?: return
        val vaults = vaultRepository ?: return
        val passkeys = passkeyRepository
        if (refreshJob?.isActive == true) return
        refreshJob = appScope.launch {
            if (session.state.value.isUnlocked) {
                runCatching { vaults.refreshAllVaults() }
                ImportQueueScheduler.enqueue(this@PassVaultApplication)
            }
            runCatching { passkeys?.sync() }
        }
    }

    /** Sperrt den Tresor vollständig (RAM + dauerhaft gespeicherte Sitzung). */
    fun lockVault() {
        sessionManager?.lock()
        vaultRepository?.clear()
    }

    /** Trennt die Verbindung vollständig — z. B. wenn der Nutzer in den Einstellungen den Server wechselt. */
    fun disconnect() {
        sessionManager?.lock()
        sessionPersistence.clear()
        api = null
        sessionManager = null
        vaultRepository = null
        passkeyRepository = null
        credentialsStore.clear()
    }

    companion object {
        fun from(context: android.content.Context): PassVaultApplication =
            context.applicationContext as PassVaultApplication
    }
}
