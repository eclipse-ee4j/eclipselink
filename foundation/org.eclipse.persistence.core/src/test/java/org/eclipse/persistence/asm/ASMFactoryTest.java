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

package org.eclipse.persistence.asm;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Constants which are copied from ASM.
 */
class ASMFactoryTest {

    @ParameterizedTest
    @ValueSource(classes = {Opcodes.class, Type.class, ClassReader.class, ClassWriter.class})
    void constantsHaveTheValuesOfAsm(Class<?> type) throws ReflectiveOperationException {
        Class<?> expected = Class.forName("org.objectweb.asm." + type.getSimpleName());
        int checked = 0;
        for (Field field : type.getDeclaredFields()) {
            if (field.getType() == int.class && !field.getName().matches("ASM_API_SELECTED|JAVA_CLASS_VERSION")) {
                assertEquals(expected.getField(field.getName()).getInt(null), field.getInt(null), field.getName());
                checked++;
            }
        }
        assertTrue(checked > 0);
    }

    @Test
    void asmIsTheDefault() {
        assertEquals(ASMFactory.ASM_SERVICE_OW2, ASMFactory.getAsmService());
    }
}
