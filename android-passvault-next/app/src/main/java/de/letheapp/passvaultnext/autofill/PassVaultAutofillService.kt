package de.letheapp.passvaultnext.autofill

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.R
import de.letheapp.passvaultnext.crypto.ItemCategory
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.crypto.Totp
import de.letheapp.passvaultnext.data.SessionStatus
import de.letheapp.passvaultnext.data.SettingsStore
import de.letheapp.passvaultnext.matching.AppMatchPolicy
import de.letheapp.passvaultnext.matching.DomainMatcher
import de.letheapp.passvaultnext.matching.MatchTarget
import de.letheapp.passvaultnext.ui.MainActivity

/**
 * System-Autofill-Service (Schritt 3 des Bauplans). Läuft im selben App-Prozess wie [MainActivity]
 * und greift auf dieselbe [PassVaultApplication]-Instanz zu — es gibt keine eigene Netzwerk- oder
 * Krypto-Logik hier, nur Strukturanalyse (siehe [AutofillStructureParser]) und
 * Domain-Matching gegen bereits entschlüsselte Einträge. Ist der Tresor gesperrt, bietet der
 * Service ausschließlich ein "Entsperren"-Dataset an, das `MainActivity` öffnet — es werden nie
 * verschlüsselte Blobs oder Schlüsselmaterial für diesen Zweck angefasst (Abschnitt 0: Server und
 * auch dieser Service sehen Klartext nur nach explizitem Entsperren durch den Nutzer).
 *
 * Bei dauerhafter Entsperrung (Abschnitt 16) hat [PassVaultApplication] die Sitzung samt aller
 * Tresore bereits beim Prozessstart wiederhergestellt — der „Entsperren"-Fall tritt dann nur noch
 * nach explizitem Sperren in der App auf. Abgeglichen wird gegen die Einträge ALLER Tresore.
 * Speichern neuer Zugangsdaten läuft über [AutofillSaveActivity] mit Biometrie-Bestätigung.
 *
 * Felder für Zwei-Faktor-Codes (Abschnitt 19) werden mit dem aktuellen TOTP-Code des passenden
 * Eintrags gefüllt — berechnet lokal zum Zeitpunkt der Anfrage aus dem verschlüsselt gespeicherten
 * Schlüssel. Einträge ohne TOTP-Schlüssel bieten für ein reines Code-Feld nichts an.
 */
