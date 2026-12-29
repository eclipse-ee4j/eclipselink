package org.eclipse.persistence.testing.tests.junit.helper;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.After;
import org.junit.Test;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.*;

public class MergeWaitTest {
    private static final class Parent extends AbstractSession { }
    public static final class Item {
        Item related;
        String name;
    }
    private static final class Pending extends UnitOfWorkImpl {
        Pending(Parent parent) {
            setParent(parent);
            setLifecycle(MergePending);
        }
    }

    private final Parent parent = new Parent();
    private final ClassDescriptor descriptor = new ClassDescriptor();
    private final WriteLockManager locks = parent.getIdentityMapAccessorInstance().getWriteLockManager();
    private final ExecutorService workers = Executors.newCachedThreadPool(task -> {
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        return thread;
    });

    public MergeWaitTest() {
        descriptor.setJavaClass(Item.class);
        descriptor.setIdentityMapClass(FullIdentityMap.class);
        descriptor.setIdentityMapSize(16);
    }

    @After public void stop() throws InterruptedException {
        workers.shutdownNow();
        workers.awaitTermination(3, SECONDS);
        ConcurrencyManager.removeDeferredLockManager(Thread.currentThread());
    }

    private class Merge {
        final Pending uow = new Pending(parent);
        final MergeManager manager = new MergeManager(uow);
        Merge() {
            manager.setLockThread(Thread.currentThread());
            uow.setMergeManager(manager);
        }
        CacheKey append(long id) {
            return locks.appendLock(id, new Item(), descriptor, manager, parent);
        }
    }
    private CacheKey write(long id) {
        CacheKey key = parent.getIdentityMapAccessorInstance().acquireLockNoWait(id, Item.class, false, descriptor);
        assertNotNull("Could not lock " + id, key);
        key.setObject(new Item());
        return key;
    }

    private CacheKey outer(long id) {
        CacheKey key = parent.getIdentityMapAccessorInstance().acquireDeferredLock(id, Item.class, descriptor, true);
        key.setObject(new Item());
        return key;
    }

    private static void waitForRelease(Thread worker) {
        long deadline = System.nanoTime() + SECONDS.toNanos(5);
        while (!ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(worker)) {
            if (System.nanoTime() > deadline) fail("Worker did not reach the deferred wait");
            Thread.yield();
        }
    }

    @Test public void interruptedWaitMustEventuallyRetireWriteLock() throws Exception {
        CacheKey b = write(2);
        CompletableFuture<Thread> owner = new CompletableFuture<>();
        CountDownLatch retry = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        Future<?> merger = workers.submit(() -> {
            Merge m = new Merge();
            CacheKey a = m.append(1);
            ((Item) a.getObject()).related = (Item) m.append(2).getObject();
            owner.complete(Thread.currentThread());
            try {
                m.uow.releaseWriteLocks();
            } catch (ConcurrencyException expected) {
                interrupted.countDown();
                assertTrue(retry.await(10, SECONDS));
                m.uow.releaseWriteLocks();
            }
            return null;
        });
        Thread t = owner.get(5, SECONDS);
        waitForRelease(t);
        t.interrupt();
        try {
            assertTrue("Release did not report interruption", interrupted.await(5, SECONDS));
        } finally {
            ((Item) b.getObject()).name = "complete";
            b.release();
            retry.countDown();
        }
        merger.get(5, SECONDS);
        // The pool keeps the original worker alive. Try the key from a different thread.
        CacheKey fresh = parent.getIdentityMapAccessorInstance().acquireLockNoWait(1L, Item.class, false, descriptor);
        assertNotNull("A is still locked after B completed and the UOW retried cleanup", fresh);
        fresh.release();
    }

    @Test public void nestedMergeMustNotWaitForItsOwnNewHold() throws Exception {
        CacheKey b = write(2);
        CountDownLatch deferred = new CountDownLatch(1);
        CountDownLatch released = new CountDownLatch(1);
        CompletableFuture<Thread> current = new CompletableFuture<>();
        Future<?> task = workers.submit(() -> {
            CacheKey outer = outer(3);
            Merge m = new Merge();
            m.append(1);
            assertSame(b, m.append(2));
            deferred.countDown();
            assertTrue(released.await(10, SECONDS));
            assertSame(b, m.append(2));
            assertSame(Thread.currentThread(), b.getActiveThread());
            current.complete(Thread.currentThread());
            m.uow.releaseWriteLocks();
            outer.releaseDeferredLock();
            return null;
        });
        assertTrue(deferred.await(5, SECONDS));
        b.release();
        released.countDown();
        Thread self = current.get(5, SECONDS);
        try {
            task.get(3, SECONDS);
        } catch (TimeoutException timeout) {
            assertSame(self, b.getActiveThread());
            waitForRelease(self);
            fail("Only one worker remains. The merge waits for a key it now owns.");
        }
    }

