package com.apnigallery.app

import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import com.google.firebase.messaging.RemoteMessage
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.FirebaseMessaging
import android.util.Log
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// ---------- On this day ----------

/** Years ago -> what was taken on this date then, most recent year first. */
fun memories(items: List<Item>, today: LocalDate = LocalDate.now()): List<Pair<Int, List<Item>>> = items
    .filter { val d = day(it.taken); d.monthValue == today.monthValue && d.dayOfMonth == today.dayOfMonth && d.year < today.year }
    .groupBy { today.year - day(it.taken).year }.toSortedMap().map { it.key to it.value }

// ---------- Search ----------

private val words = listOf(Locale.ENGLISH, Locale.forLanguageTag("hi-IN")).map { DateTimeFormatter.ofPattern("d MMMM MMM yyyy EEEE", it) }

/** Everything a photo can be found by, in both languages. */
fun searchText(item: Item, extra: String?): String {
    val d = day(item.taken)
    return (listOf(item.name, item.albumName.orEmpty(), extra.orEmpty(), if (item.isVideo) "video वीडियो" else "photo फ़ोटो", if (item.favourite) "favorite पसंदीदा" else "") + words.map { d.format(it) })
        .joinToString(" ").lowercase()
}
/** Every word must match the start of some word, so "dec 2025 goa" narrows down. */
fun matches(text: String, query: String): Boolean = query.lowercase().split(' ', ',').filter { it.isNotBlank() }.all { q -> text.startsWith(q) || text.contains(" $q") || q.length > 3 && text.contains(q) }

// ---------- Cleaning up ----------

/** Groups of byte-for-byte identical files, oldest first in each group. */
suspend fun duplicates(context: Context, items: List<Item>, progress: (Float) -> Unit): List<List<Item>> = withContext(Dispatchers.IO) {
    val maybe = items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 } // equal files have equal sizes
    val total = maybe.sumOf { g -> g.sumOf { it.size } }.coerceAtLeast(1)
    var read = 0L
    val buf = ByteArray(1 shl 20)
    maybe.flatMap { group ->
        group.groupBy { item ->
            val sha = MessageDigest.getInstance("SHA-256")
            val ok = runCatching {
                context.contentResolver.openInputStream(item.uri)!!.use { s ->
                    while (true) { ensureActive(); val n = s.read(buf); if (n < 0) break; sha.update(buf, 0, n); read += n; progress(read.toFloat() / total) }
                }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.isSuccess
            if (ok) sha.digest().joinToString("") { "%02x".format(it) } else "unreadable:${item.id}"
        }.values.filter { it.size > 1 }.map { g -> g.sortedBy { it.added } }
    }.sortedByDescending { g -> g[0].size * (g.size - 1) }
}

// ---------- Private folder ----------

/** Photos moved out of the phone's gallery into storage only this app can read. Gone if the app is uninstalled. */
object Vault {
    private fun dir(context: Context) = File(context.filesDir, "private").apply { mkdirs() }

    // The file name carries what we need to show and restore it: taken_mime_w_h_duration_name
    fun nameFor(i: Item) = listOf(i.taken, i.mime.replace('/', '~').replace("_", "-"), i.width, i.height, i.duration, i.name.replace('/', '-').takeLast(45)).joinToString("_")
    fun parse(f: File): Item? {
        val p = f.name.substringAfter('.').split('_', limit = 6)
        if (p.size < 6) return null
        return Item("private:${f.name}", Uri.fromFile(f), f, p[5], p[1].replace('~', '/'), f.length(), p[2].toIntOrNull() ?: 0, p[3].toIntOrNull() ?: 0, p[4].toLongOrNull() ?: 0, p[0].toLongOrNull() ?: 0, null, tr("Private", "निजी"))
    }

    suspend fun list(context: Context): List<Item> = withContext(Dispatchers.IO) {
        dir(context).listFiles().orEmpty().filter { !it.name.endsWith(".part") }.mapNotNull(::parse).sortedByDescending { it.taken }
    }

