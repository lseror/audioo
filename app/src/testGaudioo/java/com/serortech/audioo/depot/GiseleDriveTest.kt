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

    @Test fun slugSansCaractereUtile() = assertEquals("", GiseleDrive.slug("!!!"))
}
