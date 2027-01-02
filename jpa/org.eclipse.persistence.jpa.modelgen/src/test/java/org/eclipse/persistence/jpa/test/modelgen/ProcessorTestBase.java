/*
 * Copyright (c) 2026, 2027 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2018, 2026 Oracle and/or its affiliates. All rights reserved.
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
//     02/17/2018-2.7.2 Lukas Jungmann
//       - 531305: Canonical model generator fails to run on JDK9
package org.eclipse.persistence.jpa.test.modelgen;

import jakarta.annotation.Generated;
import jakarta.persistence.Entity;
import org.eclipse.persistence.internal.jpa.modelgen.CanonicalModelProcessor;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.rules.TestName;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaCompiler.CompilationTask;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import javax.annotation.processing.AbstractProcessor;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Compiles test classes with the metamodel generator.
 */
public abstract class ProcessorTestBase {

    @Rule
    public final TestName testMethod = new TestName();

    /** A test can use another compiler. */
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

    /** Folders with classes which were compiled before. */
    final List<File> compiledClasses = new ArrayList<>();

    /** The folder of the current test, no other test uses it. */
    File workDir;

    @Before
    public void prepare() throws IOException {
        workDir = new File(System.getProperty("run.dir"), getClass().getSimpleName() + File.separator + testMethod.getMethodName());
        if (workDir.exists()) {
            delete(workDir);
        }
        Files.createDirectories(workDir.toPath());
    }

    List<String> getFullJavacOptions(boolean useStaticFactory) {
        // The generated classes are only compiled, and seen in a further round, with -proc:full.
        return List.of("-proc:full", "-Aeclipselink.logging.level.processor=OFF",
                "-Aeclipselink.canonicalmodel.use_static_factory=" + useStaticFactory);
    }

    List<String> getJavacOptions(String... opts) {
        List<String> result = new ArrayList<>();
        result.add("-proc:only");
        result.add("-Aeclipselink.canonicalmodel.use_static_factory=false");
        result.addAll(Arrays.asList(opts));
        System.out.println("OPTIONS: " + result);
        return result;
    }

    /**
     * Compile the generated classes too.
     */
    List<String> getFullJavacOptions() {
        List<String> result = getJavacOptions("-Aeclipselink.logging.level.processor=OFF");
        result.set(result.indexOf("-proc:only"), "-proc:full");
        return result;
    }

