package com.serortech.audioo

import android.Manifest
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.serortech.audioo.depot.Accord
import com.serortech.audioo.depot.Bloques
import com.serortech.audioo.depot.AccuseWorker
import com.serortech.audioo.depot.Depot
import com.serortech.audioo.depot.DepotStore
import com.serortech.audioo.depot.DepotWorker
import com.serortech.audioo.depot.GaudiooSession
import com.serortech.audioo.depot.GiseleDrive
import com.serortech.audioo.depot.Question
import com.serortech.audioo.depot.QuestionsStore
import com.serortech.audioo.depot.ReleveStore
import com.serortech.audioo.depot.TypeEnregistrement
import com.serortech.audioo.drive.DriveAuth
import com.serortech.audioo.flavor.Flavor
import com.serortech.audioo.service.VoiceRecorderService
import com.serortech.audioo.ui.EcranRelecture
import com.serortech.audioo.ui.SectionQuestions
import com.serortech.audioo.ui.theme.AudiooTheme
import com.serortech.audioo.util.LiveAudio
import com.serortech.audioo.util.RecordingState
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Aucun enregistrement voulu : un segment resté ouvert (kill pendant un
        // Stop) est repris et mis en dépôt sans attendre le prochain service.
        if (!RecordingState.wasRecording(this)) Flavor.onServiceCreated(applicationContext)
        handleResumeIntent(intent)
        setContent {
            AudiooTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { inner ->
                    var onglet by rememberSaveable { mutableStateOf(0) }
                    BackHandler(enabled = onglet != 0) { onglet = 0 }
                    Column(Modifier.padding(inner)) {
                        TabRow(selectedTabIndex = onglet) {
                            listOf("Enregistrer", "Relire").forEachIndexed { i, titre ->
                                Tab(selected = onglet == i, onClick = { onglet = i }, text = { Text(titre) })
                            }
                        }
                        // Correction parlée : retour à l'écran qui porte la forme d'onde et Stop.
                        if (onglet == 0) GaudiooAccueil() else EcranRelecture(onEnregistre = { onglet = 0 })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        QuestionsStore.rafraichirAsync(this)
        ReleveStore.rafraichirAsync(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleResumeIntent(intent)
    }

    /** Reprise après reboot (tap sur la notification) : même type, même témoin. */
    private fun handleResumeIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_RESUME, false) != true) return
        demarrer(this)
    }

    companion object {
        const val EXTRA_RESUME = "com.serortech.audioo.extra.RESUME"

        fun demarrer(ctx: Context) {
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, VoiceRecorderService::class.java).setAction(VoiceRecorderService.ACTION_START))
        }

        fun arreter(ctx: Context) {
            ctx.startService(Intent(ctx, VoiceRecorderService::class.java).setAction(VoiceRecorderService.ACTION_STOP))
        }
    }
}

private val ROUGE = Color(0xFFD32F2F)

