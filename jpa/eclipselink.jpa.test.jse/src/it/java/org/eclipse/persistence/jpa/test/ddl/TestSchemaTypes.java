/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.jpa.test.ddl;

import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;

import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.tools.schemaframework.SchemaManager;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The attributes that Persistence 4.0 added to the schema generation: the type of a table and of an index, the indexing method
 * and further comments. Types and indexing methods are native SQL, so most of the tests only look at the script.
 */
@RunWith(EmfRunner.class)
public class TestSchemaTypes {

    @Emf(name = "SchemaTypes", createTables = DDLGen.NONE, classes = { Typed.class, TypedTarget.class })
    private EntityManagerFactory emf;

    @Emf(name = "XmlSchemaTypes", createTables = DDLGen.NONE, mappingFiles = "META-INF/schema-types.xml",
            classes = { XmlTyped.class, XmlTypedTarget.class })
    private EntityManagerFactory xmlEmf;

    @Emf(name = "SchemaComments", createTables = DDLGen.DROP_CREATE, classes = { Commented.class, CommentedTarget.class })
    private EntityManagerFactory commentEmf;

    @Emf(name = "XmlSchemaComments", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/schema-types-comments.xml",
            classes = { XmlCommented.class, XmlCommentedTarget.class })
    private EntityManagerFactory xmlCommentEmf;

    @Test
    public void annotationTypes() {
        assertTypes(emf, "TYP");
    }

    @Test
    public void mappingFileTypes() {
        assertTypes(xmlEmf, "XTYP");
    }

    @Test
    public void annotationComments() {
        assertComments(commentEmf, "CMT");
    }

    @Test
    public void mappingFileComments() {
        assertComments(xmlCommentEmf, "XCMT");
    }

    @Test
    public void databaseCreatesTheTypes() {
        Assume.assumeTrue(session(emf).getPlatform().isH2());
        for (EntityManagerFactory factory : List.of(emf, xmlEmf)) {
            String prefix = factory == emf ? "TYP" : "XTYP";
            new SchemaManager(session(factory)).createDefaultTables(true);
            assertEquals("GLOBAL TEMPORARY", factory.<Object>callInTransaction(em -> em.createNativeQuery(
                    "SELECT TABLE_TYPE FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = '" + prefix + "_SECOND'").getSingleResult()));
        }
    }

    private static void assertTypes(EntityManagerFactory factory, String prefix) {
        assertStatement(factory, "CREATE CACHED TABLE " + prefix + "_MAIN .*");
        assertStatement(factory, "CREATE GLOBAL TEMPORARY TABLE " + prefix + "_SECOND .*");
        assertStatement(factory, "CREATE CACHED TABLE " + prefix + "_JOINED .*");
        assertStatement(factory, "CREATE CACHED TABLE " + prefix + "_SCORES .*");
        assertStatement(factory, "CREATE TABLE " + prefix + "_TARGET .*");
        assertStatement(factory, "CREATE HASH INDEX " + prefix + "_IDX_TYPE ON .*");
        assertStatement(factory, "CREATE UNIQUE INDEX " + prefix + "_IDX_UNIQUE ON .*");
        for (String table : List.of("JOINED", "SCORES", "IDS")) {
            assertStatement(factory, "CREATE HASH INDEX " + prefix + "_IDX_" + table + " ON " + prefix + "_" + table + " .*");
        }
        boolean after = session(factory).getPlatform().shouldPrintIndexUsingAfterColumns();
        assertStatement(factory, "CREATE UNIQUE INDEX " + prefix + "_IDX_USING ON .*"
                + (after ? " \\(TITLE, CODE\\) USING BTREE" : " USING BTREE \\(TITLE, CODE\\)") + " /\\* O index \\*/");
    }

    private static void assertComments(EntityManagerFactory factory, String prefix) {
        assertColumn(factory, prefix + "_MAIN", "KIND", "discriminator");
        assertColumn(factory, prefix + "_SECOND", "SECOND_ID", "key column");
        assertColumn(factory, prefix + "_JOINED", "LINK_POS", "order");
        assertStatement(factory, "/\\* C collection \\*/ CREATE TABLE " + prefix + "_SCORES .*");
        assertColumn(factory, prefix + "_SCORES", "SCORE_KEY", "map key");
        assertColumn(factory, prefix + "_RATES", "RATE_KEY", "map key join");
    }

    private static void assertColumn(EntityManagerFactory factory, String table, String column, String comment) {
        assertStatement(factory, ".*CREATE TABLE " + table + " .*\\b" + column + " [^,]*/\\* C " + comment + " \\*/.*");
    }

