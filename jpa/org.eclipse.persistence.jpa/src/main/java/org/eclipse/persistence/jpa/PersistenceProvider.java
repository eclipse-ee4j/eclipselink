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
//     tware - 1.0RC1 - OSGI refactor
//     12/23/2008-1.1M5 Michael O'Brien
//        - 253701: set persistenceInitializationHelper so EntityManagerSetupImpl.undeploy() can clear the JavaSECMPInitializer
//     12/24/2012-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     01/08/2013-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     01/11/2013-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     02/04/2013-2.5 Guy Pelletier
//       - 389090: JPA 2.1 DDL Generation Support
//     02/02/2015-2.6 Dalia Abo Sheasha
//       - 458462: generateSchema throws a ClassCastException within a container
//     02/17/2015-2.6 Rick Curtis
//       - 460138: Change method visibility.
//     08/23/2023: Tomas Kraus
//       - New Jakarta Persistence 3.2 Features
package org.eclipse.persistence.jpa;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.spi.ClassTransformer;
import jakarta.persistence.spi.LoadState;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.spi.ProviderUtil;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.jpa.exceptions.PersistenceUnitLoadingException;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryImpl;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryProvider;
import org.eclipse.persistence.internal.jpa.EntityManagerSetupImpl;
import org.eclipse.persistence.internal.jpa.deployment.JPAInitializer;
import org.eclipse.persistence.internal.jpa.deployment.JavaSECMPInitializer;
import org.eclipse.persistence.internal.jpa.deployment.PersistenceUnitProcessor;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.localization.ExceptionLocalization;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.internal.weaving.PersistenceWeaved;

/**
 * This is the EclipseLink Jakarta Persistence provider
 * <p>
 * This provider should be used by JavaEE and JavaSE users.
 */
public class PersistenceProvider implements jakarta.persistence.spi.PersistenceProvider, ProviderUtil {

    public PersistenceProvider(){
    }

