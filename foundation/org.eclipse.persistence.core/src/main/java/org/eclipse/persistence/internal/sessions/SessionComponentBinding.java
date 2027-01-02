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

package org.eclipse.persistence.internal.sessions;

import org.eclipse.persistence.sessions.SessionComponentRegistry;

/**
 * Package-private access to the registry stored on a session.
 * Not a component role and not a persistence-unit property.
 */
public final class SessionComponentBinding {

    private SessionComponentBinding() {
    }

    public static SessionComponentRegistry get(AbstractSession session) {
        return session.getComponentRegistry();
    }

    public static void set(AbstractSession session, SessionComponentRegistry registry) {
        session.setComponentRegistry(registry);
    }
}
