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
package org.eclipse.persistence.internal.descriptors;

import java.io.ObjectStreamClass;
import java.math.BigDecimal;
import java.util.List;

import org.eclipse.persistence.annotations.CacheKeyType;
import org.eclipse.persistence.annotations.IdValidation;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.RelationalDescriptor;
import org.eclipse.persistence.eis.mappings.EISDirectMapping;
import org.eclipse.persistence.eis.mappings.EISOneToOneMapping;
import org.eclipse.persistence.exceptions.ConversionException;
import org.eclipse.persistence.indirection.ValueHolder;
import org.eclipse.persistence.indirection.ValueHolderInterface;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.indirection.QueryBasedValueHolder;
import org.eclipse.persistence.internal.sessions.AbstractRecord;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.mappings.AggregateObjectMapping;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.eclipse.persistence.mappings.DirectToFieldMapping;
import org.eclipse.persistence.mappings.MultitenantPrimaryKeyMapping;
import org.eclipse.persistence.mappings.OneToOneMapping;
import org.eclipse.persistence.mappings.converters.ObjectTypeConverter;
import org.eclipse.persistence.queries.ReadObjectQuery;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.DatabaseRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests that ObjectBuilder reads the same primary key straight from an object as through a row.
 * The key of Country contains a relation to Region, the key of City contains a relation to Country with two fields.
 */
public class CompositePrimaryKeyExtractionTest {

    private DatabaseSessionImpl session;
    private RelationalDescriptor region;
    private RelationalDescriptor country;
    private RelationalDescriptor city;

    @BeforeEach
    public void createDescriptors() {
        region = descriptor(Region.class, "REGION", "ID");
        region.addDirectMapping("id", "REGION.ID");

        country = descriptor(Country.class, "COUNTRY", "REGION_ID", "CODE");
        country.addMapping(relation("region", Region.class, "COUNTRY.REGION_ID", "REGION.ID"));
        country.addDirectMapping("code", "COUNTRY.CODE");

        city = descriptor(City.class, "CITY", "C_CODE", "NR", "C_REGION");
        city.addDirectMapping("number", "CITY.NR");
        city.addMapping(relation("country", Country.class,
                "CITY.C_REGION", "COUNTRY.REGION_ID", "CITY.C_CODE", "COUNTRY.CODE"));
    }

    @Test
    public void testRelationInKey() {
        initialize(region, country);
        assertKey(new Country(new Region(7), "CZ"), new CacheId(new Object[] {7L, "CZ"}));
    }

    /** One relation supplies two fields, which are not next to each other in the key, one of them from a further relation. */
    @Test
    public void testRelationWithCompositeKey() {
        initialize(region, country, city);
        assertKey(new City(new Country(new Region(7), "CZ"), 3), new CacheId(new Object[] {"CZ", 3, 7L}));
    }

    @Test
    public void testNullInKey() {
        initialize(region, country, city);
        assertKeyWithNull(new Country(null, "CZ"), new CacheId(new Object[] {null, "CZ"}));
        assertKeyWithNull(new Country(new Region(7), null), new CacheId(new Object[] {7L, null}));
        assertKeyWithNull(new City(null, 3), new CacheId(new Object[] {null, 3, null}));
        assertKeyWithNull(new City(new Country(null, "CZ"), 3), new CacheId(new Object[] {"CZ", 3, null}));
        Country withoutHolder = new Country(null, "CZ");
        withoutHolder.region = null;
        assertKeyWithNull(withoutHolder, new CacheId(new Object[] {null, "CZ"}));
    }

    /** Zero is valid in a composite key by default. */
    @Test
    public void testZeroInKey() {
        initialize(region, country);
        assertKey(new Country(new Region(0), "CZ"), new CacheId(new Object[] {0L, "CZ"}));
    }

    @Test
    public void testInvalidZeroInKey() {
        country.setIdValidation(IdValidation.ZERO);
        initialize(region, country);
        assertKeyWithNull(new Country(new Region(0), "CZ"), new CacheId(new Object[] {0L, "CZ"}));
    }

    /** The key of a relation which is not loaded is taken from its row and converted to the type of the key. */
    @Test
    public void testRelationNotLoaded() {
        initialize(region, country, city);
        Country notLoaded = notLoaded(new BigDecimal(7));
        assertKey(notLoaded, new CacheId(new Object[] {7L, "CZ"}));
        assertFalse(notLoaded.region.isInstantiated());
        assertKey(new City(notLoaded, 3), new CacheId(new Object[] {"CZ", 3, 7L}));
        assertFalse(notLoaded.region.isInstantiated());
        assertKeyWithNull(notLoaded(null), new CacheId(new Object[] {null, "CZ"}));
    }

