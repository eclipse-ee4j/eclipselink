/*
 * Copyright (c) 2026 Oracle and/or its affiliates. All rights reserved.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License v. 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0,
 * or the Eclipse Distribution License v. 1.0 which is available at
 * http://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
 */

package org.eclipse.persistence.testing.osgi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/** Tests the staged fixture metadata and the actual Ant-updated artifacts. */
public class BeanValidationManifestAdapterTest {
    @Rule
    public TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void preservesUpstreamMetadataAndFoldedImports() throws IOException {
        Manifest original = validator();
        original.getMainAttributes().putValue("X-Upstream-Addition", "preserved");
        Attributes section = new Attributes();
        section.putValue("X-Section", "preserved");
        original.getEntries().put("future/resource", section);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        original.write(bytes);
        assertTrue(bytes.toString(StandardCharsets.UTF_8).contains("\r\n "));
        Manifest prepared = BeanValidationManifestAdapter.prepareValidator(new Manifest(new ByteArrayInputStream(bytes.toByteArray())));
        String imports = prepared.getMainAttributes().getValue("Import-Package");
        assertEquals("jakarta.persistence;version=\"[3.0.0,5.0.0)\";resolution:=optional,"
                + "jakarta.validation;version=\"[3.1.1,5.0.0)\","
                + "jakarta.validation.constraints;version=\"[3.1.1,5.0.0)\","
                + "unrelated.api;version=\"[1.0,2.0)\";resolution:=optional,"
                + "org.hibernate.accessor;version=\"[0.1.0,0.2.0)\","
                + "org.hibernate.accessor.spi;version=\"[0.1.0,0.2.0)\"", imports);
        prepared.getMainAttributes().putValue("Import-Package", original.getMainAttributes().getValue("Import-Package"));
        assertEquals(original, prepared);
    }

    @Test
    public void repeatedPreparationDoesNotDuplicateImports() {
        Manifest prepared = BeanValidationManifestAdapter.prepareValidator(validator());
        assertEquals(prepared, BeanValidationManifestAdapter.prepareValidator(prepared));
    }

