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
import org.eclipse.persistence.exceptions.DescriptorException;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.DatabaseMapping.WriteType;
import org.eclipse.persistence.oxm.NamespaceResolver;
import org.eclipse.persistence.oxm.XMLField;
import org.eclipse.persistence.oxm.XMLUnionField;
import org.eclipse.persistence.oxm.record.DOMRecord;
import org.eclipse.persistence.oxm.record.XMLRecord;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.queries.UpdateObjectQuery;
import org.eclipse.persistence.sessions.DataRecord;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.Session;
import org.junit.jupiter.api.Test;
import org.w3c.dom.CDATASection;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.namespace.QName;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The type of an embedded EIS object with inheritance in XML format is written, so that the object can be read back.
 */
public class XMLObjectBuilderEmbeddedTypeTest {

    public static class Owner {
        String id;
        String note = "note";
        Parent part;
        List<Parent> parts = new ArrayList<>();
    }

    public static class Parent {
        String base;
        String kind;
        QName qName;
        Parent nested;
    }

    public static class Child extends Parent {
        String text;
    }

    public static class SecondChild extends Parent {
    }

    public static class GrandChild extends Child {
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
    public void qNameInFieldWithSchemaType() {
        for (QName schemaType : List.of(Constants.QNAME_QNAME, Constants.STRING_QNAME)) {
            XMLField field = new XMLField("kind/text()");
            field.setSchemaType(schemaType);

            assertQNameInField(field);
        }
    }

    @Test
    public void qNameInFieldWithLeafType() {
        XMLField field = new XMLField("kind/text()");
        field.setLeafElementType(Constants.QNAME_QNAME);

        assertQNameInField(field);
    }

    private static void assertQNameInField(XMLField field) {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorField(field);
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));

