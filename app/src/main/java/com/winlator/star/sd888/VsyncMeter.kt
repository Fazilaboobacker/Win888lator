package com.winlator.star.sd888

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import kotlin.math.roundToInt

/**
 * Measures how often this app's pictures really reach the screen. The rate the display names can be the panel's best one
 * or one the system made up for the app, and "even frames" needs the true one: 0.1% off is a repeated frame every
 * 17 seconds at 60 Hz. One run listens to [FRAMES] refreshes (under a second) and then costs nothing.
 */
class VsyncMeter(private val onRate: (Float) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val times = LongArray(FRAMES)
    private var count = -1          // -1 = not running

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(timeNs: Long) {
            if (count < 0) return
            times[count++] = timeNs
            if (count < FRAMES) {
                Choreographer.getInstance().postFrameCallback(this)
                return
            }
            count = -1
            rate(times)?.let(onRate)
        }
    }

    private val begin = Runnable {
        if (count < 0) {
            count = 0
            Choreographer.getInstance().postFrameCallback(frame)
        }
    }

    /** Any thread. A request that is still waiting is replaced. */
    fun measure(delayMs: Long) {
        main.removeCallbacks(begin)
        main.postDelayed(begin, delayMs)
    }

    /** Any thread. */
    fun stop() {
        main.removeCallbacks(begin)
        main.post { count = -1 }        // a callback still to come then does nothing
    }

    companion object {
        const val FRAMES = 48

        /** Refreshes per second from callback times, some of which may have missed a refresh or more; null = no sense in them. */
        internal fun rate(times: LongArray): Float? {
            val steps = LongArray(times.size - 1) { times[it + 1] - times[it] }
            val one = steps.sorted()[steps.size / 4]
            if (one <= 0) return null
            val refreshes = steps.sumOf { (it.toDouble() / one).roundToInt().coerceAtLeast(1) }
            val hz = refreshes * 1e9 / (times.last() - times.first())
            return if (hz in 20.0..250.0) hz.toFloat() else null
        }
    }
}
