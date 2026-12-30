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
package org.eclipse.persistence.jpa.test.mapping;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.ComparableAttribute;
import jakarta.persistence.metamodel.MapAttribute;

import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.mapping.model.UnknownTypesBase;
import org.eclipse.persistence.jpa.test.mapping.model.UnknownTypesEntity;
import org.eclipse.persistence.jpa.test.mapping.model.UnknownTypesEntity.Part;
import org.eclipse.persistence.jpa.test.mapping.model.UnknownTypesEntity.RecursiveCode;
import org.eclipse.persistence.jpa.test.mapping.model.UnknownTypesEntity.Size;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/** Attributes with wildcards or a recursive type can be deployed, written and read. */
@RunWith(EmfRunner.class)
public class TestUnknownTypes {

    @Emf(name = "unknownTypes", createTables = DDLGen.DROP_CREATE, classes = {UnknownTypesEntity.class, UnknownTypesBase.class, Part.class, Size.class})
    private EntityManagerFactory emf;

    @Emf(name = "unknownTypesXml", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/unknown-types-orm.xml")
    private EntityManagerFactory xmlEmf;

    @Test
    public void testMetamodel() {
        for (String name : List.of("anyList", "anyValues", "code")) {
            Attribute<?, ?> attribute = emf.getMetamodel().entity(UnknownTypesEntity.class).getAttribute(name);
            assertEquals(name, Attribute.PersistentAttributeType.BASIC, attribute.getPersistentAttributeType());
            assertFalse(name, attribute instanceof ComparableAttribute);
        }
    }

    /** The wildcard is a type argument of the entity and not the type of the values. */
    @Test
    public void testMetamodelOfGenericEntity() {
        for (String name : List.of("parts", "annotatedParts", "propertyParts")) {
            Attribute<?, ?> attribute = emf.getMetamodel().entity(UnknownTypesEntity.class).getAttribute(name);
            assertEquals(name, Attribute.PersistentAttributeType.ONE_TO_MANY, attribute.getPersistentAttributeType());
            assertEquals(name, Part.class, ((MapAttribute<?, ?, ?>) attribute).getElementType().getJavaType());
        }
    }

    @Test
    public void testMetamodelOfGenericEmbeddable() {
        for (String name : List.of("sizes", "inheritedSizes")) {
            Attribute<?, ?> attribute = emf.getMetamodel().entity(UnknownTypesEntity.class).getAttribute(name);
            assertEquals(name, Attribute.PersistentAttributeType.ELEMENT_COLLECTION, attribute.getPersistentAttributeType());
            assertEquals(name, Size.class, ((MapAttribute<?, ?, ?>) attribute).getElementType().getJavaType());
        }
    }

    @Test
    public void testPersistAndFind() {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            UnknownTypesEntity entity = new UnknownTypesEntity();
            entity.id = 1;
            entity.anyList = new ArrayList<>(List.of("a", 1));
            entity.anyValues = new HashMap<>(Map.of("key", 2L));
            entity.code = new RecursiveCode("c");
            Part<String> part = new Part<>(2);
            em.persist(part);
            entity.parts = new HashMap<>(Map.of("part", part));
            entity.annotatedParts = new HashMap<>(Map.of("new", new Part<>(3)));
            entity.setPropertyParts(new HashMap<>(Map.of(4, part)));
            entity.comparables = new HashMap<>(Map.of("key", "text"));
            entity.sizes = new HashMap<>(Map.of("size", new Size<>(5)));
            entity.inheritedSizes = new HashMap<>(Map.of("size", new Size<>(6)));
            em.persist(entity);
            em.flush();
            em.clear();
            emf.getCache().evictAll();

            UnknownTypesEntity found = em.find(UnknownTypesEntity.class, 1);
            assertEquals(List.of("a", 1), found.anyList);
            assertEquals(Map.of("key", 2L), found.anyValues);
            assertEquals("c", found.code.code);
            assertEquals(2, found.parts.get("part").id);
            assertEquals(3, found.annotatedParts.get("new").id);
            assertEquals(2, found.getPropertyParts().get(4).id);
            assertEquals(Map.of("key", "text"), found.comparables);
            assertEquals(5, found.sizes.get("size").width);
            assertEquals(6, found.inheritedSizes.get("size").width);
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    /** Only the mapping file tells that the class of the values is an embeddable. */
    @Test
    public void testGenericEmbeddableInMappingFile() {
        EntityManager em = xmlEmf.createEntityManager();
        try {
            em.getTransaction().begin();
            XmlEntity entity = new XmlEntity();
            entity.id = 1;
            entity.lengths = new HashMap<>(Map.of("length", new XmlLength<>()));
            entity.lengths.get("length").meters = 7;
            em.persist(entity);
            em.flush();
            em.clear();
            xmlEmf.getCache().evictAll();

            assertEquals(7, em.find(XmlEntity.class, 1).lengths.get("length").meters);
        } finally {
            if (em.getTransaction().isActive()) {
                em.getTransaction().rollback();
            }
            em.close();
        }
    }

    public static class XmlEntity {
        public int id;
        public Map<String, XmlLength<?>> lengths;
    }

    public static class XmlLength<T> {
        public int meters;
    }
}
