package com.winlator.star.sd888

/**
 * Smart cores: which of the game's threads may give up the fast cores when there are too few of them.
 *
 * With two fast cores left (the phone takes the X1 and CPU6 away when it is hot) the game's many small threads take turns
 * with the few that decide the frame rate. Giving the whole game all eight cores did not help on the Xperia 1 III: heavy
 * threads then land on small cores too, at more power. So only light threads move, only while the heavy ones have to wait,
 * and a thread that turns out to be too heavy for a small core comes straight back.
 *
 * Pure logic, fed by [ThreadControl.read] every [Sd888Session.TICK_MS].
 */
internal class ThreadPlacer(private val smallCores: Int) {
    private class Seen(var run: Long, var wait: Long) {
        var load = 0.0              // per cent of a core, smoothed
        var waiting = 0.0           // per cent of the time it was ready but had no core
        var measured = false
        var small = false
        var stayUntil = Double.NEGATIVE_INFINITY
    }

    private val threads = HashMap<Int, Seen>()
    private var last = Double.NaN
    private var easySince = Double.NaN

    /** CPU the threads on the fast cores use together, in per cent of one core. */
    var fastLoad = 0.0
        private set
    /** How long the busiest threads wait for a core, in per cent of the time. */
    var heavyWait = 0.0
        private set
    /** The busiest thread's load. */
    var topLoad = 0.0
        private set
    /** The fast cores are not enough for the game right now. */
    var short = false
        private set
    val onSmall: Int get() = threads.values.count { it.small }

    fun isSmall(tid: Int): Boolean = threads[tid]?.small == true

    /** [raw]: id, ns it ran, ns it waited (-1 = not known) for every thread. [fastCores]: how many the game has now. */
    fun step(t: Double, raw: LongArray, fastCores: Int) {
        val dt = t - last
        last = t
        val fresh = !(dt in 0.5..10.0)          // first look, or back from a pause: only a new starting point
        val alive = HashSet<Int>()
        for (i in 0 until raw.size / 3) {
            val tid = raw[i * 3].toInt()
            val run = raw[i * 3 + 1]
            val wait = raw[i * 3 + 2]
            alive += tid
            val s = threads[tid]
            if (s == null) {
                threads[tid] = Seen(run, wait)
                continue
            }
            if (!fresh && run >= s.run) {
                val load = (run - s.run) / dt / 1e7
                val waiting = if (wait < 0 || s.wait < 0) 0.0 else (wait - s.wait).coerceAtLeast(0) / dt / 1e7
                if (s.measured) {
                    s.load += (load - s.load) * SMOOTH
                    s.waiting += (waiting - s.waiting) * SMOOTH
                } else {
                    s.load = load
                    s.waiting = waiting
                    s.measured = true
                }
            }
            s.run = run
            s.wait = wait
        }
        threads.keys.retainAll(alive)
        if (fresh) return

        // Too heavy for a small core, or waiting there as well: back, and not again for a while.
        for (s in threads.values) if (s.small && (s.load >= TOO_HEAVY || s.waiting >= TOO_LONG)) {
            s.small = false
            s.load /= SMALL_SLOWER
            s.stayUntil = t + STAY_S
        }

        val fast = threads.values.filter { !it.small }.sortedByDescending { it.load }
        val room = fastCores.coerceAtLeast(1) * 100.0
        val heavy = fast.take(fastCores.coerceAtLeast(1)).filter { it.load >= HEAVY }
        fastLoad = fast.sumOf { it.load }
        topLoad = fast.firstOrNull()?.load ?: 0.0
        heavyWait = heavy.maxOfOrNull { it.waiting } ?: 0.0
        short = heavy.isNotEmpty() && (fastLoad >= room * FULL || heavyWait >= WAIT)

        val used = threads.values.filter { it.small }.sumOf { it.load }
        if (short) {
            easySince = Double.NaN
            var space = smallCores * 100.0 * SMALL_FILL - used
            var move = MOVE_PER_LOOK
            for (s in fast.drop(heavy.size)) {
                if (s.load > LIGHT || s.load < WORTH_IT || t < s.stayUntil) continue
                val there = s.load * SMALL_SLOWER
                if (s.load > move || there > space) continue
                s.small = true
                move -= s.load
                space -= there
                s.load = there          // what to expect on the slower core, until it is measured
            }
        } else if (fastLoad + used / SMALL_SLOWER < room * EASY) {
            if (easySince.isNaN()) easySince = t
            if (t - easySince >= EASY_S) threads.values.filter { it.small }.forEach {
                it.small = false
                it.load /= SMALL_SLOWER
            }
        } else easySince = Double.NaN
    }

    fun reset() {
        threads.clear()
        last = Double.NaN
        easySince = Double.NaN
        fastLoad = 0.0
        heavyWait = 0.0
        topLoad = 0.0
        short = false
    }

    companion object {
        const val SMOOTH = 0.5
        const val HEAVY = 25.0
        /** Only threads up to this share of a fast core move. A small core is about a third as fast. */
        const val LIGHT = 12.0
        const val WORTH_IT = 0.3
        const val SMALL_SLOWER = 3.0
        const val SMALL_FILL = 0.5
        const val FULL = 0.85
        const val WAIT = 8.0
        const val EASY = 0.6
        const val EASY_S = 20.0
        const val MOVE_PER_LOOK = 25.0
        const val TOO_HEAVY = 45.0
        const val TOO_LONG = 12.0
        const val STAY_S = 60.0
    }
}
