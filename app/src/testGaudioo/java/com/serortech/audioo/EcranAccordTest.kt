package com.serortech.audioo

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import com.serortech.audioo.depot.Accord
import com.serortech.audioo.depot.GaudiooSession
import com.serortech.audioo.service.VoiceRecorderService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as RoboConfig
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** AOO-43 : en type témoin, Enregistrer reste inactif tant que la case d'accord n'est pas cochée. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RoboConfig(sdk = [34], qualifiers = "w411dp-h2000dp-xhdpi")
class EcranAccordTest {
    @get:Rule val regle = createEmptyComposeRule()
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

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

    @Test fun caseLibereEnregistrer() {
        // Instance d'un test précédent de la même classe : remplacée.
        WorkManagerImpl.setDelegate(null)
        WorkManager.initialize(ctx, Configuration.Builder().build())
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.POST_NOTIFICATIONS)
        ActivityScenario.launch(MainActivity::class.java).use { ecran ->
            regle.onNode(bouton("Enregistrer")).assertIsEnabled()
            regle.onNodeWithText("Témoin").performClick()
            regle.onNode(bouton("Enregistrer")).assertIsNotEnabled()
            regle.onNode(hasSetTextAction()).performTextInput("Hélène")
            regle.onNode(bouton("Enregistrer")).assertIsNotEnabled()
            ecran.capture("accord-non-coche")

            val avant = System.currentTimeMillis()
            regle.onNodeWithText(Accord.TEXTE).performClick()
            regle.onNode(bouton("Enregistrer")).assertIsEnabled()
            ecran.capture("accord-coche")
            // Décocher rebloque.
            regle.onNodeWithText(Accord.TEXTE).performClick()
            regle.onNode(bouton("Enregistrer")).assertIsNotEnabled()
            // Changer de témoin efface l'accord.
            regle.onNodeWithText(Accord.TEXTE).performClick()
            regle.onNode(hasSetTextAction()).performTextInput(" D.")
            regle.onNode(bouton("Enregistrer")).assertIsNotEnabled()

            regle.onNodeWithText(Accord.TEXTE).performClick()
            regle.onNode(bouton("Enregistrer")).performClick()
            val c = GaudiooSession.courant(ctx)
            assertEquals(listOf("temoin", "Hélène D."), listOf(c.type.code, c.temoin))
            assertTrue(c.consentLeMs!! >= avant)
            assertEquals(VoiceRecorderService.ACTION_START, shadowOf(ctx).nextStartedService.action)
        }
    }

    @Test fun laurentSansAccord() {
        GaudiooSession.commencer(ctx, com.serortech.audioo.depot.TypeEnregistrement.LAURENT, null)
        assertNull(GaudiooSession.courant(ctx).consentLeMs)
    }
}
