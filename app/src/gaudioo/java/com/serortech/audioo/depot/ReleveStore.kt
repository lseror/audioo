package com.serortech.audioo.depot

import android.content.Context
import android.util.Log
import com.serortech.audioo.drive.DriveAuth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Relevé des dépôts et des transcriptions (AOO-45), lisible hors ligne. Lecture
 * seule sur le Drive. Copies dans noBackupFilesDir : elles ne partent pas dans
 * la sauvegarde Android. Un fichier retiré du Drive est retiré du téléphone.
 */
object ReleveStore {
    private const val TAG = "GaudiooReleve"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val verrou = Mutex()

    private val _contenu = MutableStateFlow(Releve())
    val contenu: StateFlow<Releve> = _contenu
    private val _erreur = MutableStateFlow<String?>(null)
    val erreur: StateFlow<String?> = _erreur
    private val _occupe = MutableStateFlow(false)
    val occupe: StateFlow<Boolean> = _occupe
    private var charge = false

    private fun racine(ctx: Context) = File(ctx.applicationContext.noBackupFilesDir, "releve")
    private fun liste(ctx: Context) = File(racine(ctx), "depots.json")
    private fun dossier(ctx: Context, nom: String) = File(racine(ctx), nom).apply { mkdirs() }

    fun rafraichirAsync(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch { rafraichir(app) }
    }

    suspend fun rafraichir(ctx: Context) = verrou.withLock {
        _occupe.value = true
        try {
            if (!charge) { _contenu.value = lireLocal(ctx); charge = true }
            if (!DriveAuth.isSignedInWithDrive(ctx)) return@withLock
            val drive = GiseleDrive(ctx, DriveAuth.lastAccount(ctx)!!)
            val depots = drive.lister("schema", GiseleDrive.SCHEMA)
            ecrire(liste(ctx), Releve.depotsVersJson(depots))

            var rates = 0
            // Nom local = clé + date Drive : une transcription refaite est relue, sinon aucun téléchargement.
            // Laurent seul : les transcriptions de témoins ne viennent pas sur le téléphone.
            val shaLaurent = depots.filter { it.props["type"] == TypeEnregistrement.LAURENT.code }
                .mapNotNull { it.props["sha256"] }.toSet()
            val transcriptions = drive.lister("schema", Releve.SCHEMA_TRANSCRIPTION)
                .filter { it.props["audio_sha256"] in shaLaurent }
                .groupBy { it.props.getValue("audio_sha256") }
                .map { (sha, l) -> sha to l.maxBy { it.modifieMs } }
            rates += synchroniser(dossier(ctx, TRANSCRIPTIONS), transcriptions.associate { (sha, f) ->
                "$sha.${f.modifieMs}" to { Releve.lireTranscription(drive.lireTexte(f.id), sha) }
            })
            rates += synchroniser(dossier(ctx, TEXTES), depots.filter { Releve.estTexte(it) }
                .associate { f -> "${f.id}.0" to { drive.lireTexte(f.id) } })

            _contenu.value = lireLocal(ctx)
            _erreur.value = if (rates == 0) null else "$rates texte(s) non lu(s)"
        } catch (e: Exception) {
            Log.e(TAG, "relevé", e)
            _erreur.value = e.message?.take(200) ?: e.javaClass.simpleName
        } finally {
            _occupe.value = false
        }
    }

    /** Télécharge ce qui manque, retire ce qui n'est plus voulu ; rend le nombre d'échecs. */
    private fun synchroniser(dir: File, voulus: Map<String, () -> String>): Int {
        var rates = 0
        val gardes = voulus.keys.toMutableSet()
        for ((nom, lire) in voulus) {
            if (File(dir, nom).exists()) continue
            try { ecrire(File(dir, nom), lire()) } catch (e: Exception) {
                Log.e(TAG, "lecture ${dir.name}/$nom", e); rates++
                // Version précédente gardée tant que la nouvelle n'est pas lue.
                dir.list().orEmpty().filterTo(gardes) { it.substringBefore('.') == nom.substringBefore('.') }
            }
        }
        dir.listFiles().orEmpty().filter { it.name !in gardes }.forEach { it.delete() }
        return rates
    }

    private fun ecrire(f: File, s: String) {
        f.parentFile!!.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(s)
        check(tmp.renameTo(f)) { "écriture impossible : ${f.name}" }
    }

    private fun lireLocal(ctx: Context) = Releve(
        depots = liste(ctx).takeIf { it.exists() }
            ?.let { f -> runCatching { Releve.depotsDeJson(f.readText()) }.getOrNull() }.orEmpty(),
        transcriptions = textes(dossier(ctx, TRANSCRIPTIONS)),
        textes = textes(dossier(ctx, TEXTES)),
    )

    private fun textes(dir: File): Map<String, String> =
        dir.listFiles().orEmpty().filter { !it.name.endsWith(".tmp") }
            .associate { it.name.substringBefore('.') to it.readText() }

    private const val TRANSCRIPTIONS = "transcriptions"
    private const val TEXTES = "textes"
}
