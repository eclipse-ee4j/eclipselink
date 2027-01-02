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

import java.util.List;
import java.util.Map;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyJoinColumn;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.CascadeOnDelete;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.tools.schemaframework.DefaultTableGenerator;
import org.eclipse.persistence.tools.schemaframework.ForeignKeyConstraint;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A foreign key can be declared within a join column or next to it, on every table that has join columns. Both mapping files
 * use both forms.
 */
@RunWith(EmfRunner.class)
public class TestSchemaJoinColumnForeignKeys {

    @Emf(name = "JoinColumnForeignKeys", createTables = DDLGen.DROP_CREATE, classes = { Source.class, Target.class, Detail.class })
    private EntityManagerFactory emf;

    @Emf(name = "XmlJoinColumnForeignKeys", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/schema-join-column-foreign-keys.xml",
            classes = { XmlSource.class, XmlTarget.class, XmlDetail.class },
            properties = @Property(name = "eclipselink.orm.validate.schema", value = "true"))
    private EntityManagerFactory xmlEmf;

    @Emf(name = "EclipseLinkXmlJoinColumnForeignKeys", createTables = DDLGen.DROP_CREATE,
            mappingFiles = "META-INF/eclipselink-schema-join-column-foreign-keys.xml",
            classes = { XmlSource.class, XmlTarget.class, XmlDetail.class },
            properties = @Property(name = "eclipselink.orm.validate.schema", value = "true"))
    private EntityManagerFactory eclipseLinkXmlEmf;

    @Emf(name = "EmbeddedForeignKeys", createTables = DDLGen.DROP_CREATE, classes = { Embedding.class, EmbeddingBase.class, Links.class, Target.class })
    private EntityManagerFactory embeddedEmf;

    @Emf(name = "SharedTableForeignKeys", createTables = DDLGen.DROP_CREATE, classes = { FirstOwner.class, SecondOwner.class, OwnerBase.class })
    private EntityManagerFactory sharedEmf;

    @Emf(name = "ForeignKeyDefinitions", createTables = DDLGen.NONE, classes = { Defined.class, Target.class })
    private EntityManagerFactory definitionEmf;

    /** The embeddable is processed for the mapped superclass, where the table of the entity is not known. */
    @Test
    public void embeddableOfMappedSuperclass() {
        assertEquals(2, keys(embeddedEmf, "EFK_NAMED").size());
        assertKey(embeddedEmf, "EFK_NAMED", "EFK_OWNER", "OWNER_ID", "EFK_SOURCE");
        assertKey(embeddedEmf, "EFK_NAMED", null, "TARGET_ID", "JFK_TARGET");

        assertEquals(1, keys(embeddedEmf, "EFK_NONE").size());
        assertKey(embeddedEmf, "EFK_NONE", null, "TARGET_ID", "JFK_TARGET");

        assertEquals(1, keys(embeddedEmf, "EFK_OPTIONS").size());
        assertKey(embeddedEmf, "EFK_OPTIONS", null, "OWNER_ID", "EFK_SOURCE");
        assertEquals("/* O option */", find(embeddedEmf, "EFK_OPTIONS", "OWNER_ID").getOptions());
        assertTrue(find(embeddedEmf, "EFK_OPTIONS", "OWNER_ID").shouldCascadeOnDelete());
    }

    /** Each of the entities declares its foreign key of the same table. */
    @Test
    public void tableOfTwoEntities() {
        assertEquals(List.of(), keys(sharedEmf, "SFK_NONE"));
        assertEquals(List.of("SFK_ONE", "SFK_TWO"), keys(sharedEmf, "SFK_BOTH").stream().map(ForeignKeyConstraint::getName).sorted().toList());
    }

    /** A row can't refer to both entities, so that only one of them gets a foreign key whose declaration both inherit. */
    @Test
    public void inheritedTableOfTwoEntities() {
        assertEquals(1, keys(sharedEmf, "SFK_INHERITED").size());
        assertEquals("/* O inherited */", find(sharedEmf, "SFK_INHERITED", "OWNER_ID").getOptions());
    }

