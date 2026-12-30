/*
 * Copyright (c) 2025 Oracle and/or its affiliates. All rights reserved.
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
//     05/12/2026 - Jonathan S. Fisher
//       - 2738: LockModeType.PESSIMISTIC_READ generates FOR UPDATE instead of FOR SHARE
//     11/26/2026 - Jonathan S. Fisher
//       - 2738: PESSIMISTIC_READ with a lock timeout keeps the NOWAIT and WAIT lock SQL
//     11/30/2026 - Jonathan S. Fisher
//       - 2738: LOCK_SHARED in XML projects, and getLockMode with a shared lock and OPTIMISTIC_FORCE_INCREMENT
package org.eclipse.persistence.jpa.test.locking;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import javax.persistence.EntityManager;
import javax.persistence.EntityManagerFactory;
import javax.persistence.LockModeType;
import javax.persistence.LockTimeoutException;
import javax.persistence.PersistenceException;
import javax.persistence.PessimisticLockException;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.CMPPolicy;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.PessimisticLockingPolicy;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
import org.eclipse.persistence.internal.expressions.ForUpdateOfClause;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.framework.SQLCallListener;
import org.eclipse.persistence.jpa.test.locking.model.LockingDog;
import org.eclipse.persistence.jpa.test.locking.model.UnversionedDog;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.eclipse.persistence.platform.database.PostgreSQLPlatform;
import org.eclipse.persistence.queries.ObjectBuildingQuery;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.factories.XMLProjectReader;
import org.eclipse.persistence.sessions.factories.XMLProjectWriter;
import org.junit.Assert;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(EmfRunner.class)
public class TestPessimisticReadSharedLock {
    @Emf(createTables = DDLGen.DROP_CREATE, classes = { LockingDog.class, UnversionedDog.class }, properties = {
            @Property(name = "eclipselink.cache.shared.default", value = "false")})
    private EntityManagerFactory emf;

    @SQLCallListener
    private List<String> sql;

    private int dogId;

    @Before
    public void before() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = new LockingDog();
            em.persist(dog);
            em.getTransaction().commit();
            dogId = dog.getId();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private DatabasePlatform getPlatform() {
        return (DatabasePlatform) emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getPlatform();
    }

    @Test
    public void testPessimisticReadGeneratesForShare() {
        // Verify LOCK_SHARED creates correct ForUpdateClause
        ReadAllQuery query = new ReadAllQuery(LockingDog.class);
        query.setLockMode(ObjectBuildingQuery.LOCK_SHARED);
        Assert.assertNotNull("lockingClause should be set", query.getLockingClause());
        Assert.assertEquals("lockMode should be LOCK_SHARED",
                ObjectBuildingQuery.LOCK_SHARED, query.getLockMode());
        Assert.assertTrue("query should be a lock query", query.isLockQuery());

        // Verify platform produces correct shared lock syntax
        DatabasePlatform platform = getPlatform();
        if (platform.isMySQL()) {
            Assert.assertEquals(" LOCK IN SHARE MODE", platform.getSelectForShareString());
        } else if (platform instanceof PostgreSQLPlatform) {
            Assert.assertEquals(" FOR SHARE", platform.getSelectForShareString());
        }
    }

    @Test
    public void testPessimisticReadQueryGeneratesForShare() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            sql.clear();
            LockingDog result = em.createQuery("SELECT d FROM LockingDog d WHERE d.id = :id", LockingDog.class)
                    .setParameter("id", dogId)
                    .setLockMode(LockModeType.PESSIMISTIC_READ)
                    .getSingleResult();
            Assert.assertNotNull(result);
            assertSqlContains(getPlatform().getSelectForShareString());
            Assert.assertEquals(LockModeType.PESSIMISTIC_READ, em.getLockMode(result));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testPessimisticWriteStillGeneratesForUpdate() {
        DatabasePlatform platform = getPlatform();
        if (!platform.isMySQL() && !(platform instanceof PostgreSQLPlatform)) {
            return;
        }
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            sql.clear();
            LockingDog result = em.createQuery("SELECT d FROM LockingDog d WHERE d.id = :id", LockingDog.class)
                    .setParameter("id", dogId)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getSingleResult();
            Assert.assertNotNull(result);
            Assert.assertFalse("Expected SQL to be captured", sql.isEmpty());
            boolean foundForUpdate = false;
            for (int i = 0; i < sql.size(); i++) {
                if (sql.get(i).contains("FOR UPDATE")) {
                    foundForUpdate = true;
                }
            }
            Assert.assertTrue("PESSIMISTIC_WRITE should generate FOR UPDATE. All SQL: " + sql, foundForUpdate);
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testMySQLPlatformReturnsLockInShareMode() {
        MySQLPlatform mysql = new MySQLPlatform();
        Assert.assertEquals(" LOCK IN SHARE MODE", mysql.getSelectForShareString());
        Assert.assertEquals(" FOR UPDATE", mysql.getSelectForUpdateString());
    }

    @Test
    public void testPostgreSQLPlatformReturnsForShare() {
        PostgreSQLPlatform postgres = new PostgreSQLPlatform();
        Assert.assertEquals(" FOR SHARE", postgres.getSelectForShareString());
        Assert.assertEquals(" FOR UPDATE", postgres.getSelectForUpdateString());
    }

    @Test
    public void testDefaultPlatformFallsBackToForUpdate() {
        DatabasePlatform base = new DatabasePlatform();
        Assert.assertEquals(base.getSelectForUpdateString(), base.getSelectForShareString());
    }

    @Test
    public void testPessimisticReadWithoutTimeoutUsesSharedLock() {
        String readSql = prepareLockSql(ObjectLevelReadQuery.PESSIMISTIC_READ, null);
        Assert.assertTrue("PESSIMISTIC_READ without a timeout should use the shared lock. SQL: " + readSql,
                readSql.contains(getPlatform().getSelectForShareString()));
    }

    @Test
    public void testPessimisticReadWithZeroTimeoutUsesNoWait() {
        String readSql = prepareLockSql(ObjectLevelReadQuery.PESSIMISTIC_READ, 0);
        Assert.assertTrue("PESSIMISTIC_READ with timeout 0 should use the platform's shared NOWAIT lock. SQL: " + readSql,
                readSql.contains(getPlatform().getSelectForShareNoWaitString()));
    }

    @Test
    public void testPessimisticReadWithTimeoutUsesWait() {
        String readSql = prepareLockSql(ObjectLevelReadQuery.PESSIMISTIC_READ, 5);
        Assert.assertTrue("PESSIMISTIC_READ with a timeout should use the platform's shared WAIT lock. SQL: " + readSql,
                readSql.contains(getPlatform().getSelectForShareWaitString(5)));
    }

    @Test
    public void testPessimisticReadUsesSessionDefaultTimeout() {
        AbstractSession session = getSession();
        Integer oldTimeout = session.getPessimisticLockTimeoutDefault();
        TimeUnit oldTimeoutUnit = session.getPessimisticLockTimeoutUnitDefault();
        try {
            session.setPessimisticLockTimeoutDefault(0);
            session.setPessimisticLockTimeoutUnitDefault(TimeUnit.SECONDS);
            String readSql = prepareLockSql(ObjectLevelReadQuery.PESSIMISTIC_READ, null);
            Assert.assertTrue("PESSIMISTIC_READ should use the session default timeout. SQL: " + readSql,
                    readSql.contains(getPlatform().getSelectForShareNoWaitString()));
        } finally {
            session.setPessimisticLockTimeoutDefault(oldTimeout);
            session.setPessimisticLockTimeoutUnitDefault(oldTimeoutUnit);
        }
    }

    @Test
    public void testPessimisticReadGetLockMode() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            sql.clear();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);
            assertSqlContains(getPlatform().getSelectForShareString());
            Assert.assertEquals(LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testPessimisticReadEscalatesToWriteViaLock() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));

            sql.clear();
            em.lock(dog, LockModeType.PESSIMISTIC_WRITE);
            assertSqlContains(getPlatform().getSelectForUpdateString());
            assertSqlDoesNotContainSharedLock();
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testPessimisticReadEscalatesToWriteViaFind() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));

            sql.clear();
            LockingDog upgraded = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_WRITE);
            Assert.assertSame(dog, upgraded);
            assertSqlContains(getPlatform().getSelectForUpdateString());
            assertSqlDoesNotContainSharedLock();
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testPessimisticReadEscalatesToForceIncrement() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));

            sql.clear();
            em.lock(dog, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
            assertSqlContains(getPlatform().getSelectForUpdateString());
            assertSqlDoesNotContainSharedLock();
            Assert.assertEquals(LockModeType.PESSIMISTIC_FORCE_INCREMENT, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testPessimisticWriteEscalatesToForceIncrement() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_WRITE);
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
            int versionBefore = getVersion(em);

            // The exclusive lock is already held, so only the version is marked for increment.
            sql.clear();
            em.lock(dog, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
            Assert.assertTrue("PESSIMISTIC_FORCE_INCREMENT on an exclusive lock should not lock again. SQL: " + sql, sql.isEmpty());
            Assert.assertEquals(LockModeType.PESSIMISTIC_FORCE_INCREMENT, em.getLockMode(dog));

            em.flush();
            Assert.assertEquals("PESSIMISTIC_FORCE_INCREMENT should increment the version", versionBefore + 1, getVersion(em));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testPessimisticReadEscalatesToWriteViaQuery() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));

            sql.clear();
            LockingDog upgraded = em.createQuery("SELECT d FROM LockingDog d WHERE d.id = :id", LockingDog.class)
                    .setParameter("id", dogId)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getSingleResult();
            Assert.assertSame(dog, upgraded);
            assertSqlContains(getPlatform().getSelectForUpdateString());
            assertSqlDoesNotContainSharedLock();
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testSharedLockWithOptimisticForceIncrementIsNotPessimisticForceIncrement() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);

            em.lock(dog, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
            Assert.assertEquals("A shared lock with OPTIMISTIC_FORCE_INCREMENT is not PESSIMISTIC_FORCE_INCREMENT",
                    LockModeType.OPTIMISTIC_FORCE_INCREMENT, em.getLockMode(dog));

            sql.clear();
            em.lock(dog, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
            assertSqlContains(getPlatform().getSelectForUpdateString());
            assertSqlDoesNotContainSharedLock();
            Assert.assertEquals(LockModeType.PESSIMISTIC_FORCE_INCREMENT, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testOptimisticEscalatesToPessimisticLockMode() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.OPTIMISTIC);
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.OPTIMISTIC, em.getLockMode(dog));

            em.lock(dog, LockModeType.PESSIMISTIC_READ);
            Assert.assertEquals("Escalating OPTIMISTIC to PESSIMISTIC_READ should report PESSIMISTIC_READ",
                    LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));

            em.lock(dog, LockModeType.PESSIMISTIC_WRITE);
            Assert.assertEquals("Escalating PESSIMISTIC_READ (with OPTIMISTIC) to PESSIMISTIC_WRITE should report PESSIMISTIC_WRITE",
                    LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testLockSharedReadQueryXmlRoundTrip() {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(LockingDog.class);
        descriptor.setTableName("LOCKINGDOG");
        descriptor.addPrimaryKeyFieldName("LOCKINGDOG.ID");
        descriptor.addDirectMapping("id", "LOCKINGDOG.ID");
        ReadAllQuery query = new ReadAllQuery(LockingDog.class);
        query.setLockMode(ObjectBuildingQuery.LOCK_SHARED);
        descriptor.getQueryManager().addQuery("findLockShared", query);
        Project project = new Project();
        project.addDescriptor(descriptor);

        StringWriter xml = new StringWriter();
        XMLProjectWriter.write(project, xml);
        Assert.assertTrue("XML should contain the lock-shared lock mode. XML: " + xml, xml.toString().contains("lock-shared"));

        Project readProject = XMLProjectReader.read(new StringReader(xml.toString()), LockingDog.class.getClassLoader());
        ClassDescriptor readDescriptor = readProject.getOrderedDescriptors().get(0);
        ObjectLevelReadQuery readQuery = (ObjectLevelReadQuery) readDescriptor.getQueryManager().getQuery("findLockShared");
        Assert.assertEquals(ObjectBuildingQuery.LOCK_SHARED, readQuery.getLockMode());

        ReadAllQuery noWaitQuery = new ReadAllQuery(LockingDog.class);
        noWaitQuery.setLockMode(ObjectBuildingQuery.LOCK_SHARED_NOWAIT);
        descriptor.getQueryManager().addQuery("findLockSharedNoWait", noWaitQuery);

        StringWriter noWaitXml = new StringWriter();
        XMLProjectWriter.write(project, noWaitXml);
        Assert.assertTrue("XML should contain the lock-shared-no-wait lock mode. XML: " + noWaitXml,
                noWaitXml.toString().contains("lock-shared-no-wait"));

        Project readNoWaitProject = XMLProjectReader.read(new StringReader(noWaitXml.toString()), LockingDog.class.getClassLoader());
        ClassDescriptor readNoWaitDescriptor = readNoWaitProject.getOrderedDescriptors().get(0);
        ObjectLevelReadQuery readNoWaitQuery = (ObjectLevelReadQuery) readNoWaitDescriptor.getQueryManager().getQuery("findLockSharedNoWait");
        Assert.assertEquals(ObjectBuildingQuery.LOCK_SHARED_NOWAIT, readNoWaitQuery.getLockMode());
    }

    @Test
    public void testPessimisticWriteDoesNotDowngradeToRead() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_WRITE);
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));

            sql.clear();
            em.lock(dog, LockModeType.PESSIMISTIC_READ);
            LockingDog sameDog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertSame(dog, sameDog);
            Assert.assertTrue("Should not re-query when entity already holds PESSIMISTIC_WRITE. SQL: " + sql, sql.isEmpty());
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testOraclePaginationPessimisticReadKeepsOuterLockingQuery() {
        AbstractSession oracleSession = createSessionForPlatform(new OraclePlatform());
        String readSql = preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 1, 5);
        String writeSql = preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 1, 5);

        Assert.assertEquals("Paginated PESSIMISTIC_READ on Oracle should generate the same outer locking SQL as PESSIMISTIC_WRITE",
                writeSql, readSql);
        Assert.assertTrue("Expected outer FOR UPDATE clause. SQL: " + readSql, readSql.endsWith(" FOR UPDATE"));
        Assert.assertTrue("FOR UPDATE must appear after ROWNUM subquery, not inside it. SQL: " + readSql,
                readSql.indexOf("FOR UPDATE") > readSql.indexOf("ROWNUM"));

        String noWaitReadSql = preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 1, 5, 0, TimeUnit.MILLISECONDS);
        Assert.assertTrue("Expected outer FOR UPDATE NOWAIT clause. SQL: " + noWaitReadSql,
                noWaitReadSql.endsWith(" FOR UPDATE NOWAIT"));
        Assert.assertTrue("FOR UPDATE NOWAIT must appear after ROWNUM subquery. SQL: " + noWaitReadSql,
                noWaitReadSql.indexOf("FOR UPDATE NOWAIT") > noWaitReadSql.indexOf("ROWNUM"));

        String waitReadSql = preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 1, 5, 5000, TimeUnit.MILLISECONDS);
        Assert.assertTrue("Expected outer FOR UPDATE WAIT 5 clause. SQL: " + waitReadSql,
                waitReadSql.endsWith(" FOR UPDATE WAIT 5"));
        Assert.assertTrue("FOR UPDATE WAIT 5 must appear after ROWNUM subquery. SQL: " + waitReadSql,
                waitReadSql.indexOf("FOR UPDATE WAIT 5") > waitReadSql.indexOf("ROWNUM"));
    }

    @Test
    public void testOraclePaginationLockDoesNotDependOnSharedPrintFlag() {
        // OraclePlatform.shouldPrintForUpdateClause is shared by all queries on the platform. Another query's
        // pagination preparation turns it off while it prints its inner query. This platform reports it as
        // off all the time, which is the state a concurrent preparation can leave it in.
        AbstractSession oracleSession = createSessionForPlatform(new OraclePlatform() {
            @Override
            public boolean shouldPrintForUpdateClause() {
                return false;
            }
        });
        String writeSql = preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 1, 5);
        Assert.assertTrue("Paginated PESSIMISTIC_WRITE must keep its outer FOR UPDATE clause. SQL: " + writeSql,
                writeSql.endsWith(" FOR UPDATE"));
        String readSql = preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 1, 5);
        Assert.assertTrue("Paginated PESSIMISTIC_READ must keep its outer FOR UPDATE clause. SQL: " + readSql,
                readSql.endsWith(" FOR UPDATE"));
        String noWaitSql = preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 1, 5, 0, TimeUnit.MILLISECONDS);
        Assert.assertTrue("Paginated PESSIMISTIC_WRITE with timeout 0 must keep its outer FOR UPDATE NOWAIT clause. SQL: " + noWaitSql,
                noWaitSql.endsWith(" FOR UPDATE NOWAIT"));
    }

    @Test
    public void testOraclePaginationLockWithConcurrentPreparation() throws Exception {
        // Two threads prepare paginated lock queries on one OraclePlatform. The first thread is paused inside its
        // inner query print, while OraclePlatform.shouldPrintForUpdateClause is off. The second thread prepares its
        // query in that window. Both queries must keep their outer FOR UPDATE clause.
        final AtomicReference<Thread> pausedThread = new AtomicReference<Thread>();
        final CountDownLatch insideInnerPrint = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final AbstractSession oracleSession = createSessionForPlatform(new OraclePlatform() {
            @Override
            public boolean shouldPrintForUpdateClause() {
                boolean value = super.shouldPrintForUpdateClause();
                // SQLSelectStatement.appendFromClauseToWriter reads the flag while the inner query is printed.
                if (!value && (Thread.currentThread() == pausedThread.get()) && (insideInnerPrint.getCount() > 0)) {
                    insideInnerPrint.countDown();
                    try {
                        resume.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return value;
            }
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = executor.submit(new Callable<String>() {
                @Override
                public String call() {
                    pausedThread.set(Thread.currentThread());
                    return preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 1, 5);
                }
            });
            Assert.assertTrue("The first preparation should reach its inner query print", insideInnerPrint.await(30, TimeUnit.SECONDS));

            String second = preparePaginatedLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 1, 5);
            resume.countDown();
            Assert.assertTrue("The query prepared during another query's inner print must keep its outer FOR UPDATE clause. SQL: " + second,
                    second.endsWith(" FOR UPDATE"));
            String firstSql = first.get(30, TimeUnit.SECONDS);
            Assert.assertTrue("The paused query must keep its outer FOR UPDATE clause. SQL: " + firstSql, firstSql.endsWith(" FOR UPDATE"));
        } finally {
            resume.countDown();
            executor.shutdown();
            executor.awaitTermination(30, TimeUnit.SECONDS);
        }
    }

    @Test
    public void testOraclePessimisticReadTimeouts() {
        AbstractSession oracleSession = createSessionForPlatform(new OraclePlatform());

        String noWaitReadSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 0, TimeUnit.MILLISECONDS);
        String noWaitWriteSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 0, TimeUnit.MILLISECONDS);
        Assert.assertEquals(noWaitWriteSql, noWaitReadSql);
        Assert.assertTrue("Oracle PESSIMISTIC_READ with 0 timeout should generate FOR UPDATE NOWAIT. SQL: " + noWaitReadSql,
                noWaitReadSql.endsWith(" FOR UPDATE NOWAIT"));

        String waitReadSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 5000, TimeUnit.MILLISECONDS);
        String waitWriteSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 5000, TimeUnit.MILLISECONDS);
        Assert.assertEquals(waitWriteSql, waitReadSql);
        Assert.assertTrue("Oracle PESSIMISTIC_READ with 5000ms timeout should generate FOR UPDATE WAIT 5. SQL: " + waitReadSql,
                waitReadSql.endsWith(" FOR UPDATE WAIT 5"));

        String subSecondReadSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 500, TimeUnit.MILLISECONDS);
        String subSecondWriteSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 500, TimeUnit.MILLISECONDS);
        Assert.assertEquals(subSecondWriteSql, subSecondReadSql);
        Assert.assertTrue("Oracle PESSIMISTIC_READ with 500ms timeout should round up to FOR UPDATE WAIT 1. SQL: " + subSecondReadSql,
                subSecondReadSql.endsWith(" FOR UPDATE WAIT 1"));

        String fractionalReadSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 5001, TimeUnit.MILLISECONDS);
        Assert.assertTrue("Oracle PESSIMISTIC_READ with 5001ms timeout should round up to FOR UPDATE WAIT 6. SQL: " + fractionalReadSql,
                fractionalReadSql.endsWith(" FOR UPDATE WAIT 6"));

        String negativeReadSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_READ, -1, TimeUnit.MILLISECONDS);
        String negativeWriteSql = prepareLockSql(oracleSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, -1, TimeUnit.MILLISECONDS);
        Assert.assertEquals(negativeWriteSql, negativeReadSql);
        Assert.assertTrue("Oracle negative timeout should be treated as wait indefinitely (FOR UPDATE). SQL: " + negativeReadSql,
                negativeReadSql.endsWith(" FOR UPDATE"));
    }

    @Test
    public void testPostgreSQLPessimisticReadTimeouts() {
        AbstractSession postgresSession = createSessionForPlatform(new PostgreSQLPlatform());

        String sharedSql = prepareLockSql(postgresSession, ObjectLevelReadQuery.PESSIMISTIC_READ, null, null);
        Assert.assertTrue("PostgreSQL PESSIMISTIC_READ without timeout should generate FOR SHARE. SQL: " + sharedSql,
                sharedSql.endsWith(" FOR SHARE"));

        String noWaitReadSql = prepareLockSql(postgresSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 0, TimeUnit.MILLISECONDS);
        Assert.assertTrue("PostgreSQL PESSIMISTIC_READ with 0 timeout should generate FOR SHARE NOWAIT. SQL: " + noWaitReadSql,
                noWaitReadSql.endsWith(" FOR SHARE NOWAIT"));

        String subSecondReadSql = prepareLockSql(postgresSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 500, TimeUnit.MILLISECONDS);
        Assert.assertTrue("PostgreSQL PESSIMISTIC_READ with 500ms timeout must not become NOWAIT. SQL: " + subSecondReadSql,
                subSecondReadSql.endsWith(" FOR SHARE"));

        String waitReadSql = prepareLockSql(postgresSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 5000, TimeUnit.MILLISECONDS);
        Assert.assertTrue("PostgreSQL has no lock wait clause, so PESSIMISTIC_READ with a timeout should keep FOR SHARE. SQL: " + waitReadSql,
                waitReadSql.endsWith(" FOR SHARE"));

        String negativeReadSql = prepareLockSql(postgresSession, ObjectLevelReadQuery.PESSIMISTIC_READ, -1, TimeUnit.MILLISECONDS);
        Assert.assertTrue("PostgreSQL negative timeout should be treated as no timeout (FOR SHARE). SQL: " + negativeReadSql,
                negativeReadSql.endsWith(" FOR SHARE"));

        String noWaitWriteSql = prepareLockSql(postgresSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 0, TimeUnit.MILLISECONDS);
        Assert.assertTrue("PostgreSQL PESSIMISTIC_WRITE with 0 timeout should generate FOR UPDATE NOWAIT. SQL: " + noWaitWriteSql,
                noWaitWriteSql.endsWith(" FOR UPDATE NOWAIT"));
    }

    @Test
    public void testMySQLPessimisticReadTimeouts() throws Exception {
        // { server version (null: not known yet), PESSIMISTIC_READ timeout 0, PESSIMISTIC_WRITE timeout 0 }
        // NOWAIT exists since MySQL 8.0.1 and MariaDB 10.3.0. LOCK IN SHARE MODE has no NOWAIT form on MySQL.
        String[][] expectations = {
                { null, " LOCK IN SHARE MODE", " FOR UPDATE" },
                { "5.7.44", " LOCK IN SHARE MODE", " FOR UPDATE" },
                { "5.7.44-log", " LOCK IN SHARE MODE", " FOR UPDATE" },
                { "8.0.0", " LOCK IN SHARE MODE", " FOR UPDATE" },
                { "8.0.1", " FOR SHARE NOWAIT", " FOR UPDATE NOWAIT" },
                { "8.0.36-0ubuntu0.22.04.1", " FOR SHARE NOWAIT", " FOR UPDATE NOWAIT" },
                { "8.4.3", " FOR SHARE NOWAIT", " FOR UPDATE NOWAIT" },
                { "9.1.0", " FOR SHARE NOWAIT", " FOR UPDATE NOWAIT" },
                { "5.5.5-10.2.44-MariaDB", " LOCK IN SHARE MODE", " FOR UPDATE" },
                { "5.5.5-10.3.0-MariaDB", " LOCK IN SHARE MODE NOWAIT", " FOR UPDATE NOWAIT" },
                { "5.5.5-10.6.12-MariaDB", " LOCK IN SHARE MODE NOWAIT", " FOR UPDATE NOWAIT" },
                { "10.11.6-MariaDB-1:10.11.6+maria~ubu2204", " LOCK IN SHARE MODE NOWAIT", " FOR UPDATE NOWAIT" },
                { "10.2.44-MariaDB", " LOCK IN SHARE MODE", " FOR UPDATE" } };
        for (String[] expected : expectations) {
            String version = expected[0];
            AbstractSession mysqlSession = createSessionForPlatform(createMySQLPlatform(version));
            String noWaitReadSql = prepareLockSql(mysqlSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 0, TimeUnit.MILLISECONDS);
            Assert.assertTrue("Server " + version + ": PESSIMISTIC_READ with 0 timeout should end with [" + expected[1] + "]. SQL: "
                    + noWaitReadSql, noWaitReadSql.endsWith(expected[1]));
            String noWaitWriteSql = prepareLockSql(mysqlSession, ObjectLevelReadQuery.PESSIMISTIC_WRITE, 0, TimeUnit.MILLISECONDS);
            Assert.assertTrue("Server " + version + ": PESSIMISTIC_WRITE with 0 timeout should end with [" + expected[2] + "]. SQL: "
                    + noWaitWriteSql, noWaitWriteSql.endsWith(expected[2]));

            // Extended lock scope (RelationTableMechanism) appends NOWAIT after FOR UPDATE OF.
            ReadAllQuery query = new ReadAllQuery(LockingDog.class);
            ForUpdateOfClause clause = new ForUpdateOfClause();
            clause.setLockMode(ObjectBuildingQuery.LOCK_NOWAIT);
            clause.addLockedExpression(query.getExpressionBuilder());
            query.setLockingClause(clause);
            query.prepareCall(mysqlSession, new DatabaseRecord());
            Assert.assertEquals("Server " + version + ": FOR UPDATE OF should print NOWAIT only if the server supports it. SQL: "
                    + query.getSQLString(), expected[2].endsWith("NOWAIT"), query.getSQLString().endsWith(" NOWAIT"));
        }

        AbstractSession mysqlSession = createSessionForPlatform(createMySQLPlatform("8.0.36"));
        String subSecondReadSql = prepareLockSql(mysqlSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 500, TimeUnit.MILLISECONDS);
        Assert.assertTrue("MySQL PESSIMISTIC_READ with 500ms timeout must not become NOWAIT. SQL: " + subSecondReadSql,
                subSecondReadSql.endsWith(" LOCK IN SHARE MODE"));

        String waitReadSql = prepareLockSql(mysqlSession, ObjectLevelReadQuery.PESSIMISTIC_READ, 5000, TimeUnit.MILLISECONDS);
        Assert.assertTrue("MySQL has no lock wait clause, so PESSIMISTIC_READ with a timeout should keep LOCK IN SHARE MODE. SQL: " + waitReadSql,
                waitReadSql.endsWith(" LOCK IN SHARE MODE"));
    }

    @Test
    public void testSetLockingClausePreservesWaitTimeout() {
        AbstractSession oracleSession = createSessionForPlatform(new OraclePlatform());
        ReadAllQuery sourceQuery = new ReadAllQuery(LockingDog.class);
        sourceQuery.setLockModeType(ObjectLevelReadQuery.PESSIMISTIC_READ, oracleSession);
        sourceQuery.setWaitTimeout(5);
        sourceQuery.setWaitTimeoutUnit(TimeUnit.SECONDS);
        sourceQuery.prepareCall(oracleSession, new DatabaseRecord());

        ReadAllQuery nestedQuery = new ReadAllQuery(LockingDog.class);
        nestedQuery.setLockingClause(sourceQuery.getLockingClause());
        nestedQuery.prepareCall(oracleSession, new DatabaseRecord());

        Assert.assertEquals("setLockingClause should preserve waitTimeout for nested queries",
                sourceQuery.getSQLString(), nestedQuery.getSQLString());
        Assert.assertTrue("Nested query SQL should keep FOR UPDATE WAIT 5. SQL: " + nestedQuery.getSQLString(),
                nestedQuery.getSQLString().endsWith(" FOR UPDATE WAIT 5"));
    }

    @Test
    public void testPessimisticReadNoWaitEscalatesToWrite() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            Map<String, Object> properties = new HashMap<String, Object>();
            properties.put(QueryHints.PESSIMISTIC_LOCK_TIMEOUT, 0);
            sql.clear();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ, properties);
            Assert.assertNotNull(dog);
            assertSqlContains(getPlatform().getSelectForShareNoWaitString());
            Assert.assertEquals("PESSIMISTIC_READ with timeout 0 is recorded as a shared lock",
                    LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));

            sql.clear();
            em.lock(dog, LockModeType.PESSIMISTIC_WRITE);
            assertSqlContains(getPlatform().getSelectForUpdateString());
            assertSqlDoesNotContainSharedLock();
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testPessimisticReadNoWaitSurvivesLockClauseCopy() {
        AbstractSession postgresSession = createSessionForPlatform(new PostgreSQLPlatform());
        ReadAllQuery sourceQuery = new ReadAllQuery(LockingDog.class);
        sourceQuery.setLockModeType(ObjectLevelReadQuery.PESSIMISTIC_READ, postgresSession);
        sourceQuery.setWaitTimeout(0);
        sourceQuery.prepareCall(postgresSession, new DatabaseRecord());
        Assert.assertEquals(ObjectBuildingQuery.LOCK_SHARED_NOWAIT, sourceQuery.getLockMode());

        // Nested batch and join queries (ForeignReferenceMapping) copy the locking clause.
        ReadAllQuery nestedQuery = new ReadAllQuery(LockingDog.class);
        nestedQuery.setLockingClause(sourceQuery.getLockingClause());
        nestedQuery.prepareCall(postgresSession, new DatabaseRecord());
        Assert.assertTrue("setLockingClause should keep FOR SHARE NOWAIT. SQL: " + nestedQuery.getSQLString(),
                nestedQuery.getSQLString().endsWith(" FOR SHARE NOWAIT"));

        // Extended pessimistic lock scope target queries (ForeignReferenceMapping.extendPessimisticLockScopeInTargetQuery) copy only the lock mode.
        ReadAllQuery targetQuery = new ReadAllQuery(LockingDog.class);
        targetQuery.setLockMode(sourceQuery.getLockMode());
        targetQuery.prepareCall(postgresSession, new DatabaseRecord());
        Assert.assertTrue("Copying the lock mode should keep FOR SHARE NOWAIT. SQL: " + targetQuery.getSQLString(),
                targetQuery.getSQLString().endsWith(" FOR SHARE NOWAIT"));
    }

    @Test
    public void testPessimisticReadNoWaitForUpdateOfClause() {
        // RelationTableMechanism.setRelationTableLockingClause builds a ForUpdateOfClause with the source lock mode.
        org.eclipse.persistence.platform.database.DatabasePlatform[] platforms = { new OraclePlatform(), new PostgreSQLPlatform() };
        for (org.eclipse.persistence.platform.database.DatabasePlatform platform : platforms) {
            AbstractSession session = createSessionForPlatform(platform);
            ReadAllQuery query = new ReadAllQuery(LockingDog.class);
            ForUpdateOfClause clause = new ForUpdateOfClause();
            clause.setLockMode(ObjectBuildingQuery.LOCK_SHARED_NOWAIT);
            clause.addLockedExpression(query.getExpressionBuilder());
            query.setLockingClause(clause);
            query.prepareCall(session, new DatabaseRecord());
            String lockSql = query.getSQLString();
            Assert.assertTrue(platform.getClass().getSimpleName() + " should print FOR UPDATE OF ... NOWAIT. SQL: " + lockSql,
                    lockSql.contains(" FOR UPDATE OF ") && lockSql.endsWith(" NOWAIT"));
        }
    }

    @Test
    public void testUpgradedLockBlocksOtherReader() throws Exception {
        EntityManager em = emf.createEntityManager();
        final EntityManager em2 = emf.createEntityManager();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            em.getTransaction().begin();
            em2.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);
            em.lock(dog, LockModeType.PESSIMISTIC_WRITE);

            final CountDownLatch started = new CountDownLatch(1);
            Future<LockingDog> reader = executor.submit(new Callable<LockingDog>() {
                @Override
                public LockingDog call() {
                    started.countDown();
                    return em2.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
                }
            });
            started.await();
            Thread.sleep(3000);
            LockContention.assertBlocked(reader, "PESSIMISTIC_READ in another transaction should wait for the upgraded PESSIMISTIC_WRITE lock");

            // Rolling back the first transaction releases the lock, so the other transaction can read the dog.
            em.getTransaction().rollback();
            LockingDog read = LockContention.getAfterRelease(reader, em2, new Callable<LockingDog>() {
                @Override
                public LockingDog call() {
                    return em2.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
                }
            });
            Assert.assertEquals(dogId, read.getId());
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            executor.shutdown();
            executor.awaitTermination(30, TimeUnit.SECONDS);
            if (em2.getTransaction().isActive()) {
                em2.getTransaction().rollback();
            }
            em.close();
            em2.close();
        }
    }

    @Test
    public void testPessimisticReadJpqlLockTimeoutHint() {
        // javax.persistence.lock.timeout is in milliseconds, and the SQL uses whole seconds.
        List<String> waitSql = findDogWithJpqlPessimisticRead(5000);
        assertSqlContains(getPlatform().getSelectForShareWaitString(5));
        // Platforms without a NOWAIT form (Derby, DB2) print the same lock for both; check only when they differ.
        String noWaitLock = getPlatform().getSelectForShareNoWaitString();
        if (!noWaitLock.equals(getPlatform().getSelectForShareWaitString(5))) {
            Assert.assertFalse("A positive timeout must not use the NOWAIT lock. SQL: " + waitSql,
                    waitSql.toString().contains(noWaitLock));
        }

        findDogWithJpqlPessimisticRead(0);
        assertSqlContains(getPlatform().getSelectForShareNoWaitString());
    }

    @Test
    public void testPessimisticReadEscalatesToWriteViaRefresh() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));

            sql.clear();
            em.refresh(dog, LockModeType.PESSIMISTIC_WRITE);
            assertSqlContains(getPlatform().getSelectForUpdateString());
            assertSqlDoesNotContainSharedLock();
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));

            // A refresh with PESSIMISTIC_READ still runs its query, but does not downgrade the lock.
            sql.clear();
            em.refresh(dog, LockModeType.PESSIMISTIC_READ);
            assertSqlContains(getPlatform().getSelectForShareString());
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testClonePessimisticLockedWithDescriptorLockingPolicy() {
        // ObjectLevelReadQuery.isClonePessimisticLocked applies only to descriptors with a PessimisticLockingPolicy.
        ClassDescriptor descriptor = getSession().getDescriptor(LockingDog.class);
        CMPPolicy cmpPolicy = descriptor.getCMPPolicy();
        Assert.assertNotNull("JPA descriptors have a CMP policy", cmpPolicy);
        PessimisticLockingPolicy oldPolicy = cmpPolicy.getPessimisticLockingPolicy();
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);
            cmpPolicy.setPessimisticLockingPolicy(new PessimisticLockingPolicy());
            UnitOfWorkImpl uow = em.unwrap(UnitOfWorkImpl.class);

            Assert.assertFalse("A shared lock is not enough for an exclusive lock query",
                    newLockQuery(descriptor, ObjectBuildingQuery.LOCK).isClonePessimisticLocked(dog, uow));
            Assert.assertFalse("A shared lock is not enough for an exclusive NOWAIT lock query",
                    newLockQuery(descriptor, ObjectBuildingQuery.LOCK_NOWAIT).isClonePessimisticLocked(dog, uow));
            Assert.assertTrue("A shared lock is enough for a shared lock query",
                    newLockQuery(descriptor, ObjectBuildingQuery.LOCK_SHARED).isClonePessimisticLocked(dog, uow));
            Assert.assertTrue("A shared lock is enough for a shared NOWAIT lock query",
                    newLockQuery(descriptor, ObjectBuildingQuery.LOCK_SHARED_NOWAIT).isClonePessimisticLocked(dog, uow));

            em.lock(dog, LockModeType.PESSIMISTIC_WRITE);
            Assert.assertTrue("An exclusive lock is enough for an exclusive lock query",
                    newLockQuery(descriptor, ObjectBuildingQuery.LOCK).isClonePessimisticLocked(dog, uow));
            Assert.assertTrue("An exclusive lock is enough for a shared lock query",
                    newLockQuery(descriptor, ObjectBuildingQuery.LOCK_SHARED).isClonePessimisticLocked(dog, uow));
        } finally {
            cmpPolicy.setPessimisticLockingPolicy(oldPolicy);
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private ReadObjectQuery newLockQuery(ClassDescriptor descriptor, short lockMode) {
        ReadObjectQuery query = new ReadObjectQuery(LockingDog.class);
        query.setDescriptor(descriptor);
        query.setLockMode(lockMode);
        return query;
    }

    /**
     * Runs a JPQL PESSIMISTIC_READ query for the dog with the lock timeout hint (milliseconds) in its own
     * transaction, checks that the lock is recorded as PESSIMISTIC_READ, and returns the captured SQL.
     */
    private List<String> findDogWithJpqlPessimisticRead(int timeoutMillis) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            sql.clear();
            LockingDog dog = em.createQuery("SELECT d FROM LockingDog d WHERE d.id = :id", LockingDog.class)
                    .setParameter("id", dogId)
                    .setLockMode(LockModeType.PESSIMISTIC_READ)
                    .setHint(QueryHints.PESSIMISTIC_LOCK_TIMEOUT, timeoutMillis)
                    .getSingleResult();
            Assert.assertNotNull(dog);
            Assert.assertEquals(LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));
            return sql;
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    /**
     * MySQL before 8.0.1 and MariaDB before 10.3.0 have no NOWAIT. MySQLPlatform knows the server version after login.
     */
    private boolean supportsNoWait() {
        DatabasePlatform platform = getPlatform();
        return !(platform instanceof MySQLPlatform) || platform.getSelectForShareNoWaitString().contains("NOWAIT");
    }

    /**
     * Returns a MySQLPlatform initialized as for a server with the version, or not initialized if the version is null.
     */
    private static MySQLPlatform createMySQLPlatform(final String serverVersion) throws Exception {
        MySQLPlatform platform = new MySQLPlatform();
        if (serverVersion != null) {
            ClassLoader loader = TestPessimisticReadSharedLock.class.getClassLoader();
            final DatabaseMetaData metaData = (DatabaseMetaData) Proxy.newProxyInstance(loader, new Class<?>[] { DatabaseMetaData.class },
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            if ("getDatabaseProductVersion".equals(method.getName())) {
                                return serverVersion;
                            }
                            if ("getDriverVersion".equals(method.getName())) {
                                return "8.2.0";
                            }
                            throw new UnsupportedOperationException(method.getName());
                        }
                    });
            Connection connection = (Connection) Proxy.newProxyInstance(loader, new Class<?>[] { Connection.class },
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            if ("getMetaData".equals(method.getName())) {
                                return metaData;
                            }
                            throw new UnsupportedOperationException(method.getName());
                        }
                    });
            platform.initializeConnectionData(connection);
        }
        return platform;
    }

    private AbstractSession createSessionForPlatform(org.eclipse.persistence.platform.database.DatabasePlatform platform) {
        Project clonedProject = getSession().getProject().clone();
        clonedProject.setLogin(new DatabaseLogin(platform));
        return new DatabaseSessionImpl(clonedProject);
    }

    private String preparePaginatedLockSql(AbstractSession session, String lockModeType, int firstResult, int maxRows) {
        return preparePaginatedLockSql(session, lockModeType, firstResult, maxRows, null, null);
    }

    private String preparePaginatedLockSql(AbstractSession session, String lockModeType, int firstResult, int maxRows, Integer waitTimeout, TimeUnit waitTimeoutUnit) {
        ReadAllQuery query = new ReadAllQuery(LockingDog.class);
        query.setLockModeType(lockModeType, session);
        if (waitTimeout != null) {
            query.setWaitTimeout(waitTimeout);
            if (waitTimeoutUnit != null) {
                query.setWaitTimeoutUnit(waitTimeoutUnit);
            }
        }
        query.setFirstResult(firstResult);
        query.setMaxRows(maxRows);
        query.prepareCall(session, new DatabaseRecord());
        return query.getSQLString();
    }

    private void assertSqlContains(String expected) {
        Assert.assertFalse("Expected SQL to be captured", sql.isEmpty());
        for (int i = 0; i < sql.size(); i++) {
            if (sql.get(i).contains(expected)) {
                return;
            }
        }
        Assert.fail("Expected SQL containing [" + expected + "]. All SQL: " + sql);
    }

    private void assertSqlDoesNotContainSharedLock() {
        for (int i = 0; i < sql.size(); i++) {
            assertNoSharedLock(sql.get(i));
        }
    }

    @Test
    public void testLockUpgradeKeepsUncommittedChanges() {
        // Same expectation as PessimisticLockEntityRefreshTestSuite: locking an entity that is already
        // locked does not refresh it, also when the lock must be upgraded.
        LockModeType[][] upgrades = {
                { LockModeType.PESSIMISTIC_READ, LockModeType.PESSIMISTIC_WRITE },
                { LockModeType.PESSIMISTIC_READ, LockModeType.PESSIMISTIC_FORCE_INCREMENT },
                { LockModeType.PESSIMISTIC_WRITE, LockModeType.PESSIMISTIC_FORCE_INCREMENT } };
        for (LockModeType[] upgrade : upgrades) {
            assertUpgradeKeepsUncommittedChanges(upgrade[0], upgrade[1], true);
            assertUpgradeKeepsUncommittedChanges(upgrade[0], upgrade[1], false);
        }
    }

    @Test
    public void testLockUpgradeUsesLockTimeoutHint() {
        Assume.assumeTrue("The database has no NOWAIT", supportsNoWait());
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(dog);

            Map<String, Object> properties = new HashMap<String, Object>();
            properties.put(QueryHints.PESSIMISTIC_LOCK_TIMEOUT, 0);
            sql.clear();
            em.lock(dog, LockModeType.PESSIMISTIC_WRITE, properties);
            assertSqlContains(getPlatform().getSelectForUpdateNoWaitString());
            Assert.assertEquals(LockModeType.PESSIMISTIC_WRITE, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    /**
     * Locks the dog with the first lock mode, changes its name, upgrades the lock with find or lock,
     * and checks that the change is kept in memory and written on flush.
     */
    private void assertUpgradeKeepsUncommittedChanges(LockModeType first, LockModeType second, boolean useFind) {
        String message = first + " then " + second + (useFind ? " with find" : " with lock");
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, first);
            Assert.assertNotNull(message, dog);
            int versionBefore = getVersion(em);
            dog.setName("changed");

            LockingDog upgraded = dog;
            if (useFind) {
                upgraded = em.find(LockingDog.class, dogId, second);
            } else {
                em.lock(dog, second);
            }
            Assert.assertSame(message, dog, upgraded);
            Assert.assertEquals(message + ": the upgrade must keep the uncommitted change", "changed", dog.getName());
            Assert.assertEquals(message, second, em.getLockMode(dog));

            em.flush();
            Assert.assertEquals(message + ": the change must be written", "changed", getName(em));
            Assert.assertEquals(message + ": the version must be incremented once", versionBefore + 1, getVersion(em));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    @Test
    public void testFailedLockUpgradeThrowsLockException() {
        // The upgrade can only fail while another transaction holds a shared lock on the same row.
        Assume.assumeFalse("The platform has no shared lock",
                getPlatform().getSelectForShareString().equals(getPlatform().getSelectForUpdateString()));
        Assume.assumeTrue("The database has no NOWAIT", supportsNoWait());
        assertFailedLockUpgrade(false);
        assertFailedLockUpgrade(true);
    }

    @Test
    public void testForceIncrementUpgradeRequiresVersion() {
        int unversionedId = persistUnversionedDog();
        // A new PESSIMISTIC_FORCE_INCREMENT lock on an entity without a version field is rejected.
        String expectedMessage = getForceIncrementFailure(unversionedId, null, false);
        LockModeType[] firstLocks = { LockModeType.PESSIMISTIC_READ, LockModeType.PESSIMISTIC_WRITE };
        for (LockModeType first : firstLocks) {
            Assert.assertEquals(first + " then PESSIMISTIC_FORCE_INCREMENT with lock", expectedMessage,
                    getForceIncrementFailure(unversionedId, first, false));
            Assert.assertEquals(first + " then PESSIMISTIC_FORCE_INCREMENT with find", expectedMessage,
                    getForceIncrementFailure(unversionedId, first, true));
        }
    }

    /**
     * Another transaction holds a shared lock on the dog. This transaction also gets a shared lock, then
     * tries to upgrade it to PESSIMISTIC_WRITE with NOWAIT. The upgrade must fail with a JPA lock exception,
     * set the transaction state for that exception, and keep the shared lock recorded.
     */
    private void assertFailedLockUpgrade(boolean useFind) {
        String message = useFind ? "find" : "lock";
        EntityManager em = emf.createEntityManager();
        EntityManager other = emf.createEntityManager();
        try {
            other.getTransaction().begin();
            Assert.assertNotNull(message, other.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ));
            em.getTransaction().begin();
            LockingDog dog = em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_READ);
            Assert.assertNotNull(message, dog);

            Map<String, Object> properties = new HashMap<String, Object>();
            properties.put(QueryHints.PESSIMISTIC_LOCK_TIMEOUT, 0);
            try {
                if (useFind) {
                    em.find(LockingDog.class, dogId, LockModeType.PESSIMISTIC_WRITE, properties);
                } else {
                    em.lock(dog, LockModeType.PESSIMISTIC_WRITE, properties);
                }
                Assert.fail(message + ": the upgrade should fail while another transaction holds a shared lock");
            } catch (PessimisticLockException e) {
                Assert.assertTrue(message + ": PessimisticLockException must mark the transaction for rollback",
                        em.getTransaction().getRollbackOnly());
            } catch (LockTimeoutException e) {
                Assert.assertFalse(message + ": LockTimeoutException must not mark the transaction for rollback",
                        em.getTransaction().getRollbackOnly());
            }
            Assert.assertTrue(message, em.getTransaction().isActive());
            Assert.assertEquals(message + ": the failed upgrade must keep the shared lock", LockModeType.PESSIMISTIC_READ, em.getLockMode(dog));
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            if (other.getTransaction().isActive()) {
                other.getTransaction().rollback();
            }
            em.close();
            other.close();
        }
    }

    /**
     * Reads the unversioned dog with the first lock mode (or no lock if null), requests
     * PESSIMISTIC_FORCE_INCREMENT with lock or find, and returns the message of the PersistenceException.
     */
    private String getForceIncrementFailure(int id, LockModeType first, boolean useFind) {
        String message = first + " then PESSIMISTIC_FORCE_INCREMENT" + (useFind ? " with find" : " with lock");
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            UnversionedDog dog = (first == null) ? em.find(UnversionedDog.class, id) : em.find(UnversionedDog.class, id, first);
            Assert.assertNotNull(message, dog);
            try {
                if (useFind) {
                    em.find(UnversionedDog.class, id, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
                } else {
                    em.lock(dog, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
                }
                Assert.fail(message + ": an entity without a version field must be rejected");
                return null;
            } catch (PersistenceException e) {
                Assert.assertEquals(message, PersistenceException.class, e.getClass());
                return e.getMessage();
            }
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private int persistUnversionedDog() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            UnversionedDog dog = new UnversionedDog();
            dog.setName("unversioned");
            em.persist(dog);
            em.getTransaction().commit();
            return dog.getId();
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    private String getName(EntityManager em) {
        return em.createQuery("SELECT d.name FROM LockingDog d WHERE d.id = :id", String.class)
                .setParameter("id", dogId)
                .getSingleResult();
    }

    private int getVersion(EntityManager em) {
        return em.createQuery("SELECT d.version FROM LockingDog d WHERE d.id = :id", Integer.class)
                .setParameter("id", dogId)
                .getSingleResult();
    }

    private AbstractSession getSession() {
        return emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession();
    }

    /**
     * Prepares a LockingDog ReadAllQuery with the lock mode type and timeout (in seconds),
     * and returns its SQL. The query is not executed.
     */
    private String prepareLockSql(String lockModeType, Integer waitTimeoutSeconds) {
        return prepareLockSql(getSession(), lockModeType, waitTimeoutSeconds, TimeUnit.SECONDS);
    }

    private String prepareLockSql(AbstractSession session, String lockModeType, Integer waitTimeout, TimeUnit waitTimeoutUnit) {
        ReadAllQuery query = new ReadAllQuery(LockingDog.class);
        query.setLockModeType(lockModeType, session);
        if (waitTimeout != null) {
            query.setWaitTimeout(waitTimeout);
            if (waitTimeoutUnit != null) {
                query.setWaitTimeoutUnit(waitTimeoutUnit);
            }
        }
        query.prepareCall(session, new DatabaseRecord());
        return query.getSQLString();
    }

    /**
     * On platforms with a shared lock, the SQL must not contain the shared lock string.
     */
    private void assertNoSharedLock(String sql) {
        DatabasePlatform platform = getPlatform();
        if (!platform.getSelectForShareString().equals(platform.getSelectForUpdateString())) {
            Assert.assertFalse("SQL should not use the shared lock. SQL: " + sql, sql.contains(platform.getSelectForShareString()));
        }
    }
}
