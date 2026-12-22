package com.winlator.star.core;

import com.winlator.star.math.Mathf;
import com.winlator.star.xserver.XServer;

/**
 * Pulls the pointer back when it has gone past the edge of the screen, in a few eased steps. Its thread sleeps while the
 * pointer is where it belongs. (It used to look 60 times a second all through a session, and its timer was never
 * cancelled: each game played left one more running, and kept that session's X server in memory.)
 */
public class CursorLocker implements Runnable {
    private static final long STEP_MS = 1000 / 60;
    private final XServer xServer;
    private float damping = 0.25f;
    private short maxDistance;
    private boolean enabled = true;
    private Thread thread;      // null = none is running; a thread that is not this one any more ends
    private final Object pauseLock = new Object();

    public CursorLocker(XServer xServer) {
        this.xServer = xServer;
        maxDistance = (short)(xServer.screenInfo.width * 0.05f);
    }

    public short getMaxDistance() {
        return maxDistance;
    }

    public void setMaxDistance(short maxDistance) {
        this.maxDistance = maxDistance;
    }

    public float getDamping() {
        return damping;
    }

    public void setDamping(float damping) {
        this.damping = damping;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        synchronized (pauseLock) {
            this.enabled = enabled;
        }
        if (enabled) pointerMoved();
    }

    /** The pointer has a new position (any thread). The first one off the screen starts the thread. */
    public void pointerMoved() {
        if (isInside()) return;
        synchronized (pauseLock) {
            if (!enabled) return;
            if (thread == null) {
                thread = new Thread(this, "CursorLocker");
                thread.setDaemon(true);
                thread.start();
            }
            else pauseLock.notifyAll();
        }
    }

    /** Ends the thread. The next pointer off the screen starts a new one. */
    public void close() {
        synchronized (pauseLock) {
            thread = null;
            pauseLock.notifyAll();
        }
    }

    private boolean isInside() {
        int x = xServer.pointer.getX(), y = xServer.pointer.getY();
        // The far edges count: a pointer pulled back from beyond them comes to rest there.
        return x >= 0 && x <= xServer.screenInfo.width && y >= 0 && y <= xServer.screenInfo.height;
    }

    @Override
    public void run() {
        final Thread me = Thread.currentThread();
        while (true) {
            synchronized (pauseLock) {
                try {
                    while (thread == me && (!enabled || isInside())) pauseLock.wait();
                    if (thread == me) pauseLock.wait(STEP_MS);
                }
                catch (InterruptedException e) {
                    if (thread == me) thread = null;
                    return;
                }
                if (thread != me) return;
                if (!enabled) continue;
            }
            step();
        }
    }

    private void step() {
        short x = (short)Mathf.clamp(xServer.pointer.getX(), -maxDistance, xServer.screenInfo.width + maxDistance);
        short y = (short)Mathf.clamp(xServer.pointer.getY(), -maxDistance, xServer.screenInfo.height + maxDistance);

        if (x < 0) {
            xServer.pointer.setX((short)Math.ceil(x * damping));
        }
        else if (x >= xServer.screenInfo.width) {
            xServer.pointer.setX((short)Math.floor(xServer.screenInfo.width + (x - xServer.screenInfo.width) * damping));
        }
        if (y < 0) {
            xServer.pointer.setY((short)Math.ceil(y * damping));
        }
        else if (y >= xServer.screenInfo.height) {
            xServer.pointer.setY((short)Math.floor(xServer.screenInfo.height + (y - xServer.screenInfo.height) * damping));
        }
    }
}
