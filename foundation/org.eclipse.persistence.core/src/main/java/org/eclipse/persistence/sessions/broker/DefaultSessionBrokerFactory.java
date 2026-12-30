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

package org.eclipse.persistence.sessions.broker;

import java.util.Map;

import org.eclipse.persistence.sessions.SessionBrokerFactory;

/**
 * Default {@link SessionBrokerFactory}. Lives beside {@link SessionBroker} so
 * the default class can call the protected {@code (Map)} constructor.
 */
public final class DefaultSessionBrokerFactory implements SessionBrokerFactory {

    public static final DefaultSessionBrokerFactory INSTANCE = new DefaultSessionBrokerFactory();

    DefaultSessionBrokerFactory() {
    }

    @Override
    public SessionBroker create() {
        return new SessionBroker();
    }

    @Override
    public SessionBroker create(Map sessionNamesByClass) {
        return new SessionBroker(sessionNamesByClass);
    }
}
