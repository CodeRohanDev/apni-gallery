package com.apnigallery.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val SMALLEST = 0.1f

/**
 * Moves one corner (0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right) or the whole box (4).
 * Everything is in 0..1 of the picture. [shape] is the wanted width / height, [picture] the picture's own.
 */
fun dragCrop(r: Rect, handle: Int, dx: Float, dy: Float, shape: Float?, picture: Float): Rect {
    if (handle == 4) {
        val x = dx.coerceIn(-r.left, 1f - r.right)
        val y = dy.coerceIn(-r.top, 1f - r.bottom)
        return Rect(r.left + x, r.top + y, r.right + x, r.bottom + y)
    }
    val left = handle % 2 == 0
    val top = handle < 2
    var w = if (left) r.right - (r.left + dx) else r.right + dx - r.left
    var h = if (top) r.bottom - (r.top + dy) else r.bottom + dy - r.top
    val roomW = if (left) r.right else 1f - r.left
    val roomH = if (top) r.bottom else 1f - r.top
    w = w.coerceIn(minOf(SMALLEST, roomW), roomW)
    h = h.coerceIn(minOf(SMALLEST, roomH), roomH)
    if (shape != null) { // w * picture / h == shape
        h = w * picture / shape
        if (h > roomH) { h = roomH; w = h * shape / picture }
    }
    return Rect(if (left) r.right - w else r.left, if (top) r.bottom - h else r.top, if (left) r.right else r.left + w, if (top) r.bottom else r.top + h)
}

