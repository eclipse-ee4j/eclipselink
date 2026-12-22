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

import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.queries.SQLCall;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MySQLPlatformTest {

    private static final LocalTime TIME = LocalTime.of(12, 32, 46, 123456000);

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

    @ParameterizedTest
    @MethodSource("platforms")
    void localTimeIsBoundAsTime(MySQLPlatform platform) throws SQLException {
        List<Object> calls = new ArrayList<>();
        PreparedStatement statement = (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> {
                    calls.add(method.getName());
                    calls.addAll(List.of(args));
                    return null;
                });

        platform.setParameterValueInDatabaseCall(TIME, statement, 1, null);

        assertEquals(List.of("setObject", 1, TIME), calls);
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void unboundLocalTimeIsTimeLiteral(MySQLPlatform platform) {
        StringWriter writer = new StringWriter();
        platform.appendParameterInternal(new SQLCall(), writer, TIME);
        assertEquals("TIME '12:32:46.123456'", writer.toString());
    }

    private static DatabaseException failure(int errorCode) {
        return DatabaseException.sqlException(new SQLException("test", "HY000", errorCode));
    }
}
