/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 1998, 2022 IBM Corporation. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
//     03/03/2010 - 2.1 Michael O'Brien
//       - 302316: clear the object cache when testing stored procedure returns on SQLServer
//         to avoid false positives visible only when debugging in DatabaseCall.buildOutputRow()
//       - 260263: SQLServer 2005/2008 requires stored procedure creation select clause variable and column name matching
//     06/16/2010-2.2 Guy Pelletier
//       - 247078: eclipselink-orm.xml schema should allow lob and enumerated on version and id mappings
//     09/03/2010-2.2 Guy Pelletier
//       - 317286: DB column lenght not in sync between @Column and @JoinColumn
//     10/15/2010-2.2 Guy Pelletier
//       - 322008: Improve usability of additional criteria applied to queries at the session/EM
//     10/27/2010-2.2 Guy Pelletier
//       - 328114: @AttributeOverride does not work with nested embeddables having attributes of the same name
//     11/01/2010-2.2 Guy Pelletier
//       - 322916: getParameter on Query throws NPE
//     08/07/2016-2.7 Dalia Abo Sheasha
//       - 499335: Multiple embeddable fields can't reference same object
//     09/04/2018-3.0 Ravi Babu Tummuru
//       - 538183: SETTING QUERYHINTS.CURSOR ON A NAMEDQUERY THROWS QUERYEXCEPTION

package org.eclipse.persistence.testing.tests.jpa.advanced.additionalcriteria;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import junit.framework.Test;
import junit.framework.TestSuite;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.jpa.JpaEntityManager;
import org.eclipse.persistence.jpa.JpaQuery;
import org.eclipse.persistence.platform.database.DB2ZPlatform;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Bolt;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Eater;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Helper;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Hinge;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Inspection;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Latch;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Licence;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Lid;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Manual;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Nut;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Permit;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Rabbit;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.RabbitFoot;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Receipt;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Sandwich;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.School;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Student;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Pouch;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Ticket;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Toolbox;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Volume;
import org.eclipse.persistence.testing.models.jpa.advanced.additionalcriteria.Voucher;

import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;


/**
 * This test suite tests EclipseLink JPA annotations extensions.
 */
public class AdvancedJPAJunitTest extends JUnitTestCase {

    public AdvancedJPAJunitTest() {
        super();
    }

    public AdvancedJPAJunitTest(String name) {
        super(name);
        setPuName(getPersistenceUnitName());
    }

    @Override
    public String getPersistenceUnitName() {
        return "additional-criteria";
    }

    @Override
    public void setUp() {
        super.setUp();
        clearCache();
    }

