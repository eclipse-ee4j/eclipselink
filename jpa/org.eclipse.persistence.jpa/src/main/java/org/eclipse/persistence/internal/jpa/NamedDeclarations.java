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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PessimisticLockScope;
import jakarta.persistence.QueryFlushMode;
import jakarta.persistence.StatementReference;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.persistence.sql.ResultSetMapping;

import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.internal.jpa.metadata.MetadataDescriptor;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.internal.jpa.metadata.accessors.MetadataAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EntityAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.mappings.MappingAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotation;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.graphs.NamedEntityGraphMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.EntityResultMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.SQLResultSetMappingMetadata;
import org.eclipse.persistence.internal.jpa.metamodel.ManagedTypeImpl;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.AttributeGroup;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ResultSetMappingQuery;
import org.eclipse.persistence.queries.SQLResultSetMapping;

import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_NAMED_NATIVE_STATEMENT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_NAMED_NATIVE_STATEMENTS;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_NAMED_STATEMENT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_NAMED_STATEMENTS;

/**
 * INTERNAL:
 * The queries, statements, entity graphs and result set mappings which the classes of a persistence unit
 * declare, with everything the references have to know. Sets the fields for them in the canonical metamodel classes: {@code _n_} for a query
 * or a statement, {@code _n} for an entity graph or a result set mapping.
 * <p>
 * A metamodel class is shared by all the factories using the class, so the references are not bound to
 * a factory. They find the query by its name.
 */
final class NamedDeclarations {

    static final NamedDeclarations NONE = new NamedDeclarations();

    /**
     * Guards the fields, because other factories may be created or deployed at the same time. No other lock may be
     * taken while holding it.
     */
    private static final Object LOCK = new Object();

    // A field has the type of its element, so each kind of element has its own declarations.
    private final Declarations<QueryDeclaration> queries = new Declarations<>(TypedQueryReference.class, "_", "QUERY_");
    // The specification defines no constant for the name of a statement.
    private final Declarations<QueryDeclaration> statements = new Declarations<>(StatementReference.class, "_", null);
    private final Declarations<String> graphs = new Declarations<>(EntityGraph.class, "", "GRAPH_");
    private final Declarations<SQLResultSetMapping> mappings = new Declarations<>(ResultSetMapping.class, "", "MAPPING_");
    // Names of the attribute types used by the result set mappings, by entity name and path.
    private final Map<String, String> attributeTypes = new HashMap<>();
    // Names of the classes other than entities and mapped superclasses. An embeddable can be one of them.
    private final Set<String> otherClasses = new LinkedHashSet<>();

    private NamedDeclarations() {
    }

    NamedDeclarations(MetadataProject project) {
        project.getEntityAccessors().forEach(accessor -> add(project, accessor));
        project.getMetamodelMappedSuperclasses().forEach(accessor -> add(project, accessor));
        project.getDeclaringAccessors().forEach(accessor -> {
            add(project, accessor);
            otherClasses.add(((MetadataClass) accessor.getAccessibleObject()).getName());
        });
    }

    /** Return the names of the declaring classes which are not in the metamodel. */
    Set<String> getUnmanagedClasses(Metamodel metamodel) {
        Set<String> unmanaged = new LinkedHashSet<>(otherClasses);
        metamodel.getManagedTypes().forEach(type -> unmanaged.remove(((ManagedTypeImpl<?>) type).getJavaTypeName()));
        return unmanaged;
    }

    private void add(MetadataProject project, MetadataAccessor accessor) {
        MetadataClass metadataClass = (MetadataClass) accessor.getAccessibleObject();
        String className = metadataClass.getName();
        statements.annotatedNames.put(className, getAnnotatedStatements(metadataClass));
        // The name can be missing in a mapping file, which is not validated.
        project.getNamedQueries(accessor).stream().filter(query -> query.getName() != null)
                .forEach(query -> (query.isStatement() ? statements : queries).add(className, query.getName(), new QueryDeclaration(query)));
        for (NamedEntityGraphMetadata graph : project.getNamedEntityGraphs(accessor)) {
            // An unnamed graph has the name of the entity.
            String name = graph.getName() == null || graph.getName().isEmpty() ? ((EntityAccessor) accessor).getEntityName() : graph.getName();
            // Several entities can contribute to a graph, but it is a graph of the root entity only.
            AttributeGroup root = project.getProject().getAttributeGroups().get(name);
            if (root != null && className.equals(root.getTypeName())) {
                graphs.add(className, name, name);
            }
        }
        // A copy, the project converts the names of the classes in its own ones when it is deployed.
        project.getNamedSQLResultSetMappings(accessor).forEach(mapping -> {
            mappings.add(className, mapping.getName(), mapping.process());
            Stream.concat(mapping.getEntityResults().stream(), mapping.getConstructorResults().stream()
                    .flatMap(constructor -> constructor.getEntityResults().stream())).forEach(result -> addAttributeTypes(project, result));
        });
    }

