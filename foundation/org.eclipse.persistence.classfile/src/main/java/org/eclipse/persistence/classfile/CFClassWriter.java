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

import java.io.InputStream;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attribute;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.FieldElement;
import java.lang.classfile.Label;
import java.lang.classfile.MethodElement;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.attribute.ExceptionsAttribute;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.InnerClassesAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.ConstantPoolBuilder;
import java.lang.classfile.constantpool.NameAndTypeEntry;
import java.lang.classfile.instruction.ArrayLoadInstruction;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ConvertInstruction;
import java.lang.classfile.instruction.MonitorInstruction;
import java.lang.classfile.instruction.NewPrimitiveArrayInstruction;
import java.lang.classfile.instruction.NopInstruction;
import java.lang.classfile.instruction.OperatorInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.classfile.instruction.ThrowInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Records the content of a class and builds the class file in {@link #toByteArray()}. The ClassFile API builds fields,
 * methods and code inside callbacks, which does not fit callers sending one instruction at a time.
 * <p>
 * Callers do not always call {@code visitEnd()}, so nothing here relies on it. Stack map frames and the sizes of the
 * operand stack and of the local variables are always computed.
 */
class CFClassWriter extends CFClassVisitor {

    private static final int U2 = 0xffff;
    private static final Opcode[] OPCODES = new Opcode[256];

    static {
        for (Opcode opcode : Opcode.values()) {
            // skips the wide pseudo opcodes
            if (opcode.bytecode() < OPCODES.length) {
                OPCODES[opcode.bytecode()] = opcode;
            }
        }
    }

    private final ClassLoader loader;
    private final Annotations annotations = new Annotations();
    private final List<InnerClassInfo> innerClasses = new ArrayList<>();
    private final List<ClassElement> otherElements = new ArrayList<>();
    private final List<FieldRecorder> fields = new ArrayList<>();
    private final List<MethodRecorder> methods = new ArrayList<>();
    private int version;
    private int access;
    private String name;
    private String signature;
    private String superName;
    private String[] interfaces;

    /**
     * @param loader loader used to find the class files of referenced classes, may be {@code null}
     */
    public CFClassWriter(ClassLoader loader) {
        this.loader = loader;
    }

    @Override
    public final void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
        this.version = version;
        this.access = access;
        this.name = name;
        this.signature = signature;
        this.superName = superName;
        this.interfaces = interfaces == null ? new String[0] : interfaces;
    }

    @Override
    public final void visitInnerClass(String name, String outerName, String innerName, int access) {
        innerClasses.add(InnerClassInfo.of(classDesc(name), Optional.ofNullable(outerName).map(CFClassWriter::classDesc),
                Optional.ofNullable(innerName), access & U2));
    }

    @Override
    public final CFAnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
        return annotations.add(descriptor, visible);
    }

    @Override
    public final CFFieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
        FieldRecorder field = new FieldRecorder(access, name, descriptor, signature, value);
        fields.add(field);
        return field;
    }

    @Override
    public final CFMethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        MethodRecorder method = new MethodRecorder(access, name, descriptor, signature, exceptions);
        methods.add(method);
        return method;
    }

    @Override
    final void visitOther(ClassElement element) {
        otherElements.add(element);
    }

    public byte[] toByteArray() {
        return ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(hierarchyResolver()))
                .build(classDesc(name), this::build);
    }

    private void build(ClassBuilder builder) {
        ConstantPoolBuilder pool = builder.constantPool();
        builder.withVersion(version & U2, version >>> 16);
        builder.withFlags(access & U2);
        if (superName != null) {
            builder.withSuperclass(classDesc(superName));
        }
        builder.withInterfaceSymbols(classDescs(interfaces));
        if (signature != null) {
            builder.with(SignatureAttribute.of(pool.utf8Entry(signature)));
        }
        annotations.forEachAttribute(attribute -> builder.with((ClassElement) attribute));
        if (!innerClasses.isEmpty()) {
            builder.with(InnerClassesAttribute.of(innerClasses));
        }
        otherElements.forEach(builder::with);
        fields.forEach(field -> field.build(builder));
        methods.forEach(method -> method.build(builder));
    }

    /**
     * Reads the class files of other classes instead of loading the classes: this may run while one of them is loaded.
     */
    private ClassHierarchyResolver hierarchyResolver() {
        ClassHierarchyResolver others = ClassHierarchyResolver.ofResourceParsing(this::openClassFile)
                .orElse(ClassHierarchyResolver.defaultResolver());
        ClassDesc self = classDesc(name);
        if ((access & ClassFile.ACC_INTERFACE) != 0) {
            return ClassHierarchyResolver.of(List.of(self), Map.of()).orElse(others);
        }
        return superName == null ? others
                : ClassHierarchyResolver.of(List.of(), Map.of(self, classDesc(superName))).orElse(others);
    }

    private InputStream openClassFile(ClassDesc type) {
        // the default resolver knows the classes of the JDK without reading their files
        if (!type.isClassOrInterface() || type.packageName().startsWith("java.")) {
            return null;
        }
        String descriptor = type.descriptorString();
        String resource = descriptor.substring(1, descriptor.length() - 1) + ".class";
        for (ClassLoader candidate : new ClassLoader[] {
                loader, Thread.currentThread().getContextClassLoader(), CFClassWriter.class.getClassLoader()}) {
            InputStream stream = candidate == null ? null : candidate.getResourceAsStream(resource);
            if (stream != null) {
                return stream;
            }
        }
        return null;
    }

    private static ClassDesc classDesc(String internalName) {
        return internalName.charAt(0) == '[' ? ClassDesc.ofDescriptor(internalName) : ClassDesc.ofInternalName(internalName);
    }

    private static List<ClassDesc> classDescs(String[] internalNames) {
        return Arrays.stream(internalNames).map(CFClassWriter::classDesc).toList();
    }

    /**
     * Annotations of a class, field or method, registered when they start and built when the class is written.
     */
    private static final class Annotations {

        private final List<AnnotationRecorder> visible = new ArrayList<>();
        private final List<AnnotationRecorder> invisible = new ArrayList<>();

        CFAnnotationVisitor add(String descriptor, boolean isVisible) {
            AnnotationRecorder annotation = new AnnotationRecorder(descriptor);
            (isVisible ? visible : invisible).add(annotation);
            return annotation;
        }

        void forEachAttribute(Consumer<Attribute<?>> consumer) {
            if (!visible.isEmpty()) {
                consumer.accept(RuntimeVisibleAnnotationsAttribute.of(visible.stream().map(AnnotationRecorder::toAnnotation).toList()));
            }
            if (!invisible.isEmpty()) {
                consumer.accept(RuntimeInvisibleAnnotationsAttribute.of(invisible.stream().map(AnnotationRecorder::toAnnotation).toList()));
            }
        }
    }

    private static final class AnnotationRecorder extends CFAnnotationVisitor {

        private record Element(String name, Supplier<AnnotationValue> value) {
        }

        private final String descriptor;
        private final List<Element> elements = new ArrayList<>();

        /**
         * @param descriptor type of the annotation, {@code null} for an array of values
         */
        AnnotationRecorder(String descriptor) {
            this.descriptor = descriptor;
        }

        Annotation toAnnotation() {
            return Annotation.of(ClassDesc.ofDescriptor(descriptor), elements.stream()
                    .map(element -> AnnotationElement.of(element.name(), element.value().get())).toList());
        }

        private AnnotationValue toArray() {
            return AnnotationValue.ofArray(elements.stream().map(element -> element.value().get()).toList());
        }

        @Override
        public void visit(String name, Object value) {
            elements.add(new Element(name, () -> value instanceof CFType type
                    ? AnnotationValue.ofClass(ClassDesc.ofDescriptor(type.getDescriptor()))
                    : AnnotationValue.of(value)));
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            elements.add(new Element(name, () -> AnnotationValue.ofEnum(ClassDesc.ofDescriptor(descriptor), value)));
        }

        @Override
        public CFAnnotationVisitor visitAnnotation(String name, String descriptor) {
            AnnotationRecorder nested = new AnnotationRecorder(descriptor);
            elements.add(new Element(name, () -> AnnotationValue.ofAnnotation(nested.toAnnotation())));
            return nested;
        }

        @Override
        public CFAnnotationVisitor visitArray(String name) {
            AnnotationRecorder array = new AnnotationRecorder(null);
            elements.add(new Element(name, array::toArray));
            return array;
        }
    }

    private static final class FieldRecorder extends CFFieldVisitor {

        private final int access;
        private final String name;
        private final String descriptor;
        private final String signature;
        private final Object value;
        private final Annotations annotations = new Annotations();
        private final List<FieldElement> otherElements = new ArrayList<>();

        FieldRecorder(int access, String name, String descriptor, String signature, Object value) {
            this.access = access;
            this.name = name;
            this.descriptor = descriptor;
            this.signature = signature;
            this.value = value;
        }

        @Override
        public CFAnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            return annotations.add(descriptor, visible);
        }

        @Override
        void visitOther(FieldElement element) {
            otherElements.add(element);
        }

        void build(ClassBuilder classBuilder) {
            ConstantPoolBuilder pool = classBuilder.constantPool();
            classBuilder.withField(pool.utf8Entry(name), pool.utf8Entry(descriptor), builder -> {
                builder.withFlags(access & U2);
                if (signature != null) {
                    builder.with(SignatureAttribute.of(pool.utf8Entry(signature)));
                }
                if (value != null) {
                    builder.with(ConstantValueAttribute.of(constantValue()));
                }
                annotations.forEachAttribute(attribute -> builder.with((FieldElement) attribute));
                otherElements.forEach(builder::with);
            });
        }

        private ConstantDesc constantValue() {
            return switch (value) {
                case Boolean constant -> constant ? 1 : 0;
                case Character constant -> (int) constant;
                case Byte constant -> constant.intValue();
                case Short constant -> constant.intValue();
                default -> (ConstantDesc) value;
            };
        }
    }

    private static final class MethodRecorder extends CFMethodVisitor {

        private static final int ILOAD = 21;
        private static final int ISTORE = 54;
        private static final TypeKind[] KINDS = {
                TypeKind.INT, TypeKind.LONG, TypeKind.FLOAT, TypeKind.DOUBLE, TypeKind.REFERENCE};

        /** Adds one recorded call to the code which is being built. */
        @FunctionalInterface
        private interface Step {
            void replay(CodeBuilder code, Function<CFLabel, Label> labels);
        }

        private final int access;
        private final String name;
        private final String descriptor;
        private final String signature;
        private final String[] exceptions;
        private final Annotations annotations = new Annotations();
        private final List<MethodElement> otherElements = new ArrayList<>();
        private final List<Step> steps = new ArrayList<>();

        MethodRecorder(int access, String name, String descriptor, String signature, String[] exceptions) {
            this.access = access;
            this.name = name;
            this.descriptor = descriptor;
            this.signature = signature;
            this.exceptions = exceptions;
        }

        void build(ClassBuilder classBuilder) {
            ConstantPoolBuilder pool = classBuilder.constantPool();
            classBuilder.withMethod(pool.utf8Entry(name), pool.utf8Entry(descriptor), access & U2, builder -> {
                if (signature != null) {
                    builder.with(SignatureAttribute.of(pool.utf8Entry(signature)));
                }
                if (exceptions != null && exceptions.length > 0) {
                    builder.with(ExceptionsAttribute.ofSymbols(classDescs(exceptions)));
                }
                annotations.forEachAttribute(attribute -> builder.with((MethodElement) attribute));
                otherElements.forEach(builder::with);
                if (!steps.isEmpty()) {
                    builder.withCode(this::buildCode);
                }
            });
        }

        /**
         * The API calls this again if a jump turns out to be too long, so labels must not survive a run.
         */
        private void buildCode(CodeBuilder code) {
            Map<CFLabel, Label> labels = new IdentityHashMap<>();
            for (Step step : steps) {
                step.replay(code, label -> labels.computeIfAbsent(label, key -> code.newLabel()));
            }
        }

        // PERF: entries made of the plain names, so that no descriptor is created and checked for every instruction
        private static ClassEntry classEntry(ConstantPoolBuilder pool, String internalName) {
            return pool.classEntry(pool.utf8Entry(internalName));
        }

        private static NameAndTypeEntry nameAndType(ConstantPoolBuilder pool, String name, String descriptor) {
            return pool.nameAndTypeEntry(pool.utf8Entry(name), pool.utf8Entry(descriptor));
        }

        private void add(CodeElement element) {
            steps.add((code, ignored) -> code.with(element));
        }

        @Override
        public CFAnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            return annotations.add(descriptor, visible);
        }

        @Override
        void visitOther(MethodElement element) {
            otherElements.add(element);
        }

        @Override
        void visitOtherCode(CodeSource source) {
            steps.add((code, labels) -> code.with(source.create(labels)));
        }

        @Override
        public void visitInsn(int opcode) {
            Opcode operation = OPCODES[opcode];
            add(switch (operation.kind()) {
                case OPERATOR -> OperatorInstruction.of(operation);
                case CONVERT -> ConvertInstruction.of(operation);
                case ARRAY_LOAD -> ArrayLoadInstruction.of(operation);
                case ARRAY_STORE -> ArrayStoreInstruction.of(operation);
                case STACK -> StackInstruction.of(operation);
                case RETURN -> ReturnInstruction.of(operation);
                case THROW_EXCEPTION -> ThrowInstruction.of();
                case MONITOR -> MonitorInstruction.of(operation);
                case NOP -> NopInstruction.of();
                case CONSTANT -> ConstantInstruction.ofIntrinsic(operation);
                default -> throw new IllegalArgumentException("Unexpected opcode " + operation);
            });
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            Opcode operation = OPCODES[opcode];
            add(operation == Opcode.NEWARRAY
                    ? NewPrimitiveArrayInstruction.of(TypeKind.fromNewarrayCode(operand))
                    : ConstantInstruction.ofArgument(operation, operand));
        }

        @Override
        public void visitVarInsn(int opcode, int slot) {
            if (opcode < ISTORE) {
                steps.add((code, ignored) -> code.loadLocal(KINDS[opcode - ILOAD], slot));
            } else {
                steps.add((code, ignored) -> code.storeLocal(KINDS[opcode - ISTORE], slot));
            }
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            Opcode operation = OPCODES[opcode];
            steps.add((code, ignored) -> {
                ClassEntry desc = classEntry(code.constantPool(), type);
                switch (operation) {
                    case NEW -> code.new_(desc);
                    case ANEWARRAY -> code.anewarray(desc);
                    case CHECKCAST -> code.checkcast(desc);
                    case INSTANCEOF -> code.instanceOf(desc);
                    default -> throw new IllegalArgumentException("Unexpected opcode " + operation);
                }
            });
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            steps.add((code, ignored) -> {
                ConstantPoolBuilder pool = code.constantPool();
                code.fieldAccess(OPCODES[opcode], pool.fieldRefEntry(classEntry(pool, owner), nameAndType(pool, name, descriptor)));
            });
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            steps.add((code, ignored) -> {
                ConstantPoolBuilder pool = code.constantPool();
                ClassEntry type = classEntry(pool, owner);
                NameAndTypeEntry method = nameAndType(pool, name, descriptor);
                code.invoke(OPCODES[opcode], isInterface
                        ? pool.interfaceMethodRefEntry(type, method) : pool.methodRefEntry(type, method));
            });
        }

        @Override
        public void visitJumpInsn(int opcode, CFLabel label) {
            steps.add((code, labels) -> code.branch(OPCODES[opcode], labels.apply(label)));
        }

        @Override
        public void visitLabel(CFLabel label) {
            steps.add((code, labels) -> code.labelBinding(labels.apply(label)));
        }

        @Override
        public void visitLdcInsn(Object value) {
            ConstantDesc constant = switch (value) {
                case CFType type -> type.toConstant();
                case Boolean bool -> bool ? 1 : 0;
                case Character character -> (int) character;
                case Byte number -> number.intValue();
                case Short number -> number.intValue();
                default -> (ConstantDesc) value;
            };
            steps.add((code, ignored) -> code.loadConstant(constant));
        }

        @Override
        public void visitIincInsn(int slot, int increment) {
            steps.add((code, ignored) -> code.iinc(slot, increment));
        }

        @Override
        public void visitTableSwitchInsn(int min, int max, CFLabel dflt, CFLabel... targets) {
            steps.add((code, labels) -> {
                List<SwitchCase> cases = new ArrayList<>(targets.length);
                for (int i = 0; i < targets.length; i++) {
                    cases.add(SwitchCase.of(min + i, labels.apply(targets[i])));
                }
                code.tableswitch(min, max, labels.apply(dflt), cases);
            });
        }

        @Override
        public void visitLookupSwitchInsn(CFLabel dflt, int[] keys, CFLabel[] targets) {
            steps.add((code, labels) -> {
                List<SwitchCase> cases = new ArrayList<>(targets.length);
                for (int i = 0; i < targets.length; i++) {
                    cases.add(SwitchCase.of(keys[i], labels.apply(targets[i])));
                }
                code.lookupswitch(labels.apply(dflt), cases);
            });
        }

        @Override
        public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
            steps.add((code, ignored) -> code.multianewarray(classDesc(descriptor), dimensions));
        }

        @Override
        public void visitTryCatchBlock(CFLabel start, CFLabel end, CFLabel handler, String type) {
            steps.add((code, labels) -> {
                if (type == null) {
                    code.exceptionCatchAll(labels.apply(start), labels.apply(end), labels.apply(handler));
                } else {
                    code.exceptionCatch(labels.apply(start), labels.apply(end), labels.apply(handler), classDesc(type));
                }
            });
        }

        @Override
        public void visitLocalVariable(String name, String descriptor, String signature, CFLabel start, CFLabel end, int index) {
            steps.add((code, labels) -> {
                ConstantPoolBuilder pool = code.constantPool();
                Label from = labels.apply(start);
                Label to = labels.apply(end);
                code.localVariable(index, pool.utf8Entry(name), pool.utf8Entry(descriptor), from, to);
                if (signature != null) {
                    code.localVariableType(index, pool.utf8Entry(name), pool.utf8Entry(signature), from, to);
                }
            });
        }

        @Override
        public void visitLineNumber(int line, CFLabel start) {
            steps.add((code, ignored) -> code.lineNumber(line));
        }
    }
}
