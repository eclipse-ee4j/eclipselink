/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023, 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

// Contributors:
//     12/14/2023: Tomas Kraus
//       - New Jakarta Persistence 3.2 Features
package org.eclipse.persistence.internal.jpa;

import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManager.CreationOption;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.LockModeType;
import jakarta.persistence.SynchronizationType;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.eclipse.persistence.config.QueryHints;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorQueryManager;
import org.eclipse.persistence.internal.localization.ExceptionLocalization;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.queries.DatabaseQuery;

import static org.eclipse.persistence.config.EntityManagerProperties.PERSISTENCE_CONTEXT_FLUSH_MODE;

/**
 * Common {@link jakarta.persistence.EntityManager} options processing tools.
 */
class OptionUtils {

    /**
     * Parsed {@link jakarta.persistence.EntityManager.CreationOption} array.
     */
    record CreationOptions(SynchronizationType synchronizationType, Map<String, Object> properties) {

    }

    /**
     * Parsed {@link jakarta.persistence.FindOption} array.
     */
    record Options (LockModeType lockModeType, Map<String, Object> properties) {
    }

    public static CreationOptions parseCreateOptions(EntityManager.CreationOption... options) {
        if (options == null) {
            return new CreationOptions(null, null);
        }

        SynchronizationType synchronizationType = null;
        Map<String, Object> properties = new HashMap<>();

        for (CreationOption option : options) {
            switch (option) {
                case SynchronizationType type ->
                    synchronizationType = type;
                case FlushModeType flushModeType ->
                    properties.put(PERSISTENCE_CONTEXT_FLUSH_MODE, flushModeType.name());
                case CacheRetrieveMode retrieveMode ->
                    setCacheRetrieveMode(properties, retrieveMode);
                case CacheStoreMode storeMode ->
                    setCacheStoreMode(properties, storeMode);
                default ->
                    throw new IllegalArgumentException(
                        ExceptionLocalization.buildMessage("unknown_creation_option",
                        new Object[] { option }));
            }
        }

        return new CreationOptions(synchronizationType, properties.isEmpty()? null : properties);
    }

    static abstract class OptionsBuilder {

        // Tune this value to be at least number of supported FindOption (the largest number) classes.
        static final int MAP_CAPACITY = 8;

        private final Map<String, Object> properties;
        private LockModeType lockModeType;

        OptionsBuilder(Map<String, Object> properties) {
            this.lockModeType = null;
            if (properties != null) {
                this.properties = new HashMap<>(properties.size() + MAP_CAPACITY);
                this.properties.putAll(properties);
            } else {
                this.properties = new HashMap<>(MAP_CAPACITY);
            }
        }

        void putProperty(String key, Object value) {
            properties.put(key, value);
        }

        Map<String, Object> getProperties() {
            return properties;
        }

        LockModeType getLockModeType() {
            return lockModeType;
        }

        void setLockModeType(LockModeType lockModeType) {
            this.lockModeType = lockModeType;
        }
    }

    /**
     * The time unit of a timeout that is given without one. As in the preparation of a query, the unit of
     * the entity has priority over the one of the session, which can come from a property or a customizer.
     */
    static TimeUnit defaultQueryTimeoutUnit(AbstractSession session, Class<?> type) {
        AbstractSession entitySession = session.getSessionForClass(type);
        ClassDescriptor descriptor = entitySession.getDescriptor(type);
        if (descriptor != null) {
            TimeUnit unit = descriptor.getQueryManager().getQueryTimeoutUnit();
            if (unit != DescriptorQueryManager.DefaultTimeoutUnit) {
                return unit;
            }
        }
        return entitySession.getQueryTimeoutUnitDefault();
    }

    /**
     * A query for a fixed primary key is not prepared, because the prepared read query of the entity answers it.
     * So set the default unit here, which a timeout hint without a unit needs. Keep a unit that the query has itself.
     */
    static void setDefaultQueryTimeoutUnit(DatabaseQuery query, AbstractSession session) {
        Map<String, Object> hints = QueryHintsHandler.get(query);
        if (query.isReadObjectQuery() && !query.isPrepared() && query.getReferenceClass() != null
                && query.getQueryTimeout() == DescriptorQueryManager.DefaultTimeout
                && query.getQueryTimeoutUnit() == DescriptorQueryManager.DefaultTimeoutUnit
                && (hints == null || !hints.containsKey(QueryHints.QUERY_TIMEOUT_UNIT))) {
            query.setQueryTimeoutUnit(defaultQueryTimeoutUnit(session, query.getReferenceClass()));
        }
    }

