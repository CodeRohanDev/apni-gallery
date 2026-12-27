package com.apnigallery.app

import android.content.pm.ActivityInfo
import android.util.Log
import android.view.TextureView
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val MAX_ZOOM = 6f

/** Pinch and pan. [aspect] is the picture's shape, so panning stops at its edges, not the screen's. */
class Zoom(private val aspect: Float) {
    var scale by mutableFloatStateOf(1f); private set
    var pan by mutableStateOf(Offset.Zero); private set
    /** While only the small preview is showing; zooming that would just show blur. */
    var locked = false

    private fun limit(size: IntSize, scale: Float): Offset {
        val fitW = minOf(size.width.toFloat(), size.height * aspect)
        val fitH = minOf(size.height.toFloat(), size.width / aspect)
        return Offset(((fitW * scale - size.width) / 2).coerceAtLeast(0f), ((fitH * scale - size.height) / 2).coerceAtLeast(0f))
    }
    /** Zooms by [by] keeping whatever is under [at] in place, then moves by [move]. */
    fun change(size: IntSize, at: Offset, by: Float, move: Offset) {
        if (locked) return
        val next = (scale * by).coerceIn(1f, MAX_ZOOM)
        val c = at - Offset(size.width / 2f, size.height / 2f)
        val p = (pan - c) * (next / scale) + c + move
        val l = limit(size, next)
        scale = next
        pan = Offset(p.x.coerceIn(-l.x, l.x), p.y.coerceIn(-l.y, l.y))
    }
    /** True when a sideways swipe can't move the picture further, so it should turn the page. */
    fun atEdge(size: IntSize, dx: Float): Boolean { val l = limit(size, scale).x; return if (dx > 0) pan.x >= l - 1f else pan.x <= -l + 1f }

    suspend fun toggle(size: IntSize, at: Offset) {
        if (locked) return
        val goal = if (scale > 1.05f) 1f else 2.6f
        animate(scale, goal, 0f, spring(0.9f, 420f)) { v, _ -> change(size, at, v / scale, Offset.Zero) }
    }
}

private suspend fun PointerInputScope.zoomAndDrag(zoom: Zoom, onDrag: (Float) -> Unit, onDrop: (Float) -> Unit) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false)
    var transforming = false
    var closing = false
    var moved = Offset.Zero
    var dy = 0f
    val speed = VelocityTracker()
    do {
        val e = awaitPointerEvent()
        val step = e.calculatePan()
        if (!closing && e.changes.count { it.pressed } > 1) transforming = true
        if (!closing && !transforming) {
            moved += step
            if (moved.getDistance() > viewConfiguration.touchSlop) {
                val sideways = abs(moved.x) > abs(moved.y)
                if (zoom.scale > 1.01f) { if (sideways && zoom.atEdge(size, moved.x)) return@awaitEachGesture else transforming = true }
                else if (sideways) return@awaitEachGesture // the pager turns the page
                else closing = true
            }
        }
        if (transforming) {
            val at = e.calculateCentroid(useCurrent = false)
            if (at.isSpecified) zoom.change(size, at, e.calculateZoom(), step)
        } else if (closing) {
            dy += step.y
            // Track the drag itself: the picture moves with the finger, so raw positions would read as still
            speed.addPosition(e.changes[0].uptimeMillis, Offset(0f, dy))
            onDrag(dy)
        }
        if (transforming || closing) e.changes.forEach { it.consume() }
    } while (e.changes.any { it.pressed })
    if (closing) onDrop(speed.calculateVelocity().y)
}

private fun Modifier.zoomed(z: Zoom) = graphicsLayer { scaleX = z.scale; scaleY = z.scale; translationX = z.pan.x; translationY = z.pan.y }

