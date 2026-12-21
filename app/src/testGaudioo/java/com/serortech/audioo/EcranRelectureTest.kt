package com.serortech.audioo

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import com.serortech.audioo.depot.Corrections
import com.serortech.audioo.depot.Depot
import com.serortech.audioo.depot.DepotStore
import com.serortech.audioo.depot.FichierDrive
import com.serortech.audioo.depot.GaudiooSession
import com.serortech.audioo.depot.Releve
import com.serortech.audioo.service.VoiceRecorderService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Deuxième écran sur l'activité réelle : relire, corriger par texte, corriger par la voix. Données fictives. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RoboConfig(sdk = [34], qualifiers = "w411dp-h2000dp-xhdpi")
class EcranRelectureTest {
    @get:Rule val regle = createEmptyComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

    private fun drive(n: Int, vararg p: Pair<String, String>) = FichierDrive("d$n", "x.ogg", 1L, mapOf(
        "schema" to "gaudioo-v1", "enregistrement_id" to "r$n", "partie" to "1", "sha256" to "sha$n",
        "debut" to "2026-12-19T1$n:00:00Z", "taille_o" to "90000", "duree_s" to "64") + p)

    private fun semer() {
        val r = File(ctx.noBackupFilesDir, "releve")
        File(r, "transcriptions").mkdirs()
        File(r, "depots.json").writeText(Releve.depotsVersJson(listOf(
            drive(1, "type" to "laurent", "gisele_ack" to "sha1", "question_id" to "q-close", "theme" to "enfance", "reponse_n" to "1"),
            drive(2, "type" to "temoin", "temoin" to "Témoin Essai"))))
        File(r, "transcriptions/sha1.5").writeText("Transcription fictive.")
        File(ctx.filesDir, "questions.json").writeText("""{"schema":"gisele-questions-v1","maj":"x","en_cours":"q-vide",
            "themes":[{"id":"enfance","titre":"Enfance"}],"questions":[
            {"id":"q-close","theme":"enfance","texte":"Question close ?","pour":["laurent"],"ordre":1,"active":false},
            {"id":"q-vide","theme":"enfance","texte":"Question ouverte ?","pour":["laurent"],"ordre":2,"active":true},
            {"id":"q-close-vide","theme":"enfance","texte":"Close sans réponse ?","pour":["laurent"],"ordre":3,"active":false}]}""")
    }

    private fun attendre(texte: String) =
        regle.waitUntil(10_000) { regle.onAllNodesWithText(texte, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** Image de l'écran dans app/build/captures, pour relecture à l'œil. */
    private fun ActivityScenario<MainActivity>.capture(nom: String) {
        regle.waitForIdle()
        onActivity { a ->
            val v = a.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            File("build/captures").apply { mkdirs() }.resolve("$nom.png").outputStream()
                .use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun relirePuisCorriger() {
        semer()
        // Instance d'un test précédent de la même classe : remplacée.
        WorkManagerImpl.setDelegate(null)
        WorkManager.initialize(ctx, Configuration.Builder().build())
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.POST_NOTIFICATIONS)
        ActivityScenario.launch(MainActivity::class.java).use { ecran ->
            regle.onNodeWithText("Relire").performClick()
            // Question close et sa réponse restent lisibles ; question sans réponse annoncée.
            attendre("Transcription fictive.")
            regle.onNodeWithText("Question close ?").assertIsDisplayed()
            regle.onNodeWithText("Pas encore de réponse.").assertIsDisplayed()
            regle.onNodeWithText("Close sans réponse ?").assertDoesNotExist()
            regle.onNodeWithText("État : reçu par Gisele").assertIsDisplayed()

            // Correction écrite : texte vide refusé, puis fiche liée à l'origine.
            regle.onNodeWithText("Ajouter ou corriger").performClick()
            regle.onNodeWithText("Envoyer le texte").assertIsNotEnabled()
            regle.onNodeWithText("Je corrige une erreur").performClick()
            regle.onNode(hasSetTextAction()).performTextInput("C'était en été.")
            ecran.capture("formulaire")
            regle.onNodeWithText("Envoyer le texte").performClick()
            attendre("Correction d'une erreur")
            regle.onNodeWithText("C'était en été.").assertIsDisplayed()
            val d = DepotStore.all(ctx).single()
            assertEquals(listOf("r1", "q-close", "enfance", 1, "erreur", true, Depot.READY),
                listOf(d.corrigeId, d.questionId, d.theme, d.reponseN, d.natureDetail, d.texte, d.state))
            assertEquals("C'était en été.", Corrections.texteLocal(d))
            assertEquals("", Corrections.brouillon(ctx, "r1"))
            ecran.capture("corrige")

            // Vue par enregistrement : le témoin apparaît, sans transcription.
            regle.onNodeWithText("Enregistrements").performClick()
            regle.onNodeWithText("Témoin Essai", substring = true).assertIsDisplayed()
            regle.onNodeWithText("Pas de transcription.").assertIsDisplayed()
            ecran.capture("enregistrements")

            // Correction parlée : service démarré, session liée à l'origine, retour à l'écran d'enregistrement.
            regle.onNodeWithText("Questions et réponses").performClick()
            regle.onAllNodesWithText("Ajouter ou corriger").onFirst().performScrollTo().performClick()
            regle.onNodeWithText("Dire à la voix").performClick()
            val c = GaudiooSession.courant(ctx)
            assertEquals(listOf("laurent", "r1", "q-close", "enfance", 1),
                listOf(c.type.code, c.corrigeId, c.questionId, c.theme, c.reponseN))
            assertNotEquals("r1", c.recordingId)
            assertEquals(VoiceRecorderService.ACTION_START, shadowOf(ctx).nextStartedService.action)
            attendre("Type d'enregistrement")
        }
    }
}
