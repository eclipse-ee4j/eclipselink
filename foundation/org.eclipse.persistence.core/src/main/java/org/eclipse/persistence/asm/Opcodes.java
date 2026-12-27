/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     Oracle - initial API and implementation
package org.eclipse.persistence.asm;

import org.eclipse.persistence.exceptions.ValidationException;

public class Opcodes {

    // values defined by the class file format, or by ASM where there is none
    public static final int AASTORE = 83;
    public static final int ACC_ENUM = 16384;
    public static final int ACC_FINAL = 16;
    public static final int ACC_INTERFACE = 512;
    public static final int ACC_PRIVATE = 2;
    public static final int ACC_PROTECTED = 4;
    public static final int ACC_PUBLIC = 1;
    public static final int ACC_STATIC = 8;
    public static final int ACC_SUPER = 32;
    public static final int ACC_SYNTHETIC = 4096;
    public static final int ACC_TRANSIENT = 128;
    public static final int ACONST_NULL = 1;
    public static final int ALOAD = 25;
    public static final int ANEWARRAY = 189;
    public static final int ARETURN = 176;
    public static final int ASM9 = 589824;
    public static final int ASTORE = 58;
    public static final int ATHROW = 191;
    public static final int BIPUSH = 16;
    public static final int CHECKCAST = 192;
    public static final int DUP = 89;
    public static final int F_APPEND = 1;
    public static final int F_SAME = 3;
    public static final int F_SAME1 = 4;
    public static final int GETFIELD = 180;
    public static final int GETSTATIC = 178;
    public static final int GOTO = 167;
    public static final int ICONST_0 = 3;
    public static final int ICONST_1 = 4;
    public static final int ICONST_2 = 5;
    public static final int ICONST_3 = 6;
    public static final int ICONST_4 = 7;
    public static final int ICONST_5 = 8;
    public static final int IF_ACMPEQ = 165;
    public static final int IF_ACMPNE = 166;
    public static final int IFEQ = 153;
    public static final int IFNE = 154;
    public static final int IFNONNULL = 199;
    public static final int IFNULL = 198;
    public static final int ILOAD = 21;
    public static final int INVOKEINTERFACE = 185;
    public static final int INVOKESPECIAL = 183;
    public static final int INVOKESTATIC = 184;
    public static final int INVOKEVIRTUAL = 182;
    public static final int IRETURN = 172;
    public static final int NEW = 187;
    public static final int POP = 87;
    public static final int PUTFIELD = 181;
    public static final int PUTSTATIC = 179;
    public static final int RETURN = 177;
    public static final int SIPUSH = 17;
    public static final int V1_8 = 52;
    public static final int ACC_BRIDGE = 64;
    public static final int ISTORE = 54;
    public static final int DLOAD = 24;
    public static final int LLOAD = 22;
    public static final int ASM5 = 327680;

    // Should be changed in case of ASM upgrade
    public final static int ASM_API_SELECTED = ASM9;
    public final static int JAVA_CLASS_VERSION = V1_8;

    public static Class<?> getOpcodesClass() {
        try {
            return Class.forName("org.objectweb.asm.Opcodes");
        } catch (ClassNotFoundException e) {
            throw ValidationException.notAvailableASMService();
        }
    }
}
