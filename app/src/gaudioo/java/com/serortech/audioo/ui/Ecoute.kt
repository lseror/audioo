package com.serortech.audioo.ui

import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** AOO-47 : écoute de l'audio du téléphone avant un effacement définitif. */
@Composable
fun EcouteLocale(uri: String) {
    val ctx = LocalContext.current
    var lecteur by remember(uri) { mutableStateOf<MediaPlayer?>(null) }
    var erreur by remember(uri) { mutableStateOf(false) }
    DisposableEffect(uri) { onDispose { lecteur?.release(); lecteur = null } }
    OutlinedButton(onClick = {
        val l = lecteur
        if (l != null) { l.release(); lecteur = null }
        else lecteur = runCatching {
            MediaPlayer().apply {
                setDataSource(ctx, Uri.parse(uri)); prepare(); start()
                setOnCompletionListener { it.release(); lecteur = null }
            }
        }.onFailure { erreur = true }.getOrNull()
    }) { Text(if (lecteur != null) "Arrêter l'écoute" else if (erreur) "Écoute impossible" else "Écouter") }
}

fun duree(s: Int): String = if (s >= 3600) "%d h %02d min".format(s / 3600, s / 60 % 60)
    else if (s >= 60) "%d min %02d s".format(s / 60, s % 60) else "$s s"
