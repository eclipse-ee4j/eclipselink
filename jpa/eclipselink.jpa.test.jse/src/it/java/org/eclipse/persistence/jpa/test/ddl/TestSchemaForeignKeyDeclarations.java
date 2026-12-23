/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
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

import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.AssociationOverride;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;
import jakarta.persistence.Table;

import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.tools.schemaframework.DefaultTableGenerator;
import org.eclipse.persistence.tools.schemaframework.ForeignKeyConstraint;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(EmfRunner.class)
public class TestSchemaForeignKeyDeclarations {
    private static final String CUSTOM_DEFINITION = "FOREIGN KEY (CUSTOM_ID) REFERENCES FKD_OWNER (ID)";
    private static final String FIRST_DEFINITION = "FOREIGN KEY (FIRST_ID) REFERENCES FKD_OWNER (ID)";
    private static final String SECOND_DEFINITION = "FOREIGN KEY (SECOND_ID) REFERENCES FKD_OWNER (ID)";

    @Emf(name = "ForeignKeyDeclarations", createTables = DDLGen.DROP_CREATE,
            mappingFiles = "META-INF/schema-foreign-key-declarations.xml",
            classes = { Owner.class, CompositeOwner.class, CompositeChild.class, OverriddenOwner.class, EmbeddedOwner.class, Items.class, Target.class,
                    Root.class, AnnotationChild.class, XmlNestedChild.class, XmlSiblingChild.class, NoConstraintChild.class, DefaultChild.class, UnnamedChild.class,
                    UnnamedCompositeChild.class, UnnamedJoinedChild.class, UnnamedParent.class, UnnamedBidirectionalChild.class,
                    DelimitedParent.class, DelimitedBidirectionalChild.class, SharedKeyChild.class,
                    SuppressedParent.class, SuppressedBidirectionalChild.class,
                    UnnamedSingleTableRoot.class, UnnamedSingleTableChild1.class, UnnamedSingleTableChild2.class, UnnamedDefinitionChild.class })
    private EntityManagerFactory emf;

    @Test
    public void eachCollectionConstraintAppliesOnlyToItsOwnColumns() {
        var keys = table("FKD_TARGET").getForeignKeys();
        Map<String, ForeignKeyConstraint> byColumn = keys.stream()
                .collect(Collectors.toMap(key -> key.getSourceFields().get(0), key -> key));
        assertEquals(5, keys.size());
        assertEquals("FKD_ORDERED", byColumn.get("CUSTOM_ID").getName());
        assertEquals(CUSTOM_DEFINITION, byColumn.get("CUSTOM_ID").getForeignKeyDefinition());
        assertEquals("FKD_OWNER", byColumn.get("DEFAULT_ID").getTargetTable());
        assertEquals(List.of("ID"), byColumn.get("DEFAULT_ID").getTargetFields());
        assertEquals("FKD_OVERRIDE", byColumn.get("OVERRIDE_ID").getName());
        assertEquals("FKD_EMBEDDED", byColumn.get("EMBEDDED_ID").getName());
        assertTrue(table("FKD_OWNER").getForeignKeys().isEmpty());
    }

    @Test
    public void compositeJoinKeepsThePairsInReferencedPrimaryKeyOrder() {
        ForeignKeyConstraint key = table("FKD_TARGET").getForeignKeyMap().get("FKD_COMPOSITE");
        assertNotNull("Missing FKD_COMPOSITE on FKD_TARGET", key);
        assertEquals("/* FKD composite */", key.getOptions());
        assertCompositeKey(key, "REF_");
        ForeignKeyConstraint inheritanceKey = onlyKey("FKD_COMPOSITE_CHILD");
        assertEquals("FKD_JOINED_COMPOSITE", inheritanceKey.getName());
        assertCompositeKey(inheritanceKey, "CHILD_");
    }

