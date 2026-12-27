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

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attribute;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldElement;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeAnnotation;
import java.lang.classfile.TypeKind;
import java.lang.classfile.attribute.BootstrapMethodsAttribute;
import java.lang.classfile.attribute.CodeAttribute;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.attribute.ExceptionsAttribute;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.InnerClassesAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleTypeAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleTypeAnnotationsAttribute;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.classfile.attribute.SourceFileAttribute;
import java.lang.classfile.attribute.StackMapTableAttribute;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.DoubleEntry;
import java.lang.classfile.constantpool.FloatEntry;
import java.lang.classfile.constantpool.IntegerEntry;
import java.lang.classfile.constantpool.LongEntry;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.classfile.instruction.BranchInstruction;
import java.lang.classfile.instruction.CharacterRange;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.DiscontinuedInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.IncrementInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.classfile.instruction.LineNumber;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.classfile.instruction.LocalVariable;
import java.lang.classfile.instruction.LocalVariableType;
import java.lang.classfile.instruction.LookupSwitchInstruction;
import java.lang.classfile.instruction.NewMultiArrayInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.NewPrimitiveArrayInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.StoreInstruction;
import java.lang.classfile.instruction.SwitchCase;
import java.lang.classfile.instruction.TableSwitchInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.invoke.MethodType;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Parses a class file and sends its content to a {@link CFClassVisitor}, in the order used by ASM.
 */
final class CFClassReader {

    /** Leave out the code of the methods. */
    static final int SKIP_CODE = 1;
    /** Leave out source file, line numbers and local variables. */
    static final int SKIP_DEBUG = 2;

    private static final int ACC_RECORD = 0x10000;
    private static final int ACC_DEPRECATED = 0x20000;

    private final ClassModel model;

    public CFClassReader(InputStream inputStream) throws IOException {
        this(readAll(inputStream));
    }

    public CFClassReader(byte[] classFile) {
        this.model = ClassFile.of().parse(classFile);
    }

    public CFClassReader(byte[] classFileBuffer, int offset, int length) {
        this(Arrays.copyOfRange(classFileBuffer, offset, offset + length));
    }