    /**
     * Internal method to return the entity manager factory.
     */
    protected EntityManagerFactoryImpl createEntityManagerFactoryImpl(PersistenceUnitInfo persistenceUnitInfo, Map properties, boolean requiresConnection){
        if (persistenceUnitInfo != null) {
            boolean isNew = false;
            String uniqueName = null; // the name that uniquely defines the pu
            String sessionName = null;
            EntityManagerSetupImpl emSetupImpl = null;
            String persistenceUnitName = persistenceUnitInfo.getPersistenceUnitName();
            JPAInitializer initializer = getInitializer(persistenceUnitInfo.getPersistenceUnitName(), properties);

            try {
                if (EntityManagerSetupImpl.mustBeCompositeMember(persistenceUnitInfo)) {
                    // Persistence unit cannot be used standalone (only as a composite member).
                    // Still the factory will be created but attempt to createEntityManager would cause an exception.
                    emSetupImpl = new EntityManagerSetupImpl(persistenceUnitName, persistenceUnitName);
                    // Predeploy assigns puInfo and does not do anything else.
                    // The session is not created, no need to add emSetupImpl to the global map.
                    emSetupImpl.predeploy(persistenceUnitInfo, properties);
                    isNew = true;
                } else {
                    if (initializer.isPersistenceUnitUniquelyDefinedByName(persistenceUnitInfo)) {
                        uniqueName = persistenceUnitName;
                    } else {
                        uniqueName = initializer.createUniquePersistenceUnitName(persistenceUnitInfo);
                    }

                    sessionName = EntityManagerSetupImpl.getOrBuildSessionName(properties, persistenceUnitInfo, uniqueName);
                    if (usesSchemaConnection(persistenceUnitInfo, properties, requiresConnection)) {
                        // A borrowed connection initializes metadata, not an ordinary factory's pools.
                        emSetupImpl = initializer.callPredeploy((SEPersistenceUnitInfo) persistenceUnitInfo,
                                properties, uniqueName, sessionName);
                        emSetupImpl.setIsDisposableSchemaGeneration(true);
                        emSetupImpl.changeSessionName(sessionName + "-schema-" + UUID.randomUUID());
                        emSetupImpl.predeploy(emSetupImpl.getPersistenceUnitInfo(), properties);
                        isNew = true;
                    } else synchronized (EntityManagerFactoryProvider.emSetupImpls) {
                        emSetupImpl = EntityManagerFactoryProvider.getEntityManagerSetupImpl(sessionName);

                        if (emSetupImpl == null) {
                            // there may be initial emSetupImpl cached in Initializer - remove it and use.
                            emSetupImpl = initializer.extractInitialEmSetupImpl(persistenceUnitName);

                            if (emSetupImpl != null) {
                                // change the name
                                emSetupImpl.changeSessionName(sessionName);
                            } else {
                                // create and predeploy a new emSetupImpl
                                emSetupImpl = initializer.callPredeploy((SEPersistenceUnitInfo) persistenceUnitInfo, properties, uniqueName, sessionName);
                            }

                            // emSetupImpl has been already predeployed, predeploy will just increment factoryCount.
                            emSetupImpl.predeploy(emSetupImpl.getPersistenceUnitInfo(), properties);
                            EntityManagerFactoryProvider.addEntityManagerSetupImpl(sessionName, emSetupImpl);
                            isNew = true;
                        }
                    }
                }
            } catch (Exception e) {
                throw PersistenceUnitLoadingException.exceptionSearchingForPersistenceResources(initializer.getInitializationClassLoader(), e);
            }

            if (!isNew) {
                if (!uniqueName.equals(emSetupImpl.getPersistenceUnitUniqueName())) {
                    throw PersistenceUnitLoadingException.sessionNameAlreadyInUse(sessionName, uniqueName, emSetupImpl.getPersistenceUnitUniqueName());
                }

                // synchronized to prevent undeploying by other threads.
                boolean undeployed = false;
                synchronized(emSetupImpl) {
                    if (emSetupImpl.isUndeployed()) {
                        undeployed = true;
                    } else {
                        // emSetupImpl has been already predeployed, predeploy will just increment factoryCount.
                        emSetupImpl.predeploy(emSetupImpl.getPersistenceUnitInfo(), properties);
                    }
                }

                if (undeployed) {
                    // after the emSetupImpl has been obtained from emSetupImpls
                    // it has been undeployed by factory.close() in another thread - start all over again.
                    return createEntityManagerFactoryImpl(persistenceUnitInfo, properties, requiresConnection);
                }
            }

            EntityManagerFactoryImpl factory = null;
            try {
                factory = new EntityManagerFactoryImpl(emSetupImpl, properties);
                emSetupImpl.setRequiresConnection(requiresConnection);

                emSetupImpl.preInitializeCanonicalMetamodel(factory);
                // This code has been added to allow validation to occur without actually calling createEntityManager

                // An explicit schema generation request also has to deploy when ordinary factory startup is lazy.
                if (emSetupImpl.shouldGetSessionOnCreateFactory(properties)
                        || (!requiresConnection && emSetupImpl.isSchemaGenerationRequested(properties))) {
                    factory.getDatabaseSession();
                }

                return factory;
            } catch (RuntimeException ex) {
                if (factory != null) {
                    factory.close();
                } else {
                    emSetupImpl.undeploy();
                }

                throw ex;
            }
        }

        return null;
    }

    private static boolean usesSchemaConnection(PersistenceUnitInfo info, Map properties, boolean requiresConnection) {
        return !requiresConnection && EntityManagerFactoryProvider.hasConfigProperty(
                PersistenceUnitProperties.SCHEMA_GENERATION_CONNECTION,
                EntityManagerFactoryProvider.mergeMaps(properties, info.getProperties()));
    }

    @Override
    public EntityManagerFactory createEntityManagerFactory(String emName, Map<?, ?> properties) {
        Map<?, ?> nonNullProperties = (properties == null) ? new HashMap<>() : EntityManagerFactoryProvider.withDefaults(properties);
        if (checkForProviderProperty(nonNullProperties)){
            String name = (emName == null) ? "" : emName;
            JPAInitializer initializer = getInitializer(name, nonNullProperties);
            EntityManagerFactoryImpl factory = createEntityManagerFactoryImpl(
                    initializer.findPersistenceUnitInfo(name, nonNullProperties), nonNullProperties, true);
            return factory == null ? null : factory.completeCreation();
        }

        // Not EclipseLink so return null;
        return null;
    }

