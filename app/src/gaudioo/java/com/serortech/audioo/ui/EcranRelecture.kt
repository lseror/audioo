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
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.serortech.audioo.MainActivity
import com.serortech.audioo.depot.Captation
import com.serortech.audioo.depot.Corrections
import com.serortech.audioo.depot.Depot
import com.serortech.audioo.depot.DepotStore
import com.serortech.audioo.depot.Etat
import com.serortech.audioo.depot.EtatTranscription
import com.serortech.audioo.depot.SuppressionWorker
import com.serortech.audioo.depot.Suppressions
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
    // AOO-47 : filtre, sélection explicite, confirmation en cours.
    var sansTranscription by rememberSaveable { mutableStateOf(false) }
    var selection by remember { mutableStateOf(setOf<String>()) }
    var aConfirmer by remember { mutableStateOf<List<Captation>?>(null) }
    val demandes by Suppressions.demandes.collectAsState()

    LaunchedEffect(Unit) {
        ReleveStore.rafraichirAsync(ctx)
        while (true) { locaux = DepotStore.all(ctx); Suppressions.toutes(ctx); delay(1500) }
    }
    val captations = remember(releve, locaux) { releve.captations(locaux, Corrections::texteLocal) }
    val parId = demandes.associateBy { it.id }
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
            demande = parId[c.id],
            selectionnable = !parTheme && parId[c.id] == null,
            selectionne = c.id in selection,
            onSelection = { selection = if (it) selection + c.id else selection - c.id },
            onSupprimer = { aConfirmer = listOf(c) },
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
        SectionDemandes(demandes.filter { it.etat != Suppressions.Etat.SUPPRIMEE || dansLaJournee(it.supprimeLeMs) })

        if (!parTheme) {
            val sans = captations.filter { it.transcription.sans }
            FilterChip(sansTranscription, { sansTranscription = !sansTranscription; selection = emptySet() },
                { Text("Sans transcription (${sans.size})") })
            if (sansTranscription) {
                Text(EtatTranscription.entries.filter { it.sans }.mapNotNull { e ->
                    sans.count { it.transcription == e }.takeIf { it > 0 }?.let { "${e.libelle} : $it" }
                }.joinToString(" · ").ifEmpty { "Tous les enregistrements sont transcrits." },
                    style = MaterialTheme.typography.bodySmall)
            }
            val liste = if (sansTranscription) sans else captations
            val choisis = liste.filter { it.id in selection }
            if (choisis.isNotEmpty()) {
                val total = choisis.mapNotNull { it.dureeS }.sum()
                Button(onClick = { aConfirmer = choisis }) {
                    Text("${verbe(choisis)} ${choisis.size} enregistrement(s) · ${duree(total)}")
                }
            }
            if (liste.isEmpty()) Text("Aucun enregistrement.")
            liste.forEach { carte(it, true) }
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
    aConfirmer?.let { l ->
        ConfirmationSuppression(l,
            onValider = {
                Suppressions.demander(ctx, l)
                SuppressionWorker.maintenant(ctx)
                selection = emptySet(); aConfirmer = null
            },
            onAnnuler = { aConfirmer = null },
        )
    }
}

