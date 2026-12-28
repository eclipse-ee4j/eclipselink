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

// Contributors:
//     12/27/2026 - Doug Clarke
//       - #3186: OXM coverage formerly provided only by the SDO tests,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.testing.oxm.unmapped;

import java.io.StringReader;
import java.util.Arrays;
import java.util.List;

import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.oxm.XMLUnmarshaller;
import org.eclipse.persistence.testing.oxm.OXTestCase;

/**
 * An unmapped content handler that passes elements inside unmapped content that have their own
 * descriptor back to OXM through the public UnmarshalRecord API. The SDO module was the only code that did this,
 * so these tests keep that path covered now that SDO is gone.
 */
public class UnmappedDelegationTestCases extends OXTestCase {
    private XMLUnmarshaller unmarshaller;

    public UnmappedDelegationTestCases(String name) {
        super(name);
    }

    @Override
    public void setUp() {
        DelegatingUnmappedContentHandler.reset();
        unmarshaller = new XMLContext(new DelegatingProject()).createUnmarshaller();
        unmarshaller.setUnmappedContentHandlerClass(DelegatingUnmappedContentHandler.class);
    }

    @Override
    public void tearDown() {
        DelegatingUnmappedContentHandler.reset();
    }

    private Employee unmarshal(String xml) {
        return (Employee) unmarshaller.unmarshal(new StringReader(xml));
    }

    private static Employee employee(String first, String last) {
        Employee employee = new Employee();
        employee.setFirstName(first);
        employee.setLastName(last);
        return employee;
    }

    private static Address address(String street) {
        Address address = new Address();
        address.setStreet(street);
        return address;
    }

    private static CanadianAddress canadian(String street, String province) {
        CanadianAddress address = new CanadianAddress();
        address.setStreet(street);
        address.setProvince(province);
        return address;
    }

