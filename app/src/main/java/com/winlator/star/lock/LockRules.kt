package com.winlator.star.lock

import android.view.KeyEvent

/** The lock screen's decisions, without any Android state, so they can be tested. */
internal object LockRules {
    enum class Circle { OFF, TAP, HOLD }

    /** A flat controller must not lock anyone out: with the circle off, swiping always works. */
    fun swipeOn(swipe: Boolean, circle: Circle): Boolean = swipe || circle == Circle.OFF

    /** Whether the screen going off puts the lock screen up. Only the home app may open a screen from the background. */
    fun show(on: Boolean, isHome: Boolean, inCall: Boolean): Boolean = on && isHome && !inCall

    /**
     * Android says "the user is present": the finger was read or the PIN was typed, so ours goes too. A phone without a
     * PIN says the same at every wake-up, which means nothing there.
     */
    fun openedByPhone(locked: Boolean, hasPin: Boolean): Boolean = locked && hasPin

    /** A swipe of [up] px on a screen [height] px high, let go at [speed] px/s upwards. */
    fun swipeOpens(up: Float, height: Float, speed: Float, density: Float): Boolean =
        up > height * 0.22f || (up > 28f * density && speed > 900f * density)

    /** The button a D-pad or a trigger that only reports an axis stands for, or 0. */
    fun axisKey(hatX: Float, hatY: Float, left: Float, right: Float): Int = when {
        hatY < -0.5f -> KeyEvent.KEYCODE_DPAD_UP
        hatY > 0.5f -> KeyEvent.KEYCODE_DPAD_DOWN
        hatX < -0.5f -> KeyEvent.KEYCODE_DPAD_LEFT
        hatX > 0.5f -> KeyEvent.KEYCODE_DPAD_RIGHT
        left > 0.7f -> KeyEvent.KEYCODE_BUTTON_L2
        right > 0.7f -> KeyEvent.KEYCODE_BUTTON_R2
        else -> 0
    }

    /** Which of a theme's [n] backgrounds the hour gets: four are dawn, day, dusk and night. */
    fun byHour(hour: Int, n: Int): Int = when {
        n <= 1 -> 0
        n == 4 -> when (hour) { in 5..8 -> 0; in 9..16 -> 1; in 17..19 -> 2; else -> 3 }
        else -> (hour * n / 24).coerceIn(0, n - 1)
    }

    /**
     * Whether the sideways picture is the other way round. [degrees] is how far the phone is turned clockwise from upright, or
     * less than 0 lying flat; in between and held upright it stays as it [was].
     */
    fun turned(degrees: Int, was: Boolean): Boolean = when (degrees) {
        in 50..130 -> true
        in 230..310 -> false
        else -> was
    }

    /** After this many times in a row that the lock screen did not stay up for a moment, it switches itself off. */
    const val MAX_FAILS = 3

    /** Buttons the user may not pick: Android or the lock screen itself needs them. */
    fun mayPick(key: Int): Boolean = key !in setOf(
        0, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_APP_SWITCH, KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_FOCUS,
    )

    fun keyName(key: Int): String = when (key) {
        KeyEvent.KEYCODE_BUTTON_A -> "A / ✕"
        KeyEvent.KEYCODE_BUTTON_B -> "B / ○"
        KeyEvent.KEYCODE_BUTTON_X -> "X / □"
        KeyEvent.KEYCODE_BUTTON_Y -> "Y / △"
        KeyEvent.KEYCODE_BUTTON_L1 -> "L1"
        KeyEvent.KEYCODE_BUTTON_R1 -> "R1"
        KeyEvent.KEYCODE_BUTTON_L2 -> "L2"
        KeyEvent.KEYCODE_BUTTON_R2 -> "R2"
        KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
        KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
        KeyEvent.KEYCODE_BUTTON_START -> "Start"
        KeyEvent.KEYCODE_BUTTON_SELECT -> "Select"
        KeyEvent.KEYCODE_BUTTON_MODE -> "Home"
        KeyEvent.KEYCODE_DPAD_UP -> "D-pad ↑"
        KeyEvent.KEYCODE_DPAD_DOWN -> "D-pad ↓"
        KeyEvent.KEYCODE_DPAD_LEFT -> "D-pad ←"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "D-pad →"
        in KeyEvent.KEYCODE_BUTTON_1..KeyEvent.KEYCODE_BUTTON_16 -> "Button ${key - KeyEvent.KEYCODE_BUTTON_1 + 1}"
        KeyEvent.KEYCODE_SPACE -> "Space"
        KeyEvent.KEYCODE_ENTER -> "Enter"
        in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A' + (key - KeyEvent.KEYCODE_A)).toString()
        else -> "Key $key"
    }
}
