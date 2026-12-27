package com.apnigallery.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.OptIn
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

const val MAX_PHOTOS = 30
const val MAX_COLLAGE = 9

// ---------- Collage ----------

/** Ways to split [n] photos into rows of at most three (or columns, when [across] is false), most balanced first. */
data class Plan(val lines: List<Int>, val across: Boolean)
fun plans(n: Int): List<Plan> {
    fun split(left: Int): List<List<Int>> = if (left == 0) listOf(emptyList()) else (1..min(3, left)).flatMap { a -> split(left - a).map { listOf(a) + it } }
    val lines = split(n).filter { it.size <= 4 }.sortedBy { l -> l.sumOf { .6 * (it - n.toFloat() / l.size).let { d -> d * d } } + kotlin.math.abs(l.size - sqrt(n.toFloat())) }.take(6)
    return lines.flatMap { listOf(Plan(it, true), Plan(it, false)) }.distinctBy { cells(it).toString() }
}
/** Left, top, right, bottom of every photo, in 0..1. Lines with fewer photos get more room. */
fun cells(p: Plan): List<List<Float>> {
    val weights = p.lines.map { 1f / sqrt(it.toFloat()) }
    var at = 0f
    return p.lines.flatMapIndexed { i, n ->
        val from = at; at += weights[i] / weights.sum()
        List(n) { k -> val a = k.toFloat() / n; val b = (k + 1f) / n; if (p.across) listOf(a, from, b, at) else listOf(from, a, at, b) }
    }
}

private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

/** Fills [to] with the photo; [panX], [panY] from -1 to 1 choose which part shows, [zoom] grows it. */
fun cover(c: Canvas, b: Bitmap, to: RectF, panX: Float = 0f, panY: Float = 0f, zoom: Float = 1f, paint: Paint = smooth) {
    val k = max(to.width() / b.width, to.height() / b.height) * zoom
    val spareX = b.width * k - to.width(); val spareY = b.height * k - to.height()
    c.save(); c.clipRect(to)
    c.drawBitmap(b, Matrix().apply { setScale(k, k); postTranslate(to.left - spareX * (1 + panX) / 2, to.top - spareY * (1 + panY) / 2) }, paint)
    c.restore()
}

class Collage(val photos: List<Bitmap>, val plan: Plan, val gap: Float, val round: Float, val back: Int, val pans: Map<Int, Pair<Float, Float>>) {
    fun places(w: Float, h: Float): List<RectF> {
        val g = gap * min(w, h) / 2
        return cells(plan).map { (l, t, r, b) -> RectF(g + l * (w - 2 * g) + g, g + t * (h - 2 * g) + g, g + r * (w - 2 * g) - g, g + b * (h - 2 * g) - g) }
    }
    fun draw(c: Canvas, w: Float, h: Float) {
        c.drawColor(back)
        places(w, h).forEachIndexed { i, r ->
            val pan = pans[i] ?: (0f to 0f)
            c.save()
            if (round > 0) c.clipPath(Path().apply { val q = round * min(w, h); addRoundRect(r, q, q, Path.Direction.CW) })
            cover(c, photos[i], r, pan.first, pan.second)
            c.restore()
        }
    }
}

// ---------- Video ----------

private const val EACH = 3200L // ms per photo
private const val MIX = 700L // ms where two photos overlap

fun fontFor(context: Context, text: String) = ResourcesCompat.getFont(context, if (text.any { it in '\u0900'..'\u097F' }) R.font.anek_devanagari else R.font.space_grotesk)
/** A tiny copy stretched large is a cheap, smooth blur. */
fun softCopy(it: Bitmap): Bitmap = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(it, 24, max(1, 24 * it.height / it.width), true), 96, max(1, 96 * it.height / it.width), true)

/** One photo filling the frame, slowly moving; [p] runs from 0 to 1 and [i] varies the movement. */
fun drawPhoto(c: Canvas, b: Bitmap, soft: Bitmap, w: Float, h: Float, p: Float, i: Int, alpha: Int, fade: Paint) {
    fade.alpha = alpha
    val all = RectF(0f, 0f, w, h)
    val zoom = 1.02f + .1f * if (i % 2 == 0) p else 1 - p // slowly in, then slowly out
    val drift = (p - .5f) * if (i % 4 < 2) .5f else -.5f
    val shape = b.width.toFloat() / b.height / (w / h)
    if (shape in .72f..1.4f) cover(c, b, all, drift, drift, zoom, fade)
    else { // cropping would cut people off: show all of it over its own blur
        cover(c, soft, all, zoom = 1.1f, paint = fade)
        c.drawColor(android.graphics.Color.argb(alpha * 70 / 255, 13, 16, 48))
        val k = min(w / b.width, h / b.height) * (.94f + .06f * (zoom - 1.02f) / .1f)
        c.drawBitmap(b, Matrix().apply { setScale(k, k); postTranslate((w - b.width * k) / 2, (h - b.height * k) / 2) }, fade)
    }
}

/** Everything the video shows at a given moment. The preview and the saved file use the same drawing. */
class Film(context: Context, val photos: List<Bitmap>, private val title: String) {
    val length = photos.size * EACH
    private val font = fontFor(context, title)
    private val blurred = photos.map(::softCopy)
    private val fade = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    private fun photo(c: Canvas, i: Int, w: Float, h: Float, p: Float, alpha: Int) = drawPhoto(c, photos[i], blurred[i], w, h, p, i, alpha, fade)

