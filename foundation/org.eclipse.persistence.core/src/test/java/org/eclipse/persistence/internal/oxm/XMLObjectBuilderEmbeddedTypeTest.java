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

package org.eclipse.persistence.internal.oxm;

import org.eclipse.persistence.descriptors.ClassExtractor;
import org.eclipse.persistence.descriptors.InheritancePolicy;
import org.eclipse.persistence.eis.EISDescriptor;
import org.eclipse.persistence.eis.EISLogin;
import org.eclipse.persistence.eis.EISPlatform;
import org.eclipse.persistence.eis.mappings.EISCompositeCollectionMapping;
import org.eclipse.persistence.eis.mappings.EISCompositeObjectMapping;
import org.eclipse.persistence.eis.mappings.EISDirectMapping;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.DatabaseMapping.WriteType;
import org.eclipse.persistence.oxm.NamespaceResolver;
import org.eclipse.persistence.oxm.XMLField;
import org.eclipse.persistence.oxm.record.DOMRecord;
import org.eclipse.persistence.oxm.record.XMLRecord;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.queries.UpdateObjectQuery;
import org.eclipse.persistence.sessions.DataRecord;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The type of an embedded EIS object with inheritance in XML format is written, so that the object can be read back.
 */
public class XMLObjectBuilderEmbeddedTypeTest {

    public static class Owner {
        String id;
        Parent part;
        List<Parent> parts = new ArrayList<>();
    }

    public static class Parent {
        String base;
        String kind;
        Parent nested;
    }

    public static class Child extends Parent {
        String text;
    }

    public static class TextExtractor extends ClassExtractor {
        @Override
        public Class<?> extractClassFromRow(DataRecord row, Session session) {
            return row.get("text/text()") == null ? Parent.class : Child.class;
        }
    }

    @Test
    public void typeInAttribute() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@kind");
        addClassIndicators(parent, "P", "C");

