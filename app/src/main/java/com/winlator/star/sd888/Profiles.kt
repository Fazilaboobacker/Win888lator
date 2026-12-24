package com.winlator.star.sd888

/**
 * Ready-made sets of the options, for what a game runs short of first. [AUTO] measures that while the game runs ([Shortage])
 * and changes over by itself. A profile only sets the options; each one can still be changed, and then it is [CUSTOM].
 */
enum class Profile(val label: String, val hint: String) {
    CUSTOM("Own", "Every option as you set it below."),
    AUTO("Auto", "Watches what the game runs short of, CPU or GPU, and uses that profile. Looks again every few minutes."),
    SUSTAINED("Balanced", "The highest frame rate the phone can hold: the limit follows the heat, heavy threads keep the fast cores."),
    GPU("GPU", "For games the GPU limits: the fastest core rests early, which leaves its heat to the GPU. Frame generation costs less."),
    CPU("CPU", "For games the CPU limits: three equal fast cores instead of turns, and the GPU at its lowest clock when that is enough."),
    LONG("Long play", "Half a degree cooler and never above 24 real FPS, for even frames over hours.");

    /** [s] with this profile's options. What is not listed stays as it is. */
    fun apply(s: Sd888Settings): Sd888Settings {
        val hold = s.heat.copy(enabled = true, hold = true, holdAt = HeatLimit.HOLD_AT_DEFAULT, holdMin = 16, holdMax = 30, learn = true)
        val base = s.copy(profile = this, smartCores = true, coreTurns = true, turnsAt = 50.0, primeOutAt = 51.5, heat = hold,
            gpuSaver = false, wfgEven = true, wfgSize = WfgSize.GAME, phoneCut = true)
        return when (this) {
            CUSTOM -> s.copy(profile = CUSTOM)
            AUTO, SUSTAINED -> base
            GPU -> base.copy(turnsAt = 48.0, primeOutAt = 48.0, wfgSize = WfgSize.HALF)
            CPU -> base.copy(turnsAt = 50.0, primeOutAt = 50.0, gpuSaver = true)
            LONG -> base.copy(turnsAt = 48.0, primeOutAt = 48.0, gpuSaver = true, heat = hold.copy(holdAt = 51.8, holdMax = 24))
        }
    }

    /** The options that are in force: AUTO uses the profile for [found]. */
    fun inForce(s: Sd888Settings, found: Shortage.Kind): Sd888Settings = if (this != AUTO) s else when (found) {
        Shortage.Kind.GPU -> GPU.apply(s)
        Shortage.Kind.CPU -> CPU.apply(s)
        else -> SUSTAINED.apply(s)
    }.copy(profile = AUTO)
}

/** What the game runs short of, from two minutes of measurements at a time. */
internal class Shortages {
    private var t0 = Double.NaN
    private var looks = 0
    private var late = 0
    private var gpu = 0
    private var cpu = 0
    var kind = Shortage.Kind.UNKNOWN
        private set

    /**
     * Every tick. [gpuBusy] 0..100, null = not readable. [cpuShort] = the busiest thread fills its core, or threads wait
     * for one ([ThreadPlacer]). Returns true when the answer changed.
     */
    fun look(t: Double, fps: Float, limit: Int, gpuBusy: Int?, cpuShort: Boolean): Boolean {
        if (fps < 5) return false
        if (t0.isNaN()) t0 = t
        looks++
        if (limit <= 0 || fps < limit * 0.95f) {
            late++
            // Both at once: the CPU side of the driver waits for a full GPU, so the GPU counts.
            if (gpuBusy != null && gpuBusy >= 92) gpu++ else if (cpuShort) cpu++
        }
        if (t - t0 < WINDOW_S) return false
        val next = when {
            late < looks * 0.3 -> Shortage.Kind.NOTHING     // the limit decides
            gpu > late * 0.6 -> Shortage.Kind.GPU
            cpu > late * 0.6 -> Shortage.Kind.CPU
            else -> kind
        }
        t0 = t; looks = 0; late = 0; gpu = 0; cpu = 0
        return (next != kind).also { kind = next }
    }

    companion object { const val WINDOW_S = 120.0 }
}

object Shortage {
    enum class Kind(val label: String) { UNKNOWN("not known yet"), NOTHING("nothing, the FPS limit decides"), GPU("GPU"), CPU("CPU") }
}
