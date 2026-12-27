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

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.TablePerMultitenantPolicy;
import org.eclipse.persistence.internal.helper.DatabaseTable;

import java.util.HashMap;

/**
 * INTERNAL:
 * Initializes copies of the table per tenant descriptors of a server session that do not belong to
 * a tenant. They can be used to inspect entities, but not to access the database.
 * <p>
 * This is not a client of the server session: it is not acquired or released, raises no session
 * events and never uses a connection.
 */
final class TenantDescriptorSession extends ClientSession {

    TenantDescriptorSession(ServerSession parent) {
        super(parent.getProject().clone());
        this.parent = parent;
        this.name = parent.getName();
        this.connectionPolicy = parent.getDefaultConnectionPolicy();
        this.sessionLog = parent.getSessionLog();
        this.serializer = parent.getSerializer();
        this.broker = parent.getBroker();
        this.descriptors = new HashMap<>(parent.getDescriptors());
        for (ClassDescriptor original : parent.getTablePerTenantDescriptors()) {
            ClassDescriptor descriptor = (ClassDescriptor) original.clone();
            addTablePerTenantDescriptor(descriptor);
            this.descriptors.put(descriptor.getJavaClass(), descriptor);
        }
        for (ClassDescriptor descriptor : getTablePerTenantDescriptors()) {
            TablePerMultitenantPolicy policy = new OriginalTablesPolicy(descriptor);
            descriptor.setMultitenantPolicy(policy);
            policy.setContextTenant("");
        }
        // All of them have a tenant now, so this initializes them.
        updateTablePerTenantDescriptors(null, null);
    }

    /**
     * Keeps the names of the tables. Some fields are shared by all copies of a descriptor, so another
     * name would get into the descriptors of the tenants.
     */
    private static final class OriginalTablesPolicy extends TablePerMultitenantPolicy {

        OriginalTablesPolicy(ClassDescriptor descriptor) {
            super(descriptor);
        }

        @Override
        protected String getTableName(DatabaseTable table, String tenant) {
            return table.getName();
        }
    }
}
