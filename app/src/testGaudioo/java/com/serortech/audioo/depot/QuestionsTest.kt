package com.serortech.audioo.depot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** Contrat gisele-questions-v1. */
class QuestionsTest {
    private fun json(enCours: String = "", schema: String = "gisele-questions-v1") = """
        {"schema":"$schema","maj":"2026-12-19T00:00:00Z",$enCours
         "themes":[{"id":"pere","titre":"Père"}],
         "questions":[
          {"id":"b","theme":"pere","texte":"B ?","pour":["tous"],"ordre":2,"active":true},
          {"id":"a","theme":"pere","texte":"A ?","pour":["laurent"],"ordre":1,"active":true},
          {"id":"c","theme":"pere","texte":"C ?","pour":["marie-dupont"],"ordre":0,"active":true},
          {"id":"d","theme":"pere","texte":"D ?","pour":"tous","ordre":0,"active":false}]}"""

    private fun courante(enCours: String) = Questions.parse(json(enCours)).courante("laurent")?.id

    @Test fun filtreEtOrdre() =
        assertEquals(listOf("a", "b"), Questions.parse(json()).pour("laurent").map { it.id })

    @Test fun enCoursRespecte() = assertEquals("b", courante("\"en_cours\":\"b\","))

    @Test fun enCoursAbsentOuNull() {
        assertEquals("a", courante(""))
        assertEquals("a", courante("\"en_cours\":null,"))
    }

    @Test fun enCoursInactifInconnuOuPourUnAutre() {
        for (id in listOf("d", "zzz", "c")) assertEquals("a", courante("\"en_cours\":\"$id\","))
    }

    @Test fun aucuneQuestion() = assertNull(
        Questions.parse("""{"schema":"gisele-questions-v1","themes":[],"questions":[]}""").courante("laurent"))

    @Test fun schemaInconnuRefuse() {
        assertThrows(IllegalArgumentException::class.java) { Questions.parse(json(schema = "v9")) }
    }
}
