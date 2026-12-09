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
package org.eclipse.persistence.internal.helper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

/**
 * INTERNAL:
 * Releases the set of read locks that was acquired for one clone.
 * <p>
 * Those locks are released in a loop, and each of those loops sits in a {@code finally} block. If a single
 * {@link ConcurrencyManager#releaseReadLock()} failure were allowed to abort the loop, every lock behind the failing
 * one would keep a reader that nobody ever removes. Such an entry can never be built again: every later
 * {@code acquireDeferredLock} on it waits for the maximum and then fails, for the remaining life of the session.
 * <p>
 * {@link #releaseAll(Collection)} therefore attempts every release and finishes its bookkeeping first, and only
 * hands the failure back afterwards. It does not log, because a failing log would interrupt the cleanup just the
 * same. {@link #throwIfFailed(RuntimeException, Throwable)} then reports the failure without hiding an exception that
 * is already on its way to the caller.
 * <p>
 * {@link #enterRootClone()} and {@link #exitRootClone(Throwable, RuntimeException, boolean)} decide whether a root
 * clone may run the deferred descriptor events once its locks are released. A listener failing while the stack
 * unwinds from a failed release would replace the exception the caller must see. So a root clone whose release failed
 * does not run them, and neither does an outer root clone - whose own release may well have succeeded - while it
 * unwinds with that same exception, or one caused by it. The events stay queued. Any other failure unwinds as before:
 * the deferred events run. A release that fails before a nested clone becomes a root clone - in the cleanup of
 * {@link WriteLockManager#acquireLocksForClone} - is reported with {@link #recordReleaseFailure(Throwable)}. The state
 * is kept per thread, as a clone and all of its nested clones run on one thread, and is dropped when the outermost
 * root clone exits.
 *
 * @see <a href="https://github.com/eclipse-ee4j/eclipselink/issues/2609">issue 2609</a>
 */
public final class ReadLockReleaser {

    /** The root clones in progress on the current thread; {@code null} outside of any root clone. */
    private static final ThreadLocal<RootClones> ROOT_CLONES = new ThreadLocal<>();

    private ReadLockReleaser() {
        // no instance please
    }

    /**
     * INTERNAL:
     * Record that a root clone - one that acquired the read locks for its object graph - starts on the current thread.
     * Every call must be matched by exactly one {@link #exitRootClone(Throwable, RuntimeException, boolean)}.
     */
    public static void enterRootClone() {
        RootClones rootClones = ROOT_CLONES.get();
        if (rootClones == null) {
            rootClones = new RootClones();
            ROOT_CLONES.set(rootClones);
        }
        rootClones.depth++;
    }

    /**
     * INTERNAL:
     * Record that a root clone ends, after it attempted to release its read locks, and decide whether it may run the
     * deferred events: not if its own release failed, nor if it is unwinding with an exception that carries a release
     * failure of this or a nested root clone.
     *
     * @param failure the exception the root clone is propagating, or {@code null}
     * @param releaseFailure the failure releasing its read locks, or {@code null}
     * @param releaseCompleted {@code false} if the release was cut short by an exception that is now propagating
     *                         instead, such as an {@link Error}
     * @return whether the root clone may run the deferred events
     */
    public static boolean exitRootClone(Throwable failure, RuntimeException releaseFailure, boolean releaseCompleted) {
        RootClones rootClones = ROOT_CLONES.get();
        if (rootClones == null) {
            // unmatched exit; nothing is known about nested clones
            return releaseCompleted && releaseFailure == null;
        }
        try {
            if (!releaseCompleted) {
                // the exception cutting the release short is not known here; treat any failure as carrying it
                rootClones.releaseAborted = true;
                return false;
            }
            if (releaseFailure != null) {
                // whatever propagates from this clone now carries the release failure
                rootClones.record(failure != null ? failure : releaseFailure);
                return false;
            }
            return failure == null || !rootClones.carriesReleaseFailure(failure);
        } finally {
            // whatever happened above, the state of a pooled thread must not outlive its outermost root clone
            if (--rootClones.depth <= 0) {
                ROOT_CLONES.remove();
            }
        }
    }

