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
package org.eclipse.persistence.testing.oxm.xmlmarshaller;

import java.io.StringReader;
import java.io.StringWriter;

import javax.xml.namespace.QName;

import org.eclipse.persistence.oxm.exceptions.XMLMarshalException;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.oxm.NamespaceResolver;
import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.oxm.XMLDescriptor;
import org.eclipse.persistence.oxm.XMLRoot;
import org.eclipse.persistence.oxm.mappings.XMLDirectMapping;
import org.eclipse.persistence.testing.oxm.OXTestCase;
import org.eclipse.persistence.testing.oxm.unmapped.Address;
import org.eclipse.persistence.testing.oxm.unmapped.CanadianAddress;
import org.eclipse.persistence.testing.oxm.unmapped.EmployeeProject;

/**
 * Descriptors registered with an XMLContext after it was created: storeXMLDescriptorByQName
 * for a descriptor initialized on the context's session, addDescriptorByQName for another root
 * element name, and getReadSession for the session that unmarshals a descriptor.
 */
public class XMLContextDescriptorRegistrationTestCases extends OXTestCase {
    private static final String URI = "urn:address";
    private static final QName ADDRESS = new QName(URI, "address");

    private XMLContext context;

    public XMLContextDescriptorRegistrationTestCases(String name) {
        super(name);
    }

    @Override
    public void setUp() {
        context = new XMLContext(new EmployeeProject());
    }

    private static NamespaceResolver resolver() {
        NamespaceResolver resolver = new NamespaceResolver();
        resolver.put("a", URI);
        return resolver;
    }

    private static XMLDescriptor addressDescriptor(boolean withInheritance) {
        XMLDescriptor descriptor = new XMLDescriptor();
        descriptor.setJavaClass(Address.class);
        descriptor.setNamespaceResolver(resolver());
        descriptor.setDefaultRootElement("a:address");
        if (withInheritance) {
            descriptor.getInheritancePolicy().setClassIndicatorFieldName("@kind");
            descriptor.getInheritancePolicy().addClassIndicator(Address.class, "plain");
            descriptor.getInheritancePolicy().addClassIndicator(CanadianAddress.class, "canadian");
        }
        XMLDirectMapping street = new XMLDirectMapping();
        street.setAttributeName("street");
        street.setXPath("a:street/text()");
        descriptor.addMapping(street);
        return descriptor;
    }

    private static XMLDescriptor canadianDescriptor() {
        XMLDescriptor descriptor = new XMLDescriptor();
        descriptor.setJavaClass(CanadianAddress.class);
        descriptor.setNamespaceResolver(resolver());
        descriptor.setDefaultRootElement("a:canadian-address");
        descriptor.getInheritancePolicy().setParentClass(Address.class);
        XMLDirectMapping province = new XMLDirectMapping();
        province.setAttributeName("province");
        province.setXPath("a:province/text()");
        descriptor.addMapping(province);
        return descriptor;
    }

    /** Adds descriptors to the context's project and initializes them, as a dynamic model does. */
    private void addAtRuntime(XMLDescriptor... descriptors) {
        AbstractSession session = (AbstractSession) context.getSession();
        for (XMLDescriptor descriptor : descriptors) {
            session.getProject().addDescriptor(descriptor);
            session.getDescriptors().put(descriptor.getJavaClass(), descriptor);
        }
        for (XMLDescriptor descriptor : descriptors) {
            descriptor.preInitialize(session);
        }
        for (XMLDescriptor descriptor : descriptors) {
            descriptor.initialize(session);
        }
        for (XMLDescriptor descriptor : descriptors) {
            descriptor.postInitialize(session);
            descriptor.getObjectBuilder().initializePrimaryKey(session);
        }
    }

    private static Address address(String street) {
        Address address = new Address();
        address.setStreet(street);
        return address;
    }

    public void testStoreDescriptorAddedAfterCreation() {
        XMLDescriptor descriptor = addressDescriptor(false);
        addAtRuntime(descriptor);
        assertNull(context.getDescriptor(ADDRESS));

        context.storeXMLDescriptorByQName(descriptor);

        assertSame(descriptor, context.getDescriptor(ADDRESS));
        Object result = context.createUnmarshaller().unmarshal(new StringReader("<a:address xmlns:a='urn:address'><a:street>1 Main</a:street></a:address>"));
        assertEquals(address("1 Main"), result);
        StringWriter writer = new StringWriter();
        context.createMarshaller().marshal(address("2 King"), writer);
        assertTrue(writer.toString(), writer.toString().contains("2 King</a:street>"));
    }