    public static Test suite() {
        TestSuite suite = new TestSuite();
        suite.setName("AdvancedJPAJunitTest - additional-criteria");

        // These tests use JPA 2.0 entity manager API
        suite.addTest(new AdvancedJPAJunitTest("testAdditionalCriteriaModelPopulate"));
        suite.addTest(new AdvancedJPAJunitTest("testAdditionalCriteria"));
        suite.addTest(new AdvancedJPAJunitTest("testAdditionalCriteriaWithParameterFromEM1"));
        suite.addTest(new AdvancedJPAJunitTest("testAdditionalCriteriaWithParameterFromEM2"));
        suite.addTest(new AdvancedJPAJunitTest("testAdditionalCriteriaWithParameterFromEMF"));
        suite.addTest(new AdvancedJPAJunitTest("testComplexAdditionalCriteria"));
        suite.addTest(new AdvancedJPAJunitTest("testAdditionalCriteriaBetweenEntities"));
        suite.addTest(new AdvancedJPAJunitTest("testAdditionalCriteriaWithSubQuery"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoinFetch"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoinFetchQueryHint"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoin"));
        suite.addTest(new AdvancedJPAJunitTest("testInnerJoinInFromClause"));
        suite.addTest(new AdvancedJPAJunitTest("testMappedOuterJoinFetchOfCriteriaWithRelationship"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoinFetchWithRelationTable"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoinFetchOfMapWithEntityKey"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoinFetchOfCriteriaWithSubQuery"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoinFetchOfCriteriaOnSecondTable"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoinOfCriteriaWithLiterals"));
        suite.addTest(new AdvancedJPAJunitTest("testInnerJoinInFromClauseOfTwoTables"));
        suite.addTest(new AdvancedJPAJunitTest("testCriteriaToEntityWithLiterals"));
        suite.addTest(new AdvancedJPAJunitTest("testCriteriaWithConvertedParameter"));
        suite.addTest(new AdvancedJPAJunitTest("testCriteriaThatLeadToTheSameEntity"));
        suite.addTest(new AdvancedJPAJunitTest("testInnerJoinOfCriteriaWithSubquery"));
        suite.addTest(new AdvancedJPAJunitTest("testCriteriaWithSubqueryOnTheSameEntity"));
        suite.addTest(new AdvancedJPAJunitTest("testNestedOuterJoinWithOnClause"));
        suite.addTest(new AdvancedJPAJunitTest("testParameterInSubqueryOfCriteria"));
        suite.addTest(new AdvancedJPAJunitTest("testCriteriaWithSubqueryOfTenant"));
        suite.addTest(new AdvancedJPAJunitTest("testOuterJoinWithoutSubqueryInOnClause"));
        suite.addTest(new AdvancedJPAJunitTest("testCriteriaInAllClausesOfSubquery"));
        suite.addTest(new AdvancedJPAJunitTest("testCriteriaKeepPropertyValue"));

        return suite;
    }

    /**
     * Test user defined additional criteria with no parameters.
     */
    public void testAdditionalCriteriaModelPopulate() {
        EntityManager em = createEntityManager();
        beginTransaction(em);

        try {
            // Persist some schools
            School school1 = new School();
            school1.setName("Ottawa Junior High");
            school1.addStudent(new Student("OttawaJRStud1"));
            school1.addStudent(new Student("OttawaJRStud2"));
            school1.addStudent(new Student("OttawaJRStud3"));
            em.persist(school1);

            School school2 = new School();
            school2.setName("Ottawa Senior High");
            school2.addStudent(new Student("OttawaSRStud1"));
            school2.addStudent(new Student("OttawaSRStud2"));
            school2.addStudent(new Student("OttawaSRStud3"));
            school2.addStudent(new Student("OttawaSRStud4"));
            school2.addStudent(new Student("OttawaSRStud5"));
            em.persist(school2);

            School school3 = new School();
            school3.setName("Toronto Junior High");
            school3.addStudent(new Student("TorontoJRStud1"));
            school3.addStudent(new Student("TorontoJRStud2"));
            school3.addStudent(new Student("TorontoJRStud3"));
            school3.addStudent(new Student("TorontoJRStud4"));
            school3.addStudent(new Student("TorontoJRStud5"));
            school3.addStudent(new Student("TorontoJRStud6"));
            school3.addStudent(new Student("TorontoJRStud7"));
            em.persist(school3);

            School school4 = new School();
            school4.setName("Toronto Senior High");
            school4.addStudent(new Student("TorontoSRStud1"));
            school4.addStudent(new Student("TorontoSRStud2"));
            school4.addStudent(new Student("TorontoSRStud3"));
            school4.addStudent(new Student("TorontoSRStud4"));
            school4.addStudent(new Student("TorontoSRStud5"));
            school4.addStudent(new Student("TorontoSRStud6"));
            school4.addStudent(new Student("TorontoSRStud7"));
            school4.addStudent(new Student("TorontoSRStud8"));
            school4.addStudent(new Student("TorontoSRStud9"));
            school4.addStudent(new Student("TorontoSRStud10"));
            school4.addStudent(new Student("TorontoSRStud11"));
            em.persist(school4);

            School school5 = new School();
            school5.setName("Montreal Senior High");
            school5.addStudent(new Student("MontrealSRStud1"));
            school5.addStudent(new Student("MontrealSRStud2"));
            school5.addStudent(new Student("MontrealSRStud3"));
            school5.addStudent(new Student("MontrealSRStud4"));
            school5.addStudent(new Student("MontrealSRStud5"));
            em.persist(school5);

            Bolt bolt1 = new Bolt();
            Nut nut1 = new Nut();
            nut1.setColor("Grey");
            nut1.setSize(8);
            bolt1.setNut(nut1);
            em.persist(bolt1);

            Bolt bolt2 = new Bolt();
            Nut nut2 = new Nut();
            nut2.setColor("Black");
            nut2.setSize(8);
            bolt2.setNut(nut2);
            em.persist(bolt2);

            Bolt bolt3 = new Bolt();
            Nut nut3 = new Nut();
            nut3.setColor("Grey");
            nut3.setSize(6);
            bolt3.setNut(nut3);
            em.persist(bolt3);

            Bolt bolt4 = new Bolt();
            Nut nut4 = new Nut();
            nut4.setColor("Black");
            nut4.setSize(6);
            bolt4.setNut(nut4);
            em.persist(bolt4);

            Bolt bolt5 = new Bolt();
            Nut nut5 = new Nut();
            nut5.setColor("Grey");
            nut5.setSize(2);
            bolt5.setNut(nut5);
            em.persist(bolt5);

            Bolt bolt6 = new Bolt();
            Nut nut6 = new Nut();
            nut6.setColor("Grey");
            nut6.setSize(8);
            bolt6.setNut(nut6);
            em.persist(bolt6);

            commitTransaction(em);
        } catch (RuntimeException e) {
            if (isTransactionActive(em)){
                rollbackTransaction(em);
            }

            closeEntityManager(em);
            // Re-throw exception to ensure stacktrace appears in test result.
            throw e;
        }

        closeEntityManager(em);
    }

    /**
     * Test user defined additional criteria with no parameters. The additional
     * criteria on school filters for Ottawa named schools.
     */
    public void testAdditionalCriteria() {
        EntityManager em = createEntityManager();

        try {
            List<?> schools = em.createNamedQuery("findJPQLSchools").getResultList();
            assertEquals("Incorrect number of schools were returned [" + schools.size() + "], expected [2]", 2, schools.size());
        } catch (RuntimeException e) {
            if (isTransactionActive(em)){
                rollbackTransaction(em);
            }

            closeEntityManager(em);
            // Re-throw exception to ensure stacktrace appears in test result.
            throw e;
        }

        closeEntityManager(em);
    }

    /**
     * Test user defined additional criteria with parameter.
     */
    public void testAdditionalCriteriaWithParameterFromEM1() {
        EntityManager em = createEntityManager();

        try {
            beginTransaction(em);
            // This should override the EMF property of Montreal%
            em.setProperty("NAME", "Ottawa%");

            // Find the schools, because of our additional criteria on Student
            // and the property above, we should only return Ottawa students.

            List<?> students = em.createQuery("SELECT s from Student s").getResultList();
            assertEquals("Incorrect number of students were returned [" + students.size() + "], expected [8]", 8, students.size());
            commitTransaction(em);
        } catch (RuntimeException e) {
            if (isTransactionActive(em)){
                rollbackTransaction(em);
            }

            closeEntityManager(em);
            // Re-throw exception to ensure stacktrace appears in test result.
            throw e;
        }

        closeEntityManager(em);
    }

    /**
     * Test user defined additional criteria with parameter.
     */
    public void testAdditionalCriteriaWithParameterFromEM2() {
        EntityManager em = createEntityManager();

        try {
            beginTransaction(em);
            // This should override the EMF property of Montreal%
            em.setProperty("NAME", "Toronto%");

            // Find the schools, because of our additional criteria on Student
            // and the property above, we should only return Toronto students.
            // However, they should not have any schools loaded.

            List<?> students = em.createQuery("SELECT s from Student s").getResultList();
            assertEquals("Incorrect number of students were returned [" + students.size() + "], expected [18]", 18, students.size());
            commitTransaction(em);
        } catch (RuntimeException e) {
            if (isTransactionActive(em)){
                rollbackTransaction(em);
            }

            closeEntityManager(em);
            // Re-throw exception to ensure stacktrace appears in test result.
            throw e;
        }

        closeEntityManager(em);
    }

    /**
     * Test user defined additional criteria with parameters.
     */
    public void testAdditionalCriteriaWithParameterFromEMF() {
        EntityManager em = createEntityManager();

        try {
            // This should use the EMF NAME property of Montreal%
            List<?> students = em.createQuery("SELECT s from Student s").getResultList();
            assertEquals("Incorrect number of students were returned [" + students.size() + "], expected [5]", 5, students.size());
        } catch (RuntimeException e) {
            if (isTransactionActive(em)){
                rollbackTransaction(em);
            }

            closeEntityManager(em);
            // Re-throw exception to ensure stacktrace appears in test result.
            throw e;
        }

        closeEntityManager(em);
    }

    /**
     * Test user defined additional criteria with parameter.
     */
    public void testComplexAdditionalCriteria() {
        EntityManager em = createEntityManager();

        try {
            beginTransaction(em);
            em.setProperty("NUT_SIZE", 8);
            em.setProperty("NUT_COLOR", "Grey");

            List<?> bolts = em.createQuery("SELECT b from Bolt b").getResultList();
            assertEquals("Incorrect number of bolts were returned [" + bolts.size() + "], expected [2]", 2, bolts.size());
            commitTransaction(em);
        } catch (RuntimeException e) {
            if (isTransactionActive(em)){
                rollbackTransaction(em);
            }

            closeEntityManager(em);
            // Re-throw exception to ensure stacktrace appears in test result.
            throw e;
        }

        closeEntityManager(em);
    }

    /**
     * Test additional criteria when used on two entities that have a
     * relationship between the two.
     */
    public void testAdditionalCriteriaBetweenEntities() {
        EntityManager em = createEntityManager();

        try {
            beginTransaction(em);

            em.setProperty("SANDWICH_DESCRIPTION", "%hot%");
            em.setProperty("EATER_NAME", "%Glutton%");

            Sandwich sandwich = new Sandwich();
            sandwich.setName("The Inferno");
            sandwich.setDescription("A hot and spicy crazy concoction");
            em.persist(sandwich);

            Eater eater = new Eater();
            eater.setName("Glutton for spicy");
            eater.setSandwhich(sandwich);
            em.persist(eater);

            commitTransaction(em);
        } catch (RuntimeException e) {
            if (isTransactionActive(em)){
                rollbackTransaction(em);
            }

            // Re-throw exception to ensure stacktrace appears in test result.
            throw e;
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * Test additional criteria when using a sub query.
     */
    public void testAdditionalCriteriaWithSubQuery() {
        EntityManager em = createEntityManager();

        try {
            beginTransaction(em);

            Rabbit rabbit = new Rabbit();
            rabbit.setName("Bugs");
            em.persist(rabbit);

            Rabbit unmatchedRabbit = new Rabbit();
            unmatchedRabbit.setName("No matching foot");
            em.persist(unmatchedRabbit);

            RabbitFoot rabbitFoot = new RabbitFoot();
            rabbitFoot.setCaption("Caption of Bugs");
            rabbitFoot.setRabbitId(rabbit.getId());
            em.persist(rabbitFoot);

            commitTransaction(em);

            em.clear();
            clearCache();

            List<Rabbit> rabbits = em.createQuery("select this from Rabbit this", Rabbit.class).getResultList();
            Rabbit matchedRabbit = rabbits.stream().filter(result -> result.getId() == rabbit.getId()).findFirst().orElse(null);
            assertNotNull("The Rabbit with a matching foot must be selected", matchedRabbit);
            assertEquals("Bugs", matchedRabbit.getName());
            assertTrue("The Rabbit without a matching foot must be excluded",
                    rabbits.stream().noneMatch(result -> result.getId() == unmatchedRabbit.getId()));
        } catch (RuntimeException e) {
            if (isTransactionActive(em)){
                rollbackTransaction(em);
            }

            // Re-throw exception to ensure stacktrace appears in test result.
            throw e;
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * An outer fetch join must apply the additional criteria of the joined entity, and must keep
     * the source without matching targets. See issue 1563.
     */
    public void testOuterJoinFetch() {
        EntityManager em = createEntityManager();
        try {
            em.setProperty("NAME", "OttawaJR%");
            assertOttawaJuniorsOnly(em.createQuery("SELECT DISTINCT s FROM School s LEFT JOIN FETCH s.students", School.class).getResultList());
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The same as testOuterJoinFetch, with the query hint.
     */
    public void testOuterJoinFetchQueryHint() {
        EntityManager em = createEntityManager();
        try {
            em.setProperty("NAME", "OttawaJR%");
            assertOttawaJuniorsOnly(em.createQuery("SELECT s FROM School s", School.class)
                    .setHint(QueryHints.LEFT_FETCH, "s.students").getResultList());
        } finally {
            closeEntityManager(em);
        }
    }

    private void assertOttawaJuniorsOnly(List<School> schools) {
        assertEquals("Incorrect number of schools", 2, schools.size());
        for (School school : schools) {
            assertEquals("Incorrect number of students of " + school.getName(),
                    school.getName().equals("Ottawa Junior High") ? 3 : 0, school.getStudents().size());
        }
    }

    /**
     * An outer join without fetch, with and without an own ON clause.
     */
    public void testOuterJoin() {
        EntityManager em = createEntityManager();
        try {
            em.setProperty("NAME", "OttawaJR%");
            // Three students of the junior school, and a row without a student for the other school.
            List<Object[]> rows = em.createQuery("SELECT s.name, st.name FROM School s LEFT JOIN s.students st", Object[].class).getResultList();
            assertEquals("Incorrect number of rows", 4, rows.size());
            assertEquals("Incorrect number of rows without a student", 1, rows.stream().filter(row -> row[1] == null).count());

            rows = em.createQuery("SELECT s.name, st.name FROM School s LEFT JOIN s.students st ON st.name LIKE '%1'", Object[].class).getResultList();
            assertEquals("Incorrect number of rows with an ON clause", 2, rows.size());
            assertEquals("Incorrect number of rows without a student with an ON clause", 1, rows.stream().filter(row -> row[1] == null).count());
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * An inner join printed in the FROM clause must apply the additional criteria too.
     */
    public void testInnerJoinInFromClause() {
        EntityManager em = createEntityManager();
        try {
            em.setProperty("NAME", "OttawaJR%");
            for (String inWhereClause : new String[] {"true", "false"}) {
                List<String> names = em.createQuery("SELECT st.name FROM School s JOIN s.students st", String.class)
                        .setHint(QueryHints.INNER_JOIN_IN_WHERE_CLAUSE, inWhereClause).getResultList();
                assertEquals("Incorrect number of students, inner join in WHERE clause: " + inWhereClause, 3, names.size());
            }
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria of Bolt navigates to Nut.
     */
    public void testMappedOuterJoinFetchOfCriteriaWithRelationship() {
        Integer id = createToolbox();
        EntityManager em = createEntityManager();
        try {
            em.setProperty("NUT_SIZE", 8);
            em.setProperty("NUT_COLOR", "Grey");
            Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t WHERE t.id = :id");
            assertEquals("Incorrect number of bolts", 1, toolbox.bolts.size());
            assertEquals("Incorrect bolt", "Grey", toolbox.bolts.get(0).getNut().getColor());
        } finally {
            closeEntityManager(em);
        }

        clearCache();
        em = createEntityManager();
        try {
            em.setProperty("NUT_SIZE", 8);
            em.setProperty("NUT_COLOR", "Pink");
            assertTrue("No bolt must be read", findToolbox(em, id, "SELECT t FROM Toolbox t WHERE t.id = :id").bolts.isEmpty());
        } finally {
            closeEntityManager(em);
        }
    }

    public void testOuterJoinFetchWithRelationTable() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.users WHERE t.id = :id");
            assertEquals("Incorrect number of users", 1, toolbox.users.size());
            assertEquals("Incorrect user", "ToolStud1", toolbox.users.get(0).getName());
        } finally {
            closeEntityManager(em);
        }
    }

    public void testOuterJoinFetchOfMapWithEntityKey() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.borrowers WHERE t.id = :id");
            assertEquals("Incorrect number of borrowers", 1, toolbox.borrowers.size());
            Map.Entry<Nut, Student> borrower = toolbox.borrowers.entrySet().iterator().next();
            assertEquals("Incorrect key", "Grey", borrower.getKey().getColor());
            assertEquals("Incorrect borrower", "ToolStud1", borrower.getValue().getName());
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria of Rabbit has a subquery.
     */
    public void testOuterJoinFetchOfCriteriaWithSubQuery() {
        Integer id = createToolbox();
        String jpql = "SELECT t FROM Toolbox t LEFT JOIN FETCH t.mascot WHERE t.id = :id";
        EntityManager em = createToolboxReader();
        try {
            assertNull("A rabbit without a foot must not be read", findToolbox(em, id, jpql).mascot);

            beginTransaction(em);
            RabbitFoot foot = new RabbitFoot();
            foot.setCaption("Foot of the mascot");
            foot.setRabbitId((Integer) em.createNativeQuery("SELECT MASCOT_ID FROM JPA_AC_TOOLBOX WHERE ID = " + id, Integer.class).getSingleResult());
            em.persist(foot);
            commitTransaction(em);
        } finally {
            closeEntityManagerAndTransaction(em);
        }

        clearCache();
        em = createToolboxReader();
        try {
            Toolbox toolbox = findToolbox(em, id, jpql);
            assertNotNull("The rabbit with a foot must be read", toolbox.mascot);
            assertEquals("Roger", toolbox.mascot.getName());
            // The criteria are also applied if the rabbit is read in a subquery.
            assertEquals("The subquery must find the rabbit", 1,
                    em.createQuery("SELECT t.id FROM Toolbox t WHERE t.id = :id AND EXISTS (SELECT r FROM Rabbit r WHERE r = t.mascot)", Integer.class)
                            .setParameter("id", id).getResultList().size());
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria of Sandwich uses a field of the table of the subclass.
     */
    public void testOuterJoinFetchOfCriteriaOnSecondTable() {
        Integer id = createToolbox();
        String jpql = "SELECT t FROM Toolbox t LEFT JOIN FETCH t.lunch WHERE t.id = :id";
        EntityManager em = createToolboxReader();
        try {
            em.setProperty("SANDWICH_DESCRIPTION", "%hot%");
            assertNull("The cold sandwich must not be read", findToolbox(em, id, jpql).lunch);
        } finally {
            closeEntityManager(em);
        }

        clearCache();
        em = createToolboxReader();
        try {
            em.setProperty("SANDWICH_DESCRIPTION", "%cold%");
            Toolbox toolbox = findToolbox(em, id, jpql);
            assertNotNull("The cold sandwich must be read", toolbox.lunch);
            assertEquals("Tuna", toolbox.lunch.getName());
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria of Lid compare an enum and an attribute of an embeddable with a literal.
     */
    public void testOuterJoinOfCriteriaWithLiterals() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.lids WHERE t.id = :id");
            assertEquals("Incorrect number of lids", 1, toolbox.lids.size());
            assertEquals("Incorrect state", Lid.State.GOOD, toolbox.lids.get(0).state);
            assertEquals("Incorrect color", "Red", toolbox.lids.get(0).paint.color);
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * An inner join printed in the FROM clause must join the second table of Sandwich too.
     */
    public void testInnerJoinInFromClauseOfTwoTables() {
        Integer id = createToolbox();
        // The sandwiches of the other toolboxes must not add rows.
        createToolbox();
        EntityManager em = createToolboxReader();
        try {
            for (String description : new String[] {"%cold%", "%hot%"}) {
                em.setProperty("SANDWICH_DESCRIPTION", description);
                List<String> names = em.createQuery("SELECT l.name FROM Toolbox t JOIN t.lunch l WHERE t.id = :id", String.class)
                        .setParameter("id", id).setHint(QueryHints.INNER_JOIN_IN_WHERE_CLAUSE, "false").getResultList();
                assertEquals("Incorrect number of sandwiches: " + description, description.equals("%cold%") ? 1 : 0, names.size());
            }
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria of Hinge navigate to Lid, whose own criteria have literals.
     */
    public void testCriteriaToEntityWithLiterals() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            assertEquals("Incorrect number of hinges", 1, countInToolbox(em, id, "SELECT COUNT(h) FROM Hinge h, Toolbox t WHERE t.id = :id AND h MEMBER OF t.hinges"));
            assertEquals("Incorrect number of joined hinges", 1, countInToolbox(em, id, "SELECT COUNT(h) FROM Toolbox t JOIN t.hinges h WHERE t.id = :id"));
            assertEquals("Incorrect number of joined lids", 1, countInToolbox(em, id, "SELECT COUNT(l) FROM Toolbox t JOIN t.lids l WHERE t.id = :id"));
            Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.hinges WHERE t.id = :id");
            assertEquals("Incorrect number of fetched hinges", 1, toolbox.hinges.size());
            assertEquals("Incorrect color", "Red", toolbox.hinges.get(0).lid.paint.color);
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The parameter in the criteria of Latch is compared with an attribute with a converter.
     */
    public void testCriteriaWithConvertedParameter() {
        Integer id = createToolbox();
        // The value of the attribute, and the database value.
        for (Object locked : new Object[] {true, "Yes"}) {
            clearCache();
            EntityManager em = createToolboxReader();
            try {
                em.setProperty("LATCH_LOCKED", locked);
                assertEquals("Incorrect number of latches: " + locked, 1, countInToolbox(em, id, "SELECT COUNT(l) FROM Latch l, Toolbox t WHERE t.id = :id AND l MEMBER OF t.latches"));
                assertEquals("Incorrect number of joined latches: " + locked, 1, countInToolbox(em, id, "SELECT COUNT(l) FROM Toolbox t JOIN t.latches l WHERE t.id = :id"));
                Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.latches WHERE t.id = :id");
                assertEquals("Incorrect number of fetched latches: " + locked, 1, toolbox.latches.size());
                assertTrue("The locked latch must be read", toolbox.latches.get(0).locked);
            } finally {
                closeEntityManager(em);
            }
        }
    }

    /**
     * The criteria of Helper navigate to another Helper. They are applied to the helper that is read, not to the boss.
     */
    public void testCriteriaThatLeadToTheSameEntity() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            for (String innerJoinInWhereClause : new String[] {"true", "false"}) {
                assertEquals("Incorrect number of helpers", 2L, em.createQuery("SELECT COUNT(h) FROM Toolbox t JOIN t.helpers h WHERE t.id = :id", Long.class)
                        .setHint(QueryHints.INNER_JOIN_IN_WHERE_CLAUSE, innerJoinInWhereClause)
                        .setParameter("id", id).getSingleResult().longValue());
            }
            Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.helpers WHERE t.id = :id");
            assertEquals("Incorrect number of fetched helpers", 2, toolbox.helpers.size());
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria of Pouch are a subquery on its contents.
     */
    public void testInnerJoinOfCriteriaWithSubquery() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            for (String innerJoinInWhereClause : new String[] {"true", "false"}) {
                for (String pouch : new String[] {"emptyPouch", "fullPouch"}) {
                    assertEquals("Incorrect result for " + pouch, pouch.equals("emptyPouch") ? 1L : 0L,
                            em.createQuery("SELECT COUNT(p) FROM Toolbox t JOIN t." + pouch + " p WHERE t.id = :id", Long.class)
                                    .setHint(QueryHints.INNER_JOIN_IN_WHERE_CLAUSE, innerJoinInWhereClause)
                                    .setParameter("id", id).getSingleResult().longValue());
                }
            }
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria of Manual have a subquery on Manual, in which they are not applied again.
     */
    public void testCriteriaWithSubqueryOnTheSameEntity() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            assertEquals("Incorrect number of manuals", 1, countInToolbox(em, id, "SELECT COUNT(m) FROM Manual m, Toolbox t WHERE t.id = :id AND m MEMBER OF t.manuals"));
            assertEquals("Incorrect number of joined manuals", 1, countInToolbox(em, id, "SELECT COUNT(m) FROM Toolbox t JOIN t.manuals m WHERE t.id = :id"));
            assertEquals("Incorrect number of outer joined manuals", 1, countInToolbox(em, id, "SELECT COUNT(m) FROM Toolbox t LEFT JOIN t.manuals m WHERE t.id = :id"));
            Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.manuals WHERE t.id = :id");
            assertEquals("Incorrect number of fetched manuals", 1, toolbox.manuals.size());
            assertEquals("Incorrect edition", 2, toolbox.manuals.get(0).edition);
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria of Bolt navigate to the nut. They must not turn the outer join of the query to the nut into an inner one.
     */
    public void testNestedOuterJoinWithOnClause() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            for (String on : new String[] {"", " ON n.color = 'Grey'", " ON n.color = 'Pink'"}) {
                for (String from : new String[] {"Toolbox t LEFT JOIN t.bolts b", "Toolbox t JOIN t.bolts b", "Toolbox t, Bolt b"}) {
                    String jpql = "SELECT t.id, b.id, n.id FROM " + from + " LEFT JOIN b.nut n" + on + " WHERE t.id = :id AND b MEMBER OF t.bolts";
                    List<Object[]> rows = em.createQuery(jpql, Object[].class).setParameter("id", id).getResultList();
                    assertEquals("Incorrect number of rows: " + jpql, 1, rows.size());
                    assertNotNull("The bolt is missing: " + jpql, rows.get(0)[1]);
                    assertEquals("Incorrect nut: " + jpql, on.contains("Pink"), rows.get(0)[2] == null);
                }
            }
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The value of the parameter comes from the entity manager.
     */
    public void testParameterInSubqueryOfCriteria() {
        Integer id = createToolbox();
        for (String color : new String[] {"Grey", "Pink", "Black"}) {
            // The collection fetched for the previous color would be used again.
            clearCache();
            EntityManager em = createToolboxReader();
            try {
                em.setProperty("NUT_COLOR", color);
                int expected = color.equals("Pink") ? 0 : 1;
                for (String target : new String[] {"permits", "licences"}) {
                    for (String join : new String[] {"JOIN", "LEFT JOIN"}) {
                        assertEquals("Incorrect result of " + join + " to " + target + " for " + color, expected,
                                countInToolbox(em, id, "SELECT COUNT(x) FROM Toolbox t " + join + " t." + target + " x WHERE t.id = :id"));
                    }
                }
                Toolbox toolbox = findToolbox(em, id, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.permits WHERE t.id = :id");
                assertEquals("Incorrect number of fetched permits for " + color, expected, toolbox.permits.size());
            } finally {
                closeEntityManager(em);
            }
        }
    }

    /**
     * The volumes of another tenant are neither joined nor used by the subquery of the criteria.
     */
    public void testCriteriaWithSubqueryOfTenant() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            for (String join : new String[] {"JOIN", "LEFT JOIN"}) {
                List<Integer> editions = em.createQuery("SELECT v.edition FROM Toolbox t " + join + " t.volumes v WHERE t.id = :id", Integer.class)
                        .setParameter("id", id).getResultList();
                assertEquals("Incorrect result of " + join, List.of(2), editions);
            }
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The criteria refer to the target and to parameters in lists, in the ON clause and in the HAVING clause.
     */
    public void testCriteriaInAllClausesOfSubquery() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            for (String color : new String[] {"Grey", "Pink", "Black"}) {
                em.setProperty("NUT_COLOR", color);
                for (String target : new String[] {"tickets", "receipts", "vouchers"}) {
                    // The spare nut is grey.
                    int expected = color.equals("Grey") || (color.equals("Black") && !target.equals("vouchers")) ? 1 : 0;
                    for (String join : new String[] {"JOIN", "LEFT JOIN"}) {
                        assertEquals("Incorrect result of " + join + " to " + target + " for " + color, expected,
                                countInToolbox(em, id, "SELECT COUNT(x) FROM Toolbox t " + join + " t." + target + " x WHERE t.id = :id"));
                    }
                }
            }
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * The converter changes the value that it is given, which must not be the one of the application.
     */
    public void testCriteriaKeepPropertyValue() {
        Integer id = createToolbox();
        EntityManager em = createToolboxReader();
        try {
            Date day = new Date(1234567L);
            em.setProperty("INSPECTION_DAY", day);
            assertEquals("Incorrect number of inspections", 1, countInToolbox(em, id, "SELECT COUNT(i) FROM Toolbox t LEFT JOIN t.inspections i WHERE t.id = :id"));
            assertEquals("The value of the property was changed", 1234567L, day.getTime());
        } finally {
            closeEntityManager(em);
        }
    }

    /**
     * Db2 for z/OS does not allow a subquery in the ON clause. The SQL is only prepared, not executed.
     */
    public void testOuterJoinWithoutSubqueryInOnClause() {
        if (isOnServer()) {
            return;
        }
        Map<String, Object> properties = new HashMap<>(getPersistenceProperties());
        properties.put(PersistenceUnitProperties.TARGET_DATABASE, DB2ZPlatform.class.getName());
        properties.put(PersistenceUnitProperties.SESSION_NAME, "additional-criteria-db2z");
        properties.put(PersistenceUnitProperties.SCHEMA_GENERATION_DATABASE_ACTION, PersistenceUnitProperties.SCHEMA_GENERATION_NONE_ACTION);
        try (EntityManagerFactory factory = Persistence.createEntityManagerFactory(getPersistenceUnitName(), properties);
             EntityManager em = factory.createEntityManager()) {
            em.setProperty("NAME", "ToolStud1");
            em.setProperty("NUT_SIZE", 8);
            em.setProperty("NUT_COLOR", "Grey");
            for (String target : new String[] {"bolts", "users", "mascot", "emptyPouch", "manuals", "permits", "licences", "volumes", "vouchers", "receipts"}) {
                String sql = prepareSQL(em, "SELECT t.id, x.id FROM Toolbox t LEFT JOIN t." + target + " x");
                assertTrue(sql, sql.contains("LEFT OUTER JOIN"));
                assertFalse(sql, hasSubqueryInOnClause(sql));
                // This would not include hidden columns.
                assertFalse(sql, sql.contains("*"));
            }
            // The column for the order of the list is not mapped by the target.
            String sql = prepareSQL(em, "SELECT t FROM Toolbox t LEFT JOIN FETCH t.receipts");
            String derivedTable = sql.substring(sql.indexOf("(SELECT"), sql.indexOf(" FROM JPA_AC_RECEIPT"));
            assertTrue(sql, derivedTable.contains("RECEIPT_ORDER"));
        }
    }

    private static String prepareSQL(EntityManager em, String jpql) {
        DatabaseQuery query = em.createQuery(jpql).unwrap(JpaQuery.class).getDatabaseQuery();
        query.prepareCall(em.unwrap(JpaEntityManager.class).getActiveSession(), new DatabaseRecord());
        return query.getSQLString();
    }

    /**
     * Return if one of the ON clauses, which all have brackets, contains a SELECT.
     */
    private static boolean hasSubqueryInOnClause(String sql) {
        for (int on = sql.indexOf(" ON ("); on >= 0; on = sql.indexOf(" ON (", on + 1)) {
            int depth = 0;
            int end = on + 4;
            do {
                depth += sql.charAt(end) == '(' ? 1 : sql.charAt(end) == ')' ? -1 : 0;
                end++;
            } while (depth > 0);
            if (sql.substring(on, end).contains("SELECT")) {
                return true;
            }
        }
        return false;
    }

    private int countInToolbox(EntityManager em, Integer id, String jpql) {
        return em.createQuery(jpql, Long.class).setParameter("id", id).getSingleResult().intValue();
    }

    private EntityManager createToolboxReader() {
        EntityManager em = createEntityManager();
        em.setProperty("NAME", "ToolStud1");
        em.setProperty("NUT_SIZE", 8);
        em.setProperty("NUT_COLOR", "Grey");
        return em;
    }

    private Toolbox findToolbox(EntityManager em, Integer id, String jpql) {
        List<Toolbox> toolboxes = em.createQuery(jpql, Toolbox.class).setParameter("id", id).getResultList();
        assertEquals("The outer join must keep the toolbox", 1, toolboxes.size());
        return toolboxes.get(0);
    }

    /**
     * Persist a toolbox with a grey and a black bolt, two users, two borrowers, a rabbit without
     * a foot, a cold sandwich, three lids with a hinge each, two latches,
     * four helpers, an empty pouch and a full one,
     * two editions of a manual, a permit, a licence, a ticket, a voucher and a receipt for each nut,
     * three editions of a volume, the last one of another tenant, and two inspections.
     */
    private Integer createToolbox() {
        EntityManager em = createEntityManager();
        try {
            beginTransaction(em);
            Toolbox toolbox = new Toolbox();
            for (String color : new String[] {"Grey", "Black"}) {
                Nut nut = new Nut();
                nut.setColor(color);
                nut.setSize(8);
                Bolt bolt = new Bolt();
                bolt.setNut(nut);
                em.persist(bolt);
                toolbox.bolts.add(bolt);
                Student student = new Student(color.equals("Grey") ? "ToolStud1" : "ToolStud2");
                em.persist(student);
                toolbox.users.add(student);
                toolbox.borrowers.put(nut, student);
            }
            toolbox.mascot = new Rabbit();
            toolbox.mascot.setName("Roger");
            em.persist(toolbox.mascot);
            toolbox.lunch = new Sandwich();
            toolbox.lunch.setName("Tuna");
            toolbox.lunch.setDescription("A cold one");
            em.persist(toolbox.lunch);
            toolbox.lids.add(new Lid(Lid.State.GOOD, "Red"));
            toolbox.lids.add(new Lid(Lid.State.GOOD, "Blue"));
            toolbox.lids.add(new Lid(Lid.State.BROKEN, "Red"));
            toolbox.lids.forEach(em::persist);
            for (Lid lid : toolbox.lids) {
                Hinge hinge = new Hinge();
                hinge.lid = lid;
                em.persist(hinge);
                toolbox.hinges.add(hinge);
            }
            for (boolean locked : new boolean[] {true, false}) {
                Latch latch = new Latch(locked);
                em.persist(latch);
                toolbox.latches.add(latch);
            }
            // The boss of the last helper is not active, and the first one has no boss.
            Helper boss = null;
            for (boolean active : new boolean[] {true, true, false, true}) {
                boss = new Helper(active, boss);
                em.persist(boss);
                toolbox.helpers.add(boss);
            }
            toolbox.emptyPouch = new Pouch();
            em.persist(toolbox.emptyPouch);
            toolbox.fullPouch = new Pouch();
            toolbox.fullPouch.contents.add(toolbox.bolts.get(0).getNut());
            em.persist(toolbox.fullPouch);
            // The title must be unique, the criteria compare all manuals with the same title.
            String title = UUID.randomUUID().toString();
            for (int edition = 1; edition <= 2; edition++) {
                Manual manual = new Manual(title, edition);
                em.persist(manual);
                toolbox.manuals.add(manual);
            }
            // Some databases generate the id of the nut when it is inserted, and Receipt needs it.
            em.flush();
            for (Bolt bolt : toolbox.bolts) {
                Permit permit = new Permit(bolt.getNut());
                em.persist(permit);
                toolbox.permits.add(permit);
                Licence licence = new Licence(permit);
                em.persist(licence);
                toolbox.licences.add(licence);
                Ticket ticket = new Ticket(bolt.getNut().getColor());
                em.persist(ticket);
                toolbox.tickets.add(ticket);
                Voucher voucher = new Voucher(bolt.getNut());
                em.persist(voucher);
                toolbox.vouchers.add(voucher);
                Receipt receipt = new Receipt(bolt.getNut().getId());
                em.persist(receipt);
                toolbox.receipts.add(receipt);
            }
            toolbox.spareNut = toolbox.bolts.get(0).getNut();
            // The first and the second day of 1970.
            for (long time : new long[] {0L, 24L * 60 * 60 * 1000}) {
                Inspection inspection = new Inspection(new Date(time));
                em.persist(inspection);
                toolbox.inspections.add(inspection);
            }
            for (int edition = 1; edition <= 3; edition++) {
                Volume volume = new Volume(title, edition);
                em.persist(volume);
                toolbox.volumes.add(volume);
            }
            em.persist(toolbox);
            em.flush();
            em.createNativeQuery("UPDATE JPA_AC_VOLUME SET OWNER_TAG = 'B' WHERE ID = " + toolbox.volumes.get(2).id).executeUpdate();
            commitTransaction(em);
            return toolbox.id;
        } finally {
            closeEntityManagerAndTransaction(em);
            clearCache();
        }
    }
}
