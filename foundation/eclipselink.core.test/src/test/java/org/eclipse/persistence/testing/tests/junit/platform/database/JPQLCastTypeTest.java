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

// Contributors:
//     12/02/2026-6.0 Doug Clarke
//       - 2776: map the Jakarta Persistence portable CAST targets to database types,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.tests.junit.platform.database;

import java.math.BigDecimal;
import java.sql.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.jpa.jpql.HermesParser;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.platform.database.DerbyPlatform;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.MariaDBPlatform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.platform.database.Oracle23Platform;
import org.eclipse.persistence.platform.database.OraclePlatform;
import org.eclipse.persistence.platform.database.PostgreSQLPlatform;
import org.eclipse.persistence.platform.database.SQLServerPlatform;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.Assert;
import org.junit.Test;

/**
 * Issue 2776: the Jakarta Persistence portable CAST targets (STRING, INTEGER, LONG, FLOAT,
 * DOUBLE) must be printed as a type the database accepts, and any other CAST type must be
 * printed as written.
 */
public class JPQLCastTypeTest {

    private static final List<String> TARGETS = List.of("STRING", "INTEGER", "LONG", "FLOAT", "DOUBLE");

    @Test
    public void testDefaultPlatform() {
        assertCastTypes(DatabasePlatform::new, "VARCHAR(4000)", "INTEGER", "BIGINT", "FLOAT", "DOUBLE");
    }

    @Test
    public void testH2() {
        assertCastTypes(H2Platform::new, "VARCHAR(4000)", "INTEGER", "BIGINT", "FLOAT", "DOUBLE");
    }

    @Test
    public void testDerby() {
        assertCastTypes(DerbyPlatform::new, "VARCHAR(32672)", "INTEGER", "BIGINT", "FLOAT", "DOUBLE");
    }

    /**
     * Derby cannot CAST a number to VARCHAR, so a number cast to STRING goes through a CHAR
     * sized for its type and RTRIM; any other value is cast to VARCHAR(32672).
     */
    @Test
    public void testDerbyString() {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put("id", "RTRIM(CAST(ID AS CHAR(11)))");
        expected.put("total", "RTRIM(CAST(TOTAL AS CHAR(20)))");
        expected.put("ratio", "RTRIM(CAST(RATIO AS CHAR(24)))");
        expected.put("amount", "RTRIM(CAST(AMOUNT AS CHAR(33)))");
        expected.put("code", "CAST(CODE AS VARCHAR(32672))");
        expected.put("created", "CAST(CREATED AS VARCHAR(32672))");
        expected.forEach((attribute, sql) -> {
            for (String written : List.of("STRING", "string", "String")) {
                DatabaseSessionImpl session = session(new DerbyPlatform());
                DatabaseQuery query = new HermesParser().buildQuery("SELECT CAST(i." + attribute + " AS " + written
                        + ") FROM Item i WHERE CAST(i." + attribute + " AS " + written + ") IS NOT NULL", session);
                query.prepareCall(session, new DatabaseRecord());
                String generated = query.getCall().getSQLString();
                Assert.assertEquals(generated, "SELECT " + sql + " FROM ITEM WHERE (" + sql + " IS NOT NULL)", generated);
            }
        });
    }

    @Test
    public void testPostgreSQL() {
        assertCastTypes(PostgreSQLPlatform::new, "VARCHAR", "INTEGER", "BIGINT", "FLOAT", "DOUBLE PRECISION");
    }

    @Test
    public void testOracle() {
        assertCastTypes(OraclePlatform::new, "VARCHAR2(4000)", "INTEGER", "NUMBER(19)", "FLOAT", "BINARY_DOUBLE");
        assertCastTypes(Oracle23Platform::new, "VARCHAR2(4000)", "INTEGER", "NUMBER(19)", "FLOAT", "BINARY_DOUBLE");
    }

