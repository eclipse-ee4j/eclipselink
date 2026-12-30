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
package org.eclipse.persistence.internal.jpa.metadata;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.helper.DatabaseTable;
import org.eclipse.persistence.internal.jpa.deployment.PersistenceUnitProcessor;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAsmFactory;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.defaults.DefaultsModels;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.implicit.ImplicitModels;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.mixed.MixedModels;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.names.NamesEntity;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.other.OtherModels;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.qualified.QualifiedEntity;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.repeated.RepeatedModels;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.uuid.UuidModels;
import org.eclipse.persistence.internal.jpa.metadata.packagegenerators.schemas.SchemaModels;
import org.eclipse.persistence.internal.jpa.metadata.sequencing.SequenceGeneratorMetadata;
import org.eclipse.persistence.internal.jpa.metadata.sequencing.TableGeneratorMetadata;
import org.eclipse.persistence.platform.database.H2Platform;
import org.eclipse.persistence.platform.database.MySQLPlatform;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.sequencing.DefaultSequence;
import org.eclipse.persistence.sequencing.NativeSequence;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.TableSequence;
import org.eclipse.persistence.sequencing.UUIDSequence;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Generators and stored procedure queries declared on package descriptors. */
class PackageGeneratorMetadataTest {
    private static final String SHARED = "org.eclipse.persistence.internal.jpa.metadata.packagegenerators";
    private static final String DEFAULTS = DefaultsModels.class.getPackageName();
    private static final String MIXED = MixedModels.class.getPackageName();
    private static final String QUALIFIED = QualifiedEntity.class.getPackageName();
    private static final String SCHEMAS = SchemaModels.class.getPackageName();
    private static final String REPEATED = RepeatedModels.class.getPackageName();
    private static final String IMPLICIT = ImplicitModels.class.getPackageName();

    @Test
    void repeatedNamedGeneratorsAreSharedByTheUnit() {
        ServerSession session = process(List.of(SHARED), OtherModels.BySharedSequence.class,
                OtherModels.BySharedTable.class);

        Sequence sequence = sequence(session, OtherModels.BySharedSequence.class);
        assertInstanceOf(NativeSequence.class, sequence);
        assertEquals("SECOND_SEQ", sequence.getName());
        assertEquals(7, sequence.getInitialValue());

        TableSequence table = assertInstanceOf(TableSequence.class, sequence(session, OtherModels.BySharedTable.class));
        assertEquals("FIRST_GEN", table.getTableName());
        assertEquals("firstTable", table.getName());
        assertEquals(3, table.getPreallocationSize());
    }

