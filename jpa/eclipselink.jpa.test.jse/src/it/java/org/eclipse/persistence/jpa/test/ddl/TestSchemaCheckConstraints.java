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
package org.eclipse.persistence.jpa.test.ddl;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.persistence.AssociationOverride;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.CheckConstraint;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapKeyColumn;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.tools.schemaframework.DefaultTableGenerator;
import org.eclipse.persistence.tools.schemaframework.SchemaManager;
import org.eclipse.persistence.tools.schemaframework.TableDefinition;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * The check constraints of the mapping get into the generated schema.
 */
@RunWith(EmfRunner.class)
public class TestSchemaCheckConstraints {

    @Emf(name = "CheckConstraints", createTables = DDLGen.DROP_CREATE,
            classes = { Checked.class, Target.class, Part.class, FirstChild.class, SecondChild.class, Extended.class })
    private EntityManagerFactory emf;

    @Emf(name = "XmlCheckConstraints", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/schema-check-constraints.xml",
            classes = { XmlChecked.class, XmlTarget.class, XmlReceipt.class })
    private EntityManagerFactory xmlEmf;

    @Test
    public void databaseRefusesViolatingRows() {
        Assume.assumeTrue(session(emf).getPlatform().supportsCheckConstraints());
        emf.runInTransaction(em -> em.persist(new Checked(1, 1, 1)));
        assertThrows(PersistenceException.class, () -> emf.runInTransaction(em -> em.persist(new Checked(2, -1, 1))));
        assertThrows(PersistenceException.class, () -> emf.runInTransaction(em -> em.persist(new Checked(3, 1, -1))));
    }

    @Test
    public void tableConstraints() {
        assertEquals(Map.of("CHK_AMOUNT", "AMOUNT > 0", "CHK_CHK_ONE_1", "AMOUNT < 1000",
                "CHK_PRICE", "PRICE > 0", "CHK_CHK_ONE_STOCK", "STOCK >= 0", "CHK_TARGET", "TARGET_ID > 0",
                "CHK_DEFINED", "DEFINED > 0", "CHK_WIDTH", "WIDTH > 0", "CHK_HEIGHT", "OTHER_HEIGHT > 0"),
                constraints(emf, "CHK_ONE"));
        assertEquals(Map.of("CHK_NOTE", "NOTE <> 'x'", "CHK_SECOND_ID", "SECOND_ID > 0"), constraints(emf, "CHK_SECOND"));
        assertEquals(Map.of("CHK_JOIN", "SOURCE_ID <> LINK_ID", "CHK_SOURCE", "SOURCE_ID > 0", "CHK_LINK", "LINK_ID > 0"),
                constraints(emf, "CHK_JOINED"));
        assertEquals(Map.of("CHK_COLLECTION", "SCORE < 10", "CHK_KEY", "SCORE_KEY > 0", "CHK_SCORE", "SCORE > 0", "CHK_OWNER", "OWNER_ID > 0"),
                constraints(emf, "CHK_SCORES"));
    }

    @Test
    public void onlyConstraintHasNoName() {
        assertEquals(Map.of("CHK_CHK_C_1", "ID > 0"), constraints("CHK_C", Unnamed.class));
    }

    // The declared name would make the names depend on the order of the tables, and a table added later would fail.
    @Test
    public void constraintOfAMappedSuperclassHasAGeneratedNameInEachTable() {
        assertEquals(Set.of("CHK_CHK_A_LEVEL_NR"), constraints(emf, "CHK_A").keySet());
        assertEquals(Set.of("CHK_CHK_B_LEVEL_NR"), constraints(emf, "CHK_B").keySet());
        assertEquals(Set.of("CHK_LEVEL"), constraints("CHK_B", SecondChild.class).keySet());
    }

    @Test
    public void columnOfTwoMappings() {
        assertEquals(Map.of("CHK_BOTH", "TARGET_ID > 1"), constraints("CHK_D", ReadOnlyColumn.class, Target.class));
    }

    @Test
    public void columnOfTwoSubclasses() {
        assertEquals(Map.of("CHK_SHARED", "SHARED > 0"), constraints("CHK_E", SingleTable.class, WithoutCheck.class, WithCheck.class));
    }

    @Test
    public void columnOfAParentAndItsSubclass() {
        assertEquals(Map.of("CHK_CHILD", "SHARED > 0"), constraints("CHK_J", ParentColumn.class, ChildColumn.class));
    }

    @Test
    public void columnOfAnEntityAndItsEmbeddable() {
        assertEquals(Map.of("CHK_PART", "TARGET_ID > 2"), constraints("CHK_K", EntityFirst.class, TargetPart.class, Target.class));
        assertEquals(Map.of("CHK_PART", "TARGET_ID > 2"), constraints("CHK_L", EmbeddableFirst.class, TargetPart.class, Target.class));
        assertEquals(Map.of("CHK_ENTITY", "TARGET_ID > 3"), constraints("CHK_M", CheckInEntity.class, ReadOnlyPart.class, Target.class));
        assertEquals(Map.of("CHK_KEY_PART", "KEY_PART > 0", "CHK_KEY_TARGET", "KEY_PART > 1"), constraints("CHK_N", SharedKey.class, Key.class, Target.class));
    }