    @Override
    public EntityManagerFactory createEntityManagerFactory(PersistenceConfiguration configuration) {
        // Check whether persistence provider is set and matches EclipseLink known classes
        if (!isProviderEclipseLink(configuration)) {
            return null;
        }

        JPAInitializer initializer = getInitializer(configuration.name(), configuration.properties());
        return createEntityManagerFactoryImpl(
                initializer.customPersistenceUnitInfo(configuration, configurationRootURL(configuration)),
                Collections.emptyMap(),
                true).completeCreation();
    }

    private URL configurationRootURL(PersistenceConfiguration configuration) {
        // All classes of a native image come from the executable, which is not an archive.
        if (isNativeImage()) {
            return imageRootURL(configuration);
        }

        // Root URL from method caller
        StackWalker stackWalker = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
        StackWalker.StackFrame frame = stackWalker.walk(stream -> stream
                .dropWhile(f -> PersistenceProvider.class.getName().equals(f.getClassName()))
                .dropWhile(f -> f.getClassName().startsWith("jakarta.persistence"))
                .findFirst()
                .orElse(null));

        URL rootURL;
        if (frame != null) {
            // getProtectionDomain() may be restricted by SecurityManager
            try {
                rootURL = PrivilegedAccessHelper.callDoPrivileged(
                        () -> {
                            Class<?> declaringClass = frame.getDeclaringClass();
                            return computeRootURL(configuration.name(), declaringClass,
                                    declaringClass.getProtectionDomain().getCodeSource().getLocation());
                        }
                );
            // fallback Root URL retrieval (unreliable and worse performance), remove when SecurityManager is no longer in Java
            } catch (SecurityException e) {
                Class<?> callerClass = frame.getDeclaringClass();
                rootURL = callerClass.getResource(callerClass.getSimpleName() + ".class");
                if (rootURL == null) {
                    throw new PersistenceException(
                            ExceptionLocalization.buildMessage("custom_pu_create_error_no_caller_class_url",
                                                               new String[] {configuration.name(), callerClass.getName()}));
                }
                rootURL = computeRootURL(configuration.name(), callerClass, rootURL);
            }
        } else {
            throw new PersistenceException(
                    ExceptionLocalization.buildMessage("custom_pu_create_error_no_caller",
                                                       new String[] {configuration.name()}));
        }
        return rootURL;
    }

    private static boolean isNativeImage() {
        try {
            return "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));
        } catch (SecurityException e) {
            // Reading the property may be denied by SecurityManager, which a native image does not have
            return false;
        }
    }

    // Root URL which finds its entries, such as META-INF/orm.xml, as resources of the native image. The image does
    // not tell which archive the caller came from, so the first resource of the whole class path is used.
    private URL imageRootURL(PersistenceConfiguration configuration) {
        ClassLoader loader = getClassLoader(configuration.name(), configuration.properties());
        try {
            return URL.of(URI.create("resource:/"), new URLStreamHandler() {
                @Override
                protected URLConnection openConnection(URL url) throws IOException {
                    String name = url.getPath().substring(1);
                    // The root itself cannot be read, the content of an image is not listed.
                    URL resource = name.isEmpty() ? null : loader.getResource(name);
                    if (resource == null) {
                        throw new FileNotFoundException(url.toString());
                    }
                    return resource.openConnection();
                }
            });
        } catch (MalformedURLException ex) {
            throw new PersistenceException(
                    ExceptionLocalization.buildMessage("custom_pu_create_error",
                                                       new String[] {configuration.name()}),
                    ex);
        }
    }

