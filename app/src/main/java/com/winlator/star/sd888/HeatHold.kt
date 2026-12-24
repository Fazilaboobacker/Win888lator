package com.winlator.star.sd888

/**
 * The heat FPS limit's second way of working: hold the board at one temperature, just under the point where the phone
 * switches a fast core off, and let the FPS limit be whatever that takes.
 *
 * Fixed steps only fit the day they were picked on. How much heat the phone can lose changes with the room, the cooler and
 * its own body (about 4.7 to 6 W between sessions), so one limit is too low on a cool day and still too high on a warm
 * one. There the phone takes CPU6 away, the game drops, the board cools, CPU6 comes back, power jumps and it starts over.
 *
 *  - The limit moves slowly up while the board is under [Settings.holdAt] and heading to stay there, and down otherwise.
 *    It looks at where the board will be in [AHEAD_S] seconds, because heat arrives late.
 *  - When the phone does switch a fast core off, the limit that led there is remembered as too high. It comes back below
 *    that and only tries more again after [FORGET_S] seconds without another cut, so the return of the core is gentle.
 *
 * Pure logic, called every [Sd888Session.TICK_MS]. Tuned on a model of the phone's heat made from its own logs.
 */
class HeatHold {
    private var fps = Double.NaN
    private var ceiling = 0.0
    private val seen = ArrayDeque<DoubleArray>()    // time, board
    private var wasCut = false
    private var cutAt = Double.NEGATIVE_INFINITY
    private var last = Double.NaN

    /**
     * The limit for now. [coreCut] = the phone holds back a fast core besides the fastest one (that one is given up
     * first and matters least). [realFps] 0 = not known. [guide] = the rate the phone can keep up today in this game, by
     * what it measured ([HeatBudget], [FpsCost]), null = not known: near the hold temperature the limit climbs above it
     * slowly and drifts back. On the model that takes away most of the cuts that are left, for about 2% of the average rate.
     */
    fun update(t: Double, boardC: Double?, coreCut: Boolean, realFps: Float, s: HeatLimit.Settings, guide: Double? = null): Int {
        val lo = s.holdMin.toDouble()
        val hi = maxOf(s.holdMax, s.holdMin).toDouble()
        if (fps.isNaN()) { fps = hi; ceiling = hi }
        val dt = if (last.isNaN()) 2.0 else (t - last).coerceIn(0.0, 5.0)
        // Back from a pause: the readings from before say nothing about where the board is heading now.
        if (!last.isNaN() && t - last > WINDOW_S) seen.clear()
        last = t
        if (boardC != null) seen.addLast(doubleArrayOf(t, boardC))
        while (seen.isNotEmpty() && t - seen.first()[0] > WINDOW_S) seen.removeFirst()

        if (coreCut && !wasCut) {
            ceiling = maxOf(lo + 1.0, minOf(ceiling, fps) - 1.5)
            fps = maxOf(lo, ceiling - 1.0)
            cutAt = t
        }
        wasCut = coreCut
        if (!coreCut && seen.isNotEmpty()) {
            val (now, ahead) = trend(t)
            if (t - cutAt > FORGET_S) ceiling = minOf(hi, ceiling + dt / 90.0)
            val cool = now < s.holdAt - COOL_C
            val most = if (cool) 0.5 else 0.1
            var step = (GAIN * (s.holdAt - ahead)).coerceIn(-0.6, most)
            if (cool && ahead < s.holdAt) step = most
            if (guide != null && now > s.holdAt - NEAR_C && fps > guide) {
                if (step > 0) step *= GUIDE_CLIMB
                step -= minOf(fps - guide, 6.0) * GUIDE_PULL
            }
            fps += step * dt
            // A game that can't reach the limit makes it meaningless: keep it near what it does, so it bites at once.
            if (realFps > 0f && realFps < fps - 3.0) fps = maxOf(realFps + 3.0, fps - 0.5 * dt)
        }
        fps = minOf(fps, ceiling, hi).coerceAtLeast(lo)
        return (fps + 0.5).toInt()
    }

    /** The scale moved by [by] °C (another sensor, [CutPoint]): the readings so far move along, or it would look like a jump. */
    fun shift(by: Double) = seen.forEach { it[1] += by }

    /** Board now and in [AHEAD_S] seconds, from a straight line through the last [WINDOW_S] seconds. */
    private fun trend(t: Double): Pair<Double, Double> {
        val n = seen.size
        val mt = seen.sumOf { it[0] } / n
        val mc = seen.sumOf { it[1] } / n
        val spread = seen.sumOf { (it[0] - mt) * (it[0] - mt) }
        val slope = if (n < 4 || spread <= 0.0) 0.0 else seen.sumOf { (it[0] - mt) * (it[1] - mc) } / spread
        val now = mc + slope * (t - mt)
        return now to now + slope * AHEAD_S
    }

    companion object {
        const val WINDOW_S = 20.0
        const val AHEAD_S = 30.0
        const val FORGET_S = 150.0
        const val COOL_C = 4.0
        const val NEAR_C = 3.0
        const val GUIDE_CLIMB = 0.3
        const val GUIDE_PULL = 0.03     // FPS per second for each FPS above it
        const val GAIN = 0.035          // FPS per second and °C
    }
}
