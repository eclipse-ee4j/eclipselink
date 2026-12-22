/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.platform.database;

import java.sql.SQLException;
import java.util.stream.Stream;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MySQLPlatformTest {

    static Stream<MySQLPlatform> platforms() {
        return Stream.of(new MySQLPlatform(), new MariaDBPlatform());
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void lockErrorsAreLockTimeouts(MySQLPlatform platform) {
        assertTrue(platform.isLockTimeoutException(failure(1205)));
        assertTrue(platform.isLockTimeoutException(failure(3572)));
        // 1213 is a deadlock, which rolls back the transaction
        assertFalse(platform.isLockTimeoutException(failure(1213)));
        assertFalse(platform.isLockTimeoutException(failure(1062)));
    }

    private static DatabaseException failure(int errorCode) {
        return DatabaseException.sqlException(new SQLException("test", "HY000", errorCode));
    }
}
