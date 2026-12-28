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
package org.eclipse.persistence.testing.oxm.schemamodelgenerator;

import java.io.StringReader;
import java.util.List;

import org.eclipse.persistence.internal.oxm.schema.SchemaModelProject;
import org.eclipse.persistence.internal.oxm.schema.model.Annotation;
import org.eclipse.persistence.internal.oxm.schema.model.AttributeGroup;
import org.eclipse.persistence.internal.oxm.schema.model.Choice;
import org.eclipse.persistence.internal.oxm.schema.model.ComplexType;
import org.eclipse.persistence.internal.oxm.schema.model.Element;
import org.eclipse.persistence.internal.oxm.schema.model.Extension;
import org.eclipse.persistence.internal.oxm.schema.model.Group;
import org.eclipse.persistence.internal.oxm.schema.model.Import;
import org.eclipse.persistence.internal.oxm.schema.model.Include;
import org.eclipse.persistence.internal.oxm.schema.model.Restriction;
import org.eclipse.persistence.internal.oxm.schema.model.Schema;
import org.eclipse.persistence.internal.oxm.schema.model.Sequence;
import org.eclipse.persistence.internal.oxm.schema.model.SimpleType;
import org.eclipse.persistence.internal.oxm.schema.model.Union;
import org.eclipse.persistence.oxm.XMLContext;
import org.eclipse.persistence.testing.oxm.OXTestCase;

/**
 * Reads XML Schema documents into the schema model with SchemaModelProject, as the DBWS
 * runtime and builder do, and checks the parts of the model that only the SDO tests used to
 * read: annotations, unions, lists, restriction facets, named groups and attribute groups,
 * includes and imports, and component attributes such as fixed, nillable and substitutionGroup.
 */
public class SchemaModelReadTestCases extends OXTestCase {
    private static final String TNS = "urn:model";

    private static final String MAIN = "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' xmlns:tns='urn:model'"
            + " targetNamespace='urn:model' elementFormDefault='qualified'>"
            + "<xs:include schemaLocation='included.xsd'/>"
            + "<xs:import namespace='urn:other' schemaLocation='other.xsd'/>"
            + "<xs:annotation><xs:documentation>first</xs:documentation><xs:documentation>second</xs:documentation></xs:annotation>"

            + "<xs:simpleType name='code'>"
            + "<xs:annotation><xs:documentation>a code</xs:documentation><xs:appinfo><tns:hint>upper</tns:hint></xs:appinfo></xs:annotation>"
            + "<xs:restriction base='xs:string'><xs:length value='3'/><xs:pattern value='[A-Z]+'/></xs:restriction>"
            + "</xs:simpleType>"
            + "<xs:simpleType name='name'><xs:restriction base='xs:string'><xs:minLength value='1'/><xs:maxLength value='40'/></xs:restriction></xs:simpleType>"
            + "<xs:simpleType name='amount'><xs:restriction base='xs:decimal'><xs:totalDigits value='9'/><xs:fractionDigits value='2'/></xs:restriction></xs:simpleType>"
            + "<xs:simpleType name='codes'><xs:list itemType='tns:code'/></xs:simpleType>"
            + "<xs:simpleType name='codeOrNumber'><xs:union memberTypes='tns:code xs:int'>"
            + "<xs:simpleType><xs:restriction base='xs:string'><xs:enumeration value='none'/></xs:restriction></xs:simpleType>"
            + "</xs:union></xs:simpleType>"

            + "<xs:group name='contact'><xs:choice><xs:element name='email' type='xs:string'/><xs:element name='phone' type='xs:string'/></xs:choice></xs:group>"
            + "<xs:group name='names'><xs:sequence><xs:element name='first' type='xs:string'/><xs:element name='last' type='xs:string'/></xs:sequence></xs:group>"
            + "<xs:attributeGroup name='audit'><xs:attribute name='created' type='xs:dateTime'/><xs:attribute name='by' type='xs:string'/>"
            + "<xs:anyAttribute namespace='##other' processContents='lax'/></xs:attributeGroup>"

