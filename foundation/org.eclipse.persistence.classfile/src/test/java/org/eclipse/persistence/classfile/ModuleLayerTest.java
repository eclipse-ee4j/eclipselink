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
package org.eclipse.persistence.classfile;

import java.lang.module.Configuration;
import java.lang.module.ModuleFinder;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Set;

import org.eclipse.persistence.asm.ASMFactory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * EclipseLink finds the library if both are modules.
 */
class ModuleLayerTest {

    private static final String CORE = "org.eclipse.persistence.core";
    private static final String LIBRARY = "org.eclipse.persistence.classfile";

    private final ModuleLayer boot = ModuleLayer.boot();
    private final ClassLoader parent = ClassLoader.getPlatformClassLoader();

    @Test
    void oneLoaderForAllModules() throws Exception {
        ModuleLayer layer = boot.defineModulesWithOneLoader(resolve(), parent);

        assertSame(layer.findLoader(CORE), layer.findLoader(LIBRARY));
        assertUsesTheLibrary(layer);
    }

    /** The class loader of EclipseLink does not find the classes of the library, which it does not read. */
    @Test
    void oneLoaderForEachModule() throws Exception {
        ModuleLayer layer = boot.defineModulesWithManyLoaders(resolve(), parent);

        assertNotSame(layer.findLoader(CORE), layer.findLoader(LIBRARY));
        assertUsesTheLibrary(layer);
    }

    private Configuration resolve() throws URISyntaxException {
        ModuleFinder finder = ModuleFinder.of(location(ASMFactory.class), location(ClassFileProvider.class));
        return boot.configuration().resolveAndBind(finder, ModuleFinder.of(), Set.of(CORE));
    }

    private static Path location(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static void assertUsesTheLibrary(ModuleLayer layer) throws Exception {
        Class<?> factory = layer.findLoader(CORE).loadClass(ASMFactory.class.getName());

        assertSame(layer.findModule(CORE).orElseThrow(), factory.getModule());
        assertEquals(ASMFactory.ASM_SERVICE_CLASSFILE, factory.getMethod("getAsmService").invoke(null));
    }
}
