package com.hctamlyniv.discogs;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Counts every Discogs request of this server. Discogs allows 60 requests per minute for one IP address,
 * whatever credentials they carry, so all users share one gate.
 * Album lookups wait here in arrival order. When the wait would be long they get a transient error instead,
 * so a request thread is never held for a full minute.
 */
final class DiscogsRateGate {
    /** Leaves 10 of the 60 requests for Quicksearch, the wantlist, and the collection. */
    static final DiscogsRateGate SHARED = new DiscogsRateGate(50, 6_000);

    private static final long WINDOW_MS = 60_000;

    private final int maxPerWindow;
    private final long maxWaitMs;
    private final Deque<Long> starts = new ArrayDeque<>();
    /** Fair, and held while waiting: lookups of several users take turns. */
    private final ReentrantLock queue = new ReentrantLock(true);

    DiscogsRateGate(int maxPerWindow, long maxWaitMs) {
        this.maxPerWindow = maxPerWindow;
        this.maxWaitMs = maxWaitMs;
    }

    /** Takes a slot for an album lookup. */
    void acquire() throws DiscogsTransientException, InterruptedException {
        long deadline = now() + maxWaitMs;
        if (!queue.tryLock(maxWaitMs, TimeUnit.MILLISECONDS)) throw budgetUsedUp();
        try {
            while (true) {
                long waitMs = tryAcquire();
                if (waitMs == 0) return;
                if (now() + waitMs > deadline) throw budgetUsedUp();
                Thread.sleep(waitMs);
            }
        } finally {
            queue.unlock();
        }
    }

    /** Counts a request that a user is waiting for. It never waits, but lookups see less budget. */
    synchronized void record() {
        starts.addLast(now());
    }

    /** Adds requests that Discogs counted and this server did not, for example from before a restart. */
    synchronized void observe(int usedAtDiscogs) {
        long now = now();
        dropExpired(now);
        while (starts.size() < usedAtDiscogs) starts.addLast(now);
    }

    /** Discogs refused a request, so the budget counts as used up. */
    void observeLimit() {
        observe(maxPerWindow);
    }

    /** Takes a slot and returns 0, or returns the milliseconds until the next slot frees. */
    private synchronized long tryAcquire() {
        long now = now();
        dropExpired(now);
        if (starts.size() < maxPerWindow) {
            starts.addLast(now);
            return 0;
        }
        return Math.max(1, WINDOW_MS - (now - starts.peekFirst()));
    }

    private void dropExpired(long now) {
        while (!starts.isEmpty() && now - starts.peekFirst() >= WINDOW_MS) starts.removeFirst();
    }

    private static DiscogsTransientException budgetUsedUp() {
        return new DiscogsTransientException("Discogs request budget is used up");
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }
}