    private void assertCompositeKey(ForeignKeyConstraint key, String prefix) {
        assertEquals("FKD_COMPOSITE_OWNER", key.getTargetTable());
        assertEquals(table("FKD_COMPOSITE_OWNER").getPrimaryKeyFieldNames(), key.getTargetFields());
        assertEquals(Set.of("REGION_ID", "OWNER_ID"), Set.copyOf(key.getTargetFields()));
        for (int i = 0; i < key.getTargetFields().size(); i++) {
            assertEquals(prefix + key.getTargetFields().get(i), key.getSourceFields().get(i));
        }
    }

    @Test
    public void joinedInheritanceHonorsBothXmlFormsAndAnnotation() {
        assertJoinedKey("FKD_XML_NESTED", "FKD_NESTED", "NESTED_ID");
        assertJoinedKey("FKD_XML_SIBLING", "FKD_SIBLING", "SIBLING_ID");
        TableDefinition annotated = table("FKD_ANNOTATION");
        assertEquals(Set.of("FKD_CHILD_OTHER", "FKD_ANNOTATED"), annotated.getForeignKeyMap().keySet());
        assertEquals(List.of("ANN_ID"), annotated.getForeignKeyMap().get("FKD_ANNOTATED").getSourceFields());
        assertEquals(Set.of("FKD_CHILD_OTHER", "FKD_ANNOTATED"), annotated.getTable().getForeignKeyConstraints().keySet());
        assertTrue(annotated.getTable().getForeignKeyConstraint("FKD_ANNOTATED").getSourceFields().isEmpty());
        ForeignKeyConstraint otherKey = onlyKey("FKD_NO_KEY");
        assertEquals(List.of("OTHER_ID"), otherKey.getSourceFields());
        assertEquals("FKD_OWNER", otherKey.getTargetTable());
        ForeignKeyConstraint key = onlyKey("FKD_DEFAULT");
        assertEquals(List.of("ID"), key.getSourceFields());
        assertEquals(List.of("ID"), key.getTargetFields());
        assertEquals("FKD_ROOT", key.getTargetTable());
    }

    @Test
    public void schemaGenerationHonorsRemovalAndReplacementThroughDescriptorMap() {
        var descriptor = table("FKD_XML_NESTED").getTable();
        var original = descriptor.getForeignKeyConstraint("FKD_NESTED");
        try {
            original.setName("FKD_RENAMED");
            assertEquals("FKD_RENAMED", onlyKey("FKD_XML_NESTED").getName());
        } finally {
            original.setName("FKD_NESTED");
        }
        assertDescriptorOverrides("FKD_XML_NESTED", "NESTED_ID");
        assertDescriptorOverrides("FKD_NO_KEY", "ID");
    }

    private void assertDescriptorOverrides(String tableName, String column) {
        var descriptor = table(tableName).getTable();
        var declarations = descriptor.getForeignKeyConstraints();
        var name = descriptor.getPrimaryKeyForeignKey().getName();
        ForeignKeyConstraint original = declarations.remove(name);
        assertNotNull(original);
        try {
            assertTrue(table(tableName).getForeignKeys().isEmpty());
            ForeignKeyConstraint replacement = new ForeignKeyConstraint(name, column, "ID", "FKD_ROOT");
            declarations.put(name, replacement);
            assertSame(replacement, onlyKey(tableName));
        } finally {
            declarations.put(name, original);
        }
    }

    @Test
    public void databaseEnforcesNamedConstraintAndAllowsSuppressedReference() {
        emf.runInTransaction(em -> em.createNativeStatement("INSERT INTO FKD_TARGET (ID, NO_KEY_ID) VALUES (1, 999)").execute());
        try {
            assertThrows(PersistenceException.class, () -> emf.runInTransaction(em -> em.createNativeStatement(
                    "INSERT INTO FKD_TARGET (ID, CUSTOM_ID) VALUES (2, 999)").execute()));
        } finally {
            emf.runInTransaction(em -> em.createNativeStatement("DELETE FROM FKD_TARGET").execute());
        }
    }