            + "<xs:complexType name='party' abstract='true' mixed='true'>"
            + "<xs:annotation><xs:documentation>a party</xs:documentation></xs:annotation>"
            + "<xs:sequence><xs:group ref='tns:names'/><xs:group ref='tns:contact' maxOccurs='unbounded'/><xs:any minOccurs='0' processContents='skip'/></xs:sequence>"
            + "<xs:attributeGroup ref='tns:audit'/><xs:anyAttribute/>"
            + "</xs:complexType>"
            + "<xs:complexType name='person'><xs:complexContent><xs:extension base='tns:party'>"
            + "<xs:choice><xs:element name='age' type='xs:int'/><xs:element name='born' type='xs:date'/></xs:choice>"
            + "</xs:extension></xs:complexContent></xs:complexType>"
            + "<xs:complexType name='company'><xs:complexContent><xs:restriction base='tns:party'>"
            + "<xs:sequence><xs:element name='first' type='xs:string'/></xs:sequence>"
            + "<xs:attribute name='by' type='xs:string' fixed='system'/>"
            + "</xs:restriction></xs:complexContent></xs:complexType>"

            + "<xs:element name='party' type='tns:party' abstract='true'/>"
            + "<xs:element name='person' type='tns:person' substitutionGroup='tns:party' nillable='true'>"
            + "<xs:annotation><xs:documentation>a person</xs:documentation></xs:annotation></xs:element>"
            + "<xs:element name='version' type='xs:string' fixed='1.0'/>"
            + "<xs:element name='colour' type='xs:string' default='red'/>"
            + "<xs:element name='inline'><xs:complexType><xs:choice/></xs:complexType></xs:element>"
            + "</xs:schema>";

    private static final String INCLUDED = "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:model'>"
            + "<xs:group name='address'><xs:all><xs:element name='street' type='xs:string'/></xs:all></xs:group>"
            + "<xs:attributeGroup name='ids'><xs:attribute name='id' type='xs:ID'/></xs:attributeGroup>"
            + "</xs:schema>";

    private static final String OTHER = "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:other'>"
            + "<xs:group name='extra'><xs:sequence><xs:element name='note' type='xs:string'/></xs:sequence></xs:group>"
            + "<xs:attributeGroup name='flags'><xs:attribute name='hidden' type='xs:boolean'/></xs:attributeGroup>"
            + "</xs:schema>";

    private XMLContext context;
    private Schema schema;

    public SchemaModelReadTestCases(String name) {
        super(name);
    }

    @Override
    public void setUp() {
        context = new XMLContext(new SchemaModelProject());
        schema = read(MAIN);
    }

    private Schema read(String xsd) {
        return (Schema) context.createUnmarshaller().unmarshal(new StringReader(xsd));
    }

    private static List<String> documentation(Annotation annotation) {
        assertNotNull("annotation", annotation);
        return annotation.getDocumentation();
    }

    public void testTopLevelMaps() {
        assertEquals(TNS, schema.getTargetNamespace());
        assertTrue(schema.isElementFormDefault());
        assertEquals(List.of("codeOrNumber", "codes", "amount", "name", "code").stream().sorted().toList(),
                schema.getTopLevelSimpleTypes().keySet().stream().sorted().toList());
        assertEquals(List.of("company", "party", "person"), schema.getTopLevelComplexTypes().keySet().stream().sorted().toList());
        assertEquals(List.of("colour", "inline", "party", "person", "version"), schema.getTopLevelElements().keySet().stream().sorted().toList());
        assertEquals(List.of("contact", "names"), schema.getGroups().keySet().stream().sorted().toList());
        assertEquals(List.of("audit"), List.copyOf(schema.getAttributeGroups().keySet()));
    }

    public void testIncludesAndImports() {
        assertEquals(1, schema.getIncludes().size());
        Include include = schema.getIncludes().get(0);
        assertEquals("included.xsd", include.getSchemaLocation());
        assertNull(include.getSchema());
        assertEquals(1, schema.getImports().size());
        Import imported = schema.getImports().get(0);
        assertEquals("urn:other", imported.getNamespace());
        assertEquals("other.xsd", imported.getSchemaLocation());
    }

