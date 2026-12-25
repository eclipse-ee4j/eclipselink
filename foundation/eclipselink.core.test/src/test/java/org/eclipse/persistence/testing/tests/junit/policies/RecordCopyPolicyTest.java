/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
package org.eclipse.persistence.testing.tests.junit.policies;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.descriptors.copying.RecordCopyPolicy;
import org.eclipse.persistence.mappings.AggregateObjectMapping;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.junit.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

public class RecordCopyPolicyTest {

    private final int INT_ATTR = 1;
    private final String STRING_ATTR = "abcde";
    private final float FLOAT_ATTR = 1.1F;
    private final Instant INSTANT_ATTR = Instant.parse("2024-05-27T10:15:30.00Z");

    @Test
    public void cloneNestedRecordTest() {
        NestedDetailRecord nestedDetailRecord = new NestedDetailRecord(FLOAT_ATTR, INSTANT_ATTR);
        NestedMasterRecord source = new NestedMasterRecord(INT_ATTR, STRING_ATTR, nestedDetailRecord);
        RecordCopyPolicy recordCopyPolicy = new RecordCopyPolicy();
        NestedMasterRecord clone = (NestedMasterRecord)recordCopyPolicy.buildClone(source, null);
        assertEquals(source, clone);
    }

    @Test
    public void cloneNestedRecordWithNullTest() {
        NestedDetailRecord nestedDetailRecord = new NestedDetailRecord(FLOAT_ATTR, INSTANT_ATTR);
        NestedMasterRecord source = new NestedMasterRecord(INT_ATTR, null, nestedDetailRecord);
        RecordCopyPolicy recordCopyPolicy = new RecordCopyPolicy();
        NestedMasterRecord clone = (NestedMasterRecord)recordCopyPolicy.buildClone(source, null);
        assertEquals(source, clone);
    }

    public record Immutable(int number, Long id, String text, BigDecimal amount, UUID uuid, LocalDate date, TimeUnit unit) {
    }

    public record Outer(String text, Inner inner) {
    }

    public record Inner(String text) {
    }

    public record OuterWithArray(InnerWithArray inner) {
    }

    public record InnerWithArray(byte[] bytes) {
    }

    public record WithDate(Date date) {
    }

    public record WithCalendar(Calendar calendar) {
    }

    public record WithList(List<String> list) {
    }

    public record WithObject(Object object) {
    }

    public record WithInterface(Comparable<String> comparable) {
    }

    @Test
    public void recordWithImmutableTypesIsImmutable() {
        assertImmutable(true, aggregate(Immutable.class));
    }

    @Test
    public void nestedRecordDecidesWithItsMapping() {
        assertImmutable(true, outer(Outer.class, aggregate(Inner.class)));
        // Without an embedded mapping, nothing is known about the nested record.
        assertImmutable(false, aggregate(Outer.class));
        assertImmutable(false, outer(OuterWithArray.class, aggregate(InnerWithArray.class)));
    }

    @Test
    public void recordWithMutableTypeIsNotImmutable() {
        assertImmutable(false, aggregate(InnerWithArray.class));
        assertImmutable(false, aggregate(WithDate.class));
        assertImmutable(false, aggregate(WithCalendar.class));
        assertImmutable(false, aggregate(WithList.class));
        assertImmutable(false, aggregate(WithObject.class));
        assertImmutable(false, aggregate(WithInterface.class));
    }

    @Test
    public void recordWithMutableMappingIsNotImmutable() {
        for (boolean mutable : new boolean[] {true, false}) {
            DirectToFieldMapping mapping = new DirectToFieldMapping();
            mapping.setAttributeName("text");
            mapping.setIsMutable(mutable);
            ClassDescriptor inner = aggregate(Inner.class);
            inner.addMapping(mapping);
            assertImmutable(!mutable, inner);
            assertImmutable(!mutable, outer(Outer.class, inner));
        }
    }

    @Test
    public void subclassDecidesItself() {
        RecordCopyPolicy custom = new RecordCopyPolicy() {
        };
        ClassDescriptor inner = aggregate(Inner.class);
        inner.setCopyPolicy(custom);
        assertImmutable(false, inner);
        assertImmutable(false, outer(Outer.class, inner));
        inner.setCopyPolicy(new RecordCopyPolicy() {
            @Override
            public boolean isImmutable() {
                return true;
            }
        });
        assertImmutable(true, inner);
        assertImmutable(true, outer(Outer.class, inner));
    }

    @Test
    public void descriptorThatIsNotInitializedIsAskedAgain() {
        TestDescriptor descriptor = descriptor(Inner.class);
        descriptor.descriptorIsAggregate();
        descriptor.initialized = false;
        assertImmutable(false, descriptor);
        descriptor.initialized = true;
        assertImmutable(true, descriptor);
    }

    @Test
    public void newDescriptorIsAsked() {
        RecordCopyPolicy policy = new RecordCopyPolicy();
        assertFalse(policy.isImmutable());
        policy.setDescriptor(aggregate(Inner.class));
        assertTrue(policy.isImmutable());
        policy.setDescriptor(aggregate(InnerWithArray.class));
        assertFalse(policy.isImmutable());
    }

    /** Entities must not get a common instance, so the policy itself copies immutable records too. */
    @Test
    public void immutableRecordIsCopiedByThePolicy() {
        Outer source = new Outer("a", new Inner("b"));
        ClassDescriptor descriptor = outer(Outer.class, aggregate(Inner.class));
        assertImmutable(true, descriptor);
        Outer copy = (Outer) descriptor.getCopyPolicy().buildClone(source, null);
        assertEquals(source, copy);
        assertNotSame(source, copy);
        assertNotSame(source.inner(), copy.inner());
    }

    private static void assertImmutable(boolean expected, ClassDescriptor descriptor) {
        assertEquals(expected, ((RecordCopyPolicy) descriptor.getCopyPolicy()).isImmutable());
    }

    private static ClassDescriptor outer(Class<? extends Record> recordClass, ClassDescriptor inner) {
        AggregateObjectMapping mapping = new AggregateObjectMapping() {
            @Override
            public ClassDescriptor getReferenceDescriptor() {
                return inner;
            }
        };
        mapping.setAttributeName("inner");
        ClassDescriptor descriptor = aggregate(recordClass);
        descriptor.addMapping(mapping);
        return descriptor;
    }

    private static ClassDescriptor aggregate(Class<? extends Record> recordClass) {
        ClassDescriptor descriptor = descriptor(recordClass);
        descriptor.descriptorIsAggregate();
        return descriptor;
    }

    private static TestDescriptor descriptor(Class<? extends Record> recordClass) {
        TestDescriptor descriptor = new TestDescriptor();
        descriptor.setJavaClass(recordClass);
        return descriptor;
    }

    private static class TestDescriptor extends RelationalDescriptor {
        private boolean initialized = true;

        @Override
        public boolean isFullyInitialized() {
            return initialized;
        }
    }
}
