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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.eclipse.persistence.descriptors.changetracking.ChangeTracker;
import org.eclipse.persistence.internal.jpa.metadata.accessors.objects.MetadataClass;

/**
 * INTERNAL:
 * Knows the woven attributes of managed classes which other classes of the same nest may access directly.
 * <p>
 * Since Java 11 a nested, inner, local or anonymous class reads and writes the private fields of its enclosing class
 * without an access method, and the other way round. So this code has to be woven, too, see {@link NestedClassWeaver}.
 * <p>
 * It contains only names, because it is needed until the last nested class is loaded, long after the metadata used for
 * weaving was released. Managed classes without nested classes are left out.
 */
final class NestedClassAccess {

    /** Woven attributes by the name of the managed class and the name of the field, inherited fields included. */
    private final Map<String, Map<String, Attribute>> attributes;
    /** Names of the managed classes by the name of the top level class which contains them. */
    private final Map<String, Set<String>> managedClassesOfNests;

    /**
     * How to access an attribute of a woven class.
     *
     * @param declaringClass name of the class which declares the field
     * @param descriptor     type of the field
     * @param getterMarker   interface of the declaring class if it has the {@code _persistence_get_} method,
     *                       {@code null} if the field is read directly
     * @param setterMarker   interface of the declaring class if it has the {@code _persistence_set_} method,
     *                       {@code null} if the field is written directly
     */
    record Attribute(String declaringClass, String descriptor, String getterMarker, String setterMarker) {
    }

    NestedClassAccess(Collection<ClassDetails> managedClasses) {
        this.attributes = new HashMap<>();
        this.managedClassesOfNests = new HashMap<>();
        Set<String> overriddenAttributes = collectOverriddenAttributes(managedClasses);
        for (ClassDetails details : managedClasses) {
            MetadataClass describedClass = details.getDescribedClass();
            if (describedClass != null && describedClass.hasNestedClasses()) {
                attributes.put(details.getClassName(), collectAttributes(details, overriddenAttributes));
                managedClassesOfNests.computeIfAbsent(topLevelClassName(details.getClassName()), name -> new HashSet<>())
                        .add(details.getClassName());
            }
        }
    }

    /**
     * Return the names of the managed classes in the same nest, the class with this name included if it is managed.
     * PERF: called for each class which is loaded.
     */
    Set<String> getManagedClassesOfNest(String className) {
        return managedClassesOfNests.isEmpty() ? Set.of()
                : managedClassesOfNests.getOrDefault(topLevelClassName(className), Set.of());
    }

    /**
     * Return if the class with this name is managed.
     */
    boolean isManagedClass(String className) {
        return attributes.containsKey(className);
    }

    /**
     * Return the woven attribute stored in a field.
     *
     * @param className  name of the class with the code
     * @param owner      name of the class used to access the field
     * @param name       name of the field
     * @param descriptor type of the field
     * @return the attribute, or {@code null} if the field has to be accessed directly
     */
    Attribute getAttribute(String className, String owner, String name, String descriptor) {
        Map<String, Attribute> ownerAttributes = attributes.get(owner);
        if (ownerAttributes == null || !topLevelClassName(owner).equals(topLevelClassName(className))) {
            return null;
        }
        Attribute attribute = ownerAttributes.get(name);
        return attribute != null && attribute.descriptor().equals(descriptor) ? attribute : null;
    }

    private static Map<String, Attribute> collectAttributes(ClassDetails managedClass, Set<String> overriddenAttributes) {
        Map<String, Attribute> result = new HashMap<>();
        String packageName = packageName(managedClass.getClassName());
        for (ClassDetails details = managedClass; details != null; details = details.getSuperClassDetails()) {
            MetadataClass describedClass = details.getDescribedClass();
            // Records are never woven. The JVM allows access to protected fields of another package only through the
            // class with the code, javac uses a method of the managed class for all other cases.
            if (describedClass != null && !describedClass.isRecord() && packageName.equals(packageName(details.getClassName()))) {
                for (AttributeDetails attributeDetails : details.getAttributesMap().values()) {
                    if (isDeclaredField(attributeDetails)
                            && !overriddenAttributes.contains(details.getClassName() + '.' + attributeDetails.getAttributeName())) {
                        result.putIfAbsent(attributeDetails.getAttributeName(), createAttribute(details, attributeDetails));
                    }
                }
            }
            if (describedClass != null) {
                // Any other field hides the field of a parent with the same name.
                for (String field : describedClass.getFields().keySet()) {
                    result.putIfAbsent(field, new Attribute(details.getClassName(), "", null, null));
                }
            }
        }
        result.values().removeIf(attribute -> attribute.getterMarker() == null && attribute.setterMarker() == null);
        return result;
    }

    /**
     * Collect the attributes of parents with the same name as an attribute of a child. The woven methods of the child
     * override those of the parent, although the fields are different, so the field of the parent is accessed directly.
     */
    private static Set<String> collectOverriddenAttributes(Collection<ClassDetails> managedClasses) {
        Set<String> result = new HashSet<>();
        for (ClassDetails details : managedClasses) {
            for (AttributeDetails attributeDetails : details.getAttributesMap().values()) {
                if (isDeclaredField(attributeDetails)) {
                    for (ClassDetails parent = details.getSuperClassDetails(); parent != null; parent = parent.getSuperClassDetails()) {
                        result.add(parent.getClassName() + '.' + attributeDetails.getAttributeName());
                    }
                }
            }
        }
        return result;
    }

    private static boolean isDeclaredField(AttributeDetails attributeDetails) {
        return attributeDetails.hasField() && !attributeDetails.isAttributeOnSuperClass();
    }

    /**
     * The conditions are those of {@link ClassWeaver#visitEnd()} and
     * {@link MethodWeaver#weaveAttributesIfRequired(int, String, String, String)}.
     */
    private static Attribute createAttribute(ClassDetails details, AttributeDetails attributeDetails) {
        // ClassWeaver switches this off when it visits a class which implements the interface itself.
        // The nested class may be woven before that.
        boolean changeTracking = details.shouldWeaveChangeTracking()
                && !details.getDescribedClass().getInterfaces().contains(ChangeTracker.class.getName());
        String getterMarker = null;
        if (details.shouldWeaveFetchGroups()) {
            getterMarker = ClassWeaver.WEAVED_FETCHGROUPS_SHORT_SIGNATURE;
        } else if (attributeDetails.weaveValueHolders()) {
            getterMarker = ClassWeaver.TW_LAZY_SHORT_SIGNATURE;
        }
        String setterMarker = getterMarker;
        if (changeTracking && !details.shouldWeaveFetchGroups()) {
            setterMarker = ClassWeaver.TW_CT_SHORT_SIGNATURE;
        }
        return new Attribute(details.getClassName(), attributeDetails.getReferenceClassType().getDescriptor(), getterMarker, setterMarker);
    }

    private static String packageName(String className) {
        return className.substring(0, className.lastIndexOf('/') + 1);
    }

    /**
     * Return the name of the top level class. All classes of a nest have the same.
     * It is too short if the name of the top level class contains a dollar sign, which does no harm: the names are only
     * used to find classes which may have such code.
     */
    static String topLevelClassName(String className) {
        // a leading dollar sign belongs to the name
        int end = className.indexOf('$', className.lastIndexOf('/') + 2);
        return end < 0 ? className : className.substring(0, end);
    }
}
