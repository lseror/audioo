package com.serortech.audioo.depot

import android.content.Context
import java.util.UUID

/** Type d'enregistrement, tel que le contrat gaudioo-v1 de Gisele le nomme. */
enum class TypeEnregistrement(val code: String, val libelle: String) {
    LAURENT("laurent", "Laurent"),
    TEMOIN("temoin", "Témoin"),
    BANDE_SON("bande_son", "Bande son");

    companion object { fun of(code: String?) = entries.firstOrNull { it.code == code } ?: LAURENT }
}

/**
 * Enregistrement en cours, choisi avant le démarrage. Persisté : un redémarrage
 * du processus reprend avec le même type, le même témoin et le même consentement.
 */
object GaudiooSession {
    private const val PREFS = "gaudioo_session"

    data class Courant(
        val type: TypeEnregistrement,
        val temoin: String?,
        val recordingId: String,
        val partie: Int,
        /** Case d'accord du témoin cochée (ms UTC), avant le démarrage ; null hors témoin. */
        val consentLeMs: Long?,
        val questionId: String?,
        val theme: String?,
        val reponseN: Int?,
        val questionTexte: String?,
        val corrigeId: String?,
        val natureDetail: String?,
    ) {
        /** Qui parle, au sens de `pour` dans questions.json. */
        val qui: String get() = temoin?.let { GiseleDrive.slug(it) } ?: type.code
    }

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun courant(ctx: Context): Courant = p(ctx).let {
        Courant(
            type = TypeEnregistrement.of(it.getString("type", null)),
            temoin = it.getString("temoin", null),
            recordingId = it.getString("recordingId", null) ?: UUID.randomUUID().toString(),
            partie = it.getInt("partie", 0),
            consentLeMs = if (it.contains("consentLeMs")) it.getLong("consentLeMs", 0) else null,
            questionId = it.getString("questionId", null),
            theme = it.getString("theme", null),
            reponseN = if (it.contains("reponseN")) it.getInt("reponseN", 0) else null,
            questionTexte = it.getString("questionTexte", null),
            corrigeId = it.getString("corrigeId", null),
            natureDetail = it.getString("natureDetail", null),
        )
    }

    /** Nouveau choix utilisateur, juste avant « Enregistrer » (libre) ou « Répondre » ([question]). */
    fun commencer(ctx: Context, type: TypeEnregistrement, temoin: String?, question: Question? = null, consentLeMs: Long? = null) {
        require(type != TypeEnregistrement.TEMOIN || consentLeMs != null) { "témoin sans accord" }
        p(ctx).edit().clear()
            .putString("type", type.code)
            .putString("temoin", temoin?.trim()?.takeIf { type == TypeEnregistrement.TEMOIN && it.isNotEmpty() })
            .putString("recordingId", UUID.randomUUID().toString())
            .putInt("partie", 0)
            .apply { if (type == TypeEnregistrement.TEMOIN) putLong("consentLeMs", consentLeMs!!) }
            .commit()
        if (question != null) {
            val n = Reponses.nombre(ctx, courant(ctx).qui, question.id) + 1
            p(ctx).edit().putString("questionId", question.id).putString("theme", question.theme)
                .putInt("reponseN", n).putString("questionTexte", question.texte).commit()
        }
    }

    /**
     * Correction parlée de [origine] : toujours la parole de Laurent, avec son
     * propre enregistrement_id ; question et numéro recopiés de l'origine.
     */
    fun commencerCorrection(ctx: Context, origine: Captation, detail: String?, questionTexte: String?) {
        commencer(ctx, TypeEnregistrement.LAURENT, null)
        p(ctx).edit().putString("corrigeId", origine.id).putString("natureDetail", detail)
            .putString("questionId", origine.questionId).putString("theme", origine.theme)
            .putString("questionTexte", questionTexte)
            .apply { origine.reponseN?.let { putInt("reponseN", it) } }
            .commit()
    }

    /** Numéro de la partie suivante (une partie par fichier, nouvelle après un arrêt brutal). */
    fun partieSuivante(ctx: Context): Int {
        val n = p(ctx).getInt("partie", 0) + 1
        p(ctx).edit().putInt("partie", n).commit()
        return n
    }
}
