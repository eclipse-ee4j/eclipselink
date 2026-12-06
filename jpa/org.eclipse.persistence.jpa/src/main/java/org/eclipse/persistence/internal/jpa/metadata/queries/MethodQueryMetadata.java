/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.internal.jpa.metadata.queries;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.persistence.asm.Opcodes;
import org.eclipse.persistence.asm.Type;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.internal.helper.ConversionManager;
import org.eclipse.persistence.internal.jpa.metadata.accessors.MetadataAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.ClassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotation;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataMethod;
import org.eclipse.persistence.jpa.jpql.parser.DefaultEclipseLinkJPQLGrammar;
import org.eclipse.persistence.jpa.jpql.parser.DeleteStatement;
import org.eclipse.persistence.jpa.jpql.parser.Expression;
import org.eclipse.persistence.jpa.jpql.parser.JPQLExpression;
import org.eclipse.persistence.jpa.jpql.parser.JPQLStatementBNF;
import org.eclipse.persistence.jpa.jpql.parser.SelectStatement;
import org.eclipse.persistence.jpa.jpql.parser.UpdateStatement;

import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.DATA_QUERY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.DATA_REPOSITORY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_COLUMN_RESULT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_COLUMN_RESULTS;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_CONSTRUCTOR_RESULT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_CONSTRUCTOR_RESULTS;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_ENTITY_RESULT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_ENTITY_RESULTS;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_JAKARTA_QUERY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_JAKARTA_STATEMENT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_NATIVE_QUERY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_NATIVE_STATEMENT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_QUERY_OPTIONS;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_STATEMENT_OPTIONS;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.METHOD_QUERY_DECLARATIONS;

/**
 * INTERNAL: Adapts method declarations to JPQL and native named-query metadata.
 * No method is invoked and no declaring class is initialized during discovery.
 */
public final class MethodQueryMetadata {
    private static final Set<String> DATA_RESULT_CONTAINERS = Set.of(
            "java.util.Optional", "jakarta.data.page.Page", "jakarta.data.page.CursoredPage");

    private MethodQueryMetadata() {
    }

    private static void addHint(List<MetadataAnnotation> hints, String name, Object value) {
        if (hints.stream().noneMatch(hint -> name.equals(hint.getAttributeString("name")))) {
            MetadataAnnotation hint = new MetadataAnnotation();
            hint.addAttribute("name", name);
            hint.addAttribute("value", value.toString());
            hints.add(hint);
        }
    }

    /** Adapt a declaration using the same named metadata as type-level annotations. */
    static NamedQueryMetadata create(MetadataMethod method, MetadataAccessor accessor) {
        MetadataAnnotation declaration = null;
        for (MetadataAnnotation annotation : method.getAnnotations().values()) {
            if (METHOD_QUERY_DECLARATIONS.contains(annotation.getName())) {
                if (declaration != null) {
                    throw new IllegalArgumentException("Conflicting query or statement declarations on " + getQueryName(method));
                }
                declaration = annotation;
            }
        }
        if (declaration == null) {
            return null;
        }

        String text = declaration.getAttributeString("value");
        String kind = declaration.getName();
        if (DATA_QUERY.equals(kind)) {
            kind = dataQueryKind(text);
            if (kind == null) {
                return null;
            }
        }
        boolean nativeSql = JPA_NATIVE_QUERY.equals(kind) || JPA_NATIVE_STATEMENT.equals(kind);
        boolean statement = JPA_JAKARTA_STATEMENT.equals(kind) || JPA_NATIVE_STATEMENT.equals(kind);
        String name = getQueryName(method);
        String incompatibleOptions = statement ? JPA_QUERY_OPTIONS : JPA_STATEMENT_OPTIONS;
        if (method.isAnnotationPresent(incompatibleOptions)) {
            throw new IllegalArgumentException(incompatibleOptions + " does not apply to " + declaration.getName() + " on " + name);
        }

        MetadataAnnotation query = new MetadataAnnotation();
        query.setName(declaration.getName());
        query.addAttribute("name", name);
        query.addAttribute("query", text);
        if (JPA_NATIVE_QUERY.equals(kind)) {
            addNativeResults(query, method);
        } else if (!statement) {
            // A method may return a primitive. Its TypedQuery result class is the boxed type.
            String resultType = getResultType(method);
            Class<?> primitive = ConversionManager.getPrimitiveClass(resultType);
            query.addAttribute("resultClass", primitive == null ? resultType : ConversionManager.getObjectClass(primitive).getName());
        }
        MetadataAnnotation options = method.getAnnotation(statement ? JPA_STATEMENT_OPTIONS : JPA_QUERY_OPTIONS);
        if (options != null) {
            addOptions(query, options, statement, nativeSql);
        }
        return nativeSql ? new NamedNativeQueryMetadata(query, accessor) : new NamedQueryMetadata(query, accessor);
    }

    /** Jakarta Data fragments which require a repository's entity type are not standalone named queries. */
    private static String dataQueryKind(String text) {
        Expression expression = new JPQLExpression(text, DefaultEclipseLinkJPQLGrammar.instance(),
                JPQLStatementBNF.ID, true, true).getQueryStatement();
        if (expression instanceof SelectStatement select && select.hasFromClause()) {
            return JPA_JAKARTA_QUERY;
        }
        if (expression instanceof UpdateStatement update && update.getUpdateClause().hasRangeVariableDeclaration()
                && update.getUpdateClause().hasSet()) {
            return JPA_JAKARTA_STATEMENT;
        }
        if (expression instanceof DeleteStatement delete && delete.getDeleteClause().hasFrom()
                && delete.getDeleteClause().hasRangeVariableDeclaration()) {
            return JPA_JAKARTA_STATEMENT;
        }
        return null;
    }