    fun draw(c: Canvas, w: Float, h: Float, ms: Long) {
        val t = ms.coerceIn(0, length - 1)
        val i = (t / EACH).toInt()
        val into = t % EACH
        val whole = (EACH + MIX).toFloat()
        c.drawColor(android.graphics.Color.BLACK)
        if (i > 0 && into < MIX) photo(c, i - 1, w, h, (EACH + into) / whole, 255)
        photo(c, i, w, h, into / whole, if (i > 0 && into < MIX) (255 * into / MIX).toInt() else 255)
        if (title.isNotBlank() && t < EACH) title(c, w, h, min(min(t / 500f, (EACH - t) / 500f), 1f))
        val left = length - t
        if (left < 600) c.drawColor(android.graphics.Color.argb((255 * (600 - left) / 600).toInt(), 0, 0, 0))
    }
    private fun title(c: Canvas, w: Float, h: Float, a: Float) {
        c.drawRect(0f, h * .5f, w, h, Paint().apply { shader = LinearGradient(0f, h * .5f, 0f, h, 0, android.graphics.Color.argb((220 * a).toInt(), 13, 16, 48), Shader.TileMode.CLAMP) })
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; fontVariationSettings = "'wght' 700"; textSize = min(w, h) * .1f; color = android.graphics.Color.argb((255 * a).toInt(), 255, 255, 255) }
        val l = StaticLayout.Builder.obtain(title, 0, title.length, p, (w * .86f).toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(3).build()
        c.save(); c.translate(w * .07f, h * .92f - l.height + (1 - a) * h * .02f); l.draw(c); c.restore()
    }
}

/** Brings the music down over the last two seconds. Counts straight through when the song repeats. */
@OptIn(UnstableApi::class)
private class FadeOut(private val length: Long) : BaseAudioProcessor() {
    private var frames = 0L
    override fun onConfigure(f: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = if (f.encoding == C.ENCODING_PCM_16BIT) f else throw AudioProcessor.UnhandledAudioFormatException(f)
    override fun queueInput(input: ByteBuffer) {
        val out = replaceOutputBuffer(input.remaining())
        val n = inputAudioFormat.channelCount
        while (input.remaining() >= 2 * n) {
            val gain = ((length - frames * 1000 / inputAudioFormat.sampleRate) / 2000f).coerceIn(0f, 1f)
            repeat(n) { out.putShort((input.short * gain).toInt().toShort()) }
            frames++
        }
        input.position(input.limit())
        out.flip()
    }
}

@OptIn(UnstableApi::class)
suspend fun export(context: Context, film: Film, w: Int, h: Int, music: Uri?, progress: (Float) -> Unit): File = coroutineScope {
    val base = File(context.cacheDir, "film-base.png")
    val out = File(context.cacheDir, "film-${UUID.randomUUID()}.mp4")
    withContext(Dispatchers.IO) { base.outputStream().use { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.BLACK) }.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    val overlay = object : CanvasOverlay(true) { override fun onDraw(canvas: Canvas, presentationTimeUs: Long) = film.draw(canvas, w.toFloat(), h.toFloat(), presentationTimeUs / 1000) }
    val picture = EditedMediaItem.Builder(MediaItem.Builder().setUri(Uri.fromFile(base)).setImageDurationMs(film.length).build()).setDurationUs(film.length * 1000).setFrameRate(30)
        .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT), OverlayEffect(listOf(overlay))))).build()
    val tracks = mutableListOf(EditedMediaItemSequence.withVideoFrom(listOf(picture)))
    if (music != null) tracks += EditedMediaItemSequence.withAudioFrom(listOf(EditedMediaItem.Builder(MediaItem.fromUri(music)).setRemoveVideo(true).setEffects(Effects(listOf(FadeOut(film.length)), emptyList())).build())).buildUpon().setIsLooping(true).build()
    val done = CompletableDeferred<Unit>()
    val t = Transformer.Builder(context).setVideoMimeType(androidx.media3.common.MimeTypes.VIDEO_H264).setAudioMimeType(androidx.media3.common.MimeTypes.AUDIO_AAC).addListener(object : Transformer.Listener {
        override fun onCompleted(composition: Composition, result: ExportResult) { done.complete(Unit) }
        override fun onError(composition: Composition, result: ExportResult, e: ExportException) { done.completeExceptionally(e) }
    }).build()
    val watch = launch { val p = ProgressHolder(); while (true) { if (t.getProgress(p) == Transformer.PROGRESS_STATE_AVAILABLE) progress(p.progress / 100f); delay(200) } }
    try {
        t.start(Composition.Builder(tracks).build(), out.path)
        done.await()
        out
    } catch (e: Throwable) { t.cancel(); out.delete(); throw e } finally { watch.cancel(); base.delete() }
}

/** Decodes at up to [side] pixels; null for photos that can't be read. Family photos are downloaded first. */
suspend fun picture(context: Context, item: Item, side: Int): Bitmap? = withContext(Dispatchers.IO) {
    try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, Local.shareable(context, item))) { d, info, _ ->
            val k = min(1f, side.toFloat() / max(info.size.width, info.size.height))
            d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1)); d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("ApniGallery", "Photo left out", e); null }
}
