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
package org.eclipse.persistence.testing.jaxb.xmlelementref;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.xml.namespace.QName;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.annotation.XmlElementDecl;
import jakarta.xml.bind.annotation.XmlElementRef;
import jakarta.xml.bind.annotation.XmlList;
import jakarta.xml.bind.annotation.XmlRegistry;
import jakarta.xml.bind.annotation.XmlRootElement;

import junit.framework.TestCase;

import org.eclipse.persistence.jaxb.JAXBContextFactory;

/**
 * A repeated reference to an element whose type is a list of floats. Infinite values have to be written
 * as INF and -INF (FloatTest#float039_1938 of the Jakarta XML Binding TCK).
 */
public class FloatListTestCases extends TestCase {

    private static final List<Float> VALUES = List.of(Float.NEGATIVE_INFINITY, 1.5f, Float.POSITIVE_INFINITY, Float.NaN);

    public FloatListTestCases(String name) {
        super(name);
    }

    public void testRoundTrip() throws Exception {
        JAXBContext context = JAXBContextFactory.createContext(new Class<?>[] {Root.class, ObjectFactory.class}, Map.of());
        Root root = new Root();
        root.floats.add(new ObjectFactory().createFloats(VALUES));

        StringWriter writer = new StringWriter();
        context.createMarshaller().marshal(root, writer);
        String xml = writer.toString();
        assertTrue(xml, xml.contains("<floats>-INF 1.5 INF NaN</floats>"));

        Root copy = (Root) context.createUnmarshaller().unmarshal(new StringReader(xml));
        assertEquals(1, copy.floats.size());
        assertEquals(VALUES, copy.floats.get(0).getValue());
    }

    @XmlRootElement(name = "root")
    public static class Root {
        @XmlElementRef(name = "floats", type = JAXBElement.class)
        public List<JAXBElement<List<Float>>> floats = new ArrayList<>();
    }

    @XmlRegistry
    public static class ObjectFactory {
        @XmlElementDecl(name = "floats")
        @XmlList
        @SuppressWarnings("unchecked")
        public JAXBElement<List<Float>> createFloats(List<Float> value) {
            return new JAXBElement<>(new QName("floats"), (Class<List<Float>>) (Class<?>) List.class, value);
        }
    }
}