    public void testAnnotationWithAppInfo() {
        SimpleType code = schema.getTopLevelSimpleTypes().get("code");
        Annotation annotation = code.getAnnotation();
        assertEquals(List.of("a code"), documentation(annotation));
        assertEquals(1, annotation.getAppInfo().size());
        // the model keeps the xs:appinfo element itself, with its content
        org.w3c.dom.Element appInfo = annotation.getAppInfo().get(0);
        assertEquals("appinfo", appInfo.getLocalName());
        org.w3c.dom.Element hint = (org.w3c.dom.Element) appInfo.getElementsByTagNameNS(TNS, "hint").item(0);
        assertNotNull(hint);
        assertEquals("upper", hint.getTextContent());
    }

    public void testRestrictionFacets() {
        Restriction code = schema.getTopLevelSimpleTypes().get("code").getRestriction();
        assertEquals("xs:string", code.getBaseType());
        assertEquals("3", code.getLength());
        assertEquals(List.of("[A-Z]+"), code.getPatterns());

        Restriction name = schema.getTopLevelSimpleTypes().get("name").getRestriction();
        assertEquals("1", name.getMinLength());
        assertEquals("40", name.getMaxLength());
        assertNull(name.getLength());

        Restriction amount = schema.getTopLevelSimpleTypes().get("amount").getRestriction();
        assertEquals("xs:decimal", amount.getBaseType());
        assertEquals("9", amount.getTotalDigits());
        assertEquals("2", amount.getFractionDigits());
    }

    public void testListAndUnion() {
        SimpleType codes = schema.getTopLevelSimpleTypes().get("codes");
        assertNotNull(codes.getList());
        assertEquals("tns:code", codes.getList().getItemType());
        assertNull(codes.getUnion());
        assertNull(codes.getRestriction());

        SimpleType codeOrNumber = schema.getTopLevelSimpleTypes().get("codeOrNumber");
        Union union = codeOrNumber.getUnion();
        assertNotNull(union);
        assertNull(codeOrNumber.getList());
        assertEquals(List.of("tns:code", "xs:int"), union.getMemberTypes());
        assertEquals(1, union.getSimpleTypes().size());
        SimpleType inline = union.getSimpleTypes().get(0);
        assertNull(inline.getName());
        assertEquals(List.of("none"), inline.getRestriction().getEnumerationFacets());
        // named member types first, then one entry for each inline member type
        List<String> all = union.getAllMemberTypes();
        assertEquals(all.toString(), 3, all.size());
        assertEquals(List.of("tns:code", "xs:int"), all.subList(0, 2));
    }

    public void testUnionWithOnlyMemberTypesOrOnlyInlineTypes() {
        Schema s = read("<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'>"
                + "<xs:simpleType name='a'><xs:union memberTypes='xs:int'/></xs:simpleType>"
                + "<xs:simpleType name='b'><xs:union><xs:simpleType><xs:restriction base='xs:int'/></xs:simpleType></xs:union></xs:simpleType>"
                + "</xs:schema>");
        Union a = s.getTopLevelSimpleTypes().get("a").getUnion();
        assertEquals(List.of("xs:int"), a.getMemberTypes());
        assertTrue(a.getSimpleTypes().isEmpty());
        assertEquals(List.of("xs:int"), a.getAllMemberTypes());
        Union b = s.getTopLevelSimpleTypes().get("b").getUnion();
        assertTrue(b.getMemberTypes().isEmpty());
        assertEquals(1, b.getSimpleTypes().size());
        assertEquals(1, b.getAllMemberTypes().size());
    }

    public void testNamedGroupsAndGroupRefs() {
        Group contact = schema.getGroups().get("contact");
        assertEquals("contact", contact.getName());
        assertNotNull(contact.getChoice());
        assertNull(contact.getSequence());
        assertEquals(2, contact.getChoice().getOrderedElements().size());
        assertFalse(contact.getChoice().isEmpty());

        Group names = schema.getGroups().get("names");
        assertNotNull(names.getSequence());
        assertNull(names.getChoice());

        Sequence partySequence = schema.getTopLevelComplexTypes().get("party").getSequence();
        List<?> particles = partySequence.getOrderedElements();
        assertEquals(3, particles.size());
        Group namesRef = (Group) particles.get(0);
        assertEquals("tns:names", namesRef.getRef());
        assertNull(namesRef.getName());
        Group contactRef = (Group) particles.get(1);
        assertEquals("tns:contact", contactRef.getRef());
        assertEquals("unbounded", contactRef.getMaxOccurs());
        assertTrue(partySequence.hasAny());
        assertFalse(names.getSequence().hasAny());
    }

