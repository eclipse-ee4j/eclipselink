/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2023 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.internal.sequencing;

import org.eclipse.persistence.exceptions.ConcurrencyException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.databaseaccess.DatasourceAccessor;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.sessions.Login;

class DatabaseSessionConnectionHandler implements SequencingConnectionHandler {
    DatabaseSessionConnectionHandler(DatabaseSessionImpl ownerSession, Login login) {
        this.ownerSession = ownerSession;
        this.login = login;
        accessor = login.buildAccessor();
    }

    DatabaseSessionImpl ownerSession;
    Login login;
    Accessor accessor;
    boolean isBusy;

    @Override
    public void onConnect() {
        if (!isConnected()) {
            accessor.connect(login, ownerSession);
        }
    }

    @Override
    public boolean isConnected() {
        return accessor.isConnected();
    }

    @Override
    public Accessor acquireAccessor() {
        synchronized (this) {
            while (isBusy) {
                try {
                    wait();// Notify is called when connection is released.
                } catch (InterruptedException exception) {
                    throw ConcurrencyException.waitFailureOnSequencingForDatabaseSession(exception);
                }
            }
            isBusy = true;
        }
        // A connection pool drops a dead connection. An external pool gives another one to the next transaction.
        if (!accessor.isValid() && !accessor.usesExternalConnectionPooling()) {
            replaceDeadConnection();
        }
        return accessor;
    }

    private void replaceDeadConnection() {
        Object deadConnection = accessor.getDatasourceConnection();
        try {
            accessor.replaceDeadConnection(ownerSession);
        } catch (Throwable failure) {
            // Also a checked exception that a listener throws in spite of the compiler.
            // The next allocation has to try again.
            accessor.setIsValid(false);
            try {
                if (accessor.getDatasourceConnection() != deadConnection) {
                    // A customizer or listener failed, so the new connection isn't prepared.
                    giveUpConnection();
                }
            } catch (Throwable cleanupFailure) {
                if (cleanupFailure != failure) {
                    failure.addSuppressed(cleanupFailure);
                }
            } finally {
                releaseAccessor(accessor);
            }
            throw failure;
        }
    }

    private void giveUpConnection() {
        if (accessor instanceof DatasourceAccessor datasourceAccessor) {
            datasourceAccessor.giveUpConnection(ownerSession);
        } else {
            accessor.closeConnection();
        }
    }

    @Override
    public synchronized void releaseAccessor(Accessor accessor) {
        isBusy = false;
        notify();
    }

    @Override
    public void onDisconnect() {
        if (isConnected()) {
            accessor.disconnect(ownerSession);
        }
    }

    @Override
    protected void finalize() throws Throwable {
        onDisconnect();
    }
}