    /**
     * Return the types of the fields of a compiled class by name.
     */
    static Map<String, String> getFieldTypes(Result result, String className) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(new URL[] {result.binOut.toURI().toURL()}, Entity.class.getClassLoader())) {
            return Stream.of(loader.loadClass(className).getDeclaredFields())
                    .collect(Collectors.toMap(Field::getName, field -> field.getGenericType().getTypeName()));
        }
    }

    static List<String> getFields(Result result, String entity, String prefix) throws IOException {
        try (Stream<String> lines = Files.lines(result.srcOut.toPath().resolve(entity + "_.java"))) {
            return lines.map(String::trim).filter(line -> line.startsWith(prefix))
                    .map(line -> line.substring(prefix.length(), line.length() - 1)).sorted().toList();
        }
    }

    Result runProject(String name, List<String> options, List<JavaFileObject> sources, String pxmlStr, String oxmlStr,
            AbstractProcessor... otherProcessors) throws Exception {
        File runDir = new File(workDir, name);
        File srcOut = new File(runDir, "src");
        srcOut.mkdirs();
        File cpDir = new File(runDir, "cp");
        cpDir.mkdirs();
        File pxml = new File(cpDir, "META-INF/persistence.xml");
        pxml.getParentFile().mkdirs();
        try (BufferedWriter writer = Files.newBufferedWriter(pxml.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            writer.write(pxmlStr, 0, pxmlStr.length());
        } catch (IOException x) {
            throw x;
        }
        File oxml = new File(cpDir, "META-INF/orm.xml");
        try (BufferedWriter writer = Files.newBufferedWriter(oxml.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            writer.write(oxmlStr, 0, oxmlStr.length());
        } catch (IOException x) {
            throw x;
        }
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

        StandardJavaFileManager sfm = compiler.getStandardFileManager(diagnostics, null, null);
        URL apiUrl = Entity.class.getProtectionDomain().getCodeSource().getLocation();
        URL generatedUrl = Generated.class.getProtectionDomain().getCodeSource().getLocation();
        List<File> classPath = new ArrayList<>(List.of(new File(apiUrl.getFile()), new File(generatedUrl.getFile()), cpDir));
        classPath.addAll(compiledClasses);
        sfm.setLocation(StandardLocation.CLASS_PATH, classPath);
        sfm.setLocation(StandardLocation.SOURCE_OUTPUT, Collections.singleton(srcOut));
        sfm.setLocation(StandardLocation.CLASS_OUTPUT, Arrays.asList(cpDir));

        CompilationTask task = compiler.getTask(new PrintWriter(System.out), sfm, diagnostics,
                options, null, sources);
        // A test can bring its own model processor.
        Stream<AbstractProcessor> modelProcessor = Stream.of(otherProcessors).anyMatch(CanonicalModelProcessor.class::isInstance)
                ? Stream.empty() : Stream.of(new CanonicalModelProcessor());
        task.setProcessors(Stream.concat(modelProcessor, Stream.of(otherProcessors)).toList());
        boolean result = task.call();

        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            System.out.println(diagnostic);
            String msg = diagnostic.getMessage(null);
            Assert.assertFalse(msg,
                    msg.contains("The following options were not recognized by any processor:"));
        }
        return new Result(srcOut, cpDir, result,
                diagnostics.getDiagnostics().stream().map(d -> d.getMessage(null)).toList());
    }

    List<JavaFileObject> getSources(Path file) throws IOException {
        List<JavaFileObject> sources = new ArrayList<>();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, null)) {
            fileManager.getJavaFileObjects(file).forEach(sources::add);
        }
        return sources;
    }

    static class TestFO extends SimpleJavaFileObject {
        private final String text;

        public TestFO(String name, String code) {
            super(URI.create("string:///" + name.replace('.','/') + Kind.SOURCE.extension),
                    Kind.SOURCE);
            this.text = code;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return text;
        }
    }

    static class Result {
        File srcOut, binOut;
        boolean success;
        List<String> messages;
        Result(File srcOut, File binOut, boolean success, List<String> messages) {
            this.srcOut = srcOut;
            this.binOut = binOut;
            this.success = success;
            this.messages = messages;
        }
    }

    static final String PXML32 = """
            <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
              xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
              xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence
                https://jakarta.ee/xml/ns/persistence/persistence_3_2.xsd"
              version="3.2">
                 <persistence-unit name="sample-pu" transaction-type="RESOURCE_LOCAL">
                      <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                      <exclude-unlisted-classes>false</exclude-unlisted-classes>
                      <properties>
                      </properties>
                 </persistence-unit>
            </persistence>""";

    static final String OXML32 = """
            <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence/orm https://jakarta.ee/xml/ns/persistence/orm/orm_3_2.xsd"
                         version="3.2"></entity-mappings>""";

    static final String PXML40 = """
            <persistence xmlns="https://jakarta.ee/xml/ns/persistence"
              xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
              xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence
                https://jakarta.ee/xml/ns/persistence/persistence_4_0.xsd"
              version="4.0">
                 <persistence-unit name="sample-pu" transaction-type="RESOURCE_LOCAL">
                      <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                      <exclude-unlisted-classes>false</exclude-unlisted-classes>
                      <properties>
                      </properties>
                 </persistence-unit>
            </persistence>""";

    static final String OXML40 = """
            <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence/orm https://jakarta.ee/xml/ns/persistence/orm/orm_4_0.xsd"
                         version="4.0"></entity-mappings>""";

    static void delete(File dir) throws IOException {
        Files.walkFileTree(dir.toPath(), new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

}
