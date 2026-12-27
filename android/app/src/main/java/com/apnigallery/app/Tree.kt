package com.apnigallery.app

import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.*
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStream
import java.time.LocalDate
import kotlin.math.roundToInt

/** Someone in the family tree, with or without a phone of their own. */
data class Relative(val id: String, val name: String, val born: Int?, val died: Int?, val memberId: String?, val parent1: String?, val parent2: String?, val partner: String?, val photo: Long, val ownerId: String) {
    val parents get() = listOfNotNull(parent1, parent2)
    /** So pictures and the face search treat them like anyone else. */
    fun asMember(f: Family?): Member = f?.members?.find { it.id == memberId } ?: Member("t:$id", name, false, true, photo)
}

/** The pictures of everyone in the tree, by who they are. */
@Composable
fun rememberFaces(info: Family?): Map<String, Bitmap> {
    val context = LocalContext.current
    val wanted = info?.tree.orEmpty().map { it.id to it.asMember(info) }.filter { it.second.photo > 0 }
    val faces by produceState(emptyMap<String, Bitmap>(), wanted) {
        value = wanted.map { (id, m) -> async { (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(m.picture).size(600).allowHardware(false).build()) as? SuccessResult)?.let { id to it.image.toBitmap() } } }.awaitAll().filterNotNull().toMap()
    }
    return faces
}

@Composable
fun TreeScreen(vm: GalleryVM, open: OpenItem, share: (Uri, String) -> Unit, onBack: () -> Unit) {
    val info = vm.info
    val tree = info?.tree.orEmpty()
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val who = tree.find { it.id == chosen }
    var adding by remember { mutableStateOf<Relative?>(null) }
    var editing by remember { mutableStateOf<Relative?>(null) }
    var printing by rememberSaveable { mutableStateOf(false) }
    var title by remember { mutableStateOf(Prefs.treeTitle) }
    var paper by remember { mutableIntStateOf(Prefs.treePaper) }
    var vine by remember { mutableStateOf(Prefs.vine) }
    var pictureOf by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> val r = vm.info?.tree?.find { it.id == pictureOf }; if (uri != null && r != null) vm.choosing = Choosing(uri, r.asMember(vm.info)) }
    BackHandler { if (chosen != null) chosen = null else onBack() }
    val faces = rememberFaces(info)
    val poster = remember(tree, faces, title, paper, vine, Prefs.hindi) {
        val name = title.trim().ifEmpty { tr("Our family", "हमारा परिवार") }
        if (vine) Vine(context, tree, faces, name, vinePapers[paper]) else Poster(context, tree, faces, name, papers[paper])
    }

    Column(Modifier.fillMaxSize().background(c.background)) {
        Header(tr("Family tree", "परिवार का पेड़"), if (tree.isEmpty()) null else tr("Tap someone to open them", "किसी को छूकर खोलें"), onBack) {
            if (tree.isNotEmpty()) Tile(Icons.Rounded.Print, tr("Print or send", "छापें या भेजें"), fill = Marigold, on = Ink) { chosen = null; printing = true }
        }
        if (info == null) Empty(tr("Join your family first", "पहले परिवार से जुड़ें"), tr("The tree is shared with everyone in the Family tab.", "यह पेड़ परिवार में सबको दिखता है।"), 2)
        else if (tree.isEmpty()) Empty(
            tr("Start with yourself", "ख़ुद से शुरू करें"), tr("Then add your parents, brothers and sisters, and children. The whole family sees the tree and can add to it.", "फिर माता-पिता, भाई-बहन और बच्चे जोड़ें। पूरा परिवार इसे देखेगा और इसमें जोड़ सकेगा।"), 2, tr("Add me", "मुझे जोड़ें"),
        ) { vm.act(null) { Api.call("POST", "/tree", JSONObject().put("name", info.members.find { it.id == info.me }?.name ?: "?").put("member_id", info.me)) } }
        if (tree.isNotEmpty()) Slider(listOf(Icons.Rounded.Park to tr("Tree", "पेड़"), Icons.Rounded.Spa to tr("Vine", "बेल")), if (vine) 1 else 0, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), 50.dp) { chosen = null; vine = it == 1; Prefs.vine = vine }
        if (info != null && tree.isNotEmpty()) Box(Modifier.weight(1f).fillMaxWidth()) {
            key(vine) { Table(poster, who?.id, tree.find { it.memberId == info.me }?.id) { chosen = it } }
            var last by remember { mutableStateOf(who) }
            if (who != null) last = who // keep the words while the panel slides away
            androidx.compose.animation.AnimatedVisibility(who != null, Modifier.align(Alignment.BottomCenter), slideInVertically(spring(.8f, 380f)) { it } + fadeIn(), slideOutVertically { it } + fadeOut()) {
                last?.let { r -> Box(Modifier.navigationBarsPadding()) { About(r, info, vm, open, { adding = r }, { editing = r }) { pictureOf = r.id; pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) } } }
            }
        }
    }
    if (printing) PrintSheet(vm, poster, title, { title = it.take(40); Prefs.treeTitle = title }, paper, { paper = it; Prefs.treePaper = it }, share) { printing = false }
    adding?.let { of ->
        val free = buildList {
            if (of.parents.size < 2) add("parent" to tr("Parent", "माता या पिता"))
            if (of.partner == null) add("partner" to tr("Husband or wife", "पति या पत्नी"))
            add("child" to tr("Child", "बच्चा"))
            if (of.parents.isNotEmpty()) add("sibling" to tr("Brother or sister", "भाई या बहन"))
        }
        PersonSheet(tr("Add to ${of.name}", "${of.name} से जोड़ें"), null, free, info!!, { adding = null }) { o, relation ->
            adding = null
            vm.act(null) { Api.call("POST", "/tree", o.put("of", of.id).put("relation", relation)) }
        }
    }
    editing?.let { r ->
        PersonSheet(tr("Change ${r.name}", "${r.name} को बदलें"), r, emptyList(), info!!, { editing = null }, if (info.isAdmin || r.ownerId == info.me) ({ editing = null; chosen = null; vm.act(null) { Api.call("DELETE", "/tree/${r.id}") } }) else null) { o, _ ->
            editing = null
            vm.act(null) { Api.call("PATCH", "/tree/${r.id}", o) }
        }
    }
}

