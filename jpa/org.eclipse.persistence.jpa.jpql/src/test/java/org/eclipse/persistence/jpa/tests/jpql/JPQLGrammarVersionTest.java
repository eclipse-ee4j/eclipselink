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

package org.eclipse.persistence.jpa.tests.jpql;

import java.util.ArrayList;
import java.util.Collection;

import org.eclipse.persistence.jpa.jpql.EclipseLinkGrammarValidator;
import org.eclipse.persistence.jpa.jpql.EclipseLinkVersion;
import org.eclipse.persistence.jpa.jpql.JPAVersion;
import org.eclipse.persistence.jpa.jpql.JPQLQueryProblem;
import org.eclipse.persistence.jpa.jpql.parser.DefaultEclipseLinkJPQLGrammar;
import org.eclipse.persistence.jpa.jpql.parser.DefaultJPQLGrammar;
import org.eclipse.persistence.jpa.jpql.parser.EclipseLinkJPQLGrammar4_0;
import org.eclipse.persistence.jpa.jpql.parser.EclipseLinkJPQLGrammar5_0;
import org.eclipse.persistence.jpa.jpql.parser.EclipseLinkJPQLGrammar6_0;
import org.eclipse.persistence.jpa.jpql.parser.JPQLExpression;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar3_0;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar3_1;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar3_2;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar4_0;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Tests the versions of the grammars, and what the grammars of the current versions allow.
 */
public class JPQLGrammarVersionTest {

    private static final JPQLGrammar[] STANDARD = {
        JPQLGrammar3_1.instance(), JPQLGrammar3_2.instance(), JPQLGrammar4_0.instance()
    };

    private static final JPQLGrammar[] WITH_EXTENSIONS = {
        EclipseLinkJPQLGrammar4_0.instance(), EclipseLinkJPQLGrammar5_0.instance(), EclipseLinkJPQLGrammar6_0.instance()
    };

    @Test
    public void defaultGrammarsAreTheLatest() {
        assertSame(JPQLGrammar4_0.instance(), DefaultJPQLGrammar.instance());
        assertSame(EclipseLinkJPQLGrammar6_0.instance(), DefaultEclipseLinkJPQLGrammar.instance());
        assertEquals(JPAVersion.VERSION_4_0, EclipseLinkJPQLGrammar6_0.instance().getJPAVersion());
        assertEquals("6.0", EclipseLinkJPQLGrammar6_0.instance().getProviderVersion());
    }

    @Test
    public void everyVersionIsFoundByItsValue() {
        for (JPAVersion version : JPAVersion.values()) {
            if (version != JPAVersion.DEFAULT_VERSION) {
                assertSame(version, JPAVersion.value(version.getVersion()));
            }
        }
        for (EclipseLinkVersion version : EclipseLinkVersion.values()) {
            if (version != EclipseLinkVersion.DEFAULT_VERSION) {
                assertSame(version, EclipseLinkVersion.value(version.getVersion()));
            }
        }
        assertSame(EclipseLinkVersion.VERSION_6_0, EclipseLinkVersion.DEFAULT_VERSION.toCurrentVersion());
    }

    @Test
    public void extensionsNeedAnEclipseLinkGrammar() {
        String[] queries = {
            "SELECT FUNC('UPPER', e.name) FROM Employee e",
            "SELECT SQL('1') FROM Employee e",
            "SELECT e FROM Employee e WHERE OPERATOR('Equal', e.id, 1) = 1",
            "SELECT e FROM Employee e WHERE e.name REGEXP 'a'"
        };
        for (String query : queries) {
            for (JPQLGrammar grammar : STANDARD) {
                assertFalse(grammar + ": " + query, validate(query, grammar).isEmpty());
            }
            for (JPQLGrammar grammar : WITH_EXTENSIONS) {
                assertTrue(grammar + ": " + query, validate(query, grammar).isEmpty());
            }
        }
    }

