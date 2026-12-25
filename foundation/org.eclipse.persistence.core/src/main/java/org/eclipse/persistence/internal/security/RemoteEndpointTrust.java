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

package org.eclipse.persistence.internal.security;

import org.eclipse.persistence.sessions.Session;

import java.util.Collections;
import java.util.Iterator;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Mapped classes a remote read may accept without a session argument.
 * One live remote endpoint is that endpoint. More than one is not a union:
 * the read uses only the session bound on this thread.
 * This is not the old process-wide project registry.
 */
public final class RemoteEndpointTrust {

    private static final ThreadLocal<Session> CURRENT = new ThreadLocal<>();
    private static final Set<Session> ENDPOINTS = Collections.newSetFromMap(
            Collections.synchronizedMap(new WeakHashMap<>()));

    private RemoteEndpointTrust() {
    }

    /**
     * A remote controller or client session. A logged-out session must be removed.
     */
    public static void register(Session session) {
        if (session != null) {
            ENDPOINTS.add(session);
        }
    }

    public static void unregister(Session session) {
        if (session != null) {
            ENDPOINTS.remove(session);
        }
    }

    /**
     * Bind {@code session} for remote reads on this thread. A null session does not bind.
     * {@link #exit} restores the previous binding.
     */
    public static Binding enter(Session session) {
        if (session == null) {
            return Binding.NONE;
        }
        Binding binding = new Binding(true, CURRENT.get());
        CURRENT.set(session);
        return binding;
    }

    public static void exit(Binding binding) {
        if (binding == null || !binding.active) {
            return;
        }
        if (binding.previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(binding.previous);
        }
    }

    /**
     * The session whose mapped classes a sessionless remote read may accept.
     * The thread binding wins. Otherwise the only live endpoint. Two endpoints
     * and no binding return null.
     */
    public static Session resolve() {
        Session current = CURRENT.get();
        if (current != null) {
            return current;
        }
        Session sole = null;
        synchronized (ENDPOINTS) {
            Iterator<Session> endpoints = ENDPOINTS.iterator();
            while (endpoints.hasNext()) {
                Session next = endpoints.next();
                if (next == null) {
                    endpoints.remove();
                    continue;
                }
                if (sole != null) {
                    return null;
                }
                sole = next;
            }
        }
        return sole;
    }

    public static final class Binding {
        static final Binding NONE = new Binding(false, null);

        final boolean active;
        final Session previous;

        private Binding(boolean active, Session previous) {
            this.active = active;
            this.previous = previous;
        }
    }
}