    /** Return the names of the statements which the class itself declares, whether or not a mapping file replaces them. */
    private static List<String> getAnnotatedStatements(MetadataClass metadataClass) {
        Stream<Object> repeated = Stream.of(JPA_NAMED_STATEMENTS, JPA_NAMED_NATIVE_STATEMENTS).map(metadataClass::getAnnotation)
                .filter(Objects::nonNull).flatMap(container -> Stream.of(container.getAttributeArray("value")));
        Stream<Object> single = Stream.of(JPA_NAMED_STATEMENT, JPA_NAMED_NATIVE_STATEMENT).map(metadataClass::getAnnotation);
        return Stream.concat(repeated, single).filter(Objects::nonNull)
                .map(statement -> ((MetadataAnnotation) statement).getAttributeString("name")).toList();
    }

    private static boolean isUntyped(NamedQueryMetadata query) {
        return query.getResultClass() == null || query.getResultClass().isVoid();
    }

    /** What a reference has to know about its declaration. It is not the metadata, which is only used until the deployment. */
    private record QueryDeclaration(String name, String resultClass, Map<String, Object> hints, Set<TypedQuery.Option> options, String entityGraph) {

        QueryDeclaration(NamedQueryMetadata query) {
            this(query.getName(), isUntyped(query) ? null : query.getJavaClassName(query.getResultClass()), query.getDeclaredHints(), getOptions(query),
                    query.getEntityGraph() == null || query.getEntityGraph().isEmpty() ? null : query.getEntityGraph());
        }
    }

    /**
     * The declarations of one kind.
     * <p>
     * Several names can lead to the same field. The generator reports that, but a mapping file can be added after the
     * class was compiled. The field must not stand for another declaration than the one it was generated for, which is
     * known from the constant for its name or from the annotations. It is not known for a statement of a mapping file.
     */
    private static final class Declarations<T> {

        private final Class<?> fieldType;
        private final String fieldSuffix;
        private final String constantPrefix;
        // By class name, field and name.
        private final Map<String, Map<String, Map<String, T>>> declarations = new HashMap<>();
        // By class name.
        private final Map<String, List<String>> annotatedNames = new HashMap<>();

        Declarations(Class<?> fieldType, String fieldSuffix, String constantPrefix) {
            this.fieldType = fieldType;
            this.fieldSuffix = fieldSuffix;
            this.constantPrefix = constantPrefix;
        }

        void add(String className, String name, T declaration) {
            declarations.computeIfAbsent(className, key -> new HashMap<>()).computeIfAbsent(getField(name), key -> new TreeMap<>())
                    .put(name, declaration);
        }

        void forEachField(Class<?> metamodelClass, String className, AbstractSession session, BiConsumer<String, T> action) {
            declarations.getOrDefault(className, Map.of()).forEach((field, candidates) -> {
                if (findField(metamodelClass, field, fieldType) == null) {
                    return;
                }
                Optional<String> generatedName = getGeneratedNames(metamodelClass, className).filter(name -> getField(name).equals(field)).findFirst();
                String name = generatedName.orElseGet(() -> candidates.size() == 1 ? candidates.keySet().iterator().next() : null);
                if (name != null && candidates.containsKey(name)) {
                    action.accept(field, candidates.get(name));
                } else {
                    session.logThrowable(SessionLog.WARNING, SessionLog.METAMODEL, new IllegalStateException(
                            "The field [%s] of the class [%s] is not set, because it is not known to stand for one of the names %s."
                                    .formatted(field, metamodelClass.getName(), candidates.keySet())));
                }
            });
        }

        private Stream<String> getGeneratedNames(Class<?> metamodelClass, String className) {
            if (constantPrefix == null) {
                return annotatedNames.getOrDefault(className, List.of()).stream();
            }
            return Stream.of(metamodelClass.getDeclaredFields())
                    .filter(field -> field.getName().startsWith(constantPrefix) && field.getType() == String.class && Modifier.isStatic(field.getModifiers()))
                    .map(field -> (String) getValue(field)).filter(Objects::nonNull);
        }

        /** Return the name of the field, in which each character that is not allowed in Java is replaced. */
        private String getField(String name) {
            StringBuilder field = new StringBuilder("_");
            name.codePoints().map(c -> Character.isJavaIdentifierPart(c) ? c : '_').forEach(field::appendCodePoint);
            return field.append(fieldSuffix).toString();
        }
    }

