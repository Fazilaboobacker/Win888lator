package com.winlator.star.sd888

import java.io.File
import java.util.Locale

/** Board temperature and switched-off cores, read from files any app may read on the phones this fork targets. */
internal class PhoneSensors(private val thermal: File = File("/sys/class/thermal"),
                            private val cpu: File = File("/sys/devices/system/cpu")) {
    /** Sensor name and its file; null when this app can't read one. */
    val board: Pair<String, File>? by lazy { findBoard() }
    private val isolated: Map<Int, File> by lazy { findIsolation() }

    fun boardC(): Double? = board?.second?.let { celsius(read(it)) }

    /** Cores the phone's own heat protection holds back now, or null when that can't be read. */
    fun coresOff(): Set<Int>? {
        val off = isolated.filterValues { (read(it)?.toIntOrNull() ?: 0) > 0 }.keys
        val online = read(File(cpu, "online"))?.let(::cpuList)
        val present = read(File(cpu, "present"))?.let(::cpuList)
        if (isolated.isEmpty() && (online == null || present == null)) return null
        return off + if (online != null && present != null) present - online else emptySet()
    }

    /** A core's clock now and the highest it may use now (the phone lowers that one as it warms up), in MHz. */
    fun clockMhz(core: Int): Int? = khz(core, "scaling_cur_freq")
    fun clockLimitMhz(core: Int): Int? = khz(core, "scaling_max_freq")

    private fun khz(core: Int, name: String): Int? =
        read(File(cpu, "cpu$core/cpufreq/$name"))?.toIntOrNull()?.takeIf { it > 0 }?.div(1000)

    private fun findBoard(): Pair<String, File>? {
        val zones = thermal.listFiles { _, n -> n.startsWith("thermal_zone") }.orEmpty()
            .mapNotNull { z -> read(File(z, "type"))?.let { it to File(z, "temp") } }
        return pickBoard(zones.filter { (_, f) -> celsius(read(f))?.let { it in 10.0..80.0 } == true })
    }

    /** The phone's "cpu-isolateN" cooling devices: above 0 means core N is taken away from everyone. */
    private fun findIsolation(): Map<Int, File> =
        thermal.listFiles { _, n -> n.startsWith("cooling_device") }.orEmpty().mapNotNull { d ->
            val type = read(File(d, "type")) ?: return@mapNotNull null
            val core = type.removePrefix("cpu-isolate").takeIf { it != type }?.toIntOrNull() ?: return@mapNotNull null
            core to File(d, "cur_state")
        }.toMap()

    companion object {
        // Best first. Sony's thermal engine on the Xperia 1 III follows xo-therm.
        private val NAMES = listOf("xo-therm", "skin", "quiet", "back", "case", "sys-therm", "board", "conn-therm")

        fun <T> pickBoard(zones: List<Pair<String, T>>): Pair<String, T>? {
            for (n in NAMES) zones.firstOrNull { (type, _) ->
                val t = type.lowercase(Locale.ROOT)
                n in t && "modem" !in t
            }?.let { return it }
            return null
        }

        /** Millidegrees on most phones, tenths or whole degrees on some. */
        fun celsius(raw: String?): Double? {
            val v = raw?.trim()?.toDoubleOrNull() ?: return null
            return when {
                kotlin.math.abs(v) >= 1000 -> v / 1000
                kotlin.math.abs(v) >= 150 -> v / 10
                else -> v
            }
        }

        /** "0-3,5" -> {0,1,2,3,5}. */
        fun cpuList(text: String): Set<Int> = text.trim().split(',').flatMap { part ->
            val ends = part.trim().split('-').mapNotNull { it.trim().toIntOrNull() }
            when (ends.size) {
                1 -> listOf(ends[0])
                2 -> (ends[0]..ends[1]).toList()
                else -> emptyList()
            }
        }.toSet()

        private fun read(f: File): String? = try { f.readText().trim() } catch (_: Exception) { null }
    }
}
