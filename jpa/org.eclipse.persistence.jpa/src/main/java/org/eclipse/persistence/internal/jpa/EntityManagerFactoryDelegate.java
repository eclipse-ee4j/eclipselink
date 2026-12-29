/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
 * Copyright (c) 1998, 2024 IBM Corporation. All rights reserved.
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
//     Oracle - initial API and implementation from Oracle TopLink
//     03/19/2009-2.0 Michael O'Brien - 266912: JPA 2.0 Metamodel API (part
//                      of the JSR-317 EJB 3.1 Criteria API)
//     08/17/2010-2.2 Michael O'Brien
//        - 322585: Login the session on the first call to getMetamodel() or getCriteriaBuilder()
//                       after EMF predeploy() completes.  This will do a DB login that calls
//                       initializeDescriptors() so we have real Classes and not just class names for
//                       MappedSuperclass metamodel descriptors.  This is provided for
//                       implementations that use the metamodel before the 1st EntityManager creation.
//                       Login will continue to only be called in EM deploy for users
//                       that do not request the Metamodel
//     11/17/2010-2.2 Guy Pelletier
//       - 329008: Support dynamic context creation without persistence.xml
//     03/22/2016-2.6_WAS Nathan Rauh
//       - 489787: Fixed NullPointerException when specifying non-entity object to PersistenceUnitUtil.isLoaded
//     09/02/2019-3.0 Alexandre Jacob
//        - 527415: Fix code when locale is tr, az or lt
//     08/23/2023: Tomas Kraus
//       - New Jakarta Persistence 3.2 Features
//     12/05/2023: Tomas Kraus
//       - New Jakarta Persistence 3.2 Features
package org.eclipse.persistence.internal.jpa;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.persistence.Cache;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.CacheStoreMode;
import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityHandler;
import jakarta.persistence.EntityListenerRegistration;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManager.CreationOption;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import jakarta.persistence.FlushModeType;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.PersistenceUnitTransactionType;
import jakarta.persistence.PersistenceUnitUtil;
import jakarta.persistence.Query;
import jakarta.persistence.SchemaManager;
import jakarta.persistence.Statement;
import jakarta.persistence.StatementReference;
import jakarta.persistence.SynchronizationType;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.TypedQueryReference;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.persistence.sql.ResultSetMapping;

import java.lang.annotation.Annotation;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

import org.eclipse.persistence.config.EntityManagerProperties;
import org.eclipse.persistence.config.FlushClearCache;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.ReferenceMode;
import org.eclipse.persistence.descriptors.ClassDescriptor;
import org.eclipse.persistence.descriptors.DescriptorEventListener;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.listeners.EntityListenerRegistry;
import org.eclipse.persistence.internal.jpa.metadata.listeners.PersistenceUnitListener;
import org.eclipse.persistence.internal.jpa.metadata.listeners.PersistenceUnitListenerRegistry;
import org.eclipse.persistence.internal.jpa.querydef.CriteriaBuilderImpl;
import org.eclipse.persistence.internal.localization.ExceptionLocalization;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.sessions.DatabaseSessionImpl;
import org.eclipse.persistence.internal.sessions.PropertiesHandler;
import org.eclipse.persistence.jpa.JpaEntityManagerFactory;
import org.eclipse.persistence.queries.DatabaseQuery;
import org.eclipse.persistence.queries.ObjectLevelReadQuery;
import org.eclipse.persistence.queries.ReadQuery;
import org.eclipse.persistence.sessions.DatabaseSession;
import org.eclipse.persistence.sessions.ExternalTransactionController;
import org.eclipse.persistence.sessions.Session;
import org.eclipse.persistence.sessions.UnitOfWork.CommitOrderType;
import org.eclipse.persistence.sessions.broker.SessionBroker;
import org.eclipse.persistence.sessions.server.Server;
import org.eclipse.persistence.sessions.server.ServerSession;
import org.eclipse.persistence.transaction.AbstractTransactionController;

import static java.util.Collections.emptyMap;
import static org.eclipse.persistence.internal.jpa.OptionUtils.parseCreateOptions;

/**
 * <p>
 * <b>Purpose</b>: Provides the implementation for the EntityManager Factory.
 * <p>
 * <b>Description</b>: This class will store a reference to the active
 * ServerSession. When a request is made for an EntityManager an new
 * EntityManager is created with the ServerSession and returned. The primary
 * consumer of these EntityManager is assumed to be either the Container. There
 * is one EntityManagerFactory per deployment.
 *
 * @see jakarta.persistence.EntityManager
 * @see org.eclipse.persistence.jpa.JpaEntityManager
 * @see org.eclipse.persistence.jpa.JpaEntityManagerFactory
 *
 * @author gyorke
 * @since TopLink Essentials - JPA 1.0
 *
 */
public class EntityManagerFactoryDelegate implements EntityManagerFactory, PersistenceUnitUtil, JpaEntityManagerFactory {

    /** Reference to Cache Interface. */
    protected Cache myCache;

    /** Reference to the ServerSession for this deployment. */
    protected volatile AbstractSession session;

    /** EntityManagerSetupImpl that deployed this factory. */
    protected EntityManagerSetupImpl setupImpl;

    /** Stores if closed has been called. */
    protected volatile boolean isOpen = true;

    /** Stable factory registrations, with dispatch lifetime local to this delegate. */
    private final EntityListenerRegistry entityListenerRegistry;
    private final DescriptorEventListener entityListener;

    /** Persistence unit properties from create factory. */
    protected Map<String, Object> properties;

    /**
     * The schema generation properties that the factory was created with or got from a refresh, without inherited ones.
     * Set before the session is available, or null as long as the factory has not inherited any.
     */
    private Map<String, Object> schemaGenerationProperties;

    /** The metadata source that the factory was created with or got from a refresh, not an inherited one. */
    private Object metadataSource;

