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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.EntityNotFoundException;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceException;

import org.eclipse.persistence.annotations.CacheKeyType;
import org.eclipse.persistence.config.HintValues;
import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.CMPPolicy;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.helper.BasicTypeHelperImpl;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.localization.ExceptionLocalization;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ReadAllQuery;

/**
 * INTERNAL:
 * Resolve {@code findMultiple} and {@code getMultiple} from the persistence
 * context and the shared cache, then select only the distinct misses.
 */
final class MultipleIdFind {

    @FunctionalInterface
    interface QueryExecutor {
        Object execute(DatabaseQuery query);
    }

    /** A persistence-context deletion. It is not a database miss. */
    private static final Object DELETED = new Object();

    private MultipleIdFind() {
    }

    static <T> List<T> load(AbstractSession session, Class<T> type, ClassDescriptor descriptor, List<?> ids,
            LockModeType lockMode, Map<String, Object> properties, boolean requirePresent, boolean checkCache,
            QueryExecutor executor) {
        if (ids == null) {
            throw new IllegalArgumentException("Identifiers must not be null");
        }
        List<Object> keys = new ArrayList<>(ids.size());
        for (Object id : ids) {
            keys.add(primaryKey(descriptor, session, id));
        }
        Map<Object, Object> loaded = new LinkedHashMap<>();
        boolean readDatabase = !checkCache || mustReadDatabase(lockMode, properties);
        if (!readDatabase) {
            for (Object key : keys) {
                if (loaded.containsKey(key)) {
                    continue;
                }
                Object cached = cacheHit(session, descriptor, type, key);
                if (cached == DELETED) {
                    loaded.put(key, DELETED);
                } else if (cached != null) {
                    applyGraph(session, properties, cached);
                    loaded.put(key, cached);
                }
            }
        }
        List<Object> misses = new ArrayList<>();
        for (Object key : keys) {
            if (!loaded.containsKey(key) && !misses.contains(key)) {
                misses.add(key);
            }
        }
        if (!misses.isEmpty()) {
            loaded.putAll(selectMisses(session, descriptor, misses, lockMode, properties, executor));
        }
        List<T> results = new ArrayList<>(keys.size());
        for (Object key : keys) {
            Object value = loaded.get(key);
            if (value == null || value == DELETED) {
                if (requirePresent) {
                    throw new EntityNotFoundException("No entity exists for the requested identifier");
                }
                results.add(null);
            } else {
                results.add(type.cast(value));
            }
        }
        return results;
    }

    private static Object primaryKey(ClassDescriptor descriptor, AbstractSession session, Object id) {
        if (id == null) {
            throw new IllegalArgumentException(ExceptionLocalization.buildMessage("null_pk"));
        }
        if (id instanceof List<?> list) {
            if (descriptor.getCacheKeyType() == CacheKeyType.ID_VALUE) {
                return list.isEmpty() ? null : list.get(0);
            }
            return new CacheId(list.toArray());
        }
        if (id instanceof CacheId) {
            return id;
        }
        CMPPolicy policy = descriptor.getCMPPolicy();
        Class<?> pkClass = policy.getPKClass();
        if (pkClass != null && pkClass != id.getClass() && !BasicTypeHelperImpl.getInstance().isStrictlyAssignableFrom(pkClass, id.getClass())) {
            throw new IllegalArgumentException(ExceptionLocalization.buildMessage("invalid_pk_class", new Object[] {pkClass, id.getClass()}));
        }
        return policy.createPrimaryKeyFromId(id, session);
    }

    private static boolean mustReadDatabase(LockModeType lockMode, Map<String, Object> properties) {
        if (lockMode != null && lockMode != LockModeType.NONE
                && lockMode != LockModeType.OPTIMISTIC
                && lockMode != LockModeType.OPTIMISTIC_FORCE_INCREMENT) {
            return true;
        }
        if (properties == null) {
            return false;
        }
        if (isBypass(properties.get(QueryHints.CACHE_RETRIEVE_MODE))
                || isBypass(properties.get("jakarta.persistence.cache.retrieveMode"))) {
            return true;
        }
        if (isTrue(properties.get(QueryHints.REFRESH))) {
            return true;
        }
        Object store = properties.get(QueryHints.CACHE_STORE_MODE);
        return store == CacheStoreMode.REFRESH || "REFRESH".equals(String.valueOf(store));
    }

    private static boolean isBypass(Object mode) {
        return mode == CacheRetrieveMode.BYPASS || "BYPASS".equals(String.valueOf(mode));
    }