    @Test
    public void unnamedDeclarationsGetDistinctNamesAndKeepOwnOptions() {
        Map<String, ForeignKeyConstraint> byColumn = table("FKD_UNNAMED").getForeignKeys().stream()
                .collect(Collectors.toMap(key -> key.getSourceFields().get(0), key -> key));
        assertEquals(Set.of("FIRST_ID", "SECOND_ID"), byColumn.keySet());
        assertNotNull(byColumn.get("FIRST_ID").getName());
        assertNotNull(byColumn.get("SECOND_ID").getName());
        assertNotEquals(byColumn.get("FIRST_ID").getName(), byColumn.get("SECOND_ID").getName());
        assertEquals("ON DELETE CASCADE", byColumn.get("FIRST_ID").getOptions());
        assertNull(byColumn.get("SECOND_ID").getOptions());
    }

    @Test
    public void databaseAppliesOptionsOfUnnamedDeclaration() {
        emf.runInTransaction(em -> {
            em.createNativeStatement("INSERT INTO FKD_OWNER (ID) VALUES (1)").execute();
            em.createNativeStatement("INSERT INTO FKD_UNNAMED (ID, FIRST_ID) VALUES (1, 1)").execute();
        });
        try {
            emf.runInTransaction(em -> em.createNativeStatement("DELETE FROM FKD_OWNER WHERE ID = 1").execute());
            assertEquals(0L, ((Number) emf.callInTransaction(em -> em.createNativeQuery("SELECT COUNT(*) FROM FKD_UNNAMED").getSingleResult())).longValue());
            assertThrows(PersistenceException.class, () -> emf.runInTransaction(em -> em.createNativeStatement(
                    "INSERT INTO FKD_UNNAMED (ID, SECOND_ID) VALUES (2, 999)").execute()));
        } finally {
            emf.runInTransaction(em -> {
                em.createNativeStatement("DELETE FROM FKD_UNNAMED").execute();
                em.createNativeStatement("DELETE FROM FKD_OWNER").execute();
            });
        }
    }

    @Test
    public void unnamedCompositeDeclarationsSharingFirstColumnGetDistinctNames() {
        assertDistinctNames("FKD_UNNAMED_COMPOSITE", List.of("SHARED_OWNER_ID", "FIRST_REGION_ID"), List.of("SHARED_OWNER_ID", "SECOND_REGION_ID"));
    }

    @Test
    public void databaseEnforcesEachUnnamedCompositeDeclaration() {
        for (String column : List.of("FIRST_REGION_ID", "SECOND_REGION_ID")) {
            assertThrows(column, PersistenceException.class, () -> emf.runInTransaction(em -> em.createNativeStatement(
                    "INSERT INTO FKD_UNNAMED_COMPOSITE (ID, SHARED_OWNER_ID, " + column + ") VALUES (1, 999, 999)").execute()));
        }
    }

    @Test
    public void unnamedInheritanceKeySharingFirstColumnGetsDistinctName() {
        assertDistinctNames("FKD_UNNAMED_JOINED", List.of("JOINED_OWNER_ID", "JOINED_REGION_ID"), List.of("JOINED_OWNER_ID", "OTHER_REGION_ID"));
    }

    @Test
    public void unnamedDeclarationsOnBothSidesOfSameColumnYieldOneKey() {
        assertEquals("ON DELETE CASCADE", onlyKey("FKD_UNNAMED_BIDI").getOptions());
    }

    @Test
    public void unnamedDeclarationsOnBothSidesOfSameDelimitedColumnYieldOneKey() {
        assertEquals("ON DELETE CASCADE", onlyKey("FKD_DELIMITED_BIDI").getOptions());
    }

    @Test
    public void unnamedInheritanceKeyIsKeptWhenItsColumnReferencesAnotherTableToo() {
        assertEquals(Set.of("FKD_ROOT", "FKD_OWNER"),
                table("FKD_SHARED_KEY").getForeignKeys().stream().map(ForeignKeyConstraint::getTargetTable).collect(Collectors.toSet()));
    }

