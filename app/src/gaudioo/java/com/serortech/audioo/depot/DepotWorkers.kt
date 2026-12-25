package com.serortech.audioo.depot

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.serortech.audioo.drive.DriveAuth
import java.util.concurrent.TimeUnit

private val reseau = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Envoie un enregistrement prêt ; réessaie (backoff) tant que réseau/compte manquent. */
class DepotWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val d = DepotStore.get(applicationContext, id) ?: return Result.success()
        if (d.state != Depot.READY) return Result.success()
        // AOO-47 : Laurent a demandé la suppression, on n'envoie plus.
        if (Suppressions.demandee(applicationContext, d.recordingId)) return Result.success()
        val account = DriveAuth.lastAccount(applicationContext) ?: return Result.retry()
        return try {
            val (driveId, name) = GiseleDrive(applicationContext, account).deposer(d)
            DepotStore.update(applicationContext, id) { it.copy(state = Depot.DEPOSITED, driveId = driveId, driveName = name) }
            // Suppression demandée pendant l'envoi : la passe suivante posera la demande sur ce fichier.
            if (Suppressions.demandee(applicationContext, d.recordingId)) SuppressionWorker.maintenant(applicationContext)
            Log.i(TAG, "déposé ${d.filename} → $name ($driveId)")
            AccuseWorker.bientot(applicationContext)
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "dépôt échoué ${d.filename}", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "GaudiooDepot"
        const val KEY_ID = "id"

        fun enqueue(ctx: Context, id: String) {
            val req = OneTimeWorkRequestBuilder<DepotWorker>()
                .setInputData(Data.Builder().putString(KEY_ID, id).build())
                .setConstraints(reseau)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("depot-$id", ExistingWorkPolicy.KEEP, req)
        }

        /** Connexion obtenue : relance tout envoi prêt, sans attendre la fin du backoff. */
        fun relancerTout(ctx: Context) {
            DepotStore.all(ctx).filter { it.state == Depot.READY }.forEach { d ->
                val req = OneTimeWorkRequestBuilder<DepotWorker>()
                    .setInputData(Data.Builder().putString(KEY_ID, d.id).build())
                    .setConstraints(reseau)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(ctx).enqueueUniqueWork("depot-${d.id}", ExistingWorkPolicy.REPLACE, req)
            }
        }
    }
}

/** AOO-47 : fait avancer les suppressions demandées par Laurent ; réessaie tant qu'il reste à faire. */
class SuppressionWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val drive = DriveAuth.lastAccount(ctx)?.let { GiseleDrive(ctx, it) }
        val reste = Suppressions.executer(ctx, drive)
        ReleveStore.rafraichir(ctx)
        // Gisele traite à son rythme : relève rapprochée tant qu'une demande attend.
        if (reste) plusTard(ctx)
        return Result.success()
    }

    companion object {
        /** Geste de Laurent (demande ou Réessayer) : passe immédiate, sans contrainte réseau pour le téléphone. */
        fun maintenant(ctx: Context) {
            val r = OneTimeWorkRequestBuilder<SuppressionWorker>().build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("suppression-maintenant", ExistingWorkPolicy.REPLACE, r)
        }

        fun plusTard(ctx: Context) {
            val r = OneTimeWorkRequestBuilder<SuppressionWorker>().setConstraints(reseau)
                .setInitialDelay(5, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("suppression-plus-tard", ExistingWorkPolicy.REPLACE, r)
        }
    }
}

/**
 * Lit l'accusé de Gisele sur chaque fichier déposé. Suppression locale
 * seulement si properties.gisele_ack == sha256 local (contrat gaudioo-v1).
 */
class AccuseWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        QuestionsStore.rafraichir(ctx) // ne lève jamais ; questions à jour même appli fermée
        if (Suppressions.toutes(ctx).any { it.etat == Suppressions.Etat.DEMANDEE }) SuppressionWorker.maintenant(ctx)
        val attente = DepotStore.all(ctx).filter { it.state == Depot.DEPOSITED && it.driveId != null }
        if (attente.isEmpty()) return Result.success()
        val account = DriveAuth.lastAccount(ctx) ?: return Result.retry()
        val drive = GiseleDrive(ctx, account)
        var erreur = false
        var retires = false
        for (d in attente) {
            try {
                val ack = drive.accuse(d.driveId!!)
                if (ack != null && ack == d.sha256) {
                    val uri = Uri.parse(d.uri)
                    val n = if (d.texte) (if (java.io.File(uri.path!!).delete()) 1 else 0)
                        else ctx.contentResolver.delete(uri, null, null)
                    Log.i(TAG, "accusé Gisele ${d.driveName} ⇒ suppression locale ($n)")
                    DepotStore.remove(ctx, d.id)
                    retires = true
                } else if (ack != null) {
                    Log.w(TAG, "accusé ${d.driveName} ≠ sha256 local, conservé")
                }
            } catch (e: Exception) {
                Log.e(TAG, "lecture accusé ${d.driveName}", e); erreur = true
            }
        }
        // La fiche locale partie, seul le relevé du Drive montre encore l'enregistrement.
        if (retires) ReleveStore.rafraichir(ctx)
        return if (erreur) Result.retry() else Result.success()
    }

    companion object {
        private const val TAG = "GaudiooAccuse"

        /** Relève périodique (15 min, minimum Android) + une relève rapprochée. */
        fun planifier(ctx: Context) {
            val p = PeriodicWorkRequestBuilder<AccuseWorker>(15, TimeUnit.MINUTES).setConstraints(reseau).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("accuse-gisele", ExistingPeriodicWorkPolicy.KEEP, p)
        }

        fun bientot(ctx: Context) {
            val r = OneTimeWorkRequestBuilder<AccuseWorker>().setConstraints(reseau)
                .setInitialDelay(2, TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("accuse-bientot", ExistingWorkPolicy.REPLACE, r)
        }

        fun maintenant(ctx: Context) {
            val r = OneTimeWorkRequestBuilder<AccuseWorker>().setConstraints(reseau).build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("accuse-maintenant", ExistingWorkPolicy.REPLACE, r)
        }
    }
}
