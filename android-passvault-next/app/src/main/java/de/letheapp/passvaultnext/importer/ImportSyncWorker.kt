package de.letheapp.passvaultnext.importer

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import de.letheapp.passvaultnext.PassVaultApplication
import de.letheapp.passvaultnext.api.ApiException
import de.letheapp.passvaultnext.crypto.ItemPlaintext
import de.letheapp.passvaultnext.data.local.ImportQueueCrypto
import de.letheapp.passvaultnext.data.local.PassVaultLocalDatabase
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * Überträgt die lokal zwischengespeicherte CSV-Import-Warteschlange ([de.letheapp.passvaultnext.data.local.PendingImportItemEntity])
 * im Hintergrund an den Server, sobald eine Netzwerkverbindung besteht (Constraint in
 * [ImportQueueScheduler]). Zeilen werden Tresor für Tresor in ursprünglicher CSV-Reihenfolge
 * abgearbeitet und erst nach erfolgreicher Übertragung aus der lokalen Datenbank gelöscht — bricht
 * die Verbindung mittendrin ab, bleiben die verbleibenden Zeilen stehen und [doWork] setzt beim
 * nächsten Lauf (nach Rückgabe von [Result.retry]) genau dort fort, wo es aufgehört hat.
 */
class ImportSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = PassVaultApplication.from(applicationContext)
        val vaultRepository = app.vaultRepository ?: return Result.retry()
        val session = app.sessionManager ?: return Result.retry()

        val dao = PassVaultLocalDatabase.getInstance(applicationContext).pendingImportItemDao()
        val pending = dao.getAllPending()
        if (pending.isEmpty()) {
            return Result.success()
        }

        for (row in pending) {
            if (!session.state.value.isUnlocked || !session.state.value.vaultKeys.containsKey(row.vaultId)) {
                // Tresor für diese Zeile ist aktuell gesperrt — erst nach erneutem Entsperren fortsetzbar.
                return Result.retry()
            }

            try {
                val itemJson = ImportQueueCrypto.decrypt(row.ciphertext, row.nonce).decodeToString()
                val item = Json.decodeFromString(ItemPlaintext.serializer(), itemJson)
                vaultRepository.createItemForVault(row.vaultId, row.itemId, item)
                dao.delete(row.itemId)
            } catch (e: ApiException) {
                // Serverseitig dauerhaft abgelehnt (z. B. Tresor inzwischen gelöscht) — sichtbar
                // markieren und mit der nächsten Zeile fortfahren, statt die ganze Warteschlange zu blockieren.
                dao.markFailed(row.itemId, e.code)
            } catch (e: IOException) {
                // Verbindung mitten im Lauf verloren — bereits erledigte Zeilen bleiben gelöscht,
                // der Rest wartet auf den nächsten netzabhängigen Versuch.
                return Result.retry()
            }
        }

        return Result.success()
    }
}
