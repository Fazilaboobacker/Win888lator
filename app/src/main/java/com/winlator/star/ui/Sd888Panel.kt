package com.winlator.star.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.winlator.star.sd888.CoreTurns
import com.winlator.star.sd888.HeatLimit
import com.winlator.star.sd888.Sd888Prefs
import com.winlator.star.sd888.Sd888Session
import com.winlator.star.sd888.Sd888Settings
import com.winlator.star.sd888.WfgSize
import java.util.Locale
import kotlin.math.roundToInt

/** The controls [Sd888Panel] is built from, so the Classic drawer and the Deck / Lab menu each keep their own look. */
internal interface Sd888Ui {
    @Composable fun Group(title: String, content: @Composable () -> Unit)
    @Composable fun Toggle(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit)
    @Composable fun Choice(title: String, hint: String?, options: List<String>, selected: Int, onPick: (Int) -> Unit)
    @Composable fun Number(title: String, hint: String?, value: Float, range: ClosedFloatingPointRange<Float>,
                           step: Float, format: (Float) -> String, onPick: (Float) -> Unit)
    @Composable fun Note(text: String)
    @Composable fun Action(title: String, hint: String?, label: String, onClick: () -> Unit)
}

/**
 * The in-game menu's Snapdragon 888 options: core turns, heat FPS limit, WFG's limits and picture size, and the log.
 * Saved for every game, applied at once. "Prepare shaders before every start" is in the game's own settings (Caches).
 */