    @Test
    public void testSQLServer() {
        assertCastTypes(SQLServerPlatform::new, "NVARCHAR(MAX)", "INTEGER", "BIGINT", "FLOAT", "FLOAT");
    }

    @Test
    public void testMySQL() {
        assertCastTypes(MySQLPlatform::new, "CHAR", "SIGNED", "SIGNED", "FLOAT", "DOUBLE");
        assertCastTypes(MariaDBPlatform::new, "CHAR", "SIGNED", "SIGNED", "FLOAT", "DOUBLE");
    }

    @Test
    public void testOtherTypesArePrintedAsWritten() {
        for (Supplier<DatabasePlatform> platform : List.<Supplier<DatabasePlatform>>of(
                PostgreSQLPlatform::new, OraclePlatform::new, SQLServerPlatform::new, MySQLPlatform::new)) {
            for (String type : List.of("VARCHAR(20)", "DECIMAL(10,2)", "TIMESTAMP")) {
                Assert.assertEquals(type, platform.get().getJPQLCastType(type));
                assertTranslation(platform.get(), type, type);
            }
        }
    }

    /**
     * Checks the platform mapping and the SQL generated from JPQL for each portable target,
     * in upper, lower and mixed case, in both the SELECT and the WHERE clause.
     */
    private static void assertCastTypes(Supplier<? extends DatabasePlatform> platform, String... expected) {
        Map<String, String> types = new LinkedHashMap<>();
        for (int index = 0; index < TARGETS.size(); index++) {
            types.put(TARGETS.get(index), expected[index]);
        }
        types.forEach((target, databaseType) -> {
            String mixed = target.charAt(0) + target.substring(1).toLowerCase();
            for (String written : List.of(target, target.toLowerCase(), mixed)) {
                Assert.assertEquals(written, databaseType, platform.get().getJPQLCastType(written));
                // Derby builds STRING from the value's type, see testDerbyString
                if (!(platform.get() instanceof DerbyPlatform && target.equals("STRING"))) {
                    assertTranslation(platform.get(), written, databaseType);
                }
            }
        });
    }

    private static void assertTranslation(DatabasePlatform platform, String written, String databaseType) {
        DatabaseSessionImpl session = session(platform);
        DatabaseQuery query = new HermesParser().buildQuery("SELECT CAST(i.id AS " + written
                + ") FROM Item i WHERE CAST(i.code AS " + written + ") IS NOT NULL", session);
        query.prepareCall(session, new DatabaseRecord());
        String sql = query.getCall().getSQLString();
        String cast = " AS " + databaseType + ")";
        int select = sql.indexOf(cast);
        Assert.assertTrue(platform.getClass().getSimpleName() + ": " + sql, select > 0);
        Assert.assertTrue(platform.getClass().getSimpleName() + ": " + sql,
                sql.indexOf(cast, select + cast.length()) > sql.indexOf(" WHERE "));
    }

    private static DatabaseSessionImpl session(DatabasePlatform platform) {
        platform.setShouldBindAllParameters(false);
        platform.setShouldBindLiterals(false);
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(platform));
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(Item.class);
        descriptor.setAlias("Item");
        descriptor.addTableName("ITEM");
        descriptor.addPrimaryKeyFieldName("ITEM.ID");
        descriptor.addDirectMapping("id", "ITEM.ID");
        descriptor.addDirectMapping("code", "ITEM.CODE");
        descriptor.addDirectMapping("total", "ITEM.TOTAL");
        descriptor.addDirectMapping("ratio", "ITEM.RATIO");
        descriptor.addDirectMapping("amount", "ITEM.AMOUNT");
        descriptor.addDirectMapping("created", "ITEM.CREATED");
        session.addDescriptor(descriptor);
        session.initializeDescriptors();
        return session;
    }

    public static class Item {
        public Integer id;
        public String code;
        public Long total;
        public Double ratio;
        public BigDecimal amount;
        public Date created;

        public Item() {
        }
    }
}