    private void addAttributeTypes(MetadataProject project, EntityResultMetadata result) {
        EntityAccessor entity = project.getEntityAccessor(result.getEntityClass().getName());
        if (entity != null) {
            result.getFieldResults().forEach(field -> addAttributeTypes(entity, field.getName().split("\\.")));
        }
    }

    private void addAttributeTypes(EntityAccessor entity, String[] path) {
        MetadataDescriptor descriptor = entity.getDescriptor();
        String key = entity.getJavaClassName();
        for (String name : path) {
            MappingAccessor attribute = descriptor == null ? null : getAttribute(descriptor, name);
            if (attribute == null) {
                return;
            }
            key += "." + name;
            attributeTypes.put(key, attribute.getReferenceClassName());
            // A path leads through a relationship to the parts of a composite foreign key.
            boolean isNested = attribute.isEmbedded() || attribute.isEmbeddedId() || attribute.isOneToOne() || attribute.isManyToOne();
            descriptor = isNested ? attribute.getReferenceDescriptor() : null;
        }
    }

    private static MappingAccessor getAttribute(MetadataDescriptor descriptor, String name) {
        return descriptor.getMappingAccessors().stream().filter(attribute -> attribute.getAttributeName().equals(name)).findFirst()
                .orElseGet(() -> descriptor.isInheritanceSubclass() ? getAttribute(descriptor.getInheritanceParentDescriptor(), name) : null);
    }

    /**
     * Set the empty fields of a metamodel class when a factory is created. References and graphs get placeholders
     * until the persistence unit is deployed. EclipseLink can not implement a result set mapping, which is a sealed
     * type, but it does not need a deployed persistence unit to create one.
     */
    void preInitialize(Class<?> metamodelClass, String className, EntityManagerFactoryImpl factory, AbstractSession session) {
        queries.forEachField(metamodelClass, className, session, (field, query) ->
                preInitialize(metamodelClass, field, TypedQueryReference.class, () -> new MetamodelProxy.QueryProxy(query.name(), factory), factory));
        statements.forEachField(metamodelClass, className, session, (field, statement) ->
                preInitialize(metamodelClass, field, StatementReference.class,
                        () -> new MetamodelProxy.StatementProxy(statement.name(), factory), factory));
        graphs.forEachField(metamodelClass, className, session, (field, name) ->
                preInitialize(metamodelClass, field, EntityGraph.class, () -> new MetamodelProxy.GraphProxy(name, factory), factory));
        mappings.forEachField(metamodelClass, className, session, (field, mapping) ->
                preInitialize(metamodelClass, field, ResultSetMapping.class, () -> {
                    try {
                        ClassLoader loader = metamodelClass.getClassLoader();
                        mapping.convertClassNamesToClasses(loader);
                        return ResultSetMappingTranslator.toJakartaMapping(mapping, (entity, path) -> getAttributeType(entity, path, loader, null));
                    } catch (RuntimeException e) {
                        // The deployment tries it again and logs a warning.
                        session.logThrowable(SessionLog.FINEST, SessionLog.METAMODEL, e);
                        return null;
                    }
                }, factory));
    }

    private Class<?> getAttributeType(Class<?> entity, List<String> path, ClassLoader loader, AbstractSession session) {
        String type = attributeTypes.get(entity.getName() + "." + String.join(".", path));
        if (type != null) {
            return loadClass(type, loader);
        } else if (session != null) {
            return ResultSetMappingTranslator.getAttributeType(session.getDescriptor(entity), path);
        }
        throw new IllegalArgumentException("Unknown result mapping attribute: " + path.get(path.size() - 1));
    }

    private static Class<?> loadClass(String name, ClassLoader loader) {
        Class<?> primitive = ConversionManager.getPrimitiveClass(name);
        try {
            return primitive == null ? Class.forName(name, false, loader) : primitive;
        } catch (ClassNotFoundException e) {
            throw new IllegalArgumentException(e);
        }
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
        queries.forEachField(metamodelClass, className, session, (field, query) ->
                initialize(metamodelClass, field, TypedQueryReference.class, () -> createQueryReference(query, session), session));
        statements.forEachField(metamodelClass, className, session, (field, statement) ->
                initialize(metamodelClass, field, StatementReference.class,
                        () -> new StatementReferenceImpl(statement.name(), statement.hints(), Set.of()), session));
        graphs.forEachField(metamodelClass, className, session, (field, name) ->
                initialize(metamodelClass, field, EntityGraph.class, () -> createEntityGraph(name, session, metamodel), session));
        mappings.forEachField(metamodelClass, className, session, (field, mapping) ->
                initialize(metamodelClass, field, ResultSetMapping.class, () -> createResultSetMapping(mapping.getName(), session), session));
    }

