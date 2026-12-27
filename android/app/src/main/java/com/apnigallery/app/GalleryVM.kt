package com.apnigallery.app

import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

class GalleryVM(private val app: Application) : AndroidViewModel(app) {
    var local by mutableStateOf<List<Item>?>(null); private set
    var localTrash by mutableStateOf<List<Item>>(emptyList()); private set
    var family by mutableStateOf<List<Item>?>(null); private set
    var familyTrash by mutableStateOf<List<Item>>(emptyList()); private set
    var info by mutableStateOf<Family?>(null); private set
    var refreshing by mutableStateOf(false); private set
    var familyError by mutableStateOf<String?>(null); private set

    /** Items waiting for the "send to family" sheet. */
    /** Hides the bottom dock while a selection toolbar is showing. */
    var selecting by mutableStateOf(false)
    var sending by mutableStateOf<List<Item>?>(null)
    var sendAlbum: String? = null // album already chosen for [sending]
    /** Whose photos the People page should open with. */
    var person: Person? = null
    /** A photo to pick one face from: for a new person, or for a member's picture. */
    var choosing by mutableStateOf<Choosing?>(null)
    /** Photos open in the collage and video maker. */
    var creating by mutableStateOf<List<Item>?>(null)
    /** Title for [creating] when it is a month's video; null for the plain maker. */
    var filmTitle: String? = null; private set
    /** What the photo book and the TV show. */
    var showing: Pair<String, List<Item>>? = null
    val messages = Channel<String>(Channel.BUFFERED)

