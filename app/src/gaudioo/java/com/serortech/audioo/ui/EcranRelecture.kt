package com.serortech.audioo.ui

import android.Manifest
import android.content.pm.PackageManager
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.serortech.audioo.MainActivity
import com.serortech.audioo.depot.Captation
import com.serortech.audioo.depot.Corrections
import com.serortech.audioo.depot.DepotStore
import com.serortech.audioo.depot.GaudiooSession
import com.serortech.audioo.depot.QuestionsStore
import com.serortech.audioo.depot.ReleveStore
import com.serortech.audioo.depot.TypeEnregistrement
import com.serortech.audioo.util.LiveAudio
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Deuxième écran (AOO-45) : relire les enregistrements et les réponses, compléter ou corriger. */
@Composable
fun EcranRelecture(onEnregistre: () -> Unit) {
    val ctx = LocalContext.current
    val releve by ReleveStore.contenu.collectAsState()
    val erreur by ReleveStore.erreur.collectAsState()
    val occupe by ReleveStore.occupe.collectAsState()
    val questions by QuestionsStore.contenu.collectAsState()
    var locaux by remember { mutableStateOf(DepotStore.all(ctx)) }
    var parTheme by rememberSaveable { mutableStateOf(true) }
    var ouverte by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        ReleveStore.rafraichirAsync(ctx)
        while (true) { delay(1500); locaux = DepotStore.all(ctx) }
    }
    val captations = remember(releve, locaux) { releve.captations(locaux, Corrections::texteLocal) }
    val textes = questions?.questions.orEmpty().associate { it.id to it.texte }

    val carte: @Composable (Captation, Boolean) -> Unit = { c, avecQuestion ->
        CarteCaptation(
            c, question = if (avecQuestion) c.questionId?.let { textes[it] ?: it } else null,
            ouverte = ouverte == c.id, onOuvrir = { ouverte = if (ouverte == c.id) null else c.id },
            onTexte = { texte, detail ->
                Corrections.ecrire(ctx, c, texte, detail)
                locaux = DepotStore.all(ctx); ouverte = null
            },
            onAudio = { detail ->
                GaudiooSession.commencerCorrection(ctx, c, detail, c.questionId?.let { textes[it] })
                MainActivity.demarrer(ctx); ouverte = null; onEnregistre()
            },
        )
    }

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(parTheme, { parTheme = true }, { Text("Questions et réponses") })
            FilterChip(!parTheme, { parTheme = false }, { Text("Enregistrements") })
        }
        TextButton(
            onClick = { ReleveStore.rafraichirAsync(ctx); QuestionsStore.rafraichirAsync(ctx) }, enabled = !occupe,
        ) { Text(if (occupe) "Lecture…" else "Actualiser") }
        erreur?.let {
            Text("Relevé incomplet : $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }

        if (!parTheme) {
            if (captations.isEmpty()) Text("Aucun enregistrement.")
            captations.forEach { carte(it, true) }
        } else {
            val reponses = captations.filter { it.questionId != null }.groupBy { it.questionId!! }
            // Question close : affichée seulement si une réponse rattachée reste à relire.
            questions?.questions.orEmpty().filter { it.active || reponses[it.id] != null }
                .sortedWith(compareBy({ it.ordre }, { it.id })).groupBy { it.theme }
                .forEach { (theme, qs) ->
                    Text(questions?.themes?.get(theme) ?: theme, style = MaterialTheme.typography.titleLarge)
                    qs.forEach { q ->
                        Text(q.texte, style = MaterialTheme.typography.titleMedium)
                        val l = reponses[q.id].orEmpty().sortedBy { it.debutMs }
                        if (l.isEmpty()) Text("Pas encore de réponse.", style = MaterialTheme.typography.bodySmall)
                        l.forEach { carte(it, false) }
                    }
                    HorizontalDivider()
                }
            val inconnues = reponses.filterKeys { it !in textes }.values.flatten()
            if (inconnues.isNotEmpty()) {
                Text("Réponses dont la question n'est pas dans la liste", style = MaterialTheme.typography.titleLarge)
                inconnues.forEach { carte(it, true) }
            }
            if (questions == null && inconnues.isEmpty()) Text("Aucune question reçue.")
        }
    }
}

@Composable
private fun CarteCaptation(
    c: Captation, question: String?, ouverte: Boolean, onOuvrir: () -> Unit,
    onTexte: (String, String?) -> Unit, onAudio: (String?) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Infos(c)
            question?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
            Contenu(c)
            c.corrections.forEach { k ->
                HorizontalDivider()
                Text(when (k.natureDetail) {
                    Corrections.AJOUT -> "Ajout"
                    Corrections.ERREUR -> "Correction d'une erreur"
                    else -> "Correction"
                }, style = MaterialTheme.typography.titleSmall)
                Infos(k)
                Contenu(k)
            }
            if (c.type != TypeEnregistrement.BANDE_SON) {
                TextButton(onClick = onOuvrir) { Text(if (ouverte) "Fermer" else "Ajouter ou corriger") }
                if (ouverte) Formulaire(c, onTexte, onAudio)
            }
        }
    }
}

@Composable
private fun Infos(c: Captation) {
    val ctx = LocalContext.current
    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.FRANCE).format(Date(c.debutMs))
    Text(listOfNotNull(
        date, c.dureeS?.let(::duree), if (c.texte) "Texte" else c.type.libelle, c.temoin,
        c.taille?.let { Formatter.formatShortFileSize(ctx, it) },
        c.parties.size.takeIf { it > 1 }?.let { "$it parties" },
        c.reponseN?.let { "réponse $it" },
    ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
    Text("État : ${c.etat.libelle}", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Contenu(c: Captation) {
    SelectionContainer {
        Column {
            c.parties.forEach { p ->
                val prefixe = if (c.parties.size > 1) "Partie ${p.partie} : " else ""
                Text(prefixe + when {
                    p.contenu == null -> if (p.texte) "Texte pas encore lu." else "Pas de transcription."
                    p.contenu.isBlank() -> "Transcription vide (silence)."
                    else -> p.contenu
                }, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun Formulaire(c: Captation, onTexte: (String, String?) -> Unit, onAudio: (String?) -> Unit) {
    val ctx = LocalContext.current
    val enregistre by LiveAudio.recording.collectAsState()
    var texte by remember(c.id) { mutableStateOf(Corrections.brouillon(ctx, c.id)) }
    var detail by rememberSaveable(c.id) { mutableStateOf<String?>(null) }
    val micro = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    Text("L'original est conservé. Ta correction s'y ajoute, avec sa date.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(Corrections.AJOUT to "J'ajoute", Corrections.ERREUR to "Je corrige une erreur").forEach { (code, titre) ->
            FilterChip(detail == code, { detail = if (detail == code) null else code }, { Text(titre) })
        }
    }
    OutlinedTextField(
        value = texte, onValueChange = { texte = it; Corrections.garderBrouillon(ctx, c.id, it) },
        label = { Text("Ton texte") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = texte.isNotBlank(), onClick = {
            onTexte(texte, detail)
            Corrections.garderBrouillon(ctx, c.id, "")
        }) { Text("Envoyer le texte") }
        OutlinedButton(enabled = !enregistre && micro, onClick = { onAudio(detail) }) { Text("Dire à la voix") }
    }
    if (!micro) Text("Micro non autorisé : voir l'onglet Enregistrer.", style = MaterialTheme.typography.bodySmall)
}

private fun duree(s: Int): String = if (s >= 3600) "%d h %02d min".format(s / 3600, s / 60 % 60)
    else if (s >= 60) "%d min %02d s".format(s / 60, s % 60) else "$s s"
