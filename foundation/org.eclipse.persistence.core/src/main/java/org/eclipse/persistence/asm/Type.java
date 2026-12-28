/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 2023 Oracle and/or its affiliates. All rights reserved.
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

import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

public abstract class Type {

    public static final int BOOLEAN = 1;
    public static final int BYTE = 3;
    public static final int CHAR = 2;
    public static final int DOUBLE = 8;
    public static final int FLOAT = 6;
    public static final int INT = 5;
    public static final int LONG = 7;
    public static final int SHORT = 4;
    /** Not created by {@link ASMFactory} here: that initializes a subclass and can deadlock with a thread which starts there. */
    public static final Type VOID_TYPE = new VoidType();

    public static Type getType(final String typeDescriptor) {
        return ASMFactory.createType(typeDescriptor);
    }

    public static Type getType(final Class<?> clazz) {
        return ASMFactory.createType(clazz);
    }

    public static String getMethodDescriptor(final Method method) {
        return MethodType.methodType(method.getReturnType(), method.getParameterTypes()).descriptorString();
    }

    public static String getMethodDescriptor(final Type returnType, final Type... argumentTypes) {
        StringBuilder descriptor = new StringBuilder("(");
        for (Type argumentType : argumentTypes) {
            descriptor.append(argumentType.getDescriptor());
        }
        return descriptor.append(')').append(returnType.getDescriptor()).toString();
    }

    public static String getDescriptor(final Class<?> clazz) {
        return clazz.descriptorString();
    }

    public static String getInternalName(final Class<?> clazz) {
        return clazz.getName().replace('.', '/');
    }

    public static Object getTypeClassName(Object value) {
        try {
            if (Class.forName("org.objectweb.asm.Type").isInstance(value)) {
                return ((org.objectweb.asm.Type) value).getClassName();
            }
        } catch (ClassNotFoundException e) {
            //ignore
        }
        return null;
    }

    public abstract String getDescriptor();

    public abstract String getInternalName();

    public abstract int getSort();

    public abstract int getOpcode(final int opcode);

    protected abstract String getMethodDescriptorInternal(final Method method);

    protected abstract String getMethodDescriptorInternal(final Type returnType, final Type... argumentTypes);

    public abstract String getClassName();

    public abstract <T> T unwrap();

    /** Only used by the initializer of {@link Type}, asks the bytecode library when it is called. */
    private static final class VoidType extends Type {

        private static Type type() {
            return ASMFactory.createVoidType();
        }

        @Override
        public String getDescriptor() {
            return type().getDescriptor();
        }

        @Override
        public String getInternalName() {
            return type().getInternalName();
        }

        @Override
        public int getSort() {
            return type().getSort();
        }

        @Override
        public int getOpcode(final int opcode) {
            return type().getOpcode(opcode);
        }

        @Override
        protected String getMethodDescriptorInternal(final Method method) {
            return type().getMethodDescriptorInternal(method);
        }

        @Override
        protected String getMethodDescriptorInternal(final Type returnType, final Type... argumentTypes) {
            return type().getMethodDescriptorInternal(returnType, argumentTypes);
        }

        @Override
        public String getClassName() {
            return type().getClassName();
        }

        @Override
        public <T> T unwrap() {
            return type().unwrap();
        }
    }
}
