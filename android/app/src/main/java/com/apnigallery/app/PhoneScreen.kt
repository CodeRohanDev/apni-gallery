package com.apnigallery.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** What another app asked for, when we were opened as its photo picker. */
data class Pick(val video: Boolean, val image: Boolean, val many: Boolean)
typealias OpenItem = (List<Item>, Item, trash: Boolean, from: Offset) -> Unit

@Composable
fun PhoneScreen(vm: GalleryVM, pick: Pick?, onPicked: (List<Item>) -> Unit, open: OpenItem, change: (ChangeKind, List<Item>) -> Unit, share: (List<Item>) -> Unit, hide: (List<Item>) -> Unit, settings: () -> Unit) {
    val uploads by Uploads.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val all = remember(vm.local, pick) { vm.local?.let { l -> if (pick == null) l else l.filter { if (it.isVideo) pick.video else pick.image } } }
    val trash = tab == 4
    val shown = remember(all, vm.localTrash, tab, folder) {
        when {
            folder != null -> all.orEmpty().filter { it.albumId == folder }
            tab == 1 -> emptyList()
            tab == 2 -> all.orEmpty().filter { it.isVideo }
            tab == 3 -> all.orEmpty().filter { it.favourite }
            trash -> vm.localTrash
            else -> all.orEmpty()
        }
    }
    val chosen = remember(shown, selected) { if (selected.isEmpty()) emptyList() else shown.filter { it.id in selected } }
    val clear = { selected = emptySet() }
    LaunchedEffect(chosen.isEmpty()) { vm.selecting = chosen.isNotEmpty() }
    DisposableEffect(Unit) { onDispose { vm.selecting = false } }
    BackHandler(selected.isNotEmpty() || folder != null || tab != 0) { if (selected.isNotEmpty()) clear() else if (folder != null) folder = null else tab = 0 }

    val header: @Composable () -> Unit = {
        Column {
            if (folder != null) Header(shown.firstOrNull()?.albumName ?: tr("Folder", "फ़ोल्डर"), counts(shown), onBack = { folder = null })
            else {
                Header(if (pick == null) tr("Phone", "फ़ोन") else tr("Choose", "चुनें"), all?.let(::counts)) { if (pick == null) Tile(Icons.Rounded.Settings, tr("Settings", "सेटिंग"), onClick = settings) }
                Tabs(
                    listOf(Icons.Rounded.PhotoLibrary to tr("All", "सब"), Icons.Rounded.Folder to tr("Folders", "फ़ोल्डर")) + if (pick != null) emptyList() else listOf(
                        Icons.Rounded.Movie to tr("Videos", "वीडियो"), Icons.Rounded.Favorite to tr("Favorites", "पसंदीदा"), Icons.Rounded.Delete to tr("Trash", "ट्रैश"),
                    ), tab,
                ) { tab = it }
                if (pick == null && tab == 0) Memories(all.orEmpty(), open)
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        when {
            all == null -> { header(); CircularProgressIndicator(Modifier.align(Alignment.Center), LocalAccent.current.fill) }
            tab == 1 && folder == null -> {
                val folders = remember(all) { all.groupBy { it.albumId }.values.toList() }
                Covers(header, folders.size) { i -> Cover(folders[i][0].albumName ?: "Phone", folders[i], i) { folder = folders[i][0].albumId } }
            }
            shown.isEmpty() -> Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 120.dp)) {
                header()
                when {
                    trash -> Empty(tr("Trash is empty", "ट्रैश ख़ाली है"), tr("Deleted photos stay here for 30 days.", "हटाई हुई फ़ोटो 30 दिन यहाँ रहती हैं।"), 4)
                    tab == 3 -> Empty(tr("No favorites yet", "अभी कुछ पसंदीदा नहीं"), tr("Open a photo and tap Favorite.", "फ़ोटो खोलें और पसंद दबाएँ।"), 1)
                    else -> Empty(tr("Nothing here yet", "यहाँ अभी कुछ नहीं"), tr("Take a photo and it will show up here.", "फ़ोटो खींचें, यहाँ अपने आप आ जाएगी।"))
                }
            }
            else -> MediaGrid(
                shown, selected, { selected = it },
                { item, at -> if (pick == null) open(shown, item, trash, at) else if (pick.many) selected = setOf(item.id) else onPicked(listOf(item)) },
                state = key(tab, folder) { rememberLazyListState() }, sent = uploads.sent, header = header,
            )
        }
        Selection(chosen.size, clear, { if (pick == null && !trash) Tile(Icons.Rounded.AutoAwesomeMotion, tr("Make a collage or video", "कोलाज या वीडियो बनाएँ"), fill = Pink, on = Ink) { vm.create(chosen); clear() } }) { n ->
            when {
                pick != null -> BigButton(tr("Use $n", "$n लें"), Modifier.weight(1f), Icons.Rounded.Check, height = 50.dp) { onPicked(chosen) }
                trash -> {
                    BigButton(tr("Restore", "वापस लाएँ"), Modifier.weight(1f), Icons.Rounded.RestoreFromTrash, height = 50.dp) { change(ChangeKind.Restore, chosen); clear() }
                    BigButton(tr("Delete", "मिटाएँ"), Modifier.weight(1f), kind = Kind.Danger, height = 50.dp) { change(ChangeKind.Delete, chosen); clear() }
                }
                else -> {
                    Tile(Icons.Rounded.Share, tr("Share", "शेयर")) { share(chosen); clear() }
                    Tile(Icons.Rounded.FavoriteBorder, tr("Favorite", "पसंद")) { change(ChangeKind.Favourite, chosen); clear() }
                    Tile(Icons.Rounded.Lock, tr("Make private", "निजी बनाएँ")) { hide(chosen); clear() }
                    Tile(Icons.Rounded.Delete, tr("Delete", "हटाएँ")) { change(ChangeKind.Trash, chosen); clear() }
                    BigButton(tr("Family", "परिवार"), Modifier.weight(1f), null, Kind.Marigold, height = 50.dp) { vm.startSending(chosen); clear() }
                }
            }
        }
    }
}

