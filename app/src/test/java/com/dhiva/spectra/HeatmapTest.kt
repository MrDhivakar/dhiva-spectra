package com.dhiva.spectra

import com.dhiva.spectra.core.Heatmap
import org.junit.Assert.*
import org.junit.Test

class HeatmapTest {
    private val pts = listOf(Heatmap.P(1.0, 1.0, -50), Heatmap.P(5.0, 1.0, -60), Heatmap.P(1.0, 5.0, -80), Heatmap.P(5.0, 5.0, -85))

    @Test fun idwReturnsExactAtMeasurement() = assertEquals(-50.0, Heatmap.idw(1.0, 1.0, pts)!!, 1e-9)
    @Test fun idwBetweenTwoPointsStaysBetween() {
        val v = Heatmap.idw(3.0, 1.0, pts.take(2))!!
        assertTrue(v < -50.0 && v > -60.0); assertEquals(-55.0, v, 1e-6)
    }
    @Test fun noExtrapolationBeyondRange() {
        assertNull(Heatmap.idw(20.0, 20.0, pts)); assertNull(Heatmap.idw(1.0, 1.0, emptyList()))
    }
    @Test fun gridDimensionsAndNoData() {
        val g = Heatmap.grid(10.0, 6.0, listOf(Heatmap.P(0.5, 0.5, -60)), 0.5)
        assertEquals(20, g.cols); assertEquals(12, g.rows)
        assertNotNull(g.at(0, 0)); assertNull(g.at(19, 11))
    }
    @Test fun emptyMeasurementsGiveNoData() {
        val g = Heatmap.grid(4.0, 4.0, emptyList()); assertTrue(g.values.all { it == null }); assertEquals(0.0, Heatmap.stats(g).dataCoveragePct, 0.0)
    }
    @Test fun statsCountWeakAndStrong() {
        val g = Heatmap.grid(6.0, 6.0, pts); val s = Heatmap.stats(g)
        assertTrue(s.weakCells > 0); assertTrue(s.strongCells > 0); assertTrue(s.estimatedCells in 1..s.totalCells)
    }
    @Test fun suggestionNeedsEnoughData() {
        val few = pts.take(3); val g = Heatmap.grid(6.0, 6.0, few)
        assertNull(Heatmap.suggest(6.0, 6.0, few, g).x)
    }
    @Test fun suggestionPointsTowardWeakZoneAndStaysInside() {
        val g = Heatmap.grid(6.0, 6.0, pts); val s = Heatmap.suggest(6.0, 6.0, pts, g)
        assertNotNull(s.x); assertTrue(s.x!! in 0.0..6.0); assertTrue(s.y!! in 0.0..6.0); assertTrue(s.y!! > 1.0)
        assertTrue(s.message.contains("Heuristic"))
    }
    @Test fun noSuggestionWhenAllStrong() {
        val strong = listOf(Heatmap.P(1.0, 1.0, -45), Heatmap.P(3.0, 1.0, -48), Heatmap.P(1.0, 3.0, -50), Heatmap.P(3.0, 3.0, -52))
        assertNull(Heatmap.suggest(4.0, 4.0, strong, Heatmap.grid(4.0, 4.0, strong)).x)
    }
    @Test fun colourEndpointsAndMonotone() {
        assertEquals(0xFF22C55E.toInt(), Heatmap.color(-40.0)); assertEquals(0xFFEF4444.toInt(), Heatmap.color(-95.0))
        assertNotEquals(Heatmap.color(-62.0), Heatmap.color(-68.0))
    }
    @Test fun planValidation() {
        assertNotNull(Heatmap.validPlan("", 3.0, 3.0)); assertNotNull(Heatmap.validPlan("a", null, 3.0))
        assertNotNull(Heatmap.validPlan("a", 0.5, 3.0)); assertNull(Heatmap.validPlan("a", 4.0, 5.0))
    }
}
