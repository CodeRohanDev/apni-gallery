package com.apnigallery.app

import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import org.json.JSONObject
import androidx.compose.ui.focus.focusRequester
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyScreen(vm: GalleryVM, open: OpenItem, share: (List<Item>) -> Unit, people: () -> Unit, settings: () -> Unit) {
    val info = vm.info
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var person by rememberSaveable { mutableStateOf<String?>(null) }
    var album by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var moving by remember { mutableStateOf<List<Item>?>(null) }
    var deleting by remember { mutableStateOf<List<Item>?>(null) }
    var naming by remember { mutableStateOf<Album?>(null) } // id "" = a new one
    var dropping by remember { mutableStateOf<Album?>(null) }
    val scope = rememberCoroutineScope()
    val portrait = androidx.activity.compose.rememberLauncherForActivityResult(PickVisualMedia()) { uri -> val m = info?.members?.find { it.id == person }; if (uri != null && m != null) vm.choosing = Choosing(uri, m) }
    val add = androidx.activity.compose.rememberLauncherForActivityResult(PickMultipleVisualMedia(100)) { uris -> if (uris.isNotEmpty()) vm.receive(uris, album) }

    val family = vm.family
    // Everyone in the family, and whoever left but whose photos stayed
    val sharers = remember(info, family) { val ids = family.orEmpty().mapTo(HashSet()) { it.ownerId }; info?.members.orEmpty().filter { it.active || it.id in ids } }
    var sentBy by rememberSaveable { mutableStateOf(false) }
    val someone = info?.members?.find { it.id == person }
    val looking by Faces.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val inPhotos by produceState<List<Item>>(emptyList(), someone, family, looking.version, Prefs.faces) { value = someone?.let { Faces.photosOf(context, it, family.orEmpty()) }.orEmpty() }
    val trash = tab == 2
    val shown = remember(family, vm.familyTrash, tab, album, person, sentBy, inPhotos) {
        val all = family.orEmpty()
        when {
            album != null -> all.filter { it.albumId == album }
            tab == 1 -> emptyList()
            trash -> vm.familyTrash
            person != null -> if (sentBy) all.filter { it.ownerId == person } else inPhotos
            else -> all
        }
    }
    val chosen = remember(shown, selected) { if (selected.isEmpty()) emptyList() else shown.filter { it.id in selected } }
    val clear = { selected = emptySet() }
    val mayDelete = info != null && (info.isAdmin || chosen.all { it.ownerId == info.me })
    LaunchedEffect(chosen.isEmpty()) { vm.selecting = chosen.isNotEmpty() }
    DisposableEffect(Unit) { onDispose { vm.selecting = false } }
    BackHandler(selected.isNotEmpty() || album != null || tab != 0 || person != null) { if (selected.isNotEmpty()) clear() else if (album != null) album = null else if (tab != 0) tab = 0 else person = null }

    val header: @Composable () -> Unit = {
        Column {
            if (album != null) Header(info?.albums?.find { it.id == album }?.name ?: tr("Album", "एल्बम"), counts(shown), onBack = { album = null }) {
                val a = info?.albums?.find { it.id == album } ?: return@Header
                Tile(Icons.Rounded.AddPhotoAlternate, tr("Add photos", "फ़ोटो जोड़ें"), fill = Marigold, on = Ink) { add.launch(androidx.activity.result.PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) }
                Tile(Icons.Rounded.Edit, tr("Rename album", "एल्बम का नाम बदलें")) { naming = a }
                if (info.isAdmin || a.ownerId == info.me) Tile(Icons.Rounded.Delete, tr("Delete album", "एल्बम हटाएँ")) { dropping = a }
            }
            else {
                Header(tr("Family", "परिवार"), family?.let(::counts)) {
                    if (info != null) Tile(Icons.Rounded.Groups, tr("Family members", "परिवार के लोग"), fill = Marigold, on = Ink, onClick = people)
                    Tile(Icons.Rounded.Settings, tr("Settings", "सेटिंग"), onClick = settings)
                }
                Tabs(listOf(Icons.Rounded.PhotoLibrary to tr("All", "सब"), Icons.Rounded.PhotoAlbum to tr("Albums", "एल्बम"), Icons.Rounded.Delete to tr("Trash", "ट्रैश")), tab) { tab = it }
                if (tab == 1 && info != null) BigButton(tr("New album", "नया एल्बम"), Modifier.padding(start = 16.dp, top = 14.dp, bottom = 6.dp), Icons.Rounded.Add, Kind.Marigold, height = 50.dp) { naming = Album("", "", null) }
                if (tab == 0 && person == null) Today(vm, open)
                if (tab == 0 && person == null) LastMonth(vm)
                if (tab == 0 && person == null) Memories(family.orEmpty(), open)
                AnimatedVisibility(tab == 0 && sharers.size > 1, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 14.dp), Arrangement.spacedBy(4.dp)) {
                        sharers.forEach { m -> Face(m, info!!.nameOf(m.id), person == m.id) { person = if (person == m.id) null else m.id } }
                    }
                }
                if (tab == 0 && someone != null) Slider(
                    listOf(Icons.Rounded.Face to (if (someone.id == info?.me) tr("Photos of you", "आपकी फ़ोटो") else tr("Photos of ${someone.name}", "${someone.name} की फ़ोटो")), Icons.Rounded.Upload to (if (someone.id == info?.me) tr("Sent by you", "आपने भेजी") else tr("Sent by ${someone.name}", "${someone.name} ने भेजी"))),
                    if (sentBy) 1 else 0, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp), 50.dp,
                ) { sentBy = it == 1 }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(vm.refreshing && family != null, vm::refreshFamily, Modifier.fillMaxSize()) {
            when {
                family == null && vm.familyError != null -> Column(Modifier.verticalScroll(rememberScrollState())) {
                    header(); Empty(tr("Can't open family photos", "परिवार की फ़ोटो नहीं खुलीं"), vm.familyError!!, 6, tr("Try again", "फिर कोशिश करें"), vm::refreshFamily)
                }
                family == null || info == null -> { header(); CircularProgressIndicator(Modifier.align(Alignment.Center), LocalAccent.current.fill) }
                tab == 1 && album == null && info.albums.isNotEmpty() -> Covers(header, info.albums.size) { i ->
                    val a = info.albums[i]
                    Cover(a.name, remember(family, a) { family.filter { it.albumId == a.id } }, i * 3) { album = a.id }
                }
                shown.isEmpty() -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 120.dp)) {
                    header()
                    when {
                        trash -> Empty(tr("Trash is empty", "ट्रैश ख़ाली है"), tr("Deleted photos stay here for 30 days, then they are gone.", "हटाई हुई फ़ोटो 30 दिन यहाँ रहती हैं, फिर मिट जाती हैं।"), 4)
                        tab == 1 && album == null -> Empty(tr("No albums yet", "अभी कोई एल्बम नहीं"), tr("Make one for Diwali, a trip or a wedding. Everyone can add photos to it.", "दिवाली, सफ़र या शादी का एल्बम बनाएँ। सब लोग उसमें फ़ोटो डाल सकते हैं।"), 6)
                        someone != null && sentBy -> Empty(tr("Nothing sent yet", "अभी कुछ नहीं भेजा"), tr("What they send shows up here.", "वे जो भेजेंगे, यहाँ दिखेगा।"), 3)
                        someone != null && someone.photo == 0L -> Empty(
                            tr("Add a picture first", "पहले एक फ़ोटो लगाएँ"), if (info.isAdmin || someone.id == info.me) tr("Then the app can find them in family photos.", "फिर ऐप परिवार की फ़ोटो में इन्हें ढूँढ पाएगा।") else tr("${someone.name} or the admin can add it, on the Family members page.", "${someone.name} या एडमिन इसे परिवार के लोग पेज पर लगा सकते हैं।"), 2,
                            if (info.isAdmin || someone.id == info.me) tr("Choose a photo", "फ़ोटो चुनें") else null,
                        ) { portrait.launch(androidx.activity.result.PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
                        someone != null && !Prefs.faces -> Empty(tr("Find photos by face", "चेहरे से फ़ोटो खोजें"), tr("Your phone looks at the photos itself. Nothing about faces is sent anywhere.", "फ़ोन ख़ुद फ़ोटो देखता है। चेहरों की कोई जानकारी कहीं नहीं जाती।"), 2, tr("Turn on", "चालू करें")) { Prefs.chooseFaces(true); vm.lookForFaces() }
                        someone != null -> Empty(if (looking.family > 0) tr("Looking, ${looking.family} photos left", "ढूँढ रहे हैं, ${looking.family} फ़ोटो बाक़ी") else tr("Not in any family photo yet", "अभी परिवार की किसी फ़ोटो में नहीं"), tr("New photos are checked as they arrive.", "नई फ़ोटो आते ही देखी जाती हैं।"), 2)
                        album != null -> Empty(tr("This album is empty", "यह एल्बम ख़ाली है"), tr("Add photos from your phone. Everyone in the family can add to it.", "अपने फ़ोन से फ़ोटो जोड़ें। परिवार का हर कोई इसमें जोड़ सकता है।"), 2, tr("Add photos", "फ़ोटो जोड़ें")) { add.launch(androidx.activity.result.PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) }
                        else -> Empty(tr("Send the first photo", "पहली फ़ोटो भेजें"), tr("In the Phone tab, press and hold a photo, then tap Family.", "फ़ोन टैब में किसी फ़ोटो को दबाकर रखें, फिर परिवार को दबाएँ।"), 3)
                    }
                }
                else -> MediaGrid(
                    shown, selected, { selected = it }, { item, at -> open(shown, item, trash, at) },
                    state = key(tab, album, person, sentBy) { rememberLazyListState() }, who = { info.nameOf(it.ownerId) }, header = header,
                )
            }
        }
        Selection(chosen.size, clear, { if (!trash) Tile(Icons.Rounded.AutoAwesomeMotion, tr("Make a collage or video", "कोलाज या वीडियो बनाएँ"), fill = Pink, on = Ink) { vm.create(chosen); clear() } }) {
            if (trash) {
                if (mayDelete) BigButton(tr("Restore", "वापस लाएँ"), Modifier.weight(1f), Icons.Rounded.RestoreFromTrash, height = 50.dp) { vm.restoreFamily(chosen); clear() }
                else Text(tr("Only the sender or admin can restore", "सिर्फ़ भेजने वाला या एडमिन वापस ला सकता है"), Modifier.padding(14.dp))
            } else {
                BigButton(tr("Save", "सेव करें"), Modifier.weight(1f), Icons.Rounded.Download, height = 50.dp) { vm.save(chosen); clear() }
                Tile(Icons.Rounded.Share, tr("Share", "शेयर")) { share(chosen); clear() }
                Tile(Icons.Rounded.PhotoAlbum, tr("Add to album", "एल्बम में डालें")) { moving = chosen; clear() }
                if (mayDelete) Tile(Icons.Rounded.Delete, tr("Delete", "हटाएँ")) { deleting = chosen; clear() }
            }
        }
    }
    moving?.let { m -> AlbumSheet(vm, m, false, { moving = null }) { id, _, _ -> vm.move(m, id); moving = null } }
    naming?.let { a ->
        NameSheet(if (a.id.isEmpty()) tr("New album", "नया एल्बम") else tr("Rename album", "एल्बम का नाम बदलें"), a.name, tr("Album name", "एल्बम का नाम"), { naming = null }) { name ->
            naming = null
            if (a.id.isEmpty()) scope.launch { vm.createAlbum(name)?.let { album = it } } else vm.act(null) { Api.call("PATCH", "/albums/${a.id}", JSONObject().put("name", name)) }
        }
    }
    dropping?.let { a ->
        Confirm(tr("Delete the album ${a.name}?", "एल्बम ${a.name} हटाएँ?"), tr("Its photos stay in the family timeline.", "इसकी फ़ोटो परिवार की सूची में रहेंगी।"), tr("Delete album", "एल्बम हटाएँ"), { dropping = null }) { dropping = null; album = null; vm.act(null) { Api.call("DELETE", "/albums/${a.id}") } }
    }
    deleting?.let { d -> ConfirmTrash(d.size, { deleting = null }) { vm.trashFamily(d); deleting = null } }
}

