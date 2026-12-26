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
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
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
import org.eclipse.persistence.internal.jpa.modelgen.visitors.TypeVisitor;

/**
 * INTERNAL:
 * Selects the metamodel type of a basic attribute as defined by the table "Metamodel types for single-valued
 * basic attributes" of the Jakarta Persistence specification.
 * <p>
 * The type must not be more specific than the one which the runtime selects in {@code SpecializedAttributeFactory},
 * because the runtime could not set the generated field then and the deployment would fail.
 */
final class BasicAttributes {

    private final Elements elements;
    private final Types types;

    BasicAttributes(ProcessingEnvironment environment) {
        elements = environment.getElementUtils();
        types = environment.getTypeUtils();
    }

    /**
     * Return the declared type of the attribute, or its wrapper class if it is primitive. Return null if the
     * type is not known, as for a virtual attribute without a type.
     */
    TypeMirror getType(Element owner, MappingAccessor accessor) {
        TypeMirror type = getDeclaredType(owner, accessor);
        if (type == null) {
            // a virtual attribute, its type comes from the mapping file
            type = getType(accessor.getRawClass().getName());
        }
        return type instanceof PrimitiveType primitive ? types.boxedClass(primitive).asType() : type;
    }

    private TypeMirror getType(String className) {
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
     * Return the simple name of the metamodel type for an attribute of the given type.
     */
    String getAttributeType(MappingAccessor accessor, TypeMirror type) {
        // The runtime has no special types for a transformation, it is not mapped to a single column.
        if (accessor instanceof TransformationAccessor || type == null || type.getKind() != TypeKind.DECLARED || !isResolved(type)) {
            return "SingularAttribute";
        }
        if (isClass(type, "java.lang.Boolean")) {
            return "BooleanAttribute";
        }
        if (isClass(type, "java.lang.String")) {
            return "TextAttribute";
        }
        TypeElement comparable = elements.getTypeElement("java.lang.Comparable");
        if (isSubclass(type, "java.lang.Number") && types.isSubtype(type, types.getDeclaredType(comparable, type))) {
            return "NumericAttribute";
        }
        if (!types.isSubtype(type, types.getDeclaredType(comparable, types.getWildcardType(null, type)))) {
            return "SingularAttribute";
        }
        return isSubclass(type, "java.time.temporal.Temporal") ? "TemporalAttribute" : "ComparableAttribute";
    }

    /**
     * Return false if the type contains a type variable, which is unknown outside of its class, or a type which
     * does not exist.
     */
    boolean isResolved(TypeMirror type) {
        return switch (type) {
            case null -> true;
            case ArrayType array -> isResolved(array.getComponentType());
            case WildcardType wildcard -> isResolved(wildcard.getExtendsBound()) && isResolved(wildcard.getSuperBound());
            case PrimitiveType primitive -> true;
            case DeclaredType declared -> declared.getKind() == TypeKind.DECLARED && isResolved(getOuterType(declared))
                    && declared.getTypeArguments().stream().allMatch(this::isResolved);
            default -> false;
        };
    }

    /**
     * Return the source code of a resolved type with its type arguments. A class which the metamodel class can not
     * access is replaced by a wildcard.
     *
     * @param accessible returns whether the metamodel class can access the given class
     * @param classNames returns the name to use for an accessible class with the given qualified name
     */
    String toSource(TypeMirror type, Predicate<TypeElement> accessible, UnaryOperator<String> classNames) {
        return switch (type) {
            case ArrayType array -> toSource(array.getComponentType(), accessible, classNames) + "[]";
            case WildcardType wildcard when wildcard.getExtendsBound() != null -> {
                String bound = toSource(wildcard.getExtendsBound(), accessible, classNames);
                yield bound.startsWith("?") ? bound : "? extends " + bound;
            }
            case WildcardType wildcard when wildcard.getSuperBound() != null -> {
                String bound = toSource(wildcard.getSuperBound(), accessible, classNames);
                yield bound.startsWith("?") ? "?" : "? super " + bound;
            }
            case WildcardType wildcard -> "?";
            // toString() would contain the annotations of the type
            case PrimitiveType primitive -> primitive.getKind().name().toLowerCase(Locale.ROOT);
            case DeclaredType declared when !accessible.test((TypeElement) declared.asElement()) -> TypeVisitor.GENERIC_TYPE;
            case DeclaredType declared -> {
                DeclaredType outer = getOuterType(declared);
                TypeElement element = (TypeElement) declared.asElement();
                String name = outer == null ? classNames.apply(element.getQualifiedName().toString())
                        : toSource(outer, accessible, classNames) + "." + element.getSimpleName();
                yield declared.getTypeArguments().isEmpty() ? name : declared.getTypeArguments().stream()
                        .map(argument -> toSource(argument, accessible, classNames)).collect(Collectors.joining(", ", name + "<", ">"));
            }
            default -> throw new IllegalArgumentException(type.toString());
        };
    }

    /**
     * Return the outer type if it has type arguments, as in {@code Outer<String>.Inner}.
     */
    private static DeclaredType getOuterType(DeclaredType type) {
        return type.getEnclosingType() instanceof DeclaredType outer
                && (!outer.getTypeArguments().isEmpty() || getOuterType(outer) != null) ? outer : null;
    }

    private static boolean isClass(TypeMirror type, String name) {
        return ((TypeElement) ((DeclaredType) type).asElement()).getQualifiedName().contentEquals(name);
    }

    private boolean isSubclass(TypeMirror type, String name) {
        return types.isSubtype(type, elements.getTypeElement(name).asType());
    }
}
