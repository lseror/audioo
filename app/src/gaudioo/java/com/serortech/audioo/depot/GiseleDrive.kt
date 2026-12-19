package com.serortech.audioo.depot

import android.content.Context
import android.net.Uri
import android.os.Build
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport
import com.google.api.client.http.InputStreamContent
import com.google.api.client.json.gson.GsonFactory
import com.google.api.services.drive.Drive
import com.serortech.audioo.BuildConfig
import com.serortech.audioo.drive.DriveAuth
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import com.google.api.services.drive.model.File as DriveFile

/**
 * Dépôt chez Gisele, contrat gaudioo-v1 fixé par sc-gisele (AOO-41 / SC-306) :
 * - dossier « Gisele/Depots-Gaudioo » retrouvé par properties.gisele_role='depots' ;
 * - nom <debut UTC>_<type>[_<temoin-slug>]_<sha256[:8]>.ogg, OGG tel quel ;
 * - métadonnées en `properties` PUBLIQUES (Gisele les lit) ;
 * - idempotence par properties.sha256 ; envoi résumable ;
 * - accusé : Gisele pose properties.gisele_ack=<sha256> après double copie.
 */
class GiseleDrive(private val ctx: Context, account: GoogleSignInAccount) {

    private val drive: Drive = Drive.Builder(
        GoogleNetHttpTransport.newTrustedTransport(),
        GsonFactory.getDefaultInstance(),
        DriveAuth.credential(ctx, account),
    ).setApplicationName("Gaudioo").build()

    private fun findFolder(role: String): String? =
        drive.files().list()
            .setQ("mimeType='$FOLDER_MIME' and trashed=false and properties has { key='gisele_role' and value='$role' }")
            .setSpaces("drive").setFields("files(id)").execute().files.firstOrNull()?.id

    private fun createFolder(name: String, role: String, parent: String): String =
        drive.files().create(DriveFile().apply {
            this.name = name
            mimeType = FOLDER_MIME
            parents = listOf(parent)
            properties = mapOf("gisele_role" to role)
        }).setFields("id").execute().id

    fun ensureDepotFolder(): String {
        findFolder(ROLE_DEPOTS)?.let { return it }
        val racine = findFolder(ROLE_RACINE) ?: createFolder("Gisele", ROLE_RACINE, "root")
        return createFolder("Depots-Gaudioo", ROLE_DEPOTS, racine)
    }

    fun findBySha(sha: String): DriveFile? =
        drive.files().list()
            .setQ("trashed=false and properties has { key='sha256' and value='$sha' }")
            .setSpaces("drive").setFields("files(id,name)").execute().files.firstOrNull()

    /** Envoie le fichier (ou retrouve un envoi précédent) ; rend (id, nom Drive). */
    fun deposer(d: Depot): Pair<String, String> {
        val sha = requireNotNull(d.sha256)
        findBySha(sha)?.let { return it.id to it.name }
        val folder = ensureDepotFolder()
        val name = nomDrive(d)
        val meta = DriveFile().apply {
            this.name = name
            mimeType = MIME_OGG
            parents = listOf(folder)
            properties = proprietes(d)
        }
        val input = ctx.contentResolver.openInputStream(Uri.parse(d.uri))
            ?: error("openInputStream null pour ${d.uri}")
        input.use {
            val content = InputStreamContent(MIME_OGG, it).setLength(requireNotNull(d.taille))
            val req = drive.files().create(meta, content).setFields("id,name")
            req.mediaHttpUploader.isDirectUploadEnabled = false // résumable
            val f = req.execute()
            return f.id to f.name
        }
    }

    /**
     * Ids des fichiers visibles par l'appli portant ce gisele_role, du plus
     * récemment modifié au plus ancien. Lecture seule.
     */
    fun visibles(role: String): List<String> =
        drive.files().list()
            .setQ("trashed=false and properties has { key='gisele_role' and value='$role' }")
            .setOrderBy("modifiedTime desc")
            .setSpaces("drive").setFields("files(id)").execute().files.map { it.id }

    fun lireTexte(driveId: String): String =
        java.io.ByteArrayOutputStream().also { drive.files().get(driveId).executeMediaAndDownloadTo(it) }
            .toString("UTF-8")

    /** properties.gisele_ack du fichier déposé, ou null. */
    fun accuse(driveId: String): String? =
        drive.files().get(driveId).setFields("properties").execute().properties?.get("gisele_ack")

    companion object {
        const val SCHEMA = "gaudioo-v1"
        const val ROLE_QUESTIONS = "questions"
        const val ROLE_DEPOTS = "depots"
        private const val ROLE_RACINE = "racine"
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
        private const val MIME_OGG = "audio/ogg"
        /** Drive : clé + valeur ≤ 124 octets UTF-8 par propriété. */
        private const val PROP_MAX = 124

        private fun utc(fmt: String) = SimpleDateFormat(fmt, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun iso(ms: Long): String = utc("yyyy-MM-dd'T'HH:mm:ss'Z'").format(Date(ms))

        fun slug(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
                .lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)

        fun nomDrive(d: Depot): String {
            val t = utc("yyyyMMdd'T'HHmmss'Z'").format(Date(d.debutMs))
            val temoin = d.temoin?.let { "_" + slug(it) }?.takeIf { it.length > 1 } ?: ""
            return "${t}_${d.type}${temoin}_${d.sha256!!.take(8)}.ogg"
        }

        private fun tronque(key: String, v: String): String {
            var s = v
            while ((key + s).toByteArray(Charsets.UTF_8).size > PROP_MAX) s = s.dropLast(1)
            return s
        }

        fun proprietes(d: Depot): Map<String, String> {
            val m = linkedMapOf(
                "schema" to SCHEMA,
                "type" to d.type,
                "debut" to iso(d.debutMs),
                "fin" to iso(requireNotNull(d.finMs)),
                "duree_s" to requireNotNull(d.dureeS).toString(),
                "sha256" to requireNotNull(d.sha256),
                "taille_o" to requireNotNull(d.taille).toString(),
                "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
                "app_version" to "gaudioo-${BuildConfig.VERSION_NAME}",
                "enregistrement_id" to d.recordingId,
                "partie" to d.partie.toString(),
            )
            if (d.type == TypeEnregistrement.TEMOIN.code) {
                m["temoin"] = requireNotNull(d.temoin)
                m["consentement"] = "oral_enregistre"
                m["consentement_t_s"] = requireNotNull(d.consentT).toString()
                m["consentement_partie"] = requireNotNull(d.consentPartie).toString()
            }
            if (d.questionId != null) {
                m["question_id"] = d.questionId
                m["theme"] = requireNotNull(d.theme)
                m["reponse_n"] = requireNotNull(d.reponseN).toString()
            }
            return m.mapValues { (k, v) -> tronque(k, v) }
        }
    }
}
