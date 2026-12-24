package com.winlator.star.sd888

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Size WFG works at: the whole panel, the game's own size (enlarged afterwards), or half-size generated frames. */
enum class WfgSize { FULL, GAME, HALF }

/**
 * The Snapdragon 888 options of the in-game menu (docs/SD888.md). One set for every game, or a game's own. Everything is
 * off by default and WFG starts with its own limits.
 */
data class Sd888Settings(
    /** The ready-made set these options come from ([Profile]); CUSTOM once one of them was changed by hand. */
    val profile: Profile = Profile.CUSTOM,
    /** Smart cores: light threads leave the fast cores while the heavy ones have to wait ([ThreadPlacer]). */
    val smartCores: Boolean = false,
    /** GPU saver: the lowest GPU clock while it is enough for the FPS limit ([GpuSaver]). */
    val gpuSaver: Boolean = false,
    /** Find the sensor and temperature of the phone's own cut ([CutPoint]) instead of always using the usual values. */
    val phoneCut: Boolean = true,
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
    val logging: Boolean get() = coreTurns || heat.enabled || smartCores || gpuSaver || logAlways

    /** The rates WFG really gets. A held limit may go down to its lowest FPS, and WFG has to keep running there. */
    val wfgStartInForce: Int get() = if (heat.enabled && heat.hold) minOf(wfgStart, heat.holdMin - 1) else wfgStart
    val wfgStopInForce: Int get() = minOf(wfgStop, wfgStartInForce - WFG_GAP)

    /** Values the rest of the code can rely on, whatever was stored or picked. */
    fun checked(): Sd888Settings {
        val stop = wfgStop.coerceIn(WFG_STOP_MIN, WFG_STOP_MAX)
        val ok = copy(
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
        // Changed by hand: no longer that profile.
        return if (ok.profile.apply(ok) == ok) ok else ok.copy(profile = Profile.CUSTOM)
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

/**
 * Keeps [Sd888Settings] in the app's own preferences and tells the running session about changes. There is one set for
 * every game. A game can have its own instead ([setOwn]); then changes made while it runs count for that game only.
 */
object Sd888Prefs {
    private const val FILE = "sd888"
    private const val OWN = "own"
    private val _settings = MutableStateFlow(Sd888Settings())
    val settings: StateFlow<Sd888Settings> = _settings
    private val _own = MutableStateFlow(false)
    /** The running game has its own set. */
    val own: StateFlow<Boolean> = _own
    private var loaded = false
    /** The running game's part of the file, "" = none. */
    private var game = ""

    private fun file(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val prefix: String get() = if (_own.value) game else ""

    @JvmStatic
    @Synchronized
    fun load(context: Context): Sd888Settings {
        if (!loaded) {
            _settings.value = read(file(context), prefix)
            loaded = true
        }
        return _settings.value
    }

    /** A session starts: use the game's own set when it has one. [name] null or empty = a container without a game. */
    @Synchronized
    fun openGame(context: Context, name: String?): Sd888Settings {
        game = if (name.isNullOrBlank()) "" else "g" + Integer.toHexString(name.trim().hashCode()) + "."
        _own.value = game.isNotEmpty() && file(context).getBoolean(game + OWN, false)
        loaded = false
        return load(context)
    }

    val hasGame: Boolean get() = game.isNotEmpty()

    /** Gives the running game its own set, a copy of what is in force, or takes it away again. */
    @Synchronized
    fun setOwn(context: Context, on: Boolean) {
        if (game.isEmpty() || on == _own.value) return
        val before = load(context)
        val edit = file(context).edit().putBoolean(game + OWN, on)
        if (on) write(edit, game, before)
        edit.apply()
        _own.value = on
        if (!on) {
            _settings.value = read(file(context), "")
            Sd888Session.onSettingsChanged()
        }
    }

    @JvmStatic
    @Synchronized
    fun save(context: Context, next: Sd888Settings) {
        val before = load(context)
        val s = next.checked()
        if (s == before) return
        _settings.value = s
        file(context).edit().also { write(it, prefix, s) }.apply()
        Sd888Session.onSettingsChanged()
    }

    /** The running game's keys start with this, "" = no game. A session keeps it: the next game may open before it has ended. */
    internal val gameKeys: String get() = game

    /** What the sessions taught the app ([FpsCost], [CutPoint], [HeatBudget]). "" = nothing. */
    internal fun learned(context: Context, key: String): String = file(context).getString(key, null).orEmpty()

    internal fun learn(context: Context, key: String, value: String) = file(context).edit().putString(key, value).apply()

    private fun read(p: SharedPreferences, at: String): Sd888Settings {
        val d = Sd888Settings()
        fun bool(key: String, def: Boolean) = p.getBoolean(at + key, def)
        fun int(key: String, def: Int) = p.getInt(at + key, def)
        fun dbl(key: String, def: Double) = p.getString(at + key, null)?.toDoubleOrNull() ?: def
        return Sd888Settings(
            profile = runCatching { Profile.valueOf(p.getString(at + "profile", null) ?: "") }.getOrDefault(d.profile),
            smartCores = bool("smartCores", d.smartCores),
            gpuSaver = bool("gpuSaver", d.gpuSaver),
            phoneCut = bool("phoneCut", d.phoneCut),
            coreTurns = bool("coreTurns", d.coreTurns),
            turnSeconds = int("turnSeconds", d.turnSeconds),
            turnsAt = dbl("turnsAt", d.turnsAt),
            primeOutAt = dbl("primeOutAt", d.primeOutAt),
            heat = HeatLimit.Settings(
                enabled = bool("heatLimit", d.heat.enabled),
                coolFps = int("heatCoolFps", d.heat.coolFps),
                warmFps = int("heatWarmFps", d.heat.warmFps),
                hotFps = int("heatHotFps", d.heat.hotFps),
                startAt = dbl("heatStartAt", d.heat.startAt),
                hold = bool("heatHold", d.heat.hold),
                holdAt = dbl("heatHoldAt", d.heat.holdAt),
                holdMin = int("heatHoldMin", d.heat.holdMin),
                holdMax = int("heatHoldMax", d.heat.holdMax),
                learn = bool("heatLearn", d.heat.learn),
            ),
            wfgStop = int("wfgStop", d.wfgStop),
            wfgStart = int("wfgStart", d.wfgStart),
            wfgSize = runCatching { WfgSize.valueOf(p.getString(at + "wfgSize", null) ?: "") }.getOrDefault(d.wfgSize),
            wfgEven = bool("wfgEven", d.wfgEven),
            logAlways = bool("logAlways", d.logAlways),
        ).checked()
    }

    private fun write(e: SharedPreferences.Editor, at: String, s: Sd888Settings) {
        e.putString(at + "profile", s.profile.name)
            .putBoolean(at + "smartCores", s.smartCores)
            .putBoolean(at + "gpuSaver", s.gpuSaver)
            .putBoolean(at + "phoneCut", s.phoneCut)
            .putBoolean(at + "coreTurns", s.coreTurns)
            .putInt(at + "turnSeconds", s.turnSeconds)
            .putString(at + "turnsAt", s.turnsAt.toString())
            .putString(at + "primeOutAt", s.primeOutAt.toString())
            .putBoolean(at + "heatLimit", s.heat.enabled)
            .putInt(at + "heatCoolFps", s.heat.coolFps)
            .putInt(at + "heatWarmFps", s.heat.warmFps)
            .putInt(at + "heatHotFps", s.heat.hotFps)
            .putString(at + "heatStartAt", s.heat.startAt.toString())
            .putBoolean(at + "heatHold", s.heat.hold)
            .putString(at + "heatHoldAt", s.heat.holdAt.toString())
            .putInt(at + "heatHoldMin", s.heat.holdMin)
            .putInt(at + "heatHoldMax", s.heat.holdMax)
            .putBoolean(at + "heatLearn", s.heat.learn)
            .putInt(at + "wfgStop", s.wfgStop)
            .putInt(at + "wfgStart", s.wfgStart)
            .putString(at + "wfgSize", s.wfgSize.name)
            .putBoolean(at + "wfgEven", s.wfgEven)
            .putBoolean(at + "logAlways", s.logAlways)
    }
}
