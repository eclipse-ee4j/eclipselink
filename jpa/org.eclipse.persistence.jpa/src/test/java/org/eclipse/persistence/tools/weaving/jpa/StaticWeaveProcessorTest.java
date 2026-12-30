/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */
package org.eclipse.persistence.tools.weaving.jpa;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;

import jakarta.persistence.Entity;

import org.eclipse.persistence.config.SystemProperties;
import org.eclipse.persistence.internal.jpa.weaving.StaticWeaveDirectoryOutputHandler;
import org.eclipse.persistence.logging.AbstractSessionLog;
import org.eclipse.persistence.logging.SessionLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Static weaving has to weave the classes of the source, and must not hide that it could not weave one of them.
 */
public class StaticWeaveProcessorTest {

    private static final String WOVEN = "_persistence_";

    private static final String OWNER = """
            package m;
            import jakarta.persistence.*;
            @Entity public class Owner {
                @Id private long id;
                private String name;
                public String getName() { return name; }
            }""";

    private static final String ITEM = """
            package m;
            import jakarta.persistence.*;
            @Entity public class Item {
                @Id private long id;
                @ManyToOne(fetch = FetchType.LAZY) private Owner owner;
                public Owner getOwner() { return owner; }
            }""";

    /** The frames of the method need the common superclass of A and B. */
    private static final String BROKEN = """
            package m;
            import jakarta.persistence.*;
            @Entity public class Broken {
                @Id private long id;
                public int choose(boolean first) {
                    dep.Base value = first ? new dep.A() : new dep.B();
                    return value.hashCode();
                }
            }""";

    private static final String[] DEP = {
            "package dep; public class Base {}",
            "package dep; public class A extends Base {}",
            "package dep; public class B extends Base {}",
            "package dep; public interface Marker {}"};

    @TempDir
    Path temp;

    private int logLevel;

    @BeforeEach
    void saveLogLevel() {
        logLevel = AbstractSessionLog.getLog().getLevel();
    }

    @AfterEach
    void restoreLog() {
        AbstractSessionLog.getLog().setLevel(logLevel);
        AbstractSessionLog.getLog().setWriter(new PrintWriter(System.out));
        System.clearProperty(SystemProperties.WEAVING_STATIC_FAIL_ON_ERROR);
    }

    @Test
    void entityWithMissingInterfaceIsWoven() throws Exception {
        Path source = unit("src", "m.Owner");
        compile(source, compileDependencies(), OWNER.replace("class Owner", "class Owner implements dep.Marker"));
        Path target = temp.resolve("out");

        new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving();

        assertWoven(target, "m/Owner.class");
    }

    @Test
    void bytesComeFromTheSource() throws Exception {
        Path old = temp.resolve("old");
        compile(old, null, OWNER);
        Path source = unit("src", "m.Owner");
        compile(source, null, OWNER.replace("private String name;", "private String name; private String added;"));
        Path target = temp.resolve("out");

        StaticWeaveProcessor processor = new StaticWeaveProcessor(source.toFile(), target.toFile());
        try (URLClassLoader loader = loader(old)) {
            processor.setClassLoader(loader);
            processor.performWeaving();
        }

        assertWoven(target, "m/Owner.class");
        // The method exists only if the metadata was read from the source too
        assertContains(target, "m/Owner.class", "_persistence_get_added");
    }

    @Test
    void classesAreNotLoaded() throws Exception {
        Path source = unit("src", "m.Owner");
        compile(source, compileDependencies(), OWNER, "package m; public class Helper extends dep.Base {}");
        Path target = temp.resolve("out");

        List<String> loaded = new ArrayList<>();
        ClassLoader parent = new ClassLoader(getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                loaded.add(name);
                return super.loadClass(name, resolve);
            }
        };
        StringWriter log = new StringWriter();
        StaticWeaveProcessor processor = new StaticWeaveProcessor(source.toFile(), target.toFile());
        processor.setClassLoader(parent);
        processor.setLog(log);
        processor.performWeaving();

