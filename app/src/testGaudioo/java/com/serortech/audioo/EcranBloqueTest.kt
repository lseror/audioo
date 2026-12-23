package com.serortech.audioo

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import com.serortech.audioo.depot.Accord
import com.serortech.audioo.depot.Bloques
import com.serortech.audioo.depot.Depot
import com.serortech.audioo.depot.DepotStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** AOO-46 : enregistrement témoin bloqué ⇒ Donner l'accord (puis envoi) ou Supprimer du téléphone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RoboConfig(sdk = [34], qualifiers = "w411dp-h2400dp-xhdpi")
class EcranBloqueTest {
    @get:Rule val regle = createEmptyComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

    @Before fun init() {
        WorkManagerImpl.setDelegate(null)
        WorkManager.initialize(ctx, Configuration.Builder().build())
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Fiche bloquée sur un vrai fichier (uri file://) pour constater l'effacement. */
    private fun bloque(n: Int): Pair<Depot, File> {
        val f = File(ctx.filesDir, "gaudioo_2026-12-21_10h27_temoin_00$n.ogg").apply { writeText("ogg") }
        val d = Depot(id = "b$n", uri = "file://${f.path}", filename = f.name, type = "temoin", temoin = "test",
            recordingId = "r$n", partie = 1, debutMs = 1_766_309_220_000L, finMs = 1_766_309_250_000L,
            state = Depot.BLOCKED_CONSENT, sha256 = "ab".repeat(32), taille = 3, dureeS = 30, texte = true)
        DepotStore.save(ctx, d)
        return d to f
    }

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

    private fun bouton(t: String) = hasText(t) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test fun accordPuisEnvoi() {
        val (d, f) = bloque(2)
        ActivityScenario.launch(MainActivity::class.java).use { ecran ->
            ecran.capture("bloque-gestes")
            regle.onNode(bouton("Donner l'accord")).performScrollTo().performClick()
            regle.onNode(bouton("Donner l'accord et envoyer")).assertIsNotEnabled()
            ecran.capture("bloque-accord-non-coche")
            // Fermer sans cocher : rien ne change.
            regle.onNode(bouton("Annuler")).performClick()
            assertEquals(Depot.BLOCKED_CONSENT, DepotStore.get(ctx, d.id)!!.state)

            regle.onNode(bouton("Donner l'accord")).performScrollTo().performClick()
            val avant = System.currentTimeMillis()
            regle.onNodeWithText(Accord.TEXTE).performClick()
            regle.onNode(bouton("Donner l'accord et envoyer")).assertIsEnabled().performClick()
            regle.waitForIdle()
            val n = DepotStore.get(ctx, d.id)!!
            assertEquals(Depot.READY, n.state)
            assertTrue(n.consentApres)
            assertTrue(n.consentLeMs!! >= avant && n.consentLeMs!! >= n.finMs!!)
            assertTrue(f.exists())
            val travail = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork("depot-${d.id}").get()
            assertEquals(1, travail.size)
        }
    }

    @Test fun supprimerAvecCase() {
        val (d, f) = bloque(3)
        ActivityScenario.launch(MainActivity::class.java).use { ecran ->
            regle.onNode(bouton("Supprimer du téléphone")).performScrollTo().performClick()
            regle.onNode(bouton("Valider")).assertIsNotEnabled()
            ecran.capture("bloque-suppr-non-coche")
            regle.onNodeWithText("Je supprime définitivement", substring = true).performClick()
            ecran.capture("bloque-suppr-coche")
            regle.onNode(bouton("Valider")).assertIsEnabled().performClick()
            regle.waitForIdle()
            assertNull(DepotStore.get(ctx, d.id))
            assertFalse(f.exists())
            val journal = File(ctx.filesDir, Bloques.JOURNAL).readText()
            assertTrue(journal.contains(d.filename) && journal.contains(";test;"))
            ecran.capture("bloque-supprime")
        }
    }

    /** Aucun geste sur une fiche non bloquée : ni envoi, ni effacement. */
    @Test fun gestesRefusesHorsBloque() {
        val (d, f) = bloque(4)
        DepotStore.save(ctx, d.copy(state = Depot.DEPOSITED))
        assertNull(Bloques.donnerAccord(ctx, d.id))
        assertFalse(Bloques.supprimer(ctx, d.id))
        assertTrue(f.exists())
        assertEquals(Depot.DEPOSITED, DepotStore.get(ctx, d.id)!!.state)
    }
}
