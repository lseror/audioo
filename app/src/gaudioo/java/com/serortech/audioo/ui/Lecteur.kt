package com.serortech.audioo.ui

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * « Écouter » : lit une question à voix haute avec une voix française LOCALE.
 * Les questions peuvent citer des proches : leur texte ne doit pas partir chez
 * un tiers. Pas de voix locale installée ⇒ [disponible] reste faux, bouton masqué.
 */
class Lecteur(ctx: Context) {
    private val _disponible = MutableStateFlow(false)
    val disponible: StateFlow<Boolean> = _disponible
    private var tts: TextToSpeech? = null
    private var voix: Voice? = null

    init {
        tts = TextToSpeech(ctx.applicationContext) { statut ->
            if (statut == TextToSpeech.SUCCESS) choisirVoix() else Log.w(TAG, "synthèse vocale indisponible ($statut)")
        }
    }

    private fun choisirVoix() {
        val t = tts ?: return
        voix = runCatching { t.voices }.getOrNull().orEmpty()
            .filter { estLocale(it.locale.language, it.isNetworkConnectionRequired, it.features.orEmpty()) }
            .maxWithOrNull(compareBy({ it.locale.country == "FR" }, { it.quality }))
        _disponible.value = voix != null
        Log.i(TAG, "voix retenue : ${voix?.name}")
    }

    fun lire(texte: String) {
        val t = tts ?: return
        // Voix reposée à chaque lecture ; refusée ⇒ silence, jamais la voix par défaut.
        if (t.setVoice(voix ?: return) != TextToSpeech.SUCCESS) { _disponible.value = false; return }
        t.speak(texte, TextToSpeech.QUEUE_FLUSH, null, "question")
    }

    fun stop() { tts?.stop() }

    fun fermer() { tts?.shutdown(); tts = null }

    companion object {
        private const val TAG = "GaudiooLecteur"

        fun estLocale(langue: String, reseau: Boolean, features: Set<String>): Boolean =
            langue in setOf("fr", "fra", "fre") && !reseau &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features
    }
}
