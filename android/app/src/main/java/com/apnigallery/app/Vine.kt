package com.apnigallery.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.*

val vinePapers = listOf(
    Paper("White", "सफ़ेद", 0xFFFFFFFF.toInt(), 0xFF0F6B4F.toInt(), 0xFF0B4F3C.toInt(), 0xFFFFFFFF.toInt(), listOf(0xFF1E9A6A.toInt(), 0xFF0F6B4F.toInt(), 0xFF7CCB74.toInt()), 0xFF0A2E27.toInt()),
    Paper("Mint", "पुदीना", 0xFFCDF3E2.toInt(), 0xFF0F6B4F.toInt(), 0xFF0B4F3C.toInt(), 0xFFCDF3E2.toInt(), listOf(0xFF1E9A6A.toInt(), 0xFF0F6B4F.toInt(), 0xFF62B55F.toInt()), 0xFF0A2E27.toInt()),
    Paper("Night", "रात", 0xFF08231F.toInt(), 0xFF35B884.toInt(), 0xFFB3125F.toInt(), 0xFFFFFFFF.toInt(), listOf(0xFF35B884.toInt(), 0xFF1B7F5E.toInt(), 0xFFA5E07A.toInt()), 0xFFFFFFFF.toInt()),
)
private const val MAGENTA = 0xFFE0257F.toInt()
private const val ROSE = 0xFFFF7DB5.toInt()
private const val GOLD = 0xFFFFC94D.toInt()
private const val HEAD = FACE * 1.38f // from the middle of an arch to its point

/** The family as a creeper hanging from a scalloped canopy: the oldest under the name, the youngest at the tips. */
class Vine(context: Context, tree: List<Relative>, photos: Map<String, Bitmap>, title: String, paper: Paper) : Poster(context, tree, photos, title, paper, down = true) {
    /** Heart-shaped, like betel. */
    override val leaf = Path().apply { moveTo(.14f, 0f); cubicTo(-.16f, -.5f, .42f, -.66f, 1f, 0f); cubicTo(.42f, .66f, -.16f, .5f, .14f, 0f); close() }

    /** A window with a pointed arch. */
    override fun outline(x: Float, y: Float, s: Float) = Path().apply {
        val w = s * .94f; val r = s * .3f
        moveTo(x, y - s * 1.38f); cubicTo(x + w * .16f, y - s * 1.08f, x + w, y - s * .92f, x + w, y - s * .14f)
        lineTo(x + w, y + s - r); quadTo(x + w, y + s, x + w - r, y + s); lineTo(x - w + r, y + s); quadTo(x - w, y + s, x - w, y + s - r)
        lineTo(x - w, y - s * .14f); cubicTo(x - w, y - s * .92f, x - w * .16f, y - s * 1.08f, x, y - s * 1.38f); close()
    }
    override val fills = listOf(GOLD to 0xFF0A2E27.toInt(), 0xFFFFC2DA.toInt() to 0xFF0A2E27.toInt(), 0xFFBFEFA8.toInt() to 0xFF0A2E27.toInt(), 0xFFB3125F.toInt() to 0xFFFFFFFF.toInt())
    override fun garland(c: Canvas, x: Float, y: Float) { for (k in 0..14) { val t = k / 7f - 1; bloom(c, x + t * (FACE - 4f), y - 12f + (1 - t * t) * (FACE + 6f), 6.4f) } }

    /** Bougainvillea: three papery petals around a small heart. */
    private fun petals(c: Canvas, x: Float, y: Float, r: Float, turn: Float, color: Int = MAGENTA) {
        c.save(); c.translate(x, y); c.rotate(turn)
        for (k in 0 until 3) {
            c.save(); c.rotate(k * 120f)
            fill.color = color; c.drawPath(Path().apply { moveTo(0f, 0f); cubicTo(-r * .95f, -r * .45f, -r * .5f, -r * 1.15f, 0f, -r * 1.25f); cubicTo(r * .5f, -r * 1.15f, r * .95f, -r * .45f, 0f, 0f); close() }, fill)
            pen.color = paper.back; pen.strokeWidth = r * .09f; c.drawLine(0f, -r * .35f, 0f, -r * .92f, pen); c.restore()
        }
        fill.color = GOLD; c.drawCircle(0f, 0f, r * .24f, fill); c.restore()
    }
    private fun spray(c: Canvas, x: Float, y: Float, seed: Int) { petals(c, x - 8f, y - 2f, 10f, rnd(seed, 1) * 120, ROSE); petals(c, x + 8f, y, 10f, rnd(seed, 2) * 120); petals(c, x, y + 11f, 11f, rnd(seed, 3) * 120) }

    /** A tendril that curls up on itself. */
    private fun curl(c: Canvas, x: Float, y: Float, side: Float, size: Float) {
        val path = Path().apply { moveTo(x, y) }
        for (k in 0..26) { val t = k / 26f; val a = -PI.toFloat() / 2 + t * 3.4f * PI.toFloat(); val r = size * .5f * (1 - t * .82f); path.lineTo(x + side * (size * .55f + cos(a) * r) * min(1f, t * 5), y + size * .5f + sin(a) * r) }
        pen.color = paper.leaves[0]; pen.strokeWidth = 2f; c.drawPath(path, pen)
    }