    /**
     * Create database schemas and/or tables and/or create DDL
     * scripts as determined by the supplied properties.
     * <p>
     * Called by the Persistence class when schema generation is to occur as a
     * separate phase from creation of the entity manager factory.
     *
     * @param info the name of the persistence unit
     * @param properties properties for schema generation; these may also
     *        contain provider-specific properties. The value of these
     *        properties override any values that may have been configured
     *        elsewhere.
     * @throws PersistenceException if insufficient or inconsistent
     *         configuration information is provided of if schema generation
     *         otherwise fails
     *
     * @since Java Persistence 2.1
     */
    @Override
    public void generateSchema(PersistenceUnitInfo info, Map properties) {
        if (checkForProviderProperty(properties)) {
            // Bug 458462 - Generate the DDL and then close. This method is
            // called when running within a container.
            createContainerEntityManagerFactoryImpl(info, properties, false).close();
        }
    }

    /**
     * Create database schemas and/or tables and/or create DDL scripts as
     * determined by the supplied properties.
     * <p>
     * Called by the Persistence class when schema generation is to occur as a
     * separate phase from creation of the entity manager factory.
     *
     * @param persistenceUnitName the name of the persistence unit
     * @param properties properties for schema generation; these may also
     *        contain provider-specific properties. The value of these
     *        properties override any values that may have been configured
     *        elsewhere.
     * @throws PersistenceException if insufficient or inconsistent
     *         configuration information is provided of if schema generation
     *         otherwise fails
     *
     * @since Java Persistence 2.1
     */
    @Override
    public boolean generateSchema(String persistenceUnitName, Map properties) {
        String puName = (persistenceUnitName == null) ? "" : persistenceUnitName;
        Map nonNullProperties = (properties == null) ? new HashMap<>() : EntityManagerFactoryProvider.withDefaults(properties);

        // If not EclipseLink, do nothing.
        if (checkForProviderProperty(nonNullProperties)) {
            JPAInitializer initializer = getInitializer(puName, nonNullProperties);
            SEPersistenceUnitInfo puInfo = initializer.findPersistenceUnitInfo(puName, nonNullProperties);

            if (puInfo != null && checkForProviderProperty(nonNullProperties)) {
                // Will cause a login if necessary, generate the DDL and then close.
                // The false indicates that we do not require a connection if
                // generating only to script. Since the user may have connected with
                // specific database credentials for DDL generation or even provided
                // a specific connection, close the emf once we're done.
                createEntityManagerFactoryImpl(puInfo, nonNullProperties, false).close();
                return true;
            }
        }

        return false;
    }

    /**
     * Return JPAInitializer corresponding to the passed classLoader.
     * Note: This is written as an instance method rather than a static to allow
     * it to be overridden
     */
    public JPAInitializer getInitializer(String emName, Map m){
        ClassLoader classLoader = getClassLoader(emName, m);
        return JavaSECMPInitializer.getJavaSECMPInitializer(classLoader);
    }

    // Package visibility is required for jUnit
    /**
     * The Persistence bootstrap class must locate all the persistence providers using the PersistenceProviderResolver
     * mechanism described in Section 9.3 and call createEntityManagerFactory on them in turn until an appropriate backing
     * provider returns an EntityManagerFactory instance. A provider may deem itself as appropriate for the persistence unit
     * if any of the following are true:
     * <p> * Its implementation class has been specified in the provider element for that persistence unit in the persistence.xml
     * file and has not been overridden by a different jakarta.persistence.provider property value included in the Map passed
     * to the createEntityManagerFactory method.
     * <p> * The jakarta.persistence.provider property was included in the Map passed to createEntityManagerFactory and the value
     * of the property is the provider’s implementation class.
     * <p> * No provider was specified for the persistence unit in either the persistence.xml or the property map.
     *
     * @since Jakarta Persistence 3.2
     */
    static boolean isProviderEclipseLink(PersistenceConfiguration configuration) {
        // Property jakarta.persistence.provider has higher priority, EclipseLink accepts it also as class.
        if (configuration.properties().containsKey(PersistenceUnitProperties.PROVIDER)) {
            return isProviderPropertyEclipseLink(configuration.properties().get(PersistenceUnitProperties.PROVIDER));
        }
        // Persistence unit provider configuration option
        if (configuration.provider() != null && !configuration.provider().isEmpty()) {
            return checkEclipseLinkProviderClassName(configuration.provider());
        }
        return true;
    }