fun counts(items: List<Item>): String {
    val v = items.count { it.isVideo }
    val p = items.size - v
    return listOfNotNull(
        if (p > 0 || v == 0) tr("%,d ${if (p == 1) "photo" else "photos"}", "%,d फ़ोटो").format(p) else null,
        if (v > 0) tr("%,d ${if (v == 1) "video" else "videos"}", "%,d वीडियो").format(v) else null,
    ).joinToString(", ")
}

/** Folder and album grids, scrolling together with their header. */
@Composable
fun Covers(header: @Composable () -> Unit, count: Int, cover: @Composable (Int) -> Unit) = LazyVerticalGrid(
    GridCells.Adaptive(155.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 130.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    item(span = { GridItemSpan(maxLineSpan) }) { header() }
    items(count) { i -> Box(Modifier.padding(horizontal = 8.dp)) { cover(i) } }
}

fun mimeOf(items: List<Item>) = when {
    items.size == 1 -> items[0].mime
    items.all { it.isVideo } -> "video/*"
    items.none { it.isVideo } -> "image/*"
    else -> "*/*"
}

enum class ChangeKind { Trash, Restore, Delete, Favourite, Unfavourite }

class Changer(private val go: (ChangeKind, List<Item>, ((Boolean) -> Unit)?) -> Unit) : (ChangeKind, List<Item>) -> Unit {
    override fun invoke(kind: ChangeKind, items: List<Item>) = go(kind, items, null)
    fun ask(kind: ChangeKind, items: List<Item>, then: (Boolean) -> Unit) = go(kind, items, then)
}

/** Android itself asks the person to confirm each of these. */
@Composable
fun rememberChanger(vm: GalleryVM): Changer {
    val resolver = LocalContext.current.contentResolver
    val answer = remember { arrayOfNulls<(Boolean) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
        val ok = it.resultCode == Activity.RESULT_OK
        if (ok) vm.loadLocal()
        answer[0]?.invoke(ok); answer[0] = null
    }
    return Changer { kind, items, then ->
        answer[0] = then
        val uris: List<Uri> = items.filter { it.uri.scheme == "content" }.map { it.uri }
        // Android refuses more than 2000 per request
        if (uris.size > 2000) { vm.say(tr("Choose up to 2,000 at a time", "एक बार में 2,000 तक चुनें")); then?.invoke(false) }
        else if (uris.isNotEmpty()) {
            val p = when (kind) {
                ChangeKind.Trash -> MediaStore.createTrashRequest(resolver, uris, true)
                ChangeKind.Restore -> MediaStore.createTrashRequest(resolver, uris, false)
                ChangeKind.Delete -> MediaStore.createDeleteRequest(resolver, uris)
                ChangeKind.Favourite -> MediaStore.createFavoriteRequest(resolver, uris, true)
                ChangeKind.Unfavourite -> MediaStore.createFavoriteRequest(resolver, uris, false)
            }
            launcher.launch(IntentSenderRequest.Builder(p.intentSender).build())
        }
    }
}

fun editIntent(item: Item): Intent = Intent.createChooser(
    Intent(Intent.ACTION_EDIT).setDataAndType(item.uri, item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null,
)