    @Test
    void unnamedSequenceGeneratorIsTheDefaultOfItsPackage() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.BySequence.class,
                DefaultsModels.ByOtherSequence.class);

        assertDefaultSequence("DefaultSequence_SEQ", sequence(session, DefaultsModels.BySequence.class));
        assertDefaultSequence("OtherDefaultSequence_SEQ", sequence(session, DefaultsModels.ByOtherSequence.class));
    }

    @Test
    void unnamedTableGeneratorIsTheDefaultOfItsPackage() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.ByTable.class);

        TableSequence table = assertInstanceOf(TableSequence.class, sequence(session, DefaultsModels.ByTable.class));
        assertEquals("DefaultTable", table.getName());
        assertEquals("PACKAGE_GEN", table.getTableName());
        assertEquals("GEN_KEY", table.getNameFieldName());
        assertEquals("GEN_VALUE", table.getCounterFieldName());
        assertEquals(3, table.getPreallocationSize());
    }

    @Test
    void defaultGeneratorBelongsToThePackageOfTheGeneratedValue() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.Base.class, OtherModels.Inheriting.class,
                OtherModels.BySequence.class);

        assertDefaultSequence("InheritedGeneratedValue_SEQ", sequence(session, OtherModels.Inheriting.class));
        assertEquals(MetadataProject.DEFAULT_SEQUENCE_GENERATOR, sequence(session, OtherModels.BySequence.class).getName());

        session = process(List.of(DEFAULTS), DefaultsModels.PropertyBase.class, OtherModels.InheritingProperty.class);
        assertDefaultSequence("InheritedProperty_SEQ", sequence(session, OtherModels.InheritingProperty.class));
    }

    @Test
    void defaultGeneratorOnlyReplacesTheProviderDefaultOfItsStrategy() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.ByName.class,
                DefaultsModels.WithOwnGenerator.class, DefaultsModels.ByIdentity.class, DefaultsModels.ByAuto.class);

        Sequence named = sequence(session, DefaultsModels.ByName.class);
        assertEquals("undeclared", named.getName());
        assertEquals(50, named.getPreallocationSize());
        Sequence own = sequence(session, DefaultsModels.WithOwnGenerator.class);
        assertEquals("OWN_SEQ", own.getName());
        assertEquals(2, own.getPreallocationSize());
        assertEquals(MetadataProject.DEFAULT_IDENTITY_GENERATOR, sequence(session, DefaultsModels.ByIdentity.class).getName());
        assertEquals(MetadataProject.DEFAULT_AUTO_GENERATOR,
                session.getDescriptor(DefaultsModels.ByAuto.class).getSequenceNumberName());
    }

    @Test
    void schemaOfTheUnitAppliesToPackageGenerators() {
        ServerSession session = process(List.of(SHARED, DEFAULTS), List.of("META-INF/package-generators-orm.xml"),
                DefaultsModels.BySequence.class, OtherModels.BySharedSequence.class, OtherModels.BySharedTable.class);

        assertEquals("UNIT", sequence(session, OtherModels.BySharedSequence.class).getQualifier());
        assertEquals("UNIT.FIRST_GEN", ((TableSequence) sequence(session, OtherModels.BySharedTable.class)).getTable().getQualifiedName());
        assertDefaultSequence("DefaultSequence_SEQ", sequence(session, DefaultsModels.BySequence.class));
        // The generated value of this entity is declared in XML.
        TableSequence table = assertInstanceOf(TableSequence.class, sequence(session, DefaultsModels.ByTable.class));
        assertEquals("MappedInXml", table.getName());
        assertEquals("UNIT.PACKAGE_GEN", table.getTable().getQualifiedName());
        assertEquals("UNIT", table.getQualifier());
    }

    @Test
    void schemaOfATableGeneratorIsUsedInsteadOfTheOneOfTheUnit() {
        ServerSession session = process(List.of(SCHEMAS), List.of("META-INF/package-generators-orm.xml"),
                SchemaModels.ByPackage.class, SchemaModels.ByClass.class);

        for (Class<?> entity : List.of(SchemaModels.ByPackage.class, SchemaModels.ByClass.class)) {
            assertEquals("OWN", sequence(session, entity).getQualifier());
        }
    }

    @Test
    void schemaKeepsItsDelimiters() {
        ServerSession session = process(List.of(SCHEMAS), List.of("META-INF/package-generators-quoted-orm.xml"),
                SchemaModels.ByPackage.class, SchemaModels.ByQuotedSchema.class, SchemaModels.ByCatalog.class,
                OtherModels.ByTable.class);

        assertEquals("OWN", sequence(session, SchemaModels.ByPackage.class).getQualifier());
        assertEquals("\"own\"", sequence(session, SchemaModels.ByQuotedSchema.class).getQualifier());
        assertEquals("CAT.\"own\"", sequence(session, SchemaModels.ByCatalog.class).getQualifier());
        // Not a package default, but the default generator of the unit.
        assertEquals("\"unit\"", sequence(session, OtherModels.ByTable.class).getQualifier());
    }

    @Test
    void schemaInTheNameOfATableIsKept() {
        ServerSession session = process(List.of(), SchemaModels.SchemaInTableName.class, SchemaModels.DotInTableName.class);

        assertEquals("CAT.S1.GEN", connectedTableName(session, SchemaModels.SchemaInTableName.class));
        assertEquals("S1.\"G.EN\"", connectedTableName(session, SchemaModels.DotInTableName.class));
    }

    @Test
    void schemaInTheNameOfATableIsUsedInsteadOfTheOneOfTheUnit() {
        ServerSession session = process(List.of(), List.of("META-INF/package-generators-orm.xml"),
                SchemaModels.SchemaOnlyInTableName.class, SchemaModels.SchemaInTableName.class,
                SchemaModels.DotInTableName.class);
        ServerSession packageSession = process(List.of(QUALIFIED), List.of("META-INF/package-generators-orm.xml"), QualifiedEntity.class);

        assertEquals("UNIT", session.getLogin().getTableQualifier());
        assertEquals("S1.GEN", connectedTableName(session, SchemaModels.SchemaOnlyInTableName.class));
        assertEquals("CAT.S1.GEN", connectedTableName(session, SchemaModels.SchemaInTableName.class));
        assertEquals("S1.\"G.EN\"", connectedTableName(session, SchemaModels.DotInTableName.class));
        assertEquals("PKG.\"Pkg_Ids\"", connectedTableName(packageSession, QualifiedEntity.class));
    }

    @Test
    void defaultsOnlyCompleteTheNameOfATable() {
        assertEquals("C.S.GEN", tableName(null, null, "GEN"));
        assertEquals("C.S1.GEN", tableName(null, "S1", "GEN"));
        assertEquals("C1.S.GEN", tableName("C1", null, "GEN"));
        assertEquals("C.S1.GEN", tableName(null, null, "S1.GEN"));
        assertEquals("C1.S1.GEN", tableName(null, null, "C1.S1.GEN"));
        assertEquals("C1.S1.GEN", tableName("C1", null, "S1.GEN"));
        assertEquals("C1.S1.GEN", tableName(null, "C1", "S1.GEN"));
        assertEquals("C1.S1.GEN", tableName("C1", "S1", "C1.S1.GEN"));
        assertEquals("C.S1.GEN", tableName(null, "S1", "S1.GEN"));
        assertEquals("C.S1.GEN", tableName(null, "s1", "S1.GEN"));
        assertEquals("\"s1\".\"S1\".GEN", tableName(null, "\"s1\"", "\"S1\".GEN"));
        assertEquals("C.\"S1\".GEN", tableName(null, "S1", "\"S1\".GEN"));
        assertEquals("C.GEN", tableName(null, null, "C.GEN"));
        assertEquals("C1.S2.S1.GEN", tableName("C1", "S2", "S1.GEN"));
        assertEquals("C.S.\"G.en\"", tableName(null, null, "\"G.en\""));
        assertEquals("C.\"s.1\".\"G.en\"", tableName(null, null, "\"s.1\".\"G.en\""));
    }

    @Test
    void declaredCatalogIsNotLeftOutOfATableName() {
        assertEquals("BILLING.BILLING.GEN", tableName("BILLING", null, "BILLING.GEN"));
        assertEquals("C1.C1.GEN", tableName("C1", null, "C1.GEN"));
    }

    @Test
    void sequenceNameCanContainItsSchema() {
        assertEquals("PKG.INV_SEQ", sequenceName(null, null, "PKG.INV_SEQ"));
        assertEquals("C1.PKG.INV_SEQ", sequenceName("C1", null, "PKG.INV_SEQ"));
        assertEquals("PKG.INV_SEQ", sequenceName(null, "PKG", "PKG.INV_SEQ"));
        assertEquals("S.INV_SEQ", sequenceName(null, null, "INV_SEQ"));
    }

    private static String sequenceName(String catalog, String schema, String name) {
        MetadataLogger logger = new MetadataLogger(new ServerSession(new Project(new DatabaseLogin())));
        SequenceGeneratorMetadata generator = new SequenceGeneratorMetadata(name, 1, catalog, schema, false);
        generator.applyDefaults(null, "S", logger);
        Sequence sequence = generator.process(logger, "generator");
        return sequence.getQualified(sequence.getName());
    }

    private static String tableName(String catalog, String schema, String table) {
        MetadataLogger logger = new MetadataLogger(new ServerSession(new Project(new DatabaseLogin())));
        TableGeneratorMetadata generator = generator(logger, catalog, schema, table);
        project().addTableGenerator(generator, "C", "S", null);
        return generator.process(logger, null).getQualifiedTableName();
    }

    private static TableGeneratorMetadata generator(MetadataLogger logger, String catalog, String schema, String table) {
        TableGeneratorMetadata generator = new TableGeneratorMetadata("ROW");
        generator.setAccessibleObject(new MetadataClass(
                new MetadataAsmFactory(logger, PackageGeneratorMetadataTest.class.getClassLoader()), "Entity"));
        generator.setGeneratorName("generator");
        generator.setCatalog(catalog);
        generator.setSchema(schema);
        generator.setName(table);
        return generator;
    }

    @Test
    void quotedTableIsUsedWithTheDelimitersOfThePlatform() {
        ServerSession session = process(List.of(QUALIFIED), QualifiedEntity.class);
        TableSequence sequence = (TableSequence) sequence(session, QualifiedEntity.class);
        sequence.onConnect(new MySQLPlatform());

        assertEquals("PKG.`Pkg_Ids`", sequence.getQualifiedTableName());
        assertEquals("PKG.`Pkg_Ids`", sequence.getTableIndexes().get(0).getTargetTable());
        assertEquals("INDEX_Pkg_Ids_SEQ_COUNT", sequence.getTableIndexes().get(0).getName());
    }

    @Test
    void delimitedIdentifiersApplyToPackageGenerators() {
        ServerSession session = process(List.of(MIXED, QUALIFIED), List.of("META-INF/package-generators-delimited-orm.xml"),
                MixedModels.ByDirectTable.class, MixedModels.ByPlainTable.class, MixedModels.ByDirectSequence.class,
                MixedModels.ByRepeatedSequence.class, MixedModels.ByDefaultSequence.class, QualifiedEntity.class);

        // With delimited identifiers, the quotes of the name are part of it.
        assertEquals("\"PKG\".\"\"\"Pkg_Ids\"\"\"", connectedTableName(session, QualifiedEntity.class));
        TableSequence columns = (TableSequence) sequence(session, MixedModels.ByPlainTable.class);
        assertEquals("\"SEQ_NAME\"", columns.getNameFieldName());
        assertEquals("\"SEQ_COUNT\"", columns.getCounterFieldName());
        assertEquals("\"own\".\"Plain\"", connectedTableName(session, MixedModels.ByPlainTable.class));
        assertEquals("\"own\".\"Repeated\"", qualifiedName(sequence(session, MixedModels.ByRepeatedSequence.class)));
        assertEquals("\"unit\".\"Default\"", qualifiedName(sequence(session, MixedModels.ByDefaultSequence.class)));
        // These were not ignored before, so existing databases have them without delimiters.
        assertEquals("unit.Direct", connectedTableName(session, MixedModels.ByDirectTable.class));
        assertEquals("unit.Direct", qualifiedName(sequence(session, MixedModels.ByDirectSequence.class)));
    }

    private static String qualifiedName(Sequence sequence) {
        return sequence.getQualified(sequence.getName());
    }

    @Test
    void directGeneratorNextToAContainerIsNotRepeated() {
        ServerSession session = process(List.of(MIXED), MixedModels.ByDirectTable.class, MixedModels.ByRepeatedTable.class);

        assertEquals("Direct", connectedTableName(session, MixedModels.ByDirectTable.class));
        assertEquals("\"Repeated\"", connectedTableName(session, MixedModels.ByRepeatedTable.class));
    }

    // Existing databases have their counters there.
    @Test
    void quotedTableOfAClassLevelGeneratorIsStillUsedWithoutDelimiters() {
        ServerSession session = process(List.of(), SchemaModels.ByQuotedTable.class);

        assertEquals("\"own\".Gen_Ids", connectedTableName(session, SchemaModels.ByQuotedTable.class));

        for (boolean isRepeated : new boolean[] {false, true}) {
            MetadataLogger logger = new MetadataLogger(new ServerSession(new Project(new DatabaseLogin())));
            TableGeneratorMetadata generator = generator(logger, null, null, "\"Gen\"");
            project().addPackageTableGenerator(generator, "package", isRepeated);
            // Repeated generators of a package were ignored before.
            assertEquals(isRepeated ? "\"Gen\"" : "Gen", generator.process(logger, null).getQualifiedTableName());
        }
    }

    @Test
    void delimitedColumnsUseTheDelimitersOfThePlatform() {
        ServerSession session = process(List.of(MIXED), List.of("META-INF/package-generators-delimited-orm.xml"),
                MixedModels.ByPlainTable.class);
        TableSequence sequence = (TableSequence) sequence(session, MixedModels.ByPlainTable.class);
        sequence.onConnect(new MySQLPlatform());

        assertEquals("`own`.`Plain`", sequence.getQualifiedTableName());
        assertEquals("`SEQ_NAME`", sequence.getNameFieldName());
        assertEquals("`SEQ_COUNT`", sequence.getCounterFieldName());
    }

    @Test
    void delimitedColumnsAreNotUsedAsParameterNames() {
        TableSequence sequence = new TableSequence("row", "\"Gen\"", "\"Row Key\"", "\"Next Value\"");
        sequence.onConnect(new H2Platform());

        assertEquals("SELECT \"Next Value\" FROM \"Gen\" WHERE \"Row Key\" = #SEQ_NAME", sequence.getSelectQuery().getSQLString());
        assertEquals(List.of("SEQ_NAME"), sequence.getSelectQuery().getArguments());
        assertEquals(List.of("SEQ_NAME", "PREALLOC_SIZE"), sequence.getUpdateQuery().getArguments());
    }

    @Test
    void schemaInTheNameOfASequenceReplacesTheOneOfThePlatform() {
        H2Platform platform = new H2Platform();
        platform.setTableQualifier("UNIT");

        assertEquals("CALL NEXT VALUE FOR PKG.INV_SEQ", nextValueSQL("PKG.INV_SEQ", platform));
        assertEquals("CALL NEXT VALUE FOR UNIT.INV_SEQ", nextValueSQL("INV_SEQ", platform));
    }

    private static String nextValueSQL(String name, H2Platform platform) {
        String sequenceName = name;
        class Query extends NativeSequence {
            Query() {
                super(sequenceName, 1, false);
            }

            String sql() {
                return buildSelectQuery(sequenceName, 1).getSQLString();
            }
        }
        Query sequence = new Query();
        sequence.onConnect(platform);
        return sequence.sql();
    }

    private static String connectedTableName(ServerSession session, Class<?> entity) {
        TableSequence sequence = (TableSequence) sequence(session, entity);
        sequence.onConnect(session.getLogin().getDatasourcePlatform());
        return sequence.getQualifiedTableName();
    }

    @Test
    void undeclaredPackageDoesNotProvideDefaultGenerators() {
        ServerSession session = process(List.of(), DefaultsModels.BySequence.class);

        assertEquals(MetadataProject.DEFAULT_SEQUENCE_GENERATOR, sequence(session, DefaultsModels.BySequence.class).getName());
    }

    @Test
    void differentUnnamedGeneratorsOfOnePackageConflict() {
        assertThrows(ValidationException.class,
                () -> process(List.of(SHARED + ".conflict"), OtherModels.BySequence.class));
    }

    @Test
    void sequenceAndRowOfDefaultGeneratorsMustHaveDifferentNames() {
        assertThrows(ValidationException.class, () -> process(List.of(SHARED + ".names"), NamesEntity.class, NamesEntity.Row.class));
    }

    @Test
    void defaultGeneratorsMustNotShareANameWithOtherGenerators() {
        assertThrows(ValidationException.class, () -> process(List.of(DEFAULTS), DefaultsModels.ByTable.class,
                DefaultsModels.WithSequenceOfRow.class));
        assertThrows(ValidationException.class, () -> process(List.of(DEFAULTS), DefaultsModels.BySequence.class,
                DefaultsModels.WithRowOfSequence.class));
        assertThrows(ValidationException.class, () -> process(List.of(DEFAULTS), DefaultsModels.ByTable.class,
                DefaultsModels.WithRowInOtherTable.class));
    }

    @Test
    void sequencesWithTheNameOfADefaultMustBeEqualToIt() {
        assertAccepted(table("GEN", "S1"), table("GEN", "S1"));
        assertRefused(table("GEN", "S1"), table("GEN", ""));
        assertRefused(table("GEN", "S1"), table("OTHER", "S1"));

        assertAccepted(sequence("S1", 5, 1), sequence("S1", 5, 1));
        assertRefused(sequence("S1", 5, 1), sequence("", 5, 1));
        assertRefused(sequence("S1", 5, 1), sequence("S1", 6, 1));
        assertRefused(sequence("S1", 5, 1), sequence("S1", 5, 2));
        assertRefused(sequence("S1", 5, 1), table("GEN", "S1"));
    }

    @Test
    void namesOfOneDatabaseSequenceMustHaveOneDefinition() {
        assertRefused(sequence("Order_SEQ", "", 5), sequence("ORDER_SEQ", "", 1));
        assertRefused(sequence("Order_SEQ", "", 5), sequence("\"ORDER_SEQ\"", "", 1));
        assertRefused(sequence("Order_SEQ", "S1", 5), sequence("ORDER_SEQ", "", 1));
        assertRefused(sequence("Order_SEQ", "C.S1", 5), sequence("ORDER_SEQ", "s1", 1));
        assertRefused(sequence("S1.ORDER_SEQ", "", 5), sequence("ORDER_SEQ", "S1", 1));
        assertRefused(sequence("\"S.1\".\"ORDER.SEQ\"", "", 5), sequence("\"ORDER.SEQ\"", "\"S.1\"", 1));
        assertRefused(sequence("Order_SEQ", "REVIEW.\"SHOP\"", 5), sequence("ORDER_SEQ", "REVIEW.SHOP", 1));
        assertRefused(sequence("Order_SEQ", "\"REVIEW\".Shop", 5), sequence("ORDER_SEQ", "review.\"SHOP\"", 1));
        assertRefused(sequence("REVIEW.\"SHOP\".Order_SEQ", "", 5), sequence("SHOP.ORDER_SEQ", "REVIEW", 1));
        assertRefused(sequence("Order_SEQ", "`REVIEW`.[SHOP]", 5), sequence("[ORDER_SEQ]", "review.\"SHOP\"", 1));
        assertRefused(sequence("`Order.SEQ`", "", 5), sequence("[Order.SEQ]", "", 1));
        assertRefused(sequence("Seq_Gen", "", 5), new DefaultSequence("SEQ_GEN"));

        assertAccepted(sequence("Order_SEQ", "", 5), sequence("ORDER_SEQ", "", 5));
        assertAccepted(sequence("\"Order_SEQ\"", "", 5), sequence("\"ORDER_SEQ\"", "", 1));
        assertAccepted(sequence("\"Order.SEQ\"", "", 5), sequence("\"ORDER.SEQ\"", "", 1));
        assertAccepted(sequence("Order_SEQ", "S1", 5), sequence("ORDER_SEQ", "S2", 1));
        assertAccepted(sequence("S1.ORDER_SEQ", "", 5), sequence("ORDER_SEQ", "S2", 1));
        assertAccepted(sequence("Order_SEQ", "C1.S1", 5), sequence("ORDER_SEQ", "C2.S1", 1));
        assertAccepted(sequence("Order_SEQ", "REVIEW.\"Shop\"", 5), sequence("ORDER_SEQ", "REVIEW.\"SHOP\"", 1));
        assertAccepted(sequence("Order_SEQ", "\"REVIEW.SHOP\"", 5), sequence("ORDER_SEQ", "REVIEW.SHOP", 1));
        // The names are different rows.
        assertAccepted(new TableSequence("Order", 5), new TableSequence("ORDER", 1));
        assertAccepted(new TableSequence("Order", 5), sequence("ORDER", "", 1));
    }

    @Test
    void repeatedGeneratorsMustNotReplaceOtherGenerators() {
        assertRepeatedRefused(RepeatedModels.BookRow.class, RepeatedModels.InvoiceRow.class);
        assertRepeatedRefused(RepeatedModels.BookSequence.class, RepeatedModels.InvoiceSequence.class);
        assertRepeatedRefused(RepeatedModels.BookRow.class, RepeatedModels.ClassRow.class);
        assertRepeatedRefused(RepeatedModels.BookRow.class, RepeatedModels.SequenceOfRow.class);
        assertRepeatedRefused(RepeatedModels.Implicit.class, RepeatedModels.NamedAuto.class);
        // The generator SEQ_GEN of the package defines the sequence of AUTO.
        assertRepeatedRefused(RepeatedModels.Auto.class, RepeatedModels.ClassAuto.class);
    }

    @Test
    void repeatedGeneratorWithTheNameOfTheUuidDefaultDoesNotCreateUuids() {
        ServerSession session = process(List.of(SHARED + ".uuid"), UuidModels.ByUuid.class);

        assertInstanceOf(UUIDSequence.class, sequence(session, UuidModels.ByUuid.class));
        assertThrows(ValidationException.class, () -> process(List.of(SHARED + ".uuid"), UuidModels.ByUuid.class,
                UuidModels.ByName.class));
    }

    @Test
    void repeatedGeneratorsCanShareACounter() {
        // The conflicting generators of the package are not used.
        ServerSession session = process(List.of(REPEATED), RepeatedModels.BookRow.class, RepeatedModels.BookRowAgain.class,
                RepeatedModels.OtherRow.class, RepeatedModels.BookSequence.class, RepeatedModels.BookSequenceAgain.class);

        for (Class<?> entity : List.of(RepeatedModels.BookRow.class, RepeatedModels.BookRowAgain.class, RepeatedModels.OtherRow.class)) {
            assertEquals("BOOK_IDS", ((TableSequence) sequence(session, entity)).getTableName());
        }
        assertEquals("OTHER_ID", sequence(session, RepeatedModels.OtherRow.class).getName());
        for (Class<?> entity : List.of(RepeatedModels.BookSequence.class, RepeatedModels.BookSequenceAgain.class)) {
            assertEquals("LIBRARY", sequence(session, entity).getQualifier());
        }
    }

    @Test
    void sequenceWithTheNameOfARowIsOnlyRefusedWithoutARepeatedGenerator() {
        ServerSession session = process(List.of(REPEATED), RepeatedModels.BookRow.class, RepeatedModels.DeclaresSequence.class);
        assertEquals("BOOK_IDS", ((TableSequence) sequence(session, RepeatedModels.BookRow.class)).getTableName());

        // Generators of classes are refused even if they are not used.
        assertThrows(ValidationException.class,
                () -> process(List.of(), RepeatedModels.ClassRow.class, RepeatedModels.DeclaresSequence.class));
    }

    @Test
    void generatorsThatAreNotRepeatedAreNotRefused() {
        process(List.of(REPEATED), RepeatedModels.ClassRow.class, RepeatedModels.OtherClassRow.class);
        process(List.of(REPEATED), RepeatedModels.ClassSequence.class, RepeatedModels.OtherClassSequence.class);
        process(List.of(SHARED + ".single"), RepeatedModels.SingleRow.class, RepeatedModels.ClassRow.class);
        process(List.of(SHARED + ".single"), RepeatedModels.SingleSequence.class, RepeatedModels.ClassSequence.class);
    }

    @Test
    void defaultMustNotReplaceIdentityOrImplicitSequences() {
        NativeSequence identity = new NativeSequence("SAME", 5, 1, true);
        assertRefused(sequence("", 5, 1), identity);

        assertThrows(ValidationException.class, () -> process(List.of(IMPLICIT), ImplicitModels.ByRow.class, ImplicitModels.ByAuto.class));
        assertThrows(ValidationException.class, () -> process(List.of(IMPLICIT), ImplicitModels.BySequence.class, ImplicitModels.ByNamedAuto.class));
        // Another entity that uses AUTO is no problem if nobody uses the default.
        process(List.of(IMPLICIT), ImplicitModels.ByAuto.class, ImplicitModels.ByNamedAuto.class);
    }

    @Test
    void defaultCanBeUsedByItsGeneratorName() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.BySequence.class, DefaultsModels.ByTable.class,
                OtherModels.RefersToSequence.class, OtherModels.RefersToTable.class,
                OtherModels.RefersToSequenceByAuto.class, OtherModels.RefersToTableByAuto.class,
                DefaultsModels.WithSequenceByGeneratorName.class);

        for (Class<?> entity : List.of(OtherModels.RefersToSequence.class, OtherModels.RefersToSequenceByAuto.class)) {
            assertDefaultSequence("DefaultSequence_SEQ", sequence(session, entity));
        }
        for (Class<?> entity : List.of(OtherModels.RefersToTable.class, OtherModels.RefersToTableByAuto.class,
                DefaultsModels.WithSequenceByGeneratorName.class)) {
            assertEquals("PACKAGE_GEN", ((TableSequence) sequence(session, entity)).getTableName());
        }
    }

    @Test
    void defaultDoesNotReplaceIdentityOrUuidOfItsName() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.ByTable.class,
                OtherModels.IdentityWithName.class, OtherModels.UuidWithName.class, OtherModels.UuidByAutoWithName.class);

        // The row of ByTable already has this name.
        assertEquals(MetadataProject.DEFAULT_IDENTITY_GENERATOR, sequence(session, OtherModels.IdentityWithName.class).getName());
        for (Class<?> entity : List.of(OtherModels.UuidWithName.class, OtherModels.UuidByAutoWithName.class)) {
            assertEquals(MetadataProject.DEFAULT_UUID_GENERATOR, sequence(session, entity).getName());
        }
    }

    @Test
    void declaredGeneratorIsUsedInsteadOfADefaultWithItsName() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.TableRoot.class, DefaultsModels.OnlyDeclaring.class,
                OtherModels.RefersToTableRoot.class);

        assertEquals("ROOT_GEN", ((TableSequence) sequence(session, OtherModels.RefersToTableRoot.class)).getTableName());
    }

    @Test
    void defaultIsComparedWithAllSequencesOfItsName() {
        MetadataProject project = project();
        DatabaseLogin login = new DatabaseLogin();
        // Generators with names of their own could always replace each other.
        project.useSequence(table("GEN", ""), false, "first", login);
        project.useSequence(table("OTHER", ""), false, "second", login);

        assertThrows(ValidationException.class, () -> project.useSequence(table("GEN", ""), true, "default", login));
    }

    @Test
    void unusedGeneratorsDoNotConflictWithDefaultGenerators() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.ByTable.class, DefaultsModels.OnlyDeclaring.class);

        assertEquals("PACKAGE_GEN", ((TableSequence) sequence(session, DefaultsModels.ByTable.class)).getTableName());
    }

    @Test
    void tablesOfOneHierarchyShareTheDeclaredGeneratorOfTheRoot() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.TableRoot.class, DefaultsModels.TableChild.class,
                DefaultsModels.OnlyDeclaring.class);

        for (Class<?> entity : List.of(DefaultsModels.TableRoot.class, DefaultsModels.TableChild.class)) {
            assertEquals("ROOT_GEN", ((TableSequence) sequence(session, entity)).getTableName());
        }
    }

    @Test
    void tablesOfOneHierarchyShareTheDefaultGenerator() {
        ServerSession session = process(List.of(DEFAULTS), DefaultsModels.Base.class, DefaultsModels.TableRoot.class,
                DefaultsModels.TableChild.class, DefaultsModels.SequenceRoot.class, DefaultsModels.SequenceChild.class);

        assertEquals("TableRoot", sequence(session, DefaultsModels.TableRoot.class).getName());
        assertEquals("TableRoot", sequence(session, DefaultsModels.TableChild.class).getName());
        assertDefaultSequence("SequenceRoot_SEQ", sequence(session, DefaultsModels.SequenceRoot.class));
        assertDefaultSequence("SequenceRoot_SEQ", sequence(session, DefaultsModels.SequenceChild.class));
    }

    @Test
    void repeatedStoredProcedureQueriesAreRegistered() {
        ServerSession session = process(List.of(SHARED));

        assertEquals(Set.of("packageProcedure", "otherPackageProcedure"), session.getProject().getJPAQueries().stream()
                .map(DatabaseQuery::getName).collect(Collectors.toSet()));
    }

    /** The order in which the generated values are processed must not matter. */
    private static void assertAccepted(Sequence first, Sequence second) {
        for (boolean firstIsDefault : new boolean[] {true, false}) {
            MetadataProject project = project();
            DatabaseLogin login = new DatabaseLogin();
            project.useSequence(first, firstIsDefault, "first", login);
            project.useSequence(second, !firstIsDefault, "second", login);
        }
    }

    private static void assertRefused(Sequence first, Sequence second) {
        for (boolean firstIsDefault : new boolean[] {true, false}) {
            MetadataProject project = project();
            DatabaseLogin login = new DatabaseLogin();
            project.useSequence(first, firstIsDefault, "first", login);
            assertThrows(ValidationException.class, () -> project.useSequence(second, !firstIsDefault, "second", login));
        }
    }

    private static void assertRepeatedRefused(Class<?>... classes) {
        assertThrows(ValidationException.class, () -> process(List.of(REPEATED), classes));
    }

    private static MetadataProject project() {
        return new MetadataProject(new SEPersistenceUnitInfo(), new ServerSession(new Project(new DatabaseLogin())),
                false, false, false, false, false);
    }

    private static Sequence table(String table, String schema) {
        TableSequence sequence = new TableSequence("SAME", 5);
        sequence.setTable(new DatabaseTable(table, schema));
        return sequence;
    }

    private static Sequence sequence(String name, String schema, int allocationSize) {
        NativeSequence sequence = new NativeSequence(name, allocationSize, false);
        sequence.setQualifier(schema);
        return sequence;
    }

    private static Sequence sequence(String schema, int allocationSize, int initialValue) {
        NativeSequence sequence = new NativeSequence("SAME", allocationSize, initialValue, false);
        sequence.setQualifier(schema);
        return sequence;
    }

    private static void assertDefaultSequence(String name, Sequence sequence) {
        assertInstanceOf(NativeSequence.class, sequence);
        assertEquals(name, sequence.getName());
        assertEquals("PKG", sequence.getQualifier());
        assertEquals(5, sequence.getPreallocationSize());
        assertEquals(11, sequence.getInitialValue());
    }

    private static Sequence sequence(ServerSession session, Class<?> entity) {
        return session.getLogin().getSequence(session.getDescriptor(entity).getSequenceNumberName());
    }

    private static ServerSession process(List<String> packages, Class<?>... classes) {
        return process(packages, List.of(), classes);
    }

    private static ServerSession process(List<String> packages, List<String> mappingFiles, Class<?>... classes) {
        SEPersistenceUnitInfo unit = new SEPersistenceUnitInfo();
        unit.setPersistenceUnitName("package-generators");
        unit.setPersistenceXMLSchemaVersion("4.0");
        unit.setClassLoader(PackageGeneratorMetadataTest.class.getClassLoader());
        unit.setExcludeUnlistedClasses(true);
        unit.setManagedPackageDescriptors(packages);
        unit.setMappingFileNames(mappingFiles);
        unit.setManagedClassNames(Arrays.stream(classes).map(Class::getName).toList());
        ServerSession session = new ServerSession(new Project(new DatabaseLogin()));
        MetadataProcessor processor = new MetadataProcessor(unit, session, unit.getClassLoader(),
                false, false, false, false, false, Map.of(), null);
        processor.loadMappingFiles(true);
        processor.processEntityMappings(PersistenceUnitProcessor.Mode.ALL);
        processor.processORMMetadata(PersistenceUnitProcessor.Mode.ALL);
        processor.addNamedQueries();
        session.getProject().convertClassNamesToClasses(unit.getClassLoader());
        return session;
    }
}
