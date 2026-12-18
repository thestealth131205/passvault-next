package de.letheapp.passvaultnext.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import de.letheapp.passvaultnext.data.SettingsStore
import de.letheapp.passvaultnext.ui.screens.InfoScreen
import de.letheapp.passvaultnext.ui.screens.SettingsScreen
import de.letheapp.passvaultnext.ui.theme.PassVaultNextTheme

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
 */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsStore = SettingsStore(this)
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

                        SettingsScreen(
                            offerToSavePasswords = offerToSavePasswords,
                            autoCreatePasskeys = autoCreatePasskeys,
                            autoSignIn = autoSignIn,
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
                            onBack = { finish() },
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_START_ON_INFO = "start_on_info"

        fun buildIntent(context: Context, startOnInfo: Boolean = false): Intent =
            Intent(context, SettingsActivity::class.java).putExtra(EXTRA_START_ON_INFO, startOnInfo)
    }
}
