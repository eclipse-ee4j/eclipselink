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

import org.eclipse.persistence.exceptions.ConversionException;
import org.eclipse.persistence.internal.oxm.XMLConversionManager;
import org.eclipse.persistence.oxm.XMLConstants;
import org.eclipse.persistence.testing.oxm.OXTestCase;

import static org.junit.Assert.assertThrows;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.namespace.QName;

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
        List<Number> list = List.of(Float.NEGATIVE_INFINITY, 1.5f, Float.POSITIVE_INFINITY, Float.NaN,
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

    // these types do not say how to write a date
    private static final List<QName> OTHER_TYPES = List.of(new QName("urn:test", "list"),
            XMLConstants.STRING_QNAME, XMLConstants.ANY_SIMPLE_TYPE_QNAME, XMLConstants.ANY_TYPE_QNAME);

    public void testDatesToString_otherTypes() throws Exception {
        DatatypeFactory factory = DatatypeFactory.newInstance();
        for (QName type : OTHER_TYPES) {
            for (String value : List.of("2026-12-22", "2026-12-22T10:00:00.123456Z", "10:00:00", "--12", "2026")) {
                assertDateToString(value, factory.newXMLGregorianCalendar(value), type);
            }
            assertDateToString("2026-12-22", java.sql.Date.valueOf("2026-12-22"), type);
            assertDateToString("2026-12-22T00:00:00", xcm.convertObject("2026-12-22", Calendar.class, XMLConstants.DATE_QNAME), type);
        }
    }

    private void assertDateToString(String control, Object date, QName type) {
        assertEquals(type.toString(), control, xcm.convertObject(date, String.class, type));
        assertEquals(type.toString(), control + " " + control, xcm.convertObject(List.of(date, date), String.class, type));
        assertEquals(type.toString(), control + " " + control, xcm.convertObject(new Object[] {date, date}, String.class, type));
    }

    public void testByteObjectArrayListToString() {
        List<Byte[]> list = List.of(new Byte[] {1, 2, 3}, new Byte[] {4, 5, 6});
        assertEquals("AQID BAUG", xcm.convertObject(list, String.class, XMLConstants.BASE_64_BINARY_QNAME));
        assertEquals("010203 040506", xcm.convertObject(list, String.class));
        for (QName type : OTHER_TYPES) {
            assertEquals("010203 040506", xcm.convertObject(list, String.class, type));
        }
    }

    public void testUnsupportedItemsToString() {
        for (Object item : List.of(new int[] {1, 2}, new Integer[] {1, 2}, new char[] {'a', 'b'})) {
            assertThrows(ConversionException.class, () -> xcm.convertObject(List.of(item), String.class));
            assertThrows(ConversionException.class, () -> xcm.convertObject(List.of(item), String.class, XMLConstants.INT_QNAME));
        }
    }

    public void testNullItemToString() {
        assertThrows(NullPointerException.class, () -> xcm.convertObject(Arrays.asList("apple", null), String.class));
        assertThrows(NullPointerException.class, () -> xcm.convertObject(new String[] {"apple", null}, String.class));
    }
}