    /**
     * Need to check that the provider property is null or set for EclipseLink
     */
    public static boolean checkForProviderProperty(Map<?, ?> properties) {
        Map<?, ?> allProperties = EntityManagerFactoryProvider.withDefaults(properties);
        return !allProperties.containsKey(PersistenceUnitProperties.PROVIDER)
                || isProviderPropertyEclipseLink(allProperties.get(PersistenceUnitProperties.PROVIDER));
    }

    // Check whether provided jakarta persistence provider property value matches any of known classes.
    // Supported property value types are String and Class<?>.
    private static boolean isProviderPropertyEclipseLink(Object providerProperty) {
        String providerClassName = (providerProperty instanceof String providerString) ? providerString : null;
        if (providerProperty instanceof Class<?> providerClass) {
            providerClassName = providerClass.getName();
        }
        return providerClassName != null && checkEclipseLinkProviderClassName(providerClassName);
    }

    // Check whether provided jakarta persistence provider class name matches any of known classes:
    // * org.eclipse.persistence.jpa.PersistenceProvider
    // * org.eclipse.persistence.internal.jpa.EntityManagerFactoryProvider
    private static boolean checkEclipseLinkProviderClassName(String providerClassName) {
        return PersistenceProvider.class.getName().equals(providerClassName)
                || EntityManagerFactoryProvider.class.getName().equals(providerClassName);
    }

    // The integration-level properties as createContainerEntityManagerFactory and getClassTransformer
    // pass them to predeploy.
    private static Map containerProperties(Map<?, ?> properties) {
        Map nonNullProperties = (properties == null) ? new HashMap<>() : EntityManagerFactoryProvider.withDefaults(properties);

        String forceTargetServer = EntityManagerFactoryProvider.getConfigPropertyAsString(SystemProperties.ENFORCE_TARGET_SERVER, null);
        if ("true".equalsIgnoreCase(forceTargetServer)) {
            // A plain copy, because removing a property from Properties would uncover its default.
            nonNullProperties = EntityManagerFactoryProvider.mergeMaps(nonNullProperties, null);
            nonNullProperties.remove(PersistenceUnitProperties.TARGET_SERVER);
        }

        return nonNullProperties;
    }

    /**
     * Called by the container when an EntityManagerFactory
     * is to be created.
     *
     * @param info Metadata for use by the persistence provider
     * @return EntityManagerFactory for the persistence unit
     * specified by the metadata
     * @param properties A Map of integration-level properties for use
     * by the persistence provider.
     */
    @Override
    public EntityManagerFactory createContainerEntityManagerFactory(PersistenceUnitInfo info, Map properties) {
        return ((EntityManagerFactoryImpl) createContainerEntityManagerFactoryImpl(info, properties, true)).completeCreation();
    }

