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
//     04/27/2010-2.1 Guy Pelletier
//       - 309856: MappedSuperclasses from XML are not being initialized properly
//     06/14/2010-2.2 Guy Pelletier
//       - 264417: Table generation is incorrect for JoinTables in AssociationOverrides
//     08/12/2010-2.2 Guy Pelletier
//       - 298118: canonical metamodel generation with untyped Map throws NPE
//     08/25/2010-2.2 Guy Pelletier
//       - 309445: CannonicalModelProcessor process all files
//     10/18/2010-2.2 Guy Pelletier
//       - 322921: OutOfMemory in annotation processor
//     11/23/2010-2.2 Guy Pelletier
//       - 330660: Canonical model generator throws ClassCastException when using package-info.java
package org.eclipse.persistence.internal.jpa.modelgen;

import java.io.IOException;
import java.io.Writer;
import java.lang.annotation.Repeatable;
import java.lang.constant.ClassDesc;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.FilerException;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.metamodel.StaticMetamodel;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;

import org.eclipse.persistence.Version;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.internal.jpa.metadata.MetadataConstants;
import org.eclipse.persistence.internal.jpa.metadata.MetadataLogger;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.internal.jpa.metadata.accessors.MetadataAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.ClassAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.classes.EntityAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.mappings.MappedKeyMapAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.mappings.MappingAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotatedElement;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.graphs.NamedEntityGraphMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.ColumnResultMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.ConstructorResultMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.EntityResultMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.NamedQueryMetadata;
import org.eclipse.persistence.internal.jpa.metadata.queries.SQLResultSetMappingMetadata;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnit;
import org.eclipse.persistence.internal.jpa.modelgen.objects.PersistenceUnitReader;
import org.eclipse.persistence.internal.jpa.modelgen.visitors.TypeVisitor;
import org.eclipse.persistence.internal.sessions.AbstractSession;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.sessions.DatabaseLogin;
import org.eclipse.persistence.sessions.Project;
import org.eclipse.persistence.sessions.ServerSessionFactory;
import org.eclipse.persistence.sessions.SessionComponentRegistry;

/**
 * The main APT processor to generate the JPA 2.0 Canonical model.
 *
 * @author Guy Pelletier
 * @since EclipseLink 1.2
 */
public class CanonicalModelProcessor extends AbstractProcessor {
    protected enum AttributeType {CollectionAttribute, ListAttribute, MapAttribute, SetAttribute, SingularAttribute,
            BooleanAttribute, ComparableAttribute, NumericAttribute, TemporalAttribute, TextAttribute }
    protected MetadataMirrorFactory nonStaticFactory;
    protected static MetadataMirrorFactory staticFactory;
    private SessionLog log;
    private boolean useStaticFactory;
    private boolean generateComments;
    private boolean generateTimestamp;
    private boolean generateGenerated;
    private boolean isActive;
    private boolean isPersistenceUsed;

    // These are names, because the Persistence API may be missing.
    private static final String DISCOVERABLE = "jakarta.persistence.spi.Discoverable";
    private static final String STATIC_METAMODEL = "jakarta.persistence.metamodel.StaticMetamodel";
    private static final String TYPE_TEMPLATE = "    public static volatile %s<%s> class_;%n";
    private static final String ATTRIBUTE_NAME_TEMPLATE = "    public static final String %s = \"%s\";%n";
    private static final String FIELD_TEMPLATE = "    public static volatile %s %s;%n";
    // The package and the imports at the beginning of a source file. Group 1 is there for an import only.
    private static final Pattern IMPORT = Pattern.compile("\\G(?:[\\s;]++|//.*|/\\*(?s:.*?)\\*/)*+(?:package|(import)(?:\\s+static)?)\\s+([^;]+);");

    //shortcut to enable FINER logging
    private static final Set<String> SUPPORTED_OPTIONS = Set.of(CanonicalModelProperties.CANONICAL_MODEL_PREFIX, CanonicalModelProperties.CANONICAL_MODEL_SUFFIX, CanonicalModelProperties.CANONICAL_MODEL_SUB_PACKAGE, CanonicalModelProperties.CANONICAL_MODEL_LOAD_XML, CanonicalModelProperties.CANONICAL_MODEL_USE_STATIC_FACTORY, CanonicalModelProperties.CANONICAL_MODEL_GENERATE_GENERATED, CanonicalModelProperties.CANONICAL_MODEL_GENERATE_TIMESTAMP, CanonicalModelProperties.CANONICAL_MODEL_GENERATE_COMMENTS, CanonicalModelProperties.CANONICAL_MODEL_PROCESSOR_LOG_LEVEL, CanonicalModelProperties.CANONICAL_MODEL_GLOBAL_LOG_LEVEL, PersistenceUnitProperties.ECLIPSELINK_PERSISTENCE_XML, "verbose");

    /**
     * Default constructor.
     */
    public CanonicalModelProcessor() {
    }

    @Override
    public Set<String> getSupportedAnnotationTypes() {
        // Any annotation can be discoverable. The ones which are not relevant are ignored.
        return Set.of("*");
    }

    @Override
    public Set<String> getSupportedOptions() {
        return SUPPORTED_OPTIONS;
    }

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latest();
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        Map<String, String> options = processingEnv.getOptions();

        log = new MessagerLog(processingEnv.getMessager(), options);
        if (Boolean.parseBoolean(options.get("verbose")) && log.getLevel() > SessionLog.FINER) {
            log.setLevel(SessionLog.FINER);
        }
        AbstractSessionLog.setLog(log);

        // Log processing environment options
        for (Map.Entry<String, String> option : options.entrySet()) {
            log(SessionLog.CONFIG, "Found Option: {0}, with value: {1}",
                    option.getKey(), option.getValue());
        }

