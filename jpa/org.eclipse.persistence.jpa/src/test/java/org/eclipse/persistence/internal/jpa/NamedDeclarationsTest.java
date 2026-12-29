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
package org.eclipse.persistence.internal.jpa;

import java.util.Map;
import java.util.function.Supplier;

import jakarta.persistence.TypedQueryReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Another factory is created while the value of a field is created. Its placeholder may be in use already. */
class NamedDeclarationsTest {

    static class Metamodel {
        static volatile TypedQueryReference<?> _query_;
    }

    @BeforeEach
    void clearField() {
        Metamodel._query_ = null;
    }

    @Test
    void placeholderIsNotReplaced() {
        MetamodelProxy.QueryProxy placeholder = new MetamodelProxy.QueryProxy("query", null);
        preInitialize(() -> {
            preInitialize(() -> placeholder);
            return new MetamodelProxy.QueryProxy("query", null);
        });
        assertSame(placeholder, Metamodel._query_);
    }

    @Test
    void placeholderIsCompleted() {
        MetamodelProxy.QueryProxy placeholder = new MetamodelProxy.QueryProxy("query", null);
        TypedQueryReference<?> query = new TypedQueryReferenceImpl<>("query", String.class, Map.of());
        NamedDeclarations.initialize(Metamodel.class, "_query_", TypedQueryReference.class, () -> {
            preInitialize(() -> placeholder);
            return query;
        });
        assertSame(query, Metamodel._query_);
        assertEquals(String.class, placeholder.getResultType());
    }

    @Test
    void valueOfOtherFactoryIsKept() {
        TypedQueryReference<?> query = new TypedQueryReferenceImpl<>("query", String.class, Map.of());
        Metamodel._query_ = query;
        NamedDeclarations.initialize(Metamodel.class, "_query_", TypedQueryReference.class, () -> null);
        assertSame(query, Metamodel._query_);
    }

    @Test
    void placeholderOfWrongElementIsRemoved() {
        preInitialize(() -> new MetamodelProxy.QueryProxy("query", null));
        NamedDeclarations.initialize(Metamodel.class, "_query_", TypedQueryReference.class, () -> null);
        assertNull(Metamodel._query_);
    }

    private static void preInitialize(Supplier<?> supplier) {
        NamedDeclarations.preInitialize(Metamodel.class, "_query_", TypedQueryReference.class, supplier, null);
    }
}