    protected EntityManagerFactory createContainerEntityManagerFactoryImpl(PersistenceUnitInfo info, Map properties, boolean requiresConnection) {
        // Record that we are inside a JEE container to allow weaving for non managed persistence units.
        JavaSECMPInitializer.setIsInContainer(true);

        Map nonNullProperties = containerProperties(properties);

        EntityManagerSetupImpl emSetupImpl = null;
        if (EntityManagerSetupImpl.mustBeCompositeMember(info)) {
            // persistence unit cannot be used standalone (only as a composite member).
            // still the factory will be created but attempt to createEntityManager would cause an exception.
            emSetupImpl = new EntityManagerSetupImpl(info.getPersistenceUnitName(), info.getPersistenceUnitName());
            // predeploy assigns puInfo and does not do anything else.
            // the session is not created, no need to add emSetupImpl to the global map.
            emSetupImpl.predeploy(info, nonNullProperties);
        } else {
            boolean isNew = false;
            ClassTransformer transformer = null;
            String uniqueName = PersistenceUnitProcessor.buildPersistenceUnitName(info.getPersistenceUnitRootUrl(),
                                                                                  info.getPersistenceUnitName(),
                                                                                  null);
            String sessionName = EntityManagerSetupImpl.getOrBuildSessionName(nonNullProperties, info, uniqueName);
            if (usesSchemaConnection(info, nonNullProperties, requiresConnection)) {
                emSetupImpl = new EntityManagerSetupImpl(uniqueName, sessionName);
                emSetupImpl.setIsInContainerMode(true);
                transformer = emSetupImpl.predeploy(info, nonNullProperties);
                emSetupImpl.setIsDisposableSchemaGeneration(true);
                emSetupImpl.changeSessionName(sessionName + "-schema-" + UUID.randomUUID());
                isNew = true;
            } else synchronized (EntityManagerFactoryProvider.emSetupImpls) {
                emSetupImpl = EntityManagerFactoryProvider.getEntityManagerSetupImpl(sessionName);
                if (emSetupImpl == null){
                    emSetupImpl = new EntityManagerSetupImpl(uniqueName, sessionName);
                    isNew = true;
                    emSetupImpl.setIsInContainerMode(true);
                    // if predeploy fails then emSetupImpl shouldn't be added to FactoryProvider
                    transformer = emSetupImpl.predeploy(info, nonNullProperties);
                    EntityManagerFactoryProvider.addEntityManagerSetupImpl(sessionName, emSetupImpl);
                }
            }

            if(!isNew) {
                if(!uniqueName.equals(emSetupImpl.getPersistenceUnitUniqueName())) {
                    throw PersistenceUnitLoadingException.sessionNameAlreadyInUse(sessionName, uniqueName, emSetupImpl.getPersistenceUnitUniqueName());
                }
                // synchronized to prevent undeploying by other threads.
                boolean undeployed = false;
                synchronized(emSetupImpl) {
                    if(emSetupImpl.isUndeployed()) {
                        undeployed = true;
                    } else if (emSetupImpl.takeOverClassTransformerPredeploy(info, nonNullProperties)) {
                        // getClassTransformer predeployed emSetupImpl for this very factory, which is
                        // counted already, and its transformer went to the container from there: there is
                        // neither anything to count nor a transformer to add. The incoming descriptor was
                        // checked before the handoff was accepted.
                    } else {
                        // emSetupImpl has been already predeployed, predeploy will just increment factoryCount.
                        transformer = emSetupImpl.predeploy(info, nonNullProperties);
                    }
                }
                if(undeployed) {
                    // after the emSetupImpl has been obtained from emSetupImpls
                    // it has been undeployed by factory.close() in another thread - start all over again.
                    return createContainerEntityManagerFactoryImpl(info, properties, requiresConnection);
                }
            }
            if (transformer != null){
                info.addTransformer(transformer);
            }
        }

        EntityManagerFactoryImpl factory = null;
        try {
            factory = new EntityManagerFactoryImpl(emSetupImpl, nonNullProperties);
            emSetupImpl.setRequiresConnection(requiresConnection);
            emSetupImpl.preInitializeCanonicalMetamodel(factory);

            // This code has been added to allow validation to occur without actually calling createEntityManager
            // An explicit schema generation request also has to deploy when ordinary factory startup is lazy.
            if (emSetupImpl.shouldGetSessionOnCreateFactory(nonNullProperties)
                    || (!requiresConnection && emSetupImpl.isSchemaGenerationRequested(nonNullProperties))) {
                factory.getDatabaseSession();
            }
            return factory;
        } catch (RuntimeException ex) {
            if(factory != null) {
                factory.close();
            } else {
                emSetupImpl.undeploy();
            }
            throw ex;
        }
    }

    /**
     * Return the utility interface implemented by the persistence
     * provider.
     * @return ProviderUtil interface
     *
     * @since Java Persistence 2.0
     */
    @Override
    public ProviderUtil getProviderUtil(){
        return this;
    }

