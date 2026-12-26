/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2018, 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.modelgen;

import org.eclipse.persistence.internal.jpa.modelgen.CanonicalModelProperties;
import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Tests for the additions of Jakarta Persistence 3.2.
 */
public class TestProcessor32 extends ProcessorTestBase {

    @Test
    public void testAnnotationProcessing() throws Exception {
        String output = testEntity("org.foo.MyEnt", ENTITY, PXML32, OXML32);
        Assert.assertFalse(output.contains("import org.foo"));
        Assert.assertTrue(output.contains("public static volatile EntityType<MyEnt> class_;"));

        Assert.assertTrue(output.contains("public static final String QUERY_FIND_ALL = \"findAll\";"));
        Assert.assertTrue(output.contains("public static final String QUERY_NATIVE_DELETE_ALL = \"native.deleteAll\";"));
        Assert.assertTrue(output.contains("public static final String GRAPH_MY_ENT = \"MyEnt\";"));
        Assert.assertTrue(output.contains("public static final String MAPPING_M_CUSTOM_RESULT = \"m.customResult\";"));

        Assert.assertTrue(output.contains("public static volatile TypedQueryReference<ResultClassType> _findById_;"));

        Assert.assertTrue(output.contains("public static volatile EntityGraph<MyEnt> _MyEnt;"));

        Assert.assertTrue(output.contains("public static final String CUSTOM_ATTRIBUTE = \"customAttribute\";"));
    }