    @Test
    public void unnamedDeclarationIsKeptWhenOtherSideSuppressesItsOwn() {
        assertEquals(1, table("FKD_SUPPRESSED_BIDI").getForeignKeys().stream().filter(key -> !key.disableForeignKey()).count());
    }

    @Test
    public void unnamedDeclarationsOfSameColumnInSingleTableHierarchyYieldOneKey() {
        assertEquals(List.of("OWNER_ID"), onlyKey("FKD_UNNAMED_SINGLE").getSourceFields());
    }

    @Test
    public void unnamedDefinitionsGetDistinctNames() {
        var keys = table("FKD_UNNAMED_DEFINITION").getForeignKeys();
        assertEquals(Set.of(FIRST_DEFINITION, SECOND_DEFINITION),
                keys.stream().map(ForeignKeyConstraint::getForeignKeyDefinition).collect(Collectors.toSet()));
        assertEquals(2, keys.stream().map(ForeignKeyConstraint::getName).distinct().count());
    }

    private void assertDistinctNames(String table, List<String> firstSourceFields, List<String> secondSourceFields) {
        var keys = table(table).getForeignKeys();
        assertEquals(Set.of(firstSourceFields, secondSourceFields),
                keys.stream().map(ForeignKeyConstraint::getSourceFields).collect(Collectors.toSet()));
        assertEquals(2, keys.stream().map(ForeignKeyConstraint::getName).distinct().count());
    }

    private void assertJoinedKey(String table, String name, String column) {
        ForeignKeyConstraint key = onlyKey(table);
        assertEquals(name, key.getName());
        assertEquals(List.of(column), key.getSourceFields());
        assertEquals(List.of("ID"), key.getTargetFields());
        assertEquals("FKD_ROOT", key.getTargetTable());
    }

    private ForeignKeyConstraint onlyKey(String name) {
        var keys = table(name).getForeignKeys();
        assertEquals(name, 1, keys.size());
        return keys.iterator().next();
    }

    private TableDefinition table(String name) {
        var session = emf.unwrap(JpaEntityManagerFactory.class).getServerSession();
        return new DefaultTableGenerator(session.getProject(), true).generateDefaultTableCreator()
                .getTableDefinitions().stream().filter(table -> name.equals(table.getName())).findFirst().orElseThrow();
    }

    @Entity
    @Table(name = "FKD_OWNER")
    public static class Owner {
        @Id
        long id;

        @OneToMany
        @JoinColumn(name = "CUSTOM_ID", foreignKey = @ForeignKey(name = "FKD_ORDERED", foreignKeyDefinition = CUSTOM_DEFINITION))
        @OrderColumn(name = "FKD_POSITION")
        List<Target> ordered;

        @OneToMany
        @JoinColumn(name = "DEFAULT_ID", foreignKey = @ForeignKey(ConstraintMode.PROVIDER_DEFAULT))
        List<Target> defaults;

        @OneToMany
        @JoinColumn(name = "NO_KEY_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        List<Target> unconstrained;
    }

    public record OwnerId(long region, long number) implements Serializable {}

    @Entity
    @IdClass(OwnerId.class)
    @Inheritance(strategy = InheritanceType.JOINED)
    @Table(name = "FKD_COMPOSITE_OWNER")
    public static class CompositeOwner {
        @Id
        @Column(name = "OWNER_ID")
        long number;
        @Id
        @Column(name = "REGION_ID")
        long region;
        @OneToMany
        @JoinColumns(value = {
                @JoinColumn(name = "REF_REGION_ID", referencedColumnName = "REGION_ID"),
                @JoinColumn(name = "REF_OWNER_ID", referencedColumnName = "OWNER_ID")
        }, foreignKey = @ForeignKey(name = "FKD_COMPOSITE", options = "/* FKD composite */"))
        List<Target> targets;
    }

