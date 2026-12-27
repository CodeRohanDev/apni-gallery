package com.apnigallery.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import coil3.transform.Transformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Finding and telling apart faces, entirely on this phone. Models: YuNet (finds) and SFace (tells apart), from OpenCV Zoo.

/** Position in pixels; [points] are eyes, nose and mouth corners as x,y pairs. */
class Face(val score: Float, val box: RectF, val points: FloatArray)

private val STANDARD = floatArrayOf(38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f)

/** Turn, scale and shift (a, b, x, y) that best moves [points] onto the pose the model was taught with. */
fun straighten(points: FloatArray, to: FloatArray = STANDARD): FloatArray {
    val n = points.size / 2
    var px = 0f; var py = 0f; var qx = 0f; var qy = 0f
    for (i in 0 until n) { px += points[2 * i] / n; py += points[2 * i + 1] / n; qx += to[2 * i] / n; qy += to[2 * i + 1] / n }
    var d = 0f; var a = 0f; var b = 0f
    for (i in 0 until n) {
        val x = points[2 * i] - px; val y = points[2 * i + 1] - py; val u = to[2 * i] - qx; val v = to[2 * i + 1] - qy
        d += x * x + y * y; a += x * u + y * v; b += x * v - y * u
    }
    a /= d; b /= d
    return floatArrayOf(a, b, qx - a * px + b * py, qy - b * px - a * py)
}

const val SAME = 0.46f // measured on real portraits: strangers stay below 0.45 in 99.5 of 100 pairs
const val SURELY = 0.7f // enough to believe the same person is twice in one picture, as in a collage

// The same for dogs and cats, whose numbers come from another model: strangers stay below 0.36 in 99.8 of 100 dog pairs
const val SAME_PET = 0.38f
const val SURELY_PET = 0.8f

fun closeness(v: FloatArray, sum: FloatArray): Float {
    var dot = 0f; var len = 0f
    for (i in v.indices) { dot += v[i] * sum[i]; len += sum[i] * sum[i] }
    return dot / sqrt(len)
}

/** The known person most like [v], unless they are [taken], already in that photo; a collage can still show someone twice. */
fun <K> nearest(v: FloatArray, sums: Map<K, FloatArray>, taken: Set<K>, pet: Boolean = false): K? {
    var best: K? = null
    var most = if (pet) SAME_PET else SAME
    for ((k, s) in sums) {
        val like = closeness(v, s)
        if (k in taken && like < if (pet) SURELY_PET else SURELY) continue
        if (like >= most) { most = like; best = k }
    }
    return best
}

private val env by lazy { OrtEnvironment.getEnvironment() }
private fun open(context: Context, name: String, threads: Int): OrtSession = OrtSession.SessionOptions().use { o ->
    o.setIntraOpNumThreads(threads)
    env.createSession(context.assets.open("faces/$name").use { it.readBytes() }, o)
}

/** Finds dogs and cats and tells them apart. Large, so all [Eye]s share one, and only once someone has added a pet. */
private class PetModels(context: Context, threads: Int) : AutoCloseable {
    /** Small and quick: is there any chance of a pet here? Four of five photos stop at this, and it misses next to none. */
    val maybe = open(context, "maybe.onnx", threads)
    val find = open(context, "pets.onnx", threads)
    val know = open(context, "which.onnx", threads)
    override fun close() { maybe.close(); find.close(); know.close() }
}

private class Eye(context: Context, threads: Int = 2) : AutoCloseable {
    private val find = open(context, "find.onnx", threads)
    private val know = open(context, "know.onnx", threads)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val square = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
    private val small = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
    private val big = floats(3 * 640 * 640)
    private val little = floats(3 * 112 * 112)

