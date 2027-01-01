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
//     05/16/2008-1.0M8 Guy Pelletier
//       - 218084: Implement metadata merging functionality between mapping files
//     05/23/2008-1.0M8 Guy Pelletier
//       - 211330: Add attributes-complete support to the EclipseLink-ORM.XML Schema
//     12/10/2008-1.1 Michael O'Brien
//       - 257606: Add orm.xml schema validation true/(false) flag support in persistence.xml
//     01/28/2009-2.0 Guy Pelletier
//       - 248293: JPA 2.0 Element Collections (part 1)
//     03/27/2009-2.0 Guy Pelletier
//       - 241413: JPA 2.0 Add EclipseLink support for Map type attributes
//     03/08/2010-2.1 Guy Pelletier
//       - 303632: Add attribute-type for mapping attributes to EclipseLink-ORM
//     05/14/2010-2.1 Guy Pelletier
//       - 253083: Add support for dynamic persistence using ORM.xml/eclipselink-orm.xml
//     04/01/2011-2.3 Guy Pelletier
//       - 337323: Multi-tenant with shared schema support (part 2)
//     09/20/2011-2.3.1 Guy Pelletier
//       - 357476: Change caching default to ISOLATED for multitenant's using a shared EMF.
//     06/20/2012-2.5 Guy Pelletier
//       - 350487: JPA 2.1 Specification defined support for Stored Procedure Calls
//     10/09/2012-2.5 Guy Pelletier
//       - 374688: JPA 2.1 Converter support
//     08/18/2014-2.5 Jody Grassel (IBM Corporation)
//       - 440802: xml-mapping-metadata-complete does not exclude @Entity annotated entities
//     11/23/2017: Scott Marlow
//       - 414974: allow eclipselink.archive.factory to be specified as an integration property of PersistenceProvider.createContainerEntityManagerFactory(PersistenceUnitInfo, Map)
package org.eclipse.persistence.internal.jpa.metadata;

import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

import jakarta.persistence.EntityListeners;
import jakarta.persistence.NamedNativeStatement;
import jakarta.persistence.NamedStatement;
import jakarta.persistence.QueryHint;
import jakarta.persistence.spi.PersistenceUnitInfo;

import org.eclipse.persistence.descriptors.DescriptorCustomizer;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.exceptions.PersistenceUnitLoadingException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.internal.jpa.EntityManagerFactoryProvider;
import org.eclipse.persistence.internal.jpa.EntityManagerSetupImpl;
import org.eclipse.persistence.internal.jpa.deployment.PersistenceUnitProcessor;
import org.eclipse.persistence.internal.jpa.deployment.PersistenceUnitProcessor.Mode;
import org.eclipse.persistence.internal.jpa.metadata.accessors.MetadataAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.ClassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.ConverterAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EmbeddableAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EntityAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.MappedSuperclassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.PackageAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotation;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAsmFactory;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataFactory;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataFile;
import org.eclipse.persistence.internal.jpa.metadata.converters.StructConverterMetadata;
import org.eclipse.persistence.internal.jpa.metadata.listeners.EntityListenerMetadata;
import org.eclipse.persistence.internal.jpa.metadata.listeners.JPAEntityListenerHolder;
import org.eclipse.persistence.internal.jpa.metadata.listeners.PersistenceUnitListener;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedNativeQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.MethodQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedStoredProcedureQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.SQLResultSetMappingMetadata;
import org.eclipse.persistence.internal.jpa.metadata.xml.XMLEntityMappings;
import org.eclipse.persistence.internal.jpa.metadata.xml.XMLEntityMappingsReader;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.jpa.Archive;
import org.eclipse.persistence.jpa.metadata.MetadataSource;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;

/**
 * INTERNAL:
 * The object/relational metadata processor for the EJB3.0 specification.
 *
 * @author Guy Pelletier
 * @since TopLink EJB 3.0 Reference Implementation
 */
public class MetadataProcessor {
    private static final Pattern VERSIONED_ROOT = Pattern.compile("META-INF/versions/\\d+/$");

    protected ClassLoader m_loader;
    protected MetadataAsmFactory m_factory;
    protected MetadataProject m_project;
    protected AbstractSession m_session;
    protected Map<String, Object> m_predeployProperties;
    protected MetadataProcessor m_compositeProcessor;
    protected Set<MetadataProcessor> m_compositeMemberProcessors;
    protected MetadataSource m_metadataSource;
    private final Map<String, MetadataClass> m_discoveredEntityListeners = new HashMap<>();
    private final Set<String> m_packageDescriptors = new LinkedHashSet<>();
    // Module descriptors of the persistence unit, keyed on the module name.
    private final Map<String, ModuleMetadata> m_moduleDescriptors = new LinkedHashMap<>();

    /**
     * INTERNAL:
     * Empty processor to be used as a composite processor.
     */
    public MetadataProcessor() {}

    /**
     * INTERNAL:
     * Called from EntityManagerSetupImpl. The 'real' EJB 3.0 processing
     * that includes XML and annotations.
     */
    public MetadataProcessor(PersistenceUnitInfo puInfo, AbstractSession session, ClassLoader loader, boolean weaveLazy, boolean weaveEager, boolean weaveFetchGroups, boolean multitenantSharedEmf, boolean multitenantSharedCache, Map<String, Object> predeployProperties, MetadataProcessor compositeProcessor) {
        m_loader = loader;
        m_session = session;
        m_project = new MetadataProject(puInfo, session, weaveLazy, weaveEager, weaveFetchGroups, multitenantSharedEmf, multitenantSharedCache);
        m_predeployProperties = predeployProperties;
        m_compositeProcessor = compositeProcessor;
        if (m_compositeProcessor != null) {
            m_compositeProcessor.addCompositeMemberProcessor(this);
            m_project.setCompositeProcessor(m_compositeProcessor);
        }
    }

    /**
     * INTERNAL:
     * Add containedProcessor to compositeProcessor.
     */
    public void addCompositeMemberProcessor(MetadataProcessor compositeMemberProcessor) {
        if (m_compositeMemberProcessors == null) {
            m_compositeMemberProcessors = new LinkedHashSet<>();
        }
        m_compositeMemberProcessors.add(compositeMemberProcessor);
    }

