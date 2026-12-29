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
//     12/29/2026-6.0 Doug Clarke
//       - 3454: history policy configuration errors
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.testing.tests.junit.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.exceptions.EclipseLinkException;
import org.eclipse.persistence.exceptions.IntegrityException;
import org.eclipse.persistence.history.HistoryPolicy;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.logging.DefaultSessionLog;
import org.eclipse.persistence.logging.SessionLogEntry;
import org.eclipse.persistence.mappings.DirectCollectionMapping;
import org.eclipse.persistence.mappings.ManyToManyMapping;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.Test;

/**
 * Configuration values of {@link HistoryPolicy}: null, empty and blank names are refused when they are set,
 * and a policy that names no start field, no end field or no history table, or that leaves a history table
 * without a start or end field, is reported when the descriptors are initialized, instead of failing later
 * in SQL. A history table named for a table the class does not have is logged.
 */
public class HistoryPolicyConfigurationTest {

    private static final String[] BAD_NAMES = {null, "", " ", "\t"};

    @Test
    public void testBadHistoryTableNames() {
        for (String name : BAD_NAMES) {
            HistoryPolicy policy = new HistoryPolicy();
            assertThrows("[" + name + "]", IllegalArgumentException.class, () -> policy.addHistoryTableName(name));
            assertThrows("[" + name + "]", IllegalArgumentException.class, () -> policy.addHistoryTableName("EMP", name));
            assertThrows("[" + name + "]", IllegalArgumentException.class, () -> policy.addHistoryTableName(null, name));
            assertTrue("nothing added", policy.getHistoricalTables().isEmpty());
        }
        HistoryPolicy policy = new HistoryPolicy();
        assertThrows("blank source", IllegalArgumentException.class, () -> policy.addHistoryTableName(" ", "EMP_HIST"));
        // a null or empty source table means the next table of the descriptor, by position
        policy.addHistoryTableName(null, "EMP_HIST");
        policy.addHistoryTableName("", "EMP_X_HIST");
        assertEquals(2, policy.getHistoricalTables().size());
    }

    @Test
    public void testBadFieldNames() {
        for (String name : new String[] {null, "", " ", "\t", "EMP_HIST."}) {
            HistoryPolicy policy = new HistoryPolicy();
            assertThrows("[" + name + "]", IllegalArgumentException.class, () -> policy.addStartFieldName(name));
            assertThrows("[" + name + "]", IllegalArgumentException.class, () -> policy.addEndFieldName(name));
            assertTrue(policy.getStartFields() == null || policy.getStartFields().isEmpty());
            assertTrue(policy.getEndFields() == null || policy.getEndFields().isEmpty());
        }
    }

    @Test
    public void testBadFieldTypes() {
        HistoryPolicy policy = new HistoryPolicy();
        assertThrows("before the field", IllegalStateException.class, () -> policy.setStartFieldType(Timestamp.class));
        assertThrows("before the field", IllegalStateException.class, () -> policy.setEndFieldType("ROW_END", Timestamp.class));
        policy.addStartFieldName("ROW_START");
        policy.addEndFieldName("ROW_END");
        assertThrows(IllegalArgumentException.class, () -> policy.setStartFieldType(null));
        assertThrows(IllegalArgumentException.class, () -> policy.setEndFieldType("ROW_END", null));
        policy.setStartFieldType(java.util.Date.class);
        policy.setEndFieldType("ROW_END", java.util.Date.class);
        assertEquals(java.util.Date.class, policy.getStartFields().get(0).getType());
        assertEquals(java.util.Date.class, policy.getEndFields().get(0).getType());
    }

    @Test
    public void testUnknownStart() {
        HistoryPolicy policy = new HistoryPolicy();
        Timestamp standard = policy.getUnknownStart();
        assertEquals(Timestamp.valueOf("1970-01-02 00:00:00"), standard);
        Timestamp custom = Timestamp.valueOf("2000-01-01 00:00:00");
        policy.setUnknownStart(custom);
        assertEquals(custom, policy.getUnknownStart());
        policy.setUnknownStart(null);
        assertEquals("null restores the default", standard, policy.getUnknownStart());
    }

    @Test
    public void testClock() {
        HistoryPolicy policy = new HistoryPolicy();
        assertFalse("local time by default", policy.shouldUseDatabaseTime());
        policy.useDatabaseTime();
        assertTrue(policy.shouldUseDatabaseTime());
        policy.useLocalTime();
        assertFalse(policy.shouldUseDatabaseTime());
        policy.setShouldUseDatabaseTime(true);
        assertTrue(policy.shouldUseDatabaseTime());
    }

