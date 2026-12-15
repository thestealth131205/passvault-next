package de.letheapp.passvaultnext.autofill

import android.app.PendingIntent
import android.content.Intent
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.data.SessionStatus
import de.letheapp.passvaultnext.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * System-Autofill-Service (Schritt 3 des Bauplans). Läuft im selben App-Prozess wie [MainActivity]
 * und greift auf dieselbe [PassVaultApplication]-Instanz zu — es gibt keine eigene Netzwerk- oder
 * Krypto-Logik hier, nur Strukturanalyse (siehe [AutofillStructureParser]) und
 * Domain-Matching gegen bereits entschlüsselte Einträge. Ist der Tresor gesperrt, bietet der
 * Service ausschließlich ein "Entsperren"-Dataset an, das `MainActivity` öffnet — es werden nie
 * verschlüsselte Blobs oder Schlüsselmaterial für diesen Zweck angefasst (Abschnitt 0: Server und
 * auch dieser Service sehen Klartext nur nach explizitem Entsperren durch den Nutzer).
 */
class PassVaultAutofillService : AutofillService() {
    private val serviceScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    override fun onFillRequest(request: FillRequest, cancellationSignal: CancellationSignal, callback: FillCallback) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null) {
            callback.onSuccess(null)
            return
        }

        val fields = AutofillStructureParser.parse(structure)
        if (fields.usernameFieldId == null && fields.passwordFieldId == null) {
            callback.onSuccess(null)
            return
        }

        val app = PassVaultApplication.from(this)
        val session = app.sessionManager
        val vaultRepository = app.vaultRepository

        if (session == null || vaultRepository == null || session.state.value.status != SessionStatus.UNLOCKED) {
            val unlockResponse = buildUnlockRequiredResponse(fields) ?: buildSaveInfo(fields)?.let {
                FillResponse.Builder().setSaveInfo(it).build()
            }
            callback.onSuccess(unlockResponse)
            return
        }

        val matchingItems = vaultRepository.state.value.decryptedItems.values.filter { item ->
            matchesDomain(item, fields.domainOrPackage)
        }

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
        for (item in matchingItems) {
            val datasetBuilder = Dataset.Builder()
            var hasValue = false

            fields.usernameFieldId?.let { id ->
                val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                    setTextViewText(android.R.id.text1, item.username.ifBlank { item.title })
                }
                datasetBuilder.setValue(id, AutofillValue.forText(item.username), presentation)
                hasValue = true
            }
            fields.passwordFieldId?.let { id ->
                val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                    setTextViewText(android.R.id.text1, "${item.title} — Passwort")
                }
                datasetBuilder.setValue(id, AutofillValue.forText(item.password), presentation)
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
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null) {
            callback.onFailure("Keine Formularstruktur übermittelt.")
            return
        }

        val fields = AutofillStructureParser.parse(structure)
        val username = fields.filledUsername
        val password = fields.filledPassword
        if (password.isNullOrBlank()) {
            callback.onFailure("Kein Passwort zum Speichern gefunden.")
            return
        }

        val app = PassVaultApplication.from(this)
        val vaultRepository = app.vaultRepository
        val activeVaultId = vaultRepository?.state?.value?.activeVaultId

        if (vaultRepository == null || activeVaultId == null) {
            callback.onFailure("Tresor ist gesperrt — bitte zuerst in PassVault Next entsperren.")
            return
        }

        serviceScope.launch {
            try {
                vaultRepository.createItem(
                    ItemPlaintext(
                        title = fields.domainOrPackage,
                        username = username.orEmpty(),
                        password = password,
                        url = fields.domainOrPackage,
                        notes = "",
                        totpSecret = "",
                    ),
                )
                callback.onSuccess()
            } catch (e: Exception) {
                callback.onFailure(e.message ?: "Speichern fehlgeschlagen.")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun matchesDomain(item: ItemPlaintext, domainOrPackage: String): Boolean {
        if (domainOrPackage.isBlank()) return false
        val needle = domainOrPackage.lowercase()
        val haystack = item.url.lowercase()
        return haystack.isNotBlank() && (haystack.contains(needle) || needle.contains(haystack))
    }

    private fun buildUnlockRequiredResponse(fields: AutofillFormFields): FillResponse? {
        val authFieldIds = listOfNotNull(fields.usernameFieldId, fields.passwordFieldId).toTypedArray()
        if (authFieldIds.isEmpty()) return null

        val unlockIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            unlockIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, "PassVault Next entsperren")
        }

        val builder = FillResponse.Builder()
            .setAuthentication(authFieldIds, pendingIntent.intentSender, presentation)
        buildSaveInfo(fields)?.let { builder.setSaveInfo(it) }
        return builder.build()
    }

    private fun buildSaveInfo(fields: AutofillFormFields): SaveInfo? {
        val passwordId = fields.passwordFieldId ?: return null
        val requiredIds = listOfNotNull(fields.usernameFieldId, passwordId).toTypedArray()
        return SaveInfo.Builder(SaveInfo.SAVE_DATA_TYPE_PASSWORD, requiredIds).build()
    }
}
