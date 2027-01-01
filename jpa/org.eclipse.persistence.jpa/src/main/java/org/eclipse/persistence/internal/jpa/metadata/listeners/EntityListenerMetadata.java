/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     04/02/2009-2.0 Guy Pelletier
//       - 270853: testBeerLifeCycleMethodAnnotationIgnored within xml merge testing need to be relocated
//     01/05/2010-2.1 Guy Pelletier
//       - 211324: Add additional event(s) support to the EclipseLink-ORM.XML Schema
//     04/27/2010-2.1 Guy Pelletier
//       - 309856: MappedSuperclasses from XML are not being initialized properly
//     07/15/2010-2.2 Guy Pelletier
//       -311395 : Multiple lifecycle callback methods for the same lifecycle event
//     12/01/2010-2.2 Guy Pelletier
//       - 331234: xml-mapping-metadata-complete overriden by metadata-complete specification
//     03/24/2011-2.3 Guy Pelletier
//       - 337323: Multi-tenant with shared schema support (part 1)
package org.eclipse.persistence.internal.jpa.metadata.listeners;

import java.lang.reflect.Method;

import java.security.AccessController;
import java.security.PrivilegedActionException;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.eclipse.persistence.descriptors.DescriptorEventListener;

import org.eclipse.persistence.exceptions.ValidationException;

import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.metadata.ORMetadata;

import org.eclipse.persistence.internal.jpa.metadata.accessors.MetadataAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.ClassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EntityAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAccessibleObject;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotation;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataMethod;

import org.eclipse.persistence.internal.jpa.metadata.xml.XMLEntityMappings;

import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.internal.security.PrivilegedClassForName;
import org.eclipse.persistence.internal.security.PrivilegedGetDeclaredMethods;
import org.eclipse.persistence.internal.security.PrivilegedGetMethods;
import org.eclipse.persistence.internal.security.PrivilegedNewInstanceFromClass;

import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_POST_DELETE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_POST_INSERT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_POST_UPSERT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_PRE_DELETE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_PRE_INSERT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_PRE_MERGE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_PRE_UPSERT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_POST_LOAD;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_POST_PERSIST;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_POST_REMOVE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_POST_UPDATE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_PRE_PERSIST;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_PRE_REMOVE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_PRE_UPDATE;

/**
 * A MetadataEntityListener and is placed on the owning entity's descriptor.
 * Callback methods from an EntityListener require a signature on the method.
 * Namely, they must have an Object parameter.
 * <p>
 * Key notes:
 * - any metadata mapped from XML to this class must be compared in the
 *   equals method.
 * - when loading from annotations, the constructor accepts the metadata
 *   accessor this metadata was loaded from. Used it to look up any
 *   'companion' annotation needed for processing.
 * - methods should be preserved in alphabetical order.
 *
 * @author Guy Pelletier
 * @since TopLink 10.1.3/EJB 3.0 Preview
 */
public class EntityListenerMetadata extends ORMetadata implements Cloneable {
    private MetadataClass m_entityListenerClass;

    protected EntityListener m_listener;
    private int m_listenerType;
    private String m_className;
    private ClassLoader m_loader;
    private boolean m_isDefaultListener;
    private List<String> m_postCreate = new ArrayList<>();
    private List<String> m_postDelete = new ArrayList<>();
    private List<String> m_postInsert = new ArrayList<>();
    private List<String> m_postUpsert = new ArrayList<>();
    private List<String> m_preDelete = new ArrayList<>();
    private List<String> m_preClose = new ArrayList<>();
    private List<String> m_preInsert = new ArrayList<>();
    private List<String> m_preMerge = new ArrayList<>();
    private List<String> m_preUpsert = new ArrayList<>();
    private List<String> m_postLoad = new ArrayList<>();
    private List<String> m_postPersist = new ArrayList<>();
    private List<String> m_postRemove = new ArrayList<>();
    private List<String> m_postUpdate = new ArrayList<>();
    private List<String> m_prePersist = new ArrayList<>();
    private List<String> m_preRemove = new ArrayList<>();
    private List<String> m_preUpdate = new ArrayList<>();

    /**
     * INTERNAL:
     * Used for XML loading.
     */
    public EntityListenerMetadata() {
        super("<entity-listener>");
    }