    @Test
    public void additionsOfJPA32AreValidSinceJPA32() {
        String[] queries = {
            "SELECT CAST(e.id AS STRING) FROM Employee e",
            "SELECT e FROM Employee e WHERE CAST(e.name AS INTEGER) = 1",
            "SELECT e FROM Employee e UNION SELECT m FROM Manager m",
            "SELECT LEFT(e.name, 2) FROM Employee e",
            "SELECT LEFT(e.name, e.size + 1) FROM Employee e",
            "SELECT LEFT(LEFT(e.name, 5), 2) FROM Employee e",
            "SELECT e FROM Employee e WHERE RIGHT(e.name, 2) = 'ab'",
            "SELECT REPLACE(e.name, 'a', 'b') FROM Employee e",
            "SELECT e.name || 'a' FROM Employee e",
            "SELECT e FROM Employee e WHERE e.name || 'a' = 'ba'",
            "SELECT ID(e) FROM Employee e",
            "SELECT VERSION(e) FROM Employee e",
            "SELECT e, m FROM Employee e LEFT JOIN Manager m ON e.boss = m.id"
        };
        for (String query : queries) {
            for (JPQLGrammar grammar : new JPQLGrammar[] {
                JPQLGrammar3_2.instance(), JPQLGrammar4_0.instance(),
                EclipseLinkJPQLGrammar5_0.instance(), EclipseLinkJPQLGrammar6_0.instance()
            }) {
                assertTrue(grammar + ": " + query, validate(query, grammar).isEmpty());
            }
            // Reported as a problem, not with an exception
            assertFalse(query, validate(query, JPQLGrammar3_0.instance()).isEmpty());
            assertFalse(query, validate(query, JPQLGrammar3_1.instance()).isEmpty());
        }
    }

    @Test
    public void localDateAndTimeAreValidInEveryClause() {
        for (String type : new String[] {"DATE", "TIME", "DATETIME"}) {
            String[] queries = {
                "SELECT LOCAL " + type + " FROM Employee e",
                "SELECT e.id, LOCAL " + type + " FROM Employee e",
                "SELECT e FROM Employee e WHERE e.hired = LOCAL " + type,
                "SELECT e FROM Employee e WHERE e.hired BETWEEN LOCAL " + type + " AND e.left",
                "SELECT COALESCE(e.hired, LOCAL " + type + ") FROM Employee e",
                "UPDATE Employee e SET e.hired = LOCAL " + type
            };
            for (String query : queries) {
                for (JPQLGrammar grammar : STANDARD) {
                    assertTrue(grammar + ": " + query, validate(query, grammar).isEmpty());
                }
                for (JPQLGrammar grammar : WITH_EXTENSIONS) {
                    assertTrue(grammar + ": " + query, validate(query, grammar).isEmpty());
                }
            }
        }
    }

    @Test
    public void extractIsValidSinceJPA31() {
        for (String part : new String[] {
            "YEAR", "QUARTER", "MONTH", "WEEK", "DAY", "HOUR", "MINUTE", "SECOND", "DATE", "TIME"
        }) {
            String[] queries = {
                "SELECT EXTRACT(" + part + " FROM e.hired) FROM Employee e",
                "SELECT e FROM Employee e WHERE EXTRACT(" + part + " FROM e.hired) = :value",
                "UPDATE Employee e SET e.value = EXTRACT(" + part + " FROM LOCAL DATETIME)"
            };
            for (String query : queries) {
                for (JPQLGrammar grammar : STANDARD) {
                    assertTrue(grammar + ": " + query, validate(query, grammar).isEmpty());
                }
                for (JPQLGrammar grammar : WITH_EXTENSIONS) {
                    assertTrue(grammar + ": " + query, validate(query, grammar).isEmpty());
                }
                assertFalse(query, validate(query, JPQLGrammar3_0.instance()).isEmpty());
            }
        }
    }

    @Test
    public void localDateIsNotPartOfOlderVersions() {
        assertFalse(validate("SELECT LOCAL DATE FROM Employee e", JPQLGrammar3_0.instance()).isEmpty());
    }

    @Test
    public void dateAndTimeAreStillAllowedAsNames() {
        String query = "SELECT e.date, e.time FROM Employee e WHERE e.date = e.time";
        for (JPQLGrammar grammar : WITH_EXTENSIONS) {
            assertTrue(grammar.toString(), validate(query, grammar).isEmpty());
        }
    }

    // The runtime parses with the latest grammar and validates with the one of the chosen version.
    private static Collection<JPQLQueryProblem> validate(String query, JPQLGrammar grammar) {
        JPQLExpression expression = new JPQLExpression(query, DefaultEclipseLinkJPQLGrammar.instance(), true);
        EclipseLinkGrammarValidator validator = new EclipseLinkGrammarValidator(grammar);
        Collection<JPQLQueryProblem> problems = new ArrayList<>();
        validator.setProblems(problems);
        expression.accept(validator);
        return problems;
    }
}
