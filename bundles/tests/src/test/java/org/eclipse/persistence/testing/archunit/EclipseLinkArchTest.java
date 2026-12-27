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

package org.eclipse.persistence.testing.archunit;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.BeforeClass;
import org.junit.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Checks the use of bytecode libraries in all modules which are in {@code eclipselink.jar}. They have to use
 * {@code org.eclipse.persistence.asm}, so that ASM can become optional. The tests of core check the package itself.
 */
public class EclipseLinkArchTest {

    private static final String LAYER = "org.eclipse.persistence.asm..";
    private static final String INTERNAL = "org.eclipse.persistence.asm.internal..";
    private static final String OW2_LIBRARY = "org.objectweb.asm..";

    private static JavaClasses eclipselink;

    @BeforeClass
    public static void importEclipseLink() throws IOException {
        String unzipDir = System.getenv("ECLIPSELINK_UNZIP_DIR");
        assertNotNull("ECLIPSELINK_UNZIP_DIR is not set, run the test in the execution installer-test", unzipDir);
        Path jar = Path.of(unzipDir, "eclipselink", "jlib", "eclipselink.jar");
        assertTrue(jar + " not found", Files.isRegularFile(jar));
        try (JarFile jarFile = new JarFile(jar.toFile())) {
            eclipselink = new ClassFileImporter().importJar(jarFile);
        }
    }

    @Test
    public void importsClassesOfAllModules() {
        for (String name : new String[] {
                "org.eclipse.persistence.dynamic.DynamicClassWriter",
                "org.eclipse.persistence.internal.jpa.weaving.ClassWeaver",
                "org.eclipse.persistence.internal.jpa.rs.weaving.RestAdapterClassWriter",
                "org.eclipse.persistence.internal.xr.XRClassWriter",
                "org.eclipse.persistence.jaxb.compiler.MappingsGenerator",
                "org.eclipse.persistence.sdo.helper.DynamicClassWriter"}) {
            assertTrue(name, eclipselink.contain(name));
        }
    }

    @Test
    public void onlyInternalPackagesUseAsm() {
        noClasses().that().resideOutsideOfPackage(INTERNAL)
                .should().dependOnClassesThat().resideInAPackage(OW2_LIBRARY)
                .check(eclipselink);
    }

    @Test
    public void onlyTheLayerUsesInternalPackages() {
        noClasses().that().resideOutsideOfPackage(LAYER)
                .should().dependOnClassesThat().resideInAPackage(INTERNAL)
                .check(eclipselink);
    }
}
