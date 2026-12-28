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
package org.eclipse.persistence.jpa.test.locking;

import java.sql.Timestamp;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.eclipse.persistence.annotations.OptimisticLocking;
import org.eclipse.persistence.annotations.OptimisticLockingType;
import org.eclipse.persistence.internal.databaseaccess.Platform;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;

/**
 * On MySQL and MariaDB, a DATETIME column without a precision has whole seconds. With native SQL and no parameter
 * binding, a date-time in the WHERE clause must match the value that the same literal stored, also while the entity
 * still has the fraction that the database dropped.
 */
@RunWith(EmfRunner.class)
public class TestNativeSqlVersion {

    @Emf(createTables = DDLGen.DROP_CREATE,
            classes = {TimestampVersion.class, LocalDateTimeVersion.class, PreciseVersion.class, AllColumns.class},
            properties = {@Property(name = "eclipselink.cache.shared.default", value = "false"),
                    @Property(name = "eclipselink.locking.timestamp.local.default", value = "true"),
                    @Property(name = "eclipselink.jdbc.native-sql", value = "true"),
                    @Property(name = "eclipselink.jdbc.bind-parameters", value = "false")})
    private EntityManagerFactory emf;

    @Before
    public void setup() {
        Platform platform = emf.unwrap(JpaEntityManagerFactory.class).getDatabaseSession().getPlatform();
        Assume.assumeTrue("Tests the literals of MySQL and MariaDB", platform.isMySQL() || platform.isMariaDB());
    }

    @Test
    public void testTimestamp() {
        updateTwiceAndRemove(new TimestampVersion());
    }

    @Test
    public void testLocalDateTime() {
        updateTwiceAndRemove(new LocalDateTimeVersion());
    }

    @Test
    public void testColumnWithMicroseconds() {
        updateTwiceAndRemove(new PreciseVersion());
    }

    @Test
    public void testAllColumns() {
        updateTwiceAndRemove(new AllColumns());
    }

    private void updateTwiceAndRemove(Named entity) {
        try (EntityManager em = emf.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.persist(entity);
                em.flush();
                for (String name : new String[] {"first", "second"}) {
                    entity.setName(name);
                    em.flush();
                }
                em.clear();
                Named read = em.find(entity.getClass(), 1);
                assertEquals("second", read.getName());
                read.setName("third");
                em.flush();
                em.remove(read);
                em.flush();
            } finally {
                em.getTransaction().rollback();
            }
        }
    }

    public interface Named {
        String getName();

        void setName(String name);
    }

    @Entity(name = "TimestampVersion")
    @Table(name = "NATIVE_TIMESTAMP_VERSION")
    public static class TimestampVersion implements Named {
        @Id
        private int id = 1;
        private String name;
        @Version
        private Timestamp version;

        @Override
        public String getName() {
            return name;
        }

        @Override
        public void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "LocalDateTimeVersion")
    @Table(name = "NATIVE_LOCAL_DATE_TIME_VERSION")
    public static class LocalDateTimeVersion implements Named {
        @Id
        private int id = 1;
        private String name;
        @Version
        private LocalDateTime version;

        @Override
        public String getName() {
            return name;
        }

        @Override
        public void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "PreciseVersion")
    @Table(name = "NATIVE_PRECISE_VERSION")
    public static class PreciseVersion implements Named {
        @Id
        private int id = 1;
        private String name;
        @Version
        @Column(columnDefinition = "DATETIME(6)")
        private Timestamp version;

        @Override
        public String getName() {
            return name;
        }

        @Override
        public void setName(String name) {
            this.name = name;
        }
    }

    @Entity(name = "AllColumns")
    @Table(name = "NATIVE_ALL_COLUMNS")
    @OptimisticLocking(type = OptimisticLockingType.ALL_COLUMNS)
    public static class AllColumns implements Named {
        @Id
        private int id = 1;
        private String name = "new";
        @Column(columnDefinition = "DATETIME")
        private LocalDateTime created = LocalDateTime.of(2026, 1, 2, 14, 30, 25, 123_000_000);

        @Override
        public String getName() {
            return name;
        }

        @Override
        public void setName(String name) {
            this.name = name;
        }
    }
}