    /**
     * If the provider determines that the entity has been provided
     * by itself and that the state of the specified attribute has
     * been loaded, this method returns <code>LoadState.LOADED</code>.
     * If the provider determines that the entity has been provided
     * by itself and that either entity attributes with <code>FetchType.EAGER</code>
     * have not been loaded or that the state of the specified
     * attribute has not been loaded, this methods returns
     * <code>LoadState.NOT_LOADED</code>.
     * If a provider cannot determine the load state, this method
     * returns <code>LoadState.UNKNOWN</code>.
     * The provider's implementation of this method must not obtain
     * a reference to an attribute value, as this could trigger the
     * loading of entity state if the entity has been provided by a
     * different provider.
     * @param attributeName  name of attribute whose load status is
     *        to be determined
     * @return load status of the attribute
     */
    @Override
    public LoadState isLoadedWithoutReference(Object entity, String attributeName){
        if (entity instanceof PersistenceWeaved){
            return isLoadedWithReference(entity, attributeName);
        }
        return LoadState.UNKNOWN;
     }

    /**
     * If the provider determines that the entity has been provided
     * by itself and that the state of the specified attribute has
     * been loaded, this method returns <code>LoadState.LOADED</code>.
     * If a provider determines that the entity has been provided
     * by itself and that either the entity attributes with <code>FetchType.EAGER</code>
     * have not been loaded or that the state of the specified
     * attribute has not been loaded, this method returns
     * return <code>LoadState.NOT_LOADED</code>.
     * If the provider cannot determine the load state, this method
     * returns <code>LoadState.UNKNOWN</code>.
     * The provider's implementation of this method is permitted to
     * obtain a reference to the attribute value.  (This access is
     * safe because providers which might trigger the loading of the
     * attribute state will have already been determined by
     * <code>isLoadedWithoutReference</code>. )
     *
     * @param attributeName  name of attribute whose load status is
     *        to be determined
     * @return load status of the attribute
     */
    @Override
    public LoadState isLoadedWithReference(Object entity, String attributeName) {
        synchronized (EntityManagerFactoryProvider.emSetupImpls) {
            Iterator<EntityManagerSetupImpl> setups = EntityManagerFactoryProvider.emSetupImpls.values().iterator();
            while (setups.hasNext()){
                EntityManagerSetupImpl setup = setups.next();
                if (setup.isDeployed()){
                    Boolean isLoaded = EntityManagerFactoryImpl.isLoaded(entity, setup.getSession());
                    if (isLoaded != null){
                        if (isLoaded && attributeName != null){
                            isLoaded = EntityManagerFactoryImpl.isLoaded(entity, attributeName, setup.getSession());
                        }
                        if (isLoaded != null){
                            return isLoaded ? LoadState.LOADED : LoadState.NOT_LOADED;
                        }
                    }
                }
            }
            return LoadState.UNKNOWN;
        }
     }

    /**
     * If the provider determines that the entity has been provided
     * by itself and that the state of all attributes for which
     * <code>FetchType.EAGER</code> has been specified have been loaded, this
     * method returns <code>LoadState.LOADED</code>.
     * If the provider determines that the entity has been provided
     * by itself and that not all attributes with <code>FetchType.EAGER</code>
     * have been loaded, this method returns <code>LoadState.NOT_LOADED</code>.
     * If the provider cannot determine if the entity has been
     * provided by itself, this method returns <code>LoadState.UNKNOWN</code>.
     * The provider's implementation of this method must not obtain
     * a reference to any attribute value, as this could trigger the
     * loading of entity state if the entity has been provided by a
     * different provider.
     * @param entity whose loaded status is to be determined
     * @return load status of the entity
     */
    @Override
    public LoadState isLoaded(Object entity){
        if (entity instanceof PersistenceWeaved){
            return isLoadedWithReference(entity, null);
        }
        return LoadState.UNKNOWN;
     }

    /**
     * Answer the classloader to use to create an EntityManager.
     * If a classloader is not found in the properties map then
     * use the current thread classloader.
     *
     * @return ClassLoader
     */
    public ClassLoader getClassLoader(String emName, Map properties) {
        ClassLoader classloader = null;
        if (properties != null) {
            classloader = (ClassLoader)properties.get(PersistenceUnitProperties.CLASSLOADER);
        }
        if (classloader == null) {
            classloader = Thread.currentThread().getContextClassLoader();
        }
        return classloader;
    }

