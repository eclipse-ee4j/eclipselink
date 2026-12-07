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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The read locks taken for one clone are released in a loop that sits in a {@code finally}. A single release that
 * blows up must neither abort that loop nor be swallowed.
 *
 * @see <a href="https://github.com/eclipse-ee4j/eclipselink/issues/2609">issue 2609</a>
 */
public class ReadLockReleaserTest {

    private final ReadLockTestFixture fixture = new ReadLockTestFixture();

    @AfterEach
    public void cleanUp() {
        fixture.cleanUp();
    }

    /** The keys in the given release order. */
    private static Map<Object, CacheKey> lockedForClone(CacheKey... keys) {
        Map<Object, CacheKey> lockedObjects = new LinkedHashMap<>();
        for (CacheKey key : keys) {
            lockedObjects.put(key.getKey(), key);
        }
        return lockedObjects;
    }

    private static int[] readers(CacheKey... keys) {
        int[] readers = new int[keys.length];
        for (int i = 0; i < keys.length; i++) {
            readers[i] = keys[i].getNumberOfReaders();
        }
        return readers;
    }

    @Test
    public void releasesEveryKeyBehindADrainedOne() {
        CacheKey first = fixture.locked(1);
        CacheKey drained = fixture.drained(2);
        CacheKey last = fixture.locked(3);
        Map<Object, CacheKey> lockedObjects = lockedForClone(first, drained, last);

        RuntimeException failure = ReadLockReleaser.releaseAll(lockedObjects.values());

        assertInstanceOf(ConcurrencyException.class, failure);
        assertArrayEquals(new int[] {0, 0, 0}, readers(first, drained, last));
        assertTrue(lockedObjects.isEmpty(), "every key is taken out of the bookkeeping");
        ReadLockManager readLockManager = ConcurrencyManager.getReadLockManager(Thread.currentThread());
        assertTrue(readLockManager.getReadLocks().isEmpty(), "no read lock stays registered against the thread");
        assertEquals(1, readLockManager.getRemoveReadLockProblemsDetected().size(),
                "the extra release of the drained key is recorded as a problem");
    }

    @Test
    public void releasesEveryKeyBehindOneThatCannotBeReleased() {
        CacheKey first = fixture.locked(1);
        CacheKey unreleasable = fixture.unreleasable(2);
        CacheKey last = fixture.locked(3);
        Map<Object, CacheKey> lockedObjects = lockedForClone(first, unreleasable, last);

        RuntimeException failure = ReadLockReleaser.releaseAll(lockedObjects.values());

        assertInstanceOf(IllegalStateException.class, failure);
        assertEquals(ReadLockTestFixture.UnreleasableCacheKey.MESSAGE, failure.getMessage());
        assertArrayEquals(new int[] {0, 1, 0}, readers(first, unreleasable, last),
                "only the key whose release failed keeps its reader");
        assertTrue(lockedObjects.isEmpty(), "a failed release is not attempted again");
    }

    @Test
    public void attachesFurtherFailuresToTheFirst() {
        Map<Object, CacheKey> lockedObjects = lockedForClone(
                fixture.unreleasable(1), fixture.locked(2), fixture.drained(3));

        RuntimeException failure = ReadLockReleaser.releaseAll(lockedObjects.values());

        List<Throwable> suppressed = List.of(failure.getSuppressed());
        assertEquals(1, suppressed.size());
        assertInstanceOf(ConcurrencyException.class, suppressed.get(0));
    }

    @Test
    public void returnsNullWhenEveryReleaseSucceeds() {
        CacheKey first = fixture.locked(1);
        CacheKey second = fixture.locked(2);

        assertNull(ReadLockReleaser.releaseAll(lockedForClone(first, second).values()));
        assertNull(ReadLockReleaser.releaseAll(null));

        assertArrayEquals(new int[] {0, 0}, readers(first, second));
    }

