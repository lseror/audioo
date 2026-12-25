package com.serortech.audioo.depot

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.WorkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File

/**
 * Suppression d'enregistrements par Laurent (AOO-47), contrat gaudioo-suppression-v1.
 *
 * Une demande vise des identifiants explicites (enregistrement_id), jamais un filtre.
 * - Téléphone : audio et fiche effacés définitivement.
 * - Drive : sur chaque partie, Gaudioo pose suppression_demandee ; Gisele met la
 *   transcription à la corbeille et retire l'enregistrement de la biographie, puis pose
 *   gisele_supprime (ou gisele_suppression_echec). L'original reste en archive chez
 *   Gisele (S3 sous Object Lock, règle SC-306) : la destruction de l'archive est hors contrat.
 *   Gaudioo met alors l'audio à la corbeille du Drive (récupérable 30 jours), seulement
 *   si gisele_ack est présent (deux copies vérifiées chez Gisele).
 * « Supprimé » seulement après l'accusé de Gisele et la corbeille ; rejouable sans effet double.
 * Aucune suppression automatique : rien ne crée de demande hors du geste de Laurent.
 */
object Suppressions {
    private const val TAG = "GaudiooSuppr"
    const val JOURNAL = "suppressions.log"

    // Properties du contrat gaudioo-suppression-v1.
    const val P_DEMANDEE = "suppression_demandee"
    const val P_PAR = "suppression_par"
    const val P_SUPPRIME = "gisele_supprime"
    const val P_DETAIL = "gisele_supprime_detail"
    const val P_ECHEC = "gisele_suppression_echec"
    const val P_UTILISE = "gisele_utilise"
    const val P_TRANSCRIPTION = "gisele_transcription"
    const val P_ACK = "gisele_ack"

    enum class Etat { DEMANDEE, SUPPRIMEE, ECHEC }

    data class Demande(
        val id: String,
        val demandeLeMs: Long,
        val resume: String,
        val etat: Etat = Etat.DEMANDEE,
        /** Échec réseau ou Drive de la dernière passe (rejouable). */
        val erreur: String? = null,
        /** Refus ou échec déclaré par Gisele (gisele_suppression_echec). */
        val giseleEchec: String? = null,
        /** Ce qui a été effacé, pour l'écran : téléphone, corbeille Drive, accusé Gisele. */
        val telephone: Int = 0,
        val corbeille: Int = 0,
        /** Une copie a été vue sur le Drive : la fin exige alors une relecture du Drive. */
        val vuDrive: Boolean = false,
        val detailGisele: String? = null,
        val supprimeLeMs: Long? = null,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("id", id); put("demandeLe", demandeLeMs); put("resume", resume); put("etat", etat.name)
            putOpt("erreur", erreur); putOpt("giseleEchec", giseleEchec)
            put("telephone", telephone); put("corbeille", corbeille); if (vuDrive) put("vuDrive", true)
            putOpt("detailGisele", detailGisele); putOpt("supprimeLe", supprimeLeMs)
        }