    /**
     * INTERNAL:
     * Record that {@code propagating} carries a failure releasing read locks outside of a root clone's own release,
     * such as the cleanup in {@link WriteLockManager#acquireLocksForClone}. The root clones in progress on the current
     * thread then do not run the deferred events while they unwind with it. Outside of a root clone nothing happens:
     * there are no deferred events about to run.
     *
     * @param propagating the exception that propagates and carries the release failure
     */
    public static void recordReleaseFailure(Throwable propagating) {
        RootClones rootClones = ROOT_CLONES.get();
        if (rootClones != null && propagating != null) {
            rootClones.record(propagating);
        }
    }

    /** Whether a root clone is in progress on the current thread; for tests. */
    static boolean isInRootClone() {
        return ROOT_CLONES.get() != null;
    }

    /** Drop the root clone state of the current thread; for tests. */
    static void clearRootClones() {
        ROOT_CLONES.remove();
    }

    /**
     * INTERNAL:
     * Release the read lock of every {@link ConcurrencyManager} in the collection and remove each of them from it,
     * whether its release succeeds or not. A release that failed is not attempted again, as it is unknown whether
     * it had already taken the reader away.
     *
     * @param readLocked the read-locked cache keys, for example the values of the map returned by
     *                   {@link WriteLockManager#acquireLocksForClone}; may be {@code null}
     * @return {@code null} if every release succeeded, otherwise the first failure, with any further ones
     *         attached as suppressed exceptions
     */
    public static RuntimeException releaseAll(Collection<?> readLocked) {
        if (readLocked == null) {
            return null;
        }
        RuntimeException failure = null;
        for (Iterator<?> iterator = readLocked.iterator(); iterator.hasNext();) {
            ConcurrencyManager readLock = (ConcurrencyManager) iterator.next();
            iterator.remove();
            try {
                readLock.releaseReadLock();
            } catch (RuntimeException exception) {
                if (failure == null) {
                    failure = exception;
                } else if (failure != exception) {
                    failure.addSuppressed(exception);
                }
            }
        }
        return failure;
    }

    /**
     * INTERNAL:
     * Report a failure returned by {@link #releaseAll(Collection)}. If the protected block already failed, its
     * exception keeps propagating and the release failure is attached to it as a suppressed exception. Otherwise
     * the release failure is thrown.
     *
     * @param releaseFailure the failure returned by {@link #releaseAll(Collection)}; nothing happens if it is
     *                       {@code null}
     * @param primary the exception the protected block is already propagating, or {@code null}
     */
    public static void throwIfFailed(RuntimeException releaseFailure, Throwable primary) {
        if (releaseFailure == null) {
            return;
        }
        if (primary == null) {
            throw releaseFailure;
        }
        if (primary != releaseFailure) {
            primary.addSuppressed(releaseFailure);
        }
    }

    private static final class RootClones {
        /** The number of root clones in progress on the thread. */
        int depth;
        /** The exceptions that propagated from a failed release of read locks. */
        final List<Throwable> failuresCarryingReleaseFailure = new ArrayList<>(1);
        /** Whether the release of a root clone was cut short by an exception not known here. */
        boolean releaseAborted;

        void record(Throwable carrier) {
            for (Throwable recorded : failuresCarryingReleaseFailure) {
                if (recorded == carrier) {
                    return;
                }
            }
            failuresCarryingReleaseFailure.add(carrier);
        }

        /** Whether {@code failure}, or any exception in its cause chain, carries a release failure. */
        boolean carriesReleaseFailure(Throwable failure) {
            if (releaseAborted) {
                return true;
            }
            if (failuresCarryingReleaseFailure.isEmpty()) {
                return false;
            }
            // A cause chain may be circular.
            Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
                for (Throwable carrier : failuresCarryingReleaseFailure) {
                    if (cause == carrier) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
