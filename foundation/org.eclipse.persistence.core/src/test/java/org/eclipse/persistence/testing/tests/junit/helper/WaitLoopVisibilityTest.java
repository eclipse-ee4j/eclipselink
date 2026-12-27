package org.eclipse.persistence.testing.tests.junit.helper;

import java.util.concurrent.*;
import org.eclipse.persistence.config.MergeManagerOperationMode;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.descriptors.ObjectBuilder;
import org.eclipse.persistence.internal.helper.ConcurrencyManager;
import org.eclipse.persistence.internal.helper.ConcurrencyUtil;
import org.eclipse.persistence.internal.helper.WriteLockManager;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.FullIdentityMap;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.MergeManager;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.junit.Test;
import static org.junit.Assert.*;

public class WaitLoopVisibilityTest {
    public static final class Value {
        Value related;
        String name;
    }
    private static final class Parent extends AbstractSession {
        CacheKey lookup(ClassDescriptor descriptor, MergeManager merge) {
            ObjectBuilder builder = new ObjectBuilder(descriptor) {
                @Override public Object extractPrimaryKeyFromObject(Object value,
                        AbstractSession session, boolean check) {
                    return 2L;
                }
            };
            return getCacheKeyFromTargetSessionForMerge(new Value(), builder, descriptor, merge);
        }
    }

    @Test public void waitLoopMustKeepUnfinishedRelationshipHidden() throws Exception {
        verify(MergeManagerOperationMode.WAITLOOP);
    }

    @Test public void originalModeControl() throws Exception {
        verify(MergeManagerOperationMode.ORIGIN);
    }

    private void verify(String mode) throws Exception {
        Parent session = new Parent();
        ClassDescriptor d = new ClassDescriptor();
        d.setJavaClass(Value.class);
        d.setIdentityMapClass(FullIdentityMap.class);
        d.setIdentityMapSize(16);
        WriteLockManager locks = session.getIdentityMapAccessorInstance().getWriteLockManager();
        String previous = ConcurrencyUtil.SINGLETON.getConcurrencyManagerAllowGetCacheKeyForMergeMode();
        ConcurrencyUtil.SINGLETON.setConcurrencyManagerAllowGetCacheKeyForMergeMode(mode);
        ExecutorService workers = Executors.newFixedThreadPool(2, task -> {
            Thread t = new Thread(task);
            t.setDaemon(true);
            return t;
        });
        CacheKey b = session.getIdentityMapAccessorInstance().acquireLockNoWait(2L, Value.class, false, d);
        Value pending = new Value();
        b.setObject(pending);
        CountDownLatch cleanup = new CountDownLatch(1);
        CompletableFuture<Thread> releasing = new CompletableFuture<>();
        CompletableFuture<Void> released = new CompletableFuture<>();
        try {
            Future<?> merger = workers.submit(() -> {
                UnitOfWorkImpl uow = new UnitOfWorkImpl();
                uow.setParent(session);
                MergeManager merge = new MergeManager(uow);
                merge.setLockThread(Thread.currentThread());
                uow.setMergeManager(merge);
                Value a = new Value();
                locks.appendLock(1L, a, d, merge, session);
                CacheKey related = session.lookup(d, merge);
                assertSame(b, related);
                a.related = (Value) related.getObject();
                assertSame(pending, a.related);
                assertTrue(ConcurrencyManager.getDeferredLockManager(Thread.currentThread())
                        .getDeferredLocks().contains(b));
                releasing.complete(Thread.currentThread());
                uow.releaseWriteLocks();
                released.complete(null);
                // Finish the unpaired lookup only after the visibility assertion and builder completion.
                assertTrue(cleanup.await(10, TimeUnit.SECONDS));
                if (ConcurrencyManager.getDeferredLockManager(Thread.currentThread()) != null) {
                    related.releaseDeferredLock();
                }
                return null;
            });
            Thread thread = releasing.get(5, TimeUnit.SECONDS);
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!released.isDone() &&
                    !ConcurrencyManager.getThreadsWaitingToReleaseDeferredLocksSnapshot().contains(thread)) {
                if (merger.isDone()) merger.get();
                if (System.nanoTime() > end) fail("Merge neither waited nor returned");
                Thread.yield();
            }
            // A third thread, independent of the builder and merger, attempts the read.
            Future<Value> reader = workers.submit(() -> {
                CacheKey read = session.getIdentityMapAccessorInstance()
                        .acquireReadLockOnCacheKeyNoWait(1L, Value.class, d);
                if (read == null) return null;
                try {
                    return (Value) read.getObject();
                } finally {
                    read.releaseReadLock();
                }
            });
            Value visible = reader.get(5, TimeUnit.SECONDS);
            if (visible != null) {
                assertSame(pending, visible.related);
                assertEquals("Reader reached unfinished B through A", "complete", visible.related.name);
            }
            pending.name = "complete";
            b.release();
            cleanup.countDown();
            merger.get(5, TimeUnit.SECONDS);
        } finally {
            pending.name = "complete";
            if (b.isAcquired()) b.release();
            cleanup.countDown();
            workers.shutdown();
            workers.awaitTermination(5, TimeUnit.SECONDS);
            ConcurrencyUtil.SINGLETON.setConcurrencyManagerAllowGetCacheKeyForMergeMode(previous);
        }
    }
}