    private fun floats(n: Int): FloatBuffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val row = FloatArray(3 * 640 * 640)
    private fun fill(b: Bitmap, out: FloatBuffer, blueFirst: Boolean) {
        val n = b.width * b.height
        val px = IntArray(n).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        for (i in 0 until n) {
            val r = (px[i] shr 16 and 255).toFloat(); val g = (px[i] shr 8 and 255).toFloat(); val u = (px[i] and 255).toFloat()
            row[i] = if (blueFirst) u else r; row[n + i] = g; row[2 * n + i] = if (blueFirst) r else u
        }
        out.clear(); out.put(row, 0, 3 * n)
        out.rewind()
    }

    fun faces(b: Bitmap): List<Face> {
        val k = 640f / max(b.width, b.height)
        square.eraseColor(Color.BLACK)
        Canvas(square).drawBitmap(b, null, RectF(0f, 0f, b.width * k, b.height * k), paint)
        fill(square, big, true)
        val found = mutableListOf<Face>()
        OnnxTensor.createTensor(env, big, longArrayOf(1, 3, 640, 640)).use { t ->
            find.run(mapOf(find.inputNames.first() to t)).use { r ->
                fun out(name: String) = (r.get(name).get() as OnnxTensor).floatBuffer
                for (step in intArrayOf(8, 16, 32)) {
                    val side = 640 / step
                    val cls = out("cls_$step"); val obj = out("obj_$step"); val box = out("bbox_$step"); val dots = out("kps_$step")
                    for (i in 0 until side * side) {
                        val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                        if (score < .8f) continue
                        val col = i % side; val row = i / side
                        val w = exp(box[4 * i + 2]) * step; val h = exp(box[4 * i + 3]) * step
                        if (w < 22) continue // too small to tell who it is
                        val x = (col + box[4 * i]) * step - w / 2; val y = (row + box[4 * i + 1]) * step - h / 2
                        found += Face(score, RectF(x / k, y / k, (x + w) / k, (y + h) / k), FloatArray(10) { p -> (dots[10 * i + p] + if (p % 2 == 0) col else row) * step / k })
                    }
                }
            }
        }
        return distinct(found, .3f)
    }
    private fun distinct(found: List<Face>, most: Float): List<Face> {
        val keep = mutableListOf<Face>()
        for (f in found.sortedByDescending { it.score }) if (keep.none { overlap(it.box, f.box) > most }) keep += f
        return keep
    }
    private fun overlap(a: RectF, b: RectF): Float {
        val both = max(0f, min(a.right, b.right) - max(a.left, b.left)) * max(0f, min(a.bottom, b.bottom) - max(a.top, b.top))
        return both / (a.width() * a.height() + b.width() * b.height() - both)
    }

