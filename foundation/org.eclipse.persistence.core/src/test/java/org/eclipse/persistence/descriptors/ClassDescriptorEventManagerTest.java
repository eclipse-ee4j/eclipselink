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
package org.eclipse.persistence.descriptors;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The event manager of a descriptor is created on demand. A descriptor that is added to a connected session is visible
 * to other threads before it is initialized, so two threads can ask for its event manager at the same time.
 */
@Timeout(60)
public class ClassDescriptorEventManagerTest {

    /**
     * One thread enables listeners, like EntityManagerFactory.addListener, while another one initializes the descriptor.
     */
    @Test
    public void listenerIsEnabledWhileDescriptorIsInitialized() throws Exception {
        AbstractSession session = new ServerSession(new DatabaseLogin());
        PausingDescriptor descriptor = new PausingDescriptor();

        FutureTask<DescriptorEventManager> listener = new FutureTask<>(() -> {
            DescriptorEventManager manager = descriptor.getEventManager();
            manager.enableProgrammaticEventListeners();
            return manager;
        });
        FutureTask<DescriptorEventManager> initializer = new FutureTask<>(() -> {
            DescriptorEventManager manager = descriptor.getEventManager();
            manager.initialize(session);
            return manager;
        });
        Thread first = new Thread(listener, "listener");
        Thread second = new Thread(initializer, "initializer");
        descriptor.pause(first, second);

        first.start();
        assertTrue(descriptor.creating.await(30, TimeUnit.SECONDS));
        second.start();

        DescriptorEventManager enabled = listener.get(30, TimeUnit.SECONDS);
        DescriptorEventManager initialized = initializer.get(30, TimeUnit.SECONDS);
        DescriptorEventManager manager = descriptor.getEventManager();
        // This threw a NullPointerException when a manager that was not initialized had replaced the other one.
        DescriptorEvent event = new DescriptorEvent(new Value());
        event.setEventCode(DescriptorEventManager.PrePersistEvent);
        event.setSession(session);
        manager.executeEvent(event);
        assertTrue(manager.hasAnyEventListeners());
        assertSame(manager, enabled);
        assertSame(manager, initialized);
    }

    /** An event manager that is set while another thread creates one on demand must not be replaced by that one. */
    @Test
    public void eventManagerThatIsSetReplacesCreatedOne() throws Exception {
        PausingDescriptor descriptor = new PausingDescriptor();
        DescriptorEventManager manager = new DescriptorEventManager();

        FutureTask<DescriptorEventManager> getter = new FutureTask<>(descriptor::getEventManager);
        FutureTask<Void> setter = new FutureTask<>(() -> descriptor.setEventManager(manager), null);
        Thread first = new Thread(getter, "getter");
        Thread second = new Thread(setter, "setter");
        descriptor.pause(first, second);

        first.start();
        assertTrue(descriptor.creating.await(30, TimeUnit.SECONDS));
        second.start();

        getter.get(30, TimeUnit.SECONDS);
        setter.get(30, TimeUnit.SECONDS);
        assertSame(manager, descriptor.getEventManager());
        assertSame(descriptor, manager.getDescriptor());
    }

    /** Another thread must not get an event manager without a descriptor. */
    @Test
    public void eventManagerHasItsDescriptorBeforeItIsSet() {
        ClassDescriptor descriptor = new ClassDescriptor();
        boolean[] visible = new boolean[1];
        DescriptorEventManager manager = new DescriptorEventManager() {
            @Override
            public void setDescriptor(ClassDescriptor owner) {
                visible[0] = owner.hasEventManager();
                super.setDescriptor(owner);
            }
        };

        descriptor.setEventManager(manager);

        assertFalse(visible[0]);
        assertSame(manager, descriptor.getEventManager());
        assertSame(descriptor, manager.getDescriptor());
    }

    /** Stops the first thread after it has created an event manager, until the second thread asks for one or sets one. */
    private static final class PausingDescriptor extends ClassDescriptor {
        private final CountDownLatch creating = new CountDownLatch(1);
        private transient Thread first;
        private transient Thread second;

        private PausingDescriptor() {
            setJavaClass(Value.class);
        }

        private void pause(Thread first, Thread second) {
            this.first = first;
            this.second = second;
        }

        @Override
        public void setEventManager(DescriptorEventManager eventManager) {
            if (Thread.currentThread() == first) {
                creating.countDown();
                // Either waits for this thread, or is done because nothing has stopped it.
                while (second.getState() != Thread.State.BLOCKED && second.getState() != Thread.State.TERMINATED) {
                    Thread.onSpinWait();
                }
            }
            super.setEventManager(eventManager);
        }
    }

    public static class Value {
    }
}
