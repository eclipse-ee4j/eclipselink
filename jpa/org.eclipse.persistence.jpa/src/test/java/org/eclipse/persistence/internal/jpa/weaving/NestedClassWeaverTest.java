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

package org.eclipse.persistence.internal.jpa.weaving;

import java.beans.PropertyChangeEvent;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectStreamClass;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;
import org.eclipse.persistence.indirection.ValueHolder;
import org.eclipse.persistence.internal.jpa.EntityManagerSetupImpl;
import org.eclipse.persistence.internal.jpa.deployment.ArchiveFactoryImpl;
import org.eclipse.persistence.internal.jpa.deployment.PersistenceUnitProcessor;
import org.eclipse.persistence.internal.jpa.deployment.SEPersistenceUnitInfo;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedCases;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedContainer;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedHolderName;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedItem;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedOwner;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedParent;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedProperty;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedRoot;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedSameName;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedSibling;
import org.eclipse.persistence.internal.jpa.weaving.nested.NestedTracker;
import org.eclipse.persistence.internal.weaving.PersistenceWeaved;
import org.eclipse.persistence.internal.weaving.PersistenceWeavedChangeTracking;
import org.eclipse.persistence.jpa.Archive;
import org.eclipse.persistence.queries.FetchGroup;
import org.eclipse.persistence.queries.FetchGroupTracker;
import org.eclipse.persistence.tools.weaving.jpa.StaticWeaveProcessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Nested, inner, local and anonymous classes access the fields of managed classes directly since Java 11. Such code has
 * to be woven like the code of the managed class: changes are tracked, lazy attributes are loaded.
 */
class NestedClassWeaverTest {

    private static final String PACKAGE = NestedCases.class.getPackageName() + '.';
    private static final String NO_TRACKING = property("changetracking", "false") + property("fetchgroups", "false");

    @TempDir
    private Path temp;
    private Path source;

    @ParameterizedTest(name = "property access, static weaving = {0}")
    @ValueSource(booleans = {true, false})
    void propertyAcrossUnits(boolean statically) throws Exception {
        writeUnits(unit("first", property("internal", "false"), List.of(NestedProperty.class)),
                unit("second", "", List.of(NestedProperty.class)));
        try (URLClassLoader woven = statically ? weaveStatically(source, "woven") : null) {
            ClassLoader loader = statically ? woven : new WeavingLoader(weavers());
            Object item = newObject(loader, NestedProperty.class);
            writers(loader, "propertyWriters").get("property access:name").accept(item, "changed");
            assertEquals("changed", field(item, "name"));
        }
    }

    @ParameterizedTest(name = "child field, static weaving = {0}, second unit fetch groups = {1}")
    @CsvSource({"true,true", "false,true", "true,false", "false,false"})
    void childAcrossUnits(boolean statically, boolean fetchGroups) throws Exception {
        writeUnits(unit("first", NO_TRACKING, List.of(NestedRoot.class)),
                unit("second", property("fetchgroups", Boolean.toString(fetchGroups)),
                        List.of(NestedRoot.class, NestedRoot.Child.class)));
        try (URLClassLoader woven = statically ? weaveStatically(source, "woven") : null) {
            ClassLoader loader = statically ? woven : new WeavingLoader(weavers());
            Object child = newObject(loader, NestedRoot.Child.class);
            call(loader, NestedRoot.Access.class, "setCopy", child, "changed");
            assertEquals("changed", field(child, "copy"));
        }
    }

    @ParameterizedTest(name = "hidden field, static weaving = {0}")
    @ValueSource(booleans = {true, false})
    void hiddenFieldAcrossUnits(boolean statically) throws Exception {
        writeUnits(unit("first", "", List.of(NestedParent.class, NestedSibling.class)),
                unit("second", "", List.of(NestedParent.class, NestedSameName.class)));
        try (URLClassLoader woven = statically ? weaveStatically(source, "woven") : null) {
            ClassLoader loader = statically ? woven : new WeavingLoader(weavers());
            Object child = newObject(loader, NestedSameName.class);
            call(loader, NestedSameName.Access.class, "setOwnName", child, "child");
            call(loader, NestedParent.Access.class, "setName", child, "parent");
            Field parentName = loader.loadClass(NestedParent.class.getName()).getDeclaredField("name");
            parentName.setAccessible(true);
            assertEquals("child", field(child, "name"));
            assertEquals("parent", parentName.get(child));
        }
    }