private fun largest(shape: Float, picture: Float): Rect {
    val w = minOf(1f, shape / picture)
    val h = minOf(1f, picture / shape)
    return Rect((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
}

private class Look2(val en: String, val hi: String, val matrix: FloatArray?)
private fun tint(r: Float, g: Float, b: Float, lift: Float = 0f) = floatArrayOf(r, 0f, 0f, 0f, lift, 0f, g, 0f, 0f, lift, 0f, 0f, b, 0f, lift, 0f, 0f, 0f, 1f, 0f)
private val filters = listOf(
    Look2("Original", "असली", null),
    Look2("Vivid", "चटक", ColorMatrix().apply { setToSaturation(1.45f) }.values),
    Look2("Warm", "गर्म", tint(1.1f, 1.02f, .88f)),
    Look2("Cool", "ठंडा", tint(.9f, 1f, 1.12f)),
    Look2("Fade", "हल्का", tint(.84f, .84f, .84f, 32f)),
    Look2("Old", "पुराना", floatArrayOf(.393f, .769f, .189f, 0f, 0f, .349f, .686f, .168f, 0f, 0f, .272f, .534f, .131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)),
    Look2("B & W", "श्वेत-श्याम", ColorMatrix().apply { setToSaturation(0f) }.values),
)

private fun colors(filter: Int, light: Float, contrast: Float, color: Float): FloatArray {
    val m = android.graphics.ColorMatrix(filters[filter].matrix ?: ColorMatrix().values)
    m.postConcat(android.graphics.ColorMatrix().apply { setSaturation(1f + color) })
    val c = 1f + contrast * .6f
    val o = 128f * (1 - c) + light * 90f
    m.postConcat(android.graphics.ColorMatrix(tint(c, c, c, o)))
    return m.array
}

@Composable
fun EditorScreen(item: Item, vm: GalleryVM, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var crop by remember { mutableStateOf(Rect(0f, 0f, 1f, 1f)) }
    var shape by remember { mutableStateOf<Float?>(null) }
    var filter by remember { mutableIntStateOf(0) }
    var light by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(0f) }
    var color by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(item.id) {
        bmp = withContext(Dispatchers.IO) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, item.uri)) { d, info, _ ->
                    // ponytail: edits are saved at up to 4096 px so older phones don't run out of memory
                    val k = minOf(1f, 4096f / maxOf(info.size.width, info.size.height))
                    d.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt()); d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
        }
        failed = bmp == null
    }
    BackHandler { if (changed) leaving = true else onBack() }
    fun turn(m: Matrix) = scope.launch {
        bmp?.let { b -> bmp = withContext(Dispatchers.Default) { Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true) } }
        crop = Rect(0f, 0f, 1f, 1f); shape = null; changed = true
    }
    val matrix = colors(filter, light, contrast, color)

    Column(Modifier.fillMaxSize().background(Ink).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Tile(Icons.Rounded.Close, tr("Close", "बंद करें"), fill = Color.White.copy(.12f), on = Color.White) { if (changed) leaving = true else onBack() }
            BigButton(tr("Save copy", "कॉपी सेव करें"), kind = Kind.Marigold, height = 48.dp, enabled = changed && bmp != null, busy = saving) {
                saving = true
                scope.launch {
                    try { save(context, item, bmp!!, crop, matrix); vm.say(tr("Saved. The original is unchanged.", "सेव हो गया। असली फ़ोटो वैसी ही है।")); vm.loadLocal(); onBack() }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { vm.say(tr("Could not save. Is the phone full?", "सेव नहीं हुआ। क्या फ़ोन भरा है?")) }
                    saving = false
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(20.dp), Alignment.Center) {
            val b = bmp
            if (failed) Text(tr("This photo can't be edited", "यह फ़ोटो एडिट नहीं हो सकती"), color = Color.White)
            else if (b == null) CircularProgressIndicator(color = Marigold)
            else {
                val picture = b.width.toFloat() / b.height
                BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
                    val wide = maxWidth / maxHeight < picture
                    Box(
                        (if (wide) Modifier.fillMaxWidth() else Modifier.fillMaxHeight()).aspectRatio(picture, !wide)
                            .drawWithContent {
                                drawContent()
                                val r = Rect(crop.left * size.width, crop.top * size.height, crop.right * size.width, crop.bottom * size.height)
                                val shade = Ink.copy(if (tab == 0) .62f else 1f)
                                drawRect(shade, Offset.Zero, Size(size.width, r.top)); drawRect(shade, Offset(0f, r.bottom), Size(size.width, size.height - r.bottom))
                                drawRect(shade, Offset(0f, r.top), Size(r.left, r.height)); drawRect(shade, Offset(r.right, r.top), Size(size.width - r.right, r.height))
                                if (tab == 0) {
                                    drawRect(Color.White, r.topLeft, r.size, style = Stroke(2.dp.toPx()))
                                    for (i in 1..2) {
                                        drawLine(Color.White.copy(.4f), Offset(r.left + r.width * i / 3, r.top), Offset(r.left + r.width * i / 3, r.bottom)); drawLine(Color.White.copy(.4f), Offset(r.left, r.top + r.height * i / 3), Offset(r.right, r.top + r.height * i / 3))
                                    }
                                    for (c in listOf(r.topLeft, r.topRight, r.bottomLeft, r.bottomRight)) { drawCircle(Marigold, 10.dp.toPx(), c); drawCircle(Ink, 4.dp.toPx(), c) }
                                }
                            }
                            .pointerInput(tab, picture) {
                                if (tab != 0) return@pointerInput
                                var handle = 4
                                detectDragGestures(onDragStart = { at ->
                                    val corners = listOf(crop.topLeft, crop.topRight, crop.bottomLeft, crop.bottomRight).map { Offset(it.x * size.width, it.y * size.height) }
                                    val nearest = corners.indices.minBy { (corners[it] - at).getDistance() }
                                    handle = if ((corners[nearest] - at).getDistance() < 48.dp.toPx()) nearest else 4
                                }) { change, d -> change.consume(); crop = dragCrop(crop, handle, d.x / size.width, d.y / size.height, shape, picture); changed = true }
                            },
                    ) { Image(remember(b) { b.asImageBitmap() }, item.name, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = ColorFilter.colorMatrix(ColorMatrix(matrix))) }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(148.dp), Alignment.Center) {
            when (tab) {
                0 -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Tile(Icons.AutoMirrored.Rounded.RotateRight, tr("Rotate", "घुमाएँ"), fill = Color.White.copy(.12f), on = Color.White) { turn(Matrix().apply { postRotate(90f) }) }
                        Tile(Icons.Rounded.Flip, tr("Flip", "पलटें"), fill = Color.White.copy(.12f), on = Color.White) { turn(Matrix().apply { postScale(-1f, 1f) }) }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                        listOf<Pair<String, Float?>>(tr("Free", "खुला") to null, "1:1" to 1f, "4:3" to 4f / 3, "3:4" to 3f / 4, "16:9" to 16f / 9, "9:16" to 9f / 16).forEach { (name, s) ->
                            Choice(name, shape == s) { shape = s; bmp?.let { crop = if (s == null) Rect(0f, 0f, 1f, 1f) else largest(s, it.width.toFloat() / it.height) }; changed = true }
                        }
                    }
                }
                1 -> Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
                    val b = bmp
                    val small = remember(b) { b?.let { Bitmap.createScaledBitmap(it, 160, (160 * it.height / it.width).coerceIn(40, 400), true).asImageBitmap() } }
                    filters.forEachIndexed { i, f ->
                        Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable { filter = i; changed = true }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(76.dp).border(if (i == filter) 3.dp else 0.dp, if (i == filter) Marigold else Color.Transparent, RoundedCornerShape(18.dp)).padding(4.dp).clip(RoundedCornerShape(15.dp))) {
                                small?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = f.matrix?.let { m -> ColorFilter.colorMatrix(ColorMatrix(m)) }) }
                            }
                            Text(tr(f.en, f.hi), Modifier.padding(6.dp), Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                else -> Column(Modifier.padding(horizontal = 22.dp)) {
                    Knob(Icons.Rounded.LightMode, tr("Light", "रोशनी"), light) { light = it; changed = true }
                    Knob(Icons.Rounded.Contrast, tr("Contrast", "कंट्रास्ट"), contrast) { contrast = it; changed = true }
                    Knob(Icons.Rounded.Palette, tr("Color", "रंग"), color) { color = it; changed = true }
                }
            }
        }
        Slider(listOf(Icons.Rounded.Crop to tr("Crop", "काटें"), Icons.Rounded.AutoAwesome to tr("Filters", "फ़िल्टर"), Icons.Rounded.Tune to tr("Adjust", "सुधारें")), tab, Modifier.fillMaxWidth().padding(16.dp, 10.dp), track = Color.White.copy(.12f), off = Color.White.copy(.8f)) { tab = it }
    }
    if (leaving) Confirm(tr("Discard your changes?", "बदलाव छोड़ दें?"), tr("The photo stays as it was.", "फ़ोटो पहले जैसी रहेगी।"), tr("Discard", "छोड़ दें"), { leaving = false }) { leaving = false; onBack() }
}