    /**
     * A failing session log must not be able to interrupt the cleanup: the standard log, writing to a closed
     * writer, throws on every message - including the SEVERE message the read lock manager writes when the drained
     * key is released once more.
     */
    @Test
    public void finishesTheLoopWhenTheSessionLogThrows() throws IOException {
        BufferedWriter closedWriter = new BufferedWriter(new StringWriter());
        closedWriter.close();
        DefaultSessionLog failingLog = new DefaultSessionLog();
        failingLog.setWriter(closedWriter);
        failingLog.setLevel(SessionLog.ALL);
        assertThrows(RuntimeException.class, () -> failingLog.log(SessionLog.WARNING, "probe"),
                "precondition: the log fails");

        CacheKey first = fixture.locked(1);
        CacheKey drained = fixture.drained(2);
        CacheKey last = fixture.locked(3);
        SessionLog previousLog = AbstractSessionLog.getLog();
        AbstractSessionLog.setLog(failingLog);
        RuntimeException failure;
        try {
            failure = ReadLockReleaser.releaseAll(lockedForClone(first, drained, last).values());
        } finally {
            AbstractSessionLog.setLog(previousLog);
        }

        assertNotNull(failure, "the failure is handed back, not lost");
        assertArrayEquals(new int[] {0, 0, 0}, readers(first, drained, last));
    }

    @Test
    public void rootCloneMayRunTheDeferredEventsUnlessItsReleaseFailed() {
        RuntimeException cloneFailure = new RuntimeException("clone");
        RuntimeException releaseFailure = new IllegalStateException("release");

        ReadLockReleaser.enterRootClone();
        assertTrue(ReadLockReleaser.exitRootClone(null, null, true), "completed clone");
        ReadLockReleaser.enterRootClone();
        assertTrue(ReadLockReleaser.exitRootClone(cloneFailure, null, true), "failed clone, as on master");
        ReadLockReleaser.enterRootClone();
        assertFalse(ReadLockReleaser.exitRootClone(cloneFailure, releaseFailure, true), "failed release");
        ReadLockReleaser.enterRootClone();
        assertFalse(ReadLockReleaser.exitRootClone(null, releaseFailure, true), "failed release of a completed clone");
    }

    @Test
    public void outerRootCloneUnwindingFromANestedReleaseFailureMayNotRunTheDeferredEvents() {
        RuntimeException cloneFailure = new RuntimeException("clone");

        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.enterRootClone();
        assertFalse(ReadLockReleaser.exitRootClone(cloneFailure, new IllegalStateException("release"), true));
        assertFalse(ReadLockReleaser.exitRootClone(cloneFailure, null, true), "the outer clone unwinds from it");

        ReadLockReleaser.enterRootClone();
        assertTrue(ReadLockReleaser.exitRootClone(cloneFailure, null, true), "the next clone starts afresh");
    }

    @Test
    public void outerRootCloneThatCompletesAfterANestedReleaseFailureMayRunTheDeferredEvents() {
        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.enterRootClone();
        assertFalse(ReadLockReleaser.exitRootClone(new RuntimeException("clone"), new IllegalStateException("release"), true));

        assertTrue(ReadLockReleaser.exitRootClone(null, null, true), "the outer clone handled the failure and completed");
    }

    @Test
    public void outerRootCloneUnwindingFromAWrappedNestedReleaseFailureMayNotRunTheDeferredEvents() {
        RuntimeException cloneFailure = new RuntimeException("clone");

        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.enterRootClone();
        assertFalse(ReadLockReleaser.exitRootClone(cloneFailure, new IllegalStateException("release"), true));

        assertFalse(ReadLockReleaser.exitRootClone(new RuntimeException("wrapped", cloneFailure), null, true));
    }

    @Test
    public void outerRootCloneUnwindingFromAnotherFailureMayRunTheDeferredEvents() {
        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.enterRootClone();
        assertFalse(ReadLockReleaser.exitRootClone(new RuntimeException("clone"), new IllegalStateException("release"), true));

        ReadLockReleaser.enterRootClone();
        assertTrue(ReadLockReleaser.exitRootClone(new RuntimeException("sibling"), null, true),
                "a sibling failing on its own, after the first failure was handled, runs them as on master");
        assertTrue(ReadLockReleaser.exitRootClone(new RuntimeException("outer"), null, true));
    }

    @Test
    public void outerRootCloneUnwindingFromAnAbortedNestedReleaseMayNotRunTheDeferredEvents() {
        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.enterRootClone();
        assertFalse(ReadLockReleaser.exitRootClone(null, null, false), "an Error cut the release short");

        assertFalse(ReadLockReleaser.exitRootClone(new OutOfMemoryError("release"), null, true));
        assertFalse(ReadLockReleaser.isInRootClone());
    }

