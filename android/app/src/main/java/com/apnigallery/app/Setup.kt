package com.apnigallery.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** First start: pick a language before anything else. */
@Composable
fun Welcome() {
    var pick by rememberSaveable { mutableStateOf("en") }
    val hi = pick == "hi"
    MaterialTheme(typography = typeFor(hi)) { WelcomePage(hi) { pick = it } }
}

@Composable
private fun WelcomePage(hi: Boolean, choose: (String) -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().padding(horizontal = 22.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 20.dp)) {
            Quilt(4, 3, Modifier.fillMaxWidth())
            Text("Apni Gallery", Modifier.padding(top = 28.dp), style = typeFor(false).displaySmall)
            Text(
                if (hi) "फ़ोन की फ़ोटो और परिवार की फ़ोटो, दोनों अपनी-अपनी जगह।" else "Your phone's photos and your family's photos, each in its own place.",
                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.padding(top = 26.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
                LangCard("Aa", "English", !hi, Modifier.weight(1f)) { choose("en") }
                LangCard("अ", "हिन्दी", hi, Modifier.weight(1f)) { choose("hi") }
            }
        }
        BigButton(if (hi) "हिन्दी में शुरू करें" else "Continue in English", Modifier.fillMaxWidth().padding(vertical = 0.dp)) { Prefs.chooseLang(if (hi) "hi" else "en") }
        Text(
            if (hi) "भाषा बाद में सेटिंग से बदल सकते हैं।" else "You can change the language later in Settings.", Modifier.align(Alignment.CenterHorizontally).padding(vertical = 14.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Fixed line boxes: the two scripts have different natural heights, the cards must not. */
@Composable
private fun LangCard(glyph: String, name: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(28.dp)
    val font = typeFor(glyph == "अ")
    val fill by animateColorAsState(if (on) LocalAccent.current.fill else c.surfaceContainerLow, label = "fill")
    val ink by animateColorAsState(if (on) LocalAccent.current.on else c.onSurface, label = "ink")
    Box(
        modifier.height(136.dp).clip(shape).background(fill).border(1.5.dp, if (on) fill else c.outlineVariant, shape)
            .selectable(on, role = Role.RadioButton, onClick = onClick).padding(18.dp),
    ) {
        Box(Modifier.height(56.dp), Alignment.CenterStart) { Text(glyph, color = ink, style = font.displaySmall) }
        Box(Modifier.align(Alignment.BottomStart).height(28.dp), Alignment.CenterStart) { Text(name, color = ink, style = font.titleMedium) }
        Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, Modifier.align(Alignment.TopEnd), if (on) ink else c.outline)
    }
}

@Composable
fun SettingsScreen(say: (String) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        Header(tr("Settings", "सेटिंग"), onBack = onBack)
        Column(Modifier.padding(horizontal = 18.dp)) {
            Text(tr("Language", "भाषा"), Modifier.padding(top = 12.dp, bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
            Slider(listOf(null to "English", null to "हिन्दी"), if (Prefs.hindi) 1 else 0, Modifier.fillMaxWidth()) { Prefs.chooseLang(if (it == 1) "hi" else "en") }

            Text(tr("Theme", "थीम"), Modifier.padding(top = 30.dp, bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ThemeCard(tr("Light", "लाइट"), Icons.Rounded.LightMode, "light", Color(0xFFF6F7FC), Color(0xFFF6F7FC), Modifier.weight(1f))
                ThemeCard(tr("Dark", "डार्क"), Icons.Rounded.DarkMode, "dark", Color(0xFF0D1030), Color(0xFF0D1030), Modifier.weight(1f))
                ThemeCard(tr("Phone's", "फ़ोन जैसी"), Icons.Rounded.Contrast, "system", Color(0xFFF6F7FC), Color(0xFF0D1030), Modifier.weight(1f))
            }

            Column(Modifier.padding(top = 24.dp)) {
                val context = androidx.compose.ui.platform.LocalContext.current
                SwitchRow(tr("App lock", "ऐप लॉक"), tr("Ask for fingerprint or phone lock", "फ़िंगरप्रिंट या फ़ोन का लॉक माँगे"), Prefs.lock) { on ->
                    unlock(context, if (on) tr("Turn on app lock", "ऐप लॉक चालू करें") else tr("Turn off app lock", "ऐप लॉक बंद करें"), say) { Prefs.chooseLock(on) }
                }
                SwitchRow(tr("Family news", "परिवार की ख़बर"), tr("New photos, likes and comments", "नई फ़ोटो, पसंद और टिप्पणियाँ"), Prefs.notify) { Prefs.chooseNotify(it) }
            }
            Text(tr("Use as your phone's gallery", "फ़ोन की गैलरी बनाएँ"), Modifier.padding(top = 30.dp, bottom = 6.dp), style = MaterialTheme.typography.titleMedium)
            Text(
                tr("Open any photo from another app. When Android asks, choose Apni Gallery, then Always.", "किसी दूसरी ऐप से कोई फ़ोटो खोलें। Android पूछे तो Apni Gallery चुनें, फिर Always (हमेशा)।"),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Quilt(6, 1, Modifier.fillMaxWidth().padding(top = 40.dp), 2)
            Text("Apni Gallery ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 12.dp, bottom = 24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A tiny picture of the app in that theme. */
@Composable
private fun ThemeCard(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, value: String, left: Color, right: Color, modifier: Modifier) {
    val on = Prefs.theme == value
    val c = MaterialTheme.colorScheme
    val edge by animateColorAsState(if (on) LocalAccent.current.fill else c.outlineVariant, label = "edge")
    Column(modifier.clip(RoundedCornerShape(22.dp)).selectable(on, role = Role.RadioButton) { Prefs.chooseTheme(value) }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(.86f).border(if (on) 3.dp else 1.dp, edge, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp))) {
            Row(Modifier.fillMaxSize()) { Box(Modifier.weight(1f).fillMaxHeight().background(left)); Box(Modifier.weight(1f).fillMaxHeight().background(right)) }
            Column(Modifier.fillMaxSize().padding(13.dp), Arrangement.spacedBy(4.dp)) {
                Row(Modifier.weight(1.3f), Arrangement.spacedBy(4.dp)) { Swatch(Cobalt, 1.6f); Swatch(Pink, 1f) }
                Row(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) { Swatch(Mint, 1f); Swatch(Marigold, 1.4f) }
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp).size(44.dp, 11.dp).background(Color(0xFF8388AA), CircleShape))
            }
        }
        Row(Modifier.padding(vertical = 9.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(17.dp), if (on) c.onSurface else c.onSurfaceVariant)
            Text(name, style = MaterialTheme.typography.titleSmall, color = if (on) c.onSurface else c.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun RowScope.Swatch(color: Color, weight: Float) = Box(Modifier.weight(weight).fillMaxHeight().background(color, RoundedCornerShape(7.dp)))

@Composable
fun JoinScreen(settings: () -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState())) {
        Header(tr("Family", "परिवार")) { Tile(Icons.Rounded.Settings, tr("Settings", "सेटिंग"), onClick = settings) }
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 120.dp)) {
            Quilt(5, 2, Modifier.fillMaxWidth(), 3)
            Text(tr("Join your family", "अपने परिवार से जुड़ें"), Modifier.padding(top = 24.dp), style = MaterialTheme.typography.headlineMedium)
            Text(
                tr("Ask your family admin for a 12-letter code. Nothing leaves this phone until you send it yourself.", "परिवार के एडमिन से 12 अक्षर का कोड लें। जब तक आप ख़ुद न भेजें, कोई फ़ोटो इस फ़ोन से बाहर नहीं जाती।"),
                Modifier.padding(top = 6.dp, bottom = 20.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Field(name, { name = it.take(40) }, tr("Your name", "आपका नाम"), keyboard = KeyboardOptions(KeyboardCapitalization.Words))
            Spacer(Modifier.height(10.dp))
            Field(
                code, { code = it.uppercase().take(20) }, tr("Code", "कोड"), error = error, style = MaterialTheme.typography.titleLarge.copy(letterSpacing = 2.sp),
                keyboard = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            )
            BigButton(tr("Join family", "परिवार से जुड़ें"), Modifier.fillMaxWidth().padding(top = 16.dp), busy = busy, enabled = name.isNotBlank() && code.count { it.isLetterOrDigit() } == 12) {
                busy = true; error = null
                scope.launch {
                    try { Api.join(code, name) } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.friendly() }
                    busy = false
                }
            }
        }
    }
}
