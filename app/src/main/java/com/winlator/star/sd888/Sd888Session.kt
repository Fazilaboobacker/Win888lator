package com.winlator.star.sd888

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.winlator.star.core.ProcessHelper
import com.winlator.star.perf.CpuTopology
import com.winlator.star.widget.HudMetrics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Runs the Snapdragon 888 options while a game plays: reads the board sensor every [TICK_MS], gives the fast cores
 * their turns, sets the heat FPS limit and writes the log. No root and no helper app: the game's processes belong to
 * this app, so it may choose their cores.
 */
object Sd888Session {
    private const val TAG = "Sd888"
    const val TICK_MS = 2000L
    private const val SCAN_S = 10.0
    private const val THREADS_S = 30.0

    /** What the session needs from the game screen. Called on the worker thread unless noted. */
    interface Host {
        /** False while the game is paused in the background: nothing is moved or logged then. */
        fun playing(): Boolean
        fun realFps(): Float
        /** Frames on screen, generated ones included. */
        fun shownFps(): Float
        /** The user's own core choice for the game as a mask, 0 = all cores. */
        fun allowedCores(): Int
        /** The game's FPS limit that is in force (0 = none). */
        fun fpsLimit(): Int
        /** The heat limit changed; [heatFps] returns the new one. */
        fun onHeatLimit()
        /** The WFG options changed. UI thread. */
        fun onWfgOptions(s: Sd888Settings)
        /** Every [TICK_MS] while the game plays. */
        fun onTick()
    }