@Composable
fun GaudiooAccueil(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val perms = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }
    var granted by remember {
        mutableStateOf(perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED })
    }
    val permsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        granted = r.values.all { it }
    }
    var signedInEmail by remember { mutableStateOf(if (DriveAuth.isSignedInWithDrive(ctx)) DriveAuth.lastAccount(ctx)?.email else null) }
    var erreurConnexion by remember { mutableStateOf<String?>(null) }
    val signInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        erreurConnexion = erreurSignIn(r.data)
        signedInEmail = if (DriveAuth.isSignedInWithDrive(ctx)) DriveAuth.lastAccount(ctx)?.email else null
        if (signedInEmail == null && erreurConnexion == null) erreurConnexion = "Connexion Google : accès au Drive non accordé."
        if (signedInEmail != null) {
            erreurConnexion = null
            DepotWorker.relancerTout(ctx)
            AccuseWorker.maintenant(ctx)
            QuestionsStore.rafraichirAsync(ctx)
            ReleveStore.rafraichirAsync(ctx)
        }
    }

    val recording by LiveAudio.recording.collectAsState()
    val courant = remember { GaudiooSession.courant(ctx) }
    var type by remember { mutableStateOf(courant.type) }
    var temoin by remember { mutableStateOf(courant.temoin ?: "") }
    // Case d'accord du témoin : jamais mémorisée d'un enregistrement à l'autre.
    var accordLeMs by remember { mutableStateOf<Long?>(null) }
    var depots by remember { mutableStateOf(DepotStore.all(ctx)) }
    var erreur by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            depots = DepotStore.all(ctx)
            delay(1500)
        }
    }

    /** Démarre un enregistrement : libre, ou réponse à [question]. */
    fun enregistrer(question: Question?) {
        erreur = null
        if (type == TypeEnregistrement.TEMOIN && temoin.isBlank()) {
            erreur = "Saisir le nom du témoin."
            return
        }
        if (type == TypeEnregistrement.TEMOIN && accordLeMs == null) {
            erreur = "Le témoin doit cocher la case d'accord."
            return
        }
        GaudiooSession.commencer(ctx, type, temoin, question, accordLeMs)
        accordLeMs = null
        MainActivity.demarrer(ctx)
    }

    Column(
        modifier = modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Gaudioo", style = MaterialTheme.typography.headlineLarge)
        Text("v${BuildConfig.VERSION_NAME} — dépôts pour Gisele", style = MaterialTheme.typography.bodyMedium)

        if (!granted) {
            Button(onClick = { permsLauncher.launch(perms) }, modifier = Modifier.fillMaxWidth()) {
                Text("Demander permissions")
            }
            return@Column
        }

        Text("Type d'enregistrement", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TypeEnregistrement.entries.forEach { t ->
                FilterChip(
                    selected = type == t,
                    onClick = { if (!recording) { type = t; accordLeMs = null } },
                    enabled = !recording,
                    label = { Text(t.libelle) },
                )
            }
        }
        if (type == TypeEnregistrement.TEMOIN) {
            OutlinedTextField(
                value = temoin,
                onValueChange = { temoin = it; accordLeMs = null },
                enabled = !recording,
                label = { Text("Nom du témoin") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!recording) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().toggleable(
                        value = accordLeMs != null,
                        role = Role.Checkbox,
                        onValueChange = { accordLeMs = if (it) System.currentTimeMillis() else null },
                    ),
                ) {
                    Checkbox(checked = accordLeMs != null, onCheckedChange = null)
                    Text(Accord.TEXTE, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        val pret = type != TypeEnregistrement.TEMOIN || (accordLeMs != null && temoin.isNotBlank())

        val qui = when (type) {
            TypeEnregistrement.LAURENT -> type.code
            TypeEnregistrement.TEMOIN -> GiseleDrive.slug(temoin).takeIf { it.isNotEmpty() }
            TypeEnregistrement.BANDE_SON -> null
        }
        if (!recording && qui != null) SectionQuestions(qui, actif = pret, onRepondre = { enregistrer(it) })

        Button(
            onClick = {
                erreur = null
                if (recording) MainActivity.arreter(ctx) else enregistrer(null)
            },
            enabled = recording || pret,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color.DarkGray else ROUGE, contentColor = Color.White),
            modifier = Modifier.size(150.dp),
        ) { Text(if (recording) "Stop" else "Enregistrer", fontSize = 20.sp) }
        erreur?.let { Text(it, color = ROUGE) }

        if (recording) {
            FormeOnde(modifier = Modifier.fillMaxWidth().height(96.dp))
            val c = GaudiooSession.courant(ctx)
            Text(
                "En cours : ${c.type.libelle}" + (c.temoin?.let { " — $it" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (c.corrigeId != null) Text("Correction d'une réponse : l'original est conservé.", style = MaterialTheme.typography.bodyMedium)
            c.questionTexte?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            if (c.type == TypeEnregistrement.TEMOIN) Text("Accord du témoin donné (case cochée).")
        }

        EtatDepots(depots)

        erreurConnexion?.let { Text(it, color = ROUGE, style = MaterialTheme.typography.bodySmall) }
        if (signedInEmail != null) {
            Text("Drive : $signedInEmail", style = MaterialTheme.typography.bodySmall)
            // Un dépôt n'est lisible que par le compte qui l'a envoyé (drive.file) :
            // changer de compte avant l'accusé laisserait le fichier sans accusé.
            val attente = depots.count { it.state == Depot.DEPOSITED }
            if (!recording) {
                TextButton(
                    onClick = {
                        DriveAuth.signInClient(ctx).signOut().addOnCompleteListener {
                            signedInEmail = null
                            signInLauncher.launch(DriveAuth.signInClient(ctx).signInIntent)
                        }
                    },
                    enabled = attente == 0,
                ) { Text("Changer de compte") }
                if (attente > 0) Text("Changement de compte possible après l'accusé de Gisele ($attente en attente).",
                    style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Button(
                onClick = { signInLauncher.launch(DriveAuth.signInClient(ctx).signInIntent) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Connecter Google Drive") }
        }
        if (!recording && RecordingState.wasRecording(ctx)) {
            Text("Enregistrement interrompu : relancé automatiquement.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Forme d'onde défilante : 48 barres, une par échantillon de niveau (≈ 60 ms). */
@Composable
fun FormeOnde(modifier: Modifier = Modifier) {
    val niveaux = remember { mutableStateListOf<Float>().apply { repeat(48) { add(0f) } } }
    val couleur = MaterialTheme.colorScheme.primary
    LaunchedEffect(Unit) {
        while (true) {
            // Échelle racine : la voix parlée reste lisible sans saturer.
            val v = kotlin.math.sqrt(LiveAudio.level.value)
            niveaux.removeAt(0); niveaux.add(v)
            delay(60)
        }
    }
    Canvas(modifier) {
        val n = niveaux.size
        val pas = size.width / n
        val largeur = pas * 0.6f
        val milieu = size.height / 2
        niveaux.forEachIndexed { i, v ->
            val h = (size.height * 0.04f).coerceAtLeast(2f) + v * size.height * 0.94f
            drawRoundRect(
                color = couleur,
                topLeft = Offset(i * pas + (pas - largeur) / 2, milieu - h / 2),
                size = Size(largeur, h),
                cornerRadius = CornerRadius(largeur / 2),
            )
        }
    }
}

@Composable
fun EtatDepots(depots: List<Depot>) {
    val ctx = LocalContext.current
    val prets = depots.count { it.state == Depot.READY }
    val deposes = depots.count { it.state == Depot.DEPOSITED }
    val bloques = depots.filter { it.state == Depot.BLOCKED_CONSENT }
    // AOO-46 : geste en cours sur un enregistrement bloqué (accord ou suppression).
    var accordPour by remember { mutableStateOf<Depot?>(null) }
    var supprPour by remember { mutableStateOf<Depot?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("À envoyer : $prets · Envoyés, attente accusé Gisele : $deposes", style = MaterialTheme.typography.bodySmall)
        Text("Un fichier n'est effacé du téléphone qu'après l'accusé de Gisele.", style = MaterialTheme.typography.bodySmall)
        bloques.forEach { d ->
            Text("Bloqué, accord du témoin manquant : ${d.temoin} (${d.filename}). Gardé sur le téléphone, jamais envoyé.",
                color = ROUGE, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { message = null; accordPour = d }) { Text("Donner l'accord") }
                OutlinedButton(onClick = { message = null; supprPour = d }) { Text("Supprimer du téléphone") }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }

    accordPour?.let { d ->
        var coche by remember(d.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { accordPour = null },
            title = { Text("Accord du témoin : ${d.temoin}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(d.filename, style = MaterialTheme.typography.bodySmall)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().toggleable(value = coche, role = Role.Checkbox, onValueChange = { coche = it }),
                    ) {
                        Checkbox(checked = coche, onCheckedChange = null)
                        Text(Accord.TEXTE)
                    }
                    Text("Accord donné après l'enregistrement : Gisele le saura.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(enabled = coche, onClick = {
                    message = if (Bloques.donnerAccord(ctx, d.id) != null) "Accord enregistré : ${d.filename} part chez Gisele."
                        else "Accord non enregistré : ${d.filename} n'est plus bloqué."
                    accordPour = null
                }) { Text("Donner l'accord et envoyer") }
            },
            dismissButton = { TextButton(onClick = { accordPour = null }) { Text("Annuler") } },
        )
    }

    supprPour?.let { d ->
        var coche by remember(d.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { supprPour = null },
            title = { Text("Supprimer du téléphone") },
            text = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().toggleable(value = coche, role = Role.Checkbox, onValueChange = { coche = it }),
                ) {
                    Checkbox(checked = coche, onCheckedChange = null)
                    Text("Je supprime définitivement ${d.filename} (témoin ${d.temoin}) du téléphone ; il ne sera jamais envoyé à Gisele.")
                }
            },
            confirmButton = {
                Button(
                    enabled = coche,
                    colors = ButtonDefaults.buttonColors(containerColor = ROUGE, contentColor = Color.White,
                        disabledContainerColor = Color.White, disabledContentColor = ROUGE),
                    onClick = {
                        message = if (Bloques.supprimer(ctx, d.id)) "Supprimé du téléphone : ${d.filename}."
                            else "Suppression impossible : ${d.filename} est conservé."
                        supprPour = null
                    },
                ) { Text("Valider") }
            },
            dismissButton = { TextButton(onClick = { supprPour = null }) { Text("Annuler") } },
        )
    }
}

/** Échec de connexion Google, avec son code ; null si la connexion a abouti. */
fun erreurSignIn(data: Intent?): String? = try {
    GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException::class.java)
    null
} catch (e: ApiException) {
    "Connexion Google échouée : code ${e.statusCode} (${CommonStatusCodes.getStatusCodeString(e.statusCode)})."
}
