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
package org.eclipse.persistence.testing.tests.remotecorba;

import com.sun.corba.ee.impl.naming.cosnaming.TransientNameService;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Properties;

import javax.naming.Context;
import javax.naming.InitialContext;
import javax.naming.NamingException;

import org.eclipse.persistence.testing.framework.TestProblemException;
import org.omg.CORBA.ORB;
import org.omg.CORBA.ORBPackage.InvalidName;
import org.omg.CosNaming.NamingContext;
import org.omg.CosNaming.NamingContextHelper;

/**
 * The CORBA name server of this test JVM. It listens on a free port,
 * so that several test runs can share one machine.
 */
public final class CorbaTestNameServer {

    private static final int MAX_ATTEMPTS = 5;

    private static int port;

    private CorbaTestNameServer() {
    }

    /**
     * Starts the name server, unless it is already running in this JVM.
     */
    public static synchronized void start() {
        // Another process can take the free port before the name server listens on it, then try the next one.
        for (int attempt = 1; port == 0; attempt++) {
            try {
                int freePort;
                try (ServerSocket socket = new ServerSocket(0)) {
                    freePort = socket.getLocalPort();
                }
                Properties properties = createProperties(freePort);
                properties.setProperty("org.omg.CORBA.ORBServerId", "1000000");
                properties.setProperty("com.sun.corba.ee.POA.ORBPersistentServerPort", String.valueOf(freePort));
                new TransientNameService((com.sun.corba.ee.spi.orb.ORB) ORB.init(new String[0], properties));
                port = freePort;
            } catch (IOException | RuntimeException exception) {
                if (attempt == MAX_ATTEMPTS) {
                    throw new TestProblemException("CORBA name server not started:", exception);
                }
            }
        }
    }

    /**
     * Creates an ORB that uses this name server, starts the name server if necessary.
     */
    public static ORB createORB() {
        start();
        return ORB.init(new String[0], createProperties(port));
    }

    /**
     * Returns the root naming context of this name server.
     */
    public static NamingContext getNamingContext(ORB orb) throws InvalidName {
        return NamingContextHelper.narrow(orb.resolve_initial_references("NameService"));
    }

    /**
     * Creates a JNDI context on this name server, starts the name server if necessary.
     */
    public static Context createInitialContext() throws NamingException {
        start();
        Properties environment = new Properties();
        environment.setProperty(Context.INITIAL_CONTEXT_FACTORY, "org.glassfish.jndi.cosnaming.CNCtxFactory");
        environment.setProperty(Context.STATE_FACTORIES, "org.glassfish.jndi.cosnaming.RemoteToCorba");
        environment.setProperty(Context.PROVIDER_URL, "iiop://localhost:" + port);
        return new InitialContext(environment);
    }

    private static Properties createProperties(int port) {
        Properties properties = new Properties();
        properties.setProperty("org.omg.CORBA.ORBClass", "com.sun.corba.ee.impl.orb.ORBImpl");
        properties.setProperty("org.omg.CORBA.ORBInitialHost", "localhost");
        properties.setProperty("org.omg.CORBA.ORBInitialPort", String.valueOf(port));
        return properties;
    }
}
