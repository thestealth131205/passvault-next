package de.letheapp.passvaultnext.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.api.ApiException
import de.letheapp.passvaultnext.data.BiometricUnlockManager
import de.letheapp.passvaultnext.data.SessionStatus
import de.letheapp.passvaultnext.data.SettingsStore
import de.letheapp.passvaultnext.ui.screens.InfoScreen
import de.letheapp.passvaultnext.ui.screens.SettingsScreen
import de.letheapp.passvaultnext.ui.theme.PassVaultNextTheme
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Eigenständige Einstellungs-Activity, unabhängig vom Entsperr-/Tresor-Navigationsgraphen
 * ([PassVaultNavHost]) — die hier gezeigten Schalter ([SettingsStore]) sind reine
 * Autofill-/Credential-Manager-Präferenzen ohne Tresorinhalte, daher ohne Entsperren erreichbar.
 *
 * Zwei Aufrufwege:
 * 1. Direkt aus der App über das 3-Punkte-Menü ([de.letheapp.passvaultnext.ui.screens.OverviewScreen]).
 * 2. Von Android selbst: `res/xml/autofill_service_config.xml` trägt diese Activity als
 *    `android:settingsActivity` ein, wodurch Android sie startet, wenn der Nutzer in den
 *    Systemeinstellungen unter Passwörter/Passkeys auf „PassVault Next" tippt.
 *
 * `FragmentActivity`, weil „Biometrie für Passkeys" den System-Biometrie-Dialog
 * ([BiometricUnlockManager.enable]) hier direkt anzeigt.
 */
class SettingsActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsStore = SettingsStore(this)
        val app = PassVaultApplication.from(this)
        val biometricUnlockManager = BiometricUnlockManager(this)
        val startOnInfo = intent?.getBooleanExtra(EXTRA_START_ON_INFO, false) ?: false

        setContent {
            PassVaultNextTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var showInfo by remember { mutableStateOf(startOnInfo) }

                    if (showInfo) {
                        InfoScreen(onBack = {
                            if (startOnInfo) finish() else showInfo = false
                        })
                    } else {
                        var offerToSavePasswords by remember { mutableStateOf(settingsStore.offerToSavePasswords) }
                        var autoCreatePasskeys by remember { mutableStateOf(settingsStore.autoCreatePasskeys) }
                        var autoSignIn by remember { mutableStateOf(settingsStore.autoSignIn) }
                        var keepUnlocked by remember { mutableStateOf(settingsStore.keepUnlocked) }
                        var passkeyBiometricEnabled by remember { mutableStateOf(biometricUnlockManager.isEnabled()) }
                        val biometricAvailable = remember { biometricUnlockManager.isHardwareAvailable() }

                        SettingsScreen(
                            offerToSavePasswords = offerToSavePasswords,
                            autoCreatePasskeys = autoCreatePasskeys,
                            autoSignIn = autoSignIn,
                            keepUnlocked = keepUnlocked,
                            biometricAvailable = biometricAvailable,
                            passkeyBiometricEnabled = passkeyBiometricEnabled,
                            onOfferToSavePasswordsChange = {
                                offerToSavePasswords = it
                                settingsStore.offerToSavePasswords = it
                            },
                            onAutoCreatePasskeysChange = {
                                autoCreatePasskeys = it
                                settingsStore.autoCreatePasskeys = it
                            },
                            onAutoSignInChange = {
                                autoSignIn = it
                                settingsStore.autoSignIn = it
                            },
                            onKeepUnlockedChange = {
                                keepUnlocked = it
                                settingsStore.keepUnlocked = it
                                app.sessionManager?.applyPersistenceSetting()
                                if (it) app.refreshInBackground()
                            },
                            onEnablePasskeyBiometric = { password ->
                                val result = enablePasskeyBiometric(app, biometricUnlockManager, password)
                                passkeyBiometricEnabled = biometricUnlockManager.isEnabled()
                                result
                            },
                            onDisablePasskeyBiometric = {
                                biometricUnlockManager.disable()
                                passkeyBiometricEnabled = false
                            },
                            onBack = { finish() },
                        )
                    }
                }
            }
        }
    }

    /**
     * Prüft das Master-Passwort gegen den Server (regulärer Login nach Abschnitt 5 — entsperrt
     * dabei auch den Tresor) und hinterlegt es danach biometrisch gebunden.
     */
    private suspend fun enablePasskeyBiometric(
        app: PassVaultApplication,
        biometricUnlockManager: BiometricUnlockManager,
        password: CharArray,
    ): Result<Unit> {
        val session = app.sessionManager
            ?: return Result.failure(IllegalStateException("PassVault Next ist noch nicht mit einem Server verbunden."))
        try {
            if (session.state.value.userSalt == null || session.state.value.status == SessionStatus.LOADING) {
                val username = app.credentialsStore.load()?.username ?: session.state.value.userId
                session.init(username)
            }
            session.unlock(password)
        } catch (e: ApiException) {
            return Result.failure(
                IllegalStateException(if (e.code == "invalid_credentials") "Das Master-Passwort ist falsch." else e.message),
            )
        } catch (e: Exception) {
            return Result.failure(e)
        }
        app.refreshInBackground()

        return suspendCancellableCoroutine { continuation ->
            biometricUnlockManager.enable(this, password) { continuation.resume(it) }
        }
    }

    companion object {
        private const val EXTRA_START_ON_INFO = "start_on_info"

        fun buildIntent(context: Context, startOnInfo: Boolean = false): Intent =
            Intent(context, SettingsActivity::class.java).putExtra(EXTRA_START_ON_INFO, startOnInfo)
    }
}
