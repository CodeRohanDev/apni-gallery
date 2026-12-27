package com.apnigallery.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.transformations
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun FacePicture(p: Person, size: Dp) {
    val context = LocalContext.current
    AsyncImage(
        remember(p.cover?.id, p.face, p.picture?.lastModified()) { ImageRequest.Builder(context).let { r ->
            val c = p.cover
            if (p.picture != null || c == null) r.data(p.picture).memoryCacheKey("${p.picture}@${p.picture?.lastModified()}") else r.data(if (c.isFamily) c.thumb else c.uri).size(1280).allowHardware(false).transformations(FaceCrop(p.face))
        }.build() },
        p.name ?: tr("Unnamed person", "बिना नाम का व्यक्ति"), Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop,
    )
}

/** The photo being looked at, and how many are done. */
@Composable
private fun Looking(s: Faces.State) {
    val done = s.total - s.left
    val part by animateFloatAsState(if (s.total > 0) done.toFloat() / s.total else 0f, tween(400), label = "looked")
    // The work arrives in small bursts; the number runs evenly
    val count by animateIntAsState(done, tween(400, easing = LinearEasing), label = "count")
    // ponytail: four pictures a second is all an eye can follow
    val now by rememberUpdatedState(s.last)
    val shown by produceState(s.last) { while (true) { value = now; delay(250) } }
    Row(Modifier.padding(top = 12.dp).fillMaxWidth().background(Mint, RoundedCornerShape(24.dp)).padding(12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(68.dp).clip(RoundedCornerShape(16.dp)).background(Ink.copy(.12f))) {
            Crossfade(shown, animationSpec = tween(180), label = "photo") { i -> if (i != null) AsyncImage(i.thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Text(tr("%,d of %,d photos done", "%2\$,d में से %1\$,d फ़ोटो हो गईं").format(count, s.total), color = Ink, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
            Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Ink.copy(.14f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(Cobalt, CircleShape)) }
            Text(tr("People show up as they are found. Keep the app open.", "लोग मिलते ही दिखते जाएँगे। ऐप खुली रखें।"), color = Ink, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun FacesScreen(vm: GalleryVM, open: OpenItem, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Faces.state.collectAsStateWithLifecycle()
    val asked = remember { vm.person.also { vm.person = null } } // tapped on the More page
    var family by rememberSaveable { mutableStateOf(asked?.items?.any { it.isFamily } ?: Api.signedIn.value) }
    var who by rememberSaveable { mutableStateOf(asked?.id) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var naming by remember { mutableStateOf<Person?>(null) }
    var hiding by remember { mutableStateOf<Person?>(null) }
    var erasing by remember { mutableStateOf(false) }
    val items = (if (family) vm.family else vm.local).orEmpty()
    val people by produceState<List<Person>?>(null, items, state.version, Prefs.faces) { value = if (Prefs.faces) Faces.people(context, items, strangers = family) else null }
    val person = people?.find { it.id == who }
    BackHandler { if (selected.isNotEmpty()) selected = emptySet() else if (who != null) who = null else onBack() }
    LaunchedEffect(Unit) { vm.lookForFaces() }
    var pet by rememberSaveable { mutableStateOf(false) }
    var known by rememberSaveable { mutableStateOf<String?>(null) }
    val add = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) vm.choosing = Choosing(it, null, pet, known) }
    fun pick(aPet: Boolean, name: String? = null) { pet = aPet; known = name; add.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
    // Correcting one person stops the search for others; carry on afterwards
    fun fix(block: suspend () -> Unit) = scope.launch { block(); vm.lookForFaces() }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when {
            !Prefs.faces -> Column(Modifier.verticalScroll(rememberScrollState())) {
                Header(tr("People", "लोग"), onBack = onBack)
                Empty(
                    tr("Find photos by face", "चेहरे से फ़ोटो खोजें"),
                    tr("Your phone looks through your photos and groups the people in them. Everything happens on this phone. No face or name is sent anywhere, not even to your family.", "आपका फ़ोन फ़ोटो देखकर लोगों को अलग-अलग करता है। सब कुछ इसी फ़ोन में होता है। कोई चेहरा या नाम कहीं नहीं भेजा जाता, परिवार को भी नहीं।"),
                    2, tr("Turn on", "चालू करें"),
                ) { Prefs.chooseFaces(true); vm.lookForFaces() }
            }
            person != null -> {
                val top: @Composable () -> Unit = {
                    Column {
                        Header(person.name ?: tr("Who is this?", "यह कौन है?"), counts(person.items), { who = null }) {
                            if (person.pet && person.name != null) Tile(Icons.Rounded.AddAPhoto, tr("Show another photo of ${person.name}", "${person.name} की एक और फ़ोटो दिखाएँ"), fill = Mint, on = Ink) { pick(true, person.name) }
                            Tile(Icons.Rounded.Edit, tr("Name this person", "नाम लिखें"), fill = Marigold, on = Ink) { naming = person }
                            Tile(Icons.Rounded.VisibilityOff, tr("Hide this person", "इन्हें छिपाएँ")) { hiding = person }
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                            FacePicture(person, 96.dp)
                            if (person.name == null) BigButton(tr("Add a name", "नाम जोड़ें"), Modifier.weight(1f), Icons.Rounded.Edit, Kind.Marigold) { naming = person }
                            else if (person.pet) Text(tr("Photos missing? Tap the camera button and show ${person.name} from another side: face, side, lying down. Wrong photo? Press and hold it, then tap Not ${person.name}.", "फ़ोटो छूट गईं? कैमरा बटन दबाकर ${person.name} को दूसरी तरफ़ से दिखाएँ: चेहरा, बग़ल, लेटे हुए। ग़लत फ़ोटो? उसे दबाकर रखें, फिर ${person.name} नहीं दबाएँ।"), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else Text(tr("Wrong photo? Press and hold it, then tap Not ${person.name}.", "ग़लत फ़ोटो? उसे दबाकर रखें, फिर ${person.name} नहीं दबाएँ।"), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                val chosen = person.items.filter { it.id in selected }
                MediaGrid(person.items, selected, { selected = it }, { i, at -> open(person.items, i, false, at) }, header = top)
                Selection(chosen.size, { selected = emptySet() }, { Tile(Icons.Rounded.AutoAwesomeMotion, tr("Make a collage or video", "कोलाज या वीडियो बनाएँ"), fill = Pink, on = Ink) { vm.create(chosen); selected = emptySet() } }) {
                    BigButton(person.name?.let { tr("Not $it", "$it नहीं") } ?: tr("Someone else", "कोई और है"), Modifier.weight(1f), Icons.Rounded.PersonRemove, Kind.Quiet, height = 50.dp) { fix { Faces.notThem(context, person.id, chosen) }; selected = emptySet() }
                    if (!family) BigButton(tr("Family", "परिवार"), Modifier.weight(1f), Icons.Rounded.Groups, Kind.Marigold, height = 50.dp) { vm.startSending(chosen); selected = emptySet() }
                }
            }
            else -> LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Header(tr("People", "लोग"), onBack = onBack) { Tile(Icons.Rounded.DeleteForever, tr("Turn off and erase", "बंद करें और मिटाएँ")) { erasing = true } }
                        Slider(listOf(Icons.Rounded.Groups to tr("Family", "परिवार"), Icons.Rounded.PhoneAndroid to tr("Phone", "फ़ोन")), if (family) 0 else 1, Modifier.fillMaxWidth().padding(horizontal = 4.dp), 50.dp) { family = it == 0 }
                        if (state.left > 0) Looking(state)
                        Spacer(Modifier.height(14.dp))
                        if (!family && people?.isEmpty() == true) Empty(tr("Who do you want to find?", "किसे ढूँढना है?"), tr("Choose a photo of someone. The app then finds their other photos on this phone, and strangers in the background stay out.", "किसी की एक फ़ोटो चुनें। ऐप इस फ़ोन में उनकी बाक़ी फ़ोटो ढूँढेगा, पीछे खड़े अनजान लोग नहीं दिखेंगे।"), 2)
                        if (people != null) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).padding(bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
                            BigButton(tr("Add person", "व्यक्ति जोड़ें"), Modifier.weight(1f), Icons.Rounded.PersonAdd, Kind.Marigold, height = 50.dp) { pick(false) }
                            BigButton(tr("Add pet", "पालतू जोड़ें"), Modifier.weight(1f), Icons.Rounded.Pets, Kind.Marigold, height = 50.dp) { pick(true) }
                        }
                        if (family && people?.isEmpty() == true && state.left == 0) Empty(tr("No one found yet", "अभी कोई नहीं मिला"), tr("People show up here when they are in at least two photos.", "जो कम से कम दो फ़ोटो में हों, वे यहाँ दिखेंगे।"), 2)
                    }
                }
                items(people.orEmpty(), key = { it.id }) { p ->
                    Column(Modifier.clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button) { who = p.id }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box {
                            FacePicture(p, 92.dp)
                            if (p.pet) Icon(Icons.Rounded.Pets, tr("Pet", "पालतू"), Modifier.align(Alignment.BottomEnd).background(Marigold, CircleShape).padding(5.dp).size(17.dp), Ink)
                        }
                        Text(p.name ?: tr("Add name", "नाम जोड़ें"), Modifier.padding(top = 6.dp), color = if (p.name == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("%,d".format(p.items.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    naming?.let { p ->
        NameSheet(tr("Who is this?", "यह कौन है?"), p.name.orEmpty(), tr("Name", "नाम"), { naming = null }) { n ->
            naming = null
            val same = people?.find { it.id != p.id && it.pet == p.pet && it.name.equals(n, true) }
            fix { Faces.name(context, p.id, n); if (same != null) { who = same.id; vm.say(tr("Joined with ${same.name}", "${same.name} के साथ जोड़ दिया")) } }
        }
    }
    hiding?.let { p -> Confirm(tr("Hide this person?", "इन्हें छिपाएँ?"), tr("They won't show on this page. Their photos stay where they are.", "ये इस पेज पर नहीं दिखेंगे। फ़ोटो अपनी जगह रहेंगी।"), tr("Hide", "छिपाएँ"), { hiding = null }) { hiding = null; who = null; fix { Faces.hide(context, p.id) } } }
    if (erasing) Confirm(tr("Turn off and erase?", "बंद करके मिटाएँ?"), tr("Every face and name found on this phone is erased. Your photos stay.", "इस फ़ोन में मिले सब चेहरे और नाम मिट जाएँगे। फ़ोटो रहेंगी।"), tr("Erase", "मिटाएँ"), { erasing = false }) { erasing = false; Prefs.chooseFaces(false); scope.launch { Faces.erase(context) } }
}
