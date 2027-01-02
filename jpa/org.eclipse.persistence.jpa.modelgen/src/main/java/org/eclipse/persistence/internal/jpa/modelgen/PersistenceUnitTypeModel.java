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

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;

import jakarta.persistence.Entity;

import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.ClassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EmbeddableAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EntityAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.MappedSuperclassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.mappings.MappingAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.mappings.VersionAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnit;
import org.eclipse.persistence.queries.JPQLTypeModel;

import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_EMBEDDABLE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_ENTITY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_MAPPED_SUPERCLASS;

/**
 * The classes of a persistence unit as the parser of its queries sees them. An incremental build compiles only some of
 * them, then the other ones are read from their class files.
 */
final class PersistenceUnitTypeModel implements JPQLTypeModel {

    private final PersistenceUnit persistenceUnit;
    private final ProcessingEnvironment processingEnv;

    // The classes which are not compiled now. They are not added to the
    // project of the persistence unit, since it would generate their metamodel
    // classes again.
    private final MetadataProject compiledClasses;

    PersistenceUnitTypeModel(PersistenceUnit persistenceUnit, ProcessingEnvironment processingEnv) {
        this.persistenceUnit = persistenceUnit;
        this.processingEnv = processingEnv;
        compiledClasses = persistenceUnit.newProject();
        compiledClasses.setPersistenceUnitMetadata(persistenceUnit.getProject().getPersistenceUnitMetadata());
    }

    @Override
    public String getEntityClassName(String entityName) {
        for (EntityAccessor entity : persistenceUnit.getProject().getEntityAccessors()) {
            if (entityName.equals(entity.getEntityName())) {
                return entity.getJavaClassName();
            }
        }
        String found = null;
        for (TypeElement type : getCompiledEntities()) {
            if (entityName.equals(getEntityName(type))) {
                if (found != null) {
                    // It is not clear which one belongs to the unit.
                    return null;
                }
                found = type.getQualifiedName().toString();
            }
        }
        return found;
    }

    private static String getEntityName(TypeElement type) {
        String name = type.getAnnotation(Entity.class).name();
        return name.isEmpty() ? type.getSimpleName().toString() : name;
    }

    /**
     * Return the entities of the persistence unit which are not compiled now. Nothing lists the classes of the class
     * path, so these are the ones named in persistence.xml, next to the other classes or used by their attributes.
     */
    private Collection<TypeElement> getCompiledEntities() {
        Set<Element> candidates = new LinkedHashSet<>();
        for (String name : persistenceUnit.getManagedClassNames()) {
            candidates.add(getTypeElement(name));
        }
        for (ClassAccessor accessor : getClassAccessors(persistenceUnit.getProject())) {
            TypeElement type = getTypeElement(accessor.getJavaClassName());
            if (type != null) {
                candidates.addAll(processingEnv.getElementUtils().getPackageOf(type).getEnclosedElements());
            }
            for (MappingAccessor mapping : accessor.getDescriptor().getMappingAccessors()) {
                if (mapping.isRelationship()) {
                    candidates.add(getTypeElement(mapping.getReferenceClassName()));
                }
            }
        }
        candidates.remove(null);
        Set<TypeElement> entities = new LinkedHashSet<>();
        addCompiledEntities(candidates, entities, new HashSet<>());
        return entities;
    }

    private void addCompiledEntities(Collection<? extends Element> candidates, Set<TypeElement> entities, Set<TypeElement> visited) {
        for (TypeElement type : ElementFilter.typesIn(candidates)) {
            if (visited.add(type)) {
                if (type.getAnnotation(Entity.class) != null && persistenceUnit.getIncludedClass(type) != null) {
                    entities.add(type);
                }
                addCompiledEntities(type.getEnclosedElements(), entities, visited);
            }
        }
    }

    private static List<ClassAccessor> getClassAccessors(MetadataProject project) {
        List<ClassAccessor> accessors = new ArrayList<>(project.getEntityAccessors());
        accessors.addAll(project.getEmbeddableAccessors());
        accessors.addAll(project.getMappedSuperclasses());
        return accessors;
    }

    @Override
    public Attribute getAttribute(String className, String name) {
        return getAttribute(className, mapping -> mapping.getAttributeName().equals(name), false);
    }

    @Override
    public Attribute getIdAttribute(String className) {
        return getAttribute(className, mapping -> mapping.isId() || mapping.isEmbeddedId(), true);
    }

    @Override
    public Attribute getVersionAttribute(String className) {
        return getAttribute(className, VersionAccessor.class::isInstance, false);
    }