    @Entity
    @Table(name = "FKD_COMPOSITE_CHILD")
    @PrimaryKeyJoinColumns(value = {
            @PrimaryKeyJoinColumn(name = "CHILD_REGION_ID", referencedColumnName = "REGION_ID"),
            @PrimaryKeyJoinColumn(name = "CHILD_OWNER_ID", referencedColumnName = "OWNER_ID")
    }, foreignKey = @ForeignKey(name = "FKD_JOINED_COMPOSITE"))
    public static class CompositeChild extends CompositeOwner {}

    @MappedSuperclass
    public static class OwnerBase {
        @Id
        long id;
        @OneToMany
        @JoinColumn(name = "BASE_ID", foreignKey = @ForeignKey(name = "FKD_BASE"))
        List<Target> targets;
    }

    @Entity
    @Table(name = "FKD_OVERRIDE_OWNER")
    @AssociationOverride(name = "targets", joinColumns = @JoinColumn(name = "OVERRIDE_ID"),
            foreignKey = @ForeignKey(name = "FKD_OVERRIDE"))
    public static class OverriddenOwner extends OwnerBase {}

    @Embeddable
    public static class Items {
        @OneToMany
        @JoinColumn(name = "ITEM_ID", foreignKey = @ForeignKey(name = "FKD_ITEMS"))
        List<Target> targets;
    }

    @Entity
    @Table(name = "FKD_EMBEDDED_OWNER")
    public static class EmbeddedOwner {
        @Id
        long id;
        @Embedded
        @AssociationOverride(name = "targets", joinColumns = @JoinColumn(name = "EMBEDDED_ID"),
                foreignKey = @ForeignKey(name = "FKD_EMBEDDED"))
        Items items;
    }

    @Entity
    @Table(name = "FKD_TARGET")
    public static class Target {
        @Id
        long id;
    }

    @Entity
    @Inheritance(strategy = InheritanceType.JOINED)
    @Table(name = "FKD_ROOT")
    public static class Root {
        @Id
        long id;
    }

    @Entity
    @Table(name = "FKD_ANNOTATION")
    @PrimaryKeyJoinColumn(name = "ANN_ID", foreignKey = @ForeignKey(name = "FKD_ANNOTATED"))
    public static class AnnotationChild extends Root {
        @ManyToOne
        @JoinColumn(name = "OTHER_ID", foreignKey = @ForeignKey(name = "FKD_CHILD_OTHER"))
        Owner other;
    }

    @Entity
    @Table(name = "FKD_XML_NESTED")
    public static class XmlNestedChild extends Root {}

    @Entity
    @Table(name = "FKD_XML_SIBLING")
    public static class XmlSiblingChild extends Root {}

    @Entity
    @Table(name = "FKD_NO_KEY")
    @PrimaryKeyJoinColumn(foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    public static class NoConstraintChild extends Root {
        @ManyToOne
        @JoinColumn(name = "OTHER_ID")
        Owner other;
    }

    @Entity
    @Table(name = "FKD_DEFAULT")
    public static class DefaultChild extends Root {}

    @Entity
    @Table(name = "FKD_UNNAMED")
    public static class UnnamedChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "FIRST_ID", foreignKey = @ForeignKey(options = "ON DELETE CASCADE"))
        Owner first;
        @ManyToOne
        @JoinColumn(name = "SECOND_ID", foreignKey = @ForeignKey)
        Target second;
    }

