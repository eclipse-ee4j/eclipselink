/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     08/10/2009-2.0 Guy Pelletier
//       - 267391: JPA 2.0 implement/extend/use an APT tooling library for MetaModel API canonical classes
//     06/01/2010-2.1 Guy Pelletier
//       - 315195: Add new property to avoid reading XML during the canonical model generation
//     08/25/2010-2.2 Guy Pelletier
//       - 309445: CannonicalModelProcessor process all files
//     11/23/2010-2.2 Guy Pelletier
//       - 330660: Canonical model generator throws ClassCastException when using package-info.java
//     04/01/2011-2.3 Guy Pelletier
//       - 337323: Multi-tenant with shared schema support (part 2)
//     09/20/2011-2.3.1 Guy Pelletier
//       - 357476: Change caching default to ISOLATED for multitenant's using a shared EMF.
//     02/17/2018-2.7.2 Lukas Jungmann
//       - 531305: Canonical model generator fails to run on JDK9
package org.eclipse.persistence.internal.jpa.modelgen;

import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.DATA_REPOSITORY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_JAKARTA_QUERY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_JAKARTA_STATEMENT;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_NATIVE_QUERY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_NATIVE_STATEMENT;

import java.lang.annotation.Repeatable;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Name;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;

import jakarta.persistence.spi.Discoverable;

import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.MetadataDescriptor;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataFactory;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnit;
import org.eclipse.persistence.internal.jpa.modelgen.visitors.ElementVisitor;
import org.eclipse.persistence.internal.jpa.modelgen.visitors.TypeVisitor;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.server.ServerSession;

/**
 * This metadata factory employs java mirrors to create MetadataClass and is
 * used with the canonical model processor.
 *
 * @author Guy Pelletier
 * @since EclipseLink 1.2
 */
public class MetadataMirrorFactory extends MetadataFactory {
    /** Annotations of the methods which declare a static query or statement. */
    private static final Set<String> STATIC_QUERIES = Set.of(JPA_JAKARTA_QUERY, JPA_JAKARTA_STATEMENT, JPA_NATIVE_QUERY, JPA_NATIVE_STATEMENT);

    private ElementVisitor<MetadataClass, MetadataClass> elementVisitor;

    // Thing to note: persistence units can be reloaded. We do not however
    // reload their associated projects. Once the project is created, it remains
    // around for the lifecycle of the compiler.
    private final Map<String, PersistenceUnit> persistenceUnits;
    private final Map<String, MetadataProject> metadataProjects;

    // This is a map of element/metadata classes built per compile round. This
    // map is cleared for each compile round.
    private final Map<Element, MetadataClass> roundElements;

    // This is a hash set of metadata classes per compile round. This set is
    // cleared for each compile round.
    private final Set<MetadataClass> roundMetadataClasses;

    private ProcessingEnvironment processingEnv;

    /**
     * INTERNAL:
     * The factory is kept as a static object to the persistence unit. The first
     * time the factory is initialized, we will get a full list of root
     * elements. Build MetadataClass for them right away. We don't want to
     * rebuild the factory every time otherwise we lose already built metadata
     * classes and may not be able to rebuild till individual elements are
     * 'touched' or if the project is rebuilt as a whole.
     */
    protected MetadataMirrorFactory(final MetadataLogger logger, final ClassLoader loader) {
        super(logger, loader);
        roundElements = new HashMap<>();
        roundMetadataClasses = new HashSet<>();
        persistenceUnits = new HashMap<>();
        metadataProjects = new HashMap<>();
    }

    /**
     * INTERNAL:
     */
    public void addPersistenceUnit(SEPersistenceUnitInfo puInfo, PersistenceUnit persistenceUnit) {
        persistenceUnits.put(puInfo.getPersistenceUnitName(), persistenceUnit);
    }