    @Test
    public void testRelationWithCompositeKeyNotLoaded() {
        useIndirectionForCountry();
        initialize(region, country, city);
        City object = new City(null, 3);
        object.holder = new QueryBasedValueHolder<>(new ReadObjectQuery(Country.class), countryRow(new BigDecimal(7), "CZ"), session);
        assertKey(object, new CacheId(new Object[] {"CZ", 3, 7L}));
        object.holder = new QueryBasedValueHolder<>(new ReadObjectQuery(Country.class), countryRow(null, "CZ"), session);
        assertKeyWithNull(object, new CacheId(new Object[] {"CZ", 3, null}));
        assertFalse(object.holder.isInstantiated());
        object.holder = new ValueHolder<>(new Country(new Region(7), "CZ"));
        assertKey(object, new CacheId(new Object[] {"CZ", 3, 7L}));
    }

    /** Both fields of the relation are from the same source, also if another thread loads it in between and finds nothing. */
    @Test
    public void testRelationLoadedByAnotherThread() {
        useIndirectionForCountry();
        initialize(region, country, city);
        for (boolean directly : new boolean[] {false, true}) {
            City object = new City(null, 3);
            object.holder = new QueryBasedValueHolder<>(new ReadObjectQuery(Country.class), countryRow(7L, "CZ"), session) {
                @Override
                public AbstractRecord getRow() {
                    AbstractRecord result = super.getRow();
                    // What getValue() of the other thread does if its query finds nothing.
                    this.value = null;
                    this.isInstantiated = true;
                    resetFields();
                    return result;
                }
            };
            assertEquals(new CacheId(new Object[] {"CZ", 3, 7L}), extract(object, directly, false), "directly: " + directly);
        }
    }

    /** The value is checked as it is in the row, before it is converted. */
    @Test
    public void testZeroOfRelationNotLoaded() {
        country.setIdValidation(IdValidation.ZERO);
        initialize(region, country);
        for (Object zero : new Object[] {0L, BigDecimal.ZERO, "0"}) {
            assertSameKey(notLoaded(zero));
        }
    }

    /** A null in the row is a missing key also if the platform has a default for null. */
    @Test
    public void testDefaultNullValueOfRelationNotLoaded() {
        initialize(region, country);
        session.getPlatform().getConversionManager().setDefaultNullValue(Long.class, -1L);
        Country notLoaded = notLoaded(null);
        assertKeyWithNull(notLoaded, new CacheId(new Object[] {-1L, "CZ"}));
    }

    @Test
    public void testConversionErrorOfRelationNotLoaded() {
        initialize(region, country);
        Country notLoaded = notLoaded("x");
        ConversionException direct = assertThrows(ConversionException.class, () -> extract(notLoaded, true, false));
        ConversionException throughRow = assertThrows(ConversionException.class, () -> extract(notLoaded, false, false));
        assertEquals(throughRow.getErrorCode(), direct.getErrorCode());
        assertEquals(throughRow.getMessage(), direct.getMessage());
    }

    @Test
    public void testConverterInKey() {
        ObjectTypeConverter converter = new ObjectTypeConverter();
        converter.addConversionValue("C", "CZ");
        converter.addConversionValue("S", "SK");
        ((DirectToFieldMapping) country.getMappingForAttributeName("code")).setConverter(converter);
        initialize(region, country, city);
        assertKey(new Country(new Region(7), "CZ"), new CacheId(new Object[] {7L, "C"}));
        assertKey(new City(new Country(new Region(7), "SK"), 3), new CacheId(new Object[] {"S", 3, 7L}));
    }

    /** The field is written by the direct mapping, the read-only relation is not a part of the key. */
    @Test
    public void testReadOnlyRelation() {
        country = descriptor(Country.class, "COUNTRY", "REGION_ID", "OTHER_ID");
        OneToOneMapping relation = relation("region", Region.class, "COUNTRY.REGION_ID", "REGION.ID");
        relation.readOnly();
        country.addMapping(relation);
        country.addDirectMapping("regionId", "COUNTRY.REGION_ID");
        country.addMapping(relation("otherRegion", Region.class, "COUNTRY.OTHER_ID", "REGION.ID"));
        initialize(region, country);
        Country object = new Country(new Region(8), "CZ");
        object.regionId = 7L;
        object.otherRegion = new ValueHolder<>(new Region(9));
        assertKey(object, new CacheId(new Object[] {7L, 9L}));
    }

