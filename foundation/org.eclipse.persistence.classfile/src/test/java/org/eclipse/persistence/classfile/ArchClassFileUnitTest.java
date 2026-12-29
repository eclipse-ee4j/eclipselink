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

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;

/**
 * The library may only use the JDK and {@code org.eclipse.persistence.asm}, so that it does not depend on ASM, on a
 * version of the rest of EclipseLink, or on the package with the ASM implementation.
 */
class ArchClassFileUnitTest {

    @Test
    void usesOnlyTheLayer() {
        classes().that().resideInAPackage("org.eclipse.persistence.classfile")
                .should().onlyDependOnClassesThat()
                .resideInAnyPackage("java..", "org.eclipse.persistence.classfile", "org.eclipse.persistence.asm")
                .check(new ClassFileImporter()
                        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                        .importPackages("org.eclipse.persistence.classfile"));
    }
}
