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
 * Questions de Gisele, gardées sur le téléphone pour l'usage hors ligne.
 * La copie n'est remplacée que par un fichier lu ET compris : absent, illisible
 * ou de schéma inconnu ⇒ dernière liste valide conservée.
 */
object QuestionsStore {
    private const val TAG = "GaudiooQuestions"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val verrou = Mutex()

    private val _contenu = MutableStateFlow<Questions?>(null)
    val contenu: StateFlow<Questions?> = _contenu
    private val _erreur = MutableStateFlow<String?>(null)
    val erreur: StateFlow<String?> = _erreur
    private val _occupe = MutableStateFlow(false)
    val occupe: StateFlow<Boolean> = _occupe

    private fun fichier(ctx: Context) = File(ctx.applicationContext.filesDir, "questions.json")

    fun rafraichirAsync(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch { rafraichir(app) }
    }

    suspend fun rafraichir(ctx: Context) = verrou.withLock {
        _occupe.value = true
        try {
            if (_contenu.value == null && fichier(ctx).exists()) {
                _contenu.value = runCatching { Questions.parse(fichier(ctx).readText()) }.getOrNull()
            }
            if (!DriveAuth.isSignedInWithDrive(ctx)) return@withLock
            val drive = GiseleDrive(ctx, DriveAuth.lastAccount(ctx)!!)
            val id = drive.visibles(GiseleDrive.ROLE_QUESTIONS).firstOrNull()
            if (id == null) { _erreur.value = "aucun fichier de questions sur le Drive"; return@withLock }
            val json = drive.lireTexte(id)
            val q = Questions.parse(json)
            val tmp = File(ctx.filesDir, "questions.json.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(fichier(ctx))) Log.e(TAG, "copie locale non remplacée")
            _contenu.value = q
            _erreur.value = null
        } catch (e: Exception) {
            Log.e(TAG, "relecture des questions", e)
            _erreur.value = e.message?.take(200) ?: e.javaClass.simpleName
        } finally {
            _occupe.value = false
        }
    }
}

/**
 * Réponses déjà enregistrées, par personne et par question. Tenu à part des
 * fiches de dépôt, qui disparaissent après l'accusé de Gisele. Une réponse en
 * plusieurs parties compte une fois (clé : recordingId).
 */
object Reponses {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("gaudioo_reponses", Context.MODE_PRIVATE)
    private fun cle(qui: String, questionId: String) = "$qui|$questionId"

    fun nombre(ctx: Context, qui: String, questionId: String): Int =
        p(ctx).getStringSet(cle(qui, questionId), null)?.size ?: 0

    fun noter(ctx: Context, qui: String, questionId: String, recordingId: String) {
        val k = cle(qui, questionId)
        p(ctx).edit().putStringSet(k, p(ctx).getStringSet(k, null).orEmpty() + recordingId).commit()
    }
}
