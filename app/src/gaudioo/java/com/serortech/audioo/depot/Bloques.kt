package com.serortech.audioo.depot

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.time.Instant

/**
 * AOO-46 : enregistrement témoin bloqué (sans accord). Deux gestes de Laurent,
 * rien d'automatique : jamais envoyé sans accord, jamais effacé sans geste.
 */
object Bloques {
    private const val TAG = "GaudiooBloques"
    const val JOURNAL = "suppressions-bloques.log"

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
        val n = try {
            val uri = Uri.parse(d.uri)
            if (d.texte) (if (File(uri.path!!).delete()) 1 else 0) else ctx.contentResolver.delete(uri, null, null)
        } catch (e: Exception) {
            Log.e(TAG, "suppression ${d.filename}", e); return false
        }
        File(ctx.applicationContext.filesDir, JOURNAL).appendText(
            "${Instant.ofEpochMilli(leMs)};${d.filename};${d.temoin ?: ""};${d.sha256 ?: ""};audio_effaces=$n\n")
        DepotStore.remove(ctx, d.id)
        Log.i(TAG, "bloqué supprimé par Laurent : ${d.filename} ($n)")
        return true
    }
}
