package de.letheapp.passvaultnext.importer

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import java.util.concurrent.TimeUnit

/**
 * Stößt [ImportSyncWorker] an — netzabhängig (läuft erst, wenn eine Verbindung besteht) und als
 * eindeutige Arbeit (`ExistingWorkPolicy.REPLACE`), damit jeder Aufruf (nach einem neuen Import,
 * nach erneutem Entsperren des Tresors) sofort einen frischen Versuch auslöst statt auf den
 * Backoff-Timer eines vorherigen, fehlgeschlagenen Laufs zu warten. Ein Abbruch eines laufenden
 * Syncs durch `REPLACE` ist unschädlich — bereits übertragene Zeilen sind aus der lokalen
 * Warteschlange bereits gelöscht, der nächste Lauf setzt dort fort.
 */
object ImportQueueScheduler {
    private const val UNIQUE_WORK_NAME = "passvault_next_import_sync"

    fun enqueue(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<ImportSyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.LINEAR, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }
}
