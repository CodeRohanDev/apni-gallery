package com.apnigallery.app

import android.Manifest.permission.*
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.viewModels
import androidx.activity.SystemBarStyle
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

private val mediaPermissions = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
    else -> arrayOf(READ_EXTERNAL_STORAGE)
}
private fun Context.has(p: String) = checkSelfPermission(p) == PERMISSION_GRANTED
private fun Context.seesAll() = has(mediaPermissions[0])
private fun Context.seesSome() = mediaPermissions.any { has(it) }

private data class Open(val items: List<Item>, val id: String, val trash: Boolean, val from: Offset = Offset.Unspecified, val outside: Boolean = false)
enum class Page { None, Settings, People, Search, Map, Private, Clean, Auto, Faces, Days, Choose, Tree, Months, PickBook, Book, PickTv, Tv }

class MainActivity : ComponentActivity() {
    private val vm by viewModels<GalleryVM>()
    private var locked by mutableStateOf(Prefs.lock)
    private var leftAt = 0L
    private var news by mutableStateOf<String?>(null) // a notification was tapped: photo id, or "" for the family tab

    override fun onStop() { super.onStop(); leftAt = android.os.SystemClock.elapsedRealtime() }
    override fun onStart() {
        super.onStart()
        // A short trip to the camera or share sheet doesn't lock
        if (Prefs.lock && leftAt > 0 && android.os.SystemClock.elapsedRealtime() - leftAt > 30_000) locked = true
    }

    private var viewing by mutableStateOf<Uri?>(null) // another app asked us to show this

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        val pick = intent.takeIf { it.action == Intent.ACTION_PICK || it.action == Intent.ACTION_GET_CONTENT }?.let { i ->
            val types = i.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList() ?: listOf(i.type ?: "*/*")
            val image = types.any { it.startsWith("image") || it.endsWith("/image") || it == "*/*" }
            val video = types.any { it.startsWith("video") || it.endsWith("/video") || it == "*/*" }
            Pick(video, image || !video, i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        }
        setContent { Root(pick) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent) {
        if (i.getBooleanExtra("family", false)) news = i.getStringExtra("photo").orEmpty()
        when (i.action) {
            Intent.ACTION_VIEW, "com.android.camera.action.REVIEW" -> viewing = i.data?.takeIf { it.scheme == "content" }
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { vm.receive(listOf(it)) }
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java)?.let { vm.receive(it) }
        }
    }

