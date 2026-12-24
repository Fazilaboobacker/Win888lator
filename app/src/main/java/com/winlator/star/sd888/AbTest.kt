package com.winlator.star.sd888

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/** What the comparison can switch while the game runs. Everything else stays as it is set. */
enum class AbOption(val label: String) {
    SMART_CORES("Smart cores"), GPU_SAVER("GPU saver"), CORE_TURNS("Core turns"), HEAT_LIMIT("Heat FPS limit"), WFG_SIZE("WFG at the game's size");

    fun apply(s: Sd888Settings, on: Boolean): Sd888Settings = when (this) {
        SMART_CORES -> s.copy(smartCores = on)
        GPU_SAVER -> s.copy(gpuSaver = on)
        CORE_TURNS -> s.copy(coreTurns = on)
        HEAT_LIMIT -> s.copy(heat = s.heat.copy(enabled = on))
        WFG_SIZE -> s.copy(wfgSize = if (on) WfgSize.GAME else WfgSize.FULL)
    }
}

/**
 * Compares one option on and off within one session. Two sessions can't be compared: how much heat the phone loses differs
 * more from day to day than most options change. Here the option changes every few minutes in the order
 * off on, on off, on off, off on, so slow changes (a warming phone, a dying battery) hit both sides alike. After each change
 * the first part of the block doesn't count. Time in pauses, menus without frames and on the charger doesn't count either.
 *
 * Pure logic: the session calls [sample] every tick and uses [on].
 */
internal class AbTest(val option: AbOption, private val blockS: Double, private val settleS: Double = minOf(60.0, blockS / 3)) {
    class Block(val on: Boolean) {
        val frames = FrameHist()
        var seconds = 0.0; var energy = 0.0; var fpsTime = 0.0; var cutTime = 0.0; var shownTime = 0.0
        val fps get() = fpsTime / seconds
        val watts get() = energy / seconds
        /** Real frames for each joule: the measure that stays fair when a limit holds the rate, or heat holds the power. */
        val perJoule get() = fpsTime / energy
        val cut get() = cutTime / seconds
    }

    val blocks = ArrayList<Block>()
    private var played = 0.0
    val done: Boolean get() = blocks.size == ORDER.length && played >= blockS
    /** The option's state now. */
    val on: Boolean get() = blocks.last().on
    val minutesLeft: Double get() = ((ORDER.length - blocks.size) * blockS + (blockS - played)) / 60

    init { blocks += Block(ORDER[0] == 'B') }

    /** [dt] seconds of play since the last call. Returns true when the option's state has to change now, or it is over. */
    fun sample(dt: Double, frames: FrameHist, fps: Double, shown: Double, watts: Double, coreCut: Boolean, charging: Boolean): Boolean {
        if (done || charging || fps < 5 || watts < 0.5 || dt <= 0 || dt > 10) return false
        played += dt
        val b = blocks.last()
        if (played > settleS) {
            b.frames.add(frames)
            b.seconds += dt
            b.energy += watts * dt
            b.fpsTime += fps * dt
            b.shownTime += shown * dt
            if (coreCut) b.cutTime += dt
        }
        if (played < blockS) return false
        if (blocks.size == ORDER.length) return true
        val was = b.on
        blocks += Block(ORDER[blocks.size] == 'B')
        played = 0.0
        return on != was
    }

    /** One measure on both sides. [change] is relative (0.05 = 5% more with the option on), [error] its 95% range. */
    data class Line(val name: String, val off: Double, val on: Double, val change: Double, val error: Double, val moreIsBetter: Boolean) {
        /** The range does not include "no change". */
        val clear: Boolean get() = abs(change) > error
        val better: Boolean get() = (change > 0) == moreIsBetter
    }