    /**
     * INTERNAL:
     * Method to place EntityListener's on the descriptors from the given
     * session. This call is made from the EntityManagerSetup deploy call.
     */
    public void addEntityListeners() {
        // Process the listeners for all the class accessors, but before
        // doing so, update the accessors associated class since the loader
        // should have changed changed.
        Set<Module> modules = new HashSet<>();
        m_discoveredEntityListeners.values().forEach(listenerClass -> m_project.addUnitListener(listenerClass.getName()));
        for (EntityAccessor accessor : m_project.getEntityAccessors()) {
            accessor.setJavaClass(accessor.getDescriptor().getJavaClass());
            accessor.processListeners(m_loader);
            for (MetadataClass listenerClass : m_discoveredEntityListeners.values()) {
                addDiscoveredListener(accessor, listenerClass);
            }
            Class<?> entityClass = PrivilegedAccessHelper.callDoPrivilegedWithException(
                    () -> PrivilegedAccessHelper.getClassForName(accessor.getJavaClassName(), false, m_loader),
                    exception -> ValidationException.unableToLoadClass(accessor.getJavaClassName(), exception));
            MetadataClass moduleDescriptor = getModuleDescriptor(entityClass);
            if (moduleDescriptor != null) {
                MetadataAnnotation listeners = moduleDescriptor.getAnnotation(EntityListeners.class.getName());
                if (listeners != null) {
                    addDefaultListeners(accessor, listeners.getAttributeArray("value"));
                }
            } else if (usesLegacyPackageDiscovery() && entityClass.getModule().isNamed()) {
                if (!accessor.isMetadataComplete() && modules.add(entityClass.getModule())) {
                    addModuleStatements(accessor, entityClass.getModule());
                }
                addDefaultAnnotationListeners(accessor, entityClass.getModule().getAnnotation(EntityListeners.class));
            }
            if (entityClass.getPackage() != null && (usesLegacyPackageDiscovery()
                    || m_packageDescriptors.contains(entityClass.getPackageName()))) {
                addDefaultAnnotationListeners(accessor, entityClass.getPackage().getAnnotation(EntityListeners.class));
            }
        }
    }

    /**
     * A listener class that is also declared in an XML mapping file has one set of callback methods.
     * It is not added again to an entity which has the declaration of the mapping file.
     */
    private void addDiscoveredListener(EntityAccessor accessor, MetadataClass listenerClass) {
        String className = listenerClass.getName();
        EntityListenerMetadata listener = null;
        for (EntityListenerMetadata defaultListener : m_project.getDefaultListeners()) {
            if (className.equals(defaultListener.getListenerClassName())) {
                if (!accessor.getDescriptor().getClassDescriptor().getEventManager().excludeDefaultListeners()) {
                    return;
                }
                listener = (EntityListenerMetadata) defaultListener.clone();
            }
        }
        if (hasXMLListener(accessor, className)) {
            return;
        }
        if (listener == null) {
            listener = new EntityListenerMetadata(null, listenerClass, accessor);
        }
        listener.setListenerType(JPAEntityListenerHolder.DISCOVERED_LISTENER);
        listener.process(accessor, m_loader, false);
    }

    /** Whether a mapping file declares the listener on the entity or on a superclass whose listeners apply to it. */
    private static boolean hasXMLListener(EntityAccessor accessor, String className) {
        for (MetadataDescriptor descriptor = accessor.getDescriptor(); descriptor != null;
                descriptor = descriptor.getInheritanceParentDescriptor()) {
            List<MappedSuperclassAccessor> classes = new ArrayList<>();
            classes.add((MappedSuperclassAccessor) descriptor.getClassAccessor());
            if (!descriptor.excludeSuperclassListeners()) {
                classes.addAll(descriptor.getClassAccessor().getMappedSuperclasses());
            }
            for (MappedSuperclassAccessor declaring : classes) {
                if (declaring.getEntityListeners().stream().anyMatch(listener -> className.equals(listener.getListenerClassName()))) {
                    return true;
                }
            }
            if (descriptor.excludeSuperclassListeners()) {
                return false;
            }
        }
        return false;
    }

    private void addDefaultAnnotationListeners(EntityAccessor accessor, EntityListeners annotation) {
        // value() fails for an absent class, so only read it for listeners that apply.
        if (annotation != null && takesDefaultListeners(accessor)) {
            addDefaultListeners(accessor, Arrays.stream(annotation.value()).map(Class::getName).toArray());
        }
    }

    private void addDefaultListeners(EntityAccessor accessor, Object[] listenerClassNames) {
        if (takesDefaultListeners(accessor)) {
            for (Object listenerClassName : listenerClassNames) {
                EntityListenerMetadata listener = new EntityListenerMetadata(null,
                        m_factory.getMetadataClass((String) listenerClassName, false), accessor);
                listener.setListenerType(JPAEntityListenerHolder.PACKAGE_LISTENER);
                listener.process(accessor, m_loader, true);
            }
        }
    }

