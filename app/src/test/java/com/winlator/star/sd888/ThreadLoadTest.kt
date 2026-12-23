package com.winlator.star.sd888

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThreadLoadTest {
    private fun stat(name: String, user: Int, kernel: Int) = "12 ($name) S 1 2 3 0 -1 64 1 2 3 4 $user $kernel 0 0 20 0 30 0 99"

    @Test fun readsAThread() {
        assertEquals(ThreadLoad.Use("dxvk) cs", 150, 50, 77), ThreadLoad.parse(stat("dxvk) cs", 100, 50), "Name:\tx\nvoluntary_ctxt_switches:\t77\nnonvoluntary_ctxt_switches:\t5\n"))
        assertNull(ThreadLoad.parse(null, null))
    }

    @Test fun shareOfACore() {
        val old = mapOf(1 to ThreadLoad.Use("game", 100, 10, 5), 2 to ThreadLoad.Use("idle", 7, 0, 0))
        val now = mapOf(1 to ThreadLoad.Use("game", 3100, 1510, 60005), 2 to ThreadLoad.Use("idle", 8, 0, 0), 3 to ThreadLoad.Use("new", 300, 0, 0))
        assertEquals("threads: all 110% | game 100% (kernel 50%, 2000 waits/s) | new 10% (kernel 0%, 0 waits/s)", ThreadLoad.summary(old, now, 30.0, 8))
    }
}
