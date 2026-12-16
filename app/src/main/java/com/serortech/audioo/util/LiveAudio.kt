package com.serortech.audioo.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** État en direct du service, lu par l'interface (forme d'onde, bouton). */
object LiveAudio {
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording

    /** Niveau micro normalisé 0..1, échantillonné par le service. */
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level

    fun setRecording(v: Boolean) { _recording.value = v; if (!v) _level.value = 0f }
    fun setLevel(v: Float) { _level.value = v.coerceIn(0f, 1f) }
}