    /**
     * Returns whether the listeners declared by module and package descriptors apply to the entity.
     * The metadata-complete flag of an entity only covers annotations of that class, but before 4.0
     * it also suppressed these listeners. Excluding default listeners covers subclasses too.
     */
    private boolean takesDefaultListeners(EntityAccessor accessor) {
        if (usesLegacyPackageDiscovery() ? accessor.isMetadataComplete() : m_project.isXMLMappingMetadataComplete()) {
            return false;
        }
        for (MetadataDescriptor descriptor = accessor.getDescriptor(); descriptor != null;
                descriptor = descriptor.getInheritanceParentDescriptor()) {
            if (descriptor.getClassDescriptor().getEventManager().excludeDefaultListeners()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Before 4.0 package and module metadata was inferred from ordinary managed classes.
     * Keep that behavior for older descriptors and legacy SPI implementations.
     */
    private boolean usesLegacyPackageDiscovery() {
        String version = m_project.getPersistenceUnitInfo().getPersistenceXMLSchemaVersion();
        return version == null || version.startsWith("1.") || version.startsWith("2.")
                || version.startsWith("3.");
    }

    /**
     * INTERNAL:
     * Collect persistence-unit callbacks independently of entity descriptors.
     * XML registrations use the same override rules as ordinary listener metadata.
     */
    public List<PersistenceUnitListener> getPersistenceUnitListeners() {
        boolean annotations = !m_project.isXMLMappingMetadataComplete();
        Map<String, PersistenceUnitListener> listeners = new LinkedHashMap<>();
        if (annotations) {
            for (MetadataClass listenerClass : m_discoveredEntityListeners.values()) {
                if (PersistenceUnitListener.hasCallbackAnnotations(listenerClass)) {
                    listeners.put(listenerClass.getName(),
                            new PersistenceUnitListener(listenerClass.getName(), true, List.of(), List.of()));
                }
            }
        }
        Map<String, EntityListenerMetadata> xmlListeners = new LinkedHashMap<>();
        Map<String, Boolean> xmlAnnotations = new HashMap<>();
        Set<String> entities = new HashSet<>();
        Set<String> mappedSuperclasses = new HashSet<>();
        for (XMLEntityMappings mappings : m_project.getEntityMappings()) {
            MetadataFile file = new MetadataFile(mappings);
            if (mappings.getPersistenceUnitMetadata() != null) {
                for (EntityListenerMetadata listener : mappings.getPersistenceUnitMetadata().getDefaultListeners()) {
                    if (listener.getEntityMappings() == null) {
                        listener.initXMLObject(file, mappings);
                    }
                    addPersistenceUnitListener(listener, annotations, xmlListeners, xmlAnnotations);
                }
            }
            List<MappedSuperclassAccessor> classes = new ArrayList<>(mappings.getEntities());
            classes.addAll(mappings.getMappedSuperclasses());
            for (MappedSuperclassAccessor accessor : classes) {
                Set<String> visited = accessor.isEntityAccessor() ? entities : mappedSuperclasses;
                if (!visited.add(mappings.getPackageQualifiedClassName(accessor.getClassName()))) {
                    // XML overrides have been merged into the first accessor.
                    continue;
                }
                for (EntityListenerMetadata listener : accessor.getEntityListeners()) {
                    if (listener.getEntityMappings() == null) {
                        listener.initXMLObject(file, mappings);
                    }
                    addPersistenceUnitListener(listener, annotations && !accessor.isMetadataComplete(),
                            xmlListeners, xmlAnnotations);
                }
            }
        }
        for (Map.Entry<String, EntityListenerMetadata> entry : xmlListeners.entrySet()) {
            PersistenceUnitListener listener = entry.getValue().getPersistenceUnitListener(xmlAnnotations.get(entry.getKey()));
            if (listener == null) {
                listeners.remove(entry.getKey());
            } else {
                listeners.put(entry.getKey(), listener);
            }
        }
        return List.copyOf(listeners.values());
    }

    private void addPersistenceUnitListener(EntityListenerMetadata listener, boolean annotations,
            Map<String, EntityListenerMetadata> listeners, Map<String, Boolean> annotationSettings) {
        String name = listener.getListenerClassName();
        EntityListenerMetadata existing = listeners.get(name);
        if (existing != null && Objects.equals(listener.getPostCreate(), existing.getPostCreate())
                && Objects.equals(listener.getPreClose(), existing.getPreClose())) {
            // A listener referenced by several entities still has one PU definition.
            // Entity-specific callbacks and exclusion flags do not filter PU events.
            annotationSettings.put(name, annotations || annotationSettings.get(name));
        } else if (listener.shouldOverride(existing)) {
            listeners.put(name, listener);
            annotationSettings.put(name, annotations);
        }
    }

    /**
     * INTERNAL:
     * Recreate only lifecycle metadata on a cached-project bootstrap. Do not
     * rebuild descriptors, queries, converters, or the serialized project.
     */
    public List<PersistenceUnitListener> loadPersistenceUnitListeners(boolean throwExceptionOnFail) {
        loadMappingFiles(throwExceptionOnFail);
        initializePersistenceUnitMetadata();
        Map<String, MappedSuperclassAccessor> entities = new HashMap<>();
        Map<String, MappedSuperclassAccessor> mappedSuperclasses = new HashMap<>();
        for (XMLEntityMappings mappings : m_project.getEntityMappings()) {
            mergePersistenceUnitListenerClasses(mappings.getEntities(), mappings, entities);
            mergePersistenceUnitListenerClasses(mappings.getMappedSuperclasses(), mappings, mappedSuperclasses);
        }
        if (!m_project.isXMLMappingMetadataComplete()) {
            Set<String> declaredListeners = PersistenceUnitProcessor.getEntityListenerClassNames(m_project.getPersistenceUnitInfo());
            for (String className : PersistenceUnitProcessor.buildClassSet(m_project.getPersistenceUnitInfo(), m_predeployProperties)) {
                MetadataClass candidate = m_factory.getMetadataClass(className, true);
                if (candidate != null && (declaredListeners.contains(className)
                        || candidate.isAnnotationPresent("jakarta.persistence.EntityListener"))) {
                    m_discoveredEntityListeners.put(className, candidate);
                }
            }
        }
        return getPersistenceUnitListeners();
    }

    private void mergePersistenceUnitListenerClasses(List<? extends MappedSuperclassAccessor> classes,
            XMLEntityMappings mappings, Map<String, MappedSuperclassAccessor> merged) {
        for (MappedSuperclassAccessor accessor : classes) {
            String name = mappings.getPackageQualifiedClassName(accessor.getClassName());
            // Initialize and merge metadata only. Registering these accessors would
            // replace descriptors in the already restored cached project.
            accessor.initXMLObject(m_factory.getMetadataClass(name, false), mappings);
            MappedSuperclassAccessor existing = merged.putIfAbsent(name, accessor);
            if (existing != null) {
                existing.merge(accessor);
            }
        }
    }

    private void initializePersistenceUnitMetadata() {
        m_factory = new MetadataAsmFactory(m_project.getLogger(), m_loader);
        for (XMLEntityMappings entityMappings : m_project.getEntityMappings()) {
            entityMappings.setLoader(m_loader);
            entityMappings.setProject(m_project);
            entityMappings.setMetadataFactory(m_factory);
            entityMappings.processPersistenceUnitMetadata();
        }
    }

    /**
     * INTERNAL:
     * Method to place NamedQueries and NamedNativeQueries on the given session.
     * This call is made from EntityManagerSetup predeployment using metadata only.
     */
    public void addNamedQueries() {
        // This runs during predeployment, before class transformers are registered.
        // Query metadata must not load entity classes here.
        m_project.processQueries();
    }

    /**
     * Find the class files of the module descriptors that belong to the
     * persistence unit. They are read as resources, because reflection would
     * load the classes that the annotations refer to.
     */
    private void loadModuleDescriptors() {
        m_moduleDescriptors.clear();
        Set<String> moduleNames = PersistenceUnitProcessor.getModuleDescriptors(
                m_project.getPersistenceUnitInfo(), m_loader, m_predeployProperties);
        if (moduleNames.isEmpty()) {
            return;
        }
        try {
            // All modules use the same resource name, those of the JDK too.
            Enumeration<URL> urls = m_loader.getResources(PersistenceUnitProcessor.MODULE_DESCRIPTOR);
            while (urls.hasMoreElements() && m_moduleDescriptors.size() < moduleNames.size()) {
                URL url = urls.nextElement();
                URLConnection connection = url.openConnection();
                connection.setUseCaches(false);
                byte[] descriptor;
                try (InputStream stream = connection.getInputStream()) {
                    descriptor = stream.readAllBytes();
                }
                String name = PersistenceUnitProcessor.getModuleName(descriptor);
                if (moduleNames.contains(name) && !m_moduleDescriptors.containsKey(name)) {
                    m_moduleDescriptors.put(name, new ModuleMetadata(
                            m_factory.buildModuleMetadata(name, descriptor), getRoot(url, PersistenceUnitProcessor.MODULE_DESCRIPTOR)));
                }
            }
        } catch (IOException exception) {
            throw PersistenceUnitLoadingException.exceptionSearchingForPersistenceResources(m_loader, exception);
        }
        for (String name : moduleNames) {
            if (!m_moduleDescriptors.containsKey(name)) {
                m_project.getLogger().log(SessionLog.WARNING, MetadataLogger.MODULE_DESCRIPTOR_NOT_FOUND,
                        new Object[] {name});
            }
        }
    }

    /**
     * Return the descriptor of the module that contains the entity, or null if
     * it doesn't belong to the persistence unit. On the class path there is no
     * named module, there the descriptor applies to the classes next to it.
     */
    private MetadataClass getModuleDescriptor(Class<?> entityClass) {
        if (m_moduleDescriptors.isEmpty()) {
            return null;
        }
        if (entityClass.getModule().isNamed()) {
            ModuleMetadata module = m_moduleDescriptors.get(entityClass.getModule().getName());
            return module == null ? null : module.descriptor();
        }
        String resource = entityClass.getName().replace('.', '/') + ".class";
        URL url = m_loader.getResource(resource);
        if (url != null) {
            String root = getRoot(url, resource);
            for (ModuleMetadata module : m_moduleDescriptors.values()) {
                if (module.root().equals(root)) {
                    return module.descriptor();
                }
            }
        }
        return null;
    }

    /**
     * Return the directory or jar that a resource comes from.
     */
    private static String getRoot(URL url, String resource) {
        String location = url.toExternalForm();
        // The URL may be encoded, so go up by the number of path segments.
        int end = location.length();
        for (int segments = resource.split("/").length; segments > 0; segments--) {
            end = location.lastIndexOf('/', end - 1);
        }
        return VERSIONED_ROOT.matcher(location.substring(0, end + 1)).replaceFirst("");
    }

    private record ModuleMetadata(MetadataClass descriptor, String root) {
    }

    private void addModuleStatements(EntityAccessor accessor, Module module) {
        for (NamedStatement statement : module.getAnnotationsByType(NamedStatement.class)) {
            addModuleStatement(new NamedQueryMetadata(statementAnnotation(NamedStatement.class.getName(),
                    statement.name(), statement.statement(), statement.hints()), accessor), accessor);
        }
        for (NamedNativeStatement statement : module.getAnnotationsByType(NamedNativeStatement.class)) {
            addModuleStatement(new NamedNativeQueryMetadata(statementAnnotation(NamedNativeStatement.class.getName(),
                    statement.name(), statement.statement(), statement.hints()), accessor), accessor);
        }
    }

    private void addModuleStatement(NamedQueryMetadata query, EntityAccessor accessor) {
        m_project.addQuery(query);
        if (m_project.getNamedQueries(accessor).stream().anyMatch(registered -> registered == query)) {
            query.process(m_project.getSession());
        }
    }

    private MetadataAnnotation statementAnnotation(String type, String name, String statement, QueryHint[] hints) {
        MetadataAnnotation annotation = new MetadataAnnotation();
        annotation.setName(type);
        annotation.addAttribute("name", name);
        annotation.addAttribute("statement", statement);
        MetadataAnnotation[] metadataHints = new MetadataAnnotation[hints.length];
        for (int index = 0; index < hints.length; index++) {
            MetadataAnnotation hint = new MetadataAnnotation();
            hint.setName(QueryHint.class.getName());
            hint.addAttribute("name", hints[index].name());
            hint.addAttribute("value", hints[index].value());
            metadataHints[index] = hint;
        }
        annotation.addAttribute("hints", metadataHints);
        return annotation;
    }

    /**
     * INTERNAL:
     * The queries, statements and result set mappings of a class which is not an entity or a mapped superclass, or of
     * a package descriptor.
     */
    public static class NamedQueryAccessor extends MetadataAccessor {
        private boolean processed;

        public NamedQueryAccessor(MetadataClass type, MetadataProject project) {
            super(null, type, new MetadataDescriptor(type), project);
        }

        @Override
        protected MetadataAnnotation getAnnotation(String name) {
            return getAccessibleObject().getAnnotation(name);
        }

        @Override
        public boolean isAnnotationPresent(String name) {
            return getAccessibleObject().isAnnotationPresent(name);
        }

        @Override
        public boolean isProcessed() {
            return processed;
        }

        @Override
        public void process() {
            processTypeAnnotations();
            MethodQueryMetadata.process((MetadataClass) getAccessibleObject(), this);
            processed = true;
        }

        /**
         * Add what the annotations of the class itself declare, without the static queries of its methods.
         */
        public void processTypeAnnotations() {
            addQueries(MetadataConstants.JPA_NAMED_QUERY, MetadataConstants.JPA_NAMED_QUERIES, NamedQueryMetadata::new);
            addQueries(MetadataConstants.JPA_NAMED_NATIVE_QUERY, MetadataConstants.JPA_NAMED_NATIVE_QUERIES, NamedNativeQueryMetadata::new);
            addQueries(MetadataConstants.JPA_NAMED_STATEMENT, MetadataConstants.JPA_NAMED_STATEMENTS, NamedQueryMetadata::new);
            addQueries(MetadataConstants.JPA_NAMED_NATIVE_STATEMENT, MetadataConstants.JPA_NAMED_NATIVE_STATEMENTS, NamedNativeQueryMetadata::new);
            addQueries(MetadataConstants.JPA_NAMED_STORED_PROCEDURE_QUERY, MetadataConstants.JPA_NAMED_STORED_PROCEDURE_QUERIES, NamedStoredProcedureQueryMetadata::new);
            getAnnotations(MetadataConstants.JPA_SQL_RESULT_SET_MAPPING, MetadataConstants.JPA_SQL_RESULT_SET_MAPPINGS)
                    .forEach(mapping -> getProject().addSQLResultSetMapping(new SQLResultSetMappingMetadata(mapping, this)));
        }

        private void addQueries(String single, String multiple,
                BiFunction<MetadataAnnotation, MetadataAccessor, NamedQueryMetadata> query) {
            getAnnotations(single, multiple).forEach(annotation -> getProject().addQuery(query.apply(annotation, this)));
        }

        private List<MetadataAnnotation> getAnnotations(String single, String multiple) {
            List<MetadataAnnotation> annotations = new ArrayList<>();
            MetadataAnnotation annotation = getAnnotation(single);
            if (annotation != null) {
                annotations.add(annotation);
            }
            MetadataAnnotation container = getAnnotation(multiple);
            if (container != null) {
                for (Object item : container.getAttributeArray("value")) {
                    annotations.add((MetadataAnnotation) item);
                }
            }
            return annotations;
        }
    }

    /**
     * INTERNAL:
     * During EntityManagerSetup deploy, using the real class loader we must
     * create our dynamic classes.
     */
    public void createDynamicClasses() {
        m_project.createDynamicClasses(m_loader);
    }

    /**
     * INTERNAL:
     * Return compositeProcessor.
     */
    public MetadataProcessor getCompositeProcessor() {
        return m_compositeProcessor;
    }

    /**
     * INTERNAL:
     */
    public MetadataFactory getMetadataFactory() {
        return m_factory;
    }

    /**
     * INTERNAL:
     */
    public MetadataSource getMetadataSource(){
        return m_metadataSource;
    }

    /**
     * INTERNAL:
     * Return the projects of all composite members in the order in which the session broker registers them.
     * For a class in several members the broker uses the last one.
     */
    public List<MetadataProject> getCompositeMemberProjects() {
        return m_compositeMemberProcessors == null ? List.of()
                : m_compositeMemberProcessors.stream().map(MetadataProcessor::getProject).toList();
    }

    /**
     * INTERNAL:
     * Returns projects owned by compositeProcessor minus the passed project.
     */
    public Set<MetadataProject> getPearProjects(MetadataProject project) {
        Set<MetadataProject> pearProjects = new HashSet<>();
        if (m_compositeMemberProcessors != null) {
            for(MetadataProcessor processor : m_compositeMemberProcessors) {
                MetadataProject pearProject = processor.getProject();
                if(pearProject != project) {
                    pearProjects.add(pearProject);
                }
            }
        }
        return pearProjects;
    }

    /**
     * INTERNAL:
     * Return a set of class names for each entity, embeddable and mapped
     * superclass found in the mapping files to be processed by the
     * MetadataProcessor.
     */
    public Set<String> getPersistenceUnitClassSetFromMappingFiles() {
        HashSet<String> classSet = new HashSet<>();

        for (XMLEntityMappings entityMappings : m_project.getEntityMappings()) {
            for (ClassAccessor entity : entityMappings.getEntities()) {
                classSet.add(entityMappings.getPackageQualifiedClassName(entity.getClassName()));
            }

            for (ClassAccessor embeddable : entityMappings.getEmbeddables()) {
                classSet.add(entityMappings.getPackageQualifiedClassName(embeddable.getClassName()));
            }

            for (ClassAccessor mappedSuperclass : entityMappings.getMappedSuperclasses()) {
                classSet.add(entityMappings.getPackageQualifiedClassName(mappedSuperclass.getClassName()));
            }
        }

        return classSet;
    }

    /**
     * INTERNAL:
     */
    public MetadataProject getProject() {
        return m_project;
    }

    /**
     * INTERNAL:
     * Adds a list of StructConverter string names that were defined in the
     * metadata of this project to the native EclipseLink project.
     * <p>
     * These StructConverters can be added to the Project to be processed later
     */
    public void addStructConverterNames() {
        List<String> structConverters = new ArrayList<>();
        for (StructConverterMetadata converter: m_project.getStructConverters()) {
            structConverters.add(converter.getConverterClassName());
        }
        if (!structConverters.isEmpty()) {
            m_session.getProject().setStructConverters(structConverters);
        }
    }

    /**
     * INTERNAL:
     * Handle an exception that occurred while processing ORM xml.
     */
    protected void handleORMException(RuntimeException e, String mappingFile, boolean throwException){
        if (m_session == null) {
            // Metadata processor is mainly used with a session. Java SE
            // bootstrapping uses some functions such as ORM processing without
            // a session. In these cases, it is impossible to get the session
            // to properly handle the exception. As a result we log an error.
            // The same code will be called later in the bootstrapping code
            // and the error will be handled then.
            AbstractSessionLog.getLog().log(SessionLog.WARNING, SessionLog.METADATA, EntityManagerSetupImpl.ERROR_LOADING_XML_FILE, new Object[] {mappingFile, e});
        } else if (!throwException) {
            // fail quietly
            m_session.log(SessionLog.WARNING, SessionLog.METADATA, EntityManagerSetupImpl.ERROR_LOADING_XML_FILE, new Object[] {mappingFile, e});
        } else {
            // fail loudly
            m_session.handleException(e);
        }
    }

    /**
     * INTERNAL:
     * This method is responsible for discovering all the entity classes for
     * this PU and adding corresponding MetadataDescriptor in the
     * MetadataProject.
     * <p>
     * This method will also gather all the weavable classes for this PU.
     * Currently, entity and embeddable classes are weavable.
     * <p>
     * NOTE: The order of processing should not be changed as the steps are
     * dependent on one another.
     */
    protected void initPersistenceUnitClasses() {
        // 1 - Iterate through the classes that are defined in the <mapping>
        // files and add them to the map. This will merge the accessors where
        // necessary.
        HashMap<String, EntityAccessor> entities = new HashMap<>();
        HashMap<String, EmbeddableAccessor> embeddables = new HashMap<>();

        for (XMLEntityMappings entityMappings : m_project.getEntityMappings()) {
            entityMappings.initPersistenceUnitClasses(entities, embeddables);
        }

        // 2 - Iterate through all the XML entities and add them to the project
        // and apply any persistence unit defaults.
        for (EntityAccessor entity : entities.values()) {
            // This will apply global persistence unit defaults.
            m_project.addEntityAccessor(entity);

            // This will override any global settings.
            entity.getEntityMappings().processEntityMappingsDefaults(entity);
        }

        // 3 - Iterate though all the XML embeddables and add them to the
        // project and apply any persistence unit defaults.
        for (EmbeddableAccessor embeddable : embeddables.values()) {
            // This will apply global persistence unit defaults.
            m_project.addEmbeddableAccessor(embeddable);

            // This will override any global settings.
            embeddable.getEntityMappings().processEntityMappingsDefaults(embeddable);
        }

        // Check if the xml-mapping-metadata-complete was declared.  If so, then ignore <class> entries defined
        // in the persistence unit, as by definition only elements declared in ORM XML are to be permitted.
        if (m_project.getPersistenceUnitMetadata() != null && m_project.getPersistenceUnitMetadata().isXMLMappingMetadataComplete()) {
            return;
        }

        // 4 - Iterate through the classes that are referenced from the
        // persistence.xml file.
        PersistenceUnitInfo persistenceUnitInfo = m_project.getPersistenceUnitInfo();

        // Add all the <class> specifications.
        List<String> classNames = new ArrayList<>(persistenceUnitInfo.getManagedClassNames());

        // Add all the <entity-listener> specifications.
        Set<String> declaredListeners = PersistenceUnitProcessor.getEntityListenerClassNames(persistenceUnitInfo);
        classNames.addAll(declaredListeners);

        // Package descriptors form their own persistence-unit membership set.
        // An entity's package or an ORM XML package does not register one in 4.0.
        m_packageDescriptors.clear();
        m_packageDescriptors.addAll(PersistenceUnitProcessor.getPackageDescriptors(
                persistenceUnitInfo, m_loader, m_predeployProperties));
        Set<String> packageNames = new LinkedHashSet<>(m_packageDescriptors);
        boolean legacyPackageDiscovery = usesLegacyPackageDiscovery();
        loadModuleDescriptors();

        // Add all the classes from the <jar> specifications.
        for (URL url : persistenceUnitInfo.getJarFileUrls()) {
            classNames.addAll(PersistenceUnitProcessor.getClassNamesFromURL(url, m_loader, null));
        }

        // Add all the classes off the classpath at the persistence unit root url.
        Set<String> unlistedClasses = Collections.emptySet();
        if (! persistenceUnitInfo.excludeUnlistedClasses()) {
            unlistedClasses = PersistenceUnitProcessor.getClassNamesFromURL(persistenceUnitInfo.getPersistenceUnitRootUrl(), m_loader, m_predeployProperties);
        }

        // 5 - Go through all the class names we found and add those classes
        // that have not yet been added. Be sure to check that the accessor
        // does not already exist since adding an accessor will merge its
        // contents with an existing accessor and we only want that to happen
        // in the XML case. Also, don't add an entity accessor if an embeddable
        // accessor to the same class exists (and vice versa). XML accessors
        // are loaded first, so preserve what we find there.
        Iterator<String> iterator = classNames.iterator();
        boolean unlisted = false;
        while (iterator.hasNext() || !unlisted) {
            if (!iterator.hasNext() && !unlisted) {
                iterator = unlistedClasses.iterator();
                unlisted = true;
            }
            if (iterator.hasNext()) {
                String className = iterator.next();
                int dot = className.lastIndexOf('.');
                String packageName = (dot != -1) ? className.substring(0, dot) : "";
                if (legacyPackageDiscovery) {
                    packageNames.add(packageName);
                }
                if (className.equals("package-info") || className.endsWith(".package-info")
                        || className.equals("module-info") || className.endsWith(".module-info")) {
                    // Descriptors must not become ordinary types or enhancement targets.
                    continue;
                }
                MetadataClass candidateClass = m_factory.getMetadataClass(className, unlisted);
                // JBoss Bug 227630: Do not process a null class whether it was from a
                // NPE or a CNF, a warning or exception is thrown in loadClass()
                if (candidateClass != null) {
                    MappedSuperclassAccessor mappedSuperclass = m_project.getMappedSuperclassAccessor(className);
                    EmbeddableAccessor embeddable = m_project.getEmbeddableAccessor(className);
                    if ((mappedSuperclass == null || !mappedSuperclass.ignoreAnnotations())
                            && (embeddable == null || !embeddable.ignoreAnnotations())
                            && !PersistenceUnitProcessor.isEntity(candidateClass)
                            && !PersistenceUnitProcessor.isMappedSuperclass(candidateClass)
                            && !m_project.hasEntity(candidateClass)) {
                        NamedQueryAccessor accessor = new NamedQueryAccessor(candidateClass, m_project);
                        accessor.process();
                        m_project.addDeclaringAccessor(accessor);
                    }
                    if (declaredListeners.contains(className)
                            || candidateClass.isAnnotationPresent("jakarta.persistence.EntityListener")) {
                        m_discoveredEntityListeners.put(className, candidateClass);
                    }
                    if (PersistenceUnitProcessor.isEntity(candidateClass) && ! m_project.hasEntity(candidateClass) && ! m_project.hasEmbeddable(candidateClass)) {
                        m_project.addEntityAccessor(new EntityAccessor(PersistenceUnitProcessor.getEntityAnnotation(candidateClass), candidateClass, m_project));
                    } else if (PersistenceUnitProcessor.isEmbeddable(candidateClass) && ! m_project.hasEmbeddable(candidateClass) && ! m_project.hasEntity(candidateClass)) {
                        m_project.addEmbeddableAccessor(new EmbeddableAccessor(PersistenceUnitProcessor.getEmbeddableAnnotation(candidateClass), candidateClass, m_project));
                    } else if (PersistenceUnitProcessor.isStaticMetamodelClass(candidateClass)) {
                        m_project.addStaticMetamodelClass(PersistenceUnitProcessor.getStaticMetamodelAnnotation(candidateClass), candidateClass);
                    } else if (PersistenceUnitProcessor.isConverter(candidateClass) && ! m_project.hasConverterAccessor(candidateClass)) {
                        m_project.addConverterAccessor(new ConverterAccessor(PersistenceUnitProcessor.getConverterAnnotation(candidateClass), candidateClass, m_project));
                    } else if (PersistenceUnitProcessor.isMappedSuperclass(candidateClass) && ! m_project.hasMappedSuperclass(candidateClass)) {
                        // ensure mapped superclasses will be added to the metamodel even if they do not have entity subclasses
                        // add the mapped superclass to keep track of it in case it is not processed later (has no subclasses).
                        m_project.addMappedSuperclass(new MappedSuperclassAccessor(
                                PersistenceUnitProcessor.getMappedSuperclassAnnotation(candidateClass),
                                candidateClass, m_project));
                    }
                }
            }
        }
        for (String packageName : packageNames) {
            String descriptorName = packageName.isEmpty() ? "package-info" : packageName + ".package-info";
            MetadataClass metadataPackageInfo = m_factory.getMetadataClass(descriptorName, false);
            //Add to the list only existing package-info.class
            if (metadataPackageInfo.getSuperclassName() != null) {
                m_project.addPackageAccessor(new PackageAccessor(null, metadataPackageInfo, m_project));
                new NamedQueryAccessor(metadataPackageInfo, m_project).process();
            } else if (m_packageDescriptors.contains(packageName)) {
                m_project.getLogger().log(SessionLog.WARNING, MetadataLogger.PACKAGE_DESCRIPTOR_NOT_FOUND,
                        new Object[] {packageName});
            }
        }
        for (ModuleMetadata module : m_moduleDescriptors.values()) {
            new NamedQueryAccessor(module.descriptor(), m_project).process();
        }
    }

    /**
     * INTERNAL:
     * This method is responsible for figuring out list of mapping files to
     * read into XMLEntityMappings objects and store on the project. Note,
     * the order the files are discovered and read is very important so do
     * not change the order of invocation.
     */
    public void loadMappingFiles(boolean throwExceptionOnFail) {
        // Read all the standard XML mapping files first.
        loadStandardMappingFiles(MetadataHelper.JPA_ORM_FILE);

        // Read all the explicitly specified mapping files second.
        loadSpecifiedMappingFiles(throwExceptionOnFail);

        // Read all the standard eclipselink files last (if the user hasn't
        // explicitly excluded them). The eclipselink orm files will be
        // processed last therefore allowing them to override and merge
        // metadata where necessary. Note: we want the eclipselink orm
        // metadata to merge into standard jpa files and not vice versa.
        // Loading them last will ensure this happens.
        Boolean excludeEclipseLinkORM = Boolean.valueOf((String) EntityManagerFactoryProvider.withDefaults(m_project.getPersistenceUnitInfo().getProperties()).get(PersistenceUnitProperties.EXCLUDE_ECLIPSELINK_ORM_FILE));
        if (! excludeEclipseLinkORM) {
            loadStandardMappingFiles(MetadataHelper.ECLIPSELINK_ORM_FILE);
        }

        if (m_metadataSource !=null) {
            XMLEntityMappings entityMappings = m_metadataSource.getEntityMappings(this.m_predeployProperties, m_loader, m_session.getSessionLog());
            if (entityMappings != null) {
                m_project.addEntityMappings(entityMappings);
            }
        }
    }

    /**
     * INTERNAL:
     */
    protected void loadSpecifiedMappingFiles(boolean throwExceptionOnFail) {
        PersistenceUnitInfo puInfo = m_project.getPersistenceUnitInfo();

        for (String mappingFileName : puInfo.getMappingFileNames()) {
            try {
                Enumeration<URL> mappingFileURLs = m_loader.getResources(mappingFileName);

                if (!mappingFileURLs.hasMoreElements()){
                    mappingFileURLs = m_loader.getResources("/./" + mappingFileName);
                }

                if (mappingFileURLs.hasMoreElements()) {
                    URL nextURL = mappingFileURLs.nextElement();
                    if (nextURL == null) {
                        nextURL = mappingFileURLs.nextElement();
                    }

                    if (mappingFileURLs.hasMoreElements()) {
                        // Switched to warning, same file can be on the classpath twice in some deployments,
                        // should not be an error.
                        Throwable throwable = ValidationException.nonUniqueMappingFileName(puInfo.getPersistenceUnitName(), mappingFileName);
                        getSessionLog().logThrowable(SessionLog.FINER, SessionLog.METADATA, throwable);
                    }

                    // Read the document through OX and add it to the project.
                    m_project.addEntityMappings(XMLEntityMappingsReader.read(nextURL, m_loader, EntityManagerFactoryProvider.withDefaults(m_project.getPersistenceUnitInfo().getProperties())));
                } else {
                    //look into referenced jar files
                    loadMappingFiles(null, throwExceptionOnFail);
                }
            } catch (IOException e) {
                handleORMException(PersistenceUnitLoadingException.exceptionLoadingORMXML(mappingFileName, e), mappingFileName, throwExceptionOnFail);
            }
        }
    }

    /**
     * INTERNAL:
     */
    protected void loadStandardMappingFiles(String ormXMLFile) {
        loadMappingFiles(ormXMLFile, false);
    }

    /**
     *
     * @param mappingFile null to load all mapping files referenced from the persistence unit (ie custom.xml),
     *                    specific value to load particular mapping file (ie orm.xml)
     * @param throwExceptionOnFail false to log warning if referenced mapping file is not found,
     *                            true to throw an Exception instead
     */
    private void loadMappingFiles(String mappingFile, boolean throwExceptionOnFail) {
        PersistenceUnitInfo puInfo = m_project.getPersistenceUnitInfo();
        Collection<URL> rootUrls = new HashSet<>(puInfo.getJarFileUrls());
        rootUrls.add(puInfo.getPersistenceUnitRootUrl());
        Set<String> entries = new HashSet<>();

        for (URL rootURL : rootUrls) {
            Archive par = null;
            try {
                par = PersistenceUnitProcessor.getArchiveFactory(m_loader, m_predeployProperties).createArchive(rootURL, null);

                if (par != null) {
                    List<String> mappingFileNames = mappingFile != null? List.of(mappingFile) : puInfo.getMappingFileNames();
                    for (String mappingFileName : mappingFileNames) {
                        getSessionLog().log(SessionLog.FINER, SessionLog.METADATA, "searching_for_default_mapping_file", new Object[] { mappingFileName, rootURL }, true);
                        URL ormURL = par.getEntryAsURL(mappingFileName);

                        if (ormURL != null) {
                            getSessionLog().log(SessionLog.FINER, SessionLog.METADATA, "found_default_mapping_file", new Object[]{ormURL, rootURL}, true);
                            if (!entries.contains(mappingFileName)) {
                                entries.add(mappingFileName);
                            } else {
                                // Switched to warning, same file can be on the classpath twice in some deployments,
                                // should not be an error.
                                Throwable throwable = ValidationException.nonUniqueMappingFileName(puInfo.getPersistenceUnitName(), mappingFileName);
                                getSessionLog().logThrowable(SessionLog.FINER, SessionLog.METADATA, throwable);
                            }

                            // Read the document through OX and add it to the project., pass persistence unit properties for any orm properties set there
                            XMLEntityMappings entityMappings = XMLEntityMappingsReader.read(ormURL, m_loader, EntityManagerFactoryProvider.withDefaults(puInfo.getProperties()));
                            entityMappings.setIsEclipseLinkORMFile(MetadataHelper.ECLIPSELINK_ORM_FILE.equals(mappingFileName));
                            m_project.addEntityMappings(entityMappings);
                        } else {
                            if (mappingFile == null) {
                                handleORMException(ValidationException.mappingFileNotFound(puInfo.getPersistenceUnitName(), mappingFileName), mappingFileName, throwExceptionOnFail);
                            }
                        }
                    }
                }
            } catch (IOException | URISyntaxException e) {
                throw new RuntimeException(e);
            } finally {
                if (par != null) {
                    par.close();
                }
            }
        }
    }

    /**
     * INTERNAL:
     * Return the SessionLog from the Session. If the session is null,
     * return the AbstractSessionLog's SessionLog.
     * @return SessionLog
     */
    protected SessionLog getSessionLog() {
        if (m_session != null) {
            return m_session.getSessionLog();
        } else {
            return AbstractSessionLog.getLog();
        }
    }

    /**
     * INTERNAL:
     * Process the customizer for those entities and embeddables that have one
     * defined. This must be the last thing called on this processor before
     * cleanup.
     */
    public void processCustomizers() {
        for (ClassAccessor classAccessor: m_project.getAccessorsWithCustomizer()) {
            DescriptorCustomizer customizer = (DescriptorCustomizer) MetadataHelper.getClassInstance(classAccessor.getCustomizerClass().getName(), m_loader);

            try {
                customizer.customize(classAccessor.getDescriptor().getClassDescriptor());
            } catch (Exception e) {
                getSessionLog().logThrowable(SessionLog.FINER, SessionLog.METADATA, e);
            }
        }
    }

    /**
     * INTERNAL:
     * Performs the initialization of the persistence unit classes and then
     * processes the xml metadata.
     * Note: Do not change the order of invocation of various methods.
     */
    public void processEntityMappings(PersistenceUnitProcessor.Mode mode) {
        if (mode == PersistenceUnitProcessor.Mode.ALL || mode == PersistenceUnitProcessor.Mode.COMPOSITE_MEMBER_INITIAL) {
            // 1 - Process persistence unit meta data/defaults defined in ORM XML
            // instance documents in the persistence unit. If multiple conflicting
            // persistence unit meta data is found, this call will throw an
            // exception. The meta data we find here will be applied in the
            // initialize call below.
            initializePersistenceUnitMetadata();

            // 2 - Initialize all the persistence unit class with the meta data we
            // processed in step 1.
            initPersistenceUnitClasses();

            // 3 - Now process the entity mappings metadata.
            for (XMLEntityMappings entityMappings : m_project.getEntityMappings()) {
                entityMappings.process();
            }
        }
    }

    /**
     * INTERNAL:
     * Process the ORM metadata on this processors metadata project
     * (representing a single persistence-unit)
     */
    public void processORMMetadata(PersistenceUnitProcessor.Mode mode) {
        if (mode == Mode.ALL || mode == Mode.COMPOSITE_MEMBER_INITIAL) {
            m_project.processStage1();
            m_project.processStage2();
        }

        if (mode != PersistenceUnitProcessor.Mode.COMPOSITE_MEMBER_INITIAL) {
            m_project.processStage3(mode);
        }
    }

    /**
     * INTERNAL:
     * Use this method to set the correct class loader that should be used
     * during processing. Currently, the class loader should only change
     * once, from preDeploy to deploy.
     */
    public void setClassLoader(ClassLoader loader) {
        m_loader = loader;
        m_factory.setLoader(loader);
        // Update the loader on all the entity mappings for this project.
        for (XMLEntityMappings entityMappings : m_project.getEntityMappings()) {
            entityMappings.setLoader(m_loader);
        }
    }

    /**
     * INTERNAL:
     * Use this method to set the MetadataSource class to use for loading
     * extensible mappings
     */
    public void setMetadataSource(MetadataSource source){
        m_metadataSource = source;
    }
}
