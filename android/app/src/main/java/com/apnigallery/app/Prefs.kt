package com.apnigallery.app

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.util.Locale

/** Language and theme. Compose state, so the whole app switches the moment they change. */
object Prefs {
    private lateinit var store: SharedPreferences
    /** "en" or "hi"; null until chosen on first start. */
    var lang by mutableStateOf<String?>(null); private set
    /** "system", "light" or "dark" */
    var theme by mutableStateOf("system"); private set
    /** Ask for fingerprint or phone lock when the app opens. */
    var lock by mutableStateOf(false); private set
    /** Folder id -> send photos added after this time (seconds). */
    var auto by mutableStateOf<Map<String, Long>>(emptyMap()); private set
    var autoWifi by mutableStateOf(true); private set
    var notify by mutableStateOf(true); private set
    var newsSince: Long
        get() = store.getLong("newsSince", 0)
        set(v) = store.edit { putLong("newsSince", v) }
    /** This phone's Firebase id, once Google has given one. */
    var push: String?
        get() = store.getString("push", null)
        set(v) = store.edit { putString("push", v) }
    /** Look for faces, on this phone only. Off until the person asks. */
    var faces by mutableStateOf(false); private set
    /** The last date birthdays were announced. */
    var daySeen: String?
        get() = store.getString("daySeen", null)
        set(v) = store.edit { putString("daySeen", v) }
    /** The last month whose video was announced. */
    var monthSeen: String?
        get() = store.getString("monthSeen", null)
        set(v) = store.edit { putString("monthSeen", v) }
    var treeTitle: String
        get() = store.getString("treeTitle", null).orEmpty()
        set(v) = store.edit { putString("treeTitle", v) }
    var vine: Boolean
        get() = store.getBoolean("vine", false)
        set(v) = store.edit { putBoolean("vine", v) }
    var treePaper: Int
        get() = store.getInt("treePaper", 0).coerceIn(papers.indices)
        set(v) = store.edit { putInt("treePaper", v) }
    val hindi get() = lang == "hi"
    val locale: Locale get() = if (hindi) Locale.forLanguageTag("hi-IN") else Locale.ENGLISH

    fun init(context: Context) {
        store = context.getSharedPreferences("ui", Context.MODE_PRIVATE)
        lang = store.getString("lang", null)
        theme = store.getString("theme", "system")!!
        lock = store.getBoolean("lock", false)
        autoWifi = store.getBoolean("autoWifi", true)
        faces = store.getBoolean("faces", false)
        notify = store.getBoolean("notify", true)
        auto = org.json.JSONObject(store.getString("auto", "{}")!!).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } }
    }
    fun chooseLock(v: Boolean) { lock = v; store.edit { putBoolean("lock", v) } }
    fun chooseAutoWifi(v: Boolean) { autoWifi = v; store.edit { putBoolean("autoWifi", v) } }
    fun chooseFaces(v: Boolean) { faces = v; store.edit { putBoolean("faces", v) } }
    fun chooseNotify(v: Boolean) { notify = v; store.edit { putBoolean("notify", v) } }
    @Synchronized fun setAuto(folder: String, since: Long?) {
        auto = if (since == null) auto - folder else auto + (folder to since)
        store.edit(commit = true) { putString("auto", org.json.JSONObject(auto).toString()) }
    }
    fun chooseLang(v: String) { lang = v; store.edit { putString("lang", v) } }
    fun chooseTheme(v: String) { theme = v; store.edit { putString("theme", v) } }
}

/** Both languages side by side, so one can't be forgotten. */
fun tr(en: String, hi: String) = if (Prefs.hindi) hi else en
