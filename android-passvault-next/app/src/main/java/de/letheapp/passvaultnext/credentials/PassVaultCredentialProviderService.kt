package de.letheapp.passvaultnext.credentials

import android.net.Uri
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePasswordCredentialRequest
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CallingAppInfo
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import androidx.credentials.provider.PublicKeyCredentialEntry
import androidx.credentials.webauthn.PublicKeyCredentialRequestOptions
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.data.BiometricUnlockManager
import de.letheapp.passvaultnext.data.SessionStatus
import de.letheapp.passvaultnext.data.SettingsStore
import de.letheapp.passvaultnext.matching.AppMatchPolicy
import de.letheapp.passvaultnext.matching.DomainMatcher
import de.letheapp.passvaultnext.matching.MatchTarget
import de.letheapp.passvaultnext.matching.PrivilegedBrowsers

/**
 * Credential-Manager-Provider für Passwort- und Passkey-Credentials (Schritt 3 des Bauplans,
 * Passkey-Zweig nach docs/crypto-spec.md Abschnitt 12).
 *
 * Für normale Passwort-Credentials greift dieser Service auf denselben entschlüsselten
 * Tresor-Zustand zu wie [de.letheapp.passvaultnext.autofill.PassVaultAutofillService] und die
 * UI — keine eigene Netzwerk-/Krypto-Logik — und gleicht über denselben [DomainMatcher] ab
 * (Basis-Domain bzw. Paketname, Abschnitt 17). Für `publicKey`-Optionen liefert er nur Metadaten
 * aus [de.letheapp.passvaultnext.data.PasskeyRepository]s lokalem Cache (keine Biometrie/Signatur an
 * dieser Stelle); die eigentliche Schlüsseloperation (inkl. `rp_id`/Origin-Prüfung und
 * Biometrie-Scan) passiert erst in [CreatePublicKeyCredentialActivity]/[GetPublicKeyCredentialActivity],
 * nachdem der Nutzer einen Eintrag im Systemdialog ausgewählt hat.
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
        val passkeyRepository = app.passkeyRepository

        // Passwörter nur aus einem entsperrten Tresor; Passkey-Metadaten liegen dagegen im eigenen
        // lokalen Cache und können immer angeboten werden — die eigentliche Signatur verlangt in
        // [GetPublicKeyCredentialActivity] ohnehin jedes Mal einen Biometrie-Scan.
        val vaultUnlocked = session != null && vaultRepository != null && session.state.value.status == SessionStatus.UNLOCKED

        val autoSignIn = SettingsStore(this).autoSignIn
        // Wofür werden Passwörter gesucht? Ohne sicher bestimmbares Ziel werden keine Passwörter
        // angeboten — nie einfach alle (docs/crypto-spec.md Abschnitt 17).
        val passwordTarget = request.callingAppInfo?.let { passwordMatchTarget(it) }
        val entries = mutableListOf<CredentialEntry>()
        for (option in request.beginGetCredentialOptions) {
            when (option) {
                is BeginGetPasswordOption -> {
                    if (!vaultUnlocked || vaultRepository == null || passwordTarget == null) continue
                    // Nur Logins (Abschnitt 7.1) — keine Pins/Notizen/Passkey-Notizen. Sortiert nach
                    // Nähe zum Aufrufer (Abschnitt 17.4), bei gleicher Nähe neu → alt (Abschnitt 18.1;
                    // die Ausgangsliste ist neu → alt, `sortedByDescending` ist stabil).
                    val candidates = vaultRepository.state.value.allItemsNewestFirst
                        .filter { (_, item) -> item.resolvedCategory.isAutofillCandidate && item.password.isNotEmpty() }
                        .map { entry -> entry to DomainMatcher.closenessRank(entry.second, passwordTarget) }
                        .filter { (_, rank) -> rank >= 0 }
                        .sortedByDescending { (_, rank) -> rank }
                        .map { (entry, _) -> entry }
                    for ((itemId, item) in candidates) {
                        val pendingIntent = GetPasswordCredentialActivity.buildPendingIntent(this, itemId)
                        val entry = PasswordCredentialEntry.Builder(
                            this,
                            item.username.ifBlank { item.title },
                            pendingIntent,
                            option,
                        )
                            .setDisplayName(item.title)
                            .setAutoSelectAllowed(autoSignIn)
                            .build()
                        entries.add(entry)
                    }
                }

                is BeginGetPublicKeyCredentialOption -> {
                    if (passkeyRepository == null) continue
                    val requestOptions = try {
                        PublicKeyCredentialRequestOptions(option.requestJson)
                    } catch (e: Exception) {
                        continue
                    }
                    val rpId = requestOptions.rpId ?: continue
                    val allowedIds = extractAllowCredentialIds(requestOptions.json)

                    for (credential in passkeyRepository.credentialsForRpId(rpId)) {
                        if (allowedIds.isNotEmpty() && credential.credentialIdB64u !in allowedIds) {
                            continue
                        }
                        val pendingIntent = GetPublicKeyCredentialActivity.buildPendingIntent(
                            this,
                            credential.credentialIdB64u,
                            rpId,
                            option.requestJson,
                        )
                        val entry = PublicKeyCredentialEntry.Builder(
                            this,
                            credential.userName.ifBlank { credential.userDisplayName },
                            pendingIntent,
                            option,
                        )
                            .setDisplayName(credential.userDisplayName)
                            .setAutoSelectAllowed(autoSignIn)
                            .build()
                        entries.add(entry)
                    }
                }

                else -> continue
            }
        }

        callback.onResult(BeginGetCredentialResponse(credentialEntries = entries, actions = emptyList()))
    }

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>,
    ) {
        val app = PassVaultApplication.from(this)

        val pendingIntent = when (request) {
            is BeginCreatePasswordCredentialRequest -> {
                if (app.vaultRepository == null || app.sessionManager?.state?.value?.isUnlocked != true) {
                    callback.onError(CreateCredentialUnsupportedException("Tresor ist gesperrt — bitte zuerst in PassVault Next entsperren."))
                    return
                }
                CreatePasswordCredentialActivity.buildPendingIntent(this)
            }
            is BeginCreatePublicKeyCredentialRequest -> {
                if (!SettingsStore(this).autoCreatePasskeys) {
                    callback.onError(
                        CreateCredentialUnsupportedException(
                            "Passkey-Erstellung ist in den PassVault-Next-Einstellungen deaktiviert.",
                        ),
                    )
                    return
                }
                if (app.passkeyRepository == null) {
                    callback.onError(CreateCredentialUnsupportedException("Passkey-Repository nicht verfügbar."))
                    return
                }
                // Abschnitt 12.5.1 verlangt vor jeder Schlüsseloperation einen frischen
                // Biometrie-Scan. Ohne eingerichtete Biometrie würde die Create-Activity sonst
                // erst nach der Auswahl im Systemdialog scheitern — hier bekommt der Nutzer die
                // Ursache direkt im Credential-Manager-Dialog angezeigt.
                if (!BiometricUnlockManager(this).isEnabled()) {
                    callback.onError(
                        CreateCredentialUnsupportedException(
                            "Biometrie für Passkeys ist nicht eingerichtet — bitte in PassVault Next unter ⋮ → Einstellungen → „Biometrie für Passkeys“ einrichten.",
                        ),
                    )
                    return
                }
                CreatePublicKeyCredentialActivity.buildPendingIntent(this)
            }
            else -> {
                callback.onError(CreateCredentialUnsupportedException("Nicht unterstützter Credential-Typ: ${request.type}"))
                return
            }
        }

        val createEntry = CreateEntry("PassVault Next", pendingIntent)
        callback.onResult(BeginCreateCredentialResponse(createEntries = listOf(createEntry)))
    }

    /**
     * Ziel für den Passwort-Abgleich: bei einem Browser aus [PrivilegedBrowsers] die Domain der
     * Webseite, sonst die anfragende App selbst (inkl. Paketnamen-Abgleich, falls
     * [AppMatchPolicy] ihn zulässt). Ein Browser, der eine Origin behauptet, aber nicht auf der
     * Liste steht, bekommt gar nichts angeboten.
     */
    private fun passwordMatchTarget(callingAppInfo: CallingAppInfo): MatchTarget? {
        if (callingAppInfo.isOriginPopulated()) {
            val origin = try {
                callingAppInfo.getOrigin(PrivilegedBrowsers.allowlistJson(this))
            } catch (e: Exception) {
                null
            } ?: return null
            val host = try {
                Uri.parse(origin).host
            } catch (e: Exception) {
                null
            } ?: return null
            return MatchTarget.Web(host)
        }
        if (PrivilegedBrowsers.isBrowser(this, callingAppInfo.packageName)) return null
        return AppMatchPolicy.targetFor(this, callingAppInfo.packageName)
    }

    /**
     * `PublicKeyCredentialRequestOptions` (androidx.credentials.webauthn) bildet nur die für die
     * Signatur selbst nötigen Felder ab (`challenge`/`rpId`/`userVerification`) — `allowCredentials`
     * fehlt, daher wird es hier direkt aus dem rohen Request-JSON gelesen (WebAuthn-§5.1.4-Format:
     * `allowCredentials: [{ id: "<base64url>", type: "public-key", ... }]`).
     */
    private fun extractAllowCredentialIds(json: org.json.JSONObject): Set<String> {
        val array = json.optJSONArray("allowCredentials") ?: return emptySet()
        val result = mutableSetOf<String>()
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val id = entry.optString("id", "")
            if (id.isNotEmpty()) result.add(id)
        }
        return result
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
