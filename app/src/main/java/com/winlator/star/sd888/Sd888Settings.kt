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
    /** Write the log even while core turns and the heat limit are off (a run to compare with). */
    val logAlways: Boolean = false,
) {
    val logging: Boolean get() = coreTurns || heat.enabled || logAlways

    /** Values the rest of the code can rely on, whatever was stored or picked. */
    fun checked(): Sd888Settings {
        val stop = wfgStop.coerceIn(WFG_STOP_MIN, WFG_STOP_MAX)
        return copy(
            turnSeconds = turnSeconds.coerceIn(TURN_MIN, TURN_MAX),
            turnsAt = turnsAt.coerceIn(TEMP_MIN, TEMP_MAX),
            primeOutAt = primeOutAt.coerceIn(TEMP_MIN, TEMP_MAX),
            wfgStop = stop,
            wfgStart = wfgStart.coerceIn(stop + WFG_GAP, WFG_START_MAX),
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
                ),
                wfgStop = p.getInt("wfgStop", d.wfgStop),
                wfgStart = p.getInt("wfgStart", d.wfgStart),
                wfgSize = runCatching { WfgSize.valueOf(p.getString("wfgSize", null) ?: "") }.getOrDefault(d.wfgSize),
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
            .putInt("wfgStop", s.wfgStop)
            .putInt("wfgStart", s.wfgStart)
            .putString("wfgSize", s.wfgSize.name)
            .putBoolean("logAlways", s.logAlways)
            .apply()
        Sd888Session.onSettingsChanged(before, s)
    }
}