        useStaticFactory = Boolean.parseBoolean(CanonicalModelProperties.getOption(
                CanonicalModelProperties.CANONICAL_MODEL_USE_STATIC_FACTORY,
                CanonicalModelProperties.CANONICAL_MODEL_USE_STATIC_FACTORY_DEFAULT,
                options));
        generateGenerated = Boolean.parseBoolean(CanonicalModelProperties.getOption(
                CanonicalModelProperties.CANONICAL_MODEL_GENERATE_GENERATED,
                CanonicalModelProperties.CANONICAL_MODEL_GENERATE_GENERATED_DEFAULT,
                options));
        if (generateGenerated) {
            generateTimestamp = Boolean.parseBoolean(CanonicalModelProperties.getOption(
                CanonicalModelProperties.CANONICAL_MODEL_GENERATE_TIMESTAMP,
                CanonicalModelProperties.CANONICAL_MODEL_GENERATE_TIMESTAMP_DEFAULT,
                options));
            generateComments = Boolean.parseBoolean(CanonicalModelProperties.getOption(
                CanonicalModelProperties.CANONICAL_MODEL_GENERATE_COMMENTS,
                CanonicalModelProperties.CANONICAL_MODEL_GENERATE_COMMENTS_DEFAULT,
                options));
        }
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        // Once there was something to do, the classes of the following rounds are needed too.
        isPersistenceUsed |= annotations.stream().anyMatch(CanonicalModelProcessor::isPersistence);
        isActive |= isPersistenceUsed || annotations.stream().anyMatch(CanonicalModelProcessor::isDiscoverable)
                // The metamodel class of a Jakarta Data repository needs the Persistence API, the repository itself does not.
                && roundEnv.getRootElements().stream().anyMatch(element -> isVisible(STATIC_METAMODEL, element));
        if (!isActive) {
            // No class which needs the Persistence API may be loaded before, a project without it can have the processor on its path.
            return false;
        }
        if (! roundEnv.processingOver() && ! roundEnv.errorRaised()) {
            MetadataMirrorFactory factory = null;
            try {
                if (useStaticFactory) {
                    if (staticFactory == null) {
                        // We must remember some state from one round to another.
                        // In some rounds, the user may only change one class
                        // meaning we only have one root element from the round.
                        // If it is a child class to an existing already generated
                        // parent class we need to know about this class, so the
                        // factory will also hang onto static projects for each
                        // persistence unit. Doing this is going to need careful
                        // cleanup thoughts though. Adding classes ok, but what
                        // about removing some?
                        AbstractSession session = SessionComponentRegistry.global()
                                .get(ServerSessionFactory.class)
                                .create(new Project(new DatabaseLogin()));
                        session.setSessionLog(log);
                        final MetadataLogger logger = new MetadataLogger(session);
                        staticFactory = new MetadataMirrorFactory(logger,
                                Thread.currentThread().getContextClassLoader());
                        log(SessionLog.INFO, "Creating static metadata factory ...");
                    }

                    factory = staticFactory;
                } else {
                    if (nonStaticFactory == null) {
                        AbstractSession session = SessionComponentRegistry.global()
                                .get(ServerSessionFactory.class)
                                .create(new Project(new DatabaseLogin()));
                        session.setSessionLog(log);
                        final MetadataLogger logger = new MetadataLogger(session);
                        nonStaticFactory = new MetadataMirrorFactory(logger,
                                Thread.currentThread().getContextClassLoader());
                        log(SessionLog.INFO, "Creating non-static metadata factory ...");
                    }

                    factory = nonStaticFactory;
                }

                final MetadataLogger logger = factory.getLogger();

                // Step 1 - The factory is passed around so those who want the
                // processing or round env can get it off the factory. This
                // saves us from having to pass around multiple objects.
                factory.setEnvironments(processingEnv, roundEnv);

                // Step 2 - read the persistence xml classes (gives us extra
                // classes and mapping files. From them we get transients and
                // access). Metadata read from XML causes new accessors to be
                // created and override existing ones (causing them to be un-
                // pre-processed. We can never tell what changes in XML so we
                // have to do this.
                final PersistenceUnitReader puReader = new PersistenceUnitReader(logger, processingEnv, isPersistenceUsed);
                puReader.initPersistenceUnits(factory);

                // Step 3 - iterate over all the persistence units and pre-process
                // their classes.
                for (PersistenceUnit persistenceUnit : factory.getPersistenceUnits()) {

                    // Step 3a - add the Entities not defined in XML that are
                    // being compiled.
                    for (Element element : roundEnv.getElementsAnnotatedWith(Entity.class)) {
                        persistenceUnit.addEntityAccessor(element);
                    }

                    // Step 3b - add the Embeddables not defined in XML that are
                    // being compiled.
                    for (Element element : roundEnv.getElementsAnnotatedWith(Embeddable.class)) {
                        persistenceUnit.addEmbeddableAccessor(element);
                    }

                    // Step 3c - add the MappedSuperclasses not defined in XML
                    // that are being compiled.
                    for (Element element : roundEnv.getElementsAnnotatedWith(MappedSuperclass.class)) {
                        persistenceUnit.addMappedSuperclassAccessor(element);
                    }

                    // Step 3d - tell the persistence unit to pre-process itself.
                    persistenceUnit.preProcessForCanonicalModel();
                }

                // Step 4 - We're set, generate the canonical model classes.
                generateCanonicalModelClasses(factory);
            } catch (Exception e) {
                // A missing class may be the reason.
                logMissingClasses(factory);
                log.logThrowable(SessionLog.SEVERE, SessionLog.PROCESSOR, e);
                throw new RuntimeException(e);
            }
        } else if (! roundEnv.errorRaised()) {
            // Check this at the end, another processor may generate the classes.
            logMissingClasses(useStaticFactory ? staticFactory : nonStaticFactory);
        }

