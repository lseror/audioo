package com.serortech.audioo.depot

/**
 * Accord du témoin (AOO-43, décision de Laurent du 21/12) : case cochée avant
 * l'enregistrement. Texte figé : tout changement de texte change [VERSION].
 */
object Accord {
    const val TEXTE = "Je donne mon accord pour la réutilisation de ce témoignage. " +
        "L'enregistrement est transcrit par Scaleway, et le texte est lu par Claude, l'assistant d'Anthropic."
    /** v2 (case sans mention des sous-traitants) n'a jamais été livrée. */
    const val VERSION = "v3"
    const val MODE = "case_cochee"
    /** AOO-46 : même texte, case cochée après l'enregistrement ; consentement_le postérieur à debut. */
    const val MODE_APRES = "case_cochee_apres"
}
