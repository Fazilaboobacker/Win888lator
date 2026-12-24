package com.winlator.star.sd888

/** The game's threads one by one (cpp/winlator/thread_place.c). Works on this app's own processes only, without root. */
internal object ThreadControl {
    @JvmStatic private external fun nativeRead(pid: Int): LongArray?
    @JvmStatic private external fun nativePlace(tids: IntArray, masks: IntArray): Int

    private val loaded: Boolean by lazy { runCatching { System.loadLibrary("winlator") }.isSuccess }

    /** Id, ns it ran and ns it waited for a core (-1 = not known) of every thread, or null. */
    fun read(pid: Int): LongArray? = if (!loaded) null else runCatching { nativeRead(pid) }.getOrNull()?.takeIf { it.isNotEmpty() }

    /** Gives thread [tids]`[i]` the cores in [masks]`[i]`. False when none of the needed changes was allowed. */
    fun place(tids: IntArray, masks: IntArray): Boolean = loaded && runCatching { nativePlace(tids, masks) }.getOrDefault(-1) >= 0
}