    @Test
    public void circularCauseChainIsSearchedOnlyOnce() {
        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second", first);
        first.initCause(second);

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            ReadLockReleaser.enterRootClone();
            ReadLockReleaser.enterRootClone();
            assertFalse(ReadLockReleaser.exitRootClone(new RuntimeException("nested"), new IllegalStateException("release"), true));
            assertTrue(ReadLockReleaser.exitRootClone(first, null, true), "the circular chain carries no release failure");
            assertFalse(ReadLockReleaser.isInRootClone());
        });
    }

    @Test
    public void releaseFailureIsFoundInACircularCauseChain() {
        RuntimeException first = new RuntimeException("first");
        RuntimeException second = new RuntimeException("second", first);
        first.initCause(second);

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            ReadLockReleaser.enterRootClone();
            ReadLockReleaser.recordReleaseFailure(second);
            assertFalse(ReadLockReleaser.exitRootClone(first, null, true));
            assertFalse(ReadLockReleaser.isInRootClone());
        });
    }

    @Test
    public void recordedReleaseFailureKeepsTheRootCloneUnwindingFromItFromRunningTheDeferredEvents() {
        RuntimeException lockFailure = new RuntimeException("lock");

        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.recordReleaseFailure(lockFailure);
        ReadLockReleaser.enterRootClone();
        assertTrue(ReadLockReleaser.exitRootClone(new RuntimeException("other"), null, true));

        assertFalse(ReadLockReleaser.exitRootClone(lockFailure, null, true));
    }

    @Test
    public void releaseFailureRecordedOutsideOfARootCloneIsIgnored() {
        RuntimeException lockFailure = new RuntimeException("lock");
        ReadLockReleaser.recordReleaseFailure(lockFailure);

        assertFalse(ReadLockReleaser.isInRootClone());
        ReadLockReleaser.enterRootClone();
        assertTrue(ReadLockReleaser.exitRootClone(lockFailure, null, true));
    }

    @Test
    public void outermostExitDropsTheThreadStateEvenWhenItFails() {
        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.recordReleaseFailure(new RuntimeException("lock"));
        Throwable failingCause = new RuntimeException("failure") {
            private static final long serialVersionUID = 1L;

            @Override
            public synchronized Throwable getCause() {
                throw new IllegalStateException("getCause failed");
            }
        };

        assertThrows(IllegalStateException.class, () -> ReadLockReleaser.exitRootClone(failingCause, null, true));

        assertFalse(ReadLockReleaser.isInRootClone());
    }

    @Test
    public void unmatchedExitOnlyLooksAtItsOwnRelease() {
        assertTrue(ReadLockReleaser.exitRootClone(new RuntimeException("clone"), null, true));
        assertFalse(ReadLockReleaser.exitRootClone(null, new IllegalStateException("release"), true));
        assertFalse(ReadLockReleaser.exitRootClone(null, null, false));
    }

    @Test
    public void outermostExitDropsTheThreadState() {
        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.enterRootClone();
        ReadLockReleaser.exitRootClone(null, new IllegalStateException("release"), true);
        assertTrue(ReadLockReleaser.isInRootClone());

        ReadLockReleaser.exitRootClone(null, null, true);

        assertFalse(ReadLockReleaser.isInRootClone());
    }

    @Test
    public void throwsTheReleaseFailureWhenNothingElseIsPropagating() {
        IllegalStateException releaseFailure = new IllegalStateException("release");

        assertSame(releaseFailure,
                assertThrows(IllegalStateException.class, () -> ReadLockReleaser.throwIfFailed(releaseFailure, null)));
    }

    @Test
    public void attachesTheReleaseFailureToTheExceptionAlreadyPropagating() {
        IllegalStateException releaseFailure = new IllegalStateException("release");
        RuntimeException primary = new RuntimeException("clone");

        assertDoesNotThrow(() -> ReadLockReleaser.throwIfFailed(releaseFailure, primary));

        assertArrayEquals(new Throwable[] {releaseFailure}, primary.getSuppressed());
    }

    @Test
    public void reportsNothingWithoutAReleaseFailure() {
        RuntimeException primary = new RuntimeException("clone");

        assertDoesNotThrow(() -> ReadLockReleaser.throwIfFailed(null, null));
        assertDoesNotThrow(() -> ReadLockReleaser.throwIfFailed(null, primary));

        assertEquals(0, primary.getSuppressed().length);
    }
}
