package de.letheapp.passvaultnext.credentials

import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePasswordCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.data.SessionStatus

/**
 * Credential-Manager-Provider für klassische Passwort-Credentials (Schritt 3 des Bauplans).
 *
 * Wichtige Abgrenzung nach docs/crypto-spec.md Abschnitt 12: **Passkey-Krypto ist ausdrücklich
 * nicht Teil dieser Spezifikation** (WebAuthn/ES256-Schlüsseltypen sind nicht Teil der
 * MK→AWK→ASK→VK-Hierarchie und brauchen eigene Dokumentation, die noch aussteht). Dieser Provider
 * beantwortet daher `BeginGetPublicKeyCredentialOption`/`BeginCreatePublicKeyCredentialRequest`
 * bewusst mit einer expliziten "nicht unterstützt"-Antwort statt einer Immitation ohne echte
 * WebAuthn-Krypto dahinter — das wäre schlimmer als gar keine Unterstützung.
 *
 * Für normale Passwort-Credentials greift dieser Service auf denselben entschlüsselten
 * Tresor-Zustand zu wie [de.letheapp.passvaultnext.autofill.PassVaultAutofillService] und die
 * UI — keine eigene Netzwerk-/Krypto-Logik.
 */
class PassVaultCredentialProviderService : CredentialProviderService() {

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>,
    ) {
        val app = PassVaultApplication.from(this)
        val session = app.sessionManager
        val vaultRepository = app.vaultRepository

        if (session == null || vaultRepository == null || session.state.value.status != SessionStatus.UNLOCKED) {
            callback.onResult(BeginGetCredentialResponse(credentialEntries = emptyList(), actions = emptyList()))
            return
        }

        val entries = mutableListOf<CredentialEntry>()
        for (option in request.beginGetCredentialOptions) {
            if (option !is BeginGetPasswordOption) {
                continue
            }
            for ((itemId, item) in vaultRepository.state.value.decryptedItems) {
                val pendingIntent = GetPasswordCredentialActivity.buildPendingIntent(this, itemId)
                val entry = PasswordCredentialEntry.Builder(
                    this,
                    item.username.ifBlank { item.title },
                    pendingIntent,
                    option,
                )
                    .setDisplayName(item.title)
                    .build()
                entries.add(entry)
            }
        }

        callback.onResult(BeginGetCredentialResponse(credentialEntries = entries, actions = emptyList()))
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        if (request !is BeginCreatePasswordCredentialRequest) {
            callback.onError(
                CreateCredentialUnsupportedException(
                    "Passkey-/Public-Key-Credentials sind laut docs/crypto-spec.md Abschnitt 12 noch nicht implementiert.",
                ),
            )
            return
        }

        val app = PassVaultApplication.from(this)
        val vaultRepository = app.vaultRepository
        if (vaultRepository?.state?.value?.activeVaultId == null) {
            callback.onError(CreateCredentialUnsupportedException("Tresor ist gesperrt — bitte zuerst in PassVault Next entsperren."))
            return
        }

        val pendingIntent = CreatePasswordCredentialActivity.buildPendingIntent(this)
        val createEntry = CreateEntry("PassVault Next", pendingIntent)
        callback.onResult(BeginCreateCredentialResponse(createEntries = listOf(createEntry)))
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>,
    ) {
        // Kein providerseitiger Sitzungszustand, der über [de.letheapp.passvaultnext.data.SessionManager]
        // hinausgeht — das Sperren des Tresors (UI-Aktion) ist bereits die vollständige „Abmeldung".
        callback.onResult(null)
    }
}
