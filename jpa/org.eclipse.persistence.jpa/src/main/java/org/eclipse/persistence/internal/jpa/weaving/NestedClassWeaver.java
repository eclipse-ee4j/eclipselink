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

package org.eclipse.persistence.internal.jpa.weaving;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.persistence.asm.ASMFactory;
import org.eclipse.persistence.asm.AnnotationVisitor;
import org.eclipse.persistence.asm.ClassVisitor;
import org.eclipse.persistence.asm.FieldVisitor;
import org.eclipse.persistence.asm.Label;
import org.eclipse.persistence.asm.MethodVisitor;
import org.eclipse.persistence.asm.Opcodes;
import org.eclipse.persistence.asm.Type;

/**
 * INTERNAL:
 * Weaves the code of a class which accesses fields of managed classes in the same nest, for example a builder nested in
 * an entity. The class itself does not have to be managed.
 * <p>
 * Each access to such a field is replaced by a call of a private static method, which is added to the class:
 * <pre>
 * private static String _persistence_get-Item-name(Item item) {
 *     return WovenClasses.canCall(item, Item.class, "_persistence_get_name") ? item._persistence_get_name() : item.name;
 * }
 * </pre>
 * The check is needed because nothing is known about the managed class: it may be loaded later, it may have been loaded
 * before the weaver was registered, or another persistence unit may have woven it with other settings.
 */
class NestedClassWeaver extends ClassVisitor {

    // A name with this character can not be used in Java code.
    private static final String GETTER_PREFIX = "_persistence_get-";
    private static final String SETTER_PREFIX = "_persistence_set-";
    private static final String WOVEN_CLASSES = "org/eclipse/persistence/internal/weaving/WovenClasses";
    /** Java 5, older classes can not contain class constants. */
    private static final int CLASS_VERSION_WITH_CLASS_CONSTANTS = 49;
    private static final int CLASS_VERSION_WITH_FRAMES = 50;
    /** Java 8, older interfaces can not contain private methods. */
    private static final int CLASS_VERSION_WITH_INTERFACE_METHODS = 52;

    /**
     * Method which replaces the access to a field.
     *
     * @param declaringClass name of the class which declares the field, the owner or one of its parents
     */
    record AccessMethod(boolean isGetter, String owner, String field, String fieldDescriptor, String declaringClass) {

        String name() {
            return (isGetter ? GETTER_PREFIX : SETTER_PREFIX) + owner.substring(owner.lastIndexOf('/') + 1) + '-' + field;
        }

        String descriptor() {
            return isGetter ? "(L" + owner + ";)" + fieldDescriptor : "(L" + owner + ";" + fieldDescriptor + ")V";
        }
    }

    private final ClassVisitor classWriter;
    private final NestedClassAccess access;
    private final Predicate<String> ignoredOwner;
    private final Collection<AccessMethod> allowedMethods;
    private final Set<AccessMethod> accessMethods;
    /** Names of the added methods which the class already has, because it was woven before. */
    private final Set<String> presentMethods = new HashSet<>();
    private String className;
    private int majorVersion;
    private boolean isInterface;

    /**
     * @param ignoredOwner   classes with fields which are not handled here
     * @param allowedMethods the methods of the loaded class if it is redefined, because the JVM does not allow to add or
     *                       to remove methods, otherwise {@code null}
     */
    NestedClassWeaver(ClassVisitor classWriter, NestedClassAccess access, Predicate<String> ignoredOwner, Collection<AccessMethod> allowedMethods) {
        super(Opcodes.ASM_API_SELECTED, classWriter);
        super.setCustomClassVisitor(this);
        this.classWriter = classWriter;
        this.access = access;
        this.ignoredOwner = ignoredOwner;
        this.allowedMethods = allowedMethods;
        this.accessMethods = allowedMethods == null ? new LinkedHashSet<>() : new LinkedHashSet<>(allowedMethods);
    }

    /**
     * Return if a method with this name was added by this class.
     */
    static boolean isAccessMethod(String methodName) {
        return methodName.startsWith(GETTER_PREFIX) || methodName.startsWith(SETTER_PREFIX);
    }

    /**
     * Return the methods added to the class. The class was not changed if there are none.
     */
    Set<AccessMethod> getAccessMethods() {
        return accessMethods;
    }