    /**
     * INTERNAL:
     * Used for annotation loading.
     */
    public EntityListenerMetadata(MetadataAnnotation entityListeners, MetadataClass entityListenerClass, MetadataAccessor accessor) {
        super(entityListeners, accessor);

        m_entityListenerClass = entityListenerClass;
    }

    /**
     * INTERNAL:
     * This method should be called when dealing with default listeners.
     */
    @Override
    public Object clone() {
        try {
            return super.clone();
        } catch (CloneNotSupportedException error) {
            throw new InternalError(error.getMessage());
        }
    }

    /**
     * INTERNAL:
     */
    @Override
    public boolean equals(Object objectToCompare) {
        if (objectToCompare instanceof EntityListenerMetadata entityListener) {

            if (! valuesMatch(m_className, entityListener.getClassName())) {
                return false;
            }

            if (! valuesMatch(m_postCreate, entityListener.getPostCreate())
                    || ! valuesMatch(m_preClose, entityListener.getPreClose())) {
                return false;
            }

            if (! valuesMatch(m_postDelete, entityListener.getPostDelete())) {
                return false;
            }

            if (! valuesMatch(m_postInsert, entityListener.getPostInsert())) {
                return false;
            }

            if (! valuesMatch(m_postUpsert, entityListener.getPostUpsert())) {
                return false;
            }

            if (! valuesMatch(m_preDelete, entityListener.getPreDelete())) {
                return false;
            }

            if (! valuesMatch(m_preInsert, entityListener.getPreInsert())) {
                return false;
            }

            if (! valuesMatch(m_preMerge, entityListener.getPreMerge())) {
                return false;
            }

            if (! valuesMatch(m_preUpsert, entityListener.getPreUpsert())) {
                return false;
            }

            if (! valuesMatch(m_postLoad, entityListener.getPostLoad())) {
                return false;
            }

            if (! valuesMatch(m_postPersist, entityListener.getPostPersist())) {
                return false;
            }

            if (! valuesMatch(m_postRemove, entityListener.getPostRemove())) {
                return false;
            }

            if (! valuesMatch(m_postUpdate, entityListener.getPostUpdate())) {
                return false;
            }

            if (! valuesMatch(m_prePersist, entityListener.getPrePersist())) {
                return false;
            }

            if (! valuesMatch(m_preRemove, entityListener.getPreRemove())) {
                return false;
            }

            return valuesMatch(m_preUpdate, entityListener.getPreUpdate());
        }

        return false;
    }

    @Override
    public int hashCode() {
        int result = super.hashCode();
        result = 31 * result + (m_className != null ? m_className.hashCode() : 0);
        result = 31 * result + m_postCreate.hashCode();
        result = 31 * result + m_preClose.hashCode();
        result = 31 * result + m_postDelete.hashCode();
        result = 31 * result + m_postInsert.hashCode();
        result = 31 * result + m_postUpsert.hashCode();
        result = 31 * result + m_preDelete.hashCode();
        result = 31 * result + m_preInsert.hashCode();
        result = 31 * result + m_preMerge.hashCode();
        result = 31 * result + m_preUpsert.hashCode();
        result = 31 * result + m_postLoad.hashCode();
        result = 31 * result + m_postPersist.hashCode();
        result = 31 * result + m_postRemove.hashCode();
        result = 31 * result + m_postUpdate.hashCode();
        result = 31 * result + m_prePersist.hashCode();
        result = 31 * result + m_preRemove.hashCode();
        result = 31 * result + m_preUpdate.hashCode();
        return result;
    }

    /**
     * INTERNAL:
     * Find the callback methods with the given name. On an entity listener the
     * name stands for all overloads that take one parameter. An entity class
     * has one callback method for an event.
     */
    protected Collection<Method> getCallbackMethods(String methodName, Method[] methods) {
        Method method = getMethod(methodName, methods);

        if (method == null) {
            throw ValidationException.invalidCallbackMethod(m_listener.getListenerClass(), methodName);
        }

        if (m_listener instanceof EntityClassListener) {
            return List.of(method);
        }

        // The candidates start with the most general superclass, a subclass
        // replaces a method with the same parameter type.
        Map<Class<?>, Method> overloads = new LinkedHashMap<>();
        for (Method candidate : methods) {
            if (candidate.getName().equals(methodName) && candidate.getParameterCount() == 1 && !candidate.isBridge()
                    && !EntityListener.isMethodOverridden(candidate, m_listener.getListenerClass())) {
                overloads.put(candidate.getParameterTypes()[0], candidate);
            }
        }

        // Without a method that can be a callback, let the validation report the one found.
        return overloads.isEmpty() ? List.of(method) : overloads.values();
    }

