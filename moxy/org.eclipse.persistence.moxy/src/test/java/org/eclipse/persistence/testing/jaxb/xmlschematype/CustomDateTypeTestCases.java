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
package org.eclipse.persistence.testing.jaxb.xmlschematype;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.annotation.XmlElement;
import jakarta.xml.bind.annotation.XmlList;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.XmlSchemaType;

import junit.framework.TestCase;

import org.eclipse.persistence.jaxb.JAXBContextFactory;

/**
 * The schema type of a property is a custom atomic type, e.g. one derived from date or dateTime. Its name does
 * not say how to write a value.
 */
public class CustomDateTypeTestCases extends TestCase {

    public CustomDateTypeTestCases(String name) {
        super(name);
    }

    public void testRoundTrip() throws Exception {
        DatatypeFactory factory = DatatypeFactory.newInstance();
        Root root = new Root();
        root.dates = List.of(factory.newXMLGregorianCalendar("2026-12-22"), factory.newXMLGregorianCalendar("2026-12-23"));
        root.date = factory.newXMLGregorianCalendar("2026-12-22T10:00:00.123456Z");

        JAXBContext context = JAXBContextFactory.createContext(new Class<?>[] {Root.class}, Map.of());
        StringWriter writer = new StringWriter();
        context.createMarshaller().marshal(root, writer);
        String xml = writer.toString();
        assertTrue(xml, xml.contains("<dates>2026-12-22 2026-12-23</dates>"));
        assertTrue(xml, xml.contains("<date>2026-12-22T10:00:00.123456Z</date>"));

        Root copy = (Root) context.createUnmarshaller().unmarshal(new StringReader(xml));
        assertEquals(root.dates, copy.dates);
        assertEquals(root.date, copy.date);
    }

    @XmlRootElement(name = "root")
    public static class Root {
        @XmlElement
        @XmlList
        @XmlSchemaType(name = "day", namespace = "urn:test")
        public List<XMLGregorianCalendar> dates;

        @XmlElement
        @XmlSchemaType(name = "timestamp", namespace = "urn:test")
        public XMLGregorianCalendar date;
    }
}