@Composable
fun PhotoPage(item: Item, onTap: () -> Unit, onDrag: (Float) -> Unit, onDrop: (Float) -> Unit) {
    var aspect by remember(item.id) { mutableFloatStateOf(if (item.width > 0 && item.height > 0) item.width.toFloat() / item.height else 1f) }
    val zoom = remember(item.id, aspect) { Zoom(aspect) }
    var ready by remember(item.id) { mutableStateOf(false) }
    var failed by remember(item.id) { mutableStateOf(false) }
    zoom.locked = !ready && !failed
    val tap by rememberUpdatedState(onTap)
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.fillMaxSize()
            .pointerInput(zoom) { detectTapGestures(onDoubleTap = { at -> scope.launch { zoom.toggle(size, at) } }, onTap = { tap() }) }
            .pointerInput(zoom) { zoomAndDrag(zoom, { drag(it) }, { drop(it) }) },
        Alignment.Center,
    ) {
        if (!ready) AsyncImage(item.thumb, null, Modifier.fillMaxSize().zoomed(zoom), contentScale = ContentScale.Fit)
        val context = LocalContext.current
        val full = remember(item.id) {
            // ponytail: one bitmap up to 4096 px (~50 MB), sharp to about 3x; tile the image if deeper zoom matters
            ImageRequest.Builder(context).data(if (item.isFamily) item.uri.toString() else item.uri).size(4096).precision(Precision.INEXACT).build()
        }
        AsyncImage(
            full, item.name, Modifier.fillMaxSize().zoomed(zoom), contentScale = ContentScale.Fit,
            onSuccess = {
                ready = true
                val s = it.painter.intrinsicSize
                if (s.isSpecified && s.height > 0 && abs(s.width / s.height - aspect) > 0.02f) aspect = s.width / s.height
            },
            onError = { failed = true; Log.w("ApniGallery", "Full photo did not load", it.result.throwable) },
        )
        if (!failed && item.isFamily) LoadingFrame(item, aspect, ready, Modifier.fillMaxSize())
        if (failed) Text(
            tr("Full photo didn't load, showing a preview", "पूरी फ़ोटो नहीं खुली, झलक दिख रही है"),
            Modifier.align(Alignment.BottomCenter).padding(bottom = 184.dp).background(Ink.copy(.8f), CircleShape).padding(16.dp, 8.dp), Color.White, style = MaterialTheme.typography.bodySmall,
        )
    }
}

