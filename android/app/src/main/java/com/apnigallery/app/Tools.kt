package com.apnigallery.app

import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import okhttp3.RequestBody.Companion.asRequestBody

/** Fingerprint, face or the phone's own PIN. */
fun unlock(context: android.content.Context, title: String, onFail: (String) -> Unit = {}, onOk: () -> Unit) {
    BiometricPrompt.Builder(context).setTitle(title).setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL).build().authenticate(
        CancellationSignal(), context.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()
            override fun onAuthenticationError(code: Int, message: CharSequence) = onFail(
                if (code == BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL) tr("Set a screen lock in your phone's settings first", "पहले फ़ोन की सेटिंग में स्क्रीन लॉक लगाएँ") else message.toString(),
            )
        },
    )
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val context = LocalContext.current
    val go = { unlock(context, tr("Open Apni Gallery", "Apni Gallery खोलें")) { onUnlock() } }
    LaunchedEffect(Unit) { go() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding(), Arrangement.Center) {
        Empty(tr("Locked", "लॉक है"), tr("Use your fingerprint or phone lock to open.", "फ़िंगरप्रिंट या फ़ोन के लॉक से खोलें।"), 3, tr("Unlock", "खोलें")) { go() }
    }
}

/** "2 years ago" cards; nothing at all on days without memories. */
@Composable
fun Memories(items: List<Item>, open: OpenItem) {
    val found = remember(items) { memories(items) }
    if (found.isEmpty()) return
    Column(Modifier.padding(top = 18.dp)) {
        Text(tr("On this day", "आज ही के दिन"), Modifier.padding(start = 18.dp, bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp)) {
            found.forEach { (years, list) ->
                Box(Modifier.size(168.dp, 208.dp).clip(RoundedCornerShape(28.dp)).background(Cobalt).clickable { open(list, list[0], false, androidx.compose.ui.geometry.Offset.Unspecified) }) {
                    AsyncImage(list[0].thumb, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Ink.copy(.88f))))
                    Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                        Text(if (years == 1) tr("1 year ago", "1 साल पहले") else tr("$years years ago", "$years साल पहले"), color = Color.White, style = MaterialTheme.typography.titleLarge)
                        Text(counts(list), color = Color.White.copy(.85f), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
fun SearchScreen(vm: GalleryVM, open: OpenItem, onBack: () -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var family by rememberSaveable { mutableStateOf(false) }
    val items = (if (family) vm.family else vm.local).orEmpty()
    var index by remember { mutableStateOf<List<Pair<Item, String>>?>(null) }
    var found by remember { mutableStateOf<List<Item>>(emptyList()) }
    val focus = remember { FocusRequester() }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { delay(350); runCatching { focus.requestFocus() } }
    LaunchedEffect(items, vm.info) {
        val info = vm.info
        val places = if (family) emptyMap() else Places.cached(context, items)
        val faces = Faces.names(context)
        index = withContext(Dispatchers.Default) { items.map { i -> i to searchText(i, faces[Faces.key(i)].orEmpty() + " " + (if (i.isFamily) info?.let { f -> f.nameOf(i.ownerId) + " " + f.albums.find { it.id == i.albumId }?.name.orEmpty() } else places[i.id]?.name).orEmpty()) } }
    }
    LaunchedEffect(index, query) { delay(120); found = withContext(Dispatchers.Default) { if (query.isBlank()) emptyList() else index.orEmpty().filter { matches(it.second, query) }.map { it.first } } }
    val top: @Composable () -> Unit = {
        Column {
            Header(tr("Search", "खोजें"), if (query.isBlank()) null else counts(found), onBack)
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
                Field(query, { query = it }, tr("Try: December 2025", "जैसे: दिसंबर 2025"), Modifier.focusRequester(focus))
                Slider(listOf(Icons.Rounded.PhoneAndroid to tr("Phone", "फ़ोन"), Icons.Rounded.Groups to tr("Family", "परिवार")), if (family) 1 else 0, Modifier.fillMaxWidth(), 50.dp) { family = it == 1 }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        top() // stays put so the keyboard keeps its place
        Box(Modifier.weight(1f)) {
            if (found.isNotEmpty()) MediaGrid(found, emptySet(), {}, { i, at -> open(found, i, false, at) }) {}
            else if (query.isNotBlank()) Empty(tr("Nothing found", "कुछ नहीं मिला"), tr("Try a month, a folder, or a place. Places work after you open the Map once.", "महीना, फ़ोल्डर या जगह लिखें। जगह से खोजने के लिए एक बार नक़्शा खोलें।"), 5)
        }
    }
}

@Composable
fun CleanScreen(vm: GalleryVM, change: (ChangeKind, List<Item>) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var big by rememberSaveable { mutableStateOf(false) }
    var groups by remember { mutableStateOf<List<List<Item>>?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var chosen by remember { mutableStateOf(emptySet<String>()) }
    val local = vm.local.orEmpty()
    BackHandler(onBack = onBack)
    LaunchedEffect(vm.local) {
        groups = duplicates(context, local) { progress = it }
        if (!big) chosen = groups!!.flatMap { it.drop(1) }.map { it.id }.toSet() // the oldest copy always stays
    }
    val large = remember(local) { local.filter { it.size > 20_000_000 }.sortedByDescending { it.size }.take(200) }
    val pool = if (big) large else groups.orEmpty().flatten()
    val picked = pool.filter { it.id in chosen }
    val size = Formatter.formatShortFileSize(context, picked.sumOf { it.size })
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
        Header(tr("Clean up", "सफ़ाई"), onBack = onBack)
        Slider(listOf(Icons.Rounded.ContentCopy to tr("Duplicates", "डुप्लीकेट"), Icons.Rounded.SdStorage to tr("Big files", "बड़ी फ़ाइलें")), if (big) 1 else 0, Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            big = it == 1; chosen = if (big) emptySet() else groups.orEmpty().flatMap { g -> g.drop(1) }.map { i -> i.id }.toSet()
        }
        LazyColumn(Modifier.weight(1f).padding(top = 10.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val toggle = { i: Item -> chosen = if (i.id in chosen) chosen - i.id else chosen + i.id }
            if (big) {
                if (large.isEmpty()) item { Empty(tr("No big files", "कोई बड़ी फ़ाइल नहीं"), tr("Nothing here is over 20 MB.", "यहाँ 20 MB से बड़ा कुछ नहीं है।"), 4) }
                items(large, key = { it.id }) { FileRow(it, it.id in chosen, null) { toggle(it) } }
            } else when {
                groups == null -> item {
                    Column(Modifier.fillMaxWidth().padding(60.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator({ progress }, Modifier.size(64.dp), strokeWidth = 7.dp)
                        Text(tr("Comparing your files", "फ़ाइलें मिला रहे हैं"), Modifier.padding(top = 18.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
                groups!!.isEmpty() -> item { Empty(tr("No duplicates", "कोई डुप्लीकेट नहीं"), tr("Every photo and video is different.", "हर फ़ोटो और वीडियो अलग है।"), 4) }
                else -> items(groups!!, key = { it[0].id }) { g ->
                    Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(24.dp)).padding(8.dp)) {
                        // Never let the last copy be ticked away
                        g.forEach { i -> FileRow(i, i.id in chosen, if (i.id !in chosen) tr("Stays", "रहेगी") else null) { if (i.id in chosen || g.count { it.id !in chosen } > 1) toggle(i) else vm.say(tr("One copy has to stay", "एक कॉपी रखनी ज़रूरी है")) } }
                    }
                }
            }
        }
        if (picked.isNotEmpty()) Column(Modifier.padding(16.dp, 8.dp)) {
            BigButton(tr("Move ${picked.size} to trash ($size)", "${picked.size} ट्रैश में डालें ($size)"), Modifier.fillMaxWidth(), Icons.Rounded.Delete, Kind.Danger) { change(ChangeKind.Trash, picked) }
            Text(tr("The space is freed when the trash empties, after 30 days.", "जगह ट्रैश ख़ाली होने पर मिलेगी, 30 दिन बाद।"), Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FileRow(i: Item, on: Boolean, note: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).toggleable(on, role = Role.Checkbox) { onClick() }.padding(6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    AsyncImage(i.thumb, null, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
    Column(Modifier.weight(1f)) {
        Text(i.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Text(listOfNotNull(Formatter.formatShortFileSize(LocalContext.current, i.size), i.albumName, note).joinToString(", "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
    Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, tint = if (on) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline)
}

@Composable
fun SwitchRow(title: String, text: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).toggleable(on, role = Role.Switch, onValueChange = onChange).padding(vertical = 10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(on, null)
}

@Composable
fun AutoScreen(vm: GalleryVM, onBack: () -> Unit) {
    val context = LocalContext.current
    val signedIn by Api.signedIn.collectAsState()
    var asking by remember { mutableStateOf<Pair<String, String>?>(null) }
    BackHandler(onBack = onBack)
    val folders = remember(vm.local) { vm.local.orEmpty().filter { it.albumId != null }.groupBy { it.albumId!! }.map { Triple(it.key, it.value[0].albumName ?: "Phone", it.value.size) }.sortedByDescending { it.third } }
    LazyColumn(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).navigationBarsPadding(), contentPadding = PaddingValues(bottom = 20.dp)) {
        item {
            Header(tr("Auto-send", "अपने आप भेजें"), onBack = onBack)
            Text(
                if (signedIn) tr("New photos and videos in these folders go to your family by themselves. Older ones stay on this phone.", "इन फ़ोल्डर की नई फ़ोटो और वीडियो अपने आप परिवार को जाएँगी। पुरानी इसी फ़ोन में रहेंगी।") else tr("Join your family first, in the Family tab.", "पहले परिवार टैब में कोड डालकर जुड़ें।"),
                Modifier.padding(horizontal = 18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
            )
            Box(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) { SwitchRow(tr("Only on Wi-Fi", "सिर्फ़ Wi-Fi पर"), tr("Saves mobile data", "मोबाइल डेटा बचता है"), Prefs.autoWifi) { Prefs.chooseAutoWifi(it) } }
            // vivo and some others don't wake a closed app for new photos; only the person can allow it
            Text(
                tr("If photos wait until you open the app, search for Autostart in phone settings and turn on Apni Gallery.", "अगर फ़ोटो ऐप खोलने पर ही जाएँ, तो फ़ोन की सेटिंग में Autostart खोजें और Apni Gallery चालू करें।"),
                Modifier.padding(horizontal = 18.dp).padding(bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (signedIn) items(folders, key = { it.first }) { (id, name, n) ->
            Box(Modifier.padding(horizontal = 18.dp)) {
                SwitchRow(name, tr("$n now", "अभी $n"), id in Prefs.auto) { on -> if (on) asking = id to name else { Prefs.setAuto(id, null); AutoSend.watch(context) } }
            }
        }
    }
    asking?.let { (id, name) ->
        Sheet({ asking = null }) {
            Text(tr("Send everything new in $name?", "$name की हर नई चीज़ भेजें?"), style = MaterialTheme.typography.headlineSmall)
            Text(tr("Every new photo and video here will be seen by the whole family, without asking you each time.", "यहाँ की हर नई फ़ोटो और वीडियो पूरा परिवार देखेगा, हर बार आपसे पूछे बिना।"), Modifier.padding(top = 8.dp, bottom = 22.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BigButton(tr("Turn on", "चालू करें"), Modifier.fillMaxWidth(), kind = Kind.Marigold) { Prefs.setAuto(id, System.currentTimeMillis() / 1000); AutoSend.watch(context); asking = null }
            BigButton(tr("Not now", "अभी नहीं"), Modifier.fillMaxWidth().padding(top = 10.dp), kind = Kind.Quiet) { asking = null }
        }
    }
}

@Composable
fun PrivateScreen(vm: GalleryVM, open: OpenItem, onBack: () -> Unit) {
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<List<Item>?>(null) }
    val chosen = vm.vault.filter { it.id in selected }
    LaunchedEffect(Unit) { vm.loadVault() }
    BackHandler { if (selected.isNotEmpty()) selected = emptySet() else onBack() }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val top: @Composable () -> Unit = {
            Column {
                Header(tr("Private", "निजी"), counts(vm.vault), onBack)
                Text(
                    tr("Kept only inside this app. If you uninstall it or lose the phone, these are gone.", "ये सिर्फ़ इसी ऐप में हैं। ऐप हटाने या फ़ोन खोने पर ये भी चली जाएँगी।"),
                    Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(Pink, RoundedCornerShape(22.dp)).padding(16.dp), Ink, style = MaterialTheme.typography.titleSmall,
                )
            }
        }
        if (vm.vault.isEmpty()) Column { top(); Empty(tr("Nothing private yet", "अभी कुछ निजी नहीं"), tr("In the Phone tab, select photos and tap the lock.", "फ़ोन टैब में फ़ोटो चुनें और ताला दबाएँ।"), 1) }
        else MediaGrid(vm.vault, selected, { selected = it }, { i, at -> open(vm.vault, i, false, at) }, header = top)
        Selection(chosen.size, { selected = emptySet() }) {
            BigButton(tr("Back to phone", "फ़ोन में वापस"), Modifier.weight(1f), Icons.Rounded.LockOpen, height = 50.dp) { vm.unhide(chosen); selected = emptySet() }
            Tile(Icons.Rounded.DeleteForever, tr("Delete forever", "हमेशा के लिए मिटाएँ")) { deleting = chosen; selected = emptySet() }
        }
    }
    deleting?.let { d -> ConfirmForever(d.size, { deleting = null }) { vm.forget(d); deleting = null } }
}

@Composable
fun ConfirmForever(n: Int, onClose: () -> Unit, onYes: () -> Unit) = Confirm(
    tr("Delete $n forever?", "$n हमेशा के लिए मिटाएँ?"), tr("There is no other copy and no trash. This can't be undone.", "इसकी कोई और कॉपी नहीं है और यह ट्रैश में नहीं जाएगी। वापस नहीं आ सकती।"), tr("Delete forever", "हमेशा के लिए मिटाएँ"), onClose, onYes,
)

/** Hearts and comments on one family photo. */
@Composable
fun TalkSheet(vm: GalleryVM, item: Item, onClose: () -> Unit) {
    class Line(val id: String, val who: String, val text: String, val at: Long, val voice: Long?)
    val info = vm.info ?: return
    var lines by remember { mutableStateOf<List<Line>?>(null) }
    var likes by remember { mutableStateOf<List<String>>(emptyList()) }
    var words by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    suspend fun load() {
        val o = Api.call("GET", "/media/${item.id}/talk")
        likes = o.getJSONArray("likes").let { a -> List(a.length()) { a.getString(it) } }
        lines = o.getJSONArray("comments").objects().map { Line(it.getString("id"), it.getString("member_id"), it.getString("text"), it.getLong("created_at"), if (it.isNull("voice")) null else it.getLong("voice")) }
        vm.commented(item.id, lines!!.size)
    }
    fun run(block: suspend () -> Unit) = scope.launch { busy = true; try { block(); load() } catch (e: CancellationException) { throw e } catch (e: Exception) { vm.say(e.friendly()); if (lines == null) onClose() }; busy = false }
    LaunchedEffect(item.id) { run {} }
    Sheet(onClose) {
        Text(tr("Comments", "टिप्पणियाँ"), style = MaterialTheme.typography.headlineSmall)
        if (likes.isNotEmpty()) Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Icon(Icons.Rounded.Favorite, null, Modifier.size(20.dp), Color(0xFFF2562F)); Text(likes.joinToString(", ") { info.nameOf(it) }, style = MaterialTheme.typography.titleSmall)
        }
        Spacer(Modifier.height(12.dp))
        when {
            lines == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(20.dp))
            lines!!.isEmpty() -> Text(tr("Write the first one.", "पहली टिप्पणी लिखें।"), Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> lines!!.forEach { l ->
                Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), Arrangement.spacedBy(12.dp)) {
                    info.members.find { it.id == l.who }?.let { Avatar(it, 40.dp) }
                    Column(Modifier.weight(1f)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(info.nameOf(l.who), style = MaterialTheme.typography.titleSmall); Text(format(l.at, "d MMM, h:mm a"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (l.voice != null) VoiceBubble(l.id, l.voice, vm::say) else Text(l.text, style = MaterialTheme.typography.bodyLarge)
                    }
                    if (l.who == info.me || info.isAdmin) Icon(Icons.Rounded.Close, tr("Delete comment", "टिप्पणी हटाएँ"), Modifier.clip(CircleShape).clickable(enabled = !busy) { run { Api.call("DELETE", "/comments/${l.id}") } }.padding(10.dp).size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        VoiceRecorder(vm::say, busy, { recording = it }) { file, ms -> run { Api.call("POST", "/media/${item.id}/voice?ms=$ms", raw = file.asRequestBody()); file.delete() } }
        if (!recording) Row(Modifier.padding(top = 8.dp).imePadding(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Field(words, { words = it.take(500) }, tr("Write a comment", "टिप्पणी लिखें"), Modifier.weight(1f), keyboard = KeyboardOptions(KeyboardCapitalization.Sentences))
            Tile(Icons.AutoMirrored.Rounded.Send, tr("Send comment", "टिप्पणी भेजें"), Modifier.size(56.dp), Marigold, Ink) {
                val t = words.trim(); if (t.isNotEmpty() && !busy) run { Api.call("POST", "/media/${item.id}/comments", JSONObject().put("text", t)); words = "" }
            }
        }
    }
}
