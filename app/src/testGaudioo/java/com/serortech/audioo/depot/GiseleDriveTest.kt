package com.serortech.audioo.depot

import org.junit.Assert.assertEquals
import org.junit.Test

/** Nom de fichier du contrat gaudioo-v1 : <debut UTC>_<type>[_<temoin-slug>]_<sha256[:8]>.ogg */
class GiseleDriveTest {
    private val sha = "0123456789abcdef".repeat(4)

    private fun depot(type: String, temoin: String?) = Depot(
        id = "x", uri = "content://x", filename = "f.ogg", type = type, temoin = temoin,
        recordingId = "r", partie = 1, debutMs = 1_734_355_800_000L, // 2024-12-16T13:30:00Z
        sha256 = sha,
    )

    @Test fun nomLaurent() =
        assertEquals("20241216T133000Z_laurent_01234567.ogg", GiseleDrive.nomDrive(depot("laurent", null)))

    @Test fun nomTemoinSlug() =
        assertEquals("20241216T133000Z_temoin_helene-d-arcy_01234567.ogg",
            GiseleDrive.nomDrive(depot("temoin", "  Hélène D'Arcy ")))

    private fun complet(questionId: String?) = depot("laurent", null).copy(
        finMs = 1_734_355_830_000L, dureeS = 30, taille = 10L,
        questionId = questionId, theme = questionId?.let { "pere" }, reponseN = questionId?.let { 2 })

    @Test fun reponseRattachee() {
        val p = GiseleDrive.proprietes(complet("pere-soiree-ensemble"))
        assertEquals("pere-soiree-ensemble", p["question_id"])
        assertEquals("pere", p["theme"])
        assertEquals("2", p["reponse_n"])
    }

    @Test fun enregistrementLibreSansQuestion() =
        assertEquals(emptySet<String>(), GiseleDrive.proprietes(complet(null)).keys intersect setOf("question_id", "theme", "reponse_n"))

    /** Accord v3 (case avec Scaleway et Anthropic) : consentement_le ≤ debut, même format ISO. */
    @Test fun accordTemoinCaseCochee() {
        val d = depot("temoin", "Hélène").copy(finMs = 1_734_355_830_000L, dureeS = 30, taille = 10L,
            consentLeMs = 1_734_355_795_000L)
        val p = GiseleDrive.proprietes(d)
        assertEquals("case_cochee", p["consentement"])
        assertEquals("v3", p["consentement_version"])
        assertEquals("2024-12-16T13:29:55Z", p["consentement_le"])
        assertEquals(true, p["consentement_le"]!! <= p["debut"]!!)
        assertEquals(emptySet<String>(), p.keys intersect setOf("consentement_t_s", "consentement_partie"))
        assertEquals(d, Depot.fromJson(d.toJson()))
    }

    /** AOO-46 : accord après coup ⇒ case_cochee_apres, consentement_le ≥ fin (règle sc-gisele e687811). */
    @Test fun accordTemoinApresCoup() {
        val d = depot("temoin", "test").copy(finMs = 1_734_355_830_000L, dureeS = 30, taille = 10L,
            consentLeMs = 1_734_355_900_000L, consentApres = true)
        val p = GiseleDrive.proprietes(d)
        assertEquals("case_cochee_apres", p["consentement"])
        assertEquals("v3", p["consentement_version"])
        assertEquals("2024-12-16T13:31:40Z", p["consentement_le"])
        assertEquals(true, p["consentement_le"]!! >= p["fin"]!!)
        assertEquals(d, Depot.fromJson(d.toJson()))
    }

    @Test fun ficheRelueAvecQuestion() {
        val d = complet("pere-soiree-ensemble")
        assertEquals(d, Depot.fromJson(d.toJson()))
        // Fiche écrite par la 0.0.14 : pas de champs question.
        assertEquals(null, Depot.fromJson(complet(null).toJson()).questionId)
    }

    @Test fun slugSansCaractereUtile() = assertEquals("", GiseleDrive.slug("!!!"))
}