    /** A definition replaces the foreign key of its own side only. */
    @Test
    public void definitions() {
        for (String table : List.of("DFK_INNER", "DFK_OUTER")) {
            assertEquals(2, keys(definitionEmf, table).size());
            assertKey(definitionEmf, table, null, "TARGET_ID", "JFK_TARGET");
            assertEquals("FOREIGN KEY (OWNER_ID) REFERENCES DFK_SOURCE (ID)", find(definitionEmf, table, "OWNER_ID").getForeignKeyDefinition());
        }
        assertEquals(2, keys(definitionEmf, "DFK_INVERSE").size());
        assertKey(definitionEmf, "DFK_INVERSE", null, "OWNER_ID", "DFK_SOURCE");
    }

    @Test
    public void ownDeleteAction() {
        ForeignKeyConstraint key = find(definitionEmf, "DFK_ACTION", "OWNER_ID");
        assertEquals("DFK_ACTION_KEY", key.getName());
        // A script has one statement in each line
        assertEquals("ON DELETE SET NULL", key.getOptions());
        assertFalse(key.shouldCascadeOnDelete());
    }

    @Test
    public void annotations() {
        assertForeignKeys(emf, "JFK", true);
    }

    @Test
    public void mappingFile() {
        assertForeignKeys(xmlEmf, "XJFK", false);
    }

    @Test
    public void eclipseLinkMappingFile() {
        assertForeignKeys(eclipseLinkXmlEmf, "EJFK", true);
    }

    private static void assertForeignKeys(EntityManagerFactory factory, String prefix, boolean cascade) {
        // The declared one does not replace the one of the other column
        assertEquals(2, keys(factory, prefix + "_SOURCE").size());
        assertKey(factory, prefix + "_SOURCE", prefix + "_NAMED", "NAMED_ID", prefix + "_TARGET");
        assertKey(factory, prefix + "_SOURCE", null, "PLAIN_ID", prefix + "_TARGET");

        assertEquals(1, keys(factory, prefix + "_SECOND").size());
        assertKey(factory, prefix + "_SECOND", prefix + "_SECOND_KEY", "SECOND_ID", prefix + "_SOURCE");

        assertEquals(2, keys(factory, prefix + "_JOINED").size());
        assertKey(factory, prefix + "_JOINED", prefix + "_OWN", "OWN_ID", prefix + "_SOURCE");
        assertKey(factory, prefix + "_JOINED", prefix + "_INVERSE", "INVERSE_ID", prefix + "_TARGET");

        assertEquals(1, keys(factory, prefix + "_HALF").size());
        assertKey(factory, prefix + "_HALF", null, "HALF_INVERSE_ID", prefix + "_TARGET");

        assertEquals(2, keys(factory, prefix + "_ITEMS").size());
        assertKey(factory, prefix + "_ITEMS", prefix + "_ITEM", "ITEM_ID", prefix + "_SOURCE");
        assertKey(factory, prefix + "_ITEMS", prefix + "_MAP_KEY", "MAP_KEY_ID", prefix + "_TARGET");

        assertEquals(1, keys(factory, prefix + "_DETAIL").size());
        assertKey(factory, prefix + "_DETAIL", prefix + "_DETAIL_KEY", "ID", prefix + "_TARGET");

        ForeignKeyConstraint item = find(factory, prefix + "_ITEMS", "ITEM_ID");
        assertEquals("/* O item */", item.getOptions());
        // Only eclipselink-orm.xml has an element for it
        assertEquals(cascade, item.shouldCascadeOnDelete());
        assertFalse(find(factory, prefix + "_ITEMS", "MAP_KEY_ID").shouldCascadeOnDelete());
    }

    private static void assertKey(EntityManagerFactory factory, String table, String name, String column, String targetTable) {
        ForeignKeyConstraint key = find(factory, table, column);
        if (name != null) {
            assertEquals(name, key.getName());
        }
        assertEquals(List.of("ID"), key.getTargetFields().stream().map(TestSchemaJoinColumnForeignKeys::plain).toList());
        assertEquals(targetTable, plain(key.getTargetTable()));
    }

    // The name of the column of the named foreign key needs the delimiters it was declared with.
    @Test
    public void delimitedColumn() {
        for (EntityManagerFactory factory : List.of(emf, xmlEmf, eclipseLinkXmlEmf)) {
            String column = find(factory, factory == emf ? "JFK_JOINED" : factory == xmlEmf ? "XJFK_JOINED" : "EJFK_JOINED", "OWN_ID")
                    .getSourceFields().get(0);
            assertFalse(column, Character.isLetter(column.charAt(0)));
        }
    }

