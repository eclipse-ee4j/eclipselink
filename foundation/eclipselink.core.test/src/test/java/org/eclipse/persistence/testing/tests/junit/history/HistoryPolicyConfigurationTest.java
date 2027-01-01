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
//       - #3600: history policy configuration errors
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.testing.tests.junit.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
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
import org.eclipse.persistence.internal.databaseaccess.DatabasePlatform;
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
                },
                policy -> {
                    // fields named with the schema-qualified history table, with its name alone, and with a delimited name
                    policy.addHistoryTableName("EMP", "HIST.EMP_HIST");
                    policy.addHistoryTableName("EMP_X", "\"Emp X Hist\"");
                    policy.addStartFieldName("HIST.EMP_HIST.S1");
                    policy.addStartFieldName("\"Emp X Hist\".S2");
                    policy.addEndFieldName("EMP_HIST.E1");
                    policy.addEndFieldName("\"Emp X Hist\".E2");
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

    /**
     * The table of a JOINED subclass with no policy of its own gets the start and end fields named for its
     * history table (or its source table) in the parent policy, not the parent's first fields.
     */
    @Test
    public void testSubclassPeriodFieldsQualifiedByHistoryTable() {
        DatabaseSessionImpl session = joinedSession(policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addHistoryTableName("MGR", "MGR_HIST");
            policy.addStartFieldName("EMP_HIST.S1");
            policy.addStartFieldName("EMP_X_HIST.S2");
            policy.addStartFieldName("MGR_HIST.S3");
            policy.addEndFieldName("EMP_HIST.E1");
            policy.addEndFieldName("EMP_X_HIST.E2");
            policy.addEndFieldName("MGR_HIST.E3");
        }, false, new ArrayList<>());
        session.initializeDescriptors();
        assertPeriods(session.getDescriptor(Employee.class).getHistoryPolicy(), "EMP_HIST S1 E1", "EMP_X_HIST S2 E2");
        assertPeriods(session.getDescriptor(Manager.class).getHistoryPolicy(), "EMP_HIST S1 E1", "EMP_X_HIST S2 E2", "MGR_HIST S3 E3");
    }

    /** The same, with the subclass's fields named in other ways, and with fields not named with tables. */
    @Test
    public void testSubclassPeriodFieldsNamedInOtherWays() {
        String[][] configurations = {
                // history table, start field, end field, expected history table name
                {"MGR_HIST", "MGR.S3", "MGR.E3", "MGR_HIST"},
                {"HIST.MGR_HIST", "MGR_HIST.S3", "MGR_HIST.E3", "HIST.MGR_HIST"},
                {"HIST.MGR_HIST", "HIST.MGR_HIST.S3", "HIST.MGR_HIST.E3", "HIST.MGR_HIST"},
                {"\"Mgr Hist\"", "\"Mgr Hist\".S3", "\"Mgr Hist\".E3", "Mgr Hist"},
        };
        for (String[] configuration : configurations) {
            DatabaseSessionImpl session = joinedSession(policy -> {
                policy.addHistoryTableName("EMP", "EMP_HIST");
                policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
                policy.addHistoryTableName("MGR", configuration[0]);
                policy.addStartFieldName("EMP_HIST.S1");
                policy.addStartFieldName("EMP_X.S2");
                policy.addStartFieldName(configuration[1]);
                policy.addEndFieldName("EMP_HIST.E1");
                policy.addEndFieldName("EMP_X.E2");
                policy.addEndFieldName(configuration[2]);
            }, false, new ArrayList<>());
            session.initializeDescriptors();
            assertPeriods(session.getDescriptor(Manager.class).getHistoryPolicy(),
                    "EMP_HIST S1 E1", "EMP_X_HIST S2 E2", configuration[3] + " S3 E3");
        }
        DatabaseSessionImpl session = joinedSession(policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addHistoryTableName("MGR", "MGR_HIST");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("ROW_END");
        }, false, new ArrayList<>());
        session.initializeDescriptors();
        assertPeriods(session.getDescriptor(Manager.class).getHistoryPolicy(),
                "EMP_HIST ROW_START ROW_END", "EMP_X_HIST ROW_START ROW_END", "MGR_HIST ROW_START ROW_END");
    }

    /** Three levels of JOINED tables, each with its own history table and fields. */
    @Test
    public void testSubclassOfSubclassPeriodFields() {
        DatabaseSessionImpl session = joinedSession(policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addHistoryTableName("MGR", "MGR_HIST");
            policy.addHistoryTableName("DIR", "DIR_HIST");
            policy.addStartFieldName("EMP_HIST.S1");
            policy.addStartFieldName("EMP_X_HIST.S2");
            policy.addStartFieldName("MGR_HIST.S3");
            policy.addStartFieldName("DIR_HIST.S4");
            policy.addEndFieldName("EMP_HIST.E1");
            policy.addEndFieldName("EMP_X_HIST.E2");
            policy.addEndFieldName("MGR_HIST.E3");
            policy.addEndFieldName("DIR_HIST.E4");
        }, true, new ArrayList<>());
        session.initializeDescriptors();
        HistoryPolicy root = session.getDescriptor(Employee.class).getHistoryPolicy();
        assertPeriods(root, "EMP_HIST S1 E1", "EMP_X_HIST S2 E2");
        assertPeriods(session.getDescriptor(Manager.class).getHistoryPolicy(), "EMP_HIST S1 E1", "EMP_X_HIST S2 E2", "MGR_HIST S3 E3");
        assertPeriods(session.getDescriptor(Director.class).getHistoryPolicy(),
                "EMP_HIST S1 E1", "EMP_X_HIST S2 E2", "MGR_HIST S3 E3", "DIR_HIST S4 E4");
        assertPeriods(root, "EMP_HIST S1 E1", "EMP_X_HIST S2 E2");
    }

    /**
     * Fields named with tables but none for the subclass's history table, here because of a typing error:
     * reported, instead of silently using the parent's first fields.
     */
    @Test
    public void testSubclassTableWithoutItsField() {
        for (String start : new String[] {"MGR_HST.S3", null}) {
            DatabaseSessionImpl session = joinedSession(policy -> {
                policy.addHistoryTableName("EMP", "EMP_HIST");
                policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
                policy.addHistoryTableName("MGR", "MGR_HIST");
                policy.addStartFieldName("EMP_HIST.S1");
                policy.addStartFieldName("EMP_X_HIST.S2");
                if (start != null) {
                    policy.addStartFieldName(start);
                }
                policy.addEndFieldName("EMP_HIST.E1");
                policy.addEndFieldName("EMP_X_HIST.E2");
                policy.addEndFieldName("MGR_HIST.E3");
            }, false, new ArrayList<>());
            assertError(session, DescriptorException.HISTORY_POLICY_TABLE_FIELD_NOT_SET, "MGR_HIST");
        }
        DatabaseSessionImpl session = joinedSession(policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addHistoryTableName("MGR", "MGR_HIST");
            policy.addStartFieldName("EMP_HIST.S1");
            policy.addStartFieldName("EMP_X_HIST.S2");
            policy.addStartFieldName("MGR_HIST.S3");
            policy.addEndFieldName("EMP_HIST.E1");
            policy.addEndFieldName("EMP_X_HIST.E2");
        }, false, new ArrayList<>());
        assertError(session, DescriptorException.HISTORY_POLICY_TABLE_FIELD_NOT_SET, "end");
    }

    /** Names that differ only in case match when the platform ignores case in field comparisons. */
    @Test
    public void testFieldsNamedInOtherCase() {
        Consumer<HistoryPolicy> configuration = policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addHistoryTableName("MGR", "MGR_HIST");
            policy.addStartFieldName("emp_hist.S1");
            policy.addStartFieldName("Emp_X_Hist.S2");
            policy.addStartFieldName("mgr_hist.S3");
            policy.addEndFieldName("emp_hist.E1");
            policy.addEndFieldName("Emp_X_Hist.E2");
            policy.addEndFieldName("mgr_hist.E3");
        };
        assertError(joinedSession(configuration, false, new ArrayList<>()), DescriptorException.HISTORY_POLICY_TABLE_FIELD_NOT_SET, "EMP_HIST");
        boolean ignoreCase = DatabasePlatform.shouldIgnoreCaseOnFieldComparisons();
        DatabasePlatform.setShouldIgnoreCaseOnFieldComparisons(true);
        try {
            DatabaseSessionImpl session = joinedSession(configuration, false, new ArrayList<>());
            session.initializeDescriptors();
            assertPeriods(session.getDescriptor(Manager.class).getHistoryPolicy(), "EMP_HIST S1 E1", "EMP_X_HIST S2 E2", "MGR_HIST S3 E3");
        } finally {
            DatabasePlatform.setShouldIgnoreCaseOnFieldComparisons(ignoreCase);
        }
    }

    /**
     * A JOINED subclass with a policy of its own, its fields named with its history table or not named with a
     * table, under a root whose fields are named with theirs: the subclass keeps the root's periods and adds its own.
     */
    @Test
    public void testSubclassWithItsOwnPolicy() {
        String[][] configurations = {
                {"MGR_HIST.S3", "MGR_HIST.E3", "MGR_HIST S3 E3"},
                {"MGR.S3", "MGR.E3", "MGR_HIST S3 E3"},
                {"S3", "E3", "MGR_HIST S3 E3"}};
        for (String[] configuration : configurations) {
            DatabaseSessionImpl session = joinedSession(policy -> {
                policy.addHistoryTableName("EMP", "EMP_HIST");
                policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
                policy.addStartFieldName("EMP_HIST.S1");
                policy.addStartFieldName("EMP_X_HIST.S2");
                policy.addEndFieldName("EMP_HIST.E1");
                policy.addEndFieldName("EMP_X_HIST.E2");
            }, false, new ArrayList<>());
            HistoryPolicy managerPolicy = new HistoryPolicy();
            managerPolicy.addHistoryTableName("MGR", "MGR_HIST");
            managerPolicy.addStartFieldName(configuration[0]);
            managerPolicy.addEndFieldName(configuration[1]);
            session.getDescriptor(Manager.class).setHistoryPolicy(managerPolicy);
            session.initializeDescriptors();
            assertPeriods(session.getDescriptor(Employee.class).getHistoryPolicy(), "EMP_HIST S1 E1", "EMP_X_HIST S2 E2");
            assertPeriods(session.getDescriptor(Manager.class).getHistoryPolicy(), "EMP_HIST S1 E1", "EMP_X_HIST S2 E2", configuration[2]);
        }
    }

    /** Start fields named with their tables and one end field for all tables, and the other way around. */
    @Test
    public void testQualifiedAndUniversalFields() {
        DatabaseSessionImpl session = joinedSession(policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addHistoryTableName("MGR", "MGR_HIST");
            policy.addStartFieldName("EMP_HIST.S1");
            policy.addStartFieldName("EMP_X_HIST.S2");
            policy.addStartFieldName("MGR_HIST.S3");
            policy.addEndFieldName("ROW_END");
        }, true, new ArrayList<>());
        session.initializeDescriptors();
        assertPeriods(session.getDescriptor(Manager.class).getHistoryPolicy(),
                "EMP_HIST S1 ROW_END", "EMP_X_HIST S2 ROW_END", "MGR_HIST S3 ROW_END");
        // the director's table has no history table: a warning, and no history for it, as before
        assertPeriods(session.getDescriptor(Director.class).getHistoryPolicy(),
                "EMP_HIST S1 ROW_END", "EMP_X_HIST S2 ROW_END", "MGR_HIST S3 ROW_END");

        session = joinedSession(policy -> {
            policy.addHistoryTableName("EMP", "EMP_HIST");
            policy.addHistoryTableName("EMP_X", "EMP_X_HIST");
            policy.addHistoryTableName("MGR", "MGR_HIST");
            policy.addStartFieldName("ROW_START");
            policy.addEndFieldName("EMP_HIST.E1");
            policy.addEndFieldName("EMP_X_HIST.E2");
            policy.addEndFieldName("MGR_HIST.E3");
        }, false, new ArrayList<>());
        session.initializeDescriptors();
        assertPeriods(session.getDescriptor(Manager.class).getHistoryPolicy(),
                "EMP_HIST ROW_START E1", "EMP_X_HIST ROW_START E2", "MGR_HIST ROW_START E3");
    }

    /** The fields of a mapping policy may be named with its history table, with or without its schema. */
    @Test
    public void testMappingPolicyFieldsNamedWithHistoryTable() {
        String[][] configurations = {
                {"EMP_PROJ_HIST", "EMP_PROJ_HIST.S", "EMP_PROJ_HIST.E"},
                {"HIST.EMP_PROJ_HIST", "HIST.EMP_PROJ_HIST.S", "EMP_PROJ_HIST.E"}};
        for (String[] configuration : configurations) {
            DatabaseSessionImpl session = session(HistoryPolicyConfigurationTest::validPolicy, policy -> {
                policy.addHistoryTableName(configuration[0]);
                policy.addStartFieldName(configuration[1]);
                policy.addEndFieldName(configuration[2]);
            }, new ArrayList<>());
            session.initializeDescriptors();
            ManyToManyMapping projects = (ManyToManyMapping) session.getDescriptor(Employee.class).getMappingForAttributeName("projects");
            HistoryPolicy policy = projects.getHistoryPolicy();
            assertEquals(configuration[0], policy.getHistoricalTables().get(0).getQualifiedName());
            assertEquals("S", policy.getStartFields().get(0).getName());
            assertEquals("E", policy.getEndFields().get(0).getName());
            assertSame(policy.getHistoricalTables().get(0), policy.getStartFields().get(0).getTable());
            assertSame(policy.getHistoricalTables().get(0), policy.getEndFields().get(0).getTable());
        }
    }

    /** Each history table has the field named for it, and in the same position. */
    private static void assertPeriods(HistoryPolicy policy, String... expected) {
        List<String> actual = new ArrayList<>();
        for (int i = 0; i < policy.getHistoricalTables().size(); i++) {
            DatabaseTable table = policy.getHistoricalTables().get(i);
            assertSame(table, policy.getStartFields().get(i).getTable());
            assertSame(table, policy.getEndFields().get(i).getTable());
            actual.add(table.getQualifiedName() + " " + policy.getStartFields().get(i).getName() + " " + policy.getEndFields().get(i).getName());
        }
        assertEquals(List.of(expected), actual);
    }

    private static void assertError(DatabaseSessionImpl session, int errorCode, String inMessage) {
        try {
            session.initializeDescriptors();
            fail("no error " + errorCode);
        } catch (IntegrityException expected) {
            List<String> errors = new ArrayList<>();
            for (Object caught : expected.getIntegrityChecker().getCaughtExceptions()) {
                EclipseLinkException exception = (EclipseLinkException) caught;
                errors.add(exception.getErrorCode() + ": " + exception.getMessage());
                if (exception.getErrorCode() == errorCode && exception.getMessage().contains(inMessage)) {
                    return;
                }
            }
            fail("expected " + errorCode + " with " + inMessage + " but got " + errors);
        }
    }

    /** Employee (EMP, EMP_X), its JOINED subclass Manager (MGR) and, optionally, Manager's subclass Director (DIR). */
    private static DatabaseSessionImpl joinedSession(Consumer<HistoryPolicy> employeePolicy, boolean director, List<String> warnings) {
        DatabaseSessionImpl session = session(employeePolicy, null, warnings);
        RelationalDescriptor employee = (RelationalDescriptor) session.getDescriptor(Employee.class);
        employee.getInheritancePolicy().setClassIndicatorFieldName("EMP.TYPE");
        employee.getInheritancePolicy().addClassIndicator(Employee.class, "E");
        employee.getInheritancePolicy().addClassIndicator(Manager.class, "M");
        RelationalDescriptor manager = new RelationalDescriptor();
        manager.setJavaClass(Manager.class);
        manager.getInheritancePolicy().setParentClass(Employee.class);
        manager.addTableName("MGR");
        manager.addDirectMapping("level", "MGR.LVL");
        session.addDescriptor(manager);
        if (director) {
            employee.getInheritancePolicy().addClassIndicator(Director.class, "D");
            RelationalDescriptor directorDescriptor = new RelationalDescriptor();
            directorDescriptor.setJavaClass(Director.class);
            directorDescriptor.getInheritancePolicy().setParentClass(Manager.class);
            directorDescriptor.addTableName("DIR");
            directorDescriptor.addDirectMapping("budget", "DIR.BUDGET");
            session.addDescriptor(directorDescriptor);
        }
        return session;
    }

    public static class Employee {
        public Long id;
        public String name;
        public String note;
        public List<Project> projects = new ArrayList<>();
        public List<String> nicknames = new ArrayList<>();
    }

    public static class Manager extends Employee {
        public Integer level;
    }

    public static class Director extends Manager {
        public Integer budget;
    }

    public static class Project {
        public Long id;
    }
}
