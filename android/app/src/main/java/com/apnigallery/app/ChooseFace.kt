package com.apnigallery.app

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min

/** Pick one face from [uri]: a picture for [member], or someone to look for when null. [name] is set when that someone is known already. */
class Choosing(val uri: Uri, val member: Member?, val pet: Boolean = false, val name: String? = null)

/** Shows the photo; when several people are in view, the person zooms (or taps) until only one is. */
@Composable
fun ChooseFace(ask: Choosing, vm: GalleryVM, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var faces by remember { mutableStateOf<List<Found>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Found?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var tapped by remember { mutableStateOf<Found?>(null) }
    BackHandler(onBack = onClose)
    LaunchedEffect(ask) {
        try {
            val b = withContext(Dispatchers.IO) {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, ask.uri)) { d, info, _ ->
                    val k = min(1f, 2000f / max(info.size.width, info.size.height))
                    d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1)); d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }
            photo = b
            faces = Faces.look(context, b, ask.pet)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("ApniGallery", "Photo not opened", e); failed = true }
    }

    // Picture pixels -> screen
    fun fit() = photo?.let { min(size.width.toFloat() / it.width, size.height.toFloat() / it.height) } ?: 1f
    fun toScreen(x: Float, y: Float): Offset {
        val b = photo ?: return Offset.Zero
        return Offset((x - b.width / 2f) * fit() * scale + pan.x + size.width / 2f, (y - b.height / 2f) * fit() * scale + pan.y + size.height / 2f)
    }
    fun move(at: Offset, by: Float, step: Offset) {
        val b = photo ?: return
        val next = (scale * by).coerceIn(1f, 14f)
        val c = at - Offset(size.width / 2f, size.height / 2f)
        val p = (pan - c) * (next / scale) + c + step
        val x = b.width * fit() * next / 2; val y = b.height * fit() * next / 2 // any part can be brought to the middle
        scale = next; pan = Offset(p.x.coerceIn(-x, x), p.y.coerceIn(-y, y))
    }
    val inView = faces.orEmpty().filter { f -> toScreen(f.box.centerX(), f.box.centerY()).let { it.x in 0f..size.width.toFloat() && it.y in 0f..size.height.toFloat() } }
    val one = tapped ?: inView.singleOrNull()
    val many = one == null && inView.size > 1

    fun save(n: String, f: Found) {
        naming = null; busy = true
        scope.launch {
            try { Faces.add(context, n, f, withContext(Dispatchers.Default) { portrait(photo!!, f, if (ask.pet) 1.1f else 1.8f) }, ask.pet); vm.lookForFaces() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("ApniGallery", "Person not added", e); vm.say(tr("Could not save. Is the phone full?", "सेव नहीं हुआ। क्या फ़ोन भरा है?")) }
            onClose()
        }
    }
    fun done(f: Found) {
        if (ask.member == null) { if (ask.name != null) save(ask.name, f) else naming = f; return }
        busy = true
        scope.launch {
            val jpg = withContext(Dispatchers.Default) { ByteArrayOutputStream().also { portrait(photo!!, f, 1.8f).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray() }
            vm.act(tr("Picture saved", "फ़ोटो लग गई")) { Api.call("PUT", ask.member.path, raw = jpg.toRequestBody()) }.join()
            onClose()
        }
    }

    Column(Modifier.fillMaxSize().background(Ink).pointerInput(Unit) { detectTapGestures { } }.systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Tile(Icons.Rounded.Close, tr("Close", "बंद करें"), fill = Color.White.copy(.12f), on = Color.White, onClick = onClose)
            Text(ask.member?.let { tr("Picture of ${it.name}", "${it.name} की फ़ोटो") } ?: ask.name ?: if (ask.pet) tr("Choose a pet", "पालतू चुनें") else tr("Choose a person", "व्यक्ति चुनें"), Modifier.weight(1f), Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 1)
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged { size = it }.pointerInput(photo) { detectTransformGestures { at, step, by, _ -> tapped = null; move(at, by, step) } }
                .pointerInput(photo, faces) {
                    detectTapGestures { at ->
                        // A tap on a face brings it close, for hands that find pinching hard
                        val f = faces.orEmpty().minByOrNull { (toScreen(it.box.centerX(), it.box.centerY()) - at).getDistance() } ?: return@detectTapGestures
                        tapped = f
                        val goal = (min(size.width, size.height) * .55f / (max(f.box.width(), f.box.height()) * fit())).coerceIn(1f, 14f)
                        val from = scale; val was = pan; val b = photo!!
                        val to = Offset(-(f.box.centerX() - b.width / 2f) * fit() * goal, -(f.box.centerY() - b.height / 2f) * fit() * goal)
                        scope.launch { animate(0f, 1f) { t, _ -> scale = from + (goal - from) * t; pan = was + (to - was) * t } }
                    }
                },
            Alignment.Center,
        ) {
            val b = photo
            if (failed) Text(tr("This photo could not be opened", "यह फ़ोटो नहीं खुली"), color = Color.White)
            else if (b == null) CircularProgressIndicator(color = Marigold)
            else Image(
                remember(b) { b.asImageBitmap() }, null,
                Modifier.fillMaxSize().drawWithContent {
                    drawContent()
                    faces.orEmpty().forEach { f ->
                        val a = toScreen(f.box.left, f.box.top); val z = toScreen(f.box.right, f.box.bottom)
                        drawRoundRect(if (f === one) Marigold else Color.White.copy(.75f), a, Size(z.x - a.x, z.y - a.y), androidx.compose.ui.geometry.CornerRadius(14.dp.toPx()), Stroke((if (f === one) 4 else 2).dp.toPx()))
                    }
                }.graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y },
                contentScale = ContentScale.Fit,
            )
        }
        Column(Modifier.fillMaxWidth().padding(18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
            Text(
                when {
                    failed -> tr("Go back and choose another one.", "वापस जाकर दूसरी चुनें।")
                    faces == null -> if (ask.pet) tr("Looking for pets", "पालतू ढूँढ रहे हैं") else tr("Looking for faces", "चेहरे ढूँढ रहे हैं")
                    faces!!.isEmpty() && ask.pet -> tr("No dog or cat found here. Choose a photo where your pet is bigger and clear.", "यहाँ कुत्ता या बिल्ली नहीं मिली। ऐसी फ़ोटो चुनें जिसमें आपका पालतू बड़ा और साफ़ दिखे।")
                    faces!!.isEmpty() -> tr("No clear face here. Choose a photo where the face is bigger.", "यहाँ कोई साफ़ चेहरा नहीं है। ऐसी फ़ोटो चुनें जिसमें चेहरा बड़ा हो।")
                    many && ask.pet -> tr("There are more pets here. Zoom in on one, or tap it.", "यहाँ एक से ज़्यादा पालतू हैं। एक पर ज़ूम करें, या उसे दबाएँ।")
                    many -> tr("There are more people here. Zoom in on one person, or tap their face.", "यहाँ एक से ज़्यादा लोग हैं। एक व्यक्ति पर ज़ूम करें, या उनका चेहरा दबाएँ।")
                    one == null && ask.pet -> tr("Move the photo until your pet is in view.", "फ़ोटो खिसकाएँ जब तक आपका पालतू न दिखे।")
                    one == null -> tr("Move the photo until a face is in view.", "फ़ोटो खिसकाएँ जब तक चेहरा न दिखे।")
                    ask.member != null -> tr("The whole family will see this picture.", "यह फ़ोटो पूरे परिवार को दिखेगी।")
                    ask.pet -> tr("Your pet will be found in your photos.", "आपके पालतू को फ़ोटो में ढूँढा जाएगा।")
                    else -> tr("This person will be found in your photos.", "इन्हें आपकी फ़ोटो में ढूँढा जाएगा।")
                }, Modifier.background(if (many) Marigold else Color.White.copy(.12f), RoundedCornerShape(20.dp)).padding(16.dp, 12.dp), if (many) Ink else Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall,
            )
            BigButton(if (ask.pet) tr("Use this pet", "यही पालतू लें") else tr("Use this face", "यही चेहरा लें"), Modifier.fillMaxWidth(), Icons.Rounded.Check, Kind.Marigold, enabled = one != null, busy = busy) { one?.let(::done) }
        }
    }
    naming?.let { f ->
        NameSheet(if (ask.pet) tr("What is your pet's name?", "आपके पालतू का नाम क्या है?") else tr("Who is this?", "यह कौन है?"), "", tr("Name", "नाम"), { naming = null }) { n -> save(n, f) }
    }
}

/** The face with room around it, as a 480 px square. */
private fun portrait(b: Bitmap, f: Found, room: Float): Bitmap {
    val side = (max(f.box.width(), f.box.height()) * room).coerceAtMost(min(b.width, b.height).toFloat())
    val x = (f.box.centerX() - side / 2).coerceIn(0f, b.width - side); val y = (f.box.centerY() - side / 2).coerceIn(0f, b.height - side)
    return Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888).also {
        android.graphics.Canvas(it).drawBitmap(b, android.graphics.Rect(x.toInt(), y.toInt(), (x + side).toInt(), (y + side).toInt()), android.graphics.Rect(0, 0, 480, 480), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    }
}
