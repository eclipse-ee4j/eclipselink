/*
 * Copyright (c) 2027 Contributors to the Eclipse Foundation. All rights reserved.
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

import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import jakarta.persistence.TableGenerator;

import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.Property;
import org.eclipse.persistence.sequencing.NativeSequence;
import org.eclipse.persistence.sequencing.Sequence;
import org.eclipse.persistence.sequencing.TableSequence;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A generator without a name belongs to the entity that declares it, on the class as well as on the identifier.
 */
@RunWith(EmfRunner.class)
public class TestUnnamedGenerators {

    @Emf(name = "UnnamedGenerators", createTables = DDLGen.DROP_CREATE, classes = { OnClass.class, OnId.class, TableOnClass.class,
            TableOnId.class, Parent.class, Child.class, IdParent.class, IdChild.class })
    private EntityManagerFactory emf;

    @Emf(name = "XmlUnnamedGenerators", createTables = DDLGen.DROP_CREATE, mappingFiles = "META-INF/unnamed-generators.xml",
            classes = { XmlOnClass.class, XmlOnId.class, XmlTableOnClass.class, XmlTableOnId.class },
            properties = @Property(name = "eclipselink.orm.validate.schema", value = "true"))
    private EntityManagerFactory xmlEmf;

    @Emf(name = "EclipseLinkXmlUnnamedGenerators", createTables = DDLGen.DROP_CREATE,
            mappingFiles = "META-INF/eclipselink-unnamed-generators.xml",
            classes = { XmlOnClass.class, XmlOnId.class, XmlTableOnClass.class, XmlTableOnId.class },
            properties = @Property(name = "eclipselink.orm.validate.schema", value = "true"))
    private EntityManagerFactory eclipseLinkXmlEmf;

    @Test
    public void annotations() {
        assertSequence(emf, new OnClass(), "UNG_CLASS_SEQ");
        assertSequence(emf, new OnId(), "UNG_ID_SEQ");
        assertTable(emf, new TableOnClass(), "UNG_CLASS_GEN");
        assertTable(emf, new TableOnId(), "UNG_ID_GEN");
    }

    @Test
    public void mappedSuperclass() {
        assertSequence(emf, new Child(), "UNG_PARENT_SEQ");
        assertSequence(emf, new IdChild(), "UNG_PARENT_ID_SEQ");
    }

    @Test
    public void mappingFile() {
        assertMappingFile(xmlEmf, "XUNG");
    }

    @Test
    public void eclipseLinkMappingFile() {
        assertMappingFile(eclipseLinkXmlEmf, "EUNG");
    }

    private static void assertMappingFile(EntityManagerFactory factory, String prefix) {
        assertSequence(factory, new XmlOnClass(), prefix + "_CLASS_SEQ");
        assertSequence(factory, new XmlOnId(), prefix + "_ID_SEQ");
        assertTable(factory, new XmlTableOnClass(), prefix + "_CLASS_GEN");
        assertTable(factory, new XmlTableOnId(), prefix + "_ID_GEN");
    }

    private static void assertSequence(EntityManagerFactory factory, Object entity, String name) {
        Sequence sequence = persist(factory, entity);
        assertTrue(sequence.toString(), sequence instanceof NativeSequence);
        assertEquals(name, sequence.getName());
    }

    private static void assertTable(EntityManagerFactory factory, Object entity, String table) {
        assertEquals(table, ((TableSequence) persist(factory, entity)).getTableName());
    }

    // Returns the sequence of the entity
    private static Sequence persist(EntityManagerFactory factory, Object entity) {
        factory.runInTransaction(em -> em.persist(entity));
        assertTrue(((Number) factory.getPersistenceUnitUtil().getIdentifier(entity)).intValue() > 0);
        DatabaseSessionImpl session = (DatabaseSessionImpl) factory.unwrap(JpaEntityManagerFactory.class).getDatabaseSession();
        return session.getDescriptor(entity.getClass()).getSequence();
    }

    @Entity(name = "UnnamedOnClass")
    @Table(name = "UNG_ONCLASS")
    @SequenceGenerator(sequenceName = "UNG_CLASS_SEQ")
    public static class OnClass {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        private int id;
        private String name;
    }

    @Entity(name = "UnnamedOnId")
    @Table(name = "UNG_ONID")
    public static class OnId {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        @SequenceGenerator(sequenceName = "UNG_ID_SEQ")
        private int id;
        private String name;
    }

    @Entity(name = "UnnamedTableOnClass")
    @Table(name = "UNG_TABLEONCLASS")
    @TableGenerator(table = "UNG_CLASS_GEN")
    public static class TableOnClass {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE)
        private int id;
        private String name;
    }

    @Entity(name = "UnnamedTableOnId")
    @Table(name = "UNG_TABLEONID")
    public static class TableOnId {
        @Id
        @GeneratedValue(strategy = GenerationType.TABLE)
        @TableGenerator(table = "UNG_ID_GEN")
        private int id;
        private String name;
    }

    @MappedSuperclass
    @SequenceGenerator(sequenceName = "UNG_PARENT_SEQ")
    public static class Parent {
    }

    @Entity(name = "UnnamedGeneratorChild")
    @Table(name = "UNG_CHILD")
    public static class Child extends Parent {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        private int id;
        private String name;
    }

    @MappedSuperclass
    public static class IdParent {
        @Id
        @GeneratedValue(strategy = GenerationType.SEQUENCE)
        @SequenceGenerator(sequenceName = "UNG_PARENT_ID_SEQ")
        private int id;
        private String name;
    }

    @Entity(name = "UnnamedGeneratorIdChild")
    @Table(name = "UNG_IDCHILD")
    public static class IdChild extends IdParent {
    }

    public static class XmlOnClass {
        private int id;
        private String name;
    }

    public static class XmlOnId {
        private int id;
        private String name;
    }

    public static class XmlTableOnClass {
        private int id;
        private String name;
    }

    public static class XmlTableOnId {
        private int id;
        private String name;
    }
}
