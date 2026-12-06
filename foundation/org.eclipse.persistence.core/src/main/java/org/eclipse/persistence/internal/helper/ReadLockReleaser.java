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

import java.util.Collection;
import java.util.Iterator;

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
 *
 * @see <a href="https://github.com/eclipse-ee4j/eclipselink/issues/2609">issue 2609</a>
 */
public final class ReadLockReleaser {

    private ReadLockReleaser() {
        // no instance please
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
}