    /** The first unit weaves only the value holder, whose accessors must not be taken for the ones of the field. */
    @ParameterizedTest(name = "field named like a value holder, static weaving = {0}, tracking = {1}")
    @CsvSource({"true,false", "false,false", "true,true", "false,true"})
    void fieldNamedLikeValueHolder(boolean statically, boolean tracking) throws Exception {
        List<Class<?>> classes = List.of(NestedHolderName.class, NestedOwner.class);
        writeUnits(unit("first", tracking ? "" : NO_TRACKING, classes), unit("second", "", classes));
        try (URLClassLoader woven = statically ? weaveStatically(source, "woven") : null) {
            ClassLoader loader = statically ? woven : new WeavingLoader(weavers());
            Object entity = newObject(loader, NestedHolderName.class);
            call(loader, NestedHolderName.Access.class, "setText", entity, "changed");
            assertEquals("changed", field(entity, "owner_vh"));
            assertEquals("changed", call(loader, NestedHolderName.Access.class, "getText", entity));
        }
    }

    @Test
    void childWhenOnlyParentIsUnwoven() throws Exception {
        writeUnits(unit("nested", "", List.of(NestedRoot.class, NestedRoot.Child.class)));
        WeavingLoader loader = new WeavingLoader(weavers());
        loader.notWoven = Set.of(NestedRoot.class.getName());
        Object child = newObject(loader, NestedRoot.Child.class);
        call(loader, NestedRoot.Access.class, "setCopy", child, "changed");
        assertEquals("changed", field(child, "copy"));
    }

    /** A reload must return a valid class with the same methods, even when given already woven bytes. */
    @Test
    void redefineWovenInput() throws Exception {
        PersistenceWeaver weaver = weavers().get(0);
        String editor = NestedItem.class.getName() + "$Editor";
        EditorLoader loader = new EditorLoader();
        byte[] original = classFile(editor);
        byte[] transformed = weaver.transform(loader, editor.replace('.', '/'), null, null, original);
        byte[] installed = transformed == null ? original : transformed;
        Class<?> loaded = loader.define(editor, installed);
        byte[] replacement = weaver.transform(loader, editor.replace('.', '/'), loaded, null, installed);
        assertSameMethodCount(loaded, replacement);
    }

    /** The editor in the first loader predates weaving. The second loader must not affect its redefinition. */
    @Test
    void redefineOtherLoader() throws Exception {
        PersistenceWeaver weaver = weavers().get(0);
        String editor = NestedItem.class.getName() + "$Editor";
        EditorLoader first = new EditorLoader();
        byte[] original = classFile(editor);
        Class<?> loaded = first.define(editor, original);
        new WeavingLoader(List.of(weaver)).loadClass(editor);
        byte[] replacement = weaver.transform(first, editor.replace('.', '/'), loaded, null, original);
        assertSameMethodCount(loaded, replacement);
    }

    private static void assertSameMethodCount(Class<?> loaded, byte[] replacement) {
        if (replacement != null) {
            Class<?> redefined = new EditorLoader().define(loaded.getName(), replacement);
            assertEquals(loaded.getDeclaredMethods().length, redefined.getDeclaredMethods().length);
        }
    }

    private static final class EditorLoader extends ClassLoader {
        EditorLoader() {
            super(NestedCases.class.getClassLoader());
        }