    private val petSquare by lazy { Bitmap.createBitmap(416, 416, Bitmap.Config.ARGB_8888) }
    private val petSmall by lazy { Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888) }
    private val petBig by lazy { floats(3 * 416 * 416) }
    private val petLittle by lazy { floats(3 * 224 * 224) }

    /** Anything in the photo that may be a dog or cat. Easily pleased: whether it is the right one is decided by [describePet]. */
    fun pets(b: Bitmap, m: PetModels): List<Face> {
        val k = 416f / max(b.width, b.height)
        petSquare.eraseColor(Color.rgb(114, 114, 114))
        Canvas(petSquare).drawBitmap(b, null, RectF(0f, 0f, b.width * k, b.height * k), paint)
        fill(petSquare, petBig, true)
        val found = mutableListOf<Face>()
        OnnxTensor.createTensor(env, petBig, longArrayOf(1, 3, 416, 416)).use { t ->
            val any = m.maybe.run(mapOf("images" to t)).use { r ->
                val o = (r[0] as OnnxTensor).floatBuffer
                (0 until o.remaining() / 85).any { c -> o[c * 85 + 4] * PETS.maxOf { o[c * 85 + 5 + it] } >= .02f }
            }
            if (!any) return emptyList()
            m.find.run(mapOf("images" to t)).use { r ->
                val o = (r[0] as OnnxTensor).floatBuffer // for each cell: x, y, w, h, anything there, then 80 kinds of thing
                var at = 0
                for (step in intArrayOf(8, 16, 32)) for (row in 0 until 416 / step) for (col in 0 until 416 / step) {
                    val score = o[at + 4] * PETS.maxOf { o[at + 5 + it] }
                    if (score >= .15f) {
                        val x = (o[at] + col) * step; val y = (o[at + 1] + row) * step; val w = exp(o[at + 2]) * step; val h = exp(o[at + 3]) * step
                        val box = RectF(max(0f, (x - w / 2) / k), max(0f, (y - h / 2) / k), min(b.width.toFloat(), (x + w / 2) / k), min(b.height.toFloat(), (y + h / 2) / k))
                        if (max(w, h) >= 40 && box.width() > 1 && box.height() > 1) found += Face(score, box, FloatArray(0))
                    }
                    at += 85
                }
            }
        }
        return distinct(found, .5f)
    }

    /** 512 numbers of length 1; close together for the same animal. */
    fun describePet(b: Bitmap, f: Face, m: PetModels): FloatArray {
        val x = f.box.left.toInt().coerceIn(0, b.width - 1); val y = f.box.top.toInt().coerceIn(0, b.height - 1)
        val cut = Bitmap.createBitmap(b, x, y, f.box.width().toInt().coerceIn(1, b.width - x), f.box.height().toInt().coerceIn(1, b.height - y))
        val half = Bitmap.createScaledBitmap(cut, 448, 448, true) // in two steps, so fur doesn't turn to noise
        Canvas(petSmall).drawBitmap(half, null, Rect(0, 0, 224, 224), paint)
        if (half !== cut) half.recycle(); if (cut !== b) cut.recycle()
        fill(petSmall, petLittle, false)
        val n = 224 * 224
        for (i in 0 until 3 * n) petLittle.put(i, (petLittle[i] / 255 - MEAN[i / n]) / SPREAD[i / n])
        return OnnxTensor.createTensor(env, petLittle, longArrayOf(1, 3, 224, 224)).use { t ->
            m.know.run(mapOf("input" to t)).use { r -> FloatArray(512).also { (r[0] as OnnxTensor).floatBuffer.get(it) } }
        }
    }

    /** 128 numbers of length 1; close together for the same person. */
    fun describe(b: Bitmap, f: Face): FloatArray {
        val (p, q, x, y) = straighten(f.points)
        small.eraseColor(Color.BLACK)
        Canvas(small).drawBitmap(b, Matrix().apply { setValues(floatArrayOf(p, -q, x, q, p, y, 0f, 0f, 1f)) }, paint)
        fill(small, little, false)
        return OnnxTensor.createTensor(env, little, longArrayOf(1, 3, 112, 112)).use { t ->
            know.run(mapOf(know.inputNames.first() to t)).use { r ->
                val v = FloatArray(128).also { (r[0] as OnnxTensor).floatBuffer.get(it) }
                val len = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
                FloatArray(128) { v[it] / len }
            }
        }
    }
    override fun close() { find.close(); know.close() }
}
private val PETS = intArrayOf(15, 16, 18, 21, 77) // cat, dog, and what fluffy dogs get taken for: sheep, bear, teddy bear
private val MEAN = floatArrayOf(.485f, .456f, .406f)
private val SPREAD = floatArrayOf(.229f, .224f, .225f)

/** Someone found in photos. [picture] is the face the person chose for them; otherwise [cover] and [face] show one. */
class Person(val id: Long, val name: String?, val member: String?, val items: List<Item>, val cover: Item?, val face: RectF, val picture: File?, val pet: Boolean)

/** A face in a photo someone is choosing from, in pixels. */
class Found(val box: RectF, val vec: FloatArray)

object Faces {
    data class State(
        val left: Int = 0, /** How many of those are family photos. */ val family: Int = 0,
        val total: Int = 0, /** The photo just looked at. */ val last: Item? = null,
        val version: Int = 0, // goes up when people change
    )

