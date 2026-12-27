package com.apnigallery.app

import org.junit.Assert.*
import org.junit.Test

class JustifyTest {
    @Test fun rowsFillTheWidthAndLoseNothing() {
        val shapes = List(57) { listOf(0.6f, 0.75f, 1f, 1.33f, 1.78f, 2f)[it * 7 % 6] }
        val rows = justify(shapes, 360f, 128f, 5f)
        assertEquals(shapes.indices.toList(), rows.flatMap { it.from until it.until })
        rows.dropLast(1).forEach { r ->
            assertEquals(360f, shapes.subList(r.from, r.until).sum() * r.height + 5f * (r.until - r.from - 1), 0.1f)
            assertTrue("height ${r.height}", r.height in 90f..200f)
        }
        val last = rows.last()
        assertTrue(shapes.subList(last.from, last.until).sum() * last.height <= 360.1f)
    }
    @Test fun narrowVideosAreNotSquashed() { // two tall and two wide used to share one tiny row
        assertTrue(justify(listOf(.6f, .6f, 1.78f, 1.78f), 360f, 128f, 5f).all { it.height > 95f })
    }
    @Test fun edges() {
        assertTrue(justify(emptyList(), 360f, 128f, 5f).isEmpty())
        assertEquals(1, justify(listOf(0.6f), 360f, 128f, 5f).size)
    }
}
