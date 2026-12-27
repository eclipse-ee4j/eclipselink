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

import org.eclipse.persistence.asm.Attribute;
import org.eclipse.persistence.asm.ClassVisitor;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

final class ClassReaderImpl extends org.eclipse.persistence.asm.ClassReader {

    private final CFClassReader cfClassReader;

    public ClassReaderImpl(final InputStream inputStream) throws IOException {
        cfClassReader = new CFClassReader(inputStream);
    }

    public ClassReaderImpl(final byte[] classFileBuffer) throws IOException {
        cfClassReader = new CFClassReader(classFileBuffer);
    }

    public ClassReaderImpl(final byte[] classFileBuffer, final int classFileOffset, final int classFileLength) throws IOException {
        cfClassReader = new CFClassReader(classFileBuffer, classFileOffset, classFileLength);
    }

    @Override
    public void accept(ClassVisitor classVisitor, int parsingOptions) {
        cfClassReader.accept(classVisitor.unwrap(), parsingOptions);
    }

    @Override
    public void accept(ClassVisitor classVisitor, Attribute[] attributePrototypes, int parsingOptions) {
        CFAttribute[] attributePrototypesUnwrap = Arrays.stream(attributePrototypes).map(value -> value.unwrap()).toArray(CFAttribute[]::new);
        cfClassReader.accept(classVisitor.unwrap(), attributePrototypesUnwrap, parsingOptions);
    }

    @Override
    public int getAccess() {
        return cfClassReader.getAccess();
    }

    @Override
    public String getSuperName() {
        return cfClassReader.getSuperName();
    }

    @Override
    public String[] getInterfaces() {
        return cfClassReader.getInterfaces();
    }

    @Override
    @SuppressWarnings({"unchecked"})
    public <T> T unwrap() {
        return (T)this.cfClassReader;
    }
}
