package com.winlator.star.sd888

import java.io.File

/**
 * The phone's own heat rules: at which temperature of which sensor it takes a core away. Phones with Qualcomm's thermal
 * engine keep them in a text file under /vendor/etc, which Android lets every app read. Nothing is written to it.
 */
internal class ThermalRules(val sets: List<RuleSet>, /** The GPU's lowest clock in them, null = not named. */ val lowestGpuMhz: Int? = null) {
    /**
     * One set of rules. The phone has several (default, game, camera); [onAtBoot] is false for those it switches on later.
     * [cuts]: core -> °C from which it is taken away.
     */
    data class RuleSet(val name: String, val sensor: String, val onAtBoot: Boolean, val cuts: Map<Int, Double>) {
        /** The first cut among [cores], or null. */
        fun firstCut(cores: Collection<Int>): Double? = cuts.filterKeys { it in cores }.values.minOrNull()
    }

    companion object {
        private val FILES = listOf("/vendor/etc/thermal-engine.conf", "/oem/etc/thermal-engine.conf", "/system/etc/thermal-engine.conf")

        /** The first file the phone has and lets this app read, as the thermal engine itself looks for them. */
        fun read(files: List<File> = FILES.map(::File)): ThermalRules? {
            for (f in files) {
                val text = try { if (f.length() in 1..1_000_000) f.readText() else null } catch (_: Exception) { null }
                if (text != null) return parse(text).takeIf { it.sets.isNotEmpty() }
            }
            return null
        }

        private val SPACE = Regex("\\s+")
        private val CORE = Regex("(?:cpu-isolate|hotplug_)(\\d+)")

        /**
         * A section is "[name]" and lines of a word and its values: `sensor`, `thresholds` (thousandths of a degree),
         * `actions` and `action_info` (one group per threshold, joined with + when a step does several things).
         * "[x_0.GAME]" and "[x_1.GAME]" are two halves of one set, because a section holds at most 12 steps.
         */
        fun parse(text: String): ThermalRules {
            val sets = LinkedHashMap<Pair<String, String>, RuleSet>()
            var gpu = Long.MAX_VALUE
            var name = ""
            var lines = HashMap<String, List<String>>()
            fun finish() {
                val sensor = lines["sensor"]?.firstOrNull() ?: return
                val at = lines["thresholds"].orEmpty().map { it.toDoubleOrNull() }
                val actions = lines["actions"].orEmpty()
                val info = lines["action_info"].orEmpty()
                val cuts = HashMap<Int, Double>()
                for (i in at.indices) {
                    val c = at[i]?.div(1000) ?: continue
                    if (c !in 20.0..100.0) continue
                    val what = actions.getOrNull(i)?.split('+') ?: continue
                    val how = info.getOrNull(i)?.split('+') ?: continue
                    for ((k, a) in what.withIndex()) {
                        if (a == "gpu") how.getOrNull(k)?.toLongOrNull()?.takeIf { it > 50_000_000 }?.let { gpu = minOf(gpu, it) }
                        val core = CORE.matchEntire(a)?.groupValues?.get(1)?.toIntOrNull() ?: continue
                        if ((how.getOrNull(k)?.toLongOrNull() ?: 0L) > 0L) cuts[core] = minOf(cuts[core] ?: c, c)
                    }
                }
                if (cuts.isEmpty()) return
                val profile = name.substringAfter('.', "")
                val old = sets[sensor to profile]
                val merged = HashMap(old?.cuts.orEmpty())
                for ((core, c) in cuts) merged[core] = minOf(merged[core] ?: c, c)
                sets[sensor to profile] = RuleSet(profile.ifEmpty { name }, sensor, (old?.onAtBoot ?: true) && "disable" !in lines, merged)
            }
            for (raw in text.lineSequence()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                if (line.startsWith("[")) {
                    finish()
                    name = line.trim('[', ']')
                    lines = HashMap()
                } else {
                    val words = line.split(SPACE)
                    lines[words[0]] = words.drop(1)
                }
            }
            finish()
            return ThermalRules(sets.values.toList(), if (gpu == Long.MAX_VALUE) null else (gpu / 1_000_000).toInt())
        }
    }
}