    /** Two thin strands wound around each other. */
    private fun strand(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, w: Float, seed: Int, grown: Float, leafy: Boolean = true, flat: Boolean = false) {
        if (grown <= 0f) return
        val long = hypot(x1 - x0, y1 - y0); val p = bend(x0, y0, x1, y1, if (leafy && long > 60f) (rnd(seed, 1) - .5f) * 20f else 0f, flat)
        val n = (long / 4f).toInt().coerceAtLeast(6)
        for (half in 0..1) {
            val path = Path()
            for (i in 0..(n * grown).toInt()) {
                val t = i / n.toFloat(); val q = p(t)
                val off = sin(t * long / 15f + half * PI.toFloat()) * w * .42f * min(1f, min(t, 1 - t) * 8) // meet at both ends
                if (i == 0) path.moveTo(q.x - q.dy * off, q.y + q.dx * off) else path.lineTo(q.x - q.dy * off, q.y + q.dx * off)
            }
            pen.color = if (half == 0) paper.leaves[0] else paper.wood; pen.strokeWidth = (w * .52f).coerceAtLeast(2.6f); c.drawPath(path, pen)
        }
        if (!leafy) return
        val steps = (long / 14f).toInt()
        for (i in 1 until steps) {
            val t = i / steps.toFloat(); if (t > grown) break
            val q = p(t); val side = if (i % 2 == 0) 1f else -1f
            val turn = 90f - side * (38f + rnd(seed, i) * 34f); val out = Math.toRadians(turn.toDouble()) // leaves hang, whichever way the stem runs
            val size = 24f + rnd(i, seed) * 11f
            if (!room(q.x + cos(out).toFloat() * size, q.y + sin(out).toFloat() * size, 7f)) continue
            when {
                i % 8 == 5 -> spray(c, q.x + side * 13f, q.y + 9f, seed + i)
                i % 5 == 2 -> curl(c, q.x, q.y, side, 19f)
                else -> leaf(c, q.x + cos(out).toFloat() * 2f, q.y + sin(out).toFloat() * 2f, turn, size, paper.leaves[(rnd(seed + 7, i) * 2.99f).toInt()])
            }
        }
    }

    override fun draw(c: Canvas, grown: Float, frame: Boolean) {
        c.drawColor(paper.back)
        if (frame) lattice(c)
        for ((ids, xs) in grove.stems) {
            val spots = ids.mapNotNull { at[it] }; if (spots.isEmpty()) continue
            val y = spots[0].second; val w = (ids.maxOf(::thick) * .5f + 5f).coerceAtMost(15f); val seed = ids[0].hashCode()
            var px = shift + xs[0] * col; var py = soil - 8f
            xs.forEachIndexed { k, column ->
                val x = shift + column * col; val qy = if (k < xs.lastIndex) soil + lift + k * row else if (ids.size == 2) y - HEAD - 34f else y - HEAD
                strand(c, px, py, x, qy, w, seed + k, stage(k, grown)); px = x; py = qy
            }
            if (ids.size == 2) for ((x, _) in spots) strand(c, px, py, x, y - HEAD + 2f, w * .8f, 0, age(xs.lastIndex, grown), leafy = false, flat = true)
        }
        val done = HashSet<String>()
        for (r in tree) {
            val (x, y) = at[r.id] ?: continue
            val line = grove.spots[r.id]!!.row; val now = age(line, grown)
            val own = kids[r.id].orEmpty()
            val under = y + FACE + 6f + label(r)
            if (own.isEmpty()) { // the tip of the vine
                if (now >= 1f) { strand(c, x, under, x + (rnd(r.id.hashCode(), 4) - .5f) * 14f, under + 22f, 4f, 0, 1f, leafy = false); leaf(c, x - 2f, under + 7f, 140f, 19f, paper.leaves[1]); leaf(c, x + 2f, under + 7f, 40f, 19f, paper.leaves[0]); spray(c, x, under + 25f, r.id.hashCode()) }
                continue
            }
            val mate = r.partner?.let { by[it] }?.takeIf { grove.spots[it.id]?.row == line }
            val fx = if (mate != null) (x + at[mate.id]!!.first) / 2 else x
            val low = if (mate != null) maxOf(under, y + FACE + 6f + label(mate)) else under
            if (mate != null) { strand(c, x, y + 14f, fx, y + FACE, thick(r.id) * .35f + 3f, 0, now, leafy = false, flat = true); if (done.add("+" + minOf(r.id, mate.id))) strand(c, fx, y + FACE - 2f, fx, low, min(thick(r.id) * .4f + 4f, 13f), 0, now, leafy = false) }
            for (k in own) {
                if (mate != null && mate.id in k.parents && !done.add(k.id)) continue
                val (kx, ky) = at[k.id] ?: continue
                strand(c, fx, low - 2f, kx, ky - HEAD + 2f, min(thick(k.id) * .4f + 3.5f, 12f), k.id.hashCode(), stage(grove.spots[k.id]!!.row, grown))
            }
        }
        canopy(c, if (frame) 44f else 0f)
        for (r in tree) {
            val m = r.partner?.takeIf { it > r.id && grove.spots[it]?.row == grove.spots[r.id]?.row } ?: continue
            if (age(grove.spots[r.id]!!.row, grown) >= 1f) swag(c, at[r.id]!!, at[m]!!)
        }
        for (r in tree) {
            val (x, y) = at[r.id] ?: continue
            val a = age(grove.spots[r.id]!!.row, grown); if (a <= 0f) continue
            val s = pop(a); val seed = r.id.hashCode()
            c.save(); c.scale(s, s, x, y - HEAD); person(c, r, x, y)
            // The vine creeps over the arch
            for ((k, turn) in listOf(172f, 147f, 8f, 33f).withIndex()) { val side = if (k < 2) -1f else 1f; val far = if (k % 2 == 0) 3f else 22f; leaf(c, x + side * far, y - HEAD + far * .85f, turn, 20f + rnd(seed, k) * 6f, paper.leaves[(k + abs(seed % 2)) % 3]) }
            petals(c, x, y - HEAD + 4f, 11f, rnd(seed, 8) * 120, if (seed % 2 == 0) MAGENTA else ROSE)
            c.restore()
        }
    }

