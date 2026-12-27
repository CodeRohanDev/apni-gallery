package com.apnigallery.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
fun format(ms: Long, pattern: String): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern, Prefs.locale))
private fun label(d: LocalDate, today: LocalDate) = when {
    d == today -> tr("Today", "आज")
    d == today.minusDays(1) -> tr("Yesterday", "कल")
    d.year == today.year -> d.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Prefs.locale))
    else -> d.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Prefs.locale))
}
fun clock(ms: Long): String { val s = (ms + 500) / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

data class Fit(val from: Int, val until: Int, val height: Float)

/** Packs photos into full-width rows at their real shapes. [aspects] are width / height. */
fun justify(aspects: List<Float>, width: Float, target: Float, gap: Float): List<Fit> {
    val out = mutableListOf<Fit>()
    var from = 0
    var sum = 0f
    aspects.forEachIndexed { i, a ->
        sum += a
        val room = width - gap * (i - from)
        if (sum * target >= room) {
            // Close the row with or without this photo, whichever lands nearer the target height
            val with = room / sum
            val without = if (i > from) (room + gap) / (sum - a) else Float.MAX_VALUE
            if (without / target < target / with) { out += Fit(from, i, without); from = i; sum = a }
            else { out += Fit(from, i + 1, with); from = i + 1; sum = 0f }
        }
    }
    if (from < aspects.size) {
        val full = (width - gap * (aspects.size - from - 1)) / sum
        // A short last row stays natural size; a day with only a few photos shows them larger.
        out += Fit(from, aspects.size, minOf(full, target * if (from == 0) 1.7f else 1.25f))
    }
    return out
}

private sealed interface Line { val at: Long }
private class DayLine(val label: String, val ids: List<String>, override val at: Long) : Line
private class PhotoLine(val items: List<Item>, val height: Float, override val at: Long) : Line

private val Item.aspect get() = if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.6f, 2f) else 1f
private const val GAP = 5f
private const val SIDE = 12f