    private static URL computeRootURL(String configurationName, Class<?> callerClass, URL rootURL) {
        String classSuffix = callerClass.getName().replaceAll("\\.", "/") + ".class";
        try {
            rootURL = PersistenceUnitProcessor.computePURootURL(rootURL, classSuffix);
        } catch (IOException | URISyntaxException ex) {
            throw new PersistenceException(
                    ExceptionLocalization.buildMessage("custom_pu_create_error",
                            new String[] { configurationName }),
                    ex);
        }
        return rootURL;
    }

    @Override
    public boolean generateSchema(PersistenceConfiguration configuration) {
        if (!isProviderEclipseLink(configuration)) {
            return false;
        }
        JPAInitializer initializer = getInitializer(configuration.name(), configuration.properties());
        SEPersistenceUnitInfo info = initializer.schemaGenerationPersistenceUnitInfo(
                configuration, configurationRootURL(configuration));
        try (EntityManagerFactoryImpl factory = createEntityManagerFactoryImpl(info, Collections.emptyMap(), false)) {
            // Explicit export must also deploy when ordinary factory startup was configured as lazy.
            factory.getDatabaseSession();
        }
        return true;
    }

    /**
     * The weaving transformer, for a container that calls this method, new in Jakarta Persistence 4.0, rather
     * than taking the transformer {@link #createContainerEntityManagerFactory} hands to the deprecated
     * {@link PersistenceUnitInfo#addTransformer} - which has no effect once this method has been called.
     * <p>
     * The transformer only exists after {@link EntityManagerSetupImpl#predeploy}, so this method predeploys,
     * on behalf of the factory the container is expected to create for the same persistence unit next, and
     * that factory takes this predeploy over instead of predeploying (and counting itself) again.
     * <p>
     * Not called by anything yet: GlassFish, the container this was written for, still uses
     * {@code addTransformer}. Before it is: a container that calls this method but never creates the
     * factory leaves the persistence unit predeployed, and nothing undeploys it.
     */
    @Override
    public ClassTransformer getClassTransformer(PersistenceUnitInfo info, Map<?, ?> properties) {
        JavaSECMPInitializer.setIsInContainer(true);

        if (EntityManagerSetupImpl.mustBeCompositeMember(info)) {
            // woven by the transformer of the composite persistence unit that lists this member
            return NO_TRANSFORMATION;
        }

        Map nonNullProperties = containerProperties(properties);
        String uniqueName = PersistenceUnitProcessor.buildPersistenceUnitName(info.getPersistenceUnitRootUrl(),
                                                                              info.getPersistenceUnitName(),
                                                                              null);
        String sessionName = EntityManagerSetupImpl.getOrBuildSessionName(nonNullProperties, info, uniqueName);
        synchronized (EntityManagerFactoryProvider.emSetupImpls) {
            if (EntityManagerFactoryProvider.getEntityManagerSetupImpl(sessionName) == null) {
                EntityManagerSetupImpl emSetupImpl = new EntityManagerSetupImpl(uniqueName, sessionName);
                emSetupImpl.setIsInContainerMode(true);
                // if predeploy fails then emSetupImpl shouldn't be added to FactoryProvider
                ClassTransformer transformer = emSetupImpl.predeploy(info, nonNullProperties);
                emSetupImpl.setPredeployedForClassTransformer();
                EntityManagerFactoryProvider.addEntityManagerSetupImpl(sessionName, emSetupImpl);

                return (transformer != null) ? transformer : NO_TRANSFORMATION;
            }
        }

        // Predeployed already, by an earlier call or by a factory, whose transformer went to the container
        // then. Only the first predeploy creates one.
        return NO_TRANSFORMATION;
    }

    // What getClassTransformer returns when there is nothing to weave, as the specification does not allow null
    private static final ClassTransformer NO_TRANSFORMATION =
        (loader, className, classBeingRedefined, protectionDomain, classfileBuffer) -> null;

    /**
     * EclipseLink does not enhance client classes, the classes that merely use the entities of a
     * persistence unit, so there is no such transformer: the specification allows {@code null} for
     * exactly this case.
     */
    @Override
    public ClassTransformer getClientClassTransformer(PersistenceUnitInfo info, Map<?, ?> properties) {
        return null;
    }
}

