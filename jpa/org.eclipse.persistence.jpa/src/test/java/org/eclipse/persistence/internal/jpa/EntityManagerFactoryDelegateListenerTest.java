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
package org.eclipse.persistence.internal.jpa;

import java.util.HashMap;

import jakarta.persistence.PrePersist;

import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Programmatic entity listeners are enabled on the descriptors. The factory tracks its database session for that, and
 * only those persistence contexts which have a project of their own.
 */
public class EntityManagerFactoryDelegateListenerTest {

    private ServerSession session;
    private EntityManagerFactoryDelegate delegate;

    @BeforeEach
    public void createFactory() {
        session = session();
        delegate = new EntityManagerFactoryDelegate(session, null);
    }

    @Test
    public void contextWithSharedDescriptorsIsNotTracked() {
        AbstractSession context = context(session);
        delegate.bindEntityListener(context);

        addListener();

        assertNotNull(context.getEntityListener());
        assertSame(session.getDescriptor(Value.class), context.getDescriptor(Value.class));
        assertTrue(hasListeners(context));
        // A tracked session is told about the listener.
        assertTrue(session.hasProgrammaticEventListeners());
        assertFalse(context.hasProgrammaticEventListeners());
    }

    @Test
    public void contextWithSharedDescriptorsSeesAnEarlierListener() {
        addListener();

        AbstractSession context = context(session);
        delegate.bindEntityListener(context);

        assertTrue(hasListeners(context));
    }

    @Test
    public void contextWithOwnDescriptorsSeesALaterListener() {
        AbstractSession context = contextWithOwnDescriptors();
        delegate.bindEntityListener(context);
        assertFalse(hasListeners(context));

        addListener();

        assertTrue(hasListeners(context));
    }

    @Test
    public void contextWithOwnDescriptorsSeesAnEarlierListener() {
        addListener();

        AbstractSession context = contextWithOwnDescriptors();
        assertFalse(hasListeners(context));
        delegate.bindEntityListener(context);

        assertTrue(hasListeners(context));
    }

    /** Like a context with its own user, which has a clone of the project and keeps a descriptor that is replaced later. */
    @Test
    public void contextWithClonedProjectSeesALaterListenerOnAReplacedDescriptor() {
        AbstractSession context = context(session);
        context.setProject(session.getProject().clone());
        delegate.bindEntityListener(context);
        ClassDescriptor replaced = context.getDescriptor(Value.class);
        // A connected session replaces the map of its project as well.
        session.getProject().setDescriptors(new HashMap<>(session().getDescriptors()));
        assertNotSame(replaced, session.getProject().getDescriptors().get(Value.class));

        addListener();

        assertSame(replaced, context.getDescriptor(Value.class));
        assertTrue(hasListeners(context));
    }

    @Test
    public void membersOfABrokerSeeALaterListener() {
        AbstractSession member = session();
        SessionBroker broker = new SessionBroker();
        broker.getSessionsByName().put("member", member);
        delegate.bindEntityListener(broker);
        assertFalse(hasListeners(member));

        addListener();

        assertNotNull(member.getEntityListener());
        assertTrue(hasListeners(member));
    }

    private void addListener() {
        delegate.addListener(Value.class, PrePersist.class, value -> { });
    }

    private static boolean hasListeners(AbstractSession context) {
        return context.getDescriptor(Value.class).getEventManager().hasAnyEventListeners();
    }

    private static ServerSession session() {
        ServerSession session = new ServerSession(new DatabaseLogin());
        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(Value.class);
        session.addDescriptor(descriptor);
        descriptor.getEventManager().initialize(session);
        return session;
    }

    private static AbstractSession context(AbstractSession parent) {
        return new UnitOfWorkImpl(parent, ReferenceMode.HARD);
    }

    /** Like the context of a tenant, which does not use the descriptors of the database session. */
    private AbstractSession contextWithOwnDescriptors() {
        AbstractSession context = context(session());
        assertNotSame(session.getDescriptor(Value.class), context.getDescriptor(Value.class));
        return context;
    }

    public static class Value {
    }
}
