package com.apnigallery.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.min

const val MAX_BOOK = 200
private const val TALL = 297f / 210f // A4
private const val EDGE = .07f // of the width; printers can't reach the edge
private const val FOOT = .09f
private const val SPACE = .018f

/** One photo on a page, in widths of the page. */
class Print(val index: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * Lays photos with these [aspects] (width by height) on A4 pages, in order and never cropped.
 * Each page takes the next one to five in the rows that fill it best, leaning towards three.
 */
fun leaves(aspects: List<Float>): List<List<Print>> {
    val wide = 1 - 2 * EDGE; val high = TALL - EDGE - FOOT
    fun rows(n: Int): List<List<Int>> = if (n == 0) listOf(emptyList()) else (1..min(3, n)).flatMap { a -> rows(n - a).map { listOf(a) + it } }
    val out = mutableListOf<List<Print>>()
    var at = 0
    while (at < aspects.size) {
        var best: List<Print> = emptyList(); var most = -9f
        for (n in 1..min(5, aspects.size - at)) for (split in rows(n)) {
            var k = at
            val lines = split.map { c -> (k until k + c).toList().also { k += c } }
            val heights = lines.map { l -> (wide - SPACE * (l.size - 1)) / l.sumOf { aspects[it].toDouble() }.toFloat() }
            val gaps = SPACE * (lines.size - 1)
            val s = min(1f, (high - gaps) / heights.sum()) // too tall: everything a little smaller
            val filled = heights.indices.sumOf { i -> (heights[i] * s * (lines[i].sumOf { aspects[it].toDouble() } * heights[i] * s)) }.toFloat() / (wide * high)
            val leftAlone = if (aspects.size - at - n == 1) .15f else 0f // a last page with one small photo looks forgotten
            val score = filled - .05f * abs(n - 3) - leftAlone - (out.lastOrNull()?.size?.let { if (it == n) .04f else 0f } ?: 0f)
            if (score > most) {
                most = score
                var y = EDGE + (high - gaps - heights.sum() * s) / 2
                best = lines.flatMapIndexed { i, l ->
                    val h = heights[i] * s
                    var x = (1 - l.sumOf { (aspects[it] * h).toDouble() }.toFloat() - SPACE * (l.size - 1)) / 2
                    l.map { p -> Print(p, x, y, x + aspects[p] * h, y + h).also { x = it.right + SPACE } }.also { y += h + SPACE }
                }
            }
        }
        out += best; at += best.size
    }
    return out
}

/** The smallest PDF that can hold pictures: every page is one JPEG. Android's own would store them uncompressed, ten times the size. */
class PictureBook(private val out: OutputStream) {
    private var size = 0L
    private val places = mutableListOf<Long>()
    private val pages = mutableListOf<Int>()
    private fun put(b: ByteArray) { out.write(b); size += b.size }
    private fun put(s: String) = put(s.toByteArray(Charsets.ISO_8859_1))
    private fun thing(n: Int, body: () -> Unit) { while (places.size < n) places += 0L; places[n - 1] = size; put("$n 0 obj\n"); body(); put("\nendobj\n") }
    init { put("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n") }
    fun page(jpeg: ByteArray, w: Int, h: Int) {
        val n = 3 + pages.size * 3
        val draw = "q 595 0 0 842 0 0 cm /P Do Q"
        thing(n) { put("<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Contents ${n + 1} 0 R/Resources<</XObject<</P ${n + 2} 0 R>>>>>>") }
        thing(n + 1) { put("<</Length ${draw.length}>>stream\n$draw\nendstream") }
        thing(n + 2) { put("<</Type/XObject/Subtype/Image/Width $w/Height $h/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length ${jpeg.size}>>stream\n"); put(jpeg); put("\nendstream") }
        pages += n
    }
    fun finish() {
        thing(1) { put("<</Type/Catalog/Pages 2 0 R>>") }
        thing(2) { put("<</Type/Pages/Count ${pages.size}/Kids[${pages.joinToString(" ") { "$it 0 R" }}]>>") }
        val start = size
        put("xref\n0 ${places.size + 1}\n0000000000 65535 f \n" + places.joinToString("") { "%010d 00000 n \n".format(java.util.Locale.ROOT, it) })
        put("trailer<</Size ${places.size + 1}/Root 1 0 R>>\nstartxref\n$start\n%%EOF\n")
    }
}

/** Draws pages the same way for the screen and for print. */
private class Book(private val context: Context, val title: String, val items: List<Item>, val pages: List<List<Print>>, val front: Int) {
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private fun range(l: List<Item>): String { val a = format(l.minOf { it.taken }, "d MMMM yyyy"); val b = format(l.maxOf { it.taken }, "d MMMM yyyy"); return if (a == b) a else "$a – $b" }
    private fun write(c: Canvas, text: String, size: Float, weight: Int, color: Int, x: Float, bottom: Float, width: Float, right: Boolean = false) {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fontFor(context, text); fontVariationSettings = "'wght' $weight"; textSize = size; this.color = color }
        val l = StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt().coerceAtLeast(1)).setAlignment(if (right) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL).setMaxLines(4).build()
        c.save(); c.translate(x, bottom - l.height); l.draw(c); c.restore()
    }
    fun drawFront(c: Canvas, w: Float, photo: Bitmap?) {
        val h = w * TALL
        c.drawColor(0xFF0D1030.toInt())
        photo?.let { cover(c, it, RectF(0f, 0f, w, h)) }
        c.drawRect(0f, h * .45f, w, h, Paint().apply { shader = LinearGradient(0f, h * .45f, 0f, h, 0, 0xEB0D1030.toInt(), Shader.TileMode.CLAMP) })
        write(c, range(items), w * .036f, 500, 0xE6FFFFFF.toInt(), w * EDGE, h - w * EDGE, w * (1 - 2 * EDGE))
        write(c, title, w * .115f, 700, android.graphics.Color.WHITE, w * EDGE, h - w * (EDGE + .065f), w * (1 - 2 * EDGE))
    }
    fun drawPage(c: Canvas, w: Float, page: List<Print>, number: Int, photo: (Int) -> Bitmap?) {
        c.drawColor(android.graphics.Color.WHITE)
        for (p in page) photo(p.index)?.let { cover(c, it, RectF(p.left * w, p.top * w, p.right * w, p.bottom * w), paint = smooth) }
        write(c, range(page.map { items[it.index] }), w * .021f, 500, 0xFF585D80.toInt(), w * EDGE, w * (TALL - .035f), w * .7f)
        write(c, "$number", w * .021f, 500, 0xFF585D80.toInt(), w * .8f, w * (TALL - .035f), w * (.2f - EDGE), right = true)
    }
}

