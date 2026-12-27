package com.apnigallery.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CircleTest {
    private fun day(date: String) = Day("1", true, "Dadi", date, 1950, "me")

    @Test fun specialDays() {
        assertTrue(day("02-29").isOn(LocalDate.of(2027, 2, 28)))
        assertTrue(day("02-29").isOn(LocalDate.of(2028, 2, 29)) && !day("02-29").isOn(LocalDate.of(2028, 2, 28)))
        assertEquals(LocalDate.of(2027, 1, 3), day("01-03").next(LocalDate.of(2026, 12, 26)))
        assertEquals(LocalDate.of(2026, 12, 26), day("12-26").next(LocalDate.of(2026, 12, 26)))
    }

    @Test fun collagesFillTheirFrame() {
        for (n in 1..MAX_COLLAGE) {
            val all = plans(n)
            assertTrue("$n", all.isNotEmpty())
            for (p in all) {
                val c = cells(p)
                assertEquals(n, c.size)
                assertEquals(1f, c.map { (l, t, r, b) -> (r - l) * (b - t) }.sum(), 1e-3f)
            }
        }
    }

    @Test fun faces() {
        // Points turned by 90 degrees, doubled and moved must map straight back
        val to = floatArrayOf(10f, 10f, 30f, 10f, 20f, 40f)
        val from = FloatArray(6) { i -> if (i % 2 == 0) -2 * to[i + 1] + 5 else 2 * to[i - 1] + 7 }
        val (a, b, x, y) = straighten(from, to)
        for (i in 0..2) { assertEquals(to[2 * i], a * from[2 * i] - b * from[2 * i + 1] + x, 1e-3f); assertEquals(to[2 * i + 1], b * from[2 * i] + a * from[2 * i + 1] + y, 1e-3f) }
        val known = mapOf(1 to floatArrayOf(4f, 0f), 2 to floatArrayOf(0f, 1f))
        assertEquals(1, nearest(floatArrayOf(1f, 0f), known, emptySet()))
        assertNull("someone alike next to them", nearest(floatArrayOf(.6f, -.8f), known, setOf(1)))
        assertEquals("twice in a collage", 1, nearest(floatArrayOf(1f, 0f), known, setOf(1)))
    }
}