    private static void addNativeResults(MetadataAnnotation query, MetadataMethod method) {
        Object[] entities = getResults(method, JPA_ENTITY_RESULT, JPA_ENTITY_RESULTS);
        Object[] constructors = getResults(method, JPA_CONSTRUCTOR_RESULT, JPA_CONSTRUCTOR_RESULTS);
        Object[] columns = getResults(method, JPA_COLUMN_RESULT, JPA_COLUMN_RESULTS);
        query.addAttribute("entities", entities);
        query.addAttribute("classes", constructors);
        query.addAttribute("columns", columns);
        if (entities.length == 0 && constructors.length == 0 && columns.length == 0) {
            query.addAttribute("resultClass", getResultType(method));
        }
    }

    private static void addOptions(MetadataAnnotation query, MetadataAnnotation options, boolean statement, boolean nativeSql) {
        List<MetadataAnnotation> hints = new ArrayList<>();
        for (Object hint : options.getAttributeArray("hints")) {
            hints.add((MetadataAnnotation) hint);
        }
        if (!statement) {
            addHint(hints, QueryHints.CACHE_STORE_MODE, options.getAttributeString("cacheStoreMode", "USE"));
            addHint(hints, QueryHints.CACHE_RETRIEVE_MODE, options.getAttributeString("cacheRetrieveMode", "USE"));
            if (!nativeSql) {
                query.addAttribute("entityGraph", options.getAttributeString("entityGraph"));
                query.addAttribute("lockMode", options.getAttributeString("lockMode"));
                query.addAttribute("lockScope", options.getAttributeString("lockScope"));
            }
        }
        Integer timeout = options.getAttributeInteger("timeout");
        if (timeout != null && timeout != -1) {
            addHint(hints, QueryHints.QUERY_TIMEOUT, timeout);
        }
        query.addAttribute("hints", hints.toArray());
        query.addAttribute("flush", options.getAttributeString("flush"));
    }

    /** INTERNAL: Render source names only at the public named-query boundary. */
    static String getQueryName(MetadataMethod method) {
        return method.getMetadataClass().getCanonicalName() + "#" + method.getName() + "("
                + method.getParameters().stream().map(name -> getTypeName(method, name))
                        .collect(Collectors.joining(",")) + ")";
    }

    private static Object[] getResults(MetadataMethod method, String single, String multiple) {
        List<Object> results = new ArrayList<>();
        MetadataAnnotation result = method.getAnnotation(single);
        if (result != null) {
            results.add(result);
        }
        MetadataAnnotation container = method.getAnnotation(multiple);
        if (container != null) {
            results.addAll(Arrays.asList(container.getAttributeArray("value")));
        }
        return results.toArray();
    }

    private static String getResultType(MetadataMethod method) {
        String type = method.getReturnType();
        // A repository may inherit a Jakarta Data query from an unannotated interface.
        boolean repositoryMethod = method.isAnnotationPresent(DATA_QUERY) || method.getMetadataClass().isAnnotationPresent(DATA_REPOSITORY);
        if (repositoryMethod && type.startsWith("[")) {
            return Type.getType(type.substring(1).replace('.', '/')).getClassName();
        }
        if ("java.util.List".equals(type) || "java.util.stream.Stream".equals(type)
                || (repositoryMethod && DATA_RESULT_CONTAINERS.contains(type))) {
            String signature = method.getGenericReturnSignature();
            int argument = signature == null ? -1 : signature.indexOf('<');
            if (argument >= 0) {
                StringBuilder erased = new StringBuilder();
                int depth = 0;
                boolean classType = false;
                for (int index = argument + 1; index < signature.length(); index++) {
                    char next = signature.charAt(index);
                    if (next == '<') {
                        depth++;
                    } else if (next == '>' && depth > 0) {
                        depth--;
                    } else if (depth == 0) {
                        if (!classType) {
                            if (next == '[') {
                                erased.append(next);
                                continue;
                            } else if (next == 'L') {
                                classType = true;
                            } else if (!erased.isEmpty() && "BCDFIJSZ".indexOf(next) >= 0) {
                                return Type.getType(erased.append(next).toString()).getClassName();
                            } else {
                                break; // Raw, wildcard and type-variable result classes are not inferred.
                            }
                        }
                        erased.append(next == '.' ? '$' : next);
                        if (next == ';') {
                            return Type.getType(erased.toString()).getClassName();
                        }
                    }
                }
            }
            throw new IllegalArgumentException("Cannot determine the result class of query method "
                    + getQueryName(method) + " from its return type");
        }
        return type;
    }

    private static String getTypeName(MetadataMethod method, String name) {
        String type = name.startsWith("[") ? Type.getType(name.replace('.', '/')).getClassName() : name;
        int array = type.indexOf('[');
        String component = array < 0 ? type : type.substring(0, array);
        String canonical = method.getMetadataFactory().getMetadataClass(component, true).getCanonicalName();
        return array < 0 ? canonical : canonical + type.substring(array);
    }

    /** INTERNAL: Collect declarations without changing the existing overload or query registries. */
    public static void process(MetadataClass type, MetadataAccessor accessor) {
        if (accessor instanceof ClassAccessor classAccessor && classAccessor.ignoreAnnotations()) {
            return;
        }
        for (MetadataMethod first : type.getMethods().values()) {
            for (MetadataMethod method = first; method != null; method = method.getNext()) {
                if ((method.getModifiers() & (Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC)) == 0) {
                    NamedQueryMetadata query = create(method, accessor);
                    if (query != null) {
                        accessor.getProject().addQuery(query);
                    }
                }
            }
        }
    }
}
