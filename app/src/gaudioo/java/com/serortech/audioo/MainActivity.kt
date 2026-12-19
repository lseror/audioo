package com.serortech.audioo

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.serortech.audioo.depot.AccuseWorker
import com.serortech.audioo.depot.Depot
import com.serortech.audioo.depot.DepotStore
import com.serortech.audioo.depot.GaudiooSession
import com.serortech.audioo.depot.GiseleDrive
import com.serortech.audioo.depot.Questions
import com.serortech.audioo.depot.TypeEnregistrement
import com.serortech.audioo.drive.DriveAuth
import com.serortech.audioo.flavor.Flavor
import com.serortech.audioo.service.VoiceRecorderService
import com.serortech.audioo.ui.theme.AudiooTheme
import com.serortech.audioo.util.LiveAudio
import com.serortech.audioo.util.RecordingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
                    GaudiooAccueil(modifier = Modifier.padding(inner))
                }
            }
        }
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
    val signInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        signedInEmail = if (DriveAuth.isSignedInWithDrive(ctx)) DriveAuth.lastAccount(ctx)?.email else null
        if (signedInEmail != null) AccuseWorker.maintenant(ctx)
    }

    val recording by LiveAudio.recording.collectAsState()
    val courant = remember { GaudiooSession.courant(ctx) }
    var type by remember { mutableStateOf(courant.type) }
    var temoin by remember { mutableStateOf(courant.temoin ?: "") }
    var consentT by remember { mutableStateOf<Int?>(null) }
    var depots by remember { mutableStateOf(DepotStore.all(ctx)) }
    var erreur by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            depots = DepotStore.all(ctx)
            consentT = Flavor.enCours(ctx)?.consentT
            delay(1500)
        }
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
                    onClick = { if (!recording) type = t },
                    enabled = !recording,
                    label = { Text(t.libelle) },
                )
            }
        }
        if (type == TypeEnregistrement.TEMOIN) {
            OutlinedTextField(
                value = temoin,
                onValueChange = { temoin = it },
                enabled = !recording,
                label = { Text("Nom du témoin") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Button(
            onClick = {
                erreur = null
                if (recording) {
                    MainActivity.arreter(ctx)
                } else {
                    if (type == TypeEnregistrement.TEMOIN && temoin.isBlank()) {
                        erreur = "Saisir le nom du témoin."
                        return@Button
                    }
                    GaudiooSession.commencer(ctx, type, temoin)
                    MainActivity.demarrer(ctx)
                }
            },
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color.DarkGray else ROUGE),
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
            if (c.type == TypeEnregistrement.TEMOIN) {
                if (consentT == null) {
                    OutlinedButton(
                        onClick = { consentT = Flavor.noterConsentement(ctx, System.currentTimeMillis()) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Le témoin vient de donner son accord") }
                } else {
                    Text("Accord du témoin noté à %d:%02d".format(consentT!! / 60, consentT!! % 60))
                }
            }
        }

        EtatDepots(depots, onConsentement = { id, t -> Flavor.consentementApresCoup(ctx, id, t); depots = DepotStore.all(ctx) })

        if (signedInEmail != null) {
            Text("Drive : $signedInEmail", style = MaterialTheme.typography.bodySmall)
            EssaiQuestions()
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

/**
 * Version d'essai (AOO-44), lecture seule : l'appli voit-elle, en drive.file,
 * le questions.json créé par Gisele ? Témoin : le dossier de dépôts, créé par
 * l'appli elle-même, doit être vu ; sinon c'est la recherche qui est en cause.
 */
@Composable
private fun EssaiQuestions() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var lignes by remember { mutableStateOf<List<String>>(emptyList()) }
    var occupe by remember { mutableStateOf(false) }
    OutlinedButton(
        enabled = !occupe,
        onClick = {
            occupe = true
            scope.launch {
                lignes = withContext(Dispatchers.IO) { essaiQuestions(ctx) }
                occupe = false
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (occupe) "Lecture…" else "Essai : lire les questions de Gisele") }
    lignes.forEach { Text(it, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium) }
}

private fun essaiQuestions(ctx: Context): List<String> {
    val l = mutableListOf<String>()
    try {
        val drive = GiseleDrive(ctx, DriveAuth.lastAccount(ctx) ?: return listOf("ÉCHEC : aucun compte connecté"))
        l += "Témoin, dossiers de dépôt vus : ${drive.visibles(GiseleDrive.ROLE_DEPOTS).size}"
        val ids = drive.visibles(GiseleDrive.ROLE_QUESTIONS)
        l += "Fichiers de questions vus : ${ids.size}"
        val id = ids.firstOrNull() ?: return l + "ÉCHEC : questions.json invisible pour l'appli"
        l += "Fichier : $id"
        val q = Questions.parse(drive.lireTexte(id))
        l += "Mise à jour : ${q.maj}"
        l += "Questions : ${q.questions.size}, actives pour Laurent : ${q.pour(Questions.LAURENT).size}"
        l += "Question en cours : ${q.courante(Questions.LAURENT)?.texte ?: "aucune"}"
        l += "RÉUSSI"
    } catch (e: Exception) {
        Log.e("GaudiooQuestions", "essai lecture", e)
        l += "ÉCHEC : ${e.javaClass.simpleName} ${e.message.orEmpty().take(300)}"
    }
    return l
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
fun EtatDepots(depots: List<Depot>, onConsentement: (String, Int) -> Unit) {
    val prets = depots.count { it.state == Depot.READY }
    val deposes = depots.count { it.state == Depot.DEPOSITED }
    val bloques = depots.filter { it.state == Depot.BLOCKED_CONSENT }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("À envoyer : $prets · Envoyés, attente accusé Gisele : $deposes", style = MaterialTheme.typography.bodySmall)
        Text("Un fichier n'est effacé du téléphone qu'après l'accusé de Gisele.", style = MaterialTheme.typography.bodySmall)
        bloques.forEach { d ->
            var saisie by remember(d.id) { mutableStateOf("") }
            Text("Bloqué, accord du témoin manquant : ${d.temoin} (${d.filename})", color = ROUGE,
                style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = saisie, onValueChange = { saisie = it }, singleLine = true,
                    label = { Text("Accord à (mm:ss)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = {
                    val p = saisie.split(":").mapNotNull { it.trim().toIntOrNull() }
                    val t = when (p.size) { 1 -> p[0]; 2 -> p[0] * 60 + p[1]; else -> null }
                    if (t != null) onConsentement(d.id, t)
                }) { Text("Valider") }
            }
        }
    }
}
