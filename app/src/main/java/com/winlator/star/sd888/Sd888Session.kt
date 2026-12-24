package com.winlator.star.sd888

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.winlator.star.core.ProcessHelper
import com.winlator.star.perf.CpuTopology
import com.winlator.star.perf.PerfGpuTurbo
import com.winlator.star.widget.HudMetrics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Runs the Snapdragon 888 options while a game plays: reads the heat sensors every [TICK_MS], gives the fast cores
 * their turns, places the game's threads, sets the heat FPS limit, holds the GPU's clock and writes the log. No root and
 * no helper app: the game's processes belong to this app, so it may choose their cores.
 */
object Sd888Session {
    private const val TAG = "Sd888"
    const val TICK_MS = 2000L
    private const val SCAN_S = 10.0
    private const val THREADS_S = 30.0
    private const val SAVE_S = 300.0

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
        /** The WFG options in force changed. */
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
        /** The phone's own cut: where it was found, and how far the board is below it now. */
        val cut: String = "",
        val belowCut: Double? = null,
        /** Watts the phone can lose today and usually, and the frame rate that makes in this game. Null = not known yet. */
        val budgetW: Double? = null,
        val usualW: Double? = null,
        val sustainable: Double? = null,
        val threadsOnSmall: Int = 0,
        val coresShort: Boolean = false,
        val gpuSaver: String = "",
        val shortOf: Shortage.Kind = Shortage.Kind.UNKNOWN,
    )

    /** The comparison of one option ([AbTest]) for the menu. */
    data class Comparison(val option: AbOption, val running: Boolean, val on: Boolean, val minutesLeft: Double, val verdict: String, val path: String = "")

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status
    private val _comparison = MutableStateFlow<Comparison?>(null)
    val comparison: StateFlow<Comparison?> = _comparison

    private val wake = Object()
    /** Guards who the worker is, and what it shares ([ifCurrent]). */
    private val gate = Any()
    @Volatile private var worker: Thread? = null
    @Volatile private var host: Host? = null
    @Volatile private var heat = 0
    @Volatile private var moving = false
    @Volatile private var testAt = 0L
    /** What the profile Auto or a comparison makes of the user's settings, null = they are in force as they are. */
    @Volatile private var forced: Sd888Settings? = null
    @Volatile private var wantTest: Pair<AbOption, Int>? = null
    @Volatile private var endTest = false
    private var wfgSent: List<Any>? = null

    /** The settings in force now. The rest of the app asks here, not [Sd888Prefs]. */
    @JvmStatic
    fun inForce(context: Context): Sd888Settings = forced ?: Sd888Prefs.load(context)

    /** The heat limit in force, 0 = none. */
    @JvmStatic
    fun heatFps(): Int = heat

    /** True while core turns decide the game's cores, so the app's own affinity keeper stays out of the way. */
    @JvmStatic
    fun holdsAffinity(): Boolean = moving

    /** [game]: the name its own settings and what it taught the app are kept under, null = none. */
    @JvmStatic
    fun start(context: Context, h: Host, game: String?) = synchronized(gate) {
        stop()
        val app = context.applicationContext
        Sd888Prefs.openGame(app, game)
        _comparison.value = null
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
        forced = null
        wantTest = null
        endTest = false
        wfgSent = null
        _status.value = Status()
        _comparison.value?.let { if (it.running) _comparison.value = it.copy(running = false) }
    }

    fun requestTest() {
        testAt = SystemClock.elapsedRealtime()
        wakeUp()
    }

    /** Compare [option] on and off while the game runs, 8 blocks of [minutes]. */
    fun startComparison(option: AbOption, minutes: Int) {
        wantTest = option to minutes
        wakeUp()
    }

    fun stopComparison() {
        endTest = true
        wakeUp()
    }

    internal fun onSettingsChanged() {
        if (forced == null) sendWfg(Sd888Prefs.settings.value)
        wakeUp()
    }

    private fun sendWfg(s: Sd888Settings) {
        val now = listOf(s.wfgStopInForce, s.wfgStartInForce, s.wfgSize, s.wfgEven)
        val h = synchronized(gate) {
            if (now == wfgSent) return
            wfgSent = now
            host
        }
        h?.onWfgOptions(s)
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

        val keys = Sd888Prefs.gameKeys
        val rules = ThermalRules.read()
        val zones = sensors.candidates(rules?.sets.orEmpty().map { it.sensor })
        val cut = CutPoint(rules, zones.keys, sensors.board?.first, cores.fast, CutPoint.restore(Sd888Prefs.learned(app, "cuts")))
        val budget = HeatBudget(HeatLimit.HOLD_AT_DEFAULT)
        val budgets = Sd888Prefs.learned(app, "budgets").split(',').mapNotNull { it.toDoubleOrNull() }
        val cost = FpsCost(if (keys.isEmpty()) null else Sd888Prefs.learned(app, keys + "fpsCost"))
        var savedAt = 0.0
        val shortages = Shortages()
        val saver = GpuSaver(sensors.lowestGpuMhz() ?: rules?.lowestGpuMhz ?: GpuSaver.LOWEST_MHZ)
        val saverDevice = GpuSaverDevice()
        var held = false
        var ab: AbTest? = null
        var abBase: Sd888Settings? = null
        var lastT = Double.NaN

        fun remember() {
            if (keys.isNotEmpty()) cost.store().let { if (it.isNotEmpty()) Sd888Prefs.learn(app, keys + "fpsCost", it) }
            if (cut.seen.isNotEmpty()) Sd888Prefs.learn(app, "cuts", CutPoint.store(cut.seen))
            budget.watts()?.let { w -> Sd888Prefs.learn(app, "budgets", (budgets + w).takeLast(8).joinToString(",") { "%.2f".format(java.util.Locale.US, it) }) }
        }

        val began = SystemClock.elapsedRealtime()
        FrameTimes.reset()
        Log.i(TAG, "session: ${cores.count} cores, fast ${cores.fast}, heat rules ${if (rules == null) "not readable" else "${rules.sets.size} sets"}, ${cut.describe()}")
        try {
            // Not isInterrupted: a core change that is interrupted swallows the flag.
            while (worker === Thread.currentThread()) {
                val nowMs = SystemClock.elapsedRealtime()
                val t = (nowMs - began) / 1000.0
                if (h.playing()) {
                    val events = ArrayList<String>()
                    val dt = if (lastT.isNaN()) 0.0 else t - lastT
                    lastT = t

                    // The settings in force: the user's, the profile's when it is Auto, and one option turned by a comparison.
                    val base = Sd888Prefs.settings.value
                    wantTest?.let { (o, m) ->
                        ab = AbTest(o, m * 60.0)
                        abBase = base
                        endTest = false
                        events += "comparison started: ${o.label}"
                    }
                    wantTest = null
                    if (ab != null && (endTest || base != abBase)) {
                        events += "comparison stopped" + if (endTest) "" else ", settings changed"
                        ab = null
                        _comparison.value?.let { c -> _comparison.value = c.copy(running = false, verdict = "Stopped before the end.") }
                    }
                    endTest = false
                    val chosen = base.profile.inForce(base, shortages.kind)
                    val s = ab?.let { it.option.apply(chosen, it.on) } ?: chosen
                    if (!ifCurrent { forced = if (s == base) null else s }) break
                    sendWfg(s)

                    // The heat sensors, on the scale where the phone's own cut is always at the same place.
                    val readings = LinkedHashMap<String, Double>()
                    for ((n, f) in zones) sensors.celsius(f)?.let { readings[n] = it }
                    val off = sensors.coresOff()
                    if (off != null && lastOff != null && off != lastOff) {
                        (off - lastOff!!).sorted().forEach { events += "phone switched off CPU$it" }
                        (lastOff!! - off).sorted().forEach { events += "phone switched on CPU$it" }
                    }
                    if (off != null) lastOff = off
                    val scaleBefore = cut.scaled(readings)
                    val pointBefore = cut.now
                    cut.look(t, readings, off)?.let { events += it }
                    if (s.phoneCut && cut.now != pointBefore) {
                        val by = (cut.scaled(readings) ?: 0.0) - (scaleBefore ?: 0.0)
                        holdGov.shift(by)
                        budget.shift(by)
                    }
                    val raw = sensors.board?.first?.let { readings[it] }
                    val board = if (s.phoneCut) cut.scaled(readings) else raw
                    val coreCut = off.orEmpty().any { it in cores.fast && it != cores.prime }

                    val measure = s.logging || ab != null
                    val power = if (measure) metrics.getBattery(false) else null
                    val realFps = h.realFps()
                    val shownFps = h.shownFps()
                    val frames = FrameTimes.take()
                    if (power != null) {
                        budget.add(t, board, power.watts.toDouble(), power.charging)
                        if (!power.charging && !coreCut && dt in 0.5..10.0) cost.add(realFps.toDouble(), power.watts.toDouble())
                    }
                    val today = budget.watts()
                    val sustainable = today?.let { cost.fpsFor(it) }

                    // Heat FPS limit.
                    val level = heatGov.update(t, board, s.heat)
                    val testMs = if (testAt == 0L) -1L else nowMs - testAt
                    val testing = s.heat.enabled && testMs >= HeatLimit.TEST_DELAY_S * 1000 &&
                        testMs < (HeatLimit.TEST_DELAY_S + HeatLimit.TEST_LENGTH_S) * 1000
                    if (testMs >= (HeatLimit.TEST_DELAY_S + HeatLimit.TEST_LENGTH_S) * 1000) testAt = 0L
                    if (!s.heat.enabled || !s.heat.hold) holdGov = HeatHold()
                    val steady = if (s.heat.enabled && s.heat.hold && !testing) holdGov.update(t, board, coreCut, realFps, s.heat,
                        if (s.heat.learn) sustainable else null) else 0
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

                    // Core turns and smart cores.
                    turns.step(t, board, off.orEmpty(), s, h.allowedCores(), events)

                    // GPU: the load costs a little to read on phones that hide it, so only when something needs it.
                    val auto = base.profile == Profile.AUTO
                    val gpuBusy = if (s.gpuSaver || auto || ab != null) metrics.gpuUsagePercent else null
                    val gpuMhz = if (measure) metrics.gpuClockMhz else null
                    val hold = if (s.gpuSaver && !PerfGpuTurbo.isApplied) saver.step(t, gpuMhz, gpuBusy, realFps, h.fpsLimit()) else { saver.off(); false }
                    if (hold != held || (held && !saverDevice.healthy())) {
                        val ok = saverDevice.set(hold)
                        if (hold && !ok) {
                            saver.refuse()
                            saverDevice.set(false)
                            events += "GPU saver: the driver said no (${saverDevice.error})"
                        } else events += if (hold) "GPU saver holds the lowest clock" else "GPU saver let go (${saver.state.label})"
                        held = hold && ok
                    }

                    if (shortages.look(t, realFps, h.fpsLimit(), gpuBusy, turns.short) && auto) events += "the game runs short of: ${shortages.kind.label}"

                    // The comparison.
                    ab?.let { a ->
                        val turn = a.sample(dt, frames, realFps.toDouble(), shownFps.toDouble(), (power?.watts ?: 0f).toDouble(), coreCut, power?.charging == true)
                        if (turn) events += if (a.done) "comparison done" else "comparison: ${a.option.label} ${if (a.on) "on" else "off"}"
                        _comparison.value = Comparison(a.option, !a.done, a.on, a.minutesLeft, if (a.result() == null) "" else a.verdict(),
                            if (a.done) Sd888Log.report(app, "compare_${a.option.name.lowercase()}", a.report()) else "")
                        if (a.done) ab = null
                    }

                    val now = Status(true, board, cut.now.sensor, turns.phase, turns.resting, off,
                        turns.game?.exe, turns.problem(board), level, heat, testing || testMs in 0 until 10_000, log?.path.orEmpty(),
                        if (s.phoneCut) cut.describe() else "", board?.let { CutPoint.SCALE - it }, today,
                        budgets.takeIf { it.isNotEmpty() }?.average(), sustainable, turns.onSmall, turns.short,
                        if (s.gpuSaver) saver.state.label else "", shortages.kind)
                    if (!ifCurrent { moving = turns.holding; _status.value = now }) break
                    h.onTick()
                    if (t - savedAt >= SAVE_S) {
                        savedAt = t
                        remember()
                    }

                    if (measure) {
                        val file = log ?: Sd888Log(app).also {
                            log = it
                            it.line("# Win888lator core log. Times in seconds since the game screen started.")
                            it.line("# cores=${cores.count} fast=${cores.fast.joinToString("+")} " +
                                "board_sensor=${sensors.board?.first ?: "not readable"} " +
                                "phone_core_state=${if (off == null) "not readable" else "readable"}")
                            it.line("# heat_rules=${rules?.sets?.joinToString(" ") { r -> "${r.name}:${r.sensor}:${r.firstCut(cores.fast.drop(1)) ?: "-"}:${if (r.onAtBoot) "on" else "off"}" } ?: "not readable"}")
                            it.line("# cut=${cut.describe()}")
                            it.line(LogRow.HEADER)
                            events += "log started"
                        }
                        if (chosen != loggedSettings) {     // a comparison's switching has its own events
                            events += "settings: " + describe(chosen)
                            loggedSettings = chosen
                        }
                        if (t - threadsAt >= THREADS_S) {
                            threadsAt = t
                            (turns.game ?: WineProcesses.game(WineProcesses.list()))?.let { g -> threads.look(g.pid, t)?.let { events += it } }
                            if (today != null) events += "heat budget %.1f W".format(java.util.Locale.US, today) +
                                (budget.slope?.let { ", board %+.1f C/min".format(java.util.Locale.US, it) } ?: "") +
                                (cost.describe().let { if (it.isEmpty()) "" else ", watts by real fps $it" })
                        }
                        val battery = metrics.collectBattery()
                        file.line(LogRow(t, raw, if (s.coreTurns) turns.phase.name else "OFF", turns.resting, off,
                            turns.coresText(), realFps, shownFps,
                            if (!s.heat.enabled) "OFF" else if (s.heat.hold) "HOLD" else level.name, h.fpsLimit(),
                            power?.watts ?: 0f, middle?.let(sensors::clockMhz), middle?.let(sensors::clockLimitMhz),
                            gpuMhz, battery.percent, battery.tempC, power?.charging == true,
                            Extras(board, readings, frames, turns.fastLoad, turns.heavyWait, turns.onSmall, gpuBusy, held, today, sustainable,
                                ab?.let { "${it.option.name}:${if (it.on) "on" else "off"}" } ?: if (auto) "AUTO:${shortages.kind.name}" else base.profile.name),
                            events.joinToString("; ")).csv())
                        ifCurrent { _status.value = now.copy(logPath = file.path) }
                    } else if (log != null) {
                        log?.close()
                        log = null
                        loggedSettings = null
                    }
                } else if (held) {
                    saverDevice.set(false)      // paused: the GPU is not ours to slow down
                    saver.off()
                    held = false
                }
                synchronized(wake) { wake.wait(TICK_MS) }
            }
        } catch (_: InterruptedException) {
        } catch (e: Throwable) {
            Log.w(TAG, "stopped", e)
            if (turns.holding) runCatching { turns.release(h.allowedCores()) }
            if (ifCurrent { moving = false; heat = 0; forced = null }) runCatching { h.onHeatLimit() }
        } finally {
            saverDevice.close()
            runCatching { remember() }
            log?.close()
        }
    }

    internal fun describe(s: Sd888Settings): String =
        "profile ${s.profile.name}, smart cores ${if (s.smartCores) "on" else "off"}, GPU saver ${if (s.gpuSaver) "on" else "off"}, " +
            "cut point ${if (s.phoneCut) "the phone's" else "usual"}, core turns ${if (s.coreTurns) "on" else "off"} (${s.turnSeconds} s, from ${s.turnsAt} C, fastest core out from ${s.primeOutAt} C), " +
            "heat limit ${if (s.heat.enabled) "on" else "off"} " +
            (if (s.heat.hold) "(hold ${s.heat.holdAt} C, ${s.heat.holdMin}-${s.heat.holdMax}${if (s.heat.learn) ", learned" else ""})"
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
        private val placer = ThreadPlacer(cores.small.size)
        private var placing = false
        val short: Boolean get() = placing && (placer.short || placer.topLoad >= 90)
        val fastLoad: Double? get() = if (placing) placer.fastLoad else null
        val heavyWait: Double? get() = if (placing) placer.heavyWait else null
        val onSmall: Int get() = if (placing) placer.onSmall else 0

        fun problem(board: Double?): String? = when {
            !cores.canTurn -> "This phone doesn't have four fast cores, so they can't take turns."
            board == null -> "This phone doesn't let the app read its board temperature."
            else -> null
        }

        fun coresText(): String =
            if (mask == 0) "" else (0 until cores.count).filter { mask and (1 shl it) != 0 }.joinToString("+")

        fun step(t: Double, board: Double?, off: Set<Int>, s: Sd888Settings, allowed: Int, events: MutableList<String>) {
            val turning = s.coreTurns && cores.canTurn
            val smart = s.smartCores && cores.small.isNotEmpty() && cores.fast.isNotEmpty()
            if (!turning) {
                phase = CoreTurns.Phase.ALL
                resting = null
                governor.reset()
            }
            if (!smart && placing) {
                placing = false
                placer.reset()
                maskPid = -1        // every thread gets the same cores again
            }
            if (!turning && !smart) {
                if (holding) {
                    release(allowed)
                    events += "the game may use all its cores again"
                }
                return
            }
            if (turning) {
                val before = phase
                phase = governor.update(t, board, s.turnsAt, s.primeOutAt)
                if (phase != before) events += "core turns: ${phase.label}"
                resting = rotation.resting(t, phase, cores, off, s.turnSeconds)
            }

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
            if (smart && place(t, g.pid, want, off, events)) return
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

        /**
         * Smart cores: heavy threads on the fast cores in [want], light ones on the small cores while it is tight. Every
         * thread is looked at every time, because a new one starts with the cores of the thread that made it. False when
         * the threads can't be read here; then the whole game moves as one.
         */
        private fun place(t: Double, pid: Int, want: Int, off: Set<Int>, events: MutableList<String>): Boolean {
            val raw = ThreadControl.read(pid) ?: return false
            val fastBits = CoreTurns.mask(cores.fast)
            val fast = if (want and fastBits != 0) want and fastBits else want
            val small = CoreTurns.mask(cores.small)
            if (!placing || pid != maskPid) placer.reset()
            placing = true
            maskPid = pid
            val before = placer.onSmall
            placer.step(t, raw, Integer.bitCount(fast and CoreTurns.mask(off.filter { it < 31 }).inv()))
            val n = raw.size / 3
            val ok = ThreadControl.place(IntArray(n) { raw[it * 3].toInt() }, IntArray(n) { if (placer.isSmall(raw[it * 3].toInt())) small else fast })
            if (!ok) events += "could not move the game's threads"
            else if (placer.onSmall != before) events += "threads on the small cores: ${placer.onSmall}"
            mask = fast or if (placer.onSmall > 0) small else 0
            return true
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