    /**
     * INTERNAL:
     * If the metadata class doesn't exist for the given element, we will build
     * one and add it to our map of MetadataClasses before returning it. We keep
     * our own map of metadata classes for each round element for a couple
     * reasons:
     *   1- Most importantly, we use this map to avoid an infinite loop. Once we
     *      kick off the visiting of a class, it snow balls into visiting and
     *      building other classes from the round (referenced from that class).
     *   2- For our own safety we cache metadata class keyed on the element we
     *      built it for. This ensures we are always dealing with the correct
     *      related metadata class.
     *   3- For each round we must update all metadata classes for each round
     *      element.
     */
    public MetadataClass getMetadataClass(Element element) {
        MetadataClass metadataClass = roundElements.get(element);

        if (metadataClass == null) {
            // Only log if logging on finest.
            // As a performance gain, avoid visiting this class if it is not a
            // round element. We must re-visit round elements.
            if (isRoundElement(element)) {
                m_logger.getSession().getSessionLog().log(SessionLog.FINE, SessionLog.PROCESSOR,
                        "Building metadata class for round element: {0}",
                        new Object[] {element}, false);
                metadataClass = new MetadataClass(MetadataMirrorFactory.this, "");
                roundElements.put(element, metadataClass);
                roundMetadataClasses.add(metadataClass);

                // Kick off the visiting of elements.
                element.accept(elementVisitor, metadataClass);

                // The name of the metadata class is a qualified name from a
                // type element. Set this name on the MetadataFactory map. We
                // can't call addMetadataClass till we have visited the class.
                addMetadataClass(metadataClass);
            } else {
                String name = element.toString();
                if (metadataClassExists(name))  {
                    return getMetadataClass(name);
                }
                // So we are not a round element, the outcome is as follows:
                //  - TypeElement or TypeParameterElement in existing class map,
                //    return it.
                //  - TypeElement, and not in the existing class map, return
                //    simple non-visited MetadataClass with only a name/type.
                //  - TypeParameterElement, and not in the existing class map,
                //    visit it to ensure we get the correct generic type set
                //    and return it.
                //  - Everything else, return simple non-visited MetadataClass
                //    with only a name/type from the toString value.
                if (element instanceof TypeElement || element instanceof TypeParameterElement) {
                    if (element instanceof TypeElement) {
                        m_logger.getSession().getSessionLog().log(SessionLog.FINE, SessionLog.PROCESSOR,
                            "Building metadata class for type element: {0}",
                            new Object[] {name}, false);
                        metadataClass = new MetadataClass(MetadataMirrorFactory.this, name);
                        addMetadataClass(metadataClass);
                        element.accept(elementVisitor, metadataClass);
                    } else {
                        // Only thing going to get through at this point are
                        // TypeParameterElements (presumably generic ones). Look
                        // at those further since they 'should' be simple visits.
                        m_logger.getSession().getSessionLog().log(SessionLog.FINE, SessionLog.PROCESSOR,
                            "Building type parameter element:  {0}",
                            new Object[] {name}, false);
                        metadataClass = new MetadataClass(MetadataMirrorFactory.this, name);
                        addMetadataClass(metadataClass);
                        element.accept(elementVisitor, metadataClass);
                    }
                } else {
                    // Array types etc ...
                    metadataClass = getMetadataClass(element.toString());
                }
            }
        }

        return metadataClass;
    }

    @Override
    public MetadataClass getMetadataClass(String className, boolean isLazy) {
        return getMetadataClass(className);
    }

    /**
     * INTERNAL:
     * This assumes that every class that is accessed in the pre-process
     * methods will have a class metadata built for them already. That is,
     * our visitor must visit every class that the pre-process will want to
     * look at. All return types and field types need a metadata class or
     * else kaboom, null pointer!
     */
    @Override
    public MetadataClass getMetadataClass(String className) {
        if (className == null) {
            return null;
        } else {
            if (! metadataClassExists(className)) {
                // By the time this method is called we should have built a
                // MetadataClass for all the model elements (and then some) which
                // are the only classes we really care about. This is acting like a
                // catch all for any jdk classes we didn't visit and just returns a
                // MetadataClass with the same class name.
                MetadataClass metadataClass = new MetadataClass(this, className);

                // A mapping file can also name a class which isn't compiled in
                // this round, or use the binary name of a nested class. Those
                // were not visited yet, or have a different name.
                TypeElement element = metadataClass.isJDK() ? null : getTypeElement(className);
                if (element != null) {
                    return getMetadataClass(element);
                }

                addMetadataClass(metadataClass);
            }

            return getMetadataClasses().get(className);
        }
    }

