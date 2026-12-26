/*
 * Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
 * Copyright (c) 1998, 2024 Oracle and/or its affiliates. All rights reserved.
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
//     08/10/2009-2.0 Guy Pelletier
//       - 267391: JPA 2.0 implement/extend/use an APT tooling library for MetaModel API canonical classes
package org.eclipse.persistence.internal.jpa.modelgen.visitors;

import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ErrorType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.NoType;
import javax.lang.model.type.NullType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.SimpleTypeVisitor14;

import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataAnnotatedElement;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataMethod;
import org.eclipse.persistence.internal.jpa.modelgen.MetadataMirrorFactory;

/**
 * A type visitor.
 *
 * @author Guy Pelletier
 * @since EclipseLink 1.2
 */
public class TypeVisitor<R, P> extends SimpleTypeVisitor14<MetadataAnnotatedElement, MetadataAnnotatedElement> {
    public static String GENERIC_TYPE = "? extends Object";

    private static final Pattern PATTERN = Pattern.compile("[(@:)\\s]+");

    /**
     * INTERNAL:
     */
    public TypeVisitor() {}

    /**
     * INTERNAL:
     * Visit a declared array field.
     */
    @Override
    public MetadataAnnotatedElement visitArray(ArrayType arrayType, MetadataAnnotatedElement annotatedElement) {
        annotatedElement.setType(getName(arrayType));
        return annotatedElement;
    }

    /**
     * INTERNAL:
     * Visit a declared field or Class.
     */
    @Override
    public MetadataAnnotatedElement visitDeclared(DeclaredType declaredType, MetadataAnnotatedElement annotatedElement) {
        // Get the metadata class of the declared type from the factory.
        MetadataMirrorFactory factory = (MetadataMirrorFactory) annotatedElement.getMetadataFactory();
        MetadataClass cls = factory.getMetadataClass(declaredType);

        // Set the type, which is the class name.
        annotatedElement.setType(cls.getName());

        // Set the generic types. Internally EclipseLink wants the class name
        // in the 0 position of the generic list.
        annotatedElement.addGenericType(cls.getName());

        for (TypeMirror typeArgument : declaredType.getTypeArguments()) {
            // Set the type from the metadata class as it may be a generic and
            // we don't want to set the letter type, rather our default GENERIC_TYPE.
            annotatedElement.addGenericType(factory.getMetadataClass(typeArgument).getType());
        }

        return annotatedElement;
    }

    /**
     * INTERNAL:
     */
    @Override
    public MetadataAnnotatedElement visitError(ErrorType errorType, MetadataAnnotatedElement annotatedElement) {
        // We will hit this case when there exists a compile error on the model.
        // However our annotation processor will still be called and we
        // therefore want to ensure our annotatedElement still has a type set
        // on it and not null. This will avoid exceptions when we go through
        // the pre-processing of our metadata classes.
        annotatedElement.setType(GENERIC_TYPE);
        return annotatedElement;
    }

    /**
     * INTERNAL:
     * Visit a method.
     */
    @Override
    public MetadataAnnotatedElement visitExecutable(ExecutableType executableType, MetadataAnnotatedElement annotatedElement) {
        MetadataMirrorFactory factory = ((MetadataMirrorFactory) annotatedElement.getMetadataFactory());
        MetadataMethod method = (MetadataMethod) annotatedElement;

        // Set the parameters.
        for (TypeMirror parameter : executableType.getParameterTypes()) {
            // The type of an array must be the same as for the getter, see visitArray.
            method.addParameter(parameter.getKind() == TypeKind.ARRAY ? getName(parameter) : factory.getMetadataClass(parameter).getType());
        }

        // Visit the return type (will set the type and generic types).
        executableType.getReturnType().accept(this, method);
        method.setReturnType(method.getType());

        return method;
    }

    /**
     * INTERNAL:
     * Method that returns void.
     */
    @Override
    public MetadataAnnotatedElement visitNoType(NoType noType, MetadataAnnotatedElement annotatedElement) {
        // Should this be Void.class?
        annotatedElement.setType(GENERIC_TYPE);
        return annotatedElement;
    }

