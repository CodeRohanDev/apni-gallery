package com.apnigallery.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import kotlin.math.min

/** Bytes of each full photo that have arrived, by address. */
object Downloads {
    val bytes = mutableStateMapOf<String, Long>()

    val watch = Interceptor { chain ->
        val r = chain.proceed(chain.request())
        val url = chain.request().url.toString()
        if (!url.endsWith("/file")) return@Interceptor r
        val body = r.body
        r.newBuilder().body(object : ResponseBody() {
            private val counted = object : ForwardingSource(body.source()) {
                var got = 0L; var told = 0L
                val step = (body.contentLength() / 60).coerceIn(1_024, 262_144)
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val n = super.read(sink, byteCount)
                    if (n > 0) got += n
                    if (got - told >= step || n < 0) { told = got; bytes[url] = got }
                    return n
                }
            }.buffer()
            override fun contentType(): MediaType? = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun source(): BufferedSource = counted
        }).build()
    }
}

/** A frame that draws itself around the photo as the full one arrives, then fades away. */
@Composable
fun LoadingFrame(item: Item, aspect: Float, done: Boolean, modifier: Modifier) {
    val url = item.uri.toString()
    var slow by remember(item.id) { mutableStateOf(false) } // photos already on the phone open without a flash
    LaunchedEffect(item.id) { delay(150); slow = !done }
    DisposableEffect(item.id) { onDispose { Downloads.bytes.remove(url) } }
    if (!slow) return
    val part = if (done) 1f else if (item.size > 0) ((Downloads.bytes[url] ?: 0L).toFloat() / item.size).coerceIn(.02f, 1f) else .02f
    val drawn by animateFloatAsState(part, tween(if (done) 220 else 350), label = "loaded")
    val alpha by animateFloatAsState(if (done) 0f else 1f, tween(350, if (done) 260 else 0), label = "frame")
    if (done && alpha == 0f) return
    val label = tr("Loading photo", "फ़ोटो खुल रही है")
    val line = remember { Path() }; val piece = remember { Path() }; val measure = remember { PathMeasure() }
    Canvas(modifier.semantics { contentDescription = label; progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f) }) {
        val w = min(size.width, size.height * aspect); val h = w / aspect
        val thick = 5.dp.toPx(); val gap = thick / 2 + 5.dp.toPx()
        val box = Rect(Offset((size.width - w) / 2 + gap, (size.height - h) / 2 + gap), androidx.compose.ui.geometry.Size((w - 2 * gap).coerceAtLeast(1f), (h - 2 * gap).coerceAtLeast(1f)))
        val round = min(22.dp.toPx(), min(box.width, box.height) / 2)
        // Starts at the middle of the top edge and goes clockwise
        line.reset(); line.addRoundRect(RoundRect(box, CornerRadius(round)), Path.Direction.Clockwise)
        measure.setPath(line, true)
        val from = topMiddle(measure, box)
        piece.reset()
        val end = from + measure.length * drawn
        measure.getSegment(from, min(end, measure.length), piece, true)
        if (end > measure.length) measure.getSegment(0f, end - measure.length, piece, false)
        drawPath(line, Color.Black.copy(.28f * alpha), style = Stroke(thick + 3.dp.toPx())) // seen on white photos too
        drawPath(line, Color.White.copy(.35f * alpha), style = Stroke(thick))
        drawPath(piece, Brush.sweepGradient(listOf(Pink, Mint, Color(0xFF8FA0FF), Marigold, Pink), box.center), alpha, Stroke(thick, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** How far along the outline its top middle is; where an outline starts differs between Android versions. */
private fun topMiddle(m: PathMeasure, box: Rect): Float {
    var best = 0f; var near = Float.MAX_VALUE
    for (i in 0 until 200) { val at = m.length * i / 200; val d = (m.getPosition(at) - box.topCenter).getDistanceSquared(); if (d < near) { near = d; best = at } }
    return best
}