    @Test
    public void rejectsMissingOrUnsupportedValidatorMetadata() {
        Manifest missing = validator();
        missing.getMainAttributes().remove(new Attributes.Name("Bundle-Version"));
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> BeanValidationManifestAdapter.prepareValidator(missing)).getMessage().contains("Bundle-Version"));
        Manifest incompatible = validator();
        incompatible.getMainAttributes().putValue("Import-Package", "jakarta.validation;version=\"[3.1,6.0)\"");
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> BeanValidationManifestAdapter.prepareValidator(incompatible)).getMessage().contains("Unsupported Jakarta import range"));
        Manifest malformed = validator();
        malformed.getMainAttributes().putValue("Import-Package", "jakarta.validation;version=\"[3.1,4.0)");
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> BeanValidationManifestAdapter.prepareValidator(malformed)).getMessage().contains("Malformed Import-Package"));
    }

    @Test
    public void preservesAccessorMetadataAndDerivesItsVersion() {
        Manifest original = accessor();
        original.getMainAttributes().putValue("X-Upstream-Addition", "retained");
        Attributes section = new Attributes();
        section.putValue("X-Section", "retained");
        original.getEntries().put("future/resource", section);
        Manifest prepared = BeanValidationManifestAdapter.prepareAccessor(original, Path.of("hibernate-accessor-0.1.2.jar"));
        assertEquals("true", prepared.getMainAttributes().getValue("Multi-Release"));
        assertEquals("0.1.2", prepared.getMainAttributes().getValue("Bundle-Version"));
        assertEquals("org.hibernate.accessor;version=\"0.1.2\";uses:=\"org.hibernate.accessor.spi\",org.hibernate.accessor.spi;version=\"0.1.2\",org.hibernate.accessor.classfile.spi;version=\"0.1.2\";uses:=\"org.hibernate.accessor.spi\"",
                prepared.getMainAttributes().getValue("Export-Package"));
        assertEquals("org.jboss.logging;version=\"[3.6.3,4.0.0)\"", prepared.getMainAttributes().getValue("Import-Package"));
        assertEquals(original.getEntries(), prepared.getEntries());
        assertEquals("retained", prepared.getMainAttributes().getValue("X-Upstream-Addition"));
        assertEquals(prepared, BeanValidationManifestAdapter.prepareAccessor(prepared, Path.of("hibernate-accessor-0.1.2.jar")));
        assertFalse(original.getMainAttributes().containsKey(new Attributes.Name("Bundle-Version")));
    }

    @Test
    public void rejectsIncompatibleAccessorIdentityOrManifest() {
        for (String name : List.of("unresolved.jar", "hibernate-accessor-0.2.0.jar", "hibernate-accessor-0.1.0-SNAPSHOT.jar")) {
            assertTrue(assertThrows(IllegalArgumentException.class,
                    () -> BeanValidationManifestAdapter.prepareAccessor(accessor(), Path.of(name))).getMessage().contains("Expected resolved"));
        }
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> BeanValidationManifestAdapter.prepareAccessor(new Manifest(), Path.of("hibernate-accessor-0.1.0.jar")))
                .getMessage().contains("Multi-Release"));
        Manifest incompatible = accessor();
        incompatible.getMainAttributes().putValue("Bundle-SymbolicName", "another.bundle");
        assertTrue(assertThrows(IllegalArgumentException.class,
                () -> BeanValidationManifestAdapter.prepareAccessor(incompatible, Path.of("hibernate-accessor-0.1.0.jar")))
                .getMessage().contains("Bundle-SymbolicName"));
    }

    @Test
    public void rejectsMissingManifestAndSignedInputs() throws IOException {
        assertThrows(IOException.class, () -> BeanValidationManifestAdapter.readManifest(temporary.getRoot().toPath().resolve("missing.jar")));
        Path empty = temporary.newFile("empty.jar").toPath();
        try (JarOutputStream jar = new JarOutputStream(java.nio.file.Files.newOutputStream(empty))) {
            jar.putNextEntry(new JarEntry("data"));
            jar.closeEntry();
        }
        assertTrue(assertThrows(IOException.class, () -> BeanValidationManifestAdapter.readManifest(empty)).getMessage().contains("Missing manifest"));
        Path signed = temporary.newFile("signed.jar").toPath();
        try (JarOutputStream jar = new JarOutputStream(java.nio.file.Files.newOutputStream(signed), accessor())) {
            jar.putNextEntry(new JarEntry("META-INF/SIGNATURE.SF"));
            jar.closeEntry();
        }
        assertTrue(assertThrows(IOException.class, () -> BeanValidationManifestAdapter.readManifest(signed)).getMessage().contains("signed OSGi test artifact"));
    }

    @Test
    public void stagedArtifactsPreserveEveryNonManifestEntry() throws IOException {
        for (String artifact : List.of("hibernate-validator", "hibernate-accessor")) {
            try (JarFile original = new JarFile(System.getProperty(artifact + ".original"));
                 JarFile staged = new JarFile(Path.of(System.getProperty("plugins.dir"), artifact + ".jar").toFile())) {
                List<String> names = original.stream().map(JarEntry::getName).filter(name -> !name.equals(JarFile.MANIFEST_NAME)).sorted().toList();
                assertEquals(names, staged.stream().map(JarEntry::getName).filter(name -> !name.equals(JarFile.MANIFEST_NAME)).sorted().toList());
                for (String name : names) {
                    try (var before = original.getInputStream(original.getJarEntry(name));
                         var after = staged.getInputStream(staged.getJarEntry(name))) {
                        assertArrayEquals(name, before.readAllBytes(), after.readAllBytes());
                    }
                }
                if (artifact.equals("hibernate-accessor")) {
                    assertTrue(names.stream().anyMatch(name -> name.startsWith("META-INF/versions/24/") && name.endsWith(".class")));
                    assertEquals("true", staged.getManifest().getMainAttributes().getValue("Multi-Release"));
                } else {
                    Manifest upstream = original.getManifest();
                    Manifest prepared = staged.getManifest();
                    prepared.getMainAttributes().putValue("Import-Package", upstream.getMainAttributes().getValue("Import-Package"));
                    assertEquals(upstream, prepared);
                }
            }
        }
    }

    private static Manifest validator() {
        Manifest result = new Manifest();
        Attributes attributes = result.getMainAttributes();
        attributes.putValue("Manifest-Version", "1.0");
        attributes.putValue("Bundle-SymbolicName", "org.hibernate.validator");
        attributes.putValue("Bundle-Version", "9.3.0.Future");
        attributes.putValue("Implementation-Version", "9.3.0.Future");
        attributes.putValue("Export-Package", "future.api;version=\"9.3.0.Future\"");
        attributes.putValue("Require-Capability", "osgi.ee;filter:=\"(&(osgi.ee=JavaSE)(version=17))\"");
        attributes.putValue("Import-Package", "jakarta.persistence;version=\"[3.0.0,4.0.0)\";resolution:=optional,"
                + "jakarta.validation;version=\"[3.1.1,4.0.0)\",jakarta.validation.constraints;version=\"[3.1.1,4.0.0)\","
                + "unrelated.api;version=\"[1.0,2.0)\";resolution:=optional");
        return result;
    }

    private static Manifest accessor() {
        Manifest result = new Manifest();
        result.getMainAttributes().putValue("Manifest-Version", "1.0");
        result.getMainAttributes().putValue("Multi-Release", "true");
        return result;
    }
}
