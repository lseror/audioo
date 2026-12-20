package com.serortech.audioo.flavor

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.serortech.audioo.depot.AccuseWorker
import com.serortech.audioo.depot.Depot
import com.serortech.audioo.depot.DepotStore
import com.serortech.audioo.depot.DepotWorker
import com.serortech.audioo.depot.GaudiooSession
import com.serortech.audioo.depot.Reponses
import com.serortech.audioo.depot.TypeEnregistrement
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/** Points d'extension de la saveur Gaudioo (dépôts pour Gisele, AOO-41). */
object Flavor {
    const val NAME = "Gaudioo"

    /** Un enregistrement = un fichier : pas de découpe à 20 min ni après un appel. */
    const val SPLIT_SESSIONS = false

    private const val TAG = "GaudiooFlavor"

    /** E/S lourdes (sha256, durée, fiches) hors thread principal : un service bloqué = ANR = kill. */
    private val io = Executors.newSingleThreadExecutor()

    fun filename(now: Date, counter: Int): String {
        val c = GaudiooSession.courant(ctxApp ?: return "gaudioo_${fmt.format(now)}_${counter}.ogg")
        return "gaudioo_${fmt.format(now)}_${c.type.code}_${counter.toString().padStart(3, '0')}.ogg"
    }

    @Volatile private var ctxApp: Context? = null

    /**
     * Création du service (démarrage normal ou relance après arrêt du processus) :
     * tout segment resté RECORDING est un orphelin ⇒ finalisé et mis en dépôt.
     */
    fun onServiceCreated(ctx: Context) {
        ctxApp = ctx.applicationContext
        AccuseWorker.planifier(ctx)
        // Instantané pris AVANT le premier segment de ce service : seuls les
        // segments d'un processus précédent sont orphelins.
        val avant = DepotStore.all(ctx)
        io.execute { for (d in avant) {
            when (d.state) {
                Depot.RECORDING -> {
                    Log.w(TAG, "orphelin repris après arrêt brutal : ${d.filename}")
                    try {
                        ctx.contentResolver.update(Uri.parse(d.uri),
                            ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                    } catch (e: Exception) { Log.e(TAG, "IS_PENDING orphelin", e) }
                    preparer(ctx, d.copy(finMs = d.lastAliveMs ?: System.currentTimeMillis()))
                }
                Depot.READY -> DepotWorker.enqueue(ctx, d.id)
            }
        } }
    }

    fun onSegmentStarted(ctx: Context, uri: Uri, filename: String, startedAtMs: Long) {
        ctxApp = ctx.applicationContext
        val c = GaudiooSession.courant(ctx)
        val partie = GaudiooSession.partieSuivante(ctx)
        DepotStore.save(ctx, Depot(
            id = UUID.randomUUID().toString(), uri = uri.toString(), filename = filename,
            type = c.type.code, temoin = c.temoin, recordingId = c.recordingId, partie = partie,
            debutMs = startedAtMs, lastAliveMs = startedAtMs,
            consentT = c.consentT, consentPartie = c.consentPartie,
            questionId = c.questionId, theme = c.theme, reponseN = c.reponseN,
            corrigeId = c.corrigeId, natureDetail = c.natureDetail,
        ))
        // Comptée seulement une fois le micro ouvert ; mêmes recordingId ⇒ une seule réponse.
        // Une correction n'est pas une nouvelle réponse.
        if (c.corrigeId == null) c.questionId?.let { Reponses.noter(ctx, c.qui, it, c.recordingId) }
    }

    fun onTick(ctx: Context, nowMs: Long) {
        io.execute { enCours(ctx)?.let { d -> DepotStore.update(ctx, d.id) { it.copy(lastAliveMs = nowMs) } } }
    }

    fun onSegmentFinalized(ctx: Context, uri: Uri, filename: String, endedAtMs: Long) {
        io.execute {
            val d = DepotStore.byUri(ctx, uri.toString())
            if (d == null) Log.e(TAG, "fiche introuvable pour $filename, fichier conservé localement")
            else preparer(ctx, d.copy(finMs = endedAtMs))
        }
    }

    /** Segment en cours d'enregistrement (au plus un). */
    fun enCours(ctx: Context): Depot? = DepotStore.all(ctx).lastOrNull { it.state == Depot.RECORDING }

    /** « Le témoin donne son accord » : seconde dans la partie en cours. */
    fun noterConsentement(ctx: Context, nowMs: Long): Int? {
        val d = enCours(ctx) ?: return null
        val t = ((nowMs - d.debutMs) / 1000).toInt()
        GaudiooSession.noterConsentement(ctx, t, d.partie)
        DepotStore.update(ctx, d.id) { it.copy(consentT = t, consentPartie = d.partie) }
        return t
    }

    /** Consentement saisi après coup pour un enregistrement bloqué. */
    fun consentementApresCoup(ctx: Context, id: String, t: Int) {
        val d = DepotStore.update(ctx, id) { it.copy(consentT = t, consentPartie = it.partie, state = Depot.READY) } ?: return
        DepotWorker.enqueue(ctx, d.id)
    }

    /** sha256, taille, durée ; puis READY (envoi) ou BLOCKED_CONSENT (témoin sans accord). */
    private fun preparer(ctx: Context, d0: Depot) {
        val uri = Uri.parse(d0.uri)
        val (sha, taille) = try { sha256(ctx, uri) } catch (e: Exception) {
            // Fiche laissée en RECORDING : nouvel essai à la prochaine création du service.
            Log.e(TAG, "lecture impossible ${d0.filename}", e)
            DepotStore.save(ctx, d0); return
        }
        val duree = dureeS(ctx, uri) ?: (((d0.finMs ?: d0.debutMs) - d0.debutMs) / 1000).toInt()
        val bloque = d0.type == TypeEnregistrement.TEMOIN.code && d0.consentT == null
        val d = d0.copy(sha256 = sha, taille = taille, dureeS = duree,
            state = if (bloque) Depot.BLOCKED_CONSENT else Depot.READY)
        DepotStore.save(ctx, d)
        if (!bloque) DepotWorker.enqueue(ctx, d.id)
    }

    private fun sha256(ctx: Context, uri: Uri): Pair<String, Long> {
        val md = MessageDigest.getInstance("SHA-256")
        var n = 0L
        ctx.contentResolver.openInputStream(uri)!!.use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) { val r = s.read(buf); if (r < 0) break; md.update(buf, 0, r); n += r }
        }
        return md.digest().joinToString("") { "%02x".format(it) } to n
    }

    private fun dureeS(ctx: Context, uri: Uri): Int? = try {
        MediaMetadataRetriever().run {
            try {
                setDataSource(ctx, uri)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { ((it + 500) / 1000).toInt() }
            } finally { release() }
        }
    } catch (_: Exception) { null }

    private val fmt = SimpleDateFormat("yyyy-MM-dd_HH'h'mm", Locale.US)
}
