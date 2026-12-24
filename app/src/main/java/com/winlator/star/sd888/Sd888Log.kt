package com.winlator.star.sd888

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The newer columns of a line. */
internal data class Extras(
    /** The board on the scale where the phone's cut is at [CutPoint.SCALE]. */
    val scaledC: Double?,
    val sensors: Map<String, Double>,
    val frames: FrameHist,
    /** The game's load on the fast cores in per cent of one core, and how long its busiest threads wait for one. */
    val fastLoad: Double?,
    val heavyWait: Double?,
    val onSmall: Int,
    val gpuBusy: Int?,
    val gpuHeld: Boolean,
    val budgetW: Double?,
    val sustainableFps: Double?,
    val mode: String,
) {
    fun cells(): List<String> {
        fun f(v: Double?, digits: Int = 1) = v?.let { "%.${digits}f".format(Locale.US, it) } ?: ""
        val some = frames.frames > 0
        return listOf(
            f(scaledC), sensors.entries.joinToString(" ") { (n, c) -> "$n=${f(c)}" },
            if (some) f(frames.percentile(0.5)) else "", if (some) f(frames.percentile(0.95)) else "", if (some) f(frames.maxMs) else "",
            if (some) frames.hitches().toString() else "",
            f(fastLoad, 0), f(heavyWait, 0), onSmall.toString(), gpuBusy?.toString() ?: "", if (gpuHeld) "1" else "0",
            f(budgetW), f(sustainableFps), mode,
        )
    }

    companion object {
        const val HEADER = "scaled_c,sensors,frame_p50_ms,frame_p95_ms,frame_max_ms,hitches,cpu_load,heavy_wait,threads_on_small," +
            "gpu_busy,gpu_held,heat_budget_w,sustainable_fps,mode"
    }
}

/** One line of the log, every [Sd888Session.TICK_MS]. Null = not known. */
internal data class LogRow(
    val t: Double,
    val boardC: Double?,
    val phase: String,
    val resting: Int?,
    val phoneOff: Set<Int>?,
    val gameCores: String,
    val realFps: Float,
    val shownFps: Float,
    val heatLevel: String,
    val fpsLimit: Int,
    val watts: Float,
    /** The middle fast cores: clock now and the highest the phone allows now. MHz, null = not readable. */
    val fastMhz: Int?,
    val fastMaxMhz: Int?,
    val gpuMhz: Int?,
    val batteryPercent: Int?,
    val batteryC: Int?,
    val charging: Boolean,
    val more: Extras,
    val event: String,
) {
    fun csv(): String = (listOf(
        "%.1f".format(Locale.US, t),
        boardC?.let { "%.1f".format(Locale.US, it) } ?: "",
        phase,
        resting?.toString() ?: "",
        phoneOff?.sorted()?.joinToString("+") ?: "?",
        gameCores,
        "%.1f".format(Locale.US, realFps),
        "%.1f".format(Locale.US, shownFps),
        heatLevel,
        fpsLimit.toString(),
        "%.2f".format(Locale.US, watts),
        fastMhz?.toString() ?: "",
        fastMaxMhz?.toString() ?: "",
        gpuMhz?.toString() ?: "",
        batteryPercent?.toString() ?: "",
        batteryC?.toString() ?: "",
        if (charging) "1" else "0",
    ) + more.cells() + ("\"" + event.replace('"', '\'').replace('\n', ' ') + "\"")).joinToString(",")

    companion object {
        const val HEADER = "t_s,board_c,core_turns,resting_core,phone_switched_off,game_cores,real_fps,shown_fps," +
            "heat_level,fps_limit,watts,fast_mhz,fast_max_mhz,gpu_mhz,battery_pct,battery_c,charging," + Extras.HEADER + ",event"
    }
}

/** The log file: Download/Win888lator/core_log_<date>.csv. It stays on the phone; the app never sends it anywhere. */
internal class Sd888Log(context: Context) {
    var path: String = ""
        private set
    private var out: BufferedWriter? = null

    init {
        val name = fileName("core_log")
        for (dir in folders(context)) {
            try {
                if (!dir.isDirectory && !dir.mkdirs()) continue
                val f = File(dir, name)
                out = BufferedWriter(FileWriter(f))
                path = f.path
                break
            } catch (e: Exception) {
                Log.w("Sd888Log", "can't write in $dir", e)
            }
        }
    }

    val open: Boolean get() = out != null

    /** Written through at once, so a crash or a killed app loses at most one line. */
    fun line(text: String) {
        val w = out ?: return
        try {
            w.write(text)
            w.newLine()
            w.flush()
        } catch (e: Exception) {
            Log.w("Sd888Log", "stopped", e)
            close()
        }
    }

    fun close() {
        try { out?.close() } catch (_: Exception) {}
        out = null
    }

    companion object {
        private fun fileName(kind: String) = kind + "_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"

        private fun folders(context: Context): List<File> = listOfNotNull(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Win888lator"),
            context.getExternalFilesDir("Win888lator"))

        /** Writes a finished report next to the logs and returns its path, "" when that failed. */
        fun report(context: Context, kind: String, text: String): String {
            for (dir in folders(context)) try {
                if (!dir.isDirectory && !dir.mkdirs()) continue
                return File(dir, fileName(kind)).apply { writeText(text) }.path
            } catch (e: Exception) {
                Log.w("Sd888Log", "can't write in $dir", e)
            }
            return ""
        }
    }
}
