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
//     10/09/2012-2.5 Guy Pelletier
//       - 374688: JPA 2.1 Converter support
//     07/08/2014-2.5 Jody Grassel (IBM Corporation)
//       - 439163: JSE Bootstrapping does not handle "wsjar" URLs referencing war-contained resources
//     08/29/2016 Jody Grassel
//       - 500441: Eclipselink core has System.getProperty() calls that are not potentially executed under doPriv()
//     11/23/2017: Scott Marlow
//       - 414974: allow eclipselink.archive.factory to be specified as an integration property of PersistenceProvider.createContainerEntityManagerFactory(PersistenceUnitInfo, Map)
//     09/07/2018-3.0 Dmitry Polienko
//       - 326728: Fix persistence root calculation for WAR files
package org.eclipse.persistence.internal.jpa.deployment;

import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_CONVERTER;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_EMBEDDABLE;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_ENTITY;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_MAPPED_SUPERCLASS;
import static org.eclipse.persistence.internal.jpa.metadata.MetadataConstants.JPA_STATIC_METAMODEL;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.lang.module.InvalidModuleDescriptorException;
import java.lang.module.ModuleDescriptor;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AccessController;
import java.security.PrivilegedActionException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringTokenizer;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

import jakarta.persistence.SequenceGenerators;
import jakarta.persistence.TableGenerators;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.spi.Discoverable;

import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

import org.eclipse.persistence.asm.ASMFactory;
import org.eclipse.persistence.asm.AnnotationVisitor;
import org.eclipse.persistence.asm.Attribute;
import org.eclipse.persistence.asm.ClassReader;
import org.eclipse.persistence.asm.EclipseLinkClassVisitor;
import org.eclipse.persistence.asm.FieldVisitor;
import org.eclipse.persistence.asm.MethodVisitor;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.jpa.exceptions.PersistenceUnitLoadingException;
import org.eclipse.persistence.exceptions.ValidationException;
import org.eclipse.persistence.jpa.exceptions.XMLParseException;
import org.eclipse.persistence.internal.helper.XMLHelper;
import org.eclipse.persistence.internal.jpa.deployment.xml.parser.PersistenceContentHandler;
import org.eclipse.persistence.internal.jpa.deployment.xml.parser.XMLException;
import org.eclipse.persistence.internal.jpa.deployment.xml.parser.XMLExceptionHandler;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProcessor;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProject;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotation;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.security.PrivilegedAccessHelper;
import org.eclipse.persistence.internal.security.PrivilegedGetSystemProperty;
import org.eclipse.persistence.internal.security.PrivilegedNewInstanceFromClass;
import org.eclipse.persistence.jpa.Archive;
import org.eclipse.persistence.jpa.ArchiveFactory;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.xml.sax.EntityResolver;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;

/**
 * INTERNAL:
 * Utility Class that deals with persistence archives for EJB 3.0
 * Provides functions like searching for persistence archives, processing
 * persistence.xml and searching for Entities in a Persistence archive
 */
public class PersistenceUnitProcessor {
    /** The resource name of every module descriptor. */
    public static final String MODULE_DESCRIPTOR = "module-info.class";

    /**
     * Passed to processORMetadata method to indicate processing mode.
     * ALL used when independent persistence unit is created.
     * COMPOSITE_MEMBER_INITIAL, COMPOSITE_MEMBER_MIDDLE and COMPOSITE_MEMBER_FINAL used for a composite member persistence unit.
     */
    public enum Mode {
        ALL,
        COMPOSITE_MEMBER_INITIAL,
        COMPOSITE_MEMBER_MIDDLE,
        COMPOSITE_MEMBER_FINAL
    }

    /**
     * Cache the ArchiveFactory used to derive Archives.  This allows applications
     * to set the ArchiveFactory
     */
    public static ArchiveFactory ARCHIVE_FACTORY = null;

    /** Path to application classes directory in WAR file. */
    private static final String WEBINF_CLASSES_STR = "WEB-INF/classes/";

    /** Length of application classes directory path String. */
    private static final int WEBINF_CLASSES_LEN = WEBINF_CLASSES_STR.length();

    /**
     * Default constructor.
     */
    protected PersistenceUnitProcessor() {
    }

    /**
     * Entries in a zip file are directory entries using slashes to separate
     * them. Build a class name using '.' instead of slash and removing the
     * '.class' extension.
     */
    public static String buildClassNameFromEntryString(String classEntryString){
        String classNameForLoader = classEntryString;
        if (classEntryString.endsWith(".class")){
            classNameForLoader = classNameForLoader.substring(0, classNameForLoader.length() - 6);
            classNameForLoader = classNameForLoader.replace("/", ".");
        }
        return classNameForLoader;
    }

    /**
     * Build a set that contains all the class names at a URL.
     * @return a Set of class name strings
     */
    public static Set<String> buildClassSet(PersistenceUnitInfo persistenceUnitInfo, Map properties){
        Set<String> set = new HashSet<>(persistenceUnitInfo.getManagedClassNames());
        set.addAll(getEntityListenerClassNames(persistenceUnitInfo));
        ClassLoader loader = persistenceUnitInfo.getClassLoader();
        Iterator<URL> i = persistenceUnitInfo.getJarFileUrls().iterator();
        while (i.hasNext()) {
            set.addAll(getClassNamesFromURL(i.next(), loader, properties));
        }
        if (!persistenceUnitInfo.excludeUnlistedClasses()){
            set.addAll(getClassNamesFromURL(persistenceUnitInfo.getPersistenceUnitRootUrl(), loader, properties));
        }
        if ("4.0".equals(persistenceUnitInfo.getPersistenceXMLSchemaVersion())) {
            set.removeIf(PersistenceUnitProcessor::isDescriptor);
        }
        // No longer need to add classes from XML, as temp class loader is only used for sessions.xml.
        return set;
    }

