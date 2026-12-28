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

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.StatementReference;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.persistence.sql.ResultSetMapping;

import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.ClassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EntityAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.graphs.NamedEntityGraphMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedQueryMetadata;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.AttributeGroup;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ResultSetMappingQuery;
import org.eclipse.persistence.queries.SQLResultSetMapping;

/**
 * INTERNAL:
 * The names of the queries, statements, entity graphs and result set mappings which the managed classes of
 * a persistence unit declare. Sets the fields for them in the canonical metamodel classes: {@code _n_} for a query
 * or a statement, {@code _n} for an entity graph or a result set mapping.
 * <p>
 * A metamodel class is shared by all the factories using the managed class, so the references are not bound to
 * a factory. They find the query by its name.
 */
final class NamedDeclarations {

    static final NamedDeclarations NONE = new NamedDeclarations();

    /**
     * Guards the fields, because other factories may be created or deployed at the same time. No other lock may be
     * taken while holding it.
     */
    private static final Object LOCK = new Object();

    private final Map<String, Set<String>> queries = new HashMap<>();
    private final Map<String, Set<String>> graphs = new HashMap<>();
    private final Map<String, Map<String, SQLResultSetMapping>> mappings = new HashMap<>();

    private NamedDeclarations() {
    }

    NamedDeclarations(MetadataProject project) {
        project.getEntityAccessors().forEach(accessor -> add(project, accessor));
        project.getMetamodelMappedSuperclasses().forEach(accessor -> add(project, accessor));
    }

    private void add(MetadataProject project, ClassAccessor accessor) {
        String className = ((MetadataClass) accessor.getAccessibleObject()).getName();
        project.getNamedQueries(accessor).stream().map(NamedQueryMetadata::getName).forEach(name -> add(queries, className, name));
        project.getNamedEntityGraphs(accessor).stream().map(NamedEntityGraphMetadata::getName)
                // An unnamed graph has the name of the entity.
                .map(name -> name == null || name.isEmpty() ? ((EntityAccessor) accessor).getEntityName() : name)
                .forEach(name -> add(graphs, className, name));
        // A copy, the project converts the names of the classes in its own ones when it is deployed.
        project.getNamedSQLResultSetMappings(accessor).forEach(mapping ->
                mappings.computeIfAbsent(className, key -> new TreeMap<>()).put(mapping.getName(), mapping.process()));
    }

    private static void add(Map<String, Set<String>> declarations, String className, String name) {
        declarations.computeIfAbsent(className, key -> new TreeSet<>()).add(name);
    }

    /**
     * Set the empty fields of a metamodel class when a factory is created. References and graphs get placeholders
     * until the persistence unit is deployed. EclipseLink can not implement a result set mapping, which is a sealed
     * type, but it does not need a deployed persistence unit to create one.
     */
    void preInitialize(Class<?> metamodelClass, String className, EntityManagerFactoryImpl factory, AbstractSession session) {
        for (String name : queries.getOrDefault(className, Set.of())) {
            preInitialize(metamodelClass, getReferenceField(name), TypedQueryReference.class,
                    () -> new MetamodelProxy.QueryProxy(name, factory), factory);
            preInitialize(metamodelClass, getReferenceField(name), StatementReference.class,
                    () -> new MetamodelProxy.StatementProxy(name, factory), factory);
        }
        for (String name : graphs.getOrDefault(className, Set.of())) {
            preInitialize(metamodelClass, getField(name), EntityGraph.class, () -> new MetamodelProxy.GraphProxy(name, factory), factory);
        }
        mappings.getOrDefault(className, Map.of()).forEach((name, mapping) ->
                preInitialize(metamodelClass, getField(name), ResultSetMapping.class, () -> {
                    try {
                        mapping.convertClassNamesToClasses(metamodelClass.getClassLoader());
                        return ResultSetMappingTranslator.toJakartaMapping(mapping, null);
                    } catch (RuntimeException e) {
                        // The deployment tries it again, it knows more about the attributes.
                        session.logThrowable(SessionLog.FINEST, SessionLog.METAMODEL, e);
                        return null;
                    }
                }, factory));
    }

    static void preInitialize(Class<?> metamodelClass, String fieldName, Class<?> type, Supplier<?> supplier,
            EntityManagerFactoryImpl factory) {
        Field field = findField(metamodelClass, fieldName, type);
        if (field != null) {
            Object value = getValue(field) == null ? supplier.get() : null;
            synchronized (LOCK) {
                Object current = getValue(field);
                if (current == null) {
                    setValue(field, value);
                } else if (current instanceof MetamodelProxy.Proxy proxy) {
                    proxy.addFactory(factory);
                }
            }
        }
    }

