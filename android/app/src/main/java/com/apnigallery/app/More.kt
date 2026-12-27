package com.apnigallery.app

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** The third place in the dock. What has something of the family's to show, shows it; plain tools are a plain list. */
@Composable
fun ToolsScreen(vm: GalleryVM, go: (Page) -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 130.dp)) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    Header(tr("More", "और")) { Tile(Icons.Rounded.Settings, tr("Settings", "सेटिंग")) { go(Page.Settings) } }
    Row(
        Modifier.padding(horizontal = 18.dp).fillMaxWidth().height(58.dp).clip(CircleShape).background(c.surfaceVariant).clickable(role = Role.Button) { go(Page.Search) }.padding(horizontal = 20.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = c.onSurface)
        Text(tr("Search a name, place or month", "नाम, जगह या महीना खोजें"), color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    PeopleRow(vm) { go(Page.Faces) }
    Create(vm) { if (vm.info == null && !Api.signedIn.value) vm.say(tr("Join your family first, in the Family tab", "पहले परिवार टैब में कोड डालकर जुड़ें")) else go(Page.Choose) }
    NextDay(vm) { go(Page.Days) }
    Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp), Arrangement.spacedBy(12.dp)) { TreeStrip(vm, Modifier.weight(1f)) { go(Page.Tree) }; MapStrip(Modifier.weight(1f)) { go(Page.Map) } }
    Column(Modifier.padding(top = 18.dp)) {
        Line(Icons.Rounded.Movie, tr("Month videos", "महीने के वीडियो"), tr("Each month's best photos, with music", "हर महीने की अच्छी फ़ोटो, संगीत के साथ")) { go(Page.Months) }
        Line(Icons.Rounded.MenuBook, tr("Photo book", "फ़ोटो किताब"), tr("An album as a PDF, ready to print", "एल्बम की PDF, छापने के लिए तैयार")) { go(Page.PickBook) }
        Line(Icons.Rounded.Tv, tr("Show on TV", "टीवी पर दिखाएँ"), tr("Family photos as a slideshow", "परिवार की फ़ोटो एक के बाद एक")) { go(Page.PickTv) }
        Line(Icons.Rounded.Lock, tr("Private photos", "निजी फ़ोटो"), tr("Open with your fingerprint", "फ़िंगरप्रिंट से खुलती हैं")) { unlock(context, tr("Open private photos", "निजी फ़ोटो खोलें"), vm::say) { go(Page.Private) } }
        Line(Icons.Rounded.CleaningServices, tr("Clean up", "सफ़ाई"), tr("Remove duplicates and big files", "डुप्लीकेट और बड़ी फ़ाइलें हटाएँ")) { go(Page.Clean) }
        Line(Icons.Rounded.Autorenew, tr("Auto-send", "अपने आप भेजें"), if (Prefs.auto.isEmpty()) tr("Off", "बंद") else tr("${Prefs.auto.size} folders on", "${Prefs.auto.size} फ़ोल्डर चालू")) { go(Page.Auto) }
        Line(Icons.Rounded.Widgets, tr("Home screen photo", "होम स्क्रीन पर फ़ोटो"), tr("Shows the newest family photo", "परिवार की सबसे नई फ़ोटो दिखती है")) {
            if (!PhotoWidget.pin(context)) vm.say(tr("Press and hold your home screen, then choose Widgets", "होम स्क्रीन दबाकर रखें, फिर विजेट चुनें"))
        }
    }
}

