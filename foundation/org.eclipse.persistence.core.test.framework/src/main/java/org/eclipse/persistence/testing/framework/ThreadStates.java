/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.testing.framework;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * Lets a test wait until another thread has reached the point where it waits, instead of sleeping
 * for a fixed time which is long enough on a slow machine.
 */
public final class ThreadStates {

    /** How long a thread has to wait without interruption to count as blocked. */
    private static final long STABLE_MILLIS = 100;
    private static final long POLL_MILLIS = 10;
    private static final Set<Thread> PAUSING = ConcurrentHashMap.newKeySet();
    private static final Set<String> LOCK_CLASSES = Set.of(
            "org.eclipse.persistence.internal.helper.ConcurrencyManager",
            "org.eclipse.persistence.internal.helper.ConcurrencySemaphore",
            "org.eclipse.persistence.internal.helper.ConcurrencyUtil",
            "org.eclipse.persistence.internal.helper.DeferredLockManager",
            "org.eclipse.persistence.internal.helper.WriteLockManager",
            "org.eclipse.persistence.internal.identitymaps.CacheKey");

    private ThreadStates() {
    }

    /**
     * Wait until the thread is blocked or waiting, or has terminated, but at most the given time.
     * A thread which has not been started yet is not blocked.
     *
     * @return whether the thread is blocked or has terminated
     */
    public static boolean awaitBlocked(Thread thread, long maxMillis) {
        long deadline = System.currentTimeMillis() + maxMillis;
        long blockedSince = -1;
        while (true) {
            long now = System.currentTimeMillis();
            Thread.State state = thread.getState();
            if (state == Thread.State.TERMINATED) {
                return true;
            }
            if (state == Thread.State.BLOCKED || state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING) {
                if (blockedSince < 0) {
                    blockedSince = now;
                } else if (now - blockedSince >= STABLE_MILLIS) {
                    return true;
                }
            } else {
                blockedSince = -1;
            }
            if (now >= deadline) {
                return false;
            }
            try {
                Thread.sleep(POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * Wait until the thread waits for a lock of the EclipseLink cache, or pauses in {@link #pause}, or has terminated,
     * but at most the given time. A thread can also spin while it waits for a lock.
     *
     * @return whether the thread waits for a lock, pauses or has terminated
     */
    public static boolean awaitWaitingForLock(Thread thread, long maxMillis) {
        return awaitWaitingForLock(thread, maxMillis, () -> false);
    }

    /**
     * Wait until the thread waits for a lock of the EclipseLink cache, or pauses in {@link #pause}, or has terminated,
     * or the condition is met, but at most the given time.
     *
     * @return whether the thread waits for a lock, pauses, has terminated or the condition is met
     */
    public static boolean awaitWaitingForLock(Thread thread, long maxMillis, BooleanSupplier done) {
        long deadline = System.currentTimeMillis() + maxMillis;
        long waitingSince = -1;
        while (true) {
            long now = System.currentTimeMillis();
            if (thread.getState() == Thread.State.TERMINATED || done.getAsBoolean()) {
                return true;
            }
            if (PAUSING.contains(thread) || isWaitingForLock(thread)) {
                if (waitingSince < 0) {
                    waitingSince = now;
                } else if (now - waitingSince >= STABLE_MILLIS) {
                    return true;
                }
            } else {
                waitingSince = -1;
            }
            if (now >= deadline) {
                return false;
            }
            try {
                Thread.sleep(POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /**
     * Pause the current thread until the other given threads wait for a lock of the EclipseLink cache, pause too,
     * or have terminated, but at most the given time in total.
     */
    public static void pause(long maxMillis, Thread... threads) {
        Thread current = Thread.currentThread();
        PAUSING.add(current);
        try {
            long deadline = System.currentTimeMillis() + maxMillis;
            for (Thread thread : threads) {
                if (thread != null && thread != current) {
                    awaitWaitingForLock(thread, Math.max(0, deadline - System.currentTimeMillis()));
                }
            }
        } finally {
            PAUSING.remove(current);
        }
    }

    /**
     * Whether the innermost EclipseLink frame of the thread belongs to the locking of the cache.
     */
    private static boolean isWaitingForLock(Thread thread) {
        for (StackTraceElement frame : thread.getStackTrace()) {
            String type = frame.getClassName();
            if (type.startsWith("org.eclipse.persistence.") && !type.startsWith("org.eclipse.persistence.testing.")) {
                return LOCK_CLASSES.contains(type);
            }
        }
        return false;
    }
}
