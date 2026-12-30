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

package org.eclipse.persistence.sessions.server;

import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.ServerSessionFactory;

/**
 * Default {@link ServerSessionFactory}. Executes the historic {@code new ServerSession} expressions.
 */
public final class DefaultServerSessionFactory implements ServerSessionFactory {

    public static final DefaultServerSessionFactory INSTANCE = new DefaultServerSessionFactory();

    DefaultServerSessionFactory() {
    }

    @Override
    public ServerSession create(Project project) {
        return new ServerSession(project);
    }

    @Override
    public ServerSession create(Project project, int min, int max) {
        return new ServerSession(project, min, max);
    }

    @Override
    public ServerSession create(Project project, int initial, int min, int max) {
        return new ServerSession(project, initial, min, max);
    }

    @Override
    public ServerSession create(Project project, ConnectionPolicy defaultConnectionPolicy) {
        return new ServerSession(project, defaultConnectionPolicy);
    }
}