@Composable
private fun PeopleRow(vm: GalleryVM, open: () -> Unit) {
    val context = LocalContext.current
    val state by Faces.state.collectAsStateWithLifecycle()
    val people by produceState<List<Person>>(emptyList(), vm.family, vm.local, state.version, Prefs.faces) {
        value = if (Prefs.faces) Faces.people(context, vm.family.orEmpty() + vm.local.orEmpty(), strangers = false) else emptyList()
    }
    val c = MaterialTheme.colorScheme
    Row(Modifier.padding(top = 20.dp).fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("People and pets", "लोग और पालतू"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.onSurfaceVariant)
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp)) {
        @Composable fun Round(name: String, onClick: () -> Unit, picture: @Composable () -> Unit) = Column(
            Modifier.width(88.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
        ) { picture(); Text(name, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) }
        people.take(12).forEach { p -> Round(p.name.orEmpty(), { vm.person = p; open() }) { FacePicture(p, 74.dp) } }
        // Nobody yet: say what could be here
        if (people.isEmpty()) listOf(Triple(Marigold, Icons.Rounded.Face3, tr("Mum", "मम्मी")), Triple(Mint, Icons.Rounded.Face6, tr("Dad", "पापा")), Triple(Pink, Icons.Rounded.Pets, tr("Your pet", "पालतू"))).forEach { (fill, icon, name) ->
            Round(name, open) { Box(Modifier.size(74.dp).background(fill, CircleShape), Alignment.Center) { Icon(icon, null, Modifier.size(36.dp), Ink) } }
        }
        Round(tr("Add", "जोड़ें"), open) { Box(Modifier.size(74.dp).border(2.dp, c.outline, CircleShape), Alignment.Center) { Icon(Icons.Rounded.Add, null, Modifier.size(30.dp), c.onSurface) } }
    }
}

/** Two prints made of the person's own newest photos: a collage, and a video on top. They fan out as the page opens. */
@Composable
private fun Create(vm: GalleryVM, fromFamily: () -> Unit) {
    val pick = rememberLauncherForActivityResult(PickMultipleVisualMedia(MAX_PHOTOS)) { if (it.isNotEmpty()) vm.createFrom(it) }
    val photos = remember(vm.family, vm.local) {
        (vm.family.orEmpty().filter { !it.isVideo } + vm.local.orEmpty().filter { !it.isVideo && !it.isPrivate && it.albumName == "Camera" }).sortedByDescending { it.taken }.take(5)
    }
    val fan = remember { Animatable(0f) }
    LaunchedEffect(Unit) { fan.animateTo(1f, spring(0.5f, 120f)) }
    Row(Modifier.padding(top = 14.dp).fillMaxWidth().padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("Make a collage or a video", "कोलाज या वीडियो बनाएँ"), style = MaterialTheme.typography.headlineSmall)
            BigButton(tr("Family", "परिवार"), Modifier.padding(top = 14.dp).width(144.dp), Icons.Rounded.Groups, Kind.Marigold, height = 48.dp, onClick = fromFamily)
            BigButton(tr("Phone", "फ़ोन"), Modifier.padding(top = 8.dp).width(144.dp), Icons.Rounded.PhoneAndroid, Kind.Quiet, height = 48.dp) { pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
        }
        Box(Modifier.size(206.dp, 214.dp), Alignment.Center) {
            @Composable fun Print(turn: Float, x: Int, y: Int, inside: @Composable BoxScope.() -> Unit) = Box(
                Modifier.graphicsLayer { rotationZ = turn * fan.value; translationX = x.dp.toPx() * fan.value; translationY = y.dp.toPx() * fan.value }
                    .shadow(10.dp, RoundedCornerShape(14.dp)).background(Color.White).padding(6.dp).size(106.dp, 134.dp).clip(RoundedCornerShape(9.dp)), content = inside,
            )
            @Composable fun Photo(n: Int, m: Modifier) = Box(m.background(listOf(Marigold, Mint, Pink, Cobalt, Color(0xFFF2562F))[n])) { photos.getOrNull(n)?.let { AsyncImage(it.thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
            Print(-9f, -34, -12) {
                Column(Modifier.fillMaxSize(), Arrangement.spacedBy(4.dp)) {
                    Photo(1, Modifier.weight(1.3f).fillMaxWidth())
                    Row(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Photo(2, Modifier.weight(1f).fillMaxHeight()); Photo(3, Modifier.weight(1f).fillMaxHeight()) }
                }
            }
            Print(8f, 36, 14) {
                Photo(0, Modifier.fillMaxSize())
                Box(Modifier.align(Alignment.Center).size(42.dp).background(Color.White.copy(.92f), CircleShape), Alignment.Center) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(28.dp), Ink) }
            }
        }
    }
}