        assertWoven(target, "m/Owner.class");
        assertSame(source, target, "m/Helper.class");
        assertFalse(loaded.contains("m.Helper"), loaded.toString());
        assertEquals("", log.toString());
    }

    @Test
    void failsIfClassIsNotWoven() throws Exception {
        Path source = brokenUnit();
        Path target = temp.resolve("out");

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving());

        assertEquals(StaticWeaveException.EXCEPTION_CLASSES_NOT_WOVEN, e.getErrorCode());
        assertTrue(e.getMessage().contains("m.Broken"), e.getMessage());
        // ASM names dep/A, the ClassFile API only A
        assertTrue(e.getMessage().matches("(?s).*(dep/|class )[AB]\\b.*"), "names the missing class: " + e.getMessage());
        assertFalse(e.getMessage().contains("m.Owner"), e.getMessage());
        // The other classes are processed
        assertWoven(target, "m/Owner.class");
        assertSame(source, target, "m/Broken.class");
    }

    @Test
    void failsWithLogLevelOff() throws Exception {
        StaticWeaveProcessor processor = new StaticWeaveProcessor(brokenUnit().toFile(), temp.resolve("out").toFile());
        processor.setLogLevel(SessionLog.OFF);

        assertThrows(StaticWeaveException.class, processor::performWeaving);
    }

    @Test
    void warnsIfFailuresAreAllowed() throws Exception {
        Path source = brokenUnit();
        Path target = temp.resolve("out");
        StringWriter log = new StringWriter();

        StaticWeaveProcessor processor = new StaticWeaveProcessor(source.toFile(), target.toFile());
        processor.setLog(log);
        processor.setFailOnError(false);
        processor.performWeaving();

        assertTrue(log.toString().contains("m.Broken"), log.toString());
        assertWoven(target, "m/Owner.class");
        assertSame(source, target, "m/Broken.class");
    }

    @Test
    void systemPropertyIsTheDefault() throws Exception {
        Path source = brokenUnit();
        System.setProperty(SystemProperties.WEAVING_STATIC_FAIL_ON_ERROR, "false");

        assertDoesNotThrow(() -> new StaticWeaveProcessor(source.toFile(), temp.resolve("a").toFile()).performWeaving());

        StaticWeaveProcessor processor = new StaticWeaveProcessor(source.toFile(), temp.resolve("b").toFile());
        processor.setFailOnError(true);
        assertThrows(StaticWeaveException.class, processor::performWeaving);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failsIfClassIsUnreadable(boolean listed) throws Exception {
        Path source = listed ? unit("src", "m.Owner") : unit("src");
        if (!listed) {
            discoverClasses(source);
        }
        compile(source, null, OWNER);
        makeUnreadable(source.resolve("m/Owner.class"));

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), temp.resolve("out").toFile()).performWeaving());
        assertTrue(e.getMessage().contains("m.Owner"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failsIfClassIsTruncated(boolean listed) throws Exception {
        Path source = listed ? unit("src", "m.Owner") : unit("src");
        if (!listed) {
            discoverClasses(source);
        }
        compile(source, null, OWNER);
        Path file = source.resolve("m/Owner.class");
        byte[] bytes = Files.readAllBytes(file);
        Files.write(file, Arrays.copyOf(bytes, bytes.length * 3 / 4));

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), temp.resolve("out").toFile()).performWeaving());
        assertTrue(e.getMessage().contains("m.Owner"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Embeddable", "MappedSuperclass"})
    void failsIfDiscoveredClassIsUnreadable(String annotation) throws Exception {
        Path source = unit("src");
        discoverClasses(source);
        compile(source, null, OWNER, "package m; @jakarta.persistence." + annotation + " public class Part { String name; }");
        makeUnreadable(source.resolve("m/Part.class"));

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), temp.resolve("out").toFile()).performWeaving());
        assertTrue(e.getMessage().contains("m.Part"), e.getMessage());
    }

    @Test
    void failsIfListedClassWithoutAnnotationIsUnreadable() throws Exception {
        Path source = unit("src", "m.Owner", "m.Listed");
        compile(source, null, OWNER, "package m; public class Listed {}");
        makeUnreadable(source.resolve("m/Listed.class"));

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), temp.resolve("out").toFile()).performWeaving());
        assertTrue(e.getMessage().contains("m.Listed"), e.getMessage());
    }

    @Test
    void unreadableFilesWhichAreNotManagedAreNoFailure() throws Exception {
        Path source = unit("src");
        discoverClasses(source);
        compile(source, null, OWNER, "package m; public class Helper { jakarta.persistence.EntityManager em; }");
        makeUnreadable(source.resolve("m/Helper.class"));
        Files.createDirectories(source.resolve("templates"));
        Files.writeString(source.resolve("templates/Empty.class"), "");
        Files.writeString(source.resolve("templates/Text.class"), "class ${name} {}");
        // An entity for a newer Java version in a multi-release jar
        Path versioned = Files.createDirectories(source.resolve("META-INF/versions/99/m")).resolve("Owner.class");
        Files.copy(source.resolve("m/Owner.class"), versioned);
        makeUnreadable(versioned);
        Path target = temp.resolve("out");

        new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving();

        assertWoven(target, "m/Owner.class");
        assertSame(source, target, "m/Helper.class");
        assertSame(source, target, "templates/Empty.class");
        assertSame(source, target, "templates/Text.class");
        assertSame(source, target, "META-INF/versions/99/m/Owner.class");
    }

    @Test
    void wovenClassWithMissingDependencyIsNoFailure() throws Exception {
        Path source = brokenUnit();
        Path dependencies = compileDependencies();
        StaticWeaveProcessor processor = new StaticWeaveProcessor(source.toFile(), source.toFile());
        try (URLClassLoader loader = loader(dependencies)) {
            processor.setClassLoader(loader);
            processor.performWeaving();
        }
        assertWoven(source, "m/Broken.class");
        byte[] first = Files.readAllBytes(source.resolve("m/Broken.class"));

        new StaticWeaveProcessor(source.toFile(), source.toFile()).performWeaving();

        assertArrayEquals(first, Files.readAllBytes(source.resolve("m/Broken.class")));
    }

    @Test
    void recordWithMissingDependencyIsNoFailure() throws Exception {
        Path source = unit("src", "m.Holder", "m.Part");
        compile(source, compileDependencies(), """
                package m;
                import jakarta.persistence.*;
                @Embeddable public record Part(int number) {
                    public int choose(boolean first) {
                        dep.Base value = first ? new dep.A() : new dep.B();
                        return value.hashCode();
                    }
                }""", """
                package m;
                import jakarta.persistence.*;
                @Entity public class Holder {
                    @Id private long id;
                    @Embedded private Part part;
                    public Part getPart() { return part; }
                }""");
        Path target = temp.resolve("out");

        new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving();

        assertWoven(target, "m/Holder.class");
        assertSame(source, target, "m/Part.class");
    }

    /** A build daemon weaves the same jar again and again. The JVM caches jar files which are read with a URL. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void jarRebuiltInTheSameJvm(boolean added) throws Exception {
        String extended = OWNER.replace("private String name;",
                "private String name; private String added; public String getAdded() { return added; }");
        Path source = temp.resolve("source.jar");
        Path first = unit("first", "m.Owner");
        compile(first, null, added ? OWNER : extended);
        jar(first, source);
        new StaticWeaveProcessor(source.toFile(), temp.resolve("a").toFile()).performWeaving();
        assertWoven(temp.resolve("a"), "m/Owner.class");

        Files.delete(source);
        Path second = unit("second", "m.Owner");
        compile(second, null, added ? extended : OWNER);
        jar(second, source);
        new StaticWeaveProcessor(source.toFile(), temp.resolve("b").toFile()).performWeaving();

        assertWoven(temp.resolve("b"), "m/Owner.class");
        assertEquals(added, contains(temp.resolve("b"), "m/Owner.class", "_persistence_get_added"));
    }

    /** The class loader must not follow the manifest of the source, the bytes don't do that either. */
    @Test
    void manifestOfTheSourceIsIgnored() throws Exception {
        String parent = "package m; import jakarta.persistence.*; @MappedSuperclass public class Parent { @Id long id; protected String a; }";
        Path stale = temp.resolve("stale");
        compile(stale, null, parent.replace("protected String a;", ""));
        jar(stale, temp.resolve("stale.jar"));
        Path current = temp.resolve("current");
        compile(current, null, parent);

        Path classes = unit("classes", "m.Owner", "m.Child");
        compile(classes, current, OWNER, """
                package m;
                @jakarta.persistence.Entity public class Child extends Parent {
                    public String read() { return a; }
                }""");
        Path newer = classes.resolve("META-INF/versions/9");
        compile(newer, null, OWNER.replace("private String name;", "private String name; private String added;"));
        Files.writeString(classes.resolve("META-INF/MANIFEST.MF"),
                "Manifest-Version: 1.0\nClass-Path: stale.jar\nMulti-Release: true\n");
        Path source = temp.resolve("source.jar");
        jar(classes, source);
        Path target = temp.resolve("out");

        StaticWeaveProcessor processor = new StaticWeaveProcessor(source.toFile(), target.toFile());
        try (URLClassLoader loader = loader(current)) {
            processor.setClassLoader(loader);
            processor.performWeaving();
        }

        assertWoven(target, "m/Owner.class");
        assertFalse(contains(target, "m/Owner.class", "_persistence_get_added"));
        assertContains(target, "m/Child.class", "_persistence_get_a");
    }

    @Test
    void repeatedWeavingInPlace() throws Exception {
        Path source = unit("src", "m.Owner", "m.Item");
        compile(source, null, OWNER, ITEM, "package m; public class Helper {}");

        new StaticWeaveProcessor(source.toFile(), source.toFile()).performWeaving();
        assertWoven(source, "m/Owner.class");
        assertWoven(source, "m/Item.class");
        byte[] first = Files.readAllBytes(source.resolve("m/Item.class"));

        new StaticWeaveProcessor(source.toFile(), source.toFile()).performWeaving();
        assertArrayEquals(first, Files.readAllBytes(source.resolve("m/Item.class")));
    }

    /** The second unit, or the second run, gets a class which is already woven. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void restEntityIsWovenOnce(int units) throws Exception {
        Path source = unit("src", "m.Owner", "m.Item");
        Path xml = source.resolve("META-INF/persistence.xml");
        String content = Files.readString(xml).replace("</persistence-unit>",
                "<properties><property name=\"eclipselink.weaving.rest\" value=\"true\"/></properties></persistence-unit>");
        if (units == 2) {
            String unit = content.substring(content.indexOf("<persistence-unit "), content.indexOf("</persistence>"));
            content = content.replace("</persistence>", unit.replace("\"static-weaving\"", "\"other\"") + "</persistence>");
        }
        Files.writeString(xml, content);
        compile(source, null, OWNER, ITEM);

        new StaticWeaveProcessor(source.toFile(), source.toFile()).performWeaving();
        assertContains(source, "m/Item.class", "_persistence_getRelationships");
        byte[] first = Files.readAllBytes(source.resolve("m/Item.class"));

        new StaticWeaveProcessor(source.toFile(), source.toFile()).performWeaving();
        assertArrayEquals(first, Files.readAllBytes(source.resolve("m/Item.class")));
    }

    @Test
    void managedClassesOutsideOfTheSourceAreNoFailure() throws Exception {
        Path library = temp.resolve("library");
        compile(library, null, OWNER);
        Path source = unit("src", "m.Owner", "m.Item");
        compile(source, library, ITEM);
        Path target = temp.resolve("out");

        StaticWeaveProcessor processor = new StaticWeaveProcessor(source.toFile(), target.toFile());
        try (URLClassLoader loader = loader(library)) {
            processor.setClassLoader(loader);
            processor.performWeaving();
        }

        assertWoven(target, "m/Item.class");
        assertFalse(Files.exists(target.resolve("m/Owner.class")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a#1", "a%20b", "a b", "a+b"})
    void specialCharactersInDirectories(String name) throws Exception {
        Path base = Files.createDirectory(temp.resolve(name));
        Path source = unit(name + "/src", "m.Owner");
        compile(source, null, OWNER);
        Files.write(source.resolve("data.bin"), new byte[] {1, 2, 3});
        Path target = base.resolve("out");
        // An empty target exists, so that both ways to address it are used
        Files.createDirectory(target);

        new StaticWeaveProcessor(source.toString(), target.toString()).performWeaving();

        assertWoven(target, "m/Owner.class");
        assertSame(source, target, "data.bin");
    }

    @ParameterizedTest
    @ValueSource(strings = {"a#1", "a%20b", "a b"})
    void specialCharactersInJarAndPersistenceInfo(String name) throws Exception {
        Path base = Files.createDirectory(temp.resolve(name));
        Path classes = temp.resolve("classes");
        compile(classes, null, OWNER);
        Path source = base.resolve("source.jar");
        jar(classes, source);
        Path info = unit(name + "/info", "m.Owner");
        Path target = base.resolve("target.jar");

        StaticWeaveProcessor processor = new StaticWeaveProcessor(source.toString(), target.toString());
        processor.setPersistenceInfo(info.toString());
        processor.performWeaving();

        try (JarFile jar = new JarFile(target.toFile())) {
            byte[] bytes = jar.getInputStream(jar.getEntry("m/Owner.class")).readAllBytes();
            assertTrue(new String(bytes, StandardCharsets.ISO_8859_1).contains(WOVEN));
        }

        Path directory = base.resolve("directory");
        processor = new StaticWeaveProcessor(source.toFile(), directory.toFile());
        processor.setPersistenceInfo(info.toFile());
        processor.performWeaving();
        assertWoven(directory, "m/Owner.class");
    }

    /** The last entry has the path of the target directory as its prefix. */
    @ParameterizedTest
    @ValueSource(strings = {"../evil.txt", "m/../../evil.txt", "../evil/evil.txt", "../evil/Evil.class", "../out-evil.txt"})
    void entriesOutsideOfTheTargetAreRefused(String name) throws Exception {
        Path source = jarWithEntry(name);
        Path parent = Files.createDirectory(temp.resolve("parent"));

        IOException e = assertThrows(IOException.class,
                () -> new StaticWeaveProcessor(source.toFile(), parent.resolve("out").toFile()).performWeaving());

        assertTrue(e.getMessage().contains("outside of the target directory"), e.getMessage());
        try (Stream<Path> files = Files.list(parent)) {
            assertEquals(List.of(parent.resolve("out")), files.toList());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"a..b/c..d.txt", "..a/b.txt", "m/../inside.txt"})
    void dotsInNamesAreAllowed(String name) throws Exception {
        Path source = jarWithEntry(name);
        // The path of the target contains ".." too
        Path target = Files.createDirectory(temp.resolve("parent")).resolve("../out");

        new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving();

        assertWoven(target, "m/Owner.class");
        assertEquals("content", Files.readString(target.resolve(name)));
    }

    @Test
    void helperWithFieldOfAnnotationTypeIsNoFailure() throws Exception {
        Path source = unit("src", "m.Owner");
        discoverClasses(source);
        compile(source, null, OWNER, "package m; public class Helper { jakarta.persistence.Entity entity; }");
        makeUnreadable(source.resolve("m/Helper.class"));
        Path target = temp.resolve("out");

        new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving();

        assertSame(source, target, "m/Helper.class");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void classExcludedByCompleteXmlMetadataIsNoFailure(boolean listed) throws Exception {
        Path source = listed ? unit("src", "m.Owner", "m.Item") : unit("src");
        if (!listed) {
            discoverClasses(source);
        }
        compile(source, null, OWNER, ITEM);
        Files.writeString(source.resolve("META-INF/orm.xml"), """
                <entity-mappings xmlns="https://jakarta.ee/xml/ns/persistence/orm" version="3.0">
                <persistence-unit-metadata><xml-mapping-metadata-complete/></persistence-unit-metadata>
                <entity class="m.Owner" access="FIELD"><attributes><id name="id"/></attributes></entity>
                </entity-mappings>""");
        makeUnreadable(source.resolve("m/Item.class"));

        new StaticWeaveProcessor(source.toFile(), temp.resolve("out").toFile()).performWeaving();

        assertWoven(temp.resolve("out"), "m/Owner.class");
    }

    @Test
    void unlistedClassExcludedByCompositeMemberIsNoFailure() throws Exception {
        Path source = compositeMember(OWNER, ITEM);
        makeUnreadable(source.resolve("m/Item.class"));

        weaveComposite(source);
    }

    @Test
    void failsIfClassOfCompositeMemberIsTruncated() throws Exception {
        Path source = compositeMember(OWNER, ITEM);
        Path owner = source.resolve("m/Owner.class");
        Files.write(owner, Arrays.copyOf(Files.readAllBytes(owner), 100));

        StaticWeaveException e = assertThrows(StaticWeaveException.class, () -> weaveComposite(source));

        assertTrue(e.getMessage().contains("m.Owner"), e.getMessage());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failsIfFieldDescriptorIsMalformed(boolean listed) throws Exception {
        Path source = listed ? unit("src", "m.Owner") : unit("src");
        if (!listed) {
            discoverClasses(source);
        }
        compile(source, null, OWNER);
        Path owner = source.resolve("m/Owner.class");
        byte[] bytes = Files.readAllBytes(owner);
        // The descriptor "J" of the id becomes an incomplete object descriptor of the same length
        int offset = new String(bytes, StandardCharsets.ISO_8859_1).indexOf("\001\000\001J");
        assertTrue(offset >= 0);
        bytes[offset + 3] = 'L';
        Files.write(owner, bytes);

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), temp.resolve("out").toFile()).performWeaving());

        assertTrue(e.getMessage().contains("m.Owner"), e.getMessage());
    }

    /** The access to the outer entity is woven, which must not hide that the nested entity itself is not. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failsIfNestedEntityWithAccessIsMalformed(boolean listed) throws Exception {
        Path source = listed ? unit("src", "m.Nest", "m.Nest$Part") : unit("src");
        if (!listed) {
            discoverClasses(source);
        }
        compile(source, null, """
                package m;
                import jakarta.persistence.*;
                @Entity public class Nest {
                    @Id private long id;
                    private String name;
                    @Entity public static class Part {
                        @Id long id;
                        String read(Nest nest) { return nest.name; }
                    }
                }""");
        Path part = source.resolve("m/Nest$Part.class");
        byte[] bytes = Files.readAllBytes(part);
        // The descriptor "J" of the id becomes an incomplete object descriptor of the same length
        int offset = new String(bytes, StandardCharsets.ISO_8859_1).indexOf("\001\000\001J");
        assertTrue(offset >= 0);
        bytes[offset + 3] = 'L';
        Files.write(part, bytes);
        Path target = temp.resolve("out");

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving());

        assertEquals(StaticWeaveException.EXCEPTION_CLASSES_NOT_WOVEN, e.getErrorCode());
        assertTrue(e.getMessage().contains("m.Nest$Part"), e.getMessage());
        assertEquals(-1, Files.mismatch(part, target.resolve("m/Nest$Part.class")));
    }

    @Test
    void resourcesAreStreamed() throws Exception {
        Path source = unit("src", "m.Owner");
        Path target = temp.resolve("out");
        Files.createDirectories(target);
        InputStream stream = new ByteArrayInputStream(new byte[] {1, 2, 3}) {
            @Override
            public byte[] readAllBytes() {
                throw new AssertionError("The resource is read into memory");
            }
        };

        new StaticWeaveDirectoryOutputHandler(source.toUri().toURL(), target.toUri().toURL())
                .addEntry(stream, new JarEntry("resource.bin"));

        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(target.resolve("resource.bin")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"out", "out.jar"})
    void corruptSourceJarIsReported(String name) throws Exception {
        Path source = Files.writeString(temp.resolve("source.jar"), "not a jar");
        Path target = temp.resolve(name);

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving());

        assertEquals(StaticWeaveException.EXCEPTION_OPENNING_ARCHIVE, e.getErrorCode());
        assertEquals(source.toUri().toURL().toString(), e.getResourceName());
        assertFalse(Files.isRegularFile(target), "The target jar is created");
    }

    @Test
    void targetUrlWithoutTrailingSlash() throws Exception {
        Path source = unit("src", "m.Owner");
        compile(source, null, OWNER);
        Path target = Files.createDirectory(temp.resolve("out"));
        String url = target.toUri().toString();

        new StaticWeaveProcessor(source.toUri().toURL(),
                URI.create(url.substring(0, url.length() - 1)).toURL()).performWeaving();

        assertWoven(target, "m/Owner.class");
    }

    @Test
    void commandLine() throws Exception {
        Path source = brokenUnit();
        Path dependencies = compileDependencies();

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> StaticWeave.main(new String[] {source.toString(), temp.resolve("a").toString()}));
        assertTrue(e.getMessage().contains("m.Broken"), e.getMessage());
        assertTrue(e.getMessage().contains("[" + source + ", "), "names the arguments: " + e.getMessage());

        StaticWeave.main(new String[] {"-loglevel", "OFF", "-failonerror", "false",
                source.toString(), temp.resolve("b").toString()});
        assertSame(source, temp.resolve("b"), "m/Broken.class");

        StaticWeave.main(new String[] {"-classpath", dependencies.toString(),
                source.toString(), temp.resolve("c").toString()});
        assertWoven(temp.resolve("c"), "m/Broken.class");
    }

    @Test
    void antTask() throws Exception {
        Path source = brokenUnit();

        StaticWeaveAntTask failing = new StaticWeaveAntTask();
        failing.setSource(source.toString());
        failing.setTarget(temp.resolve("a").toString());
        StaticWeaveException e = assertThrows(StaticWeaveException.class, failing::execute);
        assertTrue(e.getMessage().contains("m.Broken"), e.getMessage());

        StaticWeaveAntTask tolerant = new StaticWeaveAntTask();
        tolerant.setSource(source.toString());
        tolerant.setTarget(temp.resolve("b").toString());
        tolerant.setLogLevel("OFF");
        tolerant.setFailOnError(false);
        tolerant.execute();
        assertSame(source, temp.resolve("b"), "m/Broken.class");
    }

    private Path jarWithEntry(String name) throws IOException {
        Path classes = unit("classes", "m.Owner");
        compile(classes, null, OWNER);
        Path jar = temp.resolve("source.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String entry : List.of("META-INF/persistence.xml", "m/Owner.class")) {
                out.putNextEntry(new JarEntry(entry));
                Files.copy(classes.resolve(entry), out);
                out.closeEntry();
            }
            out.putNextEntry(new JarEntry(name));
            out.write("content".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    private static final String NEST = """
            package m;
            import jakarta.persistence.*;
            @Entity public class Nest {
                @Id private long id;
                private String name;
                static void check() { }
                public static class Editor {
                    public void rename(Nest nest) { nest.name = "x"; }
                    public static void other() { check(); }
                }
            }""";

    @Test
    void nestedClassIsWoven() throws Exception {
        Path source = unit("src", "m.Nest");
        compile(source, null, NEST);
        Path target = temp.resolve("out");

        new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving();

        assertContains(target, "m/Nest$Editor.class", "_persistence_set_name");
    }

    /** Nothing is known about the class, so it is treated like any other class which has nothing to do with persistence. */
    @Test
    void unreadableNestedClassIsCopied() throws Exception {
        Path source = unit("src", "m.Nest");
        compile(source, null, NEST);
        Path nested = source.resolve("m/Nest$Editor.class");
        byte[] bytes = Files.readAllBytes(nested);
        Files.write(nested, java.util.Arrays.copyOf(bytes, bytes.length / 2));
        Path target = temp.resolve("out");

        new StaticWeaveProcessor(source.toFile(), target.toFile()).performWeaving();

        assertContains(target, "m/Nest.class", "_persistence_set_name");
        assertEquals(-1, Files.mismatch(nested, target.resolve("m/Nest$Editor.class")));
    }

    /** The first method accesses the entity, the second one can not be read. */
    @Test
    void failsIfAccessInNestedClassIsNotWoven() throws Exception {
        Path source = unit("src", "m.Nest");
        compile(source, null, NEST);
        Path nested = source.resolve("m/Nest$Editor.class");
        String content = new String(Files.readAllBytes(nested), java.nio.charset.StandardCharsets.ISO_8859_1);
        // invokestatic and return
        String broken = content.replaceFirst("(?s)\u00B8..\u00B1", "\u00B8\u00FF\u00FF\u00B1");
        assertNotEquals(content, broken);
        Files.write(nested, broken.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));

        StaticWeaveException e = assertThrows(StaticWeaveException.class,
                () -> new StaticWeaveProcessor(source.toFile(), temp.resolve("out").toFile()).performWeaving());

        assertTrue(e.getMessage().contains("m.Nest$Editor"), e.getMessage());
    }

    private Path brokenUnit() throws IOException {
        Path source = unit("src", "m.Owner", "m.Broken");
        compile(source, compileDependencies(), OWNER, BROKEN);
        return source;
    }

    private Path compileDependencies() throws IOException {
        Path dependencies = temp.resolve("dependencies");
        compile(dependencies, null, DEP);
        return dependencies;
    }

    private Path unit(String directory, String... classes) throws IOException {
        Path root = temp.resolve(directory);
        Files.createDirectories(root.resolve("META-INF"));
        StringBuilder xml = new StringBuilder("""
                <persistence xmlns="https://jakarta.ee/xml/ns/persistence" version="3.0"
                xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                xsi:schemaLocation="https://jakarta.ee/xml/ns/persistence https://jakarta.ee/xml/ns/persistence/persistence_3_0.xsd">
                <persistence-unit name="static-weaving">
                <provider>org.eclipse.persistence.jpa.PersistenceProvider</provider>
                """);
        for (String name : classes) {
            xml.append("<class>").append(name).append("</class>\n");
        }
        xml.append("<exclude-unlisted-classes>true</exclude-unlisted-classes></persistence-unit></persistence>");
        Files.writeString(root.resolve("META-INF/persistence.xml"), xml);
        return root;
    }

    /** A source which is the root of a member of a composite unit, packed to source.jar next to the composite. */
    private Path compositeMember(String... sources) throws IOException {
        Path source = unit("member", "m.Owner");
        Path xml = source.resolve("META-INF/persistence.xml");
        Files.writeString(xml, Files.readString(xml).replace("name=\"static-weaving\">", "name=\"member\">")
                .replace("</persistence-unit>",
                        "<properties><property name=\"eclipselink.composite-unit.member\" value=\"true\"/></properties></persistence-unit>"));
        compile(source, null, sources);
        return source;
    }

    private void weaveComposite(Path member) throws IOException, URISyntaxException {
        Path jar = temp.resolve("source.jar");
        jar(member, jar);
        Path composite = unit("composite");
        Path xml = composite.resolve("META-INF/persistence.xml");
        Files.writeString(xml, Files.readString(xml)
                .replace("</provider>", "</provider><jar-file>../source.jar</jar-file>")
                .replace("</persistence-unit>",
                        "<properties><property name=\"eclipselink.composite-unit\" value=\"true\"/></properties></persistence-unit>"));

        StaticWeaveProcessor processor = new StaticWeaveProcessor(jar.toFile(), temp.resolve("out").toFile());
        processor.setPersistenceInfo(composite.toFile());
        processor.performWeaving();

        assertTrue(Files.exists(temp.resolve("out/m/Owner.class")));
    }

    private static void discoverClasses(Path unit) throws IOException {
        Path xml = unit.resolve("META-INF/persistence.xml");
        Files.writeString(xml, Files.readString(xml).replace("<exclude-unlisted-classes>true", "<exclude-unlisted-classes>false"));
    }

    /** Give the class file the version of a future JDK. */
    private static void makeUnreadable(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        bytes[6] = 0x03;
        Files.write(file, bytes);
    }

    private static void compile(Path target, Path classPath, String... sources) throws IOException {
        Files.createDirectories(target);
        String path;
        try {
            path = Path.of(Entity.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (java.net.URISyntaxException e) {
            throw new IOException(e);
        }
        if (classPath != null) {
            path += System.getProperty("path.separator") + classPath;
        }
        List<String> arguments = new ArrayList<>(List.of("-proc:none", "-d", target.toString(), "-classpath", path));
        Path directory = Files.createTempDirectory(target.getParent(), "sources");
        for (String source : sources) {
            Path file = directory.resolve(source.replaceAll("(?s).*?public (?:class|interface|record) (\\w+).*", "$1") + ".java");
            arguments.add(Files.writeString(file, source).toString());
        }
        StringWriter messages = new StringWriter();
        PrintWriter out = new PrintWriter(messages);
        int result = ToolProvider.findFirst("javac").orElseThrow().run(out, out, arguments.toArray(String[]::new));
        assertEquals(0, result, messages.toString());
    }

    private static void jar(Path directory, Path jar) throws IOException {
        try (OutputStream out = Files.newOutputStream(jar); JarOutputStream jarOut = new JarOutputStream(out);
                Stream<Path> files = Files.walk(directory)) {
            // The manifest is only found if it is the first entry
            for (Path file : files.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(file -> !file.endsWith("META-INF/MANIFEST.MF"))).toList()) {
                jarOut.putNextEntry(new JarEntry(directory.relativize(file).toString().replace('\\', '/')));
                Files.copy(file, jarOut);
                jarOut.closeEntry();
            }
        }
    }

    private URLClassLoader loader(Path directory) throws IOException {
        return new URLClassLoader(new URL[] {directory.toUri().toURL()}, getClass().getClassLoader());
    }

    private static void assertWoven(Path root, String entry) throws IOException {
        assertContains(root, entry, WOVEN);
    }

    private static void assertContains(Path root, String entry, String text) throws IOException {
        assertTrue(contains(root, entry, text), entry + " has no " + text);
    }

    private static boolean contains(Path root, String entry, String text) throws IOException {
        return Files.readString(root.resolve(entry), StandardCharsets.ISO_8859_1).contains(text);
    }

    private static void assertSame(Path expected, Path actual, String entry) throws IOException {
        assertArrayEquals(Files.readAllBytes(expected.resolve(entry)), Files.readAllBytes(actual.resolve(entry)), entry);
    }
}
