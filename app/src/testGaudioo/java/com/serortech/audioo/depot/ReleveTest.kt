package com.serortech.audioo.depot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ReleveTest {
    private fun drive(id: String, debut: String, vararg p: Pair<String, String>, ext: String = "ogg", partie: Int = 1) =
        FichierDrive("d-$id-$partie", "x.$ext", 1L, mapOf("schema" to "gaudioo-v1", "enregistrement_id" to id,
            "type" to "laurent", "debut" to debut, "sha256" to "sha-$id-$partie", "partie" to "$partie") + p)

    private val origine = drive("o", "2026-12-19T10:00:00Z", "question_id" to "q1", "theme" to "enfance",
        "reponse_n" to "1", "duree_s" to "4", "taille_o" to "100", "gisele_ack" to "sha-o-1")

    private fun Releve.lues(locaux: List<Depot> = emptyList()) = captations(locaux) { "local" }

    @Test fun correctionsRattacheesParDate() {
        val c = Releve(
            depots = listOf(
                drive("k2", "2026-12-19T12:00:00Z", "corrige_enregistrement_id" to "o", ext = "txt"),
                drive("k1", "2026-12-19T11:00:00Z", "corrige_enregistrement_id" to "o"),
                origine),
            transcriptions = mapOf("sha-o-1" to "bonjour"), textes = mapOf("d-k2-1" to "en fait non"),
        ).lues().single()
        assertEquals("o", c.id)
        assertEquals("bonjour", c.parties.single().contenu)
        assertEquals(Etat.RECU, c.etat)
        assertEquals(listOf("k1", "k2"), c.corrections.map { it.id })
        assertEquals("en fait non", c.corrections[1].parties.single().contenu)
        assertNull(c.corrections[0].parties.single().contenu)
    }

    @Test fun correctionSansOrigineResteVisible() =
        assertEquals(listOf("k"), Releve(listOf(drive("k", "2026-12-19T11:00:00Z", "corrige_enregistrement_id" to "absent")))
            .lues().map { it.id })

    @Test fun partiesReuniesEtatLeMoinsAvance() {
        val c = Releve(listOf(drive("o", "2026-12-19T10:05:00Z", "duree_s" to "6", partie = 2), origine)).lues().single()
        assertEquals(listOf(1, 2), c.parties.map { it.partie })
        assertEquals(10, c.dureeS)
        assertEquals(Etat.ENVOYE, c.etat)
    }

    @Test fun accuseDifferentSignale() =
        assertEquals(Etat.ACCUSE_DIFFERENT,
            Releve(listOf(drive("a", "2026-12-19T10:00:00Z", "gisele_ack" to "autre"))).lues().single().etat)

    @Test fun ficheLocaleEtDriveUneSeuleFois() {
        val o = Releve(listOf(origine)).lues().single()
        val f = Corrections.fiche("k", "file:///k", "été".toByteArray(), o, Corrections.ERREUR, 1_797_681_600_000L)
        val avant = Releve(listOf(origine)).lues(listOf(f)).single().corrections.single()
        assertEquals(Etat.A_ENVOYER, avant.etat)
        assertEquals("local", avant.parties.single().contenu)
        val depose = FichierDrive("d", GiseleDrive.nomDrive(f), 1L, f.propsTest())
        val apres = Releve(listOf(origine, depose)).lues(listOf(f)).single().corrections.single()
        assertEquals(Etat.ENVOYE, apres.etat)
        assertEquals("local", apres.parties.single().contenu)
    }

    private fun Depot.propsTest() = GiseleDrive.proprietes(this)

    @Test fun proprietesCorrectionEcrite() {
        val o = Releve(listOf(origine)).lues().single()
        val f = Corrections.fiche("k", "file:///k", "été".toByteArray(), o, null, 1_797_681_600_000L)
        val p = f.propsTest()
        assertEquals("correction", p["nature"])
        assertEquals("o", p["corrige_enregistrement_id"])
        assertEquals("q1", p["question_id"]); assertEquals("enfance", p["theme"]); assertEquals("1", p["reponse_n"])
        assertEquals("k", p["enregistrement_id"]); assertEquals("5", p["taille_o"]); assertEquals("laurent", p["type"])
        assertEquals(emptySet<String>(), p.keys intersect setOf("fin", "duree_s", "nature_detail"))
        assertEquals(true, GiseleDrive.nomDrive(f).endsWith("_laurent_${f.sha256!!.take(8)}.txt"))
        assertEquals(f, Depot.fromJson(f.toJson()))
    }

    @Test fun transcriptionVerifiee() {
        val j = """{"schema":"gisele-transcription-v1","audio_sha256":"a","enregistrement_id":"e","partie":1,"maj":"x","texte":""}"""
        assertEquals("", Releve.lireTranscription(j, "a"))
        assertThrows(IllegalArgumentException::class.java) { Releve.lireTranscription(j, "b") }
        assertThrows(IllegalArgumentException::class.java) { Releve.lireTranscription(j.replace("-v1", "-v2"), "a") }
    }

    @Test fun releveRelu() {
        val l = listOf(origine)
        assertEquals(l, Releve.depotsDeJson(Releve.depotsVersJson(l)))
    }
}
