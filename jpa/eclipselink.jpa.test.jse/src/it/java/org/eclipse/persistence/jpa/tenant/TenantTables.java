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
package org.eclipse.persistence.jpa.tenant;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.jpa.JpaEntityManager;

/** The tables of the entities in the model package, for two tenants. */
final class TenantTables {
    static final List<String> TENANTS = List.of("A", "B");

    private static final Map<String, String> TABLES = new LinkedHashMap<>();

    static {
        TABLES.put("FOLDER", "ID INTEGER NOT NULL PRIMARY KEY, NAME VARCHAR(20), NOTES VARCHAR(20), PARENT_ID INTEGER");
        TABLES.put("TAG", "TenantFolder_ID INTEGER, TAGS VARCHAR(20)");
        TABLES.put("LABEL", "TenantFolder_ID INTEGER, LABELS VARCHAR(20)");
        TABLES.put("PAGE", "BOOK INTEGER NOT NULL, NUMBER INTEGER NOT NULL, VERSION INTEGER, TITLE VARCHAR(20),"
                + " CODE VARCHAR(20), PRIMARY KEY (BOOK, NUMBER)");
        TABLES.put("PAGE_TEXT", "BOOK INTEGER NOT NULL, NUMBER INTEGER NOT NULL, CONTENT VARCHAR(20)");
        TABLES.put("CARD", "ID INTEGER NOT NULL PRIMARY KEY, NAME VARCHAR(20)");
        TABLES.put("ASSET", "ID INTEGER NOT NULL PRIMARY KEY, KIND VARCHAR(31), NAME VARCHAR(20)");
        TABLES.put("OWNER", "ASSET_ID INTEGER, OWNERS VARCHAR(20)");
        TABLES.put("LENS", "PHOTO_ID INTEGER, LENSES VARCHAR(20)");
    }

    private TenantTables() {
    }

    static void create(EntityManagerFactory factory, String... names) {
        for (String tenant : TENANTS) {
            for (String name : names) {
                execute(factory, "CREATE TABLE JPA_TPT_" + name + "_" + tenant + " (" + TABLES.get(name) + ")");
            }
        }
    }

    static void drop(EntityManagerFactory factory, String... names) {
        for (String tenant : TENANTS) {
            for (String name : names) {
                execute(factory, "DROP TABLE JPA_TPT_" + name + "_" + tenant);
            }
        }
    }

    /** An entity manager of the tenant, with initialized descriptors. */
    static EntityManager open(EntityManagerFactory factory, String tenant) {
        EntityManager manager = factory.createEntityManager(Map.of("eclipselink.tenant-id", tenant));
        // The descriptors are initialized on first use.
        manager.unwrap(JpaEntityManager.class).getUnitOfWork();
        return manager;
    }

    static List<?> select(EntityManagerFactory factory, String sql) {
        return factory.callInTransaction(manager -> manager.createNativeQuery(sql).getResultList());
    }

    private static void execute(EntityManagerFactory factory, String sql) {
        factory.runInTransaction(manager -> manager.createNativeQuery(sql).executeUpdate());
    }
}
