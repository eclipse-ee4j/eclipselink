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
package org.eclipse.persistence.internal.jpa;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The port of the RMI registry has to be the one {@link java.rmi.Naming} uses for the same name.
 */
class EntityManagerSetupImplRegistryPortTest {

    @ParameterizedTest
    @CsvSource({
            // plain name
            "name, 1099",
            // URL with and without port
            "rmi://localhost:2099/name, 2099",
            "rmi://localhost/name, 1099",
            "rmi://localhost:/name, 1099",
            "rmi://[::1]:2099/name, 2099",
            // no scheme
            "//localhost:2099/name, 2099",
            "//localhost/name, 1099",
            // no host
            "rmi://:2099/name, 2099",
            "//:2099/name, 2099",
            "rmi://:/name, 1099",
            "rmi:///name, 1099",
            // malformed, Naming rejects them
            "rmi://localhost:abc/name, 1099",
            "rmi://:abc/name, 1099",
            "my name, 1099"
    })
    void registryPort(String serverName, int port) {
        assertEquals(port, EntityManagerSetupImpl.getRegistryPort(serverName));
    }
}