    @Entity
    @Table(name = "FKD_UNNAMED_COMPOSITE")
    public static class UnnamedCompositeChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumns(value = {
                @JoinColumn(name = "SHARED_OWNER_ID", referencedColumnName = "OWNER_ID", insertable = false, updatable = false),
                @JoinColumn(name = "FIRST_REGION_ID", referencedColumnName = "REGION_ID", insertable = false, updatable = false)
        }, foreignKey = @ForeignKey)
        CompositeOwner first;
        @ManyToOne
        @JoinColumns(value = {
                @JoinColumn(name = "SHARED_OWNER_ID", referencedColumnName = "OWNER_ID", insertable = false, updatable = false),
                @JoinColumn(name = "SECOND_REGION_ID", referencedColumnName = "REGION_ID", insertable = false, updatable = false)
        }, foreignKey = @ForeignKey)
        CompositeOwner second;
    }

    @Entity
    @Table(name = "FKD_UNNAMED_JOINED")
    @PrimaryKeyJoinColumns(value = {
            @PrimaryKeyJoinColumn(name = "JOINED_OWNER_ID", referencedColumnName = "OWNER_ID"),
            @PrimaryKeyJoinColumn(name = "JOINED_REGION_ID", referencedColumnName = "REGION_ID")
    }, foreignKey = @ForeignKey)
    public static class UnnamedJoinedChild extends CompositeOwner {
        @ManyToOne
        @JoinColumns(value = {
                @JoinColumn(name = "JOINED_OWNER_ID", referencedColumnName = "OWNER_ID", insertable = false, updatable = false),
                @JoinColumn(name = "OTHER_REGION_ID", referencedColumnName = "REGION_ID", insertable = false, updatable = false)
        }, foreignKey = @ForeignKey)
        CompositeOwner other;
    }

    @Entity
    @Table(name = "FKD_UNNAMED_PARENT")
    public static class UnnamedParent {
        @Id
        long id;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey)
        List<UnnamedBidirectionalChild> children;
    }

    @Entity
    @Table(name = "FKD_UNNAMED_BIDI")
    public static class UnnamedBidirectionalChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", insertable = false, updatable = false, foreignKey = @ForeignKey(options = "ON DELETE CASCADE"))
        UnnamedParent parent;
    }

    @Entity
    @Table(name = "FKD_DELIMITED_PARENT")
    public static class DelimitedParent {
        @Id
        long id;
        @OneToMany
        @JoinColumn(name = "\"PARENT_ID\"", foreignKey = @ForeignKey)
        List<DelimitedBidirectionalChild> children;
    }

    @Entity
    @Table(name = "FKD_DELIMITED_BIDI")
    public static class DelimitedBidirectionalChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "\"PARENT_ID\"", insertable = false, updatable = false, foreignKey = @ForeignKey(options = "ON DELETE CASCADE"))
        DelimitedParent parent;
    }

    @Entity
    @Table(name = "FKD_SHARED_KEY")
    @PrimaryKeyJoinColumn(name = "ID", foreignKey = @ForeignKey)
    public static class SharedKeyChild extends Root {
        @ManyToOne
        @JoinColumn(name = "ID", insertable = false, updatable = false, foreignKey = @ForeignKey(name = "FKD_SHARED_OWNER"))
        Owner owner;
    }

    @Entity
    @Table(name = "FKD_SUPPRESSED_PARENT")
    public static class SuppressedParent {
        @Id
        long id;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey)
        List<SuppressedBidirectionalChild> children;
    }

    @Entity
    @Table(name = "FKD_SUPPRESSED_BIDI")
    public static class SuppressedBidirectionalChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", insertable = false, updatable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        SuppressedParent parent;
    }

    @Entity
    @Table(name = "FKD_UNNAMED_SINGLE")
    public static class UnnamedSingleTableRoot {
        @Id
        long id;
    }

    @Entity
    public static class UnnamedSingleTableChild1 extends UnnamedSingleTableRoot {
        @ManyToOne
        @JoinColumn(name = "OWNER_ID", foreignKey = @ForeignKey)
        Owner owner;
    }

    @Entity
    public static class UnnamedSingleTableChild2 extends UnnamedSingleTableRoot {
        @ManyToOne
        @JoinColumn(name = "OWNER_ID", foreignKey = @ForeignKey)
        Owner owner;
    }

    @Entity
    @Table(name = "FKD_UNNAMED_DEFINITION")
    public static class UnnamedDefinitionChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "FIRST_ID", foreignKey = @ForeignKey(foreignKeyDefinition = FIRST_DEFINITION))
        Owner first;
        @ManyToOne
        @JoinColumn(name = "SECOND_ID", foreignKey = @ForeignKey(foreignKeyDefinition = SECOND_DEFINITION))
        Owner second;
    }
}
