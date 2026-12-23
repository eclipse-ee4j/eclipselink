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

package org.eclipse.persistence.jpa.test.access;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Transient;

import java.util.Map;
import java.util.TreeMap;

import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.jpa.JpaHelper;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.mappings.DatabaseMapping;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * XML overrides the mapping of an attribute whose annotated access type is not the one of its class.
 * The annotated access type stays, unless XML sets it too.
 */
@RunWith(EmfRunner.class)
public class TestXmlOverridesAccess {

    @Emf(name = "xml-overrides-access", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/xml-overrides-access/orm.xml")
    private EntityManagerFactory emf;

    @Test
    public void classWithFieldAccess() {
        assertEquals(new TreeMap<>(Map.of(
                "id", "XML_ID property",
                "code", "XML_CODE property",
                "raw", "XML_RAW field",
                "label", "XML_LABEL property",
                "other", "XML_OTHER property",
                "kept", "KEPT property",
                "part", "null field",
                "inherited", "XML_INHERITED property",
                "baseCode", "XML_BASE_CODE property")), mappings(descriptor(FieldEntity.class)));
    }

    @Test
    public void classWithPropertyAccess() {
        assertEquals(new TreeMap<>(Map.of(
                "id", "ID property",
                "code", "XML_CODE field",
                "shown", "XML_SHOWN property",
                "kept", "KEPT field")), mappings(descriptor(PropertyEntity.class)));
    }

    @Test
    public void embeddable() {
        ClassDescriptor part = descriptor(FieldEntity.class).getMappingForAttributeName("part").getReferenceDescriptor();
        assertEquals(new TreeMap<>(Map.of("partCode", "XML_PART_CODE property", "kept", "XML_PART_KEPT field")), mappings(part));
    }

    /**
     * The access annotations of a metadata-complete superclass are ignored.
     */
    @Test
    public void metadataCompleteSuperclass() {
        assertEquals(Map.of("id", "ID field", "value", "XML_VALUE field"), mappings(descriptor(CompleteField.class)));
        assertEquals(Map.of("id", "ID property", "value", "XML_VALUE property"), mappings(descriptor(CompleteProperty.class)));
    }

    @Test
    public void superclassWithAccessTypeFromXml() {
        assertEquals(Map.of("id", "ID field", "value", "XML_VALUE property"), mappings(descriptor(XmlField.class)));
        assertEquals(Map.of("id", "ID property", "value", "XML_VALUE field"), mappings(descriptor(XmlProperty.class)));
    }

    /**
     * The annotated getter is used, not another one which could belong to the attribute.
     */
    @Test
    public void annotatedGetter() {
        ClassDescriptor descriptor = descriptor(Getters.class);
        assertEquals(Map.of("id", "ID field", "active", "XML_ACTIVE property", "eMail", "XML_EMAIL property",
                "open", "XML_OPEN property", "overridden", "XML_OVERRIDDEN property"), mappings(descriptor));
        assertEquals("isActive", descriptor.getMappingForAttributeName("active").getGetMethodName());
        assertEquals("geteMail", descriptor.getMappingForAttributeName("eMail").getGetMethodName());
        assertEquals("isOpen", descriptor.getMappingForAttributeName("open").getGetMethodName());
    }

    @Test
    public void storeAndRead() {
        PropertyEntity other = new PropertyEntity();
        other.id = 2;
        other.code = "abc";
        other.shown = "abc";
        FieldEntity entity = new FieldEntity();
        entity.id = 1;
        entity.code = "abc";
        entity.raw = "abc";
        entity.secret = "abc";
        entity.other = other;
        emf.runInTransaction(em -> {
            em.persist(other);
            em.persist(entity);
        });
        emf.getCache().evictAll();
        Object[] row = (Object[]) emf.callInTransaction(em -> em.createNativeQuery(
                "SELECT f.XML_CODE, f.XML_RAW, p.XML_CODE, p.XML_SHOWN FROM XOA_FIELD f JOIN XOA_PROPERTY p ON p.ID = f.XML_OTHER").getSingleResult());
        assertEquals("ABC", row[0]);
        assertEquals("abc", row[1]);
        assertEquals("abc", row[2]);
        assertEquals("ABC", row[3]);
        FieldEntity found = emf.callInTransaction(em -> em.find(FieldEntity.class, 1));
        assertEquals("ABC", found.code);
        assertNull(found.secret);
    }

    private ClassDescriptor descriptor(Class<?> type) {
        return JpaHelper.getServerSession(emf).getDescriptor(type);
    }

    /**
     * Returns the column and the access type of each mapped attribute.
     */
    private static Map<String, String> mappings(ClassDescriptor descriptor) {
        Map<String, String> mappings = new TreeMap<>();
        for (DatabaseMapping mapping : descriptor.getMappings()) {
            String column = mapping.isAggregateMapping() ? null
                    : mapping.isOneToOneMapping() ? mapping.getFields().get(0).getName() : mapping.getField().getName();
            mappings.put(mapping.getAttributeName(), column + (mapping.getGetMethodName() == null ? " field" : " property"));
        }
        return mappings;
    }

    // The build weaves every annotated class of this module, so these are mapped only in XML.

    /** The annotations of an inherited attribute can be overridden here and in the entity. */
    @Access(AccessType.FIELD)
    public static class Base {
        String baseCode;
        String baseSecret;
        String inherited;

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_BASE_CODE")
        public String getBaseCode() {
            return baseCode;
        }

        public void setBaseCode(String baseCode) {
            this.baseCode = baseCode;
        }

        @Access(AccessType.PROPERTY)
        public String getBaseSecret() {
            return baseSecret;
        }

        public void setBaseSecret(String baseSecret) {
            this.baseSecret = baseSecret;
        }

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_INHERITED")
        public String getInherited() {
            return inherited;
        }

        public void setInherited(String inherited) {
            this.inherited = inherited;
        }
    }

    @Access(AccessType.FIELD)
    public static class FieldEntity extends Base {
        int id;
        String code;
        String raw;
        String secret;
        @Transient
        String text;
        PropertyEntity other;
        String kept;
        @Embedded
        Part part;

        @Id
        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_ID")
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_CODE")
        public String getCode() {
            return code == null ? null : code.toUpperCase();
        }

        public void setCode(String code) {
            this.code = code;
        }

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_RAW")
        public String getRaw() {
            return raw == null ? null : raw.toUpperCase();
        }

        public void setRaw(String raw) {
            this.raw = raw;
        }

        @Access(AccessType.PROPERTY)
        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        /** There is no field with this name. */
        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_LABEL")
        public String getLabel() {
            return text;
        }

        public void setLabel(String label) {
            this.text = label;
        }

        /** There is no field with this name. */
        @Access(AccessType.PROPERTY)
        public String getComputed() {
            return text;
        }

        public void setComputed(String computed) {
            this.text = computed;
        }

        @Access(AccessType.PROPERTY)
        @ManyToOne
        @JoinColumn(name = "ANNOTATED_OTHER")
        public PropertyEntity getOther() {
            return other;
        }

        public void setOther(PropertyEntity other) {
            this.other = other;
        }

        /** XML maps only the attribute of the embeddable with the same name. */
        @Access(AccessType.PROPERTY)
        @Column(name = "KEPT")
        public String getKept() {
            return kept;
        }

        public void setKept(String kept) {
            this.kept = kept;
        }
    }

    @Access(AccessType.PROPERTY)
    public static class PropertyEntity {
        int id;
        @Access(AccessType.FIELD)
        @Column(name = "ANNOTATED_CODE")
        String code;
        @Access(AccessType.FIELD)
        @Column(name = "ANNOTATED_SHOWN")
        String shown;
        @Access(AccessType.FIELD)
        String secret;
        @Access(AccessType.FIELD)
        @Column(name = "KEPT")
        String kept;

        @Id
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }

        @Transient
        public String getCode() {
            return code == null ? null : code.toUpperCase();
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getShown() {
            return shown == null ? null : shown.toUpperCase();
        }

        public void setShown(String shown) {
            this.shown = shown;
        }

        @Transient
        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        @Transient
        public String getKept() {
            return kept;
        }

        public void setKept(String kept) {
            this.kept = kept;
        }
    }

    @Access(AccessType.FIELD)
    public static class CompleteFieldBase {
        String value;

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED")
        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }
    }

