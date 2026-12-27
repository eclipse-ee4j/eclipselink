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
//     12/18/2026: Doug Clarke
//       - #3184: AggregateCollectionMapping ignores a lower case field translation when field names are forced to upper case
//         (with Claude Code (Anthropic) AI assistance)
package org.eclipse.persistence.testing.tests.junit.mapping;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.AggregateCollectionMapping;
import org.eclipse.persistence.mappings.AggregateObjectMapping;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.platform.database.DatabasePlatform;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.junit.Assert;
import org.junit.Test;

/**
 * The field translations of an AggregateCollectionMapping apply whatever the case of the aggregate's field name, with and
 * without {@link DatabaseLogin#setShouldForceFieldNamesToUpperCase(boolean)}. No database is needed, because the fields
 * are translated when the descriptors are initialized.
 */
public class AggregateCollectionFieldTranslationTest {

    @Test
    public void testLowerCaseField() {
        assertTranslated(false, field("part->DIRECT", false), "part->DIRECT");
    }

    @Test
    public void testLowerCaseFieldForcedToUpperCase() {
        assertTranslated(true, field("part->DIRECT", false), "part->DIRECT");
    }

    @Test
    public void testUpperCaseFieldForcedToUpperCase() {
        assertTranslated(true, field("PART_VALUE", false), "PART_VALUE");
    }

    /** JPA metadata processing creates its fields this way (bug 564260). */
    @Test
    public void testFieldComparedByUpperCaseForcedToUpperCase() {
        assertTranslated(true, field("part_value", true), "PART_value");
    }

    /** JPA metadata processing does not compare a delimited column by its upper case name. */
    @Test
    public void testDelimitedFieldForcedToUpperCase() {
        DatabaseField delimited = field("partValue", false);
        delimited.setUseDelimiters(true);
        assertTranslated(true, delimited, "partValue");
    }

    /** The primary key fields of the aggregate are translated separately from the fields of its mappings. */
    @Test
    public void testPrimaryKeyFieldForcedToUpperCase() {
        ClassDescriptor part = initialize(true, field("part->DIRECT", false), "part->DIRECT", true,
                "OWNER_PART.OWNER_ID").getReferenceDescriptor();
        Assert.assertEquals(List.of(new DatabaseField("OWNER_PART.PART_COLUMN")), part.getPrimaryKeyFields());
    }

    /** A field with an upper case name is still translated if it is looked up after the descriptor is initialized. */
    @Test
    public void testUpperCaseFieldIsTranslatedAfterInitialization() {
        ClassDescriptor part = initialize(true, field("PART_VALUE", false), "PART_VALUE", false,
                "OWNER_PART.OWNER_ID").getReferenceDescriptor();
        Assert.assertEquals("OWNER_PART.PART_COLUMN", part.buildField(new DatabaseField("PART_VALUE")).getQualifiedName());
    }

    /** A join column with the name of a field of the aggregate is a different column. */
    @Test
    public void testJoinColumnIsNotTranslated() {
        AggregateCollectionMapping parts = initialize(true, field("partValue", false), "partValue", false, "OWNER_PART.partValue");
        Assert.assertEquals("OWNER_PART.partValue", parts.getTargetForeignKeyFields().get(0).getQualifiedName());
        Assert.assertEquals("OWNER_PART.PART_COLUMN",
                parts.getReferenceDescriptor().getMappingForAttributeName("value").getField().getQualifiedName());
    }

    /** The column of the primary key has the name of another field of the aggregate, so it must not be translated again. */
    @Test
    public void testPrimaryKeyColumnIsNotTranslatedAgain() {
        assertPrimaryKeyTranslatedOnce(true, "partValue");
    }

    /** JPA metadata processing creates its fields this way. */
    @Test
    public void testPrimaryKeyColumnComparedByUpperCaseIsNotTranslatedAgain() {
        assertPrimaryKeyTranslatedOnce(true, field("partValue", true));
    }

    /** The primary key of a subclass is that of its parent. */
    @Test
    public void testInheritedPrimaryKeyColumnIsNotTranslatedAgain() {
        for (boolean forceUpperCase : new boolean[] {true, false}) {
            for (String name : List.of("partValue", "PART_VALUE")) {
                AggregateCollectionMapping parts = initializeItems(forceUpperCase, field(name, false), true);
                ClassDescriptor item = parts.getReferenceDescriptor();
                ClassDescriptor special = item.getInheritancePolicy().getChildDescriptors().get(0);
                List<DatabaseField> expected = List.of(new DatabaseField("OWNER_PART." + name));
                Assert.assertEquals(expected, item.getPrimaryKeyFields());
                Assert.assertEquals(expected, special.getPrimaryKeyFields());
            }
        }
    }