    /**
     * INTERNAL:
     * Return the element for the given qualified or binary class name, or null
     * if there is no such class.
     */
    public TypeElement getTypeElement(String className) {
        TypeElement element = processingEnv.getElementUtils().getTypeElement(className);
        if (element == null && className.indexOf('$') > 0) {
            element = processingEnv.getElementUtils().getTypeElement(className.replace('$', '.'));
        }
        return element;
    }

    /**
     * INTERNAL:
     * If the adds a new element will build it and add it to our list of
     * MetadataClasses.
     */
    public MetadataClass getMetadataClass(TypeMirror typeMirror) {
        Element element = processingEnv.getTypeUtils().asElement(typeMirror);

        if (element == null) {
            // This case hits when we are passed a TypeMirror of <none>. Not
            // 100% on the whole story here, either way we create a metadata
            // class with that name and carry on. The case also hits when we
            // ask for a metadata class for array types and wildcards.
            return getMetadataClass(TypeVisitor.getName(typeMirror));
        } else {
            return getMetadataClass(element);
        }
    }

    /**
     * INTERNAL:
     * We preserve state from each processor run by holding static references
     * to projects.
     */
    public MetadataProject getMetadataProject(SEPersistenceUnitInfo puInfo) {
        if (! metadataProjects.containsKey(puInfo.getPersistenceUnitName())) {
            AbstractSession session = new ServerSession(new Project(new DatabaseLogin()));
            session.setSessionLog(getLogger().getSession().getSessionLog());
            MetadataProject project = new MetadataProject(puInfo, session, false, false, false, false, false);
            metadataProjects.put(puInfo.getPersistenceUnitName(), project);
            return project;
        } else {
            return metadataProjects.get(puInfo.getPersistenceUnitName());
        }
    }

    /**
     * INTERNAL:
     */
    public Collection<PersistenceUnit> getPersistenceUnits() {
        return persistenceUnits.values();
    }

    /**
     * INTERNAL:
     */
    public ProcessingEnvironment getProcessingEnvironment() {
        return processingEnv;
    }

    /**
     * INTERNAL:
     */
    public Map<Element, MetadataClass> getRoundElements() {
        return roundElements;
    }

    /**
     * INTERNAL:
     * Return true if the annotation makes a class of the persistence unit discoverable.
     */
    static boolean isDiscoverable(TypeElement annotation) {
        // Repeated annotations are in their container, which is not always discoverable itself.
        return annotation.getQualifiedName().contentEquals(DATA_REPOSITORY) || annotation.getAnnotation(Discoverable.class) != null
                || ElementFilter.methodsIn(annotation.getEnclosedElements()).stream().filter(method -> method.getSimpleName().contentEquals("value"))
                        .anyMatch(method -> method.getReturnType() instanceof ArrayType array && array.getComponentType() instanceof DeclaredType type
                                && type.asElement().getAnnotation(Discoverable.class) != null && isContainer(annotation, type.asElement()));
    }

    private static boolean isContainer(TypeElement annotation, Element repeated) {
        // The class of the container is available as an element only.
        return repeated.getAnnotationMirrors().stream().filter(mirror -> ((TypeElement) mirror.getAnnotationType().asElement()).getQualifiedName().contentEquals(Repeatable.class.getName()))
                .flatMap(mirror -> mirror.getElementValues().values().stream())
                .anyMatch(value -> value.getValue() instanceof DeclaredType container && container.asElement().equals(annotation));
    }