@Composable
fun BookScreen(vm: GalleryVM, share: (Uri, String) -> Unit, onBack: () -> Unit) {
    val (name, all) = remember { vm.showing } ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chosen = remember { all.filter { !it.isVideo }.sortedBy { it.taken }.take(MAX_BOOK) }
    var small by remember { mutableStateOf<Map<String, Bitmap>?>(null) }
    var loaded by remember { mutableIntStateOf(0) }
    var title by remember { mutableStateOf(name) }
    var job by remember { mutableStateOf<Job?>(null) }
    var done by remember { mutableIntStateOf(0) }
    var made by remember { mutableStateOf<Uri?>(null) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val got = mutableMapOf<String, Bitmap>()
        for (i in chosen) {
            // The small copy also tells the true shape; the numbers a camera writes are sometimes sideways
            (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(i.thumb).size(360).allowHardware(false).build()) as? SuccessResult)?.let { got[i.id] = it.image.toBitmap() }
            loaded++
        }
        small = got
    }
    val book = remember(small, title) {
        val s = small ?: return@remember null
        val items = chosen.filter { it.id in s }
        if (items.isEmpty()) return@remember null
        val aspects = items.map { s[it.id]!!.let { b -> (b.width.toFloat() / b.height).coerceIn(.4f, 3f) } }
        val front = items.indices.maxBy { i -> items[i].likes * 2 + if (aspects[i] < 1f) 1 else 0 }
        Book(context, title.trim().ifEmpty { tr("Our family", "हमारा परिवार") }, items, leaves(aspects), front)
    }
    val leave = { if (job != null) leaving = true else onBack() }
    BackHandler(onBack = leave)
    val view = LocalView.current
    DisposableEffect(job != null) { view.keepScreenOn = job != null; onDispose { view.keepScreenOn = false } }

    fun save(b: Book) {
        done = 0
        job = scope.launch {
            try {
                made = withContext(Dispatchers.IO) {
                    download(context, b.title.replace(Regex("[/\\\\:*?\"<>|]"), "_") + ".pdf", "application/pdf") { out ->
                        val w = 2067; val h = (w * TALL).toInt() // 250 dots per inch
                        val paper = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        val c = Canvas(paper); val pdf = PictureBook(out)
                        fun put() { pdf.page(ByteArrayOutputStream().also { paper.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray(), w, h); done++ }
                        // A page with a missing photo would be found only after printing, so stop instead
                        suspend fun full(i: Int, side: Int) = picture(context, b.items[i], side) ?: throw IOException("photo")
                        full(b.front, 2923).let { b.drawFront(c, w.toFloat(), it); it.recycle() }; put()
                        b.pages.forEachIndexed { n, page ->
                            val photos = page.associate { it.index to full(it.index, (maxOf(it.right - it.left, it.bottom - it.top) * w).toInt()) }
                            b.drawPage(c, w.toFloat(), page, n + 1) { photos[it] }; photos.values.forEach { it.recycle() }; put()
                        }
                        pdf.finish(); paper.recycle()
                    }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("ApniGallery", "Book not made", e)
                vm.say(tr("The book could not be finished. Check the internet and free space, then try again.", "किताब पूरी नहीं बनी। इंटरनेट और ख़ाली जगह देखकर फिर कोशिश करें।"))
            } finally { job = null }
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 130.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.layoutOut(18)) {
                    Header(tr("Photo book", "फ़ोटो किताब"), book?.let { tr("${it.pages.size + 1} pages, ${it.items.size} photos, A4", "${it.pages.size + 1} पेज, ${it.items.size} फ़ोटो, A4") }, leave)
                    Field(title, { if (job == null) title = it.take(60) }, tr("Title on the cover", "कवर पर शीर्षक"), Modifier.padding(horizontal = 18.dp), keyboard = KeyboardOptions(KeyboardCapitalization.Sentences))
                    if (all.count { !it.isVideo } > MAX_BOOK) Text(tr("The first $MAX_BOOK photos are used.", "पहली $MAX_BOOK फ़ोटो ली गई हैं।"), Modifier.padding(18.dp, 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (small == null) item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.fillMaxWidth().padding(60.dp), Alignment.Center) { CircularProgressIndicator({ if (chosen.isEmpty()) 0f else loaded.toFloat() / chosen.size }) } }
            else if (book == null) item(span = { GridItemSpan(maxLineSpan) }) { Empty(tr("No photos to print", "छापने के लिए फ़ोटो नहीं"), tr("Choose an album with photos. If you are offline, try again with internet.", "फ़ोटो वाला एल्बम चुनें। इंटरनेट बंद हो तो चालू करके फिर कोशिश करें।"), 4) }
            else {
                item { Leaf(tr("Cover", "कवर")) { c, w -> book.drawFront(c, w, small!![book.items[book.front].id]) } }
                items(book.pages.size) { n -> Leaf(tr("Page ${n + 1}", "पेज ${n + 1}")) { c, w -> book.drawPage(c, w, book.pages[n], n + 1) { small!![book.items[it].id] } } }
            }
        }
        if (book != null) BigButton(
            if (job != null) tr("Page $done of ${book.pages.size + 1}", "पेज $done / ${book.pages.size + 1}") else tr("Save as PDF", "PDF सेव करें"),
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(18.dp).fillMaxWidth().shadow(14.dp, androidx.compose.foundation.shape.CircleShape), Icons.Rounded.MenuBook, Kind.Marigold, busy = job != null,
        ) { save(book) }
    }
    if (leaving) Confirm(tr("Stop making the book?", "किताब बनाना रोकें?"), tr("It isn't finished yet.", "यह अभी पूरी नहीं हुई।"), tr("Stop", "रोकें"), { leaving = false }) { leaving = false; job?.cancel(); onBack() }
    made?.let { uri ->
        Sheet({ made = null }) {
            Text(tr("Your book is ready", "आपकी किताब तैयार है"), style = MaterialTheme.typography.headlineSmall)
            Text(tr("It's in Downloads. Any print shop can print this PDF on A4.", "यह डाउनलोड में है। कोई भी प्रिंट की दुकान इसे A4 पर छाप सकती है।"), Modifier.padding(top = 6.dp, bottom = 18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            BigButton(tr("Open", "खोलें"), Modifier.fillMaxWidth(), Icons.Rounded.MenuBook, Kind.Marigold) {
                runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)) }
            }
            BigButton(tr("Share", "शेयर"), Modifier.fillMaxWidth().padding(top = 10.dp), Icons.Rounded.Share, Kind.Quiet) { share(uri, "application/pdf") }
            BigButton(tr("Done", "हो गया"), Modifier.fillMaxWidth().padding(top = 10.dp), kind = Kind.Quiet) { made = null; onBack() }
        }
    }
}