        Class<?> define(String name, byte[] bytes) {
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    @BeforeEach
    void copyClasses() throws Exception {
        source = Files.createDirectories(temp.resolve("source"));
        Path classes = Path.of(NestedCases.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path target = Files.createDirectories(source.resolve(PACKAGE.replace('.', '/')));
        try (Stream<Path> files = Files.list(classes.resolve(PACKAGE.replace('.', '/')))) {
            for (Path file : files.toList()) {
                Files.copy(file, target.resolve(file.getFileName().toString()));
            }
        }
        writeUnits(unit("nested", ""));
    }

    @Test
    void staticWeaving() throws Exception {
        try (URLClassLoader loader = weaveStatically(source, "woven")) {
            assertChangesTracked(loader);
            assertLazyAttributesLoaded(loader);
        }
    }

    /** Weaving woven classes again must not change them, the added methods have to access the fields directly. */
    @Test
    void staticWeavingTwice() throws Exception {
        weaveStatically(source, "woven").close();
        try (URLClassLoader loader = weaveStatically(temp.resolve("woven"), "again")) {
            assertChangesTracked(loader);
            assertLazyAttributesLoaded(loader);
        }
        for (String name : List.of("NestedItem$Editor", "NestedItem", "NestedItem$View")) {
            String file = PACKAGE.replace('.', '/') + name + ".class";
            assertEquals(-1, Files.mismatch(temp.resolve("woven").resolve(file), temp.resolve("again").resolve(file)), name);
        }
    }

    @Test
    void dynamicWeaving() throws Exception {
        WeavingLoader loader = new WeavingLoader(weavers());
        assertChangesTracked(loader);
        assertLazyAttributesLoaded(loader);
    }

    /** Without fetch groups and change tracking only the lazy reference has methods. */
    @Test
    void onlyLazyReferences() throws Exception {
        writeUnits(unit("nested", NO_TRACKING));
        WeavingLoader loader = new WeavingLoader(weavers());
        assertFalse(ChangeTracker.class.isAssignableFrom(loader.loadClass(NestedItem.class.getName())));
        writers(loader, "writers").forEach((name, writer) -> assertWritten(name, writer, newItem(loader)));
        assertOwnerLoaded(loader);
    }

    @Test
    void onlyChangeTracking() throws Exception {
        writeUnits(unit("nested", property("fetchgroups", "false") + property("lazy", "false")));
        assertChangesTracked(new WeavingLoader(weavers()));
    }

    /** The JVM loads a nested class before the managed class if it is used first. */
    @Test
    void nestedClassesFirst() throws Exception {
        WeavingLoader loader = new WeavingLoader(weavers());
        for (Class<?> nested : NestedItem.class.getDeclaredClasses()) {
            loader.loadClass(nested.getName());
        }
        assertChangesTracked(loader);
        assertLazyAttributesLoaded(loader);
    }

    /** Deployment releases the metadata of the weaver, nested classes are often used later for the first time. */
    @Test
    void nestedClassesAfterDeployment() throws Exception {
        List<PersistenceWeaver> weavers = weavers();
        WeavingLoader loader = new WeavingLoader(weavers);
        for (Class<?> managed : List.of(NestedItem.class, NestedItem.Address.class, NestedItem.Part.class,
                NestedOwner.class, NestedContainer.Content.class, NestedProperty.class)) {
            loader.loadClass(managed.getName());
        }
        weavers.forEach(PersistenceWeaver::clear);
        assertNull(weavers.get(0).getClassDetailsMap());
        assertChangesTracked(loader);
        assertLazyAttributesLoaded(loader);
    }

    /** An entity loaded too early is not woven, the nested classes must still work. */
    @Test
    void managedClassesNotWoven() throws Exception {
        WeavingLoader loader = new WeavingLoader(weavers());
        loader.notWoven = Set.of(NestedItem.class.getName(), NestedItem.class.getSuperclass().getName());
        assertFalse(PersistenceWeaved.class.isAssignableFrom(loader.loadClass(NestedItem.class.getName())));
        writers(loader, "writers").forEach((name, writer) -> assertWritten(name, writer, newItem(loader)));
        assertNull(reader(loader, "ownerReader").apply(newItem(loader)));
    }

    /** The first unit weaves an entity, so the second one must not expect methods which are not there. */
    @Test
    void twoUnitsWithDifferentSettings() throws Exception {
        String minimal = NO_TRACKING + property("lazy", "false");
        writeUnits(unit("first", minimal), unit("second", ""));
        WeavingLoader loader = new WeavingLoader(weavers());
        assertInstanceOf(PersistenceWeaved.class, newItem(loader));
        writers(loader, "writers").forEach((name, writer) -> assertWritten(name, writer, newItem(loader)));

        writeUnits(unit("first", ""), unit("second", minimal));
        assertChangesTracked(new WeavingLoader(weavers()));
    }

    /** Managed classes of two units in one nest. */
    @Test
    void nestWithTwoUnits() throws Exception {
        writeUnits(unit("first", "", List.of(NestedItem.Part.class)),
                unit("second", ""));
        assertChangesTracked(new WeavingLoader(weavers()));
        try (URLClassLoader loader = weaveStatically(source, "woven")) {
            assertChangesTracked(loader);
        }
    }

    /** The first unit adds a method to the child, which it does not manage. The second one must leave it as it is. */
    @Test
    void childEntityOfSecondUnit() throws Exception {
        writeUnits(unit("first", "", List.of(NestedRoot.class)),
                unit("second", "", List.of(NestedRoot.class, NestedRoot.Child.class)));
        assertCopied(new WeavingLoader(weavers()));
        try (URLClassLoader loader = weaveStatically(source, "woven")) {
            assertCopied(loader);
        }
    }

    private static void assertCopied(ClassLoader loader) throws Exception {
        Class<?> root = loader.loadClass(NestedRoot.class.getName());
        Object original = root.getConstructor(String.class).newInstance("original");
        Object copy = loader.loadClass(NestedRoot.Child.class.getName()).getConstructor(root).newInstance(original);
        assertInstanceOf(PersistenceWeaved.class, copy);
        assertEquals("original", field(copy, "copy"));
    }

    /** The units share the parent, which the first one weaves without the methods the child of the second one has. */
    @Test
    void parentWithOtherSettingsThanChild() throws Exception {
        writeUnits(unit("first", NO_TRACKING, List.of(NestedParent.class, NestedSibling.class)),
                unit("second", property("fetchgroups", "false"), List.of(NestedParent.class, NestedSameName.class)));
        WeavingLoader loader = new WeavingLoader(weavers());
        Object child = newObject(loader, NestedSameName.class);
        assertInstanceOf(PersistenceWeavedChangeTracking.class, child);
        call(loader, NestedParent.Access.class, "setText", child, "text");
        assertEquals("text", call(loader, NestedParent.Access.class, "getText", child));
    }

    /** The code uses the type of the child, but the first unit wove the class with the field. */
    @Test
    void inheritedAttributeWithOtherSettings() throws Exception {
        writeUnits(unit("first", NO_TRACKING, List.of(NestedRoot.class)),
                unit("second", property("fetchgroups", "false"), List.of(NestedRoot.class, NestedRoot.Child.class)));
        WeavingLoader loader = new WeavingLoader(weavers());
        Object child = newObject(loader, NestedRoot.Child.class);
        assertInstanceOf(PersistenceWeavedChangeTracking.class, child);
        call(loader, NestedRoot.Access.class, "setInheritedText", child, "text");
        assertEquals("text", field(child, "text"));
    }

    /** The child could not be woven, for example because of a missing library, but it inherits from a woven class. */
    @Test
    void onlyParentWoven() throws Exception {
        writeUnits(unit("nested", "", List.of(NestedRoot.class, NestedRoot.Child.class, NestedParent.class, NestedSameName.class)));
        WeavingLoader loader = new WeavingLoader(weavers());
        loader.notWoven = Set.of(NestedRoot.Child.class.getName(), NestedSameName.class.getName());
        Object child = newObject(loader, NestedRoot.Child.class);
        List<String> events = listen(child);
        call(loader, NestedRoot.Access.class, "setCopy", child, "copy");
        assertEquals("copy", field(child, "copy"));
        call(loader, NestedRoot.Access.class, "setInheritedText", child, "text");
        assertEquals(List.of("text=text"), events);

        // The parent has a woven method with the same name for its own attribute
        Object sameName = newObject(loader, NestedSameName.class);
        call(loader, NestedSameName.Access.class, "setOwnName", sameName, "child");
        assertEquals("child", field(sameName, "name"));
        assertNull(call(loader, NestedParent.Access.class, "getName", sameName));
    }

    /** The woven methods of the child override those of the parent, so only the child has to use the field directly. */
    @Test
    void parentAttributeWithNameOfChildAttribute() throws Exception {
        writeUnits(unit("nested", "", List.of(NestedParent.class, NestedSameName.class, NestedSibling.class)));
        WeavingLoader loader = new WeavingLoader(weavers());
        Object child = newObject(loader, NestedSameName.class);
        List<String> events = listen(child);
        call(loader, NestedSameName.Access.class, "setOwnName", child, "child");
        call(loader, NestedParent.Access.class, "setName", child, "parent");
        call(loader, NestedParent.Access.class, "setText", child, "text");
        assertEquals("child", field(child, "name"));
        assertEquals("parent", call(loader, NestedParent.Access.class, "getName", child));
        assertEquals(List.of("name=child", "text=text"), events);

        // A child without such a field uses the woven method of the parent
        Object sibling = newObject(loader, NestedSibling.class);
        List<String> siblingEvents = listen(sibling);
        call(loader, NestedParent.Access.class, "setName", sibling, "sibling");
        assertEquals(List.of("name=sibling"), siblingEvents);
    }

    /** A transient field hides the attribute of the parent. */
    @Test
    void transientFieldWithNameOfParentAttribute() throws Exception {
        writeUnits(unit("nested", "", List.of(NestedRoot.class, NestedRoot.Hiding.class)));
        WeavingLoader loader = new WeavingLoader(weavers());
        Object child = newObject(loader, NestedRoot.Hiding.class);
        List<String> events = listen(child);
        call(loader, NestedRoot.Access.class, "setOwnName", child, "own");
        assertEquals("own", field(child, "name"));
        assertNull(call(loader, NestedRoot.Access.class, "getName", child));
        assertEquals(List.of(), events);
    }

    /** Interfaces compiled for Java 7 and older can not have private methods. */
    @Test
    void oldInterface() throws Exception {
        Path file = source.resolve(NestedRoot.Constant.class.getName().replace('.', '/') + ".class");
        byte[] bytes = Files.readAllBytes(file);
        bytes[7] = 51;
        Files.write(file, bytes);
        writeUnits(unit("nested", "", List.of(NestedRoot.class)));
        assertEquals("constant", new WeavingLoader(weavers()).loadClass(NestedRoot.Constant.class.getName()).getField("VALUE").get(null));
    }

    /** The entity has no woven methods for its attributes, with fetch groups it has. */
    @Test
    void entityWithOwnChangeTracking() throws Exception {
        for (String fetchGroups : List.of("false", "true")) {
            writeUnits(unit("nested", property("fetchgroups", fetchGroups), List.of(NestedTracker.class)));
            for (boolean nestedFirst : List.of(true, false)) {
                WeavingLoader loader = new WeavingLoader(weavers());
                if (nestedFirst) {
                    loader.loadClass(NestedTracker.Access.class.getName());
                }
                Object entity = newObject(loader, NestedTracker.class);
                call(loader, NestedTracker.Access.class, "setName", entity, "changed");
                assertEquals("changed", field(entity, "name"));
            }
        }
    }

    /** A managed class loaded after deployment is not woven. */
    @Test
    void managedClassAfterDeployment() throws Exception {
        List<PersistenceWeaver> weavers = weavers();
        weavers.forEach(PersistenceWeaver::clear);
        assertNull(transform(weavers.get(0), NestedItem.Part.class.getName(), null));
        assertNull(transform(weavers.get(0), NestedItem.class.getName(), null));
        WeavingLoader loader = new WeavingLoader(weavers);
        writers(loader, "writers").forEach((name, writer) -> assertWritten(name, writer, newItem(loader)));
    }

    /** New objects behave as if a method of the entity had set the values. */
    @Test
    void builder() throws Exception {
        WeavingLoader loader = new WeavingLoader(weavers());
        Object item = loader.loadClass(NestedCases.class.getName()).getMethod("build", String.class).invoke(null, "built");
        assertEquals("built", field(item, "name"));
        assertNotNull(field(item, "owner"));
        assertSame(field(item, "owner"), reader(loader, "ownerReader").apply(item));
    }

    /** The added methods must be invisible for serialization, and a class without such code must stay as it is. */
    @Test
    void otherContentUnchanged() throws Exception {
        PersistenceWeaver weaver = weavers().get(0);
        assertNull(transform(weaver, NestedCases.class.getName(), null));
        assertNull(transform(weaver, String.class.getName(), null));

        WeavingLoader loader = new WeavingLoader(List.of(weaver));
        String editor = NestedItem.class.getName() + "$Editor";
        Class<?> original = Class.forName(editor);
        Class<?> woven = loader.loadClass(editor);
        assertEquals(ObjectStreamClass.lookup(original).getSerialVersionUID(), ObjectStreamClass.lookup(woven).getSerialVersionUID());
        List<Method> added = Arrays.stream(woven.getDeclaredMethods()).filter(method -> method.getName().startsWith("_persistence_")).toList();
        assertFalse(added.isEmpty());
        assertTrue(added.stream().allMatch(method -> method.isSynthetic() && Modifier.isPrivate(method.getModifiers())));

        Class<?> view = loader.loadClass(NestedItem.class.getName() + "$View");
        assertTrue(view.isRecord());
        assertEquals(List.of("item", "text"), Arrays.stream(view.getRecordComponents()).map(component -> component.getName()).toList());
        assertEquals(1, view.getRecordComponents()[1].getAnnotations().length);
        assertEquals(loader.loadClass(NestedItem.class.getName()), view.getNestHost());
    }

    /** The JVM refuses a redefined class with other methods, so hot swap must not add or remove any. */
    @Test
    void redefinedClass() throws Exception {
        PersistenceWeaver weaver = weavers().get(0);
        String editor = NestedItem.class.getName() + "$Editor";
        byte[] woven = transform(weaver, editor, null);
        assertEquals(-1, Arrays.mismatch(woven, transform(weaver, editor, Class.forName(editor))));

        // loaded before the weaver was there
        String reader = NestedItem.class.getName() + "$Reader";
        assertNull(transform(weaver, reader, Class.forName(reader)));
    }

    /** The first unit weaves the parent without the methods which the woven methods of the child call. */
    @Test
    void parentWithoutSupportMethods() throws Exception {
        for (String settings : List.of(NO_TRACKING, property("fetchgroups", "false"), property("changetracking", "false"))) {
            writeUnits(unit("first", settings, List.of(NestedParent.class, NestedSibling.class)),
                    unit("second", "", List.of(NestedParent.class, NestedSameName.class)));
            assertChildAccess(new WeavingLoader(weavers()));
        }
    }

    private static void assertChildAccess(ClassLoader loader) throws Exception {
        Object child = newObject(loader, NestedSameName.class);
        call(loader, NestedSameName.Access.class, "setOwnName", child, "child");
        call(loader, NestedParent.Access.class, "setText", child, "text");
        assertEquals("child", field(child, "name"));
        assertEquals("text", call(loader, NestedParent.Access.class, "getText", child));
    }

    private void assertChangesTracked(ClassLoader loader) throws Exception {
        Map<String, Object> objects = new HashMap<>();
        for (String name : List.of("NestedContainer$Content", "NestedProperty")) {
            objects.put(name, loader.loadClass(PACKAGE + name).getConstructor().newInstance());
        }
        List<String> lost = new ArrayList<>();
        writers(loader, "writers").forEach((name, writer) -> checkTracked(name, writer, newItem(loader), null, lost));
        writers(loader, "addressWriters").forEach((name, writer) -> {
            Object item = newItem(loader);
            checkTracked(name, writer, item, field(item, "address"), lost);
        });
        checkAll(loader, "contentWriters", objects.get("NestedContainer$Content"), lost);
        checkAll(loader, "propertyWriters", objects.get("NestedProperty"), lost);
        assertEquals(List.of(), lost, "changes without an event");
    }

    private static void checkAll(ClassLoader loader, String method, Object object, List<String> lost) throws Exception {
        writers(loader, method).forEach((name, writer) -> checkTracked(name, writer, object, null, lost));
    }

    /**
     * @param changed the object with the attribute, {@code null} if it is the one passed to the writer
     */
    private static void checkTracked(String name, BiConsumer<Object, String> writer, Object object, Object changed, List<String> lost) {
        Object target = changed == null ? object : changed;
        String attribute = name.substring(name.indexOf(':') + 1);
        List<String> events = new ArrayList<>();
        ((ChangeTracker) target)._persistence_setPropertyChangeListener(event -> events.add(describe(event)));
        writer.accept(object, name);
        ((ChangeTracker) target)._persistence_setPropertyChangeListener(null);
        assertEquals(name, field(target, attribute), name);
        if (!events.contains(attribute + "=" + name)) {
            lost.add(name);
        }
    }

    private static String describe(PropertyChangeEvent event) {
        return event.getPropertyName() + "=" + event.getNewValue();
    }

    private static void assertWritten(String name, BiConsumer<Object, String> writer, Object item) {
        writer.accept(item, name);
        assertEquals(name, field(item, name.substring(name.indexOf(':') + 1)), name);
    }

    private void assertLazyAttributesLoaded(ClassLoader loader) throws Exception {
        assertOwnerLoaded(loader);
        Object item = newItem(loader);
        List<String> loaded = new ArrayList<>();
        ((FetchGroupTracker) item)._persistence_setFetchGroup(new FetchGroup() {
            @Override
            public String onUnfetchedAttribute(FetchGroupTracker entity, String attributeName) {
                loaded.add(attributeName);
                return null;
            }

            @Override
            public boolean containsAttributeInternal(String attributeName) {
                return false;
            }
        });
        reader(loader, "noteReader").apply(item);
        assertEquals(List.of("note"), loaded);
    }

    private static void assertOwnerLoaded(ClassLoader loader) throws Exception {
        Class<?> itemClass = loader.loadClass(NestedItem.class.getName());
        Object owner = loader.loadClass(NestedOwner.class.getName()).getConstructor().newInstance();
        for (String reader : List.of("ownerReader", "ownerRecordReader")) {
            Object item = newItem(loader);
            Field holder = itemClass.getDeclaredField("_persistence_owner_vh");
            holder.setAccessible(true);
            holder.set(item, new ValueHolder<>(owner));
            assertSame(owner, reader(loader, reader).apply(item), reader);
        }
    }

    private static Object newItem(ClassLoader loader) {
        return newObject(loader, NestedItem.class);
    }

    private static Object newObject(ClassLoader loader, Class<?> type) {
        try {
            return loader.loadClass(type.getName()).getConstructor().newInstance();
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError(exception);
        }
    }

    /** Call a static method, the first argument is an entity. */
    private static Object call(ClassLoader loader, Class<?> type, String name, Object... arguments) throws Exception {
        for (Method method : loader.loadClass(type.getName()).getMethods()) {
            if (method.getName().equals(name)) {
                return method.invoke(null, arguments);
            }
        }
        throw new AssertionError(name);
    }

    private static List<String> listen(Object entity) {
        List<String> events = new ArrayList<>();
        ((ChangeTracker) entity)._persistence_setPropertyChangeListener(event -> events.add(describe(event)));
        return events;
    }

    private static Object field(Object object, String name) {
        for (Class<?> type = object.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(object);
            } catch (NoSuchFieldException exception) {
                // declared by a parent
            } catch (IllegalAccessException exception) {
                throw new AssertionError(exception);
            }
        }
        throw new AssertionError(name);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, BiConsumer<Object, String>> writers(ClassLoader loader, String method) throws Exception {
        return (Map<String, BiConsumer<Object, String>>) loader.loadClass(NestedCases.class.getName()).getMethod(method).invoke(null);
    }

    @SuppressWarnings("unchecked")
    private static Function<Object, Object> reader(ClassLoader loader, String method) throws Exception {
        return (Function<Object, Object>) loader.loadClass(NestedCases.class.getName()).getMethod(method).invoke(null);
    }

    private static String property(String name, String value) {
        return "<property name=\"eclipselink.weaving." + name + "\" value=\"" + value + "\"/>";
    }

    private static String unit(String name, String properties) {
        return unit(name, properties, List.of(NestedItem.class.getSuperclass(), NestedItem.class, NestedItem.Address.class, NestedOwner.class,
                NestedItem.Part.class, NestedContainer.Content.class, NestedProperty.class));
    }

    private static String unit(String name, String properties, List<Class<?>> classes) {
        return "<persistence-unit name=\"" + name + "\" transaction-type=\"RESOURCE_LOCAL\">"
                + classes.stream().map(type -> "<class>" + type.getName() + "</class>").collect(Collectors.joining())
                + "<exclude-unlisted-classes>true</exclude-unlisted-classes><properties>" + properties + "</properties></persistence-unit>";
    }

    private void writeUnits(String... units) throws IOException {
        Files.writeString(Files.createDirectories(source.resolve("META-INF")).resolve("persistence.xml"),
                "<persistence xmlns=\"https://jakarta.ee/xml/ns/persistence\""
                        + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:schemaLocation=\"https://jakarta.ee/xml/ns/persistence"
                        + " https://jakarta.ee/xml/ns/persistence/persistence_3_0.xsd\" version=\"3.0\">" + String.join("", units) + "</persistence>");
    }

    private URLClassLoader weaveStatically(Path from, String targetName) throws Exception {
        Path target = Files.createDirectories(temp.resolve(targetName));
        StaticWeaveProcessor processor = new StaticWeaveProcessor(from.toFile(), target.toFile());
        processor.setClassLoader(new ParentLoader());
        processor.performWeaving();
        return new URLClassLoader(new URL[] {target.toUri().toURL()}, new ParentLoader());
    }

    /** The weavers which a container or the agent gets, one for each unit. */
    private List<PersistenceWeaver> weavers() throws Exception {
        URL root = source.toUri().toURL();
        List<PersistenceWeaver> weavers = new ArrayList<>();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {root}, new ParentLoader())) {
            Archive archive = new ArchiveFactoryImpl().createArchive(root, "META-INF/persistence.xml", null);
            for (SEPersistenceUnitInfo unit : PersistenceUnitProcessor.processPersistenceArchive(archive, loader)) {
                unit.setClassLoader(loader);
                unit.setNewTempClassLoader(loader);
                EntityManagerSetupImpl setup = new EntityManagerSetupImpl(unit.getPersistenceUnitName(), unit.getPersistenceUnitName() + System.nanoTime());
                weavers.add((PersistenceWeaver) setup.predeploy(unit, Map.of("eclipselink.weaving", "true")));
            }
        }
        return weavers;
    }

