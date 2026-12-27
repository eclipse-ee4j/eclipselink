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
package org.eclipse.persistence.testing.tests.remote;

import org.eclipse.persistence.sessions.coordination.RemoteCommandManager;
import org.eclipse.persistence.testing.framework.TestProblemException;

import java.io.IOException;
import java.net.ServerSocket;
import java.rmi.registry.LocateRegistry;

/**
 * The RMI registry of this test JVM. It listens on a free port, not on the default port 1099,
 * so that several test runs can share one machine.
 */
public final class RMITestRegistry {

    private static final int MAX_ATTEMPTS = 5;

    private static int port;

    private RMITestRegistry() {
    }

    /**
     * Starts the registry, unless it is already running in this JVM.
     */
    public static synchronized void start() {
        // Another process can take the free port before the registry listens on it, then try the next one.
        for (int attempt = 1; port == 0; attempt++) {
            try {
                int freePort;
                try (ServerSocket socket = new ServerSocket(0)) {
                    freePort = socket.getLocalPort();
                }
                LocateRegistry.createRegistry(freePort);
                port = freePort;
            } catch (IOException exception) {
                if (attempt == MAX_ATTEMPTS) {
                    throw new TestProblemException("RMI registry not started:", exception);
                }
            }
        }
    }

    /**
     * Returns the URL of the registry, starts the registry if necessary.
     */
    public static String getUrl() {
        start();
        return "rmi://localhost:" + port;
    }

    /**
     * Returns the URL of an object in the registry, starts the registry if necessary.
     */
    public static String getUrl(String name) {
        return getUrl() + "/" + name;
    }

    /**
     * Lets the command manager use this registry, and a channel of its own: all test runs in the
     * network share the multicast group, and on the default channel they would connect to each other.
     */
    public static void configure(RemoteCommandManager commandManager) {
        commandManager.setUrl(getUrl());
        commandManager.setChannel("test-" + ProcessHandle.current().pid() + "-" + port);
    }
}
