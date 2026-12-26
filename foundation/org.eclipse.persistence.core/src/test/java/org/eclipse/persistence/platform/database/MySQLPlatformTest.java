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

import java.io.IOException;
import java.io.StringWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.stream.Stream;

import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.internal.databaseaccess.Accessor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
import org.eclipse.persistence.mappings.OneToManyMapping;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    @ParameterizedTest
    @MethodSource("platforms")
    void lockWaitThatRollsBackTheTransactionIsNoLockTimeout(MySQLPlatform platform) {
        assertFalse(platform.isLockTimeoutException(failure(1205, 1)));
        assertTrue(platform.isLockTimeoutException(failure(3572, 1)));
        // each connection can use another server
        assertTrue(platform.isLockTimeoutException(failure(1205, 0)));
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void unknownSettingIsNoLockTimeout(MySQLPlatform platform) {
        assertFalse(platform.isLockTimeoutException(failure(1205, null)));
        assertTrue(platform.isLockTimeoutException(failure(3572, null)));

        DatabaseException noAccessor = failure(1205, 0);
        noAccessor.setAccessor(null);
        assertFalse(platform.isLockTimeoutException(noAccessor));

        DatabaseException noConnection = failure(1205, 0);
        noConnection.setAccessor(new DatabaseAccessor());
        assertFalse(platform.isLockTimeoutException(noConnection));
    }

    @ParameterizedTest
    @MethodSource("platforms")
    void lockErrorOfOtherStatementIsNoLockTimeout(MySQLPlatform platform) {
        for (int errorCode : new int[] {1205, 3572}) {
            // a batch of one statement has the call of its update, a larger batch has no call
            DatabaseException batch = failure(errorCode, 0);
            ((SQLCall) batch.getCall()).returnNothing();
            assertFalse(platform.isLockTimeoutException(batch));
            batch.setCall(null);
            assertFalse(platform.isLockTimeoutException(batch));

            DatabaseException query = failure(errorCode, 0);
            query.setQuery(new ReadAllQuery());
            assertTrue(platform.isLockTimeoutException(query));
            query.getQuery().setSourceMapping(new OneToManyMapping());
            assertFalse(platform.isLockTimeoutException(query));
        }
    }

    @Test
    void nativeLiteralsKeepTheFraction() throws IOException {
        assertEquals("'2026-01-02 14:30:25'", literal(true, 0));
        assertEquals("'2026-01-02 14:30:25.5'", literal(true, 500_000_000));
        assertEquals("'2026-01-02 14:30:25.000001'", literal(true, 1_000));
        // the server has microseconds, so the rest is cut off
        assertEquals("'2026-01-02 14:30:25.999999'", literal(true, 999_999_999));
        assertEquals("'2026-01-02 14:30:25'", literal(true, 999));
        // before MySQL 5.6.4
        assertEquals("'2026-01-02 14:30:25'", literal(false, 500_000_000));

        assertEquals("'2026-01-02 14:30:25'", calendarLiteral(true, 0));
        assertEquals("'2026-01-02 14:30:25.05'", calendarLiteral(true, 50));
        assertEquals("'2026-01-02 14:30:25'", calendarLiteral(false, 50));
    }

    private static String literal(boolean fractional, int nanos) throws IOException {
        StringWriter writer = new StringWriter();
        nativePlatform(fractional).appendTimestamp(Timestamp.valueOf(LocalDateTime.of(2026, 1, 2, 14, 30, 25, nanos)), writer);
        return writer.toString();
    }

    private static String calendarLiteral(boolean fractional, int millis) throws IOException {
        Calendar calendar = new GregorianCalendar(2026, Calendar.JANUARY, 2, 14, 30, 25);
        calendar.set(Calendar.MILLISECOND, millis);
        StringWriter writer = new StringWriter();
        nativePlatform(fractional).appendCalendar(calendar, writer);
        return writer.toString();
    }

    private static MySQLPlatform nativePlatform(boolean fractional) {
        MySQLPlatform platform = new MySQLPlatform() {
            @Override
            public boolean supportsFractionalTime() {
                return fractional;
            }
        };
        platform.setUsesNativeSQL(true);
        return platform;
    }

    // An accessor whose connection returns the value of innodb_rollback_on_timeout, or fails if it is null
    private static Accessor accessor(Integer rollbackOnTimeout) {
        Connection connection = proxy(Connection.class, (proxy, method, args) -> proxy(Statement.class, (statement, call, sql) -> {
            if (call.getName().equals("close")) {
                return null;
            }
            if (rollbackOnTimeout == null) {
                throw new SQLException("Unknown system variable", "HY000", 1193);
            }
            return proxy(ResultSet.class, (result, read, column) -> switch (read.getName()) {
                case "next" -> true;
                case "getInt" -> rollbackOnTimeout;
                default -> null;
            });
        }));
        return proxy(Accessor.class, (proxy, method, args) -> connection);
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    private static DatabaseException failure(int errorCode) {
        return failure(errorCode, 0);
    }

    private static DatabaseException failure(int errorCode, Integer rollbackOnTimeout) {
        return DatabaseException.sqlException(new SQLException("test", "HY000", errorCode), new SQLCall(),
                accessor(rollbackOnTimeout), null, false);
    }
}