    /** What was seen in one photo. */
    private class Look(val faces: List<Pair<Face, FloatArray>>, val pets: List<Pair<Face, FloatArray>>, val width: Int, val height: Int)
    // Half the cores: several times faster than one by one, and scrolling stays smooth
    private fun hands(context: Context): Int {
        val memory = android.app.ActivityManager.MemoryInfo().also { context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        return if (memory < 6_000_000_000) 2 else (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
    }

    val state = MutableStateFlow(State())
    private var job: Job? = null
    @Volatile private var todo: List<Item>? = null
    @Volatile private var family: List<Member> = emptyList()
    private var db: SQLiteDatabase? = null

    fun key(i: Item) = if (i.isFamily) "f:${i.id}" else "${i.id}@${i.added}"

    @Synchronized private fun db(context: Context): SQLiteDatabase = db ?: object : SQLiteOpenHelper(context.applicationContext, "faces.db", null, 2) {
        override fun onCreate(d: SQLiteDatabase) {
            d.execSQL("CREATE TABLE photos(key TEXT PRIMARY KEY, pets INTEGER NOT NULL DEFAULT 0)")
            d.execSQL("CREATE TABLE people(id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, member TEXT, hidden INTEGER NOT NULL DEFAULT 0, pet INTEGER NOT NULL DEFAULT 0)")
            d.execSQL("CREATE TABLE faces(id INTEGER PRIMARY KEY, key TEXT NOT NULL, person INTEGER NOT NULL, l REAL, t REAL, r REAL, b REAL, size REAL, vec BLOB NOT NULL)")
            d.execSQL("CREATE TABLE pictures(member TEXT PRIMARY KEY, version INTEGER NOT NULL)") // members' pictures already learnt
            d.execSQL("CREATE INDEX by_person ON faces(person)")
        }
        override fun onUpgrade(d: SQLiteDatabase, from: Int, to: Int) {
            d.execSQL("ALTER TABLE photos ADD COLUMN pets INTEGER NOT NULL DEFAULT 0") // 1: also searched for pets
            d.execSQL("ALTER TABLE people ADD COLUMN pet INTEGER NOT NULL DEFAULT 0")
        }
    }.writableDatabase.also { db = it }

    /**
     * Looks at photos not seen before: members' pictures, then family photos, then the phone's, newest first. Safe to call often.
     * ponytail: works while the app is open; a charging-only background job if first runs feel slow.
     */
    @Synchronized fun scan(context: Context, items: List<Item>, members: List<Member>) {
        todo = items; family = members
        if (job?.isActive == true) return
        job = appScope.launch(Dispatchers.IO) {
            val eyes = mutableListOf<Eye>()
            var models: PetModels? = null
            try {
                while (true) {
                    val list = todo ?: break
                    todo = null
                    val d = db(context)
                    // Pets are only looked for once someone has added one; then older photos are gone through again, for pets alone
                    val withPets = d.rawQuery("SELECT 1 FROM people WHERE pet=1 AND name IS NOT NULL LIMIT 1", null).use { it.moveToFirst() }
                    val seen = d.rawQuery("SELECT key,pets FROM photos", null).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getInt(1) == 1) } }
                    val photos = list.filter { !it.isVideo && !it.isPrivate }
                    val new = photos.filter { seen[key(it)].let { p -> p == null || withPets && !p } }.sortedWith(compareByDescending<Item> { it.isFamily }.thenByDescending { it.taken })
                    val portraits = newPictures(d)
                    if (new.isEmpty() && portraits.isEmpty()) continue
                    if (eyes.isEmpty()) eyes += Eye(context, 1)
                    val e = eyes[0]
                    for (m in portraits) try {
                        val b = Api.bytes(m.path).let { BitmapFactory.decodeByteArray(it, 0, it.size) } ?: continue
                        e.faces(b).firstOrNull()?.let { assign(context, d, m.name, m.id, e.describe(b, it), b, false) }
                        d.execSQL("INSERT OR REPLACE INTO pictures(member,version) VALUES(?,?)", arrayOf<Any>(m.id, m.photo))
                    } catch (e: java.io.IOException) { break } catch (e: ApiException) { break } // next time
                    if (withPets && models == null && new.isNotEmpty()) models = PetModels(context, 1)
                    val petModels = models.takeIf { withPets }
                    val sums = sums(d, false); val petSums = sums(d, true)
                    val ours = new.count { it.isFamily }
                    val hands = hands(context)
                    while (eyes.size < min(hands, new.size)) eyes += Eye(context, 1)
                    val free = Channel<Eye>(Channel.UNLIMITED).also { c -> eyes.forEach { c.trySend(it) } }
                    var told = 0L
                    state.update { it.copy(left = new.size, family = ours, total = photos.size, version = it.version + 1) }
                    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
                    coroutineScope {
                        val offline = java.util.concurrent.atomic.AtomicBoolean()
                        // Looked at side by side, learnt one after another in the same order
                        val looks = produce(capacity = hands) {
                            for (i in new) send(i to async(Dispatchers.Default) {
                                val eye = free.receive()
                                try {
                                    if (offline.get() && i.isFamily) return@async null
                                    val b = picture(context, i) ?: run { if (i.isFamily) offline.set(true); return@async null }
                                    Look(
                                        if (key(i) in seen) emptyList() else eye.faces(b).take(30).map { it to eye.describe(b, it) },
                                        petModels?.let { m -> eye.pets(b, m).take(10).map { it to eye.describePet(b, it, m) } }.orEmpty(), b.width, b.height,
                                    ).also { b.recycle() }
                                } finally { free.trySend(eye) }
                            })
                        }
                        var n = 0
                        for ((i, look) in looks) {
                            // Turned off, or something new came in that may be more urgent
                            if (!Prefs.faces || todo != null) { coroutineContext.cancelChildren(); break }
                            val l = look.await()
                            if (l != null) learn(d, i, l, sums, petSums, withPets) else if (!i.isFamily) seen(d, i, withPets) // family: try again next time
                            n++
                            val now = System.currentTimeMillis()
                            val people = now - told > 1500 || n == ours
                            if (people) told = now
                            state.update { it.copy(left = new.size - n, family = (ours - n).coerceAtLeast(0), last = i, version = if (people) it.version + 1 else it.version) }
                        }
                    }
                    if (!Prefs.faces) return@launch
                }
            } catch (e: CancellationException) { throw e } catch (e: Throwable) { Log.w("ApniGallery", "Face search stopped", e) }
            finally { eyes.forEach { it.close() }; models?.close(); state.update { State(version = it.version + 1) } }
        }
    }

    private fun newPictures(d: SQLiteDatabase): List<Member> {
        val known = d.rawQuery("SELECT member,version FROM pictures", null).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1)) } }
        return family.filter { it.active && it.photo > 0 && known[it.id] != it.photo }
    }

    /** Every face, or every pet, in a photo someone is choosing from. */
    suspend fun look(context: Context, b: Bitmap, pet: Boolean): List<Found> = withContext(Dispatchers.Default) {
        Eye(context).use { e ->
            if (pet) PetModels(context, 2).use { m -> e.pets(b, m).map { Found(it.box, e.describePet(b, it, m)) } }
            else e.faces(b).map { Found(it.box, e.describe(b, it)) }
        }
    }

    private fun pictures(context: Context) = File(context.filesDir, "faces").apply { mkdirs() }

    /**
     * "This is Papa": finds everyone unnamed who looks like [v] and joins them under one name.
     * The chosen face itself is kept too, so new photos are compared with it.
     */
    private fun assign(context: Context, d: SQLiteDatabase, name: String, member: String?, v: FloatArray, picture: Bitmap, pet: Boolean) {
        d.beginTransaction()
        try {
            val sums = sums(d, pet)
            val same = if (pet) SAME_PET else SAME
            class Known(val id: Long, val name: String?, val member: String?)
            val all = d.rawQuery("SELECT id,name,member FROM people WHERE pet=? AND (hidden=0 OR name IS NOT NULL)", arrayOf(if (pet) "1" else "0")).use { c -> buildList { while (c.moveToNext()) add(Known(c.getLong(0), c.getString(1), c.getString(2))) } }
            val like = all.associate { k -> k.id to (sums[k.id]?.let { closeness(v, it) } ?: 0f) }
            val who = all.find { member != null && it.member == member } ?: all.find { it.name.equals(name, true) && (member == null || it.member == null) }
                ?: all.filter { it.member == null && like[it.id]!! >= .6f }.maxByOrNull { like[it.id]!! }
            val id = who?.id ?: someone(d, pet)
            fun photos(p: Long) = d.rawQuery("SELECT key FROM faces WHERE person=?", arrayOf("$p")).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
            val mine = photos(id).toMutableSet()
            for (k in all.filter { it.id != id && it.name == null && like[it.id]!! >= same }.sortedByDescending { like[it.id] }) {
                val theirs = photos(k.id)
                if (like[k.id]!! < (if (pet) SURELY_PET else SURELY) && theirs.any { it in mine }) continue // both in one photo, so two different people
                d.execSQL("UPDATE faces SET person=? WHERE person=?", arrayOf(id, k.id)); d.execSQL("DELETE FROM people WHERE id=?", arrayOf(k.id))
                mine += theirs
            }
            // A name already written on this phone stays when a member is linked to it
            d.execSQL("UPDATE people SET name=?, member=COALESCE(?,member), hidden=0 WHERE id=?", arrayOf<Any?>(if (member != null) who?.name ?: name else name, member, id))
            if (!pet) d.delete("faces", "key=?", arrayOf("chosen:$id")) // a pet is known better from many sides, so every chosen photo stays
            d.insert("faces", null, ContentValues().apply { put("key", "chosen:$id"); put("person", id); put("vec", pack(v)); put("size", 0f) })
            File(pictures(context), "$id.jpg").outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
    }
    suspend fun add(context: Context, name: String, f: Found, picture: Bitmap, pet: Boolean) = change(context) { assign(context, it, name, null, f.vec, picture, pet) }
    private fun someone(d: SQLiteDatabase, pet: Boolean) = d.insert("people", null, ContentValues().apply { put("pet", if (pet) 1 else 0) })

    private fun seen(d: SQLiteDatabase, i: Item, pets: Boolean) = d.insertWithOnConflict("photos", null, ContentValues().apply { put("key", key(i)); put("pets", if (pets) 1 else 0) }, SQLiteDatabase.CONFLICT_REPLACE)

    private fun learn(d: SQLiteDatabase, i: Item, b: Look, people: MutableMap<Long, FloatArray>, pets: MutableMap<Long, FloatArray>, withPets: Boolean) {
        d.beginTransaction()
        try {
            seen(d, i, withPets)
            val taken = mutableSetOf<Long>()
            for ((sums, found) in listOf(people to b.faces, pets to b.pets)) for ((f, v) in found) {
                val pet = sums === pets
                val who = nearest(v, sums, taken, pet) ?: someone(d, pet)
                taken += who
                sums[who] = sums[who]?.let { s -> FloatArray(v.size) { s[it] + v[it] } } ?: v
                d.insert("faces", null, ContentValues().apply {
                    put("key", key(i)); put("person", who); put("vec", pack(v)); put("size", f.box.width())
                    put("l", f.box.left / b.width); put("t", f.box.top / b.height); put("r", f.box.right / b.width); put("b", f.box.bottom / b.height)
                })
            }
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
    }

    private suspend fun picture(context: Context, i: Item): Bitmap? = if (i.isFamily) {
        (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(i.thumb).size(Size.ORIGINAL).allowHardware(false).build()) as? SuccessResult)
            ?.image?.toBitmap()?.let { it.copy(Bitmap.Config.ARGB_8888, false) } // the loader keeps its own
    } else runCatching {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, i.uri)) { d, info, _ ->
            val k = min(1f, 1280f / max(info.size.width, info.size.height))
            d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1)); d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }.getOrNull()

    private fun pack(v: FloatArray) = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach(::putFloat) }.array()
    private fun unpack(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { f -> FloatArray(f.remaining()) { f[it] } }
    private fun sums(d: SQLiteDatabase, pet: Boolean): MutableMap<Long, FloatArray> = d.rawQuery("SELECT f.person, f.vec FROM faces f JOIN people p ON p.id=f.person WHERE p.pet=?", arrayOf(if (pet) "1" else "0")).use { c ->
        val out = mutableMapOf<Long, FloatArray>()
        while (c.moveToNext()) { val v = unpack(c.getBlob(1)); val s = out.getOrPut(c.getLong(0)) { FloatArray(v.size) }; for (i in v.indices) s[i] += v[i] }
        out
    }

    /** Named people first, then whoever is in most of [items]. Faces seen only once stay out of the way. */
    suspend fun people(context: Context, items: List<Item>, strangers: Boolean = true): List<Person> = withContext(Dispatchers.IO) {
        val by = items.associateBy(::key)
        class Seen(val name: String?, val member: String?, val pet: Boolean) { val items = LinkedHashSet<Item>(); var cover: Item? = null; var face = RectF(); var size = 0f }
        val all = linkedMapOf<Long, Seen>()
        db(context).rawQuery("SELECT id,name,member,pet FROM people WHERE hidden=0 AND name IS NOT NULL", null).use { c -> while (c.moveToNext()) all[c.getLong(0)] = Seen(c.getString(1), c.getString(2), c.getInt(3) == 1) }
        db(context).rawQuery("SELECT f.person,p.member,f.key,f.l,f.t,f.r,f.b,f.size,p.pet FROM faces f JOIN people p ON p.id=f.person WHERE p.hidden=0", null).use { c ->
            while (c.moveToNext()) {
                val i = by[c.getString(2)] ?: continue
                val f = all.getOrPut(c.getLong(0)) { Seen(null, null, c.getInt(8) == 1) }
                f.items += i
                if (c.getFloat(7) > f.size) { f.size = c.getFloat(7); f.cover = i; f.face = RectF(c.getFloat(3), c.getFloat(4), c.getFloat(5), c.getFloat(6)) }
            }
        }
        val chosen = pictures(context)
        all.filter { (id, f) -> if (f.name != null) f.items.isNotEmpty() || File(chosen, "$id.jpg").exists() else strangers && !f.pet && f.items.size > 1 }
            .map { (id, f) -> Person(id, f.name, f.member, f.items.sortedByDescending { it.taken }, f.cover, f.face, File(chosen, "$id.jpg").takeIf { it.exists() }, f.pet) }
            .sortedWith(compareBy<Person> { it.name == null }.thenByDescending { it.items.size })
    }

    suspend fun photosOf(context: Context, name: String, items: List<Item>): List<Item> {
        if (!Prefs.faces) return emptyList()
        return people(context, items).filter { it.name.equals(name, true) }.flatMap { it.items }.distinct()
    }

    suspend fun photosOf(context: Context, member: Member, items: List<Item>): List<Item> = if (!Prefs.faces) emptyList() else people(context, items, false).find { it.member == member.id }?.items.orEmpty()

    /** Photo -> names in it, for search. */
    suspend fun names(context: Context): Map<String, String> = if (!Prefs.faces) emptyMap() else withContext(Dispatchers.IO) {
        val out = mutableMapOf<String, String>()
        db(context).rawQuery("SELECT f.key,p.name FROM faces f JOIN people p ON p.id=f.person WHERE p.name IS NOT NULL", null).use { c -> while (c.moveToNext()) out.merge(c.getString(0), c.getString(1)) { a, b -> "$a $b" } }
        out
    }

    /** The scan holds what it has learnt in memory, so it is stopped around every correction. */
    private suspend fun change(context: Context, block: (SQLiteDatabase) -> Unit) = withContext(Dispatchers.IO) {
        val was = job; was?.cancel(); was?.join()
        val d = db(context)
        d.beginTransaction(); try { block(d); d.setTransactionSuccessful() } finally { d.endTransaction() }
        state.update { it.copy(version = it.version + 1) }
    }
    /** Giving someone a name that is already used joins the two. */
    suspend fun name(context: Context, id: Long, name: String) = change(context) { d ->
        val same = d.rawQuery("SELECT id FROM people WHERE name=? COLLATE NOCASE AND id<>? AND pet=(SELECT pet FROM people WHERE id=?)", arrayOf(name, "$id", "$id")).use { if (it.moveToFirst()) it.getLong(0) else null }
        if (same != null) { d.execSQL("UPDATE faces SET person=? WHERE person=?", arrayOf(same, id)); d.execSQL("UPDATE people SET member=COALESCE(member,(SELECT member FROM people WHERE id=?)) WHERE id=?", arrayOf(id, same)); d.execSQL("DELETE FROM people WHERE id=?", arrayOf(id)); d.execSQL("UPDATE people SET hidden=0 WHERE id=?", arrayOf(same)) }
        else d.execSQL("UPDATE people SET name=? WHERE id=?", arrayOf<Any>(name, id))
    }
    suspend fun hide(context: Context, id: Long) = change(context) { it.execSQL("UPDATE people SET hidden=1 WHERE id=?", arrayOf(id)) }
    /** These photos show someone else: move their faces to the next most likely person, or a new one. */
    suspend fun notThem(context: Context, id: Long, items: List<Item>) = change(context) { d ->
        val pet = d.rawQuery("SELECT pet FROM people WHERE id=?", arrayOf("$id")).use { it.moveToFirst() && it.getInt(0) == 1 }
        for (i in items) {
            val wrong = d.rawQuery("SELECT id,vec FROM faces WHERE person=? AND key=?", arrayOf("$id", key(i))).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to unpack(c.getBlob(1))) } }
            val there = d.rawQuery("SELECT person FROM faces WHERE key=?", arrayOf(key(i))).use { c -> buildSet { while (c.moveToNext()) add(c.getLong(0)) } }
            for ((face, v) in wrong) {
                val who = nearest(v, sums(d, pet) - id, there, pet) ?: someone(d, pet)
                d.execSQL("UPDATE faces SET person=? WHERE id=?", arrayOf(who, face))
            }
        }
    }
    suspend fun erase(context: Context) = change(context) { d -> listOf("faces", "people", "photos", "pictures").forEach { d.delete(it, null, null) }; pictures(context).listFiles()?.forEach { it.delete() } }
    /** Signed out: what was learnt from family photos goes too. */
    fun forgetFamily(context: Context) {
        if (!context.getDatabasePath("faces.db").exists()) return
        appScope.launch { change(context) { d -> d.delete("faces", "key LIKE 'f:%'", null); d.delete("photos", "key LIKE 'f:%'", null); d.delete("pictures", null, null); d.execSQL("UPDATE people SET member=NULL") } }
    }
}

/** Cuts a photo down to one face, with some room around it. */
class FaceCrop(private val face: RectF) : Transformation() {
    override val cacheKey = "face:$face"
    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width; val h = input.height
        val side = (max(face.width() * w, face.height() * h) * 1.5f).coerceAtMost(min(w, h).toFloat()).coerceAtLeast(1f)
        val x = (face.centerX() * w - side / 2).coerceIn(0f, w - side); val y = (face.centerY() * h - side / 2).coerceIn(0f, h - side)
        val out = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(input, Rect(x.toInt(), y.toInt(), (x + side).toInt(), (y + side).toInt()), Rect(0, 0, 240, 240), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
