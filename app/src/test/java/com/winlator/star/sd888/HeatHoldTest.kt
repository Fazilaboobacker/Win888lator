package com.winlator.star.sd888

import java.util.Random
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeatHoldTest {
    private val s = HeatLimit.Settings(enabled = true, hold = true)

    @Test fun coolBoardGetsTheHighest() {
        val h = HeatHold()
        for (i in 0..60) assertEquals(30, h.update(i * 2.0, 40.0 + i * 0.02, false, 30f, s))
    }

    @Test fun sensorLostKeepsTheLimit() {
        val h = HeatHold()
        assertEquals(30, h.update(0.0, null, false, 0f, s))
        var fps = 30
        for (i in 1..60) fps = h.update(i * 2.0, 53.0, false, 25f, s)
        assertTrue(fps < 30)
        assertEquals(fps, h.update(122.0, null, false, 25f, s))
    }

    @Test fun aCutLowersTheLimitAndItComesBackGently() {
        val h = HeatHold()
        for (i in 0..30) h.update(i * 2.0, 52.0, false, 24f, s)
        val before = h.update(62.0, 52.3, false, 24f, s)
        val at = h.update(64.0, 53.4, true, 24f, s)
        assertTrue("$before -> $at", at <= before - 2)
        for (i in 0..20) assertEquals(at, h.update(66.0 + i * 2, 52.5, true, 15f, s))     // no climbing while it is off
        var t = 108.0
        for (i in 0..20) { assertTrue(h.update(t, 51.0, false, 20f, s) < before); t += 2.0 }
    }

    @Test fun staysWithinItsRange() {
        val h = HeatHold()
        val r = Random(1)
        for (i in 0..5000) {
            val fps = h.update(i * 2.0, 40 + r.nextDouble() * 16, r.nextInt(9) == 0, r.nextInt(35).toFloat(), s)
            assertTrue(fps in s.holdMin..s.holdMax)
        }
        // A lowest above the highest: the lowest wins.
        assertEquals(24, HeatHold().update(0.0, 40.0, false, 0f, s.copy(holdMin = 24, holdMax = 20)))
    }

    /** One hour on a model of the phone: board and body as two masses, Sony's cut points, power by FPS, a changing scene. */
    private class Hour(val fps: Double, val cuts: Int, val coreOff: Double)

    private fun play(cooling: Double, seed: Long, limit: (t: Double, board: Double, cut: Boolean, real: Float) -> Int): Hour {
        val r = Random(seed)
        var board = 38.0; var body = 34.0; var x1 = true; var cpu6 = true; var offAt = 53.3; var onAt = 51.9
        var fps = 30; var real = 30.0; var sum = 0.0; var n = 0; var cuts = 0; var off = 0
        val p = DoubleArray(3) { r.nextDouble() * 6.28 }
        for (t in 0 until 3600) {
            val load = 1 + 0.12 * (sin(t / 97.0 + p[0]) + 0.6 * sin(t / 41.0 + p[1]) + 0.5 * sin(t / 13.0 + p[2])) / 1.3
            if (t % 2 == 0) fps = limit(t.toDouble(), Math.round((board + r.nextGaussian() * 0.03) * 10) / 10.0, !cpu6, real.toFloat())
            val prime = x1 && board < 51.5
            real = minOf(fps.toDouble(), (if (cpu6) 29.0 else 15.9) / load.pow(0.8) + r.nextGaussian() * 0.4)
            val watts = 2.5 + 0.14 * load * real + (if (prime) 0.6 else 0.0) - (if (cpu6) 0.0 else 0.2)
            board += (watts - (board - body) / 2.7) / 25
            body += ((board - body) / 2.7 - (body - 25) / (2.45 * cooling)) / 160
            if (board >= 52.4) x1 = false else if (board <= 50.5) x1 = true
            if (cpu6 && board >= offAt) { cpu6 = false; cuts++; onAt = (51.9 + r.nextGaussian() * 0.35).coerceIn(50.8, 52.6) }
            else if (!cpu6 && board <= onAt) { cpu6 = true; offAt = (53.4 + r.nextGaussian() * 0.35).coerceIn(52.8, 54.4) }
            if (t >= 600) { sum += real; n++; if (!cpu6) off++ }
        }
        return Hour(sum / n, cuts, off.toDouble() / n)
    }

    private fun steps(): (Double, Double, Boolean, Float) -> Int {
        val g = HeatLimit.Governor()
        val c = HeatLimit.Settings(enabled = true, coolFps = 30, warmFps = 25, hotFps = 20)
        return { t, b, _, _ -> HeatLimit.fpsFor(c, g.update(t, b, c)) }
    }

    private fun hold(): (Double, Double, Boolean, Float) -> Int {
        val h = HeatHold()
        return { t, b, cut, real -> h.update(t, b, cut, real, s) }
    }

    @Test fun beatsTheStepsOnTheModel() {
        fun many(cooling: Double, make: () -> (Double, Double, Boolean, Float) -> Int) = (1L..8L).map { play(cooling, it, make()) }
        fun List<Hour>.fps() = map { it.fps }.average()
        fun List<Hour>.off() = map { it.coreOff }.average()
        fun List<Hour>.cuts() = map { it.cuts }.average()
        for ((name, cooling) in listOf("5.8 W day" to 0.84, "5.3 W day" to 1.0, "4.7 W day" to 1.28)) {
            val a = many(cooling, ::steps); val b = many(cooling, ::hold)
            println("%s: steps %.1f fps, CPU6 off %.0f%%, %.0f cuts/h | hold %.1f fps, CPU6 off %.0f%%, %.0f cuts/h".format(
                name, a.fps(), a.off() * 100, a.cuts(), b.fps(), b.off() * 100, b.cuts()))
            assertTrue(b.off() < 0.15 && b.off() <= a.off() + 0.03 && b.cuts() < 6)
            if (cooling < 0.9) assertTrue(b.fps() > a.fps() + 2)
            else assertTrue(b.fps() > a.fps() - max(0.5, 0.06 * a.fps()))
        }
    }

    @Test fun measuresTheScreen() {
        val p = 16_683_333L     // 59.94 Hz, with refreshes missed now and then
        var t = 5_000_000_000L
        val times = LongArray(VsyncMeter.FRAMES) { i -> t.also { t += p * (if (i % 7 == 3) 2 else if (i == 20) 5 else 1) + (i % 3 - 1) * 20_000 } }
        assertEquals(59.94, VsyncMeter.rate(times)!!.toDouble(), 0.02)
        assertEquals(null, VsyncMeter.rate(LongArray(10) { 7L }))
    }
}