    @SuppressWarnings("unchecked")
    static void setCacheRetrieveMode(Map<?, Object> properties, CacheRetrieveMode cacheRetrieveMode) {
        ((Map<String, Object>)properties).put(QueryHints.CACHE_RETRIEVE_MODE, cacheRetrieveMode);
    }

    // Based on EntityManagerImpl#getQueryHints(Object,OperationType)
    static CacheRetrieveMode getCacheRetrieveMode(AbstractSession session, Map<?, Object> properties) {
        // QueryHints property
        Object propertyValue = properties == null ? null : properties.get(QueryHints.CACHE_RETRIEVE_MODE);
        if (propertyValue instanceof CacheRetrieveMode) {
            return (CacheRetrieveMode) propertyValue;
        }

        if (propertyValue != null) {
            session.log(SessionLog.WARNING,
                        SessionLog.QUERY,
                        "unknown_property_type",
                        propertyValue.getClass().getName(),
                        QueryHints.CACHE_RETRIEVE_MODE);
        }

        // Default value according to JPA spec.
        return CacheRetrieveMode.USE;
    }

    static CacheStoreMode getCacheStoreMode(AbstractSession session, Map<?, Object> properties) {
        // QueryHints property
        Object propertyValue = properties == null ? null : properties.get(QueryHints.CACHE_STORE_MODE);
        if (propertyValue instanceof CacheStoreMode) {
            return (CacheStoreMode) propertyValue;
        }

        if (propertyValue != null) {
            session.log(SessionLog.WARNING,
                        SessionLog.QUERY,
                        "unknown_property_type",
                        propertyValue.getClass().getName(),
                        QueryHints.CACHE_STORE_MODE);
        }

        // Default value according to JPA spec.
        return CacheStoreMode.USE;
    }

    @SuppressWarnings("unchecked")
    static void setCacheStoreMode(Map<?, Object> properties, CacheStoreMode cacheStoreMode) {
        ((Map<String, Object>)properties).put(QueryHints.CACHE_STORE_MODE, cacheStoreMode);
    }

    static Integer getTimeout(AbstractSession session, Map<?, Object> properties) {
        // QueryHints.QUERY_TIMEOUT_UNIT may contain TimeUnit
        TimeUnit timeUnit = TimeUnit.MILLISECONDS;
        Object propertyValue = properties.get(QueryHints.QUERY_TIMEOUT_UNIT);
        if (propertyValue instanceof TimeUnit) {
            timeUnit = (TimeUnit)propertyValue;
        } else if (propertyValue != null) {
            session.log(SessionLog.WARNING,
                        SessionLog.QUERY,
                        "unknown_property_type",
                        propertyValue.getClass().getName(),
                        QueryHints.QUERY_TIMEOUT_UNIT);
        }
        // QueryHints.QUERY_TIMEOUT must be converted from actual units to milliseconds
        propertyValue = properties.get(QueryHints.QUERY_TIMEOUT);
        if (propertyValue instanceof Number n) {
            return (int)TimeUnit.MILLISECONDS.convert(n.longValue(), timeUnit);
        } else if (propertyValue instanceof String s) {
            try {
                long value = Long.parseLong(s);
                return (int)TimeUnit.MILLISECONDS.convert(value, timeUnit);
            } catch (NumberFormatException e) {
                session.log(SessionLog.WARNING,
                            SessionLog.QUERY,
                            "error_queryTimeoutParse",
                            s, e.getLocalizedMessage());
            }
        } else {
            session.log(SessionLog.WARNING,
                        SessionLog.QUERY,
                        "unknown_property_type",
                        propertyValue.getClass().getName(),
                        QueryHints.QUERY_TIMEOUT);
        }
        // Return default value (means no timeout was set)
        return null;
    }

    @SuppressWarnings("unchecked")
    static void setTimeout(Map<?, Object> properties, Integer timeout) {
        // Javadoc does not specify units. Default QueryHints.QUERY_TIMEOUT unit is milliseconds
        // so timeout argument is expected to be miliseconds too.
        ((Map<String, Object>)properties).put(QueryHints.QUERY_TIMEOUT_UNIT, TimeUnit.MILLISECONDS);
        ((Map<String, Object>)properties).put(QueryHints.QUERY_TIMEOUT, timeout);
    }

}