    @Test
    public void testPrimaryKeyColumnIsNotTranslatedAgainNotForced() {
        assertPrimaryKeyTranslatedOnce(false, "partValue");
    }

    @Test
    public void testUpperCasePrimaryKeyColumnIsNotTranslatedAgain() {
        assertPrimaryKeyTranslatedOnce(true, "PART_VALUE");
    }

    @Test
    public void testUpperCasePrimaryKeyColumnIsNotTranslatedAgainNotForced() {
        assertPrimaryKeyTranslatedOnce(false, "PART_VALUE");
    }

    /** The collection table may be in another schema than the default one, and its name may be delimited. */
    @Test
    public void testCollectionTableWithSchemaAndDelimiters() {
        for (boolean forceUpperCase : new boolean[] {true, false}) {
            for (String table : List.of("PARTS.OWNER_PART", "\"Parts\".\"Owner Part\"", "\"Owner Part\"")) {
                AggregateCollectionMapping parts = initializeItems(forceUpperCase, field("partValue", false), false, table);
                ClassDescriptor item = parts.getReferenceDescriptor();
                DatabaseField id = item.getMappingForAttributeName("id").getField();
                DatabaseField amount = item.getMappingForAttributeName("amount").getField();
                Assert.assertEquals("partValue", id.getName());
                Assert.assertEquals("PART_COLUMN", amount.getName());
                Assert.assertEquals(List.of(id), item.getPrimaryKeyFields());
                String expected = new DatabaseField(table + ".OWNER_ID").getTable().getQualifiedName();
                for (DatabaseField field : List.of(id, amount, item.getPrimaryKeyFields().get(0),
                        parts.getTargetForeignKeyFields().get(0))) {
                    Assert.assertNotNull(table + ", " + field.getName(), field.getTable());
                    Assert.assertEquals(expected, field.getTable().getQualifiedName());
                }
            }
        }
    }

    /** Several translations added at once replace the translation of a delimited column, as one translation does. */
    @Test
    public void testTranslationsAddedAtOnceReplaceDelimitedField() {
        for (boolean forceUpperCase : new boolean[] {true, false}) {
            DatabaseField column = new DatabaseField("OWNER_PART.NEW_VALUE");
            Assert.assertEquals("OWNER_PART.NEW_VALUE", translateDelimitedField(forceUpperCase,
                    parts -> parts.addFieldTranslations(Map.of("PART_VALUE", column))));
            Assert.assertEquals("OWNER_PART.NEW_VALUE", translateDelimitedField(forceUpperCase,
                    parts -> parts.addFieldTranslation(column, "PART_VALUE")));
        }
    }

    /** The translation with the exact name is used, in whatever order the map returns the names. */
    @Test
    public void testExactNameWinsAmongTranslationsAddedAtOnce() {
        for (List<String> names : List.of(List.of("PART_VALUE", "part_value"), List.of("part_value", "PART_VALUE"))) {
            Map<String, DatabaseField> translations = new LinkedHashMap<>();
            for (String name : names) {
                translations.put(name, new DatabaseField(name.equals("PART_VALUE") ? "OWNER_PART.EXACT" : "OWNER_PART.OTHER"));
            }
            Assert.assertEquals("OWNER_PART.EXACT",
                    translateDelimitedField(true, parts -> parts.addFieldTranslations(translations)));
        }
    }

    /** A translation of another column leaves that of the delimited one alone. */
    @Test
    public void testOtherTranslationsAddedAtOnceKeepDelimitedField() {
        Assert.assertEquals("OWNER_PART.PART_VALUE", translateDelimitedField(true,
                parts -> parts.addFieldTranslations(Map.of("PART_VALUES", new DatabaseField("OWNER_PART.NEW_VALUE")))));
        Assert.assertEquals("OWNER_PART.PART_VALUE",
                translateDelimitedField(true, parts -> parts.addFieldTranslations(Map.of())));
    }