    /** The flowers bride and groom put round each other, hung between two partners. */
    private fun swag(c: Canvas, a: Pair<Float, Float>, b: Pair<Float, Float>) {
        val x0 = min(a.first, b.first) + FACE - 4f; val x1 = max(a.first, b.first) - FACE + 4f; val n = ((x1 - x0) / 8.5f).roundToInt().coerceAtLeast(4)
        for (k in 0..n) { val t = k / n.toFloat() * 2 - 1; petals(c, x0 + (x1 - x0) * k / n, a.second + 2f + (1 - t * t) * 17f, if (k * 2 == n) 9f else 7f, k * 47f, if (k % 2 == 0) MAGENTA else ROSE) }
    }

    private fun canopy(c: Canvas, edge: Float) {
        val a = edge; val b = width - edge; val n = ((b - a) / 46f).roundToInt(); val w = (b - a) / n; val y = soil - 22f
        for (k in 0..n) { // buds on threads, between the scallops
            val x = (a + k * w).coerceIn(a + 9f, b - 9f); val drop = if (k % 2 == 0) 30f else 17f
            pen.color = paper.wood; pen.strokeWidth = 1.8f; c.drawLine(x, y, x, y + drop, pen); petals(c, x, y + drop + 3f, 7.5f, 180f, if (k % 2 == 0) MAGENTA else ROSE)
        }
        fill.color = paper.ground; c.drawRect(a, edge, b, y, fill)
        for (k in 0 until n) { fill.color = paper.ground; c.drawArc(RectF(a + k * w, y - 22f, a + (k + 1) * w, y + 22f), 0f, 180f, true, fill); fill.color = GOLD; c.drawCircle(a + (k + .5f) * w, y + 8f, 3.6f, fill) }
        pen.color = GOLD; pen.strokeWidth = 2f; c.drawLine(a, y - 10f, b, y - 10f, pen)
        val mid = (edge + y - 10f) / 2
        line(c, title, width / 2, mid + 10f * big, 62f * big, 700, paper.onGround, b - a - 60f)
        line(c, about, width / 2, mid + 40f * big, 19f * big, 500, paper.onGround, b - a - 60f)
    }

    /** A garden trellis all the way round. */
    private fun lattice(c: Canvas) {
        val o = 20f; val i = 44f
        fun side(x0: Float, y0: Float, turn: Float, long: Float) {
            val n = (long / 24f).roundToInt(); val s = long / n; val h = i - o
            c.save(); c.translate(x0, y0); c.rotate(turn); pen.color = paper.leaves[0]; pen.strokeWidth = 1.8f
            for (k in 0 until n) { c.drawLine(k * s, 0f, (k + 1) * s, h, pen); c.drawLine(k * s, h, (k + 1) * s, 0f, pen) }
            for (k in 0 until n) if (k % 4 == 2) petals(c, (k + .5f) * s, h / 2, 7f, 0f, if (k % 8 == 2) MAGENTA else ROSE)
            c.restore()
        }
        side(i, o, 0f, width - 2 * i); side(width - o, i, 90f, height - 2 * i); side(width - i, height - o, 180f, width - 2 * i); side(o, height - i, 270f, height - 2 * i)
        pen.color = paper.wood; pen.strokeWidth = 2.5f; c.drawRect(o, o, width - o, height - o, pen); c.drawRect(i, i, width - i, height - i, pen)
        for (x in listOf((o + i) / 2, width - (o + i) / 2)) for (y in listOf((o + i) / 2, height - (o + i) / 2)) petals(c, x, y, 12f, 0f)
    }
}
