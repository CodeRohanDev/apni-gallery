package com.apnigallery.app

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** One photo or video, on the phone or in the family space. */
data class Item(
    val id: String,
    val uri: Uri,
    val thumb: Any,
    val name: String,
    val mime: String,
    val size: Long,
    val width: Int,
    val height: Int,
    val duration: Long,
    val taken: Long,
    val albumId: String?,
    val albumName: String? = null,
    val ownerId: String? = null,
    val favourite: Boolean = false,
    val added: Long = 0, // seconds, phone items only
    val likes: Int = 0,
    val comments: Int = 0,
    val liked: Boolean = false,
    /** Chosen people besides the sender; null means the whole family. */
    val viewers: List<String>? = null,
) {
    val isVideo get() = mime.startsWith("video/")
    val isFamily get() = ownerId != null
    /** Lives in this app's locked folder, not in the phone's gallery. */
    val isPrivate get() = uri.scheme == "file"
}

data class Member(val id: String, val name: String, val admin: Boolean, val active: Boolean, /** Version of their picture; 0 = none. */ val photo: Long = 0) {
    /** People in the family tree have ids starting with "t:". */
    val path get() = if (id.startsWith("t:")) "/tree/${id.drop(2)}/photo" else "/members/$id/photo"
    val picture get() = "${BuildConfig.API_URL}$path?v=$photo"
}
data class Album(val id: String, val name: String, val ownerId: String?)
/** Birthday or anniversary. [date] is MM-DD; the year is often not known. */
data class Day(val id: String, val birthday: Boolean, val name: String, val date: String, val year: Int?, val ownerId: String)
data class Family(val me: String, val members: List<Member>, val albums: List<Album>, val used: Long, val limit: Long, val days: List<Day> = emptyList(), val tree: List<Relative> = emptyList()) {
    /** Everyone whose picture can be used to find them in photos. */
    val pictured get() = members + tree.filter { it.memberId == null }.map { it.asMember(this) }
    val isAdmin get() = members.any { it.id == me && it.admin }
    fun nameOf(id: String?) = if (id == me) tr("You", "आप") else members.find { it.id == id }?.name ?: "?"
}

/** The server said no. Network trouble stays an IOException. */
class ApiException(val code: Int, message: String) : Exception(message)

object Api {
    private const val BASE = BuildConfig.API_URL
    private lateinit var prefs: SharedPreferences
    val signedIn = MutableStateFlow(false)

    fun init(context: Context) {
        prefs = context.getSharedPreferences("auth", Context.MODE_PRIVATE)
        saved = File(context.filesDir, "family").apply { mkdirs() }
        signedIn.value = token != null
    }

    private var token: String?
        get() = prefs.getString("token", null)
        set(v) {
            prefs.edit(commit = true) { putString("token", v) }
            signedIn.value = v != null
            if (v == null) saved.listFiles()?.forEach { it.delete() }
        }