@Composable
private fun Face(m: Member, name: String, on: Boolean, role: Role = Role.Tab, onClick: () -> Unit) = Column(
    Modifier.width(74.dp).clip(RoundedCornerShape(20.dp)).selectable(on, role = role, onClick = onClick).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
) {
    val ring by animateFloatAsState(if (on) 3f else 0f, label = "ring")
    Box {
        Box(Modifier.border(ring.dp, if (on) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape).padding(5.dp)) { Avatar(m, 52.dp) }
        if (on && role == Role.Checkbox) Icon(Icons.Rounded.CheckCircle, null, Modifier.align(Alignment.BottomEnd).background(MaterialTheme.colorScheme.surface, CircleShape))
    }
    Text(name, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun ConfirmTrash(count: Int, onCancel: () -> Unit, onOk: () -> Unit) = Confirm(
    if (count == 1) tr("Delete for the whole family?", "पूरे परिवार के लिए हटाएँ?") else tr("Delete $count for the whole family?", "$count को पूरे परिवार के लिए हटाएँ?"),
    tr("You can restore it from Trash for 30 days. Copies on people's phones are not touched.", "30 दिन तक ट्रैश से वापस ला सकते हैं। फ़ोन में रखी कॉपी वैसी ही रहेगी।"),
    tr("Delete", "हटाएँ"), onCancel, onOk,
)

/** Choose an album; also the last step before sending. */
@Composable
fun AlbumSheet(vm: GalleryVM, items: List<Item>, sending: Boolean, onClose: () -> Unit, onOk: (String?, wifiOnly: Boolean, viewers: List<String>?) -> Unit) {
    var album by remember { mutableStateOf(if (sending) vm.sendAlbum else items.map { it.albumId }.distinct().singleOrNull()) }
    var name by remember { mutableStateOf("") }
    var wifi by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var some by remember { mutableStateOf(false) }
    var viewers by remember { mutableStateOf(emptySet<String>()) }
    val others = vm.info?.let { f -> f.members.filter { it.active && it.id != f.me } }.orEmpty()
    val scope = rememberCoroutineScope()
    Sheet(onClose) {
        Text(if (sending) tr("Send ${items.size} to family", "${items.size} परिवार को भेजें") else tr("Add to album", "एल्बम में डालें"), style = MaterialTheme.typography.headlineSmall)
        if (sending && others.isNotEmpty()) {
            Slider(listOf(Icons.Rounded.Groups to tr("Everyone", "सब लोग"), Icons.Rounded.Lock to tr("Only some", "कुछ लोग")), if (some) 1 else 0, Modifier.fillMaxWidth().padding(top = 16.dp), 50.dp) { some = it == 1 }
            AnimatedVisibility(some) {
                Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
                    others.forEach { m -> Face(m, m.name, m.id in viewers, Role.Checkbox) { viewers = if (m.id in viewers) viewers - m.id else viewers + m.id } }
                }
            }
        }
        if (sending) Text(
            when {
                !some || others.isEmpty() -> tr("Everyone in the family can see and save it.", "परिवार के सब लोग इसे देख और सेव कर सकेंगे।")
                viewers.isEmpty() -> tr("Tap who should see it.", "जिन्हें दिखाना है उन्हें चुनें।")
                else -> tr("Only you and the people you chose will see it.", "सिर्फ़ आप और चुने हुए लोग देखेंगे।") + if (vm.info?.isAdmin == false) tr(" Not even the admin.", " एडमिन भी नहीं।") else ""
            }, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.padding(top = 18.dp, bottom = 16.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            (listOf(null) + vm.info?.albums.orEmpty()).forEachIndexed { i, a ->
                val on = album == a?.id && name.isBlank()
                val cover = remember(vm.family, a) { a?.let { x -> vm.family?.firstOrNull { it.albumId == x.id } } }
                Column(Modifier.width(92.dp).clip(RoundedCornerShape(22.dp)).selectable(on, role = Role.RadioButton) { album = a?.id; name = "" }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(92.dp).border(if (on) 3.dp else 0.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(22.dp)).padding(if (on) 6.dp else 0.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
                        when {
                            a == null -> Icon(Icons.Rounded.Block, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            cover != null -> coil3.compose.AsyncImage(cover.thumb, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            else -> Quilt(1, 1, Modifier.fillMaxSize(), i)
                        }
                    }
                    Text(a?.name ?: tr("No album", "कोई एल्बम नहीं"), Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Field(name, { name = it.take(60) }, tr("Or name a new album", "या नए एल्बम का नाम लिखें"))
        if (sending) Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).toggleable(wifi, role = Role.Switch) { wifi = it }.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("Wait for Wi-Fi", "Wi-Fi आने पर ही भेजें"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(wifi, null)
        }
        val limited = sending && some && others.isNotEmpty()
        BigButton(
            if (limited) tr("Send to ${viewers.size} ${if (viewers.size == 1) "person" else "people"}", "${viewers.size} लोगों को भेजें") else if (sending) tr("Send to family", "परिवार को भेजें") else tr("Save", "सेव करें"),
            Modifier.fillMaxWidth().padding(top = 16.dp), if (limited) Icons.Rounded.Lock else if (sending) Icons.Rounded.Groups else null, Kind.Marigold, enabled = !limited || viewers.isNotEmpty(), busy = busy,
        ) {
            busy = true
            scope.launch {
                val id = if (name.isBlank()) album else vm.createAlbum(name.trim())
                if (name.isBlank() || id != null) onOk(id, wifi, if (limited) viewers.toList() else null)
                busy = false
            }
        }
    }
}

@Composable
fun PeopleScreen(vm: GalleryVM, onBack: () -> Unit) {
    val info = vm.info
    val context = LocalContext.current
    var code by remember { mutableStateOf<Pair<String, String?>?>(null) } // code, existing member's name
    var removing by remember { mutableStateOf<Member?>(null) }
    var pictureOf by rememberSaveable { mutableStateOf<String?>(null) }
    val portrait = androidx.activity.compose.rememberLauncherForActivityResult(PickVisualMedia()) { uri -> val m = vm.info?.members?.find { it.id == pictureOf }; if (uri != null && m != null) vm.choosing = Choosing(uri, m) }
    BackHandler(onBack = onBack)
    if (info == null) { LaunchedEffect(Unit) { onBack() }; return }
    fun invite(m: Member?) = vm.act(null) {
        code = Api.call("POST", "/invites", JSONObject().apply { if (m != null) put("member_id", m.id) }).getString("code") to m?.name
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        val active = info.members.filter { it.active }
        Header(tr("Family members", "परिवार के लोग"), tr("${active.size} ${if (active.size == 1) "person" else "people"}", "${active.size} लोग"), onBack)
        Column(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(10.dp)) {
            Column(Modifier.fillMaxWidth().background(Marigold, RoundedCornerShape(28.dp)).padding(20.dp)) {
                Text(tr("Storage", "स्टोरेज"), color = Ink, style = MaterialTheme.typography.titleSmall)
                Text(tr("${Formatter.formatShortFileSize(context, info.used)} of ${Formatter.formatShortFileSize(context, info.limit)}", "${Formatter.formatShortFileSize(context, info.limit)} में से ${Formatter.formatShortFileSize(context, info.used)}"), color = Ink, style = MaterialTheme.typography.headlineMedium)
                val part by animateFloatAsState((info.used.toFloat() / info.limit).coerceIn(0.015f, 1f), androidx.compose.animation.core.tween(900), label = "used")
                Box(Modifier.padding(top = 14.dp).fillMaxWidth().height(12.dp).background(Ink.copy(.16f), CircleShape)) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Ink, CircleShape)) }
            }
            active.forEach { m ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    val mayChange = info.isAdmin || m.id == info.me
                    Box(Modifier.clip(CircleShape).clickable(enabled = mayChange, onClickLabel = tr("Choose a picture of ${m.name}", "${m.name} की फ़ोटो चुनें")) { pictureOf = m.id; portrait.launch(androidx.activity.result.PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }) {
                        Avatar(m, 60.dp)
                        if (mayChange) Icon(Icons.Rounded.PhotoCamera, tr("Change picture", "फ़ोटो बदलें"), Modifier.align(Alignment.BottomEnd).background(MaterialTheme.colorScheme.surface, CircleShape).padding(3.dp).size(17.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(if (m.id == info.me) tr("${m.name} (you)", "${m.name} (आप)") else m.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (m.admin) Text(tr("Admin", "एडमिन"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (info.isAdmin && m.id != info.me) {
                        Tile(Icons.Rounded.PhonelinkSetup, tr("Code for ${m.name}'s new phone", "${m.name} के नए फ़ोन का कोड")) { invite(m) }
                        Tile(Icons.Rounded.PersonRemove, tr("Remove ${m.name}", "${m.name} को हटाएँ")) { removing = m }
                    }
                }
            }
            if (info.isAdmin) BigButton(tr("Add a member", "नया सदस्य जोड़ें"), Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp), Icons.Rounded.PersonAdd) { invite(null) }
        }
    }
    code?.let { (c, who) ->
        Sheet({ code = null }) {
            Text(if (who == null) tr("Code for a new member", "नए सदस्य का कोड") else tr("Code for $who's new phone", "$who के नए फ़ोन का कोड"), style = MaterialTheme.typography.titleMedium)
            Box(Modifier.padding(vertical = 18.dp).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(26.dp)).padding(vertical = 24.dp), Alignment.Center) {
                Text(c, style = MaterialTheme.typography.headlineMedium)
            }
            Text(tr("Works once, within 7 days. Send it only to your family.", "एक ही बार चलेगा, 7 दिन के अंदर। सिर्फ़ परिवार को भेजें।"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            BigButton(tr("Send code", "कोड भेजें"), Modifier.fillMaxWidth().padding(top = 20.dp), Icons.Rounded.Share) {
                val text = tr("Open the Apni Gallery app, go to Family and enter this code: $c", "Apni Gallery ऐप खोलें, परिवार टैब में यह कोड डालें: $c")
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                code = null
            }
        }
    }
    removing?.let { m ->
        Confirm(
            tr("Remove ${m.name}?", "${m.name} को हटाएँ?"), tr("Family photos will stop opening on their phone. Photos they sent will stay.", "उनके फ़ोन में परिवार की फ़ोटो बंद हो जाएँगी। उनकी भेजी फ़ोटो रहेंगी।"),
            tr("Remove", "हटाएँ"), { removing = null },
        ) { removing = null; vm.act(tr("${m.name} was removed", "${m.name} को हटा दिया")) { Api.call("DELETE", "/members/${m.id}") } }
    }
}

/** Floats above the dock while something is being sent, or needs attention. */
@Composable
fun UploadCard() {
    val s by Uploads.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    AnimatedVisibility(s.waiting > 0 || s.failed.isNotEmpty(), enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val sending = s.waiting > 0
        val c = MaterialTheme.colorScheme
        val ink = if (sending) Ink else c.onErrorContainer
        Row(
            Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp).fillMaxWidth().background(if (sending) Mint else c.errorContainer, RoundedCornerShape(26.dp)).padding(14.dp, 12.dp),
            Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
        ) {
            if (sending) {
                val f by animateFloatAsState(s.fraction, label = "sent")
                if (s.name != null) CircularProgressIndicator({ f }, Modifier.size(34.dp), Cobalt, 5.dp, Ink.copy(.14f)) else Icon(Icons.Rounded.WifiOff, null, tint = ink)
                Text(
                    if (s.name != null) tr("Sending to family, ${s.waiting} left", "परिवार को भेज रहे हैं, ${s.waiting} बाक़ी") else tr("${s.waiting} waiting for internet", "${s.waiting} इंटरनेट के इंतज़ार में"),
                    color = ink, style = MaterialTheme.typography.titleSmall,
                )
            } else if (s.failed.isNotEmpty()) {
                Text(tr("${s.failed.size} not sent. ", "${s.failed.size} नहीं गए। ") + s.failed[0].why, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodyMedium)
                Tile(Icons.Rounded.Refresh, tr("Try again", "फिर कोशिश करें"), fill = ink.copy(.12f), on = ink) { Uploads.retry(context) }
                Tile(Icons.Rounded.Close, tr("Dismiss", "हटाएँ"), fill = ink.copy(.12f), on = ink) { Uploads.dropFailed() }
            }
        }
    }
}

/** One line of text and a button. */
@Composable
fun NameSheet(title: String, start: String, label: String, onClose: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf(start) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(350); runCatching { focus.requestFocus() } } // once the sheet is up
    Sheet(onClose) {
        Text(title, Modifier.padding(bottom = 14.dp), style = MaterialTheme.typography.headlineSmall)
        Field(name, { name = it.take(60) }, label, Modifier.focusRequester(focus), keyboard = androidx.compose.foundation.text.KeyboardOptions(androidx.compose.ui.text.input.KeyboardCapitalization.Words))
        BigButton(tr("Save", "सेव करें"), Modifier.fillMaxWidth().padding(top = 16.dp), kind = Kind.Marigold, enabled = name.isNotBlank()) { onOk(name.trim()) }
    }
}
