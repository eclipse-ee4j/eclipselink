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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

@RunWith(EmfRunner.class)
public class TestSchemaForeignKeyDeclarations {
    private static final String CUSTOM_DEFINITION = "FOREIGN KEY (CUSTOM_ID) REFERENCES FKD_OWNER (ID)";

    @Emf(name = "ForeignKeyDeclarations", createTables = DDLGen.DROP_CREATE,
            mappingFiles = "META-INF/schema-foreign-key-declarations.xml",
            classes = { Owner.class, CompositeOwner.class, CompositeChild.class, OverriddenOwner.class, EmbeddedOwner.class, Items.class, Target.class,
                    Root.class, AnnotationChild.class, XmlNestedChild.class, XmlSiblingChild.class, NoConstraintChild.class, DefaultChild.class })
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
}