/** Family photos to make something of. Android's own picker only knows the phone's. */
@Composable
fun ChooseScreen(vm: GalleryVM, onBack: () -> Unit) {
    val photos = remember(vm.family) { vm.family.orEmpty().filter { !it.isVideo } }
    val albums = remember(photos, vm.info) { vm.info?.albums.orEmpty().filter { a -> photos.any { it.albumId == a.id } } }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val shown = remember(photos, album) { if (album == null) photos else photos.filter { it.albumId == album } }
    BackHandler { if (selected.isEmpty()) onBack() else selected = emptySet() }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val header: @Composable () -> Unit = {
            Column {
                Header(tr("Choose photos", "फ़ोटो चुनें"), tr("Up to $MAX_PHOTOS, from your family", "परिवार की, $MAX_PHOTOS तक"), onBack)
                if (albums.isNotEmpty()) Tabs(listOf(Icons.Rounded.PhotoLibrary to tr("All", "सब")) + albums.map { Icons.Rounded.PhotoAlbum to it.name }, albums.indexOfFirst { it.id == album } + 1) { album = albums.getOrNull(it - 1)?.id }
            }
        }
        if (photos.isEmpty()) Column {
            header()
            if (vm.family == null && vm.familyError == null) Text(tr("Getting family photos", "परिवार की फ़ोटो ला रहे हैं"), Modifier.padding(18.dp))
            else Empty(if (vm.family == null) tr("Can't open family photos", "परिवार की फ़ोटो नहीं खुलीं") else tr("No family photos yet", "अभी परिवार की कोई फ़ोटो नहीं"), vm.familyError ?: tr("Send some from the Phone tab first.", "पहले फ़ोन टैब से कुछ भेजें।"), 3)
        } else MediaGrid(shown, selected, { selected = it }, { i, _ -> selected = setOf(i.id) }, state = key(album) { rememberLazyListState() }, header = header)
        Selection(selected.size, { selected = emptySet() }) {
            BigButton(tr("Make a collage or video", "कोलाज या वीडियो बनाएँ"), Modifier.weight(1f), Icons.Rounded.AutoAwesomeMotion, Kind.Marigold, height = 50.dp) { vm.create(photos.filter { it.id in selected }) }
        }
    }
}