        assertEquals("t:child", assertReadBack(parent).getLastChild().getTextContent());
    }

    @Test
    public void storedQNameInFieldWithSchemaType() {
        EISDescriptor parent = parent();
        XMLField field = new XMLField("@kind");
        field.setSchemaType(Constants.STRING_QNAME);
        parent.getInheritancePolicy().setClassIndicatorField(field);
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));
        DatabaseSessionImpl session = session(parent, child());

        // Root objects were written like this before
        DOMRecord row = parse("<part kind='{urn:test}child'/>", session);
        assertSame(Child.class, parent.getInheritancePolicy().classFromRow(row, session));
    }

    @Test
    public void qNameInDefaultNamespaceOfElement() {
        for (String xpath : new String[] {"@xsi:type", "@kind"}) {
            for (QName schemaType : new QName[] {null, Constants.STRING_QNAME}) {
                EISDescriptor parent = parent();
                XMLField field = new XMLField(xpath);
                field.setSchemaType(schemaType);
                parent.getInheritancePolicy().setClassIndicatorField(field);
                addClassIndicators(parent, new QName("urn:default", "parent"), new QName("urn:default", "child"));
                EISDescriptor child = child();
                DatabaseSessionImpl session = session(parent, child);

                DOMRecord row = writeType(child, "<part xmlns='urn:default'/>", session);
                assertSame(Child.class, parent.getInheritancePolicy().classFromRow(row, session));
            }
        }
    }

    @Test
    public void childrenWithoutXsiPrefix() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, "t:parent", "t:child");
        parent.getInheritancePolicy().addClassIndicator(SecondChild.class, "t:second");
        parent.getInheritancePolicy().addClassIndicator(GrandChild.class, "t:grandchild");
        EISDescriptor child = child();
        EISDescriptor second = descriptor(SecondChild.class);
        second.getInheritancePolicy().setParentClass(Parent.class);
        EISDescriptor grandChild = descriptor(GrandChild.class);
        grandChild.getInheritancePolicy().setParentClass(Child.class);
        for (EISDescriptor descriptor : List.of(child, second, grandChild)) {
            descriptor.descriptorIsAggregate();
            descriptor.setNamespaceResolver(new NamespaceResolver());
        }
        DatabaseSessionImpl session = session(parent, child, second, grandChild);

        for (EISDescriptor descriptor : List.of(parent, child, second, grandChild)) {
            DOMRecord row = writeType(descriptor, "<part/>", session);
            assertEquals("urn:test", ((Element) row.getDOM()).lookupNamespaceURI("t"));
            assertSame(descriptor.getJavaClass(), parent.getInheritancePolicy().classFromRow(row, session));
        }
    }

    @Test
    public void prefixOfElement() {
        EISDescriptor parent = parentWithMappedXsiType();
        DatabaseSessionImpl session = session(parent, child());

        // The element declares the prefix for another namespace
        DOMRecord row = parse("<part xmlns:other='urn:other' xmlns:xsi='" + XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI
                + "' xsi:type='other:parent'/>", session);
        parent.getInheritancePolicy().addClassIndicatorFieldToRow(row);
        assertEquals("t:parent", xsiType((Element) row.getDOM()));

        // Without its declaration, only the name of the element shows the namespace
        row = new DOMRecord("part", "urn:other");
        row.getDOM().setPrefix("other");
        ((Element) row.getDOM()).setAttributeNS(XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI, "xsi:type", "other:parent");
        row.setSession(session);
        parent.getInheritancePolicy().addClassIndicatorFieldToRow(row);
        assertEquals("t:parent", xsiType((Element) row.getDOM()));
    }

    @Test
    public void unknownPrefix() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, "unknown:parent", "unknown:child");

        assertEquals("unknown:child", xsiType(assertReadBack(parent)));
    }

    @Test
    public void prefixOfEmptyNamespace() {
        EISDescriptor parent = parent();
        parent.getNamespaceResolver().put("empty", "");
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, "empty:parent", "empty:child");

        assertEquals("empty:child", xsiType(assertReadBack(parent)));
    }

    @Test
    public void typeInQNameAttribute() {
        for (Object[] types : List.of(new Object[] {"t:parent", "t:child"},
                new Object[] {new QName("urn:test", "parent"), new QName("urn:test", "child")})) {
            EISDescriptor parent = parent();
            XMLField field = new XMLField("@xsi:type");
            field.setSchemaType(Constants.QNAME_QNAME);
            parent.getInheritancePolicy().setClassIndicatorField(field);
            addClassIndicators(parent, types[0], types[1]);

            assertEquals("t:child", xsiType(assertReadBack(parent), "urn:test"));
        }
    }

    @Test
    public void undeclaredPrefixInQNameField() {
        for (Object[] types : List.of(new Object[] {"parent", "child"},
                new Object[] {new QName("urn:default", "parent"), new QName("urn:default", "child")})) {
            EISDescriptor parent = parent();
            XMLField field = new XMLField("@xsi:type");
            field.setSchemaType(Constants.QNAME_QNAME);
            parent.getInheritancePolicy().setClassIndicatorField(field);
            addClassIndicators(parent, types[0], types[1]);
            DatabaseSessionImpl session = session(parent, child());

            // The prefix must not be ignored
            DOMRecord row = parse("<part xmlns='urn:default' xmlns:xsi='" + XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI
                    + "' xsi:type='unknown:child'/>", session);
            assertThrows(DescriptorException.class, () -> parent.getInheritancePolicy().classFromRow(row, session));
        }
    }

    @Test
    public void typesWithSameLocalName() {
        // The order of the descriptors and of the types varies, so try each combination
        for (boolean knownByParent : new boolean[] {true, false}) {
            for (String prefix : List.of("t", "o")) {
                assertTypesWithSameLocalName(knownByParent, prefix, prefix.equals("t") ? "o" : "t", Child.class, SecondChild.class);
                assertTypesWithSameLocalName(knownByParent, prefix, prefix.equals("t") ? "o" : "t", SecondChild.class, Child.class);
            }
        }
    }

    private static void assertTypesWithSameLocalName(boolean knownByParent, String prefix, String otherPrefix, Class<?>... types) {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        parent.getInheritancePolicy().addClassIndicator(Parent.class, "parent");
        parent.getInheritancePolicy().addClassIndicator(types[0], prefix + ":item");
        parent.getInheritancePolicy().addClassIndicator(types[1], otherPrefix + ":item");
        EISDescriptor first = descriptor(types[0]);
        EISDescriptor second = descriptor(types[1]);
        for (EISDescriptor descriptor : List.of(parent, first, second)) {
            descriptor.getNamespaceResolver().removeNamespace("t");
        }
        for (EISDescriptor descriptor : List.of(first, second)) {
            descriptor.descriptorIsAggregate();
            descriptor.getInheritancePolicy().setParentClass(Parent.class);
        }
        // One of the children uses the prefix of the first type for the namespace of the second one
        if (knownByParent) {
            parent.getNamespaceResolver().put(prefix, "urn:test");
            parent.getNamespaceResolver().put(otherPrefix, "urn:other");
            first.getNamespaceResolver().put(prefix, "urn:other");
        } else {
            first.getNamespaceResolver().put(prefix, "urn:test");
            second.getNamespaceResolver().put(prefix, "urn:other");
            second.getNamespaceResolver().put(otherPrefix, "urn:other");
        }
        DatabaseSessionImpl session = session(parent, first, second);

        for (EISDescriptor descriptor : List.of(first, second)) {
            DOMRecord row = writeType(descriptor, "<part/>", session);
            assertSame(descriptor.getJavaClass(), parent.getInheritancePolicy().classFromRow(row, session));
        }
    }

    @Test
    public void parentWithSameLocalName() {
        // The order of the types depends on the prefix, so try several
        for (char prefix = 'a'; prefix <= 'z'; prefix++) {
            EISDescriptor parent = parent();
            parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
            addClassIndicators(parent, "item", prefix + ":item");
            parent.getNamespaceResolver().removeNamespace("t");
            EISDescriptor child = child();
            child.getNamespaceResolver().put(String.valueOf(prefix), "urn:other");
            DatabaseSessionImpl session = session(parent, child);

            for (EISDescriptor descriptor : List.of(parent, child)) {
                DOMRecord row = writeType(descriptor, "<part/>", session);
                assertSame(descriptor.getJavaClass(), parent.getInheritancePolicy().classFromRow(row, session));
            }
        }
    }

    @Test
    public void typeOfRootObjectIsReplaced() {
        EISDescriptor parent = descriptor(Parent.class);
        parent.setPrimaryKeyFieldName("@id");
        addDirectMapping(parent, "base", "@id");
        parent.getInheritancePolicy().setClassIndicatorFieldName("@kind");
        parent.getInheritancePolicy().addClassIndicator(Parent.class, "old");
        addClassIndicators(parent, "parent", "child");
        DatabaseSessionImpl session = session(parent);

        assertEquals("parent", ((Element) writeType(parent, "<Parent kind='old'/>", session).getDOM()).getAttribute("kind"));
    }

    @Test
    public void otherTypeOfSameClassStays() {
        for (String xpath : new String[] {"@kind", "@xsi:type"}) {
            EISDescriptor parent = parent();
            addDirectMapping(parent, "kind", xpath);
            parent.getInheritancePolicy().setClassIndicatorFieldName(xpath);
            parent.getInheritancePolicy().addClassIndicator(Child.class, "t:old");
            addClassIndicators(parent, "t:parent", "t:child");

            Element part = assertReadBack(parent, "t:parent", "t:old");
            assertEquals("t:old", xpath.equals("@kind") ? part.getAttribute("kind") : xsiType(part, "urn:test"));
        }
        EISDescriptor parent = parentWithMappedXsiType();
        parent.getInheritancePolicy().addClassIndicator(Child.class, new QName("urn:test", "old"));
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));
        assertEquals("t:old", xsiType(assertReadBack(parent, "t:parent", "t:old"), "urn:test"));
    }

    @Test
    public void otherQNameOfSameClassStays() {
        for (String xpath : new String[] {"@kind", "kind/text()", "@xsi:type"}) {
            for (QName schemaType : new QName[] {null, Constants.QNAME_QNAME}) {
                XMLField field = new XMLField(xpath);
                field.setSchemaType(schemaType);
                assertOtherTypeStays(field, new QName("old"), "old", null);
                assertOtherTypeStays(field, new QName("urn:test", "old", "t"), "t:old", "urn:test");
                // The same type with another prefix, which only the parent or only the owner knows
                assertOtherTypeStays(field, new QName("urn:test", "old", "t"), "alt:old", "urn:test");
                assertOtherTypeStays(field, new QName("urn:test", "old", "t"), "unknown:old", "urn:test");
            }
        }
        assertOtherTypeStays(new XMLField("@xsi:type"), "t:old", "alt:old", "urn:test");
        assertOtherTypeStays(new XMLField("@xsi:type"), "t:old", "unknown:old", "urn:test");
    }

    private static void assertOtherTypeStays(XMLField field, Object otherType, String mapped, String namespace) {
        Element part = writeOtherType(field, Child.class, otherType, mapped);
        assertEquals(mapped, field.getXPath().equals("@xsi:type") ? xsiType(part) : kind(part));
        int index = mapped.indexOf(':');
        assertEquals(namespace, part.lookupNamespaceURI(index == -1 ? null : mapped.substring(0, index)));
    }

    @Test
    public void typeOfOtherClassIsReplaced() {
        for (String xpath : new String[] {"@kind", "kind/text()"}) {
            for (String mapped : List.of("t:old", "alt:old", "unknown:old")) {
                assertEquals("child", kind(writeOtherType(new XMLField(xpath), Parent.class, new QName("urn:test", "old"), mapped)));
            }
            assertEquals("child", kind(writeOtherType(new XMLField(xpath), Parent.class, new QName("old"), "old")));
            // The prefix is known, but for another namespace
            assertEquals("child", kind(writeOtherType(new XMLField(xpath), Child.class, new QName("urn:other", "old"), "t:old")));
        }
    }

    @Test
    public void mappedTypeWithPrefixOfOwner() {
        for (String mapped : List.of("alt:old", "alt:child")) {
            EISDescriptor owner = owner();
            owner.getNamespaceResolver().put("alt", "urn:test");
            // This attribute declares the prefix in the element of the owner
            addDirectMapping(owner, "note", "@alt:note");
            EISDescriptor parent = parentWithMappedXsiType();
            parent.getInheritancePolicy().addClassIndicator(Child.class, new QName("urn:test", "old"));
            parent.getInheritancePolicy().addClassIndicator(Child.class, new QName("urn:test", "child"));

            Element part = assertReadBack(owner, parent, child(), "alt:parent", mapped);
            assertEquals("urn:test", part.getOwnerDocument().getDocumentElement().lookupNamespaceURI("alt"));
            assertEquals(mapped, xsiType(part, "urn:test"));
        }
    }

    @Test
    public void otherTypeWithoutPrefixInXsiType() {
        // The owner may have this default namespace
        Element part = writeOtherType(new XMLField("@xsi:type"), Child.class, new QName("urn:test", "old", "t"), "old");
        assertEquals("t:old", xsiType(part));
    }

    @Test
    public void ambiguousTypeStays() {
        EISDescriptor parent = parent();
        addDirectMapping(parent, "kind", "@kind");
        parent.getInheritancePolicy().setClassIndicatorFieldName("@kind");
        parent.getInheritancePolicy().addClassIndicator(Child.class, new QName("urn:other", "child"));
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));
        EISDescriptor child = child();
        DatabaseSessionImpl session = session(parent, child);

        // Only the owner knows which type of the child this is
        Element part = (Element) writeType(child, "<part kind='unknown:child'/>", session).getDOM();
        assertEquals("unknown:child", part.getAttribute("kind"));
        assertFalse(part.hasAttribute("xmlns:unknown"));
    }

    @Test
    public void mappedQNameStays() {
        QName old = new QName("urn:test", "old");
        for (String xpath : new String[] {"@kind", "kind/text()"}) {
            XMLField typed = new XMLField(xpath);
            typed.setIsTypedTextField(true);
            assertMappedQName(typed, old, "t:old");
            XMLField string = new XMLField(xpath);
            string.setSchemaType(Constants.STRING_QNAME);
            assertMappedQName(string, old, "{urn:test}old");
            XMLField qName = new XMLField(xpath);
            qName.setSchemaType(Constants.QNAME_QNAME);
            assertMappedQName(qName, old, "t:old");
        }
    }

    private static void assertMappedQName(XMLField field, QName type, String text) {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorField(field);
        parent.getInheritancePolicy().addClassIndicator(Child.class, type);
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));
        EISDescriptor child = child();
        DatabaseSessionImpl session = session(owner(), parent, child);
        // A mapping with the same XPath can use the same field
        EISDirectMapping mapping = new EISDirectMapping();
        mapping.setAttributeName("qName");
        mapping.setField(parent.getInheritancePolicy().getClassIndicatorField());
        for (int i = 0; i < 2; i++) {
            // The first object has no value, so the type is written
            for (QName value : new QName[] {null, type}) {
                DOMRecord row = new DOMRecord("part");
                row.setSession(session);
                row.put(mapping.getField(), value);
                child.getInheritancePolicy().addClassIndicatorFieldToRow(row);
                if (value != null) {
                    assertEquals(text, kind((Element) row.getDOM()));
                }
            }
        }
    }

    @Test
    public void spacesAroundMappedQNameStay() {
        XMLField field = new XMLField("kind/text()");
        field.setSchemaType(Constants.QNAME_QNAME);
        for (Object[] types : new Object[][] {{new QName("old"), " old "}, {new QName("urn:test", "old"), " t:old "}}) {
            assertEquals(types[1], kind(writeOtherType(field, Child.class, types[0], (String) types[1])));
        }
    }

    @Test
    public void qNameOfRootObjectInFieldWithSchemaType() {
        EISDescriptor parent = descriptor(Parent.class);
        parent.setPrimaryKeyFieldName("@id");
        addDirectMapping(parent, "base", "@id");
        XMLField field = new XMLField("@kind");
        field.setSchemaType(Constants.STRING_QNAME);
        parent.getInheritancePolicy().setClassIndicatorField(field);
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));
        DatabaseSessionImpl session = session(parent);

        // Older versions can only read this form
        DOMRecord row = writeType(parent, "<Parent/>", session);
        assertEquals("{urn:test}parent", ((Element) row.getDOM()).getAttribute("kind"));
        assertSame(Parent.class, parent.getInheritancePolicy().classFromRow(row, session));
    }

    @Test
    public void unionField() {
        // A union field without schema types
        for (String xpath : new String[] {"@kind", "kind/text()"}) {
            assertEquals("old", kind(writeOtherType(new XMLUnionField(xpath), Child.class, "old", "old")));
            XMLUnionField field = new XMLUnionField(xpath);
            field.addSchemaType(Constants.QNAME_QNAME);
            // This field does not ignore spaces
            assertEquals("child", kind(writeOtherType(field, Child.class, new QName("old"), " old ")));
        }
        assertEquals("t:child", rootType(new XMLUnionField("@kind"), new QName("urn:test", "child")));
    }

    @Test
    public void mappedStringTypeStays() {
        XMLField string = new XMLField("@kind");
        string.setSchemaType(Constants.STRING_QNAME);
        assertEquals("t:old", kind(writeOtherType(string, Child.class, "t:old", "t:old")));
        XMLField typed = new XMLField("kind/text()");
        typed.setIsTypedTextField(true);
        assertEquals("t:old", kind(writeOtherType(typed, Child.class, "t:old", "t:old")));
    }

    @Test
    public void spacesAreNoPartOfQNameOnly() {
        // The type of the class replaces a name which cannot be read
        assertEquals("child", kind(writeOtherType(new XMLField("@kind"), Child.class, new QName("urn:test", "old"), " t:old ")));
    }

    @Test
    public void typeOfRootObject() {
        QName type = new QName("urn:test", "child", "t");
        assertEquals("t:child", rootType(new XMLField("@kind"), type));
        XMLField qName = new XMLField("@kind");
        qName.setSchemaType(Constants.QNAME_QNAME);
        assertEquals("t:child", rootType(qName, type));
        XMLField typed = new XMLField("@kind");
        typed.setSchemaType(Constants.STRING_QNAME);
        typed.setIsTypedTextField(true);
        assertEquals("t:child", rootType(typed, type));
        XMLField xsiType = new XMLField("@xsi:type");
        xsiType.setSchemaType(Constants.STRING_QNAME);
        assertEquals("t:child", rootType(xsiType, type));
    }

    @Test
    public void spacesInTypeOfRootObjectAreReplaced() {
        EISDescriptor parent = descriptor(Parent.class);
        parent.setPrimaryKeyFieldName("@id");
        addDirectMapping(parent, "base", "@id");
        XMLField field = new XMLField("@kind");
        field.setSchemaType(Constants.QNAME_QNAME);
        parent.getInheritancePolicy().setClassIndicatorField(field);
        parent.getInheritancePolicy().addClassIndicator(Parent.class, new QName("parent"));

        assertEquals("parent", kind((Element) writeType(parent, "<Parent kind=' parent '/>", session(parent)).getDOM()));
    }

    @Test
    public void mappedQNameInDefaultNamespaceOfElementStays() {
        EISDescriptor parent = parent();
        XMLField field = new XMLField("@kind");
        field.setSchemaType(Constants.QNAME_QNAME);
        parent.getInheritancePolicy().setClassIndicatorField(field);
        parent.getInheritancePolicy().addClassIndicator(Child.class, new QName("urn:default", "old"));
        addClassIndicators(parent, new QName("urn:default", "parent"), new QName("urn:default", "child"));
        EISDescriptor child = child();

        DOMRecord row = writeType(child, "<part xmlns='urn:default' kind='old'/>", session(parent, child));
        assertEquals("old", kind((Element) row.getDOM()));
    }

    @Test
    public void unprefixedXsiTypeOfOtherNamespaceIsReplaced() {
        EISDescriptor parent = parent();
        parent.getNamespaceResolver().setDefaultNamespaceURI("urn:default");
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        parent.getInheritancePolicy().addClassIndicator(Child.class, new QName("urn:test", "old"));
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));
        EISDescriptor child = child();

        // The default namespace is known, and it is another one
        DOMRecord row = writeType(child, "<part xmlns:xsi='" + XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI
                + "' xsi:type='old'/>", session(parent, child));
        assertEquals("t:child", xsiType((Element) row.getDOM()));
    }

    private static String rootType(XMLField field, QName type) {
        EISDescriptor parent = descriptor(Parent.class);
        parent.setPrimaryKeyFieldName("@id");
        addDirectMapping(parent, "base", "@id");
        parent.getInheritancePolicy().setClassIndicatorField(field);
        parent.getInheritancePolicy().addClassIndicator(Parent.class, type);
        DOMRecord row = new DOMRecord("Parent");
        row.setSession(session(parent));
        parent.getInheritancePolicy().addClassIndicatorFieldToRow(row);
        Element element = (Element) row.getDOM();
        assertEquals("urn:test", element.getAttribute("xmlns:t"));
        return field.getXPath().equals("@kind") ? element.getAttribute("kind") : xsiType(element);
    }

    /**
     * Writes an embedded child whose mapping supplies the value of the class indicator field.
     */
    private static Element writeOtherType(XMLField field, Class<?> otherClass, Object otherType, String mapped) {
        EISDescriptor parent = parent();
        parent.getNamespaceResolver().put("alt", "urn:test");
        addDirectMapping(parent, "kind", field.getXPath());
        parent.getInheritancePolicy().setClassIndicatorField(field);
        parent.getInheritancePolicy().addClassIndicator(otherClass, otherType);
        addClassIndicators(parent, new QName("parent"), new QName("child"));
        return assertReadBack(parent, "parent", mapped);
    }

    private static String kind(Element part) {
        NodeList kinds = part.getElementsByTagName("kind");
        // The nested object comes first
        return kinds.getLength() == 0 ? part.getAttribute("kind") : kinds.item(kinds.getLength() - 1).getTextContent();
    }

    @Test
    public void typedTextOfRootObject() {
        for (QName type : List.of(new QName("child"), new QName("urn:test", "child"), new QName("urn:other", "child"),
                new QName("urn:other", "child", "xsd"), new QName("urn:other", "child", "o"))) {
            EISDescriptor parent = descriptor(Parent.class);
            parent.setPrimaryKeyFieldName("@id");
            addDirectMapping(parent, "base", "@id");
            XMLField field = new XMLField("kind/text()");
            field.setIsTypedTextField(true);
            parent.getInheritancePolicy().setClassIndicatorField(field);
            addClassIndicators(parent, new QName("parent"), type);
            EISDescriptor child = descriptor(Child.class);
            child.getInheritancePolicy().setParentClass(Parent.class);
            addDirectMapping(child, "text", "text/text()");
            DatabaseSessionImpl session = session(parent, child);
            Child object = newChild("1", null);

            DOMRecord row = parse(((XMLRecord) child.getObjectBuilder().buildRow(object, session, WriteType.INSERT)).transformToXML(), session);
            Element kind = (Element) ((Element) row.getDOM()).getElementsByTagName("kind").item(0);
            String schemaType = xsiType(kind);
            assertEquals("QName", schemaType.substring(schemaType.indexOf(':') + 1));
            assertEquals(XMLConstants.W3C_XML_SCHEMA_NS_URI, kind.lookupNamespaceURI(schemaType.substring(0, schemaType.indexOf(':'))));
            String name = kind.getTextContent();
            assertEquals(type.getNamespaceURI(), name.contains(":") ? kind.lookupNamespaceURI(name.substring(0, name.indexOf(':'))) : "");
            // The value is still a QName, but its prefix is not resolved
            assertEquals(new QName(name), row.get(parent.getInheritancePolicy().getClassIndicatorField()));
            assertSame(Child.class, parent.getInheritancePolicy().classFromRow(row, session));
        }
    }

    @Test
    public void mappedValueOfClassWithoutTypeStays() {
        for (QName schemaType : new QName[] {null, Constants.QNAME_QNAME}) {
            EISDescriptor parent = parent();
            XMLField field = new XMLField("@kind");
            field.setSchemaType(schemaType);
            parent.getInheritancePolicy().setClassIndicatorField(field);
            parent.getInheritancePolicy().addClassIndicator(Child.class, "child");
            DatabaseSessionImpl session = session(parent, child());

            for (String kind : List.of("other", "unknown:other")) {
                Element part = (Element) writeType(parent, "<part kind='" + kind + "'/>", session).getDOM();
                assertEquals(kind, part.getAttribute("kind"));
            }
        }
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        parent.getInheritancePolicy().addClassIndicator(Child.class, "child");
        DatabaseSessionImpl session = session(parent, child());
        Element part = (Element) writeType(parent, "<part xmlns:xsi='" + XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI
                + "' xsi:type='t:other'/>", session).getDOM();
        assertEquals("t:other", xsiType(part));
        assertEquals("urn:test", part.lookupNamespaceURI("t"));
    }

    @Test
    public void typeInDefaultNamespaceOfPrefixedElement() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, new QName("urn:default", "parent"), new QName("urn:default", "child"));
        DatabaseSessionImpl session = session(parent, child());

        // Without a prefix, the type would have no namespace
        Element part = (Element) writeType(parent, "<x:part xmlns:x='urn:default'/>", session).getDOM();
        String type = xsiType(part);
        assertEquals("urn:default", part.lookupNamespaceURI(type.substring(0, type.indexOf(':'))));
    }

    @Test
    public void typeInCDATA() {
        EISDescriptor parent = parent();
        XMLField field = new XMLField("kind/text()");
        field.setIsCDATA(true);
        parent.getInheritancePolicy().setClassIndicatorField(field);
        addClassIndicators(parent, new QName("urn:test", "parent"), new QName("urn:test", "child"));
        DatabaseSessionImpl session = session(parent, child());
        DOMRecord row = new DOMRecord("part");
        row.setSession(session);
        parent.getInheritancePolicy().addClassIndicatorFieldToRow(row);

        assertInstanceOf(CDATASection.class, row.getDOM().getFirstChild().getFirstChild());
    }

    @Test
    public void childWithOtherPrefixes() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, "t:parent", "t:child");

        // The parent defines the types, but the child uses the prefix for another namespace
        Element part = assertReadBack(parent, childWithOtherNamespace("text/text()"), "mapped", "mapped");
        assertEquals("ns0:child", xsiType(part, "urn:test"));
    }

    @Test
    public void mappedXsiTypeOfChildWithOtherPrefixes() {
        EISDescriptor parent = parent();
        addDirectMapping(parent, "kind", "@xsi:type");
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, "t:parent", "t:child");

        Element part = assertReadBack(parent, childWithOtherNamespace("text/text()"), "t:parent", "t:child");
        assertEquals("t:child", xsiType(part, "urn:test"));
    }

    @Test
    public void prefixUsedByAttributeOfChild() {
        // The attribute t:text in urn:other needs the prefix, so the mapped type can't keep it
        Element part = assertReadBack(parentWithMappedXsiType(), childWithOtherNamespace("@t:text"), "t:parent", "t:child");
        assertEquals("ns0:child", xsiType(part, "urn:test"));
    }

    @Test
    public void childWithDefaultNamespace() {
        EISDescriptor parent = parent();
        parent.getInheritancePolicy().setClassIndicatorFieldName("@xsi:type");
        addClassIndicators(parent, "parent", "child");
        EISDescriptor child = child();
        child.getNamespaceResolver().setDefaultNamespaceURI("urn:default");

        // The parent defines the types and has no default namespace
        assertEquals("child", xsiType(assertReadBack(parent, child, "mapped", "mapped"), null));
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
        Element part = assertReadBack(parentWithMappedXsiType(), "other:parent", "other:child");
        assertEquals("other:child", xsiType(part, "urn:test"));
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
        // The prefix is known, but for another namespace
        EISDescriptor parent = parentWithMappedXsiType();
        parent.getNamespaceResolver().put("other", "urn:other");
        assertEquals("t:child", xsiType(assertReadBack(parent, "other:parent", "other:child"), "urn:test"));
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
        return assertReadBack(parent, child(), parentKind, childKind);
    }

    private static Element assertReadBack(EISDescriptor parent, EISDescriptor child, String parentKind, String childKind) {
        return assertReadBack(owner(), parent, child, parentKind, childKind);
    }

    private static Element assertReadBack(EISDescriptor owner, EISDescriptor parent, EISDescriptor child, String parentKind, String childKind) {
        DatabaseSessionImpl session = session(owner, parent, child);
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
        Element updated = assertReadBack(owner, owner.getObjectBuilder().buildRowForUpdate(update), session);
        Element inserted = assertReadBack(owner, owner.getObjectBuilder().buildRow(original, session, WriteType.INSERT), session);
        assertTrue(updated.isEqualNode(inserted));
        return inserted;
    }

    private static DatabaseSessionImpl session(EISDescriptor... descriptors) {
        EISPlatform platform = new EISPlatform();
        platform.setConversionManager(new XMLConversionManager());
        Project project = new Project(new EISLogin(platform));
        for (EISDescriptor descriptor : descriptors) {
            project.addDescriptor(descriptor);
        }
        DatabaseSessionImpl session = (DatabaseSessionImpl) project.createDatabaseSession();
        session.dontLogMessages();
        session.initializeDescriptors();
        return session;
    }

    private static DOMRecord parse(String xml, DatabaseSessionImpl session) {
        DOMRecord row = new DOMRecord();
        row.transformFromXML(xml);
        row.setSession(session);
        return row;
    }

    /**
     * Writes only the type of the descriptor into the element and parses the result.
     */
    private static DOMRecord writeType(EISDescriptor descriptor, String xml, DatabaseSessionImpl session) {
        DOMRecord row = parse(xml, session);
        descriptor.getInheritancePolicy().addClassIndicatorFieldToRow(row);
        return parse(row.transformToXML(), session);
    }

    private static Element assertReadBack(EISDescriptor owner, AbstractRecord written, DatabaseSessionImpl session) {
        // Only the text is stored, so a prefix without a declaration would be lost
        DOMRecord row = parse(((XMLRecord) written).transformToXML(), session);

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
        return child("text/text()");
    }

    private static EISDescriptor childWithOtherNamespace(String textXPath) {
        EISDescriptor descriptor = child(textXPath);
        descriptor.getNamespaceResolver().put("t", "urn:other");
        return descriptor;
    }

    private static EISDescriptor child(String textXPath) {
        EISDescriptor descriptor = descriptor(Child.class);
        descriptor.descriptorIsAggregate();
        addDirectMapping(descriptor, "text", textXPath);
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
