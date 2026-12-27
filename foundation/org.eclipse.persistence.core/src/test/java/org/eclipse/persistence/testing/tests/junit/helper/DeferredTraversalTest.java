package org.eclipse.persistence.testing.tests.junit.helper;

import java.util.concurrent.*;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.Test;
import static org.junit.Assert.*;

public class DeferredTraversalTest {
    private static final class Parent extends AbstractSession { }

    // Pause the reader after it takes a dependency from the merging thread's vector.
    // The only change to the key's behavior is to coordinate the interleaving.
    private static final class Leaf extends CacheKey {
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        volatile Thread reader;
        Leaf() { super(3L); }
        @Override public boolean isAcquired() {
            if (Thread.currentThread() == reader) {
                reading.countDown();
                try {
                    assertTrue(resume.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            return super.isAcquired();
        }
    }

    @Test public void anotherBuilderCanTraverseWhileMergeFinishes() throws Exception {
        Parent session = new Parent();
        WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();
        CacheKey a = new CacheKey(1L);
        CacheKey b = new CacheKey(2L);
        Leaf c = new Leaf();
        c.acquire();
        c.setObject(new Object());
        ExecutorService workers = Executors.newFixedThreadPool(2, task -> {
            Thread t = new Thread(task);
            t.setDaemon(true);
            return t;
        });
        CountDownLatch ready = new CountDownLatch(1);
        try {
            Future<?> merger = workers.submit(() -> {
                UnitOfWorkImpl uow = new UnitOfWorkImpl();
                uow.setParent(session);
                MergeManager merge = new MergeManager(uow);
                merge.setLockThread(Thread.currentThread());
                uow.setMergeManager(merge);
                a.acquire();
                a.setObject(new Object());
                merge.getAcquiredLocks().add(a);
                locks.transitionToDeferredLocks(merge);
                c.acquireDeferredLock();
                c.releaseDeferredLock();
                ready.countDown();
                uow.releaseWriteLocks();
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            Future<?> reader = workers.submit(() -> {
                c.reader = Thread.currentThread();
                b.acquireDeferredLock();
                a.acquireDeferredLock();
                a.releaseDeferredLock();
                b.releaseDeferredLock();
            });
            assertTrue("B never traversed A's dependency", c.reading.await(5, TimeUnit.SECONDS));
            c.release();
            merger.get(5, TimeUnit.SECONDS);
            assertFalse(a.isAcquired());
            assertTrue(b.isAcquired());
            assertSame(c.reader, b.getActiveThread());
            c.resume.countDown();
            reader.get(5, TimeUnit.SECONDS);
            assertFalse(b.isAcquired());
        } finally {
            if (c.isAcquired()) c.release();
            c.resume.countDown();
            workers.shutdown();
            workers.awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}