@Composable
fun MediaGrid(
    items: List<Item>,
    selected: Set<String>,
    onSelect: (Set<String>) -> Unit,
    onOpen: (Item, Offset) -> Unit,
    state: LazyListState = rememberLazyListState(),
    sent: Set<String> = emptySet(),
    who: ((Item) -> String)? = null,
    header: @Composable () -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val width = maxWidth.value - SIDE * 2
    val lang = Prefs.lang
    val lines = remember(items, width, lang) {
        val today = LocalDate.now()
        buildList<Line> {
            var i = 0
            while (i < items.size) {
                val d = day(items[i].taken)
                var j = i
                while (j < items.size && day(items[j].taken) == d) j++
                val group = items.subList(i, j)
                add(DayLine(label(d, today), group.map { it.id }, group[0].taken))
                justify(group.map { it.aspect }, width, 128f, GAP).forEach { f -> add(PhotoLine(group.subList(f.from, f.until), f.height, group[f.from].taken)) }
                i = j
            }
        }
    }
    val still by remember(state) { derivedStateOf { !state.isScrollInProgress } }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = 130.dp)) {
        item(key = "header", contentType = 0) { header() }
        items(lines.size, key = { i -> when (val l = lines[i]) { is DayLine -> "d" + l.ids[0]; is PhotoLine -> l.items[0].id } }, contentType = { if (lines[it] is DayLine) 1 else 2 }) { i ->
            when (val l = lines[i]) {
                is DayLine -> Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 20.dp, bottom = 8.dp).heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(l.label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (selected.isNotEmpty()) {
                        val all = selected.containsAll(l.ids)
                        Icon(
                            if (all) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, tr("Select all of ${l.label}", "${l.label} के सब चुनें"),
                            Modifier.clip(CircleShape).clickable { onSelect(if (all) selected - l.ids.toSet() else selected + l.ids) }.padding(3.dp),
                            tint = if (all) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                    }
                }
                is PhotoLine -> Row(Modifier.fillMaxWidth().padding(horizontal = SIDE.dp).padding(bottom = GAP.dp).height(l.height.dp), Arrangement.spacedBy(GAP.dp)) {
                    l.items.forEach { item ->
                        Photo(
                            item, item.id in selected, selected.isNotEmpty(), item.uri.toString() in sent, who?.invoke(item), still, Modifier.width((item.aspect * l.height).dp).fillMaxHeight(),
                            onClick = { at -> if (selected.isEmpty()) onOpen(item, at) else onSelect(if (item.id in selected) selected - item.id else selected + item.id) },
                            onLong = { onSelect(selected + item.id) },
                        )
                    }
                }
            }
        }
    }
    if (lines.size > 60) FastScroller(state, lines)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Photo(item: Item, on: Boolean, selecting: Boolean, sent: Boolean, who: String?, still: Boolean, modifier: Modifier, onClick: (Offset) -> Unit, onLong: () -> Unit) {
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val size by animateFloatAsState(if (on) 0.86f else 1f, spring(0.55f, 500f), label = "size")
    val corner by animateDpAsState(if (on) 22.dp else 14.dp, spring(0.6f, 500f), label = "corner")
    Box(
        modifier.onPlaced { place[0] = it }
            .semantics(mergeDescendants = true) {
                contentDescription = (if (item.isVideo) tr("Video", "वीडियो") else tr("Photo", "फ़ोटो")) + ", " + format(item.taken, "d MMMM yyyy") + (who?.let { ", $it" } ?: "")
                if (selecting) selected = on
            }
            .graphicsLayer { scaleX = size; scaleY = size }.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(onLongClick = onLong) { onClick(place[0]?.takeIf { it.isAttached }?.boundsInRoot()?.center ?: Offset.Zero) },
    ) {
        AsyncImage(item.thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        // Android's thumbnails are too small for wide tiles: once scrolling rests, draw the real photo at tile size.
        var sharp by remember(item.id) { mutableStateOf(false) }
        if (still) SideEffect { sharp = true }
        if (sharp && !item.isVideo && !item.isFamily) AsyncImage(item.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (item.isVideo) Badge(Icons.Rounded.PlayArrow, clock(item.duration.coerceAtLeast(1000)), Modifier.align(Alignment.BottomEnd))
        if (sent) Badge(Icons.Rounded.Groups, null, Modifier.align(Alignment.TopEnd))
        if (item.likes > 0) Badge(Icons.Rounded.Favorite, "${item.likes}", Modifier.align(Alignment.TopEnd))
        if (item.viewers != null) Badge(Icons.Rounded.Lock, null, Modifier.align(Alignment.BottomStart))
        if (item.favourite) Badge(Icons.Rounded.Favorite, null, Modifier.align(Alignment.BottomStart))
        AnimatedVisibility(selecting, Modifier.align(Alignment.TopStart).padding(7.dp), scaleIn(spring(0.5f, 600f)) + fadeIn(), scaleOut() + fadeOut()) {
            Box(Modifier.size(24.dp).background(if (on) Marigold else Color.Black.copy(.35f), CircleShape), Alignment.Center) {
                if (on) Icon(Icons.Rounded.Check, null, Modifier.size(17.dp), Ink)
            }
        }
    }
}

@Composable
private fun Badge(icon: ImageVector, text: String?, modifier: Modifier) = Row(
    modifier.padding(6.dp).background(Ink.copy(.66f), CircleShape).padding(horizontal = 6.dp, vertical = 3.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.size(14.dp), Color.White)
    if (text != null) Text(text, color = Color.White, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
}

@Composable
private fun BoxScope.FastScroller(state: LazyListState, lines: List<Line>) {
    val scope = rememberCoroutineScope()
    var dragAt by remember { mutableStateOf<Float?>(null) } // 0..1 while dragging
    val accent = LocalAccent.current
    AnimatedVisibility(state.isScrollInProgress || dragAt != null, Modifier.align(Alignment.CenterEnd), fadeIn(), fadeOut(androidx.compose.animation.core.tween(400, 900))) {
        BoxWithConstraints(Modifier.fillMaxHeight().statusBarsPadding().padding(top = 60.dp, bottom = 140.dp).width(220.dp)) {
            val track = constraints.maxHeight - with(LocalDensity.current) { 56.dp.toPx() }
            val at by remember(lines) { derivedStateOf { dragAt ?: (state.firstVisibleItemIndex.toFloat() / lines.size) } }
            Row(Modifier.align(Alignment.TopEnd).offset { IntOffset(0, (at.coerceIn(0f, 1f) * track).roundToInt()) }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (dragAt != null) Text(
                    format(lines[(at * lines.size).toInt().coerceIn(lines.indices)].at, "MMMM yyyy"),
                    Modifier.background(accent.fill, CircleShape).padding(horizontal = 18.dp, vertical = 10.dp), color = accent.on, style = MaterialTheme.typography.labelLarge,
                )
                Box(
                    Modifier.size(36.dp, 56.dp).pointerInput(lines, track) {
                        detectVerticalDragGestures(onDragStart = { dragAt = at }, onDragEnd = { dragAt = null }, onDragCancel = { dragAt = null }) { change, dy ->
                            change.consume()
                            val next = ((dragAt ?: 0f) + dy / track).coerceIn(0f, 1f)
                            dragAt = next
                            scope.launch { state.scrollToItem((next * lines.size).toInt().coerceIn(0, lines.size)) }
                        }
                    },
                    Alignment.CenterEnd,
                ) { Box(Modifier.padding(end = 5.dp).size(7.dp, 48.dp).background(accent.fill, CircleShape)) }
            }
        }
    }
}

/** Folder or album: its newest three photos as a small collage. */
@Composable
fun Cover(name: String, items: List<Item>, start: Int, onClick: () -> Unit) = Column(Modifier.clip(RoundedCornerShape(26.dp)).clickable(onClick = onClick).padding(4.dp)) {
    val soft = MaterialTheme.colorScheme.surfaceVariant
    Row(Modifier.aspectRatio(1.05f).clip(RoundedCornerShape(24.dp)), Arrangement.spacedBy(3.dp)) {
        if (items.isEmpty()) Quilt(2, 2, Modifier.fillMaxSize(), start)
        else {
            AsyncImage(items[0].thumb, null, Modifier.weight(2f).fillMaxHeight().background(soft), contentScale = ContentScale.Crop)
            if (items.size > 2) Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                for (i in 1..2) AsyncImage(items[i].thumb, null, Modifier.weight(1f).fillMaxWidth().background(soft), contentScale = ContentScale.Crop)
            }
        }
    }
    Text(name, Modifier.padding(start = 6.dp, top = 9.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
    Text("%,d".format(items.size), Modifier.padding(start = 6.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
