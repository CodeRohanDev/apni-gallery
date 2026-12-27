package com.apnigallery.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class Shape(val name: String, val w: Int, val h: Int)
private val shapes = listOf(Shape("1:1", 1080, 1080), Shape("9:16", 1080, 1920), Shape("4:5", 1080, 1350), Shape("16:9", 1920, 1080))
private val backs = listOf(Color.White, Ink, Marigold, Pink, Mint, Cobalt)

@Composable
fun CreateScreen(items: List<Item>, vm: GalleryVM, share: (List<Item>) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var video by remember { mutableStateOf(items.size > MAX_COLLAGE || vm.filmTitle != null) }
    var shape by remember { mutableStateOf(if (video) shapes[1] else shapes[0]) }
    var photos by remember { mutableStateOf<List<Bitmap>?>(null) }
    var loaded by remember { mutableIntStateOf(0) }
    // Collage
    var order by remember { mutableStateOf(emptyList<Int>()) }
    var plan by remember { mutableStateOf(Plan(listOf(1), true)) }
    var pans by remember { mutableStateOf(emptyMap<Int, Pair<Float, Float>>()) }
    var picked by remember { mutableStateOf<Int?>(null) }
    var gap by remember { mutableIntStateOf(1) }
    var back by remember { mutableStateOf(Color.White) }
    // Video
    var title by remember { mutableStateOf(vm.filmTitle.orEmpty()) }
    var song by remember { mutableStateOf<Uri?>(tune("calm")) }
    var playing by remember { mutableStateOf(false) }
    var at by remember { mutableLongStateOf(0L) }

    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var leaving by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<Item?>(null) }

    LaunchedEffect(Unit) {
        val got = mutableListOf<Bitmap>()
        for (i in items) { picture(context, i, 1440)?.let { got += it }; loaded++ }
        order = got.indices.take(MAX_COLLAGE)
        if (order.isNotEmpty()) plan = plans(order.size)[0]
        photos = got
        if (vm.filmTitle != null && got.isNotEmpty()) playing = true
        if (got.size < items.size) vm.say(tr("${items.size - got.size} could not be opened and were left out", "${items.size - got.size} नहीं खुलीं, इसलिए छोड़ दीं"))
    }
    val all = photos
    val film = remember(all, title) { all?.takeIf { it.isNotEmpty() }?.let { Film(context, it, title.trim()) } }
    val collage = remember(all, order, plan, gap, back, pans) { all?.takeIf { it.isNotEmpty() }?.let { p -> Collage(order.map { p[it] }, plan, listOf(0f, .018f, .04f)[gap], listOf(0f, .02f, .045f)[gap], back.toArgb(), pans) } }
    val leave = { if (job != null) leaving = true else onBack() }
    BackHandler(onBack = leave)
    val pickSong = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) { song = it; playing = true } }

    // Preview: the clock drives the picture, the music just plays beside it
    LaunchedEffect(playing, film) { if (playing && film != null) { var last = withFrameMillis { it }; while (true) { val now = withFrameMillis { it }; at = (at + now - last) % film.length; last = now } } }
    DisposableEffect(playing, song) {
        val p = song?.takeIf { playing }?.let { s ->
            MediaPlayer().apply {
                val ok = runCatching {
                    if (s.scheme == "asset") context.assets.openFd(s.path!!.trimStart('/')).use { setDataSource(it) } else setDataSource(context, s)
                    isLooping = true; setOnPreparedListener { it.start() }; prepareAsync()
                }.isSuccess
                if (!ok) vm.say(tr("This song could not be opened", "यह गाना नहीं खुला"))
            }
        }
        onDispose { p?.release() }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { playing = false }
    val view = LocalView.current
    DisposableEffect(job != null) { view.keepScreenOn = job != null; onDispose { view.keepScreenOn = false } }

    fun save() {
        playing = false; progress = 0f
        job = scope.launch {
            try {
                val now = System.currentTimeMillis()
                val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.ROOT).format(now)
                val w: Int; val h: Int; val uri: Uri; val mime: String; val name: String
                if (video) {
                    w = shape.w; h = shape.h; mime = "video/mp4"; name = "Video_$stamp.mp4"
                    val f = export(context, film!!, w, h, song) { progress = it }
                    uri = withContext(Dispatchers.IO) { try { publish(context, name, mime, now) { o -> f.inputStream().use { it.copyTo(o, 1 shl 20) } } } finally { f.delete() } }
                } else {
                    w = shape.w * 2; h = shape.h * 2; mime = "image/jpeg"; name = "Collage_$stamp.jpg"
                    uri = withContext(Dispatchers.Default) {
                        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        collage!!.draw(Canvas(b), w.toFloat(), h.toFloat())
                        publish(context, name, mime, now) { if (!b.compress(Bitmap.CompressFormat.JPEG, 93, it)) throw java.io.IOException("jpeg") }.also { b.recycle() }
                    }
                }
                made = Item(uri.lastPathSegment!!, uri, uri, name, mime, 0, w, h, if (video) film!!.length else 0, now, null)
                vm.loadLocal()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("ApniGallery", "Not created", e)
                vm.say(tr("Could not make it. Free some space, or try another song.", "नहीं बना। जगह ख़ाली करें या दूसरा गाना चुनें।"))
            } finally { job = null }
        }
    }

    Column(Modifier.fillMaxSize().background(Ink).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Tile(Icons.Rounded.Close, tr("Close", "बंद करें"), fill = Color.White.copy(.12f), on = Color.White, onClick = leave)
            BigButton(if (job != null && video) "${(progress * 100).toInt()}%" else tr("Save", "सेव करें"), kind = Kind.Marigold, height = 48.dp, enabled = !all.isNullOrEmpty(), busy = job != null) { save() }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), Alignment.Center) {
            when {
                all == null -> Column(horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator({ loaded.toFloat() / items.size }, color = Marigold); Text(tr("Opening photos", "फ़ोटो खोल रहे हैं"), Modifier.padding(top = 14.dp), Color.White) }
                all.isEmpty() -> Text(tr("These photos could not be opened", "ये फ़ोटो नहीं खुलीं"), color = Color.White)
                else -> BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
                    val a = shape.w.toFloat() / shape.h
                    val size = (if (maxWidth / maxHeight < a) Modifier.fillMaxWidth() else Modifier.fillMaxHeight()).aspectRatio(a, maxWidth / maxHeight >= a).clip(RoundedCornerShape(12.dp))
                    if (video) Box(size.clickable { playing = !playing }) {
                        androidx.compose.foundation.Canvas(Modifier.fillMaxSize().semantics { contentDescription = tr("Video preview", "वीडियो की झलक") }) { val t = at; drawIntoCanvas { film?.draw(it.nativeCanvas, this.size.width, this.size.height, t) } }
                        if (!playing && job == null) Box(Modifier.align(Alignment.Center).size(72.dp).background(Marigold, CircleShape), Alignment.Center) { Icon(Icons.Rounded.PlayArrow, tr("Play", "चलाएँ"), Modifier.size(38.dp), Ink) }
                        if (film != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(at.toFloat() / film.length).height(4.dp).background(Marigold))
                    } else androidx.compose.foundation.Canvas(
                        size.semantics { contentDescription = tr("Collage preview", "कोलाज की झलक") }
                            .pointerInput(plan, order) {
                                fun hit(o: Offset) = collage?.places(this.size.width.toFloat(), this.size.height.toFloat())?.indexOfFirst { it.contains(o.x, o.y) }?.takeIf { it >= 0 }
                                detectTapGestures { o ->
                                    val i = hit(o); val p = picked
                                    if (i == null || p == i) picked = null
                                    else if (p == null) picked = i
                                    else { order = order.toMutableList().apply { this[p] = order[i]; this[i] = order[p] }; pans = pans - p - i; picked = null }
                                }
                            }
                            .pointerInput(plan, order) {
                                var on = -1
                                detectDragGestures(onDragStart = { o -> on = collage?.places(this.size.width.toFloat(), this.size.height.toFloat())?.indexOfFirst { it.contains(o.x, o.y) } ?: -1 }) { change, d ->
                                    change.consume()
                                    if (on < 0) return@detectDragGestures
                                    val r = collage!!.places(this.size.width.toFloat(), this.size.height.toFloat())[on]
                                    val (x, y) = pans[on] ?: (0f to 0f)
                                    pans = pans + (on to ((x - 2 * d.x / r.width()).coerceIn(-1f, 1f) to (y - 2 * d.y / r.height()).coerceIn(-1f, 1f)))
                                }
                            },
                    ) {
                        drawIntoCanvas { collage?.draw(it.nativeCanvas, this.size.width, this.size.height) }
                        picked?.let { p -> collage?.places(this.size.width, this.size.height)?.getOrNull(p)?.let { r -> drawRect(Marigold, Offset(r.left, r.top), Size(r.width(), r.height()), style = Stroke(5.dp.toPx())) } }
                    }
                }
            }
        }
        val dim = Color.White.copy(.8f)
        Column(Modifier.fillMaxWidth().heightIn(max = 290.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) {
            if (video) {
                Field(title, { title = it.take(60) }, tr("Title, for example Goa 2026", "शीर्षक, जैसे गोवा 2026"), Modifier.padding(horizontal = 16.dp), keyboard = KeyboardOptions(KeyboardCapitalization.Sentences))
                Options {
                    listOf("calm" to tr("Calm", "शांत"), "happy" to tr("Happy", "ख़ुश"), "festive" to tr("Festive", "त्योहार")).forEach { (f, n) -> Pill(n, song == tune(f), Icons.Rounded.MusicNote) { song = tune(f); playing = true } }
                    Pill(tr("Your song", "अपना गाना"), song != null && song!!.scheme != "asset", Icons.Rounded.LibraryMusic) { pickSong.launch(arrayOf("audio/*")) }
                    Pill(tr("No music", "बिना गाने"), song == null, Icons.Rounded.MusicOff) { song = null }
                }
            } else if (order.isNotEmpty()) {
                Options {
                    plans(order.size).forEach { p ->
                        val on = p == plan
                        androidx.compose.foundation.Canvas(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Marigold else Color.White.copy(.12f)).clickable { plan = p; pans = emptyMap(); picked = null }.padding(9.dp).semantics { contentDescription = tr("Layout ", "ढाँचा ") + p.lines.joinToString("-") }) {
                            cells(p).forEach { (l, t, r, b) -> drawRoundRect(if (on) Ink else Color.White, Offset(l * this.size.width + 1.5f.dp.toPx(), t * this.size.height + 1.5f.dp.toPx()), Size((r - l) * this.size.width - 3.dp.toPx(), (b - t) * this.size.height - 3.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())) }
                        }
                    }
                }
                Options {
                    listOf(tr("No gap", "सटी हुई"), tr("Thin", "पतला"), tr("Wide", "चौड़ा")).forEachIndexed { i, n -> Pill(n, gap == i) { gap = i } }
                    backs.forEach { c -> Box(Modifier.size(40.dp).clip(CircleShape).background(c).border(if (back == c) 3.dp else 1.dp, if (back == c) Marigold else Color.White.copy(.4f), CircleShape).clickable { back = c; if (gap == 0) gap = 1 }.semantics { contentDescription = tr("Background color", "पीछे का रंग") }) }
                }
                Text(tr("Drag a photo to move it. Tap two to swap them.", "फ़ोटो खिसकाने के लिए खींचें। दो को दबाकर बदलें।") + if ((all?.size ?: 0) > MAX_COLLAGE) tr(" A collage takes the first $MAX_COLLAGE.", " कोलाज में पहली $MAX_COLLAGE आती हैं।") else "", Modifier.padding(horizontal = 18.dp), dim, style = MaterialTheme.typography.bodySmall)
            }
            Options { shapes.forEach { s -> Pill(s.name, shape == s) { shape = s } } }
        }
        Slider(listOf(Icons.Rounded.GridView to tr("Collage", "कोलाज"), Icons.Rounded.Movie to tr("Video", "वीडियो")), if (video) 1 else 0, Modifier.fillMaxWidth().padding(16.dp, 10.dp), track = Color.White.copy(.12f), off = dim) { if (job == null) { video = it == 1; playing = false } }
    }
    // Taps must not change what is being saved
    if (job != null) Box(Modifier.fillMaxSize().padding(top = 110.dp).pointerInput(Unit) { detectTapGestures { } })
    if (leaving) Confirm(tr("Stop saving?", "सेव करना रोकें?"), tr("The video isn't finished yet.", "वीडियो अभी पूरा नहीं हुआ।"), tr("Stop", "रोकें"), { leaving = false }) { leaving = false; job?.cancel(); onBack() }
    made?.let { m ->
        Sheet({ made = null }) {
            Text(tr("Saved to your phone", "फ़ोन में सेव हो गया"), style = MaterialTheme.typography.headlineSmall)
            Text(tr("It's in the Apni Gallery folder.", "Apni Gallery फ़ोल्डर में है।"), Modifier.padding(top = 6.dp, bottom = 18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            BigButton(tr("Send to family", "परिवार को भेजें"), Modifier.fillMaxWidth(), Icons.Rounded.Groups, Kind.Marigold) { made = null; onBack(); vm.startSending(listOf(m)) }
            BigButton(tr("Share", "शेयर"), Modifier.fillMaxWidth().padding(top = 10.dp), Icons.Rounded.Share, Kind.Quiet) { share(listOf(m)) }
            BigButton(tr("Done", "हो गया"), Modifier.fillMaxWidth().padding(top = 10.dp), kind = Kind.Quiet) { made = null; onBack() }
        }
    }
}

private fun tune(name: String): Uri = Uri.parse("asset:///tunes/$name.m4a")

@Composable
private fun Options(content: @Composable RowScope.() -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)

@Composable
private fun Pill(name: String, on: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onClick: () -> Unit) = Row(
    Modifier.height(42.dp).clip(CircleShape).background(if (on) Marigold else Color.White.copy(.12f)).clickable(onClick = onClick).padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
) {
    if (icon != null) Icon(icon, null, Modifier.size(18.dp), if (on) Ink else Color.White)
    Text(name, color = if (on) Ink else Color.White, style = MaterialTheme.typography.titleSmall)
}
