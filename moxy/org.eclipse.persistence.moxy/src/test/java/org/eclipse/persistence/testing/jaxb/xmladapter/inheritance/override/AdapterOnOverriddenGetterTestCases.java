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
package org.eclipse.persistence.testing.jaxb.xmladapter.inheritance.override;

import java.io.InputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.LinkedHashSet;
import java.util.List;

import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.Marshaller;

import javax.xml.namespace.QName;
import javax.xml.transform.stream.StreamSource;

import org.eclipse.persistence.jaxb.JAXBContextFactory;
import org.eclipse.persistence.testing.jaxb.JAXBWithJSONTestCases;

/**
 * A subclass adds an adapter to a getter it overrides, see issue 2239.
 */
public class AdapterOnOverriddenGetterTestCases extends JAXBWithJSONTestCases {

    private static final String RESOURCES = "org/eclipse/persistence/testing/jaxb/xmladapter/inheritance/override/";

    public AdapterOnOverriddenGetterTestCases(String name) throws Exception {
        super(name);
        setClasses(new Class<?>[] {Group.class});
        setControlDocument(RESOURCES + "group.xml");
        setControlJSON(RESOURCES + "group.json");
    }

    @Override
    protected Object getControlObject() {
        Group group = new Group();
        group.setRoom("R1");
        return fill(group);
    }

    private static <T extends GroupParent> T fill(T group) {
        group.setCode("A");
        group.setTeachers(new LinkedHashSet<>(List.of(new NamedTeacher("Alice"), new NamedTeacher("Bob"))));
        group.setTown("Prague");
        return group;
    }

    public void testSchemaGen() throws Exception {
        InputStream schema = Thread.currentThread().getContextClassLoader().getResourceAsStream(RESOURCES + "schema.xsd");
        testSchemaGen(List.of(schema));
        InputStream instance = Thread.currentThread().getContextClassLoader().getResourceAsStream(RESOURCES + "group.xml");
        InputStream control = Thread.currentThread().getContextClassLoader().getResourceAsStream(RESOURCES + "schema.xsd");
        assertNull(validateAgainstSchema(instance, new StreamSource(control)));
    }

    public void testParentFirst() throws Exception {
        checkRoundTrip(getControlObject(), GroupParent.class, Group.class);
    }

    public void testParentLast() throws Exception {
        checkRoundTrip(getControlObject(), Group.class, GroupParent.class);
    }

    public void testAnonymousType() throws Exception {
        AnonymousGroup group = fill(new AnonymousGroup());
        group.setRoom("R1");
        checkRoundTrip(group, AnonymousGroup.class);
    }

    public void testPropOrderWithoutOverriddenProperty() throws Exception {
        OrderedGroup group = fill(new OrderedGroup());
        group.setRoom("R1");
        checkRoundTrip(group, OrderedGroup.class);
    }

    public void testOverriddenPropertyOfDistantParent() throws Exception {
        DistantGroup group = fill(new DistantGroup());
        group.setRoom("R1");
        checkRoundTrip(group, DistantGroup.class);
    }

    public void testSubclassInheritsAdapter() throws Exception {
        SubGroup group = fill(new SubGroup());
        group.setRoom("R1");
        checkRoundTrip("subgroup", group, SubGroup.class);
    }

    public void testXsiType() throws Exception {
        JAXBContext context = JAXBContextFactory.createContext(new Class<?>[] {Group.class}, null);
        Object group = getControlObject();
        StringWriter writer = new StringWriter();
        context.createMarshaller().marshal(new JAXBElement<>(new QName("parent"), GroupParent.class, (GroupParent) group), writer);
        assertTrue(writer.toString(), writer.toString().contains("<teacher name=\"Alice\"/>"));
        assertEquals(group, context.createUnmarshaller().unmarshal(new StreamSource(new StringReader(writer.toString())), GroupParent.class).getValue());
    }

    private static void checkRoundTrip(Object group, Class<?>... classes) throws Exception {
        checkRoundTrip("group", group, classes);
    }

    private static void checkRoundTrip(String root, Object group, Class<?>... classes) throws Exception {
        JAXBContext context = JAXBContextFactory.createContext(classes, null);
        StringWriter writer = new StringWriter();
        Marshaller marshaller = context.createMarshaller();
        marshaller.setProperty(Marshaller.JAXB_FRAGMENT, true);
        marshaller.marshal(group, writer);
        assertEquals("<" + root + "><code>A</code><teachers><teacher name=\"Alice\"/><teacher name=\"Bob\"/></teachers>"
                + "<town>Prague</town><room>R1</room></" + root + ">", writer.toString());
        assertEquals(group, context.createUnmarshaller().unmarshal(new StringReader(writer.toString())));
    }
}
