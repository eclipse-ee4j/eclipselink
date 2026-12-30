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

import org.eclipse.persistence.sessions.server.ConnectionPolicy;
import org.eclipse.persistence.sessions.server.ServerSession;

/**
 * Constructs a {@link ServerSession} for a persistence unit or native project.
 * Register an implementation with {@link SessionComponentRegistry} to select a
 * subclass. A class-name property must name a {@link ServerSession} subclass
 * that declares the public constructors listed on this factory.
 */
public interface ServerSessionFactory {

    ServerSession create(Project project);

    ServerSession create(Project project, int min, int max);

    ServerSession create(Project project, int initial, int min, int max);

    ServerSession create(Project project, ConnectionPolicy defaultConnectionPolicy);
}
