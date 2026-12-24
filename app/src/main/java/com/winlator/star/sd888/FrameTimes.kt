package com.winlator.star.sd888

import kotlin.math.ceil

/** Frame times in steps of [STEP_MS], so any number of them can be added up and still give an exact enough 1% low. */
class FrameHist {
    private val count = IntArray(BINS)
    var frames = 0
        private set
    var maxMs = 0.0
        private set
    private var sumMs = 0.0

    fun add(ms: Double) {
        if (!(ms > 0)) return
        count[(ms / STEP_MS).toInt().coerceAtMost(BINS - 1)]++
        frames++
        sumMs += ms
        if (ms > maxMs) maxMs = ms
    }

    fun add(o: FrameHist) {
        for (i in count.indices) count[i] += o.count[i]
        frames += o.frames
        sumMs += o.sumMs
        maxMs = maxOf(maxMs, o.maxMs)
    }

    fun clear() {
        count.fill(0)
        frames = 0
        sumMs = 0.0
        maxMs = 0.0
    }

    val averageFps: Double get() = if (frames == 0) 0.0 else frames * 1000.0 / sumMs

    /** The frame time that share [q] (0..1) of the frames stay at or below. */
    fun percentile(q: Double): Double {
        if (frames == 0) return 0.0
        var left = ceil(frames * q).toInt().coerceIn(1, frames)
        for (i in count.indices) {
            left -= count[i]
            if (left <= 0) return minOf((i + 0.5) * STEP_MS, maxMs)
        }
        return maxMs
    }

    /** "1% low": the frame rate over the slowest [share] of the frames (at least one frame). 0 = no frames. */
    fun low(share: Double = 0.01): Double {
        if (frames == 0) return 0.0
        val take = ceil(frames * share).toInt().coerceAtLeast(1)
        var left = take
        var ms = 0.0
        for (i in count.indices.reversed()) {
            val n = minOf(left, count[i])
            ms += n * if (i == BINS - 1) maxMs else minOf((i + 0.5) * STEP_MS, maxMs)
            left -= n
            if (left == 0) break
        }
        return take * 1000.0 / ms
    }

    /** Frames that took more than twice the usual time, and at least 8 ms longer: seen as a hitch. */
    fun hitches(): Int {
        val usual = percentile(0.5)
        val from = ceil(maxOf(usual * 2, usual + 8) / STEP_MS).toInt()
        return if (from >= BINS) 0 else (from until BINS).sumOf { count[it] }
    }

    companion object {
        const val STEP_MS = 0.25
        private const val BINS = 2001       // to 500 ms; the last one takes everything longer
    }
}

/**
 * The time between the game's real frames. The FPS readout averages half a second, which hides single slow frames.
 * [frame] is called on the X server's thread for every frame the game presents, [take] by the session every tick.
 */
object FrameTimes {
    /** A longer gap is a pause, a loading screen or a switch to another app, not a frame. */
    private const val GAP_MS = 2000.0

    private var last = 0L
    private var hist = FrameHist()

    @JvmStatic
    fun frame() = frame(System.nanoTime())

    @Synchronized
    internal fun frame(ns: Long) {
        val ms = (ns - last) / 1e6
        if (last != 0L && ms < GAP_MS) hist.add(ms)
        last = ns
    }

    /** Everything since the last call. */
    @Synchronized
    fun take(): FrameHist = hist.also { hist = FrameHist() }

    @Synchronized
    fun reset() {
        last = 0L
        hist = FrameHist()
    }
}