    /**
     * Set the fields of a metamodel class.
     */
    void initialize(Class<?> metamodelClass, String className, AbstractSession session, Metamodel metamodel) {
        for (String name : queries.getOrDefault(className, Set.of())) {
            initialize(metamodelClass, getReferenceField(name), TypedQueryReference.class, () -> createQueryReference(name, session));
            initialize(metamodelClass, getReferenceField(name), StatementReference.class, () -> createStatementReference(name, session));
        }
        for (String name : graphs.getOrDefault(className, Set.of())) {
            initialize(metamodelClass, getField(name), EntityGraph.class, () -> createEntityGraph(name, className, session, metamodel));
        }
        for (String name : mappings.getOrDefault(className, Map.of()).keySet()) {
            initialize(metamodelClass, getField(name), ResultSetMapping.class, () -> createResultSetMapping(name, session));
        }
    }

    static void initialize(Class<?> metamodelClass, String fieldName, Class<?> type, Supplier<?> supplier) {
        Field field = findField(metamodelClass, fieldName, type);
        if (field != null) {
            Object value = supplier.get();
            synchronized (LOCK) {
                Object previous = getValue(field);
                setValue(field, value);
                if (previous instanceof MetamodelProxy.Proxy proxy) {
                    proxy.setValue(value);
                }
            }
        }
    }

    private static TypedQueryReference<?> createQueryReference(String name, AbstractSession session) {
        DatabaseQuery query = session.getQuery(name);
        return query == null ? null : new TypedQueryReferenceImpl<>(name, getResultType(query, session), QueryHintsHandler.get(query));
    }

    /** Return null if the query does not declare the type and it can not be inferred. */
    private static Class<?> getResultType(DatabaseQuery query, AbstractSession session) {
        Class<?> type = EJBQueryImpl.queryResultType(query);
        if (type == null && query instanceof ResultSetMappingQuery mappingQuery) {
            List<SQLResultSetMapping> resultSetMappings = mappingQuery.getSQLResultSetMappings(session);
            if (resultSetMappings.size() == 1 && resultSetMappings.get(0) != null) {
                ResultSetMapping<?> mapping = toJakartaMapping(resultSetMappings.get(0), session);
                type = mapping == null ? null : mapping.type();
            }
        }
        return type == null ? null : ConversionManager.getObjectClass(type);
    }

    private static StatementReference createStatementReference(String name, AbstractSession session) {
        DatabaseQuery query = session.getQuery(name);
        return query == null ? null : new StatementReferenceImpl(name, QueryHintsHandler.get(query), Set.of());
    }

    private static EntityGraph<?> createEntityGraph(String name, String className, AbstractSession session, Metamodel metamodel) {
        AttributeGroup group = session.getAttributeGroups().get(name);
        if (group == null || !className.equals(group.getTypeName())) {
            // Another entity may contribute to a graph with the same name, which is a graph of one entity only.
            return null;
        }
        EntityGraphImpl<?> graph = new EntityGraphImpl<>(group.clone(), session.getDescriptor(group.getType()), metamodel);
        // It is shared by the whole application.
        graph.isMutable = false;
        return graph;
    }

    private static ResultSetMapping<?> createResultSetMapping(String name, AbstractSession session) {
        SQLResultSetMapping mapping = session.getProject().getSQLResultSetMappings().get(name);
        return mapping == null ? null : toJakartaMapping(mapping, session);
    }

    private static ResultSetMapping<?> toJakartaMapping(SQLResultSetMapping mapping, AbstractSession session) {
        try {
            return ResultSetMappingTranslator.toJakartaMapping(mapping, session);
        } catch (IllegalArgumentException e) {
            // A wrong mapping fails when it is used, it must not leave the other fields empty.
            session.logThrowable(SessionLog.WARNING, SessionLog.METAMODEL, e);
            return null;
        }
    }

    private static String getReferenceField(String name) {
        return getField(name) + "_";
    }

    private static String getField(String name) {
        StringBuilder field = new StringBuilder("_");
        name.codePoints().map(c -> Character.isJavaIdentifierPart(c) ? c : '_').forEach(field::appendCodePoint);
        return field.toString();
    }

    /** Return the field, or null if a metamodel class, e.g. of an older generator, does not have it. */
    private static Field findField(Class<?> metamodelClass, String name, Class<?> type) {
        try {
            Field field = metamodelClass.getDeclaredField(name);
            return field.getType() == type && Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers()) ? field : null;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    private static Object getValue(Field field) {
        try {
            field.setAccessible(true);
            return field.get(null);
        } catch (IllegalAccessException e) {
            throw invalidField(field, e);
        }
    }

    private static void setValue(Field field, Object value) {
        try {
            field.set(null, value);
        } catch (IllegalAccessException e) {
            throw invalidField(field, e);
        }
    }

    private static ValidationException invalidField(Field field, Exception cause) {
        ValidationException exception = ValidationException.invalidFieldForClass(field.getName(), field.getDeclaringClass());
        exception.setInternalException(cause);
        return exception;
    }
}
