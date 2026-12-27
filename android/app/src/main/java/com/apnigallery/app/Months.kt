package com.apnigallery.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

// A short video of each month's best photos. Chosen, drawn and saved on this phone; the server only knows it is the 1st.

private const val FEWEST = 6
const val BEST = 20

/** Months with enough photos for a video, newest first. */
fun months(items: List<Item>): List<Pair<YearMonth, List<Item>>> = items.filter { !it.isVideo && !it.isPrivate && !it.name.startsWith("Screenshot", true) }
    .groupBy { YearMonth.from(day(it.taken)) }.filter { it.value.size >= FEWEST }.toList().sortedByDescending { it.first }

/**
 * The [most] best of [items], in the order they were taken. Of shots in one burst only one is kept, and every day gets a turn
 * before any day gets a second. ponytail: likes, comments and known faces decide; blurred photos are not noticed.
 */
fun <T> best(items: List<T>, taken: (T) -> Long, worth: (T) -> Int, most: Int = BEST): List<T> {
    val bursts = mutableListOf<MutableList<T>>()
    for (i in items.sortedBy(taken)) { val b = bursts.lastOrNull(); if (b != null && taken(i) - taken(b.last()) < 90_000) b += i else bursts += mutableListOf(i) }
    // Too few moments: take more from each instead of making a very short video
    val pool = if (bursts.size >= FEWEST) bursts.map { b -> b.maxBy(worth) } else items
    val days = pool.groupBy { day(taken(it)) }.values.map { d -> d.sortedByDescending(worth) }
    val out = mutableListOf<T>()
    var round = 0
    while (out.size < most && days.any { it.size > round }) {
        out += days.mapNotNull { it.getOrNull(round) }.sortedByDescending(worth).take(most - out.size)
        round++
    }
    return out.sortedBy(taken)
}

fun YearMonth.label(): String = format(DateTimeFormatter.ofPattern("LLLL yyyy", Prefs.locale))

@Composable
private fun rememberMaker(vm: GalleryVM): (YearMonth, List<Item>) -> Unit {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    return { m, photos -> scope.launch {
        val known = Faces.names(context).keys
        vm.film(m.label(), best(photos, { it.taken }, { i -> i.likes * 3 + i.comments * 2 + (if (i.favourite) 3 else 0) + if (Faces.key(i) in known) 2 else 0 }))
    } }
}

@Composable
private fun MonthCard(m: YearMonth, photos: List<Item>, modifier: Modifier, note: String, onClick: () -> Unit) {
    val front = remember(photos) { photos.maxBy { it.likes * 2 + if (it.width > it.height) 1 else 0 } }
    Box(modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(30.dp)).background(Cobalt).clickable(role = Role.Button, onClick = onClick)) {
        AsyncImage(front.thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.3f to Color.Transparent, 1f to Ink.copy(.9f))))
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.label(), color = Color.White, style = MaterialTheme.typography.headlineSmall)
                Text(note, color = Color.White.copy(.88f), style = MaterialTheme.typography.bodyMedium)
            }
            Box(Modifier.size(56.dp).background(Marigold, CircleShape), Alignment.Center) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(32.dp), Ink) }
        }
    }
}

/** Last month's video, at the top of the family's photos for the first two weeks. */
@Composable
fun LastMonth(vm: GalleryVM) {
    val today = LocalDate.now()
    if (today.dayOfMonth > 14) return
    val last = YearMonth.from(today).minusMonths(1)
    val photos = remember(vm.family, last) { months(vm.family.orEmpty()).find { it.first == last }?.second } ?: return
    val make = rememberMaker(vm)
    MonthCard(last, photos, Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp), tr("The month's best photos, with music", "महीने की सबसे अच्छी फ़ोटो, संगीत के साथ")) { make(last, photos) }
}

@Composable
fun MonthsScreen(vm: GalleryVM, onBack: () -> Unit) {
    var phone by rememberSaveable { mutableStateOf(vm.family.isNullOrEmpty()) }
    val list = remember(vm.family, vm.local, phone) { months(if (phone) vm.local.orEmpty().filter { it.albumName == "Camera" } else vm.family.orEmpty()) }
    val make = rememberMaker(vm)
    BackHandler(onBack = onBack)
    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentPadding = PaddingValues(bottom = 50.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Header(tr("Month videos", "महीने के वीडियो"), tr("Made on this phone from the best photos", "सबसे अच्छी फ़ोटो से, इसी फ़ोन में"), onBack)
            Slider(listOf(Icons.Rounded.Groups to tr("Family", "परिवार"), Icons.Rounded.PhoneAndroid to tr("Phone", "फ़ोन")), if (phone) 1 else 0, Modifier.fillMaxWidth().padding(horizontal = 16.dp), 50.dp) { phone = it == 1 }
        }
        if (list.isEmpty()) item { Empty(tr("No month is ready yet", "अभी कोई महीना तैयार नहीं"), tr("A month needs at least $FEWEST photos.", "एक महीने में कम से कम $FEWEST फ़ोटो चाहिए।"), 5) }
        items(list.size, key = { list[it].first.toString() }) { i -> val (m, p) = list[i]; MonthCard(m, p, Modifier.padding(horizontal = 14.dp), counts(p)) { make(m, p) } }
    }
}
