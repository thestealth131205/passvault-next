package de.letheapp.passvaultnext

import android.app.Application
import de.letheapp.passvaultnext.api.ApiClient
import de.letheapp.passvaultnext.api.PassVaultApi
import de.letheapp.passvaultnext.data.CredentialsStore
import de.letheapp.passvaultnext.data.PasskeyRepository
import de.letheapp.passvaultnext.data.SessionManager
import de.letheapp.passvaultnext.data.VaultRepository

/**
 * Hält die Anwendungsweit geteilten Komponenten (Credentials-Speicher, API-Client,
 * Sitzungs-/Tresor-Zustand). Bewusst ohne DI-Framework (Hilt/Dagger) — der Komponentengraph ist
 * klein und linear (Credentials → API-Client → Session → Vault), ein manueller Container bleibt
 * hier übersichtlicher. [connect] wird einmalig aufgerufen, sobald Server-URL und
 * Nextcloud-Zugangsdaten bekannt sind (siehe `ui/screens/ServerSetupScreen.kt`); [PassVaultAutofillService]
 * und [PassVaultCredentialProviderService] greifen auf dieselbe Instanz zu, damit sie denselben
 * entschlüsselten Tresor-Zustand sehen wie die UI, ohne eigene Netzwerk-/Krypto-Logik zu duplizieren.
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

    override fun onCreate() {
        super.onCreate()
        Thread.setDefaultUncaughtExceptionHandler(
            CrashHandler(this, Thread.getDefaultUncaughtExceptionHandler()),
        )
        credentialsStore = CredentialsStore(this)

        val saved = credentialsStore.load()
        if (saved != null) {
            connect(saved.serverBaseUrl, saved.username, saved.appPassword)
        }
    }

    /** Baut API-Client, [SessionManager] und [VaultRepository] gegen die übergebene Server-Instanz neu auf. */
    fun connect(serverBaseUrl: String, username: String, appPassword: String) {
        val newApi = ApiClient.create(serverBaseUrl, username, appPassword)
        val newSession = SessionManager(newApi)
        api = newApi
        sessionManager = newSession
        vaultRepository = VaultRepository(newApi, newSession)
        passkeyRepository = PasskeyRepository(this, newApi)
    }

    /** Trennt die Verbindung vollständig — z. B. wenn der Nutzer in den Einstellungen den Server wechselt. */
    fun disconnect() {
        sessionManager?.lock()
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
