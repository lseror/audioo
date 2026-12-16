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
        val consentT: Int?,
        val consentPartie: Int?,
    )

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun courant(ctx: Context): Courant = p(ctx).let {
        Courant(
            type = TypeEnregistrement.of(it.getString("type", null)),
            temoin = it.getString("temoin", null),
            recordingId = it.getString("recordingId", null) ?: UUID.randomUUID().toString(),
            partie = it.getInt("partie", 0),
            consentT = if (it.contains("consentT")) it.getInt("consentT", 0) else null,
            consentPartie = if (it.contains("consentPartie")) it.getInt("consentPartie", 0) else null,
        )
    }

    /** Nouveau choix utilisateur, juste avant « Enregistrer ». */
    fun commencer(ctx: Context, type: TypeEnregistrement, temoin: String?) {
        p(ctx).edit().clear()
            .putString("type", type.code)
            .putString("temoin", temoin?.trim()?.takeIf { type == TypeEnregistrement.TEMOIN && it.isNotEmpty() })
            .putString("recordingId", UUID.randomUUID().toString())
            .putInt("partie", 0)
            .commit()
    }

    /** Numéro de la partie suivante (une partie par fichier, nouvelle après un arrêt brutal). */
    fun partieSuivante(ctx: Context): Int {
        val n = p(ctx).getInt("partie", 0) + 1
        p(ctx).edit().putInt("partie", n).commit()
        return n
    }

    fun noterConsentement(ctx: Context, t: Int, partie: Int) {
        p(ctx).edit().putInt("consentT", t).putInt("consentPartie", partie).commit()
    }
}