    /** Storing a subclass descriptor stores its parent first; the parent keeps its own root name. */
    public void testStoreSubclassStoresParent() {
        XMLDescriptor parent = addressDescriptor(true);
        XMLDescriptor child = canadianDescriptor();
        addAtRuntime(parent, child);

        context.storeXMLDescriptorByQName(child);

        assertSame(parent, context.getDescriptor(ADDRESS));
        assertSame(child, context.getDescriptor(new QName(URI, "canadian-address")));
        Object result = context.createUnmarshaller().unmarshal(new StringReader(
                "<a:address xmlns:a='urn:address' kind='canadian'><a:street>3 Bay</a:street><a:province>ON</a:province></a:address>"));
        CanadianAddress expected = new CanadianAddress();
        expected.setStreet("3 Bay");
        expected.setProvince("ON");
        assertEquals(expected, result);
    }

    /** Storing the same descriptor twice is harmless. */
    public void testStoreTwice() {
        XMLDescriptor descriptor = addressDescriptor(false);
        addAtRuntime(descriptor);
        context.storeXMLDescriptorByQName(descriptor);
        context.storeXMLDescriptorByQName(descriptor);
        assertSame(descriptor, context.getDescriptor(ADDRESS));
    }

    /** A second root element name for a descriptor, in another namespace. */
    public void testAddDescriptorByQNameAlias() {
        XMLDescriptor descriptor = addressDescriptor(false);
        addAtRuntime(descriptor);
        context.storeXMLDescriptorByQName(descriptor);
        QName alias = new QName("urn:other", "location");

        context.addDescriptorByQName(alias, descriptor);

        assertSame(descriptor, context.getDescriptor(alias));
        assertSame(descriptor, context.getDescriptor(ADDRESS));
        Object result = context.createUnmarshaller().unmarshal(new StringReader(
                "<o:location xmlns:o='urn:other' xmlns:a='urn:address'><a:street>4 Elm</a:street></o:location>"));
        // the root element isn't the descriptor's default root, so the result keeps its name
        assertTrue(String.valueOf(result), result instanceof XMLRoot);
        XMLRoot root = (XMLRoot) result;
        assertEquals("urn:other", root.getNamespaceURI());
        assertEquals("location", root.getLocalName());
        assertEquals(address("4 Elm"), root.getObject());
    }

    /** An alias with no namespace, and one that replaces an existing name. */
    public void testAddDescriptorByQNameNoNamespaceAndReplace() {
        XMLDescriptor descriptor = addressDescriptor(false);
        addAtRuntime(descriptor);
        XMLDescriptor employee = (XMLDescriptor) context.getSession().getDescriptor(org.eclipse.persistence.testing.oxm.unmapped.Employee.class);
        QName employeeRoot = new QName("employee");
        assertSame(employee, context.getDescriptor(employeeRoot));

        context.addDescriptorByQName(new QName("addr"), descriptor);
        context.addDescriptorByQName(employeeRoot, descriptor);

        assertSame(descriptor, context.getDescriptor(new QName("addr")));
        assertSame(descriptor, context.getDescriptor(employeeRoot));
        assertSame(descriptor, context.getDescriptor(new QName("", "addr")));
    }

    public void testGetReadSession() {
        XMLDescriptor employee = (XMLDescriptor) context.getSession().getDescriptor(org.eclipse.persistence.testing.oxm.unmapped.Employee.class);
        assertSame(context.getSession(employee), context.getReadSession(employee));
        assertSame(context.getSession(), context.getReadSession(employee));
        assertNull(context.getReadSession((XMLDescriptor) null));
    }

    public void testGetReadSessionUnknownDescriptor() {
        try {
            context.getReadSession(addressDescriptor(false));
            fail("Expected XMLMarshalException");
        } catch (XMLMarshalException e) {
            assertEquals(XMLMarshalException.DESCRIPTOR_NOT_FOUND_IN_PROJECT, e.getErrorCode());
        }
    }
}
