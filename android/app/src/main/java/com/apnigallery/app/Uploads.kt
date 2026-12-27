package com.apnigallery.app

import android.util.Log
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.core.net.toFile
import androidx.core.net.toUri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Queue of things to send to the family. Saved on disk, so it survives a restart. */
object Uploads {
    data class Failed(val uri: String, val name: String, val why: String)
    data class State(
        val waiting: Int = 0, val done: Int = 0, val name: String? = null, val fraction: Float = 0f,
        val failed: List<Failed> = emptyList(), val sent: Set<String> = emptySet(),
    )

    val state = MutableStateFlow(State())
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences("uploads", Context.MODE_PRIVATE)
        publish(read())
    }

    private fun read(): List<JSONObject> = JSONArray(prefs.getString("queue", "[]")).objects()

    private fun publish(q: List<JSONObject>) = state.update { s ->
        val failed = q.filter { it.has("error") }
        s.copy(
            waiting = q.size - failed.size,
            failed = failed.map { Failed(it.getString("uri"), it.getString("name"), it.getString("error")) },
            sent = prefs.getStringSet("sent", emptySet())!!.toSet(),
        )
    }

    @Synchronized
    private fun edit(change: (List<JSONObject>) -> List<JSONObject>) {
        val q = change(read())
        prefs.edit(commit = true) { putString("queue", JSONArray(q).toString()) }
        publish(q)
    }

    /** One photo can wait twice, for different people. */
    private fun key(job: JSONObject) = job.getString("uri") + "|" + job.optJSONArray("viewers")

    fun add(context: Context, items: List<Item>, albumId: String?, wifiOnly: Boolean, viewers: List<String>? = null) {
        val new = items.map {
            JSONObject().put("uri", it.uri.toString()).put("name", it.name).put("mime", it.mime).put("width", it.width)
                .put("height", it.height).put("duration", it.duration).put("taken_at", it.taken).put("album_id", albumId).put("wifi", wifiOnly).put("viewers", viewers?.let { v -> JSONArray(v.sorted()) })
        }
        val keys = new.map(::key).toSet()
        edit { q -> q.filter { key(it) !in keys } + new }
        start(context)
    }

    fun retry(context: Context) {
        edit { q -> q.onEach { it.remove("error") } }
        start(context)
    }

    fun dropFailed() = edit { q ->
        q.filter { it.has("error") }.forEach { cleanup(it) }
        q.filter { !it.has("error") }
    }

    /** Waits for Wi-Fi only when everything left asked for Wi-Fi. */
    internal fun start(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val left = read().filter { !it.has("error") }
        if (left.isEmpty()) return
        val net = if (left.all { it.optBoolean("wifi") }) NetworkType.UNMETERED else NetworkType.CONNECTED
        // REPLACE is safe: finished parts are remembered by the server, so work resumes.
        WorkManager.getInstance(context).enqueueUniqueWork(
            "upload", policy,
            OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(net).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS).build(),
        )
    }

    @Synchronized
    internal fun next(metered: Boolean): JSONObject? = read().firstOrNull { !it.has("error") && !(metered && it.optBoolean("wifi")) }

    /** Everything queued, including failures, so auto-send does not add it twice. */
    fun queued(): Set<String> = read().map { it.getString("uri") }.toSet()

    internal fun fail(job: JSONObject, why: String) = edit { q ->
        q.onEach { if (key(it) == key(job)) it.put("error", why) }
    }

    @Synchronized
    internal fun finish(job: JSONObject) {
        val uri = job.getString("uri")
        if (!uri.startsWith("file:")) {
            prefs.edit(commit = true) { putStringSet("sent", prefs.getStringSet("sent", emptySet())!! + uri) }
        }
        edit { q -> q.filter { key(it) != key(job) } }
        cleanup(job)
        state.update { it.copy(done = it.done + 1, fraction = 0f) }
    }

    internal fun progress(name: String?, fraction: Float) = state.update { it.copy(name = name, fraction = fraction) }

    private fun cleanup(job: JSONObject) {
        job.getString("uri").toUri().takeIf { it.scheme == "file" }?.toFile()?.delete()
    }
}

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private class Gone : Exception()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // May be refused when started from the background; parts still resume if Android stops us.
        runCatching { setForeground(getForegroundInfo()) }
        try {
            var tried = false
            while (true) {
                val metered = applicationContext.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
                val job = Uploads.next(metered) ?: break
                tried = true
                try {
                    upload(job)
                    Uploads.finish(job)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Gone) {
                    Uploads.fail(job, tr("This file is no longer on the phone.", "यह फ़ाइल अब फ़ोन में नहीं है।"))
                } catch (e: ApiException) {
                    if (e.code >= 500 && e.code != 507 || e.code == 429 || e.code == 408) return@withContext Result.retry()
                    Uploads.fail(job, e.friendly())
                } catch (e: IOException) {
                    return@withContext Result.retry()
                } catch (e: Exception) {
                    Uploads.fail(job, e.friendly())
                }
            }
            if (tried) try { Api.call("POST", "/ring") } catch (e: IOException) { Log.w("ApniGallery", "Family not told", e) } catch (e: ApiException) { Log.w("ApniGallery", "Family not told", e) }
            Uploads.start(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE) // Wi-Fi-only items still waiting
            Result.success()
        } finally {
            Uploads.progress(null, 0f)
        }
    }

    private fun open(uri: Uri): InputStream = try {
        applicationContext.contentResolver.openInputStream(uri) ?: throw Gone()
    } catch (e: IOException) {
        throw Gone()
    } catch (e: SecurityException) {
        throw Gone()
    }

    private suspend fun upload(job: JSONObject) {
        val original = job.getString("uri").toUri()
        // The map feature may read where a photo was taken; the family copy must not reveal it.
        val uri = if (Build.VERSION.SDK_INT >= 31 && original.authority == "media") {
            runCatching { MediaStore.getRedactedUri(applicationContext.contentResolver, original) }.getOrNull() ?: original
        } else original
        val name = job.getString("name")
        Uploads.progress(name, 0f)

        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        open(uri).use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
                size += n
            }
        }
        val meta = JSONObject(job.toString()).apply { remove("uri"); remove("wifi") }
            .put("size", size).put("sha256", digest.digest().joinToString("") { "%02x".format(it) })
        val start = Api.call("POST", "/media", meta)
        if (start.getBoolean("complete")) return
        val id = start.getString("id")
        val done = start.getJSONArray("done").let { a -> List(a.length()) { a.getInt(it) } }.toSet()

        thumbnail(uri, job.getString("mime"))?.let(::jpeg)?.let { Api.call("PUT", "/media/$id/thumb", raw = it.toRequestBody()) }

        val buf = ByteArray(start.getInt("part_size"))
        open(uri).use { input ->
            var part = 1
            var sent = 0L
            while (sent < size) {
                coroutineContext.ensureActive()
                var n = 0
                while (n < buf.size) {
                    val r = input.read(buf, n, buf.size - n)
                    if (r < 0) break
                    n += r
                }
                if (n == 0) throw Gone() // file shrank under us
                if (part !in done) Api.call("PUT", "/media/$id/part/$part", raw = buf.toRequestBody(null, 0, n))
                sent += n
                part++
                Uploads.progress(name, sent.toFloat() / size)
            }
        }
        Api.call("POST", "/media/$id/complete")
    }

    /** About 1000 px, so family tiles look sharp. */
    private fun thumbnail(uri: Uri, mime: String): Bitmap? = runCatching {
        if (mime.startsWith("video/")) MediaMetadataRetriever().use { r ->
            r.setDataSource(applicationContext, uri)
            r.getFrameAtTime(0)?.let { b ->
                val k = minOf(1f, 1000f / maxOf(b.width, b.height))
                Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
            }
        } else ImageDecoder.decodeBitmap(ImageDecoder.createSource(applicationContext.contentResolver, uri)) { d, info, _ ->
            val k = minOf(1f, 1000f / maxOf(info.size.width, info.size.height))
            d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }.getOrNull()

    /** The server takes thumbnails up to 500 kB. */
    private fun jpeg(bmp: Bitmap): ByteArray? = listOf(82, 60, 35).firstNotNullOfOrNull { q ->
        ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray().takeIf { it.size <= 490_000 }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        applicationContext.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("upload", tr("Sending to family", "परिवार को भेजना"), NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(applicationContext, "upload")
            .setSmallIcon(R.drawable.ic_notify).setContentTitle(tr("Sending to family", "परिवार को भेज रहे हैं"))
            .setProgress(0, 0, true).setOngoing(true).build()
        return ForegroundInfo(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }
}
