package com.serortech.audioo.depot

import org.json.JSONObject

/** Question posée par Gisele, contrat gisele-questions-v1 (AOO-44 / SC-306). */
data class Question(
    val id: String,
    val theme: String,
    val texte: String,
    val pour: List<String>,
    val ordre: Int,
    val active: Boolean,
)

/** Contenu de questions.json. Écrit par Gisele seule : l'appli ne le modifie jamais. */
data class Questions(
    val maj: String,
    val enCours: String?,
    val themes: Map<String, String>,
    val questions: List<Question>,
) {
    /** Questions actives destinées à [qui] (slug) ou à tous, par ordre puis id. */
    fun pour(qui: String): List<Question> =
        questions.filter { it.active && (qui in it.pour || TOUS in it.pour) }
            .sortedWith(compareBy({ it.ordre }, { it.id }))

    /** `en_cours` s'il désigne une question active pour [qui], sinon la première par ordre. */
    fun courante(qui: String): Question? = pour(qui).let { l -> l.firstOrNull { it.id == enCours } ?: l.firstOrNull() }

    companion object {
        const val SCHEMA = "gisele-questions-v1"
        const val TOUS = "tous"
        const val LAURENT = "laurent"

        /** Lève une exception explicite si le schéma est inconnu ou le JSON invalide. */
        fun parse(json: String): Questions {
            val o = JSONObject(json)
            val schema = o.optString("schema")
            require(schema == SCHEMA) { "schéma inconnu : « $schema »" }
            val themes = o.getJSONArray("themes")
            val qs = o.getJSONArray("questions")
            return Questions(
                maj = o.optString("maj"),
                enCours = if (o.isNull("en_cours")) null else o.getString("en_cours"),
                themes = (0 until themes.length()).associate { i ->
                    themes.getJSONObject(i).let { it.getString("id") to it.getString("titre") }
                },
                questions = (0 until qs.length()).map { i ->
                    val q = qs.getJSONObject(i)
                    // Liste dans le contrat ; chaîne seule tolérée (première forme proposée).
                    val pour = q.optJSONArray("pour")
                        ?.let { a -> (0 until a.length()).map { a.getString(it) } }
                        ?: listOf(q.getString("pour"))
                    Question(q.getString("id"), q.getString("theme"), q.getString("texte"),
                        pour, q.getInt("ordre"), q.getBoolean("active"))
                },
            )
        }
    }
}
