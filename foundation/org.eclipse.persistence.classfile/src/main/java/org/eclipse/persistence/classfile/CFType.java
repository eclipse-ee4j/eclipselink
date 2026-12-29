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

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

/**
 * Field or method type, compatible with {@code org.objectweb.asm.Type}.
 */
final class CFType {

    public static final CFType VOID_TYPE = new CFType("V");

    /** Descriptor characters at the index of their sort, which has the same value as in ASM. */
    private static final String SORTS = "VZCBSIFJD[L(";
    private static final int IALOAD = 46;
    private static final int IASTORE = 79;

    private final String descriptor;

    private CFType(String descriptor) {
        this.descriptor = descriptor;
    }

    public static CFType getType(Class<?> clazz) {
        return new CFType(clazz.descriptorString());
    }

    public static CFType getType(String descriptor) {
        // ASM tolerates array types wrapped as a class name, for example L[I;
        return new CFType(descriptor.startsWith("L[") ? descriptor.substring(1, descriptor.length() - 1) : descriptor);
    }

    public String getDescriptor() {
        return descriptor;
    }

    public String getInternalName() {
        return descriptor.charAt(0) == 'L' ? descriptor.substring(1, descriptor.length() - 1) : descriptor;
    }

    public int getSort() {
        return SORTS.indexOf(descriptor.charAt(0));
    }

    public int getOpcode(int opcode) {
        char type = descriptor.charAt(0);
        if (opcode == IALOAD || opcode == IASTORE) {
            return opcode + switch (type) {
                case 'I' -> 0;
                case 'J' -> 1;
                case 'F' -> 2;
                case 'D' -> 3;
                case 'Z', 'B' -> 5;
                case 'C' -> 6;
                case 'S' -> 7;
                default -> 4;
            };
        }
        return opcode + switch (type) {
            case 'Z', 'B', 'C', 'S', 'I' -> 0;
            case 'J' -> 1;
            case 'F' -> 2;
            case 'D' -> 3;
            case 'V' -> 5;
            default -> 4;
        };
    }

    public static String getMethodDescriptor(Method method) {
        return MethodType.methodType(method.getReturnType(), method.getParameterTypes()).descriptorString();
    }

    public static String getMethodDescriptor(CFType returnType, CFType... argumentTypes) {
        StringBuilder result = new StringBuilder("(");
        for (CFType argumentType : argumentTypes) {
            result.append(argumentType.descriptor);
        }
        return result.append(')').append(returnType.descriptor).toString();
    }

    public String getClassName() {
        int dimensions = 0;
        while (descriptor.charAt(dimensions) == '[') {
            dimensions++;
        }
        String element = switch (descriptor.charAt(dimensions)) {
            case 'V' -> "void";
            case 'Z' -> "boolean";
            case 'C' -> "char";
            case 'B' -> "byte";
            case 'S' -> "short";
            case 'I' -> "int";
            case 'F' -> "float";
            case 'J' -> "long";
            case 'D' -> "double";
            case 'L' -> descriptor.substring(dimensions + 1, descriptor.length() - 1).replace('/', '.');
            default -> descriptor;
        };
        return element + "[]".repeat(dimensions);
    }

    ConstantDesc toConstant() {
        return descriptor.charAt(0) == '(' ? MethodTypeDesc.ofDescriptor(descriptor) : ClassDesc.ofDescriptor(descriptor);
    }
}
