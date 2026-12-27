package com.apnigallery.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** This year's (or [year]'s) date; 29 February is kept on the 28th in short years. */
private fun Day.dateIn(year: Int): LocalDate {
    val (m, d) = date.split("-").map { it.toInt() }
    return LocalDate.of(year, m, minOf(d, java.time.YearMonth.of(year, m).lengthOfMonth()))
}
fun Day.isOn(today: LocalDate) = dateIn(today.year) == today
fun Day.next(today: LocalDate): LocalDate = dateIn(today.year).let { if (it < today) dateIn(today.year + 1) else it }
fun Day.greeting(today: LocalDate): String {
    val n = year?.let { today.year - it }?.takeIf { it > 0 }
    return if (birthday) tr("It's $name's birthday today" + (n?.let { ", turning $it" } ?: ""), "आज $name का जन्मदिन है" + (n?.let { ", $it साल पूरे" } ?: ""))
    else tr("It's $name's anniversary today" + (n?.let { ", $it ${if (it == 1) "year" else "years"}" } ?: ""), "आज $name की सालगिरह है" + (n?.let { ", $it साल" } ?: ""))
}

/** On the day itself: the greeting, over old photos of that person. */
@Composable
fun Today(vm: GalleryVM, open: OpenItem) {
    val today = LocalDate.now()
    val info = vm.info ?: return
    info.days.filter { it.isOn(today) }.forEach { d ->
        val context = LocalContext.current
        val photos by produceState<List<Item>>(emptyList(), d, vm.family, vm.local) {
            val all = (vm.family.orEmpty() + vm.local.orEmpty()).filter { !it.isVideo }
            val ids = info.members.filter { it.name.equals(d.name, true) }.map { it.id }
            // People named in the faces page first; otherwise what that member sent
            value = Faces.photosOf(context, d.name, all).ifEmpty { all.filter { it.ownerId in ids } }.sortedBy { it.taken }
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(Pink).clickable(enabled = photos.isNotEmpty()) { open(photos, photos[0], false, Offset.Unspecified) }.padding(18.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (d.birthday) Icons.Rounded.Cake else Icons.Rounded.Favorite, null, Modifier.size(30.dp), Ink)
                Text(d.greeting(today), color = Ink, style = MaterialTheme.typography.titleLarge)
            }
            if (photos.isNotEmpty()) Row(Modifier.padding(top = 14.dp).height(96.dp), Arrangement.spacedBy(6.dp)) {
                // Spread over the years rather than the first four
                val few = if (photos.size <= 4) photos else List(4) { photos[it * (photos.size - 1) / 3] }
                few.forEach { AsyncImage(it.thumb, null, Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(18.dp)).background(Ink.copy(.1f)), contentScale = ContentScale.Crop) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaysScreen(vm: GalleryVM, onBack: () -> Unit) {
    val signedIn by Api.signedIn.collectAsState()
    val info = vm.info
    val today = LocalDate.now()
    var adding by remember { mutableStateOf(false) }
    var dropping by remember { mutableStateOf<Day?>(null) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        Header(tr("Special days", "ख़ास दिन"), onBack = onBack)
        val days = info?.days.orEmpty().sortedBy { it.next(today) }
        if (!signedIn) Empty(tr("Join your family first", "पहले परिवार से जुड़ें"), tr("Special days are shared with everyone in the Family tab.", "ख़ास दिन परिवार में सबको दिखते हैं।"), 2)
        else if (days.isEmpty()) Empty(tr("Never miss a birthday", "कोई जन्मदिन न छूटे"), tr("Add one and the whole family is told that morning, with old photos.", "जोड़ें, उस सुबह पूरे परिवार को ख़बर मिलेगी, पुरानी फ़ोटो के साथ।"), 2, tr("Add a day", "दिन जोड़ें")) { adding = true }
        else Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
            days.forEach { d ->
                val next = d.next(today)
                val left = ChronoUnit.DAYS.between(today, next).toInt()
                val here = left == 0
                Row(Modifier.fillMaxWidth().background(if (here) Pink else MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(26.dp)).padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    val ink = if (here) Ink else MaterialTheme.colorScheme.onSurface
                    Column(Modifier.size(62.dp).background(if (d.birthday) Marigold else Mint, RoundedCornerShape(20.dp)), Arrangement.Center, Alignment.CenterHorizontally) {
                        Text("${next.dayOfMonth}", color = Ink, style = MaterialTheme.typography.titleLarge)
                        Text(next.format(DateTimeFormatter.ofPattern("MMM", Prefs.locale)), color = Ink, style = MaterialTheme.typography.labelMedium)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(d.name, color = ink, style = MaterialTheme.typography.titleMedium)
                        val n = d.year?.let { next.year - it }?.takeIf { it > 0 }
                        Text((if (d.birthday) tr("Birthday", "जन्मदिन") else tr("Anniversary", "सालगिरह")) + (n?.let { ", $it" } ?: ""), color = ink.copy(.75f), style = MaterialTheme.typography.bodyMedium)
                        Text(when (left) { 0 -> tr("Today", "आज"); 1 -> tr("Tomorrow", "कल"); else -> tr("In $left days", "$left दिन बाद") }, color = ink, style = MaterialTheme.typography.titleSmall)
                    }
                    if (d.ownerId == info?.me || info?.isAdmin == true) Tile(Icons.Rounded.Delete, tr("Delete ${d.name}", "${d.name} हटाएँ")) { dropping = d }
                }
            }
            BigButton(tr("Add a day", "दिन जोड़ें"), Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp), Icons.Rounded.Add, Kind.Marigold) { adding = true }
        }
    }
    dropping?.let { d -> Confirm(tr("Delete ${d.name}?", "${d.name} को हटाएँ?"), tr("Nobody will be reminded of this day.", "इस दिन की याद किसी को नहीं दिलाई जाएगी।"), tr("Delete", "हटाएँ"), { dropping = null }) { dropping = null; vm.act(null) { Api.call("DELETE", "/days/${d.id}") } } }
    if (adding) {
        var kind by remember { mutableIntStateOf(0) }
        var name by remember { mutableStateOf("") }
        var date by remember { mutableStateOf<LocalDate?>(null) }
        var knowYear by remember { mutableStateOf(true) }
        var choosing by remember { mutableStateOf(false) }
        Sheet({ adding = false }) {
            Text(tr("Add a special day", "ख़ास दिन जोड़ें"), Modifier.padding(bottom = 14.dp), style = MaterialTheme.typography.headlineSmall)
            Slider(listOf(Icons.Rounded.Cake to tr("Birthday", "जन्मदिन"), Icons.Rounded.Favorite to tr("Anniversary", "सालगिरह")), kind, Modifier.fillMaxWidth(), 50.dp) { kind = it }
            Field(name, { name = it.take(60) }, if (kind == 0) tr("Whose birthday?", "किसका जन्मदिन?") else tr("Whose anniversary?", "किसकी सालगिरह?"), Modifier.padding(top = 12.dp), keyboard = androidx.compose.foundation.text.KeyboardOptions(androidx.compose.ui.text.input.KeyboardCapitalization.Words))
            Text(tr("Use the same name as on the People page to see their photos that day.", "लोग पेज वाला ही नाम लिखें, तो उस दिन उनकी फ़ोटो दिखेंगी।"), Modifier.padding(top = 6.dp, bottom = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BigButton(date?.format(DateTimeFormatter.ofPattern(if (knowYear) "d MMMM yyyy" else "d MMMM", Prefs.locale)) ?: tr("Choose the date", "तारीख़ चुनें"), Modifier.fillMaxWidth(), Icons.Rounded.CalendarMonth, Kind.Quiet) { choosing = true }
            SwitchRow(tr("I know the year", "साल पता है"), tr("Shows how many years", "कितने साल हुए दिखेगा"), knowYear) { knowYear = it }
            BigButton(tr("Save", "सेव करें"), Modifier.fillMaxWidth().padding(top = 10.dp), kind = Kind.Marigold, enabled = name.isNotBlank() && date != null) {
                val d = date!!; adding = false
                vm.act(tr("Saved", "सेव हो गया")) { Api.call("POST", "/days", JSONObject().put("kind", if (kind == 0) "birthday" else "anniversary").put("name", name.trim()).put("date", "%02d-%02d".format(java.util.Locale.ROOT, d.monthValue, d.dayOfMonth)).put("year", if (knowYear) d.year else JSONObject.NULL)) }
            }
        }
        if (choosing) {
            val s = remember { DatePickerState(Prefs.locale, date?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(), yearRange = 1900..today.year) }
            DatePickerDialog({ choosing = false }, { TextButton({ date = s.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: date; choosing = false }) { Text(tr("Done", "हो गया")) } }) { DatePicker(s, title = null) }
        }
    }
}
