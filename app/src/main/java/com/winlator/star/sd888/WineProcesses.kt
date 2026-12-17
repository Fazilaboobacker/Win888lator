package com.winlator.star.sd888

import java.io.File
import java.util.Locale

/** Finds the game among this app's own Windows processes, and Wine's light background services. */
internal object WineProcesses {
    data class Proc(val pid: Int, val exe: String, val ticks: Long)

    /** Wine's own programs. Never the game. */
    private val SYSTEM = setOf(
        "services.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "explorer.exe", "rpcss.exe", "tabtip.exe",
        "conhost.exe", "winemenubuilder.exe", "wineboot.exe", "start.exe", "winhandler.exe", "wfm.exe", "cmd.exe",
        "rundll32.exe", "spoolsv.exe", "dllhost.exe", "msiexec.exe", "regsvr32.exe", "steam.exe", "steamwebhelper.exe",
        "steamservice.exe",
    )

    /** The ones that do light work in the background and can live on the small cores. Not winhandler (controller input)
     *  and not wineserver (the game waits for its answers). */
    private val LIGHT = setOf(
        "services.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "explorer.exe", "rpcss.exe", "tabtip.exe",
        "conhost.exe", "spoolsv.exe",
    )

    /** Every Windows program of this app that is running now. */
    fun list(proc: File = File("/proc")): List<Proc> = proc.list().orEmpty().mapNotNull { name ->
        val pid = name.toIntOrNull() ?: return@mapNotNull null
        val exe = exeName(read(File(proc, "$name/cmdline"))) ?: return@mapNotNull null
        Proc(pid, exe, cpuTicks(read(File(proc, "$name/stat"))) ?: return@mapNotNull null)
    }

    /** The game: the Windows program that is not Wine's own and has used the most CPU time. */
    fun game(all: List<Proc>): Proc? = all.filter { it.exe !in SYSTEM }.maxByOrNull { it.ticks }

    fun light(all: List<Proc>): List<Proc> = all.filter { it.exe in LIGHT }

    /** "D:\Games\A\B.EXE\0-x" -> "b.exe"; null when the first word is not a Windows program. */
    fun exeName(cmdline: String?): String? {
        val first = cmdline?.substringBefore('\u0000')?.trim().orEmpty()
        val low = first.lowercase(Locale.ROOT)
        val end = low.indexOf(".exe")
        if (end < 0) return null
        return low.substring(0, end + 4).substringAfterLast('\\').substringAfterLast('/').takeIf { it.length > 4 }
    }

    /** User + system time from /proc/<pid>/stat, whose second field may hold spaces and brackets. */
    fun cpuTicks(stat: String?): Long? {
        val f = stat?.substringAfterLast(')', "")?.trim()?.split(' ') ?: return null
        if (f.size < 13) return null
        return (f[11].toLongOrNull() ?: return null) + (f[12].toLongOrNull() ?: return null)
    }

    private fun read(f: File): String? = try { f.readText() } catch (_: Exception) { null }
}
