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
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Id;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.metamodel.Attribute;

import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.jpa.test.framework.Emf;
import org.eclipse.persistence.jpa.test.framework.EmfRunner;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * {@code @Access(PROPERTY)} on a field instead of on the getter.
 */
@RunWith(EmfRunner.class)
public class TestMisplacedAccess {

    @Emf(name = "misplaced-access")
    private EntityManagerFactory emf;

    @Test
    public void fieldOfClassWithDefaultAccess() {
        assertInvalid("default");
    }

    @Test
    public void fieldOfClassWithFieldAccess() {
        assertInvalid("field");
    }

    @Test
    public void getterIsAnnotatedToo() {
        deploy("getter");
    }

    @Test
    public void xmlOverridesTheAccessType() {
        deploy("xml");
    }

    @Test
    public void xmlMakesTheFieldTransient() {
        assertEquals(Set.of("id"), deploy("transient"));
    }

    private void assertInvalid(String mapping) {
        Throwable cause = assertThrows(Exception.class, () -> deploy(mapping));
        while (cause.getCause() != null && !(cause instanceof ValidationException)) {
            cause = cause.getCause();
        }
        assertTrue(cause.toString(), cause instanceof ValidationException);
        assertEquals(cause.toString(), ValidationException.INVALID_EXPLICIT_ACCESS_TYPE, ((ValidationException) cause).getErrorCode());
        assertTrue(cause.getMessage(), cause.getMessage().contains("[field name]"));
    }

    /**
     * Returns the names of the persistent attributes.
     */
    private Set<String> deploy(String mapping) {
        PersistenceConfiguration configuration = new PersistenceConfiguration("misplaced-access-" + mapping);
        configuration.mappingFile("META-INF/misplaced-access/" + mapping + "-orm.xml");
        emf.getProperties().forEach((name, value) -> {
            if (name.startsWith("jakarta.persistence.jdbc.")) {
                configuration.property(name, value);
            }
        });
        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            factory.createEntityManager().close();
            return factory.getMetamodel().getEntities().iterator().next().getAttributes().stream()
                    .map(Attribute::getName).collect(Collectors.toSet());
        }
    }

    // The build weaves every annotated entity of this module, so these are entities only in XML.

    public static class DefaultAccess {
        @Id
        int id;
        @Access(AccessType.PROPERTY)
        String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @Access(AccessType.FIELD)
    public static class FieldAccess {
        @Id
        int id;
        @Access(AccessType.PROPERTY)
        String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    @Access(AccessType.FIELD)
    public static class GetterToo {
        @Id
        int id;
        @Access(AccessType.PROPERTY)
        String name;

        @Access(AccessType.PROPERTY)
        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