    @Test
    public void testReferenceNames() throws Exception {
        TestFO entity = new TestFO("org.names.References", """
                package org.names;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "1view", query = "SELECT r FROM References r", resultClass = References.class)
                @NamedQuery(name = "2view", query = "SELECT r.id FROM References r", resultClass = Integer.class)
                @NamedQuery(name = "-all.\uD842\uDFB7", query = "SELECT r FROM References r", resultClass = References.class)
                @NamedEntityGraph(name = "1view")
                @NamedEntityGraph(name = "2view")
                public class References { @Id int id; }
                """);
        Result result = runProject("referenceNames", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Map<String, String> types = getFieldTypes(result, "org.names.References_");
        String query = "jakarta.persistence.TypedQueryReference<";
        Assert.assertEquals(query + "org.names.References>", types.get("_1view_"));
        Assert.assertEquals(query + "java.lang.Integer>", types.get("_2view_"));
        Assert.assertEquals(query + "org.names.References>", types.get("__all_\uD842\uDFB7_"));
        Assert.assertEquals("jakarta.persistence.EntityGraph<org.names.References>", types.get("_1view"));
        Assert.assertEquals("jakarta.persistence.EntityGraph<org.names.References>", types.get("_2view"));
    }

    @Test
    public void testNameConstants() throws Exception {
        TestFO entity = new TestFO("org.names.Names", """
                package org.names;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "q", query = "SELECT e FROM Names e")
                @NamedQuery(name = "qq", query = "SELECT e FROM Names e")
                @NamedQuery(name = "Names.findAll!", query = "SELECT e FROM Names e")
                public class Names {
                    @Id int n;
                    int nn, id, orderId, customerID, homeURLPath, line2Item, URL, A1;
                }
                """);
        Result result = runProject("nameConstants", getJavacOptions("-Aeclipselink.logging.level.processor=OFF"), List.of(entity), PXML32, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        // There is no constant for URL and A1, because the field of the attribute has the same name.
        Assert.assertEquals(List.of("CUSTOMER_ID = \"customerID\"", "HOME_URLPATH = \"homeURLPath\"", "ID = \"id\"", "LINE2ITEM = \"line2Item\"",
                "N = \"n\"", "NN = \"nn\"", "ORDER_ID = \"orderId\"",
                "QUERY_NAMES_FIND_ALL_ = \"Names.findAll!\"", "QUERY_Q = \"q\"", "QUERY_QQ = \"qq\""),
                getFields(result, "org/names/Names", "public static final String "));
        for (String name : List.of("URL", "A1")) {
            String warning = "The attribute [" + name + "] in the class [org.names.Names] has no name constant";
            Assert.assertEquals(String.join("\n", result.messages), 1, result.messages.stream().filter(m -> m.contains(warning)).count());
        }
        Assert.assertEquals(2, result.messages.stream().filter(m -> m.contains("has no name constant")).count());
    }

    @Test
    public void testNameConstantsWithSupplementaryCharacters() throws Exception {
        // U+20BB7 has no case, U+10428 is the lower case letter of U+10400.
        TestFO entity = new TestFO("org.names.Supplementary", """
                package org.names;
                import jakarta.persistence.*;
                @Entity
                public class Supplementary { @Id int id; int \uD842\uDFB7Code, __Code, \uD801\uDC28Item, a\uD801\uDC00; }
                """);
        Result result = runProject("supplementaryCharacters", getFullJavacOptions(), List.of(entity), PXML32, OXML32);
        Assert.assertTrue(String.join("\n", result.messages), result.success);
        Assert.assertEquals(Stream.of("A_\uD801\uDC00 = \"a\uD801\uDC00\"", "ID = \"id\"", "__CODE = \"__Code\"",
                        "\uD801\uDC00_ITEM = \"\uD801\uDC28Item\"", "\uD842\uDFB7CODE = \"\uD842\uDFB7Code\"").sorted().toList(),
                getFields(result, "org/names/Supplementary", "public static final String "));
    }

    @Test
    public void testNameConstantsClash() throws Exception {
        TestFO entity = new TestFO("org.names.Clash", """
                package org.names;
                import jakarta.persistence.*;
                @Entity
                @NamedQuery(name = "byId", query = "SELECT e FROM Clash e")
                @NamedQuery(name = "byID", query = "SELECT e FROM Clash e")
                @NamedQuery(name = "all", query = "SELECT e FROM Clash e")
                public class Clash { @Id int userId; int userID; int x; int X; int queryAll; }
                """);
        Result result = runProject("nameConstantsClash", getJavacOptions("-Aeclipselink.logging.level.processor=OFF"), List.of(entity), PXML32, OXML32);
        Assert.assertFalse("Compilation must fail", result.success);
        String messages = String.join("\n", result.messages);
        for (String constant : List.of("USER_ID", "X", "QUERY_BY_ID", "QUERY_ALL")) {
            Assert.assertTrue(messages, messages.contains("have the same constant [" + constant + "]"));
        }
        Assert.assertTrue(messages, messages.contains("in the class [org.names.Clash]"));
        Assert.assertTrue(messages, messages.contains("[userId]") && messages.contains("[userID]"));
        Assert.assertFalse(messages, messages.contains("already defined"));
    }

    @Test
    public void testRecordFieldAccess() throws Exception {
        verifyRecords("recordFieldAccess", "@Embeddable", """
                @EmbeddedId public Key id;
                @Embedded public Value value;
                """);
    }

    @Test
    public void testRecordPropertyAccess() throws Exception {
        verifyRecords("recordPropertyAccess", "@Embeddable", """
                private Key id;
                private Value value;
                @EmbeddedId public Key getId() { return id; }
                public void setId(Key id) { this.id = id; }
                @Embedded public Value getValue() { return value; }
                public void setValue(Value value) { this.value = value; }
                """);
    }

    @Test
    public void testRecordExplicitPropertyAccess() throws Exception {
        verifyRecords("recordExplicitPropertyAccess", "@Embeddable @Access(AccessType.PROPERTY)", """
                @EmbeddedId public Key id;
                @Embedded public Value value;
                """);
    }

    @Test
    public void testRecordAsEntity() throws Exception {
        TestFO entity = new TestFO("org.records.EntityRecord",
                "package org.records; import jakarta.persistence.*; @Entity public record EntityRecord(@Id int id, String name) {}");
        TestFO mappedSuperclass = new TestFO("org.records.SuperRecord",
                "package org.records; import jakarta.persistence.*; @MappedSuperclass public record SuperRecord(int number) {}");
        TestFO entityClass = new TestFO("org.records.EntityClass",
                "package org.records; import jakarta.persistence.*; @Entity public class EntityClass { @Id int id; }");
        Result result = runProject("recordAsEntity", getJavacOptions(), List.of(entity, mappedSuperclass, entityClass), PXML32, OXML32);
        Assert.assertTrue("A warning must not fail the compilation", result.success);
        List<String> warnings = result.messages.stream().filter(message -> message.contains("The record [")).toList();
        Assert.assertEquals(warnings.toString(), 2, warnings.size());
        Assert.assertTrue(warnings.toString(), warnings.stream().anyMatch(message -> message.contains("[org.records.EntityRecord] is used as an entity.")));
        Assert.assertTrue(warnings.toString(), warnings.stream().anyMatch(message -> message.contains("[org.records.SuperRecord] is used as a mapped superclass")));
    }

    /**
     * The components, and nothing else, are the attributes of a record with any access type.
     */
    private void verifyRecords(String name, String annotations, String ownerBody) throws Exception {
        String header = "package org.records; import jakarta.persistence.*;\n";
        Result result = runProject(name, getJavacOptions("-Aeclipselink.logging.level.processor=OFF"), List.of(
                new TestFO("org.records.Owner", header + "@Entity public class Owner {" + ownerBody + "}"),
                new TestFO("org.records.Key", header + annotations + " public record Key(int number, String code) {}"),
                new TestFO("org.records.Value", header + annotations + """
                         public record Value(@Column(name = "XX") int x, @ManyToOne Owner parent, @Transient String skipped, String getName,
                                @ElementCollection java.util.List<String> tags,
                                @Access(AccessType.FIELD) long byField, @Access(AccessType.PROPERTY) long byProperty) {
                            public static int count;
                            public Value x(int x) { return this; }
                            public String skipped() { return skipped; }
                            public String getOther() { return ""; }
                            public boolean isEmpty() { return true; }
                        }
                        """)), PXML32, OXML32);
        Assert.assertTrue("Compilation failed", result.success);
        Assert.assertEquals(List.of("EmbeddableType<Key> class_", "SingularAttribute<Key, Integer> number", "SingularAttribute<Key, String> code"),
                getFields(result, "Key"));
        Assert.assertEquals(List.of("EmbeddableType<Value> class_", "ListAttribute<Value, String> tags", "SingularAttribute<Value, Integer> x",
                "SingularAttribute<Value, Long> byField", "SingularAttribute<Value, Long> byProperty", "SingularAttribute<Value, Owner> parent",
                "SingularAttribute<Value, String> getName"), getFields(result, "Value"));
    }

    private static List<String> getFields(Result result, String entity) throws IOException {
        String prefix = "public static volatile ";
        try (Stream<String> lines = Files.lines(result.srcOut.toPath().resolve("org/records/" + entity + "_.java"))) {
            return lines.map(String::trim).filter(line -> line.startsWith(prefix))
                    .map(line -> line.substring(prefix.length(), line.length() - 1)).sorted().toList();
        }
    }

    private String testEntity(String name, String template, String pxml, String oxml) throws Exception {
        TestFO entity = new TestFO(name,
                template.replace("$PKG", name.substring(0, name.lastIndexOf('.')))
                        .replace("$NAME", name.substring(name.lastIndexOf('.') + 1)));
        Result result = runProject(name.replace('.', '_'),
                getJavacOptions("-A" + CanonicalModelProperties.CANONICAL_MODEL_GENERATE_GENERATED + "=false",
                        "-Aeclipselink.logging.level.processor=OFF"),
                Arrays.asList(entity), pxml, oxml);

        File outputFile = new File(result.srcOut, name.replace('.', '/') + "_.java");
        Assert.assertTrue("Model file not generated", outputFile.exists());
        Assert.assertTrue(Files.lines(outputFile.toPath()).noneMatch(s -> s.contains("Generated")));
        Assert.assertTrue("Compilation failed", result.success);
        return Files.readString(outputFile.toPath());
    }

    private static final String ENTITY =
            """
                package $PKG;
                import jakarta.persistence.Entity;
                import jakarta.persistence.Id;
                import jakarta.persistence.NamedEntityGraph;
                import jakarta.persistence.NamedNativeQuery;
                import jakarta.persistence.NamedQuery;
                import jakarta.persistence.SqlResultSetMapping;
                @Entity
                @NamedQuery(name = "findAll", query="select xy from $NAME xy")
                @NamedQuery(name = "findById", query="select xy from $NAME xy WHERE xy.id = :id", resultClass = ResultClassType.class)
                @NamedNativeQuery(name = "native.deleteAll", query = "DELETE FROM $NAME")
                @NamedNativeQuery(name = "native.deleteById", query = "DELETE FROM $NAME WHERE id = ?1", resultClass = ResultClassType.class)
                @NamedEntityGraph
                @SqlResultSetMapping(name = "m.customResult")
                public class $NAME {
                    @Id
                    public int id;
                    public int customAttribute;
                    public $NAME() {}
                    public int getCustomAttribute() { return customAttribute; }
                    public int setCustomAttribute(int customAttribute) { this.customAttribute = customAttribute; }
                    interface A {}
                };
                class ResultClassType {}
                """;

}