/** The poster on the table: drag it, pinch it, tap a person. */
@Composable
private fun Table(poster: Poster, chosen: String?, me: String?, choose: (String?) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
    val density = LocalDensity.current
    val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat()
    val side = with(density) { 10.dp.toPx() }; val foot = with(density) { 40.dp.toPx() }
    val fit = minOf((w - 2 * side) / poster.width, (h - side - foot) / poster.height)
    // Big families start close enough to read a name, around yourself
    val start = with(density) { if (fit >= .48.dp.toPx()) fit else .62.dp.toPx() }
    fun centred(s: Float, x: Float, y: Float, at: Float = .5f) = Offset(w / 2 - x * s, h * at - y * s)
    fun kept(o: Offset, s: Float): Offset {
        val pw = poster.width * s; val ph = poster.height * s
        val x = if (pw <= w) (w - pw) / 2 else o.x.coerceIn(w - pw - side, side)
        val y = if (ph <= h - foot) (h - foot - ph) / 2 + side / 2 else o.y.coerceIn(h - ph - foot, side)
        return Offset(x, y)
    }
    var scale by remember(poster.width, poster.height, w, h) { mutableFloatStateOf(start) }
    var off by remember(poster.width, poster.height, w, h) { mutableStateOf((poster.at[me] ?: (poster.width / 2 to poster.height / 2)).let { (x, y) -> kept(centred(start, x, y), start) }) }
    val grown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grown.animateTo(1f, tween(1900, easing = LinearOutSlowInEasing)) }
    LaunchedEffect(chosen) {
        val (x, y) = poster.at[chosen] ?: run {
            val from = off; val to = kept(off, scale); if (to != from) Animatable(0f).animateTo(1f, spring(1f, 300f)) { off = lerp(from, to, value) }
            return@LaunchedEffect
        }
        val from = off; val s0 = scale; val s1 = maxOf(scale, start, with(density) { .8.dp.toPx() }); val to = centred(s1, x, y, .3f)
        Animatable(0f).animateTo(1f, spring(1f, 260f)) { scale = s0 + (s1 - s0) * value; off = lerp(from, to, value) }
    }
    val isChosen by rememberUpdatedState(chosen)
    Box(
        Modifier.fillMaxSize().pointerInput(poster.width, poster.height, w, h) {
            detectTransformGestures { at, move, zoom, _ ->
                val s = (scale * zoom).coerceIn(fit, fit * 8)
                val o = at - (at - off) * (s / scale) + move
                off = if (isChosen == null) kept(o, s) else o; scale = s
            }
        }.pointerInput(poster.width, poster.height, w, h) {
            detectTapGestures(onDoubleTap = { at -> val s = if (scale > fit * 1.3f) fit else fit * 2.4f; off = kept(at - (at - off) * (s / scale), s); scale = s }) { choose(null) }
        },
    ) {
        // Drawn once and moved as a layer, so dragging stays smooth
        val pw = with(density) { poster.width.toDp() }; val ph = with(density) { poster.height.toDp() }
        Canvas(Modifier.align(Alignment.TopStart).wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(pw, ph).graphicsLayer { transformOrigin = TransformOrigin(0f, 0f); scaleX = scale; scaleY = scale; translationX = off.x; translationY = off.y; shadowElevation = 12.dp.toPx(); clip = true; shape = RoundedCornerShape(6f) }) {
            drawIntoCanvas { poster.draw(it.nativeCanvas, grown.value) }
        }
        val ring by animateFloatAsState(if (chosen == null) 0f else 1f, spring(.6f, 400f), label = "ring")
        poster.tree.forEach { r ->
            val (x, y) = poster.at[r.id] ?: return@forEach
            Box(
                Modifier.offset { IntOffset((off.x + (x - 50f) * scale).roundToInt(), (off.y + (y - 50f) * scale).roundToInt()) }
                    .size(with(density) { (100f * scale).toDp() }, with(density) { (140f * scale).toDp() })
                    .drawBehind { if (r.id == chosen) drawPath(poster.outline(50f * scale, 50f * scale, 53f * scale * (.9f + .1f * ring)).asComposePath(), Marigold, style = Stroke(6f * scale)) }
                    .semantics { contentDescription = r.name }.selectable(r.id == chosen, remember { MutableInteractionSource() }, null, role = Role.Button) { choose(r.id) },
            )
        }
    }
}