    /**
     * Return the entity listener classes declared in the persistence.xml file.
     * PersistenceUnitInfo has no method for them, so a container cannot supply them.
     */
    public static Set<String> getEntityListenerClassNames(PersistenceUnitInfo persistenceUnitInfo) {
        return persistenceUnitInfo instanceof SEPersistenceUnitInfo info ? info.getEntityListenerClassNames() : Set.of();
    }

    /**
     * Return package membership supplied by the persistence-unit descriptor or
     * container. A container may supply only the complete list. Do not infer
     * package membership from its ordinary managed classes.
     */
    public static Set<String> getPackageDescriptors(PersistenceUnitInfo persistenceUnitInfo) {
        Set<String> packageNames = new LinkedHashSet<>();
        addDescriptors(packageNames, persistenceUnitInfo, "getManagedPackageDescriptors", PersistenceUnitInfo::getManagedPackageDescriptors);
        addDescriptors(packageNames, persistenceUnitInfo, "getAllPackageDescriptors", PersistenceUnitInfo::getAllPackageDescriptors);
        return packageNames;
    }

    /**
     * Return module membership supplied by the persistence-unit descriptor or
     * container, following the rules of the package descriptors.
     */
    private static Set<String> getModuleDescriptors(PersistenceUnitInfo persistenceUnitInfo) {
        Set<String> moduleNames = new LinkedHashSet<>();
        addDescriptors(moduleNames, persistenceUnitInfo, "getManagedModuleDescriptors", PersistenceUnitInfo::getManagedModuleDescriptors);
        addDescriptors(moduleNames, persistenceUnitInfo, "getAllModuleDescriptors", PersistenceUnitInfo::getAllModuleDescriptors);
        return moduleNames;
    }

    private static void addDescriptors(Set<String> names, PersistenceUnitInfo persistenceUnitInfo, String methodName,
                                       Function<PersistenceUnitInfo, List<String>> method) {
        try {
            if (hasDescriptorMethod(persistenceUnitInfo, methodName)) {
                List<String> supplied = method.apply(persistenceUnitInfo);
                if (supplied != null) {
                    names.addAll(supplied);
                }
            }
        } catch (AbstractMethodError ignored) {
            // A container compiled against an earlier SPI has no such list.
        }
    }

