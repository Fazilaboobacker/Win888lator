package com.winlator.star.xserver.extensions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.Test;

public class FramePacerTest {
    private static final long MS = 1_000_000L;

    @Test
    public void runsInOrderAndNeverEarly() throws Exception {
        FramePacer pacer = new FramePacer();
        StringBuffer order = new StringBuffer();
        AtomicLong early = new AtomicLong();
        CountDownLatch done = new CountDownLatch(3);
        long now = System.nanoTime();
        long[] due = {now + 60 * MS, now + 20 * MS, now + 20 * MS};
        for (int i = 0; i < 3; i++) {
            final int n = i;
            pacer.schedule(due[i], () -> {
                if (System.nanoTime() < due[n]) early.incrementAndGet();
                order.append(n);
                done.countDown();
            });
        }
        assertTrue(done.await(2, TimeUnit.SECONDS));
        assertEquals("120", order.toString());
        assertEquals(0, early.get());
        pacer.close();
    }

    @Test
    public void closeReleasesWhatIsWaiting() throws Exception {
        FramePacer pacer = new FramePacer();
        CountDownLatch done = new CountDownLatch(2);
        pacer.schedule(System.nanoTime() + 60_000 * MS, done::countDown);
        pacer.close();
        pacer.schedule(System.nanoTime() + 60_000 * MS, done::countDown);   // after the end: at once
        assertTrue(done.await(2, TimeUnit.SECONDS));
    }

    @Test
    public void nothingIsLost() throws Exception {
        FramePacer pacer = new FramePacer();
        AtomicInteger ran = new AtomicInteger();
        Thread[] threads = new Thread[4];
        for (int i = 0; i < threads.length; i++) {
            Random random = new Random(i);
            threads[i] = new Thread(() -> {
                for (int k = 0; k < 5000; k++) pacer.schedule(System.nanoTime() + random.nextInt(2_000_000), ran::incrementAndGet);
            });
            threads[i].start();
        }
        for (Thread thread : threads) thread.join();
        for (int i = 0; i < 100 && ran.get() < 20000; i++) Thread.sleep(10);
        assertEquals(20000, ran.get());
        pacer.close();
    }
}