// Kept while the app is open, so the next video starts the same way
private var muted by mutableStateOf(false)
private var looping by mutableStateOf(false)
private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPage(item: Item, active: Boolean, chrome: Boolean, bottom: Dp, onEnd: () -> Boolean, onTap: () -> Unit, onDrag: (Float) -> Unit, onDrop: (Float) -> Unit) {
    if (!active) { AsyncImage(item.thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit); return }
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var aspect by remember(item.id) { mutableFloatStateOf(if (item.width > 0 && item.height > 0) item.width.toFloat() / item.height else 1f) }
    var playing by remember(item.id) { mutableStateOf(false) }
    var state by remember(item.id) { mutableIntStateOf(Player.STATE_BUFFERING) }
    var shown by remember(item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf(false) }
    var length by remember(item.id) { mutableLongStateOf(item.duration) }
    var position by remember(item.id) { mutableLongStateOf(0L) }
    var seeking by remember(item.id) { mutableStateOf<Float?>(null) }
    var speed by remember(item.id) { mutableFloatStateOf(1f) }
    var choosing by remember(item.id) { mutableStateOf(false) }
    var fast by remember(item.id) { mutableStateOf(false) } // finger held down
    var jump by remember(item.id) { mutableIntStateOf(0) } // seconds, shown briefly after a double tap

    val player = remember(item.id) {
        ExoPlayer.Builder(context)
            // Same HTTP client as everything else, so family videos carry the login.
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, OkHttpDataSource.Factory(Api.client))))
            .setSeekParameters(SeekParameters.CLOSEST_SYNC).setHandleAudioBecomingNoisy(true).build().apply {
                setAudioAttributes(androidx.media3.common.AudioAttributes.DEFAULT, true)
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
                    override fun onPlaybackStateChanged(s: Int) { state = s; if (duration != C.TIME_UNSET) length = duration }
                    override fun onRenderedFirstFrame() { shown = true }
                    override fun onVideoSizeChanged(v: VideoSize) { if (v.width > 0 && v.height > 0) aspect = v.width * v.pixelWidthHeightRatio / v.height }
                    override fun onPlayerError(e: PlaybackException) { error = true; Log.w("ApniGallery", "Video did not play", e) }
                })
                setMediaItem(MediaItem.fromUri(item.uri)); prepare(); playWhenReady = true
            }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    DisposableEffect(Unit) { onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.pause() }
    LaunchedEffect(player, muted) { player.volume = if (muted) 0f else 1f }
    LaunchedEffect(player, looping) { player.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF }
    LaunchedEffect(player, speed, fast) { player.setPlaybackSpeed(if (fast) 2f else speed) }
    LaunchedEffect(player) { while (isActive) { position = player.currentPosition; delay(200) } }
    LaunchedEffect(jump) { if (jump != 0) { delay(650); jump = 0 } }
    val tap by rememberUpdatedState(onTap)
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    // Controls step aside on their own once the video is running
    LaunchedEffect(chrome, playing, seeking != null, choosing) { if (chrome && playing && seeking == null && !choosing) { delay(3500); tap() } }

    LaunchedEffect(error, active) { if (error && active) { kotlinx.coroutines.delay(1500); onEnd() } } // a slideshow moves past a broken video
    LaunchedEffect(state) { if (state == Player.STATE_ENDED && !onEnd() && !chrome) tap() } // offer replay

    fun skip(seconds: Int) {
        val end = if (length > 0) length else Long.MAX_VALUE
        player.seekTo((player.currentPosition + seconds * 1000L).coerceIn(0L, end)); position = player.currentPosition
        jump = if (jump * seconds > 0) jump + seconds else seconds
    }
    fun playPause() = if (player.isPlaying) player.pause() else { if (state == Player.STATE_ENDED) player.seekTo(0); player.play() }

    val zoom = remember(item.id, aspect) { Zoom(aspect) }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(zoom) {
                detectTapGestures(
                    onTap = { tap() },
                    onDoubleTap = { at -> if (at.x < size.width * .36f) skip(-10) else if (at.x > size.width * .64f) skip(10) else scope.launch { zoom.toggle(size, at) } },
                    onLongPress = { if (player.isPlaying) fast = true },
                    onPress = { tryAwaitRelease(); fast = false },
                )
            }
            .pointerInput(zoom) { zoomAndDrag(zoom, { drag(it) }, { drop(it) }) },
        Alignment.Center,
    ) {
        AndroidView(
            { TextureView(it).also(player::setVideoTextureView) }, Modifier.aspectRatio(aspect.coerceIn(.2f, 5f), matchHeightConstraintsFirst = aspect < 1f).zoomed(zoom),
            onRelease = { player.clearVideoTextureView(it) },
        ) { it.keepScreenOn = playing }
        if (!shown) AsyncImage(item.thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (error) Text(tr("This video can't be played", "यह वीडियो नहीं चल पाया"), Modifier.background(Ink.copy(.8f), CircleShape).padding(20.dp, 12.dp), Color.White, style = MaterialTheme.typography.titleSmall)
        else if (state == Player.STATE_BUFFERING) CircularProgressIndicator(Modifier.size(84.dp), Marigold, 4.dp)

        if (fast) Pill("2x", Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 80.dp))
        if (jump != 0) Pill(if (jump > 0) "+$jump s" else "$jump s", Modifier.align(if (jump > 0) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 36.dp))

        AnimatedVisibility(chrome && !error, enter = fadeIn(), exit = fadeOut()) {
            Row(horizontalArrangement = Arrangement.spacedBy(26.dp), verticalAlignment = Alignment.CenterVertically) {
                Round(Icons.Rounded.Replay10, tr("Back 10 seconds", "10 सेकंड पीछे"), 52.dp) { skip(-10) }
                Round(if (playing) Icons.Rounded.Pause else if (state == Player.STATE_ENDED) Icons.Rounded.Replay else Icons.Rounded.PlayArrow, if (playing) tr("Pause", "रोकें") else tr("Play", "चलाएँ"), 74.dp, Marigold, Ink) { playPause() }
                Round(Icons.Rounded.Forward10, tr("Forward 10 seconds", "10 सेकंड आगे"), 52.dp) { skip(10) }
            }
        }
        AnimatedVisibility(chrome && !error, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Column(Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = bottom).widthIn(max = 640.dp).background(Ink.copy(.72f), RoundedCornerShape(28.dp)).padding(horizontal = 14.dp, vertical = 6.dp)) {
                if (choosing) Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(4.dp)) {
                    speeds.forEach { s ->
                        val on = s == speed
                        Box(Modifier.weight(1f).height(40.dp).clip(CircleShape).background(if (on) Marigold else Color.White.copy(.12f)).clickable { speed = s; choosing = false }, Alignment.Center) {
                            Text(label(s), color = if (on) Ink else Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        }
                    }
                }
                val end = length.coerceAtLeast(1)
                androidx.compose.material3.Slider(
                    seeking ?: (position.toFloat() / end).coerceIn(0f, 1f), { seeking = it; player.seekTo((it * end).toLong()) }, Modifier.height(36.dp),
                    onValueChangeFinished = { seeking?.let { player.seekTo((it * end).toLong()); position = (it * end).toLong() }; seeking = null },
                    colors = SliderDefaults.colors(Marigold, Marigold, inactiveTrackColor = Color.White.copy(.28f)),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${clock(seeking?.let { (it * end).toLong() } ?: position)} / ${clock(length)}", Modifier.weight(1f).padding(start = 4.dp), Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Box(Modifier.height(44.dp).widthIn(min = 48.dp).clip(CircleShape).clickable(onClickLabel = tr("Speed", "रफ़्तार")) { choosing = !choosing }, Alignment.Center) {
                        Text(label(speed), color = if (speed == 1f) Color.White else Marigold, style = MaterialTheme.typography.titleSmall)
                    }
                    Mini(if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, if (muted) tr("Sound on", "आवाज़ चालू करें") else tr("Mute", "आवाज़ बंद करें"), muted) { muted = !muted }
                    Mini(Icons.Rounded.Repeat, tr("Repeat", "बार-बार चलाएँ"), looping) { looping = !looping }
                    Mini(Icons.Rounded.ScreenRotation, tr("Rotate screen", "स्क्रीन घुमाएँ"), false) {
                        activity?.let { a ->
                            val wide = a.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                            a.requestedOrientation = if (wide) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        }
                    }
                }
            }
        }
    }
}

private fun label(speed: Float) = (if (speed % 1f == 0f) speed.toInt().toString() else speed.toString()) + "x"

@Composable
private fun Pill(text: String, modifier: Modifier) = Text(text, modifier.background(Ink.copy(.75f), CircleShape).padding(20.dp, 10.dp), Color.White, style = MaterialTheme.typography.titleMedium)

@Composable
private fun Round(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, size: Dp, fill: Color = Ink.copy(.72f), ink: Color = Color.White, onClick: () -> Unit) =
    Box(Modifier.size(size).clip(CircleShape).background(fill).clickable(onClick = onClick), Alignment.Center) { Icon(icon, label, Modifier.size(size * .52f), ink) }

@Composable
private fun Mini(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick), Alignment.Center) { Icon(icon, label, Modifier.size(22.dp), if (on) Marigold else Color.White) }