    /** Adds the token only for our own server, so it can't leak to another host. */
    val client: OkHttpClient by lazy {
        val home = BASE.toHttpUrl()
        OkHttpClient.Builder()
            .readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val r = chain.request()
                val ours = r.url.host == home.host && r.url.port == home.port && r.url.scheme == home.scheme
                val t = token
                chain.proceed(if (ours && t != null) r.newBuilder().header("Authorization", "Bearer $t").build() else r)
            }
            .build()
    }

    suspend fun call(method: String, path: String, json: JSONObject? = null, raw: RequestBody? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val body = raw ?: json?.toString()?.toRequestBody("application/json".toMediaType())
                ?: if (method == "GET" || method == "DELETE") null else ByteArray(0).toRequestBody()
            client.newCall(Request.Builder().url(BASE + path).method(method, body).build()).execute().use { r ->
                val data = runCatching { JSONObject(r.body.string()) }.getOrDefault(JSONObject())
                if (!r.isSuccessful) {
                    if (r.code == 401 && path != "/join") token = null
                    throw ApiException(r.code, data.optString("error", "Server error ${r.code}"))
                }
                data
            }
        }

    /** Downloads one of our own files. */
    suspend fun bytes(path: String): ByteArray = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(BASE + path).build()).execute().use { r -> if (!r.isSuccessful) throw ApiException(r.code, tr("Download failed", "डाउनलोड नहीं हुआ")); r.body.bytes() }
    }

    suspend fun join(code: String, name: String) {
        Prefs.newsSince = System.currentTimeMillis() // news starts now, not with everything ever sent
        token = call("POST", "/join", JSONObject().put("code", code).put("name", name)).getString("token")
    }

    // The last list of family photos, so the app opens at once and also without internet
    private lateinit var saved: File
    private fun keep(name: String, text: String) { val tmp = File(saved, "$name.tmp"); tmp.writeText(text); if (signedIn.value) tmp.renameTo(File(saved, name)) else tmp.delete() }
    suspend fun remembered(): Pair<Family, List<Item>>? = withContext(Dispatchers.IO) {
        runCatching { family(JSONObject(File(saved, "family").readText())) to JSONArray(File(saved, "media").readText()).objects().map(::item) }.getOrNull()
    }

    suspend fun family(): Family = call("GET", "/family").let { o -> withContext(Dispatchers.IO) { keep("family", o.toString()) }; family(o) }
    private fun family(o: JSONObject) =
        Family(
            o.getString("me"),
            o.getJSONArray("members").objects().map { Member(it.getString("id"), it.getString("name"), it.getInt("is_admin") == 1, it.getInt("active") == 1, it.optLong("photo")) },
            o.getJSONArray("albums").objects().map { Album(it.getString("id"), it.getString("name"), it.text("owner_id")) },
            o.getLong("used"), o.getLong("limit"),
            o.getJSONArray("days").objects().map { Day(it.getString("id"), it.getString("kind") == "birthday", it.getString("name"), it.getString("date"), if (it.isNull("year")) null else it.getInt("year"), it.getString("owner_id")) },
            o.optJSONArray("tree")?.objects().orEmpty().map { r -> // missing in lists saved by older versions
                fun year(k: String) = if (r.isNull(k)) null else r.getInt(k)
                Relative(r.getString("id"), r.getString("name"), year("born"), year("died"), r.text("member_id"), r.text("parent1"), r.text("parent2"), r.text("partner"), r.optLong("photo"), r.getString("owner_id"))
            },
        )

    private fun item(it: JSONObject): Item {
        val id = it.getString("id")
        return Item(
            id, "$BASE/media/$id/file".toUri(), "$BASE/media/$id/thumb", it.getString("name"), it.getString("mime"),
            it.getLong("size"), it.getInt("width"), it.getInt("height"), it.getLong("duration"), it.getLong("taken_at"),
            it.text("album_id"), ownerId = it.getString("owner_id"),
            likes = it.optInt("likes"), comments = it.optInt("comments"), liked = it.optInt("liked") == 1,
            viewers = it.text("viewers")?.let { v -> JSONArray(v).let { a -> List(a.length()) { n -> a.getString(n) } } },
        )
    }

    /** Calls [onPage] with everything loaded so far, so the newest photos show at once. */
    suspend fun media(trash: Boolean, onPage: suspend (List<Item>, last: Boolean) -> Unit) {
        val all = mutableListOf<Item>()
        val raw = JSONArray()
        var next: String? = null
        do {
            val q = listOfNotNull("trash=1".takeIf { trash }, next?.let { "before=$it" }).joinToString("&")
            val page = call("GET", "/media?$q")
            page.getJSONArray("items").objects().forEach { all += item(it); raw.put(it) }
            next = if (page.isNull("next")) null else page.getString("next")
            onPage(all.toList(), next == null)
        } while (next != null)
        if (!trash) withContext(Dispatchers.IO) { keep("media", raw.toString()) }
    }
}

fun JSONObject.text(key: String): String? = if (isNull(key)) null else getString(key)
fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

fun Throwable.friendly(): String = when (this) {
    is ApiException -> when (code) {
        401 -> tr("This phone was signed out. Ask the admin for a new code.", "इस फ़ोन का लॉगिन बंद हो गया है। एडमिन से नया कोड लें।")
        403 -> if (message!!.contains("Code")) tr("That code is wrong or has expired.", "कोड ग़लत है या पुराना हो गया है।")
        else tr("Only the sender or the admin can do this.", "यह सिर्फ़ भेजने वाला या एडमिन कर सकता है।")
        507 -> tr("Family storage is full.", "परिवार का स्टोरेज भर गया है।")
        else -> message ?: tr("The server has a problem. Try again.", "सर्वर में दिक्कत है। फिर कोशिश करें।")
    }
    is java.io.IOException -> tr("No internet connection. Try again.", "इंटरनेट नहीं चल रहा। फिर कोशिश करें।")
    else -> message ?: tr("Something went wrong. Try again.", "कुछ गड़बड़ हुई। फिर कोशिश करें।")
}
