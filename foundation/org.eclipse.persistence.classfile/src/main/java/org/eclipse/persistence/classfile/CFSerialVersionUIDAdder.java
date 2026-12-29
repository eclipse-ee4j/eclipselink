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

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static java.lang.classfile.ClassFile.ACC_ABSTRACT;
import static java.lang.classfile.ClassFile.ACC_ENUM;
import static java.lang.classfile.ClassFile.ACC_FINAL;
import static java.lang.classfile.ClassFile.ACC_INTERFACE;
import static java.lang.classfile.ClassFile.ACC_NATIVE;
import static java.lang.classfile.ClassFile.ACC_PRIVATE;
import static java.lang.classfile.ClassFile.ACC_PROTECTED;
import static java.lang.classfile.ClassFile.ACC_PUBLIC;
import static java.lang.classfile.ClassFile.ACC_STATIC;
import static java.lang.classfile.ClassFile.ACC_STRICT;
import static java.lang.classfile.ClassFile.ACC_SYNCHRONIZED;
import static java.lang.classfile.ClassFile.ACC_TRANSIENT;
import static java.lang.classfile.ClassFile.ACC_VOLATILE;

/**
 * Adds the default {@code serialVersionUID}, as defined by the Java Object Serialization Specification, to classes
 * which do not declare one. It is computed from the members which arrive here, so before weaving changes them.
 */
final class CFSerialVersionUIDAdder extends CFClassVisitor {

    private static final int FIELD_FLAGS = ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED | ACC_STATIC | ACC_FINAL
            | ACC_VOLATILE | ACC_TRANSIENT;
    private static final int METHOD_FLAGS = ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED | ACC_STATIC | ACC_FINAL
            | ACC_SYNCHRONIZED | ACC_NATIVE | ACC_ABSTRACT | ACC_STRICT;

    private record Member(String name, int access, String descriptor) {
    }

    private final List<Member> fields = new ArrayList<>();
    private final List<Member> constructors = new ArrayList<>();
    private final List<Member> methods = new ArrayList<>();
    private boolean compute;
    private boolean staticInitializer;
    private int access;
    private String name;
    private String[] interfaces;

    public CFSerialVersionUIDAdder(CFClassVisitor next) {
        super(next);
    }

    @Override
    public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
        this.compute = (access & ACC_ENUM) == 0;
        this.access = access;
        this.name = name;
        this.interfaces = interfaces == null ? new String[0] : interfaces.clone();
        super.visit(version, access, name, signature, superName, interfaces);
    }

    @Override
    public void visitInnerClass(String name, String outerName, String innerName, int access) {
        if (name.equals(this.name)) {
            // flags of a member class are only complete here
            this.access = access;
        }
        super.visitInnerClass(name, outerName, innerName, access);
    }

    @Override
    public CFFieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
        if ("serialVersionUID".equals(name)) {
            compute = false;
        }
        if (compute && ((access & ACC_PRIVATE) == 0 || (access & (ACC_STATIC | ACC_TRANSIENT)) == 0)) {
            fields.add(new Member(name, access & FIELD_FLAGS, descriptor));
        }
        return super.visitField(access, name, descriptor, signature, value);
    }

    @Override
    public CFMethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        if ("<clinit>".equals(name)) {
            staticInitializer = true;
        } else if (compute && (access & ACC_PRIVATE) == 0) {
            ("<init>".equals(name) ? constructors : methods).add(new Member(name, access & METHOD_FLAGS, descriptor));
        }
        return super.visitMethod(access, name, descriptor, signature, exceptions);
    }

    @Override
    public void visitEnd() {
        if (compute) {
            CFFieldVisitor field = super.visitField(ACC_STATIC | ACC_FINAL, "serialVersionUID", "J", null, computeSerialVersionUID());
            if (field != null) {
                field.visitEnd();
            }
        }
        super.visitEnd();
    }

    private long computeSerialVersionUID() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF(name.replace('/', '.'));
            int classAccess = access;
            if ((classAccess & ACC_INTERFACE) != 0) {
                classAccess = methods.isEmpty() ? classAccess & ~ACC_ABSTRACT : classAccess | ACC_ABSTRACT;
            }
            out.writeInt(classAccess & (ACC_PUBLIC | ACC_FINAL | ACC_INTERFACE | ACC_ABSTRACT));
            Arrays.sort(interfaces);
            for (String type : interfaces) {
                out.writeUTF(type.replace('/', '.'));
            }
            write(fields, out, false);
            if (staticInitializer) {
                out.writeUTF("<clinit>");
                out.writeInt(ACC_STATIC);
                out.writeUTF("()V");
            }
            write(constructors, out, true);
            write(methods, out, true);
            // SHA-1 is required by the serialization specification
            byte[] hash = MessageDigest.getInstance("SHA").digest(bytes.toByteArray());
            long result = 0;
            for (int i = 7; i >= 0; i--) {
                result = (result << 8) | (hash[i] & 0xff);
            }
            return result;
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot compute serialVersionUID of " + name, e);
        }
    }

    private static void write(List<Member> members, DataOutputStream out, boolean dotted) throws IOException {
        members.sort(Comparator.comparing(Member::name).thenComparing(Member::descriptor));
        for (Member member : members) {
            out.writeUTF(member.name());
            out.writeInt(member.access());
            out.writeUTF(dotted ? member.descriptor().replace('/', '.') : member.descriptor());
        }
    }
}