    /**
     * INTERNAL: The following properties passed to createEMF cached and
     * processed on the emf directly. None of these properties processed during
     * predeploy or deploy.
     **/
    protected static final Set<String> supportedNonServerSessionProperties = PersistenceUnitProperties.getSupportedNonServerSessionProperties();

    /**
     * Default join existing transaction property, allows reading through write
     * connection.
     */
    protected boolean beginEarlyTransaction;

    /** Default property, allows flush before query to be avoided. */
    protected FlushModeType flushMode = FlushModeType.AUTO;

    /** Default property, allows weak unit of work references. */
    protected ReferenceMode referenceMode = ReferenceMode.HARD;

    /**
     * Default property to avoid resuming unit of work if going to be closed on
     * commit anyway.
     */
    protected boolean closeOnCommit;

    /**
     * Default property to avoid discover new objects in unit of work if
     * application always uses persist.
     */
    protected boolean persistOnCommit = true;

    /**
     * Default FlashClearCache mode to be used. Relevant only in case call to
     * flush method followed by call to clear method.
     *
     * @see org.eclipse.persistence.config.FlushClearCache
     */
    protected String flushClearCache = FlushClearCache.DEFAULT;

    /** Default to determine if does-exist should be performed on persist. */
    protected boolean shouldValidateExistence;

    /** Order updates by id to avoid potential deadlocks. Default is true. */
    protected CommitOrderType commitOrder = CommitOrderType.ID;

    protected boolean commitWithoutPersistRules;

    /** Pointer to the EntityManagerFactoryImpl that created me */
    protected JpaEntityManagerFactory owner;

    /** Persistence unit schema manager. */
    private SchemaManagerImpl schemaManager;

    /**
     * Will return an instance of the Factory. Should only be called by
     * EclipseLink.
     *
     */
    public EntityManagerFactoryDelegate(AbstractSession databaseSession, JpaEntityManagerFactory owner) {
        this.session = databaseSession;
        this.owner = owner;
        this.entityListenerRegistry = owner instanceof EntityManagerFactoryImpl factory
                ? factory.getEntityListenerRegistry() : new EntityListenerRegistry();
        this.entityListener = entityListenerRegistry.createDispatcher(() -> !isOpen);
        processProperties(databaseSession.getProperties());
        entityListenerRegistry.trackSession(databaseSession);
    }

    public EntityManagerFactoryDelegate(EntityManagerSetupImpl setupImpl, Map<String, Object> properties, JpaEntityManagerFactory owner) {
        this.setupImpl = setupImpl;
        this.owner = owner;
        this.properties = properties;
        this.entityListenerRegistry = owner instanceof EntityManagerFactoryImpl factory
                ? factory.getEntityListenerRegistry() : new EntityListenerRegistry();
        this.entityListener = entityListenerRegistry.createDispatcher(() -> !isOpen);
    }

    /**
     * Create the delegate for a new version of the metadata. It keeps the schema generation properties of the factory,
     * because the given properties may contain those of another factory.
     */
    EntityManagerFactoryDelegate(EntityManagerSetupImpl setupImpl, Map<String, Object> properties, EntityManagerFactoryDelegate oldDelegate, Map<String, Object> refreshProperties) {
        this(setupImpl, properties, oldDelegate.owner);
        if (oldDelegate.schemaGenerationProperties != null) {
            this.schemaGenerationProperties = EntityManagerSetupImpl.keepSchemaGenerationProperties(
                    EntityManagerSetupImpl.overrideProperties(oldDelegate.schemaGenerationProperties, refreshProperties));
            this.metadataSource = refreshProperties.getOrDefault(PersistenceUnitProperties.METADATA_SOURCE, oldDelegate.metadataSource);
        }
    }

    /**
     * Create a dynamic persistence unit which does not use the persistence.xml.
     * Instead, all configuration is driven from the provided persistence unit
     * properties and descriptors.
     */
    public EntityManagerFactoryDelegate(String persistenceUnitName, Map<String, Object> properties, List<ClassDescriptor> descriptors, JpaEntityManagerFactory owner) {
        properties = EntityManagerFactoryProvider.withDefaults(properties);
        this.properties = properties;
        this.owner = owner;
        this.entityListenerRegistry = owner instanceof EntityManagerFactoryImpl factory
                ? factory.getEntityListenerRegistry() : new EntityListenerRegistry();
        this.entityListener = entityListenerRegistry.createDispatcher(() -> !isOpen);

        SEPersistenceUnitInfo info = new SEPersistenceUnitInfo();
        info.setClassLoader((ClassLoader) properties.get(PersistenceUnitProperties.CLASSLOADER));
        info.setPersistenceUnitName(persistenceUnitName);
        info.getProperties().putAll(properties);

        this.setupImpl = new EntityManagerSetupImpl();
        this.setupImpl.predeploy(info, null);
        this.setupImpl.getDatabaseSession().addDescriptors(descriptors);
    }

    /**
     * INTERNAL: Returns the ServerSession that the Factory will be using and
     * initializes it if it is not available. This method makes use of the
     * partially constructed session stored in our setupImpl and completes its
     * construction
     */
    @Override
    public DatabaseSessionImpl getDatabaseSession() {
        return (DatabaseSessionImpl)getAbstractSession();
    }

