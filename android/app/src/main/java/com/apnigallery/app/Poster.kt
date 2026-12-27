package com.apnigallery.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.*

// The whole family as one block-printed tree: the oldest at the trunk, the youngest in the crown. Vine.kt hangs the same family the other way up. Screen and paper use the same drawing.

/** Where someone stands: columns across, generations up from the oldest. */
data class Spot(val x: Float, val row: Int)
/** [stems] are trunks: who stands at the top, and the columns passed from the ground up. */
class Grove(val spots: Map<String, Spot>, val stems: List<Pair<List<String>, List<Float>>>)

private const val APART = 1.12f // columns between two partners
private class Cell(val ids: List<String>, val row: Int, val born: Int) {
    var x = 0f
    val wide = when (ids.size) { 0 -> .4f; 1 -> 1.04f; else -> 1.04f + APART }
    val up = mutableSetOf<Cell>(); val down = mutableSetOf<Cell>()
}

/** Gives every person a place: couples side by side, children above their parents, as few crossing branches as a few sweeps can find. */
fun grove(all: List<Relative>): Grove {
    if (all.isEmpty()) return Grove(emptyMap(), emptyList())
    val by = all.associateBy { it.id }
    val rows = HashMap<String, Int>()
    for (seed in all) if (seed.id !in rows) {
        val part = mutableListOf(seed.id); rows[seed.id] = 0
        var k = 0
        while (k < part.size) {
            val r = by[part[k++]]!!; val at = rows[r.id]!!
            fun go(id: String, row: Int) { if (id in by && id !in rows) { rows[id] = row; part += id } }
            r.partner?.let { go(it, at) }; r.parents.forEach { go(it, at - 1) }
            all.forEach { if (r.id in it.parents) go(it.id, at + 1) }
        }
        val low = part.minOf { rows[it]!! }; part.forEach { rows[it] = rows[it]!! - low }
    }
    val home = HashMap<String, Cell>()
    val cells = mutableListOf<Cell>()
    for (r in all) if (r.id !in home) {
        val p = r.partner?.let { by[it] }?.takeIf { it.id !in home && rows[it.id] == rows[r.id] && it.id != r.id }
        val c = Cell(listOfNotNull(r.id, p?.id), rows[r.id]!!, r.born ?: p?.born ?: 9999)
        cells += c; c.ids.forEach { home[it] = c }
    }
    for (r in all) for (p in r.parents) home[p]?.let { d -> val u = home[r.id]!!; if (d !== u) { d.up += u; u.down += d } }
    // A trunk that starts higher up still has to reach the ground, so it keeps a narrow place in every row below
    val trunks = cells.filter { it.down.isEmpty() }.map { top ->
        val steps = mutableListOf<Cell>(); var above = top
        for (row in top.row - 1 downTo 0) { val s = Cell(emptyList(), row, 0); s.up += above; above.down += s; steps += s; above = s }
        cells += steps; top to steps.reversed()
    }
    val levels = cells.groupBy { it.row }.toSortedMap().values.map { it.toMutableList() }
    fun settle(l: List<Cell>, want: (Cell) -> Float) {
        // Closest to where each wants to be without overlapping: pool neighbours that push each other
        var edge = 0f
        val offs = l.mapIndexed { i, c -> if (i > 0) edge += (l[i - 1].wide + c.wide) / 2; edge }
        val sums = mutableListOf<FloatArray>()
        l.forEachIndexed { i, c ->
            sums += floatArrayOf(want(c) - offs[i], 1f)
            while (sums.size > 1 && sums[sums.size - 2].let { it[0] / it[1] } > sums.last().let { it[0] / it[1] }) { val b = sums.removeAt(sums.lastIndex); sums.last()[0] += b[0]; sums.last()[1] += b[1] }
        }
        var i = 0
        for (s in sums) repeat(s[1].toInt()) { l[i].x = s[0] / s[1] + offs[i]; i++ }
    }
    levels.forEach { l -> settle(l) { 0f } }
    fun Collection<Cell>.middle() = map { it.x }.average().toFloat()
    val lines = cells.flatMap { d -> d.up.map { d to it } }
    fun cost(): Float {
        var n = 0f
        for (i in lines.indices) { val (a, b) = lines[i]; n += abs(a.x - b.x); for (j in 0 until i) { val (c, d) = lines[j]; if (a.row == c.row && (a.x - c.x) * (b.x - d.x) < 0) n += 50f } }
        return n
    }
    var best = cells.map { it.x }; var least = Float.MAX_VALUE
    repeat(30) { turn ->
        val upward = turn % 2 == 0
        for (l in if (upward) levels else levels.asReversed()) {
            val want = l.associateWith { c -> (if (upward) c.down.ifEmpty { c.up } else c.up.ifEmpty { c.down }).let { if (it.isEmpty()) c.x else it.middle() } }
            l.sortWith(compareBy({ (want[it]!! * 20).roundToInt() }, { it.born }))
            settle(l) { want[it]!! }
        }
        repeat(12) { for (l in levels) { val want = l.associateWith { c -> (c.up + c.down).let { if (it.isEmpty()) c.x else it.middle() } }; settle(l) { want[it]!! } } }
        val now = cost()
        if (now < least - .01f) { least = now; best = cells.map { it.x } }
    }
    cells.forEachIndexed { i, c -> c.x = best[i] }
    val spots = HashMap<String, Spot>()
    for (c in cells) when (c.ids.size) {
        1 -> spots[c.ids[0]] = Spot(c.x, c.row)
        2 -> {
            // Each partner stands on the side their own parents are on
            fun from(id: String) = by[id]!!.parents.mapNotNull { home[it] }.takeIf { it.isNotEmpty() }?.middle()
            val a = from(c.ids[0]); val b = from(c.ids[1])
            val swap = when { a != null && b != null -> a > b; a != null -> a > c.x + .01f; b != null -> b <= c.x + .01f; else -> false }
            val (l, r) = if (swap) c.ids[1] to c.ids[0] else c.ids[0] to c.ids[1]
            spots[l] = Spot(c.x - APART / 2, c.row); spots[r] = Spot(c.x + APART / 2, c.row)
        }
    }
    return Grove(spots, trunks.map { (top, steps) -> top.ids to steps.map { it.x } + top.x })
}

