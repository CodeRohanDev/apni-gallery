package com.apnigallery.app

import android.app.Activity
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.display.DisplayManager
import android.media.MediaPlayer
import android.provider.Settings
import android.text.TextPaint
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay

private const val STAY = 7000L // ms per photo
private const val BLEND = 900L

/** Opens Android's own list of TVs; it handles Chromecast, Android TV and Miracast alike, so no photo needs a public address. */
fun connectTv(context: Context): Boolean = listOf(Settings.ACTION_CAST_SETTINGS, "android.settings.WIFI_DISPLAY_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS).any { runCatching { context.startActivity(Intent(it)) }.isSuccess }

/** Pick what to look at together: everything, or one album. [act] sits above the choices. */
@Composable
fun AlbumPicker(title: String, text: String, vm: GalleryVM, onBack: () -> Unit, act: @Composable () -> Unit = {}, onPick: (String, List<Item>) -> Unit) {
    BackHandler(onBack = onBack)
    val photos = remember(vm.family) { vm.family.orEmpty().filter { !it.isVideo } }
    val albums = remember(photos, vm.info) { vm.info?.albums.orEmpty().map { a -> a to photos.filter { it.albumId == a.id } }.filter { it.second.isNotEmpty() } }
    val top: @Composable () -> Unit = { Column { Header(title, text, onBack); act() } }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (photos.isEmpty()) Column { top(); Empty(tr("No family photos yet", "अभी परिवार की कोई फ़ोटो नहीं"), vm.familyError ?: tr("Send some from the Phone tab first.", "पहले फ़ोन टैब से कुछ भेजें।"), 3) }
        else Covers(top, albums.size + 1) { i -> if (i == 0) Cover(tr("All photos", "सारी फ़ोटो"), photos, 0) { onPick(tr("Our family", "हमारा परिवार"), photos) } else albums[i - 1].let { (a, p) -> Cover(a.name, p, i * 3) { onPick(a.name, p) } } }
    }
}

/** What is on show right now; the phone and the TV draw the same thing. */
private class Reel(private val context: Context, val items: List<Item>) {
    class Slide(val item: Item, val photo: Bitmap, val index: Int) { val soft = softCopy(photo) }
    var slide by mutableStateOf<Slide?>(null)
    var before: Slide? = null
    var spent by mutableLongStateOf(0L)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    fun show(s: Slide) { before = slide; slide = s; spent = 0 }
    fun draw(c: Canvas, w: Float, h: Float) {
        c.drawColor(android.graphics.Color.BLACK)
        val s = slide ?: return
        val whole = (STAY + BLEND).toFloat()
        val mixing = spent < BLEND
        before?.takeIf { mixing }?.let { drawPhoto(c, it.photo, it.soft, w, h, ((STAY + spent) / whole).coerceAtMost(1f), it.index, 255, paint) }
        val a = if (mixing) (255 * spent / BLEND).toInt() else 255
        drawPhoto(c, s.photo, s.soft, w, h, (spent / whole).coerceAtMost(1f), s.index, a, paint)
        val t = format(s.item.taken, "d MMMM yyyy")
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fontFor(context, t); textSize = h * .038f; color = android.graphics.Color.WHITE; alpha = a; setShadowLayer(h * .012f, 0f, 0f, android.graphics.Color.BLACK) }
        c.drawText(t, w * .04f, h * .94f, p)
    }
}

