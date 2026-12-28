package de.letheapp.passvaultnext.importer

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import de.letheapp.passvaultnext.PassVaultApplication

/**
 * Überträgt die lokal zwischengespeicherte CSV-Import-Warteschlange ([de.letheapp.passvaultnext.data.local.PendingImportItemEntity])
 * im Hintergrund an den Server, sobald eine Netzwerkverbindung besteht (Constraint in
 * [ImportQueueScheduler]). Die eigentliche Abarbeitung übernimmt [ImportQueueDrainer], die auch der
 * manuelle „Zum Server hochladen"-Knopf im Sync-Bildschirm nutzt — bricht die Verbindung mittendrin
 * ab, bleiben die verbleibenden Zeilen stehen und [doWork] setzt beim nächsten Lauf (nach Rückgabe
 * von [Result.retry]) genau dort fort, wo es aufgehört hat.
 */
class ImportSyncWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = PassVaultApplication.from(applicationContext)
        val vaultRepository = app.vaultRepository ?: return Result.retry()
        val session = app.sessionManager ?: return Result.retry()

        val outcome = ImportQueueDrainer.drain(applicationContext, vaultRepository, session)
        return if (outcome.interrupted) Result.retry() else Result.success()
    }
}