    private static byte[] readAll(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            throw new IOException("Class not found");
        }
        return inputStream.readAllBytes();
    }

    public int getAccess() {
        return model.flags().flagsMask();
    }

    public String getSuperName() {
        return model.superclass().map(ClassEntry::asInternalName).orElse(null);
    }

    public String[] getInterfaces() {
        return names(model.interfaces());
    }

    public void accept(CFClassVisitor visitor, CFAttribute[] attributePrototypes, int parsingOptions) {
        accept(visitor, parsingOptions);
    }

    public void accept(CFClassVisitor visitor, int parsingOptions) {
        boolean skipCode = (parsingOptions & SKIP_CODE) != 0;
        boolean skipDebug = (parsingOptions & SKIP_DEBUG) != 0;
        int access = getAccess();
        if (model.findAttribute(Attributes.deprecated()).isPresent()) {
            access |= ACC_DEPRECATED;
        }
        if (model.findAttribute(Attributes.record()).isPresent()) {
            access |= ACC_RECORD;
        }
        visitor.visit(model.minorVersion() << 16 | model.majorVersion(), access, model.thisClass().asInternalName(),
                signature(model), getSuperName(), getInterfaces());
        acceptAnnotations(model, visitor::visitAnnotation);
        for (Attribute<?> attribute : model.attributes()) {
            switch (attribute) {
                // passed on above, or rebuilt when the class is written
                case SignatureAttribute ignored -> { }
                case RuntimeVisibleAnnotationsAttribute ignored -> { }
                case RuntimeInvisibleAnnotationsAttribute ignored -> { }
                case BootstrapMethodsAttribute ignored -> { }
                case InnerClassesAttribute innerClasses -> {
                    for (InnerClassInfo info : innerClasses.classes()) {
                        visitor.visitInnerClass(info.innerClass().asInternalName(),
                                info.outerClass().map(ClassEntry::asInternalName).orElse(null),
                                info.innerName().map(Utf8Entry::stringValue).orElse(null),
                                info.flagsMask());
                    }
                }
                case SourceFileAttribute ignored when skipDebug -> { }
                case ClassElement element -> visitor.visitOther(element);
                default -> { }
            }
        }
        for (FieldModel field : model.fields()) {
            acceptField(visitor, field);
        }
        for (MethodModel method : model.methods()) {
            acceptMethod(visitor, method, skipCode, skipDebug);
        }
        visitor.visitEnd();
    }

    private static void acceptField(CFClassVisitor classVisitor, FieldModel field) {
        Object value = field.findAttribute(Attributes.constantValue())
                .map(attribute -> (Object) attribute.constant().constantValue()).orElse(null);
        CFFieldVisitor visitor = classVisitor.visitField(field.flags().flagsMask(), field.fieldName().stringValue(),
                field.fieldType().stringValue(), signature(field), value);
        if (visitor == null) {
            return;
        }
        acceptAnnotations(field, visitor::visitAnnotation);
        for (Attribute<?> attribute : field.attributes()) {
            switch (attribute) {
                case SignatureAttribute ignored -> { }
                case RuntimeVisibleAnnotationsAttribute ignored -> { }
                case RuntimeInvisibleAnnotationsAttribute ignored -> { }
                case ConstantValueAttribute ignored -> { }
                case FieldElement element -> visitor.visitOther(element);
                default -> { }
            }
        }
        visitor.visitEnd();
    }

    private static void acceptMethod(CFClassVisitor classVisitor, MethodModel method, boolean skipCode, boolean skipDebug) {
        String[] exceptions = method.findAttribute(Attributes.exceptions())
                .map(attribute -> names(attribute.exceptions())).orElse(null);
        CFMethodVisitor visitor = classVisitor.visitMethod(method.flags().flagsMask(), method.methodName().stringValue(),
                method.methodType().stringValue(), signature(method), exceptions);
        if (visitor == null) {
            return;
        }
        acceptAnnotations(method, visitor::visitAnnotation);
        for (Attribute<?> attribute : method.attributes()) {
            switch (attribute) {
                case SignatureAttribute ignored -> { }
                case RuntimeVisibleAnnotationsAttribute ignored -> { }
                case RuntimeInvisibleAnnotationsAttribute ignored -> { }
                case ExceptionsAttribute ignored -> { }
                case CodeAttribute ignored -> { }
                case MethodElement element -> visitor.visitOther(element);
                default -> { }
            }
        }
        if (!skipCode) {
            method.code().ifPresent(code -> new CodeWalker(visitor, skipDebug).accept(code));
        }
        visitor.visitEnd();
    }

    private static String signature(AttributedElement element) {
        return element.findAttribute(Attributes.signature())
                .map(attribute -> attribute.signature().stringValue()).orElse(null);
    }

    private static String[] names(List<ClassEntry> entries) {
        return entries.stream().map(ClassEntry::asInternalName).toArray(String[]::new);
    }

    @FunctionalInterface
    private interface AnnotationSource {
        CFAnnotationVisitor visit(String descriptor, boolean visible);
    }

    private static void acceptAnnotations(AttributedElement element, AnnotationSource source) {
        element.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(attribute -> attribute.annotations()
                .forEach(annotation -> acceptAnnotation(annotation, source.visit(annotation.className().stringValue(), true))));
        element.findAttribute(Attributes.runtimeInvisibleAnnotations()).ifPresent(attribute -> attribute.annotations()
                .forEach(annotation -> acceptAnnotation(annotation, source.visit(annotation.className().stringValue(), false))));
    }

    private static void acceptAnnotation(Annotation annotation, CFAnnotationVisitor visitor) {
        if (visitor == null) {
            return;
        }
        for (AnnotationElement element : annotation.elements()) {
            acceptValue(visitor, element.name().stringValue(), element.value());
        }
        visitor.visitEnd();
    }

    private static void acceptValue(CFAnnotationVisitor visitor, String name, AnnotationValue value) {
        switch (value) {
            case AnnotationValue.OfClass type -> visitor.visit(name, CFType.getType(type.className().stringValue()));
            case AnnotationValue.OfEnum constant ->
                    visitor.visitEnum(name, constant.className().stringValue(), constant.constantName().stringValue());
            case AnnotationValue.OfAnnotation nested -> acceptAnnotation(nested.annotation(),
                    visitor.visitAnnotation(name, nested.annotation().className().stringValue()));
            case AnnotationValue.OfArray array -> acceptArray(visitor, name, array.values());
            case AnnotationValue.OfConstant constant -> visitor.visit(name, constant(constant));
        }
    }

    private static void acceptArray(CFAnnotationVisitor visitor, String name, List<AnnotationValue> values) {
        // like ASM, pass arrays of primitive values as one Java array
        if (!values.isEmpty() && values.get(0) instanceof AnnotationValue.OfConstant
                && !(values.get(0) instanceof AnnotationValue.OfString)) {
            visitor.visit(name, primitiveArray(values));
            return;
        }
        CFAnnotationVisitor arrayVisitor = visitor.visitArray(name);
        if (arrayVisitor != null) {
            for (AnnotationValue value : values) {
                acceptValue(arrayVisitor, null, value);
            }
            arrayVisitor.visitEnd();
        }
    }

    private static Object constant(AnnotationValue.OfConstant value) {
        return switch (value) {
            case AnnotationValue.OfString constant -> constant.stringValue();
            case AnnotationValue.OfBoolean constant -> constant.booleanValue();
            case AnnotationValue.OfByte constant -> constant.byteValue();
            case AnnotationValue.OfChar constant -> constant.charValue();
            case AnnotationValue.OfShort constant -> constant.shortValue();
            case AnnotationValue.OfInt constant -> constant.intValue();
            case AnnotationValue.OfLong constant -> constant.longValue();
            case AnnotationValue.OfFloat constant -> constant.floatValue();
            case AnnotationValue.OfDouble constant -> constant.doubleValue();
        };
    }

    private static Object primitiveArray(List<AnnotationValue> values) {
        Class<?> boxed = constant((AnnotationValue.OfConstant) values.get(0)).getClass();
        Object array = Array.newInstance(MethodType.methodType(boxed).unwrap().returnType(), values.size());
        for (int i = 0; i < values.size(); i++) {
            Array.set(array, i, constant((AnnotationValue.OfConstant) values.get(i)));
        }
        return array;
    }

    /**
     * Sends the code of one method to a visitor.
     */
    private static final class CodeWalker {

        private static final int ILOAD = 21;
        private static final int ISTORE = 54;

        private final CFMethodVisitor visitor;
        private final boolean skipDebug;
        private final Map<Label, CFLabel> labels = new IdentityHashMap<>();

        CodeWalker(CFMethodVisitor visitor, boolean skipDebug) {
            this.visitor = visitor;
            this.skipDebug = skipDebug;
        }

        private CFLabel label(Label label) {
            return labels.computeIfAbsent(label, key -> new CFLabel());
        }

        void accept(CodeModel code) {
            List<LocalVariable> variables = new ArrayList<>();
            List<LocalVariableType> variableTypes = new ArrayList<>();
            visitor.visitCode();
            for (CodeElement element : code) {
                switch (element) {
                    case LocalVariable variable -> variables.add(variable);
                    case LocalVariableType type -> variableTypes.add(type);
                    case LineNumber lineNumber -> {
                        if (!skipDebug) {
                            CFLabel start = new CFLabel();
                            visitor.visitLabel(start);
                            visitor.visitLineNumber(lineNumber.line(), start);
                        }
                    }
                    case LabelTarget target -> visitor.visitLabel(label(target.label()));
                    case ExceptionCatch handler -> visitor.visitTryCatchBlock(label(handler.tryStart()), label(handler.tryEnd()),
                            label(handler.handler()), handler.catchType().map(ClassEntry::asInternalName).orElse(null));
                    case CharacterRange range -> {
                        CFLabel start = label(range.startScope());
                        CFLabel end = label(range.endScope());
                        visitor.visitOtherCode(map -> CharacterRange.of(map.apply(start), map.apply(end),
                                range.characterRangeStart(), range.characterRangeEnd(), range.flags()));
                    }
                    case RuntimeVisibleTypeAnnotationsAttribute attribute -> visitor.visitOtherCode(map ->
                            RuntimeVisibleTypeAnnotationsAttribute.of(remap(attribute.annotations(), old -> map.apply(label(old)))));
                    case RuntimeInvisibleTypeAnnotationsAttribute attribute -> visitor.visitOtherCode(map ->
                            RuntimeInvisibleTypeAnnotationsAttribute.of(remap(attribute.annotations(), old -> map.apply(label(old)))));
                    // computed again when the class is written
                    case StackMapTableAttribute ignored -> { }
                    case Instruction instruction -> acceptInstruction(instruction);
                    default -> visitor.visitOtherCode(ignored -> element);
                }
            }
            if (!skipDebug) {
                for (LocalVariable variable : variables) {
                    String signature = variableTypes.stream()
                            .filter(type -> type.slot() == variable.slot() && type.startScope() == variable.startScope()
                                    && type.name().equals(variable.name()))
                            .findFirst().map(type -> type.signature().stringValue()).orElse(null);
                    visitor.visitLocalVariable(variable.name().stringValue(), variable.type().stringValue(), signature,
                            label(variable.startScope()), label(variable.endScope()), variable.slot());
                }
            }
            // sizes are computed when the class is written
            visitor.visitMaxs(0, 0);
        }

        private void acceptInstruction(Instruction instruction) {
            int opcode = instruction.opcode().bytecode();
            switch (instruction) {
                case FieldInstruction field -> visitor.visitFieldInsn(opcode, field.owner().asInternalName(),
                        field.name().stringValue(), field.type().stringValue());
                case InvokeInstruction invoke -> visitor.visitMethodInsn(opcode, invoke.owner().asInternalName(),
                        invoke.name().stringValue(), invoke.type().stringValue(), invoke.isInterface());
                case LoadInstruction load -> visitor.visitVarInsn(ILOAD + kindOffset(load.typeKind()), load.slot());
                case StoreInstruction store -> visitor.visitVarInsn(ISTORE + kindOffset(store.typeKind()), store.slot());
                case IncrementInstruction increment -> visitor.visitIincInsn(increment.slot(), increment.constant());
                case BranchInstruction branch -> visitor.visitJumpInsn(
                        branch.opcode() == Opcode.GOTO_W ? Opcode.GOTO.bytecode() : opcode, label(branch.target()));
                case TableSwitchInstruction table -> {
                    CFLabel dflt = label(table.defaultTarget());
                    CFLabel[] targets = new CFLabel[table.highValue() - table.lowValue() + 1];
                    Arrays.fill(targets, dflt);
                    for (SwitchCase switchCase : table.cases()) {
                        targets[switchCase.caseValue() - table.lowValue()] = label(switchCase.target());
                    }
                    visitor.visitTableSwitchInsn(table.lowValue(), table.highValue(), dflt, targets);
                }
                case LookupSwitchInstruction lookup -> visitor.visitLookupSwitchInsn(label(lookup.defaultTarget()),
                        lookup.cases().stream().mapToInt(SwitchCase::caseValue).toArray(),
                        lookup.cases().stream().map(switchCase -> label(switchCase.target())).toArray(CFLabel[]::new));
                case ConstantInstruction.IntrinsicConstantInstruction ignored -> visitor.visitInsn(opcode);
                case ConstantInstruction.ArgumentConstantInstruction constant -> visitor.visitIntInsn(opcode, constant.constantValue());
                case ConstantInstruction.LoadConstantInstruction constant -> acceptLoadConstant(constant);
                case NewObjectInstruction create -> visitor.visitTypeInsn(opcode, create.className().asInternalName());
                case NewReferenceArrayInstruction create -> visitor.visitTypeInsn(opcode, create.componentType().asInternalName());
                case NewPrimitiveArrayInstruction create -> visitor.visitIntInsn(opcode, create.typeKind().newarrayCode());
                case NewMultiArrayInstruction create ->
                        visitor.visitMultiANewArrayInsn(create.arrayType().asInternalName(), create.dimensions());
                case TypeCheckInstruction check -> visitor.visitTypeInsn(opcode, check.type().asInternalName());
                case DiscontinuedInstruction.JsrInstruction jsr -> {
                    CFLabel target = label(jsr.target());
                    visitor.visitOtherCode(map -> DiscontinuedInstruction.JsrInstruction.of(map.apply(target)));
                }
                case Instruction simple when simple.sizeInBytes() == 1 -> visitor.visitInsn(opcode);
                // invokedynamic and anything else without a visit method
                default -> visitor.visitOtherCode(ignored -> instruction);
            }
        }

        private void acceptLoadConstant(ConstantInstruction.LoadConstantInstruction constant) {
            switch (constant.constantEntry()) {
                case StringEntry entry -> visitor.visitLdcInsn(entry.stringValue());
                case IntegerEntry entry -> visitor.visitLdcInsn(entry.intValue());
                case FloatEntry entry -> visitor.visitLdcInsn(entry.floatValue());
                case LongEntry entry -> visitor.visitLdcInsn(entry.longValue());
                case DoubleEntry entry -> visitor.visitLdcInsn(entry.doubleValue());
                case ClassEntry entry -> visitor.visitLdcInsn(CFType.getType(entry.asSymbol().descriptorString()));
                // method types, method handles and dynamic constants
                default -> visitor.visitOtherCode(ignored -> constant);
            }
        }

        private static int kindOffset(TypeKind kind) {
            return switch (kind.asLoadable()) {
                case INT -> 0;
                case LONG -> 1;
                case FLOAT -> 2;
                case DOUBLE -> 3;
                default -> 4;
            };
        }

        private static List<TypeAnnotation> remap(List<TypeAnnotation> annotations, UnaryOperator<Label> labels) {
            return annotations.stream()
                    .map(annotation -> TypeAnnotation.of(remap(annotation.targetInfo(), labels),
                            annotation.targetPath(), annotation.annotation()))
                    .toList();
        }

        private static TypeAnnotation.TargetInfo remap(TypeAnnotation.TargetInfo target, UnaryOperator<Label> labels) {
            return switch (target) {
                case TypeAnnotation.LocalVarTarget variable -> TypeAnnotation.TargetInfo.ofVariable(variable.targetType(),
                        variable.table().stream()
                                .map(info -> TypeAnnotation.LocalVarTargetInfo.of(labels.apply(info.startLabel()),
                                        labels.apply(info.endLabel()), info.index()))
                                .toList());
                case TypeAnnotation.OffsetTarget offset ->
                        TypeAnnotation.TargetInfo.ofOffset(offset.targetType(), labels.apply(offset.target()));
                case TypeAnnotation.TypeArgumentTarget argument -> TypeAnnotation.TargetInfo.ofTypeArgument(
                        argument.targetType(), labels.apply(argument.target()), argument.typeArgumentIndex());
                default -> target;
            };
        }
    }
}
