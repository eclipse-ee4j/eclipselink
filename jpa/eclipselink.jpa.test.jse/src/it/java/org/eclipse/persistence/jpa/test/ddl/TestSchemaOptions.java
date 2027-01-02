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

import jakarta.persistence.CheckConstraint;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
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
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;
import jakarta.persistence.UniqueConstraint;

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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The comments and the options of the mapping get into the generated schema. The options are SQL comments here, so that every
 * database accepts them.
 */
@RunWith(EmfRunner.class)
public class TestSchemaOptions {

    @Emf(name = "SchemaOptions", createTables = DDLGen.DROP_CREATE, classes = { Main.class, Target.class, Counted.class })
    private EntityManagerFactory emf;

    @Emf(name = "XmlSchemaOptions", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/schema-options.xml",
            classes = { XmlMain.class, XmlTarget.class, XmlCounted.class })
    private EntityManagerFactory xmlEmf;

    @Emf(name = "EclipseLinkXmlSchemaOptions", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/eclipselink-schema-options.xml",
            classes = { XmlMain.class, XmlTarget.class, XmlCounted.class })
    private EntityManagerFactory eclipseLinkXmlEmf;

    @Test
    public void annotations() {
        assertSchema(emf, "OPT");
    }

    @Test
    public void mappingFile() {
        assertSchema(xmlEmf, "XOPT");
    }

    @Test
    public void eclipseLinkMappingFile() {
        assertSchema(eclipseLinkXmlEmf, "EOPT");
    }

    @Test
    public void sequence() {
        Assume.assumeTrue(session(emf).getPlatform().supportsSequenceObjects());
        assertStatement(emf, "CREATE SEQUENCE OPT_SEQ .*/\\* O sequence \\*/");
        assertStatement(xmlEmf, "CREATE SEQUENCE XOPT_SEQ .*/\\* O sequence \\*/");
    }

    @Test
    public void databaseAcceptsTheSchema() {
        Main main = new Main();
        main.title = "a";
        main.note = "b";
        main.scores = Map.of("k", 1);
        emf.runInTransaction(em -> em.persist(main));
        assertEquals("b", emf.<String>callInTransaction(em -> em.find(Main.class, main.id).note));
        assertNotNull(xmlEmf.<Object>callInTransaction(em -> {
            XmlCounted counted = new XmlCounted();
            em.persist(counted);
            return counted.id;
        }));
    }

    // Each statement is one line of a script.
    @Test
    public void commentOfSeveralLines() {
        assertStatement(xmlEmf, ".*NOTE [^,]*/\\* C note in two lines \\*/.*");
    }

    @Test
    public void secondPrecision() {
        assertEquals(3, session(xmlEmf).getDescriptor(XmlMain.class).getFields().stream()
                .filter(field -> field.getName().equals("CHANGED")).findFirst().orElseThrow().getSecondPrecision());
    }

    @Test
    public void noEmptyComments() {
        assertFalse(script(emf), script(emf).contains("/* */"));
    }

    private static void assertSchema(EntityManagerFactory factory, String prefix) {
        assertStatement(factory, "/\\* C table \\*/ CREATE TABLE " + prefix + "_MAIN .*/\\* O table \\*/.*");
        assertColumn(factory, prefix + "_MAIN", "TITLE", "column", true);
        assertColumn(factory, prefix + "_MAIN", "KIND", "discriminator", false);
        assertColumn(factory, prefix + "_MAIN", "TARGET_ID", "join column", true);
        assertStatement(factory, "/\\* C secondary \\*/ CREATE TABLE " + prefix + "_SECOND .*/\\* O secondary \\*/.*");
        assertColumn(factory, prefix + "_SECOND", "SECOND_ID", "key column", false);
        assertStatement(factory, "/\\* C joined \\*/ CREATE TABLE " + prefix + "_JOINED .*/\\* O joined \\*/.*");
        assertColumn(factory, prefix + "_JOINED", "SOURCE_ID", "source", true);
        assertColumn(factory, prefix + "_JOINED", "LINK_ID", "link", true);
        assertColumn(factory, prefix + "_JOINED", "LINK_POS", "order", false);
        assertStatement(factory, ".*CREATE TABLE " + prefix + "_SCORES .*/\\* O collection \\*/.*");
        assertColumn(factory, prefix + "_SCORES", "OWNER_ID", "owner", true);
        assertColumn(factory, prefix + "_SCORES", "SCORE_KEY", "map key", false);
        assertColumn(factory, prefix + "_RATES", "RATE_KEY", "map key join", false);
        assertStatement(factory, ".*CREATE TABLE " + prefix + "_GEN .*/\\* O generator \\*/.*");
        assertStatement(factory, ".*CHECK \\(CODE >= 0\\) /\\* O check \\*/.*");
        assertStatement(factory, "CREATE INDEX " + prefix + "_IDX .*\\) /\\* O index \\*/");
        // Either in the table or added to it
        assertStatement(factory, ".*UNIQUE \\(TITLE, CODE\\) /\\* O unique \\*/.*");
        if (session(factory).getPlatform().supportsForeignKeyConstraints()) {
            assertStatement(factory, ".*FOREIGN KEY \\(TARGET_ID\\).*/\\* O foreign key \\*/.*");
        }
    }

