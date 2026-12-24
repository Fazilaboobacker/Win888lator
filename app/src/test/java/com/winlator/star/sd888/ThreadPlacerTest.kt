package com.winlator.star.sd888

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadPlacerTest {
    /** Threads with a steady load on a fast core, three times that on a small one, fed as the kernel's counters. */
    private class Game(val p: ThreadPlacer) {
        val run = HashMap<Int, Double>(); val wait = HashMap<Int, Double>(); var t = 0.0
        fun look(fastCores: Int, vararg load: Triple<Int, Double, Double>, dt: Double = 2.0) {
            t += dt
            for ((id, l, w) in load) { run.merge(id, minOf(l * (if (p.isSmall(id)) 3 else 1), 100.0) * dt * 1e7, Double::plus); wait.merge(id, w * dt * 1e7, Double::plus) }
            p.step(t, load.flatMap { (id, _, _) -> listOf(id.toLong(), run[id]!!.toLong(), wait[id]!!.toLong()) }.toLongArray(), fastCores)
        }
    }
    private val heavy = arrayOf(Triple(1, 85.0, 14.0), Triple(2, 60.0, 30.0))
    private fun light(n: Int, load: Double = 6.0, wait: Double = 5.0) = Array(n) { Triple(10 + it, load, wait) }

    @Test fun lightThreadsLeaveWhenHeavyOnesWait() {
        val g = Game(ThreadPlacer(4))
        g.look(2, *heavy, *light(8, wait = 2.0)); g.look(2, *heavy, *light(8, wait = 2.0))
        assertTrue(g.p.short)
        assertTrue(g.p.onSmall in 3..8)
        assertFalse(g.p.isSmall(1) || g.p.isSmall(2))
        repeat(5) { g.look(2, *heavy, *light(8, wait = 2.0)) }
        assertEquals(8, g.p.onSmall)
    }

    @Test fun nothingMovesWhileThereIsRoom() {
        val g = Game(ThreadPlacer(4))
        repeat(20) { g.look(4, Triple(1, 85.0, 1.0), Triple(2, 60.0, 1.0), *light(8, wait = 0.5)) }
        assertFalse(g.p.short); assertEquals(0, g.p.onSmall)
    }

    @Test fun theyComeBackWithTheCores() {
        val g = Game(ThreadPlacer(4))
        repeat(6) { g.look(2, *heavy, *light(8)) }
        val moved = g.p.onSmall
        repeat(9) { g.look(4, Triple(1, 85.0, 1.0), Triple(2, 60.0, 1.0), *light(8, 5.0, 0.0)) }
        assertEquals(moved, g.p.onSmall)                // not at once: the core may go again
        repeat(4) { g.look(4, Triple(1, 85.0, 1.0), Triple(2, 60.0, 1.0), *light(8, 5.0, 0.0)) }
        assertEquals(0, g.p.onSmall)
    }

    @Test fun tooHeavyForASmallCore() {
        val g = Game(ThreadPlacer(4))
        repeat(3) { g.look(2, *heavy, *light(3)) }
        assertTrue(g.p.isSmall(10))
        repeat(3) { g.look(2, *heavy, Triple(10, 25.0, 0.0), *light(3).drop(1).toTypedArray()) }
        assertFalse(g.p.isSmall(10))
        repeat(20) { g.look(2, *heavy, *light(3)) }
        assertFalse(g.p.isSmall(10))                    // stays for a minute
        assertTrue(g.p.isSmall(11))
        repeat(20) { g.look(2, *heavy, *light(3)) }
        assertTrue(g.p.isSmall(10))
    }

    @Test fun smallCoresAreNotOverfilled() {
        val g = Game(ThreadPlacer(1))
        repeat(20) { g.look(2, *heavy, *light(30, 10.0)) }
        assertTrue("${g.p.onSmall}", g.p.onSmall <= 1)  // one small core, half full, at a third of the speed
    }

    @Test fun aPauseIsNotALoad() {
        val g = Game(ThreadPlacer(4))
        repeat(3) { g.look(2, *heavy, *light(4)) }
        val before = g.p.onSmall
        g.look(2, *heavy, *light(4), dt = 300.0)
        assertEquals(before, g.p.onSmall)
        // Threads that end are forgotten, new ones start on the fast cores; no wait times (-1) works too.
        g.t += 2; g.p.step(g.t, longArrayOf(1, 0, -1, 99, 5, -1), 2)
        assertEquals(0, g.p.onSmall); assertFalse(g.p.isSmall(99))
    }

    /**
     * A model of a frame, not a measurement: a game thread and a render thread that wait for each other, and small threads
     * that wake up all the time. Cores are shared fairly in slices of 1 ms, as Linux does. Two fast cores are left.
     */
    private fun modelFps(place: (tid: Int) -> Boolean): Double {
        val need = doubleArrayOf(28.0, 22.0)            // ms on a fast core for each frame
        var stage = 0; var left = need[0]; var frames = 0
        val r = java.util.Random(7)
        val small = 10                                  // 6% each, bursts of 3 ms every 50 ms
        val work = DoubleArray(small); val vrt = DoubleArray(small + 1)
        val steps = 20_000
        for (ms in 0 until steps) {
            for (i in 0 until small) if (r.nextInt(50) == 0) { if (work[i] <= 0) vrt[i + 1] = maxOf(vrt[i + 1], vrt.min()); work[i] += 3.0 }
            // Fast cores: the thread whose turn it is and the small ones that are there, least served first.
            val ready = (listOf(0) + (1..small).filter { work[it - 1] > 0 && !place(it) }).sortedBy { vrt[it] }.take(2)
            for (k in ready) {
                vrt[k] += 1.0
                if (k == 0) { left -= 1; if (left <= 0) { stage = 1 - stage; left = need[stage]; if (stage == 0) frames++ } } else work[k - 1] -= 1.0
            }
            (1..small).filter { work[it - 1] > 0 && place(it) }.take(4).forEach { work[it - 1] -= 1 / 3.0 }
        }
        return frames * 1000.0 / steps
    }

    @Test fun theModelAgrees() {
        val all = modelFps { false }
        val moved = modelFps { true }
        println("model, two fast cores: %.1f fps with every thread on them, %.1f with the light ones moved".format(all, moved))
        assertTrue(moved >= all)
    }
}
