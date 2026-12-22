package com.winlator.star.xserver.extensions;

import java.util.PriorityQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Runs actions at a given {@link System#nanoTime()} on one thread of its own: the FPS limiter's timer.
 *
 * <p>The thread sleeps until the next action is due and is not woken for anything else. The limiter used to poll every
 * 0.5 to 1 ms and to spin on {@code Thread.yield()} for the last 2 ms before each frame, which cost a few percent of a
 * core at raised priority for as long as a limit was set. Actions due at the same time run in the order they were added,
 * and every action added before {@link #close()} runs exactly once: each one hands a buffer back to the game, and one
 * that is lost leaves the game short of a buffer for good.
 */
final class FramePacer {
    private static final class Entry implements Comparable<Entry> {
        final long dueNs;
        final long order;
        final Runnable action;

        Entry(long dueNs, long order, Runnable action) {
            this.dueNs = dueNs;
            this.order = order;
            this.action = action;
        }

        // Differences, not the values: nanoTime may be negative and may wrap.
        @Override
        public int compareTo(Entry other) {
            long d = dueNs - other.dueNs;
            if (d == 0) d = order - other.order;
            return d < 0 ? -1 : d > 0 ? 1 : 0;
        }
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final PriorityQueue<Entry> queue = new PriorityQueue<>();
    private long nextOrder = 0;
    private Thread thread;
    private boolean closed = false;

    /** Run {@code action} at {@code dueNs}, or at once when that has passed. The thread starts with the first action. */
    void schedule(long dueNs, Runnable action) {
        lock.lock();
        try {
            if (!closed) {
                Entry entry = new Entry(dueNs, nextOrder++, action);
                queue.add(entry);
                if (thread == null) {
                    thread = new Thread(this::run, "PresentPacer");
                    thread.setDaemon(true);
                    thread.setPriority(Thread.MAX_PRIORITY);
                    thread.start();
                }
                else if (queue.peek() == entry) changed.signal(); // earlier than what the thread is waiting for
                return;
            }
        }
        finally {
            lock.unlock();
        }
        action.run();
    }

    /** Stops the thread. Actions still waiting run now, so no buffer stays held back. */
    void close() {
        lock.lock();
        try {
            closed = true;
            changed.signal();
        }
        finally {
            lock.unlock();
        }
    }

    private void run() {
        while (true) {
            Entry due;
            lock.lock();
            try {
                while (true) {
                    Entry head = queue.peek();
                    if (head == null) {
                        if (closed) return;
                        changed.awaitUninterruptibly();
                        continue;
                    }
                    long wait = head.dueNs - System.nanoTime();
                    if (wait <= 0 || closed) break;
                    try {
                        changed.await(wait, TimeUnit.NANOSECONDS);
                    }
                    catch (InterruptedException ignored) {} // only close() ends this thread
                }
                due = queue.poll();
            }
            finally {
                lock.unlock();
            }
            try {
                due.action.run();
            }
            catch (RuntimeException e) {
                android.util.Log.w("FramePacer", "action failed", e);
            }
        }
    }
}
