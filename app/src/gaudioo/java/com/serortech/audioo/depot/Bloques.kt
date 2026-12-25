package com.serortech.audioo.depot

import android.content.Context
import android.util.Log

/**
 * AOO-46 : enregistrement témoin bloqué (sans accord). Deux gestes de Laurent,
 * rien d'automatique : jamais envoyé sans accord, jamais effacé sans geste.
 */
object Bloques {
    private const val TAG = "GaudiooBloques"
    const val JOURNAL = Suppressions.JOURNAL

    /** Case cochée après coup : la fiche passe en READY et part chez Gisele. null si non bloquée. */
    fun donnerAccord(ctx: Context, id: String, leMs: Long = System.currentTimeMillis()): Depot? {
        val d = DepotStore.update(ctx, id) { d ->
            if (d.state != Depot.BLOCKED_CONSENT || d.sha256 == null) d
            else d.copy(consentLeMs = leMs, consentApres = true, state = Depot.READY)
        } ?: return null
        if (d.state != Depot.READY || !d.consentApres) return null
        DepotWorker.enqueue(ctx, d.id)
        return d
    }

    /**
     * Supprime du téléphone l'audio et la fiche d'un enregistrement bloqué, trace
     * la suppression (quand, fichier, témoin, sha256) dans files/[JOURNAL].
     * false si la fiche n'est pas bloquée ou si l'audio n'a pas pu être effacé.
     */
    fun supprimer(ctx: Context, id: String, leMs: Long = System.currentTimeMillis()): Boolean {
        val d = DepotStore.get(ctx, id) ?: return false
        if (d.state != Depot.BLOCKED_CONSENT) return false
        // Même effacement que les suppressions AOO-47 ; trace dans le journal commun.
        if (!Suppressions.effacerLocal(ctx, d)) return false
        Suppressions.journal(ctx, leMs, "bloque-telephone;${d.recordingId};${d.filename};${d.temoin ?: ""};${d.sha256 ?: ""}")
        Log.i(TAG, "bloqué supprimé par Laurent : ${d.filename}")
        return true
    }
}
