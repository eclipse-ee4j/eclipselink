/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2024 Oracle and/or its affiliates. All rights reserved.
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
//      07/17/2024-5.0 Tomas Kraus

package org.eclipse.persistence.testing.tests.junit;

import org.eclipse.persistence.config.ParserValidationType;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.internal.jpa.jpql.HermesParser;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.JPAQueryBuilder;
import org.eclipse.persistence.sessions.Project;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SessionTest {

    // AbstractSession test. Using DatabaseSessionImpl which does not override tested code.
    // Verify that default JPAQueryBuilder returned by session Project instance is HermesParser
    @Test
    public void testDefaultProjectQueryBuilder() {
        AbstractSession session = new DatabaseSessionImpl();
        // Session parent may affect returned JPAQueryBuilder so make sure no one exists
        assertNull(session.getParent());
        // Set Project used to initialize JPAQueryBuilder instance
        session.setProject(new Project());
        JPAQueryBuilder builder = session.getQueryBuilder();
        assertTrue(HermesParser.class.isAssignableFrom(builder.getClass()),
                   "builder is not an instance of HermesParser class");
    }

    // AbstractSession test. Using DatabaseSessionImpl which does not override tested code.
    // Verify that JPAQueryBuilder returned by session Project instance matches CustomQueryBuilder
    // after CustomQueryBuilder::new is set as JPAQueryBuilder instance factory
    @Test
    public void testCustomProjectQueryBuilder() {

        class CustomQueryBuilder implements JPAQueryBuilder {
            @Override
            public void setValidationLevel(String level) {
                throw new UnsupportedOperationException();
            }
            @Override
            public DatabaseQuery buildQuery(CharSequence jpqlQuery, AbstractSession session) {
                throw new UnsupportedOperationException();
            }
            @Override
            public Expression buildSelectionCriteria(String entityName, String selectionCriteria, AbstractSession session) {
                throw new UnsupportedOperationException();
            }
            @Override
            public void populateQuery(CharSequence jpqlQuery, DatabaseQuery query, AbstractSession session) {
                throw new UnsupportedOperationException();
            }
        }

        Project project = new Project();
        project.setQueryBuilderSupplier(CustomQueryBuilder::new);
        AbstractSession session = new DatabaseSessionImpl();
        // Session parent may affect returned JPAQueryBuilder so make sure no one exists
        assertNull(session.getParent());
        // Set Project used to initialize JPAQueryBuilder instance
        session.setProject(project);
        JPAQueryBuilder builder = session.getQueryBuilder();
        assertTrue(CustomQueryBuilder.class.isAssignableFrom(builder.getClass()),
                "builder is not an instance of CustomQueryBuilder class");
    }

    // Verify that the parser named in the session properties is used, and not the one of the Project
    @Test
    public void testParserOfSessionProperties() {
        AbstractSession session = new DatabaseSessionImpl();
        session.setProject(new Project());
        session.setProperty(PersistenceUnitProperties.JPQL_PARSER, RecordingQueryBuilder.class.getName());
        session.setProperty(PersistenceUnitProperties.JPQL_VALIDATION, ParserValidationType.JPA32);
        RecordingQueryBuilder builder = (RecordingQueryBuilder) session.getQueryBuilder();
        assertEquals(ParserValidationType.JPA32, builder.level);
    }

    // Verify that the validation level of the session properties is set to the parser of the Project
    @Test
    public void testValidationLevelOfSessionProperties() {
        Project project = new Project();
        project.setQueryBuilderSupplier(RecordingQueryBuilder::new);
        AbstractSession session = new DatabaseSessionImpl();
        session.setProject(project);
        session.setProperty(PersistenceUnitProperties.JPQL_VALIDATION, ParserValidationType.None);
        RecordingQueryBuilder builder = (RecordingQueryBuilder) session.getQueryBuilder();
        assertEquals(ParserValidationType.None, builder.level);
    }

    @Test
    public void testUnknownParserOfSessionProperties() {
        AbstractSession session = new DatabaseSessionImpl();
        session.setProject(new Project());
        session.setProperty(PersistenceUnitProperties.JPQL_PARSER, "no.such.Parser");
        assertThrows(IllegalStateException.class, session::getQueryBuilder);
    }

    public static class RecordingQueryBuilder implements JPAQueryBuilder {
        private String level;

        @Override
        public void setValidationLevel(String level) {
            this.level = level;
        }
        @Override
        public DatabaseQuery buildQuery(CharSequence jpqlQuery, AbstractSession session) {
            throw new UnsupportedOperationException();
        }
        @Override
        public Expression buildSelectionCriteria(String entityName, String selectionCriteria, AbstractSession session) {
            throw new UnsupportedOperationException();
        }
        @Override
        public void populateQuery(CharSequence jpqlQuery, DatabaseQuery query, AbstractSession session) {
            throw new UnsupportedOperationException();
        }
    }
}