        companion object {
            fun fromJson(o: JSONObject) = Demande(
                id = o.getString("id"), demandeLeMs = o.getLong("demandeLe"), resume = o.optString("resume"),
                etat = Etat.valueOf(o.getString("etat")),
                erreur = o.optString("erreur").takeIf { o.has("erreur") },
                giseleEchec = o.optString("giseleEchec").takeIf { o.has("giseleEchec") },
                telephone = o.optInt("telephone"), corbeille = o.optInt("corbeille"), vuDrive = o.optBoolean("vuDrive"),
                detailGisele = o.optString("detailGisele").takeIf { o.has("detailGisele") },
                supprimeLeMs = if (o.has("supprimeLe")) o.getLong("supprimeLe") else null,
            )
        }
    }

    /** Ce que le Drive doit offrir à la suppression ; [GiseleDrive] en production, un faux en test. */
    interface Drive {
        /** Fichiers non mis à la corbeille de cet enregistrement (toutes parties), avec leurs properties. */
        fun parties(enregistrementId: String): List<FichierDrive>
        fun poser(fileId: String, props: Map<String, String>)
        fun corbeille(fileId: String)
    }

    private val lock = Any()
    private val _demandes = MutableStateFlow<List<Demande>>(emptyList())
    val demandes: StateFlow<List<Demande>> = _demandes

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "suppressions").apply { mkdirs() }

    fun get(ctx: Context, id: String): Demande? = synchronized(lock) {
        val f = File(dir(ctx), "${fichier(id)}.json")
        if (!f.exists()) null else runCatching { Demande.fromJson(JSONObject(f.readText())) }.getOrNull()
    }

    fun toutes(ctx: Context): List<Demande> = synchronized(lock) {
        dir(ctx).listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { runCatching { Demande.fromJson(JSONObject(it.readText())) }.getOrNull() }
            .sortedByDescending { it.demandeLeMs }
    }.also { _demandes.value = it }

    /** Une demande existe (en cours ou finie) : l'enregistrement ne doit plus être envoyé. */
    fun demandee(ctx: Context, enregistrementId: String) = get(ctx, enregistrementId) != null

    private fun sauver(ctx: Context, d: Demande) = synchronized(lock) {
        val f = File(dir(ctx), "${fichier(d.id)}.json")
        val tmp = File(f.path + ".tmp")
        tmp.writeText(d.toJson().toString())
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }.also { toutes(ctx) }

    private fun fichier(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    fun journal(ctx: Context, leMs: Long, quoi: String) {
        File(ctx.applicationContext.filesDir, JOURNAL)
            .appendText("${GiseleDrive.iso(leMs)};laurent;$quoi\n")
    }

    /**
     * Geste de Laurent, après confirmation : une demande par identifiant explicite.
     * Liste vide refusée. Une demande déjà faite n'est pas refaite. Rend les identifiants retenus.
     */
    fun demander(ctx: Context, cibles: List<Captation>, leMs: Long = System.currentTimeMillis()): List<String> {
        require(cibles.isNotEmpty()) { "aucun enregistrement désigné" }
        val retenus = mutableListOf<String>()
        // Une correction suit son origine : sinon elle resterait seule chez Gisele.
        for (c in cibles.flatMap { listOf(it) + it.corrections }.distinctBy { it.id }) {
            if (get(ctx, c.id) != null) continue
            val resume = listOfNotNull(GiseleDrive.iso(c.debutMs), c.type.code, c.temoin).joinToString(" ")
            sauver(ctx, Demande(c.id, leMs, resume))
            journal(ctx, leMs, "demande;${c.id};$resume")
            retenus += c.id
        }
        return retenus
    }

    /** Efface du téléphone l'audio (ou le texte) et la fiche d'une partie ; false si l'audio n'a pas pu l'être. */
    fun effacerLocal(ctx: Context, d: Depot): Boolean {
        val n = try {
            val uri = Uri.parse(d.uri)
            if (d.texte || uri.scheme == "file") (if (File(uri.path!!).let { !it.exists() || it.delete() }) 1 else 0)
            else ctx.contentResolver.delete(uri, null, null)
        } catch (e: Exception) {
            Log.e(TAG, "effacement ${d.filename}", e); return false
        }
        DepotStore.remove(ctx, d.id)
        Log.i(TAG, "effacé du téléphone : ${d.filename} ($n)")
        return true
    }

    /**
     * Une passe sur toutes les demandes en cours. [drive] null = pas de compte :
     * seules les parties jamais envoyées avancent. Rend true s'il reste à faire.
     */
    fun executer(ctx: Context, drive: Drive?, leMs: Long = System.currentTimeMillis()): Boolean {
        var reste = false
        for (dem in toutes(ctx).filter { it.etat != Etat.SUPPRIMEE }) {
            var d = dem.copy(erreur = null)
            try {
                // 1. Téléphone. Un envoi en file est annulé. Une partie qui a pu partir
                //    (à envoyer, envoyée) n'est effacée qu'après relecture du Drive : sinon
                //    « jamais envoyé » serait cru, pas vérifié. Bloquée = jamais mise en file.
                val surDrive = drive?.parties(d.id)
                if (!surDrive.isNullOrEmpty()) d = d.copy(vuDrive = true)
                for (loc in DepotStore.all(ctx).filter { it.recordingId == d.id }) {
                    if (loc.state == Depot.RECORDING) continue
                    runCatching { WorkManager.getInstance(ctx).cancelUniqueWork("depot-${loc.id}") }
                    if (loc.state != Depot.BLOCKED_CONSENT && surDrive == null) {
                        d = d.copy(erreur = "pas de compte Drive : envoi éventuel non vérifié, ${loc.filename} gardé")
                        continue
                    }
                    if (effacerLocal(ctx, loc)) {
                        d = d.copy(telephone = d.telephone + 1)
                        journal(ctx, leMs, "telephone;${d.id};${loc.filename}")
                    } else d = d.copy(erreur = "effacement impossible sur le téléphone : ${loc.filename}")
                }
                // 2. Drive et Gisele.
                if (drive == null) {
                    if (d.erreur == null && !d.vuDrive && DepotStore.all(ctx).none { it.recordingId == d.id }) {
                        // Bloqué seulement : jamais mis en file, donc jamais sur le Drive.
                        d = d.copy(etat = Etat.SUPPRIMEE, supprimeLeMs = leMs)
                        journal(ctx, leMs, "supprime;${d.id};telephone=${d.telephone};corbeille=0;gisele=-")
                    }
                } else {
                    val parties = surDrive!!
                    var echec: String? = null
                    var detail = d.detailGisele
                    for (f in parties) {
                        val p = f.props
                        when {
                            p[P_SUPPRIME] != null && p[P_ACK] != null -> {
                                drive.corbeille(f.id)
                                detail = p[P_DETAIL] ?: detail ?: ""
                                d = d.copy(corbeille = d.corbeille + 1)
                                journal(ctx, leMs, "corbeille;${d.id};${f.nom};gisele=${p[P_SUPPRIME]}")
                            }
                            p[P_SUPPRIME] != null -> Unit // accusé sans gisele_ack : pas de corbeille, on attend
                            p[P_ECHEC] != null -> echec = p[P_ECHEC]
                            p[P_DEMANDEE] == null -> {
                                drive.poser(f.id, mapOf(P_DEMANDEE to GiseleDrive.iso(d.demandeLeMs), P_PAR to "laurent"))
                                journal(ctx, leMs, "drive-demande;${d.id};${f.nom}")
                            }
                        }
                    }
                    d = d.copy(giseleEchec = echec, detailGisele = detail)
                    val restants = drive.parties(d.id)
                    val locaux = DepotStore.all(ctx).count { it.recordingId == d.id }
                    if (restants.isEmpty() && locaux == 0 && d.erreur == null) {
                        d = d.copy(etat = Etat.SUPPRIMEE, supprimeLeMs = leMs, giseleEchec = null)
                        journal(ctx, leMs, "supprime;${d.id};telephone=${d.telephone};corbeille=${d.corbeille};gisele=${detail ?: "-"}")
                    } else if (echec != null) d = d.copy(etat = Etat.ECHEC)
                }
            } catch (e: Exception) {
                Log.e(TAG, "suppression ${d.id}", e)
                d = d.copy(erreur = "échec réseau ou Drive : " + (e.message?.take(120) ?: e.javaClass.simpleName))
            }
            if (d.etat != Etat.SUPPRIMEE) reste = true
            sauver(ctx, d)
        }
        return reste
    }

    /** Rejouer une demande en échec (geste de Laurent) : elle repart en DEMANDEE. */
    fun rejouer(ctx: Context, id: String) {
        val d = get(ctx, id) ?: return
        if (d.etat == Etat.SUPPRIMEE) return
        sauver(ctx, d.copy(etat = Etat.DEMANDEE, erreur = null))
    }
}
