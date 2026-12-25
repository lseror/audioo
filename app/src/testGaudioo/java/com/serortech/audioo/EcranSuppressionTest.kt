package com.serortech.audioo

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import com.serortech.audioo.depot.Depot
import com.serortech.audioo.depot.DepotStore
import com.serortech.audioo.depot.FichierDrive
import com.serortech.audioo.depot.Releve
import com.serortech.audioo.depot.Suppressions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** AOO-47 sur l'activité réelle : filtre « sans transcription », sélection, confirmation, libellés. Données fictives. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RoboConfig(sdk = [34], qualifiers = "w411dp-h2600dp-xhdpi")
class EcranSuppressionTest {
    @get:Rule val regle = createEmptyComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

    private fun drive(n: Int, vararg p: Pair<String, String>) = FichierDrive("d$n", "x.ogg", 1L, mapOf(
        "schema" to "gaudioo-v1", "enregistrement_id" to "r$n", "partie" to "1", "sha256" to "sha$n",
        "gisele_ack" to "sha$n", "debut" to "2026-12-2${n}T10:00:00Z", "duree_s" to "60") + p)

    private fun semer() {
        val r = File(ctx.noBackupFilesDir, "releve").apply { mkdirs() }
        File(r, "depots.json").writeText(Releve.depotsVersJson(listOf(
            drive(1, "type" to "temoin", "temoin" to "essai-aoo47", "gisele_transcription" to "faite", "gisele_utilise" to "1"),
            drive(2, "type" to "laurent", "gisele_transcription" to "attente"))))
        val f = File(ctx.filesDir, "gaudioo_essai.ogg").apply { writeText("ogg") }
        DepotStore.save(ctx, Depot(id = "l9", uri = "file://${f.path}", filename = f.name, type = "temoin",
            temoin = "essai-local", recordingId = "r9", partie = 1, debutMs = 1_766_700_000_000L,
            finMs = 1_766_700_030_000L, state = Depot.BLOCKED_CONSENT, sha256 = "ab".repeat(32), taille = 3, dureeS = 30))
    }

    private fun bouton(t: String) = hasText(t, substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private fun attendre(t: String) =
        regle.waitUntil(10_000) { regle.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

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

    @Test fun filtreSelectionConfirmation() {
        semer()
        WorkManagerImpl.setDelegate(null)
        WorkManager.initialize(ctx, Configuration.Builder().build())
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.POST_NOTIFICATIONS)
        ActivityScenario.launch(MainActivity::class.java).use { ecran ->
            regle.onNodeWithText("Relire").performClick()
            regle.onNodeWithText("Enregistrements").performClick()
            attendre("Sans transcription (2)")
            regle.onNodeWithText("Sans transcription (2)").performClick()
            regle.onNodeWithText("transcription en attente : 1 · jamais envoyé, seulement sur le téléphone : 1").assertIsDisplayed()
            regle.onNodeWithText("essai-aoo47", substring = true).assertDoesNotExist() // transcrit : hors filtre
            ecran.capture("suppr-filtre")

            // Téléphone seul : « Supprimer » ; avec une copie partie : « Retirer ».
            regle.onNode(bouton("Supprimer")).assertIsDisplayed()
            regle.onAllNodesWithText("Sélectionner").fetchSemanticsNodes().size.let { assertEquals(2, it) }
            regle.onAllNodesWithText("Sélectionner")[0].performClick()
            regle.onAllNodesWithText("Sélectionner")[1].performClick()
            regle.onNode(bouton("Retirer 2 enregistrement(s) · 1 min 30 s")).performClick()
            regle.onNodeWithText("Jamais envoyés (1)", substring = true).assertIsDisplayed()
            regle.onNodeWithText("une archive est conservée chez Gisele", substring = true).assertIsDisplayed()
            regle.onNode(bouton("Valider")).assertIsNotEnabled()
            regle.onNodeWithText("J'efface définitivement 1 enregistrement(s) du téléphone et je retire 1", substring = true).performClick()
            regle.onNode(bouton("Valider")).assertIsEnabled().performClick()
            regle.waitForIdle()
            assertNotNull(Suppressions.get(ctx, "r9")); assertNotNull(Suppressions.get(ctx, "r2"))
            assertNull(Suppressions.get(ctx, "r1"))

            // Enregistrement qui a servi à la biographie : avertissement avant retrait.
            regle.onNodeWithText("Sans transcription (", substring = true).performClick()
            attendre("A servi à la biographie.")
            regle.onNode(bouton("Retirer")).performScrollTo().performClick()
            regle.onNodeWithText("Attention : 1 ont servi à la biographie. Le document n'est pas modifié.").assertIsDisplayed()
            regle.onNode(bouton("Annuler")).performClick()
            assertNull(Suppressions.get(ctx, "r1"))
            ecran.capture("suppr-demandes")
        }
    }
}
