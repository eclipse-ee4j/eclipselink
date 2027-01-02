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
package org.eclipse.persistence.jpa.tests.jpql.parser;

import java.util.HashSet;
import java.util.Set;

import org.eclipse.persistence.jpa.jpql.parser.BetweenExpressionBNF;
import org.eclipse.persistence.jpa.jpql.parser.ConditionalExpressionBNF;
import org.eclipse.persistence.jpa.jpql.parser.DefaultEclipseLinkJPQLGrammar;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar1_0;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar2_0;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar2_1;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar2_2;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar3_0;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar3_1;
import org.eclipse.persistence.jpa.jpql.parser.JPQLGrammar3_2;
import org.eclipse.persistence.jpa.jpql.parser.JPQLQueryBNF;
import org.eclipse.persistence.jpa.jpql.parser.JPQLStatementBNF;
import org.eclipse.persistence.jpa.jpql.parser.NumericLiteralBNF;
import org.eclipse.persistence.jpa.jpql.parser.SelectStatementBNF;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Unit-tests for {@link JPQLQueryBNF}.
 */
public final class JPQLQueryBNFTest {

    private static final JPQLGrammar[] GRAMMARS = {
        JPQLGrammar1_0.instance(),
        JPQLGrammar2_0.instance(),
        JPQLGrammar2_1.instance(),
        JPQLGrammar2_2.instance(),
        JPQLGrammar3_0.instance(),
        JPQLGrammar3_1.instance(),
        JPQLGrammar3_2.instance(),
        DefaultEclipseLinkJPQLGrammar.instance()
    };

    /**
     * Collects the BNF and its children, but not the children of a compound BNF.
     */
    private static void collect(JPQLQueryBNF queryBNF, Set<String> ids) {
        if (ids.add(queryBNF.getId()) && !queryBNF.isCompound()) {
            for (JPQLQueryBNF child : queryBNF.nonCompoundChildren()) {
                collect(child, ids);
            }
        }
    }

    private static JPQLQueryBNF queryBNF(JPQLGrammar grammar, String id) {
        return grammar.getExpressionRegistry().getQueryBNF(id);
    }

    @Test
    public void testIncludes_AllGrammars() {
        for (JPQLGrammar grammar : GRAMMARS) {
            Set<JPQLQueryBNF> queryBNFs = new HashSet<>();
            for (String root : new String[] {JPQLStatementBNF.ID, SelectStatementBNF.ID, ConditionalExpressionBNF.ID}) {
                for (JPQLQueryBNF child : queryBNF(grammar, root).children()) {
                    queryBNFs.add(child);
                }
            }
            assertTrue(grammar + " has " + queryBNFs.size(), queryBNFs.size() > 20);

            for (JPQLQueryBNF queryBNF : queryBNFs) {
                Set<String> expected = new HashSet<>();
                collect(queryBNF, expected);
                for (JPQLQueryBNF other : queryBNFs) {
                    String message = grammar + ": " + queryBNF.getId() + " includes " + other.getId();
                    assertEquals(message, expected.contains(other.getId()), queryBNF.includes(other.getId()));
                    // the second call uses the collected identifiers
                    assertEquals(message, expected.contains(other.getId()), queryBNF.includes(other.getId()));
                }
            }
        }
    }

    @Test
    public void testIncludes_Compound() {
        JPQLQueryBNF between = queryBNF(DefaultEclipseLinkJPQLGrammar.instance(), BetweenExpressionBNF.ID);
        assertTrue(between.isCompound());
        assertTrue(between.includes(BetweenExpressionBNF.ID));
        for (JPQLQueryBNF child : between.children()) {
            assertEquals(child == between, between.includes(child.getId()));
        }
    }

    @Test
    public void testIncludes_OverriddenMethods() {
        JPQLGrammar grammar = new JPQLGrammar1_0();
        JPQLQueryBNF compound = new JPQLQueryBNF("custom_compound") {
            @Override
            protected void initialize() {
                registerChild(NumericLiteralBNF.ID);
            }

            @Override
            public boolean isCompound() {
                return true;
            }
        };
        JPQLQueryBNF notCompound = new JPQLQueryBNF("custom_not_compound") {
            @Override
            protected void initialize() {
                setCompound(true);
                registerChild(NumericLiteralBNF.ID);
            }

            @Override
            public boolean isCompound() {
                return false;
            }
        };
        JPQLQueryBNF renamed = new JPQLQueryBNF("custom_original") {
            @Override
            public String getId() {
                return "custom_renamed";
            }
        };
        grammar.getExpressionRegistry().registerBNF(compound);
        grammar.getExpressionRegistry().registerBNF(notCompound);
        grammar.getExpressionRegistry().registerBNF(renamed);

        assertFalse(compound.includes(NumericLiteralBNF.ID));
        assertTrue(notCompound.includes(NumericLiteralBNF.ID));
        assertTrue(renamed.includes("custom_renamed"));
        assertFalse(renamed.includes("custom_original"));
    }

    @Test
    public void testIncludes_Unknown() {
        assertFalse(queryBNF(DefaultEclipseLinkJPQLGrammar.instance(), JPQLStatementBNF.ID).includes("unknown"));
    }
}
