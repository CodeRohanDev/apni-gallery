package com.apnigallery.app

import android.Manifest.permission.RECORD_AUDIO
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val LONGEST = 60_000L

/** A mic button; while recording, a bar with the time, cancel and send. */
@Composable
fun VoiceRecorder(say: (String) -> Unit, busy: Boolean, onRecording: (Boolean) -> Unit, onSend: (File, Long) -> Unit) {
    val context = LocalContext.current
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var began by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(0L) }

    fun stop(): Boolean { // false when nothing usable was recorded
        val r = recorder ?: return length > 0
        recorder = null
        length = (SystemClock.elapsedRealtime() - began).coerceAtMost(LONGEST)
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        return ok
    }
    fun drop() { stop(); file?.delete(); file = null; length = 0; onRecording(false) }
    fun start() {
        val f = File(context.cacheDir, "say-${UUID.randomUUID()}.m4a")
        @Suppress("DEPRECATION") val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44_100); r.setAudioEncodingBitRate(64_000)
            r.setOutputFile(f.path)
            r.prepare(); r.start()
            recorder = r; file = f; length = 0; began = SystemClock.elapsedRealtime(); onRecording(true)
        } catch (e: Exception) {
            r.release(); f.delete()
            say(tr("The microphone is busy. Close other apps and try again.", "माइक व्यस्त है। दूसरी ऐप बंद करके फिर कोशिश करें।"))
        }
    }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { if (it) start() else say(tr("Allow the microphone in phone settings to speak a comment", "बोलने के लिए फ़ोन की सेटिंग में माइक की इजाज़त दें")) }
    DisposableEffect(Unit) { onDispose { recorder?.let { runCatching { it.stop() }; it.release(); file?.delete() } } }
    // Leaving the app ends the recording but keeps it ready to send
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { if (recorder != null && !stop()) drop() }

    if (file == null) BigButton(tr("Speak a comment", "बोलकर टिप्पणी करें"), Modifier.fillMaxWidth().padding(top = 8.dp), Icons.Rounded.Mic, Kind.Quiet, enabled = !busy, height = 50.dp) {
        if (context.checkSelfPermission(RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start() else ask.launch(RECORD_AUDIO)
    } else {
        var now by remember { mutableLongStateOf(0L) }
        LaunchedEffect(recorder) { while (recorder != null) { now = SystemClock.elapsedRealtime() - began; if (now >= LONGEST) stop(); delay(100) } }
        Row(Modifier.padding(top = 8.dp).fillMaxWidth().background(Pink, CircleShape).padding(8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Tile(Icons.Rounded.Close, tr("Discard recording", "रिकॉर्डिंग हटाएँ"), fill = Ink.copy(.12f), on = Ink) { drop() }
            if (recorder != null) Icon(Icons.Rounded.Mic, null, tint = Ink)
            Text(if (recorder != null) tr("Speak now, ${clock(now)}", "बोलिए, ${clock(now)}") else tr("Ready, ${clock(length)}", "तैयार, ${clock(length)}"), Modifier.weight(1f), Ink, style = MaterialTheme.typography.titleMedium)
            Tile(Icons.AutoMirrored.Rounded.Send, tr("Send recording", "रिकॉर्डिंग भेजें"), Modifier.size(56.dp), Ink, androidx.compose.ui.graphics.Color.White) {
                val f = file
                if (busy || f == null) return@Tile
                if (!stop() || length < 500) { drop(); say(tr("Too short. Tap the mic and speak.", "बहुत छोटा है। माइक दबाकर बोलें।")) }
                else { onSend(f, length); file = null; length = 0; onRecording(false) }
            }
        }
    }
}

/** Plays one spoken comment. Starting another stops the first. */
@Composable
fun VoiceBubble(id: String, ms: Long, say: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var loading by remember { mutableStateOf(false) }
    var at by remember { mutableFloatStateOf(0f) }
    fun stop() { player?.release(); player = null; at = 0f }
    DisposableEffect(Unit) { onDispose { stop() } }
    LaunchedEffect(player) { while (true) { val p = player ?: break; at = (p.currentPosition.toFloat() / ms).coerceIn(0f, 1f); delay(80) } }
    LaunchedEffect(playing) { if (playing != id) stop() }
    Row(
        Modifier.padding(top = 4.dp).widthIn(max = 260.dp).fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).clickable(enabled = !loading, role = Role.Button) {
            if (player != null) { stop(); return@clickable }
            loading = true
            scope.launch {
                try {
                    val f = File(context.cacheDir, "voice-$id.m4a")
                    if (f.length() == 0L) { val b = Api.bytes("/comments/$id/voice"); withContext(Dispatchers.IO) { f.writeBytes(b) } }
                    playing = id
                    val p = MediaPlayer()
                    player = p
                    p.setDataSource(f.path); p.setOnCompletionListener { stop() }
                    withContext(Dispatchers.IO) { p.prepare() }
                    p.start()
                } catch (e: CancellationException) { throw e } catch (e: Exception) { stop(); say(e.friendly()) }
                loading = false
            }
        }.padding(8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(Marigold, CircleShape), Alignment.Center) {
            if (loading) CircularProgressIndicator(Modifier.size(20.dp), Ink, 2.5.dp) else Icon(if (player != null) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, if (player != null) tr("Stop", "रोकें") else tr("Play voice comment", "आवाज़ सुनें"), tint = Ink)
        }
        LinearProgressIndicator({ at }, Modifier.weight(1f).height(6.dp), color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.outlineVariant)
        Text(clock(ms), Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleSmall)
    }
}
private var playing by mutableStateOf<String?>(null)
