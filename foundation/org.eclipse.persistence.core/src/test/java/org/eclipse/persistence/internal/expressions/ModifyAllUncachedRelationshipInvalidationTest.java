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
package org.eclipse.persistence.internal.expressions;

import java.util.Set;

import org.eclipse.persistence.annotations.CacheIsolationType;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.IdentityMapAccessor;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.queries.UpdateAllQuery;
import org.eclipse.persistence.sessions.DataRecord;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * A failed in-memory walk of a protected bulk-update predicate must invalidate the class.
 * Conforming the original criteria would leave the updated owner cached.
 */
class ModifyAllUncachedRelationshipInvalidationTest {

    @Test
    void walkThatThrowsBeforeARelationshipInvalidatesTheClass() {
        // The field is visited while the foreign-key set is null, then the walk throws.
        assertFailedWalkInvalidatesClass(false);
    }

    @Test
    void walkThatThrowsAfterAnUncacheableRelationshipInvalidatesTheClass() {
        assertFailedWalkInvalidatesClass(true);
    }

    private static void assertFailedWalkInvalidatesClass(boolean seeRelationshipFirst) {
        RelationalDescriptor descriptor = new RelationalDescriptor() {
            @Override
            public Set<DatabaseField> getForeignKeyValuesForCaching() {
                return null;
            }
        };
        descriptor.setJavaClass(Owner.class);
        descriptor.setCacheIsolation(CacheIsolationType.PROTECTED);
        RecordingSession session = new RecordingSession(descriptor);
        Expression criteria = new ThrowingCriteria(seeRelationshipFirst);
        Probe query = new Probe(Owner.class, criteria);
        query.setSession(session);

        query.invalidate();

        assertEquals(1, session.accessor.calls);
        assertNull(session.accessor.criteria);
        assertSame(Owner.class, session.accessor.type);
    }

    /** Calls {@link UpdateAllQuery#invalidateCache()} without a database. */
    private static final class Probe extends UpdateAllQuery {
        private Probe(Class<?> referenceClass, Expression selectionCriteria) {
            super(referenceClass, selectionCriteria);
        }

        private void invalidate() {
            invalidateCache();
        }
    }

    /**
     * Visits one node, then throws. The node is either a field or an uncacheable relationship.
     */
    private static final class ThrowingCriteria extends Expression {
        private final boolean seeRelationshipFirst;

        private ThrowingCriteria(boolean seeRelationshipFirst) {
            this.seeRelationshipFirst = seeRelationshipFirst;
        }

        @Override
        public void iterateOn(ExpressionIterator iterator) {
            if (seeRelationshipFirst) {
                iterator.iterate(uncacheableRelationship());
            } else {
                iterator.iterate(new FieldExpression(new DatabaseField("DEPT_ID")));
            }
            throw new RuntimeException("selection walk failed");
        }

        @Override
        public ExpressionBuilder getBuilder() {
            return null;
        }

        @Override
        public void printSQL(ExpressionSQLPrinter printer) {
        }

        @Override
        public Expression rebuildOn(Expression newBase) {
            return this;
        }

        @Override
        public void resetPlaceHolderBuilder(ExpressionBuilder queryBuilder) {
        }
    }

    private static QueryKeyExpression uncacheableRelationship() {
        QueryKeyExpression key = new QueryKeyExpression("department", new ExpressionBuilder());
        DatabaseMapping mapping = new OneToOneMapping() {
            @Override
            public boolean isCacheable() {
                return false;
            }
        };
        mapping.setAttributeName("department");
        key.mapping = mapping;
        key.hasMapping = true;
        return key;
    }

    private static final class RecordingSession extends DatabaseSessionImpl {
        private final ClassDescriptor descriptor;
        private final RecordingAccessor accessor;

        private RecordingSession(ClassDescriptor descriptor) {
            super(new DatabaseLogin());
            this.descriptor = descriptor;
            this.accessor = new RecordingAccessor(this);
        }

        @Override
        public ClassDescriptor getDescriptor(Class<?> theClass) {
            if (theClass == Owner.class) {
                return descriptor;
            }
            return super.getDescriptor(theClass);
        }

        @Override
        public org.eclipse.persistence.sessions.IdentityMapAccessor getIdentityMapAccessor() {
            return accessor;
        }
    }

    private static final class RecordingAccessor extends IdentityMapAccessor {
        private Expression criteria;
        private Class<?> type;
        private int calls;

        private RecordingAccessor(AbstractSession session) {
            super(session);
        }

        @Override
        public void invalidateObjects(Expression selectionCriteria, Class<?> theClass, DataRecord translationRow,
                boolean shouldInvalidateOnException) {
            calls++;
            criteria = selectionCriteria;
            type = theClass;
        }
    }

    public static class Owner {
    }
}
