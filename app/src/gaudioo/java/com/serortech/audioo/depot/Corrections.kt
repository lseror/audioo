package com.serortech.audioo.depot

import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Corrections écrites (AOO-45) : un fichier neuf par correction, jamais une modification de l'origine. */
object Corrections {
    const val AJOUT = "ajout"
    const val ERREUR = "erreur"

    /** Fiche de dépôt d'une correction écrite. */
    fun fiche(id: String, uri: String, octets: ByteArray, origine: Captation, detail: String?, maintenant: Long) = Depot(
        id = id, uri = uri, filename = "$id.txt", type = TypeEnregistrement.LAURENT.code, temoin = null,
        recordingId = id, partie = 1, debutMs = maintenant, state = Depot.READY,
        sha256 = MessageDigest.getInstance("SHA-256").digest(octets).joinToString("") { "%02x".format(it) },
        taille = octets.size.toLong(), questionId = origine.questionId, theme = origine.theme,
        reponseN = origine.reponseN, corrigeId = origine.id, natureDetail = detail, texte = true,
    )

    /** Écrit le texte puis sa fiche, et lance l'envoi. Texte vide refusé (contrat). */
    fun ecrire(ctx: Context, origine: Captation, texte: String, detail: String?) {
        require(texte.isNotBlank()) { "texte vide" }
        val id = UUID.randomUUID().toString()
        val f = File(File(ctx.applicationContext.filesDir, "corrections").apply { mkdirs() }, "$id.txt")
        val octets = texte.toByteArray(Charsets.UTF_8)
        f.writeBytes(octets)
        DepotStore.save(ctx, fiche(id, Uri.fromFile(f).toString(), octets, origine, detail, System.currentTimeMillis()))
        DepotWorker.enqueue(ctx, id)
    }

    fun texteLocal(d: Depot): String? = runCatching { File(Uri.parse(d.uri).path!!).readText() }.getOrNull()

    /** Brouillon par réponse : une saisie en cours survit à un changement d'écran ou à un arrêt. */
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("gaudioo_brouillons", Context.MODE_PRIVATE)
    fun brouillon(ctx: Context, id: String): String = p(ctx).getString(id, null).orEmpty()
    fun garderBrouillon(ctx: Context, id: String, texte: String) =
        p(ctx).edit().apply { if (texte.isEmpty()) remove(id) else putString(id, texte) }.apply()
}