    private fun returnPicked(items: List<Item>) {
        val uris = items.map { it.uri }
        setResult(RESULT_OK, Intent().apply {
            data = uris[0]
            clipData = ClipData.newUri(contentResolver, "photos", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        finish()
    }

    private fun share(items: List<Item>) {
        if (items.any { it.isFamily }) vm.say(tr("Getting it ready to share", "शेयर के लिए तैयार कर रहे हैं"))
        lifecycleScope.launch {
            try {
                startActivity(shareIntent(items.map { Local.shareable(this@MainActivity, it) }, mimeOf(items)))
            } catch (e: Exception) {
                vm.say(e.friendly())
            }
        }
    }

    @Composable
    private fun Root(pick: Pick?) {
        var place by rememberSaveable { mutableIntStateOf(0) } // family, phone, more
        var editing by remember { mutableStateOf<Item?>(null) }
        var talking by remember { mutableStateOf<Item?>(null) }
        var erasing by remember { mutableStateOf<Item?>(null) }
        var open by remember { mutableStateOf<Open?>(null) }
        var page by rememberSaveable { mutableStateOf(Page.None) }
        var moving by remember { mutableStateOf<Item?>(null) }
        var deleting by remember { mutableStateOf<Item?>(null) }
        var allowed by remember { mutableStateOf(seesSome()) }
        var full by remember { mutableStateOf(seesAll()) }
        val signedIn by Api.signedIn.collectAsStateWithLifecycle()
        val snack = remember { SnackbarHostState() }
        val change = rememberChanger(vm)
        val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
            // Refused twice: Android won't show the dialog again, so go to settings.
            if (!seesSome() && !shouldShowRequestPermissionRationale(mediaPermissions[0])) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }
        }
        val askNotify = rememberLauncherForActivityResult(RequestMultiplePermissions()) {}

        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            allowed = seesSome(); full = seesAll()
            if (allowed) vm.loadLocal()
            vm.refreshFamily()
            AutoSend.watch(this@MainActivity)
        }
        LaunchedEffect(signedIn) { if (signedIn && Prefs.notify && Build.VERSION.SDK_INT >= 33 && !has(POST_NOTIFICATIONS)) askNotify.launch(arrayOf(POST_NOTIFICATIONS)) }
        LaunchedEffect(Unit) { for (m in vm.messages) { snack.currentSnackbarData?.dismiss(); launch { snack.showSnackbar(m) } } }
        LaunchedEffect(viewing, vm.local) {
            val uri = viewing ?: return@LaunchedEffect
            if (allowed && vm.local == null) return@LaunchedEffect // wait, so neighbours can be swiped to
            // Camera apps may use content://media/external/file/12 or .../images/media/12 for the same photo
            val inList = vm.local?.find { uri.authority == "media" && it.id == uri.lastPathSegment }
            open = if (inList != null) Open(vm.local!!, inList.id, false) else {
                val mime = contentResolver.getType(uri) ?: intent.type ?: "image/*"
                val one = Item("outside", uri, uri, uri.lastPathSegment ?: "Photo", mime, 0, 0, 0, 0, System.currentTimeMillis(), null)
                Open(listOf(one), one.id, false, outside = true)
            }
            viewing = null
        }

        LaunchedEffect(news, vm.family) {
            val id = news ?: return@LaunchedEffect
            place = 0; page = Page.None; open = null
            if (id.isEmpty()) { news = null; return@LaunchedEffect }
            val all = vm.family ?: return@LaunchedEffect
            all.find { it.id == id }?.let { open = Open(listOf(it), id, false); news = null }
        }
        LaunchedEffect(page) { if (page != Page.Private && open?.items?.firstOrNull()?.isPrivate == true) open = null }
        // Nothing private in screenshots or the recent-apps picture
        // On a TV a protected window is only black
        val secret = (Prefs.lock && page != Page.Tv && page != Page.PickTv) || page == Page.Private
        LaunchedEffect(secret) { if (secret) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) }
        val askPlace = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { vm.hiding?.let { h -> vm.hiding = null; vm.hide(h) { i, then -> change.ask(ChangeKind.Delete, i, then) } } }
        // Without this permission Android blanks a photo's location when it is copied
        val hide = { items: List<Item> -> vm.hiding = items; askPlace.launch(ACCESS_MEDIA_LOCATION) }
        val dark = isDark()
        LaunchedEffect(dark) {
            val bars = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            enableEdgeToEdge(bars, bars)
        }
        val at = if (pick == null) place else 1
        AppTheme(at) {
            if (Prefs.lang == null) { Surface { Welcome() }; return@AppTheme }
            if (locked) { LockScreen { locked = false; leftAt = 0 }; return@AppTheme }
            var root by remember { mutableStateOf(IntSize(1, 1)) }
            val keep = rememberSaveableStateHolder()
            val show: OpenItem = { items, item, trash, from -> open = Open(items, item.id, trash, from) }
            Surface(Modifier.fillMaxSize().onSizeChanged { root = it }, color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize()) {
                    AnimatedContent(
                        at, label = "place",
                        transitionSpec = {
                            val way = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(spring(0.85f, 380f)) { way * it / 4 } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(spring(0.85f, 380f)) { -way * it / 4 } + fadeOut(tween(140)))
                        },
                    
) { where ->
                        keep.SaveableStateProvider(where) {
                            when {
                                where == 2 -> ToolsScreen(vm) { page = it }
                                where == 0 -> if (signedIn) FamilyScreen(vm, show, ::share, { page = Page.People }, { page = Page.Settings }) else JoinScreen { page = Page.Settings }
                                !allowed -> Column(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 100.dp), Arrangement.Center) {
                                    Empty(tr("See your photos here", "अपनी फ़ोटो यहाँ देखें"), tr("Allow access to photos and videos. They stay on this phone; your family sees only what you send.", "फ़ोटो और वीडियो की इजाज़त दें। ये इसी फ़ोन में रहेंगी; परिवार सिर्फ़ वही देखेगा जो आप भेजेंगे।"), 0, tr("Allow photos", "इजाज़त दें")) { ask.launch(mediaPermissions) }
                                }
                                else -> Column {
                                    Box(Modifier.weight(1f)) { PhoneScreen(vm, pick, ::returnPicked, show, change, ::share, hide) { page = Page.Settings } }
                                }
                            }
                        }
                    }