    /** The class indicator picks the subclass, and the rest of the parent still unmarshals. */
    public void testSubclassChosenByIndicator() {
        Employee result = unmarshal("<employee>"
                + "<first-name>Jane</first-name>"
                + "<extension><a:address xmlns:a='urn:address' kind='canadian'><a:street>1 Main</a:street><a:province>ON</a:province></a:address></extension>"
                + "<last-name>Doe</last-name>"
                + "</employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertEquals(List.of(canadian("1 Main", "ON")), DelegatingUnmappedContentHandler.OBJECTS);
        assertSame(CanadianAddress.class, DelegatingUnmappedContentHandler.OBJECTS.get(0).getClass());
    }

    /** The root class of the hierarchy, chosen by its own indicator value. */
    public void testRootClassChosenByIndicator() {
        Employee result = unmarshal("<employee>"
                + "<extension><a:address xmlns:a='urn:address' kind='plain'><a:street>2 King</a:street></a:address></extension>"
                + "<first-name>Jane</first-name><last-name>Doe</last-name>"
                + "</employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertEquals(List.of(address("2 King")), DelegatingUnmappedContentHandler.OBJECTS);
    }

    /** No class indicator: the default root element's descriptor is used. */
    public void testNoIndicatorUsesRootDescriptor() {
        Employee result = unmarshal("<employee>"
                + "<extension><a:address xmlns:a='urn:address'><a:street>3 Queen</a:street></a:address></extension>"
                + "<first-name>Jane</first-name><last-name>Doe</last-name>"
                + "</employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertEquals(List.of(address("3 Queen")), DelegatingUnmappedContentHandler.OBJECTS);
    }

    /** Two unmapped elements in a row each get their own handler and their own object. */
    public void testTwoUnmappedElements() {
        Employee result = unmarshal("<employee xmlns:a='urn:address'>"
                + "<extension><a:address kind='canadian'><a:street>1 Main</a:street><a:province>QC</a:province></a:address></extension>"
                + "<first-name>Jane</first-name>"
                + "<extension><a:address><a:street>4 Bay</a:street></a:address></extension>"
                + "<last-name>Doe</last-name>"
                + "</employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertEquals(Arrays.asList(canadian("1 Main", "QC"), address("4 Bay")), DelegatingUnmappedContentHandler.OBJECTS);
    }

    /** An empty unmapped element still creates its object, with nothing set. */
    public void testEmptyUnmappedElement() {
        Employee result = unmarshal("<employee><extension><a:address xmlns:a='urn:address' kind='canadian'/></extension>"
                + "<first-name>Jane</first-name><last-name>Doe</last-name></employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertEquals(List.of(canadian(null, null)), DelegatingUnmappedContentHandler.OBJECTS);
    }

    /** Unmapped content with no descriptor is left to the handler and skipped. */
    public void testUnmappedElementWithoutDescriptor() {
        Employee result = unmarshal("<employee><first-name>Jane</first-name>"
                + "<other><nested/></other><last-name>Doe</last-name></employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertTrue(DelegatingUnmappedContentHandler.OBJECTS.isEmpty());
        assertTrue(DelegatingUnmappedContentHandler.EVENTS.toString(),
                DelegatingUnmappedContentHandler.EVENTS.containsAll(List.of("startElement other", "startElement nested", "endElement nested", "endElement other")));
    }

    /** The handler sees the parent record of the unmapped element, with the parent object in it. */
    public void testParentRecordGivesParentObject() {
        Employee result = unmarshal("<employee><first-name>Jane</first-name>"
                + "<extension><a:address xmlns:a='urn:address'><a:street>5 Elm</a:street></a:address></extension></employee>");
        assertEquals(1, DelegatingUnmappedContentHandler.PARENT_OBJECTS.size());
        assertSame(result, DelegatingUnmappedContentHandler.PARENT_OBJECTS.get(0));
    }

    /** Prefix mappings declared inside unmapped content reach the handler. */
    public void testPrefixMappingsReachHandler() {
        unmarshal("<employee><first-name>Jane</first-name>"
                + "<other><x:inner xmlns:x='urn:x'/></other><last-name>Doe</last-name></employee>");
        List<String> events = DelegatingUnmappedContentHandler.EVENTS;
        assertTrue(events.toString(), events.contains("startPrefixMapping x=urn:x"));
        assertTrue(events.toString(), events.contains("endPrefixMapping x"));
    }

    /** A namespace prefix declared on the parent resolves inside the delegated element. */
    public void testNamespaceDeclaredOnParent() {
        Employee result = unmarshal("<employee xmlns:z='urn:address'><first-name>Jane</first-name>"
                + "<extension><z:address kind='canadian'><z:street>6 Oak</z:street><z:province>BC</z:province></z:address></extension>"
                + "<last-name>Doe</last-name></employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertEquals(List.of(canadian("6 Oak", "BC")), DelegatingUnmappedContentHandler.OBJECTS);
    }

    /** Control returns to the unmapped content after each handed-over element, so siblings work too. */
    public void testSiblingsInOneUnmappedElement() {
        Employee result = unmarshal("<employee xmlns:a='urn:address'><first-name>Jane</first-name>"
                + "<extension><a:address><a:street>7 Pine</a:street></a:address><note/>"
                + "<a:address kind='canadian'><a:street>8 Fir</a:street><a:province>NS</a:province></a:address></extension>"
                + "<last-name>Doe</last-name></employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertEquals(Arrays.asList(address("7 Pine"), canadian("8 Fir", "NS")), DelegatingUnmappedContentHandler.OBJECTS);
        List<String> events = DelegatingUnmappedContentHandler.EVENTS;
        assertTrue(events.toString(), events.contains("startElement note"));
        assertEquals(events.toString(), "endElement extension", events.get(events.size() - 1));
    }

    /** The unmapped element is the last child of the root: the parent still completes. */
    public void testUnmappedElementLast() {
        Employee result = unmarshal("<employee><first-name>Jane</first-name><last-name>Doe</last-name>"
                + "<extension><a:address xmlns:a='urn:address'><a:street>9 Ash</a:street></a:address></extension></employee>");
        assertEquals(employee("Jane", "Doe"), result);
        assertEquals(List.of(address("9 Ash")), DelegatingUnmappedContentHandler.OBJECTS);
    }
}
