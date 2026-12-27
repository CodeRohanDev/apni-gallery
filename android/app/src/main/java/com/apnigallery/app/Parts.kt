package com.apnigallery.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

enum class Kind { Accent, Marigold, Quiet, Danger }

/** Main button. Pressing squeezes it and tightens its corners. */
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, kind: Kind = Kind.Accent, enabled: Boolean = true, busy: Boolean = false, height: Dp = 58.dp, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val corner by animateDpAsState(if (down) 14.dp else height / 2, spring(0.55f, 500f), label = "corner")
    val squeeze by animateFloatAsState(if (down) 0.965f else 1f, spring(0.5f, 600f), label = "squeeze")
    val c = MaterialTheme.colorScheme
    val (fill, on) = when (kind) {
        Kind.Accent -> LocalAccent.current.fill to LocalAccent.current.on
        Kind.Marigold -> Marigold to Ink
        Kind.Quiet -> c.surfaceVariant to c.onSurface
        Kind.Danger -> c.error to c.onError
    }
    Row(
        modifier.height(height).graphicsLayer { scaleX = squeeze; scaleY = squeeze }.clip(RoundedCornerShape(corner))
            .background(if (enabled) fill else c.surfaceVariant)
            .clickable(touch, ripple(), enabled && !busy, role = Role.Button, onClick = onClick).padding(horizontal = 22.dp),
        Arrangement.Center, Alignment.CenterVertically,
    ) {
        val tint = if (enabled) on else c.outline
        if (busy) { CircularProgressIndicator(Modifier.size(20.dp), tint, 2.5.dp); Spacer(Modifier.width(10.dp)) }
        else if (icon != null) { Icon(icon, null, Modifier.size(22.dp), tint); Spacer(Modifier.width(10.dp)) }
        Text(text, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Icon button on its own soft tile. */
@Composable
fun Tile(icon: ImageVector, label: String, modifier: Modifier = Modifier, fill: Color = MaterialTheme.colorScheme.surfaceVariant, on: Color = MaterialTheme.colorScheme.onSurface, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val corner by animateDpAsState(if (down) 10.dp else 17.dp, spring(0.5f, 600f), label = "corner")
    val squeeze by animateFloatAsState(if (down) 0.9f else 1f, spring(0.45f, 600f), label = "squeeze")
    Box(
        modifier.size(48.dp).graphicsLayer { scaleX = squeeze; scaleY = squeeze }.clip(RoundedCornerShape(corner)).background(fill)
            .clickable(touch, ripple(), role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) { Icon(icon, label, Modifier.size(23.dp), on) }
}

@Composable
fun Header(title: String, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) = Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onBack != null) { Tile(Icons.AutoMirrored.Rounded.ArrowBack, tr("Back", "वापस"), onClick = onBack); Spacer(Modifier.width(2.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = if (onBack == null) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
}

/** Filter row: the chosen one is filled and rounder. */
@Composable
fun Tabs(options: List<Pair<ImageVector, String>>, chosen: Int, onChoose: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp),
) {
    options.forEachIndexed { i, (icon, label) ->
        val on = i == chosen
        val c = MaterialTheme.colorScheme
        val fill by animateColorAsState(if (on) c.inverseSurface else c.surfaceVariant, label = "fill")
        val ink by animateColorAsState(if (on) c.inverseOnSurface else c.onSurfaceVariant, label = "ink")
        val corner by animateDpAsState(if (on) 22.dp else 14.dp, spring(0.55f, 400f), label = "corner")
        Row(
            Modifier.height(44.dp).clip(RoundedCornerShape(corner)).background(fill).selectable(on, role = Role.Tab) { onChoose(i) }.padding(horizontal = 15.dp),
            Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
        ) { Icon(icon, null, Modifier.size(18.dp), ink); Text(label, color = ink, style = MaterialTheme.typography.titleSmall) }
    }
}

/** Two or three choices with a thumb that slides between them. */
@Composable
fun Slider(options: List<Pair<ImageVector?, String>>, chosen: Int, modifier: Modifier = Modifier, height: Dp = 56.dp, track: Color = MaterialTheme.colorScheme.surfaceVariant, off: Color = MaterialTheme.colorScheme.onSurfaceVariant, onChoose: (Int) -> Unit) {
    val at by animateFloatAsState(chosen.toFloat(), spring(0.68f, 380f), label = "thumb")
    val accent = LocalAccent.current
    BoxWithConstraints(modifier.height(height).clip(CircleShape).background(track).padding(5.dp)) {
        val w = maxWidth / options.size
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((w.toPx() * at).toInt(), 0) }.width(w).fillMaxHeight().clip(CircleShape).background(accent.fill))
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, (icon, label) ->
                val ink by animateColorAsState(if (i == chosen) accent.on else off, label = "ink")
                Row(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).selectable(i == chosen, role = Role.Tab) { onChoose(i) }, Arrangement.Center, Alignment.CenterVertically) {
                    if (icon != null) { Icon(icon, null, Modifier.size(21.dp), ink); Spacer(Modifier.width(8.dp)) }
                    Text(label, color = ink, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun Empty(title: String, text: String, start: Int = 0, action: String? = null, onAction: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 36.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Quilt(3, 2, Modifier.width(210.dp), start)
    Spacer(Modifier.height(26.dp))
    Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Text(text, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (action != null) BigButton(action, Modifier.padding(top = 26.dp), onClick = onAction)
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, error: String? = null, style: TextStyle = MaterialTheme.typography.bodyLarge, keyboard: KeyboardOptions = KeyboardOptions.Default) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth(), label = { Text(label, style = MaterialTheme.typography.bodyMedium) }, singleLine = true, textStyle = style, isError = error != null,
    supportingText = error?.let { { Text(it) } }, keyboardOptions = keyboard, shape = RoundedCornerShape(20.dp),
    colors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow, errorContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
) { Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 22.dp).padding(bottom = 22.dp), content = content) }

/** Asks before anything that affects other people. */
@Composable
fun Confirm(title: String, text: String, yes: String, onClose: () -> Unit, onYes: () -> Unit) = Sheet(onClose) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
    Text(text, Modifier.padding(top = 8.dp, bottom = 24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    BigButton(yes, Modifier.fillMaxWidth(), kind = Kind.Danger, onClick = onYes)
    BigButton(tr("Keep it", "रहने दें"), Modifier.fillMaxWidth().padding(top = 10.dp), kind = Kind.Quiet, onClick = onClose)
}

private val faces = listOf(Marigold to Ink, Pink to Ink, Mint to Ink, Cobalt to Color.White, Color(0xFFF2562F) to Color.White)

@Composable
fun Avatar(member: Member, size: Dp = 48.dp) {
    val (fill, ink) = faces[Math.floorMod(member.id.hashCode(), faces.size)]
    Box(Modifier.size(size).clip(CircleShape).background(fill), Alignment.Center) {
        if (member.photo > 0) coil3.compose.AsyncImage(member.picture, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Text(member.name.take(1).uppercase(), color = ink, style = if (size > 50.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
    }
}

/** "3 selected" bar on top and the tools at the bottom, both sliding in over the grid. */
@Composable
fun BoxScope.Selection(count: Int, onClear: () -> Unit, extra: @Composable () -> Unit = {}, tools: @Composable RowScope.(Int) -> Unit) {
    var shown by remember { mutableIntStateOf(count) } // keep the number while sliding away
    if (count > 0) shown = count
    val bounce = spring<androidx.compose.ui.unit.IntOffset>(0.72f, 420f)
    val c = MaterialTheme.colorScheme
    AnimatedVisibility(count > 0, Modifier.align(Alignment.TopCenter), slideInVertically(bounce) { -it } + fadeIn(), slideOutVertically { -it } + fadeOut()) {
        Row(Modifier.fillMaxWidth().background(c.background).statusBarsPadding().padding(14.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Tile(Icons.Rounded.Close, tr("Clear selection", "चुनाव हटाएँ"), onClick = onClear)
            Text(tr("$shown selected", "$shown चुने"), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            extra()
        }
    }
    AnimatedVisibility(count > 0, Modifier.align(Alignment.BottomCenter), slideInVertically(bounce) { it } + fadeIn(), slideOutVertically { it } + fadeOut()) {
        Row(
            Modifier.navigationBarsPadding().padding(14.dp).fillMaxWidth().shadow(18.dp, RoundedCornerShape(34.dp), ambientColor = Ink, spotColor = Ink)
                .background(c.surfaceContainerHigh, RoundedCornerShape(34.dp)).border(1.dp, c.outlineVariant, RoundedCornerShape(34.dp)).padding(9.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) { tools(shown) }
    }
}
