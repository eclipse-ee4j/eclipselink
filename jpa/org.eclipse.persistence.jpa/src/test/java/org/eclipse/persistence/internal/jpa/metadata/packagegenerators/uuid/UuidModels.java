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
package org.eclipse.persistence.internal.jpa.metadata.packagegenerators.uuid;

import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;

/** Entities of a package with a generator that has the name of the default UUID generator. */
public final class UuidModels {
    private UuidModels() {
    }

    @Entity(name = "UuidByUuid")
    public static class ByUuid {
        @Id
        @GeneratedValue
        UUID id;
    }

    @Entity(name = "UuidByName")
    public static class ByName {
        @Id
        @GeneratedValue(generator = "SEQ_GEN_UUID")
        int id;
    }
}