    @Override
    public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
        this.className = name;
        this.majorVersion = version & 0xFFFF;
        this.isInterface = (access & Opcodes.ACC_INTERFACE) != 0;
        super.visitSuper(version, access, name, signature, superName, interfaces);
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
        MethodVisitor visitor = super.visitMethodSuper(access, name, desc, signature, exceptions);
        // Methods added by another weaver access the field directly on purpose.
        if (isAccessMethod(name)) {
            presentMethods.add(name + desc);
            return visitor;
        }
        return new FieldAccessWeaver(name, desc, visitor);
    }

    @Override
    public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
        return super.visitAnnotationSuper(desc, visible);
    }

    @Override
    public FieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
        return super.visitFieldSuper(access, name, desc, signature, value);
    }

    @Override
    public void visitEnd() {
        for (AccessMethod method : accessMethods) {
            if (!presentMethods.contains(method.name() + method.descriptor())) {
                addAccessMethod(method);
            }
        }
        classWriter.visitEnd();
    }

    private AccessMethod findAccessMethod(int opcode, String owner, String name, String desc) {
        if ((opcode != Opcodes.GETFIELD && opcode != Opcodes.PUTFIELD) || ignoredOwner.test(owner)
                || majorVersion < (isInterface ? CLASS_VERSION_WITH_INTERFACE_METHODS : CLASS_VERSION_WITH_CLASS_CONSTANTS)) {
            return null;
        }
        NestedClassAccess.Attribute attribute = access.getAttribute(className, owner, name, desc);
        if (attribute == null) {
            return null;
        }
        boolean isGetter = opcode == Opcodes.GETFIELD;
        String marker = isGetter ? attribute.getterMarker() : attribute.setterMarker();
        if (marker == null) {
            return null;
        }
        AccessMethod method = new AccessMethod(isGetter, owner, name, desc, attribute.declaringClass());
        return allowedMethods == null || allowedMethods.contains(method) ? method : null;
    }

    private void addAccessMethod(AccessMethod method) {
        Type type = Type.getType(method.fieldDescriptor());
        String owner = method.owner();
        // The method is private, so it does not change the default serialVersionUID.
        MethodVisitor visitor = classWriter.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                method.name(), method.descriptor(), null, null);
        Label notWoven = ASMFactory.createLabel();
        String accessor = (method.isGetter() ? ClassWeaver.PERSISTENCE_GET : ClassWeaver.PERSISTENCE_SET) + method.field();
        visitor.visitCode();
        visitor.visitVarInsn(Opcodes.ALOAD, 0);
        visitor.visitLdcInsn(Type.getType('L' + method.declaringClass() + ';').unwrap());
        visitor.visitLdcInsn(accessor);
        visitor.visitMethodInsn(Opcodes.INVOKESTATIC, WOVEN_CLASSES, "canCall", "(Ljava/lang/Object;Ljava/lang/Class;Ljava/lang/String;)Z", false);
        visitor.visitJumpInsn(Opcodes.IFEQ, notWoven);
        int returnOpcode;
        visitor.visitVarInsn(Opcodes.ALOAD, 0);
        if (method.isGetter()) {
            returnOpcode = type.getOpcode(Opcodes.IRETURN);
            visitor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, owner, accessor, "()" + method.fieldDescriptor(), false);
        } else {
            returnOpcode = Opcodes.RETURN;
            visitor.visitVarInsn(type.getOpcode(Opcodes.ILOAD), 1);
            visitor.visitMethodInsn(Opcodes.INVOKEVIRTUAL, owner, accessor, "(" + method.fieldDescriptor() + ")V", false);
        }
        visitor.visitInsn(returnOpcode);
        visitor.visitLabel(notWoven);
        if (majorVersion >= CLASS_VERSION_WITH_FRAMES) {
            visitor.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
        }
        visitor.visitVarInsn(Opcodes.ALOAD, 0);
        if (method.isGetter()) {
            visitor.visitFieldInsn(Opcodes.GETFIELD, owner, method.field(), method.fieldDescriptor());
        } else {
            visitor.visitVarInsn(type.getOpcode(Opcodes.ILOAD), 1);
            visitor.visitFieldInsn(Opcodes.PUTFIELD, owner, method.field(), method.fieldDescriptor());
        }
        visitor.visitInsn(returnOpcode);
        // Large enough for long and double, the frames and the sizes of all other methods stay as they are.
        visitor.visitMaxs(3, 3);
        visitor.visitEnd();
    }

    /**
     * Replaces the access to fields and leaves everything else as it is.
     */
    private final class FieldAccessWeaver extends MethodWeaver {

        FieldAccessWeaver(String methodName, String methodDescriptor, MethodVisitor visitor) {
            super(null, methodName, methodDescriptor, visitor);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean intf) {
            super.visitMethodInsnSuper(opcode, owner, name, desc, intf);
        }

        @Override
        public void weaveBeginningOfMethodIfRequired() {
            // Only managed classes need this.
        }

        @Override
        public void weaveEndOfMethodIfRequired() {
            // Only managed classes need this.
        }

        @Override
        public void weaveAttributesIfRequired(int opcode, String owner, String name, String desc) {
            AccessMethod method = findAccessMethod(opcode, owner, name, desc);
            if (method == null) {
                super.visitFieldInsnSuper(opcode, owner, name, desc);
            } else {
                accessMethods.add(method);
                // Needs the same number of bytes and leaves the same stack.
                super.visitMethodInsnSuper(Opcodes.INVOKESTATIC, className, method.name(), method.descriptor(), isInterface);
            }
        }
    }
}