@Composable
fun TvScreen(vm: GalleryVM, onBack: () -> Unit) {
    val (_, all) = remember { vm.showing } ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val context = LocalContext.current
    val reel = remember { Reel(context, all.filter { !it.isVideo }.sortedBy { it.taken }) }
    var at by remember { mutableIntStateOf(0) }
    var paused by remember { mutableStateOf(false) }
    var music by remember { mutableStateOf(true) }
    var controls by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var tv by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)

    // Whole screen, lying down, awake: whatever the TV mirrors is the photo and nothing else
    val view = LocalView.current
    DisposableEffect(Unit) {
        val a = context as Activity
        val was = a.requestedOrientation
        val bars = WindowCompat.getInsetsController(a.window, view)
        a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars()); view.keepScreenOn = true
        onDispose { a.requestedOrientation = was; bars.show(WindowInsetsCompat.Type.systemBars()); view.keepScreenOn = false }
    }
    // Some connections give the TV a screen of its own, at its full size
    DisposableEffect(Unit) {
        val dm = context.getSystemService(DisplayManager::class.java)
        var on: Presentation? = null
        fun look() {
            val d = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
            if (on?.display?.displayId == d?.displayId) return
            runCatching { on?.dismiss() }; on = null; tv = null
            if (d != null) runCatching {
                on = Presentation(context, d).apply {
                    setContentView(object : View(context) { override fun onDraw(c: Canvas) { reel.draw(c, width.toFloat(), height.toFloat()); postInvalidateOnAnimation() } })
                    show()
                }
                tv = d.name
            }.onFailure { android.util.Log.w("ApniGallery", "TV screen not opened", it) }
        }
        val l = object : DisplayManager.DisplayListener { override fun onDisplayAdded(id: Int) = look(); override fun onDisplayRemoved(id: Int) = look(); override fun onDisplayChanged(id: Int) {} }
        dm.registerDisplayListener(l, null); look()
        onDispose { dm.unregisterDisplayListener(l); runCatching { on?.dismiss() } }
    }
    DisposableEffect(music, paused) {
        val p = if (music && !paused) MediaPlayer().apply { runCatching { context.assets.openFd("tunes/calm.m4a").use { setDataSource(it) }; isLooping = true; setOnPreparedListener { it.start() }; prepareAsync() } } else null
        onDispose { p?.release() }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { paused = true }

    LaunchedEffect(at) {
        val n = reel.items.size
        if (n == 0) { failed = true; return@LaunchedEffect }
        // Skip what can't be opened, but not for ever
        for (k in 0 until minOf(n, 8)) {
            val i = Math.floorMod(at + k, n)
            val b = picture(context, reel.items[i], 1920) ?: continue
            if (k > 0) { at = i; return@LaunchedEffect }
            failed = false
            reel.show(Reel.Slide(reel.items[i], b, i))
            var last = withFrameMillis { it }
            while (reel.spent < STAY || n == 1) { val now = withFrameMillis { it }; if (!paused) reel.spent += (now - last).coerceAtMost(100); last = now }
            at = (i + 1) % n
            return@LaunchedEffect
        }
        failed = true
    }
    LaunchedEffect(controls, paused, at) { if (controls && !paused) { delay(4500); controls = false } }

    Box(Modifier.fillMaxSize().background(Color.Black).clickable(remember { MutableInteractionSource() }, null, onClickLabel = tr("Show buttons", "बटन दिखाएँ")) { controls = !controls }) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize().semantics { contentDescription = tr("Slideshow", "स्लाइड शो") }) { reel.spent; drawIntoCanvas { reel.draw(it.nativeCanvas, size.width, size.height) } }
        if (failed) Text(tr("Photos could not be opened. Check the internet.", "फ़ोटो नहीं खुलीं। इंटरनेट देखें।"), Modifier.align(Alignment.Center).padding(30.dp), Color.White, textAlign = TextAlign.Center)
        else if (reel.slide == null) CircularProgressIndicator(Modifier.align(Alignment.Center), Marigold)
        AnimatedVisibility(controls, Modifier.fillMaxSize(), fadeIn(), fadeOut()) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
                val dim = Ink.copy(.78f)
                Row(Modifier.align(Alignment.TopStart).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Tile(Icons.Rounded.Close, tr("Close", "बंद करें"), fill = dim, on = Color.White, onClick = onBack)
                    Spacer(Modifier.weight(1f))
                    tv?.let { Text(tr("On $it", "$it पर"), Modifier.background(Mint, androidx.compose.foundation.shape.CircleShape).padding(16.dp, 10.dp), Ink, style = MaterialTheme.typography.titleSmall) }
                    Tile(Icons.Rounded.Cast, tr("Connect a TV", "टीवी जोड़ें"), fill = if (tv == null) Marigold else dim, on = if (tv == null) Ink else Color.White) { if (!connectTv(context)) vm.say(tr("Open Cast or Screen mirroring in your phone's settings", "फ़ोन की सेटिंग में Cast या Screen mirroring खोलें")) }
                }
                Row(Modifier.align(Alignment.BottomEnd), Arrangement.spacedBy(10.dp)) {
                    Tile(if (music) Icons.Rounded.MusicNote else Icons.Rounded.MusicOff, if (music) tr("Turn music off", "संगीत बंद करें") else tr("Turn music on", "संगीत चालू करें"), fill = dim, on = Color.White) { music = !music }
                    Tile(Icons.Rounded.SkipPrevious, tr("Previous photo", "पिछली फ़ोटो"), fill = dim, on = Color.White) { at = Math.floorMod(at - 1, reel.items.size.coerceAtLeast(1)) }
                    Tile(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (paused) tr("Play", "चलाएँ") else tr("Pause", "रोकें"), fill = Marigold, on = Ink) { paused = !paused }
                    Tile(Icons.Rounded.SkipNext, tr("Next photo", "अगली फ़ोटो"), fill = dim, on = Color.White) { at = (at + 1) % reel.items.size.coerceAtLeast(1) }
                }
            }
        }
    }
}
