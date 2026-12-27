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
package org.eclipse.persistence.classfile;


import java.lang.reflect.Method;
import java.util.Arrays;

final class TypeImpl extends org.eclipse.persistence.asm.Type {

    private final CFType type;

    public TypeImpl(final Class<?> clazz) {
        if (clazz != null) {
            this.type = CFType.getType(clazz);
        } else {
            this.type = CFType.VOID_TYPE;
        }
    }

    public TypeImpl(final String typeDescriptor) {
        this.type = CFType.getType(typeDescriptor);
    }

    /**
     * Class name of a type found as an annotation value, {@code null} if the value is not a type.
     */
    public static String toClassName(final Object value) {
        return value instanceof CFType type ? type.getClassName() : null;
    }

    @Override
    public String getDescriptor() {
        return this.type.getDescriptor();
    }

    @Override
    public String getInternalName() {
        return this.type.getInternalName();
    }

    @Override
    public int getSort() {
        return this.type.getSort();
    }

    @Override
    public int getOpcode(final int opcode) {
        return this.type.getOpcode(opcode);
    }

    @Override
    protected String getMethodDescriptorInternal(final Method method) {
        return CFType.getMethodDescriptor(method);
    }

    @Override
    public String getMethodDescriptorInternal(org.eclipse.persistence.asm.Type returnType, org.eclipse.persistence.asm.Type... argumentTypes) {
        CFType[] unwrappedArgumentTypes = Arrays.stream(argumentTypes).map(value -> value.unwrap()).toArray(CFType[]::new);
        return CFType.getMethodDescriptor(returnType.unwrap(), unwrappedArgumentTypes);
    }

    @Override
    public String getClassName() {
        return this.type.getClassName();
    }

    @Override
    @SuppressWarnings({"unchecked"})
    public <T> T unwrap() {
        return (T)this.type;
    }
}
