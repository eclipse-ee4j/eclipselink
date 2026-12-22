/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2023 Oracle and/or its affiliates. All rights reserved.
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
package org.eclipse.persistence.testing.oxm.xmlconversionmanager;

import org.eclipse.persistence.internal.oxm.XMLConversionManager;
import org.eclipse.persistence.oxm.XMLConstants;
import org.eclipse.persistence.testing.oxm.OXTestCase;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

public class ListTestCases extends OXTestCase {
    private static final String CONTROL_ITEM_1 = "apple";
    private static final String CONTROL_ITEM_2 = "ball";
    private static final String CONTROL_STRING = "apple ball";

    // XML Conversion Manager
    private XMLConversionManager xcm;

    public ListTestCases(String name) {
        super(name);
    }

    @Override
    public void setUp() {
        xcm = XMLConversionManager.getDefaultXMLManager();
    }

    public void testListToString() {
        List list = new ArrayList(2);
        list.add(CONTROL_ITEM_1);
        list.add(CONTROL_ITEM_2);
        String control = CONTROL_STRING;
        String test = xcm.convertObject(list, String.class);
        assertEquals(control, test);
    }

    public void testListToString_string() {
        List list = new ArrayList(2);
        list.add(CONTROL_ITEM_1);
        list.add(CONTROL_ITEM_2);
        String control = CONTROL_STRING;
        String test = xcm.convertObject(list, String.class, XMLConstants.STRING_QNAME);
        assertEquals(control, test);
    }

    public void testStringToList() {
        String string = CONTROL_STRING;
        List control = new ArrayList(2);
        control.add(CONTROL_ITEM_1);
        control.add(CONTROL_ITEM_2);
        List test = xcm.convertObject(string, List.class);
        assertEquals(control, test);
    }

    public void testStringToList_string() {
        String string = CONTROL_STRING;
        List control = new ArrayList(2);
        control.add(CONTROL_ITEM_1);
        control.add(CONTROL_ITEM_2);
        List test = xcm.convertObject(string, List.class, XMLConstants.STRING_QNAME);
        assertEquals(control, test);
    }

    public void testNumberListToString() {
        List<Object> list = List.of(Float.NEGATIVE_INFINITY, 1.5f, Float.POSITIVE_INFINITY, Float.NaN,
                Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, new BigDecimal("1E+3"));
        String control = "-INF 1.5 INF NaN -INF INF 1000";
        assertEquals(control, xcm.convertObject(list, String.class));
        assertEquals(control, xcm.convertObject(list, String.class, XMLConstants.DOUBLE_QNAME));
    }

    public void testNumberArrayToString() {
        Float[] array = {Float.NEGATIVE_INFINITY, 1.5f, Float.POSITIVE_INFINITY};
        String control = "-INF 1.5 INF";
        assertEquals(control, xcm.convertObject(array, String.class));
        assertEquals(control, xcm.convertObject(array, String.class, XMLConstants.FLOAT_QNAME));
    }

    public void testCalendarListToString() {
        Calendar calendar = xcm.convertObject("2026-12-22", Calendar.class, XMLConstants.DATE_QNAME);
        assertEquals("2026-12-22 2026-12-22", xcm.convertObject(List.of(calendar, calendar), String.class, XMLConstants.DATE_QNAME));
    }

    public void testByteArrayListToString() {
        List<byte[]> list = List.of(new byte[] {1, 2, 3}, new byte[] {4, 5, 6});
        assertEquals("AQID BAUG", xcm.convertObject(list, String.class, XMLConstants.BASE_64_BINARY_QNAME));
        assertEquals("010203 040506", xcm.convertObject(list, String.class, XMLConstants.HEX_BINARY_QNAME));
    }
}
