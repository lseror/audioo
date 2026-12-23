package com.serortech.audioo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.serortech.audioo.depot.Question
import com.serortech.audioo.depot.Questions
import com.serortech.audioo.depot.QuestionsStore
import com.serortech.audioo.depot.Reponses

/**
 * Questions de Gisele pour [qui] (slug) : question en cours en tête (Laurent
 * seul), puis toutes les questions par thème. Masqué pendant un enregistrement.
 */
@Composable
fun SectionQuestions(qui: String, actif: Boolean = true, onRepondre: (Question) -> Unit) {
    val ctx = LocalContext.current
    val contenu by QuestionsStore.contenu.collectAsState()
    val erreur by QuestionsStore.erreur.collectAsState()
    val occupe by QuestionsStore.occupe.collectAsState()
    val lecteur = remember { Lecteur(ctx) }
    DisposableEffect(Unit) { onDispose { lecteur.fermer() } }
    val voix by lecteur.disponible.collectAsState()
    var deplie by remember { mutableStateOf(false) }

    val q = contenu
    val liste = q?.pour(qui).orEmpty()
    val courante = if (qui == Questions.LAURENT) q?.courante(qui) else null
    val repondre = { x: Question -> lecteur.stop(); onRepondre(x) }
    val ecouter: ((Question) -> Unit)? = if (voix) { x -> lecteur.lire(x.texte) } else null

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (courante != null) {
            Text("Gisele te demande", style = MaterialTheme.typography.titleSmall)
            CarteQuestion(courante, Reponses.nombre(ctx, qui, courante.id), ecouter, repondre, actif)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { deplie = !deplie }, enabled = liste.isNotEmpty()) {
                Text(if (deplie) "Masquer les questions" else "Toutes les questions (${liste.size})")
            }
            TextButton(onClick = { QuestionsStore.rafraichirAsync(ctx) }, enabled = !occupe) {
                Text(if (occupe) "Lecture…" else "Actualiser")
            }
        }
        if (!voix && liste.isNotEmpty()) {
            Text("« Écouter » indisponible : aucune voix française hors ligne sur le téléphone.",
                style = MaterialTheme.typography.bodySmall)
        }
        erreur?.let {
            Text("Questions non actualisées : $it", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall)
        }
        if (deplie) {
            liste.groupBy { it.theme }.forEach { (theme, questions) ->
                Text(q?.themes?.get(theme) ?: theme, style = MaterialTheme.typography.titleSmall)
                questions.forEach { CarteQuestion(it, Reponses.nombre(ctx, qui, it.id), ecouter, repondre, actif) }
            }
        }
    }
}

@Composable
private fun CarteQuestion(q: Question, reponses: Int, onEcouter: ((Question) -> Unit)?, onRepondre: (Question) -> Unit, actif: Boolean) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(q.texte, style = MaterialTheme.typography.bodyLarge)
            if (reponses > 0) {
                Text(if (reponses == 1) "1 réponse enregistrée" else "$reponses réponses enregistrées",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onEcouter != null) OutlinedButton(onClick = { onEcouter(q) }) { Text("Écouter") }
                Button(onClick = { onRepondre(q) }, enabled = actif) { Text("Répondre") }
            }
        }
    }
}