@Composable
private fun CarteCaptation(
    c: Captation, question: String?, ouverte: Boolean, onOuvrir: () -> Unit,
    onTexte: (String, String?) -> Unit, onAudio: (String?) -> Unit,
    demande: Suppressions.Demande?, selectionnable: Boolean, selectionne: Boolean,
    onSelection: (Boolean) -> Unit, onSupprimer: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (selectionnable) Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.toggleable(value = selectionne, role = Role.Checkbox, onValueChange = onSelection),
            ) {
                Checkbox(checked = selectionne, onCheckedChange = null)
                Text("Sélectionner", style = MaterialTheme.typography.bodySmall)
            }
            Infos(c)
            if (!c.texte) Text("Transcription : ${c.transcription.libelle}", style = MaterialTheme.typography.bodySmall)
            if (c.utilise) Text("A servi à la biographie.", style = MaterialTheme.typography.bodySmall)
            demande?.let { Text(libelle(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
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
            if (c.type != TypeEnregistrement.BANDE_SON && demande == null) {
                TextButton(onClick = onOuvrir) { Text(if (ouverte) "Fermer" else "Ajouter ou corriger") }
                if (ouverte) Formulaire(c, onTexte, onAudio)
            }
            if (demande == null && c.etat != Etat.EN_COURS) TextButton(onClick = onSupprimer) { Text(verbe(listOf(c))) }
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
                    p.contenu == null && p.texte -> "Texte pas encore lu."
                    p.contenu == null && p.transcription == EtatTranscription.FAITE ->
                        "Transcrite chez Gisele (texte non copié sur le téléphone)."
                    p.contenu == null -> "Pas de transcription."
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


/** Aucune copie partie : rien sur le Drive (relevé), ni chez Gisele. */
private fun telephoneSeul(c: Captation) = (c.parties + c.corrections.flatMap { it.parties }).none { it.surDrive }

/** « Supprimer » seulement si plus aucune copie n'existera ; sinon « Retirer » (archive chez Gisele). */
private fun verbe(l: List<Captation>) = if (l.all(::telephoneSeul)) "Supprimer" else "Retirer"

@Composable
private fun ConfirmationSuppression(l: List<Captation>, onValider: () -> Unit, onAnnuler: () -> Unit) {
    val (seuls, partis) = l.partition(::telephoneSeul)
    val total = l.mapNotNull { it.dureeS }.sum()
    val utilises = l.count { it.utilise }
    val enFile = seuls.count { it.etat == Etat.A_ENVOYER }
    val case = listOfNotNull(
        seuls.size.takeIf { it > 0 }?.let { "j'efface définitivement $it enregistrement(s) du téléphone" },
        partis.size.takeIf { it > 0 }?.let { "je retire $it enregistrement(s) de la biographie, une archive restant chez Gisele" },
    ).joinToString(" et ").replaceFirstChar { it.uppercase() } + "."
    ConfirmationDestructive(
        titre = "${verbe(l)} ${l.size} enregistrement(s)",
        caseTexte = case,
        onValider = onValider, onAnnuler = onAnnuler,
        details = {
            Text("${l.size} enregistrement(s) · durée totale ${duree(total)}")
            if (seuls.isNotEmpty()) {
                Text("Jamais envoyés (${seuls.size}) : seulement sur le téléphone, effacement définitif, aucune autre copie.")
                if (enFile > 0) Text("$enFile en file d'envoi : le Drive est relu avant l'effacement ; s'il y a une copie, c'est un retrait.",
                    style = MaterialTheme.typography.bodySmall)
                if (seuls.size == 1) seuls.first().parties.firstOrNull()?.let { p ->
                    DepotStoreUri(p.enregistrementId, p.partie)?.let { EcouteLocale(it) }
                }
            }
            if (partis.isNotEmpty()) {
                Text("Déjà envoyés (${partis.size}) : retirés. Gisele met la transcription à la corbeille et ne s'en sert plus ; " +
                    "une archive est conservée chez Gisele. Puis l'audio du Drive va à la corbeille (récupérable 30 jours) ; " +
                    "la copie du téléphone est effacée.")
            }
            if (utilises > 0) Text("Attention : $utilises ont servi à la biographie. Le document n'est pas modifié.",
                color = MaterialTheme.colorScheme.error)
        },
    )
}

@Composable
private fun DepotStoreUri(enregistrementId: String, partie: Int): String? {
    val ctx = LocalContext.current
    return remember(enregistrementId, partie) {
        DepotStore.all(ctx).firstOrNull { it.recordingId == enregistrementId && it.partie == partie && !it.texte }?.uri
    }
}

private fun dansLaJournee(ms: Long?) = ms != null && System.currentTimeMillis() - ms < 24 * 3600_000L

private fun libelle(d: Suppressions.Demande): String {
    val quand = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.FRANCE)
    return when {
        d.etat == Suppressions.Etat.SUPPRIMEE && d.vuDrive ->
            "Retiré le ${quand.format(Date(d.supprimeLeMs!!))} : transcription et audio du Drive à la corbeille, archive conservée chez Gisele."
        d.etat == Suppressions.Etat.SUPPRIMEE -> "Supprimé du téléphone le ${quand.format(Date(d.supprimeLeMs!!))}, aucune autre copie."
        d.giseleEchec != null -> "Retrait refusé par Gisele : ${d.giseleEchec}."
        d.erreur != null -> "Échec : ${d.erreur}."
        d.vuDrive -> "Retrait demandé le ${quand.format(Date(d.demandeLeMs))} : en attente de l'accusé de Gisele."
        else -> "Demandé le ${quand.format(Date(d.demandeLeMs))}."
    }
}

@Composable
private fun SectionDemandes(l: List<Suppressions.Demande>) {
    if (l.isEmpty()) return
    val ctx = LocalContext.current
    Text("Suppressions et retraits", style = MaterialTheme.typography.titleMedium)
    l.forEach { d ->
        Text("${d.resume} — ${libelle(d)}", style = MaterialTheme.typography.bodySmall)
        if (d.erreur != null || d.giseleEchec != null) TextButton(onClick = {
            Suppressions.rejouer(ctx, d.id); SuppressionWorker.maintenant(ctx)
        }) { Text("Réessayer") }
    }
}
