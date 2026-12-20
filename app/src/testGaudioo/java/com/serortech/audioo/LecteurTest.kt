package com.serortech.audioo

import com.serortech.audioo.ui.Lecteur
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Jamais de voix réseau : le texte des questions ne part pas chez un tiers. */
class LecteurTest {
    @Test fun voix() {
        assertTrue(Lecteur.estLocale("fr", false, emptySet()))
        assertFalse(Lecteur.estLocale("fr", true, emptySet()))
        assertFalse(Lecteur.estLocale("fr", false, setOf("notInstalled")))
        assertFalse(Lecteur.estLocale("en", false, emptySet()))
    }
}
