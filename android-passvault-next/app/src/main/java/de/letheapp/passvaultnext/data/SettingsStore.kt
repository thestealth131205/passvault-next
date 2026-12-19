package de.letheapp.passvaultnext.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Nutzer-Einstellungen für Autofill/Credential-Manager-Verhalten (unverschlüsselt, da reine
 * UI-Präferenzen ohne Geheimnischarakter — im Gegensatz zu [CredentialsStore]). Gelesen von
 * [de.letheapp.passvaultnext.autofill.PassVaultAutofillService] und
 * [de.letheapp.passvaultnext.credentials.PassVaultCredentialProviderService], geschrieben von
 * `ui/screens/SettingsScreen.kt`.
 */
class SettingsStore(context: Context) {
    private val preferences: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Entspricht Android Autofill [android.service.autofill.SaveInfo] — zeigt das "In PassVault speichern?"-Fenster an. */
    var offerToSavePasswords: Boolean
        get() = preferences.getBoolean(KEY_OFFER_SAVE, true)
        set(value) = preferences.edit().putBoolean(KEY_OFFER_SAVE, value).apply()

    /** Bietet beim Anlegen eines neuen Credentials auch die Erstellung eines Passkeys an (Abschnitt 12). */
    var autoCreatePasskeys: Boolean
        get() = preferences.getBoolean(KEY_AUTO_CREATE_PASSKEYS, true)
        set(value) = preferences.edit().putBoolean(KEY_AUTO_CREATE_PASSKEYS, value).apply()

    /** Steuert [androidx.credentials.provider.CredentialEntry.Builder.setAutoSelectAllowed] für Passwort-/Passkey-Einträge. */
    var autoSignIn: Boolean
        get() = preferences.getBoolean(KEY_AUTO_SIGN_IN, true)
        set(value) = preferences.edit().putBoolean(KEY_AUTO_SIGN_IN, value).apply()

    /**
     * Dauerhafte Entsperrung (docs/crypto-spec.md Abschnitt 16): ASK/VKs werden Keystore-geschützt
     * auf dem Gerät abgelegt, damit Autofill und Credential Manager auch nach einem vom System
     * beendeten Prozess ohne erneute Passwort-Eingabe Einträge anbieten können. Neue Einträge
     * speichern und Passkeys verwenden verlangt unabhängig davon immer eine Biometrie-Bestätigung.
     */
    var keepUnlocked: Boolean
        get() = preferences.getBoolean(KEY_KEEP_UNLOCKED, true)
        set(value) = preferences.edit().putBoolean(KEY_KEEP_UNLOCKED, value).apply()

    companion object {
        private const val PREFS_NAME = "passvault_next_settings"
        private const val KEY_OFFER_SAVE = "offer_to_save_passwords"
        private const val KEY_AUTO_CREATE_PASSKEYS = "auto_create_passkeys"
        private const val KEY_AUTO_SIGN_IN = "auto_sign_in"
        private const val KEY_KEEP_UNLOCKED = "keep_unlocked"
    }
}
