package com.serortech.audioo.depot

import org.json.JSONArray
import org.json.JSONObject

/** Fichier vu sur le Drive, réduit à ce que le contrat utilise. */
data class FichierDrive(val id: String, val nom: String, val modifieMs: Long, val props: Map<String, String>)

/** Du moins avancé au plus avancé : l'état d'un enregistrement est celui de sa partie la plus en retard. */
enum class Etat(val libelle: String) {
    EN_COURS("enregistrement en cours"),
    BLOQUE("bloqué, accord du témoin manquant"),
    A_ENVOYER("à envoyer"),
    ENVOYE("envoyé, pas encore reçu par Gisele"),
    ACCUSE_DIFFERENT("accusé de Gisele non conforme"),
    RECU("reçu par Gisele"),
}

/** Un fichier déposé ou à déposer : une partie d'audio, ou une correction écrite. */
data class Partie(
    val enregistrementId: String,
    val partie: Int,
    val type: TypeEnregistrement,
    val temoin: String?,
    val debutMs: Long,
    val dureeS: Int?,
    val taille: Long?,
    val sha256: String?,
    val etat: Etat,
    val questionId: String?,
    val theme: String?,
    val reponseN: Int?,
    val corrigeId: String?,
    val natureDetail: String?,
    val texte: Boolean,
    /** Transcription de l'audio, ou contenu de la correction écrite ; null = pas (encore) disponible. */
    val contenu: String?,
)

/** Un enregistrement complet (toutes ses parties) et les corrections qui le visent. */
data class Captation(val parties: List<Partie>, val corrections: List<Captation> = emptyList()) {
    private val p get() = parties.first()
    val id get() = p.enregistrementId
    val type get() = p.type
    val temoin get() = p.temoin
    val debutMs get() = p.debutMs
    val questionId get() = p.questionId
    val theme get() = p.theme
    val reponseN get() = p.reponseN
    val natureDetail get() = p.natureDetail
    val texte get() = p.texte
    val dureeS: Int? get() = parties.mapNotNull { it.dureeS }.takeIf { it.isNotEmpty() }?.sum()
    val taille: Long? get() = parties.mapNotNull { it.taille }.takeIf { it.isNotEmpty() }?.sum()
    val etat: Etat get() = parties.minOf { it.etat }
}

/** Relevé du Drive, gardé sur le téléphone : dépôts, transcriptions, textes de correction. */
data class Releve(
    val depots: List<FichierDrive> = emptyList(),
    /** sha256 de l'audio → texte (vide = silence). */
    val transcriptions: Map<String, String> = emptyMap(),
    /** id Drive d'une correction écrite → son texte. */
    val textes: Map<String, String> = emptyMap(),
) {
    /**
     * Enregistrements du plus récent au plus ancien, corrections rattachées à
     * leur origine par ordre de date. [locaux] complète ce que le Drive n'a pas
     * encore. Une correction dont l'origine est introuvable reste visible seule.
     */
    fun captations(locaux: List<Depot>, texteLocal: (Depot) -> String?): List<Captation> {
        val parCle = linkedMapOf<Pair<String, Int>, Partie>()
        depots.mapNotNull { partie(it) }.forEach { parCle[it.enregistrementId to it.partie] = it }
        for (d in locaux) {
            val cle = d.recordingId to d.partie
            val contenu = if (d.texte) texteLocal(d) else null
            val vu = parCle[cle]
            parCle[cle] = if (vu == null) partie(d, contenu) else vu.copy(contenu = vu.contenu ?: contenu)
        }
        val tous = parCle.values.groupBy { it.enregistrementId }.values
            .map { l -> Captation(l.sortedBy { it.partie }) }
        val ids = tous.filter { it.parties.first().corrigeId == null }.map { it.id }.toSet()
        val (corrections, origines) = tous.partition { it.parties.first().corrigeId in ids }
        val parOrigine = corrections.groupBy { it.parties.first().corrigeId }
        return origines.map { o -> o.copy(corrections = parOrigine[o.id].orEmpty().sortedBy { it.debutMs }) }
            .sortedByDescending { it.debutMs }
    }

    private fun partie(f: FichierDrive): Partie? {
        val p = f.props
        val id = p["enregistrement_id"] ?: return null
        val type = TypeEnregistrement.entries.firstOrNull { it.code == p["type"] } ?: return null
        val sha = p["sha256"]
        val ack = p["gisele_ack"]
        val texte = estTexte(f)
        return Partie(
            enregistrementId = id, partie = p["partie"]?.toIntOrNull() ?: 1, type = type, temoin = p["temoin"],
            debutMs = p["debut"]?.let { GiseleDrive.deIso(it) } ?: return null,
            dureeS = p["duree_s"]?.toIntOrNull(), taille = p["taille_o"]?.toLongOrNull(), sha256 = sha,
            etat = when (ack) { null -> Etat.ENVOYE; sha -> Etat.RECU; else -> Etat.ACCUSE_DIFFERENT },
            questionId = p["question_id"], theme = p["theme"], reponseN = p["reponse_n"]?.toIntOrNull(),
            corrigeId = p["corrige_enregistrement_id"], natureDetail = p["nature_detail"], texte = texte,
            contenu = if (texte) textes[f.id] else transcriptions[sha],
        )
    }

    private fun partie(d: Depot, contenu: String?) = Partie(
        enregistrementId = d.recordingId, partie = d.partie, type = TypeEnregistrement.of(d.type), temoin = d.temoin,
        debutMs = d.debutMs, dureeS = d.dureeS, taille = d.taille, sha256 = d.sha256,
        etat = when (d.state) {
            Depot.RECORDING -> Etat.EN_COURS
            Depot.BLOCKED_CONSENT -> Etat.BLOQUE
            Depot.DEPOSITED -> Etat.ENVOYE
            else -> Etat.A_ENVOYER
        },
        questionId = d.questionId, theme = d.theme, reponseN = d.reponseN,
        corrigeId = d.corrigeId, natureDetail = d.natureDetail, texte = d.texte,
        contenu = if (d.texte) contenu else transcriptions[d.sha256],
    )

    companion object {
        const val SCHEMA_TRANSCRIPTION = "gisele-transcription-v1"

        fun estTexte(f: FichierDrive) = f.nom.endsWith(".txt")

        /** Texte de la transcription ; exception explicite si ce n'est pas celle de [sha]. */
        fun lireTranscription(json: String, sha: String): String {
            val o = JSONObject(json)
            require(o.optString("schema") == SCHEMA_TRANSCRIPTION) { "schéma inconnu : « ${o.optString("schema")} »" }
            require(o.getString("audio_sha256") == sha) { "transcription d'un autre audio" }
            return o.getString("texte")
        }

        fun depotsVersJson(l: List<FichierDrive>): String = JSONArray().apply {
            l.forEach { f ->
                put(JSONObject().put("id", f.id).put("nom", f.nom).put("modifie", f.modifieMs).put("props", JSONObject(f.props)))
            }
        }.toString()

        fun depotsDeJson(json: String): List<FichierDrive> = JSONArray(json).let { a ->
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val p = o.getJSONObject("props")
                FichierDrive(o.getString("id"), o.getString("nom"), o.getLong("modifie"),
                    p.keys().asSequence().associateWith { p.getString(it) })
            }
        }
    }
}
