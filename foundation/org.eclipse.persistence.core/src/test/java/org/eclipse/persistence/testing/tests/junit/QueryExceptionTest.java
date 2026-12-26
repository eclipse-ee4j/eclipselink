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
import java.util.List;

import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.exceptions.i18n.ExceptionMessageGenerator;
import org.eclipse.persistence.internal.expressions.SQLSelectStatement;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.CursoredStream;
import org.eclipse.persistence.queries.CursoredStreamPolicy;
import org.eclipse.persistence.queries.DataReadQuery;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.DeleteAllQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.queries.SQLCall;
import org.eclipse.persistence.queries.ScrollableCursor;
import org.eclipse.persistence.queries.ScrollableCursorPolicy;
import org.eclipse.persistence.queries.ValueReadQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class QueryExceptionTest {

    private static final String QUERY_SQL = "SELECT query_value FROM query_table";

    // QueryException test. Verify that missing session does not expose query SQL.
    @Test
    public void testMessageWithoutSession() {
        QueryException exception = createExceptionWithoutSession(new DataReadQuery(QUERY_SQL));

        String message = assertDoesNotThrow(exception::getMessage);
        assertMessageDoesNotContainSql(message);
    }

    // QueryException test. Verify that a missing session does not expose query SQL through a wrapper.
    @Test
    public void testWrappedMessageWithoutSession() {
        RuntimeException wrapped = assertDoesNotThrow(
                () -> new RuntimeException(createExceptionWithoutSession(new DataReadQuery(QUERY_SQL))));

        assertMessageDoesNotContainSql(wrapped.getMessage());
    }

    // QueryException test. Verify that SQL logging OFF hides query SQL.
    @Test
    public void testMessageWithSqlLoggingOff() {
        DatabaseSessionImpl session = createSession(SessionLog.OFF);
        QueryException exception = executeFailedQuery(session, new QueryExceptionThrowingQuery(QUERY_SQL));

        assertMessageDoesNotContainSql(exception.getMessage());
        assertMessageDoesNotContainSql(new RuntimeException(exception).getMessage());
    }

    @ParameterizedTest
    @ValueSource(ints = {SessionLog.INFO, SessionLog.FINE, SessionLog.OFF})
    public void testCursorFailuresUseCapturedSession(int level) {
        DatabaseSessionImpl session = createSession(level);
        DataReadQuery query = new DataReadQuery(QUERY_SQL);
        query.setSession(session);
        SQLCall call = new SQLCall(QUERY_SQL);
        CursoredStreamPolicy policy = new CursoredStreamPolicy(query, 0, 1);
        CursoredStream stream = new CursoredStream(call, policy);
        ScrollableCursor cursor = new ScrollableCursor(call, new ScrollableCursorPolicy(query, 1)) {
            @Override
            public int getPosition() {
                return 0; // Empty cursor without a JDBC result set.
            }
        };

        QueryException single = assertThrows(QueryException.class, stream::read);
        query.setSession(createSession(level == SessionLog.OFF ? SessionLog.FINE : SessionLog.OFF));
        assertCursorFailure(single, QueryException.READ_BEYOND_QUERY, query, session, level);
        assertCursorFailure(assertThrows(QueryException.class, () -> stream.read(2)),
                QueryException.READ_BEYOND_QUERY, query, session, level);
        assertCursorFailure(assertThrows(QueryException.class, cursor::next),
                QueryException.READ_BEYOND_QUERY, query, session, level);
        assertCursorFailure(assertThrows(QueryException.class, cursor::previous),
                QueryException.READ_BEYOND_QUERY, query, session, level);
        assertCursorFailure(assertThrows(QueryException.class, stream::size),
                QueryException.ADDITIONAL_SIZE_QUERY_NOT_SPECIFIED, query, session, level);
        policy.setSizeQuery(new ValueReadQuery() {
            @Override
            public Object execute(AbstractSession session, AbstractRecord translationRow) {
                return null;
            }
        });
        assertCursorFailure(assertThrows(QueryException.class, stream::size),
                QueryException.INCORRECT_SIZE_QUERY_FOR_CURSOR_STREAM, query, session, level);

        DataReadQuery statement = new DataReadQuery();
        statement.setSQLStatement(new SQLSelectStatement());
        statement.setName("cursor_statement");
        statement.setSession(session);
        CursoredStream statementStream = new CursoredStream(call, new CursoredStreamPolicy(statement, 0, 1));
        assertCursorFailure(assertThrows(QueryException.class, statementStream::size),
                QueryException.SIZE_ONLY_SUPPORTED_ON_EXPRESSION_QUERIES, statement, session, level);
    }

    private void assertCursorFailure(QueryException failure, int code, DatabaseQuery query, AbstractSession session, int level) {
        assertEquals(code, failure.getErrorCode());
        assertSame(query, failure.getQuery());
        assertSame(session, failure.getSession());
        for (String message : List.of(failure.getMessage(), new RuntimeException(failure).getMessage())) {
            assertEquals(level != SessionLog.OFF, message.contains(ExceptionMessageGenerator.getHeader("QueryHeader")));
            assertEquals(level != SessionLog.OFF, message.contains(query.toString()));
        }
    }

    @Test
    public void testArgumentMismatchRespectsSqlLoggingBeforeExecution() {
        DataReadQuery query = new DataReadQuery(QUERY_SQL);
        for (int level : new int[] {SessionLog.FINE, SessionLog.OFF}) {
            DatabaseSessionImpl session = createSession(level);
            QueryException exception = assertThrows(QueryException.class,
                    () -> session.executeQuery(query, List.of("unexpected argument")));
            assertEquals(QueryException.ARGUMENT_SIZE_MISMATCH_IN_QUERY_AND_QUERY_DEFINITION, exception.getErrorCode());
            assertSame(session, exception.getSession());
            assertEquals(level == SessionLog.FINE, exception.getMessage().contains(QUERY_SQL));
        }
        assertTrue(query.toString().contains(QUERY_SQL));
    }

    @ParameterizedTest
    @ValueSource(ints = {SessionLog.FINE, SessionLog.OFF})
    public void testDescriptorFailuresRespectSqlLogging(int level) {
        ServerSession session = new ServerSession(new DatabaseLogin());
        session.setSessionLog(new DefaultSessionLog());
        session.getSessionLog().setLevel(level, SessionLog.SQL);
        for (DatabaseQuery query : List.of(new ReadObjectQuery(), new ReadAllQuery(),
                new ReadObjectQuery(QueryExceptionTest.class), new ReadAllQuery(QueryExceptionTest.class))) {
            query.setSQLString(QUERY_SQL);
            int code = query.getReferenceClass() == null
                    ? QueryException.REFERENCE_CLASS_MISSING : QueryException.DESCRIPTOR_IS_MISSING;
            QueryException execution = assertThrows(QueryException.class, () -> session.executeQuery(query, List.of()));
            assertPreparationFailure(execution, code, query, session, level);
            QueryException preparation = assertThrows(QueryException.class, () -> query.prepareCall(session, null));
            assertPreparationFailure(preparation, code, query, session, level);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {SessionLog.FINE, SessionLog.OFF})
    public void testPreparationFailuresRespectSqlLogging(int level) {
        DatabaseSessionImpl session = createSession(level);
        for (DeleteAllQuery delete : List.of(new DeleteAllQuery(), new DeleteAllQuery(QueryExceptionTest.class))) {
            delete.setSQLString("DELETE FROM preparation_marker");
            int code = delete.getReferenceClass() == null
                    ? QueryException.REFERENCE_CLASS_MISSING : QueryException.DESCRIPTOR_IS_MISSING;
            QueryException known = assertThrows(QueryException.class, () -> delete.prepareCall(session, null));
            assertPreparationFailure(known, code, delete, session, level);
        }

        RuntimeException cause = new IllegalStateException("unexpected preparation failure");
        DataReadQuery read = new DataReadQuery(QUERY_SQL) {
            @Override
            protected void prepare() {
                throw cause;
            }
        };
        QueryException wrapped = assertThrows(QueryException.class, () -> read.prepareCall(session, null));
        assertPreparationFailure(wrapped, QueryException.PREPARE_FAILED, read, session, level);
        assertSame(cause, wrapped.getCause());
    }

    @Test
    public void testPreparationPreservesExistingExceptionSession() {
        DatabaseSessionImpl original = createSession(SessionLog.OFF);
        QueryException failure = QueryException.queryNotDefined();
        failure.setSession(original);
        DataReadQuery query = new DataReadQuery(QUERY_SQL) {
            @Override
            protected void prepare() {
                throw failure;
            }
        };
        assertSame(failure, assertThrows(QueryException.class, () -> query.prepareCall(createSession(SessionLog.FINE), null)));
        assertPreparationFailure(failure, QueryException.QUERY_NOT_DEFINED, query, original, SessionLog.OFF);
    }

    private void assertPreparationFailure(QueryException failure, int code, DatabaseQuery query, AbstractSession session, int level) {
        assertEquals(code, failure.getErrorCode());
        assertSame(query, failure.getQuery());
        assertSame(session, failure.getSession());
        assertEquals(level == SessionLog.FINE, new RuntimeException(failure).getMessage().contains(query.getSQLString()));
    }

    // QueryException test. Verify that a failed query can be prepared again normally.
    @Test
    public void testFormattingAfterRepreparation() {
        DatabaseSessionImpl session = createSession(SessionLog.OFF);
        DataReadQuery query = new QueryExceptionThrowingQuery(QUERY_SQL);

        QueryException exception = executeFailedQuery(session, query);
        assertMessageDoesNotContainSql(exception.getMessage());

        query.setIsPrepared(false);
        assertDoesNotThrow(() -> query.prepareCall(session, null));
        assertTrue(query.isPrepared());
        assertTrue(query.toString().contains(QUERY_SQL));
    }

    // QueryException test. Verify that a failed query retains normal formatting after deserialization.
    @Test
    public void testFormattingAfterDeserialization() throws IOException, ClassNotFoundException {
        DatabaseSessionImpl session = createSession(SessionLog.OFF);
        DataReadQuery query = new QueryExceptionThrowingQuery(QUERY_SQL);

        QueryException exception = executeFailedQuery(session, query);
        assertMessageDoesNotContainSql(exception.getMessage());

        DataReadQuery deserializedQuery = deserialize(serialize(query));
        assertTrue(deserializedQuery.toString().contains(QUERY_SQL));
    }

    @ParameterizedTest
    @ValueSource(ints = {SessionLog.ALL, SessionLog.FINEST, SessionLog.FINER, SessionLog.FINE,
            SessionLog.CONFIG, SessionLog.INFO, SessionLog.WARNING, SessionLog.SEVERE})
    public void testMessageWithSqlLoggingEnabled(int level) {
        DatabaseSessionImpl session = createSession(level);
        session.getSessionLog().setLevel(SessionLog.OFF);
        QueryException exception = createExceptionWithoutSession(new DataReadQuery(QUERY_SQL));
        exception.setSession(session);
        assertTrue(exception.getMessage().contains(QUERY_SQL));
        assertTrue(new RuntimeException(exception).getMessage().contains(QUERY_SQL));

        session.setLoggingOff(true);
        assertMessageDoesNotContainSql(exception.getMessage());
        assertMessageDoesNotContainSql(new RuntimeException(exception).getMessage());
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

    private QueryException createExceptionWithoutSession(DataReadQuery query) {
        return QueryException.invalidQuery(query);
    }

    private DatabaseSessionImpl createSession(int sqlLogLevel) {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin());
        DefaultSessionLog log = new DefaultSessionLog();
        log.setLevel(sqlLogLevel, SessionLog.SQL);
        session.setSessionLog(log);
        return session;
    }

    private QueryException executeFailedQuery(DatabaseSessionImpl session, DataReadQuery query) {
        return assertThrows(QueryException.class, () -> session.executeQuery(query, null, 0));
    }

    private void assertMessageDoesNotContainSql(String message) {
        assertFalse(message.contains(ExceptionMessageGenerator.getHeader("QueryHeader")));
        assertFalse(message.contains(QUERY_SQL));
    }

    private static class QueryExceptionThrowingQuery extends DataReadQuery {
        private QueryExceptionThrowingQuery(String sql) {
            super(sql);
        }

        @Override
        public Object execute(AbstractSession session, AbstractRecord translationRow) {
            throw QueryException.invalidQuery(this);
        }
    }
}