class Paper(val en: String, val hi: String, val back: Int, val wood: Int, val ground: Int, val onGround: Int, val leaves: List<Int>, val text: Int)
val papers = listOf(
    Paper("White", "सफ़ेद", 0xFFFFFFFF.toInt(), 0xFF1C2478.toInt(), 0xFF1C2478.toInt(), 0xFFFFFFFF.toInt(), listOf(0xFF2D46F5.toInt(), 0xFF17806A.toInt(), 0xFF8FDCC0.toInt()), 0xFF11153B.toInt()),
    Paper("Pink", "गुलाबी", 0xFFFFC2DA.toInt(), 0xFF1C2478.toInt(), 0xFF1C2478.toInt(), 0xFFFFC2DA.toInt(), listOf(0xFF17806A.toInt(), 0xFF2D46F5.toInt(), 0xFFFFFFFF.toInt()), 0xFF11153B.toInt()),
    Paper("Night", "रात", 0xFF0D1030.toInt(), 0xFF7F8CFF.toInt(), 0xFF2D46F5.toInt(), 0xFFFFFFFF.toInt(), listOf(0xFFAEEBD2.toInt(), 0xFF2FA585.toInt(), 0xFF4E62FF.toInt()), 0xFFFFFFFF.toInt()),
)
private const val YELLOW = 0xFFFFB31F.toInt()
private const val RED = 0xFFF2562F.toInt()
const val FACE = 46f
private val SQRT2 = sqrt(2f)

