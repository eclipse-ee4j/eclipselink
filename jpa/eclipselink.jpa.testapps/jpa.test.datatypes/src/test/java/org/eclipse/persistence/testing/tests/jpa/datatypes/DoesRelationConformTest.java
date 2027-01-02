/*
 * Copyright (c) 2011, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     tware - Bug 326104 - in-memory query BigDecimal equality comparation fails
//     Sebastien Tardif - Bug 3609 - exact in-memory numeric equality
package org.eclipse.persistence.testing.tests.jpa.datatypes;

import org.eclipse.persistence.expressions.ExpressionOperator;
import org.eclipse.persistence.testing.framework.jpa.junit.JUnitTestCase;

import java.math.BigDecimal;
import java.math.BigInteger;

public class DoesRelationConformTest extends JUnitTestCase {

    public DoesRelationConformTest() {
        super();
    }

    public DoesRelationConformTest(String name) {
        super(name);
    }

    @Override
    public String getPersistenceUnitName() {
        return "datatypes";
    }

    // Bug 326104
    public void testDoesRelationConform(){
        ExpressionOperator equal = new ExpressionOperator();
        equal.setSelector(ExpressionOperator.Equal);
        ExpressionOperator notEqual = new ExpressionOperator();
        notEqual.setSelector(ExpressionOperator.NotEqual);

        BigDecimal bd1 = new BigDecimal("1.0");
        BigDecimal bd2 = new BigDecimal("1");
        assertTrue("Big Decimals of different scales conform incorrectly for Equals.", equal.doesRelationConform(bd1, bd2));

        assertFalse("Big Decimals of different scales conform incorrectly for NotEquals.", notEqual.doesRelationConform(bd1, bd2));


        Double d1 = Double.NaN;
        Float f1 = Float.NaN;
        assertTrue("NaN of different types  conform incorrectly for Equals.", equal.doesRelationConform(d1, f1));

        assertFalse("NaN of different types  conform incorrectly for NotEquals.", notEqual.doesRelationConform(d1, f1));

    }

    public void testExactNumberDoesRelationConform() {
        ExpressionOperator equal = new ExpressionOperator();
        equal.setSelector(ExpressionOperator.Equal);
        ExpressionOperator notEqual = new ExpressionOperator();
        notEqual.setSelector(ExpressionOperator.NotEqual);

        assertTrue(equal.doesRelationConform(Integer.valueOf(1), Integer.valueOf(1)));
        assertFalse(notEqual.doesRelationConform(Integer.valueOf(1), Integer.valueOf(1)));
        assertFalse(equal.doesRelationConform(Integer.valueOf(1), Integer.valueOf(2)));
        assertTrue(notEqual.doesRelationConform(Integer.valueOf(1), Integer.valueOf(2)));

        assertTrue(equal.doesRelationConform(Integer.valueOf(1000), Integer.valueOf(1000)));
        assertFalse(notEqual.doesRelationConform(Integer.valueOf(1000), Integer.valueOf(1000)));

        assertTrue(equal.doesRelationConform(Long.valueOf(1L), Long.valueOf(1L)));
        assertFalse(notEqual.doesRelationConform(Long.valueOf(1L), Long.valueOf(1L)));
        assertFalse(equal.doesRelationConform(Long.valueOf(1L), Long.valueOf(2L)));
        assertTrue(notEqual.doesRelationConform(Long.valueOf(1L), Long.valueOf(2L)));

        assertTrue(equal.doesRelationConform(Integer.valueOf(1), Long.valueOf(1L)));
        assertFalse(notEqual.doesRelationConform(Integer.valueOf(1), Long.valueOf(1L)));
        assertTrue(equal.doesRelationConform(Long.valueOf(1L), Integer.valueOf(1)));
        assertFalse(notEqual.doesRelationConform(Long.valueOf(1L), Integer.valueOf(1)));

        assertFalse(equal.doesRelationConform(Long.valueOf(9007199254740993L), Long.valueOf(9007199254740992L)));
        assertTrue(notEqual.doesRelationConform(Long.valueOf(9007199254740993L), Long.valueOf(9007199254740992L)));
        assertTrue(equal.doesRelationConform(Long.valueOf(9007199254740993L), Long.valueOf(9007199254740993L)));
        assertFalse(notEqual.doesRelationConform(Long.valueOf(9007199254740993L), Long.valueOf(9007199254740993L)));

        assertTrue(equal.doesRelationConform(new BigInteger("9007199254740993"), new BigInteger("9007199254740993")));
        assertFalse(notEqual.doesRelationConform(new BigInteger("9007199254740993"), new BigInteger("9007199254740993")));
        assertFalse(equal.doesRelationConform(new BigInteger("9007199254740993"), new BigInteger("9007199254740992")));
        assertTrue(notEqual.doesRelationConform(new BigInteger("9007199254740993"), new BigInteger("9007199254740992")));

        BigInteger bigInteger = new BigInteger("9007199254740993");
        BigIntegerSubclass bigIntegerSubclass = new BigIntegerSubclass("9007199254740992");
        assertTrue(equal.doesRelationConform(bigInteger, bigIntegerSubclass));
        assertFalse(notEqual.doesRelationConform(bigInteger, bigIntegerSubclass));
        assertTrue(equal.doesRelationConform(bigIntegerSubclass, bigInteger));
        assertFalse(notEqual.doesRelationConform(bigIntegerSubclass, bigInteger));

        assertTrue(equal.doesRelationConform(Short.valueOf((short) 1), Short.valueOf((short) 1)));
        assertFalse(notEqual.doesRelationConform(Short.valueOf((short) 1), Short.valueOf((short) 1)));
        assertFalse(equal.doesRelationConform(Short.valueOf((short) 1), Short.valueOf((short) 2)));
        assertTrue(notEqual.doesRelationConform(Short.valueOf((short) 1), Short.valueOf((short) 2)));

        assertTrue(equal.doesRelationConform(Byte.valueOf((byte) 1), Byte.valueOf((byte) 1)));
        assertFalse(notEqual.doesRelationConform(Byte.valueOf((byte) 1), Byte.valueOf((byte) 1)));
        assertFalse(equal.doesRelationConform(Byte.valueOf((byte) 1), Byte.valueOf((byte) 2)));
        assertTrue(notEqual.doesRelationConform(Byte.valueOf((byte) 1), Byte.valueOf((byte) 2)));

        assertFalse(equal.doesRelationConform(0.0d, -0.0d));
        assertTrue(notEqual.doesRelationConform(0.0d, -0.0d));
        assertTrue(equal.doesRelationConform(0.0d, 0.0d));
        assertFalse(notEqual.doesRelationConform(0.0d, 0.0d));
        assertFalse(equal.doesRelationConform(0.0f, -0.0f));
        assertTrue(notEqual.doesRelationConform(0.0f, -0.0f));
        assertTrue(equal.doesRelationConform(0.0f, 0.0f));
        assertFalse(notEqual.doesRelationConform(0.0f, 0.0f));
    }

    static final class BigIntegerSubclass extends BigInteger {
        BigIntegerSubclass(String value) {
            super(value);
        }
    }
}
