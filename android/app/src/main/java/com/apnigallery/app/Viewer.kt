package com.apnigallery.app

import android.content.Intent
import android.content.res.Configuration
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class Action(val icon: ImageVector, val label: String, val main: Boolean = false, val run: (Item) -> Unit)


@Composable
fun Viewer(items: List<Item>, startId: String, subtitle: (Item) -> String?, actions: (Item) -> List<Action>, details: (Item) -> Pair<String, String>?, seenBy: (Item) -> String? = { null }, onLike: ((Item) -> Unit)? = null, onTalk: ((Item) -> Unit)? = null, onClose: () -> Unit) {
    if (items.isEmpty()) { LaunchedEffect(Unit) { onClose() }; return }
    val pager = rememberPagerState(remember { items.indexOfFirst { it.id == startId }.coerceAtLeast(0) }) { items.size }
    var chrome by remember { mutableStateOf(true) }
    var info by remember { mutableStateOf(false) }
    val item = items[pager.currentPage.coerceIn(items.indices)]
    BackHandler(onBack = onClose)

    val window = LocalActivity.current?.window
    if (window != null) {
        val bars = remember { WindowCompat.getInsetsController(window, window.decorView) }
        DisposableEffect(Unit) {
            val was = bars.isAppearanceLightStatusBars
            bars.isAppearanceLightStatusBars = false
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            onDispose { bars.isAppearanceLightStatusBars = was; bars.show(WindowInsetsCompat.Type.systemBars()) }
        }
        LaunchedEffect(chrome) { WindowInsetsCompat.Type.systemBars().let { if (chrome) bars.show(it) else bars.hide(it) } }
    }

    // Swipe up or down to close: the photo follows the finger and the background clears
    val scope = rememberCoroutineScope()
    var drag by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }
    val reach = with(LocalDensity.current) { 110.dp.toPx() }
    val onDrag = { dy: Float -> settling?.cancel(); drag = dy }
    val onDrop = { speed: Float ->
        if (abs(drag) > reach || abs(speed) > 2200f && speed * drag > 0) onClose()
        else settling = scope.launch { animate(drag, 0f, speed, spring(0.8f, 500f)) { v, _ -> drag = v } }
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var slides by remember { mutableIntStateOf(0) } // seconds per photo; 0 = no slideshow
    var choosing by remember { mutableStateOf(false) }
    val showTools = chrome && drag == 0f && slides == 0
    val next: suspend () -> Unit = { if (pager.currentPage + 1 < items.size) pager.animateScrollToPage(pager.currentPage + 1, animationSpec = androidx.compose.animation.core.tween(800)) else pager.scrollToPage(0) }
    LaunchedEffect(slides, pager.settledPage) { if (slides > 0 && !item.isVideo) { delay(slides * 1000L); next() } } // videos play to their end
    val view = LocalView.current
    DisposableEffect(slides > 0) { view.keepScreenOn = slides > 0; onDispose { view.keepScreenOn = false } }
    val toggle = { if (slides > 0) { slides = 0; chrome = true } else chrome = !chrome }

    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = (1f - abs(drag) / (reach * 5)).coerceIn(0.25f, 1f)) }) {
        HorizontalPager(
            pager, Modifier.graphicsLayer { translationY = drag; val s = (1f - abs(drag) / (reach * 18)).coerceAtLeast(0.8f); scaleX = s; scaleY = s },
            key = { items.getOrNull(it)?.id ?: it }, pageSpacing = 12.dp,
        ) { page ->
            val it = items.getOrNull(page) ?: return@HorizontalPager
            if (it.isVideo) VideoPage(it, page == pager.settledPage, showTools, if (landscape) 8.dp else if (onLike != null) 150.dp else 92.dp, { if (slides > 0) { scope.launch { if (items.size > 1) next() else slides = 0 }; true } else false }, toggle, onDrag, onDrop)
            else PhotoPage(it, toggle, onDrag, onDrop)
        }
        val glass = Ink.copy(alpha = .72f)
        AnimatedVisibility(showTools, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Tile(Icons.AutoMirrored.Rounded.ArrowBack, tr("Back", "वापस"), fill = glass, on = Color.White, onClick = onClose)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.background(glass, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(format(item.taken, "d MMM yyyy, h:mm a"), color = Color.White, style = MaterialTheme.typography.titleSmall)
                        subtitle(item)?.let { Text(it, color = Color.White.copy(.8f), style = MaterialTheme.typography.bodySmall, maxLines = 1) }
                    }
                }
                if (items.size > 1) Tile(Icons.Rounded.Slideshow, tr("Slideshow", "स्लाइडशो"), fill = glass, on = Color.White) { choosing = true }
                Tile(Icons.Rounded.Info, tr("Details", "जानकारी"), fill = glass, on = Color.White) { info = true }
            }
        }
        val tools = actions(item)
        AnimatedVisibility(showTools && tools.isNotEmpty() && !(landscape && item.isVideo), Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            Column(Modifier.navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (onLike != null && onTalk != null) Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
                val pop by animateFloatAsState(if (item.liked) 1f else 0f, spring(0.35f, 500f), label = "heart")
                Row(Modifier.clip(CircleShape).background(if (item.liked) Pink else glass).clickable { onLike(item) }.padding(18.dp, 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(if (item.liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, tr("Like", "पसंद करें"), Modifier.graphicsLayer { scaleX = 1f + pop * .15f; scaleY = scaleX }, if (item.liked) Color(0xFFE0244F) else Color.White)
                    if (item.likes > 0) Text("${item.likes}", color = if (item.liked) Ink else Color.White, style = MaterialTheme.typography.titleSmall)
                }
                Row(Modifier.clip(CircleShape).background(glass).clickable { onTalk(item) }.padding(18.dp, 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(Icons.Rounded.ChatBubbleOutline, null, tint = Color.White)
                    Text(if (item.comments > 0) "${item.comments}" else tr("Comment", "टिप्पणी"), color = Color.White, style = MaterialTheme.typography.titleSmall)
                }
            }
            Row(
                Modifier.padding(12.dp).widthIn(max = 480.dp).fillMaxWidth().background(glass, RoundedCornerShape(30.dp)).padding(6.dp), Arrangement.spacedBy(4.dp),
            ) {
                tools.forEach { a ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(if (a.main) Marigold else Color.Transparent)
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) { a.run(item) }.padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val ink = if (a.main) Ink else Color.White
                        Icon(a.icon, null, tint = ink)
                        Text(a.label, Modifier.padding(top = 3.dp), color = ink, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
            }
        }
    }
    if (choosing) Sheet({ choosing = false }) {
        val context = LocalContext.current
        Text(tr("Slideshow", "स्लाइडशो"), style = MaterialTheme.typography.headlineSmall)
        Text(tr("How long should each photo stay?", "हर फ़ोटो कितनी देर रहे?"), Modifier.padding(top = 4.dp, bottom = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(3, 5, 10).forEach { s -> BigButton(tr("$s s", "$s से."), Modifier.weight(1f), kind = Kind.Marigold) { choosing = false; chrome = false; slides = s } }
        }
        BigButton(tr("Show on TV", "TV पर दिखाएँ"), Modifier.fillMaxWidth().padding(top = 10.dp), Icons.Rounded.Tv, Kind.Quiet) {
            runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_CAST_SETTINGS)) }
        }
        Text(tr("Pick your TV, come back here, and start the slideshow.", "अपना TV चुनें, यहाँ लौटें और स्लाइडशो शुरू करें।"), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (info) Sheet({ info = false }) {
        Text(item.name, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(14.dp))
        val rows = listOfNotNull(
            tr("Date", "तारीख़") to format(item.taken, "d MMMM yyyy, h:mm a"),
            if (item.size > 0) tr("Size", "साइज़") to Formatter.formatFileSize(LocalContext.current, item.size) else null,
            if (item.width > 0) tr("Dimensions", "आकार") to "${item.width} × ${item.height}" else null,
            if (item.isVideo && item.duration > 0) tr("Length", "लंबाई") to clock(item.duration) else null,
            details(item),
            seenBy(item)?.let { tr("Seen by", "कौन देखे") to it },
        )
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
                Text(k, Modifier.width(120.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(v, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

fun shareIntent(uris: List<android.net.Uri>, mime: String): Intent {
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    i.type = mime
    i.clipData = android.content.ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return Intent.createChooser(i, null)
}
