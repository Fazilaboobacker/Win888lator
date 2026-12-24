package com.winlator.star.sd888

import kotlin.math.abs

/**
 * Which sensor the phone's heat protection follows, and at how many degrees it takes the first big core after the fastest
 * one. The rest of the options work on one scale where that cut is always [SCALE] °C, whatever the phone's real number is.
 *
 * Best source first:
 *  1. The phone's own rules ([ThermalRules]). When a cut comes where another of its rule sets has one, that set is taken.
 *  2. The cuts seen so far: the sensor that reads most alike at every cut, at the lowest it ever read there.
 *  3. The board sensor as it is, whose cuts on the Xperia 1 III come from 52.8 °C.
 */
internal class CutPoint(rules: ThermalRules?, readable: Collection<String>, private val board: String?, private val fast: List<Int>,
                        history: Map<String, List<Double>> = emptyMap()) {
    enum class Source(val label: String) { RULES("the phone's own rules"), SEEN("earlier cuts"), USUAL("the usual value") }
    data class Point(val sensor: String?, val cutC: Double, val source: Source, val rule: String = "")
    private class Rule(val name: String, val sensor: String, val cutC: Double, val onAtBoot: Boolean) { var wrong = false }

    private val prime = fast.firstOrNull()
    private val middle = fast.drop(1).toSet()
    private val known: List<Rule> = rules?.sets.orEmpty().mapNotNull { s ->
        val c = s.firstCut(middle) ?: return@mapNotNull null
        val sensor = readable.firstOrNull { same(it, s.sensor) } ?: return@mapNotNull null
        Rule(s.name, sensor, c, s.onAtBoot)
    }
    /** Readings at the last cuts, oldest first, for each sensor. */
    val seen: MutableMap<String, List<Double>> = history.filterKeys { it in readable }.toMutableMap()
    private var before: Map<String, Double> = emptyMap()
    private var offBefore: Set<Int>? = null
    private var aboveSince = Double.NaN
    var now: Point = pick()
        private set

    init {
        // The set that fitted the last cut of an earlier session, rather than the one the phone starts with.
        fitting(seen.mapValues { it.value.last() })?.let { now = it }
    }

    /** The rule whose cut is nearest to these readings, the one in use first. Null = none is near. */
    private fun fitting(at: Map<String, Double>): Point? {
        val near = known.filter { r -> at[r.sensor]?.let { abs(it - r.cutC) <= FITS } == true }
        val r = near.firstOrNull { it.name == now.rule && it.sensor == now.sensor } ?: near.minByOrNull { abs(at.getValue(it.sensor) - it.cutC) }
        return r?.let { Point(it.sensor, it.cutC, Source.RULES, it.name) }
    }

    private fun pick(): Point {
        known.firstOrNull { it.onAtBoot && !it.wrong }?.let { return Point(it.sensor, it.cutC, Source.RULES, it.name) }
        seen.filterValues { it.size >= ENOUGH }.minByOrNull { (n, v) -> v.max() - v.min() + if (n == board) 0.0 else 0.05 }
            ?.let { (n, v) -> return Point(n, v.min(), Source.SEEN) }
        return Point(board, SCALE, Source.USUAL)
    }

    /** The reading on the common scale, or null when the sensor can't be read now. */
    fun scaled(readings: Map<String, Double>): Double? = readings[now.sensor]?.let { it - now.cutC + SCALE }

    /** Every tick. [off] = cores the phone holds back, null = not visible. Returns a line for the log when it learned something. */
    fun look(t: Double, readings: Map<String, Double>, off: Set<Int>?): String? {
        val was = offBefore
        val then = before
        offBefore = off
        before = readings
        if (off == null || was == null) return null
        val new = off - was
        var note: String? = null
        // A heat cut takes one core after the other. Two at once is the battery's current limit, which has no temperature.
        if (new.size == 1 && new.single() in middle && was.all { it == prime } && prime in off) {
            val at = readings.mapValues { (n, c) -> maxOf(c, then[n] ?: c) }
            for ((n, c) in at) seen[n] = (seen[n].orEmpty() + c).takeLast(KEEP)
            val old = now
            if (known.isNotEmpty()) {
                val fits = fitting(at)
                if (fits != null) now = fits
                else {
                    known.firstOrNull { it.name == now.rule && it.sensor == now.sensor }?.wrong = true
                    now = pick()
                }
            } else now = pick()
            note = "cut at " + at.entries.sortedBy { it.key }.joinToString(" ") { (n, c) -> "$n=%.1f".format(java.util.Locale.US, c) } +
                if (now != old) ", now following ${describe()}" else ""
        }
        // Well past the cut and nothing happened: the phone is not using this rule.
        val c = readings[now.sensor]
        if (now.source == Source.RULES && c != null && c >= now.cutC + PAST && off.none { it in middle }) {
            if (aboveSince.isNaN()) aboveSince = t
            if (t - aboveSince >= PAST_S) {
                known.filter { it.name == now.rule && it.sensor == now.sensor }.forEach { it.wrong = true }
                now = pick()
                aboveSince = Double.NaN
                note = "no cut at %.1f, now following ${describe()}".format(java.util.Locale.US, c)
            }
        } else aboveSince = Double.NaN
        return note
    }

    fun describe(): String = "${now.sensor ?: "no sensor"}, cut at %.1f C from ${now.source.label}".format(java.util.Locale.US, now.cutC) +
        if (now.rule.isNotEmpty()) " (${now.rule})" else ""

    companion object {
        /** Where the cut sits on the common scale: what xo-therm read at the earliest cut on the Xperia 1 III. */
        const val SCALE = 52.8
        const val ENOUGH = 3
        const val KEEP = 8
        const val FITS = 0.8
        const val PAST = 1.0
        const val PAST_S = 30.0

        private val ENDS = listOf("-step", "-usr", "-user", "-adc", "-lowf")

        /** Sensor names differ in detail between the rules and the kernel: assign3_therm and assign3-therm-step. */
        fun plain(name: String): String {
            var n = name.trim().lowercase(java.util.Locale.ROOT).replace('_', '-')
            for (e in ENDS) n = n.removeSuffix(e)
            return n
        }

        fun same(a: String, b: String): Boolean = plain(a) == plain(b)

        fun store(seen: Map<String, List<Double>>): String =
            seen.entries.joinToString(";") { (n, v) -> n + "=" + v.joinToString(",") { "%.1f".format(java.util.Locale.US, it) } }

        fun restore(text: String?): Map<String, List<Double>> = text.orEmpty().split(';').mapNotNull { part ->
            val v = part.substringAfter('=', "").split(',').mapNotNull { it.toDoubleOrNull() }.filter { it in 20.0..90.0 }
            if (v.isEmpty()) null else part.substringBefore('=') to v
        }.toMap()
    }
}