    /** Copies only. The caller deletes the originals after Android confirms, or calls [forget]. */
    suspend fun copyIn(context: Context, items: List<Item>): List<Pair<Item, File>> = withContext(Dispatchers.IO) {
        val done = mutableListOf<Pair<Item, File>>()
        try {
            for (i in items) {
                val id = UUID.randomUUID().toString()
                val part = File(dir(context), "$id.part")
                try {
                    // The unredacted original when allowed, so the photo keeps its location
                    val from = if (context.checkSelfPermission(android.Manifest.permission.ACCESS_MEDIA_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED) MediaStore.setRequireOriginal(i.uri) else i.uri
                    (context.contentResolver.openInputStream(from) ?: throw IOException("open")).use { s ->
                        part.outputStream().use { o -> s.copyTo(o, 1 shl 20); o.fd.sync() }
                    }
                    if (i.size > 0 && part.length() != i.size) throw IOException("Copy is incomplete")
                    val file = File(dir(context), "$id.${nameFor(i)}")
                    if (!part.renameTo(file)) throw IOException("rename")
                    done += i to file
                } finally { part.delete() }
            }
        } catch (e: Throwable) { done.forEach { it.second.delete() }; throw e }
        done
    }

    fun forget(items: List<Item>) = items.filter { it.isPrivate }.forEach { File(it.uri.path!!).delete() }

    /** Back into the phone's gallery; the private copy goes only once the new one is complete. */
    suspend fun restore(context: Context, items: List<Item>) = withContext(Dispatchers.IO) {
        for (i in items) {
            val file = File(i.uri.path!!)
            publish(context, i.name, i.mime, i.taken) { out -> file.inputStream().use { it.copyTo(out, 1 shl 20) } }
            file.delete()
        }
    }
}

/** Adds a new file to the phone's gallery, in the Apni Gallery folder; half-written files never show up. */
fun publish(context: Context, name: String, mime: String, taken: Long, write: (java.io.OutputStream) -> Unit): Uri {
    val r = context.contentResolver
    val video = mime.startsWith("video/")
    val uri = r.insert(
        if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        ContentValues().apply {
            put(MediaColumns.DISPLAY_NAME, name); put(MediaColumns.MIME_TYPE, mime); put(MediaColumns.DATE_TAKEN, taken)
            put(MediaColumns.RELATIVE_PATH, "${if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES}/Apni Gallery"); put(MediaColumns.IS_PENDING, 1)
        },
    ) ?: throw IOException("insert")
    try {
        (r.openOutputStream(uri) ?: throw IOException("open")).use(write)
        r.update(uri, ContentValues().apply { put(MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Throwable) { r.delete(uri, null, null); throw e }
    return uri
}

// ---------- Places ----------

/** Where photos were taken, read from the photos themselves and remembered on this phone only. */
object Places {
    data class Spot(val lat: Double, val lon: Double, val name: String?)
    private val lock = Mutex()
    private var known: MutableMap<String, JSONArray>? = null // "id@added" -> [lat, lon] or []
    private var names: MutableMap<String, String> = mutableMapOf() // "lat,lon,language" rounded -> town

    private fun file(context: Context) = File(context.filesDir, "places.json")
    private fun load(context: Context): MutableMap<String, JSONArray> = known ?: run {
        val o = runCatching { JSONObject(file(context).readText()) }.getOrDefault(JSONObject())
        val p = o.optJSONObject("photos") ?: JSONObject()
        val n = o.optJSONObject("names") ?: JSONObject()
        names = n.keys().asSequence().associateWith { n.getString(it) }.toMutableMap()
        p.keys().asSequence().associateWith { p.getJSONArray(it) }.toMutableMap().also { known = it }
    }
    private fun save(context: Context) {
        val tmp = File(context.filesDir, "places.tmp")
        tmp.writeText(JSONObject().put("photos", JSONObject(known!! as Map<*, *>)).put("names", JSONObject(names as Map<*, *>)).toString())
        tmp.renameTo(file(context))
    }
    private fun key(i: Item) = "${i.id}@${i.added}"
    private fun cell(lat: Double, lon: Double) = "${(lat * 10).roundToInt() / 10.0},${(lon * 10).roundToInt() / 10.0},${if (Prefs.hindi) "hi" else "en"}"

    /** ponytail: photos only; videos keep their place in a slower-to-read spot, add if missed. */
    suspend fun find(context: Context, items: List<Item>, progress: (Float) -> Unit): Map<String, Spot> = withContext(Dispatchers.IO) {
        lock.withLock {
            val k = load(context)
            val photos = items.filter { !it.isVideo && !it.isFamily && !it.isPrivate }
            val new = photos.filter { key(it) !in k }
            new.forEachIndexed { n, i ->
                ensureActive()
                k[key(i)] = runCatching {
                    context.contentResolver.openInputStream(MediaStore.setRequireOriginal(i.uri))!!.use { s ->
                        val at = FloatArray(2)
                        if (ExifInterface(s).getLatLong(at) && (at[0] != 0f || at[1] != 0f)) JSONArray(listOf(at[0].toDouble(), at[1].toDouble())) else JSONArray()
                    }
                }.getOrDefault(JSONArray())
                if (n % 20 == 0) progress(n.toFloat() / new.size)
                if (n % 500 == 499) save(context)
            }
            if (new.isNotEmpty()) save(context)
            known(photos)
        }
    }

    private fun known(items: List<Item>): Map<String, Spot> = buildMap {
        val k = known ?: return@buildMap
        for (i in items) k[key(i)]?.takeIf { it.length() == 2 }?.let { val a = it.getDouble(0); val b = it.getDouble(1); put(i.id, Spot(a, b, names[cell(a, b)])) }
    }
    suspend fun cached(context: Context, items: List<Item>): Map<String, Spot> = withContext(Dispatchers.IO) { lock.withLock { load(context); known(items) } }

    /** Town names for search. Uses the phone's own address lookup; one question per ~10 km square. */
    @Suppress("DEPRECATION")
    suspend fun name(context: Context, items: List<Item>): Map<String, Spot> = withContext(Dispatchers.IO) {
        lock.withLock {
            load(context)
            if (Geocoder.isPresent()) {
                val geo = Geocoder(context, Prefs.locale)
                val todo = known(items).values.map { it to cell(it.lat, it.lon) }.distinctBy { it.second }.filter { it.second !in names }.take(60)
                for ((spot, c) in todo) {
                    ensureActive()
                    val a = runCatching { geo.getFromLocation(spot.lat, spot.lon, 1) }.getOrNull() ?: break // offline: try next time
                    names[c] = a.firstOrNull()?.let { listOfNotNull(it.locality, it.subAdminArea, it.adminArea, it.countryName).distinct().joinToString(", ") }.orEmpty()
                }
                if (todo.isNotEmpty()) save(context)
            }
            known(items)
        }
    }
}

// ---------- Automatic sending ----------

object AutoSend {
    /** Queues photos that arrived in a chosen folder since it was switched on (or last checked). */
    suspend fun run(context: Context) {
        val folders = Prefs.auto
        if (folders.isEmpty() || !Api.signedIn.value) return
        val all = Local.load(context)
        val skip = Uploads.queued() + Uploads.state.value.sent
        val new = all.filter { i -> folders[i.albumId]?.let { i.added > it } == true }
        // Move the marks first: a photo is offered once, even if the person later removes it from the queue
        new.groupBy { it.albumId!! }.forEach { (f, g) -> if (f in Prefs.auto) Prefs.setAuto(f, g.maxOf { it.added }) }
        new.filter { it.uri.toString() !in skip }.takeIf { it.isNotEmpty() }?.let { Uploads.add(context, it, null, Prefs.autoWifi) }
    }

    /** Asks Android to wake us when a new photo appears, even with the app closed. */
    fun watch(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val wm = WorkManager.getInstance(context)
        if (Prefs.auto.isEmpty()) { wm.cancelUniqueWork("auto"); return }
        wm.enqueueUniqueWork(
            "auto", policy,
            OneTimeWorkRequestBuilder<AutoSendWorker>().setConstraints(
                Constraints.Builder().addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true).addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                    .setTriggerContentUpdateDelay(10, TimeUnit.SECONDS).setTriggerContentMaxDelay(2, TimeUnit.MINUTES).build(),
            ).build(),
        )
    }
}

class AutoSendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { AutoSend.run(applicationContext) }
        AutoSend.watch(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE) // triggers fire once
        return Result.success()
    }
}

// ---------- Family news ----------

/** Firebase only wakes the app; what happened comes from our own server. */
object News {
    private val one = Mutex() // two wake-ups at once must not show the same news twice