@Composable
private fun Choice(name: String, on: Boolean, onClick: () -> Unit) = Box(Modifier.height(40.dp).clip(CircleShape).background(if (on) Marigold else Color.White.copy(.12f)).clickable(onClick = onClick).padding(horizontal = 16.dp), Alignment.Center) {
    Text(name, color = if (on) Ink else Color.White, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun Knob(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, value: Float, onChange: (Float) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(20.dp), Color.White)
    Text(name, Modifier.padding(start = 10.dp).width(82.dp), Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
    androidx.compose.material3.Slider(value, { onChange(if (kotlin.math.abs(it) < .04f) 0f else it) }, Modifier.weight(1f).height(44.dp), valueRange = -1f..1f, colors = SliderDefaults.colors(Marigold, Marigold, inactiveTrackColor = Color.White.copy(.28f)))
}

private suspend fun save(context: Context, item: Item, b: Bitmap, crop: Rect, matrix: FloatArray) = withContext(Dispatchers.IO) {
    val x = (crop.left * b.width).toInt().coerceIn(0, b.width - 1)
    val y = (crop.top * b.height).toInt().coerceIn(0, b.height - 1)
    val w = (crop.width * b.width).toInt().coerceIn(1, b.width - x)
    val h = (crop.height * b.height).toInt().coerceIn(1, b.height - y)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(out).drawBitmap(b, -x.toFloat(), -y.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(matrix) })
    val uri = publish(context, item.name.substringBeforeLast('.') + "_edit.jpg", "image/jpeg", item.taken) { if (!out.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw java.io.IOException("jpeg") }
    // Keep the day it was taken, so the copy sits beside the original
    runCatching {
        context.contentResolver.openFileDescriptor(uri, "rw")!!.use {
            ExifInterface(it.fileDescriptor).apply {
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, Instant.ofEpochMilli(item.taken).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))); saveAttributes()
            }
        }
        context.contentResolver.update(uri, android.content.ContentValues().apply { put(MediaStore.MediaColumns.DATE_TAKEN, item.taken) }, null, null)
    }
}