/** A sheet in the shape of A4 or A3, upright or lying down, whichever suits the tree. Sizes are in its own units; scale the canvas to fit. */
open class Poster(private val context: Context, val tree: List<Relative>, private val photos: Map<String, Bitmap>, protected val title: String, protected val paper: Paper, down: Boolean = false) {
    protected val by = tree.associateBy { it.id }
    protected val grove = grove(tree)
    protected val top = grove.spots.values.maxOfOrNull { it.row } ?: 0
    val width: Float; val height: Float
    /** [soil] is where the title ends and the plant begins. */
    protected val col: Float; protected val row: Float; protected val soil: Float; protected val lift: Float; protected val shift: Float; protected val big: Float
    val at: Map<String, Pair<Float, Float>>
    protected val kids = tree.associate { p -> p.id to tree.filter { p.id in it.parents } }

    init {
        val left = grove.spots.values.minOfOrNull { it.x } ?: 0f; val right = grove.spots.values.maxOfOrNull { it.x } ?: 0f
        val across = (right - left + 1.2f) * 128f + 110f; big = (across / 800f).coerceIn(1f, 1.7f); val up = 160f + top * 250f + 190f + 200f * big + if (down) 70f else 0f // room for the flowers under the last names
        if (up >= across) { width = maxOf(across, up / SQRT2, 580f); height = width * SQRT2 } else { height = maxOf(up, across / SQRT2, 580f); width = height * SQRT2 }
        col = (128f * (width - 110f) / (across - 110f)).coerceAtMost(180f)
        // Spare height makes the branches longer, not the margins wider
        val more = (height - up) / (top + 1.6f)
        row = 250f + more; lift = 190f + more * .6f; soil = if (down) 200f * big else height - 200f * big
        shift = width / 2 - (left + right) / 2 * col
        at = grove.spots.mapValues { (_, s) -> shift + s.x * col to if (down) soil + lift + s.row * row else soil - lift - s.row * row }
    }

    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val smooth = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    protected open val leaf = Path().apply { moveTo(0f, 0f); cubicTo(.25f, -.42f, .75f, -.36f, 1f, 0f); cubicTo(.75f, .36f, .25f, .42f, 0f, 0f); close() }
    protected fun rnd(a: Int, b: Int): Float { var h = a * 374761393 + b * 668265263; h = (h xor (h ushr 13)) * 1274126177; return ((h xor (h ushr 16)) and 0xFFFF) / 65535f }