    /**
     * INTERNAL: Returns the ServerSession that the Factory will be using and
     * initializes it if it is not available. This method makes use of the
     * partially constructed session stored in our setupImpl and completes its
     * construction
     */
    public AbstractSession getAbstractSession() {
        if (session == null) {
            // PERF: Avoid synchronization.
            synchronized (this) {
                // DCL ok as isLoggedIn is volatile boolean, set after login is
                // complete.
                if (session == null) {
                    ClassLoader realLoader = setupImpl.getPersistenceUnitInfo().getClassLoader();
                    // splitProperties[0] contains
                    // supportedNonServerSessionProperties; [1] - all the rest.
                    Map[] splitProperties = EntityManagerFactoryProvider.splitSpecifiedProperties(properties, supportedNonServerSessionProperties);
                    Map serverSessionProperties = splitProperties[1];
                    if (schemaGenerationProperties == null) {
                        schemaGenerationProperties = EntityManagerSetupImpl.keepSchemaGenerationProperties(properties);
                        metadataSource = EntityManagerFactoryProvider.getConfigProperty(PersistenceUnitProperties.METADATA_SOURCE,
                                setupImpl.mergeWithExistingMap(properties));
                    }

                    // The session may not know the source, because another factory can deploy this version first.
                    boolean usesOwnMetadataSource = metadataSource != null && metadataSource.equals(setupImpl.getMetadataSource());

                    // the call to setupImpl.deploy() finishes the session creation
                    AbstractSession tempSession = setupImpl.deploy(realLoader, serverSessionProperties, usesOwnMetadataSource);

                    if (usesOwnMetadataSource) {
                        schemaGenerationProperties = EntityManagerSetupImpl.overrideProperties(schemaGenerationProperties,
                                setupImpl.getMetadataSourceSchemaGeneration());
                    }

                    // discard all but non server session properties from server
                    // session properties.
                    Map<String, Object> tempProperties = EntityManagerFactoryProvider.keepSpecifiedProperties(tempSession.getProperties(), supportedNonServerSessionProperties);

                    // keep only non server session properties - the rest will
                    // be either cached in the server session or ignored
                    properties = splitProperties[0];

                    // properties override server session properties
                    Map propertiesToProcess = EntityManagerFactoryProvider.mergeMaps(properties, tempProperties);
                    processProperties(propertiesToProcess);
                    entityListenerRegistry.trackSession(tempSession);
                    session = tempSession;
                }
            }
        }

        return session;
    }

    /** Bind only an owned context; shared server sessions never carry an owner. */
    void bindEntityListener(AbstractSession context) {
        context.setEntityListener(entityListener);
        // PERF: tracking takes a lock shared by the whole factory and a weak reference for every persistence context.
        if (!usesTrackedProject(context)) {
            entityListenerRegistry.trackSession(context);
        }
        if (context.isBroker()) {
            for (AbstractSession member : ((SessionBroker) context).getSessionsByName().values()) {
                bindEntityListener(member);
            }
        }
    }

    /**
     * Return whether the context uses the project of the database session, which is already tracked. A listener is
     * enabled on the descriptors of the project, so such a context needs no tracking of its own. A context with a cloned
     * project does: it may have descriptors of its own, or keep those which are replaced in the database session later.
     */
    private boolean usesTrackedProject(AbstractSession context) {
        AbstractSession databaseSession = this.session;
        return databaseSession != null && !context.isBroker()
                && context.getProject() == databaseSession.getProject();
    }

    /**
     * INTERNAL:
     * Return the EntityManagerSetupImpl associated with this factory
     */
    public EntityManagerSetupImpl getSetupImpl(){
        return setupImpl;
    }

    /**
     * INTERNAL: Returns the ServerSession that the Factory will be using and
     * initializes it if it is not available. This method makes use of the
     * partially constructed session stored in our setupImpl and completes its
     * construction
     * TODO: should throw IllegalStateException if not ServerSession
     */
    @Override
    public ServerSession getServerSession() {
        return (ServerSession)getAbstractSession();
    }

    /**
     * INTERNAL: Returns the SessionBroker that the Factory will be using and
     * initializes it if it is not available. This method makes use of the
     * partially constructed session stored in our setupImpl and completes its
     * construction
     * TODO: should throw IllegalStateException if not SessionBroker
     */
    @Override
    public SessionBroker getSessionBroker() {
        return (SessionBroker)getAbstractSession();
    }

    /**
     * Closes this factory, releasing any resources that might be held by this
     * factory. After invoking this method, all methods on the instance will
     * throw an {@link IllegalStateException}, except for {@link #isOpen}, which
     * will return <code>false</code>.
     */
    @Override
    public void close() {
        if (owner instanceof EntityManagerFactoryImpl factory) {
            // Enter the public owner before taking the delegate monitor. The
            // owner also closes this delegate, so the reverse order can deadlock.
            factory.close(this);
        } else {
            synchronized (this) {
                close(true);
            }
        }
    }

    /** The public owner has already dispatched its lifecycle notification. */
    synchronized void closeFromFactory() {
        close(true);
    }

    /** A failed replacement must not close the registry of the restored factory. */
    synchronized void closeForMetadataRefresh() {
        close(false);
    }

    private void close(boolean closeRegistry) {
        verifyOpen();
        isOpen = false;
        Throwable failure = null;
        if (closeRegistry) {
            failure = PersistenceUnitListenerRegistry.cleanup(failure, entityListenerRegistry::close);
        }
        // Do not invalidate the metaModel field
        // (a reopened emf will re-populate the same metaModel)
        // (a new persistence unit will generate a new metaModel)
        if (setupImpl != null) {
            // 260511 null check so that closing an EM
            // created from the constructor no longer throws a NPE
            failure = PersistenceUnitListenerRegistry.cleanup(failure, setupImpl::undeploy);
        }
        owner = null;
        PersistenceUnitListenerRegistry.rethrow(failure);
    }

    /**
     * Indicates whether this factory is open. Returns <code>true</code>
     * until a call to {@link #close} is made.
     */
    @Override
    public boolean isOpen() {
        return isOpen;
    }

    public EntityManager createEntityManager() {
        return createEntityManagerImpl(null, null);
    }

    /**
     * PUBLIC: Returns an EntityManager for this deployment.
     */
    @Override
    public EntityManager createEntityManager(@Nullable Map<?, ?> properties) {
        return createEntityManagerImpl(properties, null);
    }

    @Override
    public EntityManager createEntityManager(@Nonnull SynchronizationType synchronizationType, @Nullable Map<?, ?> properties) {
        return createEntityManagerImpl(properties, synchronizationType);
    }

