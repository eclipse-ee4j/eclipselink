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
package org.eclipse.persistence.jpa.entityagent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityExistsException;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.transaction.TransactionManager;

import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.ExclusiveConnectionMode;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.entityagent.model.AgentJtaRecord;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.JNDIConnector;
import org.eclipse.persistence.sessions.Login;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Entity agents of a composite persistence unit in a JTA transaction that spans two databases. */
public class TestEntityAgentCompositeUnitJta {
    private AgentJtaFixture first;
    private AgentJtaFixture second;
    private TransactionManager transactions;
    private Path jar;
    private EntityManagerFactory emf;

    @Before
    public void createUnit() throws Exception {
        first = new AgentJtaFixture();
        second = new AgentJtaFixture();
        transactions = first.transactions;
        jar = TestEntityAgentCompositeUnit.memberJar(
                TestEntityAgentCompositeUnit.member("first", "JTA", AgentJtaRecord.class)
                + TestEntityAgentCompositeUnit.member("second", "JTA", SecondRecord.class));
        emf = new PersistenceProvider().createContainerEntityManagerFactory(
                TestEntityAgentCompositeUnit.compositeUnit(jar, PersistenceUnitTransactionType.JTA),
                Map.of(PersistenceUnitProperties.COMPOSITE_UNIT, "true",
                        PersistenceUnitProperties.WEAVING, "false",
                        PersistenceUnitProperties.LOGGING_LEVEL, "OFF",
                        PersistenceUnitProperties.TARGET_SERVER, AgentJtaFixture.Platform.class.getName(),
                        PersistenceUnitProperties.COMPOSITE_UNIT_PROPERTIES,
                        Map.of("first", memberProperties(first), "second", memberProperties(second))));
    }

    @After
    public void closeUnit() throws Exception {
        if (emf != null) {
            emf.close();
        }
        if (jar != null) {
            Files.deleteIfExists(jar);
        }
        for (AgentJtaFixture fixture : List.of(first, second)) {
            fixture.close();
            assertEquals(0, fixture.activeEnlistments.get());
            assertEquals(fixture.physicalOpened.get(), fixture.physicalClosed.get());
            assertEquals(0, fixture.illegalLocalTransactionCalls.get());
        }
    }

    @AfterClass
    public static void closeObjectStore() throws Exception {
        AgentJtaFixture.shutdownObjectStore();
    }

    private static Map<String, Object> memberProperties(AgentJtaFixture fixture) {
        ServerSession session = fixture.factory.unwrap(ServerSession.class);
        return Map.of(PersistenceUnitProperties.JTA_DATASOURCE, dataSource(session.getLogin()),
                PersistenceUnitProperties.NON_JTA_DATASOURCE, dataSource(session.getReadConnectionPool().getLogin()),
                PersistenceUnitProperties.JDBC_USER, "sa",
                PersistenceUnitProperties.JDBC_PASSWORD, "",
                PersistenceUnitProperties.TARGET_SERVER, AgentJtaFixture.Platform.class.getName());
    }

    private static DataSource dataSource(Login login) {
        return ((JNDIConnector) ((DatabaseLogin) login).getConnector()).getDataSource();
    }

    /** After the transaction, the refresh must not get another connection from the data source that enlists them. */
    @Test
    public void refreshWithExclusiveConnection() throws Exception {
        Map<String, String> always = Map.of(EntityManagerProperties.EXCLUSIVE_CONNECTION_MODE, ExclusiveConnectionMode.Always);
        try (EntityAgent agent = emf.createEntityAgent(Map.of(EntityManagerProperties.COMPOSITE_UNIT_PROPERTIES,
                Map.of("first", always, "second", always)))) {
            agent.insert(new SecondRecord(1, "inserted"));
            assertEquals("inserted", agent.get(SecondRecord.class, 1L, CacheStoreMode.REFRESH).name);
            assertEquals("inserted", cachedName(1L));

            transactions.begin();
            agent.createStatement("update AgentSecondRecord r set r.name = 'updated' where r.id = 1").execute();
            assertEquals("updated", agent.get(SecondRecord.class, 1L, CacheStoreMode.REFRESH).name);
            assertEquals("inserted", cachedName(1L));
            transactions.commit();
            assertEquals("updated", cachedName(1L));
        }
    }

    private String cachedName(long id) {
        assertTrue(emf.getCache().contains(SecondRecord.class, id));
        return ((SecondRecord) emf.unwrap(AbstractSession.class).getIdentityMapAccessor().getFromIdentityMap(id, SecondRecord.class)).name;
    }

    @Test
    public void callerTransactionSpansBothMembers() throws Exception {
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.insert(new AgentJtaRecord(1, "immediate"));
            assertEquals("immediate", first.observedName(1));
            assertNull(transactions.getTransaction());

            transactions.begin();
            agent.insert(new AgentJtaRecord(2, "committed"));
            agent.insert(new SecondRecord(2, "committed"));
            assertEquals("committed", agent.find(SecondRecord.class, 2L, LockModeType.OPTIMISTIC).name);
            assertNull(first.observedName(2));
            assertNull(second.observedName(2));
            transactions.commit();
            assertEquals("committed", first.observedName(2));
            assertEquals("committed", second.observedName(2));

            transactions.begin();
            agent.insert(new AgentJtaRecord(3, "rolled back"));
            agent.insert(new SecondRecord(3, "rolled back"));
            assertThrows(EntityExistsException.class, () -> agent.insert(new SecondRecord(2, "duplicate")));
            transactions.rollback();
            assertNull(first.observedName(3));
            assertNull(second.observedName(3));
            assertEquals("committed", agent.get(SecondRecord.class, 2L).name);
        }
        TestEntityAgentCompositeUnit.assertConnectionsReleased(emf);
    }

    @Test
    public void closeBeforeCompletionReleasesBothMembers() throws Exception {
        transactions.begin();
        try (EntityAgent agent = emf.createEntityAgent()) {
            agent.insert(new AgentJtaRecord(1, "closed"));
            agent.insert(new SecondRecord(1, "closed"));
        }
        transactions.commit();
        assertEquals("closed", first.observedName(1));
        assertEquals("closed", second.observedName(1));
        TestEntityAgentCompositeUnit.assertConnectionsReleased(emf);
    }

    @Test
    public void failedBeginEndsTheInternalTransaction() throws Exception {
        boolean[] fail = {true};
        for (AbstractSession member : ((SessionBroker) emf.unwrap(AbstractSession.class)).getSessionsByName().values()) {
            member.getEventManager().addListener(new SessionEventAdapter() {
                @Override
                public void preBeginTransaction(SessionEvent event) {
                    if (fail[0]) {
                        throw new IllegalStateException("begin");
                    }
                }
            });
        }
        EntityAgent agent = emf.createEntityAgent();
        assertThrows(IllegalStateException.class, () -> agent.insert(new AgentJtaRecord(1, "failed")));
        assertNull(transactions.getTransaction());
        agent.close();
        fail[0] = false;
        try (EntityAgent other = emf.createEntityAgent()) {
            other.insert(new AgentJtaRecord(1, "inserted"));
        }
        assertEquals("inserted", first.observedName(1));
        TestEntityAgentCompositeUnit.assertConnectionsReleased(emf);
    }

    @Entity(name = "AgentSecondRecord")
    @Table(name = "EA_JTA_RECORD")
    public static class SecondRecord {
        @Id
        public Long id;
        public String name;
        @Version
        public Integer version;

        public SecondRecord() {
        }

        public SecondRecord(long id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}
