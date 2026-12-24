package com.winlator.star.sd888

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Sd888LogicTest {
    // Snapdragon 888: four A55, three A78, one X1 (MHz).
    private val sd888 = CoreTurns.cores(intArrayOf(1804, 1804, 1804, 1804, 2419, 2419, 2419, 2841)) { it >= 4 }

    @Test fun coresOfTheSd888() {
        assertEquals(listOf(7, 6, 5, 4), sd888.fast)
        assertEquals(7, sd888.prime)
        assertEquals(listOf(0, 1, 2, 3), sd888.small)
        assertTrue(sd888.canTurn)
        assertFalse(CoreTurns.cores(intArrayOf(1000, 1000, 2000, 2000)) { it >= 2 }.canTurn)
    }

    @Test fun phasesFollowTheBoard() {
        val g = CoreTurns.Governor()
        fun at(t: Double, c: Double?) = g.update(t, c, 50.0, 51.5)
        assertEquals(CoreTurns.Phase.ALL, at(0.0, 49.9))
        assertEquals(CoreTurns.Phase.TURNS, at(2.0, 50.0))
        assertEquals(CoreTurns.Phase.TURNS, at(4.0, 49.5))       // not 1 degree below yet
        assertEquals(CoreTurns.Phase.PRIME_OUT, at(6.0, 51.5))   // up at once
        assertEquals(CoreTurns.Phase.PRIME_OUT, at(8.0, 50.0))   // down only after 20 s
        assertEquals(CoreTurns.Phase.PRIME_OUT, at(10.0, null))  // sensor lost: kept
        assertEquals(CoreTurns.Phase.TURNS, at(26.0, 50.0))
        assertEquals(CoreTurns.Phase.TURNS, at(30.0, 48.0))
        assertEquals(CoreTurns.Phase.ALL, at(46.0, 48.9))
        assertEquals(CoreTurns.Phase.PRIME_OUT, at(48.0, 53.0))  // straight to the last step
    }

    @Test fun fastCoresTakeTurns() {
        val r = CoreTurns.Rotation()
        fun at(t: Double, p: CoreTurns.Phase = CoreTurns.Phase.TURNS, off: Set<Int> = emptySet()) = r.resting(t, p, sd888, off, 10)
        assertNull(at(0.0, CoreTurns.Phase.ALL))
        assertEquals(listOf(7, 7, 6, 5, 4, 7), listOf(2.0, 8.0, 12.0, 22.0, 32.0, 42.0).map { at(it) })
        assertEquals(7, at(44.0, CoreTurns.Phase.PRIME_OUT))
        // The phone took a core itself: nobody else rests, the game needs what is left.
        assertNull(at(45.0, CoreTurns.Phase.PRIME_OUT, setOf(4, 5)))
        // Unless it is the fastest one, which stays out then: it must not come back into use by itself.
        assertEquals(7, at(46.0, CoreTurns.Phase.PRIME_OUT, setOf(6, 7)))
        assertNull(at(48.0, CoreTurns.Phase.TURNS, setOf(7)))
        assertEquals(7, at(60.0))                                // starts over with the fastest
    }

    @Test fun threeFastCoresAlwaysWork() {
        for (rest in listOf(null, 7, 6, 5, 4)) {
            val m = CoreTurns.gameMask(sd888, rest, 0)
            assertEquals(if (rest == null) 4 else 3, Integer.bitCount(m and 0xf0))
            assertEquals(0x0f, m and 0x0f)
        }
        assertEquals(0x3f, CoreTurns.gameMask(sd888, 7, 0x3f or 0x80))   // within the user's own cores
        assertEquals(0x80, CoreTurns.gameMask(sd888, 7, 0x80))           // never an empty choice
        assertEquals(0x0f, CoreTurns.mask(sd888.small))
    }

    @Test fun heatLimitLevels() {
        val g = HeatLimit.Governor()
        val s = HeatLimit.Settings(enabled = true)
        fun at(t: Double, c: Double?) = HeatLimit.fpsFor(s, g.update(t, c, s))
        assertEquals(0, at(0.0, 45.0))
        assertEquals(30, at(2.0, 50.5))
        assertEquals(25, at(4.0, 51.5))
        assertEquals(25, at(6.0, 50.0))
        assertEquals(30, at(24.0, 50.5))
        assertEquals(30, at(30.0, 49.0))
        assertEquals(0, at(45.0, 49.5))
        assertEquals(25, at(46.0, 52.0))
        assertEquals(0, at(400.0, 35.0))                         // cooled down in a pause: straight back
    }

    @Test fun heatLimitOnlyLowers() {
        assertEquals(30, HeatLimit.lower(30, 0))
        assertEquals(25, HeatLimit.lower(30, 25))
        assertEquals(30, HeatLimit.lower(30, 45))
        assertEquals(25, HeatLimit.lower(0, 25))
        assertEquals(0, HeatLimit.lower(0, 0))
    }

    @Test fun settingsStayUsable() {
        val s = Sd888Settings(wfgStop = 14, wfgStart = 14).checked()
        assertEquals(16, s.wfgStart)
        assertEquals(26, Sd888Settings(wfgStop = 99, wfgStart = 1).checked().wfgStart)
        val d = Sd888Settings()
        assertEquals(d, d.checked())
        assertFalse(d.coreTurns || d.heat.enabled || d.logAlways || d.smartCores || d.gpuSaver || d.logging)
        assertEquals(20 to 24, d.wfgStop to d.wfgStart)
        assertTrue(d.copy(coreTurns = true).logging)
        assertTrue(HeatLimit.START_OPTIONS.contains(d.heat.startAt) && HeatLimit.COOL_OPTIONS.contains(d.heat.coolFps))
    }

    @Test fun wfgKeepsRunningAtTheHeldMinimum() {
        val hold = HeatLimit.Settings(enabled = true, hold = true, holdMin = 16)
        val s = Sd888Settings(wfgStop = 20, wfgStart = 24, heat = hold)
        assertEquals(13 to 15, s.wfgStopInForce to s.wfgStartInForce)
        assertEquals(20 to 24, s.copy(heat = hold.copy(hold = false)).let { it.wfgStopInForce to it.wfgStartInForce })
        assertEquals(10 to 12, s.copy(wfgStop = 10, wfgStart = 12).let { it.wfgStopInForce to it.wfgStartInForce })
        assertEquals(HeatLimit.HOLD_AT_DEFAULT, Sd888Settings(heat = hold.copy(holdAt = 52.3)).checked().heat.holdAt, 0.0)
    }

    @Test fun sensorsFromFiles() {
        val root = createTempDirectory()
        fun zone(dir: String, vararg files: Pair<String, String>) =
            files.forEach { (n, v) -> File(root, "thermal/$dir").apply { mkdirs() }.resolve(n).writeText(v + "\n") }
        zone("thermal_zone3", "type" to "modem-skin", "temp" to "50000")
        zone("thermal_zone4", "type" to "quiet-therm", "temp" to "41000")
        zone("thermal_zone7", "type" to "xo-therm-step", "temp" to "30551")
        zone("cooling_device1", "type" to "cpu-isolate6", "cur_state" to "0")
        zone("cooling_device2", "type" to "cpu-isolate7", "cur_state" to "1")
        zone("cooling_device3", "type" to "gpu", "cur_state" to "4")
        val cpu = File(root, "cpu").apply { mkdirs() }
        File(cpu, "cpu4/cpufreq").mkdirs()
        File(cpu, "cpu4/cpufreq/scaling_max_freq").writeText("1881600\n")
        File(cpu, "online").writeText("0-3,5-7\n"); File(cpu, "present").writeText("0-7\n")
        val p = PhoneSensors(File(root, "thermal"), cpu)
        assertEquals("xo-therm-step", p.board?.first)
        assertEquals(30.551, p.boardC()!!, 1e-9)
        assertEquals(setOf(4, 7), p.coresOff())
        assertEquals(1881, p.clockLimitMhz(4)); assertNull(p.clockMhz(4)); assertNull(p.clockLimitMhz(0))
        val none = PhoneSensors(File(root, "nope"), File(root, "nope"))
        assertNull(none.board); assertNull(none.boardC()); assertNull(none.coresOff())
        root.deleteRecursively()
    }

    private fun createTempDirectory(): File = java.nio.file.Files.createTempDirectory("sd888").toFile()

    @Test fun findsTheGame() {
        assertEquals("ac4bfsp.exe", WineProcesses.exeName("D:\\Games\\Some Game - Part 4\\AC4BFSP.exe\u0000-x\u0000"))
        assertEquals("winedevice.exe", WineProcesses.exeName("C:\\windows\\system32\\winedevice.exe"))
        assertNull(WineProcesses.exeName("com.win888lator.app"))
        assertNull(WineProcesses.exeName(null))
        assertEquals(390380L, WineProcesses.cpuTicks("23216 (AC4 (x).exe) S 1 2 3 4 5 6 7 8 9 10 380000 10380 0 0 20 0 60"))
        val all = listOf(WineProcesses.Proc(1, "winedevice.exe", 9999), WineProcesses.Proc(2, "launcher.exe", 50),
            WineProcesses.Proc(3, "game.exe", 800), WineProcesses.Proc(4, "winhandler.exe", 5))
        assertEquals(3, WineProcesses.game(all)?.pid)
        assertEquals(listOf(1), WineProcesses.light(all).map { it.pid })
        assertNull(WineProcesses.game(all.filter { it.pid == 1 }))
    }

    @Test fun logLine() {
        val r = LogRow(12.04, 50.55, "TURNS", 7, setOf(6, 7), "0+1+2", 24.96f, 49.9f, "HOT", 25, 4.8f,
            1651, 1881, 443, 73, 38, false,
            Extras(52.25, mapOf("xo-therm-step" to 50.55, "assign3-therm-step" to 48.0), FrameHist().apply { repeat(9) { add(40.0) }; add(95.0) },
                212.4, 17.6, 9, 61, true, 5.234, null, "CPU"), "a \"b\", c")
        assertEquals("12.0,50.6,TURNS,7,6+7,0+1+2,25.0,49.9,HOT,25,4.80,1651,1881,443,73,38,0," +
            "52.3,xo-therm-step=50.6 assign3-therm-step=48.0,40.1,95.0,95.0,1,212,18,9,61,1,5.2,,CPU,\"a 'b', c\"", r.csv())
        assertEquals(LogRow.HEADER.split(',').size, r.copy(event = "").csv().split(',').size)
        assertTrue(r.copy(boardC = null, resting = null, phoneOff = null).csv().startsWith("12.0,,TURNS,,?,"))
    }
}