    @Test public void newOwnerWhileWaitingCannotBecomeAnotherDependency() throws Exception {
        CacheKey blocker = write(4);
        CacheKey original = write(2);
        CompletableFuture<Thread> releasing = new CompletableFuture<>();
        Future<?> mergeTask = workers.submit(() -> {
            CacheKey scope = outer(3);
            Merge m = new Merge();
            m.append(1);
            assertSame(blocker, m.append(4));
            assertSame(original, m.append(2));
            releasing.complete(Thread.currentThread());
            m.uow.releaseWriteLocks();
            scope.releaseDeferredLock();
            return null;
        });
        Thread first = releasing.get(5, SECONDS);
        waitForRelease(first);
        original.release();
        CompletableFuture<Thread> later = new CompletableFuture<>();
        Future<?> reader = workers.submit(() -> {
            CacheKey replacement = outer(2);
            assertSame(original, replacement);
            CacheKey merged = parent.getIdentityMapAccessorInstance().acquireDeferredLock(
                    1L, Item.class, descriptor, true);
            ((Item) replacement.getObject()).related = (Item) merged.getObject();
            merged.releaseDeferredLock();
            later.complete(Thread.currentThread());
            replacement.releaseDeferredLock();
            return null;
        });
        Thread second = later.get(5, SECONDS);
        blocker.release();
        try {
            mergeTask.get(3, SECONDS);
            reader.get(3, SECONDS);
        } catch (TimeoutException timeout) {
            waitForRelease(first);
            waitForRelease(second);
            fail("The old owner has gone but the merge and the new owner still wait on each other");
        }
    }

    private Future<?> mergeSide(boolean nested, long own, long other, CyclicBarrier ready, AtomicReference<Thread> thread) {
        return workers.submit(() -> {
            CacheKey outer = nested ? outer(own + 10) : null;
            Merge m = new Merge();
            CacheKey a = m.append(own);
            thread.set(Thread.currentThread());
            ready.await(5, SECONDS);
            ((Item) a.getObject()).related = (Item) m.append(other).getObject();
            ready.await(5, SECONDS);
            m.uow.releaseWriteLocks();
            if (outer != null) outer.releaseDeferredLock();
            return null;
        });
    }

    @Test public void nestedAndOrdinaryMergesCanFinishACycle() throws Exception {
        cycle(true, false);
    }

    @Test public void twoOrdinaryMergesCanFinishACycle() throws Exception {
        cycle(false, false);
    }

    @Test public void twoNestedMergesCanFinishACycle() throws Exception {
        cycle(true, true);
    }

    private void cycle(boolean first, boolean second) throws Exception {
        CyclicBarrier ready = new CyclicBarrier(2);
        AtomicReference<Thread> a = new AtomicReference<>(), b = new AtomicReference<>();
        Future<?> left = mergeSide(first, 1, 2, ready, a);
        Future<?> right = mergeSide(second, 2, 1, ready, b);
        try {
            left.get(3, SECONDS);
            right.get(3, SECONDS);
        } catch (TimeoutException timeout) {
            waitForRelease(a.get());
            waitForRelease(b.get());
            fail("Both merges remain in deferred release after both have finished writing");
        }
    }

    @Test public void unrelatedMergePreservesOuterReadDependencyAddedDuringMerge() throws Exception {
        CacheKey outer = outer(1);
        CompletableFuture<CacheKey> locked = new CompletableFuture<>();
        CountDownLatch finish = new CountDownLatch(1);
        Future<?> other = workers.submit(() -> {
            CacheKey key = write(2);
            locked.complete(key);
            assertTrue(finish.await(10, SECONDS));
            key.release();
            return null;
        });
        try {
            CacheKey foreign = locked.get(5, SECONDS);
            Merge m = new Merge();
            m.append(3);
            foreign.acquireDeferredLock();
            foreign.releaseDeferredLock();
            assertFalse(complete());
            assertFalse(m.manager.isTransitionedToDeferredLocks());
            m.uow.releaseWriteLocks();
            assertTrue(foreign.isAcquired());
            assertFalse("Outer read lost its pending dependency", complete());
        } finally {
            finish.countDown();
            other.get(5, SECONDS);
            outer.releaseDeferredLock();
        }
    }

    private boolean complete() {
        Thread me = Thread.currentThread();
        return ConcurrencyManager.isBuildObjectOnThreadComplete(me, new IdentityHashMap<>(),
                Collections.singletonList(me), false);
    }

    @Test public void unrelatedMergeKeepsOuterReadersActiveHold() {
        CacheKey outer = outer(1);
        try {
            Merge m = new Merge();
            m.append(3);
            CacheKey related = outer(2);
            related.releaseDeferredLock();
            assertTrue(related.isAcquired());
            assertFalse(m.manager.isTransitionedToDeferredLocks());
            m.uow.releaseWriteLocks();
            assertTrue("Unrelated merge released an outer read's key", related.isAcquired());
        } finally {
            outer.releaseDeferredLock();
        }
    }
}
