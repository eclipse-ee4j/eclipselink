/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.jpa.test.jpql;

import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

import org.eclipse.persistence.config.ParserValidationType;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.QueryException;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.internal.jpa.jpql.HermesParser;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.jpa.test.jpql.model.SimpleEntity;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.JPAQueryBuilder;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Tests that the properties eclipselink.jpql.validation and eclipselink.jpql.parser of a persistence unit take effect.
 */
@RunWith(EmfRunner.class)
public class TestJPQLValidationLevel {

    private static final String STANDARD = "SELECT UPPER(s.KeyString) FROM SimpleEntity s";
    private static final String EXTENSION = "SELECT FUNC('UPPER', s.KeyString) FROM SimpleEntity s";
    private static final String WRONG_ATTRIBUTE = "SELECT s FROM SimpleEntity s WHERE s.noSuchAttribute = 1";

    @Emf(name = "jpql-level-default", createTables = DDLGen.DROP_CREATE, classes = {SimpleEntity.class})
    private EntityManagerFactory defaultEmf;

    @Emf(name = "jpql-level-jpa32", createTables = DDLGen.NONE, classes = {SimpleEntity.class},
            properties = {@Property(name = "eclipselink.jpql.validation", value = "JPA 3.2")})
    private EntityManagerFactory jpaEmf;

    @Emf(name = "jpql-level-jpa40-lower-case", createTables = DDLGen.NONE, classes = {SimpleEntity.class},
            properties = {@Property(name = "eclipselink.jpql.validation", value = "jpa 4.0")})
    private EntityManagerFactory lowerCaseEmf;

    @Emf(name = "jpql-level-none", createTables = DDLGen.NONE, classes = {SimpleEntity.class},
            properties = {@Property(name = "eclipselink.jpql.validation", value = "none")})
    private EntityManagerFactory unvalidatedEmf;

    @Emf(name = "jpql-own-parser", createTables = DDLGen.NONE, classes = {SimpleEntity.class},
            properties = {@Property(name = "eclipselink.jpql.validation", value = "JPA 3.2"),
                    @Property(name = "eclipselink.jpql.parser",
                            value = "org.eclipse.persistence.jpa.test.jpql.TestJPQLValidationLevel$OwnParser")})
    private EntityManagerFactory ownParserEmf;

    @Test
    public void extensionsAreAllowedByDefault() {
        assertValid(defaultEmf, STANDARD);
        assertValid(defaultEmf, EXTENSION);
    }

    @Test
    public void extensionsAreRejectedWithJPAVersion() {
        assertValid(jpaEmf, STANDARD);
        assertInvalid(jpaEmf, EXTENSION);
    }

    @Test
    public void valuesAreNotCaseSensitive() {
        assertValid(lowerCaseEmf, STANDARD);
        assertInvalid(lowerCaseEmf, EXTENSION);
    }

    @Test
    public void noneTurnsTheValidationOff() {
        // The validation reports an unknown attribute, without it the query fails only when it is prepared
        assertTrue(assertInvalid(defaultEmf, WRONG_ATTRIBUTE).contains("state field path 's.noSuchAttribute'"));
        assertValid(unvalidatedEmf, STANDARD);
        try (EntityManager em = unvalidatedEmf.createEntityManager()) {
            assertThrows(QueryException.class, () -> em.createQuery(WRONG_ATTRIBUTE));
        }
    }

    @Test
    public void standardQueriesAreAllowedWithJPAVersion() {
        assertValid(jpaEmf, "SELECT EXTRACT(YEAR FROM LOCAL DATE) FROM SimpleEntity s");
        assertValid(jpaEmf, "SELECT LEFT(s.KeyString, 2) FROM SimpleEntity s");
        assertValid(jpaEmf, "SELECT CAST(s.itemInteger1 AS STRING) FROM SimpleEntity s");
        assertValid(jpaEmf, "SELECT s FROM SimpleEntity s UNION SELECT s2 FROM SimpleEntity s2");
        assertValid(jpaEmf, "SELECT s FROM SimpleEntity s JOIN SimpleEntity s2 ON s.itemInteger1 = s2.itemInteger1");
    }

    @Test
    public void localDateCanBeSelected() {
        assertValid(defaultEmf, "SELECT LOCAL DATE FROM SimpleEntity s");
        assertValid(jpaEmf, "SELECT LOCAL DATE FROM SimpleEntity s");
    }

    @Test
    public void ownParserIsUsed() {
        assertValid(ownParserEmf, STANDARD);
        JPAQueryBuilder builder = ownParserEmf.unwrap(AbstractSession.class).getQueryBuilder();
        assertEquals(OwnParser.class, builder.getClass());
        assertEquals(ParserValidationType.JPA32, ((OwnParser) builder).level);
    }

    @Test
    public void propertyNamesMatch() {
        Map<String, Object> properties = ownParserEmf.getProperties();
        assertEquals("JPA 3.2", properties.get(PersistenceUnitProperties.JPQL_VALIDATION));
        assertEquals(OwnParser.class.getName(), properties.get(PersistenceUnitProperties.JPQL_PARSER));
    }

    private static void assertValid(EntityManagerFactory emf, String query) {
        try (EntityManager em = emf.createEntityManager()) {
            assertNotNull(em.createQuery(query));
        }
    }

    private static String assertInvalid(EntityManagerFactory emf, String query) {
        try (EntityManager em = emf.createEntityManager()) {
            return assertThrows(IllegalArgumentException.class, () -> em.createQuery(query)).getMessage();
        }
    }

    /** Passes everything on to the parser of EclipseLink. */
    public static class OwnParser implements JPAQueryBuilder {

        private final HermesParser parser = new HermesParser();
        private String level;

        @Override
        public void setValidationLevel(String level) {
            this.level = level;
            parser.setValidationLevel(level);
        }

        @Override
        public DatabaseQuery buildQuery(CharSequence jpqlQuery, AbstractSession session) {
            return parser.buildQuery(jpqlQuery, session);
        }

        @Override
        public Expression buildSelectionCriteria(String entityName, String selectionCriteria, AbstractSession session) {
            return parser.buildSelectionCriteria(entityName, selectionCriteria, session);
        }

        @Override
        public void populateQuery(CharSequence jpqlQuery, DatabaseQuery query, AbstractSession session) {
            parser.populateQuery(jpqlQuery, query, session);
        }
    }
}
