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
package org.eclipse.persistence.internal.jpa.modelgen;

import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

import org.eclipse.persistence.internal.jpa.metadata.accessors.mappings.MappingAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.mappings.TransformationAccessor;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataMethod;
import org.eclipse.persistence.internal.jpa.modelgen.CanonicalModelProcessor.AttributeType;
import org.eclipse.persistence.internal.jpa.modelgen.visitors.TypeVisitor;

/**
 * INTERNAL:
 * Selects the metamodel type of a basic attribute as defined by the table "Metamodel types for single-valued
 * basic attributes" of the Jakarta Persistence specification.
 * <p>
 * The type must not be more specific than the one which the runtime selects in {@code SpecializedAttributeFactory},
 * because the runtime could not set the generated field then.
 */
final class BasicAttributes {

    private final Elements elements;
    private final Types types;
    private final Predicate<TypeElement> accessible;
    private final UnaryOperator<String> classNames;

    /**
     * @param accessible returns whether the metamodel class can access the given class
     * @param classNames returns the name to use for an accessible class with the given qualified name, or a wildcard
     */
    BasicAttributes(ProcessingEnvironment environment, Predicate<TypeElement> accessible, UnaryOperator<String> classNames) {
        elements = environment.getElementUtils();
        types = environment.getTypeUtils();
        this.accessible = accessible;
        this.classNames = classNames;
    }

    /**
     * Return the declared type of the attribute, or its wrapper class if it is primitive. Return null if the
     * type is not known, as for a virtual attribute without a type.
     */
    TypeMirror getType(Element owner, MappingAccessor accessor) {
        // The type of a virtual attribute comes from the mapping file, all of them share the same method.
        TypeMirror type = accessor.usesVirtualAccess() ? null : getDeclaredType(owner, accessor);
        if (type == null) {
            type = getNamedType(accessor.getRawClass().getName());
        }
        return type instanceof PrimitiveType primitive ? types.boxedClass(primitive).asType() : type;
    }

    private TypeMirror getNamedType(String className) {
        for (TypeKind kind : TypeKind.values()) {
            if (kind.isPrimitive() && kind.name().toLowerCase(Locale.ROOT).equals(className)) {
                return types.getPrimitiveType(kind);
            }
        }
        TypeElement element = elements.getTypeElement(className.replace('$', '.'));
        return element == null || !element.getTypeParameters().isEmpty() ? null : element.asType();
    }

    private static TypeMirror getDeclaredType(Element owner, MappingAccessor accessor) {
        String name = accessor.getAnnotatedElement().getName();
        if (accessor.getAnnotatedElement() instanceof MetadataMethod) {
            return ElementFilter.methodsIn(owner.getEnclosedElements()).stream()
                    .filter(method -> method.getSimpleName().contentEquals(name) && method.getParameters().isEmpty())
                    .map(method -> method.getReturnType()).findFirst().orElse(null);
        }
        return ElementFilter.fieldsIn(owner.getEnclosedElements()).stream()
                .filter(field -> field.getSimpleName().contentEquals(name))
                .map(Element::asType).findFirst().orElse(null);
    }

    /**
     * Return the metamodel type for an attribute of the given type.
     */
    AttributeType getAttributeType(MappingAccessor accessor, TypeMirror type) {
        // The runtime has no special types for a transformation, it is not mapped to a single column. It only knows
        // the return type of the method which all the virtual attributes share.
        if (accessor instanceof TransformationAccessor || accessor.usesVirtualAccess() || type == null
                || type.getKind() != TypeKind.DECLARED || !isResolved(type)
                || getParts(type).anyMatch(BasicAttributes::isRaw)) {
            return AttributeType.SingularAttribute;
        }
        if (isClass(type, "java.lang.Boolean")) {
            return AttributeType.BooleanAttribute;
        }
        if (isClass(type, "java.lang.String")) {
            return AttributeType.TextAttribute;
        }
        DeclaredType comparable = getComparable(capture((DeclaredType) type));
        if (comparable == null || isRaw(comparable)) {
            return AttributeType.SingularAttribute;
        }
        TypeMirror other = comparable.getTypeArguments().get(0);
        if (!types.isSubtype(type, other)) {
            return AttributeType.SingularAttribute;
        }
        if (isSubclass(type, "java.lang.Number") && types.isSubtype(type, types.getDeclaredType((TypeElement) comparable.asElement(), type))) {
            return AttributeType.NumericAttribute;
        }
        return isSubclass(type, "java.time.temporal.Temporal") ? AttributeType.TemporalAttribute : AttributeType.ComparableAttribute;
    }

    /**
     * Return the {@code Comparable} which the type implements, or null. It is raw if a class implements the raw type
     * or extends a raw class.
     */
    private DeclaredType getComparable(TypeMirror type) {
        return isClass(type, "java.lang.Comparable") ? (DeclaredType) type : types.directSupertypes(type).stream()
                .map(this::getComparable).filter(Objects::nonNull).findFirst().orElse(null);
    }

    /**
     * Replace each wildcard argument by an unknown type. If {@code Code<T>} implements {@code Comparable<Code<T>>},
     * the unknown types of two {@code Code<?>} are not the same and they are not comparable. Not every compiler takes
     * this into account on its own.
     */
    private DeclaredType capture(DeclaredType type) {
        try {
            return (DeclaredType) types.capture(type);
        } catch (UnsupportedOperationException exception) {
            // The Eclipse compiler. A type parameter is an unknown type too, but without the bound of the wildcard.
            return replaceWildcards(type);
        }
    }