    @Test
    public void testInheritance() {
        region.getInheritancePolicy().setClassIndicatorFieldName("REGION.KIND");
        region.getInheritancePolicy().addClassIndicator(Region.class, "R");
        region.getInheritancePolicy().addClassIndicator(SubRegion.class, "S");
        RelationalDescriptor subRegion = new RelationalDescriptor();
        subRegion.setJavaClass(SubRegion.class);
        subRegion.getInheritancePolicy().setParentClass(Region.class);

        country.getInheritancePolicy().setClassIndicatorFieldName("COUNTRY.KIND");
        country.getInheritancePolicy().addClassIndicator(Country.class, "C");
        country.getInheritancePolicy().addClassIndicator(SubCountry.class, "S");
        RelationalDescriptor subCountry = new RelationalDescriptor();
        subCountry.setJavaClass(SubCountry.class);
        subCountry.getInheritancePolicy().setParentClass(Country.class);

        initialize(region, subRegion, country, subCountry, city);
        CacheId expected = new CacheId(new Object[] {7L, "CZ"});
        assertKey(new Country(new SubRegion(7), "CZ"), expected);
        SubCountry object = new SubCountry(new SubRegion(7), "CZ");
        assertKey(object, expected);
        assertEquals(expected, country.getObjectBuilder().extractPrimaryKeyFromObject(object, session));
        assertKey(new City(object, 3), new CacheId(new Object[] {"CZ", 3, 7L}));
    }

    @Test
    public void testIdValueCacheKey() {
        RelationalDescriptor detail = descriptor(Country.class, "COUNTRY", "REGION_ID");
        detail.addMapping(relation("region", Region.class, "COUNTRY.REGION_ID", "REGION.ID"));
        detail.setCacheKeyType(CacheKeyType.ID_VALUE);
        initialize(region, detail);
        assertKey(new Country(new Region(7), "CZ"), 7L);
        assertKey(notLoaded(new BigDecimal(7)), 7L);
        assertKeyWithNull(new Country(null, "CZ"), null);
    }

    @Test
    public void testTenantInKey() {
        country = descriptor(Country.class, "COUNTRY", "TENANT", "REGION_ID");
        MultitenantPrimaryKeyMapping tenant = new MultitenantPrimaryKeyMapping();
        tenant.setField(new DatabaseField("COUNTRY.TENANT"));
        tenant.setContextProperty("tenant");
        country.addMapping(tenant);
        country.addMapping(relation("region", Region.class, "COUNTRY.REGION_ID", "REGION.ID"));
        initialize(region, country);
        session.setProperty("tenant", "T1");
        assertKey(new Country(new Region(7), "CZ"), new CacheId(new Object[] {"T1", 7L}));
    }

    /** Embedded ids are still read through a row. */
    @Test
    public void testEmbeddedIdIsReadThroughRow() {
        RelationalDescriptor id = new RelationalDescriptor();
        id.descriptorIsAggregate();
        id.setJavaClass(ShopId.class);
        id.addDirectMapping("street", "STREET");
        RelationalDescriptor shop = descriptor(Shop.class, "SHOP", "STREET", "NR");
        AggregateObjectMapping mapping = new AggregateObjectMapping();
        mapping.setAttributeName("id");
        mapping.setReferenceClass(ShopId.class);
        shop.addMapping(mapping);
        shop.addDirectMapping("number", "SHOP.NR");
        initialize(id, shop);
        assertFalse(shop.getObjectBuilder().isPrimaryKeyDirectlyReadable);
        Shop object = new Shop();
        object.id = new ShopId();
        object.id.street = "Main";
        object.number = 3;
        assertEquals(new CacheId(new Object[] {"Main", 3}), shop.getObjectBuilder().extractPrimaryKeyFromObject(object, session));
    }

    /** A relation which is not a foreign key relationship writes nothing into the row, although it has foreign key fields. */
    @Test
    public void testRelationWithoutForeignKeyIsReadThroughRow() {
        ((OneToOneMapping) country.getMappingForAttributeName("region")).setIsForeignKeyRelationship(false);
        initialize(region, country);
        assertFalse(country.getObjectBuilder().isPrimaryKeyDirectlyReadable);
        assertEquals(new CacheId(new Object[] {null, "CZ"}),
                country.getObjectBuilder().extractPrimaryKeyFromObject(new Country(new Region(7), "CZ"), session));
    }

    /** An EIS relation says that it is a one to one mapping, but it is not a OneToOneMapping. */
    @Test
    public void testEISMappingsAreReadThroughRow() {
        for (DatabaseMapping mapping : List.of(new EISOneToOneMapping(), new EISDirectMapping())) {
            createDescriptors();
            initialize(region, country);
            ObjectBuilder builder = country.getObjectBuilder();
            assertTrue(builder.isPrimaryKeyDirectlyReadable);
            builder.getMappingsByField().put(country.getPrimaryKeyFields().get(1), mapping);
            builder.initializePrimaryKey(session);
            assertFalse(builder.isPrimaryKeyDirectlyReadable);
        }
    }