    protected EntityManagerImpl createEntityManagerImpl(@Nullable Map<?, ?> properties, SynchronizationType syncType) {
        verifyOpen();

        AbstractSession session = getAbstractSession();
        if (session.isDatabaseSession()) {
            DatabaseSessionImpl databaseSession = (DatabaseSessionImpl)session;
            if (!databaseSession.isLoggedIn()) {
                // PERF: Avoid synchronization.
                synchronized (databaseSession) {
                    // DCL ok as isLoggedIn is volatile boolean, set after login is
                    // complete.
                    if (!databaseSession.isLoggedIn()) {
                        databaseSession.login();
                    }
                }
            }
        }

        if (syncType != null && !session.hasExternalTransactionController()){
            throw new IllegalStateException(ExceptionLocalization.buildMessage("pu_configured_for_resource_local"));
        }

        return new EntityManagerImpl(this, (Map<String, Object>) properties, syncType)
                .completeCreation(getPersistenceUnitListeners());
    }

    private PersistenceUnitListenerRegistry getPersistenceUnitListeners() {
        return owner instanceof EntityManagerFactoryImpl factory ? factory.getPersistenceUnitListeners() : null;
    }


    /**
     * Gets the underlying implementation of the EntityManagerFactory.
     * This method will return a version of EntityManagerFactory that is
     * based on the available metadata at the time it is called.  Future calls
     * to refresh will not affect that metadata on this EntityManagerFactory.
     */
    @Override
    public EntityManagerFactoryDelegate unwrap(){
        return this;
    }

    protected void verifyOpen() {
        if (!this.isOpen) {
            throw new IllegalStateException(ExceptionLocalization.buildMessage("operation_on_closed_entity_manager_factory"));
        }
    }

    @Override
    @SuppressWarnings("removal")
    protected void finalize() throws Throwable {
        if (isOpen()) {
            EntityManagerFactoryImpl factory = owner instanceof EntityManagerFactoryImpl candidate
                    && candidate.isCurrentDelegate(this) ? candidate : null;
            try {
                synchronized (this) {
                    // Finalization is silent, including for the current delegate.
                    close(!(owner instanceof EntityManagerFactoryImpl) || factory != null);
                }
            } finally {
                if (factory != null) {
                    factory.releasePersistenceUnitListeners();
                }
            }
        }
    }

    /**
     * The method return user defined property passed in from
     * EntityManagerFactory.
     */
    public Object getProperty(String name) {
        if (name == null) {
            return null;
        }

        if (properties != null) {
            Object value = properties.get(name);
            if (value != null) {
                return value;
            }
        }

        AbstractSession tempSession = this.session;
        if (tempSession == null) {
            return null;
        }

        return tempSession.getProperty(name);
    }

    /**
     * Process all EntityManager properties. This allows all EntityManager
     * properties specified in the persistence.xml, factory properties, or
     * System properties to be preprocessed. This save the cost of processing
     * these properties each time an EntityManager is created, which can add
     * considerable overhead to both performance and concurrency as System
     * properties are a Hashtable and synchronized. ATTENTION: If you add a new
     * property to be processed in this method please also add the property's
     * name to PersistenceUnitProperties.supportedNonServerSessionProperties
     */
    protected void processProperties(Map properties) {
        String beginEarlyTransactionProperty = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.JOIN_EXISTING_TRANSACTION, properties, this.session, true);
        if (beginEarlyTransactionProperty != null) {
            this.beginEarlyTransaction = "true".equalsIgnoreCase(beginEarlyTransactionProperty);
        }

