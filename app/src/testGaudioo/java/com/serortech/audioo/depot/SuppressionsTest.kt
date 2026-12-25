package com.serortech.audioo.depot

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** AOO-47, contrat gaudioo-suppression-v1, avec un faux Drive (côté Gisele simulé). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SuppressionsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()

    /** Faux Drive : fichiers non mis à la corbeille ; panne réseau programmable. */
    class FauxDrive : Suppressions.Drive {
        val fichiers = mutableMapOf<String, FichierDrive>()
        val corbeille = mutableListOf<String>()
        var poses = 0
        var panne = false
        override fun parties(enregistrementId: String): List<FichierDrive> {
            if (panne) throw java.io.IOException("réseau coupé")
            return fichiers.values.filter { it.props["enregistrement_id"] == enregistrementId }
        }
        override fun poser(fileId: String, props: Map<String, String>) {
            if (panne) throw java.io.IOException("réseau coupé")
            poses++; val f = fichiers.getValue(fileId); fichiers[fileId] = f.copy(props = f.props + props)
        }
        override fun corbeille(fileId: String) {
            if (panne) throw java.io.IOException("réseau coupé")
            fichiers.remove(fileId); corbeille += fileId
        }
        /** Gisele traite la demande : accusé de retrait. */
        fun giseleRetire(fileId: String) {
            val f = fichiers.getValue(fileId)
            if (f.props[Suppressions.P_DEMANDEE] != null)
                fichiers[fileId] = f.copy(props = f.props + mapOf(Suppressions.P_SUPPRIME to "2026-12-25T13:00:00Z", Suppressions.P_DETAIL to "retire"))
        }
    }

    private fun drive(id: String, enr: String, ack: Boolean = true, autres: Map<String, String> = emptyMap()) = FichierDrive(
        id, "20261225T120000Z_temoin_essai-aoo47_$id.ogg", 0L,
        mapOf("schema" to GiseleDrive.SCHEMA, "enregistrement_id" to enr, "partie" to "1", "type" to "temoin",
            "temoin" to "essai-aoo47", "debut" to "2026-12-25T12:00:00Z", "duree_s" to "4", "sha256" to "s$id") +
            (if (ack) mapOf("gisele_ack" to "s$id") else emptyMap()) + autres)

    private fun local(n: Int, state: String): Pair<Depot, File> {
        val f = File(ctx.filesDir, "gaudioo_essai_$n.ogg").apply { writeText("ogg") }
        val d = Depot(id = "l$n", uri = "file://${f.path}", filename = f.name, type = "temoin", temoin = "essai-aoo47",
            recordingId = "r$n", partie = 1, debutMs = 1_766_664_000_000L + n, finMs = 1_766_664_004_000L + n,
            state = state, sha256 = "ab".repeat(32), taille = 3, dureeS = 4)
        DepotStore.save(ctx, d)
        return d to f
    }

    private fun captations(fd: FauxDrive? = null) =
        Releve(depots = fd?.fichiers?.values?.toList().orEmpty()).captations(DepotStore.all(ctx)) { null }

    @Before fun init() {
        WorkManagerImpl.setDelegate(null)
        WorkManager.initialize(ctx, Configuration.Builder().build())
    }

    @Test fun jamaisEnvoyeSupprimeSansReseauLesAutresIntacts() {
        val (_, f1) = local(1, Depot.BLOCKED_CONSENT)
        val (d2, f2) = local(2, Depot.BLOCKED_CONSENT)
        val c = captations().first { it.id == "r1" }
        assertEquals(EtatTranscription.JAMAIS_ENVOYE, c.transcription)
        assertEquals(listOf("r1"), Suppressions.demander(ctx, listOf(c)))
        assertFalse(Suppressions.executer(ctx, null))
        assertFalse(f1.exists())
        assertNull(DepotStore.all(ctx).firstOrNull { it.recordingId == "r1" })
        val dem = Suppressions.get(ctx, "r1")!!
        assertEquals(Suppressions.Etat.SUPPRIMEE, dem.etat); assertFalse(dem.vuDrive); assertEquals(1, dem.telephone)
        // L'autre enregistrement est intact.
        assertTrue(f2.exists()); assertEquals(d2, DepotStore.get(ctx, d2.id))
        assertTrue(File(ctx.filesDir, Suppressions.JOURNAL).readText().contains(";laurent;supprime;r1;"))
    }

    @Test fun enFileSansDriveGardeJusquaVerification() {
        val (_, f) = local(3, Depot.READY)
        Suppressions.demander(ctx, captations().filter { it.id == "r3" })
        assertTrue(Suppressions.executer(ctx, null))
        assertTrue(f.exists())
        assertNotNull(Suppressions.get(ctx, "r3")!!.erreur)
        // Drive relu, aucune copie : effacement définitif.
        assertFalse(Suppressions.executer(ctx, FauxDrive()))
        assertFalse(f.exists())
        assertEquals(Suppressions.Etat.SUPPRIMEE, Suppressions.get(ctx, "r3")!!.etat)
    }

    @Test fun retraitDeBoutEnBoutAvecPanneReseau() {
        val fd = FauxDrive()
        fd.fichiers["a"] = drive("a", "rA"); fd.fichiers["b"] = drive("b", "rB")
        Suppressions.demander(ctx, captations(fd).filter { it.id == "rA" })

        // Panne réseau en cours de suppression : échec affiché, rien de perdu.
        fd.panne = true
        assertTrue(Suppressions.executer(ctx, fd))
        assertTrue(Suppressions.get(ctx, "rA")!!.erreur!!.startsWith("échec réseau"))
        fd.panne = false

        // Rejouée : demande posée une fois, même après une seconde passe.
        assertTrue(Suppressions.executer(ctx, fd))
        assertTrue(Suppressions.executer(ctx, fd))
        assertEquals(1, fd.poses)
        val dem = Suppressions.get(ctx, "rA")!!
        assertEquals(Suppressions.Etat.DEMANDEE, dem.etat); assertTrue(dem.vuDrive); assertNull(dem.erreur)
        assertEquals("laurent", fd.fichiers["a"]!!.props[Suppressions.P_PAR])

        // Accusé de Gisele : corbeille Drive, puis « retiré ».
        fd.giseleRetire("a")
        assertFalse(Suppressions.executer(ctx, fd))
        assertEquals(listOf("a"), fd.corbeille)
        val fin = Suppressions.get(ctx, "rA")!!
        assertEquals(Suppressions.Etat.SUPPRIMEE, fin.etat); assertEquals("retire", fin.detailGisele)
        // L'autre enregistrement n'a pas bougé.
        assertEquals(drive("b", "rB"), fd.fichiers["b"])
    }

    @Test fun accuseSansGiseleAckPasDeCorbeille() {
        val fd = FauxDrive()
        fd.fichiers["c"] = drive("c", "rC", ack = false)
        Suppressions.demander(ctx, captations(fd).filter { it.id == "rC" })
        Suppressions.executer(ctx, fd)
        fd.giseleRetire("c")
        assertTrue(Suppressions.executer(ctx, fd))
        assertTrue(fd.corbeille.isEmpty())
        assertEquals(Suppressions.Etat.DEMANDEE, Suppressions.get(ctx, "rC")!!.etat)
    }

    @Test fun refusDeGiseleAfficheEtRejouable() {
        val fd = FauxDrive()
        fd.fichiers["d"] = drive("d", "rD", autres = mapOf(Suppressions.P_DEMANDEE to "x", Suppressions.P_ECHEC to "inconnu"))
        Suppressions.demander(ctx, captations(fd).filter { it.id == "rD" })
        Suppressions.executer(ctx, fd)
        assertEquals(Suppressions.Etat.ECHEC, Suppressions.get(ctx, "rD")!!.etat)
        assertEquals("inconnu", Suppressions.get(ctx, "rD")!!.giseleEchec)
        Suppressions.rejouer(ctx, "rD")
        assertEquals(Suppressions.Etat.DEMANDEE, Suppressions.get(ctx, "rD")!!.etat)
    }

    @Test(expected = IllegalArgumentException::class) fun listeVideRefusee() { Suppressions.demander(ctx, emptyList()) }

    @Test fun demandeNonDoublee() {
        local(5, Depot.BLOCKED_CONSENT)
        val c = captations().filter { it.id == "r5" }
        assertEquals(1, Suppressions.demander(ctx, c).size)
        assertEquals(0, Suppressions.demander(ctx, c).size)
    }

    @Test fun etatsDeTranscription() {
        val fd = FauxDrive()
        listOf("faite", "vide", "attente", "echec", "refusee").forEachIndexed { i, e ->
            fd.fichiers["t$i"] = drive("t$i", "rt$i", autres = mapOf(Suppressions.P_TRANSCRIPTION to e))
        }
        fd.fichiers["u"] = drive("u", "ru", autres = mapOf(Suppressions.P_UTILISE to "1"))
        val parId = captations(fd).associateBy { it.id }
        assertEquals(listOf(EtatTranscription.FAITE, EtatTranscription.VIDE, EtatTranscription.ATTENTE,
            EtatTranscription.ECHEC, EtatTranscription.REFUSEE), (0..4).map { parId.getValue("rt$it").transcription })
        assertEquals(EtatTranscription.INCONNU, parId.getValue("ru").transcription)
        assertTrue(parId.getValue("ru").utilise)
        assertFalse(EtatTranscription.FAITE.sans)
    }
}