    /**
     * INTERNAL:
     * Returns a list of methods from the given class, which can have private,
     * protected, package and public access, AND will also return public
     * methods from superclasses.
     */
    Method[] getCandidateCallbackMethodsForEntityListener() {
        List<Method> candidateMethods = new ArrayList<>();
        List<Class<?>> hierarchy = new ArrayList<>();
        for (Class<?> type = m_listener.getListenerClass(); type != Object.class && type != null;
                type = type.getSuperclass()) {
            hierarchy.add(type);
        }
        Collections.reverse(hierarchy);
        for (Class<?> type : hierarchy) {
            Collections.addAll(candidateMethods, getDeclaredMethods(type));
        }
        return candidateMethods.toArray(new Method[0]);
    }

    /**
     * INTERNAL:
     * Load a class from a given class name.
     */
    Class<?> getClass(MetadataClass metadataClass, ClassLoader loader) {
        String classname = metadataClass.getName();

        try {
            if (PrivilegedAccessHelper.shouldUsePrivilegedAccess()){
                try {
                    return AccessController.doPrivileged(new PrivilegedClassForName<>(classname, true, loader));
                } catch (PrivilegedActionException exception) {
                    throw ValidationException.unableToLoadClass(classname, exception.getException());
                }
            } else {
                return PrivilegedAccessHelper.getClassForName(classname, true, loader);
            }
        } catch (ClassNotFoundException exception) {
            throw ValidationException.unableToLoadClass(classname, exception);
        }
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public String getClassName() {
        return m_className;
    }

    /**
     * INTERNAL:
     * Get the declared methods from a class using the doPriveleged security
     * access. This call returns all methods (private, protected, package and
     * public) on the given class ONLY. It does not traverse the superclasses.
     */
    Method[] getDeclaredMethods(Class<?> cls) {
        if (PrivilegedAccessHelper.shouldUsePrivilegedAccess()) {
            return AccessController.doPrivileged(new PrivilegedGetDeclaredMethods(cls));
        } else {
            return PrivilegedAccessHelper.getDeclaredMethods(cls);
        }
    }

    /**
     * INTERNAL:
     */
    @Override
    public String getIdentifier() {
        return m_className;
    }

    /**
     * INTERNAL:
     */
    protected Object getInstance(Class<?> cls) {
        try {
            if (PrivilegedAccessHelper.shouldUsePrivilegedAccess()){
                try {
                    return AccessController.doPrivileged(new PrivilegedNewInstanceFromClass(cls));
                } catch (PrivilegedActionException exception) {
                    throw ValidationException.errorInstantiatingClass(cls, exception.getException());
                }
            } else {
                return PrivilegedAccessHelper.newInstanceFromClass(cls);
            }
        } catch (IllegalAccessException | InstantiationException exception) {
            throw ValidationException.errorInstantiatingClass(cls, exception);
        }
    }

    /** INTERNAL: The qualified name is available without loading the real class. */
    public String getListenerClassName() {
        return m_entityListenerClass == null ? getFullyQualifiedClassName(m_className) : m_entityListenerClass.getName();
    }

    /**
     * INTERNAL:
     * Find the method in the list where method.getName() == methodName.
     */
    Method getMethod(String methodName, Method[] methods) {
        for (int i = 0; i < methods.length; i++) {
            Method method = methods[i];

            if (method.getName().equals(methodName)) {
                return method;
            }
        }

        return null;
    }

    /**
     * INTERNAL:
     * Get the methods from a class using the doPriveleged security access.
     * This call returns only public methods from the given class and its
     * superclasses.
     */
    Method[] getMethods(Class<?> cls) {
        if (PrivilegedAccessHelper.shouldUsePrivilegedAccess()) {
            return AccessController.doPrivileged(new PrivilegedGetMethods(cls));
        } else {
            return PrivilegedAccessHelper.getMethods(cls);
        }
    }

    /** INTERNAL: Freeze the effective XML and annotation callback declarations. */
    public PersistenceUnitListener getPersistenceUnitListener(boolean annotations) {
        MetadataClass listenerClass = getMetadataClass(getListenerClassName(), false);
        if (m_postCreate.isEmpty() && m_preClose.isEmpty()
                && (!annotations || !PersistenceUnitListener.hasCallbackAnnotations(listenerClass))) {
            return null;
        }
        return new PersistenceUnitListener(listenerClass.getName(), annotations, m_postCreate, m_preClose);
    }

    /** INTERNAL: Used for XML loading. */
    public List<String> getPostCreate() {
        return m_postCreate;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public List<String> getPostLoad() {
        return m_postLoad;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public List<String> getPostPersist() {
        return m_postPersist;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public List<String> getPostRemove() {
        return m_postRemove;
    }

    /**
     * INTERNAL:
     * Used for OX mapping
     */
    public List<String> getPostUpdate() {
        return m_postUpdate;
    }

    /** INTERNAL: Used for XML loading. */
    public List<String> getPreClose() {
        return m_preClose;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public List<String> getPrePersist() {
        return m_prePersist;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public List<String> getPreRemove() {
        return m_preRemove;
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public List<String> getPreUpdate() {
        return m_preUpdate;
    }

    /**
     * INTERNAL:
     */
    @Override
    public void initXMLObject(MetadataAccessibleObject accessibleObject, XMLEntityMappings entityMappings) {
        super.initXMLObject(accessibleObject, entityMappings);

        m_entityListenerClass = initXMLClassName(m_className);
    }

    /**
     * INTERNAL:
     */
    public void setListenerType(int listenerType) {
        m_listenerType = listenerType;
    }

    public void process(ClassAccessor classAccessor, ClassLoader loader, boolean isDefaultListener) {
        // Make sure the entityListenerClass is initialized (default listeners
        // are cloned and m_entityListenerClass may be null)
        if (m_entityListenerClass == null) {
            m_entityListenerClass = getMetadataFactory().getMetadataClass(m_className);
        }
        m_loader = loader;
        m_isDefaultListener = isDefaultListener;
        JPAEntityListenerHolder holder = new JPAEntityListenerHolder();
        holder.setIsDefaultListener(isDefaultListener);
        holder.listenerType = m_listenerType;

        holder.listenerClassName = m_entityListenerClass.getName();

        if (m_entityListenerClass.extendsInterface(DescriptorEventListener.class)) {
            holder.listener = (DescriptorEventListener)getInstance(getClass(m_entityListenerClass, loader));
        } else {
            // Initialize the listener class before processing the callback methods.
            m_listener = new EntityListener(getClass(m_entityListenerClass, loader), getClass(classAccessor.getDescriptorJavaClass(), loader));
            // Process the callback methods defined from XML and annotations.
            processCallbackMethods(getCandidateCallbackMethodsForEntityListener(), classAccessor);
            holder.convertToSerializableMethods(m_listener.getAllEventMethods());
            holder.listener = m_listener;
            m_listener.setOwningSession(getProject().getSession());
        }
        classAccessor.getDescriptor().getClassDescriptor().getEventManager().addEntityListenerHolder(holder);
    }

    /**
     * The metadata-complete flag of an entity covers the annotations of that class, not
     * those of the listeners declared by the persistence unit, its modules and packages.
     */
    private boolean isCallback(MetadataMethod method, String annotation, ClassAccessor classAccessor) {
        if (!(m_listener instanceof EntityClassListener) && !getProject().isXMLMappingMetadataComplete()
                && (m_listenerType != JPAEntityListenerHolder.DECLARED_LISTENER || getProject().isUnitListener(getListenerClassName()))) {
            return method.isAnnotationPresent(annotation);
        }
        return method.isAnnotationPresent(annotation, classAccessor);
    }

    /**
     * Whether an entity the listener applies to can be passed to the method. A listener
     * applies to the class it is declared on and its subclasses, or to all entities.
     */
    private boolean isApplicable(Method method, ClassAccessor classAccessor) {
        if (method.getParameterCount() != 1) {
            return false;
        }
        Class<?> parameter = method.getParameterTypes()[0];
        if (parameter.isAssignableFrom(m_listener.getEntityClass())) {
            return true;
        }
        boolean allEntities = m_isDefaultListener || m_listenerType != JPAEntityListenerHolder.DECLARED_LISTENER;
        if (allEntities && getProject().getEntityAccessor(parameter.getName()) != null) {
            return true;
        }
        Class<?> declaringClass = allEntities ? Object.class : getClass(classAccessor.getJavaClass(), m_loader);
        for (EntityAccessor accessor : getProject().getEntityAccessors()) {
            Class<?> entityClass = getClass(accessor.getJavaClass(), m_loader);
            if (parameter.isAssignableFrom(entityClass) && declaringClass.isAssignableFrom(entityClass)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Find the methods named in XML for an event. An entity listener needs one for an entity it
     * applies to, and has only one for a parameter type, also together with its superclasses.
     */
    private Set<Method> getXMLMethods(List<String> methodNames, Method[] methods, ClassAccessor classAccessor) {
        Set<Method> eventMethods = new LinkedHashSet<>();
        Map<Class<?>, Method> methodsByType = new HashMap<>();
        for (String methodName : methodNames) {
            Collection<Method> namedMethods = getCallbackMethods(methodName, methods);
            if (!(m_listener instanceof EntityClassListener)) {
                if (namedMethods.stream().noneMatch(method -> isApplicable(method, classAccessor))) {
                    Method method = namedMethods.iterator().next();
                    throw ValidationException.invalidEntityListenerCallbackMethodArguments(m_listener.getEntityClass(),
                            method.getParameterCount() == 0 ? null : method.getParameterTypes()[0], m_listener.getListenerClass(), methodName);
                }
                for (Method method : namedMethods) {
                    Method existing = methodsByType.putIfAbsent(method.getParameterTypes()[0], method);
                    if (existing != null && !existing.equals(method)) {
                        throw ValidationException.multipleLifecycleCallbackMethodsForSameLifecycleEvent(
                                m_listener.getListenerClass(), method, existing);
                    }
                }
            }
            eventMethods.addAll(namedMethods);
        }
        return eventMethods;
    }

    /**
     * INTERNAL:
     * Process the callback methods. The XML defined callback methods are
     * always added first, followed by those defined by annotations (only if not
     * already defined in XML).
     */
    protected void processCallbackMethods(Method[] methods, ClassAccessor classAccessor) {
        List<Callback> callbacks = List.of(
                new Callback(JPA_PRE_UPSERT, m_preUpsert, this::setPreUpsert),
                new Callback(JPA_PRE_MERGE, m_preMerge, this::setPreMerge),
                new Callback(JPA_PRE_INSERT, m_preInsert, this::setPreInsert),
                new Callback(JPA_PRE_DELETE, m_preDelete, this::setPreDelete),
                new Callback(JPA_POST_UPSERT, m_postUpsert, this::setPostUpsert),
                new Callback(JPA_POST_INSERT, m_postInsert, this::setPostInsert),
                new Callback(JPA_POST_DELETE, m_postDelete, this::setPostDelete),
                new Callback(JPA_POST_LOAD, m_postLoad, this::setPostLoad),
                new Callback(JPA_POST_PERSIST, m_postPersist, this::setPostPersist),
                new Callback(JPA_POST_REMOVE, m_postRemove, this::setPostRemove),
                new Callback(JPA_POST_UPDATE, m_postUpdate, this::setPostUpdate),
                new Callback(JPA_PRE_PERSIST, m_prePersist, this::setPrePersist),
                new Callback(JPA_PRE_REMOVE, m_preRemove, this::setPreRemove),
                new Callback(JPA_PRE_UPDATE, m_preUpdate, this::setPreUpdate));

        // 1 - Set the XML specified methods first.
        Map<String, Set<Method>> xmlMethods = new HashMap<>();
        for (Callback callback : callbacks) {
            Set<Method> eventMethods = getXMLMethods(callback.methodNames(), methods, classAccessor);
            eventMethods.forEach(callback.register());
            xmlMethods.put(callback.event(), eventMethods);
        }

        // 2 - Set any annotation defined methods second. We should only add
        // add them if they were not overridden in XML.
        for (Method method : methods) {
            if (EntityListener.isMethodOverridden(method, m_listener.getListenerClass())) {
                continue;
            }
            // Bug 495587 - Ignoring bridge methods
            if (!method.isBridge()) {
                MetadataMethod metadataMethod = getMetadataClass(method.getDeclaringClass().getName(), false).getMethod(method.getName(), method.getParameterTypes());
                // Metadata method can be null when dealing with jdk methods: equals, notify, toString, wait etc..
                if (metadataMethod != null) {
                    for (Callback callback : callbacks) {
                        if (isCallback(metadataMethod, callback.event(), classAccessor)
                                && !isOverriddenInXML(callback.event(), method, xmlMethods.get(callback.event()))) {
                            callback.register().accept(method);
                        }
                    }
                }
            }
        }
    }

    /**
     * INTERNAL:
     * An entity listener has one callback method for an event and a parameter
     * type, so XML overrides only the annotated method with the same parameter
     * type, and a warning is logged if they are different methods. An entity
     * class has one callback method for an event.
     */
    private boolean isOverriddenInXML(String event, Method method, Set<Method> xmlMethods) {
        if (m_listener instanceof EntityClassListener) {
            return !xmlMethods.isEmpty();
        }
        for (Method xmlMethod : xmlMethods) {
            if (Arrays.equals(xmlMethod.getParameterTypes(), method.getParameterTypes())) {
                if (!xmlMethod.equals(method) && getProject().addIgnoredCallback(event, method)) {
                    getLogger().logWarningMessage(MetadataLogger.IGNORE_ANNOTATED_CALLBACK, m_listener.getListenerClass().getName(),
                            event, method.getName(), xmlMethod.getName(), method.getParameterTypes()[0].getName());
                }
                return true;
            }
        }
        return false;
    }

    private static List<String> toList(String methodName) {
        return methodName == null ? new ArrayList<>() : new ArrayList<>(List.of(methodName));
    }

    /**
     * An entity lifecycle event, its callback methods named in XML and the way to register a method.
     */
    private record Callback(String event, List<String> methodNames, Consumer<Method> register) {
    }

    /**
     * INTERNAL: Used for XML loading.
     */
    public List<String> getPostDelete() {
        return m_postDelete;
    }

    public void setPostDelete(List<String> methodNames) {
        m_postDelete = methodNames;
    }

    public void setPostDelete(String methodName) {
        m_postDelete = toList(methodName);
    }

    protected void setPostDelete(Method method) {
        m_listener.setPostDeleteMethod(method);
    }

    /**
     * INTERNAL: Used for XML loading.
     */
    public List<String> getPostInsert() {
        return m_postInsert;
    }

    public void setPostInsert(List<String> methodNames) {
        m_postInsert = methodNames;
    }

    public void setPostInsert(String methodName) {
        m_postInsert = toList(methodName);
    }

    protected void setPostInsert(Method method) {
        m_listener.setPostInsertMethod(method);
    }

    /**
     * INTERNAL: Used for XML loading.
     */
    public List<String> getPostUpsert() {
        return m_postUpsert;
    }

    public void setPostUpsert(List<String> methodNames) {
        m_postUpsert = methodNames;
    }

    public void setPostUpsert(String methodName) {
        m_postUpsert = toList(methodName);
    }

    protected void setPostUpsert(Method method) {
        m_listener.setPostUpsertMethod(method);
    }

    /**
     * INTERNAL: Used for XML loading.
     */
    public List<String> getPreDelete() {
        return m_preDelete;
    }

    public void setPreDelete(List<String> methodNames) {
        m_preDelete = methodNames;
    }

    public void setPreDelete(String methodName) {
        m_preDelete = toList(methodName);
    }

    protected void setPreDelete(Method method) {
        m_listener.setPreDeleteMethod(method);
    }

    /**
     * INTERNAL: Used for XML loading.
     */
    public List<String> getPreInsert() {
        return m_preInsert;
    }

    public void setPreInsert(List<String> methodNames) {
        m_preInsert = methodNames;
    }

    public void setPreInsert(String methodName) {
        m_preInsert = toList(methodName);
    }

    protected void setPreInsert(Method method) {
        m_listener.setPreInsertMethod(method);
    }

    /**
     * INTERNAL: Used for XML loading.
     */
    public List<String> getPreMerge() {
        return m_preMerge;
    }

    public void setPreMerge(List<String> methodNames) {
        m_preMerge = methodNames;
    }

    public void setPreMerge(String methodName) {
        m_preMerge = toList(methodName);
    }

    protected void setPreMerge(Method method) {
        m_listener.setPreMergeMethod(method);
    }

    /**
     * INTERNAL: Used for XML loading.
     */
    public List<String> getPreUpsert() {
        return m_preUpsert;
    }

    public void setPreUpsert(List<String> methodNames) {
        m_preUpsert = methodNames;
    }

    public void setPreUpsert(String methodName) {
        m_preUpsert = toList(methodName);
    }

    protected void setPreUpsert(Method method) {
        m_listener.setPreUpsertMethod(method);
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setClassName(String className) {
        m_className = className;
    }

    /** INTERNAL: Used for XML loading. */
    public void setPostCreate(List<String> methodNames) {
        m_postCreate = methodNames;
    }

    /**
     * INTERNAL:
     * Set the post load event method on the listener.
     */
    protected void setPostLoad(Method method) {
        // bug 259404: PostClone is called for all objects when registered with the unitOfWork
        m_listener.setPostLoadMethod(method);
        m_listener.setPostCloneMethod(method);
        m_listener.setPostRefreshMethod(method);
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setPostLoad(List<String> methodNames) {
        m_postLoad = methodNames;
    }

    public void setPostLoad(String methodName) {
        m_postLoad = toList(methodName);
    }

    /**
     * INTERNAL:
     * Set the post persist event method on the listener.
     */
    protected void setPostPersist(Method method) {
        m_listener.setPostPersistMethod(method);
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setPostPersist(List<String> methodNames) {
        m_postPersist = methodNames;
    }

    public void setPostPersist(String methodName) {
        m_postPersist = toList(methodName);
    }

    /**
     * INTERNAL:
     * Set the post remove event method on the listener.
     */
    protected void setPostRemove(Method method) {
        m_listener.setPostRemoveMethod(method);
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setPostRemove(List<String> methodNames) {
        m_postRemove = methodNames;
    }

    public void setPostRemove(String methodName) {
        m_postRemove = toList(methodName);
    }

    /**
     * INTERNAL:
     * * Set the post update event method on the listener.
     */
    protected void setPostUpdate(Method method) {
        m_listener.setPostUpdateMethod(method);
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setPostUpdate(List<String> methodNames) {
        m_postUpdate = methodNames;
    }

    public void setPostUpdate(String methodName) {
        m_postUpdate = toList(methodName);
    }

    /** INTERNAL: Used for XML loading. */
    public void setPreClose(List<String> methodNames) {
        m_preClose = methodNames;
    }

    /**
     * INTERNAL:
     * Set the pre persist event method on the listener.
     */
    protected void setPrePersist(Method method) {
        m_listener.setPrePersistMethod(method);
    }

    /**
     * INTERNAL:
     * Used for OX mapping
     */
    public void setPrePersist(List<String> methodNames) {
        m_prePersist = methodNames;
    }

    public void setPrePersist(String methodName) {
        m_prePersist = toList(methodName);
    }

    /**
     * INTERNAL:
     * Set the pre remove event method on the listener.
     */
    protected void setPreRemove(Method method) {
        m_listener.setPreRemoveMethod(method);
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setPreRemove(List<String> methodNames) {
        m_preRemove = methodNames;
    }

    public void setPreRemove(String methodName) {
        m_preRemove = toList(methodName);
    }

    /**
     * INTERNAL:
     * Set the pre update event method on the listener.
     */
    protected void setPreUpdate(Method method) {
        m_listener.setPreUpdateWithChangesMethod(method);
    }

    /**
     * INTERNAL:
     * Used for OX mapping.
     */
    public void setPreUpdate(List<String> methodNames) {
        m_preUpdate = methodNames;
    }

    public void setPreUpdate(String methodName) {
        m_preUpdate = toList(methodName);
    }
}
