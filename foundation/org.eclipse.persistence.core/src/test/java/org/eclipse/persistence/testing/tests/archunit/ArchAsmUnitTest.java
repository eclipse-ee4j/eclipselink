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

package org.eclipse.persistence.testing.tests.archunit;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.eclipse.persistence.asm.ASMFactory;
import org.eclipse.persistence.asm.internal.platform.ow2.OW2Provider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.base.DescribedPredicate.doNot;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

/**
 * Guards {@code org.eclipse.persistence.asm}, the layer between EclipseLink and the library which reads and writes
 * bytecode. The layer has to stay independent of EclipseLink, so that it can become a module of its own.
 * <p>
 * ArchUnit does not see constants which the compiler copies, casts, the creation of arrays, and classes which are
 * found by name.
 */
class ArchAsmUnitTest {

    private static final String LAYER = "org.eclipse.persistence.asm..";
    private static final String INTERNAL = "org.eclipse.persistence.asm.internal..";
    private static final String OW2_LIBRARY = "org.objectweb.asm..";

    private static JavaClasses core;

    @BeforeAll
    static void importCore() {
        core = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_JARS)
                .importPackages("org.eclipse.persistence");
    }

    @Test
    void layerDoesNotUseEclipseLink() {
        classes().that().resideInAPackage(LAYER)
                .should().onlyDependOnClassesThat()
                .resideInAnyPackage("java..", LAYER, OW2_LIBRARY)
                .check(core);
    }

    @Test
    void onlyInternalPackagesUseAsm() {
        noClasses().that().resideOutsideOfPackage(INTERNAL)
                .should().dependOnClassesThat().resideInAPackage(OW2_LIBRARY)
                .check(core);
    }

    @Test
    void onlyTheFactoryUsesInternalPackages() {
        noClasses().that().resideOutsideOfPackage(INTERNAL).and().doNotBelongToAnyOf(ASMFactory.class)
                .should().dependOnClassesThat().resideInAPackage(INTERNAL)
                .check(core);
    }

    /** Then the implementation with ASM can move to a module of its own. */
    @Test
    void theFactoryUsesOnlyTheProviderOfInternalPackages() {
        noClasses().that().belongToAnyOf(ASMFactory.class)
                .should().dependOnClassesThat(resideInAPackage(INTERNAL).and(doNot(belongToAnyOf(OW2Provider.class))))
                .check(core);
    }

    /** The weaving agent uses the layer, and a logger would start the logging of the JDK before the application can configure it. */
    @Test
    void layerKeepsNoLogger() {
        noFields().that().areDeclaredInClassesThat().resideInAPackage(LAYER)
                .should().haveRawType(System.Logger.class)
                .check(core);
    }
}