        return false; // Don't claim any annotations
    }

    private static boolean isPersistence(TypeElement annotation) {
        String name = annotation.getQualifiedName().toString();
        return name.startsWith(MetadataConstants.JPA_PERSISTENCE_PACKAGE_PREFIX + ".") || name.startsWith("org.eclipse.persistence.annotations.");
    }

    /**
     * INTERNAL:
     * Return true if the annotation makes a class of the persistence unit discoverable.
     */
    static boolean isDiscoverable(TypeElement annotation) {
        // Repeated annotations are in their container, which is not always discoverable itself.
        return annotation.getQualifiedName().contentEquals(MetadataConstants.DATA_REPOSITORY) || hasDiscoverable(annotation)
                || ElementFilter.methodsIn(annotation.getEnclosedElements()).stream().filter(method -> method.getSimpleName().contentEquals("value"))
                        .anyMatch(method -> method.getReturnType() instanceof ArrayType array && array.getComponentType() instanceof DeclaredType type
                                && hasDiscoverable(type.asElement()) && isContainer(annotation, type.asElement()));
    }

    private static boolean hasDiscoverable(Element annotation) {
        return getAnnotationTypes(annotation).anyMatch(type -> type.getQualifiedName().contentEquals(DISCOVERABLE));
    }

    private static boolean isContainer(TypeElement annotation, Element repeated) {
        // The class of the container is available as an element only.
        return repeated.getAnnotationMirrors().stream().filter(mirror -> ((TypeElement) mirror.getAnnotationType().asElement()).getQualifiedName().contentEquals(Repeatable.class.getName()))
                .flatMap(mirror -> mirror.getElementValues().values().stream())
                .anyMatch(value -> value.getValue() instanceof DeclaredType container && container.asElement().equals(annotation));
    }

    static Stream<TypeElement> getAnnotationTypes(Element element) {
        return element.getAnnotationMirrors().stream().map(annotation -> (TypeElement) annotation.getAnnotationType().asElement());
    }

    /**
     * Return true if the class with the given name can be used in the module of the element.
     */
    private boolean isVisible(String className, Element element) {
        Elements elements = processingEnv.getElementUtils();
        ModuleElement module = elements.getModuleOf(element);
        // There are no modules in Java 8.
        return (module == null ? elements.getTypeElement(className) : elements.getTypeElement(module, className)) != null;
    }

    /**
     * INTERNAL:
     * Generate the metamodel class of a top level class. It contains the ones of the nested classes in the same
     * structure, e.g. {@code Outer_.Inner_} for {@code Outer.Inner}.
     *
     * @param units the persistence units of the classes to generate into this file
     * @param allUnits the persistence units of all the classes to generate
     */
    protected void generateCanonicalModelClass(TypeElement element, Map<TypeElement, PersistenceUnit> units,
            Map<TypeElement, PersistenceUnit> allUnits) throws IOException {
        // The outer class may not have a metamodel class itself.
        PersistenceUnit persistenceUnit = getNestedUnit(element, units);
        String qualifiedCanonicalName = getQualifiedCanonicalName(element, persistenceUnit);
        String canonicalpackage = getPackage(qualifiedCanonicalName);

        boolean isNewJava = SourceVersion.RELEASE_8.compareTo(processingEnv.getSourceVersion()) < 0;

        // All the classes of the file share the imports. The simple names of these classes are always used.
        Map<String, String> imports = new HashMap<>(Map.of("Object", "java.lang.Object", "String", "java.lang.String",
                "SuppressWarnings", "java.lang.SuppressWarnings"));
        String generated = isNewJava ? "javax.annotation.processing.Generated" : "jakarta.annotation.Generated";
        // A module does not have to read the one of the annotation.
        boolean isGenerated = generateGenerated && isVisible(generated, element);
        StringBuilder body = new StringBuilder();
        if (isGenerated) {
            imports.put("Generated", generated);
            // Write out the generation annotations.
            String elVersion = "EclipseLink-" + Version.getVersion() + ".v" + Version.getBuildDate() + "-r" + Version.getBuildRevision();
            body.append("@Generated(value=\"");
            if (isNewJava) {
                body.append(CanonicalModelProcessor.class.getName());
            } else {
                body.append(elVersion);
            }
            body.append("\"");
            if (generateTimestamp) {
                Date date = new Date();
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss");
                body.append(", date=\"").append(sdf.format(date)).append("\"");
            }
            if (isNewJava && generateComments) {
                body.append(", comments=\"");
                body.append(elVersion);
                body.append("\"");
            }
            body.append(")");
            body.append(System.lineSeparator());
        }
        writeClass(body, element, units, allUnits, imports, canonicalpackage);

        JavaFileObject file = createSourceFile(qualifiedCanonicalName, element, units);
        if (file == null) {
            return;
        }
        try (Writer writer = file.openWriter()) {

            // Print the package if we have one.
            if (!canonicalpackage.isEmpty()) {
                writer.append("package ").append(canonicalpackage).append(";")
                        .append(System.lineSeparator())
                        .append(System.lineSeparator());
            }

            // Write out the sorted imports, without the same package and the ones every class has. Those are only
            // needed if the package, or a package imported as a whole, may have a class with the same name.
            boolean isPackageImported = imports.values().stream().anyMatch(name -> name.endsWith(".*"));
            for (String typeImport : new TreeSet<>(imports.values())) {
                String typePackage = getPackage(typeImport);
                boolean isImplicit = typePackage.equals(canonicalpackage) || typePackage.equals("java.lang") && !isPackageImported
                        && processingEnv.getElementUtils().getTypeElement(
                                canonicalpackage.isEmpty() ? getName(typeImport) : canonicalpackage + "." + getName(typeImport)) == null;
                if (!isImplicit) {
                    writer.append("import ").append(typeImport).append(";").append(System.lineSeparator());
                }
            }
            writer.append(System.lineSeparator());
            writer.append(body);
            writer.flush();
        }
    }

    /**
     * Create the file of the metamodel class. Return null if there is another class with its name and no class in the
     * file is managed.
     */
    private JavaFileObject createSourceFile(String qualifiedCanonicalName, TypeElement element, Map<TypeElement, PersistenceUnit> units)
            throws IOException {
        try {
            return processingEnv.getFiler().createSourceFile(qualifiedCanonicalName, element);
        } catch (FilerException e) {
            if (units.entrySet().stream().anyMatch(unit -> unit.getValue().containsClass(unit.getKey()))) {
                throw e;
            }
            // The application or another processor can have its own metamodel class for a repository, for example.
            TypeElement existing = processingEnv.getElementUtils().getTypeElement(qualifiedCanonicalName);
            // The one which another processor generates in this round is not known yet.
            log(existing == null || existing.getAnnotation(StaticMetamodel.class) != null ? SessionLog.FINE : SessionLog.WARNING,
                    "The class [{0}] has no generated metamodel class, because there is another class [{1}].", element, qualifiedCanonicalName);
            return null;
        }
    }

    /**
     * Write the metamodel class of the given class and of the classes nested in it. The metamodel class is only
     * a container for the nested ones if the given class has none itself, or if its metamodel class is in another file.
     */
    private void writeClass(StringBuilder body, TypeElement element, Map<TypeElement, PersistenceUnit> units,
            Map<TypeElement, PersistenceUnit> allUnits, Map<String, String> imports, String canonicalpackage) {
        PersistenceUnit persistenceUnit = units.get(element);
        boolean isNested = element.getEnclosingElement() instanceof TypeElement;
        int modifier;
        String canonicalName;
        String parent = null;
        List<String> attributes = new ArrayList<>();

        if (persistenceUnit != null) {
            MetadataAccessor accessor = persistenceUnit.getAccessor(element);
            modifier = accessor.getAccessibleObject().getModifiers();
            canonicalName = getName(getQualifiedCanonicalName(element, persistenceUnit));

            // The model class must be imported if it is nested or the canonical class is generated elsewhere.
            String className = importType(accessor.getAccessibleObjectName(), imports);

            // process accessor to find all necessary imports
            MetadataProject project = accessor.getProject();
            Map<String, String> constants = new HashMap<>();
            Map<String, String> fields = new HashMap<>();
            List<Collection<String>> members = new ArrayList<>();
            // Only a managed class has a type, entity graphs and attributes.
            ClassAccessor managed = accessor instanceof ClassAccessor classAccessor ? classAccessor : null;
            if (managed != null) {
                parent = getParent(managed, isNested, allUnits, imports, canonicalpackage, persistenceUnit);
                members.add(processAccessorType(managed, className, imports));
            }
            MetadataAccessor queries = persistenceUnit.getQueryAccessor(accessor);
            members.add(processNamedQueries(queries.getProject(), queries, constants, fields, element, imports, canonicalpackage));
            if (managed != null) {
                members.add(processNamedGraphs(project, managed, className, constants, fields, element, imports));
            }
            members.add(processNamedSqlResultSets(queries.getProject(), queries, constants, fields, element, imports, canonicalpackage));
            if (managed != null) {
                members.add(processMappings(managed, className, constants, fields, element, imports, canonicalpackage));
            }
            for (Collection<String> processedAttributes : members) {
                if (attributes.addAll(processedAttributes)) {
                    attributes.add(System.lineSeparator());
                }
            }
            body.append("@").append(importType(STATIC_METAMODEL, imports))
                    .append("(").append(className).append(".class)").append(System.lineSeparator());
        } else {
            modifier = 0;
            canonicalName = getName(getQualifiedCanonicalName(element, getNestedUnit(element, units)));
        }

        if (isPublic(element, units)) {
            modifier = modifier & ~java.lang.reflect.Modifier.PROTECTED | java.lang.reflect.Modifier.PUBLIC;
        }
        if (isNested) {
            modifier |= java.lang.reflect.Modifier.STATIC;
        } else {
            body.append("@SuppressWarnings({\"rawtypes\", \"deprecation\"})").append(System.lineSeparator());
        }
        body.append(modifier == 0 ? "" : java.lang.reflect.Modifier.toString(modifier) + " ").append("class ").append(canonicalName);

        if (parent != null) {
            body.append(" extends ").append(parent);
        }
        body.append(" {").append(System.lineSeparator()).append(System.lineSeparator());

        // Go through the attributes and write them out.
        attributes.forEach(body::append);

        for (TypeElement nested : ElementFilter.typesIn(element.getEnclosedElements())) {
            if (getNestedUnit(nested, units) != null) {
                StringBuilder nestedBody = new StringBuilder();
                writeClass(nestedBody, nested, units, allUnits, imports, canonicalpackage);
                // Indent all the lines except of the empty ones.
                body.append(nestedBody.toString().replaceAll("(?m)^(?=.)", "    "))
                        .append(System.lineSeparator()).append(System.lineSeparator());
            }
        }

        body.append("}");
    }

    /**
     * Return the persistence unit of the class, or of the first class nested in it which has one, or null.
     */
    private static PersistenceUnit getNestedUnit(TypeElement element, Map<TypeElement, PersistenceUnit> units) {
        PersistenceUnit persistenceUnit = units.get(element);
        Iterator<TypeElement> nested = ElementFilter.typesIn(element.getEnclosedElements()).iterator();
        while (persistenceUnit == null && nested.hasNext()) {
            persistenceUnit = getNestedUnit(nested.next(), units);
        }
        return persistenceUnit;
    }

    /**
     * Return true if the metamodel class of the class must be public. A subclass in another package can inherit from
     * a protected nested class, even if the outer class is not public. The metamodel class of the subclass can extend
     * the one of its superclass only if that one and the ones around it are public.
     */
    private static boolean isPublic(TypeElement element, Map<TypeElement, PersistenceUnit> units) {
        return element.getModifiers().contains(Modifier.PUBLIC) || element.getModifiers().contains(Modifier.PROTECTED)
                || ElementFilter.typesIn(element.getEnclosedElements()).stream()
                        .anyMatch(nested -> getNestedUnit(nested, units) != null && isPublic(nested, units));
    }

    /**
     * Return the metamodel class of the managed superclass, or null if there is none.
     */
    private String getParent(ClassAccessor accessor, boolean isNested, Map<TypeElement, PersistenceUnit> allUnits,
            Map<String, String> imports, String canonicalpackage, PersistenceUnit persistenceUnit) {
        MetadataClass parentCls = accessor.getJavaClass().getSuperclass();
        MetadataProject project = accessor.getProject();

        if (project.hasEntity(parentCls) || project.hasEmbeddable(parentCls) || project.hasMappedSuperclass(parentCls)) {
            TypeElement element = ((MetadataMirrorFactory) accessor.getMetadataFactory()).getTypeElement(parentCls.getName());
            boolean isParentNested = element != null && element.getEnclosingElement() instanceof TypeElement;
            String qualifiedName = element == null ? persistenceUnit.getQualifiedCanonicalName(parentCls.getName())
                    : getQualifiedCanonicalName(element, allUnits.getOrDefault(element, persistenceUnit));
            if (allUnits.containsKey(element)) {
                String parentPackage = getPackage(getQualifiedCanonicalName(getTopLevelClass(element), allUnits.get(element)));
                if (!parentPackage.equals(canonicalpackage) && !isPublic(element, Map.of())) {
                    return null;
                }
            } else {
                // The parent may not be compiled in this round, or it is private.
                TypeElement parent = processingEnv.getElementUtils().getTypeElement(qualifiedName);
                if (parent == null || !isAccessible(parent, canonicalpackage)) {
                    return null;
                }
            }
            if (isNested || isParentNested) {
                // The simple name of a nested class may have another meaning here.
                return qualifiedName;
            }
            return getPackage(qualifiedName).equals(canonicalpackage) ? getName(qualifiedName) : importType(qualifiedName, imports);
        }
        return null;
    }

    /**
     * INTERNAL:
     */
    protected void generateCanonicalModelClasses(MetadataMirrorFactory factory) throws IOException {
        Map<TypeElement, PersistenceUnit> allUnits = new HashMap<>();
        // The persistence units may have different names or packages for the metamodel classes of the same outer class.
        Map<String, Map<TypeElement, PersistenceUnit>> files = new LinkedHashMap<>();

        for (Map.Entry<Element, MetadataClass> entry : factory.getRoundElements().entrySet()) {
            TypeElement roundElement = (TypeElement) entry.getKey();
            MetadataClass roundClass = entry.getValue();

            // The class may be managed in another persistence unit than the first one which contains it.
            // A type which is not managed may be in a module which cannot read the Persistence API.
            PersistenceUnit persistenceUnit = Stream.<Predicate<PersistenceUnit>>of(unit -> unit.containsClass(roundClass),
                    unit -> unit.containsEligibleClass(roundElement) && isVisible(STATIC_METAMODEL, roundElement))
                    .flatMap(condition -> factory.getPersistenceUnits().stream().filter(condition)).findFirst().orElse(null);
            if (persistenceUnit != null) {
                String file = getQualifiedCanonicalName(getTopLevelClass(roundElement), persistenceUnit);
                String canonicalpackage = getPackage(file);
                if (isAccessible(roundElement, canonicalpackage)) {
                    allUnits.put(roundElement, persistenceUnit);
                    files.computeIfAbsent(file, name -> new HashMap<>()).put(roundElement, persistenceUnit);
                } else if (isAccessible(roundElement, getPackageName(roundElement))) {
                    processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING, ("The class [%s] has no metamodel class,"
                            + " because it is not accessible from the package [%s] of the metamodel classes.").formatted(roundElement, canonicalpackage), roundElement);
                } else {
                    log(SessionLog.FINE, "No metamodel class for the private class: {0}", roundClass.getName());
                }
            }
        }

        for (Map.Entry<String, Map<TypeElement, PersistenceUnit>> file : files.entrySet()) {
            log(SessionLog.FINEST, "Generating class: {0}", file.getKey());
            generateCanonicalModelClass(getTopLevelClass(file.getValue().keySet().iterator().next()), file.getValue(), allUnits);
        }
    }

    private static TypeElement getTopLevelClass(TypeElement element) {
        return element.getEnclosingElement() instanceof TypeElement outer ? getTopLevelClass(outer) : element;
    }

    /**
     * Return true if a class in the given package can refer to the given class.
     */
    private boolean isAccessible(TypeElement element, String packageName) {
        String elementPackage = getPackageName(element);
        if (elementPackage.equals(packageName)) {
            return !element.getModifiers().contains(Modifier.PRIVATE)
                    && (!(element.getEnclosingElement() instanceof TypeElement outer) || isAccessible(outer, packageName));
        }
        // Nothing can be imported from the unnamed package.
        return !elementPackage.isEmpty() && element.getModifiers().contains(Modifier.PUBLIC)
                && (!(element.getEnclosingElement() instanceof TypeElement outer) || isAccessible(outer, packageName));
    }

    private String getPackageName(TypeElement element) {
        return processingEnv.getElementUtils().getPackageOf(element).getQualifiedName().toString();
    }

    private static String getQualifiedCanonicalName(TypeElement element, PersistenceUnit persistenceUnit) {
        String name = persistenceUnit.getQualifiedCanonicalName(element.getQualifiedName().toString());
        return element.getEnclosingElement() instanceof TypeElement outer
                ? getQualifiedCanonicalName(outer, persistenceUnit) + name.substring(name.lastIndexOf('.')) : name;
    }

    /**
     * INTERNAL:
     */
    protected String getBoxedType(MetadataAnnotatedElement annotatedElement, MetadataClass rawClass) {
        PrimitiveType primitiveType = (PrimitiveType) annotatedElement.getPrimitiveType();
        if (primitiveType != null) {
            return processingEnv.getTypeUtils().boxedClass(primitiveType).toString();
        }

        String type = annotatedElement.getType();
        return (type == null) ? rawClass.getType() : type;
    }

    /**
     * INTERNAL:
     */
    protected String getName(String qualifiedName) {
        if (qualifiedName.indexOf('.') > -1) {
            return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
        }

        return qualifiedName;
    }

    /**
     * INTERNAL:
     */
    protected String getPackage(String qualifiedName) {
        if (qualifiedName.indexOf('.') > -1) {
            return qualifiedName.substring(0, qualifiedName.lastIndexOf('.'));
        }

        return "";
    }

    /**
     * Return the given name with an underscore in place of each character which is not allowed in a Java identifier.
     * It always follows an underscore, so the first character may be a digit.
     */
    private String toJavaIdentifier(String s) {
        StringBuilder sb = new StringBuilder();
        s.codePoints().map(c -> Character.isJavaIdentifierPart(c) ? c : '_').forEach(sb::appendCodePoint);
        return sb.toString();
    }

    /**
     * Add the constant for a name. The names of a class must have different constants, e.g. userId and userID do not.
     *
     * @param constants names of the class by constant
     * @param fields descriptions of the elements of the class by field
     * @return false if another name has the same constant
     */
    private boolean addNameConstant(Set<String> attributes, String prefix, String name, Map<String, String> constants,
            Map<String, String> fields, Element element) {
        String constant = prefix + toUpperCase(name);
        String other = constants.putIfAbsent(constant, name);
        if (other != null) {
            if (!other.equals(name)) {
                processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, ("The names [%s] and [%s] in the class [%s] have the same constant [%s]"
                        + " in the metamodel class. Rename one of them.").formatted(other, name, element, constant), element);
                return false;
            }
        } else if (constant.equals(name)) {
            // Only an attribute like ID, the other constants have a prefix.
            processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING, ("The attribute [%s] in the class [%s] has no name constant"
                    + " in the metamodel class, because the constant would have the same name as the attribute.").formatted(name, element), element);
        } else if (fields.containsKey(constant)) {
            // The constant for an attribute _name is _NAME, like the field for a result set mapping NAME.
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, ("The %s and the name constant of the attribute [%s] in the class [%s]"
                    + " have the same field [%s] in the metamodel class. Rename one of them.").formatted(fields.get(constant), name, element, constant), element);
            return false;
        } else {
            attributes.add(ATTRIBUTE_NAME_TEMPLATE.formatted(constant, name));
        }
        return true;
    }

    /**
     * Add the field for an attribute or a named element. Different names can lead to the same field, and so can the
     * same name for an entity graph and a result set mapping.
     *
     * @param description the element, as in "named query [findAll]"
     * @param fields descriptions of the elements of the class by field
     */
    private void addField(Set<String> attributes, String type, String field, String description, Map<String, String> fields, Element element) {
        String other = fields.putIfAbsent(field, description);
        if (other == null) {
            attributes.add(FIELD_TEMPLATE.formatted(type, field));
        } else {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, ("The %s and the %s in the class [%s] have the same field [%s]"
                    + " in the metamodel class. Rename one of them.").formatted(other, description, element, field), element);
        }
    }

    /**
     * Return the given name as the Jakarta Persistence specification defines it for a constant: in upper case,
     * with an underscore between a lower case and an upper case letter, and in place of a character which is
     * not allowed in a Java identifier.
     */
    private String toUpperCase(String s) {
        StringBuilder sb = new StringBuilder();
        int[] characters = s.codePoints().toArray();
        for (int i = 0; i < characters.length; i++) {
            if (Character.isJavaIdentifierPart(characters[i])) {
                sb.appendCodePoint(Character.toUpperCase(characters[i]));
                if (Character.isLowerCase(characters[i]) && i + 1 < characters.length && Character.isUpperCase(characters[i + 1])) {
                    sb.append('_');
                }
            } else {
                sb.append('_');
            }
        }
        return sb.toString();
    }

    /**
     * Return the name to use for a class, which is the simple one if it can be imported.
     */
    private String importType(String type, Map<String, String> imports) {
        String shortClassName = getName(type);
        TypeElement element = processingEnv.getElementUtils().getTypeElement(type);
        if (element != null && element.getEnclosingElement() instanceof TypeElement
                && processingEnv.getElementUtils().getPackageOf(element).isUnnamed()) {
            // Nothing can be imported from the unnamed package.
            return type;
        }
        String other = imports.putIfAbsent(shortClassName, type);
        return other == null || other.equals(type) ? shortClassName : type;
    }

    /**
     * INTERNAL: This method will hack off any package qualification. It will
     * add that type to the import list unless the list has another type with the
     * same simple name. A type which the canonical class can not refer to is
     * replaced by a wildcard. This method also trims the type from leading and
     * trailing white spaces.
     */
    protected String getUnqualifiedType(String type, Map<String, String> imports, String canonicalpackage, Element element) {
        // Remove any leading and trailing white spaces.
        type = type.trim();

        if (type.equals("void")) {
            // This case hits when the user defines something like:
            // @BasicCollection public Collection responsibilities;
            return TypeVisitor.GENERIC_TYPE;
        } else if (type.startsWith("[")) {
            return getUnqualifiedArrayType(type, imports, canonicalpackage, element);
        } else if (type.indexOf('<') > -1) {
            // Type arguments are not used, they may be nested.
            return getUnqualifiedType(type.replaceAll("<[^<>]*>", ""), imports, canonicalpackage, element);
        } else if (type.startsWith("? ")) {
            // Only the bound is imported.
            String bound = type.substring(type.indexOf(' ', 2) + 1);
            String unqualifiedBound = getUnqualifiedType(bound, imports, canonicalpackage, element);
            return unqualifiedBound.startsWith("?") ? TypeVisitor.GENERIC_TYPE : type.substring(0, type.length() - bound.length()) + unqualifiedBound;
        } else if (type.endsWith("[]")) {
            // Only the component type is imported.
            String component = type.substring(0, type.length() - 2);
            return (isUnknown(component) ? getUnknownType(component, imports, canonicalpackage, element)
                    : getUnqualifiedType(component, imports, canonicalpackage, element)) + "[]";
        } else {
            TypeElement typeElement = processingEnv.getElementUtils().getTypeElement(type);
            if (typeElement == null) {
                // Convert any $ (enums, inner classes to valid dot notation for import statement)
                // org.eclipse.persistence.testing.models.jpa.xml.advanced.ShovelSections$MaterialType
                // It is a part of the name if there is such a class.
                type = type.replace("$", ".");
                typeElement = processingEnv.getElementUtils().getTypeElement(type);
            }
            if (typeElement != null) {
                if (!isAccessible(typeElement, canonicalpackage)) {
                    return TypeVisitor.GENERIC_TYPE;
                }
                // The Eclipse compiler finds a nested class by its binary name too.
                type = typeElement.getQualifiedName().toString();
            }
            if (type.indexOf('.') > -1) {
                return importType(type, imports);
            } else if (typeElement == null) {
                return type;
            }
            // A class of the unnamed package has no other name to use if the simple one has another meaning.
            String other = imports.putIfAbsent(type, type);
            return other == null || other.equals(type) ? type : TypeVisitor.GENERIC_TYPE;
        }
    }

    /**
     * Return the type for the binary name of an array, e.g. [B or [Ljava.lang.String; from a mapping file.
     */
    private String getUnqualifiedArrayType(String type, Map<String, String> imports, String canonicalpackage, Element element) {
        String component = getComponentName(type);
        if (component == null) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, ("The mappings of the class [%s] use the type \"%s\","
                    + " which is not a valid class name.").formatted(element, type), element);
            return "Object";
        }
        return getUnqualifiedType(component + "[]".repeat(type.lastIndexOf('[') + 1), imports, canonicalpackage, element);
    }

    /**
     * Return the name of the innermost component type of an array with the given binary name, or null if the name is not valid.
     */
    private static String getComponentName(String arrayName) {
        String component = arrayName.substring(arrayName.lastIndexOf('[') + 1);
        if (component.startsWith("L") && component.endsWith(";")) {
            String name = component.substring(1, component.length() - 1);
            return SourceVersion.isName(name) ? name : null;
        }
        return component.length() == 1 && "BCDFIJSZ".contains(component) ? ClassDesc.ofDescriptor(component).displayName() : null;
    }

    /**
     * Return true if there is no such class, at least not yet.
     */
    private boolean isUnknown(String type) {
        // The name of a primitive type is a keyword.
        return SourceVersion.isName(type) && processingEnv.getElementUtils().getTypeElement(type) == null
                && processingEnv.getElementUtils().getTypeElement(type.replace("$", ".")) == null;
    }

    /**
     * Return the name to use for a class which is not known, another processor may generate it later. The compiler
     * may only know the name from the source of the model class, so it must have the same meaning in the metamodel class.
     */
    private String getUnknownType(String type, Map<String, String> imports, String canonicalpackage, Element element) {
        List<String> sourceImports = getSourceImports(element);
        if (sourceImports == null) {
            return "Object";
        }
        String firstName = type.indexOf('.') > -1 ? type.substring(0, type.indexOf('.')) : type;
        for (String sourceImport : sourceImports) {
            if (type.equals(sourceImport) || type.startsWith(sourceImport + ".")) {
                return importType(sourceImport, imports) + type.substring(sourceImport.length());
            } else if (firstName.equals(getName(sourceImport))) {
                return importType(sourceImport, imports) + type.substring(firstName.length());
            }
        }
        if (firstName.equals(type) && !canonicalpackage.equals(processingEnv.getElementUtils().getPackageOf(element).getQualifiedName().toString())) {
            // It may not be accessible from the package of the metamodel class.
            return "Object";
        }
        // The name is reserved, so that no other class is imported with it. A class of the same package is not imported.
        String reserved = canonicalpackage.isEmpty() ? firstName : canonicalpackage + "." + firstName;
        String other = imports.putIfAbsent(firstName, reserved);
        if (other != null && !other.equals(reserved)) {
            return "Object";
        }
        // The class may be in one of these packages instead.
        sourceImports.stream().filter(name -> name.endsWith(".*")).forEach(name -> imports.put(name, name));
        return type;
    }

    /**
     * Return the imports from the source of the class, or null if it has no source.
     */
    private List<String> getSourceImports(Element element) {
        try {
            JavaFileObject source = processingEnv.getElementUtils().getFileObjectOf(element);
            if (source == null || source.getKind() != JavaFileObject.Kind.SOURCE) {
                return null;
            }
            return IMPORT.matcher(source.getCharContent(true)).results()
                    .filter(result -> result.group(1) != null)
                    .map(result -> result.group(2).replaceAll("\\s", ""))
                    .toList();
        } catch (IOException | UnsupportedOperationException e) {
            log(SessionLog.FINE, "No source for the class: {0}", element);
            return null;
        }
    }

    private Collection<String> processAccessorType(ClassAccessor accessor, String className, Map<String, String> imports) {
        Set<String> attributes = new TreeSet<>();
        String type = null;
        if (accessor.isEntityAccessor()) {
            type = "EntityType";
        } else if (accessor.isEmbeddableAccessor()) {
            type = "EmbeddableType";
        } else if (accessor.isMappedSuperclass()) {
            type = "MappedSuperclassType";
        }
        if (type != null) {
            attributes.add(TYPE_TEMPLATE.formatted(importType("jakarta.persistence.metamodel." + type, imports), className));
        }
        return attributes;
    }

    private Collection<String> processMappings(ClassAccessor accessor, String className, Map<String, String> constants,
            Map<String, String> fields, Element element, Map<String, String> imports, String canonicalpackage) {
        Set<String> attributes = new TreeSet<>();
        // Sorted, so that an attribute X comes before x. The constant for x must not be added then.
        Set<String> names = new TreeSet<>();
        BasicAttributes basicAttributes = new BasicAttributes(processingEnv, typeElement -> isAccessible(typeElement, canonicalpackage),
                name -> getUnqualifiedType(name, imports, canonicalpackage, element));

        for (MappingAccessor mappingAccessor : accessor.getDescriptor().getMappingAccessors()) {
            if (!mappingAccessor.isTransient()) {
                MetadataAnnotatedElement annotatedElement = mappingAccessor.getAnnotatedElement();
                // Must go through the mapping accessor for the raw class
                // since it may be a virtual mapping accessor with an
                // attribute type.
                MetadataClass rawClass = mappingAccessor.getRawClass();

                // NOTE: order of checking is important.
                String attributeType;
                String types = className;

                if (mappingAccessor.isBasic()) {
                    TypeMirror type = basicAttributes.getType(element, mappingAccessor);
                    AttributeType basicType = basicAttributes.getAttributeType(mappingAccessor, type);
                    attributeType = basicType.name();
                    if (basicType != AttributeType.BooleanAttribute && basicType != AttributeType.TextAttribute) {
                        types = types + ", " + (type != null && BasicAttributes.isResolved(type) ? basicAttributes.toSource(type)
                                : getUnqualifiedType(getBoxedType(annotatedElement, rawClass), imports, canonicalpackage, element));
                    }
                } else {
                    if (rawClass.isList()) {
                        attributeType = AttributeType.ListAttribute.name();
                    } else if (rawClass.isSet()) {
                        attributeType = AttributeType.SetAttribute.name();
                    } else if (rawClass.isMap()) {
                        attributeType = AttributeType.MapAttribute.name();
                    } else if (rawClass.isCollection()) {
                        attributeType = AttributeType.CollectionAttribute.name();
                    } else {
                        attributeType = AttributeType.SingularAttribute.name();
                    }

                    if (mappingAccessor.isMapAccessor()) {
                        if (mappingAccessor.isMappedKeyMapAccessor()) {
                            MetadataClass mapKeyClass = ((MappedKeyMapAccessor) mappingAccessor).getMapKeyClass();
                            types = types + ", " + getUnqualifiedType(mapKeyClass.getName(), imports, canonicalpackage, element) + ", " + getUnqualifiedType(mappingAccessor.getReferenceClassName(), imports, canonicalpackage, element);
                        } else {
                            String mapKeyType;
                            if (annotatedElement.isGenericCollectionType()) {
                                // Grab the map key class from the generic.
                                mapKeyType = annotatedElement.getGenericType().get(1);
                            } else {
                                if (mappingAccessor.getReferenceDescriptor().hasIdAccessor()) {
                                    // Grab the id type from the reference descriptor, now there's a handle!
                                    MappingAccessor idAccessor = mappingAccessor.getReferenceDescriptor().getIdAccessors().values().iterator().next();
                                    mapKeyType = idAccessor.getReferenceClassName();
                                } else {
                                    // We don't know at this point so just use the catch all default.
                                    mapKeyType = TypeVisitor.GENERIC_TYPE;
                                }
                            }

                            types = types + ", " + getUnqualifiedType(mapKeyType, imports, canonicalpackage, element) + ", " + getUnqualifiedType(mappingAccessor.getReferenceClassName(), imports, canonicalpackage, element);
                        }
                    } else {
                        types = types + ", " + getUnqualifiedType(mappingAccessor.getReferenceClassName(), imports, canonicalpackage, element);
                    }
                }

                // A class of the model may have the same name.
                attributeType = importType("jakarta.persistence.metamodel." + attributeType, imports);
                // Add the mapping attribute to the list of attributes for this class.
                names.add(annotatedElement.getAttributeName());
                addField(attributes, attributeType + "<" + types + ">", annotatedElement.getAttributeName(),
                        "attribute [" + annotatedElement.getAttributeName() + "]", fields, element);
            }
        }
        for (String name : names) {
            addNameConstant(attributes, "", name, constants, fields, element);
        }

        return attributes;
    }

    private Collection<String> processNamedGraphs(MetadataProject project, ClassAccessor accessor, String className,
            Map<String, String> constants, Map<String, String> fields, Element element, Map<String, String> imports) {
        Set<String> attributes = new TreeSet<>();
        for (NamedEntityGraphMetadata namedEntityGraph : project.getNamedEntityGraphs(accessor)) {
            String name = namedEntityGraph.getName();
            // if name is not present, default to the entity name
            if (name == null || name.isEmpty()) {
                if (accessor.isEntityAccessor()) {
                    name = ((EntityAccessor) accessor).getEntityName();
                } else {
                    name = getName(accessor.getAccessibleObjectName());
                }
            }
            if (addNameConstant(attributes, "GRAPH_", name, constants, fields, element)) {
                addField(attributes, importType("jakarta.persistence.EntityGraph", imports) + "<" + className + ">",
                        "_" + toJavaIdentifier(name), "named entity graph [" + name + "]", fields, element);
            }
        }
        return attributes;
    }

    private Collection<String> processNamedQueries(MetadataProject project, MetadataAccessor accessor, Map<String, String> constants,
            Map<String, String> fields, Element element, Map<String, String> imports, String canonicalpackage) {
        Set<String> attributes = new TreeSet<>();
        for (NamedQueryMetadata query : sort(project.getNamedQueries(accessor), NamedQueryMetadata::getName)) {
            String name = query.getName();
            String field = "_" + toJavaIdentifier(name) + "_";
            if (query.isStatement()) {
                // The specification defines no constant for the name of a statement.
                addField(attributes, importType("jakarta.persistence.StatementReference", imports), field,
                        "named statement [" + name + "]", fields, element);
            } else if (addNameConstant(attributes, "QUERY_", name, constants, fields, element) && !query.getResultClass().isVoid()) {
                addField(attributes, importType("jakarta.persistence.TypedQueryReference", imports)
                        + "<" + getResultType(query.getResultClass(), imports, canonicalpackage, element) + ">", field,
                        "named query [" + name + "]", fields, element);
            }
        }
        return attributes;
    }

    private Collection<String> processNamedSqlResultSets(MetadataProject project, MetadataAccessor accessor, Map<String, String> constants,
            Map<String, String> fields, Element element, Map<String, String> imports, String canonicalpackage) {
        Set<String> attributes = new TreeSet<>();
        for (SQLResultSetMappingMetadata mapping : sort(project.getNamedSQLResultSetMappings(accessor), SQLResultSetMappingMetadata::getName)) {
            String name = mapping.getName();
            if (addNameConstant(attributes, "MAPPING_", name, constants, fields, element)) {
                addField(attributes, importType("jakarta.persistence.sql.ResultSetMapping", imports)
                        + "<" + getResultType(mapping, imports, canonicalpackage, element) + ">", "_" + toJavaIdentifier(name),
                        "result set mapping [" + name + "]", fields, element);
            }
        }
        return attributes;
    }

    private static <T> List<T> sort(Collection<T> elements, Function<T, String> name) {
        return elements.stream().sorted(Comparator.comparing(name)).toList();
    }

    /**
     * Return the type of the only result of the mapping, or Object[] if there are several.
     */
    private String getResultType(SQLResultSetMappingMetadata mapping, Map<String, String> imports, String canonicalpackage, Element element) {
        List<MetadataClass> types = Stream.of(
                mapping.getEntityResults().stream().map(EntityResultMetadata::getEntityClass),
                mapping.getConstructorResults().stream().map(ConstructorResultMetadata::getTargetClass),
                mapping.getColumnResults().stream().map(ColumnResultMetadata::getType)).flatMap(Function.identity()).toList();
        if (types.size() > 1) {
            return "Object[]";
        }
        // The type of a column is optional.
        return types.isEmpty() || types.get(0).isVoid() ? "Object" : getResultType(types.get(0), imports, canonicalpackage, element);
    }

    /**
     * Return the name to use for a class given in an annotation, which may be primitive or an array.
     */
    private String getResultType(MetadataClass type, Map<String, String> imports, String canonicalpackage, Element element) {
        for (TypeKind kind : TypeKind.values()) {
            if (kind.isPrimitive() && kind.name().toLowerCase(Locale.ROOT).equals(type.getName())) {
                PrimitiveType primitive = processingEnv.getTypeUtils().getPrimitiveType(kind);
                return importType(processingEnv.getTypeUtils().boxedClass(primitive).getQualifiedName().toString(), imports);
            }
        }
        return getUnqualifiedType(type.getName(), imports, canonicalpackage, element);
    }

    private void logMissingClasses(MetadataMirrorFactory factory) {
        if (factory != null) {
            for (PersistenceUnit persistenceUnit : factory.getPersistenceUnits()) {
                persistenceUnit.logMissingClasses(processingEnv, log);
            }
        }
    }

    private void log(int level, String msg, Object... args) {
        log.log(level, SessionLog.PROCESSOR, msg, args, false);
    }
}
