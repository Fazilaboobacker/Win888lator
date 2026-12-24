package com.winlator.star.sd888

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CutPointTest {
    // The file format of Qualcomm's thermal engine, with made-up steps.
    private val text = """
        # comment
        [board_a_0.DEFAULT]
        algo_type monitor
        sensor board_a
        sampling 1000
        thresholds 47000 50000 51100
        thresholds_clr 46000 49000 50500
        actions cpu-isolate6+cpu-isolate7+gpu cpu-isolate6+cpu-isolate7+gpu cpu-isolate6+cpu-isolate7+gpu
        action_info 0+0+840000000 0+1+738000000 1+1+608000000

        [board_a_1.DEFAULT]
        sensor board_a
        thresholds 52200
        actions cpu-isolate5+cpu-isolate6+cpu-isolate7+gpu
        action_info 1+1+1+315000000

        [board_b_0.GAME]
        sensor board_b
        thresholds -100000 46500 47500
        actions cpu-isolate6+cpu-isolate7 cpu-isolate6+cpu-isolate7 cpu-isolate6+cpu-isolate7
        action_info 0+0 0+1 1+1
        disable

        [modem]
        sensor board_b
        thresholds 47000
        actions modem_pa
        action_info 1
    """.trimIndent()
    private val fast = listOf(7, 6, 5, 4)
    private val rules = ThermalRules.parse(text)
    private val names = listOf("xo-therm-step", "board-a-step", "board-b-usr")
    private fun at(xo: Double, a: Double, b: Double) = mapOf(names[0] to xo, names[1] to a, names[2] to b)
    private val hot = setOf(6, 7)

    @Test fun readsTheRules() {
        assertEquals(listOf("DEFAULT", "GAME"), rules.sets.map { it.name })
        assertEquals(mapOf(5 to 52.2, 6 to 51.1, 7 to 50.0), rules.sets[0].cuts.toSortedMap().toMap())
        assertEquals(listOf(true, false), rules.sets.map { it.onAtBoot })
        assertEquals(51.1, rules.sets[0].firstCut(listOf(6, 5, 4))!!, 0.0)
        assertEquals(315, rules.lowestGpuMhz)
        assertTrue(ThermalRules.parse("nonsense\n[x\nsensor").sets.isEmpty())
        assertNull(ThermalRules.read(listOf(File("/nope/thermal-engine.conf"))))
        // The real file of the phone, when it is given: SD888_THERMAL_CONF=<path>.
        System.getenv("SD888_THERMAL_CONF")?.let { path ->
            val real = ThermalRules.read(listOf(File(path)))!!
            real.sets.forEach { println("${it.name} ${it.sensor} at boot ${it.onAtBoot}: CPU6 group from ${it.firstCut(listOf(6, 5, 4))}, X1 from ${it.cuts[7]}") }
            println("lowest GPU clock ${real.lowestGpuMhz}")
        }
    }

    @Test fun usesThePhonesRules() {
        val c = CutPoint(rules, names, names[0], fast)
        assertEquals(CutPoint.Point(names[1], 51.1, CutPoint.Source.RULES, "DEFAULT"), c.now)
        assertEquals(52.8, c.scaled(at(54.0, 51.1, 40.0))!!, 1e-9)      // the cut is always at the same place
        assertEquals(50.7, c.scaled(at(52.0, 49.0, 40.0))!!, 1e-9)
        assertNull(c.scaled(mapOf(names[0] to 50.0)))
    }

    @Test fun findsTheSetInUse() {
        val c = CutPoint(rules, names, names[0], fast)
        c.look(0.0, at(50.0, 47.0, 46.6), emptySet())
        assertNull(c.look(2.0, at(50.4, 47.4, 47.1), setOf(7)))         // the fastest core alone says nothing
        val note = c.look(4.0, at(50.6, 47.6, 47.6), hot)
        assertNotNull(note)
        assertEquals(CutPoint.Point(names[2], 47.5, CutPoint.Source.RULES, "GAME"), c.now)
        assertNull(c.look(6.0, at(50.6, 47.6, 47.6), hot))
        // The next session starts with it.
        val next = CutPoint(rules, names, names[0], fast, CutPoint.restore(CutPoint.store(c.seen)))
        assertEquals(c.now, next.now)
    }

    @Test fun theCurrentLimitIsNotAHeatCut() {
        val c = CutPoint(rules, names, names[0], fast)
        c.look(0.0, at(45.0, 43.0, 41.0), emptySet())
        assertNull(c.look(2.0, at(45.0, 43.0, 41.0), setOf(4, 5)))      // two at once
        c.look(4.0, at(45.0, 43.0, 41.0), emptySet())
        assertNull(c.look(6.0, at(45.0, 43.0, 41.0), hot))
        assertTrue(c.seen.isEmpty())
    }

    @Test fun dropsARuleThatIsNotUsed() {
        val c = CutPoint(rules, names, names[0], fast)
        var t = 0.0
        var note: String? = null
        while (t < 60 && note == null) { note = c.look(t, at(54.0, 52.3, 45.0), setOf(7)); t += 2 }
        assertTrue("$t", t in 30.0..36.0)
        assertEquals(CutPoint.Source.USUAL, c.now.source)
        assertEquals(51.0, c.scaled(at(51.0, 0.0, 0.0))!!, 1e-9)
    }

    @Test fun learnsWithoutRules() {
        val c = CutPoint(null, names, names[0], fast)
        assertEquals(CutPoint.Point(names[0], 52.8, CutPoint.Source.USUAL), c.now)
        for ((i, xo) in listOf(52.9, 54.6, 53.7).withIndex()) {
            c.look(i * 100.0, at(xo - 0.5, 50.7, 47.0), setOf(7))
            c.look(i * 100.0 + 2, at(xo, 51.0 + i * 0.1, 47.0 + i), hot)
        }
        assertEquals(CutPoint.Point(names[1], 51.0, CutPoint.Source.SEEN), c.now)   // reads most alike at every cut
        val again = CutPoint(null, names, names[0], fast, CutPoint.restore(CutPoint.store(c.seen)))
        assertEquals(c.now, again.now)
        assertEquals(CutPoint.Source.USUAL, CutPoint(null, names.take(1), names[0], fast, CutPoint.restore("junk;a=;=;b=x")).now.source)
        assertNull(CutPoint(null, emptyList(), null, emptyList()).scaled(emptyMap()))
    }

    @Test fun sensorNames() {
        assertTrue(CutPoint.same("assign3_therm", "assign3-therm-step"))
        assertTrue(CutPoint.same("xo_therm", "xo-therm-usr"))
        assertTrue(!CutPoint.same("assign1_therm", "assign3_therm"))
    }
}