    protected fun leaf(c: Canvas, x: Float, y: Float, turn: Float, size: Float, color: Int) {
        c.save(); c.translate(x, y); c.rotate(turn); c.scale(size, size)
        fill.color = color; c.drawPath(leaf, fill)
        pen.color = paper.back; pen.strokeWidth = .045f; c.drawLine(.16f, 0f, .74f, 0f, pen) // the vein left uncut by the printer's block
        c.restore()
    }
    protected fun bloom(c: Canvas, x: Float, y: Float, r: Float) {
        fill.color = YELLOW; for (k in 0 until 8) { val a = k * PI.toFloat() / 4; c.drawCircle(x + cos(a) * r * .62f, y + sin(a) * r * .62f, r * .42f, fill) }
        c.drawCircle(x, y, r * .6f, fill); fill.color = RED; c.drawCircle(x, y, r * .3f, fill)
    }
    protected fun line(c: Canvas, s: String, x: Float, y: Float, size: Float, weight: Int, color: Int, most: Float) {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = fontFor(context, s); fontVariationSettings = "'wght' $weight"; textSize = size; this.color = color; textAlign = Paint.Align.CENTER }
        val w = p.measureText(s); if (w > most) p.textSize = size * (most / w).coerceAtLeast(.72f)
        c.drawText(TextUtils.ellipsize(s, p, most, TextUtils.TruncateAt.END).toString(), x, y, p)
    }

    /** A point on a branch and which way it is heading. */
    protected class P(val x: Float, val y: Float, val dx: Float, val dy: Float)
    /** The bend between two people, from 0 to 1. It leaves and arrives upright, or leaves sideways when [flat]. */
    protected fun bend(x0: Float, y0: Float, x1: Float, y1: Float, sway: Float, flat: Boolean): (Float) -> P {
        val my = (y0 + y1) / 2; val cy0 = if (flat) y0 else my; val cx0 = if (flat) (x0 + x1) / 2 else x0
        return { t ->
            val u = 1 - t
            val x = u * u * u * x0 + 3 * u * u * t * cx0 + 3 * u * t * t * x1 + t * t * t * x1 + sway * sin(t * 2 * PI.toFloat())
            val y = u * u * u * y0 + 3 * u * u * t * cy0 + 3 * u * t * t * my + t * t * t * y1
            val dx = 3 * u * u * (cx0 - x0) + 6 * u * t * (x1 - cx0) + sway * 2 * PI.toFloat() * cos(t * 2 * PI.toFloat()); val dy = 3 * u * u * (cy0 - y0) + 6 * u * t * (my - cy0) + 3 * t * t * (y1 - my)
            val d = hypot(dx, dy).coerceAtLeast(.001f)
            P(x, y, dx / d, dy / d)
        }
    }

    /** A branch that thins from [w0] to [w1], leaving straight up and arriving straight up; leaves sprout where there is room. */
    private fun limb(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, w0: Float, w1: Float, seed: Int, grown: Float, leafy: Boolean = true, flat: Boolean = false) {
        if (grown <= 0f) return
        val n = 28; val last = (n * grown.coerceAtMost(1f)).roundToInt().coerceAtLeast(1)
        val l = FloatArray((last + 1) * 2); val r = FloatArray((last + 1) * 2)
        val sway = if (leafy) (rnd(seed, 1) - .5f) * 14f else 0f
        val p = bend(x0, y0, x1, y1, sway, flat)
        for (i in 0..last) { val t = i / n.toFloat(); val q = p(t); val w = (w0 + (w1 - w0) * t) / 2; l[i * 2] = q.x + q.dy * w; l[i * 2 + 1] = q.y - q.dx * w; r[i * 2] = q.x - q.dy * w; r[i * 2 + 1] = q.y + q.dx * w }
        val path = Path().apply { moveTo(l[0], l[1]); for (i in 1..last) lineTo(l[i * 2], l[i * 2 + 1]); for (i in last downTo 0) lineTo(r[i * 2], r[i * 2 + 1]); close() }
        fill.color = paper.wood; c.drawPath(path, fill); p(last / n.toFloat()).let { c.drawCircle(it.x, it.y, (w0 + (w1 - w0) * last / n) / 2, fill) }
        if (!leafy) return
        val steps = (hypot(x1 - x0, y1 - y0) / 15f).toInt()
        for (i in 1 until steps) {
            val t = i / steps.toFloat(); if (t > grown) break
            val q = p(t); val side = if (i % 2 == 0) 1f else -1f
            val turn = Math.toDegrees(atan2(q.dy, q.dx).toDouble()).toFloat() + side * (48f + rnd(seed, i) * 26f)
            val out = Math.toRadians(turn.toDouble()); val size = 25f + rnd(i, seed) * 14f
            val sx = q.x + cos(out).toFloat() * 3f; val sy = q.y + sin(out).toFloat() * 3f
            if (!room(q.x + cos(out).toFloat() * size, q.y + sin(out).toFloat() * size, 6f)) continue
            if (i % 7 == 3) {
                val bx = q.x + cos(out).toFloat() * 24f; val by = q.y + sin(out).toFloat() * 24f
                pen.color = paper.wood; pen.strokeWidth = 2.4f; c.drawLine(q.x, q.y, bx, by, pen); bloom(c, bx, by, 9f)
            } else leaf(c, sx, sy, turn, size, paper.leaves[(rnd(seed + 7, i) * 2.99f).toInt()])
        }
    }
    protected fun room(x: Float, y: Float, more: Float) = at.values.none { (px, py) -> hypot(x - px, y - py) < FACE + 8f + more || (abs(x - px) < 62f + more && y > py && y < py + FACE + 46f + more) }
    // Generation g grows during its own share of the time: first its branches, then the people
    private val share = 1f / (top + 1.6f)
    protected fun age(row: Int, grown: Float) = ((grown - (row + .35f) * share) / share).coerceIn(0f, 1f)
    protected fun stage(row: Int, grown: Float) = ((grown - (row - .5f) * share) / share).coerceIn(0f, 1f)
    /** Lands with a small bounce. */
    protected fun pop(a: Float) = 1f + 1.9f * (a - 1).pow(3) + .9f * (a - 1).pow(2)
    private fun heads(id: String, seen: MutableSet<String> = mutableSetOf()): Int = if (!seen.add(id)) 0 else 1 + kids[id].orEmpty().sumOf { heads(it.id, seen) }
    protected fun thick(id: String) = (6f + 5.5f * sqrt(heads(id).toFloat() - 1f)).coerceAtMost(30f)

    /** [grown] runs from bare ground (0) to the finished tree (1). */
    open fun draw(c: Canvas, grown: Float = 1f, frame: Boolean = true) {
        c.drawColor(paper.back)
        if (frame) border(c)
        fun age(row: Int) = age(row, grown)
        fun stage(row: Int) = stage(row, grown)

        for ((ids, xs) in grove.stems) {
            val spots = ids.mapNotNull { at[it] }; if (spots.isEmpty()) continue
            val y = spots[0].second; val w = ids.maxOf(::thick) + 5f
            val points = xs.mapIndexed { k, x -> shift + x * col to soil - lift - k * row }
            val end = if (ids.size == 2) y - FACE - 8f else y
            var px = points[0].first; var py = soil + 6f
            points.forEachIndexed { k, (x, qy) ->
                val last = k == points.lastIndex
                limb(c, px, py, x, if (last) end else qy, if (k == 0) w * 1.75f else w, w, ids[0].hashCode() + k, stage(k))
                px = x; py = if (last) end else qy
            }
        }
        val done = HashSet<String>()
        for (r in tree) {
            val (x, y) = at[r.id] ?: continue
            val s = grove.spots[r.id]!!
            val mate = r.partner?.let { by[it] }?.takeIf { grove.spots[it.id]?.row == s.row }
            val own = kids[r.id].orEmpty()
            if (own.isEmpty()) continue
            val rooted = grove.stems.any { r.id in it.first }
            val mx = mate?.let { at[it.id]!!.first }
            // Two branches lean together and go on as one
            val fx = if (mx != null) (x + mx) / 2 else x; val fy = y - FACE - 8f
            if (mx != null && !rooted) limb(c, x, y, fx, fy, thick(r.id) * .8f, thick(r.id), 0, age(s.row), leafy = false, flat = true)
            for (k in own) {
                if (mate != null && mate.id in k.parents && !done.add(k.id)) continue
                val (kx, ky) = at[k.id] ?: continue
                limb(c, fx, if (mx != null) fy + 3f else y, kx, ky + FACE + 6f + label(k), thick(k.id) + 2.5f, thick(k.id) * .5f, k.id.hashCode(), stage(grove.spots[k.id]!!.row))
            }
        }
        ground(c)
        for (r in tree) {
            val (x, y) = at[r.id] ?: continue
            val a = age(grove.spots[r.id]!!.row); if (a <= 0f) continue
            val pop = pop(a)
            c.save(); c.scale(pop, pop, x, y + FACE); wreath(c, r, x, y); c.restore()
        }
        for (r in tree) {
            val m = r.partner?.takeIf { it > r.id && grove.spots[it]?.row == grove.spots[r.id]?.row } ?: continue
            val a = age(grove.spots[r.id]!!.row); if (a >= 1f) knot(c, at[r.id]!!, at[m]!!)
        }
        for (r in tree) {
            val (x, y) = at[r.id] ?: continue
            val a = age(grove.spots[r.id]!!.row); if (a <= 0f) continue
            val pop = pop(a)
            c.save(); c.scale(pop, pop, x, y + FACE); person(c, r, x, y); c.restore()
        }
    }

    private fun wreath(c: Canvas, r: Relative, x: Float, y: Float) {
        val seed = r.id.hashCode(); val n = 13
        for (k in 0 until n) {
            val a = -90f + (k - (n - 1) / 2f) * 21f + (rnd(seed, k) - .5f) * 7f; val rad = Math.toRadians(a.toDouble())
            leaf(c, x + cos(rad).toFloat() * (FACE - 4f), y + sin(rad).toFloat() * (FACE - 4f), a, 26f + (k % 2) * 9f, paper.leaves[(k + abs(seed % 3)) % 2 * (if (k % 4 == 1) 2 else 1)])
        }
    }

    /** The knotted cloth of a wedding, between two partners. */
    private fun knot(c: Canvas, a: Pair<Float, Float>, b: Pair<Float, Float>) {
        val (l, r) = if (a.first < b.first) a to b else b to a
        val x0 = l.first + FACE - 5f; val x1 = r.first - FACE + 5f; val x = (x0 + x1) / 2; val y = l.second + 6f
        fun cloth(w: Float, color: Int) { pen.color = color; pen.strokeWidth = w; c.drawPath(Path().apply { moveTo(x0, y); quadTo((x0 + x) / 2, y + 15f, x, y + 8f); quadTo((x1 + x) / 2, y + 15f, x1, y) }, pen); c.drawLine(x, y + 8f, x - 8f, y + 29f, pen); c.drawLine(x, y + 8f, x + 8f, y + 29f, pen) }
        cloth(11f, paper.back); cloth(6.5f, RED)
        fill.color = paper.back; c.drawCircle(x, y + 8f, 9.5f, fill); fill.color = YELLOW; c.drawCircle(x, y + 8f, 7f, fill)
    }

    /** Behind the first letter of someone without a picture. */
    protected open val fills = listOf(YELLOW to 0xFF11153B.toInt(), 0xFFFFC2DA.toInt() to 0xFF11153B.toInt(), 0xFFAEEBD2.toInt() to 0xFF11153B.toInt(), 0xFF2D46F5.toInt() to 0xFFFFFFFF.toInt())
    /** The shape around a face, [s] from the middle to its side. */
    open fun outline(x: Float, y: Float, s: Float) = Path().apply { addCircle(x, y, s, Path.Direction.CW) }
    protected open fun garland(c: Canvas, x: Float, y: Float) { for (k in 0..14) { val a = PI.toFloat() * k / 14; bloom(c, x + cos(a) * (FACE - 2f), y - 4f + sin(a) * (FACE + 1f), 6.6f) } }

    private val ruler = TextPaint().apply { typeface = fontFor(context, ""); fontVariationSettings = "'wght' 700"; textSize = 17.5f }
    /** A name too long for its place goes on two lines, broken where the halves are most alike. */
    private fun words(r: Relative): List<String> {
        val n = r.name.trim(); val gaps = n.indices.filter { n[it] == ' ' }
        if (ruler.measureText(n) < 128f || gaps.isEmpty()) return listOf(n)
        val cut = gaps.minBy { abs(it - n.length / 2) }
        return listOf(n.substring(0, cut), n.substring(cut + 1))
    }
    protected fun label(r: Relative) = 7f + words(r).size * 17f + if (r.born != null || r.died != null) 14f else 0f

    protected fun person(c: Canvas, r: Relative, x: Float, y: Float) {
        fill.color = paper.back; c.drawPath(outline(x, y, FACE + 3f), fill)
        fill.color = paper.wood; c.drawPath(outline(x, y, FACE), fill)
        val photo = photos[r.id]
        if (photo != null) {
            val s = FACE - 4f
            c.save(); val shape = outline(x, y, s); c.clipPath(shape); cover(c, photo, RectF().also { shape.computeBounds(it, true) }, paint = smooth); c.restore()
            // A soft edge over the hard one a clip leaves
            pen.color = paper.wood; pen.strokeWidth = 2f; c.drawPath(outline(x, y, s), pen)
        } else {
            val (back, on) = fills[Math.floorMod(r.id.hashCode(), 4)]
            fill.color = back; c.drawPath(outline(x, y, FACE - 4f), fill)
            val first = r.name.trim().let { if (it.isEmpty()) "" else it.substring(0, it.offsetByCodePoints(0, 1)).uppercase() }
            line(c, first, x, y + 13f, 37f, 700, on, 70f)
        }
        // Those who have passed on wear a garland, as their picture does at home
        if (r.died != null) garland(c, x, y)
        val years = when { r.born != null && r.died != null -> "${r.born} – ${r.died}"; r.died != null -> "– ${r.died}"; r.born != null -> "${r.born}"; else -> null }
        val y0 = y + FACE + 9f; val h = label(r); val name = words(r)
        fill.color = paper.back; c.drawRoundRect(x - 61f, y0 - 7f, x + 61f, y0 + h, 9f, 9f, fill)
        name.forEachIndexed { i, s -> line(c, s, x, y0 + 15f + i * 17f, if (name.size > 1) 16f else 17.5f, 700, paper.text, 116f) }
        if (years != null) line(c, years, x, y0 + 14f + name.size * 17f, 12.5f, 500, paper.text, 116f)
    }

    protected val about get() = when {
        tree.size == 1 -> tr("The first of the family", "परिवार की शुरुआत")
        top == 0 -> tr("${tree.size} people", "${tree.size} लोग")
        else -> tr("${tree.size} people, ${top + 1} generations", "${tree.size} लोग, ${top + 1} पीढ़ियाँ")
    }

    private fun ground(c: Canvas) {
        val a = 44f; val b = width - 44f; val low = height - 44f
        for (k in 0 until ((b - a) / 26f).toInt()) {
            val x = a + 16f + k * 26f + rnd(k, 5) * 10f; val t = (x - a) / (b - a); val y = soil + 22f - 44f * t * (1 - t) * 2 + 6f
            if (k % 4 == 2) { pen.color = paper.wood; pen.strokeWidth = 2.4f; c.drawLine(x, y, x, y - 19f, pen); bloom(c, x, y - 22f, 8.5f) } else leaf(c, x, y, -90f + (rnd(k, 9) - .5f) * 50f, 20f + rnd(k, 3) * 12f, paper.leaves[k % 2])
        }
        fill.color = paper.ground
        c.drawPath(Path().apply { moveTo(a, soil + 24f); quadTo(width / 2, soil - 20f, b, soil + 24f); lineTo(b, low); lineTo(a, low); close() }, fill)
        line(c, title, width / 2, soil + 92f * big, 66f * big, 700, paper.onGround, b - a - 60f)
        line(c, about, width / 2, soil + 124f * big, 19f * big, 500, paper.onGround, b - a - 60f)
    }

    /** A block-printed edge: petals side by side, all pointing in, a flower on each corner. */
    private fun border(c: Canvas) {
        val m = 26f
        pen.color = paper.wood; pen.strokeWidth = 2.5f; c.drawRect(m - 8f, m - 8f, width - m + 8f, height - m + 8f, pen); pen.strokeWidth = 1.4f; c.drawRect(44f, 44f, width - 44f, height - 44f, pen)
        fun side(x0: Float, y0: Float, turn: Float, long: Float) {
            val n = ((long - 24f) / 17f).roundToInt(); val step = (long - 24f) / n
            c.save(); c.translate(x0, y0); c.rotate(turn)
            for (k in 0 until n) { val x = 12f + step * (k + .5f); if (k % 2 == 0) leaf(c, x, -7f, 90f, 21f, paper.leaves[(k / 2) % 2]) else { fill.color = if (k % 4 == 1) YELLOW else RED; c.drawCircle(x, 3f, 3.4f, fill) } }
            c.restore()
        }
        val w = width - 2 * m; val h = height - 2 * m
        side(m, m, 0f, w); side(width - m, m, 90f, h); side(width - m, height - m, 180f, w); side(m, height - m, 270f, h)
        for (x in listOf(m + 3f, width - m - 3f)) for (y in listOf(m + 3f, height - m - 3f)) { fill.color = paper.back; c.drawCircle(x, y, 13f, fill); bloom(c, x, y, 11f) }
    }
}