    /** A name that differs only in case is another column, which the embeddable may have as well. */
    @Test
    public void testTranslationOfOtherCaseKeepsDelimitedField() {
        DatabaseField other = new DatabaseField("OWNER_PART.NEW_VALUE");
        for (boolean forceUpperCase : new boolean[] {true, false}) {
            Assert.assertEquals("OWNER_PART.PART_VALUE",
                    translateDelimitedField(forceUpperCase, parts -> parts.addFieldTranslation(other, "part_value")));
            Assert.assertEquals("OWNER_PART.PART_VALUE",
                    translateDelimitedField(forceUpperCase, parts -> parts.addFieldTranslations(Map.of("part_value", other))));
        }
    }

    /**
     * Map a delimited "PART_VALUE" as JPA metadata processing does, change the translations as a DescriptorCustomizer
     * does, and return the column it is translated to.
     */
    private static String translateDelimitedField(boolean forceUpperCase, Consumer<AggregateCollectionMapping> customizer) {
        DatabaseSessionImpl session = newSession(forceUpperCase);
        DatabaseField delimited = field("PART_VALUE", false);
        delimited.setUseDelimiters(true);

        AggregateCollectionMapping parts = addOwner(session, Item.class, "OWNER_PART.OWNER_ID");
        DatabaseField column = new DatabaseField("OWNER_PART.PART_VALUE");
        column.setUseDelimiters(true);
        parts.addFieldTranslation(column, delimited);
        customizer.accept(parts);

        RelationalDescriptor item = new RelationalDescriptor();
        item.setJavaClass(Item.class);
        item.descriptorIsAggregate();
        DirectToFieldMapping amount = new DirectToFieldMapping();
        amount.setAttributeName("amount");
        amount.setField(delimited);
        item.addMapping(amount);
        session.addDescriptor(item);
        session.initializeDescriptors();
        return parts.getReferenceDescriptor().getMappingForAttributeName("amount").getField().getQualifiedName();
    }

    private static void assertPrimaryKeyTranslatedOnce(boolean forceUpperCase, String name) {
        assertPrimaryKeyTranslatedOnce(forceUpperCase, field(name, false));
    }

    private static void assertPrimaryKeyTranslatedOnce(boolean forceUpperCase, DatabaseField amountField) {
        String name = amountField.getName();
        ClassDescriptor translated = initializeItems(forceUpperCase, amountField, false).getReferenceDescriptor();
        DatabaseField id = translated.getMappingForAttributeName("id").getField();
        DatabaseField amount = translated.getMappingForAttributeName("amount").getField();
        Assert.assertEquals("OWNER_PART." + name, id.getQualifiedName());
        Assert.assertEquals("OWNER_PART.PART_COLUMN", amount.getQualifiedName());
        Assert.assertEquals(List.of(id), translated.getPrimaryKeyFields());
        Assert.assertTrue(id.isPrimaryKey());
        Assert.assertFalse(amount.isPrimaryKey());
        Assert.assertEquals(List.of(translated.getMappingForAttributeName("id")),
                translated.getObjectBuilder().getPrimaryKeyMappings());
    }

    /** Return the mapping of a collection of items. The column of their id has the name of the field of their amount. */
    private static AggregateCollectionMapping initializeItems(boolean forceUpperCase, DatabaseField amountField, boolean subclass) {
        return initializeItems(forceUpperCase, amountField, subclass, "OWNER_PART");
    }

    private static AggregateCollectionMapping initializeItems(boolean forceUpperCase, DatabaseField amountField, boolean subclass,
            String table) {
        String name = amountField.getName();
        DatabaseSessionImpl session = newSession(forceUpperCase);

        AggregateCollectionMapping parts = addOwner(session, Item.class, table + ".OWNER_ID");
        parts.addFieldNameTranslation(table + "." + name, "PART_ID");
        parts.addFieldNameTranslation(table + ".PART_COLUMN", name);

        RelationalDescriptor item = new RelationalDescriptor();
        item.setJavaClass(Item.class);
        item.descriptorIsAggregate();
        item.addPrimaryKeyFieldName("PART_ID");
        item.addDirectMapping("id", "PART_ID");
        DirectToFieldMapping amount = new DirectToFieldMapping();
        amount.setAttributeName("amount");
        amount.setField(amountField);
        item.addMapping(amount);
        session.addDescriptor(item);

        if (subclass) {
            parts.addFieldNameTranslation(table + ".PART_TYPE", "TYPE");
            item.getInheritancePolicy().setClassIndicatorFieldName("TYPE");
            item.getInheritancePolicy().addClassIndicator(Item.class, "I");
            item.getInheritancePolicy().addClassIndicator(SpecialItem.class, "S");
            RelationalDescriptor special = new RelationalDescriptor();
            special.setJavaClass(SpecialItem.class);
            special.descriptorIsAggregate();
            special.getInheritancePolicy().setParentClass(Item.class);
            session.addDescriptor(special);
        }

        session.initializeDescriptors();
        return parts;
    }