    private static byte[] classFile(String name) throws IOException {
        try (InputStream stream = ClassLoader.getSystemResourceAsStream(name.replace('.', '/') + ".class")) {
            return stream.readAllBytes();
        }
    }

    private static byte[] transform(PersistenceWeaver weaver, String name, Class<?> redefined) throws Exception {
        return weaver.transform(NestedCases.class.getClassLoader(), name.replace('.', '/'), redefined, null, classFile(name));
    }

    /** Hides the classes of the test package, so that they are found where the test expects them. */
    private static class ParentLoader extends ClassLoader {

        ParentLoader() {
            super(NestedCases.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith(PACKAGE)) {
                throw new ClassNotFoundException(name);
            }
            return super.loadClass(name, resolve);
        }

        @Override
        public URL getResource(String name) {
            return name.startsWith(PACKAGE.replace('.', '/')) ? null : super.getResource(name);
        }
    }

    /** Weaves the classes of the test package when they are loaded, as the JVM does it with an agent. */
    private final class WeavingLoader extends ClassLoader {

        private final List<PersistenceWeaver> weavers;
        private Set<String> notWoven = Set.of();

        WeavingLoader(List<PersistenceWeaver> weavers) {
            super(NestedCases.class.getClassLoader());
            this.weavers = weavers;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null || !name.startsWith(PACKAGE)) {
                    return loaded != null ? loaded : super.loadClass(name, resolve);
                }
                try {
                    byte[] bytes = Files.readAllBytes(source.resolve(name.replace('.', '/') + ".class"));
                    if (!notWoven.contains(name)) {
                        for (PersistenceWeaver weaver : weavers) {
                            byte[] woven = weaver.transform(this, name.replace('.', '/'), null, null, bytes);
                            bytes = woven == null ? bytes : woven;
                        }
                    }
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (Exception exception) {
                    throw new ClassNotFoundException(name, exception);
                }
            }
        }
    }
}