    public static class CompleteField extends CompleteFieldBase {
        @Id
        int id;
    }

    @Access(AccessType.PROPERTY)
    public static class CompletePropertyBase {
        @Access(AccessType.FIELD)
        @Column(name = "ANNOTATED")
        String value;

        @Transient
        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }
    }

    public static class CompleteProperty extends CompletePropertyBase {
        int id;

        @Id
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }

    public static class XmlFieldBase {
        String value;

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED")
        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }
    }

    public static class XmlField extends XmlFieldBase {
        @Id
        int id;
    }

    public static class XmlPropertyBase {
        @Access(AccessType.FIELD)
        @Column(name = "ANNOTATED")
        String value;

        @Transient
        public String getValue() {
            return value;
        }

        public void setValue(String value) {
            this.value = value;
        }
    }

    public static class XmlProperty extends XmlPropertyBase {
        int id;

        @Id
        public int getId() {
            return id;
        }

        public void setId(int id) {
            this.id = id;
        }
    }

    @Access(AccessType.FIELD)
    public static class GettersBase {
        String overridden;

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_OVERRIDDEN")
        public String getOverridden() {
            return overridden;
        }

        public void setOverridden(String overridden) {
            this.overridden = overridden;
        }
    }

    @Access(AccessType.FIELD)
    public static class Getters extends GettersBase {
        @Id
        int id;
        boolean active;
        boolean open;
        String eMail;

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_ACTIVE")
        public boolean isActive() {
            return active;
        }

        public void setActive(boolean active) {
            this.active = active;
        }

        @Transient
        public boolean getActive() {
            return false;
        }

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_OPEN")
        public boolean isOpen() {
            return open;
        }

        public void setOpen(boolean open) {
            this.open = open;
        }

        @Transient
        public boolean getOpen() {
            return false;
        }

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_EMAIL")
        public String geteMail() {
            return eMail;
        }

        public void seteMail(String eMail) {
            this.eMail = eMail;
        }

        /** Without annotations, so the ones of the superclass count. */
        @Override
        public String getOverridden() {
            return super.getOverridden();
        }
    }

    @Access(AccessType.FIELD)
    public static class Part {
        String partCode;
        String partSecret;
        String kept;

        @Access(AccessType.PROPERTY)
        @Column(name = "ANNOTATED_PART_CODE")
        public String getPartCode() {
            return partCode;
        }

        public void setPartCode(String partCode) {
            this.partCode = partCode;
        }

        @Access(AccessType.PROPERTY)
        public String getPartSecret() {
            return partSecret;
        }

        public void setPartSecret(String partSecret) {
            this.partSecret = partSecret;
        }
    }
}
