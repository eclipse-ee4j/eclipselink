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

package org.eclipse.persistence.internal.jpa.modelgen;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;

import org.eclipse.persistence.config.ParserType;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.metadata.MetadataConstants;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.queries.ColumnResultMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.ConstructorResultMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.EntityResultMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedNativeQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedStoredProcedureQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.SQLResultSetMappingMetadata;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnit;
import org.eclipse.persistence.queries.JPAQueryBuilder;
import org.eclipse.persistence.sessions.Project;

/**
 * Finds the types of the results of named queries and result set mappings, as names of classes.
 */
final class QueryResultTypes {

    // A string literal, a parenthesis, a comma or a word. A word of a path or a parameter keeps its "." or ":".
    private static final Pattern QUERY_TOKEN = Pattern.compile("'[^']*'|[(),]|[.:]?\\p{javaJavaIdentifierStart}\\p{javaJavaIdentifierPart}*");
    // The words which can follow the select clause.
    private static final Set<String> AFTER_SELECT = Set.of("from", "where", "group", "having", "order", "union", "intersect", "except");

    private final ProcessingEnvironment processingEnv;

    // Takes a message and its arguments.
    private final BiConsumer<String, Object[]> log;

    // The query parsers by their names, empty if one can not be used.
    private final Map<String, Optional<JPAQueryBuilder>> parsers = new HashMap<>();

    private final Map<PersistenceUnit, PersistenceUnitTypeModel> models = new IdentityHashMap<>();

    QueryResultTypes(ProcessingEnvironment processingEnv, BiConsumer<String, Object[]> log) {
        this.processingEnv = processingEnv;
        this.log = log;
    }

    /**
     * Return the type of the results of a named query, or null if the query gets no reference.
     */
    String getResultType(NamedQueryMetadata query, PersistenceUnit persistenceUnit, Function<String, SQLResultSetMappingMetadata> resultSetMappings) {
        if (!query.getResultClass().isVoid()) {
            return getClassName(query.getResultClass());
        }
        if (query.getClass() == NamedQueryMetadata.class) {
            return getJpqlResultType(query, persistenceUnit);
        }
        // Stored procedure queries are a subclass.
        if (query.getClass() == NamedNativeQueryMetadata.class) {
            NamedNativeQueryMetadata nativeQuery = (NamedNativeQueryMetadata) query;
            String mapping = nativeQuery.getResultSetMapping();
            return mapping == null || mapping.isEmpty()
                    ? getResultType(nativeQuery.getEntityResults(), nativeQuery.getConstructorResults(), nativeQuery.getColumnResults())
                    : getResultType(resultSetMappings.apply(mapping));
        }
        // Stored procedures and functions. The ones of the EclipseLink annotations don't return rows unless they say so.
        if (query instanceof NamedStoredProcedureQueryMetadata procedure && query.getAnnotation() != null
                && MetadataConstants.JPA_NAMED_STORED_PROCEDURE_QUERY.equals(query.getAnnotation().getName())) {
            List<MetadataClass> classes = procedure.getResultClasses();
            List<String> mappings = procedure.getResultSetMappings();
            if (!classes.isEmpty()) {
                // Several result sets have no common type.
                return classes.size() == 1 ? getClassName(classes.get(0)) : null;
            }
            if (!mappings.isEmpty()) {
                return mappings.size() == 1 ? getResultType(resultSetMappings.apply(mappings.get(0))) : null;
            }
            return Object[].class.getCanonicalName();
        }
        return null;
    }

    /**
     * Return the type of the only result of the mapping, or Object[] if there are several. The mapping is null if it is not found.
     */
    String getResultType(SQLResultSetMappingMetadata mapping) {
        return mapping == null ? Object.class.getName()
                : getResultType(mapping.getEntityResults(), mapping.getConstructorResults(), mapping.getColumnResults());
    }

    private String getResultType(List<EntityResultMetadata> entities, List<ConstructorResultMetadata> constructors, List<ColumnResultMetadata> columns) {
        List<MetadataClass> types = Stream.of(
                entities.stream().map(EntityResultMetadata::getEntityClass),
                constructors.stream().map(ConstructorResultMetadata::getTargetClass),
                columns.stream().map(ColumnResultMetadata::getType)).flatMap(Function.identity()).toList();
        if (types.size() > 1) {
            return Object[].class.getCanonicalName();
        }
        // The type of a column is optional.
        return types.isEmpty() || types.get(0).isVoid() ? Object.class.getName() : getClassName(types.get(0));
    }

