package com.winlator.star.sd888

import java.io.File
import java.util.Locale

/**
 * Which of the game's threads use the CPU, between two looks at /proc. Costs two short files per thread, so the
 * session looks only every half minute. A thread with a high kernel share or thousands of waits a second is mostly waiting.
 */
internal class ThreadLoad(private val proc: File = File("/proc")) {
    data class Use(val name: String, val ticks: Long, val kernel: Long, val waits: Long)

    private var pid = -1
    private var at = 0.0
    private var before: Map<Int, Use> = emptyMap()

    /** The busiest threads since the last call, or null on the first one for this game. [t] in seconds. */
    fun look(game: Int, t: Double, top: Int = 8): String? {
        val now = File(proc, "$game/task").list().orEmpty().mapNotNull { n ->
            val tid = n.toIntOrNull() ?: return@mapNotNull null
            parse(read(File(proc, "$game/task/$n/stat")), read(File(proc, "$game/task/$n/status")))?.let { tid to it }
        }.toMap()
        val old = before
        val seconds = t - at
        val same = game == pid
        pid = game; at = t; before = now
        if (!same || seconds < 1 || now.isEmpty()) return null
        return summary(old, now, seconds, top)
    }

    companion object {
        /** Linux counts CPU time in 1/100 s, so ticks per second are per cent of a core. */
        fun summary(old: Map<Int, Use>, now: Map<Int, Use>, seconds: Double, top: Int): String {
            val used = now.map { (tid, u) ->
                val o = old[tid]?.takeIf { it.ticks <= u.ticks }
                Use(u.name, u.ticks - (o?.ticks ?: 0), u.kernel - (o?.kernel ?: 0), u.waits - (o?.waits ?: 0))
            }
            fun f(v: Long) = "%.0f".format(Locale.US, v / seconds)
            return "threads: all ${f(used.sumOf { it.ticks })}%" + used.sortedByDescending { it.ticks }.take(top).filter { it.ticks / seconds >= 1 }
                .joinToString("") { " | ${it.name} ${f(it.ticks)}% (kernel ${f(it.kernel)}%, ${f(it.waits)} waits/s)" }
        }

        fun parse(stat: String?, status: String?): Use? {
            if (stat == null) return null
            val name = stat.substringAfter('(', "").substringBeforeLast(')')
            val f = stat.substringAfterLast(')').trim().split(' ')
            val user = f.getOrNull(11)?.toLongOrNull() ?: return null
            val kernel = f.getOrNull(12)?.toLongOrNull() ?: return null
            val waits = status?.lineSequence()?.firstOrNull { it.startsWith("voluntary_ctxt_switches") }?.substringAfter(':')?.trim()?.toLongOrNull() ?: 0
            return Use(name, user + kernel, kernel, waits)
        }

        private fun read(f: File): String? = try { f.readText() } catch (_: Exception) { null }
    }
}