    /** Tells the server how to reach this phone. Runs on every start and sign-in, so a lost request heals itself. */
    suspend fun register() {
        Prefs.push?.let { id -> try { Api.call("PUT", "/push", JSONObject().put("id", id)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("ApniGallery", "Push not registered", e) } }
        val google = try { FirebaseMessaging.getInstance() } catch (_: IllegalStateException) { return } // built without firebase.xml: no instant news
        google.register() // answers in PushService.onRegistered
            .addOnCompleteListener { Log.i("ApniGallery", "Push sign-up ok=${it.isSuccessful}", it.exception) }
    }

    suspend fun check(context: Context) = one.withLock { look(context) }

    private suspend fun look(context: Context) {
        if (!Api.signedIn.value) return
        val since = Prefs.newsSince
        if (since == 0L) { Prefs.newsSince = System.currentTimeMillis(); return } // just joined: no flood of old news
        val o = Api.call("GET", "/news?since=$since")
        val lines = mutableListOf<Triple<Int, String, String?>>() // id, text, photo
        val uploads = o.getJSONArray("uploads").objects()
        val comments = o.getJSONArray("comments").objects()
        val likes = o.getJSONArray("likes").objects()
        if (Prefs.notify && uploads.size + comments.size + likes.size > 0) {
            val f = Api.family()
            for (u in uploads) { val n = u.getInt("n"); val w = f.nameOf(u.getString("member_id")); lines += Triple(w.hashCode(), tr("$w sent $n new ${if (n == 1) "photo or video" else "photos and videos"}", "$w ने $n नई फ़ोटो/वीडियो भेजीं"), null) }
            for (c in comments.reversed()) { val w = f.nameOf(c.getString("member_id")); lines += Triple(c.toString().hashCode(), if (c.isNull("voice")) "$w: ${c.getString("text")}" else tr("$w sent a voice comment", "$w ने बोलकर टिप्पणी भेजी"), c.getString("media_id")) }
            for (l in likes) {
                val n = l.getInt("n"); val w = f.nameOf(l.getString("member_id"))
                lines += Triple(("like" + l.getString("media_id")).hashCode(), if (n == 1) tr("$w liked your photo", "$w को आपकी फ़ोटो पसंद आई") else tr("$n people liked your photo", "$n लोगों को आपकी फ़ोटो पसंद आई"), l.getString("media_id"))
            }
        }
        Prefs.newsSince = o.getLong("now") // server clock, so nothing is missed or repeated
        val today = LocalDate.now()
        if (Prefs.notify && Prefs.daySeen != today.toString() && java.time.LocalTime.now().hour >= 7) {
            Api.family().days.filter { it.isOn(today) }.forEach { lines += Triple(it.id.hashCode(), it.greeting(today), null) }
            Prefs.daySeen = today.toString()
            val month = java.time.YearMonth.from(today).minusMonths(1)
            if (today.dayOfMonth <= 3 && Prefs.monthSeen != month.toString()) {
                var all = emptyList<Item>()
                Api.media(trash = false) { items, _ -> all = items }
                if (months(all).any { it.first == month }) lines += Triple(month.hashCode(), tr("Your ${month.label()} video is ready", "${month.label()} का वीडियो तैयार है"), null)
                Prefs.monthSeen = month.toString()
            }
        }
        if (uploads.isNotEmpty()) PhotoWidget.refresh(context)
        if (lines.isEmpty()) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("news", tr("Family news", "परिवार की ख़बर"), NotificationManager.IMPORTANCE_DEFAULT))
        for ((id, text, photo) in lines) {
            val open = Intent(context, MainActivity::class.java).setAction("news:$id").putExtra("photo", photo).putExtra("family", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            nm.notify(
                "news", id,
                NotificationCompat.Builder(context, "news").setSmallIcon(R.drawable.ic_notify).setColor(0xFF2D46F5.toInt()).setContentTitle("Apni Gallery").setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build(),
            )
        }
    }
}

class PushService : FirebaseMessagingService() {
    override fun onRegistered(id: String) {
        if (Prefs.push == id) return
        Prefs.push = id
        if (Api.signedIn.value) appScope.launch { News.register() }
    }
    // Android gives this about 20 seconds
    override fun onMessageReceived(message: RemoteMessage) = runBlocking {
        try { withTimeout(18_000) { News.check(applicationContext) } } catch (e: Exception) { Log.w("ApniGallery", "News not loaded", e) }
        Unit
    }
}
