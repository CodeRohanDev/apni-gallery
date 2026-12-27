package com.apnigallery.app

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class ExtrasTest {
    @Test fun searchNeedsEveryWord() {
        val t = "img_1.jpg camera goa india photo 5 december dec 2025 friday"
        assertTrue(matches(t, "Dec 2025 goa")); assertTrue(matches(t, "frid")); assertTrue(matches(t, ""))
        assertFalse(matches(t, "goa 2024")); assertFalse(matches(t, "oa")) // short fragments only match word starts
    }
    @Test fun cropStaysInsideAndKeepsShape() {
        val full = Rect(0f, 0f, 1f, 1f)
        val out = dragCrop(full, 3, 5f, 5f, null, 1.5f)
        assertEquals(full, out)
        val sq = dragCrop(Rect(.2f, .2f, .6f, .8f), 3, .3f, 0f, 1f, 1.5f) // 1:1 on a 3:2 picture
        assertEquals(1f, sq.width * 1.5f / sq.height, .01f)
        assertTrue(sq.right <= 1f && sq.bottom <= 1.0001f)
        val tiny = dragCrop(full, 0, 2f, 2f, null, 1f)
        assertTrue(tiny.width >= .09f && tiny.height >= .09f)
        val moved = dragCrop(Rect(.5f, .5f, .9f, .9f), 4, 1f, -1f, null, 1f)
        assertEquals(1f, moved.right, .001f); assertEquals(0f, moved.top, .001f); assertEquals(.4f, moved.width, .001f)
    }
}