    private static void assertColumn(EntityManagerFactory factory, String table, String column, String name, boolean comment) {
        assertStatement(factory, ".*CREATE TABLE " + table + " .*\\b" + column + " [^,]*/\\* O " + name + " \\*/"
                + (comment ? " /\\* C " + name + " \\*/" : "") + ".*");
    }

    private static void assertStatement(EntityManagerFactory factory, String regex) {
        List<String> statements = script(factory).lines().map(String::strip).toList();
        assertTrue(regex + " in " + String.join("\n", statements),
                statements.stream().anyMatch(Pattern.compile(regex + "(;| go)?").asMatchPredicate()));
    }

    private static DatabaseSessionImpl session(EntityManagerFactory factory) {
        return (DatabaseSessionImpl) factory.unwrap(JpaEntityManagerFactory.class).getDatabaseSession();
    }

    private static String script(EntityManagerFactory factory) {
        StringWriter writer = new StringWriter();
        SchemaManager schemaManager = new SchemaManager(session(factory));
        schemaManager.outputCreateDDLToWriter(writer);
        schemaManager.createDefaultTables(true);
        return writer.toString().replaceAll("[ \\t]+", " ");
    }

    @Entity(name = "SchemaOptionsMain")
    @Table(name = "OPT_MAIN", comment = "C table", options = "/* O table */",
            check = @CheckConstraint(constraint = "CODE >= 0", options = "/* O check */"),
            indexes = @Index(name = "OPT_IDX", columnList = "CODE", options = "/* O index */"),
            uniqueConstraints = @UniqueConstraint(name = "OPT_UNQ", columnNames = { "TITLE", "CODE" }, options = "/* O unique */"))
    @SecondaryTable(name = "OPT_SECOND", comment = "C secondary", options = "/* O secondary */",
            pkJoinColumns = @PrimaryKeyJoinColumn(name = "SECOND_ID", options = "/* O key column */"))
    @Inheritance
    @DiscriminatorColumn(name = "KIND", options = "/* O discriminator */")
    public static class Main {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "OPT_SEQUENCE")
        @SequenceGenerator(name = "OPT_SEQUENCE", sequenceName = "OPT_SEQ", options = "/* O sequence */")
        private int id;
        @Column(nullable = false, comment = "C column", options = "/* O column */")
        private String title;
        private int code;
        @Column(table = "OPT_SECOND")
        private String note;
        @ManyToOne
        @JoinColumn(name = "TARGET_ID", comment = "C join column", options = "/* O join column */",
                foreignKey = @ForeignKey(name = "OPT_FK", options = "/* O foreign key */"))
        private Target target;
        @ManyToMany
        @JoinTable(name = "OPT_JOINED", comment = "C joined", options = "/* O joined */",
                joinColumns = @JoinColumn(name = "SOURCE_ID", comment = "C source", options = "/* O source */"),
                inverseJoinColumns = @JoinColumn(name = "LINK_ID", comment = "C link", options = "/* O link */"))
        @OrderColumn(name = "LINK_POS", options = "/* O order */")
        private List<Target> links;
        @ElementCollection
        @CollectionTable(name = "OPT_SCORES", options = "/* O collection */",
                joinColumns = @JoinColumn(name = "OWNER_ID", comment = "C owner", options = "/* O owner */"))
        @MapKeyColumn(name = "SCORE_KEY", options = "/* O map key */")
        @Column(name = "SCORE")
        private Map<String, Integer> scores;
        @ElementCollection
        @CollectionTable(name = "OPT_RATES")
        @MapKeyJoinColumn(name = "RATE_KEY", options = "/* O map key join */")
        @Column(name = "RATE")
        private Map<Target, Integer> rates;
    }

    @Entity(name = "SchemaOptionsTarget")
    @Table(name = "OPT_TARGET")
    public static class Target {
        @Id
        private int id;
    }

    @Entity(name = "SchemaOptionsCounted")
    @Table(name = "OPT_COUNTED")
    public static class Counted {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE, generator = "OPT_GENERATOR")
        @TableGenerator(name = "OPT_GENERATOR", table = "OPT_GEN", options = "/* O generator */")
        private int id;
    }

    public static class XmlMain {
        private int id;
        private String title;
        private int code;
        private java.time.LocalDateTime changed;
        private String note;
        private XmlTarget target;
        private List<XmlTarget> links;
        private Map<String, Integer> scores;
        private Map<XmlTarget, Integer> rates;
    }

    public static class XmlTarget {
        private int id;
    }

    public static class XmlCounted {
        private int id;
    }
}