/** The nearest birthday or anniversary, as a leaf torn from a calendar. */
@Composable
private fun NextDay(vm: GalleryVM, open: () -> Unit) {
    val today = LocalDate.now()
    val day = vm.info?.days?.minByOrNull { it.next(today) }
    val date = day?.next(today)
    val c = MaterialTheme.colorScheme
    Row(Modifier.padding(top = 10.dp).fillMaxWidth().clickable(role = Role.Button, onClick = open).padding(horizontal = 18.dp, vertical = 10.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.size(70.dp, 78.dp).shadow(6.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(Color.White), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(date?.format(DateTimeFormatter.ofPattern("MMM", Prefs.locale)).orEmpty(), Modifier.fillMaxWidth().background(Color(0xFFF2562F)).padding(vertical = 3.dp), Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                if (date != null) Text("${date.dayOfMonth}", color = Ink, style = MaterialTheme.typography.headlineMedium) else Icon(Icons.Rounded.Cake, null, Modifier.size(32.dp), Ink)
            }
        }
        Column(Modifier.weight(1f)) {
            if (day == null || date == null) {
                Text(tr("Never miss a birthday", "कोई जन्मदिन न छूटे"), style = MaterialTheme.typography.titleLarge)
                Text(tr("Add one and the whole family is told that morning", "जोड़ें, उस सुबह पूरे परिवार को ख़बर मिलेगी"), color = c.onSurfaceVariant)
            } else {
                val left = ChronoUnit.DAYS.between(today, date).toInt()
                Text(if (day.birthday) tr("${day.name}'s birthday", "${day.name} का जन्मदिन") else tr("${day.name}'s anniversary", "${day.name} की सालगिरह"), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(when (left) { 0 -> tr("Today", "आज"); 1 -> tr("Tomorrow", "कल"); else -> tr("In $left days", "$left दिन बाद") }, color = c.onSurfaceVariant)
            }
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.onSurfaceVariant)
    }
}

/** The family's own tree, cropped to its crown. */
@Composable
private fun TreeStrip(vm: GalleryVM, modifier: Modifier, open: () -> Unit) = Box(modifier.height(150.dp).clip(RoundedCornerShape(30.dp)).background(Pink).clickable(role = Role.Button, onClick = open)) {
    val context = LocalContext.current
    val tree = vm.info?.tree.orEmpty().ifEmpty { sample }
    val faces = rememberFaces(vm.info)
    val poster = remember(tree, faces) { Poster(context, tree, faces, "", papers[1]) }
    Canvas(Modifier.fillMaxSize()) {
        val s = size.width / 520f
        val (x, y) = poster.at[vm.info?.me?.let { me -> tree.find { it.memberId == me }?.id } ?: tree[tree.size / 2].id] ?: return@Canvas
        drawIntoCanvas { val n = it.nativeCanvas; n.save(); n.clipRect(0f, 0f, size.width, size.height); n.translate(size.width / 2 - x * s, size.height * .24f - y * s); n.scale(s, s); poster.draw(n, frame = false); n.restore() }
    }
    Text(tr("Family tree", "परिवार का पेड़"), Modifier.align(Alignment.BottomStart).padding(10.dp).background(Ink, CircleShape).padding(horizontal = 14.dp, vertical = 7.dp), Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
}
/** Until there is a tree. */
private val sample = listOf("a" to null, "b" to "a", "c" to "a", "d" to "a").map { (id, p) -> Relative(id, " ", null, null, null, p, null, null, 0, "") }

/** A drawn town, not a real place. */
@Composable
private fun MapStrip(modifier: Modifier, open: () -> Unit) = Box(modifier.height(150.dp).clip(RoundedCornerShape(30.dp)).background(Mint).clickable(role = Role.Button, onClick = open)) {
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        fun line(vararg p: Float) = Path().apply { moveTo(p[0] * w, p[1] * h); cubicTo(p[2] * w, p[3] * h, p[4] * w, p[5] * h, p[6] * w, p[7] * h) }
        drawPath(line(.3f, -.1f, .5f, .5f, .75f, .1f, 1.05f, .75f), Color(0xFF8FA0FF), style = Stroke(26.dp.toPx()))
        val road = Color.White.copy(.85f)
        drawPath(line(-.05f, .35f, .3f, .2f, .6f, .95f, 1.05f, .3f), road, style = Stroke(7.dp.toPx()))
        drawPath(line(.45f, 1.1f, .5f, .6f, .75f, .6f, .8f, -.1f), road, style = Stroke(7.dp.toPx()))
        drawPath(line(.12f, -.1f, .2f, .3f, .1f, .5f, .22f, 1.1f), road, style = Stroke(4.dp.toPx()))
        pin(Offset(.55f * w, .5f * h), Color(0xFFF2562F), 1f); pin(Offset(.83f * w, .62f * h), Marigold, 1.25f); pin(Offset(.24f * w, .42f * h), Cobalt, .85f)
    }
    Text(tr("Photo map", "नक़्शे पर फ़ोटो"), Modifier.align(Alignment.BottomStart).padding(10.dp).background(Ink, CircleShape).padding(horizontal = 14.dp, vertical = 7.dp), Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
}
private fun DrawScope.pin(tip: Offset, color: Color, k: Float) {
    val r = 13.dp.toPx() * k
    val top = tip - Offset(0f, r * 1.9f)
    drawPath(Path().apply { moveTo(top.x - r * .86f, top.y + r * .5f); lineTo(tip.x, tip.y); lineTo(top.x + r * .86f, top.y + r * .5f); close() }, color)
    drawCircle(color, r, top); drawCircle(Color.White, r * .42f, top)
}

@Composable
private fun Line(icon: ImageVector, title: String, text: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp, vertical = 13.dp), Arrangement.spacedBy(20.dp), Alignment.CenterVertically,
) {
    Icon(icon, null, Modifier.size(26.dp), MaterialTheme.colorScheme.onSurface)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
