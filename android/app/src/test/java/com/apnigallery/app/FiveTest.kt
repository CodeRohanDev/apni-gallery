package com.apnigallery.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class FiveTest {
    private fun r(id: String, p1: String? = null, p2: String? = null, partner: String? = null) = Relative(id, id, null, null, null, p1, p2, partner, 0, "o")
    @Test fun wholeFamilyStandsApartAndInGenerations() {
        val all = listOf(
            r("me", "papa", "maa", "wife"), r("dadu", partner = "dadi"), r("dadi", partner = "dadu"), r("nanu", partner = "nani"), r("nani", partner = "nanu"),
            r("papa", "dadu", "dadi", "maa"), r("maa", "nanu", "nani", "papa"), r("bro", "papa", "maa"), r("sis", "papa", "maa"),
            r("wife", "sasur", partner = "me"), r("sasur"), r("a", "me", "wife"), r("b", "me", "wife"), r("c", "me", "wife"), r("chacha", "dadu", "dadi"), r("mama", "nanu", "nani"), r("alone"),
        )
        for (order in listOf(all, all.reversed(), all.shuffled(java.util.Random(3)))) {
            val g = grove(order)
            assertEquals(all.map { it.id }.toSet(), g.spots.keys)
            g.spots.values.groupBy { it.row }.values.forEach { row -> row.map { it.x }.sorted().zipWithNext { a, b -> assertTrue("$a $b", b - a >= 1f) } }
            for (p in all) for (k in p.parents) assertEquals(g.spots[k]!!.row + 1, g.spots[p.id]!!.row)
            for (p in all) p.partner?.let { assertEquals(1.12f, kotlin.math.abs(g.spots[it]!!.x - g.spots[p.id]!!.x), .01f) }
            assertEquals(0, g.spots["dadu"]!!.row); assertEquals(3, g.spots["a"]!!.row)
            assertEquals(2, g.stems.single { "sasur" in it.first }.second.size) // reaches the ground past one row
        }
        assertTrue(grove(emptyList()).spots.isEmpty())
    }
    @Test fun bookKeepsEveryPhotoWholeAndInOrder() {
        val rnd = java.util.Random(4)
        for (n in listOf(1, 2, 3, 7, 50)) {
            val a = List(n) { listOf(.56f, .75f, 1f, 1.33f, 1.78f)[rnd.nextInt(5)] }
            val pages = leaves(a)
            assertEquals((0 until n).toList(), pages.flatten().map { it.index })
            pages.flatten().forEach { p ->
                assertEquals(a[p.index], (p.right - p.left) / (p.bottom - p.top), .01f)
                assertTrue(p.left >= .069f && p.right <= .931f && p.top >= .069f && p.bottom <= 297f / 210 - .089f)
            }
        }
        assertTrue(leaves(List(12) { 1.5f }).size in 3..7)
    }
    @Test fun pdfPointsAtItsParts() {
        val o = ByteArrayOutputStream()
        PictureBook(o).apply { page(ByteArray(300) { 7 }, 10, 14); page(ByteArray(5), 10, 14); finish() }
        val s = o.toString("ISO-8859-1")
        val start = s.substringAfter("startxref\n").substringBefore("\n").toInt()
        assertTrue(s.startsWith("xref\n0 9\n", start))
        s.substring(start).lines().drop(3).take(8).forEachIndexed { i, l -> assertTrue(l, s.startsWith("${i + 1} 0 obj", l.take(10).toInt())) }
    }
    private class P(val id: Int, val at: Long, val likes: Int = 0)
    @Test fun monthVideoTakesOneOfABurstAndEveryDay() {
        val d = 86_400_000L; val t0 = 1_765_000_000_000L
        val burst = List(10) { P(it, t0 + it * 5000, if (it == 6) 2 else 0) }
        val rest = List(12) { P(100 + it, t0 + (it % 6 + 1) * d + it * 400_000L) }
        val b = best(burst + rest, { it.at }, { it.likes }, 9)
        assertEquals(9, b.size)
        assertEquals(listOf(6), b.filter { it.id < 100 }.map { it.id })
        assertEquals(7, b.map { day(it.at) }.distinct().size)
        assertEquals(b.sortedBy { it.at }, b)
        assertEquals(10, best(burst, { it.at }, { it.likes }).size) // one moment only: better all than none
    }
}
