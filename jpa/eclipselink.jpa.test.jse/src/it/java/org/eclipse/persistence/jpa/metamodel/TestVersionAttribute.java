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
package org.eclipse.persistence.jpa.metamodel;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import jakarta.persistence.metamodel.IdentifiableType;
import jakarta.persistence.metamodel.SingularAttribute;

import org.eclipse.persistence.annotations.OptimisticLocking;
import org.eclipse.persistence.annotations.OptimisticLockingType;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The metamodel tells which attribute is the version. With optimistic locking that compares columns, there is none.
 */
@RunWith(EmfRunner.class)
public class TestVersionAttribute {

    @Emf(classes = {Versioned.class, ChangedColumns.class, AllColumns.class, SelectedColumns.class,
            LockedBase.class, LockedChild.class, IgnoredVersion.class})
    private EntityManagerFactory emf;

    @Test
    public void testVersion() {
        IdentifiableType<Versioned> type = emf.getMetamodel().entity(Versioned.class);
        assertTrue(type.hasVersionAttribute());
        assertEquals("version", type.getVersion(int.class).getName());
        assertTrue(type.getSingularAttribute("version").isVersion());
        assertFalse(type.getSingularAttribute("name").isVersion());
    }

    @Test
    public void testChangedColumns() {
        assertNoVersion(ChangedColumns.class);
    }

    @Test
    public void testAllColumns() {
        assertNoVersion(AllColumns.class);
    }

    @Test
    public void testSelectedColumns() {
        assertNoVersion(SelectedColumns.class);
    }

    @Test
    public void testLockingOfMappedSuperclass() {
        assertNoVersion(LockedBase.class);
        assertNoVersion(LockedChild.class);
    }

    /** The locking type wins over the version attribute, which is then an ordinary column. */
    @Test
    public void testIgnoredVersion() {
        assertNoVersion(IgnoredVersion.class);
    }

    private <X> void assertNoVersion(Class<X> entityClass) {
        IdentifiableType<X> type = (IdentifiableType<X>) emf.getMetamodel().managedType(entityClass);
        for (SingularAttribute<? super X, ?> attribute : type.getSingularAttributes()) {
            assertFalse(attribute.getName(), attribute.isVersion());
        }
        assertFalse(type.hasVersionAttribute());
        assertThrows(IllegalArgumentException.class, () -> type.getVersion(int.class));
        assertThrows(IllegalArgumentException.class, () -> type.getDeclaredVersion(int.class));
    }

    @Entity(name = "VersionAttributeVersioned")
    public static class Versioned {
        @Id
        private long id;
        private String name;
        @Version
        private int version;
    }

    @Entity(name = "VersionAttributeChanged")
    @OptimisticLocking(type = OptimisticLockingType.CHANGED_COLUMNS)
    public static class ChangedColumns {
        @Id
        private long id;
        private String name;
    }

    @Entity(name = "VersionAttributeAll")
    @OptimisticLocking(type = OptimisticLockingType.ALL_COLUMNS)
    public static class AllColumns {
        @Id
        private long id;
        private String name;
    }

    @Entity(name = "VersionAttributeSelected")
    @OptimisticLocking(type = OptimisticLockingType.SELECTED_COLUMNS, selectedColumns = @Column(name = "NAME"))
    public static class SelectedColumns {
        @Id
        private long id;
        private String name;
    }

    @MappedSuperclass
    @OptimisticLocking(type = OptimisticLockingType.CHANGED_COLUMNS)
    public static class LockedBase {
        @Id
        private long id;
        private String name;
    }

    @Entity(name = "VersionAttributeChild")
    public static class LockedChild extends LockedBase {
        private String title;
    }

    @Entity(name = "VersionAttributeIgnored")
    @OptimisticLocking(type = OptimisticLockingType.CHANGED_COLUMNS)
    public static class IgnoredVersion {
        @Id
        private long id;
        @Version
        private int version;
    }
}
