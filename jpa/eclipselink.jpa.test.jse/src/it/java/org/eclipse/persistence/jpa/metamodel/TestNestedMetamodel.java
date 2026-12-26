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
package org.eclipse.persistence.jpa.metamodel;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.ManagedType;

import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.metamodel.proxy.AttributeProxyImpl;
import org.eclipse.persistence.jpa.PersistenceProvider;
import org.eclipse.persistence.jpa.metamodel.model.NestedModels;
import org.eclipse.persistence.jpa.metamodel.model.NestedModels_;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** The canonical metamodel classes of nested classes, {@code Outer_.Inner_} for {@code Outer.Inner}. */
public class TestNestedMetamodel {

    /** The metamodel classes by their managed classes. */
    private static final Map<Class<?>, Class<?>> CLASSES = Map.of(
            NestedModels.Base.class, NestedModels_.Base_.class,
            NestedModels.Address.class, NestedModels_.Address_.class,
            NestedModels.Order.class, NestedModels_.Order_.class,
            NestedModels.Order.My$Part.class, NestedModels_.Order_.My$Part_.class,
            NestedModels.LINE, NestedModels_.LINE);

    @Test
    public void fieldsAreSet() throws Exception {
        Map<String, Object> properties = new HashMap<>();
        PersistenceConfiguration configuration = new PersistenceConfiguration("nested-metamodel")
                .provider(PersistenceProvider.class.getName())
                .transactionType(PersistenceUnitTransactionType.RESOURCE_LOCAL);
        CLASSES.keySet().forEach(configuration::managedClass);
        for (String property : List.of(PersistenceUnitProperties.JDBC_DRIVER, PersistenceUnitProperties.JDBC_URL,
                PersistenceUnitProperties.JDBC_USER, PersistenceUnitProperties.JDBC_PASSWORD, PersistenceUnitProperties.TARGET_DATABASE)) {
            String value = System.getProperty(property);
            if (value != null) {
                properties.put(property, value);
            }
        }
        configuration.properties(properties);

        try (EntityManagerFactory factory = configuration.createEntityManagerFactory()) {
            for (Class<?> metamodelClass : CLASSES.values()) {
                for (Field field : getAttributeFields(metamodelClass)) {
                    assertTrue(field.toString(), field.get(null) instanceof AttributeProxyImpl);
                }
            }

            for (Map.Entry<Class<?>, Class<?>> entry : CLASSES.entrySet()) {
                ManagedType<?> type = factory.getMetamodel().managedType(entry.getKey());
                Field typeField = entry.getValue().getDeclaredField("class_");
                typeField.setAccessible(true);
                assertSame(type, typeField.get(null));
                List<Field> fields = getAttributeFields(entry.getValue());
                assertEquals(type.getDeclaredAttributes().size(), fields.size());
                for (Field field : fields) {
                    assertSame(type.getDeclaredAttribute(field.getName()), field.get(null));
                }
            }
        }
    }

    private static List<Field> getAttributeFields(Class<?> metamodelClass) {
        List<Field> fields = Stream.of(metamodelClass.getDeclaredFields())
                .filter(field -> Attribute.class.isAssignableFrom(field.getType())).toList();
        fields.forEach(field -> field.setAccessible(true));
        return fields;
    }
}