    /**
     * Return the name of a class given in an annotation, which may be primitive.
     */
    private String getClassName(MetadataClass type) {
        for (TypeKind kind : TypeKind.values()) {
            if (kind.isPrimitive() && kind.name().toLowerCase(Locale.ROOT).equals(type.getName())) {
                PrimitiveType primitive = processingEnv.getTypeUtils().getPrimitiveType(kind);
                return processingEnv.getTypeUtils().boxedClass(primitive).getQualifiedName().toString();
            }
        }
        return type.getName();
    }

    /**
     * Return the type of a JPQL query which does not declare one, or null for an update or delete, which has no result.
     */
    private String getJpqlResultType(NamedQueryMetadata query, PersistenceUnit persistenceUnit) {
        String type = getParsedResultType(query, persistenceUnit);
        if (type == null) {
            return getResultTypeOfText(query.getQuery());
        }
        return type.equals(void.class.getName()) ? null : type;
    }

    /**
     * Return what the parser of the unit knows about the type of the query, or null.
     */
    private String getParsedResultType(NamedQueryMetadata query, PersistenceUnit persistenceUnit) {
        String name = processingEnv.getOptions().get(PersistenceUnitProperties.JPQL_PARSER);
        if (name == null) {
            name = persistenceUnit.getPersistenceUnitProperty(PersistenceUnitProperties.JPQL_PARSER);
        }
        JPAQueryBuilder parser = parsers.computeIfAbsent(Objects.requireNonNullElse(name, ParserType.Hermes), this::createParser).orElse(null);
        if (parser == null) {
            return null;
        }
        try {
            return parser.getResultTypeName(query.getQuery(),
                    models.computeIfAbsent(persistenceUnit, unit -> new PersistenceUnitTypeModel(unit, processingEnv)));
        } catch (RuntimeException | LinkageError e) {
            log.accept("The result type of the query {0} is not known: {1}", new Object[] {query.getName(), e});
            return null;
        }
    }

    /**
     * Warn only once about a parser which can not be used, not for each query.
     */
    private Optional<JPAQueryBuilder> createParser(String name) {
        try {
            return Optional.of(newParser(name));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            log.accept("The query parser {0} can not be used, so the fields of queries without a result class"
                    + " have the type Object or Object[]: {1}", new Object[] {name, e});
            return Optional.empty();
        }
    }

    /**
     * Return the parser of the unit, which the processor option or the property of the persistence unit can name.
     */
    private static JPAQueryBuilder newParser(String name) throws ReflectiveOperationException {
        if (name.equalsIgnoreCase(ParserType.Hermes)) {
            // The package of the default parser is not exported to this module.
            return new Project().getQueryBuilder();
        }
        return Class.forName(name, true, QueryResultTypes.class.getClassLoader()).asSubclass(JPAQueryBuilder.class)
                .getConstructor().newInstance();
    }

    /**
     * Return the type which the text of the query allows to tell, or null for an update or delete, which has no result.
     * It is the last resort, if the parser of the unit does not know the type.
     * It is an array if a comma separates two items of the select clause. The clause is optional.
     */
    private static String getResultTypeOfText(String query) {
        Matcher tokens = QUERY_TOKEN.matcher(query);
        String first = "";
        while (tokens.find()) {
            first = tokens.group().toLowerCase(Locale.ROOT);
            if (!first.equals("(")) {
                break;
            }
        }
        if (first.equals("update") || first.equals("delete")) {
            return null;
        }
        if (first.equals("select")) {
            int depth = 0;
            while (tokens.find()) {
                String token = tokens.group();
                if (token.equals("(")) {
                    depth++;
                } else if (token.equals(")")) {
                    depth--;
                } else if (depth == 0 && token.equals(",")) {
                    return Object[].class.getCanonicalName();
                } else if (depth == 0 && AFTER_SELECT.contains(token.toLowerCase(Locale.ROOT))) {
                    break;
                }
            }
        }
        return Object.class.getName();
    }
}
