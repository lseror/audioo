package com.serortech.audioo.flavor

import android.content.Context
import android.net.Uri
import com.serortech.audioo.drive.UploadWorker
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Points d'extension de la saveur Audioo : comportement historique inchangé. */
object Flavor {
    const val NAME = "Audioo"

    /** Découpe en sessions de 20 min et nouvelle session après un appel long. */
    const val SPLIT_SESSIONS = true

    fun filename(now: Date, counter: Int): String =
        "ideas_${dayFormat.format(now)}_${timeFormat.format(now)}_session_${counter.toString().padStart(3, '0')}.ogg"

    fun onServiceCreated(ctx: Context) {}
    fun onSegmentStarted(ctx: Context, uri: Uri, filename: String, startedAtMs: Long) {}
    fun onTick(ctx: Context, nowMs: Long) {}

    fun onSegmentFinalized(ctx: Context, uri: Uri, filename: String, endedAtMs: Long) {
        UploadWorker.enqueue(ctx.applicationContext, uri, filename)
    }

    private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val timeFormat = SimpleDateFormat("HH'h'mm", Locale.US)
}
