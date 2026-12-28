/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.testing.tests.remotecorba.suncorba;

import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.remote.corba.sun.CORBAConnection;
import org.eclipse.persistence.testing.tests.remote.RemoteConnectionExceptionsTest;
import org.eclipse.persistence.testing.tests.remotecorba.CorbaTestNameServer;
import org.omg.CosNaming.NameComponent;
import org.omg.CosNaming.NamingContext;

public class CORBAConnectionExceptionsTest extends RemoteConnectionExceptionsTest {

    public CORBAConnectionExceptionsTest(int mode) {
        super(mode, CORBAConnection.class);
    }

    @Override
    public void setup() throws Exception {
        Session session = new DatabaseSessionImpl();
        session.setProperty("TransporterGenerator", generator);
        CORBAServerManagerController.start(session, getNameToBind(), "org.eclipse.persistence.testing.tests.remotecorba.suncorba.CORBARemoteSessionControllerDispatcherForTestingExceptions");

        NamingContext ncRef = CorbaTestNameServer.getNamingContext(CorbaTestNameServer.createORB());
        NameComponent nc = new NameComponent(getNameToBind(), "");
        NameComponent[] path = { nc };
        CORBAServerManager manager = CORBAServerManagerHelper.narrow(ncRef.resolve(path));
        CORBAConnection corbaConnection = new CORBAConnection(manager.createRemoteSessionController());
        setRemoteConnection(corbaConnection);
    }

    @Override
    public void reset() throws Exception {
        NamingContext ncRef = CorbaTestNameServer.getNamingContext(CorbaTestNameServer.createORB());
        NameComponent nc = new NameComponent(getNameToBind(), "");
        NameComponent[] path = { nc };
        ncRef.unbind(path);
    }

}
