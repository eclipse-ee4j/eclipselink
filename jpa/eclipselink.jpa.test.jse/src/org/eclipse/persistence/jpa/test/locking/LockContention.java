/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     11/30/2026 - Jonathan S. Fisher
//       - 2738: Lock contention assertions that do not depend on the database lock timeout
package org.eclipse.persistence.jpa.test.locking;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.persistence.EntityManager;
import javax.persistence.LockTimeoutException;
import javax.persistence.PessimisticLockException;

import org.junit.Assert;

/**
 * Assertions for a reader that runs in another transaction while a conflicting lock is held.
 * A blocked reader either still waits, or gives up with a lock exception when the database
 * lock timeout is shorter than the test's wait. Both mean that the reader did not get the lock.
 */
final class LockContention {

    private LockContention() {
    }

    /**
     * Fails if the reader got the lock, or failed for a reason other than the conflicting lock.
     */
    static void assertBlocked(Future<?> reader, String message) throws InterruptedException {
        if (!reader.isDone()) {
            return;
        }
        try {
            reader.get();
        } catch (ExecutionException e) {
            if (isLockFailure(e.getCause())) {
                return;
            }
            throw new AssertionError(message + ": unexpected exception in the reader", e.getCause());
        }
        Assert.fail(message + ": the reader got the lock while a conflicting lock was held");
    }

    /**
     * Returns the reader's result after the conflicting lock was released. If the reader gave up
     * with a lock exception before the release, its transaction is restarted and the read repeated.
     */
    static <T> T getAfterRelease(Future<T> reader, EntityManager readerEm, Callable<T> read) throws Exception {
        try {
            return reader.get(30, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (!isLockFailure(e.getCause())) {
                throw new AssertionError("Unexpected exception in the reader", e.getCause());
            }
            if (readerEm.getTransaction().isActive()) {
                readerEm.getTransaction().rollback();
            }
            readerEm.getTransaction().begin();
            return read.call();
        }
    }

    static boolean isLockFailure(Throwable t) {
        return (t instanceof PessimisticLockException) || (t instanceof LockTimeoutException);
    }
}