    private static void initialize(Class<?> metamodelClass, String fieldName, Class<?> type, Supplier<?> supplier, AbstractSession session) {
        initialize(metamodelClass, fieldName, type, () -> {
            try {
                return supplier.get();
            } catch (RuntimeException e) {
                // A wrong element fails when it is used, it must not leave the other fields empty.
                session.logThrowable(SessionLog.WARNING, SessionLog.METAMODEL, e);
                return null;
            }
        });
    }

    static void initialize(Class<?> metamodelClass, String fieldName, Class<?> type, Supplier<?> supplier) {
        Field field = findField(metamodelClass, fieldName, type);
        if (field != null) {
            Object value = supplier.get();
            synchronized (LOCK) {
                Object previous = getValue(field);
                if (value == null && !(previous instanceof MetamodelProxy.Proxy)) {
                    // The field is empty or has the value of another factory.
                    return;
                }
                setValue(field, value);
                if (previous instanceof MetamodelProxy.Proxy proxy) {
                    proxy.setValue(value);
                }
            }
        }
    }

    private static TypedQueryReference<?> createQueryReference(QueryDeclaration declaration, AbstractSession session) {
        Class<?> type;
        if (declaration.resultClass() == null) {
            // There is no query if its tables depend on the tenant, then it belongs to the entity managers.
            DatabaseQuery query = session.getQuery(declaration.name());
            type = query == null ? null : getResultType(query, session);
        } else {
            type = ConversionManager.getObjectClass(loadClass(declaration.resultClass(), session.getLoader()));
        }
        return new DeclaredQueryReference(declaration.name(), type, declaration.hints(), declaration.options(), declaration.entityGraph());
    }

    /** Return the options of the annotation or of orm.xml, without the ones which are the default. */
    private static Set<TypedQuery.Option> getOptions(NamedQueryMetadata metadata) {
        return Stream.of(getOption(LockModeType.NONE, metadata.getLockMode()), getOption(PessimisticLockScope.NORMAL, metadata.getLockScope()),
                getOption(QueryFlushMode.DEFAULT, metadata.getFlush())).flatMap(Optional::stream).collect(Collectors.toSet());
    }

    private static <E extends Enum<E> & TypedQuery.Option> Optional<TypedQuery.Option> getOption(E defaultOption, String name) {
        return Stream.<TypedQuery.Option>of(defaultOption.getDeclaringClass().getEnumConstants())
                .filter(option -> option != defaultOption && ((Enum<?>) option).name().equals(name)).findFirst();
    }

    /** Reference to a query which already has the options and the entity graph of the reference, where its hints do not override them. */
    interface DeclaredReference {
    }

    static final class DeclaredQueryReference extends TypedQueryReferenceImpl<Object> implements DeclaredReference {

        private DeclaredQueryReference(String name, Class<?> resultType, Map<String, Object> hints, Set<TypedQuery.Option> options, String entityGraph) {
            super(name, resultType, hints, options, entityGraph);
        }
    }

    /** Infer the type of a query which does not declare it. Return null if that is not possible. */
    private static Class<?> getResultType(DatabaseQuery query, AbstractSession session) {
        Class<?> type = EJBQueryImpl.queryResultType(query);
        if (type == null && query instanceof ResultSetMappingQuery mappingQuery) {
            List<SQLResultSetMapping> resultSetMappings = mappingQuery.getSQLResultSetMappings(session);
            if (resultSetMappings.size() == 1 && resultSetMappings.get(0) != null) {
                try {
                    type = ResultSetMappingTranslator.toJakartaMapping(resultSetMappings.get(0), session).type();
                } catch (IllegalArgumentException e) {
                    // The mapping is wrong, its own field reports it.
                    session.logThrowable(SessionLog.FINEST, SessionLog.METAMODEL, e);
                }
            }
        }
        return type == null ? null : ConversionManager.getObjectClass(type);
    }

    private static EntityGraph<?> createEntityGraph(String name, AbstractSession session, Metamodel metamodel) {
        AttributeGroup group = session.getAttributeGroups().get(name);
        if (group == null) {
            return null;
        }
        EntityGraphImpl<?> graph = new EntityGraphImpl<>(group.clone(), session.getDescriptor(group.getType()), metamodel);
        // It is shared by the whole application.
        graph.isMutable = false;
        return graph;
    }

    /** A session customizer may have changed the mapping, or added attributes which only the descriptor knows. */
    private ResultSetMapping<?> createResultSetMapping(String name, AbstractSession session) {
        SQLResultSetMapping mapping = session.getProject().getSQLResultSetMappings().get(name);
        return mapping == null ? null : ResultSetMappingTranslator.toJakartaMapping(mapping,
                (entity, path) -> getAttributeType(entity, path, session.getLoader(), session));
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
