package com.winlator.star.sd888

/**
 * GPU saver: holds the GPU at its lowest clock while that is enough for the FPS limit. A lower clock also runs at a lower
 * voltage and asks for slower memory, so the same frame takes less power. No root: any program may ask an Adreno's driver
 * for its lowest level (cpp/gpuclock/kgsl_saver.c). Only "lowest" exists, nothing in between.
 *
 * It decides from what the GPU does: clock times load is the work per second. When that fits into the lowest clock with
 * room to spare it holds, and it lets go as soon as the game misses its limit or the GPU is full. After that it waits
 * longer before the next try. Pure logic; [GpuSaverDevice] talks to the driver.
 */
internal class GpuSaver(private val lowestMhz: Int) {
    enum class State(val label: String) {
        OFF("off"), WATCHING("watching"), HOLDING("holding the lowest clock"), LOW("already at the lowest clock"),
        REFUSED("this phone does not follow the request"), BLIND("this phone does not show the GPU's load"),
    }

    var state = State.OFF
        private set
    private var need = Double.NaN           // MHz the game really uses, smoothed
    private var clock = Double.NaN
    private var fitsSince = Double.NaN
    private var heldAt = 0.0
    private var late = 0
    private var full = 0
    private var fast = 0
    private var waitUntil = Double.NEGATIVE_INFINITY
    private var pause = PAUSE_S
    private var blind = 0

    /** Every tick. [mhz] and [busy] (0..100) null = not readable. [limit] 0 = no FPS limit: then the GPU is never held. */
    fun step(t: Double, mhz: Int?, busy: Int?, fps: Float, limit: Int): Boolean {
        if (state == State.REFUSED) return false
        if (mhz == null || busy == null || mhz <= 0) {
            if (++blind >= BLIND_LOOKS) state = State.BLIND
            return state == State.HOLDING
        }
        blind = 0
        val use = mhz * busy / 100.0
        need = if (need.isNaN()) use else need + (use - need) * 0.3
        clock = if (clock.isNaN()) mhz.toDouble() else clock + (mhz - clock) * 0.3
        val onTime = limit > 0 && fps >= limit * ON_TIME
        if (state == State.HOLDING) {
            late = if (onTime) 0 else late + 1
            full = if (busy >= FULL) full + 1 else 0
            // Seconds after the start the clock has to be there, or the driver ignores the request.
            fast = if (t - heldAt > SETTLE_S && mhz > lowestMhz * 1.25) fast + 1 else 0
            when {
                fast >= 5 -> state = State.REFUSED
                limit <= 0 || late >= 2 || full >= 3 -> {
                    state = State.WATCHING
                    waitUntil = t + pause
                    if (limit > 0) pause = minOf(pause * 2, PAUSE_MAX_S)
                    fitsSince = Double.NaN
                    need = Double.NaN       // measured at the lowest clock it says too little
                }
                t - heldAt > PAUSE_MAX_S -> pause = PAUSE_S
            }
            return state == State.HOLDING
        }
        val fits = onTime && need <= lowestMhz * FITS
        if (!fits) fitsSince = Double.NaN else if (fitsSince.isNaN()) fitsSince = t
        state = if (clock <= lowestMhz * 1.1) State.LOW else State.WATCHING
        if (state == State.WATCHING && fits && t >= waitUntil && t - fitsSince >= SURE_S) {
            state = State.HOLDING
            heldAt = t
            late = 0
            full = 0
            fast = 0
        }
        return state == State.HOLDING
    }

    fun off() {
        if (state != State.REFUSED) state = State.OFF
        need = Double.NaN
        clock = Double.NaN
        fitsSince = Double.NaN
        blind = 0
    }

    fun refuse() { state = State.REFUSED }

    companion object {
        const val FITS = 0.70
        const val ON_TIME = 0.95f
        const val FULL = 95
        const val SURE_S = 10.0
        const val SETTLE_S = 6.0
        const val PAUSE_S = 60.0
        const val PAUSE_MAX_S = 960.0
        const val BLIND_LOOKS = 10
        /** The Adreno 660's lowest level. */
        const val LOWEST_MHZ = 315
    }
}

/** The driver side of [GpuSaver]. The request ends by itself within 80 ms when the app stops asking, or dies. */
internal class GpuSaverDevice : AutoCloseable {
    private var handle = 0L
    /** -errno of what failed last, 0 = nothing. */
    var error = 0
        private set

    /** False when the phone has no such driver or refuses. */
    fun set(on: Boolean): Boolean {
        if (!on && handle == 0L) return true
        if (!GpuSaverNative.loaded) { error = -1; return false }
        return runCatching {
            if (handle == 0L) {
                val e = IntArray(1)
                handle = GpuSaverNative.nativeOpen(e)
                if (handle == 0L) { error = e[0]; return false }
            }
            error = GpuSaverNative.nativeSet(handle, on)
            error == 0
        }.getOrDefault(false)
    }

    /** Still working: a submission that failed ends the hold. */
    fun healthy(): Boolean = handle == 0L || runCatching { GpuSaverNative.nativeError(handle) }.getOrDefault(0).also { error = it } == 0

    override fun close() {
        if (handle != 0L) runCatching { GpuSaverNative.nativeClose(handle) }
        handle = 0L
    }
}

internal object GpuSaverNative {
    val loaded: Boolean by lazy { runCatching { System.loadLibrary("gpuclock") }.isSuccess }
    @JvmStatic external fun nativeOpen(error: IntArray): Long
    @JvmStatic external fun nativeSet(handle: Long, on: Boolean): Int
    @JvmStatic external fun nativeError(handle: Long): Int
    @JvmStatic external fun nativeClose(handle: Long)
}
