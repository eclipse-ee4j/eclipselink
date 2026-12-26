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

/**
 * The session bound for the remote read on this thread.
 * Server dispatch binds the servant session. A client connection binds its
 * own session around the call that decodes the reply. There is no process-wide
 * registry, so another endpoint's mappings are not consulted.
 */
public final class RemoteEndpointTrust {

    private static final ThreadLocal<Session> CURRENT = new ThreadLocal<>();

    private RemoteEndpointTrust() {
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
     * The session bound on this thread, or null when the caller did not bind one.
     */
    public static Session resolve() {
        return CURRENT.get();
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
