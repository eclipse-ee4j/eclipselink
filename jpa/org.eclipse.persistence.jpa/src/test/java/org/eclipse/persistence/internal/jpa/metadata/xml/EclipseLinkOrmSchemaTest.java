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
//     12/29/2026-6.0 Doug Clarke
//       - #3498: Tests for eclipselink_orm_6_0.xsd,
//         developed with assistance from Claude Code (Anthropic), per the Eclipse Foundation generative AI policy.
package org.eclipse.persistence.internal.jpa.metadata.xml;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EntityAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.MappedSuperclassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.mappings.BasicAccessor;
import org.eclipse.persistence.internal.jpa.metadata.listeners.EntityListenerMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.ConstructorResultMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedQueryMetadata;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the EclipseLink 6.0 mapping file schema, {@code eclipselink_orm_6_0.xsd}.
 */
public class EclipseLinkOrmSchemaTest {

    private static final String NAMESPACE = XMLEntityMappingsReader.ECLIPSELINK_ORM_NAMESPACE;
    private static final String ORM_NAMESPACE = XMLEntityMappingsReader.ORM_4_0_NAMESPACE;
    private static final Map<String, String> VALIDATE = Map.of(PersistenceUnitProperties.ORM_SCHEMA_VALIDATION, "true");
    private static final Map<String, String> NO_VALIDATE = Map.of();

    /** Every version an EclipseLink mapping file schema has been published for. */
    static Stream<String> publishedVersions() {
        return Stream.of("1.0", "1.1", "1.2", "2.0", "2.1", "2.2", "2.3", "2.4", "2.5", "3.0", "3.1", "3.2", "5.0", "6.0");
    }

    private static String eclipseLinkFile(String version, String body) {
        String schemaFile = version == null ? "eclipselink_orm_6_0.xsd" : "eclipselink_orm_" + version.replace('.', '_') + ".xsd";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<entity-mappings xmlns=\"" + NAMESPACE + "\"\n"
                + "    xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"\n"
                + "    xsi:schemaLocation=\"" + NAMESPACE + " http://www.eclipse.org/eclipselink/xsds/" + schemaFile + "\""
                + (version == null ? "" : " version=\"" + version + "\"") + ">\n"
                + body
                + "</entity-mappings>\n";
    }

    private static XMLEntityMappings read(String xml, Map<String, String> properties) {
        return XMLEntityMappingsReader.read("eclipselink-orm.xml", new StringReader(xml), EclipseLinkOrmSchemaTest.class.getClassLoader(), properties);
    }

    private static void validate(Schema schema, String xml) throws SAXException, IOException {
        schema.newValidator().validate(new StreamSource(new StringReader(xml)));
    }