    /**
     * Spring's smart persistence-unit proxy resolves SPI methods on its enclosing
     * public class. Older versions of that class lack the descriptor
     * methods. Probe only this known adapter; failures from actual SPI calls or
     * other proxies must remain visible.
     */
    private static boolean hasDescriptorMethod(PersistenceUnitInfo persistenceUnitInfo, String methodName) {
        if (Proxy.isProxyClass(persistenceUnitInfo.getClass())) {
            Class<?> handler = Proxy.getInvocationHandler(persistenceUnitInfo).getClass();
            if (handler.getName().equals(
                    "org.springframework.orm.jpa.persistenceunit.SpringPersistenceUnitInfo$SmartPersistenceUnitInfoInvocationHandler")) {
                Class<?> delegate = handler.getEnclosingClass();
                if (delegate != null && Modifier.isPublic(delegate.getModifiers())
                        && delegate.getName().equals("org.springframework.orm.jpa.persistenceunit.SpringPersistenceUnitInfo")) {
                    try {
                        delegate.getMethod(methodName);
                    } catch (NoSuchMethodException absent) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * Resolve SE discovery with the effective bootstrap loader and properties.
     * A supplied subclass may override container discovery, so only the exact
     * provider-owned implementation is scanned here.
     */
    public static Set<String> getPackageDescriptors(PersistenceUnitInfo persistenceUnitInfo,
                                                     ClassLoader loader, Map properties) {
        if (persistenceUnitInfo.getClass() == SEPersistenceUnitInfo.class) {
            Set<String> packageNames = new LinkedHashSet<>(persistenceUnitInfo.getManagedPackageDescriptors());
            packageNames.addAll(getDiscoveredPackageDescriptors((SEPersistenceUnitInfo) persistenceUnitInfo, loader, properties));
            return packageNames;
        }
        return getPackageDescriptors(persistenceUnitInfo);
    }

    /**
     * Resolve the module descriptors of a persistence unit.
     * @see #getPackageDescriptors(PersistenceUnitInfo, ClassLoader, Map)
     */
    public static Set<String> getModuleDescriptors(PersistenceUnitInfo persistenceUnitInfo,
                                                    ClassLoader loader, Map properties) {
        if (persistenceUnitInfo.getClass() == SEPersistenceUnitInfo.class) {
            Set<String> moduleNames = new LinkedHashSet<>(persistenceUnitInfo.getManagedModuleDescriptors());
            moduleNames.addAll(getDiscoveredModuleDescriptors((SEPersistenceUnitInfo) persistenceUnitInfo, loader, properties));
            return moduleNames;
        }
        return getModuleDescriptors(persistenceUnitInfo);
    }

    /**
     * Discover package descriptors for Java SE bootstrap. Containers provide
     * their categorized discovery results through PersistenceUnitInfo instead.
     * Bytecode inspection also finds package annotations with CLASS retention.
     */
    static Set<String> getDiscoveredPackageDescriptors(SEPersistenceUnitInfo persistenceUnitInfo) {
        return getDiscoveredPackageDescriptors(persistenceUnitInfo, persistenceUnitInfo.getClassLoader(),
                persistenceUnitInfo.getProperties());
    }

    private static Set<String> getDiscoveredPackageDescriptors(SEPersistenceUnitInfo persistenceUnitInfo,
                                                               ClassLoader loader, Map properties) {
        loader = getDiscoveryLoader(loader);
        Set<String> candidates = new LinkedHashSet<>();
        for (URL url : getDiscoveryUrls(persistenceUnitInfo)) {
            candidates.addAll(getPackageDescriptorNamesFromURL(url, loader, properties));
        }
        Set<String> packages = new LinkedHashSet<>();
        Map<String, Boolean> discoverableAnnotations = new HashMap<>();
        for (String candidate : candidates) {
            if (candidate.endsWith(".package-info")) {
                if (hasDiscoverableAnnotation(getClassAnnotations(candidate, loader), discoverableAnnotations, loader)) {
                    packages.add(candidate.substring(0, candidate.length() - ".package-info".length()));
                }
            }
        }
        return packages;
    }

    /**
     * Discover module descriptors for Java SE bootstrap, as package descriptors.
     */
    static Set<String> getDiscoveredModuleDescriptors(SEPersistenceUnitInfo persistenceUnitInfo) {
        return getDiscoveredModuleDescriptors(persistenceUnitInfo, persistenceUnitInfo.getClassLoader(),
                persistenceUnitInfo.getProperties());
    }

    private static Set<String> getDiscoveredModuleDescriptors(SEPersistenceUnitInfo persistenceUnitInfo,
                                                              ClassLoader loader, Map properties) {
        loader = getDiscoveryLoader(loader);
        Set<String> modules = new LinkedHashSet<>();
        Map<String, Boolean> discoverableAnnotations = new HashMap<>();
        for (URL url : getDiscoveryUrls(persistenceUnitInfo)) {
            // All modules use the same resource name, so read the one of this archive.
            byte[] descriptor = getModuleDescriptorFromURL(url, loader, properties);
            String name = descriptor == null ? null : getModuleName(descriptor);
            if (name != null && hasDiscoverableAnnotation(getClassAnnotations(new ByteArrayInputStream(descriptor), loader),
                    discoverableAnnotations, loader)) {
                modules.add(name);
            }
        }
        return modules;
    }

    /**
     * Return the declared name of a module, or null if the running JDK can't
     * read its descriptor.
     */
    public static String getModuleName(byte[] descriptor) {
        try {
            return ModuleDescriptor.read(ByteBuffer.wrap(descriptor)).name();
        } catch (InvalidModuleDescriptorException unreadable) {
            return null;
        }
    }

    private static ClassLoader getDiscoveryLoader(ClassLoader loader) {
        if (loader == null) {
            loader = Thread.currentThread().getContextClassLoader();
        }
        return loader == null ? PersistenceUnitProcessor.class.getClassLoader() : loader;
    }

    private static List<URL> getDiscoveryUrls(SEPersistenceUnitInfo persistenceUnitInfo) {
        List<URL> urls = new ArrayList<>(persistenceUnitInfo.getJarFileUrls());
        if (!persistenceUnitInfo.excludeUnlistedClasses()
                && persistenceUnitInfo.getPersistenceUnitRootUrl() != null) {
            urls.add(persistenceUnitInfo.getPersistenceUnitRootUrl());
        }
        return urls;
    }

    private static boolean hasDiscoverableAnnotation(Set<String> annotations, Map<String, Boolean> discoverableAnnotations,
                                                     ClassLoader loader) {
        for (String annotation : annotations) {
            Boolean discoverable = discoverableAnnotations.get(annotation);
            if (discoverable == null) {
                // The API marks the generators as discoverable, but not
                // their containers, which repeated generators end up in.
                discoverable = annotation.equals(SequenceGenerators.class.getName())
                        || annotation.equals(TableGenerators.class.getName())
                        || getClassAnnotations(annotation, loader).contains(Discoverable.class.getName());
                discoverableAnnotations.put(annotation, discoverable);
            }
            if (discoverable) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> getPackageDescriptorNamesFromURL(URL url, ClassLoader loader, Map properties) {
        Set<String> names = new LinkedHashSet<>();
        // Read the logical resource through the effective loader, so its
        // multi-release selection supplies the applicable bytes.
        readArchive(url, loader, properties, archive -> getEffectiveEntries(archive, "/package-info.class").keySet()
                .forEach(entry -> names.add(buildClassNameFromEntryString(entry))));
        return names;
    }

    private static byte[] getModuleDescriptorFromURL(URL url, ClassLoader loader, Map properties) {
        AtomicReference<byte[]> descriptor = new AtomicReference<>();
        readArchive(url, loader, properties, archive -> {
            String entry = getEffectiveEntries(archive, MODULE_DESCRIPTOR).get(MODULE_DESCRIPTOR);
            if (entry != null) {
                try (InputStream stream = archive.getEntry(entry)) {
                    descriptor.set(stream.readAllBytes());
                }
            }
        });
        return descriptor.get();
    }

    private static void readArchive(URL url, ClassLoader loader, Map properties, ArchiveReader reader) {
        Archive archive = null;
        try {
            archive = getArchiveFactory(loader, properties).createArchive(url, properties);
            if (archive != null) {
                reader.read(archive);
            }
        } catch (URISyntaxException | IOException exception) {
            throw PersistenceUnitLoadingException.exceptionSearchingForPersistenceResources(loader, exception);
        } finally {
            if (archive != null) {
                archive.close();
            }
        }
    }

    @FunctionalInterface
    private interface ArchiveReader {
        void read(Archive archive) throws IOException;
    }

    /**
     * Return the entries with the given suffix that apply to the running JDK.
     * The keys are the logical names, the values the names in the archive, which
     * differ for the versioned entries of a multi-release jar.
     */
    private static Map<String, String> getEffectiveEntries(Archive archive, String suffix) throws IOException {
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, Integer> versions = new HashMap<>();
        Boolean multiRelease = null;
        for (Iterator<String> entries = archive.getEntries(); entries.hasNext();) {
            String entry = entries.next();
            if (!entry.endsWith(suffix)) {
                continue;
            }
            String name = entry;
            int version = 0;
            if (entry.startsWith("META-INF/versions/")) {
                if (multiRelease == null) {
                    multiRelease = false;
                    if (!(archive instanceof DirectoryArchive)) {
                        try (InputStream stream = archive.getEntry(JarFile.MANIFEST_NAME)) {
                            if (stream != null) {
                                multiRelease = "true".equalsIgnoreCase(new Manifest(stream)
                                        .getMainAttributes().getValue("Multi-Release"));
                            }
                        }
                    }
                }
                if (!multiRelease) {
                    continue;
                }
                int versionEnd = entry.indexOf('/', "META-INF/versions/".length());
                if (versionEnd < 0) {
                    continue;
                }
                try {
                    String versionName = entry.substring("META-INF/versions/".length(), versionEnd);
                    version = Integer.parseInt(versionName);
                    if (version < 9 || version > Runtime.version().feature()
                            || !Integer.toString(version).equals(versionName)) {
                        continue;
                    }
                } catch (NumberFormatException ignored) {
                    continue;
                }
                name = entry.substring(versionEnd + 1);
            }
            if (!name.startsWith("META-INF/") && version >= versions.getOrDefault(name, 0)) {
                versions.put(name, version);
                names.put(name, entry);
            }
        }
        return names;
    }

    private static Set<String> getClassAnnotations(String className, ClassLoader loader) {
        return getClassAnnotations(loader.getResourceAsStream(className.replace('.', '/') + ".class"), loader);
    }

    private static Set<String> getClassAnnotations(InputStream classFile, ClassLoader loader) {
        Set<String> annotations = new LinkedHashSet<>();
        try (InputStream stream = classFile) {
            if (stream != null) {
                EclipseLinkClassVisitor visitor = new EclipseLinkClassVisitor() {
                    @Override
                    public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                        // Only declaration annotations are needed.
                    }

                    @Override
                    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                        annotations.add(descriptor.substring(1, descriptor.length() - 1).replace('/', '.'));
                        return null;
                    }

                    @Override
                    public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                        return null;
                    }

                    @Override
                    public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                        return null;
                    }

                    @Override
                    public void visitEnd() {
                        // No class body is collected.
                    }
                };
                visitor.setCustomClassVisitor(visitor);
                ASMFactory.createClassReader(stream).accept(visitor, new Attribute[0],
                        ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
        } catch (IOException exception) {
            throw PersistenceUnitLoadingException.exceptionSearchingForPersistenceResources(loader, exception);
        }
        return annotations;
    }

    /** Return whether a class-file name denotes a descriptor, not an ordinary type. */
    public static boolean isDescriptor(String className) {
        return className.equals("package-info") || className.endsWith(".package-info")
                || className.equals("module-info") || className.endsWith(".module-info");
    }

    /**
     * Create a list of the entities that will be deployed. This list is built
     * from the information provided in the PersistenceUnitInfo argument.
     * The list contains Classes specified in the PersistenceUnitInfo's class
     * list and also files that are annotated with @Entity and @Embeddable in
     * the jar files provided in the persistence info. This list of classes will
     * used to build a deployment project and to decide what classes
     * to weave.
     */
    public static Collection<MetadataClass> buildEntityList(MetadataProcessor processor, ClassLoader loader) {
        ArrayList<MetadataClass> entityList = new ArrayList<>();
        for (String className : processor.getProject().getWeavableClassNames()) {
            entityList.add(processor.getMetadataFactory().getMetadataClass(className));
        }
        return entityList;
    }

    /**
     * Determine the URL path to the persistence unit
     * @param pxmlURL - URL of a resource belonging to the PU (obtained for
     * {@code descriptorLocation} via {@code Classloader.getResource(String)}).
     * @param descriptorLocation - the name of the resource.
     * @return The URL of the PU root containing the resource.
     * @throws ValidationException if the resolved root doesn't conform to the
     * JPA specification (8.2)
     */
    public static URL computePURootURL(URL pxmlURL, String descriptorLocation) throws IOException, URISyntaxException {
        StringTokenizer tokenizer = new StringTokenizer(descriptorLocation, "/\\");
        int descriptorDepth = tokenizer.countTokens() - 1;
        URL result;
        String protocol = pxmlURL.getProtocol();
        if("file".equals(protocol)) { // NOI18N
            if (pxmlURL.getPath().endsWith(descriptorLocation)) {
                StringBuilder path = new StringBuilder();
                boolean firstElement = true;
                for (int i=0;i<descriptorDepth;i++){
                    if (!firstElement){
                        path.append("/"); // 315097 URL use standard separators
                    }
                    path.append("..");
                    firstElement = false;
                }
                // e.g. file:/tmp/META-INF/persistence.xml
                // 210280: any file url will be assumed to always reference a file (not a directory)
                result = new URL(pxmlURL, path.toString()); // NOI18N
            } else {
                result = new URL(pxmlURL.toString());
            }
        } else if("zip".equals(protocol) ||
                  "jar".equals(protocol) ||
                  "wsjar".equals(protocol)) {
            // e.g. file:/foo/bar.jar!/META-INF/persistence.xml
            // "zip:" URLs require additional handling.
            String spec = "zip".equals(protocol)
                ? "file:" + pxmlURL.getFile()
                : pxmlURL.getFile();

            // Warning: if we ever support nested archive URLs here, make sure
            // that we get the entry in the *innermost* archive.
            int separator = spec.lastIndexOf("!/");

            // It could be possible for a "zip:" or "wsjar:" URL to not have
            // an entry! In that case we take the root of the archive.
            String file = separator == -1 ? spec : spec.substring(0, separator);
            String entry = separator == -1 ? "" : spec.substring(separator + 2);

            // The jar file or directory whose META-INF directory contains
            // the persistence.xml file is termed the root of the persistence
            // unit. (JPA Spec, 8.2)
            if (!entry.endsWith(descriptorLocation)) {
                // Shouldn't happen unless we have a particularly tricky
                // classloader - which we're not obligated to support.
                throw ValidationException.invalidPersistenceRootUrl(pxmlURL, descriptorLocation);
            }

            String rootEntry = entry.substring(0, entry.length() - descriptorLocation.length());

            // "wsjar:" URLs always have an entry for historical reasons.
            result = !rootEntry.isEmpty() || "wsjar".equals(protocol)
                ? new URL("jar:" + file + "!/" + rootEntry)
                : new URL(file);

            // Since EclipseLink is a reference implementation, let's validate
            // the produced root!
            if (!isValidRootInArchive(file, rootEntry)) {
                throw ValidationException.invalidPersistenceRootUrl(pxmlURL, descriptorLocation);
            }

        } else if ("bundleentry".equals(protocol)) {
            // mkeith - add bundle protocol cases
            result = new URL("bundleentry://" + pxmlURL.getAuthority());
        } else if ("bundleresource".equals(protocol)) {
            result = new URL("bundleresource://" + pxmlURL.getAuthority());
        } else {
            if (pxmlURL.getPath().endsWith(descriptorLocation)) {
                StringBuilder path = new StringBuilder();
                path.append("../".repeat(Math.max(0, descriptorDepth))); // 315097 URL use standard separators
                // some other protocol
                result = new URL(pxmlURL, path.toString()); // NOI18N
            } else {
                // some other protocol
                result = new URL(pxmlURL.toString());
            }
        }
        result = fixUNC(result);
        return result;
    }


    /**
     * This method fixes incorrect authority attribute
     * that is set by JDK when UNC is used in classpath.
     * See JDK bug #6585937 and GlassFish issue #3209 for more details.
     */
    private static URL fixUNC(URL url) throws URISyntaxException, MalformedURLException, UnsupportedEncodingException
    {
        String protocol = url.getProtocol();
        if (!"file".equalsIgnoreCase(protocol)) {
            return url;
        }
        String authority= url.getAuthority();
        String file = url.getFile();
        if (authority != null) {
            AbstractSessionLog.getLog().finer(
                    "fixUNC: before fixing: url = " + url + ", authority = " + authority + ", file = " + file);
            assert(url.getPort() == -1);

            // See GlassFish issue https://glassfish.dev.java.net/issues/show_bug.cgi?id=3209 and
            // JDK issue http://bugs.sun.com/bugdatabase/view_bug.do?bug_id=6585937
            // When there is UNC path in classpath, the classloader.getResource
            // returns a file: URL with an authority component in it.
            // The URL looks like this:
            // file://ahost/afile.
            // Interestingly, authority and file components for the above URL
            // are either "ahost" and "/afile" or "" and "//ahost/afile" depending on
            // how the URL is obtained. If classpath is set as a jar with UNC,
            // the former is true, if the classpath is set as a directory with UNC,
            // the latter is true.
            String prefix = "";
            if (!authority.isEmpty()) {
                prefix = "////";
            } else if (file.startsWith("//")) {
                prefix = "//";
            }
            file = prefix.concat(authority).concat(file);
            url = new URL(protocol, null, file);
            AbstractSessionLog.getLog().finer(
                    "fixUNC: after fixing: url = " + url + ", authority = " + url.getAuthority() + ", file = " + url.getFile());
        }
        return url;
    }

    /**
     * Search the classpath for persistence archives. A persistence archive is
     * defined as any part of the class path that contains a META-INF directory
     * with a persistence.xml file in it. Return a list of the URLs of those
     * files. Use the current thread's context classloader to get the classpath.
     * We assume it is a URL class loader.
     */
    public static Set<Archive> findPersistenceArchives(){
        ClassLoader threadLoader = Thread.currentThread().getContextClassLoader();
        return findPersistenceArchives(threadLoader);
    }

    /**
     * Search the classpath for persistence archives. A persistence archive is
     * defined as any part of the class path that contains a META-INF directory
     * with a persistence.xml file in it. Return a list of {@link Archive}
     * representing the root of those files. It is the caller's responsibility
     * to close all the archives.
     *
     * @param loader the class loader to get the class path from
     */
    public static Set<Archive> findPersistenceArchives(ClassLoader loader){
        // allow alternate persistence location to be specified via system property.  This will allow persistence units
        // with alternate persistence xml locations to be weaved
        String descriptorLocation = PrivilegedAccessHelper.getSystemProperty(PersistenceUnitProperties.ECLIPSELINK_PERSISTENCE_XML, PersistenceUnitProperties.ECLIPSELINK_PERSISTENCE_XML_DEFAULT);

        return findPersistenceArchives(loader, descriptorLocation);
    }

    /**
     * Return a list of Archives representing the root of the persistence descriptor.
     * It is the caller's responsibility to close all the archives.
     *
     * @param loader the class loader to get the class path from
     */
    public static Set<Archive> findPersistenceArchives(ClassLoader loader, String descriptorPath){
        Archive archive = null;

        Set<Archive> archives = new HashSet<>();

        // See if we are talking about an embedded descriptor
        int splitPosition = descriptorPath.indexOf("!/");

        try {
            // If not embedded descriptor then just use the regular descriptor path
            if (splitPosition == -1) {
                Enumeration<URL> resources = loader.getResources(descriptorPath);
                while (resources.hasMoreElements()){

                    URL descUrl = resources.nextElement();
                    if (descUrl == null) continue;

                    URL puRootUrl = computePURootURL(descUrl, descriptorPath);

                    archive = PersistenceUnitProcessor.getArchiveFactory(loader).createArchive(puRootUrl, descriptorPath, null);
                    if (archive == null) continue;

                    // archive = new BundleArchive(puRootUrl, descUrl);
                    archives.add(archive);
                }
            } else {
                // It is an embedded archive, so split up the parts
                String jarPrefixPath = descriptorPath.substring(0, splitPosition);
                String descPath = descriptorPath.substring(splitPosition+2);
                // TODO This causes the bundle to be resolved (not what we want)!
                URL prefixUrl = loader.getResource(jarPrefixPath);
                archive = PersistenceUnitProcessor.getArchiveFactory(loader).createArchive(prefixUrl, descPath, null);

                if (archive != null){
                    archives.add(archive);
                }
            }
        } catch (Exception ex){
            //clean up first
            for (Archive a : archives){
                a.close();
            }
            throw PersistenceUnitLoadingException.exceptionSearchingForPersistenceResources(loader, ex);
        }
        return archives;
    }

    /**
     * Return a list of Archives representing the root of the persistence descriptor.
     * It is the caller's responsibility to close all the archives.
     *
     * @param loader the class loader to get the class path from
     */
    public static Set<Archive> findPersistenceArchives(ClassLoader loader, String descriptorPath, List<URL> jarFileUrls, Map properties) {
        Archive archive = null;

        Set<Archive> archives = new HashSet<>();

        // See if we are talking about an embedded descriptor
        // If not embedded descriptor then just use the regular descriptor path
        int splitPosition = descriptorPath.indexOf("!/");
        if (splitPosition != -1) {
            // It is an embedded archive, so split up the parts
            descriptorPath = descriptorPath.substring(splitPosition+2);
        }

        try {
            for(int i=0; i < jarFileUrls.size(); i++) {
                URL puRootUrl = jarFileUrls.get(i);
                archive = PersistenceUnitProcessor.getArchiveFactory(loader, properties).createArchive(puRootUrl, descriptorPath, null);

                // archive = new BundleArchive(puRootUrl, descUrl);
                if (archive != null){
                    archives.add(archive);
                }
            }
        } catch (Exception ex){
            //clean up first
            for (Archive a : archives){
                a.close();
            }
            throw PersistenceUnitLoadingException.exceptionSearchingForPersistenceResources(loader, ex);
        }
        return archives;
    }

    public static Set<SEPersistenceUnitInfo> getPersistenceUnits(ClassLoader loader, Map m, List<URL> jarFileUrls) {
        String descriptorPath = (String) m.get(PersistenceUnitProperties.ECLIPSELINK_PERSISTENCE_XML);
        if(descriptorPath == null) {
            descriptorPath = PrivilegedAccessHelper.getSystemProperty(PersistenceUnitProperties.ECLIPSELINK_PERSISTENCE_XML, PersistenceUnitProperties.ECLIPSELINK_PERSISTENCE_XML_DEFAULT);
        }
        Set<Archive> archives = findPersistenceArchives(loader, descriptorPath, jarFileUrls, m);
        Set<SEPersistenceUnitInfo> puInfos = new HashSet<>();
        try {
            for(Archive archive : archives) {
                List<SEPersistenceUnitInfo> puInfosFromArchive = getPersistenceUnits(archive, loader);
                puInfos.addAll(puInfosFromArchive);
            }
        } finally {
            for(Archive archive : archives) {
                archive.close();
            }
        }
        return puInfos;
    }

    public static ArchiveFactory getArchiveFactory(ClassLoader loader){
        return getArchiveFactory(loader, null);
    }

    public static ArchiveFactory getArchiveFactory(ClassLoader loader, Map properties){
        if (ARCHIVE_FACTORY != null){
            return ARCHIVE_FACTORY;
        }

        ArchiveFactory factory = null;
        String factoryClassName = PrivilegedAccessHelper.shouldUsePrivilegedAccess()
                ? AccessController.doPrivileged(new PrivilegedGetSystemProperty(SystemProperties.ARCHIVE_FACTORY))
                : System.getProperty(SystemProperties.ARCHIVE_FACTORY);

        if (factoryClassName == null && properties != null) {
            Object name = properties.get(SystemProperties.ARCHIVE_FACTORY);
            if(name instanceof String) {
                factoryClassName = (String) name;
            }
        }

        if (factoryClassName == null) {
            return new ArchiveFactoryImpl();
        } else {
            try {
                if (loader != null) {
                    Class<?> archiveClass = loader.loadClass(factoryClassName);
                    if (PrivilegedAccessHelper.shouldUsePrivilegedAccess()){
                        try {
                            factory = (ArchiveFactory)AccessController.doPrivileged(new PrivilegedNewInstanceFromClass(archiveClass));
                        } catch (PrivilegedActionException exception) {
                            throw PersistenceUnitLoadingException.exceptionCreatingArchiveFactory(factoryClassName, exception);
                        }
                    } else {
                        factory = (ArchiveFactory)PrivilegedAccessHelper.newInstanceFromClass(archiveClass);
                    }
                }
            } catch (ClassNotFoundException | InstantiationException | IllegalAccessException cnfe) {
                throw PersistenceUnitLoadingException.exceptionCreatingArchiveFactory(factoryClassName, cnfe);
            }
        }

        return factory;
    }

    public static Set<String> getClassNamesFromURL(URL url, ClassLoader loader, Map properties) {
        Set<String> classNames = new HashSet<>();
        Archive archive = null;
        try {
            archive = PersistenceUnitProcessor.getArchiveFactory(loader, properties).createArchive(url, properties);

            if (archive != null) {
                for (Iterator<String> entries = archive.getEntries(); entries.hasNext();) {
                    String entry = entries.next();
                    if (entry.endsWith(".class")){ // NOI18N
                        classNames.add(buildClassNameFromEntryString(entry));
                    }
                }
            }
        } catch (URISyntaxException | IOException e) {
            throw new RuntimeException("url = [" + url + "]", e);  // NOI18N
        } finally {
            if (archive != null) {
                archive.close();
            }
        }
        return classNames;
    }

    /**
     * Return if a given class is annotated with @Embeddable.
     */
    public static MetadataAnnotation getConverterAnnotation(MetadataClass candidateClass){
        return candidateClass.getAnnotation(JPA_CONVERTER);
    }

    /**
     * Return if a given class is annotated with @Embeddable.
     */
    public static MetadataAnnotation getEmbeddableAnnotation(MetadataClass candidateClass){
        return candidateClass.getAnnotation(JPA_EMBEDDABLE);
    }

    /**
     * Return if a given class is annotated with @Entity.
     */
    public static MetadataAnnotation getEntityAnnotation(MetadataClass candidateClass){
        return candidateClass.getAnnotation(JPA_ENTITY);
    }

    /**
     * Get a list of persistence units from the file or directory at the given
     * url. PersistenceUnits are built based on the presence of a persistence descriptor
     * *
     * @param archive The url of a jar file or directory to check
     */
    public static List<SEPersistenceUnitInfo> getPersistenceUnits(Archive archive, ClassLoader loader){
        return processPersistenceArchive(archive, loader);
    }

    /**
     * Return if a given class is annotated with @Entity.
     */
    public static MetadataAnnotation getMappedSuperclassAnnotation(MetadataClass candidateClass){
        return candidateClass.getAnnotation(JPA_MAPPED_SUPERCLASS);
    }

    /**
     * Return the @StaticMetamodel annotation on the given class.
     */
    public static MetadataAnnotation getStaticMetamodelAnnotation(MetadataClass candidateClass){
        return candidateClass.getAnnotation(JPA_STATIC_METAMODEL);
    }

    /**
     * Return if a given class is annotated with @Converter.
     */
    public static boolean isConverter(MetadataClass candidateClass) {
        return candidateClass.isAnnotationPresent(JPA_CONVERTER);
    }

    /**
     * Return if a given class is annotated with @Embeddable.
     */
    public static boolean isEmbeddable(MetadataClass candidateClass) {
        return candidateClass.isAnnotationPresent(JPA_EMBEDDABLE);
    }

    /**
     * Return if a given class is annotated with @Entity.
     */
    public static boolean isEntity(MetadataClass candidateClass){
        return candidateClass.isAnnotationPresent(JPA_ENTITY);
    }

    /**
     * Return if a given class is annotated with @StaticMetamodel.
     */
    public static boolean isStaticMetamodelClass(MetadataClass candidateClass) {
        return candidateClass.isAnnotationPresent(JPA_STATIC_METAMODEL);
    }


    /**
     * Return if a given class is annotated with @MappedSuperclass.
     */
    public static boolean isMappedSuperclass(MetadataClass candidateClass){
        return candidateClass.isAnnotationPresent(JPA_MAPPED_SUPERCLASS);
    }

    /**
     * Load the given class name with the given class loader.
     */
    public static Class<?> loadClass(String className, ClassLoader loader, boolean throwExceptionIfNotFound, MetadataProject project) {
        Class<?> candidateClass = null;

        try {
            candidateClass = loader.loadClass(className);
        } catch (ClassNotFoundException exc){
            if (throwExceptionIfNotFound){
                throw PersistenceUnitLoadingException.exceptionLoadingClassWhileLookingForAnnotations(className, exc);
            } else {
                AbstractSessionLog.getLog().log(AbstractSessionLog.WARNING, "persistence_unit_processor_error_loading_class", exc.getClass().getName(), exc.getLocalizedMessage() , className);
            }
        } catch (NullPointerException npe) {
            // Bug 227630: If any weavable class is not found in the temporary
            // classLoader - disable weaving
            AbstractSessionLog.getLog().log(AbstractSessionLog.WARNING, AbstractSessionLog.WEAVER, "persistence_unit_processor_error_loading_class_weaving_disabled", loader, project.getPersistenceUnitInfo().getPersistenceUnitName(), className);
            // Disable weaving (for 1->1 and many->1)only if the classLoader
            // returns a NPE on loadClass()
            project.disableWeaving();
        } catch (Exception exception){
            AbstractSessionLog.getLog().log(AbstractSessionLog.WARNING, AbstractSessionLog.WEAVER, "persistence_unit_processor_error_loading_class", exception.getClass().getName(), exception.getLocalizedMessage() , className);
        } catch (Error error){
            AbstractSessionLog.getLog().log(AbstractSessionLog.WARNING, AbstractSessionLog.WEAVER, "persistence_unit_processor_error_loading_class", error.getClass().getName(), error.getLocalizedMessage() , className);
            throw error;
        }

        return candidateClass;
    }

    /**
     * Process the Object/relational metadata from XML and annotations
     */
    public static void processORMetadata(MetadataProcessor processor, boolean throwExceptionOnFail, Mode mode) {
        if (mode == Mode.ALL || mode == Mode.COMPOSITE_MEMBER_INITIAL) {
            // DO NOT CHANGE the order of invocation of various methods.

            // 1 - Load the list of mapping files for the persistence unit. Need to
            // do this before we start processing entities as the list of entity
            // classes depend on metadata read from mapping files.
            processor.loadMappingFiles(throwExceptionOnFail);
        }

        // 2 - Process each XML entity mappings file metadata (except for
        // the actual classes themselves). This method is also responsible
        // for handling any XML merging.
        processor.processEntityMappings(mode);

        // 3 - Process the persistence unit classes (from XML and annotations)
        // and their metadata now.
        processor.processORMMetadata(mode);
    }

    /**
     * Go through the jar file for this PersistenceUnitProcessor and process any
     * XML provided in it.
     */
    public static List<SEPersistenceUnitInfo> processPersistenceArchive(Archive archive, ClassLoader loader){
        URL puRootURL = archive.getRootURL();
        try (InputStream descriptorStream = archive.getDescriptorStream()) {
            return processPersistenceXML(puRootURL, descriptorStream, loader);
          } catch (Exception e) {
            throw PersistenceUnitLoadingException.exceptionLoadingFromUrl(puRootURL.toString(), e);
        }
    }

    /**
     * Build a persistence.xml file into a SEPersistenceUnitInfo object.
     * May eventually change this to use OX mapping as well.
     */
    private static List<SEPersistenceUnitInfo> processPersistenceXML(URL baseURL, InputStream input, ClassLoader loader){
        SAXParserFactory spf = XMLHelper.createParserFactory(false);
        spf.setValidating(true);

        XMLReader xmlReader = null;
        SAXParser sp = null;
        XMLExceptionHandler xmlErrorHandler = new XMLExceptionHandler();

        // create a SAX parser
        try {
            sp = spf.newSAXParser();

            try {
                sp.setProperty("http://java.sun.com/xml/jaxp/properties/schemaLanguage", XMLConstants.W3C_XML_SCHEMA_NS_URI);
            } catch (SAXException x) {
                AbstractSessionLog.getLog().log(SessionLog.FINE, SessionLog.JPA, "jaxp_sec_prop_not_supported", new Object[] {"http://java.sun.com/xml/jaxp/properties/schemaLanguage"});
                spf.setValidating(false);
                sp = spf.newSAXParser();
            }

        } catch (ParserConfigurationException | SAXException exc){
            throw XMLParseException.exceptionCreatingSAXParser(baseURL, exc);
        }

        // create an XMLReader
        try {
            xmlReader = sp.getXMLReader();
            xmlReader.setErrorHandler(xmlErrorHandler);
        } catch (org.xml.sax.SAXException exc){
            throw XMLParseException.exceptionCreatingXMLReader(baseURL, exc);
        }

        PersistenceContentHandler myContentHandler = new PersistenceContentHandler();
        xmlReader.setContentHandler(myContentHandler);

        EntityResolver resolver = new EntityResolver() {
            @Override
            public InputSource resolveEntity(String publicId, String systemId) {
                int idx = systemId.lastIndexOf('/');
                String name = idx < 0 ? systemId : systemId.substring(idx + 1);
                InputStream resource = PersistenceUnitProcessor.class.getResourceAsStream("/org/eclipse/persistence/jpa/" + name);
                return resource == null ? null : new InputSource(resource);
            }
        };

        xmlReader.setEntityResolver(resolver);
        InputSource inputSource = new InputSource(input);
        try{
            xmlReader.parse(inputSource);
        } catch (IOException exc){
            throw PersistenceUnitLoadingException.exceptionProcessingPersistenceXML(baseURL, exc);
        } catch (org.xml.sax.SAXException exc){
            // XMLErrorHandler will handle SAX exceptions
        }

        // handle any parse exceptions
        XMLException xmlError = xmlErrorHandler.getXMLException();
        if (xmlError != null) {
            throw PersistenceUnitLoadingException.exceptionProcessingPersistenceXML(baseURL, xmlError);
        }

        Iterator<SEPersistenceUnitInfo> persistenceInfos = myContentHandler.getPersistenceUnits().iterator();
        while (persistenceInfos.hasNext()){
            SEPersistenceUnitInfo info = persistenceInfos.next();
            info.setPersistenceUnitRootUrl(baseURL);
            info.setClassLoader(loader);
            info.setNewTempClassLoader(loader);
        }
        return myContentHandler.getPersistenceUnits();
    }

    public static void setArchiveFactory(ArchiveFactory factory){
        ARCHIVE_FACTORY = factory;
    }

    private static final String PU_NAME_SEPARATOR = "_";
    private static final String PU_HASH_SEPARATOR = "?";

    /**
     * Build the unique persistence name by concatenating the decoded URL with the persistence unit name.
     * A decoded URL is required while persisting on a multi-bytes OS.
     *
     * @param rootURL root {@link URL} of the persistence unit
     * @param puName name of the persistence unit
     * @param hash programmatically defined persistence unit hash
     *             or {@code null} when {@code persistence.xml} is source of the persistence unit
     * @return unique persistence unit name
     */
   public static String buildPersistenceUnitName(URL rootURL, String puName, String hash) {
       String urlPrefix = URLDecoder.decode(rootURL.toString(), StandardCharsets.UTF_8);
       StringBuilder fullPuName = new StringBuilder(
               urlPrefix.length()
                       + PU_NAME_SEPARATOR.length()
                       + puName.length()
                       + (hash != null ? (PU_HASH_SEPARATOR.length() + hash.length()) : 0))
               .append(urlPrefix)
               .append(PU_NAME_SEPARATOR)
               .append(puName);
       if (hash != null) {
           fullPuName.append(PU_HASH_SEPARATOR)
                   .append(hash);
       }
       return fullPuName.toString();
   }

    /**
     * @param file archive file URL. In case of a nested archive, this is
     * the URL of the innermost archive.
     * @param rootEntry a directory entry in the archive (or an empty string).
     * In case of a nested archive, this is the entry in the innermost archive.
     * @return true if the file-entry pair can be a persistence root according
     * to JPA Spec (8.2).
     */
    private static boolean isValidRootInArchive(String file, String rootEntry) {
        String extension = file.substring(Math.max(0, file.length() - 4));
        if (extension.equalsIgnoreCase(".jar")) {
            // For a JAR, the root can only be the archive itself.
            return rootEntry.isEmpty();
        } else if (extension.equalsIgnoreCase(".war")) {
            // For a WAR, the root can be:
            // 1. WEB-INF/classes
            // 2. One of a JARs inside the WEB-INF/lib
            // In the second case rootEntry is the entry in the innermost
            // archive, and file is the URL of that archive. Since
            // the innermost archive has to be a JAR (according to JPA Spec),
            // this case is handled by the previous branch.
            return rootEntry.equals(WEBINF_CLASSES_STR) || rootEntry.isEmpty();
        } else {
            return false;
        }
    }
}