@Composable
private fun PrintSheet(vm: GalleryVM, poster: Poster, title: String, onTitle: (String) -> Unit, paper: Int, onPaper: (Int) -> Unit, share: (Uri, String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val name = title.trim().ifEmpty { "Family tree" }.replace(Regex("[/\\\\:*?\"<>|]"), "_")
    fun make(mime: String, write: (OutputStream) -> Unit) = scope.launch {
        busy = true
        try {
            val uri = withContext(Dispatchers.Default) { download(context, name + if (mime == "application/pdf") ".pdf" else ".jpg", mime) { write(it) } }
            onClose(); vm.say(tr("Saved in Downloads", "डाउनलोड में सेव हो गया")); share(uri, mime)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.w("ApniGallery", "Tree not saved", e); vm.say(tr("Could not save it. Check free space on the phone.", "सेव नहीं हुआ। फ़ोन में ख़ाली जगह देखें।"))
        } finally { busy = false }
    }
    Sheet(onClose) {
        Text(tr("Print or send", "छापें या भेजें"), style = MaterialTheme.typography.headlineSmall)
        Canvas(Modifier.padding(vertical = 16.dp).align(Alignment.CenterHorizontally).heightIn(max = 300.dp).aspectRatio(poster.width / poster.height).shadow(10.dp)) {
            drawIntoCanvas { val n = it.nativeCanvas; n.save(); n.clipRect(0f, 0f, size.width, size.height); n.scale(size.width / poster.width, size.width / poster.width); poster.draw(n); n.restore() }
        }
        Chips((if (poster is Vine) vinePapers else papers).map { tr(it.en, it.hi) }, paper, onPaper)
        Field(title, onTitle, tr("Family name, for example Sharma family", "परिवार का नाम, जैसे शर्मा परिवार"), Modifier.padding(top = 14.dp), keyboard = KeyboardOptions(KeyboardCapitalization.Words))
        BigButton(tr("PDF for printing", "छापने के लिए PDF"), Modifier.fillMaxWidth().padding(top = 16.dp), Icons.Rounded.Print, Kind.Marigold, busy = busy) {
            make("application/pdf") { out ->
                // Lines and letters stay lines and letters, so the print is sharp at any size
                val long = 1191; val short = 842; val flat = poster.width > poster.height
                val pdf = PdfDocument()
                try {
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(if (flat) long else short, if (flat) short else long, 1).create())
                    val s = page.info.pageWidth / poster.width; page.canvas.scale(s, s); poster.draw(page.canvas); pdf.finishPage(page); pdf.writeTo(out)
                } finally { pdf.close() }
            }
        }
        BigButton(tr("Send as a picture", "तस्वीर बनाकर भेजें"), Modifier.fillMaxWidth().padding(top = 10.dp), Icons.Rounded.Share, Kind.Quiet, enabled = !busy) {
            make("image/jpeg") { out ->
                val s = 3508f / maxOf(poster.width, poster.height)
                val b = Bitmap.createBitmap((poster.width * s).toInt(), (poster.height * s).toInt(), Bitmap.Config.ARGB_8888)
                poster.draw(android.graphics.Canvas(b).apply { scale(s, s) }); b.compress(Bitmap.CompressFormat.JPEG, 93, out); b.recycle()
            }
        }
        Text(tr("A3 looks best on a wall. A4 works too.", "दीवार के लिए A3 सबसे अच्छा है। A4 भी चलेगा।"), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun About(r: Relative, info: Family, vm: GalleryVM, open: OpenItem, add: () -> Unit, edit: () -> Unit, picture: () -> Unit) {
    val context = LocalContext.current
    val looking by Faces.state.collectAsStateWithLifecycle()
    val m = r.asMember(info)
    val photos by produceState<List<Item>>(emptyList(), r, m.photo, vm.family, vm.local, looking.version, Prefs.faces) {
        val all = (vm.family.orEmpty() + vm.local.orEmpty()).filter { !it.isVideo }
        value = Faces.photosOf(context, m, all).ifEmpty { Faces.photosOf(context, r.name, all) }.sortedByDescending { it.taken }
    }
    val mayPicture = r.memberId == null || info.isAdmin || r.memberId == info.me
    Column(Modifier.padding(14.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(30.dp)).padding(18.dp), Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val age = LocalDate.now().year
                val years = when {
                    r.born != null && r.died != null -> "${r.born} – ${r.died}"
                    r.died != null -> tr("Died ${r.died}", "निधन ${r.died}")
                    r.born != null -> tr("Born ${r.born}, about ${age - r.born}", "जन्म ${r.born}, क़रीब ${age - r.born} साल")
                    else -> null
                }
                if (years != null) Text(years, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (mayPicture) Tile(Icons.Rounded.PhotoCamera, tr("Choose a picture of ${r.name}", "${r.name} की फ़ोटो चुनें"), onClick = picture)
            Tile(Icons.Rounded.Edit, tr("Change ${r.name}", "${r.name} को बदलें"), onClick = edit)
        }
        if (photos.isNotEmpty()) {
            Text(counts(photos), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                photos.take(30).forEach { i -> AsyncImage(i.thumb, format(i.taken, "d MMMM yyyy"), Modifier.size(92.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant).clickable { open(photos, i, false, Offset.Unspecified) }, contentScale = ContentScale.Crop) }
            }
        } else Text(
            when {
                !Prefs.faces -> tr("Turn on People in the More tab to see their photos here.", "इनकी फ़ोटो यहाँ देखने के लिए और टैब में लोग चालू करें।")
                m.photo == 0L -> tr("Add a picture of them, and their photos show up here.", "इनकी एक फ़ोटो लगाएँ, फिर इनकी सारी फ़ोटो यहाँ दिखेंगी।")
                looking.left > 0 -> tr("Looking for their photos", "इनकी फ़ोटो ढूँढ रहे हैं")
                else -> tr("Not in any photo yet", "अभी किसी फ़ोटो में नहीं")
            }, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BigButton(tr("Add a relative", "रिश्तेदार जोड़ें"), Modifier.fillMaxWidth(), Icons.Rounded.PersonAdd, Kind.Marigold, onClick = add)
    }
}

@Composable
private fun PersonSheet(title: String, start: Relative?, relations: List<Pair<String, String>>, info: Family, onClose: () -> Unit, onRemove: (() -> Unit)? = null, onOk: (JSONObject, String) -> Unit) {
    var relation by remember { mutableStateOf(relations.firstOrNull()?.first.orEmpty()) }
    var name by remember { mutableStateOf(start?.name.orEmpty()) }
    var born by remember { mutableStateOf(start?.born?.toString().orEmpty()) }
    var died by remember { mutableStateOf(start?.died?.toString().orEmpty()) }
    var member by remember { mutableStateOf(start?.memberId) }
    var removing by remember { mutableStateOf(false) }
    val now = LocalDate.now().year
    fun bad(y: String) = y.isNotEmpty() && (y.toIntOrNull() ?: 0) !in 1700..now
    val order = born.toIntOrNull()?.let { b -> died.toIntOrNull()?.let { it < b } } == true
    val taken = info.tree.mapNotNull { it.memberId }
    val members = info.members.filter { it.active && (it.id !in taken || it.id == start?.memberId) }
    Sheet(onClose) {
        Text(title, Modifier.padding(bottom = 14.dp), style = MaterialTheme.typography.headlineSmall)
        if (relations.isNotEmpty()) Chips(relations.map { it.second }, relations.indexOfFirst { it.first == relation }) { relation = relations[it].first }
        if (members.isNotEmpty()) {
            Text(tr("Do they use this app?", "क्या ये यह ऐप चलाते हैं?"), Modifier.padding(top = 14.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall)
            Chips(listOf(tr("No", "नहीं")) + members.map { it.name }, members.indexOfFirst { it.id == member } + 1) { i -> val m = members.getOrNull(i - 1); member = m?.id; if (m != null && name.isBlank()) name = m.name }
        }
        Field(name, { name = it.take(60) }, tr("Name", "नाम"), Modifier.padding(top = 14.dp), keyboard = KeyboardOptions(KeyboardCapitalization.Words))
        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            val digits = KeyboardOptions(keyboardType = KeyboardType.Number)
            Field(born, { v -> born = v.filter { it in '0'..'9' }.take(4) }, tr("Year of birth", "जन्म का साल"), Modifier.weight(1f), if (born.length == 4 && bad(born)) tr("Check the year", "साल देखें") else null, keyboard = digits)
            Field(died, { v -> died = v.filter { it in '0'..'9' }.take(4) }, tr("Year of death", "निधन का साल"), Modifier.weight(1f), if (died.length == 4 && (bad(died) || order)) tr("Check the year", "साल देखें") else null, keyboard = digits)
        }
        Text(tr("Leave a year empty if you don't know it.", "साल न पता हो तो ख़ाली छोड़ दें।"), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        BigButton(tr("Save", "सेव करें"), Modifier.fillMaxWidth().padding(top = 16.dp), kind = Kind.Marigold, enabled = name.isNotBlank() && !bad(born) && !bad(died) && !order) {
            onOk(JSONObject().put("name", name.trim()).put("born", born.toIntOrNull() ?: JSONObject.NULL).put("died", died.toIntOrNull() ?: JSONObject.NULL).put("member_id", member ?: JSONObject.NULL), relation)
        }
        if (onRemove != null) BigButton(tr("Take out of the tree", "पेड़ से हटाएँ"), Modifier.fillMaxWidth().padding(top = 10.dp), Icons.Rounded.Delete, Kind.Quiet) { removing = true }
    }
    if (removing) Confirm(tr("Take ${start?.name} out?", "${start?.name} को हटाएँ?"), tr("Everyone in the family will stop seeing them in the tree. Relatives stay, but lose their link through this person. No photo is deleted.", "परिवार में किसी को ये पेड़ में नहीं दिखेंगे। रिश्तेदार रहेंगे, पर इनसे जुड़ी कड़ी टूट जाएगी। कोई फ़ोटो नहीं हटेगी।"), tr("Take out", "हटाएँ"), { removing = false }) { removing = false; onRemove?.invoke() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(names: List<String>, chosen: Int, onChoose: (Int) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    names.forEachIndexed { i, n ->
        val on = i == chosen
        Text(n, Modifier.clip(RoundedCornerShape(if (on) 22.dp else 14.dp)).background(if (on) Mint else MaterialTheme.colorScheme.surfaceVariant).selectable(on, role = Role.RadioButton) { onChoose(i) }.padding(16.dp, 12.dp), if (on) Ink else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
    }
}