    private static String write(XMLEntityMappings mappings) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        XMLEntityMappingsWriter.write(mappings, output);
        return output.toString(StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------------------------------------
    // The schema itself

    @Test
    public void testCurrentSchemaIsSixPointZero() throws Exception {
        assertEquals("org/eclipse/persistence/jpa/eclipselink_orm_6_0.xsd", XMLEntityMappingsReader.ECLIPSELINK_ORM_XSD);
        assertNotNull(XMLEntityMappingsReader.getEclipseLinkOrmSchema());

        Element root = parse(XMLEntityMappingsReader.ECLIPSELINK_ORM_XSD);
        assertEquals(NAMESPACE, root.getAttribute("targetNamespace"));
        assertEquals("6.0", root.getAttribute("version"));

        assertEquals(publishedVersions().toList(), enumeration(root, "supported-versions-type"));
        Element version = findAttribute(root, "version");
        assertEquals("6.0", version.getAttribute("default"));
        assertEquals("optional", version.getAttribute("use"));
    }

    @Test
    public void testFiveZeroSchemaIsStillShipped() throws Exception {
        // Files and tools that point at the 5.0 schema by its resource name keep working.
        Element root = parse("org/eclipse/persistence/jpa/eclipselink_orm_5_0.xsd");
        assertEquals("5.0", root.getAttribute("version"));
    }

    @Test
    public void testSixZeroIsSupersetOfFiveZero() throws Exception {
        // Every type, element and attribute of the 5.0 schema is still in the 6.0 schema with the same type,
        // so every document that is valid against 5.0 is valid against 6.0.
        Map<String, List<String>> five = SchemaOutline.of(parse("org/eclipse/persistence/jpa/eclipselink_orm_5_0.xsd"));
        Map<String, List<String>> six = SchemaOutline.of(parse(XMLEntityMappingsReader.ECLIPSELINK_ORM_XSD));
        for (Map.Entry<String, List<String>> type : five.entrySet()) {
            List<String> sixType = six.get(type.getKey());
            assertNotNull(sixType, () -> type.getKey() + " is missing from the 6.0 schema");
            for (String item : type.getValue()) {
                if (item.startsWith("attribute version ")) {
                    continue; // the default changes from 5.0 to 6.0
                }
                assertTrue(sixType.contains(item), () -> type.getKey() + ": " + item + " is missing from the 6.0 schema");
            }
        }
    }

    @Test
    public void testHasEveryJakartaPersistenceFourZeroAddition() throws Exception {
        // Each element and attribute that orm_4_0.xsd adds to orm_3_2.xsd is in the 6.0 schema.
        Map<String, List<String>> orm32 = SchemaOutline.of(parse(XMLEntityMappingsReader.ORM_3_2_XSD));
        Map<String, List<String>> orm40 = SchemaOutline.of(parse(XMLEntityMappingsReader.ORM_4_0_XSD));
        Map<String, List<String>> six = SchemaOutline.of(parse(XMLEntityMappingsReader.ECLIPSELINK_ORM_XSD));
        int checked = 0;
        for (Map.Entry<String, List<String>> type : orm40.entrySet()) {
            if (type.getKey().equals("complexType embeddable-attributes")) {
                continue; // EclipseLink embeddables use the attributes type
            }
            List<String> before = orm32.getOrDefault(type.getKey(), List.of());
            for (String item : type.getValue()) {
                if (before.contains(item) || item.startsWith("attribute version ")) {
                    continue;
                }
                checked++;
                List<String> sixType = six.get(type.getKey());
                assertNotNull(sixType, () -> type.getKey() + " is missing from the 6.0 schema");
                assertTrue(sixType.stream().anyMatch(s -> sameItem(s, item)),
                        () -> type.getKey() + ": " + item + " is missing from the 6.0 schema");
            }
        }
        assertTrue(checked > 40, "expected the orm_4_0.xsd additions to be checked, found " + checked);
    }

    // EclipseLink lifecycle callbacks keep their own per-event types (orm:pre-persist and so on), so
    // compare names and kinds.
    private static boolean sameItem(String six, String orm) {
        return six.split(" ", 3)[0].equals(orm.split(" ", 3)[0]) && six.split(" ", 3)[1].equals(orm.split(" ", 3)[1]);
    }

    // ---------------------------------------------------------------------------------------------
    // Older files

    @ParameterizedTest
    @MethodSource("publishedVersions")
    public void testEveryPublishedVersionLoadsWithValidation(String version) {
        String xml = eclipseLinkFile(version,
                "  <entity class=\"example.Employee\">\n"
                + "    <table name=\"EMPLOYEE\"/>\n"
                + "    <attributes><id name=\"id\"/><basic name=\"name\"/></attributes>\n"
                + "  </entity>\n");
        XMLEntityMappings mappings = read(xml, VALIDATE);
        assertEquals(version, mappings.getVersion());
        assertEquals("example.Employee", mappings.getEntities().get(0).getClassName());
    }

    @Test
    public void testFileWithoutVersionLoads() {
        String xml = eclipseLinkFile(null, "  <entity class=\"example.Employee\"/>\n");
        // A validating parser applies the schema default, as it applied "5.0" before.
        assertEquals("6.0", read(xml, VALIDATE).getVersion());
        assertNull(read(xml, NO_VALIDATE).getVersion());
        assertEquals(1, read(xml, VALIDATE).getEntities().size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"4.0", "6.1", "7.0", "latest"})
    public void testUnknownVersionIsRejectedWithValidation(String version) {
        String xml = eclipseLinkFile(version, "  <entity class=\"example.Employee\"/>\n");
        assertThrows(ValidationException.class, () -> read(xml, VALIDATE));
        // Without validation the version is not checked, as before.
        assertEquals(version, read(xml, NO_VALIDATE).getVersion());
    }

    @Test
    public void testFiveZeroFileWithEclipseLinkFeaturesLoads() {
        // A 5.0 file using EclipseLink-only elements and the Jakarta Persistence 3.2 elements that 5.0 added.
        String xml = eclipseLinkFile("5.0",
                "  <uuid-generator name=\"uuid\"/>\n"
                + "  <entity class=\"example.Employee\" read-only=\"false\">\n"
                + "    <multitenant/>\n"
                + "    <customizer class=\"example.Customizer\"/>\n"
                + "    <table name=\"EMPLOYEE\" options=\"engine=InnoDB\">\n"
                + "      <comment>employees</comment>\n"
                + "      <check-constraint name=\"CK_SALARY\" constraint=\"SALARY &gt;= 0\"/>\n"
                + "    </table>\n"
                + "    <cache size=\"10\"/>\n"
                + "    <attributes>\n"
                + "      <id name=\"id\"><column name=\"ID\" second-precision=\"3\"/></id>\n"
                + "      <basic-collection name=\"phones\"/>\n"
                + "      <version name=\"version\"/>\n"
                + "      <transformation name=\"period\"><read-transformer method=\"readPeriod\"/></transformation>\n"
                + "    </attributes>\n"
                + "  </entity>\n");
        XMLEntityMappings mappings = read(xml, VALIDATE);
        assertEquals("EMPLOYEE", mappings.getEntities().get(0).getTable().getName());
        assertEquals(1, mappings.getUuidGenerators().size());
    }

    // ---------------------------------------------------------------------------------------------
    // Jakarta Persistence 4.0 elements in an EclipseLink 6.0 file

    private static final String FOUR_ZERO_BODY =
            "  <named-query name=\"top.query\"><query>SELECT e FROM Employee e</query></named-query>\n"
            + "  <named-statement name=\"top.statement\"><statement>DELETE FROM Employee e</statement></named-statement>\n"
            + "  <named-native-statement name=\"top.native\"><statement>DELETE FROM EMPLOYEE</statement>"
            + "<hint name=\"h\" value=\"v\"/></named-native-statement>\n"
            + "  <sql-result-set-mapping name=\"withEntity\">\n"
            + "    <constructor-result target-class=\"example.Summary\">\n"
            + "      <column name=\"TOTAL\"/>\n"
            + "      <entity entity-class=\"example.Employee\"/>\n"
            + "    </constructor-result>\n"
            + "  </sql-result-set-mapping>\n"
            + "  <mapped-superclass class=\"example.Base\">\n"
            + "    <named-native-statement name=\"base.native\"><statement>UPDATE T SET X = 1</statement></named-native-statement>\n"
            + "    <pre-merge method-name=\"baseMerge\"/>\n"
            + "    <pre-upsert method-name=\"basePreUpsert\"/>\n"
            + "    <post-delete method-name=\"basePostDelete\"/>\n"
            + "    <attributes><basic name=\"lastSeen\"><exclude-from-versioning/></basic></attributes>\n"
            + "  </mapped-superclass>\n"
            + "  <entity class=\"example.Employee\">\n"
            + "    <table name=\"EMPLOYEE\" schema=\"HR\" type=\"UNLOGGED\">\n"
            + "      <comment>employees</comment>\n"
            + "      <index name=\"IX_NAME\" column-list=\"NAME\" type=\"BTREE\" using=\"btree\"/>\n"
            + "    </table>\n"
            + "    <secondary-table name=\"EMP_EXTRA\" type=\"TEMPORARY\">\n"
            + "      <primary-key-join-column name=\"ID\"><comment>key</comment>"
            + "<check-constraint constraint=\"ID &gt; 0\"/></primary-key-join-column>\n"
            + "    </secondary-table>\n"
            + "    <inheritance strategy=\"SINGLE_TABLE\"/>\n"
            + "    <discriminator-column name=\"KIND\"><comment>row kind</comment></discriminator-column>\n"
            + "    <named-query name=\"Employee.locked\" result-class=\"example.Employee\">\n"
            + "      <query>SELECT e FROM Employee e</query>\n"
            + "      <lock-mode>PESSIMISTIC_WRITE</lock-mode>\n"
            + "      <lock-scope>EXTENDED</lock-scope>\n"
            + "      <hint name=\"jakarta.persistence.query.timeout\" value=\"10\"/>\n"
            + "      <entity-graph>Employee.withManager</entity-graph>\n"
            + "    </named-query>\n"
            + "    <named-native-query name=\"Employee.native\"><query>SELECT * FROM EMPLOYEE</query></named-native-query>\n"
            + "    <named-statement name=\"Employee.raise\"><statement>UPDATE Employee e SET e.salary = e.salary * 2</statement></named-statement>\n"
            + "    <named-native-statement name=\"Employee.purge\"><statement>DELETE FROM EMPLOYEE</statement></named-native-statement>\n"
            + "    <entity-listeners>\n"
            + "      <entity-listener class=\"example.Listener\">\n"
            + "        <pre-merge method-name=\"listenerMerge\"/>\n"
            + "        <pre-persist method-name=\"listenerPersist\"/>\n"
            + "        <pre-persist method-name=\"listenerPersistOther\"/>\n"
            + "        <post-delete method-name=\"listenerPostDelete\"/>\n"
            + "        <post-load method-name=\"listenerLoad\"/>\n"
            + "        <post-create method-name=\"created\"/>\n"
            + "        <pre-close method-name=\"closing\"/>\n"
            + "      </entity-listener>\n"
            + "    </entity-listeners>\n"
            + "    <pre-merge method-name=\"preMerge\"/>\n"
            + "    <pre-persist method-name=\"prePersist\"/>\n"
            + "    <post-update method-name=\"postUpdate\"/>\n"
            + "    <pre-upsert method-name=\"preUpsert\"/>\n"
            + "    <post-upsert method-name=\"postUpsert\"/>\n"
            + "    <pre-insert method-name=\"preInsert\"/>\n"
            + "    <post-insert method-name=\"postInsert\"/>\n"
            + "    <pre-delete method-name=\"preDelete\"/>\n"
            + "    <post-delete method-name=\"postDelete\"/>\n"
            + "    <post-load method-name=\"postLoad\"/>\n"
            + "    <attributes>\n"
            + "      <id name=\"id\"/>\n"
            + "      <version name=\"version\"/>\n"
            + "      <one-to-many name=\"tasks\">\n"
            + "        <order-column name=\"POS\"><comment>position</comment></order-column>\n"
            + "        <map-key-column name=\"K\"><comment>key</comment><check-constraint constraint=\"K &lt;&gt; ''\"/></map-key-column>\n"
            + "        <join-table name=\"EMP_TASK\" type=\"TEMPORARY\"/>\n"
            + "      </one-to-many>\n"
            + "      <many-to-many name=\"projects\">\n"
            + "        <map-key-join-column name=\"PK\"><comment>key</comment><check-constraint constraint=\"PK &gt; 0\"/></map-key-join-column>\n"
            + "        <exclude-from-versioning/>\n"
            + "      </many-to-many>\n"
            + "      <element-collection name=\"nicknames\">\n"
            + "        <collection-table name=\"NICKNAMES\" type=\"TEMPORARY\">\n"
            + "          <comment>nicknames</comment>\n"
            + "          <join-column name=\"EMP_ID\"/>\n"
            + "          <check-constraint constraint=\"1 = 1\"/>\n"
            + "        </collection-table>\n"
            + "        <exclude-from-versioning/>\n"
            + "      </element-collection>\n"
            + "      <transient name=\"cache\"/>\n"
            + "    </attributes>\n"
            + "  </entity>\n";

    @Test
    public void testExcludeFromVersioningIsPartOfTheMapping() {
        String excluded = "<basic name=\"note\"><exclude-from-versioning/></basic>";
        assertEquals(basic(excluded), basic(excluded));
        assertFalse(basic(excluded).equals(basic("<basic name=\"note\"/>")), "exclude-from-versioning is not compared");
    }

    private static BasicAccessor basic(String element) {
        XMLEntityMappings mappings = read(eclipseLinkFile("6.0", "  <entity class=\"example.Employee\"><attributes>"
                + element + "</attributes></entity>\n"), VALIDATE);
        return mappings.getEntities().get(0).getAttributes().getBasics().get(0);
    }

    @Test
    public void testJakartaPersistenceFourZeroElementsValidate() throws Exception {
        validate(XMLEntityMappingsReader.getEclipseLinkOrmSchema(), eclipseLinkFile("6.0", FOUR_ZERO_BODY));
    }

    @Test
    public void testJakartaPersistenceFourZeroElementsAreNotInFiveZero() throws Exception {
        // The same file was not valid against the 5.0 schema, which is why 6.0 needs a new schema.
        Schema five = XMLEntityMappingsReader.loadLocalSchema("org/eclipse/persistence/jpa/eclipselink_orm_5_0.xsd");
        String xml = eclipseLinkFile("5.0", FOUR_ZERO_BODY);
        assertThrows(SAXException.class, () -> validate(five, xml));
    }

    @Test
    public void testJakartaPersistenceFourZeroElementsAreRead() {
        assertFourZeroMetadata(read(eclipseLinkFile("6.0", FOUR_ZERO_BODY), VALIDATE));
    }

    @Test
    public void testSixZeroFileRoundTrips() throws Exception {
        XMLEntityMappings mappings = read(eclipseLinkFile("6.0", FOUR_ZERO_BODY), VALIDATE);
        String written = write(mappings);

        // The writer names the 6.0 schema and writes the elements in the order the schema requires.
        assertTrue(written.contains(NAMESPACE + " " + XMLEntityMappingsReader.ECLIPSELINK_ORM_XSD), written);
        validate(XMLEntityMappingsReader.getEclipseLinkOrmSchema(), written);

        XMLEntityMappings restored = read(written, VALIDATE);
        assertEquals("6.0", restored.getVersion());
        assertFourZeroMetadata(restored);
    }

    @ParameterizedTest
    @MethodSource("publishedVersions")
    public void testOlderFileRoundTripsAndKeepsItsVersion(String version) throws Exception {
        String xml = eclipseLinkFile(version,
                "  <entity class=\"example.Employee\">\n"
                // Before 6.0 the writer put hint before lock-mode, which no EclipseLink schema allows.
                + "    <named-query name=\"Employee.locked\"><query>SELECT e FROM Employee e</query>"
                + "<lock-mode>PESSIMISTIC_READ</lock-mode><hint name=\"h\" value=\"v\"/></named-query>\n"
                + "    <pre-persist method-name=\"prePersist\"/>\n"
                + "    <post-load method-name=\"postLoad\"/>\n"
                + "    <attributes><id name=\"id\"/><basic name=\"name\"/></attributes>\n"
                + "  </entity>\n");
        String written = write(read(xml, VALIDATE));
        validate(XMLEntityMappingsReader.getEclipseLinkOrmSchema(), written);
        XMLEntityMappings restored = read(written, VALIDATE);
        assertEquals(version, restored.getVersion());
        assertEquals("postLoad", restored.getEntities().get(0).getPostLoad());
        assertEquals("PESSIMISTIC_READ", restored.getEntities().get(0).getNamedQueries().get(0).getLockMode());
        assertEquals("v", restored.getEntities().get(0).getNamedQueries().get(0).getHints().get(0).getValue());
    }

    private static void assertFourZeroMetadata(XMLEntityMappings mappings) {
        assertEquals("DELETE FROM Employee e", mappings.getNamedStatements().get(0).getQuery());
        assertEquals("top.native", mappings.getNamedNativeStatements().get(0).getName());
        assertEquals("DELETE FROM EMPLOYEE", mappings.getNamedNativeStatements().get(0).getQuery());

        ConstructorResultMetadata constructor = mappings.getSqlResultSetMappings().get(0).getConstructorResults().get(0);
        assertEquals("example.Employee", constructor.getEntityResults().get(0).getEntityClassName());

        MappedSuperclassAccessor base = mappings.getMappedSuperclasses().get(0);
        assertEquals("base.native", base.getNamedNativeStatements().get(0).getName());
        assertEquals("baseMerge", base.getPreMerge());
        assertEquals("basePreUpsert", base.getPreUpsert());
        assertEquals("basePostDelete", base.getPostDelete());
        assertTrue(base.getAttributes().getBasics().get(0).isExcludeFromVersioning());

        EntityAccessor employee = mappings.getEntities().get(0);
        NamedQueryMetadata locked = employee.getNamedQueries().get(0);
        assertEquals("PESSIMISTIC_WRITE", locked.getLockMode());
        assertEquals("EXTENDED", locked.getLockScope());
        assertEquals("Employee.withManager", locked.getEntityGraph());
        assertEquals("example.Employee", locked.getResultClassName());
        assertEquals("Employee.raise", employee.getNamedStatements().get(0).getName());
        assertEquals("Employee.purge", employee.getNamedNativeStatements().get(0).getName());

        assertEquals("preMerge", employee.getPreMerge());
        assertEquals("prePersist", employee.getPrePersist());
        assertEquals("postUpdate", employee.getPostUpdate());
        assertEquals("preUpsert", employee.getPreUpsert());
        assertEquals("postUpsert", employee.getPostUpsert());
        assertEquals("preInsert", employee.getPreInsert());
        assertEquals("postInsert", employee.getPostInsert());
        assertEquals("preDelete", employee.getPreDelete());
        assertEquals("postDelete", employee.getPostDelete());
        assertEquals("postLoad", employee.getPostLoad());

        EntityListenerMetadata listener = employee.getEntityListeners().get(0);
        assertEquals(List.of("listenerMerge"), listener.getPreMerge());
        assertEquals(List.of("listenerPersist", "listenerPersistOther"), listener.getPrePersist());
        assertEquals(List.of("listenerPostDelete"), listener.getPostDelete());
        assertEquals(List.of("listenerLoad"), listener.getPostLoad());
        assertEquals(List.of("created"), listener.getPostCreate());
        assertEquals(List.of("closing"), listener.getPreClose());

        assertTrue(employee.getAttributes().getElementCollections().get(0).isExcludeFromVersioning());
        assertTrue(employee.getAttributes().getManyToManys().get(0).isExcludeFromVersioning());
        assertFalse(employee.getAttributes().getOneToManys().get(0).isExcludeFromVersioning());
        assertEquals("HR", employee.getTable().getSchema());
        assertEquals("employees", employee.getTable().getComment());
    }

    // ---------------------------------------------------------------------------------------------
    // The writer order also fixes orm.xml written with the Jakarta Persistence 4.0 project

    @Test
    public void testJakartaPersistenceFourZeroOrderMatchesOrmXsd() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<entity-mappings xmlns=\"" + ORM_NAMESPACE + "\" version=\"4.0\">\n"
                + "  <entity class=\"example.Employee\">\n"
                + "    <named-query name=\"q\"><query>SELECT e FROM Employee e</query></named-query>\n"
                + "    <named-statement name=\"s\"><statement>DELETE FROM Employee e</statement></named-statement>\n"
                + "    <entity-listeners><entity-listener class=\"example.Listener\">\n"
                + "      <pre-merge method-name=\"m\"/><post-load method-name=\"l\"/><post-load method-name=\"l2\"/><post-create method-name=\"c\"/>\n"
                + "    </entity-listener></entity-listeners>\n"
                + "    <pre-merge method-name=\"m\"/><pre-persist method-name=\"p\"/><pre-upsert method-name=\"u\"/>"
                + "<post-delete method-name=\"d\"/><post-load method-name=\"l\"/>\n"
                + "    <attributes><id name=\"id\"/><basic name=\"name\"><exclude-from-versioning/></basic></attributes>\n"
                + "  </entity>\n"
                + "</entity-mappings>\n";
        Schema orm40 = XMLEntityMappingsReader.loadLocalSchema(XMLEntityMappingsReader.ORM_4_0_XSD);
        validate(orm40, xml);
        XMLEntityMappings mappings = XMLEntityMappingsReader.read("orm.xml", new StringReader(xml), new StringReader(xml),
                getClass().getClassLoader(), VALIDATE);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        XMLEntityMappingsReader.getOrm4_0Project().createMarshaller().marshal(mappings, output);
        validate(orm40, output.toString(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers that read the schema documents

    private static Element parse(String resource) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (InputStream input = EclipseLinkOrmSchemaTest.class.getResourceAsStream("/" + resource)) {
            assertNotNull(input, resource);
            return factory.newDocumentBuilder().parse(input).getDocumentElement();
        }
    }

    private static List<String> enumeration(Element root, String simpleType) {
        NodeList types = root.getElementsByTagNameNS(XMLConstants.W3C_XML_SCHEMA_NS_URI, "simpleType");
        for (int i = 0; i < types.getLength(); i++) {
            Element type = (Element) types.item(i);
            if (simpleType.equals(type.getAttribute("name"))) {
                NodeList values = type.getElementsByTagNameNS(XMLConstants.W3C_XML_SCHEMA_NS_URI, "enumeration");
                return java.util.stream.IntStream.range(0, values.getLength())
                        .mapToObj(j -> ((Element) values.item(j)).getAttribute("value")).toList();
            }
        }
        throw new AssertionError(simpleType + " not found");
    }

    private static Element findAttribute(Element root, String name) {
        NodeList attributes = root.getElementsByTagNameNS(XMLConstants.W3C_XML_SCHEMA_NS_URI, "attribute");
        for (int i = 0; i < attributes.getLength(); i++) {
            Element attribute = (Element) attributes.item(i);
            if (name.equals(attribute.getAttribute("name")) && "orm:supported-versions-type".equals(attribute.getAttribute("type"))) {
                return attribute;
            }
        }
        throw new AssertionError(name + " not found");
    }

    /**
     * The elements, attributes and enumeration values of each top-level named type and group of a schema,
     * as "kind name type", in document order.
     */
    private static final class SchemaOutline {
        static Map<String, List<String>> of(Element root) {
            Map<String, List<String>> outline = new java.util.LinkedHashMap<>();
            for (org.w3c.dom.Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element type && !type.getAttribute("name").isEmpty()) {
                    List<String> items = new java.util.ArrayList<>();
                    collect(type, items);
                    outline.put(type.getLocalName() + " " + type.getAttribute("name"), items);
                }
            }
            return outline;
        }

        private static void collect(Element parent, List<String> items) {
            for (org.w3c.dom.Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element child) {
                    switch (child.getLocalName()) {
                        case "annotation":
                            break;
                        case "element":
                        case "attribute":
                            items.add(child.getLocalName() + " " + child.getAttribute("name") + " " + child.getAttribute("type"));
                            collect(child, items);
                            break;
                        case "enumeration":
                            items.add("enumeration " + child.getAttribute("value") + " ");
                            break;
                        default:
                            collect(child, items);
                    }
                }
            }
        }
    }
}
