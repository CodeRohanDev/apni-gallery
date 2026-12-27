package com.apnigallery.app

import android.Manifest.permission.ACCESS_MEDIA_LOCATION
import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Bitmap
import android.provider.MediaStore
import android.util.Size
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

@Composable
fun MapScreen(vm: GalleryVM, open: OpenItem, onBack: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.checkSelfPermission(ACCESS_MEDIA_LOCATION) == PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { allowed = it }
    var spots by remember { mutableStateOf<Map<String, Places.Spot>?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var near by remember { mutableStateOf<List<Item>?>(null) } // photos at the tapped place
    val local = vm.local
    LaunchedEffect(allowed, local) {
        if (allowed && local != null) {
            spots = Places.find(context, local) { progress = it }
            Places.name(context, local)
        }
    }
    near?.let { n ->
        BackHandler { near = null }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            MediaGrid(n, emptySet(), {}, { i, at -> open(n, i, false, at) }) { Header(spots?.get(n[0].id)?.name?.substringBefore(',') ?: tr("This place", "यह जगह"), counts(n), { near = null }) }
        }
        return
    }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Header(tr("Map", "नक़्शा"), spots?.let { tr("${it.size} photos with a place", "${it.size} फ़ोटो की जगह पता है") }, onBack)
        val s = spots
        when {
            !allowed -> Empty(tr("See where photos were taken", "देखें फ़ोटो कहाँ खींची गई"), tr("Allow access to photo locations. They are read on this phone and never sent to your family.", "फ़ोटो की जगह देखने की इजाज़त दें। यह इसी फ़ोन में रहती है, परिवार को नहीं जाती।"), 2, tr("Allow", "इजाज़त दें")) { ask.launch(ACCESS_MEDIA_LOCATION) }
            s == null -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                CircularProgressIndicator({ progress }, Modifier.size(64.dp), strokeWidth = 7.dp)
                Text(tr("Looking through your photos", "फ़ोटो देखी जा रही हैं"), Modifier.padding(top = 18.dp), style = MaterialTheme.typography.titleMedium)
            }
            s.isEmpty() -> Empty(tr("No places found", "कोई जगह नहीं मिली"), tr("Turn on location in your camera's settings. New photos will then show up here.", "कैमरे की सेटिंग में लोकेशन चालू करें। फिर नई फ़ोटो यहाँ दिखेंगी।"), 2)
            else -> PhotoMap(s, isDark(), Modifier.weight(1f).padding(horizontal = 12.dp).navigationBarsPadding().padding(bottom = 12.dp).clip(RoundedCornerShape(28.dp))) { ids -> near = local.orEmpty().filter { it.id in ids } .takeIf { it.isNotEmpty() } }
        }
    }
}

// The page is ours; the address only tells the map service which app is asking.
private const val PAGE = "${BuildConfig.API_URL}/map/"

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PhotoMap(spots: Map<String, Places.Spot>, dark: Boolean, modifier: Modifier, onOpen: (Set<String>) -> Unit) {
    val opened by rememberUpdatedState(onOpen)
    val data = remember(spots) { JSONArray(spots.map { (id, s) -> JSONArray(listOf(id, s.lat, s.lon)) }).toString() }
    AndroidView({ c ->
        WebView(c).apply {
            // Without a fixed size the page thinks it is 0 px tall
            layoutParams = android.view.ViewGroup.LayoutParams(-1, -1)
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.userAgentString = "ApniGallery/${BuildConfig.VERSION_NAME} ${settings.userAgentString}"
            addJavascriptInterface(object {
                @JavascriptInterface fun open(ids: String) { post { opened(ids.split(',').toSet()) } }
            }, "app")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val url = request.url.toString()
                    if (!url.startsWith(PAGE)) return if (request.url.host == "tile.openstreetmap.org") null else WebResourceResponse("text/plain", null, null)
                    val path = url.removePrefix(PAGE)
                    return runCatching {
                        if (path.startsWith("thumb/")) {
                            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, path.removePrefix("thumb/").toLong())
                            val out = ByteArrayOutputStream().also { c.contentResolver.loadThumbnail(uri, Size(160, 160), null).compress(Bitmap.CompressFormat.JPEG, 80, it) }
                            WebResourceResponse("image/jpeg", null, ByteArrayInputStream(out.toByteArray()))
                        } else {
                            val file = path.ifEmpty { "index.html" }
                            WebResourceResponse(if (file.endsWith(".js")) "text/javascript" else if (file.endsWith(".css")) "text/css" else "text/html", "utf-8", c.assets.open("map/$file"))
                        }
                    }.getOrElse { WebResourceResponse("text/plain", null, null) }
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                    return true
                }
                override fun onPageFinished(view: WebView, url: String) { view.evaluateJavascript("show($data,$dark)", null) }
            }
            loadUrl(PAGE)
        }
    }, modifier, onRelease = { it.destroy() })
}