    private static ForeignKeyConstraint find(EntityManagerFactory factory, String table, String column) {
        List<ForeignKeyConstraint> keys = keys(factory, table).stream()
                .filter(key -> key.getSourceFields().stream().map(TestSchemaJoinColumnForeignKeys::plain).toList().equals(List.of(column)))
                .toList();
        assertEquals(table + "." + column, 1, keys.size());
        return keys.get(0);
    }

    private static String plain(String name) {
        return name.replaceAll("[\"`\\[\\]]", "");
    }

    private static List<ForeignKeyConstraint> keys(EntityManagerFactory factory, String table) {
        DatabaseSessionImpl session = (DatabaseSessionImpl) factory.unwrap(JpaEntityManagerFactory.class).getDatabaseSession();
        TableDefinition definition = new DefaultTableGenerator(session.getProject(), true).generateDefaultTableCreator()
                .getTableDefinitions().stream().filter(each -> each.getName().equals(table)).findFirst().orElseThrow();
        return List.copyOf(definition.getForeignKeys());
    }

    @Entity(name = "JoinColumnForeignKeySource")
    @Table(name = "JFK_SOURCE")
    @SecondaryTable(name = "JFK_SECOND", pkJoinColumns = @PrimaryKeyJoinColumn(name = "SECOND_ID", foreignKey = @ForeignKey(name = "JFK_SECOND_KEY")))
    public static class Source {
        @Id
        private long id;
        @Column(table = "JFK_SECOND")
        private String note;
        @ManyToOne
        @JoinColumn(name = "NAMED_ID", foreignKey = @ForeignKey(name = "JFK_NAMED"))
        private Target named;
        @ManyToOne
        @JoinColumn(name = "PLAIN_ID")
        private Target plain;
        @ManyToMany
        @JoinTable(name = "JFK_JOINED",
                joinColumns = @JoinColumn(name = "\"OWN_ID\"", foreignKey = @ForeignKey(name = "JFK_OWN")),
                inverseJoinColumns = @JoinColumn(name = "INVERSE_ID", foreignKey = @ForeignKey(name = "JFK_INVERSE")))
        private List<Target> joined;
        @ManyToMany
        @JoinTable(name = "JFK_HALF",
                joinColumns = @JoinColumn(name = "HALF_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)),
                inverseJoinColumns = @JoinColumn(name = "HALF_INVERSE_ID"))
        private List<Target> half;
        @ElementCollection
        @CollectionTable(name = "JFK_ITEMS",
                joinColumns = @JoinColumn(name = "ITEM_ID", foreignKey = @ForeignKey(name = "JFK_ITEM", options = "/* O item */")))
        @MapKeyJoinColumn(name = "MAP_KEY_ID", foreignKey = @ForeignKey(name = "JFK_MAP_KEY"))
        @Column(name = "ITEM")
        @CascadeOnDelete
        private Map<Target, String> items;
    }

    @Entity(name = "JoinColumnForeignKeyTarget")
    @Table(name = "JFK_TARGET")
    public static class Target {
        @Id
        private long id;
    }

    @Entity(name = "JoinColumnForeignKeyDetail")
    @Table(name = "JFK_DETAIL")
    public static class Detail {
        @Id
        private long id;
        @OneToOne(optional = false)
        @PrimaryKeyJoinColumn(foreignKey = @ForeignKey(name = "JFK_DETAIL_KEY"))
        private Target target;
    }

    @Embeddable
    public static class Links {
        @ManyToMany
        @JoinTable(name = "EFK_NAMED", joinColumns = @JoinColumn(name = "OWNER_ID"),
                inverseJoinColumns = @JoinColumn(name = "TARGET_ID"), foreignKey = @ForeignKey(name = "EFK_OWNER"))
        private List<Target> named;
        @ManyToMany
        @JoinTable(name = "EFK_NONE", joinColumns = @JoinColumn(name = "OWNER_ID"),
                inverseJoinColumns = @JoinColumn(name = "TARGET_ID"), foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        private List<Target> none;
        @ElementCollection
        @CollectionTable(name = "EFK_OPTIONS", joinColumns = @JoinColumn(name = "OWNER_ID"), foreignKey = @ForeignKey(options = "/* O option */"))
        @CascadeOnDelete
        private List<String> options;
    }

