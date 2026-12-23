package com.serortech.audioo.depot

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Un enregistrement Gaudioo = un fichier OGG local + une fiche JSON dans
 * files/depots/<id>.json. La fiche survit à un arrêt du processus et porte le
 * type, le témoin, le consentement et l'état du dépôt chez Gisele.
 *
 * États : RECORDING → READY (ou BLOCKED_CONSENT) → DEPOSITED → (accusé Gisele) supprimé.
 */
data class Depot(
    val id: String,
    val uri: String,
    val filename: String,
    val type: String,
    val temoin: String?,
    val recordingId: String,
    val partie: Int,
    val debutMs: Long,
    val finMs: Long? = null,
    val lastAliveMs: Long? = null,
    /** Accord du témoin : case cochée à cet instant (ms UTC), avant l'enregistrement. */
    val consentLeMs: Long? = null,
    /** AOO-46 : case cochée après l'enregistrement (fiche bloquée débloquée par Laurent). */
    val consentApres: Boolean = false,
    val state: String = RECORDING,
    val sha256: String? = null,
    val taille: Long? = null,
    val dureeS: Int? = null,
    val driveId: String? = null,
    val driveName: String? = null,
    /** Réponse à une question de Gisele (AOO-44) ; null = enregistrement libre. */
    val questionId: String? = null,
    val theme: String? = null,
    val reponseN: Int? = null,
    /** Correction (AOO-45) : enregistrement_id de la réponse d'origine, jamais modifiée. */
    val corrigeId: String? = null,
    /** « ajout » ou « erreur », facultatif. */
    val natureDetail: String? = null,
    /** Correction écrite : fichier texte interne à l'appli, pas un audio. */
    val texte: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("uri", uri); put("filename", filename); put("type", type)
        putOpt("temoin", temoin); put("recordingId", recordingId); put("partie", partie)
        put("debutMs", debutMs); putOpt("finMs", finMs); putOpt("lastAliveMs", lastAliveMs)
        putOpt("consentLeMs", consentLeMs); if (consentApres) put("consentApres", true); put("state", state)
        putOpt("sha256", sha256); putOpt("taille", taille); putOpt("dureeS", dureeS)
        putOpt("driveId", driveId); putOpt("driveName", driveName)
        putOpt("questionId", questionId); putOpt("theme", theme); putOpt("reponseN", reponseN)
        putOpt("corrigeId", corrigeId); putOpt("natureDetail", natureDetail); if (texte) put("texte", true)
    }

    companion object {
        const val RECORDING = "RECORDING"
        const val READY = "READY"
        const val BLOCKED_CONSENT = "BLOCKED_CONSENT"
        const val DEPOSITED = "DEPOSITED"

        private fun JSONObject.optLongOrNull(k: String) = if (has(k) && !isNull(k)) getLong(k) else null
        private fun JSONObject.optIntOrNull(k: String) = if (has(k) && !isNull(k)) getInt(k) else null
        private fun JSONObject.optStrOrNull(k: String) = if (has(k) && !isNull(k)) getString(k) else null

        fun fromJson(o: JSONObject) = Depot(
            id = o.getString("id"), uri = o.getString("uri"), filename = o.getString("filename"),
            type = o.getString("type"), temoin = o.optStrOrNull("temoin"),
            recordingId = o.getString("recordingId"), partie = o.getInt("partie"),
            debutMs = o.getLong("debutMs"), finMs = o.optLongOrNull("finMs"),
            lastAliveMs = o.optLongOrNull("lastAliveMs"), consentLeMs = o.optLongOrNull("consentLeMs"),
            consentApres = o.optBoolean("consentApres", false),
            state = o.getString("state"),
            sha256 = o.optStrOrNull("sha256"), taille = o.optLongOrNull("taille"),
            dureeS = o.optIntOrNull("dureeS"), driveId = o.optStrOrNull("driveId"),
            driveName = o.optStrOrNull("driveName"), questionId = o.optStrOrNull("questionId"),
            theme = o.optStrOrNull("theme"), reponseN = o.optIntOrNull("reponseN"),
            corrigeId = o.optStrOrNull("corrigeId"), natureDetail = o.optStrOrNull("natureDetail"),
            texte = o.optBoolean("texte", false),
        )
    }
}

object DepotStore {
    private val lock = Any()

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "depots").apply { mkdirs() }

    fun save(ctx: Context, d: Depot) = synchronized(lock) {
        val f = File(dir(ctx), "${d.id}.json")
        val tmp = File(dir(ctx), "${d.id}.json.tmp")
        tmp.writeText(d.toJson().toString())
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun get(ctx: Context, id: String): Depot? = synchronized(lock) {
        val f = File(dir(ctx), "$id.json")
        if (!f.exists()) null else runCatching { Depot.fromJson(JSONObject(f.readText())) }.getOrNull()
    }

    fun all(ctx: Context): List<Depot> = synchronized(lock) {
        dir(ctx).listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { runCatching { Depot.fromJson(JSONObject(it.readText())) }.getOrNull() }
            .sortedBy { it.debutMs }
    }

    fun byUri(ctx: Context, uri: String): Depot? = all(ctx).firstOrNull { it.uri == uri }

    fun remove(ctx: Context, id: String) = synchronized(lock) { File(dir(ctx), "$id.json").delete() }

    fun update(ctx: Context, id: String, f: (Depot) -> Depot): Depot? = synchronized(lock) {
        val d = get(ctx, id) ?: return null
        val n = f(d); save(ctx, n); n
    }
}