/** Lets a header use the full width inside a grid that has side padding. */
private fun Modifier.layoutOut(side: Int) = layout { m, c ->
    val extra = side.dp.roundToPx()
    val p = m.measure(c.copy(maxWidth = c.maxWidth + 2 * extra, minWidth = c.maxWidth + 2 * extra))
    layout(c.maxWidth, p.height) { p.place(-extra, 0) }
}

@Composable
private fun Leaf(label: String, draw: (Canvas, Float) -> Unit) = androidx.compose.foundation.Canvas(
    Modifier.fillMaxWidth().aspectRatio(1 / TALL).shadow(8.dp).background(Color.White).semantics { contentDescription = label },
) { drawIntoCanvas { val c = it.nativeCanvas; c.save(); c.clipRect(0f, 0f, size.width, size.height); draw(c, size.width); c.restore() } }

suspend fun download(context: Context, name: String, mime: String, write: suspend (OutputStream) -> Unit): Uri {
    val r = context.contentResolver
    val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS); put(MediaStore.MediaColumns.IS_PENDING, 1)
    }) ?: throw IOException("insert")
    try {
        (r.openOutputStream(uri) ?: throw IOException("open")).buffered().use { write(it) }
        r.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Throwable) { r.delete(uri, null, null); throw e }
    return uri
}