    @MappedSuperclass
    public abstract static class EmbeddingBase {
        @Id
        private long id;
        @Embedded
        private Links links;
    }

    @Entity(name = "EmbeddedForeignKeySource")
    @Table(name = "EFK_SOURCE")
    public static class Embedding extends EmbeddingBase {
    }

    @MappedSuperclass
    public abstract static class OwnerBase {
        @ElementCollection
        @CollectionTable(name = "SFK_INHERITED", joinColumns = @JoinColumn(name = "OWNER_ID"), foreignKey = @ForeignKey(options = "/* O inherited */"))
        private List<String> inherited;
    }

    @Entity(name = "SharedForeignKeyFirst")
    @Table(name = "SFK_FIRST")
    public static class FirstOwner extends OwnerBase {
        @Id
        private long id;
        @ElementCollection
        @CollectionTable(name = "SFK_NONE", joinColumns = @JoinColumn(name = "OWNER_ID"), foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        private List<String> none;
        @ElementCollection
        @CollectionTable(name = "SFK_BOTH", joinColumns = @JoinColumn(name = "OWNER_ID"), foreignKey = @ForeignKey(name = "SFK_ONE"))
        private List<String> entries;
    }

    @Entity(name = "SharedForeignKeySecond")
    @Table(name = "SFK_SECOND")
    public static class SecondOwner extends OwnerBase {
        @Id
        private long id;
        @ElementCollection
        @CollectionTable(name = "SFK_NONE", joinColumns = @JoinColumn(name = "OWNER_ID"), foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        private List<String> none;
        @ElementCollection
        @CollectionTable(name = "SFK_BOTH", joinColumns = @JoinColumn(name = "OWNER_ID"), foreignKey = @ForeignKey(name = "SFK_TWO"))
        private List<String> entries;
    }

    @Entity(name = "ForeignKeyDefinitionSource")
    @Table(name = "DFK_SOURCE")
    public static class Defined {
        private static final String DEFINITION = "FOREIGN KEY (OWNER_ID) REFERENCES DFK_SOURCE (ID)";

        @Id
        private long id;
        @ManyToMany
        @JoinTable(name = "DFK_INNER",
                joinColumns = @JoinColumn(name = "OWNER_ID", foreignKey = @ForeignKey(name = "DFK_INNER_KEY", foreignKeyDefinition = DEFINITION)),
                inverseJoinColumns = @JoinColumn(name = "TARGET_ID"))
        private List<Target> inner;
        @ManyToMany
        @JoinTable(name = "DFK_OUTER", joinColumns = @JoinColumn(name = "OWNER_ID"), inverseJoinColumns = @JoinColumn(name = "TARGET_ID"),
                foreignKey = @ForeignKey(name = "DFK_OUTER_KEY", foreignKeyDefinition = DEFINITION))
        private List<Target> outer;
        @ManyToMany
        @JoinTable(name = "DFK_INVERSE", joinColumns = @JoinColumn(name = "OWNER_ID"), inverseJoinColumns = @JoinColumn(name = "TARGET_ID",
                foreignKey = @ForeignKey(name = "DFK_INVERSE_KEY", foreignKeyDefinition = "FOREIGN KEY (TARGET_ID) REFERENCES JFK_TARGET (ID)")))
        private List<Target> inverse;
        @ElementCollection
        @CollectionTable(name = "DFK_ACTION", joinColumns = @JoinColumn(name = "OWNER_ID"),
                foreignKey = @ForeignKey(name = "DFK_ACTION_KEY", options = "ON DELETE\n  SET NULL"))
        @CascadeOnDelete
        private List<String> action;
    }

    public static class XmlSource {
        private long id;
        private String note;
        private XmlTarget named;
        private XmlTarget plain;
        private List<XmlTarget> joined;
        private List<XmlTarget> half;
        private Map<XmlTarget, String> items;
    }

    public static class XmlTarget {
        private long id;
    }

    public static class XmlDetail {
        private long id;
        private XmlTarget target;
    }
}