    private static boolean isTrue(Object value) {
        return Boolean.TRUE.equals(value) || HintValues.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value));
    }

    /**
     * Persistence-context and shared-cache lookup. This does not prepare a query,
     * so a hit does not reach the database.
     */
    private static Object cacheHit(AbstractSession session, ClassDescriptor descriptor, Class<?> type, Object key) {
        // A unit of work accessor clones a parent-cache hit into this persistence context.
        Object cached = session.getIdentityMapAccessorInstance().getFromIdentityMap(key, null, type, false, descriptor);
        if (cached != null && session instanceof UnitOfWorkImpl unitOfWork && unitOfWork.isObjectDeleted(cached)) {
            return DELETED;
        }
        return cached;
    }

    /** A cache hit stays the managed instance. The graph loads only attributes that are not already present. */
    private static void applyGraph(AbstractSession session, Map<String, Object> properties, Object cached) {
        if (properties == null) {
            return;
        }
        Object graph = properties.get(QueryHints.JPA_LOAD_GRAPH);
        if (graph instanceof EntityGraphImpl<?> entityGraph) {
            session.load(cached, entityGraph.getAttributeGroup());
        }
    }

    private static Map<Object, Object> selectMisses(AbstractSession session, ClassDescriptor descriptor,
            List<Object> misses, LockModeType lockMode, Map<String, Object> properties, QueryExecutor executor) {
        List<Object> parameters = new ArrayList<>(misses.size());
        boolean cacheId = descriptor.getCachePolicy().getCacheKeyType() == CacheKeyType.CACHE_ID;
        for (Object key : misses) {
            if (cacheId && key instanceof CacheId id) {
                parameters.add(Arrays.asList(id.getPrimaryKey()));
            } else {
                parameters.add(key);
            }
        }
        Map<Object, Object> found = new LinkedHashMap<>();
        int limit = session.getPlatform().getINClauseLimit();
        int from = 0;
        while (from < parameters.size()) {
            int to = limit > 0 ? Math.min(from + limit, parameters.size()) : parameters.size();
            ReadAllQuery query = new ReadAllQuery(descriptor.getJavaClass());
            query.setIsExecutionClone(true);
            query.setSession(session);
            List<Object> chunk = new ArrayList<>(parameters.subList(from, to));
            if (descriptor.getPrimaryKeyFields().size() > 1) {
                // Derby rejects a row-value IN list. One OR of field comparisons stays a single statement.
                query.setSelectionCriteria(compositeRows(descriptor, chunk));
            } else {
                query.addArgument(ForeignReferenceMapping.QUERY_BATCH_PARAMETER);
                query.setSelectionCriteria(descriptor.buildBatchCriteriaByPK(query.getExpressionBuilder(), query));
                query.addArgumentValue(chunk);
            }
            if (properties != null && !properties.isEmpty()) {
                QueryHintsHandler.apply(properties, query, session.getLoader(), session);
            }
            // Joined subclasses are one statement. The default reads each concrete table on its own.
            query.setShouldOuterJoinSubclasses(true);
            if (lockMode != null && lockMode != LockModeType.NONE && query.setLockModeType(lockMode.name(), session)) {
                throw new PersistenceException(ExceptionLocalization.buildMessage(
                        "ejb30-wrong-lock_called_without_version_locking-index", null));
            }
            Object raw = executor.execute(query);
            if (raw instanceof Collection<?> rows) {
                for (Object row : rows) {
                    if (row == null) {
                        continue;
                    }
                    Object key = descriptor.getObjectBuilder().extractPrimaryKeyFromObject(row, session);
                    found.put(key, row);
                }
            }
            if (limit <= 0) {
                break;
            }
            from = to;
        }
        Map<Object, Object> byRequestedKey = new LinkedHashMap<>();
        for (Object key : misses) {
            if (found.containsKey(key)) {
                byRequestedKey.put(key, found.get(key));
            }
        }
        return byRequestedKey;
    }

    private static Expression compositeRows(ClassDescriptor descriptor, List<Object> rows) {
        ExpressionBuilder builder = new ExpressionBuilder();
        List<DatabaseField> fields = descriptor.getPrimaryKeyFields();
        Expression combined = null;
        for (Object row : rows) {
            Object[] parts = keyParts(row);
            Expression match = null;
            int count = Math.min(fields.size(), parts.length);
            for (int index = 0; index < count; index++) {
                Expression equal = builder.getField(fields.get(index)).equal(parts[index]);
                match = match == null ? equal : match.and(equal);
            }
            if (match != null) {
                combined = combined == null ? match : combined.or(match);
            }
        }
        return combined;
    }

    private static Object[] keyParts(Object row) {
        if (row instanceof CacheId id) {
            return id.getPrimaryKey();
        }
        if (row instanceof List<?> list) {
            return list.toArray();
        }
        return new Object[] {row};
    }

    static boolean isPessimistic(LockModeType lockMode) {
        return lockMode != null && (lockMode == LockModeType.PESSIMISTIC_READ
                || lockMode == LockModeType.PESSIMISTIC_WRITE
                || lockMode == LockModeType.PESSIMISTIC_FORCE_INCREMENT);
    }
}