    /** Projects serialized before OneToOneMapping declared a serialVersionUID can still be read. */
    @Test
    public void testSerialVersionUID() {
        assertEquals(-7919809516882378090L, ObjectStreamClass.lookup(OneToOneMapping.class).getSerialVersionUID());
    }

    /** The key is read directly and through a row, both have to give the expected one. */
    private void assertKey(Object object, Object expected) {
        assertEquals(expected, extract(object, true, false));
        assertEquals(expected, extract(object, false, false));
        assertEquals(expected, extract(object, true, true));
        assertEquals(expected, extract(object, false, true));
    }

    private void assertKeyWithNull(Object object, Object expected) {
        assertEquals(expected, extract(object, true, false));
        assertEquals(expected, extract(object, false, false));
        assertNull(extract(object, true, true));
        assertNull(extract(object, false, true));
    }

    private void assertSameKey(Object object) {
        assertEquals(extract(object, false, false), extract(object, true, false));
        assertEquals(extract(object, false, true), extract(object, true, true));
    }

    private Object extract(Object object, boolean directly, boolean shouldReturnNullIfNull) {
        ClassDescriptor descriptor = session.getDescriptor(object);
        ObjectBuilder builder = descriptor.getObjectBuilder();
        assertFalse(descriptor.hasSimplePrimaryKey());
        assertTrue(builder.isPrimaryKeyDirectlyReadable);
        builder.isPrimaryKeyDirectlyReadable = directly;
        try {
            return builder.extractPrimaryKeyFromObject(object, session, shouldReturnNullIfNull);
        } finally {
            builder.isPrimaryKeyDirectlyReadable = true;
        }
    }

    private void initialize(RelationalDescriptor... descriptors) {
        session = new DatabaseSessionImpl(new DatabaseLogin());
        session.dontLogMessages();
        List.of(descriptors).forEach(session::addDescriptor);
        session.initializeDescriptors();
    }

    /** The relation of City is in the attribute "holder" instead of "country". */
    private void useIndirectionForCountry() {
        OneToOneMapping relation = (OneToOneMapping) city.getMappingForAttributeName("country");
        relation.setAttributeName("holder");
        relation.useBasicIndirection();
    }

    private static AbstractRecord countryRow(Object regionId, Object code) {
        AbstractRecord row = new DatabaseRecord();
        row.put(new DatabaseField("CITY.C_REGION"), regionId);
        row.put(new DatabaseField("CITY.C_CODE"), code);
        return row;
    }

    private Country notLoaded(Object regionId) {
        AbstractRecord row = new DatabaseRecord();
        row.put(new DatabaseField("COUNTRY.REGION_ID"), regionId);
        Country result = new Country(null, "CZ");
        result.region = new QueryBasedValueHolder<>(new ReadObjectQuery(Region.class), row, session);
        return result;
    }

    private static RelationalDescriptor descriptor(Class<?> type, String table, String... keyFields) {
        RelationalDescriptor descriptor = new RelationalDescriptor();
        descriptor.setJavaClass(type);
        descriptor.addTableName(table);
        for (String field : keyFields) {
            descriptor.addPrimaryKeyFieldName(table + "." + field);
        }
        return descriptor;
    }

    /** The fields are pairs of a foreign key field and its target. */
    private static OneToOneMapping relation(String attribute, Class<?> type, String... fields) {
        OneToOneMapping mapping = new OneToOneMapping();
        mapping.setAttributeName(attribute);
        mapping.setReferenceClass(type);
        if (attribute.equals("country")) {
            mapping.dontUseIndirection();
        } else {
            mapping.useBasicIndirection();
        }
        for (int index = 0; index < fields.length; index += 2) {
            mapping.addForeignKeyFieldName(fields[index], fields[index + 1]);
        }
        return mapping;
    }

    public static class Region {
        public long id;

        public Region() {
        }

        public Region(long id) {
            this.id = id;
        }
    }

    public static class SubRegion extends Region {
        public SubRegion() {
        }

        public SubRegion(long id) {
            super(id);
        }
    }

    public static class Country {
        public ValueHolderInterface<Region> region;
        public ValueHolderInterface<Region> otherRegion;
        public Long regionId;
        public String code;

        public Country() {
        }

        public Country(Region region, String code) {
            this.region = new ValueHolder<>(region);
            this.code = code;
        }
    }

    public static class SubCountry extends Country {
        public SubCountry() {
        }

        public SubCountry(Region region, String code) {
            super(region, code);
        }
    }

    public static class City {
        public Country country;
        public ValueHolderInterface<Country> holder;
        public int number;

        public City() {
        }

        public City(Country country, int number) {
            this.country = country;
            this.number = number;
        }
    }

    public static class ShopId {
        public String street;
    }

    public static class Shop {
        public ShopId id;
        public int number;
    }
}