class PassVaultAutofillService : AutofillService() {

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null) {
            callback.onSuccess(null)
            return
        }

        val fields = AutofillStructureParser.parse(structure)
        if (fields.usernameFieldId == null && fields.passwordFieldId == null && fields.otpFieldId == null) {
            callback.onSuccess(null)
            return
        }

        val inlineSpec = inlinePresentationSpecOrNull(request)

        val app = PassVaultApplication.from(this)
        val session = app.sessionManager
        val vaultRepository = app.vaultRepository

        if (session == null || vaultRepository == null || session.state.value.status != SessionStatus.UNLOCKED) {
            val unlockResponse = buildUnlockRequiredResponse(fields, inlineSpec) ?: buildSaveInfo(fields)?.let {
                FillResponse.Builder().setSaveInfo(it).build()
            }
            callback.onSuccess(unlockResponse)
            return
        }

        // Nur Logins (Apps/Webseiten) — Pins, Notizen und Passkey-Einträge werden nie
        // per Autofill angeboten (docs/crypto-spec.md Abschnitt 7.1). Abgleich über die
        // Basis-Domain, nicht über die exakte URL (Abschnitt 17).
        val target: MatchTarget = if (fields.isWeb) {
            MatchTarget.Web(fields.domainOrPackage)
        } else {
            AppMatchPolicy.targetFor(this, fields.domainOrPackage)
        }
        // Vorschläge nach Nähe zur Seite bzw. App (Abschnitt 17.4), bei gleicher Nähe neu → alt
        // (Abschnitt 18.1) — die Ausgangsliste ist bereits neu → alt, `sortedByDescending` ist stabil.
        val matchingItems = vaultRepository.state.value.allItemsNewestFirst
            .map { it.second }
            .filter { item -> item.resolvedCategory.isAutofillCandidate }
            .map { item -> item to DomainMatcher.closenessRank(item, target) }
            .filter { (_, rank) -> rank >= 0 }
            .sortedByDescending { (_, rank) -> rank }
            .map { (item, _) -> item }

        val saveInfo = buildSaveInfo(fields)

        if (matchingItems.isEmpty()) {
            if (saveInfo == null) {
                callback.onSuccess(null)
                return
            }
            val emptyResponseBuilder = FillResponse.Builder()
            emptyResponseBuilder.setSaveInfo(saveInfo)
            callback.onSuccess(emptyResponseBuilder.build())
            return
        }

        val responseBuilder = FillResponse.Builder()
        saveInfo?.let { responseBuilder.setSaveInfo(it) }
        var datasetCount = 0
        // Nur ein Code-Feld (zweiter Anmeldeschritt bzw. 2FA-Einrichtung): Vorschläge zeigen den Code.
        val otpOnly = fields.otpFieldId != null && fields.usernameFieldId == null && fields.passwordFieldId == null
        val now = System.currentTimeMillis()
        for (item in matchingItems) {
            val datasetBuilder = Dataset.Builder()
            var hasValue = false
            val totpCode = fields.otpFieldId?.let { Totp.currentCodeOrNull(item.totpSecret, now) }
            if (otpOnly && totpCode == null) continue
            val primary = if (otpOnly && totpCode != null) {
                "2FA-Code ${totpCode.grouped}"
            } else {
                item.username.ifBlank { item.title }
            }
            val itemPendingIntent = openAppPendingIntent(item.hashCode())
            val inlinePresentation = inlineSpec?.let {
                buildInlinePresentation(it, primary, itemPendingIntent)
            }
            inlinePresentation?.let { datasetBuilder.setInlinePresentation(it) }

            // Ein Dataset füllt beim Antippen ALLE erkannten Felder gleichzeitig (Benutzername,
            // Passwort und ggf. Code), egal in welches Feld getippt wurde — dieselbe Darstellung.
            val presentation = datasetPresentation(
                primary = primary,
                secondary = when {
                    otpOnly -> item.username.ifBlank { item.title.ifBlank { fields.domainOrPackage } }
                    item.username.isBlank() -> "PassVault Next"
                    else -> item.title.ifBlank { fields.domainOrPackage }
                },
            )
            // Leerer Benutzername würde ein bereits getipptes Feld überschreiben — dann nur das
            // Passwort füllen.
            fields.usernameFieldId?.takeIf { item.username.isNotBlank() || fields.passwordFieldId == null }?.let { id ->
                datasetBuilder.setValue(id, AutofillValue.forText(item.username), presentation)
                hasValue = true
            }
            fields.passwordFieldId?.let { id ->
                datasetBuilder.setValue(id, AutofillValue.forText(item.password), presentation)
                hasValue = true
            }
            if (fields.otpFieldId != null && totpCode != null) {
                datasetBuilder.setValue(fields.otpFieldId, AutofillValue.forText(totpCode.code), presentation)
                hasValue = true
            }

            if (hasValue) {
                responseBuilder.addDataset(datasetBuilder.build())
                datasetCount++
            }
        }

        if (datasetCount == 0 && saveInfo == null) {
            callback.onSuccess(null)
            return
        }

        callback.onSuccess(responseBuilder.build())
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        if (request.fillContexts.isEmpty()) {
            callback.onFailure("Keine Formularstruktur übermittelt.")
            return
        }

        // Alle Kontexte der Sitzung auswerten: Bei mehrstufigen Logins steht der Benutzername in
        // einem früheren Kontext als das Passwort. Der jüngste nicht-leere Wert gewinnt.
        val parsedContexts = request.fillContexts.map { AutofillStructureParser.parse(it.structure) }
        val fields = parsedContexts.last()
        val username = parsedContexts.mapNotNull { it.filledUsername?.takeIf(String::isNotBlank) }.lastOrNull()
        val password = parsedContexts.mapNotNull { it.filledPassword?.takeIf(String::isNotBlank) }.lastOrNull()
        if (password.isNullOrBlank()) {
            callback.onFailure("Kein Passwort zum Speichern gefunden.")
            return
        }

        val app = PassVaultApplication.from(this)
        val session = app.sessionManager
        if (app.vaultRepository == null || session?.state?.value?.isUnlocked != true) {
            callback.onFailure("Tresor ist gesperrt — bitte zuerst in PassVault Next entsperren.")
            return
        }

        val item = if (fields.isWeb) {
            ItemPlaintext(
                category = ItemCategory.WEBSITE.wireValue,
                title = fields.domainOrPackage,
                username = username.orEmpty(),
                password = password,
                url = "https://${fields.domainOrPackage}",
                notes = "",
                totpSecret = "",
            )
        } else {
            ItemPlaintext(
                category = ItemCategory.APP.wireValue,
                title = fields.domainOrPackage,
                username = username.orEmpty(),
                password = password,
                url = "${ItemCategory.ANDROID_APP_URL_PREFIX}${fields.domainOrPackage}",
                notes = "",
                totpSecret = "",
            )
        }

        // Hochladen erst nach Biometrie-Bestätigung (Abschnitt 16) — die Zugangsdaten bleiben bis
        // dahin nur im Prozessspeicher ([AutofillSaveActivity.PendingSaves]).
        // Ziel wie beim Ausfüllen bestimmen, damit der Speichern-Schritt einen bestehenden Login
        // derselben Seite/App erkennt und aktualisiert statt eine Dublette anzulegen (Abschnitt 18.3).
        val saveTarget: MatchTarget = if (fields.isWeb) {
            MatchTarget.Web(fields.domainOrPackage)
        } else {
            AppMatchPolicy.targetFor(this, fields.domainOrPackage)
        }
        val token = AutofillSaveActivity.PendingSaves.put(AutofillSaveActivity.PendingSave(item, saveTarget))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            callback.onSuccess(AutofillSaveActivity.buildPendingIntent(this, token).intentSender)
        } else {
            startActivity(AutofillSaveActivity.buildIntent(this, token).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            callback.onSuccess()
        }
    }

    private fun buildUnlockRequiredResponse(fields: AutofillFormFields, inlineSpec: InlinePresentationSpec?): FillResponse? {
        val authFieldIds = listOfNotNull(fields.usernameFieldId, fields.passwordFieldId, fields.otpFieldId).toTypedArray()
        if (authFieldIds.isEmpty()) return null

        val pendingIntent = openAppPendingIntent(0)

        val presentation = datasetPresentation("PassVault Next entsperren", "Zum Anzeigen der Anmeldedaten tippen")

        val builder = FillResponse.Builder()
            .setAuthentication(authFieldIds, pendingIntent.intentSender, presentation)
        inlineSpec?.let { spec ->
            buildInlinePresentation(spec, "PassVault Next entsperren", pendingIntent)?.let {
                builder.setAuthentication(authFieldIds, pendingIntent.intentSender, presentation, it)
            }
        }
        buildSaveInfo(fields)?.let { builder.setSaveInfo(it) }
        return builder.build()
    }

    /**
     * „In PassVault speichern?"-Angebot. Pflichtfeld ist nur das Passwort, der Benutzername ist
     * optional (manche Formulare haben keinen bzw. er wurde schon auf einer Vorseite abgefragt).
     * [SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE]: Viele Apps und Single-Page-Webseiten schicken
     * kein echtes Formular ab, sondern blenden die Felder nach dem Login nur aus — ohne das Flag
     * würde Android den Speichern-Dialog dann nie anzeigen.
     */
    private fun buildSaveInfo(fields: AutofillFormFields): SaveInfo? {
        if (!SettingsStore(this).offerToSavePasswords) return null
        val passwordId = fields.passwordFieldId ?: return null
        val builder = SaveInfo.Builder(
            SaveInfo.SAVE_DATA_TYPE_PASSWORD or
                (if (fields.usernameFieldId != null) SaveInfo.SAVE_DATA_TYPE_USERNAME else 0),
            arrayOf(passwordId),
        )
        fields.usernameFieldId?.let { builder.setOptionalIds(arrayOf(it)) }
        builder.setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
        return builder.build()
    }

    private fun datasetPresentation(primary: String, secondary: String): RemoteViews =
        RemoteViews(packageName, R.layout.autofill_dataset_item).apply {
            setTextViewText(R.id.autofill_primary, primary)
            setTextViewText(R.id.autofill_secondary, secondary)
        }

    private fun openAppPendingIntent(requestCode: Int): PendingIntent {
        val unlockIntent = Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this,
            requestCode,
            unlockIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /**
     * Liefert die erste vom System vorgegebene [InlinePresentationSpec], sofern die anfragende
     * Tastatur (z.B. DriftLock) Inline Autofill Suggestions unterstützt (API 30+). Respektiert
     * bewusst nur die vom System übermittelten Style-/Size-Grenzen, statt eigene zu erfinden.
     */
    private fun inlinePresentationSpecOrNull(request: FillRequest): InlinePresentationSpec? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return request.inlineSuggestionsRequest?.inlinePresentationSpecs?.firstOrNull()
    }

    /**
     * Baut einen Inline-Chip für die Tastatur-Vorschlagsleiste. Schlägt der Aufbau fehl (z.B.
     * weil die Spec-Style nicht unterstützt wird), wird null zurückgegeben — der Aufrufer fällt
     * dann auf das reine RemoteViews-Dataset zurück, statt den ganzen FillResponse zu verwerfen.
     */
    private fun buildInlinePresentation(
        spec: InlinePresentationSpec,
        title: String,
        pendingIntent: PendingIntent,
    ): InlinePresentation? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val style = spec.style
            if (!UiVersions.getVersions(style).contains(UiVersions.INLINE_UI_VERSION_1)) {
                return null
            }
            val content = InlineSuggestionUi.newContentBuilder(pendingIntent)
                .setTitle(title)
                .setStartIcon(android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_lock_lock))
                .build()
                .slice
            InlinePresentation(content, spec, false)
        } catch (e: Exception) {
            null
        }
    }
}
