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
// Generated with the assistance of Claude Code (Anthropic)
package org.eclipse.persistence.jpa.test.ddl;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.SchemaManager;
import java.util.Map;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.test.ddl.model.PlainSchemaRecord;
import org.eclipse.persistence.jpa.test.ddl.model.SequencedRecord;
import org.eclipse.persistence.jpa.test.ddl.model.UnaryCounterRecord;
import org.eclipse.persistence.jpa.test.framework.DDLGen;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.eclipse.persistence.jpa.test.framework.PUPropertiesProvider;
import org.eclipse.persistence.sequencing.DefaultSequence;
import org.eclipse.persistence.sequencing.UnaryTableSequence;
import org.eclipse.persistence.sessions.SessionCustomizer;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * {@link SchemaManager#truncate()} must keep the counter of a {@link UnaryTableSequence} whose table an entity also
 * maps. The table of a unary sequence is named after the sequence, also when the sequence is a
 * {@link DefaultSequence} that refers to a unary default sequence. (eclipse-ee4j/eclipselink#3103)
 * <p>
 * All tables are in the connection's default schema, so the tests run on every database.
 */
@RunWith(EmfRunner.class)
public class TestSchemaManagerTruncateUnarySequence implements PUPropertiesProvider {
    private static final String OTHER_SEQUENCE = "SM_UNARY_OTHER";

    // The sequence is registered by name; the default sequence is the platform's.
    @Emf(name = "TruncateUnaryNamed", createTables = DDLGen.NONE,
            classes = {SequencedRecord.class, UnaryCounterRecord.class, PlainSchemaRecord.class})
    private EntityManagerFactory named;

    // The sequence is registered by name, and the default sequence is another unary sequence.
    @Emf(name = "TruncateUnaryNamedAndDefault", createTables = DDLGen.NONE,
            classes = {SequencedRecord.class, UnaryCounterRecord.class, PlainSchemaRecord.class})
    private EntityManagerFactory namedAndDefault;

    // The sequence is itself the default sequence.
    @Emf(name = "TruncateUnaryDefault", createTables = DDLGen.NONE,
            classes = {SequencedRecord.class, UnaryCounterRecord.class, PlainSchemaRecord.class})
    private EntityManagerFactory asDefault;

    // The sequence refers to the default sequence, which is a unary sequence of another name.
    @Emf(name = "TruncateUnaryReference", createTables = DDLGen.NONE,
            classes = {SequencedRecord.class, UnaryCounterRecord.class, PlainSchemaRecord.class})
    private EntityManagerFactory reference;

    @Override
    public Map<String, Object> getAdditionalPersistenceProperties(String puName) {
        SessionCustomizer customizer = session -> {
            var login = session.getLogin();
            switch (puName) {
                case "TruncateUnaryNamed" -> login.addSequence(unary(UnaryCounterRecord.TABLE));
                case "TruncateUnaryNamedAndDefault" -> {
                    login.setDefaultSequence(unary(OTHER_SEQUENCE));
                    login.addSequence(unary(UnaryCounterRecord.TABLE));
                }
                case "TruncateUnaryDefault" -> login.setDefaultSequence(unary(UnaryCounterRecord.TABLE));
                // EclipseLink registers a DefaultSequence for the name, which is not registered here
                case "TruncateUnaryReference" -> login.setDefaultSequence(unary(OTHER_SEQUENCE));
                default -> throw new IllegalArgumentException(puName);
            }
            session.getDescriptor(SequencedRecord.class).setSequenceNumberName(UnaryCounterRecord.TABLE);
        };
        return Map.of(PersistenceUnitProperties.SESSION_CUSTOMIZER, customizer,
                "eclipselink.cache.shared.default", "false");
    }

    @Test
    public void truncateKeepsNamedUnarySequence() {
        assertKeepsCounter(named);
    }

    @Test
    public void truncateKeepsNamedUnarySequenceBesideUnaryDefault() {
        assertKeepsCounter(namedAndDefault);
    }

    @Test
    public void truncateKeepsUnaryDefaultSequence() {
        assertKeepsCounter(asDefault);
    }

    @Test
    public void truncateKeepsReferenceToUnaryDefaultSequence() {
        assertKeepsCounter(reference);
    }

    private static void assertKeepsCounter(EntityManagerFactory factory) {
        Assert.assertNotNull("The factory must be injected", factory);
        SchemaManager schemaManager = factory.getSchemaManager();
        try {
            schemaManager.create(false);
            // Another mapped table, which must be emptied each time
            persist(factory, new PlainSchemaRecord(1L, "mapped"));
            long first = persistSequenced(factory);
            long second = persistSequenced(factory);
            Assert.assertEquals("The counter must be in the mapped table", second, counter(factory));

            // Twice: the sequence must also be found after it was looked up before
            for (int i = 1; i <= 2; i++) {
                schemaManager.truncate();

                Assert.assertEquals("truncate() must empty the entity table", 0, count(factory, "SequencedRecord"));
                Assert.assertEquals("truncate() must empty the other table", 0, count(factory, "PlainSchemaRecord"));
                Assert.assertEquals("truncate() must keep the one counter row", 1, count(factory, "UnaryCounterRecord"));
                Assert.assertEquals("truncate() must keep the counter value", second + i - 1, counter(factory));
                Assert.assertEquals("The next id must continue the sequence", second + i, persistSequenced(factory));
                persist(factory, new PlainSchemaRecord(1L, "mapped"));
            }
            Assert.assertEquals("The ids must be consecutive", first + 1, second);
        } finally {
            schemaManager.drop(false);
        }
    }

    private static UnaryTableSequence unary(String name) {
        return new UnaryTableSequence(name, 1, UnaryCounterRecord.COUNTER);
    }

    private static long persistSequenced(EntityManagerFactory factory) {
        SequencedRecord entity = new SequencedRecord();
        persist(factory, entity);
        return entity.id;
    }

    private static void persist(EntityManagerFactory factory, Object entity) {
        try (EntityManager em = factory.createEntityManager()) {
            em.getTransaction().begin();
            try {
                em.persist(entity);
                em.getTransaction().commit();
            } finally {
                if (em.getTransaction().isActive()) {
                    em.getTransaction().rollback();
                }
            }
        }
    }

    private static long count(EntityManagerFactory factory, String entity) {
        return query(factory, "SELECT COUNT(e) FROM " + entity + " e");
    }

    private static long counter(EntityManagerFactory factory) {
        return query(factory, "SELECT MAX(e.count) FROM UnaryCounterRecord e");
    }

    private static long query(EntityManagerFactory factory, String jpql) {
        try (EntityManager em = factory.createEntityManager()) {
            return em.createQuery(jpql, Long.class).getSingleResult();
        }
    }
}