    @Test
    public void testNoStartField() {
        assertError(DescriptorException.HISTORY_POLICY_FIELD_NOT_SET, "start", policy -> {
            policy.addHistoryTableName("EMP_HIST");
            policy.addHistoryTableName("EMP_X_HIST");
            policy.addEndFieldName("ROW_END");
        }, null);
    }

    @Test
    public void testNoEndField() {
        assertError(DescriptorException.HISTORY_POLICY_FIELD_NOT_SET, "end", policy -> {
            policy.addHistoryTableName("EMP_HIST");
            policy.addStartFieldName("ROW_START");
        }, null);
    }

    @Test
    public void testNoHistoryTable() {
        assertError(DescriptorException.HISTORY_POLICY_TABLE_NOT_SET, null, policy -> {
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
        }, null);
    }

    @Test
    public void testTooManyHistoryTablesByPosition() {
        assertError(DescriptorException.HISTORY_POLICY_TOO_MANY_TABLES, "3", policy -> {
            policy.addHistoryTableName("EMP_HIST");
            policy.addHistoryTableName("EMP_X_HIST");
            policy.addHistoryTableName("EMP_Y_HIST");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
        }, null);
    }

    @Test
    public void testHistoryTableWithoutItsField() {
        assertError(DescriptorException.HISTORY_POLICY_TABLE_FIELD_NOT_SET, "EMP_X_HIST", policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addStartFieldName("EMP_HIST.ROW_START");
            policy.addStartFieldName("EMP_X_HIST.ROW_START");
            policy.addEndFieldName("EMP_HIST.ROW_END");
        }, null);
        assertError(DescriptorException.HISTORY_POLICY_TABLE_FIELD_NOT_SET, "EMP_X_HIST", policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addStartFieldName("EMP_HIST.ROW_START");
            policy.addStartFieldName("OTHER_HIST.ROW_START");
            policy.addEndFieldName("ROW_END");
        }, null);
    }

    @Test
    public void testMappingPolicyErrors() {
        assertError(DescriptorException.HISTORY_POLICY_TABLE_NOT_SET, null, HistoryPolicyConfigurationTest::validPolicy, policy -> {
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
        });
        assertError(DescriptorException.HISTORY_POLICY_FIELD_NOT_SET, "start", HistoryPolicyConfigurationTest::validPolicy, policy -> {
            policy.addHistoryTableName("EMP_PROJ_HIST");
            policy.addEndFieldName("ROW_END");
        });
    }

    @Test
    public void testTableNotMappedIsLogged() {
        List<String> warnings = new ArrayList<>();
        DatabaseSessionImpl session = session(policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMPX", "EMPX_HIST");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
        }, null, warnings);
        session.initializeDescriptors();
        assertEquals(warnings.toString(), 1, warnings.size());
        assertTrue(warnings.get(0), warnings.get(0).contains("EMPX_HIST") && warnings.get(0).contains("EMPX"));
        HistoryPolicy policy = session.getDescriptor(Employee.class).getHistoryPolicy();
        assertEquals(1, policy.getHistoricalTables().size());
    }

    /** Valid configurations initialize, with no warning: by position, by table, with qualified fields, schemas and delimiters. */
    @Test
    public void testValidConfigurations() {
        List<Consumer<HistoryPolicy>> configurations = List.of(
                HistoryPolicyConfigurationTest::validPolicy,
                policy -> {
                    policy.addHistoryTableName("EMP_HIST");
                    policy.addStartFieldName("ROW_START");
                    policy.addEndFieldName("ROW_END");
                },
                policy -> {
                    policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
                    policy.addHistoryTableName("EMP", "EMP_HIST");
                    policy.addStartFieldName("EMP_HIST.S1");
                    policy.addStartFieldName("EMP_X_HIST.S2");
                    policy.addEndFieldName("EMP_HIST.E1");
                    policy.addEndFieldName("EMP_X_HIST.E2");
                },
                policy -> {
                    policy.addHistoryTableName("EMP", "HIST.EMP_HIST");
                    policy.addHistoryTableName("EMP_X", "\"Emp X Hist\"");
                    policy.addStartFieldName("ROW_START");
                    policy.addEndFieldName("ROW_END");
                });
        for (Consumer<HistoryPolicy> configuration : configurations) {
            List<String> warnings = new ArrayList<>();
            DatabaseSessionImpl session = session(configuration, HistoryPolicyConfigurationTest::validMappingPolicy, warnings);
            session.initializeDescriptors();
            assertTrue(warnings.toString(), warnings.isEmpty());
            HistoryPolicy policy = session.getDescriptor(Employee.class).getHistoryPolicy();
            assertEquals(policy.getHistoricalTables().size(), policy.getStartFields().size());
            assertEquals(policy.getHistoricalTables().size(), policy.getEndFields().size());
            for (int i = 0; i < policy.getHistoricalTables().size(); i++) {
                DatabaseTable table = policy.getHistoricalTables().get(i);
                assertEquals(table, policy.getStartFields().get(i).getTable());
                assertEquals(table, policy.getEndFields().get(i).getTable());
            }
        }
    }

    private static void validPolicy(HistoryPolicy policy) {
        policy.addHistoryTableName("EMP_HIST");
        policy.addHistoryTableName("EMP_X_HIST");
        policy.addStartFieldName("ROW_START");
        policy.addEndFieldName("ROW_END");
    }

    private static void validMappingPolicy(HistoryPolicy policy) {
        policy.addHistoryTableName("EMP_PROJ_HIST");
        policy.addStartFieldName("ROW_START");
        policy.addEndFieldName("ROW_END");
    }

    private static void assertError(int errorCode, String inMessage, Consumer<HistoryPolicy> employeePolicy, Consumer<HistoryPolicy> projectsPolicy) {
        DatabaseSessionImpl session = session(employeePolicy, projectsPolicy, new ArrayList<>());
        try {
            session.initializeDescriptors();
            fail("no error " + errorCode);
        } catch (IntegrityException expected) {
            List<Integer> codes = new ArrayList<>();
            for (Object caught : expected.getIntegrityChecker().getCaughtExceptions()) {
                EclipseLinkException exception = (EclipseLinkException) caught;
                codes.add(exception.getErrorCode());
                if (exception.getErrorCode() == errorCode) {
                    assertNotNull(exception.getMessage());
                    if (inMessage != null) {
                        assertTrue(exception.getMessage(), exception.getMessage().contains(inMessage));
                    }
                    return;
                }
            }
            fail("expected " + errorCode + " but got " + codes);
        }
    }

    private static DatabaseSessionImpl session(Consumer<HistoryPolicy> employeePolicy, Consumer<HistoryPolicy> projectsPolicy, List<String> warnings) {
        DatabaseSessionImpl session = new DatabaseSessionImpl(new DatabaseLogin(new H2Platform()));
        session.setSessionLog(new DefaultSessionLog() {
            @Override
            public void log(SessionLogEntry entry) {
                if ("history_table_not_mapped".equals(entry.getMessage())) {
                    warnings.add(formatMessage(entry));
                }
            }
        });
        RelationalDescriptor employee = new RelationalDescriptor();
        employee.setJavaClass(Employee.class);
        employee.addTableName("EMP");
        employee.addTableName("EMP_X");
        employee.addPrimaryKeyFieldName("EMP.ID");
        employee.addDirectMapping("id", "EMP.ID");
        employee.addDirectMapping("name", "EMP.NAME");
        employee.addDirectMapping("note", "EMP_X.NOTE");
        ManyToManyMapping projects = new ManyToManyMapping();
        projects.setAttributeName("projects");
        projects.setReferenceClass(Project.class);
        projects.setRelationTableName("EMP_PROJ");
        projects.addSourceRelationKeyFieldName("EMP_PROJ.EMP_ID", "EMP.ID");
        projects.addTargetRelationKeyFieldName("EMP_PROJ.PROJ_ID", "PROJ.ID");
        projects.dontUseIndirection();
        employee.addMapping(projects);
        DirectCollectionMapping nicknames = new DirectCollectionMapping();
        nicknames.setAttributeName("nicknames");
        nicknames.setReferenceTableName("EMP_NICK");
        nicknames.setDirectFieldName("EMP_NICK.NICK");
        nicknames.addReferenceKeyFieldName("EMP_NICK.EMP_ID", "EMP.ID");
        nicknames.dontUseIndirection();
        employee.addMapping(nicknames);
        HistoryPolicy policy = new HistoryPolicy();
        employeePolicy.accept(policy);
        employee.setHistoryPolicy(policy);
        if (projectsPolicy != null) {
            HistoryPolicy mappingPolicy = new HistoryPolicy();
            projectsPolicy.accept(mappingPolicy);
            projects.setHistoryPolicy(mappingPolicy);
        }
        session.addDescriptor(employee);
        RelationalDescriptor project = new RelationalDescriptor();
        project.setJavaClass(Project.class);
        project.addTableName("PROJ");
        project.addPrimaryKeyFieldName("PROJ.ID");
        project.addDirectMapping("id", "PROJ.ID");
        session.addDescriptor(project);
        return session;
    }

    public static class Employee {
        public Long id;
        public String name;
        public String note;
        public List<Project> projects = new ArrayList<>();
        public List<String> nicknames = new ArrayList<>();
    }

    public static class Project {
        public Long id;
    }
}
