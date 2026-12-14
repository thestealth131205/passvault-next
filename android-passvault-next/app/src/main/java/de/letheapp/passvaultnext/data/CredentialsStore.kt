package de.letheapp.passvaultnext.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Hält Server-URL sowie Nextcloud-Benutzername/App-Passwort verschlüsselt in
 * `EncryptedSharedPreferences` (AES-256-GCM, Schlüssel im Android Keystore). Dies ist NICHT das
 * PassVault-Master-Passwort oder davon abgeleitetes Schlüsselmaterial (das verlässt laut
 * docs/crypto-spec.md Abschnitt 0 nie den flüchtigen Prozessspeicher, siehe [SessionManager]) —
 * sondern ausschließlich die Nextcloud-Zugangsdaten, mit denen die App sich gegenüber dem Server
 * als derselbe Benutzer authentisiert (Abschnitt 10: eine von PassVault unabhängige Schicht).
 */
class CredentialsStore(context: Context) {
    private val preferences: SharedPreferences = run {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            "passvault_next_credentials",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    data class ServerCredentials(val serverBaseUrl: String, val username: String, val appPassword: String)

    fun save(credentials: ServerCredentials) {
        preferences.edit()
            .putString(KEY_SERVER_BASE_URL, credentials.serverBaseUrl)
            .putString(KEY_USERNAME, credentials.username)
            .putString(KEY_APP_PASSWORD, credentials.appPassword)
            .apply()
    }

    fun load(): ServerCredentials? {
        val serverBaseUrl = preferences.getString(KEY_SERVER_BASE_URL, null) ?: return null
        val username = preferences.getString(KEY_USERNAME, null) ?: return null
        val appPassword = preferences.getString(KEY_APP_PASSWORD, null) ?: return null
        return ServerCredentials(serverBaseUrl, username, appPassword)
    }

    fun clear() {
        preferences.edit().clear().apply()
    }

    companion object {
        private const val KEY_SERVER_BASE_URL = "server_base_url"
        private const val KEY_USERNAME = "username"
        private const val KEY_APP_PASSWORD = "app_password"
    }
}
