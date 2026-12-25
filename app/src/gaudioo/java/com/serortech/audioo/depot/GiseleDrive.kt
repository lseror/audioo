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
 * - idempotence par enregistrement_id + partie + sha256 (deux textes courts
 *   identiques ont le même sha256) ; envoi résumable ;
 * - accusé : Gisele pose properties.gisele_ack=<sha256> après double copie.
 */
class GiseleDrive(private val ctx: Context, account: GoogleSignInAccount) : Suppressions.Drive {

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

    private fun dejaDepose(d: Depot): DriveFile? =
        drive.files().list()
            .setQ("trashed=false and properties has { key='sha256' and value='${d.sha256}' }" +
                " and properties has { key='enregistrement_id' and value='${d.recordingId}' }" +
                " and properties has { key='partie' and value='${d.partie}' }")
            .setSpaces("drive").setFields("files(id,name)").execute().files.firstOrNull()

    /** Envoie le fichier (ou retrouve un envoi précédent) ; rend (id, nom Drive). */
    fun deposer(d: Depot): Pair<String, String> {
        requireNotNull(d.sha256)
        dejaDepose(d)?.let { return it.id to it.name }
        val folder = ensureDepotFolder()
        val name = nomDrive(d)
        val mime = if (d.texte) MIME_TEXTE else MIME_OGG
        val meta = DriveFile().apply {
            this.name = name
            mimeType = mime
            parents = listOf(folder)
            properties = proprietes(d)
        }
        val input = ctx.contentResolver.openInputStream(Uri.parse(d.uri))
            ?: error("openInputStream null pour ${d.uri}")
        input.use {
            val content = InputStreamContent(mime, it).setLength(requireNotNull(d.taille))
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

    /** Tous les fichiers visibles portant properties[cle]=valeur, avec leurs properties. Lecture seule. */
    fun lister(cle: String, valeur: String): List<FichierDrive> {
        val res = mutableListOf<FichierDrive>()
        var page: String? = null
        do {
            val r = drive.files().list()
                .setQ("trashed=false and properties has { key='$cle' and value='$valeur' }")
                .setSpaces("drive").setPageSize(1000).setPageToken(page)
                .setFields("nextPageToken,files(id,name,modifiedTime,properties)").execute()
            r.files.mapTo(res) { FichierDrive(it.id, it.name, it.modifiedTime?.value ?: 0L, it.properties.orEmpty()) }
            page = r.nextPageToken
        } while (page != null)
        return res
    }

    /** AOO-47 : parties non mises à la corbeille d'un enregistrement (audio et textes). */
    override fun parties(enregistrementId: String): List<FichierDrive> =
        lister("enregistrement_id", enregistrementId).filter { it.props["schema"] == SCHEMA }

    /** AOO-47 : ajoute des properties (les autres sont gardées). */
    override fun poser(fileId: String, props: Map<String, String>) {
        drive.files().update(fileId, DriveFile().apply { properties = props }).setFields("id").execute()
    }

    /** AOO-47 : corbeille du Drive, récupérable 30 jours ; jamais de suppression définitive. */
    override fun corbeille(fileId: String) {
        drive.files().update(fileId, DriveFile().apply { trashed = true }).setFields("id").execute()
    }

    /** properties.gisele_ack du fichier déposé, ou null. */
    fun accuse(driveId: String): String? =
        drive.files().get(driveId).setFields("properties").execute().properties?.get("gisele_ack")

    companion object {
        const val SCHEMA = "gaudioo-v1"
        const val ROLE_QUESTIONS = "questions"
        const val NATURE_CORRECTION = "correction"
        const val ROLE_DEPOTS = "depots"
        private const val ROLE_RACINE = "racine"
        private const val FOLDER_MIME = "application/vnd.google-apps.folder"
        private const val MIME_OGG = "audio/ogg"
        private const val MIME_TEXTE = "text/plain"
        /** Drive : clé + valeur ≤ 124 octets UTF-8 par propriété. */
        private const val PROP_MAX = 124

        private fun utc(fmt: String) = SimpleDateFormat(fmt, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun deIso(s: String): Long? = runCatching { utc("yyyy-MM-dd'T'HH:mm:ss'Z'").parse(s)?.time }.getOrNull()
        fun iso(ms: Long): String = utc("yyyy-MM-dd'T'HH:mm:ss'Z'").format(Date(ms))

        fun slug(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
                .lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)

        fun nomDrive(d: Depot): String {
            val t = utc("yyyyMMdd'T'HHmmss'Z'").format(Date(d.debutMs))
            val temoin = d.temoin?.let { "_" + slug(it) }?.takeIf { it.length > 1 } ?: ""
            return "${t}_${d.type}${temoin}_${d.sha256!!.take(8)}.${if (d.texte) "txt" else "ogg"}"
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
                "sha256" to requireNotNull(d.sha256),
                "taille_o" to requireNotNull(d.taille).toString(),
                "device" to "${Build.MANUFACTURER} ${Build.MODEL}",
                "app_version" to "gaudioo-${BuildConfig.VERSION_NAME}",
                "enregistrement_id" to d.recordingId,
                "partie" to d.partie.toString(),
            )
            if (!d.texte) {
                m["fin"] = iso(requireNotNull(d.finMs))
                m["duree_s"] = requireNotNull(d.dureeS).toString()
            }
            if (d.corrigeId != null) {
                m["nature"] = NATURE_CORRECTION
                m["corrige_enregistrement_id"] = d.corrigeId
                d.natureDetail?.let { m["nature_detail"] = it }
            }
            if (d.type == TypeEnregistrement.TEMOIN.code) {
                m["temoin"] = requireNotNull(d.temoin)
                m["consentement"] = if (d.consentApres) Accord.MODE_APRES else Accord.MODE
                m["consentement_version"] = Accord.VERSION
                m["consentement_le"] = iso(requireNotNull(d.consentLeMs))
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
