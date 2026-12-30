/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2025 Oracle and/or its affiliates. All rights reserved.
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
//     04/01/2011-2.3 Guy Pelletier
//       - 337323: Multi-tenant with shared schema support (part 2)
package org.eclipse.persistence.tools.weaving.jpa;

import java.io.IOException;
import java.io.Writer;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipException;

import jakarta.persistence.spi.ClassTransformer;
import jakarta.persistence.spi.PersistenceUnitInfo;
import jakarta.persistence.spi.TransformerException;

import org.eclipse.persistence.asm.ASMFactory;
import org.eclipse.persistence.asm.AnnotationVisitor;
import org.eclipse.persistence.asm.EclipseLinkClassVisitor;
import org.eclipse.persistence.asm.FieldVisitor;
import org.eclipse.persistence.asm.MethodVisitor;
import org.eclipse.persistence.internal.jpa.EntityManagerSetupImpl;
import org.eclipse.persistence.internal.jpa.StaticWeaveInfo;
import org.eclipse.persistence.internal.jpa.deployment.ArchiveFactoryImpl;
import org.eclipse.persistence.internal.jpa.deployment.PersistenceUnitProcessor;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.metadata.MetadataProcessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataFactory;
import org.eclipse.persistence.internal.jpa.weaving.PersistenceWeaver;
import org.eclipse.persistence.config.PersistenceUnitProperties;
import org.eclipse.persistence.jpa.exceptions.PersistenceUnitLoadingException;
import org.eclipse.persistence.logging.SessionLog;
import org.eclipse.persistence.jpa.Archive;

/**
* <p>
* <b>Description</b>: This class provides the implementation of class transformer by leveraging on the following existing APIs,
* <ul>
* <li> PersistenceUnitProcessor.processORMetadata() - get class descriptor.
* <li> PersistenceUnitProcessor.buildEntityList() - get entity classes lsit.
* <li> TransformerFactory.createTransformerAndModifyProject - get class transformer.
* </ul>
* <p>
* <b>Responsibilities</b>:
* <ul>
* <li> Create the classtransformer for each persistence unit individually and store them into the list.
* <li> Provide class transfom method to perform weaving function.
* </ul>
*/

public class StaticWeaveClassTransformer {
    private static final byte JAVA_17_CLASS_VERSION = 61;
    private static final Set<String> MANAGED_ANNOTATIONS = Set.of("Ljakarta/persistence/Entity;",
            "Ljakarta/persistence/Embeddable;", "Ljakarta/persistence/MappedSuperclass;");
    private ArrayList<ClassTransformer> classTransformers;
    /** Failures to read the metadata of classes which the unit lists, or maps in XML. */
    private final Map<String, Throwable> declaredFailures = new HashMap<>();
    /** The same for classes which the unit only found, they are managed only if they are annotated. */
    private final Map<String, Throwable> discoveredFailures = new HashMap<>();
    StaticWeaveInfo info;
    private ClassLoader aClassLoader;

    /**
     * Constructs an instance of StaticWeaveClassTransformer.
     */
    public StaticWeaveClassTransformer(URL inputArchiveURL,ClassLoader aclassloader) throws Exception {
        this(inputArchiveURL,null, aclassloader,null,SessionLog.OFF);
    }

    /**
     * Constructs an instance of StaticWeaveClassTransformer.
     */
    public StaticWeaveClassTransformer(URL inputArchiveURL, String persistenceXMLLocation, ClassLoader aclassloader, Writer logWriter, int loglevel) throws URISyntaxException,IOException {
        this.aClassLoader = aclassloader;
        this.info = new StaticWeaveInfo(logWriter, loglevel);
        buildClassTransformers(inputArchiveURL, persistenceXMLLocation, aclassloader);
    }

    /**
     * The method performs weaving function on the given class.
     * @return the converted(woven) class
     */
    public byte[] transform(String originalClassName, Class<?> originalClass, byte[] originalClassBytes)throws TransformerException {
        byte[] newClassBytes = null;
        // Like the JVM, call all of them: a class may access managed classes of several persistence units.
        // A managed class is still woven only once, by the first one.
        for(ClassTransformer transformer : classTransformers){
            byte[] transformedBytes = transformer.transform(aClassLoader, originalClassName, null, null, newClassBytes == null ? originalClassBytes : newClassBytes);
            if(transformedBytes!=null) {
                newClassBytes = transformedBytes;
            }
        }
        return newClassBytes;
    }

    /**
     * Weave the class like {@link #transform}, but let the caller handle errors.
     * @param className the name of the class, with dots
     * @return the woven class, or {@code null} if there is nothing to weave in the class
     */
    byte[] weave(String className, byte[] classBytes) throws TransformerException, IOException {
        String internalName = className.replace('.', '/');
        byte[] result = null;
        // A class may access managed classes of several persistence units, see transform
        for (ClassTransformer transformer : classTransformers) {
            byte[] input = result == null ? classBytes : result;
            byte[] wovenBytes;
            if (transformer instanceof PersistenceWeaver weaver) {
                wovenBytes = weaver.weave(aClassLoader, internalName, input);
            } else {
                wovenBytes = transformer.transform(aClassLoader, internalName, null, null, input);
            }
            if (wovenBytes != null) {
                result = wovenBytes;
            }
        }
        return result;
    }

    /**
     * @param className the name of the class, with dots
     * @return whether a persistence unit weaves this class as one of its managed classes
     */
    boolean isManaged(String className) {
        String internalName = className.replace('.', '/');
        return classTransformers.stream().anyMatch(transformer ->
                transformer instanceof PersistenceWeaver weaver && weaver.getClassDetailsMap().containsKey(internalName));
    }