    private DeclaredType replaceWildcards(DeclaredType type) {
        if (getParts(type).noneMatch(WildcardType.class::isInstance)) {
            return type;
        }
        TypeElement element = (TypeElement) type.asElement();
        TypeMirror[] arguments = type.getTypeArguments().toArray(TypeMirror[]::new);
        for (int i = 0; i < arguments.length; i++) {
            if (arguments[i] instanceof WildcardType) {
                arguments[i] = element.getTypeParameters().get(i).asType();
            }
        }
        DeclaredType outer = getOuterType(type);
        return outer == null ? types.getDeclaredType(element, arguments) : types.getDeclaredType(replaceWildcards(outer), element, arguments);
    }

    /**
     * Return false if the type contains a type variable, which is unknown outside of its class, or a type which
     * does not exist.
     */
    static boolean isResolved(TypeMirror type) {
        return getParts(type).allMatch(part -> part.getKind().isPrimitive() || part.getKind() == TypeKind.DECLARED
                || part.getKind() == TypeKind.ARRAY || part.getKind() == TypeKind.WILDCARD);
    }

    /**
     * Return true for a generic class without type arguments. The runtime does not select a special type then.
     */
    private static boolean isRaw(TypeMirror type) {
        return type instanceof DeclaredType declared && declared.getTypeArguments().isEmpty()
                && !((TypeElement) declared.asElement()).getTypeParameters().isEmpty();
    }

    /**
     * Return true if the metamodel class can use the name of the class. Always true for other types.
     */
    private boolean isUsable(TypeMirror type) {
        return !(type instanceof DeclaredType declared) || accessible.test((TypeElement) declared.asElement())
                && (getOuterType(declared) != null || !getClassName(declared).startsWith("?"));
    }

    /**
     * Return the type and all the types it consists of.
     */
    private static Stream<TypeMirror> getParts(TypeMirror type) {
        return switch (type) {
            case null -> Stream.empty();
            case ArrayType array -> Stream.concat(Stream.of(type), getParts(array.getComponentType()));
            case WildcardType wildcard -> Stream.of(Stream.of(type), getParts(wildcard.getExtendsBound()),
                    getParts(wildcard.getSuperBound())).flatMap(parts -> parts);
            case DeclaredType declared -> Stream.of(Stream.of(type), getParts(getOuterType(declared)),
                    declared.getTypeArguments().stream().flatMap(BasicAttributes::getParts)).flatMap(parts -> parts);
            default -> Stream.of(type);
        };
    }

    /**
     * Return the source code of a resolved type with its type arguments. If the metamodel class can not use one of
     * the classes, it is only a bound of the type: {@code ? extends Code<?>} for {@code Code<State>}.
     */
    String toSource(TypeMirror type) {
        if (getParts(type).allMatch(this::isUsable)) {
            return getSource(type);
        }
        if (type instanceof ArrayType array) {
            return toSource(array.getComponentType()) + "[]";
        }
        DeclaredType declared = (DeclaredType) type;
        for (DeclaredType part = declared; part != null; part = getOuterType(part)) {
            if (!isUsable(part)) {
                return TypeVisitor.GENERIC_TYPE;
            }
        }
        return "? extends " + getSource(declared, argument -> "?");
    }

    private String getSource(TypeMirror type) {
        return switch (type) {
            case ArrayType array -> getSource(array.getComponentType()) + "[]";
            case WildcardType wildcard when wildcard.getExtendsBound() != null -> "? extends " + getSource(wildcard.getExtendsBound());
            case WildcardType wildcard when wildcard.getSuperBound() != null -> "? super " + getSource(wildcard.getSuperBound());
            case WildcardType wildcard -> "?";
            // toString() would contain the annotations of the type
            case PrimitiveType primitive -> primitive.getKind().name().toLowerCase(Locale.ROOT);
            case DeclaredType declared -> getSource(declared, this::getSource);
            default -> throw new IllegalArgumentException(type.toString());
        };
    }

    private String getSource(DeclaredType type, Function<TypeMirror, String> argumentSource) {
        DeclaredType outer = getOuterType(type);
        String name = outer == null ? getClassName(type) : getSource(outer, argumentSource) + "." + type.asElement().getSimpleName();
        return type.getTypeArguments().isEmpty() ? name
                : type.getTypeArguments().stream().map(argumentSource).collect(Collectors.joining(", ", name + "<", ">"));
    }

    private String getClassName(DeclaredType type) {
        return classNames.apply(((TypeElement) type.asElement()).getQualifiedName().toString());
    }

    /**
     * Return the outer type if it has type arguments, as in {@code Outer<String>.Inner}. A static class does not
     * have the ones of its outer class, but some compilers return them.
     */
    private static DeclaredType getOuterType(DeclaredType type) {
        return !type.asElement().getModifiers().contains(Modifier.STATIC) && type.getEnclosingType() instanceof DeclaredType outer
                && (!outer.getTypeArguments().isEmpty() || getOuterType(outer) != null) ? outer : null;
    }

    private static boolean isClass(TypeMirror type, String name) {
        return ((TypeElement) ((DeclaredType) type).asElement()).getQualifiedName().contentEquals(name);
    }

    private boolean isSubclass(TypeMirror type, String name) {
        return types.isSubtype(type, elements.getTypeElement(name).asType());
    }
}