    /**
     * Return the first attribute of the class or its superclasses, so that an attribute replaces the inherited one with
     * the same name.
     * @param unique whether there is no result if several attributes match
     */
    private Attribute getAttribute(String className, Predicate<MappingAccessor> condition, boolean unique) {
        ClassAccessor accessor = getClassAccessor(className);
        if (accessor == null) {
            return null;
        }
        Attribute found = null;
        for (MetadataClass cls = accessor.getJavaClass(); cls != null; cls = cls.getSuperclass()) {
            ClassAccessor declaring = getClassAccessor(cls.getName());
            if (declaring != null) {
                for (MappingAccessor mapping : declaring.getDescriptor().getMappingAccessors()) {
                    if (!mapping.isTransient() && condition.test(mapping)) {
                        if (found != null) {
                            return null;
                        }
                        found = getAttribute(className, cls.getName(), mapping);
                        if (!unique) {
                            return found;
                        }
                    }
                }
            }
        }
        return found;
    }

    private Attribute getAttribute(String className, String declaringClassName, MappingAccessor mapping) {
        MetadataClass type = mapping.getRawClass();
        if (mapping.isBasic()) {
            return new Attribute(isClass(type.getName()) ? type.getName() : getMemberType(className, declaringClassName, mapping), List.of());
        }
        if (mapping.isEmbedded() || mapping.isEmbeddedId() || mapping.isOneToOne() || mapping.isManyToOne()) {
            return new Attribute(mapping.getReferenceClassName(), List.of());
        }
        if (type.isMap()) {
            List<String> generics = mapping.getAnnotatedElement().getGenericType();
            String key = generics != null && generics.size() > 1 ? generics.get(1) : Object.class.getName();
            return new Attribute(type.getName(), List.of(key, mapping.getReferenceClassName()));
        }
        return new Attribute(type.getName(), List.of(mapping.getReferenceClassName()));
    }

    /**
     * Return the type an inherited attribute has in the class, if a type variable of the superclass declares it.
     */
    private String getMemberType(String className, String declaringClassName, MappingAccessor mapping) {
        String typeName = mapping.getRawClass().getName();
        TypeElement type = getTypeElement(className);
        TypeElement declaringType = getTypeElement(declaringClassName);
        if (type == null || declaringType == null) {
            return typeName;
        }
        for (Element member : declaringType.getEnclosedElements()) {
            if (member.getSimpleName().contentEquals(mapping.getAccessibleObjectName())
                    && (member.getKind() == ElementKind.FIELD || member.getKind() == ElementKind.METHOD)) {
                TypeMirror memberType = processingEnv.getTypeUtils().asMemberOf((DeclaredType) type.asType(), member);
                if (memberType instanceof ExecutableType method) {
                    memberType = method.getReturnType();
                }
                if (processingEnv.getTypeUtils().erasure(memberType) instanceof DeclaredType declared) {
                    return ((TypeElement) declared.asElement()).getQualifiedName().toString();
                }
            }
        }
        return typeName;
    }

    /**
     * Return the accessor of an entity, embeddable or mapped superclass, or null.
     */
    private ClassAccessor getClassAccessor(String className) {
        ClassAccessor accessor = getClassAccessor(persistenceUnit.getProject(), className);
        if (accessor != null && accessor.getDescriptor() != null) {
            return accessor;
        }
        accessor = getClassAccessor(compiledClasses, className);
        if (accessor == null) {
            TypeElement type = getTypeElement(className);
            MetadataClass metadataClass = type == null ? null : persistenceUnit.getIncludedClass(type);
            if (metadataClass == null) {
                return null;
            }
            accessor = addCompiledClass(metadataClass);
        }
        if (accessor != null && !accessor.isPreProcessed()) {
            accessor.preProcessForCanonicalModel();
        }
        return accessor;
    }

    private static ClassAccessor getClassAccessor(MetadataProject project, String className) {
        ClassAccessor accessor = project.getEntityAccessor(className);
        if (accessor == null) {
            accessor = project.getEmbeddableAccessor(className);
        }
        return accessor == null ? project.getMappedSuperclassAccessor(className) : accessor;
    }

    private ClassAccessor addCompiledClass(MetadataClass metadataClass) {
        if (metadataClass.isAnnotationPresent(JPA_ENTITY)) {
            EntityAccessor accessor = new EntityAccessor(metadataClass.getAnnotation(JPA_ENTITY), metadataClass, compiledClasses);
            compiledClasses.addEntityAccessor(accessor);
            return accessor;
        }
        if (metadataClass.isAnnotationPresent(JPA_EMBEDDABLE)) {
            EmbeddableAccessor accessor = new EmbeddableAccessor(metadataClass.getAnnotation(JPA_EMBEDDABLE), metadataClass, compiledClasses);
            compiledClasses.addEmbeddableAccessor(accessor);
            return accessor;
        }
        if (metadataClass.isAnnotationPresent(JPA_MAPPED_SUPERCLASS)) {
            MappedSuperclassAccessor accessor = new MappedSuperclassAccessor(
                    metadataClass.getAnnotation(JPA_MAPPED_SUPERCLASS), metadataClass, compiledClasses);
            compiledClasses.addMappedSuperclass(accessor);
            return accessor;
        }
        return null;
    }

    @Override
    public boolean isClass(String className) {
        return getTypeElement(className) != null;
    }

    private TypeElement getTypeElement(String className) {
        return processingEnv.getElementUtils().getTypeElement(className.replace('$', '.'));
    }
}