    private static void assertStatement(EntityManagerFactory factory, String regex) {
        StringWriter writer = new StringWriter();
        SchemaManager schemaManager = new SchemaManager(session(factory));
        schemaManager.outputCreateDDLToWriter(writer);
        schemaManager.createDefaultTables(true);
        List<String> statements = writer.toString().replaceAll("[ \\t]+", " ").lines().map(String::strip).toList();
        assertTrue(regex + " in " + String.join("\n", statements),
                statements.stream().anyMatch(Pattern.compile(regex + "(;| go)?").asMatchPredicate()));
    }

    private static DatabaseSessionImpl session(EntityManagerFactory factory) {
        return (DatabaseSessionImpl) factory.unwrap(JpaEntityManagerFactory.class).getDatabaseSession();
    }

    @Entity(name = "SchemaTypesTyped")
    @Table(name = "TYP_MAIN", type = "CACHED", indexes = {
            @Index(name = "TYP_IDX_TYPE", columnList = "CODE", type = "HASH"),
            @Index(name = "TYP_IDX_UNIQUE", columnList = "TITLE", type = "UNIQUE", unique = true),
            @Index(name = "TYP_IDX_USING", columnList = "TITLE, CODE", unique = true, using = "BTREE", options = "/* O index */") })
    @TableGenerator(name = "TYP_GENERATOR", table = "TYP_IDS", pkColumnName = "GEN_NAME", valueColumnName = "GEN_VALUE",
            indexes = @Index(name = "TYP_IDX_IDS", columnList = "GEN_VALUE", type = "HASH"))
    // H2 has no foreign keys on temporary tables. A script has one statement in each line.
    @SecondaryTable(name = "TYP_SECOND", type = "GLOBAL\n    TEMPORARY", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    public static class Typed {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "TYP_GENERATOR")
        private int id;
        private String title;
        private int code;
        @Column(table = "TYP_SECOND")
        private String note;
        @ManyToMany
        @JoinTable(name = "TYP_JOINED", type = "CACHED", joinColumns = @JoinColumn(name = "OWNER_ID"),
                indexes = @Index(name = "TYP_IDX_JOINED", columnList = "OWNER_ID", type = "HASH"))
        private List<TypedTarget> links;
        @ElementCollection
        @CollectionTable(name = "TYP_SCORES", type = "CACHED", joinColumns = @JoinColumn(name = "OWNER_ID"),
                indexes = @Index(name = "TYP_IDX_SCORES", columnList = "OWNER_ID", type = "HASH"))
        private List<Integer> scores;
    }

    @Entity(name = "SchemaTypesTarget")
    @Table(name = "TYP_TARGET")
    public static class TypedTarget {
        @Id
        private int id;
    }

    @Entity(name = "CmtMain")
    @Table(name = "CMT_MAIN")
    @SecondaryTable(name = "CMT_SECOND", pkJoinColumns = @PrimaryKeyJoinColumn(name = "SECOND_ID", comment = "C key column"))
    @Inheritance
    @DiscriminatorColumn(name = "KIND", comment = "C discriminator")
    public static class Commented {
        @Id
        private int id;
        @Column(table = "CMT_SECOND")
        private String note;
        @ManyToMany
        @JoinTable(name = "CMT_JOINED")
        @OrderColumn(name = "LINK_POS", comment = "C order")
        private List<CommentedTarget> links;
        @ElementCollection
        @CollectionTable(name = "CMT_SCORES", comment = "C collection")
        @MapKeyColumn(name = "SCORE_KEY", comment = "C map key")
        private Map<String, Integer> scores;
        @ElementCollection
        @CollectionTable(name = "CMT_RATES")
        @MapKeyJoinColumn(name = "RATE_KEY", comment = "C map key join")
        private Map<CommentedTarget, Integer> rates;
    }

    @Entity(name = "CmtTarget")
    @Table(name = "CMT_TARGET")
    public static class CommentedTarget {
        @Id
        private int id;
    }

    public static class XmlTyped {
        private int id;
        private String title;
        private int code;
        private String note;
        private List<XmlTypedTarget> links;
        private List<Integer> scores;
    }

    public static class XmlTypedTarget {
        private int id;
    }

    public static class XmlCommented {
        private int id;
        private String note;
        private List<XmlCommentedTarget> links;
        private Map<String, Integer> scores;
        private Map<XmlCommentedTarget, Integer> rates;
    }

    public static class XmlCommentedTarget {
        private int id;
    }
}
