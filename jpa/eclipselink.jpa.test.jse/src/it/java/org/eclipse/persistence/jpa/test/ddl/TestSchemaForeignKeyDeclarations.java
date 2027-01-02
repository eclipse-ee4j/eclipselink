/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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
import jakarta.persistence.IdClass;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.PrimaryKeyJoinColumns;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.eclipse.persistence.annotations.CascadeOnDelete;
import org.eclipse.persistence.internal.helper.DatabaseTable;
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
                    UnnamedSingleTableRoot.class, UnnamedSingleTableChild1.class, UnnamedSingleTableChild2.class, UnnamedDefinitionChild.class,
                    NamedParent.class, NamedSuppressedChild.class, NamedOtherColumnChild.class,
                    AlternateKeyParent.class, AlternateKeyChild.class, ReversedCompositeChild.class,
                    MixedCaseParent.class, MixedCaseChild.class, TwoTargetsChild.class,
                    Team.class, TeamMember.class, Club.class, ClubMember.class,
                    InferredParent.class, InferredChild.class, TablesOwner.class,
                    ModeRoot.class, SuppressedModeChild.class, EnabledModeChild.class,
                    OptionsParent.class, OptionsUnnamedChild.class, OptionsInferredChild.class, CascadeUnnamedChild.class,
                    CascadeOptionsChild.class, DefinitionOptionsChild.class, SharedPrimaryKeyChild.class, HalfSuppressedOwner.class,
                    SharedPrimaryNamedChild.class, SharedPrimarySuppressedChild.class, SharedPrimaryDefinitionChild.class })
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
            // The replacement does not remove the foreign key of another column.
            ForeignKeyConstraint key = table(tableName).getForeignKeys().stream()
                    .filter(each -> each.getSourceFields().equals(List.of(column))).findFirst().orElseThrow();
            if (name == null || name.isEmpty()) {
                assertEquals("FKD_ROOT", key.getTargetTable());
                assertEquals(name, replacement.getName());
            } else {
                assertSame(replacement, key);
            }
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

    @Test
    public void namedDeclarationIsKeptWhenOtherSideSuppressesItsOwn() {
        assertEquals("FK_FKD_NAMED_BIDI_PARENT_ID", onlyKey("FKD_NAMED_BIDI").getName());
        assertThrows(PersistenceException.class, () -> emf.runInTransaction(em -> em.createNativeStatement(
                "INSERT INTO FKD_NAMED_BIDI (ID, PARENT_ID) VALUES (1, 999)").execute()));
    }

    // Generated names clash only when they fit in 18 characters, as Derby and DB2 have longer ones shortened.
    @Test
    public void generatedNameLeavesDeclaredNameToItsOwnColumn() {
        TableDefinition table = table("FKD_NO");
        assertEquals(List.of("PARENT_ID"), table.getForeignKeyMap().get("FK_FKD_NO_OWN").getSourceFields());
        assertDistinctNames("FKD_NO", List.of("PARENT_ID"), List.of("OWN"));
    }

    @Test
    public void unnamedDeclarationIsKeptWhenItsColumnReferencesAnotherColumnOfSameTableToo() {
        assertEquals(Set.of(List.of("ID"), List.of("ALT_ID")),
                table("FKD_ALTERNATE").getForeignKeys().stream().map(ForeignKeyConstraint::getTargetFields).collect(Collectors.toSet()));
    }

    @Test
    public void databaseEnforcesEachReferencedColumnOfSameTable() {
        emf.runInTransaction(em -> em.createNativeStatement("INSERT INTO FKD_ALTERNATE_PARENT (ID, ALT_ID) VALUES (1, 2)").execute());
        try {
            assertThrows(PersistenceException.class, () -> emf.runInTransaction(em -> em.createNativeStatement(
                    "INSERT INTO FKD_ALTERNATE (ID, PARENT_ID) VALUES (1, 2)").execute()));
        } finally {
            emf.runInTransaction(em -> em.createNativeStatement("DELETE FROM FKD_ALTERNATE_PARENT").execute());
        }
    }

    @Test
    public void unnamedInheritanceKeyIsKeptWhenItsColumnsArePairedDifferentlyToo() {
        var pairs = table("FKD_REVERSED").getForeignKeys().stream()
                .map(key -> Map.of(key.getSourceFields().get(0), key.getTargetFields().get(0), key.getSourceFields().get(1), key.getTargetFields().get(1)))
                .collect(Collectors.toSet());
        assertEquals(Set.of(Map.of("REV_REGION_ID", "REGION_ID", "REV_OWNER_ID", "OWNER_ID"),
                Map.of("REV_OWNER_ID", "REGION_ID", "REV_REGION_ID", "OWNER_ID")), pairs);
    }

    @Test
    public void unnamedDeclarationHasColumnNameAsDelimitedInItsTable() {
        TableDefinition table = table("FKD_MIXED_CASE");
        String column = onlyKey("FKD_MIXED_CASE").getSourceFields().get(0);
        assertNotEquals("ParentId", column);
        assertNotNull(column, table.getField(column));
    }

    @Test
    public void unnamedDeclarationsOfSameColumnToDifferentTablesAreBothKept() {
        assertEquals(Set.of("FKD_OWNER", "FKD_ROOT"),
                table("FKD_TWO_TARGETS").getForeignKeys().stream().map(ForeignKeyConstraint::getTargetTable).collect(Collectors.toSet()));
        assertEquals(2, table("FKD_TWO_TARGETS").getForeignKeyMap().size());
    }

    @Test
    public void generatedNamesAreDistinctAcrossTables() {
        assertNotEquals(onlyKey("FKD_T").getName(), onlyKey("FKD_T_M").getName());
        assertNotEquals(onlyKey("FKD_C").getName(), onlyKey("FKD_C_M").getName());
    }

    @Test
    public void databaseEnforcesUnnamedDeclarationsWithSimilarNamesAcrossTables() {
        for (String columnOfTable : List.of("FKD_T (ID, M_OWN)", "FKD_T_M (ID, OWN)",
                "FKD_C (ID, M_OWN)", "FKD_C_M (ID, OWN)")) {
            assertThrows(columnOfTable, PersistenceException.class, () -> emf.runInTransaction(em -> em.createNativeStatement(
                    "INSERT INTO " + columnOfTable + " VALUES (1, 999)").execute()));
        }
    }

    @Test
    public void schemaGenerationLeavesDeclarationOfDescriptorUnnamed() {
        for (ForeignKeyConstraint declaration : table("FKD_UNNAMED").getTable().getForeignKeyConstraints().values()) {
            assertTrue(declaration.getName(), declaration.getName() == null || declaration.getName().isEmpty());
        }
    }

    @Test
    public void undeclaredForeignKeyIsKeptWhenDeclaredNameEqualsItsGeneratedName() {
        assertEquals(List.of("PARENT_ID"), table("FKD_I").getForeignKeyMap().get("FK_FKD_I_OWN").getSourceFields());
        assertEquals(2, table("FKD_I").getForeignKeys().size());
        assertDistinctNames("FKD_I", List.of("PARENT_ID"), List.of("OWN"));
    }

    @Test
    public void unnamedDeclarationsOnTablesOfMappingApplyToColumnsOfMapping() {
        assertDistinctNames("FKD_JOIN_TABLE", List.of("JOIN_ID"), List.of("INVERSE_ID"));
        assertEquals(List.of("COLLECTION_ID"), onlyKey("FKD_COLLECTION_TABLE").getSourceFields());
        assertEquals(List.of("SECONDARY_ID"), onlyKey("FKD_SECONDARY_TABLE").getSourceFields());
    }

    @Test
    public void unnamedDeclarationIsKeptWhenSubclassSuppressesItsOwnOnSameColumn() {
        for (List<String> column : List.of(List.of("FIRST_ID"), List.of("SECOND_ID"))) {
            assertEquals(1, table("FKD_MODE").getForeignKeys().stream()
                    .filter(key -> !key.disableForeignKey() && key.getSourceFields().equals(column)).count());
        }
    }

    @Test
    public void optionsOfUnnamedDeclarationApplyWhateverTheOtherSideDeclares() {
        assertEquals("ON DELETE CASCADE", onlyKey("FKD_OPTIONS_UNNAMED").getOptions());
        assertEquals("ON DELETE CASCADE", onlyKey("FKD_OPTIONS_INFERRED").getOptions());
        assertTrue(onlyKey("FKD_CASCADE_UNNAMED").shouldCascadeOnDelete());
        assertEquals("/* FKD update */", onlyKey("FKD_CASCADE_OPTIONS").getOptions());
        assertTrue(onlyKey("FKD_CASCADE_OPTIONS").shouldCascadeOnDelete());
    }

    @Test
    public void optionsOfUnnamedDeclarationAreNotOverruledByDefinitionOfOtherSide() {
        ForeignKeyConstraint key = onlyKey("FKD_DEFINITION_OPTIONS");
        assertEquals("ON DELETE CASCADE", key.getOptions());
        assertNull(key.getForeignKeyDefinition());
    }

    @Test
    public void unnamedDeclarationOnPrimaryKeyOfMappingIsKeptNextToOneOnJoinColumn() {
        assertDistinctNames("FKD_SHARED_PRIMARY", List.of("ID"), List.of("OTHER_ID"));
    }

    @Test
    public void unnamedDeclarationOnPrimaryKeyOfMappingIsKeptNextToOneToAnotherTable() {
        assertEquals(Set.of("FKD_ROOT", "FKD_OWNER"),
                table("FKD_SHARED_NAMED").getForeignKeys().stream().map(ForeignKeyConstraint::getTargetTable).collect(Collectors.toSet()));
        assertEquals("FKD_ROOT", onlyKey("FKD_SHARED_SUPPRESSED").getTargetTable());
    }

    @Test
    public void declaredDefinitionGetsNoInferredKeyNextToIt() {
        assertEquals("FKD_SHARED_DEFINED", onlyKey("FKD_SHARED_DEFINITION").getName());
    }

    @Test
    public void suppressedSideOfJoinTableIsNotInferredForUnnamedOtherSide() {
        assertTrue(table("FKD_HALF_SUPPRESSED").getForeignKeys().stream().noneMatch(key -> key.getSourceFields().contains("JOIN_ID")));
    }

    @Test
    public void descriptorFindsUnnamedDeclarationsByNameAndKeepsEach() {
        for (String name : new String[] { null, "" }) {
            var table = new DatabaseTable("FKD_UNUSED");
            var first = new ForeignKeyConstraint(name, "FIRST_ID", "ID", "FKD_OWNER");
            var second = new ForeignKeyConstraint(name, "SECOND_ID", "ID", "FKD_OWNER");
            var inheritanceKey = new ForeignKeyConstraint(name, "ID", "ID", "FKD_ROOT");
            table.addForeignKeyConstraint(first);
            assertSame(first, table.getForeignKeyConstraint(name));
            table.addForeignKeyConstraint(second);
            table.setPrimaryKeyForeignKey(inheritanceKey);
            assertSame(inheritanceKey, table.getForeignKeyConstraint(name));
            assertEquals(Set.of(first, second, inheritanceKey), Set.copyOf(table.getForeignKeyConstraints().values()));
        }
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

        @OneToMany(mappedBy = "owner")
        List<InferredChild> inferred;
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

    @Entity
    @Table(name = "FKD_NAMED_PARENT")
    public static class NamedParent {
        @Id
        long id;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey(name = "FK_FKD_NAMED_BIDI_PARENT_ID"))
        List<NamedSuppressedChild> suppressed;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey(name = "FK_FKD_NO_OWN"))
        List<NamedOtherColumnChild> others;
    }

    @Entity
    @Table(name = "FKD_NAMED_BIDI")
    public static class NamedSuppressedChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", insertable = false, updatable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        NamedParent parent;
    }

    @Entity
    @Table(name = "FKD_NO")
    public static class NamedOtherColumnChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "OWN", foreignKey = @ForeignKey)
        Owner owner;
    }

    @Entity
    @Table(name = "FKD_ALTERNATE_PARENT")
    public static class AlternateKeyParent {
        @Id
        long id;
        @Column(name = "ALT_ID", unique = true)
        long alternateId;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey)
        List<AlternateKeyChild> children;
    }

    @Entity
    @Table(name = "FKD_ALTERNATE")
    public static class AlternateKeyChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", referencedColumnName = "ALT_ID", insertable = false, updatable = false,
                foreignKey = @ForeignKey(name = "FKD_ALTERNATE_KEY"))
        AlternateKeyParent parent;
    }

    @Entity
    @Table(name = "FKD_REVERSED")
    @PrimaryKeyJoinColumns(value = {
            @PrimaryKeyJoinColumn(name = "REV_REGION_ID", referencedColumnName = "REGION_ID"),
            @PrimaryKeyJoinColumn(name = "REV_OWNER_ID", referencedColumnName = "OWNER_ID")
    }, foreignKey = @ForeignKey)
    public static class ReversedCompositeChild extends CompositeOwner {
        @ManyToOne
        @JoinColumns(value = {
                @JoinColumn(name = "REV_OWNER_ID", referencedColumnName = "REGION_ID", insertable = false, updatable = false),
                @JoinColumn(name = "REV_REGION_ID", referencedColumnName = "OWNER_ID", insertable = false, updatable = false)
        }, foreignKey = @ForeignKey(name = "FKD_REVERSED_KEY"))
        CompositeOwner reversed;
    }

    @Entity
    @Table(name = "FKD_MIXED_CASE_PARENT")
    public static class MixedCaseParent {
        @Id
        long id;
        @OneToMany
        @JoinColumn(name = "\"ParentId\"", foreignKey = @ForeignKey)
        List<MixedCaseChild> children;
    }

    @Entity
    @Table(name = "FKD_MIXED_CASE")
    public static class MixedCaseChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "\"ParentId\"", insertable = false, updatable = false, foreignKey = @ForeignKey)
        MixedCaseParent parent;
    }

    @Entity
    @Table(name = "FKD_TWO_TARGETS")
    public static class TwoTargetsChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "SHARED_ID", foreignKey = @ForeignKey)
        Owner owner;
        @ManyToOne
        @JoinColumn(name = "SHARED_ID", insertable = false, updatable = false, foreignKey = @ForeignKey)
        Root root;
    }

    @Entity
    @Table(name = "FKD_T")
    public static class Team {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "M_OWN", foreignKey = @ForeignKey)
        Owner owner;
    }

    @Entity
    @Table(name = "FKD_T_M")
    public static class TeamMember {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "OWN", foreignKey = @ForeignKey)
        Owner owner;
    }

    @Entity
    @Table(name = "FKD_C")
    public static class Club {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "M_OWN")
        Owner owner;
    }

    @Entity
    @Table(name = "FKD_C_M")
    public static class ClubMember {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "OWN", foreignKey = @ForeignKey)
        Owner owner;
    }

    @Entity
    @Table(name = "FKD_INFERRED_PARENT")
    public static class InferredParent {
        @Id
        long id;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey(name = "FK_FKD_I_OWN"))
        List<InferredChild> children;
    }

    @Entity
    @Table(name = "FKD_I")
    public static class InferredChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "OWN")
        Owner owner;
    }

    @Entity
    @Table(name = "FKD_TABLES_OWNER")
    @SecondaryTable(name = "FKD_SECONDARY_TABLE", pkJoinColumns = @PrimaryKeyJoinColumn(name = "SECONDARY_ID"), foreignKey = @ForeignKey)
    public static class TablesOwner {
        @Id
        long id;
        @Column(table = "FKD_SECONDARY_TABLE")
        String extra;
        @ManyToMany
        @JoinTable(name = "FKD_JOIN_TABLE", joinColumns = @JoinColumn(name = "JOIN_ID"), inverseJoinColumns = @JoinColumn(name = "INVERSE_ID"),
                foreignKey = @ForeignKey, inverseForeignKey = @ForeignKey)
        List<Owner> owners;
        @ElementCollection
        @CollectionTable(name = "FKD_COLLECTION_TABLE", joinColumns = @JoinColumn(name = "COLLECTION_ID"), foreignKey = @ForeignKey)
        List<String> items;
    }

    @Entity
    @Table(name = "FKD_MODE")
    public static class ModeRoot {
        @Id
        long id;
    }

    @Entity
    public static class SuppressedModeChild extends ModeRoot {
        @ManyToOne
        @JoinColumn(name = "FIRST_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Owner first;
        @ManyToOne
        @JoinColumn(name = "SECOND_ID", foreignKey = @ForeignKey)
        Owner second;
    }

    @Entity
    public static class EnabledModeChild extends ModeRoot {
        @ManyToOne
        @JoinColumn(name = "FIRST_ID", foreignKey = @ForeignKey)
        Owner first;
        @ManyToOne
        @JoinColumn(name = "SECOND_ID", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Owner second;
    }

    @Entity
    @Table(name = "FKD_OPTIONS_PARENT")
    public static class OptionsParent {
        @Id
        long id;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey(options = "ON DELETE CASCADE"))
        List<OptionsUnnamedChild> unnamed;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey(options = "ON DELETE CASCADE"))
        List<OptionsInferredChild> inferred;
        @OneToMany
        @CascadeOnDelete
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey)
        List<CascadeUnnamedChild> cascaded;
        @OneToMany
        @CascadeOnDelete
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey)
        List<CascadeOptionsChild> cascadedWithOptions;
        @OneToMany
        @JoinColumn(name = "PARENT_ID", foreignKey = @ForeignKey(foreignKeyDefinition = "FOREIGN KEY (PARENT_ID) REFERENCES FKD_OPTIONS_PARENT (ID)"))
        List<DefinitionOptionsChild> defined;
    }

    @Entity
    @Table(name = "FKD_OPTIONS_UNNAMED")
    public static class OptionsUnnamedChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", insertable = false, updatable = false, foreignKey = @ForeignKey)
        OptionsParent parent;
    }

    @Entity
    @Table(name = "FKD_OPTIONS_INFERRED")
    public static class OptionsInferredChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", insertable = false, updatable = false)
        OptionsParent parent;
    }

    @Entity
    @Table(name = "FKD_CASCADE_UNNAMED")
    public static class CascadeUnnamedChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", insertable = false, updatable = false, foreignKey = @ForeignKey)
        OptionsParent parent;
    }

    @Entity
    @Table(name = "FKD_CASCADE_OPTIONS")
    public static class CascadeOptionsChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", insertable = false, updatable = false, foreignKey = @ForeignKey(options = "/* FKD update */"))
        OptionsParent parent;
    }

    @Entity
    @Table(name = "FKD_DEFINITION_OPTIONS")
    public static class DefinitionOptionsChild {
        @Id
        long id;
        @ManyToOne
        @JoinColumn(name = "PARENT_ID", insertable = false, updatable = false, foreignKey = @ForeignKey(options = "ON DELETE CASCADE"))
        OptionsParent parent;
    }

    @Entity
    @Table(name = "FKD_SHARED_PRIMARY")
    public static class SharedPrimaryKeyChild {
        @Id
        long id;
        @OneToOne(optional = false)
        @PrimaryKeyJoinColumn(foreignKey = @ForeignKey)
        Root root;
        @ManyToOne
        @JoinColumn(name = "OTHER_ID", foreignKey = @ForeignKey)
        Owner other;
    }

    @Entity
    @Table(name = "FKD_HALF_SUPPRESSED_OWNER")
    public static class HalfSuppressedOwner {
        @Id
        long id;
        @ManyToMany
        @JoinTable(name = "FKD_HALF_SUPPRESSED", joinColumns = @JoinColumn(name = "JOIN_ID"), inverseJoinColumns = @JoinColumn(name = "INVERSE_ID"),
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT), inverseForeignKey = @ForeignKey)
        List<Owner> owners;
    }

    @Entity
    @Table(name = "FKD_SHARED_NAMED")
    public static class SharedPrimaryNamedChild {
        @Id
        long id;
        @OneToOne(optional = false)
        @PrimaryKeyJoinColumn(foreignKey = @ForeignKey)
        Root root;
        @ManyToOne
        @JoinColumn(name = "ID", insertable = false, updatable = false,
                foreignKey = @ForeignKey(name = "FKD_SHARED_KEY_NAME"))
        Owner other;
    }

    @Entity
    @Table(name = "FKD_SHARED_SUPPRESSED")
    public static class SharedPrimarySuppressedChild {
        @Id
        long id;
        @OneToOne(optional = false)
        @PrimaryKeyJoinColumn(foreignKey = @ForeignKey)
        Root root;
        @ManyToOne
        @JoinColumn(name = "ID", insertable = false, updatable = false,
                foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
        Owner other;
    }

    @Entity
    @Table(name = "FKD_SHARED_DEFINITION")
    public static class SharedPrimaryDefinitionChild {
        @Id
        long id;
        @OneToOne(optional = false)
        @PrimaryKeyJoinColumn(foreignKey = @ForeignKey)
        Root root;
        @ManyToOne
        @JoinColumn(name = "OTHER_ID", insertable = false, updatable = false,
                foreignKey = @ForeignKey(name = "FKD_SHARED_DEFINED", foreignKeyDefinition = "FOREIGN KEY (OTHER_ID) REFERENCES FKD_OWNER (ID)"))
        Owner other;
    }
}