    data class Status(
        val running: Boolean = false,
        val boardC: Double? = null,
        val sensor: String? = null,
        val phase: CoreTurns.Phase = CoreTurns.Phase.ALL,
        val resting: Int? = null,
        /** Null = this phone doesn't let the app see it. */
        val phoneOff: Set<Int>? = null,
        val game: String? = null,
        /** Why core turns can't work here, or null. */
        val turnsProblem: String? = null,
        val heatLevel: HeatLimit.Level = HeatLimit.Level.COOL,
        val heatFps: Int = 0,
        val testing: Boolean = false,
        val logPath: String = "",
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private val wake = Object()
    /** Guards who the worker is, and what it shares ([ifCurrent]). */
    private val gate = Any()
    @Volatile private var worker: Thread? = null
    @Volatile private var host: Host? = null
    @Volatile private var heat = 0
    @Volatile private var moving = false
    @Volatile private var testAt = 0L

    /** The heat limit in force, 0 = none. */
    @JvmStatic
    fun heatFps(): Int = heat

    /** True while core turns decide the game's cores, so the app's own affinity keeper stays out of the way. */
    @JvmStatic
    fun holdsAffinity(): Boolean = moving

    @JvmStatic
    fun start(context: Context, h: Host) = synchronized(gate) {
        stop()
        val app = context.applicationContext
        Sd888Prefs.load(app)
        host = h
        // Set before it starts: the loop runs for as long as it is the current worker.
        val w = Thread({ run(app, h) }, "sd888").apply { isDaemon = true }
        worker = w
        w.start()
    }

    @JvmStatic
    fun stop(): Unit = synchronized(gate) {
        host = null
        val w = worker ?: return
        worker = null
        w.interrupt()
        heat = 0
        moving = false
        testAt = 0L
        _status.value = Status()
    }

    fun requestTest() {
        testAt = SystemClock.elapsedRealtime()
        wakeUp()
    }

    internal fun onSettingsChanged(before: Sd888Settings, now: Sd888Settings) {
        if (before.wfgStopInForce != now.wfgStopInForce || before.wfgStartInForce != now.wfgStartInForce ||
            before.wfgSize != now.wfgSize || before.wfgEven != now.wfgEven) host?.onWfgOptions(now)
        wakeUp()
    }

    private fun wakeUp() = synchronized(wake) { wake.notifyAll() }

    /**
     * Changes what the rest of the app sees, unless this worker is no longer the session's: one that is just ending
     * would otherwise set the limit, or the hold on the cores, again after [stop] has cleared them for the next game.
     */
    private inline fun ifCurrent(change: () -> Unit): Boolean = synchronized(gate) {
        (worker === Thread.currentThread()).also { if (it) change() }
    }

    private fun detectCores(): CoreTurns.Cores {
        val ratings = CpuTopology.readCoreRatings()
        val fast = CpuTopology.bigCoreIndices(ratings).toSet()
        return CoreTurns.cores(ratings) { it in fast }
    }

    private fun run(app: Context, h: Host) {
        val sensors = PhoneSensors()
        val cores = detectCores()
        val metrics = HudMetrics(app)
        val turns = Mover(cores)
        val heatGov = HeatLimit.Governor()
        var holdGov = HeatHold()
        val middle = cores.fast.lastOrNull()        // the fast cores but the fastest one share a clock
        var log: Sd888Log? = null
        val threads = ThreadLoad()
        var threadsAt = Double.NEGATIVE_INFINITY
        var loggedSettings: Sd888Settings? = null
        var lastOff: Set<Int>? = null
        val began = SystemClock.elapsedRealtime()
        Log.i(TAG, "session: ${cores.count} cores, fast ${cores.fast}, board sensor ${sensors.board?.first ?: "not readable"}")
        try {
            // Not isInterrupted: a core change that is interrupted swallows the flag.
            while (worker === Thread.currentThread()) {
                val s = Sd888Prefs.settings.value
                val nowMs = SystemClock.elapsedRealtime()
                val t = (nowMs - began) / 1000.0
                if (h.playing()) {
                    val events = ArrayList<String>()
                    val board = sensors.boardC()
                    val off = sensors.coresOff()
                    if (off != null && lastOff != null && off != lastOff) {
                        (off - lastOff!!).sorted().forEach { events += "phone switched off CPU$it" }
                        (lastOff!! - off).sorted().forEach { events += "phone switched on CPU$it" }
                    }
                    if (off != null) lastOff = off

                    // Heat FPS limit.
                    val level = heatGov.update(t, board, s.heat)
                    val testMs = if (testAt == 0L) -1L else nowMs - testAt
                    val testing = s.heat.enabled && testMs >= HeatLimit.TEST_DELAY_S * 1000 &&
                        testMs < (HeatLimit.TEST_DELAY_S + HeatLimit.TEST_LENGTH_S) * 1000
                    if (testMs >= (HeatLimit.TEST_DELAY_S + HeatLimit.TEST_LENGTH_S) * 1000) testAt = 0L
                    val realFps = h.realFps()
                    if (!s.heat.enabled || !s.heat.hold) holdGov = HeatHold()
                    val steady = if (s.heat.enabled && s.heat.hold && !testing) holdGov.update(t, board,
                        off.orEmpty().any { it in cores.fast && it != cores.prime }, realFps, s.heat) else 0
                    val want = when {
                        !s.heat.enabled -> 0
                        testing -> HeatLimit.TEST_FPS
                        s.heat.hold -> steady
                        else -> HeatLimit.fpsFor(s.heat, level)
                    }
                    if (want != heat) {
                        if (!ifCurrent { heat = want }) break
                        events += if (want == 0) "heat limit off" else "heat limit $want" + if (testing) " (test)" else ""
                        h.onHeatLimit()
                    }

                    // Core turns.
                    turns.step(t, board, off.orEmpty(), s, h.allowedCores(), events)
                    val now = Status(true, board, sensors.board?.first, turns.phase, turns.resting, off,
                        turns.game?.exe, turns.problem(board), level, heat, testing || testMs in 0 until 10_000, log?.path.orEmpty())
                    if (!ifCurrent { moving = turns.holding; _status.value = now }) break
                    h.onTick()

                    if (s.logging) {
                        val file = log ?: Sd888Log(app).also {
                            log = it
                            it.line("# Win888lator core log. Times in seconds since the game screen started.")
                            it.line("# cores=${cores.count} fast=${cores.fast.joinToString("+")} " +
                                "board_sensor=${sensors.board?.first ?: "not readable"} " +
                                "phone_core_state=${if (off == null) "not readable" else "readable"}")
                            it.line(LogRow.HEADER)
                            events += "log started"
                        }
                        if (s != loggedSettings) {
                            events += "settings: " + describe(s)
                            loggedSettings = s
                        }
                        if (t - threadsAt >= THREADS_S) {
                            threadsAt = t
                            (turns.game ?: WineProcesses.game(WineProcesses.list()))?.let { g -> threads.look(g.pid, t)?.let { events += it } }
                        }
                        val power = metrics.getBattery(false)
                        val battery = metrics.collectBattery()
                        file.line(LogRow(t, board, if (s.coreTurns) turns.phase.name else "OFF", turns.resting, off,
                            turns.coresText(), realFps, h.shownFps(),
                            if (!s.heat.enabled) "OFF" else if (s.heat.hold) "HOLD" else level.name, h.fpsLimit(),
                            power.watts, middle?.let(sensors::clockMhz), middle?.let(sensors::clockLimitMhz),
                            metrics.gpuClockMhz, battery.percent, battery.tempC, power.charging,
                            events.joinToString("; ")).csv())
                        ifCurrent { _status.value = now.copy(logPath = file.path) }
                    } else if (log != null) {
                        log?.close()
                        log = null
                        loggedSettings = null
                    }
                }
                synchronized(wake) { wake.wait(TICK_MS) }
            }
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            Log.w(TAG, "stopped", e)
            if (turns.holding) runCatching { turns.release(h.allowedCores()) }
            if (ifCurrent { moving = false; heat = 0 }) runCatching { h.onHeatLimit() }
        } finally {
            log?.close()
        }
    }

    internal fun describe(s: Sd888Settings): String =
        "core turns ${if (s.coreTurns) "on" else "off"} (${s.turnSeconds} s, from ${s.turnsAt} C, fastest core out from ${s.primeOutAt} C), " +
            "heat limit ${if (s.heat.enabled) "on" else "off"} " +
            (if (s.heat.hold) "(hold ${s.heat.holdAt} C, ${s.heat.holdMin}-${s.heat.holdMax})"
            else "(from ${s.heat.startAt} C, ${s.heat.coolFps}/${s.heat.warmFps}/${s.heat.hotFps})") +
            ", WFG stop ${s.wfgStopInForce} start ${s.wfgStartInForce} size ${s.wfgSize} even ${if (s.wfgEven) "on" else "off"}"

    /** Applies the turns to the game's threads and keeps Wine's light services on the small cores. Worker thread only. */
    private class Mover(private val cores: CoreTurns.Cores) {
        private val governor = CoreTurns.Governor()
        private val rotation = CoreTurns.Rotation()
        var phase = CoreTurns.Phase.ALL
            private set
        var resting: Int? = null
            private set
        var game: WineProcesses.Proc? = null
            private set
        var holding = false
            private set
        private var scannedAt = Double.NEGATIVE_INFINITY
        private var mask = 0
        private var maskPid = -1
        private var maskThreads = 0
        private var checkedAt = Double.NEGATIVE_INFINITY
        private val parked = HashMap<Int, Int>()    // light service pid -> threads when it was moved

        fun problem(board: Double?): String? = when {
            !cores.canTurn -> "This phone doesn't have four fast cores, so they can't take turns."
            board == null -> "This phone doesn't let the app read its board temperature."
            else -> null
        }

        fun coresText(): String =
            if (mask == 0) "" else (0 until cores.count).filter { mask and (1 shl it) != 0 }.joinToString("+")

        fun step(t: Double, board: Double?, off: Set<Int>, s: Sd888Settings, allowed: Int, events: MutableList<String>) {
            if (!s.coreTurns || !cores.canTurn) {
                if (holding) {
                    release(allowed)
                    events += "core turns stopped, all cores back"
                }
                phase = CoreTurns.Phase.ALL
                resting = null
                governor.reset()
                return
            }
            val before = phase
            phase = governor.update(t, board, s.turnsAt, s.primeOutAt)
            if (phase != before) events += "core turns: ${phase.label}"
            resting = rotation.resting(t, phase, cores, off, s.turnSeconds)

            val known = game
            if (known == null || ProcessHelper.getThreadCount(known.pid) < 0 || t - scannedAt >= SCAN_S) {
                scannedAt = t
                val all = WineProcesses.list()
                val found = WineProcesses.game(all)
                if (found != null && found.pid != known?.pid) events += "game process ${found.exe}"
                game = found
                park(WineProcesses.light(all))
            }
            holding = true
            val g = game ?: return
            val want = CoreTurns.gameMask(cores, resting, allowed)
            val threads = ProcessHelper.getThreadCount(g.pid)
            if (threads < 0) return
            // Again when the set changes, when the game starts threads, or when something else moved it.
            var due = want != mask || g.pid != maskPid || threads > maskThreads
            if (!due && t - checkedAt >= SCAN_S) {
                checkedAt = t
                val real = ProcessHelper.getProcessAffinityMask(g.pid)
                due = real != 0 && real != want
            }
            if (due && ProcessHelper.setLinuxAffinity(g.pid, want)) {
                mask = want
                maskPid = g.pid
                maskThreads = threads
                checkedAt = t
            } else if (due) {
                events += "could not move the game's threads"
            }
        }

        private fun park(light: List<WineProcesses.Proc>) {
            val small = CoreTurns.mask(cores.small)
            parked.keys.retainAll(light.map { it.pid }.toSet())
            for (p in light) {
                val threads = ProcessHelper.getThreadCount(p.pid)
                if (threads > (parked[p.pid] ?: 0) && ProcessHelper.setLinuxAffinity(p.pid, small)) parked[p.pid] = threads
            }
        }

        /** Everything back to the user's own choice of cores. */
        fun release(allowed: Int) {
            val full = CoreTurns.gameMask(cores, null, allowed)
            game?.let { ProcessHelper.setLinuxAffinity(it.pid, full) }
            // The services never had the game's cores to themselves: they go back to all of them.
            for (pid in parked.keys) ProcessHelper.setLinuxAffinity(pid, (1 shl cores.count) - 1)
            parked.clear()
            mask = 0
            maskPid = -1
            maskThreads = 0
            holding = false
        }
    }
}
