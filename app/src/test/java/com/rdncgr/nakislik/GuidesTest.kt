package com.rdncgr.nakislik

import com.rdncgr.nakislik.Guides.Box
import com.rdncgr.nakislik.Guides.Line
import org.junit.Assert.*
import org.junit.Test

class GuidesTest {
    private val hoop = Box(-1000f, -1300f, 1000f, 1300f)
    private val a = Box(-800f, -500f, -400f, -300f)

    @Test fun topsAndBottomsAlign() {
        val top = Guides.snap(Box(100f, -495f, 300f, -420f), listOf(a), hoop, 10f)
        assertEquals(0f, top.dx, 0f); assertEquals(-5f, top.dy, 0f); assertEquals(listOf(Line(-800f, -500f, 300f, -500f)), top.lines)
        val bottom = Guides.snap(Box(100f, -380f, 300f, -307f), listOf(a), hoop, 10f)
        assertEquals(7f, bottom.dy, 0f); assertEquals(listOf(Line(-800f, -300f, 300f, -300f)), bottom.lines)
    }

    @Test fun sameHeightShowsTopMiddleAndBottom() {
        val s = Guides.snap(Box(100f, -497f, 300f, -297f), listOf(a), hoop, 10f)
        assertEquals(-3f, s.dy, 0f); assertEquals(setOf(-500f, -400f, -300f), s.lines.map { it.y1 }.toSet())
    }

    @Test fun sidesAndNeighboursAlign() {
        assertEquals(listOf(Line(-800f, -500f, -800f, 200f)), Guides.snap(Box(-796f, 100f, -500f, 200f), listOf(a), hoop, 10f).lines)
        // Altındaki katmana bitişik
        val s = Guides.snap(Box(100f, -306f, 333f, -200f), listOf(a), hoop, 10f); assertEquals(6f, s.dy, 0f); assertEquals(1, s.lines.size)
    }

    @Test fun hoopCentreAlwaysWorks() {
        val s = Guides.snap(Box(-96f, -47f, 104f, 53f), emptyList(), hoop, 10f)
        assertEquals(-4f, s.dx, 0f); assertEquals(-3f, s.dy, 0f)
        assertEquals(setOf(Line(0f, -1300f, 0f, 1300f), Line(-1000f, 0f, 1000f, 0f)), s.lines.toSet())
    }

    @Test fun equalGapsAboveAndBelow() {
        val up = Box(-300f, -900f, 300f, -700f); val down = Box(-250f, 300f, 350f, 400f)
        val s = Guides.snap(Box(-233f, -256f, 111f, -156f), listOf(up, down), hoop, 10f)
        assertEquals(6f, s.dy, 0f); assertEquals(0f, s.dx, 0f)
        assertEquals(listOf(450f, 450f), s.lines.map { it.gap }); assertEquals(-700f, s.lines[0].y1, 0f); assertEquals(-250f, s.lines[0].y2, 0f)
    }

    @Test fun farLayersDoNotPull() {
        val s = Guides.snap(Box(123f, 456f, 300f, 700f), listOf(a), hoop, 10f)
        assertEquals(0f, s.dx, 0f); assertEquals(0f, s.dy, 0f); assertTrue(s.lines.isEmpty())
    }
}
