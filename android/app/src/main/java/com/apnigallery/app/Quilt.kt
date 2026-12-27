package com.apnigallery.app

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

private enum class Patch { Person, Leaf, Hills, Flower, Rings }
private class Look(val patch: Patch, val bg: Color, val a: Color, val b: Color)

private val looks = listOf(
    Look(Patch.Person, Marigold, Ink, Pink), Look(Patch.Leaf, Pink, Cobalt, Ink), Look(Patch.Hills, Mint, Cobalt, Marigold), Look(Patch.Person, Cobalt, Pink, Marigold),
    Look(Patch.Rings, Color(0xFFDDE2FF), Cobalt, Marigold), Look(Patch.Person, Mint, Ink, Marigold), Look(Patch.Flower, Cobalt, Marigold, Pink), Look(Patch.Leaf, Marigold, Color(0xFFF2562F), Ink),
    Look(Patch.Hills, Pink, Color(0xFFF2562F), Marigold), Look(Patch.Person, Pink, Cobalt, Ink), Look(Patch.Rings, Marigold, Ink, Pink), Look(Patch.Flower, Mint, Pink, Cobalt),
)

/** The app's picture language: a patchwork of family, places and flowers. Now and then one patch turns. */
@Composable
fun Quilt(columns: Int, rows: Int, modifier: Modifier = Modifier, start: Int = 0) {
    val tiles = remember { List(columns * rows) { Animatable(0f) } }
    val turns = remember { List(columns * rows) { Animatable(0f) } }
    fun look(i: Int) = looks[(i * 5 + i / columns + start) % looks.size]
    LaunchedEffect(Unit) {
        tiles.forEachIndexed { i, t -> launch { delay((i % columns + i / columns) * 70L); t.animateTo(1f, spring(0.62f, Spring.StiffnessLow)) } }
        // People stay upright; "remove animations" in phone settings stops this too
        val movable = turns.indices.filter { look(it).patch == Patch.Leaf || look(it).patch == Patch.Rings || look(it).patch == Patch.Flower }
        while (movable.isNotEmpty() && ValueAnimator.areAnimatorsEnabled()) {
            delay(1700)
            turns[movable[Random.nextInt(movable.size)]].let { it.animateTo(it.value + 90f, spring(0.6f, Spring.StiffnessLow)) }
        }
    }
    Canvas(modifier.aspectRatio(columns.toFloat() / rows)) {
        val s = size.width / columns
        for (i in tiles.indices) translate(i % columns * s, i / columns * s) {
            scale(tiles[i].value, Offset(s / 2, s / 2)) { rotate(turns[i].value, Offset(s / 2, s / 2)) { patch(look(i), s) } }
        }
    }
}

private fun DrawScope.patch(l: Look, s: Float) {
    val g = s * 0.025f
    val clip = Path().apply { addRoundRect(RoundRect(Rect(g, g, s - g, s - g), CornerRadius(s * 0.2f))) }
    clipPath(clip) {
        drawRect(l.bg, size = Size(s, s))
        when (l.patch) {
            Patch.Person -> {
                drawCircle(l.a, s * .36f, Offset(s * .5f, s * .98f))
                drawCircle(l.b, s * .17f, Offset(s * .5f, s * .42f))
            }
            Patch.Leaf -> {
                val leaf = Path().apply { moveTo(0f, 0f); quadraticTo(s, 0f, s, s); quadraticTo(0f, s, 0f, 0f); close() }
                drawPath(leaf, l.a); drawCircle(l.b, s * .1f, Offset(s * .5f, s * .5f))
            }
            Patch.Hills -> {
                drawCircle(l.b, s * .13f, Offset(s * .68f, s * .32f))
                drawPath(Path().apply { moveTo(-s * .1f, s); lineTo(s * .36f, s * .42f); lineTo(s * .82f, s); close() }, l.a)
                drawPath(Path().apply { moveTo(s * .42f, s); lineTo(s * .76f, s * .6f); lineTo(s * 1.1f, s); close() }, l.a.copy(.65f))
            }
            Patch.Flower -> {
                for (p in listOf(.32f to .32f, .68f to .32f, .32f to .68f, .68f to .68f)) drawCircle(l.a, s * .2f, Offset(s * p.first, s * p.second))
                drawCircle(l.b, s * .13f, Offset(s * .5f, s * .5f))
            }
            Patch.Rings -> {
                drawCircle(l.a, s * .92f, Offset(0f, s)); drawCircle(l.bg, s * .66f, Offset(0f, s)); drawCircle(l.b, s * .4f, Offset(0f, s))
            }
        }
    }
}