        String referenceMode = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.PERSISTENCE_CONTEXT_REFERENCE_MODE, properties, this.session, true);
        if (referenceMode != null) {
            this.referenceMode = ReferenceMode.valueOf(referenceMode);
        }

        String flushMode = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.PERSISTENCE_CONTEXT_FLUSH_MODE, properties, this.session, true);
        if (flushMode != null) {
            this.flushMode = FlushModeType.valueOf(flushMode);
        }

        String closeOnCommit = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.PERSISTENCE_CONTEXT_CLOSE_ON_COMMIT, properties, this.session, true);
        if (closeOnCommit != null) {
            this.closeOnCommit = "true".equalsIgnoreCase(closeOnCommit);
        }

        String persistOnCommit = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.PERSISTENCE_CONTEXT_PERSIST_ON_COMMIT, properties, this.session, true);
        if (persistOnCommit != null) {
            this.persistOnCommit = "true".equalsIgnoreCase(persistOnCommit);
        }

        String commitWithoutPersist = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.PERSISTENCE_CONTEXT_COMMIT_WITHOUT_PERSIST_RULES, properties, this.session, true);
        if (commitWithoutPersist != null) {
            this.commitWithoutPersistRules = "true".equalsIgnoreCase(commitWithoutPersist);
        }

        String shouldValidateExistence = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.VALIDATE_EXISTENCE, properties, this.session, true);
        if (shouldValidateExistence != null) {
            this.shouldValidateExistence = "true".equalsIgnoreCase(shouldValidateExistence);
        }

        String shouldOrderUpdates = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.ORDER_UPDATES, properties, this.session, true);
        if (shouldOrderUpdates != null) {
            if ("true".equalsIgnoreCase(shouldOrderUpdates)) {
                this.commitOrder = CommitOrderType.ID;
            } else {
                this.commitOrder = CommitOrderType.NONE;
            }
        }

        String commitOrder = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.PERSISTENCE_CONTEXT_COMMIT_ORDER, properties, this.session, true);
        if (commitOrder != null) {
            this.commitOrder = CommitOrderType.valueOf(commitOrder.toUpperCase(Locale.ROOT));
        }

        String flushClearCache = PropertiesHandler.getPropertyValueLogDebug(EntityManagerProperties.FLUSH_CLEAR_CACHE, properties, this.session, true);
        if (flushClearCache != null) {
            this.flushClearCache = flushClearCache;
        }
    }

    /**
     * ADVANCED:
     * Re-bootstrap this factory.  This method will rebuild the EntityManagerFactory.  It should be used
     * in conjunction with a MetadataSource to allow mappings to be changed in a running system.  All existing
     * EntityMangers will continue to function with the old metadata, but new factories will use the new metadata.
     * <p>
     * This call will throw an exception when called on EntityManagerFactoryImplDelegate
     */
    @Override
    public void refreshMetadata(Map properties){
        throw new UnsupportedOperationException();
    }

    /**
     * Return default join existing transaction property, allows reading through
     * write connection.
     */
    public boolean getBeginEarlyTransaction() {
        return beginEarlyTransaction;
    }

    /**
     * Set default join existing transaction property, allows reading through
     * write connection.
     */
    public void setBeginEarlyTransaction(boolean beginEarlyTransaction) {
        this.beginEarlyTransaction = beginEarlyTransaction;
    }

    /**
     * Return default property, allows flush before query to be avoided.
     */
    public FlushModeType getFlushMode() {
        return flushMode;
    }

    /**
     * Set default property, allows flush before query to be avoided.
     */
    public void setFlushMode(FlushModeType flushMode) {
        this.flushMode = flushMode;
    }

    /**
     * Return default property, allows weak unit of work references.
     */
    public ReferenceMode getReferenceMode() {
        return referenceMode;
    }

    /**
     * Set default property, allows weak unit of work references.
     */
    public void setReferenceMode(ReferenceMode referenceMode) {
        this.referenceMode = referenceMode;
    }

    /**
     * Return default property to avoid resuming unit of work if going to be
     * closed on commit anyway.
     */
    public boolean getCloseOnCommit() {
        return closeOnCommit;
    }

    /**
     * Set default property to avoid resuming unit of work if going to be closed
     * on commit anyway.
     */
    public void setCloseOnCommit(boolean closeOnCommit) {
        this.closeOnCommit = closeOnCommit;
    }

    /**
     * Return default property to avoid discover new objects in unit of work if
     * application always uses persist.
     */
    public boolean getPersistOnCommit() {
        return persistOnCommit;
    }

    /**
     * Return interface providing access to utility methods for the persistence
     * unit.
     *
     * @return PersistenceUnitUtil interface
     * @throws IllegalStateException
     *             if the entity manager factory has been closed.
     */
    @Override
    public PersistenceUnitUtil getPersistenceUnitUtil() {
        if (!isOpen()){
            throw new IllegalStateException(ExceptionLocalization.buildMessage("getpersistenceunitutil_called_on_closed_emf"));
        }
        return this;
    }

    // TODO-API-3.2 - SEPersistenceUnitInfo must return new PersistenceUnitTransactionType instead of old spi
    @Override
    @SuppressWarnings("removal")
    public PersistenceUnitTransactionType getTransactionType() {
        if (setupImpl == null) {
            return session.hasExternalTransactionController()
                    ? PersistenceUnitTransactionType.JTA : PersistenceUnitTransactionType.RESOURCE_LOCAL;
        }
        // Temporary mapping between old and new PersistenceUnitTransactionType
        return switch (setupImpl.getPersistenceUnitInfo().getTransactionType()) {
            case JTA -> PersistenceUnitTransactionType.JTA;
            case RESOURCE_LOCAL -> PersistenceUnitTransactionType.RESOURCE_LOCAL;
        };
    }

    @Override
    public SchemaManager getSchemaManager() {
        if (schemaManager == null) {
            // The load script may be one that the factory which deployed the session did not inherit.
            schemaManager = new SchemaManagerImpl(getDatabaseSession(), EntityManagerSetupImpl.restoreSchemaGeneration(owner.getProperties()));
        }
        return schemaManager;
    }

    /**
     * Set default property to avoid discover new objects in unit of work if
     * application always uses persist.
     */
    public void setPersistOnCommit(boolean persistOnCommit) {
        this.persistOnCommit = persistOnCommit;
    }

    /**
     * Return default property to avoid discover new objects in unit of work if
     * application always uses persist.
     */
    public boolean getCommitWithoutPersistRules() {
        return commitWithoutPersistRules;
    }

    /**
     * Set default property to avoid discover new objects in unit of work if
     * application always uses persist.
     */
    public void setCommitWithoutPersistRules(boolean commitWithoutPersistRules) {
        this.commitWithoutPersistRules = commitWithoutPersistRules;
    }

    /**
     * Return the default FlashClearCache mode to be used. Relevant only in case
     * call to flush method followed by call to clear method.
     *
     * @see org.eclipse.persistence.config.FlushClearCache
     */
    public String getFlushClearCache() {
        return flushClearCache;
    }

    /**
     * Set the default FlashClearCache mode to be used. Relevant only in case
     * call to flush method followed by call to clear method.
     *
     * @see org.eclipse.persistence.config.FlushClearCache
     */
    public void setFlushClearCache(String flushClearCache) {
        this.flushClearCache = flushClearCache;
    }

    /**
     * Return the default to determine if does-exist should be performed on
     * persist.
     */
    public boolean shouldValidateExistence() {
        return shouldValidateExistence;
    }

    /**
     * Set the default to determine if does-exist should be performed on
     * persist.
     */
    public void setShouldValidateExistence(boolean shouldValidateExistence) {
        this.shouldValidateExistence = shouldValidateExistence;
    }

    /**
     * Access the cache that is associated with the entity manager
     * factory (the "second level cache").
     * @return instance of the <code>Cache</code> interface
     * @throws IllegalStateException if the entity manager factory has been closed
     * @see jakarta.persistence.EntityManagerFactory#getCache()
     * @since Java Persistence 2.0
     */
    @Override
    public Cache getCache() {
        verifyOpen();
        if (null == myCache) {
            myCache = new CacheImpl(this);
        }
        return myCache;
    }

    /**
     * @see jakarta.persistence.EntityManagerFactory#getProperties()
     * @since Java Persistence API 2.0
     */
    @Override
    public Map<String, Object> getProperties() {
        if (!this.isOpen()) {
            throw new IllegalStateException(ExceptionLocalization.buildMessage("operation_on_closed_entity_manager_factory"));
        }
        AbstractSession tempSession = this.session;
        if (tempSession != null) {
            return Collections.unmodifiableMap(EntityManagerFactoryProvider.mergeMaps(properties, tempSession.getProperties()));
        } else {
            return Collections.unmodifiableMap(properties);
        }
    }

    /**
     * Return the properties for a new version of the metadata. The session may have been deployed by another factory, so
     * its schema generation properties are not necessarily those of this one. The properties given to a refresh replace both.
     */
    Map<String, Object> getPropertiesForNewVersion(Map<String, Object> refreshProperties) {
        Map<String, Object> currentProperties = EntityManagerSetupImpl.overrideProperties(getProperties(), refreshProperties);
        return schemaGenerationProperties == null ? currentProperties : setupImpl.replaceInheritedSchemaGeneration(currentProperties,
                EntityManagerSetupImpl.overrideProperties(schemaGenerationProperties, refreshProperties));
    }

    /**
     * @see jakarta.persistence.EntityManagerFactory#getCriteriaBuilder()
     * @since Java Persistence 2.0
     */
    @Override
    public CriteriaBuilder getCriteriaBuilder() {
        return new CriteriaBuilderImpl(this.getMetamodel());
    }

    /**
     * Return an instance of Metamodel interface for access to the metamodel of
     * the persistence unit.
     *
     * @return Metamodel instance
     * @throws IllegalStateException
     *             if the entity manager factory has been closed.
     * @see jakarta.persistence.EntityManagerFactory#getMetamodel()
     * @since Java Persistence 2.0
     */
    @Override
    public Metamodel getMetamodel() {
        if (!this.isOpen()) {
            throw new IllegalStateException(ExceptionLocalization.buildMessage("operation_on_closed_entity_manager_factory"));
        }
        /*
         * Login the session and initialize descriptors - if not already, subsequent calls will just return the session
         * 322585: Login the session on the first call to getMetamodel() or getCriteriaBuilder()
         * after EMF predeploy() completes.  This will do a DB login that calls
         * initializeDescriptors() so we have real Classes and not just class names for
         * MappedSuperclass metamodel descriptors.  This is provided for
         * implementations that use the metamodel before the 1st EntityManager creation.
         */
        getAbstractSession();
        return this.setupImpl.getMetamodel(session.getLoader());
    }

    /**
     * INTERNAL:
     * Get the EntityManagerFactoryImpl that created this
     */
    public JpaEntityManagerFactory getOwner() {
        return owner;
    }

    /**
     * INTERNAL: Convenience function to allow us to reset the Metamodel in the
     * possible case that we want to regenerate it. This function is outside of
     * the JPA 2.0 specification.
     *
     * @since Java Persistence 2.0
     */
    public void setMetamodel(Metamodel aMetamodel) {
        if (!this.isOpen()) {
            throw new IllegalStateException(ExceptionLocalization.buildMessage("operation_on_closed_entity_manager_factory"));
        }
        this.setupImpl.setMetamodel(aMetamodel);
    }

    @Override
    public boolean isLoaded(Object entity, String attributeName) {
        return Boolean.TRUE.equals(
                EntityManagerFactoryImpl.isLoaded(entity, attributeName, session));
    }

    @Override
    public <E> boolean isLoaded(E entity, Attribute<? super E, ?> attribute) {
        return isLoaded(entity, attribute.getName());
    }

    @Override
    public boolean isLoaded(Object entity) {
        return Boolean.TRUE.equals(
                EntityManagerFactoryImpl.isLoaded(entity, session));
    }

    @Override
    public void load(Object entity, String attributeName) {
        EntityManagerFactoryImpl.load(entity, attributeName, session);
    }

    @Override
    public <E> void load(E entity, Attribute<? super E, ?> attribute) {
        EntityManagerFactoryImpl.load(entity, attribute.getName(), session);
    }

    @Override
    public void load(Object entity) {
        EntityManagerFactoryImpl.load(entity, session);
    }

    @Override
    public boolean isInstance(Object entity, Class<?> entityClass) {
        return EntityManagerFactoryImpl.isInstance(entity, entityClass, session);
    }

    @Override
    public String getName() {
        if (setupImpl != null) {
            return setupImpl.getPersistenceUnitInfo().getPersistenceUnitName();
        }
        Object name = session.getProperty(PersistenceUnitListener.NAME_PROPERTY);
        return name instanceof String persistenceUnitName ? persistenceUnitName : session.getName();
    }

    @Override
    public <T> Class<? extends T> getClass(T entity) {
        return EntityManagerFactoryImpl.getClass(entity, session);
    }

    /**
     * Returns the id of the entity. A generated id is not guaranteed to be
     * available until after the database insert has occurred. Returns null if
     * the entity does not yet have an id
     *
     * @return id of the entity
     * @throws IllegalArgumentException
     *             if the entity is found not to be an entity.
     */
    @Override
    public Object getIdentifier(Object entity) {
        try{
            return EntityManagerFactoryImpl.getIdentifier(entity, session);
        } catch (IllegalArgumentException iae) {
            throw iae;
        } catch (Exception e){
            throw new PersistenceException(e);
        }
    }

    @Override
    public Object getVersion(Object entity) {
        return EntityManagerFactoryImpl.getVersion(entity, session);
    }

    /**
     * Return if updates should be ordered by primary key, to avoid potential database deadlocks.
     */
    public CommitOrderType getCommitOrder() {
        return commitOrder;
    }

    /**
     * Set update ordering by primary key, to avoid potential database deadlocks.
     */
    public void setCommitOrder(CommitOrderType commitOrder) {
        this.commitOrder = commitOrder;
    }

    @Override
    public void addNamedQuery(String name, Query query) {
        DatabaseQuery unwrapped = (DatabaseQuery) query.unwrap(DatabaseQuery.class).clone();
        QueryImpl originalQuery = query.unwrap(QueryImpl.class);
        if (originalQuery.lockMode != null){
            ((ObjectLevelReadQuery)unwrapped).setLockModeType(originalQuery.lockMode.name(), session);
        }
        if (unwrapped.isReadQuery()){
            ((ReadQuery)unwrapped).setInternalMax((originalQuery.getMaxResultsInternal()));
            if (originalQuery.firstResultIndex > QueryImpl.UNDEFINED) {
                ((ReadQuery)unwrapped).setFirstResult(originalQuery.firstResultIndex);
            }
        }
        this.getServerSession().addQuery(name, unwrapped, true);
    }

    @Override
    public <R> Map<String, TypedQueryReference<R>> getNamedQueries(Class<R> resultType) {
        return EntityManagerFactoryImpl.getNamedQueries(resultType, getAbstractSession());
    }

    @Override
    public <T> T unwrap(Class<T> cls) {
        if (cls.equals(JpaEntityManagerFactory.class) || cls.equals(EntityManagerFactoryImpl.class)) {
            return (T) this;
        }else if (cls.equals(EntityManagerFactoryDelegate.class)) {
            return (T) this;
        }else if (cls.equals(Session.class) || cls.equals(AbstractSession.class)) {
            return (T) this.getAbstractSession();
        } else if (cls.equals(DatabaseSession.class) || cls.equals(DatabaseSessionImpl.class)) {
            return (T) this.getDatabaseSession();
        } else if (cls.equals(Server.class) || cls.equals(ServerSession.class)) {
            return (T) this.getServerSession();
        } else if (cls.equals(SessionBroker.class)) {
            return (T) this.getSessionBroker();
        }
        throw new PersistenceException(ExceptionLocalization.buildMessage("unable_to_unwrap_jpa", new String[]{EntityManagerFactory.class.getName(),cls.getName()}));
    }

    @Override
    public <T> void addNamedEntityGraph(String graphName, EntityGraph<T> entityGraph) {
        EntityManagerFactoryImpl.addNamedEntityGraph(graphName, entityGraph, getAbstractSession());
    }

    @Override
    public <E> Map<String, EntityGraph<? extends E>> getNamedEntityGraphs(Class<E> entityType) {
        return EntityManagerFactoryImpl.getNamedEntityGraphs(entityType, getAbstractSession(), getMetamodel());
    }

    @Override
    public void runInTransaction(Consumer<EntityManager> work) {
        try (EntityManager em = createEntityManager()) {
            switch (getTransactionType()) {
                case JTA:
                    applyInJtaTransaction(em, entityManager -> {
                        work.accept(entityManager);
                        return null;
                    });
                    return;
                case RESOURCE_LOCAL:
                    EntityTransaction et = em.getTransaction();
                    et.begin();
                    try {
                        work.accept(em);
                        et.commit();
                        return;
                    } catch (Exception e) {
                        if (et.isActive()) {
                            et.rollback();
                        }
                        throw e;
                    }
                // This may happen only when JPA gets new transaction type
                default:
                    throw new IllegalStateException(
                            "Unknown transaction type " + setupImpl.getPersistenceUnitInfo().getTransactionType().name());
            }
        }
    }

    @Override
    public <R> R callInTransaction(Function<EntityManager, R> work) {
        try (EntityManager em = createEntityManager()) {
            switch (getTransactionType()) {
                case JTA:
                    return applyInJtaTransaction(em, work);
                case RESOURCE_LOCAL:
                    EntityTransaction et = em.getTransaction();
                    et.begin();
                    try {
                        R result = work.apply(em);
                        et.commit();
                        return result;
                    } catch (Exception e) {
                        if (et.isActive()) {
                            et.rollback();
                        }
                        throw e;
                    }
                // This may happen only when JPA gets new transaction type
                default:
                    throw new IllegalStateException(
                            "Unknown transaction type " + setupImpl.getPersistenceUnitInfo().getTransactionType().name());
            }
        }
    }

    /**
     * Applies the work of {@link #runInTransaction} or {@link #callInTransaction} for a JTA persistence unit:
     * within the JTA transaction associated with the caller, which is marked for rollback when the work throws,
     * or else within a new one, committed when the work completes and rolled back when it throws.
     */
    private <R> R applyInJtaTransaction(EntityManager em, Function<EntityManager, R> work) {
        AbstractSession session = getAbstractSession();
        ExternalTransactionController controller = session.getExternalTransactionController();
        if (!(controller instanceof AbstractTransactionController transactionController)) {
            // No way to find out about, let alone start, a JTA transaction: joining fails if there is none
            em.joinTransaction();
            return work.apply(em);
        }

        if (transactionController.getTransaction() != null) {
            em.joinTransaction();
            try {
                return work.apply(em);
            } catch (RuntimeException | Error e) {
                controller.markTransactionForRollback();
                throw e;
            }
        }

        controller.beginTransaction(session);
        R result;
        try {
            em.joinTransaction();
            result = work.apply(em);
        } catch (RuntimeException | Error e) {
            controller.rollbackTransaction(session);
            throw e;
        }
        controller.commitTransaction(session);
        return result;
    }

    @Override
    public EntityManager createEntityManager(CreationOption... options) {
        var creationOptions = parseCreateOptions(options);

        return createEntityManagerImpl(creationOptions.properties(), creationOptions.synchronizationType());
    }

    @Override
    public EntityAgent createEntityAgent(jakarta.persistence.EntityAgent.CreationOption... options) {
        verifyOpen();
        return new EntityAgentImpl(this, parseAgentCreationOptions(options)).completeCreation(getPersistenceUnitListeners());
    }

    @Override
    public EntityAgent createEntityAgent(Map<?, ?> properties) {
        verifyOpen();
        return new EntityAgentImpl(this, properties).completeCreation(getPersistenceUnitListeners());
    }

    /**
     * Translate an agent's creation options into the properties an entity manager is created with.
     * <p>
     * {@link jakarta.persistence.EntityAgent.CreationOption} is an open interface, so a provider may
     * define its own; the specification itself defines only the two cache modes. Anything else is
     * refused rather than ignored, so that an option a caller expects to take effect cannot pass
     * silently.
     */
    private Map<String, Object> parseAgentCreationOptions(jakarta.persistence.EntityAgent.CreationOption... options) {
        if (options == null || options.length == 0) {
            return null;
        }

        Map<String, Object> properties = new HashMap<>();

        for (jakarta.persistence.EntityAgent.CreationOption option : options) {
            switch (option) {
                case CacheRetrieveMode retrieveMode -> OptionUtils.setCacheRetrieveMode(properties, retrieveMode);
                case CacheStoreMode storeMode -> OptionUtils.setCacheStoreMode(properties, storeMode);
                default -> throw new IllegalArgumentException(
                        "Unknown entity agent creation option [" + option + "].");
            }
        }

        return properties;
    }

    @Override
    public <R> TypedQueryReference<R> addNamedQuery(String name, TypedQuery<R> query) {
        addNamedQuery(name, (Query) query);

        DatabaseQuery databaseQuery = query.unwrap(DatabaseQuery.class);

        Map<String, Object> hints = QueryHintsHandler.get(databaseQuery);

        return AugmentedQueryReference.owned(new TypedQueryReferenceImpl<>(
            name,
            (Class<? extends R>) EJBQueryImpl.queryResultType(databaseQuery), hints != null ? hints : emptyMap(),
            query.getOptions(), null), getAbstractSession());
    }

    @Override
    public StatementReference addNamedStatement(String name, Statement statement) {
        verifyOpen();
        if (name == null || statement == null) {
            throw new IllegalArgumentException("Statement name and statement must not be null");
        }
        addNamedQuery(name, statement);
        return AugmentedQueryReference.owned(new StatementReferenceImpl(name, statement.getHints(), statement.getOptions()), getAbstractSession());
    }

    @Override
    public Map<String, StatementReference> getNamedStatements() {
        verifyOpen();
        Map<String, StatementReference> result = new HashMap<>();
        getAbstractSession().getQueries().forEach((name, queries) -> {
            for (DatabaseQuery query : queries) {
                if (query.isModifyQuery()) {
                    result.put(name, AugmentedQueryReference.owned(new StatementReferenceImpl(name, QueryHintsHandler.get(query), java.util.Set.of()), getAbstractSession()));
                    break;
                }
            }
        });
        return result;
    }

    @Override
    public <R> Map<String, ResultSetMapping<R>> getResultSetMappings(Class<R> resultType) {
        verifyOpen();
        Objects.requireNonNull(resultType);
        Map<String, ResultSetMapping<R>> result = new HashMap<>();
        getAbstractSession().getProject().getSQLResultSetMappings().forEach((name, mapping) -> {
            ResultSetMapping<?> typed = ResultSetMappingTranslator.toJakartaMapping(mapping, getAbstractSession());
            if (resultType == Object.class || resultType == typed.type()) {
                @SuppressWarnings("unchecked") ResultSetMapping<R> compatible = (ResultSetMapping<R>) typed;
                result.put(name, compatible);
            }
        });
        return result;
    }

    @Override
    public synchronized <E> EntityListenerRegistration addListener(Class<E> entityType, Class<? extends Annotation> callbackType, Consumer<? super E> listener) {
        verifyOpen();
        return entityListenerRegistry.register(entityType, callbackType, listener);
    }

    @Override
    public <H extends EntityHandler> void runInTransaction(Class<H> handlerClass, Consumer<H> work) {
        callInTransaction(handlerClass, handler -> {
            work.accept(handler);
            return null;
        });
    }

    /**
     * Execute work with the requested handler, preserving caller-owned JTA transactions.
     */
    @Override
    public <R, H extends EntityHandler> R callInTransaction(Class<H> handlerClass, Function<H, R> work) {
        verifyOpen();
        if (handlerClass == null || work == null) {
            throw new IllegalArgumentException("Handler type and work must not be null");
        }
        if (handlerClass == EntityManager.class) {
            return callInTransaction(entityManager -> work.apply(handlerClass.cast(entityManager)));
        }
        if (handlerClass != EntityAgent.class) {
            throw new IllegalArgumentException("Unsupported entity handler type: " + handlerClass.getName());
        }
        EntityAgentImpl agent = new EntityAgentImpl(this, null).completeCreation(getPersistenceUnitListeners());
        Throwable primary = null;
        try {
            if (getTransactionType() == PersistenceUnitTransactionType.JTA) {
                ExternalTransactionController controller = getAbstractSession().getExternalTransactionController();
                if (!(controller instanceof AbstractTransactionController transactions)) {
                    throw new PersistenceException("No Jakarta Transactions controller is configured");
                }
                boolean owned = transactions.getTransaction() == null;
                if (owned) {
                    controller.beginTransaction(agent.getSession());
                }
                try {
                    agent.joinTransaction();
                    R result = work.apply(handlerClass.cast(agent));
                    if (owned) {
                        controller.commitTransaction(agent.getSession());
                    }
                    return result;
                } catch (RuntimeException | Error failure) {
                    try {
                        if (owned) {
                            controller.rollbackTransaction(agent.getSession());
                        } else {
                            controller.markTransactionForRollback();
                        }
                    } catch (RuntimeException | Error cleanup) {
                        if (failure != cleanup) {
                            failure.addSuppressed(cleanup);
                        }
                    }
                    throw failure;
                }
            }
            EntityTransaction transaction = agent.getTransaction();
            transaction.begin();
            try {
                R result = work.apply(handlerClass.cast(agent));
                transaction.commit();
                return result;
            } catch (RuntimeException | Error failure) {
                try {
                    if (transaction.isActive()) {
                        transaction.rollback();
                    }
                } catch (RuntimeException | Error cleanup) {
                    if (failure != cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                }
                throw failure;
            }
        } catch (RuntimeException | Error failure) {
            primary = failure;
            throw failure;
        } finally {
            try {
                agent.close();
            } catch (RuntimeException | Error cleanup) {
                if (primary == null) {
                    throw cleanup;
                }
                if (primary != cleanup) {
                    primary.addSuppressed(cleanup);
                }
            }
        }
    }

}
