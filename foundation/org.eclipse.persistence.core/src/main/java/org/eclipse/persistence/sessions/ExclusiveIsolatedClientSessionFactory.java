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

package org.eclipse.persistence.sessions;

import java.util.Map;

import org.eclipse.persistence.internal.sessions.ExclusiveIsolatedClientSession;
import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;

/**
 * Constructs an {@link ExclusiveIsolatedClientSession} when the connection
 * policy is exclusive. A class-name property must name an
 * {@link ExclusiveIsolatedClientSession} subclass with a public
 * {@code (ServerSession, ConnectionPolicy, Map)} constructor.
 */
public interface ExclusiveIsolatedClientSessionFactory {

    ExclusiveIsolatedClientSession create(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties);
}
