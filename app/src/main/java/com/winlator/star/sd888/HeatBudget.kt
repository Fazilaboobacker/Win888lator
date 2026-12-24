package com.winlator.star.sd888

import kotlin.math.exp

/**
 * How much heat the phone can lose today, in watts: the power at which its board would stay at one temperature. It changes
 * with the room, the cooler and where the cooler sits (4.7 to 6 W between sessions on the Xperia 1 III), and no surface
 * reading shows it. The board does: at a steady power it rises above that budget and falls below it.
 *
 * Every [EVERY_S] seconds: the slope of the board over the last minute against the power of the same time. A straight line
 * through those points crosses zero at the budget. Older points fade, so putting the cooler on or off shows in a few minutes.
 */
internal class HeatBudget(private val holdAt: Double) {
    private class Sample(val t: Double, var board: Double, val watts: Double)

    private val recent = ArrayDeque<Sample>()
    private var nextAt = Double.NaN
    private var points = 0
    // Weighted sums for the line slope = a * watts + b, started with what the Xperia 1 III showed: 1 °C a minute per watt.
    private var w = 0.0; private var x = 0.0; private var y = 0.0; private var xx = 0.0; private var xy = 0.0

    /** °C a minute now, null = not known yet. */
    var slope: Double? = null
        private set

    init {
        point(PRIOR_W - 1, -1.0)
        point(PRIOR_W + 1, 1.0)
    }

    private fun point(watts: Double, perMin: Double) {
        w += 1; x += watts; y += perMin; xx += watts * watts; xy += watts * perMin
    }

    /** Every tick while the game plays. [board] on the common scale ([CutPoint]). */
    fun add(t: Double, board: Double?, watts: Double, charging: Boolean) {
        if (recent.lastOrNull()?.let { t - it.t > 10 } == true) forget()
        if (charging || board == null || watts !in 0.5..25.0) return forget()
        recent.addLast(Sample(t, board, watts))
        while (t - recent.first().t > SPAN_S + LAG_S) recent.removeFirst()
        if (nextAt.isNaN()) nextAt = t + SPAN_S + LAG_S
        if (t < nextAt) return
        nextAt = t + EVERY_S
        val now = recent.filter { t - it.t <= SPAN_S }
        val mt = now.sumOf { it.t } / now.size
        val mb = now.sumOf { it.board } / now.size
        val spread = now.sumOf { (it.t - mt) * (it.t - mt) }
        if (spread <= 0) return
        val perMin = now.sumOf { (it.t - mt) * (it.board - mb) } / spread * 60
        slope = perMin
        // Far below the working temperature the phone's body still soaks up heat, and that would look like a big budget.
        if (mb < holdAt - NEAR_C) return
        // The board follows the power late.
        val power = recent.filter { it.t <= t - LAG_S }.map { it.watts }.average()
        val fade = exp(-EVERY_S / FADE_S)
        w *= fade; x *= fade; y *= fade; xx *= fade; xy *= fade
        // Warmer than the hold temperature it loses a little more.
        point(power - LOSS_W_PER_C * (mb - holdAt), perMin)
        points++
    }

    /** The scale moved by [by] °C (another sensor, [CutPoint]). */
    fun shift(by: Double) = recent.forEach { it.board += by }

    /** After a pause, or on the charger, the line of readings starts again. What was learned stays. */
    private fun forget() {
        recent.clear()
        nextAt = Double.NaN
        slope = null
    }

    /** Watts the phone can lose with the board at the hold temperature, or null before there is enough to say. */
    fun watts(): Double? {
        if (points < ENOUGH) return null
        val var0 = xx - x * x / w
        val a = (if (var0 > 1e-6) (xy - x * y / w) / var0 else 1.0).coerceIn(0.4, 2.5)
        return (x / w - (y / w) / a).coerceIn(1.0, 20.0)
    }

    companion object {
        const val PRIOR_W = 5.0
        const val EVERY_S = 20.0
        const val SPAN_S = 60.0
        const val LAG_S = 15.0
        const val FADE_S = 480.0
        const val NEAR_C = 4.0
        const val ENOUGH = 6
        const val LOSS_W_PER_C = 0.2
    }
}

/**
 * What one game costs: the average power at each frame rate, while the phone holds no big core back. Kept from session to
 * session. With today's [HeatBudget] it says which frame rate the phone can keep up in this game.
 */
internal class FpsCost(text: String? = null) {
    private val watts = java.util.TreeMap<Int, DoubleArray>()        // fps -> sum of watts, samples

    init {
        text.orEmpty().split(';').forEach { p ->
            val f = p.split(':')
            val fps = f.getOrNull(0)?.toIntOrNull()
            val w = f.getOrNull(1)?.toDoubleOrNull()
            val n = f.getOrNull(2)?.toDoubleOrNull()
            if (fps != null && w != null && n != null && fps in 5..240 && w in 0.5..25.0 && n >= 1) watts[fps] = doubleArrayOf(w * n, n)
        }
    }

    fun add(fps: Double, w: Double) {
        if (!(fps in 5.0..240.0) || !(w in 0.5..25.0)) return
        val b = watts.getOrPut((fps + 0.5).toInt()) { doubleArrayOf(0.0, 0.0) }
        if (b[1] >= KEEP) { b[0] *= 0.5; b[1] *= 0.5 }
        b[0] += w
        b[1] += 1.0
    }

    /** The frame rate that takes [budget] watts, or null when the game was not seen at different enough rates. */
    fun fpsFor(budget: Double): Double? {
        val b = watts.filterValues { it[1] >= SURE }.map { (f, v) -> Triple(f.toDouble(), v[0] / v[1], minOf(v[1], 200.0)) }
        if (b.size < 3 || b.last().first - b.first().first < 5) return null
        val n = b.sumOf { it.third }
        val mf = b.sumOf { it.first * it.third } / n
        val mw = b.sumOf { it.second * it.third } / n
        val sff = b.sumOf { (it.first - mf) * (it.first - mf) * it.third }
        val perFps = b.sumOf { (it.first - mf) * (it.second - mw) * it.third } / sff
        if (perFps < 0.02) return null          // power does not follow the rate here
        return (mf + (budget - mw) / perFps).coerceIn(b.first().first - 2, b.last().first + 2)
    }

    /** "24=5.6 30=6.4": watts at each rate seen often enough. */
    fun describe(): String = watts.filterValues { it[1] >= SURE }.entries.joinToString(" ") { (f, v) -> "$f=%.1f".format(java.util.Locale.US, v[0] / v[1]) }

    fun store(): String = watts.entries.joinToString(";") { (f, v) -> "$f:%.2f:%.0f".format(java.util.Locale.US, v[0] / v[1], v[1]) }

    companion object {
        const val SURE = 15.0
        const val KEEP = 600.0
    }
}
