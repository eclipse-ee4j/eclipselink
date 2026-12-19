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
import java.util.List;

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
        DatabaseLogin login = new DatabaseLogin(new DatabasePlatform());
        login.setShouldForceFieldNamesToUpperCase(forceUpperCase);
        DatabaseSessionImpl session = new DatabaseSessionImpl(login);

        RelationalDescriptor owner = new RelationalDescriptor();
        owner.setJavaClass(Owner.class);
        owner.addTableName("OWNER");
        owner.addPrimaryKeyFieldName("OWNER.ID");
        owner.addDirectMapping("id", "OWNER.ID");
        AggregateCollectionMapping parts = new AggregateCollectionMapping();
        parts.setAttributeName("parts");
        parts.setReferenceClass(Part.class);
        parts.dontUseIndirection();
        parts.addTargetForeignKeyFieldName(joinColumn, "OWNER.ID");
        parts.addFieldNameTranslation("OWNER_PART.PART_COLUMN", translatedName);
        parts.addNestedFieldNameTranslation("nested", "OWNER_PART.NESTED_COLUMN", "nested->DIRECT");
        owner.addMapping(parts);
        session.addDescriptor(owner);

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

    public static class Owner {
        public int id;
        public List<Part> parts = new ArrayList<>();
    }

    public static class Part {
        public int value;
        public Nested nested;
    }

    public static class Nested {
        public int value;
    }
}