    private var localJob: Job? = null
    private var familyJob: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = loadLocal(wait = 400)
    }

    init {
        app.contentResolver.registerContentObserver(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), true, observer)
        viewModelScope.launch {
            Api.signedIn.collect { yes ->
                if (yes) refreshFamily() else { familyJob?.cancel(); family = null; info = null; familyTrash = emptyList(); refreshing = false; PhotoWidget.refresh(app); Faces.forgetFamily(app) }
            }
        }
        viewModelScope.launch { // show new uploads as they land
            Uploads.state.map { it.done }.distinctUntilChanged().drop(1).collect { delay(500); refreshFamily() }
        }
    }

    override fun onCleared() = app.contentResolver.unregisterContentObserver(observer)

    fun loadLocal(wait: Long = 0) {
        localJob?.cancel()
        localJob = viewModelScope.launch {
            delay(wait) // the camera and downloads fire many changes in a burst
            local = Local.load(app)
            AutoSend.run(app)
            localTrash = Local.load(app, trashed = true)
            lookForFaces()
        }
    }

    fun refreshFamily() {
        if (!Api.signedIn.value) return
        familyJob?.cancel()
        familyJob = viewModelScope.launch {
            refreshing = true
            try {
                if (family == null) Api.remembered()?.let { (f, items) -> info = f; family = items }
                info = Api.family()
                val had = family?.size ?: 0
                // While refreshing keep the longer old list on screen until the new one is complete.
                Api.media(trash = false) { items, last -> if (last || items.size >= had) family = items }
                Api.media(trash = true) { items, _ -> familyTrash = items }
                familyError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                familyError = e.friendly()
            }
            refreshing = false
            lookForFaces()
            PhotoWidget.refresh(app)
        }
    }
    fun lookForFaces() { if (Prefs.faces) Faces.scan(app, local.orEmpty() + family.orEmpty(), info?.pictured.orEmpty()) }

    var hiding: List<Item>? = null // waiting for a permission answer
    var vault by mutableStateOf<List<Item>>(emptyList()); private set
    fun loadVault() = viewModelScope.launch { vault = Vault.list(app) }

    /**
     * Copies into the private folder, then has Android delete the originals.
     * [delete] shows Android's own question and reports the answer; on "no" the private copies are dropped again.
     */
    fun hide(items: List<Item>, delete: (List<Item>, (Boolean) -> Unit) -> Unit) = viewModelScope.launch {
        say(tr("Moving to the private folder", "निजी फ़ोल्डर में डाल रहे हैं"))
        try {
            val copies = Vault.copyIn(app, items)
            delete(items) { yes ->
                if (yes) say(tr("Moved. Find it under More, Private.", "डाल दिया। और में जाकर निजी में देखें।")) else copies.forEach { it.second.delete() }
                loadVault(); loadLocal()
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { say(tr("Could not move it. Nothing was changed.", "नहीं हो पाया। कुछ बदला नहीं है।")) }
    }
    fun unhide(items: List<Item>) = viewModelScope.launch {
        try { Vault.restore(app, items); say(tr("Back in the Apni Gallery folder", "Apni Gallery फ़ोल्डर में वापस आ गया")) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { say(tr("Could not move everything back. Is the phone full?", "सब वापस नहीं आया। क्या फ़ोन भरा है?")) }
        loadVault(); loadLocal()
    }
    fun forget(items: List<Item>) { Vault.forget(items); loadVault() }

    /** Shows the heart at once, then tells the server. */
    fun like(item: Item) {
        val on = !item.liked
        fun put(v: Boolean) { family = family?.map { if (it.id == item.id && it.liked != v) it.copy(liked = v, likes = (it.likes + if (v) 1 else -1).coerceAtLeast(0)) else it } }
        put(on)
        viewModelScope.launch {
            try { Api.call("POST", "/media/${item.id}/like", JSONObject().put("on", on)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { put(!on); say(e.friendly()) }
        }
    }
    fun commented(id: String, count: Int) { family = family?.map { if (it.id == id) it.copy(comments = count) else it } }

    fun say(text: String) { messages.trySend(text) }

    /** Runs a family action, reports [done] or what went wrong, then reloads. */
    fun act(done: String?, block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
            done?.let(::say)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say(e.friendly())
        }
        refreshFamily()
    }

    fun trashFamily(items: List<Item>) = act(tr("Moved to trash. You can restore it for 30 days.", "ट्रैश में डाल दिया। 30 दिन तक वापस ला सकते हैं।")) {
        items.forEach { Api.call("DELETE", "/media/${it.id}") }
    }
    fun restoreFamily(items: List<Item>) = act(tr("Restored", "वापस आ गया")) { items.forEach { Api.call("POST", "/media/${it.id}/restore") } }
    fun move(items: List<Item>, albumId: String?) = act(tr("Album changed", "एल्बम बदल दिया")) {
        items.forEach { Api.call("PATCH", "/media/${it.id}", JSONObject().put("album_id", albumId ?: JSONObject.NULL)) }
    }
    suspend fun createAlbum(name: String): String? = try {
        info?.albums?.find { it.name.equals(name, ignoreCase = true) }?.id ?: Api.call("POST", "/albums", JSONObject().put("name", name)).getString("id").also { info = Api.family() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        say(e.friendly()); null
    }

    fun save(items: List<Item>) {
        say(tr("Saving ${items.size} to this phone", "${items.size} फ़ोन में सेव हो रहे हैं"))
        appScope.launch {
            try {
                items.forEach { Local.save(app, it) }
                say(tr("Saved in the Apni Gallery folder", "Apni Gallery फ़ोल्डर में सेव हो गया"))
            } catch (e: Exception) {
                say(e.friendly())
            }
        }
    }

    /** Photos only; tells the person when something was left out. */
    fun create(items: List<Item>) {
        val photos = items.filter { !it.isVideo }.take(MAX_PHOTOS)
        if (photos.isEmpty()) { say(tr("Choose photos, not videos", "फ़ोटो चुनें, वीडियो नहीं")); return }
        if (photos.size < items.size) say(tr("Using ${photos.size} photos. Videos and anything over $MAX_PHOTOS are left out.", "${photos.size} फ़ोटो ली हैं। वीडियो और $MAX_PHOTOS से ज़्यादा नहीं आतीं।"))
        filmTitle = null
        creating = photos.sortedBy { it.taken }
    }
    fun film(title: String, photos: List<Item>) { filmTitle = title; creating = photos }
    fun createFrom(uris: List<Uri>) = viewModelScope.launch { uris.mapNotNull { Local.import(app, it) }.takeIf { it.isNotEmpty() }?.let(::create) }

    fun startSending(items: List<Item>, album: String? = null) {
        sendAlbum = album
        if (Api.signedIn.value) sending = items
        else { discard(items); say(tr("Join your family first, in the Family tab", "पहले परिवार टैब में कोड डालकर जुड़ें")) }
    }

    fun receive(uris: List<Uri>, album: String? = null) = viewModelScope.launch {
        say(tr("Getting it ready", "तैयार कर रहे हैं"))
        val items = uris.mapNotNull { Local.import(app, it) }
        if (items.isEmpty()) say(tr("This photo or video could not be opened", "यह फ़ोटो या वीडियो नहीं खुला")) else startSending(items, album)
    }

    /** Drops copies made for a share the person cancelled. */
    fun discard(items: List<Item>) = items.forEach { if (it.uri.scheme == "file") java.io.File(it.uri.path!!).delete() }
}