    /**
     * INTERNAL:
     * Return true if the type has a metamodel class although it may not be managed. It has a discoverable annotation,
     * or a method which declares a static query or statement.
     */
    public static boolean isEligible(TypeElement element) {
        return getAnnotationTypes(element).anyMatch(MetadataMirrorFactory::isDiscoverable)
                || ElementFilter.methodsIn(element.getEnclosedElements()).stream().flatMap(MetadataMirrorFactory::getAnnotationTypes)
                        .anyMatch(annotation -> STATIC_QUERIES.contains(annotation.getQualifiedName().toString()));
    }

    private static Stream<TypeElement> getAnnotationTypes(Element element) {
        return element.getAnnotationMirrors().stream().map(annotation -> (TypeElement) annotation.getAnnotationType().asElement());
    }

    /**
     * INTERNAL:
     */
    public boolean isRoundElement(Element element) {
        return roundElements.containsKey(element);
    }

    /**
     * INTERNAL:
     */
    public boolean isRoundElement(MetadataClass cls) {
        return roundMetadataClasses.contains(cls);
    }

    @Override
    public boolean isInterface(MetadataClass metadataClass) {
        TypeElement element = processingEnv.getElementUtils().getTypeElement(metadataClass.getName());
        return element != null && element.getKind() == ElementKind.INTERFACE;
    }

    @Override
    public void resolveGenericTypes(MetadataClass child, List<String> genericTypes, MetadataClass parent, MetadataDescriptor descriptor) {
        // Our metadata factory does not and can not resolve the types since
        // we are writing static attributes on our generated class. This
        // factory will use types of "? extends Object". So don't need to
        // resolve anything here. No work is good work!
    }

    private void addRoundElements(TypeElement element) {
        if (element.getKind().isClass() || isEligible(element)) {
            roundElements.put(element, null);
        }
        ElementFilter.typesIn(element.getEnclosedElements()).forEach(this::addRoundElements);
    }

    /**
     * INTERNAL:
     * Our processor will not visit generated elements, there is no need for
     * us to do this.
     */
    public void setEnvironments(ProcessingEnvironment processingEnvironment, RoundEnvironment roundEnvironment) {
        if (processingEnv != processingEnvironment) {
            // The static factory is used for a new compilation. The classes may
            // have changed since the last one, so build them again when they
            // are needed. The visitor belongs to the last compilation as well.
            getMetadataClasses().values().removeIf(cls -> ! cls.isPrimitive() && ! cls.isJDK());
            elementVisitor = new ElementVisitor<>(processingEnvironment);
        }

        processingEnv = processingEnvironment;
        roundElements.clear();
        roundMetadataClasses.clear();

        // Go through the root elements and gather the round elements that
        // we care about. It is crucial to not call getMetadataClass(element)
        // before we gather our list of round elements. Calling this method will
        // trigger the visiting of elements which has a dependency on round
        // elements.
        for (Element element : roundEnvironment.getRootElements()) {
            // Look at only types, a package or a module has no metamodel class.
            if (element.getKind().isClass() || element.getKind().isInterface()) {
                // Don't look at the generated classes. We must look at all the
                // classes and not only those decorated with @Entity,
                // @MappedSuperclass or @Embeddable, since it may be a class
                // defined solely in XML and we want to make sure we look at
                // the changes for those classes as well.
                boolean isGenerated = false;
                List<? extends AnnotationMirror> annotationMirrors = element.getAnnotationMirrors();
                for (AnnotationMirror am : annotationMirrors) {
                    Name qn = ((TypeElement) am.getAnnotationType().asElement()).getQualifiedName();
                    if ("jakarta.annotation.Generated".equals(qn.toString()) || "jakarta.annotation.processing.Generated".equals(qn.toString())) {
                        isGenerated = true;
                        break;
                    }
                }
                if (!isGenerated) {
                    addRoundElements((TypeElement) element);
                }
            }
        }

        // Visit all the round elements now. These may be new elements or
        // existing elements that were changed. We must build or re-build the
        // class metadata for that element to be re-used with new accessors
        // needing to pre-processed.
        for (Element element : roundElements.keySet()) {
            getMetadataClass(element);
        }
    }
}

