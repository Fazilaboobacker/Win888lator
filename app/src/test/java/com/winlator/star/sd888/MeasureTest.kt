package com.winlator.star.sd888

import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasureTest {
    @Test fun frameTimes() {
        val h = FrameHist()
        assertEquals(0.0, h.low(), 0.0); assertEquals(0.0, h.percentile(0.5), 0.0)
        repeat(990) { h.add(33.3) }; repeat(10) { h.add(100.0) }
        assertEquals(1000, h.frames)
        assertEquals(33.3, h.percentile(0.5), 0.2); assertEquals(33.3, h.percentile(0.99), 0.2)
        assertEquals(10.0, h.low(), 0.05)               // the slowest 1% took 100 ms each
        assertEquals(29.4, h.averageFps, 0.1)
        assertEquals(10, h.hitches())
        val two = FrameHist().apply { add(h); add(h); add(9000.0) }
        assertEquals(2001, two.frames); assertEquals(9000.0, two.maxMs, 0.0)
        two.clear(); assertEquals(0, two.frames)
    }

    @Test fun framesFromTheGame() {
        FrameTimes.reset()
        var t = 1L
        repeat(61) { FrameTimes.frame(t); t += 16_666_667 }
        t += 5_000_000_000                              // a pause is not a slow frame
        FrameTimes.frame(t)
        val h = FrameTimes.take()
        assertEquals(60, h.frames); assertEquals(60.0, h.averageFps, 0.1)
        assertEquals(0, FrameTimes.take().frames)
        FrameTimes.reset()
    }

    /** The comparison on a made-up phone that warms up and changes its power by itself. */
    private fun compare(gain: Double, seed: Long): AbTest {
        val r = Random(seed); val a = AbTest(AbOption.SMART_CORES, 180.0); var t = 0.0; var switches = 0
        while (!a.done && t < 5000) {
            val drift = 1 + t / 1440 * 0.15             // 15% more power by the end: more than what is looked for
            val h = FrameHist().apply { repeat(48) { add(41.0 + r.nextGaussian()) } }
            val on = if (a.on) 1 + gain else 1.0
            if (a.sample(2.0, h, 24.0 + r.nextGaussian() * 0.3, 48.0, 5.4 * drift / on * (1 + r.nextGaussian() * 0.06), false, false)) switches++
            t += 2
        }
        assertTrue(a.done); assertEquals(1440.0, t, 2.0)
        assertEquals(6, switches)                       // ABBABAAB: five changes and the end
        return a
    }

    @Test fun findsARealDifferenceOnly() {
        val better = (1L..40L).count { compare(0.06, it).result()!!.first().let { l -> l.clear && l.better } }
        val nothing = (1L..40L).count { compare(0.0, it).result()!!.first().clear }
        println("A/B, 24 min, power drifting by 15%%: a gain of 6%% found in %d of 40 runs, no gain called one in %d of 40".format(better, nothing))
        assertTrue(better >= 34); assertTrue(nothing <= 6)
        val r = compare(0.06, 3)
        assertTrue(r.report(), r.report().contains("frames per joule") && r.report().lines().size > 15)
        assertTrue(r.verdict(), r.verdict().startsWith("Smart cores on: 6% more"))
    }

    @Test fun pausesDoNotCount() {
        val a = AbTest(AbOption.GPU_SAVER, 180.0)
        assertFalse(a.on); assertNull(a.result()); assertEquals("Not enough data yet.", a.verdict())
        repeat(1000) {
            a.sample(2.0, FrameHist(), 0.0, 0.0, 5.0, false, false)     // no frames
            a.sample(2.0, FrameHist(), 24.0, 24.0, 5.0, false, true)    // on the charger
            a.sample(400.0, FrameHist(), 24.0, 24.0, 5.0, false, false) // back from the background
        }
        assertEquals(24.0, a.minutesLeft, 1e-9)
    }

    /** The board of [HeatHoldTest]'s model at a steady scene. */
    @Test fun findsTheHeatBudget() {
        for ((real, cooling) in listOf(5.8 to 0.84, 5.3 to 1.0, 4.7 to 1.28)) {
            val b = HeatBudget(HeatLimit.HOLD_AT_DEFAULT); val r = Random(5)
            // Two masses as in HeatHoldTest; the power goes up and down around the budget, as a limit that moves does.
            var board = 50.0; var body = 40.0; var watts = 6.0
            for (t in 0 until 1500) {
                if (t % 90 == 0) watts = real + (if (board > 52.3) -1 else 1) * (0.3 + r.nextDouble())
                board += (watts - (board - body) / 2.7) / 25
                body += ((board - body) / 2.7 - (body - 25) / (2.45 * cooling)) / 160
                if (t % 2 == 0) b.add(t.toDouble(), Math.round((board + r.nextGaussian() * 0.03) * 10) / 10.0, watts + r.nextGaussian() * 0.4, false)
            }
            val steady = (52.3 - 25) / (2.7 + 2.45 * cooling)
            val got = b.watts()!!
            println("heat budget: model %.1f W, found %.1f W".format(steady, got))
            assertEquals(steady, got, 0.45)
        }
        val b = HeatBudget(52.3)
        for (t in 0 until 600 step 2) b.add(t.toDouble(), 35.0, 6.0, false)
        assertNull(b.watts())                           // a cold phone says nothing about that
        assertNotNull(b.slope)
        b.add(602.0, 52.0, 5.0, true); assertNull(b.slope)
    }

    @Test fun whatAGameCosts() {
        val c = FpsCost(); val r = Random(2)
        assertNull(c.fpsFor(5.0))
        repeat(200) { for (f in listOf(18, 20, 22, 24, 26)) c.add(f + r.nextDouble() * 0.4, 2.7 + 0.12 * f + r.nextGaussian() * 0.5) }
        assertEquals((5.2 - 2.7) / 0.12, c.fpsFor(5.2)!!, 0.8)
        assertEquals(28.0, c.fpsFor(9.0)!!, 0.0)        // never far beyond what was seen
        val again = FpsCost(c.store())
        assertEquals(c.fpsFor(5.2)!!, again.fpsFor(5.2)!!, 0.1)
        assertNull(FpsCost("x;20:a:3;:;5").fpsFor(5.0))
        val flat = FpsCost(); repeat(50) { for (f in 15..25) flat.add(f.toDouble(), 5.0) }
        assertNull(flat.fpsFor(5.0))
    }

    private fun GpuSaver.run(from: Double, seconds: Int, mhz: Int?, busy: Int?, fps: Float, limit: Int = 24): Double {
        var t = from
        while (t < from + seconds) { step(t, mhz, busy, fps, limit); t += 2 }
        return t
    }

    @Test fun gpuSaver() {
        val s = GpuSaver(315)
        var t = s.run(0.0, 12, 540, 35, 24f)            // 189 MHz of work: fits
        assertEquals(GpuSaver.State.HOLDING, s.state)
        t = s.run(t, 60, 315, 62, 24f)
        assertEquals(GpuSaver.State.HOLDING, s.state)
        t = s.run(t, 4, 315, 80, 20f)                   // misses the limit: lets go
        assertEquals(GpuSaver.State.WATCHING, s.state)
        t = s.run(t, 50, 540, 35, 24f)
        assertEquals(GpuSaver.State.WATCHING, s.state)  // waits a minute first
        while (s.state != GpuSaver.State.HOLDING && t < 400) t = s.run(t, 2, 540, 35, 24f)
        assertEquals(GpuSaver.State.HOLDING, s.state)
        t = s.run(t, 8, 315, 98, 24f)                   // full
        assertEquals(GpuSaver.State.WATCHING, s.state)
        t = s.run(t, 90, 540, 35, 24f)
        assertEquals(GpuSaver.State.WATCHING, s.state)  // twice as long the second time
    }

    @Test fun gpuSaverKeepsOut() {
        fun after(mhz: Int?, busy: Int?, fps: Float, limit: Int = 24) = GpuSaver(315).apply { run(0.0, 60, mhz, busy, fps, limit) }.state
        assertEquals(GpuSaver.State.WATCHING, after(738, 60, 24f))      // needs more than the lowest clock has
        assertEquals(GpuSaver.State.WATCHING, after(540, 35, 24f, 0))   // no limit: the GPU may be needed any time
        assertEquals(GpuSaver.State.WATCHING, after(540, 35, 18f))      // already late
        assertEquals(GpuSaver.State.LOW, after(315, 40, 24f))           // nothing to gain
        assertEquals(GpuSaver.State.BLIND, after(null, 40, 24f))
        assertEquals(GpuSaver.State.REFUSED, after(540, 35, 24f))       // held, but the clock does not follow: never again
    }

    @Test fun profiles() {
        val own = Sd888Settings(wfgStop = 12, wfgStart = 15, logAlways = true, turnSeconds = 8)
        for (p in Profile.entries) {
            val s = p.apply(own)
            assertEquals(s, p.apply(s)); assertEquals(s, s.checked())
            assertEquals(own.wfgStop to own.turnSeconds, s.wfgStop to s.turnSeconds); assertTrue(s.logAlways)
            if (p != Profile.CUSTOM) assertTrue(s.heat.hold && s.smartCores && s.coreTurns)
        }
        assertEquals(own, Profile.CUSTOM.apply(own))
        val cpu = Profile.CPU.apply(own)
        assertEquals(Profile.CUSTOM, cpu.copy(gpuSaver = false).checked().profile)  // changed by hand
        assertEquals(Profile.CPU, cpu.copy(logAlways = false).checked().profile)
        val auto = Profile.AUTO.apply(own)
        assertEquals(cpu.copy(profile = Profile.AUTO), auto.profile.inForce(auto, Shortage.Kind.CPU))
        assertEquals(auto, auto.profile.inForce(auto, Shortage.Kind.UNKNOWN))
        assertEquals(cpu, cpu.profile.inForce(cpu, Shortage.Kind.GPU))              // only Auto changes over
        assertFalse(AbOption.entries.any { it.apply(own, true) == it.apply(own, false) })
    }

    @Test fun whatIsShort() {
        fun after(fps: Float, gpu: Int?, cpu: Boolean) = Shortages().apply { for (t in 0..130 step 2) look(t.toDouble(), fps, 30, gpu, cpu) }.kind
        assertEquals(Shortage.Kind.NOTHING, after(30f, 99, true))
        assertEquals(Shortage.Kind.GPU, after(22f, 97, true))
        assertEquals(Shortage.Kind.CPU, after(17f, 60, true))
        assertEquals(Shortage.Kind.CPU, after(17f, null, true))
        assertEquals(Shortage.Kind.UNKNOWN, after(17f, 60, false))
        assertEquals(Shortage.Kind.UNKNOWN, after(0f, 99, true))        // no frames, nothing to say
    }
}