        Element part = assertReadBack(parent);
        assertEquals("C", part.getAttribute("kind"));
        assertEquals("P", ((Element) part.getElementsByTagName("nested").item(0)).getAttribute("kind"));
    }

    @Test
    public void typeInElement() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("kind/text()");
        addClassIndicators(parent, "P", "C");

        // The type comes after the mapped values, as it does in a root object
        assertEquals("C", assertReadBack(parent).getLastChild().getTextContent());
    }

    @Test
    public void typeInXsiType() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, "t:parent", "t:child");

        assertEquals("t:child", xsiType(assertReadBack(parent), "urn:test"));
    }

    @Test
    public void qNameInXsiType() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));

        assertEquals("t:child", xsiType(assertReadBack(parent), "urn:test"));
    }

    @Test
    public void qNameWithUnknownNamespace() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        // The namespace resolver uses the prefix t for another namespace
        addClassIndicators(parent, new QName("urn:other", "parent"), new QName("urn:other", "child", "t"));

        assertEquals("ns0:child", xsiType(assertReadBack(parent), "urn:other"));
    }

    @Test
    public void qNameWithoutNamespace() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, new QName("parent"), new QName("child"));

        assertEquals("child", xsiType(assertReadBack(parent), null));
    }

    @Test
    public void qNameInOtherAttribute() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@kind");
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));

        assertEquals("t:child", assertReadBack(parent).getAttribute("kind"));
    }

    @Test
    public void qNameInTypedField() {
        EISDescriptor parent = parent();
        XMLField field = new XMLField("kind/text()");
        field.setSchemaType(Constants.QNAME_QNAME);
        parent.getInheritancePolicy().setClassIndicatorField(field);
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));

        assertEquals("t:child", assertReadBack(parent).getLastChild().getTextContent());
    }

    @Test
    public void defaultNamespaceInXsiType() {
        EISDescriptor parent = parent();
        parent.getNamespaceResolver().setDefaultNamespaceURI("urn:default");
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, "parent", "child");

        // The element is not in the default namespace, so the type needs a prefix
        assertEquals("ns0:child", xsiType(assertReadBack(parent), "urn:default"));
    }

    @Test
    public void mappedXsiTypeStays() {
        assertEquals("t:child", xsiType(assertReadBack(parentWithMappedXsiType(), "t:parent", "t:child"), "urn:test"));
        // The owner may declare this prefix, the embedded object can't know that
        assertEquals("other:child", xsiType(assertReadBack(parentWithMappedXsiType(), "other:parent", "other:child"), "urn:test"));
    }

    @Test
    public void mappedXsiTypeWithDeclaredPrefix() {
        EISDescriptor parent = parentWithMappedXsiType();
        // This attribute declares the prefix in the same element
        addDirectMapping(parent, "kind", "@t:kind");

        assertEquals("t:child", xsiType(assertReadBack(parent, "t:parent", "t:child"), "urn:test"));
    }

    @Test
    public void typeReplacesMappedXsiType() {
        assertEquals("t:child", xsiType(assertReadBack(parentWithMappedXsiType(), "t:child", "t:parent"), "urn:test"));
        assertEquals("t:child", xsiType(assertReadBack(parentWithMappedXsiType(), "xsi:parent", "xsi:child"), "urn:test"));
    }

    @Test
    public void classNameAsType() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@kind");
        parent.getInheritancePolicy().useClassNameAsIndicator();

        assertEquals(Child.class.getName(), assertReadBack(parent).getAttribute("kind"));
    }

    @Test
    public void typeReplacesMappedValue() {
        EISDescriptor parent = parent();
        addDirectMapping(parent, "kind", "@kind");
        parent.getInheritancePolicy().setClassIndicatorFieldName("@kind");
        addClassIndicators(parent, "P", "C");

        assertEquals("C", assertReadBack(parent).getAttribute("kind"));
    }

    @Test
    public void classExtractorWritesNoType() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassExtractor(new TextExtractor());

        assertEquals(0, assertReadBack(parent).getAttributes().getLength());
    }

    /**
     * Writes and reads an owner with embedded objects of both classes.
     *
     * @return the written element of the single embedded object, which is a child
     */
    private static Element assertReadBack(EISDescriptor parent) {
        return assertReadBack(parent, "mapped", "mapped");
    }

    private static Element assertReadBack(EISDescriptor parent, String parentKind, String childKind) {
        EISDescriptor owner = owner();
        EISPlatform platform = new EISPlatform();
        platform.setConversionManager(new XMLConversionManager());
        Project project = new Project(new EISLogin(platform));
        project.addDescriptor(owner);
        project.addDescriptor(parent);
        project.addDescriptor(child());
        DatabaseSessionImpl session = (DatabaseSessionImpl) project.createDatabaseSession();
        session.dontLogMessages();
        session.initializeDescriptors();
        assertInstanceOf(XMLObjectBuilder.class, parent.getObjectBuilder());

        Owner original = new Owner();
        original.id = "1";
        original.part = newChild("part", childKind);
        original.part.nested = newParent("nested", parentKind);
        original.parts.add(newParent("first", parentKind));
        original.parts.add(newChild("second", childKind));
        UpdateObjectQuery update = new UpdateObjectQuery(original);
        update.setDescriptor(owner);
        update.setSession(session);
        assertReadBack(owner, owner.getObjectBuilder().buildRowForUpdate(update), session);
        return assertReadBack(owner, owner.getObjectBuilder().buildRow(original, session, WriteType.INSERT), session);
    }

    private static Element assertReadBack(EISDescriptor owner, AbstractRecord written, DatabaseSessionImpl session) {
        // Only the text is stored, so a prefix without a declaration would be lost
        DOMRecord row = new DOMRecord();
        row.transformFromXML(((XMLRecord) written).transformToXML());
        row.setSession(session);

        ReadObjectQuery query = new ReadObjectQuery(Owner.class);
        query.setSession(session);
        Owner read = new Owner();
        owner.getObjectBuilder().buildAttributesIntoObject(read, null, row, query, null, null, false, session);
        assertChild("part", read.part);
        assertParent("nested", read.part.nested);
        assertEquals(2, read.parts.size());
        assertParent("first", read.parts.get(0));
        assertChild("second", read.parts.get(1));

        return (Element) row.getDocument().getElementsByTagName("part").item(0);
    }

    /**
     * Checks the namespace of all types in the document and returns the type of the element.
     */
    private static String xsiType(Element element, String namespace) {
        for (String name : new String[] {"part", "nested", "item"}) {
            NodeList elements = element.getOwnerDocument().getElementsByTagName(name);
            for (int i = 0; i < elements.getLength(); i++) {
                String type = xsiType((Element) elements.item(i));
                String prefix = type.contains(":") ? type.substring(0, type.indexOf(':')) : null;
                assertEquals(namespace, elements.item(i).lookupNamespaceURI(prefix), type);
            }
        }
        return xsiType(element);
    }

    private static String xsiType(Element element) {
        return element.getAttributeNS(XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI, "type");
    }

    private static void assertParent(String base, Parent read) {
        assertSame(Parent.class, read.getClass());
        assertEquals(base, read.base);
    }

    private static void assertChild(String base, Parent read) {
        assertSame(Child.class, read.getClass());
        assertEquals(base, read.base);
        assertEquals("text", ((Child) read).text);
    }

    private static Parent newParent(String base, String kind) {
        Parent parent = new Parent();
        parent.base = base;
        parent.kind = kind;
        return parent;
    }

    private static Child newChild(String base, String kind) {
        Child child = new Child();
        child.base = base;
        child.kind = kind;
        child.text = "text";
        return child;
    }

    private static EISDescriptor owner() {
        EISDescriptor descriptor = descriptor(Owner.class);
        descriptor.setPrimaryKeyFieldName("@id");
        addDirectMapping(descriptor, "id", "@id");
        addCompositeMapping(descriptor, "part", "part");
        EISCompositeCollectionMapping parts = new EISCompositeCollectionMapping();
        parts.setAttributeName("parts");
        parts.setXPath("parts/item");
        parts.setReferenceClass(Parent.class);
        parts.useCollectionClass(ArrayList.class);
        descriptor.addMapping(parts);
        return descriptor;
    }

    private static EISDescriptor parent() {
        EISDescriptor descriptor = descriptor(Parent.class);
        descriptor.descriptorIsAggregate();
        addDirectMapping(descriptor, "base", "base/text()");
        addCompositeMapping(descriptor, "nested", "nested");
        return descriptor;
    }

    private static EISDescriptor parentWithMappedXsiType() {
        EISDescriptor descriptor = parent();
        addDirectMapping(descriptor, "kind", "@xsi:type");
        descriptor.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(descriptor, new QName("urn:test", "parent"), new QName("urn:test", "child"));
        return descriptor;
    }

    private static EISDescriptor child() {
        EISDescriptor descriptor = descriptor(Child.class);
        descriptor.descriptorIsAggregate();
        addDirectMapping(descriptor, "text", "text/text()");
        descriptor.getInheritancePolicy().setParentClass(Parent.class);
        return descriptor;
    }

    private static EISDescriptor descriptor(Class<?> javaClass) {
        NamespaceResolver namespaceResolver = new NamespaceResolver();
        namespaceResolver.put("xsi", XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI);
        namespaceResolver.put("t", "urn:test");
        EISDescriptor descriptor = new EISDescriptor();
        descriptor.setJavaClass(javaClass);
        descriptor.setDataTypeName(javaClass.getSimpleName());
        descriptor.setNamespaceResolver(namespaceResolver);
        return descriptor;
    }

    private static void addClassIndicators(EISDescriptor parent, Object parentType, Object childType) {
        InheritancePolicy inheritance = parent.getInheritancePolicy();
        inheritance.addClassIndicator(Parent.class, parentType);
        inheritance.addClassIndicator(Child.class, childType);
    }

    private static void addDirectMapping(EISDescriptor descriptor, String attribute, String xpath) {
        EISDirectMapping mapping = new EISDirectMapping();
        mapping.setAttributeName(attribute);
        mapping.setXPath(xpath);
        descriptor.addMapping(mapping);
    }

    private static void addCompositeMapping(EISDescriptor descriptor, String attribute, String xpath) {
        EISCompositeObjectMapping mapping = new EISCompositeObjectMapping();
        mapping.setAttributeName(attribute);
        mapping.setXPath(xpath);
        mapping.setReferenceClass(Parent.class);
        descriptor.addMapping(mapping);
    }
}