                    // Dock: which place am I in
                    if (pick == null) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        AnimatedVisibility(!vm.selecting, enter = slideInVertically(spring(0.75f, 420f)) { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
                            Column(
                                Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to MaterialTheme.colorScheme.background.copy(0f), .55f to MaterialTheme.colorScheme.background)).navigationBarsPadding().padding(top = 26.dp, bottom = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (allowed && !full && at == 1) BigButton(tr("Only some photos shown. Show all", "कुछ ही फ़ोटो दिख रही हैं। सब दिखाएँ"), Modifier.padding(bottom = 10.dp), kind = Kind.Quiet, height = 44.dp) { ask.launch(mediaPermissions) }
                                UploadCard()
                                Slider(
                                    listOf(Icons.Rounded.Groups to tr("Family", "परिवार"), Icons.Rounded.PhoneAndroid to tr("Phone", "फ़ोन"), Icons.Rounded.Widgets to tr("More", "और")), place,
                                    Modifier.padding(horizontal = 14.dp).widthIn(max = 380.dp).fillMaxWidth().shadow(16.dp, CircleShape, ambientColor = Ink, spotColor = Ink), 64.dp, if (dark) MaterialTheme.colorScheme.surfaceContainerHighest else Ink, Color.White.copy(.8f),
                                ) { place = it }
                            }
                        }
                    }

                    AnimatedContent(page, label = "page", transitionSpec = {
                        if (targetState != Page.None) (slideInHorizontally(spring(0.9f, 380f)) { it } togetherWith ExitTransition.KeepUntilTransitionsFinished)
                        else (EnterTransition.None togetherWith (slideOutHorizontally(spring(1f, 380f)) { it } + fadeOut()))
                    }) {
                        when (it) {
                            Page.None -> Box(Modifier.fillMaxSize())
                            Page.Settings -> SettingsScreen(vm::say) { page = Page.None }
                            Page.People -> PeopleScreen(vm) { page = Page.None }
                            Page.Search -> SearchScreen(vm, show) { page = Page.None }
                            Page.Map -> MapScreen(vm, show) { page = Page.None }
                            Page.Private -> PrivateScreen(vm, show) { page = Page.None }
                            Page.Clean -> CleanScreen(vm, change) { page = Page.None }
                            Page.Faces -> FacesScreen(vm, show) { page = Page.None }
                            Page.Days -> DaysScreen(vm) { page = Page.None }
                            Page.Choose -> ChooseScreen(vm) { page = Page.None }
                            Page.Tree -> TreeScreen(vm, show, { uri, mime -> startActivity(shareIntent(listOf(uri), mime)) }) { page = Page.None }
                            Page.Months -> MonthsScreen(vm) { page = Page.None }
                            Page.PickBook -> AlbumPicker(tr("Photo book", "फ़ोटो किताब"), tr("Which photos should it have?", "इसमें कौन सी फ़ोटो हों?"), vm, { page = Page.None }) { n, p -> vm.showing = n to p; page = Page.Book }
                            Page.Book -> BookScreen(vm, { uri, mime -> startActivity(shareIntent(listOf(uri), mime)) }) { page = Page.PickBook }
                            Page.PickTv -> AlbumPicker(tr("Show on TV", "टीवी पर दिखाएँ"), tr("First connect the TV, then choose photos", "पहले टीवी जोड़ें, फिर फ़ोटो चुनें"), vm, { page = Page.None }, {
                                BigButton(tr("Connect a TV", "टीवी जोड़ें"), Modifier.padding(start = 16.dp, bottom = 14.dp), Icons.Rounded.Cast, Kind.Marigold, height = 50.dp) { if (!connectTv(this@MainActivity)) vm.say(tr("Open Cast or Screen mirroring in your phone's settings", "फ़ोन की सेटिंग में Cast या Screen mirroring खोलें")) }
                            }) { n, p -> vm.showing = n to p; page = Page.Tv }
                            Page.Tv -> TvScreen(vm) { page = Page.PickTv }
                            Page.Auto -> AutoScreen(vm) { page = Page.None }
                        }
                    }

                    // Photos grow out of the spot that was tapped, and shrink back into it
                    var last by remember { mutableStateOf<Open?>(null) }
                    open?.let { last = it }
                    val origin = last?.from?.takeIf { it.isSpecified }?.let { TransformOrigin(it.x / root.width, it.y / root.height) } ?: TransformOrigin.Center
                    AnimatedVisibility(open != null, enter = scaleIn(spring(0.82f, 420f), 0.25f, origin) + fadeIn(tween(160)), exit = scaleOut(spring(1f, 500f), 0.25f, origin) + fadeOut(tween(200))) {
                        last?.let { o -> Show(o, change, { moving = it }, { deleting = it }, { editing = it }, { talking = it }, { erasing = it }, hide) { open = null; if (o.outside) finish() } }
                    }
                    AnimatedVisibility(editing != null, enter = fadeIn() + scaleIn(initialScale = .94f), exit = fadeOut()) {
                        val e = remember { editing }
                        e?.let { EditorScreen(it, vm) { editing = null } }
                    }
                    AnimatedVisibility(vm.creating != null, enter = fadeIn() + scaleIn(initialScale = .94f), exit = fadeOut()) {
                        val c = remember { vm.creating }
                        c?.let { CreateScreen(it, vm, ::share) { vm.discard(it); vm.creating = null } }
                    }
                    AnimatedVisibility(vm.choosing != null, enter = fadeIn(), exit = fadeOut()) {
                        val c = remember { vm.choosing }
                        c?.let { ChooseFace(it, vm) { vm.choosing = null } }
                    }
                    SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 92.dp)) {
                        Text(
                            it.visuals.message, Modifier.padding(horizontal = 20.dp).background(MaterialTheme.colorScheme.inverseSurface, RoundedCornerShape(24.dp)).padding(horizontal = 22.dp, vertical = 14.dp),
                            color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }

            talking?.let { t -> TalkSheet(vm, t) { talking = null } }
            erasing?.let { e -> ConfirmForever(1, { erasing = null }) { vm.forget(listOf(e)); erasing = null } }
            moving?.let { m -> AlbumSheet(vm, listOf(m), false, { moving = null }) { id, _, _ -> vm.move(listOf(m), id); moving = null } }
            deleting?.let { d -> ConfirmTrash(1, { deleting = null }) { vm.trashFamily(listOf(d)); deleting = null } }
            vm.sending?.let { s ->
                AlbumSheet(vm, s, true, { vm.discard(s); vm.sending = null }) { album, wifi, viewers ->
                    Uploads.add(this@MainActivity, s, album, wifi, viewers)
                    vm.sending = null
                    if (Build.VERSION.SDK_INT >= 33) askNotify.launch(arrayOf(POST_NOTIFICATIONS))
                }
            }
        }
    }

    @Composable
    private fun Show(o: Open, change: (ChangeKind, List<Item>) -> Unit, move: (Item) -> Unit, delete: (Item) -> Unit, edit: (Item) -> Unit, talk: (Item) -> Unit, erase: (Item) -> Unit, hide: (List<Item>) -> Unit, close: () -> Unit) {
        val social = o.items.firstOrNull()?.isFamily == true && !o.trash
        // Keep the viewer in step with deletes and favourites made while it is open.
        val source = when { o.outside -> null; o.items.firstOrNull()?.isPrivate == true -> vm.vault; o.items.firstOrNull()?.isFamily == true -> if (o.trash) vm.familyTrash else vm.family; o.trash -> vm.localTrash; else -> vm.local }
        val items = remember(o, source) { if (source == null) o.items else source.associateBy { it.id }.let { m -> o.items.mapNotNull { m[it.id] } } }
        Viewer(
            items, o.id,
            subtitle = { i -> if (i.isFamily) vm.info?.let { f -> (if (i.ownerId == f.me) tr("Sent by you", "आपने भेजा") else f.nameOf(i.ownerId).let { tr("From $it", "$it ने भेजा") }) + if (i.viewers != null) tr(", not everyone", ", सबको नहीं") else "" } else i.albumName },
            seenBy = { i -> i.viewers?.let { v -> vm.info?.let { f -> (listOfNotNull(i.ownerId) + v).joinToString(", ") { f.nameOf(it) } } } },
            details = { i -> if (i.isFamily) vm.info?.albums?.find { it.id == i.albumId }?.let { tr("Album", "एल्बम") to it.name } else i.albumName?.let { tr("Folder", "फ़ोल्डर") to it } },
            actions = { i ->
                val mine = vm.info?.let { it.isAdmin || i.ownerId == it.me } == true
                val restore = tr("Restore", "वापस लाएँ")
                val del = tr("Delete", "हटाएँ")
                val shareIt = Action(Icons.Rounded.Share, tr("Share", "शेयर")) { share(listOf(it)) }
                when {
                    i.isPrivate -> listOf(
                        Action(Icons.Rounded.LockOpen, tr("Back to phone", "फ़ोन में वापस"), true) { vm.unhide(listOf(it)) },
                        Action(Icons.Rounded.DeleteForever, tr("Delete forever", "हमेशा के लिए मिटाएँ")) { erase(it) },
                    )
                    o.outside -> listOf(Action(Icons.Rounded.Groups, tr("Send to family", "परिवार को भेजें"), true) { vm.receive(listOf(it.uri)) })
                    i.isFamily && o.trash -> if (mine) listOf(Action(Icons.Rounded.RestoreFromTrash, restore, true) { vm.restoreFamily(listOf(it)) }) else emptyList()
                    i.isFamily -> listOfNotNull(
                        Action(Icons.Rounded.Download, tr("Save", "सेव"), true) { vm.save(listOf(it)) }, shareIt,
                        Action(Icons.Rounded.PhotoAlbum, tr("Album", "एल्बम")) { move(it) },
                        if (mine) Action(Icons.Rounded.Delete, del) { delete(it) } else null,
                    )
                    o.trash -> listOf(
                        Action(Icons.Rounded.RestoreFromTrash, restore, true) { change(ChangeKind.Restore, listOf(it)) },
                        Action(Icons.Rounded.DeleteForever, tr("Delete forever", "हमेशा के लिए मिटाएँ")) { change(ChangeKind.Delete, listOf(it)) },
                    )
                    else -> listOf(
                        Action(Icons.Rounded.Groups, tr("Family", "परिवार"), true) { vm.startSending(listOf(it)) }, shareIt,
                        Action(if (i.favourite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, tr("Favorite", "पसंद")) { change(if (it.favourite) ChangeKind.Unfavourite else ChangeKind.Favourite, listOf(it)) },
                        Action(Icons.Rounded.Edit, tr("Edit", "एडिट")) { if (it.isVideo) startActivity(editIntent(it)) else edit(it) },
                        Action(Icons.Rounded.Lock, tr("Private", "निजी")) { hide(listOf(it)) },
                        Action(Icons.Rounded.Delete, del) { change(ChangeKind.Trash, listOf(it)) },
                    )
                }
            },
            onLike = if (social) vm::like else null, onTalk = if (social) talk else null, onClose = close,
        )
    }
}