    @Test
    public void columnOfTwoEmbeddables() {
        assertEquals(Map.of("CHK_PART", "TARGET_ID > 2"), constraints("CHK_O", TwoEmbeddables.class, ReadOnlyPart.class, TargetPart.class, Target.class));
    }

    @Test
    public void keyColumnOfASecondaryTable() {
        assertEquals(Map.of("CHK_JOIN_KEY", "SECOND_ID > 0", "CHK_READ_KEY", "SECOND_ID > 1"), constraints("CHK_P2", SecondaryKey.class));
    }

    @Test
    public void primaryKeyJoinColumnOfAOneToOne() {
        assertEquals(Map.of("CHK_ONE_TO_ONE", "ID > 0"), constraints("CHK_Q", OneToOneByKey.class, Target.class));
    }

    @Test
    public void columnsSharedInACollection() {
        assertEquals(Map.of("CHK_COLLECTION_KEY", "OWNER_ID > 0", "CHK_FIRST", "TARGET_ID > 4"),
                constraints("CHK_S2", SharedCollection.class, SharedPart.class, Target.class));
    }

    // The key column is missing in this table. Its check must not get into the table without it.
    @Test
    public void renamedColumnWithTheNameOfTheKeyColumn() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraintsRenamed")
                .managedClass(RenamedCollection.class).managedClass(RenamedPart.class);
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            boolean hasKeyColumn = table(factory, "CHK_T2").getFields().stream().anyMatch(field -> field.getName().equals("OWNER_ID"));
            assertEquals(hasKeyColumn ? Set.of("CHK_RENAMED_KEY") : Set.of(), constraints(factory, "CHK_T2").keySet());
        }
    }

    // The check of the embeddable is about a column that the table does not have.
    @Test
    public void overrideInACollectionReplacesTheCheck() {
        assertEquals(Map.of("CHK_WIDTH", "WIDTH > 0", "CHK_OVERRIDE", "OTHER_HEIGHT > 0"), constraints("CHK_R2", PartCollection.class, Part.class));
    }

    @Test
    public void differentConstraintsKeepTheirName() {
        assertEquals(Map.of("CHK_SAME", "ID > 0"), constraints("CHK_F", FirstSameName.class, SecondSameName.class));
        assertEquals(Map.of("CHK_SAME", "ID > 1"), constraints("CHK_G", FirstSameName.class, SecondSameName.class));
    }

    @Test
    public void generatedNameIsNotTheOneOfAUniqueConstraint() {
        assertEquals(Map.of("CHK_CHK_H_2", "ID > 0"), constraints("CHK_H", UniqueName.class));
    }

    @Test
    public void lineBreaks() {
        assertEquals(Map.of("CHK_LINES", "ID > 0 AND ID < 100", "CHK_LITERAL", "NAME <> 'a\n b' AND ID > 0", "CHK_COMMENT", "ID > 0 -- positive\nAND ID < 100",
                "CHK_BLOCK", "/* don't */ NAME <> 'a\n b'", "CHK_ESCAPE", "NAME <> 'it\\'s' AND NAME <> 'a\n b'", "CHK_HASH", "ID > 0 # positive\nAND ID < 100"),
                constraints("CHK_I", LineBreaks.class));
    }

    // The checks have the names that would be generated for the unique and the foreign key.
    @Test
    public void declaredNameOfAGeneratedKey() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraintsKeyNames")
                .managedClass(Payment.class).managedClass(Target.class)
                .property(PersistenceConfiguration.SCHEMAGEN_DATABASE_ACTION, "drop-and-create");
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            factory.runInTransaction(em -> em.persist(new Payment(1, 1, 1)));
            assertThrows(PersistenceException.class,
                    () -> factory.runInTransaction(em -> em.persist(new Payment(2, 1, 1))));
            assertThrows(PersistenceException.class, () -> factory.runInTransaction(
                    em -> em.createNativeQuery("INSERT INTO CHK_PAY (ID, CODE, ACC_ID) VALUES (3, 3, 99)").executeUpdate()));
        }
    }

    // Only a check that can be in the same schema as a key takes its name.
    @Test
    public void declaredNamesOfOtherSchemas() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraintsSchemas")
                .managedClass(NamedLikeKeys.class).managedClass(Keys.class).managedClass(CatalogKeys.class)
                .managedClass(Target.class);
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            String script = script(factory);
            assertTrue(script, script.contains("CHK_B.CHK_KEYS ADD CONSTRAINT UNQ_CHK_KEYS_0 UNIQUE"));
            assertTrue(script, script.contains("ADD CONSTRAINT FK_CHK_KEYS_ACC_ID FOREIGN KEY"));
            // The same schema, qualified with its catalog
            assertTrue(script, script.contains("CHK_CAT.CHK_A.CHK_CATALOG ADD CONSTRAINT UNQ_CHK_CATALOG_1 UNIQUE"));
        }
    }

    // The database does not distinguish the case of the names, so none of them is used.
    @Test
    public void namesDifferingInCase() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraintsCase")
                .managedClass(LowerCaseName.class).managedClass(UpperCaseName.class)
                .property(PersistenceConfiguration.SCHEMAGEN_DATABASE_ACTION, "drop-and-create");
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            factory.runInTransaction(em -> {
                LowerCaseName lower = new LowerCaseName();
                lower.id = 1;
                em.persist(lower);
                UpperCaseName upper = new UpperCaseName();
                upper.id = 1;
                em.persist(upper);
            });
            assertFalse(script(factory), script(factory).toUpperCase(Locale.ROOT).contains("CONSTRAINT CHK_SAME "));
        }
    }

    // The key column of the subclass table is checked, not the one of the parent table.
    @Test
    public void primaryKeyJoinColumnOfASubclass() {
        Assume.assumeTrue(session(emf).getPlatform().supportsCheckConstraints());
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraintsSubclass")
                .managedClass(Base.class).managedClass(Sub.class).managedClass(Target.class)
                .property(PersistenceConfiguration.SCHEMAGEN_DATABASE_ACTION, "drop-and-create");
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            factory.runInTransaction(em -> em.persist(new Base(-1)));
            assertEquals(Map.of("SUB_ONLY", "ID > 0"), constraints(factory, "CHK_SUB"));
            assertEquals(Map.of(), constraints(factory, "CHK_BASE"));
            assertThrows(PersistenceException.class, () -> factory.runInTransaction(em -> em.persist(new Sub(-2))));
        }
    }

    // An entity table and a generator table would get the same generated name, and the next one is declared.
    @Test
    public void generatedNamesOfEntityAndGeneratorTables() {
        Assume.assumeTrue(session(xmlEmf).getPlatform().supportsCheckConstraints());
        String script = script(xmlEmf);
        assertTrue(script, script.contains("CONSTRAINT CHK_CHK_RCPT_SEQ_3 CHECK (SEQ_COUNT > -1)"));
        assertTrue(xmlEmf.callInTransaction(em -> {
            XmlReceipt receipt = new XmlReceipt();
            receipt.total = 1;
            em.persist(receipt);
            return receipt.id;
        }) > 0);
    }

    // Oracle shortens the replacement of the foreign key name to what the unique key got.
    @Test
    public void shortenedNamesOfKeys() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraintsShortNames")
                .managedClass(TransactionDetail.class).managedClass(Target.class)
                .property("eclipselink.target-database", "org.eclipse.persistence.platform.database.OraclePlatform");
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            String script = script(factory);
            Matcher matcher = Pattern.compile("ADD CONSTRAINT (\\S+) (UNIQUE|FOREIGN KEY)").matcher(script);
            List<String> names = new ArrayList<>();
            while (matcher.find()) {
                names.add(matcher.group(1));
            }
            assertEquals(script, 2, names.size());
            assertEquals(script, 2, Set.copyOf(names).size());
            assertFalse(script, names.contains("CUSTOMER_TRANSACTION_DETAIL_AC"));
        }
    }

    // Both sides of the relationship lead to the foreign key, whose name is taken by a check.
    @Test
    public void renamedForeignKeyOfABidirectionalRelationship() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraintsBidirectional")
                .managedClass(Invoice.class).managedClass(Customer.class);
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            String script = script(factory);
            assertEquals(script, 2, script.split("FOREIGN KEY", -1).length);
        }
    }

    // The join table of an override is processed twice.
    @Test
    public void joinTableOfAnEmbeddedAssociationOverride() {
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraintsOverride")
                .managedClass(Holder.class).managedClass(Tags.class).managedClass(Target.class);
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            assertEquals(Map.of("POS", "OWNER_ID > 0"), constraints(factory, "CHK_HOLDER_TAGS"));
        }
    }

    @Test
    public void delimitedIdentifiers() {
        try (EntityManagerFactory factory = new PersistenceConfiguration("DelimitedCheckConstraints")
                .mappingFile("META-INF/schema-check-constraints-delimited.xml")
                .property(PersistenceConfiguration.SCHEMAGEN_DATABASE_ACTION, "drop-and-create")
                .createEntityManagerFactory()) {
            String start = session(factory).getPlatform().getStartDelimiter();
            String end = session(factory).getPlatform().getEndDelimiter();
            // The database accepts the names.
            factory.runInTransaction(em -> {
                Delimited delimited = new Delimited();
                delimited.amount = 1;
                em.persist(delimited);
            });
            assertEquals(Set.of(start + "Mixed Table" + end, start + "Mixed Column" + end,
                    start + "High \"priority\"".replace(end, end + end) + end),
                    constraints(factory, start + "Chk Mixed" + end).keySet());
        }
    }

    @Test
    public void xmlConstraints() {
        assertEquals(Map.of("XCHK_TABLE", "AMOUNT < 1000", "XCHK_AMOUNT", "AMOUNT > 0", "XCHK_TARGET", "TARGET_ID > 0"),
                constraints(xmlEmf, "XCHK_CHECKED"));
        assertEquals(Map.of("XCHK_SECOND", "NOTE <> 'x'", "XCHK_SECOND_ID", "SECOND_ID > 0"), constraints(xmlEmf, "XCHK_SECOND"));
        assertEquals(Map.of("XCHK_JOIN", "SOURCE_ID <> LINK_ID"), constraints(xmlEmf, "XCHK_JOINED"));
        assertEquals(Map.of("XCHK_COLLECTION", "SCORE < 10", "XCHK_KEY", "SCORE_KEY > 0"), constraints(xmlEmf, "XCHK_SCORES"));
    }

    @Test
    public void scripts() {
        Assume.assumeTrue(session(emf).getPlatform().supportsCheckConstraints());
        String script = script(emf);
        assertTrue(script, script.contains("CHECK (AMOUNT > 0)"));
        assertTrue(script, script.contains("CHECK (PRICE > 0)"));
        // The options follow the constraint.
        assertEquals(script, 2, script.split("/\\* CHK options \\*/", -1).length);
        assertTrue(script, script.matches("(?s).*CHECK \\(AMOUNT < 1000\\)[^,]*/\\* CHK options \\*/.*"));
        String xmlScript = script(xmlEmf);
        assertTrue(xmlScript, xmlScript.contains("CHECK (SEQ_COUNT >= 0)"));
    }

    // The name that would be generated first is declared by a later constraint.
    @Test
    public void constraintsOfASequenceTable() {
        Assume.assumeTrue(session(xmlEmf).getPlatform().supportsCheckConstraints());
        String script = script(xmlEmf);
        assertTrue(script, script.contains("CONSTRAINT CHK_XCHK_SEQ_2 CHECK (SEQ_COUNT >= 0)"));
        assertTrue(script, script.contains("CONSTRAINT CHK_XCHK_SEQ_1 CHECK (SEQ_COUNT < 100000)"));
        assertTrue(xmlEmf.callInTransaction(em -> {
            XmlTarget target = new XmlTarget();
            target.id = 1;
            em.persist(target);
            XmlChecked checked = new XmlChecked();
            checked.amount = 1;
            checked.target = target;
            em.persist(checked);
            return checked.id;
        }) > 0);
    }

    @Test
    public void columnAddedToAnExistingTable() {
        DatabaseSessionImpl session = session(emf);
        Assume.assumeTrue(session.getPlatform().supportsCheckConstraints());
        session.executeNonSelectingSQL("DROP TABLE CHK_EXTENDED");
        session.executeNonSelectingSQL("CREATE TABLE CHK_EXTENDED (ID INTEGER NOT NULL, PRIMARY KEY (ID))");
        new SchemaManager(session).extendDefaultTables(false);
        emf.runInTransaction(em -> em.persist(new Extended(1, 1)));
        assertThrows(PersistenceException.class, () -> emf.runInTransaction(em -> em.persist(new Extended(2, -1))));
    }

    private static DatabaseSessionImpl session(EntityManagerFactory factory) {
        return (DatabaseSessionImpl) factory.unwrap(JpaEntityManagerFactory.class).getDatabaseSession();
    }

    private static String script(EntityManagerFactory factory) {
        StringWriter writer = new StringWriter();
        SchemaManager schemaManager = new SchemaManager(session(factory));
        schemaManager.outputCreateDDLToWriter(writer);
        schemaManager.createDefaultTables(true);
        return writer.toString();
    }

    private static Map<String, String> constraints(String tableName, Class<?>... classes) {
        PersistenceConfiguration configuration = new PersistenceConfiguration("CheckConstraints" + tableName);
        Stream.of(classes).forEach(configuration::managedClass);
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            return constraints(factory, tableName);
        }
    }

    private static TableDefinition table(EntityManagerFactory factory, String tableName) {
        return new DefaultTableGenerator(session(factory).getProject()).generateDefaultTableCreator().getTableDefinitions().stream()
                .filter(definition -> definition.getName().equals(tableName)).findFirst().orElseThrow();
    }

    private static Map<String, String> constraints(EntityManagerFactory factory, String tableName) {
        TableDefinition table = table(factory, tableName);
        return Stream.concat(table.getCheckConstraints().stream(),
                        table.getFields().stream().flatMap(field -> field.getCheckConstraints().stream()))
                .collect(Collectors.toMap(constraint -> constraint.getName(), constraint -> constraint.getConstraint()));
    }

    @Entity(name = "CheckConstraintChecked")
    @Table(name = "CHK_ONE", check = { @CheckConstraint(name = "CHK_AMOUNT", constraint = "AMOUNT > 0"),
            @CheckConstraint(constraint = "AMOUNT < 1000", options = "/* CHK options */") })
    @SecondaryTable(name = "CHK_SECOND", check = @CheckConstraint(name = "CHK_NOTE", constraint = "NOTE <> 'x'"),
            pkJoinColumns = @PrimaryKeyJoinColumn(name = "SECOND_ID", check = @CheckConstraint(name = "CHK_SECOND_ID", constraint = "SECOND_ID > 0")))
    public static class Checked {
        @Id
        private int id;
        private int amount;
        @Column(check = @CheckConstraint(name = "CHK_PRICE", constraint = "PRICE > 0"))
        private int price;
        @Column(check = @CheckConstraint(constraint = "STOCK >= 0"))
        private int stock;
        @Column(columnDefinition = "INTEGER", check = @CheckConstraint(name = "CHK_DEFINED", constraint = "DEFINED > 0"))
        private Integer defined;
        @Column(table = "CHK_SECOND")
        private String note;
        @Embedded
        @AttributeOverride(name = "height", column = @Column(name = "OTHER_HEIGHT",
                check = @CheckConstraint(name = "CHK_HEIGHT", constraint = "OTHER_HEIGHT > 0")))
        private Part part = new Part();
        @ManyToOne
        @JoinColumn(name = "TARGET_ID", check = @CheckConstraint(name = "CHK_TARGET", constraint = "TARGET_ID > 0"))
        private Target target;
        @ManyToMany
        @JoinTable(name = "CHK_JOINED", check = @CheckConstraint(name = "CHK_JOIN", constraint = "SOURCE_ID <> LINK_ID"),
                joinColumns = @JoinColumn(name = "SOURCE_ID", check = @CheckConstraint(name = "CHK_SOURCE", constraint = "SOURCE_ID > 0")),
                inverseJoinColumns = @JoinColumn(name = "LINK_ID", check = @CheckConstraint(name = "CHK_LINK", constraint = "LINK_ID > 0")))
        private List<Target> links = new ArrayList<>();
        @ElementCollection
        @CollectionTable(name = "CHK_SCORES", check = @CheckConstraint(name = "CHK_COLLECTION", constraint = "SCORE < 10"),
                joinColumns = @JoinColumn(name = "OWNER_ID", check = @CheckConstraint(name = "CHK_OWNER", constraint = "OWNER_ID > 0")))
        @MapKeyColumn(name = "SCORE_KEY", check = @CheckConstraint(name = "CHK_KEY", constraint = "SCORE_KEY > 0"))
        @Column(name = "SCORE", check = @CheckConstraint(name = "CHK_SCORE", constraint = "SCORE > 0"))
        private Map<Integer, Integer> scores = new HashMap<>();

        public Checked() {
        }

        private Checked(int id, int amount, int price) {
            this.id = id;
            this.amount = amount;
            this.price = price;
        }
    }

    @Embeddable
    public static class Part {
        @Column(check = @CheckConstraint(name = "CHK_WIDTH", constraint = "WIDTH > 0"))
        private Integer width;
        @Column(check = @CheckConstraint(name = "CHK_REPLACED", constraint = "HEIGHT > 0"))
        private Integer height;
    }

    @Entity(name = "CheckConstraintTarget")
    @Table(name = "CHK_TARGET_TABLE")
    public static class Target {
        @Id
        private int id;
    }

    @MappedSuperclass
    public static class Parent {
        @Id
        private int id;
        @Column(name = "LEVEL_NR", check = @CheckConstraint(name = "CHK_LEVEL", constraint = "LEVEL_NR > 0"))
        private int level;
    }

    @Entity(name = "CheckConstraintFirstChild")
    @Table(name = "CHK_A")
    public static class FirstChild extends Parent {
    }

    @Entity(name = "CheckConstraintSecondChild")
    @Table(name = "CHK_B")
    public static class SecondChild extends Parent {
    }

    @Entity(name = "CheckConstraintExtended")
    @Table(name = "CHK_EXTENDED")
    public static class Extended {
        @Id
        private int id;
        @Column(name = "ADDED", check = @CheckConstraint(name = "CHK_ADDED", constraint = "ADDED > 0"))
        private int added;

        public Extended() {
        }

        private Extended(int id, int added) {
            this.id = id;
            this.added = added;
        }
    }

    @Entity(name = "CheckConstraintUnnamed")
    @Table(name = "CHK_C", check = @CheckConstraint(constraint = "ID > 0"))
    public static class Unnamed {
        @Id
        private int id;
    }

    @Entity(name = "CheckConstraintReadOnlyColumn")
    @Table(name = "CHK_D")
    public static class ReadOnlyColumn {
        @Id
        private int id;
        @Column(name = "TARGET_ID", insertable = false, updatable = false)
        private Integer readOnly;
        @ManyToOne
        @JoinColumn(name = "TARGET_ID", check = @CheckConstraint(name = "CHK_BOTH", constraint = "TARGET_ID > 1"))
        private Target target;
    }

    @Entity(name = "CheckConstraintSingleTable")
    @Table(name = "CHK_E")
    public static class SingleTable {
        @Id
        private int id;
    }

    @Entity(name = "CheckConstraintWithoutCheck")
    public static class WithoutCheck extends SingleTable {
        @Column(name = "SHARED")
        private Integer value;
    }

    @Entity(name = "CheckConstraintWithCheck")
    public static class WithCheck extends SingleTable {
        @Column(name = "SHARED", check = @CheckConstraint(name = "CHK_SHARED", constraint = "SHARED > 0"))
        private Integer value;
    }

    @Entity(name = "CheckConstraintParentColumn")
    @Table(name = "CHK_J")
    public static class ParentColumn {
        @Id
        private int id;
        @Column(name = "SHARED")
        private Integer value;
    }

    @Entity(name = "CheckConstraintChildColumn")
    public static class ChildColumn extends ParentColumn {
        @Column(name = "SHARED", insertable = false, updatable = false, check = @CheckConstraint(name = "CHK_CHILD", constraint = "SHARED > 0"))
        private Integer readOnly;
    }

    @Embeddable
    public static class TargetPart {
        @ManyToOne
        @JoinColumn(name = "TARGET_ID", check = @CheckConstraint(name = "CHK_PART", constraint = "TARGET_ID > 2"))
        private Target target;
    }

    @Embeddable
    public static class ReadOnlyPart {
        @Column(name = "TARGET_ID", insertable = false, updatable = false)
        private Integer readOnly;
    }

    @Entity(name = "CheckConstraintEntityFirst")
    @Table(name = "CHK_K")
    public static class EntityFirst {
        @Id
        private int id;
        @Column(name = "TARGET_ID", insertable = false, updatable = false)
        private Integer first;
        @Embedded
        private TargetPart second;
    }

    @Entity(name = "CheckConstraintEmbeddableFirst")
    @Table(name = "CHK_L")
    public static class EmbeddableFirst {
        @Id
        private int id;
        @Embedded
        private TargetPart first;
        @Column(name = "TARGET_ID", insertable = false, updatable = false)
        private Integer second;
    }

    @Entity(name = "CheckConstraintCheckInEntity")
    @Table(name = "CHK_M")
    public static class CheckInEntity {
        @Id
        private int id;
        @Embedded
        private ReadOnlyPart first;
        @ManyToOne
        @JoinColumn(name = "TARGET_ID", check = @CheckConstraint(name = "CHK_ENTITY", constraint = "TARGET_ID > 3"))
        private Target second;
    }

    @Embeddable
    public static class Key {
        @Column(name = "KEY_PART", check = @CheckConstraint(name = "CHK_KEY_PART", constraint = "KEY_PART > 0"))
        private int part;

        @Override
        public boolean equals(Object object) {
            return object instanceof Key other && part == other.part;
        }

        @Override
        public int hashCode() {
            return part;
        }
    }

    @Entity(name = "CheckConstraintSharedKey")
    @Table(name = "CHK_N")
    public static class SharedKey {
        @EmbeddedId
        private Key id;
        @ManyToOne
        @JoinColumn(name = "KEY_PART", insertable = false, updatable = false, check = @CheckConstraint(name = "CHK_KEY_TARGET", constraint = "KEY_PART > 1"))
        private Target target;
    }

    @Entity(name = "CheckConstraintTwoEmbeddables")
    @Table(name = "CHK_O")
    public static class TwoEmbeddables {
        @Id
        private int id;
        @Embedded
        private ReadOnlyPart first;
        @Embedded
        private TargetPart second;
    }

    @Entity(name = "CheckConstraintSecondaryKey")
    @Table(name = "CHK_P")
    @SecondaryTable(name = "CHK_P2", pkJoinColumns = @PrimaryKeyJoinColumn(name = "SECOND_ID",
            check = @CheckConstraint(name = "CHK_JOIN_KEY", constraint = "SECOND_ID > 0")))
    public static class SecondaryKey {
        @Id
        private int id;
        @Column(table = "CHK_P2", name = "SECOND_ID", insertable = false, updatable = false,
                check = @CheckConstraint(name = "CHK_READ_KEY", constraint = "SECOND_ID > 1"))
        private Integer readOnly;
    }

    @Entity(name = "CheckConstraintOneToOneByKey")
    @Table(name = "CHK_Q")
    public static class OneToOneByKey {
        @Id
        private int id;
        @OneToOne
        @PrimaryKeyJoinColumn(name = "ID", check = @CheckConstraint(name = "CHK_ONE_TO_ONE", constraint = "ID > 0"))
        private Target target;
    }

    @Entity(name = "CheckConstraintPartCollection")
    @Table(name = "CHK_R")
    public static class PartCollection {
        @Id
        private int id;
        @ElementCollection
        @CollectionTable(name = "CHK_R2", joinColumns = @JoinColumn(name = "OWNER_ID"))
        @AttributeOverride(name = "height", column = @Column(name = "OTHER_HEIGHT",
                check = @CheckConstraint(name = "CHK_OVERRIDE", constraint = "OTHER_HEIGHT > 0")))
        private List<Part> parts = new ArrayList<>();
    }

    @Embeddable
    public static class SharedPart {
        @ManyToOne
        @JoinColumn(name = "TARGET_ID", check = @CheckConstraint(name = "CHK_FIRST", constraint = "TARGET_ID > 4"))
        private Target first;
        @Column(name = "TARGET_ID", insertable = false, updatable = false)
        private Integer second;
        @Column(name = "OWNER_ID", insertable = false, updatable = false)
        private Integer owner;
    }

    @Entity(name = "CheckConstraintSharedCollection")
    @Table(name = "CHK_S")
    public static class SharedCollection {
        @Id
        private int id;
        @ElementCollection
        @CollectionTable(name = "CHK_S2", joinColumns = @JoinColumn(name = "OWNER_ID",
                check = @CheckConstraint(name = "CHK_COLLECTION_KEY", constraint = "OWNER_ID > 0")))
        private List<SharedPart> parts = new ArrayList<>();
    }

    @Embeddable
    public static class RenamedPart {
        @Column(name = "OWNER_ID")
        private Integer value;
    }

    @Entity(name = "CheckConstraintRenamedCollection")
    @Table(name = "CHK_T")
    public static class RenamedCollection {
        @Id
        private int id;
        @ElementCollection
        @CollectionTable(name = "CHK_T2", joinColumns = @JoinColumn(name = "OWNER_ID",
                check = @CheckConstraint(name = "CHK_RENAMED_KEY", constraint = "OWNER_ID > 0")))
        @AttributeOverride(name = "value", column = @Column(name = "RENAMED"))
        private List<RenamedPart> parts = new ArrayList<>();
    }

    @Entity(name = "CheckConstraintFirstSameName")
    @Table(name = "CHK_F", check = @CheckConstraint(name = "CHK_SAME", constraint = "ID > 0"))
    public static class FirstSameName {
        @Id
        private int id;
    }

    @Entity(name = "CheckConstraintSecondSameName")
    @Table(name = "CHK_G", check = @CheckConstraint(name = "CHK_SAME", constraint = "ID > 1"))
    public static class SecondSameName {
        @Id
        private int id;
    }

    @Entity(name = "CheckConstraintUniqueName")
    @Table(name = "CHK_H", check = @CheckConstraint(constraint = "ID > 0"),
            uniqueConstraints = @UniqueConstraint(name = "CHK_CHK_H_1", columnNames = "CODE"))
    public static class UniqueName {
        @Id
        private int id;
        private int code;
    }

    @Entity(name = "CheckConstraintLineBreaks")
    @Table(name = "CHK_I", check = {
            @CheckConstraint(name = "CHK_LINES", constraint = """
                    ID > 0
                    AND ID < 100"""),
            @CheckConstraint(name = "CHK_LITERAL", constraint = "NAME <> 'a\n b'\n AND ID > 0"),
            @CheckConstraint(name = "CHK_COMMENT", constraint = "ID > 0 -- positive\nAND ID < 100"),
            @CheckConstraint(name = "CHK_BLOCK", constraint = "/* don't */ NAME <> 'a\n b'"),
            @CheckConstraint(name = "CHK_ESCAPE", constraint = "NAME <> 'it\\'s' AND NAME <> 'a\n b'"),
            @CheckConstraint(name = "CHK_HASH", constraint = "ID > 0 # positive\nAND ID < 100") })
    public static class LineBreaks {
        @Id
        private int id;
        private String name;
    }

    @Entity(name = "CheckConstraintPayment")
    @Table(name = "CHK_PAY", uniqueConstraints = @UniqueConstraint(columnNames = "CODE"),
            check = @CheckConstraint(name = "UNQ_CHK_PAY_0", constraint = "CODE > 0"))
    public static class Payment {
        @Id
        private int id;
        @Column(name = "CODE")
        private int code;
        @ManyToOne(cascade = jakarta.persistence.CascadeType.PERSIST)
        @JoinColumn(name = "ACC_ID", check = @CheckConstraint(name = "FK_CHK_PAY_ACC_ID", constraint = "ACC_ID > 0"))
        private Target account;

        public Payment() {
        }

        Payment(int id, int code, int accountId) {
            this.id = id;
            this.code = code;
            if (id == 1) {
                account = new Target();
                account.id = accountId;
            }
        }
    }

    @Entity(name = "CheckConstraintBase")
    @Table(name = "CHK_BASE")
    @Inheritance(strategy = InheritanceType.JOINED)
    public static class Base {
        @Id
        private int id;

        public Base() {
        }

        Base(int id) {
            this.id = id;
        }
    }

    @Entity(name = "CheckConstraintSub")
    @Table(name = "CHK_SUB")
    public static class Sub extends Base {
        @OneToOne
        @PrimaryKeyJoinColumn(name = "ID", check = @CheckConstraint(name = "SUB_ONLY", constraint = "ID > 0"))
        private Target peer;

        public Sub() {
        }

        Sub(int id) {
            super(id);
        }
    }

    public static class XmlReceipt {
        private int id;
        private int total;
        private int other;
    }

    public static class Delimited {
        private int id;
        private int amount;
    }

    public static class XmlChecked {
        private int id;
        private int amount;
        private String note;
        private XmlTarget target;
        private List<XmlTarget> links = new ArrayList<>();
        private Map<Integer, Integer> scores = new HashMap<>();
    }

    public static class XmlTarget {
        private int id;
    }

    @Entity(name = "CheckConstraintNamedLikeKeys")
    @Table(name = "CHK_NAMED", schema = "CHK_A", check = {
            @CheckConstraint(name = "UNQ_CHK_KEYS_0", constraint = "ID > 0"),
            @CheckConstraint(name = "FK_CHK_KEYS_ACC_ID", constraint = "ID > 1"),
            @CheckConstraint(name = "unq_chk_catalog_0", constraint = "ID > 2")})
    public static class NamedLikeKeys {
        @Id
        private int id;
    }

    @Entity(name = "CheckConstraintKeys")
    @Table(name = "CHK_KEYS", schema = "CHK_B", uniqueConstraints = @UniqueConstraint(columnNames = "CODE"))
    public static class Keys {
        @Id
        private int id;
        @Column(name = "CODE")
        private int code;
        @ManyToOne
        @JoinColumn(name = "ACC_ID")
        private Target account;
    }

    @Entity(name = "CheckConstraintCatalogKeys")
    @Table(name = "CHK_CATALOG", catalog = "CHK_CAT", schema = "CHK_A",
            uniqueConstraints = @UniqueConstraint(columnNames = "CODE"))
    public static class CatalogKeys {
        @Id
        private int id;
        @Column(name = "CODE")
        private int code;
    }

    @Entity(name = "CheckConstraintLowerCaseName")
    @Table(name = "CHK_LOWER", check = @CheckConstraint(name = "chk_same", constraint = "ID > 0"))
    public static class LowerCaseName {
        @Id
        private int id;
    }

    @Entity(name = "CheckConstraintUpperCaseName")
    @Table(name = "CHK_UPPER", check = @CheckConstraint(name = "CHK_SAME", constraint = "ID > 0"))
    public static class UpperCaseName {
        @Id
        private int id;
    }

    @Entity(name = "CheckConstraintTransactionDetail")
    @Table(name = "CUSTOMER_TRANSACTION_DETAIL", uniqueConstraints = @UniqueConstraint(columnNames = "CODE"),
            check = @CheckConstraint(name = "CUSTOMER_TRANSACTION_DETAIL_AC", constraint = "ID > 0"))
    public static class TransactionDetail {
        @Id
        private int id;
        @Column(name = "CODE")
        private int code;
        @ManyToOne
        @JoinColumn(name = "AC")
        private Target account;
    }

    @Entity(name = "CheckConstraintInvoice")
    @Table(name = "CHK_INVOICE", check = @CheckConstraint(name = "FK_CHK_INVOICE_CUSTOMER_ID", constraint = "ID > 0"))
    public static class Invoice {
        @Id
        private int id;
        @ManyToOne
        @JoinColumn(name = "CUSTOMER_ID")
        private Customer customer;
    }

    @Entity(name = "CheckConstraintCustomer")
    @Table(name = "CHK_CUSTOMER")
    public static class Customer {
        @Id
        private int id;
        @OneToMany(mappedBy = "customer")
        private List<Invoice> invoices;
    }

    @Embeddable
    public static class Tags {
        @ManyToMany
        private List<Target> targets;
    }

    @Entity(name = "CheckConstraintHolder")
    @Table(name = "CHK_HOLDER")
    public static class Holder {
        @Id
        private int id;
        @Embedded
        @AssociationOverride(name = "targets", joinTable = @JoinTable(name = "CHK_HOLDER_TAGS",
                joinColumns = @JoinColumn(name = "OWNER_ID"), inverseJoinColumns = @JoinColumn(name = "TARGET_ID"),
                check = @CheckConstraint(name = "POS", constraint = "OWNER_ID > 0")))
        private Tags tags;
    }

}