    /** Null until two pairs of blocks are complete. */
    fun result(): List<Line>? {
        val full = if (done) blocks else blocks.dropLast(1)
        val pairs = full.chunked(2).filter { it.size == 2 && it.all { b -> b.seconds > 0 } }
            .map { (a, b) -> if (a.on) b to a else a to b }         // off to on
        if (pairs.size < 2) return null
        fun line(name: String, more: Boolean, f: (Block) -> Double): Line? {
            val v = pairs.map { (off, on) -> f(off) to f(on) }
            if (v.any { it.first <= 0 || it.second <= 0 }) return null
            val d = v.map { ln(it.second / it.first) }
            val m = d.average()
            val sd = sqrt(d.sumOf { (it - m) * (it - m) } / (d.size - 1))
            return Line(name, v.map { it.first }.average(), v.map { it.second }.average(), m, T95[d.size - 2] * sd / sqrt(d.size.toDouble()), more)
        }
        return listOfNotNull(
            line("frames per joule", true) { it.perJoule },
            line("real FPS", true) { it.fps },
            line("1% low FPS", true) { it.frames.low() },
            line("95% of frames within, ms", false) { it.frames.percentile(0.95) },
            line("FPS on screen", true) { it.shownTime / it.seconds },
            line("watts", false) { it.watts },
        )
    }

    /** One sentence for the menu. */
    fun verdict(): String {
        val r = result() ?: return "Not enough data yet."
        val main = r.first()
        val low = r.firstOrNull { it.name.startsWith("1%") }
        fun pc(v: Double) = "%.0f%%".format(Locale.US, abs(v) * 100)
        val first = if (!main.clear) "No clear difference in frames per joule (${if (main.change < 0) "-" else "+"}${pc(main.change)}, give or take ${pc(main.error)})."
            else "${option.label} on: ${pc(main.change)} ${if (main.better) "more" else "fewer"} frames per joule (give or take ${pc(main.error)})."
        val second = if (low != null && low.clear) " 1% low is ${pc(low.change)} ${if (low.better) "better" else "worse"}." else ""
        return first + second
    }

    fun report(): String = buildString {
        fun cut(on: Boolean) = blocks.filter { it.on == on && it.seconds > 0 }.let { l -> if (l.isEmpty()) 0.0 else l.sumOf { it.cutTime } / l.sumOf { it.seconds } }
        append("# A/B: ${option.label}, ${blocks.size} blocks of ${"%.0f".format(Locale.US, blockS / 60)} min, ${"%.0f".format(Locale.US, settleS)} s to settle each\n")
        append("measure,off,on,change_pct,range_95_pct,clear\n")
        result().orEmpty().forEach {
            append(it.name.replace(',', ' '))       // not part of the format: the names hold per cent signs
            append(",%.2f,%.2f,%+.1f,%.1f,%s\n".format(Locale.US, it.off, it.on, it.change * 100, it.error * 100, if (it.clear) "yes" else "no"))
        }
        append("share of time without a big core,%.2f,%.2f,,,\n".format(Locale.US, cut(false), cut(true)))
        append("block,option,seconds,real_fps,shown_fps,low1_fps,p95_ms,watts,frames_per_joule,big_core_off\n")
        blocks.forEachIndexed { i, b ->
            if (b.seconds > 0) append("%d,%s,%.0f,%.2f,%.2f,%.2f,%.2f,%.2f,%.3f,%.2f\n".format(Locale.US, i + 1, if (b.on) "on" else "off", b.seconds,
                b.fps, b.shownTime / b.seconds, b.frames.low(), b.frames.percentile(0.95), b.watts, b.perJoule, b.cut))
        }
        append("# ${verdict()}\n")
    }

    companion object {
        /** A = off, B = on. */
        const val ORDER = "ABBABAAB"
        /** Student's t, 95%, two-sided, for 1, 2 and 3 degrees of freedom. */
        private val T95 = doubleArrayOf(12.706, 4.303, 3.182)
        /** 8 blocks: 24 minutes, or 56 with half an hour for each side. */
        val BLOCK_MINUTES = listOf(3, 7)
    }
}
