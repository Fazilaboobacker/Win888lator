package com.winlator.star.sd888

/**
 * The heat FPS limit: a lower limit on the game's real frames as the phone's board warms up, so the phone makes
 * less heat before its own protection switches cores off. The same levels and choices as SD888 Sys Tool:
 *
 *  - Cool: [Settings.coolFps]
 *  - Warm, from [Settings.startAt]: [Settings.warmFps]
 *  - Hot, from 1 °C above that: [Settings.hotFps]
 *
 * Stepping down is immediate. Stepping back up needs the board 1 °C below the step and [UP_HOLD_S] seconds since
 * the last change.
 *
 * With [Settings.hold] on, [HeatHold] picks the limit instead: whatever keeps the board at [Settings.holdAt].
 */
object HeatLimit {
    const val UP_HOLD_S = 20.0

    /** The Test button: this limit for [TEST_LENGTH_S] seconds, starting [TEST_DELAY_S] seconds after the tap. */
    const val TEST_FPS = 20
    const val TEST_DELAY_S = 10.0
    const val TEST_LENGTH_S = 20.0

    val START_OPTIONS = listOf(50.0, 50.5, 51.0, 51.5)
    val COOL_OPTIONS = listOf(0, 60, 45, 30)
    val WARM_OPTIONS = listOf(40, 35, 30, 25)
    val HOT_OPTIONS = listOf(30, 25, 24, 20)

    /** The phone's cut of CPU6 is at 52.8 °C on the common scale ([CutPoint]); a little under it leaves room for a sudden heavy scene. */
    const val HOLD_AT_DEFAULT = 52.3
    val HOLD_MIN_OPTIONS = listOf(14, 16, 18, 20, 24)
    val HOLD_MAX_OPTIONS = listOf(24, 30, 40, 60)

    data class Settings(
        val enabled: Boolean = false,
        /** 0 = no limit of its own. */
        val coolFps: Int = 0,
        val warmFps: Int = 30,
        val hotFps: Int = 25,
        val startAt: Double = 50.5,
        /** Hold one board temperature instead of the three steps ([HeatHold]). */
        val hold: Boolean = false,
        val holdAt: Double = HOLD_AT_DEFAULT,
        val holdMin: Int = 16,
        val holdMax: Int = 30,
        /** Hold: let the frame rate that earlier play showed to be sustainable guide the limit. */
        val learn: Boolean = true,
    ) {
        val hotAt: Double get() = startAt + 1.0
        val coolBelow: Double get() = startAt - 1.0
    }

    enum class Level(val label: String) { COOL("Cool"), WARM("Warm"), HOT("Hot") }

    fun fpsFor(s: Settings, level: Level): Int = when (level) {
        Level.COOL -> s.coolFps
        Level.WARM -> s.warmFps
        Level.HOT -> s.hotFps
    }

    /** The lower of the user's own limit and the heat limit; 0 = no limit on either side. */
    @JvmStatic
    fun lower(userFps: Int, heatFps: Int): Int = when {
        heatFps <= 0 -> userFps
        userFps <= 0 -> heatFps
        else -> minOf(userFps, heatFps)
    }

    class Governor {
        var level = Level.COOL
            private set
        private var since = Double.NEGATIVE_INFINITY

        /** [t] seconds on any steady clock, [boardC] the board sensor (null = not readable, the level is kept). */
        fun update(t: Double, boardC: Double?, s: Settings): Level {
            if (boardC == null) return level
            val held = t - since >= UP_HOLD_S
            val next = when {
                boardC >= s.hotAt -> Level.HOT
                level == Level.COOL && boardC >= s.startAt -> Level.WARM
                // Straight to Cool after a long pause: going through Warm took another 20 s of a limit for nothing.
                level == Level.HOT && boardC <= s.coolBelow && held -> Level.COOL
                level == Level.HOT && boardC <= s.startAt && held -> Level.WARM
                level == Level.WARM && boardC <= s.coolBelow && held -> Level.COOL
                else -> level
            }
            if (next != level) {
                level = next
                since = t
            }
            return level
        }
    }
}
