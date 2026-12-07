package com.dhiva.spectra.core

import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Heatmap maths. Cells are only estimated within [MAX_RANGE_M] of a real measurement;
 * everything else stays "no data" so the map never extrapolates into unmeasured space.
 */
object Heatmap {
    const val WEAK_DBM = -70
    const val STRONG_DBM = -55
    const val MAX_RANGE_M = 3.0

    data class P(val x: Double, val y: Double, val rssi: Int)

    class Grid(val cols: Int, val rows: Int, val cellM: Double, val values: List<Double?>) {
        fun at(c: Int, r: Int): Double? = values[r * cols + c]
    }

    data class Stats(val totalCells: Int, val estimatedCells: Int, val weakCells: Int, val strongCells: Int, val avgRssi: Double?) {
        val dataCoveragePct: Double get() = if (totalCells == 0) 0.0 else estimatedCells * 100.0 / totalCells
    }

    data class Suggestion(val x: Double?, val y: Double?, val message: String)

    fun idw(x: Double, y: Double, pts: List<P>, power: Double = 2.0, maxRange: Double = MAX_RANGE_M): Double? {
        var num = 0.0; var den = 0.0; var any = false
        for (p in pts) {
            val d = hypot(x - p.x, y - p.y)
            if (d < 1e-6) return p.rssi.toDouble()
            if (d > maxRange) continue
            any = true
            val w = 1.0 / d.pow(power)
            num += w * p.rssi; den += w
        }
        return if (any) num / den else null
    }

    fun grid(widthM: Double, heightM: Double, pts: List<P>, cellM: Double = 0.5, maxRange: Double = MAX_RANGE_M): Grid {
        val cols = ceil(widthM / cellM).toInt().coerceAtLeast(1)
        val rows = ceil(heightM / cellM).toInt().coerceAtLeast(1)
        val vals = ArrayList<Double?>(cols * rows)
        for (r in 0 until rows) for (c in 0 until cols) {
            val cx = min((c + 0.5) * cellM, widthM); val cy = min((r + 0.5) * cellM, heightM)
            vals += idw(cx, cy, pts, maxRange = maxRange)
        }
        return Grid(cols, rows, cellM, vals)
    }

    fun stats(g: Grid): Stats {
        val v = g.values.filterNotNull()
        return Stats(g.values.size, v.size, v.count { it < WEAK_DBM }, v.count { it >= STRONG_DBM }, if (v.isEmpty()) null else v.average())
    }

    fun suggest(widthM: Double, heightM: Double, pts: List<P>, g: Grid): Suggestion {
        if (pts.size < 4) return Suggestion(null, null, "Record at least 4 measurements spread around the room before a suggestion can be made.")
        val weak = ArrayList<Pair<Double, Double>>()
        for (r in 0 until g.rows) for (c in 0 until g.cols) {
            val v = g.at(c, r) ?: continue
            if (v < WEAK_DBM) weak += (min((c + 0.5) * g.cellM, widthM) to min((r + 0.5) * g.cellM, heightM))
        }
        if (weak.isEmpty()) return Suggestion(null, null, "No weak zone found in the measured area (all estimates are at or above $WEAK_DBM dBm). No change suggested.")
        val wx = weak.map { it.first }.average(); val wy = weak.map { it.second }.average()
        val best = pts.maxBy { it.rssi }
        val tx = ((best.x + wx) / 2).coerceIn(0.0, widthM); val ty = ((best.y + wy) / 2).coerceIn(0.0, heightM)
        return Suggestion(tx, ty, "Weak signal centres around (%.1f, %.1f) m, while the strongest reading (%d dBm) was at (%.1f, %.1f) m. ".format(wx, wy, best.rssi, best.x, best.y) +
            "Heuristic only: the app does not know where your router is. If the router sits near the strong spot, moving it toward (%.1f, %.1f) m may even out coverage. ".format(tx, ty) +
            "Walls, furniture and unmeasured areas are not modelled; re-measure after moving it.")
    }

    private val stops = listOf(-50 to 0xFF22C55E.toInt(), -60 to 0xFFEAB308.toInt(), -70 to 0xFFF97316.toInt(), -85 to 0xFFEF4444.toInt())

    /** ARGB colour for an RSSI: green (strong) through yellow and orange to red (weak). */
    fun color(rssi: Double): Int {
        if (rssi >= stops.first().first) return stops.first().second
        if (rssi <= stops.last().first) return stops.last().second
        for (i in 0 until stops.size - 1) {
            val (a, ca) = stops[i]; val (b, cb) = stops[i + 1]
            if (rssi <= a && rssi >= b) {
                val t = ((a - rssi) / (a - b)).toFloat()
                fun ch(s: Int) = ((ca shr s and 0xFF) + ((cb shr s and 0xFF) - (ca shr s and 0xFF)) * t).toInt()
                return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
        }
        return stops.last().second
    }

    fun validPlan(name: String, w: Double?, h: Double?): String? = when {
        name.isBlank() -> "Give the plan a name."
        w == null || h == null -> "Enter the room width and length in metres."
        w !in 1.0..100.0 || h !in 1.0..100.0 -> "Dimensions must be between 1 and 100 metres."
        else -> null
    }
}