    private static DatabaseField field(String name, boolean upperCaseForComparisons) {
        DatabaseField field = new DatabaseField(name);
        field.useUpperCaseForComparisons(upperCaseForComparisons);
        return field;
    }

    private static void assertTranslated(boolean forceUpperCase, DatabaseField aggregateField, String translatedName) {
        ClassDescriptor part = initialize(forceUpperCase, aggregateField, translatedName, false,
                "OWNER_PART.OWNER_ID").getReferenceDescriptor();
        Assert.assertEquals("OWNER_PART.PART_COLUMN", part.getMappingForAttributeName("value").getField().getQualifiedName());
        ClassDescriptor nested = part.getMappingForAttributeName("nested").getReferenceDescriptor();
        Assert.assertEquals("OWNER_PART.NESTED_COLUMN",
                nested.getMappingForAttributeName("value").getField().getQualifiedName());
        for (DatabaseField field : part.getFields()) {
            Assert.assertTrue("not translated: " + field, field.getName().endsWith("_COLUMN"));
        }
    }

    /** Return the mapping of the owner's collection. Its reference descriptor is the translated part descriptor. */
    private static AggregateCollectionMapping initialize(boolean forceUpperCase, DatabaseField aggregateField, String translatedName,
            boolean primaryKey, String joinColumn) {
        DatabaseSessionImpl session = newSession(forceUpperCase);

        AggregateCollectionMapping parts = addOwner(session, Part.class, joinColumn);
        parts.addFieldNameTranslation("OWNER_PART.PART_COLUMN", translatedName);
        parts.addNestedFieldNameTranslation("nested", "OWNER_PART.NESTED_COLUMN", "nested->DIRECT");

        RelationalDescriptor part = new RelationalDescriptor();
        part.setJavaClass(Part.class);
        part.descriptorIsAggregate();
        if (primaryKey) {
            part.addPrimaryKeyField(aggregateField.clone());
        }
        DirectToFieldMapping value = new DirectToFieldMapping();
        value.setAttributeName("value");
        value.setField(aggregateField);
        part.addMapping(value);
        AggregateObjectMapping nestedMapping = new AggregateObjectMapping();
        nestedMapping.setAttributeName("nested");
        nestedMapping.setReferenceClass(Nested.class);
        part.addMapping(nestedMapping);
        session.addDescriptor(part);

        RelationalDescriptor nested = new RelationalDescriptor();
        nested.setJavaClass(Nested.class);
        nested.descriptorIsAggregate();
        nested.addDirectMapping("value", "nested->DIRECT");
        session.addDescriptor(nested);

        session.initializeDescriptors();
        return parts;
    }

    private static DatabaseSessionImpl newSession(boolean forceUpperCase) {
        DatabaseLogin login = new DatabaseLogin(new DatabasePlatform());
        login.setShouldForceFieldNamesToUpperCase(forceUpperCase);
        return new DatabaseSessionImpl(login);
    }

    /** Add the owner's descriptor to the session and return the mapping of its collection, without translations. */
    private static AggregateCollectionMapping addOwner(DatabaseSessionImpl session, Class<?> partClass, String joinColumn) {
        RelationalDescriptor owner = new RelationalDescriptor();
        owner.setJavaClass(Owner.class);
        owner.addTableName("OWNER");
        owner.addPrimaryKeyFieldName("OWNER.ID");
        owner.addDirectMapping("id", "OWNER.ID");
        AggregateCollectionMapping parts = new AggregateCollectionMapping();
        parts.setAttributeName("parts");
        parts.setReferenceClass(partClass);
        parts.dontUseIndirection();
        parts.addTargetForeignKeyFieldName(joinColumn, "OWNER.ID");
        owner.addMapping(parts);
        session.addDescriptor(owner);
        return parts;
    }

    public static class Owner {
        public int id;
        public List<Part> parts = new ArrayList<>();
    }

    public static class Part {
        public int value;
        public Nested nested;
    }

    public static class Item {
        public int id;
        public int amount;
    }

    public static class SpecialItem extends Item {
    }

    public static class Nested {
        public int value;
    }
}
