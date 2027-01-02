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

import java.util.Map;

import org.eclipse.persistence.sessions.ClientSessionFactory;

/**
 * Default {@link ClientSessionFactory}. Executes {@code new ClientSession}.
 */
public final class DefaultClientSessionFactory implements ClientSessionFactory {

    public static final DefaultClientSessionFactory INSTANCE = new DefaultClientSessionFactory();

    DefaultClientSessionFactory() {
    }

    @Override
    public ClientSession create(ServerSession parent, ConnectionPolicy connectionPolicy, Map properties) {
        return new ClientSession(parent, connectionPolicy, properties);
    }
}
