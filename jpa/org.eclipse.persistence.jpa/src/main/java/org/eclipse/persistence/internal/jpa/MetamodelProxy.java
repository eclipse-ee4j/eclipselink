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
package org.eclipse.persistence.internal.jpa;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.persistence.AttributeNode;
import jakarta.persistence.Reference;
import jakarta.persistence.Statement;
import jakarta.persistence.StatementReference;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.ManagedType;

import org.eclipse.persistence.queries.AttributeGroup;

/**
 * INTERNAL:
 * Placeholder in a field of a canonical metamodel class for a named element whose details are not known until
 * the persistence unit is deployed. Only the name is known from the beginning, using anything else deploys the
 * persistence unit, like the proxies of the attributes do.
 */
final class MetamodelProxy<T> {

    private final String name;
    private final List<WeakReference<EntityManagerFactoryImpl>> factories = new CopyOnWriteArrayList<>();
    private volatile T value;

    private MetamodelProxy(String name) {
        this.name = name;
    }

    private void addFactory(EntityManagerFactoryImpl factory) {
        factories.removeIf(reference -> reference.get() == null);
        factories.add(new WeakReference<>(factory));
    }

    private T getValue() {
        EntityManagerFactoryImpl closedFactory = null;
        boolean hasOpenFactory = false;
        for (WeakReference<EntityManagerFactoryImpl> reference : factories) {
            if (value != null) {
                break;
            }
            EntityManagerFactoryImpl factory = reference.get();
            if (factory != null && factory.isOpen()) {
                hasOpenFactory = true;
                factory.getDatabaseSession();
            } else if (factory != null) {
                closedFactory = factory;
            }
        }
        if (value == null && !hasOpenFactory && closedFactory != null) {
            // A closed factory can not be deployed anymore, the exception says so.
            closedFactory.getDatabaseSession();
        }
        T current = value;
        if (current == null) {
            throw new IllegalStateException("[" + name + "] is not available in a deployed persistence unit");
        }
        return current;
    }

    /** A placeholder which can be completed. */
    interface Proxy {

        /** Add the factory of a persistence unit which may be deployed later. */
        void addFactory(EntityManagerFactoryImpl factory);

        /** Set what the placeholder stands for. A caller may have retained the placeholder. */
        void setValue(Object value);
    }

    private abstract static class ReferenceProxy<R extends Reference> implements Proxy {

        final MetamodelProxy<R> proxy;

        ReferenceProxy(String name, EntityManagerFactoryImpl factory) {
            proxy = new MetamodelProxy<>(name);
            proxy.addFactory(factory);
        }

        @Override
        public void addFactory(EntityManagerFactoryImpl factory) {
            proxy.addFactory(factory);
        }

        @Override
        @SuppressWarnings("unchecked")
        public void setValue(Object value) {
            proxy.value = (R) value;
        }

        public String getName() {
            return proxy.name;
        }

        public Map<String, Object> getHints() {
            return proxy.getValue().getHints();
        }

        // The arguments are known for the methods of static queries only.

        public List<Class<?>> getParameterTypes() {
            return null;
        }

        public List<String> getParameterNames() {
            return null;
        }

        public List<Object> getArguments() {
            return null;
        }
    }

    static final class QueryProxy extends ReferenceProxy<TypedQueryReference<Object>>
            implements TypedQueryReference<Object>, NamedDeclarations.DeclaredReference {

        QueryProxy(String name, EntityManagerFactoryImpl factory) {
            super(name, factory);
        }

        @Override
        public Class<?> getResultType() {
            return proxy.getValue().getResultType();
        }

        @Override
        public Set<TypedQuery.Option> getOptions() {
            return proxy.getValue().getOptions();
        }

        @Override
        public String getEntityGraphName() {
            return proxy.getValue().getEntityGraphName();
        }
    }

    static final class StatementProxy extends ReferenceProxy<StatementReference> implements StatementReference {

        StatementProxy(String name, EntityManagerFactoryImpl factory) {
            super(name, factory);
        }

        @Override
        public Set<Statement.Option> getOptions() {
            return proxy.getValue().getOptions();
        }
    }

    /** Named entity graph, which can not be modified. */
    static final class GraphProxy extends EntityGraphImpl<Object> implements Proxy {

        private final MetamodelProxy<EntityGraphImpl<Object>> proxy;

        GraphProxy(String name, EntityManagerFactoryImpl factory) {
            super(new AttributeGroup(name));
            proxy = new MetamodelProxy<>(name);
            proxy.addFactory(factory);
        }

        @Override
        public void addFactory(EntityManagerFactoryImpl factory) {
            proxy.addFactory(factory);
        }

        @Override
        @SuppressWarnings("unchecked")
        public void setValue(Object value) {
            proxy.value = (EntityGraphImpl<Object>) value;
        }

        @Override
        public ManagedType<Object> getGraphedType() {
            return proxy.getValue().getGraphedType();
        }

        @Override
        public Class<Object> getClassType() {
            return proxy.getValue().getClassType();
        }

        @Override
        public AttributeGroup getAttributeGroup() {
            return proxy.getValue().getAttributeGroup();
        }

        @Override
        public List<AttributeNode<?>> getAttributeNodes() {
            return proxy.getValue().getAttributeNodes();
        }

        @Override
        public boolean hasAttributeNode(String attributeName) {
            return proxy.getValue().hasAttributeNode(attributeName);
        }

        @Override
        public boolean hasAttributeNode(Attribute<? super Object, ?> attribute) {
            return proxy.getValue().hasAttributeNode(attribute);
        }

        @Override
        public <Y> AttributeNode<Y> getAttributeNode(String attributeName) {
            return proxy.getValue().getAttributeNode(attributeName);
        }

        @Override
        public <Y> AttributeNode<Y> getAttributeNode(Attribute<? super Object, Y> attribute) {
            return proxy.getValue().getAttributeNode(attribute);
        }
    }
}
