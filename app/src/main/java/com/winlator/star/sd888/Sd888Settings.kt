package com.winlator.star.sd888

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Size WFG works at: the whole panel, the game's own size (enlarged afterwards), or half-size generated frames. */
enum class WfgSize { FULL, GAME, HALF }

/**
 * The Snapdragon 888 options of the in-game menu (docs/SD888.md). One set for every game. Everything is off by
 * default and WFG starts with its own limits.
 */
data class Sd888Settings(
    /** Core turns: one fast core rests while the others work ([CoreTurns]). */
    val coreTurns: Boolean = false,
    val turnSeconds: Int = 10,
    /** Board temperature (°C) at which the turns start. */
    val turnsAt: Double = 50.0,
    /** Board temperature (°C) from which the fastest core stays out. */
    val primeOutAt: Double = 51.5,
    val heat: HeatLimit.Settings = HeatLimit.Settings(),
    val wfgStop: Int = WFG_STOP_DEFAULT,
    val wfgStart: Int = WFG_START_DEFAULT,
    val wfgSize: WfgSize = WfgSize.FULL,
    /** WFG makes a frame for every refresh of the screen, at the moment it is shown (cpp/winlator/wfg/fg_timeline.h). */
    val wfgEven: Boolean = false,
    /** Write the log even while core turns and the heat limit are off (a run to compare with). */
    val logAlways: Boolean = false,
) {
    val logging: Boolean get() = coreTurns || heat.enabled || logAlways

    /** The rates WFG really gets. A held limit may go down to its lowest FPS, and WFG has to keep running there. */
    val wfgStartInForce: Int get() = if (heat.enabled && heat.hold) minOf(wfgStart, heat.holdMin - 1) else wfgStart
    val wfgStopInForce: Int get() = minOf(wfgStop, wfgStartInForce - WFG_GAP)

    /** What the logs so far say works best on the Xperia 1 III. Times, temperatures and the log switch stay as they are. */
    fun recommended(): Sd888Settings = copy(
        coreTurns = true,
        heat = heat.copy(enabled = true, hold = true, holdAt = HeatLimit.HOLD_AT_DEFAULT, holdMin = 16, holdMax = 30),
        wfgEven = true,
        wfgSize = WfgSize.GAME,
    )

    /** Values the rest of the code can rely on, whatever was stored or picked. */
    fun checked(): Sd888Settings {
        val stop = wfgStop.coerceIn(WFG_STOP_MIN, WFG_STOP_MAX)
        return copy(
            turnSeconds = turnSeconds.coerceIn(TURN_MIN, TURN_MAX),
            turnsAt = turnsAt.coerceIn(TEMP_MIN, TEMP_MAX),
            primeOutAt = primeOutAt.coerceIn(TEMP_MIN, TEMP_MAX),
            wfgStop = stop,
            wfgStart = wfgStart.coerceIn(stop + WFG_GAP, WFG_START_MAX),
            heat = heat.copy(
                holdAt = heat.holdAt.coerceIn(HOLD_AT_MIN, HOLD_AT_MAX),
                holdMin = heat.holdMin.coerceIn(10, 60),
                holdMax = heat.holdMax.coerceIn(10, 120),
            ),
        )
    }

    companion object {
        const val WFG_STOP_DEFAULT = 20
        const val WFG_START_DEFAULT = 24
        const val WFG_STOP_MIN = 10
        const val WFG_STOP_MAX = 24
        const val WFG_START_MAX = 30
        /** Start stays at least this far above stop, so WFG does not flicker on and off. */
        const val WFG_GAP = 2
        const val TURN_MIN = 4
        const val TURN_MAX = 60
        const val TEMP_MIN = 40.0
        const val TEMP_MAX = 56.0
        const val HOLD_AT_MIN = 45.0
        const val HOLD_AT_MAX = 53.5
    }
}

/** Keeps [Sd888Settings] in the app's own preferences and tells the running session about changes. */
object Sd888Prefs {
    private const val FILE = "sd888"
    private val _settings = MutableStateFlow(Sd888Settings())
    val settings: StateFlow<Sd888Settings> = _settings
    private var loaded = false

    @JvmStatic
    @Synchronized
    fun load(context: Context): Sd888Settings {
        if (!loaded) {
            val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val d = Sd888Settings()
            fun dbl(key: String, def: Double) = p.getString(key, null)?.toDoubleOrNull() ?: def
            _settings.value = Sd888Settings(
                coreTurns = p.getBoolean("coreTurns", d.coreTurns),
                turnSeconds = p.getInt("turnSeconds", d.turnSeconds),
                turnsAt = dbl("turnsAt", d.turnsAt),
                primeOutAt = dbl("primeOutAt", d.primeOutAt),
                heat = HeatLimit.Settings(
                    enabled = p.getBoolean("heatLimit", d.heat.enabled),
                    coolFps = p.getInt("heatCoolFps", d.heat.coolFps),
                    warmFps = p.getInt("heatWarmFps", d.heat.warmFps),
                    hotFps = p.getInt("heatHotFps", d.heat.hotFps),
                    startAt = dbl("heatStartAt", d.heat.startAt),
                    hold = p.getBoolean("heatHold", d.heat.hold),
                    holdAt = dbl("heatHoldAt", d.heat.holdAt),
                    holdMin = p.getInt("heatHoldMin", d.heat.holdMin),
                    holdMax = p.getInt("heatHoldMax", d.heat.holdMax),
                ),
                wfgStop = p.getInt("wfgStop", d.wfgStop),
                wfgStart = p.getInt("wfgStart", d.wfgStart),
                wfgSize = runCatching { WfgSize.valueOf(p.getString("wfgSize", null) ?: "") }.getOrDefault(d.wfgSize),
                wfgEven = p.getBoolean("wfgEven", d.wfgEven),
                logAlways = p.getBoolean("logAlways", d.logAlways),
            ).checked()
            loaded = true
        }
        return _settings.value
    }

    @JvmStatic
    @Synchronized
    fun save(context: Context, next: Sd888Settings) {
        val before = load(context)
        val s = next.checked()
        if (s == before) return
        _settings.value = s
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("coreTurns", s.coreTurns)
            .putInt("turnSeconds", s.turnSeconds)
            .putString("turnsAt", s.turnsAt.toString())
            .putString("primeOutAt", s.primeOutAt.toString())
            .putBoolean("heatLimit", s.heat.enabled)
            .putInt("heatCoolFps", s.heat.coolFps)
            .putInt("heatWarmFps", s.heat.warmFps)
            .putInt("heatHotFps", s.heat.hotFps)
            .putString("heatStartAt", s.heat.startAt.toString())
            .putBoolean("heatHold", s.heat.hold)
            .putString("heatHoldAt", s.heat.holdAt.toString())
            .putInt("heatHoldMin", s.heat.holdMin)
            .putInt("heatHoldMax", s.heat.holdMax)
            .putInt("wfgStop", s.wfgStop)
            .putInt("wfgStart", s.wfgStart)
            .putString("wfgSize", s.wfgSize.name)
            .putBoolean("wfgEven", s.wfgEven)
            .putBoolean("logAlways", s.logAlways)
            .apply()
        Sd888Session.onSettingsChanged(before, s)
    }
}
