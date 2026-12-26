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

package org.eclipse.persistence.testing.tests.junit;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.sql.SQLException;
import java.util.List;

import jakarta.resource.ResourceException;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.eis.EISAccessor;
import org.eclipse.persistence.eis.EISException;
import org.eclipse.persistence.eis.interactions.MappedInteraction;
import org.eclipse.persistence.exceptions.DatabaseException;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.exceptions.i18n.ExceptionMessageGenerator;
import org.eclipse.persistence.internal.databaseaccess.DatabaseAccessor;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.InsertObjectQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.StoredProcedureCall;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class DatabaseExceptionTest {

    private static final String CALL_SQL = "SELECT call_value FROM call_table";
    private static final String QUERY_SQL = "SELECT query_value FROM query_table";
    private static final String BIND_VALUE = "synthetic_bind_value";
    private static final String DATABASE_ERROR_REASON = "deferred batch preparation failed";
    private static final String SQL_STATE = "42000";
    private static final int VENDOR_CODE = 1234;

    @Test
    public void testMessageWithoutInternalException() {
        DatabaseException exception = DatabaseException.databaseAccessorNotConnected();
        String message = exception.getMessage();
        exception.setSession(createSession(SessionLog.FINE));
        exception.setCall(new SQLCall(CALL_SQL));
        exception.setQuery(new DataReadQuery(QUERY_SQL));
        assertEquals(message, exception.getMessage());
    }

    // DatabaseException test. Verify that missing session does not hide the database error.
    @Test
    public void testMessageWithoutSession() {
        DataReadQuery query = new DataReadQuery(QUERY_SQL);
        DatabaseException exception = createExceptionWithoutSession(query);

        String message = assertDoesNotThrow(exception::getMessage);
        assertTrue(message.contains(DATABASE_ERROR_REASON));
        assertTrue(message.contains(Integer.toString(VENDOR_CODE)));
        assertMessageDoesNotContainSql(message);
    }

    // DatabaseException test. Verify that a missing session does not break wrapped exceptions.
    @Test
    public void testWrappedMessageWithoutSession() {
        RuntimeException wrapped = assertDoesNotThrow(
                () -> new RuntimeException(createExceptionWithoutSession(new DataReadQuery(QUERY_SQL))));

        assertTrue(wrapped.getMessage().contains(DATABASE_ERROR_REASON));
        assertMessageDoesNotContainSql(wrapped.getMessage());
    }

    // DatabaseException test. Verify that SQL logging OFF hides both call and query SQL.
    @Test
    public void testMessageWithSqlLoggingOff() {
        DatabaseSessionImpl session = createSession(SessionLog.OFF);
        DatabaseException exception = executeFailedQuery(session, new DatabaseExceptionThrowingQuery(QUERY_SQL));

        assertMessageDoesNotContainSql(exception.getMessage());
        assertMessageDoesNotContainSql(new RuntimeException(exception).getMessage());
    }

    @Test
    public void testBoundParametersRespectSqlAndParameterLogging() {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        session.setSessionLog(new DefaultSessionLog());
        SessionLog log = session.getSessionLog();
        log.setLevel(SessionLog.INFO);
        DataReadQuery query = new DataReadQuery(QUERY_SQL);
        query.setSession(session);
        SQLCall call = new SQLCall(CALL_SQL + " WHERE id = ?");
        call.setQuery(query);
        call.getParameters().add(BIND_VALUE);
        SQLException cause = new SQLException(DATABASE_ERROR_REASON, SQL_STATE, VENDOR_CODE);
        DatabaseException exception = DatabaseException.sqlException(cause, call, new DatabaseAccessor(), session, false);
        exception.setQuery(query);

        assertNull(exception.getSession());
        String info = new RuntimeException(exception).getMessage();
        assertMessageContainsSql(info);
        assertFalse(info.contains(BIND_VALUE));
        log.setShouldDisplayData(true);
        assertTrue(exception.getMessage().contains(BIND_VALUE));

        log.setLevel(SessionLog.OFF, SessionLog.SQL);
        String off = new RuntimeException(exception).getMessage();
        assertMessageDoesNotContainSql(off);
        assertTrue(off.contains(DATABASE_ERROR_REASON));
        assertTrue(off.contains(Integer.toString(VENDOR_CODE)));
        assertSame(cause, exception.getCause());
        assertEquals(VENDOR_CODE, exception.getDatabaseErrorCode());

        log.setLevel(SessionLog.FINE, SessionLog.SQL);
        assertTrue(exception.getMessage().contains(BIND_VALUE));
        log.setLevel(SessionLog.FINE);
        log.setShouldDisplayData(false);
        String hiddenParameters = exception.getMessage();
        assertMessageContainsSql(hiddenParameters);
        assertFalse(hiddenParameters.contains(BIND_VALUE));
    }

    private static List<Arguments> interactionSettings() {
        return List.of(Arguments.of(SessionLog.INFO, SessionLog.INFO, null, false),
                Arguments.of(SessionLog.INFO, SessionLog.INFO, true, true),
                Arguments.of(SessionLog.INFO, SessionLog.OFF, true, false),
                Arguments.of(SessionLog.FINE, SessionLog.FINE, false, false),
                Arguments.of(SessionLog.FINE, SessionLog.FINE, true, true),
                Arguments.of(SessionLog.INFO, SessionLog.FINE, null, false),
                Arguments.of(SessionLog.FINE, SessionLog.INFO, null, true));
    }

    @ParameterizedTest
    @MethodSource("interactionSettings")
    public void testEISInteractionRespectsLoggingSettings(int level, int sqlLevel, Boolean displayData, boolean valueVisible) {
        DatabaseSessionImpl session = createSession(sqlLevel);
        session.getSessionLog().setLevel(level);
        session.getSessionLog().setShouldDisplayData(displayData);
        boolean sqlEnabled = sqlLevel != SessionLog.OFF;
        DatabaseRecord row = new DatabaseRecord();
        row.put("NAME", BIND_VALUE);
        MappedInteraction call = new MappedInteraction();
        call.setFunctionName("employeeFunction");
        call.translate(null, row, session);
        DataReadQuery read = new DataReadQuery();
        read.setName("findEmployees");
        class Employee {
            @Override
            public String toString() {
                assertTrue(valueVisible, "The entity must not be formatted when data is hidden");
                return "synthetic_entity_value";
            }
        }
        InsertObjectQuery insert = new InsertObjectQuery(new Employee());
        for (DatabaseQuery query : List.of(read, insert)) {
            call.setQuery(query);
            ResourceException cause = new ResourceException("Interaction failed");
            EISException failure = EISException.resourceException(cause, call, new EISAccessor(), session);
            failure.setQuery(query);

            assertSame(cause, failure.getCause());
            for (String message : List.of(failure.getMessage(), new RuntimeException(failure).getMessage())) {
                assertTrue(message.contains(cause.getMessage()));
                assertEquals(sqlEnabled, message.contains(ExceptionMessageGenerator.getHeader("CallHeader")));
                assertEquals(sqlEnabled, message.contains("MappedInteraction"));
                assertEquals(sqlEnabled, message.contains("employeeFunction"));
                assertEquals(sqlEnabled, message.contains(ExceptionMessageGenerator.getHeader("QueryHeader")));
                assertEquals(sqlEnabled, message.contains(query.getClass().getSimpleName()));
                assertEquals(sqlEnabled && query == read, message.contains("findEmployees"));
                assertEquals(sqlEnabled && query == insert && !valueVisible, message.contains("InsertObjectQuery(Employee)"));
                assertEquals(valueVisible, message.contains(BIND_VALUE));
                assertEquals(valueVisible && query == insert, message.contains("synthetic_entity_value"));
            }
        }
    }

    private static List<Arguments> writeQuerySettings() {
        return List.of(Arguments.of(SessionLog.INFO, null, false),
                Arguments.of(SessionLog.FINE, false, false),
                Arguments.of(SessionLog.INFO, true, true),
                Arguments.of(SessionLog.OFF, true, false));
    }

    @ParameterizedTest
    @MethodSource("writeQuerySettings")
    public void testObjectWriteRespectsParameterLogging(int level, Boolean displayData, boolean valueVisible) {
        DatabaseSessionImpl session = createSession(level);
        session.getSessionLog().setLevel(level);
        session.getSessionLog().setShouldDisplayData(displayData);
        class Employee {
            @Override
            public String toString() {
                assertTrue(valueVisible, "The entity must not be formatted when data is hidden");
                return BIND_VALUE;
            }
        }
        InsertObjectQuery query = new InsertObjectQuery(new Employee());
        query.setSession(session);
        SQLCall call = new SQLCall("INSERT INTO call_table (call_value) VALUES (?)");
        call.setQuery(query);
        call.getParameters().add(BIND_VALUE);
        DatabaseException database = DatabaseException.sqlException(
                new SQLException(DATABASE_ERROR_REASON, SQL_STATE, VENDOR_CODE),
                call, new DatabaseAccessor(), session, false);
        database.setQuery(query);
        QueryException invalid = QueryException.invalidQuery(query);
        invalid.setSession(session);

        String description = "InsertObjectQuery(" + (valueVisible ? BIND_VALUE : "Employee") + ")";
        for (RuntimeException failure : List.of(database, invalid)) {
            for (String message : List.of(failure.getMessage(), new RuntimeException(failure).getMessage())) {
                assertEquals(level != SessionLog.OFF, message.contains("InsertObjectQuery"));
                assertEquals(level != SessionLog.OFF, message.contains(description));
                assertEquals(valueVisible, message.contains(BIND_VALUE));
                if (failure == database) {
                    assertEquals(level != SessionLog.OFF, message.contains(call.getSQLString()));
                    assertEquals(level != SessionLog.OFF && !valueVisible, message.contains("1 parameter bound"));
                }
            }
        }
    }

    @Test
    public void testMaskedWriteQueryWithMissingOrUnnamedObject() {
        DatabaseSessionImpl session = createSession(SessionLog.INFO);
        session.getSessionLog().setShouldDisplayData(false);
        InsertObjectQuery query = new InsertObjectQuery();
        QueryException exception = QueryException.invalidQuery(query);
        exception.setSession(session);
        assertTrue(exception.getMessage().endsWith("InsertObjectQuery"));

        ClassDescriptor descriptor = new ClassDescriptor();
        descriptor.setJavaClass(DatabaseExceptionTest.class);
        query.setDescriptor(descriptor);
        assertTrue(exception.getMessage().endsWith("InsertObjectQuery(DatabaseExceptionTest)"));

        query.setObject(new Object() {});
        assertTrue(exception.getMessage().endsWith("InsertObjectQuery"));
    }

    @Test
    public void testCallerControlsDiagnosticsWithMissingOrDifferentCallSession() {
        DatabaseSessionImpl accessorSession = createSession(SessionLog.FINE);
        accessorSession.getSessionLog().setShouldDisplayData(true);
        DatabaseSessionImpl caller = createSession(SessionLog.OFF);
        caller.getSessionLog().setShouldDisplayData(false);
        DataReadQuery query = new DataReadQuery(QUERY_SQL);
        query.setSession(accessorSession);
        for (DatabaseCall call : List.of(new SQLCall(), new StoredProcedureCall())) {
            call.setQueryString(CALL_SQL + " WHERE id = ?");
            call.getParameters().add(BIND_VALUE);
            DatabaseException exception = DatabaseException.sqlException(
                    new SQLException(DATABASE_ERROR_REASON, SQL_STATE, VENDOR_CODE),
                    call, new DatabaseAccessor(), accessorSession, false);
            exception.setQuery(query);
            exception.setSession(caller);
            assertMessageDoesNotContainSql(new RuntimeException(exception).getMessage());

            caller.getSessionLog().setLevel(SessionLog.FINE, SessionLog.SQL);
            String noQuery = exception.getMessage();
            assertMessageContainsSql(noQuery);
            assertFalse(noQuery.contains(BIND_VALUE));
            call.setQuery(query);
            String differentSession = new RuntimeException(exception).getMessage();
            assertMessageContainsSql(differentSession);
            assertFalse(differentSession.contains(BIND_VALUE));
            assertSame(accessorSession, query.getSession());
            caller.getSessionLog().setLevel(SessionLog.OFF, SessionLog.SQL);
        }
    }

    // DatabaseException test. Verify that a failed query can be prepared again normally.
    @Test
    public void testFormattingAfterRepreparation() {
        DatabaseSessionImpl session = createSession(SessionLog.OFF);
        DataReadQuery query = new DatabaseExceptionThrowingQuery(QUERY_SQL);

        DatabaseException exception = executeFailedQuery(session, query);
        assertMessageDoesNotContainSql(exception.getMessage());

        query.setIsPrepared(false);
        assertDoesNotThrow(() -> query.prepareCall(session, null));
        assertTrue(query.isPrepared());
        assertTrue(query.toString().contains(QUERY_SQL));
    }

    // DatabaseException test. Verify that a failed query retains normal formatting after deserialization.
    @Test
    public void testFormattingAfterDeserialization() throws IOException, ClassNotFoundException {
        DatabaseSessionImpl session = createSession(SessionLog.OFF);
        DataReadQuery query = new DatabaseExceptionThrowingQuery(QUERY_SQL);

        DatabaseException exception = executeFailedQuery(session, query);
        assertMessageDoesNotContainSql(exception.getMessage());

        DataReadQuery deserializedQuery = deserialize(serialize(query));
        assertTrue(deserializedQuery.toString().contains(QUERY_SQL));
    }

    @ParameterizedTest
    @ValueSource(ints = {SessionLog.ALL, SessionLog.FINEST, SessionLog.FINER, SessionLog.FINE,
            SessionLog.CONFIG, SessionLog.INFO, SessionLog.WARNING, SessionLog.SEVERE})
    public void testDeferredFailureWithSqlLoggingEnabled(int level) {
        DatabaseSessionImpl session = createSession(level);
        session.getSessionLog().setLevel(SessionLog.OFF);
        DatabaseException exception = DatabaseException.sqlException(
                new SQLException(DATABASE_ERROR_REASON, SQL_STATE, VENDOR_CODE),
                new SQLCall(CALL_SQL), null, session, false);
        exception.setQuery(new DataReadQuery(QUERY_SQL));
        assertNull(exception.getSession());
        assertMessageContainsSql(exception.getMessage());
        assertMessageContainsSql(new RuntimeException(exception).getMessage());

        session.setLoggingOff(true);
        assertMessageDoesNotContainSql(exception.getMessage());
        assertMessageDoesNotContainSql(new RuntimeException(exception).getMessage());
        exception.setSession(createSession(level));
        assertMessageContainsSql(exception.getMessage());
    }

    private byte[] serialize(DataReadQuery query) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(query);
        }
        return bytes.toByteArray();
    }

    private DataReadQuery deserialize(byte[] bytes) throws IOException, ClassNotFoundException {
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            return (DataReadQuery) input.readObject();
        }
    }

    private DatabaseException createExceptionWithoutSession(DataReadQuery query) {
        DatabaseException exception = DatabaseException.sqlException(
                new SQLException(DATABASE_ERROR_REASON, SQL_STATE, VENDOR_CODE),
                new SQLCall(CALL_SQL), null, null, false);
        exception.setQuery(query);
        return exception;
    }

    private DatabaseSessionImpl createSession(int sqlLogLevel) {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        DefaultSessionLog log = new DefaultSessionLog();
        log.setLevel(sqlLogLevel, SessionLog.SQL);
        session.setSessionLog(log);
        return session;
    }

    private DatabaseException executeFailedQuery(DatabaseSessionImpl session, DataReadQuery query) {
        return assertThrows(DatabaseException.class, () -> session.executeQuery(query, null, 0));
    }

    private void assertMessageContainsSql(String message) {
        assertTrue(message.contains(ExceptionMessageGenerator.getHeader("CallHeader")));
        assertTrue(message.contains(ExceptionMessageGenerator.getHeader("QueryHeader")));
        assertTrue(message.contains(CALL_SQL));
        assertTrue(message.contains(QUERY_SQL));
    }

    private void assertMessageDoesNotContainSql(String message) {
        assertFalse(message.contains(ExceptionMessageGenerator.getHeader("CallHeader")));
        assertFalse(message.contains(ExceptionMessageGenerator.getHeader("QueryHeader")));
        assertFalse(message.contains(CALL_SQL));
        assertFalse(message.contains(QUERY_SQL));
        assertFalse(message.contains(BIND_VALUE));
    }

    private static class DatabaseExceptionThrowingQuery extends DataReadQuery {
        private DatabaseExceptionThrowingQuery(String sql) {
            super(sql);
        }

        @Override
        public Object execute(AbstractSession session, AbstractRecord translationRow) {
            throw DatabaseException.sqlException(
                    new SQLException(DATABASE_ERROR_REASON, SQL_STATE, VENDOR_CODE),
                    new SQLCall(CALL_SQL), null, null, false);
        }
    }
}
