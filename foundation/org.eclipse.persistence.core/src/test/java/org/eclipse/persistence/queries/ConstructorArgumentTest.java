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
package org.eclipse.persistence.queries;

import org.eclipse.persistence.internal.queries.ReportItem;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Vector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The conversion of a constructor argument in JPQL and Criteria, for values that not every database can return. */
public class ConstructorArgumentTest {

    public record NumberOnly(Number value) {
    }

    public record TextOnly(String value) {
    }

    public record IntegerOnly(Integer value) {
    }

    public static class NumberOrText {
        private final Object value;

        public NumberOrText(Number value) {
            this.value = value;
        }

        public NumberOrText(String value) {
            this.value = value;
        }
    }

    /** Returns the result for a row whose only argument has the value. */
    private static Object construct(Class<?> resultType, Class<?> declaredType, Object value) {
        ConstructorReportItem item = new ConstructorReportItem("item");
        item.setResultType(resultType);
        item.addItem(new ReportItem());
        item.setConstructorArgTypes(new Class<?>[] {declaredType});
        ReportQuery query = new ReportQuery();
        item.setConstructor(resultType.getConstructors()[0], item.getConstructorArgTypes());
        query.getItems().add(item);
        return new ReportQueryResult(query, new DatabaseRecord(), new Vector<>()) {
            @Override
            protected Object processItem(ReportQuery query, AbstractRecord row, Vector toManyData, ReportItem item) {
                return value;
            }
        }.getByIndex(0);
    }

    @Test
    public void notFinite() {
        assertEquals(new NumberOnly(Double.NaN), construct(NumberOnly.class, Object.class, Double.NaN));
        assertEquals(new NumberOnly(Float.POSITIVE_INFINITY), construct(NumberOnly.class, Object.class, Float.POSITIVE_INFINITY));
        assertEquals(Double.NaN, ((NumberOrText) construct(NumberOrText.class, Object.class, Double.NaN)).value);
    }

    @Test
    public void notFiniteAsText() {
        assertEquals(new TextOnly("NaN"), construct(TextOnly.class, Object.class, Double.NaN));
    }

    @Test
    public void unknownType() {
        assertEquals(new NumberOnly(new BigDecimal("1.23")), construct(NumberOnly.class, Object.class, new BigDecimal("1.2300")));
        // Without a declared type, the value is converted to the only type that fits
        assertEquals(new IntegerOnly(1), construct(IntegerOnly.class, Object.class, 4294967297L));
        assertEquals("1.50", ((NumberOrText) construct(NumberOrText.class, Object.class, "1.50")).value);
    }

    @Test
    public void declaredType() {
        assertThrows(IllegalArgumentException.class, () -> construct(IntegerOnly.class, Number.class, 4294967297L));
        assertThrows(IllegalArgumentException.class, () -> construct(IntegerOnly.class, Number.class, 7L));
    }
}
