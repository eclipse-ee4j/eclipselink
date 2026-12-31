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

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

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
import org.eclipse.persistence.descriptors.FetchGroupManager;
import org.eclipse.persistence.expressions.Expression;
import org.eclipse.persistence.expressions.ExpressionBuilder;
import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.internal.helper.BasicTypeHelperImpl;
import org.eclipse.persistence.internal.helper.DatabaseField;
import org.eclipse.persistence.internal.identitymaps.CacheId;
import org.eclipse.persistence.internal.identitymaps.CacheKey;
import org.eclipse.persistence.internal.identitymaps.IdentityMap;
import org.eclipse.persistence.internal.localization.ExceptionLocalization;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.UnitOfWorkImpl;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.mappings.ForeignReferenceMapping;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.FetchGroupTracker;
import org.eclipse.persistence.queries.ReadAllQuery;
import org.eclipse.persistence.queries.ReadObjectQuery;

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

    /**
     * Nested OR of composite predicates is left-deep. Platforms without an IN
     * limit still need a bound so H2 and Derby do not overflow the parser stack.
     */
    private static final int COMPOSITE_OR_LIMIT = 100;

    private MultipleIdFind() {
    }

    /**
     * True when a primary-key IN list would not match a single-id find: a lock,
     * extra selection, redirector, partitioning, a per-read limit, or an active
     * unit-of-work transaction.
     */
    static boolean useExistingRead(LockModeType lockMode, ClassDescriptor descriptor) {
        return useExistingRead(lockMode, descriptor, null, null);
    }

    static boolean useExistingRead(LockModeType lockMode, ClassDescriptor descriptor, Map<String, Object> properties,
            AbstractSession session) {
        if (lockMode != null && lockMode != LockModeType.NONE) {
            return true;
        }
        if (session instanceof UnitOfWorkImpl unitOfWork) {
            AbstractSession parent = unitOfWork.getParent();
            if (unitOfWork.wasTransactionBegunPrematurely()
                    || (parent != null && parent.isInTransaction())) {
                return true;
            }
        }
        if (properties != null && (properties.containsKey(QueryHints.PARTITIONING)
                || properties.containsKey(QueryHints.QUERY_REDIRECTOR)
                || properties.containsKey(QueryHints.JDBC_MAX_ROWS)
                || properties.containsKey(QueryHints.JDBC_FIRST_RESULT))) {
            return true;
        }
        // An IN list has no scalar id for a session partition to route on.
        if (session != null) {
            AbstractSession member = executingSession(session, descriptor);
            if (hasPartitioning(session) || (member != session && hasPartitioning(member))) {
                return true;
            }
        }
        if (descriptor.getPartitioningPolicy() != null) {
            return true;
        }
        if (descriptor.getDefaultReadAllQueryRedirector() != null) {
            return true;
        }
        ReadAllQuery readAll = descriptor.getQueryManager().getReadAllQuery();
        if (readAll != null && readAll.getRedirectorForQuery() != null) {
            return true;
        }
        ReadObjectQuery query = descriptor.getQueryManager().getReadObjectQuery();
        if (query == null) {
            return false;
        }
        if (query.getQueryTimeout() > 0 && (query.getQueryTimeout() != descriptor.getQueryManager().getQueryTimeout()
                || query.getQueryTimeoutUnit() != descriptor.getQueryManager().getQueryTimeoutUnit())) {
            return true;
        }
        if (query.isUserDefinedSQLCall() || query.getRedirectorForQuery() != null
                || query.getPartitioningPolicy() != null) {
            return true;
        }
        Expression criteria = query.getSelectionCriteria();
        Expression primaryKey = descriptor.getObjectBuilder().getPrimaryKeyExpression();
        return criteria != null && criteria != primaryKey;
    }

    private static boolean hasPartitioning(AbstractSession session) {
        for (AbstractSession current = session; current != null; current = current.getParent()) {
            if (current.getPartitioningPolicy() != null) {
                return true;
            }
        }
        return false;
    }

    static void validateIdentifiers(ClassDescriptor descriptor, AbstractSession session, List<?> ids) {
        if (ids == null) {
            throw new IllegalArgumentException("Identifiers must not be null");
        }
        for (Object id : ids) {
            primaryKey(descriptor, session, id);
        }
    }

    static <T> List<T> load(AbstractSession session, Class<T> type, ClassDescriptor descriptor, List<?> ids,
            LockModeType lockMode, Map<String, Object> properties, boolean requirePresent, boolean checkCache,
            boolean invalidateRefreshMissOnSharedCache, QueryExecutor executor) {
        if (ids == null) {
            throw new IllegalArgumentException("Identifiers must not be null");
        }
        List<Object> keys = new ArrayList<>(ids.size());
        for (Object id : ids) {
            keys.add(primaryKey(descriptor, session, id));
        }
        Map<Object, Object> loaded = new LinkedHashMap<>();
        boolean readDatabase = mustReadDatabase(lockMode, properties);
        if (!readDatabase && (checkCache || session.isUnitOfWork())) {
            for (Object key : keys) {
                if (loaded.containsKey(key)) {
                    continue;
                }
                Object cached = cacheHit(session, descriptor, type, key, properties);
                if (cached == DELETED) {
                    loaded.put(key, DELETED);
                } else if (checkCache && cached != null) {
                    applyGraph(session, properties, cached);
                    loaded.put(key, cached);
                }
            }
        }
        Set<Object> misses = new LinkedHashSet<>();
        for (Object key : keys) {
            if (!loaded.containsKey(key)) {
                misses.add(key);
            }
        }
        if (!misses.isEmpty()) {
            loaded.putAll(selectMisses(session, descriptor, new ArrayList<>(misses), lockMode, properties,
                    invalidateRefreshMissOnSharedCache, executor));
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
        if (id instanceof CacheId cacheId) {
            Object[] parts = cacheId.getPrimaryKey();
            if (parts == null || parts.length != descriptor.getPrimaryKeyFields().size()) {
                throw invalidIdentifier(descriptor, id);
            }
            return cacheId;
        }
        CMPPolicy policy = descriptor.getCMPPolicy();
        Class<?> pkClass = policy.getPKClass();
        if (pkClass != null && pkClass != id.getClass()
                && !BasicTypeHelperImpl.getInstance().isStrictlyAssignableFrom(pkClass, id.getClass())) {
            throw invalidIdentifier(descriptor, id);
        }
        Object key = policy.createPrimaryKeyFromId(id, session);
        if (key == null) {
            throw new IllegalArgumentException(ExceptionLocalization.buildMessage("null_pk"));
        }
        if (key instanceof CacheId cacheId) {
            Object[] parts = cacheId.getPrimaryKey();
            if (parts == null || parts.length != descriptor.getPrimaryKeyFields().size()) {
                throw invalidIdentifier(descriptor, id);
            }
            for (Object part : parts) {
                if (part == null) {
                    throw new IllegalArgumentException(ExceptionLocalization.buildMessage("null_pk"));
                }
            }
        }
        return key;
    }

    private static IllegalArgumentException invalidIdentifier(ClassDescriptor descriptor, Object id) {
        Class<?> pkClass = descriptor.getCMPPolicy() == null ? null : descriptor.getCMPPolicy().getPKClass();
        return new IllegalArgumentException(ExceptionLocalization.buildMessage("invalid_pk_class",
                new Object[] {pkClass != null ? pkClass : Object.class, id.getClass()}));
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
    private static Object cacheHit(AbstractSession session, ClassDescriptor descriptor, Class<?> type, Object key,
            Map<String, Object> properties) {
        Object cached = session.isUnitOfWork()
                ? session.getIdentityMapAccessorInstance().getFromLocalIdentityMap(key, type, false, descriptor)
                : session.getIdentityMapAccessorInstance().getFromIdentityMap(key, null, type, false, descriptor);
        if (cached != null && session instanceof UnitOfWorkImpl unitOfWork && unitOfWork.isObjectDeleted(cached)) {
            return DELETED;
        }
        if (cached instanceof FetchGroupTracker && descriptor.hasFetchGroupManager()) {
            FetchGroupManager manager = descriptor.getFetchGroupManager();
            if (manager.isPartialObject(cached)) {
                FetchGroup requested = requestedFetchGroup(descriptor, properties);
                if (requested == null || !manager.isObjectValidForFetchGroup(cached, requested)) {
                    return null;
                }
            }
        }
        return cached;
    }

    /**
     * A full object in the persistence context, or in the parent cache when the
     * local map does not have it. Callers materialize that hit with {@code find}
     * so the shared instance is not returned.
     */
    static boolean isFullCacheHit(AbstractSession session, ClassDescriptor descriptor, Class<?> type, Object id,
            LockModeType lockMode, Map<String, Object> properties) {
        if (mustReadDatabase(lockMode, properties)) {
            return false;
        }
        Object key = primaryKey(descriptor, session, id);
        Object cached = cacheHit(session, descriptor, type, key, properties);
        if (cached == DELETED) {
            return false;
        }
        if (cached != null) {
            return true;
        }
        if (!session.isUnitOfWork()) {
            return false;
        }
        AbstractSession parent = session.getParent();
        if (parent == null) {
            return false;
        }
        Object shared = cacheHit(parent, descriptor, type, key, properties);
        return shared != null && shared != DELETED;
    }

    private static FetchGroup requestedFetchGroup(ClassDescriptor descriptor, Map<String, Object> properties) {
        FetchGroupManager manager = descriptor.getFetchGroupManager();
        if (properties != null) {
            Object named = properties.get(QueryHints.FETCH_GROUP_NAME);
            if (named instanceof String name) {
                FetchGroup group = manager.getFetchGroup(name);
                if (group != null) {
                    return group;
                }
            }
            Object group = properties.get(QueryHints.FETCH_GROUP);
            if (group instanceof FetchGroup fetchGroup) {
                return fetchGroup;
            }
        }
        return manager.getDefaultFetchGroup();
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
            List<Object> misses, LockModeType lockMode, Map<String, Object> properties,
            boolean invalidateRefreshMissOnSharedCache, QueryExecutor executor) {
        List<Object> parameters = new ArrayList<>(misses.size());
        boolean cacheId = descriptor.getCachePolicy().getCacheKeyType() == CacheKeyType.CACHE_ID;
        for (Object key : misses) {
            if (cacheId && key instanceof CacheId id) {
                parameters.add(Arrays.asList(id.getPrimaryKey()));
            } else {
                parameters.add(key);
            }
        }
        AbstractSession executing = executingSession(session, descriptor);
        int additionalBinds = additionalBinds(executing, descriptor, lockMode, properties);
        Map<Object, Object> found = new LinkedHashMap<>();
        int limit = batchChunk(executing, descriptor, additionalBinds);
        int from = 0;
        while (from < parameters.size()) {
            int to = limit > 0 ? Math.min(from + limit, parameters.size()) : parameters.size();
            List<Object> chunk = new ArrayList<>(parameters.subList(from, to));
            ReadAllQuery query = chunkQuery(session, descriptor, chunk, lockMode, properties);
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
        Set<Object> usedFoundKeys = new HashSet<>();
        for (Object key : misses) {
            Object matched = foundKey(found, key);
            if (matched != null) {
                byRequestedKey.put(key, found.get(matched));
                usedFoundKeys.add(matched);
            }
        }
        boolean unmatchedDatabaseEquality = found.size() > usedFoundKeys.size();
        Set<Object> claimed = new HashSet<>(byRequestedKey.keySet());
        Collator candidates = null;
        for (Object key : misses) {
            if (byRequestedKey.containsKey(key)) {
                continue;
            }
            if (candidates == null && !unmatchedDatabaseEquality && !claimed.isEmpty()
                    && (key instanceof CacheId || key instanceof String || key instanceof Character)) {
                candidates = Collator.getInstance(Locale.ROOT);
                candidates.setStrength(Collator.PRIMARY);
            }
            // The comparison only selects a database read. It does not assign another key's row.
            Object value = unmatchedDatabaseEquality || possibleAlias(key, claimed, candidates)
                    ? readOne(session, descriptor, key, lockMode, properties, executor)
                    : null;
            if (value != null) {
                byRequestedKey.put(key, value);
            } else if (isRefresh(properties)) {
                invalidateRefreshMiss(session, descriptor, key, invalidateRefreshMissOnSharedCache);
            }
        }
        return byRequestedKey;
    }

    /** The member that runs the SQL. A broker platform does not cap that statement. */
    private static AbstractSession executingSession(AbstractSession session, ClassDescriptor descriptor) {
        AbstractSession current = session;
        for (int depth = 0; depth < 3 && current != null && !current.isBroker(); depth++) {
            AbstractSession parent = current.getParent();
            if (parent == null) {
                break;
            }
            current = parent;
        }
        if (current != null && current.isBroker()) {
            AbstractSession member = ((SessionBroker) current).getSessionForClass(descriptor.getJavaClass());
            if (member != null) {
                return member;
            }
        }
        return session;
    }

    /** One prepared id shows the predicates that are not primary-key values. */
    private static int additionalBinds(AbstractSession executing, ClassDescriptor descriptor, LockModeType lockMode,
            Map<String, Object> properties) {
        if (executing.getPlatform().getMaxParameterCount() <= 0) {
            return 0;
        }
        ReadAllQuery probe = chunkQuery(executing, descriptor, sampleChunk(descriptor), lockMode, properties);
        probe.checkPrepare(executing, null);
        int markers = statementMarkers(probe.getCall());
        return Math.max(0, markers - descriptor.getPrimaryKeyFields().size());
    }

    private static List<Object> sampleChunk(ClassDescriptor descriptor) {
        int fields = Math.max(1, descriptor.getPrimaryKeyFields().size());
        if (fields > 1) {
            List<Object> parts = new ArrayList<>(fields);
            for (int index = 0; index < fields; index++) {
                parts.add(0);
            }
            return new ArrayList<>(List.of(parts));
        }
        return new ArrayList<>(List.of(0));
    }

    private static ReadAllQuery chunkQuery(AbstractSession session, ClassDescriptor descriptor, List<Object> chunk,
            LockModeType lockMode, Map<String, Object> properties) {
        ReadAllQuery query = new ReadAllQuery(descriptor.getJavaClass());
        query.setIsExecutionClone(true);
        query.setSession(session);
        query.setQueryTimeoutUnit(OptionUtils.defaultQueryTimeoutUnit(session, descriptor.getJavaClass()));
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
        // Joined subclasses stay one statement.
        query.setShouldOuterJoinSubclasses(true);
        if (lockMode != null && lockMode != LockModeType.NONE && query.setLockModeType(lockMode.name(), session)) {
            throw new PersistenceException(ExceptionLocalization.buildMessage(
                    "ejb30-wrong-lock_called_without_version_locking-index", null));
        }
        return query;
    }

    private static int statementMarkers(DatabaseCall call) {
        if (call == null) {
            return 0;
        }
        String sql = call.getSQLString();
        int questions = 0;
        if (sql != null) {
            for (int index = 0; index < sql.length(); index++) {
                if (sql.charAt(index) == '?') {
                    questions++;
                }
            }
        }
        if (questions > 0) {
            return questions;
        }
        List<?> parameters = call.getParameters();
        return parameters == null ? 0 : parameters.size();
    }

    /** Candidates for a second read. Database equality still decides the row. */
    private static boolean possibleAlias(Object key, Set<Object> claimed, Collator candidates) {
        if (candidates == null) {
            return false;
        }
        for (Object candidate : claimed) {
            if (couldMatch(key, candidate, candidates)) {
                return true;
            }
        }
        return false;
    }

    private static boolean couldMatch(Object key, Object candidate, Collator candidates) {
        if (key instanceof CacheId id && candidate instanceof CacheId other) {
            Object[] left = id.getPrimaryKey();
            Object[] right = other.getPrimaryKey();
            if (left.length != right.length) {
                return false;
            }
            for (int index = 0; index < left.length; index++) {
                if (!couldMatch(left[index], right[index], candidates)) {
                    return false;
                }
            }
            return true;
        }
        if ((key instanceof String || key instanceof Character)
                && (candidate instanceof String || candidate instanceof Character)) {
            String left = key.toString().stripTrailing();
            String right = candidate.toString().stripTrailing();
            return left.equalsIgnoreCase(right) || candidates.compare(left, right) == 0;
        }
        return sameDatabaseKey(key, candidate);
    }

    private static Object readOne(AbstractSession session, ClassDescriptor descriptor, Object key,
            LockModeType lockMode, Map<String, Object> properties, QueryExecutor executor) {
        ReadObjectQuery query = new ReadObjectQuery(descriptor.getJavaClass());
        query.setIsExecutionClone(true);
        query.setSession(session);
        query.setSelectionId(key);
        query.setQueryTimeoutUnit(OptionUtils.defaultQueryTimeoutUnit(session, descriptor.getJavaClass()));
        if (properties != null && !properties.isEmpty()) {
            QueryHintsHandler.apply(properties, query, session.getLoader(), session);
        }
        if (lockMode != null && lockMode != LockModeType.NONE && query.setLockModeType(lockMode.name(), session)) {
            throw new PersistenceException(ExceptionLocalization.buildMessage(
                    "ejb30-wrong-lock_called_without_version_locking-index", null));
        }
        Object raw = executor.execute(query);
        if (raw instanceof Collection<?> rows) {
            for (Object row : rows) {
                if (row != null) {
                    return row;
                }
            }
            return null;
        }
        return raw;
    }

    private static int batchChunk(AbstractSession session, ClassDescriptor descriptor, int additionalBinds) {
        int inLimit = session.getPlatform().getINClauseLimit();
        int fields = Math.max(1, descriptor.getPrimaryKeyFields().size());
        int usable = session.getPlatform().maximumStatementParameters(additionalBinds);
        int byBinds = usable > 0 ? Math.max(1, usable / fields) : 0;
        if (fields > 1) {
            int composite = inLimit > 0 && inLimit < COMPOSITE_OR_LIMIT ? inLimit : COMPOSITE_OR_LIMIT;
            return byBinds > 0 ? Math.min(composite, byBinds) : composite;
        }
        if (inLimit > 0 && byBinds > 0) {
            return Math.min(inLimit, byBinds);
        }
        return inLimit > 0 ? inLimit : byBinds;
    }

    private static Object foundKey(Map<Object, Object> found, Object key) {
        if (found.containsKey(key)) {
            return key;
        }
        for (Object candidate : found.keySet()) {
            if (sameDatabaseKey(key, candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** Database numeric types compare by value. BigDecimal.equals also compares scale. */
    private static boolean sameDatabaseKey(Object left, Object right) {
        if (left == right || Objects.equals(left, right)) {
            return true;
        }
        if (left instanceof CacheId leftId && right instanceof CacheId rightId) {
            return leftId.compareTo(rightId) == 0;
        }
        if (left instanceof Comparable<?> && right != null && left.getClass() == right.getClass()) {
            @SuppressWarnings("unchecked")
            int compared = ((Comparable<Object>) left).compareTo(right);
            return compared == 0;
        }
        return false;
    }

    private static void invalidateRefreshMiss(AbstractSession session, ClassDescriptor descriptor, Object key,
            boolean onSharedCache) {
        if (!session.isUnitOfWork() && !onSharedCache) {
            // Agent refresh is applied only after this transaction completes.
            return;
        }
        AbstractSession parent = session.getParentIdentityMapSession(descriptor, true, true);
        org.eclipse.persistence.internal.sessions.IdentityMapAccessor accessor = parent.getIdentityMapAccessorInstance();
        Class<?> type = descriptor.getJavaClass();
        accessor.invalidateObject(key, type);
        IdentityMap map = accessor.getIdentityMap(descriptor, true);
        if (map == null) {
            return;
        }
        Enumeration<CacheKey> keys = map.cloneKeys();
        while (keys.hasMoreElements()) {
            CacheKey cacheKey = keys.nextElement();
            if (cacheKey != null && sameDatabaseKey(key, cacheKey.getKey())) {
                accessor.invalidateObject(cacheKey.getKey(), type);
            }
        }
    }

    private static boolean isRefresh(Map<String, Object> properties) {
        if (properties == null) {
            return false;
        }
        if (isTrue(properties.get(QueryHints.REFRESH))) {
            return true;
        }
        Object store = properties.get(QueryHints.CACHE_STORE_MODE);
        return store == CacheStoreMode.REFRESH || "REFRESH".equals(String.valueOf(store));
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

}