@Composable
internal fun Sd888Panel(ui: Sd888Ui) {
    val context = LocalContext.current
    val s by Sd888Prefs.settings.collectAsState()
    val now by Sd888Session.status.collectAsState()
    fun save(next: Sd888Settings) = Sd888Prefs.save(context, next)
    fun degrees(v: Float) = "%.1f °C".format(Locale.US, v)
    fun half(v: Float) = (v * 2).roundToInt() / 2.0

    if (s != s.recommended()) ui.Group("Quick setup") {
        ui.Action("Recommended settings", "Turns on core turns, a heat limit that holds the board at " +
            "${degrees(HeatLimit.HOLD_AT_DEFAULT.toFloat())}, even frames and WFG at the game's size. You can change each one below.",
            "Use them") { save(s.recommended()) }
    }

    ui.Group("Core turns") {
        ui.Toggle("Core turns", "As the phone warms up, three fast cores work and one rests, taking turns. " +
            "Wine's background services stay on the small cores.", s.coreTurns) { save(s.copy(coreTurns = it)) }
        if (s.coreTurns) {
            ui.Number("Length of a turn", null, s.turnSeconds.toFloat(), 4f..60f, 2f, { "${it.roundToInt()} s" }) {
                save(s.copy(turnSeconds = it.roundToInt()))
            }
            ui.Number("Turns start at (board)", null, s.turnsAt.toFloat(), 40f..56f, 0.5f, ::degrees) {
                save(s.copy(turnsAt = half(it)))
            }
            ui.Number("Fastest core (X1) stays out from", null, s.primeOutAt.toFloat(), 40f..56f, 0.5f, ::degrees) {
                save(s.copy(primeOutAt = half(it)))
            }
            ui.Note(now.turnsProblem ?: buildString {
                append("Now: board ").append(now.boardC?.let { degrees(it.toFloat()) } ?: "–").append(", ")
                append(now.phase.label)
                now.resting?.let { append(", CPU$it rests") }
                val off = now.phoneOff
                if (off != null && off.isNotEmpty()) append(". The phone itself switched off CPU${off.sorted().joinToString("+")}")
                append(if (now.game != null) ". Game: ${now.game}" else ". Waiting for the game's process")
            })
            if (now.running && now.phoneOff == null)
                ui.Note("This phone doesn't let the app see which cores it switched off itself.")
        }
    }

    ui.Group("Heat FPS limit") {
        ui.Toggle("Heat FPS limit", "Lowers the game's real FPS as the phone warms up. The lower of this and the normal " +
            "FPS limit counts.", s.heat.enabled) { save(s.copy(heat = s.heat.copy(enabled = it))) }
        if (s.heat.enabled) {
            val h = s.heat
            fun fps(list: List<Int>) = list.map { if (it == 0) "None" else "$it" }
            ui.Choice("How", if (h.hold) "The limit moves by 1 FPS at a time and keeps the board just below the point where the " +
                "phone switches CPU6 off. It finds what today's heat allows." else "Three fixed limits, by board temperature.",
                listOf("Three steps", "Hold a temperature"), if (h.hold) 1 else 0) { save(s.copy(heat = h.copy(hold = it == 1))) }
            if (h.hold) {
                ui.Number("Hold the board at", "The phone switches CPU6 off from about 52.8 °C.", h.holdAt.toFloat(),
                    Sd888Settings.HOLD_AT_MIN.toFloat()..Sd888Settings.HOLD_AT_MAX.toFloat(), 0.1f, ::degrees) {
                    save(s.copy(heat = h.copy(holdAt = (it * 10).roundToInt() / 10.0)))
                }
                ui.Choice("Lowest FPS", null, fps(HeatLimit.HOLD_MIN_OPTIONS), HeatLimit.HOLD_MIN_OPTIONS.indexOf(h.holdMin)) {
                    save(s.copy(heat = h.copy(holdMin = HeatLimit.HOLD_MIN_OPTIONS[it])))
                }
                ui.Choice("Highest FPS", "While frame generation runs, the normal FPS limit is always on, so set that one at " +
                    "least as high.", fps(HeatLimit.HOLD_MAX_OPTIONS), HeatLimit.HOLD_MAX_OPTIONS.indexOf(h.holdMax)) {
                    save(s.copy(heat = h.copy(holdMax = HeatLimit.HOLD_MAX_OPTIONS[it])))
                }
            } else {
            ui.Choice("Start limiting at (board)", null, HeatLimit.START_OPTIONS.map { "%.1f°".format(Locale.US, it) },
                HeatLimit.START_OPTIONS.indexOf(h.startAt)) { save(s.copy(heat = h.copy(startAt = HeatLimit.START_OPTIONS[it]))) }
            ui.Choice("Cool (below %.1f°)".format(Locale.US, h.startAt),
                "While frame generation runs, the normal FPS limit is always on, so \"None\" still follows that one.",
                fps(HeatLimit.COOL_OPTIONS), HeatLimit.COOL_OPTIONS.indexOf(h.coolFps)) {
                save(s.copy(heat = h.copy(coolFps = HeatLimit.COOL_OPTIONS[it])))
            }
            ui.Choice("Warm (from %.1f°)".format(Locale.US, h.startAt), null,
                fps(HeatLimit.WARM_OPTIONS), HeatLimit.WARM_OPTIONS.indexOf(h.warmFps)) {
                save(s.copy(heat = h.copy(warmFps = HeatLimit.WARM_OPTIONS[it])))
            }
            ui.Choice("Hot (from %.1f°)".format(Locale.US, h.hotAt), null,
                fps(HeatLimit.HOT_OPTIONS), HeatLimit.HOT_OPTIONS.indexOf(h.hotFps)) {
                save(s.copy(heat = h.copy(hotFps = HeatLimit.HOT_OPTIONS[it])))
            }
            if (minOf(h.warmFps, h.hotFps) < s.wfgStop)
                ui.Note("WFG stops below ${s.wfgStop} FPS, so a limit under that also stops frame generation.")
            }
            ui.Note(when {
                now.boardC == null -> "This phone doesn't let the app read its board temperature, so the " +
                    (if (h.hold) "highest" else "Cool") + " limit stays on."
                now.testing -> "Test: limit drops to ${HeatLimit.TEST_FPS} for ${HeatLimit.TEST_LENGTH_S.roundToInt()} s."
                else -> "Now: " + (if (h.hold) "" else "${now.heatLevel.label}, ") + (if (now.heatFps == 0) "no limit" else "${now.heatFps} FPS") +
                    " (board ${degrees(now.boardC!!.toFloat())})"
            })
            ui.Action("Test", "Close the menu after tapping: ${HeatLimit.TEST_DELAY_S.roundToInt()} s later the game should " +
                "drop to ${HeatLimit.TEST_FPS} FPS for ${HeatLimit.TEST_LENGTH_S.roundToInt()} s.", "Test the limit") { Sd888Session.requestTest() }
        }
    }

    ui.Group("WFG") {
        ui.Toggle("Even frames", "WFG makes a picture for every refresh of the screen, for the exact moment it is shown, so " +
            "any FPS moves as evenly as 60. The 2x / 3x / 4x choice then has no effect. Controls feel about 0.03 s later than " +
            "with 2x. X11 display only.", s.wfgEven) { save(s.copy(wfgEven = it)) }
        ui.Number("Stop below", null, s.wfgStop.toFloat(), 10f..24f, 1f, { "${it.roundToInt()} FPS" }) {
            val stop = it.roundToInt()
            save(s.copy(wfgStop = stop, wfgStart = maxOf(s.wfgStart, stop + Sd888Settings.WFG_GAP)))
        }
        ui.Number("Start again at", "The game's real FPS. Start stays at least 2 above stop. Original: 20 and 24. " +
            "Lower = smoother look in slow scenes, but fast turns look warped and controls feel no faster.",
            s.wfgStart.toFloat(), 12f..30f, 1f, { "${it.roundToInt()} FPS" }) { save(s.copy(wfgStart = it.roundToInt())) }
        if (s.wfgStartInForce != s.wfgStart || s.wfgStopInForce != s.wfgStop)
            ui.Note("Now ${s.wfgStopInForce} and ${s.wfgStartInForce}, so WFG keeps running at the heat limit's lowest FPS.")
        ui.Choice("Picture size", when (s.wfgSize) {
            WfgSize.FULL -> "Full: WFG works at the size of the screen. Sharpest, most GPU work."
            WfgSize.GAME -> "Game: WFG works at the game's own size and the result is enlarged. Less GPU work."
            WfgSize.HALF -> "Half: only the generated frames are half size. Less GPU work, but the picture may shimmer."
        }, listOf("Full", "Game", "Half"), s.wfgSize.ordinal) { save(s.copy(wfgSize = WfgSize.entries[it])) }
    }

    ui.Group("Log") {
        ui.Toggle("Log without core turns and heat limit", "The log runs by itself while either of them is on. Turn this " +
            "on to record a run without them, to compare.", s.logAlways) { save(s.copy(logAlways = it)) }
        ui.Note(if (now.logPath.isEmpty()) "Saved in Download/Win888lator. Nothing is sent anywhere." else "Writing ${now.logPath}")
    }
}

/** WFG's "Even frames" is on: any FPS fits the screen, so the advice on limits and multipliers does not apply. */
@Composable
internal fun evenFramesOn(engine: String): Boolean {
    val s by Sd888Prefs.settings.collectAsState()
    return engine == "wfg" && s.wfgEven
}
