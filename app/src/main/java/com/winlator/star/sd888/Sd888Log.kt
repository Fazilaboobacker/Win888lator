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
    val event: String,
) {
    fun csv(): String = listOf(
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
        "\"" + event.replace('"', '\'').replace('\n', ' ') + "\"",
    ).joinToString(",")

    companion object {
        const val HEADER = "t_s,board_c,core_turns,resting_core,phone_switched_off,game_cores,real_fps,shown_fps," +
            "heat_level,fps_limit,watts,fast_mhz,fast_max_mhz,gpu_mhz,battery_pct,battery_c,charging,event"
    }
}

/** The log file: Download/Win888lator/core_log_<date>.csv. It stays on the phone; the app never sends it anywhere. */
internal class Sd888Log(context: Context) {
    var path: String = ""
        private set
    private var out: BufferedWriter? = null

    init {
        val name = "core_log_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"
        val download = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Win888lator")
        for (dir in listOfNotNull(download, context.getExternalFilesDir("Win888lator"))) {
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
}