    /**
     * INTERNAL:
     */
    @Override
    public MetadataAnnotatedElement visitNull(NullType nullType, MetadataAnnotatedElement annotatedElement) {
        // We will hit this case when there exists a compile error on the model??
        // However our annotation processor will still be called and we
        // therefore want to ensure our annotatedElement still has a type set
        // on it and not null. This will avoid exceptions when we go through
        // the pre-processing of our metadata classes.
        annotatedElement.setType(GENERIC_TYPE);
        return annotatedElement;
    }

    /**
     * INTERNAL:
     * Visit a declared primitive field.
     */
    @Override
    public MetadataAnnotatedElement visitPrimitive(PrimitiveType primitiveType, MetadataAnnotatedElement annotatedElement) {
        // We can not set the boxed type here. We must preserve the actual type
        // otherwise during accessor pre-process a validation exception will
        // occur under property access since we'll look for the equivalent
        // set method with the boxed class which will not be found. We deal with
        // boxing the type when generating the canonical model.
        annotatedElement.setPrimitiveType(primitiveType);
        annotatedElement.setType(primitiveType.getKind().toString().toLowerCase());
        return annotatedElement;
    }

    /**
     * INTERNAL:
     */
    @Override
    public MetadataAnnotatedElement visitTypeVariable(TypeVariable typeVariable, MetadataAnnotatedElement annotatedElement) {
        annotatedElement.setType(GENERIC_TYPE);
        return annotatedElement;
    }

    /**
     * INTERNAL:
     */
    @Override
    public MetadataAnnotatedElement visitWildcard(WildcardType wildcardType, MetadataAnnotatedElement annotatedElement) {
        annotatedElement.setType(getName(wildcardType));
        return annotatedElement;
    }

    /**
     * INTERNAL:
     * Return the name of the type without type arguments and annotations. The
     * string value of a type can not be used, it depends on the compiler.
     */
    public static String getName(TypeMirror type) {
        if (type.getKind() == TypeKind.WILDCARD) {
            WildcardType wildcard = (WildcardType) type;
            boolean isUpper = wildcard.getExtendsBound() != null;
            TypeMirror bound = isUpper ? wildcard.getExtendsBound() : wildcard.getSuperBound();
            if (bound == null) {
                return "?";
            }
            // The same type as in visitError if the bound is not known.
            return bound.getKind() == TypeKind.ERROR ? GENERIC_TYPE : (isUpper ? "? extends " : "? super ") + getName(bound);
        }
        String name = switch (type.getKind()) {
            case ARRAY -> {
                TypeMirror component = ((ArrayType) type).getComponentType();
                yield (component.getKind() == TypeKind.ERROR ? getSourceName((ErrorType) component) : getName(component)) + "[]";
            }
            // the name of a type variable is unknown outside of its class, use its (first) bound
            case TYPEVAR -> getName(((TypeVariable) type).getUpperBound());
            case INTERSECTION -> getName(((IntersectionType) type).getBounds().get(0));
            case DECLARED -> ((DeclaredType) type).asElement().toString();
            // the package of an unknown class may be unknown too
            case ERROR -> "java.lang.Object";
            default ->
                // type.getKind().isPrimitive()
                    type.toString();
        };
        //ignore ElementType.TYPE_USE annotations which may be applied
        //on the componentType in the array
        //XXX: on jdk8, returned String from TypeMirror.toString() looks like:
        // '(@org.ann.NotNull :: byte)' while on jdk11 it looks like:
        // '@org.ann.NotNull :: byte'. Therefore using regexp to filter out
        //info we need
        String[] items = PATTERN.split(name);
        // variable name we're looking for is always the last item in the array
        return items[items.length - 1];
    }

    /**
     * Return the name of an unknown class. Depending on the compiler it is the one from the source or the qualified one.
     * Another processor may generate the class later, the name is resolved when the metamodel class is written.
     */
    private static String getSourceName(ErrorType type) {
        String name = type.asElement().toString();
        // On JDK 21 the name of a class with type arguments is not known. The metamodel class must not depend on the JDK.
        return type.getTypeArguments().isEmpty() && SourceVersion.isName(name) ? name : "java.lang.Object";
    }

}