    /**
     * The metadata of a class which can't be read, for example because it was compiled for a newer Java version or is
     * incomplete, is missing without an error, so the class is not woven.
     * @param className the name of the class, with dots
     * @return why the metadata of this managed class could not be read, or {@code null}
     */
    Throwable getMetadataFailure(String className, byte[] classBytes) {
        Throwable failure = declaredFailures.get(className);
        if (failure == null && discoveredFailures.containsKey(className) && isAnnotated(className, classBytes)) {
            failure = discoveredFailures.get(className);
        }
        return failure;
    }

    /** Remember the classes of the unit whose metadata could not be read, before the next unit is predeployed. */
    private void addMetadataFailures(EntityManagerSetupImpl emSetupImpl) {
        for (MetadataProcessor processor : emSetupImpl.getMetadataProcessors()) {
            MetadataFactory factory = processor.getMetadataFactory();
            if (factory == null || factory.getReadFailures().isEmpty()) {
                continue;
            }
            PersistenceUnitInfo unitInfo = processor.getProject().getPersistenceUnitInfo();
            boolean onlyXML = processor.getProject().isXMLMappingMetadataComplete();
            Set<String> declared = processor.getPersistenceUnitClassSetFromMappingFiles();
            Set<String> discovered = Set.of();
            if (!onlyXML) {
                declared.addAll(unitInfo.getManagedClassNames());
                discovered = PersistenceUnitProcessor.buildClassSet(unitInfo, new HashMap<>(0));
            }
            for (Map.Entry<String, Throwable> failure : factory.getReadFailures().entrySet()) {
                if (declared.contains(failure.getKey())) {
                    declaredFailures.put(failure.getKey(), failure.getValue());
                } else if (discovered.contains(failure.getKey())) {
                    discoveredFailures.put(failure.getKey(), failure.getValue());
                }
            }
        }
    }

    /**
     * The discovery returns each class file, also those which have nothing to do with persistence. The class may be
     * unreadable, so look for the name of an annotation in its bytes.
     */
    private static boolean isAnnotated(String className, byte[] classBytes) {
        // Versioned classes of a multi-release jar are not managed
        if (className.startsWith("META-INF.")) {
            return false;
        }
        ClassAnnotations annotations = new ClassAnnotations();
        if (classBytes.length > 8) {
            // The annotations of a class of a newer Java version can usually be read if it claims an older one
            byte[] bytes = classBytes.clone();
            bytes[6] = 0;
            bytes[7] = JAVA_17_CLASS_VERSION;
            try {
                ASMFactory.createClassReader(bytes).accept(annotations, 0);
            } catch (Exception e) {
                // Use what was read
            }
        }
        if (annotations.managed || annotations.complete) {
            return annotations.managed;
        }
        String content = new String(classBytes, StandardCharsets.ISO_8859_1);
        return MANAGED_ANNOTATIONS.stream().anyMatch(content::contains);
    }

    /** Collects whether a class is annotated as managed class. The class annotations are visited before the members. */
    private static final class ClassAnnotations extends EclipseLinkClassVisitor {

        private boolean managed;
        private boolean complete;

        private ClassAnnotations() {
            super();
            super.setCustomClassVisitor(this);
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            // Nothing to collect
        }

        @Override
        public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
            managed |= MANAGED_ANNOTATIONS.contains(desc);
            return null;
        }

        @Override
        public FieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
            complete = true;
            return null;
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
            complete = true;
            return null;
        }

        @Override
        public void visitEnd() {
            complete = true;
        }
    }

    /**
     * The method creates classtransformer list corresponding to each persistence unit.
     */
    private void buildClassTransformers(URL inputArchiveURL, String persistenceXMLLocation, ClassLoader aclassloader) throws URISyntaxException,IOException{
        if (classTransformers!=null) {
            return ;
        } else {
            classTransformers = new ArrayList<>();
        }
        Archive archive = null;
        try {

            archive = (new ArchiveFactoryImpl()).createArchive(inputArchiveURL, persistenceXMLLocation == null ? PersistenceUnitProperties.ECLIPSELINK_PERSISTENCE_XML_DEFAULT : persistenceXMLLocation, null);

            List<SEPersistenceUnitInfo> persistenceUnitsList =
            PersistenceUnitProcessor.processPersistenceArchive(archive, aclassloader);
            if (persistenceUnitsList==null) {
                throw PersistenceUnitLoadingException.couldNotGetUnitInfoFromUrl(inputArchiveURL);
            }
            Map<Object, Object> emptyMap = new HashMap<>(0);
            Iterator<SEPersistenceUnitInfo> persistenceUnitsIterator = persistenceUnitsList.iterator();
            while (persistenceUnitsIterator.hasNext()) {
                SEPersistenceUnitInfo unitInfo = persistenceUnitsIterator.next();
                //build class transformer.
                String puName = unitInfo.getPersistenceUnitName();
                String sessionName = (String)unitInfo.getProperties().get(PersistenceUnitProperties.SESSION_NAME);
                if (sessionName == null) {
                    sessionName = puName;
                }
                EntityManagerSetupImpl emSetupImpl = new EntityManagerSetupImpl(puName, sessionName);
                //indicates that predeploy is used for static weaving, also passes logging parameters
                emSetupImpl.setStaticWeaveInfo(this.info);
                ClassTransformer transformer = emSetupImpl.predeploy(unitInfo, emptyMap);
                addMetadataFailures(emSetupImpl);
                if (transformer != null) {
                    classTransformers.add(transformer);
                }
            }
        } catch (ZipException e) {
            throw StaticWeaveException.exceptionOpeningArchive(inputArchiveURL,e);
        } finally {
            if (archive != null) {
                archive.close();
            }
        }
    }
}