    public void testAttributeGroups() {
        AttributeGroup audit = schema.getAttributeGroups().get("audit");
        assertEquals("audit", audit.getName());
        assertNull(audit.getRef());
        assertEquals(List.of("created", "by"), audit.getAttributes().stream().map(a -> a.getName()).toList());
        assertNotNull(audit.getAnyAttribute());
        assertEquals("##other", audit.getAnyAttribute().getNamespace());
        assertEquals("lax", audit.getAnyAttribute().getProcessContents());
    }

    public void testComplexTypeFlagsAndContent() {
        ComplexType party = schema.getTopLevelComplexTypes().get("party");
        assertTrue(party.isAbstractValue());
        assertTrue(party.isMixed());
        assertNotNull(party.getAnyAttribute());
        assertEquals(List.of("a party"), documentation(party.getAnnotation()));
        assertEquals("party", party.getNameOrOwnerName());
        assertNull(party.getOwner());

        ComplexType person = schema.getTopLevelComplexTypes().get("person");
        assertFalse(person.isAbstractValue());
        assertFalse(person.isMixed());
        assertNull(person.getAnyAttribute());
        Extension extension = person.getComplexContent().getExtension();
        assertEquals("tns:party", extension.getBaseType());
        Choice choice = extension.getChoice();
        assertNotNull(choice);
        assertEquals(2, choice.getOrderedElements().size());
        assertNull(extension.getSequence());

        Restriction restriction = schema.getTopLevelComplexTypes().get("company").getComplexContent().getRestriction();
        assertEquals("tns:party", restriction.getBaseType());
        assertNotNull(restriction.getSequence());
        assertEquals(1, restriction.getAttributes().size());
        assertEquals("system", restriction.getAttributes().get(0).getFixed());
    }

    public void testAnonymousComplexTypeAndEmptyChoice() {
        Element inline = schema.getTopLevelElements().get("inline");
        ComplexType type = inline.getComplexType();
        assertNotNull(type);
        assertNull(type.getName());
        assertTrue(type.getChoice().isEmpty());
    }

    public void testElementAttributes() {
        Element person = schema.getTopLevelElements().get("person");
        assertEquals("tns:party", person.getSubstitutionGroup());
        assertTrue(person.isNillable());
        assertEquals(List.of("a person"), documentation(person.getAnnotation()));
        assertNull(person.getFixed());
        assertFalse(person.isSetDefaultValue());

        Element party = schema.getTopLevelElements().get("party");
        assertNull(party.getSubstitutionGroup());
        assertFalse(party.isNillable());

        Element version = schema.getTopLevelElements().get("version");
        assertEquals("1.0", version.getFixed());
        assertFalse(version.isSetDefaultValue());
        assertNull(version.getAnnotation());

        Element colour = schema.getTopLevelElements().get("colour");
        assertTrue(colour.isSetDefaultValue());
        assertEquals("red", colour.getDefaultValue());
        assertNull(colour.getFixed());
    }

    /** Groups and attribute groups found through included and imported schemas. */
    public void testLookupThroughIncludesAndImports() {
        schema.getIncludes().get(0).setSchema(read(INCLUDED));
        schema.getImports().get(0).setSchema(read(OTHER));

        assertSame(schema.getGroups().get("contact"), schema.getGroup(TNS, "contact"));
        assertSame(schema.getAttributeGroups().get("audit"), schema.getAttributeGroup(TNS, "audit"));

        Group address = schema.getGroup(TNS, "address");
        assertNotNull("group from the included schema", address);
        assertNotNull(address.getAll());
        AttributeGroup ids = schema.getAttributeGroup(TNS, "ids");
        assertNotNull("attribute group from the included schema", ids);
        assertEquals("id", ids.getAttributes().get(0).getName());

        assertNotNull("group from the imported schema", schema.getGroup("urn:other", "extra"));
        assertNotNull("attribute group from the imported schema", schema.getAttributeGroup("urn:other", "flags"));

        assertNull(schema.getGroup(TNS, "missing"));
        assertNull(schema.getAttributeGroup(TNS, "missing"));
        assertNull(schema.getGroup("urn:unknown", "contact"));
        assertNull(schema.getAttributeGroup("urn:unknown", "audit"));
    }
}
